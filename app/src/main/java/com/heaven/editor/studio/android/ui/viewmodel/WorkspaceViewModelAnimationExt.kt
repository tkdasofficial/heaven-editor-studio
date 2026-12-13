package com.heaven.editor.studio.android.ui.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.animation.*
import com.heaven.editor.studio.android.io.FileDetectionEngine
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs3d.BvhCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

// ==================== PHASE 6 ANIMATION STUDIO EXTENSIONS FOR WorkspaceViewModel ====================

fun WorkspaceViewModel.setAnimDockExpanded(expanded: Boolean) {
    _ui3D.update { it.copy(animDockExpanded = expanded) }
}

fun WorkspaceViewModel.setAnimGraphExpanded(expanded: Boolean) {
    _ui3D.update { it.copy(animGraphExpanded = expanded) }
}

fun WorkspaceViewModel.setAnimSubTab(tab: AnimWorkspaceSubTab) {
    _ui3D.update { it.copy(animSubTab = tab) }
    if (tab == AnimWorkspaceSubTab.FACIAL_LIPSYNC) {
        refreshFacialCapabilities3D()
    }
}

fun WorkspaceViewModel.setAnimRightSubTab(tab: AnimWorkspaceSubTab) {
    _ui3D.update { it.copy(animRightSubTab = tab) }
    if (tab == AnimWorkspaceSubTab.FACIAL_LIPSYNC) {
        refreshFacialCapabilities3D()
    }
}

fun WorkspaceViewModel.insertSmartKeyframe3D(
    interpolation: KeyframeInterpolationType = KeyframeInterpolationType.BEZIER,
    specificBoneId: String? = null,
    specificShapeKeyId: String? = null
) {
    val ui = _ui3D.value
    val scene = _shell.value.project?.state3D ?: return
    val activeSelId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
    val selObj = activeSelId?.let { id -> scene.objects.firstOrNull { it.id == id } }
        ?: scene.objects.firstOrNull()
    val selMat = scene.materials.firstOrNull { it.id == selObj?.materialId }
    val frame = ui.subFrame
    mutateProject(statusMsg = "Keyframe @ ${frame.roundToInt()}") { doc ->
        doc.copy(
            state3D = Workspace3DPhase6AnimationController.insertSmartKeyframe(
                scene = doc.state3D,
                selectedObj = selObj,
                selectedMaterial = selMat,
                frame = frame,
                interpolation = interpolation,
                targetLayerId = ui.selectedLayerId,
                specificBoneId = specificBoneId,
                specificShapeKeyId = specificShapeKeyId
            )
        )
    }
}

fun WorkspaceViewModel.jumpToPrevNextKeyframe3D(forward: Boolean) {
    val scene = _shell.value.project?.state3D ?: return
    val clip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    val cur = _ui3D.value.subFrame
    val allFrames = (clip.tracks + clip.layers.flatMap { it.tracks })
        .flatMap { t -> t.channels.flatMap { c -> c.keyframes.map { it.frame } } }
        .plus(scene.keyframes.map { it.frame.toFloat() })
        .distinct()
        .sorted()
    val target = if (forward) {
        allFrames.firstOrNull { it > cur + 0.1f } ?: clip.endFrame.toFloat()
    } else {
        allFrames.lastOrNull { it < cur - 0.1f } ?: clip.startFrame.toFloat()
    }
    scrubFrameFloat3D(target)
}

fun WorkspaceViewModel.toggleAutoKey3D() {
    mutateProject(recordUndo = false, statusMsg = "Toggled Auto-Key") { doc ->
        val nextAuto = !doc.state3D.animPreferences.autoKeyEnabled
        doc.copy(state3D = doc.state3D.copy(animPreferences = doc.state3D.animPreferences.copy(autoKeyEnabled = nextAuto)))
    }
}

fun WorkspaceViewModel.updateAnimPreferences3D(fn: (AnimTimelinePreferences) -> AnimTimelinePreferences) {
    mutateProject(recordUndo = false) { doc ->
        doc.copy(state3D = doc.state3D.copy(animPreferences = fn(doc.state3D.animPreferences)))
    }
    if (_shell.value.project?.state3D?.animPreferences?.showMotionArcs == true) {
        scrubFrameFloat3D(_ui3D.value.subFrame)
    } else {
        _ui3D.update { it.copy(motionArcPoints = emptyList()) }
    }
}

