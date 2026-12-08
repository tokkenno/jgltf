package com.aitorgf.jgltf.examples.kotlin

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.validation.Severity
import java.nio.file.Files
import java.nio.file.Path

/**
 * Edits a native glTF 1.0 document through its string-keyed dictionaries and saves it as a binary glTF 1.0
 * file with `KHR_binary_glTF`, keeping the 1.0 version.
 */
object LegacyGltf1 {
    /** Writes `legacy.glb` to the directory given as first argument, or the current one. */
    @JvmStatic
    fun main(args: Array<String>) {
        println(run(Path.of(args.getOrElse(0) { "." })))
    }

    /**
     * Creates a 1.0 document with a scene and a vertex shader, writes it to [output] and reads it back.
     *
     * @return the shader source read from the saved file.
     */
    fun run(output: Path): String {
        val document = Gltf.create(GltfVersion.V1_0)
        val legacy = checkNotNull(document.v1)
        legacy.nodes.add("root").put("name", "Root")
        legacy.scenes.add("main").putArray("nodes").add("root")
        legacy.sceneId = "main"
        legacy.shaders.add("vertexShader").put("type", 35633)
        legacy.setShader("vertexShader", "void main() { gl_Position = vec4(0.0); }")
        check(document.validate().none { it.severity == Severity.ERROR }) { "Invalid glTF 1.0 document" }

        Files.createDirectories(output)
        val glb = output.resolve("legacy.glb")
        Gltf.write(document, glb)
        val reopened = Gltf.read(glb)
        check(reopened.version == GltfVersion.V1_0)
        return checkNotNull(reopened.v1).readShader("vertexShader")
    }
}
