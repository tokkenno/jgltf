package com.aitorgf.jgltf.model.v1

import com.aitorgf.jgltf.internal.codec.v1.LegacyResources
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.model.GltfDocument
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException

/** Version-specific editing and resource access for a native glTF 1.0 document. */
class Gltf1Document internal constructor(private val document: GltfDocument) {
    val accessors = Gltf1Objects(document.json, "accessors")
    val animations = Gltf1Objects(document.json, "animations")
    val buffers = Gltf1Objects(document.json, "buffers")
    val bufferViews = Gltf1Objects(document.json, "bufferViews")
    val cameras = Gltf1Objects(document.json, "cameras")
    val images = Gltf1Objects(document.json, "images")
    val materials = Gltf1Objects(document.json, "materials")
    val meshes = Gltf1Objects(document.json, "meshes")
    val nodes = Gltf1Objects(document.json, "nodes")
    val programs = Gltf1Objects(document.json, "programs")
    val samplers = Gltf1Objects(document.json, "samplers")
    val scenes = Gltf1Objects(document.json, "scenes")
    val shaders = Gltf1Objects(document.json, "shaders")
    val skins = Gltf1Objects(document.json, "skins")
    val techniques = Gltf1Objects(document.json, "techniques")
    val textures = Gltf1Objects(document.json, "textures")

    var sceneId: String?
        get() = document.json.get("scene")?.textValue()
        set(value) {
            if (value == null) document.json.remove("scene")
            else {
                require(scenes[value] != null) { "Unknown scene ID: $value" }
                document.json.put("scene", value)
            }
        }

    /** Returns a copy of the logical bytes of a named buffer. */
    @Throws(IOException::class)
    fun readBuffer(id: String): ByteArray = LegacyResources.buffer(document, id, requireObject(buffers, id)).copyOf()

    /** Returns the bytes addressed by a named buffer view. */
    @Throws(IOException::class)
    fun readBufferView(id: String): ByteArray = LegacyResources.view(document, id)

    /** Returns a copy of the encoded image, resolving an embedded buffer view when present. */
    @Throws(IOException::class)
    fun readImage(id: String): ByteArray = LegacyResources.payload(document, requireObject(images, id)).copyOf()

    /** Returns the shader source decoded as UTF-8. */
    @Throws(IOException::class)
    fun readShader(id: String): String = LegacyResources.payload(document, requireObject(shaders, id)).toString(Charsets.UTF_8)

    /** Replaces a buffer payload and updates its declared length without changing its ID. */
    @Throws(IOException::class)
    fun setBuffer(id: String, bytes: ByteArray) {
        requireObject(buffers, id).apply {
            put("uri", GltfIo.dataUri("application/octet-stream", bytes))
            put("byteLength", bytes.size)
        }
    }

    /** Replaces encoded image data while keeping its ID and unrelated metadata. */
    @Throws(IOException::class)
    fun setImage(id: String, mimeType: String, bytes: ByteArray) {
        require(mimeType == "image/png" || mimeType == "image/jpeg") { "Expected a PNG or JPEG media type" }
        replacePayload(requireObject(images, id), GltfIo.dataUri(mimeType, bytes))
    }

    /** Replaces a shader's source while retaining its ID and type. */
    @Throws(IOException::class)
    fun setShader(id: String, source: String) {
        replacePayload(requireObject(shaders, id), GltfIo.dataUri("text/plain", source.toByteArray(Charsets.UTF_8)))
    }

    /** Returns the named object or reports a missing resource. */
    private fun requireObject(collection: Gltf1Objects, id: String): ObjectNode =
        collection[id] ?: throw IOException("Unknown glTF 1.0 resource ID: $id")

    /** Changes a resource to a URI and removes its former binary binding. */
    private fun replacePayload(node: ObjectNode, uri: String) {
        LegacyResources.removeBinaryBinding(node)
        node.put("uri", uri)
    }
}
