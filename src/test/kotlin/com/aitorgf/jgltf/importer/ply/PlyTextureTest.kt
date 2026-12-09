package com.aitorgf.jgltf.importer.ply

import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Verifies texture resolution, corner UV seams and face material selection for PLY imports. */
class PlyTextureTest {
    @TempDir
    lateinit var directory: Path

    /** Triangulates a textured quad, splits a UV seam and assigns two different base-color images. */
    @Test
    fun importsCornerUvsAndTextureIndices() {
        val textures = Files.createDirectory(directory.resolve("maps"))
        val first = png(0xff0000)
        val second = png(0x0000ff)
        Files.write(textures.resolve("albedo rojo.png"), first)
        Files.write(textures.resolve("azul.png"), second)
        val source = Files.writeString(directory.resolve("mesh.ply"), """
            ply
            format ascii 1.0
            comment TextureFile "maps/albedo rojo.png"
            comment TextureFile maps/azul.png
            element vertex 4
            property float x
            property float y
            property float z
            property float nx
            property float ny
            property float nz
            property float u
            property float v
            element face 3
            property list uchar int vertex_indices
            property list uchar float texcoord
            property int texnumber
            end_header
            0 0 0 0 0 1 0.75 0.75
            1 0 0 0 0 1 0.75 0.75
            1 1 0 0 0 1 0.75 0.75
            0 1 0 0 0 1 0.75 0.75
            4 0 1 2 3 8 0 0 1 0 1 1 0 1 0
            3 0 2 3 6 0.5 0.5 1 1 0 1 0
            3 0 1 2 6 0 0 1 0 1 1 1
        """.trimIndent())
        val result = PlyImporter().read(source)
        result.document.use { document ->
            assertEquals(emptyList(), result.warnings)
            assertEquals(emptyList(), document.validate())
            val primitives = document.meshes[0].primitives.toList()
            assertEquals(listOf(9, 3), primitives.map { it.indices!!.count })
            for ((primitive, bytes) in primitives.zip(listOf(first, second))) {
                val image = primitive.material!!.pbrMetallicRoughness!!.baseColorTexture!!.index!!.source!!
                assertEquals("image/png", image.mimeType)
                assertContentEquals(bytes, image.readBytes())
            }
            val channels = primitives[0].attributes!!
            val positions = channels.getValue("POSITION").readComponents().toList().chunked(3)
            val uv = channels.getValue("TEXCOORD_0").readComponents().toList().chunked(2)
            val originUvs = positions.zip(uv).filter { (position) -> position == listOf(0.0, 0.0, 0.0) }
                .map { it.second }.toSet()
            assertEquals(5, positions.size)
            assertEquals(setOf(listOf(0.0, 1.0), listOf(0.5, 0.5)), originUvs)
            assertEquals(5, channels.getValue("NORMAL").count)
        }
    }

    /** Reads binary UV lists before the face indices and resolves textures for stream inputs. */
    @Test
    fun importsBinaryTextureWithResolver() {
        val header = """
            ply
            format binary_little_endian 1.0
            comment TextureFile paint.png
            element vertex 3
            property float x
            property float y
            property float z
            element face 1
            property list uchar float texcoord
            property list uchar int vertex_indices
            end_header
        """.trimIndent() + "\n"
        val body = ByteBuffer.allocate(74).order(ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f).forEach(body::putFloat)
        body.put(6)
        floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f).forEach(body::putFloat)
        body.put(3).putInt(0).putInt(1).putInt(2)
        val source = header.toByteArray() + body.array()
        val paint = png(0xabcdef)
        val result = PlyImporter().read(source.inputStream()) { uri ->
            assertEquals("paint.png", uri.path)
            paint.inputStream()
        }
        result.document.use { document ->
            val primitive = document.meshes[0].primitives[0]
            assertContentEquals(doubleArrayOf(0.0, 1.0, 1.0, 1.0, 0.0, 0.0),
                primitive.attributes!!.getValue("TEXCOORD_0").readComponents())
            assertContentEquals(paint, primitive.material!!.pbrMetallicRoughness!!.baseColorTexture!!.index!!.source!!.readBytes())
        }

        val missing = PlyImporter().read(source.inputStream()) { throw IOException("Missing image") }
        missing.document.use {
            assertEquals(listOf("missing-texture"), missing.warnings.map { warning -> warning.code })
            assertNull(it.meshes[0].primitives[0].material)
            assertEquals(emptyList(), it.validate())
        }
    }

    /** Rejects a UV list that supplies fewer than two components per polygon corner. */
    @Test
    fun rejectsMismatchedCornerUvs() {
        val ply = """
            ply
            format ascii 1.0
            element vertex 3
            property float x
            property float y
            property float z
            element face 1
            property list uchar int vertex_indices
            property list uchar float texcoord
            end_header
            0 0 0
            1 0 0
            0 1 0
            3 0 1 2 4 0 0 1 0
        """.trimIndent()
        assertFailsWith<IOException> { PlyImporter().read(ply.byteInputStream()) }
    }

    /** Encodes one colored pixel so the tests can distinguish different image references. */
    private fun png(rgb: Int): ByteArray = ByteArrayOutputStream().use { output ->
        val image = BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, rgb)
        check(ImageIO.write(image, "png", output))
        output.toByteArray()
    }
}
