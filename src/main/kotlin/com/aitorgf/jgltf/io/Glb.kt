package com.aitorgf.jgltf.io

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Reads and writes GLB 2 containers with little-endian lengths and aligned chunks. */
internal object Glb {
    private const val JSON = 0x4e4f534aL
    private const val BIN = 0x004e4942L

    /** Reads the container after the magic and version fields. */
    fun read(input: InputStream, store: BinaryStore): Pair<BinaryPayload, BinaryPayload?> {
        var remaining = input.readUInt() - 12
        if (remaining < 8) throw IOException("Missing GLB JSON chunk")

        var json: BinaryPayload? = null
        var bin: BinaryPayload? = null
        var index = 0
        while (remaining > 0) {
            if (remaining < 8) throw IOException("Incomplete GLB chunk header")
            val length = input.readUInt()
            val type = input.readUInt()
            remaining -= 8
            if (length % 4 != 0L || length > remaining) throw IOException("Invalid GLB chunk length")
            if (index == 0 && type != JSON) throw IOException("GLB must start with a JSON chunk")
            when (type) {
                JSON -> {
                    if (index != 0) throw IOException("Unexpected GLB JSON chunk")
                    json = store.capture(input, length)
                }
                BIN -> {
                    if (index != 1) throw IOException("Unexpected GLB BIN chunk")
                    bin = store.capture(input, length)
                }
                else -> input.skipNBytes(length)
            }
            remaining -= length
            index++
        }
        return checkNotNull(json) to bin
    }

    /** Writes a GLB container, padding the JSON and BIN payloads to four-byte boundaries. */
    fun write(output: OutputStream, json: BinaryPayload, bin: GlbBinaryChunk?) {
        val total = 12L + 8 + paddedSize(json.size) + (bin?.let { 8 + paddedSize(it.size) } ?: 0L)
        if (total > 0xffff_ffffL) throw IOException("GLB exceeds the maximum container length")
        output.writeUInt(GLB_MAGIC)
        output.writeUInt(2)
        output.writeUInt(total)
        output.writeChunk(JSON, json, json.size, 0x20)
        if (bin != null) {
            val padded = paddedSize(bin.size)
            output.writeUInt(padded)
            output.writeUInt(BIN)
            bin.writeTo(output)
            repeat((padded - bin.size).toInt()) { output.write(0) }
        }
    }

    /** Writes the chunk header, payload, and padding using the supplied padding byte. */
    private fun OutputStream.writeChunk(type: Long, bytes: BinaryPayload, length: Int, padding: Int) {
        val padded = paddedSize(length)
        writeUInt(padded)
        writeUInt(type)
        bytes.writeTo(this, length)
        repeat((padded - length).toInt()) { write(padding) }
    }
}
