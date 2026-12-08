package com.aitorgf.jgltf.validation

/** Receives a validated reference and a callback that can replace its index. */
internal fun interface ReferenceSink {
    /** Receives the target collection and index with a callback to rewrite that reference. */
    fun add(collection: String, index: Int, update: (Int) -> Unit)
}
