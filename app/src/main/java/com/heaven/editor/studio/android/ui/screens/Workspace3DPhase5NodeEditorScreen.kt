package com.heaven.editor.studio.android.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import kotlin.math.roundToInt

@Composable
internal fun ShaderNodeEditorOverlay(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    val activeMat = remember(scene.materials, ui3D.activeNodeGraphMaterialId) {
        viewModel.resolvePhase5ActiveMaterial(scene)
    } ?: return
    val graph = activeMat.shaderGraph ?: ShaderNodeEngine.createDefaultPrincipledGraph(activeMat)
    val texturesById = remember(scene.textures) { scene.textures.associateBy { it.id } }

    var searchQuery by remember { mutableStateOf("") }
    var pendingOutput by remember { mutableStateOf<Pair<String, String>?>(null) } // (nodeId, socketName)
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var zoomScale by remember { mutableStateOf(1f) }

    val filteredNodeTypes = remember(searchQuery) { ShaderNodeEngine.searchNodeTypes(searchQuery) }
    val selectedNode = remember(graph.nodes, ui3D.selectedNodeIds) {
        graph.nodes.firstOrNull { it.id in ui3D.selectedNodeIds }
    }
    val previewBitmap = remember(activeMat, ui3D.materialRevision) {
        val px = ShaderNodeEngine.renderMaterialPreviewSphere(activeMat, texturesById, 48)
        Bitmap.createBitmap(px, 48, 48, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    BackHandler { viewModel.closeShaderNodeEditor() }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.backdrop.copy(alpha = 0.97f))
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.ime))
            .testTag("shader_node_editor_overlay"),
        color = sc.backdrop
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Action Bar
            Surface(color = sc.panelElevated, border = BorderStroke(1.dp, sc.hairlineBorder)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Image(
                        bitmap = previewBitmap,
                        contentDescription = "Live Shader Graph Material Preview",
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, sc.hairlineBorder, RoundedCornerShape(6.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Shader Graph: ${activeMat.name}", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary, maxLines = 1)
                        Text("${graph.nodes.size} nodes • ${graph.links.size} links", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StudioSegmentedTab(
                            label = if (activeMat.useShaderGraph) "Graph ON" else "Graph OFF",
                            selected = activeMat.useShaderGraph,
                            onClick = { viewModel.toggleUseShaderGraph(activeMat.id, !activeMat.useShaderGraph) },
                            modifier = Modifier.testTag("node_editor_toggle_use")
                        )
                        OpStepButton("Compile PBR", "node_editor_compile_btn") { viewModel.compileShaderGraphToMaterialTextures(activeMat.id, 256) }
                        OpStepButton("Layout", "node_editor_layout_btn") { viewModel.autoArrangeShaderNodes() }
                        OpStepButton("Group", "node_editor_group_btn") { viewModel.groupSelectedShaderNodes() }
                        OpStepButton("Dup", "node_editor_dup_btn") { viewModel.duplicateSelectedShaderNodes() }
                        OpStepButton("Del", "node_editor_del_btn") { viewModel.deleteSelectedShaderNodes() }
                        StudioPrimaryButton(
                            label = "Done",
                            onClick = { viewModel.closeShaderNodeEditor() },
                            testTag = "node_editor_close_btn"
                        )
                    }
                }
            }

            // Main 3-column Body: Node Palette | Interactive Graph Canvas | Node Inspector
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left Palette (all 25 ShaderNodeType entries searchable)
                Surface(
                    color = sc.panelBg,
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.width(172.dp).fillMaxHeight()
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search nodes (25)…", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelSmall.copy(color = sc.textPrimary),
                            modifier = Modifier.fillMaxWidth().testTag("node_palette_search")
                        )
                        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            filteredNodeTypes.forEach { nType ->
                                Surface(
                                    color = sc.cardBg,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, sc.hairlineBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CircleShape)
                                        .clickable {
                                            viewModel.addShaderNode(nType, x = (240f - panOffset.x) / zoomScale, y = (160f - panOffset.y) / zoomScale)
                                        }
                                        .testTag("add_node_${nType.name.lowercase()}")
                                ) {
                                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(nType.label, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text(nType.category.take(3), style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }

                // Center Interactive Node Graph Canvas
                val canvasGridCol = sc.hairlineBorder.copy(alpha = 0.45f)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(sc.viewportBg)
                        .clipToBounds()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                panOffset += pan
                                zoomScale = (zoomScale * zoom).coerceIn(0.45f, 1.8f)
                            }
                        }
                        .testTag("shader_node_canvas")
                ) {
                    // Grid & Bezier Links Layer
                    val nodeMap = remember(graph.nodes) { graph.nodes.associateBy { it.id } }
                    val linkPath = remember { Path() }
                    val linkStroke = remember { Stroke(width = 3f) }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val step = 40f * zoomScale
                        if (step >= 10f) {
                            var gx = (panOffset.x % step + step) % step
                            while (gx < size.width) {
                                drawLine(canvasGridCol, Offset(gx, 0f), Offset(gx, size.height), 1f)
                                gx += step
                            }
                            var gy = (panOffset.y % step + step) % step
                            while (gy < size.height) {
                                drawLine(canvasGridCol, Offset(0f, gy), Offset(size.width, gy), 1f)
                                gy += step
                            }
                        }

                        graph.links.forEach { link ->
                            val fromN = nodeMap[link.fromNodeId] ?: return@forEach
                            val toN = nodeMap[link.toNodeId] ?: return@forEach
                            val sigFrom = ShaderNodeEngine.signatureFor(fromN.type)
                            val sigTo = ShaderNodeEngine.signatureFor(toN.type)
                            val outIdx = sigFrom.outputs.indexOfFirst { it.name == link.fromSocket }.coerceAtLeast(0)
                            val inIdx = sigTo.inputs.indexOfFirst { it.name == link.toSocket }.coerceAtLeast(0)
                            val sockType = sigFrom.outputs.getOrNull(outIdx)?.dataType ?: ShaderNodeEngine.SocketDataType.FLOAT

                            val p0 = Offset(
                                (fromN.x + 156f) * zoomScale + panOffset.x,
                                (fromN.y + 38f + outIdx * 22f) * zoomScale + panOffset.y
                            )
                            val p1 = Offset(
                                toN.x * zoomScale + panOffset.x,
                                (toN.y + 38f + sigTo.outputs.size * 22f + inIdx * 22f) * zoomScale + panOffset.y
                            )
                            val dx = ((p1.x - p0.x).let { if (it < 40f) 60f else it * 0.45f })
                            linkPath.rewind()
                            linkPath.moveTo(p0.x, p0.y)
                            linkPath.cubicTo(p0.x + dx, p0.y, p1.x - dx, p1.y, p1.x, p1.y)
                            drawPath(linkPath, color = socketColor(sockType), style = linkStroke)
                        }
                    }

                    // Draggable ShaderNode Cards
                    graph.nodes.forEach { node ->
                        val sig = ShaderNodeEngine.signatureFor(node.type)
                        val isSel = node.id in ui3D.selectedNodeIds
                        val sx = (node.x * zoomScale + panOffset.x).roundToInt()
                        val sy = (node.y * zoomScale + panOffset.y).roundToInt()
                        var dragX by remember(node.id, node.x) { mutableStateOf(node.x) }
                        var dragY by remember(node.id, node.y) { mutableStateOf(node.y) }

                        Surface(
                            color = sc.panelElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(if (isSel) 2.dp else 1.dp, if (isSel) sc.selectionPrimary else sc.hairlineBorder),
                            modifier = Modifier
                                .offset { IntOffset(sx, sy) }
                                .width(156.dp)
                                .pointerInput(node.id, zoomScale) {
                                    detectDragGestures(
                                        onDragStart = { viewModel.selectShaderNode(node.id) },
                                        onDrag = { change, drag ->
                                            change.consume()
                                            dragX += drag.x / zoomScale
                                            dragY += drag.y / zoomScale
                                            viewModel.moveShaderNode(node.id, dragX, dragY, isContinuous = true)
                                        },
                                        onDragEnd = { viewModel.finishInteractiveEdit3D() }
                                    )
                                }
                                .clickable { viewModel.selectShaderNode(node.id) }
                                .testTag("shader_node_${node.id}")
                        ) {
                            Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text(node.title, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (node.groupId != null) {
                                        Text("GRP", style = MaterialTheme.typography.labelSmall, color = sc.info)
                                    }
                                }
                                // Output Sockets
                                sig.outputs.forEach { outSpec ->
                                    val isPending = pendingOutput?.first == node.id && pendingOutput?.second == outSpec.name
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .background(if (isPending) sc.activeFill.copy(alpha = 0.2f) else Color.Transparent)
                                            .clickable {
                                                pendingOutput = if (isPending) null else (node.id to outSpec.name)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(outSpec.name, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                        Spacer(Modifier.width(5.dp))
                                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(socketColor(outSpec.dataType)))
                                    }
                                }
                                // Input Sockets
                                sig.inputs.forEach { inSpec ->
                                    val linked = graph.links.firstOrNull { it.toNodeId == node.id && it.toSocket == inSpec.name }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .clickable {
                                                val p = pendingOutput
                                                if (p != null && p.first != node.id) {
                                                    viewModel.connectShaderSockets(p.first, p.second, node.id, inSpec.name)
                                                    pendingOutput = null
                                                } else if (linked != null) {
                                                    viewModel.disconnectShaderInput(node.id, inSpec.name)
                                                }
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.Start,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(if (linked != null) socketColor(inSpec.dataType) else Color.Transparent)
                                                .border(1.5.dp, socketColor(inSpec.dataType), CircleShape)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            if (linked != null) "${inSpec.name} (✕)" else inSpec.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (linked != null) sc.textPrimary else sc.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (pendingOutput != null) {
                        Surface(
                            color = sc.activeFill,
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                        ) {
                            Text(
                                "Connecting ${pendingOutput!!.second} — tap any input socket or tap output again to cancel",
                                style = MaterialTheme.typography.labelSmall,
                                color = sc.onActiveFill,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Right Node Parameter Inspector
                Surface(
                    color = sc.panelBg,
                    border = BorderStroke(1.dp, sc.hairlineBorder),
                    modifier = Modifier.width(196.dp).fillMaxHeight()
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(8.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioSectionLabel("NODE INSPECTOR")
                        if (selectedNode == null) {
                            Text("Tap a node on the canvas to edit its parameters, or tap an output dot then an input dot to link nodes.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
                        } else {
                            Text(selectedNode.title, style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)
                            selectedNode.floatParams.forEach { (k, v) ->
                                val maxV = when {
                                    k.contains("Scale") -> 25f
                                    k.contains("Detail") -> 8f
                                    k.contains("Rot") -> 360f
                                    k.contains("Strength") -> 5f
                                    k.contains("IOR") -> 2.5f
                                    else -> 1f
                                }
                                PbrSliderRow(k, v, 0f..maxV, "node_param_${k.lowercase()}", { nv ->
                                    viewModel.updateShaderNodeFloatParam(selectedNode.id, k, nv, isContinuous = true)
                                }) { viewModel.finishInteractiveEdit3D() }
                            }
                            selectedNode.colorParams.forEach { (k, argb) ->
                                Text(k, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                ColorSwatchStrip(argb, "node_color_${k.lowercase()}") { newArgb ->
                                    viewModel.updateShaderNodeColorParam(selectedNode.id, k, newArgb)
                                }
                            }
                            if (selectedNode.type == ShaderNodeType.MATH) {
                                StudioSectionLabel("MATH OPERATION")
                                val curOp = selectedNode.stringParams["op"] ?: ShaderMathOp.MULTIPLY.name
                                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    ShaderMathOp.entries.forEach { op ->
                                        StudioSegmentedTab(op.label, curOp == op.name, {
                                            viewModel.updateShaderNodeStringParam(selectedNode.id, "op", op.name)
                                        })
                                    }
                                }
                            }
                            if (selectedNode.type == ShaderNodeType.IMAGE_TEXTURE) {
                                StudioSectionLabel("IMAGE TEXTURE")
                                val curTexId = selectedNode.stringParams["textureId"]
                                scene.textures.forEach { tex ->
                                    StudioSegmentedTab(tex.name, curTexId == tex.id, {
                                        viewModel.updateShaderNodeStringParam(selectedNode.id, "textureId", tex.id)
                                    }, Modifier.fillMaxWidth())
                                }
                            }
                            if (selectedNode.type == ShaderNodeType.COLOR_RAMP) {
                                StudioSectionLabel("COLOR RAMP STOPS")
                                selectedNode.rampStops.forEachIndexed { idx, stop ->
                                    PbrSliderRow("Stop ${idx + 1} Pos", stop.position, 0f..1f, "ramp_stop_$idx", { p ->
                                        viewModel.updateShaderNodeRampStop(selectedNode.id, idx, pos = p)
                                    })
                                    ColorSwatchStrip(stop.colorArgb, "ramp_col_$idx") { col ->
                                        viewModel.updateShaderNodeRampStop(selectedNode.id, idx, colorArgb = col)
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

private fun socketColor(type: ShaderNodeEngine.SocketDataType): Color = when (type) {
    ShaderNodeEngine.SocketDataType.SHADER -> Color(0xFF22C55E)
    ShaderNodeEngine.SocketDataType.COLOR -> Color(0xFFEAB308)
    ShaderNodeEngine.SocketDataType.FLOAT -> Color(0xFF94A3B8)
    ShaderNodeEngine.SocketDataType.VECTOR -> Color(0xFF6366F1)
}
