package com.aitorgf.jgltf.simplify

/**
 * Gives one index to each distinct position, like texdeci's removal of duplicate vertices. Positions are
 * equal when their coordinates are equal; `-0.0` and `0.0` are the same.
 *
 * @param capacity expected number of positions; the table grows when needed.
 */
internal class PositionWelder(capacity: Int) {
    private var table = IntArray(tableSize(capacity)) { -1 }

    /** Coordinates of each distinct position, three per index. */
    var positions = DoubleArray(maxOf(3, capacity * 3))
        private set

    /** Number of distinct positions. */
    var size = 0
        private set

    /** Returns the index of the position (x, y, z), adding it if it is new. */
    fun index(x: Double, y: Double, z: Double): Int {
        val px = x + 0.0
        val py = y + 0.0
        val pz = z + 0.0
        var slot = hash(px, py, pz) and (table.size - 1)
        while (true) {
            val existing = table[slot]
            if (existing < 0) break
            if (positions[existing * 3] == px && positions[existing * 3 + 1] == py && positions[existing * 3 + 2] == pz) {
                return existing
            }
            slot = (slot + 1) and (table.size - 1)
        }
        if (size * 3 == positions.size) positions = positions.copyOf(positions.size * 2)
        positions[size * 3] = px
        positions[size * 3 + 1] = py
        positions[size * 3 + 2] = pz
        table[slot] = size
        size++
        if (size * 2 > table.size) grow()
        return size - 1
    }

    /** Doubles the hash table and reinserts every index. */
    private fun grow() {
        table = IntArray(table.size * 2) { -1 }
        for (i in 0 until size) {
            var slot = hash(positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2]) and (table.size - 1)
            while (table[slot] >= 0) slot = (slot + 1) and (table.size - 1)
            table[slot] = i
        }
    }

    private companion object {
        /** Returns a power of two that holds [capacity] entries at half load. */
        fun tableSize(capacity: Int): Int {
            var size = 16
            while (size < capacity * 2) size *= 2
            return size
        }

        /** Mixes the bits of three coordinates. */
        fun hash(x: Double, y: Double, z: Double): Int {
            var h = x.toRawBits() * -0x61c8864680b583ebL
            h = (h xor y.toRawBits()) * -0x61c8864680b583ebL
            h = (h xor z.toRawBits()) * -0x61c8864680b583ebL
            return (h xor (h ushr 29)).toInt()
        }
    }
}
