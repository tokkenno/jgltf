package com.aitorgf.jgltf.model

/** Supported asset versions and their corresponding binary container versions. */
enum class GltfVersion(val assetVersion: String, internal val containerVersion: Int) {
    V1_0("1.0", 1),
    V2_0("2.0", 2),
}
