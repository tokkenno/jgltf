package com.aitorgf.jgltf.importer.obj

/** Names the axis that points up in the source model. glTF output always uses +Y as up. */
enum class UpAxis {
    /** The source uses +X as up. Positions and normals are rotated by +90° about Z. */
    X,

    /** The source already uses +Y as up and is not transformed. */
    Y,

    /** The source uses +Z as up. Positions and normals are rotated by -90° about X. */
    Z,
}
