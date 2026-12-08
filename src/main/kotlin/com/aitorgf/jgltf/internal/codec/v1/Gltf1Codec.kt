package com.aitorgf.jgltf.internal.codec.v1

import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.extensions.extensionNames
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI

/** Preserves glTF 1.0 dictionaries while resolving or repackaging their binary resources. */
internal object Gltf1Codec {
    /** Loads legacy buffers, images, and shaders from a JSON document and optional GLB 1 body. */
    fun read(
        root: ObjectNode,
        bin: ByteArray?,
        resolver: ResourceResolver?,
        handlers: Map<String, ExtensionHandler>,
    ): GltfDocument {
        val resources = mutableMapOf<URI, ByteArray>()
        val buffers = LegacyResources.objects(root, "buffers")
        val usesBody = bin != null && BINARY_BUFFER in buffers
        if (bin != null && bin.isNotEmpty() && !usesBody) throw IOException("GLB 1 body has no $BINARY_BUFFER buffer")
        val document = GltfDocument(root, resources, bin.takeIf { usesBody }, handlers, GltfVersion.V1_0)
        for ((id, node) in buffers) {
            if (!(usesBody && id == BINARY_BUFFER)) loadUri(node, resources, resolver)
            LegacyResources.buffer(document, id, node)
        }
        for (collection in listOf("images", "shaders")) {
            for (resource in LegacyResources.objects(root, collection).values) {
                if (LegacyResources.binaryBinding(resource) == null) loadUri(resource, resources, resolver)
                else LegacyResources.payload(document, resource)
            }
        }
        return document
    }

    /** Copies the document for native JSON or GLB 1 output, returning its new body when required. */
    fun prepare(document: GltfDocument, root: ObjectNode, format: GltfFormat): ByteArray? {
        root.withObjectProperty("asset").put("version", GltfVersion.V1_0.assetVersion)
        val buffers = LegacyResources.objects(root, "buffers")
        val views = LegacyResources.objects(root, "bufferViews")
        val body = ByteArrayOutputStream()
        val binary = format == GltfFormat.GLB
        val canMerge = binary && extensionNames(document).all { it == BINARY_EXTENSION }
        val offsets = mutableMapOf<String, Int>()
        val lengths = mutableMapOf<String, Int>()
        // Keep the existing body at offset zero, including any bytes reached indirectly by extensions.
        val entries = if (binary) buffers.entries.sortedBy { it.key != BINARY_BUFFER } else buffers.entries
        val sourceBuffers = LegacyResources.objects(document.json, "buffers")
        for ((id, node) in entries) {
            val bytes = LegacyResources.buffer(document, id, sourceBuffers.getValue(id))
            lengths[id] = bytes.size
            val plainBuffer = node.properties().all { it.key in setOf("byteLength", "uri", "type") } &&
                node.path("type").asText("arraybuffer") == "arraybuffer"
            if (binary && (id == BINARY_BUFFER || canMerge && plainBuffer)) {
                offsets[id] = append(body, bytes)
                if (id != BINARY_BUFFER) (root.get("buffers") as ObjectNode).remove(id)
            } else {
                val mime = if (node.path("type").asText() == "text") "text/plain" else "application/octet-stream"
                node.put("uri", GltfIo.dataUri(mime, bytes))
            }
        }
        for ((id, view) in views) {
            val bufferId = view.get("buffer")?.textValue() ?: throw IOException("Missing buffer ID for bufferView $id")
            val length = lengths[bufferId] ?: throw IOException("Unknown buffer ID: $bufferId")
            val start = LegacyResources.nonNegative(view, "byteOffset")
            val size = LegacyResources.nonNegative(view, "byteLength")
            if (start.toLong() + size > length) throw IOException("Buffer view $id is out of bounds")
            val offset = offsets[bufferId] ?: continue
            if (bufferId != BINARY_BUFFER || offset != 0) {
                view.put("buffer", BINARY_BUFFER).put("byteOffset", offset + start)
            }
        }

        for (collection in listOf("images", "shaders")) {
            val sources = LegacyResources.objects(document.json, collection)
            for ((id, node) in LegacyResources.objects(root, collection)) {
                val source = sources.getValue(id)
                val binding = LegacyResources.binaryBinding(node)
                if (!binary && binding == null && GltfIo.resourceUri(node)?.scheme.equals("data", ignoreCase = true)) continue
                val bytes = LegacyResources.payload(document, source)
                if (binary) {
                    val view = binding?.path("bufferView")?.textValue()?.let(views::get)
                    if (view?.path("buffer")?.textValue() == BINARY_BUFFER) node.put("uri", "data:,")
                    else embed(root, node, bytes, body, collection == "images")
                } else {
                    val mime = if (collection == "shaders") "text/plain" else imageMime(node, bytes)
                    LegacyResources.removeBinaryBinding(node)
                    node.put("uri", GltfIo.dataUri(mime, bytes))
                }
            }
        }
        if (!binary) {
            removeDeclaration(root, "extensionsUsed")
            removeDeclaration(root, "extensionsRequired")
            return null
        }
        val bodyReferenced = root.path("bufferViews").any { it.path("buffer").textValue() == BINARY_BUFFER }
        if (body.size() > 0 || offsets.isNotEmpty() || bodyReferenced) {
            val target = root.withObjectProperty("buffers").withObjectProperty(BINARY_BUFFER)
            target.put("type", "arraybuffer").put("uri", "data:,").put("byteLength", body.size())
        }
        val used = root.withArrayProperty("extensionsUsed")
        if (used.none { it.textValue() == BINARY_EXTENSION }) used.add(BINARY_EXTENSION)
        return body.toByteArray()
    }

