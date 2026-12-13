package com.heaven.editor.studio.android.ui.viewmodel

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import com.heaven.editor.studio.android.engine3d.uv.UVMeshIntegration
import java.util.UUID
import kotlin.math.*

data class ViewportMatrices(
    val view: FloatArray,
    val proj: FloatArray,
    val vp: FloatArray,
    val invVp: FloatArray?,
    val eyeRel: Vec3,
    val camRight: Vec3,
    val camUp: Vec3,
    val camForward: Vec3
)

sealed class ViewportTapOutcome {
    data class SelectedObject(val objectId: String) : ViewportTapOutcome()
    data class SelectedCurvePoint(val pointIndex: Int) : ViewportTapOutcome()
    data class SelectedMeshElements(val selection: MeshSelectionSet) : ViewportTapOutcome()
    data object None : ViewportTapOutcome()
}

data class EditToolOutcome(
    val updatedObject: SceneObject3D,
    val spawnedObject: SceneObject3D? = null,
    val nextSelection: MeshSelectionSet,
    val statusMessage: String
)

object Workspace3DPhase2Controller {

    fun buildViewportMatrices(
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        viewW: Float,
        viewH: Float
    ): ViewportMatrices {
        val eyeWorld = Math3D.cameraEyeD(cam.targetX, cam.targetY, cam.targetZ, cam.yawDeg, cam.pitchDeg, cam.distance)
        val eyeRel = (eyeWorld - origin).toVec3()
        val targetRel = (Vec3d(cam.targetX, cam.targetY, cam.targetZ) - origin).toVec3()
        val view = Math3D.lookAt(eyeRel, targetRel, Vec3(0f, 1f, 0f))
        val aspect = (viewW / viewH.coerceAtLeast(1f)).coerceAtLeast(0.1f)
        val (nearP, farP) = Math3D.computeDynamicNearFar(cam.distance, maxRenderDist.coerceAtLeast(15_000.0))
        val proj = if (cam.projection == ProjectionMode.PERSPECTIVE) {
            Math3D.perspective(cam.fovDeg, aspect, nearP, farP)
        } else {
            val h = cam.orthoScale.toFloat()
            Math3D.ortho(h * aspect, h, nearP, farP)
        }
        val vp = Math3D.multiply(proj, view)
        val invVp = invert4x4(vp)

        val yawRad = Math.toRadians(cam.yawDeg.toDouble())
        val pitchRad = Math.toRadians(cam.pitchDeg.toDouble())
        val camRight = Vec3(cos(yawRad).toFloat(), 0f, -sin(yawRad).toFloat()).normalized()
        val camForward = (targetRel - eyeRel).normalized()
        val camUp = camRight.cross(camForward).normalized().let {
            // Ensure up generally points +Y
            val upAlt = Vec3(
                (-sin(yawRad) * sin(pitchRad)).toFloat(),
                cos(pitchRad).toFloat(),
                (-cos(yawRad) * sin(pitchRad)).toFloat()
            ).normalized()
            if (upAlt.length() > 0.1f) upAlt else Vec3(0f, 1f, 0f)
        }
        return ViewportMatrices(view, proj, vp, invVp, eyeRel, camRight, camUp, camForward)
    }

    fun screenRayRel(mats: ViewportMatrices, sx: Float, sy: Float, viewW: Float, viewH: Float): Pair<Vec3, Vec3> {
        val inv = mats.invVp ?: return mats.eyeRel to mats.camForward
        val ndcX = (2f * sx / viewW.coerceAtLeast(1f)) - 1f
        val ndcY = 1f - (2f * sy / viewH.coerceAtLeast(1f))
        val nearPt = unprojectPoint(inv, ndcX, ndcY, -1f)
        val farPt = unprojectPoint(inv, ndcX, ndcY, 1f)
        if (nearPt != null && farPt != null) {
            val dir = (farPt - nearPt).normalized()
            return nearPt to dir
        }
        return mats.eyeRel to mats.camForward
    }

