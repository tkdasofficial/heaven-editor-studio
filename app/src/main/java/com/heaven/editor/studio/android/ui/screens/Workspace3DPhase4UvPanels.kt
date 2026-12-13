package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.uv.TexelDensityManager
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import com.heaven.editor.studio.android.engine3d.uv.UVSelectionSystem
import com.heaven.editor.studio.android.ui.components.BadgeTone
import com.heaven.editor.studio.android.ui.components.StudioInfoCard
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.components.StudioSliderRow
import com.heaven.editor.studio.android.ui.components.StudioStatusPill
import com.heaven.editor.studio.android.ui.components.StudioToggleRow
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUvController
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Phase 4: Professional UV Mapping, Unwrapping & Editing Studio Panels.
 * Matches HEAVEN STUDIO's theme-aware panel design language.
 */

@Composable
internal fun LeftUvUnwrapStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeObj = remember(scene.objects, ui3D.selectedObjectIds) {
        Workspace3DUvController.resolveTargetMeshObject(scene, ui3D)
    }
    var selectedPresetCat by remember { mutableStateOf(UvSpecializedCategory.CHARACTER) }
    var renameMapId by remember { mutableStateOf<String?>(null) }
    var renameBuffer by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_uv_unwrap_studio"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // UV Mode single ON / OFF Toggle
        StudioOnOffToggle(
            label = "UV Editing Mode",
            checked = ui3D.mode == Mode3D.UV_EDIT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.UV_EDIT else Mode3D.OBJECT) },
            testTag = "uv_mode_toggle"
        )

        // Editor Layout Mode (Split / Full UV / Full 3D)
        UvSectionLabel("UV VIEWPORT LAYOUT")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvEditorLayoutMode.entries.forEach { lm ->
                StudioSegmentedTab(
                    label = when (lm) {
                        UvEditorLayoutMode.SPLIT -> "Split"
                        UvEditorLayoutMode.UV_ONLY -> "Full UV"
                        UvEditorLayoutMode.VIEWPORT_ONLY -> "Full 3D"
                    },
                    selected = ui3D.uvEditorLayoutMode == lm,
                    onClick = { viewModel.setUvEditorLayoutMode(lm) },
                    modifier = Modifier.weight(1f).testTag("uv_layout_mode_${lm.name.lowercase()}")
                )
            }
        }

        // Workflow Toggle: Automatic vs Manual
        UvSectionLabel("WORKFLOW MODE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvWorkflowMode.entries.forEach { wf ->
                StudioSegmentedTab(
                    label = wf.label,
                    selected = ui3D.uvWorkflowMode == wf,
                    onClick = { viewModel.setUvWorkflowMode(wf) },
                    modifier = Modifier.weight(1f).testTag("uv_workflow_${wf.name.lowercase()}")
                )
            }
        }

        if (activeObj == null) {
            UvInfoCard("No 3D mesh selected. Create or select a mesh object to generate and edit UV maps.")
            return@Column
        }

        val uvData = activeObj.uvData
        val maps = uvData?.maps.orEmpty()
        val activeMap = uvData?.activeMap

        if (uvData?.needsReunwrapWarning == true) {
            Surface(
                color = sc.warning.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, sc.warning)
            ) {
                Text(
                    text = uvData.invalidationReason.ifBlank { "Mesh topology changed — consider re-unwrapping." },
                    color = sc.textPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(6.dp)
                )
            }
        }

        // Active UV Job Progress Banner
        if (ui3D.uvJobActive) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, sc.info)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(ui3D.uvJobMessage.ifBlank { "Processing UVs…" }, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                        UvCompactBtn("Cancel", "uv_job_cancel_btn") { viewModel.cancelActiveUvJob() }
                    }
                    LinearProgressIndicator(
                        progress = { ui3D.uvJobProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = sc.info
                    )
                }
            }
        }

        // Pending Preview Banner
        val preview = ui3D.pendingUvPreview
        if (preview != null) {
            Surface(
                color = sc.info.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.info),
                modifier = Modifier.testTag("uv_preview_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Preview: ${preview.label}", color = sc.textPrimary, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                    Text(
                        "${preview.islandCount} islands · ${String.format(Locale.US, "%.1f", preview.coveragePercent)}% cov · ${String.format(Locale.US, "%.2f", preview.averageStretch)}x stretch",
                        color = sc.textSecondary,
                        style = StudioMonoTextStyle
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UvCompactBtn("Discard", "uv_panel_preview_discard_btn", Modifier.weight(1f)) { viewModel.discardUvPreview() }
                        UvPrimaryBtn("Apply Preview", "uv_panel_preview_apply_btn", Modifier.weight(1f), accent = sc.success) { viewModel.confirmUvPreview() }
                    }
                }
            }
        }

        // Multiple UV Maps CRUD
        HorizontalDivider(color = sc.hairlineBorder)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            UvSectionLabel("UV MAPS (${maps.size}) · ${activeObj.name}")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                UvCompactBtn("+ Map", "uv_add_map_btn") { viewModel.createUvMap() }
                UvCompactBtn("+ LM", "uv_add_lightmap_btn") { viewModel.createUvMap(name = "LightmapUV", purpose = UvMapPurpose.LIGHTMAP, resolution = 512) }
            }
        }
        maps.forEach { m ->
            val isAct = m.id == activeMap?.id
            Surface(
                color = if (isAct) sc.buttonHoverFill else sc.cardBg,
                shape = CircleShape,
                border = BorderStroke(1.dp, if (isAct) sc.activeFill else sc.hairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .clickable { viewModel.setActiveUvMap(m.id) }
                    .testTag("uv_map_row_${m.channelIndex}")
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${m.name} [UV${m.channelIndex}]",
                                color = sc.textPrimary,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (isAct) FontWeight.SemiBold else FontWeight.Normal),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${m.purpose.label} · ${m.islands.size} isl · ${m.textureWidth}px",
                                color = sc.textSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            IconButton(
                                onClick = { viewModel.toggleUvMapVisibility(m.id) },
                                modifier = Modifier.size(28.dp).clip(CircleShape).testTag("uv_map_vis_${m.channelIndex}")
                            ) {
                                Icon(
                                    if (m.isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                    contentDescription = "Toggle UV map visibility",
                                    tint = if (m.isVisible) sc.textPrimary else sc.textMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            IconButton(
                                onClick = { renameMapId = m.id; renameBuffer = m.name },
                                modifier = Modifier.size(28.dp).clip(CircleShape).testTag("uv_map_rename_${m.channelIndex}")
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename UV map", tint = sc.textSecondary, modifier = Modifier.size(14.dp))
                            }
                            IconButton(
                                onClick = { viewModel.duplicateUvMap(m.id) },
                                modifier = Modifier.size(28.dp).clip(CircleShape).testTag("uv_map_dup_${m.channelIndex}")
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate UV map", tint = sc.textSecondary, modifier = Modifier.size(14.dp))
                            }
                            if (maps.size > 1) {
                                IconButton(
                                    onClick = { viewModel.deleteUvMap(m.id) },
                                    modifier = Modifier.size(28.dp).clip(CircleShape).testTag("uv_map_del_${m.channelIndex}")
                                ) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete UV map", tint = sc.danger, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                    if (renameMapId == m.id) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = renameBuffer,
                                onValueChange = { renameBuffer = it },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("uv_map_rename_input"),
                                textStyle = MaterialTheme.typography.labelSmall.copy(color = sc.textPrimary)
                            )
                            UvCompactBtn("OK", "uv_map_rename_save_btn") {
                                viewModel.renameUvMap(m.id, renameBuffer)
                                renameMapId = null
                            }
                        }
                    }
                }
            }
        }

        // Unwrapping Methods
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel(if (ui3D.uvWorkflowMode == UvWorkflowMode.AUTOMATIC) "AUTOMATIC UNWRAP METHOD" else "MANUAL / SEAM UNWRAP METHOD")
        UvUnwrapMethod.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { method ->
                    StudioSegmentedTab(
                        label = method.shortLabel,
                        selected = ui3D.uvUnwrapMethod == method,
                        onClick = { viewModel.setUvUnwrapMethod(method) },
                        modifier = Modifier.weight(1f).testTag("uv_method_${method.name.lowercase()}")
                    )
                }
            }
        }
        Text(ui3D.uvUnwrapMethod.description, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)

        // Preview-before-Apply switch
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Preview before applying", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
            Switch(
                checked = ui3D.uvPreviewBeforeApply,
                onCheckedChange = { viewModel.setUvPreviewBeforeApply(it) },
                modifier = Modifier.testTag("uv_preview_toggle")
            )
        }

        // Primary Unwrap Action Buttons
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            UvPrimaryBtn(
                label = if (ui3D.uvPreviewBeforeApply) "Preview Unwrap" else "Unwrap Mesh",
                tag = "uv_run_unwrap_btn",
                modifier = Modifier.weight(1f)
            ) { viewModel.runUvUnwrap(selectedFacesOnly = false) }
            UvCompactBtn(
                label = "Sel. Faces",
                tag = "uv_unwrap_selected_btn"
            ) { viewModel.runUvUnwrap(selectedFacesOnly = true) }
        }

        // Method-specific parameter controls
        if (ui3D.uvUnwrapMethod == UvUnwrapMethod.SMART_UV_PROJECT ||
            ui3D.uvUnwrapMethod == UvUnwrapMethod.LSCM ||
            ui3D.uvUnwrapMethod == UvUnwrapMethod.ANGLE_BASED ||
            ui3D.uvUnwrapMethod == UvUnwrapMethod.CONFORMAL
        ) {
            val s = ui3D.smartUvSettings
            UvSliderRow("Angle Threshold", "${s.angleThresholdDeg.roundToInt()}°", s.angleThresholdDeg, 15f..89f, "uv_smart_angle_slider") { v ->
                viewModel.updateSmartUvSettings { it.copy(angleThresholdDeg = v) }
            }
            UvSliderRow("Island Margin", String.format(Locale.US, "%.3f", s.islandMargin), s.islandMargin, 0f..0.08f, "uv_smart_margin_slider") { v ->
                viewModel.updateSmartUvSettings { it.copy(islandMargin = v) }
            }
            UvSliderRow("Seam Sensitivity", "${(s.seamSensitivity * 100).roundToInt()}%", s.seamSensitivity, 0f..1f, "uv_smart_sens_slider") { v ->
                viewModel.updateSmartUvSettings { it.copy(seamSensitivity = v) }
            }
            UvSliderRow("Stretch Tolerance", "${(s.stretchingTolerance * 100).roundToInt()}%", s.stretchingTolerance, 0.05f..1.5f, "uv_smart_stretch_slider") { v ->
                viewModel.updateSmartUvSettings { it.copy(stretchingTolerance = v) }
            }
            UvSliderRow("Island Separation", "${String.format(Locale.US, "%.2f", s.islandSeparation)}x", s.islandSeparation, 0.5f..2.5f, "uv_smart_sep_slider") { v ->
                viewModel.updateSmartUvSettings { it.copy(islandSeparation = v) }
            }
        } else {
            val p = ui3D.uvProjectionSettings
            UvSectionLabel("PROJECTION ORIENTATION")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(UvProjectionAxis.AUTO, UvProjectionAxis.X, UvProjectionAxis.Y, UvProjectionAxis.Z).forEach { ax ->
                    StudioSegmentedTab(
                        label = ax.name,
                        selected = p.axis == ax,
                        onClick = { viewModel.updateUvProjectionSettings { it.copy(axis = ax) } },
                        modifier = Modifier.weight(1f).testTag("uv_proj_axis_${ax.name.lowercase()}")
                    )
                }
            }
            UvSliderRow("Rotation", "${p.rotationDeg.roundToInt()}°", p.rotationDeg, -180f..180f, "uv_proj_rot_slider") { v ->
                viewModel.updateUvProjectionSettings { it.copy(rotationDeg = v) }
            }
            UvSliderRow("Scale U", String.format(Locale.US, "%.2f", p.scaleU), p.scaleU, 0.1f..4f, "uv_proj_su_slider") { v ->
                viewModel.updateUvProjectionSettings { it.copy(scaleU = v) }
            }
            UvSliderRow("Scale V", String.format(Locale.US, "%.2f", p.scaleV), p.scaleV, 0.1f..4f, "uv_proj_sv_slider") { v ->
                viewModel.updateUvProjectionSettings { it.copy(scaleV = v) }
            }
            if (ui3D.uvUnwrapMethod == UvUnwrapMethod.CUSTOM_DIRECTION) {
                UvSliderRow("Dir X", String.format(Locale.US, "%.2f", p.customDirX), p.customDirX, -1f..1f, "uv_proj_dx") { v ->
                    viewModel.updateUvProjectionSettings { it.copy(customDirX = v, axis = UvProjectionAxis.CUSTOM) }
                }
                UvSliderRow("Dir Y", String.format(Locale.US, "%.2f", p.customDirY), p.customDirY, -1f..1f, "uv_proj_dy") { v ->
                    viewModel.updateUvProjectionSettings { it.copy(customDirY = v, axis = UvProjectionAxis.CUSTOM) }
                }
                UvSliderRow("Dir Z", String.format(Locale.US, "%.2f", p.customDirZ), p.customDirZ, -1f..1f, "uv_proj_dz") { v ->
                    viewModel.updateUvProjectionSettings { it.copy(customDirZ = v, axis = UvProjectionAxis.CUSTOM) }
                }
            }
        }

        // Specialized Workflows (26 Presets)
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("SPECIALIZED UV PRESETS")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            UvSpecializedCategory.entries.forEach { cat ->
                StudioSegmentedTab(
                    label = when (cat) {
                        UvSpecializedCategory.CHARACTER -> "Char"
                        UvSpecializedCategory.VEHICLE -> "Veh"
                        UvSpecializedCategory.ENVIRONMENT -> "Env"
                        UvSpecializedCategory.GAME_ASSET -> "Game"
                    },
                    selected = selectedPresetCat == cat,
                    onClick = { selectedPresetCat = cat },
                    modifier = Modifier.weight(1f).testTag("uv_preset_cat_${cat.name.lowercase()}")
                )
            }
        }
        UvSpecializedPreset.entries.filter { it.category == selectedPresetCat }.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { preset ->
                    UvCompactBtn(
                        label = preset.label,
                        tag = "uv_preset_${preset.name.lowercase()}",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.applyUvSpecializedPreset(preset) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun LeftUvSeamsIslandsPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeObj = remember(scene.objects, ui3D.selectedObjectIds) {
        Workspace3DUvController.resolveTargetMeshObject(scene, ui3D)
    }
    var renameIslId by remember { mutableStateOf<String?>(null) }
    var renameIslBuf by remember { mutableStateOf("") }
    var groupNameBuf by remember { mutableStateOf("Group A") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_uv_seams_islands"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "UV Editing Mode",
            checked = ui3D.mode == Mode3D.UV_EDIT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.UV_EDIT else Mode3D.OBJECT) },
            testTag = "uv_mode_toggle"
        )
        if (activeObj == null) {
            UvInfoCard("Select a 3D mesh to mark seams and edit UV islands.")
            return@Column
        }
        val uvData = activeObj.uvData
        val activeMap = uvData?.activeMap
        val seamCount = uvData?.seamEdges?.size ?: 0

        // 3D Seam Tools
        UvSectionLabel("3D UV SEAMS ($seamCount marked)")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Mark Seam", "uv_mark_seam_btn", Modifier.weight(1f)) { viewModel.markSelectedEdgesAsSeams() }
            UvCompactBtn("Clear Seam", "uv_clear_seam_btn", Modifier.weight(1f)) { viewModel.clearSelectedEdgeSeams() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Select Seams", "uv_select_seams_btn", Modifier.weight(1f)) { viewModel.selectAllUvSeamsIn3D() }
            UvCompactBtn("Seam Loop", "uv_select_seam_loop_btn", Modifier.weight(1f)) { viewModel.selectUvSeamLoopsIn3D() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvPrimaryBtn("Auto Seams", "uv_auto_seams_btn", Modifier.weight(1f)) { viewModel.autoSuggestUvSeams() }
            UvCompactBtn("Clear All", "uv_clear_all_seams_btn", Modifier.weight(1f)) { viewModel.clearAllUvSeams() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Unwrap LSCM", "uv_manual_lscm_btn", Modifier.weight(1f)) {
                viewModel.runUvUnwrap(UvUnwrapMethod.LSCM, selectedFacesOnly = false, asPreview = false)
            }
            UvCompactBtn("Unwrap ABF", "uv_manual_abf_btn", Modifier.weight(1f)) {
                viewModel.runUvUnwrap(UvUnwrapMethod.ANGLE_BASED, selectedFacesOnly = false, asPreview = false)
            }
        }

        // Smart UV Selection
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("UV SMART SELECTION")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("All", "uv_sel_all_btn", Modifier.weight(1f)) { viewModel.selectAllUvs() }
            UvCompactBtn("None", "uv_sel_none_btn", Modifier.weight(1f)) { viewModel.clearUvSelection() }
            UvCompactBtn("Invert", "uv_sel_invert_btn", Modifier.weight(1f)) { viewModel.invertUvSelection() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Linked", "uv_sel_linked_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("linked") }
            UvCompactBtn("Overlap", "uv_sel_overlap_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("overlapping") }
            UvCompactBtn("Pinned", "uv_sel_pinned_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("pinned") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Distorted", "uv_sel_distorted_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("distorted") }
            UvCompactBtn("Bounds", "uv_sel_bounds_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("boundaries") }
            UvCompactBtn("Out 0..1", "uv_sel_oob_btn", Modifier.weight(1f)) { viewModel.selectUvSmart("oob") }
        }

        // Pinning, Relax, Optimize, Mirror, Flip, Straighten
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("MANUAL EDIT & OPTIMIZE")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Pin", "uv_pin_btn", Modifier.weight(1f)) { viewModel.pinOrUnpinSelectedUvs(true) }
            UvCompactBtn("Unpin", "uv_unpin_btn", Modifier.weight(1f)) { viewModel.pinOrUnpinSelectedUvs(false) }
            UvCompactBtn("Relax", "uv_relax_btn", Modifier.weight(1f)) { viewModel.relaxSelectedUvs() }
            UvCompactBtn("Optimize", "uv_optimize_btn", Modifier.weight(1f)) { viewModel.optimizeSelectedUvs() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Mirror H", "uv_mirror_h_btn", Modifier.weight(1f)) { viewModel.mirrorSelectedUvs(true) }
            UvCompactBtn("Mirror V", "uv_mirror_v_btn", Modifier.weight(1f)) { viewModel.mirrorSelectedUvs(false) }
            UvCompactBtn("Flip Isl", "uv_flip_isl_btn", Modifier.weight(1f)) { viewModel.flipSelectedUvIslands(true) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Straight Edge", "uv_straight_edge_btn", Modifier.weight(1f)) { viewModel.straightenSelectedUvs(false) }
            UvCompactBtn("Straight Bound", "uv_straight_bound_btn", Modifier.weight(1f)) { viewModel.straightenSelectedUvs(true) }
        }

        // Symmetry Tools
        HorizontalDivider(color = sc.hairlineBorder)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            UvSectionLabel("SYMMETRY (${ui3D.uvSymmetryAxis.name})")
            Switch(
                checked = ui3D.uvSymmetryEnabled,
                onCheckedChange = { viewModel.setUvSymmetry(it) },
                modifier = Modifier.testTag("uv_sym_toggle")
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvSymmetryAxis.entries.forEach { ax ->
                StudioSegmentedTab(
                    label = ax.name,
                    selected = ui3D.uvSymmetryAxis == ax,
                    onClick = { viewModel.setUvSymmetry(ui3D.uvSymmetryEnabled, ax) },
                    modifier = Modifier.weight(1f).testTag("uv_sym_axis_${ax.name.lowercase()}")
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Match L/R", "uv_sym_match_btn", Modifier.weight(1f)) { viewModel.applySymmetryMatchUvs(overlapMirrored = false) }
            UvCompactBtn("Mirror Stack", "uv_sym_stack_btn", Modifier.weight(1f)) { viewModel.applySymmetryMatchUvs(overlapMirrored = true) }
        }

        // Island Operations
        HorizontalDivider(color = sc.hairlineBorder)
        val islands = activeMap?.islands.orEmpty()
        UvSectionLabel("UV ISLANDS (${islands.size})")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Split", "uv_isl_split_btn", Modifier.weight(1f)) { viewModel.splitSelectedUvIsland() }
            UvCompactBtn("Merge", "uv_isl_merge_btn", Modifier.weight(1f)) { viewModel.mergeSelectedUvIslands() }
            UvCompactBtn("Detach", "uv_isl_dup_btn", Modifier.weight(1f)) { viewModel.duplicateSelectedUvIsland() }
            UvCompactBtn("Del UV", "uv_isl_del_btn", Modifier.weight(1f)) { viewModel.deleteSelectedFaceUvs() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = groupNameBuf,
                onValueChange = { groupNameBuf = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.labelSmall.copy(color = sc.textPrimary),
                label = { Text("Group", style = MaterialTheme.typography.labelSmall) }
            )
            UvCompactBtn("Assign", "uv_isl_group_btn") { viewModel.groupSelectedUvIslands(groupNameBuf) }
            UvCompactBtn("1001", "uv_isl_udim_1001") { viewModel.moveSelectedUvIslandsToUdim(1001) }
            UvCompactBtn("1002", "uv_isl_udim_1002") { viewModel.moveSelectedUvIslandsToUdim(1002) }
        }

        islands.take(40).forEach { isl ->
            val isSel = isl.id in ui3D.uvSelection.selectedIslandIds
            val isMirrorIntent = activeMap?.intentionalOverlapIslandIds?.contains(isl.id) == true
            Surface(
                color = if (isSel) sc.buttonHoverFill else sc.cardBg,
                shape = CircleShape,
                border = BorderStroke(1.dp, if (isSel) sc.warning else sc.hairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .clickable { viewModel.selectUvIslandById(isl.id, additive = false) }
                    .testTag("uv_island_row_${isl.id}")
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${isl.name}${if (isMirrorIntent) " [Mir]" else ""}",
                                color = sc.textPrimary, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), maxLines = 1
                            )
                            Text(
                                "${isl.groupName} · ${isl.faceIndices.size}f · ${isl.texelDensity.roundToInt()} px/m · ${isl.udimTile}",
                                color = sc.textSecondary, style = StudioMonoTextStyle
                            )
                        }
                        IconButton(
                            onClick = { renameIslId = isl.id; renameIslBuf = isl.name },
                            modifier = Modifier.size(28.dp).clip(CircleShape)
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Rename island", tint = sc.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                    if (renameIslId == isl.id) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = renameIslBuf,
                                onValueChange = { renameIslBuf = it },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                textStyle = MaterialTheme.typography.labelSmall.copy(color = sc.textPrimary)
                            )
                            UvCompactBtn("OK", "uv_isl_rename_ok") {
                                viewModel.renameUvIsland(isl.id, renameIslBuf)
                                renameIslId = null
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LeftUvPackDensityPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeObj = remember(scene.objects, ui3D.selectedObjectIds) {
        Workspace3DUvController.resolveTargetMeshObject(scene, ui3D)
    }
    val pack = ui3D.uvPackingSettings
    var targetTd by remember(activeObj?.id, activeObj?.uvData?.targetTexelDensity) {
        mutableFloatStateOf(activeObj?.uvData?.targetTexelDensity ?: 512f)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_uv_pack_density"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "UV Editing Mode",
            checked = ui3D.mode == Mode3D.UV_EDIT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.UV_EDIT else Mode3D.OBJECT) },
            testTag = "uv_mode_toggle"
        )
        if (activeObj == null) {
            UvInfoCard("Select a 3D mesh to pack UV islands and manage texel density.")
            return@Column
        }

        val tdSummary = remember(activeObj.id, activeObj.uvData?.activeMap?.revision, ui3D.uvRevision) {
            val map = activeObj.uvData?.activeMap ?: return@remember null
            TexelDensityManager.calculateSummary(EditableMesh.fromSceneObject(activeObj), map)
        }

        UvSectionLabel("AUTOMATIC UV PACKING")
        // Texture Resolution
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(256, 512, 1024, 2048, 4096).forEach { res ->
                StudioSegmentedTab(
                    label = if (res >= 1024) "${res / 1024}K" else "$res",
                    selected = pack.textureResolution == res,
                    onClick = {
                        viewModel.updateUvPackingSettings { it.copy(textureResolution = res) }
                        viewModel.setActiveUvMapResolution(res)
                    },
                    modifier = Modifier.weight(1f).testTag("uv_pack_res_$res")
                )
            }
        }
        // Efficiency
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvPackingEfficiency.entries.forEach { eff ->
                StudioSegmentedTab(
                    label = eff.label,
                    selected = pack.efficiency == eff,
                    onClick = { viewModel.updateUvPackingSettings { it.copy(efficiency = eff) } },
                    modifier = Modifier.weight(1f).testTag("uv_pack_eff_${eff.name.lowercase()}")
                )
            }
        }

        UvSliderRow("Island Margin", String.format(Locale.US, "%.3f", pack.islandMargin), pack.islandMargin, 0f..0.08f, "uv_pack_margin_slider") { v ->
            viewModel.updateUvPackingSettings { it.copy(islandMargin = v) }
        }
        UvSliderRow("Pixel Padding", "${pack.pixelPadding} px", pack.pixelPadding.toFloat(), 0f..32f, "uv_pack_pad_slider") { v ->
            viewModel.updateUvPackingSettings { it.copy(pixelPadding = v.roundToInt()) }
        }

        UvToggleRow("Allow Island Rotation", pack.allowRotation, "uv_pack_rot_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(allowRotation = v) }
        }
        UvToggleRow("Allow Scaling to Fit", pack.allowScaling, "uv_pack_scale_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(allowScaling = v) }
        }
        UvToggleRow("Preserve Island Scale", pack.preserveIslandScale, "uv_pack_preserve_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(preserveIslandScale = v) }
        }
        UvToggleRow("Relative 3D Proportions", pack.preserveRelativeProportions, "uv_pack_rel_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(preserveRelativeProportions = v) }
        }
        UvToggleRow("Multi-Tile UDIM Overflow", pack.allowMultiTileOverflow, "uv_pack_udim_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(allowMultiTileOverflow = v) }
        }
        UvToggleRow("Pack Selected Islands Only", pack.packSelectedOnly, "uv_pack_sel_toggle") { v ->
            viewModel.updateUvPackingSettings { it.copy(packSelectedOnly = v) }
        }

        UvPrimaryBtn("Pack UV Islands", "uv_run_pack_btn", Modifier.fillMaxWidth()) {
            viewModel.packActiveUvIslands()
        }

        // Multi-Object Workflows
        HorizontalDivider(color = sc.hairlineBorder)
        val meshCount = scene.objects.count { it.kind == ObjectKind3D.MESH && it.isVisible }
        UvSectionLabel("MULTI-OBJECT UV ($meshCount visible meshes)")
        UvCompactBtn("Batch Unwrap Selected", "uv_batch_unwrap_btn", Modifier.fillMaxWidth()) {
            viewModel.batchUnwrapSelectedObjects()
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Shared Atlas Pack", "uv_shared_atlas_btn", Modifier.weight(1f)) {
                viewModel.packSharedAtlasAcrossSelectedObjects()
            }
            UvCompactBtn("Match Multi TD", "uv_match_multi_td_btn", Modifier.weight(1f)) {
                viewModel.matchTexelDensityAcrossSelectedObjects()
            }
        }

        // Manual Align & Distribute
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("ALIGN & DISTRIBUTE ISLANDS")
        UvAlignMode.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { mode ->
                    UvCompactBtn(mode.label.replace("Align ", "").replace("Distribute ", "Dist "), "uv_align_${mode.name.lowercase()}", Modifier.weight(1f)) {
                        viewModel.alignUvIslands(mode)
                    }
                }
            }
        }

        // Texel Density Manager
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("TEXEL DENSITY (px / meter)")
        if (tdSummary != null) {
            UvInfoCard(
                "Avg: ${tdSummary.averageDensity.roundToInt()} px/m · Min: ${tdSummary.minDensity.roundToInt()} · Max: ${tdSummary.maxDensity.roundToInt()}\n" +
                    "Ratio: ${String.format(Locale.US, "%.2f", tdSummary.varianceRatio)}x · Area UV: ${String.format(Locale.US, "%.1f", tdSummary.totalAreaUv * 100f)}%"
            )
        }
        UvSliderRow("Target Density", "${targetTd.roundToInt()} px/m", targetTd, 64f..2048f, "uv_td_target_slider") { targetTd = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Apply Target", "uv_td_apply_btn", Modifier.weight(1f)) {
                viewModel.applyTargetTexelDensity(targetTd, preserveRelative = false)
            }
            UvCompactBtn("Match Islands", "uv_td_match_btn", Modifier.weight(1f)) {
                viewModel.matchIslandTexelDensity()
            }
        }
    }
}

