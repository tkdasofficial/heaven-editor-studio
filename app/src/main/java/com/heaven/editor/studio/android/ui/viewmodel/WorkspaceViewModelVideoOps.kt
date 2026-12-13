package com.heaven.editor.studio.android.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.domain.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

private fun nextClipId(prefix: String): String =
    "${prefix}_${UUID.randomUUID().toString().take(8)}"

internal fun WorkspaceViewModel.reconcileVideoSelectionAfterHistory(doc: ProjectDocument) {
    val curClipId = _videoUi.value.selectedClipId
    val exists = curClipId != null && doc.videoState.findClip(curClipId) != null
    val fallbackClip = if (exists) doc.videoState.findClip(curClipId) else doc.videoState.allClips().firstOrNull()
    _videoUi.update {
        it.copy(
            selectedClipId = fallbackClip?.id,
            selectedTrackId = fallbackClip?.trackId ?: it.selectedTrackId
        )
    }
    val linkedObjId = fallbackClip?.linked3DObjectId
    if (linkedObjId != null && doc.state3D.objects.any { it.id == linkedObjId }) {
        _ui3D.update { it.copy(selectedObjectIds = setOf(linkedObjId), primarySelectedObjectId = linkedObjId) }
    }
}

// =========================================================================
// PLAYBACK & TIMELINE NAVIGATION
// =========================================================================

fun WorkspaceViewModel.toggleVideoPlayback() {
    val nextPlaying = !_videoUi.value.isPlaying
    _videoUi.update { it.copy(isPlaying = nextPlaying) }
    videoPlaybackJob?.cancel()
    if (!nextPlaying) return

    videoPlaybackJob = viewModelScope.launch {
        while (isActive && _videoUi.value.isPlaying) {
            val doc = _shell.value.project ?: break
            val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
            val speed = doc.videoState.playbackSpeed.coerceIn(0.1f, 8.0f)
            val stepDelayMs = (1000f / (fps * speed)).toLong().coerceIn(8L, 500L)
            delay(stepDelayMs)

            val latest = _shell.value.project ?: break
            val vs = latest.videoState
            val maxEnd = (vs.allClips().maxOfOrNull { it.endFrameExclusive } ?: vs.totalFrames)
                .coerceIn(1, vs.totalFrames)
            val nextFrame = vs.currentFrame + 1
            if (nextFrame < maxEnd) {
                setVideoPlayheadInternal(nextFrame)
            } else {
                // Loop cleanly back to start or pause when reaching sequence end; keep responsive Play/Pause state
                _videoUi.update { it.copy(isPlaying = false) }
                setVideoPlayheadInternal(maxEnd - 1)
                break
            }
        }
    }
}

fun WorkspaceViewModel.pauseVideoPlayback() {
    if (_videoUi.value.isPlaying) {
        _videoUi.update { it.copy(isPlaying = false) }
    }
    videoPlaybackJob?.cancel()
}

fun WorkspaceViewModel.stepVideoFrame(deltaFrames: Int) {
    pauseVideoPlayback()
    val doc = _shell.value.project ?: return
    val vs = doc.videoState
    val next = (vs.currentFrame + deltaFrames).coerceIn(0, (vs.totalFrames - 1).coerceAtLeast(0))
    setVideoPlayheadInternal(next)
}

fun WorkspaceViewModel.jumpToVideoStart() {
    pauseVideoPlayback()
    setVideoPlayheadInternal(0)
}

fun WorkspaceViewModel.jumpToVideoEnd() {
    pauseVideoPlayback()
    val doc = _shell.value.project ?: return
    val vs = doc.videoState
    val endFrame = ((vs.allClips().maxOfOrNull { it.endFrameExclusive } ?: vs.totalFrames) - 1)
        .coerceIn(0, (vs.totalFrames - 1).coerceAtLeast(0))
    setVideoPlayheadInternal(endFrame)
}

fun WorkspaceViewModel.scrubVideoFrame(frame: Int) {
    val doc = _shell.value.project ?: return
    val clamped = frame.coerceIn(0, (doc.videoState.totalFrames - 1).coerceAtLeast(0))
    setVideoPlayheadInternal(clamped)
}

