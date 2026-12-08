package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.validation.Diagnostic

/**
 * Holds the simplified document and what happened to each mesh.
 *
 * @property document new glTF 2.0 document; the source document is not modified.
 * @property meshes statistics of each simplified mesh, in mesh order.
 * @property diagnostics primitives that were not simplified and data that could not be compacted. Paths
 * are JSON Pointers into the source document.
 */
data class SimplificationResult(
    val document: GltfDocument,
    val meshes: List<MeshSimplification>,
    val diagnostics: List<Diagnostic>,
)
