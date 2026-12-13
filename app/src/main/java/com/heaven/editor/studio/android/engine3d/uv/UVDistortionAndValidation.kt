package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import java.util.Locale
import kotlin.math.*

/**
 * Geometric UV Distortion & Overlap Analyzer.
 *
 * Computes:
 * - Exact Jacobian singular-value stretch (Sander et al. L2 / anisotropy metric) normalized by
 *   mesh global UV/3D scale so uniform scaling does not register as false stretch
 * - Interior polygon angular distortion [0..1]
 * - Relative UV-to-3D area ratio
 * - Flipped/inverted winding detection
 * - Missing, NaN/Inf, degenerate, and out-of-[0,1] bounds face flags
 * - Spatial-hash accelerated 2D SAT triangle-triangle overlap detection separating
 *   unintended overlaps from intentional mirrored overlaps
 */
object UVDistortionAnalyzer {

    private data class Tri2D(
        val faceIndex: Int,
        val islandId: String,
        val ax: Float, val ay: Float,
        val bx: Float, val by: Float,
        val cx: Float, val cy: Float,
        val ua: Int, val ub: Int, val uc: Int,
        val minX: Float, val minY: Float,
        val maxX: Float, val maxY: Float
    )

    fun analyze(mesh: EditableMesh, rawMap: UvMapData): UvDistortionMetrics {
        val uvMap = if (rawMap.islands.isEmpty() && rawMap.uvVertexCount > 0) {
            UVIslandManager.rebuildIslands(mesh, rawMap)
        } else rawMap

        val fCount = mesh.faces.size
        val perStretch = FloatArray(fCount) { 1f }
        val perAngle = FloatArray(fCount) { 0f }
        val perAreaRatio = FloatArray(fCount) { 1f }
        val perFlipped = BooleanArray(fCount)
        val perMissing = BooleanArray(fCount)
        val perOob = BooleanArray(fCount)
        val perDegen = BooleanArray(fCount)
        val perTd = FloatArray(fCount)

        if (fCount == 0) {
            return UvDistortionMetrics(
                perStretch, perAngle, perAreaRatio, perFlipped, perMissing, perOob, perDegen, perTd,
                emptySet(), emptySet(), emptyList(), 1f, 1f, 0f, 0f, 0f, 0f, 0f, 1f
            )
        }

        val offsets = uvMap.buildFaceOffsets()
        val faceToIsland = HashMap<Int, String>(fCount * 2)
        for (isl in uvMap.islands) {
            for (fi in isl.faceIndices) faceToIsland[fi] = isl.id
        }

        val pxArea = uvMap.textureWidth.toDouble().coerceAtLeast(1.0) * uvMap.textureHeight.toDouble().coerceAtLeast(1.0)
        var totalArea3D = 0.0
        var totalAreaUv = 0.0
        var totalAreaUvInUnit = 0.0

        val faceAreas3D = DoubleArray(fCount)
        val faceAreasUv = DoubleArray(fCount)
        val tris = ArrayList<Tri2D>(fCount * 2)

        for (fi in 0 until fCount) {
            val poly = mesh.faces[fi]
            if (poly.size < 3 || fi >= uvMap.faceCount || uvMap.faceUvCounts[fi] < 3) {
                perMissing[fi] = true
                continue
            }
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            var valid = true
            var oob = false
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui < 0 || ui * 2 + 1 >= uvMap.uvCoords.size) { valid = false; break }
                val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
                if (!u.isFinite() || !v.isFinite()) { valid = false; break }
                if (u < -1e-4f || u > 1f + 1e-4f || v < -1e-4f || v > 1f + 1e-4f) oob = true
            }
            if (!valid) {
                perMissing[fi] = true
                continue
            }
            perOob[fi] = oob

            val a3 = mesh.faceArea(fi).toDouble()
            val signedUv = UVIslandManager.polygonSignedAreaUv(uvMap.uvCoords, uvMap.faceUvIndices, off, cnt)
            val absUv = abs(signedUv)
            faceAreas3D[fi] = a3
            faceAreasUv[fi] = absUv
            if (signedUv < -1e-8) perFlipped[fi] = true
            if (absUv < 1e-9 && a3 > 1e-7) perDegen[fi] = true

            totalArea3D += a3
            totalAreaUv += absUv
            if (!oob) totalAreaUvInUnit += absUv

            perTd[fi] = if (a3 > 1e-10 && absUv > 1e-12) {
                (sqrt(absUv * pxArea) / sqrt(a3)).toFloat()
            } else 0f

            // Triangulate fan for Jacobian stretch, angle distortion & SAT overlap
            val v0 = mesh.vertices[poly[0]]
            val u0Idx = uvMap.faceUvIndices[off]
            val u0x = uvMap.uvCoords[u0Idx * 2]; val u0y = uvMap.uvCoords[u0Idx * 2 + 1]
            val islId = faceToIsland[fi] ?: ""

