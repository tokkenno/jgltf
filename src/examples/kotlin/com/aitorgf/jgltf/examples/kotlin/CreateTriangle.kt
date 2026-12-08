package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.buffer.BufferTarget
import com.aitorgf.jgltf.validation.Severity
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/** Builds a red triangle with the typed model, validates it and saves it as glTF JSON and as GLB. */
object CreateTriangle {
    /** Writes `triangle.gltf` and `triangle.glb` to the directory given as first argument, or the current one. */
    @JvmStatic
    fun main(args: Array<String>) {
        println(run(Path.of(args.getOrElse(0) { "." })))
    }

    /**
     * Creates the triangle and writes both files to [output], creating the directory if needed.
     *
     * @return the path of the GLB file.
     * @throws IllegalStateException if the document has validation errors.
     */
    fun run(output: Path): Path {
        val document = Gltf.create()
        val data = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f).forEach(data::putFloat)
        shortArrayOf(0, 1, 2).forEach(data::putShort)
        val buffer = document.addBuffer(data.array())

        val positionView = document.bufferViews.add {
            it.buffer = buffer
            it.byteLength = 36
            it.target = BufferTarget.ARRAY_BUFFER
        }
        val indexView = document.bufferViews.add {
            it.buffer = buffer
            it.byteOffset = 36
            it.byteLength = 6
            it.target = BufferTarget.ELEMENT_ARRAY_BUFFER
        }
        val positions = document.accessors.add {
            it.bufferView = positionView
            it.componentType = ComponentType.FLOAT
            it.count = 3
            it.type = AccessorType.VEC3
            it.min = listOf(0.0, 0.0, 0.0)
            it.max = listOf(1.0, 1.0, 0.0)
        }
        val indices = document.accessors.add {
            it.bufferView = indexView
            it.componentType = ComponentType.UNSIGNED_SHORT
            it.count = 3
            it.type = AccessorType.SCALAR
        }
        val red = document.materials.add { material ->
            material.name = "Red"
            material.editPbrMetallicRoughness().apply {
                baseColorFactor = listOf(1.0, 0.0, 0.0, 1.0)
                metallicFactor = 0.0
            }
        }
        val mesh = document.meshes.add { mesh ->
            mesh.name = "Triangle"
            mesh.primitives.add {
                it.attributes = mapOf("POSITION" to positions)
                it.indices = indices
                it.material = red
            }
        }
        val node = document.nodes.add {
            it.name = "Triangle"
            it.mesh = mesh
        }
        document.scene = document.scenes.add { it.nodes = listOf(node) }

        val errors = document.validate().filter { it.severity == Severity.ERROR }
        check(errors.isEmpty()) { "Invalid document: $errors" }
        Files.createDirectories(output)
        Gltf.write(document, output.resolve("triangle.gltf"))
        val glb = output.resolve("triangle.glb")
        Gltf.write(document, glb)
        return glb
    }
}
