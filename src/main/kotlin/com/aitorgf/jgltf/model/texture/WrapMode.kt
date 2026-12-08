package com.aitorgf.jgltf.model.texture

/** Selects how sampling maps texture coordinates outside the unit interval. */
enum class WrapMode(val id: Int) { CLAMP_TO_EDGE(33071), MIRRORED_REPEAT(33648), REPEAT(10497) }
