package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.importer.obj.ImportWarning;
import com.aitorgf.jgltf.importer.obj.ObjImportOptions;
import com.aitorgf.jgltf.importer.obj.ObjImportResult;
import com.aitorgf.jgltf.importer.obj.ObjImporter;
import com.aitorgf.jgltf.importer.obj.UpAxis;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Imports an OBJ model with its MTL library and texture and saves it as GLB.
 *
 * <p>The model is read from the classpath to show a custom resource resolver. For files on disk,
 * {@code new ObjImporter().read(Path.of("model.obj"))} resolves the library and textures next to the OBJ
 * file.
 */
public final class ImportObj {
    /** Prevents instantiation of this example. */
    private ImportObj() {
    }

    /**
     * Writes {@code cube.glb} to the directory given as first argument, or the current one.
     *
     * @param args optional output directory
     * @throws IOException if the model cannot be read or the file cannot be written
     */
    public static void main(String[] args) throws IOException {
        System.out.println(run(Path.of(args.length > 0 ? args[0] : ".")));
    }

    /**
     * Imports {@code /models/cube.obj} from the classpath, prints the import warnings and writes
     * {@code cube.glb} to {@code output}.
     *
     * @param output directory that receives the file
     * @return the path of the GLB file
     * @throws IOException if the model cannot be read or the file cannot be written
     */
    public static Path run(Path output) throws IOException {
        ObjImporter importer = new ObjImporter(new ObjImportOptions(UpAxis.Y, true));
        ObjImportResult result;
        try (InputStream obj = ImportObj.class.getResourceAsStream("/models/cube.obj")) {
            result = importer.read(obj, uri -> {
                InputStream resource = ImportObj.class.getResourceAsStream("/models/" + uri.getPath());
                if (resource == null) {
                    throw new FileNotFoundException(uri.toString());
                }
                return resource;
            });
        }
        for (ImportWarning warning : result.getWarnings()) {
            System.out.println(warning.getSource() + ":" + warning.getLine() + " " + warning.getCode() + ": " + warning.getMessage());
        }

        Files.createDirectories(output);
        Path glb = output.resolve("cube.glb");
        Gltf.write(result.getDocument(), glb);
        return glb;
    }
}
