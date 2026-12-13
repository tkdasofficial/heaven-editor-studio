package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import kotlin.math.roundToInt

@Composable
internal fun VideoTimelinePane(
    fps: Int,
    videoDoc: VideoWorkspaceDocument,
    videoUi: VideoWorkspaceUiState,
    onSelectClip: (clipId: String, trackId: String) -> Unit,
    onScrubFrame: (Int) -> Unit,
    onMoveClip: (clipId: String, newStartFrame: Int) -> Unit,
    onCommitTimelineGesture: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onToggleTrackMute: (String) -> Unit,
    onToggleTrackHide: (String) -> Unit,
    onToggleTrackLock: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val density = LocalDensity.current
    val pxPerFrame = with(density) { (2.4f * videoUi.timelineZoom).dp.toPx() }.coerceAtLeast(1.2f)
    val dpPerFrame = (2.4f * videoUi.timelineZoom).dp
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    val trackHeight = if (videoUi.timelineCompactMode) 20.dp else 25.dp
    val headerWidth = 96.dp
    val timelineWidthDp = (dpPerFrame * videoDoc.totalFrames).coerceAtLeast(520.dp)

    Surface(
        color = sc.panelBg,
        border = BorderStroke(1.dp, sc.hairlineBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("video_timeline_pane")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Timeline Mini Strip: Label + Duration + Zoom
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(sc.panelElevated)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "TIMELINE",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = sc.textPrimary
                    )
                    Text(
                        text = "${videoDoc.allClips().size} clips · ${formatVideoTimecode(videoDoc.totalFrames, fps)}",
                        style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                        color = sc.textSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = sc.buttonIdleFill,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.hairlineBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onZoomChange((videoUi.timelineZoom - 0.25f).coerceAtLeast(0.5f)) }
                            .testTag("timeline_zoom_out")
                    ) {
                        Text("−", style = StudioMonoTextStyle, color = sc.textPrimary, modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp))
                    }
                    Text(
                        text = "${(videoUi.timelineZoom * 100).roundToInt()}%",
                        style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                        color = sc.textSecondary
                    )
                    Surface(
                        color = sc.buttonIdleFill,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.hairlineBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onZoomChange((videoUi.timelineZoom + 0.25f).coerceAtMost(3.5f)) }
                            .testTag("timeline_zoom_in")
                    ) {
                        Text("+", style = StudioMonoTextStyle, color = sc.textPrimary, modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp))
                    }
                }
            }

            // Ruler Row (Left Spacer + Scrubbable Time Ruler)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(sc.panelBg)
                    .border(0.5.dp, sc.hairlineBorder)
            ) {
                Box(
                    modifier = Modifier
                        .width(headerWidth)
                        .fillMaxHeight()
                        .background(sc.panelElevated)
                        .border(0.5.dp, sc.hairlineBorder),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "Tracks",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = sc.textMuted,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .horizontalScroll(hScroll)
                        .clipToBounds()
                ) {
                    Box(
                        modifier = Modifier
                            .width(timelineWidthDp)
                            .fillMaxHeight()
                            .pointerInput(pxPerFrame) {
                                detectTapGestures { offset ->
                                    onScrubFrame((offset.x / pxPerFrame).roundToInt())
                                }
                            }
                            .pointerInput(pxPerFrame) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    onScrubFrame((change.position.x / pxPerFrame).roundToInt())
                                }
                            }
                            .testTag("video_timeline_ruler")
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val stepFrames = fps.coerceAtLeast(1)
                            var f = 0
                            while (f <= videoDoc.totalFrames) {
                                val x = f * pxPerFrame
                                drawLine(
                                    color = sc.textSecondary.copy(alpha = 0.5f),
                                    start = Offset(x, size.height * 0.45f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 1.dp.toPx()
                                )
                                val halfX = (f + stepFrames / 2) * pxPerFrame
                                drawLine(
                                    color = sc.textMuted.copy(alpha = 0.25f),
                                    start = Offset(halfX, size.height * 0.72f),
                                    end = Offset(halfX, size.height),
                                    strokeWidth = 1.dp.toPx()
                                )
                                f += stepFrames
                            }
                            // Playhead Top Marker
                            val phX = videoDoc.currentFrame * pxPerFrame
                            drawCircle(color = Color.White, radius = 4.dp.toPx(), center = Offset(phX, 6.dp.toPx()))
                            drawLine(Color.White, Offset(phX, 6.dp.toPx()), Offset(phX, size.height), strokeWidth = 1.5.dp.toPx())
                        }
                    }
                }
            }

            // Multi-Track Rows (Synchronized horizontal scroll + vertical track list scroll)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(vScroll)
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    // Left Track Headers Column
                    Column(
                        modifier = Modifier
                            .width(headerWidth)
                            .background(sc.panelElevated)
                    ) {
                        videoDoc.tracks.forEach { tr ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(trackHeight)
                                    .border(0.5.dp, sc.hairlineBorder)
                                    .padding(horizontal = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = tr.type.badge,
                                        style = StudioMonoTextStyle.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                        color = sc.textMuted
                                    )
                                    Text(
                                        text = tr.name,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = if (tr.hidden) sc.textDisabled else sc.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    val muteIcon = if (tr.type == VideoTrackType.AUDIO) {
                                        if (tr.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp
                                    } else {
                                        if (tr.hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility
                                    }
                                    Icon(
                                        imageVector = muteIcon,
                                        contentDescription = "Toggle ${tr.name}",
                                        tint = if (tr.muted || tr.hidden) sc.danger else sc.textSecondary,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable {
                                                if (tr.type == VideoTrackType.AUDIO) onToggleTrackMute(tr.id)
                                                else onToggleTrackHide(tr.id)
                                            }
                                    )
                                    Icon(
                                        imageVector = if (tr.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                                        contentDescription = "Lock ${tr.name}",
                                        tint = if (tr.locked) sc.warning else sc.textMuted,
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clickable { onToggleTrackLock(tr.id) }
                                    )
                                }
                            }
                        }
                    }

                    // Right Track Lane Clips Area + Full-Height Playhead Line
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(hScroll)
                            .clipToBounds()
                    ) {
                        Box(modifier = Modifier.width(timelineWidthDp)) {
                            Column {
                                videoDoc.tracks.forEach { tr ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(trackHeight)
                                            .background(if (tr.hidden) sc.backdrop.copy(alpha = 0.7f) else sc.backdrop)
                                            .border(0.5.dp, sc.hairlineBorder.copy(alpha = 0.55f))
                                    ) {
                                        tr.clips.forEach { clip ->
                                            val isSelected = clip.id == videoUi.selectedClipId
                                            val leftDp = dpPerFrame * clip.startFrame
                                            val widthDp = (dpPerFrame * clip.durationFrames).coerceAtLeast(28.dp)
                                            val clipColor = when {
                                                isSelected -> sc.activeFill
                                                clip.type == VideoTrackType.OBJECT_3D -> Color(0xFF34343B)
                                                clip.type == VideoTrackType.AUDIO -> Color(0xFF25282E)
                                                clip.type == VideoTrackType.TEXT -> Color(0xFF2E2C34)
                                                clip.type == VideoTrackType.IMAGE -> Color(0xFF2B2E2B)
                                                else -> sc.cardBg
                                            }
                                            val textColor = if (isSelected) sc.onActiveFill else sc.textPrimary

                                            Surface(
                                                color = clipColor,
                                                shape = RoundedCornerShape(5.dp),
                                                border = BorderStroke(
                                                    width = if (isSelected) 1.5.dp else 1.dp,
                                                    color = if (isSelected) sc.selectionPrimary else sc.hairlineBorder
                                                ),
                                                modifier = Modifier
                                                    .offset(x = leftDp, y = 3.dp)
                                                    .width(widthDp)
                                                    .height(trackHeight - 6.dp)
                                                    .pointerInput(clip.id, tr.locked, pxPerFrame) {
                                                        if (!tr.locked) {
                                                            detectDragGestures(
                                                                onDragStart = { onSelectClip(clip.id, tr.id) },
                                                                onDragEnd = { onCommitTimelineGesture() },
                                                                onDragCancel = { onCommitTimelineGesture() }
                                                            ) { change, dragAmount ->
                                                                change.consume()
                                                                val deltaFrames = (dragAmount.x / pxPerFrame).roundToInt()
                                                                if (deltaFrames != 0) {
                                                                    onMoveClip(clip.id, (clip.startFrame + deltaFrames).coerceAtLeast(0))
                                                                }
                                                            }
                                                        }
                                                    }
                                                    .clickable { onSelectClip(clip.id, tr.id) }
                                                    .testTag("timeline_clip_${clip.id}")
                                            ) {
                                                Box(modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
                                                    if (clip.type == VideoTrackType.AUDIO && videoUi.showWaveforms) {
                                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                                            val bars = (size.width / 5.dp.toPx()).toInt().coerceIn(4, 80)
                                                            for (i in 0 until bars) {
                                                                val hFrac = 0.25f + 0.55f * (((i * 37) % 11) / 10f)
                                                                val bx = i * (size.width / bars)
                                                                val barH = size.height * hFrac
                                                                drawLine(
                                                                    color = textColor.copy(alpha = 0.22f),
                                                                    start = Offset(bx, (size.height - barH) * 0.5f),
                                                                    end = Offset(bx, (size.height + barH) * 0.5f),
                                                                    strokeWidth = 1.5.dp.toPx()
                                                                )
                                                            }
                                                        }
                                                    }
                                                    Row(
                                                        modifier = Modifier.align(Alignment.CenterStart),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        if (clip.transitionIn.type != VideoTransitionType.NONE) {
                                                            Icon(Icons.Outlined.GraphicEq, null, tint = textColor, modifier = Modifier.size(10.dp))
                                                        }
                                                        Text(
                                                            text = clip.name,
                                                            style = MaterialTheme.typography.labelSmall.copy(
                                                                fontSize = 10.sp,
                                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                            ),
                                                            color = textColor,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Synchronized Vertical Playhead Line spanning all tracks
                            val playheadOffsetDp = dpPerFrame * videoDoc.currentFrame
                            Box(
                                modifier = Modifier
                                    .offset(x = playheadOffsetDp)
                                    .width(1.5.dp)
                                    .height(trackHeight * videoDoc.tracks.size)
                                    .background(Color.White)
                            )
                        }
                    }
                }
            }
        }
    }
}
