package com.heaven.editor.studio.android.ui.viewmodel

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.animation.*
import com.heaven.editor.studio.android.io.UniversalScene3D
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure state-transformation controller for Phase 6 Professional 3D Animation Engine.
 * All methods operate immutably on [Workspace3DDocument] so undo/redo and .hstudio persistence
 * remain atomic and deterministic.
 */
object Workspace3DPhase6AnimationController {

    fun resolveActiveClip(scene: Workspace3DDocument): AnimationClipData {
        return scene.animationClips.firstOrNull { it.id == scene.activeClipId }
            ?: scene.animationClips.firstOrNull()
            ?: AnimationClipData(
                id = scene.activeClipId.ifBlank { "clip_1" },
                name = scene.clips.firstOrNull { it.id == scene.activeClipId }?.name ?: "Action_01",
                startFrame = scene.startFrame,
                endFrame = scene.endFrame,
                fps = scene.fps,
                loopEnabled = scene.loopPlayback
            )
    }

    fun syncSceneWithActiveClip(scene: Workspace3DDocument, clip: AnimationClipData): Workspace3DDocument {
        val exists = scene.animationClips.any { it.id == clip.id }
        val nextClips = if (exists) {
            scene.animationClips.map { if (it.id == clip.id) clip else it }
        } else {
            scene.animationClips + clip
        }
        val legacyClips = nextClips.map { c ->
            AnimationClip3D(c.id, c.name, c.startFrame, c.endFrame)
        }
        return scene.copy(
            animationClips = nextClips,
            clips = legacyClips,
            activeClipId = clip.id,
            startFrame = clip.startFrame,
            endFrame = clip.endFrame,
            fps = clip.fps,
            loopPlayback = clip.loopEnabled,
            currentFrame = scene.currentFrame.coerceIn(clip.startFrame, clip.endFrame.coerceAtLeast(clip.startFrame))
        )
    }

    inline fun withUpdatedActiveClip(
        scene: Workspace3DDocument,
        updater: (AnimationClipData) -> AnimationClipData
    ): Workspace3DDocument {
        val current = resolveActiveClip(scene)
        val updated = updater(current)
        return syncSceneWithActiveClip(scene, updated)
    }

    // ==================== KEYFRAMING & TRACK HELPERS ====================

