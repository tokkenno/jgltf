package com.aitorgf.jgltf.examples.java;

import com.aitorgf.jgltf.api.Gltf;
import com.aitorgf.jgltf.model.GltfDocument;
import com.aitorgf.jgltf.model.accessor.Accessor;
import com.aitorgf.jgltf.model.accessor.AccessorType;
import com.aitorgf.jgltf.model.accessor.ComponentType;
import com.aitorgf.jgltf.model.buffer.Buffer;
import com.aitorgf.jgltf.model.buffer.BufferTarget;
import com.aitorgf.jgltf.model.buffer.BufferView;
import com.aitorgf.jgltf.model.material.Material;
import com.aitorgf.jgltf.model.mesh.Mesh;
import com.aitorgf.jgltf.model.scene.Node;
import com.aitorgf.jgltf.validation.Diagnostic;
import com.aitorgf.jgltf.validation.Severity;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Builds a red triangle with the typed model, validates it and saves it as glTF JSON and as GLB. */
public final class CreateTriangle {
    /** Prevents instantiation of this example. */
    private CreateTriangle() {
    }

    /**
     * Writes {@code triangle.gltf} and {@code triangle.glb} to the directory given as first argument, or the
     * current one.
     *
     * @param args optional output directory
     * @throws IOException if the files cannot be written
     */
    public static void main(String[] args) throws IOException {
        System.out.println(run(Path.of(args.length > 0 ? args[0] : ".")));
    }

    /**
     * Creates the triangle and writes both files to {@code output}, creating the directory if needed.
     *
     * @param output directory that receives the files
     * @return the path of the GLB file
     * @throws IOException if the files cannot be written
     * @throws IllegalStateException if the document has validation errors
     */
    public static Path run(Path output) throws IOException {
        GltfDocument document = Gltf.create();
        ByteBuffer data = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : new float[] {0, 0, 0, 1, 0, 0, 0, 1, 0}) {
            data.putFloat(value);
        }
        data.putShort((short) 0).putShort((short) 1).putShort((short) 2);
        Buffer buffer = document.addBuffer(data.array());

        BufferView positionView = document.getBufferViews().add(view -> {
            view.setBuffer(buffer);
            view.setByteLength(36);
            view.setTarget(BufferTarget.ARRAY_BUFFER);
        });
        BufferView indexView = document.getBufferViews().add(view -> {
            view.setBuffer(buffer);
            view.setByteOffset(36);
            view.setByteLength(6);
            view.setTarget(BufferTarget.ELEMENT_ARRAY_BUFFER);
        });
        Accessor positions = document.getAccessors().add(accessor -> {
            accessor.setBufferView(positionView);
            accessor.setComponentType(ComponentType.FLOAT);
            accessor.setCount(3);
            accessor.setType(AccessorType.VEC3);
            accessor.setMin(List.of(0.0, 0.0, 0.0));
            accessor.setMax(List.of(1.0, 1.0, 0.0));
        });
        Accessor indices = document.getAccessors().add(accessor -> {
            accessor.setBufferView(indexView);
            accessor.setComponentType(ComponentType.UNSIGNED_SHORT);
            accessor.setCount(3);
            accessor.setType(AccessorType.SCALAR);
        });
        Material red = document.getMaterials().add(material -> {
            material.setName("Red");
            material.editPbrMetallicRoughness().setBaseColorFactor(List.of(1.0, 0.0, 0.0, 1.0));
            material.editPbrMetallicRoughness().setMetallicFactor(0.0);
        });
        Mesh mesh = document.getMeshes().add(created -> {
            created.setName("Triangle");
            created.getPrimitives().add(primitive -> {
                primitive.setAttributes(Map.of("POSITION", positions));
                primitive.setIndices(indices);
                primitive.setMaterial(red);
            });
        });
        Node node = document.getNodes().add(created -> {
            created.setName("Triangle");
            created.setMesh(mesh);
        });
        document.setScene(document.getScenes().add(scene -> scene.setNodes(List.of(node))));

        List<Diagnostic> errors = document.validate().stream()
            .filter(diagnostic -> diagnostic.getSeverity() == Severity.ERROR)
            .toList();
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid document: " + errors);
        }
        Files.createDirectories(output);
        Gltf.write(document, output.resolve("triangle.gltf"));
        Path glb = output.resolve("triangle.glb");
        Gltf.write(document, glb);
        return glb;
    }
}
