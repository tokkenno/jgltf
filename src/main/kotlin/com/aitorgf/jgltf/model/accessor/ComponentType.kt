package com.aitorgf.jgltf.model.accessor

/** Maps glTF component codes to scalar types and byte widths. */
enum class ComponentType(val id: Int, val byteSize: Int) {
    BYTE(5120, 1), UNSIGNED_BYTE(5121, 1), SHORT(5122, 2), UNSIGNED_SHORT(5123, 2),
    UNSIGNED_INT(5125, 4), FLOAT(5126, 4),
}
