package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.api.GltfFormat
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads a document from a stream, edits it through the typed model and the JSON tree and writes it to
 * another stream. The caller opens and closes both streams; the library neither closes nor flushes them.
 */
object EditWithStreams {
    /** Edits the GLB given as first argument and writes `edited.gltf` next to it. */
    @JvmStatic
    fun main(args: Array<String>) {
        val input = Path.of(args[0])
        println(run(input, input.toAbsolutePath().parent))
    }

    /**
     * Renames the first node, tags it with `extras`, prints its vertex positions and writes the result as
     * glTF JSON to `edited.gltf` in [output].
     *
     * @return the path of the written file.
     */
    fun run(input: Path, output: Path): Path {
        val document = Files.newInputStream(input).use { Gltf.read(it) }

        val node = document.nodes[0]
        node.name = "Edited triangle"
        node.extras = JsonNodeFactory.instance.objectNode().put("editedBy", "jgltf")
        val positions = node.mesh!!.primitives[0].attributes!!.getValue("POSITION").readComponents()
        println("Positions: ${positions.toList()}")

        val edited = output.resolve("edited.gltf")
        Files.newOutputStream(edited).use { stream ->
            Gltf.write(document, stream, GltfFormat.GLTF)
            stream.flush()
        }
        return edited
    }
}