@Composable
internal fun LeftUvValidationPrepPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeObj = remember(scene.objects, ui3D.selectedObjectIds) {
        Workspace3DUvController.resolveTargetMeshObject(scene, ui3D)
    }
    var allowRemoveIntentional by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_uv_validation_prep"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "UV Editing Mode",
            checked = ui3D.mode == Mode3D.UV_EDIT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.UV_EDIT else Mode3D.OBJECT) },
            testTag = "uv_mode_toggle"
        )
        if (activeObj == null) {
            UvInfoCard("Select a 3D mesh to validate UVs and inspect distortion.")
            return@Column
        }

        // Diagnostic Overlay Picker
        UvSectionLabel("LIVE VISUALIZATION OVERLAY")
        UvOverlayMode.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { om ->
                    StudioSegmentedTab(
                        label = om.label,
                        selected = ui3D.uvOverlayMode == om,
                        onClick = { viewModel.setUvOverlayMode(om) },
                        modifier = Modifier.weight(1f).testTag("uv_overlay_chip_${om.name.lowercase()}")
                    )
                }
            }
        }

        // Validation Trigger + Auto-Fix
        HorizontalDivider(color = sc.hairlineBorder)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            UvPrimaryBtn("Validate UVs", "uv_run_validate_btn", Modifier.weight(1f)) { viewModel.runUvValidation() }
            UvCompactBtn("Safe Auto-Fix", "uv_run_autofix_btn", Modifier.weight(1f)) {
                viewModel.runUvAutoFix(allowRemoveIntentionalOverlaps = allowRemoveIntentional)
            }
        }
        UvToggleRow("Allow separating mirrored overlaps", allowRemoveIntentional, "uv_autofix_mirror_confirm") {
            allowRemoveIntentional = it
        }

        val report = ui3D.lastUvValidationReport?.takeIf { it.objectId == activeObj.id }
        if (report != null) {
            val scoreColor = when {
                report.score >= 85 -> sc.success
                report.score >= 60 -> sc.warning
                else -> sc.danger
            }
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, scoreColor),
                modifier = Modifier.fillMaxWidth().testTag("uv_validation_report_card")
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${report.mapName} Score", color = sc.textPrimary, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text("${report.score} / 100", color = scoreColor, style = StudioMonoTextStyle.copy(fontWeight = FontWeight.Bold))
                    }
                    Text(report.summary, color = sc.textSecondary, style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UvStatusPill("Bake", report.isBakeReady)
                        UvStatusPill("Lightmap", report.isLightmapReady)
                        UvStatusPill("Valid", report.isValid)
                    }
                    Text(
                        "Stretch: avg ${String.format(Locale.US, "%.2f", report.metrics.averageStretch)}x / max ${String.format(Locale.US, "%.2f", report.metrics.maxStretch)}x · " +
                            "Angle: ${(report.metrics.averageAngleDistortion * 100).roundToInt()}% · " +
                            "Cov: ${String.format(Locale.US, "%.1f", report.metrics.uvCoveragePercent)}%",
                        color = sc.textSecondary, style = StudioMonoTextStyle
                    )
                }
            }
            if (report.issues.isEmpty()) {
                UvInfoCard("No UV validation issues detected.")
            } else {
                report.issues.forEach { issue ->
                    val col = when (issue.severity) {
                        UvValidationSeverity.ERROR -> sc.danger
                        UvValidationSeverity.WARNING -> sc.warning
                        UvValidationSeverity.INFO -> sc.info
                    }
                    Surface(
                        color = sc.cardBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.8.dp, col.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.selectUvValidationIssue(issue) }
                            .testTag("uv_issue_${issue.id}")
                    ) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${issue.severity.label.uppercase(Locale.US)} · ${issue.title}", color = col, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
                            Text(issue.detail, color = sc.textSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // Phase 5 Material & Texture Compatibility Preparation Card (Boundary-Compliant)
        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("TEXTURE & BAKE PREP (PHASE 5 READY)")
        val prep = remember(activeObj.id, activeObj.uvData, ui3D.uvRevision) {
            val mesh = EditableMesh.fromSceneObject(activeObj)
            val data = UVMappingEngine.ensureUvData(mesh, activeObj.uvData)
            UVMappingEngine.bakePhase5PrepInfo(mesh, data)
        }
        Surface(
            color = sc.cardBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder),
            modifier = Modifier.fillMaxWidth().testTag("uv_phase5_prep_card")
        ) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Active Channel: ${prep.activeMapName} (UV${prep.activeChannelIndex})", color = sc.textPrimary, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium))
                Text("Lightmap Channel: ${prep.lightmapMapName ?: "Not created yet"}", color = sc.textSecondary, style = MaterialTheme.typography.labelSmall)
                Text("Target Texture: ${prep.textureWidth} × ${prep.textureHeight} · Margin ${prep.bakeMarginPx}px", color = sc.textSecondary, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    UvStatusPill("Paint", prep.readyForTexturePainting)
                    UvStatusPill("Normal Bake", prep.readyForNormalBaking)
                    UvStatusPill("LM Bake", prep.readyForLightmapBaking)
                }
            }
        }
        val curMargin = activeObj.uvData?.bakeMarginPx ?: 8
        UvSliderRow("Bake Padding Margin", "$curMargin px", curMargin.toFloat(), 0f..32f, "uv_bake_margin_slider") { v ->
            viewModel.updateUvBakePrepSettings(bakeMarginPx = v.roundToInt())
        }
        if (prep.lightmapMapName == null) {
            UvCompactBtn("Generate Separate Lightmap UV1", "uv_prep_gen_lm_btn", Modifier.fillMaxWidth()) {
                viewModel.applyUvSpecializedPreset(UvSpecializedPreset.GAME_LIGHTMAP)
            }
        }
    }
}

