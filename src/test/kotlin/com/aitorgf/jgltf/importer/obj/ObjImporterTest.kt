package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.TrackedInput
import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.material.AlphaMode
import com.aitorgf.jgltf.model.mesh.Primitive
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import com.aitorgf.jgltf.model.scene.Node
import com.aitorgf.jgltf.model.texture.WrapMode
import com.aitorgf.jgltf.validation.Severity
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Exercises OBJ and MTL import through files and streams and the glTF output it produces. */
class ObjImporterTest {
    @TempDir
    lateinit var directory: Path

    /**
     * Checks objects, groups, negative indices, a concave face, optional attributes, lines and points, the
     * MTL to PBR approximation and texture lookup by path, then saves the result as GLB and JSON.
     */
    @Test
    fun `path import builds a valid document that round trips through GLB and JSON`() {
        val albedo = png(2, 2) { x, _ -> if (x == 0) 0xffff0000.toInt() else 0xff00ff00.toInt() }
        Files.createDirectories(directory.resolve("materials"))
        Files.createDirectories(directory.resolve("textures"))
        Files.write(directory.resolve("textures/albedo.png"), albedo)
        Files.write(directory.resolve("materials/normal map.png"), png(1, 1) { _, _ -> 0xff8080ff.toInt() })
        Files.write(directory.resolve("materials/glow.png"), png(1, 1) { _, _ -> -1 })
        Files.writeString(
            directory.resolve("materials/scene lib.mtl"),
            """
            # Library
            newmtl Painted
            Ka 0 0 0
            Kd 0.8 0.2 0.1
            Ks 0.5 0.5 0.5
            Ns 250
            d 0.5
            map_Kd -s 2 2 ..\textures\albedo.png
            map_Bump -bm 0.5 normal map.png
            map_Ks spec.png
            map_Ke C:\export\glow.png
            illum 2
            """.trimIndent(),
        )
        val model = directory.resolve("model.obj")
        Files.writeString(
            model,
            """
            # Concave floor, a group with optional attributes, and a wire object
            mtllib materials/scene lib.mtl
            o Floor
            v 2 0 1
            v 1 0 1
            v 1 0 2
            v 0 0 2
            v 0 0 0
            v 2 0 0
            vt 0 0
            vt 1 1
            vn 0 -1 0
            usemtl Painted
            f -6/1/1 -5/2/1 -4/1/1 -3/2/1 -2/1/1 -1/2/1
            f 1 2
            vp 0.5
            g Top
            v 0 1 0
            v 1 1 0
            v 1 1 1
            v 0 1 1
            f 7/1 8/2 9/1 10/2
            f 7 8 9
            o Wire
            usemtl Lines
            l 1 \
              2 3
            p 4 5
            """.trimIndent(),
        )

        val result = ObjImporter().read(model)
        val document = result.document

        assertEquals(
            setOf("degenerate-face", "unsupported-statement", "missing-material", "unsupported-texture"),
            result.warnings.map { it.code }.toSet(),
        )
        assertEquals(15, result.warnings.single { it.code == "degenerate-face" }.line)
        assertEquals(emptyList(), document.validate().filter { it.severity == Severity.ERROR })
        assertEquals(listOf("Floor", "Wire"), document.scene!!.nodes!!.map { it.name })
        assertEquals(listOf("Floor-Mesh", "Top"), node(document, "Floor").children!!.map { it.name })

        val floor = node(document, "Floor-Mesh").mesh!!.primitives.single()
        assertEquals(setOf("POSITION", "NORMAL", "TEXCOORD_0"), floor.attributes!!.keys)
        assertEquals(listOf(0.0, 0.0, 0.0), floor.attributes!!["POSITION"]!!.min)
        assertEquals(listOf(2.0, 0.0, 2.0), floor.attributes!!["POSITION"]!!.max)
        assertConcaveFloor(floor)
        assertContentEquals(doubleArrayOf(0.0, 1.0, 1.0, 0.0), floor.attributes!!["TEXCOORD_0"]!!.readComponents().copyOf(4))

        val top = node(document, "Top").mesh!!.primitives.toList()
        assertEquals(listOf(setOf("POSITION", "TEXCOORD_0"), setOf("POSITION")), top.map { it.attributes!!.keys })
        assertEquals(6, top[0].indices!!.count)

        val wire = node(document, "Wire").mesh!!.primitives.toList()
        assertEquals(listOf(PrimitiveMode.LINES, PrimitiveMode.POINTS), wire.map { it.mode })
        assertContentEquals(doubleArrayOf(0.0, 1.0, 1.0, 2.0), wire[0].indices!!.readComponents())
        assertEquals("Lines", wire[0].material!!.name)
        assertEquals(AlphaMode.OPAQUE, wire[0].material!!.alphaMode)

        val painted = floor.material!!
        val pbr = painted.pbrMetallicRoughness!!
        assertEquals("Painted", painted.name)
        assertEquals(listOf(1.0, 1.0, 1.0, 0.5), pbr.baseColorFactor)
        assertEquals(0.0, pbr.metallicFactor)
        assertEquals(0.75, pbr.roughnessFactor!!, 1e-9)
        assertEquals(AlphaMode.BLEND, painted.alphaMode)
        assertEquals(true, painted.doubleSided)
        assertEquals(listOf(1.0, 1.0, 1.0), painted.emissiveFactor)
        assertEquals(0.5, painted.normalTexture!!.scale)
        assertNull(painted.occlusionTexture)
        val transform = pbr.baseColorTexture!!.extensions!!.get("KHR_texture_transform")
        assertEquals("[0.0,-1.0]", transform.get("offset").toString())
        assertEquals("[2.0,2.0]", transform.get("scale").toString())
        assertContentEquals(albedo, pbr.baseColorTexture!!.index!!.source!!.readBytes())
        assertEquals(3, document.images.size)
        assertEquals(WrapMode.REPEAT, document.samplers.single().wrapS)

        val glb = directory.resolve("model.glb")
        Gltf.write(document, glb)
        val reopened = Gltf.read(glb)
        assertEquals(emptyList(), reopened.validate().filter { it.severity == Severity.ERROR })
        assertContentEquals(albedo, reopened.materials[0].pbrMetallicRoughness!!.baseColorTexture!!.index!!.source!!.readBytes())
        assertConcaveFloor(node(reopened, "Floor-Mesh").mesh!!.primitives.single())

        val json = ByteArrayOutputStream()
        Gltf.write(reopened, json, GltfFormat.GLTF)
        val fromJson = Gltf.read(json.toByteArray().inputStream())
        assertTrue(fromJson.buffers.single().uri!!.startsWith("data:application/octet-stream;base64,"))
        assertConcaveFloor(node(fromJson, "Floor-Mesh").mesh!!.primitives.single())
    }

