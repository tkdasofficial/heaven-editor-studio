package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.AdaptiveScalabilityConfig
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.Vec3d
import com.heaven.editor.studio.android.engine3d.Viewport3DRenderState
import com.heaven.editor.studio.android.engine3d.Viewport3DView
import com.heaven.editor.studio.android.engine3d.computeDynamicGridStep
import com.heaven.editor.studio.android.ui.components.ConfirmationDialog
import com.heaven.editor.studio.android.ui.components.DynamicHeaderToolButton
import com.heaven.editor.studio.android.ui.components.FloatingPrecisionController
import com.heaven.editor.studio.android.ui.components.NameInputDialog
import com.heaven.editor.studio.android.ui.components.ProjectDetailsDialog
import com.heaven.editor.studio.android.ui.components.StudioDropdownMenu
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.components.UnsavedChangesDialog
import com.heaven.editor.studio.android.ui.components.UvEditorPane
import com.heaven.editor.studio.android.ui.components.selectedTool3DIcon
import com.heaven.editor.studio.android.ui.theme.AxisXColor
import com.heaven.editor.studio.android.ui.theme.AxisYColor
import com.heaven.editor.studio.android.ui.theme.AxisZColor
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.LocalStudioMetrics
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun Workspace3DScreen(
    shellState: WorkspaceShellState,
    ui3D: Workspace3DUiState,
    settings: AppSettings,
    renderTick: Long = 0L,
    renderTickFlow: kotlinx.coroutines.flow.StateFlow<Long>? = null,
    viewModel: WorkspaceViewModel,
    onUpdateSetting: ((AppSettings) -> AppSettings) -> Unit = {},
    onRequestHome: () -> Unit,
    onOpenToolSearch: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onLeaveConfirmed: () -> Unit
) {
    val doc = shellState.project ?: return
    if (doc.metadata.type == ProjectType.VIDEO_EDITOR) {
        VideoWorkspaceScreen(
            shellState = shellState,
            ui3D = ui3D,
            settings = settings,
            renderTick = renderTick,
            renderTickFlow = renderTickFlow,
            viewModel = viewModel,
            onOpenToolSearch = onOpenToolSearch,
            onOpenExport = onOpenExport,
            onOpenSettings = onOpenSettings,
            onOpenHelp = onOpenHelp,
            onLeaveConfirmed = onLeaveConfirmed
        )
        return
    }
    val scene = doc.state3D
    val selectedObjects = remember(scene.objects, ui3D.selectedObjectIds) {
        scene.objects.filter { it.id in ui3D.selectedObjectIds }
    }
    val primarySelected = remember(selectedObjects, ui3D.primarySelectedObjectId) {
        selectedObjects.firstOrNull { it.id == ui3D.primarySelectedObjectId } ?: selectedObjects.firstOrNull()
    }
    val leftScrollStates = remember { LeftPanelPage3D.entries.associateWith { ScrollState(0) } }
    val rightScrollStates = remember { RightPanelPage3D.entries.associateWith { ScrollState(0) } }
    val animTabScrollStates = remember { AnimWorkspaceSubTab.entries.associateWith { ScrollState(0) } }
    val hierarchyListState = rememberLazyListState()
    val organizeScrollState = rememberScrollState()

    val manualRebaseNonce by viewModel.manualRebaseNonce.collectAsStateWithLifecycle()
    val adaptiveConfig = remember(
        viewModel.deviceCapabilities,
        settings.viewportQuality,
        scene.largeWorld.customRenderDistanceMeters
    ) {
        viewModel.adaptiveConfigFor(settings, scene, isInteracting = false)
    }

    var showProjectMenu by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var showProjectInfoDialog by remember { mutableStateOf(false) }
    var showDeleteObjectConfirm by remember { mutableStateOf(false) }
    var nameDialogError by remember { mutableStateOf<String?>(null) }

    val handleLeaveRequest = {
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

    BackHandler {
        when {
            ui3D.nodeEditorOpen -> viewModel.closeShaderNodeEditor()
            ui3D.texture2DEditorOpen -> viewModel.setTexture2DEditorOpen(false)
            ui3D.organizePanelOpen -> viewModel.closeOrganizePanel3D()
            ui3D.activeSidePanel == SidePanel3D.LEFT && ui3D.leftNavStack.size > 1 -> viewModel.navigateLeftBack3D()
            ui3D.activeSidePanel == SidePanel3D.RIGHT && ui3D.rightNavStack.size > 1 -> viewModel.navigateRightBack3D()
            ui3D.activeSidePanel != SidePanel3D.NONE -> viewModel.close3DPanels()
            else -> handleLeaveRequest()
        }
    }

    val sc = LocalStudioColors.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.backdrop)
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).union(WindowInsets.ime))
            .clipToBounds()
    ) {
    val workspaceMaxW = maxWidth
    val workspaceMaxH = maxHeight
    val isCompactWorkspaceHeight = maxHeight < 480.dp
    val panelWidth = (maxWidth * 0.27f).coerceIn(196.dp, 240.dp)
    val showLeft = ui3D.activeSidePanel == SidePanel3D.LEFT
    val showRight = ui3D.activeSidePanel == SidePanel3D.RIGHT
    val canClearLeft = showLeft && (maxWidth - panelWidth - 28.dp) >= 240.dp
    val canClearRight = showRight && (maxWidth - panelWidth - 28.dp) >= 240.dp
    val orgStartPad = if (showLeft) panelWidth + 32.dp else 10.dp
    val orgEndPad = if (showRight) panelWidth + 32.dp else 10.dp
    val orgMaxWidth = (workspaceMaxW - orgStartPad - orgEndPad).coerceAtLeast(180.dp)

    val activeHeaderFeatures = remember(ui3D, scene.snapMode) {
        viewModel.activeFeatures3D(scene)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Clean, Balanced Top Toolbar
        MinimalTopBar3D(
            canUndo = shellState.canUndo,
            canRedo = shellState.canRedo,
            ui3D = ui3D,
            displayMode = scene.displayMode,
            liveCameraFlow = viewModel.liveCamera3D,
            activeFeatures = activeHeaderFeatures,
            showProjectMenu = showProjectMenu,
            onToggleProjectMenu = { showProjectMenu = it },
            onHomeBack = handleLeaveRequest,
            onSaveNow = { viewModel.saveNow() },
            onUndo = { viewModel.undo() },
            onRedo = { viewModel.redo() },
            onToggleLeftPanel = { viewModel.toggle3DLeftPanel() },
            onToggleOrganizePanel = { viewModel.toggleOrganizePanel3D() },
            onToggleRightPanel = { viewModel.toggle3DRightPanel() },
            onCycleDisplayMode = {
                val entries = ViewportDisplayMode.entries
                val next = entries[(entries.indexOf(scene.displayMode) + 1) % entries.size]
                viewModel.update3DScene("Display: ${next.label}") { it.copy(displayMode = next) }
            },
            onToggleProjection = {
                val curCam = viewModel.liveCamera3D.value
                val next = if (curCam.projection == ProjectionMode.PERSPECTIVE) {
                    ProjectionMode.ORTHOGRAPHIC
                } else {
                    ProjectionMode.PERSPECTIVE
                }
                viewModel.update3DScene("Projection: ${next.label}") { it.copy(camera = curCam.copy(projection = next)) }
            },
            onToggleMoveMode = { viewModel.toggleObjectMoveMode() },
            onToggleAnimateMode = {
                viewModel.set3DMode(if (ui3D.mode == Mode3D.ANIMATE) Mode3D.OBJECT else Mode3D.ANIMATE)
            },
            onTogglePrecisionController = { viewModel.togglePrecisionController3D() },
            onDynamicHeaderToolClick = { viewModel.onDynamicHeaderToolClick3D() },
            onToggleHeaderFeature = { featureId -> viewModel.toggleHeaderFeature3D(featureId) },
            onOpenRename = { nameDialogError = null; showRenameDialog = true },
            onOpenSaveAs = { nameDialogError = null; showSaveAsDialog = true },
            onOpenDetails = { showProjectInfoDialog = true },
            onOpenExport = onOpenExport,
            onOpenToolSearch = onOpenToolSearch,
            onOpenSettings = onOpenSettings,
            onOpenHelp = onOpenHelp
        )

        // Main Workspace Area below Top Bar: Fixed Viewport + Bottom Dock
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(sc.backdrop)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Centered 3D Preview Viewport (Auto Fit 16:9 / Compact 16:9 / Expanded)
                val viewportPaddingH = if (settings.viewportLayoutMode == ViewportLayoutMode.EXPANDED) 4.dp else 10.dp
                val viewportPaddingV = if (settings.viewportLayoutMode == ViewportLayoutMode.EXPANDED) 4.dp else 6.dp
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = viewportPaddingH, vertical = viewportPaddingV),
                    contentAlignment = Alignment.Center
                ) {
                    val (vpWidth, vpHeight) = when (settings.viewportLayoutMode) {
                        ViewportLayoutMode.EXPANDED -> maxWidth to maxHeight
                        ViewportLayoutMode.COMPACT -> {
                            val targetAspect = 16f / 9f
                            val widthFromHeight = maxHeight * targetAspect
                            val (fitW, fitH) = if (widthFromHeight <= maxWidth) {
                                widthFromHeight to maxHeight
                            } else {
                                maxWidth to (maxWidth / targetAspect)
                            }
                            (fitW * 0.84f) to (fitH * 0.84f)
                        }
                        ViewportLayoutMode.AUTO_FIT -> {
                            val targetAspect = 16f / 9f
                            val widthFromHeight = maxHeight * targetAspect
                            if (widthFromHeight <= maxWidth) {
                                widthFromHeight to maxHeight
                            } else {
                                maxWidth to (maxWidth / targetAspect)
                            }
                        }
                    }

                    val inUvMode = ui3D.mode == Mode3D.UV_EDIT
                    val uvLayout = if (inUvMode) ui3D.uvEditorLayoutMode else UvEditorLayoutMode.VIEWPORT_ONLY
                    val show2DPaintPane = (ui3D.mode == Mode3D.TEXTURE_PAINT && ui3D.paintSettings.texturePaintLayoutSplit) || ui3D.texture2DEditorOpen
                    val show3DViewport = uvLayout != UvEditorLayoutMode.UV_ONLY
                    val show2DUvEditor = !show2DPaintPane && inUvMode && uvLayout != UvEditorLayoutMode.VIEWPORT_ONLY
                    val activeUvMesh = remember(primarySelected, scene.objects, ui3D.selectedObjectIds) {
                        selectedObjects.firstOrNull { it.kind == ObjectKind3D.MESH }
                            ?: primarySelected?.takeIf { it.kind == ObjectKind3D.MESH }
                    }
                    val activeUvMap = activeUvMesh?.uvData?.activeMap

                    Box(
                        modifier = Modifier
                            .size(width = vpWidth.coerceAtLeast(1.dp), height = vpHeight.coerceAtLeast(1.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(scene.environment.backgroundArgb))
                            .border(1.dp, sc.hairlineBorder, RoundedCornerShape(8.dp))
                            .testTag("viewport_3d_frame")
                    ) {
                        val targetArmObj = remember(scene.objects, ui3D.selectedObjectIds) {
                            viewModel.resolveTargetArmatureFromList(scene.objects)
                        }

                        Row(modifier = Modifier.fillMaxSize()) {
                            if (show3DViewport) {
                                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                    Viewport3DLeafHost(
                                        scene = scene,
                                        ui3D = ui3D,
                                        settings = settings,
                                        adaptiveConfig = adaptiveConfig,
                                        manualRebaseNonce = manualRebaseNonce,
                                        renderTick = renderTick,
                                        renderTickFlow = renderTickFlow,
                                        targetArmObj = targetArmObj,
                                        primarySelected = primarySelected,
                                        viewModel = viewModel
                                    )

                                    val leftOverlayEdge = when {
                                        ui3D.organizePanelOpen -> orgStartPad + minOf(panelWidth, orgMaxWidth)
                                        showLeft -> panelWidth + 28.dp
                                        else -> 0.dp
                                    }
                                    val vpLeftInWorkspace = ((workspaceMaxW - vpWidth) * 0.5f).coerceAtLeast(0.dp)
                                    val hudTopStartAvoidPad = (leftOverlayEdge - vpLeftInWorkspace + 6.dp)
                                        .coerceIn(0.dp, (vpWidth - 150.dp).coerceAtLeast(0.dp))

                                    Viewport3DOverlayHUD(
                                        scene = scene,
                                        ui3D = ui3D,
                                        liveCameraFlow = viewModel.liveCamera3D,
                                        topStartAvoidPad = hudTopStartAvoidPad,
                                        onFrameAll = { viewModel.frameAll3D() },
                                        onExitIsolate = { viewModel.toggleIsolateSelected3D() },
                                        onExitBoxSelect = { viewModel.toggleBoxSelectMode3D() },
                                        onExitPlaceBone = { viewModel.toggleTapToPlaceBoneMode() },
                                        onExitWeightPaint = { viewModel.toggleWeightPaintMode() },
                                        onExitProportional = { viewModel.setProportionalEditing(false) },
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    // Minimal Empty Scene Guidance
                                    if (scene.objects.isEmpty()) {
                                        Surface(
                                            modifier = Modifier.align(Alignment.Center).testTag("empty_3d_scene_hint"),
                                            color = sc.panelElevated.copy(alpha = 0.94f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, sc.hairlineBorder)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text("Empty Scene", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Button(
                                                        onClick = { viewModel.addPrimitive3D(PrimitiveType.CUBE) },
                                                        colors = ButtonDefaults.buttonColors(containerColor = sc.activeFill, contentColor = sc.onActiveFill),
                                                        shape = CircleShape,
                                                        modifier = Modifier.defaultMinSize(minHeight = 38.dp).testTag("empty_add_cube")
                                                    ) {
                                                        Text("+ Cube", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                    OutlinedButton(
                                                        onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.PRIMITIVE_SHAPES) },
                                                        shape = CircleShape,
                                                        colors = ButtonDefaults.outlinedButtonColors(
                                                            containerColor = sc.buttonIdleFill,
                                                            contentColor = sc.buttonIdleLabel
                                                        ),
                                                        border = BorderStroke(1.dp, sc.buttonIdleBorder),
                                                        modifier = Modifier.defaultMinSize(minHeight = 38.dp)
                                                    ) {
                                                        Text("Primitives", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (show3DViewport && (show2DUvEditor || show2DPaintPane)) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight()
                                        .background(sc.hairlineBorder)
                                )
                            }

                            if (show2DPaintPane) {
                                Texture2DPaintPane(
                                    ui3D = ui3D,
                                    scene = scene,
                                    viewModel = viewModel,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            } else if (show2DUvEditor) {
                                UvEditorPane(
                                    activeObject = activeUvMesh,
                                    uvMap = activeUvMap,
                                    seamCount = activeUvMesh?.uvData?.seamEdges?.size ?: 0,
                                    selection = ui3D.uvSelection,
                                    transformTool = ui3D.uvTransformTool,
                                    overlayMode = ui3D.uvOverlayMode,
                                    layoutMode = ui3D.uvEditorLayoutMode,
                                    snapToGrid = ui3D.uvSnapToGrid,
                                    gridSubdivisions = ui3D.uvGridSubdivisions,
                                    snapToPixels = ui3D.uvSnapToPixels,
                                    previewSnapshot = ui3D.pendingUvPreview,
                                    uvRevision = ui3D.uvRevision,
                                    onLayoutModeChange = { viewModel.setUvEditorLayoutMode(it) },
                                    onSelectionModeChange = { viewModel.setUvSelectionMode(it) },
                                    onTransformToolChange = { viewModel.setUvTransformTool(it) },
                                    onCycleOverlay = { viewModel.cycleUvOverlayMode() },
                                    onToggleGridSnap = { viewModel.setUvSnapToGrid(!ui3D.uvSnapToGrid) },
                                    onTogglePixelSnap = { viewModel.setUvSnapToPixels(!ui3D.uvSnapToPixels) },
                                    onTapSelect = { u, v, r, add -> viewModel.tapSelectUv(u, v, r, add) },
                                    onBoxSelect = { u0, v0, u1, v1, add -> viewModel.boxSelectUv(u0, v0, u1, v1, add) },
                                    onLassoSelect = { poly, add -> viewModel.lassoSelectUv(poly, add) },
                                    onDragTransform = { du, dv, tool -> viewModel.dragTransformUv(du, dv, tool) },
                                    onDragTransformEnd = { viewModel.finishInteractiveEdit3D() },
                                    onConfirmPreview = { viewModel.confirmUvPreview() },
                                    onDiscardPreview = { viewModel.discardUvPreview() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                        }

                        // Compact UV Split toggle pill when in UV_EDIT & VIEWPORT_ONLY so user can return to 2D UV pane
                        if (inUvMode && !show2DUvEditor) {
                            Surface(
                                color = sc.panelElevated.copy(alpha = 0.92f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, sc.hairlineBorder),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .clip(CircleShape)
                                    .clickable { viewModel.setUvEditorLayoutMode(UvEditorLayoutMode.SPLIT) }
                                    .testTag("uv_reopen_split_button")
                            ) {
                                Text(
                                    text = "Show UV Editor",
                                    color = sc.textPrimary,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // Compact Docked Bottom Controls (Animation Dock + Operation Strip + Icon-First Toolbar)
                Workspace3DBottomDockContainer(
                    canClearLeft = canClearLeft,
                    canClearRight = canClearRight,
                    panelWidth = panelWidth,
                    reducedMotion = settings.reducedMotion,
                    compactHeight = isCompactWorkspaceHeight,
                    ui3D = ui3D,
                    scene = scene,
                    primarySelected = primarySelected,
                    viewModel = viewModel
                )
            }
        }
    }

    // Full-Height Left Slide-In Drawer + Edge Close Arrow Handle (extends over top bar opening button)
    val slideDurationMs = 240
    androidx.compose.animation.AnimatedVisibility(
        visible = showLeft,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight(),
        enter = if (settings.reducedMotion) {
            fadeIn(snap())
        } else {
            slideInHorizontally(
                animationSpec = tween(durationMillis = slideDurationMs, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                initialOffsetX = { -it }
            ) + fadeIn(tween(durationMillis = 160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        },
        exit = if (settings.reducedMotion) {
            fadeOut(snap())
        } else {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = slideDurationMs, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                targetOffsetX = { -it }
            ) + fadeOut(tween(durationMillis = 160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        },
        label = "leftDrawerSlide"
    ) {
        Row(
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LeftPanelContainer3D(
                width = panelWidth,
                ui3D = ui3D,
                scene = scene,
                selectedObjects = selectedObjects,
                primarySelected = primarySelected,
                reducedMotion = settings.reducedMotion,
                viewModel = viewModel,
                leftScrollStates = leftScrollStates,
                hierarchyListState = hierarchyListState,
                animTabScrollStates = animTabScrollStates
            )
            PanelEdgeCloseHandle3D(
                isLeftPanel = true,
                testTag = "left_panel_edge_close",
                onClose = { viewModel.close3DPanels() }
            )
        }
    }

    // Full-Height Right Slide-In Drawer + Edge Close Arrow Handle (extends over top bar opening button)
    androidx.compose.animation.AnimatedVisibility(
        visible = showRight,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight(),
        enter = if (settings.reducedMotion) {
            fadeIn(snap())
        } else {
            slideInHorizontally(
                animationSpec = tween(durationMillis = slideDurationMs, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                initialOffsetX = { it }
            ) + fadeIn(tween(durationMillis = 160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        },
        exit = if (settings.reducedMotion) {
            fadeOut(snap())
        } else {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = slideDurationMs, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                targetOffsetX = { it }
            ) + fadeOut(tween(durationMillis = 160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        },
        label = "rightDrawerSlide"
    ) {
        Row(
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PanelEdgeCloseHandle3D(
                isLeftPanel = false,
                testTag = "right_panel_edge_close",
                onClose = { viewModel.close3DPanels() }
            )
            RightPanelContainer3D(
                width = panelWidth,
                ui3D = ui3D,
                scene = scene,
                settings = settings,
                primarySelected = primarySelected,
                adaptiveConfig = adaptiveConfig,
                reducedMotion = settings.reducedMotion,
                viewModel = viewModel,
                onUpdateSetting = onUpdateSetting,
                onRequestDeleteConfirm = { showDeleteObjectConfirm = true },
                rightScrollStates = rightScrollStates
            )
        }
    }

    // Independent Organize Panel (never mutates Left or Right Panel state)
    androidx.compose.animation.AnimatedVisibility(
        visible = ui3D.organizePanelOpen,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(start = orgStartPad, top = 52.dp, end = orgEndPad),
        enter = if (settings.reducedMotion) fadeIn(snap()) else fadeIn(tween(150)),
        exit = if (settings.reducedMotion) fadeOut(snap()) else fadeOut(tween(120)),
        label = "organizePanelFloat"
    ) {
        OrganizePanelContainer3D(
            width = minOf(panelWidth, orgMaxWidth),
            maxHeight = (workspaceMaxH - 124.dp).coerceAtLeast(160.dp),
            ui3D = ui3D,
            selectedObjects = selectedObjects,
            viewModel = viewModel,
            onClose = { viewModel.closeOrganizePanel3D() },
            onRequestDeleteConfirm = { showDeleteObjectConfirm = true },
            scrollState = organizeScrollState
        )
    }

    if (ui3D.precisionController.enabled) {
        val activeOpLabel = ui3D.lastSelectedTool3D?.label ?: ui3D.mode.label
        val stepLabel = "${ui3D.transformTool.label} • ${ui3D.axisConstraint.label}"
        FloatingPrecisionController(
            state = ui3D.precisionController,
            workspaceWidth = workspaceMaxW,
            workspaceHeight = workspaceMaxH,
            activeLabel = activeOpLabel,
            stepLabel = stepLabel,
            is3D = true,
            axisConstraint = ui3D.axisConstraint,
            activeTransformTool = ui3D.transformTool,
            onDragOffsetDelta = { dx, dy, ww, wh, pw, ph ->
                viewModel.updatePrecisionControllerPosition3D(dx, dy, ww, wh, pw, ph)
            },
            onSizeScaleChange = { viewModel.updatePrecisionControllerSettings3D(sizeScale = it) },
            onSensitivityChange = { viewModel.updatePrecisionControllerSettings3D(sensitivity = it) },
            onToggleSettings = { viewModel.updatePrecisionControllerSettings3D(settingsExpanded = it) },
            onNudgeDrag = { dx, dy -> viewModel.applyPrecisionNudge3D(dx, dy, isContinuous = true) },
            onNudgeEnd = { viewModel.finishInteractiveEdit3D() },
            onStep = { sign -> viewModel.applyPrecisionStep3D(sign) },
            onSelectAxis3D = { viewModel.setAxisConstraint3D(it) },
            onSelectTransformTool3D = { viewModel.set3DTransformTool(it) },
            onClose = { viewModel.setPrecisionControllerEnabled3D(false) }
        )
    }

    if (ui3D.nodeEditorOpen) {
        ShaderNodeEditorOverlay(ui3D = ui3D, scene = scene, viewModel = viewModel)
    }
    }

    if (showUnsavedDialog) {
        val isSaving = shellState.saveState == SaveState.SAVING
        UnsavedChangesDialog(
            projectName = doc.metadata.name,
            isSaving = isSaving,
            errorText = shellState.saveErrorMessage,
            onSaveAndLeave = {
                viewModel.saveNow(isAutosave = false) {
                    showUnsavedDialog = false
                    onLeaveConfirmed()
                }
            },
            onLeaveWithoutSaving = {
                viewModel.discardRecoverySnapshotForCurrentProject()
                showUnsavedDialog = false
                onLeaveConfirmed()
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
                viewModel.renameCurrentProject(next) { err ->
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
                viewModel.saveAsCopy(next) { err ->
                    if (err != null) nameDialogError = err else showSaveAsDialog = false
                }
            },
            onDismiss = { showSaveAsDialog = false }
        )
    }

    if (showProjectInfoDialog) {
        ProjectDetailsDialog(project = doc, onDismiss = { showProjectInfoDialog = false })
    }

    if (showDeleteObjectConfirm) {
        ConfirmationDialog(
            title = "Delete Selected Object(s)?",
            message = "Remove ${selectedObjects.size} selected object(s) and their keyframes from the scene?",
            confirmLabel = "Delete",
            isDestructive = true,
            onConfirm = {
                viewModel.deleteSelected3D()
                showDeleteObjectConfirm = false
            },
            onDismiss = { showDeleteObjectConfirm = false }
        )
    }
}

@Composable
private fun MinimalTopBar3D(
    canUndo: Boolean,
    canRedo: Boolean,
    ui3D: Workspace3DUiState,
    displayMode: ViewportDisplayMode,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>,
    activeFeatures: List<HeaderActiveFeature>,
    showProjectMenu: Boolean,
    onToggleProjectMenu: (Boolean) -> Unit,
    onHomeBack: () -> Unit,
    onSaveNow: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleLeftPanel: () -> Unit,
    onToggleOrganizePanel: () -> Unit,
    onToggleRightPanel: () -> Unit,
    onCycleDisplayMode: () -> Unit,
    onToggleProjection: () -> Unit,
    onToggleMoveMode: () -> Unit,
    onToggleAnimateMode: () -> Unit,
    onTogglePrecisionController: () -> Unit,
    onDynamicHeaderToolClick: () -> Unit,
    onToggleHeaderFeature: (String) -> Unit,
    onOpenRename: () -> Unit,
    onOpenSaveAs: () -> Unit,
    onOpenDetails: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenToolSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit
) {
    val sc = LocalStudioColors.current
    val organizeOpen = ui3D.organizePanelOpen
    val leftPanelOpen = ui3D.activeSidePanel == SidePanel3D.LEFT
    val rightPanelOpen = ui3D.activeSidePanel == SidePanel3D.RIGHT

    Surface(color = sc.panelElevated) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left cluster: Back, Tools Toggle, Organize, and the 4 viewport mode controls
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
                    onClick = onHomeBack
                )
                Box(
                    modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!leftPanelOpen) {
                        StudioIconButton(
                            icon = Icons.Rounded.Menu,
                            label = "Tools Panel",
                            testTag = "left_panel_toggle",
                            selected = false,
                            shape = CircleShape,
                            compact = true,
                            onClick = onToggleLeftPanel
                        )
                    }
                }
                StudioIconButton(
                    icon = Icons.Outlined.FolderOpen,
                    label = "Organize",
                    testTag = "top_organize_button",
                    selected = organizeOpen,
                    shape = CircleShape,
                    compact = true,
                    onClick = onToggleOrganizePanel
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(sc.hairlineBorder)
                )
                val displayIcon = when (displayMode) {
                    ViewportDisplayMode.WIREFRAME -> Icons.Outlined.GridOn
                    ViewportDisplayMode.SOLID -> Icons.Outlined.ViewInAr
                    ViewportDisplayMode.MATERIAL_PREVIEW -> Icons.Outlined.Palette
                    ViewportDisplayMode.RENDERED_PREVIEW -> Icons.Outlined.WbSunny
                    ViewportDisplayMode.X_RAY -> Icons.Outlined.FilterNone
                }
                StudioIconButton(
                    icon = displayIcon,
                    label = "Shading: ${displayMode.label}",
                    testTag = "viewport_display_mode_toggle",
                    selected = displayMode != ViewportDisplayMode.SOLID,
                    shape = CircleShape,
                    compact = true,
                    onClick = onCycleDisplayMode
                )
                TopBarProjectionToggle(
                    liveCameraFlow = liveCameraFlow,
                    onToggleProjection = onToggleProjection
                )
                StudioIconButton(
                    icon = if (ui3D.objectMoveMode) Icons.Outlined.OpenWith else Icons.Outlined.Autorenew,
                    label = if (ui3D.objectMoveMode) "Move Object" else "Orbit Camera",
                    testTag = "object_move_mode_toggle",
                    selected = ui3D.objectMoveMode,
                    shape = CircleShape,
                    compact = true,
                    onClick = onToggleMoveMode
                )
                StudioIconButton(
                    icon = Icons.Outlined.Animation,
                    label = "Animate Mode",
                    testTag = "viewport_animate_mode_toggle",
                    selected = ui3D.mode == Mode3D.ANIMATE,
                    shape = CircleShape,
                    compact = true,
                    onClick = onToggleAnimateMode
                )
                StudioIconButton(
                    icon = Icons.Outlined.ControlCamera,
                    label = if (ui3D.precisionController.enabled) "Precision Controller ON" else "Precision Controller OFF",
                    testTag = "precision_controller_toggle",
                    selected = ui3D.precisionController.enabled,
                    shape = CircleShape,
                    compact = true,
                    onClick = onTogglePrecisionController
                )
                DynamicHeaderToolButton(
                    toolIcon = ui3D.lastSelectedTool3D?.let(::selectedTool3DIcon),
                    toolLabel = ui3D.lastSelectedTool3D?.label,
                    isToolActive = ui3D.isHeaderToolActive,
                    precisionControllerActive = ui3D.precisionController.enabled,
                    activeFeatures = activeFeatures,
                    onSingleActionClick = onDynamicHeaderToolClick,
                    onToggleFeature = onToggleHeaderFeature
                )
            }

            Spacer(Modifier.width(8.dp))

            // Right cluster: Undo/Redo, Inspector Toggle, and Project Menu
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
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(sc.hairlineBorder)
                )
                Box(
                    modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!rightPanelOpen) {
                        StudioIconButton(
                            icon = Icons.Outlined.Tune,
                            label = "Properties Panel",
                            testTag = "right_panel_toggle",
                            selected = false,
                            shape = CircleShape,
                            compact = true,
                            onClick = onToggleRightPanel
                        )
                    }
                }
                Box {
                    StudioIconButton(
                        icon = Icons.Outlined.MoreVert,
                        label = "Project Menu",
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
                            text = { Text("Tool Search", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenToolSearch() }
                        )
                        DropdownMenuItem(
                            text = { Text("Export…", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onOpenExport() }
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
                        HorizontalDivider(color = sc.hairlineBorder)
                        DropdownMenuItem(
                            text = { Text("Close Project", color = sc.textPrimary) },
                            leadingIcon = { Icon(Icons.Outlined.Close, null, tint = sc.textSecondary) },
                            onClick = { onToggleProjectMenu(false); onHomeBack() }
                        )
                    }
                }
            }
        }
    }
    HorizontalDivider(color = sc.hairlineBorder)
}

@Composable
private fun TopBarProjectionToggle(
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>,
    onToggleProjection: () -> Unit
) {
    val projection by remember(liveCameraFlow) {
        liveCameraFlow.map { it.projection }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = liveCameraFlow.value.projection)
    val isOrtho = projection == ProjectionMode.ORTHOGRAPHIC
    StudioIconButton(
        icon = if (isOrtho) Icons.Outlined.CropSquare else Icons.Outlined.Videocam,
        label = if (isOrtho) "Projection: Orthographic" else "Projection: Perspective",
        testTag = "viewport_projection_toggle",
        selected = isOrtho,
        shape = CircleShape,
        compact = true,
        onClick = onToggleProjection
    )
}

// =========================================================================
// BOTTOM CONTEXTUAL OPERATION STRIP + SCROLLABLE HORIZONTAL TOOLBAR
// =========================================================================

@Composable
private fun ActiveOperationControlStrip3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel
) {
    val op = ui3D.activeBottomOp
    val showStrip = when (op) {
        BottomOp3D.MOVE,
        BottomOp3D.ROTATE,
        BottomOp3D.SCALE,
        BottomOp3D.STRETCH,
        BottomOp3D.TAPER,
        BottomOp3D.UNIFORM_THICKNESS,
        BottomOp3D.EXTRUDE,
        BottomOp3D.INSET,
        BottomOp3D.BEVEL,
        BottomOp3D.LOOP_CUT,
        BottomOp3D.KNIFE,
        BottomOp3D.PROPORTIONAL,
        BottomOp3D.AXIS_CONSTRAINT -> true
        else -> false
    }
    if (!showStrip) return

    val sc = LocalStudioColors.current
    Surface(
        color = sc.panelElevated,
        shape = CircleShape,
        border = BorderStroke(1.dp, sc.hairlineBorder),
        modifier = Modifier.widthIn(max = 560.dp).testTag("active_op_control_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = op.label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = sc.textPrimary
            )

            if (primarySelected == null && op != BottomOp3D.AXIS_CONSTRAINT && op != BottomOp3D.PROPORTIONAL) {
                Text(
                    "Select an object in the viewport to adjust ${op.label.lowercase()}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { viewModel.selectBottomOp3D(BottomOp3D.SELECT) },
                    modifier = Modifier.size(26.dp).clip(CircleShape).testTag("active_op_strip_close")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close ${op.label}",
                        tint = sc.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                return@Row
            }

            when (op) {
                BottomOp3D.MOVE -> {
                    AxisConstraintPills3D(ui3D.axisConstraint, includeAll = false) { viewModel.setAxisConstraint3D(it) }
                    val step = maxOf(0.25, scene.camera.distance * 0.04)
                    val (dx, dy, dz) = axisUnitVector(ui3D.axisConstraint)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Step ${formatCompactMeters(step)}",
                        style = StudioMonoTextStyle,
                        color = sc.textSecondary
                    )
                    OpStepButton("-${formatCompactMeters(step)}", "op_move_dec") {
                        nudgeAxisTransform(viewModel, TransformTool3D.MOVE, -dx, -dy, -dz, step)
                    }
                    OpStepButton("+${formatCompactMeters(step)}", "op_move_inc") {
                        nudgeAxisTransform(viewModel, TransformTool3D.MOVE, dx, dy, dz, step)
                    }
                }
                BottomOp3D.ROTATE -> {
                    AxisConstraintPills3D(ui3D.axisConstraint, includeAll = false) { viewModel.setAxisConstraint3D(it) }
                    val sel = primarySelected ?: return@Row
                    val t = sel.transform
                    val curDeg = when (ui3D.axisConstraint) {
                        AxisConstraint3D.X -> t.rotX
                        AxisConstraint3D.Z -> t.rotZ
                        else -> t.rotY
                    }
                    Slider(
                        value = curDeg.coerceIn(-180f, 180f),
                        onValueChange = { deg ->
                            viewModel.updateSelectedObjects3D("Rotate ${ui3D.axisConstraint.label}", isContinuous = true) { obj ->
                                val next = when (ui3D.axisConstraint) {
                                    AxisConstraint3D.X -> obj.transform.copy(rotX = deg)
                                    AxisConstraint3D.Z -> obj.transform.copy(rotZ = deg)
                                    else -> obj.transform.copy(rotY = deg)
                                }
                                obj.copy(transform = next)
                            }
                        },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = -180f..180f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                    Text("${curDeg.roundToInt()}°", style = StudioMonoTextStyle, color = sc.textPrimary)
                }
                BottomOp3D.SCALE -> {
                    val sel = primarySelected ?: return@Row
                    val t = sel.transform
                    val curScale = when (ui3D.axisConstraint) {
                        AxisConstraint3D.X -> t.scaleX
                        AxisConstraint3D.Y -> t.scaleY
                        AxisConstraint3D.Z -> t.scaleZ
                        AxisConstraint3D.ALL -> (t.scaleX + t.scaleY + t.scaleZ) / 3.0
                    }
                    AxisConstraintPills3D(ui3D.axisConstraint, includeAll = true) { viewModel.setAxisConstraint3D(it) }
                    Slider(
                        value = curScale.toFloat().coerceIn(0.1f, 5.0f),
                        onValueChange = { s ->
                            val targetAxis = if (ui3D.symmetricalScale) AxisConstraint3D.ALL else ui3D.axisConstraint
                            viewModel.stretchSelected3D(targetAxis, s.toDouble(), isContinuous = true)
                        },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = 0.1f..5.0f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                    Text(String.format(Locale.US, "%.2fx", curScale), style = StudioMonoTextStyle, color = sc.textPrimary)
                }
                BottomOp3D.STRETCH -> {
                    val axis = if (ui3D.axisConstraint == AxisConstraint3D.ALL) AxisConstraint3D.Y else ui3D.axisConstraint
                    AxisConstraintPills3D(axis, includeAll = false) { viewModel.setAxisConstraint3D(it) }
                    val sel = primarySelected ?: return@Row
                    val t = sel.transform
                    val curVal = when (axis) {
                        AxisConstraint3D.X -> t.scaleX
                        AxisConstraint3D.Z -> t.scaleZ
                        else -> t.scaleY
                    }
                    Slider(
                        value = curVal.toFloat().coerceIn(0.1f, 6.0f),
                        onValueChange = { v -> viewModel.stretchSelected3D(axis, v.toDouble(), isContinuous = true) },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = 0.1f..6.0f,
                        modifier = Modifier.weight(1f).height(26.dp).testTag("op_stretch_slider")
                    )
                    Text(
                        "${axis.label} ${String.format(Locale.US, "%.2fx", curVal)}",
                        style = StudioMonoTextStyle,
                        color = sc.textPrimary
                    )
                    OpStepButton("-0.25", "op_stretch_dec") { viewModel.stretchSelected3D(axis, curVal - 0.25) }
                    OpStepButton("+0.25", "op_stretch_inc") { viewModel.stretchSelected3D(axis, curVal + 0.25) }
                }
                BottomOp3D.UNIFORM_THICKNESS -> {
                    val sel = primarySelected ?: return@Row
                    val t = sel.transform
                    val curThick = if (ui3D.axisConstraint == AxisConstraint3D.Y) (t.scaleX + t.scaleZ) * 0.5 else (t.scaleX + t.scaleY + t.scaleZ) / 3.0
                    StudioSegmentedTab(
                        label = if (ui3D.axisConstraint == AxisConstraint3D.Y) "Radial XZ" else "Uniform XYZ",
                        selected = true,
                        onClick = {
                            viewModel.setAxisConstraint3D(
                                if (ui3D.axisConstraint == AxisConstraint3D.Y) AxisConstraint3D.ALL else AxisConstraint3D.Y
                            )
                        }
                    )
                    Slider(
                        value = curThick.toFloat().coerceIn(0.1f, 5.0f),
                        onValueChange = { v -> viewModel.setUniformThickness3D(v.toDouble(), isContinuous = true) },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = 0.1f..5.0f,
                        modifier = Modifier.weight(1f).height(26.dp).testTag("op_thickness_slider")
                    )
                    Text(String.format(Locale.US, "%.2fx", curThick), style = StudioMonoTextStyle, color = sc.textPrimary)
                    OpStepButton("-0.15", "op_thickness_dec") { viewModel.setUniformThickness3D(curThick - 0.15) }
                    OpStepButton("+0.15", "op_thickness_inc") { viewModel.setUniformThickness3D(curThick + 0.15) }
                }
                BottomOp3D.TAPER -> {
                    val sel = primarySelected ?: return@Row
                    val curTaper = sel.taperFactor
                    Slider(
                        value = curTaper.coerceIn(-0.85f, 1.5f),
                        onValueChange = { v -> viewModel.setTaperSelected3D(v, isContinuous = true) },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = -0.85f..1.5f,
                        modifier = Modifier.weight(1f).height(26.dp).testTag("op_taper_slider")
                    )
                    Text(String.format(Locale.US, "%.2f", curTaper), style = StudioMonoTextStyle, color = sc.textPrimary)
                    OpStepButton("Reset", "op_taper_reset") { viewModel.setTaperSelected3D(0f) }
                }
                BottomOp3D.EXTRUDE -> {
                    val sel = primarySelected ?: return@Row
                    val curExt = sel.vertexOffsetScale
                    Slider(
                        value = curExt.coerceIn(-0.5f, 1.25f),
                        onValueChange = { v -> viewModel.setExtrudeOffsetSelected3D(v, isContinuous = true) },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = -0.5f..1.25f,
                        modifier = Modifier.weight(1f).height(26.dp).testTag("op_extrude_slider")
                    )
                    Text(String.format(Locale.US, "%.2f", curExt), style = StudioMonoTextStyle, color = sc.textPrimary)
                    OpStepButton("+0.12", "op_extrude_step") { viewModel.setExtrudeOffsetSelected3D(curExt + 0.12f) }
                    OpStepButton("Reset", "op_extrude_reset") { viewModel.setExtrudeOffsetSelected3D(0f) }
                }
                BottomOp3D.INSET -> {
                    Text("Amount ${String.format(Locale.US, "%.2f", ui3D.editAmount)}", style = StudioMonoTextStyle, color = sc.textPrimary)
                    Slider(
                        value = ui3D.editAmount.coerceIn(0.05f, 0.85f),
                        onValueChange = { viewModel.updateEditToolParams(amount = it) },
                        valueRange = 0.05f..0.85f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                    OpStepButton("Apply", "op_inset_apply") { viewModel.triggerEditTool(EditTool3D.INSET) }
                }
                BottomOp3D.BEVEL -> {
                    Text("Width ${String.format(Locale.US, "%.2f", ui3D.editAmount)} · ${ui3D.editSegments}s", style = StudioMonoTextStyle, color = sc.textPrimary)
                    Slider(
                        value = ui3D.editAmount.coerceIn(0.02f, 0.5f),
                        onValueChange = { viewModel.updateEditToolParams(amount = it) },
                        valueRange = 0.02f..0.5f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                    OpStepButton("Apply", "op_bevel_apply") { viewModel.triggerEditTool(EditTool3D.BEVEL) }
                }
                BottomOp3D.LOOP_CUT -> {
                    Text("Cuts: ${ui3D.editSegments}", style = StudioMonoTextStyle, color = sc.textPrimary)
                    Slider(
                        value = ui3D.editSegments.toFloat().coerceIn(1f, 6f),
                        onValueChange = { viewModel.updateEditToolParams(segments = it.toInt()) },
                        valueRange = 1f..6f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                    OpStepButton("Cut Loop", "op_loop_cut_apply") { viewModel.triggerEditTool(EditTool3D.LOOP_CUT) }
                }
                BottomOp3D.KNIFE -> {
                    AxisConstraintPills3D(ui3D.axisConstraint, includeAll = false) { viewModel.setAxisConstraint3D(it) }
                    Spacer(Modifier.weight(1f))
                    OpStepButton("Slice Mesh", "op_knife_apply") { viewModel.triggerEditTool(EditTool3D.KNIFE) }
                }
                BottomOp3D.PROPORTIONAL -> {
                    Text("Radius ${String.format(Locale.US, "%.1fm", ui3D.proportionalRadius)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Slider(
                        value = ui3D.proportionalRadius.coerceIn(0.2f, 5.0f),
                        onValueChange = { r ->
                            viewModel.notifyInteraction3D()
                            viewModel.setProportionalEditing(true, r)
                        },
                        onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                        valueRange = 0.2f..5.0f,
                        modifier = Modifier.weight(1f).height(26.dp)
                    )
                }
                BottomOp3D.AXIS_CONSTRAINT -> {
                    AxisConstraintPills3D(ui3D.axisConstraint, includeAll = true) { viewModel.setAxisConstraint3D(it) }
                    Spacer(Modifier.weight(1f))
                }
                else -> Unit
            }
            IconButton(
                onClick = { viewModel.selectBottomOp3D(BottomOp3D.SELECT) },
                modifier = Modifier.size(26.dp).clip(CircleShape).testTag("active_op_strip_close")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close ${op.label}",
                    tint = sc.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun BottomContextualToolbar3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel
) {
    val visibleOps = remember(primarySelected?.id, primarySelected?.kind, ui3D.mode) {
        when {
            primarySelected == null -> listOf(
                BottomOp3D.SELECT,
                BottomOp3D.SNAP,
                BottomOp3D.FRAME_ALL
            )
            primarySelected.kind == ObjectKind3D.MESH && ui3D.mode == Mode3D.EDIT -> listOf(
                BottomOp3D.MOVE,
                BottomOp3D.ROTATE,
                BottomOp3D.SCALE,
                BottomOp3D.EXTRUDE,
                BottomOp3D.SUBDIVIDE,
                BottomOp3D.INSET,
                BottomOp3D.BEVEL,
                BottomOp3D.LOOP_CUT,
                BottomOp3D.KNIFE,
                BottomOp3D.STRETCH,
                BottomOp3D.TAPER,
                BottomOp3D.PROPORTIONAL,
                BottomOp3D.AXIS_CONSTRAINT,
                BottomOp3D.FOCUS
            )
            primarySelected.kind == ObjectKind3D.MESH -> listOf(
                BottomOp3D.SELECT,
                BottomOp3D.MOVE,
                BottomOp3D.ROTATE,
                BottomOp3D.SCALE,
                BottomOp3D.STRETCH,
                BottomOp3D.TAPER,
                BottomOp3D.UNIFORM_THICKNESS,
                BottomOp3D.SYMMETRY_SCALE,
                BottomOp3D.AXIS_CONSTRAINT,
                BottomOp3D.SNAP,
                BottomOp3D.FOCUS,
                BottomOp3D.FRAME_ALL
            )
            ui3D.mode == Mode3D.SKELETON || ui3D.mode == Mode3D.RIGGING -> listOf(
                BottomOp3D.SELECT,
                BottomOp3D.MOVE,
                BottomOp3D.ROTATE,
                BottomOp3D.SCALE,
                BottomOp3D.AXIS_CONSTRAINT,
                BottomOp3D.SNAP,
                BottomOp3D.FOCUS,
                BottomOp3D.FRAME_ALL
            )
            else -> listOf(
                BottomOp3D.SELECT,
                BottomOp3D.MOVE,
                BottomOp3D.ROTATE,
                BottomOp3D.AXIS_CONSTRAINT,
                BottomOp3D.SNAP,
                BottomOp3D.FOCUS,
                BottomOp3D.FRAME_ALL
            )
        }
    }

    val sc = LocalStudioColors.current
    val metrics = LocalStudioMetrics.current
    Surface(
        color = sc.panelElevated,
        shape = CircleShape,
        border = BorderStroke(1.dp, sc.hairlineBorder),
        modifier = Modifier.testTag("bottom_context_toolbar")
    ) {
        LazyRow(
            modifier = Modifier
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(visibleOps, key = { it.name }) { op ->
                val isSelected = when (op) {
                    BottomOp3D.SNAP -> scene.snapMode != SnapMode.NONE
                    BottomOp3D.PROPORTIONAL -> ui3D.proportionalEditing
                    BottomOp3D.SYMMETRY_SCALE -> ui3D.symmetricalScale
                    else -> ui3D.activeBottomOp == op
                }
                val interactionSource = remember { MutableInteractionSource() }
                val isHovered by interactionSource.collectIsHoveredAsState()
                val isFocused by interactionSource.collectIsFocusedAsState()
                val isHoverOrFocus = isHovered || isFocused

                val btnBg = when {
                    isSelected -> sc.activeFill
                    isHoverOrFocus -> sc.buttonHoverFill
                    else -> sc.buttonIdleFill
                }
                val btnBorder = when {
                    isSelected -> sc.activeFill
                    isHoverOrFocus -> sc.buttonHoverBorder
                    else -> sc.buttonIdleBorder
                }
                val btnContent = when {
                    isSelected -> sc.onActiveFill
                    isHoverOrFocus -> sc.textPrimary
                    else -> sc.buttonIdleLabel
                }
                val icon = bottomOpIcon(op)
                Surface(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                        .clip(CircleShape)
                        .hoverable(interactionSource = interactionSource)
                        .focusable(interactionSource = interactionSource)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current
                        ) { viewModel.selectBottomOp3D(op) }
                        .testTag("bottom_op_${op.name.lowercase()}"),
                    color = btnBg,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, btnBorder)
                ) {
                    if (metrics.alwaysShowIconLabels) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = op.label,
                                tint = btnContent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = op.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = btnContent,
                                maxLines = 1
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier.size(40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = op.label,
                                tint = btnContent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun bottomOpIcon(op: BottomOp3D): ImageVector = when (op) {
    BottomOp3D.SELECT -> Icons.Outlined.NearMe
    BottomOp3D.MOVE -> Icons.Outlined.OpenWith
    BottomOp3D.ROTATE -> Icons.AutoMirrored.Outlined.RotateRight
    BottomOp3D.SCALE -> Icons.Outlined.AspectRatio
    BottomOp3D.STRETCH -> Icons.Outlined.Height
    BottomOp3D.TAPER -> Icons.Outlined.FilterList
    BottomOp3D.UNIFORM_THICKNESS -> Icons.Outlined.RadioButtonUnchecked
    BottomOp3D.EXTRUDE -> Icons.Outlined.UnfoldMore
    BottomOp3D.INSET -> Icons.Outlined.CenterFocusStrong
    BottomOp3D.BEVEL -> Icons.Outlined.RoundedCorner
    BottomOp3D.SUBDIVIDE -> Icons.Outlined.GridOn
    BottomOp3D.LOOP_CUT -> Icons.Outlined.ViewStream
    BottomOp3D.KNIFE -> Icons.Outlined.ContentCut
    BottomOp3D.PROPORTIONAL -> Icons.Outlined.BlurOn
    BottomOp3D.SYMMETRY_SCALE -> Icons.Outlined.Flip
    BottomOp3D.AXIS_CONSTRAINT -> Icons.Outlined.Straighten
    BottomOp3D.SNAP -> Icons.Outlined.Grid4x4
    BottomOp3D.FOCUS -> Icons.Outlined.FilterCenterFocus
    BottomOp3D.FRAME_ALL -> Icons.Outlined.CropFree
}

@Composable
private fun Viewport3DOverlayHUD(
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>,
    topStartAvoidPad: androidx.compose.ui.unit.Dp = 0.dp,
    onFrameAll: () -> Unit,
    onExitIsolate: () -> Unit,
    onExitBoxSelect: () -> Unit,
    onExitPlaceBone: () -> Unit,
    onExitWeightPaint: () -> Unit,
    onExitProportional: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Box(modifier = modifier.padding(8.dp)) {
        // Motion Arc 3D trajectory overlay when enabled (camera read deferred to DrawScope)
        if (scene.animPreferences.showMotionArcs && ui3D.motionArcPoints.size >= 2) {
            val sc = LocalStudioColors.current
            val camState = liveCameraFlow.collectAsStateWithLifecycle()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cam = camState.value
                val mats = Workspace3DPhase2Controller.buildViewportMatrices(
                    cam = cam,
                    origin = Vec3d(0.0, 0.0, 0.0),
                    maxRenderDist = 2000.0,
                    viewW = size.width,
                    viewH = size.height
                )
                var prevX = 0f
                var prevY = 0f
                var hasPrev = false
                for (pt in ui3D.motionArcPoints) {
                    val proj = Math3D.projectPoint(Vec3(pt.x, pt.y, pt.z), mats.vp, size.width, size.height)
                    if (proj != null) {
                        if (hasPrev) {
                            drawLine(
                                color = sc.selectionContrast.copy(alpha = 0.65f),
                                start = Offset(prevX, prevY),
                                end = Offset(proj.first, proj.second),
                                strokeWidth = 4.0f
                            )
                            drawLine(
                                color = sc.selectionSecondary,
                                start = Offset(prevX, prevY),
                                end = Offset(proj.first, proj.second),
                                strokeWidth = 2.4f
                            )
                        }
                        val center = Offset(proj.first, proj.second)
                        drawCircle(sc.selectionContrast.copy(alpha = 0.75f), radius = 4.6f, center = center)
                        drawCircle(sc.selectionPrimary, radius = 3.0f, center = center)
                        prevX = proj.first
                        prevY = proj.second
                        hasPrev = true
                    }
                }
            }
        }

        // Top-Left: Quick-exit pills for active sticky viewport sub-modes
        val hasStickySubModes = ui3D.isolatedObjectIds.isNotEmpty() ||
            ui3D.boxSelectMode ||
            (ui3D.tapToPlaceBoneMode && ui3D.mode == Mode3D.SKELETON) ||
            (ui3D.weightPaintMode && ui3D.mode == Mode3D.RIGGING) ||
            ui3D.proportionalEditing
        if (hasStickySubModes) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = topStartAvoidPad, end = 52.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (ui3D.isolatedObjectIds.isNotEmpty()) {
                    HudExitPill(
                        label = "Isolate ON",
                        testTag = "hud_exit_isolate_btn",
                        onClick = onExitIsolate
                    )
                }
                if (ui3D.boxSelectMode) {
                    HudExitPill(
                        label = "Box Select",
                        testTag = "hud_exit_box_select_btn",
                        onClick = onExitBoxSelect
                    )
                }
                if (ui3D.tapToPlaceBoneMode && ui3D.mode == Mode3D.SKELETON) {
                    HudExitPill(
                        label = "Place Bone",
                        testTag = "hud_exit_place_bone_btn",
                        onClick = onExitPlaceBone
                    )
                }
                if (ui3D.weightPaintMode && ui3D.mode == Mode3D.RIGGING) {
                    HudExitPill(
                        label = "Weight Paint",
                        testTag = "hud_exit_weight_paint_btn",
                        onClick = onExitWeightPaint
                    )
                }
                if (ui3D.proportionalEditing) {
                    HudExitPill(
                        label = "Proportional",
                        testTag = "hud_exit_proportional_btn",
                        onClick = onExitProportional
                    )
                }
            }
        }

        // Top-Right: Live 3D Axis Orientation Gizmo (Isolated leaf observer; draw-only camera read)
        ViewportAxisGizmoPill(
            liveCameraFlow = liveCameraFlow,
            onFrameAll = onFrameAll,
            modifier = Modifier.align(Alignment.TopEnd)
        )

        // Bottom-Left: Toggleable Dot Icon for Camera Distance & Grid Scale Readout
        ViewportCameraReadoutPill(
            objectCount = scene.objects.size,
            liveCameraFlow = liveCameraFlow,
            modifier = Modifier.align(Alignment.BottomStart)
        )
    }
}

@Composable
private fun HudExitPill(
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        color = sc.panelElevated.copy(alpha = 0.90f),
        shape = CircleShape,
        border = BorderStroke(1.dp, sc.strongBorder.copy(alpha = 0.7f)),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = sc.textPrimary,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Turn off $label",
                tint = sc.textSecondary,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@Composable
private fun ViewportAxisGizmoPill(
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>,
    onFrameAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val camState = liveCameraFlow.collectAsStateWithLifecycle()
    Surface(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onFrameAll),
        color = sc.panelElevated.copy(alpha = 0.78f),
        shape = CircleShape,
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val cam = camState.value
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.minDimension * 0.42f
            val yaw = Math.toRadians(cam.yawDeg.toDouble())
            val pitch = Math.toRadians(cam.pitchDeg.coerceIn(-85f, 85f).toDouble())
            val cosY = cos(yaw).toFloat(); val sinY = sin(yaw).toFloat()
            val cosP = cos(pitch).toFloat(); val sinP = sin(pitch).toFloat()

            // Sort X, Y, Z axes back-to-front without allocations
            val xPx = cx + cosY * r
            val xPy = cy + (sinY * sinP) * r
            val xPz = sinY * cosP

            val yPx = cx
            val yPy = cy - cosP * r
            val yPz = sinP

            val zPx = cx - sinY * r
            val zPy = cy + (cosY * sinP) * r
            val zPz = cosY * cosP

            var i0 = 0; var i1 = 1; var i2 = 2
            fun pz(idx: Int): Float = when (idx) { 0 -> xPz; 1 -> yPz; else -> zPz }
            if (pz(i0) > pz(i1)) { val t = i0; i0 = i1; i1 = t }
            if (pz(i1) > pz(i2)) { val t = i1; i1 = i2; i2 = t }
            if (pz(i0) > pz(i1)) { val t = i0; i0 = i1; i1 = t }

            fun drawAxisIdx(idx: Int) {
                val endX: Float; val endY: Float; val col: Color
                when (idx) {
                    0 -> { endX = xPx; endY = xPy; col = AxisXColor }
                    1 -> { endX = yPx; endY = yPy; col = AxisYColor }
                    else -> { endX = zPx; endY = zPy; col = AxisZColor }
                }
                val end = Offset(endX, endY)
                drawLine(col.copy(alpha = 0.88f), Offset(cx, cy), end, strokeWidth = 2.2f)
                drawCircle(col, radius = 3.2f, center = end)
            }
            drawAxisIdx(i0)
            drawAxisIdx(i1)
            drawAxisIdx(i2)
            drawCircle(sc.textPrimary.copy(alpha = 0.75f), radius = 2.0f, center = Offset(cx, cy))
        }
    }
}

@Composable
private fun ViewportCameraReadoutPill(
    objectCount: Int,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    var expanded by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp),
        contentAlignment = Alignment.BottomStart
    ) {
        Surface(
            color = sc.panelElevated.copy(alpha = 0.84f),
            shape = CircleShape,
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .semantics {
                            contentDescription = if (expanded) "Hide viewport info" else "Show viewport info"
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { expanded = !expanded }
                        .testTag("viewport_info_dot_toggle"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (expanded) sc.activeFill else sc.textSecondary)
                    )
                }
                if (expanded) {
                    val cam by liveCameraFlow.collectAsStateWithLifecycle()
                    val gridStep = computeDynamicGridStep(cam.distance)
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "Dist ${formatCompactMeters(cam.distance)} · Grid ${formatCompactMeters(gridStep)} · $objectCount obj",
                        style = StudioMonoTextStyle,
                        color = sc.textSecondary,
                        maxLines = 1,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { expanded = false }
                            .padding(end = 6.dp)
                            .testTag("viewport_info_readout_text")
                    )
                }
            }
        }
    }
}

@Composable
internal fun Viewport3DLeafHost(
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    settings: AppSettings,
    adaptiveConfig: AdaptiveScalabilityConfig,
    manualRebaseNonce: Long,
    renderTick: Long,
    renderTickFlow: kotlinx.coroutines.flow.StateFlow<Long>?,
    targetArmObj: SceneObject3D?,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel
) {
    val effectiveResScale = if (settings.adaptiveResolution) {
        settings.viewportQuality.resolutionScale
    } else {
        1.0f
    }
    val effectiveMaxSegs = settings.viewportQuality.maxSegments
    val tick = renderTickFlow?.collectAsStateWithLifecycle()?.value ?: renderTick
    Viewport3DView(
        renderState = Viewport3DRenderState(
            scene = scene,
            selectedObjectIds = ui3D.selectedObjectIds,
            activeMode = ui3D.mode,
            editSelectionMode = ui3D.editSelectionMode,
            selectedEditIndex = ui3D.selectedEditIndex,
            maxSegmentsCap = effectiveMaxSegs,
            resolutionScale = effectiveResScale,
            fpsCap = settings.fpsCap,
            isInteracting = false,
            adaptiveConfig = adaptiveConfig,
            manualOriginRebaseNonce = manualRebaseNonce,
            renderTick = tick,
            objectMoveMode = ui3D.objectMoveMode,
            transformTool = ui3D.transformTool,
            boxSelectMode = ui3D.boxSelectMode,
            selectedVertices = ui3D.selectedVertices,
            selectedEdges = ui3D.selectedEdges,
            selectedFaces = ui3D.selectedFaces,
            activeSculptBrush = ui3D.activeSculptBrush,
            sculptBrushRadius = ui3D.sculptBrushSize,
            isolatedObjectIds = ui3D.isolatedObjectIds,
            selectedCurvePointIndex = ui3D.selectedCurvePointIdx,
            showSkeletons = ui3D.showBoneOverlay,
            showWeightHeatmap = ui3D.weightHeatmapEnabled,
            activeWeightBoneId = targetArmObj?.armatureData?.activeBoneId,
            weightPaintMode = ui3D.weightPaintMode,
            weightBrushRadius = ui3D.weightPaintRadius,
            rigPoseRevision = ui3D.rigPoseRevision,
            showUvSeams = ui3D.showSeamsIn3D,
            uvRevision = ui3D.uvRevision,
            materialPreviewChannel = scene.materialPreviewChannel,
            materialRevision = ui3D.materialRevision,
            texturePaintBrushRadiusPx = ui3D.paintSettings.sizePx,
            precisionControllerActive = ui3D.precisionController.enabled,
            primarySelectedObjectId = primarySelected?.id
        ),
        liveCameraFlow = viewModel.liveCamera3D,
        onOrbitDelta = { dx, dy -> viewModel.orbitCamera3D(dx, dy, settings.touchSensitivity, settings.invertOrbitY) },
        onPanDelta = { dx, dy -> viewModel.panCamera3D(dx, dy) },
        onZoomFactor = { z -> viewModel.zoomCamera3D(z) },
        onTapViewport = { x, y, w, h -> viewModel.selectObjectAtTap3D(x, y, w, h) },
        onDoubleTapViewport = { viewModel.focusSelected3D() },
        onInteractionStateChanged = { active ->
            if (!active) viewModel.commitLiveCameraToProject()
        },
        onTelemetryUpdate = { viewModel.updateWorldTelemetry(it) },
        onViewportDragAction = { dx, dy, px, py, vw, vh, phase ->
            viewModel.onViewportDragAction3D(dx, dy, px, py, vw, vh, phase)
        },
        onBoxSelectComplete = { minX, minY, maxX, maxY, vw, vh ->
            viewModel.onBoxSelectComplete3D(minX, minY, maxX, maxY, vw, vh)
        },
        modifier = Modifier.fillMaxSize().testTag("viewport_3d_surface")
    )
}

@Composable
private fun Workspace3DBottomDockContainer(
    canClearLeft: Boolean,
    canClearRight: Boolean,
    panelWidth: Dp,
    reducedMotion: Boolean,
    compactHeight: Boolean,
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val dockStartPad by animateDpAsState(
        targetValue = if (canClearLeft) panelWidth + 24.dp else 0.dp,
        animationSpec = if (reducedMotion) snap() else tween(200),
        label = "dockStartPad"
    )
    val dockEndPad by animateDpAsState(
        targetValue = if (canClearRight) panelWidth + 24.dp else 0.dp,
        animationSpec = if (reducedMotion) snap() else tween(200),
        label = "dockEndPad"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(sc.backdrop)
            .padding(start = 12.dp + dockStartPad, end = 12.dp + dockEndPad, top = 4.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Workspace3DPhase6AnimationDock(
            ui3D = ui3D,
            scene = scene,
            primarySelected = primarySelected,
            viewModel = viewModel,
            compactHeight = compactHeight
        )

        ActiveOperationControlStrip3D(
            ui3D = ui3D,
            scene = scene,
            primarySelected = primarySelected,
            viewModel = viewModel
        )

        BottomContextualToolbar3D(
            ui3D = ui3D,
            scene = scene,
            primarySelected = primarySelected,
            viewModel = viewModel
        )
    }
}

@Composable
internal fun PanelEdgeCloseHandle3D(
    isLeftPanel: Boolean,
    testTag: String,
    onClose: () -> Unit
) {
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isActive = isHovered || isFocused || isPressed

    val tabShape = if (isLeftPanel) {
        RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)
    } else {
        RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
    }

    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 56.dp)
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClose
            )
            .semantics {
                contentDescription = if (isLeftPanel) "Close Tools Panel" else "Close Properties Panel"
            }
            .testTag(testTag),
        contentAlignment = if (isLeftPanel) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        Surface(
            modifier = Modifier
                .width(26.dp)
                .height(52.dp)
                .clip(tabShape)
                .indication(interactionSource = interactionSource, indication = LocalIndication.current),
            color = if (isActive) sc.buttonHoverFill else sc.panelElevated,
            shape = tabShape,
            border = BorderStroke(1.dp, if (isActive) sc.buttonHoverBorder else sc.hairlineBorder),
            shadowElevation = 6.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isLeftPanel) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = if (isActive) sc.textPrimary else sc.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
