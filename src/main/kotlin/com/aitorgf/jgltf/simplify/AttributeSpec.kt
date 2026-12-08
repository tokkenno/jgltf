package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType

/**
 * One vertex attribute of a primitive, other than the base `POSITION`, and its place in the vertex record.
 *
 * @property name attribute semantic.
 * @property target morph target index, or -1 for a base attribute.
 * @property kind how values are combined on collapse.
 * @property type accessor type, which gives the component count.
 * @property componentType component type to write back.
 * @property normalized whether integer components are normalized.
 * @property bounds whether the source accessor had `min` and `max`, which are then recomputed.
 * @property source accessor that held the attribute, whose name is kept.
 * @property offset first component of the attribute in the vertex record.
 */
internal data class AttributeSpec(
    val name: String,
    val target: Int,
    val kind: AttributeKind,
    val type: AccessorType,
    val componentType: ComponentType,
    val normalized: Boolean,
    val bounds: Boolean,
    val source: Accessor,
    val offset: Int,
) {
    /** Number of components of one value. */
    val components: Int get() = type.componentCount
}
