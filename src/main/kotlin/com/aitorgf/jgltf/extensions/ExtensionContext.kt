package com.aitorgf.jgltf.extensions

import com.aitorgf.jgltf.model.GltfDocument
import com.fasterxml.jackson.databind.node.ObjectNode

/** Identifies an extension occurrence, its owner, and its payload using a JSON Pointer. */
data class ExtensionContext(
    val document: GltfDocument,
    val name: String,
    val path: String,
    val owner: ObjectNode,
    val payload: ObjectNode,
)
