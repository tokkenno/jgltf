package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** Checks the conversion of triangle strips and fans to triangle lists. */
class PrimitiveInputTest {
    /** Checks that strips alternate their winding and fans share their first vertex. */
    @Test
    fun `strips and fans become triangle lists`() {
        val indices = intArrayOf(0, 1, 2, 3, 4)
        assertContentEquals(intArrayOf(0, 1, 2, 2, 1, 3, 2, 3, 4), PrimitiveInput.triangles(PrimitiveMode.TRIANGLE_STRIP, indices))
        assertContentEquals(intArrayOf(1, 2, 0, 2, 3, 0, 3, 4, 0), PrimitiveInput.triangles(PrimitiveMode.TRIANGLE_FAN, indices))
        assertContentEquals(intArrayOf(0, 1, 2), PrimitiveInput.triangles(PrimitiveMode.TRIANGLES, indices))
    }
}
