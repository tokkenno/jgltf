package com.aitorgf.jgltf.importer.stl

import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.importer.obj.BinaryBuilder
import com.aitorgf.jgltf.importer.obj.ImportWarning
import com.aitorgf.jgltf.io.BinaryAppender
import com.aitorgf.jgltf.model.accessor.AccessorType
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/**
 * Imports ASCII and binary STL triangle meshes into glTF 2.0.
 * Preserves scale and winding, derives flat normals from the triangles and skips zero-area facets.
 * The binary header and proprietary facet attributes are ignored.
 *
 * @property options source coordinate options.
 * @property session session that supplies storage and extension handlers for the result.
 */
class StlImporter @JvmOverloads constructor(
    val options: StlImportOptions = StlImportOptions(),
    val session: GltfSession = GltfSession(),
) {
    /**
     * Imports [path], closing the file stream. The caller owns the returned document.
     *
     * @throws IOException if the file cannot be read, is malformed or has no usable facets.
     */
    @Throws(IOException::class)
    fun read(path: Path): StlImportResult = Files.newInputStream(path).use {
        val filename = path.fileName.toString()
        read(it, filename, filename.substringBeforeLast('.'), Files.size(path))
    }

    /**
     * Imports an STL from [input] without closing it. The caller owns the returned document.
     *
     * @throws IOException if the input cannot be read, is malformed or has no usable facets.
     */
    @Throws(IOException::class)
    fun read(input: InputStream): StlImportResult = read(input, "input", "STL", null)

    /** Detects the encoding, reads the mesh and assembles the glTF document. */
    private fun read(input: InputStream, source: String, name: String, size: Long?): StlImportResult {
        val mesh = StlMesh(options.upAxis)
        val stream = BufferedInputStream(input)
        stream.mark(PREFIX_SIZE)
        val prefix = stream.readNBytes(PREFIX_SIZE)
        stream.reset()
        try {
            if (isAscii(prefix, size)) AsciiStlReader(stream).read(mesh)
            else readBinary(stream, mesh)
        } catch (error: EOFException) {
            throw IOException("Truncated binary STL: $source", error)
        }
        if (mesh.indices.size == 0) throw IOException("STL contains no usable facets: $source")
        val warnings = if (mesh.skipped == 0) emptyList() else listOf(
            ImportWarning("degenerate-face", source, null, "Skipped ${mesh.skipped} STL facets without area"),
        )
        val document = session.create()
        try {
            document.json.withObjectProperty("asset").put("generator", "jgltf STL importer")
            val buffer = document.buffers.add()
            val primitiveMesh = document.meshes.add { it.name = name }
            val primitive = primitiveMesh.primitives.add()
            buffer.replaceBytes { output ->
                val binary = BinaryBuilder(document, buffer, BinaryAppender(output))
                primitive.attributes = mapOf(
                    "POSITION" to binary.floats(mesh.positions.toArray(), AccessorType.VEC3, bounds = true),
                    "NORMAL" to binary.floats(mesh.normals.toArray(), AccessorType.VEC3),
                )
                primitive.indices = binary.indices(mesh.indices.toArray(), mesh.positions.size / 3)
                binary.finish()
            }
            val node = document.nodes.add { it.name = name; it.mesh = primitiveMesh }
            document.scene = document.scenes.add { it.nodes = listOf(node) }
            return StlImportResult(document, warnings)
        } catch (error: Throwable) {
            try {
                document.close()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    /** Recognizes the ASCII signature while accounting for binary headers that also start with solid. */
    private fun isAscii(prefix: ByteArray, size: Long?): Boolean {
        if (size != null && prefix.size == PREFIX_SIZE) {
            val count = Integer.toUnsignedLong(ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).getInt(HEADER_SIZE))
            if (size == PREFIX_SIZE + FACET_SIZE * count) return false
        }
        if (prefix.any { val byte = it.toInt(); byte in 0..31 && byte !in 9..13 }) return false
        val text = prefix.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        return text.takeWhile { !it.isWhitespace() }.equals("solid", ignoreCase = true)
    }

    /** Reads the binary facet records, disregarding the stored attribute word and declared normal. */
    private fun readBinary(input: InputStream, mesh: StlMesh) {
        val stream = DataInputStream(input)
        stream.skipNBytes(HEADER_SIZE.toLong())
        val count = Integer.toUnsignedLong(Integer.reverseBytes(stream.readInt()))
        if (count > Int.MAX_VALUE / 36) throw IOException("STL facet count exceeds supported glTF buffer sizes: $count")
        val record = ByteArray(FACET_SIZE)
        val values = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
        repeat(count.toInt()) {
            stream.readFully(record)
            values.position(12)
            val a = stlPosition(values.float, values.float, values.float)
            val b = stlPosition(values.float, values.float, values.float)
            val c = stlPosition(values.float, values.float, values.float)
            mesh.face(a, b, c)
        }
        if (stream.read() != -1) throw IOException("Unexpected bytes after the declared STL facets")
    }
}

/** Constructs a glTF position or rejects a component outside the finite float range. */
internal fun stlPosition(x: Float, y: Float, z: Float): StlVector {
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) throw IOException("STL vertex has a non-finite position")
    return StlVector(x, y, z)
}

private const val HEADER_SIZE = 80
private const val PREFIX_SIZE = HEADER_SIZE + Int.SIZE_BYTES
private const val FACET_SIZE = 50
