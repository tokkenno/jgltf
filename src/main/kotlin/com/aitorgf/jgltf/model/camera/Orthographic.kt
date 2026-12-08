package com.aitorgf.jgltf.model.camera

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Holds the magnification and clipping planes of an orthographic camera. */
class Orthographic internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var xmag by number()
    var ymag by number()
    var znear by number()
    var zfar by number()
}
