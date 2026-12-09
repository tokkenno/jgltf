package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.importer.obj.ObjImporter
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.BufferView
import com.aitorgf.jgltf.model.mesh.Mesh
import com.aitorgf.jgltf.model.mesh.Primitive
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import com.fasterxml.jackson.databind.node.ArrayNode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Implements Draco transforms and mesh import using the bundled native codec. */
object Draco {
    private val codec = NativeDracoCodec()
    private val name = DracoExtension.NAME

    /**
     * Returns an independent copy of [document] with Draco geometry materialized as standard
     * glTF accessors. Removes the Draco payloads and declarations from the copy and preserves
     * attributes stored outside Draco and references used by other consumers.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0.
     * @throws IOException if a compressed primitive cannot be decoded or materialized.
     */
    @Throws(IOException::class)
    @JvmStatic
    fun decompress(document: GltfDocument): GltfDocument {
        checkVersion(document)
        return transform(document) { copy ->
            val replaced = mutableListOf<Accessor>()
            val compressedViews = mutableListOf<BufferView>()
            for (mesh in copy.meshes) {
                for (primitive in mesh.primitives) {
                    val payload = primitive.extensions?.get(name) ?: continue
                    val descriptor = DracoPrimitive.parse(copy, primitive.json, payload)
                    val decoded = codec.decode(descriptor.readBytes(), descriptor.ids)
                    compressedViews += descriptor.view
                    val attributes = primitive.attributes.orEmpty().toMutableMap()
                    for ((semantic, data) in decoded.attributes) {
                        val source = attributes.getValue(semantic)
                        if (source.count != data.values.size / data.width || source.type?.componentCount != data.width ||
                            source.componentType != data.componentType
                        ) throw IOException("Decoded Draco attribute $semantic does not match its accessor")
                        replaced += source
                        attributes[semantic] = DracoStorage.attribute(copy, semantic,
                            data.copy(normalized = source.normalized == true), source, true)
                    }
                    val sourceIndices = primitive.indices
                    if (primitive.mode != PrimitiveMode.TRIANGLE_STRIP && sourceIndices != null &&
                        decoded.indices.size != sourceIndices.count
                    ) throw IOException("Decoded Draco indices do not match their accessor")
                    sourceIndices?.let(replaced::add)
                    primitive.attributes = attributes
                    primitive.indices = DracoStorage.indices(copy, decoded.indices, sourceIndices, true)
                    if (primitive.mode == PrimitiveMode.TRIANGLE_STRIP) primitive.mode = PrimitiveMode.TRIANGLES
                    primitive.extensions?.remove(name)
                    if (primitive.extensions?.isEmpty == true) primitive.json.remove("extensions")
                }
            }
            for (declaration in listOf("extensionsUsed", "extensionsRequired")) {
                val names = copy.json.get(declaration) as? ArrayNode ?: continue
                for (index in names.size() - 1 downTo 0) if (names[index].textValue() == name) names.remove(index)
                if (names.isEmpty) copy.json.remove(declaration)
            }
            DracoCompaction.discardReplacedStorage(copy, replaced, compressedViews)
        }
    }

    /** Compresses eligible primitives without applying quantization. */
    @Throws(IOException::class)
    @JvmStatic
    @JvmOverloads
    fun compress(document: GltfDocument, keepFallback: Boolean = true): GltfDocument =
        compress(document, DracoQuantization(), keepFallback)

    /**
     * Returns an independent copy of [document] with eligible mesh primitives encoded as Draco.
     * Leaves other primitives intact and preserves the vertex correspondence of any data stored
     * outside Draco. Retains standard geometry for encoded primitives when [keepFallback] is
     * true. Otherwise, declares Draco required when compression is applied. [quantization] controls
     * the precision of the floating-point attributes. Fallback data matches the decoded geometry.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0 or already uses Draco.
     * @throws IOException if an eligible primitive cannot be encoded or serialized.
     */
    @Throws(IOException::class)
    @JvmStatic
    @JvmOverloads
    fun compress(
        document: GltfDocument,
        quantization: DracoQuantization,
        keepFallback: Boolean = true,
    ): GltfDocument {
        checkVersion(document)
        require(!declares(document, "extensionsUsed") && !declares(document, "extensionsRequired") &&
            document.meshes.none { mesh -> mesh.primitives.any { it.extensions?.has(name) == true } }
        ) { "Document already uses Draco" }
        return transform(document) { copy ->
            val replaced = mutableListOf<Accessor>()
            for (mesh in copy.meshes) {
                for (primitive in mesh.primitives) {
                    val attributes = primitive.attributes.orEmpty()
                    if (!eligible(primitive, attributes)) continue
                    val sourceIndices = primitive.indices
                    val source = sourceGeometry(primitive, attributes)
                    val encoded = codec.encode(source, quantization)
                    val decoded = codec.decode(encoded.bytes, encoded.ids)
                    populate(primitive, decoded, encoded, keepFallback, attributes, sourceIndices)
                    replaced.addAll(attributes.values)
                    sourceIndices?.let(replaced::add)
                }
            }
            DracoCompaction.discardReplacedStorage(copy, replaced)
        }
    }

