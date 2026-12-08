package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.model.mesh.Primitive
import com.aitorgf.jgltf.validation.Severity
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Checks mesh simplification on synthetic meshes whose correct result is known. */
class MeshSimplifierTest {
    /** Checks that a flat grid with a linear texture mapping keeps its plane, outline and mapping. */
    @Test
    fun `flat grid keeps its plane outline and texture mapping`() {
        val source = TestDocuments.document(listOf(listOf(TestDocuments.grid(10))))
        val before = source.json.toString()
        val result = MeshSimplifier().simplify(source)

        assertEquals(before, source.json.toString())
        val stats = result.meshes.single()
        assertEquals(200, stats.trianglesBefore)
        assertEquals(100, stats.trianglesAfter)
        assertTrue(stats.maxError < 1e-9)
        val primitive = result.document.meshes[0].primitives[0]
        val positions = primitive.attributes!!.getValue("POSITION").readComponents()
        val uvs = primitive.attributes!!.getValue("TEXCOORD_0").readComponents()
        for (v in 0 until positions.size / 3) {
            assertEquals(0.0, positions[v * 3 + 2], 1e-6)
            assertEquals(positions[v * 3], uvs[v * 2], 1e-5)
            assertEquals(positions[v * 3 + 1], uvs[v * 2 + 1], 1e-5)
        }
        for (corner in listOf(0.0 to 0.0, 1.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0)) {
            assertTrue((0 until positions.size / 3).any { abs(positions[it * 3] - corner.first) < 1e-6 && abs(positions[it * 3 + 1] - corner.second) < 1e-6 })
        }
        assertEquals(emptyList(), result.document.validate())
    }

    /** Checks that no triangle mixes the two texture islands of a grid with a seam. */
    @Test
    fun `texture seams keep their islands`() {
        val source = TestDocuments.document(listOf(listOf(TestDocuments.grid(12, seamColumn = 6, uOffset = 10f))))
        val result = MeshSimplifier(SimplifyOptions(ratio = 0.3)).simplify(source)
        val primitive = result.document.meshes[0].primitives[0]
        val positions = primitive.attributes!!.getValue("POSITION").readComponents()
        val uvs = primitive.attributes!!.getValue("TEXCOORD_0").readComponents()
        val indices = primitive.indices!!.readComponents()
        assertNearTarget(86, result.meshes.single().trianglesAfter)
        for (t in 0 until indices.size / 3) {
            val islands = (0 until 3).map { uvs[indices[t * 3 + it].toInt() * 2] >= 5 }.toSet()
            assertEquals(1, islands.size, "Triangle $t mixes texture islands")
        }
        for (v in 0 until positions.size / 3) {
            val u = uvs[v * 2]
            assertEquals(positions[v * 3], if (u >= 5) u - 10 else u, 1e-4)
        }
    }

    /** Checks that two primitives sharing a border are simplified together without opening it. */
    @Test
    fun `material borders do not open`() {
        val grid = TestDocuments.grid(10)
        val indices = grid.indices!!
        val left = (0 until indices.size / 3).filter { (it / 2) / 10 < 5 }
        val right = (0 until indices.size / 3).filter { (it / 2) / 10 >= 5 }
        /** Returns the triangles of [triangles] as a separate primitive. */
        fun part(triangles: List<Int>) = grid.copy(indices = triangles.flatMap { t -> (0 until 3).map { indices[t * 3 + it] } }.toIntArray())
        val source = TestDocuments.document(listOf(listOf(part(left), part(right))))
        val result = MeshSimplifier(SimplifyOptions(ratio = 0.25)).simplify(source)
        val edges = HashMap<Pair<List<Double>, List<Double>>, Int>()
        for (primitive in result.document.meshes[0].primitives) {
            val positions = primitive.attributes!!.getValue("POSITION").readComponents()
            val triangles = primitive.indices!!.readComponents()
            assertTrue(triangles.isNotEmpty())
            for (t in 0 until triangles.size / 3) for (k in 0 until 3) {
                val a = triangles[t * 3 + k].toInt()
                val b = triangles[t * 3 + (k + 1) % 3].toInt()
                val pa = (0 until 3).map { positions[a * 3 + it] }
                val pb = (0 until 3).map { positions[b * 3 + it] }
                val key = if (pa.toString() < pb.toString()) pa to pb else pb to pa
                edges[key] = (edges[key] ?: 0) + 1
            }
        }
        /** Returns whether a point lies on the outline of the unit square. */
        fun outline(p: List<Double>) = p.take(2).any { abs(it) < 1e-6 || abs(it - 1) < 1e-6 }
        for ((edge, count) in edges) if (count == 1) assertTrue(outline(edge.first) && outline(edge.second), "Open edge $edge")
        assertNearTarget(50, result.meshes.single().trianglesAfter)
    }

