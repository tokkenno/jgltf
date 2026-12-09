package com.aitorgf.jgltf.io

import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.internal.codec.v1.Glb1
import com.aitorgf.jgltf.internal.codec.v1.Gltf1Codec
import com.aitorgf.jgltf.model.GltfVersion
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.OutputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.IdentityHashMap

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
    private val valueReader = mapper.reader().without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    private val resourceCollections = setOf("buffers", "images", "shaders")
    private val magic = byteArrayOf(0x67, 0x6c, 0x54, 0x46)

    /** Detects the container, parses its JSON, and loads its core resources. */
    fun read(
        input: InputStream,
        resolver: ResourceResolver?,
        registry: ExtensionRegistry,
        storage: GltfStorage,
    ): GltfDocument {
        val store = BinaryStore(storage)
        try {
            val source = PushbackInputStream(input, magic.size)
            val prefix = source.readNBytes(magic.size)
            val containerVersion = if (prefix.contentEquals(magic)) source.readUInt().toInt() else null
            val (json, bin) = when (containerVersion) {
                1 -> Glb1.read(source, store)
                2 -> Glb.read(source, store)
                null -> {
                    source.unread(prefix)
                    null to null
                }
                else -> throw IOException("Unsupported GLB container version: $containerVersion")
            }
            val root = if (json == null) readJson(source, store) else json.open().use { readJson(it, store) }
            json?.file?.let(Files::delete)
            val version = assetVersion(root)
            if (containerVersion != null && containerVersion != version.containerVersion) {
                throw IOException("GLB container version $containerVersion does not match glTF ${version.assetVersion}")
            }
            val handlers = registry.snapshot(version.assetVersion)
            if (version == GltfVersion.V1_0) return Gltf1Codec.read(root, bin, resolver, handlers, store)

            val buffers = objects(root, "buffers")
            buffers.forEachIndexed { index, buffer ->
                val length = bufferLength(buffer)
                val payload = loadResource(buffer, store, resolver)
                if (payload == null) {
                    if (index != 0 || bin == null || bin.size - length !in 0..3) {
                        throw IOException("Buffer $index has no matching GLB BIN payload")
                    }
                } else if (payload.size < length) {
                    throw IOException("Buffer $index is shorter than byteLength")
                }
            }
            if (bin != null && buffers.firstOrNull()?.let { resourceUri(it) == null } != true) {
                throw IOException("GLB BIN chunk has no matching buffer")
            }
            for (image in objects(root, "images")) loadResource(image, store, resolver)
            return GltfDocument(root, store, bin, handlers)
        } catch (error: Throwable) {
            try {
                store.close()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Parses glTF JSON without closing the caller's stream. */
    private fun readJson(input: InputStream, store: BinaryStore): ObjectNode =
        mapper.factory.createParser(input).disable(JsonParser.Feature.AUTO_CLOSE_SOURCE).use { parser ->
            if (store.mode == GltfStorage.MEMORY) {
                mapper.readTree(parser) as? ObjectNode ?: throw IOException("Expected a glTF JSON object")
            } else {
                if (parser.nextToken() != JsonToken.START_OBJECT) throw IOException("Expected a glTF JSON object")
                val root = readObject(parser) { key ->
                    if (key in resourceCollections) readResourceCollection(parser, store) else valueReader.readTree(parser)
                }
                if (parser.nextToken() != null) throw IOException("Unexpected trailing glTF JSON")
                root
            }
        }

    /** Reads one object, using [readValue] for each value after advancing past its field name. */
    private fun readObject(parser: JsonParser, readValue: (String) -> JsonNode): ObjectNode {
        val result = JsonNodeFactory.instance.objectNode()
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (parser.currentToken() != JsonToken.FIELD_NAME) throw IOException("Expected a JSON object field")
            val name = parser.currentName()
            if (parser.nextToken() == null) throw IOException("Missing JSON value for $name")
            result.set<JsonNode>(name, readValue(name))
        }
        return result
    }

    /** Reads a resource array or legacy dictionary, spilling embedded payloads as each entry is parsed. */
    private fun readResourceCollection(parser: JsonParser, store: BinaryStore): JsonNode = when (parser.currentToken()) {
        JsonToken.START_OBJECT -> readObject(parser) { readResourceObject(parser, store) }
        JsonToken.START_ARRAY -> JsonNodeFactory.instance.arrayNode().apply {
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                if (parser.currentToken() == null) throw IOException("Truncated glTF resource array")
                add(readResourceObject(parser, store))
            }
        }
        else -> valueReader.readTree(parser)
    }

    /** Replaces any embedded URI in a core resource with a private reference. */
    private fun readResourceObject(parser: JsonParser, store: BinaryStore): JsonNode {
        if (parser.currentToken() != JsonToken.START_OBJECT) return valueReader.readTree(parser)
        return readObject(parser) { key ->
            if (key != "uri" || parser.currentToken() != JsonToken.VALUE_STRING) {
                valueReader.readTree(parser)
            } else {
                val value = parser.text
                val uri = if (value.startsWith("data:", ignoreCase = true) && value != "data:,") {
                    spillDataUri(value, store)
                } else value
                JsonNodeFactory.instance.textNode(uri)
            }
        }
    }

    /** Moves inline resources added through raw JSON into the destination store when copying. */
    fun spillInlineResources(root: ObjectNode, store: BinaryStore) {
        if (store.mode != GltfStorage.FILESYSTEM) return
        for (collection in resourceCollections) {
            for (resource in root.path(collection)) {
                if (resource !is ObjectNode || resource.path("extensions").has("KHR_binary_glTF")) continue
                val uri = resource.path("uri").textValue() ?: continue
                if (uri != "data:," && uri.startsWith("data:", ignoreCase = true)) {
                    resource.put("uri", spillDataUri(uri, store))
                }
            }
        }
    }

    /**
     * Builds output using [scratch] for transient JSON and legacy container data.
     * With [resources], writes glTF 2.0 buffers and images to that sibling directory.
     */
    fun prepare(
        document: GltfDocument,
        format: GltfFormat,
        scratch: BinaryStore,
        resources: Path? = null,
    ): PreparedGltf {
        document.store.checkOpen()
        val root = document.json.deepCopy()
        if (assetVersion(root) != document.version) throw IOException("Changing asset.version requires a version conversion")
        val embedded = IdentityHashMap<ObjectNode, EmbeddedResource>()
        if (document.version == GltfVersion.V1_0) {
            val bin = Gltf1Codec.prepare(document, root, format, scratch, embedded)
            return PreparedGltf(format, scratch.write { writeJson(it, root, embedded) }, bin, version = document.version)
        }
        var chunk: GlbBinaryChunk? = null
        val buffers = objects(root, "buffers").mapIndexed { index, buffer ->
            val length = bufferLength(buffer)
            val uri = resourceUri(buffer)
            val bytes = if (uri == null) document.binaryPayload(document.json.path("buffers").path(index) as ObjectNode)
                else resourcePayload(uri, document)
            if (bytes == null || bytes.size < length) {
                throw IOException("Buffer $index has no payload of the declared length")
            }
            val slice = BinarySlice(bytes, 0, length)
            if (resources != null) {
                val name = "buffer-$index.bin"
                Files.newOutputStream(resources.resolve(name)).use(slice::writeTo)
                buffer.put("uri", "${resources.fileName}/$name")
            } else if (format == GltfFormat.GLB && index == 0) {
                chunk = GlbBinaryChunk().also { it.append(slice) }
                buffer.remove("uri")
            } else if (uri == null || !uri.isDataUri()) {
                embedded[buffer] = EmbeddedResource(slice, document.store.mediaTypes[uri] ?: "application/octet-stream")
            }
            slice
        }
        chunk?.let { GlbDracoPacking.moveViews(document, root, buffers, it) }
        for ((index, image) in objects(root, "images").withIndex()) {
            if (resources != null) {
                val source = document.images[index]
                val bytes = source.readBytes()
                val uri = source.uri.orEmpty()
                val mediaType = source.mimeType ?: document.store.mediaTypes[resourceUri(image)]
                    ?: uri.takeIf { it.startsWith("data:", ignoreCase = true) }
                        ?.substringAfter(':')?.substringBefore(',')?.substringBefore(';')?.takeIf { it.isNotEmpty() }
                    ?: imageMediaType(bytes.copyOf(minOf(8, bytes.size)), uri)
                val suffix = when (mediaType) {
                    "image/png" -> "png"
                    "image/jpeg" -> "jpg"
                    "image/webp" -> "webp"
                    "image/ktx2" -> "ktx2"
                    else -> "bin"
                }
                val name = "image-$index.$suffix"
                Files.write(resources.resolve(name), bytes)
                image.remove("bufferView")
                image.put("mimeType", mediaType)
                image.put("uri", "${resources.fileName}/$name")
                continue
            }
            val uri = resourceUri(image) ?: continue
            if (uri.isDataUri()) continue
            val bytes = resourcePayload(uri, document) ?: throw IOException("Image resource unavailable: $uri")
            val mediaType = image.get("mimeType")?.asText() ?: document.store.mediaTypes[uri]
                ?: imageMediaType(bytes.read(0, minOf(8, bytes.size)), uri.toString())
            embedded[image] = EmbeddedResource(BinarySlice(bytes, 0, bytes.size), mediaType)
        }
        return PreparedGltf(format, scratch.write { writeJson(it, root, embedded) }, chunk = chunk)
    }

    /** Serializes JSON and streams embedded resources as data URIs. */
    private fun writeJson(output: OutputStream, root: ObjectNode, embedded: Map<ObjectNode, EmbeddedResource>) {
        mapper.factory.createGenerator(output).disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET).use { generator ->
            writeNode(generator, root, embedded)
        }
    }

    /** Writes a JSON value, replacing the URI of any object with a deferred embedded payload. */
    private fun writeNode(generator: JsonGenerator, node: JsonNode, embedded: Map<ObjectNode, EmbeddedResource>) {
        when {
            node is ObjectNode -> {
                generator.writeStartObject()
                val resource = embedded[node]
                for ((key, value) in node.properties()) {
                    if (resource != null && key == "uri") continue
                    generator.writeFieldName(key)
                    writeNode(generator, value, embedded)
                }
                if (resource != null) {
                    generator.writeFieldName("uri")
                    DataUriReader(resource.slice.open(), resource.slice.size, resource.mediaType).use { reader ->
                        if (reader.length > Int.MAX_VALUE) throw IOException("Embedded data URI is too large")
                        generator.writeString(reader, reader.length.toInt())
                    }
                }
                generator.writeEndObject()
            }
            node.isArray -> {
                generator.writeStartArray()
                for (value in node) writeNode(generator, value, embedded)
                generator.writeEndArray()
            }
            else -> node.serialize(generator, mapper.serializerProviderInstance)
        }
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

    /** Resolves a resource and externalizes inline data when the store is disk-backed. */
    fun loadResource(node: ObjectNode, store: BinaryStore, resolver: ResourceResolver?): BinaryPayload? {
        val raw = node.path("uri").textValue()
        if (raw != null && raw.startsWith("data:", ignoreCase = true) && store.mode == GltfStorage.FILESYSTEM) {
            val uri = URI.create(spillDataUri(raw, store))
            node.put("uri", uri.toString())
            return store.resources.getValue(uri)
        }
        val uri = resourceUri(node) ?: return null
        if (uri.isDataUri()) return decodeDataUri(uri.toString())
        return store.resources.getOrPut(uri) {
            val stream = resolver?.open(uri) ?: throw IOException("A resource resolver is required for $uri")
            stream.use { store.capture(it) }
        }
    }

    /** Returns the loaded payload addressed by the object's URI, if available. */
    fun payloadFor(document: GltfDocument, node: ObjectNode): BinaryPayload? =
        resourcePayload(resourceUri(node), document)

    /** Looks up a managed payload or decodes an inline data URI. */
    private fun resourcePayload(uri: URI?, document: GltfDocument): BinaryPayload? {
        document.store.checkOpen()
        return when {
            uri == null -> null
            uri.isDataUri() -> decodeDataUri(uri.toString())
            else -> document.store.resources[uri]
        }
    }

    /** Recognizes the data URI scheme regardless of case. */
    private fun URI.isDataUri(): Boolean = scheme.equals("data", ignoreCase = true)

    /** Opens the decoded contents of a data URI and returns its media type. */
    private fun dataUriInput(value: String): Pair<String, InputStream> {
        val comma = value.indexOf(',', 5)
        if (comma < 0 || '#' in value) throw IOException("Invalid data URI")
        val header = value.substring(5, comma)
        val type = header.substringBefore(';').ifEmpty { "text/plain" }
        val input = DataUriInput(value, comma + 1)
        return type to if (header.endsWith(";base64", ignoreCase = true)) Base64.getDecoder().wrap(input) else input
    }

    /** Captures the decoded contents of an embedded resource in the document store. */
    private fun spillDataUri(value: String, store: BinaryStore): String {
        val (mediaType, input) = dataUriInput(value)
        val payload = input.use { store.capture(it) }
        return store.register(payload, mediaType)
    }

    /** Decodes a data URI for the in-memory backend or for manually assigned inline resources. */
    private fun decodeDataUri(value: String): BinaryPayload =
        dataUriInput(value).second.use { BinaryPayload.memory(it.readBytes()) }

    /** Encodes a binary payload as a Base64 data URI with the given media type. */
    fun dataUri(mediaType: String, bytes: ByteArray): String =
        "data:$mediaType;base64,${Base64.getEncoder().encodeToString(bytes)}"

    /** Recognizes core image formats from their signatures or throws if the type is unknown. */
    private fun imageMediaType(bytes: ByteArray, uri: String): String =
        when {
            bytes.take(8) == listOf(-119, 80, 78, 71, 13, 10, 26, 10).map(Int::toByte) -> "image/png"
            bytes.take(3) == listOf(-1, -40, -1).map(Int::toByte) -> "image/jpeg"
            else -> throw IOException("Cannot determine image media type: $uri")
        }
}