    fun insertSmartKeyframe(
        scene: Workspace3DDocument,
        selectedObj: SceneObject3D?,
        selectedMaterial: MaterialSlot3D? = null,
        frame: Float,
        interpolation: KeyframeInterpolationType = KeyframeInterpolationType.BEZIER,
        targetLayerId: String = "layer_base",
        specificBoneId: String? = null,
        specificShapeKeyId: String? = null
    ): Workspace3DDocument {
        var nextScene = scene
        if (specificShapeKeyId != null && selectedObj != null) {
            val sk = selectedObj.shapeKeys.firstOrNull { it.id == specificShapeKeyId }
            if (sk != null) {
                nextScene = insertPropertyKey(
                    scene = nextScene,
                    targetKind = AnimationTargetKind.SHAPE_KEY,
                    targetObjectId = selectedObj.id,
                    targetBoneId = null,
                    trackName = "${selectedObj.name} (${sk.name})",
                    property = AnimationProperty.SHAPE_KEY_WEIGHT,
                    subTargetId = sk.id,
                    frame = frame,
                    value = sk.weight,
                    interpolation = interpolation,
                    targetLayerId = targetLayerId
                )
            }
            return nextScene
        }

        if (specificBoneId != null && selectedObj?.kind == ObjectKind3D.ARMATURE && selectedObj.armatureData != null) {
            val bone = selectedObj.armatureData.bones.firstOrNull { it.id == specificBoneId } ?: return scene
            val pairs = listOf(
                AnimationProperty.LOC_X to bone.poseLocX,
                AnimationProperty.LOC_Y to bone.poseLocY,
                AnimationProperty.LOC_Z to bone.poseLocZ,
                AnimationProperty.ROT_X to bone.poseRotX,
                AnimationProperty.ROT_Y to bone.poseRotY,
                AnimationProperty.ROT_Z to bone.poseRotZ,
                AnimationProperty.SCALE_X to bone.poseScaleX,
                AnimationProperty.SCALE_Y to bone.poseScaleY,
                AnimationProperty.SCALE_Z to bone.poseScaleZ,
                AnimationProperty.IK_FK_BLEND to bone.ikFkBlend
            )
            pairs.forEach { (prop, v) ->
                nextScene = insertPropertyKey(
                    scene = nextScene,
                    targetKind = AnimationTargetKind.BONE,
                    targetObjectId = selectedObj.id,
                    targetBoneId = bone.id,
                    trackName = bone.name,
                    property = prop,
                    subTargetId = null,
                    frame = frame,
                    value = v,
                    interpolation = interpolation,
                    targetLayerId = targetLayerId
                )
            }
            return nextScene
        }

        if (selectedObj != null) {
            val kind = when (selectedObj.kind) {
                ObjectKind3D.CAMERA -> AnimationTargetKind.CAMERA
                ObjectKind3D.LIGHT -> AnimationTargetKind.LIGHT
                else -> AnimationTargetKind.OBJECT
            }
            val props = ArrayList<Pair<AnimationProperty, Float>>()
            val tr = selectedObj.transform
            props += AnimationProperty.LOC_X to tr.locX.toFloat()
            props += AnimationProperty.LOC_Y to tr.locY.toFloat()
            props += AnimationProperty.LOC_Z to tr.locZ.toFloat()
            props += AnimationProperty.ROT_X to tr.rotX
            props += AnimationProperty.ROT_Y to tr.rotY
            props += AnimationProperty.ROT_Z to tr.rotZ
            props += AnimationProperty.SCALE_X to tr.scaleX.toFloat()
            props += AnimationProperty.SCALE_Y to tr.scaleY.toFloat()
            props += AnimationProperty.SCALE_Z to tr.scaleZ.toFloat()
            selectedObj.lightProps?.let { lp ->
                props += AnimationProperty.LIGHT_INTENSITY to lp.intensity
                props += AnimationProperty.LIGHT_COLOR_R to (((lp.colorArgb shr 16) and 0xFFL) / 255f)
                props += AnimationProperty.LIGHT_COLOR_G to (((lp.colorArgb shr 8) and 0xFFL) / 255f)
                props += AnimationProperty.LIGHT_COLOR_B to ((lp.colorArgb and 0xFFL) / 255f)
            }
            selectedObj.cameraProps?.let { cp ->
                props += AnimationProperty.CAMERA_FOV to cp.fovDeg
                props += AnimationProperty.CAMERA_FOCAL_MM to cp.focalLengthMm
            }
            props.forEach { (prop, v) ->
                nextScene = insertPropertyKey(
                    scene = nextScene,
                    targetKind = kind,
                    targetObjectId = selectedObj.id,
                    targetBoneId = null,
                    trackName = selectedObj.name,
                    property = prop,
                    subTargetId = null,
                    frame = frame,
                    value = v,
                    interpolation = interpolation,
                    targetLayerId = targetLayerId
                )
            }
            // If object is an Armature with active bone, also key active bone automatically when in animation workflow
            if (selectedObj.kind == ObjectKind3D.ARMATURE) {
                selectedObj.armatureData?.activeBoneId?.let { activeBid ->
                    nextScene = insertSmartKeyframe(
                        scene = nextScene,
                        selectedObj = selectedObj,
                        frame = frame,
                        interpolation = interpolation,
                        targetLayerId = targetLayerId,
                        specificBoneId = activeBid
                    )
                }
            }
            // Also keep legacy Keyframe3D list in sync for backward compatibility
            val legacyInterp = when (interpolation) {
                KeyframeInterpolationType.STEPPED -> KeyframeInterpolation.CONSTANT
                KeyframeInterpolationType.LINEAR -> KeyframeInterpolation.LINEAR
                else -> KeyframeInterpolation.BEZIER
            }
            val legacyKf = Keyframe3D(
                id = "kf_${UUID.randomUUID().toString().take(8)}",
                objectId = selectedObj.id,
                frame = frame.roundToInt(),
                locX = tr.locX, locY = tr.locY, locZ = tr.locZ,
                rotX = tr.rotX, rotY = tr.rotY, rotZ = tr.rotZ,
                scaleX = tr.scaleX, scaleY = tr.scaleY, scaleZ = tr.scaleZ,
                interpolation = legacyInterp
            )
            val filteredLegacy = nextScene.keyframes.filterNot { it.objectId == selectedObj.id && it.frame == frame.roundToInt() }
            nextScene = nextScene.copy(keyframes = (filteredLegacy + legacyKf).sortedBy { it.frame })
        } else if (selectedMaterial != null) {
            listOf(
                AnimationProperty.MATERIAL_METALLIC to selectedMaterial.metallic,
                AnimationProperty.MATERIAL_ROUGHNESS to selectedMaterial.roughness,
                AnimationProperty.MATERIAL_ALPHA to selectedMaterial.alpha,
                AnimationProperty.MATERIAL_EMISSION to selectedMaterial.emissionStrength
            ).forEach { (prop, v) ->
                nextScene = insertPropertyKey(
                    scene = nextScene,
                    targetKind = AnimationTargetKind.MATERIAL,
                    targetObjectId = selectedMaterial.id,
                    targetBoneId = null,
                    trackName = selectedMaterial.name,
                    property = prop,
                    subTargetId = null,
                    frame = frame,
                    value = v,
                    interpolation = interpolation,
                    targetLayerId = targetLayerId
                )
            }
        }
        return nextScene
    }