    /** Checks normals, constant colors, morph targets and component types after simplifying a sphere. */
    @Test
    fun `attributes keep their meaning and types`() {
        val sphere = TestDocuments.sphere(12, 24)
        val count = sphere.positions.size / 3
        val colored = sphere.copy(
            attributes = sphere.attributes + ("COLOR_0" to ("VEC4" to FloatArray(count * 4) { if (it % 4 == 3) 1f else 0.5f })),
            targets = listOf(mapOf("POSITION" to ("VEC3" to FloatArray(count * 3) { sphere.positions[it] * 0.1f }))),
        )
        val result = MeshSimplifier().simplify(TestDocuments.document(listOf(listOf(colored))))
        val primitive: Primitive = result.document.meshes[0].primitives[0]
        val attributes = primitive.attributes!!
        val positions = attributes.getValue("POSITION").readComponents()
        val normals = attributes.getValue("NORMAL").readComponents()
        val colors = attributes.getValue("COLOR_0").readComponents()
        val deltas = primitive.targets[0].attributes.getValue("POSITION").readComponents()
        for (v in 0 until positions.size / 3) {
            val n = (0 until 3).map { normals[v * 3 + it] }
            assertEquals(1.0, sqrt(n.sumOf { it * it }), 1e-5)
            val radius = sqrt((0 until 3).sumOf { positions[v * 3 + it] * positions[v * 3 + it] })
            assertTrue((0 until 3).sumOf { n[it] * positions[v * 3 + it] } / radius > 0.9)
            for (c in 0 until 4) assertEquals(if (c == 3) 1.0 else 0.5, colors[v * 4 + c], 1e-6)
            for (c in 0 until 3) assertEquals(positions[v * 3 + c] * 0.1, deltas[v * 3 + c], 0.02)
        }
        assertEquals(5126, attributes.getValue("POSITION").json.path("componentType").intValue())
        assertTrue(result.meshes.single().trianglesAfter <= result.meshes.single().trianglesBefore / 2 + 1)
        assertEquals(emptyList(), result.document.validate())
    }

    /** Checks that a triangle budget is shared between meshes in proportion to their triangles. */
    @Test
    fun `triangle budget is shared in proportion`() {
        val source = TestDocuments.document(listOf(listOf(TestDocuments.grid(10)), listOf(TestDocuments.grid(5))))
        val result = MeshSimplifier(SimplifyOptions(targetTriangles = 125)).simplify(source)
        assertEquals(listOf(100, 25), result.meshes.map { it.trianglesAfter })
        assertEquals(listOf(0, 1), result.meshes.map { it.mesh })
    }

    /** Checks that a small error limit prevents collapses on a curved surface, and that the filter works. */
    @Test
    fun `error limit and mesh filter restrict the work`() {
        val source = TestDocuments.document(listOf(listOf(TestDocuments.sphere(8, 16)), listOf(TestDocuments.grid(4))))
        val limited = MeshSimplifier(SimplifyOptions(maxError = 1e-12)).simplify(source)
        val sphere = limited.meshes.first { it.mesh == 0 }
        assertEquals(sphere.trianglesBefore, sphere.trianglesAfter)
        val filtered = MeshSimplifier(SimplifyOptions(meshFilter = { it.json.path("primitives")[0].path("attributes").has("NORMAL") })).simplify(source)
        assertEquals(listOf(0), filtered.meshes.map { it.mesh })
    }

    /** Checks that unused data is removed, the result has one BIN buffer and it round trips as GLB. */
    @Test
    fun `unused data is removed and the result round trips as glb`() {
        val source = TestDocuments.document(
            listOf(listOf(TestDocuments.grid(8))),
            """{"nodes":[{"mesh":0},{"mesh":0,"translation":[2,0,0]}],"scenes":[{"nodes":[0,1]}]}""",
        )
        val document = MeshSimplifier().simplify(source).document
        assertEquals(1, document.meshes.size)
        assertEquals(3, document.accessors.size)
        assertEquals(3, document.bufferViews.size)
        assertEquals(1, document.buffers.size)
        assertNull(document.buffers[0].uri)
        assertEquals(emptyList(), document.validate())
        val glb = ByteArrayOutputStream().also { Gltf.write(document, it, GltfFormat.GLB) }.toByteArray()
        val reread = Gltf.read(glb.inputStream())
        assertNearTarget(64, reread.meshes[0].primitives[0].indices!!.count!! / 3)
        assertEquals(emptyList(), reread.validate())
    }

    /** Checks that points and compressed primitives are skipped and that their data is then kept. */
    @Test
    fun `unsupported primitives are skipped and reported`() {
        val grid = TestDocuments.grid(4)
        val points = TestPrimitive(floatArrayOf(0f, 0f, 0f, 1f, 1f, 1f), null, mode = 0)
        val compressed = grid.copy(extensions = """{"KHR_draco_mesh_compression":{"bufferView":0,"attributes":{"POSITION":0}}}""")
        val source = TestDocuments.document(
            listOf(listOf(grid, points, compressed)),
            """{"extensionsUsed":["KHR_draco_mesh_compression"]}""",
        )
        val result = MeshSimplifier().simplify(source)
        val skipped = result.diagnostics.filter { it.code == "PRIMITIVE_SKIPPED" }
        assertEquals(listOf("/meshes/0/primitives/1", "/meshes/0/primitives/2"), skipped.map { it.path })
        assertTrue(skipped.all { it.severity == Severity.WARNING })
        assertTrue(result.diagnostics.any { it.code == "SPACE_NOT_RECLAIMED" })
        assertNearTarget(16, result.meshes.single().trianglesAfter)
        val primitives = result.document.meshes[0].primitives
        assertEquals(source.json.at("/meshes/0/primitives/2"), primitives[2].json)
        assertTrue(result.document.accessors.size > source.accessors.size)
        assertFalse(result.document.json.path("buffers").isEmpty)
    }

    /** Checks that only glTF 2.0 documents are accepted. */
    @Test
    fun `glTF 1 documents are rejected`() {
        assertFailsWith<IllegalArgumentException> { MeshSimplifier().simplify(Gltf.create(GltfVersion.V1_0)) }
    }

    /** Asserts that [actual] reaches [target]: an interior collapse removes two triangles, so it may end one below. */
    private fun assertNearTarget(target: Int, actual: Int) {
        assertTrue(actual in target - 1..target, "Expected $target triangles, or one less, but got $actual")
    }
}
