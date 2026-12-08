package com.aitorgf.jgltf.importer.obj

import kotlin.math.abs
import kotlin.math.max

/** Splits planar or nearly planar polygons, convex or concave, into triangles by ear clipping. */
internal object PolygonTriangulator {
    /**
     * Triangulates a polygon given as consecutive x, y, z coordinates.
     *
     * The polygon is projected onto the coordinate plane where its area is largest. Every triangle keeps
     * the winding order of the polygon. Collinear vertices are dropped and self-intersecting remainders
     * are closed with a fan.
     *
     * @return indices into the polygon's vertices, three per triangle, or an empty array if the polygon
     * has no area.
     */
    fun triangulate(points: DoubleArray): IntArray {
        val count = points.size / 3
        var nx = 0.0
        var ny = 0.0
        var nz = 0.0
        for (i in 0 until count) {
            val j = (i + 1) % count
            nx += (points[3 * i + 1] - points[3 * j + 1]) * (points[3 * i + 2] + points[3 * j + 2])
            ny += (points[3 * i + 2] - points[3 * j + 2]) * (points[3 * i] + points[3 * j])
            nz += (points[3 * i] - points[3 * j]) * (points[3 * i + 1] + points[3 * j + 1])
        }
        val (uAxis, vAxis) = when {
            abs(nz) >= abs(nx) && abs(nz) >= abs(ny) -> 0 to 1
            abs(nx) >= abs(ny) -> 1 to 2
            else -> 2 to 0
        }
        val u = DoubleArray(count) { points[3 * it + uAxis] }
        val v = DoubleArray(count) { points[3 * it + vAxis] }
        val area = (0 until count).sumOf { i -> val j = (i + 1) % count; u[i] * v[j] - u[j] * v[i] }
        val extent = max(u.max() - u.min(), v.max() - v.min())
        val epsilon = extent * extent * 1e-12
        if (!area.isFinite() || abs(area) <= epsilon) return IntArray(0)
        val orientation = if (area > 0) 1.0 else -1.0

        /** Returns the oriented double area of triangle (a, b, c); positive means the polygon's winding. */
        fun turn(a: Int, b: Int, c: Int) = orientation * ((u[b] - u[a]) * (v[c] - v[a]) - (u[c] - u[a]) * (v[b] - v[a]))

        /** Tells whether vertex [p] lies inside or on triangle (a, b, c) without being one of its corners. */
        fun blocks(p: Int, a: Int, b: Int, c: Int): Boolean {
            if (u[p] == u[a] && v[p] == v[a] || u[p] == u[b] && v[p] == v[b] || u[p] == u[c] && v[p] == v[c]) return false
            return turn(a, b, p) >= -epsilon && turn(b, c, p) >= -epsilon && turn(c, a, p) >= -epsilon
        }

        val remaining = MutableList(count) { it }
        val triangles = IntArrayBuilder()
        while (remaining.size > 3) {
            val size = remaining.size
            val ear = (0 until size).firstOrNull { k ->
                val a = remaining[(k + size - 1) % size]
                val b = remaining[k]
                val c = remaining[(k + 1) % size]
                turn(a, b, c) > epsilon && remaining.none { it != a && it != b && it != c && blocks(it, a, b, c) }
            }
            if (ear != null) {
                triangles.add(remaining[(ear + size - 1) % size])
                triangles.add(remaining[ear])
                triangles.add(remaining[(ear + 1) % size])
                remaining.removeAt(ear)
                continue
            }
            val flat = (0 until size).firstOrNull { k ->
                abs(turn(remaining[(k + size - 1) % size], remaining[k], remaining[(k + 1) % size])) <= epsilon
            }
            if (flat != null) {
                remaining.removeAt(flat)
                continue
            }
            for (i in 1 until size - 1) {
                triangles.add(remaining[0])
                triangles.add(remaining[i])
                triangles.add(remaining[i + 1])
            }
            return triangles.toArray()
        }
        if (remaining.size == 3 && abs(turn(remaining[0], remaining[1], remaining[2])) > epsilon) {
            remaining.forEach(triangles::add)
        }
        return triangles.toArray()
    }
}
