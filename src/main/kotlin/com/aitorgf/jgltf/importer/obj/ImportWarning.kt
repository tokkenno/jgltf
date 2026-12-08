package com.aitorgf.jgltf.importer.obj

/**
 * Describes source data that the importer skipped, replaced or approximated.
 *
 * @property code stable identifier of the condition, such as `missing-texture`.
 * @property source OBJ or MTL resource where the condition was found, as a relative URI or `input`.
 * @property line one-based source line, or null when the condition is not tied to a line.
 * @property message human-readable explanation.
 */
data class ImportWarning(val code: String, val source: String, val line: Int?, val message: String)
