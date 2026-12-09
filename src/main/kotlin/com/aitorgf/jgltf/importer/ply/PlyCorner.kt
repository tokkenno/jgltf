package com.aitorgf.jgltf.importer.ply

/** Identifies the glTF vertex for one source vertex and its UV pair within a primitive. */
internal data class PlyCorner(val vertex: Int, val u: Float, val v: Float)
