package com.heaven.editor.studio.android.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*

@Composable
internal fun LeftTexturePaintStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val paint = ui3D.paintSettings
    var selectedGenPattern by remember { mutableStateOf(ProceduralPatternType.PERLIN_FBM) }
    var genRes by remember { mutableStateOf(512) }
    var genScale by remember { mutableStateOf(6f) }
    var genDetail by remember { mutableStateOf(4) }
    var genSeamless by remember { mutableStateOf(true) }

    val activeTex = remember(scene.textures, paint.activeTextureId, ui3D.selectedTextureId) {
        val tid = paint.activeTextureId ?: ui3D.selectedTextureId
        scene.textures.firstOrNull { it.id == tid } ?: scene.textures.firstOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_texture_paint_studio"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Mode & Layout Quick Toggles
        StudioOnOffToggle(
            label = "3D Texture Paint",
            checked = ui3D.mode == Mode3D.TEXTURE_PAINT,
            onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.TEXTURE_PAINT else Mode3D.OBJECT) },
            testTag = "toggle_3d_paint_mode_btn"
        )
        val splitActive = paint.texturePaintLayoutSplit || ui3D.texture2DEditorOpen
        StudioOnOffToggle(
            label = "2D Texture Split View",
            checked = splitActive,
            onCheckedChange = { on ->
                if (!on) {
                    viewModel.updatePaintSettings { it.copy(texturePaintLayoutSplit = false) }
                    viewModel.setTexture2DEditorOpen(false)
                } else {
                    viewModel.updatePaintSettings { it.copy(texturePaintLayoutSplit = true) }
                }
            },
            testTag = "toggle_2d_paint_split_btn"
        )

        // Paint Stroke Undo / Redo + Hit Telemetry
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { viewModel.undoPaintStroke() },
                enabled = ui3D.paintStrokeCanUndo,
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 36.dp).testTag("paint_undo_btn"),
                shape = CircleShape
            ) {
                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo Paint", modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Undo", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
                onClick = { viewModel.redoPaintStroke() },
                enabled = ui3D.paintStrokeCanRedo,
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 36.dp).testTag("paint_redo_btn"),
                shape = CircleShape
            ) {
                Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo Paint", modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Redo", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (ui3D.lastPaintHitInfo != null) {
            Text("Last Hit: ${ui3D.lastPaintHitInfo}", style = MaterialTheme.typography.labelSmall, color = sc.info)
        }

        // Active Texture Asset Selector + Blank / Procedural Creation
        StudioSectionLabel("TEXTURES (${scene.textures.size})")
        if (scene.textures.isNotEmpty()) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                scene.textures.forEach { tex ->
                    StudioSegmentedTab(
                        label = "${tex.name} (${tex.width})",
                        selected = tex.id == activeTex?.id,
                        onClick = { viewModel.selectActiveTexture(tex.id) },
                        modifier = Modifier.testTag("select_tex_${tex.id}")
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OpStepButton("+ Blank 512", "tex_new_blank_512") {
                viewModel.createBlankTextureAsset("Paint_${scene.textures.size + 1}", genRes, genRes, 0xFFE2E8F0, paint.targetChannel, true)
            }
            if (activeTex != null) {
                OpStepButton("Normal (Sobel)", "tex_gen_normal_sobel") {
                    viewModel.generateNormalFromTextureAsset(activeTex.id)
                }
            }
        }

        // 13 Paint Brush Tools
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("PAINT BRUSH TOOLS (13)")
        PaintBrushTool.entries.chunked(3).forEach { rowTools ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                rowTools.forEach { tool ->
                    StudioSegmentedTab(
                        label = tool.label,
                        selected = paint.activeTool == tool,
                        onClick = { viewModel.updatePaintSettings { it.copy(activeTool = tool) } },
                        modifier = Modifier.weight(1f).testTag("brush_tool_${tool.name.lowercase()}")
                    )
                }
            }
        }

        StudioSectionLabel("BRUSH COLOR & SETTINGS")
        ColorSwatchStrip(paint.colorArgb, "paint_color") { argb ->
            viewModel.updatePaintSettings { it.copy(colorArgb = argb) }
        }
        PbrSliderRow("Size (px)", paint.sizePx, 2f..120f, "paint_size_slider", { v ->
            viewModel.updatePaintSettings { it.copy(sizePx = v) }
        })
        PbrSliderRow("Opacity", paint.opacity, 0.05f..1f, "paint_opacity_slider", { v ->
            viewModel.updatePaintSettings { it.copy(opacity = v) }
        })
        PbrSliderRow("Flow", paint.flow, 0.05f..1f, "paint_flow_slider", { v ->
            viewModel.updatePaintSettings { it.copy(flow = v) }
        })
        PbrSliderRow("Hardness", paint.hardness, 0f..1f, "paint_hardness_slider", { v ->
            viewModel.updatePaintSettings { it.copy(hardness = v) }
        })

        // Symmetry, Isolation & Seam Bleed
        StudioSectionLabel("SYMMETRY & MASKING")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Sym X", paint.symmetryX, { viewModel.updatePaintSettings { it.copy(symmetryX = !it.symmetryX) } }, Modifier.weight(1f).testTag("paint_sym_x"))
            StudioSegmentedTab("Sym Y", paint.symmetryY, { viewModel.updatePaintSettings { it.copy(symmetryY = !it.symmetryY) } }, Modifier.weight(1f))
            StudioSegmentedTab("Sym Z", paint.symmetryZ, { viewModel.updatePaintSettings { it.copy(symmetryZ = !it.symmetryZ) } }, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("UV Island", paint.isolateActiveUvIsland, { viewModel.updatePaintSettings { it.copy(isolateActiveUvIsland = !it.isolateActiveUvIsland) } }, Modifier.weight(1f))
            StudioSegmentedTab("Mask Faces", paint.maskToSelectedFaces, { viewModel.updatePaintSettings { it.copy(maskToSelectedFaces = !it.maskToSelectedFaces) } }, Modifier.weight(1f))
        }

        // Procedural Texture Generators (13 seamless patterns)
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("PROCEDURAL GENERATORS (13)")
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(128, 256, 512, 1024).forEach { r ->
                StudioSegmentedTab("${r}px", genRes == r, { genRes = r })
            }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ProceduralPatternType.entries.forEach { pt ->
                StudioSegmentedTab(
                    label = pt.label,
                    selected = selectedGenPattern == pt,
                    onClick = { selectedGenPattern = pt },
                    modifier = Modifier.testTag("proc_pat_${pt.name.lowercase()}")
                )
            }
        }
        PbrSliderRow("Scale", genScale, 1f..20f, "proc_scale_slider", { genScale = it })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Seamless Tileable", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Switch(checked = genSeamless, onCheckedChange = { genSeamless = it })
        }
        StudioPrimaryButton(
            label = "Generate ${selectedGenPattern.label}",
            onClick = {
                viewModel.generateProceduralTextureAsset(
                    name = selectedGenPattern.label,
                    width = genRes,
                    height = genRes,
                    channelHint = paint.targetChannel,
                    recipe = ProceduralTextureRecipe(
                        patternType = selectedGenPattern,
                        scale = genScale,
                        detailOctaves = genDetail,
                        seamless = genSeamless
                    ),
                    assignToActiveMaterial = true
                )
            },
            testTag = "gen_procedural_tex_btn",
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun LeftTextureBakeStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val bake = ui3D.bakeSettings
    val activeMesh = scene.objects.firstOrNull { it.id in ui3D.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_texture_bake_studio"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("TARGET MESH")
        Text(activeMesh?.name ?: "Select a Mesh object", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)

        StudioSectionLabel("BAKE MAPS")
        BakeTargetChannel.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { ch ->
                    val sel = ch in bake.selectedChannels
                    StudioSegmentedTab(
                        label = ch.label,
                        selected = sel,
                        onClick = {
                            viewModel.updateBakeSettings { s ->
                                val next = if (ch in s.selectedChannels) s.selectedChannels - ch else s.selectedChannels + ch
                                s.copy(selectedChannels = next)
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("bake_ch_${ch.name.lowercase()}")
                    )
                }
            }
        }

        StudioSectionLabel("RESOLUTION & DILATION")
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(128, 256, 512, 1024, 2048).forEach { res ->
                StudioSegmentedTab("${res}px", bake.resolution == res, {
                    viewModel.updateBakeSettings { it.copy(resolution = res) }
                }, Modifier.testTag("bake_res_$res"))
            }
        }
        PbrSliderRow("Dilation Margin (px)", bake.dilationMarginPx.toFloat(), 0f..24f, "bake_dilation_slider", { v ->
            viewModel.updateBakeSettings { it.copy(dilationMarginPx = v.toInt()) }
        })
        PbrSliderRow("Ray Samples", bake.samples.toFloat(), 1f..24f, "bake_samples_slider", { v ->
            viewModel.updateBakeSettings { it.copy(samples = v.toInt()) }
        })

        StudioSectionLabel("NORMAL SPACE & ORM PACK")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NormalBakeSpace.entries.forEach { ns ->
                StudioSegmentedTab(ns.label, bake.normalSpace == ns, {
                    viewModel.updateBakeSettings { it.copy(normalSpace = ns) }
                }, Modifier.weight(1f))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Pack Game-Ready ORM Map", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
            Switch(checked = bake.packOrmTexture, onCheckedChange = { pk ->
                viewModel.updateBakeSettings { it.copy(packOrmTexture = pk) }
            })
        }

        // High-to-Low Poly Source Selector
        val otherMeshes = scene.objects.filter { it.kind == ObjectKind3D.MESH && it.id != activeMesh?.id }
        if (otherMeshes.isNotEmpty()) {
            StudioSectionLabel("HIGH-POLY CAGE SOURCE (OPTIONAL)")
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Self Only", bake.highPolySourceObjectId == null, {
                    viewModel.updateBakeSettings { it.copy(highPolySourceObjectId = null) }
                })
                otherMeshes.forEach { hm ->
                    StudioSegmentedTab(hm.name, bake.highPolySourceObjectId == hm.id, {
                        viewModel.updateBakeSettings { it.copy(highPolySourceObjectId = hm.id) }
                    })
                }
            }
        }

        if (ui3D.bakeJobActive) {
            LinearProgressIndicator(progress = { ui3D.bakeJobProgress }, modifier = Modifier.fillMaxWidth())
            Text(ui3D.bakeJobMessage, style = MaterialTheme.typography.labelSmall, color = sc.info)
            OutlinedButton(onClick = { viewModel.cancelTextureBakeJob() }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                Text("Cancel Bake")
            }
        } else {
            StudioPrimaryButton(
                label = "Bake Selected Maps (${bake.resolution}px)",
                onClick = { viewModel.startTextureBakeJob() },
                testTag = "start_texture_bake_btn",
                modifier = Modifier.fillMaxWidth()
            )
        }

        ui3D.lastBakeReport?.let { report ->
            Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                Text(report, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary, modifier = Modifier.padding(8.dp))
            }
        }
    }
}

