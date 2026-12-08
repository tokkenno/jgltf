package com.aitorgf.jgltf.model.texture

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes encoded image data addressed by URI or stored in a buffer view. */
class Image internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var uri by string()
    var mimeType by string()
    var bufferView by ref(document.bufferViews)
    /** Returns a copy of the encoded image data from its URI or buffer view. */
    @Throws(java.io.IOException::class)
    fun readBytes(): ByteArray = document.readImage(this)
}
