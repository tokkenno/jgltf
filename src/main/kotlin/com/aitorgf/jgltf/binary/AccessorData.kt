package com.aitorgf.jgltf.binary

import com.aitorgf.jgltf.model.accessor.ComponentType
import java.nio.ByteBuffer

/** Reads components from a validated byte range with a fixed element stride. */
internal class AccessorData(private val bytes: ByteBuffer, private val offset: Int, private val stride: Int) {
    /** Decodes one component at an element-relative offset and optionally normalizes it. */
    fun read(index: Int, componentOffset: Int, type: ComponentType, normalized: Boolean): Double {
        val position = offset + index * stride + componentOffset
        return when (type) {
            ComponentType.BYTE -> bytes.get(position).toDouble().let { if (normalized) (it / 127).coerceAtLeast(-1.0) else it }
            ComponentType.UNSIGNED_BYTE -> (bytes.get(position).toInt() and 0xff).toDouble().let { if (normalized) it / 255 else it }
            ComponentType.SHORT -> bytes.getShort(position).toDouble().let { if (normalized) (it / 32767).coerceAtLeast(-1.0) else it }
            ComponentType.UNSIGNED_SHORT -> (bytes.getShort(position).toInt() and 0xffff).toDouble().let { if (normalized) it / 65535 else it }
            ComponentType.UNSIGNED_INT -> Integer.toUnsignedLong(bytes.getInt(position)).toDouble()
            ComponentType.FLOAT -> bytes.getFloat(position).toDouble()
        }
    }
}
