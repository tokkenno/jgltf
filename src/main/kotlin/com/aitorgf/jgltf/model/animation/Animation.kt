package com.aitorgf.jgltf.model.animation

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Groups channels and their local samplers into one animation. */
class Animation internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    val samplers = children("samplers", ::AnimationSampler)
    val channels = children("channels") { document, node -> AnimationChannel(document, node, samplers) }
}
