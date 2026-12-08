package com.aitorgf.jgltf.validation

import com.aitorgf.jgltf.extensions.extensions
import com.aitorgf.jgltf.extensions.hasOpaqueExtensions
import com.aitorgf.jgltf.extensions.indexedCollections
import com.aitorgf.jgltf.extensions.pointer
import com.aitorgf.jgltf.extensions.visitObjects
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.intOrNull
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode

private val unitInterval = 0.0..1.0

/** Collects structural, semantic, and extension diagnostics for a document. */
internal object GltfValidator {
    /** Returns all diagnostics collected from the document and its extension handlers. */
    fun validate(document: GltfDocument): List<Diagnostic> {
        val issues = mutableListOf<Diagnostic>()
        val root = Structure(document.json, "", document.json, issues)
        root.core(document)
        root.hierarchy()
        root.validateExtensions(document, issues)
        return issues
    }

    /** Visits core index references so callers can update them when collections are reordered. */
    fun visitReferences(document: GltfDocument, sink: ReferenceSink) {
        Structure(document.json, "", document.json, mutableListOf(), sink).core(document)
    }

    /** Checks core root collections and delegates to their object-specific validators. */
    private fun Structure.core(document: GltfDocument) {
        obj("asset", required = true) {
            string("version", true, setOf("2.0"))
            string("minVersion")?.let {
                if (it !in setOf("1.0", "2.0")) error("minVersion", "UNSUPPORTED_VERSION", "Unsupported minimum asset version $it")
            }
            string("generator")
            string("copyright")
        }
        ref("scene", "scenes")
        objects("scenes") { refs("nodes", "nodes") }
        objects("nodes") { node() }
        objects("meshes") { mesh() }
        objects("skins") { skin() }
        objects("animations") { animation() }
        objects("materials") { material() }
        objects("textures") {
            ref("sampler", "samplers")
            ref("source", "images")
        }
        objects("samplers") {
            code("magFilter", setOf(9728, 9729))
            code("minFilter", setOf(9728, 9729, 9984, 9985, 9986, 9987))
            code("wrapS", setOf(33071, 33648, 10497))
            code("wrapT", setOf(33071, 33648, 10497))
        }
        objects("images") { image() }
        objects("cameras") { camera() }
        validateBinary(document)
        if (references == null) {
            for (collection in indexedCollections) {
                val entries = root.path(collection).takeIf(JsonNode::isArray) ?: continue
                entries.forEachIndexed { index, value ->
                    if (value is ObjectNode) at("/$collection/$index", value).string("name")
                }
            }
        }
    }
}

/** Checks a node's attachments, transform, skin attributes, and morph weights. */
private fun Structure.node() {
    refs("children", "nodes")
    val meshIndex = ref("mesh", "meshes")
    ref("camera", "cameras")
    val skin = ref("skin", "skins")
    vector("matrix", 16)
    vector("rotation", 4, -1.0..1.0)
    vector("translation", 3)
    vector("scale", 3)
    vector("weights")
    if (node.has("matrix") && listOf("rotation", "translation", "scale").any(node::has)) {
        error("matrix", "NODE_TRANSFORM", "A matrix cannot be combined with TRS properties")
    }
    val rotation = node.path("rotation")
    if (rotation.isArray && rotation.size() == 4 && rotation.all(JsonNode::isNumber)) {
        val squaredLength = rotation.sumOf { it.doubleValue() * it.doubleValue() }
        if (kotlin.math.abs(squaredLength - 1) > 0.0001) {
            error("rotation", "NODE_ROTATION", "Rotation must be a unit quaternion")
        }
    }
    val mesh = meshIndex?.let { root.path("meshes").path(it) }
    if (mesh != null && skin != null) {
        val primitives = mesh.path("primitives").takeIf(JsonNode::isArray)
        primitives?.forEachIndexed { index, primitive ->
            val attributes = primitive.path("attributes")
            if (!attributes.has("JOINTS_0") || !attributes.has("WEIGHTS_0")) {
                at("/meshes/$meshIndex/primitives/$index/attributes")
                    .error("", "SKIN_ATTRIBUTES", "A skinned primitive needs JOINTS_0 and WEIGHTS_0")
            }
        }
    }
    if (node.has("weights") && mesh != null) {
        val count = mesh.path("primitives").path(0).path("targets").size()
        if (node.path("weights").size() != count) error("weights", "MORPH_WEIGHT_COUNT", "Expected $count morph weights")
    }
    if (!node.has("mesh") && (node.has("skin") || node.has("weights"))) {
        error("mesh", "REQUIRED_PROPERTY", "A node with skin or weights must reference a mesh")
    }
}

