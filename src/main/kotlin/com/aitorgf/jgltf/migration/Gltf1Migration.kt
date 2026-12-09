package com.aitorgf.jgltf.migration

import com.aitorgf.jgltf.api.GltfStorage
import com.aitorgf.jgltf.extensions.ExtensionHandler
import com.aitorgf.jgltf.io.BinaryPayload
import com.aitorgf.jgltf.extensions.pointer
import com.aitorgf.jgltf.internal.codec.v1.BINARY_BUFFER
import com.aitorgf.jgltf.internal.codec.v1.BINARY_EXTENSION
import com.aitorgf.jgltf.internal.codec.v1.LegacyResources
import com.aitorgf.jgltf.model.GltfDocument
import com.aitorgf.jgltf.model.GltfVersion
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.IOException

/**
 * Migrates a glTF 1.0 document to a new glTF 2.0 document, following the changes between both
 * specifications and gltf-pipeline's `updateVersion`.
 *
 * Dictionaries become arrays in the order of their IDs, and the IDs are kept as names when an object has
 * none. References become indices. Accessor strides move to buffer views, which are split when their
 * accessors need different strides. Attribute semantics gain a set index or an underscore. A node with
 * several meshes gets one child node per extra mesh. `jointName` and `skeletons` become `skin.joints` and
 * `skin.skeleton`, and animation `parameters` are resolved into the samplers. Images bound by
 * `KHR_binary_glTF` reference their buffer view. Materials are approximated by [MaterialMigration], and
 * techniques, programs and shaders are dropped. Binary changes are delegated to [BinaryMigration].
 * Buffers keep their URIs and reuse the resources already loaded by the source document; a GLB 1 body
 * becomes the first buffer, which the new document holds as its GLB BIN chunk.
 *
 * @param source glTF 1.0 document; it is not modified.
 * @param handlers glTF 2.0 extension handlers for the new document.
 */
