package com.aitorgf.jgltf.importer.stl

import com.aitorgf.jgltf.importer.obj.UpAxis

/** Selects the source up axis. The importer rotates the mesh to glTF's +Y up axis. */
data class StlImportOptions @JvmOverloads constructor(val upAxis: UpAxis = UpAxis.Y)
