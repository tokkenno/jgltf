package com.aitorgf.jgltf.importer.obj

/**
 * Geometry parsed from an OBJ file, before materials are loaded.
 *
 * @property nodes non-empty objects with unique names, each with at least one non-empty mesh.
 * @property libraries `mtllib` references in order of appearance, without duplicates.
 * @property usesMaterials whether the file contains any `usemtl` statement.
 */
internal class ObjModel(val nodes: List<ObjNode>, val libraries: List<String>, val usesMaterials: Boolean)
