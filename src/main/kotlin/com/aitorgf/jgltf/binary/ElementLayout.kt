package com.aitorgf.jgltf.binary

import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType

/** Computes component offsets and padding for scalar, vector, and matrix elements. */
internal class ElementLayout(val type: AccessorType, val component: ComponentType) {
    private val columnBytes = type.rows * component.byteSize
    private val columnStride = if (type.columns == 1) columnBytes else (columnBytes + 3) and -4
    val stride = columnStride * type.columns
    // Final matrix padding may be omitted at the end of the buffer view.
    val byteLength = columnStride * (type.columns - 1) + columnBytes
    val alignment = if (type.columns == 1) component.byteSize else 4

    /** Returns the byte offset of a logical component, accounting for matrix-column padding. */
    fun offset(componentIndex: Int): Int =
        componentIndex / type.rows * columnStride + componentIndex % type.rows * component.byteSize
}
