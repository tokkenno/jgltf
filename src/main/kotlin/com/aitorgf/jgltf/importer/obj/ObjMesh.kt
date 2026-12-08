package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.mesh.PrimitiveMode

/**
 * Collects the primitives of one OBJ group (`g`).
 *
 * @property name group name, or null for faces outside any group until default names are assigned.
 */
internal class ObjMesh(var name: String?) {
    val primitives = mutableListOf<ObjPrimitive>()

    /** Returns the primitive that accepts faces with these properties, creating it if necessary. */
    fun primitive(material: String?, mode: PrimitiveMode, hasUv: Boolean, hasNormal: Boolean, hasColor: Boolean) =
        primitives.firstOrNull { it.matches(material, mode, hasUv, hasNormal, hasColor) }
            ?: ObjPrimitive(material, mode, hasUv, hasNormal, hasColor).also(primitives::add)
}