fun WorkspaceViewModel.setVideoPlaybackSpeed(speed: Float) {
    val clamped = speed.coerceIn(0.25f, 4.0f)
    mutateProject(recordUndo = false, statusMsg = "Playback Speed: ${clamped}x") { doc ->
        doc.copy(videoState = doc.videoState.copy(playbackSpeed = clamped))
    }
}

private fun WorkspaceViewModel.setVideoPlayheadInternal(frame: Int) {
    _shell.update { state ->
        val p = state.project ?: return@update state
        if (p.videoState.currentFrame == frame) return@update state
        state.copy(project = p.copy(videoState = p.videoState.copy(currentFrame = frame)))
    }
    _renderTick.value++
}

// =========================================================================
// SIDE PANELS, SELECTION & WORKSPACE CUSTOMIZATION
// =========================================================================

fun WorkspaceViewModel.toggleVideoLeftPanel() {
    _videoUi.update {
        val next = !it.leftPanelOpen
        it.copy(leftPanelOpen = next, activeLeftTool = if (next) it.activeLeftTool else null)
    }
}

fun WorkspaceViewModel.toggleVideoRightPanel() {
    _videoUi.update { it.copy(rightPanelOpen = !it.rightPanelOpen) }
}

fun WorkspaceViewModel.closeVideoSidePanels() {
    _videoUi.update { it.copy(leftPanelOpen = false, rightPanelOpen = false, activeLeftTool = null) }
}

fun WorkspaceViewModel.toggleVideoLeftCategory(cat: VideoLeftToolCategory) {
    _videoUi.update { st ->
        val nextSet = if (cat in st.expandedCategories) st.expandedCategories - cat else st.expandedCategories + cat
        st.copy(expandedCategories = nextSet)
    }
}

fun WorkspaceViewModel.openVideoLeftTool(toolId: VideoLeftToolId) {
    _videoUi.update { it.copy(leftPanelOpen = true, activeLeftTool = toolId) }
}

fun WorkspaceViewModel.closeVideoLeftTool() {
    _videoUi.update { it.copy(activeLeftTool = null) }
}

fun WorkspaceViewModel.selectVideoClip(clipId: String?, trackId: String? = null) {
    val doc = _shell.value.project
    val clip = doc?.videoState?.findClip(clipId)
    _videoUi.update {
        it.copy(
            selectedClipId = clip?.id ?: clipId,
            selectedTrackId = clip?.trackId ?: trackId ?: it.selectedTrackId
        )
    }
    val objId = clip?.linked3DObjectId
    if (objId != null && doc.state3D.objects.any { it.id == objId }) {
        _ui3D.update { it.copy(selectedObjectIds = setOf(objId), primarySelectedObjectId = objId) }
    }
}

fun WorkspaceViewModel.setVideoTimelineZoom(zoom: Float) {
    _videoUi.update { it.copy(timelineZoom = zoom.coerceIn(0.45f, 3.5f)) }
}

fun WorkspaceViewModel.setVideoPreviewZoom(zoom: Float, fitToScreen: Boolean = false) {
    _videoUi.update {
        it.copy(
            previewZoom = if (fitToScreen) 1.0f else zoom.coerceIn(0.4f, 3.0f),
            previewFitToScreen = fitToScreen
        )
    }
}

fun WorkspaceViewModel.toggleVideoSafeAreaGuides() {
    _videoUi.update { it.copy(showSafeAreaGuides = !it.showSafeAreaGuides) }
}

fun WorkspaceViewModel.toggleVideoGridGuides() {
    _videoUi.update { it.copy(showGridGuides = !it.showGridGuides) }
}

fun WorkspaceViewModel.toggleVideoWaveforms() {
    _videoUi.update { it.copy(showWaveforms = !it.showWaveforms) }
}

fun WorkspaceViewModel.toggleVideoCompactTimeline() {
    _videoUi.update { it.copy(timelineCompactMode = !it.timelineCompactMode) }
}

fun WorkspaceViewModel.openVideoQuickDialog(dialog: VideoQuickDialog) {
    _videoUi.update { it.copy(activeQuickDialog = dialog) }
}

