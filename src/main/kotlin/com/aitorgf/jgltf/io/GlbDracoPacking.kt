package com.aitorgf.jgltf.io

import com.aitorgf.jgltf.extensions.extensionNames
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.intOrNull
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException

/** Moves the buffer views referenced by Draco primitives to the GLB BIN chunk. */
internal object GlbDracoPacking {
    private const val DRACO = "KHR_draco_mesh_compression"
    private val viewOnlyExtensions = setOf(DRACO, "KHR_mesh_quantization", "KHR_texture_transform")

    /**
     * Extends [chunk] and rewrites only the serialization [root]. When buffer reindexing is safe,
     * folds entire source buffers into BIN. Otherwise, moves only the referenced Draco views and
     * retains the original buffers for extensions that may address them by index.
     */
    fun moveViews(
        document: GltfDocument,
        root: ObjectNode,
        buffers: List<BinarySlice>,
        chunk: GlbBinaryChunk,
    ) {
        val views = root.path("bufferViews")
        val dracoViews = linkedMapOf<Int, ObjectNode>()
        for (mesh in root.path("meshes")) for (primitive in mesh.path("primitives")) {
            val payload = primitive.path("extensions").get(DRACO) ?: continue
            val index = payload.path("bufferView").intOrNull() ?: throw IOException("Invalid Draco bufferView index")
            val view = views.get(index) as? ObjectNode ?: throw IOException("Missing Draco bufferView $index")
            dracoViews[index] = view
        }
        if (dracoViews.isEmpty()) return
        val pending = dracoViews.values.filter { view ->
            val index = bufferIndex(view, buffers)
            range(view, buffers[index])
            index != 0
        }
        if (pending.isEmpty()) return
        val canReindex = extensionNames(document).all { it in viewOnlyExtensions }
        val descriptors = root.withArray("buffers")
        val moved = mutableMapOf<Int, Int>()
        if (canReindex) {
            for (index in pending.map { bufferIndex(it, buffers) }.distinct()) {
                if (descriptors[index].properties().all { it.key == "byteLength" || it.key == "uri" }) {
                    moved[index] = chunk.append(buffers[index])
                }
            }
        }
        val individual = pending.filter { bufferIndex(it, buffers) !in moved }
        for (view in individual) {
            val original = buffers[bufferIndex(view, buffers)]
            val (offset, length) = range(view, original)
            val start = chunk.append(BinarySlice(original.payload, original.offset + offset, length), offset and 3)
            view.put("buffer", 0).put("byteOffset", start)
        }
        if (moved.isNotEmpty()) remap(views.filterIsInstance<ObjectNode>(), descriptors, moved, buffers)
        (descriptors[0] as ObjectNode).put("byteLength", chunk.size)
    }

    /** Updates all core bufferView references after removing the buffers merged into BIN. */
    private fun remap(
        views: List<ObjectNode>,
        descriptors: ArrayNode,
        moved: Map<Int, Int>,
        buffers: List<BinarySlice>,
    ) {
        val reindexed = (0 until descriptors.size()).filterNot { it in moved }.withIndex().associate { it.value to it.index }
        for (view in views) {
            val index = bufferIndex(view, buffers)
            val base = moved[index]
            if (base != null) {
                val (offset, _) = range(view, buffers[index])
                view.put("buffer", 0).put("byteOffset", base + offset)
            } else {
                view.put("buffer", reindexed.getValue(index))
            }
        }
        for (index in moved.keys.sortedDescending()) descriptors.remove(index)
    }

    /** Resolves a view's buffer index against the original buffer table. */
    private fun bufferIndex(view: ObjectNode, buffers: List<BinarySlice>): Int =
        view.path("buffer").intOrNull()?.takeIf { it in buffers.indices }
            ?: throw IOException("Invalid buffer index while packing Draco into GLB")

    /** Validates a view's byte range within its original buffer. */
    private fun range(view: ObjectNode, buffer: BinarySlice): Pair<Int, Int> {
        val offset = view.get("byteOffset")?.let { it.intOrNull() ?: throw IOException("Invalid bufferView byteOffset") } ?: 0
        val length = view.path("byteLength").intOrNull() ?: throw IOException("Invalid bufferView byteLength")
        if (offset < 0 || length <= 0 || offset.toLong() + length > buffer.size) {
            throw IOException("Buffer view is out of bounds while packing Draco into GLB")
        }
        return offset to length
    }
}
