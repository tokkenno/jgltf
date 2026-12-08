package com.aitorgf.jgltf.model.animation

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Associates keyframe times and output values with an interpolation mode. */
class AnimationSampler internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var input by ref(document.accessors)
    var output by ref(document.accessors)
    var interpolation by enum(Interpolation.entries.toTypedArray())
}
