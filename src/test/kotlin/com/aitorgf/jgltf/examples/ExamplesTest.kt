package com.aitorgf.jgltf.examples

import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.model.GltfVersion
import com.aitorgf.jgltf.validation.Severity
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir
import com.aitorgf.jgltf.examples.java.CreateTriangle as JavaCreateTriangle
import com.aitorgf.jgltf.examples.java.CustomExtension as JavaCustomExtension
import com.aitorgf.jgltf.examples.java.EditWithStreams as JavaEditWithStreams
import com.aitorgf.jgltf.examples.java.ImportObj as JavaImportObj
import com.aitorgf.jgltf.examples.java.LegacyGltf1 as JavaLegacyGltf1
import com.aitorgf.jgltf.examples.java.MigrateGltf1 as JavaMigrateGltf1
import com.aitorgf.jgltf.examples.kotlin.CreateTriangle as KotlinCreateTriangle
import com.aitorgf.jgltf.examples.kotlin.CustomExtension as KotlinCustomExtension
import com.aitorgf.jgltf.examples.kotlin.EditWithStreams as KotlinEditWithStreams
import com.aitorgf.jgltf.examples.kotlin.ImportObj as KotlinImportObj
import com.aitorgf.jgltf.examples.kotlin.LegacyGltf1 as KotlinLegacyGltf1
import com.aitorgf.jgltf.examples.kotlin.MigrateGltf1 as KotlinMigrateGltf1

/** Runs every Kotlin and Java example so that the published examples keep compiling and working. */
class ExamplesTest {
    @TempDir
    lateinit var directory: Path

    /** Checks that both triangle examples write a valid GLB and that both edit examples rename its node. */
    @Test
    fun `create and edit examples`() {
        val kotlinGlb = KotlinCreateTriangle.run(directory.resolve("kotlin"))
        val javaGlb = JavaCreateTriangle.run(directory.resolve("java"))
        for (glb in listOf(kotlinGlb, javaGlb)) {
            val document = Gltf.read(glb)
            assertEquals(emptyList(), document.validate().filter { it.severity == Severity.ERROR })
            assertEquals("Triangle", document.nodes[0].name)
        }

        val kotlinEdited = KotlinEditWithStreams.run(kotlinGlb, directory.resolve("kotlin"))
        val javaEdited = JavaEditWithStreams.run(javaGlb, directory.resolve("java"))
        for (edited in listOf(kotlinEdited, javaEdited)) {
            val node = Gltf.read(edited).nodes[0]
            assertEquals("Edited triangle", node.name)
            assertEquals("jgltf", node.extras!!.path("editedBy").asText())
        }
    }

    /** Checks that both extension examples read the note back through their handler. */
    @Test
    fun `extension examples`() {
        assertEquals(listOf("Check the normals"), KotlinCustomExtension.run(directory.resolve("kotlin")))
        assertEquals(listOf("Check the normals"), JavaCustomExtension.run(directory.resolve("java")))
    }

    /** Checks that both glTF 1.0 examples keep the shader source. */
    @Test
    fun `glTF 1 examples`() {
        val shader = "void main() { gl_Position = vec4(0.0); }"
        assertEquals(shader, KotlinLegacyGltf1.run(directory.resolve("kotlin")))
        assertEquals(shader, JavaLegacyGltf1.run(directory.resolve("java")))
    }

    /** Checks that both migration examples write a valid glTF 2.0 file with the converted material. */
    @Test
    fun `migration examples`() {
        for (glb in listOf(KotlinMigrateGltf1.run(directory.resolve("kotlin")), JavaMigrateGltf1.run(directory.resolve("java")))) {
            val document = Gltf.read(glb)
            assertEquals(GltfVersion.V2_0, document.version)
            assertEquals(emptyList(), document.validate())
            assertEquals("red", document.materials[0].name)
        }
    }

    /** Checks that both OBJ examples produce a valid textured cube. */
    @Test
    fun `OBJ import examples`() {
        for (glb in listOf(KotlinImportObj.run(directory.resolve("kotlin")), JavaImportObj.run(directory.resolve("java")))) {
            val document = Gltf.read(glb)
            assertEquals(emptyList(), document.validate().filter { it.severity == Severity.ERROR })
            assertEquals(1, document.images.size)
            assertEquals(36, document.meshes[0].primitives[0].indices!!.count)
            assertEquals(true, document.materials[0].doubleSided)
        }
    }
}
