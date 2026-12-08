package com.aitorgf.jgltf.model.scene

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Lists the root nodes of a glTF scene. */
class Scene internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var nodes by refs(document.nodes)
}
