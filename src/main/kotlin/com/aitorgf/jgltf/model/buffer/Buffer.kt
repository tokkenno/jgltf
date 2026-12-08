package com.aitorgf.jgltf.model.buffer

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes one binary payload referenced by glTF buffer views. */
class Buffer internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var uri by string()
    var byteLength by int()
    /** Reads a copy of the declared bytes. */
    @Throws(java.io.IOException::class)
    fun readBytes(): ByteArray = document.readBuffer(this)
}