fun WorkspaceViewModel.updateVideoSequenceFormat(aspect: VideoAspectPreset, fps: Int) {
    mutateProject(statusMsg = "Sequence: ${aspect.label} • ${fps}fps") { doc ->
        doc.copy(
            videoConfig = doc.videoConfig.copy(
                widthPx = aspect.widthPx,
                heightPx = aspect.heightPx,
                aspectRatio = aspect.label,
                frameRateFps = fps.coerceIn(12, 120)
            )
        )
    }
}

// =========================================================================
// TRACK TOGGLES & CLIP MUTATORS (WITH UNDO/REDO)
// =========================================================================

fun WorkspaceViewModel.toggleVideoTrackFlag(trackId: String, flag: String) {
    mutateProject(statusMsg = "Track updated") { doc ->
        val nextTracks = doc.videoState.tracks.map { tr ->
            if (tr.id != trackId) tr
            else when (flag) {
                "mute" -> tr.copy(muted = !tr.muted)
                "hide" -> tr.copy(hidden = !tr.hidden)
                "lock" -> tr.copy(locked = !tr.locked)
                else -> tr
            }
        }
        doc.copy(videoState = doc.videoState.copy(tracks = nextTracks))
    }
}

fun WorkspaceViewModel.updateSelectedVideoClip(
    recordUndo: Boolean = true,
    isContinuous: Boolean = false,
    statusMsg: String = "",
    transform: (VideoClip) -> VideoClip
) {
    val clipId = _videoUi.value.selectedClipId ?: return
    mutateProject(recordUndo = recordUndo, isContinuous = isContinuous, statusMsg = statusMsg) { doc ->
        val nextTracks = doc.videoState.tracks.map { tr ->
            if (tr.locked) tr
            else tr.copy(clips = tr.clips.map { c -> if (c.id == clipId) transform(c) else c })
        }
        val tempState = doc.videoState.copy(tracks = nextTracks)
        doc.copy(videoState = tempState.copy(totalFrames = tempState.recomputeTotalFrames()))
    }
}

fun WorkspaceViewModel.moveOrTrimVideoClipOnTimeline(
    clipId: String,
    newStartFrame: Int? = null,
    newDurationFrames: Int? = null,
    isContinuous: Boolean = true
) {
    mutateProject(recordUndo = true, isContinuous = isContinuous, statusMsg = "Clip timing adjusted") { doc ->
        val nextTracks = doc.videoState.tracks.map { tr ->
            if (tr.locked) tr
            else tr.copy(
                clips = tr.clips.map { c ->
                    if (c.id != clipId) c
                    else {
                        val s = (newStartFrame ?: c.startFrame).coerceAtLeast(0)
                        val d = (newDurationFrames ?: c.durationFrames).coerceAtLeast(6)
                        c.copy(startFrame = s, durationFrames = d)
                    }
                }
            )
        }
        val vs = doc.videoState.copy(tracks = nextTracks)
        doc.copy(videoState = vs.copy(totalFrames = vs.recomputeTotalFrames()))
    }
}

// =========================================================================
// BOTTOM QUICK ACTIONS (14 ONE-CLICK ACTIONS)
// =========================================================================

fun WorkspaceViewModel.splitSelectedVideoClipAtPlayhead() {
    val clipId = _videoUi.value.selectedClipId ?: return
    val doc = _shell.value.project ?: return
    val playhead = doc.videoState.currentFrame
    val target = doc.videoState.findClip(clipId) ?: return
    if (playhead <= target.startFrame + 2 || playhead >= target.endFrameExclusive - 2) {
        _shell.update { it.copy(statusHint = "Move playhead inside the clip to split") }
        return
    }
    val rightId = nextClipId("clip_split")
    mutateProject(statusMsg = "Split clip at ${formatVideoTimecode(playhead, doc.videoConfig.frameRateFps)}") { d ->
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id != target.trackId || tr.locked) tr
            else {
                val leftDur = (playhead - target.startFrame).coerceAtLeast(2)
                val rightDur = (target.endFrameExclusive - playhead).coerceAtLeast(2)
                val leftClip = target.copy(
                    durationFrames = leftDur,
                    transitionOut = VideoTransitionSpec()
                )
                val rightClip = target.copy(
                    id = rightId,
                    name = "${target.name} (2)",
                    startFrame = playhead,
                    durationFrames = rightDur,
                    trimInFrames = target.trimInFrames + leftDur,
                    transitionIn = VideoTransitionSpec()
                )
                val replaced = tr.clips.flatMap { c ->
                    if (c.id == target.id) listOf(leftClip, rightClip) else listOf(c)
                }.sortedBy { it.startFrame }
                tr.copy(clips = replaced)
            }
        }
        d.copy(videoState = d.videoState.copy(tracks = nextTracks))
    }
    selectVideoClip(rightId, target.trackId)
}

