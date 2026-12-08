package com.aitorgf.jgltf.model.camera

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Holds the field of view, aspect ratio, and clipping planes of a perspective camera. */
class Perspective internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var aspectRatio by number()
    var yfov by number()
    var znear by number()
    var zfar by number()
}
