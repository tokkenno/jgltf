package com.aitorgf.jgltf.model.accessor

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes the shape, component type, and storage of a typed array of glTF data. */
class Accessor internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var bufferView by ref(document.bufferViews)
    var byteOffset by int()
    var componentType by code(ComponentType.entries.toTypedArray(), ComponentType::id)
    var normalized by boolean()
    var count by int()
    var type by enum(AccessorType.entries.toTypedArray())
    var min by numbers()
    var max by numbers()
    val sparse by child(::SparseAccessor)
    /** Gets or creates the sparse override descriptor. */
    fun editSparse(): SparseAccessor = editChild("sparse", ::SparseAccessor)
    /** Reads components in glTF order, applying normalization and sparse overrides. */
    @Throws(java.io.IOException::class)
    fun readComponents(): DoubleArray = com.aitorgf.jgltf.binary.AccessorReader.read(this)

    /** Reads the stored component values in glTF order, applying sparse overrides and preserving integer values. */
    @Throws(java.io.IOException::class)
    fun readRawComponents(): DoubleArray = com.aitorgf.jgltf.binary.AccessorReader.read(this, normalize = false)
}
