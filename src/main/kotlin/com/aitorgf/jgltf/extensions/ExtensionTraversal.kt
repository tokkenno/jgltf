package com.aitorgf.jgltf.extensions

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.internal.codec.v1.BINARY_EXTENSION
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode

internal val indexedCollections = listOf(
    "accessors", "animations", "buffers", "bufferViews", "cameras", "images", "materials",
    "meshes", "nodes", "samplers", "scenes", "skins", "textures",
)

internal val namedCollections = indexedCollections + listOf("programs", "shaders", "techniques")

/** Appends a property key to a JSON Pointer, escaping slashes and tildes. */
internal fun pointer(parent: String, key: String): String =
    "$parent/${key.replace("~", "~0").replace("/", "~1")}"

/** Visits the core JSON objects, skipping extension payloads and extras. */
internal fun visitObjects(root: ObjectNode, named: Boolean = false, visit: (String, ObjectNode) -> Unit) {
    /** Descends through an object or array and reports the pointer for each object. */
    fun walk(path: String, node: JsonNode) {
        when {
            node is ObjectNode -> {
                visit(path, node)
                for ((key, child) in node.properties()) {
                    if (key == "extras" || key == "extensions") continue
                    val childPath = pointer(path, key)
                    if (named && path.isEmpty() && key in namedCollections && child is ObjectNode) {
                        child.properties().forEach { (id, value) -> walk(pointer(childPath, id), value) }
                    } else {
                        walk(childPath, child)
                    }
                }
            }
            node.isArray -> node.forEachIndexed { index, child -> walk("$path/$index", child) }
        }
    }
    walk("", root)
}

/** Collects the object-valued extension occurrences and their contexts. */
internal fun extensions(document: GltfDocument): List<ExtensionContext> = buildList {
    visitObjects(document.json, named = document.v1 != null) { path, owner ->
        (owner.get("extensions") as? ObjectNode)?.properties()?.forEach { (name, payload) ->
            if (payload is ObjectNode) {
                add(ExtensionContext(document, name, pointer("$path/extensions", name), owner, payload))
            }
        }
    }
}

/** Returns the names declared or used by the document's extension payloads. */
internal fun extensionNames(document: GltfDocument): Set<String> =
    sequenceOf("extensionsUsed", "extensionsRequired").flatMap { key ->
        document.json.path(key).asSequence().mapNotNull(JsonNode::textValue)
    }.plus(extensions(document).asSequence().map { it.name }).toSet()

/** Checks whether any declared or encountered extension lacks built-in or registered support. */
internal fun hasOpaqueExtensions(document: GltfDocument): Boolean =
    extensionNames(document).any { it !in document.handlers && !(document.v1 != null && it == BINARY_EXTENSION) }
