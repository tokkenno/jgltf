package com.aitorgf.jgltf.io

import java.io.EOFException
import java.io.InputStream
import java.io.Reader
import java.nio.charset.StandardCharsets.US_ASCII
import java.util.Base64

/** Streams the contents of a JSON data URI string in bounded Base64 blocks. */
internal class DataUriReader(
    private val source: InputStream,
    private var remaining: Int,
    mediaType: String,
) : Reader() {
    private val encoder = Base64.getEncoder()
    private var chunk = "data:$mediaType;base64,"
    private var position = 0
    val length: Long = chunk.length + ((remaining.toLong() + 2) / 3) * 4

    /** Writes up to [length] characters from the header and encoded blocks. */
    override fun read(output: CharArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == chunk.length) {
            if (remaining == 0) return -1
            val count = minOf(remaining, 6 * 1024)
            val bytes = source.readNBytes(count)
            if (bytes.size != count) throw EOFException("Incomplete data URI payload")
            remaining -= count
            chunk = String(encoder.encode(bytes), US_ASCII)
            position = 0
        }
        val count = minOf(length, chunk.length - position)
        chunk.toCharArray(output, offset, position, position + count)
        position += count
        return count
    }

    /** Closes the binary input. */
    override fun close() = source.close()
}
