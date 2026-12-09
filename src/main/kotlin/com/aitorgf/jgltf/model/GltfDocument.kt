package com.aitorgf.jgltf.model

import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.extensions.IndexSnapshot
import com.aitorgf.jgltf.extensions.visitObjects
import com.aitorgf.jgltf.io.BinaryPayload
import com.aitorgf.jgltf.io.BinaryStore
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.internal.codec.v1.BINARY_BUFFER
import com.aitorgf.jgltf.model.v1.Gltf1Document
import com.aitorgf.jgltf.validation.Gltf1Validator
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.animation.Animation
import com.aitorgf.jgltf.model.buffer.Buffer
import com.aitorgf.jgltf.model.buffer.BufferView
import com.aitorgf.jgltf.model.camera.Camera
import com.aitorgf.jgltf.model.material.Material
import com.aitorgf.jgltf.model.mesh.Mesh
import com.aitorgf.jgltf.model.scene.Node
import com.aitorgf.jgltf.model.scene.Scene
import com.aitorgf.jgltf.model.scene.Skin
import com.aitorgf.jgltf.model.texture.Image
import com.aitorgf.jgltf.model.texture.Sampler
import com.aitorgf.jgltf.model.texture.Texture
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.GltfValidator
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI

/**
 * Editable glTF document with a fixed asset version. Use [v1] for glTF 1.0 dictionaries.
 * The index-based typed collections represent glTF 2.0 arrays.
 */
