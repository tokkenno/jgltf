package com.aitorgf.jgltf.simplify

/**
 * Geometry of one primitive for building test documents.
 *
 * @property positions three floats per vertex.
 * @property indices three indices per triangle, or null for non-indexed data.
 * @property attributes other float attributes by name, with their glTF type (`VEC2`, `VEC3`, `VEC4`).
 * @property mode glTF primitive mode, or null for the default.
 * @property extensions raw JSON of the primitive's `extensions` object, or null.
 * @property targets float attributes of each morph target.
 */
data class TestPrimitive(
    val positions: FloatArray,
    val indices: IntArray?,
    val attributes: Map<String, Pair<String, FloatArray>> = emptyMap(),
    val mode: Int? = null,
    val extensions: String? = null,
    val targets: List<Map<String, Pair<String, FloatArray>>> = emptyList(),
)
