package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.extensions.extensionNames
import com.aitorgf.jgltf.io.BinaryAppender
import com.aitorgf.jgltf.io.BinaryPayload
import com.aitorgf.jgltf.io.BinarySlice
import com.aitorgf.jgltf.io.BinaryStore
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.GltfValidator
import com.aitorgf.jgltf.validation.Severity
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * Builds the simplified document: a copy of the source whose simplified primitives use new accessors.
 *
 * When no extension may hold accessor or buffer view indices, the accessors and views that nothing uses any
 * more are removed, the references are renumbered and every view that is left is copied into a single buffer,
 * which the document holds as its GLB BIN chunk. Otherwise nothing is renumbered: the new data goes to an
 * extra buffer and the old data stays, which is reported.
 *
 * @param source document being simplified; it is not modified.
 * @param diagnostics receives the warning when the old data cannot be removed.
 */
internal class SimplifiedDocumentWriter(private val source: GltfDocument, private val diagnostics: MutableList<Diagnostic>) {
    private val root: ObjectNode = source.json.deepCopy()
    private val newViews = mutableListOf<ObjectNode>()
    private val oldViewCount = root.path("bufferViews").size()

    /**
     * Writes the geometry of each mesh index in [outputs] and returns the new document.
     *
     * @throws IOException if the data of a buffer view that is kept cannot be read.
     */
    fun write(outputs: Map<Int, List<PrimitiveOutput>>): GltfDocument {
        if (outputs.isEmpty()) return source.copyWith(root)
        return BinaryStore(source.storage).use { scratch ->
            val generated = scratch.write { output ->
                val body = BinaryAppender(output)
                for ((mesh, primitives) in outputs) {
                    for (primitive in primitives) {
                        val target = root.path("meshes").path(mesh).path("primitives").path(primitive.input.index) as ObjectNode
                        replace(target, primitive, body)
                    }
                }
                body.align()
            }
            val unsafe = extensionNames(source).filterNot { name -> SAFE_EXTENSIONS.any { name.startsWith(it) } }
            if (unsafe.isEmpty()) compact(generated, scratch) else appendBuffer(unsafe, generated)
        }
    }

    /** Points a primitive at new accessors for its simplified vertices and triangle list. */
    private fun replace(primitive: ObjectNode, output: PrimitiveOutput, body: BinaryAppender) {
        val input = output.input
        val attributes = primitive.putObject("attributes")
        val position = input.positionSource
        attributes.put(
            "POSITION",
            accessor(body, output.positions, output.vertexCount, AccessorType.VEC3, position.componentType ?: ComponentType.FLOAT,
                position.normalized == true, true, position.name, VERTEX_TARGET),
        )
        val targets = primitive.get("targets") as? ArrayNode
        for (spec in input.attributes) {
            val values = DoubleArray(output.vertexCount * spec.components)
            for (vertex in 0 until output.vertexCount) {
                System.arraycopy(output.records, vertex * input.stride + spec.offset, values, vertex * spec.components, spec.components)
            }
            val index = accessor(body, values, output.vertexCount, spec.type, spec.componentType, spec.normalized, spec.bounds,
                spec.source.name, if (spec.target < 0) VERTEX_TARGET else null)
            if (spec.target < 0) attributes.put(spec.name, index) else (targets?.get(spec.target) as? ObjectNode)?.put(spec.name, index)
        }
        val indexType = if (output.vertexCount <= 65535) ComponentType.UNSIGNED_SHORT else ComponentType.UNSIGNED_INT
        val indices = DoubleArray(output.indices.size) { output.indices[it].toDouble() }
        primitive.put("indices", accessor(body, indices, indices.size, AccessorType.SCALAR, indexType, false, false, null, INDEX_TARGET))
        primitive.remove("mode")
    }

