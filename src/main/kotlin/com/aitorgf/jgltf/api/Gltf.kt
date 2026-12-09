package com.aitorgf.jgltf.api

import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.migration.MigrationResult
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path

/** Provides the default entry points for creating, reading, and writing glTF documents. */
object Gltf {
    private val defaultSession = GltfSession()

    /** Creates a session that uses the supplied extension registry. */
    @JvmStatic
    @JvmOverloads
    fun withExtensions(registry: ExtensionRegistry, storage: GltfStorage = GltfStorage.MEMORY): GltfSession =
        GltfSession(registry, storage)

    /** Creates an empty document in the selected version using the default session. */
    @JvmStatic
    @JvmOverloads
    fun create(version: GltfVersion = GltfVersion.V2_0): GltfDocument = defaultSession.create(version)

    /** Opens a file and resolves relative resources against its directory unless a resolver is supplied. */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun read(path: Path, resolver: ResourceResolver? = null): GltfDocument =
        defaultSession.read(path, resolver)

    /** Reads one document without closing the supplied stream. */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun read(input: InputStream, resolver: ResourceResolver? = null): GltfDocument =
        defaultSession.read(input, resolver)

    /**
     * Migrates a glTF 1.0 document to a new glTF 2.0 document using the default session.
     *
     * @see GltfSession.migrate
     */
    @JvmStatic
    @Throws(IOException::class)
    fun migrate(document: GltfDocument): MigrationResult = defaultSession.migrate(document)

    /** Writes a document to a file, inferring the container from the path when no format is supplied. */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun write(document: GltfDocument, path: Path, format: GltfFormat = formatFor(path)) {
        defaultSession.write(document, path, format)
    }

    /** Writes the document without flushing or closing the supplied stream. */
    @JvmStatic
    @Throws(IOException::class)
    fun write(document: GltfDocument, output: OutputStream, format: GltfFormat) {
        defaultSession.write(document, output, format)
    }
}
