package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*

data class StateMachineEvalSnapshot(
    val nextStateMachine: AnimationStateMachine,
    val primaryClipId: String,
    val primaryFrame: Float,
    val secondaryClipId: String? = null,
    val secondaryFrame: Float = 1f,
    val blendWeight: Float = 0f,
    val statusText: String = ""
)

/**
 * Runtime Animation State Machine Engine handling parameter evaluation,
 * transitions, trigger consumption, and live crossfade blend weights.
 */
object AnimationStateMachineEngine {

    fun stepStateMachine(
        sm: AnimationStateMachine,
        clips: List<AnimationClipData>,
        elapsedTimeSec: Float
    ): StateMachineEvalSnapshot? {
        if (!sm.enabled || sm.states.isEmpty()) return null
        val clipMap = clips.associateBy { it.id }
        val activeState = sm.states.firstOrNull { it.id == sm.activeStateId }
            ?: sm.states.firstOrNull { it.id == sm.entryStateId }
            ?: sm.states.first()
        val activeClip = clipMap[activeState.clipId] ?: clips.firstOrNull() ?: return null

        val fps = activeClip.fps.coerceAtLeast(1).toFloat()
        val activeSpanFrames = (activeClip.endFrame - activeClip.startFrame).coerceAtLeast(1).toFloat()
        val rawFrames = elapsedTimeSec * fps * activeState.speed.coerceAtLeast(0.05f)
        val normalizedProgress = (rawFrames / activeSpanFrames).coerceAtLeast(0f)
        val primaryFrame = if (activeState.loop) {
            activeClip.startFrame + (rawFrames % activeSpanFrames)
        } else {
            (activeClip.startFrame + rawFrames).coerceAtMost(activeClip.endFrame.toFloat())
        }

        val paramsById = sm.parameters.associateBy { it.id }
        val outgoing = sm.transitions.filter { it.fromStateId == activeState.id }

        val matchedTransition = outgoing.firstOrNull { tr ->
            val exitOk = !tr.hasExitTime || (normalizedProgress % 1f) >= tr.exitTimeNormalized
            val condsOk = if (tr.conditions.isEmpty()) {
                tr.hasExitTime
            } else {
                tr.conditions.all { cond ->
                    val p = paramsById[cond.parameterId] ?: return@all false
                    when (cond.op) {
                        AnimComparisonOp.GREATER -> p.floatValue > cond.threshold
                        AnimComparisonOp.LESS -> p.floatValue < cond.threshold
                        AnimComparisonOp.EQUALS -> kotlin.math.abs(p.floatValue - cond.threshold) < 0.01f
                        AnimComparisonOp.TRUE -> p.boolValue
                        AnimComparisonOp.FALSE -> !p.boolValue
                        AnimComparisonOp.TRIGGERED -> p.triggerPending
                    }
                }
            }
            exitOk && condsOk
        }

        if (matchedTransition != null) {
            val targetState = sm.states.firstOrNull { it.id == matchedTransition.toStateId }
            val targetClip = targetState?.let { clipMap[it.clipId] }
            if (targetState != null && targetClip != null) {
                val consumedTriggerIds = matchedTransition.conditions
                    .filter { it.op == AnimComparisonOp.TRIGGERED }
                    .map { it.parameterId }.toSet()
                val updatedParams = sm.parameters.map { p ->
                    if (p.id in consumedTriggerIds) p.copy(triggerPending = false) else p
                }
                val blendDur = matchedTransition.blendDurationSec.coerceAtLeast(0.05f)
                val alpha = if (elapsedTimeSec >= blendDur) {
                    1.0f
                } else {
                    (elapsedTimeSec / blendDur).coerceIn(0f, 1f)
                }
                val updatedSm = sm.copy(
                    activeStateId = if (consumedTriggerIds.isNotEmpty() || alpha >= 0.99f) targetState.id else activeState.id,
                    parameters = updatedParams
                )
                return StateMachineEvalSnapshot(
                    nextStateMachine = updatedSm,
                    primaryClipId = activeClip.id,
                    primaryFrame = primaryFrame,
                    secondaryClipId = targetClip.id,
                    secondaryFrame = targetClip.startFrame.toFloat(),
                    blendWeight = alpha.coerceIn(0.35f, 1.0f),
                    statusText = "${activeState.name} -> ${targetState.name}"
                )
            }
        }

        return StateMachineEvalSnapshot(
            nextStateMachine = sm.copy(activeStateId = activeState.id),
            primaryClipId = activeClip.id,
            primaryFrame = primaryFrame,
            statusText = activeState.name
        )
    }

