package com.aitorgf.jgltf.importer.ply

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Reads the text header and values from the same buffered stream, preserving binary payload bytes. */
internal class PlyReader(input: InputStream) {
    private val source = DataInputStream(BufferedInputStream(input))
    private var format = PlyFormat.ASCII

    /** Reads the header, leaving the stream positioned at the first body record. */
    fun header(): PlyHeader {
        if (line() != "ply") throw IOException("Missing PLY signature")
        val declaration = fields(line())
        if (declaration.size != 3 || declaration[0] != "format" || declaration[2] != "1.0") {
            throw IOException("Expected a PLY 1.0 format declaration")
        }
        format = PlyFormat.entries.firstOrNull { it.keyword == declaration[1] }
            ?: throw IOException("Unsupported PLY format: ${declaration[1]}")
        val elements = linkedMapOf<String, PlyElement>()
        val textures = mutableListOf<String>()
        var current: PlyElement? = null
        while (true) {
            val text = line().trim()
            val words = fields(text)
            when (words[0]) {
                "", "obj_info" -> continue
                "comment" -> {
                    val comment = fields(text, limit = 3)
                    if (comment.getOrNull(1) == "TextureFile") textures.add(comment.getOrElse(2) { "" })
                }
                "element" -> {
                    val count = words.getOrNull(2)?.toIntOrNull()
                    if (words.size != 3 || count == null || count < 0 || words[1] in elements) {
                        throw IOException("Invalid PLY element declaration: ${words.joinToString(" ")}")
                    }
                    current = PlyElement(words[1], count)
                    elements[current.name] = current
                }
                "property" -> {
                    val element = current ?: throw IOException("PLY property before element")
                    val property = property(words)
                    if (element.properties.any { it.name == property.name }) {
                        throw IOException("Duplicate PLY property: ${element.name}.${property.name}")
                    }
                    element.properties.add(property)
                }
                "end_header" -> {
                    if (words.size != 1) throw IOException("Invalid PLY end_header")
                    return PlyHeader(elements.values.toList(), textures)
                }
                else -> throw IOException("Unknown PLY header directive: ${words[0]}")
            }
        }
    }

    /** Reads a value according to the current encoding, or throws on invalid or truncated input. */
    fun number(type: PlyScalar): Double {
        if (format == PlyFormat.ASCII) return asciiNumber(type)
        val little = format == PlyFormat.LITTLE_ENDIAN
        return when (type) {
            PlyScalar.CHAR -> source.readByte().toDouble()
            PlyScalar.UCHAR -> source.readUnsignedByte().toDouble()
            PlyScalar.SHORT -> word(little).toDouble()
            PlyScalar.USHORT -> (word(little).toInt() and 0xffff).toDouble()
            PlyScalar.INT -> int(little).toDouble()
            PlyScalar.UINT -> Integer.toUnsignedLong(int(little)).toDouble()
            PlyScalar.FLOAT -> Float.fromBits(int(little)).toDouble()
            PlyScalar.DOUBLE -> Double.fromBits(source.readLong().let { if (little) java.lang.Long.reverseBytes(it) else it })
        }
    }

    /** Reads a list length that can be represented as a nonnegative Int. */
    fun count(type: PlyScalar): Int {
        val value = number(type)
        if (value < 0 || value > Int.MAX_VALUE) throw IOException("Invalid PLY list length: $value")
        return value.toInt()
    }

    /** Splits header fields on ASCII whitespace. */
    private fun fields(line: String, limit: Int = 0): List<String> = line.trim().split(Regex("[ \\t]+"), limit)

    /** Reads a header line terminated by LF or CRLF without decoding binary body bytes. */
    private fun line(): String {
        val content = ByteArrayOutputStream()
        while (true) {
            val byte = source.read()
            if (byte < 0) throw EOFException("Incomplete PLY header")
            if (byte == '\n'.code) return content.toString(Charsets.UTF_8).removeSuffix("\r")
            content.write(byte)
        }
    }

    /** Parses a property declaration and validates the list count type. */
    private fun property(words: List<String>): PlyProperty = when {
        words.size == 3 && words[1] != "list" -> PlyProperty(words[2], scalar(words[1]))
        words.size == 5 && words[1] == "list" -> {
            val count = scalar(words[2])
            if (count.range == null) throw IOException("PLY list counts must be integers")
            PlyProperty(words[4], scalar(words[3]), count)
        }
        else -> throw IOException("Invalid PLY property declaration: ${words.joinToString(" ")}")
    }

    /** Reads and validates one ASCII scalar token. */
    private fun asciiNumber(type: PlyScalar): Double {
        var byte = source.read()
        while (byte in 0..32) byte = source.read()
        if (byte < 0) throw EOFException("Incomplete PLY body")
        val token = buildString {
            while (byte > 32) {
                if (length == 128) throw IOException("PLY numeric token is too long")
                append(byte.toChar())
                byte = source.read()
            }
        }
        val value = when (type) {
            PlyScalar.FLOAT -> token.toFloatOrNull()?.toDouble()
            PlyScalar.DOUBLE -> token.toDoubleOrNull()
            else -> token.toLongOrNull()?.takeIf { it in checkNotNull(type.range) }?.toDouble()
        }
        return value ?: throw IOException("Invalid PLY ${type.keyword} value: $token")
    }

    /** Reads a signed 16-bit binary word in the requested byte order. */
    private fun word(little: Boolean): Short = source.readShort().let { if (little) java.lang.Short.reverseBytes(it) else it }

    /** Reads a signed 32-bit binary word in the requested byte order. */
    private fun int(little: Boolean): Int = source.readInt().let { if (little) Integer.reverseBytes(it) else it }
}
