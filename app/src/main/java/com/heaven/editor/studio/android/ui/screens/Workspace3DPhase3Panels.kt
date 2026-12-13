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
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun LeftSkeletonStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val armObj = remember(scene.objects, ui3D.selectedObjectIds) {
        viewModel.resolveTargetArmatureFromList(scene.objects)
    }
    val arm = armObj?.armatureData
    val activeBone = arm?.bones?.firstOrNull { it.id == arm.activeBoneId }

    var selectedProfile by remember(arm?.profile) { mutableStateOf(arm?.profile ?: SkeletonProfile.HUMAN) }
    var includeFingers by remember { mutableStateOf(true) }
    var includeFacial by remember { mutableStateOf(true) }
    var includeTwist by remember { mutableStateOf(true) }
    var generateIk by remember { mutableStateOf(true) }
    var previewBeforeConfirm by remember { mutableStateOf(false) }
    var templateNameInput by remember { mutableStateOf("Custom Hero Rig") }
    var editingTemplateId by remember { mutableStateOf<String?>(null) }
    var templateRenameDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (ui3D.rigJobActive) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.info),
                modifier = Modifier.fillMaxWidth().testTag("rig_job_progress_card")
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        ui3D.rigJobMessage.ifEmpty { "Processing Rig Operation..." },
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textPrimary
                    )
                    LinearProgressIndicator(
                        progress = { ui3D.rigJobProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { viewModel.cancelRigBackgroundJob() },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).testTag("cancel_rig_job_button")
                    ) {
                        Text("Cancel Operation")
                    }
                }
            }
        }

        // Skeleton Mode single ON / OFF Toggle
        StudioOnOffToggle(
            label = "Skeleton Mode",
            checked = ui3D.mode == Mode3D.SKELETON,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.SKELETON else Mode3D.OBJECT) },
            testTag = "skeleton_mode_toggle"
        )

        // Workflow Switch (Automatic vs Manual vs Hybrid) — seamless non-destructive switching
        StudioSectionLabel("Skeleton Workflow")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RigWorkflowMode.entries.forEach { wf ->
                StudioSegmentedTab(
                    label = when (wf) {
                        RigWorkflowMode.AUTOMATIC -> "Auto"
                        RigWorkflowMode.MANUAL -> "Manual"
                        RigWorkflowMode.HYBRID -> "Hybrid"
                    },
                    selected = ui3D.activeRigWorkflow == wf,
                    onClick = { viewModel.switchRigWorkflowMode(wf) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("skel_wf_${wf.name.lowercase()}")
                )
            }
        }

        // Sub-Mode Switch: Edit Skeleton vs Pose Test
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab(
                label = "Edit Bones",
                selected = ui3D.skeletonSubMode == "EDIT",
                onClick = {
                    viewModel.set3DMode(Mode3D.SKELETON)
                    viewModel.setSkeletonSubMode("EDIT")
                },
                modifier = Modifier.weight(1f).testTag("skel_sub_edit")
            )
            StudioSegmentedTab(
                label = "Pose Test",
                selected = ui3D.skeletonSubMode == "POSE",
                onClick = {
                    viewModel.set3DMode(Mode3D.SKELETON)
                    viewModel.setSkeletonSubMode("POSE")
                },
                modifier = Modifier.weight(1f).testTag("skel_sub_pose")
            )
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Pending Skeleton Preview Confirm / Discard Banner
        if (ui3D.pendingSkeletonPreviewArmId != null) {
            Surface(
                color = sc.buttonHoverFill,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().testTag("skeleton_preview_confirm_card")
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Skeleton Preview Ready — Inspect joints in the 3D Viewport",
                        style = MaterialTheme.typography.labelMedium,
                        color = sc.textPrimary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { viewModel.confirmPendingSkeletonPreview() },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("confirm_skeleton_preview_button")
                        ) {
                            Text("Confirm")
                        }
                        OutlinedButton(
                            onClick = { viewModel.discardPendingSkeletonPreview() },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp).testTag("discard_skeleton_preview_button")
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        // AUTOMATIC SKELETON GENERATOR SECTION
        if (ui3D.activeRigWorkflow != RigWorkflowMode.MANUAL) {
            StudioSectionLabel("Automatic Skeleton Generator")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SkeletonProfile.entries.filter { it != SkeletonProfile.CUSTOM }.forEach { prof ->
                    FilterChip(
                        selected = selectedProfile == prof,
                        onClick = { selectedProfile = prof },
                        shape = CircleShape,
                        label = { Text(prof.label) },
                        modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("skel_prof_${prof.name.lowercase()}")
                    )
                }
            }

            if (selectedProfile == SkeletonProfile.HUMAN || selectedProfile == SkeletonProfile.HUMANOID || selectedProfile == SkeletonProfile.STYLIZED) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StudioSegmentedTab("Fingers", includeFingers, { includeFingers = !includeFingers }, Modifier.weight(1f))
                    StudioSegmentedTab("Face", includeFacial, { includeFacial = !includeFacial }, Modifier.weight(1f))
                    StudioSegmentedTab("Twist", includeTwist, { includeTwist = !includeTwist }, Modifier.weight(1f))
                }
            }
            StudioOnOffToggle(
                label = "IK Rig Controls",
                checked = generateIk,
                onCheckedChange = { generateIk = it }
            )
            StudioOnOffToggle(
                label = "Preview Before Confirm",
                checked = previewBeforeConfirm,
                onCheckedChange = { previewBeforeConfirm = it },
                testTag = "skeleton_preview_toggle"
            )

            PanelActionButton3D(
                label = if (previewBeforeConfirm) "Preview ${selectedProfile.label} Skeleton"
                else if (arm == null) "Analyze & Auto-Generate Skeleton"
                else "Regenerate ${selectedProfile.label} Skeleton",
                icon = Icons.Outlined.AutoFixHigh,
                onClick = {
                    viewModel.generateAutomaticSkeleton(
                        profile = selectedProfile,
                        includeFingers = includeFingers,
                        includeFacial = includeFacial,
                        includeTwistBones = includeTwist,
                        generateIkControls = generateIk,
                        previewOnly = previewBeforeConfirm
                    )
                },
                modifier = Modifier.fillMaxWidth().testTag("auto_generate_skeleton_button")
            )

            val report = arm?.generationReport ?: ui3D.lastRigAnalysisReport
            if (report != null) {
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.fillMaxWidth().testTag("skeleton_generation_report_card")
                ) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TelemetryRow(
                            label = "Confidence (${report.profile.label})",
                            value = "${(report.confidence * 100f).roundToInt()}%",
                            valueColor = if (report.confidence >= 0.72f) sc.success else sc.warning
                        )
                        TelemetryRow(
                            label = "Symmetry",
                            value = "${(report.symmetryScore * 100f).roundToInt()}%",
                            valueColor = if (report.symmetryScore >= 0.7f) sc.success else sc.warning
                        )
                        if (report.detectedLandmarks.isNotEmpty()) {
                            Text(
                                "Landmarks: ${report.detectedLandmarks.joinToString()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = sc.textSecondary
                            )
                        }
                        report.warnings.forEach { warn ->
                            Text("• $warn", style = MaterialTheme.typography.labelSmall, color = sc.warning)
                        }
                        if (report.flaggedBoneIds.isNotEmpty()) {
                            Text(
                                "Flagged bones highlighted red (${report.flaggedBoneIds.size}) — adjust in viewport or edit bones below.",
                                style = MaterialTheme.typography.labelSmall,
                                color = sc.danger
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = sc.hairlineBorder)
        }

        // MANUAL BONE CREATION & EDITING TOOLS
        StudioSectionLabel("Manual Bone Tools")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("New Armature", Icons.Outlined.AccessibilityNew, { viewModel.createEmptyArmature() }, Modifier.weight(1f).testTag("create_empty_armature_button"))
            PanelActionButton3D("+ Bone", Icons.Outlined.Add, { viewModel.addManualBone() }, Modifier.weight(1f).testTag("add_manual_bone_button"))
        }
        if (arm != null) {
            StudioOnOffToggle(
                label = "Tap Viewport to Place Bone",
                checked = ui3D.tapToPlaceBoneMode,
                onCheckedChange = { on ->
                    if (on != ui3D.tapToPlaceBoneMode) viewModel.toggleTapToPlaceBoneMode()
                },
                testTag = "tap_place_bone_toggle"
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PanelActionButton3D("Extrude", Icons.Outlined.UnfoldMore, { viewModel.extrudeActiveBone() }, Modifier.weight(1f).testTag("extrude_bone_button"))
                PanelActionButton3D("Subdivide", Icons.AutoMirrored.Outlined.CallSplit, { viewModel.subdivideActiveBone(2) }, Modifier.weight(1f).testTag("subdivide_bone_button"))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PanelActionButton3D("Mirror X", Icons.Outlined.Flip, { viewModel.mirrorSelectedBonesX() }, Modifier.weight(1f).testTag("mirror_bone_button"))
                PanelActionButton3D("Connect", Icons.Outlined.Link, { viewModel.connectOrDisconnectActiveBone() }, Modifier.weight(1f).testTag("connect_bone_button"))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PanelActionButton3D("Duplicate", Icons.Outlined.ContentCopy, { viewModel.duplicateSelectedBones() }, Modifier.weight(1f).testTag("duplicate_bone_button"))
                PanelActionButton3D("Delete", Icons.Outlined.DeleteOutline, { viewModel.deleteSelectedBones() }, Modifier.weight(1f).testTag("delete_bone_button"))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Select Chain", false, { viewModel.selectBoneChain() }, Modifier.weight(1f).testTag("select_bone_chain_button"))
                StudioSegmentedTab("Clear Parent", false, { viewModel.reparentActiveBone(null) }, Modifier.weight(1f).testTag("clear_bone_parent_button"))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Align X", false, { viewModel.alignActiveBoneToAxis(AxisConstraint3D.X) }, Modifier.weight(1f))
                StudioSegmentedTab("Align Y", false, { viewModel.alignActiveBoneToAxis(AxisConstraint3D.Y) }, Modifier.weight(1f))
                StudioSegmentedTab("Align Z", false, { viewModel.alignActiveBoneToAxis(AxisConstraint3D.Z) }, Modifier.weight(1f))
            }

            if (activeBone != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StudioSegmentedTab(
                        label = if (activeBone.isLocked) "Unlock Bone" else "Lock Bone",
                        selected = activeBone.isLocked,
                        onClick = { viewModel.toggleActiveBoneLock() },
                        modifier = Modifier.weight(1f).testTag("toggle_bone_lock_button")
                    )
                    StudioSegmentedTab(
                        label = if (activeBone.isIsolated) "Unisolate" else "Isolate",
                        selected = activeBone.isIsolated,
                        onClick = { viewModel.toggleIsolateSelectedBones() },
                        modifier = Modifier.weight(1f).testTag("toggle_bone_isolate_button")
                    )
                }
            }

            HorizontalDivider(color = sc.hairlineBorder)
            StudioSectionLabel("Display & Hierarchy (${arm.bones.size} bones)")
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BoneDisplayStyle.entries.forEach { st ->
                    StudioSegmentedTab(
                        label = st.label,
                        selected = arm.displayStyle == st,
                        onClick = { viewModel.updateArmatureDisplaySettings { it.copy(displayStyle = st) } },
                        modifier = Modifier.testTag("bone_style_${st.name.lowercase()}")
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("X-Ray", arm.xRayBones, { viewModel.updateArmatureDisplaySettings { it.copy(xRayBones = !it.xRayBones) } }, Modifier.weight(1f))
                StudioSegmentedTab("Names", arm.showBoneNames, { viewModel.updateArmatureDisplaySettings { it.copy(showBoneNames = !it.showBoneNames) } }, Modifier.weight(1f))
                StudioSegmentedTab("Sym X", arm.mirrorEditX, { viewModel.updateArmatureDisplaySettings { it.copy(mirrorEditX = !it.mirrorEditX) } }, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Axes", arm.showBoneAxes, { viewModel.updateArmatureDisplaySettings { it.copy(showBoneAxes = !it.showBoneAxes) } }, Modifier.weight(1f))
                StudioSegmentedTab("Links", arm.showRelationshipLines, { viewModel.updateArmatureDisplaySettings { it.copy(showRelationshipLines = !it.showRelationshipLines) } }, Modifier.weight(1f))
            }

            // Bone Collections visibility toggles
            val collectionsInUse = arm.bones.map { it.collection }.distinct()
            if (collectionsInUse.isNotEmpty()) {
                Text("Bone Collections", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    collectionsInUse.forEach { col ->
                        val vis = arm.bones.filter { it.collection == col }.any { it.isVisible }
                        StudioSegmentedTab(
                            label = if (vis) col else "$col (Hidden)",
                            selected = vis,
                            onClick = { viewModel.toggleBoneCollectionVisibility(col) }
                        )
                    }
                }
            }

            // Quick Bone Selector List (supports multi-bone selection)
            Text("Bones (Tap to Select · Multi ${arm.selectedBoneIds.size})", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            arm.bones.take(40).forEach { b ->
                val isAct = b.id == arm.activeBoneId
                val isMulti = b.id in arm.selectedBoneIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(CircleShape)
                        .background(if (isAct || isMulti) sc.buttonHoverFill else sc.cardBg)
                        .border(1.dp, if (isAct) sc.textPrimary else if (isMulti) MaterialTheme.colorScheme.primary else sc.hairlineBorder, CircleShape)
                        .clickable { viewModel.selectBoneInArmature(armObj.id, b.id, multiSelect = false) }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (b.parentId != null) "↳ ${b.name}" else b.name,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (isAct) FontWeight.Bold else FontWeight.Normal),
                        color = sc.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = b.collection,
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary
                    )
                    IconButton(
                        onClick = { viewModel.selectBoneInArmature(armObj.id, b.id, multiSelect = true) },
                        modifier = Modifier.size(36.dp).clip(CircleShape).testTag("bone_multiselect_${b.id}")
                    ) {
                        Icon(
                            imageVector = if (isMulti) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                            contentDescription = "Toggle multi-select bone",
                            tint = if (isMulti) MaterialTheme.colorScheme.primary else sc.textSecondary
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        // Editable & Persistent Skeleton Template Library
        StudioSectionLabel("Skeleton Templates")
        if (arm != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = templateNameInput,
                    onValueChange = { templateNameInput = it },
                    singleLine = true,
                    label = { Text("Template Name") },
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { viewModel.saveCurrentArmatureAsTemplate(templateNameInput) },
                    shape = CircleShape,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_skeleton_template_button")
                ) {
                    Text("Save")
                }
            }
        }
        ui3D.savedSkeletonTemplates.forEach { tpl ->
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 40.dp)
                            .clickable { viewModel.applySkeletonTemplate(tpl) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tpl.name, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                            Text("${tpl.profile.label} · ${tpl.bones.size} bones", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Apply", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            IconButton(
                                onClick = { viewModel.duplicateSkeletonTemplate(tpl.id) },
                                modifier = Modifier.size(36.dp).clip(CircleShape).testTag("duplicate_tpl_${tpl.id}")
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate template", tint = sc.textSecondary)
                            }
                            if (!tpl.isBuiltIn) {
                                IconButton(
                                    onClick = {
                                        editingTemplateId = if (editingTemplateId == tpl.id) null else tpl.id
                                        templateRenameDraft = tpl.name
                                    },
                                    modifier = Modifier.size(36.dp).clip(CircleShape).testTag("edit_tpl_${tpl.id}")
                                ) {
                                    Icon(Icons.Outlined.Edit, contentDescription = "Rename template", tint = sc.textSecondary)
                                }
                                IconButton(
                                    onClick = { viewModel.deleteSkeletonTemplate(tpl.id) },
                                    modifier = Modifier.size(36.dp).clip(CircleShape).testTag("delete_tpl_${tpl.id}")
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete template", tint = sc.danger)
                                }
                            }
                        }
                    }
                    if (editingTemplateId == tpl.id) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = templateRenameDraft,
                                onValueChange = { templateRenameDraft = it },
                                singleLine = true,
                                label = { Text("New Name") },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    viewModel.renameSkeletonTemplate(tpl.id, templateRenameDraft)
                                    editingTemplateId = null
                                },
                                shape = CircleShape,
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                            ) {
                                Text("Rename")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LeftRiggingStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val armObj = remember(scene.objects, ui3D.selectedObjectIds) { viewModel.resolveTargetArmatureFromList(scene.objects) }
    val arm = armObj?.armatureData
    val targetMesh = remember(scene.objects, ui3D.selectedObjectIds) { viewModel.resolvePrimaryRiggedMesh(scene.objects) }
    val binding = targetMesh?.rigBinding
    val activeBone = arm?.bones?.firstOrNull { it.id == arm.activeBoneId }
    var skinMethod by remember(binding?.skinningMethod) { mutableStateOf(binding?.skinningMethod ?: SkinningMethod.LINEAR_BLEND) }
    var numericWeight by remember { mutableStateOf(1.0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Rigging Mode single ON / OFF Toggle
        StudioOnOffToggle(
            label = "Rigging Mode",
            checked = ui3D.mode == Mode3D.RIGGING,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.RIGGING else Mode3D.OBJECT) },
            testTag = "rigging_mode_toggle"
        )

        StudioSectionLabel("Rigging Workflow")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RigWorkflowMode.entries.forEach { wf ->
                StudioSegmentedTab(
                    label = when (wf) {
                        RigWorkflowMode.AUTOMATIC -> "Auto Rig"
                        RigWorkflowMode.MANUAL -> "Manual Rig"
                        RigWorkflowMode.HYBRID -> "Hybrid"
                    },
                    selected = ui3D.activeRigWorkflow == wf,
                    onClick = { viewModel.switchRigWorkflowMode(wf) },
                    modifier = Modifier.weight(1f).testTag("rig_wf_${wf.name.lowercase()}")
                )
            }
        }

        // Skinning Method Selector
        StudioSectionLabel("Deformation Method")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SkinningMethod.entries.forEach { m ->
                StudioSegmentedTab(
                    label = m.label,
                    selected = (binding?.skinningMethod ?: skinMethod) == m,
                    onClick = {
                        skinMethod = m
                        viewModel.setMeshSkinningMethod(m)
                    },
                    modifier = Modifier.fillMaxWidth().testTag("skin_method_${m.name.lowercase()}")
                )
            }
        }

        if (ui3D.rigJobActive) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.info),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ui3D.rigJobMessage.ifEmpty { "Skinning..." }, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                    LinearProgressIndicator(progress = { ui3D.rigJobProgress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(
                        onClick = { viewModel.cancelRigBackgroundJob() },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp)
                    ) { Text("Cancel") }
                }
            }
        }

        // Auto vs Manual Binding & Unbind Controls
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D(
                label = if (binding == null) "Auto Skin Bind" else "Recalc Weights",
                icon = Icons.Outlined.AutoAwesome,
                onClick = { viewModel.runAutomaticSkinning(skinMethod) },
                modifier = Modifier.weight(1f).testTag("auto_skin_bind_button")
            )
            PanelActionButton3D(
                label = "Empty Bind",
                icon = Icons.Outlined.Edit,
                onClick = { viewModel.bindManualEmptyRig(skinMethod) },
                modifier = Modifier.weight(1f).testTag("manual_empty_bind_button")
            )
        }
        if (binding != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = { viewModel.unbindMeshRig(clearWeights = false) },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp).testTag("unbind_rig_button")
                ) {
                    Text("Unbind (Keep Weights)", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { viewModel.unbindMeshRig(clearWeights = true) },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp).testTag("detach_rig_button")
                ) {
                    Text("Detach Rig", style = MaterialTheme.typography.labelSmall, color = sc.danger)
                }
            }
            Text(
                "Weight Threshold: ${String.format(Locale.US, "%.3f", binding.weightThreshold)}",
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary
            )
            Slider(
                value = binding.weightThreshold.coerceIn(0.0001f, 0.25f),
                onValueChange = { viewModel.setWeightThreshold(it) },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.0001f..0.25f
            )
        }

        // Heatmap & Live Paint Controls
        StudioOnOffToggle(
            label = "Weight Heatmap",
            checked = ui3D.weightHeatmapEnabled,
            onCheckedChange = { on -> if (on != ui3D.weightHeatmapEnabled) viewModel.toggleWeightHeatmap() },
            testTag = "toggle_weight_heatmap_button"
        )
        StudioOnOffToggle(
            label = "Weight Paint Brush",
            checked = ui3D.weightPaintMode,
            onCheckedChange = { on -> if (on != ui3D.weightPaintMode) viewModel.toggleWeightPaintMode() },
            testTag = "toggle_weight_paint_button"
        )

        if (ui3D.weightPaintMode || ui3D.activeRigWorkflow != RigWorkflowMode.AUTOMATIC) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Weight Paint (${activeBone?.name ?: "Select a Bone"})",
                        style = MaterialTheme.typography.labelMedium,
                        color = sc.textPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        WeightPaintTool.entries.forEach { t ->
                            StudioSegmentedTab(
                                label = t.label,
                                selected = ui3D.weightPaintTool == t,
                                onClick = { viewModel.updateWeightPaintSettings(tool = t) },
                                modifier = Modifier.testTag("weight_tool_${t.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        "Weight: ${String.format(Locale.US, "%.2f", ui3D.weightPaintValue)} · Radius: ${String.format(Locale.US, "%.2fm", ui3D.weightPaintRadius)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary
                    )
                    Slider(
                        value = ui3D.weightPaintValue,
                        onValueChange = { viewModel.updateWeightPaintSettings(value = it) },
                        valueRange = 0f..1f
                    )
                    Slider(
                        value = ui3D.weightPaintRadius,
                        onValueChange = { viewModel.updateWeightPaintSettings(radius = it) },
                        valueRange = 0.04f..1.2f
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Slider(
                            value = numericWeight,
                            onValueChange = { numericWeight = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { viewModel.applyBatchWeightOperation("ASSIGN_SELECTED", numericWeight) },
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("assign_numeric_weight_button")
                        ) {
                            Text("Set ${String.format(Locale.US, "%.2f", numericWeight)}")
                        }
                    }
                }
            }
        }

        // Batch Weight Cleanup & Transfer Tools
        StudioSectionLabel("Weight Processing & Cleanup")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Smooth", Icons.Outlined.BlurOn, { viewModel.applyBatchWeightOperation("SMOOTH") }, Modifier.weight(1f).testTag("weights_smooth_button"))
            PanelActionButton3D("Normalize", Icons.Outlined.Equalizer, { viewModel.applyBatchWeightOperation("NORMALIZE") }, Modifier.weight(1f).testTag("weights_normalize_button"))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Limit 4", Icons.Outlined.Filter4, { viewModel.applyBatchWeightOperation("LIMIT4") }, Modifier.weight(1f).testTag("weights_limit_button"))
            PanelActionButton3D("Clean", Icons.Outlined.CleaningServices, { viewModel.applyBatchWeightOperation("CLEAN") }, Modifier.weight(1f).testTag("weights_clean_button"))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Mirror X", Icons.Outlined.Flip, { viewModel.applyBatchWeightOperation("MIRROR_X") }, Modifier.weight(1f).testTag("weights_mirror_button"))
            PanelActionButton3D("Transfer", Icons.Outlined.SwapHoriz, { viewModel.applyBatchWeightOperation("TRANSFER_SOURCE") }, Modifier.weight(1f).testTag("weights_transfer_button"))
        }

        // Rigid Mechanical Attachment & Vertex Groups
        if (binding != null && arm != null) {
            if (binding.skinningMethod == SkinningMethod.RIGID_ATTACHMENT) {
                StudioSectionLabel("Rigid Attached Bone")
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    arm.bones.forEach { b ->
                        StudioSegmentedTab(
                            label = b.name,
                            selected = binding.rigidAttachedBoneId == b.id,
                            onClick = { viewModel.setRigidBoneAttachment(b.id) }
                        )
                    }
                }
            }
            StudioSectionLabel("Vertex Groups (${binding.vertexGroups.size})")
            binding.vertexGroups.take(24).forEach { vg ->
                val isAct = vg.boneId == arm.activeBoneId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(CircleShape)
                        .background(if (isAct) sc.buttonHoverFill else sc.cardBg)
                        .border(1.dp, if (isAct) sc.textPrimary else sc.hairlineBorder, CircleShape)
                        .clickable {
                            armObj.let { viewModel.selectBoneInArmature(it.id, vg.boneId) }
                        }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(vg.boneName, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${vg.weights.size} verts weighted", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                    IconButton(
                        onClick = { viewModel.toggleVertexGroupLock(vg.boneId) },
                        modifier = Modifier.size(36.dp).clip(CircleShape)
                    ) {
                        Icon(
                            imageVector = if (vg.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                            contentDescription = "Toggle vertex group lock",
                            tint = if (vg.locked) sc.warning else sc.textSecondary
                        )
                    }
                    IconButton(
                        onClick = { viewModel.removeVertexGroup(vg.boneId) },
                        modifier = Modifier.size(36.dp).clip(CircleShape).testTag("remove_vg_${vg.boneId}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Remove bone influence",
                            tint = sc.danger
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LeftIkConstraintsStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val armObj = remember(scene.objects, ui3D.selectedObjectIds) { viewModel.resolveTargetArmatureFromList(scene.objects) }
    val arm = armObj?.armatureData
    val bone = arm?.bones?.firstOrNull { it.id == arm.activeBoneId }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "Skeleton Mode",
            checked = ui3D.mode == Mode3D.SKELETON,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.SKELETON else Mode3D.OBJECT) },
            testTag = "ik_mode_toggle"
        )

        if (arm == null || bone == null) {
            Text("Create or select an Armature & Bone to configure IK/FK, Limits & Constraints.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }

        Text("Active Bone: ${bone.name}", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)

        // Bone Role & Custom Control Shape
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Deform", bone.isDeformBone, { viewModel.updateActiveBoneLimits(isDeform = !bone.isDeformBone) }, Modifier.weight(1f))
            StudioSegmentedTab("Control", bone.isControlBone, { viewModel.updateActiveBoneLimits(isControl = !bone.isControlBone) }, Modifier.weight(1f))
        }
        StudioSectionLabel("Control Handle Shape")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ControlShapeType.entries.forEach { sh ->
                StudioSegmentedTab(
                    label = sh.label,
                    selected = bone.controlShape == sh,
                    onClick = { viewModel.updateActiveBoneLimits(controlShape = sh) },
                    modifier = Modifier.testTag("ctrl_shape_${sh.name.lowercase()}")
                )
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // IK / FK Solver Settings
        StudioSectionLabel("Inverse / Forward Kinematics")
        StudioOnOffToggle(
            label = "IK Solver",
            checked = bone.useIk,
            onCheckedChange = { on -> viewModel.configureActiveBoneIk(useIk = on) },
            testTag = "toggle_bone_ik_button"
        )
        if (bone.useIk) {
            Text("IK ↔ FK Blend: ${(bone.ikFkBlend * 100f).roundToInt()}% IK", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = bone.ikFkBlend,
                onValueChange = { viewModel.configureActiveBoneIk(ikFkBlend = it, isContinuous = true) },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0f..1f
            )
            Text("Chain Length: ${bone.ikChainLength}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (1..5).forEach { cl ->
                    StudioSegmentedTab(
                        label = "$cl",
                        selected = bone.ikChainLength == cl,
                        onClick = { viewModel.configureActiveBoneIk(chainLength = cl) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Text("IK Target Bone", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                arm.bones.filter { it.id != bone.id }.forEach { candidate ->
                    StudioSegmentedTab(
                        label = candidate.name,
                        selected = bone.ikTargetBoneId == candidate.id,
                        onClick = { viewModel.configureActiveBoneIk(targetBoneId = candidate.id) }
                    )
                }
            }
            Text("Pole Target Bone", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                arm.bones.filter { it.id != bone.id }.forEach { candidate ->
                    StudioSegmentedTab(
                        label = candidate.name,
                        selected = bone.ikPoleBoneId == candidate.id,
                        onClick = { viewModel.configureActiveBoneIk(poleBoneId = candidate.id) }
                    )
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Mechanical Joint Type & Angle Rotation Limits
        StudioSectionLabel("Mechanical Joint & Limits")
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MechanicalJointType.entries.forEach { mj ->
                StudioSegmentedTab(
                    label = mj.label,
                    selected = bone.mechanicalJoint == mj,
                    onClick = { viewModel.updateActiveBoneLimits(mechJoint = mj) }
                )
            }
        }
        val lim = bone.rotationLimits
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Limit X", lim.enabledX, { viewModel.updateActiveBoneLimits(limits = lim.copy(enabledX = !lim.enabledX)) }, Modifier.weight(1f))
            StudioSegmentedTab("Limit Y", lim.enabledY, { viewModel.updateActiveBoneLimits(limits = lim.copy(enabledY = !lim.enabledY)) }, Modifier.weight(1f))
            StudioSegmentedTab("Limit Z", lim.enabledZ, { viewModel.updateActiveBoneLimits(limits = lim.copy(enabledZ = !lim.enabledZ)) }, Modifier.weight(1f))
        }
        if (lim.enabledX) {
            Text("X Limits: ${lim.minDegX.roundToInt()}° .. ${lim.maxDegX.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(value = lim.minDegX, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(minDegX = it.coerceAtMost(lim.maxDegX))) }, valueRange = -180f..0f)
            Slider(value = lim.maxDegX, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(maxDegX = it.coerceAtLeast(lim.minDegX))) }, valueRange = 0f..180f)
        }
        if (lim.enabledY) {
            Text("Y Limits: ${lim.minDegY.roundToInt()}° .. ${lim.maxDegY.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(value = lim.minDegY, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(minDegY = it.coerceAtMost(lim.maxDegY))) }, valueRange = -180f..0f)
            Slider(value = lim.maxDegY, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(maxDegY = it.coerceAtLeast(lim.minDegY))) }, valueRange = 0f..180f)
        }
        if (lim.enabledZ) {
            Text("Z Limits: ${lim.minDegZ.roundToInt()}° .. ${lim.maxDegZ.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(value = lim.minDegZ, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(minDegZ = it.coerceAtMost(lim.maxDegZ))) }, valueRange = -180f..0f)
            Slider(value = lim.maxDegZ, onValueChange = { viewModel.updateActiveBoneLimits(limits = lim.copy(maxDegZ = it.coerceAtLeast(lim.minDegZ))) }, valueRange = 0f..180f)
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Twist & Bendy Bone (B-Bone) Controls
        StudioSectionLabel("Twist & Bendy Segments")
        StudioOnOffToggle(
            label = "Twist Bone",
            checked = bone.isTwistBone,
            onCheckedChange = { on -> viewModel.updateBoneTwistAndBendy(isTwistBone = on) }
        )
        StudioSegmentedTab(
            label = "B-Segs: ${bone.bendySegments}",
            selected = bone.bendySegments > 1,
            onClick = { viewModel.updateBoneTwistAndBendy(bendySegments = if (bone.bendySegments >= 6) 1 else bone.bendySegments + 1) },
            modifier = Modifier.fillMaxWidth().testTag("bbone_segments_button")
        )
        Text("Twist Roll Factor: ${(bone.twistFactor * 100f).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(
            value = bone.twistFactor.coerceIn(0f, 1f),
            onValueChange = { viewModel.updateBoneTwistAndBendy(twistFactor = it) },
            valueRange = 0f..1f
        )

        HorizontalDivider(color = sc.hairlineBorder)

        // Bone Constraints Stack (2-column grid to keep buttons centered and prevent drawer edge clipping)
        StudioSectionLabel("Bone Constraints (${bone.constraints.size})")
        BoneConstraintType.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { ct ->
                    PanelActionButton3D(
                        label = "+ ${ct.label}",
                        onClick = { viewModel.addConstraintToActiveBone(ct) },
                        modifier = Modifier.weight(1f).testTag("add_constraint_${ct.name.lowercase()}")
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        bone.constraints.forEach { c ->
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.type.label, style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                            val tName = arm.bones.firstOrNull { it.id == c.targetBoneId }?.name ?: "None"
                            Text("Target: $tName · Inf ${String.format(Locale.US, "%.2f", c.influence)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        IconButton(onClick = { viewModel.toggleConstraintOnActiveBone(c.id) }, modifier = Modifier.size(36.dp).clip(CircleShape)) {
                            Icon(
                                if (c.enabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                contentDescription = "Toggle constraint",
                                tint = if (c.enabled) sc.success else sc.textDisabled
                            )
                        }
                        IconButton(onClick = { viewModel.removeConstraintFromActiveBone(c.id) }, modifier = Modifier.size(36.dp).clip(CircleShape)) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove constraint", tint = sc.danger)
                        }
                    }
                    Slider(
                        value = c.influence.coerceIn(0f, 1f),
                        onValueChange = { inf ->
                            viewModel.updateConstraintOnActiveBone(c.id, isContinuous = true) { it.copy(influence = inf) }
                        },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = 0f..1f
                    )
                    if (c.type != BoneConstraintType.LIMIT_ROTATION && c.type != BoneConstraintType.LIMIT_LOCATION) {
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            arm.bones.filter { it.id != bone.id }.take(16).forEach { cand ->
                                StudioSegmentedTab(
                                    label = cand.name,
                                    selected = c.targetBoneId == cand.id,
                                    onClick = { viewModel.updateConstraintOnActiveBone(c.id) { it.copy(targetBoneId = cand.id) } }
                                )
                            }
                        }
                    }
                    if (c.type == BoneConstraintType.AIM) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("X", "Y", "Z").forEach { ax ->
                                StudioSegmentedTab(
                                    label = "Track $ax",
                                    selected = c.trackAxis.equals(ax, ignoreCase = true),
                                    onClick = { viewModel.updateConstraintOnActiveBone(c.id) { it.copy(trackAxis = ax) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    if (c.type == BoneConstraintType.LIMIT_ROTATION) {
                        Text("Clamp Z Range: ${c.minZ.roundToInt()}° .. ${c.maxZ.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        Slider(
                            value = c.minZ.coerceIn(-180f, 0f),
                            onValueChange = { v -> viewModel.updateConstraintOnActiveBone(c.id, isContinuous = true) { it.copy(minZ = v) } },
                            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                            valueRange = -180f..0f
                        )
                        Slider(
                            value = c.maxZ.coerceIn(0f, 180f),
                            onValueChange = { v -> viewModel.updateConstraintOnActiveBone(c.id, isContinuous = true) { it.copy(maxZ = v) } },
                            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                            valueRange = 0f..180f
                        )
                    }
                    if (c.type == BoneConstraintType.LIMIT_LOCATION) {
                        Text("Max Radius/Range: ${String.format(Locale.US, "%.2fm", c.maxX)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        Slider(
                            value = c.maxX.coerceIn(0.05f, 5f),
                            onValueChange = { v -> viewModel.updateConstraintOnActiveBone(c.id, isContinuous = true) { it.copy(minX = -v, minY = -v, minZ = -v, maxX = v, maxY = v, maxZ = v) } },
                            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                            valueRange = 0.05f..5f
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LeftRigValidationPosePage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val arm = remember(scene.objects, ui3D.selectedObjectIds) {
        viewModel.resolveTargetArmatureFromList(scene.objects)?.armatureData
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioOnOffToggle(
            label = "Rigging Mode",
            checked = ui3D.mode == Mode3D.RIGGING,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.RIGGING else Mode3D.OBJECT) },
            testTag = "rig_val_mode_toggle"
        )
        PanelActionButton3D(
            label = "Run Comprehensive Rig Validation",
            icon = Icons.Outlined.VerifiedUser,
            onClick = { viewModel.runRigValidation() },
            modifier = Modifier.fillMaxWidth().testTag("run_rig_validation_button")
        )

        val report = ui3D.lastRigValidationReport
        if (report != null) {
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (report.isRigReady) sc.success else sc.warning),
                modifier = Modifier.fillMaxWidth().testTag("rig_validation_report_card")
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TelemetryRow(
                        label = "Rig Readiness",
                        value = if (report.isRigReady) "READY" else "${report.errorCount} ERR / ${report.warningCount} WARN",
                        valueColor = if (report.isRigReady) sc.success else sc.warning
                    )
                    TelemetryRow("Weight Coverage", "${report.weightCoveragePercent.roundToInt()}%")
                    report.passedChecks.forEach { ok ->
                        Text("✓ $ok", style = MaterialTheme.typography.labelSmall, color = sc.success)
                    }
                    report.issues.forEach { issue ->
                        Surface(
                            color = sc.panelBg,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, sc.hairlineBorder),
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                        ) {
                            Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "[${issue.severity.label}] ${issue.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (issue.severity == RigIssueSeverity.ERROR) sc.danger else sc.warning
                                )
                                if (issue.suggestedFix.isNotBlank()) {
                                    Text(issue.suggestedFix, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                }
                                issue.autoFixActionId?.let { fixId ->
                                    OutlinedButton(
                                        onClick = { viewModel.applyRigValidationFix(fixId) },
                                        shape = CircleShape,
                                        modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("autofix_$fixId")
                                    ) {
                                        Text("Auto-Fix")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)

        // Non-Destructive Rig Pose Testing (Phase 3 verification ONLY, not Phase 6 animation)
        StudioSectionLabel("Non-Destructive Pose Testing")
        Text(
            "Verify joint bending, limits, IK targets, and skinning quality without modifying rest geometry.",
            style = MaterialTheme.typography.labelSmall,
            color = sc.textSecondary
        )
        PanelActionButton3D(
            label = "Reset All Bones to Rest Pose",
            icon = Icons.Outlined.RestartAlt,
            onClick = { viewModel.resetPoseToRest() },
            modifier = Modifier.fillMaxWidth().testTag("reset_rest_pose_button")
        )
        PoseTestPreset.entries.filter { it != PoseTestPreset.REST_POSE }.forEach { preset ->
            val active = ui3D.lastActivePreset == preset && (arm?.isPoseTesting == true)
            StudioSegmentedTab(
                label = "${preset.category}: ${preset.label}",
                selected = active,
                onClick = { viewModel.applyPoseTestPreset(preset) },
                modifier = Modifier.fillMaxWidth().testTag("pose_preset_${preset.name.lowercase()}")
            )
        }
    }
}

@Composable
internal fun RightBoneRigPropertiesPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val armObj = remember(scene.objects, ui3D.selectedObjectIds) { viewModel.resolveTargetArmatureFromList(scene.objects) }
    val arm = armObj?.armatureData
    val bone = arm?.bones?.firstOrNull { it.id == arm.activeBoneId }

    if (arm == null || bone == null) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui3D.mode == Mode3D.SKELETON || ui3D.mode == Mode3D.RIGGING) {
                StudioOnOffToggle(
                    label = "${ui3D.mode.label} Mode",
                    checked = true,
                    onCheckedChange = { on -> if (!on) viewModel.set3DMode(Mode3D.OBJECT) },
                    testTag = "right_rig_mode_toggle"
                )
            }
            Text("Select an Armature bone in the 3D viewport or Skeleton Studio to inspect & edit coordinates.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        }
        return
    }

    var renameInput by remember(bone.id, bone.name) { mutableStateOf(bone.name) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (ui3D.mode == Mode3D.SKELETON || ui3D.mode == Mode3D.RIGGING) {
            StudioOnOffToggle(
                label = "${ui3D.mode.label} Mode",
                checked = true,
                onCheckedChange = { on -> if (!on) viewModel.set3DMode(Mode3D.OBJECT) },
                testTag = "right_rig_mode_toggle"
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = renameInput,
                onValueChange = { renameInput = it },
                label = { Text("Bone Name") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("bone_name_input")
            )
            OutlinedButton(
                onClick = { viewModel.renameActiveBone(renameInput) },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Set")
            }
        }

        // Parent Bone Selector
        StudioSectionLabel("Parent Bone")
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("None", bone.parentId == null, { viewModel.reparentActiveBone(null) })
            arm.bones.filter { it.id != bone.id }.take(20).forEach { candidate ->
                StudioSegmentedTab(
                    label = candidate.name,
                    selected = bone.parentId == candidate.id,
                    onClick = { viewModel.reparentActiveBone(candidate.id) }
                )
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Rest Head (Local)")
        DoubleTransformEditor(
            objectId = "${bone.id}_head",
            prefix = "bone_head",
            x = bone.headX.toDouble(),
            y = bone.headY.toDouble(),
            z = bone.headZ.toDouble(),
            minVal = -1000.0,
            quickSteps = listOf(-0.1 to "-0.1", 0.1 to "+0.1", 0.25 to "+0.25"),
            onApply = { nx, ny, nz ->
                viewModel.editActiveBoneTransform(newHead = Vec3(nx.toFloat(), ny.toFloat(), nz.toFloat()))
            }
        )

        StudioSectionLabel("Rest Tail (Local)")
        DoubleTransformEditor(
            objectId = "${bone.id}_tail",
            prefix = "bone_tail",
            x = bone.tailX.toDouble(),
            y = bone.tailY.toDouble(),
            z = bone.tailZ.toDouble(),
            minVal = -1000.0,
            quickSteps = listOf(-0.1 to "-0.1", 0.1 to "+0.1", 0.25 to "+0.25"),
            onApply = { nx, ny, nz ->
                viewModel.editActiveBoneTransform(newTail = Vec3(nx.toFloat(), ny.toFloat(), nz.toFloat()))
            }
        )

        Text("Bone Roll: ${bone.rollDeg.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(
            value = bone.rollDeg.coerceIn(-180f, 180f),
            onValueChange = { viewModel.editActiveBoneTransform(rollDeg = it) },
            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
            valueRange = -180f..180f
        )

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Live Pose Offset Location (Testing)")
        Text(
            "X ${String.format(Locale.US, "%.2f", bone.poseLocX)} · Y ${String.format(Locale.US, "%.2f", bone.poseLocY)} · Z ${String.format(Locale.US, "%.2f", bone.poseLocZ)}",
            style = MaterialTheme.typography.labelSmall,
            color = sc.textSecondary
        )
        Slider(
            value = bone.poseLocX.coerceIn(-2f, 2f),
            onValueChange = { viewModel.setActiveBonePoseTransform(locX = it, isContinuous = true) },
            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
            valueRange = -2f..2f
        )
        Slider(
            value = bone.poseLocY.coerceIn(-2f, 2f),
            onValueChange = { viewModel.setActiveBonePoseTransform(locY = it, isContinuous = true) },
            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
            valueRange = -2f..2f
        )
        Slider(
            value = bone.poseLocZ.coerceIn(-2f, 2f),
            onValueChange = { viewModel.setActiveBonePoseTransform(locZ = it, isContinuous = true) },
            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
            valueRange = -2f..2f
        )

        StudioSectionLabel("Live Pose Offset Rotation (Testing)")
        RotationAxisSliders(
            x = bone.poseRotX,
            y = bone.poseRotY,
            z = bone.poseRotZ,
            onChangeFinished = { viewModel.finishInteractiveEdit3D() },
            onChange = { rx, ry, rz ->
                viewModel.setActiveBonePoseTransform(rotX = rx, rotY = ry, rotZ = rz, isContinuous = true)
            }
        )

        PanelActionButton3D(
            label = "Reset Pose",
            icon = Icons.Outlined.RestartAlt,
            onClick = { viewModel.resetPoseToRest() },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
