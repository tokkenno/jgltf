package com.aitorgf.jgltf.simplify

import com.aitorgf.jgltf.simplify.Quadrics.SIZE3
import com.aitorgf.jgltf.simplify.Quadrics.SIZE5
import kotlin.math.sqrt

/**
 * Simplifies a [WorkingMesh] by collapsing edges in order of cost, with the texture-aware quadric error
 * metric of Garland and Heckbert (1998) and the behaviour of texdeci.
 *
 * Each vertex has a geometric quadric and each wedge a quadric over (x, y, z, u, v): the planes of its own
 * faces with their texture coordinates, plus the geometric planes of the other faces around the vertex.
 * Collapsing an edge merges the one or two pairs of wedges that its faces join. The new position minimizes
 * the error of the pair with the higher cost, and the other pair only chooses its texture coordinates at that
 * position, so both sides of a texture seam stay together. The cost is the error divided by the quality of
 * the worst triangle left (at most [SimplifyOptions.qualityThreshold]), multiplied by the extra wedges of the
 * two vertices. Collapses that would change the topology (the link condition) are not performed.
 *
 * Costs are computed when an edge enters the heap; an entry becomes stale, and is skipped, once one of its
 * vertices changes.
 *
 * @param mesh mesh to edit in place.
 * @param options parameters of the cost and the placement.
 */
internal class EdgeCollapser(private val mesh: WorkingMesh, private val options: SimplifyOptions) {
    private val vertexQuadrics = DoubleArray(mesh.vertexCount * SIZE3)
    private val wedgeQuadrics = DoubleArray(mesh.wedgeCount * SIZE5)
    private val locked = BooleanArray(mesh.vertexCount)
    private val changed = IntArray(mesh.vertexCount)
    private var time = 0
    private val heap = CollapseHeap()
    private val solver = QuadricSolver()

    private val seen = IntArray(mesh.vertexCount)
    private var seenToken = 0
    private val linkSeen = IntArray(mesh.vertexCount)
    private val linkCommon = IntArray(mesh.vertexCount)
    private var linkToken = 0
    private val edgeCount = IntArray(mesh.vertexCount)
    private val edgeSeen = IntArray(mesh.vertexCount)
    private var edgeToken = 0

    private val pairA = IntArray(2)
    private val pairB = IntArray(2)
    private var pairs = 0
    private val sharedFaces = IntArray(MAX_SHARED)
    private var shared = 0
    private val sums = DoubleArray(2 * SIZE5)
    private val optimum = DoubleArray(10)
    private val end0 = DoubleArray(5)
    private val end1 = DoubleArray(5)
    private val candidate = DoubleArray(5)
    private val triangle = DoubleArray(9)
    private val costs = DoubleArray(2)
    private var positionPair = 0
    private var lastQuality = 1.0
    private var collapseError = 0.0
    private var wedges = IntArray(16)
    private var otherWedges = IntArray(16)

    /** Largest quadric error of the collapses performed so far. */
    var maxError = 0.0
        private set

    /**
     * Collapses edges until at most [targetFaces] faces are left or no collapse is possible.
     *
     * @return the number of faces left.
     */
    fun run(targetFaces: Int): Int {
        if (mesh.liveFaces <= targetFaces) return mesh.liveFaces
        initQuadrics()
        initHeap()
        var limit = maxOf(heap.size * 2, 1024)
        while (mesh.liveFaces > targetFaces && heap.size > 0) {
            heap.pop()
            val a = heap.topFirst
            val b = heap.topSecond
            if (!valid(a, b, heap.topStamp) || !linkCondition(a, b)) continue
            val cost = evaluate(a, b)
            if (!cost.isFinite() || collapseError > options.maxError) continue
            execute(a, b)
            if (heap.size > limit) {
                heap.retain(::valid)
                limit = maxOf(heap.size * 2, 1024)
            }
        }
        return mesh.liveFaces
    }

    /** Returns whether a heap entry created at [stamp] still describes the current edge ([a], [b]). */
    private fun valid(a: Int, b: Int, stamp: Int): Boolean =
        !mesh.vertexDead[a] && !mesh.vertexDead[b] && changed[a] <= stamp && changed[b] <= stamp

