package com.aitorgf.jgltf.simplify

import kotlin.test.Test
import kotlin.test.assertEquals

/** Checks the order and filtering of the collapse heap. */
class CollapseHeapTest {
    /** Checks that entries come out by cost and then by vertices, and that retain filters them. */
    @Test
    fun `entries come out by cost then vertices`() {
        val heap = CollapseHeap()
        val costs = listOf(5.0, 1.0, 3.0, 1.0, 4.0) + (0 until 2000).map { 10.0 + it }
        costs.forEachIndexed { i, cost -> heap.push(cost, if (i == 1) 7 else i, i, i) }
        heap.retain { _, _, time -> time != 4 }
        val popped = mutableListOf<Pair<Double, Int>>()
        while (heap.size > 0) {
            heap.pop()
            popped += heap.topCost to heap.topFirst
        }
        assertEquals(listOf(1.0 to 3, 1.0 to 7, 3.0 to 2, 5.0 to 0, 10.0 to 5), popped.take(5))
        assertEquals(costs.size - 1, popped.size)
    }
}
