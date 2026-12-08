package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.importer.obj.IntArrayBuilder

/**
 * Mesh that the edge collapse edits: the triangle primitives of one glTF mesh, welded by position.
 *
 * A *vertex* is a distinct position shared by every primitive. A *wedge* is one set of attribute values of a
 * vertex within a primitive: vertices on texture seams, hard edges or material borders have several. Each
 * triangle corner references a wedge, and the vertex of a corner is the vertex of its wedge. The faces
 * around each vertex form a linked list of corners.
 *
 * @property primitives source primitives; their vertex records hold the wedge attributes.
 */
internal class WorkingMesh private constructor(val primitives: List<PrimitiveInput>) {
    /** Number of vertices. */
    var vertexCount = 0
        private set

    /** Vertex positions, three values each. */
    lateinit var positions: DoubleArray
        private set

    /** Whether a vertex was merged into another. */
    lateinit var vertexDead: BooleanArray
        private set

    /** First corner of the face list of each vertex, or -1. */
    lateinit var firstCorner: IntArray
        private set

    /** Number of wedges. */
    var wedgeCount = 0
        private set

    /** Vertex of each wedge. */
    lateinit var wedgeVertex: IntArray
        private set

    /** Primitive of each wedge. */
    lateinit var wedgePrimitive: IntArray
        private set

    /** glTF vertex of each wedge in its primitive, which locates its attribute record. */
    lateinit var wedgeRecord: IntArray
        private set

    /** Number of faces, including removed ones. */
    var faceCount = 0
        private set

    /** Wedge of each face corner, three per face. */
    lateinit var cornerWedge: IntArray
        private set

    /** Next corner in the face list of the same vertex, or -1. */
    lateinit var nextCorner: IntArray
        private set

    /** Whether a face was removed by a collapse. */
    lateinit var faceDead: BooleanArray
        private set

    /** Number of faces not removed. */
    var liveFaces = 0
        internal set

    /** Returns the vertex of a corner. */
    fun cornerVertex(corner: Int): Int = wedgeVertex[cornerWedge[corner]]

    /** Returns the texture coordinate [component] (0 for u, 1 for v) of a wedge, or 0 without `TEXCOORD_0`. */
    fun texture(wedge: Int, component: Int): Double {
        val primitive = primitives[wedgePrimitive[wedge]]
        if (primitive.textureOffset < 0) return 0.0
        return primitive.records[wedgeRecord[wedge] * primitive.stride + primitive.textureOffset + component]
    }

    /** Returns whether two vertex records of a primitive hold the same values. */
    private fun sameRecord(primitive: PrimitiveInput, a: Int, b: Int): Boolean {
        val stride = primitive.stride
        for (i in 0 until stride) if (primitive.records[a * stride + i] != primitive.records[b * stride + i]) return false
        return true
    }

