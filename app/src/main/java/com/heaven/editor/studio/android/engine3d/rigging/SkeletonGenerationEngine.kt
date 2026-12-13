package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object SkeletonTemplateCatalog {

    val builtInTemplates: List<SkeletonTemplate> by lazy {
        SkeletonProfile.entries.map { profile ->
            val dummyAnalysis = defaultAnalysisForProfile(profile)
            val generated = SkeletonGenerationEngine.generateFromAnalysis(
                analysis = dummyAnalysis,
                profile = profile,
                includeFacialBones = true,
                includeFingers = true,
                includeTwistBones = true,
                includeIkControls = true
            )
            SkeletonTemplate(
                id = "tpl_builtin_${profile.name.lowercase()}",
                name = "${profile.label} Standard",
                profile = profile,
                description = profile.description,
                isBuiltIn = true,
                bones = generated.bones
            )
        }
    }

    fun fitTemplateToAnalysis(template: SkeletonTemplate, analysis: MeshAnalysisResult, idPrefix: String = "bone"): ArmatureData {
        if (template.bones.isEmpty()) {
            return ArmatureData(profile = template.profile)
        }
        var tMinX = Float.POSITIVE_INFINITY; var tMinY = Float.POSITIVE_INFINITY; var tMinZ = Float.POSITIVE_INFINITY
        var tMaxX = Float.NEGATIVE_INFINITY; var tMaxY = Float.NEGATIVE_INFINITY; var tMaxZ = Float.NEGATIVE_INFINITY
        for (b in template.bones) {
            tMinX = min(tMinX, min(b.headX, b.tailX)); tMaxX = max(tMaxX, max(b.headX, b.tailX))
            tMinY = min(tMinY, min(b.headY, b.tailY)); tMaxY = max(tMaxY, max(b.headY, b.tailY))
            tMinZ = min(tMinZ, min(b.headZ, b.tailZ)); tMaxZ = max(tMaxZ, max(b.headZ, b.tailZ))
        }
        val tSizeX = (tMaxX - tMinX).coerceAtLeast(0.1f)
        val tSizeY = (tMaxY - tMinY).coerceAtLeast(0.1f)
        val tSizeZ = (tMaxZ - tMinZ).coerceAtLeast(0.1f)
        val tCenterX = (tMinX + tMaxX) * 0.5f
        val tCenterZ = (tMinZ + tMaxZ) * 0.5f

        val sx = (analysis.sizeX / tSizeX).coerceIn(0.2f, 20f)
        val sy = (analysis.sizeY / tSizeY).coerceIn(0.2f, 20f)
        val sz = (analysis.sizeZ / tSizeZ).coerceIn(0.2f, 20f)
        val uniformS = sy

        val idMap = template.bones.associate { it.id to "${idPrefix}_${it.name.lowercase().replace('.', '_').replace(' ', '_')}" }
        val scaledBones = template.bones.map { b ->
            fun mapPos(x: Float, y: Float, z: Float): Vec3 = Vec3(
                analysis.center.x + (x - tCenterX) * sx.coerceIn(uniformS * 0.55f, uniformS * 1.6f),
                analysis.boundsMin.y + (y - tMinY) * sy,
                analysis.center.z + (z - tCenterZ) * sz.coerceIn(uniformS * 0.55f, uniformS * 1.6f)
            )
            val h = mapPos(b.headX, b.headY, b.headZ)
            val t = mapPos(b.tailX, b.tailY, b.tailZ)
            b.copy(
                id = idMap[b.id] ?: b.id,
                parentId = b.parentId?.let { idMap[it] },
                ikTargetBoneId = b.ikTargetBoneId?.let { idMap[it] },
                ikPoleBoneId = b.ikPoleBoneId?.let { idMap[it] },
                mirrorBoneId = b.mirrorBoneId?.let { idMap[it] },
                headX = h.x, headY = h.y, headZ = h.z,
                tailX = t.x, tailY = t.y, tailZ = t.z,
                envelopeRadius = (b.envelopeRadius * uniformS).coerceAtLeast(0.02f),
                constraints = b.constraints.map { c ->
                    c.copy(
                        targetBoneId = c.targetBoneId?.let { idMap[it] },
                        poleBoneId = c.poleBoneId?.let { idMap[it] }
                    )
                }
            )
        }
        return ArmatureData(
            profile = template.profile,
            bones = scaledBones,
            activeBoneId = scaledBones.firstOrNull()?.id,
            targetMeshIds = analysis.targetObjectIds
        )
    }

    private fun defaultAnalysisForProfile(profile: SkeletonProfile): MeshAnalysisResult {
        val (minV, maxV) = when (profile) {
            SkeletonProfile.QUADRUPED -> Vec3(-0.45f, 0f, -1.0f) to Vec3(0.45f, 1.15f, 1.0f)
            SkeletonProfile.CREATURE -> Vec3(-1.4f, 0f, -1.1f) to Vec3(1.4f, 1.6f, 1.1f)
            SkeletonProfile.MECHANICAL -> Vec3(-1.05f, 0f, -2.3f) to Vec3(1.05f, 1.25f, 2.3f)
            SkeletonProfile.STYLIZED -> Vec3(-0.6f, 0f, -0.35f) to Vec3(0.6f, 1.65f, 0.35f)
            else -> Vec3(-0.65f, 0f, -0.25f) to Vec3(0.65f, 1.92f, 0.25f)
        }
        return MeshAnalysisResult(
            targetObjectIds = emptyList(),
            rootObjectId = "",
            isMultiPartAssembly = false,
            boundsMin = minV,
            boundsMax = maxV,
            center = Vec3((minV.x + maxV.x) * 0.5f, (minV.y + maxV.y) * 0.5f, (minV.z + maxV.z) * 0.5f),
            sizeX = maxV.x - minV.x,
            sizeY = maxV.y - minV.y,
            sizeZ = maxV.z - minV.z,
            totalVertices = 1000,
            symmetryScore = 1.0f,
            suspectedProfile = profile,
            detectedLandmarks = listOf("Template Standard Proportions"),
            uncertainRegions = emptyList(),
            sliceStats = emptyList(),
            worldPointsSampled = emptyList(),
            wheelPartCenters = emptyMap(),
            partNamesByObjectId = emptyMap()
        )
    }
}

