package com.aitorgf.jgltf.model

import com.fasterxml.jackson.databind.node.ObjectNode

/** Adds the optional display name shared by named glTF objects. */
open class NamedElement internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var name by string()
}
