package com.aitorgf.jgltf.extensions.draco

/** Decoded Draco geometry with glTF semantics, triangle indices, and optional per-face material names. */
internal data class DracoMeshData(
    val attributes: Map<String, DracoAttribute>,
    val indices: IntArray,
    val materials: List<String> = emptyList(),
) {
    val pointCount: Int get() = attributes.getValue("POSITION").values.size / 3

    /** Extracts triangles in [faces] and compacts all vertex attributes into their new index order. */
    fun selectFaces(faces: List<Int>): DracoMeshData {
        val points = linkedMapOf<Int, Int>()
        val indices = IntArray(faces.size * 3) { index ->
            val old = indices[faces[index / 3] * 3 + index % 3]
            points.getOrPut(old) { points.size }
        }
        val attributes = attributes.mapValues { (_, attribute) ->
            val values = DoubleArray(points.size * attribute.width)
            for ((old, new) in points) {
                val start = old * attribute.width
                attribute.values.copyInto(values, new * attribute.width, start, start + attribute.width)
            }
            attribute.copy(values = values)
        }
        return DracoMeshData(attributes, indices)
    }
}
