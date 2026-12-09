package com.aitorgf.jgltf.io

import com.aitorgf.jgltf.api.GltfFormat
import com.aitorgf.jgltf.internal.codec.v1.Glb1
import com.aitorgf.jgltf.model.GltfVersion
import java.io.OutputStream

/** Holds serialized JSON and optional binary data until they are written to the destination. */
internal class PreparedGltf(
    private val format: GltfFormat,
    private val json: BinaryPayload,
    private val bin: BinaryPayload? = null,
    private val chunk: GlbBinaryChunk? = null,
    private val version: GltfVersion = GltfVersion.V2_0,
) {
    /** Emits the selected container to the supplied stream. */
    fun writeTo(output: OutputStream) {
        when {
            format == GltfFormat.GLTF -> json.writeTo(output)
            version == GltfVersion.V1_0 -> Glb1.write(output, json, bin)
            else -> Glb.write(output, json, chunk)
        }
    }
}
