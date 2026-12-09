package com.aitorgf.jgltf.examples.cli

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.draco.Draco
import com.aitorgf.jgltf.extensions.draco.DracoExtension
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Exercises the converter with real files and reopens its outputs through the library. */
class ConverterTest {
    @TempDir
    lateinit var directory: Path

    /** Checks explicit materials, relative textures and each combination of container and resource layout. */
    @Test
    fun convertsObjWithMaterials() {
        val materials = Files.createDirectory(directory.resolve("materials"))
        val mtl = Files.writeString(materials.resolve("override.mtl"), "newmtl blue\nKd 0 0 1\nmap_Kd texture.png\n")
        ImageIO.write(BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", materials.resolve("texture.png").toFile())
        val source = Files.writeString(directory.resolve("square.obj"), """
            mtllib missing.mtl
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            vt 0 0
            vt 1 0
            vt 1 1
            vt 0 1
            usemtl blue
            f 1/1 2/2 3/3
            f 1/1 3/3 4/4
        """.trimIndent())
        for (format in listOf("gltf", "glb")) {
            for (layout in listOf("embedded", "separate")) {
                val output = directory.resolve("$format-$layout.model")
                convert(source, output, "--format", format, "--resources", layout, "--mtl", mtl.toString())
                assertEquals(format == "glb", Files.newInputStream(output).use { String(it.readNBytes(4)) == "glTF" })
                Gltf.read(output).use { model ->
                    assertEquals(emptyList(), model.validate())
                    assertEquals("blue", model.meshes[0].primitives[0].material?.name)
                    assertTrue(model.images[0].readBytes().isNotEmpty())
                    if (layout == "separate") {
                        val uris = model.buffers.map { it.uri } + model.images.map { it.uri }
                        for (uri in uris) assertTrue(Files.isRegularFile(directory.resolve(URI(assertNotNull(uri)).path)))
                    } else if (format == "glb") {
                        assertEquals(null, model.buffers[0].uri)
                    } else {
                        assertTrue(model.buffers[0].uri.orEmpty().startsWith("data:"))
                    }
                }
            }
        }
    }

    /** Simplifies a GLB made from OBJ and applies translation, rotation and scale above its original nodes. */
    @Test
    fun simplifiesAndTransformsGlb() {
        val obj = Files.writeString(directory.resolve("square.obj"), """
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            f 1 2 3
            f 1 3 4
        """.trimIndent())
        val glb = directory.resolve("square.glb")
        convert(obj, glb)
        val output = directory.resolve("simplified.gltf")
        convert(glb, output, "--simplify", "0.5", "--translate", "1,2,3", "--rotate", "0,0,180", "--scale", "2")
        Gltf.read(output).use { model ->
            assertEquals(emptyList(), model.validate())
            val root = model.scene!!.nodes!!.single()
            assertEquals(listOf(1.0, 2.0, 3.0), root.translation)
            assertEquals(listOf(2.0, 2.0, 2.0), root.scale)
            assertEquals(1.0, root.rotation!![2], 1e-12)
            assertEquals(0.0, root.rotation!![3], 1e-12)
            assertEquals(3, root.children!!.single().mesh!!.primitives[0].indices!!.count)
        }
    }

    /** Imports a Draco mesh with material metadata and round-trips the resulting glTF through the CLI. */
    @Test
    fun convertsDracoWithMaterials() {
        // Two triangles with red and blue materials and explicit position and UV attribute IDs.
        val encoded = "RFJBQ08CAgEAAIABAgQEYmx1ZQQBAAAACWZpbGVfbmFtZQpzb3VyY2UubXRsBG5hbWUIbWF0ZXJpYWwDcmVkBAAAAAAAAAAC" +
            "BgEAAQIDBAUBAwAJAwAAAwkCAAEEAgEAAgAAAQAAAAAAAAAAAAAAAAAAgD8AAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAAAAIA/" +
            "AAAAAAAAgD8AAAAAAAAAAAAAgD8AAIA/AAAAAAAAAAAAAAAAAACAPwAAAAAAAAAAAACAPwAAAAAAAIA/AACAPwAAAAAAAIA/" +
            "AACAPwABAQACAwFAAQAIAAAAAAEAAAA="
        val drc = Files.write(directory.resolve("mesh.drc"), Base64.getDecoder().decode(encoded))
        val mtl = Files.writeString(directory.resolve("materials.mtl"), "newmtl red\nKd 1 0 0\nnewmtl blue\nKd 0 0 1\n")
        val gltf = directory.resolve("mesh.gltf")
        convert(drc, gltf, "--mtl", mtl.toString(), "--draco-attributes", "POSITION=0,TEXCOORD_0=1")
        val output = directory.resolve("mesh.glb")
        convert(gltf, output, "--resources", "separate")
        convert(gltf, directory.resolve("plain.glb"), "--simplify", "1")
        val session = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension))
        session.read(output).use { model ->
            assertEquals(emptyList(), model.validate())
            assertEquals(listOf("red", "blue"),
                model.scene!!.nodes!!.single().mesh!!.primitives.map { it.material!!.name })
        }
        Gltf.read(directory.resolve("plain.glb")).use { model ->
            assertEquals(emptyList(), model.validate())
            assertTrue(model.json.path("extensionsUsed").none { it.asText() == DracoExtension.NAME })
        }
    }

    /** Encodes both output formats and verifies the decoded triangle count after simplification. */
    @Test
    fun compressesAfterOptionalSimplification() {
        val source = Files.writeString(directory.resolve("quad.obj"), """
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            f 1 2 3
            f 1 3 4
        """.trimIndent())
        val gltf = directory.resolve("compressed.gltf")
        convert(source, gltf, "--draco")
        val glb = directory.resolve("simplified.glb")
        convert(gltf, glb, "--draco", "--simplify", "0.5")
        val session = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension))
        for ((path, indices) in listOf(gltf to 6, glb to 3)) {
            session.read(path).use { compressed ->
                assertEquals(emptyList(), compressed.validate())
                val primitive = compressed.meshes[0].primitives[0]
                assertNotNull(primitive.extensions?.get(DracoExtension.NAME))
                assertTrue(compressed.json.path("extensionsRequired").any { it.asText() == DracoExtension.NAME })
                assertEquals(null, primitive.attributes!!.getValue("POSITION").bufferView)
                Draco.decompress(compressed).use { decoded ->
                    assertEquals(indices, decoded.meshes[0].primitives[0].indices!!.readComponents().size)
                }
            }
        }
    }

    /** Imports a polygon from PLY and exports its simplified triangles in a GLB container. */
    @Test
    fun convertsPly() {
        val source = Files.writeString(directory.resolve("quad.ply"), """
            ply
            format ascii 1.0
            element vertex 4
            property float x
            property float y
            property float z
            element face 1
            property list uchar int vertex_indices
            end_header
            0 0 0
            1 0 0
            1 1 0
            0 1 0
            4 0 1 2 3
        """.trimIndent())
        val output = directory.resolve("quad.glb")
        convert(source, output, "--simplify", "0.5", "--resources", "separate")
        Gltf.read(output).use { model ->
            assertEquals(emptyList(), model.validate())
            assertEquals(3, model.scene!!.nodes!!.single().mesh!!.primitives[0].indices!!.count)
        }
    }

    /** Resolves a PLY texture next to the input and preserves it and the corner UVs in both output layouts. */
    @Test
    fun convertsTexturedPly() {
        val input = Files.createDirectory(directory.resolve("input"))
        val texture = input.resolve("ply color.png")
        val image = BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, 0xc0183e)
        assertTrue(ImageIO.write(image, "png", texture.toFile()))
        val source = Files.writeString(input.resolve("triangle.ply"), """
            ply
            format ascii 1.0
            comment TextureFile ply color.png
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
            3 0 1 2 6 0 0 1 0 0 1
        """.trimIndent())
        for ((filename, layout) in listOf("triangle.gltf" to "embedded", "triangle.glb" to "separate")) {
            val output = directory.resolve(filename)
            convert(source, output, "--resources", layout)
            Gltf.read(output).use { model ->
                assertEquals(emptyList(), model.validate())
                val primitive = model.meshes[0].primitives[0]
                val embedded = primitive.material!!.pbrMetallicRoughness!!.baseColorTexture!!.index!!.source!!
                assertContentEquals(Files.readAllBytes(texture), embedded.readBytes())
                assertContentEquals(doubleArrayOf(0.0, 1.0, 1.0, 1.0, 0.0, 0.0),
                    primitive.attributes!!.getValue("TEXCOORD_0").readComponents())
                if (layout == "separate") {
                    assertTrue(Files.isRegularFile(directory.resolve(URI(assertNotNull(embedded.uri)).path)))
                }
            }
        }
    }

    /** Imports a binary STL through the CLI and writes an indexed, valid GLB. */
    @Test
    fun convertsStl() {
        val bytes = java.nio.ByteBuffer.allocate(134).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.position(80)
        bytes.putInt(1)
        floatArrayOf(0f, 0f, 1f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 3f, 0f).forEach(bytes::putFloat)
        bytes.putShort(0)
        val input = Files.write(directory.resolve("triangle.STL"), bytes.array())
        val output = directory.resolve("triangle.glb")
        convert(input, output)
        Gltf.read(output).use { model ->
            assertEquals(emptyList(), model.validate())
            val primitive = model.scene!!.nodes!!.single().mesh!!.primitives[0]
            assertEquals(3, primitive.indices!!.count)
            assertEquals(listOf(2.0, 3.0, 0.0), primitive.attributes!!.getValue("POSITION").max)
        }
    }

    /** Migrates legacy JSON to glTF 2.0 before writing a GLB container. */
    @Test
    fun migratesGltf1() {
        val input = Files.writeString(directory.resolve("legacy.gltf"), """
            {"asset":{"version":"1.0"},"nodes":{"root":{"name":"Legacy"}},"scenes":{"main":{"nodes":["root"]}},"scene":"main"}
        """.trimIndent())
        val output = directory.resolve("migrated.glb")
        convert(input, output)
        Gltf.read(output).use { model ->
            assertEquals("2.0", model.version.assetVersion)
            assertEquals("Legacy", model.scene!!.nodes!!.single().name)
        }
    }

    /** Rejects invalid command options before opening a file and returns help successfully. */
    @Test
    fun handlesInvalidArgumentsAndHelp() {
        val log = ByteArrayOutputStream()
        PrintStream(log).use { stream ->
            assertEquals(2, runConverter(arrayOf("input.obj", "output.glb", "--simplify", "NaN"), stream, stream))
            assertTrue(log.toString().contains("--simplify must be a number"))
            log.reset()
            assertEquals(0, runConverter(arrayOf("--help"), stream, stream))
            assertTrue(log.toString().contains("Usage:"))
        }
        assertTrue(Files.notExists(directory.resolve("output.glb")))
    }

    /** Invokes the CLI and includes its diagnostic output in any failed assertion. */
    private fun convert(input: Path, output: Path, vararg flags: String) {
        val log = ByteArrayOutputStream()
        val code = PrintStream(log).use { runConverter(arrayOf(input.toString(), output.toString(), *flags), it, it) }
        assertEquals(0, code, log.toString())
    }
}
