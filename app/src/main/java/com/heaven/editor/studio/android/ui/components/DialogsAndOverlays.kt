package com.heaven.editor.studio.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors

// S-17: Unsaved Changes Guard Dialog
@Composable
fun UnsavedChangesDialog(
    projectName: String,
    isSaving: Boolean = false,
    errorText: String? = null,
    onSaveAndLeave: () -> Unit,
    onLeaveWithoutSaving: () -> Unit,
    onCancel: () -> Unit
) {
    StudioDialog(
        onDismissRequest = { if (!isSaving) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 380.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Save,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = "Unsaved Changes",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Text(
                    text = "Save local changes to \"$projectName\" before leaving?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isSaving) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Saving project locally…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSaveAndLeave,
                        enabled = !isSaving,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unsaved_save_and_leave_button")
                    ) {
                        Text(if (isSaving) "Saving…" else "Save & Leave")
                    }
                    OutlinedButton(
                        onClick = onLeaveWithoutSaving,
                        enabled = !isSaving,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unsaved_discard_button")
                    ) {
                        Text("Leave Without Saving")
                    }
                    TextButton(
                        onClick = onCancel,
                        enabled = !isSaving,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unsaved_cancel_button")
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmationDialog(
    title: String,
    message: String,
    confirmLabel: String,
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    StudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = CircleShape,
                colors = if (isDestructive) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.buttonColors(),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("confirm_dialog_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("cancel_dialog_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun NameInputDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    errorText: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    StudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Project Name") },
                    isError = errorText != null,
                    modifier = Modifier.fillMaxWidth().testTag("name_dialog_input")
                )
                if (errorText != null) {
                    Text(errorText, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("name_dialog_confirm")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun ProjectDetailsDialog(
    project: ProjectDocument,
    onDismiss: () -> Unit
) {
    StudioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Project Details") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailRow("Name", project.metadata.name)
                DetailRow("Type", project.metadata.type.label)
                if (project.metadata.type.is3D) {
                    DetailRow("Units", project.config3D.units.label)
                    DetailRow("Objects", "${project.state3D.objects.size} scene objects")
                    DetailRow("Materials", "${project.state3D.materials.size} slots")
                } else if (project.metadata.type == ProjectType.VIDEO_EDITOR) {
                    DetailRow("Resolution", "${project.videoConfig.widthPx} × ${project.videoConfig.heightPx} px")
                    DetailRow("Frame Rate", "${project.videoConfig.frameRateFps} fps")
                    DetailRow("Aspect Ratio", project.videoConfig.aspectRatio)
                    DetailRow("Audio", "${project.videoConfig.audioSampleRateHz} Hz Stereo")
                } else {
                    DetailRow("Dimensions", "${project.canvas2D.widthPx} × ${project.canvas2D.heightPx} px")
                    DetailRow("Resolution", "${project.canvas2D.dpi} DPI (${project.canvas2D.colorMode})")
                    DetailRow("Frames / Layers", "${project.state2D.frames.size} frame(s)")
                }
                DetailRow("Created", formatExactTimestamp(project.metadata.createdAt))
                DetailRow("Last Modified", formatExactTimestamp(project.metadata.modifiedAt))
                DetailRow("Last Opened", formatExactTimestamp(project.metadata.lastOpenedAt))
                if (project.metadata.estimatedBytes > 0) {
                    DetailRow("Local Size", "${(project.metadata.estimatedBytes / 1024f).let { String.format(java.util.Locale.US, "%.1f KB", it) }}")
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, shape = CircleShape, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Text("Close")
            }
        }
    )
}

@Composable
internal fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// S-14: Workspace Command & Tool Search Overlay
@Composable
fun ToolCommandSearchDialog(
    items: List<ToolSearchItem>,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, items) {
        val q = query.trim()
        if (q.isEmpty()) items else items.filter {
            it.name.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true)
        }
    }

    StudioDialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).heightIn(max = 420.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search tools, primitives, modifiers…") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("tool_search_input")
                    )
                    StudioIconButton(Icons.Outlined.Close, "Close", "tool_search_close", onDismiss)
                }

                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No matching tools found", style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { query = "" }, shape = CircleShape) { Text("Clear Search") }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(filtered, key = { it.id }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                    .clickable {
                                        item.onSelect()
                                        onDismiss()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(item.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                                    Text(item.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                CapabilityBadge(item.availabilityLabel, isWarning = !item.availableInCurrentMode)
                            }
                        }
                    }
                }
            }
        }
    }
}

