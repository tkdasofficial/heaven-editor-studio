package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun VideoLeftAdvancedPanel(
    width: Dp,
    videoUi: VideoWorkspaceUiState,
    selectedClip: VideoClip?,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val activeTool = videoUi.activeLeftTool

    Surface(
        modifier = Modifier
            .requiredWidth(width)
            .fillMaxHeight()
            .clipToBounds()
            .testTag("video_left_panel"),
        color = sc.panelBg,
        shadowElevation = 10.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            StudioPanelHeader(
                title = activeTool?.label ?: "Advanced Tools",
                showBack = activeTool != null,
                backTestTag = "video_left_panel_back",
                onBack = { viewModel.closeVideoLeftTool() }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activeTool == null) {
                    VideoLeftCategoryOverview(videoUi = videoUi, viewModel = viewModel)
                } else if (selectedClip == null) {
                    Text(
                        text = "Select a clip on the timeline to edit ${activeTool.label}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = sc.textSecondary,
                        modifier = Modifier.padding(8.dp)
                    )
                } else {
                    VideoLeftToolDetailView(
                        tool = activeTool,
                        clip = selectedClip,
                        viewModel = viewModel
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoLeftCategoryOverview(
    videoUi: VideoWorkspaceUiState,
    viewModel: WorkspaceViewModel
) {
    val toolsByCategory = remember { VideoLeftToolId.entries.groupBy { it.category } }

    VideoLeftToolCategory.entries.forEach { category ->
        val expanded = category in videoUi.expandedCategories
        val icon = when (category) {
            VideoLeftToolCategory.VIDEO_ADJUSTMENTS -> Icons.Outlined.Speed
            VideoLeftToolCategory.EFFECTS_FILTERS -> Icons.Outlined.AutoFixHigh
            VideoLeftToolCategory.COLOR_GRADING -> Icons.Outlined.Palette
            VideoLeftToolCategory.COMPOSITING_MASKING -> Icons.Outlined.Layers
            VideoLeftToolCategory.TRANSITIONS -> Icons.Outlined.Animation
        }
        StudioCollapsibleGroup(
            title = category.label,
            icon = icon,
            isExpanded = expanded,
            onToggle = { viewModel.toggleVideoLeftCategory(category) },
            testTag = "video_left_cat_${category.name.lowercase()}"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                toolsByCategory[category].orEmpty().forEach { tool ->
                    StudioCategoryRow(
                        icon = icon,
                        title = tool.label,
                        trailingCount = if (tool.isFoundation) "Prep" else null,
                        testTag = "video_tool_${tool.name.lowercase()}",
                        onClick = { viewModel.openVideoLeftTool(tool) }
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoLeftToolDetailView(
    tool: VideoLeftToolId,
    clip: VideoClip,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current

    when (tool) {
        VideoLeftToolId.SPEED_SLOW_MOTION -> {
            StudioSectionLabel("Playback Speed: ${String.format(Locale.US, "%.2fx", clip.speed)}")
            Slider(
                value = clip.speed.coerceIn(0.25f, 4.0f),
                onValueChange = { s ->
                    viewModel.updateSelectedVideoClip(isContinuous = true, statusMsg = "Speed") {
                        it.copy(speed = (s * 20f).roundToInt() / 20f, isFreezeFrame = false)
                    }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.25f..4.0f
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f).forEach { spd ->
                    StudioSegmentedTab(
                        label = "${spd}x",
                        selected = kotlin.math.abs(clip.speed - spd) < 0.05f,
                        onClick = { viewModel.applyVideoSpeedPreset(spd) }
                    )
                }
            }
        }

        VideoLeftToolId.SPEED_RAMPING -> {
            StudioOnOffToggle(
                label = "Enable Speed Ramp",
                checked = clip.speedRampEnabled,
                onCheckedChange = { enabled ->
                    viewModel.updateSelectedVideoClip(statusMsg = "Speed Ramp") { it.copy(speedRampEnabled = enabled) }
                }
            )
            CapabilityBadge(text = "Curve Preview", tone = BadgeTone.INFO)
            val pts = clip.speedRampPoints
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(sc.panelElevated, RoundedCornerShape(6.dp))
                    .padding(6.dp)
            ) {
                val path = Path()
                pts.sortedBy { it.normalizedTime }.forEachIndexed { i, p ->
                    val x = p.normalizedTime * size.width
                    val y = size.height * (1f - ((p.speedMultiplier - 0.25f) / 3.0f).coerceIn(0.05f, 0.95f))
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    drawCircle(Color.White, 3.dp.toPx(), Offset(x, y))
                }
                drawPath(path, sc.selectionPrimary, style = Stroke(width = 2.dp.toPx()))
            }
            val midSpeed = pts.getOrNull(1)?.speedMultiplier ?: 1.5f
            StudioSectionLabel("Midpoint Boost: ${String.format(Locale.US, "%.2fx", midSpeed)}")
            Slider(
                value = midSpeed.coerceIn(0.25f, 3.0f),
                onValueChange = { v ->
                    viewModel.updateSelectedVideoClip(isContinuous = true) { c ->
                        val nextPts = c.speedRampPoints.mapIndexed { idx, p ->
                            if (idx == 1) p.copy(speedMultiplier = v) else p
                        }
                        c.copy(speedRampEnabled = true, speedRampPoints = nextPts)
                    }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.25f..3.0f
            )
        }

        VideoLeftToolId.TIME_REMAPPING -> {
            StudioSectionLabel("Start Frame: ${clip.startFrame}f · Duration: ${clip.durationFrames}f")
            Slider(
                value = clip.durationFrames.toFloat().coerceIn(6f, 600f),
                onValueChange = { d ->
                    viewModel.moveOrTrimVideoClipOnTimeline(clip.id, newDurationFrames = d.roundToInt())
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 6f..600f
            )
            StudioActionButton(
                label = "Insert 2s Freeze Frame",
                icon = Icons.Outlined.PauseCircleOutline,
                onClick = { viewModel.freezeFrameSelectedVideoClip() }
            )
        }

        VideoLeftToolId.REVERSE_CLIP -> {
            StudioOnOffToggle(
                label = "Reverse Clip Playback",
                checked = clip.reverse,
                testTag = "video_reverse_toggle",
                onCheckedChange = { rev ->
                    viewModel.updateSelectedVideoClip(statusMsg = "Reverse: $rev") { it.copy(reverse = rev) }
                }
            )
        }

        VideoLeftToolId.STABILIZATION -> {
            CapabilityBadge(text = "Engine Foundation", tone = BadgeTone.WARNING)
            StudioOnOffToggle(
                label = "Stabilization Pass",
                checked = clip.stabilization.enabled,
                testTag = "video_stabilization_toggle",
                onCheckedChange = { en ->
                    viewModel.updateSelectedVideoClip(statusMsg = "Stabilization UI") {
                        it.copy(stabilization = it.stabilization.copy(enabled = en))
                    }
                }
            )
            StudioSectionLabel("Strength: ${(clip.stabilization.strength * 100).roundToInt()}%")
            Slider(
                value = clip.stabilization.strength,
                onValueChange = { s ->
                    viewModel.updateSelectedVideoClip(isContinuous = true) {
                        it.copy(stabilization = it.stabilization.copy(strength = s))
                    }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0f..1f
            )
            StudioSectionLabel("Smoothness: ${(clip.stabilization.smoothness * 100).roundToInt()}%")
            Slider(
                value = clip.stabilization.smoothness,
                onValueChange = { sm ->
                    viewModel.updateSelectedVideoClip(isContinuous = true) {
                        it.copy(stabilization = it.stabilization.copy(smoothness = sm))
                    }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0f..1f
            )
        }

        VideoLeftToolId.FRAME_INTERPOLATION -> {
            CapabilityBadge(text = "Optical Flow Foundation", tone = BadgeTone.WARNING)
            StudioOnOffToggle(
                label = "Frame Interpolation",
                checked = clip.frameInterpolation.enabled,
                testTag = "video_interpolation_toggle",
                onCheckedChange = { en ->
                    viewModel.updateSelectedVideoClip {
                        it.copy(frameInterpolation = it.frameInterpolation.copy(enabled = en))
                    }
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 4).forEach { mult ->
                    StudioSegmentedTab(
                        label = "${mult}x FPS",
                        selected = clip.frameInterpolation.targetMultiplier == mult,
                        onClick = {
                            viewModel.updateSelectedVideoClip {
                                it.copy(frameInterpolation = it.frameInterpolation.copy(enabled = true, targetMultiplier = mult))
                            }
                        }
                    )
                }
            }
        }

        VideoLeftToolId.VIDEO_FILTERS -> {
            StudioSectionLabel("Select Video Filter")
            VideoFilterPreset.entries.forEach { preset ->
                StudioActionButton(
                    label = preset.label,
                    icon = Icons.Outlined.Filter,
                    testTag = "video_filter_${preset.name.lowercase()}",
                    onClick = { viewModel.addEffectToSelectedVideoClip(VideoEffectKind.FILTER, preset) }
                )
            }
        }

        VideoLeftToolId.BLUR_SHARPEN_GLOW -> {
            StudioSectionLabel("Add Optical Effect")
            listOf(VideoEffectKind.BLUR, VideoEffectKind.SHARPEN, VideoEffectKind.GLOW).forEach { kind ->
                StudioActionButton(
                    label = "+ ${kind.label}",
                    icon = Icons.Outlined.AutoFixHigh,
                    testTag = "add_fx_${kind.name.lowercase()}",
                    onClick = { viewModel.addEffectToSelectedVideoClip(kind) }
                )
            }
        }

        VideoLeftToolId.VIGNETTE_GRAIN -> {
            StudioSectionLabel("Add Film Finishing")
            listOf(VideoEffectKind.VIGNETTE, VideoEffectKind.GRAIN).forEach { kind ->
                StudioActionButton(
                    label = "+ ${kind.label}",
                    icon = Icons.Outlined.Grain,
                    testTag = "add_fx_${kind.name.lowercase()}",
                    onClick = { viewModel.addEffectToSelectedVideoClip(kind) }
                )
            }
        }

        VideoLeftToolId.EFFECT_STACK -> {
            StudioSectionLabel("Effect Stack (${clip.effects.size})")
            if (clip.effects.isEmpty()) {
                Text("No effects added yet.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            }
            clip.effects.forEachIndexed { idx, eff ->
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, sc.hairlineBorder)
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${idx + 1}. ${eff.name}", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                IconButton(
                                    onClick = { viewModel.reorderEffectOnSelectedVideoClip(eff.id, -1) },
                                    modifier = Modifier.size(26.dp)
                                ) { Icon(Icons.Outlined.ArrowUpward, "Move Up", tint = sc.textSecondary, modifier = Modifier.size(14.dp)) }
                                IconButton(
                                    onClick = { viewModel.reorderEffectOnSelectedVideoClip(eff.id, 1) },
                                    modifier = Modifier.size(26.dp)
                                ) { Icon(Icons.Outlined.ArrowDownward, "Move Down", tint = sc.textSecondary, modifier = Modifier.size(14.dp)) }
                                IconButton(
                                    onClick = { viewModel.removeEffectFromSelectedVideoClip(eff.id) },
                                    modifier = Modifier.size(26.dp)
                                ) { Icon(Icons.Outlined.Close, "Remove", tint = sc.danger, modifier = Modifier.size(14.dp)) }
                            }
                        }
                        Slider(
                            value = eff.intensity,
                            onValueChange = { v -> viewModel.updateEffectOnSelectedVideoClip(eff.id, intensity = v, isContinuous = true) },
                            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                            valueRange = 0f..1f
                        )
                    }
                }
            }
        }

        VideoLeftToolId.COLOR_BASIC -> {
            val cg = clip.colorGrade
            ColorGradeSlider("Brightness", cg.brightness, -1f..1f, "cg_brightness") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(brightness = v)) }
            }
            ColorGradeSlider("Contrast", cg.contrast, 0.2f..2.0f, "cg_contrast") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(contrast = v)) }
            }
            ColorGradeSlider("Saturation", cg.saturation, 0f..2.0f, "cg_saturation") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(saturation = v)) }
            }
            ColorGradeSlider("Exposure", cg.exposure, -2f..2f, "cg_exposure") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(exposure = v)) }
            }
        }

        VideoLeftToolId.COLOR_HSL -> {
            val cg = clip.colorGrade
            ColorGradeSlider("Temperature", cg.temperature, -1f..1f, "cg_temp") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(temperature = v)) }
            }
            ColorGradeSlider("Tint", cg.tint, -1f..1f, "cg_tint") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(tint = v)) }
            }
            ColorGradeSlider("Hue Shift", cg.hueShiftDeg, -180f..180f, "cg_hue") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(hueShiftDeg = v)) }
            }
            ColorGradeSlider("HSL Saturation", cg.hslSatBoost, -1f..1f, "cg_hsl_sat") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(hslSatBoost = v)) }
            }
        }

        VideoLeftToolId.COLOR_WHEELS -> {
            val cg = clip.colorGrade
            CapabilityBadge(text = "Lift / Gamma / Gain", tone = BadgeTone.INFO)
            ColorGradeSlider("Lift (Shadows)", cg.liftR, -0.5f..0.5f, "cg_lift") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(liftR = v)) }
            }
            ColorGradeSlider("Gamma (Midtones)", cg.gammaG, -0.5f..0.5f, "cg_gamma") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(gammaG = v)) }
            }
            ColorGradeSlider("Gain (Highlights)", cg.gainB, -0.5f..0.5f, "cg_gain") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(gainB = v)) }
            }
        }

        VideoLeftToolId.COLOR_CURVES -> {
            val cg = clip.colorGrade
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(sc.panelElevated, RoundedCornerShape(6.dp))
                    .padding(6.dp)
            ) {
                val p = Path()
                val y0 = size.height * (0.9f - cg.curveShadows * 0.3f).coerceIn(0.05f, 0.95f)
                val y1 = size.height * (0.5f - cg.curveMidtones * 0.35f).coerceIn(0.05f, 0.95f)
                val y2 = size.height * (0.1f - cg.curveHighlights * 0.3f).coerceIn(0.05f, 0.95f)
                p.moveTo(0f, y0)
                p.quadraticTo(size.width * 0.5f, y1, size.width, y2)
                drawPath(p, Color.White, style = Stroke(width = 2.dp.toPx()))
            }
            ColorGradeSlider("Shadows", cg.curveShadows, -1f..1f, "cg_curve_s") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(curveShadows = v)) }
            }
            ColorGradeSlider("Midtones", cg.curveMidtones, -1f..1f, "cg_curve_m") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(curveMidtones = v)) }
            }
            ColorGradeSlider("Highlights", cg.curveHighlights, -1f..1f, "cg_curve_h") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(curveHighlights = v)) }
            }
        }

        VideoLeftToolId.LUT_IMPORT -> {
            val cg = clip.colorGrade
            StudioSectionLabel("Active LUT: ${cg.lutName.ifBlank { "None" }}")
            listOf("Studio Noir .cube", "Kodak 2383 Warm .cube", "Bleach Bypass .cube").forEach { lut ->
                StudioActionButton(
                    label = lut,
                    icon = Icons.Outlined.ColorLens,
                    onClick = {
                        viewModel.updateSelectedVideoClip(statusMsg = "LUT: $lut") {
                            it.copy(colorGrade = it.colorGrade.copy(lutName = lut))
                        }
                    }
                )
            }
            ColorGradeSlider("LUT Intensity", cg.lutIntensity, 0f..1f, "cg_lut_intensity") { v ->
                viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(colorGrade = it.colorGrade.copy(lutIntensity = v)) }
            }
        }

        VideoLeftToolId.BLEND_MODES -> {
            StudioSectionLabel("Blend Mode: ${clip.blendMode.label}")
            VideoBlendMode.entries.forEach { bm ->
                StudioSegmentedTab(
                    label = bm.label,
                    selected = clip.blendMode == bm,
                    onClick = { viewModel.updateSelectedVideoClip { it.copy(blendMode = bm) } },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        VideoLeftToolId.MASK_CREATION -> {
            StudioSectionLabel("Mask Shape")
            VideoMaskShape.entries.forEach { shp ->
                StudioSegmentedTab(
                    label = shp.label,
                    selected = clip.mask.shape == shp,
                    onClick = {
                        viewModel.updateSelectedVideoClip { it.copy(mask = it.mask.copy(shape = shp)) }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("mask_shape_${shp.name.lowercase()}")
                )
            }
            StudioSectionLabel("Mask Feather: ${(clip.mask.feather * 100).roundToInt()}%")
            Slider(
                value = clip.mask.feather,
                onValueChange = { f ->
                    viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(mask = it.mask.copy(feather = f)) }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0f..0.5f
            )
            StudioOnOffToggle(
                label = "Invert Mask",
                checked = clip.mask.invert,
                onCheckedChange = { inv ->
                    viewModel.updateSelectedVideoClip { it.copy(mask = it.mask.copy(invert = inv)) }
                }
            )
        }

        VideoLeftToolId.CHROMA_KEY -> {
            CapabilityBadge(text = "Chroma Key Shader Prep", tone = BadgeTone.INFO)
            StudioOnOffToggle(
                label = "Enable Chroma Key",
                checked = clip.mask.chromaKeyEnabled,
                onCheckedChange = { en ->
                    viewModel.updateSelectedVideoClip { it.copy(mask = it.mask.copy(chromaKeyEnabled = en)) }
                }
            )
            StudioSectionLabel("Tolerance: ${(clip.mask.chromaKeyTolerance * 100).roundToInt()}%")
            Slider(
                value = clip.mask.chromaKeyTolerance,
                onValueChange = { tol ->
                    viewModel.updateSelectedVideoClip(isContinuous = true) {
                        it.copy(mask = it.mask.copy(chromaKeyTolerance = tol))
                    }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.05f..0.8f
            )
        }

        VideoLeftToolId.BACKGROUND_REMOVAL -> {
            CapabilityBadge(text = "Segmentation Foundation", tone = BadgeTone.WARNING)
            StudioOnOffToggle(
                label = "Background Removal",
                checked = clip.mask.backgroundRemovalEnabled,
                testTag = "video_bg_removal_toggle",
                onCheckedChange = { en ->
                    viewModel.updateSelectedVideoClip { it.copy(mask = it.mask.copy(backgroundRemovalEnabled = en)) }
                }
            )
        }

        VideoLeftToolId.TRANSITION_CONTROLS -> {
            var targetOut by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioSegmentedTab(label = "In", selected = !targetOut, onClick = { targetOut = false })
                StudioSegmentedTab(label = "Out", selected = targetOut, onClick = { targetOut = true })
            }
            val currentTrans = if (targetOut) clip.transitionOut else clip.transitionIn
            VideoTransitionType.entries.forEach { tType ->
                StudioSegmentedTab(
                    label = tType.label,
                    selected = currentTrans.type == tType,
                    onClick = { viewModel.addTransitionToSelectedVideoClip(tType, currentTrans.durationFrames, targetOut) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            StudioSectionLabel("Duration: ${currentTrans.durationFrames} frames")
            Slider(
                value = currentTrans.durationFrames.toFloat().coerceIn(5f, 45f),
                onValueChange = { df ->
                    viewModel.addTransitionToSelectedVideoClip(currentTrans.type, df.roundToInt(), targetOut)
                },
                valueRange = 5f..45f
            )
        }
    }
}

@Composable
private fun ColorGradeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    testTag: String,
    onChange: (Float) -> Unit
) {
    val sc = LocalStudioColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Text(String.format(Locale.US, "%.2f", value), style = StudioMonoTextStyle.copy(fontSize = 11.sp), color = sc.textPrimary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.testTag(testTag)
        )
    }
}
