package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.buffer.BufferView
import com.fasterxml.jackson.databind.JsonNode
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap

/** Reclaims binary storage superseded by a Draco transform while preserving collection indices. */
internal object DracoCompaction {
    /** Drops replaced storage only when no remaining core or known extension reference needs it. */
    fun discardReplacedStorage(
        document: GltfDocument,
        replaced: Collection<Accessor>,
        compressedViews: Collection<BufferView> = emptyList(),
    ) {
        if (replaced.isEmpty() && compressedViews.isEmpty() || hasOtherExtensions(document.json)) return
        val live = liveAccessors(document)
        val unused = replaced.filter { it.json !in live }
        val candidates = (unused.flatMap(::views) + compressedViews).map { it.json }.toCollection(identities())
        unused.forEach { it.json.remove(listOf("bufferView", "byteOffset", "sparse")) }
        val remaining = document.accessors.flatMap(::views).map { it.json }.toCollection(identities())
        document.images.mapNotNull { it.bufferView }.forEach { remaining.add(it.json) }
        for (mesh in document.meshes) {
            for (primitive in mesh.primitives) {
                val index = primitive.extensions?.get(DracoExtension.NAME)?.path("bufferView")?.asInt(-1) ?: continue
                document.bufferViews.getOrNull(index)?.let { remaining.add(it.json) }
            }
        }
        val removed = candidates.filterNot { it in remaining }.toCollection(identities())
        if (removed.isEmpty()) return
        val groups = document.bufferViews.filter { it.buffer != null }.groupBy { it.json.path("buffer").intValue() }
        for (views in groups.values) {
            if (views.none { it.json in removed }) continue
            repack(views, removed)
        }
    }

    /** Collects identities of accessors used by the core mesh, skin and animation properties. */
    private fun liveAccessors(document: GltfDocument): Set<JsonNode> = identities().apply {
        /** Adds the document accessor addressed by an index-valued property. */
        fun addReference(index: JsonNode) {
            if (index.isIntegralNumber && index.canConvertToInt()) {
                document.accessors.getOrNull(index.intValue())?.let { add(it.json) }
            }
        }
        for (mesh in document.meshes) {
            for (primitive in mesh.primitives) {
                addReference(primitive.json.path("indices"))
                primitive.json.path("attributes").forEach(::addReference)
                primitive.json.path("targets").forEach { target -> target.forEach(::addReference) }
            }
        }
        document.json.path("skins").forEach { addReference(it.path("inverseBindMatrices")) }
        document.json.path("animations").forEach { animation ->
            animation.path("samplers").forEach {
                addReference(it.path("input"))
                addReference(it.path("output"))
            }
        }
    }

    /** Creates a set of JSON node identities that remains stable when descriptors are edited. */
    private fun identities(): MutableSet<JsonNode> = Collections.newSetFromMap(IdentityHashMap())

    /** Returns the base and sparse buffer views used by one accessor. */
    private fun views(accessor: Accessor): List<BufferView> = listOfNotNull(
        accessor.bufferView, accessor.sparse?.indices?.bufferView, accessor.sparse?.values?.bufferView,
    )

    /** Detects extension references whose schema is not covered by this compactor. */
    private fun hasOtherExtensions(node: JsonNode): Boolean = when {
        node.isArray -> node.any(::hasOtherExtensions)
        node.isObject -> node.properties().any { (key, value) ->
            when (key) {
                "extras" -> false
                "extensions" -> value.fieldNames().asSequence().any { it != DracoExtension.NAME }
                "extensionsUsed", "extensionsRequired" -> value.any { it.textValue() != DracoExtension.NAME }
                else -> hasOtherExtensions(value)
            }
        }
        else -> false
    }

    /** Copies retained ranges into a compact buffer and points unreferenced views at a shared byte. */
    private fun repack(views: List<BufferView>, removed: Set<JsonNode>) {
        val buffer = views.first().buffer!!
        val sourceLength = buffer.byteLength ?: throw IOException("Missing buffer length")
        val memoryBytes = if (buffer.document.storage == GltfStorage.MEMORY) buffer.readBytes() else null
        buffer.replaceBytes { output ->
            output.write(ByteArray(4))
            var size = 4
            for (view in views) {
                if (view.json in removed) continue
                val offset = view.byteOffset ?: 0
                val length = view.byteLength ?: throw IOException("Missing buffer view byte length")
                if (offset < 0 || length <= 0 || offset.toLong() + length > sourceLength) {
                    throw IOException("Cannot repack an invalid buffer view")
                }
                // Preserve the original offset modulo four, including offsets for index and sparse data.
                val padding = (offset - size) and 3
                if (size.toLong() + padding + length > Int.MAX_VALUE) throw IOException("Draco buffer is too large")
                repeat(padding) { output.write(0) }
                view.byteOffset = size + padding
                if (memoryBytes == null) buffer.writeTo(output, offset, length)
                else output.write(memoryBytes, offset, length)
                size += padding + length
            }
        }
        for (view in views) {
            if (view.json !in removed) continue
            view.byteOffset = null
            view.byteLength = 1
            view.byteStride = null
            view.target = null
        }
    }
}
