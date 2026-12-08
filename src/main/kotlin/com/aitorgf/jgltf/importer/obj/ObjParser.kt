package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import java.io.IOException
import java.io.InputStream
import kotlin.math.sqrt

/**
 * Parses Wavefront OBJ geometry into objects, groups and primitives.
 *
 * Objects (`o`) become nodes, groups (`g`) become meshes and each combination of material, topology and
 * available attributes becomes a primitive. Faces are triangulated, `l` statements become line segments and
 * `p` statements become points. Indices may be negative, relative to the last vertex read. Texture
 * coordinates are flipped to the glTF convention and geometry is rotated to +Y up.
 *
 * Lines are scanned in place with a [LineCursor] and face references are kept in reusable arrays, so that
 * the frequent `v`, `vt`, `vn` and `f` statements allocate nothing beyond the stored values.
 *
 * @param context receives warnings about skipped statements.
 * @param source name of the parsed resource, used in messages.
 */
internal class ObjParser(private val context: ImportContext, private val source: String) {
    private val whitespace = Regex("\\s+")
    private val cursor = LineCursor()
    private val values = DoubleArray(7)
    private val positions = FloatArrayBuilder()
    private val normals = FloatArrayBuilder()
    private val uvs = FloatArrayBuilder()
    private var colors: FloatArrayBuilder? = null
    private var refPositions = IntArray(16)
    private var refUvs = IntArray(16)
    private var refNormals = IntArray(16)
    private var refVertices = IntArray(16)
    private val nodes = mutableListOf<ObjNode>()
    private val libraries = LinkedHashSet<String>()
    private val unsupported = HashSet<String>()
    private val undefinedAttributes = HashSet<String>()
    private var material: String? = null
    private var usesMaterials = false
    private var node = ObjNode(null).also(nodes::add)
    private var mesh = node.mesh(null)
    private var degenerateCount = 0
    private var firstDegenerateLine = 0

    /**
     * Reads the OBJ text until the end of [input] without closing it.
     *
     * @throws IOException if a number is malformed, an index is zero or out of range, or no face, line or
     * point remains after parsing.
     */
    fun parse(input: InputStream): ObjModel {
        SourceLines.read(input, ::parseLine)
        if (degenerateCount > 0) {
            context.warn(
                "degenerate-face", source, firstDegenerateLine,
                "Skipped $degenerateCount elements without enough vertices or without area",
            )
        }
        val cleaned = clean()
        if (cleaned.isEmpty()) throw IOException("$source has no faces, lines or points")
        return ObjModel(cleaned, libraries.toList(), usesMaterials)
    }

    /** Dispatches one logical line by its keyword. Keywords are matched without regard to case. */
    private fun parseLine(line: Int, text: String) {
        cursor.reset(text)
        if (!cursor.skipWhitespace() || text[cursor.position] == '#') return
        val start = cursor.position
        val end = cursor.tokenEnd()
        cursor.position = end

        /** Tells whether the keyword is [name], ignoring case. */
        fun keyword(name: String) = end - start == name.length && text.regionMatches(start, name, 0, name.length, true)

        try {
            when {
                keyword("v") -> vertex(line)
                keyword("vt") -> uv(line)
                keyword("vn") -> normal(line)
                keyword("f") || keyword("fo") -> element(PrimitiveMode.TRIANGLES, line)
                keyword("l") -> element(PrimitiveMode.LINES, line)
                keyword("p") -> element(PrimitiveMode.POINTS, line)
                else -> statement(text.substring(start, end), cursor.rest(), line)
            }
        } catch (error: NumberFormatException) {
            fail(line, "Invalid number '${error.message}'")
        }
    }

    /** Handles the infrequent statements that name objects, groups and materials. */
    private fun statement(keyword: String, rest: String, line: Int) {
        when (keyword.lowercase()) {
            "o" -> {
                node = ObjNode(rest.ifEmpty { null }).also(nodes::add)
                mesh = node.mesh(null)
            }
            "g" -> mesh = node.mesh(rest.ifEmpty { null })
            "usemtl" -> {
                material = rest.ifEmpty { null }
                usesMaterials = true
            }
            "mtllib" -> libraries += libraryNames(rest)
            "s", "mg", "lod", "bevel", "c_interp", "d_interp", "shadow_obj", "trace_obj" -> Unit
            else -> if (unsupported.add(keyword)) {
                context.warn("unsupported-statement", source, line, "Ignored unsupported OBJ statement '$keyword'")
            }
        }
    }

    /** Reads up to seven numbers from the rest of the line into [values] and returns how many were read. */
    private fun readValues(): Int {
        var count = 0
        while (count < values.size && cursor.skipWhitespace()) values[count++] = cursor.nextDouble()
        return count
    }

