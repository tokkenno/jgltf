package com.aitorgf.jgltf.importer.ply

/** Describes a polygon, optional UV pairs in corner order, and its optional zero-based texture index. */
internal class PlyFace(val vertices: IntArray, val uv: FloatArray?, val texture: Long?)
