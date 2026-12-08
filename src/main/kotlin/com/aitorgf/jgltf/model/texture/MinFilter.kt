package com.aitorgf.jgltf.model.texture

/** Selects the sampling and mipmap filter used when a texture is minified. */
enum class MinFilter(val id: Int) {
    NEAREST(9728), LINEAR(9729), NEAREST_MIPMAP_NEAREST(9984), LINEAR_MIPMAP_NEAREST(9985),
    NEAREST_MIPMAP_LINEAR(9986), LINEAR_MIPMAP_LINEAR(9987),
}
