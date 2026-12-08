package com.aitorgf.jgltf.io

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Reads and writes GLB 2 containers with little-endian lengths and aligned chunks. */
internal object Glb {
    private const val JSON = 0x4e4f534aL
    private const val BIN = 0x004e4942L

    /** Reads the container after the magic and version fields. */
    fun read(input: InputStream): Pair<ByteArray, ByteArray?> {
        var remaining = input.readUInt() - 12
        if (remaining < 8) throw IOException("Missing GLB JSON chunk")

        var json: ByteArray? = null
        var bin: ByteArray? = null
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
                    json = input.readSection(length)
                }
                BIN -> {
                    if (index != 1) throw IOException("Unexpected GLB BIN chunk")
                    bin = input.readSection(length)
                }
                else -> input.skipNBytes(length)
            }
            remaining -= length
            index++
        }
        return checkNotNull(json) to bin
    }

    /** Writes a GLB container, padding the JSON and BIN payloads to four-byte boundaries. */
    fun write(output: OutputStream, json: ByteArray, bin: ByteArray?) {
        val total = 12L + 8 + paddedSize(json) + (bin?.let { 8 + paddedSize(it) } ?: 0L)
        if (total > 0xffff_ffffL) throw IOException("GLB exceeds the maximum container length")
        output.writeUInt(GLB_MAGIC)
        output.writeUInt(2)
        output.writeUInt(total)
        output.writeChunk(JSON, json, 0x20)
        if (bin != null) output.writeChunk(BIN, bin, 0)
    }

    /** Writes the chunk header, payload, and padding using the supplied padding byte. */
    private fun OutputStream.writeChunk(type: Long, bytes: ByteArray, padding: Int) {
        val padded = paddedSize(bytes)
        writeUInt(padded)
        writeUInt(type)
        write(bytes)
        repeat((padded - bytes.size).toInt()) { write(padding) }
    }
}