fun WorkspaceViewModel.trimSelectedVideoClip(trimStartDelta: Int, trimEndDelta: Int) {
    updateSelectedVideoClip(statusMsg = "Trimmed clip") { c ->
        val nextStart = (c.startFrame + trimStartDelta).coerceAtLeast(0)
        val actualStartShift = nextStart - c.startFrame
        val nextDur = (c.durationFrames - actualStartShift - trimEndDelta).coerceAtLeast(6)
        c.copy(
            startFrame = nextStart,
            durationFrames = nextDur,
            trimInFrames = (c.trimInFrames + actualStartShift).coerceAtLeast(0),
            trimOutFrames = (c.trimOutFrames + trimEndDelta).coerceAtLeast(0)
        )
    }
}

fun WorkspaceViewModel.cropSelectedVideoClip(left: Float, top: Float, right: Float, bottom: Float) {
    updateSelectedVideoClip(statusMsg = "Cropped clip") { c ->
        c.copy(
            cropLeft = left.coerceIn(0f, 0.42f),
            cropTop = top.coerceIn(0f, 0.42f),
            cropRight = right.coerceIn(0f, 0.42f),
            cropBottom = bottom.coerceIn(0f, 0.42f)
        )
    }
}

fun WorkspaceViewModel.rotateSelectedVideoClip(deltaDeg: Float = 90f) {
    updateSelectedVideoClip(statusMsg = "Rotated clip") { c ->
        val next = ((c.rotationDeg + deltaDeg) % 360f + 360f) % 360f
        c.copy(rotationDeg = next)
    }
}

fun WorkspaceViewModel.flipSelectedVideoClip(horizontal: Boolean = true) {
    updateSelectedVideoClip(statusMsg = if (horizontal) "Flipped Horizontal" else "Flipped Vertical") { c ->
        if (horizontal) c.copy(flipH = !c.flipH) else c.copy(flipV = !c.flipV)
    }
}

fun WorkspaceViewModel.duplicateSelectedVideoClip() {
    val clipId = _videoUi.value.selectedClipId ?: return
    val doc = _shell.value.project ?: return
    val src = doc.videoState.findClip(clipId) ?: return
    val dupId = nextClipId("clip_dup")
    var cloned3DId: String? = null

    mutateProject(statusMsg = "Duplicated ${src.name}") { d ->
        var nextState3D = d.state3D
        if (src.linked3DObjectId != null) {
            val origObj = d.state3D.objects.firstOrNull { it.id == src.linked3DObjectId }
            if (origObj != null) {
                val newObjId = "obj3d_${UUID.randomUUID().toString().take(8)}"
                cloned3DId = newObjId
                val clonedObj = origObj.copy(
                    id = newObjId,
                    name = "${origObj.name} Copy",
                    transform = origObj.transform.copy(locX = origObj.transform.locX + 0.6)
                )
                nextState3D = nextState3D.copy(objects = nextState3D.objects + clonedObj)
            }
        }
        val dupClip = src.copy(
            id = dupId,
            name = "${src.name} Copy",
            startFrame = src.endFrameExclusive,
            posX = (src.posX + 0.05f).coerceIn(-0.85f, 0.85f),
            posY = (src.posY + 0.05f).coerceIn(-0.85f, 0.85f),
            linked3DObjectId = cloned3DId ?: src.linked3DObjectId
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id == src.trackId) tr.copy(clips = (tr.clips + dupClip).sortedBy { it.startFrame })
            else tr
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(
            state3D = nextState3D,
            videoState = vs.copy(totalFrames = vs.recomputeTotalFrames())
        )
    }
    selectVideoClip(dupId, src.trackId)
}

