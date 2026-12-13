package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun VideoRightInspectorPanel(
    width: Dp,
    doc: ProjectDocument,
    videoUi: VideoWorkspaceUiState,
    selectedClip: VideoClip?,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val subtitle = when (selectedClip?.type) {
        VideoTrackType.VIDEO -> "Video Clip Properties"
        VideoTrackType.AUDIO -> "Audio Clip Properties"
        VideoTrackType.IMAGE -> "Image Layer Properties"
        VideoTrackType.OBJECT_3D -> "3D Object Layer"
        VideoTrackType.TEXT -> "Text Layer Properties"
        null -> "Sequence Format"
    }

    Surface(
        modifier = Modifier
            .requiredWidth(width)
            .fillMaxHeight()
            .clipToBounds()
            .testTag("video_right_panel"),
        color = sc.panelBg,
        shadowElevation = 10.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            StudioPanelHeader(
                title = selectedClip?.name ?: "Sequence",
                showBack = false,
                backTestTag = "video_right_panel_back",
                onBack = {}
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
            HorizontalDivider(color = sc.hairlineBorder)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (selectedClip?.type) {
                    VideoTrackType.VIDEO -> VideoClipInspector(selectedClip, viewModel)
                    VideoTrackType.AUDIO -> AudioClipInspector(selectedClip, viewModel)
                    VideoTrackType.IMAGE -> ImageClipInspector(selectedClip, viewModel)
                    VideoTrackType.OBJECT_3D -> Object3DClipInspector(selectedClip, doc, viewModel)
                    VideoTrackType.TEXT -> TextClipInspector(selectedClip, viewModel)
                    null -> SequenceFormatInspector(doc, videoUi, viewModel)
                }
            }
        }
    }
}

@Composable
private fun VideoClipInspector(clip: VideoClip, viewModel: WorkspaceViewModel) {
    val sc = LocalStudioColors.current
    InspectorSliderRow("Position X", clip.posX, -1f..1f, "insp_pos_x") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(posX = v) }
    }
    InspectorSliderRow("Position Y", clip.posY, -1f..1f, "insp_pos_y") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(posY = v) }
    }
    InspectorSliderRow("Scale", clip.scaleX, 0.2f..2.5f, "insp_scale") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(scaleX = v, scaleY = v) }
    }
    InspectorSliderRow("Rotation", clip.rotationDeg, 0f..360f, "insp_rotation") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(rotationDeg = v) }
    }
    InspectorSliderRow("Opacity", clip.opacity, 0.05f..1f, "insp_opacity") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(opacity = v) }
    }
    InspectorSliderRow("Volume", clip.audio.volume, 0f..1.5f, "insp_volume") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(volume = v)) }
    }
    InspectorSliderRow("Speed", clip.speed, 0.25f..4f, "insp_speed") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(speed = v) }
    }
    StudioSectionLabel("Duration: ${clip.durationFrames} frames")
    Slider(
        value = clip.durationFrames.toFloat().coerceIn(6f, 600f),
        onValueChange = { viewModel.moveOrTrimVideoClipOnTimeline(clip.id, newDurationFrames = it.roundToInt()) },
        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
        valueRange = 6f..600f
    )
    StudioSectionLabel("Crop Inset")
    InspectorSliderRow("Crop L/R", clip.cropLeft, 0f..0.4f, "insp_crop_lr") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(cropLeft = v, cropRight = v) }
    }
    StudioSectionLabel("Blend Mode")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(VideoBlendMode.NORMAL, VideoBlendMode.MULTIPLY, VideoBlendMode.SCREEN, VideoBlendMode.OVERLAY).forEach { bm ->
            StudioSegmentedTab(
                label = bm.label.take(4),
                selected = clip.blendMode == bm,
                onClick = { viewModel.updateSelectedVideoClip { it.copy(blendMode = bm) } }
            )
        }
    }
    HorizontalDivider(color = sc.hairlineBorder)
}

