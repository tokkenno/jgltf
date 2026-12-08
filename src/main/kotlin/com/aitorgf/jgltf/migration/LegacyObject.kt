package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.extensions.pointer
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode

/**
 * Reads one glTF 1.0 object and remembers which properties were migrated, so that the rest can be reported.
 *
 * @property path JSON Pointer of the object in the source document.
 * @property node source object; it is never modified.
 * @param log receives the warnings for properties that were not migrated.
 */
internal class LegacyObject(val path: String, val node: ObjectNode, private val log: MigrationLog) {
    private val consumed = HashSet<String>()

    /** Whether [finish] has already completed the migrated object. */
    var finished = false
        private set

    /** Returns a property and marks it as migrated. */
    fun take(key: String): JsonNode? {
        consumed += key
        return node.get(key)
    }

    /** Marks properties as intentionally dropped without a warning. */
    fun ignore(vararg keys: String) {
        consumed += keys
    }

    /** Copies a property unchanged when it is present. */
    fun copy(key: String, target: ObjectNode) {
        take(key)?.let { target.set<JsonNode>(key, it.deepCopy()) }
    }

    /** Returns the JSON Pointer of a property of this object. */
    fun pointerTo(key: String): String = pointer(path, key)

    /**
     * Completes [target]: copies `extras`, sets `name` from the source or [defaultName] when [named], drops
     * extension payloads other than [handledExtensions] with a warning and warns about every other property
     * that was not migrated.
     */
    fun finish(target: ObjectNode, defaultName: String? = null, named: Boolean = true, handledExtensions: Set<String> = emptySet()) {
        finished = true
        val name = take("name")
        if (named) (name?.textValue() ?: defaultName)?.let { target.put("name", it) }
        copy("extras", target)
        (take("extensions") as? ObjectNode)?.fieldNames()?.forEach { extension ->
            if (extension !in handledExtensions) {
                log.warning(
                    pointer(pointerTo("extensions"), extension), "EXTENSION_DROPPED",
                    "$extension has no glTF 2.0 migration; its payload may hold glTF 1.0 IDs and was removed",
                )
            }
        }
        node.fieldNames().forEach { key ->
            if (key !in consumed) log.warning(pointerTo(key), "PROPERTY_DROPPED", "$key has no glTF 2.0 equivalent")
        }
    }
}
