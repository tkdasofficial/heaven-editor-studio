package com.heaven.editor.studio.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.domain.model.VideoWorkspaceDocument
import com.heaven.editor.studio.android.domain.model.VideoWorkspaceUiState
import com.heaven.editor.studio.android.domain.model.formatVideoTimecode
import com.heaven.editor.studio.android.ui.components.StudioDropdownMenu
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle

@Composable
internal fun VideoTopPlaybackHeader(
    fps: Int,
    videoDoc: VideoWorkspaceDocument,
    videoUi: VideoWorkspaceUiState,
    canUndo: Boolean,
    canRedo: Boolean,
    showProjectMenu: Boolean,
    onToggleProjectMenu: (Boolean) -> Unit,
    onHomeBack: () -> Unit,
    onToggleLeftPanel: () -> Unit,
    onToggleRightPanel: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevFrame: () -> Unit,
    onNextFrame: () -> Unit,
    onJumpStart: () -> Unit,
    onJumpEnd: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleSafeArea: () -> Unit,
    onToggleGridGuides: () -> Unit,
    onToggleWaveforms: () -> Unit,
    onToggleCompactTimeline: () -> Unit,
    onSaveNow: () -> Unit,
    onOpenSaveAs: () -> Unit,
    onOpenRename: () -> Unit,
    onOpenDetails: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenToolSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit
) {
    val sc = LocalStudioColors.current
    var showSpeedMenu by remember { mutableStateOf(false) }

    Surface(color = sc.panelElevated) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left cluster: Back, Left Drawer toggle, Playback controls, Speed, Timecode, Status
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StudioIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    label = "Home",
                    testTag = "workspace_home_button",
                    shape = CircleShape,
                    compact = true,
                    onClick = onHomeBack
                )
                if (!videoUi.leftPanelOpen) {
                    StudioIconButton(
                        icon = Icons.Rounded.Menu,
                        label = "Advanced Editing Tools",
                        testTag = "video_left_panel_toggle",
                        shape = CircleShape,
                        compact = true,
                        onClick = onToggleLeftPanel
                    )
                }
                HeaderHairlineDivider()

                // Jump to Start
                StudioIconButton(
                    icon = Icons.Outlined.FirstPage,
                    label = "Jump to Start",
                    testTag = "video_jump_start_button",
                    shape = CircleShape,
                    compact = true,
                    onClick = onJumpStart
                )
                // Previous Frame
                StudioIconButton(
                    icon = Icons.Outlined.SkipPrevious,
                    label = "Previous Frame",
                    testTag = "video_prev_frame_button",
                    shape = CircleShape,
                    compact = true,
                    onClick = onPrevFrame
                )
                // Dynamic Play / Pause button
                StudioIconButton(
                    icon = if (videoUi.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    label = if (videoUi.isPlaying) "Pause" else "Play",
                    testTag = "video_play_pause_button",
                    selected = videoUi.isPlaying,
                    shape = CircleShape,
                    compact = true,
                    onClick = onTogglePlayPause
                )
                // Next Frame
                StudioIconButton(
                    icon = Icons.Outlined.SkipNext,
                    label = "Next Frame",
                    testTag = "video_next_frame_button",
                    shape = CircleShape,
                    compact = true,
                    onClick = onNextFrame
                )
                // Jump to End
                StudioIconButton(
                    icon = Icons.Outlined.LastPage,
                    label = "Jump to End",
                    testTag = "video_jump_end_button",
                    shape = CircleShape,
                    compact = true,
                    onClick = onJumpEnd
                )

                // Playback Speed Selector
                Box {
                    Surface(
                        color = sc.buttonIdleFill,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.hairlineBorder),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clip(CircleShape)
                            .clickable { showSpeedMenu = true }
                            .testTag("video_speed_selector")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "${videoDoc.playbackSpeed}x",
                                style = StudioMonoTextStyle.copy(fontSize = 11.sp),
                                color = sc.textPrimary
                            )
                            Icon(
                                imageVector = Icons.Outlined.ArrowDropDown,
                                contentDescription = "Playback Speed",
                                tint = sc.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    StudioDropdownMenu(
                        expanded = showSpeedMenu,
                        onDismissRequest = { showSpeedMenu = false },
                        containerColor = sc.panelElevated
                    ) {
                        listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f).forEach { spd ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${spd}x",
                                        style = StudioMonoTextStyle,
                                        color = if (videoDoc.playbackSpeed == spd) sc.textPrimary else sc.textSecondary,
                                        fontWeight = if (videoDoc.playbackSpeed == spd) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                modifier = Modifier.testTag("video_speed_opt_${spd}"),
                                onClick = {
                                    showSpeedMenu = false
                                    onSelectSpeed(spd)
                                }
                            )
                        }
                    }
                }

                // Current Timecode + Frame FPS pill
                Surface(
                    color = sc.panelBg,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.testTag("video_timecode_readout")
                ) {
                    Text(
                        text = "${formatVideoTimecode(videoDoc.currentFrame, fps)} · ${fps}f",
                        style = StudioMonoTextStyle.copy(fontSize = 11.sp),
                        color = sc.textPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }

                // Preview Playback Status indicator
                Surface(
                    color = sc.panelBg,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.testTag("video_playback_status")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (videoUi.isPlaying) sc.success else sc.textMuted)
                        )
                        Text(
                            text = if (videoUi.isPlaying) "Playing" else "Paused",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (videoUi.isPlaying) sc.textPrimary else sc.textSecondary
                        )
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // Right cluster: Undo, Redo, Contextual Properties Panel, Workspace Customization & Project Menu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End)
            ) {
                StudioIconButton(
                    icon = Icons.AutoMirrored.Outlined.Undo,
                    label = "Undo",
                    testTag = "workspace_undo_button",
                    enabled = canUndo,
                    shape = CircleShape,
                    compact = true,
                    onClick = onUndo
                )
                StudioIconButton(
                    icon = Icons.AutoMirrored.Outlined.Redo,
                    label = "Redo",
                    testTag = "workspace_redo_button",
                    enabled = canRedo,
                    shape = CircleShape,
                    compact = true,
                    onClick = onRedo
                )
                HeaderHairlineDivider()

                if (!videoUi.rightPanelOpen) {
                    StudioIconButton(
                        icon = Icons.Outlined.Tune,
                        label = "Inspector Properties",
                        testTag = "video_right_panel_toggle",
                        shape = CircleShape,
                        compact = true,
                        onClick = onToggleRightPanel
                    )
                }
                Box {
                    StudioIconButton(
                        icon = Icons.Outlined.MoreVert,
                        label = "Workspace Customization and Menu",
                        testTag = "workspace_project_menu_button",
                        tint = if (showProjectMenu) sc.textPrimary else sc.textSecondary,
                        outlined = false,
                        shape = CircleShape,
                        compact = true,
                        onClick = { onToggleProjectMenu(true) }
                    )
                    StudioDropdownMenu(
                        expanded = showProjectMenu,
                        onDismissRequest = { onToggleProjectMenu(false) },
                        containerColor = sc.panelElevated
                    ) {
                        DropdownMenuItem(
                            text = { Text("Safe-Area Guides", color = sc.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    if (videoUi.showSafeAreaGuides) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    null,
                                    tint = sc.textSecondary
                                )
                            },
                            onClick = { onToggleProjectMenu(false); onToggleSafeArea() }
                        )
                        DropdownMenuItem(
                            text = { Text("Composition Grid", color = sc.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    if (videoUi.showGridGuides) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    null,
                                    tint = sc.textSecondary
                                )
                            },
                            onClick = { onToggleProjectMenu(false); onToggleGridGuides() }
                        )
                        DropdownMenuItem(
                            text = { Text("Audio Waveforms", color = sc.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    if (videoUi.showWaveforms) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    null,
                                    tint = sc.textSecondary
                                )
                            },
                            onClick = { onToggleProjectMenu(false); onToggleWaveforms() }
                        )
                        DropdownMenuItem(
                            text = { Text("Compact Timeline", color = sc.textPrimary) },
                            leadingIcon = {
                                Icon(
                                    if (videoUi.timelineCompactMode) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    null,
                                    tint = sc.textSecondary
                                )
                            },
                            onClick = { onToggleProjectMenu(false); onToggleCompactTimeline() }
                        )
                        HorizontalDivider(color = sc.hairlineBorder)
                        DropdownMenuItem(
                            text = { Text("Save Locally", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Save, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onSaveNow() }
                        )
                        DropdownMenuItem(
                            text = { Text("Save As / Copy…", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.SaveAs, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenSaveAs() }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename Project…", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("Project Details", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Info, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenDetails() }
                        )
                        DropdownMenuItem(
                            text = { Text("Export Video…", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.FileUpload, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenExport() }
                        )
                        DropdownMenuItem(
                            text = { Text("Search Tools", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenToolSearch() }
                        )
                        DropdownMenuItem(
                            text = { Text("Settings", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Settings, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenSettings() }
                        )
                        DropdownMenuItem(
                            text = { Text("Help & Shortcuts", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenHelp() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderHairlineDivider() {
    val sc = LocalStudioColors.current
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(sc.hairlineBorder)
    )
}