fun WorkspaceViewModel.deleteSelectedVideoClip() {
    val clipId = _videoUi.value.selectedClipId ?: return
    val doc = _shell.value.project ?: return
    val src = doc.videoState.findClip(clipId) ?: return
    var nextSelectionId: String? = null
    mutateProject(statusMsg = "Deleted ${src.name}") { d ->
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id != src.trackId) tr
            else {
                val remaining = tr.clips.filterNot { it.id == clipId }
                if (nextSelectionId == null) nextSelectionId = remaining.firstOrNull()?.id
                tr.copy(clips = remaining)
            }
        }
        val stillLinked = nextTracks.flatMap { it.clips }.any { it.linked3DObjectId == src.linked3DObjectId }
        val nextObjects = if (src.linked3DObjectId != null && !stillLinked) {
            d.state3D.objects.filterNot { it.id == src.linked3DObjectId }
        } else {
            d.state3D.objects
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(
            state3D = d.state3D.copy(objects = nextObjects),
            videoState = vs.copy(totalFrames = vs.recomputeTotalFrames())
        )
    }
    val remainingFallback = nextSelectionId ?: _shell.value.project?.videoState?.allClips()?.firstOrNull()?.id
    selectVideoClip(remainingFallback)
}

fun WorkspaceViewModel.freezeFrameSelectedVideoClip() {
    val clipId = _videoUi.value.selectedClipId ?: return
    val doc = _shell.value.project ?: return
    val src = doc.videoState.findClip(clipId) ?: return
    if (src.type == VideoTrackType.AUDIO) return
    val freezeId = nextClipId("clip_freeze")
    val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
    val holdDuration = fps * 2 // 2-second freeze frame
    val insertAt = doc.videoState.currentFrame.coerceIn(src.startFrame, src.endFrameExclusive)

    mutateProject(statusMsg = "Added Freeze Frame (${holdDuration}f)") { d ->
        val freezeClip = src.copy(
            id = freezeId,
            name = "${src.name} Freeze",
            startFrame = insertAt,
            durationFrames = holdDuration,
            isFreezeFrame = true,
            freezeSourceFrame = insertAt,
            speed = 0f,
            transitionIn = VideoTransitionSpec(),
            transitionOut = VideoTransitionSpec()
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id != src.trackId) tr
            else {
                val shifted = tr.clips.map { c ->
                    if (c.startFrame >= insertAt && c.id != src.id) {
                        c.copy(startFrame = c.startFrame + holdDuration)
                    } else if (c.id == src.id && insertAt > c.startFrame && insertAt < c.endFrameExclusive) {
                        c.copy(durationFrames = insertAt - c.startFrame)
                    } else c
                }
                tr.copy(clips = (shifted + freezeClip).sortedBy { it.startFrame })
            }
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(videoState = vs.copy(totalFrames = vs.recomputeTotalFrames()))
    }
    selectVideoClip(freezeId, src.trackId)
}

fun WorkspaceViewModel.applyVideoSpeedPreset(speed: Float) {
    val clamped = speed.coerceIn(0.25f, 4.0f)
    updateSelectedVideoClip(statusMsg = "Clip Speed: ${clamped}x") { c ->
        val ratio = (c.speed.coerceAtLeast(0.1f)) / clamped
        val nextDur = (c.durationFrames * ratio).roundToInt().coerceIn(6, 3600)
        c.copy(speed = clamped, durationFrames = nextDur, isFreezeFrame = false)
    }
}

fun WorkspaceViewModel.addTextVideoClip(initialText: String = "HEAVEN Title") {
    val doc = _shell.value.project ?: return
    val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
    val start = doc.videoState.currentFrame
    val newId = nextClipId("clip_txt")
    mutateProject(statusMsg = "Added Text Clip") { d ->
        val clip = VideoClip(
            id = newId,
            trackId = "track_text",
            type = VideoTrackType.TEXT,
            name = initialText.take(18).ifBlank { "Title" },
            startFrame = start,
            durationFrames = fps * 3,
            text = VideoTextSpec(text = initialText.ifBlank { "Title" })
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id == "track_text") tr.copy(clips = (tr.clips + clip).sortedBy { it.startFrame })
            else tr
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(videoState = vs.copy(totalFrames = vs.recomputeTotalFrames()))
    }
    selectVideoClip(newId, "track_text")
}