@Composable
internal fun RightUvPropertiesPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeObj = remember(scene.objects, ui3D.selectedObjectIds) {
        Workspace3DUvController.resolveTargetMeshObject(scene, ui3D)
    }
    var txU by remember { mutableStateOf("0.0") }
    var txV by remember { mutableStateOf("0.0") }
    var rotDeg by remember { mutableStateOf("0.0") }
    var scU by remember { mutableStateOf("1.0") }
    var scV by remember { mutableStateOf("1.0") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_right_uv_properties"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "UV Editing Mode",
            checked = ui3D.mode == Mode3D.UV_EDIT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.UV_EDIT else Mode3D.OBJECT) },
            testTag = "right_uv_mode_toggle"
        )
        if (activeObj == null) {
            UvInfoCard("Select a mesh object to inspect UV properties.")
            return@Column
        }
        val uvData = activeObj.uvData
        val activeMap = uvData?.activeMap
        val selVerts = remember(activeMap?.revision, ui3D.uvSelection) {
            activeMap?.let { UVSelectionSystem.resolveSelectedUvVertices(it, ui3D.uvSelection).size } ?: 0
        }

        UvSectionLabel("UV INSPECTOR · ${activeObj.name}")
        UvInfoCard(
            "Map: ${activeMap?.name ?: "None"} (UV${activeMap?.channelIndex ?: 0})\n" +
                "Islands: ${activeMap?.islands?.size ?: 0} · UV Verts: ${activeMap?.uvVertexCount ?: 0}\n" +
                "Seams: ${uvData?.seamEdges?.size ?: 0} · Pinned: ${activeMap?.pinnedUvVertices?.size ?: 0}\n" +
                "Selected: $selVerts UV verts (${ui3D.uvSelection.mode.label})"
        )

        UvToggleRow("Show 3D Seam Overlay", ui3D.showSeamsIn3D, "uv_prop_show_seams") {
            viewModel.setShowSeamsIn3D(it)
        }
        UvToggleRow("Snap to UV Grid", ui3D.uvSnapToGrid, "uv_prop_snap_grid") {
            viewModel.setUvSnapToGrid(it)
        }
        UvSliderRow("Grid Subdivisions", "${ui3D.uvGridSubdivisions}", ui3D.uvGridSubdivisions.toFloat(), 4f..32f, "uv_prop_grid_sub") {
            viewModel.setUvGridSubdivisions(it.roundToInt())
        }
        UvToggleRow("Snap to Pixels", ui3D.uvSnapToPixels, "uv_prop_snap_px") {
            viewModel.setUvSnapToPixels(it)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvCompactBtn("Snap Grid Now", "uv_snap_grid_now_btn", Modifier.weight(1f)) { viewModel.snapSelectedUvsNow(false) }
            UvCompactBtn("Snap Px Now", "uv_snap_px_now_btn", Modifier.weight(1f)) { viewModel.snapSelectedUvsNow(true) }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        UvSectionLabel("NUMERIC UV TRANSFORM")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvNumField("Move U", txU, Modifier.weight(1f), "uv_num_u") { txU = it }
            UvNumField("Move V", txV, Modifier.weight(1f), "uv_num_v") { txV = it }
        }
        UvNumField("Rotate (°)", rotDeg, Modifier.fillMaxWidth(), "uv_num_rot") { rotDeg = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UvNumField("Scale U", scU, Modifier.weight(1f), "uv_num_su") { scU = it }
            UvNumField("Scale V", scV, Modifier.weight(1f), "uv_num_sv") { scV = it }
        }
        UvPrimaryBtn("Apply Transform", "uv_num_apply_btn", Modifier.fillMaxWidth()) {
            viewModel.applyUvNumericTransform(
                UvNumericTransform(
                    translateU = txU.toFloatOrNull() ?: 0f,
                    translateV = txV.toFloatOrNull() ?: 0f,
                    rotationDeg = rotDeg.toFloatOrNull() ?: 0f,
                    scaleU = (scU.toFloatOrNull() ?: 1f).coerceIn(-10f, 10f),
                    scaleV = (scV.toFloatOrNull() ?: 1f).coerceIn(-10f, 10f)
                )
            )
        }
    }
}

