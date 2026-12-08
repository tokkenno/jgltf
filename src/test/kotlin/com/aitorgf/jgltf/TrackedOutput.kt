package com.aitorgf.jgltf

import java.io.ByteArrayOutputStream

/** Records explicit close and flush calls on an in-memory test stream. */
internal class TrackedOutput : ByteArrayOutputStream() {
    var closed = false
    var flushed = false

    /** Records that the output was closed. */
    override fun close() {
        closed = true
    }

    /** Records that the output was flushed. */
    override fun flush() {
        flushed = true
    }
}
