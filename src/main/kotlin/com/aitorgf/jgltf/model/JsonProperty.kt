package com.aitorgf.jgltf.model

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Delegates a nullable typed property to a JSON field with pluggable conversion. */
internal class JsonProperty<T>(
    private val json: ObjectNode,
    private val read: (JsonNode) -> T?,
    private val write: (T) -> JsonNode,
) : ReadWriteProperty<GltfElement, T?> {
    /** Decodes the field named by the delegated Kotlin property, if present. */
    override fun getValue(thisRef: GltfElement, property: KProperty<*>): T? =
        json.get(property.name)?.let(read)

    /** Encodes the field value or removes the field when the assigned value is null. */
    override fun setValue(thisRef: GltfElement, property: KProperty<*>, value: T?) {
        if (value == null) json.remove(property.name)
        else json.set<JsonNode>(property.name, write(value))
    }
}
