package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.importer.obj.ObjImporter
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import com.aitorgf.jgltf.simplify.MeshSimplifier
import com.aitorgf.jgltf.simplify.SimplifyOptions
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.math.abs
import org.junit.jupiter.api.io.TempDir

/** Exercises the bundled Draco JNI codec through the Java 17 document API. */
class DracoTest {
    @TempDir
    lateinit var directory: Path

    private val session = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension))
    private val ids = mapOf("POSITION" to 0, "TEXCOORD_0" to 1)

    // Two OBJ triangles with red and blue materials, encoded by draco_encoder --metadata -qp 0 -qt 0 -cl 0.
    private val fixture = Base64.getDecoder().decode(
        "RFJBQ08CAgEAAIABAgQEYmx1ZQQBAAAACWZpbGVfbmFtZQpzb3VyY2UubXRsBG5hbWUIbWF0ZXJpYWwDcmVkBAAAAAAAAAAC" +
            "BgEAAQIDBAUBAwAJAwAAAwkCAAEEAgEAAgAAAQAAAAAAAAAAAAAAAAAAgD8AAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAAAAIA/" +
            "AAAAAAAAgD8AAAAAAAAAAAAAgD8AAIA/AAAAAAAAAAAAAAAAAACAPwAAAAAAAAAAAACAPwAAAAAAAIA/AACAPwAAAAAAAIA/" +
            "AACAPwABAQACAwFAAQAIAAAAAAEAAAA=",
    )

    /** Imports a .drc, decompresses it, then round-trips required Draco through JSON and GLB. */
    @Test
    fun roundTrip() {
        val document = session.create()
        val mesh = Draco.importMesh(document, fixture, ids)
        assertTrue(mesh.primitives[0].attributes!!.getValue("POSITION").bufferView != null)
        assertEquals(emptyList(), document.validate())
        val plain = Draco.decompress(document)
        assertFalse(plain.json.has("extensionsUsed"))
        val plainPrimitive = plain.meshes[0].primitives[0]
        val positions = plainPrimitive.attributes!!.getValue("POSITION").readComponents()
        val indices = plainPrimitive.indices!!.readComponents()
        val compressed = Draco.compress(plain, keepFallback = false)
        val compressedPrimitive = compressed.meshes[0].primitives[0]
        assertEquals(DracoExtension.NAME, compressed.json.at("/extensionsRequired/0").asText())
        assertTrue(compressedPrimitive.attributes!!.getValue("POSITION").bufferView == null)
        assertTrue(compressed.buffers.sumOf { it.byteLength ?: 0 } <
            plain.buffers.sumOf { it.byteLength ?: 0 } + fixture.size)
        assertEquals(emptyList(), compressed.validate())
        assertEquals(emptyList(), plain.validate())
        for (format in listOf(GltfFormat.GLTF, GltfFormat.GLB)) {
            val encoded = ByteArrayOutputStream()
            session.write(compressed, encoded, format)
            val restored = Draco.decompress(session.read(encoded.toByteArray().inputStream()))
            val primitive = restored.meshes[0].primitives[0]
            assertContentEquals(positions, primitive.attributes!!.getValue("POSITION").readComponents())
            assertContentEquals(indices, primitive.indices!!.readComponents())
        }
    }

    /** Packs Draco data into the BIN chunk and keeps the original buffer layout unchanged. */
    @Test
    fun writesDracoViewsIntoGlbBin() {
        for (storage in GltfStorage.entries) {
            val configured = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension), storage)
            configured.create().use { document ->
                // Reserve buffer zero for unrelated bytes so the Draco view initially lives elsewhere.
                val prefix = byteArrayOf(7, 11, 13)
                document.addBuffer(prefix)
                val primitive = Draco.importMesh(document, fixture, ids).primitives[0]
                val index = primitive.extensions!!.path(DracoExtension.NAME).path("bufferView").intValue()
                val before = document.bufferViews[index].json.deepCopy()
                assertTrue(before.path("buffer").intValue() > 0)
                val path = directory.resolve("packed-${storage.name}.glb")
                configured.write(document, path)
                assertEquals(before, document.bufferViews[index].json)

                configured.read(path).use { loaded ->
                    val view = loaded.bufferViews[index]
                    assertEquals(0, view.json.path("buffer").intValue())
                    assertEquals(null, loaded.buffers[0].uri)
                    assertContentEquals(prefix, loaded.buffers[0].readBytes(0, prefix.size))
                    assertContentEquals(fixture, view.buffer!!.readBytes(view.byteOffset!!, view.byteLength!!))
                    assertEquals(emptyList(), loaded.validate())
                    Draco.decompress(loaded).use {
                        assertEquals(6, it.meshes[0].primitives[0].indices!!.count)
                    }
                }
            }
        }
    }

    /** Applies configurable lossy position quantization and writes a matching standard fallback. */
    @Test
    fun configurablePositionQuantization() {
        val source = session.create()
        val positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0.3333f, 0.8f, 0f)
        val bytes = ByteBuffer.allocate(positions.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        positions.forEach(bytes::putFloat)
        val buffer = source.addBuffer(bytes.array())
        val view = source.bufferViews.add {
            it.buffer = buffer
            it.byteLength = bytes.capacity()
        }
        val accessor = source.accessors.add {
            it.bufferView = view
            it.count = 3
            it.type = AccessorType.VEC3
            it.componentType = ComponentType.FLOAT
            it.min = listOf(0.0, 0.0, 0.0)
            it.max = listOf(1.0, 0.8, 0.0)
        }
        source.meshes.add().primitives.add { it.attributes = mapOf("POSITION" to accessor) }
        val original = accessor.readComponents()
        val errors = listOf(8, 16).map { bits ->
            Draco.compress(source, DracoQuantization(positionBits = bits)).use { compressed ->
                val fallback = compressed.meshes[0].primitives[0].attributes!!.getValue("POSITION").readComponents()
                Draco.decompress(compressed).use { decoded ->
                    assertContentEquals(fallback, decoded.meshes[0].primitives[0].attributes!!.getValue("POSITION").readComponents())
                }
                fallback.indices.maxOf { abs(fallback[it] - original[it]) }
            }
        }
        assertTrue(errors[0] in 0.00001..0.004)
        assertTrue(errors[1] < errors[0])
        assertContentEquals(original, accessor.readComponents())
        assertFailsWith<IllegalArgumentException> { DracoQuantization(positionBits = 31) }
        assertFailsWith<IllegalArgumentException> { DracoQuantization(normalBits = 1) }
    }

    /** Imports into a disk-backed scene and keeps transformed resources after the source closes. */
    @Test
    fun diskBackedImportAndDecompression() {
        val diskSession = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension), GltfStorage.FILESYSTEM)
        val restored = diskSession.create().use { document ->
            val mesh = Draco.importMesh(document, fixture, ids)
            val node = document.nodes.add { it.mesh = mesh }
            document.scene = document.scenes.add { it.nodes = listOf(node) }
            assertFalse("base64" in document.json.toString())
            Draco.decompress(document)
        }
        restored.use {
            val output = directory.resolve("disk-draco.glb")
            diskSession.write(it, output)
            Gltf.read(output).use { reopened ->
                assertEquals(emptyList(), reopened.validate())
                val primitive = reopened.scene!!.nodes!!.single().mesh!!.primitives[0]
                assertEquals(6, primitive.indices!!.readComponents().size)
            }
        }
    }

    /** Reads fallback geometry with the default session and validates required Draco with a registered handler. */
    @Test
    fun registeredAndUnregisteredSessions() {
        val source = session.create()
        val mesh = Draco.importMesh(source, fixture, ids)
        val node = source.nodes.add {
            it.name = "Textured quad"
            it.mesh = mesh
            it.translation = listOf(1.0, 2.0, 3.0)
        }
        source.scene = source.scenes.add { it.nodes = listOf(node) }
        val original = mesh.primitives[0].attributes!!.getValue("POSITION").readComponents()

        val optionalFile = directory.resolve("optional.glb")
        session.write(source, optionalFile)
        val fallback = Gltf.read(optionalFile)
        assertEquals(emptyList(), fallback.validate())
        val fallbackNode = fallback.scene!!.nodes!!.single()
        assertEquals("Textured quad", fallbackNode.name)
        assertEquals(listOf(1.0, 2.0, 3.0), fallbackNode.translation)
        assertContentEquals(original, fallbackNode.mesh!!.primitives[0].attributes!!.getValue("POSITION").readComponents())

        val requiredFile = directory.resolve("required.glb")
        session.write(Draco.compress(Draco.decompress(source), keepFallback = false), requiredFile)
        assertEquals(listOf("UNSUPPORTED_REQUIRED_EXTENSION"), Gltf.read(requiredFile).validate().map { it.code })
        val registered = session.read(requiredFile)
        assertEquals(emptyList(), registered.validate())
        val restoredNode = Draco.decompress(registered).scene!!.nodes!!.single()
        assertEquals("Textured quad", restoredNode.name)
        assertContentEquals(original, restoredNode.mesh!!.primitives[0].attributes!!.getValue("POSITION").readComponents())
    }

    /** Runs the OBJ importer and simplifier on a mesh taken through Draco compression and decompression. */
    @Test
    fun reachesSimplifierAfterDecoding() {
        val obj = """
            o quad
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            f 1 2 3
            f 1 3 4
        """.trimIndent()
        val imported = ObjImporter(session = session).read(obj.byteInputStream()).document
        val sourceFile = directory.resolve("quad.glb")
        session.write(Draco.compress(imported, keepFallback = false), sourceFile)
        val plain = Draco.decompress(session.read(sourceFile))
        val result = MeshSimplifier(SimplifyOptions(targetTriangles = 1)).simplify(plain)
        assertEquals(emptyList(), result.diagnostics)
        assertEquals(emptyList(), result.document.validate())
        assertEquals(6, plain.meshes[0].primitives[0].indices!!.count)
        assertEquals(3, result.document.meshes[0].primitives[0].indices!!.count)

        val resultFile = directory.resolve("simplified.glb")
        Gltf.write(result.document, resultFile)
        val reopened = Gltf.read(resultFile)
        assertEquals(emptyList(), reopened.validate())
        assertEquals(3, reopened.scene!!.nodes!!.single().mesh!!.primitives[0].indices!!.readComponents().size)
    }

    /** Resolves material names and relative textures, and leaves the document intact on a failed import. */
    @Test
    fun materialGroups() {
        val path = Files.write(directory.resolve("mesh.drc"), fixture)
        val textureDirectory = Files.createDirectory(directory.resolve("maps"))
        val texture = java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB)
        javax.imageio.ImageIO.write(texture, "png", textureDirectory.resolve("diffuse.png").toFile())
        val mtl = Files.writeString(directory.resolve("provided.mtl"), """
            newmtl red
            Kd 1 0 0
            map_Kd maps/diffuse.png
            newmtl blue
            Kd 0 0 1
        """.trimIndent())
        val document = session.create()
        val mesh = Draco.importMesh(document, path, mtl, ids)
        assertEquals(listOf("red", "blue"), mesh.primitives.map { it.material!!.name })
        assertEquals(listOf(3, 3), mesh.primitives.map { it.indices!!.count })
        assertEquals(1, document.images.size)
        assertEquals(emptyList(), document.validate())
        assertEquals(2, Draco.decompress(document).meshes[0].primitives.size)
        assertContentEquals(doubleArrayOf(0.0, 1.0, 1.0, 1.0, 0.0, 0.0),
            mesh.primitives[0].attributes!!.getValue("TEXCOORD_0").readComponents())
        val before = document.json.deepCopy()
        Files.writeString(mtl, "newmtl red\nKd 1 0 0")
        assertFailsWith<IOException> { Draco.importMesh(document, path, mtl, ids) }
        assertEquals(before, document.json)
    }

    /** Logs an unreadable texture and keeps the material, including its fallback color. */
    @Test
    fun missingMaterialTexture() {
        val drc = Files.write(directory.resolve("mesh.drc"), fixture)
        val mtl = Files.writeString(directory.resolve("mesh.mtl"), """
            newmtl red
            Kd 1 0 0
            map_Kd textures/absent.png
            newmtl blue
            Kd 0 0 1
        """.trimIndent())
        val warnings = mutableListOf<LogRecord>()
        val logger = Logger.getLogger(ObjImporter::class.java.name)
        val handler = object : Handler() {
            /** Records messages from this test's local MTL file. */
            override fun publish(record: LogRecord) {
                if ("textures/absent.png" in record.message) warnings.add(record)
            }

            /** Keeps captured messages in memory until the test checks them. */
            override fun flush() {}

            /** Releases the handler, which owns no resources. */
            override fun close() {}
        }
        val document = session.create()
        logger.addHandler(handler)
        val mesh = try {
            Draco.importMesh(document, drc, mtl, ids)
        } finally {
            logger.removeHandler(handler)
        }

        assertEquals(setOf("red", "blue"), mesh.primitives.map { it.material?.name }.toSet())
        val red = mesh.primitives.first { it.material?.name == "red" }.material!!.pbrMetallicRoughness!!
        assertEquals(listOf(1.0, 0.0, 0.0, 1.0), red.baseColorFactor)
        assertEquals(null, red.baseColorTexture)
        assertEquals(emptyList(), document.validate())
        val warning = warnings.single()
        assertEquals(Level.WARNING, warning.level)
        assertTrue("mesh.mtl:3 [missing-texture]" in warning.message)
    }

    /** Creates a scene from Draco and MTL files, simplifies its mesh, and verifies the saved GLB. */
    @Test
    fun simplifyImportedDracoWithMaterialsAndSaveGlb() {
        // Two separate quads, each with its own material, encoded with draco_encoder --metadata -qp 0 -cl 0.
        val bytes = Base64.getDecoder().decode(
            "RFJBQ08CAgEAAIABAQQEYmx1ZQQBAAAACWZpbGVfbmFtZQhtZXNoLm10bARuYW1lCG1hdGVyaWFsA3JlZAQAAAAA" +
                "AAAABAgBAAECAAIDBAUGBAYHAQIACQMAAAQCAQABAAEAAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAAAAIA/AACAPwAA" +
                "AAAAAAAAAACAPwAAAAAAAEBAAAAAAAAAAAAAAIBAAAAAAAAAAAAAAIBAAACAPwAAAAAAAEBAAACAPwAAAAAAAQEA" +
                "AgMBQAEAEAAAAAABAAAA",
        )
        val drc = Files.write(directory.resolve("mesh.drc"), bytes)
        val mtl = Files.writeString(directory.resolve("mesh.mtl"), """
            newmtl red
            Kd 1 0 0
            newmtl blue
            Kd 0 0 1
        """.trimIndent())

        val document = session.create()
        val mesh = Draco.importMesh(document, drc, mtl, mapOf("POSITION" to 0))
        val node = document.nodes.add {
            it.name = "Two quads"
            it.mesh = mesh
        }
        document.scene = document.scenes.add { it.nodes = listOf(node) }
        assertEquals(4, mesh.primitives.sumOf { it.indices!!.count!! / 3 })

        val plain = Draco.decompress(document)
        val result = MeshSimplifier(SimplifyOptions(targetTriangles = 3)).simplify(plain)
        assertEquals(emptyList(), result.diagnostics)
        val stats = result.meshes.single()
        assertEquals(4, stats.trianglesBefore)
        assertTrue(stats.trianglesAfter < stats.trianglesBefore)

        val output = directory.resolve("simplified-materials.glb")
        session.write(result.document, output)
        val loaded = Gltf.read(output)
        assertEquals(emptyList(), loaded.validate())
        val loadedNode = loaded.scene!!.nodes!!.single()
        assertEquals("Two quads", loadedNode.name)
        val primitives = loadedNode.mesh!!.primitives
        assertEquals(stats.trianglesAfter, primitives.sumOf { it.indices!!.readComponents().size / 3 })
        assertEquals(
            mapOf("red" to listOf(1.0, 0.0, 0.0, 1.0), "blue" to listOf(0.0, 0.0, 1.0, 1.0)),
            primitives.associate {
                val material = assertNotNull(it.material)
                assertNotNull(material.name) to assertNotNull(material.pbrMetallicRoughness?.baseColorFactor)
            },
        )
    }

    /** Keeps ordinary geometry that still uses an accessor shared with a compressed primitive. */
    @Test
    fun sharedAccessors() {
        val imported = session.create()
        Draco.importMesh(imported, fixture, ids)
        val plain = Draco.decompress(imported)
        val mesh = plain.meshes[0]
        val attributes = mesh.primitives[0].attributes
        mesh.primitives.add {
            it.mode = PrimitiveMode.POINTS
            it.attributes = attributes
        }
        val compressed = Draco.compress(plain, keepFallback = false)
        val points = compressed.meshes[0].primitives[1]
        assertFalse(points.json.has("extensions"))
        assertContentEquals(attributes!!.getValue("POSITION").readComponents(),
            points.attributes!!.getValue("POSITION").readComponents())
    }

    /** Retains the raw signed endpoint of a normalized attribute through native compression. */
    @Test
    fun normalizedIntegerAttributes() {
        val imported = session.create()
        Draco.importMesh(imported, fixture, ids)
        val plain = Draco.decompress(imported)
        val primitive = plain.meshes[0].primitives[0]
        val count = primitive.attributes!!.getValue("POSITION").count!!
        val buffer = plain.addBuffer(ByteArray(count * 4) { if (it % 4 == 0) -128 else 127 })
        val view = plain.bufferViews.add {
            it.buffer = buffer
            it.byteLength = count * 4
            it.byteStride = 4
        }
        val attribute = plain.accessors.add {
            it.bufferView = view
            it.count = count
            it.type = AccessorType.SCALAR
            it.componentType = ComponentType.BYTE
            it.normalized = true
        }
        primitive.attributes = primitive.attributes.orEmpty() + ("_SIGNED" to attribute)
        val restored = Draco.decompress(Draco.compress(plain, keepFallback = false))
        val signed = restored.meshes[0].primitives[0].attributes!!.getValue("_SIGNED")
        assertContentEquals(DoubleArray(count) { -128.0 }, signed.readRawComponents())
        assertContentEquals(DoubleArray(count) { -1.0 }, signed.readComponents())
    }

    /** Loads an external Draco buffer through the session and decodes only its declared view. */
    @Test
    fun compressedBufferOffset() {
        val document = session.create()
        val primitive = Draco.importMesh(document, fixture, ids).primitives[0]
        val viewIndex = primitive.extensions!!.path(DracoExtension.NAME).path("bufferView").intValue()
        val view = document.bufferViews[viewIndex]
        val bytes = ByteArray(12) + fixture + ByteArray(9)
        Files.write(directory.resolve("mesh.bin"), bytes)
        view.buffer = document.buffers.add {
            it.uri = "mesh.bin"
            it.byteLength = bytes.size
        }
        view.byteOffset = 12
        val path = Files.writeString(directory.resolve("external.gltf"), document.json.toString())
        val loaded = session.read(path)
        assertEquals(emptyList(), loaded.validate())
        val restored = Draco.decompress(loaded).meshes[0].primitives[0]
        assertContentEquals(primitive.indices!!.readComponents(), restored.indices!!.readComponents())
        assertContentEquals(
            primitive.attributes!!.getValue("POSITION").readComponents(),
            restored.attributes!!.getValue("POSITION").readComponents(),
        )
    }

    /** Reports bad Draco references and rejects unreadable bitstreams without modifying the source. */
    @Test
    fun invalidInput() {
        val document = session.create()
        val snapshot = document.json.deepCopy()
        assertFailsWith<IOException> { Draco.importMesh(document, byteArrayOf(1, 2, 3), ids) }
        assertEquals(snapshot, document.json)
        val mesh = Draco.importMesh(document, fixture, ids)
        mesh.primitives[0].extensions!!.withObjectProperty(DracoExtension.NAME).put("bufferView", 9000)
        assertTrue(document.validate().any { it.code == "INVALID_DRACO" })
        assertFailsWith<IOException> { Draco.decompress(document) }
    }
}
