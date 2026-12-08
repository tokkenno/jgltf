package com.aitorgf.jgltf

import java.io.ByteArrayInputStream
import java.io.FilterInputStream

/** Exposes a test stream that records closing and rejects marking and resetting. */
internal class TrackedInput(bytes: ByteArray) : FilterInputStream(ByteArrayInputStream(bytes)) {
    var closed = false

    /** Reports that the test stream does not support marking. */
    override fun markSupported() = false
    /** Fails the test if a caller attempts to mark the stream. */
    override fun mark(readlimit: Int) = error("mark is unsupported")
    /** Fails the test if a caller attempts to reset the stream. */
    override fun reset() = error("reset is unsupported")

    /** Records that the input was closed and closes the backing stream. */
    override fun close() {
        closed = true
        super.close()
    }
}
