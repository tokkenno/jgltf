package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.model.GltfDocument
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Applies the binary changes of a [BinaryPlan] to a migrated document.
 *
 * It computes the bounds that glTF 2.0 requires for `POSITION` and animation inputs, rewrites `JOINTS_n`
 * data stored with other component types as unsigned shorts, and folds each skin's bind shape matrix into
 * its inverse bind matrices, since glTF 2.0 has no bind shape matrix. Rewritten data goes to one new buffer
 * embedded as a data URI; the original data is left in place.
 *
 * @param document migrated document, read through its typed accessors; its JSON is changed in place.
 * @param plan changes collected by the structural migration.
 * @param log receives the data that could not be rewritten.
 */
internal class BinaryMigration(private val document: GltfDocument, private val plan: BinaryPlan, private val log: MigrationLog) {
    private val data = ByteArrayOutputStream()
    private val newViews = mutableListOf<ObjectNode>()

    /** Applies the plan. Accessors that cannot be decoded are reported and left unchanged. */
    fun run() {
        for (index in plan.positions + plan.animationInputs) bounds(index)
        for (index in plan.joints) joints(index)
        for ((skin, entry) in plan.bindShapes) bindShape(skin, entry.first, entry.second)
        if (data.size() == 0) return
        val buffers = document.json.withArrayProperty("buffers")
        val bufferIndex = buffers.size()
        buffers.addObject().put("byteLength", data.size()).put("uri", GltfIo.dataUri("application/octet-stream", data.toByteArray()))
        newViews.forEach { it.put("buffer", bufferIndex) }
    }

    /** Computes missing `min` and `max` of an accessor. */
    private fun bounds(index: Int) {
        val accessor = document.accessors.getOrNull(index) ?: return
        if (accessor.json.has("min") && accessor.json.has("max")) return
        val values = decode(index) ?: return
        val components = values.size / (accessor.count ?: return)
        val min = DoubleArray(components) { Double.POSITIVE_INFINITY }
        val max = DoubleArray(components) { Double.NEGATIVE_INFINITY }
        values.forEachIndexed { i, value ->
            val c = i % components
            if (value < min[c]) min[c] = value
            if (value > max[c]) max[c] = value
        }
        accessor.min = min.toList()
        accessor.max = max.toList()
    }

    /** Rewrites a `JOINTS_n` accessor that is not stored as unsigned bytes or shorts. */
    private fun joints(index: Int) {
        val accessor = document.accessors.getOrNull(index) ?: return
        if (accessor.json.path("componentType").asInt() in setOf(UNSIGNED_BYTE, UNSIGNED_SHORT)) return
        val values = decode(index) ?: return
        if (values.any { it < 0 || it > 65535 || it != Math.floor(it) }) {
            log.error(plan.accessorPaths[index], "JOINT_INDICES", "Joint indices must be integers between 0 and 65535")
            return
        }
        val bytes = ByteBuffer.allocate(values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { bytes.putShort(it.toInt().toShort()) }
        point(accessor.json, append(bytes.array(), ARRAY_BUFFER), UNSIGNED_SHORT)
    }

    /** Multiplies the inverse bind matrices of a skin by its bind shape matrix in a new accessor. */
    private fun bindShape(skin: Int, bindShape: DoubleArray, path: String) {
        val node = document.json.path("skins").get(skin) as? ObjectNode ?: return
        val joints = node.path("joints").size()
        val inverse = node.get("inverseBindMatrices")?.intValue()
        val matrices = if (inverse == null) DoubleArray(joints * 16) { IDENTITY[it % 16] } else decode(inverse) ?: return
        if (matrices.size < joints * 16) {
            log.error(path, "BIND_SHAPE_MATRIX", "There are fewer inverse bind matrices than joints; bindShapeMatrix was dropped")
            return
        }
        val bytes = ByteBuffer.allocate(joints * 64).order(ByteOrder.LITTLE_ENDIAN)
        for (joint in 0 until joints) {
            for (column in 0 until 4) {
                for (row in 0 until 4) {
                    var sum = 0.0
                    for (k in 0 until 4) sum += matrices[joint * 16 + k * 4 + row] * bindShape[column * 4 + k]
                    bytes.putFloat(sum.toFloat())
                }
            }
        }
        val accessors = document.json.withArrayProperty("accessors")
        val accessor = accessors.addObject().put("count", joints).put("type", "MAT4")
        point(accessor, append(bytes.array(), null), FLOAT)
        node.put("inverseBindMatrices", accessors.size() - 1)
    }

    /** Points an accessor at the start of a new view with a new component type. */
    private fun point(accessor: ObjectNode, view: Int, componentType: Int) {
        accessor.put("bufferView", view).put("componentType", componentType)
        accessor.remove("byteOffset")
        accessor.remove("normalized")
    }

    /** Decodes an accessor, reporting the source accessor if its data cannot be read. */
    private fun decode(index: Int): DoubleArray? = try {
        document.accessors[index].readComponents()
    } catch (e: IOException) {
        log.error(plan.accessorPaths.getOrElse(index) { "/accessors" }, "ACCESSOR_DATA", "Cannot read accessor data: ${e.message}")
        null
    }

    /** Appends aligned bytes to the new buffer and returns the index of a new view over them. */
    private fun append(bytes: ByteArray, target: Int?): Int {
        repeat((4 - data.size() % 4) % 4) { data.write(0) }
        val views = document.json.withArrayProperty("bufferViews") as ArrayNode
        val view = views.addObject().put("byteOffset", data.size()).put("byteLength", bytes.size)
        target?.let { view.put("target", it) }
        data.writeBytes(bytes)
        newViews += view
        return views.size() - 1
    }

    private companion object {
        const val UNSIGNED_BYTE = 5121
        const val UNSIGNED_SHORT = 5123
        const val FLOAT = 5126
        const val ARRAY_BUFFER = 34962

        /** Column-major 4×4 identity. */
        val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)
    }
}