    /**
     * Checks that a stream import asks the resolver for relative URIs, closes the resolver's streams, keeps
     * the caller's stream open, transcodes BMP and packs opacity and metallic-roughness maps.
     */
    @Test
    fun `stream import uses the resolver and packs textures`() {
        val color = image(2, 1, BufferedImage.TYPE_INT_RGB) { x, _ -> if (x == 0) 0xff0000 else 0x0000ff }
        val resources = mapOf(
            "lib%20dir/lib.mtl" to """
                newmtl Metal
                Kd 0.1 0.1 0.1
                Pr 0.5
                map_Kd color.bmp
                map_d -imfchan r mask.png
                map_Pm -clamp on metal.png
                map_Pr rough.png
                map_Ka gone.png
                """.trimIndent().toByteArray(),
            "lib%20dir/color.bmp" to encode(color, "bmp"),
            "lib%20dir/mask.png" to png(1, 1) { _, _ -> 0xff400000.toInt() },
            "lib%20dir/metal.png" to png(1, 1) { _, _ -> -1 },
            "lib%20dir/rough.png" to png(2, 2) { _, _ -> 0xff808080.toInt() },
        )
        val requested = mutableListOf<URI>()
        val opened = mutableListOf<TrackedInput>()
        val input = TrackedInput(
            """
            mtllib lib dir/lib.mtl
            v 0 0 0
            v 1 0 0
            v 0 1 0
            vt 0 0
            usemtl Metal
            f 1/1 2/1 3/1
            """.trimIndent().toByteArray(),
        )

        val result = ObjImporter().read(input) { uri ->
            requested += uri
            TrackedInput(resources[uri.rawPath] ?: throw IOException("not found")).also(opened::add)
        }

        assertFalse(input.closed)
        assertTrue(opened.all { it.closed })
        assertEquals(URI("lib%20dir/lib.mtl"), requested.first())
        assertEquals(listOf("missing-texture"), result.warnings.map { it.code })
        val material = result.document.materials.single()
        val pbr = material.pbrMetallicRoughness!!
        assertEquals(listOf(1.0, 1.0, 1.0, 1.0), pbr.baseColorFactor)
        assertEquals(AlphaMode.BLEND, material.alphaMode)
        assertEquals(1.0, pbr.metallicFactor)
        assertEquals(0.5, pbr.roughnessFactor)

        val baseColor = pbr.baseColorTexture!!.index!!.source!!
        assertEquals("image/png", baseColor.mimeType)
        val packed = ImageIO.read(baseColor.readBytes().inputStream())
        assertEquals(0x40ff0000, packed.getRGB(0, 0))
        assertEquals(0x400000ff, packed.getRGB(1, 0))

        val metallicRoughness = pbr.metallicRoughnessTexture!!.index!!
        assertEquals(WrapMode.CLAMP_TO_EDGE, metallicRoughness.sampler!!.wrapS)
        val channels = ImageIO.read(metallicRoughness.source!!.readBytes().inputStream())
        assertEquals(2, channels.width)
        assertEquals(0xff80ff, channels.getRGB(1, 1) and 0xffffff)
    }

