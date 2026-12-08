package com.aitorgf.jgltf.simplify

/** Says how the values of a vertex attribute are combined when two vertices collapse. */
internal enum class AttributeKind {
    /** `TEXCOORD_0`: placed at the point of least error of the texture-aware quadric. */
    TEXTURE,

    /** `NORMAL`: interpolated and renormalized. */
    NORMAL,

    /** `TANGENT`: direction interpolated and renormalized, handedness taken from the nearer vertex. */
    TANGENT,

    /** Colors, other texture coordinates and morph target displacements: interpolated. */
    LINEAR,

    /** Joints, weights and integer attributes: copied from the nearer vertex. */
    NEAREST,
}
