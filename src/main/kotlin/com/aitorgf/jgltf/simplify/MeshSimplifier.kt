package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.model.mesh.Primitive
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import com.aitorgf.jgltf.validation.Diagnostic
import com.aitorgf.jgltf.validation.Severity
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Reduces the triangles of glTF 2.0 meshes with the texture-aware quadric edge collapse that texdeci takes
 * from MeshLab.
 *
 * The triangle primitives of each mesh are simplified together, welded by position, so that borders between
 * materials do not open. Texture seams and hard edges are kept, and every vertex attribute is carried over
 * with its component type: normals, tangents, colors and morph targets are interpolated, and joints and weights
 * come from the nearer vertex. A mesh used by several nodes is simplified once. Point and line primitives,
 * and primitives with extensions such as Draco or meshopt compression, are left unchanged and reported.
 *
 * @property options targets and cost parameters.
 */
class MeshSimplifier @JvmOverloads constructor(val options: SimplifyOptions = SimplifyOptions()) {
    /**
     * Simplifies the meshes of [document] into a new document; [document] is not modified.
     *
     * @throws IllegalArgumentException if [document] is not glTF 2.0; migrate glTF 1.0 documents first.
     * @throws IOException if buffer data that the new document keeps cannot be read.
     */
    @Throws(IOException::class)
    fun simplify(document: GltfDocument): SimplificationResult {
        require(document.version == GltfVersion.V2_0) { "Only glTF 2.0 documents can be simplified; migrate glTF 1.0 first" }
        val diagnostics = mutableListOf<Diagnostic>()
        val candidates = LinkedHashMap<Int, List<Int>>()
        val estimates = HashMap<Int, Int>()
        document.meshes.forEachIndexed { meshIndex, mesh ->
            if (options.meshFilter?.test(mesh) == false) return@forEachIndexed
            val eligible = mesh.primitives.withIndex().filter { (index, primitive) ->
                eligible(primitive, "/meshes/$meshIndex/primitives/$index", diagnostics)
            }
            if (eligible.isEmpty()) return@forEachIndexed
            candidates[meshIndex] = eligible.map { it.index }
            estimates[meshIndex] = eligible.sumOf { triangleEstimate(it.value) }
        }
        val totalEstimate = estimates.values.sumOf { it.toLong() }
        val outputs = LinkedHashMap<Int, List<PrimitiveOutput>>()
        val statistics = mutableListOf<MeshSimplification>()
        for ((meshIndex, indices) in candidates) {
            val mesh = document.meshes[meshIndex]
            val inputs = indices.mapNotNull { index ->
                try {
                    PrimitiveInput.read(index, mesh.primitives[index])
                } catch (e: IOException) {
                    diagnostics += Diagnostic(
                        Severity.ERROR, "PRIMITIVE_UNREADABLE", "/meshes/$meshIndex/primitives/$index",
                        "The primitive was not simplified: ${e.message}",
                    )
                    null
                }
            }
            if (inputs.isEmpty()) continue
            val working = WorkingMesh.of(inputs)
            val target = options.targetTriangles?.let { budget ->
                if (totalEstimate == 0L) 0 else (estimates.getValue(meshIndex).toDouble() * budget / totalEstimate).roundToInt()
            } ?: (working.liveFaces * options.ratio).roundToInt()
            val trianglesBefore = inputs.sumOf { it.triangles.size / 3 }
            if (working.liveFaces <= target) continue
            val collapser = EdgeCollapser(working, options)
            collapser.run(target)
            val primitives = working.extract()
            outputs[meshIndex] = primitives
            statistics += MeshSimplification(
                meshIndex, trianglesBefore, working.liveFaces, inputs.sumOf { it.vertexCount },
                primitives.sumOf { it.vertexCount }, collapser.maxError,
            )
        }
        val simplified = SimplifiedDocumentWriter(document, diagnostics).write(outputs)
        return SimplificationResult(simplified, statistics, diagnostics.toList())
    }

    /** Returns whether a primitive can be simplified, reporting why not otherwise. */
    private fun eligible(primitive: Primitive, path: String, diagnostics: MutableList<Diagnostic>): Boolean {
        val mode = primitive.mode ?: PrimitiveMode.TRIANGLES
        val reason = when {
            mode !in triangleModes -> "mode $mode has no triangles"
            primitive.json.path("extensions").fieldNames().asSequence().any { it !in keptExtensions } ->
                "its extensions (${primitive.json.path("extensions").fieldNames().asSequence().joinToString()}) may replace or reference its data"
            !primitive.json.path("attributes").has("POSITION") -> "it has no POSITION"
            else -> return true
        }
        diagnostics += Diagnostic(Severity.WARNING, "PRIMITIVE_SKIPPED", path, "The primitive was not simplified because $reason")
        return false
    }

    /** Estimates the triangles of a primitive from its accessor counts, for sharing a triangle budget. */
    private fun triangleEstimate(primitive: Primitive): Int {
        val count = primitive.indices?.count ?: primitive.attributes?.get("POSITION")?.count ?: 0
        return when (primitive.mode ?: PrimitiveMode.TRIANGLES) {
            PrimitiveMode.TRIANGLES -> count / 3
            else -> maxOf(0, count - 2)
        }
    }

    private companion object {
        /** Modes made of triangles. */
        val triangleModes = setOf(PrimitiveMode.TRIANGLES, PrimitiveMode.TRIANGLE_STRIP, PrimitiveMode.TRIANGLE_FAN)

        /** Primitive extensions that do not depend on the vertex data. */
        val keptExtensions = setOf("KHR_materials_variants")
    }
}
