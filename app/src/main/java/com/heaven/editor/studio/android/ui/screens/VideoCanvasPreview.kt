package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.AdaptiveScalabilityConfig
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import kotlin.math.roundToInt

@Composable
internal fun VideoCanvasPreview(
    doc: ProjectDocument,
    ui3D: Workspace3DUiState,
    videoUi: VideoWorkspaceUiState,
    settings: AppSettings,
    adaptiveConfig: AdaptiveScalabilityConfig,
    manualRebaseNonce: Long,
    renderTick: Long,
    renderTickFlow: kotlinx.coroutines.flow.StateFlow<Long>?,
    viewModel: WorkspaceViewModel,
    onSelectClip: (String) -> Unit,
    onDragClipPosition: (dxNorm: Float, dyNorm: Float) -> Unit,
    onDragClipFinish: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomFit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val vDoc = doc.videoState
    val vCfg = doc.videoConfig
    val aspectRatio = remember(vCfg.aspectRatio, vCfg.widthPx, vCfg.heightPx) {
        parseVideoAspectRatio(vCfg.aspectRatio, vCfg.widthPx, vCfg.heightPx)
    }
    val currentFrame = vDoc.currentFrame
    val activeClips = remember(vDoc.tracks, currentFrame) {
        vDoc.activeClipsAt(currentFrame).filter { it.type != VideoTrackType.AUDIO }
    }
    // Render bottom-up: VIDEO -> 3D OBJECT -> IMAGE -> TEXT
    val orderedVisualClips = remember(activeClips) {
        activeClips.sortedWith(
            compareBy<VideoClip> {
                when (it.type) {
                    VideoTrackType.VIDEO -> 0
                    VideoTrackType.OBJECT_3D -> 1
                    VideoTrackType.IMAGE -> 2
                    VideoTrackType.TEXT -> 3
                    VideoTrackType.AUDIO -> 4
                }
            }.thenBy { it.layerOrder }
        )
    }
    val selectedClip = remember(vDoc.tracks, videoUi.selectedClipId) {
        vDoc.findClip(videoUi.selectedClipId)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(sc.backdrop)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val fitSize = remember(availW, availH, aspectRatio) {
            val widthFromHeight = availH * aspectRatio
            if (widthFromHeight <= availW) widthFromHeight to availH
            else availW to (availW / aspectRatio)
        }
        val zoom = if (videoUi.previewFitToScreen) 1.0f else videoUi.previewZoom
        val canvasW = (fitSize.first * zoom).coerceIn(80.dp, availW)
        val canvasH = (fitSize.second * zoom).coerceIn(60.dp, availH)

        // Centered 2D Video Composition Canvas
        Box(
            modifier = Modifier
                .size(width = canvasW, height = canvasH)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(vDoc.previewBackgroundArgb))
                .border(1.dp, sc.hairlineBorder, RoundedCornerShape(8.dp))
                .clipToBounds()
                .testTag("video_preview_canvas")
        ) {
            if (orderedVisualClips.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Movie,
                        contentDescription = null,
                        tint = sc.textMuted,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "No active clip at ${formatVideoTimecode(currentFrame, vCfg.frameRateFps)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary
                    )
                }
            }

            orderedVisualClips.forEach { clip ->
                val isSelected = clip.id == videoUi.selectedClipId
                val transitionAlpha = computeClipTransitionAlpha(clip, currentFrame)
                val transitionSlideX = computeClipTransitionSlideX(clip, currentFrame)
                val transitionZoom = computeClipTransitionZoom(clip, currentFrame)
                val effectiveAlpha = (clip.opacity * transitionAlpha).coerceIn(0.05f, 1f)

                val grade = clip.colorGrade
                val cropPadL = (clip.cropLeft * 44f).dp
                val cropPadT = (clip.cropTop * 32f).dp
                val cropPadR = (clip.cropRight * 44f).dp
                val cropPadB = (clip.cropBottom * 32f).dp

                val dragModifier = if (clip.type != VideoTrackType.OBJECT_3D) {
                    Modifier.pointerInput(clip.id, canvasW, canvasH) {
                        detectDragGestures(
                            onDragStart = { onSelectClip(clip.id) },
                            onDragEnd = { onDragClipFinish() },
                            onDragCancel = { onDragClipFinish() }
                        ) { change, dragAmount ->
                            change.consume()
                            val wPx = size.width.coerceAtLeast(1)
                            val hPx = size.height.coerceAtLeast(1)
                            onDragClipPosition(dragAmount.x / wPx, dragAmount.y / hPx)
                        }
                    }
                } else {
                    Modifier
                }

                val isBoundedOverlay = clip.type == VideoTrackType.IMAGE || clip.type == VideoTrackType.TEXT
                val baseContainerModifier = when (clip.type) {
                    VideoTrackType.IMAGE -> Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.56f)
                        .fillMaxHeight(0.56f)
                    VideoTrackType.TEXT -> Modifier
                        .align(Alignment.Center)
                        .wrapContentSize()
                    else -> Modifier
                        .fillMaxSize()
                        .padding(start = cropPadL, top = cropPadT, end = cropPadR, bottom = cropPadB)
                }

                Box(
                    modifier = baseContainerModifier
                        .graphicsLayer {
                            translationX = (clip.posX * size.width * 0.5f) + (transitionSlideX * size.width)
                            translationY = clip.posY * size.height * 0.5f
                            scaleX = clip.scaleX * (if (clip.flipH) -1f else 1f) * transitionZoom
                            scaleY = clip.scaleY * (if (clip.flipV) -1f else 1f) * transitionZoom
                            rotationZ = clip.rotationDeg
                            alpha = effectiveAlpha
                        }
                        .then(dragModifier)
                        .then(if (clip.type == VideoTrackType.OBJECT_3D) Modifier else Modifier.clickable { onSelectClip(clip.id) })
                ) {
                    when (clip.type) {
                        VideoTrackType.VIDEO -> {
                            VideoClipFrameLayer(
                                clip = clip,
                                currentFrame = currentFrame,
                                fps = vCfg.frameRateFps,
                                isSelected = isSelected
                            )
                        }
                        VideoTrackType.OBJECT_3D -> {
                            // Integrated 3D Viewport composited directly inside the 2D canvas frame!
                            val primaryObj = remember(doc.state3D.objects, clip.linked3DObjectId) {
                                doc.state3D.objects.firstOrNull { it.id == clip.linked3DObjectId }
                                    ?: doc.state3D.objects.firstOrNull()
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("video_embedded_3d_layer")
                            ) {
                                Viewport3DLeafHost(
                                    scene = doc.state3D.copy(
                                        environment = doc.state3D.environment.copy(backgroundArgb = 0x00000000)
                                    ),
                                    ui3D = ui3D.copy(
                                        selectedObjectIds = clip.linked3DObjectId?.let { setOf(it) } ?: ui3D.selectedObjectIds,
                                        primarySelectedObjectId = primaryObj?.id
                                    ),
                                    settings = settings,
                                    adaptiveConfig = adaptiveConfig,
                                    manualRebaseNonce = manualRebaseNonce,
                                    renderTick = renderTick,
                                    renderTickFlow = renderTickFlow,
                                    targetArmObj = null,
                                    primarySelected = primaryObj,
                                    viewModel = viewModel
                                )
                                Surface(
                                    color = sc.panelElevated.copy(alpha = 0.8f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, sc.hairlineBorder),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp)
                                        .clickable { onSelectClip(clip.id) }
                                ) {
                                    Text(
                                        text = "3D Layer · ${clip.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = sc.textPrimary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        VideoTrackType.IMAGE -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF28282D))
                                    .border(1.dp, if (isSelected) sc.selectionPrimary else sc.hairlineBorder, RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                val ctx = LocalContext.current
                                val loadedBitmap = remember(clip.sourceUri) {
                                    if (clip.sourceUri.isBlank()) null
                                    else runCatching {
                                        ctx.contentResolver.openInputStream(Uri.parse(clip.sourceUri))?.use { stream ->
                                            BitmapFactory.decodeStream(stream)?.asImageBitmap()
                                        }
                                    }.getOrNull()
                                }
                                if (loadedBitmap != null) {
                                    Image(
                                        bitmap = loadedBitmap,
                                        contentDescription = clip.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Outlined.Image, null, tint = sc.textPrimary, modifier = Modifier.size(26.dp))
                                        Text(clip.name, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                    }
                                }
                            }
                        }
                        VideoTrackType.TEXT -> {
                            val txt = clip.text
                            val fam = when (txt.fontFamily) {
                                "Serif" -> FontFamily.Serif
                                "Monospace" -> FontFamily.Monospace
                                "Cursive" -> FontFamily.Cursive
                                else -> FontFamily.SansSerif
                            }
                            val textAlign = when (txt.alignMode) {
                                -1 -> TextAlign.Start
                                1 -> TextAlign.End
                                else -> TextAlign.Center
                            }
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                1.dp,
                                                sc.selectionPrimary,
                                                RoundedCornerShape(4.dp)
                                            )
                                        } else Modifier
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = txt.text,
                                    color = Color(txt.colorArgb),
                                    fontFamily = fam,
                                    fontWeight = if (txt.bold) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = txt.fontSizeSp.coerceIn(12f, 72f).sp,
                                    textAlign = textAlign,
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        shadow = if (txt.shadowRadius > 0.5f) {
                                            Shadow(
                                                color = Color(txt.shadowColorArgb),
                                                offset = Offset(1.5f, 2f),
                                                blurRadius = txt.shadowRadius
                                            )
                                        } else null
                                    )
                                )
                            }
                        }
                        VideoTrackType.AUDIO -> Unit
                    }

                    // Color Grading + Filter tint preview overlay
                    val hasGradeTint = kotlin.math.abs(grade.temperature) > 0.05f ||
                        kotlin.math.abs(grade.brightness) > 0.05f ||
                        kotlin.math.abs(grade.exposure) > 0.05f ||
                        clip.effects.any { it.enabled && it.kind == VideoEffectKind.VIGNETTE }
                    if (hasGradeTint && clip.type != VideoTrackType.TEXT) {
                        val tintAlpha = (kotlin.math.abs(grade.temperature) * 0.18f + kotlin.math.abs(grade.brightness) * 0.16f).coerceIn(0f, 0.35f)
                        val tintColor = when {
                            grade.temperature > 0.05f -> Color(0xFFFFB74D)
                            grade.temperature < -0.05f -> Color(0xFF64B5F6)
                            grade.brightness > 0.05f -> Color.White
                            else -> Color.Black
                        }
                        Box(modifier = Modifier.then(if (isBoundedOverlay) Modifier.matchParentSize() else Modifier.fillMaxSize()).background(tintColor.copy(alpha = tintAlpha)))
                    }

                    // Mask Guide Overlay
                    if (clip.mask.shape != VideoMaskShape.NONE && !isBoundedOverlay) {
                        MaskPreviewOverlay(mask = clip.mask)
                    }
                }
            }

            // Selection Frame Corners + Safe-Area + Grid Guides Overlay
            if (videoUi.showSafeAreaGuides || videoUi.showGridGuides || selectedClip != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (videoUi.showGridGuides) {
                        val stroke = 1.dp.toPx()
                        val gridColor = Color.White.copy(alpha = 0.16f)
                        drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), stroke)
                        drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), stroke)
                        drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), stroke)
                        drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), stroke)
                    }
                    if (videoUi.showSafeAreaGuides) {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        // Action Safe (90%)
                        val aw = size.width * 0.90f
                        val ah = size.height * 0.90f
                        drawRect(
                            color = Color.White.copy(alpha = 0.22f),
                            topLeft = Offset((size.width - aw) * 0.5f, (size.height - ah) * 0.5f),
                            size = Size(aw, ah),
                            style = Stroke(width = 1.dp.toPx(), pathEffect = dash)
                        )
                        // Title Safe (80%)
                        val tw = size.width * 0.80f
                        val th = size.height * 0.80f
                        drawRect(
                            color = Color.White.copy(alpha = 0.14f),
                            topLeft = Offset((size.width - tw) * 0.5f, (size.height - th) * 0.5f),
                            size = Size(tw, th),
                            style = Stroke(width = 1.dp.toPx(), pathEffect = dash)
                        )
                    }
                    if (selectedClip != null && selectedClip.containsFrame(currentFrame) && selectedClip.type != VideoTrackType.AUDIO) {
                        drawRect(
                            color = sc.selectionPrimary.copy(alpha = 0.65f),
                            topLeft = Offset(2f, 2f),
                            size = Size(size.width - 4f, size.height - 4f),
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
            }

            // Compact top-left Sequence Aspect / Resolution Pill
            Surface(
                color = sc.panelElevated.copy(alpha = 0.86f),
                shape = CircleShape,
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            ) {
                Text(
                    text = "${vCfg.aspectRatio} · ${vCfg.widthPx}×${vCfg.heightPx}",
                    style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                    color = sc.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            // Compact top-right Preview Zoom / Fit Controls
            Surface(
                color = sc.panelElevated.copy(alpha = 0.88f),
                shape = CircleShape,
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "−",
                        style = StudioMonoTextStyle,
                        color = sc.textSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onZoomOut() }
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                    Text(
                        text = if (videoUi.previewFitToScreen) "Fit" else "${(videoUi.previewZoom * 100).roundToInt()}%",
                        style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                        color = sc.textPrimary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onZoomFit() }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("video_preview_zoom_fit")
                    )
                    Text(
                        text = "+",
                        style = StudioMonoTextStyle,
                        color = sc.textSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onZoomIn() }
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoClipFrameLayer(
    clip: VideoClip,
    currentFrame: Int,
    fps: Int,
    isSelected: Boolean
) {
    val sc = LocalStudioColors.current
    val localFrame = (currentFrame - clip.startFrame).coerceAtLeast(0)
    val sampledFrame = clip.freezeSourceFrame ?: if (clip.reverse) {
        (clip.durationFrames - localFrame).coerceAtLeast(0)
    } else {
        (localFrame * effectiveSpeedAtClipFrame(clip, localFrame)).roundToInt()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFF1D1D22),
                        Color(0xFF28282E),
                        Color(0xFF17171B)
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Subtle motion-reactive frame scanlines + geometric framing bars
            val phase = ((sampledFrame % 120) / 120f)
            val barX = size.width * (0.15f + 0.7f * phase)
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(barX, 0f),
                end = Offset(barX, size.height),
                strokeWidth = 2.dp.toPx()
            )
            // Vignette effect preview
            val vig = clip.effects.firstOrNull { it.enabled && it.kind == VideoEffectKind.VIGNETTE }
            if (vig != null) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = (0.35f + vig.intensity * 0.45f).coerceIn(0f, 0.85f))),
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                        radius = size.maxDimension * 0.65f
                    )
                )
            }
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = clip.name,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White.copy(alpha = 0.92f)
            )
            val badgeParts = buildList {
                add(formatVideoTimecode(sampledFrame, fps))
                if (clip.isFreezeFrame) add("FREEZE")
                if (clip.reverse) add("REV")
                if (clip.speed != 1f && !clip.isFreezeFrame) add("${clip.speed}x")
                if (clip.effects.any { it.enabled }) add("${clip.effects.count { it.enabled }} FX")
            }
            Text(
                text = badgeParts.joinToString(" · "),
                style = StudioMonoTextStyle.copy(fontSize = 11.sp),
                color = if (isSelected) sc.selectionPrimary else Color.White.copy(alpha = 0.65f)
            )
        }
    }
}