fun WorkspaceViewModel.selectKeyframe3D(keyId: String, multiSelect: Boolean = false) {
    _ui3D.update { st ->
        val next = if (multiSelect) {
            if (keyId in st.selectedKeyframeIds) st.selectedKeyframeIds - keyId else st.selectedKeyframeIds + keyId
        } else {
            setOf(keyId)
        }
        st.copy(selectedKeyframeIds = next)
    }
}

fun WorkspaceViewModel.selectChannelInGraph3D(trackId: String?, channelId: String?) {
    _ui3D.update { it.copy(selectedTrackId = trackId, selectedChannelId = channelId) }
}

fun WorkspaceViewModel.shiftSelectedKeyframes3D(deltaFrames: Float) {
    val ids = _ui3D.value.selectedKeyframeIds
    if (ids.isEmpty()) return
    mutateProject(statusMsg = "Shifted keys by ${deltaFrames.roundToInt()}f") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.shiftSelectedKeyframes(doc.state3D, ids, deltaFrames))
    }
}

fun WorkspaceViewModel.scaleSelectedKeyframes3D(factor: Float) {
    val ids = _ui3D.value.selectedKeyframeIds
    if (ids.isEmpty()) return
    val anchor = _ui3D.value.subFrame
    mutateProject(statusMsg = "Scaled keys (${factor}x)") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.scaleSelectedKeyframes(doc.state3D, ids, anchor, factor))
    }
}

fun WorkspaceViewModel.duplicateSelectedKeyframes3D(offsetFrames: Float = 8f) {
    val ids = _ui3D.value.selectedKeyframeIds
    if (ids.isEmpty()) return
    var nextSel = emptySet<String>()
    mutateProject(statusMsg = "Duplicated keys") { doc ->
        val (s, sel) = Workspace3DPhase6AnimationController.duplicateSelectedKeyframes(doc.state3D, ids, offsetFrames)
        nextSel = sel
        doc.copy(state3D = s)
    }
    if (nextSel.isNotEmpty()) _ui3D.update { it.copy(selectedKeyframeIds = nextSel) }
}

fun WorkspaceViewModel.deleteSelectedKeyframes3D() {
    val ids = _ui3D.value.selectedKeyframeIds
    if (ids.isEmpty()) return
    mutateProject(statusMsg = "Deleted ${ids.size} key(s)") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteKeyframesByIds(doc.state3D, ids))
    }
    _ui3D.update { it.copy(selectedKeyframeIds = emptySet()) }
}

fun WorkspaceViewModel.setSelectedKeysInterpolation3D(
    interp: KeyframeInterpolationType? = null,
    handleMode: TangentHandleMode? = null
) {
    val ids = _ui3D.value.selectedKeyframeIds
    if (ids.isEmpty()) return
    mutateProject(statusMsg = "Updated curve interpolation") { doc ->
        doc.copy(
            state3D = Workspace3DPhase6AnimationController.updateKeyframeCurveSettings(
                doc.state3D,
                ids,
                interpolation = interp,
                handleMode = handleMode
            )
        )
    }
}

fun WorkspaceViewModel.editKeyframeBezierHandle3D(
    keyId: String,
    isInHandle: Boolean,
    dx: Float,
    dy: Float,
    isContinuous: Boolean = false
) {
    mutateProject(isContinuous = isContinuous, statusMsg = "Adjusted tangent handle") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.updateBezierHandle(doc.state3D, keyId, isInHandle, dx, dy))
    }
}

fun WorkspaceViewModel.setChannelExtrapolation3D(channelId: String, pre: ExtrapolationMode? = null, post: ExtrapolationMode? = null) {
    mutateProject(statusMsg = "Updated channel extrapolation") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.setChannelExtrapolation(doc.state3D, channelId, pre, post))
    }
}

