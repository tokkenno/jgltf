package com.aitorgf.jgltf.extensions

import com.aitorgf.jgltf.validation.Diagnostic
import java.io.IOException

/** Hooks run once per occurrence. Validation hooks should leave the document unchanged. */
interface ExtensionHandler {
    /** Returns the fixed, non-blank glTF name of the extension handled by this instance. */
    fun extensionName(): String

    /** Processes a payload after the document and its core resources have been loaded. */
    @Throws(IOException::class)
    fun read(context: ExtensionContext) {}

    /** Returns diagnostics for one extension payload without modifying the document. */
    fun validate(context: ExtensionContext): List<Diagnostic> = emptyList()

    /** Edits the serialization copy before resources are packaged. */
    @Throws(IOException::class)
    fun write(context: ExtensionContext) {}
}
