package com.aitorgf.jgltf.extensions

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode

/** Retains identity information so raw JSON edits can be checked before serializing opaque extensions. */
internal class IndexSnapshot(root: ObjectNode) {
    private val namedEntries = namedCollections.associateWith { name ->
        (root.get(name) as? ObjectNode)?.fieldNames()?.asSequence()?.toSet().orEmpty()
    }

    private val entries = buildMap {
        for (collection in indexedCollections) put("/$collection", array(root.path(collection)))
        array(root.path("animations")).forEachIndexed { index, animation ->
            put("/animations/$index/samplers", array(animation.path("samplers")))
        }
        /** Records primitive and morph target identities for one mesh. */
        fun captureMesh(path: String, mesh: JsonNode) {
            put("$path/primitives", array(mesh.path("primitives")))
            array(mesh.path("primitives")).forEachIndexed { index, primitive ->
                put("$path/primitives/$index/targets", array(primitive.path("targets")))
            }
        }
        array(root.path("meshes")).forEachIndexed { index, mesh -> captureMesh("/meshes/$index", mesh) }
    }

    /** Returns paths where a previously recorded element no longer occupies its original index. */
    fun changedPaths(root: ObjectNode): List<String> = entries.mapNotNull { (path, previous) ->
        val current = root.at(path)
        path.takeIf { previous.indices.any { index -> current.get(index) !== previous[index] } }
    } + namedEntries.flatMap { (collection, ids) ->
        ids.filterNot { root.path(collection).path(it).isObject }.map { pointer("/$collection", it) }
    }

    /** Copies the element identities of a JSON array, or returns an empty list for other nodes. */
    private fun array(node: JsonNode): List<JsonNode> = if (node.isArray) node.toList() else emptyList()
}
