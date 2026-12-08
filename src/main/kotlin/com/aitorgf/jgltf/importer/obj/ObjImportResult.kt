package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.GltfDocument

/**
 * Holds the glTF 2.0 document produced from an OBJ model and the conditions found while importing it.
 *
 * @property document editable document whose first buffer holds all geometry and images. It is written
 * with `Gltf.write` like a document read from GLB: in the BIN chunk of a GLB or as a data URI in JSON.
 * @property warnings skipped statements, missing resources and approximations, in the order they were found.
 */
data class ObjImportResult(val document: GltfDocument, val warnings: List<ImportWarning>)