fun WorkspaceViewModel.toggleChannelFlags3D(
    channelId: String,
    toggleVisible: Boolean = false,
    toggleMute: Boolean = false,
    toggleSolo: Boolean = false,
    toggleLock: Boolean = false
) {
    mutateProject(recordUndo = false) { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.toggleChannelFlags(doc.state3D, channelId, toggleVisible, toggleMute, toggleSolo, toggleLock))
    }
}

// ==================== CLIPS, MARKERS & EVENTS ====================

fun WorkspaceViewModel.selectAnimationClip3D(clipId: String) {
    mutateProject(recordUndo = false, statusMsg = "Switched clip") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.selectClip(doc.state3D, clipId))
    }
    scrubFrame3D(_shell.value.project?.state3D?.startFrame ?: 1)
}

fun WorkspaceViewModel.duplicateActiveClip3D() {
    mutateProject(statusMsg = "Duplicated clip") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.duplicateActiveClip(doc.state3D))
    }
}

fun WorkspaceViewModel.deleteAnimationClip3D(clipId: String) {
    mutateProject(statusMsg = "Deleted clip") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteClip(doc.state3D, clipId))
    }
}

fun WorkspaceViewModel.updateActiveClipTiming3D(
    name: String? = null,
    startFrame: Int? = null,
    endFrame: Int? = null,
    fps: Int? = null,
    loopEnabled: Boolean? = null
) {
    mutateProject(statusMsg = "Updated clip timing") { doc ->
        val next = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
            val s = (startFrame ?: clip.startFrame).coerceAtLeast(1)
            val e = (endFrame ?: clip.endFrame).coerceAtLeast(s + 1)
            clip.copy(
                name = name?.ifBlank { clip.name } ?: clip.name,
                startFrame = s,
                endFrame = e,
                fps = (fps ?: clip.fps).coerceIn(1, 120),
                loopEnabled = loopEnabled ?: clip.loopEnabled
            )
        }
        doc.copy(state3D = next)
    }
}

fun WorkspaceViewModel.addAnimationMarker3D(name: String) {
    val frame = _ui3D.value.subFrame
    mutateProject(statusMsg = "Added marker @ ${frame.roundToInt()}") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.addMarker(doc.state3D, frame, name))
    }
}

fun WorkspaceViewModel.deleteAnimationMarker3D(markerId: String) {
    mutateProject(statusMsg = "Deleted marker") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteMarker(doc.state3D, markerId))
    }
}

fun WorkspaceViewModel.addAnimationEvent3D(name: String, category: String, payload: String = "") {
    val frame = _ui3D.value.subFrame
    mutateProject(statusMsg = "Added event @ ${frame.roundToInt()}") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.addEvent(doc.state3D, frame, name, category, payload))
    }
}

fun WorkspaceViewModel.deleteAnimationEvent3D(eventId: String) {
    mutateProject(statusMsg = "Deleted event") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteEvent(doc.state3D, eventId))
    }
}

// ==================== LAYERS & BONE MASKS ====================

fun WorkspaceViewModel.selectAnimationLayer3D(layerId: String) {
    _ui3D.update { it.copy(selectedLayerId = layerId) }
}

fun WorkspaceViewModel.addAnimationLayer3D(name: String, blendMode: AnimationBlendMode = AnimationBlendMode.ADDITIVE) {
    var createdId = "layer_base"
    mutateProject(statusMsg = "Added animation layer") { doc ->
        val (s, id) = Workspace3DPhase6AnimationController.addLayer(doc.state3D, name, blendMode)
        createdId = id
        doc.copy(state3D = s)
    }
    _ui3D.update { it.copy(selectedLayerId = createdId) }
}

fun WorkspaceViewModel.updateAnimationLayer3D(layerId: String, fn: (AnimationLayer) -> AnimationLayer) {
    mutateProject(statusMsg = "Updated layer") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.updateLayer(doc.state3D, layerId, fn))
    }
}

fun WorkspaceViewModel.deleteAnimationLayer3D(layerId: String) {
    mutateProject(statusMsg = "Deleted layer") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteLayer(doc.state3D, layerId))
    }
    _ui3D.update { it.copy(selectedLayerId = "layer_base") }
}

// ==================== POSE LIBRARY, MIRROR & CHARACTER TOOLS ====================

