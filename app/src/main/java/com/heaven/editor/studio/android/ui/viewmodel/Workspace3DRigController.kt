package com.heaven.editor.studio.android.ui.viewmodel

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.rigging.*
import kotlin.math.*

data class BonePickHit(
    val armatureObjectId: String,
    val boneId: String,
    val boneName: String,
    val hitTail: Boolean,
    val screenDistPx: Float
)

object Workspace3DRigController {

    /**
     * Picks the closest visible bone or control handle in screen space.
     * Enforces strict rigging isolation: only queries visible armatures & visible bones.
     */
    fun pickBoneTap(
        scene: Workspace3DDocument,
        ui3D: Workspace3DUiState,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        tapX: Float,
        tapY: Float,
        viewW: Float,
        viewH: Float
    ): BonePickHit? {
        val armatures = scene.objects.filter {
            it.kind == ObjectKind3D.ARMATURE && it.isVisible && it.armatureData != null &&
                (ui3D.isolatedObjectIds.isEmpty() || it.id in ui3D.isolatedObjectIds)
        }
        if (armatures.isEmpty()) return null

        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val armDataMap = armatures.associate { it.id to it.armatureData!! }
        val worldMap = HierarchyTransformResolver.resolveAll(scene.objects)

        var bestHit: BonePickHit? = null
        var bestPx = 42f

        for (armObj in armatures) {
            val armData = armObj.armatureData ?: continue
            val solved = RigRenderPoseRegistry.solvedPosesByArmatureId[armObj.id]
                ?: BoneHierarchySolver.solveArmature(armData, armDataMap, useRestPoseOnly = false)
            val wt = worldMap[armObj.id]
            val modelRel = FloatArray(16)
            if (wt != null) {
                wt.writeRelativeMatrix(modelRel, origin)
            } else {
                Math3D.trsMatrixRelativeInto(
                    modelRel,
                    armObj.transform.locX, armObj.transform.locY, armObj.transform.locZ,
                    origin,
                    armObj.transform.rotX, armObj.transform.rotY, armObj.transform.rotZ,
                    armObj.transform.scaleX, armObj.transform.scaleY, armObj.transform.scaleZ
                )
            }
            val mvp = Math3D.multiply(mats.vp, modelRel)
            val anyIsolated = armData.bones.any { it.isIsolated }

            for (bone in armData.bones) {
                if (!bone.isVisible) continue
                if (anyIsolated && !bone.isIsolated && bone.id != armData.activeBoneId) continue
                val headArm = solved.poseHeads[bone.id] ?: Vec3(bone.headX, bone.headY, bone.headZ)
                val tailArm = solved.poseTails[bone.id] ?: Vec3(bone.tailX, bone.tailY, bone.tailZ)
                val pa = Math3D.projectPoint(headArm, mvp, viewW, viewH) ?: continue
                val pb = Math3D.projectPoint(tailArm, mvp, viewW, viewH) ?: continue

                val distHead = hypot(tapX - pa.first, tapY - pa.second)
                val distTail = hypot(tapX - pb.first, tapY - pb.second)
                val distSeg = distPointToSegment2D(tapX, tapY, pa.first, pa.second, pb.first, pb.second)
                val d = minOf(distHead * 0.85f, distTail * 0.85f, distSeg)
                if (d < bestPx) {
                    bestPx = d
                    bestHit = BonePickHit(
                        armatureObjectId = armObj.id,
                        boneId = bone.id,
                        boneName = bone.name,
                        hitTail = distTail < distHead && distTail < 22f,
                        screenDistPx = d
                    )
                }
            }
        }
        return bestHit
    }

