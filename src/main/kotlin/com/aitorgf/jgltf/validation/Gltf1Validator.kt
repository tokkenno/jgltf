package com.aitorgf.jgltf.validation

import com.aitorgf.jgltf.extensions.extensions
import com.aitorgf.jgltf.extensions.hasOpaqueExtensions
import com.aitorgf.jgltf.extensions.namedCollections
import com.aitorgf.jgltf.extensions.pointer
import com.aitorgf.jgltf.internal.codec.v1.LegacyResources
import com.aitorgf.jgltf.model.GltfDocument
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException

/** Validates the version 1 dictionaries, resource ranges, and common string references. */
internal object Gltf1Validator {
    /** Reports problems at their original JSON Pointer without converting to 2.0. */
    fun validate(document: GltfDocument): List<Diagnostic> {
        val root = document.json
        val issues = mutableListOf<Diagnostic>()

        /** Adds an error at the supplied location in the original document. */
        fun error(path: String, code: String, message: String) {
            issues += Diagnostic(Severity.ERROR, code, path, message)
        }

        /** Checks a version 1 string ID against its target dictionary. */
        fun reference(value: JsonNode?, path: String, dictionary: String, required: Boolean = false) {
            if (value == null && !required) return
            val id = value?.textValue()
            if (id == null || root.path(dictionary).get(id)?.isObject != true) {
                error(path, "INVALID_REFERENCE", "Expected an ID in /$dictionary")
            }
        }

        /** Checks an array of version 1 IDs and keeps the array index in each diagnostic. */
        fun references(value: JsonNode?, path: String, dictionary: String) {
            if (value == null) return
            if (!value.isArray) error(path, "INVALID_PROPERTY", "Expected an array of IDs")
            else value.forEachIndexed { index, id -> reference(id, "$path/$index", dictionary, required = true) }
        }

        /** Converts resource access exceptions into diagnostics. */
        fun checkResource(path: String, read: () -> Unit) {
            try {
                read()
            } catch (error: IOException) {
                error(path, "INVALID_RESOURCE", error.message ?: "Resource is unavailable")
            }
        }

        val fields = mapOf(
            "accessors" to mapOf("bufferView" to "bufferViews"),
            "nodes" to mapOf("camera" to "cameras", "skin" to "skins"),
            "skins" to mapOf("inverseBindMatrices" to "accessors"),
            "textures" to mapOf("source" to "images", "sampler" to "samplers"),
            "materials" to mapOf("technique" to "techniques"),
            "techniques" to mapOf("program" to "programs"),
            "programs" to mapOf("vertexShader" to "shaders", "fragmentShader" to "shaders"),
        )
        reference(root.get("scene"), "/scene", "scenes")
        for (collection in namedCollections) {
            val entries = root.get(collection) ?: continue
            if (entries !is ObjectNode) {
                error("/$collection", "INVALID_PROPERTY", "Expected a dictionary")
                continue
            }
            for ((id, node) in entries.properties()) {
                val path = pointer("/$collection", id)
                if (node !is ObjectNode) {
                    error(path, "INVALID_PROPERTY", "Expected an object")
                    continue
                }
                for ((field, dictionary) in fields[collection].orEmpty()) {
                    reference(node.get(field), "$path/$field", dictionary)
                }
                when (collection) {
                    "buffers" -> checkResource(path) { LegacyResources.bufferSlice(document, id, node) }
                    "bufferViews" -> checkResource(path) { LegacyResources.viewSlice(document, id) }
                    "images", "shaders" -> checkResource(path) { LegacyResources.payloadSlice(document, node) }
                    "scenes" -> references(node.get("nodes"), "$path/nodes", "nodes")
                    "nodes" -> {
                        references(node.get("children"), "$path/children", "nodes")
                        references(node.get("meshes"), "$path/meshes", "meshes")
                        references(node.get("skeletons"), "$path/skeletons", "nodes")
                    }
                    "meshes" -> node.path("primitives").forEachIndexed { index, primitive ->
                        val base = "$path/primitives/$index"
                        reference(primitive.get("indices"), "$base/indices", "accessors")
                        reference(primitive.get("material"), "$base/material", "materials")
                        (primitive.get("attributes") as? ObjectNode)?.properties()?.forEach { (name, value) ->
                            reference(value, pointer("$base/attributes", name), "accessors", required = true)
                        }
                    }
                }
            }
        }
        for (context in extensions(document)) document.handlers[context.name]?.validate(context)?.let(issues::addAll)
        if (hasOpaqueExtensions(document)) {
            for (changed in document.indices.changedPaths(root)) {
                error(changed, "OPAQUE_EXTENSION_INDICES", "Removing a named object may invalidate opaque extension references")
            }
        }
        return issues
    }
}
