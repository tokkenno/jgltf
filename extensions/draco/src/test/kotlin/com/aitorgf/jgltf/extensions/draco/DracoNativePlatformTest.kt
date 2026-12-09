package com.aitorgf.jgltf.extensions.draco

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Checks the resource naming contract between the JVM loader and the universal JAR. */
class DracoNativePlatformTest {
    /** Resolves all six supported targets and the common JVM architecture aliases. */
    @Test
    fun supportedPlatforms() {
        val targets = mapOf(
            "Linux" to ("linux" to "libjgltf_draco.so"),
            "Windows 11" to ("windows" to "jgltf_draco.dll"),
            "Mac OS X" to ("macos" to "libjgltf_draco.dylib"),
            "Darwin" to ("macos" to "libjgltf_draco.dylib"),
        )
        val architectures = mapOf(
            "amd64" to "amd64", "x86_64" to "amd64", "X64" to "amd64",
            "aarch64" to "aarch64", "ARM64" to "aarch64",
        )
        for ((osName, target) in targets) {
            val (os, file) = target
            for ((architecture, canonical) in architectures) {
                assertEquals("/native/$os-$canonical/$file", DracoNativePlatform.resourcePath(osName, architecture))
            }
        }
    }

    /** Leaves unsupported hosts to the external java.library.path lookup. */
    @Test
    fun unsupportedPlatforms() {
        assertNull(DracoNativePlatform.resourcePath("FreeBSD", "amd64"))
        assertNull(DracoNativePlatform.resourcePath("Linux", "arm"))
    }
}
