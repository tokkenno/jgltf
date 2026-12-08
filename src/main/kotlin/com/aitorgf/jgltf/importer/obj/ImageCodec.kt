package com.aitorgf.jgltf.importer.obj

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO

/** Recognizes, transcodes and packs texture images with the JVM's image codecs. */
internal object ImageCodec {
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val jpeg = byteArrayOf(-1, -40, -1)

    /** Returns the core glTF media type of PNG or JPEG data, or null for any other format. */
    fun mediaType(bytes: ByteArray): String? = when {
        bytes.size >= png.size && png.indices.all { bytes[it] == png[it] } -> "image/png"
        bytes.size >= jpeg.size && jpeg.indices.all { bytes[it] == jpeg[it] } -> "image/jpeg"
        else -> null
    }

    /**
     * Returns PNG and JPEG data unchanged. When [transcode] is true, other formats that the JVM can decode,
     * such as BMP or GIF, are converted to PNG. Returns null for formats that cannot be used.
     */
    fun encode(bytes: ByteArray, transcode: Boolean): EncodedImage? {
        mediaType(bytes)?.let { return EncodedImage(bytes, it) }
        return if (transcode) decode(bytes)?.let(::png) else null
    }

    /** Decodes an image, or returns null if no installed codec can read it. */
    fun decode(bytes: ByteArray): BufferedImage? = try {
        ImageIO.read(ByteArrayInputStream(bytes))
    } catch (error: IOException) {
        null
    }

    /** Encodes an image as PNG. */
    fun png(image: BufferedImage): EncodedImage {
        val output = ByteArrayOutputStream()
        check(ImageIO.write(image, "png", output)) { "The JVM has no PNG encoder" }
        return EncodedImage(output.toByteArray(), "image/png")
    }

    /**
     * Combines the RGB channels of [color], or white when it is null, with one channel of [alpha] as the
     * alpha channel. The result has the larger width and height of both inputs; smaller inputs are scaled
     * with nearest-neighbour sampling.
     */
    fun combineAlpha(color: BufferedImage?, alpha: BufferedImage, channel: TextureChannel): EncodedImage {
        val width = maxOf(color?.width ?: 0, alpha.width)
        val height = maxOf(color?.height ?: 0, alpha.height)
        val result = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until height) for (x in 0 until width) {
            val rgb = color?.let { sample(it, x, y, width, height) and 0xffffff } ?: 0xffffff
            val a = channel.sample(sample(alpha, x, y, width, height))
            result.setRGB(x, y, a shl 24 or rgb)
        }
        return png(result)
    }

    /**
     * Packs scalar maps in the glTF metallic-roughness layout: roughness in green and metalness in blue.
     * A missing map is filled with 255, so that its material factor alone defines the value. Red is 255.
     */
    fun combineMetallicRoughness(
        metallic: BufferedImage?,
        metallicChannel: TextureChannel,
        roughness: BufferedImage?,
        roughnessChannel: TextureChannel,
    ): EncodedImage {
        val width = maxOf(metallic?.width ?: 1, roughness?.width ?: 1)
        val height = maxOf(metallic?.height ?: 1, roughness?.height ?: 1)
        val result = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) {
            val g = roughness?.let { roughnessChannel.sample(sample(it, x, y, width, height)) } ?: 255
            val b = metallic?.let { metallicChannel.sample(sample(it, x, y, width, height)) } ?: 255
            result.setRGB(x, y, 0xff shl 16 or (g shl 8) or b)
        }
        return png(result)
    }

    /** Reads the ARGB pixel of [image] that corresponds to (x, y) in an image of the target size. */
    private fun sample(image: BufferedImage, x: Int, y: Int, width: Int, height: Int): Int =
        image.getRGB(x * image.width / width, y * image.height / height)
}
