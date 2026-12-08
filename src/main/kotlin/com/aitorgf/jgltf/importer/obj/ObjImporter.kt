package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.api.DirectoryResourceResolver
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.model.GltfVersion
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Imports Wavefront OBJ models, their MTL libraries and their textures as glTF 2.0 documents.
 *
 * Resources are opened like the resources of a glTF document: the `Path` overload resolves `mtllib` and map
 * file names relative to the OBJ file, and the stream overload passes them to a [ResourceResolver] as
 * relative URIs. A reference that cannot be opened is retried by its file name alone, in the directory of
 * the file that declares it. Missing libraries and textures produce warnings instead of failures.
 *
 * ```kotlin
 * val result = ObjImporter().read(Path.of("model.obj"))
 * Gltf.write(result.document, Path.of("model.glb"))
 * ```
 *
 * @property options conversion options.
 * @property session session whose extension handlers the imported document uses.
 */
class ObjImporter @JvmOverloads constructor(
    val options: ObjImportOptions = ObjImportOptions(),
    val session: GltfSession = GltfSession(),
) {
    /**
     * Imports an OBJ file. Without [resolver], resources are opened from the file's directory.
     *
     * @throws IOException if the OBJ file cannot be read, is malformed or contains no geometry.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(path: Path, resolver: ResourceResolver? = null): ObjImportResult {
        val name = path.fileName?.toString() ?: throw IOException("Expected a file path: $path")
        val base = ObjPaths.fileUri(name) ?: throw IOException("Cannot represent $name as a URI")
        val fileResolver = resolver ?: DirectoryResourceResolver(path.toAbsolutePath().parent)
        return Files.newInputStream(path).use { import(it, fileResolver, base, name) }
    }

    /**
     * Imports an OBJ model read until the end of [input], without closing it. Libraries and textures are
     * requested from [resolver] with URIs relative to the OBJ; without a resolver they are reported missing.
     *
     * @throws IOException if the OBJ text is malformed or contains no geometry.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(input: InputStream, resolver: ResourceResolver? = null): ObjImportResult =
        import(input, resolver, ObjPaths.STREAM_BASE, "input")

    /** Parses the OBJ, loads its libraries and assembles the document. */
    private fun import(input: InputStream, resolver: ResourceResolver?, base: URI, source: String): ObjImportResult {
        val context = ImportContext(resolver, options)
        val model = ObjParser(context, source).parse(input)
        val library = LinkedHashMap<String, MtlMaterial>()
        for (reference in model.libraries) {
            val loaded = context.load(ObjPaths.candidates(base, reference))
            if (loaded == null) {
                context.warn("missing-library", source, null, "Cannot read material library '$reference': ${context.lastError}")
                continue
            }
            val (uri, bytes) = loaded
            for (material in MtlParser(context, uri).parse(bytes.inputStream())) {
                if (library.putIfAbsent(material.name, material) != null) {
                    context.warn("duplicate-material", material.source, material.line, "Material '${material.name}' is already defined")
                }
            }
        }
        val handlers = session.registry.snapshot(GltfVersion.V2_0.assetVersion)
        val document = GltfAssembler(handlers, context, source).assemble(model, library)
        return ObjImportResult(document, context.warnings.toList())
    }
}
