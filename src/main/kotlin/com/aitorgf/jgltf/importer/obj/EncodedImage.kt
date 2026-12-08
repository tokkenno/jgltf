package com.aitorgf.jgltf.importer.obj

/**
 * An image ready to be stored in a glTF buffer view.
 *
 * @property bytes PNG or JPEG data.
 * @property mimeType `image/png` or `image/jpeg`.
 */
internal class EncodedImage(val bytes: ByteArray, val mimeType: String)
