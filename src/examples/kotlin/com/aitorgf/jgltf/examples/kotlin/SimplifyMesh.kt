package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.simplify.MeshSimplifier
import com.aitorgf.jgltf.simplify.SimplifyOptions
import java.nio.file.Files
import java.nio.file.Path

/**
 * Halves the triangles of the meshes of a glTF or GLB file, like texdeci, and saves the result as GLB.
 * As with texdeci's `--limitMB`, files up to a size limit are copied without simplifying.
 */
object SimplifyMesh {
    /** Takes the input file, the output directory (by default the current one) and an optional limit in bytes. */
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.isNotEmpty()) { "Usage: SimplifyMesh <model.gltf|model.glb> [output directory] [size limit in bytes]" }
        println(run(Path.of(args[0]), Path.of(args.getOrElse(1) { "." }), args.getOrNull(2)?.toLong() ?: 0))
    }

    /**
     * Reads [input], simplifies it when it is larger than [limitBytes], prints what changed and writes
     * `<name>-simplified.glb` to [output].
     *
     * @return the path of the written file.
     */
    fun run(input: Path, output: Path, limitBytes: Long = 0): Path {
        var document = Gltf.read(input)
        if (Files.size(input) > limitBytes) {
            val result = MeshSimplifier(SimplifyOptions(ratio = 0.5)).simplify(document)
            for (mesh in result.meshes) {
                println("Mesh ${mesh.mesh}: ${mesh.trianglesBefore} -> ${mesh.trianglesAfter} triangles, " +
                    "${mesh.verticesBefore} -> ${mesh.verticesAfter} vertices")
            }
            result.diagnostics.forEach { println("${it.severity} ${it.code} ${it.path}: ${it.message}") }
            document = result.document
        }
        Files.createDirectories(output)
        val name = input.fileName.toString().substringBeforeLast('.')
        val glb = output.resolve("$name-simplified.glb")
        Gltf.write(document, glb)
        return glb
    }
}
