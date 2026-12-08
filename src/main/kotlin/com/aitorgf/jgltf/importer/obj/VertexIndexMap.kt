package com.aitorgf.jgltf.importer.obj

/**
 * Maps (position, texture coordinate, normal) index triples to vertex indices without boxing.
 *
 * It is an open-addressing hash table with linear probing over primitive arrays: 16 bytes per slot and at
 * most 75 % occupancy, against roughly 100 bytes per entry for a `HashMap` of key objects.
 */
internal class VertexIndexMap {
    private var keys = IntArray(3 * 1024)
    private var values = IntArray(1024) { EMPTY }
    private var size = 0

    /**
     * Returns the value stored for the triple, or stores [value] and returns -1 if the triple is new.
     * Values must not be negative.
     */
    fun putIfAbsent(position: Int, uv: Int, normal: Int, value: Int): Int {
        if (size * 4 >= values.size * 3) grow()
        val mask = values.size - 1
        var slot = hash(position, uv, normal) and mask
        while (true) {
            val existing = values[slot]
            if (existing == EMPTY) {
                keys[3 * slot] = position
                keys[3 * slot + 1] = uv
                keys[3 * slot + 2] = normal
                values[slot] = value
                size++
                return -1
            }
            if (keys[3 * slot] == position && keys[3 * slot + 1] == uv && keys[3 * slot + 2] == normal) return existing
            slot = (slot + 1) and mask
        }
    }

    /** Doubles the table and reinserts every entry. */
    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        keys = IntArray(oldKeys.size * 2)
        values = IntArray(oldValues.size * 2) { EMPTY }
        val mask = values.size - 1
        for (old in oldValues.indices) {
            if (oldValues[old] == EMPTY) continue
            var slot = hash(oldKeys[3 * old], oldKeys[3 * old + 1], oldKeys[3 * old + 2]) and mask
            while (values[slot] != EMPTY) slot = (slot + 1) and mask
            keys[3 * slot] = oldKeys[3 * old]
            keys[3 * slot + 1] = oldKeys[3 * old + 1]
            keys[3 * slot + 2] = oldKeys[3 * old + 2]
            values[slot] = oldValues[old]
        }
    }

    /** Mixes the three indices so that consecutive triples spread over the table. */
    private fun hash(position: Int, uv: Int, normal: Int): Int {
        var h = position * -0x61c88647 + uv * 0x27d4eb2f + normal * 0x165667b1
        h = h xor (h ushr 15)
        h *= -0x7a143595
        return h xor (h ushr 13)
    }

    private companion object {
        /** Marks a free slot; stored values are never negative. */
        const val EMPTY = -1
    }
}
