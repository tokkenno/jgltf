package com.aitorgf.jgltf.extensions.draco

/** Holds a Draco bitstream and the unique attribute IDs assigned by its encoder. */
internal data class DracoEncodedMesh(val bytes: ByteArray, val ids: Map<String, Int>)