    /**
     * Encodes [values] as a new accessor and view and returns the accessor index. Vertex attribute elements
     * are padded to four bytes, as glTF requires.
     *
     * @param bounds whether to record `min` and `max`, in the stored (not normalized) values.
     * @param target view target, or null for morph target data, which may also be read by other means.
     */
    private fun accessor(
        body: BinaryAppender,
        values: DoubleArray, count: Int, type: AccessorType, componentType: ComponentType, normalized: Boolean,
        bounds: Boolean, name: String?, target: Int?,
    ): Int {
        val width = type.componentCount
        val element = width * componentType.byteSize
        val stride = if (target == INDEX_TARGET) element else (element + 3) / 4 * 4
        val bytes = ByteBuffer.allocate(maxOf(1, count) * stride).order(ByteOrder.LITTLE_ENDIAN)
        val min = DoubleArray(width) { Double.POSITIVE_INFINITY }
        val max = DoubleArray(width) { Double.NEGATIVE_INFINITY }
        for (i in 0 until count) {
            bytes.position(i * stride)
            for (c in 0 until width) {
                val stored = store(bytes, values[i * width + c], componentType, normalized)
                if (stored < min[c]) min[c] = stored
                if (stored > max[c]) max[c] = stored
            }
        }
        val offset = body.append(bytes.array(), count * stride)
        val views = root.withArrayProperty("bufferViews")
        val view = views.addObject().put("byteOffset", offset).put("byteLength", maxOf(1, count * stride))
        if (stride != element) view.put("byteStride", stride)
        target?.let { view.put("target", it) }
        newViews += view
        val accessors = root.withArrayProperty("accessors")
        val accessor = accessors.addObject().put("bufferView", views.size() - 1).put("componentType", componentType.id)
        if (normalized) accessor.put("normalized", true)
        accessor.put("count", count).put("type", type.name)
        if (bounds && count > 0) {
            val minArray = accessor.putArray("min")
            val maxArray = accessor.putArray("max")
            for (c in 0 until width) {
                number(minArray, min[c], componentType)
                number(maxArray, max[c], componentType)
            }
        }
        name?.let { accessor.put("name", it) }
        return accessors.size() - 1
    }

    /** Writes one component and returns the value as stored: the float, or the integer before normalization. */
    private fun store(bytes: ByteBuffer, value: Double, type: ComponentType, normalized: Boolean): Double {
        if (type == ComponentType.FLOAT) {
            val float = value.toFloat()
            bytes.putFloat(float)
            return float.toDouble()
        }
        val (low, high) = when (type) {
            ComponentType.BYTE -> -128L to 127L
            ComponentType.UNSIGNED_BYTE -> 0L to 255L
            ComponentType.SHORT -> -32768L to 32767L
            ComponentType.UNSIGNED_SHORT -> 0L to 65535L
            else -> 0L to 4294967295L
        }
        val scaled = if (normalized) value * high else value
        val integer = scaled.roundToLong().coerceIn(if (normalized && low < 0) -high else low, high)
        when (type) {
            ComponentType.BYTE, ComponentType.UNSIGNED_BYTE -> bytes.put(integer.toByte())
            ComponentType.SHORT, ComponentType.UNSIGNED_SHORT -> bytes.putShort(integer.toShort())
            else -> bytes.putInt(integer.toInt())
        }
        return integer.toDouble()
    }

    /** Appends a bound to a JSON array, as an integer for integer component types. */
    private fun number(array: ArrayNode, value: Double, type: ComponentType) {
        if (type == ComponentType.FLOAT) array.add(value) else array.add(value.toLong())
    }

    /** Keeps every index and stores the new data in an extra embedded buffer. */
    private fun appendBuffer(extensions: List<String>, generated: BinaryPayload): GltfDocument {
        val buffers = root.withArrayProperty("buffers")
        buffers.addObject().put("byteLength", generated.size)
        newViews.forEach { it.put("buffer", buffers.size() - 1) }
        diagnostics += Diagnostic(
            Severity.WARNING, "SPACE_NOT_RECLAIMED", "",
            "The replaced geometry was kept because ${extensions.joinToString()} may reference accessors or buffer views",
        )
        val document = source.copyWith(root)
        try {
            document.assignBuffer(document.buffers[buffers.size() - 1], document.store.retain(generated))
            return document
        } catch (error: Throwable) {
            document.close()
            throw error
        }
    }

