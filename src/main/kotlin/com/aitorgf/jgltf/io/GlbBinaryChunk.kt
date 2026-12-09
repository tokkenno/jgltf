package com.aitorgf.jgltf.io

import java.io.IOException
import java.io.OutputStream

/** Plans one GLB BIN chunk from existing payloads without allocating a combined buffer. */
internal class GlbBinaryChunk {
    private val slices = mutableListOf<Pair<Int, BinarySlice>>()
    var size: Int = 0
        private set

    /** Adds a slice at an aligned location and returns its offset in the chunk. */
    fun append(slice: BinarySlice, alignmentRemainder: Int = 0): Int {
        val padding = (alignmentRemainder - size) and 3
        val start = size.toLong() + padding
        if (start + slice.size > Int.MAX_VALUE) throw IOException("GLB BIN chunk exceeds the supported buffer size")
        slices += padding to slice
        size = (start + slice.size).toInt()
        return start.toInt()
    }

    /** Streams the complete chunk body, leaving container padding to the caller. */
    fun writeTo(output: OutputStream) {
        for ((padding, slice) in slices) {
            repeat(padding) { output.write(0) }
            slice.writeTo(output)
        }
    }
}
