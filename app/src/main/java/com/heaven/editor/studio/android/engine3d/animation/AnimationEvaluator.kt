package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry
import kotlin.math.*

data class AnimationEvaluationResult(
    val objects: List<SceneObject3D>,
    val materials: List<MaterialSlot3D>,
    val triggeredEvents: List<AnimationEvent> = emptyList(),
    val rootMotionDisplacement: Triple<Double, Double, Double> = Triple(0.0, 0.0, 0.0)
)

/**
 * Master Phase 6 Animation Evaluator.
 * Evaluates Object TRS, Bone TRS + Quaternion SLERP + IK/FK blend, Light & Camera properties,
 * Material properties, Shape Key / Morph weights, stacked Override/Additive Layers + Bone Masks,
 * Lip-Sync Viseme tracks, Root Motion, and Mechanical Drivers, and syncs RigRenderPoseRegistry.
 */
object AnimationEvaluator {

    fun evaluateSceneAtFrame(
        clip: AnimationClipData?,
        objects: List<SceneObject3D>,
        materials: List<MaterialSlot3D>,
        frame: Float,
        legacyKeyframes: List<Keyframe3D> = emptyList(),
        drivers: List<MechanicalDriverSpec> = emptyList(),
        previousFrame: Float? = null,
        syncPoseRegistry: Boolean = true
    ): AnimationEvaluationResult {
        val hasClipWork = clip != null && (
            clip.tracks.isNotEmpty() ||
                clip.layers.isNotEmpty() ||
                clip.visemeTracks.isNotEmpty() ||
                clip.events.isNotEmpty() ||
                clip.rootMotionSettings.enabled
            )
        if (!hasClipWork && legacyKeyframes.isEmpty() && drivers.isEmpty()) {
            if (syncPoseRegistry) {
                RigRenderPoseRegistry.syncScene(objects)
            }
            return AnimationEvaluationResult(objects = objects, materials = materials)
        }

        var workingObjs = objects
        var workingMats = materials
        var eventsOut: ArrayList<AnimationEvent>? = null
        var rootDisp = Triple(0.0, 0.0, 0.0)

        // 1. Legacy simple Keyframe3D support when clip tracks don't cover an object
        if (legacyKeyframes.isNotEmpty()) {
            val trackedObjectTargets = clip?.tracks
                ?.filter { it.targetKind == AnimationTargetKind.OBJECT }
                ?.mapTo(HashSet()) { it.targetObjectId }
                ?: emptySet()
            val byObj = legacyKeyframes.groupBy { it.objectId }
            workingObjs = workingObjs.map { obj ->
                if (obj.id in trackedObjectTargets) obj
                else {
                    val kfs = byObj[obj.id]
                    if (kfs.isNullOrEmpty()) obj
                    else obj.copy(transform = evaluateLegacyKeyframes(kfs, frame, obj.transform))
                }
            }
        }

        // 2. Evaluate base clip tracks
        var driverOverrides: HashMap<String, Float>? = null
        fun ensureDriverOverrides(): MutableMap<String, Float> {
            return driverOverrides ?: HashMap<String, Float>().also { driverOverrides = it }
        }
        if (clip != null) {
            if (clip.tracks.isNotEmpty()) {
                val baseResult = applyTrackSet(
                    tracks = clip.tracks,
                    objects = workingObjs,
                    materials = workingMats,
                    frame = frame,
                    blendMode = AnimationBlendMode.OVERRIDE,
                    layerWeight = 1.0f,
                    boneMask = null,
                    driverOverridesOut = ::ensureDriverOverrides
                )
                workingObjs = baseResult.first
                workingMats = baseResult.second
            }

            // 3. Evaluate stacked layers (respecting solo / mute / weight / OVERRIDE vs ADDITIVE / bone masks)
            if (clip.layers.isNotEmpty()) {
                var anySolo = false
                for (i in clip.layers.indices) {
                    if (clip.layers[i].solo) {
                        anySolo = true
                        break
                    }
                }
                for (i in clip.layers.indices) {
                    val layer = clip.layers[i]
                    if (layer.tracks.isEmpty()) continue
                    if (layer.muted || (anySolo && !layer.solo)) continue
                    if (layer.weight <= 1e-4f) continue
                    val res = applyTrackSet(
                        tracks = layer.tracks,
                        objects = workingObjs,
                        materials = workingMats,
                        frame = frame,
                        blendMode = layer.blendMode,
                        layerWeight = layer.weight.coerceIn(0f, 1f),
                        boneMask = layer.boneMask,
                        driverOverridesOut = ::ensureDriverOverrides
                    )
                    workingObjs = res.first
                    workingMats = res.second
                }
            }

            // 4. Lip-sync Viseme tracks
            if (clip.visemeTracks.isNotEmpty()) {
                workingObjs = applyVisemeTracks(workingObjs, clip.visemeTracks, frame)
            }

            // 5. Root motion extraction
            if (clip.rootMotionSettings.enabled) {
                val rm = applyRootMotion(workingObjs, clip, frame)
                workingObjs = rm.first
                rootDisp = rm.second
            }

            // 6. Animation Events in window
            if (clip.events.isNotEmpty()) {
                for (i in clip.events.indices) {
                    val ev = clip.events[i]
                    val hit = if (previousFrame != null && previousFrame <= frame) {
                        ev.frame > previousFrame && ev.frame <= frame
                    } else {
                        abs(ev.frame - frame) < 0.5f
                    }
                    if (hit) {
                        (eventsOut ?: ArrayList<AnimationEvent>().also { eventsOut = it }).add(ev)
                    }
                }
            }
        }

        // 7. Mechanical / Vehicle Drivers
        if (drivers.isNotEmpty()) {
            val startF = clip?.startFrame ?: 1
            val fps = clip?.fps ?: 24
            workingObjs = MechanicalAnimationEngine.evaluateMechanicalDrivers(
                objects = workingObjs,
                drivers = drivers,
                frame = frame,
                startFrame = startF,
                fps = fps,
                driverChannelOverrides = driverOverrides ?: emptyMap()
            )
        }

        if (syncPoseRegistry) {
            RigRenderPoseRegistry.syncScene(workingObjs)
        }

        return AnimationEvaluationResult(
            objects = workingObjs,
            materials = workingMats,
            triggeredEvents = eventsOut ?: emptyList(),
            rootMotionDisplacement = rootDisp
        )
    }