    fun pickViewportTap(
        scene: Workspace3DDocument,
        ui3D: Workspace3DUiState,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        tapX: Float,
        tapY: Float,
        viewW: Float,
        viewH: Float
    ): ViewportTapOutcome {
        val mats = buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val worldMap = HierarchyTransformResolver.resolveAll(scene.objects)
        val visibleObjs = scene.objects.filter { obj ->
            obj.isVisible && (ui3D.isolatedObjectIds.isEmpty() || obj.id in ui3D.isolatedObjectIds)
        }

        // If in EDIT or UV_EDIT mode with an active object selected, try component or curve-point picking first
        if (ui3D.mode == Mode3D.EDIT || ui3D.mode == Mode3D.UV_EDIT) {
            val activeId = ui3D.selectedObjectIds.firstOrNull()
            val activeObj = visibleObjs.firstOrNull { it.id == activeId }
            if (activeObj != null) {
                val wt = worldMap[activeObj.id]
                val modelRel = FloatArray(16)
                if (wt != null) {
                    wt.writeRelativeMatrix(modelRel, origin)
                } else {
                    Math3D.trsMatrixRelativeInto(
                        modelRel,
                        activeObj.transform.locX, activeObj.transform.locY, activeObj.transform.locZ,
                        origin,
                        activeObj.transform.rotX, activeObj.transform.rotY, activeObj.transform.rotZ,
                        activeObj.transform.scaleX, activeObj.transform.scaleY, activeObj.transform.scaleZ
                    )
                }
                val mvp = Math3D.multiply(mats.vp, modelRel)

                if (activeObj.kind == ObjectKind3D.CURVE && activeObj.curveData != null) {
                    var bestPt = -1
                    var bestPx = 48f
                    activeObj.curveData.points.forEachIndexed { idx, pt ->
                        val sc = Math3D.projectPoint(Vec3(pt.x, pt.y, pt.z), mvp, viewW, viewH) ?: return@forEachIndexed
                        val d = hypot(sc.first - tapX, sc.second - tapY)
                        if (d < bestPx) {
                            bestPx = d
                            bestPt = idx
                        }
                    }
                    if (bestPt >= 0) return ViewportTapOutcome.SelectedCurvePoint(bestPt)
                } else if (activeObj.kind == ObjectKind3D.MESH) {
                    val mesh = EditableMesh.fromSceneObject(activeObj)
                    val invModel = invert4x4(modelRel)
                    val (rayOrigRel, rayDirRel) = screenRayRel(mats, tapX, tapY, viewW, viewH)
                    val rayOrigLocal = if (invModel != null) transformPoint(invModel, rayOrigRel) else rayOrigRel
                    val rayDirLocal = if (invModel != null) transformDirection(invModel, rayDirRel).normalized() else rayDirRel
                    val hit = MeshSelectionEngine.pickElement(
                        mesh = mesh,
                        mode = ui3D.editSelectionMode,
                        rayOriginLocal = rayOrigLocal,
                        rayDirLocal = rayDirLocal,
                        mvp = mvp,
                        tapX = tapX,
                        tapY = tapY,
                        viewW = viewW,
                        viewH = viewH
                    )
                    if (hit != null && !hit.isEmpty()) {
                        return ViewportTapOutcome.SelectedMeshElements(hit)
                    }
                }
            }
        }

        // Object picking via exact triangle raycast first, then screen-radius fallback
        val (rayOrigRel, rayDirRel) = screenRayRel(mats, tapX, tapY, viewW, viewH)
        var bestRayId: String? = null
        var bestRayT = Float.MAX_VALUE
        var bestScreenId: String? = null
        var bestScreenScore = Double.MAX_VALUE

        for (obj in visibleObjs) {
            val wt = worldMap[obj.id]
            val modelRel = FloatArray(16)
            if (wt != null) {
                wt.writeRelativeMatrix(modelRel, origin)
            } else {
                Math3D.trsMatrixRelativeInto(
                    modelRel,
                    obj.transform.locX, obj.transform.locY, obj.transform.locZ,
                    origin,
                    obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
                    obj.transform.scaleX, obj.transform.scaleY, obj.transform.scaleZ
                )
            }

            if (obj.kind == ObjectKind3D.MESH || obj.kind == ObjectKind3D.CURVE) {
                val invModel = invert4x4(modelRel)
                if (invModel != null) {
                    val oL = transformPoint(invModel, rayOrigRel)
                    val dL = transformDirection(invModel, rayDirRel).normalized()
                    val mesh = EditableMesh.fromSceneObject(obj, 16)
                    for (fi in mesh.faces.indices) {
                        val poly = mesh.faces[fi]
                        if (poly.size < 3) continue
                        val v0 = mesh.vertices[poly[0]]
                        for (k in 1 until poly.size - 1) {
                            val tLocal = MeshSelectionEngine.rayTriangleIntersect(oL, dL, v0, mesh.vertices[poly[k]], mesh.vertices[poly[k + 1]])
                            if (tLocal != null && tLocal > 0f) {
                                val worldHit = transformPoint(modelRel, oL + dL * tLocal)
                                val dist = (worldHit - rayOrigRel).length()
                                if (dist < bestRayT) {
                                    bestRayT = dist
                                    bestRayId = obj.id
                                }
                            }
                        }
                    }
                }
            }

            val worldPos = if (wt != null) Vec3d(wt.worldX, wt.worldY, wt.worldZ)
            else Vec3d(obj.transform.locX, obj.transform.locY, obj.transform.locZ)
            val relCenter = (worldPos - origin).toVec3()
            val screen = Math3D.projectPoint(relCenter, mats.vp, viewW, viewH) ?: continue
            val radius = PrimitiveMeshGenerator.estimateBoundingRadius(obj)
            val distCam = (relCenter - mats.eyeRel).length().toDouble().coerceAtLeast(0.1)
            val projectedPxRadius = ((radius / distCam) * viewH * 0.6).coerceIn(52.0, 260.0)
            val dx = (screen.first - tapX).toDouble()
            val dy = (screen.second - tapY).toDouble()
            val pxDist = sqrt(dx * dx + dy * dy)
            if (pxDist <= projectedPxRadius) {
                val score = pxDist + distCam * 0.001
                if (score < bestScreenScore) {
                    bestScreenScore = score
                    bestScreenId = obj.id
                }
            }
        }

        val winner = bestRayId ?: bestScreenId
        return if (winner != null) ViewportTapOutcome.SelectedObject(winner) else ViewportTapOutcome.None
    }

