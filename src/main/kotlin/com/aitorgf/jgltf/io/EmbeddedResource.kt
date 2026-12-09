package com.aitorgf.jgltf.io

/** Describes a payload to serialize as a data URI in an output document. */
internal data class EmbeddedResource(val slice: BinarySlice, val mediaType: String)
