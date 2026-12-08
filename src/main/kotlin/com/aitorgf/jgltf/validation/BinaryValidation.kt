package com.aitorgf.jgltf.validation

import com.aitorgf.jgltf.binary.AccessorReader
import com.aitorgf.jgltf.binary.ElementLayout
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.Buffer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val componentTypes = ComponentType.entries.associateBy { it.id }

/** Checks buffers, buffer views, and accessor layouts in the document. */
internal fun Structure.validateBinary(document: GltfDocument) {
    val payloads = mutableMapOf<Buffer, ByteArray>()
    objects("buffers") { index ->
        val length = integer("byteLength", required = true, min = 1)
        string("uri")
        if (references != null) return@objects
        val buffer = document.buffers[index]
        val bytes = try {
            document.bufferBytes(buffer)
        } catch (error: IOException) {
            error("uri", "INVALID_RESOURCE", error.message ?: "Invalid buffer resource")
            return@objects
        }
        if (bytes == null || (length != null && bytes.size < length)) {
            error("", "BUFFER_DATA", "Buffer has no payload of the declared length")
        } else {
            payloads[buffer] = bytes
        }
    }
    objects("bufferViews") {
        val buffer = ref("buffer", "buffers", required = true)?.let(document.buffers::getOrNull)
        val offset = integer("byteOffset") ?: 0
        val length = integer("byteLength", required = true, min = 1)
        val stride = integer("byteStride", min = 4, max = 252)
        if (stride != null && stride % 4 != 0) {
            error("byteStride", "BUFFER_VIEW_STRIDE", "Vertex stride must be a multiple of four")
        }
        code("target", setOf(34962, 34963))
        if (length != null && buffer?.byteLength?.let { offset.toLong() + length > it } == true) {
            error("byteLength", "BUFFER_VIEW_RANGE", "Buffer view exceeds buffer length")
        }
    }
    objects("accessors") { validateAccessor(document, payloads) }
}

/** Checks the accessor's component metadata, bounds, alignment, and sparse storage. */
private fun Structure.validateAccessor(document: GltfDocument, payloads: Map<Buffer, ByteArray>) {
    val view = ref("bufferView", "bufferViews")?.let(document.bufferViews::getOrNull)
    val offset = integer("byteOffset") ?: 0
    val component = code("componentType", componentTypes.keys, required = true)?.let(componentTypes::get)
    val count = integer("count", required = true, min = 1)
    val type = string("type", required = true, choices = AccessorType.entries.map { it.name }.toSet())?.let(AccessorType::valueOf)
    val normalized = boolean("normalized")?.booleanValue() == true
    if (normalized && component in setOf(ComponentType.FLOAT, ComponentType.UNSIGNED_INT)) {
        error("normalized", "ACCESSOR_NORMALIZED", "FLOAT and UNSIGNED_INT cannot be normalized")
    }
    vector("min", type?.componentCount)
    vector("max", type?.componentCount)
    val min = node.path("min")
    val max = node.path("max")
    if (min.isArray && max.isArray && min.size() == max.size() &&
        min.zip(max).any { (lo, hi) -> lo.isNumber && hi.isNumber && lo.doubleValue() > hi.doubleValue() }
    ) {
        error("min", "ACCESSOR_BOUNDS", "Minimum cannot exceed maximum")
    }
    if (!node.has("bufferView") && node.has("byteOffset")) {
        error("byteOffset", "ACCESSOR_OFFSET", "byteOffset requires a bufferView")
    }
    val layout = if (type != null && component != null) ElementLayout(type, component) else null
    if (view != null && layout != null && count != null && view.byteLength != null &&
        !AccessorReader.fits(offset, view.byteOffset ?: 0, view.byteLength!!, count, layout, view.byteStride ?: layout.stride)
    ) {
        error("byteOffset", "ACCESSOR_RANGE", "Accessor range or alignment is invalid")
    }
    obj("sparse") {
        val sparseCount = integer("count", required = true, min = 1)
        if (sparseCount != null && count != null && sparseCount > count) {
            error("count", "SPARSE_COUNT", "Sparse count exceeds accessor count")
        }
        obj("indices", required = true) {
            val indexType = code("componentType", setOf(5121, 5123, 5125), required = true)?.let(componentTypes::get)
            val indexLayout = indexType?.let { ElementLayout(AccessorType.SCALAR, it) }
            val range = sparseRange(document, indexLayout, sparseCount, payloads)
            if (range != null && indexType != null && sparseCount != null && count != null) {
                try {
                    AccessorReader.checkIndices(range, indexType, sparseCount, count)
                } catch (error: IOException) {
                    error("", "SPARSE_INDICES", error.message ?: "Invalid sparse indices")
                }
            }
        }
        obj("values", required = true) {
            sparseRange(document, layout, sparseCount, payloads)
        }
    }
}

/** Checks the packed range of a sparse index or value array and returns its view when available. */
private fun Structure.sparseRange(
    document: GltfDocument,
    layout: ElementLayout?,
    count: Int?,
    payloads: Map<Buffer, ByteArray>,
): com.aitorgf.jgltf.binary.AccessorData? {
    val view = ref("bufferView", "bufferViews", required = true)?.let(document.bufferViews::getOrNull)
    val offset = integer("byteOffset") ?: 0
    if (view == null) return null
    if (view.json.has("byteStride") || view.json.has("target")) {
        error("bufferView", "SPARSE_BUFFER_VIEW", "Sparse buffer view cannot have byteStride or target")
        return null
    }
    val length = view.byteLength ?: return null
    if (layout == null || count == null) return null
    if (!AccessorReader.fits(offset, view.byteOffset ?: 0, length, count, layout, layout.stride)) {
        error("byteOffset", "SPARSE_RANGE", "Sparse accessor range or alignment is invalid")
        return null
    }
    val buffer = view.buffer ?: return null
    val bytes = payloads[buffer] ?: return null
    val limit = buffer.byteLength?.takeIf { it in 1..bytes.size } ?: return null
    val data = ByteBuffer.wrap(bytes, 0, limit).order(ByteOrder.LITTLE_ENDIAN)
    return try {
        AccessorReader.dataRange(data, view, offset, count, layout, false)
    } catch (error: IOException) {
        error("bufferView", "SPARSE_RANGE", error.message ?: "Invalid sparse buffer view")
        null
    }
}