    fun blendEvaluatedScenes(
        base: AnimationEvaluationResult,
        target: AnimationEvaluationResult,
        alphaRaw: Float
    ): AnimationEvaluationResult {
        val w = alphaRaw.coerceIn(0f, 1f)
        if (w <= 1e-4f) return base
        if (w >= 0.999f) return target

        val tgtById = target.objects.associateBy { it.id }
        fun lerp(a: Float, b: Float) = a + (b - a) * w
        fun lerpD(a: Double, b: Double) = a + (b - a) * w.toDouble()

        val blendedObjects = base.objects.map { bo ->
            val to = tgtById[bo.id] ?: return@map bo
            val tr = Transform3D(
                locX = lerpD(bo.transform.locX, to.transform.locX),
                locY = lerpD(bo.transform.locY, to.transform.locY),
                locZ = lerpD(bo.transform.locZ, to.transform.locZ),
                rotX = lerp(bo.transform.rotX, to.transform.rotX),
                rotY = lerp(bo.transform.rotY, to.transform.rotY),
                rotZ = lerp(bo.transform.rotZ, to.transform.rotZ),
                scaleX = lerpD(bo.transform.scaleX, to.transform.scaleX),
                scaleY = lerpD(bo.transform.scaleY, to.transform.scaleY),
                scaleZ = lerpD(bo.transform.scaleZ, to.transform.scaleZ)
            )
            val arm = if (bo.armatureData != null && to.armatureData != null) {
                val tbMap = to.armatureData.bones.associateBy { it.id }
                bo.armatureData.copy(
                    bones = bo.armatureData.bones.map { b ->
                        val tb = tbMap[b.id] ?: return@map b
                        val qa = InterpolationEngine.eulerDegToQuat(b.poseRotX, b.poseRotY, b.poseRotZ)
                        val qb = InterpolationEngine.eulerDegToQuat(tb.poseRotX, tb.poseRotY, tb.poseRotZ)
                        val qOut = InterpolationEngine.slerpShortestPath(qa, qb, w)
                        val (rx, ry, rz) = InterpolationEngine.quatToEulerDeg(qOut)
                        b.copy(
                            poseLocX = lerp(b.poseLocX, tb.poseLocX),
                            poseLocY = lerp(b.poseLocY, tb.poseLocY),
                            poseLocZ = lerp(b.poseLocZ, tb.poseLocZ),
                            poseRotX = rx,
                            poseRotY = ry,
                            poseRotZ = rz,
                            poseScaleX = lerp(b.poseScaleX, tb.poseScaleX),
                            poseScaleY = lerp(b.poseScaleY, tb.poseScaleY),
                            poseScaleZ = lerp(b.poseScaleZ, tb.poseScaleZ),
                            ikFkBlend = lerp(b.ikFkBlend, tb.ikFkBlend)
                        )
                    }
                )
            } else bo.armatureData

            val skMap = to.shapeKeys.associateBy { it.id }
            val nextKeys = bo.shapeKeys.map { sk ->
                val tsk = skMap[sk.id] ?: sk
                sk.copy(weight = lerp(sk.weight, tsk.weight))
            }
            bo.copy(transform = tr, armatureData = arm, shapeKeys = nextKeys)
        }
        return base.copy(objects = blendedObjects)
    }
}
