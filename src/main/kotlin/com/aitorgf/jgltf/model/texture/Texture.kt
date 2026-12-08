package com.aitorgf.jgltf.model.texture

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Connects an image to an optional texture sampler. */
class Texture internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var sampler by ref(document.samplers)
    var source by ref(document.images)
}
