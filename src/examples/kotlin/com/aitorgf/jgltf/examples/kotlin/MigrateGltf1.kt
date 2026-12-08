package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.model.GltfVersion
import java.nio.file.Files
import java.nio.file.Path

/**
 * Migrates a glTF 1.0 document with a `KHR_materials_common` material to glTF 2.0, prints the losses that
 * the migration reports and saves the result as GLB.
 */
object MigrateGltf1 {
    /** Writes `migrated.glb` to the directory given as first argument, or the current one. */
    @JvmStatic
    fun main(args: Array<String>) {
        println(run(Path.of(args.getOrElse(0) { "." })))
    }

    /**
     * Builds a 1.0 document, migrates it, prints each diagnostic and writes the 2.0 document to [output].
     *
     * @return the path of the written GLB file.
     */
    fun run(output: Path): Path {
        val source = Gltf.create(GltfVersion.V1_0)
        val legacy = checkNotNull(source.v1)
        legacy.nodes.add("root").put("name", "Root")
        legacy.scenes.add("main").putArray("nodes").add("root")
        legacy.sceneId = "main"
        legacy.materials.add("red").putObject("extensions").putObject("KHR_materials_common")
            .put("technique", "BLINN")
            .putObject("values").also { values ->
                values.putArray("diffuse").add(1.0).add(0.0).add(0.0).add(1.0)
                values.put("shininess", 20)
            }

        val result = Gltf.migrate(source)
        for (diagnostic in result.diagnostics) {
            println("${diagnostic.severity} ${diagnostic.code} ${diagnostic.path}: ${diagnostic.message}")
        }
        val document = result.document
        check(document.version == GltfVersion.V2_0)
        check(document.materials[0].pbrMetallicRoughness?.baseColorFactor == listOf(1.0, 0.0, 0.0, 1.0))

        Files.createDirectories(output)
        val glb = output.resolve("migrated.glb")
        Gltf.write(document, glb)
        return glb
    }
}
