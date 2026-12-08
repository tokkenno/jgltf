package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.material.AlphaMode
import com.aitorgf.jgltf.model.material.Material
import com.aitorgf.jgltf.model.texture.Texture
import com.aitorgf.jgltf.model.texture.TextureInfo
import java.awt.image.BufferedImage

/**
 * Approximates MTL materials with glTF metallic-roughness materials.
 *
 * - `Kd` and `map_Kd` become the base color; a map replaces the factor with white.
 * - `d`, `Tr` and `map_d` become the alpha of the base color and select blending; an opacity of zero is
 *   treated as an export error and read as opaque. A separate `map_d` is packed into the base color.
 * - `Pm`, `Pr`, `map_Pm` and `map_Pr` are used when present. Otherwise metalness is zero and roughness is
 *   derived from `Ns` and the luminance of `Ks`, as obj2gltf does.
 * - `Ke` and `map_Ke` become the emissive inputs, `norm` or `map_Bump` the normal map and `map_Ka`, unless
 *   it repeats `map_Kd`, the occlusion map.
 * - `-o` and `-s` become `KHR_texture_transform` and `-clamp on` a clamping sampler.
 * - `map_Ks` and `map_Ns` have no equivalent and are reported.
 *
 * @param document document that receives the materials.
 * @param textures cache that creates the textures.
 * @param context options and warnings of the import.
 */
