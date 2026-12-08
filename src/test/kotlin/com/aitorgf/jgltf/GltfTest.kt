package com.aitorgf.jgltf

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Exercises file and stream I/O, resource resolution, and stream ownership. */
class GltfTest {
    @TempDir
    lateinit var directory: Path

    private val source = """
        {
          "asset":{"version":"2.0"},
          "scene":0, "scenes":[{"nodes":[0]}],
          "nodes":[{"name":"before","extras":{"tag":42}}],
          "buffers":[{"uri":"mesh%20data.bin","byteLength":3}],
          "bufferViews":[{"buffer":0,"byteLength":3}]
        }
    """.trimIndent()
    private val payload = byteArrayOf(1, 2, 3)

    /** Checks a document edit and buffer round trip while preserving ownership of caller streams. */
    @Test
    fun `stream round trip retains changes and resources without taking ownership`() {
        val input = TrackedInput(source.toByteArray())
        val resource = TrackedInput(payload)
        val document = Gltf.read(input) { uri ->
            assertEquals(URI("mesh%20data.bin"), uri)
            resource
        }
        assertFalse(input.closed)
        assertTrue(resource.closed)
        (document.json.path("nodes").path(0) as ObjectNode).put("name", "edited")

        val output = TrackedOutput()
        Gltf.write(document, output, GltfFormat.GLB)
        assertFalse(output.closed)
        assertFalse(output.flushed)
        val glb = output.toByteArray()
        assertContentEquals(payload + byteArrayOf(0), glb.takeLast(4).toByteArray())
        val binaryInput = TrackedInput(glb)
        val reopened = Gltf.read(binaryInput)
        assertFalse(binaryInput.closed)
        assertEquals("edited", reopened.json.at("/nodes/0/name").asText())
        assertEquals(42, reopened.json.at("/nodes/0/extras/tag").asInt())
        assertFalse(reopened.json.at("/buffers/0").has("uri"))
        assertEquals("mesh%20data.bin", document.json.at("/buffers/0/uri").asText())

        val json = ByteArrayOutputStream()
        Gltf.write(reopened, json, GltfFormat.GLTF)
        assertEquals(
            "data:application/octet-stream;base64,AQID",
            Gltf.read(TrackedInput(json.toByteArray())).json.at("/buffers/0/uri").asText(),
        )
        assertFailsWith<IOException> { Gltf.read(TrackedInput(glb.copyOf(glb.size - 1))) }
    }

    /** Checks relative resource resolution and format inference when using paths. */
    @Test
    fun `path resolves relative resources and infers GLB output`() {
        val input = directory.resolve("scene.gltf")
        Files.writeString(input, source)
        Files.write(directory.resolve("mesh data.bin"), payload)
        val output = directory.resolve("scene.GLB")

        Gltf.write(Gltf.read(input), output)

        assertEquals("glTF", String(Files.readAllBytes(output).copyOf(4), Charsets.US_ASCII))
        assertEquals("before", Gltf.read(output).json.at("/nodes/0/name").asText())
    }

    /** Checks that JSON with an embedded buffer longer than Jackson's default string limit can be read back. */
    @Test
    fun `embedded buffers longer than twenty million characters round trip`() {
        val bytes = ByteArray(16 * 1024 * 1024) { it.toByte() }
        val document = Gltf.create()
        document.addBuffer(bytes)
        val json = ByteArrayOutputStream()
        Gltf.write(document, json, GltfFormat.GLTF)

        assertTrue(json.size() > 20_000_000)
        assertContentEquals(bytes, Gltf.read(TrackedInput(json.toByteArray())).buffers[0].readBytes())
    }

    /** Checks the missing-resolver error and verifies that the input remains open. */
    @Test
    fun `missing resolver fails without closing the caller stream`() {
        val input = TrackedInput(source.toByteArray())
        val error = assertFailsWith<IOException> { Gltf.read(input) }
        assertTrue(error.message.orEmpty().contains("mesh%20data.bin"))
        assertFalse(input.closed)
    }
}
