package com.aitorgf.jgltf.model.mesh

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.intOrNull
import com.fasterxml.jackson.databind.node.ObjectNode

/** Maps attribute semantics to accessors containing per-vertex displacements. */
class MorphTarget internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var attributes: Map<String, Accessor>
        get() = json.properties().mapNotNull { (name, index) ->
            index.intOrNull()?.let(document.accessors::getOrNull)?.let { name to it }
        }.toMap()
        set(value) {
            require("extensions" !in value && "extras" !in value) { "Reserved morph target property" }
            val indices = value.mapValues { document.accessors.indexOfElement(it.value) }
            json.fieldNames().asSequence().toList().filterNot { it == "extensions" || it == "extras" }.forEach(json::remove)
            indices.forEach { (name, index) -> json.put(name, index) }
        }
}
