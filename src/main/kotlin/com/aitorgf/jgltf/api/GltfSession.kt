package com.aitorgf.jgltf.api

import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.extensions
import com.aitorgf.jgltf.extensions.hasOpaqueExtensions
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.io.PreparedGltf
import com.aitorgf.jgltf.migration.Gltf1Migration
import com.aitorgf.jgltf.migration.MigrationResult
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path

/** Opens and creates documents with a configurable registry of glTF extension handlers. */
class GltfSession @JvmOverloads constructor(val registry: ExtensionRegistry = ExtensionRegistry()) {
    /** Creates an empty document with the selected version and a snapshot of its extension handlers. */
    @JvmOverloads
    fun create(version: GltfVersion = GltfVersion.V2_0): GltfDocument {
        val root = JsonNodeFactory.instance.objectNode()
        root.putObject("asset").put("version", version.assetVersion)
        return GltfDocument(root, emptyMap(), null, registry.snapshot(version.assetVersion), version)
    }

    /** Opens a file and resolves relative resources against its directory unless a resolver is supplied. */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(path: Path, resolver: ResourceResolver? = null): GltfDocument {
        val fileResolver = resolver ?: DirectoryResourceResolver(path.toAbsolutePath().parent)
        return Files.newInputStream(path).use { read(it, fileResolver) }
    }

    /** Reads one document without closing the supplied stream. */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(input: InputStream, resolver: ResourceResolver? = null): GltfDocument =
        GltfIo.read(input, resolver, registry).also { document ->
            for (context in extensions(document)) document.handlers[context.name]?.read(context)
        }

    /**
     * Migrates a glTF 1.0 document to a new glTF 2.0 document that uses this session's 2.0 extension handlers.
     *
     * The source document is not modified. Techniques, programs and shaders do not exist in glTF 2.0:
     * materials are approximated with metallic-roughness and every loss is reported in
     * [MigrationResult.diagnostics]. The new document shares the source's loaded resources and keeps
     * relative URIs, so it should be written next to the source or as GLB.
     *
     * @throws IllegalArgumentException if [document] is not a glTF 1.0 document.
     * @throws IOException if a buffer of the source document cannot be read.
     */
    @Throws(IOException::class)
    fun migrate(document: GltfDocument): MigrationResult {
        require(document.version == GltfVersion.V1_0) { "Only glTF 1.0 documents can be migrated to glTF 2.0" }
        return Gltf1Migration(document, registry.snapshot(GltfVersion.V2_0.assetVersion)).migrate()
    }

    /** Writes a prepared document to a file and closes the file stream. */
    @JvmOverloads
    @Throws(IOException::class)
    fun write(document: GltfDocument, path: Path, format: GltfFormat = formatFor(path)) {
        val prepared = prepare(document, format)
        Files.newOutputStream(path).use { prepared.writeTo(it) }
    }

    /** Writes the document without flushing or closing the supplied stream. */
    @Throws(IOException::class)
    fun write(document: GltfDocument, output: OutputStream, format: GltfFormat) {
        prepare(document, format).writeTo(output)
    }

    /** Runs extension write hooks on a copy when necessary, then packages the resources. */
    private fun prepare(document: GltfDocument, format: GltfFormat): PreparedGltf {
        checkOpaqueIndices(document)
        if (document.handlers.isEmpty()) return GltfIo.prepare(document, format)
        val copy = document.copyForWrite()
        for (context in extensions(copy)) copy.handlers[context.name]?.write(context)
        checkOpaqueIndices(copy)
        return GltfIo.prepare(copy, format)
    }

    /** Rejects index changes that may invalidate references in opaque extension payloads. */
    private fun checkOpaqueIndices(document: GltfDocument) {
        if (!hasOpaqueExtensions(document)) return
        val changed = document.indices.changedPaths(document.json)
        if (changed.isNotEmpty()) {
            throw IOException("Cannot preserve opaque extension references after index changes at ${changed.joinToString()}")
        }
    }
}

/** Chooses GLB for a .glb suffix and JSON glTF for other filenames. */
internal fun formatFor(path: Path): GltfFormat =
    if (path.fileName.toString().endsWith(".glb", ignoreCase = true)) GltfFormat.GLB else GltfFormat.GLTF
