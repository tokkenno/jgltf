package com.aitorgf.jgltf.model

import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.util.function.Consumer

/** Ordered glTF objects. Append preserves existing indices, including indices in extension payloads. */
class GltfElements<T : GltfElement> internal constructor(
    private val document: GltfDocument,
    private val owner: ObjectNode,
    private val name: String,
    private val factory: (GltfDocument, ObjectNode) -> T,
    private val topLevel: Boolean = false,
) : Iterable<T> {
    private val array: ArrayNode? get() = owner.get(name) as? ArrayNode

    val size: Int get() = array?.size() ?: 0

    /** Returns the object at a zero-based index or throws if it does not identify an object. */
    operator fun get(index: Int): T = getOrNull(index)
        ?: throw IndexOutOfBoundsException("No $name object at index $index")

    /** Returns the object at a zero-based index or throws if it does not identify an object. */
    fun getOrNull(index: Int): T? = (array?.get(index) as? ObjectNode)?.let { factory(document, it) }

    /**
     * Configures and appends a new object without changing existing indices.
     *
     * The object is passed to [configure] before it is appended, so a failed configuration leaves the
     * collection unchanged. Kotlin and Java callers can both pass a lambda.
     *
     * @return the appended object.
     */
    @JvmOverloads
    fun add(configure: Consumer<T> = Consumer {}): T {
        check(document.v1 == null) { "Use the named dictionaries in document.v1 for glTF 1.0" }
        val existing = owner.get(name)
        require(existing == null || existing is ArrayNode) { "Expected an array at $name" }
        val node = owner.objectNode()
        val element = factory(document, node)
        configure.accept(element)
        (existing ?: array ?: owner.putArray(name)).add(node)
        return element
    }

    /**
     * Moves a top-level object and updates its core references. Extension-bearing documents
     * need extension-specific index remapping and therefore cannot be reordered here.
     */
    fun move(fromIndex: Int, toIndex: Int) {
        require(topLevel) { "Only top-level glTF collections can be reordered" }
        val entries = array ?: throw IndexOutOfBoundsException("No $name objects")
        if (fromIndex !in 0 until entries.size() || toIndex !in 0 until entries.size()) {
            throw IndexOutOfBoundsException("Cannot move $name from $fromIndex to $toIndex")
        }
        if (fromIndex != toIndex) document.moveElement(name, entries, fromIndex, toIndex)
    }

    /** Looks up the index by object identity and rejects references outside the collection. */
    internal fun indexOfElement(element: T): Int {
        require(element.document === document) { "Reference belongs to another document" }
        val index = array?.indexOfFirst { it === element.json } ?: -1
        require(index >= 0) { "Reference does not belong to $name" }
        return index
    }

    /** Iterates over the collection in glTF index order. */
    override fun iterator(): Iterator<T> = (0 until size).asSequence().map(::get).iterator()
}
