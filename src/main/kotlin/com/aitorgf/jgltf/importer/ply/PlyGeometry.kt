package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.importer.obj.FloatArrayBuilder

/** Holds the vertex channels and polygon indices collected from one PLY file. */
internal class PlyGeometry {
    val positions = FloatArrayBuilder()
    val normals = FloatArrayBuilder()
    val uv = FloatArrayBuilder()
    val colors = FloatArrayBuilder()
    var colorWidth = 0
    val faces = mutableListOf<PlyFace>()
}
