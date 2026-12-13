package com.heaven.editor.studio.android.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.heaven.editor.studio.android.data.local.ExportFormatsCatalog
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.IoJobProgress
import com.heaven.editor.studio.android.io.IoJobState
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.ExportFlowUiState
import com.heaven.editor.studio.android.ui.viewmodel.ImportFlowUiState
import java.util.Locale

// S-04: Universal Local Import Flow (Single & Multi-file SAF + Batch + Dependencies + Diagnostics)
@Composable
fun ImportFlowDialog(
    state: ImportFlowUiState,
    ioJobs: List<IoJobProgress> = emptyList(),
    onCategoryChange: (ImportCategory) -> Unit,
    onFilePicked: (android.net.Uri) -> Unit,
    onFilesPicked: (List<android.net.Uri>) -> Unit = { list -> list.firstOrNull()?.let(onFilePicked) },
    onSelectBatchIndex: (Int) -> Unit = {},
    onCancelJob: (String) -> Unit = {},
    onReplaceToggle: (Boolean) -> Unit,
    onImportClick: () -> Unit,
    onOpenImported: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onFilesPicked(uris)
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(8)
    ) { uris ->
        if (uris.isNotEmpty()) onFilesPicked(uris)
    }

    var showLogSheet by remember { mutableStateOf(false) }

    StudioDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.FileOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Import Project / File", style = MaterialTheme.typography.titleLarge)
                        CapabilityBadge("Universal Offline Engine", isWarning = false)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { showLogSheet = !showLogSheet }, shape = CircleShape) {
                            Text(if (showLogSheet) "Hide Logs" else "I/O Logs")
                        }
                        StudioIconButton(Icons.Outlined.Close, "Close Import", "import_close_button", onDismiss)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = state.category == cat,
                            shape = CircleShape,
                            onClick = { onCategoryChange(cat) },
                            label = { Text(cat.label) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        )
                    }
                }

                if (state.batchOutcomes.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.batchOutcomes.forEachIndexed { idx, outcome ->
                            FilterChip(
                                selected = idx == state.activeOutcomeIndex,
                                shape = CircleShape,
                                onClick = { onSelectBatchIndex(idx) },
                                label = { Text("${outcome.candidate.fileName} (${outcome.uiState.name})") }
                            )
                        }
                    }
                }

                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        modifier = Modifier
                            .weight(1.1f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { pickerLauncher.launch(arrayOf("*/*")) },
                            enabled = !state.isInspecting && state.uiState != ImportUiState.IMPORTING,
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("import_browse_files_button")
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Browse Local Files")
                        }
                        if (state.category == ImportCategory.MODEL_OR_IMAGE) {
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                enabled = !state.isInspecting && state.uiState != ImportUiState.IMPORTING,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("import_photo_picker_button")
                            ) {
                                Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Pick Images (Photo Picker)")
                            }
                        }

                        if (state.isInspecting) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Detecting magic bytes & validating dependencies…", style = MaterialTheme.typography.bodyMedium)
                            }
                        } else when (state.uiState) {
                            ImportUiState.NO_FILE_SELECTED -> {
                                Text(
                                    if (state.category == ImportCategory.PROJECT_FILE) {
                                        "Select a .hstudio, .json, or .zip bundle to restore projects, meshes, layers, and scenes."
                                    } else {
                                        "Select single or multiple files: 3D (GLB, GLTF, FBX, OBJ+MTL, STL, PLY, DAE, 3DS, USD/USDA/USDZ, VRM, 3MF, AMF, X3D), 2D (PNG, JPG, WebP, BMP, TIFF, GIF, SVG, ICO, EXR, HDR, PSD, AI), Video/Audio, or ZIP."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            ImportUiState.IMPORTING -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Text("Importing verified assets into HEAVEN EDITOR STUDIO…", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            ImportUiState.COMPLETED -> {
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary)
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            if (state.batchImportedCount > 1) "${state.batchImportedCount} Assets Imported Locally" else "Project Imported Locally",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        Text("'${state.candidate?.fileName}' verified and saved to local project storage.", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            else -> {
                                state.candidate?.let { cand ->
                                    DetailRow("Filename", cand.fileName)
                                    DetailRow("Detected Format", state.detectedFormatLabel.ifBlank { cand.extension.uppercase() })
                                    if (state.detectedCategoryLabel.isNotBlank()) DetailRow("Category", state.detectedCategoryLabel)
                                    DetailRow("File Size", cand.fileSizeBytes?.let { String.format(Locale.US, "%.1f KB", it / 1024f) } ?: "Unknown")
                                }
                                if (state.metadataDetails.isNotEmpty()) {
                                    HorizontalDivider()
                                    state.metadataDetails.forEach { (k, v) -> DetailRow(k, v) }
                                }
                                if (state.compatibilitySummary.isNotEmpty()) {
                                    Text(state.compatibilitySummary, style = MaterialTheme.typography.bodySmall)
                                }
                                if (state.missingDependencies.isNotEmpty()) {
                                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(6.dp)) {
                                        Text(
                                            "Missing companion file(s): ${state.missingDependencies.joinToString()}. Tip: multi-select the model together with its .mtl/.bin/texture files or import a ZIP.",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                }
                                state.warnings.forEach { warn ->
                                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(6.dp)) {
                                        Text(warn, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                                    }
                                }
                                if (state.conflictProjectId != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(selected = !state.replaceExisting, shape = CircleShape, onClick = { onReplaceToggle(false) }, label = { Text("Keep Both") })
                                        FilterChip(selected = state.replaceExisting, shape = CircleShape, onClick = { onReplaceToggle(true) }, label = { Text("Replace Existing") })
                                    }
                                }
                                state.errorMessage?.let { err ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                                    ) {
                                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
                                    }
                                }
                            }
                        }

                        if (showLogSheet && state.ioLogsSummary.isNotBlank()) {
                            HorizontalDivider()
                            Text(state.ioLogsSummary, style = StudioMonoTextStyle)
                        }

                        IoJobStrip(ioJobs = ioJobs, onCancel = onCancelJob)
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Format Compatibility Reference", style = MaterialTheme.typography.titleSmall)
                        FormatRefBlock("Native Projects", ".hstudio, .json (HEAVEN EDITOR STUDIO archives)")
                        FormatRefBlock("Full 3D Meshes / Scenes", "GLB, GLTF, FBX (ASCII full / Bin mesh+UVs), OBJ (+MTL), STL, PLY, DAE, 3DS, USDA, USDZ, VRM, 3MF, AMF, X3D, BVH (Mocap Skeleton & Clips)")
                        FormatRefBlock("Partial / CAD / Binary Inspection", "USDC, STEP (.step/.stp), IGES (.iges/.igs), BLEND (header + metadata/proxy)")
                        FormatRefBlock("Full 2D Images & Vectors", "PNG, JPG/JPEG, WebP, BMP, TIFF, GIF (animated frames), SVG (editable vectors), ICO, EXR, HDR, PSD (layers), AI (PDF preview)")
                        FormatRefBlock("Media & Archives", "MP4, WebM, WAV, MP3, OGG metadata/poster; JSON, XML, TXT; Safe ZIP extraction (zip-slip guarded)")
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onDismiss, shape = CircleShape, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text(if (state.uiState == ImportUiState.COMPLETED) "Close" else "Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    if (state.uiState == ImportUiState.COMPLETED && state.importedProjectId != null) {
                        Button(
                            onClick = { onOpenImported(state.importedProjectId) },
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("import_open_project_button")
                        ) {
                            Text("Open Imported Project")
                        }
                    } else {
                        val readyCount = state.batchOutcomes.count {
                            it.uiState == ImportUiState.READY || it.uiState == ImportUiState.COMPATIBILITY_WARNING
                        }
                        Button(
                            onClick = onImportClick,
                            enabled = !state.isInspecting && (state.uiState == ImportUiState.READY || state.uiState == ImportUiState.COMPATIBILITY_WARNING || readyCount > 0),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("import_execute_button")
                        ) {
                            Text(if (readyCount > 1) "Import ($readyCount)" else "Import")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatRefBlock(title: String, formats: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(formats, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// S-13: Universal Export & Package Output Dialog
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(
    state: ExportFlowUiState,
    ioJobs: List<IoJobProgress> = emptyList(),
    onUpdate: ((ExportFlowUiState) -> ExportFlowUiState) -> Unit,
    onCancelJob: (String) -> Unit = {},
    onSavePreset: () -> Unit,
    onExportNativeUri: (android.net.Uri) -> Unit,
    onDismiss: () -> Unit
) {
    val doc = state.sourceProject ?: return
    val fmt = state.selectedFormat
    val producesZipBundle = fmt.id == "img_seq" || fmt.id == "gltf" ||
        (fmt.id == "obj" && state.includeMaterials) ||
        (fmt.id in setOf("fbx", "dae", "3ds", "usda") && state.includeTextures && doc.state3D.textures.isNotEmpty())
    val suggestedExtension = if (producesZipBundle) "zip" else fmt.extension
    val suggestedMime = when {
        producesZipBundle -> "application/zip"
        fmt.id == "png" -> "image/png"
        fmt.id == "jpg" -> "image/jpeg"
        fmt.id == "svg" -> "image/svg+xml"
        else -> "application/octet-stream"
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(suggestedMime)
    ) { uri ->
        if (uri != null) onExportNativeUri(uri)
    }

    var selectedCat by remember(fmt.category) { mutableStateOf(fmt.category) }

    StudioDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.9f),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.IosShare, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Export — ${doc.metadata.name}", style = MaterialTheme.typography.titleLarge)
                        CapabilityBadge(if (fmt.isImplementedNow) "Local Export Ready" else "Encoder Planned", isWarning = !fmt.isImplementedNow)
                    }
                    StudioIconButton(Icons.Outlined.Close, "Close Export", "export_close_button", onDismiss)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCat == cat,
                            shape = CircleShape,
                            onClick = {
                                selectedCat = cat
                                val firstInCat = ExportFormatsCatalog.allFormats.firstOrNull { it.category == cat }
                                if (firstInCat != null) onUpdate { it.copy(selectedFormat = firstInCat) }
                            },
                            label = { Text(cat.label) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        )
                    }
                }

                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .testTag("export_formats_list"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(ExportFormatsCatalog.allFormats.filter { it.category == selectedCat }, key = { it.id }) { spec ->
                            val isSel = spec.id == fmt.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                        CircleShape
                                    )
                                    .border(
                                        1.dp,
                                        if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        CircleShape
                                    )
                                    .testTag("export_format_${spec.id}")
                                    .clickable { onUpdate { it.copy(selectedFormat = spec) } }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(spec.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(6.dp))
                                CapabilityBadge(if (spec.isImplementedNow) "Ready" else "Planned", isWarning = !spec.isImplementedNow)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1.3f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Content Scope", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            listOf(ExportContentScope.FULL_PROJECT, ExportContentScope.CURRENT_SCENE, ExportContentScope.SELECTED_OBJECTS).forEach { scope ->
                                FilterChip(
                                    selected = state.contentScope == scope,
                                    shape = CircleShape,
                                    onClick = { onUpdate { it.copy(contentScope = scope) } },
                                    label = { Text(scope.label) }
                                )
                            }
                        }

                        if (fmt.category == ExportCategory.IMAGE_2D || fmt.id in setOf("gif_anim", "img_seq")) {
                            Text("2D Output Options", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                FilterChip(selected = state.transparentBackground, shape = CircleShape, onClick = { onUpdate { it.copy(transparentBackground = !it.transparentBackground) } }, label = { Text("Transparent BG") })
                                FilterChip(selected = state.activeLayerOnly, shape = CircleShape, onClick = { onUpdate { it.copy(activeLayerOnly = !it.activeLayerOnly) } }, label = { Text("Active Layer") })
                                if (fmt.id != "gif_anim" && fmt.id != "img_seq") {
                                    FilterChip(selected = state.activeFrameOnly, shape = CircleShape, onClick = { onUpdate { it.copy(activeFrameOnly = !it.activeFrameOnly) } }, label = { Text("Active Frame") })
                                }
                            }
                            Text("Scale: ${state.imageResolutionScale}% • Quality: ${state.compressionLevel}%", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = state.imageResolutionScale.toFloat(),
                                onValueChange = { v -> onUpdate { it.copy(imageResolutionScale = v.toInt().coerceIn(25, 200)) } },
                                valueRange = 25f..200f
                            )
                        } else {
                            Text("Include Options (Gated by ${fmt.extension.uppercase()} Capabilities)", style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = state.includeMaterials && fmt.supportsMaterials,
                                    enabled = fmt.supportsMaterials,
                                    shape = CircleShape,
                                    onClick = { onUpdate { it.copy(includeMaterials = !it.includeMaterials) } },
                                    label = { Text("Materials") },
                                    modifier = Modifier.testTag("export_include_materials_chip")
                                )
                                FilterChip(
                                    selected = state.includeTextures && fmt.supportsTextures,
                                    enabled = fmt.supportsTextures,
                                    shape = CircleShape,
                                    onClick = { onUpdate { it.copy(includeTextures = !it.includeTextures) } },
                                    label = { Text("Textures") },
                                    modifier = Modifier.testTag("export_include_textures_chip")
                                )
                                FilterChip(
                                    selected = state.includeRigging && fmt.supportsRigging,
                                    enabled = fmt.supportsRigging,
                                    shape = CircleShape,
                                    onClick = { onUpdate { it.copy(includeRigging = !it.includeRigging) } },
                                    label = { Text("Rigging") },
                                    modifier = Modifier.testTag("export_include_rigging_chip")
                                )
                                FilterChip(
                                    selected = state.includeAnimation && fmt.supportsAnimation,
                                    enabled = fmt.supportsAnimation,
                                    shape = CircleShape,
                                    onClick = { onUpdate { it.copy(includeAnimation = !it.includeAnimation) } },
                                    label = { Text("Animation") },
                                    modifier = Modifier.testTag("export_include_animation_chip")
                                )
                            }
                            if (fmt.supportsAxisScale || fmt.supportsGeometry) {
                                Text("Geometry & Coordinate Options", style = MaterialTheme.typography.titleSmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = state.triangulate, shape = CircleShape, onClick = { onUpdate { it.copy(triangulate = !it.triangulate) } }, label = { Text("Triangulate") })
                                    FilterChip(selected = state.applyModifiers, shape = CircleShape, onClick = { onUpdate { it.copy(applyModifiers = !it.applyModifiers) } }, label = { Text("Apply Modifiers") })
                                    if (fmt.id in setOf("stl", "ply")) {
                                        FilterChip(selected = state.binaryVariant, shape = CircleShape, onClick = { onUpdate { it.copy(binaryVariant = !it.binaryVariant) } }, label = { Text(if (state.binaryVariant) "Binary" else "ASCII") })
                                    }
                                }
                                if (fmt.supportsAxisScale) {
                                    Text("Axis Conversion", style = MaterialTheme.typography.labelSmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Y-Up / Right-Handed", "Z-Up / Blender-Style", "Y-Up / Left-Handed").forEachIndexed { axIdx, ax ->
                                            FilterChip(
                                                selected = state.axisConversion == ax,
                                                shape = CircleShape,
                                                onClick = { onUpdate { it.copy(axisConversion = ax) } },
                                                label = { Text(ax) },
                                                modifier = Modifier.testTag("export_axis_$axIdx")
                                            )
                                        }
                                    }
                                    Text("Scale Factor", style = MaterialTheme.typography.labelSmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                        listOf(0.01f, 0.1f, 1.0f, 10.0f).forEach { sf ->
                                            FilterChip(
                                                selected = kotlin.math.abs(state.scaleFactor - sf) < 1e-4f,
                                                shape = CircleShape,
                                                onClick = { onUpdate { it.copy(scaleFactor = sf) } },
                                                label = { Text("${sf}x") }
                                            )
                                        }
                                    }
                                }
                                if (fmt.supportsGeometry && fmt.id != "bvh" && fmt.isImplementedNow) {
                                    Text("Polygon Reduction (LOD): ${state.polygonReductionPct}%", style = MaterialTheme.typography.labelSmall)
                                    Slider(
                                        value = state.polygonReductionPct.toFloat(),
                                        onValueChange = { v -> onUpdate { it.copy(polygonReductionPct = ((v / 5f).toInt() * 5).coerceIn(0, 80)) } },
                                        valueRange = 0f..80f,
                                        modifier = Modifier.testTag("export_poly_reduction_slider")
                                    )
                                }
                            }
                        }

                        HorizontalDivider()
                        Text("Compatibility & Output Details", style = MaterialTheme.typography.titleSmall)
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(fmt.compatibilityNote, style = MaterialTheme.typography.bodySmall)
                                if (producesZipBundle) {
                                    Text("Companion files (e.g. .mtl, .bin, or PNG frames) are automatically packaged into a ZIP archive.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (doc.metadata.type.is3D && doc.state3D.objects.isEmpty()) {
                                    Text("Note: 3D scene has 0 objects (will emit default fallback geometry).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (doc.metadata.type.is3D) {
                                    val rigFormatId = when (fmt.id) {
                                        "glb", "gltf_anim" -> com.heaven.editor.studio.android.io.FileFormatId.GLB
                                        "gltf" -> com.heaven.editor.studio.android.io.FileFormatId.GLTF
                                        "vrm" -> com.heaven.editor.studio.android.io.FileFormatId.VRM
                                        "fbx", "fbx_anim" -> com.heaven.editor.studio.android.io.FileFormatId.FBX
                                        "dae" -> com.heaven.editor.studio.android.io.FileFormatId.DAE
                                        "usda" -> com.heaven.editor.studio.android.io.FileFormatId.USDA
                                        "usdz" -> com.heaven.editor.studio.android.io.FileFormatId.USDZ
                                        "obj" -> com.heaven.editor.studio.android.io.FileFormatId.OBJ
                                        "stl" -> com.heaven.editor.studio.android.io.FileFormatId.STL
                                        "ply" -> com.heaven.editor.studio.android.io.FileFormatId.PLY
                                        "3ds" -> com.heaven.editor.studio.android.io.FileFormatId.FMT_3DS
                                        "x3d" -> com.heaven.editor.studio.android.io.FileFormatId.X3D
                                        "amf" -> com.heaven.editor.studio.android.io.FileFormatId.AMF
                                        "3mf" -> com.heaven.editor.studio.android.io.FileFormatId.FMT_3MF
                                        "bvh" -> com.heaven.editor.studio.android.io.FileFormatId.BVH
                                        "hstudio", "json" -> com.heaven.editor.studio.android.io.FileFormatId.HSTUDIO
                                        else -> null
                                    }
                                    val hasRig = doc.state3D.objects.any { it.kind == ObjectKind3D.ARMATURE || it.rigBinding != null }
                                    if (hasRig && rigFormatId != null) {
                                        val rigReport = remember(rigFormatId, doc.state3D.objects) {
                                            com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine.inspectRigExportCompatibility(rigFormatId, doc.state3D)
                                        }
                                        HorizontalDivider()
                                        Text(
                                            text = if (rigReport.supportsSkeleton && rigReport.supportsSkinWeights) {
                                                "Rigging Export: Skeleton + Skin Weights Preserved (${rigReport.formatLabel})"
                                            } else {
                                                "Rigging Warning: ${rigReport.formatLabel} is a static mesh format"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (rigReport.supportsSkeleton) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                                        )
                                        rigReport.warnings.forEach { warn ->
                                            Text("• $warn", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                        }
                                        if (rigReport.preservedFeatures.isNotEmpty()) {
                                            Text("Preserved: ${rigReport.preservedFeatures.joinToString()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    val hasAnimOrMorphs = doc.state3D.animationClips.any { it.tracks.isNotEmpty() || it.layers.any { l -> l.tracks.isNotEmpty() } } ||
                                        doc.state3D.keyframes.isNotEmpty() ||
                                        doc.state3D.objects.any { it.shapeKeys.isNotEmpty() }
                                    if (hasAnimOrMorphs && rigFormatId != null && state.includeAnimation) {
                                        val animReport = remember(rigFormatId, doc.state3D.animationClips, doc.state3D.objects) {
                                            com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine.inspectAnimationExportCompatibility(rigFormatId, doc.state3D)
                                        }
                                        HorizontalDivider()
                                        Text(
                                            text = "Animation Export: ${animReport.clipCountExported} Clip(s), ${animReport.trackCountExported} Track(s) (${animReport.formatLabel})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (animReport.supportsClips) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                                        )
                                        if (animReport.preservedFeatures.isNotEmpty()) {
                                            Text("Preserved: ${animReport.preservedFeatures.joinToString()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (animReport.lostOrSampledFeatures.isNotEmpty()) {
                                            Text("Sampled / Omitted: ${animReport.lostOrSampledFeatures.joinToString()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                        }
                                        animReport.warnings.forEach { w ->
                                            Text("• $w", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }

                        state.statusMessage?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        state.lastBundleSummary?.let { bMsg ->
                            Text(bMsg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IoJobStrip(ioJobs = ioJobs, onCancel = onCancelJob)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onSavePreset, shape = CircleShape, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Save Preset")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss, shape = CircleShape, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text("Cancel")
                        }
                        Button(
                            enabled = !state.isExporting,
                            onClick = {
                                if (fmt.isImplementedNow) {
                                    createDocLauncher.launch("${doc.metadata.name}.$suggestedExtension")
                                } else {
                                    onUpdate {
                                        it.copy(statusMessage = "${fmt.label} exporter is planned for a future phase. Select any Ready format above for real local export now.")
                                    }
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("export_confirm_button")
                        ) {
                            Text(if (state.isExporting) "Exporting…" else if (fmt.isImplementedNow) "Export ${suggestedExtension.uppercase()}" else "Preview Export Plan")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IoJobStrip(ioJobs: List<IoJobProgress>, onCancel: (String) -> Unit) {
    val active = ioJobs.takeLast(2)
    if (active.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        active.forEach { job ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${job.label} — ${job.message}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (job.state == IoJobState.RUNNING) {
                            LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                    if (job.state == IoJobState.RUNNING || job.state == IoJobState.QUEUED) {
                        TextButton(onClick = { onCancel(job.jobId) }, shape = CircleShape) { Text("Cancel") }
                    }
                }
            }
        }
    }
}
