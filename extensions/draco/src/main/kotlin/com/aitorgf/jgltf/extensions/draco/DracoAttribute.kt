package com.aitorgf.jgltf.extensions.draco

import com.aitorgf.jgltf.model.accessor.ComponentType

/** Stores a Draco attribute's raw component values in decoded point order. */
internal data class DracoAttribute(
    val width: Int,
    val componentType: ComponentType,
    val normalized: Boolean,
    val values: DoubleArray,
)