    /** Removes unused accessors and views, renumbers their references and packs every view into buffer 0. */
    private fun compact(generated: BinaryPayload, scratch: BinaryStore): GltfDocument {
        val accessors = root.withArrayProperty("accessors")
        val views = root.withArrayProperty("bufferViews")
        val usedAccessors = sortedSetOf<Int>()
        for (mesh in root.path("meshes")) for (primitive in mesh.path("primitives")) {
            primitive.path("attributes").forEach { it.intOrNullValue()?.let(usedAccessors::add) }
            primitive.path("indices").intOrNullValue()?.let(usedAccessors::add)
            primitive.path("targets").forEach { target -> target.forEach { it.intOrNullValue()?.let(usedAccessors::add) } }
        }
        root.path("skins").forEach { it.path("inverseBindMatrices").intOrNullValue()?.let(usedAccessors::add) }
        root.path("animations").forEach { animation ->
            animation.path("samplers").forEach { sampler ->
                sampler.path("input").intOrNullValue()?.let(usedAccessors::add)
                sampler.path("output").intOrNullValue()?.let(usedAccessors::add)
            }
        }
        usedAccessors.retainAll { it < accessors.size() }
        val usedViews = sortedSetOf<Int>()
        for (index in usedAccessors) {
            val accessor = accessors[index]
            accessor.path("bufferView").intOrNullValue()?.let(usedViews::add)
            accessor.path("sparse").path("indices").path("bufferView").intOrNullValue()?.let(usedViews::add)
            accessor.path("sparse").path("values").path("bufferView").intOrNullValue()?.let(usedViews::add)
        }
        root.path("images").forEach { it.path("bufferView").intOrNullValue()?.let(usedViews::add) }
        usedViews.retainAll { it < views.size() }
        val accessorIndex = usedAccessors.withIndex().associate { it.value to it.index }
        val viewIndex = usedViews.withIndex().associate { it.value to it.index }

        val updates = mutableListOf<() -> Unit>()
        GltfValidator.visitReferences(GltfDocument(root, emptyMap(), null)) { collection, index, update ->
            val mapped = when (collection) {
                "accessors" -> accessorIndex[index]
                "bufferViews" -> viewIndex[index]
                else -> null
            }
            if (mapped != null) updates += { update(mapped) }
        }
        updates.forEach { it() }

        val packed = scratch.write { output ->
            val appender = BinaryAppender(output)
            val payloads = HashMap<Int, BinaryPayload>()
            for (index in usedViews) {
                val view = views[index] as ObjectNode
                val offset = view.path("byteOffset").asInt(0)
                val length = view.path("byteLength").asInt(0)
                val sourceIndex = view.path("buffer").asInt(-1)
                val bytes = if (index >= oldViewCount) generated else payloads.getOrPut(sourceIndex) { bufferPayload(sourceIndex) }
                val limit = if (index >= oldViewCount) generated.size else source.buffers[sourceIndex].byteLength!!
                if (offset < 0 || length < 0 || offset.toLong() + length > limit) {
                    throw IOException("Buffer view $index is out of bounds")
                }
                val start = appender.append(BinarySlice(bytes, offset, length))
                view.put("buffer", 0).put("byteOffset", start)
            }
            appender.align()
        }
        return finishCompaction(accessors, views, usedAccessors, usedViews, packed)
    }

    /** Replaces root arrays with compacted entries and installs the new binary payload. */
    private fun finishCompaction(
        accessors: ArrayNode,
        views: ArrayNode,
        usedAccessors: Set<Int>,
        usedViews: Set<Int>,
        packed: BinaryPayload,
    ): GltfDocument {
        val keptViews = usedViews.map { views[it] }
        val keptAccessors = usedAccessors.map { accessors[it] }
        accessors.removeAll()
        keptAccessors.forEach(accessors::add)
        views.removeAll()
        keptViews.forEach(views::add)
        root.remove("buffers")
        if (accessors.isEmpty) root.remove("accessors")
        if (views.isEmpty) {
            root.remove("bufferViews")
            return source.copyWith(root, null)
        }
        root.putArray("buffers").addObject().put("byteLength", packed.size)
        return source.copyWith(root, packed)
    }

    /** Looks up a source buffer without loading the complete payload. */
    private fun bufferPayload(index: Int): BinaryPayload {
        val buffer = source.buffers.getOrNull(index) ?: throw IOException("Unknown buffer $index")
        return source.bufferPayload(buffer) ?: throw IOException("Buffer $index has no payload")
    }

    /** Returns an integer JSON value as an `Int`, or null. */
    private fun JsonNode.intOrNullValue(): Int? = if (isInt) intValue() else null

    private companion object {
        /** `ARRAY_BUFFER`, the view target of vertex attributes. */
        const val VERTEX_TARGET = 34962

        /** `ELEMENT_ARRAY_BUFFER`, the view target of indices. */
        const val INDEX_TARGET = 34963

        /** Extensions known not to hold accessor, buffer view or buffer indices. */
        val SAFE_EXTENSIONS = listOf(
            "KHR_materials_", "KHR_texture_transform", "KHR_lights_punctual", "KHR_mesh_quantization",
            "KHR_texture_basisu", "EXT_texture_webp", "EXT_texture_avif", "KHR_xmp_json_ld",
        )
    }
}