    /** Calls [action] with each corner of a live face around [vertex]. */
    private inline fun forEachCorner(vertex: Int, action: (Int) -> Unit) {
        var corner = mesh.firstCorner[vertex]
        while (corner >= 0) {
            if (!mesh.faceDead[corner / 3]) action(corner)
            corner = mesh.nextCorner[corner]
        }
    }

    /** Returns the corner after [corner] in its face, or the second one after it when [step] is 2. */
    private fun next(corner: Int, step: Int = 1): Int = corner - corner % 3 + (corner % 3 + step) % 3

    /** Returns the corner of [face] at [vertex], or -1. */
    private fun cornerAt(face: Int, vertex: Int): Int {
        for (k in 0 until 3) if (mesh.cornerVertex(face * 3 + k) == vertex) return face * 3 + k
        return -1
    }

    /** Returns how many live faces contain both [u] and [v]. */
    private fun facesOnEdge(u: Int, v: Int): Int {
        var count = 0
        forEachCorner(u) { corner -> if (cornerAt(corner / 3, v) >= 0) count++ }
        return count
    }

    /** Returns whether some edge of [vertex] belongs to a single face. */
    private fun isBoundary(vertex: Int): Boolean {
        edgeToken++
        forEachCorner(vertex) { corner ->
            for (step in 1..2) {
                val other = mesh.cornerVertex(next(corner, step))
                if (edgeSeen[other] != edgeToken) {
                    edgeSeen[other] = edgeToken
                    edgeCount[other] = 0
                }
                edgeCount[other]++
            }
        }
        var boundary = false
        forEachCorner(vertex) { corner ->
            for (step in 1..2) if (edgeCount[mesh.cornerVertex(next(corner, step))] == 1) boundary = true
        }
        return boundary
    }

    /** Builds the vertex and wedge quadrics, with the border planes, and locks borders when requested. */
    private fun initQuadrics() {
        val points = DoubleArray(15)
        val border = DoubleArray(15)
        val face3 = DoubleArray(SIZE3)
        val face5 = DoubleArray(SIZE5)
        for (face in 0 until mesh.faceCount) {
            face3.fill(0.0)
            face5.fill(0.0)
            for (k in 0 until 3) {
                val wedge = mesh.cornerWedge[face * 3 + k]
                val vertex = mesh.wedgeVertex[wedge]
                for (i in 0 until 3) {
                    triangle[k * 3 + i] = mesh.positions[vertex * 3 + i]
                    points[k * 5 + i] = mesh.positions[vertex * 3 + i]
                }
                points[k * 5 + 3] = mesh.texture(wedge, 0)
                points[k * 5 + 4] = mesh.texture(wedge, 1)
            }
            val geometric = Quadrics.quality(triangle) > 0
            if (geometric) {
                Quadrics.addPlane(3, triangle, face3, 0)
                Quadrics.addPlane(5, points, face5, 0)
                val normal = normal(triangle)
                for (j in 0 until 3) {
                    val u = mesh.cornerVertex(face * 3 + j)
                    val v = mesh.cornerVertex(face * 3 + (j + 1) % 3)
                    val boundary = facesOnEdge(u, v) == 1
                    if (boundary && options.preserveBoundary) {
                        locked[u] = true
                        locked[v] = true
                    }
                    if (!boundary && !options.planarQuadric) continue
                    // A plane through the edge, perpendicular to the face, keeps the border in place.
                    val j1 = (j + 1) % 3
                    var length = 0.0
                    for (i in 0 until 3) {
                        val d = points[j1 * 5 + i] - points[j * 5 + i]
                        length += d * d
                    }
                    length = sqrt(length)
                    for (i in 0 until 5) {
                        border[i] = points[j * 5 + i]
                        border[5 + i] = points[j1 * 5 + i]
                        val middle = (points[j * 5 + i] + points[j1 * 5 + i]) / 2
                        border[10 + i] = if (i < 3) middle + normal[i] * length else middle
                    }
                    Quadrics.addPlane(5, border, face5, 0, if (boundary) options.boundaryWeight else PLANAR_WEIGHT)
                }
            } else if (textureArea(points) != 0.0) {
                Quadrics.addPlane(5, points, face5, 0)
            }
            for (k in 0 until 3) {
                val wedge = mesh.cornerWedge[face * 3 + k]
                Quadrics.add(vertexQuadrics, mesh.wedgeVertex[wedge] * SIZE3, face3, 0, SIZE3)
                Quadrics.add(wedgeQuadrics, wedge * SIZE5, face5, 0, SIZE5)
                Quadrics.addLifted(wedgeQuadrics, wedge * SIZE5, face3, 0, -1.0)
            }
        }
        for (wedge in 0 until mesh.wedgeCount) {
            Quadrics.addLifted(wedgeQuadrics, wedge * SIZE5, vertexQuadrics, mesh.wedgeVertex[wedge] * SIZE3)
        }
    }

