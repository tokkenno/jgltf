package com.aitorgf.jgltf.model.scene

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Represents a scene hierarchy entry with a local transform and optional attachments. */
class Node internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var children by refs(document.nodes)
    var mesh by ref(document.meshes)
    var camera by ref(document.cameras)
    var skin by ref(document.skins)
    var translation by numbers()
    var rotation by numbers()
    var scale by numbers()
    var matrix by numbers()
    var weights by numbers()
}
