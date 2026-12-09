package com.aitorgf.jgltf.io

import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Random-access reader that keeps at most one small page of a file payload on the heap. */
internal class BinaryReader(
    private val channel: FileChannel?,
    private val page: ByteBuffer,
    val length: Int,
) : AutoCloseable {
    private var start = 0
    private var end = if (channel == null) length else 0

    /** Reads one signed byte at [position]. */
    fun byte(position: Int): Byte = page.get(offset(position, 1))

    /** Reads a little-endian short at [position]. */
    fun short(position: Int): Short = page.getShort(offset(position, 2))

    /** Reads a little-endian integer at [position]. */
    fun int(position: Int): Int = page.getInt(offset(position, 4))

    /** Reads a little-endian float at [position]. */
    fun float(position: Int): Float = page.getFloat(offset(position, 4))

    /** Finds the page offset of a value, filling a page at the requested position on a miss. */
    private fun offset(position: Int, width: Int): Int {
        if (position < 0 || position.toLong() + width > length) throw EOFException("Binary read is out of bounds")
        if (position >= start && position <= end - width) return position - start
        val file = checkNotNull(channel)
        page.clear()
        page.limit(minOf(page.capacity(), length - position))
        var fileOffset = position.toLong()
        while (page.hasRemaining()) {
            val read = file.read(page, fileOffset)
            if (read < 0) throw EOFException("Incomplete binary payload")
            fileOffset += read
        }
        page.flip()
        start = position
        end = fileOffset.toInt()
        return 0
    }

    /** Closes the file channel, if one was opened. */
    override fun close() {
        channel?.close()
    }

    companion object {
        /** Allocates a little-endian page used by a disk reader. */
        fun page(): ByteBuffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    }
}
