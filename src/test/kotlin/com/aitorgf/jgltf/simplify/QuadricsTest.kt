package com.aitorgf.jgltf.simplify

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Checks quadric construction, evaluation, minimization and triangle quality. */
class QuadricsTest {
    /** Checks that a textured triangle's quadric measures squared distances to its five-dimensional plane. */
    @Test
    fun `plane quadric gives squared distance to the textured plane`() {
        val q = DoubleArray(Quadrics.SIZE5)
        // Triangle on z = 0 whose texture coordinates equal (x, y).
        val points = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0)
        assertTrue(Quadrics.addPlane(5, points, q, 0))
        assertEquals(0.0, Quadrics.error5(q, 0, doubleArrayOf(0.3, 0.7, 0.0, 0.3, 0.7)), 1e-12)
        assertEquals(4.0, Quadrics.error5(q, 0, doubleArrayOf(0.0, 0.0, 2.0, 0.0, 0.0)), 1e-12)
        assertEquals(0.5, Quadrics.error5(q, 0, doubleArrayOf(0.0, 0.0, 0.0, 1.0, 0.0)), 1e-12)
        assertFalse(QuadricSolver().minimum(q, 0, DoubleArray(5)))
        assertFalse(Quadrics.addPlane(5, DoubleArray(15), q, 0))
    }

    /** Checks the minimum of a point quadric and the texture minimum at a fixed position. */
    @Test
    fun `solver finds the minimum of a point quadric`() {
        val target = doubleArrayOf(1.0, -2.0, 3.0, 0.25, 0.75)
        val q = DoubleArray(Quadrics.SIZE5)
        for (i in 0 until 5) {
            q[Quadrics.a5(i, i)] = 1.0
            q[Quadrics.b(5, i)] = -target[i]
        }
        q[Quadrics.b(5, 5)] = target.sumOf { it * it }
        val out = DoubleArray(5)
        assertTrue(QuadricSolver().minimum(q, 0, out))
        for (i in 0 until 5) assertEquals(target[i], out[i], 1e-12)
        assertEquals(0.0, Quadrics.error5(q, 0, out), 1e-12)
        val fixed = doubleArrayOf(0.0, 0.0, 0.0, 9.0, 9.0)
        assertTrue(QuadricSolver().minimumTexture(q, 0, fixed))
        assertEquals(0.25, fixed[3], 1e-12)
        assertEquals(0.75, fixed[4], 1e-12)
    }

    /** Checks that quality is √3/2 for an equilateral triangle and 0 for a degenerate one. */
    @Test
    fun `quality ranges from degenerate to equilateral`() {
        val equilateral = doubleArrayOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.5, sqrt(3.0) / 2, 0.0)
        assertEquals(sqrt(3.0) / 2, Quadrics.quality(equilateral), 1e-12)
        assertEquals(0.0, Quadrics.quality(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, 0.0, 0.0)))
    }
}
