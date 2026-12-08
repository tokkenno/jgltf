package com.aitorgf.jgltf.migration

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import kotlin.math.pow

/**
 * Approximates glTF 1.0 materials with glTF 2.0 metallic-roughness materials, as gltf-pipeline does.
 *
 * glTF 1.0 materials are shader parameters, so they cannot be converted in general. Materials with
 * `KHR_materials_common` use its values: `diffuse` becomes the base color, `emission` (or else `ambient`)
 * the emissive input, `transparency` the base color alpha, and `CONSTANT` becomes `KHR_materials_unlit`.
 * Other materials use the technique parameter values overridden by the material values, matched by name
 * without a `u_` prefix: `diffuse`, `tex`, `diffuse_tex` and `diffuse_mat` give the base color, `emission`
 * and `emissive` the emissive input and `transparency` the alpha. Enabled `BLEND` selects blending and
 * disabled `CULL_FACE` makes the material double sided. Colors are converted from sRGB to linear. Every
 * converted material is a non-metallic, fully rough dielectric. Values without an equivalent are reported.
 *
 * @param log receives the losses.
 * @param techniques source techniques by ID.
 * @param textureIndex returns the glTF 2.0 index of a texture ID, reporting unknown IDs at the given path.
 * @param usedExtensions receives the names of glTF 2.0 extensions that the converted materials use.
 */
