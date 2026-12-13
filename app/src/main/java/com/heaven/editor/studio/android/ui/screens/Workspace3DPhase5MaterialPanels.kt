package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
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
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.ui.components.StudioActionButton
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale

@Composable
internal fun LeftMaterialStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var selectedCategory by remember { mutableStateOf(MaterialPresetCategory.METALS) }
    var autoAssignTex by remember { mutableStateOf(true) }
    var renameTargetId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var replaceSourceId by remember { mutableStateOf<String?>(null) }

    val activeMat = remember(scene.materials, ui3D.activeNodeGraphMaterialId, primarySelected?.materialId) {
        viewModel.resolvePhase5ActiveMaterial(scene)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_material_studio"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("SCENE MATERIALS (${scene.materials.size})")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPrimaryButton(
                label = "New Mat",
                icon = Icons.Outlined.Add,
                onClick = { viewModel.createMaterialAndAssign() },
                testTag = "mat_studio_new_btn",
                modifier = Modifier.weight(1f)
            )
            StudioActionButton(
                label = "Nodes",
                icon = Icons.Outlined.Hub,
                onClick = { activeMat?.let { viewModel.openShaderNodeEditor(it.id) } ?: viewModel.openShaderNodeEditor(null) },
                testTag = "mat_studio_nodes_btn",
                modifier = Modifier.weight(1f)
            )
        }

        if (scene.materials.isNotEmpty()) {
            scene.materials.forEach { mat ->
                val isActive = mat.id == activeMat?.id
                val assignedCount = scene.objects.count { mat.id in it.allAssignedMaterialIds() }
                Surface(
                    color = if (isActive) sc.buttonHoverFill else sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (isActive) sc.strongBorder else sc.hairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            viewModel.assignMaterialToSelectedObjects(mat.id)
                        }
                        .testTag("mat_slot_card_${mat.id}")
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color(mat.baseColorArgb))
                                    .border(1.dp, sc.strongBorder.copy(alpha = 0.7f), CircleShape)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mat.name, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${mat.workflow.label.take(5)} • M ${String.format(Locale.US, "%.1f", mat.metallic)} R ${String.format(Locale.US, "%.1f", mat.roughness)} • $assignedCount obj",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sc.textSecondary,
                                    maxLines = 1
                                )
                            }
                            IconButton(onClick = { viewModel.duplicateMaterial(mat.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate Material", modifier = Modifier.size(15.dp), tint = sc.buttonIdleLabel)
                            }
                            IconButton(
                                onClick = {
                                    renameTargetId = if (renameTargetId == mat.id) null else mat.id
                                    renameDraft = mat.name
                                },
                                modifier = Modifier.size(28.dp).clip(CircleShape)
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Rename Material", modifier = Modifier.size(15.dp), tint = sc.buttonIdleLabel)
                            }
                            IconButton(onClick = { viewModel.deleteMaterial(mat.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Material", modifier = Modifier.size(15.dp), tint = sc.danger)
                            }
                        }

                        if (renameTargetId == mat.id) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedTextField(
                                    value = renameDraft,
                                    onValueChange = { renameDraft = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.labelSmall.copy(color = sc.textPrimary),
                                    modifier = Modifier.weight(1f)
                                )
                                OpStepButton("Save", "mat_rename_confirm") {
                                    viewModel.renameMaterial(mat.id, renameDraft)
                                    renameTargetId = null
                                }
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OpStepButton("Assign Obj", "mat_assign_obj_${mat.id}") {
                                viewModel.assignMaterialToSelectedObjects(mat.id)
                            }
                            if (ui3D.selectedFaces.isNotEmpty()) {
                                OpStepButton("Assign Faces (${ui3D.selectedFaces.size})", "mat_assign_faces_${mat.id}") {
                                    viewModel.assignMaterialToSelectedFaces(mat.id)
                                }
                            }
                            OpStepButton("Save Lib", "mat_save_lib_${mat.id}") {
                                viewModel.saveMaterialToUserLibrary(mat.id)
                            }
                        }
                    }
                }
            }
        }

        if (primarySelected != null && primarySelected.allAssignedMaterialIds().isNotEmpty()) {
            StudioSectionLabel("OBJECT MATERIAL SLOTS (${primarySelected.allAssignedMaterialIds().size})")
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                primarySelected.allAssignedMaterialIds().forEachIndexed { idx, mid ->
                    val slotMat = scene.materials.firstOrNull { it.id == mid }
                    Surface(
                        color = sc.cardBg,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.hairlineBorder)
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("#$idx ${slotMat?.name ?: mid}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Unassign Slot",
                                tint = sc.danger,
                                modifier = Modifier.size(14.dp).clip(CircleShape).clickable { viewModel.removeMaterialAssignmentFromSelected(mid) }
                            )
                        }
                    }
                }
            }
            if (scene.materials.size >= 2 && activeMat != null) {
                val candidates = scene.materials.filter { it.id != activeMat.id }
                val effectiveSource = candidates.firstOrNull { it.id == replaceSourceId } ?: candidates.firstOrNull()
                if (effectiveSource != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (candidates.size > 1) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Source:", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                candidates.forEach { cand ->
                                    StudioSegmentedTab(
                                        label = cand.name,
                                        selected = cand.id == effectiveSource.id,
                                        onClick = { replaceSourceId = cand.id },
                                        modifier = Modifier.testTag("mat_replace_src_${cand.id}")
                                    )
                                }
                            }
                        }
                        OpStepButton("Replace '${effectiveSource.name}' -> '${activeMat.name}'", "mat_replace_btn") {
                            viewModel.replaceMaterialOnObjects(effectiveSource.id, activeMat.id, selectedOnly = true)
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("PBR MATERIAL PRESETS (22)")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Auto-Match Textures", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Switch(checked = autoAssignTex, onCheckedChange = { autoAssignTex = it })
        }

        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MaterialPresetCategory.entries.filter { it != MaterialPresetCategory.CUSTOM }.forEach { cat ->
                StudioSegmentedTab(
                    label = cat.label,
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    modifier = Modifier.testTag("mat_preset_cat_${cat.name.lowercase()}")
                )
            }
        }

        val presets = remember(selectedCategory) {
            MaterialPresetsAndWorkflows.builtInPresets.filter { it.category == selectedCategory }
        }
        presets.forEach { preset ->
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { viewModel.createMaterialFromPreset(preset, autoAssignTextures = autoAssignTex) }
                    .testTag("mat_preset_${preset.id}")
            ) {
                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(preset.baseColorArgb))
                            .border(1.dp, sc.strongBorder.copy(alpha = 0.6f), CircleShape)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.name, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary, maxLines = 1)
                        Text(preset.description, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("Apply", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("OFFLINE MATERIAL LIBRARY (${ui3D.savedMaterialLibrary.size})")
        if (ui3D.savedMaterialLibrary.isEmpty()) {
            Text("Save customized materials to reuse across projects offline.", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        } else {
            ui3D.savedMaterialLibrary.forEach { tpl ->
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.fillMaxWidth().testTag("mat_lib_tpl_${tpl.id}")
                ) {
                    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(Color(tpl.material.baseColorArgb)))
                        Text(tpl.name, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        OpStepButton("Load", "mat_lib_load_${tpl.id}") { viewModel.applyUserLibraryTemplate(tpl) }
                        IconButton(onClick = { viewModel.deleteUserLibraryTemplate(tpl.id) }, modifier = Modifier.size(26.dp).clip(CircleShape)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Remove Template", modifier = Modifier.size(14.dp), tint = sc.danger)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Phase5SectionLabel(text: String) {
    StudioSectionLabel(text = text)
}