    /** Stores a position and, when six values are present, its RGB color. */
    private fun vertex(line: Int) {
        val count = readValues()
        if (count < 3) fail(line, "A vertex needs three coordinates")
        addRotated(positions, values[0], values[1], values[2])
        val existing = colors
        if (count == 6) {
            val target = existing ?: FloatArrayBuilder().also { created ->
                repeat(positions.size - 3) { created.add(Float.NaN) }
                colors = created
            }
            for (i in 3 until 6) target.add(values[i].toFloat())
        } else if (existing != null) {
            repeat(3) { existing.add(Float.NaN) }
        }
    }

    /** Stores a texture coordinate, defaulting V to zero and flipping it so that V points down. */
    private fun uv(line: Int) {
        val count = readValues()
        if (count == 0) fail(line, "A texture coordinate needs at least one value")
        uvs.add(values[0].toFloat())
        uvs.add((1.0 - if (count > 1) values[1] else 0.0).toFloat())
    }

    /** Stores a rotated unit normal. A zero vector is replaced by +Z before rotation. */
    private fun normal(line: Int) {
        if (readValues() < 3) fail(line, "A normal needs three components")
        val length = sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2])
        if (length == 0.0 || !length.isFinite()) addRotated(normals, 0.0, 0.0, 1.0)
        else addRotated(normals, values[0] / length, values[1] / length, values[2] / length)
    }

    /**
     * Appends a vector rotated by the configured up axis so that the result uses +Y as up. Negated
     * components add zero so that a zero coordinate stays positive zero.
     */
    private fun addRotated(target: FloatArrayBuilder, x: Double, y: Double, z: Double) {
        when (context.options.upAxis) {
            UpAxis.X -> { target.add((-y + 0.0).toFloat()); target.add(x.toFloat()); target.add(z.toFloat()) }
            UpAxis.Y -> { target.add(x.toFloat()); target.add(y.toFloat()); target.add(z.toFloat()) }
            UpAxis.Z -> { target.add(x.toFloat()); target.add(z.toFloat()); target.add((-y + 0.0).toFloat()) }
        }
    }

    /** Tells whether the position at a zero-based index carries a vertex color. */
    private fun hasColor(position: Int): Boolean = colors?.let { !it[position * 3].isNaN() } ?: false

    /**
     * Adds a face, polyline or point list to the primitive that matches the active material and the
     * attributes present on all of its vertices.
     */
    private fun element(mode: PrimitiveMode, line: Int) {
        var count = 0
        while (cursor.skipWhitespace()) {
            if (count == refPositions.size) growReferences()
            val start = cursor.position
            val end = cursor.tokenEnd()
            cursor.position = end
            reference(start, end, count++, line)
        }
        val minimum = when (mode) {
            PrimitiveMode.TRIANGLES -> 3
            PrimitiveMode.LINES -> 2
            else -> 1
        }
        if (count < minimum) return degenerate(line)
        var hasUv = true
        var hasNormal = true
        var hasColor = true
        for (i in 0 until count) {
            hasUv = hasUv && refUvs[i] >= 0
            hasNormal = hasNormal && refNormals[i] >= 0
            hasColor = hasColor && hasColor(refPositions[i])
        }
        val triangles = if (mode == PrimitiveMode.TRIANGLES && count > 3) {
            val points = DoubleArray(count * 3) { positions[refPositions[it / 3] * 3 + it % 3].toDouble() }
            PolygonTriangulator.triangulate(points).also { if (it.isEmpty()) return degenerate(line) }
        } else {
            null
        }
        val primitive = mesh.primitive(material, mode, hasUv, hasNormal, hasColor)
        for (i in 0 until count) {
            val position = refPositions[i]
            val uv = if (hasUv) refUvs[i] else -1
            val normal = if (hasNormal) refNormals[i] else -1
            val existing = primitive.existingVertex(position, uv, normal)
            refVertices[i] = if (existing >= 0) existing else copyVertex(position, uv, normal, primitive)
        }
        val indices = primitive.indices
        when {
            triangles != null -> for (corner in triangles) indices.add(refVertices[corner])
            mode == PrimitiveMode.LINES -> for (i in 0 until count - 1) {
                indices.add(refVertices[i])
                indices.add(refVertices[i + 1])
            }
            else -> for (i in 0 until count) indices.add(refVertices[i])
        }
    }

    /** Doubles the capacity of the reusable face reference arrays. */
    private fun growReferences() {
        val size = refPositions.size * 2
        refPositions = refPositions.copyOf(size)
        refUvs = refUvs.copyOf(size)
        refNormals = refNormals.copyOf(size)
        refVertices = refVertices.copyOf(size)
    }

    /** Counts an element that cannot produce geometry; a single summary warning is reported at the end. */
    private fun degenerate(line: Int) {
        if (degenerateCount++ == 0) firstDegenerateLine = line
    }

    /** Appends the attribute values of a new vertex to [primitive] and returns its index. */
    private fun copyVertex(position: Int, uv: Int, normal: Int, primitive: ObjPrimitive): Int {
        val index = primitive.vertexCount
        for (i in 0 until 3) primitive.positions.add(positions[position * 3 + i])
        if (primitive.hasColor) {
            val source = colors!!
            for (i in 0 until 3) primitive.colors.add(source[position * 3 + i])
        }
        if (normal >= 0) for (i in 0 until 3) primitive.normals.add(normals[normal * 3 + i])
        if (uv >= 0) for (i in 0 until 2) primitive.uvs.add(uvs[uv * 2 + i])
        return index
    }

    /**
     * Parses a `v`, `v/vt`, `v//vn` or `v/vt/vn` reference in `text[start, end)` into zero-based indices
     * stored at [slot] of the reference arrays, -1 marking an absent index. Texture coordinate and normal
     * indices are ignored, with one warning per kind, while the file has not defined any value of that
     * kind, as obj2gltf does.
     */
    private fun reference(start: Int, end: Int, slot: Int, line: Int) {
        val text = cursor.text
        val first = text.indexOf('/', start).let { if (it < 0 || it >= end) end else it }
        val second = if (first < end) text.indexOf('/', first + 1).let { if (it < 0 || it >= end) end else it } else end
        if (first == start || (second < end && text.indexOf('/', second + 1).let { it in 0 until end })) {
            fail(line, "Invalid vertex reference '${text.substring(start, end)}'")
        }
        refPositions[slot] = index(text, start, first, positions.size / 3, "position", line)
        refUvs[slot] = if (first < end) optionalIndex(text, first + 1, second, uvs.size / 2, "texture coordinate", line) else -1
        refNormals[slot] = if (second < end) optionalIndex(text, second + 1, end, normals.size / 3, "normal", line) else -1
    }

    /** Converts an optional attribute index, returning -1 when it is empty or none of its kind exist. */
    private fun optionalIndex(text: String, start: Int, end: Int, count: Int, kind: String, line: Int): Int {
        if (start >= end) return -1
        if (count == 0) {
            if (undefinedAttributes.add(kind)) {
                context.warn("undefined-attribute", source, line, "Ignored ${kind}s referenced before any is defined")
            }
            return -1
        }
        return index(text, start, end, count, kind, line)
    }

    /**
     * Converts the one-based or negative relative OBJ index in `text[start, end)` to a zero-based index
     * within [count] values.
     */
    private fun index(text: String, start: Int, end: Int, count: Int, kind: String, line: Int): Int {
        var i = start
        val negative = i < end && text[i] == '-'
        if (i < end && (text[i] == '-' || text[i] == '+')) i++
        var value = 0L
        if (i == end || end - i > 10) fail(line, "Invalid $kind index '${text.substring(start, end)}'")
        while (i < end) {
            val digit = text[i++] - '0'
            if (digit !in 0..9) fail(line, "Invalid $kind index '${text.substring(start, end)}'")
            value = value * 10 + digit
        }
        if (negative) value = -value
        val index = when {
            value > 0 -> value - 1
            value < 0 -> count + value
            else -> fail(line, "OBJ indices start at 1, found 0 for a $kind")
        }
        if (index !in 0 until count) fail(line, "The $kind index $value is out of range; $count defined so far")
        return index.toInt()
    }

    /**
     * Splits an `mtllib` argument into file names. Names may contain spaces, so the text is cut after each
     * word that ends in `.mtl`; text without such a word is a single name.
     */
    private fun libraryNames(text: String): List<String> {
        val unquoted = text.removeSurrounding("\"")
        val names = mutableListOf<String>()
        val current = StringBuilder()
        for (word in unquoted.split(whitespace).filter(String::isNotEmpty)) {
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
            if (word.endsWith(".mtl", ignoreCase = true)) {
                names += current.toString()
                current.setLength(0)
            }
        }
        if (current.isNotEmpty()) names += current.toString()
        return names
    }

    /**
     * Removes empty primitives, meshes and objects, turns named groups outside any object into nodes and
     * assigns unique default names: `Node` for objects and `<node>-Mesh` for groups.
     */
    private fun clean(): List<ObjNode> {
        val result = mutableListOf<ObjNode>()
        for (candidate in nodes) {
            candidate.meshes.forEach { it.primitives.removeAll { primitive -> primitive.indices.size == 0 } }
            candidate.meshes.removeAll { it.primitives.isEmpty() }
            if (candidate.meshes.isEmpty()) continue
            if (candidate.name == null && candidate.meshes.any { it.name != null }) {
                candidate.meshes.mapTo(result) { mesh -> ObjNode(mesh.name).also { it.meshes += mesh } }
            } else {
                result += candidate
            }
        }
        val used = HashMap<String, Int>()

        /** Returns [name], or [name] with a numeric suffix if it was already returned. */
        fun unique(name: String): String {
            val count = used[name] ?: return name.also { used[name] = 1 }
            used[name] = count + 1
            return "${name}_$count"
        }
        result.forEach { it.name = unique(it.name ?: "Node") }
        result.forEach { node -> node.meshes.forEach { it.name = unique(it.name ?: "${node.name}-Mesh") } }
        return result
    }

    /** Throws an [IOException] with the source name and line number. */
    private fun fail(line: Int, message: String): Nothing = throw IOException("$source:$line: $message")
}
