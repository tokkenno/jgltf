package com.aitorgf.jgltf.io

import java.io.InputStream
import java.io.OutputStream

/** A bounded portion of a binary payload. */
internal data class BinarySlice(val payload: BinaryPayload, val offset: Int, val size: Int) {
    /** Copies exactly this range into a byte array. */
    fun read(): ByteArray = payload.read(offset, size)

    /** Opens the underlying payload positioned at the start of this range. */
    fun open(): InputStream {
        val input = payload.open()
        try {
            input.skipNBytes(offset.toLong())
            return input
        } catch (error: Throwable) {
            input.close()
            throw error
        }
    }

    /** Streams only this range into the supplied output. */
    fun writeTo(output: OutputStream) {
        if (offset == 0) payload.writeTo(output, size)
        else open().use { output.copySection(it, size.toLong()) }
    }
}
