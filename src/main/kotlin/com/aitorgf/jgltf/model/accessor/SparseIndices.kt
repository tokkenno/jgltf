package com.aitorgf.jgltf.model.accessor

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Locates the packed unsigned indices of sparse overrides. */
class SparseIndices internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var bufferView by ref(document.bufferViews)
    var byteOffset by int()
    var componentType by code(ComponentType.entries.toTypedArray(), ComponentType::id)
}
