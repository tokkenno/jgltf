package com.aitorgf.jgltf.io

import java.io.IOException
import java.io.InputStream

/** Streams the percent-decoded bytes of a data URI without copying its encoded payload. */
internal class DataUriInput(private val text: String, start: Int) : InputStream() {
    private var offset = start
    private var codePoint = 0
    private var utf8Remaining = 0

    /** Reads one decoded byte, with UTF-8 encoding for characters that are not percent escaped. */
    override fun read(): Int {
        if (utf8Remaining > 0) {
            --utf8Remaining
            return 0x80 or ((codePoint shr (utf8Remaining * 6)) and 0x3f)
        }
        if (offset >= text.length) return -1
        val char = text[offset++]
        if (char == '%') {
            val high = text.getOrNull(offset++)?.digitToIntOrNull(16)
            val low = text.getOrNull(offset++)?.digitToIntOrNull(16)
            return if (high == null || low == null) throw IOException("Invalid data URI escape") else high * 16 + low
        }
        if (char.code < 0x80) return char.code
        codePoint = text.codePointAt(offset - 1)
        if (codePoint > 0xffff) offset++
        utf8Remaining = when {
            codePoint < 0x800 -> 1
            codePoint < 0x10000 -> 2
            else -> 3
        }
        val lead = when (utf8Remaining) { 1 -> 0xc0; 2 -> 0xe0; else -> 0xf0 }
        return lead or (codePoint shr (utf8Remaining * 6))
    }

    /** Fills a bounded chunk, propagating decoding failures. */
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        for (index in 0 until length) {
            val byte = read()
            if (byte < 0) return if (index == 0) -1 else index
            bytes[offset + index] = byte.toByte()
        }
        return length
    }
}