    private fun applyTrackSet(
        tracks: List<AnimationTrack>,
        objects: List<SceneObject3D>,
        materials: List<MaterialSlot3D>,
        frame: Float,
        blendMode: AnimationBlendMode,
        layerWeight: Float,
        boneMask: BoneMask?,
        driverOverridesOut: () -> MutableMap<String, Float>
    ): Pair<List<SceneObject3D>, List<MaterialSlot3D>> {
        if (tracks.isEmpty()) return objects to materials

        var anyChannelSolo = false
        var hasAnyActiveTrack = false
        for (ti in tracks.indices) {
            val t = tracks[ti]
            if (t.muted) continue
            if (t.quatRotationKeys.isNotEmpty()) hasAnyActiveTrack = true
            val chs = t.channels
            for (ci in chs.indices) {
                val ch = chs[ci]
                if (ch.solo) anyChannelSolo = true
                if (!ch.muted) hasAnyActiveTrack = true
            }
        }
        if (!hasAnyActiveTrack) return objects to materials

        val objMap = HashMap<String, SceneObject3D>(objects.size * 2)
        for (i in objects.indices) {
            val o = objects[i]
            objMap[o.id] = o
        }
        var matMap: HashMap<String, MaterialSlot3D>? = null
        var objsDirty = false
        var matsDirty = false

        fun combineF(baseVal: Float, trackVal: Float, additiveNeutral: Float = 0f): Float {
            return when (blendMode) {
                AnimationBlendMode.OVERRIDE -> baseVal + (trackVal - baseVal) * layerWeight
                AnimationBlendMode.ADDITIVE -> baseVal + (trackVal - additiveNeutral) * layerWeight
            }
        }

        fun combineD(baseVal: Double, trackVal: Float, additiveNeutral: Double = 0.0): Double {
            return when (blendMode) {
                AnimationBlendMode.OVERRIDE -> baseVal + (trackVal.toDouble() - baseVal) * layerWeight.toDouble()
                AnimationBlendMode.ADDITIVE -> baseVal + (trackVal.toDouble() - additiveNeutral) * layerWeight.toDouble()
            }
        }

        for (ti in tracks.indices) {
            val track = tracks[ti]
            if (track.muted) continue
            val chs = track.channels
            var hasActiveCh = false
            for (ci in chs.indices) {
                val ch = chs[ci]
                if (!ch.muted && (!anyChannelSolo || ch.solo)) {
                    hasActiveCh = true
                    break
                }
            }
            if (!hasActiveCh && track.quatRotationKeys.isEmpty()) continue

            when (track.targetKind) {
                AnimationTargetKind.OBJECT,
                AnimationTargetKind.CAMERA,
                AnimationTargetKind.LIGHT -> {
                    val obj = objMap[track.targetObjectId] ?: continue
                    var tr = obj.transform
                    var lp = obj.lightProps
                    var cp = obj.cameraProps

                    if (track.useQuaternionRotation && track.quatRotationKeys.isNotEmpty()) {
                        val q = InterpolationEngine.evaluateQuaternionKeys(track.quatRotationKeys, frame)
                        if (q != null) {
                            val baseQ = InterpolationEngine.eulerDegToQuat(tr.rotX, tr.rotY, tr.rotZ)
                            val finalQ = if (blendMode == AnimationBlendMode.OVERRIDE) {
                                InterpolationEngine.slerpShortestPath(baseQ, q, layerWeight)
                            } else {
                                val (rx, ry, rz) = InterpolationEngine.quatToEulerDeg(q)
                                InterpolationEngine.eulerDegToQuat(tr.rotX + rx * layerWeight, tr.rotY + ry * layerWeight, tr.rotZ + rz * layerWeight)
                            }
                            val (rx, ry, rz) = InterpolationEngine.quatToEulerDeg(finalQ)
                            tr = tr.copy(rotX = rx, rotY = ry, rotZ = rz)
                        }
                    }

                    for (ci in chs.indices) {
                        val ch = chs[ci]
                        if (ch.muted || (anyChannelSolo && !ch.solo)) continue
                        val curDefault = currentObjPropValue(obj, ch.property)
                        val v = InterpolationEngine.evaluateChannel(ch, frame, curDefault)
                        when (ch.property) {
                            AnimationProperty.LOC_X -> tr = tr.copy(locX = combineD(tr.locX, v))
                            AnimationProperty.LOC_Y -> tr = tr.copy(locY = combineD(tr.locY, v))
                            AnimationProperty.LOC_Z -> tr = tr.copy(locZ = combineD(tr.locZ, v))
                            AnimationProperty.ROT_X -> tr = tr.copy(rotX = combineF(tr.rotX, v))
                            AnimationProperty.ROT_Y -> tr = tr.copy(rotY = combineF(tr.rotY, v))
                            AnimationProperty.ROT_Z -> tr = tr.copy(rotZ = combineF(tr.rotZ, v))
                            AnimationProperty.SCALE_X -> tr = tr.copy(scaleX = combineD(tr.scaleX, v, 1.0))
                            AnimationProperty.SCALE_Y -> tr = tr.copy(scaleY = combineD(tr.scaleY, v, 1.0))
                            AnimationProperty.SCALE_Z -> tr = tr.copy(scaleZ = combineD(tr.scaleZ, v, 1.0))
                            AnimationProperty.LIGHT_INTENSITY -> lp = lp?.let { it.copy(intensity = combineF(it.intensity, v).coerceAtLeast(0f)) }
                            AnimationProperty.LIGHT_COLOR_R -> lp = lp?.let { it.copy(colorArgb = replaceColorChannel(it.colorArgb, 16, combineF(colorChannel(it.colorArgb, 16), v))) }
                            AnimationProperty.LIGHT_COLOR_G -> lp = lp?.let { it.copy(colorArgb = replaceColorChannel(it.colorArgb, 8, combineF(colorChannel(it.colorArgb, 8), v))) }
                            AnimationProperty.LIGHT_COLOR_B -> lp = lp?.let { it.copy(colorArgb = replaceColorChannel(it.colorArgb, 0, combineF(colorChannel(it.colorArgb, 0), v))) }
                            AnimationProperty.CAMERA_FOV -> cp = cp?.let { it.copy(fovDeg = combineF(it.fovDeg, v).coerceIn(10f, 150f)) }
                            AnimationProperty.CAMERA_FOCAL_MM -> cp = cp?.let { it.copy(focalLengthMm = combineF(it.focalLengthMm, v).coerceIn(8f, 300f)) }
                            else -> Unit
                        }
                    }
                    objMap[obj.id] = obj.copy(transform = tr, lightProps = lp, cameraProps = cp)
                    objsDirty = true
                }

                AnimationTargetKind.BONE -> {
                    val armObj = objMap[track.targetObjectId] ?: continue
                    val arm = armObj.armatureData ?: continue
                    val boneId = track.targetBoneId ?: continue
                    if (boneMask != null) {
                        val allowed = PoseAndCharacterEngine.resolveBonesForMask(arm, boneMask)
                        if (boneId !in allowed) continue
                    }
                    val targetIdx = arm.bones.indexOfFirst { it.id == boneId }
                    if (targetIdx < 0) continue
                    var nb = arm.bones[targetIdx]
                    if (track.useQuaternionRotation && track.quatRotationKeys.isNotEmpty()) {
                        val q = InterpolationEngine.evaluateQuaternionKeys(track.quatRotationKeys, frame)
                        if (q != null) {
                            val baseQ = InterpolationEngine.eulerDegToQuat(nb.poseRotX, nb.poseRotY, nb.poseRotZ)
                            val finalQ = InterpolationEngine.slerpShortestPath(baseQ, q, layerWeight)
                            val (rx, ry, rz) = InterpolationEngine.quatToEulerDeg(finalQ)
                            nb = nb.copy(poseRotX = rx, poseRotY = ry, poseRotZ = rz)
                        }
                    }
                    for (ci in chs.indices) {
                        val ch = chs[ci]
                        if (ch.muted || (anyChannelSolo && !ch.solo)) continue
                        val defVal = currentBonePropValue(nb, ch.property)
                        val v = InterpolationEngine.evaluateChannel(ch, frame, defVal)
                        nb = when (ch.property) {
                            AnimationProperty.LOC_X -> nb.copy(poseLocX = combineF(nb.poseLocX, v))
                            AnimationProperty.LOC_Y -> nb.copy(poseLocY = combineF(nb.poseLocY, v))
                            AnimationProperty.LOC_Z -> nb.copy(poseLocZ = combineF(nb.poseLocZ, v))
                            AnimationProperty.ROT_X -> nb.copy(poseRotX = combineF(nb.poseRotX, v))
                            AnimationProperty.ROT_Y -> nb.copy(poseRotY = combineF(nb.poseRotY, v))
                            AnimationProperty.ROT_Z -> nb.copy(poseRotZ = combineF(nb.poseRotZ, v))
                            AnimationProperty.SCALE_X -> nb.copy(poseScaleX = combineF(nb.poseScaleX, v, 1f))
                            AnimationProperty.SCALE_Y -> nb.copy(poseScaleY = combineF(nb.poseScaleY, v, 1f))
                            AnimationProperty.SCALE_Z -> nb.copy(poseScaleZ = combineF(nb.poseScaleZ, v, 1f))
                            AnimationProperty.IK_FK_BLEND -> nb.copy(ikFkBlend = combineF(nb.ikFkBlend, v).coerceIn(0f, 1f))
                            else -> nb
                        }
                    }
                    val updatedBones = ArrayList<Bone3D>(arm.bones).apply { set(targetIdx, nb) }
                    objMap[armObj.id] = armObj.copy(armatureData = arm.copy(bones = updatedBones, isPoseTesting = true))
                    objsDirty = true
                }

                AnimationTargetKind.SHAPE_KEY -> {
                    val meshObj = objMap[track.targetObjectId] ?: continue
                    if (meshObj.shapeKeys.isEmpty()) continue
                    val nextKeys = meshObj.shapeKeys.map { sk ->
                        var matched: AnimationChannel? = null
                        for (ci in chs.indices) {
                            val c = chs[ci]
                            if (!c.muted && (!anyChannelSolo || c.solo) &&
                                c.property == AnimationProperty.SHAPE_KEY_WEIGHT &&
                                (c.subTargetId == sk.id || c.subTargetId == sk.name)
                            ) {
                                matched = c
                                break
                            }
                        }
                        if (matched == null) sk
                        else {
                            val v = InterpolationEngine.evaluateChannel(matched, frame, sk.weight)
                            sk.copy(weight = combineF(sk.weight, v).coerceIn(sk.minWeight, sk.maxWeight))
                        }
                    }
                    objMap[meshObj.id] = meshObj.copy(shapeKeys = nextKeys)
                    objsDirty = true
                }

                AnimationTargetKind.MATERIAL -> {
                    val mm = matMap ?: HashMap<String, MaterialSlot3D>(materials.size * 2).apply {
                        for (i in materials.indices) put(materials[i].id, materials[i])
                    }.also { matMap = it }
                    val mat = mm[track.targetObjectId] ?: continue
                    var nextMat = mat
                    for (ci in chs.indices) {
                        val ch = chs[ci]
                        if (ch.muted || (anyChannelSolo && !ch.solo)) continue
                        val v = InterpolationEngine.evaluateChannel(ch, frame, currentMatPropValue(nextMat, ch.property))
                        nextMat = when (ch.property) {
                            AnimationProperty.MATERIAL_METALLIC -> nextMat.copy(metallic = combineF(nextMat.metallic, v).coerceIn(0f, 1f))
                            AnimationProperty.MATERIAL_ROUGHNESS -> nextMat.copy(roughness = combineF(nextMat.roughness, v).coerceIn(0.02f, 1f))
                            AnimationProperty.MATERIAL_ALPHA -> nextMat.copy(alpha = combineF(nextMat.alpha, v, 1f).coerceIn(0f, 1f))
                            AnimationProperty.MATERIAL_EMISSION -> nextMat.copy(emissionStrength = combineF(nextMat.emissionStrength, v).coerceAtLeast(0f))
                            else -> nextMat
                        }
                    }
                    mm[mat.id] = nextMat
                    matsDirty = true
                }

                AnimationTargetKind.MECHANICAL -> {
                    val out = driverOverridesOut()
                    for (ci in chs.indices) {
                        val ch = chs[ci]
                        if (ch.muted || (anyChannelSolo && !ch.solo)) continue
                        val key = ch.subTargetId ?: track.targetObjectId
                        val v = InterpolationEngine.evaluateChannel(ch, frame, 0f)
                        out[key] = v
                    }
                }
            }
        }

        val outObjs = if (objsDirty) objects.map { objMap[it.id] ?: it } else objects
        val outMats = if (matsDirty && matMap != null) materials.map { matMap!![it.id] ?: it } else materials
        return outObjs to outMats
    }

