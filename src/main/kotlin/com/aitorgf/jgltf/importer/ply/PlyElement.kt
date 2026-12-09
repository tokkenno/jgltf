package com.aitorgf.jgltf.importer.ply

/** Describes one group of [count] records, with properties in their on-disk order. */
internal class PlyElement(val name: String, val count: Int) {
    val properties = mutableListOf<PlyProperty>()
}