internal class PbrMaterialBuilder(
    private val document: GltfDocument,
    private val textures: TextureCache,
    private val context: ImportContext,
) {
    /**
     * Adds a material called [name]. A null [source] produces the default material: opaque, mid gray and
     * fully rough.
     */
    fun build(name: String, source: MtlMaterial?): Material {
        val mtl = source ?: MtlMaterial(name, "", 0)
        val opacity = mtl.alpha?.coerceIn(0.0, 1.0)?.takeIf { it > 0.0 } ?: 1.0
        val baseColorMap = mtl.diffuseMap ?: mtl.alphaMap
        val (baseColor, alphaFromTexture) = baseColorTexture(mtl)
        val metallicRoughness = metallicRoughnessTexture(mtl)
        val emissive = mtl.emissiveMap?.let(textures::texture)
        val normal = mtl.normalMap?.let(textures::texture)
        val occlusion = mtl.ambientMap?.takeIf { it.key != mtl.diffuseMap?.key }?.let(textures::texture)
        for (map in listOfNotNull(mtl.specularMap, mtl.shininessMap)) {
            context.warn(
                "unsupported-texture", map.source, map.line,
                "Ignored '${map.reference}': specular maps have no metallic-roughness equivalent",
            )
        }
        val transparent = opacity < 1.0 || alphaFromTexture
        val metallicMapped = metallicRoughness != null && mtl.metallicMap != null
        val roughnessMapped = metallicRoughness != null && mtl.roughnessMap != null

        return document.materials.add { material ->
            material.name = name
            val pbr = material.editPbrMetallicRoughness()
            val rgb = if (baseColor != null) doubleArrayOf(1.0, 1.0, 1.0) else mtl.diffuse ?: doubleArrayOf(0.5, 0.5, 0.5)
            pbr.baseColorFactor = rgb.map { it.coerceIn(0.0, 1.0) } + opacity
            pbr.metallicFactor = (mtl.metallic ?: if (metallicMapped) 1.0 else 0.0).coerceIn(0.0, 1.0)
            pbr.roughnessFactor = (mtl.roughness ?: if (roughnessMapped) 1.0 else blinnPhongRoughness(mtl)).coerceIn(0.0, 1.0)
            baseColor?.let { assign(pbr.editBaseColorTexture(), it, baseColorMap) }
            metallicRoughness?.let { assign(pbr.editMetallicRoughnessTexture(), it, mtl.roughnessMap ?: mtl.metallicMap) }
            val emissiveColor = if (emissive != null) doubleArrayOf(1.0, 1.0, 1.0) else mtl.emissive
            if (emissiveColor != null && emissiveColor.any { it > 0.0 }) {
                material.emissiveFactor = emissiveColor.map { it.coerceIn(0.0, 1.0) }
            }
            emissive?.let { assign(material.editEmissiveTexture(), it, mtl.emissiveMap) }
            normal?.let { texture ->
                val info = material.editNormalTexture()
                assign(info, texture, mtl.normalMap)
                mtl.normalMap?.bumpScale?.takeIf { it != 1.0 }?.let { info.scale = it }
            }
            occlusion?.let { assign(material.editOcclusionTexture(), it, mtl.ambientMap) }
            material.alphaMode = if (transparent) AlphaMode.BLEND else AlphaMode.OPAQUE
            material.doubleSided = transparent || context.options.doubleSided
        }
    }

    /**
     * Returns the base color texture and whether it carries the material's opacity map. A `map_d` that
     * names the `map_Kd` file is assumed to use its alpha channel; another file is packed into the alpha
     * channel when images can be decoded and is otherwise reported and ignored.
     */
    private fun baseColorTexture(mtl: MtlMaterial): Pair<Texture?, Boolean> {
        val diffuse = mtl.diffuseMap
        val alpha = mtl.alphaMap ?: return diffuse?.let(textures::texture) to false
        if (diffuse != null && diffuse.key == alpha.key) return textures.texture(diffuse).let { it to (it != null) }
        if (!context.options.packTextures) {
            context.warn("unpacked-texture", alpha.source, alpha.line, "Ignored '${alpha.reference}': packing is disabled")
            return diffuse?.let(textures::texture) to false
        }
        val alphaImage = textures.decode(alpha) ?: return diffuse?.let(textures::texture) to false
        val colorImage = diffuse?.let { textures.decode(it) ?: return textures.texture(it) to false }
        val channel = alpha.channel ?: defaultChannel(alphaImage)
        val key = "${diffuse?.key ?: "white"}+alpha(${alpha.key},$channel)"
        val texture = textures.texture(key, (diffuse ?: alpha).clamp) {
            ImageCodec.combineAlpha(colorImage, alphaImage, channel)
        }
        return texture to (texture != null)
    }

    /**
     * Packs `map_Pm` into blue and `map_Pr` into green. Returns null when neither is present, when packing
     * is disabled or when a map cannot be decoded; those cases are reported.
     */
    private fun metallicRoughnessTexture(mtl: MtlMaterial): Texture? {
        val metallic = mtl.metallicMap
        val roughness = mtl.roughnessMap
        val first = metallic ?: roughness ?: return null
        if (!context.options.packTextures) {
            context.warn("unpacked-texture", first.source, first.line, "Ignored '${first.reference}': packing is disabled")
            return null
        }
        val metallicImage = metallic?.let { textures.decode(it) ?: return null }
        val roughnessImage = roughness?.let { textures.decode(it) ?: return null }
        val metallicChannel = metallic?.channel ?: TextureChannel.LUMINANCE
        val roughnessChannel = roughness?.channel ?: TextureChannel.LUMINANCE
        val key = "metallic(${metallic?.key},$metallicChannel)+roughness(${roughness?.key},$roughnessChannel)"
        return textures.texture(key, first.clamp) {
            ImageCodec.combineMetallicRoughness(metallicImage, metallicChannel, roughnessImage, roughnessChannel)
        }
    }

    /** Uses the alpha channel of images that have one and luminance otherwise. */
    private fun defaultChannel(image: BufferedImage): TextureChannel =
        if (image.colorModel.hasAlpha()) TextureChannel.MATTE else TextureChannel.LUMINANCE

    /**
     * Derives roughness from a Blinn-Phong exponent: `1 - Ns / 1000`, further reduced in proportion to the
     * specular intensity when `Ks` is almost black, so that dull materials stay rough.
     */
    private fun blinnPhongRoughness(mtl: MtlMaterial): Double {
        val specular = mtl.specular ?: doubleArrayOf(0.0, 0.0, 0.0)
        val intensity = specular[0] * 0.2125 + specular[1] * 0.7154 + specular[2] * 0.0721
        var roughness = (1.0 - (mtl.shininess ?: 0.0) / 1000.0).coerceIn(0.0, 1.0)
        if (intensity < 0.1) roughness *= 1.0 - intensity
        return roughness
    }

    /**
     * Points [info] at [texture] and, when [map] has a non-identity `-o` or `-s`, adds the equivalent
     * `KHR_texture_transform`. The V offset accounts for the flipped V axis of glTF texture coordinates.
     */
    private fun assign(info: TextureInfo, texture: Texture, map: MtlTexture?) {
        info.index = texture
        if (map == null) return
        val (offsetU, offsetV) = map.offset
        val (scaleU, scaleV) = map.scale
        if (offsetU == 0.0 && offsetV == 0.0 && scaleU == 1.0 && scaleV == 1.0) return
        val transform = info.editExtension("KHR_texture_transform")
        transform.putArray("offset").add(offsetU).add(1.0 - scaleV - offsetV)
        transform.putArray("scale").add(scaleU).add(scaleV)
    }
}
