package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.model.GltfDocument
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.cos
import kotlin.math.sin

/** Builds small glTF 2.0 documents and meshes for the simplification tests. */
object TestDocuments {
    private val mapper = ObjectMapper()

    /**
     * Returns a grid of `n × n` quads over the unit square, with z given by [height] and `TEXCOORD_0` equal to
     * (x, y) plus [uOffset] for vertices whose column is at or after [seamColumn]. Vertices on the seam column
     * are duplicated so that each side has its own texture coordinates.
     */
    fun grid(n: Int, height: (Double, Double) -> Double = { _, _ -> 0.0 }, seamColumn: Int = Int.MAX_VALUE, uOffset: Float = 0f): TestPrimitive {
        val positions = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val index = HashMap<Triple<Int, Int, Int>, Int>()
        /** Returns the vertex of grid point (i, j) on [side] of the seam. */
        fun vertex(i: Int, j: Int, side: Int): Int = index.getOrPut(Triple(i, j, side)) {
            val x = i.toDouble() / n
            val y = j.toDouble() / n
            positions += x.toFloat(); positions += y.toFloat(); positions += height(x, y).toFloat()
            uvs += x.toFloat() + if (side == 1) uOffset else 0f; uvs += y.toFloat()
            positions.size / 3 - 1
        }
        val indices = mutableListOf<Int>()
        for (i in 0 until n) for (j in 0 until n) {
            val side = if (i >= seamColumn) 1 else 0
            val a = vertex(i, j, side); val b = vertex(i + 1, j, side); val c = vertex(i + 1, j + 1, side); val d = vertex(i, j + 1, side)
            indices += listOf(a, b, c, a, c, d)
        }
        return TestPrimitive(positions.toFloatArray(), indices.toIntArray(), mapOf("TEXCOORD_0" to ("VEC2" to uvs.toFloatArray())))
    }

    /** Returns a closed UV sphere of radius 1 with `NORMAL` and `TEXCOORD_0`, welded except along its seam. */
    fun sphere(rings: Int, segments: Int): TestPrimitive {
        val positions = mutableListOf<Float>()
        val normals = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        for (r in 0..rings) for (s in 0..segments) {
            val theta = Math.PI * r / rings
            val phi = 2 * Math.PI * s / segments
            val x = (sin(theta) * cos(phi)).toFloat(); val y = cos(theta).toFloat(); val z = (sin(theta) * sin(phi)).toFloat()
            positions += x; positions += y; positions += z
            normals += x; normals += y; normals += z
            uvs += s.toFloat() / segments; uvs += r.toFloat() / rings
        }
        val indices = mutableListOf<Int>()
        for (r in 0 until rings) for (s in 0 until segments) {
            val a = r * (segments + 1) + s; val b = a + segments + 1
            if (r != 0) indices += listOf(a, a + 1, b)
            if (r != rings - 1) indices += listOf(a + 1, b + 1, b)
        }
        return TestPrimitive(
            positions.toFloatArray(), indices.toIntArray(),
            mapOf("NORMAL" to ("VEC3" to normals.toFloatArray()), "TEXCOORD_0" to ("VEC2" to uvs.toFloatArray())),
        )
    }

    /**
     * Returns a document with one mesh per entry of [meshes], one node per mesh in a scene, and the
     * geometry in a single embedded buffer. [extra] is merged into the root JSON object.
     */
    fun document(meshes: List<List<TestPrimitive>>, extra: String = "{}"): GltfDocument {
        val body = ByteArrayOutputStream()
        val root = mapper.createObjectNode()
        root.putObject("asset").put("version", "2.0")
        val views = root.putArray("bufferViews")
        val accessors = root.putArray("accessors")
        /** Stores floats and returns the accessor index. */
        fun floats(values: FloatArray, type: String, bounds: Boolean): Int {
            val bytes = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            values.forEach(bytes::putFloat)
            views.addObject().put("buffer", 0).put("byteOffset", body.size()).put("byteLength", values.size * 4)
            body.write(bytes.array())
            val accessor = accessors.addObject().put("bufferView", views.size() - 1).put("componentType", 5126)
            val width = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4).getValue(type)
            accessor.put("count", values.size / width).put("type", type)
            if (bounds) {
                val min = accessor.putArray("min")
                val max = accessor.putArray("max")
                for (c in 0 until width) {
                    min.add((c until values.size step width).minOf { values[it] }.toDouble())
                    max.add((c until values.size step width).maxOf { values[it] }.toDouble())
                }
            }
            return accessors.size() - 1
        }
        val meshArray = root.putArray("meshes")
        val nodes = root.putArray("nodes")
        meshes.forEachIndexed { m, primitives ->
            val primitivesJson = meshArray.addObject().putArray("primitives")
            for (primitive in primitives) {
                val json = primitivesJson.addObject()
                val attributes = json.putObject("attributes")
                attributes.put("POSITION", floats(primitive.positions, "VEC3", true))
                for ((name, value) in primitive.attributes) attributes.put(name, floats(value.second, value.first, false))
                primitive.indices?.let { indices ->
                    val bytes = ByteBuffer.allocate(indices.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                    indices.forEach(bytes::putInt)
                    views.addObject().put("buffer", 0).put("byteOffset", body.size()).put("byteLength", indices.size * 4)
                    body.write(bytes.array())
                    json.put("indices", accessors.addObject().put("bufferView", views.size() - 1)
                        .put("componentType", 5125).put("count", indices.size).put("type", "SCALAR").let { accessors.size() - 1 })
                }
                primitive.mode?.let { json.put("mode", it) }
                primitive.extensions?.let { json.set<ObjectNode>("extensions", mapper.readTree(it)) }
                if (primitive.targets.isNotEmpty()) {
                    val targets = json.putArray("targets")
                    for (target in primitive.targets) {
                        val targetJson = targets.addObject()
                        for ((name, value) in target) targetJson.put(name, floats(value.second, value.first, name == "POSITION"))
                    }
                }
            }
            nodes.addObject().put("mesh", m)
        }
        root.putArray("scenes").addObject().putArray("nodes").apply { repeat(meshes.size) { add(it) } }
        root.put("scene", 0)
        root.putArray("buffers").addObject().put("byteLength", body.size())
            .put("uri", "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(body.toByteArray()))
        mapper.readTree(extra).properties().forEach { (key, value) -> root.set<ObjectNode>(key, value) }
        return Gltf.read(mapper.writeValueAsBytes(root).inputStream())
    }
}