    /** Returns twice the signed area of a triangle in texture space. */
    private fun textureArea(points: DoubleArray): Double =
        (points[8] - points[3]) * (points[14] - points[4]) - (points[13] - points[3]) * (points[9] - points[4])

    /** Returns the unit normal of the triangle in [positions], or a zero vector. */
    private fun normal(positions: DoubleArray): DoubleArray {
        val ax = positions[3] - positions[0]; val ay = positions[4] - positions[1]; val az = positions[5] - positions[2]
        val bx = positions[6] - positions[0]; val by = positions[7] - positions[1]; val bz = positions[8] - positions[2]
        val n = doubleArrayOf(ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx)
        val length = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
        if (length > 0) for (i in 0 until 3) n[i] /= length
        return n
    }

    /** Adds one heap entry for each edge between unlocked vertices. */
    private fun initHeap() {
        for (vertex in 0 until mesh.vertexCount) {
            if (!locked[vertex]) pushEdges(vertex, onlyHigher = true)
        }
    }

    /** Computes and pushes the edges of [vertex], only towards higher vertex indices when [onlyHigher]. */
    private fun pushEdges(vertex: Int, onlyHigher: Boolean) {
        seenToken++
        forEachCorner(vertex) { corner ->
            for (step in 1..2) {
                val other = mesh.cornerVertex(next(corner, step))
                if (seen[other] == seenToken || locked[other] || (onlyHigher && other < vertex)) continue
                seen[other] = seenToken
                val cost = evaluate(vertex, other)
                if (cost.isFinite()) heap.push(cost, vertex, other, time)
            }
        }
    }

    /**
     * Checks the link condition: the vertices adjacent to both [a] and [b] must be exactly the third vertices
     * of the faces on the edge, and two border vertices may only collapse along a border edge.
     */
    private fun linkCondition(a: Int, b: Int): Boolean {
        linkToken++
        forEachCorner(a) { corner ->
            for (step in 1..2) linkSeen[mesh.cornerVertex(next(corner, step))] = linkToken
        }
        var common = 0
        var onEdge = 0
        forEachCorner(b) { corner ->
            val face = corner / 3
            val hasA = cornerAt(face, a) >= 0
            if (hasA) onEdge++
            for (step in 1..2) {
                val other = mesh.cornerVertex(next(corner, step))
                if (other == a || linkSeen[other] != linkToken || linkCommon[other] == linkToken) continue
                linkCommon[other] = linkToken
                common++
            }
        }
        if (onEdge == 0 || onEdge > 2 || common != onEdge) return false
        return onEdge == 1 || !(isBoundary(a) && isBoundary(b))
    }

    /** Collects the distinct wedges at [vertex] into [into], returning the array and setting [count]. */
    private fun wedgesAt(vertex: Int, into: IntArray, count: IntArray): IntArray {
        var array = into
        var size = 0
        forEachCorner(vertex) { corner ->
            val wedge = mesh.cornerWedge[corner]
            var known = false
            for (i in 0 until size) if (array[i] == wedge) known = true
            if (!known) {
                if (size == array.size) array = array.copyOf(size * 2)
                array[size++] = wedge
            }
        }
        count[0] = size
        return array
    }

    private val counter = IntArray(1)

