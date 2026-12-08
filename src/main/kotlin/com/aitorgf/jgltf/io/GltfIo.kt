package com.aitorgf.jgltf.io

import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.internal.codec.v1.Glb1
import com.aitorgf.jgltf.internal.codec.v1.Gltf1Codec
import com.aitorgf.jgltf.model.GltfVersion
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64

/** Packages glTF JSON and resources and resolves inputs shared by files and streams. */
internal object GltfIo {
    /**
     * Parses and writes glTF JSON. Strings have no length limit, because embedded buffers and images are
     * data URIs that easily exceed Jackson's default limit of 20 million characters.
     */
    private val mapper = ObjectMapper(
        JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(Int.MAX_VALUE).build())
            .build(),
    ).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    private val magic = byteArrayOf(0x67, 0x6c, 0x54, 0x46)

    /** Detects the container, parses its JSON, and loads its core resources. */
    fun read(input: InputStream, resolver: ResourceResolver?, registry: ExtensionRegistry): GltfDocument {
        val source = PushbackInputStream(input, magic.size)
        val prefix = source.readNBytes(magic.size)
        val containerVersion = if (prefix.contentEquals(magic)) source.readUInt().toInt() else null
        val (json, bin) = if (containerVersion != null) {
            when (containerVersion) {
                1 -> Glb1.read(source)
                2 -> Glb.read(source)
                else -> throw IOException("Unsupported GLB container version: $containerVersion")
            }
        } else {
            source.unread(prefix)
            source.readBytes() to null
        }
        val root = mapper.readTree(json) as? ObjectNode ?: throw IOException("Expected a glTF JSON object")
        val version = assetVersion(root)
        if (containerVersion != null && containerVersion != version.containerVersion) {
            throw IOException("GLB container version $containerVersion does not match glTF ${version.assetVersion}")
        }
        val handlers = registry.snapshot(version.assetVersion)
        if (version == GltfVersion.V1_0) return Gltf1Codec.read(root, bin, resolver, handlers)

        val resources = mutableMapOf<URI, ByteArray>()
        objects(root, "buffers").forEachIndexed { index, buffer ->
            val length = bufferLength(buffer)
            val uri = resourceUri(buffer)
            if (uri == null) {
                if (index != 0 || bin == null || bin.size - length !in 0..3) {
                    throw IOException("Buffer $index has no matching GLB BIN payload")
                }
            } else {
                val bytes = resolve(uri, resources, resolver)
                if (bytes.size < length) throw IOException("Buffer $index is shorter than byteLength")
            }
        }
        if (bin != null && objects(root, "buffers").firstOrNull()?.let { resourceUri(it) == null } != true) {
            throw IOException("GLB BIN chunk has no matching buffer")
        }
        for (image in objects(root, "images")) {
            resourceUri(image)?.let { resolve(it, resources, resolver) }
        }
        return GltfDocument(root, resources, bin, handlers)
    }

    /** Builds serialized output with embedded core resources without modifying the live document. */
    fun prepare(document: GltfDocument, format: GltfFormat): PreparedGltf {
        val root = document.json.deepCopy()
        if (assetVersion(root) != document.version) throw IOException("Changing asset.version requires a version conversion")
        if (document.version == GltfVersion.V1_0) {
            val bin = Gltf1Codec.prepare(document, root, format)
            return PreparedGltf(format, mapper.writeValueAsBytes(root), bin, document.version)
        }
        var bin: ByteArray? = null
        objects(root, "buffers").forEachIndexed { index, buffer ->
            val length = bufferLength(buffer)
            val uri = resourceUri(buffer)
            val bytes = if (uri == null) document.binaryBytes(document.json.path("buffers").path(index) as ObjectNode) else resourceBytes(uri, document)
            if (bytes == null || bytes.size < length) {
                throw IOException("Buffer $index has no payload of the declared length")
            }
            if (format == GltfFormat.GLB && index == 0) {
                bin = bytes.copyOf(length)
                buffer.remove("uri")
            } else if (uri == null || !uri.isDataUri()) {
                buffer.put("uri", dataUri("application/octet-stream", bytes.copyOf(length)))
            }
        }
        for (image in objects(root, "images")) {
            val uri = resourceUri(image) ?: continue
            if (uri.isDataUri()) continue
            val bytes = resourceBytes(uri, document) ?: throw IOException("Image resource unavailable: $uri")
            val mediaType = image.get("mimeType")?.asText() ?: imageMediaType(bytes, uri)
            image.put("uri", dataUri(mediaType, bytes))
        }
        return PreparedGltf(format, mapper.writeValueAsBytes(root), bin)
    }

    /** Reads the declared asset version, accepting legacy numeric version 1 from early exporters. */
    private fun assetVersion(root: ObjectNode): GltfVersion {
        val version = root.path("asset").path("version")
        if (version.textValue() == "1.0" || version.isNumber && version.decimalValue().compareTo(java.math.BigDecimal.ONE) == 0) {
            return GltfVersion.V1_0
        }
        if (version.textValue() == "2.0") return GltfVersion.V2_0
        throw IOException("Unsupported or missing glTF asset version: ${version.asText()}")
    }

    /** Returns the objects in a root collection or throws if its JSON shape is invalid. */
    private fun objects(root: ObjectNode, name: String): List<ObjectNode> {
        val entries = root.get(name) ?: return emptyList()
        if (!entries.isArray) throw IOException("Expected an array at $name")
        return entries.mapIndexed { index, entry ->
            entry as? ObjectNode ?: throw IOException("Expected an object at $name[$index]")
        }
    }

    /** Returns the positive declared buffer length or rejects an invalid value. */
    private fun bufferLength(buffer: ObjectNode): Int {
        val length = buffer.path("byteLength")
        if (!length.isIntegralNumber || !length.canConvertToInt() || length.intValue() <= 0) {
            throw IOException("Invalid buffer byteLength")
        }
        return length.intValue()
    }

    /** Parses an optional URI property and reports malformed values as I/O errors. */
    fun resourceUri(node: ObjectNode): URI? {
        val uri = node.get("uri") ?: return null
        if (!uri.isTextual || uri.textValue().isBlank()) throw IOException("Expected a non-empty resource URI")
        return try {
            URI(uri.textValue())
        } catch (error: URISyntaxException) {
            throw IOException("Invalid resource URI: ${uri.textValue()}", error)
        }
    }

    /** Loads a data URI or caches the bytes returned by the external resource resolver. */
    fun resolve(uri: URI, resources: MutableMap<URI, ByteArray>, resolver: ResourceResolver?): ByteArray {
        if (uri.isDataUri()) return decodeDataUri(uri)
        return resources.getOrPut(uri) {
            val stream = resolver?.open(uri) ?: throw IOException("A resource resolver is required for $uri")
            stream.use { it.readBytes() }
        }
    }

    /** Returns the loaded bytes addressed by the object's URI, if available. */
    fun bytesFor(document: GltfDocument, node: ObjectNode): ByteArray? = resourceBytes(resourceUri(node), document)

    /** Looks up an external payload or decodes an inline data URI. */
    private fun resourceBytes(uri: URI?, document: GltfDocument): ByteArray? =
        when {
            uri == null -> null
            uri.isDataUri() -> decodeDataUri(uri)
            else -> document.resources[uri]
        }

    /** Recognizes the data URI scheme regardless of case. */
    private fun URI.isDataUri(): Boolean = scheme.equals("data", ignoreCase = true)

    /** Decodes percent escapes and, when indicated, a Base64-encoded payload. */
    private fun decodeDataUri(uri: URI): ByteArray {
        val value = uri.rawSchemeSpecificPart
        val comma = value.indexOf(',')
        if (comma < 0 || uri.rawFragment != null) throw IOException("Invalid data URI")
        val encoded = value.substring(comma + 1).toByteArray(UTF_8)
        val bytes = ByteArray(encoded.size)
        var source = 0
        var target = 0
        while (source < encoded.size) {
            val byte = encoded[source++]
            bytes[target++] = if (byte == '%'.code.toByte()) {
                val high = encoded[source++].toInt().toChar().digitToInt(16)
                val low = encoded[source++].toInt().toChar().digitToInt(16)
                (high * 16 + low).toByte()
            } else {
                byte
            }
        }
        val payload = bytes.copyOf(target)
        if (!value.substring(0, comma).endsWith(";base64", ignoreCase = true)) return payload
        return try {
            Base64.getDecoder().decode(payload)
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid base64 resource", error)
        }
    }

    /** Encodes a binary payload as a Base64 data URI with the given media type. */
    fun dataUri(mediaType: String, bytes: ByteArray): String =
        "data:$mediaType;base64,${Base64.getEncoder().encodeToString(bytes)}"

    /** Recognizes core image formats from their signatures or throws if the type is unknown. */
    private fun imageMediaType(bytes: ByteArray, uri: URI): String =
        when {
            bytes.take(8) == listOf(-119, 80, 78, 71, 13, 10, 26, 10).map(Int::toByte) -> "image/png"
            bytes.take(3) == listOf(-1, -40, -1).map(Int::toByte) -> "image/jpeg"
            else -> throw IOException("Cannot determine image media type: $uri")
        }
}
