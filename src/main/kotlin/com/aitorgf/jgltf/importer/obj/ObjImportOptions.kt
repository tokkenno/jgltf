package com.aitorgf.jgltf.importer.obj

/**
 * Configures how an OBJ model and its MTL materials are translated to glTF 2.0.
 *
 * @property upAxis axis that points up in the source model; geometry is rotated so that +Y is up.
 * @property doubleSided marks every material as double sided. Transparent materials are always double sided.
 * @property packTextures decodes images to combine `map_d` with `map_Kd` and `map_Pm` with `map_Pr`, and to
 * transcode formats other than PNG and JPEG that the JVM can decode. When false, only PNG and JPEG files
 * are embedded as they are and maps that would need packing are reported and skipped.
 */
data class ObjImportOptions @JvmOverloads constructor(
    val upAxis: UpAxis = UpAxis.Y,
    val doubleSided: Boolean = false,
    val packTextures: Boolean = true,
)