    fun boxSelectInEditMode(
        scene: Workspace3DDocument,
        ui3D: Workspace3DUiState,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        viewW: Float,
        viewH: Float
    ): MeshSelectionSet {
        val activeObj = scene.objects.firstOrNull { it.id in ui3D.selectedObjectIds && it.kind == ObjectKind3D.MESH }
            ?: return MeshSelectionSet()
        val mats = buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val wt = HierarchyTransformResolver.resolveAll(scene.objects)[activeObj.id]
        val modelRel = FloatArray(16)
        if (wt != null) {
            wt.writeRelativeMatrix(modelRel, origin)
        } else {
            Math3D.trsMatrixRelativeInto(
                modelRel,
                activeObj.transform.locX, activeObj.transform.locY, activeObj.transform.locZ,
                origin,
                activeObj.transform.rotX, activeObj.transform.rotY, activeObj.transform.rotZ,
                activeObj.transform.scaleX, activeObj.transform.scaleY, activeObj.transform.scaleZ
            )
        }
        val mvp = Math3D.multiply(mats.vp, modelRel)
        val mesh = EditableMesh.fromSceneObject(activeObj)
        return MeshSelectionEngine.boxSelect(mesh, ui3D.editSelectionMode, mvp, viewW, viewH, minX, minY, maxX, maxY)
    }

    fun buildModelRelMatrix(obj: SceneObject3D, allObjects: List<SceneObject3D>, origin: Vec3d): FloatArray {
        val wt = HierarchyTransformResolver.resolveAll(allObjects)[obj.id]
        val modelRel = FloatArray(16)
        if (wt != null) {
            wt.writeRelativeMatrix(modelRel, origin)
        } else {
            Math3D.trsMatrixRelativeInto(
                modelRel,
                obj.transform.locX, obj.transform.locY, obj.transform.locZ,
                origin,
                obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
                obj.transform.scaleX, obj.transform.scaleY, obj.transform.scaleZ
            )
        }
        return modelRel
    }

