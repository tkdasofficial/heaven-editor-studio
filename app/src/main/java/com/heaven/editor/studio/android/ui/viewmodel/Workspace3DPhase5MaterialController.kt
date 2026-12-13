package com.heaven.editor.studio.android.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

internal fun WorkspaceViewModel.bumpMaterialRevision(statusHint: String? = null) {
    _ui3D.update { it.copy(materialRevision = it.materialRevision + 1L) }
    if (!statusHint.isNullOrBlank()) {
        _shell.update { it.copy(statusHint = statusHint) }
    }
    _renderTick.value++
}

fun WorkspaceViewModel.resolvePhase5ActiveMaterial(scene: Workspace3DDocument? = _shell.value.project?.state3D): MaterialSlot3D? {
    val s = scene ?: return null
    val ui = _ui3D.value
    ui.activeNodeGraphMaterialId?.let { id ->
        s.materials.firstOrNull { it.id == id }?.let { return it }
    }
    val activeSelId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
    val selObj = (activeSelId?.let { aid ->
        s.objects.firstOrNull { it.id == aid && (it.kind == ObjectKind3D.MESH || it.kind == ObjectKind3D.CURVE) }
    }) ?: s.objects.firstOrNull { it.id in ui.selectedObjectIds && (it.kind == ObjectKind3D.MESH || it.kind == ObjectKind3D.CURVE) }
    selObj?.materialId?.let { mid ->
        s.materials.firstOrNull { it.id == mid }?.let { return it }
    }
    return s.materials.firstOrNull()
}

