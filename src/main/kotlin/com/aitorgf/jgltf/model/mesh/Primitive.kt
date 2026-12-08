package com.aitorgf.jgltf.model.mesh

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes one draw operation with attributes, optional indices, and morph targets. */
class Primitive internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var attributes by refMap(document.accessors)
    var indices by ref(document.accessors)
    var material by ref(document.materials)
    var mode by code(PrimitiveMode.entries.toTypedArray(), PrimitiveMode::id)
    val targets = children("targets", ::MorphTarget)
}