@Composable
internal fun Texture2DPaintPane(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val activeTex = remember(scene.textures, ui3D.paintSettings.activeTextureId, ui3D.selectedTextureId) {
        val tid = ui3D.paintSettings.activeTextureId ?: ui3D.selectedTextureId
        scene.textures.firstOrNull { it.id == tid } ?: scene.textures.firstOrNull()
    }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var lastUv by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    Column(
        modifier = modifier
            .background(sc.panelBg)
            .padding(6.dp)
            .testTag("texture_2d_paint_pane"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Top 2D Texture Bar
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(activeTex?.let { "${it.name} (${it.width}×${it.height})" } ?: "2D Texture Editor", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (activeTex != null) {
                    OpStepButton("Flip H", "tex2d_flip_h") { viewModel.flipTextureAsset(activeTex.id, true) }
                    OpStepButton("Rot 90", "tex2d_rot_90") { viewModel.rotateTextureAsset90(activeTex.id, true) }
                    OpStepButton("Invert", "tex2d_invert") { viewModel.invertTextureColors(activeTex.id) }
                    OpStepButton("Blur", "tex2d_blur") { viewModel.blurTextureAsset(activeTex.id) }
                    OpStepButton("Sharpen", "tex2d_sharpen") { viewModel.sharpenTextureAsset(activeTex.id) }
                }
                IconButton(
                    onClick = {
                        viewModel.setTexture2DEditorOpen(false)
                        viewModel.updatePaintSettings { it.copy(texturePaintLayoutSplit = false) }
                    },
                    modifier = Modifier.size(28.dp).clip(CircleShape)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close 2D Texture Pane", modifier = Modifier.size(16.dp), tint = sc.textPrimary)
                }
            }
        }

        // Interactive 2D Painting Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(sc.viewportBg)
                .border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (activeTex == null) {
                StudioPrimaryButton(label = "+ Create 512px Texture", onClick = { viewModel.createBlankTextureAsset("Canvas_Tex", 512, 512) })
            } else {
                val bmp = remember(activeTex.id, activeTex.revision, ui3D.materialRevision) {
                    Bitmap.createBitmap(activeTex.flattenedArgb, activeTex.width, activeTex.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Image(
                    bitmap = bmp,
                    contentDescription = "2D Texture Paint Canvas",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .aspectRatio(activeTex.width.toFloat() / activeTex.height.coerceAtLeast(1).toFloat())
                        .fillMaxSize()
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(activeTex.id) {
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val u = (pos.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val v = 1f - (pos.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    lastUv = u to v
                                    viewModel.paintTexture2DStroke(u, v, u, v)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val u = (change.position.x / canvasSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val v = 1f - (change.position.y / canvasSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val prev = lastUv ?: (u to v)
                                    lastUv = u to v
                                    viewModel.paintTexture2DStroke(prev.first, prev.second, u, v)
                                },
                                onDragEnd = { lastUv = null }
                            )
                        }
                        .testTag("tex2d_paint_canvas")
                )
            }
        }

        // Layer Stack Strip
        if (activeTex != null) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                OpStepButton("+ Layer", "tex2d_add_layer") { viewModel.addTextureLayer(activeTex.id) }
                activeTex.layers.forEach { layer ->
                    val isAct = layer.id == activeTex.activeLayerId
                    Surface(
                        color = if (isAct) sc.activeFill else sc.cardBg,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, if (isAct) sc.activeFill else sc.hairlineBorder),
                        modifier = Modifier.clip(CircleShape).clickable { viewModel.selectTextureLayer(activeTex.id, layer.id) }
                    ) {
                        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(layer.name, style = MaterialTheme.typography.labelSmall, color = if (isAct) sc.onActiveFill else sc.textPrimary)
                            Icon(
                                if (layer.isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                contentDescription = "Toggle Layer Visibility",
                                tint = if (isAct) sc.onActiveFill else sc.textSecondary,
                                modifier = Modifier.size(14.dp).clip(CircleShape).clickable {
                                    viewModel.updateTextureLayer(activeTex.id, layer.id) { it.copy(isVisible = !it.isVisible) }
                                }
                            )
                            if (activeTex.layers.size > 1) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Delete Texture Layer",
                                    tint = sc.danger,
                                    modifier = Modifier.size(14.dp).clip(CircleShape).clickable { viewModel.deleteTextureLayer(activeTex.id, layer.id) }
                                )
                            }
                        }
                    }
                }
                if (activeTex.layers.size > 1) {
                    OpStepButton("Flatten", "tex2d_flatten") { viewModel.flattenTextureLayers(activeTex.id) }
                }
            }
        }
    }
}
