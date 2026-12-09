package com.aitorgf.jgltf.io

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path

/** Immutable binary payload held in memory or referenced by an owned file. */
internal class BinaryPayload private constructor(
    private val bytes: ByteArray?,
    internal val file: Path?,
    val size: Int,
) {
    /** Opens the payload at the beginning. The caller closes the stream. */
    fun open(): InputStream = bytes?.inputStream() ?: Files.newInputStream(checkNotNull(file))

    /** Opens a bounded little-endian reader without loading the complete file into memory. */
    fun reader(length: Int = size): BinaryReader {
        require(length in 0..size)
        if (bytes != null) return BinaryReader(null, ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN), length)
        val page = BinaryReader.page()
        return BinaryReader(FileChannel.open(checkNotNull(file)), page, length)
    }

    /** Reads a bounded range, allocating only the requested number of bytes. */
    fun read(offset: Int = 0, length: Int = size): ByteArray {
        require(offset >= 0 && length >= 0 && offset.toLong() + length <= size)
        if (bytes != null) return bytes.copyOfRange(offset, offset + length)
        return open().use { input ->
            input.skipNBytes(offset.toLong())
            input.readNBytes(length).also { if (it.size != length) throw EOFException("Incomplete binary payload") }
        }
    }

    /** Streams [length] bytes to the supplied output without closing it. */
    fun writeTo(output: OutputStream, length: Int = size) {
        require(length in 0..size)
        if (bytes != null) output.write(bytes, 0, length)
        else open().use { output.copySection(it, length.toLong()) }
    }

    companion object {
        /** Wraps bytes that the caller has transferred to the payload. */
        fun memory(bytes: ByteArray): BinaryPayload = BinaryPayload(bytes, null, bytes.size)

        /** References an owned file whose length has already been checked. */
        fun disk(path: Path, size: Int): BinaryPayload = BinaryPayload(null, path, size)
    }
}

/** Copies exactly [length] bytes and rejects truncated input. */
internal fun OutputStream.copySection(input: InputStream, length: Long) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var remaining = length
    while (remaining > 0) {
        val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (count < 0) throw EOFException("Incomplete binary payload")
        write(buffer, 0, count)
        remaining -= count
    }
}