    /** Welds the vertices, deduplicates the wedges, drops degenerate triangles and links the face lists. */
    private fun build() {
        val totalVertices = primitives.sumOf { it.vertexCount }
        val totalFaces = primitives.sumOf { it.triangles.size / 3 }
        val welder = PositionWelder(totalVertices)
        wedgeVertex = IntArray(totalVertices)
        wedgePrimitive = IntArray(totalVertices)
        wedgeRecord = IntArray(totalVertices)
        val nextWedge = IntArray(totalVertices)
        val firstWedge = IntArray(totalVertices) { -1 }
        cornerWedge = IntArray(totalFaces * 3)
        primitives.forEachIndexed { p, primitive ->
            val wedgeOf = IntArray(primitive.vertexCount)
            for (vertex in 0 until primitive.vertexCount) {
                val position = primitive.positions
                val weld = welder.index(position[vertex * 3], position[vertex * 3 + 1], position[vertex * 3 + 2])
                var wedge = firstWedge[weld]
                while (wedge >= 0 && !(wedgePrimitive[wedge] == p && sameRecord(primitive, wedgeRecord[wedge], vertex))) {
                    wedge = nextWedge[wedge]
                }
                if (wedge < 0) {
                    wedge = wedgeCount++
                    wedgeVertex[wedge] = weld
                    wedgePrimitive[wedge] = p
                    wedgeRecord[wedge] = vertex
                    nextWedge[wedge] = firstWedge[weld]
                    firstWedge[weld] = wedge
                }
                wedgeOf[vertex] = wedge
            }
            val triangles = primitive.triangles
            for (t in 0 until triangles.size / 3) {
                val w0 = wedgeOf[triangles[t * 3]]
                val w1 = wedgeOf[triangles[t * 3 + 1]]
                val w2 = wedgeOf[triangles[t * 3 + 2]]
                val v0 = wedgeVertex[w0]
                val v1 = wedgeVertex[w1]
                val v2 = wedgeVertex[w2]
                if (v0 == v1 || v1 == v2 || v0 == v2) continue
                cornerWedge[faceCount * 3] = w0
                cornerWedge[faceCount * 3 + 1] = w1
                cornerWedge[faceCount * 3 + 2] = w2
                faceCount++
            }
        }
        vertexCount = welder.size
        positions = welder.positions.copyOf(vertexCount * 3)
        vertexDead = BooleanArray(vertexCount)
        cornerWedge = cornerWedge.copyOf(faceCount * 3)
        faceDead = BooleanArray(faceCount)
        liveFaces = faceCount
        firstCorner = IntArray(vertexCount) { -1 }
        nextCorner = IntArray(faceCount * 3)
        for (corner in faceCount * 3 - 1 downTo 0) {
            val vertex = cornerVertex(corner)
            nextCorner[corner] = firstCorner[vertex]
            firstCorner[vertex] = corner
        }
    }

    /**
     * Replaces the face list of [target] with the live corners of the lists of [target] and [other], whose
     * list becomes empty.
     */
    fun mergeFaceLists(target: Int, other: Int) {
        var head = -1
        var tail = -1
        for (start in intArrayOf(firstCorner[target], firstCorner[other])) {
            var corner = start
            while (corner >= 0) {
                val next = nextCorner[corner]
                if (!faceDead[corner / 3]) {
                    if (tail < 0) head = corner else nextCorner[tail] = corner
                    tail = corner
                }
                corner = next
            }
        }
        if (tail >= 0) nextCorner[tail] = -1
        firstCorner[target] = head
        firstCorner[other] = -1
    }

    /** Marks [vertex] as merged into another vertex. */
    fun killVertex(vertex: Int) {
        vertexDead[vertex] = true
    }

    /**
     * Returns the geometry of each primitive from the live faces: every wedge in use becomes one glTF vertex,
     * numbered in order of first use.
     */
    fun extract(): List<PrimitiveOutput> {
        val newIndex = IntArray(wedgeCount) { -1 }
        val vertices = primitives.map { IntArrayBuilder() }
        val indices = primitives.map { IntArrayBuilder() }
        for (face in 0 until faceCount) {
            if (faceDead[face]) continue
            val primitive = wedgePrimitive[cornerWedge[face * 3]]
            for (k in 0 until 3) {
                val wedge = cornerWedge[face * 3 + k]
                if (newIndex[wedge] < 0) {
                    newIndex[wedge] = vertices[primitive].size
                    vertices[primitive].add(wedge)
                }
                indices[primitive].add(newIndex[wedge])
            }
        }
        return primitives.mapIndexed { p, primitive ->
            val used = vertices[p].toArray()
            val stride = primitive.stride
            val positions = DoubleArray(used.size * 3)
            val records = DoubleArray(used.size * stride)
            used.forEachIndexed { i, wedge ->
                System.arraycopy(this.positions, wedgeVertex[wedge] * 3, positions, i * 3, 3)
                System.arraycopy(primitive.records, wedgeRecord[wedge] * stride, records, i * stride, stride)
            }
            PrimitiveOutput(primitive, used.size, positions, records, indices[p].toArray())
        }
    }

    internal companion object {
        /** Builds the working mesh of the triangle primitives of one glTF mesh. */
        fun of(primitives: List<PrimitiveInput>): WorkingMesh = WorkingMesh(primitives).also { it.build() }
    }
}
