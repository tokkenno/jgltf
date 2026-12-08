package com.aitorgf.jgltf.importer.obj

import com.aitorgf.jgltf.model.mesh.PrimitiveMode

/**
 * Accumulates the de-indexed vertices and the indices of faces that share material, mode and attributes.
 *
 * @property material material name from `usemtl`, or null when none is active.
 * @property mode primitive topology: triangles for faces, lines for `l` and points for `p`.
 * @property hasUv whether every vertex carries a texture coordinate.
 * @property hasNormal whether every vertex carries a normal.
 * @property hasColor whether every vertex position carries a color.
 */
internal class ObjPrimitive(
    val material: String?,
    val mode: PrimitiveMode,
    val hasUv: Boolean,
    val hasNormal: Boolean,
    val hasColor: Boolean,
) {
    /** Vertex positions, three values per vertex, already rotated to +Y up. */
    val positions = FloatArrayBuilder()

    /** Unit normals, three values per vertex, empty unless [hasNormal]. */
    val normals = FloatArrayBuilder()

    /** Texture coordinates with V flipped to the glTF convention, two values per vertex, empty unless [hasUv]. */
    val uvs = FloatArrayBuilder()

    /** RGB vertex colors, three values per vertex, empty unless [hasColor]. */
    val colors = FloatArrayBuilder()

    /** Vertex indices, grouped according to [mode]. */
    val indices = IntArrayBuilder()
    private val vertices = VertexIndexMap()

    /** Number of distinct vertices stored so far. */
    val vertexCount: Int get() = positions.size / 3

    /** Tells whether faces with the given material, mode and attributes belong to this primitive. */
    fun matches(material: String?, mode: PrimitiveMode, hasUv: Boolean, hasNormal: Boolean, hasColor: Boolean) =
        this.material == material && this.mode == mode && this.hasUv == hasUv &&
            this.hasNormal == hasNormal && this.hasColor == hasColor

    /**
     * Returns the index of the vertex with these zero-based source indices (-1 for an unused attribute), or
     * -1 after reserving the next index for it; the caller must then append its attribute values.
     */
    fun existingVertex(position: Int, uv: Int, normal: Int): Int = vertices.putIfAbsent(position, uv, normal, vertexCount)
}
