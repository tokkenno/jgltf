package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.extensions.ExtensionContext
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.Severity
import java.io.IOException

/**
 * Handles the Draco mesh compression extension in glTF 2.0 documents.
 * The read and write hooks preserve compressed geometry for round trips.
 */
object DracoExtension : ExtensionHandler {
    /** The Khronos extension name used in glTF documents. */
    const val NAME = "KHR_draco_mesh_compression"

    private val primitivePath = Regex("/meshes/[0-9]+/primitives/[0-9]+/extensions/$NAME")

    /** Returns the Khronos name for Draco mesh compression. */
    override fun extensionName(): String = NAME

    /**
     * Checks the primitive extension at [context], including its compressed buffer view and
     * attribute ID mapping. Returns diagnostics without changing the document.
     */
    override fun validate(context: ExtensionContext): List<Diagnostic> = try {
        if (!primitivePath.matches(context.path)) throw IOException("Draco is only valid on mesh primitives")
        DracoPrimitive.parse(context.document, context.owner, context.payload)
        emptyList()
    } catch (error: IOException) {
        listOf(Diagnostic(Severity.ERROR, "INVALID_DRACO", context.path, error.message ?: "Invalid Draco payload"))
    }
}
