package com.aitorgf.jgltf.model.mesh

/** Maps glTF primitive codes to vertex assembly modes. */
enum class PrimitiveMode(val id: Int) {
    POINTS(0), LINES(1), LINE_LOOP(2), LINE_STRIP(3), TRIANGLES(4), TRIANGLE_STRIP(5), TRIANGLE_FAN(6),
}
