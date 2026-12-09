package com.aitorgf.jgltf.extensions.draco

/** Resolves the JNI resource for the platform of the running JVM. */
internal object DracoNativePlatform {
    /** Returns the absolute resource path for [osName] and [architecture], or null if they are unsupported. */
    fun resourcePath(osName: String, architecture: String): String? {
        val arch = when (architecture.lowercase()) {
            "amd64", "x86_64", "x64" -> "amd64"
            "aarch64", "arm64" -> "aarch64"
            else -> return null
        }
        val os = osName.lowercase()
        return when {
            os.startsWith("linux") -> "/native/linux-$arch/libjgltf_draco.so"
            os.startsWith("windows") -> "/native/windows-$arch/jgltf_draco.dll"
            os.startsWith("mac") || os == "darwin" -> "/native/macos-$arch/libjgltf_draco.dylib"
            else -> null
        }
    }
}