    /**
     * Computes the cost of collapsing [b] into [a] and keeps the placement for [execute].
     *
     * @return the cost, or infinity when the edge has no face, more than two pairs of wedges or too many faces.
     */
    private fun evaluate(a: Int, b: Int): Double {
        pairs = 0
        shared = 0
        var feasible = true
        forEachCorner(a) { corner ->
            val other = cornerAt(corner / 3, b)
            if (other < 0) return@forEachCorner
            if (shared == MAX_SHARED) {
                feasible = false
                return@forEachCorner
            }
            sharedFaces[shared++] = corner / 3
            val wa = mesh.cornerWedge[corner]
            val wb = mesh.cornerWedge[other]
            for (i in 0 until pairs) if (pairA[i] == wa && pairB[i] == wb) return@forEachCorner
            if (pairs == 2) feasible = false else {
                pairA[pairs] = wa
                pairB[pairs] = wb
                pairs++
            }
        }
        if (!feasible || pairs == 0) return Double.POSITIVE_INFINITY
        for (i in 0 until pairs) {
            for (j in 0 until SIZE5) sums[i * SIZE5 + j] = wedgeQuadrics[pairA[i] * SIZE5 + j] + wedgeQuadrics[pairB[i] * SIZE5 + j]
            minimal(i, a, b)
            costs[i] = placementCost(a, b, i)
        }
        positionPair = 0
        if (pairs == 2) {
            // The pair with the higher cost fixes the position; the other one only adapts its texture coordinates.
            positionPair = if (costs[0] > costs[1]) 0 else 1
            val other = 1 - positionPair
            for (k in 0 until 3) optimum[other * 5 + k] = optimum[positionPair * 5 + k]
            minimalTexture(other, a, b)
            costs[other] = placementCost(a, b, other)
        }
        collapseError = 0.0
        for (i in 0 until pairs) collapseError = maxOf(collapseError, Quadrics.error5(sums, i * SIZE5, optimum, i * 5))
        // Wedges outside the edge keep their texture coordinates while their vertex moves.
        System.arraycopy(optimum, positionPair * 5, candidate, 0, 3)
        var stranded = 0.0
        wedges = wedgesAt(a, wedges, counter)
        val countA = counter[0]
        for (i in 0 until countA) if ((0 until pairs).none { pairA[it] == wedges[i] }) stranded += strandedError(wedges[i])
        otherWedges = wedgesAt(b, otherWedges, counter)
        val countB = counter[0]
        for (i in 0 until countB) if ((0 until pairs).none { pairB[it] == otherWedges[i] }) stranded += strandedError(otherWedges[i])
        collapseError = maxOf(collapseError, stranded)
        val cost = maxOf(costs[0], if (pairs == 2) costs[1] else 0.0) + stranded / lastQuality
        return cost * (1 + options.textureWeight * (countA + countB - 2))
    }

    /** Returns the error of [wedge] at the position in [candidate] with its own texture coordinates. */
    private fun strandedError(wedge: Int): Double {
        candidate[3] = mesh.texture(wedge, 0)
        candidate[4] = mesh.texture(wedge, 1)
        return maxOf(0.0, Quadrics.error5(wedgeQuadrics, wedge * SIZE5, candidate))
    }

    /** Fills [end0] and [end1] with the position and texture coordinates of both wedges of pair [i]. */
    private fun ends(i: Int, a: Int, b: Int) {
        for (k in 0 until 3) {
            end0[k] = mesh.positions[a * 3 + k]
            end1[k] = mesh.positions[b * 3 + k]
        }
        end0[3] = mesh.texture(pairA[i], 0)
        end0[4] = mesh.texture(pairA[i], 1)
        end1[3] = mesh.texture(pairB[i], 0)
        end1[4] = mesh.texture(pairB[i], 1)
    }

    /**
     * Places pair [i] at the minimum of its quadric or, when that fails or optimal placement is off, at the
     * best of the midpoint (only with optimal placement) and the two ends.
     */
    private fun minimal(i: Int, a: Int, b: Int) {
        ends(i, a, b)
        val offset = i * SIZE5
        if (options.optimalPlacement && solver.minimum(sums, offset, optimum, i * 5)) return
        var best = Double.MAX_VALUE
        if (options.optimalPlacement) {
            for (k in 0 until 5) candidate[k] = (end0[k] + end1[k]) / 2
            best = Quadrics.error5(sums, offset, candidate)
            System.arraycopy(candidate, 0, optimum, i * 5, 5)
        } else {
            System.arraycopy(end0, 0, optimum, i * 5, 5)
        }
        val error0 = Quadrics.error5(sums, offset, end0)
        val error1 = Quadrics.error5(sums, offset, end1)
        if (error0 < best) System.arraycopy(end0, 0, optimum, i * 5, 5)
        if (error1 < best && error1 < error0) System.arraycopy(end1, 0, optimum, i * 5, 5)
    }