// ==================== Reusable Compact Studio Helpers ====================

@Composable
private fun UvSectionLabel(text: String) {
    StudioSectionLabel(text)
}

@Composable
private fun UvInfoCard(text: String) {
    StudioInfoCard(text = text)
}

@Composable
private fun UvCompactBtn(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val sc = LocalStudioColors.current
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(sc.buttonIdleFill)
            .border(1.dp, sc.buttonIdleBorder, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = sc.buttonIdleLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun UvPrimaryBtn(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    accent: Color = LocalStudioColors.current.activeFill,
    onClick: () -> Unit
) {
    val sc = LocalStudioColors.current
    val content = if (accent == sc.activeFill) sc.onActiveFill else Color.White
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = content, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun UvSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    onValueChange: (Float) -> Unit
) {
    StudioSliderRow(
        label = label,
        valueText = valueLabel,
        value = value,
        valueRange = range,
        onValueChange = onValueChange,
        sliderTestTag = tag
    )
}

@Composable
private fun UvToggleRow(label: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    StudioToggleRow(
        label = label,
        checked = checked,
        onCheckedChange = onChange,
        testTag = tag
    )
}

@Composable
private fun UvStatusPill(label: String, ok: Boolean) {
    StudioStatusPill(
        label = "${if (ok) "✓" else "!"} $label",
        tone = if (ok) BadgeTone.SUCCESS else BadgeTone.WARNING
    )
}

@Composable
private fun UvNumField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tag: String,
    onChange: (String) -> Unit
) {
    val sc = LocalStudioColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        textStyle = StudioMonoTextStyle.copy(color = sc.textPrimary),
        modifier = modifier.testTag(tag)
    )
}