@Composable
private fun AudioClipInspector(clip: VideoClip, viewModel: WorkspaceViewModel) {
    StudioOnOffToggle(
        label = "Mute Audio",
        checked = clip.audio.mute,
        testTag = "audio_mute_toggle",
        onCheckedChange = { m ->
            viewModel.updateSelectedVideoClip { it.copy(audio = it.audio.copy(mute = m)) }
        }
    )
    InspectorSliderRow("Volume", clip.audio.volume, 0f..1.5f, "audio_vol_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(volume = v)) }
    }
    InspectorSliderRow("Fade In (${clip.audio.fadeInFrames}f)", clip.audio.fadeInFrames.toFloat(), 0f..60f, "audio_fade_in") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(fadeInFrames = v.roundToInt())) }
    }
    InspectorSliderRow("Fade Out (${clip.audio.fadeOutFrames}f)", clip.audio.fadeOutFrames.toFloat(), 0f..60f, "audio_fade_out") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(fadeOutFrames = v.roundToInt())) }
    }
    InspectorSliderRow("Balance (L/R)", clip.audio.pan, -1f..1f, "audio_pan_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(pan = v)) }
    }
    CapabilityBadge(text = "Audio EQ & Compressor", tone = BadgeTone.INFO)
    InspectorSliderRow("EQ Low (dB)", clip.audio.eqLowDb, -12f..12f, "audio_eq_low") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(eqLowDb = v)) }
    }
    InspectorSliderRow("EQ Mid (dB)", clip.audio.eqMidDb, -12f..12f, "audio_eq_mid") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(eqMidDb = v)) }
    }
    InspectorSliderRow("Compressor", clip.audio.compressorAmount, 0f..1f, "audio_comp") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(audio = it.audio.copy(compressorAmount = v)) }
    }
}

@Composable
private fun ImageClipInspector(clip: VideoClip, viewModel: WorkspaceViewModel) {
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            viewModel.updateSelectedVideoClip(statusMsg = "Image bound") {
                it.copy(sourceUri = uri.toString())
            }
        }
    }
    StudioActionButton(
        label = "Pick Photo From Device",
        icon = Icons.Outlined.PhotoLibrary,
        testTag = "image_pick_media",
        onClick = {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    )
    InspectorSliderRow("Position X", clip.posX, -1f..1f, "img_pos_x") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(posX = v) }
    }
    InspectorSliderRow("Position Y", clip.posY, -1f..1f, "img_pos_y") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(posY = v) }
    }
    InspectorSliderRow("Scale", clip.scaleX, 0.2f..2.5f, "img_scale") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(scaleX = v, scaleY = v) }
    }
    InspectorSliderRow("Rotation", clip.rotationDeg, 0f..360f, "img_rot") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(rotationDeg = v) }
    }
    InspectorSliderRow("Opacity", clip.opacity, 0.05f..1f, "img_opacity") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(opacity = v) }
    }
    StudioSectionLabel("Layer Order: ${clip.layerOrder}")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StudioSegmentedTab(label = "Back -1", selected = false, onClick = {
            viewModel.updateSelectedVideoClip { it.copy(layerOrder = (it.layerOrder - 1).coerceAtLeast(-5)) }
        })
        StudioSegmentedTab(label = "Front +1", selected = false, onClick = {
            viewModel.updateSelectedVideoClip { it.copy(layerOrder = (it.layerOrder + 1).coerceAtMost(5)) }
        })
    }
}