    /**
     * Appends a mesh with one triangle primitive to [document] and returns it for attachment to a
     * node. Embeds the standalone Draco bitstream [bytes] as supplied and builds the primitive's
     * attribute and index accessors from the decoded mesh. [attributeIds] maps glTF semantics,
     * including `POSITION`, to the corresponding unique attribute IDs in the bitstream.
     *
     * Declares Draco in `extensionsUsed` and includes standard fallback geometry when the document
     * does not already require Draco. Leaves [document] unchanged if the import fails.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0 or [attributeIds] is invalid.
     * @throws IOException if [bytes] cannot be decoded as a Draco triangle mesh or represented in glTF.
     */
    @Throws(IOException::class)
    @JvmStatic
    fun importMesh(document: GltfDocument, bytes: ByteArray, attributeIds: Map<String, Int>): Mesh {
        checkImport(document, attributeIds)
        val data = codec.decode(bytes, attributeIds)
        checkGeometry(data)
        return appendMesh(document) { mesh ->
            populate(mesh.primitives.add(), data, DracoEncodedMesh(bytes, attributeIds),
                !declares(document, "extensionsRequired"))
        }
    }

    /**
     * Imports the triangle mesh at [dracoPath] with the Wavefront material library at [mtlPath].
     * Returns the mesh appended to [document]. As in the byte-array overload, [attributeIds] maps
     * glTF vertex semantics, including `POSITION`, to unique Draco attribute IDs.
     *
     * Reads each triangle's material ID from Draco's material attribute and resolves it to a
     * `newmtl` name using the attribute metadata. Creates one primitive per used material and
     * assigns the corresponding glTF material. Resolves relative texture paths against the supplied
     * MTL file's directory. The explicit [mtlPath] selects the library even if the embedded filename
     * differs. Missing textures are logged as warnings and skipped.
     *
     * Encodes each material group separately when splitting the input mesh and includes standard
     * fallback geometry when the document does not already require Draco. Leaves [document]
     * unchanged if the import fails.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0 or [attributeIds] is invalid.
     * @throws IOException if the Draco or MTL file cannot be read, the mesh cannot be imported, or a triangle's
     * material assignment cannot be resolved through the Draco metadata and the MTL library.
     */
    @Throws(IOException::class)
    @JvmStatic
    fun importMesh(
        document: GltfDocument,
        dracoPath: Path,
        mtlPath: Path,
        attributeIds: Map<String, Int>,
    ): Mesh {
        checkImport(document, attributeIds)
        val data = codec.decode(Files.readAllBytes(dracoPath), attributeIds, materials = true)
        checkGeometry(data)
        val groups = data.materials.indices.groupBy { data.materials[it] }
        val encodedGroups = groups.mapValues { (_, faces) ->
            val geometry = flipWavefrontUvs(data.selectFaces(faces))
            val encoded = codec.encode(geometry)
            codec.decode(encoded.bytes, encoded.ids) to encoded
        }
        return appendMesh(document) { mesh ->
            mesh.name = dracoPath.fileName?.toString()?.substringBeforeLast('.')
            val materials = ObjImporter().readMaterials(mesh.document, mtlPath, groups.keys)
            for ((material, group) in encodedGroups) {
                val primitive = mesh.primitives.add()
                populate(primitive, group.first, group.second, !declares(document, "extensionsRequired"))
                primitive.material = materials.getValue(material)
            }
        }
    }

