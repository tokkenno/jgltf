package com.aitorgf.jgltf.importer.obj

/** Appends floats to a growable primitive array without boxing. */
internal class FloatArrayBuilder {
    private var values = FloatArray(64)

    /** Number of values appended so far. */
    var size = 0
        private set

    /** Appends one value, growing the backing array when it is full. */
    fun add(value: Float) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    /** Returns the value at [index]; the index must be lower than [size]. */
    operator fun get(index: Int): Float = values[index]

    /** Returns a copy of the appended values. */
    fun toArray(): FloatArray = values.copyOf(size)
}
