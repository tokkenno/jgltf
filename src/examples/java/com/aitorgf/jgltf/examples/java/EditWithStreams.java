package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.api.GltfFormat;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.model.scene.Node;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Reads a document from a stream, edits it through the typed model and the JSON tree and writes it to
 * another stream. The caller opens and closes both streams; the library neither closes nor flushes them.
 */
public final class EditWithStreams {
    /** Prevents instantiation of this example. */
    private EditWithStreams() {
    }

    /**
     * Edits the GLB given as first argument and writes {@code edited.gltf} next to it.
     *
     * @param args path of a GLB file
     * @throws IOException if the files cannot be read or written
     */
    public static void main(String[] args) throws IOException {
        Path input = Path.of(args[0]);
        System.out.println(run(input, input.toAbsolutePath().getParent()));
    }

    /**
     * Renames the first node, tags it with {@code extras}, prints its vertex positions and writes the
     * result as glTF JSON to {@code edited.gltf} in {@code output}.
     *
     * @param input GLB or glTF file without external resources
     * @param output directory that receives the edited file
     * @return the path of the written file
     * @throws IOException if the files cannot be read or written
     */
    public static Path run(Path input, Path output) throws IOException {
        GltfDocument document;
        try (InputStream stream = Files.newInputStream(input)) {
            document = Gltf.read(stream);
        }

        Node node = document.getNodes().get(0);
        node.setName("Edited triangle");
        node.setExtras(JsonNodeFactory.instance.objectNode().put("editedBy", "jgltf"));
        double[] positions = node.getMesh().getPrimitives().get(0).getAttributes().get("POSITION").readComponents();
        System.out.println("Positions: " + Arrays.toString(positions));

        Path edited = output.resolve("edited.gltf");
        try (OutputStream stream = Files.newOutputStream(edited)) {
            Gltf.write(document, stream, GltfFormat.GLTF);
            stream.flush();
        }
        return edited;
    }
}