    /**
     * Chooses the texture coordinates of pair [i] for the position already in its optimum: the minimum of its
     * quadric, or the best of the midpoint and the coordinates of both ends.
     */
    private fun minimalTexture(i: Int, a: Int, b: Int) {
        ends(i, a, b)
        val offset = i * SIZE5
        if (options.optimalPlacement && solver.minimumTexture(sums, offset, optimum, i * 5)) return
        System.arraycopy(optimum, i * 5, candidate, 0, 3)
        var bestU = end0[3]
        var bestV = end0[4]
        var best = Double.MAX_VALUE
        val choices = if (options.optimalPlacement) 3 else 2
        for (choice in 0 until choices) {
            candidate[3] = when (choice) { 0 -> end0[3]; 1 -> end1[3]; else -> (end0[3] + end1[3]) / 2 }
            candidate[4] = when (choice) { 0 -> end0[4]; 1 -> end1[4]; else -> (end0[4] + end1[4]) / 2 }
            val error = Quadrics.error5(sums, offset, candidate)
            if (error < best) {
                best = error
                bestU = candidate[3]
                bestV = candidate[4]
            }
        }
        optimum[i * 5 + 3] = bestU
        optimum[i * 5 + 4] = bestV
    }

    /**
     * Returns the cost of placing the merged vertex at the optimum of pair [i]: its error divided by the
     * quality of the worst triangle left, capped by the threshold, and multiplied by 1000 when the normal
     * check is on and a triangle turns more than 90 degrees.
     */
    private fun placementCost(a: Int, b: Int, i: Int): Double {
        var error = Quadrics.error5(sums, i * SIZE5, optimum, i * 5)
        var minQuality = Double.MAX_VALUE
        var minCosine = Double.MAX_VALUE
        for (side in 0 until 2) {
            val vertex = if (side == 0) a else b
            val other = if (side == 0) b else a
            forEachCorner(vertex) { corner ->
                val face = corner / 3
                if (cornerAt(face, other) >= 0) return@forEachCorner
                for (k in 0 until 3) {
                    val v = mesh.cornerVertex(face * 3 + k)
                    for (c in 0 until 3) triangle[k * 3 + c] = mesh.positions[v * 3 + c]
                }
                val before = if (options.normalCheck) normal(triangle) else null
                val moved = corner % 3
                for (c in 0 until 3) triangle[moved * 3 + c] = optimum[i * 5 + c]
                minQuality = minOf(minQuality, Quadrics.quality(triangle))
                if (before != null) {
                    val after = normal(triangle)
                    minCosine = minOf(minCosine, before[0] * after[0] + before[1] * after[1] + before[2] * after[2])
                }
            }
        }
        if (minQuality > options.qualityThreshold) minQuality = options.qualityThreshold
        lastQuality = minQuality
        if (error < 1e-15) error = 1e-15
        var cost = error / minQuality
        if (options.normalCheck && minCosine < NORMAL_COSINE) cost *= 1000
        return cost
    }

