package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.mesh.Mesh
import java.util.function.Predicate

/**
 * Configures [MeshSimplifier]. The defaults reproduce texdeci, which reduces every mesh to half of its
 * triangles with the quadric edge collapse of MeshLab.
 *
 * @property ratio fraction of the triangles of each mesh to keep, between 0 and 1.
 * @property targetTriangles total triangles to keep in the document, shared between the meshes in proportion
 * to their triangles. It replaces [ratio] when set.
 * @property maxError largest quadric error that a collapse may introduce. Collapses above it are skipped, so
 * the result may keep more triangles than the target. The error is a sum of squared distances to the
 * original planes, in squared model units.
 * @property qualityThreshold triangles whose quality (twice the area divided by the squared longest edge, at
 * most √3/2) falls below this value make a collapse more expensive in proportion.
 * @property textureWeight extra cost of collapsing vertices on texture seams and hard edges: the cost is
 * multiplied by `1 + textureWeight × (extra attribute sets of both vertices)`.
 * @property boundaryWeight weight of the planes that keep open borders in place.
 * @property preserveBoundary keeps every vertex of an open border.
 * @property optimalPlacement moves each collapsed vertex to the point of least error. When false, it stays at
 * the endpoint with less error, so the result uses a subset of the original positions.
 * @property normalCheck heavily penalizes collapses that turn a triangle more than 90 degrees.
 * @property planarQuadric adds weak planes along every edge, which improves the triangles of flat areas.
 * @property meshFilter selects the meshes to simplify; every mesh when null.
 */
data class SimplifyOptions @JvmOverloads constructor(
    val ratio: Double = 0.5,
    val targetTriangles: Int? = null,
    val maxError: Double = Double.POSITIVE_INFINITY,
    val qualityThreshold: Double = 0.3,
    val textureWeight: Double = 1.0,
    val boundaryWeight: Double = 1.0,
    val preserveBoundary: Boolean = false,
    val optimalPlacement: Boolean = true,
    val normalCheck: Boolean = false,
    val planarQuadric: Boolean = false,
    val meshFilter: Predicate<Mesh>? = null,
) {
    init {
        require(ratio in 0.0..1.0) { "ratio must be between 0 and 1" }
        require(targetTriangles == null || targetTriangles >= 0) { "targetTriangles must not be negative" }
        require(maxError >= 0) { "maxError must not be negative" }
        require(qualityThreshold >= 0) { "qualityThreshold must not be negative" }
        require(textureWeight >= 0) { "textureWeight must not be negative" }
        require(boundaryWeight >= 0) { "boundaryWeight must not be negative" }
    }
}
