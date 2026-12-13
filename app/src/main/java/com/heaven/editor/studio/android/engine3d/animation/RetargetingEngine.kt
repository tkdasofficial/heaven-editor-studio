package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.UniversalAnimationClip
import com.heaven.editor.studio.android.io.UniversalNode3D
import com.heaven.editor.studio.android.io.UniversalSkin
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-JVM Offline Mocap & Rig Animation Retargeting Engine.
 * Supports automatic canonical humanoid bone matching (BVH / Mixamo / VRM / UE / Unity / Blender),
 * hierarchy-depth fallback, manual mapping overrides, hip-height scaling, and keyframe transfer.
 */
object RetargetingEngine {

    fun canonicalTagForBoneName(rawName: String): HumanoidCanonicalBone? {
        val clean = rawName.trim().lowercase().replace("mixamorig:", "")
        return HumanoidCanonicalBone.entries.firstOrNull { tag ->
            tag.aliases.any { alias ->
                val a = alias.removePrefix("mixamorig:")
                clean == a || clean.endsWith(":$a") || clean.endsWith("/$a")
            }
        } ?: HumanoidCanonicalBone.entries.firstOrNull { tag ->
            tag.aliases.any { alias ->
                val a = alias.removePrefix("mixamorig:")
                a.length >= 4 && a in clean
            }
        }
    }

    fun buildAutoMappingProfile(
        sourceBoneNames: List<String>,
        targetArmatureObj: SceneObject3D,
        sourceLabel: String = "Mocap Skeleton",
        sourceHipHeight: Float = 0.95f,
        manualOverrides: Map<String, String> = emptyMap()
    ): RetargetProfile {
        val arm = targetArmatureObj.armatureData ?: ArmatureData()
        val targetBones = arm.bones
        val targetById = targetBones.associateBy { it.id }
        val targetByCanonical = HashMap<HumanoidCanonicalBone, Bone3D>()
        val targetByLower = HashMap<String, Bone3D>()
        targetBones.forEach { tb ->
            targetByLower[tb.name.lowercase()] = tb
            canonicalTagForBoneName(tb.name)?.let { tag ->
                targetByCanonical.putIfAbsent(tag, tb)
            }
        }

        val usedTargets = HashSet<String>()
        val entries = sourceBoneNames.mapIndexed { sIdx, srcName ->
            val overrideId = manualOverrides[srcName]
            if (overrideId != null && targetById.containsKey(overrideId)) {
                val tb = targetById[overrideId]!!
                usedTargets += tb.id
                BoneMappingEntry(srcName, tb.id, tb.name, canonicalTagForBoneName(tb.name), 1.0f, manualOverride = true)
            } else {
                val clean = srcName.trim().lowercase().replace("mixamorig:", "")
                val tag = canonicalTagForBoneName(srcName)
                val exactMatch = targetByLower[clean]
                val tagMatch = tag?.let { targetByCanonical[it] }
                val chosen = when {
                    exactMatch != null && exactMatch.id !in usedTargets -> exactMatch to 0.98f
                    tagMatch != null && tagMatch.id !in usedTargets -> tagMatch to 0.90f
                    sIdx == 0 && targetBones.isNotEmpty() && targetBones.first().id !in usedTargets -> targetBones.first() to 0.65f
                    else -> null
                }
                if (chosen != null) {
                    usedTargets += chosen.first.id
                    BoneMappingEntry(srcName, chosen.first.id, chosen.first.name, tag, chosen.second, manualOverride = false)
                } else {
                    BoneMappingEntry(srcName, null, null, tag, 0f, manualOverride = false)
                }
            }
        }

        val targetHip = targetBones.firstOrNull {
            val l = it.name.lowercase()
            "hips" in l || "pelvis" in l || it.parentId == null
        }
        val targetHipHeight = targetHip?.headY?.takeIf { it > 0.05f } ?: 0.95f
        val ratio = (targetHipHeight / sourceHipHeight.coerceAtLeast(0.05f)).coerceIn(0.2f, 5.0f)

        return RetargetProfile(
            id = "ret_${UUID.randomUUID().toString().take(8)}",
            name = "$sourceLabel -> ${targetArmatureObj.name}",
            sourceLabel = sourceLabel,
            targetArmatureId = targetArmatureObj.id,
            mappings = entries,
            hipHeightRatio = ratio,
            preserveRootMotion = true
        )
    }

