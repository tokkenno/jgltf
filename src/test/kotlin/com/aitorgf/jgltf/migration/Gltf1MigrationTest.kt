package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.validation.Severity
import com.fasterxml.jackson.databind.JsonNode
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Checks the glTF 1.0 to 2.0 migration of structure, binary data, materials and diagnostics. */
class Gltf1MigrationTest {
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg==",
    )

    /** Checks that dictionaries become arrays, IDs become names and references become indices. */
    @Test
    fun `dictionaries become arrays and ids become names and indices`() {
        val source = read("""
            {
              "asset":{"version":"1.0","profile":{"api":"WebGL","version":"1.0.3"}},
              "scene":"main","scenes":{"other":{"nodes":[]},"main":{"nodes":["root"]}},
              "nodes":{"root":{"children":["leaf"],"translation":[1,2,3]},"leaf":{"name":"Leaf","camera":"eye"}},
              "cameras":{"eye":{"type":"perspective","perspective":{"aspectRatio":0,"yfov":0,"znear":0.1}}},
              "samplers":{"s":{"magFilter":9729}},
              "images":{"picture":{"uri":"${dataUri("image/png", png)}"}},
              "textures":{"t":{"sampler":"s","source":"picture","format":6407}}
            }
        """)
        val sourceText = source.json.toString()
        val result = Gltf.migrate(source)
        val json = result.document.json

        assertEquals(sourceText, source.json.toString())
        assertEquals(GltfVersion.V2_0, result.document.version)
        assertEquals("2.0", json.at("/asset/version").textValue())
        assertFalse(json.path("asset").has("profile"))
        assertEquals(1, json.path("scene").intValue())
        assertEquals(listOf("other", "main"), json.path("scenes").map { it.path("name").textValue() })
        assertEquals(0, json.at("/scenes/1/nodes/0").intValue())
        assertEquals(listOf("root", "Leaf"), json.path("nodes").map { it.path("name").textValue() })
        assertEquals(1, json.at("/nodes/0/children/0").intValue())
        assertEquals(0, json.at("/nodes/1/camera").intValue())
        assertFalse(json.at("/cameras/0/perspective").has("aspectRatio"))
        assertEquals(1.0, json.at("/cameras/0/perspective/yfov").doubleValue())
        assertEquals(0, json.at("/textures/0/sampler").intValue())
        assertEquals(0, json.at("/textures/0/source").intValue())
        assertFalse(json.at("/textures/0").has("format"))
        assertEquals(
            setOf("CAMERA_RANGE", "TEXTURE_FORMAT_DROPPED"),
            result.diagnostics.map { it.code }.toSet(),
        )
        assertEquals("/textures/t/format", result.diagnostics.single { it.code == "TEXTURE_FORMAT_DROPPED" }.path)
        assertEquals(emptyList(), result.document.validate())
        assertContentEquals(png, result.document.images[0].readBytes())
    }

    /** Checks strides moved to split views, completed view lengths, computed bounds and renamed semantics. */
    @Test
    fun `strides move to buffer views and required bounds are computed`() {
        val positions = floats(0f, 0f, 0f, 1f, 2f, 3f, -1f, 5f, 0f)
        val uvs = floats(0f, 0f, 1f, 0f, 0f, 1f)
        val buffer = positions + uvs
        val source = read("""
            {
              "asset":{"version":"1.0"},
              "buffers":{"data":{"uri":"${dataUri("application/octet-stream", buffer)}","byteLength":${buffer.size}}},
              "bufferViews":{"vertices":{"buffer":"data","byteOffset":0,"target":34962}},
              "accessors":{
                "position":{"bufferView":"vertices","byteOffset":0,"byteStride":0,"componentType":5126,"count":3,"type":"VEC3"},
                "uv":{"bufferView":"vertices","byteOffset":36,"byteStride":8,"componentType":5126,"count":3,"type":"VEC2"}
              },
              "meshes":{"mesh":{"primitives":[{"attributes":{"POSITION":"position","TEXCOORD":"uv"},"primitive":4}]}}
            }
        """)
        val result = Gltf.migrate(source)
        val json = result.document.json

        assertEquals(emptyList(), result.diagnostics)
        assertEquals(2, json.path("bufferViews").size())
        assertEquals(listOf(0, 36), json.path("bufferViews").map { it.path("byteOffset").intValue() })
        assertEquals(listOf(36, 24), json.path("bufferViews").map { it.path("byteLength").intValue() })
        assertEquals(listOf(12, 8), json.path("bufferViews").map { it.path("byteStride").intValue() })
        assertEquals(listOf(0, 0), json.path("accessors").map { it.path("byteOffset").intValue() })
        assertEquals(listOf(-1.0, 0.0, 0.0), json.at("/accessors/0/min").map(JsonNode::doubleValue))
        assertEquals(listOf(1.0, 5.0, 3.0), json.at("/accessors/0/max").map(JsonNode::doubleValue))
        assertEquals(setOf("POSITION", "TEXCOORD_0"), json.at("/meshes/0/primitives/0/attributes").fieldNames().asSequence().toSet())
        assertEquals(4, json.at("/meshes/0/primitives/0/mode").intValue())
        assertEquals(emptyList(), result.document.validate())
        assertContentEquals(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 0.0, 1.0), result.document.accessors[1].readComponents())
    }

    /** Checks that a GLB 1 body becomes buffer 0 and that binary images reference their buffer views. */
    @Test
    fun `glb 1 bodies become the bin chunk and binary images use buffer views`() {
        val legacy = read("""
            {
              "asset":{"version":"1.0"},
              "images":{"picture":{"uri":"${dataUri("image/png", png)}"}},
              "buffers":{"extra":{"uri":"${dataUri("application/octet-stream", byteArrayOf(9, 8, 7, 6))}","byteLength":4}}
            }
        """)
        val glb = ByteArrayOutputStream().also { Gltf.write(legacy, it, GltfFormat.GLB) }.toByteArray()
        val source = Gltf.read(glb.inputStream())
        val result = Gltf.migrate(source)
        val json = result.document.json

        assertEquals(emptyList(), result.diagnostics)
        assertFalse(json.at("/buffers/0").has("uri"))
        assertEquals("binary_glTF", json.at("/buffers/0/name").textValue())
        assertEquals("image/png", json.at("/images/0/mimeType").textValue())
        assertFalse(json.at("/images/0").has("uri"))
        assertNull(json.get("extensionsUsed"))
        assertContentEquals(png, result.document.images[0].readBytes())
        assertEquals(emptyList(), result.document.validate())

        val written = ByteArrayOutputStream().also { Gltf.write(result.document, it, GltfFormat.GLB) }.toByteArray()
        val reread = Gltf.read(written.inputStream())
        assertEquals(GltfVersion.V2_0, reread.version)
        assertContentEquals(png, reread.images[0].readBytes())
    }

    /** Checks multi-mesh nodes, joint names, skeletons, bind shape matrices, joint types and animations. */
    @Test
    fun `nodes skins and animations use node indices`() {
        val joints = floats(0f, 1f, 0f, 0f)
        val weights = floats(0.5f, 0.5f, 0f, 0f)
        val position = floats(1f, 2f, 3f)
        val inverseBind = floats(*identity(), *identity())
        val times = floats(0f, 2f)
        val translations = floats(0f, 0f, 0f, 1f, 1f, 1f)
        val chunks = listOf(position, joints, weights, inverseBind, times, translations)
        val offsets = chunks.runningFold(0) { offset, chunk -> offset + chunk.size }
        val buffer = chunks.reduce(ByteArray::plus)
        val source = read("""
            {
              "asset":{"version":"1.0"},
              "buffers":{"data":{"uri":"${dataUri("application/octet-stream", buffer)}","byteLength":${buffer.size}}},
              "bufferViews":{
                "position":{"buffer":"data","byteOffset":${offsets[0]},"byteLength":12},
                "joints":{"buffer":"data","byteOffset":${offsets[1]},"byteLength":16},
                "weights":{"buffer":"data","byteOffset":${offsets[2]},"byteLength":16},
                "ibm":{"buffer":"data","byteOffset":${offsets[3]},"byteLength":128},
                "times":{"buffer":"data","byteOffset":${offsets[4]},"byteLength":8},
                "translations":{"buffer":"data","byteOffset":${offsets[5]},"byteLength":24}
              },
              "accessors":{
                "position":{"bufferView":"position","componentType":5126,"count":1,"type":"VEC3"},
                "joints":{"bufferView":"joints","componentType":5126,"count":1,"type":"VEC4"},
                "weights":{"bufferView":"weights","componentType":5126,"count":1,"type":"VEC4"},
                "ibm":{"bufferView":"ibm","componentType":5126,"count":2,"type":"MAT4"},
                "times":{"bufferView":"times","componentType":5126,"count":2,"type":"SCALAR"},
                "translations":{"bufferView":"translations","componentType":5126,"count":2,"type":"VEC3"}
              },
              "meshes":{
                "a":{"primitives":[{"attributes":{"POSITION":"position","JOINT":"joints","WEIGHT":"weights"}}]},
                "b":{"primitives":[{"attributes":{"POSITION":"position","JOINT":"joints","WEIGHT":"weights"}}]}
              },
              "skins":{"skin":{"jointNames":["hip","knee"],"inverseBindMatrices":"ibm",
                "bindShapeMatrix":[1,0,0,0, 0,1,0,0, 0,0,1,0, 5,0,0,1]}},
              "nodes":{
                "body":{"meshes":["a","b"],"skin":"skin","skeletons":["hipNode"]},
                "hipNode":{"jointName":"hip","children":["kneeNode"]},
                "kneeNode":{"jointName":"knee"}
              },
              "animations":{"walk":{
                "parameters":{"TIME":"times","translation":"translations"},
                "samplers":{"move":{"input":"TIME","output":"translation","interpolation":"LINEAR"}},
                "channels":[{"sampler":"move","target":{"id":"kneeNode","path":"translation"}}]
              }},
              "scene":"s","scenes":{"s":{"nodes":["body","hipNode"]}}
            }
        """)
        val result = Gltf.migrate(source)
        val document = result.document
        val json = document.json

        assertEquals(emptyList(), result.diagnostics)
        assertEquals(4, json.path("nodes").size())
        assertEquals(0, json.at("/nodes/0/mesh").intValue())
        assertEquals(3, json.at("/nodes/0/children/0").intValue())
        assertEquals(1, json.at("/nodes/3/mesh").intValue())
        assertEquals(0, json.at("/nodes/3/skin").intValue())
        assertFalse(json.at("/nodes/1").has("jointName"))
        assertEquals(listOf(1, 2), json.at("/skins/0/joints").map(JsonNode::intValue))
        assertEquals(1, json.at("/skins/0/skeleton").intValue())
        assertFalse(json.at("/skins/0").has("bindShapeMatrix"))
        val attributes = json.at("/meshes/0/primitives/0/attributes")
        assertEquals(setOf("POSITION", "JOINTS_0", "WEIGHTS_0"), attributes.fieldNames().asSequence().toSet())
        val jointAccessor = document.accessors[attributes.path("JOINTS_0").intValue()]
        assertEquals(5123, jointAccessor.json.path("componentType").intValue())
        assertContentEquals(doubleArrayOf(0.0, 1.0, 0.0, 0.0), jointAccessor.readComponents())
        val inverse = document.accessors[json.at("/skins/0/inverseBindMatrices").intValue()].readComponents()
        assertEquals(32, inverse.size)
        assertEquals(5.0, inverse[12])
        assertEquals(5.0, inverse[28])
        assertEquals(0, json.at("/animations/0/samplers/0/input").intValue().let { it - 4 })
        assertEquals(5, json.at("/animations/0/samplers/0/output").intValue())
        assertEquals(0, json.at("/animations/0/channels/0/sampler").intValue())
        assertEquals(2, json.at("/animations/0/channels/0/target/node").intValue())
        assertEquals(listOf(0.0), json.at("/accessors/4/min").map(JsonNode::doubleValue))
        assertEquals(listOf(2.0), json.at("/accessors/4/max").map(JsonNode::doubleValue))
        assertEquals(emptyList(), document.validate())
    }

    /** Checks the conversion of common materials and technique values to metallic-roughness. */
    @Test
    fun `materials are approximated with metallic roughness`() {
        val source = read("""
            {
              "asset":{"version":"1.0"},
              "extensionsUsed":["KHR_materials_common"],
              "images":{"picture":{"uri":"${dataUri("image/png", png)}"}},
              "textures":{"tex":{"source":"picture","sampler":"s"}},
              "samplers":{"s":{}},
              "techniques":{"blend":{"parameters":{"u_diffuse":{"type":35666,"value":[1,1,1,1]}},
                "states":{"enable":[3042,2929]}}},
              "materials":{
                "shaded":{"technique":"blend","values":{"u_diffuse":[0.5,0.5,0.5,0.25],"u_shininess":10}},
                "textured":{"technique":"blend","values":{"diffuse":"tex","transparency":0.5}},
                "flat":{"extensions":{"KHR_materials_common":{"technique":"CONSTANT","doubleSided":true,
                  "values":{"emission":[1,0,0,1]}}}},
                "lit":{"extensions":{"KHR_materials_common":{"technique":"BLINN","transparent":true,
                  "values":{"diffuse":"tex","emission":[0.5,0.5,0.5,1],"transparency":0.5}}}}
              }
            }
        """)
        val result = Gltf.migrate(source)
        val materials = result.document.json.path("materials")
        val shaded = materials[0]
        val linearHalf = 0.21404114048223255

        assertEquals("BLEND", shaded.path("alphaMode").textValue())
        assertTrue(shaded.path("doubleSided").booleanValue())
        assertEquals(0.0, shaded.at("/pbrMetallicRoughness/metallicFactor").doubleValue())
        assertEquals(1.0, shaded.at("/pbrMetallicRoughness/roughnessFactor").doubleValue())
        assertClose(listOf(linearHalf, linearHalf, linearHalf, 0.25), shaded.at("/pbrMetallicRoughness/baseColorFactor"))
        assertEquals(0, materials[1].at("/pbrMetallicRoughness/baseColorTexture/index").intValue())
        assertClose(listOf(1.0, 1.0, 1.0, 0.5), materials[1].at("/pbrMetallicRoughness/baseColorFactor"))
        assertTrue(materials[2].at("/extensions/KHR_materials_unlit").isObject)
        assertTrue(materials[2].path("doubleSided").booleanValue())
        assertClose(listOf(1.0, 0.0, 0.0, 1.0), materials[2].at("/pbrMetallicRoughness/baseColorFactor"))
        assertEquals(0, materials[3].at("/pbrMetallicRoughness/baseColorTexture/index").intValue())
        assertClose(listOf(linearHalf, linearHalf, linearHalf), materials[3].path("emissiveFactor"))
        assertEquals("BLEND", materials[3].path("alphaMode").textValue())
        assertEquals(listOf("KHR_materials_unlit"), result.document.json.path("extensionsUsed").map(JsonNode::textValue))
        assertFalse(result.document.json.has("techniques"))

        val approximated = result.diagnostics.single { it.code == "MATERIAL_APPROXIMATED" }
        assertEquals("/materials/shaded/values", approximated.path)
        assertTrue("u_shininess" in approximated.message)
        assertEquals("/techniques", result.diagnostics.single { it.code == "LEGACY_SHADING_DROPPED" }.path)
        assertEquals(emptyList(), result.document.validate())
    }

    /** Checks that unknown references, unknown extensions and dropped properties are reported. */
    @Test
    fun `losses are reported with source paths`() {
        val source = read("""
            {
              "asset":{"version":"1.0","premultipliedAlpha":true},
              "extensionsUsed":["EXT_custom"],
              "nodes":{"a/b":{"children":["missing"],"extensions":{"EXT_custom":{"node":"a/b"}},"legacy":1}},
              "scenes":{"s":{"nodes":["a/b"]}}
            }
        """)
        val result = Gltf.migrate(source)
        val byCode = result.diagnostics.associateBy { it.code }

        assertEquals(Severity.ERROR, byCode.getValue("INVALID_REFERENCE").severity)
        assertEquals("/nodes/a~1b/children/0", byCode.getValue("INVALID_REFERENCE").path)
        assertEquals("/nodes/a~1b/extensions/EXT_custom", byCode.getValue("EXTENSION_DROPPED").path)
        assertEquals("/nodes/a~1b/legacy", byCode.getValue("PROPERTY_DROPPED").path)
        assertEquals("/asset/premultipliedAlpha", byCode.getValue("PREMULTIPLIED_ALPHA").path)
        assertFalse(result.document.json.at("/nodes/0").has("children"))
        assertFalse(result.document.json.at("/nodes/0").has("extensions"))
        assertFalse(result.document.json.has("extensionsUsed"))
    }

    /** Checks that only glTF 1.0 documents are accepted. */
    @Test
    fun `glTF 2 documents are rejected`() {
        assertFailsWith<IllegalArgumentException> { Gltf.migrate(Gltf.create()) }
    }

    /** Reads a glTF 1.0 document from JSON text. */
    private fun read(json: String): GltfDocument = Gltf.read(json.trimIndent().byteInputStream())

    /** Encodes bytes as a base64 data URI with the given media type. */
    private fun dataUri(mime: String, bytes: ByteArray): String =
        "data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}"

    /** Encodes floats in little-endian order. */
    private fun floats(vararg values: Float): ByteArray =
        ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { values.forEach(::putFloat) }.array()

    /** Returns a column-major 4×4 identity matrix. */
    private fun identity(): FloatArray = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    /** Asserts that a JSON number array matches the expected values within a small tolerance. */
    private fun assertClose(expected: List<Double>, actual: JsonNode) {
        assertEquals(expected.size, actual.size(), "Size of $actual")
        expected.forEachIndexed { i, value -> assertTrue(abs(value - actual[i].doubleValue()) < 1e-6, "Component $i of $actual") }
    }
}
