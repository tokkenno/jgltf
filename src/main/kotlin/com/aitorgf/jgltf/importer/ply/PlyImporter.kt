package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.api.DirectoryResourceResolver
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.ResourceResolver
import com.aitorgf.jgltf.importer.obj.FloatArrayBuilder
import com.aitorgf.jgltf.importer.obj.IntArrayBuilder
import com.aitorgf.jgltf.importer.obj.UpAxis
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.hypot

/**
 * Imports ASCII or binary PLY 1.0 vertices and polygon faces as glTF 2.0.
 * A file with no faces becomes a point cloud. Optional per-vertex normals, RGB(A) and UVs are preserved.
 * Face `texcoord` lists override vertex UVs. `TextureFile` comments supply base color images, selected
 * by the optional face `texnumber` property. Other elements and properties, including edges, are ignored.
 *
 * @property options source coordinate options.
 * @property session session that supplies storage and extension handlers for the resulting document.
 */
class PlyImporter @JvmOverloads constructor(
    val options: PlyImportOptions = PlyImportOptions(),
    val session: GltfSession = GltfSession(),
) {
    /**
     * Imports [path], closing the file stream. Unless a [resolver] is supplied, texture paths are
     * resolved relative to the PLY file. The caller owns the returned document.
     *
     * @throws IOException if the file cannot be read, is malformed or has no usable geometry.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(path: Path, resolver: ResourceResolver? = null): PlyImportResult = Files.newInputStream(path).use {
        val filename = path.fileName.toString()
        read(it, filename, filename.substringBeforeLast('.'),
            resolver ?: DirectoryResourceResolver(path.toAbsolutePath().parent))
    }

    /**
     * Imports one model from [input] without closing the stream. Relative textures are opened with
     * [resolver]. Without one, missing textures are reported and geometry is still imported.
     * The caller owns the returned document.
     *
     * @throws IOException if the stream cannot be read, is malformed or has no usable geometry.
     */
    @JvmOverloads
    @Throws(IOException::class)
    fun read(input: InputStream, resolver: ResourceResolver? = null): PlyImportResult =
        read(input, "input", "PLY", resolver)

    /** Reads the declared elements and assembles the model after positions and faces are available. */
    private fun read(input: InputStream, source: String, name: String, resolver: ResourceResolver?): PlyImportResult {
        val reader = PlyReader(input)
        val geometry = PlyGeometry()
        val header = try {
            val header = reader.header()
            val vertexCount = header.elements.firstOrNull { it.name == "vertex" }?.count ?: 0
            if (vertexCount == 0) throw IOException("PLY contains no vertices")
            for (element in header.elements) {
                when (element.name) {
                    "vertex" -> readVertices(reader, element, geometry)
                    "face" -> readFaces(reader, element, vertexCount, geometry)
                    else -> if (element.properties.isNotEmpty()) {
                        repeat(element.count) { element.properties.forEach { skip(reader, it) } }
                    }
                }
            }
            header
        } catch (error: EOFException) {
            throw IOException("Truncated PLY: $source", error)
        }
        return PlyMeshBuilder(geometry, header.textures, resolver, source).assemble(session, name)
    }

    /** Reads the supported per-vertex channels in any declared property order. */
    private fun readVertices(reader: PlyReader, element: PlyElement, geometry: PlyGeometry) {
        val properties = element.properties
        val position = slots(properties, "x", "y", "z") ?: throw IOException("PLY vertices require scalar x, y and z")
        val normal = slots(properties, "nx", "ny", "nz")
        val uv = slots(properties, "u", "v") ?: slots(properties, "s", "t")
            ?: slots(properties, "texture_u", "texture_v")
        val rgb = slots(properties, "red", "green", "blue") ?: slots(properties, "diffuse_red", "diffuse_green", "diffuse_blue")
        val color = rgb?.let { it + (slots(properties, "alpha") ?: slots(properties, "diffuse_alpha") ?: intArrayOf()) }
        geometry.colorWidth = color?.size ?: 0
        val row = DoubleArray(properties.size)
        repeat(element.count) {
            for ((index, property) in properties.withIndex()) {
                if (property.countType == null) row[index] = reader.number(property.type)
                else skip(reader, property)
            }
            vector(geometry.positions, row[position[0]], row[position[1]], row[position[2]])
            normal?.let { (a, b, c) ->
                val x = row[a]
                val y = row[b]
                val z = row[c]
                val max = maxOf(kotlin.math.abs(x), kotlin.math.abs(y), kotlin.math.abs(z))
                if (max == 0.0 || !max.isFinite()) throw IOException("Invalid PLY vertex normal")
                val length = hypot(hypot(x / max, y / max), z / max)
                vector(geometry.normals, x / max / length, y / max / length, z / max / length)
            }
            uv?.forEach { geometry.uv.add(finiteFloat(row[it])) }
            color?.forEach {
                val max = properties[it].type.range?.last?.toDouble() ?: 1.0
                val component = row[it] / max
                if (component !in 0.0..1.0) throw IOException("PLY vertex color out of range")
                geometry.colors.add(component.toFloat())
            }
        }
    }

    /** Returns the declared positions of a complete scalar attribute, or null if it is absent. */
    private fun slots(properties: List<PlyProperty>, vararg names: String): IntArray? =
        names.map { name -> properties.indexOfFirst { it.name == name && it.countType == null } }
            .takeIf { indices -> indices.all { it >= 0 } }?.toIntArray()

    /** Reads each polygon and rejects vertex indices outside the declared vertex element. */
    private fun readFaces(reader: PlyReader, element: PlyElement, vertexCount: Int, geometry: PlyGeometry) {
        if (element.count == 0) return
        val indices = element.properties.firstOrNull { it.name == "vertex_indices" }
            ?: element.properties.firstOrNull { it.name == "vertex_index" }
        val countType = indices?.countType
        if (indices == null || countType == null || indices.type.range == null) {
            throw IOException("PLY faces require an integer vertex_indices list")
        }
        val uv = element.properties.firstOrNull { it.name == "texcoord" }
        val texture = element.properties.firstOrNull { it.name == "texnumber" }
        if (uv != null && uv.countType == null) throw IOException("PLY face texcoord must be a list")
        if (texture != null && (texture.countType != null || texture.type.range == null)) {
            throw IOException("PLY face texnumber must be an integer")
        }
        repeat(element.count) {
            val vertices = IntArrayBuilder()
            var coordinates: FloatArray? = null
            var textureIndex: Long? = null
            for (property in element.properties) {
                when (property) {
                    indices -> repeat(reader.count(countType)) {
                        val index = reader.number(property.type)
                        if (index < 0 || index >= vertexCount) throw IOException("PLY face index out of range: $index")
                        vertices.add(index.toInt())
                    }
                    uv -> coordinates = readCornerUv(reader, property)
                    texture -> textureIndex = reader.number(property.type).toLong()
                    else -> skip(reader, property)
                }
            }
            if (coordinates != null && coordinates.size.toLong() != 2L * vertices.size) {
                throw IOException("PLY face texcoord must contain one UV pair per vertex")
            }
            geometry.faces.add(PlyFace(vertices.toArray(), coordinates, textureIndex))
        }
    }

    /** Reads face UV pairs and converts the bottom-origin V coordinate to the glTF convention. */
    private fun readCornerUv(reader: PlyReader, property: PlyProperty): FloatArray? {
        val size = reader.count(checkNotNull(property.countType))
        if (size == 0) return null
        val coordinates = FloatArrayBuilder()
        repeat(size) { component ->
            val value = reader.number(property.type)
            coordinates.add(finiteFloat(if (component % 2 == 0) value else 1.0 - value))
        }
        return coordinates.toArray()
    }

    /** Consumes an unused property to maintain alignment with subsequent values. */
    private fun skip(reader: PlyReader, property: PlyProperty) {
        val count = property.countType?.let(reader::count) ?: 1
        repeat(count) { reader.number(property.type) }
    }

    /** Rotates a vector to +Y up and appends its components as finite floats. */
    private fun vector(target: FloatArrayBuilder, x: Double, y: Double, z: Double) {
        when (options.upAxis) {
            UpAxis.X -> { target.add(finiteFloat(-y)); target.add(finiteFloat(x)); target.add(finiteFloat(z)) }
            UpAxis.Y -> { target.add(finiteFloat(x)); target.add(finiteFloat(y)); target.add(finiteFloat(z)) }
            UpAxis.Z -> { target.add(finiteFloat(x)); target.add(finiteFloat(z)); target.add(finiteFloat(-y)) }
        }
    }

    /** Converts a value to the glTF FLOAT type or rejects an unrepresentable result. */
    private fun finiteFloat(value: Double): Float =
        value.toFloat().takeIf(Float::isFinite) ?: throw IOException("PLY vertex value is not a finite glTF float: $value")
}
