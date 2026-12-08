package com.aitorgf.jgltf.model.texture

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** References a texture and coordinate set, with parameters specific to its material slot. */
class TextureInfo internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var index by ref(document.textures)
    var texCoord by int()
    var scale by number()
    var strength by number()
}
