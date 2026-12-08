package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import java.nio.file.Files
import java.nio.file.Path

/** Registers an extension handler in a session and uses it to validate, write and read a document. */
object CustomExtension {
    /** Writes `notes.glb` to the directory given as first argument, or the current one. */
    @JvmStatic
    fun main(args: Array<String>) {
        println(run(Path.of(args.getOrElse(0) { "." })))
    }

    /**
     * Adds a note to a node, checks that validation runs the handler, saves the document to [output] and
     * reads it again with the same session.
     *
     * @return the notes the handler read back.
     */
    fun run(output: Path): List<String> {
        val handler = NoteExtensionHandler()
        val session = Gltf.withExtensions(ExtensionRegistry().register(NoteExtensionHandler.NAME, handler))

        val document = session.create()
        val node = document.nodes.add { it.name = "Annotated" }
        document.scene = document.scenes.add { it.nodes = listOf(node) }
        val note = node.editExtension(NoteExtensionHandler.NAME)
        check(document.validate().any { it.code == "NOTE_EMPTY" }) { "The handler should report the empty note" }
        note.put("text", "Check the normals")
        check(document.validate().isEmpty()) { "The note is complete" }

        Files.createDirectories(output)
        val glb = output.resolve("notes.glb")
        session.write(document, glb)
        session.read(glb)
        return handler.notes
    }
}