fun WorkspaceViewModel.createMaterialFromPreset(preset: MaterialPresetSpec, autoAssignTextures: Boolean = false) {
    val scene = _shell.value.project?.state3D ?: return
    val baseName = preset.name
    val existingCount = scene.materials.count { it.name.startsWith(baseName) }
    val name = if (existingCount == 0) baseName else "$baseName ${existingCount + 1}"
    val mat = if (autoAssignTextures && scene.textures.isNotEmpty()) {
        MaterialPresetsAndWorkflows.autoBuildMaterialFromAvailableTextures(preset, scene.textures).copy(name = name)
    } else {
        MaterialPresetsAndWorkflows.createMaterialFromPreset(preset, customName = name)
    }
    val selIds = _ui3D.value.selectedObjectIds
    mutateProject(statusMsg = "Created material '${mat.name}'") { doc ->
        val nextObjs = doc.state3D.objects.map { obj ->
            if (obj.id in selIds && (obj.kind == ObjectKind3D.MESH || obj.kind == ObjectKind3D.CURVE)) {
                MaterialPresetsAndWorkflows.assignPrimaryMaterialToObject(obj, mat.id)
            } else obj
        }
        doc.copy(state3D = doc.state3D.copy(materials = doc.state3D.materials + mat, objects = nextObjs))
    }
    _ui3D.update { it.copy(activeNodeGraphMaterialId = mat.id) }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.renameMaterial(matId: String, newName: String) {
    val trimmed = newName.trim()
    if (trimmed.isEmpty()) return
    mutateProject(statusMsg = "Renamed material to '$trimmed'") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map { if (it.id == matId) it.copy(name = trimmed) else it }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.deleteMaterial(matId: String) {
    mutateProject(statusMsg = "Deleted material") { doc ->
        val nextMats = doc.state3D.materials.filterNot { it.id == matId }
        val nextObjs = doc.state3D.objects.map { obj ->
            if (matId in obj.allAssignedMaterialIds()) {
                MaterialPresetsAndWorkflows.removeMaterialFromObject(obj, matId)
            } else obj
        }
        doc.copy(state3D = doc.state3D.copy(materials = nextMats, objects = nextObjs))
    }
    _ui3D.update { st ->
        st.copy(activeNodeGraphMaterialId = if (st.activeNodeGraphMaterialId == matId) null else st.activeNodeGraphMaterialId)
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.assignMaterialToSelectedObjects(matId: String) {
    val selIds = _ui3D.value.selectedObjectIds
    if (selIds.isEmpty()) return
    mutateProject(statusMsg = "Assigned material to ${selIds.size} object(s)") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            objects = doc.state3D.objects.map { obj ->
                if (obj.id in selIds && (obj.kind == ObjectKind3D.MESH || obj.kind == ObjectKind3D.CURVE)) {
                    MaterialPresetsAndWorkflows.assignPrimaryMaterialToObject(obj, matId)
                } else obj
            }
        ))
    }
    _ui3D.update { it.copy(activeNodeGraphMaterialId = matId) }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.assignMaterialToSelectedFaces(matId: String) {
    val faces = _ui3D.value.selectedFaces
    val selIds = _ui3D.value.selectedObjectIds
    if (faces.isEmpty()) {
        assignMaterialToSelectedObjects(matId)
        return
    }
    mutateProject(statusMsg = "Assigned material to ${faces.size} face(s)") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            objects = doc.state3D.objects.map { obj ->
                if (obj.id in selIds && obj.kind == ObjectKind3D.MESH) {
                    val mesh = EditableMesh.fromSceneObject(obj)
                    MaterialPresetsAndWorkflows.assignMaterialToFaces(obj, matId, faces, mesh.faces.size)
                } else obj
            }
        ))
    }
    _ui3D.update { it.copy(activeNodeGraphMaterialId = matId) }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.removeMaterialAssignmentFromSelected(matId: String) {
    val selIds = _ui3D.value.selectedObjectIds
    if (selIds.isEmpty()) return
    mutateProject(statusMsg = "Removed material slot from object") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            objects = doc.state3D.objects.map { obj ->
                if (obj.id in selIds) MaterialPresetsAndWorkflows.removeMaterialFromObject(obj, matId) else obj
            }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.replaceMaterialOnObjects(oldMatId: String, newMatId: String, selectedOnly: Boolean = false) {
    if (oldMatId == newMatId) return
    val selIds = _ui3D.value.selectedObjectIds
    mutateProject(statusMsg = "Replaced material assignment") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            objects = doc.state3D.objects.map { obj ->
                if (selectedOnly && obj.id !in selIds) obj
                else {
                    val nextPrimary = if (obj.materialId == oldMatId) newMatId else obj.materialId
                    val nextList = obj.materialIds.map { if (it == oldMatId) newMatId else it }.distinct()
                    obj.copy(materialId = nextPrimary, materialIds = nextList)
                }
            }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.autoAssignTexturesToMaterial(matId: String) {
    val scene = _shell.value.project?.state3D ?: return
    val currentMat = scene.materials.firstOrNull { it.id == matId } ?: return
    if (scene.textures.isEmpty()) {
        _shell.update { it.copy(statusHint = "No textures in project yet — generate or import one first") }
        return
    }
    val preset = MaterialPresetsAndWorkflows.builtInPresets.firstOrNull { it.id == currentMat.presetId }
        ?: MaterialPresetsAndWorkflows.builtInPresets.first()
    val rebuilt = MaterialPresetsAndWorkflows.autoBuildMaterialFromAvailableTextures(preset, scene.textures, currentMat.name)
    mutateProject(statusMsg = "Auto-matched ${rebuilt.textureBindings.size} texture map(s)") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map {
                if (it.id == matId) it.copy(
                    textureBindings = rebuilt.textureBindings,
                    baseColorArgb = if (rebuilt.textureBindings.containsKey(TextureMapChannel.BASE_COLOR)) rebuilt.baseColorArgb else it.baseColorArgb,
                    roughness = if (rebuilt.textureBindings.containsKey(TextureMapChannel.ROUGHNESS)) rebuilt.roughness else it.roughness,
                    metallic = if (rebuilt.textureBindings.containsKey(TextureMapChannel.METALLIC)) rebuilt.metallic else it.metallic
                ) else it
            }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.setMaterialPreviewChannel(channel: MaterialPreviewChannel) {
    mutateProject(recordUndo = false, statusMsg = "Material Preview: ${channel.label}") { doc ->
        doc.copy(state3D = doc.state3D.copy(materialPreviewChannel = channel))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.toggleMaterialWorkflow(matId: String) {
    updateMaterial(matId) { mat ->
        if (mat.workflow == PbrWorkflowMode.METALLIC_ROUGHNESS) {
            MaterialPresetsAndWorkflows.convertMetallicRoughnessToSpecularGlossiness(mat)
        } else {
            MaterialPresetsAndWorkflows.convertSpecularGlossinessToMetallicRoughness(mat)
        }
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.bindTextureToMaterialChannel(matId: String, channel: TextureMapChannel, textureId: String?) {
    mutateProject(statusMsg = if (textureId != null) "Assigned ${channel.shortLabel} map" else "Cleared ${channel.shortLabel} map") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map { m ->
                if (m.id != matId) m
                else {
                    val nextMap = m.textureBindings.toMutableMap()
                    if (textureId == null) {
                        nextMap.remove(channel)
                    } else {
                        nextMap[channel] = TextureMapSlotBinding(
                            channel = channel,
                            textureId = textureId,
                            strength = 1.0f,
                            uvChannelIndex = m.uvTransform.uvChannelIndex
                        )
                    }
                    m.copy(textureBindings = nextMap)
                }
            }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.updateMaterialUvTransform(matId: String, isContinuous: Boolean = false, fn: (TextureUvTransform) -> TextureUvTransform) {
    updateMaterial(matId, isContinuous = isContinuous) { mat ->
        val nextUv = fn(mat.uvTransform)
        mat.copy(uvTransform = nextUv, uvChannel = nextUv.uvChannelIndex)
    }
    bumpMaterialRevision()
}

// =========================================================================
// MATERIAL LAYERING STACK
// =========================================================================

fun WorkspaceViewModel.addMaterialLayer(matId: String, blendMode: MaterialLayerBlendMode = MaterialLayerBlendMode.NORMAL) {
    updateMaterial(matId) { mat ->
        val layer = MaterialLayerSpec(
            name = "${blendMode.label} ${mat.materialLayers.size + 1}",
            blendMode = blendMode,
            baseColorArgb = if (blendMode == MaterialLayerBlendMode.EDGE_WEAR) 0xFFE2E8F0 else 0xFF64748B
        )
        mat.copy(materialLayers = mat.materialLayers + layer)
    }
    bumpMaterialRevision("Added material layer")
}

fun WorkspaceViewModel.updateMaterialLayer(matId: String, layerId: String, isContinuous: Boolean = false, fn: (MaterialLayerSpec) -> MaterialLayerSpec) {
    updateMaterial(matId, isContinuous = isContinuous) { mat ->
        mat.copy(materialLayers = mat.materialLayers.map { if (it.id == layerId) fn(it) else it })
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.deleteMaterialLayer(matId: String, layerId: String) {
    updateMaterial(matId) { mat ->
        mat.copy(materialLayers = mat.materialLayers.filterNot { it.id == layerId })
    }
    bumpMaterialRevision("Removed material layer")
}

fun WorkspaceViewModel.bakeMaterialLayersToTextures(matId: String, resolution: Int = 256) {
    val scene = _shell.value.project?.state3D ?: return
    val mat = scene.materials.firstOrNull { it.id == matId } ?: return
    val texturesById = scene.textures.associateBy { it.id }
    val baked = MaterialPresetsAndWorkflows.bakeMaterialLayersToTextures(mat, texturesById, resolution, resolution) ?: run {
        _shell.update { it.copy(statusHint = "Enable at least 1 material layer first") }
        return
    }
    val (alb, rgh, met) = baked
    mutateProject(statusMsg = "Baked ${mat.materialLayers.size} layers into PBR textures") { doc ->
        val otherTex = doc.state3D.textures.filterNot { it.id in setOf(alb.id, rgh.id, met.id) }
        val updatedMats = doc.state3D.materials.map { m ->
            if (m.id != matId) m
            else m.copy(
                textureBindings = m.textureBindings + mapOf(
                    TextureMapChannel.BASE_COLOR to TextureMapSlotBinding(TextureMapChannel.BASE_COLOR, alb.id),
                    TextureMapChannel.ROUGHNESS to TextureMapSlotBinding(TextureMapChannel.ROUGHNESS, rgh.id),
                    TextureMapChannel.METALLIC to TextureMapSlotBinding(TextureMapChannel.METALLIC, met.id)
                )
            )
        }
        doc.copy(state3D = doc.state3D.copy(textures = otherTex + alb + rgh + met, materials = updatedMats))
    }
    bumpMaterialRevision()
}

// =========================================================================
// OFFLINE USER MATERIAL LIBRARY (DataStore)
// =========================================================================

fun WorkspaceViewModel.saveMaterialToUserLibrary(matId: String, customName: String? = null) {
    val scene = _shell.value.project?.state3D ?: return
    val mat = scene.materials.firstOrNull { it.id == matId } ?: return
    val tplName = customName?.takeIf { it.isNotBlank() } ?: mat.name
    val tpl = MaterialLibraryTemplate(
        id = "mlib_${UUID.randomUUID().toString().take(8)}",
        name = tplName,
        category = MaterialPresetCategory.CUSTOM,
        material = mat.copy(name = tplName)
    )
    val nextLib = _ui3D.value.savedMaterialLibrary + tpl
    _ui3D.update { it.copy(savedMaterialLibrary = nextLib) }
    _shell.update { it.copy(statusHint = "Saved '$tplName' to Offline Material Library") }
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { settingsRepo.saveUserMaterialTemplates(nextLib) }
    }
}

fun WorkspaceViewModel.applyUserLibraryTemplate(template: MaterialLibraryTemplate) {
    val newMat = template.material.copy(id = "mat_${UUID.randomUUID().toString().take(8)}")
    val selIds = _ui3D.value.selectedObjectIds
    mutateProject(statusMsg = "Loaded '${template.name}' from Library") { doc ->
        val nextObjs = doc.state3D.objects.map { obj ->
            if (obj.id in selIds && (obj.kind == ObjectKind3D.MESH || obj.kind == ObjectKind3D.CURVE)) {
                MaterialPresetsAndWorkflows.assignPrimaryMaterialToObject(obj, newMat.id)
            } else obj
        }
        doc.copy(state3D = doc.state3D.copy(materials = doc.state3D.materials + newMat, objects = nextObjs))
    }
    _ui3D.update { it.copy(activeNodeGraphMaterialId = newMat.id) }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.deleteUserLibraryTemplate(templateId: String) {
    val nextLib = _ui3D.value.savedMaterialLibrary.filterNot { it.id == templateId }
    _ui3D.update { it.copy(savedMaterialLibrary = nextLib) }
    _shell.update { it.copy(statusHint = "Removed material template") }
    viewModelScope.launch(Dispatchers.IO) {
        runCatching { settingsRepo.saveUserMaterialTemplates(nextLib) }
    }
}

// =========================================================================
// SHADER & MATERIAL NODE GRAPH EDITOR
// =========================================================================

fun WorkspaceViewModel.openShaderNodeEditor(materialId: String? = null) {
    val scene = _shell.value.project?.state3D ?: return
    val targetMat = materialId?.let { id -> scene.materials.firstOrNull { it.id == id } }
        ?: resolvePhase5ActiveMaterial(scene)
        ?: run {
            createMaterialFromPreset(MaterialPresetsAndWorkflows.builtInPresets.first())
            resolvePhase5ActiveMaterial(_shell.value.project?.state3D)
        } ?: return

    if (targetMat.shaderGraph == null) {
        ensureShaderGraphForMaterial(targetMat.id)
    }
    _ui3D.update {
        it.copy(
            activeNodeGraphMaterialId = targetMat.id,
            nodeEditorOpen = true,
            selectedNodeIds = emptySet()
        )
    }
    bumpMaterialRevision("Opened Shader Node Editor (${targetMat.name})")
}

fun WorkspaceViewModel.closeShaderNodeEditor() {
    _ui3D.update { it.copy(nodeEditorOpen = false) }
}

fun WorkspaceViewModel.ensureShaderGraphForMaterial(matId: String) {
    mutateProject(recordUndo = false) { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map { m ->
                if (m.id == matId && m.shaderGraph == null) {
                    m.copy(shaderGraph = ShaderNodeEngine.createDefaultPrincipledGraph(m), useShaderGraph = true)
                } else m
            }
        ))
    }
}

fun WorkspaceViewModel.toggleUseShaderGraph(matId: String, enabled: Boolean) {
    mutateProject(statusMsg = if (enabled) "Shader Node Graph active" else "Standard PBR Sliders active") { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map { m ->
                if (m.id != matId) m
                else {
                    val g = m.shaderGraph ?: ShaderNodeEngine.createDefaultPrincipledGraph(m)
                    m.copy(shaderGraph = g, useShaderGraph = enabled)
                }
            }
        ))
    }
    bumpMaterialRevision()
}

private fun WorkspaceViewModel.mutateActiveShaderGraph(
    isContinuous: Boolean = false,
    statusMsg: String = "",
    fn: (ShaderNodeGraph) -> ShaderNodeGraph
) {
    val scene = _shell.value.project?.state3D ?: return
    val mat = resolvePhase5ActiveMaterial(scene) ?: return
    val graph = mat.shaderGraph ?: ShaderNodeEngine.createDefaultPrincipledGraph(mat)
    val nextGraph = fn(graph)
    mutateProject(isContinuous = isContinuous, statusMsg = statusMsg) { doc ->
        doc.copy(state3D = doc.state3D.copy(
            materials = doc.state3D.materials.map { m ->
                if (m.id == mat.id) m.copy(shaderGraph = nextGraph, useShaderGraph = true) else m
            }
        ))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.addShaderNode(type: ShaderNodeType, x: Float = 240f, y: Float = 160f) {
    var createdId: String? = null
    mutateActiveShaderGraph(statusMsg = "Added ${type.label} node") { g ->
        val (ng, node) = ShaderNodeEngine.addNode(g, type, x, y)
        createdId = node.id
        ng
    }
    createdId?.let { nid -> _ui3D.update { it.copy(selectedNodeIds = setOf(nid)) } }
}

fun WorkspaceViewModel.selectShaderNode(nodeId: String?, additive: Boolean = false) {
    _ui3D.update { st ->
        val next = when {
            nodeId == null -> emptySet()
            additive -> if (nodeId in st.selectedNodeIds) st.selectedNodeIds - nodeId else st.selectedNodeIds + nodeId
            else -> setOf(nodeId)
        }
        st.copy(selectedNodeIds = next)
    }
}

fun WorkspaceViewModel.deleteSelectedShaderNodes() {
    val sel = _ui3D.value.selectedNodeIds
    if (sel.isEmpty()) return
    mutateActiveShaderGraph(statusMsg = "Deleted ${sel.size} node(s)") { g ->
        ShaderNodeEngine.deleteNodes(g, sel)
    }
    _ui3D.update { it.copy(selectedNodeIds = emptySet()) }
}

fun WorkspaceViewModel.duplicateSelectedShaderNodes() {
    val sel = _ui3D.value.selectedNodeIds
    if (sel.isEmpty()) return
    var nextSel = emptySet<String>()
    mutateActiveShaderGraph(statusMsg = "Duplicated ${sel.size} node(s)") { g ->
        val (ng, dupIds) = ShaderNodeEngine.duplicateNodes(g, sel)
        nextSel = dupIds
        ng
    }
    _ui3D.update { it.copy(selectedNodeIds = nextSel) }
}

fun WorkspaceViewModel.moveShaderNode(nodeId: String, x: Float, y: Float, isContinuous: Boolean = true) {
    mutateActiveShaderGraph(isContinuous = isContinuous) { g ->
        ShaderNodeEngine.moveNode(g, nodeId, x, y)
    }
}

fun WorkspaceViewModel.connectShaderSockets(fromNodeId: String, fromSocket: String, toNodeId: String, toSocket: String) {
    mutateActiveShaderGraph(statusMsg = "Connected $fromSocket -> $toSocket") { g ->
        ShaderNodeEngine.connectNodes(g, fromNodeId, fromSocket, toNodeId, toSocket)
    }
}

fun WorkspaceViewModel.disconnectShaderInput(toNodeId: String, toSocket: String) {
    mutateActiveShaderGraph(statusMsg = "Disconnected $toSocket") { g ->
        ShaderNodeEngine.disconnectInput(g, toNodeId, toSocket)
    }
}

fun WorkspaceViewModel.groupSelectedShaderNodes(groupName: String = "Node Group") {
    val sel = _ui3D.value.selectedNodeIds
    if (sel.isEmpty()) return
    mutateActiveShaderGraph(statusMsg = "Grouped ${sel.size} node(s)") { g ->
        ShaderNodeEngine.groupNodes(g, sel, groupName)
    }
}

fun WorkspaceViewModel.autoArrangeShaderNodes() {
    mutateActiveShaderGraph(statusMsg = "Auto-arranged shader nodes") { g ->
        ShaderNodeEngine.autoArrangeNodes(g)
    }
}

fun WorkspaceViewModel.updateShaderNodeFloatParam(nodeId: String, key: String, value: Float, isContinuous: Boolean = false) {
    mutateActiveShaderGraph(isContinuous = isContinuous) { g ->
        g.copy(nodes = g.nodes.map { n ->
            if (n.id != nodeId) n else n.copy(floatParams = n.floatParams + (key to value))
        })
    }
}

fun WorkspaceViewModel.updateShaderNodeColorParam(nodeId: String, key: String, argb: Long) {
    mutateActiveShaderGraph(statusMsg = "Updated node color") { g ->
        g.copy(nodes = g.nodes.map { n ->
            if (n.id != nodeId) n else n.copy(colorParams = n.colorParams + (key to argb))
        })
    }
}

fun WorkspaceViewModel.updateShaderNodeStringParam(nodeId: String, key: String, value: String) {
    mutateActiveShaderGraph(statusMsg = "Updated node setting") { g ->
        g.copy(nodes = g.nodes.map { n ->
            if (n.id != nodeId) n else n.copy(stringParams = n.stringParams + (key to value))
        })
    }
}

fun WorkspaceViewModel.updateShaderNodeRampStop(nodeId: String, index: Int, pos: Float? = null, colorArgb: Long? = null) {
    mutateActiveShaderGraph(statusMsg = "Updated ColorRamp stop") { g ->
        g.copy(nodes = g.nodes.map { n ->
            if (n.id != nodeId) n else {
                val list = n.rampStops.toMutableList()
                if (index in list.indices) {
                    val cur = list[index]
                    list[index] = cur.copy(
                        position = pos?.coerceIn(0f, 1f) ?: cur.position,
                        colorArgb = colorArgb ?: cur.colorArgb
                    )
                }
                n.copy(rampStops = list)
            }
        })
    }
}

fun WorkspaceViewModel.compileShaderGraphToMaterialTextures(matId: String? = null, resolution: Int = 256) {
    val scene = _shell.value.project?.state3D ?: return
    val mat = (matId?.let { id -> scene.materials.firstOrNull { it.id == id } } ?: resolvePhase5ActiveMaterial(scene)) ?: return
    val graph = mat.shaderGraph ?: return
    val texMap = scene.textures.associateBy { it.id }
    val compiled = ShaderNodeEngine.compileGraphToPbrTextures(graph, texMap, resolution)
    val compiledIds = compiled.values.map { it.id }.toSet()

    mutateProject(statusMsg = "Compiled Shader Graph -> ${compiled.size} PBR textures (${resolution}px)") { doc ->
        val filtered = doc.state3D.textures.filterNot { it.id in compiledIds }
        val nextBindings = mat.textureBindings + compiled.mapValues { (ch, tex) ->
            TextureMapSlotBinding(ch, tex.id, strength = 1f, uvChannelIndex = mat.uvTransform.uvChannelIndex)
        }
        val nextMats = doc.state3D.materials.map { m ->
            if (m.id == mat.id) m.copy(textureBindings = nextBindings, useShaderGraph = true) else m
        }
        doc.copy(state3D = doc.state3D.copy(textures = filtered + compiled.values, materials = nextMats))
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.inspectMaterialExportCompatibility(formatId: FileFormatId): MaterialExportCompatibilityReport? {
    val scene = _shell.value.project?.state3D ?: return null
    return Universal3DEngine.inspectMaterialExportCompatibility(formatId, scene)
}
