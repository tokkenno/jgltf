package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.buffer.BufferView
import com.fasterxml.jackson.databind.JsonNode
import java.io.IOException

/** Validated references from a primitive's Draco extension payload. */
internal data class DracoPrimitive(val view: BufferView, val ids: Map<String, Int>) {
    /** Copies precisely the Draco byte range, checking it against the buffer's declared size. */
    fun readBytes(): ByteArray {
        val buffer = view.buffer ?: throw IOException("Missing Draco buffer")
        val size = buffer.byteLength ?: throw IOException("Missing Draco buffer length")
        val offset = view.byteOffset ?: 0
        val length = view.byteLength ?: throw IOException("Missing Draco buffer length")
        if (offset < 0 || length <= 0 || offset.toLong() + length > size) {
            throw IOException("Draco buffer view is out of bounds")
        }
        return buffer.readBytes(offset, length)
    }

    companion object {
        /** Resolves [payload] against its owner's base attributes and checks the compressed byte range. */
        fun parse(document: GltfDocument, owner: JsonNode, payload: JsonNode): DracoPrimitive {
            val mode = owner.get("mode")?.let(::index) ?: 4
            if (mode != 4 && mode != 5) throw IOException("Draco requires TRIANGLES or TRIANGLE_STRIP")
            val view = document.bufferViews.getOrNull(index(payload.path("bufferView")))
                ?: throw IOException("Missing Draco buffer view")
            val offset = view.json.get("byteOffset")?.let(::index) ?: 0
            val length = view.byteLength ?: throw IOException("Missing Draco buffer view length")
            val bufferLength = view.buffer?.byteLength ?: throw IOException("Missing Draco buffer")
            if (length <= 0 || offset.toLong() + length > bufferLength) {
                throw IOException("Draco buffer view is out of bounds")
            }
            val attributes = payload.path("attributes")
            if (!attributes.isObject || attributes.isEmpty) throw IOException("Missing Draco attribute map")
            val ids = attributes.properties().associate { (name, value) ->
                val accessor = index(owner.path("attributes").path(name))
                if (document.accessors.getOrNull(accessor) == null) throw IOException("Missing accessor for $name")
                name to index(value)
            }
            return DracoPrimitive(view, ids)
        }

        /** Reads a non-negative index in the supported integer range. */
        private fun index(node: JsonNode): Int {
            if (!node.isIntegralNumber || !node.canConvertToInt() || node.intValue() < 0) {
                throw IOException("Expected a non-negative Draco reference or attribute ID")
            }
            return node.intValue()
        }
    }
}
