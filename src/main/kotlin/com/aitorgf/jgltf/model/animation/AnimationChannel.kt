package com.aitorgf.jgltf.model.animation

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.aitorgf.jgltf.model.GltfElements
import com.fasterxml.jackson.databind.node.ObjectNode

/** Connects a sampler in its animation to the property it drives. */
class AnimationChannel internal constructor(
    document: GltfDocument,
    json: ObjectNode,
    samplers: GltfElements<AnimationSampler>,
) : GltfElement(document, json) {
    var sampler by ref(samplers)
    val target by child(::AnimationTarget)
    /** Gets or creates the target of this animation channel. */
    fun editTarget(): AnimationTarget = editChild("target", ::AnimationTarget)
}
