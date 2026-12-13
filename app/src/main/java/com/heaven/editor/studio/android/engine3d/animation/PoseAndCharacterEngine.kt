package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.rigging.BoneHierarchySolver
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

object PoseAndCharacterEngine {

    fun resolveBonesForMask(armature: ArmatureData, mask: BoneMask?): Set<String> {
        val allIds = armature.bones.map { it.id }.toSet()
        if (mask == null) return allIds
        val baseSet = when (mask.preset) {
            BodyRegionMaskPreset.FULL_BODY -> allIds
            BodyRegionMaskPreset.CUSTOM -> mask.includedBoneIds.intersect(allIds)
            BodyRegionMaskPreset.UPPER_BODY -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                "spine" in l || "chest" in l || "neck" in l || "head" in l || "jaw" in l ||
                    "clavicle" in l || "shoulder" in l || "arm" in l || "hand" in l || "finger" in l || "thumb" in l
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.LOWER_BODY -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                "hips" in l || "pelvis" in l || "thigh" in l || "shin" in l || "leg" in l ||
                    "foot" in l || "toe" in l || "tail" in l
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.HEAD_FACE -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                "neck" in l || "head" in l || "jaw" in l || "eye" in l || "brow" in l || "lip" in l ||
                    b.collection.contains("face", ignoreCase = true)
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.LEFT_ARM -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                (".l" in l || "_l" in l || "left" in l) &&
                    ("clavicle" in l || "shoulder" in l || "arm" in l || "forearm" in l || "hand" in l || "finger" in l || "thumb" in l)
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.RIGHT_ARM -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                (".r" in l || "_r" in l || "right" in l) &&
                    ("clavicle" in l || "shoulder" in l || "arm" in l || "forearm" in l || "hand" in l || "finger" in l || "thumb" in l)
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.HANDS_FINGERS -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                "hand" in l || "finger" in l || "thumb" in l || "index" in l || "middle" in l || "ring" in l || "pinky" in l
            }.map { it.id }.toSet()
            BodyRegionMaskPreset.LEGS_FEET -> armature.bones.filter { b ->
                val l = b.name.lowercase()
                "thigh" in l || "shin" in l || "leg" in l || "foot" in l || "toe" in l || "ankle" in l
            }.map { it.id }.toSet()
        }
        return if (mask.invert) allIds - baseSet else baseSet
    }

    fun capturePoseAsset(
        armature: ArmatureData,
        name: String,
        category: String = "Character"
    ): PoseAsset {
        val snaps = armature.bones.map { b ->
            BonePoseSnapshot(
                boneId = b.id,
                boneName = b.name,
                locX = b.poseLocX, locY = b.poseLocY, locZ = b.poseLocZ,
                rotX = b.poseRotX, rotY = b.poseRotY, rotZ = b.poseRotZ,
                scaleX = b.poseScaleX, scaleY = b.poseScaleY, scaleZ = b.poseScaleZ,
                ikFkBlend = b.ikFkBlend
            )
        }
        return PoseAsset(
            id = "pose_${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { "Pose_${System.currentTimeMillis() % 1000}" },
            category = category,
            armatureProfile = armature.profile,
            bones = snaps
        )
    }

    fun applyPoseAsset(
        armature: ArmatureData,
        pose: PoseAsset,
        blendFactor: Float = 1.0f,
        selectedBonesOnly: Boolean = false
    ): ArmatureData {
        val w = blendFactor.coerceIn(0f, 1f)
        val byId = pose.bones.associateBy { it.boneId }
        val byName = pose.bones.associateBy { it.boneName.lowercase() }
        val selected = armature.selectedBoneIds

        fun lerp(a: Float, b: Float) = a + (b - a) * w

        val updated = armature.bones.map { bone ->
            if (selectedBonesOnly && selected.isNotEmpty() && bone.id !in selected) bone
            else {
                val snap = byId[bone.id] ?: byName[bone.name.lowercase()]
                if (snap == null) bone
                else bone.copy(
                    poseLocX = lerp(bone.poseLocX, snap.locX),
                    poseLocY = lerp(bone.poseLocY, snap.locY),
                    poseLocZ = lerp(bone.poseLocZ, snap.locZ),
                    poseRotX = lerp(bone.poseRotX, snap.rotX),
                    poseRotY = lerp(bone.poseRotY, snap.rotY),
                    poseRotZ = lerp(bone.poseRotZ, snap.rotZ),
                    poseScaleX = lerp(bone.poseScaleX, snap.scaleX),
                    poseScaleY = lerp(bone.poseScaleY, snap.scaleY),
                    poseScaleZ = lerp(bone.poseScaleZ, snap.scaleZ),
                    ikFkBlend = lerp(bone.ikFkBlend, snap.ikFkBlend)
                )
            }
        }
        return armature.copy(bones = updated, isPoseTesting = true)
    }

    fun mirrorPoseLeftRight(armature: ArmatureData, flipSwapBothSides: Boolean = true): ArmatureData {
        val byId = armature.bones.associateBy { it.id }
        val byNameLower = armature.bones.associateBy { it.name.lowercase() }

        fun findCounterpart(b: Bone3D): Bone3D? {
            b.mirrorBoneId?.let { mid -> byId[mid]?.let { return it } }
            val n = b.name
            val candidate = when {
                n.endsWith(".L", true) -> n.dropLast(2) + if (n.endsWith(".l")) ".r" else ".R"
                n.endsWith(".R", true) -> n.dropLast(2) + if (n.endsWith(".r")) ".l" else ".L"
                n.endsWith("_L", true) -> n.dropLast(2) + if (n.endsWith("_l")) "_r" else "_R"
                n.endsWith("_R", true) -> n.dropLast(2) + if (n.endsWith("_r")) "_l" else "_L"
                "Left" in n -> n.replace("Left", "Right")
                "Right" in n -> n.replace("Right", "Left")
                "left" in n -> n.replace("left", "right")
                "right" in n -> n.replace("right", "left")
                else -> null
            } ?: return null
            return byNameLower[candidate.lowercase()]
        }

        val nextBones = armature.bones.map { b ->
            val opp = findCounterpart(b)
            val isLeft = b.name.endsWith(".L", true) || b.name.endsWith("_L", true) || "left" in b.name.lowercase()
            if (opp != null && (flipSwapBothSides || !isLeft)) {
                // Mirror across X plane: negate X loc and Y/Z rotation
                b.copy(
                    poseLocX = -opp.poseLocX,
                    poseLocY = opp.poseLocY,
                    poseLocZ = opp.poseLocZ,
                    poseRotX = opp.poseRotX,
                    poseRotY = -opp.poseRotY,
                    poseRotZ = -opp.poseRotZ,
                    poseScaleX = opp.poseScaleX,
                    poseScaleY = opp.poseScaleY,
                    poseScaleZ = opp.poseScaleZ
                )
            } else if (opp == null && abs(b.headX) < 0.02f) {
                // Center spine/hips bone flip
                if (flipSwapBothSides) {
                    b.copy(
                        poseLocX = -b.poseLocX,
                        poseRotY = -b.poseRotY,
                        poseRotZ = -b.poseRotZ
                    )
                } else b
            } else b
        }
        return armature.copy(bones = nextBones, isPoseTesting = true)
    }

    /**
     * Samples the 3D trajectory of an object or bone across [startFrame..endFrame] for Motion Arcs.
     */
    fun computeMotionArc(
        clip: AnimationClipData,
        objects: List<SceneObject3D>,
        targetObjectId: String,
        targetBoneId: String?,
        startFrame: Int,
        endFrame: Int,
        step: Int = 2,
        drivers: List<MechanicalDriverSpec> = emptyList()
    ): List<MotionArcPoint> {
        val s = minOf(startFrame, endFrame)
        val e = maxOf(startFrame, endFrame)
        val st = step.coerceAtLeast(1)
        val points = ArrayList<MotionArcPoint>()
        var prevPos: Vec3? = null
        var f = s
        while (f <= e) {
            val eval = AnimationEvaluator.evaluateSceneAtFrame(
                clip = clip,
                objects = objects,
                materials = emptyList(),
                frame = f.toFloat(),
                legacyKeyframes = emptyList(),
                drivers = drivers
            )
            val obj = eval.objects.firstOrNull { it.id == targetObjectId }
            val p: Vec3? = when {
                obj == null -> null
                targetBoneId != null && obj.kind == ObjectKind3D.ARMATURE && obj.armatureData != null -> {
                    val solved = BoneHierarchySolver.solveArmature(obj.armatureData)
                    val boneMat = solved.poseWorldMatrices[targetBoneId]
                    val armWorld = BoneHierarchySolver.objectWorldMatrix(obj, eval.objects)
                    if (boneMat != null) {
                        BoneHierarchySolver.transformPoint(armWorld, boneMat[12], boneMat[13], boneMat[14])
                    } else null
                }
                else -> Vec3(obj.transform.locX.toFloat(), obj.transform.locY.toFloat(), obj.transform.locZ.toFloat())
            }
            if (p != null) {
                val spd = if (prevPos != null) {
                    hypot((p.x - prevPos.x).toDouble(), hypot((p.y - prevPos.y).toDouble(), (p.z - prevPos.z).toDouble())).toFloat()
                } else 0f
                points += MotionArcPoint(f.toFloat(), p.x, p.y, p.z, spd)
                prevPos = p
            }
            f += st
        }
        return points
    }

    /**
     * Locks foot bone Y height & XZ drift over a stance frame range to eliminate foot sliding.
     */
    fun stabilizeFootContact(
        clip: AnimationClipData,
        armatureId: String,
        footBoneId: String,
        lockStartFrame: Int,
        lockEndFrame: Int
    ): AnimationClipData {
        val s = minOf(lockStartFrame, lockEndFrame).toFloat()
        val e = maxOf(lockStartFrame, lockEndFrame).toFloat()
        val track = clip.tracks.firstOrNull { it.targetObjectId == armatureId && it.targetBoneId == footBoneId }
            ?: AnimationTrack(
                id = "trk_${UUID.randomUUID().toString().take(8)}",
                name = "Foot Lock ($footBoneId)",
                targetKind = AnimationTargetKind.BONE,
                targetObjectId = armatureId,
                targetBoneId = footBoneId
            )

        fun pinChannel(prop: AnimationProperty, pinVal: Float? = null): AnimationChannel {
            val ch = track.channels.firstOrNull { it.property == prop }
                ?: AnimationChannel("ch_${UUID.randomUUID().toString().take(6)}", prop)
            val anchorVal = pinVal ?: InterpolationEngine.evaluateChannel(ch, s, 0f)
            val outside = ch.keyframes.filter { it.frame < s || it.frame > e }
            val startK = AnimationKeyframe("kf_${UUID.randomUUID().toString().take(6)}", s, anchorVal, KeyframeInterpolationType.LINEAR)
            val endK = AnimationKeyframe("kf_${UUID.randomUUID().toString().take(6)}", e, anchorVal, KeyframeInterpolationType.LINEAR)
            return ch.copy(keyframes = (outside + startK + endK).sortedBy { it.frame })
        }

        val updatedChannels = listOf(
            pinChannel(AnimationProperty.LOC_X),
            pinChannel(AnimationProperty.LOC_Y, 0f),
            pinChannel(AnimationProperty.LOC_Z)
        ) + track.channels.filter {
            it.property != AnimationProperty.LOC_X &&
                it.property != AnimationProperty.LOC_Y &&
                it.property != AnimationProperty.LOC_Z
        }
        val updatedTrack = track.copy(channels = updatedChannels)
        val hasTrack = clip.tracks.any { it.id == track.id }
        val nextTracks = if (hasTrack) clip.tracks.map { if (it.id == track.id) updatedTrack else it } else clip.tracks + updatedTrack
        return clip.copy(tracks = nextTracks)
    }

    /**
     * Makes a clip loop cleanly by matching endFrame keyframe values to startFrame values smoothly.
     */
    fun makeClipLoopSeamless(clip: AnimationClipData): AnimationClipData {
        val sF = clip.startFrame.toFloat()
        val eF = clip.endFrame.toFloat()
        if (eF <= sF) return clip
        val nextTracks = clip.tracks.map { trk ->
            val nextChannels = trk.channels.map { ch ->
                if (ch.keyframes.isEmpty()) ch
                else {
                    val startVal = InterpolationEngine.evaluateChannel(ch, sF, 0f)
                    val filtered = ch.keyframes.filter { abs(it.frame - eF) > 0.25f }
                    val endKf = AnimationKeyframe(
                        id = "kf_loop_${UUID.randomUUID().toString().take(6)}",
                        frame = eF,
                        value = startVal,
                        interpolation = KeyframeInterpolationType.BEZIER,
                        handleMode = TangentHandleMode.AUTO
                    )
                    val merged = InterpolationEngine.recomputeAutoHandles((filtered + endKf).sortedBy { it.frame })
                    ch.copy(keyframes = merged, preExtrapolation = ExtrapolationMode.CYCLIC, postExtrapolation = ExtrapolationMode.CYCLIC)
                }
            }
            trk.copy(channels = nextChannels)
        }
        return clip.copy(loopEnabled = true, tracks = nextTracks)
    }
}
