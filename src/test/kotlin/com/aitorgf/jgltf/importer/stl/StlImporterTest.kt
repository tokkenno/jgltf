package com.aitorgf.jgltf.importer.stl

import com.aitorgf.jgltf.TrackedInput
import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.importer.obj.UpAxis
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Exercises ASCII and binary STL import through the public path and stream APIs. */
class StlImporterTest {
    @TempDir
    lateinit var directory: Path

    /** Welds coplanar vertices, keeps vertices at sharp edges separate and reports degenerate facets. */
    @Test
    fun importsAsciiFacets() {
        val ascii = """
            solid folded plate
              facet normal 0 0 0
                outer loop
                  vertex 0 0 0
                  vertex 1e0 0 0
                  vertex 1 1 0
                endloop
              endfacet
              facet normal 0 0 1
                outer loop
                  vertex -0 0 0
                  vertex 1 1 0
                  vertex 0 1 0
                endloop
              endfacet
              facet normal 0 0 0
                outer loop
                  vertex 0 0 0
                  vertex 0 0 1
                  vertex 0 1 0
                endloop
              endfacet
              facet normal 0 0 0
                outer loop
                  vertex 0 0 0
                  vertex 1 0 0
                  vertex 2 0 0
                endloop
              endfacet
            endsolid folded plate
        """.trimIndent()
        val input = TrackedInput(ascii.toByteArray())
        val result = StlImporter().read(input)
        result.document.use { document ->
            assertFalse(input.closed)
            assertEquals(listOf("degenerate-face"), result.warnings.map { it.code })
            assertEquals(emptyList(), document.validate())
            val primitive = document.scene!!.nodes!!.single().mesh!!.primitives[0]
            assertContentEquals(doubleArrayOf(0.0, 1.0, 2.0, 0.0, 2.0, 3.0, 4.0, 5.0, 6.0),
                primitive.indices!!.readComponents())
            val attributes = primitive.attributes!!
            assertEquals(7, attributes.getValue("POSITION").count)
            assertEquals(listOf(1.0, 1.0, 1.0), attributes.getValue("POSITION").max)
            assertEquals(listOf(0.0, 0.0, 1.0), attributes.getValue("NORMAL").readComponents().take(3))
            assertEquals(listOf(-1.0, 0.0, 0.0), attributes.getValue("NORMAL").readComponents().drop(12).take(3))
        }
    }

    /** Detects binary STL with a solid-prefixed header and preserves the rotated geometry through GLB. */
    @Test
    fun importsBinaryFacets() {
        val bytes = binary()
        val path = Files.write(directory.resolve("triangle.stl"), bytes)
        val importer = StlImporter(StlImportOptions(UpAxis.Z), GltfSession(storage = GltfStorage.FILESYSTEM))
        for (result in listOf(importer.read(path), importer.read(bytes.inputStream()))) {
            result.document.use { document ->
                val output = ByteArrayOutputStream()
                Gltf.write(document, output, GltfFormat.GLB)
                Gltf.read(output.toByteArray().inputStream()).use {
                    assertEquals(emptyList(), it.validate())
                    val primitive = it.meshes[0].primitives[0]
                    assertContentEquals(doubleArrayOf(0.0, 1.0, 2.0), primitive.indices!!.readComponents())
                    val attributes = primitive.attributes!!
                    assertEquals(listOf(0.0, 0.0, -3.0), attributes.getValue("POSITION").min)
                    assertEquals(listOf(2.0, 0.0, 0.0), attributes.getValue("POSITION").max)
                    assertEquals(listOf(0.0, 1.0, 0.0), attributes.getValue("NORMAL").readComponents().take(3))
                }
            }
        }
    }

    /** Rejects a truncated binary record, a non-finite vertex and an ASCII mesh without usable facets. */
    @Test
    fun rejectsMalformedStl() {
        val bytes = binary()
        assertFailsWith<IOException> { StlImporter().read(bytes.copyOf(bytes.size - 1).inputStream()) }
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putFloat(96, Float.NaN)
        assertFailsWith<IOException> { StlImporter().read(bytes.inputStream()) }
        assertFailsWith<IOException> { StlImporter().read("solid empty\nendsolid empty".byteInputStream()) }
        assertFailsWith<IOException> { StlImporter().read("solid truncated\nfacet normal 0 0 1\n".byteInputStream()) }
    }

    /** Builds a little-endian fixture with a misleading header and a nonzero attribute word. */
    private fun binary(): ByteArray {
        val bytes = ByteBuffer.allocate(134).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("solid header".toByteArray())
        bytes.position(80)
        bytes.putInt(1)
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 3f, 0f).forEach(bytes::putFloat)
        bytes.putShort(0x1234)
        return bytes.array()
    }
}