    private fun applyVisemeTracks(
        objects: List<SceneObject3D>,
        visemeTracks: List<VisemeTrack>,
        frame: Float
    ): List<SceneObject3D> {
        val byObj = visemeTracks.filter { !it.muted && it.keys.isNotEmpty() }.associateBy { it.targetObjectId }
        if (byObj.isEmpty()) return objects

        return objects.map { obj ->
            val vt = byObj[obj.id]
            val boundVt = if (vt == null && obj.kind == ObjectKind3D.MESH && obj.rigBinding != null) {
                byObj[obj.rigBinding.armatureObjectId]
            } else vt
            val activeVt = boundVt ?: return@map obj

            val (jawW, smileW, puckerW) = FacialAndLipSyncEngine.evaluateVisemeWeightsAtFrame(activeVt, frame)
            var next = obj
            if (next.shapeKeys.isNotEmpty()) {
                val keys = next.shapeKeys.map { sk ->
                    val l = sk.name.lowercase()
                    when {
                        "jaw" in l || "open" in l -> sk.copy(weight = maxOf(sk.weight, jawW).coerceIn(sk.minWeight, sk.maxWeight))
                        "smile" in l -> sk.copy(weight = maxOf(sk.weight, smileW).coerceIn(sk.minWeight, sk.maxWeight))
                        "pucker" in l || "oo" in l -> sk.copy(weight = maxOf(sk.weight, puckerW).coerceIn(sk.minWeight, sk.maxWeight))
                        else -> sk
                    }
                }
                next = next.copy(shapeKeys = keys)
            }
            if (next.kind == ObjectKind3D.ARMATURE && next.armatureData != null) {
                val arm = next.armatureData
                val bones = arm.bones.map { b ->
                    if ("jaw" in b.name.lowercase()) b.copy(poseRotX = b.poseRotX + jawW * 26f) else b
                }
                next = next.copy(armatureData = arm.copy(bones = bones, isPoseTesting = true))
            }
            next
        }
    }