object SkeletonGenerationEngine {

    fun generateAutomaticSkeleton(
        selectedObject: SceneObject3D,
        allObjects: List<SceneObject3D>,
        requestedProfile: SkeletonProfile? = null,
        includeFacialBones: Boolean = true,
        includeFingers: Boolean = true,
        includeTwistBones: Boolean = true,
        includeIkControls: Boolean = true
    ): Pair<ArmatureData, MeshAnalysisResult> {
        val parts = SkeletonAnalysisEngine.collectTargetParts(selectedObject, allObjects)
        val rootWorld = BoneHierarchySolver.objectWorldMatrix(selectedObject, allObjects)
        val rootOrigin = Vec3(rootWorld[12], rootWorld[13], rootWorld[14])
        val analysis = SkeletonAnalysisEngine.analyzeTarget(parts, allObjects, armatureOrigin = rootOrigin)
        val profile = requestedProfile ?: analysis.suspectedProfile
        val armature = generateFromAnalysis(
            analysis = analysis,
            profile = profile,
            includeFacialBones = includeFacialBones,
            includeFingers = includeFingers,
            includeTwistBones = includeTwistBones,
            includeIkControls = includeIkControls
        )
        return armature to analysis
    }

    fun generateFromAnalysis(
        analysis: MeshAnalysisResult,
        profile: SkeletonProfile,
        includeFacialBones: Boolean = true,
        includeFingers: Boolean = true,
        includeTwistBones: Boolean = true,
        includeIkControls: Boolean = true
    ): ArmatureData {
        val bones = when (profile) {
            SkeletonProfile.HUMAN -> buildHumanBones(analysis, false, false, includeFacialBones, includeFingers, includeTwistBones, includeIkControls)
            SkeletonProfile.HUMANOID -> buildHumanBones(analysis, true, false, false, includeFingers, false, includeIkControls)
            SkeletonProfile.STYLIZED -> buildHumanBones(analysis, false, true, includeFacialBones, includeFingers, includeTwistBones, includeIkControls)
            SkeletonProfile.QUADRUPED -> buildQuadrupedBones(analysis, includeIkControls)
            SkeletonProfile.CREATURE -> buildCreatureBones(analysis, includeIkControls)
            SkeletonProfile.MECHANICAL -> buildMechanicalBones(analysis)
            SkeletonProfile.CUSTOM -> buildCustomStarterBones(analysis)
        }

        val withMirrors = linkSymmetricMirrors(bones)
        val rawArmature = ArmatureData(
            profile = profile,
            bones = withMirrors,
            activeBoneId = withMirrors.firstOrNull()?.id,
            selectedBoneIds = setOfNotNull(withMirrors.firstOrNull()?.id),
            targetMeshIds = analysis.targetObjectIds
        )
        val report = validateAndScoreGeneratedSkeleton(rawArmature, analysis)
        return rawArmature.copy(generationReport = report)
    }