    /** Checks the up-axis rotation, vertex colors and the default material of a model without MTL. */
    @Test
    fun `stream import rotates Z up models and keeps vertex colors`() {
        val obj = """
            v 0 0 1 1 0 0
            v 1 0 1 0 1 0
            v 0 1 1 0 0 1
            vn 0 0 1
            f 1//1 2//1 3//1
        """.trimIndent()

        val result = ObjImporter(ObjImportOptions(upAxis = UpAxis.Z)).read(TrackedInput(obj.toByteArray()))
        val primitive = result.document.meshes.single().primitives.single()

        assertEquals(emptyList(), result.warnings)
        assertEquals("Node", result.document.nodes.single().name)
        assertContentEquals(
            doubleArrayOf(0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, -1.0),
            primitive.attributes!!["POSITION"]!!.readComponents(),
        )
        assertContentEquals(doubleArrayOf(0.0, 1.0, 0.0), primitive.attributes!!["NORMAL"]!!.readComponents().copyOf(3))
        assertContentEquals(doubleArrayOf(1.0, 0.0, 0.0), primitive.attributes!!["COLOR_0"]!!.readComponents().copyOf(3))
        assertEquals("default", primitive.material!!.name)
        assertEquals(listOf(0.5, 0.5, 0.5, 1.0), primitive.material!!.pbrMetallicRoughness!!.baseColorFactor)
    }

    /**
     * Checks that a missing library is a warning when no resolver is given and that references to texture
     * coordinates and normals that the file never defines are ignored.
     */
    @Test
    fun `stream import without resolver reports missing libraries and undefined attributes`() {
        val obj = "mtllib a.mtl\nv 0 0 0\nv 1 0 0\nv 0 1 0\nusemtl A\nf 1/1/1 2/2/1 3/3/1\n"
        val result = ObjImporter().read(TrackedInput(obj.toByteArray()))

        assertEquals(
            listOf("undefined-attribute", "undefined-attribute", "missing-library", "missing-material"),
            result.warnings.map { it.code },
        )
        assertEquals("A", result.document.materials.single().name)
        assertEquals(setOf("POSITION"), result.document.meshes.single().primitives.single().attributes!!.keys)
    }

    /** Checks that malformed geometry fails with the source line and that empty models are rejected. */
    @Test
    fun `malformed geometry fails with the line number`() {
        val importer = ObjImporter()

        /** Imports [text] from a stream and returns the failure message. */
        fun failure(text: String) =
            assertFailsWith<IOException> { importer.read(TrackedInput(text.toByteArray())) }.message.orEmpty()

        assertTrue(failure("v 0 0 0\nv 1 0 0\nv 0 1 0\n\nf 1 2 4\n").startsWith("input:5:"))
        assertTrue("start at 1" in failure("v 0 0 0\nf 0 1 1\n"))
        assertTrue("Invalid number" in failure("v 0 x 0\n"))
        assertTrue("no faces" in failure("v 0 0 0\n"))
    }

    /** Checks the triangulated concave face: four triangles covering three square units, all facing -Y. */
    private fun assertConcaveFloor(primitive: Primitive) {
        val positions = primitive.attributes!!["POSITION"]!!.readComponents()
        val indices = primitive.indices!!.readComponents().map(Double::toInt)
        assertEquals(12, indices.size)
        var area = 0.0
        for ((a, b, c) in indices.chunked(3)) {
            val ab = DoubleArray(3) { positions[3 * b + it] - positions[3 * a + it] }
            val ac = DoubleArray(3) { positions[3 * c + it] - positions[3 * a + it] }
            val normal = doubleArrayOf(ab[1] * ac[2] - ab[2] * ac[1], ab[2] * ac[0] - ab[0] * ac[2], ab[0] * ac[1] - ab[1] * ac[0])
            assertTrue(normal[1] < 0, "Triangle $a, $b, $c keeps the face winding")
            area += sqrt(normal.sumOf { it * it }) / 2
        }
        assertEquals(3.0, area, 1e-6)
    }

    /** Returns the node called [name]. */
    private fun node(document: GltfDocument, name: String): Node = assertNotNull(document.nodes.firstOrNull { it.name == name })

    /** Encodes an ARGB image of the given size as PNG. */
    private fun png(width: Int, height: Int, argb: (Int, Int) -> Int): ByteArray =
        encode(image(width, height, BufferedImage.TYPE_INT_ARGB, argb), "png")

    /** Creates an image of [type] whose pixels are given by [rgb]. */
    private fun image(width: Int, height: Int, type: Int, rgb: (Int, Int) -> Int) =
        BufferedImage(width, height, type).apply {
            for (y in 0 until height) for (x in 0 until width) setRGB(x, y, rgb(x, y))
        }

    /** Encodes [image] with the named ImageIO format. */
    private fun encode(image: BufferedImage, format: String): ByteArray =
        ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, format, it)) }.toByteArray()
}