internal class MaterialMigration(
    private val log: MigrationLog,
    private val techniques: Map<String, ObjectNode>,
    private val textureIndex: (JsonNode, String) -> Int?,
    private val usedExtensions: MutableSet<String>,
) {
    /** Converts [material] into [target], naming it [id] if the source material has no name. */
    fun migrate(material: LegacyObject, id: String, target: ObjectNode) {
        val common = material.node.path("extensions").get(COMMON) as? ObjectNode
        val technique = material.take("technique")?.textValue()
        val values = material.take("values") as? ObjectNode
        val pbr = target.putObject("pbrMetallicRoughness").put("metallicFactor", 0.0).put("roughnessFactor", 1.0)
        if (common != null) {
            fromCommon(common, "${material.pointerTo("extensions")}/$COMMON", target, pbr)
        } else {
            fromTechnique(technique, values, material, target, pbr)
        }
        material.finish(target, defaultName = id, handledExtensions = setOf(COMMON))
    }

    /** Converts the values of a `KHR_materials_common` payload found at [path]. */
    private fun fromCommon(common: ObjectNode, path: String, target: ObjectNode, pbr: ObjectNode) {
        val values = common.path("values")
        val ignored = mutableListOf<String>()
        if (common.path("technique").asText() == "CONSTANT") {
            target.putObject("extensions").putObject(UNLIT)
            usedExtensions += UNLIT
            (values.get("emission") ?: values.get("ambient"))?.let { baseColor(it, "$path/values", pbr) }
            values.fieldNames().forEach { if (it != "emission" && it != "ambient" && it != "transparency") ignored += it }
        } else {
            values.get("diffuse")?.let { baseColor(it, "$path/values/diffuse", pbr) }
            (values.get("emission") ?: values.get("ambient"))?.let { emissive(it, "$path/values", target) }
            values.fieldNames().forEach { if (it !in setOf("diffuse", "emission", "ambient", "transparency")) ignored += it }
        }
        values.get("transparency")?.takeIf(JsonNode::isNumber)?.let { alpha(pbr, it.doubleValue()) }
        common.get("doubleSided")?.takeIf(JsonNode::isBoolean)?.let { target.put("doubleSided", it.booleanValue()) }
        common.get("transparent")?.takeIf(JsonNode::isBoolean)?.let {
            target.put("alphaMode", if (it.booleanValue()) "BLEND" else "OPAQUE")
        }
        report(path, ignored)
    }

    /** Converts technique parameter values, overridden by the material values, and render states. */
    private fun fromTechnique(id: String?, values: ObjectNode?, material: LegacyObject, target: ObjectNode, pbr: ObjectNode) {
        val technique = id?.let { techniques[it] }
        if (id != null && technique == null) {
            log.error(material.pointerTo("technique"), "INVALID_REFERENCE", "Unknown technique $id")
        }
        val merged = LinkedHashMap<String, Pair<JsonNode, String>>()
        (technique?.path("parameters") as? ObjectNode)?.properties()?.forEach { (name, parameter) ->
            parameter.get("value")?.let { merged[name] = it to "/techniques/$id/parameters/$name/value" }
        }
        values?.properties()?.forEach { (name, value) -> merged[name] = value to "${material.pointerTo("values")}/$name" }
        val ignored = mutableListOf<String>()
        var transparency: Double? = null
        for ((name, entry) in merged) {
            val (value, path) = entry
            when (name.lowercase().removePrefix("u_")) {
                "diffuse", "tex", "diffuse_tex", "diffuse_mat", "basecolor" -> baseColor(value, path, pbr)
                "emission", "emissive" -> emissive(value, path, target)
                "transparency" -> transparency = value.takeIf(JsonNode::isNumber)?.doubleValue()
                else -> ignored += name
            }
        }
        transparency?.let { alpha(pbr, it) }
        val states = technique?.get("states")
        if (states != null) {
            val enabled = states.path("enable").mapNotNull { it.takeIf(JsonNode::isInt)?.intValue() }
            if (BLEND in enabled) target.put("alphaMode", "BLEND")
            if (CULL_FACE !in enabled) target.put("doubleSided", true)
        }
        report(material.pointerTo("values"), ignored)
    }

    /** Sets the base color factor from an sRGB color or the base color texture from a texture ID. */
    private fun baseColor(value: JsonNode, path: String, pbr: ObjectNode) {
        color(value)?.let { rgba ->
            val factor = pbr.putArray("baseColorFactor")
            rgba.take(3).forEach { factor.add(linear(it)) }
            factor.add(rgba.getOrElse(3) { 1.0 })
            return
        }
        texture(value, path)?.let { pbr.putObject("baseColorTexture").put("index", it) }
    }

    /** Sets the emissive factor from an sRGB color or the emissive texture from a texture ID. */
    private fun emissive(value: JsonNode, path: String, target: ObjectNode) {
        color(value)?.let { rgba ->
            val factor = target.putArray("emissiveFactor")
            rgba.take(3).forEach { factor.add(linear(it).coerceIn(0.0, 1.0)) }
            return
        }
        texture(value, path)?.let { target.putObject("emissiveTexture").put("index", it) }
    }

    /** Multiplies the alpha of the base color factor, creating a white factor if necessary. */
    private fun alpha(pbr: ObjectNode, transparency: Double) {
        val factor = pbr.get("baseColorFactor") as? ArrayNode
            ?: pbr.putArray("baseColorFactor").add(1.0).add(1.0).add(1.0).add(1.0)
        factor.set(3, factor.numberNode((factor[3].doubleValue() * transparency).coerceIn(0.0, 1.0)))
    }

    /** Returns three or four numbers of a color value, or null if the value is not a color. */
    private fun color(value: JsonNode): List<Double>? =
        value.takeIf { it.isArray && it.size() in 3..4 && it.all(JsonNode::isNumber) }?.map { it.doubleValue() }

    /** Returns the glTF 2.0 index of a texture ID value, or null if the value is not a texture ID. */
    private fun texture(value: JsonNode, path: String): Int? = if (value.isTextual) textureIndex(value, path) else null

    /** Reports the parameters of a material that have no metallic-roughness equivalent. */
    private fun report(path: String, ignored: List<String>) {
        if (ignored.isNotEmpty()) {
            log.warning(path, "MATERIAL_APPROXIMATED", "Ignored values without a metallic-roughness equivalent: ${ignored.joinToString()}")
        }
    }

    /** Converts an sRGB component to linear. */
    private fun linear(srgb: Double): Double =
        if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)

    private companion object {
        const val COMMON = "KHR_materials_common"
        const val UNLIT = "KHR_materials_unlit"
        const val BLEND = 3042
        const val CULL_FACE = 2884
    }
}
