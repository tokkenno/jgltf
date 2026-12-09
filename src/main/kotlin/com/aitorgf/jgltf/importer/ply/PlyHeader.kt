package com.aitorgf.jgltf.importer.ply

/** Holds the ordered body schema and the texture references in the order used by face texture indices. */
internal data class PlyHeader(val elements: List<PlyElement>, val textures: List<String>)
