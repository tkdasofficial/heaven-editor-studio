package com.heaven.editor.studio.android.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.ui.components.StudioColorSwatchStrip
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.components.StudioSliderRow
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale

internal val Phase5QuickColorSwatches = listOf(
    0xFFF8FAFC, 0xFF94A3B8, 0xFF1E293B, 0xFFEF4444, 0xFFF97316,
    0xFFEAB308, 0xFF22C55E, 0xFF38BDF8, 0xFF6366F1, 0xFFA855F7
)

@Composable
internal fun RightMaterialPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var expandAdvancedPbr by remember { mutableStateOf(false) }
    var expandChannels by remember { mutableStateOf(true) }
    var expandUvTransform by remember { mutableStateOf(false) }
    var expandLayers by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .testTag("panel_right_material"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (scene.materials.isEmpty()) {
            Text("No Material Slots", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)
            StudioPrimaryButton(
                label = "Create PBR Material",
                icon = Icons.Outlined.Add,
                onClick = { viewModel.createMaterialAndAssign() },
                testTag = "create_material_button",
                modifier = Modifier.fillMaxWidth()
            )
            return
        }

        val activeMat = remember(scene.materials, primarySelected?.materialId, ui3D.activeNodeGraphMaterialId) {
            viewModel.resolvePhase5ActiveMaterial(scene) ?: scene.materials.first()
        }
        val texturesById = remember(scene.textures) { scene.textures.associateBy { it.id } }

        // Material Selector Strip
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Material Slots", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OpStepButton("+ New", "right_mat_new") { viewModel.createMaterialAndAssign() }
                OpStepButton("Nodes", "right_mat_open_nodes") { viewModel.openShaderNodeEditor(activeMat.id) }
            }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            scene.materials.forEach { m ->
                StudioSegmentedTab(
                    label = m.name,
                    selected = m.id == activeMat.id,
                    onClick = { viewModel.assignMaterialToSelectedObjects(m.id) },
                    modifier = Modifier.testTag("right_mat_tab_${m.id}")
                )
            }
        }

        // Live PBR Sphere Preview + Viewport Diagnostic Channel Selector
        val previewBitmap = remember(activeMat, ui3D.materialRevision, scene.textures.size) {
            val px = ShaderNodeEngine.renderMaterialPreviewSphere(activeMat, texturesById, 80)
            Bitmap.createBitmap(px, 80, 80, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
        Surface(
            color = sc.cardBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(
                    bitmap = previewBitmap,
                    contentDescription = "PBR Material Sphere Preview",
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, sc.hairlineBorder, RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(activeMat.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary, maxLines = 1)
                    Text(
                        if (activeMat.useShaderGraph) "Shader Graph Mode" else activeMat.workflow.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.info
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OpStepButton("Convert Spec/Metal", "right_mat_toggle_workflow") {
                            viewModel.toggleMaterialWorkflow(activeMat.id)
                        }
                    }
                }
            }
        }

        StudioSectionLabel("VIEWPORT SHADING DIAGNOSTIC")
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MaterialPreviewChannel.entries.forEach { ch ->
                StudioSegmentedTab(
                    label = ch.label,
                    selected = scene.materialPreviewChannel == ch,
                    onClick = { viewModel.setMaterialPreviewChannel(ch) },
                    modifier = Modifier.testTag("preview_ch_${ch.name.lowercase()}")
                )
            }
        }

        // Base Color + Swatches
        StudioSectionLabel("BASE COLOR & ALBEDO")
        ColorSwatchStrip(
            selectedArgb = activeMat.baseColorArgb,
            testTagPrefix = "mat_base_color",
            onSelect = { argb ->
                viewModel.updateMaterial(activeMat.id) { it.copy(baseColorArgb = argb) }
                viewModel.bumpMaterialRevision()
            }
        )

        // Core PBR Sliders (Metallic-Roughness or Specular-Glossiness)
        if (activeMat.workflow == PbrWorkflowMode.METALLIC_ROUGHNESS) {
            PbrSliderRow("Metallic", activeMat.metallic, 0f..1f, "mat_metallic_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(metallic = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Roughness", activeMat.roughness, 0.02f..1f, "mat_roughness_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(roughness = v, glossiness = 1f - v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
        } else {
            PbrSliderRow("Specular", activeMat.specular, 0f..1f, "mat_specular_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(specular = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Glossiness", activeMat.glossiness, 0f..0.98f, "mat_glossiness_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(glossiness = v, roughness = 1f - v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
        }

        PbrSliderRow("Emission", activeMat.emissionStrength, 0f..5f, "mat_emission_slider", { v ->
            viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(emissionStrength = v) }
            viewModel.bumpMaterialRevision()
        }) { viewModel.finishInteractiveEdit3D() }
        PbrSliderRow("Opacity / Alpha", activeMat.alpha, 0f..1f, "mat_alpha_slider", { v ->
            viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(alpha = v) }
            viewModel.bumpMaterialRevision()
        }) { viewModel.finishInteractiveEdit3D() }

        // Extended PBR Properties Accordion (IOR, Transmission, Clearcoat, Sheen, Double-Sided, AlphaMode)
        PanelActionButton3D(
            label = if (expandAdvancedPbr) "Hide Extended PBR (IOR / Coat / Sheen)" else "Extended PBR (IOR / Coat / Sheen / Alpha)",
            onClick = { expandAdvancedPbr = !expandAdvancedPbr },
            modifier = Modifier.fillMaxWidth().testTag("mat_toggle_adv_pbr")
        )
        if (expandAdvancedPbr) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MaterialAlphaMode.entries.forEach { am ->
                    StudioSegmentedTab(
                        label = am.label,
                        selected = activeMat.alphaMode == am,
                        onClick = {
                            viewModel.updateMaterial(activeMat.id) { it.copy(alphaMode = am) }
                            viewModel.bumpMaterialRevision()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Double-Sided Rendering", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                Switch(checked = activeMat.doubleSided, onCheckedChange = { ds ->
                    viewModel.updateMaterial(activeMat.id) { it.copy(doubleSided = ds) }
                    viewModel.bumpMaterialRevision()
                })
            }
            PbrSliderRow("IOR", activeMat.ior, 1.0f..2.6f, "mat_ior_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(ior = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Transmission", activeMat.transmission, 0f..1f, "mat_transmission_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(transmission = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Clearcoat", activeMat.clearcoat, 0f..1f, "mat_clearcoat_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(clearcoat = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Sheen", activeMat.sheen, 0f..1f, "mat_sheen_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(sheen = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Height Parallax Scale", activeMat.heightScale, 0f..0.15f, "mat_height_scale_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(heightScale = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Displacement Strength", activeMat.displacementStrength, 0f..0.5f, "mat_displacement_slider", { v ->
                viewModel.updateMaterial(activeMat.id, isContinuous = true) { it.copy(displacementStrength = v) }
                viewModel.bumpMaterialRevision()
            }) { viewModel.finishInteractiveEdit3D() }
            StudioSectionLabel("EMISSIVE TINT")
            ColorSwatchStrip(activeMat.emissionArgb, "mat_emissive_color") { argb ->
                viewModel.updateMaterial(activeMat.id) { it.copy(emissionArgb = argb) }
                viewModel.bumpMaterialRevision()
            }
        }

        // Texture Map Channel Bindings Accordion (all 11 PBR channels)
        PanelActionButton3D(
            label = if (expandChannels) "Hide Texture Map Slots (${activeMat.textureBindings.size})" else "Texture Map Slots (${activeMat.textureBindings.size})",
            onClick = { expandChannels = !expandChannels },
            modifier = Modifier.fillMaxWidth().testTag("mat_toggle_tex_channels")
        )
        if (expandChannels) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OpStepButton("Auto-Match Tex", "mat_auto_match_tex") { viewModel.autoAssignTexturesToMaterial(activeMat.id) }
                OpStepButton("Pack ORM", "mat_pack_orm") { viewModel.packOrmTextureForMaterial(activeMat.id) }
            }
            TextureMapChannel.entries.forEach { channel ->
                val binding = activeMat.bindingFor(channel)
                val boundTex = binding?.textureId?.let { texturesById[it] }
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(channel.shortLabel, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                            Text(boundTex?.name ?: "Unassigned", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val nextCandidate = scene.textures.firstOrNull { it.channelHint == channel && it.id != binding?.textureId }
                            ?: scene.textures.firstOrNull { it.id != binding?.textureId }
                        if (nextCandidate != null) {
                            OpStepButton("Cycle", "bind_cycle_${channel.name.lowercase()}") {
                                viewModel.bindTextureToMaterialChannel(activeMat.id, channel, nextCandidate.id)
                            }
                        } else {
                            OpStepButton("+ Paint", "bind_new_${channel.name.lowercase()}") {
                                viewModel.createBlankTextureAsset(
                                    name = "${activeMat.name}_${channel.shortLabel}",
                                    channelHint = channel,
                                    assignToActiveMaterial = true
                                )
                            }
                        }
                        if (binding != null) {
                            IconButton(
                                onClick = { viewModel.bindTextureToMaterialChannel(activeMat.id, channel, null) },
                                modifier = Modifier.size(28.dp).clip(CircleShape)
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear Channel",
                                    tint = sc.danger,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // UV Transform Controls
        PanelActionButton3D(
            label = if (expandUvTransform) "Hide Texture UV Transform" else "Texture UV Transform (Scale / Offset / Wrap)",
            onClick = { expandUvTransform = !expandUvTransform },
            modifier = Modifier.fillMaxWidth()
        )
        if (expandUvTransform) {
            val uvT = activeMat.uvTransform
            PbrSliderRow("Tile Scale U", uvT.scaleU, 0.25f..8f, "mat_uv_scale_u", { v ->
                viewModel.updateMaterialUvTransform(activeMat.id, isContinuous = true) { it.copy(scaleU = v, scaleV = v) }
            }) { viewModel.finishInteractiveEdit3D() }
            PbrSliderRow("Rotation °", uvT.rotationDeg, -180f..180f, "mat_uv_rot", { v ->
                viewModel.updateMaterialUvTransform(activeMat.id, isContinuous = true) { it.copy(rotationDeg = v) }
            }) { viewModel.finishInteractiveEdit3D() }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextureWrapMode.entries.forEach { wm ->
                    StudioSegmentedTab(wm.label, uvT.wrapMode == wm, {
                        viewModel.updateMaterialUvTransform(activeMat.id) { it.copy(wrapMode = wm) }
                    }, Modifier.weight(1f))
                }
            }
        }

        // Material Layering Stack
        PanelActionButton3D(
            label = if (expandLayers) "Hide Material Layers (${activeMat.materialLayers.size})" else "Material Layer Stack (${activeMat.materialLayers.size})",
            onClick = { expandLayers = !expandLayers },
            modifier = Modifier.fillMaxWidth().testTag("mat_toggle_layers")
        )
        if (expandLayers) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OpStepButton("+ Overlay", "mat_add_layer_normal") { viewModel.addMaterialLayer(activeMat.id, MaterialLayerBlendMode.NORMAL) }
                OpStepButton("+ Edge Wear", "mat_add_layer_edge") { viewModel.addMaterialLayer(activeMat.id, MaterialLayerBlendMode.EDGE_WEAR) }
                OpStepButton("+ Dirt Mask", "mat_add_layer_dirt") { viewModel.addMaterialLayer(activeMat.id, MaterialLayerBlendMode.DIRT_CAVITY) }
                if (activeMat.materialLayers.isNotEmpty()) {
                    OpStepButton("Bake Layers", "mat_bake_layers") { viewModel.bakeMaterialLayersToTextures(activeMat.id) }
                }
            }
            activeMat.materialLayers.forEach { layer ->
                Surface(color = sc.cardBg, shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                    Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(layer.name, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                            Row {
                                IconButton(
                                    onClick = { viewModel.updateMaterialLayer(activeMat.id, layer.id) { it.copy(enabled = !it.enabled) } },
                                    modifier = Modifier.size(28.dp).clip(CircleShape)
                                ) {
                                    Icon(if (layer.enabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, "Toggle Layer", tint = sc.buttonIdleLabel, modifier = Modifier.size(14.dp))
                                }
                                IconButton(
                                    onClick = { viewModel.deleteMaterialLayer(activeMat.id, layer.id) },
                                    modifier = Modifier.size(28.dp).clip(CircleShape)
                                ) {
                                    Icon(Icons.Outlined.Close, "Delete Layer", modifier = Modifier.size(14.dp), tint = sc.danger)
                                }
                            }
                        }
                        PbrSliderRow("Opacity", layer.opacity, 0f..1f, "mat_layer_op_${layer.id}", { v ->
                            viewModel.updateMaterialLayer(activeMat.id, layer.id, isContinuous = true) { it.copy(opacity = v) }
                        }) { viewModel.finishInteractiveEdit3D() }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RightShaderNodesSummaryPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeMat = viewModel.resolvePhase5ActiveMaterial(scene)
    val graph = activeMat?.shaderGraph
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Shader Node System", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)
        StudioPrimaryButton(
            label = "Open Interactive Node Graph",
            icon = Icons.Outlined.Hub,
            onClick = { viewModel.openShaderNodeEditor(activeMat?.id) },
            testTag = "open_full_shader_node_editor_btn",
            modifier = Modifier.fillMaxWidth()
        )
        if (activeMat != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Use Shader Graph", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                Switch(checked = activeMat.useShaderGraph, onCheckedChange = { viewModel.toggleUseShaderGraph(activeMat.id, it) })
            }
            if (graph != null) {
                TelemetryRow("Nodes", "${graph.nodes.size}")
                TelemetryRow("Connections", "${graph.links.size}")
                TelemetryRow("Groups", "${graph.groups.size}")
                PanelActionButton3D(
                    label = "Compile Graph -> PBR Maps (256px)",
                    icon = Icons.Outlined.AutoFixHigh,
                    onClick = { viewModel.compileShaderGraphToMaterialTextures(activeMat.id, 256) },
                    modifier = Modifier.fillMaxWidth().testTag("right_compile_shader_graph_btn")
                )
            }
        }
    }
}

@Composable
internal fun ColorSwatchStrip(
    selectedArgb: Long,
    testTagPrefix: String,
    onSelect: (Long) -> Unit
) {
    StudioColorSwatchStrip(
        colors = Phase5QuickColorSwatches,
        selectedArgb = selectedArgb,
        testTagPrefix = testTagPrefix,
        onSelect = onSelect
    )
}

@Composable
internal fun PbrSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    testTag: String,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit = {}
) {
    StudioSliderRow(
        label = label,
        valueText = String.format(Locale.US, "%.2f", value),
        value = value,
        valueRange = range,
        onValueChange = onValueChange,
        onValueChangeFinished = onFinished,
        sliderTestTag = testTag
    )
}
