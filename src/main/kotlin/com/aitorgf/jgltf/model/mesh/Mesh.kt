package com.aitorgf.jgltf.model.mesh

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Groups draw primitives and the mesh's default morph weights. */
class Mesh internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var weights by numbers()
    val primitives = children("primitives", ::Primitive)
}
