package com.aitorgf.jgltf.importer.obj

import java.net.URI
import java.net.URISyntaxException

/** Converts file references written in OBJ and MTL files to URIs for a resource resolver. */
internal object ObjPaths {
    private val drive = Regex("^[A-Za-z]:/")

    /** URI used as the base of a model read from a stream: references resolve relative to the stream. */
    val STREAM_BASE: URI = URI("")

    /**
     * Returns a relative URI for a file name, or null if it cannot be represented as one.
     * Backslashes are treated as separators and characters such as spaces are percent-encoded.
     */
    fun fileUri(path: String): URI? = try {
        URI(null, null, "./" + path.replace('\\', '/'), null).normalize()
    } catch (error: URISyntaxException) {
        null
    }

    /**
     * Returns the URIs to try for a reference found in [base], in order: the reference resolved against the
     * directory of [base], then its file name alone in that directory. Absolute references, such as
     * `C:\textures\a.png` or `/home/a.png`, are tried by file name only, because exporters often write
     * paths of the machine where the model was created.
     */
    fun candidates(base: URI, reference: String): List<URI> {
        val path = reference.trim().removeSurrounding("\"").replace('\\', '/')
        if (path.isEmpty()) return emptyList()
        val absolute = path.startsWith("/") || drive.containsMatchIn(path) || "://" in path
        val name = path.substringAfterLast('/')
        val references = if (absolute) listOf(name) else listOf(path, name)
        return references.filter(String::isNotEmpty).mapNotNull { resolve(base, it) }.distinct()
    }

    /** Resolves a relative file path against the directory of [base] and normalizes dot segments. */
    private fun resolve(base: URI, path: String): URI? {
        val directory = base.path.orEmpty().substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        return fileUri(directory + path)
    }
}
