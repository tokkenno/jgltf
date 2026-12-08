package com.aitorgf.jgltf.model.buffer

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Identifies a byte range in a buffer and its optional element stride and target. */
class BufferView internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var buffer by ref(document.buffers)
    var byteOffset by int()
    var byteLength by int()
    var byteStride by int()
    var target by code(BufferTarget.entries.toTypedArray(), BufferTarget::id)
}
