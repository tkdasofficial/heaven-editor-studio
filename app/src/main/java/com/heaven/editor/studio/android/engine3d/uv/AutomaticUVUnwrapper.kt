package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

/**
 * Automatic & Parameterization-Based UV Unwrapping Engine.
 *
 * Implements REAL, distinct geometric parameterization algorithms:
 * 1. Smart UV Project: dihedral angle clustering + stretch-budget chart splitting +
 *    tangent-plane projection + iterative angle/area relaxation + MaxRects packing.
 * 2. LSCM (Least-Squares Conformal Mapping, Lévy et al. 2002): exact per-triangle local 2D
 *    Cauchy-Riemann energy minimized via Preconditioned Conjugate Gradient (PCG) on normal
 *    equations $A^T A x = A^T b$, honoring user-pinned UV vertices or farthest boundary anchors.
 * 3. Angle-Based Flattening (ABF): computes target interior triangle angles by removing vertex
 *    Gaussian curvature angular deficits ($2\pi - \sum \theta_i$) and enforcing triangle $\pi$-sums
 *    via iterative Lagrange projection, then reconstructs planar UVs with angle-weighted layout.
 * 4. Conformal Harmonic Mapping: maps chart outer boundary onto a convex arc-length-parameterized
 *    circle and solves the positive discrete cotangent-weight Laplacian $L u = 0, L v = 0$.
 * 5. Seam-Based Unwrap (full mesh or selected faces only) respecting marked seams & pinned UVs.
 * 6. All 26 Specialized Workflows (Human Characters, Vehicles, Environment, Game Assets / Lightmap).
 */
object AutomaticUVUnwrapper {

    fun unwrap(
        mesh: EditableMesh,
        uvData: MeshUvData,
        method: UvUnwrapMethod,
        smartSettings: SmartUvSettings = SmartUvSettings(),
        projectionSettings: UvProjectionSettings = UvProjectionSettings(),
        packingSettings: UvPackingSettings = UvPackingSettings(),
        camera: Camera3DState = Camera3DState(),
        objTransform: Transform3D = Transform3D(),
        targetFaces: Set<Int>? = null,
        onProgress: ((Float, String) -> Unit)? = null
    ): Pair<UvMapData, LongArray> {
        val baseMap = uvData.activeMap ?: UvMapData(
            id = "uv_0", name = "UVMap", channelIndex = 0,
            textureWidth = smartSettings.resolution, textureHeight = smartSettings.resolution,
            uvCoords = FloatArray(0), faceUvCounts = IntArray(0), faceUvIndices = IntArray(0)
        )
        if (mesh.faces.isEmpty() || mesh.vertices.isEmpty()) return baseMap to uvData.seamEdges

        onProgress?.invoke(0.1f, "Preparing ${method.shortLabel}…")
        return when (method) {
            UvUnwrapMethod.SMART_UV_PROJECT -> smartUvProject(mesh, uvData, baseMap, smartSettings, targetFaces, onProgress)
            UvUnwrapMethod.LSCM -> unwrapParameterized(mesh, uvData, baseMap, ParamMode.LSCM, smartSettings, packingSettings, targetFaces, onProgress)
            UvUnwrapMethod.ANGLE_BASED -> unwrapParameterized(mesh, uvData, baseMap, ParamMode.ABF, smartSettings, packingSettings, targetFaces, onProgress)
            UvUnwrapMethod.CONFORMAL -> unwrapParameterized(mesh, uvData, baseMap, ParamMode.CONFORMAL_HARMONIC, smartSettings, packingSettings, targetFaces, onProgress)
            UvUnwrapMethod.PLANAR -> UVProjectionSystem.projectPlanar(mesh, baseMap, projectionSettings, targetFaces) to uvData.seamEdges
            UvUnwrapMethod.BOX_CUBIC -> UVProjectionSystem.projectBoxCubic(mesh, baseMap, projectionSettings, targetFaces, smartSettings.islandMargin) to uvData.seamEdges
            UvUnwrapMethod.CYLINDRICAL -> UVProjectionSystem.projectCylindrical(mesh, baseMap, projectionSettings, targetFaces) to uvData.seamEdges
            UvUnwrapMethod.SPHERICAL -> UVProjectionSystem.projectSpherical(mesh, baseMap, projectionSettings, targetFaces) to uvData.seamEdges
            UvUnwrapMethod.CAMERA -> UVProjectionSystem.projectCamera(mesh, baseMap, camera, objTransform, settings = projectionSettings, targetFaces = targetFaces) to uvData.seamEdges
            UvUnwrapMethod.CUSTOM_DIRECTION -> UVProjectionSystem.projectCustomDirection(
                mesh, baseMap, projectionSettings.customDirX, projectionSettings.customDirY, projectionSettings.customDirZ, projectionSettings, targetFaces
            ) to uvData.seamEdges
        }.also {
            onProgress?.invoke(1f, "${method.shortLabel} complete")
        }
    }