// S-16: Offline Help & Shortcuts Modal
@Composable
fun HelpShortcutsDialog(onDismiss: () -> Unit) {
    var selectedSection by remember { mutableStateOf(0) }
    val sections = listOf(
        "Getting Started" to "1. From the HEAVEN EDITOR STUDIO Home Page, tap New Video to open the 3D Video Workspace or New Design to open the 2D Design Workspace.\n2. Import existing .hstudio, 2D image, or 3D scene files locally using Import File.\n3. Manage your scoped project folder and studio preferences anytime in Settings.",
        "2D Basics" to "• Select/Move & Transform: Tap shapes or text to select, drag to reposition.\n• Drawing & Shapes: Use Pencil, Brush, Eraser, or Basic Shapes (Circle, Rectangle, Triangle, Polygon, Line, Arrow).\n• Layers & Groups: Toggle visibility/lock, adjust opacity & blend modes, duplicate, merge, or reorder.\n• 2D Navigation: Pinch to zoom, two-finger drag to pan, or use Fit / 100% zoom buttons.",
        "3D Basics" to "• Viewport Navigation: Drag to orbit, two-finger drag to pan, pinch to zoom, double-tap to focus. Toggle MOVE ON in the viewport HUD to drag-translate objects directly on screen.\n• View Cube / Axis Compass: Tap Front, Back, Left, Right, Top, or Bottom to align camera.\n• Primitives, Curves & Generators: Add all 14 primitives with live parameters, Bezier/NURBS/Poly curves, procedural gears/bolts/spirals, and multi-part Character, Hypercar, and Environment studios.\n• Modes: Switch between Object, Edit (Vertex/Edge/Face + 39 modeling tools), Sculpt (19 brushes + Dyntopo + Masks), Skeleton (Auto/Manual bone systems + templates), Rigging (Auto/Manual skinning, Weight Paint, IK/FK, Constraints & Pose Test), and Animate.",
        "Touch Gestures" to "• One-Finger Tap: Select object, bone/joint, curve control point, or mesh vertex/edge/face.\n• One-Finger Drag: Orbit camera (Move Mode OFF), translate selected objects (Move Mode ON), edit bones or test IK/FK poses (Skeleton Mode with Move/Rotate tool), paint bone weights (Rigging Paint ON), or brush mesh (Sculpt Mode).\n• Two-Finger Drag + Pinch: Pan & zoom viewport/canvas.\n• Precision Mode: Enable Magnifier / Fine-Adjust in the toolbar for small vertices or vector nodes.",
        "Keyboard Shortcuts" to "• Ctrl+Z / Ctrl+Shift+Z: Undo / Redo\n• Ctrl+S: Save Project Locally\n• G / R / S (3D): Move / Rotate / Scale tool\n• Tab (3D): Toggle Object / Edit Mode\n• Space: Play / Pause Animation Timeline\n• Esc: Close active dialog or menu",
        "Feature Availability" to "• Functional Now: Offline project storage, Create/Duplicate/Archive/Delete, 2D Canvas drawing/shapes/layers/frames, OpenGL ES 3D Viewport, 14 parameterized primitives, Procedural extrude/revolve/sweep/array/gears/bolts, Curves & Splines, Multi-part Character/Hypercar/Environment generators, 39 Edit Mode geometry & topology tools, 19 Sculpt brushes + Dyntopo + Voxel Remesh, Boolean CSG + Hard Surface tools, all 15 Modifiers, Skeleton Generation Engine (Human/Humanoid/Stylized/Quadruped/Creature/Mechanical/Custom), Manual Bone Editor & Editable Templates, Auto & Manual Skinning (LBS, Dual Quaternion, Rigid Attachment), Live 3D Weight Paint + Heatmaps + Weight Smooth/Mirror/Transfer, 2-Bone Analytic & FABRIK IK + 9 Bone Constraints + Rotation Limits + Control Shapes, Rig Validation + Auto-Fix + Non-Destructive Pose Test Presets, and Universal 2D/3D Import & Export with Skeletal/Skin Preservation (.hstudio, GLB, GLTF, VRM, FBX, DAE, USDA, USDZ, plus OBJ+MTL, STL, PLY, 3DS, 3MF, AMF, X3D).\n• Planned Future Encoders: Native BLEND/Alembic/STEP exporters and MP4 video rendering."
    )

    val sc = LocalStudioColors.current
    StudioDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.84f).fillMaxHeight(0.82f),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.HelpOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Offline Help & Shortcuts", style = MaterialTheme.typography.titleLarge)
                    }
                    StudioIconButton(Icons.Outlined.Close, "Close Help", "help_close_button", onDismiss)
                }

                Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(
                        modifier = Modifier.width(190.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        sections.forEachIndexed { idx, (title, _) ->
                            val sel = idx == selectedSection
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 44.dp)
                                    .clip(CircleShape)
                                    .clickable { selectedSection = idx },
                                color = if (sel) sc.activeFill else sc.buttonIdleFill,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, if (sel) sc.activeFill else sc.hairlineBorder)
                            ) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(title, style = MaterialTheme.typography.labelLarge, color = if (sel) sc.onActiveFill else sc.textPrimary)
                                }
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(sections[selectedSection].first, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Text(sections[selectedSection].second, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
