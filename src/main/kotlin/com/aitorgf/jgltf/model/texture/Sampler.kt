package com.aitorgf.jgltf.model.texture

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Collects texture filtering and wrapping settings. */
class Sampler internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var magFilter by code(MagFilter.entries.toTypedArray(), MagFilter::id)
    var minFilter by code(MinFilter.entries.toTypedArray(), MinFilter::id)
    var wrapS by code(WrapMode.entries.toTypedArray(), WrapMode::id)
    var wrapT by code(WrapMode.entries.toTypedArray(), WrapMode::id)
}
