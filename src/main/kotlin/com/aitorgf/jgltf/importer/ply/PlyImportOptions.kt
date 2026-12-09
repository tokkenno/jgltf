package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.importer.obj.UpAxis

/** Configures the source up axis. The importer rotates positions and normals to glTF's +Y up axis. */
data class PlyImportOptions @JvmOverloads constructor(val upAxis: UpAxis = UpAxis.Y)