    private fun buildHumanBones(
        a: MeshAnalysisResult,
        gameHumanoidNames: Boolean,
        stylized: Boolean,
        includeFace: Boolean,
        includeFingers: Boolean,
        includeTwist: Boolean,
        includeIk: Boolean
    ): List<Bone3D> {
        val out = mutableListOf<Bone3D>()
        val minY = a.boundsMin.y
        val h = a.sizeY.coerceAtLeast(0.5f)
        val cx = a.center.x
        val cz = a.center.z
        val w = a.sizeX.coerceAtLeast(0.3f)
        val shoulderHalf = (w * 0.25f).coerceIn(h * 0.10f, h * 0.22f)
        val hipHalf = (w * 0.11f).coerceIn(h * 0.055f, h * 0.11f)
        val armReach = (w * 0.26f).coerceIn(h * 0.14f, h * 0.36f)
        val headFactor = if (stylized) 0.78f else 0.85f

        fun yAt(frac: Float) = minY + h * frac
        fun add(b: Bone3D): Bone3D { out += b; return b }
        fun nm(std: String, hum: String) = if (gameHumanoidNames) hum else std

        val root = add(Bone3D(
            id = "b_root", name = nm("root", "Root"), parentId = null, connectedToParent = false,
            headX = cx, headY = minY, headZ = cz, tailX = cx, tailY = yAt(0.08f), tailZ = cz + h * 0.08f,
            isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.CIRCLE,
            controlSize = h * 0.22f, colorArgb = 0xFFFACC15L, collection = "Main Bones"
        ))
        val pelvis = add(Bone3D(
            id = "b_pelvis", name = nm("pelvis", "Hips"), parentId = root.id, connectedToParent = false,
            headX = cx, headY = yAt(0.49f), headZ = cz, tailX = cx, tailY = yAt(0.57f), tailZ = cz,
            envelopeRadius = h * 0.13f, collection = "Main Bones", controlShape = ControlShapeType.BOX, controlSize = h * 0.11f
        ))
        val spine1 = add(Bone3D(
            id = "b_spine_01", name = nm("spine_01", "Spine"), parentId = pelvis.id, connectedToParent = true,
            headX = cx, headY = yAt(0.57f), headZ = cz, tailX = cx, tailY = yAt(0.66f), tailZ = cz,
            envelopeRadius = h * 0.12f, bendySegments = if (stylized) 3 else 1, collection = "Main Bones"
        ))
        val chest = add(Bone3D(
            id = "b_chest", name = nm("chest", "Chest"), parentId = spine1.id, connectedToParent = true,
            headX = cx, headY = yAt(0.66f), headZ = cz, tailX = cx, tailY = yAt(0.78f), tailZ = cz,
            envelopeRadius = h * 0.14f, bendySegments = if (stylized) 2 else 1, collection = "Main Bones"
        ))
        val neck = add(Bone3D(
            id = "b_neck", name = nm("neck", "Neck"), parentId = chest.id, connectedToParent = true,
            headX = cx, headY = yAt(0.78f), headZ = cz, tailX = cx, tailY = yAt(headFactor), tailZ = cz,
            envelopeRadius = h * 0.07f, collection = "Main Bones",
            rotationLimits = BoneRotationLimits(true, true, true, -45f, 45f, -55f, 55f, -40f, 40f)
        ))
        val head = add(Bone3D(
            id = "b_head", name = nm("head", "Head"), parentId = neck.id, connectedToParent = true,
            headX = cx, headY = yAt(headFactor), headZ = cz, tailX = cx, tailY = yAt(0.99f), tailZ = cz,
            envelopeRadius = h * 0.12f, collection = "Main Bones",
            rotationLimits = BoneRotationLimits(true, true, true, -55f, 55f, -75f, 75f, -45f, 45f)
        ))

        if (includeFace) {
            add(Bone3D(
                id = "b_jaw", name = "jaw", parentId = head.id, connectedToParent = false,
                headX = cx, headY = yAt(headFactor + 0.02f), headZ = cz + h * 0.02f,
                tailX = cx, tailY = yAt(headFactor + 0.005f), tailZ = cz + h * 0.085f,
                envelopeRadius = h * 0.045f, collection = "Face",
                rotationLimits = BoneRotationLimits(true, true, true, -5f, 42f, -12f, 12f, -8f, 8f)
            ))
            for ((side, tag) in listOf(1f to "L", -1f to "R")) {
                add(Bone3D(
                    id = "b_eye_$tag", name = "eye.$tag", parentId = head.id, connectedToParent = false,
                    headX = cx + side * h * 0.03f, headY = yAt(headFactor + 0.06f), headZ = cz + h * 0.06f,
                    tailX = cx + side * h * 0.03f, tailY = yAt(headFactor + 0.06f), tailZ = cz + h * 0.11f,
                    envelopeRadius = h * 0.025f, collection = "Face",
                    rotationLimits = BoneRotationLimits(true, true, true, -28f, 28f, -35f, 35f, -10f, 10f)
                ))
            }
        }

        // Arms & Hands & Fingers
        val armsExtended = w > h * 0.52f
        for ((side, tag) in listOf(1f to "L", -1f to "R")) {
            val sideHum = if (tag == "L") "Left" else "Right"
            val shHead = Vec3(cx + side * h * 0.04f, yAt(0.755f), cz)
            val shTail = Vec3(cx + side * shoulderHalf, yAt(0.76f), cz)
            val elbowPos = if (armsExtended) {
                Vec3(shTail.x + side * armReach * 0.55f, yAt(0.74f), cz - h * 0.01f)
            } else {
                Vec3(shTail.x + side * h * 0.06f, yAt(0.62f), cz - h * 0.015f)
            }
            val wristPos = if (armsExtended) {
                Vec3(elbowPos.x + side * armReach * 0.50f, yAt(0.72f), cz + h * 0.01f)
            } else {
                Vec3(elbowPos.x + side * h * 0.045f, yAt(0.495f), cz + h * 0.02f)
            }
            val handTip = if (armsExtended) {
                Vec3(wristPos.x + side * h * 0.065f, wristPos.y, wristPos.z)
            } else {
                Vec3(wristPos.x + side * h * 0.015f, wristPos.y - h * 0.065f, wristPos.z)
            }

            val clav = add(Bone3D(
                id = "b_clavicle_$tag", name = if (gameHumanoidNames) "${sideHum}Shoulder" else "clavicle.$tag",
                parentId = chest.id, connectedToParent = false,
                headX = shHead.x, headY = shHead.y, headZ = shHead.z,
                tailX = shTail.x, tailY = shTail.y, tailZ = shTail.z,
                envelopeRadius = h * 0.065f, collection = "Main Bones"
            ))
            val upperArm = add(Bone3D(
                id = "b_upper_arm_$tag", name = if (gameHumanoidNames) "${sideHum}UpperArm" else "upper_arm.$tag",
                parentId = clav.id, connectedToParent = true,
                headX = shTail.x, headY = shTail.y, headZ = shTail.z,
                tailX = elbowPos.x, tailY = elbowPos.y, tailZ = elbowPos.z,
                envelopeRadius = h * 0.065f, collection = "Main Bones",
                rotationLimits = BoneRotationLimits(true, true, true, -145f, 145f, -95f, 95f, -135f, 135f)
            ))
            val forearm = add(Bone3D(
                id = "b_forearm_$tag", name = if (gameHumanoidNames) "${sideHum}LowerArm" else "forearm.$tag",
                parentId = upperArm.id, connectedToParent = true,
                headX = elbowPos.x, headY = elbowPos.y, headZ = elbowPos.z,
                tailX = wristPos.x, tailY = wristPos.y, tailZ = wristPos.z,
                envelopeRadius = h * 0.052f, collection = "Main Bones",
                rotationLimits = BoneRotationLimits(true, true, true, -145f, 15f, -90f, 90f, -20f, 20f)
            ))
            if (includeTwist) {
                val midX = (elbowPos.x + wristPos.x) * 0.5f
                val midY = (elbowPos.y + wristPos.y) * 0.5f
                val midZ = (elbowPos.z + wristPos.z) * 0.5f
                add(Bone3D(
                    id = "b_forearm_twist_$tag", name = "forearm_twist.$tag",
                    parentId = forearm.id, connectedToParent = false,
                    headX = midX, headY = midY, headZ = midZ,
                    tailX = wristPos.x, tailY = wristPos.y, tailZ = wristPos.z,
                    envelopeRadius = h * 0.045f, isTwistBone = true, twistFactor = 0.5f,
                    collection = "Twist & Helper",
                    constraints = listOf(
                        BoneConstraint3D("c_twist_$tag", BoneConstraintType.COPY_ROTATION, targetBoneId = forearm.id, influence = 0.5f)
                    )
                ))
            }
            val hand = add(Bone3D(
                id = "b_hand_$tag", name = if (gameHumanoidNames) "${sideHum}Hand" else "hand.$tag",
                parentId = forearm.id, connectedToParent = true,
                headX = wristPos.x, headY = wristPos.y, headZ = wristPos.z,
                tailX = handTip.x, tailY = handTip.y, tailZ = handTip.z,
                envelopeRadius = h * 0.048f, collection = "Main Bones"
            ))

            if (includeFingers) {
                val fNames = listOf("thumb", "index", "middle", "ring", "pinky")
                val dirUnit = (handTip - wristPos).normalized()
                for ((fi, fn) in fNames.withIndex()) {
                    val fzOff = (fi - 2) * h * 0.011f
                    val fBase = if (fi == 0) {
                        wristPos + dirUnit * (h * 0.025f) + Vec3(0f, 0f, h * 0.025f)
                    } else {
                        handTip + Vec3(0f, 0f, fzOff)
                    }
                    val fLen = if (fi == 0) h * 0.024f else h * 0.026f
                    val fMid = fBase + dirUnit * fLen
                    val fEnd = fMid + dirUnit * (fLen * 0.85f)
                    val ph1 = add(Bone3D(
                        id = "b_${fn}_01_$tag", name = "${fn}_01.$tag", parentId = hand.id, connectedToParent = false,
                        headX = fBase.x, headY = fBase.y, headZ = fBase.z,
                        tailX = fMid.x, tailY = fMid.y, tailZ = fMid.z,
                        envelopeRadius = h * 0.015f, collection = "Main Bones",
                        rotationLimits = BoneRotationLimits(true, true, true, -20f, 95f, -20f, 20f, -20f, 20f)
                    ))
                    add(Bone3D(
                        id = "b_${fn}_02_$tag", name = "${fn}_02.$tag", parentId = ph1.id, connectedToParent = true,
                        headX = fMid.x, headY = fMid.y, headZ = fMid.z,
                        tailX = fEnd.x, tailY = fEnd.y, tailZ = fEnd.z,
                        envelopeRadius = h * 0.013f, collection = "Main Bones",
                        rotationLimits = BoneRotationLimits(true, true, true, -5f, 100f, -10f, 10f, -10f, 10f)
                    ))
                }
            }

            if (includeIk) {
                val ikHand = add(Bone3D(
                    id = "b_ik_hand_$tag", name = "ik_hand.$tag", parentId = root.id, connectedToParent = false,
                    headX = wristPos.x, headY = wristPos.y, headZ = wristPos.z,
                    tailX = wristPos.x, tailY = wristPos.y + h * 0.07f, tailZ = wristPos.z,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.DIAMOND,
                    controlSize = h * 0.055f, colorArgb = 0xFF22C55EL, collection = "Limbs IK"
                ))
                val poleElbow = add(Bone3D(
                    id = "b_pole_elbow_$tag", name = "pole_elbow.$tag", parentId = root.id, connectedToParent = false,
                    headX = elbowPos.x, headY = elbowPos.y, headZ = elbowPos.z - h * 0.25f,
                    tailX = elbowPos.x, tailY = elbowPos.y + h * 0.05f, tailZ = elbowPos.z - h * 0.25f,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.SPHERE,
                    controlSize = h * 0.045f, colorArgb = 0xFFF97316L, collection = "Limbs IK"
                ))
                val idx = out.indexOfFirst { it.id == forearm.id }
                if (idx >= 0) {
                    out[idx] = out[idx].copy(
                        useIk = true,
                        ikTargetBoneId = ikHand.id,
                        ikPoleBoneId = poleElbow.id,
                        ikChainLength = 2,
                        ikFkBlend = 0f // Start at 0 in rest pose so default pose is FK-neutral until user drags/enables IK!
                    )
                }
            }
        }

        // Legs & Feet
        for ((side, tag) in listOf(1f to "L", -1f to "R")) {
            val sideHum = if (tag == "L") "Left" else "Right"
            val hipPos = Vec3(cx + side * hipHalf, yAt(0.49f), cz)
            val kneePos = Vec3(cx + side * hipHalf, yAt(0.27f), cz + h * 0.015f)
            val anklePos = Vec3(cx + side * hipHalf, yAt(0.045f), cz - h * 0.01f)
            val ballPos = Vec3(cx + side * hipHalf, yAt(0.015f), cz + h * 0.07f)
            val toePos = Vec3(cx + side * hipHalf, yAt(0.012f), cz + h * 0.12f)

            val thigh = add(Bone3D(
                id = "b_thigh_$tag", name = if (gameHumanoidNames) "${sideHum}UpperLeg" else "thigh.$tag",
                parentId = pelvis.id, connectedToParent = false,
                headX = hipPos.x, headY = hipPos.y, headZ = hipPos.z,
                tailX = kneePos.x, tailY = kneePos.y, tailZ = kneePos.z,
                envelopeRadius = h * 0.085f, collection = "Main Bones",
                rotationLimits = BoneRotationLimits(true, true, true, -130f, 110f, -65f, 65f, -75f, 75f)
            ))
            val shin = add(Bone3D(
                id = "b_shin_$tag", name = if (gameHumanoidNames) "${sideHum}LowerLeg" else "shin.$tag",
                parentId = thigh.id, connectedToParent = true,
                headX = kneePos.x, headY = kneePos.y, headZ = kneePos.z,
                tailX = anklePos.x, tailY = anklePos.y, tailZ = anklePos.z,
                envelopeRadius = h * 0.068f, collection = "Main Bones",
                rotationLimits = BoneRotationLimits(true, true, true, -5f, 145f, -25f, 25f, -15f, 15f)
            ))
            val foot = add(Bone3D(
                id = "b_foot_$tag", name = if (gameHumanoidNames) "${sideHum}Foot" else "foot.$tag",
                parentId = shin.id, connectedToParent = true,
                headX = anklePos.x, headY = anklePos.y, headZ = anklePos.z,
                tailX = ballPos.x, tailY = ballPos.y, tailZ = ballPos.z,
                envelopeRadius = h * 0.062f, collection = "Main Bones"
            ))
            add(Bone3D(
                id = "b_toe_$tag", name = if (gameHumanoidNames) "${sideHum}Toes" else "toe.$tag",
                parentId = foot.id, connectedToParent = true,
                headX = ballPos.x, headY = ballPos.y, headZ = ballPos.z,
                tailX = toePos.x, tailY = toePos.y, tailZ = toePos.z,
                envelopeRadius = h * 0.045f, collection = "Main Bones"
            ))

            if (includeIk) {
                val ikFoot = add(Bone3D(
                    id = "b_ik_foot_$tag", name = "ik_foot.$tag", parentId = root.id, connectedToParent = false,
                    headX = anklePos.x, headY = anklePos.y, headZ = anklePos.z,
                    tailX = anklePos.x, tailY = anklePos.y, tailZ = anklePos.z + h * 0.1f,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.BOX,
                    controlSize = h * 0.075f, colorArgb = 0xFF22C55EL, collection = "Limbs IK"
                ))
                val poleKnee = add(Bone3D(
                    id = "b_pole_knee_$tag", name = "pole_knee.$tag", parentId = root.id, connectedToParent = false,
                    headX = kneePos.x, headY = kneePos.y, headZ = kneePos.z + h * 0.28f,
                    tailX = kneePos.x, tailY = kneePos.y + h * 0.05f, tailZ = kneePos.z + h * 0.28f,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.SPHERE,
                    controlSize = h * 0.045f, colorArgb = 0xFFF97316L, collection = "Limbs IK"
                ))
                val idx = out.indexOfFirst { it.id == shin.id }
                if (idx >= 0) {
                    out[idx] = out[idx].copy(
                        useIk = true,
                        ikTargetBoneId = ikFoot.id,
                        ikPoleBoneId = poleKnee.id,
                        ikChainLength = 2,
                        ikFkBlend = 0f
                    )
                }
            }
        }
        return out
    }

