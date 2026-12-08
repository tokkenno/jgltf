package com.aitorgf.jgltf.io

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal const val GLB_MAGIC = 0x46546c67L

/** Reads an unsigned little-endian 32-bit field from a GLB container. */
internal fun InputStream.readUInt(): Long {
    val bytes = readNBytes(4)
    if (bytes.size != 4) throw EOFException("Truncated GLB header")
    var value = 0L
    for ((index, byte) in bytes.withIndex()) {
        value = value or ((byte.toLong() and 0xff) shl (8 * index))
    }
    return value
}

/** Reads exactly the given section length or throws if it cannot be held in memory or is truncated. */
internal fun InputStream.readSection(length: Long): ByteArray {
    if (length !in 0..Int.MAX_VALUE.toLong()) throw IOException("GLB section exceeds the supported in-memory size")
    val bytes = readNBytes(length.toInt())
    if (bytes.size.toLong() != length) throw EOFException("Truncated GLB section")
    return bytes
}

/** Writes the low 32 bits of a field in little-endian order. */
internal fun OutputStream.writeUInt(value: Long) {
    for (shift in 0..24 step 8) write(((value shr shift) and 0xff).toInt())
}

/** Rounds the payload length up to a multiple of four without integer overflow. */
internal fun paddedSize(bytes: ByteArray): Long = (bytes.size.toLong() + 3) and -4L