    private fun applyRootMotion(
        objects: List<SceneObject3D>,
        clip: AnimationClipData,
        frame: Float
    ): Pair<List<SceneObject3D>, Triple<Double, Double, Double>> {
        val rm = clip.rootMotionSettings
        val rootBoneTrack = clip.tracks.firstOrNull { trk ->
            trk.targetKind == AnimationTargetKind.BONE &&
                (rm.rootBoneId == null || trk.targetBoneId == rm.rootBoneId)
        } ?: return objects to Triple(0.0, 0.0, 0.0)

        val locXCh = rootBoneTrack.channels.firstOrNull { it.property == AnimationProperty.LOC_X }
        val locYCh = rootBoneTrack.channels.firstOrNull { it.property == AnimationProperty.LOC_Y }
        val locZCh = rootBoneTrack.channels.firstOrNull { it.property == AnimationProperty.LOC_Z }

        val startF = clip.startFrame.toFloat()
        val dx = if (rm.extractHorizontalTranslation && locXCh != null) {
            (InterpolationEngine.evaluateChannel(locXCh, frame, 0f) - InterpolationEngine.evaluateChannel(locXCh, startF, 0f)).toDouble() * rm.strideScale
        } else 0.0
        val dy = if (rm.extractVerticalTranslation && locYCh != null) {
            (InterpolationEngine.evaluateChannel(locYCh, frame, 0f) - InterpolationEngine.evaluateChannel(locYCh, startF, 0f)).toDouble() * rm.strideScale
        } else 0.0
        val dz = if (rm.extractHorizontalTranslation && locZCh != null) {
            (InterpolationEngine.evaluateChannel(locZCh, frame, 0f) - InterpolationEngine.evaluateChannel(locZCh, startF, 0f)).toDouble() * rm.strideScale
        } else 0.0

        val updated = if (rm.applyOffsetToArmatureObject) {
            objects.map { obj ->
                if (obj.id != rootBoneTrack.targetObjectId) obj
                else obj.copy(
                    transform = obj.transform.copy(
                        locX = dx,
                        locY = obj.transform.locY + dy,
                        locZ = dz
                    ),
                    armatureData = obj.armatureData?.let { arm ->
                        arm.copy(bones = arm.bones.map { b ->
                            if (b.id != rootBoneTrack.targetBoneId) b
                            else b.copy(
                                poseLocX = if (rm.extractHorizontalTranslation) 0f else b.poseLocX,
                                poseLocY = if (rm.extractVerticalTranslation) 0f else b.poseLocY,
                                poseLocZ = if (rm.extractHorizontalTranslation) 0f else b.poseLocZ
                            )
                        })
                    }
                )
            }
        } else objects

        return updated to Triple(dx, dy, dz)
    }