    fun insertPropertyKey(
        scene: Workspace3DDocument,
        targetKind: AnimationTargetKind,
        targetObjectId: String,
        targetBoneId: String?,
        trackName: String,
        property: AnimationProperty,
        subTargetId: String?,
        frame: Float,
        value: Float,
        interpolation: KeyframeInterpolationType = KeyframeInterpolationType.BEZIER,
        targetLayerId: String = "layer_base"
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            val useLayer = targetLayerId != "layer_base" && clip.layers.any { it.id == targetLayerId }
            if (useLayer) {
                clip.copy(layers = clip.layers.map { layer ->
                    if (layer.id != targetLayerId) layer
                    else layer.copy(
                        tracks = upsertTrackChannelKey(
                            tracks = layer.tracks,
                            targetKind = targetKind,
                            targetObjectId = targetObjectId,
                            targetBoneId = targetBoneId,
                            trackName = trackName,
                            property = property,
                            subTargetId = subTargetId,
                            frame = frame,
                            value = value,
                            interpolation = interpolation
                        )
                    )
                })
            } else {
                clip.copy(
                    tracks = upsertTrackChannelKey(
                        tracks = clip.tracks,
                        targetKind = targetKind,
                        targetObjectId = targetObjectId,
                        targetBoneId = targetBoneId,
                        trackName = trackName,
                        property = property,
                        subTargetId = subTargetId,
                        frame = frame,
                        value = value,
                        interpolation = interpolation
                    )
                )
            }
        }
    }

    private fun upsertTrackChannelKey(
        tracks: List<AnimationTrack>,
        targetKind: AnimationTargetKind,
        targetObjectId: String,
        targetBoneId: String?,
        trackName: String,
        property: AnimationProperty,
        subTargetId: String?,
        frame: Float,
        value: Float,
        interpolation: KeyframeInterpolationType
    ): List<AnimationTrack> {
        val existingIdx = tracks.indexOfFirst {
            it.targetKind == targetKind && it.targetObjectId == targetObjectId && it.targetBoneId == targetBoneId
        }
        val track = if (existingIdx >= 0) tracks[existingIdx] else AnimationTrack(
            id = "trk_${UUID.randomUUID().toString().take(8)}",
            name = trackName,
            targetKind = targetKind,
            targetObjectId = targetObjectId,
            targetBoneId = targetBoneId
        )

        val chIdx = track.channels.indexOfFirst { it.property == property && it.subTargetId == subTargetId }
        val channel = if (chIdx >= 0) track.channels[chIdx] else AnimationChannel(
            id = "ch_${UUID.randomUUID().toString().take(8)}",
            property = property,
            subTargetId = subTargetId,
            colorArgb = defaultChannelColor(property)
        )

        val cleanKeys = channel.keyframes.filterNot { abs(it.frame - frame) < 0.05f }
        val newKf = AnimationKeyframe(
            id = "kf_${UUID.randomUUID().toString().take(8)}",
            frame = frame,
            value = value,
            interpolation = interpolation,
            handleMode = if (interpolation == KeyframeInterpolationType.LINEAR) TangentHandleMode.VECTOR else TangentHandleMode.AUTO
        )
        val recomputed = InterpolationEngine.recomputeAutoHandles((cleanKeys + newKf).sortedBy { it.frame })
        val updatedCh = channel.copy(keyframes = recomputed)

        val nextChannels = if (chIdx >= 0) {
            track.channels.mapIndexed { i, c -> if (i == chIdx) updatedCh else c }
        } else {
            track.channels + updatedCh
        }
        val updatedTrack = track.copy(channels = nextChannels)
        return if (existingIdx >= 0) {
            tracks.mapIndexed { i, t -> if (i == existingIdx) updatedTrack else t }
        } else {
            tracks + updatedTrack
        }
    }

    fun autoKeyDifferencesIfEnabled(
        before: Workspace3DDocument,
        after: Workspace3DDocument,
        selectedObjectIds: Set<String>
    ): Workspace3DDocument {
        if (!after.animPreferences.autoKeyEnabled) return after
        val frame = after.currentFrame.toFloat()
        var result = after
        val beforeMap = before.objects.associateBy { it.id }

        after.objects.filter { it.id in selectedObjectIds }.forEach { aObj ->
            val bObj = beforeMap[aObj.id] ?: return@forEach
            if (bObj.transform != aObj.transform || bObj.lightProps != aObj.lightProps || bObj.cameraProps != aObj.cameraProps) {
                result = insertSmartKeyframe(result, aObj, frame = frame)
            }
            if (aObj.shapeKeys != bObj.shapeKeys) {
                val bSk = bObj.shapeKeys.associateBy { it.id }
                aObj.shapeKeys.forEach { sk ->
                    if (bSk[sk.id]?.weight != sk.weight) {
                        result = insertSmartKeyframe(result, aObj, frame = frame, specificShapeKeyId = sk.id)
                    }
                }
            }
            val aArm = aObj.armatureData
            val bArm = bObj.armatureData
            if (aArm != null && bArm != null && aArm.bones != bArm.bones) {
                val bBoneMap = bArm.bones.associateBy { it.id }
                aArm.bones.forEach { ab ->
                    val bb = bBoneMap[ab.id]
                    if (bb != null && (bb.poseLocX != ab.poseLocX || bb.poseLocY != ab.poseLocY || bb.poseLocZ != ab.poseLocZ ||
                            bb.poseRotX != ab.poseRotX || bb.poseRotY != ab.poseRotY || bb.poseRotZ != ab.poseRotZ ||
                            bb.poseScaleX != ab.poseScaleX || bb.poseScaleY != ab.poseScaleY || bb.poseScaleZ != ab.poseScaleZ ||
                            bb.ikFkBlend != ab.ikFkBlend)
                    ) {
                        result = insertSmartKeyframe(result, aObj, frame = frame, specificBoneId = ab.id)
                    }
                }
            }
        }
        return result
    }

    // ==================== DOPE SHEET & GRAPH EDITOR EDITS ====================

    fun deleteKeyframesAtFrame(scene: Workspace3DDocument, frame: Float, objectId: String?): Workspace3DDocument {
        val withLegacy = if (objectId != null) {
            scene.copy(keyframes = scene.keyframes.filterNot { it.objectId == objectId && abs(it.frame - frame) < 0.5f })
        } else scene
        return withUpdatedActiveClip(withLegacy) { clip ->
            clip.copy(
                tracks = clip.tracks.map { trk ->
                    if (objectId != null && trk.targetObjectId != objectId) trk
                    else trk.copy(channels = trk.channels.map { ch ->
                        ch.copy(keyframes = ch.keyframes.filterNot { abs(it.frame - frame) < 0.25f })
                    })
                }
            )
        }
    }

    fun deleteKeyframesByIds(scene: Workspace3DDocument, keyIds: Set<String>): Workspace3DDocument {
        if (keyIds.isEmpty()) return scene
        return withUpdatedActiveClip(scene) { clip ->
            fun filterTracks(list: List<AnimationTrack>): List<AnimationTrack> = list.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    ch.copy(keyframes = ch.keyframes.filterNot { it.id in keyIds })
                })
            }
            clip.copy(
                tracks = filterTracks(clip.tracks),
                layers = clip.layers.map { it.copy(tracks = filterTracks(it.tracks)) }
            )
        }
    }

    fun shiftSelectedKeyframes(scene: Workspace3DDocument, keyIds: Set<String>, deltaFrames: Float): Workspace3DDocument {
        if (keyIds.isEmpty() || abs(deltaFrames) < 1e-4f) return scene
        val snap = scene.animPreferences.enableSnapToFrames
        return withUpdatedActiveClip(scene) { clip ->
            fun mapTracks(list: List<AnimationTrack>): List<AnimationTrack> = list.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    val nextKfs = ch.keyframes.map { kf ->
                        if (kf.id !in keyIds) kf
                        else {
                            val raw = kf.frame + deltaFrames
                            val targetF = if (snap) raw.roundToInt().toFloat() else raw
                            kf.copy(frame = targetF.coerceAtLeast(clip.startFrame.toFloat()))
                        }
                    }.sortedBy { it.frame }
                    ch.copy(keyframes = InterpolationEngine.recomputeAutoHandles(nextKfs))
                })
            }
            clip.copy(
                tracks = mapTracks(clip.tracks),
                layers = clip.layers.map { it.copy(tracks = mapTracks(it.tracks)) }
            )
        }
    }

    fun scaleSelectedKeyframes(scene: Workspace3DDocument, keyIds: Set<String>, anchorFrame: Float, factor: Float): Workspace3DDocument {
        if (keyIds.isEmpty() || factor <= 0.05f) return scene
        val snap = scene.animPreferences.enableSnapToFrames
        return withUpdatedActiveClip(scene) { clip ->
            fun mapTracks(list: List<AnimationTrack>): List<AnimationTrack> = list.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    val nextKfs = ch.keyframes.map { kf ->
                        if (kf.id !in keyIds) kf
                        else {
                            val raw = anchorFrame + (kf.frame - anchorFrame) * factor
                            val targetF = if (snap) raw.roundToInt().toFloat() else raw
                            kf.copy(frame = targetF.coerceAtLeast(clip.startFrame.toFloat()))
                        }
                    }.sortedBy { it.frame }
                    ch.copy(keyframes = InterpolationEngine.recomputeAutoHandles(nextKfs))
                })
            }
            clip.copy(tracks = mapTracks(clip.tracks))
        }
    }

    fun duplicateSelectedKeyframes(scene: Workspace3DDocument, keyIds: Set<String>, offsetFrames: Float = 10f): Pair<Workspace3DDocument, Set<String>> {
        if (keyIds.isEmpty()) return scene to keyIds
        val newSelected = LinkedHashSet<String>()
        val nextScene = withUpdatedActiveClip(scene) { clip ->
            val nextTracks = clip.tracks.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    val dupes = ch.keyframes.filter { it.id in keyIds }.map { k ->
                        val nid = "kf_dup_${UUID.randomUUID().toString().take(6)}"
                        newSelected += nid
                        k.copy(id = nid, frame = (k.frame + offsetFrames).coerceAtMost(clip.endFrame.toFloat()))
                    }
                    ch.copy(keyframes = InterpolationEngine.recomputeAutoHandles((ch.keyframes + dupes).sortedBy { it.frame }))
                })
            }
            clip.copy(tracks = nextTracks)
        }
        return nextScene to newSelected
    }

    fun updateKeyframeCurveSettings(
        scene: Workspace3DDocument,
        keyIds: Set<String>,
        interpolation: KeyframeInterpolationType? = null,
        handleMode: TangentHandleMode? = null,
        newFrame: Float? = null,
        newValue: Float? = null
    ): Workspace3DDocument {
        if (keyIds.isEmpty()) return scene
        return withUpdatedActiveClip(scene) { clip ->
            fun mapTracks(list: List<AnimationTrack>): List<AnimationTrack> = list.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    var touched = false
                    val mapped = ch.keyframes.map { kf ->
                        if (kf.id !in keyIds) kf
                        else {
                            touched = true
                            kf.copy(
                                frame = newFrame ?: kf.frame,
                                value = newValue ?: kf.value,
                                interpolation = interpolation ?: kf.interpolation,
                                handleMode = handleMode ?: kf.handleMode
                            )
                        }
                    }
                    if (!touched) ch
                    else ch.copy(keyframes = InterpolationEngine.recomputeAutoHandles(mapped.sortedBy { it.frame }))
                })
            }
            clip.copy(
                tracks = mapTracks(clip.tracks),
                layers = clip.layers.map { it.copy(tracks = mapTracks(it.tracks)) }
            )
        }
    }

    fun updateBezierHandle(
        scene: Workspace3DDocument,
        keyId: String,
        isInHandle: Boolean,
        dx: Float,
        dy: Float
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            fun mapTracks(list: List<AnimationTrack>): List<AnimationTrack> = list.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    val nextKfs = ch.keyframes.map { kf ->
                        if (kf.id != keyId) kf
                        else {
                            val clampedDx = if (isInHandle) dx.coerceAtMost(-0.15f) else dx.coerceAtLeast(0.15f)
                            val updatedHandle = BezierHandle(clampedDx, dy)
                            val mode = if (kf.handleMode == TangentHandleMode.AUTO || kf.handleMode == TangentHandleMode.VECTOR) {
                                TangentHandleMode.ALIGNED
                            } else kf.handleMode

                            if (mode == TangentHandleMode.ALIGNED) {
                                val oppositeLen = if (isInHandle) abs(kf.handleOut.x).coerceAtLeast(0.5f) else abs(kf.handleIn.x).coerceAtLeast(0.5f)
                                val slope = dy / clampedDx.let { if (abs(it) < 1e-4f) 1e-4f else it }
                                if (isInHandle) {
                                    kf.copy(
                                        interpolation = KeyframeInterpolationType.BEZIER,
                                        handleMode = mode,
                                        handleIn = updatedHandle,
                                        handleOut = BezierHandle(oppositeLen, slope * oppositeLen)
                                    )
                                } else {
                                    kf.copy(
                                        interpolation = KeyframeInterpolationType.BEZIER,
                                        handleMode = mode,
                                        handleOut = updatedHandle,
                                        handleIn = BezierHandle(-oppositeLen, -slope * oppositeLen)
                                    )
                                }
                            } else {
                                // BROKEN / Free handle
                                if (isInHandle) {
                                    kf.copy(interpolation = KeyframeInterpolationType.BEZIER, handleMode = TangentHandleMode.BROKEN, handleIn = updatedHandle)
                                } else {
                                    kf.copy(interpolation = KeyframeInterpolationType.BEZIER, handleMode = TangentHandleMode.BROKEN, handleOut = updatedHandle)
                                }
                            }
                        }
                    }
                    ch.copy(keyframes = nextKfs)
                })
            }
            clip.copy(tracks = mapTracks(clip.tracks))
        }
    }

    fun setChannelExtrapolation(
        scene: Workspace3DDocument,
        channelId: String,
        pre: ExtrapolationMode? = null,
        post: ExtrapolationMode? = null
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(tracks = clip.tracks.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    if (ch.id != channelId) ch
                    else ch.copy(preExtrapolation = pre ?: ch.preExtrapolation, postExtrapolation = post ?: ch.postExtrapolation)
                })
            })
        }
    }

    fun toggleChannelFlags(
        scene: Workspace3DDocument,
        channelId: String,
        toggleVisible: Boolean = false,
        toggleMute: Boolean = false,
        toggleSolo: Boolean = false,
        toggleLock: Boolean = false
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(tracks = clip.tracks.map { trk ->
                trk.copy(channels = trk.channels.map { ch ->
                    if (ch.id != channelId) ch
                    else ch.copy(
                        visible = if (toggleVisible) !ch.visible else ch.visible,
                        muted = if (toggleMute) !ch.muted else ch.muted,
                        solo = if (toggleSolo) !ch.solo else ch.solo,
                        locked = if (toggleLock) !ch.locked else ch.locked
                    )
                })
            })
        }
    }

    fun toggleTrackFlags(
        scene: Workspace3DDocument,
        trackId: String,
        toggleMute: Boolean = false,
        toggleLock: Boolean = false,
        toggleExpanded: Boolean = false
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(tracks = clip.tracks.map { trk ->
                if (trk.id != trackId) trk
                else trk.copy(
                    muted = if (toggleMute) !trk.muted else trk.muted,
                    locked = if (toggleLock) !trk.locked else trk.locked,
                    expanded = if (toggleExpanded) !trk.expanded else trk.expanded
                )
            })
        }
    }

    // ==================== CLIPS, MARKERS & EVENTS ====================

    fun createClip(scene: Workspace3DDocument, name: String): Workspace3DDocument {
        val newClip = AnimationClipData(
            id = "clip_${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { "Action_${scene.animationClips.size + 1}" },
            startFrame = 1,
            endFrame = scene.endFrame.coerceAtLeast(60),
            fps = scene.fps,
            loopEnabled = true
        )
        return syncSceneWithActiveClip(scene, newClip)
    }

    fun duplicateActiveClip(scene: Workspace3DDocument): Workspace3DDocument {
        val active = resolveActiveClip(scene)
        val dupe = active.copy(
            id = "clip_${UUID.randomUUID().toString().take(8)}",
            name = "${active.name} Copy"
        )
        return syncSceneWithActiveClip(scene, dupe)
    }

    fun selectClip(scene: Workspace3DDocument, clipId: String): Workspace3DDocument {
        val clip = scene.animationClips.firstOrNull { it.id == clipId } ?: return scene
        return syncSceneWithActiveClip(scene, clip)
    }

    fun deleteClip(scene: Workspace3DDocument, clipId: String): Workspace3DDocument {
        if (scene.animationClips.size <= 1) return scene
        val remaining = scene.animationClips.filterNot { it.id == clipId }
        val nextActive = remaining.first()
        return syncSceneWithActiveClip(scene.copy(animationClips = remaining), nextActive)
    }

    fun addMarker(scene: Workspace3DDocument, frame: Float, name: String): Workspace3DDocument {
        val marker = AnimationMarker("mrk_${UUID.randomUUID().toString().take(6)}", frame, name.ifBlank { "Marker ${frame.roundToInt()}" })
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(markers = (clip.markers + marker).sortedBy { it.frame })
        }
    }

    fun deleteMarker(scene: Workspace3DDocument, markerId: String): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(markers = clip.markers.filterNot { it.id == markerId })
        }
    }

    fun addEvent(scene: Workspace3DDocument, frame: Float, name: String, category: String, payload: String): Workspace3DDocument {
        val ev = AnimationEvent("ev_${UUID.randomUUID().toString().take(6)}", frame, name.ifBlank { "Event" }, category, payload)
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(events = (clip.events + ev).sortedBy { it.frame })
        }
    }

    fun deleteEvent(scene: Workspace3DDocument, eventId: String): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(events = clip.events.filterNot { it.id == eventId })
        }
    }

    // ==================== LAYERS & BONE MASKS ====================

    fun addLayer(scene: Workspace3DDocument, name: String, blendMode: AnimationBlendMode = AnimationBlendMode.ADDITIVE): Pair<Workspace3DDocument, String> {
        val id = "layer_${UUID.randomUUID().toString().take(6)}"
        val newLayer = AnimationLayer(
            id = id,
            name = name.ifBlank { "Layer" },
            blendMode = blendMode,
            weight = 1.0f,
            boneMask = BoneMask("mask_${UUID.randomUUID().toString().take(6)}", "Mask", BodyRegionMaskPreset.FULL_BODY)
        )
        val next = withUpdatedActiveClip(scene) { clip ->
            clip.copy(layers = clip.layers + newLayer)
        }
        return next to id
    }

    fun updateLayer(scene: Workspace3DDocument, layerId: String, fn: (AnimationLayer) -> AnimationLayer): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(layers = clip.layers.map { if (it.id == layerId) fn(it) else it })
        }
    }

    fun deleteLayer(scene: Workspace3DDocument, layerId: String): Workspace3DDocument {
        if (layerId == "layer_base") return scene
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(layers = clip.layers.filterNot { it.id == layerId })
        }
    }

    // ==================== POSE LIBRARY & CHARACTER TOOLS ====================

    fun capturePose(scene: Workspace3DDocument, armId: String, name: String, category: String): Workspace3DDocument {
        val arm = scene.objects.firstOrNull { it.id == armId && it.armatureData != null }?.armatureData ?: return scene
        val pose = PoseAndCharacterEngine.capturePoseAsset(arm, name, category)
        return scene.copy(poseLibrary = scene.poseLibrary + pose)
    }

    fun applyPose(scene: Workspace3DDocument, armId: String, poseId: String, blendFactor: Float, selectedOnly: Boolean): Workspace3DDocument {
        val pose = scene.poseLibrary.firstOrNull { it.id == poseId } ?: return scene
        return scene.copy(objects = scene.objects.map { obj ->
            if (obj.id != armId || obj.armatureData == null) obj
            else obj.copy(armatureData = PoseAndCharacterEngine.applyPoseAsset(obj.armatureData, pose, blendFactor, selectedOnly))
        })
    }

    fun mirrorArmaturePose(scene: Workspace3DDocument, armId: String): Workspace3DDocument {
        return scene.copy(objects = scene.objects.map { obj ->
            if (obj.id != armId || obj.armatureData == null) obj
            else obj.copy(armatureData = PoseAndCharacterEngine.mirrorPoseLeftRight(obj.armatureData, flipSwapBothSides = true))
        })
    }

    // ==================== RETARGETING ====================

    fun applyRetargetFromUniversalScene(
        scene: Workspace3DDocument,
        uScene: UniversalScene3D,
        targetArmatureId: String,
        profileOverride: RetargetProfile? = null
    ): Triple<Workspace3DDocument, AnimationClipData?, RetargetingReport?> {
        val armObj = scene.objects.firstOrNull { it.id == targetArmatureId && it.kind == ObjectKind3D.ARMATURE }
            ?: return Triple(scene, null, null)
        val uClip = uScene.animations.firstOrNull() ?: return Triple(scene, null, null)
        val (newClip, report) = RetargetingEngine.retargetUniversalClipToArmature(
            clip = uClip,
            skins = uScene.skins,
            nodes = uScene.nodes,
            targetArmatureObj = armObj,
            targetFps = scene.fps,
            profileOverride = profileOverride
        )
        val nextProfiles = scene.retargetProfiles.filterNot { it.id == report.profile.id } + report.profile
        val nextScene = syncSceneWithActiveClip(scene.copy(retargetProfiles = nextProfiles), newClip)
        return Triple(nextScene, newClip, report)
    }

    // ==================== SHAPE KEYS & FACIAL ====================

    fun createShapeKeyOnObject(scene: Workspace3DDocument, objId: String, name: String, presetKind: String): Workspace3DDocument {
        return scene.copy(objects = scene.objects.map { obj ->
            if (obj.id != objId) obj
            else {
                val sk = MorphTargetEngine.createShapeKeyFromPresetOrDelta(obj, name, presetKind)
                obj.copy(shapeKeys = obj.shapeKeys + sk)
            }
        })
    }

    fun addFacialBlendshapePackToObject(scene: Workspace3DDocument, objId: String): Workspace3DDocument {
        return scene.copy(objects = scene.objects.map { obj ->
            if (obj.id != objId) obj else MorphTargetEngine.addStandardFacialBlendshapePack(obj)
        })
    }

    fun setShapeKeyWeight(scene: Workspace3DDocument, objId: String, shapeKeyId: String, weight: Float): Workspace3DDocument {
        return scene.copy(objects = scene.objects.map { obj ->
            if (obj.id != objId) obj
            else obj.copy(shapeKeys = obj.shapeKeys.map { sk ->
                if (sk.id != shapeKeyId) sk else sk.copy(weight = weight.coerceIn(sk.minWeight, sk.maxWeight))
            })
        })
    }

    fun addVisemeKeyframe(
        scene: Workspace3DDocument,
        targetObjId: String,
        frame: Float,
        viseme: VisemeId,
        intensity: Float = 1.0f,
        holdFrames: Float = 3.0f
    ): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            val existing = clip.visemeTracks.firstOrNull { it.targetObjectId == targetObjId }
                ?: VisemeTrack("vtrk_${UUID.randomUUID().toString().take(6)}", targetObjId)
            val newK = VisemeKeyframe("vk_${UUID.randomUUID().toString().take(6)}", frame, viseme, intensity, holdFrames)
            val filtered = existing.keys.filterNot { abs(it.frame - frame) < 0.25f }
            val updated = existing.copy(keys = (filtered + newK).sortedBy { it.frame })
            val nextList = clip.visemeTracks.filterNot { it.targetObjectId == targetObjId } + updated
            clip.copy(visemeTracks = nextList)
        }
    }

    fun deleteVisemeKeyframe(scene: Workspace3DDocument, keyId: String): Workspace3DDocument {
        return withUpdatedActiveClip(scene) { clip ->
            clip.copy(visemeTracks = clip.visemeTracks.map { vt ->
                vt.copy(keys = vt.keys.filterNot { it.id == keyId })
            })
        }
    }

    // ==================== STATE MACHINE HELPERS ====================

    fun ensureStarterStateMachine(scene: Workspace3DDocument): AnimationStateMachine {
        val sm = scene.stateMachine
        if (sm.states.isNotEmpty()) return sm
        val clips = scene.animationClips.ifEmpty { listOf(resolveActiveClip(scene)) }
        val c0 = clips.first()
        val c1 = clips.getOrElse(1) { c0 }
        val sIdle = AnimStateNode("st_idle", "Idle (${c0.name})", c0.id, speed = 1.0f, loop = true, posX = 40f, posY = 60f)
        val sMove = AnimStateNode("st_move", "Action (${c1.name})", c1.id, speed = 1.25f, loop = true, posX = 220f, posY = 60f)
        val speedParamId = sm.parameters.firstOrNull { it.type == AnimParamType.FLOAT }?.id ?: "param_speed"
        val tGo = AnimStateTransition(
            id = "tr_go",
            fromStateId = sIdle.id,
            toStateId = sMove.id,
            blendDurationSec = 0.25f,
            conditions = listOf(AnimTransitionCondition(speedParamId, AnimComparisonOp.GREATER, 0.5f))
        )
        val tBack = AnimStateTransition(
            id = "tr_back",
            fromStateId = sMove.id,
            toStateId = sIdle.id,
            blendDurationSec = 0.25f,
            conditions = listOf(AnimTransitionCondition(speedParamId, AnimComparisonOp.LESS, 0.5f))
        )
        return sm.copy(
            entryStateId = sIdle.id,
            activeStateId = sIdle.id,
            states = listOf(sIdle, sMove),
            transitions = listOf(tGo, tBack)
        )
    }

    private fun defaultChannelColor(prop: AnimationProperty): Long = when (prop) {
        AnimationProperty.LOC_X, AnimationProperty.ROT_X, AnimationProperty.SCALE_X, AnimationProperty.LIGHT_COLOR_R -> 0xFFEF4444L
        AnimationProperty.LOC_Y, AnimationProperty.ROT_Y, AnimationProperty.SCALE_Y, AnimationProperty.LIGHT_COLOR_G -> 0xFF22C55EL
        AnimationProperty.LOC_Z, AnimationProperty.ROT_Z, AnimationProperty.SCALE_Z, AnimationProperty.LIGHT_COLOR_B -> 0xFF3B82F6L
        AnimationProperty.SHAPE_KEY_WEIGHT -> 0xFFA855F7L
        AnimationProperty.CAMERA_FOV, AnimationProperty.CAMERA_FOCAL_MM -> 0xFF06B6D4L
        AnimationProperty.LIGHT_INTENSITY -> 0xFFF59E0BL
        else -> 0xFFEAB308L
    }
}
