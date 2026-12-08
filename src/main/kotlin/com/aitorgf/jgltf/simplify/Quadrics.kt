package com.aitorgf.jgltf.simplify

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Operations on error quadrics stored in flat `DoubleArray`s, after Garland and Heckbert (1997, 1998).
 *
 * A quadric of dimension n gives the error `xᵀAx + 2bᵀx + c` of a point x. It is stored as the upper
 * triangle of the symmetric matrix A row by row, then b and then c: 10 values for the geometric quadric of a
 * vertex (x, y, z) and 21 for the quadric of a vertex with texture coordinates (x, y, z, u, v).
 */
internal object Quadrics {
    /** Values of a three-dimensional quadric. */
    const val SIZE3 = 10

    /** Values of a five-dimensional quadric. */
    const val SIZE5 = 21

    private val index3 = upperIndex(3)
    private val index5 = upperIndex(5)

    /** Returns the position of each matrix entry in the upper-triangle storage of an [n]-dimensional quadric. */
    private fun upperIndex(n: Int): Array<IntArray> {
        val table = Array(n) { IntArray(n) }
        var next = 0
        for (i in 0 until n) for (j in i until n) {
            table[i][j] = next
            table[j][i] = next
            next++
        }
        return table
    }

    /** Returns the storage index of the matrix entry (i, j) of a five-dimensional quadric. */
    fun a5(i: Int, j: Int): Int = index5[i][j]

    /** Returns the storage index of the i-th component of b in a quadric of dimension [n]. */
    fun b(n: Int, i: Int): Int = n * (n + 1) / 2 + i

    /**
     * Adds `weight` times the quadric of the plane through three points of dimension [n] (3 or 5) to [out]
     * at [offset]. The error of that quadric is the squared distance to the plane spanned by the triangle.
     *
     * @param points the three points one after another, `3 × n` values.
     * @return false, adding nothing, if the triangle is degenerate in this space.
     */
    fun addPlane(n: Int, points: DoubleArray, out: DoubleArray, offset: Int, weight: Double = 1.0): Boolean {
        val e1 = DoubleArray(n)
        val e2 = DoubleArray(n)
        var l1 = 0.0
        for (i in 0 until n) {
            e1[i] = points[n + i] - points[i]
            l1 += e1[i] * e1[i]
        }
        if (l1 <= 0.0) return false
        l1 = sqrt(l1)
        var dot = 0.0
        var l2 = 0.0
        for (i in 0 until n) {
            e1[i] /= l1
            e2[i] = points[2 * n + i] - points[i]
            l2 += e2[i] * e2[i]
            dot += e2[i] * e1[i]
        }
        val reference = sqrt(l2)
        l2 = 0.0
        for (i in 0 until n) {
            e2[i] -= dot * e1[i]
            l2 += e2[i] * e2[i]
        }
        l2 = sqrt(l2)
        if (l2 <= 1e-12 * reference || l2 == 0.0) return false
        for (i in 0 until n) e2[i] /= l2
        var pe1 = 0.0
        var pe2 = 0.0
        var pp = 0.0
        for (i in 0 until n) {
            pe1 += points[i] * e1[i]
            pe2 += points[i] * e2[i]
            pp += points[i] * points[i]
        }
        val index = if (n == 3) index3 else index5
        for (i in 0 until n) {
            for (j in i until n) {
                val identity = if (i == j) 1.0 else 0.0
                out[offset + index[i][j]] += weight * (identity - e1[i] * e1[j] - e2[i] * e2[j])
            }
            out[offset + b(n, i)] += weight * (pe1 * e1[i] + pe2 * e2[i] - points[i])
        }
        out[offset + b(n, n)] += weight * (pp - pe1 * pe1 - pe2 * pe2)
        return true
    }

    /** Adds [size] values of [source] at [sourceOffset] to [target] at [targetOffset]. */
    fun add(target: DoubleArray, targetOffset: Int, source: DoubleArray, sourceOffset: Int, size: Int, scale: Double = 1.0) {
        for (i in 0 until size) target[targetOffset + i] += scale * source[sourceOffset + i]
    }

    /**
     * Adds `scale` times a geometric quadric to the (x, y, z) part of a five-dimensional quadric, so that its
     * error does not depend on the texture coordinates.
     */
    fun addLifted(q5: DoubleArray, offset5: Int, q3: DoubleArray, offset3: Int, scale: Double = 1.0) {
        for (i in 0 until 3) {
            for (j in i until 3) q5[offset5 + index5[i][j]] += scale * q3[offset3 + index3[i][j]]
            q5[offset5 + b(5, i)] += scale * q3[offset3 + b(3, i)]
        }
        q5[offset5 + b(5, 5)] += scale * q3[offset3 + b(3, 3)]
    }

    /** Returns the error of a five-dimensional quadric at the point stored in [x] from [xOffset]. */
    fun error5(q: DoubleArray, offset: Int, x: DoubleArray, xOffset: Int = 0): Double {
        var result = q[offset + b(5, 5)]
        for (i in 0 until 5) {
            val xi = x[xOffset + i]
            result += 2 * q[offset + b(5, i)] * xi + q[offset + index5[i][i]] * xi * xi
            for (j in i + 1 until 5) result += 2 * q[offset + index5[i][j]] * xi * x[xOffset + j]
        }
        return result
    }

    /** Returns the twice-area-over-squared-longest-edge quality of a triangle, between 0 and √3/2. */
    fun quality(p: DoubleArray): Double {
        val ax = p[3] - p[0]; val ay = p[4] - p[1]; val az = p[5] - p[2]
        val bx = p[6] - p[0]; val by = p[7] - p[1]; val bz = p[8] - p[2]
        val cx = ay * bz - az * by; val cy = az * bx - ax * bz; val cz = ax * by - ay * bx
        val doubleArea = sqrt(cx * cx + cy * cy + cz * cz)
        if (doubleArea == 0.0) return 0.0
        val dx = p[6] - p[3]; val dy = p[7] - p[4]; val dz = p[8] - p[5]
        val longest = maxOf(ax * ax + ay * ay + az * az, bx * bx + by * by + bz * bz, dx * dx + dy * dy + dz * dz)
        return if (longest == 0.0) 0.0 else doubleArea / longest
    }

    /** Returns whether every value is finite and the largest has magnitude below `1e300`. */
    fun finite(values: DoubleArray, count: Int): Boolean {
        for (i in 0 until count) if (!values[i].isFinite() || abs(values[i]) > 1e300) return false
        return true
    }
}
