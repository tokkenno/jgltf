# jgltf-draco

Kotlin/JVM support for `KHR_draco_mesh_compression` in glTF 2.0. Register
`DracoExtension` with the session and use `Draco` to compress, decompress,
and import meshes.

In Java, register the handler's singleton instance with
`new ExtensionRegistry().register(DracoExtension.INSTANCE)`.

## Building

Run `./gradlew :jgltf-draco:jar` from the repository root. The native
build requires CMake 3.18 or later, Git, and a C++17 compiler.

## Compression and decompression

```kotlin
import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.draco.Draco
import com.aitorgf.jgltf.extensions.draco.DracoExtension
import com.aitorgf.jgltf.extensions.draco.DracoQuantization
import java.nio.file.Path

/** Decodes Draco geometry and saves a standard copy and a compressed copy. */
fun convertModel(input: Path, outputDirectory: Path) {
    val registry = ExtensionRegistry().register(DracoExtension)
    val session = Gltf.withExtensions(registry)

    val editable = Draco.decompress(session.read(input))
    session.write(editable, outputDirectory.resolve("model-editable.glb"))

    val quantization = DracoQuantization(positionBits = 14, normalBits = 10, texCoordBits = 12)
    val compressed = Draco.compress(editable, quantization, keepFallback = false)
    session.write(compressed, outputDirectory.resolve("model-draco.glb"))
}
```

## Importing a `.drc` file

`importMesh` adds the Draco bytes to an existing glTF 2.0 document. The
map specifies the unique attribute IDs in the `.drc` file. Replace the
example values with the IDs from your file.

```kotlin
import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.draco.Draco
import com.aitorgf.jgltf.extensions.draco.DracoExtension
import java.nio.file.Files
import java.nio.file.Path

/** Imports a Draco mesh, adds it to the active scene, and saves the document. */
fun importMesh(model: Path, dracoFile: Path, output: Path) {
    val session = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension))
    val document = session.read(model)
    val mesh = Draco.importMesh(
        document,
        Files.readAllBytes(dracoFile),
        attributeIds = mapOf("POSITION" to 0, "NORMAL" to 1),
    )
    val node = document.nodes.add { it.mesh = mesh }
    val scene = document.scene ?: document.scenes.add().also { document.scene = it }
    scene.nodes = scene.nodes.orEmpty() + node
    session.write(document, output)
}
```

### Importing a `.drc` file with its `.mtl` file

If you generate the `.drc` file from an OBJ using `draco_encoder` and pass it the `--metadata` parameter to preserve those mappings, you can import a mesh with its materials directly from the `.drc` file using the original `.mtl` file.

If a texture cannot be read, the importer logs a warning and continues with the remaining material properties.

```kotlin
import com.aitorgf.jgltf.api.Gltf
import com.aitorgf.jgltf.extensions.ExtensionRegistry
import com.aitorgf.jgltf.extensions.draco.Draco
import com.aitorgf.jgltf.extensions.draco.DracoExtension
import java.nio.file.Path

/** Saves a Draco mesh and the materials from its MTL file as a GLB. */
fun saveMeshWithMaterials(directory: Path) {
    val session = Gltf.withExtensions(ExtensionRegistry().register(DracoExtension))
    val document = session.create()
    val mesh = Draco.importMesh(
        document,
        dracoPath = directory.resolve("model.drc"),
        mtlPath = directory.resolve("model.mtl"),
        attributeIds = mapOf("POSITION" to 0, "NORMAL" to 1, "TEXCOORD_0" to 2),
    )
    val node = document.nodes.add { it.mesh = mesh }
    document.scene = document.scenes.add { it.nodes = listOf(node) }
    session.write(document, directory.resolve("model.glb"))
}
```
