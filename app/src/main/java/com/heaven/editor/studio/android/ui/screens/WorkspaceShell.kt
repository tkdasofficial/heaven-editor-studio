package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceShellState

@Composable
fun WorkspaceShell(
    shellState: WorkspaceShellState,
    reducedMotion: Boolean,
    topBarCenterSlot: @Composable RowScope.() -> Unit,
    leftPanelTitle: String,
    leftPanelContent: @Composable ColumnScope.() -> Unit,
    rightPanelTitle: String,
    rightPanelContent: @Composable ColumnScope.() -> Unit,
    bottomPanelTitle: String,
    bottomPanelContent: @Composable ColumnScope.() -> Unit,
    floatingContextContent: (@Composable RowScope.() -> Unit)?,
    viewportContent: @Composable BoxScope.() -> Unit,
    onRequestHome: () -> Unit,
    onSaveNow: () -> Unit,
    onSaveAndLeaveNow: (onSaved: () -> Unit) -> Unit = { cb -> onSaveNow(); cb() },
    onSaveAsCopy: (String, (String?) -> Unit) -> Unit,
    onRenameProject: (String, (String?) -> Unit) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleLeftPanel: () -> Unit,
    onToggleRightPanel: () -> Unit,
    onToggleBottomPanel: () -> Unit,
    onToggleViewportFocus: () -> Unit,
    onDismissContextToolbar: () -> Unit,
    onRestoreContextToolbar: (() -> Unit)? = null,
    onOpenToolSearch: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onLeaveConfirmed: () -> Unit,
    onDiscardAndLeave: (() -> Unit)? = null,
    onToggleAiCreate: (() -> Unit)? = null,
    aiCreateSelected: Boolean = false,
    workspaceOverlay: (@Composable BoxWithConstraintsScope.() -> Unit)? = null
) {
    val doc = shellState.project ?: return
    val sc = LocalStudioColors.current

    var showProjectMenu by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var showProjectInfoDialog by remember { mutableStateOf(false) }
    var nameDialogError by remember { mutableStateOf<String?>(null) }

    val handleBack = {
        if (shellState.saveState == SaveState.MODIFIED ||
            shellState.saveState == SaveState.SAVE_FAILED ||
            shellState.saveState == SaveState.SAVING ||
            shellState.saveState == SaveState.RECOVERED
        ) {
            showUnsavedDialog = true
        } else {
            onLeaveConfirmed()
        }
    }

    BackHandler(onBack = handleBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.backdrop)
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).union(WindowInsets.ime))
    ) {
        // Unified Minimal Top Bar (mirrors MinimalTopBar3D icon-first clusters & proportions)
        Surface(color = sc.panelElevated) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left cluster: Back, Left Panel Toggle, Divider, and scrollable 2D workspace tools
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    StudioIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        label = "Home",
                        testTag = "workspace_home_button",
                        shape = CircleShape,
                        compact = true,
                        onClick = handleBack
                    )
                    StudioIconButton(
                        icon = Icons.Rounded.Menu,
                        label = "Tools Panel",
                        testTag = "workspace_toggle_left_button",
                        selected = shellState.leftPanelOpen && !shellState.viewportFocusMode,
                        shape = CircleShape,
                        compact = true,
                        onClick = onToggleLeftPanel
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(sc.hairlineBorder)
                    )
                    topBarCenterSlot()
                }

                Spacer(Modifier.width(8.dp))

                // Right cluster: Undo/Redo, Divider, Properties Toggle, Focus, Project Menu
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End)
                ) {
                    StudioIconButton(
                        icon = Icons.AutoMirrored.Outlined.Undo,
                        label = "Undo",
                        testTag = "workspace_undo_button",
                        enabled = shellState.canUndo,
                        shape = CircleShape,
                        compact = true,
                        onClick = onUndo
                    )
                    StudioIconButton(
                        icon = Icons.AutoMirrored.Outlined.Redo,
                        label = "Redo",
                        testTag = "workspace_redo_button",
                        enabled = shellState.canRedo,
                        shape = CircleShape,
                        compact = true,
                        onClick = onRedo
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(sc.hairlineBorder)
                    )
                    StudioIconButton(
                        icon = Icons.Outlined.Tune,
                        label = "Properties Panel",
                        testTag = "workspace_toggle_right_button",
                        selected = shellState.rightPanelOpen && !shellState.viewportFocusMode,
                        shape = CircleShape,
                        compact = true,
                        onClick = onToggleRightPanel
                    )
                    StudioIconButton(
                        icon = Icons.Outlined.Fullscreen,
                        label = if (shellState.viewportFocusMode) "Restore Panels" else "Focus Viewport",
                        testTag = "workspace_focus_button",
                        selected = shellState.viewportFocusMode,
                        shape = CircleShape,
                        compact = true,
                        onClick = onToggleViewportFocus
                    )

                    Box {
                        StudioIconButton(
                            icon = Icons.Outlined.MoreVert,
                            label = "Project Menu",
                            testTag = "workspace_project_menu_button",
                            tint = if (showProjectMenu) sc.textPrimary else sc.textSecondary,
                            outlined = false,
                            shape = CircleShape,
                            compact = true,
                            onClick = { showProjectMenu = true }
                        )
                        StudioDropdownMenu(
                            expanded = showProjectMenu,
                            onDismissRequest = { showProjectMenu = false },
                            containerColor = sc.panelElevated
                        ) {
                            DropdownMenuItem(
                                text = { Text("Save Locally", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.Save, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; onSaveNow() }
                            )
                            DropdownMenuItem(
                                text = { Text("Save As / Copy…", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.SaveAs, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; nameDialogError = null; showSaveAsDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Rename Project…", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; nameDialogError = null; showRenameDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Project Details", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.Info, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; showProjectInfoDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Tool Search", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; onOpenToolSearch() }
                            )
                            if (onToggleAiCreate != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (aiCreateSelected) "Close AI Create" else "AI Create",
                                            color = sc.textPrimary
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, tint = sc.textSecondary) },
                                    onClick = { showProjectMenu = false; onToggleAiCreate() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Export…", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; onOpenExport() }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.Settings, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; onOpenSettings() }
                            )
                            DropdownMenuItem(
                                text = { Text("Help & Shortcuts", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; onOpenHelp() }
                            )
                            HorizontalDivider(color = sc.hairlineBorder)
                            DropdownMenuItem(
                                text = { Text("Close Project", color = sc.textPrimary) },
                                leadingIcon = { Icon(Icons.Outlined.Close, null, tint = sc.textSecondary) },
                                onClick = { showProjectMenu = false; handleBack() }
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)

        // Adaptive Workspace Body
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isNarrow = maxWidth < 760.dp
            val leftWidth = if (isNarrow) 204.dp else 228.dp
            val rightWidth = if (isNarrow) 208.dp else 236.dp

            Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    // Left Collapsible Panel
                    val showLeft = shellState.leftPanelOpen && !shellState.viewportFocusMode
                    if (reducedMotion) {
                        if (showLeft) {
                            WorkspaceSidePanel(
                                title = leftPanelTitle,
                                width = leftWidth,
                                isRightPanel = false,
                                onCollapse = onToggleLeftPanel,
                                content = leftPanelContent
                            )
                        }
                    } else {
                        AnimatedVisibility(visible = showLeft, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                            WorkspaceSidePanel(
                                title = leftPanelTitle,
                                width = leftWidth,
                                isRightPanel = false,
                                onCollapse = onToggleLeftPanel,
                                content = leftPanelContent
                            )
                        }
                    }

                    // Center Viewport
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        viewportContent()

                        // Floating Contextual Toolbar (mirrors 3D floating capsule styling)
                        if (floatingContextContent != null && !shellState.viewportFocusMode) {
                            if (shellState.contextualToolbarVisible) {
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 12.dp)
                                        .testTag("floating_contextual_toolbar"),
                                    color = sc.panelElevated.copy(alpha = 0.94f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, sc.hairlineBorder),
                                    shadowElevation = 6.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        floatingContextContent()
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .height(18.dp)
                                                .background(sc.hairlineBorder)
                                        )
                                        StudioIconButton(
                                            icon = Icons.Outlined.Close,
                                            label = "Dismiss contextual toolbar",
                                            testTag = "dismiss_context_toolbar",
                                            outlined = false,
                                            compact = true,
                                            shape = CircleShape,
                                            onClick = onDismissContextToolbar
                                        )
                                    }
                                }
                            } else if (onRestoreContextToolbar != null) {
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 12.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = onRestoreContextToolbar)
                                        .testTag("restore_context_toolbar"),
                                    color = sc.panelElevated.copy(alpha = 0.92f),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, sc.hairlineBorder),
                                    shadowElevation = 4.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Tune,
                                            contentDescription = "Show contextual actions",
                                            tint = sc.textPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            "Actions",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = sc.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Right Collapsible Panel
                    val showRight = shellState.rightPanelOpen && !shellState.viewportFocusMode
                    if (reducedMotion) {
                        if (showRight) {
                            WorkspaceSidePanel(
                                title = rightPanelTitle,
                                width = rightWidth,
                                isRightPanel = true,
                                onCollapse = onToggleRightPanel,
                                content = rightPanelContent
                            )
                        }
                    } else {
                        AnimatedVisibility(visible = showRight, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                            WorkspaceSidePanel(
                                title = rightPanelTitle,
                                width = rightWidth,
                                isRightPanel = true,
                                onCollapse = onToggleRightPanel,
                                content = rightPanelContent
                            )
                        }
                    }
                }

                // Bottom Collapsible Timeline Dock
                val showBottom = shellState.bottomPanelOpen && !shellState.viewportFocusMode
                if (reducedMotion) {
                    if (showBottom) {
                        WorkspaceBottomPanel(content = bottomPanelContent)
                    }
                } else {
                    AnimatedVisibility(visible = showBottom, enter = expandVertically(), exit = shrinkVertically()) {
                        WorkspaceBottomPanel(content = bottomPanelContent)
                    }
                }

                // Compact Bottom Status & Timeline Trigger Strip
                HorizontalDivider(color = sc.hairlineBorder)
                Surface(color = sc.panelElevated) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SaveStatusIndicator(
                                state = shellState.saveState,
                                onClick = onSaveNow
                            )
                            Text("·", style = MaterialTheme.typography.labelSmall, color = sc.textDisabled)
                            Text(
                                text = shellState.statusHint.ifEmpty { doc.metadata.name },
                                style = MaterialTheme.typography.labelSmall,
                                color = sc.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onToggleBottomPanel)
                                .testTag("workspace_toggle_timeline_bar"),
                            color = if (shellState.bottomPanelOpen) sc.activeFill else sc.buttonIdleFill,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (shellState.bottomPanelOpen) sc.activeFill else sc.buttonIdleBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (shellState.bottomPanelOpen) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                                    contentDescription = "Toggle Timeline",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (shellState.bottomPanelOpen) sc.onActiveFill else sc.textPrimary
                                )
                                Text(
                                    text = "Timeline",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = if (shellState.bottomPanelOpen) sc.onActiveFill else sc.textPrimary
                                )
                            }
                        }
                    }
                }
            }
            workspaceOverlay?.invoke(this)
        }
    }

    if (showUnsavedDialog) {
        val isSaving = shellState.saveState == SaveState.SAVING
        UnsavedChangesDialog(
            projectName = doc.metadata.name,
            isSaving = isSaving,
            errorText = shellState.saveErrorMessage,
            onSaveAndLeave = {
                onSaveAndLeaveNow {
                    showUnsavedDialog = false
                    onLeaveConfirmed()
                }
            },
            onLeaveWithoutSaving = {
                showUnsavedDialog = false
                if (onDiscardAndLeave != null) onDiscardAndLeave() else onLeaveConfirmed()
            },
            onCancel = { showUnsavedDialog = false }
        )
    }

    if (showRenameDialog) {
        NameInputDialog(
            title = "Rename Project",
            initialValue = doc.metadata.name,
            confirmLabel = "Rename",
            errorText = nameDialogError,
            onConfirm = { next ->
                onRenameProject(next) { err ->
                    if (err != null) nameDialogError = err else showRenameDialog = false
                }
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showSaveAsDialog) {
        NameInputDialog(
            title = "Save As / Local Copy",
            initialValue = "${doc.metadata.name} Copy",
            confirmLabel = "Save Copy",
            errorText = nameDialogError,
            onConfirm = { next ->
                onSaveAsCopy(next) { err ->
                    if (err != null) nameDialogError = err else showSaveAsDialog = false
                }
            },
            onDismiss = { showSaveAsDialog = false }
        )
    }

    if (showProjectInfoDialog) {
        ProjectDetailsDialog(project = doc, onDismiss = { showProjectInfoDialog = false })
    }
}

@Composable
private fun SaveStatusIndicator(state: SaveState, onClick: () -> Unit) {
    val sc = LocalStudioColors.current
    val (label, color) = when (state) {
        SaveState.NEW -> "New" to sc.textSecondary
        SaveState.MODIFIED -> "Unsaved*" to sc.warning
        SaveState.SAVING -> "Saving…" to sc.info
        SaveState.SAVED -> "Saved" to sc.success
        SaveState.SAVE_FAILED -> "Retry Save" to sc.danger
        SaveState.RECOVERED -> "Recovered" to sc.info
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = color,
        maxLines = 1,
        modifier = Modifier.clickable(onClick = onClick).testTag("save_status_pill")
    )
}

@Composable
private fun WorkspaceSidePanel(
    title: String,
    width: Dp,
    isRightPanel: Boolean,
    onCollapse: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = Modifier.width(width).fillMaxHeight(),
        color = sc.panelBg
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isRightPanel) {
                VerticalDivider(color = sc.hairlineBorder)
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .background(sc.panelElevated)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = sc.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 2.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(sc.buttonIdleFill)
                            .border(1.dp, sc.buttonIdleBorder, CircleShape)
                            .clickable(onClick = onCollapse),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isRightPanel) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft,
                            contentDescription = "Collapse $title",
                            tint = sc.buttonIdleLabel,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                HorizontalDivider(color = sc.hairlineBorder)
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                    content = content
                )
            }
            if (!isRightPanel) {
                VerticalDivider(color = sc.hairlineBorder)
            }
        }
    }
}

@Composable
private fun WorkspaceBottomPanel(
    content: @Composable ColumnScope.() -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = Modifier.fillMaxWidth().height(114.dp),
        color = sc.panelBg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            HorizontalDivider(color = sc.hairlineBorder)
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                content = content
            )
        }
    }
}