@Composable
private fun Object3DClipInspector(clip: VideoClip, doc: ProjectDocument, viewModel: WorkspaceViewModel) {
    val obj = doc.state3D.objects.firstOrNull { it.id == clip.linked3DObjectId }
    val liveCam by viewModel.liveCamera3D.collectAsStateWithLifecycle()

    if (obj == null) {
        Text("No linked 3D object found.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val tr = obj.transform
    StudioOnOffToggle(
        label = "Object Visible",
        checked = obj.isVisible,
        testTag = "obj3d_visible_toggle",
        onCheckedChange = { vis ->
            viewModel.updateVideoLinked3DObject(obj.id) { it.copy(isVisible = vis) }
        }
    )
    StudioSectionLabel("Transform (Position X/Y/Z)")
    InspectorSliderRow("Pos X", tr.locX.toFloat(), -5f..5f, "obj3d_pos_x") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(locX = v.toDouble())) }
    }
    InspectorSliderRow("Pos Y", tr.locY.toFloat(), -5f..5f, "obj3d_pos_y") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(locY = v.toDouble())) }
    }
    InspectorSliderRow("Pos Z", tr.locZ.toFloat(), -5f..5f, "obj3d_pos_z") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(locZ = v.toDouble())) }
    }

    StudioSectionLabel("Rotation (Deg X/Y/Z)")
    InspectorSliderRow("Rot X", tr.rotX, -180f..180f, "obj3d_rot_x") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(rotX = v)) }
    }
    InspectorSliderRow("Rot Y", tr.rotY, -180f..180f, "obj3d_rot_y") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(rotY = v)) }
    }
    InspectorSliderRow("Rot Z", tr.rotZ, -180f..180f, "obj3d_rot_z") { v ->
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) { it.copy(transform = it.transform.copy(rotZ = v)) }
    }

    StudioSectionLabel("Scale (Uniform / Axes)")
    InspectorSliderRow("Scale XYZ", tr.scaleX.toFloat(), 0.2f..3.5f, "obj3d_scale_xyz") { v ->
        val d = v.toDouble()
        viewModel.updateVideoLinked3DObject(obj.id, isContinuous = true) {
            it.copy(transform = it.transform.copy(scaleX = d, scaleY = d, scaleZ = d))
        }
    }

    val mat = doc.state3D.materials.firstOrNull { it.id == obj.materialId } ?: doc.state3D.materials.firstOrNull()
    if (mat != null) {
        StudioSectionLabel("Material: ${mat.name}")
        InspectorSliderRow("Metallic", mat.metallic, 0f..1f, "obj3d_mat_metal") { v ->
            viewModel.updateVideoLinked3DMaterial(mat.id, isContinuous = true) { it.copy(metallic = v) }
        }
        InspectorSliderRow("Roughness", mat.roughness, 0.04f..1f, "obj3d_mat_rough") { v ->
            viewModel.updateVideoLinked3DMaterial(mat.id, isContinuous = true) { it.copy(roughness = v) }
        }
    }

    StudioSectionLabel("Lighting & Camera")
    InspectorSliderRow("Ambient Light", doc.state3D.environment.ambientStrength, 0.05f..1.5f, "obj3d_light_ambient") { v ->
        viewModel.updateVideoSceneLighting(isContinuous = true) { it.copy(ambientStrength = v) }
    }
    InspectorSliderRow("Camera FOV", liveCam.fovDeg, 20f..90f, "obj3d_cam_fov") { v ->
        viewModel.updateVideoSceneCamera(isContinuous = true) { it.copy(fovDeg = v) }
    }
    InspectorSliderRow("Camera Distance", liveCam.distance.toFloat(), 1.5f..18f, "obj3d_cam_dist") { v ->
        viewModel.updateVideoSceneCamera(isContinuous = true) { it.copy(distance = v.toDouble()) }
    }
}

