package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.UvIslandInfo
import com.heaven.editor.studio.android.domain.model.UvMapData
import com.heaven.editor.studio.android.domain.model.UvSelectionState
import com.heaven.editor.studio.android.engine3d.EditableMesh
import kotlin.math.*

/**
 * UV Island Management System:
 * - Automatic connected-component island detection over shared UV vertex indices
 * - Preserves existing island names & group assignments where face sets overlap
 * - Splits selected faces into disconnected UV islands without altering 3D topology
 * - Merges/stitches compatible UV islands along shared 3D mesh edges
 * - Duplicates island UVs (creates detached UV copy shifted in UV space or mirrored stamp)
 * - Deletes selected UV data (marks corners as -1 so missing-UV diagnostics catch them)
 * - Straightens UV edge chains and island outer boundaries
 * - Assigns UDIM tiles, names, and groups
 */
object UVIslandManager {

    fun rebuildIslands(mesh: EditableMesh, uvMap: UvMapData): UvMapData {
        val fCount = uvMap.faceCount
        if (fCount == 0 || uvMap.uvVertexCount == 0) {
            return uvMap.copy(islands = emptyList())
        }
        val offsets = uvMap.buildFaceOffsets()
        val uvVertToFaces = HashMap<Int, MutableList<Int>>(uvMap.uvVertexCount * 2)
        val faceHasUv = BooleanArray(fCount)

        for (fi in 0 until fCount) {
            val cnt = uvMap.faceUvCounts[fi]
            if (cnt < 3) continue
            val off = offsets[fi]
            var valid = true
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui < 0 || ui * 2 + 1 >= uvMap.uvCoords.size) {
                    valid = false
                    break
                }
            }
            if (!valid) continue
            faceHasUv[fi] = true
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                uvVertToFaces.getOrPut(ui) { ArrayList(4) }.add(fi)
            }
        }

        // Preserve previous island names/groups by majority face overlap
        val prevByFace = HashMap<Int, UvIslandInfo>()
        for (old in uvMap.islands) {
            for (f in old.faceIndices) prevByFace[f] = old
        }
        val usedIds = HashSet<String>()

        val visited = BooleanArray(fCount)
        val islands = ArrayList<UvIslandInfo>()
        val queue = ArrayDeque<Int>()
        val texPxArea = uvMap.textureWidth.toDouble().coerceAtLeast(1.0) * uvMap.textureHeight.toDouble().coerceAtLeast(1.0)

        for (start in 0 until fCount) {
            if (!faceHasUv[start] || visited[start]) continue
            val faces = ArrayList<Int>()
            val uvVerts = LinkedHashSet<Int>()
            visited[start] = true
            queue.add(start)
            while (queue.isNotEmpty()) {
                val fi = queue.removeFirst()
                faces.add(fi)
                val off = offsets[fi]
                val cnt = uvMap.faceUvCounts[fi]
                for (k in 0 until cnt) {
                    val ui = uvMap.faceUvIndices[off + k]
                    uvVerts.add(ui)
                    val neighbors = uvVertToFaces[ui] ?: continue
                    for (nb in neighbors) {
                        if (!visited[nb] && faceHasUv[nb]) {
                            visited[nb] = true
                            queue.add(nb)
                        }
                    }
                }
            }

            var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
            var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
            for (ui in uvVerts) {
                val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
                if (u.isFinite() && v.isFinite()) {
                    if (u < minU) minU = u; if (u > maxU) maxU = u
                    if (v < minV) minV = v; if (v > maxV) maxV = v
                }
            }
            if (!minU.isFinite()) { minU = 0f; maxU = 0f; minV = 0f; maxV = 0f }

            var signedAreaUv = 0.0
            var absAreaUv = 0.0
            var area3D = 0.0
            for (fi in faces) {
                val off = offsets[fi]
                val cnt = uvMap.faceUvCounts[fi]
                val s = polygonSignedAreaUv(uvMap.uvCoords, uvMap.faceUvIndices, off, cnt)
                signedAreaUv += s
                absAreaUv += abs(s)
                if (fi in mesh.faces.indices) {
                    area3D += mesh.faceArea(fi).toDouble()
                }
            }

            val td = if (area3D > 1e-10 && absAreaUv > 1e-12) {
                (sqrt(absAreaUv * texPxArea) / sqrt(area3D)).toFloat()
            } else 0f

            val cu = (minU + maxU) * 0.5f
            val cv = (minV + maxV) * 0.5f
            val uTile = floor(cu.toDouble()).toInt().coerceIn(0, 9)
            val vTile = floor(cv.toDouble()).toInt().coerceAtLeast(0)
            val udim = 1001 + uTile + vTile * 10

            // Find best-matching prior island metadata
            val votes = HashMap<String, Pair<UvIslandInfo, Int>>()
            for (fi in faces) {
                val prev = prevByFace[fi] ?: continue
                val cur = votes[prev.id]
                votes[prev.id] = prev to ((cur?.second ?: 0) + 1)
            }
            val winner = votes.values.maxByOrNull { it.second }?.first
            val candidateId = winner?.id?.takeIf { it !in usedIds } ?: "isl_${islands.size + 1}"
            usedIds.add(candidateId)
            val label = if (winner != null && winner.id == candidateId) winner.name else "Island ${islands.size + 1}"
            val group = winner?.groupName ?: "Default"

            islands.add(
                UvIslandInfo(
                    id = candidateId,
                    name = label,
                    groupName = group,
                    faceIndices = faces.toIntArray(),
                    uvVertexIndices = uvVerts.toIntArray(),
                    minU = minU,
                    minV = minV,
                    maxU = maxU,
                    maxV = maxV,
                    areaUv = absAreaUv.toFloat(),
                    area3D = area3D.toFloat(),
                    texelDensity = td,
                    udimTile = udim,
                    isMirrored = signedAreaUv < -1e-7
                )
            )
        }

        // Keep only valid intentional overlap IDs
        val validIds = islands.mapTo(HashSet()) { it.id }
        val keptIntentional = uvMap.intentionalOverlapIslandIds.filterTo(HashSet()) { it in validIds }
        return uvMap.copy(islands = islands, intentionalOverlapIslandIds = keptIntentional)
    }

    /**
     * Separates [selectedFaces] into their own disconnected UV island(s) by duplicating
     * any UV vertices shared with unselected faces. Optionally offsets the split island slightly.
     * 3D mesh topology is untouched.
     */
    fun splitIsland(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedFaces: Set<Int>,
        offsetU: Float = 0.03f,
        offsetV: Float = 0.03f
    ): UvMapData {
        if (selectedFaces.isEmpty() || uvMap.faceCount == 0) return uvMap
        val offsets = uvMap.buildFaceOffsets()
        val outsideUsed = HashSet<Int>()
        for (fi in 0 until uvMap.faceCount) {
            if (fi in selectedFaces) continue
            val off = offsets[fi]
            for (k in 0 until uvMap.faceUvCounts[fi]) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui >= 0) outsideUsed.add(ui)
            }
        }
        val coords = ArrayList<Float>(uvMap.uvCoords.size + selectedFaces.size * 6)
        for (f in uvMap.uvCoords) coords.add(f)
        val newIndices = uvMap.faceUvIndices.copyOf()
        val pinned = uvMap.pinnedUvVertices.toHashSet()
        val dupMap = HashMap<Int, Int>()
        val movedVerts = HashSet<Int>()

        for (fi in selectedFaces) {
            if (fi !in 0 until uvMap.faceCount) continue
            val off = offsets[fi]
            for (k in 0 until uvMap.faceUvCounts[fi]) {
                val cIdx = off + k
                val ui = newIndices[cIdx]
                if (ui < 0 || ui * 2 + 1 >= uvMap.uvCoords.size) continue
                val targetUi = if (ui in outsideUsed) {
                    dupMap.getOrPut(ui) {
                        val nu = coords.size / 2
                        coords.add(uvMap.uvCoords[ui * 2])
                        coords.add(uvMap.uvCoords[ui * 2 + 1])
                        if (ui in pinned) pinned.add(nu)
                        nu
                    }
                } else ui
                newIndices[cIdx] = targetUi
                movedVerts.add(targetUi)
            }
        }
        if (offsetU != 0f || offsetV != 0f) {
            for (ui in movedVerts) {
                coords[ui * 2] += offsetU
                coords[ui * 2 + 1] += offsetV
            }
        }
        val updated = uvMap.copy(
            uvCoords = coords.toFloatArray(),
            faceUvIndices = newIndices,
            pinnedUvVertices = pinned.toIntArray(),
            revision = uvMap.revision + 1
        )
        return rebuildIslands(mesh, updated)
    }

    /**
     * Merges/stitches compatible UV islands (those sharing at least one 3D mesh vertex/edge)
     * by welding their split UV vertices to their midpoint along shared 3D edges.
     * Returns pair of (updatedMap, stitchedVertexCount).
     */
    fun mergeCompatibleIslands(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedIslandIds: Set<String>
    ): Pair<UvMapData, Int> {
        val targetIslands = if (selectedIslandIds.size >= 2) {
            uvMap.islands.filter { it.id in selectedIslandIds }
        } else {
            // If only 1 island selected, merge it with all 3D-adjacent islands
            val anchor = uvMap.islands.firstOrNull { it.id in selectedIslandIds }
                ?: return uvMap to 0
            listOf(anchor) + findAdjacentIslands(mesh, uvMap, anchor.id)
        }
        if (targetIslands.size < 2) return uvMap to 0

        val allowedFaces = HashSet<Int>()
        for (isl in targetIslands) for (f in isl.faceIndices) allowedFaces.add(f)

        val offsets = uvMap.buildFaceOffsets()
        // Group UV vertices by their underlying 3D mesh vertex across allowedFaces
        val meshVertToUvVerts = HashMap<Int, LinkedHashSet<Int>>()
        val fCount = min(mesh.faces.size, uvMap.faceCount)
        for (fi in allowedFaces) {
            if (fi !in 0 until fCount) continue
            val poly = mesh.faces[fi]
            val cnt = uvMap.faceUvCounts[fi]
            if (poly.size != cnt) continue
            val off = offsets[fi]
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui >= 0) {
                    meshVertToUvVerts.getOrPut(poly[k]) { LinkedHashSet() }.add(ui)
                }
            }
        }

        // First align secondary islands smoothly to the primary island along shared 3D vertices
        val coords = uvMap.uvCoords.copyOf()
        val anchorIsland = targetIslands.first()
        val anchorUvSet = anchorIsland.uvVertexIndices.toHashSet()
        for (i in 1 until targetIslands.size) {
            val other = targetIslands[i]
            val otherUvSet = other.uvVertexIndices.toHashSet()
            var sumDu = 0f; var sumDv = 0f; var pairCount = 0
            for (uSet in meshVertToUvVerts.values) {
                val aUv = uSet.firstOrNull { it in anchorUvSet } ?: continue
                val oUv = uSet.firstOrNull { it in otherUvSet && it != aUv } ?: continue
                sumDu += coords[aUv * 2] - coords[oUv * 2]
                sumDv += coords[aUv * 2 + 1] - coords[oUv * 2 + 1]
                pairCount++
            }
            if (pairCount > 0) {
                val du = sumDu / pairCount
                val dv = sumDv / pairCount
                for (ui in otherUvSet) {
                    coords[ui * 2] += du
                    coords[ui * 2 + 1] += dv
                }
            }
        }

        // Union-find weld UV vertices sharing a 3D vertex across allowed islands
        val totalUv = uvMap.uvVertexCount
        val parent = IntArray(totalUv) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (c != r) { val n = parent[c]; parent[c] = r; c = n }
            return r
        }

        var welded = 0
        for (uSet in meshVertToUvVerts.values) {
            if (uSet.size < 2) continue
            val first = find(uSet.first())
            for (ui in uSet) {
                val r = find(ui)
                if (r != first) {
                    parent[r] = first
                    welded++
                }
            }
        }
        if (welded == 0) return uvMap to 0

        // Average coordinates per merged equivalence class
        val accU = FloatArray(totalUv)
        val accV = FloatArray(totalUv)
        val accC = IntArray(totalUv)
        for (i in 0 until totalUv) {
            val r = find(i)
            accU[r] += coords[i * 2]
            accV[r] += coords[i * 2 + 1]
            accC[r]++
        }
        for (i in 0 until totalUv) {
            val r = find(i)
            if (accC[r] > 1) {
                coords[r * 2] = accU[r] / accC[r]
                coords[r * 2 + 1] = accV[r] / accC[r]
            }
        }

        val newIndices = IntArray(uvMap.faceUvIndices.size) { c ->
            val old = uvMap.faceUvIndices[c]
            if (old in 0 until totalUv) find(old) else old
        }
        val compact = compactMap(uvMap.copy(uvCoords = coords, faceUvIndices = newIndices, revision = uvMap.revision + 1))
        return rebuildIslands(mesh, compact) to welded
    }

    fun findAdjacentIslands(mesh: EditableMesh, uvMap: UvMapData, islandId: String): List<UvIslandInfo> {
        val anchor = uvMap.islands.firstOrNull { it.id == islandId } ?: return emptyList()
        val anchorMeshVerts = HashSet<Int>()
        for (fi in anchor.faceIndices) {
            val poly = mesh.faces.getOrNull(fi) ?: continue
            for (v in poly) anchorMeshVerts.add(v)
        }
        return uvMap.islands.filter { cand ->
            cand.id != islandId && cand.faceIndices.any { fi ->
                mesh.faces.getOrNull(fi)?.any { it in anchorMeshVerts } == true
            }
        }
    }

    /**
     * Duplicates the UV coordinates of the selected faces into a fresh detached island slot
     * (useful when staging a mirrored/shifted UV snapshot or separating overlapping UV stamps)
     * without duplicating 3D geometry.
     */
    fun detachDuplicateIslandUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        islandIds: Set<String>,
        offsetU: Float = 0.08f,
        offsetV: Float = 0.0f
    ): UvMapData {
        val faces = HashSet<Int>()
        for (isl in uvMap.islands) {
            if (isl.id in islandIds) for (f in isl.faceIndices) faces.add(f)
        }
        if (faces.isEmpty()) return uvMap
        return splitIsland(mesh, uvMap, faces, offsetU, offsetV)
    }

    /**
     * Deletes UV assignments on [selectedFaces] (sets corners to -1), preserving the 3D mesh intact.
     */
    fun deleteUvForFaces(mesh: EditableMesh, uvMap: UvMapData, selectedFaces: Set<Int>): UvMapData {
        if (selectedFaces.isEmpty()) return uvMap
        val offsets = uvMap.buildFaceOffsets()
        val newIndices = uvMap.faceUvIndices.copyOf()
        for (fi in selectedFaces) {
            if (fi !in 0 until uvMap.faceCount) continue
            val off = offsets[fi]
            for (k in 0 until uvMap.faceUvCounts[fi]) {
                newIndices[off + k] = -1
            }
        }
        val compacted = compactMap(uvMap.copy(faceUvIndices = newIndices, revision = uvMap.revision + 1))
        return rebuildIslands(mesh, compacted)
    }

    fun renameIsland(uvMap: UvMapData, islandId: String, newName: String): UvMapData {
        val clean = newName.trim().ifBlank { return uvMap }
        return uvMap.copy(
            islands = uvMap.islands.map { if (it.id == islandId) it.copy(name = clean) else it },
            revision = uvMap.revision + 1
        )
    }

    fun groupIslands(uvMap: UvMapData, islandIds: Set<String>, groupName: String): UvMapData {
        if (islandIds.isEmpty()) return uvMap
        val clean = groupName.trim().ifBlank { "Default" }
        return uvMap.copy(
            islands = uvMap.islands.map { if (it.id in islandIds) it.copy(groupName = clean) else it },
            revision = uvMap.revision + 1
        )
    }

    fun moveIslandsToUdimTile(mesh: EditableMesh, uvMap: UvMapData, islandIds: Set<String>, udimTile: Int): UvMapData {
        if (islandIds.isEmpty() || udimTile < 1001) return uvMap
        val tileIdx = udimTile - 1001
        val targetCol = tileIdx % 10
        val targetRow = tileIdx / 10
        val coords = uvMap.uvCoords.copyOf()
        for (isl in uvMap.islands) {
            if (isl.id !in islandIds) continue
            val curCol = floor(isl.centerU.toDouble()).toInt()
            val curRow = floor(isl.centerV.toDouble()).toInt()
            val du = (targetCol - curCol).toFloat()
            val dv = (targetRow - curRow).toFloat()
            if (du == 0f && dv == 0f) continue
            for (ui in isl.uvVertexIndices) {
                coords[ui * 2] += du
                coords[ui * 2 + 1] += dv
            }
        }
        return rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    /**
     * Straightens selected UV edges onto the nearest axis (horizontal or vertical)
     * preserving chord lengths proportionally along connected chains.
     */
    fun straightenUvEdges(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvEdges: Set<Long>,
        respectPins: Boolean = true
    ): UvMapData {
        if (selectedUvEdges.isEmpty()) return uvMap
        val coords = uvMap.uvCoords.copyOf()
        val pinned = if (respectPins) uvMap.pinnedUvVertices.toHashSet() else emptySet()

        // Split into connected UV edge chains
        val adj = HashMap<Int, MutableList<Int>>()
        for (ek in selectedUvEdges) {
            val a = UvSelectionState.uvEdgeA(ek)
            val b = UvSelectionState.uvEdgeB(ek)
            if (a * 2 + 1 >= coords.size || b * 2 + 1 >= coords.size || a < 0 || b < 0) continue
            adj.getOrPut(a) { ArrayList(2) }.add(b)
            adj.getOrPut(b) { ArrayList(2) }.add(a)
        }
        val visited = HashSet<Int>()
        for (start in adj.keys) {
            if (!visited.add(start)) continue
            val comp = ArrayList<Int>()
            val q = ArrayDeque<Int>()
            q.add(start)
            while (q.isNotEmpty()) {
                val u = q.removeFirst()
                comp.add(u)
                for (w in adj[u].orEmpty()) if (visited.add(w)) q.add(w)
            }
            if (comp.size < 2) continue
            var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
            var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
            var avgU = 0f; var avgV = 0f
            for (u in comp) {
                val pu = coords[u * 2]; val pv = coords[u * 2 + 1]
                if (pu < minU) minU = pu; if (pu > maxU) maxU = pu
                if (pv < minV) minV = pv; if (pv > maxV) maxV = pv
                avgU += pu; avgV += pv
            }
            avgU /= comp.size; avgV /= comp.size
            val horizontal = (maxU - minU) >= (maxV - minV)
            for (u in comp) {
                if (u in pinned) continue
                if (horizontal) coords[u * 2 + 1] = avgV else coords[u * 2] = avgU
            }
        }
        return rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    /**
     * Straightens the outer boundary segments of the specified islands to axis-aligned sides.
     */
    fun straightenIslandBoundaries(
        mesh: EditableMesh,
        uvMap: UvMapData,
        islandIds: Set<String>
    ): UvMapData {
        val targets = if (islandIds.isEmpty()) uvMap.islands else uvMap.islands.filter { it.id in islandIds }
        if (targets.isEmpty()) return uvMap
        val offsets = uvMap.buildFaceOffsets()
        val coords = uvMap.uvCoords.copyOf()
        val pinned = uvMap.pinnedUvVertices.toHashSet()

        for (isl in targets) {
            // Find boundary UV edges (belonging to exactly 1 face in the island)
            val edgeCounts = HashMap<Long, Int>()
            for (fi in isl.faceIndices) {
                val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                for (k in 0 until cnt) {
                    val a = uvMap.faceUvIndices[off + k]
                    val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                    if (a >= 0 && b >= 0) {
                        val ek = UvSelectionState.uvEdgeKey(a, b)
                        edgeCounts[ek] = (edgeCounts[ek] ?: 0) + 1
                    }
                }
            }
            val boundaryVerts = HashSet<Int>()
            for ((ek, c) in edgeCounts) {
                if (c == 1) {
                    boundaryVerts.add(UvSelectionState.uvEdgeA(ek))
                    boundaryVerts.add(UvSelectionState.uvEdgeB(ek))
                }
            }
            val minU = isl.minU; val maxU = isl.maxU; val minV = isl.minV; val maxV = isl.maxV
            val w = (maxU - minU).coerceAtLeast(1e-5f)
            val h = (maxV - minV).coerceAtLeast(1e-5f)
            for (ui in boundaryVerts) {
                if (ui in pinned) continue
                val u = coords[ui * 2]; val v = coords[ui * 2 + 1]
                val dL = (u - minU) / w
                val dR = (maxU - u) / w
                val dB = (v - minV) / h
                val dT = (maxV - v) / h
                val m = minOf(dL, dR, dB, dT)
                if (m < 0.22f) {
                    when (m) {
                        dL -> coords[ui * 2] = minU
                        dR -> coords[ui * 2] = maxU
                        dB -> coords[ui * 2 + 1] = minV
                        else -> coords[ui * 2 + 1] = maxV
                    }
                }
            }
        }
        return rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    internal fun compactMap(uvMap: UvMapData): UvMapData {
        val total = uvMap.uvVertexCount
        val remap = IntArray(total) { -1 }
        val newCoords = ArrayList<Float>(uvMap.uvCoords.size)
        val oldPinned = uvMap.pinnedUvVertices.toHashSet()
        val newPinned = ArrayList<Int>(oldPinned.size)
        val newIndices = IntArray(uvMap.faceUvIndices.size) { -1 }
        for (i in uvMap.faceUvIndices.indices) {
            val old = uvMap.faceUvIndices[i]
            if (old !in 0 until total) continue
            var m = remap[old]
            if (m < 0) {
                m = newCoords.size / 2
                remap[old] = m
                newCoords.add(uvMap.uvCoords[old * 2])
                newCoords.add(uvMap.uvCoords[old * 2 + 1])
                if (old in oldPinned) newPinned.add(m)
            }
            newIndices[i] = m
        }
        return uvMap.copy(
            uvCoords = newCoords.toFloatArray(),
            faceUvIndices = newIndices,
            pinnedUvVertices = newPinned.toIntArray()
        )
    }

    internal fun polygonSignedAreaUv(coords: FloatArray, indices: IntArray, off: Int, cnt: Int): Double {
        if (cnt < 3) return 0.0
        val u0i = indices[off]
        if (u0i < 0 || u0i * 2 + 1 >= coords.size) return 0.0
        val x0 = coords[u0i * 2].toDouble()
        val y0 = coords[u0i * 2 + 1].toDouble()
        var sum = 0.0
        for (k in 1 until cnt - 1) {
            val i1 = indices[off + k]; val i2 = indices[off + k + 1]
            if (i1 < 0 || i2 < 0 || i1 * 2 + 1 >= coords.size || i2 * 2 + 1 >= coords.size) continue
            val x1 = coords[i1 * 2].toDouble() - x0
            val y1 = coords[i1 * 2 + 1].toDouble() - y0
            val x2 = coords[i2 * 2].toDouble() - x0
            val y2 = coords[i2 * 2 + 1].toDouble() - y0
            sum += (x1 * y2 - x2 * y1) * 0.5
        }
        return sum
    }
}
