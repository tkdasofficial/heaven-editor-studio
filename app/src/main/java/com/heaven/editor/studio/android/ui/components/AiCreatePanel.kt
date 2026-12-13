package com.heaven.editor.studio.android.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AiCreatePanel(
    is3D: Boolean,
    state: AiCreateUiState,
    capabilities: DeviceCapabilities,
    onModeSelected: (AiReconstructionMode) -> Unit,
    onUpdateOptions: ((AiCreateOptions) -> AiCreateOptions) -> Unit,
    onAssignSlotImage: (String, Uri) -> Unit,
    onAddExtraAngles: (List<Uri>) -> Unit,
    onRemoveSlot: (String) -> Unit,
    onRotateSlot: (String) -> Unit,
    onFlipSlotH: (String) -> Unit,
    onUpdateExtraAzimuth: (String, Float) -> Unit,
    onGenerate: () -> Unit,
    onCancel: () -> Unit,
    onInsertPrimary: () -> Unit,
    onInsertCutoutPlusRelief2D: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val context = LocalContext.current
    var pendingSlotId by remember { mutableStateOf<String?>(null) }

    val singleImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val slotId = pendingSlotId
        pendingSlotId = null
        if (uri != null && slotId != null) {
            onAssignSlotImage(slotId, uri)
        }
    }

    val multiAnglePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(8)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onAddExtraAngles(uris)
        }
    }

    fun launchSlotPicker(slotId: String) {
        pendingSlotId = slotId
        singleImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val activeSlots = state.activeSlotsForCurrentMode()
    val opts = state.options

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("ai_create_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Honest Offline Header + Hardware Tier Pill
        Surface(
            color = sc.panelElevated,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, null, tint = sc.textPrimary, modifier = Modifier.size(14.dp))
                        Text(
                            text = "Offline CV Engine",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = sc.textPrimary
                        )
                    }
                    Surface(
                        color = sc.buttonHoverFill,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.hairlineBorder)
                    ) {
                        Text(
                            text = capabilities.tier.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = sc.textPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = if (is3D) {
                        "100% offline silhouette + multi-view voxel reconstruction into 3D scene."
                    } else {
                        "100% offline foreground cutout & shaded relief synthesis onto 2D layer."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.textSecondary
                )
            }
        }

        // Mode Tabs (Quick / Multi-View / Advanced)
        StudioSectionLabel("Reconstruction Mode")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AiReconstructionMode.entries.forEach { mode ->
                StudioSegmentedTab(
                    label = mode.label,
                    selected = opts.mode == mode,
                    onClick = { onModeSelected(mode) },
                    modifier = Modifier.weight(1f).testTag("ai_mode_${mode.name.lowercase()}")
                )
            }
        }
        Text(opts.mode.subtitle, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)

        HorizontalDivider(color = sc.hairlineBorder)

        // Reference Views
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioSectionLabel("References (${activeSlots.size})")
            if (opts.mode != AiReconstructionMode.QUICK) {
                StudioActionButton(
                    label = "+ Angles",
                    icon = Icons.Outlined.AddPhotoAlternate,
                    onClick = {
                        multiAnglePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    testTag = "ai_add_extra_angles"
                )
            }
        }

        if (opts.mode == AiReconstructionMode.QUICK) {
            ReferenceSlotCard(
                slot = state.primarySlot,
                onPick = { launchSlotPicker(state.primarySlot.id) },
                onRotate = { onRotateSlot(state.primarySlot.id) },
                onFlipH = { onFlipSlotH(state.primarySlot.id) },
                onRemove = { onRemoveSlot(state.primarySlot.id) }
            )
        } else {
            val primarySlots = listOf(state.frontSlot, state.backSlot, state.leftSlot, state.rightSlot)
            primarySlots.forEach { slot ->
                ReferenceSlotCard(
                    slot = slot,
                    onPick = { launchSlotPicker(slot.id) },
                    onRotate = { onRotateSlot(slot.id) },
                    onFlipH = { onFlipSlotH(slot.id) },
                    onRemove = { onRemoveSlot(slot.id) }
                )
            }
            Text("Optional Top / Bottom", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            listOf(state.topSlot, state.bottomSlot).forEach { slot ->
                ReferenceSlotCard(
                    slot = slot,
                    onPick = { launchSlotPicker(slot.id) },
                    onRotate = { onRotateSlot(slot.id) },
                    onFlipH = { onFlipSlotH(slot.id) },
                    onRemove = { onRemoveSlot(slot.id) }
                )
            }
            if (state.extraSlots.isNotEmpty()) {
                Text("Extra Angles (${state.extraSlots.size})", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                state.extraSlots.forEach { extra ->
                    ReferenceSlotCard(
                        slot = extra,
                        onPick = { launchSlotPicker(extra.id) },
                        onRotate = { onRotateSlot(extra.id) },
                        onFlipH = { onFlipSlotH(extra.id) },
                        onRemove = { onRemoveSlot(extra.id) },
                        onAzimuthChange = { az -> onUpdateExtraAzimuth(extra.id, az) }
                    )
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Orientation, Alignment & Symmetry Options
        StudioSectionLabel("Alignment & Symmetry")

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab(
                label = "Auto Orient",
                selected = opts.autoOrientation,
                onClick = { onUpdateOptions { it.copy(autoOrientation = !it.autoOrientation) } },
                modifier = Modifier.weight(1f).testTag("ai_opt_auto_orient")
            )
            StudioSegmentedTab(
                label = "3D Symmetry",
                selected = opts.autoSymmetry,
                onClick = { onUpdateOptions { it.copy(autoSymmetry = !it.autoSymmetry) } },
                modifier = Modifier.weight(1f).testTag("ai_opt_auto_symmetry")
            )
        }

        if (opts.autoSymmetry) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Axis:", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                SymmetryAxis3D.entries.forEach { axis ->
                    StudioSegmentedTab(
                        label = axis.label,
                        selected = opts.centerAxis == axis,
                        onClick = { onUpdateOptions { it.copy(centerAxis = axis) } },
                        modifier = Modifier.weight(1f).testTag("ai_axis_${axis.name.lowercase()}")
                    )
                }
            }
            StudioSegmentedTab(
                label = if (opts.preserveAsymmetricDetails) "Preserve Asymmetric: On" else "Preserve Asymmetric: Off",
                selected = opts.preserveAsymmetricDetails,
                onClick = { onUpdateOptions { it.copy(preserveAsymmetricDetails = !it.preserveAsymmetricDetails) } },
                modifier = Modifier.fillMaxWidth().testTag("ai_opt_preserve_asym")
            )
        }

        if (is3D) {
            StudioSegmentedTab(
                label = if (opts.generateMaterialTint) "Auto Material Tint: On" else "Auto Material Tint: Off",
                selected = opts.generateMaterialTint,
                onClick = { onUpdateOptions { it.copy(generateMaterialTint = !it.generateMaterialTint) } },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Reconstruction Quality & Advanced Solver Controls
        if (opts.mode == AiReconstructionMode.MULTI_VIEW || opts.mode == AiReconstructionMode.ADVANCED) {
            StudioSectionLabel("Quality Tier")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ReconstructionQuality.entries.forEach { q ->
                    StudioSegmentedTab(
                        label = q.label,
                        selected = opts.quality == q,
                        onClick = { onUpdateOptions { it.copy(quality = q) } },
                        modifier = Modifier.weight(1f).testTag("ai_quality_${q.name.lowercase()}")
                    )
                }
            }
        }

        if (opts.mode == AiReconstructionMode.ADVANCED || opts.mode == AiReconstructionMode.QUICK) {
            StudioSliderRow(
                label = "Depth Thickness",
                valueText = String.format(Locale.US, "%.2fx", opts.depthThickness),
                value = opts.depthThickness,
                valueRange = 0.25f..1.35f,
                onValueChange = { v -> onUpdateOptions { it.copy(depthThickness = v.coerceIn(0.25f, 1.35f)) } }
            )
        }

        if (opts.mode == AiReconstructionMode.ADVANCED) {
            val maxAllowedGrid = when (capabilities.tier) {
                com.heaven.editor.studio.android.domain.model.DevicePerformanceTier.LOW -> 28
                com.heaven.editor.studio.android.domain.model.DevicePerformanceTier.MID -> 36
                com.heaven.editor.studio.android.domain.model.DevicePerformanceTier.HIGH -> 48
            }
            val currentGrid = (opts.gridResolutionOverride ?: opts.quality.baseGridResolution).coerceIn(20, maxAllowedGrid)
            StudioSliderRow(
                label = "Voxel Grid (cap ${maxAllowedGrid}³)",
                valueText = "${currentGrid}³",
                value = currentGrid.toFloat(),
                valueRange = 20f..maxAllowedGrid.toFloat(),
                onValueChange = { v -> onUpdateOptions { it.copy(gridResolutionOverride = v.roundToInt().coerceIn(20, maxAllowedGrid)) } }
            )
            StudioSliderRow(
                label = "Surface Smoothing",
                valueText = "${opts.smoothingIterations} passes",
                value = opts.smoothingIterations.toFloat(),
                valueRange = 0f..4f,
                onValueChange = { v -> onUpdateOptions { it.copy(smoothingIterations = v.roundToInt().coerceIn(0, 4)) } }
            )
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Generate / Cancel Actions
        if (state.isGenerating) {
            Surface(
                color = sc.panelElevated,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(state.stage.label, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = sc.activeFill,
                        trackColor = sc.cardBg
                    )
                    Text(state.stageMessage, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    StudioActionButton(
                        label = "Cancel",
                        icon = Icons.Outlined.Close,
                        onClick = onCancel,
                        tone = BadgeTone.ERROR,
                        testTag = "ai_cancel_button",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            StudioPrimaryButton(
                label = if (state.preview != null) "Regenerate Asset" else "Generate Offline Asset",
                icon = Icons.Outlined.AutoAwesome,
                onClick = onGenerate,
                enabled = activeSlots.isNotEmpty(),
                testTag = "ai_generate_button",
                modifier = Modifier.fillMaxWidth()
            )
            if (activeSlots.isEmpty()) {
                Text(
                    text = "Select at least 1 reference photo above to run reconstruction.",
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.textSecondary
                )
            }
        }

        state.errorMessage?.let { err ->
            Surface(
                color = sc.danger.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.danger.copy(alpha = 0.55f))
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.danger,
                    modifier = Modifier.fillMaxWidth().padding(8.dp)
                )
            }
        }

        // Alignment Preview & Insert Result Card
        state.preview?.let { preview ->
            Surface(
                color = sc.panelElevated,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier.testTag("ai_preview_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Preview & Diagnostics", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.success)
                        Text("${preview.processingMs}ms", style = StudioMonoTextStyle, color = sc.textSecondary)
                    }

                    preview.customMesh?.let { mesh ->
                        Text(
                            text = "${mesh.vertexCount} verts • ${mesh.triangleCount} tris • ${preview.effectiveGridResolution}³ grid",
                            style = StudioMonoTextStyle,
                            color = sc.textPrimary
                        )
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "Bounds: %.2f × %.2f × %.2f m",
                            preview.widthMeters, preview.heightMeters, preview.depthMeters
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary
                    )

                    val align = preview.alignmentPreview
                    if (align.coverageSummary.isNotBlank()) {
                        Text(align.coverageSummary, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                    val symPct = (align.symmetryScore * 100f).roundToInt()
                    Text(
                        text = "Symmetry score: $symPct%${if (align.asymmetricPreserved) " (Asym preserved)" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.info
                    )

                    if (align.viewDiagnostics.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            align.viewDiagnostics.take(6).forEach { diag ->
                                Text(
                                    text = "${diag.roleLabel}: ${diag.note} (${(diag.foregroundCoverage * 100f).roundToInt()}% fg)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sc.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    preview.warnings.forEach { warn ->
                        Surface(
                            color = sc.warning.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, sc.warning.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = warn,
                                style = MaterialTheme.typography.labelSmall,
                                color = sc.warning,
                                modifier = Modifier.fillMaxWidth().padding(6.dp)
                            )
                        }
                    }

                    StudioPrimaryButton(
                        label = if (is3D) "Insert to 3D Scene" else "Insert Cutout to Layer",
                        icon = Icons.Outlined.Add,
                        onClick = onInsertPrimary,
                        testTag = "ai_insert_button",
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!is3D && onInsertCutoutPlusRelief2D != null && preview.reliefAssetPath != null) {
                        StudioActionButton(
                            label = "Insert Cutout + Shaded Relief",
                            onClick = onInsertCutoutPlusRelief2D,
                            testTag = "ai_insert_relief_button",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferenceSlotCard(
    slot: ReferenceImageSlot,
    onPick: () -> Unit,
    onRotate: () -> Unit,
    onFlipH: () -> Unit,
    onRemove: () -> Unit,
    onAzimuthChange: ((Float) -> Unit)? = null
) {
    val sc = LocalStudioColors.current
    val context = LocalContext.current
    var thumbBitmap by remember(slot.uriString, slot.manualRotateDeg, slot.manualFlipH) {
        mutableStateOf<ImageBitmap?>(null)
    }

    LaunchedEffect(slot.uriString, slot.manualRotateDeg, slot.manualFlipH) {
        if (slot.uriString.isBlank()) {
            thumbBitmap = null
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            decodeThumbnailBitmap(context, Uri.parse(slot.uriString), 96)
        }
        thumbBitmap = decoded
    }

    Surface(
        color = sc.panelElevated,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (slot.hasImage) sc.strongBorder else sc.hairlineBorder),
        modifier = Modifier.fillMaxWidth().testTag("ai_slot_${slot.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(sc.cardBg)
                        .border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp))
                        .clickable(onClick = onPick),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = thumbBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "${slot.role.label} reference thumbnail",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Outlined.AddPhotoAlternate,
                            contentDescription = "Pick ${slot.role.label} photo",
                            tint = sc.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (slot.role == ReferenceViewRole.EXTRA_ANGLE) {
                            "Angle ${slot.azimuthDeg.roundToInt()}°"
                        } else {
                            slot.role.label
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = sc.textPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = if (slot.hasImage) {
                            val flags = buildList {
                                if (slot.manualRotateDeg != 0) add("${slot.manualRotateDeg}°")
                                if (slot.manualFlipH) add("Flip")
                            }.joinToString(" ")
                            if (flags.isNotBlank()) "${slot.displayName} ($flags)" else slot.displayName
                        } else {
                            "Tap to pick photo"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (slot.hasImage) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SmallSlotChipButton("Replace", Icons.Outlined.PhotoLibrary, onPick)
                    SmallSlotChipButton("90°", Icons.AutoMirrored.Outlined.RotateRight, onRotate)
                    SmallSlotChipButton("Flip", Icons.Outlined.Flip, onFlipH, active = slot.manualFlipH)
                    SmallSlotChipButton("Clear", Icons.Outlined.Close, onRemove)
                }
                if (onAzimuthChange != null && slot.role == ReferenceViewRole.EXTRA_ANGLE) {
                    Slider(
                        value = slot.azimuthDeg.coerceIn(-180f, 180f),
                        onValueChange = onAzimuthChange,
                        valueRange = -180f..180f,
                        colors = SliderDefaults.colors(
                            thumbColor = sc.activeFill,
                            activeTrackColor = sc.activeFill,
                            inactiveTrackColor = sc.buttonIdleBorder
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallSlotChipButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    active: Boolean = false
) {
    val sc = LocalStudioColors.current
    Surface(
        onClick = onClick,
        color = if (active) sc.activeFill else sc.buttonIdleFill,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (active) sc.activeFill else sc.buttonIdleBorder),
        modifier = Modifier.defaultMinSize(minHeight = 30.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, null, tint = if (active) sc.onActiveFill else sc.textPrimary, modifier = Modifier.size(13.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) sc.onActiveFill else sc.textPrimary
            )
        }
    }
}

private fun decodeThumbnailBitmap(context: android.content.Context, uri: Uri, maxDimPx: Int): ImageBitmap? {
    return runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxDimPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var decoded: Bitmap? = null
        try {
            decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            decoded.asImageBitmap()
        } catch (_: Throwable) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }.getOrNull()
}