fun WorkspaceViewModel.capturePoseAsset3D(name: String, category: String = "Character") {
    val scene = _shell.value.project?.state3D ?: return
    val arm = resolveTargetArmatureFromList(scene.objects) ?: return
    mutateProject(statusMsg = "Captured pose '$name'") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.capturePose(doc.state3D, arm.id, name, category))
    }
}

fun WorkspaceViewModel.applyPoseAsset3D(poseId: String, blendFactor: Float = 1.0f, selectedBonesOnly: Boolean = false) {
    val scene = _shell.value.project?.state3D ?: return
    val arm = resolveTargetArmatureFromList(scene.objects) ?: return
    mutateProject(statusMsg = "Applied pose (${(blendFactor * 100).roundToInt()}%)") { doc ->
        val next = Workspace3DPhase6AnimationController.applyPose(doc.state3D, arm.id, poseId, blendFactor, selectedBonesOnly)
        doc.copy(state3D = next)
    }
    _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
}

fun WorkspaceViewModel.deletePoseAsset3D(poseId: String) {
    mutateProject(statusMsg = "Deleted pose") { doc ->
        doc.copy(state3D = doc.state3D.copy(poseLibrary = doc.state3D.poseLibrary.filterNot { it.id == poseId }))
    }
}

fun WorkspaceViewModel.mirrorArmaturePose3D() {
    val scene = _shell.value.project?.state3D ?: return
    val arm = resolveTargetArmatureFromList(scene.objects) ?: return
    mutateProject(statusMsg = "Mirrored L/R Pose") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.mirrorArmaturePose(doc.state3D, arm.id))
    }
    _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
}

fun WorkspaceViewModel.updateRootMotion3D(fn: (RootMotionSettings) -> RootMotionSettings) {
    mutateProject(statusMsg = "Updated root motion settings") { doc ->
        val next = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
            clip.copy(rootMotionSettings = fn(clip.rootMotionSettings))
        }
        doc.copy(state3D = next)
    }
}

fun WorkspaceViewModel.stabilizeFootContact3D(footBoneId: String, startFrame: Int, endFrame: Int) {
    val scene = _shell.value.project?.state3D ?: return
    val arm = resolveTargetArmatureFromList(scene.objects) ?: return
    mutateProject(statusMsg = "Locked foot contact ($startFrame..$endFrame)") { doc ->
        val next = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
            PoseAndCharacterEngine.stabilizeFootContact(clip, arm.id, footBoneId, startFrame, endFrame)
        }
        doc.copy(state3D = next)
    }
}

fun WorkspaceViewModel.makeClipLoopSeamless3D() {
    mutateProject(statusMsg = "Cleaned loop endpoints smoothly") { doc ->
        val next = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
            PoseAndCharacterEngine.makeClipLoopSeamless(clip)
        }
        doc.copy(state3D = next)
    }
}

// ==================== BVH MOCAP IMPORT & RETARGETING ====================

fun WorkspaceViewModel.importBvhFileToArmature3D(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
        val fileName = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "mocap.bvh"

        val bytes = withContext(Dispatchers.IO) {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }
        if (bytes == null || bytes.isEmpty()) {
            _shell.update { it.copy(statusHint = "Could not read BVH file bytes.") }
            return@launch
        }
        val parsed = runCatching { BvhCodec.importBvh(bytes, fileName) }
        val uScene = parsed.getOrNull()
        if (uScene == null) {
            _shell.update { it.copy(statusHint = "BVH Error: ${parsed.exceptionOrNull()?.message ?: "Malformed file"}") }
            return@launch
        }

        val curScene = _shell.value.project?.state3D ?: return@launch
        val arm = resolveTargetArmatureFromList(curScene.objects)
        if (arm == null) {
            _shell.update { it.copy(statusHint = "Create or select a target Armature before retargeting BVH.") }
            return@launch
        }

        var reportOut: RetargetingReport? = null
        mutateProject(statusMsg = "Retargeted $fileName -> ${arm.name}") { doc ->
            val (nextScene, _, report) = Workspace3DPhase6AnimationController.applyRetargetFromUniversalScene(doc.state3D, uScene, arm.id)
            reportOut = report
            doc.copy(state3D = nextScene)
        }
        _ui3D.update { it.copy(lastRetargetReport = reportOut, lastImportedBvhScene = uScene) }
        scrubFrame3D(_shell.value.project?.state3D?.startFrame ?: 1)
    }
}