@Composable
private fun MaskPreviewOverlay(mask: VideoMaskSpec) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width * (0.5f + mask.posX * 0.45f)
        val cy = size.height * (0.5f + mask.posY * 0.45f)
        val mw = size.width * mask.widthNorm.coerceIn(0.15f, 0.95f)
        val mh = size.height * mask.heightNorm.coerceIn(0.15f, 0.95f)
        val stroke = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
        when (mask.shape) {
            VideoMaskShape.RECTANGLE -> drawRect(
                color = Color.White.copy(alpha = 0.82f),
                topLeft = Offset(cx - mw * 0.5f, cy - mh * 0.5f),
                size = Size(mw, mh),
                style = stroke
            )
            VideoMaskShape.CIRCLE -> drawOval(
                color = Color.White.copy(alpha = 0.82f),
                topLeft = Offset(cx - mw * 0.5f, cy - mh * 0.5f),
                size = Size(mw, mh),
                style = stroke
            )
            VideoMaskShape.FREEFORM -> {
                val path = androidx.compose.ui.graphics.Path()
                mask.freeformPoints.forEachIndexed { i, pt ->
                    val px = cx + pt.x * size.width * 0.6f
                    val py = cy + pt.y * size.height * 0.6f
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                drawPath(path, Color.White.copy(alpha = 0.82f), style = stroke)
            }
            VideoMaskShape.NONE -> Unit
        }
    }
}

