package com.aitorgf.jgltf.simplify

/**
 * Min-heap of candidate edge collapses stored in primitive arrays. Entries are ordered by cost, then by
 * their vertices, so that the result does not depend on hashing or insertion details.
 */
internal class CollapseHeap {
    private var cost = DoubleArray(1024)
    private var first = IntArray(1024)
    private var second = IntArray(1024)
    private var stamp = IntArray(1024)

    /** Number of entries. */
    var size = 0
        private set

    /** Cost of the entry returned by the last [pop]. */
    var topCost = 0.0
        private set

    /** First vertex of the entry returned by the last [pop]. */
    var topFirst = 0
        private set

    /** Second vertex of the entry returned by the last [pop]. */
    var topSecond = 0
        private set

    /** Stamp of the entry returned by the last [pop]. */
    var topStamp = 0
        private set

    /** Adds the collapse of the edge ([a], [b]) with its [cost] and creation [time]. */
    fun push(costValue: Double, a: Int, b: Int, time: Int) {
        if (size == cost.size) {
            val capacity = size * 2
            cost = cost.copyOf(capacity)
            first = first.copyOf(capacity)
            second = second.copyOf(capacity)
            stamp = stamp.copyOf(capacity)
        }
        set(size, costValue, a, b, time)
        siftUp(size++)
    }

    /** Removes the cheapest entry and exposes it through the `top` properties. */
    fun pop() {
        check(size > 0) { "The heap is empty" }
        topCost = cost[0]
        topFirst = first[0]
        topSecond = second[0]
        topStamp = stamp[0]
        size--
        if (size > 0) {
            move(size, 0)
            siftDown(0)
        }
    }

    /** Keeps the entries for which [keep] returns true and restores the heap order. */
    fun retain(keep: (a: Int, b: Int, time: Int) -> Boolean) {
        var kept = 0
        for (i in 0 until size) if (keep(first[i], second[i], stamp[i])) move(i, kept++)
        size = kept
        for (i in size / 2 - 1 downTo 0) siftDown(i)
    }

    /** Writes an entry at [index]. */
    private fun set(index: Int, costValue: Double, a: Int, b: Int, time: Int) {
        cost[index] = costValue
        first[index] = a
        second[index] = b
        stamp[index] = time
    }

    /** Copies the entry at [from] to [to]. */
    private fun move(from: Int, to: Int) = set(to, cost[from], first[from], second[from], stamp[from])

    /** Returns whether the entry at [i] goes before the entry at [j]. */
    private fun less(i: Int, j: Int): Boolean = when {
        cost[i] != cost[j] -> cost[i] < cost[j]
        first[i] != first[j] -> first[i] < first[j]
        else -> second[i] < second[j]
    }

    /** Swaps the entries at [i] and [j]. */
    private fun swap(i: Int, j: Int) {
        val c = cost[i]; cost[i] = cost[j]; cost[j] = c
        val a = first[i]; first[i] = first[j]; first[j] = a
        val b = second[i]; second[i] = second[j]; second[j] = b
        val s = stamp[i]; stamp[i] = stamp[j]; stamp[j] = s
    }

    /** Moves the entry at [index] up to its place. */
    private fun siftUp(index: Int) {
        var child = index
        while (child > 0) {
            val parent = (child - 1) / 2
            if (!less(child, parent)) return
            swap(child, parent)
            child = parent
        }
    }

    /** Moves the entry at [index] down to its place. */
    private fun siftDown(index: Int) {
        var parent = index
        while (true) {
            val left = parent * 2 + 1
            if (left >= size) return
            val right = left + 1
            val smallest = if (right < size && less(right, left)) right else left
            if (!less(smallest, parent)) return
            swap(smallest, parent)
            parent = smallest
        }
    }
}