class GltfDocument internal constructor(
    val json: ObjectNode,
    internal val store: BinaryStore,
    binaryBuffer: BinaryPayload?,
    internal val handlers: Map<String, ExtensionHandler> = emptyMap(),
    val version: GltfVersion = GltfVersion.V2_0,
) : AutoCloseable {
    /** Creates a document from existing in-memory resources. */
    internal constructor(
        json: ObjectNode,
        resources: Map<URI, ByteArray>,
        binaryBuffer: ByteArray?,
        handlers: Map<String, ExtensionHandler> = emptyMap(),
        version: GltfVersion = GltfVersion.V2_0,
    ) : this(json, BinaryStore(GltfStorage.MEMORY).apply {
        resources.forEach { (uri, bytes) -> this.resources[uri] = BinaryPayload.memory(bytes) }
    }, binaryBuffer?.let(BinaryPayload::memory), handlers, version)

    internal var binaryBuffer: BinaryPayload? = binaryBuffer
        private set

    /** Storage used for this document's managed binary data. */
    val storage: GltfStorage get() = store.mode

    /** Releases binary resources and deletes this document's temporary files. */
    @Throws(IOException::class)
    override fun close() {
        binaryBuffer = null
        store.close()
    }

    val v1: Gltf1Document? = if (version == GltfVersion.V1_0) Gltf1Document(this) else null

    val asset: Asset? get() = (json.get("asset") as? ObjectNode)?.let { Asset(this, it) }
    val accessors = elements("accessors", ::Accessor)
    val animations = elements("animations", ::Animation)
    val buffers = elements("buffers", ::Buffer)
    val bufferViews = elements("bufferViews", ::BufferView)
    val cameras = elements("cameras", ::Camera)
    val images = elements("images", ::Image)
    val materials = elements("materials", ::Material)
    val meshes = elements("meshes", ::Mesh)
    val nodes = elements("nodes", ::Node)
    val samplers = elements("samplers", ::Sampler)
    val scenes = elements("scenes", ::Scene)
    val skins = elements("skins", ::Skin)
    val textures = elements("textures", ::Texture)

    var scene: Scene?
        get() = json.get("scene")?.intOrNull()?.let(scenes::getOrNull)
        set(value) {
            check(v1 == null) { "Use v1.sceneId in glTF 1.0" }
            if (value == null) json.remove("scene") else json.put("scene", scenes.indexOfElement(value))
        }

    internal var indices = IndexSnapshot(json)
        private set

    private val binaryOwner = when {
        binaryBuffer == null -> null
        v1 != null -> v1.buffers[BINARY_BUFFER]
        else -> buffers.getOrNull(0)?.json
    }
    private val legacyBinaryUri = binaryOwner?.get("uri")

    /** Returns an editable root extension payload, adding its declaration if necessary. */
    @JvmOverloads
    fun editExtension(name: String, required: Boolean = false): ObjectNode = editExtensionOn(json, name, required)

    /** Creates or retrieves the payload on its owner and updates the document's extension declarations. */
    internal fun editExtensionOn(owner: ObjectNode, name: String, required: Boolean): ObjectNode {
        require(name.isNotBlank()) { "An extension name is required" }
        require(v1 == null || !required) { "glTF 1.0 supports extensionsUsed only" }
        val used = json.get("extensionsUsed")
        val requiredNames = json.get("extensionsRequired")
        val existing = owner.get("extensions")
        require(used == null || used is ArrayNode) { "Expected extensionsUsed array" }
        require(!required || requiredNames == null || requiredNames is ArrayNode) { "Expected extensionsRequired array" }
        require(existing == null || existing is ObjectNode) { "Expected extensions object" }
        val payload = existing?.get(name)
        require(payload == null || payload is ObjectNode) { "Expected an object for $name" }
        val declared = used ?: json.putArray("extensionsUsed")
        if (declared.none { it.textValue() == name }) declared.add(name)
        if (required) {
            val names = requiredNames as? ArrayNode ?: json.putArray("extensionsRequired")
            if (names.none { it.textValue() == name }) names.add(name)
        }
        val extensions = existing ?: owner.putObject("extensions")
        return payload ?: extensions.putObject(name)
    }

    /** Appends a non-empty buffer using this document's storage mode. */
    fun addBuffer(bytes: ByteArray): Buffer {
        check(v1 == null) { "Use v1.buffers and v1.setBuffer in glTF 1.0" }
        require(bytes.isNotEmpty()) { "A glTF buffer must contain at least one byte" }
        return buffers.add {
            it.byteLength = bytes.size
            it.uri = bufferUri(bytes)
        }
    }

    /**
     * Appends a buffer by reading [input] to EOF. The caller retains ownership of the stream.
     * Disk-backed documents stream directly into their temporary directory.
     */
    @Throws(IOException::class)
    fun addBuffer(input: InputStream): Buffer {
        check(v1 == null) { "Use v1.buffers and v1.setBuffer in glTF 1.0" }
        return buffers.add { buffer ->
            val payload = store.capture(input)
            require(payload.size > 0) { "A glTF buffer must contain at least one byte" }
            assignBuffer(buffer, payload)
        }
    }

    /** Updates [buffer] with a new managed payload, or a data URI in memory mode. */
    internal fun assignBuffer(buffer: Buffer, payload: BinaryPayload) {
        val mime = "application/octet-stream"
        buffer.uri = if (storage == GltfStorage.MEMORY) GltfIo.dataUri(mime, payload.read())
            else store.register(payload, mime)
        buffer.byteLength = payload.size
    }

    /** Streams a validated range of an existing buffer to the caller's output. */
    internal fun writeBuffer(buffer: Buffer, output: OutputStream, offset: Int, length: Int) {
        val payload = bufferPayload(buffer) ?: throw IOException("Buffer payload unavailable")
        if (offset < 0 || length < 0 || offset.toLong() + length > buffer.byteLength!!) {
            throw IOException("Buffer range is out of bounds")
        }
        com.aitorgf.jgltf.io.BinarySlice(payload, offset, length).writeTo(output)
    }

    /** Stores [bytes] as an inline URI or as a private file reference. */
    internal fun bufferUri(bytes: ByteArray, mediaType: String = "application/octet-stream"): String {
        store.checkOpen()
        if (storage == GltfStorage.MEMORY) return GltfIo.dataUri(mediaType, bytes)
        return store.register(store.capture(bytes.inputStream(), bytes.size.toLong()), mediaType)
    }

    /**
     * Appends the new entries in [collections] and extension declarations from a staged copy of this
     * document. Existing entries retain their identities. The copy must have been edited by appending
     * entries only, and the original must remain unchanged while those edits are staged.
     */
    @Throws(IOException::class)
    fun appendFrom(staged: GltfDocument, collections: List<String>) {
        store.checkOpen()
        staged.store.checkOpen()
        require(staged !== this && staged.version == version && storage == staged.storage)
        val additions = collections.distinct().associateWith { key ->
            val existing = json.get(key)
            val source = staged.json.get(key)
            require(existing == null || existing is ArrayNode)
            require(source == null || source is ArrayNode)
            val start = existing?.size() ?: 0
            require((source?.size() ?: 0) >= start)
            source?.drop(start).orEmpty()
        }
        val payloads = staged.store.resources.filterKeys { it !in store.resources }.mapValues { (_, payload) ->
            store.retain(payload)
        }
        store.resources.putAll(payloads)
        store.mediaTypes.putAll(staged.store.mediaTypes.filterKeys { it in payloads })
        for ((key, entries) in additions) {
            if (entries.isNotEmpty()) json.withArray(key).addAll(entries.map { it.deepCopy<JsonNode>() })
        }
        for (key in listOf("extensionsUsed", "extensionsRequired")) {
            staged.json.get(key)?.let { json.set<JsonNode>(key, it.deepCopy<JsonNode>()) }
        }
    }

    /** Reports issues without rejecting an otherwise readable document. */
    fun validate(): List<Diagnostic> = if (v1 == null) GltfValidator.validate(this) else Gltf1Validator.validate(this)

    /**
     * Returns an independently editable copy with the same loaded resources and extension handlers.
     * @throws IOException if the GLB buffer has been moved away from its required position.
     */
    @Throws(IOException::class)
    fun copy(): GltfDocument = copyForWrite()

    /** Moves a root object and applies the corresponding changes to core reference indices. */
    internal fun moveElement(collection: String, elements: ArrayNode, from: Int, to: Int) {
        require(!json.has("extensionsUsed") && !json.has("extensionsRequired")) {
            "Cannot remap indices in documents that declare extensions"
        }
        visitObjects(json) { _, objectNode ->
            require(!objectNode.has("extensions")) { "Cannot remap indices in extension payloads" }
        }
        require(collection != "buffers" || binaryOwner == null || (from != 0 && to != 0)) {
            "The GLB BIN buffer must remain first"
        }

        val updates = mutableListOf<() -> Unit>()
        GltfValidator.visitReferences(this) { target, index, update ->
            if (target == collection) {
                val newIndex = when {
                    index == from -> to
                    from < to && index in (from + 1)..to -> index - 1
                    to < from && index in to until from -> index + 1
                    else -> index
                }
                if (newIndex != index) updates += { update(newIndex) }
            }
        }
        val moved = elements.remove(from)
        elements.insert(to, moved)
        updates.forEach { it() }
        indices = IndexSnapshot(json)
    }

    /** Copies the JSON tree for extension hooks while retaining access to its resources. */
    internal fun copyForWrite(): GltfDocument {
        if (v1 != null) {
            val bin = v1.buffers[BINARY_BUFFER]?.let(::binaryPayload)
            return copyWith(json.deepCopy(), bin)
        }
        if (binaryOwner != null && json.path("buffers").any { it === binaryOwner } &&
            buffers.getOrNull(0)?.json !== binaryOwner && !binaryOwner.has("uri")
        ) throw IOException("The GLB BIN buffer must remain first")
        val bin = buffers.getOrNull(0)?.json?.let(::binaryPayload)
        return copyWith(json.deepCopy(), bin)
    }

    /** Creates an independently owned document with [root] and [bin], preserving the storage mode. */
    internal fun copyWith(
        root: ObjectNode,
        bin: BinaryPayload? = binaryBuffer,
        handlers: Map<String, ExtensionHandler> = this.handlers,
        version: GltfVersion = this.version,
        storage: GltfStorage = this.storage,
    ): GltfDocument {
        store.checkOpen()
        val target = BinaryStore(storage)
        try {
            for ((uri, payload) in store.resources) target.resources[uri] = target.retain(payload)
            target.mediaTypes.putAll(store.mediaTypes)
            GltfIo.spillInlineResources(root, target)
            return GltfDocument(root, target, bin?.let(target::retain), handlers, version)
        } catch (error: Throwable) {
            try {
                target.close()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Returns the original BIN payload only for its owning buffer object. */
    internal fun binaryPayload(buffer: ObjectNode): BinaryPayload? {
        store.checkOpen()
        return binaryBuffer.takeIf { buffer === binaryOwner && (v1 == null || buffer.get("uri") == legacyBinaryUri) }
    }

    /** Copies exactly the declared buffer bytes or throws when the payload is unavailable or too short. */
    internal fun readBuffer(buffer: Buffer): ByteArray =
        bufferPayload(buffer)?.read(0, buffer.byteLength!!) ?: throw IOException("Buffer payload unavailable")

    /** Finds the stored payload without interpreting the declared buffer length. */
    internal fun rawBufferPayload(buffer: Buffer): BinaryPayload? =
        if (buffer.uri == null) binaryPayload(buffer.json) else GltfIo.payloadFor(this, buffer.json)

    /** Finds the immutable payload and checks its length against the descriptor. */
    internal fun bufferPayload(buffer: Buffer): BinaryPayload? {
        val length = buffer.byteLength?.takeIf { it > 0 } ?: throw IOException("Invalid buffer byteLength")
        val payload = rawBufferPayload(buffer)
        if (payload != null && payload.size < length) throw IOException("Buffer is shorter than byteLength")
        return payload
    }

    /** Copies image bytes from a URI or buffer view, rejecting missing or out-of-range data. */
    internal fun readImage(image: Image): ByteArray {
        if (image.uri != null) {
            return GltfIo.payloadFor(this, image.json)?.read() ?: throw IOException("Image resource unavailable")
        }
        val view = image.bufferView ?: throw IOException("Image bufferView unavailable")
        val buffer = view.buffer ?: throw IOException("Image buffer unavailable")
        val bytes = bufferPayload(buffer) ?: throw IOException("Image buffer payload unavailable")
        val offset = view.byteOffset ?: 0
        val length = view.byteLength ?: throw IOException("Image bufferView byteLength unavailable")
        if (offset < 0 || length <= 0 || offset.toLong() + length > buffer.byteLength!!) {
            throw IOException("Image bufferView is out of bounds")
        }
        return bytes.read(offset, length)
    }

    /** Creates a typed, reorderable view of a top-level JSON collection. */
    private fun <T : GltfElement> elements(name: String, factory: (GltfDocument, ObjectNode) -> T) =
        GltfElements(this, json, name, factory, topLevel = true)
}