    private fun evaluateLegacyKeyframes(kfs: List<Keyframe3D>, frame: Float, fallback: Transform3D): Transform3D {
        val sorted = if (kfs.size > 1) kfs.sortedBy { it.frame } else kfs
        val prev = sorted.lastOrNull { it.frame <= frame }
        val next = sorted.firstOrNull { it.frame >= frame }
        return when {
            prev == null && next != null -> Transform3D(next.locX, next.locY, next.locZ, next.rotX, next.rotY, next.rotZ, next.scaleX, next.scaleY, next.scaleZ)
            prev != null && next == null -> Transform3D(prev.locX, prev.locY, prev.locZ, prev.rotX, prev.rotY, prev.rotZ, prev.scaleX, prev.scaleY, prev.scaleZ)
            prev != null && next != null && prev.frame == next.frame -> Transform3D(prev.locX, prev.locY, prev.locZ, prev.rotX, prev.rotY, prev.rotZ, prev.scaleX, prev.scaleY, prev.scaleZ)
            prev != null && next != null -> {
                val rawAlpha = ((frame - prev.frame) / (next.frame - prev.frame).toFloat()).coerceIn(0f, 1f)
                val alpha = when (prev.interpolation) {
                    KeyframeInterpolation.CONSTANT -> 0f
                    KeyframeInterpolation.LINEAR -> rawAlpha
                    KeyframeInterpolation.BEZIER -> rawAlpha * rawAlpha * (3f - 2f * rawAlpha)
                }
                fun lerpF(a: Float, b: Float) = a + (b - a) * alpha
                fun lerpD(a: Double, b: Double) = a + (b - a) * alpha.toDouble()
                Transform3D(
                    lerpD(prev.locX, next.locX), lerpD(prev.locY, next.locY), lerpD(prev.locZ, next.locZ),
                    lerpF(prev.rotX, next.rotX), lerpF(prev.rotY, next.rotY), lerpF(prev.rotZ, next.rotZ),
                    lerpD(prev.scaleX, next.scaleX), lerpD(prev.scaleY, next.scaleY), lerpD(prev.scaleZ, next.scaleZ)
                )
            }
            else -> fallback
        }
    }

