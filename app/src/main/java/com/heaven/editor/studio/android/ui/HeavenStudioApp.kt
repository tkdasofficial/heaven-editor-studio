package com.heaven.editor.studio.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.*
import com.heaven.editor.studio.android.ui.screens.*
import com.heaven.editor.studio.android.ui.theme.HeavenStudioTheme
import com.heaven.editor.studio.android.ui.viewmodel.*

object StudioRoutes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val WORKSPACE_2D = "workspace_2d/{projectId}"
    const val WORKSPACE_3D = "workspace_3d/{projectId}"
}

@Composable
fun HeavenStudioApp(
    appViewModel: AppViewModel = viewModel(),
    workspaceViewModel: WorkspaceViewModel = viewModel(),
    showSplashOnLaunch: Boolean = true
) {
    var showSplash by rememberSaveable { mutableStateOf(showSplashOnLaunch) }
    val context = LocalContext.current
    val navController = rememberNavController()
    val config = LocalConfiguration.current
    val isNarrowLandscape = config.screenWidthDp < 760

    val settings by appViewModel.settings.collectAsStateWithLifecycle()
    val homeState by appViewModel.homeState.collectAsStateWithLifecycle()
    val recentSearches by appViewModel.recentSearches.collectAsStateWithLifecycle()
    val importState by appViewModel.importState.collectAsStateWithLifecycle()
    val exportState by appViewModel.exportState.collectAsStateWithLifecycle()
    val ioJobs by appViewModel.ioJobs.collectAsStateWithLifecycle()
    val projectFolderInfo by appViewModel.projectFolderInfo.collectAsStateWithLifecycle()

    val projectFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        appViewModel.onProjectFolderSelected(treeUri)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appViewModel.revalidateProjectFolder()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showImportDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showToolSearchDialog by remember { mutableStateOf(false) }

    fun navigateToProjectWorkspace(doc: ProjectDocument) {
        workspaceViewModel.openProjectDocument(doc, settings, isNarrowLandscape)
        if (doc.metadata.type.is3D) {
            navController.navigate("workspace_3d/${doc.metadata.id}")
        } else {
            navController.navigate("workspace_2d/${doc.metadata.id}")
        }
    }

    fun openProjectById(projectId: String) {
        appViewModel.loadProjectForOpen(projectId) { doc ->
            if (doc != null) {
                navigateToProjectWorkspace(doc)
            }
        }
    }

    HeavenStudioTheme(
        themeMode = settings.themeMode,
        uiScale = settings.uiScale,
        densityMode = settings.densityMode,
        largerTouchTargets = settings.largerTouchTargets,
        reducedMotion = settings.reducedMotion,
        highContrast = settings.highContrast,
        alwaysShowIconLabels = settings.showIconLabels
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(navController = navController, startDestination = StudioRoutes.HOME) {
            composable(StudioRoutes.HOME) {
                HomeScreen(
                    state = homeState,
                    recentSearches = recentSearches,
                    onFilterChange = appViewModel::setFilter,
                    onSortChange = appViewModel::setSort,
                    onSearchQueryChange = appViewModel::setSearchQuery,
                    onCommitSearch = appViewModel::commitSearchToHistory,
                    onClearRecentSearches = appViewModel::clearRecentSearches,
                    onToggleGridMode = appViewModel::toggleGridMode,
                    onToggleSelectProject = appViewModel::toggleSelectProject,
                    onEnterMultiSelect = appViewModel::enterMultiSelect,
                    onClearSelection = appViewModel::clearSelection,
                    onOpenProject = { id -> openProjectById(id) },
                    onNewVideo = {
                        appViewModel.createAndOpenDirectProject(ProjectType.VIDEO_EDITOR) { doc ->
                            navigateToProjectWorkspace(doc)
                        }
                    },
                    onNewDesign = {
                        appViewModel.createAndOpenDirectProject(ProjectType.DESIGN_2D) { doc ->
                            navigateToProjectWorkspace(doc)
                        }
                    },
                    onOpenImport = {
                        appViewModel.resetImportFlow()
                        showImportDialog = true
                    },
                    onOpenSettings = { navController.navigate(StudioRoutes.SETTINGS) },
                    onOpenHelp = { showHelpDialog = true },
                    onRenameProject = appViewModel::renameProject,
                    onDuplicateProject = appViewModel::duplicateProject,
                    onArchiveProjects = appViewModel::archiveProjects,
                    onRestoreProject = appViewModel::restoreProject,
                    onDeleteProjects = appViewModel::deleteProjects,
                    onExportProject = { doc ->
                        appViewModel.openExportForProject(doc)
                        showExportDialog = true
                    },
                    onRecoverProject = { id ->
                        appViewModel.recoverProject(id) { recoveredId -> openProjectById(recoveredId) }
                    },
                    onDiscardRecovery = appViewModel::discardRecovery,
                    folderInfo = projectFolderInfo,
                    onSelectProjectFolder = { projectFolderLauncher.launch(null) },
                    onDismissFolderOnboarding = appViewModel::dismissProjectFolderOnboarding,
                    onDismissFolderRevoked = appViewModel::dismissProjectFolderRevokedNotice
                )
            }

            composable(StudioRoutes.SETTINGS) {
                SettingsScreen(
                    settings = settings,
                    capabilities = appViewModel.deviceCapabilities,
                    onUpdate = appViewModel::updateSetting,
                    onResetAll = appViewModel::resetAllSettings,
                    onBack = { navController.popBackStack() },
                    folderInfo = projectFolderInfo,
                    onSelectProjectFolder = { projectFolderLauncher.launch(null) },
                    onVerifyProjectFolder = appViewModel::revalidateProjectFolder,
                    onDisconnectProjectFolder = appViewModel::disconnectProjectFolder
                )
            }

            composable(StudioRoutes.WORKSPACE_2D) {
                val shellState by workspaceViewModel.shell.collectAsStateWithLifecycle()
                val ui2D by workspaceViewModel.ui2D.collectAsStateWithLifecycle()
                Workspace2DScreen(
                    shellState = shellState,
                    ui2D = ui2D,
                    reducedMotion = settings.reducedMotion,
                    viewModel = workspaceViewModel,
                    onRequestHome = { navController.popBackStack(StudioRoutes.HOME, inclusive = false) },
                    onOpenToolSearch = { showToolSearchDialog = true },
                    onOpenExport = {
                        workspaceViewModel.shell.value.project?.let {
                            appViewModel.openExportForProject(it)
                            showExportDialog = true
                        }
                    },
                    onOpenSettings = { navController.navigate(StudioRoutes.SETTINGS) },
                    onOpenHelp = { showHelpDialog = true },
                    onLeaveConfirmed = {
                        workspaceViewModel.closeProjectSession()
                        navController.popBackStack(StudioRoutes.HOME, inclusive = false)
                    }
                )
            }

            composable(StudioRoutes.WORKSPACE_3D) {
                val shellState by workspaceViewModel.shell.collectAsStateWithLifecycle()
                val ui3D by workspaceViewModel.ui3D.collectAsStateWithLifecycle()
                Workspace3DScreen(
                    shellState = shellState,
                    ui3D = ui3D,
                    settings = settings,
                    renderTickFlow = workspaceViewModel.renderTick,
                    viewModel = workspaceViewModel,
                    onUpdateSetting = appViewModel::updateSetting,
                    onRequestHome = { navController.popBackStack(StudioRoutes.HOME, inclusive = false) },
                    onOpenToolSearch = { showToolSearchDialog = true },
                    onOpenExport = {
                        workspaceViewModel.commitLiveCameraToProject()
                        workspaceViewModel.shell.value.project?.let {
                            appViewModel.openExportForProject(it, ui3D.selectedObjectIds)
                            showExportDialog = true
                        }
                    },
                    onOpenSettings = { navController.navigate(StudioRoutes.SETTINGS) },
                    onOpenHelp = { showHelpDialog = true },
                    onLeaveConfirmed = {
                        workspaceViewModel.closeProjectSession()
                        navController.popBackStack(StudioRoutes.HOME, inclusive = false)
                    }
                )
            }
        }

        if (showImportDialog) {
            ImportFlowDialog(
                state = importState,
                ioJobs = ioJobs,
                onCategoryChange = appViewModel::setImportCategory,
                onFilePicked = { uri -> appViewModel.inspectPickedUri(context, uri) },
                onFilesPicked = { uris -> appViewModel.inspectPickedUris(context, uris) },
                onSelectBatchIndex = appViewModel::selectImportBatchIndex,
                onCancelJob = appViewModel::cancelIoJob,
                onReplaceToggle = appViewModel::setReplaceExistingImport,
                onImportClick = appViewModel::executeImport,
                onOpenImported = { id ->
                    showImportDialog = false
                    openProjectById(id)
                },
                onDismiss = { showImportDialog = false }
            )
        }

        if (showExportDialog) {
            ExportDialog(
                state = exportState,
                ioJobs = ioJobs,
                onUpdate = appViewModel::updateExportState,
                onCancelJob = appViewModel::cancelIoJob,
                onSavePreset = appViewModel::saveExportPresetToSettings,
                onExportNativeUri = { uri -> appViewModel.performNativeExportToUri(context, uri) },
                onDismiss = { showExportDialog = false }
            )
        }

        if (showHelpDialog) {
            HelpShortcutsDialog(onDismiss = { showHelpDialog = false })
        }

        if (showToolSearchDialog) {
            val shellState by workspaceViewModel.shell.collectAsStateWithLifecycle()
            val ui3D by workspaceViewModel.ui3D.collectAsStateWithLifecycle()
            val is3D = shellState.project?.metadata?.type?.is3D == true
            val searchItems = remember(is3D, ui3D.mode, ui3D.selectedObjectIds) {
                buildLocalToolSearchItems(is3D, ui3D.mode, ui3D.selectedObjectIds.isNotEmpty(), workspaceViewModel)
            }
            ToolCommandSearchDialog(items = searchItems, onDismiss = { showToolSearchDialog = false })
        }

            if (showSplash) {
                SplashScreen(
                    reducedMotion = settings.reducedMotion,
                    onFinished = { showSplash = false }
                )
            }
        }
    }
}

