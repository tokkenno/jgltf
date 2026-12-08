package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.importer.obj.ObjImportOptions
import com.aitorgf.jgltf.importer.obj.ObjImporter
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Imports an OBJ model with its MTL library and texture and saves it as GLB.
 *
 * The model is read from the classpath to show a custom resource resolver. For files on disk,
 * `ObjImporter().read(Path.of("model.obj"))` resolves the library and textures next to the OBJ file.
 */
object ImportObj {
    /** Writes `cube.glb` to the directory given as first argument, or the current one. */
    @JvmStatic
    fun main(args: Array<String>) {
        println(run(Path.of(args.getOrElse(0) { "." })))
    }

    /**
     * Imports `/models/cube.obj` from the classpath, prints the import warnings and writes `cube.glb` to
     * [output].
     *
     * @return the path of the GLB file.
     */
    fun run(output: Path): Path {
        val importer = ObjImporter(ObjImportOptions(doubleSided = true))
        val result = ImportObj::class.java.getResourceAsStream("/models/cube.obj")!!.use { obj ->
            importer.read(obj) { uri ->
                ImportObj::class.java.getResourceAsStream("/models/${uri.path}")
                    ?: throw FileNotFoundException(uri.toString())
            }
        }
        result.warnings.forEach { println("${it.source}:${it.line ?: "-"} ${it.code}: ${it.message}") }

        Files.createDirectories(output)
        val glb = output.resolve("cube.glb")
        Gltf.write(result.document, glb)
        return glb
    }
}