    private fun currentObjPropValue(obj: SceneObject3D, prop: AnimationProperty): Float = when (prop) {
        AnimationProperty.LOC_X -> obj.transform.locX.toFloat()
        AnimationProperty.LOC_Y -> obj.transform.locY.toFloat()
        AnimationProperty.LOC_Z -> obj.transform.locZ.toFloat()
        AnimationProperty.ROT_X -> obj.transform.rotX
        AnimationProperty.ROT_Y -> obj.transform.rotY
        AnimationProperty.ROT_Z -> obj.transform.rotZ
        AnimationProperty.SCALE_X -> obj.transform.scaleX.toFloat()
        AnimationProperty.SCALE_Y -> obj.transform.scaleY.toFloat()
        AnimationProperty.SCALE_Z -> obj.transform.scaleZ.toFloat()
        AnimationProperty.LIGHT_INTENSITY -> obj.lightProps?.intensity ?: 1.5f
        AnimationProperty.LIGHT_COLOR_R -> colorChannel(obj.lightProps?.colorArgb ?: 0xFFFFFFFFL, 16)
        AnimationProperty.LIGHT_COLOR_G -> colorChannel(obj.lightProps?.colorArgb ?: 0xFFFFFFFFL, 8)
        AnimationProperty.LIGHT_COLOR_B -> colorChannel(obj.lightProps?.colorArgb ?: 0xFFFFFFFFL, 0)
        AnimationProperty.CAMERA_FOV -> obj.cameraProps?.fovDeg ?: 50f
        AnimationProperty.CAMERA_FOCAL_MM -> obj.cameraProps?.focalLengthMm ?: 35f
        else -> 0f
    }