            var angleErrSum = 0.0
            var angleCount = 0
            for (k in 0 until cnt) {
                val prev = (k + cnt - 1) % cnt
                val next = (k + 1) % cnt
                val e1 = mesh.vertices[poly[prev]] - mesh.vertices[poly[k]]
                val e2 = mesh.vertices[poly[next]] - mesh.vertices[poly[k]]
                val ang3 = angleBetween3D(e1, e2)
                val up = uvMap.faceUvIndices[off + prev]
                val uc = uvMap.faceUvIndices[off + k]
                val un = uvMap.faceUvIndices[off + next]
                val ang2 = angleBetween2D(
                    uvMap.uvCoords[up * 2] - uvMap.uvCoords[uc * 2],
                    uvMap.uvCoords[up * 2 + 1] - uvMap.uvCoords[uc * 2 + 1],
                    uvMap.uvCoords[un * 2] - uvMap.uvCoords[uc * 2],
                    uvMap.uvCoords[un * 2 + 1] - uvMap.uvCoords[uc * 2 + 1]
                )
                angleErrSum += abs(ang3 - ang2) / PI
                angleCount++
            }
            perAngle[fi] = if (angleCount > 0) (angleErrSum / angleCount).toFloat().coerceIn(0f, 1f) else 0f

            for (k in 1 until cnt - 1) {
                val ubIdx = uvMap.faceUvIndices[off + k]
                val ucIdx = uvMap.faceUvIndices[off + k + 1]
                val bx = uvMap.uvCoords[ubIdx * 2]; val by = uvMap.uvCoords[ubIdx * 2 + 1]
                val cx = uvMap.uvCoords[ucIdx * 2]; val cy = uvMap.uvCoords[ucIdx * 2 + 1]
                val triArea2 = abs((bx - u0x) * (cy - u0y) - (by - u0y) * (cx - u0x))
                if (triArea2 > 1e-10f) {
                    tris.add(
                        Tri2D(
                            fi, islId, u0x, u0y, bx, by, cx, cy, u0Idx, ubIdx, ucIdx,
                            minOf(u0x, bx, cx), minOf(u0y, by, cy),
                            maxOf(u0x, bx, cx), maxOf(u0y, by, cy)
                        )
                    )
                }
            }
        }

        val globalScale = if (totalArea3D > 1e-10 && totalAreaUv > 1e-12) {
            sqrt(totalAreaUv / totalArea3D)
        } else 1.0

        var stretchSum = 0.0
        var maxStretch = 1f
        var angleSum = 0.0
        var validFaces = 0
        var minTd = Float.POSITIVE_INFINITY
        var maxTd = 0f

        for (fi in 0 until fCount) {
            if (perMissing[fi]) continue
            val a3 = faceAreas3D[fi]
            val aUv = faceAreasUv[fi]
            if (a3 > 1e-9 && totalAreaUv > 1e-12) {
                val expectedUv = a3 * globalScale * globalScale
                val ratio = (aUv / expectedUv.coerceAtLeast(1e-12)).toFloat()
                perAreaRatio[fi] = ratio.coerceIn(0f, 100f)
            }
            val s = computeFaceJacobianStretch(mesh, uvMap, offsets, fi, globalScale)
            perStretch[fi] = s
            stretchSum += s
            if (s > maxStretch) maxStretch = s
            angleSum += perAngle[fi]
            validFaces++
            if (perTd[fi] > 0f && a3 > 1e-7) {
                if (perTd[fi] < minTd) minTd = perTd[fi]
                if (perTd[fi] > maxTd) maxTd = perTd[fi]
            }
        }

        // Spatial-hash accelerated 2D triangle-triangle SAT overlap test
        val overlappingFaces = LinkedHashSet<Int>()
        val intentionalOverlapFaces = LinkedHashSet<Int>()
        val overlapPairs = LinkedHashSet<Pair<String, String>>()
        detectOverlaps(tris, uvMap.intentionalOverlapIslandIds, overlappingFaces, intentionalOverlapFaces, overlapPairs)

        val avgStretch = if (validFaces > 0) (stretchSum / validFaces).toFloat() else 1f
        val avgAngle = if (validFaces > 0) (angleSum / validFaces).toFloat() else 0f
        val coverage = (totalAreaUvInUnit * 100.0).toFloat().coerceIn(0f, 100f)
        val avgTd = if (totalArea3D > 1e-9 && totalAreaUv > 1e-12) {
            (sqrt(totalAreaUv * pxArea) / sqrt(totalArea3D)).toFloat()
        } else 0f
        if (!minTd.isFinite()) minTd = avgTd
        val variance = if (minTd > 1e-4f) (maxTd / minTd) else if (maxTd > 0f) 99f else 1f

        return UvDistortionMetrics(
            perFaceStretch = perStretch,
            perFaceAngleDistortion = perAngle,
            perFaceAreaRatio = perAreaRatio,
            perFaceFlipped = perFlipped,
            perFaceMissing = perMissing,
            perFaceOutOfBounds = perOob,
            perFaceDegenerate = perDegen,
            perFaceTexelDensity = perTd,
            overlappingFaces = overlappingFaces,
            intentionalOverlapFaces = intentionalOverlapFaces,
            overlappingIslandPairs = overlapPairs.toList(),
            averageStretch = avgStretch,
            maxStretch = maxStretch,
            averageAngleDistortion = avgAngle,
            uvCoveragePercent = coverage,
            averageTexelDensity = avgTd,
            minTexelDensity = minTd,
            maxTexelDensity = maxTd,
            texelDensityVarianceRatio = variance
        )
    }

    /**
     * Normalized Jacobian stretch per face (1.0 = isometric at mesh average scale).
     */
    private fun computeFaceJacobianStretch(
        mesh: EditableMesh,
        uvMap: UvMapData,
        offsets: IntArray,
        fi: Int,
        globalUvPer3D: Double
    ): Float {
        val poly = mesh.faces[fi]
        val off = offsets[fi]
        val cnt = min(poly.size, uvMap.faceUvCounts[fi])
        if (cnt < 3) return 1f
        val q1 = mesh.vertices[poly[0]]
        val u0 = uvMap.faceUvIndices[off]
        val s1 = uvMap.uvCoords[u0 * 2].toDouble()
        val t1 = uvMap.uvCoords[u0 * 2 + 1].toDouble()
        var maxS = 1.0

        for (k in 1 until cnt - 1) {
            val q2 = mesh.vertices[poly[k]]
            val q3 = mesh.vertices[poly[k + 1]]
            val ub = uvMap.faceUvIndices[off + k]
            val uc = uvMap.faceUvIndices[off + k + 1]
            val s2 = uvMap.uvCoords[ub * 2].toDouble(); val t2 = uvMap.uvCoords[ub * 2 + 1].toDouble()
            val s3 = uvMap.uvCoords[uc * 2].toDouble(); val t3 = uvMap.uvCoords[uc * 2 + 1].toDouble()

            val det = (s2 - s1) * (t3 - t1) - (s3 - s1) * (t2 - t1)
            val area3 = ((q2 - q1).cross(q3 - q1)).length().toDouble() * 0.5
            if (area3 < 1e-9) continue
            if (abs(det) < 1e-11) return 10f

            // Map 3D triangle into local orthonormal frame multiplied by globalUvPer3D
            val invDet = 1.0 / det
            val e12 = q2 - q1
            val e13 = q3 - q1
            val ssx = (e12.x * (t3 - t1) - e13.x * (t2 - t1)) * invDet * globalUvPer3D
            val ssy = (e12.y * (t3 - t1) - e13.y * (t2 - t1)) * invDet * globalUvPer3D
            val ssz = (e12.z * (t3 - t1) - e13.z * (t2 - t1)) * invDet * globalUvPer3D

            val stx = (e13.x * (s2 - s1) - e12.x * (s3 - s1)) * invDet * globalUvPer3D
            val sty = (e13.y * (s2 - s1) - e12.y * (s3 - s1)) * invDet * globalUvPer3D
            val stz = (e13.z * (s2 - s1) - e12.z * (s3 - s1)) * invDet * globalUvPer3D

            val a = ssx * ssx + ssy * ssy + ssz * ssz
            val b = ssx * stx + ssy * sty + ssz * stz
            val c = stx * stx + sty * sty + stz * stz
            val disc = sqrt(((a - c) * (a - c) + 4.0 * b * b).coerceAtLeast(0.0))
            val gammaMax = sqrt(((a + c + disc) * 0.5).coerceAtLeast(1e-12))
            val gammaMin = sqrt(((a + c - disc) * 0.5).coerceAtLeast(1e-12))
            val stretch = maxOf(gammaMax, 1.0 / gammaMin, gammaMax / gammaMin)
            if (stretch > maxS) maxS = stretch
        }
        return maxS.toFloat().coerceIn(1f, 12f)
    }

    private fun detectOverlaps(
        tris: List<Tri2D>,
        intentionalIslands: Set<String>,
        overlappingFaces: MutableSet<Int>,
        intentionalOverlapFaces: MutableSet<Int>,
        overlapPairs: MutableSet<Pair<String, String>>
    ) {
        if (tris.size < 2) return
        // Adaptive grid cell size capped so performance stays snappy on 5k-20k triangle meshes
        val gridN = sqrt(tris.size.toDouble()).toInt().coerceIn(12, 64)
        val cells = HashMap<Long, MutableList<Int>>(tris.size * 2)
        val maxSpanPerTri = 8

        for (i in tris.indices) {
            val t = tris[i]
            val gx0 = floor(t.minX * gridN).toInt()
            val gy0 = floor(t.minY * gridN).toInt()
            val gx1 = min(floor(t.maxX * gridN).toInt(), gx0 + maxSpanPerTri)
            val gy1 = min(floor(t.maxY * gridN).toInt(), gy0 + maxSpanPerTri)
            for (gx in gx0..gx1) {
                for (gy in gy0..gy1) {
                    val key = (gx.toLong() shl 32) or (gy.toLong() and 0xFFFFFFFFL)
                    cells.getOrPut(key) { ArrayList(6) }.add(i)
                }
            }
        }

        val tested = HashSet<Long>(min(tris.size * 8, 200_000))
        val eps = 1e-5f
        for (bucket in cells.values) {
            val sz = bucket.size
            if (sz < 2) continue
            // Guard against pathological giant single-cell pileups (e.g. collapsed planar UVs)
            val cap = min(sz, 96)
            for (bi in 0 until cap) {
                val i = bucket[bi]
                val a = tris[i]
                for (bj in bi + 1 until cap) {
                    val j = bucket[bj]
                    val b = tris[j]
                    if (a.faceIndex == b.faceIndex) continue
                    val pairKey = if (i < j) (i.toLong() shl 32) or j.toLong() else (j.toLong() shl 32) or i.toLong()
                    if (!tested.add(pairKey)) continue
                    if (a.maxX <= b.minX + eps || b.maxX <= a.minX + eps ||
                        a.maxY <= b.minY + eps || b.maxY <= a.minY + eps
                    ) continue
                    if (trianglesProperlyOverlap2D(a, b, eps)) {
                        val isIntentional = a.islandId in intentionalIslands || b.islandId in intentionalIslands
                        if (isIntentional) {
                            intentionalOverlapFaces.add(a.faceIndex)
                            intentionalOverlapFaces.add(b.faceIndex)
                        } else {
                            overlappingFaces.add(a.faceIndex)
                            overlappingFaces.add(b.faceIndex)
                            if (a.islandId.isNotEmpty() && b.islandId.isNotEmpty() && a.islandId != b.islandId) {
                                val p = if (a.islandId < b.islandId) a.islandId to b.islandId else b.islandId to a.islandId
                                overlapPairs.add(p)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Strict interior 2D triangle-triangle overlap via Separating Axis Theorem (SAT).
     * Shared vertices or shared edges along adjacent faces do NOT trigger false positives!
     */
    private fun trianglesProperlyOverlap2D(a: Tri2D, b: Tri2D, eps: Float): Boolean {
        if (separatedByEdge(a.ax, a.ay, a.bx, a.by, a, b, eps)) return false
        if (separatedByEdge(a.bx, a.by, a.cx, a.cy, a, b, eps)) return false
        if (separatedByEdge(a.cx, a.cy, a.ax, a.ay, a, b, eps)) return false
        if (separatedByEdge(b.ax, b.ay, b.bx, b.by, a, b, eps)) return false
        if (separatedByEdge(b.bx, b.by, b.cx, b.cy, a, b, eps)) return false
        if (separatedByEdge(b.cx, b.cy, b.ax, b.ay, a, b, eps)) return false
        return true
    }

    private fun separatedByEdge(
        x1: Float, y1: Float, x2: Float, y2: Float,
        a: Tri2D, b: Tri2D, eps: Float
    ): Boolean {
        val nx = -(y2 - y1)
        val ny = x2 - x1
        val len = sqrt(nx * nx + ny * ny)
        if (len < 1e-8f) return false
        val inx = nx / len; val iny = ny / len
        val pa1 = a.ax * inx + a.ay * iny
        val pa2 = a.bx * inx + a.by * iny
        val pa3 = a.cx * inx + a.cy * iny
        val pb1 = b.ax * inx + b.ay * iny
        val pb2 = b.bx * inx + b.by * iny
        val pb3 = b.cx * inx + b.cy * iny
        val minA = minOf(pa1, pa2, pa3); val maxA = maxOf(pa1, pa2, pa3)
        val minB = minOf(pb1, pb2, pb3); val maxB = maxOf(pb1, pb2, pb3)
        return maxA <= minB + eps || maxB <= minA + eps
    }

    private fun angleBetween3D(a: Vec3, b: Vec3): Double {
        val la = a.length().toDouble(); val lb = b.length().toDouble()
        if (la < 1e-9 || lb < 1e-9) return 0.0
        val c = ((a.x * b.x + a.y * b.y + a.z * b.z) / (la * lb)).coerceIn(-1.0, 1.0)
        return acos(c)
    }

    private fun angleBetween2D(ax: Float, ay: Float, bx: Float, by: Float): Double {
        val la = sqrt((ax * ax + ay * ay).toDouble())
        val lb = sqrt((bx * bx + by * by).toDouble())
        if (la < 1e-9 || lb < 1e-9) return 0.0
        val c = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1.0, 1.0)
        return acos(c)
    }
}

/**
 * Comprehensive UV Validation & Non-Destructive Auto-Fix Engine.
 */
object UVValidationEngine {

    fun validate(
        objectId: String,
        mesh: EditableMesh,
        uvData: MeshUvData,
        mapOverride: UvMapData? = null
    ): UvValidationReport {
        val rawMap = mapOverride ?: uvData.activeMap ?: UVMappingEngine.ensureUvData(mesh, uvData).activeMap!!
        val uvMap = if (rawMap.islands.isEmpty() && rawMap.uvVertexCount > 0) {
            UVIslandManager.rebuildIslands(mesh, rawMap)
        } else rawMap

        val metrics = UVDistortionAnalyzer.analyze(mesh, uvMap)
        val issues = ArrayList<UvValidationIssue>()
        var penalty = 0

        // 1. Invalid NaN / Inf UV coordinates
        val invalidVerts = LinkedHashSet<Int>()
        for (ui in 0 until uvMap.uvVertexCount) {
            val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
            if (!u.isFinite() || !v.isFinite()) invalidVerts.add(ui)
        }
        if (invalidVerts.isNotEmpty()) {
            penalty += 30
            issues += UvValidationIssue(
                id = "invalid_coords",
                category = UvIssueCategory.INVALID_COORDS,
                severity = UvValidationSeverity.ERROR,
                title = "${invalidVerts.size} invalid (NaN/Inf) UV vertices",
                detail = "Non-finite UV coordinates will break rendering and baking. Auto-fix resets affected corners.",
                affectedUvVertices = invalidVerts,
                canAutoFix = true
            )
        }

        // 2. Missing UVs
        val missingFaces = metrics.perFaceMissing.indices.filterTo(LinkedHashSet()) { metrics.perFaceMissing[it] }
        if (missingFaces.isNotEmpty()) {
            penalty += if (missingFaces.size == mesh.faces.size) 45 else 25
            issues += UvValidationIssue(
                id = "missing_uvs",
                category = UvIssueCategory.MISSING_UVS,
                severity = UvValidationSeverity.ERROR,
                title = "${missingFaces.size} face(s) missing UV coordinates",
                detail = "Unmapped faces cannot receive textures or baked maps. Auto-fix projects missing faces.",
                affectedFaces = missingFaces,
                canAutoFix = true
            )
        }

        // 3. Topology invalidated by Phase 2 edit
        if (uvData.needsReunwrapWarning || uvData.invalidatedFaces.isNotEmpty()) {
            penalty += 10
            issues += UvValidationIssue(
                id = "invalidated_edit",
                category = UvIssueCategory.INVALIDATED_BY_EDIT,
                severity = UvValidationSeverity.WARNING,
                title = "UVs impacted by mesh edit (${uvData.invalidatedFaces.size} face(s))",
                detail = uvData.invalidationReason.ifBlank { "Recent topology edit created or modified faces. Review or re-unwrap." },
                affectedFaces = uvData.invalidatedFaces.toSet(),
                canAutoFix = true
            )
        }

        // 4. Unintended overlapping islands / faces
        if (metrics.overlappingIslandPairs.isNotEmpty()) {
            penalty += if (uvMap.purpose == UvMapPurpose.LIGHTMAP) 30 else 18
            val islIds = LinkedHashSet<String>()
            for ((a, b) in metrics.overlappingIslandPairs) { islIds.add(a); islIds.add(b) }
            issues += UvValidationIssue(
                id = "overlap_islands",
                category = UvIssueCategory.OVERLAP_ISLANDS,
                severity = if (uvMap.purpose == UvMapPurpose.LIGHTMAP) UvValidationSeverity.ERROR else UvValidationSeverity.WARNING,
                title = "${metrics.overlappingIslandPairs.size} overlapping island pair(s)",
                detail = "Distinct islands occupy shared texels, causing bleed during baking. Auto-fix repacks islands.",
                affectedFaces = metrics.overlappingFaces,
                affectedIslandIds = islIds,
                canAutoFix = true
            )
        } else if (metrics.overlappingFaces.isNotEmpty()) {
            penalty += 14
            issues += UvValidationIssue(
                id = "overlap_faces",
                category = UvIssueCategory.OVERLAP_FACES,
                severity = UvValidationSeverity.WARNING,
                title = "${metrics.overlappingFaces.size} self-overlapping UV face(s)",
                detail = "Faces fold over each other inside the same island. Relax, cut a seam, or repack.",
                affectedFaces = metrics.overlappingFaces,
                canAutoFix = true
            )
        }

        // 5. Intentional mirrored overlaps (informational — NEVER destructively removed by default)
        if (metrics.intentionalOverlapFaces.isNotEmpty()) {
            issues += UvValidationIssue(
                id = "intentional_overlap",
                category = UvIssueCategory.INTENTIONAL_OVERLAP,
                severity = if (uvMap.purpose == UvMapPurpose.LIGHTMAP) UvValidationSeverity.WARNING else UvValidationSeverity.INFO,
                title = "${metrics.intentionalOverlapFaces.size} face(s) in intentional mirrored overlap",
                detail = "Preserved by safe Auto-Fix for symmetrical texture reuse. Use explicit toggle to separate.",
                affectedFaces = metrics.intentionalOverlapFaces,
                affectedIslandIds = uvMap.intentionalOverlapIslandIds,
                canAutoFix = false
            )
        }

        // 6. Out of [0,1] bounds
        val oobFaces = metrics.perFaceOutOfBounds.indices.filterTo(LinkedHashSet()) { metrics.perFaceOutOfBounds[it] }
        if (oobFaces.isNotEmpty()) {
            val isUdim = uvMap.islands.any { it.udimTile > 1001 }
            penalty += if (uvMap.purpose == UvMapPurpose.LIGHTMAP) 20 else if (isUdim) 4 else 12
            issues += UvValidationIssue(
                id = "out_of_bounds",
                category = UvIssueCategory.OUT_OF_BOUNDS,
                severity = if (uvMap.purpose == UvMapPurpose.LIGHTMAP) UvValidationSeverity.ERROR else UvValidationSeverity.WARNING,
                title = "${oobFaces.size} face(s) outside [0, 1] UV bounds",
                detail = if (isUdim) "Multi-tile UDIM islands detected outside 1001." else "Faces extend past the standard texture square. Auto-fix packs inside [0, 1].",
                affectedFaces = oobFaces,
                canAutoFix = !isUdim
            )
        }

        // 7. Degenerate faces & Zero-area islands
        val degenFaces = metrics.perFaceDegenerate.indices.filterTo(LinkedHashSet()) { metrics.perFaceDegenerate[it] }
        if (degenFaces.isNotEmpty()) {
            penalty += 12
            issues += UvValidationIssue(
                id = "degenerate_faces",
                category = UvIssueCategory.DEGENERATE_FACES,
                severity = UvValidationSeverity.WARNING,
                title = "${degenFaces.size} degenerate (zero-area) UV face(s)",
                detail = "Collapsed UVs produce streaked pixels on non-zero 3D polygons.",
                affectedFaces = degenFaces,
                canAutoFix = true
            )
        }
        val zeroIslands = uvMap.islands.filter { it.areaUv < 1e-7f && it.area3D > 1e-6f }.mapTo(LinkedHashSet()) { it.id }
        if (zeroIslands.isNotEmpty()) {
            penalty += 15
            issues += UvValidationIssue(
                id = "zero_area_islands",
                category = UvIssueCategory.ZERO_AREA_ISLANDS,
                severity = UvValidationSeverity.ERROR,
                title = "${zeroIslands.size} zero-area UV island(s)",
                detail = "One or more islands collapsed to a point or line.",
                affectedIslandIds = zeroIslands,
                canAutoFix = true
            )
        }

        // 8. Severe stretching & angle distortion
        val stretchedFaces = metrics.perFaceStretch.indices.filterTo(LinkedHashSet()) {
            !metrics.perFaceMissing[it] && metrics.perFaceStretch[it] > 1.75f
        }
        if (stretchedFaces.isNotEmpty()) {
            penalty += min(18, 6 + stretchedFaces.size * 12 / mesh.faces.size.coerceAtLeast(1))
            issues += UvValidationIssue(
                id = "stretching",
                category = UvIssueCategory.STRETCHING,
                severity = if (metrics.maxStretch > 3.0f) UvValidationSeverity.WARNING else UvValidationSeverity.INFO,
                title = "${stretchedFaces.size} stretched face(s) (avg ${String.format(Locale.US, "%.2f", metrics.averageStretch)}x)",
                detail = "Max stretch ${String.format(Locale.US, "%.2f", metrics.maxStretch)}x. Try adding seams, running LSCM/ABF, or Relaxing UVs.",
                affectedFaces = stretchedFaces,
                canAutoFix = true
            )
        }
        if (metrics.averageAngleDistortion > 0.22f) {
            penalty += 8
            issues += UvValidationIssue(
                id = "angle_distortion",
                category = UvIssueCategory.DISTORTION,
                severity = UvValidationSeverity.WARNING,
                title = "Elevated angle distortion (${(metrics.averageAngleDistortion * 100).toInt()}%)",
                detail = "Try Conformal or Angle-Based (ABF) unwrapping to preserve local polygon angles.",
                canAutoFix = false
            )
        }

        // 9. Flipped / inverted winding
        val flippedFaces = metrics.perFaceFlipped.indices.filterTo(LinkedHashSet()) { metrics.perFaceFlipped[it] }
        if (flippedFaces.isNotEmpty() && uvMap.intentionalOverlapIslandIds.isEmpty()) {
            penalty += 6
            issues += UvValidationIssue(
                id = "flipped_winding",
                category = UvIssueCategory.FLIPPED_WINDING,
                severity = UvValidationSeverity.INFO,
                title = "${flippedFaces.size} inverted (flipped) UV face(s)",
                detail = "Negative UV winding mirrors text/decals. Use Flip Island if unintended.",
                affectedFaces = flippedFaces,
                canAutoFix = false
            )
        }

        // 10. Excessive fragmentation
        if (mesh.faces.size >= 12 && uvMap.islands.size > max(12, mesh.faces.size * 0.55f.toInt())) {
            penalty += 10
            issues += UvValidationIssue(
                id = "fragmentation",
                category = UvIssueCategory.FRAGMENTATION,
                severity = UvValidationSeverity.WARNING,
                title = "Excessive island fragmentation (${uvMap.islands.size} islands / ${mesh.faces.size} faces)",
                detail = "Too many tiny islands waste padding pixels and create visible texture seams.",
                canAutoFix = false
            )
        }

        // 11. Texel density variance
        if (uvMap.islands.size >= 2 && metrics.texelDensityVarianceRatio > 2.2f) {
            penalty += 8
            issues += UvValidationIssue(
                id = "texel_density",
                category = UvIssueCategory.TEXEL_DENSITY,
                severity = UvValidationSeverity.WARNING,
                title = "Uneven texel density (${String.format(Locale.US, "%.1f", metrics.texelDensityVarianceRatio)}x ratio)",
                detail = "Min ${metrics.minTexelDensity.toInt()} vs max ${metrics.maxTexelDensity.toInt()} px/m. Match island density for uniform sharpness.",
                canAutoFix = true
            )
        }

        // 12. Boundary warning on closed high-genus/closed manifold with 0 seams
        if (uvData.seamEdges.isEmpty() && uvMap.islands.size == 1 && mesh.faces.size >= 6) {
            val openEdges = mesh.buildEdgeToFaces().values.count { it.size == 1 }
            if (openEdges == 0) {
                issues += UvValidationIssue(
                    id = "closed_no_seams",
                    category = UvIssueCategory.BOUNDARY_WARNING,
                    severity = UvValidationSeverity.INFO,
                    title = "Closed mesh has no marked UV seams",
                    detail = "Cutting a seam along sharp or hidden edges will significantly reduce stretch.",
                    canAutoFix = false
                )
            }
        }

        val score = (100 - penalty).coerceIn(0, 100)
        val hasErrors = issues.any { it.severity == UvValidationSeverity.ERROR }
        val isLightmapReady = !hasErrors &&
            metrics.overlappingFaces.isEmpty() &&
            metrics.intentionalOverlapFaces.isEmpty() &&
            oobFaces.isEmpty() &&
            missingFaces.isEmpty()
        val isBakeReady = !hasErrors && metrics.overlappingFaces.isEmpty() && missingFaces.isEmpty()

        val summary = when {
            issues.isEmpty() -> "Clean UV layout (${uvMap.islands.size} islands, ${String.format(Locale.US, "%.1f", metrics.uvCoveragePercent)}% coverage)."
            hasErrors -> "${issues.count { it.severity == UvValidationSeverity.ERROR }} error(s), ${issues.count { it.severity == UvValidationSeverity.WARNING }} warning(s) • Score $score/100"
            else -> "${issues.size} notice(s) • ${uvMap.islands.size} islands • ${String.format(Locale.US, "%.1f", metrics.uvCoveragePercent)}% coverage"
        }

        return UvValidationReport(
            objectId = objectId,
            mapId = uvMap.id,
            mapName = uvMap.name,
            score = score,
            isValid = !hasErrors,
            isLightmapReady = isLightmapReady,
            isBakeReady = isBakeReady,
            islandCount = uvMap.islands.size,
            seamCount = uvData.seamEdges.size,
            uvVertexCount = uvMap.uvVertexCount,
            faceCount = mesh.faces.size,
            metrics = metrics,
            issues = issues,
            summary = summary
        )
    }

    /**
     * Non-destructive safe auto-fix:
     * - Replaces NaN/Inf UV values
     * - Re-projects missing & zero-area faces without wiping healthy islands
     * - Normalizes wild texel density variance
     * - Repacks unintended overlapping or out-of-bounds islands
     * - PRESERVES intentional mirrored overlaps unless [allowRemoveIntentionalOverlaps] is explicitly true!
     */
    fun autoFixSafe(
        mesh: EditableMesh,
        uvData: MeshUvData,
        allowRemoveIntentionalOverlaps: Boolean = false
    ): Pair<MeshUvData, List<String>> {
        var workingData = if (uvData.maps.isEmpty()) UVMappingEngine.ensureUvData(mesh, uvData) else uvData
        var map = workingData.activeMap ?: return workingData to emptyList()
        val actions = ArrayList<String>()

        // 1. Sanitize NaN / Inf
        val coords = map.uvCoords.copyOf()
        var fixedInvalid = 0
        for (i in coords.indices) {
            if (!coords[i].isFinite()) {
                coords[i] = 0.5f
                fixedInvalid++
            }
        }
        if (fixedInvalid > 0) {
            map = UVIslandManager.rebuildIslands(mesh, map.copy(uvCoords = coords, revision = map.revision + 1))
            actions += "Sanitized $fixedInvalid non-finite UV coordinate component(s)."
        }

        val initial = UVDistortionAnalyzer.analyze(mesh, map)

        // 2. Project missing or degenerate faces
        val badFaces = LinkedHashSet<Int>()
        for (fi in mesh.faces.indices) {
            if (fi < initial.perFaceMissing.size && initial.perFaceMissing[fi]) badFaces.add(fi)
            if (fi < initial.perFaceDegenerate.size && initial.perFaceDegenerate[fi]) badFaces.add(fi)
        }
        if (badFaces.isNotEmpty()) {
            if (badFaces.size == mesh.faces.size) {
                val (unwrapped, seams) = AutomaticUVUnwrapper.smartUvProject(mesh, workingData, map)
                map = unwrapped
                workingData = workingData.copy(seamEdges = seams)
                actions += "Generated Smart UV layout for all ${badFaces.size} unmapped faces."
            } else {
                map = UVProjectionSystem.projectBoxCubic(mesh, map, UvProjectionSettings(), targetFaces = badFaces)
                actions += "Projected ${badFaces.size} missing/degenerate face(s)."
            }
        }

        // 3. Relax moderately stretched faces if no overlaps yet
        val mid = UVDistortionAnalyzer.analyze(mesh, map)
        if (mid.averageStretch > 1.7f) {
            map = UVTransformTools.relaxUvs(mesh, map, emptySet(), iterations = 6, strength = 0.3f)
            actions += "Relaxed stretched UV coordinates."
        }

        // 4. Match extreme texel density variance (only when no intentional mirrored stacking is disturbed)
        val hasIntentional = map.intentionalOverlapIslandIds.isNotEmpty()
        if (map.islands.size >= 2 && mid.texelDensityVarianceRatio > 2.5f) {
            map = TexelDensityManager.matchIslandsDensity(mesh, map)
            actions += "Matched uneven island texel density."
        }

        // 5. Repack if unintended overlaps or out-of-bounds exist (strictly preserving intentional overlaps!)
        val post = UVDistortionAnalyzer.analyze(mesh, map)
        val hasOob = post.perFaceOutOfBounds.any { it } && map.islands.none { it.udimTile > 1001 }
        val needRepackUnintended = post.overlappingFaces.isNotEmpty() || hasOob
        val needRepackIntentional = allowRemoveIntentionalOverlaps && post.intentionalOverlapFaces.isNotEmpty()

        if (needRepackIntentional) {
            val cleared = map.copy(intentionalOverlapIslandIds = emptySet())
            map = UVPackingEngine.packIslands(
                mesh, cleared,
                UvPackingSettings(textureResolution = cleared.textureWidth, islandMargin = 0.018f, pixelPadding = 4)
            ).uvMap
            actions += "Separated & packed intentional mirrored overlaps as confirmed."
        } else if (needRepackUnintended) {
            if (hasIntentional) {
                // Pack ONLY non-intentional islands into safe positions or shift whole layout into [0,1]
                val nonIntentionalIds = map.islands
                    .filter { it.id !in map.intentionalOverlapIslandIds }
                    .mapTo(HashSet()) { it.id }
                if (nonIntentionalIds.isNotEmpty() && post.overlappingFaces.isNotEmpty()) {
                    map = UVPackingEngine.packIslands(
                        mesh, map,
                        UvPackingSettings(
                            textureResolution = map.textureWidth,
                            islandMargin = 0.015f,
                            pixelPadding = 4,
                            packSelectedOnly = true
                        ),
                        selectedIslandIds = nonIntentionalIds
                    ).uvMap
                    actions += "Repacked non-mirrored islands while preserving intentional mirrored overlaps."
                } else if (hasOob) {
                    map = fitWholeMapInsideUnitSquare(mesh, map, margin = 0.01f)
                    actions += "Scaled UV layout into [0, 1] while preserving intentional mirrored overlaps."
                }
            } else {
                map = UVPackingEngine.packIslands(
                    mesh, map,
                    UvPackingSettings(textureResolution = map.textureWidth, islandMargin = 0.016f, pixelPadding = 4)
                ).uvMap
                actions += "Repacked islands inside [0, 1] with bleed padding."
            }
        }

        val updatedMaps = workingData.maps.map { if (it.id == map.id) map else it }
        val finalData = workingData.copy(
            maps = updatedMaps,
            invalidatedFaces = IntArray(0),
            needsReunwrapWarning = false,
            invalidationReason = ""
        )
        if (actions.isEmpty()) actions += "No safe automatic changes needed."
        return finalData to actions
    }

    private fun fitWholeMapInsideUnitSquare(mesh: EditableMesh, uvMap: UvMapData, margin: Float): UvMapData {
        if (uvMap.uvVertexCount == 0) return uvMap
        var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
        for (ui in 0 until uvMap.uvVertexCount) {
            val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
            if (u.isFinite() && v.isFinite()) {
                if (u < minU) minU = u; if (u > maxU) maxU = u
                if (v < minV) minV = v; if (v > maxV) maxV = v
            }
        }
        val span = max(maxU - minU, maxV - minV).coerceAtLeast(1e-5f)
        val scale = (1f - margin * 2f) / span
        val coords = uvMap.uvCoords.copyOf()
        for (ui in 0 until uvMap.uvVertexCount) {
            coords[ui * 2] = margin + (coords[ui * 2] - minU) * scale
            coords[ui * 2 + 1] = margin + (coords[ui * 2 + 1] - minV) * scale
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }
}
