package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.migration.MigrationResult;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.model.GltfVersion;
import com.aitorgf.jgltf.model.v1.Gltf1Document;
import com.aitorgf.jgltf.validation.Diagnostic;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Migrates a glTF 1.0 document with a {@code KHR_materials_common} material to glTF 2.0, prints the
 * losses that the migration reports and saves the result as GLB.
 */
public final class MigrateGltf1 {
    /** Prevents instantiation of this example. */
    private MigrateGltf1() {
    }

    /**
     * Writes {@code migrated.glb} to the directory given as first argument, or the current one.
     *
     * @param args optional output directory
     * @throws IOException if the file cannot be written
     */
    public static void main(String[] args) throws IOException {
        System.out.println(run(Path.of(args.length > 0 ? args[0] : ".")));
    }

    /**
     * Builds a 1.0 document, migrates it, prints each diagnostic and writes the 2.0 document to
     * {@code output}.
     *
     * @param output directory that receives the file
     * @return the path of the written GLB file
     * @throws IOException if the document cannot be migrated or written
     */
    public static Path run(Path output) throws IOException {
        GltfDocument source = Gltf.create(GltfVersion.V1_0);
        Gltf1Document legacy = source.getV1();
        legacy.getNodes().add("root").put("name", "Root");
        legacy.getScenes().add("main").putArray("nodes").add("root");
        legacy.setSceneId("main");
        ObjectNode common = legacy.getMaterials().add("red").putObject("extensions").putObject("KHR_materials_common");
        common.put("technique", "BLINN");
        ObjectNode values = common.putObject("values");
        values.putArray("diffuse").add(1.0).add(0.0).add(0.0).add(1.0);
        values.put("shininess", 20);

        MigrationResult result = Gltf.migrate(source);
        for (Diagnostic diagnostic : result.getDiagnostics()) {
            System.out.println(diagnostic.getSeverity() + " " + diagnostic.getCode() + " " + diagnostic.getPath()
                + ": " + diagnostic.getMessage());
        }
        GltfDocument document = result.getDocument();
        if (document.getVersion() != GltfVersion.V2_0) {
            throw new IllegalStateException("The migrated document must be glTF 2.0");
        }

        Files.createDirectories(output);
        Path glb = output.resolve("migrated.glb");
        Gltf.write(document, glb);
        return glb;
    }
}
