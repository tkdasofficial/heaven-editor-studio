package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.rigging.BoneHierarchySolver
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Pure-JVM Animation Baking & Curve Cleanup Engine with non-destructive preview summaries.
 */
object AnimationBakingEngine {

    fun previewBake(
        clip: AnimationClipData,
        objects: List<SceneObject3D>,
        drivers: List<MechanicalDriverSpec>,
        operation: BakeOperationType,
        reductionTolerance: Float = 0.02f
    ): BakePreviewSummary {
        val (bakedClip, notes) = executeBakeInternal(clip, objects, drivers, operation, reductionTolerance)
        val origCount = countKeyframes(clip)
        val newCount = countKeyframes(bakedClip)
        val affectedTracks = bakedClip.tracks.size
        return BakePreviewSummary(
            operation = operation,
            affectedTracks = affectedTracks,
            originalKeyframeCount = origCount,
            resultingKeyframeCount = newCount,
            frameRangeStart = clip.startFrame,
            frameRangeEnd = clip.endFrame,
            maxErrorEstimate = if (operation == BakeOperationType.KEYFRAME_REDUCTION) reductionTolerance else 0f,
            notes = notes
        )
    }

    fun executeBake(
        clip: AnimationClipData,
        objects: List<SceneObject3D>,
        drivers: List<MechanicalDriverSpec>,
        operation: BakeOperationType,
        reductionTolerance: Float = 0.02f
    ): AnimationClipData {
        return executeBakeInternal(clip, objects, drivers, operation, reductionTolerance).first
    }

