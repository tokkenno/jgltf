package com.aitorgf.jgltf.model.v1

import com.fasterxml.jackson.databind.node.ObjectNode

/** A live glTF 1.0 dictionary keyed by its on-disk string IDs. */
class Gltf1Objects internal constructor(private val root: ObjectNode, private val key: String) {
    val ids: Set<String> get() = (root.get(key) as? ObjectNode)?.fieldNames()?.asSequence()?.toSet().orEmpty()

    /** Returns the live object for an ID, or null if the ID does not identify an object. */
    operator fun get(id: String): ObjectNode? = (root.get(key) as? ObjectNode)?.get(id) as? ObjectNode

    /** Adds a new object with a unique ID and returns its live JSON view. */
    fun add(id: String): ObjectNode {
        require(id.isNotEmpty()) { "A glTF object ID cannot be empty" }
        val existing = root.get(key)
        require(existing == null || existing is ObjectNode) { "Expected a dictionary at $key" }
        val dictionary = existing ?: root.putObject(key)
        require(!dictionary.has(id)) { "Duplicate ID $id in $key" }
        return dictionary.putObject(id)
    }
}
