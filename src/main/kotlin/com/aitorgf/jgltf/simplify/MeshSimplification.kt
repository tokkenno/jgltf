package com.aitorgf.jgltf.simplify

/**
 * Describes the simplification of one mesh.
 *
 * @property mesh index of the mesh in the document.
 * @property trianglesBefore triangles of the simplified primitives before simplifying.
 * @property trianglesAfter triangles left.
 * @property verticesBefore glTF vertices of the simplified primitives before simplifying.
 * @property verticesAfter glTF vertices left.
 * @property maxError largest quadric error of the collapses performed, in squared model units.
 */
data class MeshSimplification(
    val mesh: Int,
    val trianglesBefore: Int,
    val trianglesAfter: Int,
    val verticesBefore: Int,
    val verticesAfter: Int,
    val maxError: Double,
)
