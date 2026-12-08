package com.aitorgf.jgltf

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.animation.AnimationPath
import com.aitorgf.jgltf.model.buffer.BufferTarget
import com.aitorgf.jgltf.model.camera.CameraType
import com.fasterxml.jackson.databind.node.ArrayNode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Exercises the typed model, validation rules, and extension lifecycle. */
class TypedGltfTest {
    @TempDir
    lateinit var directory: Path

    /** Checks typed edits, sparse morph data, and animation references after saving both formats. */
    @Test
    fun `typed edits round trip through GLB streams and glTF paths`() {
        val document = Gltf.create()
        val data = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN).apply {
            floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f).forEach { putFloat(it) }
            put(1)
            position(40)
            putFloat(0.5f)
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(0.75f)
        }
        val buffer = document.addBuffer(data.array())
        val vertices = document.bufferViews.add {
            it.buffer = buffer
            it.byteLength = 36
            it.target = BufferTarget.ARRAY_BUFFER
        }
        val indexView = document.bufferViews.add { it.buffer = buffer; it.byteOffset = 36; it.byteLength = 1 }
        val valueView = document.bufferViews.add { it.buffer = buffer; it.byteOffset = 40; it.byteLength = 12 }
        val times = document.bufferViews.add { it.buffer = buffer; it.byteOffset = 52; it.byteLength = 4 }
        val outputs = document.bufferViews.add { it.buffer = buffer; it.byteOffset = 56; it.byteLength = 4 }

        val position = document.accessors.add {
            it.bufferView = vertices
            it.componentType = ComponentType.FLOAT
            it.count = 3
            it.type = AccessorType.VEC3
            it.min = listOf(0.0, 0.0, 0.0)
            it.max = listOf(1.0, 1.0, 0.0)
        }
        val displacement = document.accessors.add {
            it.componentType = ComponentType.FLOAT
            it.count = 3
            it.type = AccessorType.VEC3
            it.min = listOf(0.0, 0.0, 0.0)
            it.max = listOf(0.5, 0.0, 0.0)
            val sparse = it.editSparse()
            sparse.count = 1
            sparse.editIndices().apply {
                bufferView = indexView
                componentType = ComponentType.UNSIGNED_BYTE
            }
            sparse.editValues().bufferView = valueView
        }
        val input = document.accessors.add {
            it.bufferView = times
            it.componentType = ComponentType.FLOAT
            it.count = 1
            it.type = AccessorType.SCALAR
            it.min = listOf(0.0)
            it.max = listOf(0.0)
        }
        val output = document.accessors.add {
            it.bufferView = outputs
            it.componentType = ComponentType.FLOAT
            it.count = 1
            it.type = AccessorType.SCALAR
        }
        val material = document.materials.add {
            it.editPbrMetallicRoughness().baseColorFactor = listOf(0.4, 0.5, 0.6, 1.0)
        }
        val mesh = document.meshes.add {
            it.weights = listOf(0.0)
            it.primitives.add { primitive ->
                primitive.material = material
                primitive.attributes = mapOf("POSITION" to position)
                primitive.targets.add { target -> target.attributes = mapOf("POSITION" to displacement) }
            }
        }
        val camera = document.cameras.add {
            it.type = CameraType.perspective
            it.editPerspective().apply { yfov = 0.75; znear = 0.1 }
        }
        val node = document.nodes.add { it.name = "Triangle"; it.mesh = mesh; it.camera = camera }
        document.scene = document.scenes.add { it.nodes = listOf(node) }
        document.animations.add {
            val sampler = it.samplers.add { sampler -> sampler.input = input; sampler.output = output }
            it.channels.add { channel ->
                channel.sampler = sampler
                channel.editTarget().apply { this.node = node; path = AnimationPath.weights }
            }
        }
        assertEquals(emptyList(), document.validate())
        assertFailsWith<IllegalArgumentException> { node.mesh = Gltf.create().meshes.add() }
        assertEquals(mesh, node.mesh)

        val stream = ByteArrayOutputStream()
        Gltf.write(document, stream, GltfFormat.GLB)
        val reopened = Gltf.read(stream.toByteArray().inputStream())
        val reopenedNode = reopened.scene!!.nodes!!.single()
        reopenedNode.name = "Edited"
        val path = directory.resolve("animated.gltf")
        Gltf.write(reopened, path)
        val saved = Gltf.read(path)

        assertEquals("Edited", saved.nodes[0].name)
        assertEquals("Triangle", document.nodes[0].name)
        assertEquals(0.75, saved.nodes[0].camera?.perspective?.yfov)
        val primitive = saved.nodes[0].mesh!!.primitives[0]
        assertEquals(material.editPbrMetallicRoughness().baseColorFactor, primitive.material!!.pbrMetallicRoughness!!.baseColorFactor)
        assertContentEquals(
            doubleArrayOf(0.0, 0.0, 0.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0),
            primitive.targets[0].attributes.getValue("POSITION").readComponents(),
        )
        assertEquals(saved.accessors[3], saved.animations[0].channels[0].sampler!!.output)
        assertEquals(emptyList(), saved.validate())
    }

    /** Checks diagnostic pointers for bad references, cyclic hierarchy, and invalid binary ranges. */
    @Test
    fun `validation reports paths for invalid references ranges and cyclic nodes`() {
        val document = Gltf.read("""
            {
              "asset":{"version":"2.0"},
              "nodes":[{"children":[1],"mesh":2},{"children":[0]}],
              "scenes":[{"nodes":[0]}],
              "buffers":[{"uri":"data:application/octet-stream;base64,AAAAAA==","byteLength":4}],
              "bufferViews":[{"buffer":0,"byteLength":7}],
              "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}]
            }
        """.trimIndent().byteInputStream())
        val results = document.validate().associate { it.code to it.path }
        assertEquals("/nodes/0/mesh", results["INVALID_REFERENCE"])
        assertEquals("/nodes/0", results["NODE_CYCLE"])
        assertEquals("/scenes/0/nodes/0", results["SCENE_ROOT"])
        assertEquals("/bufferViews/0/byteLength", results["BUFFER_VIEW_RANGE"])
        assertEquals("/accessors/0/byteOffset", results["ACCESSOR_RANGE"])
    }

    /** Checks signed normalization and matrix padding when the final padding byte is absent. */
    @Test
    fun `read padded matrix without trailing padding and normalize signed components`() {
        val document = Gltf.create()
        val buffer = document.addBuffer(byteArrayOf(-128, 127, 0, 0, 0, 0, 127, 0, 127, 0, 0))
        val view = document.bufferViews.add { it.buffer = buffer; it.byteLength = 11 }
        val accessor = document.accessors.add {
            it.type = AccessorType.MAT3
            it.componentType = ComponentType.BYTE
            it.count = 1
            it.bufferView = view
            it.normalized = true
        }
        assertEquals(emptyList(), document.validate())
        assertContentEquals(doubleArrayOf(-1.0, 1.0, 0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0), accessor.readComponents())
    }

    /** Checks that validation and decoding reject duplicate sparse indices. */
    @Test
    fun `sparse indices must be strictly increasing and in bounds`() {
        val document = Gltf.create()
        val buffer = document.addBuffer(byteArrayOf(1, 1, 5, 6))
        val indices = document.bufferViews.add { it.buffer = buffer; it.byteLength = 2 }
        val values = document.bufferViews.add { it.buffer = buffer; it.byteOffset = 2; it.byteLength = 2 }
        val accessor = document.accessors.add {
            it.type = AccessorType.SCALAR
            it.componentType = ComponentType.UNSIGNED_BYTE
            it.count = 2
            val sparse = it.editSparse()
            sparse.count = 2
            sparse.editIndices().apply { bufferView = indices; componentType = ComponentType.UNSIGNED_BYTE }
            sparse.editValues().bufferView = values
        }
        val issue = document.validate().single()
        assertEquals("/accessors/0/sparse/indices", issue.path)
        assertEquals("SPARSE_INDICES", issue.code)
        assertFailsWith<IOException> { accessor.readComponents() }
    }

    /** Checks read, validation, and write hooks as well as serialization-copy isolation. */
    @Test
    fun `extension hooks run with document-local handlers and serialization copies`() {
        val name = "TEST_payload"
        val calls = mutableListOf<String>()
        val handler = RecordingExtensionHandler(name, calls)
        val session = Gltf.withExtensions(ExtensionRegistry().register(name, handler))
        val source = """
            {"asset":{"version":"2.0"},"extensionsUsed":["$name"],"extensionsRequired":["$name"],
             "nodes":[{"extensions":{"$name":{"value":7}},"extras":{"extensions":{"$name":{}}}}]}
        """.trimIndent()
        val document = session.read(source.byteInputStream())
        assertEquals("TEST", document.validate().single().code)
        val path = directory.resolve("extension.glb")
        session.write(document, path)
        val saved = Gltf.read(path)
        assertTrue(saved.nodes[0].extensions!!.path(name).path("serialized").booleanValue())
        assertNull(document.nodes[0].extensions!!.path(name).get("serialized"))
        assertEquals(listOf("read", "validate", "write"), calls)
        assertEquals("UNSUPPORTED_REQUIRED_EXTENSION", saved.validate().single().code)
        assertEquals(7, saved.nodes[0].extensions!!.path(name).path("value").intValue())
    }

    /** Checks that moving root objects preserves references from scenes, skins, and animations. */
    @Test
    fun `reordering top level objects remaps scene skin and animation references`() {
        val document = Gltf.create()
        val joint = document.nodes.add { it.name = "joint" }
        val parent = document.nodes.add { it.children = listOf(joint) }
        val unrelated = document.nodes.add { it.name = "unrelated" }
        val skin = document.skins.add { it.joints = listOf(joint); it.skeleton = parent }
        document.scene = document.scenes.add { it.nodes = listOf(parent, unrelated) }
        val channel = document.animations.add().channels.add()
        val target = channel.editTarget()
        target.node = joint
        target.path = AnimationPath.rotation

        document.nodes.move(0, 2)
        assertEquals(joint, document.nodes[2])
        assertEquals(listOf(parent, unrelated), document.scene!!.nodes)
        assertEquals(listOf(joint), parent.children)
        assertEquals(listOf(joint), skin.joints)
        assertEquals(parent, skin.skeleton)
        assertEquals(joint, target.node)
        assertEquals(2, document.json.at("/animations/0/channels/0/target/node").intValue())

        document.nodes.move(2, 0)
        assertEquals(joint, document.nodes[0])
        assertEquals(listOf(joint), parent.children)
        assertEquals(joint, target.node)
        assertEquals(emptyList(), document.validate().filter { it.code == "INVALID_REFERENCE" })
    }

    /** Checks that an opaque extension survives append and blocks potentially unsafe index changes. */
    @Test
    fun `opaque extension data survives append but blocks renumbering`() {
        val document = Gltf.read("""
            {"asset":{"version":"2.0"},"extensionsUsed":["TEST_link"],
             "extensions":{"TEST_link":{"node":1}},"nodes":[{"name":"first"},{"name":"second"}]}
        """.trimIndent().byteInputStream())
        document.nodes.add { it.name = "third" }
        assertFailsWith<IllegalArgumentException> { document.nodes.move(0, 1) }
        val stream = ByteArrayOutputStream()
        Gltf.write(document, stream, GltfFormat.GLTF)
        assertEquals(1, Gltf.read(stream.toByteArray().inputStream()).json.at("/extensions/TEST_link/node").intValue())

        (document.json.path("nodes") as ArrayNode).remove(0)
        assertEquals("/nodes", document.validate().single().path)
        assertFailsWith<IOException> { Gltf.write(document, ByteArrayOutputStream(), GltfFormat.GLTF) }
    }
}
