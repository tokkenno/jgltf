package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.api.DirectoryResourceResolver
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.io.BinaryAppender
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.model.material.Material
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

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
     * Appends the requested [names] from the Wavefront material library at [path] to [document].
     * Returns the glTF materials by their original names. Texture paths are relative to [path].
     * Logs material import warnings and continues when a texture cannot be read.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0.
     * @throws IOException if the library cannot be read or a requested material is undefined or ambiguous.
     */
    @Throws(IOException::class)
    fun readMaterials(document: GltfDocument, path: Path, names: Set<String>): Map<String, Material> {
        require(document.version == GltfVersion.V2_0) { "Materials require a glTF 2.0 document" }
        val filename = path.fileName?.toString() ?: throw IOException("Expected an MTL file path")
        val uri = ObjPaths.fileUri(filename) ?: throw IOException("Cannot represent $filename as a URI")
        val context = ImportContext(DirectoryResourceResolver(path.toAbsolutePath().parent), options)
        val definitions = Files.newInputStream(path).use { MtlParser(context, uri).parse(it) }.groupBy { it.name }
        val selected = names.associateWith { name ->
            definitions[name]?.singleOrNull() ?: throw IOException("Undefined or ambiguous MTL material '$name'")
        }
        if (selected.isEmpty()) return emptyMap()
        val firstMaterial = document.materials.size
        document.copy().use { staged ->
            val buffer = staged.buffers.add()
            val payload = staged.store.write { output ->
                val binary = BinaryBuilder(staged, buffer, BinaryAppender(output))
                val builder = PbrMaterialBuilder(staged, TextureCache(staged, binary, context), context)
                selected.forEach { (name, definition) -> builder.build(name, definition) }
                binary.finish()
            }
            if (payload.size == 0) {
                val buffers = staged.json.withArray("buffers")
                buffers.remove(buffers.size() - 1)
            } else {
                staged.assignBuffer(buffer, payload)
            }
            document.appendFrom(staged, listOf("buffers", "bufferViews", "samplers", "images", "textures", "materials"))
        }
        val logger = Logger.getLogger(ObjImporter::class.java.name)
        for (warning in context.warnings) {
            val location = warning.line?.let { "${warning.source}:$it" } ?: warning.source
            logger.warning("$location [${warning.code}] ${warning.message}")
        }
        return selected.keys.withIndex().associate { (index, name) -> name to document.materials[firstMaterial + index] }
    }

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

    /**
     * Imports an OBJ using the explicit [materials] file in place of its `mtllib` directives.
     * Textures are resolved relative to [materials].
     *
     * @throws IOException if the OBJ or MTL cannot be read or the OBJ contains no geometry.
     */
    @Throws(IOException::class)
    fun readWithMaterials(path: Path, materials: Path): ObjImportResult {
        val name = path.fileName.toString()
        val base = ObjPaths.fileUri(name) ?: throw IOException("Cannot represent $name as a URI")
        val mtlName = materials.fileName.toString()
        val mtlUri = ObjPaths.fileUri(mtlName) ?: throw IOException("Cannot represent $mtlName as a URI")
        val resolver = DirectoryResourceResolver(materials.toAbsolutePath().parent)
        val library = mtlUri to Files.readAllBytes(materials)
        return Files.newInputStream(path).use { import(it, resolver, base, name, library) }
    }

    /** Parses the OBJ, loads its materials and assembles the document. */
    private fun import(
        input: InputStream,
        resolver: ResourceResolver?,
        base: URI,
        source: String,
        explicitLibrary: Pair<URI, ByteArray>? = null,
    ): ObjImportResult {
        val context = ImportContext(resolver, options)
        val model = ObjParser(context, source).parse(input)
        val libraries = if (explicitLibrary != null) sequenceOf(explicitLibrary) else model.libraries.asSequence().mapNotNull { reference ->
            context.load(ObjPaths.candidates(base, reference)).also {
                if (it == null) {
                    context.warn("missing-library", source, null, "Cannot read material library '$reference': ${context.lastError}")
                }
            }
        }
        val library = LinkedHashMap<String, MtlMaterial>()
        for ((uri, bytes) in libraries) {
            for (material in MtlParser(context, uri).parse(bytes.inputStream())) {
                if (library.putIfAbsent(material.name, material) != null) {
                    context.warn("duplicate-material", material.source, material.line, "Material '${material.name}' is already defined")
                }
            }
        }
        val handlers = session.registry.snapshot(GltfVersion.V2_0.assetVersion)
        val document = GltfAssembler(handlers, context, source, session.storage).assemble(model, library)
        return ObjImportResult(document, context.warnings.toList())
    }
}
