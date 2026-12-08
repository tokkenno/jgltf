package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.simplify.MeshSimplification;
import com.aitorgf.jgltf.simplify.MeshSimplifier;
import com.aitorgf.jgltf.simplify.SimplificationResult;
import com.aitorgf.jgltf.simplify.SimplifyOptions;
import com.aitorgf.jgltf.validation.Diagnostic;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Halves the triangles of the meshes of a glTF or GLB file, like texdeci, and saves the result as GLB.
 * As with texdeci's {@code --limitMB}, files up to a size limit are copied without simplifying.
 */
public final class SimplifyMesh {
    /** Prevents instantiation of this example. */
    private SimplifyMesh() {
    }

    /**
     * Takes the input file, the output directory (by default the current one) and an optional limit in bytes.
     *
     * @param args input file, optional output directory and optional size limit
     * @throws IOException if a file cannot be read or written
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException("Usage: SimplifyMesh <model.gltf|model.glb> [output directory] [size limit in bytes]");
        }
        Path output = Path.of(args.length > 1 ? args[1] : ".");
        long limit = args.length > 2 ? Long.parseLong(args[2]) : 0;
        System.out.println(run(Path.of(args[0]), output, limit));
    }

    /**
     * Reads {@code input}, simplifies it when it is larger than {@code limitBytes}, prints what changed and
     * writes {@code <name>-simplified.glb} to {@code output}.
     *
     * @param input glTF or GLB file
     * @param output directory that receives the file
     * @param limitBytes size up to which the file is copied without simplifying
     * @return the path of the written file
     * @throws IOException if a file cannot be read or written
     */
    public static Path run(Path input, Path output, long limitBytes) throws IOException {
        GltfDocument document = Gltf.read(input);
        if (Files.size(input) > limitBytes) {
            SimplifyOptions options = new SimplifyOptions(0.5);
            SimplificationResult result = new MeshSimplifier(options).simplify(document);
            for (MeshSimplification mesh : result.getMeshes()) {
                System.out.println("Mesh " + mesh.getMesh() + ": " + mesh.getTrianglesBefore() + " -> "
                    + mesh.getTrianglesAfter() + " triangles, " + mesh.getVerticesBefore() + " -> "
                    + mesh.getVerticesAfter() + " vertices");
            }
            for (Diagnostic diagnostic : result.getDiagnostics()) {
                System.out.println(diagnostic.getSeverity() + " " + diagnostic.getCode() + " " + diagnostic.getPath()
                    + ": " + diagnostic.getMessage());
            }
            document = result.getDocument();
        }
        Files.createDirectories(output);
        String name = input.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        Path glb = output.resolve(name + "-simplified.glb");
        Gltf.write(document, glb);
        return glb;
    }
}
