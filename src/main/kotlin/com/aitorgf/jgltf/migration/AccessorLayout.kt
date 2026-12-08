package com.aitorgf.jgltf.migration

import com.fasterxml.jackson.databind.node.ObjectNode

/**
 * Byte layout of a migrated accessor inside its glTF 1.0 buffer view, used to move strides to buffer views.
 *
 * @property accessor migrated accessor, whose `bufferView` is updated when its view is split.
 * @property view index of the buffer view in the migrated document.
 * @property offset byte offset of the accessor in the view.
 * @property stride bytes between consecutive elements; equal to [elementSize] when tightly packed.
 * @property elementSize bytes of one element.
 * @property count number of elements.
 * @property vertex whether a mesh primitive uses the accessor as a vertex attribute.
 */
internal data class AccessorLayout(
    val accessor: ObjectNode,
    val view: Int,
    val offset: Int,
    val stride: Int,
    val elementSize: Int,
    val count: Int,
    val vertex: Boolean,
) {
    /** Returns the byte after the last element, relative to the view. */
    fun end(): Long = offset + stride.toLong() * (count - 1).coerceAtLeast(0) + elementSize
}
