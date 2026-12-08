package com.aitorgf.jgltf.model.accessor

/** Defines the logical dimensions of an accessor element, independent of byte padding. */
enum class AccessorType(val columns: Int, val rows: Int) {
    SCALAR(1, 1), VEC2(1, 2), VEC3(1, 3), VEC4(1, 4), MAT2(2, 2), MAT3(3, 3), MAT4(4, 4);

    val componentCount: Int get() = columns * rows
}