    private fun buildQuadrupedBones(a: MeshAnalysisResult, includeIk: Boolean): List<Bone3D> {
        val out = mutableListOf<Bone3D>()
        val minY = a.boundsMin.y
        val h = a.sizeY.coerceAtLeast(0.4f)
        val zLen = a.sizeZ.coerceAtLeast(0.6f)
        val cx = a.center.x
        val cz = a.center.z
        val hipW = (a.sizeX * 0.28f).coerceAtLeast(0.14f)
        val spineY = minY + h * 0.62f

        fun add(b: Bone3D): Bone3D { out += b; return b }
        val root = add(Bone3D(
            id = "b_q_root", name = "root", parentId = null, connectedToParent = false,
            headX = cx, headY = minY, headZ = cz, tailX = cx, tailY = minY + h * 0.06f, tailZ = cz + zLen * 0.12f,
            isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.CIRCLE,
            controlSize = zLen * 0.25f, colorArgb = 0xFFFACC15L
        ))
        val pelvis = add(Bone3D(
            id = "b_q_pelvis", name = "pelvis", parentId = root.id, connectedToParent = false,
            headX = cx, headY = spineY, headZ = cz - zLen * 0.28f,
            tailX = cx, tailY = spineY + h * 0.02f, tailZ = cz - zLen * 0.10f,
            envelopeRadius = h * 0.22f
        ))
        val spine = add(Bone3D(
            id = "b_q_spine", name = "spine_01", parentId = pelvis.id, connectedToParent = true,
            headX = cx, headY = spineY + h * 0.02f, headZ = cz - zLen * 0.10f,
            tailX = cx, tailY = spineY + h * 0.03f, tailZ = cz + zLen * 0.10f,
            envelopeRadius = h * 0.22f
        ))
        val chest = add(Bone3D(
            id = "b_q_chest", name = "chest", parentId = spine.id, connectedToParent = true,
            headX = cx, headY = spineY + h * 0.03f, headZ = cz + zLen * 0.10f,
            tailX = cx, tailY = spineY + h * 0.07f, tailZ = cz + zLen * 0.28f,
            envelopeRadius = h * 0.24f
        ))
        val neck = add(Bone3D(
            id = "b_q_neck", name = "neck", parentId = chest.id, connectedToParent = true,
            headX = cx, headY = spineY + h * 0.07f, headZ = cz + zLen * 0.28f,
            tailX = cx, tailY = minY + h * 0.85f, tailZ = cz + zLen * 0.39f,
            envelopeRadius = h * 0.14f
        ))
        val head = add(Bone3D(
            id = "b_q_head", name = "head", parentId = neck.id, connectedToParent = true,
            headX = cx, headY = minY + h * 0.85f, headZ = cz + zLen * 0.39f,
            tailX = cx, tailY = minY + h * 0.84f, tailZ = cz + zLen * 0.49f,
            envelopeRadius = h * 0.16f
        ))
        add(Bone3D(
            id = "b_q_jaw", name = "jaw", parentId = head.id, connectedToParent = false,
            headX = cx, headY = minY + h * 0.80f, headZ = cz + zLen * 0.40f,
            tailX = cx, tailY = minY + h * 0.78f, tailZ = cz + zLen * 0.48f,
            envelopeRadius = h * 0.08f, collection = "Face"
        ))
        // Tail chain (3 segments)
        var tailParent = pelvis.id
        for (ti in 1..3) {
            val z0 = cz - zLen * (0.28f + (ti - 1) * 0.09f)
            val z1 = cz - zLen * (0.28f + ti * 0.09f)
            val t = add(Bone3D(
                id = "b_q_tail_0$ti", name = "tail_0$ti", parentId = tailParent, connectedToParent = (ti > 1),
                headX = cx, headY = spineY - (ti - 1) * h * 0.05f, headZ = z0,
                tailX = cx, tailY = spineY - ti * h * 0.05f, tailZ = z1,
                envelopeRadius = h * 0.08f
            ))
            tailParent = t.id
        }
        // 4 Legs (Front + Rear)
        for ((side, tag) in listOf(1f to "L", -1f to "R")) {
            val fx = cx + side * hipW
            val fz = cz + zLen * 0.24f
            val fShoulder = add(Bone3D(
                id = "b_q_front_upper_$tag", name = "front_upper.$tag", parentId = chest.id, connectedToParent = false,
                headX = fx, headY = spineY, headZ = fz, tailX = fx, tailY = minY + h * 0.32f, tailZ = fz - zLen * 0.02f,
                envelopeRadius = h * 0.11f
            ))
            val fLower = add(Bone3D(
                id = "b_q_front_lower_$tag", name = "front_lower.$tag", parentId = fShoulder.id, connectedToParent = true,
                headX = fx, headY = minY + h * 0.32f, headZ = fz - zLen * 0.02f,
                tailX = fx, tailY = minY + h * 0.04f, tailZ = fz,
                envelopeRadius = h * 0.08f
            ))
            add(Bone3D(
                id = "b_q_front_paw_$tag", name = "front_paw.$tag", parentId = fLower.id, connectedToParent = true,
                headX = fx, headY = minY + h * 0.04f, headZ = fz, tailX = fx, tailY = minY + h * 0.02f, tailZ = fz + zLen * 0.06f,
                envelopeRadius = h * 0.07f
            ))

            val rz = cz - zLen * 0.24f
            val rThigh = add(Bone3D(
                id = "b_q_rear_upper_$tag", name = "rear_upper.$tag", parentId = pelvis.id, connectedToParent = false,
                headX = fx, headY = spineY - h * 0.02f, headZ = rz, tailX = fx, tailY = minY + h * 0.32f, tailZ = rz + zLen * 0.03f,
                envelopeRadius = h * 0.12f
            ))
            val rShin = add(Bone3D(
                id = "b_q_rear_lower_$tag", name = "rear_lower.$tag", parentId = rThigh.id, connectedToParent = true,
                headX = fx, headY = minY + h * 0.32f, headZ = rz + zLen * 0.03f,
                tailX = fx, tailY = minY + h * 0.04f, tailZ = rz - zLen * 0.01f,
                envelopeRadius = h * 0.085f
            ))
            add(Bone3D(
                id = "b_q_rear_paw_$tag", name = "rear_paw.$tag", parentId = rShin.id, connectedToParent = true,
                headX = fx, headY = minY + h * 0.04f, headZ = rz - zLen * 0.01f, tailX = fx, tailY = minY + h * 0.02f, tailZ = rz + zLen * 0.05f,
                envelopeRadius = h * 0.07f
            ))
            if (includeIk) {
                val ikF = add(Bone3D(
                    id = "b_q_ik_front_$tag", name = "ik_front.$tag", parentId = root.id, connectedToParent = false,
                    headX = fx, headY = minY + h * 0.04f, headZ = fz, tailX = fx, tailY = minY + h * 0.04f, tailZ = fz + zLen * 0.08f,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.BOX, controlSize = h * 0.09f, colorArgb = 0xFF22C55EL, collection = "Limbs IK"
                ))
                val fIdx = out.indexOfFirst { it.id == fLower.id }
                if (fIdx >= 0) out[fIdx] = out[fIdx].copy(useIk = true, ikTargetBoneId = ikF.id, ikChainLength = 2, ikFkBlend = 0f)
                val ikR = add(Bone3D(
                    id = "b_q_ik_rear_$tag", name = "ik_rear.$tag", parentId = root.id, connectedToParent = false,
                    headX = fx, headY = minY + h * 0.04f, headZ = rz - zLen * 0.01f, tailX = fx, tailY = minY + h * 0.04f, tailZ = rz + zLen * 0.07f,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.BOX, controlSize = h * 0.09f, colorArgb = 0xFF22C55EL, collection = "Limbs IK"
                ))
                val rIdx = out.indexOfFirst { it.id == rShin.id }
                if (rIdx >= 0) out[rIdx] = out[rIdx].copy(useIk = true, ikTargetBoneId = ikR.id, ikChainLength = 2, ikFkBlend = 0f)
            }
        }
        return out
    }

