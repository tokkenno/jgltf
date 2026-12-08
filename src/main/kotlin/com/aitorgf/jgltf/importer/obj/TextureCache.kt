package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.texture.Image
import com.aitorgf.jgltf.model.texture.MagFilter
import com.aitorgf.jgltf.model.texture.MinFilter
import com.aitorgf.jgltf.model.texture.Sampler
import com.aitorgf.jgltf.model.texture.Texture
import com.aitorgf.jgltf.model.texture.WrapMode
import java.awt.image.BufferedImage

/**
 * Loads MTL maps and creates each glTF image, texture and sampler once.
 *
 * @param document document that receives the images, textures and samplers.
 * @param binary buffer where the encoded images are stored.
 * @param context resolver, options and warnings of the import.
 */
internal class TextureCache(
    private val document: GltfDocument,
    private val binary: BinaryBuilder,
    private val context: ImportContext,
) {
    private val images = HashMap<String, Image?>()
    private val textures = HashMap<Pair<String, Boolean>, Texture?>()
    private val decoded = HashMap<String, BufferedImage?>()
    private val files = HashMap<String, ByteArray?>()
    private val samplers = HashMap<Boolean, Sampler>()

    /** Returns the texture for a map file, or null after reporting why the file cannot be used. */
    fun texture(map: MtlTexture): Texture? = texture(map.key, map.clamp) { encode(map) }

    /**
     * Returns the texture for an image identified by [key] with the wrapping selected by [clamp].
     * [encode] is called once per key to produce the image; when it returns null, so does every request
     * for that key.
     */
    fun texture(key: String, clamp: Boolean, encode: () -> EncodedImage?): Texture? =
        textures.memo(key to clamp) {
            val source = images.memo(key) { encode()?.let { image(key, it) } } ?: return@memo null
            document.textures.add {
                it.source = source
                it.sampler = sampler(clamp)
            }
        }

    /** Decodes a map for packing, or returns null after reporting why it cannot be decoded. */
    fun decode(map: MtlTexture): BufferedImage? = decoded.memo(map.key) {
        bytes(map)?.let { bytes ->
            ImageCodec.decode(bytes).also {
                if (it == null) warn(map, "undecodable-image", "Cannot decode '${map.reference}' to combine it with other maps")
            }
        }
    }

    /** Loads a map file as PNG or JPEG data, or returns null after reporting why it cannot be used. */
    private fun encode(map: MtlTexture): EncodedImage? = bytes(map)?.let { bytes ->
        ImageCodec.encode(bytes, context.options.packTextures).also {
            if (it == null) warn(map, "unsupported-image", "Ignored '${map.reference}': glTF core images must be PNG or JPEG")
        }
    }

    /** Stores an encoded image in the buffer and adds an image named after the file part of [key]. */
    private fun image(key: String, encoded: EncodedImage): Image {
        val view = binary.view(encoded.bytes, null)
        return document.images.add {
            it.bufferView = view
            it.mimeType = encoded.mimeType
            it.name = key.substringAfterLast('/').substringBeforeLast('.')
        }
    }

    /** Loads the bytes of a map once, reporting a missing file only the first time. */
    private fun bytes(map: MtlTexture): ByteArray? = files.memo(map.key) {
        context.load(map.candidates)?.second.also {
            if (it == null) warn(map, "missing-texture", "Cannot read texture '${map.reference}': ${context.lastError}")
        }
    }

    /** Returns the cached value for [key], computing and caching it, null included, on the first request. */
    private fun <K, V> HashMap<K, V?>.memo(key: K, compute: () -> V?): V? =
        if (containsKey(key)) get(key) else compute().also { put(key, it) }

    /** Returns the shared linear, mipmapped sampler that repeats or clamps texture coordinates. */
    private fun sampler(clamp: Boolean): Sampler = samplers.getOrPut(clamp) {
        val wrap = if (clamp) WrapMode.CLAMP_TO_EDGE else WrapMode.REPEAT
        document.samplers.add {
            it.magFilter = MagFilter.LINEAR
            it.minFilter = MinFilter.LINEAR_MIPMAP_LINEAR
            it.wrapS = wrap
            it.wrapT = wrap
        }
    }

    /** Records a warning at the declaration of [map]. */
    private fun warn(map: MtlTexture, code: String, message: String) = context.warn(code, map.source, map.line, message)
}