fun WorkspaceViewModel.updateManualBoneMapping3D(profileId: String, sourceBoneName: String, targetBoneId: String?) {
    val curScene = _shell.value.project?.state3D ?: return
    val profile = curScene.retargetProfiles.firstOrNull { it.id == profileId } ?: return
    val arm = curScene.objects.firstOrNull { it.id == profile.targetArmatureId } ?: return
    val targetBone = arm.armatureData?.bones?.firstOrNull { it.id == targetBoneId }

    val updatedProfile = profile.copy(
        mappings = profile.mappings.map { m ->
            if (m.sourceBoneName != sourceBoneName) m
            else m.copy(
                targetBoneId = targetBone?.id,
                targetBoneName = targetBone?.name,
                confidence = if (targetBone != null) 1.0f else 0f,
                manualOverride = true
            )
        }
    )

    val cachedScene = _ui3D.value.lastImportedBvhScene
    var nextReport: RetargetingReport? = null
    mutateProject(statusMsg = "Updated bone map: $sourceBoneName -> ${targetBone?.name ?: "Unmapped"}") { doc ->
        val updatedProfiles = doc.state3D.retargetProfiles.map { if (it.id == profileId) updatedProfile else it }
        val baseScene = doc.state3D.copy(retargetProfiles = updatedProfiles)
        if (cachedScene != null) {
            val (retargeted, _, rep) = Workspace3DPhase6AnimationController.applyRetargetFromUniversalScene(
                baseScene,
                cachedScene,
                arm.id,
                profileOverride = updatedProfile
            )
            nextReport = rep
            doc.copy(state3D = retargeted)
        } else {
            doc.copy(state3D = baseScene)
        }
    }
    if (nextReport != null) {
        _ui3D.update { it.copy(lastRetargetReport = nextReport) }
        scrubFrame3D(_shell.value.project?.state3D?.startFrame ?: 1)
    }
}

// ==================== SHAPE KEYS & FACIAL / LIP-SYNC ====================

fun WorkspaceViewModel.refreshFacialCapabilities3D() {
    val scene = _shell.value.project?.state3D ?: return
    val selId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull()
    val caps = FacialAndLipSyncEngine.inspectFacialRigCapabilities(scene.objects, selId)
    _ui3D.update { it.copy(activeFacialCapabilities = caps) }
}

fun WorkspaceViewModel.createShapeKey3D(name: String, presetKind: String = "CUSTOM_EXPAND") {
    val ui = _ui3D.value
    val scene = _shell.value.project?.state3D ?: return
    val activeSelId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
    val obj = activeSelId?.let { id -> scene.objects.firstOrNull { it.id == id && it.kind == ObjectKind3D.MESH } }
        ?: scene.objects.firstOrNull { it.id in ui.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }
        ?: return
    mutateProject(statusMsg = "Added shape key '$name'") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.createShapeKeyOnObject(doc.state3D, obj.id, name, presetKind))
    }
    refreshFacialCapabilities3D()
}

fun WorkspaceViewModel.addFacialBlendshapePack3D() {
    val ui = _ui3D.value
    val scene = _shell.value.project?.state3D ?: return
    val activeSelId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
    val caps = FacialAndLipSyncEngine.inspectFacialRigCapabilities(scene.objects, activeSelId)
    val meshId = caps.targetMeshId ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }?.id ?: return
    mutateProject(statusMsg = "Added 6 Facial Blendshapes") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(doc.state3D, meshId))
    }
    refreshFacialCapabilities3D()
}

fun WorkspaceViewModel.setShapeKeyWeight3D(objId: String, shapeKeyId: String, weight: Float, isContinuous: Boolean = true) {
    if (isContinuous) notifyInteraction3D()
    mutateProject(isContinuous = isContinuous, statusMsg = "Adjusted shape key") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.setShapeKeyWeight(doc.state3D, objId, shapeKeyId, weight))
    }
    refreshFacialCapabilities3D()
}

