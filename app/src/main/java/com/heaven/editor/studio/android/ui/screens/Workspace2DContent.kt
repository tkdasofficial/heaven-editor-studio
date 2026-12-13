package com.heaven.editor.studio.android.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine2d.Canvas2DTransformOps
import com.heaven.editor.studio.android.ui.components.AiCreatePanel
import com.heaven.editor.studio.android.ui.components.BadgeTone
import com.heaven.editor.studio.android.ui.components.DynamicHeaderToolButton
import com.heaven.editor.studio.android.ui.components.FloatingPrecisionController
import com.heaven.editor.studio.android.ui.components.StudioActionButton
import com.heaven.editor.studio.android.ui.components.StudioAlertDialog
import com.heaven.editor.studio.android.ui.components.StudioDropdownMenu
import com.heaven.editor.studio.android.ui.components.StudioEmptyStateCard
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioPanelHeader
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.Workspace2DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceShellState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun Workspace2DScreen(
    shellState: WorkspaceShellState,
    ui2D: Workspace2DUiState,
    reducedMotion: Boolean,
    viewModel: WorkspaceViewModel,
    onRequestHome: () -> Unit,
    onOpenToolSearch: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onLeaveConfirmed: () -> Unit
) {
    val doc = shellState.project ?: return
    val sc = LocalStudioColors.current
    val state2D = doc.state2D
    val currentFrame = state2D.frames.getOrNull(state2D.currentFrameIndex)
    val activeLayer = currentFrame?.layers?.firstOrNull { it.id == state2D.activeLayerId }
    val context = LocalContext.current
    val aiState by viewModel.aiCreate.collectAsStateWithLifecycle()

    var showTextInsertDialog by remember { mutableStateOf<Offset?>(null) }
    var textInsertContent by remember { mutableStateOf("HEAVEN EDITOR STUDIO") }
    val leftToolsScrollState = rememberScrollState()
    val layersListState = rememberLazyListState()
    val leftShapesScrollState = rememberScrollState()
    val leftColorsScrollState = rememberScrollState()
    val rightTabScrollStates = remember { List(3) { ScrollState(0) } }

    WorkspaceShell(
        shellState = shellState,
        reducedMotion = reducedMotion,
        topBarCenterSlot = {
            // Streamlined 2D Top Bar Canvas & Tool Controls (mirrors 3D icon-first bar)
            StudioIconButton(
                icon = Icons.Outlined.FitScreen,
                label = "Fit Canvas",
                testTag = "canvas_fit_button",
                selected = abs(ui2D.zoom - 0.85f) < 0.02f,
                shape = CircleShape,
                compact = true,
                onClick = { viewModel.reset2DView(0.85f) }
            )
            StudioSegmentedTab(
                label = "100%",
                selected = abs(ui2D.zoom - 1.0f) < 0.02f,
                onClick = { viewModel.reset2DView(1.0f) },
                modifier = Modifier
                    .height(40.dp)
                    .testTag("canvas_100_button")
            )
            StudioIconButton(
                icon = Icons.Outlined.GridOn,
                label = "Toggle Grid",
                testTag = "canvas_grid_toggle",
                selected = state2D.showGrid,
                shape = CircleShape,
                compact = true,
                onClick = { viewModel.update2DState("Toggled Grid") { it.copy(showGrid = !it.showGrid) } }
            )
            StudioIconButton(
                icon = Icons.Outlined.CenterFocusStrong,
                label = "Precision Mode",
                testTag = "canvas_precision_toggle",
                selected = ui2D.precisionMode,
                shape = CircleShape,
                compact = true,
                onClick = { viewModel.toggle2DPrecisionMode() }
            )
            StudioIconButton(
                icon = Icons.Outlined.ControlCamera,
                label = if (ui2D.precisionController.enabled) "Precision Controller ON" else "Precision Controller OFF",
                testTag = "precision_controller_toggle",
                selected = ui2D.precisionController.enabled,
                compact = true,
                shape = CircleShape,
                onClick = { viewModel.togglePrecisionController2D() }
            )
            val activeFeatures2D = remember(ui2D.toolActive2D, ui2D.activeTool, ui2D.precisionController.enabled, ui2D.precisionMode) {
                viewModel.activeFeatures2D()
            }
            DynamicHeaderToolButton(
                toolIcon = tool2DIcon(ui2D.activeTool),
                toolLabel = ui2D.activeTool.label,
                isToolActive = ui2D.toolActive2D,
                precisionControllerActive = ui2D.precisionController.enabled,
                activeFeatures = activeFeatures2D,
                onSingleActionClick = { viewModel.onDynamicHeaderToolClick2D() },
                onToggleFeature = { viewModel.toggleHeaderFeature2D(it) }
            )
        },
        leftPanelTitle = "Tools",
        leftPanelContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("Tools", "Layers", "Shapes", "Color").forEachIndexed { idx, lbl ->
                    CompactTab2D(
                        label = lbl,
                        selected = ui2D.activeLeftTab == idx,
                        onClick = { viewModel.set2DLeftTab(idx) },
                        modifier = Modifier.weight(1f).testTag("2d_left_tab_$idx")
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            when (ui2D.activeLeftTab) {
                0 -> {
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(leftToolsScrollState),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ToolGroup2D.entries.forEach { grp ->
                            val groupTools = Tool2D.entries.filter { it.group == grp }
                            if (groupTools.isNotEmpty()) {
                                StudioSectionLabel(grp.label)
                                groupTools.forEach { tool ->
                                    val isSel = ui2D.activeTool == tool && ui2D.toolActive2D
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 38.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                when (tool) {
                                                    Tool2D.ROTATE_CANVAS -> {
                                                        viewModel.select2DTool(tool)
                                                        viewModel.rotate2DCanvas(clockwise = true)
                                                    }
                                                    else -> viewModel.select2DTool(tool)
                                                }
                                            }
                                            .testTag("tool2d_${tool.name.lowercase()}"),
                                        color = if (isSel) sc.activeFill else sc.buttonIdleFill,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, if (isSel) sc.activeFill else sc.buttonIdleBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = tool2DIcon(tool),
                                                contentDescription = null,
                                                tint = if (isSel) sc.onActiveFill else sc.buttonIdleLabel,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Text(
                                                text = tool.label,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isSel) sc.onActiveFill else sc.textPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioActionButton(
                            label = "Layer",
                            icon = Icons.Outlined.Add,
                            onClick = { viewModel.addLayer2D(isGroup = false) },
                            testTag = "add_layer_button",
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "Group",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = { viewModel.addLayer2D(isGroup = true) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val layers = currentFrame?.layers.orEmpty()
                    if (layers.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            StudioEmptyStateCard(
                                icon = Icons.Outlined.Layers,
                                title = "No Layers",
                                subtitle = "Add a layer to start drawing",
                                actionLabel = "Create Layer",
                                onAction = { viewModel.addLayer2D(false) }
                            )
                        }
                    } else {
                        LazyColumn(
                            state = layersListState,
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(layers, key = { it.id }) { layer ->
                                val isActive = layer.id == state2D.activeLayerId
                                var menuOpen by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.selectLayer2D(layer.id) }
                                        .testTag("layer_row_${layer.id}"),
                                    color = if (isActive) sc.activeFill.copy(alpha = 0.14f) else sc.cardBg,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        width = if (isActive) 1.5.dp else 1.dp,
                                        color = if (isActive) sc.activeFill else sc.hairlineBorder
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        IconButton(
                                            onClick = { viewModel.toggleLayerVisible2D(layer.id) },
                                            modifier = Modifier.size(30.dp).clip(CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = if (layer.isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                                contentDescription = "Toggle Visibility",
                                                tint = if (layer.isVisible) sc.textPrimary else sc.textDisabled,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = layer.name,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                color = sc.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${layer.blendMode.label} · ${(layer.opacity * 100).toInt()}%",
                                                style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                                                color = sc.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.toggleLayerLock2D(layer.id) },
                                            modifier = Modifier.size(28.dp).clip(CircleShape)
                                        ) {
                                            Icon(
                                                imageVector = if (layer.isLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                                                contentDescription = "Lock Layer",
                                                tint = if (layer.isLocked) sc.warning else sc.textSecondary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Box {
                                            IconButton(
                                                onClick = { menuOpen = true },
                                                modifier = Modifier.size(28.dp).clip(CircleShape)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.MoreVert,
                                                    contentDescription = "Layer Menu",
                                                    tint = sc.textSecondary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            StudioDropdownMenu(
                                                expanded = menuOpen,
                                                onDismissRequest = { menuOpen = false },
                                                containerColor = sc.panelElevated
                                            ) {
                                                DropdownMenuItem(text = { Text("Duplicate", color = sc.textPrimary) }, onClick = { menuOpen = false; viewModel.duplicateLayer2D(layer.id) })
                                                DropdownMenuItem(text = { Text("Move Up", color = sc.textPrimary) }, onClick = { menuOpen = false; viewModel.moveLayer2D(layer.id, true) })
                                                DropdownMenuItem(text = { Text("Move Down", color = sc.textPrimary) }, onClick = { menuOpen = false; viewModel.moveLayer2D(layer.id, false) })
                                                DropdownMenuItem(text = { Text("Merge Down", color = sc.textPrimary) }, onClick = { menuOpen = false; viewModel.mergeLayerDown2D(layer.id) })
                                                DropdownMenuItem(text = { Text("Toggle Clipping Mask", color = sc.textPrimary) }, onClick = { menuOpen = false; viewModel.updateLayerProps2D(layer.id) { it.copy(isClippingMask = !it.isClippingMask) } })
                                                HorizontalDivider(color = sc.hairlineBorder)
                                                DropdownMenuItem(
                                                    text = { Text("Delete", color = sc.danger) },
                                                    onClick = { menuOpen = false; viewModel.deleteLayer2D(layer.id) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(leftShapesScrollState),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        StudioSectionLabel("Insert Shape")
                        ShapeKind2D.entries.forEach { kind ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        val cx = doc.canvas2D.widthPx * 0.35f
                                        val cy = doc.canvas2D.heightPx * 0.35f
                                        viewModel.add2DShape(kind, cx, cy, 240f, 180f)
                                    }
                                    .testTag("insert_shape_${kind.name.lowercase()}"),
                                color = sc.buttonIdleFill,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, sc.buttonIdleBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = shape2DIcon(kind),
                                        contentDescription = null,
                                        tint = sc.buttonIdleLabel,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = kind.label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = sc.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = null,
                                        tint = sc.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    val palette = listOf(
                        0xFF38BDF8L, 0xFF818CF8L, 0xFFF472B6L, 0xFF10B981L,
                        0xFFF59E0BL, 0xFFEF4444L, 0xFFE6EDF3L, 0xFF94A3B8L,
                        0xFF334155L, 0xFF0F172AL, 0xFFFFFFFFL, 0xFF000000L
                    )
                    val fgHex = String.format(Locale.US, "#%06X", (ui2D.toolSettings.foregroundArgb.toInt() and 0x00FFFFFF))
                    val bgHex = String.format(Locale.US, "#%06X", (ui2D.toolSettings.backgroundArgb.toInt() and 0x00FFFFFF))
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(leftColorsScrollState),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioSectionLabel("Active Colors")
                        Surface(
                            color = sc.cardBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, sc.hairlineBorder)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color(ui2D.toolSettings.foregroundArgb))
                                        .border(2.dp, sc.activeFill, CircleShape)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("FG $fgHex", style = StudioMonoTextStyle, color = sc.textPrimary)
                                    Text("BG $bgHex", style = StudioMonoTextStyle.copy(fontSize = 10.sp), color = sc.textSecondary)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(ui2D.toolSettings.backgroundArgb))
                                        .border(1.dp, sc.hairlineBorder, CircleShape)
                                )
                            }
                        }
                        StudioSectionLabel("Swatches")
                        palette.chunked(4).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                row.forEach { argb ->
                                    val sel = ui2D.toolSettings.foregroundArgb == argb
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color(argb))
                                            .border(
                                                width = if (sel) 2.5.dp else 1.dp,
                                                color = if (sel) sc.activeFill else sc.hairlineBorder,
                                                shape = CircleShape
                                            )
                                            .clickable { viewModel.update2DToolSettings { it.copy(foregroundArgb = argb) } }
                                    )
                                }
                            }
                        }
                        StudioActionButton(
                            label = "Swap FG / BG",
                            icon = Icons.Outlined.SwapHoriz,
                            onClick = {
                                viewModel.update2DToolSettings {
                                    it.copy(foregroundArgb = it.backgroundArgb, backgroundArgb = it.foregroundArgb)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        rightPanelTitle = if (ui2D.aiCreateActive) "AI Create" else "Properties",
        rightPanelContent = {
            if (ui2D.aiCreateActive) {
                BackHandler(enabled = true) { viewModel.closeAiCreate2D() }
                StudioPanelHeader(
                    title = "Back to Properties",
                    showBack = true,
                    backTestTag = "ai_create_2d_back",
                    onBack = { viewModel.closeAiCreate2D() }
                )
                Spacer(Modifier.height(6.dp))
                AiCreatePanel(
                    is3D = false,
                    state = aiState,
                    capabilities = viewModel.deviceCapabilities,
                    onModeSelected = { viewModel.setAiCreateMode(it) },
                    onUpdateOptions = { viewModel.updateAiCreateOptions(it) },
                    onAssignSlotImage = { slotId, uri -> viewModel.assignAiReferenceImage(slotId, uri, context) },
                    onAddExtraAngles = { uris -> viewModel.addAiExtraAngles(uris, context) },
                    onRemoveSlot = { slotId -> viewModel.removeAiSlotImage(slotId) },
                    onRotateSlot = { slotId -> viewModel.rotateAiSlot(slotId) },
                    onFlipSlotH = { slotId -> viewModel.flipAiSlotH(slotId) },
                    onUpdateExtraAzimuth = { slotId, az -> viewModel.updateAiExtraAngleAzimuth(slotId, az) },
                    onGenerate = { viewModel.generateAiAsset(context) },
                    onCancel = { viewModel.cancelAiGeneration() },
                    onInsertPrimary = { viewModel.applyGeneratedAiAssetToWorkspace(is3D = false, insertReliefToo2D = false) },
                    onInsertCutoutPlusRelief2D = { viewModel.applyGeneratedAiAssetToWorkspace(is3D = false, insertReliefToo2D = true) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Tool", "Layer", "Canvas").forEachIndexed { idx, lbl ->
                        CompactTab2D(
                            label = lbl,
                            selected = ui2D.activeRightTab == idx,
                            onClick = { viewModel.set2DRightTab(idx) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                val activeRightScroll = rightTabScrollStates.getOrElse(ui2D.activeRightTab) { rightTabScrollStates[0] }
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(activeRightScroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (ui2D.activeRightTab) {
                        0 -> if (!ui2D.toolActive2D) {
                            StudioEmptyStateCard(
                                icon = tool2DIcon(ui2D.activeTool),
                                title = "Tool Paused",
                                subtitle = ui2D.activeTool.label,
                                actionLabel = "Resume ${ui2D.activeTool.label}",
                                onAction = { viewModel.select2DTool(ui2D.activeTool) }
                            )
                        } else {
                            val s = ui2D.toolSettings
                            StudioSectionLabel(ui2D.activeTool.label)
                            when (ui2D.activeTool) {
                                Tool2D.BRUSH, Tool2D.PENCIL, Tool2D.FREEHAND_PATH, Tool2D.LINE_DRAW -> {
                                    StudioCompactSliderRow("Size", "${s.brushSize.toInt()} px", s.brushSize, 2f..64f, { v -> viewModel.update2DToolSettings { it.copy(brushSize = v) } })
                                    StudioCompactSliderRow("Hardness", "${(s.hardness * 100).toInt()}%", s.hardness, 0.1f..1f, { v -> viewModel.update2DToolSettings { it.copy(hardness = v) } })
                                    StudioCompactSliderRow("Opacity", "${(s.opacity * 100).toInt()}%", s.opacity, 0.05f..1f, { v -> viewModel.update2DToolSettings { it.copy(opacity = v) } })
                                    StudioCompactSliderRow("Flow", "${(s.flow * 100).toInt()}%", s.flow, 0.1f..1f, { v -> viewModel.update2DToolSettings { it.copy(flow = v) } })
                                    StudioCompactSliderRow("Spacing", "${(s.spacing * 100).toInt()}%", s.spacing, 0.05f..1f, { v -> viewModel.update2DToolSettings { it.copy(spacing = v) } })
                                    StudioCompactSliderRow("Smoothing", "${(s.smoothing * 100).toInt()}%", s.smoothing, 0f..1f, { v -> viewModel.update2DToolSettings { it.copy(smoothing = v) } })
                                }
                                Tool2D.ERASER -> {
                                    StudioCompactSliderRow("Size", "${s.brushSize.toInt()} px", s.brushSize, 2f..80f, { v -> viewModel.update2DToolSettings { it.copy(brushSize = v) } })
                                    StudioCompactSliderRow("Hardness", "${(s.hardness * 100).toInt()}%", s.hardness, 0.1f..1f, { v -> viewModel.update2DToolSettings { it.copy(hardness = v) } })
                                    StudioCompactSliderRow("Opacity", "${(s.opacity * 100).toInt()}%", s.opacity, 0.05f..1f, { v -> viewModel.update2DToolSettings { it.copy(opacity = v) } })
                                }
                                Tool2D.SHAPE_CIRCLE, Tool2D.SHAPE_RECT, Tool2D.SHAPE_TRIANGLE, Tool2D.SHAPE_POLYGON, Tool2D.SHAPE_STAR, Tool2D.SHAPE_LINE, Tool2D.SHAPE_ARROW -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        CompactTab2D("Fill", s.useFill, { viewModel.update2DToolSettings { it.copy(useFill = !it.useFill) } }, Modifier.weight(1f))
                                        CompactTab2D("Stroke", s.useStroke, { viewModel.update2DToolSettings { it.copy(useStroke = !it.useStroke) } }, Modifier.weight(1f))
                                        CompactTab2D("1:1", s.aspectLock, { viewModel.update2DToolSettings { it.copy(aspectLock = !it.aspectLock) } }, Modifier.weight(1f))
                                    }
                                    StudioCompactSliderRow("Stroke Width", "${s.strokeWidth.toInt()} px", s.strokeWidth, 0f..24f, { v -> viewModel.update2DToolSettings { it.copy(strokeWidth = v) } })
                                    StudioCompactSliderRow("Corner Radius", "${s.shapeCornerRadius.toInt()} px", s.shapeCornerRadius, 0f..48f, { v -> viewModel.update2DToolSettings { it.copy(shapeCornerRadius = v) } })
                                    if (ui2D.activeTool == Tool2D.SHAPE_POLYGON || ui2D.activeTool == Tool2D.SHAPE_STAR) {
                                        StudioCompactSliderRow(
                                            label = if (ui2D.activeTool == Tool2D.SHAPE_STAR) "Star Points" else "Polygon Sides",
                                            valueText = "${s.polygonSides}",
                                            value = s.polygonSides.toFloat(),
                                            valueRange = 3f..12f,
                                            onValueChange = { v -> viewModel.update2DToolSettings { it.copy(polygonSides = v.toInt()) } }
                                        )
                                    }
                                    if (ui2D.activeTool == Tool2D.SHAPE_STAR) {
                                        StudioCompactSliderRow("Inner Radius", "${(s.starInnerRatio * 100).toInt()}%", s.starInnerRatio, 0.15f..0.85f, { v ->
                                            viewModel.update2DToolSettings { it.copy(starInnerRatio = v) }
                                        })
                                    }
                                }
                                Tool2D.TEXT_TOOL -> {
                                    StudioCompactSliderRow("Font Size", "${s.textSize.toInt()} sp", s.textSize, 12f..96f, { v -> viewModel.update2DToolSettings { it.copy(textSize = v) } })
                                    StudioCompactSliderRow("Line Spacing", String.format(Locale.US, "%.1fx", s.textLineSpacing), s.textLineSpacing, 0.8f..2.2f, { v -> viewModel.update2DToolSettings { it.copy(textLineSpacing = v) } })
                                    StudioOnOffToggle(
                                        label = "Bold Text",
                                        checked = s.textBold,
                                        onCheckedChange = { checked -> viewModel.update2DToolSettings { it.copy(textBold = checked) } }
                                    )
                                    StudioSectionLabel("Alignment")
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextAlign2D.entries.forEach { al ->
                                            CompactTab2D(al.label, s.textAlign == al, { viewModel.update2DToolSettings { it.copy(textAlign = al) } }, Modifier.weight(1f))
                                        }
                                    }
                                }
                                Tool2D.PEN_BEZIER, Tool2D.NODE_SELECT, Tool2D.PATH_EDIT -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        BezierNodeType.entries.forEach { nt ->
                                            StudioSegmentedTab(nt.label, s.bezierNodeType == nt, { viewModel.update2DToolSettings { it.copy(bezierNodeType = nt) } }, Modifier.weight(1f))
                                        }
                                    }
                                    StudioOnOffToggle(
                                        label = "Close Path",
                                        checked = s.closeBezierPath,
                                        onCheckedChange = { checked -> viewModel.update2DToolSettings { it.copy(closeBezierPath = checked) } }
                                    )
                                    if (ui2D.selectedElementId != null) {
                                        StudioActionButton(
                                            label = "Toggle Selected",
                                            onClick = { viewModel.toggleSelectedBezierClosed2D() },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    StudioCompactSliderRow("Stroke Width", "${s.strokeWidth.toInt()} px", s.strokeWidth, 1f..20f, { v -> viewModel.update2DToolSettings { it.copy(strokeWidth = v) } })
                                }
                                Tool2D.EYEDROPPER -> {
                                    val swatchArgb = ui2D.eyedropperSampledArgb ?: s.foregroundArgb
                                    val hexLabel = String.format(Locale.US, "#%06X", (swatchArgb.toInt() and 0x00FFFFFF))
                                    Surface(
                                        color = sc.cardBg,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sc.hairlineBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(swatchArgb))
                                                    .border(1.5.dp, sc.activeFill, CircleShape)
                                            )
                                            Column {
                                                Text("Sampled", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                                Text(hexLabel, style = StudioMonoTextStyle, color = sc.textPrimary)
                                            }
                                        }
                                    }
                                }
                                Tool2D.SOLID_FILL -> {
                                    val hexLabel = String.format(Locale.US, "#%06X", (s.foregroundArgb.toInt() and 0x00FFFFFF))
                                    Surface(
                                        color = sc.cardBg,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sc.hairlineBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(s.foregroundArgb))
                                                    .border(1.dp, sc.hairlineBorder, CircleShape)
                                            )
                                            Text(hexLabel, style = StudioMonoTextStyle, color = sc.textPrimary)
                                        }
                                    }
                                    StudioCompactSliderRow("Fill Opacity", "${(s.opacity * 100).toInt()}%", s.opacity, 0.05f..1f, { v -> viewModel.update2DToolSettings { it.copy(opacity = v) } })
                                }
                                Tool2D.GRADIENT_FILL -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        GradientType2D.entries.forEach { gt ->
                                            StudioSegmentedTab(gt.label, s.gradientType == gt, { viewModel.syncGradientSettingsToSelected2D { it.copy(gradientType = gt) } }, Modifier.weight(1f))
                                        }
                                    }
                                    StudioCompactSliderRow("Angle", "${s.gradientAngleDeg.toInt()}°", s.gradientAngleDeg, 0f..360f, { v -> viewModel.syncGradientSettingsToSelected2D { it.copy(gradientAngleDeg = v) } })
                                    StudioCompactSliderRow("Opacity", "${(s.opacity * 100).toInt()}%", s.opacity, 0.05f..1f, { v -> viewModel.update2DToolSettings { it.copy(opacity = v) } })
                                    StudioSectionLabel("Gradient Stops")
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        s.gradientStopsArgb.forEachIndexed { idx, col ->
                                            Box(
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(col))
                                                    .border(1.5.dp, sc.hairlineBorder, CircleShape)
                                                    .clickable {
                                                        val updated = s.gradientStopsArgb.toMutableList()
                                                        updated[idx] = s.foregroundArgb
                                                        viewModel.syncGradientSettingsToSelected2D { it.copy(gradientStopsArgb = updated) }
                                                    }
                                            )
                                        }
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StudioActionButton(
                                            label = "+ Stop",
                                            onClick = {
                                                if (s.gradientStopsArgb.size < 6) {
                                                    viewModel.syncGradientSettingsToSelected2D {
                                                        it.copy(gradientStopsArgb = it.gradientStopsArgb + it.foregroundArgb)
                                                    }
                                                }
                                            },
                                            enabled = s.gradientStopsArgb.size < 6,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (s.gradientStopsArgb.size > 2) {
                                            StudioActionButton(
                                                label = "- Stop",
                                                onClick = {
                                                    viewModel.syncGradientSettingsToSelected2D {
                                                        it.copy(gradientStopsArgb = it.gradientStopsArgb.dropLast(1))
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                                Tool2D.CROP -> {
                                    val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
                                    val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
                                    val crop = ui2D.cropRect ?: Rect2D(0f, 0f, cw, ch)
                                    Surface(
                                        color = sc.cardBg,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, sc.hairlineBorder)
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            TelemetryRow2D("Size", "${crop.width.toInt()} × ${crop.height.toInt()} px")
                                            TelemetryRow2D("Origin", "${crop.x.toInt()}, ${crop.y.toInt()}")
                                        }
                                    }
                                    StudioCompactSliderRow("Inset X", "${crop.x.toInt()} px", crop.x, 0f..(cw - 16f).coerceAtLeast(1f), { nx ->
                                        val nw = crop.width.coerceAtMost(cw - nx).coerceAtLeast(16f)
                                        viewModel.set2DCropRect(crop.copy(x = nx, width = nw))
                                    })
                                    StudioCompactSliderRow("Inset Y", "${crop.y.toInt()} px", crop.y, 0f..(ch - 16f).coerceAtLeast(1f), { ny ->
                                        val nh = crop.height.coerceAtMost(ch - ny).coerceAtLeast(16f)
                                        viewModel.set2DCropRect(crop.copy(y = ny, height = nh))
                                    })
                                    StudioCompactSliderRow("Width", "${crop.width.toInt()} px", crop.width, 16f..(cw - crop.x).coerceAtLeast(16f), { nw ->
                                        viewModel.set2DCropRect(crop.copy(width = nw))
                                    })
                                    StudioCompactSliderRow("Height", "${crop.height.toInt()} px", crop.height, 16f..(ch - crop.y).coerceAtLeast(16f), { nh ->
                                        viewModel.set2DCropRect(crop.copy(height = nh))
                                    })
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StudioPrimaryButton(
                                            label = "Apply",
                                            onClick = { viewModel.apply2DCrop(crop) },
                                            testTag = "apply_crop_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                        StudioActionButton(
                                            label = "Cancel",
                                            onClick = { viewModel.cancel2DCrop() },
                                            testTag = "cancel_crop_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Tool2D.RESIZE_CANVAS -> {
                                    var wText by remember(doc.canvas2D.widthPx) { mutableStateOf(doc.canvas2D.widthPx.toString()) }
                                    var hText by remember(doc.canvas2D.heightPx) { mutableStateOf(doc.canvas2D.heightPx.toString()) }
                                    var scaleContents by remember { mutableStateOf(true) }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedTextField(
                                            value = wText,
                                            onValueChange = { v -> wText = v.filter { it.isDigit() }.take(4) },
                                            label = { Text("W", style = MaterialTheme.typography.labelSmall) },
                                            singleLine = true,
                                            textStyle = StudioMonoTextStyle.copy(color = sc.textPrimary),
                                            modifier = Modifier.weight(1f).testTag("resize_width_input")
                                        )
                                        OutlinedTextField(
                                            value = hText,
                                            onValueChange = { v -> hText = v.filter { it.isDigit() }.take(4) },
                                            label = { Text("H", style = MaterialTheme.typography.labelSmall) },
                                            singleLine = true,
                                            textStyle = StudioMonoTextStyle.copy(color = sc.textPrimary),
                                            modifier = Modifier.weight(1f).testTag("resize_height_input")
                                        )
                                    }
                                    StudioOnOffToggle(
                                        label = "Scale Elements",
                                        checked = scaleContents,
                                        onCheckedChange = { scaleContents = it }
                                    )
                                    StudioPrimaryButton(
                                        label = "Apply Resize",
                                        onClick = {
                                            val nw = wText.toIntOrNull() ?: doc.canvas2D.widthPx
                                            val nh = hText.toIntOrNull() ?: doc.canvas2D.heightPx
                                            viewModel.resize2DCanvas(nw, nh, scaleContents)
                                        },
                                        testTag = "apply_resize_button",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Tool2D.ROTATE_CANVAS -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StudioPrimaryButton(
                                            label = "90° CW",
                                            onClick = { viewModel.rotate2DCanvas(clockwise = true) },
                                            testTag = "rotate_cw_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                        StudioActionButton(
                                            label = "90° CCW",
                                            onClick = { viewModel.rotate2DCanvas(clockwise = false) },
                                            testTag = "rotate_ccw_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Tool2D.FLIP_CANVAS -> {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StudioPrimaryButton(
                                            label = "Flip H",
                                            onClick = { viewModel.flip2DCanvas(horizontal = true) },
                                            testTag = "flip_h_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                        StudioActionButton(
                                            label = "Flip V",
                                            onClick = { viewModel.flip2DCanvas(horizontal = false) },
                                            testTag = "flip_v_button",
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Tool2D.SELECT_MOVE, Tool2D.TRANSFORM -> {
                                    val selCount = ui2D.selectedElementIds.size.coerceAtLeast(if (ui2D.selectedElementId != null) 1 else 0)
                                    Surface(
                                        color = sc.cardBg,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, sc.hairlineBorder)
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                                            TelemetryRow2D("Selected", "$selCount item(s)")
                                        }
                                    }
                                    val selId = ui2D.selectedElementId
                                    val selShape = selId?.let { id -> currentFrame?.layers?.asSequence()?.flatMap { it.shapes.asSequence() }?.firstOrNull { it.id == id } }
                                    val selText = selId?.let { id -> currentFrame?.layers?.asSequence()?.flatMap { it.texts.asSequence() }?.firstOrNull { it.id == id } }
                                    val selImage = selId?.let { id -> currentFrame?.layers?.asSequence()?.flatMap { it.images.asSequence() }?.firstOrNull { it.id == id } }
                                    val selPath = selId?.let { id -> currentFrame?.layers?.asSequence()?.flatMap { it.paths.asSequence() }?.firstOrNull { it.id == id } }
                                    val curRotDeg = selShape?.rotationDeg ?: selText?.rotationDeg ?: selImage?.rotationDeg
                                    if (curRotDeg != null) {
                                        StudioCompactSliderRow("Rotation", "${curRotDeg.toInt()}°", curRotDeg, 0f..360f, { deg ->
                                            viewModel.setSelected2DRotation(deg)
                                        })
                                    }
                                    if (selShape != null || selText != null || selImage != null || selPath != null) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StudioActionButton(
                                                label = "− Size",
                                                onClick = { viewModel.resizeSelected2DElement(-20f, -20f, isContinuous = false) },
                                                testTag = "sel2d_size_dec",
                                                modifier = Modifier.weight(1f)
                                            )
                                            StudioActionButton(
                                                label = "+ Size",
                                                onClick = { viewModel.resizeSelected2DElement(20f, 20f, isContinuous = false) },
                                                testTag = "sel2d_size_inc",
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    if (selCount > 0) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StudioActionButton(
                                                label = "Duplicate",
                                                onClick = { viewModel.duplicateSelected2DElement() },
                                                testTag = "sel2d_duplicate",
                                                modifier = Modifier.weight(1f)
                                            )
                                            StudioActionButton(
                                                label = "Delete",
                                                onClick = { viewModel.deleteSelected2DElement() },
                                                tone = BadgeTone.ERROR,
                                                testTag = "sel2d_delete",
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        StudioActionButton(
                                            label = "Clear Selection",
                                            onClick = { viewModel.clear2DSelection() },
                                            testTag = "sel2d_clear",
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                else -> {
                                    if (ui2D.activeTool == Tool2D.MAGIC_WAND) {
                                        StudioCompactSliderRow("Tolerance", "${s.magicWandTolerance.toInt()}", s.magicWandTolerance, 0f..128f, { v ->
                                            viewModel.update2DToolSettings { it.copy(magicWandTolerance = v) }
                                        })
                                    }
                                    StudioCompactSliderRow("Feather", "${s.feather.toInt()} px", s.feather, 0f..40f, { v -> viewModel.update2DToolSettings { it.copy(feather = v) } })
                                    StudioCompactSliderRow("Expand", "${s.expandContract.toInt()} px", s.expandContract, -20f..20f, { v -> viewModel.update2DToolSettings { it.copy(expandContract = v) } })
                                    if (ui2D.selectionRect != null || ui2D.selectedElementIds.isNotEmpty()) {
                                        val count = ui2D.selectedElementIds.size
                                        Surface(
                                            color = sc.cardBg,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, sc.hairlineBorder)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                                                TelemetryRow2D("Selection", "$count item(s)")
                                            }
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StudioActionButton(
                                                label = "Fill",
                                                onClick = {
                                                    val r = ui2D.selectionRect
                                                    if (r != null) viewModel.solidFill2DAt(r.x + r.width * 0.5f, r.y + r.height * 0.5f)
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            StudioActionButton(
                                                label = "Clear",
                                                onClick = { viewModel.clear2DSelection() },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            if (activeLayer == null) {
                                StudioEmptyStateCard(
                                    icon = Icons.Outlined.Layers,
                                    title = "No Active Layer",
                                    subtitle = "Select or create a layer"
                                )
                            } else {
                                StudioSectionLabel(activeLayer.name)
                                StudioCompactSliderRow("Opacity", "${(activeLayer.opacity * 100).toInt()}%", activeLayer.opacity, 0f..1f, { v ->
                                    viewModel.updateLayerProps2D(activeLayer.id) { it.copy(opacity = v) }
                                })
                                StudioOnOffToggle(
                                    label = "Clipping Mask",
                                    subtitle = "Clip to base layer",
                                    checked = activeLayer.isClippingMask,
                                    onCheckedChange = { checked ->
                                        viewModel.updateLayerProps2D(activeLayer.id) { it.copy(isClippingMask = checked) }
                                    }
                                )
                                StudioSectionLabel("Blend Mode")
                                BlendMode2D.entries.chunked(2).forEach { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        pair.forEach { bm ->
                                            StudioSegmentedTab(
                                                label = bm.label,
                                                selected = activeLayer.blendMode == bm,
                                                onClick = { viewModel.updateLayerProps2D(activeLayer.id) { it.copy(blendMode = bm) } },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        else -> {
                            StudioSectionLabel("Guides & Snapping")
                            StudioOnOffToggle(
                                label = "Show Grid",
                                checked = state2D.showGrid,
                                onCheckedChange = { checked -> viewModel.update2DState("Toggled Grid") { it.copy(showGrid = checked) } }
                            )
                            StudioOnOffToggle(
                                label = "Show Rulers",
                                checked = state2D.showRulers,
                                onCheckedChange = { checked -> viewModel.update2DState("Toggled Rulers") { it.copy(showRulers = checked) } }
                            )
                            StudioOnOffToggle(
                                label = "Show Guides",
                                checked = state2D.showGuides,
                                onCheckedChange = { checked -> viewModel.update2DState("Toggled Guides") { it.copy(showGuides = checked) } }
                            )
                            StudioOnOffToggle(
                                label = "Snap to Grid",
                                checked = state2D.snapToGrid,
                                onCheckedChange = { checked -> viewModel.update2DState("Toggled Grid Snap") { it.copy(snapToGrid = checked) } }
                            )
                            HorizontalDivider(color = sc.hairlineBorder)
                            StudioSectionLabel("Artboard")
                            Surface(
                                color = sc.cardBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, sc.hairlineBorder)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TelemetryRow2D("Resolution", "${doc.canvas2D.widthPx} × ${doc.canvas2D.heightPx}")
                                    TelemetryRow2D("Frames", "${state2D.frames.size}")
                                }
                            }
                            StudioSectionLabel("Background")
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(
                                    CanvasBackgroundMode.TRANSPARENT_CHECKER to "Grid",
                                    CanvasBackgroundMode.SOLID_WHITE to "Light",
                                    CanvasBackgroundMode.SOLID_DARK to "Dark"
                                ).forEach { (bgMode, lbl) ->
                                    StudioSegmentedTab(
                                        label = lbl,
                                        selected = doc.canvas2D.backgroundMode == bgMode,
                                        onClick = { viewModel.update2DCanvasConfig("Background: $lbl") { it.copy(backgroundMode = bgMode) } },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomPanelTitle = "Timeline",
        bottomPanelContent = {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StudioIconButton(
                    icon = if (ui2D.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    label = if (ui2D.isPlaying) "Pause" else "Play",
                    testTag = "timeline2d_play_button",
                    selected = ui2D.isPlaying,
                    shape = CircleShape,
                    compact = true,
                    onClick = { viewModel.togglePlayback2D() }
                )
                Surface(
                    color = sc.buttonIdleFill,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, sc.buttonIdleBorder)
                ) {
                    Text(
                        text = "${state2D.currentFrameIndex + 1}/${state2D.frames.size}",
                        style = StudioMonoTextStyle,
                        color = sc.textPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))
                StudioSegmentedTab(
                    label = "Loop",
                    selected = state2D.loopPlayback,
                    onClick = { viewModel.update2DState { it.copy(loopPlayback = !it.loopPlayback) } }
                )
                StudioSegmentedTab(
                    label = "Onion −",
                    selected = state2D.onionSkinPrev,
                    onClick = { viewModel.update2DState { it.copy(onionSkinPrev = !it.onionSkinPrev) } }
                )
                StudioSegmentedTab(
                    label = "Onion +",
                    selected = state2D.onionSkinNext,
                    onClick = { viewModel.update2DState { it.copy(onionSkinNext = !it.onionSkinNext) } }
                )
                Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))
                StudioActionButton(
                    label = "+ Frame",
                    onClick = { viewModel.addFrame2D(false) },
                    testTag = "timeline2d_add_frame"
                )
                StudioActionButton(
                    label = "Duplicate",
                    icon = Icons.Outlined.ContentCopy,
                    onClick = { viewModel.addFrame2D(true) }
                )
                StudioActionButton(
                    label = "Export",
                    icon = Icons.Outlined.IosShare,
                    onClick = onOpenExport
                )
            }
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(state2D.frames) { idx, frame ->
                    val isCur = idx == state2D.currentFrameIndex
                    Surface(
                        modifier = Modifier
                            .width(92.dp)
                            .height(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.update2DState { it.copy(currentFrameIndex = idx) } }
                            .testTag("frame2d_$idx"),
                        color = if (isCur) sc.activeFill.copy(alpha = 0.14f) else sc.cardBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            width = if (isCur) 1.5.dp else 1.dp,
                            color = if (isCur) sc.activeFill else sc.hairlineBorder
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = frame.name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = sc.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${frame.durationMs}ms",
                                    style = StudioMonoTextStyle.copy(fontSize = 10.sp),
                                    color = sc.textSecondary
                                )
                            }
                            if (state2D.frames.size > 1) {
                                IconButton(onClick = { viewModel.deleteFrame2D(idx) }, modifier = Modifier.size(22.dp).clip(CircleShape)) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Delete Frame", tint = sc.textSecondary, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        floatingContextContent = if (ui2D.selectedElementId != null) {
            {
                StudioIconButton(Icons.Outlined.ContentCopy, "Duplicate Element", "ctx2d_duplicate", { viewModel.duplicateSelected2DElement() }, compact = true)
                StudioIconButton(Icons.Outlined.OpenWith, "Move Tool", "ctx2d_move", { viewModel.select2DTool(Tool2D.SELECT_MOVE) }, compact = true)
                StudioIconButton(Icons.Outlined.Delete, "Delete Element", "ctx2d_delete", { viewModel.deleteSelected2DElement() }, tint = sc.danger, compact = true)
            }
        } else null,
        viewportContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(sc.backdrop)
                    .padding(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, sc.hairlineBorder, RoundedCornerShape(8.dp))
                ) {
                    Canvas2DViewport(
                        doc = doc,
                        ui2D = ui2D,
                        viewModel = viewModel,
                        onRequestTextInsert = { pos -> showTextInsertDialog = pos }
                    )
                }
            }
        },
        onRequestHome = onRequestHome,
        onSaveNow = { viewModel.saveNow() },
        onSaveAndLeaveNow = { onSaved -> viewModel.saveNow(isAutosave = false, onSaved = onSaved) },
        onSaveAsCopy = { name, cb -> viewModel.saveAsCopy(name, cb) },
        onRenameProject = { name, cb -> viewModel.renameCurrentProject(name, cb) },
        onUndo = { viewModel.undo() },
        onRedo = { viewModel.redo() },
        onToggleLeftPanel = { viewModel.toggleLeftPanel() },
        onToggleRightPanel = { viewModel.toggleRightPanel() },
        onToggleBottomPanel = { viewModel.toggleBottomPanel() },
        onToggleViewportFocus = { viewModel.toggleViewportFocus() },
        onDismissContextToolbar = { viewModel.setContextualToolbarVisible(false) },
        onRestoreContextToolbar = { viewModel.setContextualToolbarVisible(true) },
        onOpenToolSearch = onOpenToolSearch,
        onOpenExport = onOpenExport,
        onOpenSettings = onOpenSettings,
        onOpenHelp = onOpenHelp,
        onLeaveConfirmed = onLeaveConfirmed,
        onDiscardAndLeave = {
            viewModel.discardRecoverySnapshotForCurrentProject()
            onLeaveConfirmed()
        },
        onToggleAiCreate = { viewModel.toggleAiCreate2D() },
        aiCreateSelected = ui2D.aiCreateActive,
        workspaceOverlay = {
            if (ui2D.precisionController.enabled) {
                FloatingPrecisionController(
                    state = ui2D.precisionController,
                    workspaceWidth = maxWidth,
                    workspaceHeight = maxHeight,
                    activeLabel = ui2D.activeTool.label,
                    stepLabel = "${ui2D.toolSettings.brushSize.toInt()}px • ${(ui2D.zoom * 100).toInt()}%",
                    is3D = false,
                    canApplyAction2D = true,
                    onDragOffsetDelta = { dx, dy, ww, wh, pw, ph ->
                        viewModel.updatePrecisionControllerPosition2D(dx, dy, ww, wh, pw, ph)
                    },
                    onSizeScaleChange = { viewModel.updatePrecisionControllerSettings2D(sizeScale = it) },
                    onSensitivityChange = { viewModel.updatePrecisionControllerSettings2D(sensitivity = it) },
                    onToggleSettings = { viewModel.updatePrecisionControllerSettings2D(settingsExpanded = it) },
                    onNudgeDrag = { dx, dy -> viewModel.applyPrecisionNudge2D(dx, dy, isContinuous = true) },
                    onNudgeEnd = { viewModel.finishInteractiveEdit2D() },
                    onStep = { sign -> viewModel.applyPrecisionStep2D(sign) },
                    onApply2DAction = { viewModel.applyPrecisionAction2D() },
                    onClose = { viewModel.setPrecisionControllerEnabled2D(false) }
                )
            }
        }
    )

    showTextInsertDialog?.let { pos ->
        StudioAlertDialog(
            onDismissRequest = { showTextInsertDialog = null },
            title = { Text("Insert 2D Text", color = sc.textPrimary) },
            text = {
                OutlinedTextField(
                    value = textInsertContent,
                    onValueChange = { textInsertContent = it },
                    label = { Text("Text Content") },
                    singleLine = true
                )
            },
            confirmButton = {
                StudioPrimaryButton(
                    label = "Add Text",
                    onClick = {
                        viewModel.add2DText(textInsertContent, pos.x, pos.y)
                        showTextInsertDialog = null
                    }
                )
            },
            dismissButton = {
                StudioActionButton(
                    label = "Cancel",
                    onClick = { showTextInsertDialog = null }
                )
            }
        )
    }
}

@Composable
private fun CompactTab2D(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        color = if (selected) sc.activeFill else sc.buttonIdleFill,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (selected) sc.activeFill else sc.buttonIdleBorder)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) sc.onActiveFill else sc.buttonIdleLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioCompactSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val sc = LocalStudioColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = sc.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueText,
                style = StudioMonoTextStyle,
                color = sc.textSecondary
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            thumb = {
                Box(
                    modifier = Modifier.size(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(sc.activeFill)
                            .border(1.5.dp, sc.panelBg, CircleShape)
                    )
                }
            },
            track = { sliderState ->
                val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start).coerceAtLeast(1e-5f)
                val fraction = ((sliderState.value - sliderState.valueRange.start) / span).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(sc.buttonIdleBorder)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(sc.activeFill)
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        )
    }
}

@Composable
private fun TelemetryRow2D(
    label: String,
    value: String
) {
    val sc = LocalStudioColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = sc.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = StudioMonoTextStyle,
            color = sc.textPrimary,
            maxLines = 1
        )
    }
}

private fun shape2DIcon(kind: ShapeKind2D): androidx.compose.ui.graphics.vector.ImageVector = when (kind) {
    ShapeKind2D.RECTANGLE -> Icons.Outlined.CropSquare
    ShapeKind2D.ELLIPSE -> Icons.Outlined.Circle
    ShapeKind2D.TRIANGLE -> Icons.Outlined.ChangeHistory
    ShapeKind2D.POLYGON -> Icons.Outlined.Hexagon
    ShapeKind2D.STAR -> Icons.Outlined.StarOutline
    ShapeKind2D.LINE -> Icons.Outlined.Remove
    ShapeKind2D.ARROW -> Icons.Outlined.ArrowForward
}

private fun tool2DIcon(tool: Tool2D): androidx.compose.ui.graphics.vector.ImageVector = when (tool) {
    Tool2D.SELECT_MOVE -> Icons.Outlined.OpenWith
    Tool2D.TRANSFORM -> Icons.Outlined.Transform
    Tool2D.RECT_SELECT -> Icons.Outlined.SelectAll
    Tool2D.LASSO_SELECT -> Icons.Outlined.Gesture
    Tool2D.MAGIC_WAND -> Icons.Outlined.AutoFixHigh
    Tool2D.PENCIL -> Icons.Outlined.Edit
    Tool2D.BRUSH -> Icons.Outlined.Brush
    Tool2D.ERASER -> Icons.Outlined.AutoFixNormal
    Tool2D.LINE_DRAW -> Icons.Outlined.HorizontalRule
    Tool2D.FREEHAND_PATH -> Icons.Outlined.Draw
    Tool2D.SHAPE_CIRCLE -> Icons.Outlined.Circle
    Tool2D.SHAPE_RECT -> Icons.Outlined.CropSquare
    Tool2D.SHAPE_TRIANGLE -> Icons.Outlined.ChangeHistory
    Tool2D.SHAPE_POLYGON -> Icons.Outlined.Hexagon
    Tool2D.SHAPE_STAR -> Icons.Outlined.StarOutline
    Tool2D.SHAPE_LINE -> Icons.Outlined.Remove
    Tool2D.SHAPE_ARROW -> Icons.Outlined.ArrowForward
    Tool2D.PEN_BEZIER -> Icons.Outlined.Timeline
    Tool2D.NODE_SELECT -> Icons.Outlined.ControlCamera
    Tool2D.PATH_EDIT -> Icons.Outlined.Polyline
    Tool2D.EYEDROPPER -> Icons.Outlined.Colorize
    Tool2D.SOLID_FILL -> Icons.Outlined.FormatColorFill
    Tool2D.GRADIENT_FILL -> Icons.Outlined.Gradient
    Tool2D.TEXT_TOOL -> Icons.Outlined.Title
    Tool2D.CROP -> Icons.Outlined.Crop
    Tool2D.RESIZE_CANVAS -> Icons.Outlined.AspectRatio
    Tool2D.ROTATE_CANVAS -> Icons.Outlined.RotateRight
    Tool2D.FLIP_CANVAS -> Icons.Outlined.Flip
}

@Composable
private fun Canvas2DViewport(
    doc: ProjectDocument,
    ui2D: Workspace2DUiState,
    viewModel: WorkspaceViewModel,
    onRequestTextInsert: (Offset) -> Unit
) {
    val state2D = doc.state2D
    val sc = LocalStudioColors.current
    val context = LocalContext.current
    val textMeasurer = rememberTextMeasurer()
    val pathCache = remember { Cached2DPathPool() }
    val imageCache = remember {
        object : LruCache<String, ImageBitmap>(24 * 1024) {
            override fun sizeOf(key: String, value: ImageBitmap): Int {
                return ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
            }
        }
    }
    DisposableEffect(imageCache) {
        onDispose {
            imageCache.evictAll()
        }
    }
    var imageCacheVersion by remember { mutableIntStateOf(0) }

    val currentFrameForPreload = state2D.frames.getOrNull(state2D.currentFrameIndex)
    val imagePathsToPreload = remember(currentFrameForPreload) {
        currentFrameForPreload?.layers?.flatMap { l -> l.images.map { it.filePath } }?.distinct().orEmpty()
    }
    val decodeCapPx = remember(doc.canvas2D.widthPx, doc.canvas2D.heightPx) {
        maxOf(doc.canvas2D.widthPx, doc.canvas2D.heightPx).coerceIn(512, 1600)
    }
    LaunchedEffect(imagePathsToPreload, decodeCapPx) {
        val missing = imagePathsToPreload.filter { it.isNotBlank() && imageCache.get(it) == null }
        if (missing.isEmpty()) return@LaunchedEffect
        var loadedAny = false
        withContext(Dispatchers.IO) {
            val safStorage = com.heaven.editor.studio.android.data.local.ProjectFolderStorageRegistry.getInstance(context)
            for (relPath in missing) {
                val targetFile = File(context.filesDir, relPath)
                safStorage.materializeRelativeAssetToCacheIfMissing(relPath, targetFile)
                val decoded = decodeStudioImage2D(targetFile, decodeCapPx)
                if (decoded != null) {
                    imageCache.put(relPath, decoded)
                    loadedAny = true
                }
            }
        }
        if (loadedAny) imageCacheVersion++
    }

    var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
    val activeStrokePoints = remember { ArrayList<Point2D>(128) }
    val activeStrokePath = remember { Path() }
    val activeLassoPoints = remember { ArrayList<Point2D>(128) }
    var activeStrokeVersion by remember { mutableIntStateOf(0) }
    var dragStartCanvas by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentCanvas by remember { mutableStateOf<Offset?>(null) }
    var lastTouchCanvas by remember { mutableStateOf<Offset?>(null) }
    var transformDragMode by remember { mutableStateOf(0) } // 0=move, 1=scaleBR, 2=rotate

    val canvasW = doc.canvas2D.widthPx.toFloat().coerceAtLeast(1f)
    val canvasH = doc.canvas2D.heightPx.toFloat().coerceAtLeast(1f)

    // Live state holders so pointerInput(Unit) never captures stale zoom/pan/size
    val latestUi2D by rememberUpdatedState(ui2D)
    val latestDoc by rememberUpdatedState(doc)
    val latestViewSize by rememberUpdatedState(viewSize)
    val latestCanvasW by rememberUpdatedState(canvasW)
    val latestCanvasH by rememberUpdatedState(canvasH)
    val latestTool by rememberUpdatedState(ui2D.activeTool)

    fun currentBaseScale(): Float {
        val vs = latestViewSize
        val cw = latestCanvasW
        val ch = latestCanvasH
        return minOf(
            (vs.width * 0.78f) / cw,
            (vs.height * 0.78f) / ch
        ).coerceAtLeast(0.05f) * latestUi2D.zoom
    }

    fun screenToCanvas(pos: Offset): Offset {
        val vs = latestViewSize
        val ui = latestUi2D
        val cw = latestCanvasW
        val ch = latestCanvasH
        val cx = vs.width / 2f + ui.panX
        val cy = vs.height / 2f + ui.panY
        val baseScale = currentBaseScale()
        val x = (pos.x - cx) / baseScale + cw / 2f
        val y = (pos.y - cy) / baseScale + ch / 2f
        return Offset(x, y)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.viewportBg)
            .onSizeChanged { viewSize = it }
            .pointerInput(Unit) {
                // Dedicated two-finger pinch & pan gesture (never fights 1-finger drawing)
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            // Cancel any active 1-finger stroke when second finger touches down
                            if (activeStrokePoints.isNotEmpty() || activeLassoPoints.isNotEmpty()) {
                                activeStrokePoints.clear()
                                activeLassoPoints.clear()
                                activeStrokePath.rewind()
                                activeStrokeVersion = 0
                            }
                            if (dragStartCanvas != null) {
                                dragStartCanvas = null
                                dragCurrentCanvas = null
                            }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroidSize = event.calculateCentroidSize(useCurrent = true)
                            if (centroidSize > 0f && abs(zoomChange - 1f) > 0.002f) {
                                viewModel.set2DZoom(latestUi2D.zoom * zoomChange)
                            }
                            if (panChange != Offset.Zero) {
                                viewModel.pan2D(panChange.x, panChange.y)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (latestUi2D.precisionController.enabled || !latestUi2D.toolActive2D) {
                        return@detectTapGestures
                    }
                    val cp = screenToCanvas(pos)
                    lastTouchCanvas = cp
                    when (latestTool) {
                        Tool2D.SELECT_MOVE, Tool2D.TRANSFORM -> viewModel.select2DElementAt(cp.x, cp.y)
                        Tool2D.NODE_SELECT -> viewModel.selectNearest2DBezierNode(cp.x, cp.y)
                        Tool2D.TEXT_TOOL -> onRequestTextInsert(cp)
                        Tool2D.PEN_BEZIER, Tool2D.PATH_EDIT -> viewModel.add2DBezierNode(Point2D(cp.x, cp.y))
                        Tool2D.EYEDROPPER -> viewModel.sample2DColorAt(cp.x, cp.y)
                        Tool2D.MAGIC_WAND -> viewModel.magicWandSelect2D(cp.x, cp.y)
                        Tool2D.SOLID_FILL -> viewModel.solidFill2DAt(cp.x, cp.y)
                        Tool2D.GRADIENT_FILL -> viewModel.applyGradientFill2D(Point2D(cp.x, cp.y), Point2D(cp.x + 1f, cp.y + 1f))
                        Tool2D.SHAPE_CIRCLE -> viewModel.add2DShape(ShapeKind2D.ELLIPSE, cp.x - 90f, cp.y - 90f, 180f, 180f)
                        Tool2D.SHAPE_RECT -> viewModel.add2DShape(ShapeKind2D.RECTANGLE, cp.x - 100f, cp.y - 75f, 200f, 150f)
                        Tool2D.SHAPE_TRIANGLE -> viewModel.add2DShape(ShapeKind2D.TRIANGLE, cp.x - 90f, cp.y - 80f, 180f, 160f)
                        Tool2D.SHAPE_POLYGON -> viewModel.add2DShape(ShapeKind2D.POLYGON, cp.x - 90f, cp.y - 90f, 180f, 180f)
                        Tool2D.SHAPE_STAR -> viewModel.add2DShape(ShapeKind2D.STAR, cp.x - 90f, cp.y - 90f, 180f, 180f)
                        Tool2D.SHAPE_LINE -> viewModel.add2DShape(ShapeKind2D.LINE, cp.x - 100f, cp.y, 200f, 20f)
                        Tool2D.SHAPE_ARROW -> viewModel.add2DShape(ShapeKind2D.ARROW, cp.x - 100f, cp.y - 40f, 200f, 80f)
                        else -> Unit
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        if (latestUi2D.precisionController.enabled || !latestUi2D.toolActive2D) {
                            return@detectDragGestures
                        }
                        val cp = screenToCanvas(start)
                        lastTouchCanvas = cp
                        transformDragMode = 0
                        when (latestTool) {
                            Tool2D.BRUSH, Tool2D.PENCIL, Tool2D.ERASER, Tool2D.FREEHAND_PATH, Tool2D.LINE_DRAW -> {
                                activeStrokePoints.clear()
                                activeStrokePoints.add(Point2D(cp.x, cp.y))
                                activeStrokePath.rewind()
                                activeStrokePath.moveTo(cp.x, cp.y)
                                activeStrokeVersion++
                            }
                            Tool2D.LASSO_SELECT -> {
                                activeLassoPoints.clear()
                                activeLassoPoints.add(Point2D(cp.x, cp.y))
                                activeStrokeVersion++
                            }
                            Tool2D.NODE_SELECT -> {
                                viewModel.selectNearest2DBezierNode(cp.x, cp.y)
                            }
                            Tool2D.EYEDROPPER -> {
                                viewModel.sample2DColorAt(cp.x, cp.y)
                            }
                            Tool2D.TRANSFORM -> {
                                val selId = latestUi2D.selectedElementId
                                val curFrame = latestDoc.state2D.frames.getOrNull(latestDoc.state2D.currentFrameIndex)
                                val hitThreshold = (28f / currentBaseScale()).coerceIn(16f, 64f)
                                if (selId != null && curFrame != null) {
                                    val sh = curFrame.layers.asSequence().flatMap { it.shapes.asSequence() }.firstOrNull { it.id == selId }
                                    val im = curFrame.layers.asSequence().flatMap { it.images.asSequence() }.firstOrNull { it.id == selId }
                                    val tx = curFrame.layers.asSequence().flatMap { it.texts.asSequence() }.firstOrNull { it.id == selId }
                                    val bp = curFrame.layers.asSequence().flatMap { it.paths.asSequence() }.firstOrNull { it.id == selId }
                                    val box = when {
                                        sh != null -> Rect2D(sh.x, sh.y, sh.width, sh.height)
                                        im != null -> Rect2D(im.x, im.y, im.width, im.height)
                                        tx != null -> Rect2D(tx.x, tx.y, (tx.text.length * tx.fontSizeSp * 0.6f).coerceAtLeast(48f), (tx.fontSizeSp * 1.4f).coerceAtLeast(32f))
                                        bp != null && bp.nodes.isNotEmpty() -> {
                                            val minX = bp.nodes.minOf { it.x }; val maxX = bp.nodes.maxOf { it.x }
                                            val minY = bp.nodes.minOf { it.y }; val maxY = bp.nodes.maxOf { it.y }
                                            Rect2D(minX, minY, (maxX - minX).coerceAtLeast(24f), (maxY - minY).coerceAtLeast(24f))
                                        }
                                        else -> null
                                    }
                                    if (box != null) {
                                        val rotKnobX = box.x + box.width * 0.5f
                                        val rotKnobY = box.y - (32f / currentBaseScale()).coerceIn(16f, 60f)
                                        val dRot = kotlin.math.hypot((cp.x - rotKnobX).toDouble(), (cp.y - rotKnobY).toDouble()).toFloat()
                                        val dBr = kotlin.math.hypot((cp.x - box.right).toDouble(), (cp.y - box.bottom).toDouble()).toFloat()
                                        transformDragMode = when {
                                            (sh != null || im != null || tx != null) && dRot <= hitThreshold -> 2
                                            dBr <= hitThreshold -> 1
                                            else -> 0
                                        }
                                    }
                                }
                            }
                            Tool2D.SHAPE_CIRCLE, Tool2D.SHAPE_RECT, Tool2D.SHAPE_TRIANGLE, Tool2D.SHAPE_POLYGON, Tool2D.SHAPE_STAR, Tool2D.SHAPE_LINE, Tool2D.SHAPE_ARROW, Tool2D.GRADIENT_FILL, Tool2D.RECT_SELECT, Tool2D.CROP -> {
                                dragStartCanvas = cp
                                dragCurrentCanvas = cp
                            }
                            else -> Unit
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (latestUi2D.precisionController.enabled || !latestUi2D.toolActive2D) {
                            viewModel.pan2D(dragAmount.x, dragAmount.y)
                            return@detectDragGestures
                        }
                        val cp = screenToCanvas(change.position)
                        lastTouchCanvas = cp
                        when (latestTool) {
                            Tool2D.BRUSH, Tool2D.PENCIL, Tool2D.ERASER, Tool2D.FREEHAND_PATH, Tool2D.LINE_DRAW -> {
                                if (latestTool == Tool2D.LINE_DRAW && activeStrokePoints.isNotEmpty()) {
                                    val first = activeStrokePoints[0]
                                    activeStrokePoints.clear()
                                    activeStrokePoints.add(first)
                                    activeStrokePoints.add(Point2D(cp.x, cp.y))
                                    activeStrokePath.rewind()
                                    activeStrokePath.moveTo(first.x, first.y)
                                    activeStrokePath.lineTo(cp.x, cp.y)
                                } else {
                                    if (activeStrokePoints.isEmpty()) {
                                        activeStrokePath.rewind()
                                        activeStrokePath.moveTo(cp.x, cp.y)
                                    } else {
                                        activeStrokePath.lineTo(cp.x, cp.y)
                                    }
                                    activeStrokePoints.add(Point2D(cp.x, cp.y))
                                }
                                activeStrokeVersion++
                            }
                            Tool2D.LASSO_SELECT -> {
                                activeLassoPoints.add(Point2D(cp.x, cp.y))
                                activeStrokeVersion++
                            }
                            Tool2D.NODE_SELECT -> {
                                val baseScale = currentBaseScale()
                                viewModel.moveActive2DBezierNode(dragAmount.x / baseScale, dragAmount.y / baseScale)
                            }
                            Tool2D.EYEDROPPER -> {
                                viewModel.sample2DColorAt(cp.x, cp.y)
                            }
                            Tool2D.SELECT_MOVE -> {
                                val baseScale = currentBaseScale()
                                viewModel.moveSelected2DElement(dragAmount.x / baseScale, dragAmount.y / baseScale)
                            }
                            Tool2D.TRANSFORM -> {
                                val baseScale = currentBaseScale()
                                val dx = dragAmount.x / baseScale
                                val dy = dragAmount.y / baseScale
                                when (transformDragMode) {
                                    1 -> viewModel.resizeSelected2DElement(dx, dy)
                                    2 -> {
                                        val selId = latestUi2D.selectedElementId
                                        val curFrame = latestDoc.state2D.frames.getOrNull(latestDoc.state2D.currentFrameIndex)
                                        var cx = cp.x
                                        var cy = cp.y
                                        if (curFrame != null && selId != null) {
                                            outer@ for (l in curFrame.layers) {
                                                for (sh in l.shapes) {
                                                    if (sh.id == selId) {
                                                        cx = sh.x + sh.width * 0.5f
                                                        cy = sh.y + sh.height * 0.5f
                                                        break@outer
                                                    }
                                                }
                                                for (im in l.images) {
                                                    if (im.id == selId) {
                                                        cx = im.x + im.width * 0.5f
                                                        cy = im.y + im.height * 0.5f
                                                        break@outer
                                                    }
                                                }
                                                for (tx in l.texts) {
                                                    if (tx.id == selId) {
                                                        cx = tx.x
                                                        cy = tx.y
                                                        break@outer
                                                    }
                                                }
                                            }
                                        }
                                        val ang = Math.toDegrees(kotlin.math.atan2((cp.y - cy).toDouble(), (cp.x - cx).toDouble())).toFloat() + 90f
                                        viewModel.setSelected2DRotation(ang)
                                    }
                                    else -> viewModel.moveSelected2DElement(dx, dy)
                                }
                            }
                            Tool2D.SHAPE_CIRCLE, Tool2D.SHAPE_RECT, Tool2D.SHAPE_TRIANGLE, Tool2D.SHAPE_POLYGON, Tool2D.SHAPE_STAR, Tool2D.SHAPE_LINE, Tool2D.SHAPE_ARROW, Tool2D.GRADIENT_FILL, Tool2D.RECT_SELECT, Tool2D.CROP -> {
                                dragCurrentCanvas = cp
                            }
                            else -> viewModel.pan2D(dragAmount.x, dragAmount.y)
                        }
                    },
                    onDragEnd = {
                        if (latestUi2D.precisionController.enabled || !latestUi2D.toolActive2D) {
                            transformDragMode = 0
                            return@detectDragGestures
                        }
                        when (latestTool) {
                            Tool2D.BRUSH, Tool2D.PENCIL, Tool2D.ERASER, Tool2D.FREEHAND_PATH, Tool2D.LINE_DRAW -> {
                                if (activeStrokePoints.size >= 2) viewModel.add2DStroke(activeStrokePoints.toList())
                                activeStrokePoints.clear()
                                activeStrokePath.rewind()
                                activeStrokeVersion = 0
                            }
                            Tool2D.LASSO_SELECT -> {
                                if (activeLassoPoints.size >= 3) {
                                    viewModel.select2DElementsInPolygon(activeLassoPoints.toList())
                                }
                                activeLassoPoints.clear()
                                activeStrokeVersion = 0
                            }
                            Tool2D.RECT_SELECT -> {
                                val s = dragStartCanvas
                                val e = dragCurrentCanvas
                                if (s != null && e != null) {
                                    val rect = Rect2D(
                                        minOf(s.x, e.x),
                                        minOf(s.y, e.y),
                                        abs(e.x - s.x).coerceAtLeast(8f),
                                        abs(e.y - s.y).coerceAtLeast(8f)
                                    )
                                    viewModel.select2DElementsInRect(rect)
                                }
                                dragStartCanvas = null
                                dragCurrentCanvas = null
                            }
                            Tool2D.CROP -> {
                                val s = dragStartCanvas
                                val e = dragCurrentCanvas
                                if (s != null && e != null) {
                                    val cw = latestCanvasW
                                    val ch = latestCanvasH
                                    val rx = minOf(s.x, e.x).coerceIn(0f, (cw - 16f).coerceAtLeast(0f))
                                    val ry = minOf(s.y, e.y).coerceIn(0f, (ch - 16f).coerceAtLeast(0f))
                                    val rw = abs(e.x - s.x).coerceIn(16f, (cw - rx).coerceAtLeast(16f))
                                    val rh = abs(e.y - s.y).coerceIn(16f, (ch - ry).coerceAtLeast(16f))
                                    viewModel.set2DCropRect(Rect2D(rx, ry, rw, rh))
                                }
                                dragStartCanvas = null
                                dragCurrentCanvas = null
                            }
                            Tool2D.GRADIENT_FILL -> {
                                val s = dragStartCanvas
                                val e = dragCurrentCanvas
                                if (s != null && e != null) {
                                    viewModel.applyGradientFill2D(Point2D(s.x, s.y), Point2D(e.x, e.y))
                                }
                                dragStartCanvas = null
                                dragCurrentCanvas = null
                            }
                            Tool2D.SHAPE_CIRCLE, Tool2D.SHAPE_RECT, Tool2D.SHAPE_TRIANGLE, Tool2D.SHAPE_POLYGON, Tool2D.SHAPE_STAR, Tool2D.SHAPE_LINE, Tool2D.SHAPE_ARROW -> {
                                val s = dragStartCanvas
                                val e = dragCurrentCanvas
                                if (s != null && e != null) {
                                    val kind = when (latestTool) {
                                        Tool2D.SHAPE_CIRCLE -> ShapeKind2D.ELLIPSE
                                        Tool2D.SHAPE_TRIANGLE -> ShapeKind2D.TRIANGLE
                                        Tool2D.SHAPE_POLYGON -> ShapeKind2D.POLYGON
                                        Tool2D.SHAPE_STAR -> ShapeKind2D.STAR
                                        Tool2D.SHAPE_LINE -> ShapeKind2D.LINE
                                        Tool2D.SHAPE_ARROW -> ShapeKind2D.ARROW
                                        else -> ShapeKind2D.RECTANGLE
                                    }
                                    if (kind == ShapeKind2D.LINE) {
                                        viewModel.add2DShape(kind, s.x, s.y, e.x - s.x, e.y - s.y)
                                    } else {
                                        val x = minOf(s.x, e.x)
                                        val y = minOf(s.y, e.y)
                                        val w = abs(e.x - s.x).coerceAtLeast(48f)
                                        val h = abs(e.y - s.y).coerceAtLeast(48f)
                                        viewModel.add2DShape(kind, x, y, w, h)
                                    }
                                }
                                dragStartCanvas = null
                                dragCurrentCanvas = null
                            }
                            else -> {
                                viewModel.finishInteractiveEdit2D()
                            }
                        }
                        transformDragMode = 0
                    },
                    onDragCancel = {
                        viewModel.finishInteractiveEdit2D()
                        activeStrokePoints.clear()
                        activeLassoPoints.clear()
                        activeStrokePath.rewind()
                        activeStrokeVersion = 0
                        dragStartCanvas = null
                        dragCurrentCanvas = null
                        transformDragMode = 0
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val baseScale = minOf(
                (size.width * 0.78f) / canvasW,
                (size.height * 0.78f) / canvasH
            ).coerceAtLeast(0.05f) * ui2D.zoom
            val left = size.width / 2f + ui2D.panX - (canvasW * baseScale) / 2f
            val top = size.height / 2f + ui2D.panY - (canvasH * baseScale) / 2f
            val cw = canvasW * baseScale
            val ch = canvasH * baseScale

            // 1. Soft Artboard Drop Shadow on #303030 Studio Backdrop
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.28f),
                topLeft = Offset(left + 4f, top + 6f),
                size = Size(cw, ch),
                cornerRadius = CornerRadius(2f)
            )
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.14f),
                topLeft = Offset(left + 8f, top + 12f),
                size = Size(cw, ch),
                cornerRadius = CornerRadius(4f)
            )

            // 2. Clipped Artboard Region (Prevents checkerboard cutoffs & off-canvas bleed)
            clipRect(left = left, top = top, right = left + cw, bottom = top + ch) {
                when (doc.canvas2D.backgroundMode) {
                    CanvasBackgroundMode.SOLID_WHITE -> drawRect(Color.White, Offset(left, top), Size(cw, ch))
                    CanvasBackgroundMode.SOLID_DARK -> drawRect(Color(0xFF1A1A1E), Offset(left, top), Size(cw, ch))
                    else -> {
                        val tile = (24f * baseScale).coerceIn(10f, 96f)
                        pathCache.drawCheckerboard(this, left, top, cw, ch, tile)
                    }
                }

                @Suppress("UNUSED_EXPRESSION")
                imageCacheVersion
                val curIdx = state2D.currentFrameIndex
                val prevFrame = if (state2D.onionSkinPrev && curIdx > 0) state2D.frames.getOrNull(curIdx - 1) else null
                val nextFrame = if (state2D.onionSkinNext && curIdx + 1 < state2D.frames.size) state2D.frames.getOrNull(curIdx + 1) else null
                val curFrame = state2D.frames.getOrNull(curIdx)

                val hasActiveStroke = activeStrokeVersion > 0 && activeStrokePoints.size >= 2
                val needsOffscreenLayer = (hasActiveStroke && ui2D.activeTool == Tool2D.ERASER) ||
                    frameRequiresLayerIsolation(curFrame) ||
                    frameRequiresLayerIsolation(prevFrame) ||
                    frameRequiresLayerIsolation(nextFrame)

                if (needsOffscreenLayer) {
                    drawContext.canvas.saveLayer(
                        Rect(left, top, left + cw, top + ch),
                        pathCache.layerPaint
                    )
                }
                try {
                    if (prevFrame != null) {
                        draw2DFrame(prevFrame, left, top, cw, ch, baseScale, state2D.onionSkinOpacity * 0.45f, ui2D.selectedElementId, textMeasurer, pathCache, imageCache)
                    }
                    if (nextFrame != null) {
                        draw2DFrame(nextFrame, left, top, cw, ch, baseScale, state2D.onionSkinOpacity * 0.35f, ui2D.selectedElementId, textMeasurer, pathCache, imageCache)
                    }
                    if (curFrame != null) {
                        draw2DFrame(curFrame, left, top, cw, ch, baseScale, 1f, ui2D.selectedElementId, textMeasurer, pathCache, imageCache)
                    }

                    // Live Active Stroke (O(1) incremental path in canvas space)
                    if (hasActiveStroke) {
                        val isErasing = ui2D.activeTool == Tool2D.ERASER
                        withTransform({
                            translate(left, top)
                            scale(baseScale, baseScale, Offset.Zero)
                        }) {
                            drawPath(
                                path = activeStrokePath,
                                color = if (isErasing) Color.Black else Color(ui2D.toolSettings.foregroundArgb),
                                style = Stroke(width = ui2D.toolSettings.brushSize, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                blendMode = if (isErasing) BlendMode.Clear else BlendMode.SrcOver
                            )
                        }
                    }
                } finally {
                    if (needsOffscreenLayer) {
                        drawContext.canvas.restore()
                    }
                }

                // Adaptive Grid Overlay inside artboard
                if (state2D.showGrid) {
                    val rawPxStep = when {
                        baseScale < 0.25f -> 400f
                        baseScale < 0.6f -> 200f
                        baseScale < 1.5f -> 100f
                        else -> 50f
                    }
                    val step = rawPxStep * baseScale
                    if (step >= 8f) {
                        val gridColor = if (doc.canvas2D.backgroundMode == CanvasBackgroundMode.SOLID_WHITE) {
                            Color(0x1F0F172A)
                        } else {
                            Color(0x28FFFFFF)
                        }
                        var gx = left + step
                        while (gx < left + cw) {
                            drawLine(gridColor, Offset(gx, top), Offset(gx, top + ch), 1f)
                            gx += step
                        }
                        var gy = top + step
                        while (gy < top + ch) {
                            drawLine(gridColor, Offset(left, gy), Offset(left + cw, gy), 1f)
                            gy += step
                        }
                    }
                }
            }

            // 3. Selection Outlines, Transform Rotation Handle, Crop & Lasso Overlays
            state2D.frames.getOrNull(state2D.currentFrameIndex)?.let { cur ->
                draw2DSelectionHandles(
                    frame = cur,
                    left = left,
                    top = top,
                    scale = baseScale,
                    selectedId = ui2D.selectedElementId,
                    selectedIds = ui2D.selectedElementIds,
                    activeBezierHit = ui2D.activeBezierNodeHit,
                    showRotateHandle = ui2D.activeTool == Tool2D.TRANSFORM,
                    showAllPathNodes = ui2D.activeTool == Tool2D.PEN_BEZIER ||
                        ui2D.activeTool == Tool2D.NODE_SELECT ||
                        ui2D.activeTool == Tool2D.PATH_EDIT,
                    textMeasurer = textMeasurer,
                    pathCache = pathCache,
                    sc = sc
                )
            }

            ui2D.selectionRect?.let { sel ->
                val dash = pathCache.marqueeDashEffect
                val topLeft = Offset(left + sel.x * baseScale, top + sel.y * baseScale)
                val rectSize = Size(sel.width * baseScale, sel.height * baseScale)
                drawRect(
                    color = sc.selectionSecondary.copy(alpha = 0.14f),
                    topLeft = topLeft,
                    size = rectSize
                )
                drawRect(
                    color = sc.selectionContrast.copy(alpha = 0.65f),
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(width = 3.6f, pathEffect = dash)
                )
                drawRect(
                    color = sc.selectionSecondary,
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(width = 2.0f, pathEffect = dash)
                )
            }

            val lassoToDraw = if (activeStrokeVersion >= 0 && activeLassoPoints.size >= 2) activeLassoPoints else ui2D.lassoPolygon
            if (lassoToDraw.size >= 2) {
                val lassoPath = pathCache.scratchPath.apply {
                    rewind()
                    moveTo(left + lassoToDraw.first().x * baseScale, top + lassoToDraw.first().y * baseScale)
                    for (i in 1 until lassoToDraw.size) {
                        lineTo(left + lassoToDraw[i].x * baseScale, top + lassoToDraw[i].y * baseScale)
                    }
                    if (activeLassoPoints.isEmpty() && lassoToDraw.size >= 3) close()
                }
                val lassoDash = pathCache.lassoDashEffect
                drawPath(
                    path = lassoPath,
                    color = sc.selectionContrast.copy(alpha = 0.65f),
                    style = Stroke(width = 3.6f, pathEffect = lassoDash)
                )
                drawPath(
                    path = lassoPath,
                    color = sc.selectionSecondary,
                    style = Stroke(width = 2.0f, pathEffect = lassoDash)
                )
            }

            if (ui2D.activeTool == Tool2D.CROP && ui2D.cropRect != null) {
                val cr = ui2D.cropRect
                val cx = left + cr.x * baseScale
                val cy = top + cr.y * baseScale
                val crW = cr.width * baseScale
                val crH = cr.height * baseScale
                drawRect(sc.selectionContrast.copy(alpha = 0.78f), Offset(cx, cy), Size(crW, crH), style = Stroke(4.2f))
                drawRect(sc.selectionPrimary, Offset(cx, cy), Size(crW, crH), style = Stroke(2.4f))
                drawCircle(sc.selectionContrast, 6.5f, Offset(cx, cy))
                drawCircle(sc.selectionPrimary, 6.5f, Offset(cx, cy), style = Stroke(2.2f))
                drawCircle(sc.selectionContrast, 6.5f, Offset(cx + crW, cy))
                drawCircle(sc.selectionPrimary, 6.5f, Offset(cx + crW, cy), style = Stroke(2.2f))
                drawCircle(sc.selectionContrast, 6.5f, Offset(cx, cy + crH))
                drawCircle(sc.selectionPrimary, 6.5f, Offset(cx, cy + crH), style = Stroke(2.2f))
                drawCircle(sc.selectionContrast, 6.5f, Offset(cx + crW, cy + crH))
                drawCircle(sc.selectionPrimary, 6.5f, Offset(cx + crW, cy + crH), style = Stroke(2.2f))
            }

            val ds = dragStartCanvas
            val dc = dragCurrentCanvas
            if (ds != null && dc != null) {
                if (ui2D.activeTool == Tool2D.GRADIENT_FILL) {
                    val p0 = Offset(left + ds.x * baseScale, top + ds.y * baseScale)
                    val p1 = Offset(left + dc.x * baseScale, top + dc.y * baseScale)
                    drawLine(sc.selectionContrast.copy(alpha = 0.75f), p0, p1, strokeWidth = 4.2f)
                    drawLine(sc.selectionSecondary, p0, p1, strokeWidth = 2.4f)
                    drawCircle(sc.selectionSecondary, 5.5f, p0)
                    drawCircle(sc.selectionContrast, 5.5f, p1)
                    drawCircle(sc.selectionPrimary, 5.5f, p1, style = Stroke(2f))
                } else {
                    val sx = left + minOf(ds.x, dc.x) * baseScale
                    val sy = top + minOf(ds.y, dc.y) * baseScale
                    val sw = abs(dc.x - ds.x) * baseScale
                    val sh = abs(dc.y - ds.y) * baseScale
                    drawRect(sc.selectionContrast.copy(alpha = 0.65f), Offset(sx, sy), Size(sw, sh), style = Stroke(3.6f))
                    drawRect(sc.selectionSecondary, Offset(sx, sy), Size(sw, sh), style = Stroke(2.0f))
                }
            }

            // Crisp Artboard Hairline Frame
            drawRect(sc.strongBorder.copy(alpha = 0.7f), Offset(left, top), Size(cw, ch), style = Stroke(1.25f))

            // 4. Calibrated Pixel Rulers (Top & Left edges with major/minor ticks & pixel numbers)
            if (state2D.showRulers) {
                drawCalibrated2DRulers(
                    left = left,
                    top = top,
                    baseScale = baseScale,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    textMeasurer = textMeasurer,
                    pathCache = pathCache,
                    sc = sc
                )
            }

            // 5. Precision Mode Reticle
            if (ui2D.precisionMode && lastTouchCanvas != null) {
                val lx = left + lastTouchCanvas!!.x * baseScale
                val ly = top + lastTouchCanvas!!.y * baseScale
                drawCircle(sc.selectionContrast.copy(alpha = 0.65f), radius = 24f, center = Offset(lx, ly), style = Stroke(3.4f))
                drawCircle(sc.selectionSecondary, radius = 24f, center = Offset(lx, ly), style = Stroke(1.8f))
                drawLine(sc.selectionContrast.copy(alpha = 0.65f), Offset(lx - 10f, ly), Offset(lx + 10f, ly), 3.0f)
                drawLine(sc.selectionContrast.copy(alpha = 0.65f), Offset(lx, ly - 10f), Offset(lx, ly + 10f), 3.0f)
                drawLine(sc.selectionSecondary, Offset(lx - 10f, ly), Offset(lx + 10f, ly), 1.6f)
                drawLine(sc.selectionSecondary, Offset(lx, ly - 10f), Offset(lx, ly + 10f), 1.6f)
            }

            // 6. Floating Precision Controller Crosshair Cursor
            if (ui2D.precisionController.enabled) {
                val px = left + (ui2D.precisionCursorX ?: (canvasW * 0.5f)) * baseScale
                val py = top + (ui2D.precisionCursorY ?: (canvasH * 0.5f)) * baseScale
                drawCircle(sc.selectionContrast.copy(alpha = 0.78f), radius = 16f, center = Offset(px, py), style = Stroke(3.2f))
                drawCircle(sc.selectionPrimary, radius = 16f, center = Offset(px, py), style = Stroke(1.8f))
                drawLine(sc.selectionPrimary, Offset(px - 22f, py), Offset(px + 22f, py), 1.6f)
                drawLine(sc.selectionPrimary, Offset(px, py - 22f), Offset(px, py + 22f), 1.6f)
            }
        }

        // Sleek 2D Viewport HUD Pill (Top-End, clear of rulers and bottom contextual bar)
        val rulerOffsetTop = if (state2D.showRulers) {
            with(LocalDensity.current) { 22f.toDp() } + 6.dp
        } else {
            8.dp
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = rulerOffsetTop, end = 8.dp),
            color = sc.panelElevated.copy(alpha = 0.90f),
            shape = CircleShape,
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "${doc.canvas2D.widthPx}×${doc.canvas2D.heightPx}",
                    style = StudioMonoTextStyle,
                    color = sc.textSecondary
                )
                lastTouchCanvas?.let { pt ->
                    Text(
                        text = "${pt.x.roundToInt()},${pt.y.roundToInt()}",
                        style = StudioMonoTextStyle,
                        color = sc.textSecondary
                    )
                }
                Box(Modifier.width(1.dp).height(12.dp).background(sc.hairlineBorder))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable { viewModel.set2DZoom((ui2D.zoom * 0.8f).coerceAtLeast(0.2f)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "−",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = sc.textPrimary
                    )
                }
                Text(
                    text = "${(ui2D.zoom * 100).roundToInt()}%",
                    style = StudioMonoTextStyle,
                    color = sc.textPrimary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { viewModel.reset2DView(1.0f) }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable { viewModel.set2DZoom((ui2D.zoom * 1.25f).coerceAtMost(8f)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = sc.textPrimary
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawCalibrated2DRulers(
    left: Float,
    top: Float,
    baseScale: Float,
    canvasW: Float,
    canvasH: Float,
    textMeasurer: TextMeasurer,
    pathCache: Cached2DPathPool,
    sc: StudioColors
) {
    val rulerThickness = 22f
    val rulerBg = sc.panelElevated.copy(alpha = 0.92f)
    val rulerBorder = sc.hairlineBorder
    val tickColor = sc.textMuted

    drawRect(rulerBg, Offset.Zero, Size(size.width, rulerThickness))
    drawRect(rulerBg, Offset.Zero, Size(rulerThickness, size.height))
    drawLine(rulerBorder, Offset(0f, rulerThickness), Offset(size.width, rulerThickness), 1f)
    drawLine(rulerBorder, Offset(rulerThickness, 0f), Offset(rulerThickness, size.height), 1f)

    val pxStep = when {
        baseScale < 0.20f -> 500
        baseScale < 0.45f -> 200
        baseScale < 1.0f -> 100
        baseScale < 2.2f -> 50
        else -> 25
    }
    val subStep = (pxStep / 5).coerceAtLeast(5)

    // Horizontal ruler ticks
    val minCanvasX = floor(((rulerThickness - left) / baseScale) / subStep).toInt() * subStep
    val maxCanvasX = ceil((size.width - left) / baseScale).toInt()
    var cx = minCanvasX
    while (cx <= maxCanvasX) {
        val sx = left + cx * baseScale
        if (sx >= rulerThickness && sx <= size.width) {
            val isMajor = cx % pxStep == 0
            val tickH = if (isMajor) 10f else 4f
            drawLine(tickColor, Offset(sx, rulerThickness - tickH), Offset(sx, rulerThickness), 1f)
            if (isMajor && cx >= 0 && cx <= canvasW.toInt() + pxStep) {
                val measured = pathCache.rulerLabel(cx, textMeasurer, sc.textSecondary)
                drawText(measured, topLeft = Offset(sx + 2f, 2f))
            }
        }
        cx += subStep
    }

    // Vertical ruler ticks
    val minCanvasY = floor(((rulerThickness - top) / baseScale) / subStep).toInt() * subStep
    val maxCanvasY = ceil((size.height - top) / baseScale).toInt()
    var cy = minCanvasY
    while (cy <= maxCanvasY) {
        val sy = top + cy * baseScale
        if (sy >= rulerThickness && sy <= size.height) {
            val isMajor = cy % pxStep == 0
            val tickW = if (isMajor) 10f else 4f
            drawLine(tickColor, Offset(rulerThickness - tickW, sy), Offset(rulerThickness, sy), 1f)
            if (isMajor && cy >= 0 && cy <= canvasH.toInt() + pxStep) {
                val measured = pathCache.rulerLabel(cy, textMeasurer, sc.textSecondary)
                drawText(measured, topLeft = Offset(2f, sy + 2f))
            }
        }
        cy += subStep
    }

    // Corner origin square
    drawRect(sc.panelBg, Offset.Zero, Size(rulerThickness, rulerThickness))
    drawLine(rulerBorder, Offset(0f, rulerThickness), Offset(rulerThickness, rulerThickness), 1f)
    drawLine(rulerBorder, Offset(rulerThickness, 0f), Offset(rulerThickness, rulerThickness), 1f)
}

private fun DrawScope.draw2DSelectionHandles(
    frame: Frame2D,
    left: Float,
    top: Float,
    scale: Float,
    selectedId: String?,
    selectedIds: Set<String>,
    activeBezierHit: Canvas2DTransformOps.BezierNodeHit?,
    showRotateHandle: Boolean,
    showAllPathNodes: Boolean,
    textMeasurer: TextMeasurer,
    pathCache: Cached2DPathPool,
    sc: StudioColors
) {
    val activeSet = if (selectedIds.isNotEmpty()) selectedIds else setOfNotNull(selectedId)
    val contrastColor = sc.selectionContrast
    val contrastHalo = contrastColor.copy(alpha = 0.85f)

    fun DrawScope.drawCornerBoxWithHandles(
        bx: Float,
        by: Float,
        bw: Float,
        bh: Float,
        accent: Color,
        isPrimary: Boolean,
        rotDeg: Float,
        drawRotate: Boolean
    ) {
        val pad = 4f
        val rx = bx - pad
        val ry = by - pad
        val rw = bw + pad * 2f
        val rh = bh + pad * 2f
        val pivot = Offset(bx + bw * 0.5f, by + bh * 0.5f)
        withTransform({
            if (rotDeg != 0f) rotate(rotDeg, pivot = pivot)
        }) {
            drawRect(contrastHalo, Offset(rx, ry), Size(rw, rh), style = Stroke(if (isPrimary) 3.8f else 3.2f))
            drawRect(accent, Offset(rx, ry), Size(rw, rh), style = Stroke(if (isPrimary) 2.2f else 1.7f))
            val r = if (isPrimary) 6.2f else 5.0f
            val hStroke = Stroke(2.2f)
            val cTL = Offset(rx, ry)
            val cTR = Offset(rx + rw, ry)
            val cBL = Offset(rx, ry + rh)
            val cBR = Offset(rx + rw, ry + rh)
            drawCircle(contrastColor, r, cTL); drawCircle(accent, r, cTL, style = hStroke)
            drawCircle(contrastColor, r, cTR); drawCircle(accent, r, cTR, style = hStroke)
            drawCircle(contrastColor, r, cBL); drawCircle(accent, r, cBL, style = hStroke)
            drawCircle(contrastColor, r, cBR); drawCircle(accent, r, cBR, style = hStroke)
            if (drawRotate && isPrimary) {
                val topMid = Offset(rx + rw * 0.5f, ry)
                val knob = Offset(rx + rw * 0.5f, ry - 32f)
                drawLine(contrastHalo, topMid, knob, 3.6f)
                drawLine(accent, topMid, knob, 2.0f)
                drawCircle(contrastColor, 6.8f, knob)
                drawCircle(accent, 6.8f, knob, style = Stroke(2.2f))
                drawCircle(accent, 2.4f, knob)
            }
        }
    }

    frame.layers.asReversed().forEach { layer ->
        if (!layer.isVisible) return@forEach
        layer.shapes.forEach { sh ->
            if (sh.id in activeSet) {
                val isPrimary = sh.id == selectedId || (selectedId == null && activeSet.size == 1)
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                if (sh.kind == ShapeKind2D.LINE) {
                    val p0 = Offset(left + sh.x * scale, top + sh.y * scale)
                    val p1 = Offset(left + (sh.x + sh.width) * scale, top + (sh.y + sh.height) * scale)
                    drawLine(contrastHalo, p0, p1, strokeWidth = 3.6f, cap = StrokeCap.Round)
                    drawLine(accent, p0, p1, strokeWidth = 2.0f, cap = StrokeCap.Round)
                    drawCircle(contrastColor, 6.0f, p0)
                    drawCircle(accent, 6.0f, p0, style = Stroke(2.2f))
                    drawCircle(contrastColor, 6.0f, p1)
                    drawCircle(accent, 6.0f, p1, style = Stroke(2.2f))
                } else {
                    val sx = left + minOf(sh.x, sh.x + sh.width) * scale
                    val sy = top + minOf(sh.y, sh.y + sh.height) * scale
                    val sw = abs(sh.width) * scale
                    val shPx = abs(sh.height) * scale
                    drawCornerBoxWithHandles(
                        bx = sx,
                        by = sy,
                        bw = sw,
                        bh = shPx,
                        accent = accent,
                        isPrimary = isPrimary,
                        rotDeg = sh.rotationDeg,
                        drawRotate = showRotateHandle
                    )
                }
            }
        }
        layer.texts.forEach { tx ->
            if (tx.id in activeSet) {
                val isPrimary = tx.id == selectedId || (selectedId == null && activeSet.size == 1)
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                val measured = pathCache.elementTextLayout(tx, scale, 1f, textMeasurer)
                val txPos = Offset(left + tx.x * scale, top + tx.y * scale)
                withTransform({
                    if (tx.rotationDeg != 0f) rotate(tx.rotationDeg, pivot = txPos)
                }) {
                    val rx = txPos.x - 4f
                    val ry = txPos.y - 4f
                    val rw = measured.size.width + 8f
                    val rh = measured.size.height + 8f
                    drawRect(contrastHalo, Offset(rx, ry), Size(rw, rh), style = Stroke(3.6f))
                    drawRect(accent, Offset(rx, ry), Size(rw, rh), style = Stroke(2.0f))
                    if (isPrimary) {
                        val hStroke = Stroke(2.0f)
                        val cTL = Offset(rx, ry)
                        val cTR = Offset(rx + rw, ry)
                        val cBL = Offset(rx, ry + rh)
                        val cBR = Offset(rx + rw, ry + rh)
                        drawCircle(contrastColor, 5.2f, cTL); drawCircle(accent, 5.2f, cTL, style = hStroke)
                        drawCircle(contrastColor, 5.2f, cTR); drawCircle(accent, 5.2f, cTR, style = hStroke)
                        drawCircle(contrastColor, 5.2f, cBL); drawCircle(accent, 5.2f, cBL, style = hStroke)
                        drawCircle(contrastColor, 5.2f, cBR); drawCircle(accent, 5.2f, cBR, style = hStroke)
                    }
                }
            }
        }
        layer.images.forEach { img ->
            if (img.id in activeSet) {
                val isPrimary = img.id == selectedId || (selectedId == null && activeSet.size == 1)
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                val ix = left + img.x * scale
                val iy = top + img.y * scale
                val iw = img.width * scale
                val ih = img.height * scale
                drawCornerBoxWithHandles(
                    bx = ix,
                    by = iy,
                    bw = iw,
                    bh = ih,
                    accent = accent,
                    isPrimary = isPrimary,
                    rotDeg = img.rotationDeg,
                    drawRotate = showRotateHandle
                )
            }
        }
        layer.strokes.forEach { st ->
            if (st.id in activeSet && st.points.isNotEmpty()) {
                val isPrimary = st.id == selectedId || (selectedId == null && activeSet.size == 1)
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                val minX = st.points.minOf { it.x }
                val maxX = st.points.maxOf { it.x }
                val minY = st.points.minOf { it.y }
                val maxY = st.points.maxOf { it.y }
                val padPx = (st.width * 0.5f).coerceAtLeast(4f)
                val bx = left + (minX - padPx) * scale
                val by = top + (minY - padPx) * scale
                val bw = ((maxX - minX) + padPx * 2f) * scale
                val bh = ((maxY - minY) + padPx * 2f) * scale
                drawCornerBoxWithHandles(
                    bx = bx,
                    by = by,
                    bw = bw.coerceAtLeast(12f),
                    bh = bh.coerceAtLeast(12f),
                    accent = accent,
                    isPrimary = isPrimary,
                    rotDeg = 0f,
                    drawRotate = false
                )
            }
        }
        layer.paths.forEach { bp ->
            val pathSelected = bp.id in activeSet || (activeBezierHit?.pathId == bp.id)
            if (pathSelected && bp.nodes.isNotEmpty()) {
                val isPrimary = bp.id == selectedId || activeBezierHit?.pathId == bp.id || (selectedId == null && activeSet.size == 1)
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                val minX = bp.nodes.minOf { it.x }
                val maxX = bp.nodes.maxOf { it.x }
                val minY = bp.nodes.minOf { it.y }
                val maxY = bp.nodes.maxOf { it.y }
                drawCornerBoxWithHandles(
                    bx = left + minX * scale,
                    by = top + minY * scale,
                    bw = ((maxX - minX) * scale).coerceAtLeast(12f),
                    bh = ((maxY - minY) * scale).coerceAtLeast(12f),
                    accent = accent,
                    isPrimary = isPrimary,
                    rotDeg = 0f,
                    drawRotate = false
                )
            }
            if (pathSelected || showAllPathNodes) {
                bp.nodes.forEachIndexed { nodeIdx, n ->
                    val isActiveNode = activeBezierHit?.pathId == bp.id && activeBezierHit.nodeIndex == nodeIdx
                    val pt = Offset(left + n.x * scale, top + n.y * scale)
                    val nodeAccent = if (isActiveNode) sc.selectionPrimary else sc.selectionSecondary
                    val nodeRadius = if (isActiveNode) 7.0f else 5.0f
                    drawCircle(contrastColor, nodeRadius, pt)
                    drawCircle(nodeAccent, nodeRadius, pt, style = Stroke(if (isActiveNode) 2.6f else 1.8f))
                    if (isActiveNode) {
                        drawCircle(nodeAccent, 2.4f, pt)
                    }
                }
            }
        }
    }
}

private fun frameRequiresLayerIsolation(frame: Frame2D?): Boolean {
    if (frame == null) return false
    for (layer in frame.layers) {
        if (!layer.isVisible) continue
        if (layer.isClippingMask || layer.blendMode != BlendMode2D.NORMAL) return true
        for (st in layer.strokes) {
            if (st.isEraser && st.points.size >= 2) return true
        }
    }
    return false
}

private class Cached2DPathPool {
    private data class CachedEntry(val signature: Int, val path: Path)
    private data class TextCacheKey(
        val id: String,
        val textHash: Int,
        val fontSizeQuarterSp: Int,
        val bold: Boolean,
        val colorArgb: Long,
        val alphaByte: Int
    )
    private val map = LinkedHashMap<String, CachedEntry>(128, 0.75f, true)
    private val rulerLabels = HashMap<Int, TextLayoutResult>(64)
    private var lastRulerColor: Color = Color.Unspecified
    private val elementTextLayouts = LinkedHashMap<TextCacheKey, TextLayoutResult>(64, 0.75f, true)
    val layerPaint = Paint()
    val scratchPath = Path()
    val marqueeDashEffect: PathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
    val lassoDashEffect: PathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
    val clippedLayersScratch = ArrayList<Layer2D>(8)
    val scratchGradientColors = ArrayList<Color>(8)

    private val checkerTilePx = 32
    private val checkerMatrix = Matrix()
    private val checkerPaint: android.graphics.Paint by lazy {
        val bmp = Bitmap.createBitmap(checkerTilePx * 2, checkerTilePx * 2, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint()
        p.color = 0xFF242424.toInt()
        c.drawRect(0f, 0f, (checkerTilePx * 2).toFloat(), (checkerTilePx * 2).toFloat(), p)
        p.color = 0xFF343434.toInt()
        c.drawRect(0f, 0f, checkerTilePx.toFloat(), checkerTilePx.toFloat(), p)
        c.drawRect(checkerTilePx.toFloat(), checkerTilePx.toFloat(), (checkerTilePx * 2).toFloat(), (checkerTilePx * 2).toFloat(), p)
        val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        android.graphics.Paint().apply {
            this.shader = shader
            isFilterBitmap = false
        }
    }

    fun drawCheckerboard(scope: DrawScope, left: Float, top: Float, cw: Float, ch: Float, tileSize: Float) {
        val shader = checkerPaint.shader
        val s = (tileSize / checkerTilePx.toFloat()).coerceAtLeast(0.1f)
        checkerMatrix.reset()
        checkerMatrix.setScale(s, s)
        checkerMatrix.postTranslate(left, top)
        shader.setLocalMatrix(checkerMatrix)
        scope.drawContext.canvas.nativeCanvas.drawRect(left, top, left + cw, top + ch, checkerPaint)
    }

    fun rulerLabel(value: Int, textMeasurer: TextMeasurer, labelColor: Color): TextLayoutResult {
        if (lastRulerColor != labelColor || rulerLabels.size > 512) {
            rulerLabels.clear()
            lastRulerColor = labelColor
        }
        return rulerLabels.getOrPut(value) {
            textMeasurer.measure(
                value.toString(),
                StudioMonoTextStyle.copy(color = labelColor, fontSize = 9.sp)
            )
        }
    }

    fun elementTextLayout(
        tx: TextElement2D,
        scale: Float,
        alpha: Float,
        textMeasurer: TextMeasurer
    ): TextLayoutResult {
        val clampedSp = (tx.fontSizeSp * scale).coerceAtLeast(8f)
        val qSp = (clampedSp * 4f).roundToInt()
        val alphaByte = (alpha * 255f).roundToInt().coerceIn(0, 255)
        val key = TextCacheKey(tx.id, tx.text.hashCode() xor tx.align.ordinal, qSp, tx.bold, tx.colorArgb, alphaByte)
        elementTextLayouts[key]?.let { return it }
        if (elementTextLayouts.size >= 128) {
            elementTextLayouts.keys.firstOrNull()?.let { elementTextLayouts.remove(it) }
        }
        val composeAlign = when (tx.align) {
            TextAlign2D.LEFT -> TextAlign.Left
            TextAlign2D.CENTER -> TextAlign.Center
            TextAlign2D.RIGHT -> TextAlign.Right
        }
        return textMeasurer.measure(
            text = tx.text,
            style = TextStyle(
                color = Color(tx.colorArgb).copy(alpha = alpha),
                fontSize = clampedSp.sp,
                fontWeight = if (tx.bold) FontWeight.Bold else FontWeight.Normal,
                textAlign = composeAlign,
                lineHeight = (clampedSp * tx.lineSpacing.coerceIn(0.6f, 3f)).sp
            )
        ).also { elementTextLayouts[key] = it }
    }

    fun strokePath(stroke: Stroke2D): Path {
        val sig = stroke.points.size * 31 + stroke.points.firstOrNull().hashCode() + stroke.points.lastOrNull().hashCode()
        val existing = map[stroke.id]
        if (existing != null && existing.signature == sig) return existing.path
        val p = Path().apply {
            val first = stroke.points.first()
            moveTo(first.x, first.y)
            for (i in 1 until stroke.points.size) {
                val pt = stroke.points[i]
                lineTo(pt.x, pt.y)
            }
        }
        if (map.size > 256) map.remove(map.keys.first())
        map[stroke.id] = CachedEntry(sig, p)
        return p
    }

    fun bezierPath(bp: BezierPath2D): Path {
        val sig = bp.nodes.hashCode() * 37 + bp.nodeType.ordinal * 7 + (if (bp.closed) 1 else 0)
        val key = "bp_${bp.id}"
        val existing = map[key]
        if (existing != null && existing.signature == sig) return existing.path
        val p = Path().apply {
            val nodes = bp.nodes
            val first = nodes.first()
            moveTo(first.x, first.y)
            if (bp.nodeType == BezierNodeType.SMOOTH && nodes.size >= 3) {
                for (i in 1 until nodes.size - 1) {
                    val c = nodes[i]
                    val next = nodes[i + 1]
                    quadraticTo(c.x, c.y, (c.x + next.x) * 0.5f, (c.y + next.y) * 0.5f)
                }
                lineTo(nodes.last().x, nodes.last().y)
            } else {
                for (i in 1 until nodes.size) {
                    val pt = nodes[i]
                    lineTo(pt.x, pt.y)
                }
            }
            if (bp.closed && nodes.size >= 3) close()
        }
        if (map.size > 256) map.remove(map.keys.first())
        map[key] = CachedEntry(sig, p)
        return p
    }
}

private fun toComposeBlendMode(mode: BlendMode2D): BlendMode = when (mode) {
    BlendMode2D.NORMAL -> BlendMode.SrcOver
    BlendMode2D.MULTIPLY -> BlendMode.Multiply
    BlendMode2D.SCREEN -> BlendMode.Screen
    BlendMode2D.OVERLAY -> BlendMode.Overlay
    BlendMode2D.DARKEN -> BlendMode.Darken
    BlendMode2D.LIGHTEN -> BlendMode.Lighten
}

private fun DrawScope.draw2DFrame(
    frame: Frame2D,
    left: Float,
    top: Float,
    artboardWidth: Float,
    artboardHeight: Float,
    scale: Float,
    globalAlpha: Float,
    selectedId: String?,
    textMeasurer: TextMeasurer,
    pathCache: Cached2DPathPool,
    imageCache: LruCache<String, ImageBitmap>
) {
    val layers = frame.layers.asReversed()
    val bounds = Rect(left, top, left + artboardWidth, top + artboardHeight)
    var i = 0
    while (i < layers.size) {
        val base = layers[i]
        if (!base.isVisible) {
            i++
            continue
        }
        val clipped = pathCache.clippedLayersScratch
        clipped.clear()
        var j = i + 1
        while (j < layers.size && layers[j].isClippingMask) {
            if (layers[j].isVisible) clipped += layers[j]
            j++
        }

        if (clipped.isEmpty()) {
            val useBlend = base.blendMode != BlendMode2D.NORMAL
            if (useBlend) {
                pathCache.layerPaint.alpha = 1f
                pathCache.layerPaint.blendMode = toComposeBlendMode(base.blendMode)
                drawContext.canvas.saveLayer(bounds, pathCache.layerPaint)
                try {
                    draw2DSingleLayer(base, left, top, scale, globalAlpha, textMeasurer, pathCache, imageCache)
                } finally {
                    drawContext.canvas.restore()
                    pathCache.layerPaint.blendMode = BlendMode.SrcOver
                }
            } else {
                draw2DSingleLayer(base, left, top, scale, globalAlpha, textMeasurer, pathCache, imageCache)
            }
        } else {
            // Composite base layer and consecutive clipping-masked layers
            pathCache.layerPaint.alpha = 1f
            pathCache.layerPaint.blendMode = toComposeBlendMode(base.blendMode)
            drawContext.canvas.saveLayer(bounds, pathCache.layerPaint)
            try {
                draw2DSingleLayer(base, left, top, scale, globalAlpha, textMeasurer, pathCache, imageCache)
                clipped.forEach { maskLayer ->
                    pathCache.layerPaint.alpha = 1f
                    pathCache.layerPaint.blendMode = BlendMode.SrcAtop
                    drawContext.canvas.saveLayer(bounds, pathCache.layerPaint)
                    try {
                        draw2DSingleLayer(maskLayer, left, top, scale, globalAlpha, textMeasurer, pathCache, imageCache)
                    } finally {
                        drawContext.canvas.restore()
                    }
                }
            } finally {
                drawContext.canvas.restore()
                pathCache.layerPaint.blendMode = BlendMode.SrcOver
            }
        }
        i = j
    }
}

private fun DrawScope.draw2DSingleLayer(
    layer: Layer2D,
    left: Float,
    top: Float,
    scale: Float,
    globalAlpha: Float,
    textMeasurer: TextMeasurer,
    pathCache: Cached2DPathPool,
    imageCache: LruCache<String, ImageBitmap>
) {
    val a = (layer.opacity * globalAlpha).coerceIn(0f, 1f)

    layer.images.forEach { img ->
        val bmp = imageCache.get(img.filePath)
        val ix = left + img.x * scale
        val iy = top + img.y * scale
        val iw = (img.width * scale).roundToInt().coerceAtLeast(1)
        val ih = (img.height * scale).roundToInt().coerceAtLeast(1)
        val imgAlpha = (img.opacity * a).coerceIn(0f, 1f)
        if (bmp != null) {
            withTransform({
                if (img.rotationDeg != 0f) {
                    rotate(img.rotationDeg, pivot = Offset(ix + iw * 0.5f, iy + ih * 0.5f))
                }
            }) {
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset(ix.roundToInt(), iy.roundToInt()),
                    dstSize = IntSize(iw, ih),
                    alpha = imgAlpha
                )
            }
        }
    }

    layer.shapes.forEach { sh ->
        val rawSx = left + minOf(sh.x, sh.x + sh.width) * scale
        val rawSy = top + minOf(sh.y, sh.y + sh.height) * scale
        val sw = abs(sh.width) * scale
        val shPx = abs(sh.height) * scale
        val cx = rawSx + sw * 0.5f
        val cy = rawSy + shPx * 0.5f
        val effAlpha = (sh.opacity * a).coerceIn(0f, 1f)
        val fillCol = Color(sh.fillArgb).copy(alpha = (Color(sh.fillArgb).alpha * effAlpha).coerceIn(0f, 1f))
        val strokeCol = Color(sh.strokeArgb).copy(alpha = (Color(sh.strokeArgb).alpha * effAlpha).coerceIn(0f, 1f))
        val brush = if (sh.useGradient) {
            val rawStops = sh.effectiveGradientStops()
            val stopColors = pathCache.scratchGradientColors
            stopColors.clear()
            for (stopIdx in rawStops.indices) {
                val baseC = Color(rawStops[stopIdx])
                stopColors.add(baseC.copy(alpha = (baseC.alpha * effAlpha).coerceIn(0f, 1f)))
            }
            if (sh.gradientType == GradientType2D.RADIAL) {
                Brush.radialGradient(stopColors, center = Offset(cx, cy), radius = (maxOf(sw, shPx) * 0.5f).coerceAtLeast(1f))
            } else {
                val rad = Math.toRadians(sh.gradientAngleDeg.toDouble())
                val dx = (cos(rad) * sw * 0.5).toFloat()
                val dy = (sin(rad) * shPx * 0.5).toFloat()
                Brush.linearGradient(stopColors, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy))
            }
        } else null

        withTransform({
            if (sh.rotationDeg != 0f && sh.kind != ShapeKind2D.LINE) {
                rotate(sh.rotationDeg, pivot = Offset(cx, cy))
            }
        }) {
            when (sh.kind) {
                ShapeKind2D.RECTANGLE -> {
                    if (brush != null) {
                        drawRoundRect(brush, Offset(rawSx, rawSy), Size(sw, shPx), CornerRadius(sh.cornerRadius * scale))
                    } else if (sh.fillArgb != 0L) {
                        drawRoundRect(fillCol, Offset(rawSx, rawSy), Size(sw, shPx), CornerRadius(sh.cornerRadius * scale))
                    }
                    if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) {
                        drawRoundRect(strokeCol, Offset(rawSx, rawSy), Size(sw, shPx), CornerRadius(sh.cornerRadius * scale), Stroke(sh.strokeWidth * scale))
                    }
                }
                ShapeKind2D.ELLIPSE -> {
                    if (brush != null) drawOval(brush, Offset(rawSx, rawSy), Size(sw, shPx))
                    else if (sh.fillArgb != 0L) drawOval(fillCol, Offset(rawSx, rawSy), Size(sw, shPx))
                    if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) drawOval(strokeCol, Offset(rawSx, rawSy), Size(sw, shPx), style = Stroke(sh.strokeWidth * scale))
                }
                ShapeKind2D.TRIANGLE -> {
                    val path = pathCache.scratchPath.apply {
                        rewind()
                        moveTo(rawSx + sw / 2f, rawSy)
                        lineTo(rawSx + sw, rawSy + shPx)
                        lineTo(rawSx, rawSy + shPx)
                        close()
                    }
                    if (brush != null) drawPath(path, brush) else if (sh.fillArgb != 0L) drawPath(path, fillCol)
                    if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) drawPath(path, strokeCol, style = Stroke(sh.strokeWidth * scale))
                }
                ShapeKind2D.POLYGON -> {
                    val path = pathCache.scratchPath.apply {
                        rewind()
                        val rx = sw / 2f; val ry = shPx / 2f
                        val sides = sh.sides.coerceIn(3, 12)
                        for (idx in 0 until sides) {
                            val ang = (2.0 * Math.PI * idx / sides - Math.PI / 2.0).toFloat()
                            val px = cx + rx * cos(ang)
                            val py = cy + ry * sin(ang)
                            if (idx == 0) moveTo(px, py) else lineTo(px, py)
                        }
                        close()
                    }
                    if (brush != null) drawPath(path, brush) else if (sh.fillArgb != 0L) drawPath(path, fillCol)
                    if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) drawPath(path, strokeCol, style = Stroke(sh.strokeWidth * scale))
                }
                ShapeKind2D.STAR -> {
                    val path = pathCache.scratchPath.apply {
                        rewind()
                        val rx = sw / 2f; val ry = shPx / 2f
                        val pts = sh.sides.coerceIn(3, 12)
                        val total = pts * 2
                        val inner = sh.innerRadiusRatio.coerceIn(0.15f, 0.85f)
                        for (idx in 0 until total) {
                            val rScale = if (idx % 2 == 0) 1f else inner
                            val ang = (2.0 * Math.PI * idx / total - Math.PI / 2.0).toFloat()
                            val px = cx + rx * rScale * cos(ang)
                            val py = cy + ry * rScale * sin(ang)
                            if (idx == 0) moveTo(px, py) else lineTo(px, py)
                        }
                        close()
                    }
                    if (brush != null) drawPath(path, brush) else if (sh.fillArgb != 0L) drawPath(path, fillCol)
                    if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) drawPath(path, strokeCol, style = Stroke(sh.strokeWidth * scale))
                }
                ShapeKind2D.LINE -> {
                    val lineCol = if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) strokeCol else fillCol
                    drawLine(lineCol, Offset(left + sh.x * scale, top + sh.y * scale), Offset(left + (sh.x + sh.width) * scale, top + (sh.y + sh.height) * scale), (sh.strokeWidth.coerceAtLeast(3f)) * scale)
                }
                ShapeKind2D.ARROW -> {
                    val arrowCol = if (sh.fillArgb != 0L) fillCol else strokeCol
                    val midY = rawSy + shPx / 2f
                    drawLine(arrowCol, Offset(rawSx, midY), Offset(rawSx + sw * 0.85f, midY), (sh.strokeWidth.coerceAtLeast(4f)) * scale)
                    val head = pathCache.scratchPath.apply {
                        rewind()
                        moveTo(rawSx + sw, midY)
                        lineTo(rawSx + sw * 0.72f, rawSy)
                        lineTo(rawSx + sw * 0.72f, rawSy + shPx)
                        close()
                    }
                    drawPath(head, arrowCol)
                }
            }
        }
    }

    if (layer.strokes.isNotEmpty() || layer.paths.isNotEmpty()) {
        withTransform({
            translate(left, top)
            scale(scale, scale, Offset.Zero)
        }) {
            layer.strokes.forEach { st ->
                if (st.points.size >= 2) {
                    val col = if (st.isEraser) Color.Black else Color(st.colorArgb).copy(alpha = (st.opacity * a).coerceIn(0f, 1f))
                    drawPath(
                        path = pathCache.strokePath(st),
                        color = col,
                        style = Stroke(width = st.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        blendMode = if (st.isEraser) BlendMode.Clear else BlendMode.SrcOver
                    )
                }
            }
            layer.paths.forEach { bp ->
                if (bp.nodes.isNotEmpty()) {
                    val p = pathCache.bezierPath(bp)
                    bp.fillArgb?.let { f ->
                        drawPath(path = p, color = Color(f).copy(alpha = (Color(f).alpha * a).coerceIn(0f, 1f)))
                    }
                    drawPath(
                        path = p,
                        color = Color(bp.strokeArgb).copy(alpha = a),
                        style = Stroke(bp.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }
    }

    layer.texts.forEach { tx ->
        val measured = pathCache.elementTextLayout(tx, scale, a, textMeasurer)
        val txPos = Offset(left + tx.x * scale, top + tx.y * scale)
        withTransform({
            if (tx.rotationDeg != 0f) {
                rotate(tx.rotationDeg, pivot = txPos)
            }
        }) {
            drawText(measured, topLeft = txPos)
        }
    }
}

private fun decodeStudioImage2D(file: File, maxDimPx: Int): ImageBitmap? {
    if (!file.exists()) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxDimPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp: android.graphics.Bitmap? = null
        try {
            bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            bmp.asImageBitmap()
        } catch (t: Throwable) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }.getOrNull()
}