    private fun buildCreatureBones(a: MeshAnalysisResult, includeIk: Boolean): List<Bone3D> {
        val base = buildHumanBones(a, gameHumanoidNames = false, stylized = false, includeFace = true, includeFingers = false, includeTwist = false, includeIk = includeIk).toMutableList()
        val chest = base.firstOrNull { it.id == "b_chest" }
        val pelvis = base.firstOrNull { it.id == "b_pelvis" }
        val h = a.sizeY.coerceAtLeast(0.5f)
        val w = a.sizeX.coerceAtLeast(0.6f)
        if (chest != null) {
            for ((side, tag) in listOf(1f to "L", -1f to "R")) {
                val wy = chest.tailY
                val wz = chest.tailZ - h * 0.06f
                val wRoot = Bone3D(
                    id = "b_wing_root_$tag", name = "wing_root.$tag", parentId = chest.id, connectedToParent = false,
                    headX = chest.tailX + side * h * 0.06f, headY = wy, headZ = wz,
                    tailX = chest.tailX + side * w * 0.22f, tailY = wy + h * 0.14f, tailZ = wz - h * 0.08f,
                    envelopeRadius = h * 0.10f, collection = "Main Bones"
                )
                val wMid = Bone3D(
                    id = "b_wing_mid_$tag", name = "wing_mid.$tag", parentId = wRoot.id, connectedToParent = true,
                    headX = wRoot.tailX, headY = wRoot.tailY, headZ = wRoot.tailZ,
                    tailX = chest.tailX + side * w * 0.42f, tailY = wy + h * 0.18f, tailZ = wz - h * 0.14f,
                    envelopeRadius = h * 0.09f, collection = "Main Bones"
                )
                val wTip = Bone3D(
                    id = "b_wing_tip_$tag", name = "wing_tip.$tag", parentId = wMid.id, connectedToParent = true,
                    headX = wMid.tailX, headY = wMid.tailY, headZ = wMid.tailZ,
                    tailX = chest.tailX + side * w * 0.56f, tailY = wy + h * 0.08f, tailZ = wz - h * 0.24f,
                    envelopeRadius = h * 0.08f, collection = "Main Bones"
                )
                base += wRoot; base += wMid; base += wTip
            }
        }
        if (pelvis != null) {
            var parentId = pelvis.id
            for (ti in 1..4) {
                val z0 = pelvis.headZ - (ti - 1) * h * 0.14f
                val z1 = pelvis.headZ - ti * h * 0.14f
                val y0 = pelvis.headY - (ti - 1) * h * 0.05f
                val y1 = pelvis.headY - ti * h * 0.05f
                val t = Bone3D(
                    id = "b_creature_tail_0$ti", name = "tail_0$ti", parentId = parentId, connectedToParent = (ti > 1),
                    headX = pelvis.headX, headY = y0, headZ = z0,
                    tailX = pelvis.headX, tailY = y1, tailZ = z1,
                    envelopeRadius = h * 0.09f, collection = "Main Bones"
                )
                base += t
                parentId = t.id
            }
        }
        return base
    }

