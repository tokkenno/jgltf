package com.aitorgf.jgltf.model.scene

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Identifies a skeleton's joint nodes and its optional inverse bind matrices. */
class Skin internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var inverseBindMatrices by ref(document.accessors)
    var skeleton by ref(document.nodes)
    var joints by refs(document.nodes)
}
