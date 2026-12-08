package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.model.accessor.Accessor
import com.aitorgf.jgltf.model.accessor.AccessorType
import com.aitorgf.jgltf.model.accessor.ComponentType
import com.aitorgf.jgltf.model.mesh.Primitive
import com.aitorgf.jgltf.model.mesh.PrimitiveMode
import java.io.IOException

/**
 * Decoded data of one triangle primitive.
 *
 * @property index index of the primitive in its mesh.
 * @property positionSource accessor of the base `POSITION`.
 * @property vertexCount number of glTF vertices.
 * @property positions base positions, three values per vertex.
 * @property attributes the other attributes, in record order.
 * @property stride values per vertex record.
 * @property records attribute values of every vertex, [stride] values each. Collapses overwrite them.
 * @property triangles three vertex indices per triangle.
 */
internal class PrimitiveInput(
    val index: Int,
    val positionSource: Accessor,
    val vertexCount: Int,
    val positions: DoubleArray,
    val attributes: List<AttributeSpec>,
    val stride: Int,
    val records: DoubleArray,
    val triangles: IntArray,
) {
    /** Offset of `TEXCOORD_0` in the vertex record, or -1 when the primitive has none. */
    val textureOffset: Int = attributes.firstOrNull { it.kind == AttributeKind.TEXTURE }?.offset ?: -1

    internal companion object {
        private val integerTypes = setOf(
            ComponentType.BYTE, ComponentType.UNSIGNED_BYTE, ComponentType.SHORT,
            ComponentType.UNSIGNED_SHORT, ComponentType.UNSIGNED_INT,
        )

        /**
         * Decodes a triangle, strip or fan primitive.
         *
         * @throws IOException if an accessor is missing, malformed or does not match the vertex count.
         */
        fun read(index: Int, primitive: Primitive): PrimitiveInput {
            val base = primitive.attributes ?: throw IOException("The primitive has no attributes")
            val position = base["POSITION"] ?: throw IOException("The primitive has no POSITION")
            val positions = position.readComponents()
            if (position.type != AccessorType.VEC3) throw IOException("POSITION must be VEC3")
            val count = positions.size / 3
            val specs = mutableListOf<AttributeSpec>()
            val sources = mutableListOf<DoubleArray>()
            var stride = 0
            /** Adds one attribute to the record layout after checking its vertex count. */
            fun add(name: String, target: Int, accessor: Accessor) {
                val type = accessor.type ?: throw IOException("Attribute $name has no type")
                val componentType = accessor.componentType ?: throw IOException("Attribute $name has no componentType")
                val values = accessor.readComponents()
                if (values.size != count * type.componentCount) throw IOException("Attribute $name does not have one value per vertex")
                val normalized = accessor.normalized == true
                val kind = when {
                    target >= 0 -> AttributeKind.LINEAR
                    name == "TEXCOORD_0" -> AttributeKind.TEXTURE
                    name == "NORMAL" -> AttributeKind.NORMAL
                    name == "TANGENT" -> AttributeKind.TANGENT
                    name.startsWith("JOINTS_") || name.startsWith("WEIGHTS_") -> AttributeKind.NEAREST
                    componentType in integerTypes && !normalized -> AttributeKind.NEAREST
                    else -> AttributeKind.LINEAR
                }
                val bounds = accessor.json.has("min") && accessor.json.has("max")
                specs += AttributeSpec(name, target, kind, type, componentType, normalized, bounds, accessor, stride)
                sources += values
                stride += type.componentCount
            }
            for ((name, accessor) in base) if (name != "POSITION") add(name, -1, accessor)
            primitive.targets.forEachIndexed { target, morph ->
                for ((name, accessor) in morph.attributes) add(name, target, accessor)
            }
            val records = DoubleArray(count * stride)
            specs.forEachIndexed { i, spec ->
                val values = sources[i]
                val width = spec.components
                for (vertex in 0 until count) {
                    System.arraycopy(values, vertex * width, records, vertex * stride + spec.offset, width)
                }
            }
            val indices = primitive.indices?.readComponents()?.let { values ->
                IntArray(values.size) { i ->
                    val value = values[i]
                    if (value < 0 || value >= count || value != Math.floor(value)) throw IOException("Index out of range")
                    value.toInt()
                }
            } ?: IntArray(count) { it }
            return PrimitiveInput(index, position, count, positions, specs, stride, records, triangles(primitive.mode ?: PrimitiveMode.TRIANGLES, indices))
        }

        /** Converts the indices of a triangle list, strip or fan to a triangle list. */
        fun triangles(mode: PrimitiveMode, indices: IntArray): IntArray = when (mode) {
            PrimitiveMode.TRIANGLES -> indices.copyOf(indices.size - indices.size % 3)
            PrimitiveMode.TRIANGLE_STRIP -> IntArray(maxOf(0, indices.size - 2) * 3) { i ->
                val triangle = i / 3
                val corner = i % 3
                // Odd triangles swap their first two vertices to keep the winding.
                val order = if (triangle % 2 == 0) corner else intArrayOf(1, 0, 2)[corner]
                indices[triangle + order]
            }
            PrimitiveMode.TRIANGLE_FAN -> IntArray(maxOf(0, indices.size - 2) * 3) { i ->
                val triangle = i / 3
                when (i % 3) {
                    0 -> indices[triangle + 1]
                    1 -> indices[triangle + 2]
                    else -> indices[0]
                }
            }
            else -> throw IllegalArgumentException("Not a triangle mode: $mode")
        }
    }
}
