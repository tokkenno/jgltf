package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.model.GltfVersion;
import com.aitorgf.jgltf.model.v1.Gltf1Document;
import com.aitorgf.jgltf.validation.Severity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Edits a native glTF 1.0 document through its string-keyed dictionaries and saves it as a binary glTF
 * 1.0 file with {@code KHR_binary_glTF}, keeping the 1.0 version.
 */
public final class LegacyGltf1 {
    /** Prevents instantiation of this example. */
    private LegacyGltf1() {
    }

    /**
     * Writes {@code legacy.glb} to the directory given as first argument, or the current one.
     *
     * @param args optional output directory
     * @throws IOException if the file cannot be written or read
     */
    public static void main(String[] args) throws IOException {
        System.out.println(run(Path.of(args.length > 0 ? args[0] : ".")));
    }

    /**
     * Creates a 1.0 document with a scene and a vertex shader, writes it to {@code output} and reads it
     * back.
     *
     * @param output directory that receives the file
     * @return the shader source read from the saved file
     * @throws IOException if the file cannot be written or read
     */
    public static String run(Path output) throws IOException {
        GltfDocument document = Gltf.create(GltfVersion.V1_0);
        Gltf1Document legacy = document.getV1();
        legacy.getNodes().add("root").put("name", "Root");
        legacy.getScenes().add("main").putArray("nodes").add("root");
        legacy.setSceneId("main");
        legacy.getShaders().add("vertexShader").put("type", 35633);
        legacy.setShader("vertexShader", "void main() { gl_Position = vec4(0.0); }");
        if (document.validate().stream().anyMatch(diagnostic -> diagnostic.getSeverity() == Severity.ERROR)) {
            throw new IllegalStateException("Invalid glTF 1.0 document");
        }

        Files.createDirectories(output);
        Path glb = output.resolve("legacy.glb");
        Gltf.write(document, glb);
        GltfDocument reopened = Gltf.read(glb);
        if (reopened.getVersion() != GltfVersion.V1_0) {
            throw new IllegalStateException("The version must be kept");
        }
        return reopened.getV1().readShader("vertexShader");
    }
}