    private fun currentBonePropValue(b: Bone3D, prop: AnimationProperty): Float = when (prop) {
        AnimationProperty.LOC_X -> b.poseLocX
        AnimationProperty.LOC_Y -> b.poseLocY
        AnimationProperty.LOC_Z -> b.poseLocZ
        AnimationProperty.ROT_X -> b.poseRotX
        AnimationProperty.ROT_Y -> b.poseRotY
        AnimationProperty.ROT_Z -> b.poseRotZ
        AnimationProperty.SCALE_X -> b.poseScaleX
        AnimationProperty.SCALE_Y -> b.poseScaleY
        AnimationProperty.SCALE_Z -> b.poseScaleZ
        AnimationProperty.IK_FK_BLEND -> b.ikFkBlend
        else -> 0f
    }

    private fun currentMatPropValue(m: MaterialSlot3D, prop: AnimationProperty): Float = when (prop) {
        AnimationProperty.MATERIAL_METALLIC -> m.metallic
        AnimationProperty.MATERIAL_ROUGHNESS -> m.roughness
        AnimationProperty.MATERIAL_ALPHA -> m.alpha
        AnimationProperty.MATERIAL_EMISSION -> m.emissionStrength
        else -> 0f
    }

    private fun colorChannel(argb: Long, shift: Int): Float = ((argb shr shift) and 0xFFL) / 255f

    private fun replaceColorChannel(argb: Long, shift: Int, unitVal: Float): Long {
        val c = (unitVal.coerceIn(0f, 1f) * 255f).roundToInt().toLong() and 0xFFL
        val mask = (0xFFL shl shift).inv()
        return (argb and mask) or (c shl shift)
    }
}
