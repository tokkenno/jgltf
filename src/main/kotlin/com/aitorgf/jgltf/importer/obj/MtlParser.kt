package com.aitorgf.jgltf.importer.obj

import java.io.InputStream
import java.net.URI

/**
 * Parses an MTL material library.
 *
 * Reads Blinn-Phong colors and maps, opacity and the PBR extension statements `Pr`, `Pm`, `map_Pr`,
 * `map_Pm` and `norm`. Map options are parsed so that the file name can contain spaces; `-clamp`, `-bm`,
 * `-imfchan`, `-o` and `-s` are kept and the rest are ignored. Malformed values are reported as warnings,
 * because an unusable material should not prevent importing the geometry.
 *
 * @param context receives warnings.
 * @param base URI of the MTL file, against which map file names are resolved.
 */
internal class MtlParser(private val context: ImportContext, private val base: URI) {
    private val whitespace = Regex("\\s+")
    private val source = base.toString()
    private val materials = mutableListOf<MtlMaterial>()
    private val explicitNormals = HashSet<MtlMaterial>()
    private val unsupported = HashSet<String>()
    private var current: MtlMaterial? = null

    /** Reads the library until the end of [input] without closing it and returns its materials in order. */
    fun parse(input: InputStream): List<MtlMaterial> {
        SourceLines.read(input, ::parseLine)
        return materials
    }

    /** Dispatches one logical line by its keyword, matched without regard to case. */
    private fun parseLine(line: Int, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.startsWith('#')) return
        val keyword = trimmed.split(whitespace, limit = 2)[0]
        val rest = trimmed.substring(keyword.length).trim()
        val lower = keyword.lowercase()
        if (lower == "newmtl") {
            current = MtlMaterial(rest, source, line).also(materials::add)
            return
        }
        val material = current ?: return warn(line, "statement-outside-material", "Ignored '$keyword' before any newmtl")
        when (lower) {
            "ka" -> color(rest, line)?.let { material.ambient = it }
            "kd" -> color(rest, line)?.let { material.diffuse = it }
            "ks" -> color(rest, line)?.let { material.specular = it }
            "ke" -> color(rest, line)?.let { material.emissive = it }
            "ns" -> scalar(rest, line)?.let { material.shininess = it }
            "d" -> scalar(rest.removePrefix("-halo").trim(), line)?.let { material.alpha = it }
            "tr" -> scalar(rest, line)?.let { material.alpha = 1.0 - it }
            "pr" -> scalar(rest, line)?.let { material.roughness = it }
            "pm" -> scalar(rest, line)?.let { material.metallic = it }
            "map_ka" -> material.ambientMap = texture(rest, line)
            "map_kd" -> material.diffuseMap = texture(rest, line)
            "map_ks" -> material.specularMap = texture(rest, line)
            "map_ns" -> material.shininessMap = texture(rest, line)
            "map_d" -> material.alphaMap = texture(rest, line)
            "map_ke" -> material.emissiveMap = texture(rest, line)
            "map_pr" -> material.roughnessMap = texture(rest, line)
            "map_pm" -> material.metallicMap = texture(rest, line)
            "norm" -> {
                material.normalMap = texture(rest, line)
                explicitNormals += material
            }
            "map_bump", "bump" -> if (material !in explicitNormals) material.normalMap = texture(rest, line)
            "ni", "illum", "tf", "sharpness" -> Unit
            else -> if (unsupported.add(lower)) {
                warn(line, "unsupported-statement", "Ignored unsupported MTL statement '$keyword'")
            }
        }
    }

    /** Parses one value, or three RGB values, as a color; spectral and CIE XYZ colors are reported and skipped. */
    private fun color(text: String, line: Int): DoubleArray? {
        val tokens = text.split(whitespace).filter(String::isNotEmpty)
        val values = tokens.map { it.toDoubleOrNull() }
        if ((values.size == 1 || values.size == 3) && values.all { it != null }) {
            return DoubleArray(3) { values[if (values.size == 1) 0 else it]!! }
        }
        warn(line, "unsupported-color", "Ignored color '$text'; only RGB values are supported")
        return null
    }

    /** Parses a single number or reports the line and returns null. */
    private fun scalar(text: String, line: Int): Double? =
        text.toDoubleOrNull() ?: null.also { warn(line, "invalid-value", "Ignored invalid number '$text'") }

    /**
     * Parses a map statement: options first, then the file name, which extends to the end of the line.
     * Returns null and reports a warning when no file name remains.
     */
    private fun texture(text: String, line: Int): MtlTexture? {
        var rest = text
        var clamp = false
        var bumpScale: Double? = null
        var channel: TextureChannel? = null
        val offset = doubleArrayOf(0.0, 0.0)
        val scale = doubleArrayOf(1.0, 1.0)

        /** Removes and returns the next whitespace-delimited token of [rest]. */
        fun next(): String? {
            rest = rest.trimStart()
            if (rest.isEmpty()) return null
            val end = rest.indexOfFirst(Char::isWhitespace).let { if (it < 0) rest.length else it }
            return rest.substring(0, end).also { rest = rest.substring(end) }
        }

        /** Removes up to [limit] leading numeric tokens from [rest] and returns them. */
        fun numbers(limit: Int): List<Double> {
            val values = mutableListOf<Double>()
            while (values.size < limit) {
                val token = rest.trimStart().takeWhile { !it.isWhitespace() }
                values += token.toDoubleOrNull() ?: break
                next()
            }
            return values
        }

        while (true) {
            val option = rest.trimStart().takeWhile { !it.isWhitespace() }.lowercase()
            val arity = when (option) {
                "-blendu", "-blendv", "-cc", "-clamp", "-bm", "-boost", "-imfchan", "-texres", "-type" -> 1
                "-mm" -> 2
                "-o", "-s", "-t" -> 3
                else -> break
            }
            next()
            when (option) {
                "-clamp" -> clamp = next().equals("on", ignoreCase = true)
                "-bm" -> bumpScale = numbers(1).firstOrNull()
                "-imfchan" -> channel = next()?.let(TextureChannel::parse)
                "-o" -> numbers(arity).take(2).forEachIndexed { i, value -> offset[i] = value }
                "-s" -> numbers(arity).take(2).forEachIndexed { i, value -> scale[i] = value }
                "-t", "-mm" -> numbers(arity)
                else -> next()
            }
        }
        val reference = rest.trim().removeSurrounding("\"")
        if (reference.isEmpty()) {
            warn(line, "invalid-texture", "Ignored texture statement without a file name")
            return null
        }
        return MtlTexture(
            ObjPaths.candidates(base, reference), reference, source, line, clamp, bumpScale, channel, offset, scale,
        )
    }

    /** Records a warning at [line] of this library. */
    private fun warn(line: Int, code: String, message: String) = context.warn(code, source, line, message)
}
