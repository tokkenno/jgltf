plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
rootProject.name = "jgltf"

include(":jgltf-draco")
project(":jgltf-draco").projectDir = file("extensions/draco")