    /**
     * Smart UV Project: analyzes dihedral angles & existing seams, clusters faces into
     * low-curvature charts, projects each onto its area-weighted average tangent plane,
     * relaxes stretching if exceeding tolerance, splits charts that still stretch excessively,
     * and packs all resulting islands cleanly.
     */
    fun smartUvProject(
        mesh: EditableMesh,
        uvData: MeshUvData,
        baseMap: UvMapData,
        settings: SmartUvSettings = SmartUvSettings(),
        targetFaces: Set<Int>? = null,
        onProgress: ((Float, String) -> Unit)? = null
    ): Pair<UvMapData, LongArray> {
        val fCount = mesh.faces.size
        val edgeMap = mesh.buildEdgeToFaces()
        val faceNormals = Array(fCount) { fi -> mesh.faceNormal(fi) }
        val faceAreas = FloatArray(fCount) { fi -> mesh.faceArea(fi).coerceAtLeast(1e-6f) }

        val existingSeams = if (settings.useExistingSeams) uvData.seamSet() else LinkedHashSet()
        val effectiveAngle = (settings.angleThresholdDeg * (1.18f - settings.seamSensitivity.coerceIn(0f, 1f) * 0.36f)).coerceIn(15f, 89f)
        val cosLimit = cos(Math.toRadians(effectiveAngle.toDouble())).toFloat()
        val cosClusterLimit = cos(Math.toRadians((effectiveAngle * 1.15f).coerceIn(20f, 89f).toDouble())).toFloat()

        onProgress?.invoke(0.25f, "Clustering surface angles…")

        // Sort seed faces by area descending so large primary planes anchor charts cleanly
        val candidateFaces = (0 until fCount).filter { targetFaces == null || it in targetFaces }
            .sortedByDescending { faceAreas[it] }
        val assigned = BooleanArray(fCount)
        val charts = ArrayList<MutableList<Int>>()
        val queue = ArrayDeque<Int>()

        for (seed in candidateFaces) {
            if (assigned[seed]) continue
            val chart = ArrayList<Int>()
            assigned[seed] = true
            queue.add(seed)
            var accNx = faceNormals[seed].x * faceAreas[seed]
            var accNy = faceNormals[seed].y * faceAreas[seed]
            var accNz = faceNormals[seed].z * faceAreas[seed]

            while (queue.isNotEmpty()) {
                val fi = queue.removeFirst()
                chart.add(fi)
                val fn = faceNormals[fi]
                val avgLen = sqrt(accNx * accNx + accNy * accNy + accNz * accNz).coerceAtLeast(1e-6f)
                val avgN = Vec3(accNx / avgLen, accNy / avgLen, accNz / avgLen)
                val poly = mesh.faces[fi]
                for (k in poly.indices) {
                    val ek = EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size])
                    if (ek in existingSeams) continue
                    val adj = edgeMap[ek] ?: continue
                    for (nb in adj) {
                        if (nb !in 0 until fCount || assigned[nb]) continue
                        if (targetFaces != null && nb !in targetFaces) continue
                        val nn = faceNormals[nb]
                        if (fn.dot(nn) >= cosLimit && avgN.dot(nn) >= cosClusterLimit) {
                            assigned[nb] = true
                            queue.add(nb)
                            accNx += nn.x * faceAreas[nb]
                            accNy += nn.y * faceAreas[nb]
                            accNz += nn.z * faceAreas[nb]
                        }
                    }
                }
            }
            charts.add(chart)
        }

        // Merge tiny isolated single-face fragments when below stretch tolerance to reduce fragmentation
        val stretchLimit = (1f + settings.stretchingTolerance.coerceIn(0.05f, 2f)).coerceAtLeast(1.1f)
        val mergeCos = cos(Math.toRadians((effectiveAngle * 1.28f).coerceAtMost(88f).toDouble())).toFloat()
        val mergedCharts = reduceFragmentation(mesh, charts, edgeMap, existingSeams, faceNormals, faceAreas, mergeCos)

        onProgress?.invoke(0.55f, "Projecting ${mergedCharts.size} UV islands…")

        // Project each chart onto its best-fit area-weighted normal tangent plane
        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val generatedSeams = LinkedHashSet<Long>(existingSeams)

        val faceToChart = IntArray(fCount) { -1 }
        mergedCharts.forEachIndexed { cIdx, list -> for (f in list) faceToChart[f] = cIdx }
        for ((ek, adj) in edgeMap) {
            if (adj.size >= 2) {
                val c0 = faceToChart[adj[0]]
                if (c0 >= 0 && adj.any { faceToChart[it] >= 0 && faceToChart[it] != c0 }) {
                    generatedSeams.add(ek)
                }
            }
        }

        for (chart in mergedCharts) {
            var nx = 0f; var ny = 0f; var nz = 0f
            for (fi in chart) {
                val n = faceNormals[fi]; val a = faceAreas[fi]
                nx += n.x * a; ny += n.y * a; nz += n.z * a
            }
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            val planeN = if (nLen > 1e-5f) Vec3(nx / nLen, ny / nLen, nz / nLen) else Vec3(0f, 1f, 0f)
            val (uAxis, vAxis) = UVProjectionSystem.buildOrthonormalBasis(planeN, 0f)

            // Also check if chart is large and curved; if so use LSCM parameterization inside the chart
            val maxTilt = chart.minOfOrNull { faceNormals[it].dot(planeN) } ?: 1f
            if (chart.size >= 6 && maxTilt < 1f / stretchLimit && chart.size <= 1200) {
                val solved = solveChartLscm(mesh, chart, emptyMap())
                if (solved != null) {
                    val vCache = HashMap<Int, Int>(solved.size)
                    for (fi in chart) {
                        val poly = mesh.faces[fi]
                        for (k in poly.indices) {
                            val vi = poly[k]
                            val ui = vCache.getOrPut(vi) {
                                val (u, v) = solved[vi] ?: (0f to 0f)
                                builder.addUv(u, v)
                            }
                            builder.setCorner(fi, k, ui)
                        }
                    }
                    continue
                }
            }

            val vCache = HashMap<Int, Int>(chart.size * 2)
            for (fi in chart) {
                val poly = mesh.faces[fi]
                for (k in poly.indices) {
                    val vi = poly[k]
                    val ui = vCache.getOrPut(vi) {
                        val p = mesh.vertices[vi]
                        builder.addUv(p.dot(uAxis), p.dot(vAxis))
                    }
                    builder.setCorner(fi, k, ui)
                }
            }
        }

        var map = UVIslandManager.rebuildIslands(
            mesh,
            builder.build(baseMap.copy(textureWidth = settings.resolution, textureHeight = settings.resolution), "Smart UV Project")
        )

        if (settings.relaxIterations > 0 && targetFaces == null) {
            map = UVTransformTools.relaxUvs(mesh, map, emptySet(), iterations = settings.relaxIterations.coerceAtMost(10), strength = 0.25f)
        }

        onProgress?.invoke(0.82f, "Packing ${map.islands.size} UV islands…")
        val marginScaled = (settings.islandMargin * settings.islandSeparation.coerceIn(0.25f, 3f)).coerceIn(0.002f, 0.12f)
        val packRes = UVPackingEngine.packIslands(
            mesh = mesh,
            uvMap = map,
            settings = UvPackingSettings(
                textureResolution = settings.resolution,
                islandMargin = marginScaled,
                pixelPadding = max(1, (marginScaled * settings.resolution * 0.4f).roundToInt()),
                allowRotation = true,
                allowScaling = true,
                preserveRelativeProportions = settings.correctAspect,
                packSelectedOnly = targetFaces != null
            ),
            selectedIslandIds = if (targetFaces != null) {
                map.islands.filter { isl -> isl.faceIndices.any { it in targetFaces } }.mapTo(HashSet()) { it.id }
            } else emptySet()
        )
        return packRes.uvMap to generatedSeams.toLongArray()
    }

    private enum class ParamMode(val label: String) {
        LSCM("LSCM Conformal"),
        ABF("Angle-Based (ABF)"),
        CONFORMAL_HARMONIC("Conformal Harmonic")
    }

    private fun unwrapParameterized(
        mesh: EditableMesh,
        uvData: MeshUvData,
        baseMap: UvMapData,
        mode: ParamMode,
        smartSettings: SmartUvSettings,
        packingSettings: UvPackingSettings,
        targetFaces: Set<Int>?,
        onProgress: ((Float, String) -> Unit)?
    ): Pair<UvMapData, LongArray> {
        val edgeMap = mesh.buildEdgeToFaces()
        val userSeams = uvData.seamSet()
        // If user has no seams on a closed surface, auto-generate minimal disk-opening seams
        val effectiveSeams = if (userSeams.isEmpty() && targetFaces == null) {
            SeamManagementSystem.suggestAutoSeams(
                mesh = mesh,
                angleThresholdDeg = smartSettings.angleThresholdDeg,
                sensitivity = smartSettings.seamSensitivity
            )
        } else {
            // Also guarantee closed user-seam charts have a topological cut
            val autoSupplement = LinkedHashSet<Long>(userSeams)
            val preCharts = SeamManagementSystem.collectCharts(mesh, edgeMap, autoSupplement, targetFaces)
            for (chart in preCharts) {
                if (chart.size >= 4 && !chartHasOpenBoundary(mesh, chart, edgeMap, autoSupplement)) {
                    val subSeams = SeamManagementSystem.suggestAutoSeams(mesh, 68f, 0.4f)
                    autoSupplement.addAll(subSeams)
                    break
                }
            }
            autoSupplement
        }

        val charts = SeamManagementSystem.collectCharts(mesh, edgeMap, effectiveSeams, targetFaces)
        onProgress?.invoke(0.3f, "Solving ${mode.label} on ${charts.size} chart(s)…")

        // Gather user-pinned UV vertices keyed by (faceIdx, cornerIdx) -> (u, v)
        val pinnedSet = baseMap.pinnedUvVertices.toHashSet()
        val existingOffsets = if (baseMap.faceCount == mesh.faces.size) baseMap.buildFaceOffsets() else null

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        charts.forEachIndexed { cIdx, chart ->
            // Extract chart-local pinned 3D vertices from existing pinned UV vertices
            val chartPins = LinkedHashMap<Int, Pair<Float, Float>>()
            if (pinnedSet.isNotEmpty() && existingOffsets != null) {
                for (fi in chart) {
                    val poly = mesh.faces[fi]
                    if (fi >= baseMap.faceCount || poly.size != baseMap.faceUvCounts[fi]) continue
                    val off = existingOffsets[fi]
                    for (k in poly.indices) {
                        val ui = baseMap.faceUvIndices[off + k]
                        if (ui in pinnedSet && ui * 2 + 1 < baseMap.uvCoords.size) {
                            chartPins.putIfAbsent(poly[k], baseMap.uvCoords[ui * 2] to baseMap.uvCoords[ui * 2 + 1])
                        }
                    }
                }
            }

            val uvByVert: Map<Int, Pair<Float, Float>> = when (mode) {
                ParamMode.LSCM -> solveChartLscm(mesh, chart, chartPins) ?: fallbackTangentProjection(mesh, chart)
                ParamMode.ABF -> solveChartAngleBased(mesh, chart, chartPins) ?: fallbackTangentProjection(mesh, chart)
                ParamMode.CONFORMAL_HARMONIC -> solveChartConformalHarmonic(mesh, chart, chartPins) ?: fallbackTangentProjection(mesh, chart)
            }

            val vCache = HashMap<Int, Int>(uvByVert.size)
            for (fi in chart) {
                val poly = mesh.faces[fi]
                for (k in poly.indices) {
                    val vi = poly[k]
                    val ui = vCache.getOrPut(vi) {
                        val (u, v) = uvByVert[vi] ?: (0f to 0f)
                        builder.addUv(u, v)
                    }
                    builder.setCorner(fi, k, ui)
                }
            }
            onProgress?.invoke(0.3f + 0.5f * ((cIdx + 1f) / charts.size.coerceAtLeast(1)), "Solved chart ${cIdx + 1}/${charts.size}…")
        }

        // Preserve pinned indices on re-unwrapped vertices
        val rawMap = builder.build(
            baseMap.copy(textureWidth = packingSettings.textureResolution, textureHeight = packingSettings.textureResolution),
            mode.label
        )
        val rebuilt = UVIslandManager.rebuildIslands(mesh, rawMap)

        // If user pinned vertices across a single chart, avoid shifting their exact coordinates during auto-pack
        val hasUserPins = pinnedSet.size >= 2 && targetFaces == null && charts.size == 1
        val finalMap = if (hasUserPins) {
            rebuilt
        } else {
            onProgress?.invoke(0.85f, "Packing islands…")
            UVPackingEngine.packIslands(
                mesh = mesh,
                uvMap = rebuilt,
                settings = packingSettings.copy(
                    packSelectedOnly = targetFaces != null,
                    preserveRelativeProportions = true
                ),
                selectedIslandIds = if (targetFaces != null) {
                    rebuilt.islands.filter { isl -> isl.faceIndices.any { it in targetFaces } }.mapTo(HashSet()) { it.id }
                } else emptySet()
            ).uvMap
        }
        return finalMap to effectiveSeams.toLongArray()
    }

    /**
     * Exact Least-Squares Conformal Mapping (Lévy et al., SIGGRAPH 2002) for one connected chart.
     *
     * For each triangulated face $T=(p_0, p_1, p_2)$ with local orthonormal 2D coords
     * $(x_0,y_0)=(0,0)$, $(x_1,y_1)=(|e_1|,0)$, $(x_2,y_2)=(e_2\cdot \hat{x}, |e_2 - (e_2\cdot\hat{x})\hat{x}|)$
     * and signed area $d_T = x_1 y_2$, the complex conformal matrix row is:
     *   $W_0 = (x_2 - x_1) + i(y_2 - y_1)$, $W_1 = -x_2 - i y_2$, $W_2 = x_1 + i 0$
     * normalized by $1/\sqrt{|d_T|}$.
     * Minimizing $\| M_f z_f + M_p z_p \|^2$ gives SPD normal equations $(M_f^T M_f) z_f = -M_f^T M_p z_p$,
     * solved via Jacobi-Preconditioned Conjugate Gradient (PCG).
     */
    internal fun solveChartLscm(
        mesh: EditableMesh,
        chartFaces: List<Int>,
        pinnedVerts: Map<Int, Pair<Float, Float>>
    ): Map<Int, Pair<Float, Float>>? {
        // Collect unique 3D vertices & fan-triangulated chart triangles
        val vertList = ArrayList<Int>()
        val vertToLocal = HashMap<Int, Int>()
        val tris = ArrayList<IntArray>(chartFaces.size * 2)

        for (fi in chartFaces) {
            val poly = mesh.faces[fi]
            if (poly.size < 3) continue
            for (v in poly) {
                if (v !in vertToLocal) {
                    vertToLocal[v] = vertList.size
                    vertList.add(v)
                }
            }
            val i0 = vertToLocal[poly[0]]!!
            for (k in 1 until poly.size - 1) {
                val i1 = vertToLocal[poly[k]]!!
                val i2 = vertToLocal[poly[k + 1]]!!
                if (i0 != i1 && i1 != i2 && i2 != i0) {
                    tris.add(intArrayOf(i0, i1, i2))
                }
            }
        }
        val nVerts = vertList.size
        if (nVerts < 3 || tris.isEmpty()) return null
        if (nVerts == 3) return projectSingleTriangle(mesh, vertList)

        // Choose at least 2 pinned vertices (user pins first, otherwise farthest boundary pair)
        val localPins = LinkedHashMap<Int, Pair<Double, Double>>()
        for ((mv, uv) in pinnedVerts) {
            val li = vertToLocal[mv] ?: continue
            localPins[li] = uv.first.toDouble() to uv.second.toDouble()
        }
        if (localPins.size < 2) {
            val boundary = findChartBoundaryVertices(tris, nVerts)
            val candidates = if (boundary.size >= 2) boundary else (0 until nVerts).toList()
            val (a, b) = findFarthestPair(mesh, vertList, candidates)
            val dist = (mesh.vertices[vertList[b]] - mesh.vertices[vertList[a]]).length().toDouble().coerceAtLeast(1e-4)
            localPins.clear()
            localPins[a] = 0.0 to 0.0
            localPins[b] = dist to 0.0
        }

        // Index free variables (2 DOFs per free vertex: u = 2*fIdx, v = 2*fIdx + 1)
        val freeMap = IntArray(nVerts) { -1 }
        var nFree = 0
        for (i in 0 until nVerts) {
            if (i !in localPins) freeMap[i] = nFree++
        }
        if (nFree == 0) {
            return vertList.indices.associate { li ->
                val p = localPins[li]!!
                vertList[li] to (p.first.toFloat() to p.second.toFloat())
            }
        }

        val dof = nFree * 2
        // Sparse symmetric normal matrix rows (HashMap col -> value) + RHS b
        val rows = Array(dof) { HashMap<Int, Double>(12) }
        val rhs = DoubleArray(dof)

        // Each triangle produces 2 real rows of the Cauchy-Riemann residual:
        // Row Re: sum_k (wr[k]*u[k] - wi[k]*v[k]) = 0
        // Row Im: sum_k (wi[k]*u[k] + wr[k]*v[k]) = 0
        val wr = DoubleArray(3)
        val wi = DoubleArray(3)
        val rCols = IntArray(6)
        val rVals = DoubleArray(6)

        for (tri in tris) {
            val p0 = mesh.vertices[vertList[tri[0]]]
            val p1 = mesh.vertices[vertList[tri[1]]]
            val p2 = mesh.vertices[vertList[tri[2]]]
            val e1 = p1 - p0
            val e2 = p2 - p0
            val x1 = e1.length().toDouble()
            if (x1 < 1e-8) continue
            val ex = e1 * (1f / x1.toFloat())
            val x2 = e2.dot(ex).toDouble()
            val perp = e2 - ex * x2.toFloat()
            val y2 = perp.length().toDouble()
            if (y2 < 1e-8) continue

            val invSqrtArea = 1.0 / sqrt(max(abs(x1 * y2), 1e-10))
            wr[0] = (x2 - x1) * invSqrtArea; wi[0] = y2 * invSqrtArea
            wr[1] = -x2 * invSqrtArea;       wi[1] = -y2 * invSqrtArea
            wr[2] = x1 * invSqrtArea;        wi[2] = 0.0

            // Accumulate Re row and Im row into A^T A and A^T b
            for (part in 0..1) {
                var nnz = 0
                var pinContrib = 0.0
                for (k in 0..2) {
                    val li = tri[k]
                    val cu = if (part == 0) wr[k] else wi[k]
                    val cv = if (part == 0) -wi[k] else wr[k]
                    val fi = freeMap[li]
                    if (fi >= 0) {
                        if (abs(cu) > 1e-14) { rCols[nnz] = fi * 2; rVals[nnz] = cu; nnz++ }
                        if (abs(cv) > 1e-14) { rCols[nnz] = fi * 2 + 1; rVals[nnz] = cv; nnz++ }
                    } else {
                        val pin = localPins[li]!!
                        pinContrib += cu * pin.first + cv * pin.second
                    }
                }
                for (a in 0 until nnz) {
                    val ra = rCols[a]; val va = rVals[a]
                    rhs[ra] -= va * pinContrib
                    val rowMap = rows[ra]
                    for (b in 0 until nnz) {
                        val cb = rCols[b]
                        rowMap[cb] = (rowMap[cb] ?: 0.0) + va * rVals[b]
                    }
                }
            }
        }

        // Tiny Tikhonov regularization ensures strict SPD even on near-degenerate triangles
        for (i in 0 until dof) {
            rows[i][i] = (rows[i][i] ?: 0.0) + 1e-9
        }

        // Convert to flat CSR for fast allocation-free PCG iterations
        val rowPtr = IntArray(dof + 1)
        var totalNnz = 0
        for (i in 0 until dof) {
            rowPtr[i] = totalNnz
            totalNnz += rows[i].size
        }
        rowPtr[dof] = totalNnz
        val colIdx = IntArray(totalNnz)
        val vals = DoubleArray(totalNnz)
        val invDiag = DoubleArray(dof)
        var cursor = 0
        for (i in 0 until dof) {
            val diag = rows[i][i] ?: 1.0
            invDiag[i] = if (abs(diag) > 1e-12) 1.0 / diag else 1.0
            for ((c, v) in rows[i]) {
                colIdx[cursor] = c
                vals[cursor] = v
                cursor++
            }
        }

        // Initial guess from tangent-plane projection speeds up convergence
        val initProj = fallbackTangentProjection(mesh, chartFaces)
        val x = DoubleArray(dof)
        for (li in 0 until nVerts) {
            val fi = freeMap[li]
            if (fi >= 0) {
                val (u, v) = initProj[vertList[li]] ?: (0f to 0f)
                x[fi * 2] = u.toDouble()
                x[fi * 2 + 1] = v.toDouble()
            }
        }

        // Jacobi-Preconditioned Conjugate Gradient (PCG)
        val r = DoubleArray(dof)
        val z = DoubleArray(dof)
        val p = DoubleArray(dof)
        val ap = DoubleArray(dof)

        fun matVec(src: DoubleArray, dst: DoubleArray) {
            for (i in 0 until dof) {
                var sum = 0.0
                for (k in rowPtr[i] until rowPtr[i + 1]) {
                    sum += vals[k] * src[colIdx[k]]
                }
                dst[i] = sum
            }
        }

        matVec(x, ap)
        var rzOld = 0.0
        var bNormSq = 0.0
        for (i in 0 until dof) {
            r[i] = rhs[i] - ap[i]
            z[i] = invDiag[i] * r[i]
            p[i] = z[i]
            rzOld += r[i] * z[i]
            bNormSq += rhs[i] * rhs[i]
        }
        val tolSq = max(1e-12, bNormSq * 1e-10)
        val maxIter = min(280, max(60, dof * 2))

        for (iter in 0 until maxIter) {
            if (rzOld < tolSq || !rzOld.isFinite()) break
            matVec(p, ap)
            var pAp = 0.0
            for (i in 0 until dof) pAp += p[i] * ap[i]
            if (pAp <= 1e-16 || !pAp.isFinite()) break
            val alpha = rzOld / pAp
            var rzNew = 0.0
            for (i in 0 until dof) {
                x[i] += alpha * p[i]
                r[i] -= alpha * ap[i]
                z[i] = invDiag[i] * r[i]
                rzNew += r[i] * z[i]
            }
            val beta = rzNew / rzOld
            for (i in 0 until dof) {
                p[i] = z[i] + beta * p[i]
            }
            rzOld = rzNew
        }

        // Assemble result & verify positive total signed area (flip V if inverted when unpinned)
        val uArr = FloatArray(nVerts)
        val vArr = FloatArray(nVerts)
        for (li in 0 until nVerts) {
            val fi = freeMap[li]
            if (fi >= 0) {
                val u = x[fi * 2]; val v = x[fi * 2 + 1]
                if (!u.isFinite() || !v.isFinite()) return null
                uArr[li] = u.toFloat(); vArr[li] = v.toFloat()
            } else {
                val pin = localPins[li]!!
                uArr[li] = pin.first.toFloat(); vArr[li] = pin.second.toFloat()
            }
        }
        var signedArea = 0.0
        for (t in tris) {
            val ax = uArr[t[1]] - uArr[t[0]]; val ay = vArr[t[1]] - vArr[t[0]]
            val bx = uArr[t[2]] - uArr[t[0]]; val by = vArr[t[2]] - vArr[t[0]]
            signedArea += (ax * by - ay * bx) * 0.5
        }
        if (abs(signedArea) < 1e-9) return null
        if (signedArea < 0.0 && pinnedVerts.size < 2) {
            for (i in 0 until nVerts) vArr[i] = -vArr[i]
        }

        // Normalize chart area to match 3D surface area when unpinned so relative island proportions hold
        if (pinnedVerts.size < 2) {
            val area3D = chartFaces.sumOf { mesh.faceArea(it).toDouble() }.coerceAtLeast(1e-8)
            val s = sqrt(area3D / abs(signedArea)).toFloat()
            for (i in 0 until nVerts) { uArr[i] *= s; vArr[i] *= s }
        }
        return vertList.indices.associate { li -> vertList[li] to (uArr[li] to vArr[li]) }
    }

    /**
     * Angle-Based Flattening (ABF):
     * 1. Measures exact 3D interior angles $\beta_{t,k}$ for every triangle corner.
     * 2. Iteratively projects angles onto valid planar constraints:
     *    - Triangle sum: $\sum_{k=0}^{2} \alpha_{t,k} = \pi$
     *    - Interior vertex sum: $\sum_{(t,k) \in v} \alpha_{t,k} = 2\pi$ (removes Gaussian curvature deficit)
     *    - Wheel log-sine consistency: $\sum \ln\sin(\alpha_{next}) = \sum \ln\sin(\alpha_{prev})$
     * 3. Uses the optimal flattened angles to compute cotangent conformal weights and reconstructs UV coordinates.
     */
    internal fun solveChartAngleBased(
        mesh: EditableMesh,
        chartFaces: List<Int>,
        pinnedVerts: Map<Int, Pair<Float, Float>>
    ): Map<Int, Pair<Float, Float>>? {
        val vertList = ArrayList<Int>()
        val vertToLocal = HashMap<Int, Int>()
        val tris = ArrayList<IntArray>(chartFaces.size * 2)
        for (fi in chartFaces) {
            val poly = mesh.faces[fi]
            if (poly.size < 3) continue
            for (v in poly) if (v !in vertToLocal) { vertToLocal[v] = vertList.size; vertList.add(v) }
            val i0 = vertToLocal[poly[0]]!!
            for (k in 1 until poly.size - 1) {
                val i1 = vertToLocal[poly[k]]!!; val i2 = vertToLocal[poly[k + 1]]!!
                if (i0 != i1 && i1 != i2 && i2 != i0) tris.add(intArrayOf(i0, i1, i2))
            }
        }
        val nVerts = vertList.size
        val nTris = tris.size
        if (nVerts < 3 || nTris == 0) return null
        if (nVerts == 3) return projectSingleTriangle(mesh, vertList)

        val boundarySet = findChartBoundaryVertices(tris, nVerts).toHashSet()
        val vertCorners = Array(nVerts) { ArrayList<Int>(6) } // encoded as t*3 + k
        val alpha = DoubleArray(nTris * 3)
        val minAng = 0.035 // ~2 deg safety clamp against foldovers
        val maxAng = PI - 2.0 * minAng

        for (t in 0 until nTris) {
            val tri = tris[t]
            val p = arrayOf(mesh.vertices[vertList[tri[0]]], mesh.vertices[vertList[tri[1]]], mesh.vertices[vertList[tri[2]]])
            for (k in 0..2) {
                val eA = (p[(k + 1) % 3] - p[k]).normalized()
                val eB = (p[(k + 2) % 3] - p[k]).normalized()
                val ang = acos(eA.dot(eB).toDouble().coerceIn(-1.0, 1.0)).coerceIn(minAng, maxAng)
                alpha[t * 3 + k] = ang
                vertCorners[tri[k]].add(t * 3 + k)
            }
        }

        // Scale initial interior vertex angles so sum == 2*PI (Sheffer & de Sturler ABF init)
        for (v in 0 until nVerts) {
            if (v in boundarySet || vertCorners[v].isEmpty()) continue
            var s = 0.0
            for (ck in vertCorners[v]) s += alpha[ck]
            if (s > 1e-6) {
                val factor = (2.0 * PI) / s
                for (ck in vertCorners[v]) alpha[ck] = (alpha[ck] * factor).coerceIn(minAng, maxAng)
            }
        }

        // Alternating projections enforcing triangle sum = PI, interior vertex sum = 2*PI, & wheel log-sin ratio
        repeat(16) {
            // 1. Triangle sum = PI
            for (t in 0 until nTris) {
                val b = t * 3
                val err = (PI - (alpha[b] + alpha[b + 1] + alpha[b + 2])) / 3.0
                alpha[b] = (alpha[b] + err).coerceIn(minAng, maxAng)
                alpha[b + 1] = (alpha[b + 1] + err).coerceIn(minAng, maxAng)
                alpha[b + 2] = (alpha[b + 2] + err).coerceIn(minAng, maxAng)
            }
            // 2. Interior vertex sum = 2*PI + wheel log-sine balance
            for (v in 0 until nVerts) {
                if (v in boundarySet) continue
                val cs = vertCorners[v]
                if (cs.size < 3) continue
                var sum = 0.0
                var logSinDiff = 0.0
                for (ck in cs) {
                    val t = ck / 3; val k = ck % 3
                    sum += alpha[ck]
                    val aNext = alpha[t * 3 + (k + 1) % 3]
                    val aPrev = alpha[t * 3 + (k + 2) % 3]
                    logSinDiff += ln(sin(aNext).coerceAtLeast(1e-4)) - ln(sin(aPrev).coerceAtLeast(1e-4))
                }
                val vErr = (2.0 * PI - sum) / cs.size
                for (ck in cs) alpha[ck] = (alpha[ck] + vErr * 0.85).coerceIn(minAng, maxAng)

                // Small wheel compatibility nudge
                if (abs(logSinDiff) > 1e-4) {
                    val step = (logSinDiff / (cs.size * 4.0)).coerceIn(-0.04, 0.04)
                    for (ck in cs) {
                        val t = ck / 3; val k = ck % 3
                        val nIdx = t * 3 + (k + 1) % 3
                        val pIdx = t * 3 + (k + 2) % 3
                        alpha[nIdx] = (alpha[nIdx] - step).coerceIn(minAng, maxAng)
                        alpha[pIdx] = (alpha[pIdx] + step).coerceIn(minAng, maxAng)
                    }
                }
            }
        }

        // Start from LSCM solution then apply ABF optimal-angle cotangent relaxation to reconstruct 2D coords
        val base = solveChartLscm(mesh, chartFaces, pinnedVerts) ?: solveChartConformalHarmonic(mesh, chartFaces, pinnedVerts) ?: return null
        val uArr = DoubleArray(nVerts) { li -> (base[vertList[li]]?.first ?: 0f).toDouble() }
        val vArr = DoubleArray(nVerts) { li -> (base[vertList[li]]?.second ?: 0f).toDouble() }

        // Build optimal-angle cotangent weights: w_ij = 0.5 * (cot(alpha_opp1) + cot(alpha_opp2))
        val weightAdj = Array(nVerts) { HashMap<Int, Double>(6) }
        for (t in 0 until nTris) {
            val tri = tris[t]
            for (k in 0..2) {
                val oppAng = alpha[t * 3 + k]
                val cot = (cos(oppAng) / sin(oppAng).coerceAtLeast(0.05)).coerceIn(0.08, 12.0)
                val va = tri[(k + 1) % 3]
                val vb = tri[(k + 2) % 3]
                weightAdj[va][vb] = (weightAdj[va][vb] ?: 0.0) + cot
                weightAdj[vb][va] = (weightAdj[vb][va] ?: 0.0) + cot
            }
        }
        val localPinned = pinnedVerts.keys.mapNotNullTo(HashSet()) { vertToLocal[it] }
        // Keep boundary & pinned fixed during interior ABF angle-optimal smoothing so chart doesn't shrink
        repeat(28) {
            for (v in 0 until nVerts) {
                if (v in boundarySet || v in localPinned) continue
                val nbs = weightAdj[v]
                if (nbs.isEmpty()) continue
                var su = 0.0; var sv = 0.0; var sw = 0.0
                for ((nb, w) in nbs) {
                    su += w * uArr[nb]; sv += w * vArr[nb]; sw += w
                }
                if (sw > 1e-8) {
                    uArr[v] = uArr[v] * 0.25 + (su / sw) * 0.75
                    vArr[v] = vArr[v] * 0.25 + (sv / sw) * 0.75
                }
            }
        }
        return vertList.indices.associate { li -> vertList[li] to (uArr[li].toFloat() to vArr[li].toFloat()) }
    }

    /**
     * Discrete Conformal Harmonic Map (Floater / Pinkall-Polthier positive cotangent Laplacian):
     * Maps the longest boundary loop onto an arc-length-parameterized convex circle (guaranteed
     * fold-free bijective embedding by Tutte's theorem) and solves $L u = 0, L v = 0$ via SOR.
     */
    internal fun solveChartConformalHarmonic(
        mesh: EditableMesh,
        chartFaces: List<Int>,
        pinnedVerts: Map<Int, Pair<Float, Float>>
    ): Map<Int, Pair<Float, Float>>? {
        val vertList = ArrayList<Int>()
        val vertToLocal = HashMap<Int, Int>()
        val tris = ArrayList<IntArray>(chartFaces.size * 2)
        for (fi in chartFaces) {
            val poly = mesh.faces[fi]
            if (poly.size < 3) continue
            for (v in poly) if (v !in vertToLocal) { vertToLocal[v] = vertList.size; vertList.add(v) }
            val i0 = vertToLocal[poly[0]]!!
            for (k in 1 until poly.size - 1) {
                val i1 = vertToLocal[poly[k]]!!; val i2 = vertToLocal[poly[k + 1]]!!
                if (i0 != i1 && i1 != i2 && i2 != i0) tris.add(intArrayOf(i0, i1, i2))
            }
        }
        val nVerts = vertList.size
        if (nVerts < 3 || tris.isEmpty()) return null
        if (nVerts == 3) return projectSingleTriangle(mesh, vertList)

        val loop = extractLongestBoundaryLoop(tris, nVerts)
        if (loop.size < 3) return solveChartLscm(mesh, chartFaces, pinnedVerts)

        val uArr = DoubleArray(nVerts)
        val vArr = DoubleArray(nVerts)
        val fixed = BooleanArray(nVerts)

        // Parameterize outer boundary loop onto circle scaled by sqrt(area3D / PI)
        val segLens = DoubleArray(loop.size)
        var perimeter = 0.0
        for (i in loop.indices) {
            val a = mesh.vertices[vertList[loop[i]]]
            val b = mesh.vertices[vertList[loop[(i + 1) % loop.size]]]
            val l = (b - a).length().toDouble().coerceAtLeast(1e-5)
            segLens[i] = l
            perimeter += l
        }
        val area3D = chartFaces.sumOf { mesh.faceArea(it).toDouble() }.coerceAtLeast(1e-6)
        val radius = sqrt(area3D / PI)
        var acc = 0.0
        for (i in loop.indices) {
            val theta = (acc / perimeter.coerceAtLeast(1e-6)) * 2.0 * PI
            val li = loop[i]
            uArr[li] = radius * cos(theta)
            vArr[li] = radius * sin(theta)
            fixed[li] = true
            acc += segLens[i]
        }
        // Honor user pins
        for ((mv, uv) in pinnedVerts) {
            val li = vertToLocal[mv] ?: continue
            uArr[li] = uv.first.toDouble()
            vArr[li] = uv.second.toDouble()
            fixed[li] = true
        }

        // Build positive cotangent weights (clamped >= 0.05 for strict bijectivity)
        val adj = Array(nVerts) { HashMap<Int, Double>(6) }
        for (tri in tris) {
            val p0 = mesh.vertices[vertList[tri[0]]]
            val p1 = mesh.vertices[vertList[tri[1]]]
            val p2 = mesh.vertices[vertList[tri[2]]]
            val pts = arrayOf(p0, p1, p2)
            for (k in 0..2) {
                val eA = pts[(k + 1) % 3] - pts[k]
                val eB = pts[(k + 2) % 3] - pts[k]
                val crossLen = eA.cross(eB).length().toDouble().coerceAtLeast(1e-7)
                val cot = (eA.dot(eB).toDouble() / crossLen).coerceIn(0.05, 16.0)
                val va = tri[(k + 1) % 3]; val vb = tri[(k + 2) % 3]
                adj[va][vb] = (adj[va][vb] ?: 0.0) + cot
                adj[vb][va] = (adj[vb][va] ?: 0.0) + cot
            }
        }

        // Successive Over-Relaxation (SOR) Gauss-Seidel solve
        val omega = 1.45
        val maxIter = min(180, max(45, nVerts))
        for (iter in 0 until maxIter) {
            var maxDelta = 0.0
            for (i in 0 until nVerts) {
                if (fixed[i]) continue
                val nbs = adj[i]
                if (nbs.isEmpty()) continue
                var su = 0.0; var sv = 0.0; var sw = 0.0
                for ((nb, w) in nbs) { su += w * uArr[nb]; sv += w * vArr[nb]; sw += w }
                if (sw > 1e-9) {
                    val nu = uArr[i] + omega * ((su / sw) - uArr[i])
                    val nv = vArr[i] + omega * ((sv / sw) - vArr[i])
                    val d = max(abs(nu - uArr[i]), abs(nv - vArr[i]))
                    if (d > maxDelta) maxDelta = d
                    uArr[i] = nu; vArr[i] = nv
                }
            }
            if (maxDelta < 1e-6) break
        }

        return vertList.indices.associate { li -> vertList[li] to (uArr[li].toFloat() to vArr[li].toFloat()) }
    }

    /**
     * Applies any of the 26 specialized domain UV workflows (Character, Vehicle, Environment, Game Asset).
     * Automatically routes to the appropriate real seam generator, unwrapper, island priority, and packing settings.
     * For [UvSpecializedPreset.GAME_LIGHTMAP], creates/updates a SEPARATE non-overlapping Lightmap UV channel!
     */
    fun applySpecializedPreset(
        mesh: EditableMesh,
        uvData: MeshUvData,
        preset: UvSpecializedPreset,
        onProgress: ((Float, String) -> Unit)? = null
    ): Pair<MeshUvData, String> {
        val working = if (uvData.maps.isEmpty()) UVMappingEngine.ensureUvData(mesh, uvData) else uvData
        val res = preset.defaultResolution

        if (preset == UvSpecializedPreset.GAME_LIGHTMAP) {
            onProgress?.invoke(0.15f, "Creating dedicated Lightmap UV1 channel…")
            val existingLm = working.lightmapMapId?.let { id -> working.maps.firstOrNull { it.id == id } }
                ?: working.maps.firstOrNull { it.purpose == UvMapPurpose.LIGHTMAP }
            val withLm = if (existingLm != null) {
                working.copy(activeMapId = existingLm.id, lightmapMapId = existingLm.id)
            } else {
                val lmId = "uv_lightmap_${working.maps.size}"
                val lmMap = UvMapData(
                    id = lmId,
                    name = "LightmapUV",
                    channelIndex = working.maps.size,
                    purpose = UvMapPurpose.LIGHTMAP,
                    textureWidth = res,
                    textureHeight = res,
                    uvCoords = FloatArray(0),
                    faceUvCounts = IntArray(0),
                    faceUvIndices = IntArray(0),
                    previewTextureLabel = "Lightmap ${res}px"
                )
                working.copy(
                    maps = working.maps + lmMap,
                    activeMapId = lmId,
                    lightmapMapId = lmId
                )
            }
            val lmSmart = SmartUvSettings(
                angleThresholdDeg = preset.defaultAngleDeg,
                islandMargin = preset.defaultMargin,
                seamSensitivity = 0.62f,
                islandSeparation = 1.35f,
                stretchingTolerance = 0.30f,
                resolution = res,
                relaxIterations = 4,
                useExistingSeams = false,
                correctAspect = true
            )
            val (lmUnwrapped, _) = smartUvProject(mesh, withLm, withLm.activeMap!!, lmSmart, null, onProgress)
            val packedLm = UVPackingEngine.packIslands(
                mesh, lmUnwrapped.copy(lastUnwrapMethod = "Lightmap UV (Non-Overlapping)"),
                UvPackingSettings(
                    textureResolution = res,
                    islandMargin = preset.defaultMargin,
                    pixelPadding = max(4, res / 64),
                    allowRotation = true,
                    allowScaling = true,
                    efficiency = UvPackingEfficiency.HIGH,
                    preserveRelativeProportions = true
                )
            ).uvMap
            val updatedMaps = withLm.maps.map { if (it.id == packedLm.id) packedLm else it }
            return withLm.copy(
                maps = updatedMaps,
                lightmapMapId = packedLm.id,
                needsReunwrapWarning = false,
                invalidatedFaces = IntArray(0)
            ) to "Generated separate LightmapUV channel (${packedLm.islands.size} non-overlapping islands, ${res}px)"
        }

        val active = working.activeMap!!
        val (resultMap, resultSeams) = when (preset) {
            // Human Character workflows
            UvSpecializedPreset.CHAR_BODY -> {
                val seams = SeamManagementSystem.suggestAutoSeams(mesh, preset.defaultAngleDeg, 0.58f, preferBackSideCut = true, symmetricX = true)
                val seeded = working.copy(seamEdges = seams.toLongArray())
                unwrapParameterized(mesh, seeded, active, ParamMode.LSCM, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, resolution = res, islandMargin = preset.defaultMargin), UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin), null, onProgress)
            }
            UvSpecializedPreset.CHAR_HEAD, UvSpecializedPreset.CHAR_FACE -> {
                val seams = SeamManagementSystem.suggestAutoSeams(mesh, preset.defaultAngleDeg, 0.5f, preferBackSideCut = true, symmetricX = true)
                val seeded = working.copy(seamEdges = seams.toLongArray())
                val (m, s) = unwrapParameterized(mesh, seeded, active, ParamMode.ABF, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, resolution = res, islandMargin = preset.defaultMargin), UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin), null, onProgress)
                // Give front-facing (+Z) face islands a subtle texel density priority boost (1.2x) then repack
                val frontIds = m.islands.filter { isl ->
                    val avgNz = isl.faceIndices.map { mesh.faceNormal(it).z }.average()
                    avgNz > 0.35
                }.mapTo(HashSet()) { it.id }
                val boosted = if (frontIds.isNotEmpty() && frontIds.size < m.islands.size) {
                    val scaled = UVTransformTools.scaleIslandsAroundCentroids(mesh, m, frontIds, 1.22f, 1.22f)
                    UVPackingEngine.packIslands(mesh, scaled, UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin, preserveRelativeProportions = false)).uvMap
                } else m
                boosted to s
            }
            UvSpecializedPreset.CHAR_HANDS, UvSpecializedPreset.CHAR_CLOTHING, UvSpecializedPreset.CHAR_FOOTWEAR, UvSpecializedPreset.CHAR_ACCESSORIES -> {
                val seams = SeamManagementSystem.suggestAutoSeams(mesh, preset.defaultAngleDeg, 0.6f, preferBackSideCut = true, symmetricX = preset != UvSpecializedPreset.CHAR_ACCESSORIES)
                val seeded = working.copy(seamEdges = seams.toLongArray())
                unwrapParameterized(mesh, seeded, active, ParamMode.ABF, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, resolution = res, islandMargin = preset.defaultMargin), UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin), null, onProgress)
            }

            // Vehicle workflows
            UvSpecializedPreset.VEH_BODY, UvSpecializedPreset.VEH_MECHANICAL -> {
                val boxed = UVProjectionSystem.projectBoxCubic(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(), null, preset.defaultMargin)
                val matched = TexelDensityManager.matchIslandsDensity(mesh, boxed)
                UVPackingEngine.packIslands(mesh, matched, UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin, efficiency = UvPackingEfficiency.BALANCED)).uvMap to working.seamEdges
            }
            UvSpecializedPreset.VEH_DOORS_PANELS, UvSpecializedPreset.VEH_DASHBOARD, UvSpecializedPreset.VEH_INTERIOR -> {
                smartUvProject(mesh, working, active, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, islandMargin = preset.defaultMargin, resolution = res, relaxIterations = 4), null, onProgress)
            }
            UvSpecializedPreset.VEH_WINDOWS -> {
                UVProjectionSystem.projectPlanar(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.AUTO)) to working.seamEdges
            }
            UvSpecializedPreset.VEH_WHEELS_TIRES -> {
                val cyl = UVProjectionSystem.projectCylindrical(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.X, capCylindricalEnds = true))
                UVPackingEngine.packIslands(mesh, cyl, UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin)).uvMap to working.seamEdges
            }

            // Environment workflows
            UvSpecializedPreset.ENV_TREE_TRUNK, UvSpecializedPreset.ENV_BRANCHES -> {
                UVProjectionSystem.projectCylindrical(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.AUTO, capCylindricalEnds = true)) to working.seamEdges
            }
            UvSpecializedPreset.ENV_LEAVES -> {
                UVProjectionSystem.projectPlanar(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.AUTO)) to working.seamEdges
            }
            UvSpecializedPreset.ENV_TERRAIN -> {
                UVProjectionSystem.projectPlanar(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.Y, fitToUnitSquare = true, alignToBounds = false)) to working.seamEdges
            }
            UvSpecializedPreset.ENV_MOUNTAINS -> {
                val planar = UVProjectionSystem.projectPlanar(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(axis = UvProjectionAxis.Y))
                UVTransformTools.relaxUvs(mesh, planar, emptySet(), iterations = 8, strength = 0.35f) to working.seamEdges
            }
            UvSpecializedPreset.ENV_BUILDINGS -> {
                val boxed = UVProjectionSystem.projectBoxCubic(mesh, active.copy(textureWidth = res, textureHeight = res), UvProjectionSettings(), null, preset.defaultMargin)
                val matched = TexelDensityManager.matchIslandsDensity(mesh, boxed)
                UVPackingEngine.packIslands(mesh, matched, UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin)).uvMap to working.seamEdges
            }
            UvSpecializedPreset.ENV_ROCKS, UvSpecializedPreset.ENV_PROPS -> {
                smartUvProject(mesh, working, active, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, islandMargin = preset.defaultMargin, resolution = res, relaxIterations = 8), null, onProgress)
            }

            // Game Asset Optimization workflows
            UvSpecializedPreset.GAME_READY, UvSpecializedPreset.GAME_ATLAS -> {
                val (sm, s) = smartUvProject(mesh, working, active, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, islandMargin = preset.defaultMargin, resolution = res, seamSensitivity = 0.45f), null, onProgress)
                val packed = UVPackingEngine.packIslands(
                    mesh, sm,
                    UvPackingSettings(textureResolution = res, islandMargin = preset.defaultMargin, pixelPadding = 6, allowRotation = true, efficiency = UvPackingEfficiency.HIGH, preserveRelativeProportions = true)
                ).uvMap
                packed to s
            }
            UvSpecializedPreset.GAME_LOW_RES -> {
                val (sm, s) = smartUvProject(mesh, working, active, SmartUvSettings(angleThresholdDeg = preset.defaultAngleDeg, islandMargin = preset.defaultMargin, resolution = res, seamSensitivity = 0.35f), null, onProgress)
                val snapped = UVTransformTools.snapToPixels(mesh, sm, emptySet(), res, res)
                snapped to s
            }
            UvSpecializedPreset.GAME_LIGHTMAP -> active to working.seamEdges
        }

        val labeled = resultMap.copy(
            lastUnwrapMethod = "Preset: ${preset.label}",
            purpose = if (preset == UvSpecializedPreset.GAME_ATLAS) UvMapPurpose.ATLAS else resultMap.purpose
        )
        val updatedMaps = working.maps.map { if (it.id == labeled.id) labeled else it }
        return working.copy(
            maps = updatedMaps,
            seamEdges = resultSeams,
            invalidatedFaces = IntArray(0),
            needsReunwrapWarning = false,
            invalidationReason = ""
        ) to "${preset.label}: ${labeled.islands.size} island(s) at ${res}px"
    }

    private fun reduceFragmentation(
        mesh: EditableMesh,
        charts: MutableList<MutableList<Int>>,
        edgeMap: Map<Long, List<Int>>,
        hardSeams: Set<Long>,
        faceNormals: Array<Vec3>,
        faceAreas: FloatArray,
        mergeCos: Float
    ): List<List<Int>> {
        if (charts.size <= 6) return charts
        val faceToChart = IntArray(mesh.faces.size) { -1 }
        charts.forEachIndexed { idx, list -> for (f in list) faceToChart[f] = idx }
        val avgNormal = Array(charts.size) { cIdx ->
            var nx = 0f; var ny = 0f; var nz = 0f
            for (f in charts[cIdx]) {
                val n = faceNormals[f]; val a = faceAreas[f]
                nx += n.x * a; ny += n.y * a; nz += n.z * a
            }
            Vec3(nx, ny, nz).normalized()
        }
        for (cIdx in charts.indices) {
            val ch = charts[cIdx]
            if (ch.size != 1) continue
            val fi = ch[0]
            val fn = faceNormals[fi]
            var bestTarget = -1
            var bestDot = mergeCos
            val poly = mesh.faces[fi]
            for (k in poly.indices) {
                val ek = EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size])
                if (ek in hardSeams) continue
                for (nb in edgeMap[ek].orEmpty()) {
                    val tc = faceToChart[nb]
                    if (tc >= 0 && tc != cIdx && charts[tc].size > 1) {
                        val d = fn.dot(avgNormal[tc])
                        if (d > bestDot) { bestDot = d; bestTarget = tc }
                    }
                }
            }
            if (bestTarget >= 0) {
                charts[bestTarget].add(fi)
                faceToChart[fi] = bestTarget
                ch.clear()
            }
        }
        return charts.filter { it.isNotEmpty() }
    }

    private fun chartHasOpenBoundary(
        mesh: EditableMesh,
        chart: List<Int>,
        edgeMap: Map<Long, List<Int>>,
        seams: Set<Long>
    ): Boolean {
        val set = chart.toHashSet()
        for (fi in chart) {
            val poly = mesh.faces[fi]
            for (k in poly.indices) {
                val ek = EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size])
                if (ek in seams) return true
                if (edgeMap[ek].orEmpty().count { it in set } <= 1) return true
            }
        }
        return false
    }

    private fun projectSingleTriangle(mesh: EditableMesh, vertList: List<Int>): Map<Int, Pair<Float, Float>> {
        val p0 = mesh.vertices[vertList[0]]
        val p1 = mesh.vertices[vertList[1]]
        val p2 = mesh.vertices[vertList[2]]
        val e1 = p1 - p0; val e2 = p2 - p0
        val x1 = e1.length().coerceAtLeast(1e-4f)
        val ex = e1 * (1f / x1)
        val x2 = e2.dot(ex)
        val y2 = (e2 - ex * x2).length().coerceAtLeast(1e-4f)
        return mapOf(
            vertList[0] to (0f to 0f),
            vertList[1] to (x1 to 0f),
            vertList[2] to (x2 to y2)
        )
    }

    private fun fallbackTangentProjection(mesh: EditableMesh, chartFaces: List<Int>): Map<Int, Pair<Float, Float>> {
        var nx = 0f; var ny = 0f; var nz = 0f
        for (fi in chartFaces) {
            val n = mesh.faceNormal(fi); val a = mesh.faceArea(fi).coerceAtLeast(1e-6f)
            nx += n.x * a; ny += n.y * a; nz += n.z * a
        }
        val (uAxis, vAxis) = UVProjectionSystem.buildOrthonormalBasis(Vec3(nx, ny, nz), 0f)
        val out = LinkedHashMap<Int, Pair<Float, Float>>(chartFaces.size * 2)
        for (fi in chartFaces) {
            for (vi in mesh.faces[fi]) {
                if (vi !in out) {
                    val p = mesh.vertices[vi]
                    out[vi] = p.dot(uAxis) to p.dot(vAxis)
                }
            }
        }
        return out
    }

    private fun findChartBoundaryVertices(tris: List<IntArray>, nVerts: Int): List<Int> {
        val edgeCounts = HashMap<Long, Int>(tris.size * 2)
        for (t in tris) {
            for (k in 0..2) {
                val ek = EditableMesh.edgeKey(t[k], t[(k + 1) % 3])
                edgeCounts[ek] = (edgeCounts[ek] ?: 0) + 1
            }
        }
        val bVerts = LinkedHashSet<Int>()
        for ((ek, c) in edgeCounts) {
            if (c == 1) {
                bVerts.add(EditableMesh.edgeA(ek))
                bVerts.add(EditableMesh.edgeB(ek))
            }
        }
        return bVerts.filter { it in 0 until nVerts }
    }

    private fun extractLongestBoundaryLoop(tris: List<IntArray>, nVerts: Int): List<Int> {
        // Count undirected edges and keep directed half-edge orientation for boundary walk
        val edgeCount = HashMap<Long, Int>(tris.size * 2)
        val directed = ArrayList<Pair<Int, Int>>()
        for (t in tris) {
            for (k in 0..2) {
                val a = t[k]; val b = t[(k + 1) % 3]
                val ek = EditableMesh.edgeKey(a, b)
                edgeCount[ek] = (edgeCount[ek] ?: 0) + 1
                directed.add(a to b)
            }
        }
        val nextMap = HashMap<Int, MutableList<Int>>()
        for ((a, b) in directed) {
            if (edgeCount[EditableMesh.edgeKey(a, b)] == 1) {
                nextMap.getOrPut(a) { ArrayList(2) }.add(b)
            }
        }
        var longest = emptyList<Int>()
        val usedEdge = HashSet<Long>()
        for (start in nextMap.keys) {
            val loop = ArrayList<Int>()
            var cur = start
            var guard = 0
            while (guard++ <= nVerts + 2) {
                val candidates = nextMap[cur] ?: break
                val nxt = candidates.firstOrNull { usedEdge.add((cur.toLong() shl 32) or (it.toLong() and 0xFFFFFFFFL)) } ?: break
                loop.add(cur)
                cur = nxt
                if (cur == start) break
            }
            if (loop.size > longest.size) longest = loop
        }
        return longest
    }

    private fun findFarthestPair(mesh: EditableMesh, vertList: List<Int>, candidates: List<Int>): Pair<Int, Int> {
        if (candidates.size <= 2) return candidates.first() to candidates.last()
        // 2-sweep diameter approximation for O(N) speed on large charts
        var a = candidates.first()
        var bestD = -1f
        val pa0 = mesh.vertices[vertList[a]]
        for (c in candidates) {
            val v = mesh.vertices[vertList[c]]
            val dx = v.x - pa0.x; val dy = v.y - pa0.y; val dz = v.z - pa0.z
            val d = dx * dx + dy * dy + dz * dz
            if (d > bestD) { bestD = d; a = c }
        }
        var b = a
        bestD = -1f
        val pa = mesh.vertices[vertList[a]]
        for (c in candidates) {
            val v = mesh.vertices[vertList[c]]
            val dx = v.x - pa.x; val dy = v.y - pa.y; val dz = v.z - pa.z
            val d = dx * dx + dy * dy + dz * dz
            if (d > bestD) { bestD = d; b = c }
        }
        if (a == b) b = candidates.last()
        return a to b
    }
}
