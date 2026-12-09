package com.aitorgf.jgltf.importer.stl

import com.aitorgf.jgltf.importer.obj.ImportWarning
import com.aitorgf.jgltf.model.GltfDocument

/** Holds the imported glTF [document], owned by the caller, and any recoverable [warnings]. */
data class StlImportResult(val document: GltfDocument, val warnings: List<ImportWarning>)
