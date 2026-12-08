package com.aitorgf.jgltf.model.accessor

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes the indices and values that override a subset of accessor elements. */
class SparseAccessor internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var count by int()
    val indices by child(::SparseIndices)
    /** Gets or creates the descriptor for sparse indices. */
    fun editIndices(): SparseIndices = editChild("indices", ::SparseIndices)
    val values by child(::SparseValues)
    /** Gets or creates the descriptor for sparse replacement values. */
    fun editValues(): SparseValues = editChild("values", ::SparseValues)
}
