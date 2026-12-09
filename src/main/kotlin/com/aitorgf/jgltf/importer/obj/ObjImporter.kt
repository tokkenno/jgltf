package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.api.DirectoryResourceResolver
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.io.GltfIo
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.model.material.Material
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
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
        val staged = document.copy()
        val buffer = staged.buffers.add()
        val binary = BinaryBuilder(staged, buffer)
        val builder = PbrMaterialBuilder(staged, TextureCache(staged, binary, context), context)
        selected.forEach { (name, definition) -> builder.build(name, definition) }
        val bytes = binary.finish()
        if (bytes.isEmpty()) {
            val buffers = staged.json.withArray("buffers")
            buffers.remove(buffers.size() - 1)
        } else {
            buffer.uri = GltfIo.dataUri("application/octet-stream", bytes)
        }
        val firstMaterial = document.materials.size
        for (key in listOf("buffers", "bufferViews", "samplers", "images", "textures", "materials")) {
            val from = staged.json.get(key) as? ArrayNode ?: continue
            val start = document.json.path(key).size()
            if (start < from.size()) {
                val to = document.json.withArray(key)
                for (index in start until from.size()) to.add(from[index])
            }
        }
        staged.json.get("extensionsUsed")?.let { document.json.set<JsonNode>("extensionsUsed", it) }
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