/** Checks primitives, index and attribute references, and consistency of morph targets. */
private fun Structure.mesh() {
    vector("weights")
    val count = node.path("primitives").path(0).path("targets").size()
    if (node.has("weights") && node.path("weights").size() != count) {
        error("weights", "MORPH_WEIGHT_COUNT", "Expected $count morph weights")
    }
    objects("primitives", required = true) {
        ref("material", "materials")
        val indices = ref("indices", "accessors")
        code("mode", (0..6).toSet())
        obj("attributes", required = true) {
            if (node.isEmpty) error("", "REQUIRED_PROPERTY", "Primitive attributes cannot be empty")
            attributeReferences()
        }
        val position = node.path("attributes").path("POSITION").intOrNull()?.let {
            root.path("accessors").takeIf(JsonNode::isArray)?.get(it)
        }
        val vertices = position?.path("count")?.intOrNull()
        if (position?.isObject == true) {
            val location = at("$path/attributes/POSITION")
            val quantized = root.path("extensionsUsed").any { it.asText() == "KHR_mesh_quantization" }
            if (position.path("type").asText() != "VEC3" ||
                (!quantized && position.path("componentType").asInt() != 5126) ||
                !position.has("min") || !position.has("max")
            ) location.error("", "POSITION_ACCESSOR", "POSITION requires a VEC3 accessor with bounds and a supported component type")
        }
        if (indices != null) {
            val accessor = root.path("accessors").path(indices)
            if (accessor.path("type").asText() != "SCALAR" ||
                accessor.path("componentType").intOrNull() !in setOf(5121, 5123, 5125) ||
                accessor.path("normalized").asBoolean()
            ) error("indices", "INDEX_ACCESSOR", "Indices require a scalar unsigned integer accessor")
        }
        if (node.path("targets").size() != count) {
            error("targets", "MORPH_TARGET_COUNT", "All primitives in a mesh must have $count morph targets")
        }
        val attributes = node.get("attributes") as? ObjectNode
        if (vertices != null) {
            val attributeLocation = at("$path/attributes", attributes ?: node)
            for ((key, value) in attributes?.properties().orEmpty()) {
                val accessor = value.intOrNull()?.let { root.path("accessors").path(it) }
                if (accessor?.isObject == true && accessor.path("count").intOrNull() != vertices) {
                    attributeLocation.error(key, "VERTEX_COUNT", "Expected $vertices vertex attributes")
                }
            }
        }
        objects("targets") {
            attributeReferences()
            if (node.properties().none { it.key != "extras" && it.key != "extensions" }) {
                error("", "REQUIRED_PROPERTY", "A morph target needs at least one attribute")
            }
            for ((key, value) in node.properties()) {
                if (key == "extras" || key == "extensions") continue
                val accessor = value.intOrNull()?.let { root.path("accessors").path(it) }
                if (vertices != null && accessor?.isObject == true && accessor.path("count").intOrNull() != vertices) {
                    error(key, "VERTEX_COUNT", "Expected $vertices morph target attributes")
                }
                if (attributes?.has(key) == false) error(key, "MORPH_ATTRIBUTE", "Morph attribute has no base attribute")
            }
        }
    }
}

/** Checks each attribute's reference to its accessor. */
private fun Structure.attributeReferences() {
    for ((name, _) in node.properties()) {
        if (name != "extras" && name != "extensions") ref(name, "accessors")
    }
}

/** Checks joint indices and verifies the shape and count of inverse bind matrices. */
private fun Structure.skin() {
    refs("joints", "nodes", required = true)
    ref("skeleton", "nodes")
    ref("inverseBindMatrices", "accessors")?.let { index ->
        val accessor = root.path("accessors").path(index)
        if (accessor.path("type").asText() != "MAT4" || accessor.path("componentType").intOrNull() != 5126 ||
            accessor.path("count").asInt() < node.path("joints").size()
        ) error("inverseBindMatrices", "SKIN_ACCESSOR", "Expected one floating-point MAT4 per joint")
    }
}

