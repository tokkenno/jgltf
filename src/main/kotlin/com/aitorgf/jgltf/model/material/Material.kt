package com.aitorgf.jgltf.model.material

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.NamedElement
import com.aitorgf.jgltf.model.texture.TextureInfo
import com.fasterxml.jackson.databind.node.ObjectNode

/** Describes a glTF material's lighting inputs, transparency, and face visibility. */
class Material internal constructor(document: GltfDocument, json: ObjectNode) : NamedElement(document, json) {
    var emissiveFactor by numbers()
    var alphaMode by enum(AlphaMode.entries.toTypedArray())
    var alphaCutoff by number()
    var doubleSided by boolean()
    val pbrMetallicRoughness by child(::MetallicRoughness)
    /** Gets or creates the metallic-roughness material parameters. */
    fun editPbrMetallicRoughness(): MetallicRoughness = editChild("pbrMetallicRoughness", ::MetallicRoughness)
    val normalTexture by child(::TextureInfo)
    /** Gets or creates the normal texture slot. */
    fun editNormalTexture(): TextureInfo = editChild("normalTexture", ::TextureInfo)
    val occlusionTexture by child(::TextureInfo)
    /** Gets or creates the occlusion texture slot. */
    fun editOcclusionTexture(): TextureInfo = editChild("occlusionTexture", ::TextureInfo)
    val emissiveTexture by child(::TextureInfo)
    /** Gets or creates the emissive texture slot. */
    fun editEmissiveTexture(): TextureInfo = editChild("emissiveTexture", ::TextureInfo)
}
