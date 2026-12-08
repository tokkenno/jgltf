plugins {
    `java-library`
    `maven-publish`
    signing
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.dokka") version "2.3.0"
}

group = "com.aitorgf"
version = "1.0-SNAPSHOT"
description = "Kotlin/JVM library to read, edit, validate and write glTF 1.0 and 2.0, and to import Wavefront OBJ."

repositories {
    mavenCentral()
}

java {
    withSourcesJar()
}

/** Runnable Kotlin and Java examples. The tests run them so that they keep compiling and working. */
val examples: SourceSet = sourceSets.create("examples") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath + sourceSets.main.get().runtimeClasspath
}

sourceSets.test {
    compileClasspath += examples.output
    runtimeClasspath += examples.output
}

dependencies {
    api("com.fasterxml.jackson.core:jackson-databind:2.22.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(kotlin("test"))
}

/** Oldest Java version that can run the library. The JDK 25 toolchain compiles against its API. */
val minimumJava = 17

kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget(minimumJava.toString()))
        freeCompilerArgs.add("-Xjdk-release=$minimumJava")
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(minimumJava)
}

tasks.test {
    useJUnitPlatform()
    // -PtestJavaVersion=17 runs the tests on another installed Java version, such as the minimum one.
    providers.gradleProperty("testJavaVersion").orNull?.let { version ->
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(version)) })
    }
}

/**
 * Runs one example: `./gradlew runExample -Pexample=kotlin.CreateTriangle --args=build/examples`.
 * The example name is the class name below `com.aitorgf.jgltf.examples`.
 */
tasks.register<JavaExec>("runExample") {
    group = "examples"
    description = "Runs the example named by -Pexample, such as kotlin.CreateTriangle or java.ImportObj."
    classpath = examples.runtimeClasspath
    mainClass.set(providers.gradleProperty("example").map { "com.aitorgf.jgltf.examples.$it" })
}

dokka {
    moduleName.set("jgltf")
    dokkaSourceSets.named("main") {
        includes.from("docs/api.md")
    }
}

/** Packages the Dokka HTML reference as the javadoc artifact that Maven repositories expect. */
val javadocJar = tasks.register<Jar>("javadocJar") {
    archiveClassifier.set("javadoc")
    from(tasks.dokkaGeneratePublicationHtml)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "jgltf"
            from(components["java"])
            artifact(javadocJar)
            pom {
                name.set("jgltf")
                description.set(project.description)
                url.set("https://github.com/tokkenno/jgltf")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("tokkenno")
                        name.set("Aitor González Fernández")
                    }
                }
                scm {
                    url.set("https://github.com/tokkenno/jgltf")
                    connection.set("scm:git:https://github.com/tokkenno/jgltf.git")
                    developerConnection.set("scm:git:ssh://git@github.com/tokkenno/jgltf.git")
                }
            }
        }
    }
    repositories {
        // Local repository with the layout of Maven Central, ready to be zipped and uploaded.
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("staging-repository"))
        }
    }
}

signing {
    // Signing is enabled only when a key is supplied, for example through ORG_GRADLE_PROJECT_signingKey.
    val signingKey = providers.gradleProperty("signingKey").orNull
    if (signingKey != null) {
        useInMemoryPgpKeys(signingKey, providers.gradleProperty("signingPassword").orNull)
        sign(publishing.publications["maven"])
    }
}