/** Checks local samplers, input accessors, and channel targets. */
private fun Structure.animation() {
    val samplers = node.path("samplers")
    objects("samplers", required = true) {
        val input = ref("input", "accessors", required = true)
        ref("output", "accessors", required = true)
        string("interpolation", choices = setOf("LINEAR", "STEP", "CUBICSPLINE"))
        if (input != null) {
            val accessor = root.path("accessors").path(input)
            if (accessor.path("type").asText() != "SCALAR" || accessor.path("componentType").intOrNull() != 5126 ||
                !accessor.has("min") || !accessor.has("max")
            ) error("input", "ANIMATION_INPUT", "Expected a floating-point SCALAR accessor with min and max")
        }
    }
    val channels = mutableSetOf<Pair<Int, String>>()
    objects("channels", required = true) {
        val sampler = ref("sampler", "animation samplers", required = true, target = samplers)?.let(samplers::get)
        obj("target", required = true) {
            val target = ref("node", "nodes")
            val property = string("path", true, setOf("translation", "rotation", "scale", "weights"))
            if (target != null && property != null) {
                if (!channels.add(target to property)) error("", "ANIMATION_TARGET", "Duplicate animation target")
                val targetNode = root.path("nodes").path(target)
                if (property != "weights" && targetNode.has("matrix")) {
                    error("node", "ANIMATION_TARGET", "A node targeted by a TRS channel cannot define matrix")
                }
                if (sampler != null) animationOutput(sampler, targetNode, property)
            }
        }
    }
}

/** Checks output accessor dimensions and sample counts against the channel and interpolation. */
private fun Structure.animationOutput(sampler: JsonNode, target: JsonNode, property: String) {
    val accessors = root.path("accessors")
    val input = sampler.path("input").intOrNull()?.let(accessors::path) ?: return
    val output = sampler.path("output").intOrNull()?.let(accessors::path) ?: return
    if (!input.isObject || !output.isObject) return
    val type = when (property) {
        "rotation" -> "VEC4"
        "weights" -> "SCALAR"
        else -> "VEC3"
    }
    val components = if (property == "weights") {
        target.path("mesh").intOrNull()?.let {
            root.path("meshes").path(it).path("primitives").path(0).path("targets").size()
        } ?: 0
    } else 1
    val samples = input.path("count").asInt().toLong() *
        (if (sampler.path("interpolation").asText() == "CUBICSPLINE") 3 else 1) * components
    if (components == 0 || output.path("type").asText() != type || output.path("count").asLong() != samples) {
        error("", "ANIMATION_OUTPUT", "Output accessor shape or count does not match the channel")
    }
}

/** Checks the texture index and coordinate set in a material slot. */
private fun Structure.textureInfo() {
    ref("index", "textures", required = true)
    integer("texCoord")
}

/** Checks PBR inputs, texture slots, alpha properties, and double-sided rendering. */
private fun Structure.material() {
    obj("pbrMetallicRoughness") {
        vector("baseColorFactor", 4, unitInterval)
        number("metallicFactor", range = unitInterval)
        number("roughnessFactor", range = unitInterval)
        obj("baseColorTexture") { textureInfo() }
        obj("metallicRoughnessTexture") { textureInfo() }
    }
    obj("normalTexture") { textureInfo(); number("scale") }
    obj("occlusionTexture") { textureInfo(); number("strength", range = unitInterval) }
    obj("emissiveTexture") { textureInfo() }
    vector("emissiveFactor", 3, unitInterval)
    string("alphaMode", choices = setOf("OPAQUE", "MASK", "BLEND"))
    number("alphaCutoff", range = 0.0..Double.MAX_VALUE)
    boolean("doubleSided")
}

/** Checks image source exclusivity, media type, and buffer view restrictions. */
private fun Structure.image() {
    string("uri")
    val view = ref("bufferView", "bufferViews")
    val mimeType = string("mimeType", required = node.has("bufferView"))
    if (mimeType != null && !mimeType.startsWith("image/")) {
        error("mimeType", "IMAGE_MEDIA_TYPE", "Expected an image media type")
    }
    if (node.has("uri") == node.has("bufferView")) {
        error("", "IMAGE_SOURCE", "An image requires exactly one of uri and bufferView")
    }
    if (view != null && root.path("bufferViews").path(view).has("byteStride")) {
        error("bufferView", "IMAGE_SOURCE", "Image bufferView cannot declare byteStride")
    }
}

