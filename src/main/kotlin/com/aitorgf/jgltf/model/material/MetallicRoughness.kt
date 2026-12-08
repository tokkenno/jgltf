package com.aitorgf.jgltf.model.material

import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfElement
import com.aitorgf.jgltf.model.texture.TextureInfo
import com.fasterxml.jackson.databind.node.ObjectNode

/** Holds the base color, metallic, and roughness inputs for a glTF PBR material. */
class MetallicRoughness internal constructor(document: GltfDocument, json: ObjectNode) : GltfElement(document, json) {
    var baseColorFactor by numbers()
    var metallicFactor by number()
    var roughnessFactor by number()
    val baseColorTexture by child(::TextureInfo)
    /** Gets or creates the base-color texture slot. */
    fun editBaseColorTexture(): TextureInfo = editChild("baseColorTexture", ::TextureInfo)
    val metallicRoughnessTexture by child(::TextureInfo)
    /** Gets or creates the metallic-roughness texture slot. */
    fun editMetallicRoughnessTexture(): TextureInfo = editChild("metallicRoughnessTexture", ::TextureInfo)
}