    fun retargetUniversalClipToArmature(
        clip: UniversalAnimationClip,
        skins: List<UniversalSkin>,
        nodes: List<UniversalNode3D>,
        targetArmatureObj: SceneObject3D,
        targetFps: Int = 24,
        profileOverride: RetargetProfile? = null
    ): Pair<AnimationClipData, RetargetingReport> {
        val primarySkin = skins.firstOrNull()
        val nodeById = nodes.associateBy { it.id }
        val nodeIdToName = nodes.associate { it.id to it.name }
        val sourceJointNames = primarySkin?.jointNames?.takeIf { it.isNotEmpty() }
            ?: clip.tracks.map { nodeIdToName[it.targetNodeId] ?: it.targetNodeId }.distinct()

        // Estimate source hip height from joint root node or skin inverse bind
        val srcRootNode = primarySkin?.jointNodeIds?.firstOrNull()?.let { nodeById[it] } ?: nodes.firstOrNull()
        val srcHipHeight = srcRootNode?.translation?.getOrNull(1)?.toFloat()?.takeIf { it > 0.05f } ?: 0.95f

        val profile = profileOverride ?: buildAutoMappingProfile(
            sourceBoneNames = sourceJointNames,
            targetArmatureObj = targetArmatureObj,
            sourceLabel = clip.name,
            sourceHipHeight = srcHipHeight
        )
        val mapBySourceName = profile.mappings.associateBy { it.sourceBoneName }
        val mapByLower = profile.mappings.associateBy { it.sourceBoneName.lowercase() }

        val fps = targetFps.coerceIn(1, 120).toFloat()
        val endFrame = (clip.durationSec * fps).roundToInt().coerceAtLeast(24)

        val channelsByBoneId = LinkedHashMap<String, MutableList<AnimationChannel>>()
        val quatKeysByBoneId = LinkedHashMap<String, MutableList<QuaternionKeyframe>>()
        var transferredKeys = 0

        clip.tracks.forEach { trk ->
            val rawName = nodeIdToName[trk.targetNodeId] ?: trk.targetNodeId
            val entry = mapBySourceName[rawName] ?: mapByLower[rawName.lowercase()]
            val tgtBoneId = entry?.targetBoneId ?: return@forEach
            val boneChannels = channelsByBoneId.getOrPut(tgtBoneId) { ArrayList() }

            fun appendScalarChannel(prop: AnimationProperty, compIdx: Int, scaleVal: Float = 1f) {
                val existing = boneChannels.firstOrNull { it.property == prop }
                val kfs = ArrayList<AnimationKeyframe>(trk.timesSec.size)
                for (i in trk.timesSec.indices) {
                    val frame = 1f + trk.timesSec[i] * fps
                    val vOff = i * trk.componentsPerSample + compIdx
                    val v = trk.values.getOrElse(vOff) { 0f } * scaleVal
                    kfs += AnimationKeyframe(
                        id = "kf_ret_${UUID.randomUUID().toString().take(6)}",
                        frame = frame,
                        value = v,
                        interpolation = KeyframeInterpolationType.LINEAR
                    )
                    transferredKeys++
                }
                if (existing == null) {
                    boneChannels += AnimationChannel("ch_${UUID.randomUUID().toString().take(6)}", prop, keyframes = kfs)
                }
            }

            when (trk.property.lowercase()) {
                "translation" -> {
                    val isRootBone = entry.canonicalTag == HumanoidCanonicalBone.HIPS ||
                        targetArmatureObj.armatureData?.bones?.firstOrNull()?.id == tgtBoneId
                    if (isRootBone && profile.preserveRootMotion && trk.componentsPerSample >= 3) {
                        appendScalarChannel(AnimationProperty.LOC_X, 0, profile.hipHeightRatio)
                        appendScalarChannel(AnimationProperty.LOC_Y, 1, profile.hipHeightRatio)
                        appendScalarChannel(AnimationProperty.LOC_Z, 2, profile.hipHeightRatio)
                    }
                }
                "rotation_euler" -> if (trk.componentsPerSample >= 3) {
                    appendScalarChannel(AnimationProperty.ROT_X, 0)
                    appendScalarChannel(AnimationProperty.ROT_Y, 1)
                    appendScalarChannel(AnimationProperty.ROT_Z, 2)
                }
                "rotation" -> if (trk.componentsPerSample >= 4) {
                    val qList = quatKeysByBoneId.getOrPut(tgtBoneId) { ArrayList() }
                    val rxList = ArrayList<AnimationKeyframe>(trk.timesSec.size)
                    val ryList = ArrayList<AnimationKeyframe>(trk.timesSec.size)
                    val rzList = ArrayList<AnimationKeyframe>(trk.timesSec.size)
                    for (i in trk.timesSec.indices) {
                        val frame = 1f + trk.timesSec[i] * fps
                        val o = i * 4
                        val qx = trk.values.getOrElse(o) { 0f }
                        val qy = trk.values.getOrElse(o + 1) { 0f }
                        val qz = trk.values.getOrElse(o + 2) { 0f }
                        val qw = trk.values.getOrElse(o + 3) { 1f }
                        qList += QuaternionKeyframe("q_${UUID.randomUUID().toString().take(6)}", frame, qx, qy, qz, qw)
                        val (ex, ey, ez) = InterpolationEngine.quatToEulerDeg(Quat4(qx, qy, qz, qw))
                        rxList += AnimationKeyframe("krx_${i}_${UUID.randomUUID().toString().take(4)}", frame, ex, KeyframeInterpolationType.LINEAR)
                        ryList += AnimationKeyframe("kry_${i}_${UUID.randomUUID().toString().take(4)}", frame, ey, KeyframeInterpolationType.LINEAR)
                        rzList += AnimationKeyframe("krz_${i}_${UUID.randomUUID().toString().take(4)}", frame, ez, KeyframeInterpolationType.LINEAR)
                        transferredKeys += 3
                    }
                    boneChannels += AnimationChannel("ch_rx_${UUID.randomUUID().toString().take(5)}", AnimationProperty.ROT_X, keyframes = rxList)
                    boneChannels += AnimationChannel("ch_ry_${UUID.randomUUID().toString().take(5)}", AnimationProperty.ROT_Y, keyframes = ryList)
                    boneChannels += AnimationChannel("ch_rz_${UUID.randomUUID().toString().take(5)}", AnimationProperty.ROT_Z, keyframes = rzList)
                }
                "scale" -> if (trk.componentsPerSample >= 3) {
                    appendScalarChannel(AnimationProperty.SCALE_X, 0)
                    appendScalarChannel(AnimationProperty.SCALE_Y, 1)
                    appendScalarChannel(AnimationProperty.SCALE_Z, 2)
                }
            }
        }

        val targetBonesById = targetArmatureObj.armatureData?.bones?.associateBy { it.id }.orEmpty()
        val tracks = channelsByBoneId.map { (boneId, chs) ->
            val bName = targetBonesById[boneId]?.name ?: boneId
            val quats = quatKeysByBoneId[boneId].orEmpty()
            AnimationTrack(
                id = "trk_ret_${UUID.randomUUID().toString().take(6)}",
                name = bName,
                targetKind = AnimationTargetKind.BONE,
                targetObjectId = targetArmatureObj.id,
                targetBoneId = boneId,
                channels = chs,
                quatRotationKeys = quats,
                useQuaternionRotation = quats.isNotEmpty()
            )
        }

        val unmappedSource = profile.mappings.filter { it.targetBoneId == null }.map { it.sourceBoneName }
        val mappedTargetIds = profile.mappings.mapNotNull { it.targetBoneId }.toSet()
        val unmappedTarget = targetArmatureObj.armatureData?.bones
            ?.filter { it.id !in mappedTargetIds && it.isDeformBone }
            ?.map { it.name }.orEmpty()

        val warnings = ArrayList<String>()
        if (unmappedSource.isNotEmpty()) {
            warnings += "${unmappedSource.size} source bone(s) did not map: ${unmappedSource.take(5).joinToString()}"
        }
        if (abs(profile.hipHeightRatio - 1f) > 0.15f) {
            warnings += String.format(java.util.Locale.US, "Root translation scaled by %.2fx to match hip height.", profile.hipHeightRatio)
        }

        val clipOut = AnimationClipData(
            id = "clip_ret_${UUID.randomUUID().toString().take(6)}",
            name = "${clip.name} (Retargeted)",
            startFrame = 1,
            endFrame = endFrame,
            fps = targetFps,
            loopEnabled = true,
            tracks = tracks,
            layers = listOf(AnimationLayer("layer_base", "Base Layer"))
        )
        val report = RetargetingReport(
            profile = profile,
            mappedCount = profile.mappings.count { it.targetBoneId != null },
            unmappedSourceBones = unmappedSource,
            unmappedTargetBones = unmappedTarget,
            warnings = warnings,
            transferredKeyframes = transferredKeys
        )
        return clipOut to report
    }
}