    /**
     * Applies interactive 3D viewport drag to the active bone in Skeleton Edit/Pose or Rigging mode.
     */
    fun applySkeletonOrPoseDrag(
        armObj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        dxPx: Float,
        dyPx: Float,
        viewW: Float,
        viewH: Float,
        ui: Workspace3DUiState
    ): SceneObject3D? {
        val arm = armObj.armatureData ?: return null
        val boneId = arm.activeBoneId ?: return null
        val bone = arm.bones.firstOrNull { it.id == boneId } ?: return null
        if (bone.isLocked) return null

        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val step = (cam.distance * 0.0022).coerceIn(0.001, 15.0).toFloat()
        val deltaWorld = mats.camRight * (dxPx * step) - mats.camUp * (dyPx * step)
        val ax = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) deltaWorld.x else 0f
        val ay = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) deltaWorld.y else 0f
        val az = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) deltaWorld.z else 0f
        val armWorld = BoneHierarchySolver.objectWorldMatrix(armObj, allObjects)
        val invArm = BoneHierarchySolver.invertMatrix4(armWorld)
        val deltaArm = Workspace3DPhase2Controller.transformDirection(invArm, Vec3(ax, ay, az))

        val isEditSubMode = ui.mode == Mode3D.SKELETON && ui.skeletonSubMode == "EDIT"
        val updatedArm = if (isEditSubMode) {
            when (ui.transformTool) {
                TransformTool3D.MOVE -> {
                    val curHead = Vec3(bone.headX, bone.headY, bone.headZ)
                    val curTail = Vec3(bone.tailX, bone.tailY, bone.tailZ)
                    val edited = ManualSkeletonEditor.editBoneHeadTail(
                        armature = arm,
                        boneId = bone.id,
                        newHead = curHead + deltaArm,
                        newTail = curTail + deltaArm,
                        applyMirrorX = arm.mirrorEditX
                    )
                    edited
                }
                TransformTool3D.ROTATE -> {
                    val rotDeg = (dxPx - dyPx) * 0.45f
                    val axis = when (ui.axisConstraint) {
                        AxisConstraint3D.X -> Vec3(1f, 0f, 0f)
                        AxisConstraint3D.Z -> Vec3(0f, 0f, 1f)
                        else -> Vec3(0f, 1f, 0f)
                    }
                    val head = Vec3(bone.headX, bone.headY, bone.headZ)
                    val dir = Vec3(bone.tailX - bone.headX, bone.tailY - bone.headY, bone.tailZ - bone.headZ)
                    val rotMat = Math3D.trsMatrix(
                        0f, 0f, 0f,
                        axis.x * rotDeg, axis.y * rotDeg, axis.z * rotDeg,
                        1f, 1f, 1f
                    )
                    val rotDir = Workspace3DPhase2Controller.transformDirection(rotMat, dir)
                    ManualSkeletonEditor.editBoneHeadTail(
                        armature = arm,
                        boneId = bone.id,
                        newTail = head + rotDir,
                        applyMirrorX = arm.mirrorEditX
                    )
                }
                TransformTool3D.SCALE -> {
                    val factor = (1f + (dxPx - dyPx) * 0.004f).coerceIn(0.5f, 2.0f)
                    val curLen = BoneHierarchySolver.boneLength(bone).coerceAtLeast(0.02f)
                    ManualSkeletonEditor.scaleBoneLength(arm, bone.id, curLen * factor)
                }
                else -> arm
            }
        } else {
            // POSE / RIGGING testing mode (updates non-destructive poseLoc / poseRot)
            val isIkTarget = bone.isControlBone || arm.bones.any { it.ikTargetBoneId == bone.id || it.ikPoleBoneId == bone.id }
            when (ui.transformTool) {
                TransformTool3D.MOVE -> {
                    val updatedBones = arm.bones.map { b ->
                        if (b.id == bone.id) {
                            b.copy(
                                poseLocX = b.poseLocX + deltaArm.x,
                                poseLocY = b.poseLocY + deltaArm.y,
                                poseLocZ = b.poseLocZ + deltaArm.z
                            )
                        } else b
                    }
                    arm.copy(bones = updatedBones, isPoseTesting = true)
                }
                TransformTool3D.ROTATE -> {
                    val dDeg = (dxPx - dyPx) * 0.55f
                    val updatedBones = arm.bones.map { b ->
                        if (b.id == bone.id) {
                            val nextRx = b.poseRotX + if (ui.axisConstraint == AxisConstraint3D.X) dDeg else 0f
                            val nextRy = b.poseRotY + if (ui.axisConstraint == AxisConstraint3D.Y || ui.axisConstraint == AxisConstraint3D.ALL) dDeg else 0f
                            val nextRz = b.poseRotZ + if (ui.axisConstraint == AxisConstraint3D.Z) dDeg else 0f
                            b.copy(
                                poseRotX = if (b.rotationLimits.enabledX) nextRx.coerceIn(b.rotationLimits.minDegX, b.rotationLimits.maxDegX) else nextRx,
                                poseRotY = if (b.rotationLimits.enabledY) nextRy.coerceIn(b.rotationLimits.minDegY, b.rotationLimits.maxDegY) else nextRy,
                                poseRotZ = if (b.rotationLimits.enabledZ) nextRz.coerceIn(b.rotationLimits.minDegZ, b.rotationLimits.maxDegZ) else nextRz
                            )
                        } else b
                    }
                    arm.copy(bones = updatedBones, isPoseTesting = true)
                }
                TransformTool3D.SCALE -> {
                    val f = (1f + (dxPx - dyPx) * 0.004f).coerceIn(0.25f, 3.0f)
                    val updatedBones = arm.bones.map { b ->
                        if (b.id == bone.id) {
                            if (isIkTarget) b else b.copy(
                                poseScaleX = (b.poseScaleX * f).coerceIn(0.1f, 4f),
                                poseScaleY = (b.poseScaleY * f).coerceIn(0.1f, 4f),
                                poseScaleZ = (b.poseScaleZ * f).coerceIn(0.1f, 4f)
                            )
                        } else b
                    }
                    arm.copy(bones = updatedBones, isPoseTesting = true)
                }
                else -> arm
            }
        }
        return armObj.copy(armatureData = updatedArm)
    }

    /**
     * Performs 3D viewport raycast onto selected mesh and paints vertex weights for the active bone.
     */
    fun applyWeightPaintDrag(
        meshObj: SceneObject3D,
        armatureObj: SceneObject3D?,
        allObjects: List<SceneObject3D>,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        pointerX: Float,
        pointerY: Float,
        viewW: Float,
        viewH: Float,
        ui: Workspace3DUiState
    ): SceneObject3D? {
        if (meshObj.kind != ObjectKind3D.MESH) return null
        val binding = meshObj.rigBinding ?: return null
        val activeBoneId = armatureObj?.armatureData?.activeBoneId
            ?: binding.vertexGroups.firstOrNull()?.boneId
            ?: return null
        val bone = armatureObj?.armatureData?.bones?.firstOrNull { it.id == activeBoneId }
        val boneName = bone?.name ?: binding.vertexGroups.firstOrNull { it.boneId == activeBoneId }?.boneName ?: activeBoneId

        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val worldMap = HierarchyTransformResolver.resolveAll(allObjects)
        val wt = worldMap[meshObj.id]
        val modelRel = FloatArray(16)
        if (wt != null) {
            wt.writeRelativeMatrix(modelRel, origin)
        } else {
            Math3D.trsMatrixRelativeInto(
                modelRel,
                meshObj.transform.locX, meshObj.transform.locY, meshObj.transform.locZ,
                origin,
                meshObj.transform.rotX, meshObj.transform.rotY, meshObj.transform.rotZ,
                meshObj.transform.scaleX, meshObj.transform.scaleY, meshObj.transform.scaleZ
            )
        }
        val invModel = Workspace3DPhase2Controller.invert4x4(modelRel) ?: return null
        val (rayOrigRel, rayDirRel) = Workspace3DPhase2Controller.screenRayRel(mats, pointerX, pointerY, viewW, viewH)
        val rayOrigLocal = Workspace3DPhase2Controller.transformPoint(invModel, rayOrigRel)
        val rayDirLocal = Workspace3DPhase2Controller.transformDirection(invModel, rayDirRel).normalized()

        val editable = EditableMesh.fromSceneObject(meshObj)
        val triHit = SculptEngine.raycastLocal(editable, rayOrigLocal, rayDirLocal)
            ?: return null

        val meshWorld = BoneHierarchySolver.objectWorldMatrix(meshObj, allObjects)
        val hitWorld = Workspace3DPhase2Controller.transformPoint(meshWorld, triHit.hitPosLocal)
        val restBufs = SkinningAndWeightEngine.captureRestMeshBuffers(meshObj)

        val updatedBinding = SkinningAndWeightEngine.paintBrushStroke(
            binding = binding,
            vertices = restBufs.vertices,
            triangleIndices = restBufs.triangleIndices,
            meshWorldMatrix = meshWorld,
            brushCenterWorld = hitWorld,
            brushRadius = ui.weightPaintRadius,
            boneId = activeBoneId,
            boneName = boneName,
            tool = ui.weightPaintTool,
            strength = ui.weightPaintValue,
            mirrorX = ui.mirrorX,
            armature = armatureObj?.armatureData
        )
        return meshObj.copy(rigBinding = updatedBinding)
    }

    private fun distPointToSegment2D(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val vx = x2 - x1
        val vy = y2 - y1
        val lenSq = vx * vx + vy * vy
        if (lenSq < 1e-4f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * vx + (py - y1) * vy) / lenSq).coerceIn(0f, 1f)
        val cx = x1 + vx * t
        val cy = y1 + vy * t
        return hypot(px - cx, py - cy)
    }

    /**
     * Unprojects a viewport tap onto the camera plane passing through the active bone tail (or mesh hit point)
     * and creates a new connected child bone (or root bone if armature is empty) ending at that point.
     */
    fun placeOrExtendBoneAtTap(
        armObj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        tapX: Float,
        tapY: Float,
        viewW: Float,
        viewH: Float
    ): SceneObject3D {
        val arm = armObj.armatureData ?: ArmatureData(profile = SkeletonProfile.CUSTOM)
        val activeBone = arm.bones.firstOrNull { it.id == arm.activeBoneId }
        val armWorld = BoneHierarchySolver.objectWorldMatrix(armObj, allObjects)
        val invArm = BoneHierarchySolver.invertMatrix4(armWorld)
        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val (rayOrigRel, rayDirRel) = Workspace3DPhase2Controller.screenRayRel(mats, tapX, tapY, viewW, viewH)

        // Raycast visible scene meshes first if snapBonesToSurface or mesh surface is struck; else intersect plane through active tail/target
        var hitWorldRel: Vec3? = null
        var bestT = Float.POSITIVE_INFINITY
        for (mObj in allObjects) {
            if (mObj.kind != ObjectKind3D.MESH || !mObj.isVisible) continue
            val mWorld = BoneHierarchySolver.objectWorldMatrix(mObj, allObjects)
            val invM = BoneHierarchySolver.invertMatrix4(mWorld)
            val mRayOrig = Workspace3DPhase2Controller.transformPoint(invM, rayOrigRel)
            val mRayDir = Workspace3DPhase2Controller.transformDirection(invM, rayDirRel).normalized()
            val editable = EditableMesh.fromSceneObject(mObj)
            val hit = SculptEngine.raycastLocal(editable, mRayOrig, mRayDir)
            if (hit != null && hit.distance < bestT) {
                bestT = hit.distance
                hitWorldRel = Workspace3DPhase2Controller.transformPoint(mWorld, hit.hitPosLocal)
            }
        }

        val targetArmPt: Vec3 = if (hitWorldRel != null) {
            Workspace3DPhase2Controller.transformPoint(invArm, hitWorldRel)
        } else {
            val planePointArm = if (activeBone != null) {
                Vec3(activeBone.tailX, activeBone.tailY, activeBone.tailZ)
            } else {
                Vec3(0f, 0f, 0f)
            }
            val planePointWorld = BoneHierarchySolver.transformPoint(armWorld, planePointArm.x, planePointArm.y, planePointArm.z)
            val normal = mats.camForward.normalized()
            val denom = normal.dot(rayDirRel)
            val tHit = if (abs(denom) > 1e-4f) {
                ((planePointWorld - rayOrigRel).dot(normal) / denom).coerceIn(0.1f, 500f)
            } else {
                cam.distance.toFloat().coerceIn(0.5f, 50f)
            }
            val worldPt = rayOrigRel + rayDirRel * tHit
            Workspace3DPhase2Controller.transformPoint(invArm, worldPt)
        }

        val headPt = if (activeBone != null) {
            Vec3(activeBone.tailX, activeBone.tailY, activeBone.tailZ)
        } else {
            targetArmPt - Vec3(0f, 0.35f, 0f)
        }
        val safeTail = if ((targetArmPt - headPt).length() < 0.04f) headPt + Vec3(0f, 0.35f, 0f) else targetArmPt
        val updatedArm = ManualSkeletonEditor.addBone(
            armature = arm,
            parentId = activeBone?.id,
            head = headPt,
            tail = safeTail,
            connectedToParent = activeBone != null
        )
        return armObj.copy(armatureData = updatedArm)
    }
}
