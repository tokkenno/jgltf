package com.aitorgf.jgltf.validation

/** path is a JSON Pointer. The empty string identifies the document root. */
data class Diagnostic(val severity: Severity, val code: String, val path: String, val message: String)