    private fun buildMechanicalBones(a: MeshAnalysisResult): List<Bone3D> {
        val out = mutableListOf<Bone3D>()
        val cx = a.center.x; val cy = a.boundsMin.y; val cz = a.center.z
        val w = a.sizeX.coerceAtLeast(1.2f)
        val h = a.sizeY.coerceAtLeast(0.8f)
        val zLen = a.sizeZ.coerceAtLeast(2.2f)
        fun add(b: Bone3D): Bone3D { out += b; return b }

        val chassis = add(Bone3D(
            id = "b_mech_chassis", name = "chassis_root", parentId = null, connectedToParent = false,
            headX = cx, headY = cy + h * 0.25f, headZ = cz - zLen * 0.25f,
            tailX = cx, tailY = cy + h * 0.25f, tailZ = cz + zLen * 0.25f,
            mechanicalJoint = MechanicalJointType.NONE, controlShape = ControlShapeType.BOX,
            controlSize = w * 0.45f, colorArgb = 0xFF38BDF8L, collection = "Mechanical"
        ))
        add(Bone3D(
            id = "b_mech_body", name = "body_suspension", parentId = chassis.id, connectedToParent = false,
            headX = cx, headY = cy + h * 0.35f, headZ = cz,
            tailX = cx, tailY = cy + h * 0.65f, tailZ = cz,
            mechanicalJoint = MechanicalJointType.SLIDER, collection = "Mechanical",
            rotationLimits = BoneRotationLimits(true, true, true, -8f, 8f, -4f, 4f, -8f, 8f)
        ))
        add(Bone3D(
            id = "b_mech_steering_wheel", name = "steering_wheel", parentId = chassis.id, connectedToParent = false,
            headX = cx - w * 0.19f, headY = cy + h * 0.56f, headZ = cz + zLen * 0.14f,
            tailX = cx - w * 0.19f, tailY = cy + h * 0.63f, tailZ = cz + zLen * 0.08f,
            mechanicalJoint = MechanicalJointType.STEERING, controlShape = ControlShapeType.CIRCLE,
            controlSize = 0.18f, collection = "Mechanical",
            rotationLimits = BoneRotationLimits(true, true, true, -5f, 5f, -5f, 5f, -180f, 180f)
        ))

        // Match detected wheel centers when available, otherwise place at car wheelbase
        fun findWheelCenter(key1: String, key2: String, fallback: Vec3): Vec3 {
            val found = a.wheelPartCenters.entries.firstOrNull { (k, _) ->
                val l = k.lowercase()
                key1 in l && key2 in l
            }?.value
            return found ?: fallback
        }

        val wheels = listOf(
            Triple("FL", true, findWheelCenter("fl", "wheel", Vec3(cx + w * 0.42f, cy + h * 0.24f, cz + zLen * 0.31f))),
            Triple("FR", true, findWheelCenter("fr", "wheel", Vec3(cx - w * 0.42f, cy + h * 0.24f, cz + zLen * 0.31f))),
            Triple("RL", false, findWheelCenter("rl", "wheel", Vec3(cx + w * 0.42f, cy + h * 0.24f, cz - zLen * 0.31f))),
            Triple("RR", false, findWheelCenter("rr", "wheel", Vec3(cx - w * 0.42f, cy + h * 0.24f, cz - zLen * 0.31f)))
        )

        for ((tag, isFront, wp) in wheels) {
            val sideSign = if (wp.x >= cx) 1f else -1f
            var axleParentId = chassis.id
            if (isFront) {
                val steer = add(Bone3D(
                    id = "b_mech_steer_$tag", name = "wheel_steer_$tag", parentId = chassis.id, connectedToParent = false,
                    headX = wp.x, headY = wp.y, headZ = wp.z,
                    tailX = wp.x, tailY = wp.y + h * 0.24f, tailZ = wp.z,
                    mechanicalJoint = MechanicalJointType.STEERING,
                    isDeformBone = false, isControlBone = true, controlShape = ControlShapeType.ARROW,
                    controlSize = 0.25f, collection = "Mechanical",
                    rotationLimits = BoneRotationLimits(true, true, true, -10f, 10f, -38f, 38f, -5f, 5f)
                ))
                axleParentId = steer.id
            }
            add(Bone3D(
                id = "b_mech_wheel_$tag", name = "wheel_axle_$tag", parentId = axleParentId, connectedToParent = false,
                headX = wp.x, headY = wp.y, headZ = wp.z,
                tailX = wp.x + sideSign * w * 0.16f, tailY = wp.y, tailZ = wp.z,
                mechanicalJoint = MechanicalJointType.WHEEL_AXLE,
                controlShape = ControlShapeType.CIRCLE, controlSize = h * 0.26f,
                envelopeRadius = h * 0.32f, collection = "Mechanical"
            ))
        }

        // Doors & Rear Wing / Hood Hinges
        for ((side, tag) in listOf(1f to "L", -1f to "R")) {
            add(Bone3D(
                id = "b_mech_door_$tag", name = "door_hinge_$tag", parentId = chassis.id, connectedToParent = false,
                headX = cx + side * w * 0.46f, headY = cy + h * 0.42f, headZ = cz + zLen * 0.12f,
                tailX = cx + side * w * 0.46f, tailY = cy + h * 0.42f, tailZ = cz - zLen * 0.12f,
                mechanicalJoint = MechanicalJointType.HINGE, collection = "Mechanical",
                rotationLimits = BoneRotationLimits(true, true, true, -10f, 10f, -72f, 72f, -10f, 10f)
            ))
        }
        add(Bone3D(
            id = "b_mech_spoiler", name = "spoiler_flap", parentId = chassis.id, connectedToParent = false,
            headX = cx, headY = cy + h * 0.85f, headZ = cz - zLen * 0.45f,
            tailX = cx, tailY = cy + h * 0.85f, tailZ = cz - zLen * 0.52f,
            mechanicalJoint = MechanicalJointType.HINGE, collection = "Mechanical",
            rotationLimits = BoneRotationLimits(true, true, true, -28f, 22f, -2f, 2f, -2f, 2f)
        ))
        return out
    }

