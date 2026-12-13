package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact, collapsible mobile-landscape Animation Dock (Timeline Scrubber, Dope Sheet,
 * Interactive F-Curve Graph Editor with Bezier handles, and Lip-Sync Audio/Viseme strip).
 */
@Composable
fun Workspace3DPhase6AnimationDock(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    modifier: Modifier = Modifier,
    compactHeight: Boolean = false
) {
    val activeClip = remember(scene.animationClips, scene.activeClipId, scene.startFrame, scene.endFrame, scene.fps, scene.loopPlayback) {
        Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    }

    val dockVisible = ui3D.mode == Mode3D.ANIMATE || ui3D.animDockExpanded
    if (!dockVisible) {
        // Tiny pill toggle bar when collapsed outside ANIMATE mode if keyframes/clips exist
        return
    }

    val dockTabs = remember {
        listOf(
            AnimWorkspaceSubTab.TIMELINE,
            AnimWorkspaceSubTab.DOPE_SHEET,
            AnimWorkspaceSubTab.GRAPH_EDITOR,
            AnimWorkspaceSubTab.FACIAL_LIPSYNC
        )
    }
    val currentTab = if (ui3D.animSubTab in dockTabs) ui3D.animSubTab else AnimWorkspaceSubTab.TIMELINE

    val dockBodyHeight = if (compactHeight) {
        when {
            currentTab == AnimWorkspaceSubTab.GRAPH_EDITOR && ui3D.animGraphExpanded -> 104.dp
            currentTab == AnimWorkspaceSubTab.GRAPH_EDITOR -> 74.dp
            currentTab == AnimWorkspaceSubTab.DOPE_SHEET -> 70.dp
            else -> 58.dp
        }
    } else {
        when {
            currentTab == AnimWorkspaceSubTab.GRAPH_EDITOR && ui3D.animGraphExpanded -> 152.dp
            currentTab == AnimWorkspaceSubTab.GRAPH_EDITOR -> 110.dp
            currentTab == AnimWorkspaceSubTab.DOPE_SHEET -> 104.dp
            else -> 84.dp
        }
    }

    val sc = LocalStudioColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("phase6_animation_dock"),
        color = sc.panelBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (compactHeight) 2.dp else 4.dp)) {
            // Transport & Sub-Tab Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                dockTabs.forEach { tab ->
                    StudioSegmentedTab(
                        label = when (tab) {
                            AnimWorkspaceSubTab.GRAPH_EDITOR -> "Graph"
                            AnimWorkspaceSubTab.FACIAL_LIPSYNC -> "Lip-Sync"
                            else -> tab.label
                        },
                        selected = currentTab == tab,
                        onClick = { viewModel.setAnimSubTab(tab) },
                        modifier = Modifier.testTag("anim_dock_tab_${tab.name.lowercase()}")
                    )
                }

                Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))

                StudioIconButton(
                    icon = Icons.Outlined.SkipPrevious,
                    label = "Start Frame",
                    testTag = "dock_tl_start",
                    compact = true,
                    onClick = { viewModel.scrubFrame3D(activeClip.startFrame) }
                )
                StudioIconButton(
                    icon = Icons.Outlined.FastRewind,
                    label = "Previous Key",
                    testTag = "dock_tl_prev_key",
                    compact = true,
                    onClick = { viewModel.jumpToPrevNextKeyframe3D(forward = false) }
                )
                StudioIconButton(
                    icon = if (ui3D.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    label = if (ui3D.isPlaying) "Pause" else "Play",
                    testTag = "dock_tl_play",
                    selected = ui3D.isPlaying,
                    shape = CircleShape,
                    compact = true,
                    onClick = { viewModel.togglePlayback3D() }
                )
                StudioIconButton(
                    icon = Icons.Outlined.FastForward,
                    label = "Next Key",
                    testTag = "dock_tl_next_key",
                    compact = true,
                    onClick = { viewModel.jumpToPrevNextKeyframe3D(forward = true) }
                )
                StudioIconButton(
                    icon = Icons.Outlined.SkipNext,
                    label = "End Frame",
                    testTag = "dock_tl_end",
                    compact = true,
                    onClick = { viewModel.scrubFrame3D(activeClip.endFrame) }
                )

                // Current Frame / Timecode Pill
                val timeSec = (ui3D.subFrame - activeClip.startFrame) / activeClip.fps.coerceAtLeast(1).toFloat()
                Surface(
                    color = sc.buttonIdleFill,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, sc.buttonIdleBorder),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            viewModel.updateAnimPreferences3D { it.copy(showSecondsInRuler = !it.showSecondsInRuler) }
                        }
                        .testTag("dock_tl_frame_badge")
                ) {
                    Text(
                        text = if (scene.animPreferences.showSecondsInRuler) {
                            String.format(Locale.US, "%.2fs / %dfps", timeSec, activeClip.fps)
                        } else {
                            "${scene.currentFrame}/${activeClip.endFrame} (${activeClip.fps}f)"
                        },
                        style = StudioMonoTextStyle,
                        color = sc.textPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                // Speed selector chip
                val speeds = remember { listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f) }
                val curSpeed = scene.animPreferences.playbackSpeed
                StudioSegmentedTab(
                    label = "${curSpeed}x",
                    selected = abs(curSpeed - 1.0f) > 0.05f,
                    onClick = {
                        val idx = speeds.indexOfFirst { abs(it - curSpeed) < 0.05f }
                        val nextSp = speeds[(idx + 1) % speeds.size]
                        viewModel.updateAnimPreferences3D { it.copy(playbackSpeed = nextSp) }
                    },
                    modifier = Modifier.testTag("dock_tl_speed_chip")
                )

                StudioSegmentedTab(
                    label = "AutoKey",
                    selected = scene.animPreferences.autoKeyEnabled,
                    onClick = { viewModel.toggleAutoKey3D() },
                    modifier = Modifier.testTag("anim_autokey_toggle")
                )

                StudioSegmentedTab(
                    label = "Loop",
                    selected = activeClip.loopEnabled,
                    onClick = { viewModel.updateActiveClipTiming3D(loopEnabled = !activeClip.loopEnabled) },
                    modifier = Modifier.testTag("dock_tl_loop_toggle")
                )

                Button(
                    onClick = { viewModel.insertSmartKeyframe3D() },
                    enabled = primarySelected != null || scene.materials.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    shape = CircleShape,
                    modifier = Modifier.defaultMinSize(minHeight = 30.dp).testTag("dock_tl_insert_key")
                ) {
                    Icon(Icons.Outlined.Key, null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("+ Key", style = MaterialTheme.typography.labelSmall)
                }

                if (currentTab == AnimWorkspaceSubTab.GRAPH_EDITOR) {
                    StudioIconButton(
                        icon = if (ui3D.animGraphExpanded) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore,
                        label = "Resize Graph",
                        testTag = "anim_graph_expand_toggle",
                        compact = true,
                        onClick = { viewModel.setAnimGraphExpanded(!ui3D.animGraphExpanded) }
                    )
                }

                StudioIconButton(
                    icon = Icons.Outlined.Tune,
                    label = "Animation Studio",
                    testTag = "dock_open_anim_studio",
                    compact = true,
                    onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO) }
                )

                if (ui3D.mode != Mode3D.ANIMATE) {
                    StudioIconButton(
                        icon = Icons.Outlined.Close,
                        label = "Collapse Dock",
                        testTag = "anim_dock_close",
                        compact = true,
                        onClick = { viewModel.setAnimDockExpanded(false) }
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Box(modifier = Modifier.fillMaxWidth().height(dockBodyHeight)) {
                when (currentTab) {
                    AnimWorkspaceSubTab.TIMELINE -> TimelineScrubberView(
                        clip = activeClip,
                        scene = scene,
                        ui3D = ui3D,
                        viewModel = viewModel
                    )
                    AnimWorkspaceSubTab.DOPE_SHEET -> DopeSheetView(
                        clip = activeClip,
                        ui3D = ui3D,
                        viewModel = viewModel
                    )
                    AnimWorkspaceSubTab.GRAPH_EDITOR -> GraphEditorView(
                        clip = activeClip,
                        ui3D = ui3D,
                        viewModel = viewModel
                    )
                    AnimWorkspaceSubTab.FACIAL_LIPSYNC -> LipSyncDockView(
                        clip = activeClip,
                        ui3D = ui3D,
                        viewModel = viewModel
                    )
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun TimelineScrubberView(
    clip: AnimationClipData,
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val startF = clip.startFrame.toFloat()
    val endF = clip.endFrame.coerceAtLeast(clip.startFrame + 1).toFloat()
    val span = (endF - startF).coerceAtLeast(1f)
    val allKeyFrames = remember(clip.tracks, clip.layers, scene.keyframes) {
        val fromClip = (clip.tracks + clip.layers.flatMap { it.tracks })
            .flatMap { t -> t.channels.flatMap { ch -> ch.keyframes.map { it.frame } } }
        val fromLegacy = scene.keyframes.map { it.frame.toFloat() }
        (fromClip + fromLegacy).distinct().sorted()
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Scrubber Canvas (Ruler + Audio Peaks + Keyframe Diamonds + Markers + Events + Playhead)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(sc.panelElevated, RoundedCornerShape(6.dp))
                .border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp))
                .pointerInput(startF, span) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val targetF = startF + ratio * span
                        val finalF = if (scene.animPreferences.enableSnapToFrames) targetF.roundToInt().toFloat() else targetF
                        viewModel.scrubFrameFloat3D(finalF)
                    }
                }
                .pointerInput(startF, span) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val targetF = startF + ratio * span
                        val finalF = if (scene.animPreferences.enableSnapToFrames) targetF.roundToInt().toFloat() else targetF
                        viewModel.scrubFrameFloat3D(finalF)
                    }
                }
                .testTag("timeline_scrubber_canvas")
        ) {
            val diamondPath = remember { Path() }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val majorStep = when {
                    span > 180f -> 20
                    span > 80f -> 10
                    else -> 5
                }
                var fTick = clip.startFrame
                while (fTick <= clip.endFrame) {
                    val x = ((fTick - startF) / span) * w
                    val isMajor = fTick % majorStep == 0 || fTick == clip.startFrame
                    drawLine(
                        color = if (isMajor) sc.strongBorder.copy(alpha = 0.45f) else sc.hairlineBorder.copy(alpha = 0.5f),
                        start = Offset(x, 0f),
                        end = Offset(x, if (isMajor) h else h * 0.45f),
                        strokeWidth = if (isMajor) 1.4f else 0.8f
                    )
                    fTick += maxOf(1, majorStep / 5)
                }

                // Waveform overlay if audioTrack loaded
                val peaks = clip.audioTrack?.waveformPeaks.orEmpty()
                if (peaks.isNotEmpty()) {
                    val midY = h * 0.65f
                    val barW = (w / peaks.size.toFloat()).coerceAtLeast(1.5f)
                    peaks.forEachIndexed { idx, p ->
                        val bh = (p.coerceIn(0f, 1f) * h * 0.48f)
                        val bx = idx * (w / peaks.size.toFloat())
                        drawLine(
                            color = sc.info.copy(alpha = 0.45f),
                            start = Offset(bx, midY - bh * 0.5f),
                            end = Offset(bx, midY + bh * 0.5f),
                            strokeWidth = barW * 0.7f
                        )
                    }
                }

                // Keyframe diamonds
                allKeyFrames.forEach { kf ->
                    val x = ((kf - startF) / span) * w
                    val y = h * 0.48f
                    val r = 5.5f
                    diamondPath.rewind()
                    diamondPath.moveTo(x, y - r)
                    diamondPath.lineTo(x + r, y)
                    diamondPath.lineTo(x, y + r)
                    diamondPath.lineTo(x - r, y)
                    diamondPath.close()
                    drawPath(diamondPath, sc.selectionPrimary)
                }

                // Markers
                clip.markers.forEach { mrk ->
                    val x = ((mrk.frame - startF) / span) * w
                    drawLine(Color(mrk.colorArgb), Offset(x, 0f), Offset(x, h), strokeWidth = 2f)
                }

                // Events
                clip.events.forEach { ev ->
                    val x = ((ev.frame - startF) / span) * w
                    drawCircle(sc.selectionSecondary, radius = 4f, center = Offset(x, h * 0.82f))
                }

                // Current Playhead
                val curX = ((ui3D.subFrame - startF) / span).coerceIn(0f, 1f) * w
                drawLine(sc.danger, Offset(curX, 0f), Offset(curX, h), strokeWidth = 2.6f)
                drawCircle(sc.danger, radius = 4.5f, center = Offset(curX, 5f))
            }
        }

        // Quick Timeline Strip Info
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Clip: ${clip.name} · ${clip.tracks.size} tracks · ${allKeyFrames.size} key frames · ${clip.markers.size} markers · ${clip.events.size} events",
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { viewModel.addAnimationMarker3D("M${clip.markers.size + 1}") },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp).testTag("timeline_add_marker_btn")
                ) { Text("+Marker", style = MaterialTheme.typography.labelSmall) }
                TextButton(
                    onClick = { viewModel.addAnimationEvent3D("Step", "Footstep") },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp).testTag("timeline_add_event_btn")
                ) { Text("+Event", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
private fun DopeSheetView(
    clip: AnimationClipData,
    ui3D: Workspace3DUiState,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val startF = clip.startFrame.toFloat()
    val endF = clip.endFrame.coerceAtLeast(clip.startFrame + 1).toFloat()
    val span = (endF - startF).coerceAtLeast(1f)

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // Bulk selection operation bar
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Sel:${ui3D.selectedKeyframeIds.size}",
                style = StudioMonoTextStyle,
                color = sc.textPrimary
            )
            SmallActionChip("-2f", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_shift_left") {
                viewModel.shiftSelectedKeyframes3D(-2f)
            }
            SmallActionChip("+2f", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_shift_right") {
                viewModel.shiftSelectedKeyframes3D(2f)
            }
            SmallActionChip("0.8x", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_scale_down") {
                viewModel.scaleSelectedKeyframes3D(0.8f)
            }
            SmallActionChip("1.25x", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_scale_up") {
                viewModel.scaleSelectedKeyframes3D(1.25f)
            }
            SmallActionChip("Dup", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_duplicate") {
                viewModel.duplicateSelectedKeyframes3D(6f)
            }
            SmallActionChip("Del", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_delete") {
                viewModel.deleteSelectedKeyframes3D()
            }
            SmallActionChip("Step", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_interp_step") {
                viewModel.setSelectedKeysInterpolation3D(KeyframeInterpolationType.STEPPED)
            }
            SmallActionChip("Lin", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_interp_lin") {
                viewModel.setSelectedKeysInterpolation3D(KeyframeInterpolationType.LINEAR)
            }
            SmallActionChip("Bez", enabled = ui3D.selectedKeyframeIds.isNotEmpty(), tag = "dope_interp_bez") {
                viewModel.setSelectedKeysInterpolation3D(KeyframeInterpolationType.BEZIER)
            }
        }

        if (clip.tracks.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No keyed tracks yet. Tap + Key to keyframe selected objects or bones.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                clip.tracks.forEach { trk ->
                    item(key = trk.id) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp)
                                .background(sc.panelElevated, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = trk.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(86.dp)
                            )
                            val trackKeys = trk.channels.flatMap { it.keyframes }
                            DopeKeyRowCanvas(
                                keys = trackKeys,
                                startF = startF,
                                span = span,
                                currentFrame = ui3D.subFrame,
                                selectedIds = ui3D.selectedKeyframeIds,
                                color = sc.selectionPrimary,
                                onTapKey = { kf ->
                                    viewModel.selectKeyframe3D(kf.id, multiSelect = false)
                                    viewModel.scrubFrameFloat3D(kf.frame)
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                    items(trk.channels, key = { it.id }) { ch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(19.dp)
                                .padding(start = 12.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = ch.property.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(ch.colorArgb),
                                maxLines = 1,
                                modifier = Modifier.width(74.dp)
                            )
                            DopeKeyRowCanvas(
                                keys = ch.keyframes,
                                startF = startF,
                                span = span,
                                currentFrame = ui3D.subFrame,
                                selectedIds = ui3D.selectedKeyframeIds,
                                color = Color(ch.colorArgb),
                                onTapKey = { kf ->
                                    viewModel.selectKeyframe3D(kf.id, multiSelect = false)
                                    viewModel.selectChannelInGraph3D(trk.id, ch.id)
                                    viewModel.scrubFrameFloat3D(kf.frame)
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DopeKeyRowCanvas(
    keys: List<AnimationKeyframe>,
    startF: Float,
    span: Float,
    currentFrame: Float,
    selectedIds: Set<String>,
    color: Color,
    onTapKey: (AnimationKeyframe) -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Box(
        modifier = modifier
            .background(sc.viewportBg, RoundedCornerShape(3.dp))
            .pointerInput(keys, startF, span) {
                detectTapGestures { offset ->
                    val tapF = startF + (offset.x / size.width.coerceAtLeast(1)) * span
                    val nearest = keys.minByOrNull { abs(it.frame - tapF) }
                    if (nearest != null && abs(nearest.frame - tapF) <= maxOf(2.5f, span * 0.04f)) {
                        onTapKey(nearest)
                    }
                }
            }
    ) {
        val diamondPath = remember { Path() }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val curX = ((currentFrame - startF) / span).coerceIn(0f, 1f) * w
            drawLine(sc.danger.copy(alpha = 0.65f), Offset(curX, 0f), Offset(curX, h), strokeWidth = 1.2f)
            keys.forEach { kf ->
                val x = ((kf.frame - startF) / span) * w
                val cy = h * 0.5f
                val isSel = kf.id in selectedIds
                val r = if (isSel) 5.2f else 4f
                diamondPath.rewind()
                diamondPath.moveTo(x, cy - r); diamondPath.lineTo(x + r, cy); diamondPath.lineTo(x, cy + r); diamondPath.lineTo(x - r, cy); diamondPath.close()
                drawPath(diamondPath, if (isSel) sc.selectionPrimary else color)
            }
        }
    }
}

@Composable
private fun GraphEditorView(
    clip: AnimationClipData,
    ui3D: Workspace3DUiState,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val allChannels = remember(clip.tracks) {
        clip.tracks.flatMap { trk -> trk.channels.map { trk to it } }
    }
    if (allChannels.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Insert keyframes to inspect & edit Bezier F-Curves.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        }
        return
    }

    val activePair = allChannels.firstOrNull { it.second.id == ui3D.selectedChannelId }
        ?: allChannels.firstOrNull { it.second.visible && it.second.keyframes.isNotEmpty() }
        ?: allChannels.first()
    val activeChannel = activePair.second

    val startF = clip.startFrame.toFloat()
    val endF = clip.endFrame.coerceAtLeast(clip.startFrame + 1).toFloat()
    val span = (endF - startF).coerceAtLeast(1f)

    // Value bounds across visible curves
    val visibleChannels = allChannels.map { it.second }.filter { it.visible && it.keyframes.isNotEmpty() }.ifEmpty { listOf(activeChannel) }
    val allVals = visibleChannels.flatMap { ch -> ch.keyframes.map { it.value } }
    val rawMinV = allVals.minOrNull() ?: -1f
    val rawMaxV = allVals.maxOrNull() ?: 1f
    val vPad = ((rawMaxV - rawMinV) * 0.25f).coerceAtLeast(1.0f)
    val minV = rawMinV - vPad
    val maxV = rawMaxV + vPad
    val vSpan = (maxV - minV).coerceAtLeast(1e-3f)

    Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // Left: Channel isolation & tangent handle mode selector
        Column(modifier = Modifier.width(128.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val modes = listOf(TangentHandleMode.AUTO to "Auto", TangentHandleMode.ALIGNED to "Algn", TangentHandleMode.BROKEN to "Free", TangentHandleMode.VECTOR to "Vec")
                modes.forEach { (mode, lbl) ->
                    val selKey = activeChannel.keyframes.firstOrNull { it.id in ui3D.selectedKeyframeIds }
                    SmallActionChip(
                        label = lbl,
                        selected = selKey?.handleMode == mode,
                        enabled = ui3D.selectedKeyframeIds.isNotEmpty(),
                        tag = "graph_handle_${mode.name.lowercase()}"
                    ) {
                        viewModel.setSelectedKeysInterpolation3D(handleMode = mode)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Post:${activeChannel.postExtrapolation.name.take(4)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                TextButton(
                    onClick = {
                        val entries = ExtrapolationMode.entries
                        val next = entries[(entries.indexOf(activeChannel.postExtrapolation) + 1) % entries.size]
                        viewModel.setChannelExtrapolation3D(activeChannel.id, post = next)
                    },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(22.dp).testTag("graph_extrap_cycle")
                ) { Text("Cycle", style = MaterialTheme.typography.labelSmall) }
            }
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(allChannels, key = { it.second.id }) { (trk, ch) ->
                    val isFocused = ch.id == activeChannel.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(if (isFocused) sc.buttonHoverFill else sc.panelElevated)
                            .clickable { viewModel.selectChannelInGraph3D(trk.id, ch.id) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                            Box(Modifier.size(7.dp).background(Color(ch.colorArgb), CircleShape))
                            Text(
                                text = "${trk.name.take(6)}.${ch.property.shortLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ch.visible) sc.textPrimary else sc.textDisabled,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = if (ch.visible) "V" else "-",
                            style = MaterialTheme.typography.labelSmall,
                            color = sc.textSecondary,
                            modifier = Modifier.clickable { viewModel.toggleChannelFlags3D(ch.id, toggleVisible = true) }.padding(horizontal = 3.dp)
                        )
                    }
                }
            }
        }

        // Right: Interactive F-Curve & Bezier Handle Canvas
        var activeDragTarget by remember { mutableStateOf<Pair<String, Int>?>(null) } // keyId to (-1=inHandle, 0=key, 1=outHandle)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(sc.viewportBg, RoundedCornerShape(6.dp))
                .border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp))
                .pointerInput(activeChannel, startF, span, minV, vSpan) {
                    detectTapGestures { offset ->
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val tapF = startF + (offset.x / w) * span
                        val tapV = maxV - (offset.y / h) * vSpan
                        val hit = activeChannel.keyframes.minByOrNull { k ->
                            val dx = (k.frame - tapF) / span
                            val dy = (k.value - tapV) / vSpan
                            dx * dx + dy * dy
                        }
                        if (hit != null) {
                            viewModel.selectKeyframe3D(hit.id)
                            viewModel.scrubFrameFloat3D(hit.frame)
                        } else {
                            viewModel.scrubFrameFloat3D(tapF)
                        }
                    }
                }
                .pointerInput(activeChannel, ui3D.selectedKeyframeIds, startF, span, minV, vSpan) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            fun toPx(f: Float, v: Float) = Offset(((f - startF) / span) * w, (1f - (v - minV) / vSpan) * h)
                            var best: Pair<String, Int>? = null
                            var bestDist = 42f
                            activeChannel.keyframes.forEach { k ->
                                val pIn = toPx(k.frame + k.handleIn.x, k.value + k.handleIn.y)
                                val pOut = toPx(k.frame + k.handleOut.x, k.value + k.handleOut.y)
                                val dIn = (pIn - startOffset).getDistance()
                                val dOut = (pOut - startOffset).getDistance()
                                if (k.id in ui3D.selectedKeyframeIds && dIn < bestDist) {
                                    bestDist = dIn; best = k.id to -1
                                }
                                if (k.id in ui3D.selectedKeyframeIds && dOut < bestDist) {
                                    bestDist = dOut; best = k.id to 1
                                }
                            }
                            activeDragTarget = best
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val target = activeDragTarget ?: return@detectDragGestures
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val key = activeChannel.keyframes.firstOrNull { it.id == target.first } ?: return@detectDragGestures
                            val df = (dragAmount.x / w) * span
                            val dv = -(dragAmount.y / h) * vSpan
                            if (target.second == -1) {
                                viewModel.editKeyframeBezierHandle3D(key.id, true, key.handleIn.x + df, key.handleIn.y + dv, isContinuous = true)
                            } else if (target.second == 1) {
                                viewModel.editKeyframeBezierHandle3D(key.id, false, key.handleOut.x + df, key.handleOut.y + dv, isContinuous = true)
                            }
                        },
                        onDragEnd = {
                            activeDragTarget = null
                            viewModel.finishInteractiveEdit3D()
                        }
                    )
                }
                .testTag("graph_fcurve_canvas")
        ) {
            val curvePath = remember { Path() }
            val activeStroke = remember { Stroke(width = 2.4f, cap = StrokeCap.Round) }
            val inactiveStroke = remember { Stroke(width = 1.4f, cap = StrokeCap.Round) }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                fun toScreen(f: Float, v: Float) = Offset(((f - startF) / span) * w, (1f - (v - minV) / vSpan) * h)

                // Zero reference line
                if (0f in minV..maxV) {
                    val zy = toScreen(startF, 0f).y
                    drawLine(sc.hairlineBorder, Offset(0f, zy), Offset(w, zy), strokeWidth = 1f)
                }
                // Playhead line
                val px = toScreen(ui3D.subFrame, minV).x
                drawLine(sc.danger.copy(alpha = 0.72f), Offset(px, 0f), Offset(px, h), strokeWidth = 1.6f)

                // Draw sampled curves
                visibleChannels.forEach { ch ->
                    curvePath.rewind()
                    val samples = 64
                    for (s in 0..samples) {
                        val f = startF + (s / samples.toFloat()) * span
                        val v = InterpolationEngine.evaluateChannel(ch, f, 0f)
                        val pt = toScreen(f, v)
                        if (s == 0) curvePath.moveTo(pt.x, pt.y) else curvePath.lineTo(pt.x, pt.y)
                    }
                    val isSelCh = ch.id == activeChannel.id
                    drawPath(
                        path = curvePath,
                        color = Color(ch.colorArgb).copy(alpha = if (isSelCh) 1f else 0.45f),
                        style = if (isSelCh) activeStroke else inactiveStroke
                    )
                }

                // Active channel keyframes & Bezier tangent handles
                activeChannel.keyframes.forEach { k ->
                    val pK = toScreen(k.frame, k.value)
                    val isSel = k.id in ui3D.selectedKeyframeIds
                    if (isSel && k.interpolation == KeyframeInterpolationType.BEZIER) {
                        val pIn = toScreen(k.frame + k.handleIn.x, k.value + k.handleIn.y)
                        val pOut = toScreen(k.frame + k.handleOut.x, k.value + k.handleOut.y)
                        drawLine(sc.selectionSecondary, pIn, pK, strokeWidth = 1.4f)
                        drawLine(sc.selectionSecondary, pK, pOut, strokeWidth = 1.4f)
                        drawCircle(sc.selectionSecondary, radius = 4f, center = pIn)
                        drawCircle(sc.selectionSecondary, radius = 4f, center = pOut)
                    }
                    drawCircle(if (isSel) sc.selectionPrimary else Color(activeChannel.colorArgb), radius = if (isSel) 5f else 3.5f, center = pK)
                }
            }
        }
    }
}

