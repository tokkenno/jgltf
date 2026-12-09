package com.aitorgf.jgltf.importer.stl

import com.aitorgf.jgltf.importer.obj.FloatArrayBuilder
import com.aitorgf.jgltf.importer.obj.IntArrayBuilder
import com.aitorgf.jgltf.importer.obj.UpAxis
import kotlin.math.sqrt

/** Builds indexed geometry with flat normals, sharing vertices only when position and normal agree. */
internal class StlMesh(private val upAxis: UpAxis) {
    val positions = FloatArrayBuilder()
    val normals = FloatArrayBuilder()
    val indices = IntArrayBuilder()
    var skipped = 0
        private set

    private val vertices = HashMap<Pair<StlVector, StlVector>, Int>()

    /** Appends a triangle with its winding-derived normal, or counts it as skipped if it has no area. */
    fun face(a: StlVector, b: StlVector, c: StlVector) {
        val x1 = b.x.toDouble() - a.x
        val y1 = b.y.toDouble() - a.y
        val z1 = b.z.toDouble() - a.z
        val x2 = c.x.toDouble() - a.x
        val y2 = c.y.toDouble() - a.y
        val z2 = c.z.toDouble() - a.z
        val x = y1 * z2 - z1 * y2
        val y = z1 * x2 - x1 * z2
        val z = x1 * y2 - y1 * x2
        val length = sqrt(x * x + y * y + z * z)
        if (length == 0.0) {
            skipped++
            return
        }
        val normal = rotate(StlVector((x / length).toFloat(), (y / length).toFloat(), (z / length).toFloat()))
        indices.add(vertex(rotate(a), normal))
        indices.add(vertex(rotate(b), normal))
        indices.add(vertex(rotate(c), normal))
    }

    /** Returns the index of the given position and normal, appending their data on first use. */
    private fun vertex(position: StlVector, normal: StlVector): Int = vertices.getOrPut(position to normal) {
        val index = positions.size / 3
        positions.add(position.x)
        positions.add(position.y)
        positions.add(position.z)
        normals.add(normal.x)
        normals.add(normal.y)
        normals.add(normal.z)
        index
    }

    /** Rotates a vector to glTF's up axis and canonicalizes signed zero for vertex matching. */
    private fun rotate(vector: StlVector): StlVector {
        val (x, y, z) = vector
        val rotated = when (upAxis) {
            UpAxis.X -> StlVector(-y, x, z)
            UpAxis.Y -> vector
            UpAxis.Z -> StlVector(x, z, -y)
        }
        return StlVector(rotated.x + 0f, rotated.y + 0f, rotated.z + 0f)
    }
}