    fun applySculptDrag(
        obj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        dxPx: Float,
        dyPx: Float,
        ptrX: Float,
        ptrY: Float,
        viewW: Float,
        viewH: Float,
        ui3D: Workspace3DUiState
    ): SceneObject3D? {
        if (obj.kind != ObjectKind3D.MESH || obj.isLocked) return null
        val mats = buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val modelRel = buildModelRelMatrix(obj, allObjects, origin)
        val invModel = invert4x4(modelRel) ?: return null
        val (rayOrigRel, rayDirRel) = screenRayRel(mats, ptrX, ptrY, viewW, viewH)
        val rayOrigLocal = transformPoint(invModel, rayOrigRel)
        val rayDirLocal = transformDirection(invModel, rayDirRel).normalized()

        val mesh = EditableMesh.fromSceneObject(obj)
        if (mesh.vertices.isEmpty()) return null
        val hit = SculptEngine.raycastLocal(mesh, rayOrigLocal, rayDirLocal) ?: run {
            // Closest vertex fallback if user starts stroke slightly near mesh silhouette
            val mvp = Math3D.multiply(mats.vp, modelRel)
            var bestV = -1
            var bestD = 90f
            for (i in mesh.vertices.indices) {
                val sc = Math3D.projectPoint(mesh.vertices[i], mvp, viewW, viewH) ?: continue
                val d = hypot(sc.first - ptrX, sc.second - ptrY)
                if (d < bestD) { bestD = d; bestV = i }
            }
            if (bestV >= 0) SculptHit(0, mesh.vertices[bestV], mesh.normals.getOrElse(bestV) { Vec3(0f, 1f, 0f) }, 1f)
            else return null
        }

        val worldScale = (cam.distance * 0.0028).toFloat().coerceIn(0.002f, 0.25f)
        val deltaWorld = mats.camRight * (dxPx * worldScale) - mats.camUp * (dyPx * worldScale)
        val deltaLocal = transformDirection(invModel, deltaWorld)

        val sculpted = SculptEngine.applyBrushStroke(
            mesh = mesh,
            hitPosLocal = hit.hitPosLocal,
            hitNormalLocal = hit.hitNormalLocal,
            strokeDeltaLocal = deltaLocal,
            brush = ui3D.activeSculptBrush,
            radius = ui3D.sculptBrushSize,
            strength = ui3D.sculptBrushStrength,
            falloff = ui3D.sculptFalloff,
            symX = ui3D.sculptSymmetryX,
            symY = ui3D.sculptSymmetryY,
            symZ = ui3D.sculptSymmetryZ,
            dyntopo = ui3D.sculptDyntopo,
            dyntopoDetail = ui3D.sculptDyntopoDetail
        )
        val syncedUv = UVMeshIntegration.syncAfterEdit(mesh, sculpted, obj.uvData, "Sculpt ${ui3D.activeSculptBrush.label}")
        val customBase = sculpted.toCustomMeshData(
            meshId = obj.customMesh?.meshId ?: "sculpt_${obj.id}",
            summaryOverride = "Sculpted (${sculpted.vertices.size}v / ${sculpted.faces.size}f)"
        )
        val custom = syncedUv?.activeMap?.let { customBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(sculpted, it)) } ?: customBase
        return obj.copy(customMesh = custom, uvData = syncedUv)
    }

    fun applyEditDrag(
        obj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        dxPx: Float,
        dyPx: Float,
        viewW: Float,
        viewH: Float,
        ui3D: Workspace3DUiState
    ): SceneObject3D? {
        if (obj.kind != ObjectKind3D.MESH || obj.isLocked) return null
        val mats = buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val modelRel = buildModelRelMatrix(obj, allObjects, origin)
        val invModel = invert4x4(modelRel) ?: return null
        val mesh = EditableMesh.fromSceneObject(obj)
        val selSet = MeshSelectionSet(ui3D.selectedVertices, ui3D.selectedEdges, ui3D.selectedFaces)
        val verts = selSet.resolvedVertices(mesh, ui3D.editSelectionMode)
        if (verts.isEmpty()) return null

        val worldStep = (cam.distance * 0.0024).toFloat().coerceIn(0.002f, 2f)
        val deltaWorld = mats.camRight * (dxPx * worldStep) - mats.camUp * (dyPx * worldStep)
        val deltaLocal = transformDirection(invModel, deltaWorld)
        val modified = MeshEditingEngine.transformVertices(
            mesh = mesh,
            selectedVerts = verts,
            tool = ui3D.transformTool,
            dx = deltaLocal.x,
            dy = deltaLocal.y,
            dz = deltaLocal.z,
            axisConstraint = ui3D.axisConstraint,
            proportional = ui3D.proportionalEditing,
            proportionalRadius = ui3D.proportionalRadius,
            symmetryX = ui3D.mirrorX,
            symmetryY = ui3D.mirrorY,
            symmetryZ = ui3D.mirrorZ
        )
        val syncedUv = UVMeshIntegration.syncAfterEdit(mesh, modified, obj.uvData, "Transform Vertices")
        val customBase = modified.toCustomMeshData(
            meshId = obj.customMesh?.meshId ?: "edit_${obj.id}",
            summaryOverride = "Edited (${modified.vertices.size}v / ${modified.faces.size}f)"
        )
        val custom = syncedUv?.activeMap?.let { customBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(modified, it)) } ?: customBase
        return obj.copy(customMesh = custom, uvData = syncedUv)
    }

    fun applyEditToolToObject(
        obj: SceneObject3D,
        tool: EditTool3D,
        ui3D: Workspace3DUiState
    ): EditToolOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val canRunWithoutFaces = tool in setOf(
            EditTool3D.ADD_VERTEX,
            EditTool3D.ADD_EDGE_FACE,
            EditTool3D.FILL,
            EditTool3D.GRID_FILL,
            EditTool3D.CONNECT,
            EditTool3D.EXTRUDE,
            EditTool3D.DELETE_COMPONENTS,
            EditTool3D.MIRROR_EDIT,
            EditTool3D.PUSH_PULL,
            EditTool3D.RANDOMIZE,
            EditTool3D.WELD,
            EditTool3D.MERGE,
            EditTool3D.CLEANUP
        )
        if ((mesh.vertices.isEmpty() && tool != EditTool3D.ADD_VERTEX) || (mesh.faces.isEmpty() && !canRunWithoutFaces)) {
            return EditToolOutcome(obj, null, MeshSelectionSet(), "Object has no editable geometry")
        }
        val sel = MeshSelectionSet(ui3D.selectedVertices, ui3D.selectedEdges, ui3D.selectedFaces)
        val amt = ui3D.editAmount
        val segs = ui3D.editSegments.coerceIn(1, 6)

        val fallbackFaces = sel.resolvedFaces(mesh, ui3D.editSelectionMode).ifEmpty {
            if (mesh.faces.isEmpty()) emptySet() else setOf(0)
        }
        val fallbackEdges = sel.resolvedEdges(mesh, ui3D.editSelectionMode).ifEmpty {
            val all = mesh.uniqueEdges()
            if (all.isNotEmpty()) setOf(all.first()) else emptySet()
        }
        val fallbackVerts = sel.resolvedVertices(mesh, ui3D.editSelectionMode).ifEmpty {
            mesh.faces.firstOrNull()?.toSet() ?: mesh.vertices.indices.take(3).toSet()
        }

        var spawnedObj: SceneObject3D? = null
        var nextSel = sel
        var msg = "${tool.label} applied"

        val resultMesh: EditableMesh = when (tool) {
            EditTool3D.ADD_VERTEX -> {
                val base = if (sel.vertices.isNotEmpty()) {
                    val vList = sel.vertices.filter { it in mesh.vertices.indices }
                    if (vList.isNotEmpty()) {
                        val c = vList.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + mesh.vertices[v] } * (1f / vList.size)
                        c + Vec3(amt.takeIf { abs(it) > 0.02f } ?: 0.45f, 0f, 0f)
                    } else Vec3(0f, 0f, 0f)
                } else if (mesh.vertices.isEmpty()) {
                    Vec3(0f, 0f, 0f)
                } else {
                    mesh.centerOfBounds() + Vec3(amt.takeIf { abs(it) > 0.02f } ?: 0.5f, 0.2f, 0f)
                }
                val (m, vIdx) = MeshEditingEngine.addVertex(mesh, base)
                nextSel = MeshSelectionSet(vertices = setOf(vIdx))
                msg = "Added vertex #$vIdx"
                m
            }
            EditTool3D.ADD_EDGE_FACE -> {
                val selectedVerts = sel.resolvedVertices(mesh, ui3D.editSelectionMode)
                val targetVerts = if (selectedVerts.isNotEmpty()) selectedVerts else fallbackVerts
                val (m, selOut, status) = MeshEditingEngine.addEdgeOrFace(mesh, targetVerts)
                nextSel = selOut
                msg = status
                m
            }
            EditTool3D.EXTRUDE -> {
                when (ui3D.editSelectionMode) {
                    EditSelectionMode.EDGE -> {
                        val (m, ne) = MeshEditingEngine.extrudeEdges(mesh, fallbackEdges, Vec3(0f, amt, 0f))
                        nextSel = MeshSelectionSet(edges = ne)
                        m
                    }
                    EditSelectionMode.VERTEX -> {
                        val (m, nv) = MeshEditingEngine.extrudeVertices(mesh, fallbackVerts, Vec3(0f, amt, 0f))
                        nextSel = MeshSelectionSet(vertices = nv)
                        m
                    }
                    EditSelectionMode.FACE -> {
                        val (m, nf) = MeshEditingEngine.extrudeFaces(mesh, fallbackFaces, amount = amt, individual = false)
                        nextSel = MeshSelectionSet(faces = nf)
                        m
                    }
                }
            }
            EditTool3D.EXTRUDE_INDIVIDUAL -> {
                val (m, nf) = MeshEditingEngine.extrudeFaces(mesh, fallbackFaces, amount = amt, individual = true)
                nextSel = MeshSelectionSet(faces = nf)
                m
            }
            EditTool3D.INSET -> {
                val (m, nf) = MeshEditingEngine.insetFaces(mesh, fallbackFaces, thickness = amt.coerceIn(0.05f, 0.7f), individual = false)
                nextSel = MeshSelectionSet(faces = nf)
                m
            }
            EditTool3D.INSET_INDIVIDUAL -> {
                val (m, nf) = MeshEditingEngine.insetFaces(mesh, fallbackFaces, thickness = amt.coerceIn(0.05f, 0.7f), individual = true)
                nextSel = MeshSelectionSet(faces = nf)
                m
            }
            EditTool3D.BEVEL -> {
                if (ui3D.editSelectionMode == EditSelectionMode.VERTEX) {
                    MeshEditingEngine.bevelVertices(mesh, fallbackVerts, width = amt.coerceIn(0.03f, 0.4f))
                } else {
                    MeshEditingEngine.bevelEdges(
                        mesh,
                        fallbackEdges,
                        width = amt.coerceIn(0.03f, 0.4f),
                        segments = ui3D.editSegments.coerceIn(1, 8),
                        profile = ui3D.bevelProfile
                    )
                }
            }
            EditTool3D.SUBDIVIDE -> {
                if (sel.faces.isNotEmpty() && sel.faces.size < mesh.faces.size) {
                    MeshEditingEngine.subdivideSimple(mesh, levels = 1, targetFaces = sel.faces)
                } else {
                    MeshEditingEngine.subdivideCatmullClark(mesh, levels = 1)
                }
            }
            EditTool3D.UNSUBDIVIDE -> MeshTopologyEngine.unsubdivide(mesh, iterations = 1)
            EditTool3D.LOOP_CUT -> {
                val seedEdge = fallbackEdges.firstOrNull() ?: mesh.uniqueEdges().firstOrNull()
                if (seedEdge != null) {
                    val (m, loopEdges) = MeshTopologyEngine.loopCut(mesh, seedEdge, cuts = segs.coerceIn(1, 4))
                    nextSel = MeshSelectionSet(edges = loopEdges)
                    m
                } else mesh
            }
            EditTool3D.KNIFE -> {
                val center = mesh.centerOfBounds()
                val n = axisVec(ui3D.axisConstraint)
                MeshTopologyEngine.knifeCutPlane(mesh, center, n)
            }
            EditTool3D.BISECT -> {
                val center = mesh.centerOfBounds()
                val n = axisVec(ui3D.axisConstraint)
                MeshTopologyEngine.bisectPlane(mesh, center, n, clearOuter = true, fillCap = true)
            }
            EditTool3D.CONNECT -> {
                val activeSel = if (sel.isEmpty()) MeshSelectionSet(vertices = fallbackVerts, edges = fallbackEdges, faces = fallbackFaces) else sel
                MeshTopologyEngine.connectSelection(mesh, activeSel, ui3D.editSelectionMode)
            }
            EditTool3D.BRIDGE -> {
                if (ui3D.editSelectionMode == EditSelectionMode.VERTEX && sel.vertices.size >= 4) {
                    val verts = sel.vertices.toList()
                    val half = verts.size / 2
                    MeshTopologyEngine.bridgeVertexSets(mesh, verts.take(half), verts.drop(half))
                } else {
                    val edges = fallbackEdges.toList()
                    val half = (edges.size / 2).coerceAtLeast(1)
                    val loopA = edges.take(half).toSet()
                    val loopB = if (edges.size >= 2) edges.drop(half).toSet() else mesh.uniqueEdges().takeLast(half).toSet()
                    MeshTopologyEngine.bridgeEdgeLoops(mesh, loopA, loopB)
                }
            }
            EditTool3D.FILL -> {
                if (ui3D.editSelectionMode == EditSelectionMode.VERTEX && sel.vertices.size >= 3) {
                    MeshTopologyEngine.fillFromVertices(mesh, sel.vertices)
                } else {
                    MeshTopologyEngine.fillHole(mesh, fallbackEdges)
                }
            }
            EditTool3D.GRID_FILL -> {
                if (ui3D.editSelectionMode == EditSelectionMode.VERTEX && sel.vertices.size >= 3) {
                    MeshTopologyEngine.gridFillFromVertices(mesh, sel.vertices)
                } else {
                    MeshTopologyEngine.gridFill(mesh, fallbackEdges)
                }
            }
            EditTool3D.POKE -> MeshTopologyEngine.pokeFaces(mesh, fallbackFaces, offset = amt * 0.25f)
            EditTool3D.SPIN -> MeshTopologyEngine.spin(mesh, fallbackFaces, axis = axisVec(ui3D.axisConstraint), steps = 8, angleDeg = 360f)
            EditTool3D.SCREW -> MeshTopologyEngine.screw(mesh, fallbackFaces, axis = axisVec(ui3D.axisConstraint), steps = 10, angleDeg = 360f, screwOffset = 1.2f)
            EditTool3D.EDGE_SLIDE -> MeshTopologyEngine.edgeSlide(mesh, fallbackEdges, factor = amt.coerceIn(-0.4f, 0.4f))
            EditTool3D.VERTEX_SLIDE -> MeshTopologyEngine.vertexSlide(mesh, fallbackVerts, factor = amt.coerceIn(-0.4f, 0.4f))
            EditTool3D.FACE_SLIDE -> MeshTopologyEngine.faceSlide(mesh, fallbackFaces, factor = amt.coerceIn(-0.4f, 0.4f))
            EditTool3D.EDGE_OFFSET -> MeshTopologyEngine.edgeOffset(mesh, fallbackEdges, amount = amt * 0.35f)
            EditTool3D.DUPLICATE_GEOMETRY -> {
                val (m, nf) = MeshEditingEngine.duplicateGeometry(mesh, fallbackFaces, offset = Vec3(0.45f, 0f, 0f))
                nextSel = MeshSelectionSet(faces = nf)
                m
            }
            EditTool3D.MIRROR_EDIT -> MeshEditingEngine.mirrorGeometry(mesh, axis = ui3D.axisConstraint.label.takeIf { it in setOf("X", "Y", "Z") } ?: "X")
            EditTool3D.SHEAR -> MeshEditingEngine.shearGeometry(mesh, fallbackVerts, amount = amt, axis = ui3D.axisConstraint.label)
            EditTool3D.SHRINK_FATTEN -> MeshEditingEngine.shrinkFatten(mesh, fallbackVerts, distance = amt * 0.35f)
            EditTool3D.PUSH_PULL -> MeshEditingEngine.pushPull(mesh, fallbackVerts, distance = amt * 0.35f)
            EditTool3D.MERGE -> {
                nextSel = MeshSelectionSet()
                MeshEditingEngine.mergeVertices(mesh, fallbackVerts, MergeMode.CENTER)
            }
            EditTool3D.WELD -> {
                val (m, count) = MeshEditingEngine.weldByDistance(mesh, threshold = 0.04f, targetVerts = if (sel.vertices.size >= 2) sel.vertices else null)
                msg = "Welded $count duplicate vertices"
                nextSel = MeshSelectionSet()
                m
            }
            EditTool3D.DISSOLVE -> {
                nextSel = MeshSelectionSet()
                when (ui3D.editSelectionMode) {
                    EditSelectionMode.EDGE -> MeshTopologyEngine.dissolveEdges(mesh, fallbackEdges)
                    EditSelectionMode.VERTEX -> MeshTopologyEngine.dissolveVertices(mesh, fallbackVerts)
                    EditSelectionMode.FACE -> MeshTopologyEngine.dissolveFaces(mesh, fallbackFaces)
                }
            }
            EditTool3D.EDGE_CREASE -> MeshTopologyEngine.setEdgeCrease(mesh, fallbackEdges, weight = 0.85f)
            EditTool3D.VERTEX_CREASE -> MeshTopologyEngine.setVertexCrease(mesh, fallbackVerts, weight = 0.85f)
            EditTool3D.TRIANGULATE -> MeshTopologyEngine.triangulate(mesh, if (sel.faces.isNotEmpty()) sel.faces else null)
            EditTool3D.QUADRANGULATE -> MeshTopologyEngine.quadrangulate(mesh)
            EditTool3D.RECALCULATE_NORMALS -> MeshTopologyEngine.recalculateNormalsConsistent(mesh)
            EditTool3D.FLIP_NORMALS -> MeshTopologyEngine.flipNormals(mesh, if (sel.faces.isNotEmpty()) sel.faces else null)
            EditTool3D.SMOOTH -> MeshEditingEngine.smoothGeometry(mesh, if (sel.vertices.isNotEmpty()) fallbackVerts else null, factor = 0.45f, iterations = 2)
            EditTool3D.RANDOMIZE -> MeshEditingEngine.randomizeVertices(mesh, if (sel.vertices.isNotEmpty() || sel.edges.isNotEmpty() || sel.faces.isNotEmpty()) fallbackVerts else null, amount = amt, seed = mesh.vertices.size + segs)
            EditTool3D.FLATTEN -> MeshEditingEngine.flattenGeometry(mesh, fallbackVerts, strength = 1.0f)
            EditTool3D.DECIMATE -> RetopologyEngine.decimateEdgeCollapse(mesh, targetRatio = 0.65f)
            EditTool3D.REMESH -> RetopologyEngine.voxelRemesh(mesh, resolution = 16)
            EditTool3D.RETOPOLOGY -> RetopologyEngine.retopologizeQuadGrid(mesh, targetResolution = 16)
            EditTool3D.CLEANUP -> MeshTopologyEngine.cleanupMesh(mesh, weldThreshold = 0.002f)
            EditTool3D.SPLIT -> {
                val (m, splitFaces) = MeshEditingEngine.splitSelection(mesh, sel.takeUnless { it.isEmpty() } ?: MeshSelectionSet(faces = fallbackFaces), ui3D.editSelectionMode)
                nextSel = MeshSelectionSet(faces = splitFaces)
                msg = "Split ${splitFaces.size} face(s) into island"
                m
            }
            EditTool3D.SEPARATE -> {
                val (remain, separated) = MeshEditingEngine.separateBySelection(mesh, sel, ui3D.editSelectionMode)
                if (separated.faces.isNotEmpty()) {
                    val sepUv = UVMeshIntegration.extractUvDataForSeparated(mesh, separated, obj.uvData)
                    val sepCustomBase = separated.toCustomMeshData("sep_${UUID.randomUUID().toString().take(6)}")
                    val sepCustom = sepUv?.activeMap?.let { sepCustomBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(separated, it)) } ?: sepCustomBase
                    spawnedObj = obj.copy(
                        id = "obj_${UUID.randomUUID().toString().take(8)}",
                        name = "${obj.name} Separated",
                        primitiveType = null,
                        customMesh = sepCustom,
                        modifiers = emptyList(),
                        uvData = sepUv
                    )
                }
                nextSel = MeshSelectionSet()
                remain
            }
            EditTool3D.DELETE_COMPONENTS -> {
                nextSel = MeshSelectionSet()
                MeshEditingEngine.deleteSelected(mesh, sel, ui3D.editSelectionMode)
            }
        }

        val syncedUv = UVMeshIntegration.syncAfterEdit(mesh, resultMesh, obj.uvData, tool.label)
        val updatedCustomBase = resultMesh.toCustomMeshData(
            meshId = obj.customMesh?.meshId ?: "mesh_${obj.id}",
            summaryOverride = "${tool.label} (${resultMesh.vertices.size}v / ${resultMesh.faces.size}f)"
        )
        val updatedCustom = syncedUv?.activeMap?.let {
            updatedCustomBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(resultMesh, it))
        } ?: updatedCustomBase
        return EditToolOutcome(
            updatedObject = obj.copy(
                primitiveType = null,
                customMesh = updatedCustom,
                vertexOffsetScale = 0f,
                taperFactor = 0f,
                extraSubdivisions = 0,
                uvData = syncedUv
            ),
            spawnedObject = spawnedObj,
            nextSelection = nextSel,
            statusMessage = "$msg · ${resultMesh.vertices.size}v / ${resultMesh.faces.size}f"
        )
    }

    fun executeBoolean(
        primary: SceneObject3D,
        target: SceneObject3D,
        allObjects: List<SceneObject3D>,
        op: BooleanOperation
    ): SceneObject3D {
        val meshA = EditableMesh.fromSceneObject(primary)
        val meshB = EditableMesh.fromSceneObject(target)
        val originZero = Vec3d(0.0, 0.0, 0.0)
        val worldMap = HierarchyTransformResolver.resolveAll(allObjects)
        val mA = FloatArray(16)
        val mB = FloatArray(16)
        worldMap[primary.id]?.writeRelativeMatrix(mA, originZero) ?: Math3D.trsMatrixRelativeInto(
            mA, primary.transform.locX, primary.transform.locY, primary.transform.locZ, originZero,
            primary.transform.rotX, primary.transform.rotY, primary.transform.rotZ,
            primary.transform.scaleX, primary.transform.scaleY, primary.transform.scaleZ
        )
        worldMap[target.id]?.writeRelativeMatrix(mB, originZero) ?: Math3D.trsMatrixRelativeInto(
            mB, target.transform.locX, target.transform.locY, target.transform.locZ, originZero,
            target.transform.rotX, target.transform.rotY, target.transform.rotZ,
            target.transform.scaleX, target.transform.scaleY, target.transform.scaleZ
        )
        val invA = invert4x4(mA)
        val relMat = if (invA != null) Math3D.multiply(invA, mB) else Math3D.identity()
        val transformedB = meshB.copy()
        for (i in transformedB.vertices.indices) {
            transformedB.vertices[i] = transformPoint(relMat, transformedB.vertices[i])
        }
        transformedB.recomputeNormals()
        val result = BooleanEngine.execute(meshA, transformedB, op)
        val syncedUv = UVMeshIntegration.syncAfterEdit(meshA, result, primary.uvData, "Boolean ${op.label}")
        val customBase = result.toCustomMeshData(
            meshId = "bool_${primary.id}",
            summaryOverride = "Boolean ${op.label} (${result.vertices.size}v)"
        )
        val custom = syncedUv?.activeMap?.let { customBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(result, it)) } ?: customBase
        return primary.copy(primitiveType = null, customMesh = custom, uvData = syncedUv)
    }

    private fun axisVec(axis: AxisConstraint3D): Vec3 = when (axis) {
        AxisConstraint3D.X -> Vec3(1f, 0f, 0f)
        AxisConstraint3D.Z -> Vec3(0f, 0f, 1f)
        else -> Vec3(0f, 1f, 0f)
    }

    fun transformPoint(m: FloatArray, p: Vec3): Vec3 {
        val x = m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12]
        val y = m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13]
        val z = m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]
        val w = m[3] * p.x + m[7] * p.y + m[11] * p.z + m[15]
        return if (abs(w) > 1e-6f && abs(w - 1f) > 1e-5f) Vec3(x / w, y / w, z / w) else Vec3(x, y, z)
    }

    fun transformDirection(m: FloatArray, d: Vec3): Vec3 = Vec3(
        m[0] * d.x + m[4] * d.y + m[8] * d.z,
        m[1] * d.x + m[5] * d.y + m[9] * d.z,
        m[2] * d.x + m[6] * d.y + m[10] * d.z
    )

    private fun unprojectPoint(invVp: FloatArray, ndcX: Float, ndcY: Float, ndcZ: Float): Vec3? {
        val x = invVp[0] * ndcX + invVp[4] * ndcY + invVp[8] * ndcZ + invVp[12]
        val y = invVp[1] * ndcX + invVp[5] * ndcY + invVp[9] * ndcZ + invVp[13]
        val z = invVp[2] * ndcX + invVp[6] * ndcY + invVp[10] * ndcZ + invVp[14]
        val w = invVp[3] * ndcX + invVp[7] * ndcY + invVp[11] * ndcZ + invVp[15]
        if (abs(w) < 1e-7f) return null
        return Vec3(x / w, y / w, z / w)
    }

    fun invert4x4(m: FloatArray): FloatArray? {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-10f) return null
        det = 1f / det
        for (i in 0..15) inv[i] *= det
        return inv
    }
}
