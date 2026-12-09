# jgltf

Kotlin/JVM library to open, edit, validate and save glTF 1.0 and 2.0, as JSON or GLB, with per-session extension handlers and import of Wavefront OBJ/MTL into glTF 2.0.

- Validation with diagnostics that report their severity.
- Per-session extension registry, with read, validation and write hooks. Unknown extensions are preserved.
- Native glTF 1.0, and an explicit migration to 2.0 that reports what is lost.
- OBJ/MTL, DRC/MTL and PLY import.
- Mesh simplification with texture-aware quadrics.

## Requirements and installation

Requires Java 17 or later. Its dependencies are `jackson-databind` and `kotlin-stdlib`. Building the project needs JDK 25, which generates code for Java 17 and checks that only the Java 17 API is used.

```kotlin
// build.gradle.kts
dependencies {
    implementation("com.aitorgf:jgltf:1.0-SNAPSHOT")
}
```

```xml
<!-- pom.xml -->
<dependency>
  <groupId>com.aitorgf</groupId>
  <artifactId>jgltf</artifactId>
  <version>1.0-SNAPSHOT</version>
</dependency>
```

## Quick start

Kotlin:

```kotlin
val document = Gltf.read(Path.of("scene.gltf"))
document.nodes[0].name = "Edited node"
val errors = document.validate().filter { it.severity == Severity.ERROR }
Gltf.write(document, Path.of("scene.glb"))

val imported = ObjImporter().read(Path.of("model.obj"))
Gltf.write(imported.document, Path.of("model.glb"))

val simplified = MeshSimplifier(SimplifyOptions(ratio = 0.5)).simplify(imported.document)
Gltf.write(simplified.document, Path.of("model-simplified.glb"))
```

Java:

```java
GltfDocument document = Gltf.read(Path.of("scene.gltf"));
document.getNodes().get(0).setName("Edited node");
List<Diagnostic> diagnostics = document.validate();
Gltf.write(document, Path.of("scene.glb"));

ObjImportResult imported = new ObjImporter().read(Path.of("model.obj"));
Gltf.write(imported.getDocument(), Path.of("model.glb"));

SimplificationResult simplified = new MeshSimplifier(new SimplifyOptions(0.5)).simplify(imported.getDocument());
Gltf.write(simplified.getDocument(), Path.of("model-simplified.glb"));
```

From Java, new elements are configured with a lambda (`Consumer`): `document.getNodes().add(node -> node.setName("Root"))`.

## Command-line example

The [CLI converter](examples/cli-converter/README.md) imports OBJ, PLY, Draco, glTF and GLB, applies scene transforms and mesh simplification, and writes glTF or GLB with embedded or separate resources.

## Extensions

- [`jgltf-draco`](extensions/draco/README.md): Implements the `KHR_draco_mesh_compression` extension for compressing and decompressing meshes using the [Draco](https://github.com/google/draco) algorithm. Includes tools for importing Draco files (`.drc`) into existing GLTF documents.
