package com.aitorgf.jgltf.importer.obj

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks ear clipping on convex, concave, collinear and degenerate polygons. */
class PolygonTriangulatorTest {
    /** Checks that a concave polygon that a fan would cover wrongly is split without overlaps or flips. */
    @Test
    fun `concave polygon keeps its area and winding`() {
        // L shape in the XY plane that starts at the reflex corner, where a fan leaves the polygon.
        val points = xy(1.0 to 1.0, 1.0 to 2.0, 0.0 to 2.0, 0.0 to 0.0, 2.0 to 0.0, 2.0 to 1.0)
        val triangles = PolygonTriangulator.triangulate(points)

        assertEquals(12, triangles.size)
        val areas = triangles.toList().chunked(3).map { signedArea(points, it) }
        assertTrue(areas.all { it > 0 }, "Every triangle keeps the counter-clockwise winding: $areas")
        assertEquals(3.0, areas.sum(), 1e-9)
    }

    /** Checks that clockwise input produces clockwise triangles. */
    @Test
    fun `clockwise polygon produces clockwise triangles`() {
        val points = xy(0.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0)
        val areas = PolygonTriangulator.triangulate(points).toList().chunked(3).map { signedArea(points, it) }

        assertEquals(2, areas.size)
        assertTrue(areas.all { it < 0 })
        assertEquals(-1.0, areas.sum(), 1e-9)
    }

    /** Checks that collinear vertices are dropped instead of producing zero-area triangles. */
    @Test
    fun `collinear vertices do not produce empty triangles`() {
        val points = xy(0.0 to 0.0, 0.5 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
        val areas = PolygonTriangulator.triangulate(points).toList().chunked(3).map { signedArea(points, it) }

        assertTrue(areas.all { abs(it) > 1e-9 })
        assertEquals(1.0, areas.sum(), 1e-9)
    }

    /** Checks that a polygon in a vertical plane is projected onto a plane where it has area. */
    @Test
    fun `vertical polygons are projected before clipping`() {
        val points = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0)
        assertEquals(6, PolygonTriangulator.triangulate(points).size)
    }

    /** Checks that a polygon without area produces no triangles. */
    @Test
    fun `degenerate polygon produces no triangles`() {
        val points = xy(0.0 to 0.0, 1.0 to 0.0, 2.0 to 0.0, 3.0 to 0.0)
        assertEquals(0, PolygonTriangulator.triangulate(points).size)
    }

    /** Builds x, y, z coordinates on the Z = 0 plane from (x, y) pairs. */
    private fun xy(vararg points: Pair<Double, Double>) =
        points.flatMap { listOf(it.first, it.second, 0.0) }.toDoubleArray()

    /** Returns the signed area of a triangle in the XY plane; positive means counter-clockwise. */
    private fun signedArea(points: DoubleArray, triangle: List<Int>): Double {
        val (a, b, c) = triangle
        return ((points[3 * b] - points[3 * a]) * (points[3 * c + 1] - points[3 * a + 1]) -
            (points[3 * c] - points[3 * a]) * (points[3 * b + 1] - points[3 * a + 1])) / 2
    }
}
