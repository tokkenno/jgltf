package com.aitorgf.jgltf.simplify

import kotlin.math.abs

/**
 * Finds the points of least error of five-dimensional quadrics. It keeps its working arrays, so one
 * instance must not be shared between threads.
 */
internal class QuadricSolver {
    private val matrix = DoubleArray(5 * 6)

    /**
     * Writes to [out] the point (x, y, z, u, v) that minimizes the quadric at [offset] of [q].
     *
     * @return false when the matrix is singular, for example in flat areas with a continuous texture mapping,
     * or the solution is not finite; [out] is then undefined.
     */
    fun minimum(q: DoubleArray, offset: Int, out: DoubleArray, outOffset: Int = 0): Boolean {
        for (i in 0 until 5) {
            for (j in 0 until 5) matrix[i * 6 + j] = q[offset + Quadrics.a5(i, j)]
            matrix[i * 6 + 5] = -q[offset + Quadrics.b(5, i)]
        }
        if (!solve(5)) return false
        for (i in 0 until 5) out[outOffset + i] = matrix[i * 6 + 5]
        return (0 until 5).all { out[outOffset + it].isFinite() }
    }

    /**
     * Writes to `out[3..4]` the texture coordinates that minimize the quadric when the position is fixed to
     * `out[0..2]`.
     *
     * @return false when that two-by-two system is singular; `out[3..4]` is then undefined.
     */
    fun minimumTexture(q: DoubleArray, offset: Int, out: DoubleArray, outOffset: Int = 0): Boolean {
        for (i in 0 until 2) {
            val row = i + 3
            var rhs = -q[offset + Quadrics.b(5, row)]
            for (k in 0 until 3) rhs -= q[offset + Quadrics.a5(row, k)] * out[outOffset + k]
            matrix[i * 3 + 0] = q[offset + Quadrics.a5(row, 3)]
            matrix[i * 3 + 1] = q[offset + Quadrics.a5(row, 4)]
            matrix[i * 3 + 2] = rhs
        }
        val a = matrix[0]; val b = matrix[1]; val c = matrix[3]; val d = matrix[4]
        val determinant = a * d - b * c
        val scale = maxOf(abs(a), abs(b), abs(c), abs(d))
        if (scale == 0.0 || abs(determinant) <= 1e-10 * scale * scale) return false
        out[outOffset + 3] = (matrix[2] * d - b * matrix[5]) / determinant
        out[outOffset + 4] = (a * matrix[5] - c * matrix[2]) / determinant
        return out[outOffset + 3].isFinite() && out[outOffset + 4].isFinite()
    }

    /** Solves the augmented [n]-by-[n] system in [matrix] by Gaussian elimination with partial pivoting. */
    private fun solve(n: Int): Boolean {
        val width = n + 1
        var scale = 0.0
        for (i in 0 until n) for (j in 0 until n) scale = maxOf(scale, abs(matrix[i * width + j]))
        if (scale == 0.0) return false
        for (column in 0 until n) {
            var pivot = column
            for (row in column + 1 until n) {
                if (abs(matrix[row * width + column]) > abs(matrix[pivot * width + column])) pivot = row
            }
            if (abs(matrix[pivot * width + column]) <= 1e-10 * scale) return false
            if (pivot != column) {
                for (j in 0 until width) {
                    val swap = matrix[column * width + j]
                    matrix[column * width + j] = matrix[pivot * width + j]
                    matrix[pivot * width + j] = swap
                }
            }
            val diagonal = matrix[column * width + column]
            for (row in 0 until n) {
                if (row == column) continue
                val factor = matrix[row * width + column] / diagonal
                if (factor == 0.0) continue
                for (j in column until width) matrix[row * width + j] -= factor * matrix[column * width + j]
            }
        }
        for (row in 0 until n) matrix[row * width + n] /= matrix[row * width + row]
        return true
    }
}
