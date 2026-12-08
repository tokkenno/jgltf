package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.Buffer
import com.aitorgf.jgltf.model.buffer.BufferTarget
import com.aitorgf.jgltf.model.buffer.BufferView
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes geometry and images into a single buffer and creates their buffer views and accessors.
 * Every view starts at a multiple of four bytes.
 *
 * @param document document that receives the views and accessors.
 * @param buffer buffer descriptor whose byte length [finish] sets.
 */
internal class BinaryBuilder(private val document: GltfDocument, private val buffer: Buffer) {
    private val output = ByteArrayOutputStream()

    /** Appends [bytes] after padding and returns a view of them with an optional [target]. */
    fun view(bytes: ByteArray, target: BufferTarget?): BufferView {
        pad()
        val offset = output.size()
        output.write(bytes)
        return document.bufferViews.add {
            it.buffer = buffer
            if (offset > 0) it.byteOffset = offset
            it.byteLength = bytes.size
            it.target = target
        }
    }

    /**
     * Stores float vertex data as an accessor of [type]. When [bounds] is true, the accessor receives the
     * per-component minimum and maximum, which glTF requires for positions.
     */
    fun floats(values: FloatArray, type: AccessorType, bounds: Boolean = false): Accessor {
        val bytes = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach(bytes::putFloat)
        val width = type.componentCount
        val view = view(bytes.array(), BufferTarget.ARRAY_BUFFER)
        return document.accessors.add { accessor ->
            accessor.bufferView = view
            accessor.componentType = ComponentType.FLOAT
            accessor.count = values.size / width
            accessor.type = type
            if (bounds) {
                val min = DoubleArray(width) { Double.POSITIVE_INFINITY }
                val max = DoubleArray(width) { Double.NEGATIVE_INFINITY }
                for (i in values.indices) {
                    val component = i % width
                    val value = values[i].toDouble()
                    if (value < min[component]) min[component] = value
                    if (value > max[component]) max[component] = value
                }
                accessor.min = min.toList()
                accessor.max = max.toList()
            }
        }
    }

    /**
     * Stores vertex indices as unsigned shorts when [vertexCount] leaves 65535 free for primitive restart,
     * and as unsigned ints otherwise.
     */
    fun indices(values: IntArray, vertexCount: Int): Accessor {
        val short = vertexCount <= 65535
        val type = if (short) ComponentType.UNSIGNED_SHORT else ComponentType.UNSIGNED_INT
        val bytes = ByteBuffer.allocate(values.size * type.byteSize).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { if (short) bytes.putShort(it.toShort()) else bytes.putInt(it) }
        val view = view(bytes.array(), BufferTarget.ELEMENT_ARRAY_BUFFER)
        return document.accessors.add {
            it.bufferView = view
            it.componentType = type
            it.count = values.size
            it.type = AccessorType.SCALAR
        }
    }

    /** Pads the data to a multiple of four bytes, records the buffer length and returns the bytes. */
    fun finish(): ByteArray {
        pad()
        buffer.byteLength = output.size()
        return output.toByteArray()
    }

    /** Appends zero bytes until the length is a multiple of four. */
    private fun pad() {
        while (output.size() % 4 != 0) output.write(0)
    }
}
