package com.aitorgf.jgltf.simplify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Checks that positions are welded exactly and that the table grows. */
class PositionWelderTest {
    /** Checks equal, negative-zero and distinct positions, past the initial capacity. */
    @Test
    fun `equal positions share an index`() {
        val welder = PositionWelder(1)
        val first = welder.index(1.0, 2.0, 0.0)
        assertEquals(first, welder.index(1.0, 2.0, -0.0))
        assertNotEquals(first, welder.index(1.0, 2.0, 1e-9))
        val indices = (0 until 1000).map { welder.index(it.toDouble(), 0.0, 0.0) }
        assertEquals(indices, (0 until 1000).map { welder.index(it.toDouble(), 0.0, 0.0) })
        assertEquals(1002, welder.size)
    }
}
