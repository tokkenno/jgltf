package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.validation.Diagnostic

/**
 * Holds a glTF 2.0 document migrated from glTF 1.0 and the losses found while migrating it.
 *
 * @property document new, editable glTF 2.0 document. The source document is not modified.
 * @property diagnostics data that was dropped, approximated or could not be migrated. Each path is a JSON
 * Pointer into the source glTF 1.0 document. Warnings describe approximations and dropped data; errors
 * describe references that could not be migrated and usually leave the new document invalid.
 */
data class MigrationResult(val document: GltfDocument, val diagnostics: List<Diagnostic>)