fun WorkspaceViewModel.toggleShapeKeyMute3D(objId: String, shapeKeyId: String) {
    mutateProject(statusMsg = "Toggled shape key mute") { doc ->
        doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { obj ->
            if (obj.id != objId) obj
            else obj.copy(shapeKeys = obj.shapeKeys.map { sk -> if (sk.id == shapeKeyId) sk.copy(muted = !sk.muted) else sk })
        }))
    }
}

fun WorkspaceViewModel.deleteShapeKey3D(objId: String, shapeKeyId: String) {
    mutateProject(statusMsg = "Deleted shape key") { doc ->
        doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { obj ->
            if (obj.id != objId) obj
            else obj.copy(shapeKeys = obj.shapeKeys.filterNot { it.id == shapeKeyId })
        }))
    }
    refreshFacialCapabilities3D()
}

fun WorkspaceViewModel.applyExpressionPreset3D(preset: ExpressionPreset, insertKeyAtFrame: Boolean = true) {
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val caps = FacialAndLipSyncEngine.inspectFacialRigCapabilities(scene.objects, ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull())
    if (!caps.supportsFacialAnimation) {
        _shell.update { it.copy(statusHint = caps.capabilityMessage) }
        return
    }
    mutateProject(statusMsg = "Applied expression: ${preset.name}") { doc ->
        val updatedObjs = FacialAndLipSyncEngine.applyExpressionPreset(doc.state3D.objects, caps, preset)
        var nextScene = doc.state3D.copy(objects = updatedObjs)
        if (insertKeyAtFrame) {
            val frame = _ui3D.value.subFrame
            caps.targetMeshId?.let { mid ->
                val mObj = nextScene.objects.firstOrNull { it.id == mid }
                mObj?.shapeKeys?.forEach { sk ->
                    nextScene = Workspace3DPhase6AnimationController.insertSmartKeyframe(
                        nextScene,
                        mObj,
                        frame = frame,
                        specificShapeKeyId = sk.id
                    )
                }
            }
        }
        doc.copy(state3D = nextScene)
    }
    _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
    refreshFacialCapabilities3D()
}

fun WorkspaceViewModel.importLipSyncAudioFile3D(uri: Uri) {
    val ctx = getApplication<Application>()
    viewModelScope.launch {
        val fileName = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "dialogue.wav"

        val bytes = withContext(Dispatchers.IO) {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }
        if (bytes == null || bytes.isEmpty()) {
            _shell.update { it.copy(statusHint = "Could not read audio file.") }
            return@launch
        }
        val det = FileDetectionEngine.detect(fileName, bytes)
        val fmt = det.format
        val refRes = runCatching {
            FacialAndLipSyncEngine.extractAudioTrackRef(
                bytes = bytes,
                fileName = fileName,
                format = fmt,
                startFrame = (_shell.value.project?.state3D?.startFrame ?: 1).toFloat()
            )
        }
        val ref = refRes.getOrNull()
        if (ref == null) {
            _shell.update { it.copy(statusHint = "Audio error: ${refRes.exceptionOrNull()?.message ?: "Unsupported format (use WAV/MP3/OGG)"}") }
            return@launch
        }
        mutateProject(statusMsg = "Loaded audio '${ref.fileName}' (${ref.waveformPeaks.size} peaks)") { doc ->
            val next = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
                clip.copy(audioTrack = ref)
            }
            doc.copy(state3D = next)
        }
    }
}

fun WorkspaceViewModel.setSelectedViseme3D(viseme: VisemeId) {
    _ui3D.update { it.copy(selectedVisemeId = viseme) }
}