    private fun executeBakeInternal(
        clip: AnimationClipData,
        objects: List<SceneObject3D>,
        drivers: List<MechanicalDriverSpec>,
        operation: BakeOperationType,
        reductionTolerance: Float
    ): Pair<AnimationClipData, String> {
        return when (operation) {
            BakeOperationType.FLATTEN_LAYERS -> {
                val mergedTracks = flattenLayers(clip, objects)
                clip.copy(
                    tracks = mergedTracks,
                    layers = listOf(AnimationLayer("layer_base", "Base Layer"))
                ) to "Composited ${clip.layers.size} layer(s) into ${mergedTracks.size} flat tracks."
            }

            BakeOperationType.IK_TO_FK -> {
                val arm = objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE && it.armatureData != null }
                    ?: return clip to "No armature found."
                val armData = arm.armatureData!!
                val targetBones = armData.bones
                val step = 1
                val perBoneRot = targetBones.associate { it.id to ArrayList<Triple<Float, Float, Float>>() }
                val perBoneLoc = targetBones.associate { it.id to ArrayList<Triple<Float, Float, Float>>() }
                val frames = (clip.startFrame..clip.endFrame step step).toList()
                val rad2deg = (180.0 / PI).toFloat()
                for (f in frames) {
                    val eval = AnimationEvaluator.evaluateSceneAtFrame(clip, objects, emptyList(), f.toFloat(), syncPoseRegistry = false)
                    val evalArm = eval.objects.firstOrNull { it.id == arm.id }?.armatureData ?: armData
                    val solved = BoneHierarchySolver.solveArmature(evalArm, useRestPoseOnly = false)
                    targetBones.forEach { b ->
                        val restWorldB = solved.restWorldMatrices[b.id]
                        val poseWorldB = solved.poseWorldMatrices[b.id]
                        if (restWorldB != null && poseWorldB != null) {
                            val pRestInv = b.parentId?.let { solved.restInverseMatrices[it] }
                            val restLocalB = if (pRestInv != null) Math3D.multiply(pRestInv, restWorldB) else restWorldB
                            val pPoseW = b.parentId?.let { solved.poseWorldMatrices[it] }
                            val localPoseB = if (pPoseW != null) Math3D.multiply(BoneHierarchySolver.invertMatrix4(pPoseW), poseWorldB) else poseWorldB
                            val offsetMat = Math3D.multiply(BoneHierarchySolver.invertMatrix4(restLocalB), localPoseB)

                            val sx = sqrt(offsetMat[0] * offsetMat[0] + offsetMat[1] * offsetMat[1] + offsetMat[2] * offsetMat[2]).coerceAtLeast(1e-5f)
                            val sy = sqrt(offsetMat[4] * offsetMat[4] + offsetMat[5] * offsetMat[5] + offsetMat[6] * offsetMat[6]).coerceAtLeast(1e-5f)
                            val sz = sqrt(offsetMat[8] * offsetMat[8] + offsetMat[9] * offsetMat[9] + offsetMat[10] * offsetMat[10]).coerceAtLeast(1e-5f)
                            val r00 = offsetMat[0] / sx
                            val r10 = offsetMat[1] / sx
                            val r20 = offsetMat[2] / sx
                            val r11 = offsetMat[5] / sy
                            val r21 = offsetMat[6] / sy
                            val r12 = offsetMat[9] / sz
                            val r22 = offsetMat[10] / sz

                            val sinY = (-r20).coerceIn(-1f, 1f)
                            val ryRad = asin(sinY)
                            val cosY = cos(ryRad)
                            val rxRad: Float
                            val rzRad: Float
                            if (abs(cosY) > 1e-4f) {
                                rxRad = atan2(r21, r22)
                                rzRad = atan2(r10, r00)
                            } else {
                                rxRad = atan2(-r12, r11)
                                rzRad = 0f
                            }
                            perBoneRot[b.id]?.add(Triple(rxRad * rad2deg, ryRad * rad2deg, rzRad * rad2deg))
                            perBoneLoc[b.id]?.add(Triple(offsetMat[12], offsetMat[13], offsetMat[14]))
                        } else {
                            val eb = evalArm.bones.firstOrNull { it.id == b.id } ?: b
                            perBoneRot[b.id]?.add(Triple(eb.poseRotX, eb.poseRotY, eb.poseRotZ))
                            perBoneLoc[b.id]?.add(Triple(eb.poseLocX, eb.poseLocY, eb.poseLocZ))
                        }
                    }
                }
                val fkTracks = targetBones.map { b ->
                    val samples = perBoneRot[b.id].orEmpty()
                    val rxVals = InterpolationEngine.unwrapEulerSequence(samples.map { it.first })
                    val ryVals = InterpolationEngine.unwrapEulerSequence(samples.map { it.second })
                    val rzVals = InterpolationEngine.unwrapEulerSequence(samples.map { it.third })
                    val rxKeys = rxVals.mapIndexed { idx, v -> AnimationKeyframe("bfk_x_${b.id}_$idx", frames[idx].toFloat(), v, KeyframeInterpolationType.LINEAR) }
                    val ryKeys = ryVals.mapIndexed { idx, v -> AnimationKeyframe("bfk_y_${b.id}_$idx", frames[idx].toFloat(), v, KeyframeInterpolationType.LINEAR) }
                    val rzKeys = rzVals.mapIndexed { idx, v -> AnimationKeyframe("bfk_z_${b.id}_$idx", frames[idx].toFloat(), v, KeyframeInterpolationType.LINEAR) }
                    val fkBlendKeys = listOf(AnimationKeyframe("bfk_blend_${b.id}", clip.startFrame.toFloat(), 0f, KeyframeInterpolationType.STEPPED))
                    val channels = mutableListOf(
                        AnimationChannel("ch_rx_${b.id}", AnimationProperty.ROT_X, keyframes = rxKeys),
                        AnimationChannel("ch_ry_${b.id}", AnimationProperty.ROT_Y, keyframes = ryKeys),
                        AnimationChannel("ch_rz_${b.id}", AnimationProperty.ROT_Z, keyframes = rzKeys),
                        AnimationChannel("ch_ik_${b.id}", AnimationProperty.IK_FK_BLEND, keyframes = fkBlendKeys)
                    )
                    val locSamples = perBoneLoc[b.id].orEmpty()
                    if (locSamples.any { abs(it.first) > 1e-4f || abs(it.second) > 1e-4f || abs(it.third) > 1e-4f }) {
                        channels += AnimationChannel("ch_lx_${b.id}", AnimationProperty.LOC_X, keyframes = locSamples.mapIndexed { idx, l -> AnimationKeyframe("bfk_lx_${b.id}_$idx", frames[idx].toFloat(), l.first, KeyframeInterpolationType.LINEAR) })
                        channels += AnimationChannel("ch_ly_${b.id}", AnimationProperty.LOC_Y, keyframes = locSamples.mapIndexed { idx, l -> AnimationKeyframe("bfk_ly_${b.id}_$idx", frames[idx].toFloat(), l.second, KeyframeInterpolationType.LINEAR) })
                        channels += AnimationChannel("ch_lz_${b.id}", AnimationProperty.LOC_Z, keyframes = locSamples.mapIndexed { idx, l -> AnimationKeyframe("bfk_lz_${b.id}_$idx", frames[idx].toFloat(), l.third, KeyframeInterpolationType.LINEAR) })
                    }
                    AnimationTrack(
                        id = "trk_fk_${b.id}",
                        name = "${b.name} (FK Baked)",
                        targetKind = AnimationTargetKind.BONE,
                        targetObjectId = arm.id,
                        targetBoneId = b.id,
                        channels = channels
                    )
                }
                val nonArmTracks = clip.tracks.filter { it.targetObjectId != arm.id || it.targetKind != AnimationTargetKind.BONE }
                clip.copy(tracks = nonArmTracks + fkTracks) to "Baked ${fkTracks.size} IK/constrained bone chains to FK keys."
            }

            BakeOperationType.FK_TO_IK -> {
                val arm = objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE && it.armatureData != null }
                    ?: return clip to "No armature found."
                val armData = arm.armatureData!!
                val ikTargets = armData.bones.filter { it.ikTargetBoneId != null }.mapNotNull { it.ikTargetBoneId }.distinct()
                val tgtTracks = ikTargets.mapNotNull { tId ->
                    val tb = armData.bones.firstOrNull { it.id == tId } ?: return@mapNotNull null
                    val frames = (clip.startFrame..clip.endFrame step 2).toList()
                    val lx = ArrayList<AnimationKeyframe>(frames.size)
                    val ly = ArrayList<AnimationKeyframe>(frames.size)
                    val lz = ArrayList<AnimationKeyframe>(frames.size)
                    for (f in frames) {
                        val eval = AnimationEvaluator.evaluateSceneAtFrame(clip, objects, emptyList(), f.toFloat(), syncPoseRegistry = false)
                        val evalArm = eval.objects.firstOrNull { it.id == arm.id }?.armatureData ?: armData
                        val solved = BoneHierarchySolver.solveArmature(evalArm)
                        val mat = solved.poseWorldMatrices[tb.id]
                        lx += AnimationKeyframe("ikx_${f}", f.toFloat(), (mat?.getOrNull(12) ?: tb.headX) - tb.headX, KeyframeInterpolationType.LINEAR)
                        ly += AnimationKeyframe("iky_${f}", f.toFloat(), (mat?.getOrNull(13) ?: tb.headY) - tb.headY, KeyframeInterpolationType.LINEAR)
                        lz += AnimationKeyframe("ikz_${f}", f.toFloat(), (mat?.getOrNull(14) ?: tb.headZ) - tb.headZ, KeyframeInterpolationType.LINEAR)
                    }
                    AnimationTrack(
                        id = "trk_ik_$tId",
                        name = "${tb.name} (IK Baked)",
                        targetKind = AnimationTargetKind.BONE,
                        targetObjectId = arm.id,
                        targetBoneId = tb.id,
                        channels = listOf(
                            AnimationChannel("ch_ikx_$tId", AnimationProperty.LOC_X, keyframes = lx),
                            AnimationChannel("ch_iky_$tId", AnimationProperty.LOC_Y, keyframes = ly),
                            AnimationChannel("ch_ikz_$tId", AnimationProperty.LOC_Z, keyframes = lz)
                        )
                    )
                }
                clip.copy(tracks = clip.tracks + tgtTracks) to "Baked ${tgtTracks.size} IK target track(s) from FK pose."
            }