private fun computeClipTransitionAlpha(clip: VideoClip, frame: Int): Float {
    val rel = frame - clip.startFrame
    val rem = clip.endFrameExclusive - 1 - frame
    var a = 1f
    if (clip.transitionIn.type in setOf(VideoTransitionType.FADE, VideoTransitionType.CROSS_DISSOLVE) &&
        rel in 0 until clip.transitionIn.durationFrames
    ) {
        a *= (rel + 1).toFloat() / clip.transitionIn.durationFrames.coerceAtLeast(1)
    }
    if (clip.transitionOut.type in setOf(VideoTransitionType.FADE, VideoTransitionType.CROSS_DISSOLVE) &&
        rem in 0 until clip.transitionOut.durationFrames
    ) {
        a *= (rem + 1).toFloat() / clip.transitionOut.durationFrames.coerceAtLeast(1)
    }
    return a.coerceIn(0.08f, 1f)
}

private fun computeClipTransitionSlideX(clip: VideoClip, frame: Int): Float {
    val rel = frame - clip.startFrame
    if (clip.transitionIn.type == VideoTransitionType.SLIDE && rel in 0 until clip.transitionIn.durationFrames) {
        val p = 1f - ((rel + 1).toFloat() / clip.transitionIn.durationFrames.coerceAtLeast(1))
        return -p * 0.45f
    }
    return 0f
}

private fun computeClipTransitionZoom(clip: VideoClip, frame: Int): Float {
    val rel = frame - clip.startFrame
    if (clip.transitionIn.type == VideoTransitionType.ZOOM && rel in 0 until clip.transitionIn.durationFrames) {
        val p = (rel + 1).toFloat() / clip.transitionIn.durationFrames.coerceAtLeast(1)
        return 0.72f + 0.28f * p
    }
    return 1f
}
