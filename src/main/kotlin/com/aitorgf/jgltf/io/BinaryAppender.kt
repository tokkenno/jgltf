package com.aitorgf.jgltf.io

import java.io.IOException
import java.io.OutputStream

/** Appends aligned binary ranges without retaining them in memory. */
internal class BinaryAppender(private val output: OutputStream) {
    var size: Int = 0
        private set

    /** Writes a range after optional alignment and returns its starting offset. */
    fun append(slice: BinarySlice, alignment: Int = 4): Int {
        val offset = align(alignment)
        if (offset.toLong() + slice.size > Int.MAX_VALUE) throw IOException("Binary output is too large")
        slice.writeTo(output)
        size = offset + slice.size
        return offset
    }

    /** Writes bytes after alignment, optionally restricting them to [length]. */
    fun append(bytes: ByteArray, length: Int = bytes.size): Int =
        append(BinarySlice(BinaryPayload.memory(bytes), 0, length))

    /** Pads to the next multiple of [alignment] and returns the aligned byte position. */
    fun align(alignment: Int = 4): Int {
        val padding = (alignment - size % alignment) % alignment
        if (size.toLong() + padding > Int.MAX_VALUE) throw IOException("Binary output is too large")
        repeat(padding) { output.write(0) }
        size += padding
        return size
    }
}
