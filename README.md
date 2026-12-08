# jgltf

Biblioteca Kotlin/JVM para abrir, editar, validar y guardar glTF 1.0 y 2.0, en JSON o GLB, con manejadores de extensiones por sesión e importación de Wavefront OBJ/MTL a glTF 2.0.

- Archivos y streams: la biblioteca nunca cierra los streams del llamador y resuelve los recursos externos con un `ResourceResolver`.
- Modelo tipado y árbol JSON editable sobre los mismos datos.
- Validación con diagnósticos que indican gravedad, código y JSON Pointer.
- Registro de extensiones por sesión, con hooks de lectura, validación y escritura. Las extensiones desconocidas se conservan.
- glTF 1.0 nativo, incluido `KHR_binary_glTF`, sin conversión a 2.0.
- Importación de OBJ/MTL con caras cóncavas, grupos, atributos opcionales, texturas y aproximación a PBR.

El alcance de cada versión está en [docs/cobertura.md](docs/cobertura.md) y el diseño, en [docs/diseno.md](docs/diseno.md).

## Requisitos e instalación

Requiere Java 17 o posterior. Sus dependencias son `jackson-databind` y `kotlin-stdlib`. Para compilar el proyecto hace falta un JDK 25, que genera código para Java 17 y comprueba que solo se usa la API de Java 17.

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

## Uso rápido

Kotlin:

```kotlin
val document = Gltf.read(Path.of("escena.gltf"))
document.nodes[0].name = "Nodo editado"
val errors = document.validate().filter { it.severity == Severity.ERROR }
Gltf.write(document, Path.of("escena.glb"))

val imported = ObjImporter().read(Path.of("modelo.obj"))
Gltf.write(imported.document, Path.of("modelo.glb"))
```

Java:

```java
GltfDocument document = Gltf.read(Path.of("escena.gltf"));
document.getNodes().get(0).setName("Nodo editado");
List<Diagnostic> diagnostics = document.validate();
Gltf.write(document, Path.of("escena.glb"));

ObjImportResult imported = new ObjImporter().read(Path.of("modelo.obj"));
Gltf.write(imported.getDocument(), Path.of("modelo.glb"));
```

Desde Java, los elementos nuevos se configuran con una lambda (`Consumer`): `document.getNodes().add(node -> node.setName("Raíz"))`.

## Ejemplos

Cada ejemplo existe en Kotlin, en [`src/examples/kotlin`](src/examples/kotlin/com/aitorgf/jgltf/examples/kotlin), y en Java, en [`src/examples/java`](src/examples/java/com/aitorgf/jgltf/examples/java). Las pruebas los ejecutan todos, así que se mantienen al día con la API.

| Ejemplo | Muestra |
|---|---|
| `CreateTriangle` | Crear un documento con el modelo tipado (buffer, vistas, accessors, material, malla, escena), validarlo y guardarlo como glTF y GLB. |
| `EditWithStreams` | Leer y escribir con streams propios, editar con el modelo tipado y con el árbol JSON (`extras`) y leer datos de un accessor. |
| `CustomExtension` y `NoteExtensionHandler` | Registrar un manejador de extensión en una sesión y usarlo al validar, escribir y leer. |
| `LegacyGltf1` | Editar diccionarios de glTF 1.0, reemplazar un shader y guardar como GLB 1 conservando la versión. |
| `ImportObj` | Importar un OBJ con su MTL y su textura mediante un resolvedor de recursos propio y guardar como GLB. |

Para ejecutar un ejemplo con Gradle, se indica su nombre y el directorio de salida:

```sh
./gradlew runExample -Pexample=kotlin.CreateTriangle --args=build/examples
./gradlew runExample -Pexample=java.ImportObj --args=build/examples
```

## Compilación y publicación

```sh
./gradlew test                                       # pruebas, incluidos los ejemplos
./gradlew test -PtestJavaVersion=17                  # las mismas pruebas sobre Java 17 (JDK o JRE instalado)
./gradlew dokkaGeneratePublicationHtml               # referencia de la API en build/dokka/html
./gradlew publishToMavenLocal                        # instala en ~/.m2
./gradlew publishMavenPublicationToStagingRepository # repositorio con la estructura de Maven Central en build/staging-repository
```

La publicación incluye el jar, el jar de fuentes, un jar de documentación con la referencia HTML de Dokka, el POM con licencia y SCM, y los metadatos de módulo de Gradle. La versión se puede fijar con `-Pversion=1.0.0`. Para firmar los artefactos, hay que pasar la clave PGP en formato ASCII y su contraseña, por ejemplo con `ORG_GRADLE_PROJECT_signingKey` y `ORG_GRADLE_PROJECT_signingPassword`. Sin clave, no se firman.

## Licencia

MIT. Consulta [LICENSE](LICENSE).
