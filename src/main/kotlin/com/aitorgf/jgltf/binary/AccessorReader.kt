package com.aitorgf.jgltf.binary

import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.Buffer
import com.aitorgf.jgltf.model.buffer.BufferView
import java.io.IOException
import com.aitorgf.jgltf.io.BinaryReader

/** Decodes accessor data, including matrix padding, normalization, and sparse overrides. */
internal object AccessorReader {
    private val unsignedTypes = setOf(ComponentType.UNSIGNED_BYTE, ComponentType.UNSIGNED_SHORT, ComponentType.UNSIGNED_INT)

    /** Decodes the accessor into a flat component array, optionally applying normalization. */
    fun read(accessor: Accessor, normalize: Boolean = true): DoubleArray {
        val readers = mutableMapOf<Buffer, BinaryReader>()
        try {
            return read(accessor, normalize, readers)
        } finally {
            readers.values.forEach(BinaryReader::close)
        }
    }

    /** Reads the accessor with its backing readers scoped to the public read operation. */
    private fun read(accessor: Accessor, normalize: Boolean, cache: MutableMap<Buffer, BinaryReader>): DoubleArray {
        val layout = ElementLayout(accessor.type ?: fail("Missing accessor type"), accessor.componentType ?: fail("Missing componentType"))
        val count = accessor.count?.takeIf { it > 0 } ?: fail("Invalid accessor count")
        val components = layout.type.componentCount
        if (count > Int.MAX_VALUE / components) fail("Accessor is too large to decode")
        val normalized = accessor.normalized == true && normalize
        if (accessor.normalized == true && layout.component in setOf(ComponentType.UNSIGNED_INT, ComponentType.FLOAT)) {
            fail("Invalid normalized componentType")
        }
        /** Reuses the source buffer and creates a checked view for this accessor range. */
        fun data(view: BufferView, offset: Int, size: Int, element: ElementLayout, strided: Boolean): AccessorData {
            val buffer = view.buffer ?: fail("Missing buffer")
            val bytes = cache.getOrPut(buffer) {
                val payload = accessor.document.bufferPayload(buffer) ?: fail("Buffer payload unavailable")
                val length = buffer.byteLength?.takeIf { it in 1..payload.size } ?: fail("Invalid buffer byteLength")
                payload.reader(length)
            }
            return dataRange(bytes, view, offset, size, element, strided)
        }
        val base = accessor.bufferView?.let { data(it, accessor.byteOffset ?: 0, count, layout, true) }
        if (base == null && (accessor.json.has("bufferView") || accessor.json.has("byteOffset"))) {
            fail("Invalid accessor bufferView or byteOffset")
        }
        val sparse = accessor.sparse
        val indices: AccessorData?
        val values: AccessorData?
        val indexType: ComponentType?
        val sparseCount: Int
        if (sparse != null) {
            sparseCount = sparse.count?.takeIf { it in 1..count } ?: fail("Invalid sparse count")
            val indexInfo = sparse.indices ?: fail("Missing sparse indices")
            val valueInfo = sparse.values ?: fail("Missing sparse values")
            indexType = indexInfo.componentType?.takeIf { it in unsignedTypes } ?: fail("Invalid sparse index componentType")
            indices = data(indexInfo.bufferView ?: fail("Missing sparse indices bufferView"),
                indexInfo.byteOffset ?: 0, sparseCount, ElementLayout(AccessorType.SCALAR, indexType), false)
            values = data(valueInfo.bufferView ?: fail("Missing sparse values bufferView"),
                valueInfo.byteOffset ?: 0, sparseCount, layout, false)
            checkIndices(indices, indexType, sparseCount, count)
        } else {
            indices = null
            values = null
            indexType = null
            sparseCount = 0
        }

        val result = DoubleArray(count * components)
        if (base != null) {
            for (index in 0 until count) copyElement(base, index, result, index, layout, normalized)
        }
        if (indices != null && values != null && indexType != null) {
            for (index in 0 until sparseCount) {
                val target = indices.read(index, 0, indexType, false).toInt()
                copyElement(values, index, result, target, layout, normalized)
            }
        }
        return result
    }

    /** Rejects sparse indices that repeat, decrease, or exceed the base array. */
    internal fun checkIndices(data: AccessorData, type: ComponentType, count: Int, limit: Int) {
        var previous = -1.0
        for (index in 0 until count) {
            val value = data.read(index, 0, type, false)
            if (value <= previous || value >= limit) fail("Sparse indices must increase and stay below accessor count")
            previous = value
        }
    }

    /** Creates a checked binary accessor view with the effective stride and byte offset. */
    internal fun dataRange(
        bytes: BinaryReader,
        view: BufferView,
        offset: Int,
        count: Int,
        layout: ElementLayout,
        strided: Boolean,
    ): AccessorData {
        val viewOffset = view.byteOffset ?: 0
        val viewLength = view.byteLength ?: fail("Missing bufferView byteLength")
        val explicitStride = view.byteStride
        val stride = if (strided) explicitStride ?: layout.stride else layout.stride
        if (strided && view.json.has("byteStride") &&
            (explicitStride == null || explicitStride !in 4..252 || explicitStride % 4 != 0)
        ) fail("Invalid bufferView byteStride")
        if (!strided && (view.json.has("byteStride") || view.json.has("target"))) {
            fail("Sparse bufferView cannot declare byteStride or target")
        }
        if (viewOffset < 0 || viewLength <= 0 || viewOffset.toLong() + viewLength > bytes.length ||
            !fits(offset, viewOffset, viewLength, count, layout, stride)
        ) {
            fail("Accessor range or alignment is invalid")
        }
        return AccessorData(bytes, viewOffset + offset, stride)
    }

    /** Checks element alignment and whether the last component fits within the view. */
    internal fun fits(offset: Int, viewOffset: Int, viewLength: Int, count: Int, layout: ElementLayout, stride: Int): Boolean =
        offset >= 0 && count > 0 && stride >= layout.stride && stride % layout.alignment == 0 &&
            offset % layout.component.byteSize == 0 && (viewOffset.toLong() + offset) % layout.alignment == 0L &&
            offset.toLong() + (count - 1L) * stride + layout.byteLength <= viewLength

    /** Copies one element's components into the corresponding position in the result array. */
    private fun copyElement(
        source: AccessorData,
        index: Int,
        target: DoubleArray,
        targetIndex: Int,
        layout: ElementLayout,
        normalized: Boolean,
    ) {
        for (component in 0 until layout.type.componentCount) {
            target[targetIndex * layout.type.componentCount + component] =
                source.read(index, layout.offset(component), layout.component, normalized)
        }
    }

    /** Stops binary decoding with an I/O error describing the invalid data. */
    private fun fail(message: String): Nothing = throw IOException(message)
}
