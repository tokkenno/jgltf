package com.aitorgf.jgltf.importer.ply

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.importer.obj.UpAxis
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Checks PLY decoding, geometry attributes and glTF output through the public importer. */
class PlyImporterTest {
    /** Triangulates a concave face and supports reordered properties, alpha, normals and UVs. */
    @Test
    fun importsAsciiMesh() {
        val ply = """
            ply
            format ascii 1.0
            comment A face declared before its vertices
            element face 2
            property list uchar int vertex_index
            element vertex 5
            property float z
            property float x
            property float y
            property float nx
            property float ny
            property float nz
            property uchar red
            property uchar green
            property uchar blue
            property uchar alpha
            property float u
            property float v
            element ignored 1
            property list ushort double unused
            end_header
            5 0 1 2 3 4
            3 0 0 1
            0 0 0 0 0 2 255 0 0 255 0 0
            0 2 0 0 0 2 0 255 0 255 1 0
            0 2 2 0 0 2 0 0 255 255 1 1
            0 1 1 0 0 2 255 0 0 128 0.5 0.5
            0 0 2 0 0 2 255 0 0 255 0 1
            2 100 200
        """.trimIndent()
        val result = PlyImporter().read(ply.byteInputStream())
        result.document.use { document ->
            assertEquals(listOf("degenerate-face"), result.warnings.map { it.code })
            assertEquals(emptyList(), document.validate())
            val primitive = document.scene!!.nodes!!.single().mesh!!.primitives[0]
            assertEquals(9, primitive.indices!!.count)
            val attributes = primitive.attributes!!
            assertContentEquals(doubleArrayOf(0.0, 0.0, 1.0), attributes.getValue("NORMAL").readComponents().take(3).toDoubleArray())
            assertContentEquals(doubleArrayOf(1.0, 0.0, 0.0, 1.0), attributes.getValue("COLOR_0").readComponents().take(4).toDoubleArray())
            assertEquals(0.5, attributes.getValue("TEXCOORD_0").readComponents()[6])
            assertEquals(listOf(2.0, 2.0, 0.0), attributes.getValue("POSITION").max)
        }
    }

    /** Reads both binary byte orders and round-trips the imported document in GLB. */
    @Test
    fun importsBinaryMesh() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val encoding = if (order == ByteOrder.LITTLE_ENDIAN) "binary_little_endian" else "binary_big_endian"
            val header = """
                ply
                format $encoding 1.0
                element vertex 3
                property float32 x
                property float64 y
                property int16 z
                element face 1
                property list uint8 uint32 vertex_indices
                end_header
            """.trimIndent().replace("\n", "\r\n") + "\r\n"
            val body = ByteBuffer.allocate(3 * (4 + 8 + 2) + 1 + 3 * 4).order(order)
            body.putFloat(0f).putDouble(0.0).putShort(0)
            body.putFloat(2.5f).putDouble(0.0).putShort(0)
            body.putFloat(0f).putDouble(3.0).putShort(0)
            body.put(3).putInt(0).putInt(1).putInt(2)
            val importer = PlyImporter(session = GltfSession(storage = GltfStorage.FILESYSTEM))
            importer.read((header.toByteArray() + body.array()).inputStream()).document.use { document ->
                val output = ByteArrayOutputStream()
                Gltf.write(document, output, GltfFormat.GLB)
                Gltf.read(output.toByteArray().inputStream()).use { reopened ->
                    assertEquals(emptyList(), reopened.validate())
                    val primitive = reopened.meshes[0].primitives[0]
                    assertContentEquals(doubleArrayOf(0.0, 1.0, 2.0), primitive.indices!!.readComponents())
                    assertEquals(listOf(2.5, 3.0, 0.0), primitive.attributes!!.getValue("POSITION").max)
                }
            }
        }
    }

    /** Uses POINTS when there are no faces and rotates the source up axis to Y. */
    @Test
    fun importsPointCloud() {
        val input = """
            ply
            format ascii 1.0
            element vertex 1
            property float x
            property float y
            property float z
            element face 0
            property list uchar int vertex_indices
            end_header
            1 2 3
        """.trimIndent()
        PlyImporter(PlyImportOptions(UpAxis.Z)).read(input.byteInputStream()).document.use {
            val primitive = it.meshes[0].primitives[0]
            assertEquals(PrimitiveMode.POINTS, primitive.mode)
            assertEquals(null, primitive.indices)
            assertContentEquals(doubleArrayOf(1.0, 3.0, -2.0), primitive.attributes!!.getValue("POSITION").readComponents())
            assertEquals(emptyList(), it.validate())
        }
    }

    /** Rejects invalid indices and short or malformed vertex records. */
    @Test
    fun rejectsMalformedGeometry() {
        val header = """
            ply
            format ascii 1.0
            element vertex 3
            property float x
            property float y
            property float z
            element face 1
            property list uchar int vertex_indices
            end_header
        """.trimIndent() + "\n"
        val vertices = "0 0 0\n1 0 0\n0 1 0\n"
        for (body in listOf(vertices + "3 0 1 3", vertices + "3 0 1", "nan 0 0")) {
            assertFailsWith<IOException> { PlyImporter().read((header + body).byteInputStream()) }
        }
    }
}
