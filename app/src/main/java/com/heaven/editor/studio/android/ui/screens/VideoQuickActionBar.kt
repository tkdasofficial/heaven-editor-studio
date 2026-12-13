package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle

private data class QuickActionSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val active: Boolean = false,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
internal fun VideoQuickActionBar(
    selectedClip: VideoClip?,
    currentFrame: Int,
    videoUi: VideoWorkspaceUiState,
    onSplit: () -> Unit,
    onOpenTrim: () -> Unit,
    onOpenCrop: () -> Unit,
    onRotate: () -> Unit,
    onFlip: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onFreezeFrame: () -> Unit,
    onOpenSpeedPresets: () -> Unit,
    onAddText: () -> Unit,
    onAddImage: () -> Unit,
    onAddAudio: () -> Unit,
    onOpenTransition: () -> Unit,
    onOpenAdd3DObject: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val hasClip = selectedClip != null
    val isVisual = selectedClip != null && selectedClip.type != VideoTrackType.AUDIO
    val canSplit = selectedClip != null &&
        currentFrame > selectedClip.startFrame + 2 &&
        currentFrame < selectedClip.endFrameExclusive - 2

    val actions = listOf(
        QuickActionSpec(
            id = "split",
            label = "Split",
            icon = Icons.Outlined.ContentCut,
            enabled = canSplit,
            testTag = "quick_split_clip",
            onClick = onSplit
        ),
        QuickActionSpec(
            id = "trim",
            label = "Trim",
            icon = Icons.Outlined.Tune,
            enabled = hasClip,
            active = videoUi.activeQuickDialog == VideoQuickDialog.TRIM,
            testTag = "quick_trim_clip",
            onClick = onOpenTrim
        ),
        QuickActionSpec(
            id = "crop",
            label = "Crop",
            icon = Icons.Outlined.Crop,
            enabled = isVisual,
            active = videoUi.activeQuickDialog == VideoQuickDialog.CROP,
            testTag = "quick_crop_clip",
            onClick = onOpenCrop
        ),
        QuickActionSpec(
            id = "rotate",
            label = "Rotate",
            icon = Icons.AutoMirrored.Outlined.RotateRight,
            enabled = isVisual,
            testTag = "quick_rotate_clip",
            onClick = onRotate
        ),
        QuickActionSpec(
            id = "flip",
            label = "Flip",
            icon = Icons.Outlined.Flip,
            enabled = isVisual,
            active = selectedClip?.flipH == true,
            testTag = "quick_flip_clip",
            onClick = onFlip
        ),
        QuickActionSpec(
            id = "duplicate",
            label = "Duplicate",
            icon = Icons.Outlined.ContentCopy,
            enabled = hasClip,
            testTag = "quick_duplicate_clip",
            onClick = onDuplicate
        ),
        QuickActionSpec(
            id = "delete",
            label = "Delete",
            icon = Icons.Outlined.DeleteOutline,
            enabled = hasClip,
            testTag = "quick_delete_clip",
            onClick = onDelete
        ),
        QuickActionSpec(
            id = "freeze",
            label = "Freeze Frame",
            icon = Icons.Outlined.PauseCircleOutline,
            enabled = isVisual,
            testTag = "quick_freeze_clip",
            onClick = onFreezeFrame
        ),
        QuickActionSpec(
            id = "speed",
            label = "Speed",
            icon = Icons.Outlined.Speed,
            enabled = hasClip,
            active = videoUi.activeQuickDialog == VideoQuickDialog.SPEED_PRESETS,
            testTag = "quick_speed_presets",
            onClick = onOpenSpeedPresets
        ),
        QuickActionSpec(
            id = "add_text",
            label = "Add Text",
            icon = Icons.Outlined.Title,
            enabled = true,
            testTag = "quick_add_text",
            onClick = onAddText
        ),
        QuickActionSpec(
            id = "add_image",
            label = "Add Image",
            icon = Icons.Outlined.AddPhotoAlternate,
            enabled = true,
            testTag = "quick_add_image",
            onClick = onAddImage
        ),
        QuickActionSpec(
            id = "add_audio",
            label = "Add Audio",
            icon = Icons.Outlined.LibraryMusic,
            enabled = true,
            testTag = "quick_add_audio",
            onClick = onAddAudio
        ),
        QuickActionSpec(
            id = "add_transition",
            label = "Transition",
            icon = Icons.Outlined.AutoAwesomeMotion,
            enabled = isVisual,
            active = videoUi.activeQuickDialog == VideoQuickDialog.ADD_TRANSITION,
            testTag = "quick_add_transition",
            onClick = onOpenTransition
        ),
        QuickActionSpec(
            id = "add_3d",
            label = "Add 3D Object",
            icon = Icons.Outlined.ViewInAr,
            enabled = true,
            active = videoUi.activeQuickDialog == VideoQuickDialog.ADD_3D_OBJECT,
            testTag = "quick_add_3d_object",
            onClick = onOpenAdd3DObject
        )
    )

    Surface(
        color = sc.panelElevated,
        border = BorderStroke(1.dp, sc.hairlineBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("video_quick_action_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
                val fill = if (action.active) sc.activeFill else sc.buttonIdleFill
                val border = if (action.active) sc.activeFill else sc.buttonIdleBorder
                val content = if (action.active) sc.onActiveFill else if (action.enabled) sc.textPrimary else sc.textDisabled

                Surface(
                    color = fill,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, border),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .alpha(if (action.enabled) 1f else 0.42f)
                        .clip(CircleShape)
                        .clickable(enabled = action.enabled, onClick = action.onClick)
                        .testTag(action.testTag)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = action.label,
                            tint = content,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (action.active) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = content,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun VideoQuickDialogHost(
    dialog: VideoQuickDialog,
    selectedClip: VideoClip?,
    onDismiss: () -> Unit,
    onTrim: (startDelta: Int, endDelta: Int) -> Unit,
    onCrop: (l: Float, t: Float, r: Float, b: Float) -> Unit,
    onSpeedPreset: (Float) -> Unit,
    onApplyTransition: (VideoTransitionType, Int, Boolean) -> Unit,
    onAdd3DPrimitive: (PrimitiveType) -> Unit
) {
    if (dialog == VideoQuickDialog.NONE) return
    val sc = LocalStudioColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = sc.panelElevated,
        titleContentColor = sc.textPrimary,
        textContentColor = sc.textSecondary,
        title = {
            Text(
                text = when (dialog) {
                    VideoQuickDialog.TRIM -> "Trim Clip"
                    VideoQuickDialog.CROP -> "Crop Frame"
                    VideoQuickDialog.SPEED_PRESETS -> "Speed Presets"
                    VideoQuickDialog.ADD_TRANSITION -> "Add Transition"
                    VideoQuickDialog.ADD_3D_OBJECT -> "Add 3D Object to Video"
                    else -> "Quick Action"
                },
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            when (dialog) {
                VideoQuickDialog.TRIM -> {
                    val c = selectedClip
                    if (c == null) {
                        Text("Select a clip to trim.", color = sc.textSecondary)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Clip: ${c.name} (${c.durationFrames}f)",
                                style = StudioMonoTextStyle,
                                color = sc.textPrimary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onTrim(10, 0) },
                                    modifier = Modifier.weight(1f).testTag("trim_in_plus")
                                ) { Text("Trim In +10f") }
                                OutlinedButton(
                                    onClick = { onTrim(-10, 0) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Trim In -10f") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { onTrim(0, 10) },
                                    modifier = Modifier.weight(1f).testTag("trim_out_minus")
                                ) { Text("Trim Out -10f") }
                                OutlinedButton(
                                    onClick = { onTrim(0, -10) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Extend +10f") }
                            }
                        }
                    }
                }
                VideoQuickDialog.CROP -> {
                    val c = selectedClip
                    if (c == null) {
                        Text("Select a visual clip to crop.", color = sc.textSecondary)
                    } else {
                        var left by remember(c.id) { mutableFloatStateOf(c.cropLeft) }
                        var top by remember(c.id) { mutableFloatStateOf(c.cropTop) }
                        var right by remember(c.id) { mutableFloatStateOf(c.cropRight) }
                        var bottom by remember(c.id) { mutableFloatStateOf(c.cropBottom) }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Left ${(left * 100).toInt()}% · Right ${(right * 100).toInt()}%", style = StudioMonoTextStyle)
                            Slider(value = left, onValueChange = { left = it }, valueRange = 0f..0.4f)
                            Slider(value = right, onValueChange = { right = it }, valueRange = 0f..0.4f)
                            Text("Top ${(top * 100).toInt()}% · Bottom ${(bottom * 100).toInt()}%", style = StudioMonoTextStyle)
                            Slider(value = top, onValueChange = { top = it }, valueRange = 0f..0.4f)
                            Slider(value = bottom, onValueChange = { bottom = it }, valueRange = 0f..0.4f)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onCrop(0f, 0f, 0f, 0f); onDismiss() }) { Text("Reset") }
                                Button(
                                    onClick = { onCrop(left, top, right, bottom); onDismiss() },
                                    colors = ButtonDefaults.buttonColors(containerColor = sc.activeFill, contentColor = sc.onActiveFill),
                                    modifier = Modifier.testTag("crop_apply_button")
                                ) { Text("Apply Crop") }
                            }
                        }
                    }
                }
                VideoQuickDialog.SPEED_PRESETS -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Select playback speed preset for clip:", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f).forEach { spd ->
                                Surface(
                                    color = if (selectedClip?.speed == spd) sc.activeFill else sc.buttonIdleFill,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, sc.hairlineBorder),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSpeedPreset(spd); onDismiss() }
                                        .testTag("speed_preset_${spd}")
                                ) {
                                    Text(
                                        text = "${spd}x",
                                        style = StudioMonoTextStyle,
                                        color = if (selectedClip?.speed == spd) sc.onActiveFill else sc.textPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                VideoQuickDialog.ADD_TRANSITION -> {
                    var isOut by remember { mutableStateOf(false) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = !isOut, onClick = { isOut = false }, label = { Text("In") })
                            FilterChip(selected = isOut, onClick = { isOut = true }, label = { Text("Out") })
                        }
                        VideoTransitionType.entries.forEach { tType ->
                            Surface(
                                color = sc.buttonIdleFill,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, sc.hairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onApplyTransition(tType, 15, isOut); onDismiss() }
                                    .testTag("transition_pick_${tType.name.lowercase()}")
                            ) {
                                Text(
                                    text = tType.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = sc.textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }
                VideoQuickDialog.ADD_3D_OBJECT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Embed a real 3D object track inside the video canvas:", style = MaterialTheme.typography.bodySmall)
                        listOf(
                            PrimitiveType.CUBE,
                            PrimitiveType.SPHERE,
                            PrimitiveType.CYLINDER,
                            PrimitiveType.CONE,
                            PrimitiveType.TORUS
                        ).forEach { prim ->
                            Surface(
                                color = sc.buttonIdleFill,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, sc.hairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onAdd3DPrimitive(prim); onDismiss() }
                                    .testTag("add_3d_prim_${prim.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Outlined.ViewInAr, null, tint = sc.textSecondary, modifier = Modifier.size(16.dp))
                                    Text(prim.label, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = sc.textPrimary) }
        }
    )
}