fun WorkspaceViewModel.addVisemeAtCurrentFrame3D(viseme: VisemeId = _ui3D.value.selectedVisemeId, holdFrames: Float = 3f) {
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val caps = FacialAndLipSyncEngine.inspectFacialRigCapabilities(scene.objects, ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull())
    val targetId = caps.targetMeshId ?: caps.armatureId ?: return
    val frame = _ui3D.value.subFrame
    mutateProject(statusMsg = "Placed viseme ${viseme.name} @ ${frame.roundToInt()}") { doc ->
        doc.copy(
            state3D = Workspace3DPhase6AnimationController.addVisemeKeyframe(
                doc.state3D,
                targetId,
                frame,
                viseme,
                intensity = 1.0f,
                holdFrames = holdFrames
            )
        )
    }
    scrubFrameFloat3D(frame)
}

fun WorkspaceViewModel.deleteVisemeKey3D(keyId: String) {
    mutateProject(statusMsg = "Deleted viseme key") { doc ->
        doc.copy(state3D = Workspace3DPhase6AnimationController.deleteVisemeKeyframe(doc.state3D, keyId))
    }
    scrubFrameFloat3D(_ui3D.value.subFrame)
}

// ==================== MECHANICAL DRIVERS ====================

fun WorkspaceViewModel.autoDetectMechanicalDrivers3D() {
    mutateProject(statusMsg = "Auto-detected mechanical drivers") { doc ->
        val detected = MechanicalAnimationEngine.autoDetectDrivers(doc.state3D.objects)
        val existingKeys = doc.state3D.mechanicalDrivers.map { "${it.targetObjectId}:${it.targetBoneId ?: ""}:${it.kind.name}" }.toSet()
        val added = detected.filter { "${it.targetObjectId}:${it.targetBoneId ?: ""}:${it.kind.name}" !in existingKeys }
        doc.copy(state3D = doc.state3D.copy(mechanicalDrivers = doc.state3D.mechanicalDrivers + added))
    }
    scrubFrameFloat3D(_ui3D.value.subFrame)
}

fun WorkspaceViewModel.addCustomMechanicalDriver3D(kind: MechanicalDriverKind) {
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val activeSelId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
    val target = activeSelId?.let { id -> scene.objects.firstOrNull { it.id == id } }
        ?: scene.objects.firstOrNull()
        ?: return
    val drv = MechanicalAnimationEngine.newCustomDriver(
        name = "${target.name} ${kind.label.substringBefore(' ')}",
        kind = kind,
        targetObjectId = target.id,
        targetBoneId = target.armatureData?.activeBoneId
    )
    mutateProject(statusMsg = "Added ${kind.label} driver") { doc ->
        doc.copy(state3D = doc.state3D.copy(mechanicalDrivers = doc.state3D.mechanicalDrivers + drv))
    }
}

fun WorkspaceViewModel.updateMechanicalDriver3D(driverId: String, fn: (MechanicalDriverSpec) -> MechanicalDriverSpec) {
    mutateProject(isContinuous = true, statusMsg = "Updated mechanical driver") { doc ->
        doc.copy(state3D = doc.state3D.copy(mechanicalDrivers = doc.state3D.mechanicalDrivers.map { if (it.id == driverId) fn(it) else it }))
    }
    scrubFrameFloat3D(_ui3D.value.subFrame)
}

fun WorkspaceViewModel.deleteMechanicalDriver3D(driverId: String) {
    mutateProject(statusMsg = "Removed driver") { doc ->
        doc.copy(state3D = doc.state3D.copy(mechanicalDrivers = doc.state3D.mechanicalDrivers.filterNot { it.id == driverId }))
    }
}

// ==================== STATE MACHINE ====================

fun WorkspaceViewModel.toggleStateMachineEnabled3D() {
    mutateProject(statusMsg = "Toggled State Machine") { doc ->
        val populated = Workspace3DPhase6AnimationController.ensureStarterStateMachine(doc.state3D)
        doc.copy(state3D = doc.state3D.copy(stateMachine = populated.copy(enabled = !populated.enabled)))
    }
}

fun WorkspaceViewModel.updateStateMachine3D(fn: (AnimationStateMachine) -> AnimationStateMachine) {
    mutateProject(statusMsg = "Updated state machine") { doc ->
        val populated = Workspace3DPhase6AnimationController.ensureStarterStateMachine(doc.state3D)
        doc.copy(state3D = doc.state3D.copy(stateMachine = fn(populated)))
    }
}

