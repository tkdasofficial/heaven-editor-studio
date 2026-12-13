package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.NameInputDialog
import com.heaven.editor.studio.android.ui.components.ProjectDetailsDialog
import com.heaven.editor.studio.android.ui.components.UnsavedChangesDialog
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.*
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun VideoWorkspaceScreen(
    shellState: WorkspaceShellState,
    ui3D: Workspace3DUiState,
    settings: AppSettings,
    renderTick: Long,
    renderTickFlow: StateFlow<Long>?,
    viewModel: WorkspaceViewModel,
    onOpenToolSearch: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onLeaveConfirmed: () -> Unit
) {
    val doc = shellState.project ?: return
    val videoUi by viewModel.videoUi.collectAsStateWithLifecycle()
    val manualRebaseNonce by viewModel.manualRebaseNonce.collectAsStateWithLifecycle()
    val sc = LocalStudioColors.current

    val vDoc = doc.videoState
    val selectedClip = remember(vDoc.tracks, videoUi.selectedClipId) {
        vDoc.findClip(videoUi.selectedClipId)
    }
    val adaptiveConfig = remember(
        viewModel.deviceCapabilities,
        settings.viewportQuality,
        doc.state3D.largeWorld.customRenderDistanceMeters
    ) {
        viewModel.adaptiveConfigFor(settings, doc.state3D, isInteracting = false)
    }

    var showProjectMenu by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var showProjectInfoDialog by remember { mutableStateOf(false) }
    var nameDialogError by remember { mutableStateOf<String?>(null) }

    val handleLeaveRequest = {
        viewModel.pauseVideoPlayback()
        if (shellState.saveState == SaveState.MODIFIED ||
            shellState.saveState == SaveState.SAVE_FAILED ||
            shellState.saveState == SaveState.SAVING ||
            shellState.saveState == SaveState.RECOVERED
        ) {
            showUnsavedDialog = true
        } else {
            onLeaveConfirmed()
        }
    }

    BackHandler {
        when {
            videoUi.activeQuickDialog != VideoQuickDialog.NONE -> viewModel.openVideoQuickDialog(VideoQuickDialog.NONE)
            videoUi.leftPanelOpen && videoUi.activeLeftTool != null -> viewModel.closeVideoLeftTool()
            videoUi.leftPanelOpen || videoUi.rightPanelOpen -> viewModel.closeVideoSidePanels()
            else -> handleLeaveRequest()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.backdrop)
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).union(WindowInsets.ime))
            .clipToBounds()
            .testTag("video_workspace_root")
    ) {
        val panelWidth = (maxWidth * 0.29f).coerceIn(208.dp, 260.dp)

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Header — Playback Left Cluster + Undo/Redo & Customization Right Cluster
            VideoTopPlaybackHeader(
                fps = doc.videoConfig.frameRateFps,
                videoDoc = vDoc,
                videoUi = videoUi,
                canUndo = shellState.canUndo,
                canRedo = shellState.canRedo,
                showProjectMenu = showProjectMenu,
                onToggleProjectMenu = { showProjectMenu = it },
                onHomeBack = handleLeaveRequest,
                onToggleLeftPanel = { viewModel.toggleVideoLeftPanel() },
                onToggleRightPanel = { viewModel.toggleVideoRightPanel() },
                onTogglePlayPause = { viewModel.toggleVideoPlayback() },
                onPrevFrame = { viewModel.stepVideoFrame(-1) },
                onNextFrame = { viewModel.stepVideoFrame(1) },
                onJumpStart = { viewModel.jumpToVideoStart() },
                onJumpEnd = { viewModel.jumpToVideoEnd() },
                onSelectSpeed = { spd -> viewModel.setVideoPlaybackSpeed(spd) },
                onUndo = { viewModel.undo() },
                onRedo = { viewModel.redo() },
                onToggleSafeArea = { viewModel.toggleVideoSafeAreaGuides() },
                onToggleGridGuides = { viewModel.toggleVideoGridGuides() },
                onToggleWaveforms = { viewModel.toggleVideoWaveforms() },
                onToggleCompactTimeline = { viewModel.toggleVideoCompactTimeline() },
                onSaveNow = { viewModel.saveNow() },
                onOpenSaveAs = { nameDialogError = null; showSaveAsDialog = true },
                onOpenRename = { nameDialogError = null; showRenameDialog = true },
                onOpenDetails = { showProjectInfoDialog = true },
                onOpenExport = onOpenExport,
                onOpenToolSearch = onOpenToolSearch,
                onOpenSettings = onOpenSettings,
                onOpenHelp = onOpenHelp
            )

            // 2 + 3. Middle Canvas + Timeline with unobstructed Header & Quick Action Bar
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Main Centered 2D Video Canvas Preview
                    VideoCanvasPreview(
                        doc = doc,
                        ui3D = ui3D,
                        videoUi = videoUi,
                        settings = settings,
                        adaptiveConfig = adaptiveConfig,
                        manualRebaseNonce = manualRebaseNonce,
                        renderTick = renderTick,
                        renderTickFlow = renderTickFlow,
                        viewModel = viewModel,
                        onSelectClip = { clipId -> viewModel.selectVideoClip(clipId) },
                        onDragClipPosition = { dxNorm, dyNorm ->
                            viewModel.updateSelectedVideoClip(isContinuous = true, statusMsg = "Moved layer") { c ->
                                c.copy(
                                    posX = (c.posX + dxNorm * 2f).coerceIn(-1f, 1f),
                                    posY = (c.posY + dyNorm * 2f).coerceIn(-1f, 1f)
                                )
                            }
                        },
                        onDragClipFinish = { viewModel.finishInteractiveEdit3D() },
                        onZoomIn = { viewModel.setVideoPreviewZoom(videoUi.previewZoom + 0.15f, fitToScreen = false) },
                        onZoomOut = { viewModel.setVideoPreviewZoom(videoUi.previewZoom - 0.15f, fitToScreen = false) },
                        onZoomFit = { viewModel.setVideoPreviewZoom(1.0f, fitToScreen = true) },
                        modifier = Modifier
                            .weight(if (videoUi.timelineCompactMode) 0.68f else 0.60f)
                            .fillMaxWidth()
                    )

                    // Lower Multi-Track Synchronized Timeline
                    VideoTimelinePane(
                        fps = doc.videoConfig.frameRateFps,
                        videoDoc = vDoc,
                        videoUi = videoUi,
                        onSelectClip = { clipId, trackId -> viewModel.selectVideoClip(clipId, trackId) },
                        onScrubFrame = { frame -> viewModel.scrubVideoFrame(frame) },
                        onMoveClip = { clipId, startF -> viewModel.moveOrTrimVideoClipOnTimeline(clipId, newStartFrame = startF) },
                        onCommitTimelineGesture = { viewModel.finishInteractiveEdit3D() },
                        onZoomChange = { z -> viewModel.setVideoTimelineZoom(z) },
                        onToggleTrackMute = { id -> viewModel.toggleVideoTrackFlag(id, "mute") },
                        onToggleTrackHide = { id -> viewModel.toggleVideoTrackFlag(id, "hide") },
                        onToggleTrackLock = { id -> viewModel.toggleVideoTrackFlag(id, "lock") },
                        modifier = Modifier
                            .weight(if (videoUi.timelineCompactMode) 0.32f else 0.40f)
                            .fillMaxWidth()
                    )
                }

                // Left Expandable Advanced Editing Tools Drawer + Edge Close Handle
                val slideDurationMs = 240
                androidx.compose.animation.AnimatedVisibility(
                    visible = videoUi.leftPanelOpen,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight(),
                    enter = if (settings.reducedMotion) fadeIn(snap()) else {
                        slideInHorizontally(
                            animationSpec = tween(slideDurationMs, easing = FastOutSlowInEasing),
                            initialOffsetX = { -it }
                        ) + fadeIn(tween(160))
                    },
                    exit = if (settings.reducedMotion) fadeOut(snap()) else {
                        slideOutHorizontally(
                            animationSpec = tween(slideDurationMs, easing = FastOutSlowInEasing),
                            targetOffsetX = { -it }
                        ) + fadeOut(tween(160))
                    },
                    label = "videoLeftDrawer"
                ) {
                    Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                        VideoLeftAdvancedPanel(
                            width = panelWidth,
                            videoUi = videoUi,
                            selectedClip = selectedClip,
                            viewModel = viewModel
                        )
                        PanelEdgeCloseHandle3D(
                            isLeftPanel = true,
                            testTag = "video_left_panel_close",
                            onClose = { viewModel.closeVideoSidePanels() }
                        )
                    }
                }

                // Right Expandable Contextual Inspector Drawer + Edge Close Handle
                androidx.compose.animation.AnimatedVisibility(
                    visible = videoUi.rightPanelOpen,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight(),
                    enter = if (settings.reducedMotion) fadeIn(snap()) else {
                        slideInHorizontally(
                            animationSpec = tween(slideDurationMs, easing = FastOutSlowInEasing),
                            initialOffsetX = { it }
                        ) + fadeIn(tween(160))
                    },
                    exit = if (settings.reducedMotion) fadeOut(snap()) else {
                        slideOutHorizontally(
                            animationSpec = tween(slideDurationMs, easing = FastOutSlowInEasing),
                            targetOffsetX = { it }
                        ) + fadeOut(tween(160))
                    },
                    label = "videoRightDrawer"
                ) {
                    Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                        PanelEdgeCloseHandle3D(
                            isLeftPanel = false,
                            testTag = "video_right_panel_close",
                            onClose = { viewModel.closeVideoSidePanels() }
                        )
                        VideoRightInspectorPanel(
                            width = panelWidth,
                            doc = doc,
                            videoUi = videoUi,
                            selectedClip = selectedClip,
                            viewModel = viewModel
                        )
                    }
                }
            }

            // 4. Bottom Horizontally Scrollable Quick Actions Toolbar (14 actions)
            VideoQuickActionBar(
                selectedClip = selectedClip,
                currentFrame = vDoc.currentFrame,
                videoUi = videoUi,
                onSplit = { viewModel.splitSelectedVideoClipAtPlayhead() },
                onOpenTrim = { viewModel.openVideoQuickDialog(VideoQuickDialog.TRIM) },
                onOpenCrop = { viewModel.openVideoQuickDialog(VideoQuickDialog.CROP) },
                onRotate = { viewModel.rotateSelectedVideoClip(90f) },
                onFlip = { viewModel.flipSelectedVideoClip(horizontal = true) },
                onDuplicate = { viewModel.duplicateSelectedVideoClip() },
                onDelete = { viewModel.deleteSelectedVideoClip() },
                onFreezeFrame = { viewModel.freezeFrameSelectedVideoClip() },
                onOpenSpeedPresets = { viewModel.openVideoQuickDialog(VideoQuickDialog.SPEED_PRESETS) },
                onAddText = { viewModel.addTextVideoClip() },
                onAddImage = { viewModel.addImageVideoClip() },
                onAddAudio = { viewModel.addAudioVideoClip() },
                onOpenTransition = { viewModel.openVideoQuickDialog(VideoQuickDialog.ADD_TRANSITION) },
                onOpenAdd3DObject = { viewModel.openVideoQuickDialog(VideoQuickDialog.ADD_3D_OBJECT) }
            )
        }
    }

    VideoQuickDialogHost(
        dialog = videoUi.activeQuickDialog,
        selectedClip = selectedClip,
        onDismiss = { viewModel.openVideoQuickDialog(VideoQuickDialog.NONE) },
        onTrim = { startDelta, endDelta -> viewModel.trimSelectedVideoClip(startDelta, endDelta) },
        onCrop = { l, t, r, b -> viewModel.cropSelectedVideoClip(l, t, r, b) },
        onSpeedPreset = { spd -> viewModel.applyVideoSpeedPreset(spd) },
        onApplyTransition = { type, dur, out -> viewModel.addTransitionToSelectedVideoClip(type, dur, out) },
        onAdd3DPrimitive = { prim -> viewModel.add3DObjectVideoClip(prim) }
    )

    if (showUnsavedDialog) {
        val isSaving = shellState.saveState == SaveState.SAVING
        UnsavedChangesDialog(
            projectName = doc.metadata.name,
            isSaving = isSaving,
            errorText = shellState.saveErrorMessage,
            onSaveAndLeave = {
                viewModel.saveNow(isAutosave = false) {
                    showUnsavedDialog = false
                    onLeaveConfirmed()
                }
            },
            onLeaveWithoutSaving = {
                viewModel.discardRecoverySnapshotForCurrentProject()
                showUnsavedDialog = false
                onLeaveConfirmed()
            },
            onCancel = { showUnsavedDialog = false }
        )
    }

    if (showRenameDialog) {
        NameInputDialog(
            title = "Rename Video Project",
            initialValue = doc.metadata.name,
            confirmLabel = "Rename",
            errorText = nameDialogError,
            onConfirm = { next ->
                viewModel.renameCurrentProject(next) { err ->
                    if (err != null) nameDialogError = err else showRenameDialog = false
                }
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showSaveAsDialog) {
        NameInputDialog(
            title = "Save As / Local Copy",
            initialValue = "${doc.metadata.name} Copy",
            confirmLabel = "Save Copy",
            errorText = nameDialogError,
            onConfirm = { next ->
                viewModel.saveAsCopy(next) { err ->
                    if (err != null) nameDialogError = err else showSaveAsDialog = false
                }
            },
            onDismiss = { showSaveAsDialog = false }
        )
    }

    if (showProjectInfoDialog) {
        ProjectDetailsDialog(project = doc, onDismiss = { showProjectInfoDialog = false })
    }
}
