package com.aitorgf.jgltf.model.buffer

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException
import java.io.OutputStream
import java.util.function.Consumer

/** Describes one binary payload referenced by glTF buffer views. */
class Buffer internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var uri by string()
    var byteLength by int()
    /** Reads a copy of the declared bytes. */
    @Throws(IOException::class)
    fun readBytes(): ByteArray = document.readBuffer(this)

    /** Reads only the requested range within the declared buffer length. */
    @Throws(IOException::class)
    fun readBytes(offset: Int, length: Int): ByteArray {
        val payload = document.bufferPayload(this) ?: throw IOException("Buffer payload unavailable")
        if (offset < 0 || length < 0 || offset.toLong() + length > byteLength!!) {
            throw IOException("Buffer range is out of bounds")
        }
        return payload.read(offset, length)
    }

    /** Streams the requested range without closing [output]. */
    @Throws(IOException::class)
    fun writeTo(output: OutputStream, offset: Int, length: Int) = document.writeBuffer(this, output, offset, length)

    /** Replaces this buffer with non-empty bytes written to a library-owned stream by [writer]. */
    @Throws(IOException::class)
    fun replaceBytes(writer: Consumer<OutputStream>) {
        val payload = document.store.write { writer.accept(it) }
        require(payload.size > 0) { "A glTF buffer must contain at least one byte" }
        document.assignBuffer(this, payload)
    }
}
