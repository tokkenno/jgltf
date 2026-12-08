package com.aitorgf.jgltf.model.camera

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Selects the projection and parameters used by a node camera. */
class Camera internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var type by enum(CameraType.entries.toTypedArray())
    val orthographic by child(::Orthographic)
    /** Gets or creates the orthographic projection parameters. */
    fun editOrthographic(): Orthographic = editChild("orthographic", ::Orthographic)
    val perspective by child(::Perspective)
    /** Gets or creates the perspective projection parameters. */
    fun editPerspective(): Perspective = editChild("perspective", ::Perspective)
}
