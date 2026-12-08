package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.api.ResourceResolver
import java.io.IOException
import java.net.URI

/**
 * Shares the resource resolver, the loaded resources and the warnings of one import.
 *
 * @property options options of the import in progress.
 */
internal class ImportContext(private val resolver: ResourceResolver?, val options: ObjImportOptions) {
    private val loaded = HashMap<URI, ByteArray>()

    /** Warnings collected so far, in the order they were reported. */
    val warnings = mutableListOf<ImportWarning>()

    /** Records a warning about [source] and, when known, its one-based [line]. */
    fun warn(code: String, source: String, line: Int?, message: String) {
        warnings += ImportWarning(code, source, line, message)
    }

    /**
     * Opens the first candidate that the resolver can read and returns its URI and bytes, or null if none
     * can be read. Each resource is read once; the resolver's streams are closed after reading.
     * Failures are not reported here, so that the caller can describe the missing resource.
     *
     * @return the URI that was read and its contents, or null with the last error message in [lastError].
     */
    fun load(candidates: List<URI>): Pair<URI, ByteArray>? {
        lastError = if (candidates.isEmpty()) "the reference is empty" else null
        for (uri in candidates) {
            loaded[uri]?.let { return uri to it }
            try {
                val stream = resolver?.open(uri) ?: throw IOException("no resource resolver was supplied")
                val bytes = stream.use { it.readBytes() }
                loaded[uri] = bytes
                return uri to bytes
            } catch (error: IOException) {
                lastError = listOfNotNull(error.javaClass.simpleName, error.message).joinToString(": ")
            }
        }
        return null
    }

    /** Message of the last failure seen by [load], or null when the last call succeeded. */
    var lastError: String? = null
        private set
}
