plugins {
    `java-library`
    kotlin("jvm")
}

group = rootProject.group
version = rootProject.version
description = "Kotlin/JVM support for the glTF 2.0 Draco mesh compression extension."

repositories {
    mavenCentral()
}

dependencies {
    api(project(":"))
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(17)
}

val nativeSource = layout.projectDirectory.dir("src/main/cpp")
val nativeBuild = layout.buildDirectory.dir("native/draco")
val dracoSource = providers.gradleProperty("dracoSourceDir")
val bundledNatives = providers.gradleProperty("dracoNativesDir").orNull?.let(rootProject::file)
val jdk = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) }
val libraryNames = mapOf(
    "linux" to "libjgltf_draco.so",
    "windows" to "jgltf_draco.dll",
    "macos" to "libjgltf_draco.dylib",
)
val osName = System.getProperty("os.name").lowercase()
val hostOs = when {
    osName.startsWith("linux") -> "linux"
    osName.startsWith("windows") -> "windows"
    osName.startsWith("mac") || osName == "darwin" -> "macos"
    else -> null
}
val hostArch = when (System.getProperty("os.arch").lowercase()) {
    "amd64", "x86_64", "x64" -> "amd64"
    "aarch64", "arm64" -> "aarch64"
    else -> null
}
val platform = if (hostOs != null && hostArch != null) "$hostOs-$hostArch" else "unsupported"
val nativeLibrary = libraryNames[hostOs] ?: System.mapLibraryName("jgltf_draco")
val nativeLicense = nativeBuild.map { it.file("LICENSE-draco") }

val configureDracoNative = tasks.register<Exec>("configureDracoNative") {
    inputs.dir(nativeSource)
    inputs.property("dracoSourceDir", dracoSource.orElse(""))
    dracoSource.orNull?.let { inputs.dir(it) }
    outputs.files(nativeBuild.map { it.file("CMakeCache.txt") }, nativeLicense)

    doFirst {
        val javaHome = jdk.get().metadata.installationPath.asFile.absolutePath
        val source = dracoSource.orNull?.let { file(it).absolutePath }.orEmpty()
        check(platform != "unsupported") { "Unsupported Draco build platform: $osName ${System.getProperty("os.arch")}" }
        val generator = System.getenv("CMAKE_GENERATOR")
        val target = when {
            hostOs == "windows" && (generator.isNullOrEmpty() || generator.startsWith("Visual Studio")) ->
                listOf("-A", if (hostArch == "aarch64") "ARM64" else "x64")
            hostOs == "macos" -> listOf("-DCMAKE_OSX_ARCHITECTURES=${if (hostArch == "aarch64") "arm64" else "x86_64"}")
            else -> emptyList()
        }
        commandLine(listOf("cmake", "-S", nativeSource.asFile.absolutePath, "-B", nativeBuild.get().asFile.absolutePath,
            "-DCMAKE_BUILD_TYPE=Release", "-DJAVA_HOME=$javaHome", "-DFETCHCONTENT_SOURCE_DIR_DRACO=$source") + target)
    }
}

val buildDracoNative = tasks.register<Exec>("buildDracoNative") {
    dependsOn(configureDracoNative)
    inputs.dir(nativeSource)
    inputs.files(configureDracoNative)
    dracoSource.orNull?.let { inputs.dir(it) }
    outputs.file(nativeBuild.map { it.file("lib/$nativeLibrary") })

    commandLine("cmake", "--build", nativeBuild.get().asFile.absolutePath, "--config", "Release",
        "--target", "jgltf_draco", "--parallel", "4")
}

tasks.register<Sync>("stageDracoNative") {
    description = "Stages the host JNI library for assembly of the universal Draco JAR."
    into(layout.buildDirectory.dir("draco-native/$platform"))
    from(buildDracoNative)
    dependsOn(configureDracoNative)
    from(nativeLicense)
}

if (bundledNatives == null) {
    tasks.processResources {
        from(buildDracoNative) { into("native/$platform") }
        dependsOn(configureDracoNative)
        from(nativeLicense) { into("META-INF") }
    }
} else {
    val libraries = libraryNames.flatMap { (os, name) ->
        listOf("amd64", "aarch64").map { arch -> "$os-$arch" to bundledNatives.resolve("$os-$arch/$name") }
    }
    val license = bundledNatives.resolve("linux-amd64/LICENSE-draco")
    val verifyDracoNatives = tasks.register("verifyDracoNatives") {
        doLast {
            val missing = (libraries.map { it.second } + license).filter { !it.isFile || it.length() == 0L }
            check(missing.isEmpty()) { "Missing or empty Draco native inputs:\n${missing.joinToString("\n")}" }
        }
    }
    tasks.processResources {
        dependsOn(verifyDracoNatives)
        for ((target, library) in libraries) {
            from(library) { into("native/$target") }
        }
        from(license) { into("META-INF") }
    }
    tasks.jar { archiveClassifier.set("universal") }
}

tasks.test {
    useJUnitPlatform()
    javaLauncher.set(jdk)
    if (bundledNatives != null) {
        val universalJar = tasks.jar
        dependsOn(universalJar)
        classpath = (classpath - sourceSets.main.get().output) + files(universalJar)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}