    private fun buildCustomStarterBones(a: MeshAnalysisResult): List<Bone3D> {
        val h = a.sizeY.coerceAtLeast(0.5f)
        return listOf(
            Bone3D(
                id = "b_custom_root", name = "bone_root", parentId = null, connectedToParent = false,
                headX = a.center.x, headY = a.boundsMin.y, headZ = a.center.z,
                tailX = a.center.x, tailY = a.boundsMin.y + h * 0.35f, tailZ = a.center.z,
                envelopeRadius = h * 0.18f, collection = "Main Bones"
            )
        )
    }

    fun linkSymmetricMirrors(bones: List<Bone3D>): List<Bone3D> {
        val byName = bones.associateBy { it.name }
        return bones.map { b ->
            val partnerName = when {
                b.name.endsWith(".L") -> b.name.removeSuffix(".L") + ".R"
                b.name.endsWith(".R") -> b.name.removeSuffix(".R") + ".L"
                b.name.endsWith("_L") -> b.name.removeSuffix("_L") + "_R"
                b.name.endsWith("_R") -> b.name.removeSuffix("_R") + "_L"
                b.name.startsWith("Left") -> "Right" + b.name.removePrefix("Left")
                b.name.startsWith("Right") -> "Left" + b.name.removePrefix("Right")
                else -> null
            }
            val partnerId = partnerName?.let { byName[it]?.id }
            b.copy(mirrorBoneId = partnerId)
        }
    }