internal class Gltf1Migration(
    private val source: GltfDocument,
    private val handlers: Map<String, ExtensionHandler>,
    private val storage: GltfStorage,
) {
    private val log = MigrationLog()
    private val root = source.json
    private val target = JsonNodeFactory.instance.objectNode()
    private val ids = HashMap<String, Map<String, Int>>()
    private val usedExtensions = LinkedHashSet<String>()
    private val plan = BinaryPlan()

    /**
     * Builds the glTF 2.0 document.
     *
     * @throws IOException if a buffer of the source document cannot be read.
     */
    fun migrate(): MigrationResult {
        val document = LegacyObject("", root, log)
        for (collection in collections) ids[collection] = indexIds(collection)
        asset(document)
        val binary = buffers(document)
        bufferViews(document)
        accessors(document)
        meshes(document)
        materials(document)
        textures(document)
        objects(document, "samplers") { _, sampler, out ->
            listOf("magFilter", "minFilter", "wrapS", "wrapT").forEach { sampler.copy(it, out) }
        }
        images(document)
        cameras(document)
        val skeletons = nodes(document)
        skins(document, skeletons)
        animations(document)
        objects(document, "scenes") { _, scene, out -> references(scene, "nodes", "nodes", out) }
        reference(document, "scene", "scenes", target)
        for (legacy in listOf("techniques", "programs", "shaders")) {
            if (document.take(legacy)?.isEmpty == false) {
                log.warning(
                    "/$legacy", "LEGACY_SHADING_DROPPED",
                    "glTF 2.0 has no $legacy; materials were approximated with metallic-roughness",
                )
            }
        }
        document.ignore("extensionsUsed", "extensionsRequired")
        document.finish(target, named = false)
        if (usedExtensions.isNotEmpty()) target.putArray("extensionsUsed").apply { usedExtensions.forEach(::add) }
        removeEmptyArrays()

        // Decode through a draft so that the binary changes precede the index snapshot of the final document.
        source.copyWith(target, binary, handlers, GltfVersion.V2_0, storage).use { draft ->
            BinaryMigration(draft, plan, log).run()
            return MigrationResult(draft.copy(), log.diagnostics.toList())
        }
    }

    /**
     * Returns the glTF 2.0 index of every ID of a collection, in the order of the source dictionary. The
     * buffer holding a GLB 1 body comes first, because glTF 2.0 stores the BIN chunk in buffer 0.
     */
    private fun indexIds(collection: String): Map<String, Int> {
        val keys = LegacyResources.objects(root, collection).keys.toMutableList()
        if (collection == "buffers" && binaryBody() != null) {
            keys.remove(BINARY_BUFFER)
            keys.add(0, BINARY_BUFFER)
        }
        return keys.withIndex().associate { it.value to it.index }
    }

    /** Returns the GLB 1 body if the source document has one. */
    private fun binaryBody(): BinaryPayload? =
        (root.path("buffers").get(BINARY_BUFFER) as? ObjectNode)?.let(source::binaryPayload)

    /** Migrates `asset`; `profile` is dropped silently and a premultiplied alpha is reported. */
    private fun asset(document: LegacyObject) {
        val asset = document.take("asset") as? ObjectNode ?: return
        val legacy = LegacyObject("/asset", asset, log)
        val out = target.putObject("asset").put("version", "2.0")
        legacy.ignore("version", "profile")
        legacy.copy("generator", out)
        legacy.copy("copyright", out)
        if (legacy.take("premultipliedAlpha")?.booleanValue() == true) {
            log.warning(
                "/asset/premultipliedAlpha", "PREMULTIPLIED_ALPHA",
                "glTF 2.0 does not declare premultiplied alpha; colors are migrated unchanged",
            )
        }
        legacy.finish(out, named = false)
    }

    /**
     * Migrates every object of a dictionary into a new array, in index order. [migrate] receives the
     * source ID, the source object and the new object, which is completed afterwards unless [migrate]
     * already completed it with [LegacyObject.finish].
     */
    private fun objects(
        document: LegacyObject,
        collection: String,
        named: Boolean = true,
        migrate: (String, LegacyObject, ObjectNode) -> Unit,
    ): ArrayNode {
        document.take(collection)
        val array = target.putArray(collection)
        val objects = LegacyResources.objects(root, collection)
        for (id in ids.getValue(collection).keys) {
            val legacy = LegacyObject(pointer("/$collection", id), objects.getValue(id), log)
            val out = array.addObject()
            migrate(id, legacy, out)
            if (!legacy.finished) legacy.finish(out, defaultName = id, named = named)
        }
        return array
    }

    /** Migrates buffers and returns the GLB 1 body, which becomes buffer 0 without a URI. */
    private fun buffers(document: LegacyObject): BinaryPayload? {
        val body = binaryBody()
        objects(document, "buffers") { id, buffer, out ->
            val bytes = LegacyResources.bufferSlice(source, id, buffer.node)
            buffer.ignore("byteLength", "type")
            if (body != null && id == BINARY_BUFFER) buffer.ignore("uri") else buffer.copy("uri", out)
            out.put("byteLength", bytes.size)
        }
        return body
    }

    /** Migrates buffer views. Missing lengths are completed once accessors are known. */
    private fun bufferViews(document: LegacyObject) {
        objects(document, "bufferViews") { _, view, out ->
            reference(view, "buffer", "buffers", out)
            view.copy("byteOffset", out)
            view.copy("byteLength", out)
            view.copy("target", out)
        }
    }

    /**
     * Migrates accessors, then moves their strides to the buffer views. A view shared by vertex attributes
     * that need different strides, or by vertex attributes and other data, is split into one view per stride.
     */
    private fun accessors(document: LegacyObject) {
        val vertexIds = LegacyResources.objects(root, "meshes").values.flatMap { mesh ->
            mesh.path("primitives").flatMap { primitive -> primitive.path("attributes").mapNotNull(JsonNode::textValue) }
        }.toSet()
        val layouts = mutableListOf<AccessorLayout>()
        objects(document, "accessors") { id, accessor, out ->
            reference(accessor, "bufferView", "bufferViews", out)
            listOf("byteOffset", "componentType", "count", "type", "min", "max").forEach { accessor.copy(it, out) }
            val size = elementSize(out)
            val stride = accessor.take("byteStride")?.intValue()?.takeIf { it > 0 } ?: size
            plan.accessorPaths += accessor.path
            out.get("bufferView")?.intValue()?.let { view ->
                layouts += AccessorLayout(out, view, out.path("byteOffset").asInt(0), stride, size, out.path("count").asInt(0), id in vertexIds)
            }
        }
        val views = target.get("bufferViews") as ArrayNode
        for ((view, members) in layouts.groupBy { it.view }) {
            completeLength(views[view] as ObjectNode, members)
            val vertexCount = members.count { it.vertex }
            val groups = members.groupBy { layout ->
                if (!layout.vertex) 0 else if (vertexCount > 1 || layout.stride != layout.elementSize) layout.stride else 0
            }
            groups.entries.forEachIndexed { index, (stride, group) ->
                val viewIndex = if (index == 0) view else views.size().also { views.add(views[view].deepCopy()) }
                val out = views[viewIndex] as ObjectNode
                if (stride > 0) {
                    out.put("byteStride", stride)
                    if (stride % 4 != 0 || stride !in 4..252) {
                        log.error(
                            "/bufferViews/${ids.getValue("bufferViews").entries.first { it.value == view }.key}",
                            "BYTE_STRIDE", "glTF 2.0 needs a vertex stride that is a multiple of 4 between 4 and 252, found $stride",
                        )
                    }
                }
                group.forEach { it.accessor.put("bufferView", viewIndex) }
                if (groups.size > 1) narrow(out, group)
            }
        }
    }

    /** Restricts a split view to the bytes its accessors read and makes their offsets relative to it. */
    private fun narrow(view: ObjectNode, members: List<AccessorLayout>) {
        val start = members.minOf { it.offset }
        val end = members.maxOf { it.end() }
        view.put("byteOffset", view.path("byteOffset").asLong(0) + start).put("byteLength", end - start)
        members.forEach { it.accessor.put("byteOffset", it.offset - start) }
    }

    /** Sets a missing or zero view length to the end of the last accessor that reads it. */
    private fun completeLength(view: ObjectNode, members: List<AccessorLayout>) {
        if (view.path("byteLength").asInt(0) > 0) return
        view.put("byteLength", members.maxOf { it.end() })
    }

    /** Migrates meshes and renames their attribute semantics to the glTF 2.0 conventions. */
    private fun meshes(document: LegacyObject) {
        objects(document, "meshes") { _, mesh, out ->
            val primitives = out.putArray("primitives")
            mesh.take("primitives")?.forEachIndexed { index, value ->
                val primitive = LegacyObject("${mesh.pointerTo("primitives")}/$index", value as? ObjectNode ?: return@forEachIndexed, log)
                val migrated = primitives.addObject()
                val attributes = migrated.putObject("attributes")
                (primitive.take("attributes") as? ObjectNode)?.properties()?.forEach { (name, accessor) ->
                    val semantic = semantic(name)
                    val path = pointer(primitive.pointerTo("attributes"), name)
                    if (attributes.has(semantic)) {
                        log.warning(path, "DUPLICATE_SEMANTIC", "$name maps to $semantic, which is already defined; it was dropped")
                        return@forEach
                    }
                    index(accessor, "accessors", path)?.let { accessorIndex ->
                        attributes.put(semantic, accessorIndex)
                        if (semantic == "POSITION") plan.positions += accessorIndex
                        if (semantic.startsWith("JOINTS_")) plan.joints += accessorIndex
                    }
                }
                reference(primitive, "indices", "accessors", migrated)
                reference(primitive, "material", "materials", migrated)
                val mode = primitive.take("mode") ?: primitive.take("primitive")
                migrated.put("mode", mode?.intValue() ?: 4)
                primitive.finish(migrated, named = false)
            }
        }
    }

    /** Migrates materials with [MaterialMigration]. */
    private fun materials(document: LegacyObject) {
        val techniques = LegacyResources.objects(root, "techniques")
        val migration = MaterialMigration(log, techniques, { value, path -> index(value, "textures", path) }, usedExtensions)
        objects(document, "materials") { id, material, out -> migration.migrate(material, id, out) }
    }

    /** Migrates textures; format, internal format, target and type are reported if they are not the defaults. */
    private fun textures(document: LegacyObject) {
        val defaults = mapOf("format" to 6408, "internalFormat" to 6408, "target" to 3553, "type" to 5121)
        objects(document, "textures") { _, texture, out ->
            reference(texture, "sampler", "samplers", out)
            reference(texture, "source", "images", out)
            for ((key, default) in defaults) {
                val value = texture.take(key) ?: continue
                if (value.intValue() != default) {
                    log.warning(texture.pointerTo(key), "TEXTURE_FORMAT_DROPPED", "glTF 2.0 textures have no $key; $value was dropped")
                }
            }
        }
    }

    /** Migrates images, turning a `KHR_binary_glTF` binding into a buffer view and media type. */
    private fun images(document: LegacyObject) {
        objects(document, "images") { id, image, out ->
            val binding = image.node.path("extensions").get(BINARY_EXTENSION) as? ObjectNode
            if (binding != null) {
                image.ignore("uri")
                index(binding.path("bufferView"), "bufferViews", "${image.pointerTo("extensions")}/$BINARY_EXTENSION/bufferView")
                    ?.let { out.put("bufferView", it) }
                binding.get("mimeType")?.textValue()?.let { out.put("mimeType", it) }
                image.finish(out, defaultName = id, handledExtensions = setOf(BINARY_EXTENSION))
            } else {
                image.copy("uri", out)
            }
        }
    }

    /** Migrates cameras, removing a zero aspect ratio and replacing a zero vertical field of view. */
    private fun cameras(document: LegacyObject) {
        objects(document, "cameras") { _, camera, out ->
            camera.copy("type", out)
            for (projection in listOf("perspective", "orthographic")) {
                val values = camera.take(projection) as? ObjectNode ?: continue
                val copy = values.deepCopy()
                if (copy.path("aspectRatio").asDouble(1.0) == 0.0) copy.remove("aspectRatio")
                if (copy.has("yfov") && copy.path("yfov").asDouble() == 0.0) {
                    copy.put("yfov", 1.0)
                    log.warning("${camera.pointerTo(projection)}/yfov", "CAMERA_RANGE", "A zero yfov was replaced by 1 radian")
                }
                out.set<JsonNode>(projection, copy)
            }
        }
    }

    /**
     * Migrates nodes. Extra meshes become child nodes, joint names are collected for the skins and the
     * first skeleton of each skinned node becomes the skeleton of its skin.
     *
     * @return the skeleton root node index of each skin index.
     */
    private fun nodes(document: LegacyObject): Map<Int, Int> {
        val skeletons = HashMap<Int, Int>()
        val extra = mutableListOf<ObjectNode>()
        val count = ids.getValue("nodes").size
        objects(document, "nodes") { id, node, out ->
            references(node, "children", "nodes", out)
            reference(node, "camera", "cameras", out)
            listOf("matrix", "translation", "rotation", "scale").forEach { node.copy(it, out) }
            node.take("jointName")?.textValue()?.let { name ->
                val index = ids.getValue("nodes").getValue(id)
                if (plan.jointNames.putIfAbsent(name, index) != null) {
                    log.warning(node.pointerTo("jointName"), "DUPLICATE_JOINT_NAME", "Joint name $name is used by several nodes; the first one is used")
                }
            }
            val skin = node.take("skin")?.let { index(it, "skins", node.pointerTo("skin")) }
            val meshes = node.take("meshes")?.mapIndexedNotNull { i, mesh -> index(mesh, "meshes", "${node.pointerTo("meshes")}/$i") }.orEmpty()
            val roots = node.take("skeletons")?.mapIndexedNotNull { i, root -> index(root, "nodes", "${node.pointerTo("skeletons")}/$i") }.orEmpty()
            if (meshes.isNotEmpty()) {
                out.put("mesh", meshes[0])
                skin?.let { out.put("skin", it) }
                for (mesh in meshes.drop(1)) {
                    val child = JsonNodeFactory.instance.objectNode().put("mesh", mesh)
                    skin?.let { child.put("skin", it) }
                    child.put("name", "${node.node.path("name").textValue() ?: id}-mesh${extra.size}")
                    val childIndex = count + extra.size
                    extra += child
                    (out.get("children") as? ArrayNode ?: out.putArray("children")).add(childIndex)
                }
            } else if (skin != null) {
                log.warning(node.pointerTo("skin"), "SKIN_WITHOUT_MESH", "glTF 2.0 skins apply to meshes; the skin of a node without meshes was dropped")
            }
            if (skin != null && roots.isNotEmpty()) {
                val previous = skeletons.putIfAbsent(skin, roots[0])
                if (previous != null && previous != roots[0] || roots.size > 1) {
                    log.warning(node.pointerTo("skeletons"), "SKELETON_ROOT", "glTF 2.0 skins have a single skeleton root; node ${roots[0]} is used")
                }
            }
        }
        val nodes = target.get("nodes") as ArrayNode
        extra.forEach(nodes::add)
        return skeletons
    }

    /** Migrates skins: joint names become node indices and a bind shape matrix is left to [BinaryMigration]. */
    private fun skins(document: LegacyObject, skeletons: Map<Int, Int>) {
        objects(document, "skins") { id, skin, out ->
            val index = ids.getValue("skins").getValue(id)
            reference(skin, "inverseBindMatrices", "accessors", out)
            val joints = out.putArray("joints")
            skin.take("jointNames")?.forEachIndexed { i, name ->
                val node = plan.jointNames[name.asText()]
                if (node == null) {
                    log.error("${skin.pointerTo("jointNames")}/$i", "INVALID_REFERENCE", "No node has the joint name ${name.asText()}")
                } else {
                    joints.add(node)
                }
            }
            skeletons[index]?.let { out.put("skeleton", it) }
            val bindShape = skin.take("bindShapeMatrix")
                ?.takeIf { it.isArray && it.size() == 16 && it.all(JsonNode::isNumber) }
                ?.map { it.doubleValue() }
            if (bindShape != null && bindShape != IDENTITY) plan.bindShapes[index] = bindShape.toDoubleArray() to skin.path
        }
    }

    /** Migrates animations, resolving sampler parameters to accessors and channel targets to nodes. */
    private fun animations(document: LegacyObject) {
        objects(document, "animations") { _, animation, out ->
            val parameters = animation.take("parameters") as? ObjectNode
            val samplerIds = HashMap<String, Int>()
            val samplers = out.putArray("samplers")
            (animation.take("samplers") as? ObjectNode)?.properties()?.forEach { (samplerId, value) ->
                val sampler = LegacyObject(pointer(animation.pointerTo("samplers"), samplerId), value as? ObjectNode ?: return@forEach, log)
                val migrated = samplers.addObject()
                samplerIds[samplerId] = samplers.size() - 1
                for (key in listOf("input", "output")) {
                    val parameter = sampler.take(key)?.textValue()
                    val accessor = parameter?.let { parameters?.get(it) }
                    val path = if (accessor != null) pointer(animation.pointerTo("parameters"), parameter) else sampler.pointerTo(key)
                    index(accessor ?: sampler.node.path(key), "accessors", path)?.let {
                        migrated.put(key, it)
                        if (key == "input") plan.animationInputs += it
                    }
                }
                sampler.copy("interpolation", migrated)
                sampler.finish(migrated, named = false)
            }
            val channels = out.putArray("channels")
            animation.take("channels")?.forEachIndexed { i, value ->
                val channel = LegacyObject("${animation.pointerTo("channels")}/$i", value as? ObjectNode ?: return@forEachIndexed, log)
                val migrated = channels.addObject()
                val sampler = channel.take("sampler")?.textValue()
                samplerIds[sampler]?.let { migrated.put("sampler", it) }
                    ?: log.error(channel.pointerTo("sampler"), "INVALID_REFERENCE", "Unknown animation sampler $sampler")
                (channel.take("target") as? ObjectNode)?.let { targetNode ->
                    val legacyTarget = LegacyObject(channel.pointerTo("target"), targetNode, log)
                    val migratedTarget = migrated.putObject("target")
                    legacyTarget.take("id")?.let { node -> index(node, "nodes", legacyTarget.pointerTo("id"))?.let { migratedTarget.put("node", it) } }
                    legacyTarget.copy("path", migratedTarget)
                    legacyTarget.finish(migratedTarget, named = false)
                }
                channel.finish(migrated, named = false)
            }
        }
    }

    /** Migrates an ID reference to an index under the same key, omitting it with an error if it is unknown. */
    private fun reference(source: LegacyObject, key: String, collection: String, out: ObjectNode) {
        val value = source.take(key) ?: return
        index(value, collection, source.pointerTo(key))?.let { out.put(key, it) }
    }

    /** Migrates an array of ID references, omitting unknown IDs with an error. */
    private fun references(source: LegacyObject, key: String, collection: String, out: ObjectNode) {
        val values = source.take(key) ?: return
        val array = out.putArray(key)
        values.forEachIndexed { i, value -> index(value, collection, "${source.pointerTo(key)}/$i")?.let(array::add) }
    }

    /** Returns the glTF 2.0 index of an ID, or null after reporting an unknown ID at [path]. */
    private fun index(value: JsonNode, collection: String, path: String): Int? {
        val index = value.textValue()?.let { ids[collection]?.get(it) }
        if (index == null) log.error(path, "INVALID_REFERENCE", "Unknown ID $value in /$collection; the reference was omitted")
        return index
    }

    /** Removes empty arrays from the migrated core objects, leaving extras and extension payloads untouched. */
    private fun removeEmptyArrays(node: JsonNode = target) {
        if (node is ObjectNode) {
            node.properties().filter { it.value is ArrayNode && it.value.isEmpty }.map { it.key }.forEach(node::remove)
            node.properties().forEach { (key, child) -> if (key != "extras" && key != "extensions") removeEmptyArrays(child) }
        } else if (node is ArrayNode) {
            node.forEach(::removeEmptyArrays)
        }
    }

    private companion object {
        /** Root dictionaries that become arrays. */
        val collections = listOf(
            "accessors", "animations", "buffers", "bufferViews", "cameras", "images", "materials",
            "meshes", "nodes", "samplers", "scenes", "skins", "textures",
        )

        /** Column-major 4×4 identity. */
        val IDENTITY = listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0)

        /** Bytes per element of a migrated accessor, or 0 if its type is unknown. */
        fun elementSize(accessor: ObjectNode): Int {
            val component = when (accessor.path("componentType").asInt()) {
                5120, 5121 -> 1
                5122, 5123 -> 2
                5125, 5126 -> 4
                else -> 0
            }
            val count = when (accessor.path("type").asText()) {
                "SCALAR" -> 1
                "VEC2" -> 2
                "VEC3" -> 3
                "VEC4", "MAT2" -> 4
                "MAT3" -> 9
                "MAT4" -> 16
                else -> 0
            }
            return component * count
        }

        /**
         * Maps a glTF 1.0 semantic to glTF 2.0: `TEXCOORD`, `COLOR`, `JOINT` and `WEIGHT` gain a set index
         * (`_0` by default) and the plural form, and unknown semantics gain the application-specific `_`.
         */
        fun semantic(name: String): String {
            if (name in setOf("POSITION", "NORMAL", "TANGENT") || name.startsWith("_")) return name
            val match = Regex("^(TEXCOORD|COLOR|JOINTS?|WEIGHTS?)(_\\d+)?$").matchEntire(name) ?: return "_$name"
            val base = when (match.groupValues[1]) {
                "JOINT", "JOINTS" -> "JOINTS"
                "WEIGHT", "WEIGHTS" -> "WEIGHTS"
                else -> match.groupValues[1]
            }
            return base + match.groupValues[2].ifEmpty { "_0" }
        }
    }
}
