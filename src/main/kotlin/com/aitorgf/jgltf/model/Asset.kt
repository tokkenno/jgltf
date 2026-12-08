package com.aitorgf.jgltf.model

import com.fasterxml.jackson.databind.node.ObjectNode

/** Holds format compatibility and authoring metadata for a glTF document. */
class Asset internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var version by string()
    var minVersion by string()
    var generator by string()
    var copyright by string()
}
