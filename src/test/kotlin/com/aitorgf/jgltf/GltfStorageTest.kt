package com.aitorgf.jgltf

import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.api.GltfSession
import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.importer.obj.ObjImporter
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.simplify.MeshSimplifier
import com.aitorgf.jgltf.simplify.SimplifyOptions
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Checks temporary binary ownership and I/O across the public glTF session API. */
class GltfStorageTest {
    @TempDir
    lateinit var directory: Path

    private val session = GltfSession(storage = GltfStorage.FILESYSTEM)

    /** Loads external data into an owned file, reads accessors across pages and saves a portable GLB. */
    @Test
    fun externalBufferAndGlbRoundTrip() {
        val bytes = ByteArray(150_000) { (it % 239).toByte() }
        val external = Files.write(directory.resolve("mesh.bin"), bytes)
        val input = Files.writeString(directory.resolve("mesh.gltf"), """
            {"asset":{"version":"2.0"},"buffers":[{"uri":"mesh.bin","byteLength":150000}],
             "bufferViews":[{"buffer":0,"byteOffset":65534,"byteLength":80000}],
             "accessors":[{"bufferView":0,"componentType":5123,"type":"SCALAR","count":40000}]}
        """.trimIndent())
        val glb = directory.resolve("mesh.glb")
        val doc = session.read(input)
        val copy = doc.use {
            val payload = assertNotNull(it.bufferPayload(it.buffers[0]))
            assertTrue(Files.isRegularFile(assertNotNull(payload.file)))
            val values = it.accessors[0].readComponents()
            for (index in listOf(0, 32767, 32768, 39999)) {
                val offset = 65534 + index * 2
                assertEquals((bytes[offset].toInt() and 255) + ((bytes[offset + 1].toInt() and 255) shl 8), values[index].toInt())
            }
            Files.delete(external)
            session.write(it, glb)
            it.copy()
        }
        assertFailsWith<IllegalStateException> { doc.buffers[0].readBytes() }
        copy.use { assertContentEquals(bytes, it.buffers[0].readBytes()) }
        session.read(glb).use { loaded ->
            assertNotNull(loaded.binaryBuffer?.file)
            assertContentEquals(bytes, loaded.buffers[0].readBytes())
            assertEquals(emptyList(), loaded.validate())
        }
    }

    /** Removes inline payloads from live metadata, embeds them again on save and cleans up on close. */
    @Test
    fun inlineDataAndCleanup() {
        val json = """{"asset":{"version":"2.0"},"buffers":[{"byteLength":4,"uri":"data:application/octet-stream;base64,AQIDBA=="}],
           "images":[{"uri":"data:image/png;base64,iVBORw0KGgo="}]}"""
        val document = session.read(json.byteInputStream())
        val files = document.use {
            assertFalse("base64" in it.json.toString())
            assertEquals(2, it.store.resources.size)
            val added = it.addBuffer(byteArrayOf(5, 6, 7).inputStream())
            assertContentEquals(byteArrayOf(6, 7), added.readBytes(1, 2))
            val output = ByteArrayOutputStream()
            session.write(it, output, GltfFormat.GLTF)
            assertFalse("urn:jgltf" in output.toString())
            GltfSession().read(output.toByteArray().inputStream()).use { reopened ->
                assertEquals(GltfStorage.MEMORY, reopened.storage)
                assertContentEquals(byteArrayOf(1, 2, 3, 4), reopened.buffers[0].readBytes())
                assertContentEquals(it.images[0].readBytes(), reopened.images[0].readBytes())
            }
            it.store.resources.values.map { payload -> assertNotNull(payload.file) }
        }
        assertTrue(files.all { !Files.exists(it) && !Files.exists(it.parent) })
        document.close()
    }

    /** Round-trips legacy GLB storage and migrates it without depending on the source's lifetime. */
    @Test
    fun legacyGlbAndMigration() {
        val file = directory.resolve("legacy.glb")
        val bytes = byteArrayOf(4, 3, 2, 1)
        session.create(GltfVersion.V1_0).use { document ->
            val legacy = document.v1!!
            legacy.buffers.add("geometry").put("type", "arraybuffer")
            legacy.setBuffer("geometry", bytes)
            session.write(document, file)
        }
        val migrated = session.read(file).use { document ->
            assertNotNull(document.binaryBuffer?.file)
            assertContentEquals(bytes, document.v1!!.readBuffer("binary_glTF"))
            session.migrate(document).document
        }
        migrated.use {
            assertEquals(GltfStorage.FILESYSTEM, it.storage)
            assertContentEquals(bytes, it.buffers[0].readBytes())
        }
    }

    /** Keeps OBJ import and simplifier output on disk and closes each document independently. */
    @Test
    fun objImportAndSimplification() {
        val obj = """
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            f 1 2 3
            f 1 3 4
        """.trimIndent()
        val simplified = ObjImporter(session = session).read(obj.byteInputStream()).document.use { imported ->
            assertNotNull(imported.binaryBuffer?.file)
            MeshSimplifier(SimplifyOptions(targetTriangles = 1)).simplify(imported).document
        }
        simplified.use {
            assertNotNull(it.binaryBuffer?.file)
            assertEquals(emptyList(), it.validate())
            assertEquals(3, it.meshes[0].primitives[0].indices!!.readComponents().size)
        }
    }
}