    /** Returns an independently owned transformed copy, cleaning up if the transformation fails. */
    private fun transform(document: GltfDocument, action: (GltfDocument) -> Unit): GltfDocument {
        val copy = document.copy()
        try {
            action(copy)
            return copy
        } catch (error: Throwable) {
            try {
                copy.close()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Stages new resources on a copy and appends them only after a successful import. */
    private fun appendMesh(document: GltfDocument, configure: (Mesh) -> Unit): Mesh {
        document.copy().use { staged ->
            configure(staged.meshes.add())
            document.appendFrom(staged, listOf("buffers", "bufferViews", "accessors", "samplers",
                "images", "textures", "materials", "meshes"))
        }
        return document.meshes[document.meshes.size - 1]
    }

    /** Writes Draco payload and accessor metadata using the geometry that a decoder will see. */
    private fun populate(
        primitive: Primitive,
        data: DracoMeshData,
        encoded: DracoEncodedMesh,
        fallback: Boolean,
        attributes: Map<String, Accessor> = emptyMap(),
        indices: Accessor? = null,
    ) {
        val document = primitive.document
        primitive.mode = PrimitiveMode.TRIANGLES
        primitive.attributes = data.attributes.mapValues { (semantic, value) ->
            DracoStorage.attribute(document, semantic, value, attributes[semantic], fallback)
        }
        primitive.indices = DracoStorage.indices(document, data.indices, indices, fallback)
        DracoStorage.view(document, encoded.bytes)
        val payload = primitive.editExtension(name, required = !fallback)
        payload.put("bufferView", document.bufferViews.size - 1)
        val ids = payload.putObject("attributes")
        encoded.ids.forEach { (semantic, id) -> ids.put(semantic, id) }
    }

    /** Returns whether the primitive can be encoded without remapping morph targets or extension data. */
    private fun eligible(primitive: Primitive, attributes: Map<String, Accessor>): Boolean =
        (!primitive.json.has("mode") || primitive.mode in setOf(PrimitiveMode.TRIANGLES, PrimitiveMode.TRIANGLE_STRIP)) &&
            !primitive.json.has("targets") && primitive.extensions?.isEmpty != false &&
            attributes["POSITION"]?.type == AccessorType.VEC3 &&
            attributes.values.all { (it.type?.columns == 1) && it.extensions?.isEmpty != false } &&
            primitive.indices?.extensions?.isEmpty != false

    /** Reads source geometry and converts a triangle strip to a triangle list with consistent winding. */
    private fun sourceGeometry(primitive: Primitive, attributes: Map<String, Accessor>): DracoMeshData {
        val data = attributes.mapValues { (_, accessor) -> DracoStorage.read(accessor) }
        val points = data.getValue("POSITION").values.size / 3
        val source = primitive.indices?.let { accessor ->
            if (accessor.type != AccessorType.SCALAR || accessor.normalized == true ||
                accessor.componentType !in setOf(ComponentType.UNSIGNED_BYTE, ComponentType.UNSIGNED_SHORT, ComponentType.UNSIGNED_INT)
            ) throw IOException("Expected an unsigned scalar index accessor")
            val values = accessor.readRawComponents()
            IntArray(values.size) { index ->
                val value = values[index]
                if (value != value.toInt().toDouble() || value !in 0.0..<points.toDouble()) {
                    throw IOException("Primitive index is out of range")
                }
                value.toInt()
            }
        } ?: IntArray(points) { it }
        val indices = if (primitive.mode == PrimitiveMode.TRIANGLE_STRIP) {
            if (source.size < 3) throw IOException("Triangle strip has fewer than three indices")
            IntArray(Math.multiplyExact(source.size - 2, 3)) { index ->
                val face = index / 3
                val corner = index % 3
                source[face + if (face % 2 == 1 && corner < 2) 1 - corner else corner]
            }
        } else source
        return DracoMeshData(data, indices).also(::checkGeometry)
    }

    /** Checks that the requested semantics produce a representable glTF triangle mesh. */
    private fun checkGeometry(data: DracoMeshData) {
        if (data.attributes["POSITION"]?.width != 3 || data.pointCount == 0 ||
            data.indices.isEmpty() || data.indices.size % 3 != 0 ||
            data.indices.any { it !in 0 until data.pointCount } ||
            data.attributes.values.any { it.values.size / it.width != data.pointCount }
        ) throw IOException("Invalid Draco triangle geometry")
    }

    /** Converts Wavefront texture coordinates to glTF's top-left texture convention. */
    private fun flipWavefrontUvs(data: DracoMeshData): DracoMeshData = data.copy(
        attributes = data.attributes.mapValues { (semantic, attribute) ->
            if (!semantic.startsWith("TEXCOORD_")) attribute else {
                if (attribute.width != 2 || attribute.componentType != ComponentType.FLOAT) {
                    throw IOException("Expected floating-point Wavefront texture coordinates")
                }
                attribute.copy(values = DoubleArray(attribute.values.size) { index ->
                    if (index % 2 == 0) attribute.values[index] else (1.0 - attribute.values[index]).toFloat().toDouble()
                })
            }
        },
    )

    /** Validates the input document and declared unique attribute IDs. */
    private fun checkImport(document: GltfDocument, ids: Map<String, Int>) {
        checkVersion(document)
        require("POSITION" in ids && ids.keys.none(String::isBlank) && ids.values.all { it >= 0 } &&
            ids.values.toSet().size == ids.size) { "Expected distinct Draco IDs including POSITION" }
    }

    /** Checks the asset version shared by all Draco operations. */
    private fun checkVersion(document: GltfDocument) {
        require(document.version == GltfVersion.V2_0) { "Draco requires glTF 2.0" }
    }

    /** Tests whether Draco is present in the named root extension declaration. */
    private fun declares(document: GltfDocument, key: String): Boolean =
        document.json.path(key).any { it.textValue() == name }
}
