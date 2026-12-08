package com.aitorgf.jgltf

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.extensions.ExtensionContext
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.model.GltfVersion
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Exercises native glTF 1.0 editing and independent GLB 1 input and output checks. */
class Gltf1Test {
    @TempDir
    lateinit var dir: Path

    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==",
    )

    /** Checks named references, external ownership, binary packing, and saving back to glTF 1.0 JSON. */
    @Test
    fun `native gltf and glb preserve gltf 1 objects and resources`() {
        val source = TrackedInput("""
            {
              "asset":{"version":"1.0","premultipliedAlpha":true},
              "scene":"main","scenes":{"main":{"nodes":["my/node"]}},
              "nodes":{"my/node":{"name":"original","extras":{"tag":7}}},
              "buffers":{"left":{"uri":"left.bin","byteLength":3},"right":{"uri":"right.bin","byteLength":3}},
              "bufferViews":{"view":{"buffer":"right","byteOffset":1,"byteLength":2}},
              "images":{"diffuse":{"uri":"diffuse.png"}},
              "shaders":{"vertex":{"type":35633,"uri":"vertex.glsl"},"fragment":{"type":35632,"uri":"vertex.glsl"}},
              "programs":{"program":{"vertexShader":"vertex","fragmentShader":"fragment"}},
              "techniques":{"technique":{"program":"program","states":{"enable":[2929]}}},
              "materials":{"material":{"technique":"technique","values":{"color":[1,0,0,1]}}}
            }
        """.trimIndent().toByteArray())
        val resources = mapOf(
            "left.bin" to byteArrayOf(1, 2, 3),
            "right.bin" to byteArrayOf(4, 5, 6),
            "diffuse.png" to png,
            "vertex.glsl" to "void main() {}".toByteArray(),
        ).mapValues { (_, bytes) -> TrackedInput(bytes) }
        val document = Gltf.read(source) { uri -> resources.getValue(uri.toString()) }
        assertFalse(source.closed)
        assertTrue(resources.values.all { it.closed })
        assertEquals(GltfVersion.V1_0, document.version)
        assertTrue(document.validate().isEmpty())
        val legacy = assertNotNull(document.v1)
        legacy.nodes["my/node"]!!.put("name", "edited")
        legacy.setShader("vertex", "void main() { /* edited */ }")

        val output = TrackedOutput()
        Gltf.write(document, output, GltfFormat.GLB)
        assertFalse(output.closed)
        assertFalse(output.flushed)
        val bytes = output.toByteArray()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546c67, header.int)
        assertEquals(1, header.int)
        assertEquals(bytes.size, header.int)
        val contentLength = header.int
        assertEquals(0, contentLength % 4)
        assertEquals(0, header.int)
        assertContentEquals(byteArrayOf(1, 2, 3, 0, 4, 5, 6), bytes.copyOfRange(20 + contentLength, 27 + contentLength))

        val glbStream = TrackedInput(bytes + byteArrayOf(99))
        val glb = Gltf.read(glbStream)
        assertEquals(99, glbStream.read())
        assertFalse(glbStream.closed)
        assertEquals("binary_glTF", glb.json.at("/bufferViews/view/buffer").textValue())
        assertEquals(5, glb.json.at("/bufferViews/view/byteOffset").intValue())
        assertEquals(1, glb.json.at("/images/diffuse/extensions/KHR_binary_glTF/width").intValue())
        val binaryLegacy = assertNotNull(glb.v1)
        assertContentEquals(png, binaryLegacy.readImage("diffuse"))
        assertContentEquals(byteArrayOf(5, 6), binaryLegacy.readBufferView("view"))

        val jsonPath = dir.resolve("saved.gltf")
        Gltf.write(glb, jsonPath)
        val saved = Gltf.read(jsonPath)
        val savedLegacy = assertNotNull(saved.v1)
        assertEquals("1.0", saved.asset?.version)
        assertEquals("main", savedLegacy.sceneId)
        assertEquals("edited", savedLegacy.nodes["my/node"]?.path("name")?.textValue())
        assertEquals(7, savedLegacy.nodes["my/node"]?.path("extras")?.path("tag")?.intValue())
        assertEquals(document.json.get("techniques"), saved.json.get("techniques"))
        assertEquals(document.json.get("materials"), saved.json.get("materials"))
        assertEquals("void main() { /* edited */ }", savedLegacy.readShader("vertex"))
        assertContentEquals(png, savedLegacy.readImage("diffuse"))
        assertFalse(saved.json.has("extensionsUsed"))
        assertTrue(saved.validate().isEmpty())
    }

    /** Reads a manually assembled legacy GLB header, including the numeric version used by early exporters. */
    @Test
    fun `read legacy glb header from path and replace its binary buffer`() {
        val text = """
            {"asset":{"version":1},"extensionsUsed":["KHR_binary_glTF"],
             "buffers":{"binary_glTF":{"uri":"data:,","byteLength":4}},
             "bufferViews":{"src":{"buffer":"binary_glTF","byteOffset":1,"byteLength":3}},
             "shaders":{"one":{"type":35633,"uri":"data:,","extensions":{"KHR_binary_glTF":{"bufferView":"src"}}}}}
        """.trimIndent()
        val content = text.padEnd((text.length + 3) and -4).toByteArray()
        val header = ByteBuffer.allocate(20 + content.size + 4).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x46546c67).putInt(1).putInt(header.capacity()).putInt(content.size).putInt(0)
        val bytes = header.put(content).put("xabc".toByteArray()).array()
        val path = Files.write(dir.resolve("input.glb"), bytes)
        val document = Gltf.read(path)
        val legacy = assertNotNull(document.v1)
        assertEquals("abc", legacy.readShader("one"))
        legacy.setBuffer("binary_glTF", "ydef".toByteArray())
        val saved = dir.resolve("saved.glb")
        Gltf.write(document, saved)
        assertEquals("def", Gltf.read(saved).v1!!.readShader("one"))
        assertFailsWith<IOException> { Gltf.read(bytes.copyOf(bytes.size - 1).inputStream()) }

        val badFormat = bytes.copyOf().apply { this[16] = 1 }
        assertFailsWith<IOException> { Gltf.read(badFormat.inputStream()) }
        document.asset!!.version = "2.0"
        assertFailsWith<IOException> { Gltf.write(document, ByteArrayOutputStream(), GltfFormat.GLTF) }
    }

    /** Checks version-specific handlers and retention of an opaque extension's named buffer reference. */
    @Test
    fun `legacy extension references retain named buffers during GLB packing`() {
        val registry = ExtensionRegistry().register("TEST_version", LegacyProbeHandler(), "1.0")
        val session = Gltf.withExtensions(registry)
        val document = session.read("""
            {"asset":{"version":"1.0"},"extensionsUsed":["VENDOR_test","TEST_version"],
             "extensions":{"VENDOR_test":{"privateBuffer":"geo"},"TEST_version":{}},
             "buffers":{"geo":{"uri":"data:application/octet-stream;base64,AQIDBA==","byteLength":4}},
             "meshes":{"mesh":{"primitives":[{"attributes":{}}]}}}
        """.trimIndent().byteInputStream())
        assertTrue(document.json.at("/extensions/TEST_version/invoked").booleanValue())
        val output = ByteArrayOutputStream()
        Gltf.write(document, output, GltfFormat.GLB)
        val reopened = Gltf.read(output.toByteArray().inputStream())
        assertContentEquals(byteArrayOf(1, 2, 3, 4), reopened.v1!!.readBuffer("geo"))
        assertEquals("geo", reopened.json.at("/extensions/VENDOR_test/privateBuffer").textValue())
    }

    /** Checks named editing on a newly created version 1 document. */
    @Test
    fun `create a native version one document`() {
        val document = Gltf.create(GltfVersion.V1_0)
        val legacy = assertNotNull(document.v1)
        legacy.scenes.add("initial")
        legacy.sceneId = "initial"
        val output = ByteArrayOutputStream()
        Gltf.write(document, output, GltfFormat.GLB)
        assertEquals("initial", Gltf.read(output.toByteArray().inputStream()).v1?.sceneId)
    }
}
