package com.aitorgf.jgltf.importer.obj

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Checks the open-addressing vertex table against a reference map. */
class VertexIndexMapTest {
    /** Checks inserts and lookups across several resizes, including triples that differ in one index. */
    @Test
    fun `matches a hash map across growth`() {
        val map = VertexIndexMap()
        val reference = HashMap<Triple<Int, Int, Int>, Int>()
        val random = Random(7)
        repeat(200_000) {
            val key = Triple(random.nextInt(5_000), random.nextInt(-1, 50), random.nextInt(-1, 3))
            val expected = reference[key] ?: -1
            if (expected < 0) reference[key] = reference.size
            assertEquals(expected, map.putIfAbsent(key.first, key.second, key.third, reference.size - 1), "$key")
        }
        assertEquals(reference.size, reference.values.toSet().size)
    }
}