@Composable
private fun TextClipInspector(clip: VideoClip, viewModel: WorkspaceViewModel) {
    val sc = LocalStudioColors.current
    val txt = clip.text
    OutlinedTextField(
        value = txt.text,
        onValueChange = { next ->
            viewModel.updateSelectedVideoClip(statusMsg = "Text edited") { it.copy(text = it.text.copy(text = next), name = next.take(18).ifBlank { "Text" }) }
        },
        label = { Text("Text Content") },
        singleLine = false,
        maxLines = 3,
        modifier = Modifier.fillMaxWidth().testTag("text_content_field")
    )
    StudioSectionLabel("Font Family")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("SansSerif", "Serif", "Monospace").forEach { fam ->
            StudioSegmentedTab(
                label = fam.take(5),
                selected = txt.fontFamily == fam,
                onClick = { viewModel.updateSelectedVideoClip { it.copy(text = it.text.copy(fontFamily = fam)) } }
            )
        }
    }
    InspectorSliderRow("Font Size", txt.fontSizeSp, 14f..72f, "text_size_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(text = it.text.copy(fontSizeSp = v)) }
    }
    StudioSectionLabel("Font Color")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0xFFFFFFFFL, 0xFFD4D4D8L, 0xFFF59E0BL, 0xFF38BDF8L, 0xFFEF4444L).forEach { col ->
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(col))
                    .border(
                        width = if (txt.colorArgb == col) 2.dp else 1.dp,
                        color = if (txt.colorArgb == col) sc.selectionPrimary else sc.hairlineBorder,
                        shape = CircleShape
                    )
                    .clickable { viewModel.updateSelectedVideoClip { it.copy(text = it.text.copy(colorArgb = col)) } }
            )
        }
    }
    StudioSectionLabel("Alignment")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(-1 to "Left", 0 to "Center", 1 to "Right").forEach { (mode, lbl) ->
            StudioSegmentedTab(
                label = lbl,
                selected = txt.alignMode == mode,
                onClick = { viewModel.updateSelectedVideoClip { it.copy(text = it.text.copy(alignMode = mode)) } }
            )
        }
    }
    InspectorSliderRow("Outline", txt.outlineWidth, 0f..6f, "text_outline_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(text = it.text.copy(outlineWidth = v)) }
    }
    InspectorSliderRow("Shadow", txt.shadowRadius, 0f..14f, "text_shadow_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(text = it.text.copy(shadowRadius = v)) }
    }
    InspectorSliderRow("Opacity", clip.opacity, 0.05f..1f, "text_opacity_slider") { v ->
        viewModel.updateSelectedVideoClip(isContinuous = true) { it.copy(opacity = v) }
    }
}

@Composable
private fun SequenceFormatInspector(
    doc: ProjectDocument,
    videoUi: VideoWorkspaceUiState,
    viewModel: WorkspaceViewModel
) {
    StudioSectionLabel("Canvas Aspect Ratio")
    VideoAspectPreset.entries.forEach { preset ->
        StudioSegmentedTab(
            label = "${preset.label} (${preset.widthPx}×${preset.heightPx})",
            selected = doc.videoConfig.aspectRatio == preset.label,
            onClick = { viewModel.updateVideoSequenceFormat(preset, doc.videoConfig.frameRateFps) },
            modifier = Modifier.fillMaxWidth().testTag("seq_aspect_${preset.widthPx}x${preset.heightPx}")
        )
    }
    StudioSectionLabel("Frame Rate (FPS)")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(24, 30, 60).forEach { fps ->
            val currentPreset = VideoAspectPreset.entries.firstOrNull { it.label == doc.videoConfig.aspectRatio }
                ?: VideoAspectPreset.LANDSCAPE_16_9
            StudioSegmentedTab(
                label = "${fps}fps",
                selected = doc.videoConfig.frameRateFps == fps,
                onClick = { viewModel.updateVideoSequenceFormat(currentPreset, fps) }
            )
        }
    }
    StudioOnOffToggle(
        label = "Safe-Area Guides",
        checked = videoUi.showSafeAreaGuides,
        onCheckedChange = { viewModel.toggleVideoSafeAreaGuides() }
    )
    StudioOnOffToggle(
        label = "Rule-of-Thirds Grid",
        checked = videoUi.showGridGuides,
        onCheckedChange = { viewModel.toggleVideoGridGuides() }
    )
}

@Composable
private fun InspectorSliderRow(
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
