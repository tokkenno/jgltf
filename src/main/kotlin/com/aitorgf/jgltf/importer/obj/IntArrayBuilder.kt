package com.aitorgf.jgltf.importer.obj

/** Appends integers to a growable primitive array without boxing. */
internal class IntArrayBuilder {
    private var values = IntArray(64)

    /** Number of values appended so far. */
    var size = 0
        private set

    /** Appends one value, growing the backing array when it is full. */
    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    /** Returns a copy of the appended values. */
    fun toArray(): IntArray = values.copyOf(size)
}
