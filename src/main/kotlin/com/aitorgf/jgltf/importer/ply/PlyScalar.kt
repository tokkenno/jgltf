package com.aitorgf.jgltf.importer.ply

import java.io.IOException

/** PLY scalar types with their ASCII names, aliases and integer ranges. */
internal enum class PlyScalar(val keyword: String, val alias: String, val range: LongRange? = null) {
    CHAR("char", "int8", -128L..127L),
    UCHAR("uchar", "uint8", 0L..255L),
    SHORT("short", "int16", -32768L..32767L),
    USHORT("ushort", "uint16", 0L..65535L),
    INT("int", "int32", Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()),
    UINT("uint", "uint32", 0L..0xffffffffL),
    FLOAT("float", "float32"),
    DOUBLE("double", "float64"),
}

/** Resolves a PLY scalar name or throws if the encoding is unknown. */
internal fun scalar(name: String): PlyScalar =
    PlyScalar.entries.firstOrNull { it.keyword == name || it.alias == name }
        ?: throw IOException("Unsupported PLY property type: $name")
