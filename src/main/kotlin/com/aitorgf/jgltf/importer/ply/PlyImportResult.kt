package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.importer.obj.ImportWarning
import com.aitorgf.jgltf.model.GltfDocument

/** Holds the imported glTF [document], owned by the caller, and any recoverable [warnings]. */
data class PlyImportResult(val document: GltfDocument, val warnings: List<ImportWarning>)