            BakeOperationType.BAKE_MECHANICAL_DRIVERS -> {
                if (drivers.isEmpty()) return clip to "No active mechanical drivers to bake."
                val frames = (clip.startFrame..clip.endFrame step 2).toList()
                val baked = ArrayList<AnimationTrack>()
                drivers.filter { it.enabled }.forEach { drv ->
                    val rx = ArrayList<AnimationKeyframe>(frames.size)
                    val ry = ArrayList<AnimationKeyframe>(frames.size)
                    val rz = ArrayList<AnimationKeyframe>(frames.size)
                    for (f in frames) {
                        val eval = AnimationEvaluator.evaluateSceneAtFrame(clip, objects, emptyList(), f.toFloat(), drivers = listOf(drv), syncPoseRegistry = false)
                        val obj = eval.objects.firstOrNull { it.id == drv.targetObjectId } ?: continue
                        if (drv.targetBoneId != null && obj.armatureData != null) {
                            val b = obj.armatureData.bones.firstOrNull { it.id == drv.targetBoneId } ?: continue
                            rx += AnimationKeyframe("mrx_${f}", f.toFloat(), b.poseRotX, KeyframeInterpolationType.LINEAR)
                            ry += AnimationKeyframe("mry_${f}", f.toFloat(), b.poseRotY, KeyframeInterpolationType.LINEAR)
                            rz += AnimationKeyframe("mrz_${f}", f.toFloat(), b.poseRotZ, KeyframeInterpolationType.LINEAR)
                        } else {
                            rx += AnimationKeyframe("mrx_${f}", f.toFloat(), obj.transform.rotX, KeyframeInterpolationType.LINEAR)
                            ry += AnimationKeyframe("mry_${f}", f.toFloat(), obj.transform.rotY, KeyframeInterpolationType.LINEAR)
                            rz += AnimationKeyframe("mrz_${f}", f.toFloat(), obj.transform.rotZ, KeyframeInterpolationType.LINEAR)
                        }
                    }
                    baked += AnimationTrack(
                        id = "trk_mech_${drv.id}",
                        name = "${drv.name} (Baked)",
                        targetKind = if (drv.targetBoneId != null) AnimationTargetKind.BONE else AnimationTargetKind.OBJECT,
                        targetObjectId = drv.targetObjectId,
                        targetBoneId = drv.targetBoneId,
                        channels = listOf(
                            AnimationChannel("ch_mrx_${drv.id}", AnimationProperty.ROT_X, keyframes = rx),
                            AnimationChannel("ch_mry_${drv.id}", AnimationProperty.ROT_Y, keyframes = ry),
                            AnimationChannel("ch_mrz_${drv.id}", AnimationProperty.ROT_Z, keyframes = rz)
                        )
                    )
                }
                clip.copy(tracks = clip.tracks + baked) to "Baked ${baked.size} mechanical driver tracks to keyframes."
            }