fun WorkspaceViewModel.addImageVideoClip(label: String = "Image Overlay", uriString: String = "") {
    val doc = _shell.value.project ?: return
    val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
    val start = doc.videoState.currentFrame
    val newId = nextClipId("clip_img")
    mutateProject(statusMsg = "Added Image Clip") { d ->
        val clip = VideoClip(
            id = newId,
            trackId = "track_image",
            type = VideoTrackType.IMAGE,
            name = label,
            startFrame = start,
            durationFrames = fps * 3,
            scaleX = 0.55f,
            scaleY = 0.55f,
            sourceUri = uriString,
            accentGrayTone = 0.42f
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id == "track_image") tr.copy(clips = (tr.clips + clip).sortedBy { it.startFrame })
            else tr
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(videoState = vs.copy(totalFrames = vs.recomputeTotalFrames()))
    }
    selectVideoClip(newId, "track_image")
}

fun WorkspaceViewModel.addAudioVideoClip(label: String = "Studio Audio", uriString: String = "") {
    val doc = _shell.value.project ?: return
    val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
    val start = doc.videoState.currentFrame
    val newId = nextClipId("clip_aud")
    mutateProject(statusMsg = "Added Audio Clip") { d ->
        val clip = VideoClip(
            id = newId,
            trackId = "track_a1",
            type = VideoTrackType.AUDIO,
            name = label,
            startFrame = start,
            durationFrames = fps * 4,
            sourceUri = uriString,
            audio = VideoAudioSpec(volume = 0.85f, fadeInFrames = 8, fadeOutFrames = 8)
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id == "track_a1") tr.copy(clips = (tr.clips + clip).sortedBy { it.startFrame })
            else tr
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(videoState = vs.copy(totalFrames = vs.recomputeTotalFrames()))
    }
    selectVideoClip(newId, "track_a1")
}

fun WorkspaceViewModel.addTransitionToSelectedVideoClip(
    type: VideoTransitionType,
    durationFrames: Int = 15,
    isOut: Boolean = false
) {
    updateSelectedVideoClip(statusMsg = "Transition: ${type.label}") { c ->
        val safeDur = durationFrames.coerceIn(3, (c.durationFrames / 2).coerceAtLeast(3))
        val spec = VideoTransitionSpec(type = type, durationFrames = safeDur)
        if (isOut) c.copy(transitionOut = spec) else c.copy(transitionIn = spec)
    }
}

fun WorkspaceViewModel.add3DObjectVideoClip(primitiveType: PrimitiveType = PrimitiveType.CUBE) {
    val doc = _shell.value.project ?: return
    val fps = doc.videoConfig.frameRateFps.coerceIn(1, 120)
    val start = doc.videoState.currentFrame
    val clipId = nextClipId("clip_3d")
    val objId = "obj3d_${UUID.randomUUID().toString().take(8)}"

    mutateProject(statusMsg = "Added 3D ${primitiveType.label}") { d ->
        val existingCount = d.state3D.objects.size
        val offsetX = (existingCount % 3) * 0.9f - (if (existingCount == 0) 0f else 0.45f)
        val newObj = SceneObject3D(
            id = objId,
            name = "3D ${primitiveType.label} ${existingCount + 1}",
            kind = ObjectKind3D.MESH,
            primitiveType = primitiveType,
            paramA = primitiveType.defaultParamA,
            paramB = primitiveType.defaultParamB,
            transform = Transform3D(locX = offsetX.toDouble()),
            materialId = d.state3D.materials.firstOrNull()?.id
        )
        val clip = VideoClip(
            id = clipId,
            trackId = "track_3d",
            type = VideoTrackType.OBJECT_3D,
            name = newObj.name,
            startFrame = start,
            durationFrames = fps * 4,
            linked3DObjectId = objId
        )
        val nextTracks = d.videoState.tracks.map { tr ->
            if (tr.id == "track_3d") tr.copy(clips = (tr.clips + clip).sortedBy { it.startFrame })
            else tr
        }
        val vs = d.videoState.copy(tracks = nextTracks)
        d.copy(
            state3D = d.state3D.copy(objects = d.state3D.objects + newObj),
            videoState = vs.copy(totalFrames = vs.recomputeTotalFrames())
        )
    }
    selectVideoClip(clipId, "track_3d")
}

// =========================================================================
// EFFECTS STACK, 3D OBJECT BRIDGE & COLOR GRADING HELPERS
// =========================================================================

