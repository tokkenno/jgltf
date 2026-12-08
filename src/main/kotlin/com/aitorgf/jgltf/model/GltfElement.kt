package com.aitorgf.jgltf.model

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import kotlin.properties.ReadWriteProperty

/** A live view of a glTF object. References are resolved against its owning document. */
open class GltfElement internal constructor(val document: GltfDocument, val json: ObjectNode) {
    var extras: JsonNode?
        get() = json.get("extras")
        set(value) {
            if (value == null) json.remove("extras") else json.set<JsonNode>("extras", value)
        }

    val extensions: ObjectNode?
        get() = json.get("extensions") as? ObjectNode

    /** Returns an editable extension payload on this object and declares it at document level. */
    @JvmOverloads
    fun editExtension(name: String, required: Boolean = false): ObjectNode =
        document.editExtensionOn(json, name, required)

    /** Creates a delegate that converts a nullable value between the model and its JSON field. */
    protected fun <T> property(read: (JsonNode) -> T?, write: (T) -> JsonNode): ReadWriteProperty<GltfElement, T?> =
        JsonProperty(json, read, write)

    /** Creates a delegate for a JSON string. */
    protected fun string() = property({ it.takeIf(JsonNode::isTextual)?.textValue() }, json::textNode)

    /** Creates a delegate for an integral JSON number in the Kotlin Int range. */
    protected fun int() = property(JsonNode::intOrNull, json::numberNode)

    /** Creates a delegate for a numeric property represented as a Double. */
    protected fun number() = property({ it.takeIf(JsonNode::isNumber)?.doubleValue() }, json::numberNode)

    /** Creates a delegate for a JSON boolean. */
    protected fun boolean() = property({ it.takeIf(JsonNode::isBoolean)?.booleanValue() }, json::booleanNode)

    /** Creates a delegate for an array of numeric components. */
    protected fun numbers() = property(
        { node -> node.takeIf { it.isArray && it.all(JsonNode::isNumber) }?.map { it.doubleValue() } },
        { values: List<Double> -> json.arrayNode().apply { values.forEach { add(it) } } },
    )

    /** Creates a delegate that encodes enum values as their JSON names. */
    protected fun <T : Enum<T>> enum(values: Array<T>) = property(
        { node -> values.firstOrNull { it.name == node.textValue() } },
        { value -> json.textNode(value.name) },
    )

    /** Creates a delegate that translates enum-like values using their numeric glTF codes. */
    protected fun <T> code(values: Array<T>, code: (T) -> Int) = property(
        { node -> values.firstOrNull { code(it) == node.intOrNull() } },
        { value -> json.numberNode(code(value)) },
    )

    /** Creates a delegate for an index reference into the supplied collection. */
    protected fun <T : GltfElement> ref(collection: GltfElements<T>) = property(
        { node -> node.intOrNull()?.let(collection::getOrNull) },
        { value -> json.numberNode(collection.indexOfElement(value)) },
    )

    /** Creates a delegate for an ordered list of references into the supplied collection. */
    protected fun <T : GltfElement> refs(collection: GltfElements<T>) = property(
        { node -> node.takeIf(JsonNode::isArray)?.mapNotNull { it.intOrNull()?.let(collection::getOrNull) } },
        { values: List<T> ->
            json.arrayNode().apply { values.forEach { add(collection.indexOfElement(it)) } }
        },
    )

    /** Creates a delegate for named references such as vertex attribute semantics. */
    protected fun <T : GltfElement> refMap(collection: GltfElements<T>) = property(
        { node ->
            (node as? ObjectNode)?.properties()?.mapNotNull { (name, value) ->
                value.intOrNull()?.let(collection::getOrNull)?.let { name to it }
            }?.toMap()
        },
        { values: Map<String, T> ->
            json.objectNode().apply { values.forEach { (name, value) -> put(name, collection.indexOfElement(value)) } }
        },
    )

    /** Creates a delegate that wraps a nested JSON object as a typed view. */
    protected fun <T : GltfElement> child(factory: (GltfDocument, ObjectNode) -> T) =
        property(
            { node -> (node as? ObjectNode)?.let { factory(document, it) } },
            { value -> value.json.deepCopy() },
        )

    /** Wraps a nested array as a typed collection. */
    protected fun <T : GltfElement> children(name: String, factory: (GltfDocument, ObjectNode) -> T) =
        GltfElements(document, json, name, factory)

    /** Returns a live view of a nested object, creating the object if it is absent. */
    protected fun <T : GltfElement> editChild(
        name: String,
        factory: (GltfDocument, ObjectNode) -> T,
    ): T {
        val existing = json.get(name)
        require(existing == null || existing is ObjectNode) { "Expected an object at $name" }
        return factory(document, existing ?: json.putObject(name))
    }

    /** Compares wrappers by type, document, and JSON object identity. */
    override fun equals(other: Any?): Boolean =
        other is GltfElement && javaClass == other.javaClass && document === other.document && json === other.json

    /** Returns a hash based on the identity of the underlying JSON object. */
    override fun hashCode(): Int = System.identityHashCode(json)
}

/** Returns a signed Int when the JSON value is integral and representable without truncation. */
internal fun JsonNode.intOrNull(): Int? = takeIf { it.isIntegralNumber && it.canConvertToInt() }?.intValue()
