package com.aitorgf.jgltf.simplify

/**
 * Simplified geometry of one primitive, ready to be encoded.
 *
 * @property input source primitive, which gives the attribute layout and accessor types.
 * @property vertexCount number of glTF vertices.
 * @property positions three values per vertex.
 * @property records attribute values, [PrimitiveInput.stride] per vertex.
 * @property indices three vertex indices per triangle.
 */
internal class PrimitiveOutput(
    val input: PrimitiveInput,
    val vertexCount: Int,
    val positions: DoubleArray,
    val records: DoubleArray,
    val indices: IntArray,
)