fun WorkspaceViewModel.addEffectToSelectedVideoClip(
    kind: VideoEffectKind,
    filterPreset: VideoFilterPreset = VideoFilterPreset.CINEMA
) {
    updateSelectedVideoClip(statusMsg = "Added ${kind.label}") { c ->
        val label = if (kind == VideoEffectKind.FILTER) filterPreset.label else kind.label
        val node = VideoEffectNode(
            id = nextClipId("fx"),
            kind = kind,
            name = label,
            intensity = 0.55f,
            enabled = true,
            filterPreset = filterPreset
        )
        c.copy(effects = c.effects + node)
    }
}

fun WorkspaceViewModel.updateEffectOnSelectedVideoClip(
    effectId: String,
    intensity: Float? = null,
    enabled: Boolean? = null,
    filterPreset: VideoFilterPreset? = null,
    isContinuous: Boolean = false
) {
    updateSelectedVideoClip(
        recordUndo = true,
        isContinuous = isContinuous,
        statusMsg = "Updated effect"
    ) { c ->
        c.copy(
            effects = c.effects.map { eff ->
                if (eff.id != effectId) eff
                else eff.copy(
                    intensity = intensity?.coerceIn(0f, 1f) ?: eff.intensity,
                    enabled = enabled ?: eff.enabled,
                    filterPreset = filterPreset ?: eff.filterPreset,
                    name = if (filterPreset != null && eff.kind == VideoEffectKind.FILTER) filterPreset.label else eff.name
                )
            }
        )
    }
}

fun WorkspaceViewModel.reorderEffectOnSelectedVideoClip(effectId: String, direction: Int) {
    updateSelectedVideoClip(statusMsg = "Reordered effects") { c ->
        val list = c.effects.toMutableList()
        val idx = list.indexOfFirst { it.id == effectId }
        val target = (idx + direction)
        if (idx >= 0 && target in list.indices) {
            val item = list.removeAt(idx)
            list.add(target, item)
        }
        c.copy(effects = list)
    }
}

fun WorkspaceViewModel.removeEffectFromSelectedVideoClip(effectId: String) {
    updateSelectedVideoClip(statusMsg = "Removed effect") { c ->
        c.copy(effects = c.effects.filterNot { it.id == effectId })
    }
}

fun WorkspaceViewModel.updateVideoLinked3DObject(
    objectId: String,
    isContinuous: Boolean = false,
    statusMsg: String = "3D Object Updated",
    mutator: (SceneObject3D) -> SceneObject3D
) {
    mutateProject(recordUndo = true, isContinuous = isContinuous, statusMsg = statusMsg) { d ->
        d.copy(
            state3D = d.state3D.copy(
                objects = d.state3D.objects.map { obj -> if (obj.id == objectId) mutator(obj) else obj }
            )
        )
    }
}

fun WorkspaceViewModel.updateVideoLinked3DMaterial(
    materialId: String?,
    isContinuous: Boolean = false,
    mutator: (MaterialSlot3D) -> MaterialSlot3D
) {
    if (materialId.isNullOrBlank()) return
    mutateProject(recordUndo = true, isContinuous = isContinuous, statusMsg = "3D Material Updated") { d ->
        val mats = d.state3D.materials
        d.copy(
            state3D = d.state3D.copy(
                materials = mats.map { mat -> if (mat.id == materialId) mutator(mat) else mat }
            )
        )
    }
}

fun WorkspaceViewModel.updateVideoSceneLighting(
    isContinuous: Boolean = false,
    mutator: (Environment3DState) -> Environment3DState
) {
    mutateProject(recordUndo = true, isContinuous = isContinuous, statusMsg = "3D Lighting Updated") { d ->
        d.copy(state3D = d.state3D.copy(environment = mutator(d.state3D.environment)))
    }
}

fun WorkspaceViewModel.updateVideoSceneCamera(
    isContinuous: Boolean = false,
    mutator: (Camera3DState) -> Camera3DState
) {
    val nextCam = mutator(_liveCamera3D.value)
    _liveCamera3D.value = nextCam
    mutateProject(recordUndo = true, isContinuous = isContinuous, statusMsg = "3D Camera Updated") { d ->
        d.copy(state3D = d.state3D.copy(camera = nextCam))
    }
}
