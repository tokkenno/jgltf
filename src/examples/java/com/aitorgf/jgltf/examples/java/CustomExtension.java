package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.api.GltfSession;
import com.aitorgf.jgltf.extensions.ExtensionRegistry;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.model.scene.Node;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Registers an extension handler in a session and uses it to validate, write and read a document. */
public final class CustomExtension {
    /** Prevents instantiation of this example. */
    private CustomExtension() {
    }

    /**
     * Writes {@code notes.glb} to the directory given as first argument, or the current one.
     *
     * @param args optional output directory
     * @throws IOException if the file cannot be written or read
     */
    public static void main(String[] args) throws IOException {
        System.out.println(run(Path.of(args.length > 0 ? args[0] : ".")));
    }

    /**
     * Adds a note to a node, checks that validation runs the handler, saves the document to
     * {@code output} and reads it again with the same session.
     *
     * @param output directory that receives the file
     * @return the notes the handler read back
     * @throws IOException if the file cannot be written or read
     */
    public static List<String> run(Path output) throws IOException {
        NoteExtensionHandler handler = new NoteExtensionHandler();
        GltfSession session = Gltf.withExtensions(new ExtensionRegistry().register(NoteExtensionHandler.NAME, handler));

        GltfDocument document = session.create();
        Node node = document.getNodes().add(created -> created.setName("Annotated"));
        document.setScene(document.getScenes().add(scene -> scene.setNodes(List.of(node))));
        ObjectNode note = node.editExtension(NoteExtensionHandler.NAME);
        if (document.validate().stream().noneMatch(diagnostic -> diagnostic.getCode().equals("NOTE_EMPTY"))) {
            throw new IllegalStateException("The handler should report the empty note");
        }
        note.put("text", "Check the normals");
        if (!document.validate().isEmpty()) {
            throw new IllegalStateException("The note is complete");
        }

        Files.createDirectories(output);
        Path glb = output.resolve("notes.glb");
        session.write(document, glb);
        session.read(glb);
        return handler.getNotes();
    }
}
