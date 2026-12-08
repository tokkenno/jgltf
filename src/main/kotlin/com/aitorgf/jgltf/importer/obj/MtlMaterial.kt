package com.aitorgf.jgltf.importer.obj

/**
 * Values of one `newmtl` block. Absent statements are null so the converter can apply its defaults.
 *
 * @property name material name used by `usemtl`.
 * @property source MTL resource that declares the material.
 * @property line one-based line of the `newmtl` statement.
 */
internal class MtlMaterial(val name: String, val source: String, val line: Int) {
    /** `Ka`: ambient color. */
    var ambient: DoubleArray? = null

    /** `Kd`: diffuse color. */
    var diffuse: DoubleArray? = null

    /** `Ks`: specular color. */
    var specular: DoubleArray? = null

    /** `Ke`: emissive color. */
    var emissive: DoubleArray? = null

    /** `Ns`: specular exponent, usually between 0 and 1000. */
    var shininess: Double? = null

    /** `d`, or `1 - Tr`: opacity. */
    var alpha: Double? = null

    /** `Pr`: PBR roughness. */
    var roughness: Double? = null

    /** `Pm`: PBR metalness. */
    var metallic: Double? = null

    /** `map_Ka`: ambient map, used as occlusion. */
    var ambientMap: MtlTexture? = null

    /** `map_Kd`: diffuse map, used as base color. */
    var diffuseMap: MtlTexture? = null

    /** `map_Ks`: specular color map, which has no metallic-roughness equivalent. */
    var specularMap: MtlTexture? = null

    /** `map_Ns`: specular exponent map, which has no metallic-roughness equivalent. */
    var shininessMap: MtlTexture? = null

    /** `map_d`: opacity map. */
    var alphaMap: MtlTexture? = null

    /** `map_Ke`: emissive map. */
    var emissiveMap: MtlTexture? = null

    /** `norm`, `map_Bump` or `bump`: normal map. */
    var normalMap: MtlTexture? = null

    /** `map_Pr`: roughness map. */
    var roughnessMap: MtlTexture? = null

    /** `map_Pm`: metalness map. */
    var metallicMap: MtlTexture? = null
}
