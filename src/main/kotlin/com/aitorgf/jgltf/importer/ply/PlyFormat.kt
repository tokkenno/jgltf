package com.aitorgf.jgltf.importer.ply

/** Encodings supported by the PLY 1.0 header. */
internal enum class PlyFormat(val keyword: String) {
    ASCII("ascii"),
    LITTLE_ENDIAN("binary_little_endian"),
    BIG_ENDIAN("binary_big_endian"),
}
