package com.aitorgf.jgltf.examples.cli

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.scene.Node
import com.fasterxml.jackson.databind.node.ObjectNode
import java.util.IdentityHashMap
import kotlin.math.cos
import kotlin.math.sin

/** Applies a common transform above each scene root, preserving existing node-local transforms. */
internal fun transformScenes(document: GltfDocument, options: Options) {
    if (options.translation == null && options.rotation == null && options.scale == null) return
    val rotation = options.rotation?.let(::quaternion)
    val wrappers = IdentityHashMap<ObjectNode, Node>()
    for (scene in document.scenes) {
        val roots = scene.nodes.orEmpty()
        if (roots.isEmpty()) continue
        scene.nodes = roots.map { root ->
            wrappers.getOrPut(root.json) {
                document.nodes.add { parent ->
                    parent.children = listOf(root)
                    parent.translation = options.translation
                    parent.rotation = rotation
                    parent.scale = options.scale
                }
            }
        }
    }
}

/** Converts Euler angles in degrees to the glTF quaternion for X, then Y, then Z rotation. */
private fun quaternion(degrees: List<Double>): List<Double> {
    val angles = degrees.map { Math.toRadians(it % 360.0) / 2.0 }
    val (sx, sy, sz) = angles.map(::sin)
    val (cx, cy, cz) = angles.map(::cos)
    return listOf(
        sx * cy * cz - cx * sy * sz,
        cx * sy * cz + sx * cy * sz,
        cx * cy * sz - sx * sy * cz,
        cx * cy * cz + sx * sy * sz,
    )
}
