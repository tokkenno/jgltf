package com.aitorgf.jgltf.internal.codec.v1

import com.aitorgf.jgltf.io.BinarySlice
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.intOrNull
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.InputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

internal const val BINARY_EXTENSION = "KHR_binary_glTF"
internal const val BINARY_BUFFER = "binary_glTF"

/** Resolves legacy buffer IDs and URI or buffer-view resources. */
internal object LegacyResources {
    /** Returns the object members of a version 1 dictionary. */
    fun objects(root: ObjectNode, name: String): Map<String, ObjectNode> {
        val dictionary = root.get(name) ?: return emptyMap()
        if (dictionary !is ObjectNode) throw IOException("Expected a dictionary at /$name")
        return dictionary.properties().associate { (id, value) ->
            id to (value as? ObjectNode ?: throw IOException("Expected an object at /$name/$id"))
        }
    }

    /** Returns bytes restricted to the buffer's declared length, defaulting to the payload size when omitted. */
    fun buffer(document: GltfDocument, id: String, node: ObjectNode): ByteArray = bufferSlice(document, id, node).read()

    /** Returns the buffer payload restricted to its declared length. */
    fun bufferSlice(document: GltfDocument, id: String, node: ObjectNode): BinarySlice {
        val bytes = document.binaryPayload(node) ?: GltfIo.payloadFor(document, node)
            ?: throw IOException("No payload for buffer $id")
        val length = nonNegative(node, "byteLength", bytes.size)
        if (length > bytes.size) throw IOException("Buffer $id is shorter than byteLength")
        return BinarySlice(bytes, 0, length)
    }

    /** Extracts the requested buffer view and checks its byte range. */
    fun view(document: GltfDocument, id: String): ByteArray = viewSlice(document, id).read()

    /** Resolves a buffer view without loading its backing buffer. */
    fun viewSlice(document: GltfDocument, id: String): BinarySlice {
        val view = document.json.path("bufferViews").get(id) as? ObjectNode
            ?: throw IOException("Unknown bufferView ID: $id")
        val bufferId = view.get("buffer")?.textValue() ?: throw IOException("Missing buffer ID for bufferView $id")
        val buffer = document.json.path("buffers").get(bufferId) as? ObjectNode
            ?: throw IOException("Unknown buffer ID: $bufferId")
        val bytes = bufferSlice(document, bufferId, buffer)
        val offset = nonNegative(view, "byteOffset")
        val length = nonNegative(view, "byteLength")
        if (offset.toLong() + length > bytes.size) throw IOException("Buffer view $id is out of bounds")
        return BinarySlice(bytes.payload, offset, length)
    }

    /** Returns an image or shader payload, preferring its binary extension binding to a placeholder URI. */
    fun payload(document: GltfDocument, node: ObjectNode): ByteArray = payloadSlice(document, node).read()

    /** Resolves an image or shader to a binary range. */
    fun payloadSlice(document: GltfDocument, node: ObjectNode): BinarySlice {
        val binding = binaryBinding(node)
        if (binding != null) {
            val viewId = binding.get("bufferView")?.textValue()
                ?: throw IOException("Missing bufferView ID in $BINARY_EXTENSION")
            return viewSlice(document, viewId)
        }
        val payload = GltfIo.payloadFor(document, node) ?: throw IOException("Missing image or shader payload")
        return BinarySlice(payload, 0, payload.size)
    }

    /** Returns the legacy binding, if present, or reports a malformed extension payload. */
    fun binaryBinding(node: ObjectNode): ObjectNode? {
        val binding = node.path("extensions").get(BINARY_EXTENSION) ?: return null
        return binding as? ObjectNode ?: throw IOException("Invalid $BINARY_EXTENSION resource binding")
    }

    /** Removes the binary resource binding while preserving sibling extension payloads. */
    fun removeBinaryBinding(node: ObjectNode) {
        val extensions = node.get("extensions") as? ObjectNode ?: return
        extensions.remove(BINARY_EXTENSION)
        if (extensions.isEmpty) node.remove("extensions")
    }

    /** Reads a non-negative, representable integer or returns the supplied default. */
    fun nonNegative(node: ObjectNode, key: String, default: Int = 0): Int {
        val value = node.get(key) ?: return default
        return value.intOrNull()?.takeIf { it >= 0 } ?: throw IOException("Invalid $key")
    }

    /** Reads the MIME type and dimensions of a PNG or JPEG without decoding its pixels. */
    fun imageMetadata(bytes: ByteArray, binding: ObjectNode) = imageMetadata(bytes.inputStream(), binding)

    /** Reads image metadata from a stream owned by the caller. */
    fun imageMetadata(bytes: InputStream, binding: ObjectNode) {
        MemoryCacheImageInputStream(bytes).use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) throw IOException("Cannot identify a glTF 1.0 image")
            val reader = readers.next()
            try {
                reader.setInput(input, true, true)
                val mime = when (reader.formatName.lowercase()) {
                    "png" -> "image/png"
                    "jpeg", "jpg" -> "image/jpeg"
                    else -> throw IOException("Unsupported glTF 1.0 image format: ${reader.formatName}")
                }
                binding.put("mimeType", mime).put("width", reader.getWidth(0)).put("height", reader.getHeight(0))
            } finally {
                reader.dispose()
            }
        }
    }
}
