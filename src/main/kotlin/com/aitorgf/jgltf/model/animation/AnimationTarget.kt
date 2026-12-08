package com.aitorgf.jgltf.model.animation

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Identifies the node and property animated by a channel. */
class AnimationTarget internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var node by ref(document.nodes)
    var path by enum(AnimationPath.entries.toTypedArray())
}