private fun buildLocalToolSearchItems(
    is3D: Boolean,
    mode3D: Mode3D,
    has3DSelection: Boolean,
    vm: WorkspaceViewModel
): List<ToolSearchItem> {
    if (!is3D) {
        return Tool2D.entries.map { tool ->
            ToolSearchItem(
                id = "t2d_${tool.name}",
                name = tool.label,
                category = "2D ${tool.group.label}",
                availabilityLabel = "Available",
                availableInCurrentMode = true,
                onSelect = { vm.select2DTool(tool) }
            )
        }
    }
    val list = mutableListOf<ToolSearchItem>()
    PrimitiveType.entries.forEach { p ->
        list += ToolSearchItem(
            id = "prim_${p.name}",
            name = "Add ${p.label}",
            category = "3D Basic Primitives",
            availabilityLabel = if (mode3D == Mode3D.OBJECT || mode3D == Mode3D.ANIMATE) "Available" else "Switches to Object Mode",
            availableInCurrentMode = mode3D == Mode3D.OBJECT || mode3D == Mode3D.ANIMATE,
            onSelect = {
                vm.set3DMode(Mode3D.OBJECT)
                vm.addPrimitive3D(p)
            }
        )
    }
    ModifierType.entries.forEach { m ->
        list += ToolSearchItem(
            id = "mod_${m.name}",
            name = "${m.label} Modifier",
            category = "3D Modifiers",
            availabilityLabel = if (has3DSelection) "Available" else "Select Mesh First",
            availableInCurrentMode = has3DSelection,
            onSelect = { if (has3DSelection) vm.addModifier3D(m) }
        )
    }
    EditTool3D.entries.forEach { e ->
        list += ToolSearchItem(
            id = "edit_${e.name}",
            name = e.label,
            category = "3D Mesh Edit Mode",
            availabilityLabel = if (mode3D == Mode3D.EDIT) "Available" else "Switches to Edit Mode",
            availableInCurrentMode = has3DSelection,
            onSelect = {
                if (has3DSelection) {
                    vm.set3DMode(Mode3D.EDIT)
                    vm.triggerEditTool(e)
                }
            }
        )
    }
    SculptBrushType.entries.forEach { b ->
        list += ToolSearchItem(
            id = "sculpt_${b.name}",
            name = "${b.label} Brush",
            category = "3D Sculpt Mode",
            availabilityLabel = if (mode3D == Mode3D.SCULPT) "Available" else "Switches to Sculpt Mode",
            availableInCurrentMode = has3DSelection,
            onSelect = {
                if (has3DSelection) {
                    vm.set3DMode(Mode3D.SCULPT)
                    vm.selectSculptBrush(b)
                }
            }
        )
    }
    list += ToolSearchItem(
        id = "toggle_move_mode",
        name = "Toggle Object Move Mode",
        category = "3D Viewport",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.toggleObjectMoveMode() }
    )
    list += ToolSearchItem(
        id = "add_human_character",
        name = "Create Multi-Part Human Character",
        category = "3D Domain Studios",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.addHumanCharacter3D() }
    )
    list += ToolSearchItem(
        id = "add_sports_hypercar",
        name = "Create Sports Hypercar",
        category = "3D Domain Studios",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.addHypercarVehicle3D() }
    )
    list += ToolSearchItem(
        id = "add_bezier_curve",
        name = "Add Bezier Curve / Spline",
        category = "3D Curves",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.createCurveObject3D(CurveSplineType.BEZIER) }
    )
    list += ToolSearchItem(
        id = "phase3_auto_skeleton",
        name = "Auto-Generate Skeleton (Character/Vehicle/Creature)",
        category = "3D Skeleton & Rigging",
        availabilityLabel = if (has3DSelection) "Available" else "Select Mesh First",
        availableInCurrentMode = has3DSelection,
        onSelect = {
            vm.set3DMode(Mode3D.SKELETON)
            vm.navigateLeft3D(LeftPanelPage3D.SKELETON_STUDIO)
            vm.generateAutomaticSkeleton(null)
        }
    )
    list += ToolSearchItem(
        id = "phase3_manual_skeleton",
        name = "Manual Bone Creator & Skeleton Studio",
        category = "3D Skeleton & Rigging",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.SKELETON)
            vm.navigateLeft3D(LeftPanelPage3D.SKELETON_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase3_auto_rig_bind",
        name = "Auto-Skin Bind & Weights Studio",
        category = "3D Skeleton & Rigging",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.RIGGING)
            vm.navigateLeft3D(LeftPanelPage3D.RIGGING_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase3_ik_constraints",
        name = "IK / FK, Pole Targets & Bone Constraints",
        category = "3D Skeleton & Rigging",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.SKELETON)
            vm.navigateLeft3D(LeftPanelPage3D.IK_CONSTRAINTS_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase3_rig_validation",
        name = "Rig Validation & Non-Destructive Pose Test",
        category = "3D Skeleton & Rigging",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.RIGGING)
            vm.navigateLeft3D(LeftPanelPage3D.RIG_VALIDATION_POSE)
            vm.runRigValidation()
        }
    )
    list += ToolSearchItem(
        id = "phase4_uv_unwrap_studio",
        name = "UV Unwrap Studio (Auto, Smart UV, LSCM, ABF, Projections)",
        category = "3D UV Mapping",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.UV_EDIT)
            vm.navigateLeft3D(LeftPanelPage3D.UV_UNWRAP_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase4_uv_seams_islands",
        name = "UV Seams, Islands & Manual Editing",
        category = "3D UV Mapping",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.UV_EDIT)
            vm.navigateLeft3D(LeftPanelPage3D.UV_SEAMS_ISLANDS)
        }
    )
    list += ToolSearchItem(
        id = "phase4_uv_pack_density",
        name = "UV Packing, Shared Atlas & Texel Density",
        category = "3D UV Mapping",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.UV_EDIT)
            vm.navigateLeft3D(LeftPanelPage3D.UV_PACK_DENSITY)
        }
    )
    list += ToolSearchItem(
        id = "phase4_uv_validation_prep",
        name = "UV Validation, Distortion & Bake Prep",
        category = "3D UV Mapping",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.UV_EDIT)
            vm.navigateLeft3D(LeftPanelPage3D.UV_VALIDATION_PREP)
            vm.runUvValidation()
        }
    )
    list += ToolSearchItem(
        id = "phase5_material_studio",
        name = "Material Studio & PBR Presets (22)",
        category = "3D Materials & Texturing",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.navigateLeft3D(LeftPanelPage3D.MATERIAL_STUDIO) }
    )
    list += ToolSearchItem(
        id = "phase5_shader_node_graph",
        name = "Shader & Material Node Graph (25 Nodes)",
        category = "3D Materials & Texturing",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.openShaderNodeEditor(null) }
    )
    list += ToolSearchItem(
        id = "phase5_texture_paint",
        name = "3D/2D Texture Painting & Procedural Generators",
        category = "3D Materials & Texturing",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.TEXTURE_PAINT)
            vm.navigateLeft3D(LeftPanelPage3D.TEXTURE_PAINT_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase5_texture_bake",
        name = "Texture Baking (Normal, AO, Curvature & ORM)",
        category = "3D Materials & Texturing",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = { vm.navigateLeft3D(LeftPanelPage3D.TEXTURE_BAKE_STUDIO) }
    )
    list += ToolSearchItem(
        id = "phase6_anim_studio",
        name = "3D Animation Studio (Timeline, Dope Sheet & F-Curve Graph)",
        category = "3D Animation & Mocap",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.ANIMATE)
            vm.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase6_bvh_retarget",
        name = "Mocap BVH Import & Retargeting Studio",
        category = "3D Animation & Mocap",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.ANIMATE)
            vm.setAnimRightSubTab(AnimWorkspaceSubTab.CHARACTER_RETARGET)
            vm.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase6_shape_keys",
        name = "Morph Targets / Shape Keys & Facial Lip-Sync",
        category = "3D Animation & Mocap",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.ANIMATE)
            vm.setAnimRightSubTab(AnimWorkspaceSubTab.SHAPE_KEYS)
            vm.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO)
        }
    )
    list += ToolSearchItem(
        id = "phase6_state_machine",
        name = "Animation State Machine & Mechanical Drivers",
        category = "3D Animation & Mocap",
        availabilityLabel = "Available",
        availableInCurrentMode = true,
        onSelect = {
            vm.set3DMode(Mode3D.ANIMATE)
            vm.setAnimRightSubTab(AnimWorkspaceSubTab.STATE_MACHINE)
            vm.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO)
        }
    )
    if (mode3D != Mode3D.OBJECT) {
        list += ToolSearchItem(
            id = "mode_exit_to_object",
            name = "Exit ${mode3D.label} Mode (Switch to Object Mode)",
            category = "3D Workspace",
            availabilityLabel = "Available",
            availableInCurrentMode = true,
            onSelect = { vm.set3DMode(Mode3D.OBJECT) }
        )
    }
    return list
}
