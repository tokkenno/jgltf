package com.aitorgf.jgltf.importer.obj

import java.net.URI

/**
 * A texture map statement from an MTL file, with the options that have a glTF equivalent.
 *
 * @property candidates URIs to try for the image, from [ObjPaths.candidates].
 * @property reference file name as written in the MTL file.
 * @property source MTL resource that declares the map.
 * @property line one-based line of the declaration.
 * @property clamp whether `-clamp on` was given; the texture then uses clamp-to-edge wrapping.
 * @property bumpScale value of `-bm`, used as the normal texture scale.
 * @property channel channel selected with `-imfchan`, or null for the default of the slot.
 * @property offset `-o` offset in U and V, before conversion to glTF texture coordinates.
 * @property scale `-s` scale in U and V.
 */
internal class MtlTexture(
    val candidates: List<URI>,
    val reference: String,
    val source: String,
    val line: Int,
    val clamp: Boolean,
    val bumpScale: Double?,
    val channel: TextureChannel?,
    val offset: DoubleArray,
    val scale: DoubleArray,
) {
    /** Identifies the image independently of the options, for detecting maps that share a file. */
    val key: String get() = candidates.firstOrNull()?.toString() ?: reference
}
