package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.Severity

/** Collects the diagnostics of one migration in the order they are found. */
internal class MigrationLog {
    /** Diagnostics reported so far. */
    val diagnostics = mutableListOf<Diagnostic>()

    /** Reports data that was dropped or approximated at [path] of the source document. */
    fun warning(path: String, code: String, message: String) {
        diagnostics += Diagnostic(Severity.WARNING, code, path, message)
    }

    /** Reports data at [path] of the source document that could not be migrated. */
    fun error(path: String, code: String, message: String) {
        diagnostics += Diagnostic(Severity.ERROR, code, path, message)
    }
}