fun WorkspaceViewModel.triggerStateMachineParameter3D(paramId: String) {
    mutateProject(recordUndo = false, statusMsg = "Fired state trigger") { doc ->
        val sm = doc.state3D.stateMachine
        doc.copy(
            state3D = doc.state3D.copy(
                stateMachine = sm.copy(
                    parameters = sm.parameters.map { p -> if (p.id == paramId) p.copy(triggerPending = true) else p }
                )
            )
        )
    }
}

fun WorkspaceViewModel.stepStateMachinePlayback3D(dtSec: Float = 0.042f) {
    val scene = _shell.value.project?.state3D ?: return
    val nextElapsed = _ui3D.value.stateMachineElapsedSec + dtSec
    val snap = AnimationStateMachineEngine.stepStateMachine(scene.stateMachine, scene.animationClips, nextElapsed)
        ?: return

    val primaryClip = scene.animationClips.firstOrNull { it.id == snap.primaryClipId }
    val primaryEval = AnimationEvaluator.evaluateSceneAtFrame(
        clip = primaryClip,
        objects = scene.objects,
        materials = scene.materials,
        frame = snap.primaryFrame,
        legacyKeyframes = scene.keyframes,
        drivers = scene.mechanicalDrivers,
        syncPoseRegistry = false
    )

    val finalEval = if (snap.secondaryClipId != null && snap.blendWeight > 0f) {
        val secClip = scene.animationClips.firstOrNull { it.id == snap.secondaryClipId }
        val secEval = AnimationEvaluator.evaluateSceneAtFrame(
            clip = secClip,
            objects = scene.objects,
            materials = scene.materials,
            frame = snap.secondaryFrame,
            legacyKeyframes = scene.keyframes,
            drivers = scene.mechanicalDrivers,
            syncPoseRegistry = false
        )
        AnimationStateMachineEngine.blendEvaluatedScenes(primaryEval, secEval, snap.blendWeight)
    } else primaryEval

    _ui3D.update {
        it.copy(
            stateMachineElapsedSec = nextElapsed,
            stateMachineStatusText = snap.statusText,
            stateMachineBlendProgress = snap.blendWeight,
            subFrame = snap.primaryFrame,
            rigPoseRevision = it.rigPoseRevision + 1L
        )
    }

    mutateProject(recordUndo = false) { doc ->
        doc.copy(
            state3D = doc.state3D.copy(
                stateMachine = snap.nextStateMachine,
                currentFrame = snap.primaryFrame.roundToInt(),
                objects = finalEval.objects,
                materials = finalEval.materials
            )
        )
    }
}

// ==================== BAKING & CLEANUP ====================

fun WorkspaceViewModel.previewBakeOperation3D(op: BakeOperationType, tolerance: Float = 0.02f) {
    val scene = _shell.value.project?.state3D ?: return
    val clip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    val summary = AnimationBakingEngine.previewBake(clip, scene.objects, scene.mechanicalDrivers, op, tolerance)
    _ui3D.update { it.copy(pendingBakePreview = summary, pendingBakeOp = op) }
}

fun WorkspaceViewModel.confirmPendingBakeOperation3D(tolerance: Float = 0.02f) {
    val op = _ui3D.value.pendingBakeOp ?: return
    mutateProject(statusMsg = "Applied ${op.label}") { doc ->
        val nextScene = Workspace3DPhase6AnimationController.withUpdatedActiveClip(doc.state3D) { clip ->
            AnimationBakingEngine.executeBake(clip, doc.state3D.objects, doc.state3D.mechanicalDrivers, op, tolerance)
        }
        val extraCleanedDrivers = if (op == BakeOperationType.BAKE_MECHANICAL_DRIVERS) {
            nextScene.copy(mechanicalDrivers = nextScene.mechanicalDrivers.map { it.copy(enabled = false) })
        } else nextScene
        doc.copy(state3D = extraCleanedDrivers)
    }
    _ui3D.update { it.copy(pendingBakePreview = null, pendingBakeOp = null) }
}

fun WorkspaceViewModel.discardPendingBakeOperation3D() {
    _ui3D.update { it.copy(pendingBakePreview = null, pendingBakeOp = null) }
}