            BakeOperationType.BAKE_ROOT_MOTION -> {
                val arm = objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }
                    ?: return clip to "No root armature found."
                val frames = (clip.startFrame..clip.endFrame step 2).toList()
                val lx = ArrayList<AnimationKeyframe>(frames.size)
                val ly = ArrayList<AnimationKeyframe>(frames.size)
                val lz = ArrayList<AnimationKeyframe>(frames.size)
                for (f in frames) {
                    val eval = AnimationEvaluator.evaluateSceneAtFrame(clip, objects, emptyList(), f.toFloat(), syncPoseRegistry = false)
                    val disp = eval.rootMotionDisplacement
                    lx += AnimationKeyframe("rmx_$f", f.toFloat(), disp.first.toFloat(), KeyframeInterpolationType.LINEAR)
                    ly += AnimationKeyframe("rmy_$f", f.toFloat(), disp.second.toFloat(), KeyframeInterpolationType.LINEAR)
                    lz += AnimationKeyframe("rmz_$f", f.toFloat(), disp.third.toFloat(), KeyframeInterpolationType.LINEAR)
                }
                val rootTrk = AnimationTrack(
                    id = "trk_rm_${arm.id}",
                    name = "${arm.name} Root Motion",
                    targetKind = AnimationTargetKind.OBJECT,
                    targetObjectId = arm.id,
                    channels = listOf(
                        AnimationChannel("ch_rmx", AnimationProperty.LOC_X, keyframes = lx),
                        AnimationChannel("ch_rmy", AnimationProperty.LOC_Y, keyframes = ly),
                        AnimationChannel("ch_rmz", AnimationProperty.LOC_Z, keyframes = lz)
                    )
                )
                clip.copy(
                    tracks = clip.tracks + rootTrk,
                    rootMotionSettings = clip.rootMotionSettings.copy(enabled = false)
                ) to "Baked root motion displacement onto armature object transform keys."
            }

            BakeOperationType.KEYFRAME_REDUCTION -> {
                val nextTracks = clip.tracks.map { trk ->
                    trk.copy(channels = trk.channels.map { ch ->
                        ch.copy(keyframes = reduceKeyframesRdp(ch.keyframes, reductionTolerance))
                    })
                }
                clip.copy(tracks = nextTracks) to "Reduced redundant keys within ${reductionTolerance} error tolerance."
            }

            BakeOperationType.CURVE_SMOOTHING -> {
                val nextTracks = clip.tracks.map { trk ->
                    trk.copy(channels = trk.channels.map { ch ->
                        ch.copy(keyframes = smoothKeyframes(ch.keyframes, factor = 0.45f))
                    })
                }
                clip.copy(tracks = nextTracks) to "Applied weighted curve smoothing while anchoring endpoints."
            }

            BakeOperationType.JITTER_REMOVAL -> {
                val nextTracks = clip.tracks.map { trk ->
                    trk.copy(channels = trk.channels.map { ch ->
                        ch.copy(keyframes = removeJitter(ch.keyframes))
                    })
                }
                clip.copy(tracks = nextTracks) to "Filtered high-frequency capture noise / jitter across curves."
            }

            BakeOperationType.EULER_UNWRAP -> {
                val nextTracks = clip.tracks.map { trk ->
                    trk.copy(channels = trk.channels.map { ch ->
                        if (ch.property == AnimationProperty.ROT_X || ch.property == AnimationProperty.ROT_Y || ch.property == AnimationProperty.ROT_Z) {
                            val sorted = ch.keyframes.sortedBy { it.frame }
                            val unwrapped = InterpolationEngine.unwrapEulerSequence(sorted.map { it.value })
                            ch.copy(keyframes = sorted.mapIndexed { i, k -> k.copy(value = unwrapped[i]) })
                        } else ch
                    })
                }
                clip.copy(tracks = nextTracks) to "Unwrapped 360° Euler branch discontinuities on rotation channels."
            }
        }
    }

    private fun flattenLayers(clip: AnimationClipData, objects: List<SceneObject3D>): List<AnimationTrack> {
        val allTracks = clip.tracks + clip.layers.flatMap { it.tracks }
        val keys = allTracks.map { Triple(it.targetKind, it.targetObjectId, it.targetBoneId) }.distinct()
        val frames = (clip.startFrame..clip.endFrame step 2).toList()
        val outTracks = ArrayList<AnimationTrack>()

        for ((kind, objId, boneId) in keys) {
            val matching = allTracks.filter { it.targetKind == kind && it.targetObjectId == objId && it.targetBoneId == boneId }
            val props = matching.flatMap { it.channels.map { c -> c.property to c.subTargetId } }.distinct()
            val outChannels = props.map { (prop, subId) ->
                val sampled = frames.map { f ->
                    val eval = AnimationEvaluator.evaluateSceneAtFrame(clip, objects, emptyList(), f.toFloat(), syncPoseRegistry = false)
                    val evalObj = eval.objects.firstOrNull { it.id == objId }
                    val v = when (kind) {
                        AnimationTargetKind.OBJECT -> when (prop) {
                            AnimationProperty.LOC_X -> evalObj?.transform?.locX?.toFloat() ?: 0f
                            AnimationProperty.LOC_Y -> evalObj?.transform?.locY?.toFloat() ?: 0f
                            AnimationProperty.LOC_Z -> evalObj?.transform?.locZ?.toFloat() ?: 0f
                            AnimationProperty.ROT_X -> evalObj?.transform?.rotX ?: 0f
                            AnimationProperty.ROT_Y -> evalObj?.transform?.rotY ?: 0f
                            AnimationProperty.ROT_Z -> evalObj?.transform?.rotZ ?: 0f
                            AnimationProperty.SCALE_X -> evalObj?.transform?.scaleX?.toFloat() ?: 1f
                            AnimationProperty.SCALE_Y -> evalObj?.transform?.scaleY?.toFloat() ?: 1f
                            AnimationProperty.SCALE_Z -> evalObj?.transform?.scaleZ?.toFloat() ?: 1f
                            else -> 0f
                        }
                        AnimationTargetKind.BONE -> {
                            val b = evalObj?.armatureData?.bones?.firstOrNull { it.id == boneId }
                            when (prop) {
                                AnimationProperty.LOC_X -> b?.poseLocX ?: 0f
                                AnimationProperty.LOC_Y -> b?.poseLocY ?: 0f
                                AnimationProperty.LOC_Z -> b?.poseLocZ ?: 0f
                                AnimationProperty.ROT_X -> b?.poseRotX ?: 0f
                                AnimationProperty.ROT_Y -> b?.poseRotY ?: 0f
                                AnimationProperty.ROT_Z -> b?.poseRotZ ?: 0f
                                AnimationProperty.SCALE_X -> b?.poseScaleX ?: 1f
                                AnimationProperty.SCALE_Y -> b?.poseScaleY ?: 1f
                                AnimationProperty.SCALE_Z -> b?.poseScaleZ ?: 1f
                                AnimationProperty.IK_FK_BLEND -> b?.ikFkBlend ?: 1f
                                else -> 0f
                            }
                        }
                        AnimationTargetKind.SHAPE_KEY -> evalObj?.shapeKeys?.firstOrNull { it.id == subId || it.name == subId }?.weight ?: 0f
                        else -> 0f
                    }
                    AnimationKeyframe("flat_${f}_${prop.name}", f.toFloat(), v, KeyframeInterpolationType.LINEAR)
                }
                AnimationChannel("ch_flat_${prop.name}_${UUID.randomUUID().toString().take(4)}", prop, subId, keyframes = reduceKeyframesRdp(sampled, 0.005f))
            }
            outTracks += AnimationTrack(
                id = "trk_flat_${UUID.randomUUID().toString().take(6)}",
                name = matching.first().name,
                targetKind = kind,
                targetObjectId = objId,
                targetBoneId = boneId,
                channels = outChannels
            )
        }
        return outTracks
    }

    /**
     * Ramer-Douglas-Peucker curve simplification preserving curve fidelity within tolerance.
     */
    fun reduceKeyframesRdp(keys: List<AnimationKeyframe>, epsilon: Float): List<AnimationKeyframe> {
        val sorted = keys.sortedBy { it.frame }
        if (sorted.size <= 2) return sorted
        val keep = BooleanArray(sorted.size)
        keep[0] = true
        keep[sorted.lastIndex] = true

        fun rdp(start: Int, end: Int) {
            if (end - start <= 1) return
            val k0 = sorted[start]
            val k1 = sorted[end]
            val dx = (k1.frame - k0.frame).coerceAtLeast(1e-5f)
            var maxDist = 0f
            var splitIdx = -1
            for (i in start + 1 until end) {
                val u = (sorted[i].frame - k0.frame) / dx
                val expected = k0.value + (k1.value - k0.value) * u
                val err = abs(sorted[i].value - expected)
                if (err > maxDist) {
                    maxDist = err
                    splitIdx = i
                }
            }
            if (maxDist > epsilon && splitIdx > 0) {
                keep[splitIdx] = true
                rdp(start, splitIdx)
                rdp(splitIdx, end)
            }
        }
        rdp(0, sorted.lastIndex)
        return sorted.filterIndexed { i, _ -> keep[i] }
    }

    fun smoothKeyframes(keys: List<AnimationKeyframe>, factor: Float = 0.4f): List<AnimationKeyframe> {
        val sorted = keys.sortedBy { it.frame }
        if (sorted.size <= 2) return sorted
        val w = factor.coerceIn(0f, 1f)
        return sorted.mapIndexed { idx, k ->
            if (idx == 0 || idx == sorted.lastIndex) k
            else {
                val avg = (sorted[idx - 1].value + 2f * k.value + sorted[idx + 1].value) * 0.25f
                k.copy(value = k.value + (avg - k.value) * w)
            }
        }
    }

    fun removeJitter(keys: List<AnimationKeyframe>): List<AnimationKeyframe> {
        val sorted = keys.sortedBy { it.frame }
        if (sorted.size <= 4) return sorted
        // 5-tap median + light binomial pass to remove isolated jitter spikes cleanly
        val medianPassed = sorted.mapIndexed { idx, k ->
            if (idx <= 1 || idx >= sorted.lastIndex - 1) k
            else {
                val window = listOf(sorted[idx - 1].value, k.value, sorted[idx + 1].value).sorted()
                k.copy(value = window[1])
            }
        }
        return smoothKeyframes(medianPassed, 0.3f)
    }

    private fun countKeyframes(clip: AnimationClipData): Int {
        val baseCount = clip.tracks.sumOf { t -> t.channels.sumOf { it.keyframes.size } + t.quatRotationKeys.size }
        val layerCount = clip.layers.sumOf { l -> l.tracks.sumOf { t -> t.channels.sumOf { it.keyframes.size } } }
        return baseCount + layerCount
    }
}