    fun validateAndScoreGeneratedSkeleton(
        armature: ArmatureData,
        analysis: MeshAnalysisResult
    ): SkeletonGenerationReport {
        val margin = maxOf(analysis.sizeX, analysis.sizeY, analysis.sizeZ) * 0.35f
        val minB = analysis.boundsMin - Vec3(margin, margin * 0.25f, margin)
        val maxB = analysis.boundsMax + Vec3(margin, margin * 0.25f, margin)

        val flagged = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val corrections = mutableListOf<String>()

        for (b in armature.bones) {
            if (!b.isDeformBone) continue
            val len = BoneHierarchySolver.boneLength(b)
            if (len < 0.008f) {
                flagged += b.id
                warnings += "${b.name}: near-zero bone length"
                corrections += "Extend ${b.name} tail to non-zero joint length"
            }
            val outOfBounds =
                b.headX < minB.x || b.headX > maxB.x || b.tailX < minB.x || b.tailX > maxB.x ||
                    b.headY < minB.y || b.headY > maxB.y || b.tailY < minB.y || b.tailY > maxB.y ||
                    b.headZ < minB.z || b.headZ > maxB.z || b.tailZ < minB.z || b.tailZ > maxB.z
            if (outOfBounds) {
                flagged += b.id
                warnings += "${b.name}: bone extends outside target mesh bounds"
                corrections += "Move ${b.name} head/tail inside mesh volume"
            }
        }

        val confidence = (0.94f - flagged.distinct().size * 0.04f - (1f - analysis.symmetryScore) * 0.18f)
            .coerceIn(0.42f, 0.99f)

        return SkeletonGenerationReport(
            profile = armature.profile,
            confidence = confidence,
            symmetryScore = analysis.symmetryScore,
            detectedLandmarks = analysis.detectedLandmarks,
            uncertainRegions = analysis.uncertainRegions,
            warnings = warnings.distinct(),
            flaggedBoneIds = flagged.distinct(),
            suggestedCorrections = corrections.distinct()
        )
    }
}
