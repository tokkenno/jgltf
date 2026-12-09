package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.io.BinaryAppender
import com.aitorgf.jgltf.io.BinaryStore
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.material.Material
import com.aitorgf.jgltf.model.mesh.Mesh
import com.aitorgf.jgltf.model.scene.Node
import com.fasterxml.jackson.databind.node.JsonNodeFactory

/**
 * Builds a glTF 2.0 document from parsed OBJ geometry and MTL materials with the typed model.
 *
 * Each object becomes a root node. An object with several groups becomes a node with one child node per
 * group. Materials are created when a primitive first uses them. Geometry and images share one buffer,
 * which the document holds as the binary chunk of a GLB.
 *
 * @param handlers extension handlers of the session that the document will use.
 * @param context options and warnings of the import.
 * @param source name of the OBJ resource, used in messages.
 */
internal class GltfAssembler(
    private val handlers: Map<String, ExtensionHandler>,
    private val context: ImportContext,
    private val source: String,
    private val storage: GltfStorage,
) {
    /**
     * Returns a document with a default scene containing every object of [model]. A primitive without
     * `usemtl` uses the first library material when the OBJ never selects one, the unnamed library
     * material if there is one, or a default material. A `usemtl` name missing from [library] is reported
     * and replaced by a default material with that name.
     */
    fun assemble(model: ObjModel, library: Map<String, MtlMaterial>): GltfDocument {
        val root = JsonNodeFactory.instance.objectNode()
        root.putObject("asset").put("version", "2.0").put("generator", "jgltf OBJ importer")
        val store = BinaryStore(storage)
        try {
            val document = GltfDocument(root, store, null, handlers)
            val buffer = document.buffers.add()
            val payload = store.write { output ->
                val binary = BinaryBuilder(document, buffer, BinaryAppender(output))
                buildScene(document, binary, model, library)
                binary.finish()
            }
            return GltfDocument(root, store, payload, handlers)
        } catch (error: Throwable) {
            try {
                store.close()
            } catch (cleanup: java.io.IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Builds scene objects and appends their geometry and images to [binary]. */
    private fun buildScene(document: GltfDocument, binary: BinaryBuilder, model: ObjModel, library: Map<String, MtlMaterial>) {
        val materials = PbrMaterialBuilder(document, TextureCache(document, binary, context), context)
        val created = HashMap<String?, Material>()

        /** Returns the glTF material for a `usemtl` name, creating it on first use. */
        fun material(name: String?): Material {
            val selected = name ?: when {
                !model.usesMaterials && library.isNotEmpty() -> library.keys.first()
                "" in library -> ""
                else -> null
            }
            return created.getOrPut(selected) {
                val definition = selected?.let(library::get)
                if (selected != null && definition == null) {
                    context.warn("missing-material", source, null, "Material '$selected' is not defined; using defaults")
                }
                materials.build(selected?.ifEmpty { null } ?: "default", definition)
            }
        }

        /** Adds a mesh with one glTF primitive per OBJ primitive. */
        fun mesh(objMesh: ObjMesh): Mesh = document.meshes.add { mesh ->
            mesh.name = objMesh.name
            for (objPrimitive in objMesh.primitives) {
                val attributes = linkedMapOf<String, Accessor>()
                attributes["POSITION"] = binary.floats(objPrimitive.positions.toArray(), AccessorType.VEC3, bounds = true)
                if (objPrimitive.hasNormal) attributes["NORMAL"] = binary.floats(objPrimitive.normals.toArray(), AccessorType.VEC3)
                if (objPrimitive.hasUv) attributes["TEXCOORD_0"] = binary.floats(objPrimitive.uvs.toArray(), AccessorType.VEC2)
                if (objPrimitive.hasColor) attributes["COLOR_0"] = binary.floats(objPrimitive.colors.toArray(), AccessorType.VEC3)
                val indices = binary.indices(objPrimitive.indices.toArray(), objPrimitive.vertexCount)
                val material = material(objPrimitive.material)
                mesh.primitives.add {
                    it.attributes = attributes
                    it.indices = indices
                    it.material = material
                    it.mode = objPrimitive.mode
                }
            }
        }

        val roots = model.nodes.map { objNode ->
            if (objNode.meshes.size == 1) {
                val mesh = mesh(objNode.meshes[0])
                document.nodes.add { it.name = objNode.name; it.mesh = mesh }
            } else {
                val children = objNode.meshes.map { objMesh ->
                    val mesh = mesh(objMesh)
                    document.nodes.add { it.name = objMesh.name; it.mesh = mesh }
                }
                document.nodes.add { it.name = objNode.name; it.children = children }
            }
        }
        document.scene = document.scenes.add { it.nodes = roots }
    }
}