    /** Collapses [b] into [a] with the placement computed by the last [evaluate] of this edge. */
    private fun execute(a: Int, b: Int) {
        val position = positionPair * 5
        var t = 0.0
        var length = 0.0
        for (k in 0 until 3) {
            val edge = mesh.positions[b * 3 + k] - mesh.positions[a * 3 + k]
            t += (optimum[position + k] - mesh.positions[a * 3 + k]) * edge
            length += edge * edge
        }
        t = if (length > 0) (t / length).coerceIn(0.0, 1.0) else 0.0

        wedges = wedgesAt(a, wedges, counter)
        val countA = counter[0]
        otherWedges = wedgesAt(b, otherWedges, counter)
        val countB = counter[0]
        for (f in 0 until shared) {
            mesh.faceDead[sharedFaces[f]] = true
            mesh.liveFaces--
        }
        // Wedges outside the edge keep their own texture error and gain the geometry of the other vertex.
        for (i in 0 until countA) {
            val wedge = wedges[i]
            if ((0 until pairs).none { pairA[it] == wedge }) {
                Quadrics.addLifted(wedgeQuadrics, wedge * SIZE5, vertexQuadrics, b * SIZE3)
            }
        }
        for (i in 0 until countB) {
            val wedge = otherWedges[i]
            if ((0 until pairs).none { pairB[it] == wedge }) {
                Quadrics.addLifted(wedgeQuadrics, wedge * SIZE5, vertexQuadrics, a * SIZE3)
                mesh.wedgeVertex[wedge] = a
            }
        }
        val from = IntArray(2)
        val to = IntArray(2)
        var remapped = 0
        for (i in 0 until pairs) {
            val wa = pairA[i]
            val wb = pairB[i]
            if ((0 until remapped).any { from[it] == wb }) continue
            if (i == 1 && wa == pairA[0]) {
                Quadrics.add(wedgeQuadrics, wa * SIZE5, wedgeQuadrics, wb * SIZE5, SIZE5)
            } else {
                System.arraycopy(sums, i * SIZE5, wedgeQuadrics, wa * SIZE5, SIZE5)
                interpolate(wa, wb, t, optimum[i * 5 + 3], optimum[i * 5 + 4])
            }
            from[remapped] = wb
            to[remapped] = wa
            remapped++
        }
        Quadrics.add(vertexQuadrics, a * SIZE3, vertexQuadrics, b * SIZE3, SIZE3)
        for (k in 0 until 3) mesh.positions[a * 3 + k] = optimum[position + k]
        forEachCorner(b) { corner ->
            val wedge = mesh.cornerWedge[corner]
            for (r in 0 until remapped) if (from[r] == wedge) mesh.cornerWedge[corner] = to[r]
        }
        mesh.mergeFaceLists(a, b)
        mesh.killVertex(b)
        time++
        changed[a] = time
        maxError = maxOf(maxError, collapseError)
        pushEdges(a, onlyHigher = false)
    }

    /**
     * Writes into the record of [wa] the attributes of the merged wedge: values interpolated at [t] between
     * [wa] and [wb], unit normals and tangents, the nearer vertex's joints, weights and integers, and the
     * texture coordinates ([u], [v]).
     */
    private fun interpolate(wa: Int, wb: Int, t: Double, u: Double, v: Double) {
        val primitive = mesh.primitives[mesh.wedgePrimitive[wa]]
        val data = primitive.records
        val ra = mesh.wedgeRecord[wa] * primitive.stride
        val rb = mesh.wedgeRecord[wb] * primitive.stride
        for (spec in primitive.attributes) {
            val o = spec.offset
            val n = spec.components
            when (spec.kind) {
                AttributeKind.TEXTURE -> {
                    data[ra + o] = u
                    data[ra + o + 1] = v
                }
                AttributeKind.LINEAR -> for (k in 0 until n) data[ra + o + k] += t * (data[rb + o + k] - data[ra + o + k])
                AttributeKind.NEAREST -> if (t > 0.5) System.arraycopy(data, rb + o, data, ra + o, n)
                AttributeKind.NORMAL, AttributeKind.TANGENT -> {
                    var x = data[ra + o] + t * (data[rb + o] - data[ra + o])
                    var y = data[ra + o + 1] + t * (data[rb + o + 1] - data[ra + o + 1])
                    var z = data[ra + o + 2] + t * (data[rb + o + 2] - data[ra + o + 2])
                    val norm = sqrt(x * x + y * y + z * z)
                    if (norm > 0) {
                        x /= norm; y /= norm; z /= norm
                        data[ra + o] = x
                        data[ra + o + 1] = y
                        data[ra + o + 2] = z
                    }
                    if (spec.kind == AttributeKind.TANGENT && n == 4 && t > 0.5) data[ra + o + 3] = data[rb + o + 3]
                }
            }
        }
    }

    private companion object {
        /** Largest number of faces that may share a collapsed edge. */
        const val MAX_SHARED = 8

        /** Weight of the edge planes added by [SimplifyOptions.planarQuadric]. */
        const val PLANAR_WEIGHT = 0.05

        /** Cosine of 90 degrees, the limit of [SimplifyOptions.normalCheck]. */
        val NORMAL_COSINE = kotlin.math.cos(Math.PI / 2)
    }
}
