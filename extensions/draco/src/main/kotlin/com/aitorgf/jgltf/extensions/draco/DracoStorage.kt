package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.BufferTarget
import com.aitorgf.jgltf.model.buffer.BufferView
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Converts between Draco's raw point arrays and ordinary glTF accessors. */
internal object DracoStorage {
    private val shapes = listOf(AccessorType.SCALAR, AccessorType.VEC2, AccessorType.VEC3, AccessorType.VEC4)

    /** Reads [accessor], preserving the raw values of normalized integer attributes. */
    fun read(accessor: Accessor): DracoAttribute {
        val type = accessor.componentType ?: throw IOException("Missing accessor component type")
        val width = accessor.type?.takeIf { it in shapes }?.componentCount ?: throw IOException("Invalid Draco accessor shape")
        val normalized = accessor.normalized == true
        val values = accessor.readRawComponents()
        if (values.any { !it.isFinite() }) throw IOException("Accessor has non-finite components")
        return DracoAttribute(width, type, normalized, values)
    }

    /** Appends a checked and optionally stored vertex accessor using [source] metadata where available. */
    fun attribute(
        document: GltfDocument,
        semantic: String,
        data: DracoAttribute,
        source: Accessor?,
        store: Boolean,
    ): Accessor = append(document, data, source, store, BufferTarget.ARRAY_BUFFER, semantic == "POSITION")

    /** Appends a scalar index accessor that can represent every decoded point index. */
    fun indices(document: GltfDocument, indices: IntArray, source: Accessor?, store: Boolean): Accessor {
        val maximum = indices.maxOrNull() ?: throw IOException("Mesh has no indices")
        val type = when {
            source?.componentType == ComponentType.UNSIGNED_INT -> ComponentType.UNSIGNED_INT
            maximum >= 65535 -> ComponentType.UNSIGNED_INT
            source?.componentType == ComponentType.UNSIGNED_BYTE && maximum < 255 -> ComponentType.UNSIGNED_BYTE
            else -> ComponentType.UNSIGNED_SHORT
        }
        return append(document, DracoAttribute(1, type, false, DoubleArray(indices.size) { indices[it].toDouble() }),
            source, store, BufferTarget.ELEMENT_ARRAY_BUFFER, false)
    }

    /** Appends a buffer view for [bytes] with an optional glTF drawing target and vertex stride. */
    fun view(document: GltfDocument, bytes: ByteArray, target: BufferTarget? = null, stride: Int? = null): BufferView {
        val buffer = document.addBuffer(bytes)
        return document.bufferViews.add {
            it.buffer = buffer
            it.byteLength = bytes.size
            it.target = target
            it.byteStride = stride
        }
    }

    /** Writes padded vertices or tightly packed indices and recomputes any declared bounds. */
    private fun append(
        document: GltfDocument,
        data: DracoAttribute,
        source: Accessor?,
        store: Boolean,
        target: BufferTarget,
        bounds: Boolean,
    ): Accessor {
        val packed = data.width * data.componentType.byteSize
        val stride = if (target == BufferTarget.ARRAY_BUFFER) (packed + 3) and -4 else packed
        val count = data.values.size / data.width
        if (count <= 0) throw IOException("Empty Draco accessor")
        val output = if (store) ByteBuffer.allocate(Math.multiplyExact(count, stride)).order(ByteOrder.LITTLE_ENDIAN) else null
        val min = DoubleArray(data.width) { Double.POSITIVE_INFINITY }
        val max = DoubleArray(data.width) { Double.NEGATIVE_INFINITY }
        for (point in 0 until count) {
            output?.position(point * stride)
            for (component in 0 until data.width) {
                val value = data.values[point * data.width + component]
                output?.let { put(it, data.componentType, value) }
                if (value < min[component]) min[component] = value
                if (value > max[component]) max[component] = value
            }
        }
        val view = output?.let { view(document, it.array(), target, stride.takeIf { stride != packed }) }
        return document.accessors.add { accessor ->
            source?.let { accessor.json.setAll<ObjectNode>(it.json.deepCopy()) }
            accessor.json.remove(listOf("sparse", "byteOffset"))
            accessor.bufferView = view
            accessor.count = count
            accessor.componentType = data.componentType
            accessor.type = shapes[data.width - 1]
            accessor.normalized = true.takeIf { data.normalized }
            if (bounds || source?.min != null) accessor.min = min.toList()
            if (bounds || source?.max != null) accessor.max = max.toList()
        }
    }

    /** Stores the raw component in the little-endian glTF buffer. */
    private fun put(buffer: ByteBuffer, type: ComponentType, value: Double) {
        when (type) {
            ComponentType.BYTE, ComponentType.UNSIGNED_BYTE -> buffer.put(value.toInt().toByte())
            ComponentType.SHORT, ComponentType.UNSIGNED_SHORT -> buffer.putShort(value.toInt().toShort())
            ComponentType.UNSIGNED_INT -> buffer.putInt(value.toLong().toInt())
            ComponentType.FLOAT -> buffer.putFloat(value.toFloat())
        }
    }
}