/** Checks projection-specific fields and near and far clipping planes. */
private fun Structure.camera() {
    val type = string("type", required = true, choices = setOf("orthographic", "perspective"))
    obj("perspective", required = type == "perspective") {
        positive("aspectRatio", false)
        val fov = positive("yfov", true)
        if (fov != null && fov >= Math.PI) error("yfov", "CAMERA_RANGE", "Vertical field of view must be below π")
        val near = positive("znear", true)
        val far = positive("zfar", false)
        if (near != null && far != null && far <= near) error("zfar", "CAMERA_RANGE", "Far plane must follow near plane")
    }
    obj("orthographic", required = type == "orthographic") {
        for (field in listOf("xmag", "ymag")) {
            if (number(field, true) == 0.0) error(field, "CAMERA_RANGE", "Magnification cannot be zero")
        }
        val near = number("znear", true, 0.0..Double.MAX_VALUE)
        val far = positive("zfar", true)
        if (near != null && far != null && far <= near) error("zfar", "CAMERA_RANGE", "Far plane must follow near plane")
    }
}

/** Checks an optional or required finite numeric property greater than zero. */
private fun Structure.positive(key: String, required: Boolean): Double? =
    number(key, required, Double.MIN_VALUE..Double.MAX_VALUE)

/** Checks for multiple parents, non-root scene entries, and graph cycles. */
private fun Structure.hierarchy() {
    val nodes = root.path("nodes")
    if (!nodes.isArray) return
    val parentCount = IntArray(nodes.size())
    val outgoing = nodes.mapIndexed { index, node ->
        node.path("children").takeIf(JsonNode::isArray)?.mapIndexedNotNull { childIndex, child ->
            child.intOrNull()?.takeIf { it in parentCount.indices }?.also {
                if (++parentCount[it] > 1) at("/nodes/$index/children/$childIndex")
                    .error("", "NODE_MULTIPLE_PARENTS", "A node cannot have more than one parent")
            }
        }.orEmpty()
    }
    root.path("scenes").takeIf(JsonNode::isArray)?.forEachIndexed { index, scene ->
        scene.path("nodes").takeIf(JsonNode::isArray)?.forEachIndexed { position, value ->
            val child = value.intOrNull()
            if (child != null && child in parentCount.indices && parentCount[child] > 0) {
                at("/scenes/$index/nodes/$position").error("", "SCENE_ROOT", "Scene node has a parent")
            }
        }
    }
    val pending = ArrayDeque(parentCount.indices.filter { parentCount[it] == 0 })
    while (pending.isNotEmpty()) {
        for (child in outgoing[pending.removeFirst()]) if (--parentCount[child] == 0) pending.addLast(child)
    }
    parentCount.indexOfFirst { it > 0 }.takeIf { it >= 0 }?.let {
        at("/nodes/$it").error("", "NODE_CYCLE", "Node hierarchy contains a cycle")
    }
}

/** Checks declarations and payloads, dispatches extension validation, and reports unsafe index changes. */
private fun Structure.validateExtensions(document: GltfDocument, issues: MutableList<Diagnostic>) {
    val used = names("extensionsUsed")
    val required = names("extensionsRequired")
    node.path("extensionsRequired").takeIf(JsonNode::isArray)?.forEachIndexed { index, value ->
        val name = value.textValue() ?: return@forEachIndexed
        val location = at("/extensionsRequired/$index")
        if (name !in used) location.error("", "EXTENSION_NOT_DECLARED", "$name must also be listed in extensionsUsed")
        if (name in required && name !in document.handlers) {
            location.error("", "UNSUPPORTED_REQUIRED_EXTENSION", "No handler is registered for $name")
        }
    }
    visitObjects(document.json) { path, owner ->
        val container = owner.get("extensions")
        if (container != null && container !is ObjectNode) {
            at(path).error("extensions", "INVALID_PROPERTY", "Expected an extension object")
        }
        (container as? ObjectNode)?.properties()?.forEach { (name, payload) ->
            val location = at(pointer("$path/extensions", name))
            if (!payload.isObject) location.error("", "INVALID_PROPERTY", "Expected an extension payload object")
            if (name !in used) location.error("", "EXTENSION_NOT_DECLARED", "$name must be listed in extensionsUsed")
        }
    }
    for (context in extensions(document)) document.handlers[context.name]?.validate(context)?.let(issues::addAll)
    if (hasOpaqueExtensions(document)) {
        for (changed in document.indices.changedPaths(document.json)) {
            at(changed).error("", "OPAQUE_EXTENSION_INDICES", "Index changes may invalidate opaque extension references")
        }
    }
}
