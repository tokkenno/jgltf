package com.aitorgf.jgltf.internal.codec.v1

import com.aitorgf.jgltf.io.BinaryPayload
import com.aitorgf.jgltf.io.BinaryStore
import com.aitorgf.jgltf.io.GLB_MAGIC
import com.aitorgf.jgltf.io.paddedSize
import com.aitorgf.jgltf.io.readUInt
import com.aitorgf.jgltf.io.writeUInt
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Implements the KHR_binary_glTF container used by glTF 1.0. */
internal object Glb1 {
    private const val HEADER_LENGTH = 20

    /** Reads JSON and BIN after the magic and version fields. The body may have zero bytes. */
    fun read(input: InputStream, store: BinaryStore): Pair<BinaryPayload, BinaryPayload?> {
        val total = input.readUInt()
        val contentLength = input.readUInt()
        val contentFormat = input.readUInt()
        if (contentFormat != 0L) throw IOException("Unsupported GLB 1 content format: $contentFormat")
        if (contentLength == 0L || contentLength > total - HEADER_LENGTH || contentLength % 4 != 0L) {
            throw IOException("Invalid GLB 1 content length")
        }
        val json = store.capture(input, contentLength)
        val bin = store.capture(input, total - HEADER_LENGTH - contentLength)
        return json to bin
    }

    /** Writes the legacy header, space-padded JSON, and the body at its aligned start. */
    fun write(output: OutputStream, json: BinaryPayload, bin: BinaryPayload?) {
        val contentLength = paddedSize(json.size)
        val total = HEADER_LENGTH + contentLength + (bin?.size ?: 0)
        if (total > 0xffff_ffffL) throw IOException("GLB exceeds the maximum container length")
        output.writeUInt(GLB_MAGIC)
        output.writeUInt(1)
        output.writeUInt(total)
        output.writeUInt(contentLength)
        output.writeUInt(0)
        json.writeTo(output)
        repeat((contentLength - json.size).toInt()) { output.write(0x20) }
        bin?.writeTo(output)
    }
}
