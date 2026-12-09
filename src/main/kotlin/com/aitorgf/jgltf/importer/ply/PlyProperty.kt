package com.aitorgf.jgltf.importer.ply

/** Describes a scalar value or a list with an integer count followed by items of [type]. */
internal data class PlyProperty(val name: String, val type: PlyScalar, val countType: PlyScalar? = null)