    /** Loads an external URI with the same resolver and ownership rules as glTF 2.0. */
    private fun loadUri(node: ObjectNode, resources: MutableMap<URI, ByteArray>, resolver: ResourceResolver?) {
        val uri = GltfIo.resourceUri(node) ?: throw IOException("Missing glTF 1.0 resource URI")
        GltfIo.resolve(uri, resources, resolver)
    }

    /** Appends an aligned payload, returning its offset relative to the body start. */
    private fun append(body: ByteArrayOutputStream, bytes: ByteArray): Int {
        val padding = (4 - body.size() % 4) % 4
        if (body.size().toLong() + padding + bytes.size > Int.MAX_VALUE) throw IOException("GLB 1 body is too large")
        repeat(padding) { body.write(0) }
        val offset = body.size()
        body.writeBytes(bytes)
        return offset
    }

    /** Embeds a shader or image in a new uniquely named view. */
    private fun embed(root: ObjectNode, node: ObjectNode, bytes: ByteArray, body: ByteArrayOutputStream, image: Boolean) {
        val views = root.withObjectProperty("bufferViews")
        var index = views.size()
        while (views.has("binary_bufferView$index")) index++
        val id = "binary_bufferView$index"
        views.putObject(id).put("buffer", BINARY_BUFFER).put("byteOffset", append(body, bytes)).put("byteLength", bytes.size)
        val binding = node.withObjectProperty("extensions").withObjectProperty(BINARY_EXTENSION)
        binding.put("bufferView", id)
        if (image && !(binding.has("mimeType") && binding.has("width") && binding.has("height"))) {
            LegacyResources.imageMetadata(bytes, binding)
        }
        node.put("uri", "data:,")
    }

    /** Retains the MIME type from a legacy image binding or identifies the image bytes. */
    private fun imageMime(node: ObjectNode, bytes: ByteArray): String {
        LegacyResources.binaryBinding(node)?.get("mimeType")?.textValue()?.let { return it }
        val metadata = node.objectNode()
        LegacyResources.imageMetadata(bytes, metadata)
        return metadata.path("mimeType").textValue()
    }

    /** Removes the legacy container declaration from a JSON document's extension list. */
    private fun removeDeclaration(root: ObjectNode, key: String) {
        val names = root.get(key) as? ArrayNode ?: return
        for (index in names.size() - 1 downTo 0) {
            if (names[index].textValue() == BINARY_EXTENSION) names.remove(index)
        }
        if (names.isEmpty) root.remove(key)
    }
}