@Composable
private fun LipSyncDockView(
    clip: AnimationClipData,
    ui3D: Workspace3DUiState,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val audioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importLipSyncAudioFile3D(uri)
    }

    val startF = clip.startFrame.toFloat()
    val span = (clip.endFrame - clip.startFrame).coerceAtLeast(1).toFloat()
    val visemes = clip.visemeTracks.flatMap { it.keys }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { audioLauncher.launch(arrayOf("audio/*")) },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(28.dp).testTag("lipsync_import_audio_btn")
            ) {
                Icon(Icons.Outlined.AudioFile, null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(clip.audioTrack?.fileName?.take(14) ?: "Load WAV/MP3/OGG", style = MaterialTheme.typography.labelSmall)
            }
            listOf(VisemeId.REST, VisemeId.MBP, VisemeId.AA, VisemeId.E, VisemeId.I, VisemeId.O, VisemeId.U, VisemeId.FV).forEach { v ->
                SmallActionChip(
                    label = v.name,
                    selected = ui3D.selectedVisemeId == v,
                    tag = "viseme_chip_${v.name.lowercase()}"
                ) { viewModel.setSelectedViseme3D(v) }
            }
            Button(
                onClick = { viewModel.addVisemeAtCurrentFrame3D() },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(28.dp).testTag("lipsync_place_viseme_btn")
            ) { Text("+ ${ui3D.selectedVisemeId.name}", style = MaterialTheme.typography.labelSmall) }
        }

        // Waveform + Viseme keys strip
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(sc.panelElevated, RoundedCornerShape(6.dp))
                .border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val peaks = clip.audioTrack?.waveformPeaks.orEmpty()
                if (peaks.isNotEmpty()) {
                    val midY = h * 0.5f
                    peaks.forEachIndexed { idx, amp ->
                        val bx = (idx / peaks.size.toFloat()) * w
                        val bh = (amp * h * 0.85f).coerceAtLeast(2f)
                        drawLine(sc.info, Offset(bx, midY - bh * 0.5f), Offset(bx, midY + bh * 0.5f), strokeWidth = 2.2f)
                    }
                }
                visemes.forEach { vk ->
                    val vx = ((vk.frame - startF) / span) * w
                    drawRect(sc.selectionSecondary, topLeft = Offset(vx - 3f, h - 14f), size = Size(6f, 12f))
                }
                val curX = ((ui3D.subFrame - startF) / span).coerceIn(0f, 1f) * w
                drawLine(sc.danger, Offset(curX, 0f), Offset(curX, h), strokeWidth = 2f)
            }
            if (clip.audioTrack == null && visemes.isEmpty()) {
                Text(
                    "Load local WAV/MP3/OGG for waveform visualization or place Viseme keys along frames.",
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.textSecondary,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SmallActionChip(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    tag: String = "",
    onClick: () -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        color = if (selected) sc.activeFill else sc.buttonIdleFill,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (selected) sc.activeFill else sc.buttonIdleBorder),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .let { if (tag.isNotBlank()) it.testTag(tag) else it }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = when {
                !enabled -> sc.textDisabled
                selected -> sc.onActiveFill
                else -> sc.buttonIdleLabel
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
