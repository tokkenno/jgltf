package com.aitorgf.jgltf.importer.obj

/**
 * Collects the groups of one OBJ object (`o`).
 *
 * @property name object name, or null for geometry outside any object until default names are assigned.
 */
internal class ObjNode(var name: String?) {
    val meshes = mutableListOf<ObjMesh>()

    /** Returns the mesh for a group name in this object, reusing a group that was declared before. */
    fun mesh(name: String?): ObjMesh = meshes.firstOrNull { it.name == name } ?: ObjMesh(name).also(meshes::add)
}
