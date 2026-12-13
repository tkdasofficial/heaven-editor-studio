package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.HomeUiState

@Composable
fun HomeScreen(
    state: HomeUiState,
    recentSearches: List<String>,
    onFilterChange: (ProjectFilter) -> Unit,
    onSortChange: (ProjectSort) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onToggleGridMode: () -> Unit,
    onToggleSelectProject: (String) -> Unit,
    onEnterMultiSelect: (String) -> Unit,
    onClearSelection: () -> Unit,
    onOpenProject: (String) -> Unit,
    onNewVideo: () -> Unit,
    onNewDesign: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onRenameProject: (String, String, (String?) -> Unit) -> Unit,
    onDuplicateProject: (String, String, (String?) -> Unit) -> Unit,
    onArchiveProjects: (Set<String>) -> Unit,
    onRestoreProject: (String) -> Unit,
    onDeleteProjects: (Set<String>) -> Unit,
    onExportProject: (ProjectDocument) -> Unit,
    onRecoverProject: (String) -> Unit,
    onDiscardRecovery: (String) -> Unit,
    folderInfo: ProjectFolderInfo = ProjectFolderInfo(onboardingDismissed = true),
    onSelectProjectFolder: () -> Unit = {},
    onDismissFolderOnboarding: () -> Unit = {},
    onDismissFolderRevoked: () -> Unit = {}
) {
    var showSearchOverlay by remember { mutableStateOf(false) }
    var showArchiveModal by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ProjectDocument?>(null) }
    var duplicateTarget by remember { mutableStateOf<ProjectDocument?>(null) }
    var detailsTarget by remember { mutableStateOf<ProjectDocument?>(null) }
    var deleteConfirmIds by remember { mutableStateOf<Set<String>?>(null) }
    var dialogNameError by remember { mutableStateOf<String?>(null) }
    val sc = LocalStudioColors.current

    BackHandler(enabled = showArchiveModal || showSearchOverlay || state.multiSelectMode) {
        when {
            showArchiveModal -> showArchiveModal = false
            showSearchOverlay -> showSearchOverlay = false
            state.multiSelectMode -> onClearSelection()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // 4.1 Header: Transforms in-place between brand+actions and inline Search Bar
        val searchFocusRequester = remember { FocusRequester() }
        LaunchedEffect(showSearchOverlay) {
            if (showSearchOverlay) {
                runCatching { searchFocusRequester.requestFocus() }
            }
        }

        Surface(color = MaterialTheme.colorScheme.surface) {
            AnimatedContent(
                targetState = showSearchOverlay,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "home_header_search_transform"
            ) { isSearchActive ->
                if (!isSearchActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        HeavenStudioBrandLogo()

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StudioIconButton(
                                icon = Icons.Outlined.Search,
                                label = "Search Projects",
                                testTag = "home_search_button",
                                selected = state.searchQuery.isNotEmpty(),
                                shape = CircleShape,
                                compact = true,
                                onClick = { showSearchOverlay = true }
                            )
                            StudioIconButton(
                                icon = Icons.Outlined.Settings,
                                label = "Settings",
                                testTag = "home_settings_button",
                                shape = CircleShape,
                                compact = true,
                                onClick = onOpenSettings
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp),
                            color = sc.buttonIdleFill,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, sc.buttonIdleBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = "Search",
                                    tint = sc.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (state.searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search local projects…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = sc.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = state.searchQuery,
                                        onValueChange = onSearchQueryChange,
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = sc.textPrimary
                                        ),
                                        cursorBrush = SolidColor(sc.activeFill),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = { onCommitSearch(state.searchQuery) }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(searchFocusRequester)
                                            .testTag("home_search_input")
                                    )
                                }
                                if (state.searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { onSearchQueryChange("") },
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .testTag("home_search_clear_query")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Clear,
                                            contentDescription = "Clear query",
                                            tint = sc.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        StudioIconButton(
                            icon = Icons.Outlined.Close,
                            label = "Close Search",
                            testTag = "home_search_close",
                            shape = CircleShape,
                            compact = true,
                            onClick = {
                                onSearchQueryChange("")
                                showSearchOverlay = false
                            }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Local crash-recovery banner (17.2) using Semantic Blue (Info/Guidance)
        if (state.recoveryCandidates.isNotEmpty()) {
            val rec = state.recoveryCandidates.first()
            Surface(
                color = sc.info.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.info.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, tint = sc.info, modifier = Modifier.size(18.dp))
                        Text(
                            "Unsaved local recovery snapshot found for '${rec.metadata.name}'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { onDiscardRecovery(rec.metadata.id) },
                            shape = CircleShape,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp)
                        ) {
                            Text("Discard")
                        }
                        Button(
                            onClick = { onRecoverProject(rec.metadata.id) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = CircleShape,
                            modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("recover_project_button")
                        ) {
                            Text("Recover")
                        }
                    }
                }
            }
        }

        // First-launch scoped project folder setup banner (non-blocking, privacy-first SAF)
        if (folderInfo.status == FolderAccessStatus.NOT_CONFIGURED && !folderInfo.onboardingDismissed) {
            Surface(
                color = sc.panelElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("saf_folder_setup_banner"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, sc.info.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = "Project folder access",
                            tint = sc.info,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Set up \"HEAVEN EDITOR STUDIO\" folder",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Choose or create a dedicated folder to save projects & assets. Only the folder you pick is accessed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = sc.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TextButton(
                            onClick = onDismissFolderOnboarding,
                            shape = CircleShape,
                            colors = ButtonDefaults.textButtonColors(contentColor = sc.textSecondary),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("saf_dismiss_onboarding_button")
                        ) {
                            Text("Not Now")
                        }
                        Button(
                            onClick = onSelectProjectFolder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = sc.activeFill,
                                contentColor = sc.onActiveFill
                            ),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("saf_select_folder_button")
                        ) {
                            Text("Select Folder")
                        }
                    }
                }
            }
        } else if (folderInfo.status == FolderAccessStatus.REVOKED_OR_INVALID && !folderInfo.revokedNoticeDismissed) {
            Surface(
                color = sc.warning.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("saf_folder_revoked_banner"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, sc.warning.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOff,
                            contentDescription = "Folder access lost",
                            tint = sc.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Project folder access lost",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Access to '${folderInfo.displayName ?: "HEAVEN EDITOR STUDIO"}' was revoked or moved. Reselect it to resume saving.",
                                style = MaterialTheme.typography.bodySmall,
                                color = sc.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TextButton(
                            onClick = onDismissFolderRevoked,
                            shape = CircleShape,
                            colors = ButtonDefaults.textButtonColors(contentColor = sc.textSecondary),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("saf_dismiss_revoked_button")
                        ) {
                            Text("Dismiss")
                        }
                        Button(
                            onClick = onSelectProjectFolder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = sc.activeFill,
                                contentColor = sc.onActiveFill
                            ),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("saf_reselect_folder_button")
                        ) {
                            Text("Select Again")
                        }
                    }
                }
            }
        }

        // Recent search history suggestions when header search is active (no Filter button)
        if (showSearchOverlay && recentSearches.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Recent:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    recentSearches.forEach { term ->
                        AssistChip(
                            onClick = { onSearchQueryChange(term) },
                            shape = CircleShape,
                            label = { Text(term) }
                        )
                    }
                    TextButton(onClick = onClearRecentSearches, shape = CircleShape) { Text("Clear") }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        // Responsive Mobile-First Body: Wide Landscape Split vs Compact Vertical Stack
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val isWideLayout = maxWidth >= 560.dp
            val sideRailWidth = (maxWidth * 0.25f).coerceIn(188.dp, 218.dp)

            @Composable
            fun BrowserSection(modifier: Modifier = Modifier) {
                Column(
                    modifier = modifier,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Header row: My Projects + count pill on left, Sort pill + View toggle on right
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "My Projects",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1
                            )
                            if (state.projects.isNotEmpty()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Text(
                                        text = "${state.projects.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box {
                                Surface(
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(CircleShape)
                                        .clickable { showSortMenu = true }
                                        .testTag("home_sort_button"),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Sort,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = state.sort.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            Icons.Outlined.KeyboardArrowDown,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                StudioDropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                    ProjectSort.entries.forEach { sortOpt ->
                                        DropdownMenuItem(
                                            text = { Text(sortOpt.label) },
                                            leadingIcon = {
                                                if (state.sort == sortOpt) Icon(Icons.Outlined.Check, contentDescription = null)
                                            },
                                            onClick = {
                                                onSortChange(sortOpt)
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            StudioIconButton(
                                icon = if (state.isGridMode) Icons.Outlined.ViewList else Icons.Outlined.GridView,
                                label = if (state.isGridMode) "Switch to List View" else "Switch to Grid View",
                                testTag = "home_view_toggle_button",
                                shape = CircleShape,
                                compact = true,
                                onClick = onToggleGridMode
                            )
                        }
                    }

                    // Compact Horizontal Pill Filter Strip + Multi-select Action Bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            ProjectFilter.entries.forEach { f ->
                                val chipLabel = if (f == ProjectFilter.ALL) "All" else f.label
                                HomeFilterPill(
                                    label = chipLabel,
                                    selected = state.filter == f,
                                    onClick = { onFilterChange(f) },
                                    modifier = Modifier.testTag("filter_${f.name.lowercase()}")
                                )
                            }
                        }

                        if (state.selectedProjectIds.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        "${state.selectedProjectIds.size} selected",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (state.selectedProjectIds.size == 1) {
                                        val selDoc = state.projects.firstOrNull { it.metadata.id in state.selectedProjectIds }
                                        if (selDoc != null) {
                                            TextButton(
                                                onClick = { onOpenProject(selDoc.metadata.id) },
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                            ) { Text("Open", style = MaterialTheme.typography.labelSmall) }
                                            TextButton(
                                                onClick = { onExportProject(selDoc) },
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                            ) { Text("Export", style = MaterialTheme.typography.labelSmall) }
                                        }
                                    }
                                    TextButton(
                                        onClick = { onArchiveProjects(state.selectedProjectIds) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                    ) { Text("Archive", style = MaterialTheme.typography.labelSmall) }
                                    TextButton(
                                        onClick = { deleteConfirmIds = state.selectedProjectIds },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.textButtonColors(contentColor = sc.danger),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                    ) { Text("Delete", style = MaterialTheme.typography.labelSmall) }
                                    IconButton(onClick = onClearSelection, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Clear selection", modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Project Browser Content or Clean Mobile Empty State
                    if (state.projects.isEmpty()) {
                        val hasFilters = state.filter != ProjectFilter.ALL || state.searchQuery.isNotBlank()
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.widthIn(max = 400.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.size(46.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (hasFilters) Icons.Outlined.SearchOff else Icons.Outlined.Layers,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (hasFilters) "No matching projects" else "No projects yet",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = if (hasFilters) "No matching projects found."
                                        else "Tap New Video or New Design to begin, or import an existing file.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (hasFilters) {
                                            Button(
                                                onClick = {
                                                    onSearchQueryChange("")
                                                    onFilterChange(ProjectFilter.ALL)
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("empty_clear_filters_button")
                                            ) {
                                                Text("Clear Filters", style = MaterialTheme.typography.labelMedium)
                                            }
                                        } else {
                                            Button(
                                                onClick = onNewVideo,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("empty_new_video_button")
                                            ) {
                                                Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("New Video", style = MaterialTheme.typography.labelMedium)
                                            }
                                            OutlinedButton(
                                                onClick = onNewDesign,
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                    contentColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                                modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("empty_new_design_button")
                                            ) {
                                                Icon(Icons.Outlined.Brush, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("New Design", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (state.isGridMode) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 172.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(state.projects, key = { it.metadata.id }) { doc ->
                                ProjectGridCard(
                                    doc = doc,
                                    selected = doc.metadata.id in state.selectedProjectIds,
                                    onTap = {
                                        if (state.multiSelectMode) onToggleSelectProject(doc.metadata.id)
                                        else onOpenProject(doc.metadata.id)
                                    },
                                    onLongPress = { onEnterMultiSelect(doc.metadata.id) },
                                    onOpen = { onOpenProject(doc.metadata.id) },
                                    onRename = { dialogNameError = null; renameTarget = doc },
                                    onDuplicate = { dialogNameError = null; duplicateTarget = doc },
                                    onArchive = { onArchiveProjects(setOf(doc.metadata.id)) },
                                    onExport = { onExportProject(doc) },
                                    onDetails = { detailsTarget = doc },
                                    onDelete = { deleteConfirmIds = setOf(doc.metadata.id) }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.projects, key = { it.metadata.id }) { doc ->
                                ProjectListRow(
                                    doc = doc,
                                    selected = doc.metadata.id in state.selectedProjectIds,
                                    onTap = {
                                        if (state.multiSelectMode) onToggleSelectProject(doc.metadata.id)
                                        else onOpenProject(doc.metadata.id)
                                    },
                                    onLongPress = { onEnterMultiSelect(doc.metadata.id) },
                                    onOpen = { onOpenProject(doc.metadata.id) },
                                    onRename = { dialogNameError = null; renameTarget = doc },
                                    onDuplicate = { dialogNameError = null; duplicateTarget = doc },
                                    onArchive = { onArchiveProjects(setOf(doc.metadata.id)) },
                                    onExport = { onExportProject(doc) },
                                    onDetails = { detailsTarget = doc },
                                    onDelete = { deleteConfirmIds = setOf(doc.metadata.id) }
                                )
                            }
                        }
                    }
                }
            }

            if (isWideLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BrowserSection(modifier = Modifier.weight(1f).fillMaxHeight())

                    // Right Action Panel (no "Workspace" header text)
                    Surface(
                        modifier = Modifier.width(sideRailWidth).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onNewVideo,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .testTag("home_new_video_button")
                                ) {
                                    Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("New Video", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                OutlinedButton(
                                    onClick = onNewDesign,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 44.dp)
                                        .testTag("home_new_design_button")
                                ) {
                                    Icon(Icons.Outlined.Brush, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("New Design", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(Modifier.height(2.dp))
                                HomeSideUtilityRow(
                                    icon = Icons.Outlined.FileOpen,
                                    label = "Import File",
                                    onClick = onOpenImport,
                                    modifier = Modifier.testTag("home_import_file_button")
                                )
                                HomeSideUtilityRow(
                                    icon = Icons.Outlined.Archive,
                                    label = "Archived",
                                    badgeText = "${state.archivedProjects.size}",
                                    onClick = { showArchiveModal = true },
                                    modifier = Modifier.testTag("home_archive_button")
                                )
                                HomeSideUtilityRow(
                                    icon = Icons.Outlined.HelpOutline,
                                    label = "Help & Shortcuts",
                                    onClick = onOpenHelp,
                                    modifier = Modifier.testTag("home_help_button")
                                )
                            }
                        }
                    }
                }
            } else {
                // Compact Portrait / Narrow Mobile Layout
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BrowserSection(modifier = Modifier.weight(1f).fillMaxWidth())

                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = onNewVideo,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("home_new_video_button")
                            ) {
                                Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New Video", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onNewDesign,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("home_new_design_button")
                            ) {
                                Icon(Icons.Outlined.Brush, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New Design", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            StudioIconButton(
                                icon = Icons.Outlined.FileOpen,
                                label = "Import File",
                                testTag = "home_import_file_button",
                                shape = CircleShape,
                                compact = true,
                                onClick = onOpenImport
                            )
                            StudioIconButton(
                                icon = Icons.Outlined.Archive,
                                label = "Archived (${state.archivedProjects.size})",
                                testTag = "home_archive_button",
                                shape = CircleShape,
                                compact = true,
                                onClick = { showArchiveModal = true }
                            )
                            StudioIconButton(
                                icon = Icons.Outlined.HelpOutline,
                                label = "Help & Shortcuts",
                                testTag = "home_help_button",
                                shape = CircleShape,
                                compact = true,
                                onClick = onOpenHelp
                            )
                        }
                    }
                }
            }
        }
    }

    if (showArchiveModal) {
        ArchiveProjectsDialog(
            archivedProjects = state.archivedProjects,
            onRestore = onRestoreProject,
            onDelete = { id -> deleteConfirmIds = setOf(id) },
            onDismiss = { showArchiveModal = false }
        )
    }

    renameTarget?.let { target ->
        NameInputDialog(
            title = "Rename Project",
            initialValue = target.metadata.name,
            confirmLabel = "Rename",
            errorText = dialogNameError,
            onConfirm = { nextName ->
                onRenameProject(target.metadata.id, nextName) { err ->
                    if (err != null) dialogNameError = err else renameTarget = null
                }
            },
            onDismiss = { renameTarget = null }
        )
    }

    duplicateTarget?.let { target ->
        NameInputDialog(
            title = "Duplicate Project",
            initialValue = "${target.metadata.name} Copy",
            confirmLabel = "Duplicate",
            errorText = dialogNameError,
            onConfirm = { nextName ->
                onDuplicateProject(target.metadata.id, nextName) { err ->
                    if (err != null) dialogNameError = err else duplicateTarget = null
                }
            },
            onDismiss = { duplicateTarget = null }
        )
    }

    detailsTarget?.let { target ->
        ProjectDetailsDialog(project = target, onDismiss = { detailsTarget = null })
    }

    deleteConfirmIds?.let { ids ->
        ConfirmationDialog(
            title = if (ids.size > 1) "Delete ${ids.size} Projects?" else "Delete Project?",
            message = "This permanently removes the selected project(s) from local device storage. This action cannot be undone.",
            confirmLabel = "Delete Permanently",
            isDestructive = true,
            onConfirm = {
                onDeleteProjects(ids)
                deleteConfirmIds = null
            },
            onDismiss = { deleteConfirmIds = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectGridCard(
    doc: ProjectDocument,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onArchive: () -> Unit,
    onExport: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bg = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .testTag("project_card_${doc.metadata.id}"),
        color = bg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, border)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProjectContentThumbnail(doc = doc, modifier = Modifier.fillMaxWidth().height(92.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = doc.metadata.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CapabilityBadge(doc.metadata.type.badge)
                        Text(
                            text = formatRelativeTimestamp(doc.metadata.modifiedAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp).clip(CircleShape).testTag("project_menu_${doc.metadata.id}")
                    ) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Project Actions", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    ProjectContextMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onOpen = onOpen,
                        onRename = onRename,
                        onDuplicate = onDuplicate,
                        onArchive = onArchive,
                        onExport = onExport,
                        onDetails = onDetails,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectListRow(
    doc: ProjectDocument,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onArchive: () -> Unit,
    onExport: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bg = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onTap, onLongClick = onLongPress),
        color = bg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ProjectContentThumbnail(doc = doc, modifier = Modifier.size(64.dp, 46.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    doc.metadata.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${doc.metadata.type.label} • ${doc.metadata.summaryDims}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            CapabilityBadge(doc.metadata.type.badge)
            Text(
                formatRelativeTimestamp(doc.metadata.modifiedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp).clip(CircleShape)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Project Actions", tint = MaterialTheme.colorScheme.onSurface)
                }
                ProjectContextMenu(
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    onOpen = onOpen,
                    onRename = onRename,
                    onDuplicate = onDuplicate,
                    onArchive = onArchive,
                    onExport = onExport,
                    onDetails = onDetails,
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun ProjectContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onArchive: () -> Unit,
    onExport: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit
) {
    val sc = LocalStudioColors.current
    StudioDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Open") }, leadingIcon = { Icon(Icons.Outlined.OpenInNew, null) }, onClick = { onDismiss(); onOpen() })
        DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) }, onClick = { onDismiss(); onRename() })
        DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = { onDismiss(); onDuplicate() })
        DropdownMenuItem(text = { Text("Archive") }, leadingIcon = { Icon(Icons.Outlined.Archive, null) }, onClick = { onDismiss(); onArchive() })
        DropdownMenuItem(text = { Text("Export") }, leadingIcon = { Icon(Icons.Outlined.IosShare, null) }, onClick = { onDismiss(); onExport() })
        DropdownMenuItem(text = { Text("Project Details") }, leadingIcon = { Icon(Icons.Outlined.Info, null) }, onClick = { onDismiss(); onDetails() })
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Delete", color = sc.danger) },
            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = sc.danger) },
            onClick = { onDismiss(); onDelete() }
        )
    }
}

@Composable
private fun ArchiveProjectsDialog(
    archivedProjects: List<ProjectDocument>,
    onRestore: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    StudioDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.75f).fillMaxHeight(0.78f),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Archive, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                        Text("Archived Projects", style = MaterialTheme.typography.titleLarge)
                    }
                    StudioIconButton(Icons.Outlined.Close, "Close Archive", "archive_close_button", onDismiss, shape = CircleShape, compact = true)
                }

                if (archivedProjects.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.Inbox, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("No archived projects", style = MaterialTheme.typography.titleSmall)
                            Text("Archived local projects appear here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(archivedProjects, key = { it.metadata.id }) { doc ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                        ProjectContentThumbnail(doc = doc, modifier = Modifier.size(52.dp, 40.dp))
                                        Column {
                                            Text(doc.metadata.name, style = MaterialTheme.typography.titleSmall)
                                            Text("${doc.metadata.type.label} • ${formatRelativeTimestamp(doc.metadata.modifiedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { onRestore(doc.metadata.id) },
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
                                            shape = CircleShape,
                                            modifier = Modifier.defaultMinSize(minHeight = 42.dp)
                                        ) {
                                            Text("Restore")
                                        }
                                        val scArchive = LocalStudioColors.current
                                        TextButton(
                                            onClick = { onDelete(doc.metadata.id) },
                                            shape = CircleShape,
                                            colors = ButtonDefaults.textButtonColors(contentColor = scArchive.danger),
                                            modifier = Modifier.defaultMinSize(minHeight = 42.dp)
                                        ) {
                                            Text("Delete")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = isHovered || isFocused

    val bg = when {
        selected -> MaterialTheme.colorScheme.primary
        isHoverOrFocus -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val fg = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        isHoverOrFocus -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = when {
        selected -> MaterialTheme.colorScheme.primary
        isHoverOrFocus -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 52.dp, minHeight = 40.dp)
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = bg,
            shape = CircleShape,
            border = BorderStroke(1.dp, border),
            modifier = Modifier
                .height(30.dp)
                .defaultMinSize(minWidth = 50.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = fg,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun HomeSideUtilityRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = isHovered || isFocused

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        color = if (isHoverOrFocus) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        shape = CircleShape
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (badgeText != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}
