package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.importer.obj.BinaryBuilder
import com.aitorgf.jgltf.importer.obj.FloatArrayBuilder
import com.aitorgf.jgltf.importer.obj.ImageCodec
import com.aitorgf.jgltf.importer.obj.ImportContext
import com.aitorgf.jgltf.importer.obj.IntArrayBuilder
import com.aitorgf.jgltf.importer.obj.ObjImportOptions
import com.aitorgf.jgltf.importer.obj.ObjPaths
import com.aitorgf.jgltf.importer.obj.PolygonTriangulator
import com.aitorgf.jgltf.importer.obj.TextureCache
import com.aitorgf.jgltf.io.BinaryAppender
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.material.AlphaMode
import com.aitorgf.jgltf.model.material.Material
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import com.aitorgf.jgltf.model.texture.Texture
import java.io.IOException

/** Builds glTF primitives, preserving UV seams and assigning each group of faces its own texture. */
internal class PlyMeshBuilder(
    private val geometry: PlyGeometry,
    private val references: List<String>,
    resolver: ResourceResolver?,
    private val source: String,
) {
    private val context = ImportContext(resolver, ObjImportOptions())

    /** Triangulates the polygons and returns a glTF document with embedded geometry and textures. */
    fun assemble(session: GltfSession, name: String): PlyImportResult {
        val faces = geometry.faces.mapNotNull { face ->
            val corners = triangulate(face)
            if (corners.isEmpty()) null else face to corners
        }
        if (geometry.faces.isNotEmpty() && faces.isEmpty()) throw IOException("PLY contains no usable faces")
        val skipped = geometry.faces.size - faces.size
        if (skipped > 0) context.warn("degenerate-face", source, null, "Skipped $skipped PLY faces without usable triangles")
        val groups = faces.groupBy { (face) ->
            val hasUv = face.uv != null || geometry.uv.size > 0
            val index = if (hasUv && references.isNotEmpty()) (face.texture ?: 0L).takeUnless { it == -1L } else null
            index to hasUv
        }

        val document = session.create()
        try {
            document.json.withObjectProperty("asset").put("generator", "jgltf PLY importer")
            val buffer = document.buffers.add()
            val mesh = document.meshes.add { it.name = name }
            buffer.replaceBytes { output ->
                val binary = BinaryBuilder(document, buffer, BinaryAppender(output))
                val textures = TextureCache(document, binary, context)
                val original = mutableMapOf<Boolean, Map<String, Accessor>>()
                if (groups.isEmpty()) {
                    mesh.primitives.add {
                        it.attributes = attributes(binary, geometry)
                        it.mode = PrimitiveMode.POINTS
                        it.material = material(document, geometry, null)
                    }
                }
                for ((key, group) in groups) {
                    val textureIndex = key.first
                    val texture = textureIndex?.let { texture(textures, it) }
                    val indices = IntArrayBuilder()
                    val channels = if (group.any { (face) -> face.uv != null }) {
                        remap(group, indices, textureIndex != null)
                    } else {
                        for ((face, corners) in group) corners.forEach { indices.add(face.vertices[it]) }
                        geometry
                    }
                    val flip = textureIndex != null
                    val attributes = if (channels === geometry) original.getOrPut(flip) { attributes(binary, channels, flip) }
                        else attributes(binary, channels)
                    mesh.primitives.add {
                        it.attributes = attributes
                        it.indices = binary.indices(indices.toArray(), channels.positions.size / 3)
                        it.material = material(document, channels, texture)
                    }
                }
                binary.finish()
            }
            val node = document.nodes.add { it.name = name; it.mesh = mesh }
            document.scene = document.scenes.add { it.nodes = listOf(node) }
            return PlyImportResult(document, context.warnings.toList())
        } catch (error: Throwable) {
            try {
                document.close()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Returns indices into a face's corner arrays, preserving the polygon's winding. */
    private fun triangulate(face: PlyFace): IntArray {
        if (face.vertices.size < 3) return IntArray(0)
        return PolygonTriangulator.triangulate(DoubleArray(Math.multiplyExact(face.vertices.size, 3)) {
            geometry.positions[face.vertices[it / 3] * 3 + it % 3].toDouble()
        })
    }

    /** Resolves a face's texture and embeds supported images. Missing or invalid references are reported. */
    private fun texture(cache: TextureCache, index: Long): Texture? {
        if (index !in 0L until references.size.toLong()) {
            context.warn("invalid-texture-index", source, null, "PLY texture index out of range: $index")
            return null
        }
        val reference = references[index.toInt()]
        val candidates = ObjPaths.candidates(ObjPaths.STREAM_BASE, reference)
        return cache.texture(candidates.firstOrNull()?.toString() ?: reference, clamp = false) {
            val loaded = context.load(candidates)
            if (loaded == null) {
                context.warn("missing-texture", source, null, "Cannot read texture '$reference': ${context.lastError}")
                null
            } else {
                ImageCodec.encode(loaded.second, transcode = true).also {
                    if (it == null) context.warn("unsupported-image", source, null, "Cannot decode texture '$reference'")
                }
            }
        }
    }

    /** Creates a base-color material when a texture or translucent vertex colors require one. */
    private fun material(document: GltfDocument, channels: PlyGeometry, texture: Texture?): Material? {
        val transparent = channels.colorWidth == 4 && (3 until channels.colors.size step 4).any { channels.colors[it] < 1f }
        if (texture == null && !transparent) return null
        return document.materials.add {
            if (transparent) it.alphaMode = AlphaMode.BLEND
            if (texture != null) {
                val pbr = it.editPbrMetallicRoughness()
                pbr.metallicFactor = 0.0
                pbr.editBaseColorTexture().index = texture
            }
        }
    }

    /** Copies vertex attributes at UV seams and appends the triangle indices of the remapped vertices. */
    private fun remap(
        faces: List<Pair<PlyFace, IntArray>>,
        indices: IntArrayBuilder,
        flipVertexUv: Boolean,
    ): PlyGeometry {
        val result = PlyGeometry()
        result.colorWidth = geometry.colorWidth
        val vertices = HashMap<PlyCorner, Int>()
        for ((face, corners) in faces) {
            for (corner in corners) {
                val vertex = face.vertices[corner]
                val uv = face.uv
                val u = uv?.get(2 * corner) ?: geometry.uv[2 * vertex]
                val v = uv?.get(2 * corner + 1) ?: vertexV(vertex, flipVertexUv)
                indices.add(vertices.getOrPut(PlyCorner(vertex, u, v)) {
                    val index = result.positions.size / 3
                    copyVertex(geometry.positions, result.positions, vertex, 3)
                    copyVertex(geometry.normals, result.normals, vertex, 3)
                    copyVertex(geometry.colors, result.colors, vertex, geometry.colorWidth)
                    result.uv.add(u)
                    result.uv.add(v)
                    index
                })
            }
        }
        return result
    }

    /** Copies one vertex from a populated source channel into the remapped channel. */
    private fun copyVertex(source: FloatArrayBuilder, target: FloatArrayBuilder, index: Int, width: Int) {
        if (source.size == 0) return
        repeat(width) { target.add(source[index * width + it]) }
    }

    /** Returns a source vertex's V coordinate, optionally converting textured UVs to the glTF origin. */
    private fun vertexV(index: Int, flip: Boolean): Float {
        val v = geometry.uv[2 * index + 1]
        return if (flip) 1f - v else v
    }

    /** Writes the vertex channels as glTF accessors, including bounds for POSITION. */
    private fun attributes(
        binary: BinaryBuilder,
        channels: PlyGeometry,
        flipVertexUv: Boolean = false,
    ): Map<String, Accessor> = buildMap {
        put("POSITION", binary.floats(channels.positions.toArray(), AccessorType.VEC3, bounds = true))
        if (channels.normals.size > 0) put("NORMAL", binary.floats(channels.normals.toArray(), AccessorType.VEC3))
        if (channels.uv.size > 0) {
            val uv = channels.uv.toArray()
            if (flipVertexUv) for (component in 1 until uv.size step 2) uv[component] = vertexV(component / 2, flip = true)
            put("TEXCOORD_0", binary.floats(uv, AccessorType.VEC2))
        }
        if (channels.colorWidth > 0) {
            val type = if (channels.colorWidth == 4) AccessorType.VEC4 else AccessorType.VEC3
            put("COLOR_0", binary.floats(channels.colors.toArray(), type))
        }
    }
}
