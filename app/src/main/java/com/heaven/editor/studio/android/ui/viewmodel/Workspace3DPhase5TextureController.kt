package com.heaven.editor.studio.android.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.engine3d.textures.*
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// =========================================================================
// TEXTURE ASSET CREATION, PROCEDURAL GENERATORS & LAYERED 2D EDITOR
// =========================================================================

fun WorkspaceViewModel.selectActiveTexture(textureId: String?) {
    _ui3D.update { st ->
        st.copy(
            selectedTextureId = textureId,
            paintSettings = st.paintSettings.copy(activeTextureId = textureId)
        )
    }
}

fun WorkspaceViewModel.updatePaintSettings(fn: (TexturePaintSettings) -> TexturePaintSettings) {
    _ui3D.update { st ->
        val next = fn(st.paintSettings)
        st.copy(
            paintSettings = next,
            selectedTextureId = next.activeTextureId ?: st.selectedTextureId
        )
    }
    _renderTick.value++
}

fun WorkspaceViewModel.setTexture2DEditorOpen(open: Boolean) {
    _ui3D.update { it.copy(texture2DEditorOpen = open) }
}

fun WorkspaceViewModel.ensureActivePaintTextureIfMissing() {
    val scene = _shell.value.project?.state3D ?: return
    val existingId = _ui3D.value.paintSettings.activeTextureId ?: _ui3D.value.selectedTextureId
    if (existingId != null && scene.textures.any { it.id == existingId }) return

    val activeMat = resolvePhase5ActiveMaterial(scene)
    val boundTexId = activeMat?.textureIdFor(_ui3D.value.paintSettings.targetChannel)
        ?: activeMat?.textureIdFor(TextureMapChannel.BASE_COLOR)
        ?: scene.textures.firstOrNull()?.id

    if (boundTexId != null) {
        selectActiveTexture(boundTexId)
        return
    }

    // Create a clean paintable 512px texture and bind to the active material/object automatically
    createBlankTextureAsset(
        name = "Paint_Albedo",
        width = 512,
        height = 512,
        fillArgb = activeMat?.baseColorArgb ?: 0xFFE2E8F0,
        channelHint = TextureMapChannel.BASE_COLOR,
        assignToActiveMaterial = true
    )
}

fun WorkspaceViewModel.createBlankTextureAsset(
    name: String,
    width: Int = 512,
    height: Int = 512,
    fillArgb: Long = 0xFFFFFFFF,
    channelHint: TextureMapChannel = TextureMapChannel.BASE_COLOR,
    assignToActiveMaterial: Boolean = true
) {
    val validation = TextureAssetManager.validateTextureAllocation(width, height)
    val finalRes = validation.safeResolution
    val asset = TextureAssetManager.createBlankTexture(
        name = name.ifBlank { "Texture_${channelHint.shortLabel}" },
        width = finalRes,
        height = finalRes,
        fillArgb = fillArgb.toInt(),
        channelHint = channelHint,
        purpose = TextureAssetPurpose.PAINTED
    )
    commitNewOrUpdatedTexture(asset, assignToActiveMaterial, validation.warningMessage ?: "Created ${finalRes}px texture '${asset.name}'")
}

fun WorkspaceViewModel.generateProceduralTextureAsset(
    name: String,
    width: Int = 512,
    height: Int = 512,
    channelHint: TextureMapChannel = TextureMapChannel.BASE_COLOR,
    recipe: ProceduralTextureRecipe,
    assignToActiveMaterial: Boolean = true
) {
    val validation = TextureAssetManager.validateTextureAllocation(width, height)
    val res = validation.safeResolution.coerceAtMost(2048)
    val asset = ProceduralTextureGenerator.generateFromRecipe(
        name = name.ifBlank { "${recipe.patternType.label}_${channelHint.shortLabel}" },
        width = res,
        height = res,
        channelHint = channelHint,
        recipe = recipe
    )
    commitNewOrUpdatedTexture(asset, assignToActiveMaterial, "Generated ${recipe.patternType.label} (${res}px)")
}

fun WorkspaceViewModel.generateNormalFromTextureAsset(
    sourceTextureId: String,
    strength: Float = 2.4f,
    assignToActiveMaterial: Boolean = true
) {
    val scene = _shell.value.project?.state3D ?: return
    val src = scene.textures.firstOrNull { it.id == sourceTextureId } ?: return
    val normalAsset = ProceduralTextureGenerator.generateNormalFromHeight(src, strength = strength)
    commitNewOrUpdatedTexture(normalAsset, assignToActiveMaterial, "Generated Sobel Normal Map '${normalAsset.name}'")
}

private fun WorkspaceViewModel.commitNewOrUpdatedTexture(
    asset: TextureAsset,
    assignToActiveMaterial: Boolean,
    statusMsg: String
) {
    mutateProject(statusMsg = statusMsg) { doc ->
        var nextMats = doc.state3D.materials
        var nextObjs = doc.state3D.objects
        if (assignToActiveMaterial) {
            val activeMat = resolvePhase5ActiveMaterial(doc.state3D) ?: run {
                val created = MaterialSlot3D(id = "mat_auto_${asset.id}", name = "${asset.name} Mat")
                nextMats = nextMats + created
                val sel = _ui3D.value.selectedObjectIds
                nextObjs = nextObjs.map { if (it.id in sel && it.kind == ObjectKind3D.MESH) it.copy(materialId = created.id) else it }
                created
            }
            nextMats = nextMats.map { m ->
                if (m.id != activeMat.id) m
                else m.copy(
                    textureBindings = m.textureBindings + (asset.channelHint to TextureMapSlotBinding(
                        channel = asset.channelHint,
                        textureId = asset.id,
                        strength = 1f,
                        uvChannelIndex = m.uvTransform.uvChannelIndex
                    ))
                )
            }
        }
        val filtered = doc.state3D.textures.filterNot { it.id == asset.id }
        doc.copy(state3D = doc.state3D.copy(textures = filtered + asset, materials = nextMats, objects = nextObjs))
    }
    selectActiveTexture(asset.id)
    bumpMaterialRevision()
}

fun WorkspaceViewModel.deleteTextureAsset(textureId: String) {
    mutateProject(statusMsg = "Deleted texture asset") { doc ->
        val nextTex = doc.state3D.textures.filterNot { it.id == textureId }
        val nextMats = doc.state3D.materials.map { m ->
            m.copy(textureBindings = m.textureBindings.filterValues { it.textureId != textureId })
        }
        doc.copy(state3D = doc.state3D.copy(textures = nextTex, materials = nextMats))
    }
    _ui3D.update { st ->
        val nextId = if (st.selectedTextureId == textureId) _shell.value.project?.state3D?.textures?.firstOrNull()?.id else st.selectedTextureId
        st.copy(
            selectedTextureId = nextId,
            paintSettings = st.paintSettings.copy(activeTextureId = if (st.paintSettings.activeTextureId == textureId) nextId else st.paintSettings.activeTextureId)
        )
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.mutateTextureAsset(
    textureId: String,
    statusMsg: String = "",
    isContinuous: Boolean = false,
    fn: (TextureAsset) -> TextureAsset
) {
    mutateProject(isContinuous = isContinuous, statusMsg = statusMsg) { doc ->
        doc.copy(state3D = doc.state3D.copy(
            textures = doc.state3D.textures.map { if (it.id == textureId) fn(it) else it }
        ))
    }
    bumpMaterialRevision()
}

// Layer Stack Operations for 2D Texture Editor
fun WorkspaceViewModel.addTextureLayer(textureId: String, name: String? = null) {
    mutateTextureAsset(textureId, "Added texture layer") { tex ->
        TextureLayerEngine.addLayer(tex, name = name ?: "Layer ${tex.layers.size + 1}")
    }
}

fun WorkspaceViewModel.selectTextureLayer(textureId: String, layerId: String) {
    mutateProject(recordUndo = false) { doc ->
        doc.copy(state3D = doc.state3D.copy(
            textures = doc.state3D.textures.map { if (it.id == textureId) it.copy(activeLayerId = layerId) else it }
        ))
    }
}

fun WorkspaceViewModel.deleteTextureLayer(textureId: String, layerId: String) {
    mutateTextureAsset(textureId, "Deleted texture layer") { TextureLayerEngine.deleteLayer(it, layerId) }
}

fun WorkspaceViewModel.duplicateTextureLayer(textureId: String, layerId: String) {
    mutateTextureAsset(textureId, "Duplicated texture layer") { TextureLayerEngine.duplicateLayer(it, layerId) }
}

fun WorkspaceViewModel.reorderTextureLayer(textureId: String, layerId: String, moveUp: Boolean) {
    mutateTextureAsset(textureId, "Reordered texture layers") { TextureLayerEngine.reorderLayer(it, layerId, moveUp) }
}

fun WorkspaceViewModel.updateTextureLayer(textureId: String, layerId: String, isContinuous: Boolean = false, fn: (TextureLayer) -> TextureLayer) {
    mutateTextureAsset(textureId, isContinuous = isContinuous) { TextureLayerEngine.updateLayer(it, layerId, fn) }
}

fun WorkspaceViewModel.mergeTextureLayerDown(textureId: String, layerId: String) {
    mutateTextureAsset(textureId, "Merged texture layer down") { TextureLayerEngine.mergeLayerDown(it, layerId) }
}

fun WorkspaceViewModel.flattenTextureLayers(textureId: String) {
    mutateTextureAsset(textureId, "Flattened texture layers") { TextureLayerEngine.flattenAllLayers(it) }
}

fun WorkspaceViewModel.toggleTextureLayerMask(textureId: String, layerId: String) {
    mutateTextureAsset(textureId, "Toggled layer mask") { tex ->
        val layer = tex.layers.firstOrNull { it.id == layerId } ?: return@mutateTextureAsset tex
        TextureLayerEngine.attachOrClearMask(tex, layerId, create = layer.maskAlpha == null)
    }
}

// 2D Image Resize / Crop / Transform / Color Filters
fun WorkspaceViewModel.resizeTextureAsset(textureId: String, newSize: Int) {
    mutateTextureAsset(textureId, "Resized texture to ${newSize}px") {
        TextureAssetManager.resizeTexture(it, newSize, newSize, bilinear = true)
    }
}

fun WorkspaceViewModel.cropTextureCenter(textureId: String, fraction: Float = 0.75f) {
    mutateTextureAsset(textureId, "Cropped texture") { tex ->
        val cw = (tex.width * fraction).toInt().coerceAtLeast(16)
        val ch = (tex.height * fraction).toInt().coerceAtLeast(16)
        TextureAssetManager.cropTexture(tex, (tex.width - cw) / 2, (tex.height - ch) / 2, cw, ch)
    }
}

fun WorkspaceViewModel.flipTextureAsset(textureId: String, horizontal: Boolean) {
    mutateTextureAsset(textureId, if (horizontal) "Flipped texture H" else "Flipped texture V") {
        TextureAssetManager.flipTexture(it, horizontal)
    }
}

fun WorkspaceViewModel.rotateTextureAsset90(textureId: String, clockwise: Boolean = true) {
    mutateTextureAsset(textureId, "Rotated texture 90°") { TextureAssetManager.rotateTexture90(it, clockwise) }
}

fun WorkspaceViewModel.adjustTextureColors(
    textureId: String,
    brightness: Float,
    contrast: Float,
    saturation: Float,
    hueShiftDeg: Float
) {
    mutateTextureAsset(textureId, "Adjusted texture color") {
        Texture2DEditorEngine.adjustColor(it, brightness, contrast, saturation, hueShiftDeg)
    }
}

fun WorkspaceViewModel.invertTextureColors(textureId: String) {
    mutateTextureAsset(textureId, "Inverted texture colors") { Texture2DEditorEngine.invertColors(it) }
}

fun WorkspaceViewModel.blurTextureAsset(textureId: String, radius: Int = 2) {
    mutateTextureAsset(textureId, "Applied texture blur") { Texture2DEditorEngine.applyBoxBlur(it, radius) }
}

fun WorkspaceViewModel.sharpenTextureAsset(textureId: String, amount: Float = 0.7f) {
    mutateTextureAsset(textureId, "Applied texture sharpen") { Texture2DEditorEngine.applySharpen(it, amount) }
}

fun WorkspaceViewModel.packOrmTextureForMaterial(matId: String, resolution: Int = 512) {
    val scene = _shell.value.project?.state3D ?: return
    val mat = scene.materials.firstOrNull { it.id == matId } ?: return
    val texMap = scene.textures.associateBy { it.id }
    val orm = MaterialPresetsAndWorkflows.packOrmTexture(
        name = "${mat.name}_ORM",
        aoTex = mat.textureIdFor(TextureMapChannel.AMBIENT_OCCLUSION)?.let { texMap[it] },
        roughTex = mat.textureIdFor(TextureMapChannel.ROUGHNESS)?.let { texMap[it] },
        metalTex = mat.textureIdFor(TextureMapChannel.METALLIC)?.let { texMap[it] },
        defaultAo = 1f,
        defaultRoughness = mat.roughness,
        defaultMetallic = mat.metallic,
        targetWidth = resolution,
        targetHeight = resolution
    )
    mutateProject(statusMsg = "Packed ORM texture '${orm.name}'") { doc ->
        val nextMats = doc.state3D.materials.map { m ->
            if (m.id != matId) m
            else m.copy(textureBindings = m.textureBindings + (TextureMapChannel.ROUGHNESS to TextureMapSlotBinding(TextureMapChannel.ROUGHNESS, orm.id)))
        }
        doc.copy(state3D = doc.state3D.copy(textures = doc.state3D.textures + orm, materials = nextMats))
    }
    selectActiveTexture(orm.id)
    bumpMaterialRevision()
}

// =========================================================================
// 3D SURFACE PAINTING, 2D PAINTING & TILE-PATCH UNDO/REDO
// =========================================================================

fun WorkspaceViewModel.onTexturePaintTap3D(tapX: Float, tapY: Float, viewW: Float, viewH: Float) {
    onTexturePaintDrag3D(tapX, tapY, viewW, viewH, phase = 0)
    onTexturePaintDrag3D(tapX, tapY, viewW, viewH, phase = 2)
}

fun WorkspaceViewModel.onTexturePaintDrag3D(
    pointerX: Float,
    pointerY: Float,
    viewW: Float,
    viewH: Float,
    phase: Int
) {
    if (phase == 2) {
        lastPaintPointerX = null
        lastPaintPointerY = null
        return
    }
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val targetObj = scene.objects.firstOrNull { it.id in ui.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH && it.isVisible }
        ?: return

    val texId = ui.paintSettings.activeTextureId
        ?: ui.selectedTextureId
        ?: scene.materials.firstOrNull { it.id == targetObj.materialId }?.textureIdFor(ui.paintSettings.targetChannel)
        ?: scene.textures.firstOrNull()?.id

    val tex = texId?.let { id -> scene.textures.firstOrNull { it.id == id } } ?: run {
        ensureActivePaintTextureIfMissing()
        val refreshed = _shell.value.project?.state3D ?: return
        val newId = _ui3D.value.paintSettings.activeTextureId ?: return
        refreshed.textures.firstOrNull { it.id == newId } ?: return
    }

    val prevX = if (phase == 0) pointerX else (lastPaintPointerX ?: pointerX)
    val prevY = if (phase == 0) pointerY else (lastPaintPointerY ?: pointerY)
    lastPaintPointerX = pointerX
    lastPaintPointerY = pointerY

    val stampTex = ui.paintSettings.stampTextureId?.let { sid -> scene.textures.firstOrNull { it.id == sid } }
    val outcome = TexturePaintingEngine.paintOnMeshSurface(
        obj = targetObj,
        allObjects = scene.objects,
        texture = tex,
        cam = _liveCamera3D.value,
        origin = _worldTelemetry.value.worldOrigin,
        maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
        pointerX = pointerX,
        pointerY = pointerY,
        prevPointerX = prevX,
        prevPointerY = prevY,
        viewW = viewW,
        viewH = viewH,
        settings = ui.paintSettings,
        selectedFaces = ui.selectedFaces,
        selectedIslandIds = ui.uvSelection.selectedIslandIds,
        stampTex = stampTex
    ) ?: return

    commitPaintOutcome(outcome, tex.id)
}

fun WorkspaceViewModel.paintTexture2DStroke(
    uStart: Float,
    vStart: Float,
    uEnd: Float,
    vEnd: Float
) {
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val texId = ui.paintSettings.activeTextureId ?: ui.selectedTextureId ?: scene.textures.firstOrNull()?.id ?: return
    val tex = scene.textures.firstOrNull { it.id == texId } ?: return
    val stampTex = ui.paintSettings.stampTextureId?.let { sid -> scene.textures.firstOrNull { it.id == sid } }
    val outcome = TexturePaintingEngine.paintOnTexture2D(
        texture = tex,
        uStart = uStart,
        vStart = vStart,
        uEnd = uEnd,
        vEnd = vEnd,
        settings = ui.paintSettings,
        stampTex = stampTex
    )
    commitPaintOutcome(outcome, tex.id)
}

private fun WorkspaceViewModel.commitPaintOutcome(outcome: TexturePaintingEngine.PaintOutcome, texId: String) {
    outcome.patch?.let { paintUndoStack.recordPatch(it) }
    mutateProject(recordUndo = false, isContinuous = true) { doc ->
        doc.copy(state3D = doc.state3D.copy(
            textures = doc.state3D.textures.map { if (it.id == texId) outcome.updatedTexture else it }
        ))
    }
    _ui3D.update {
        it.copy(
            paintStrokeCanUndo = paintUndoStack.canUndo,
            paintStrokeCanRedo = paintUndoStack.canRedo,
            lastPaintHitInfo = "UV (${String.format(Locale.US, "%.2f", outcome.hitUvU)}, ${String.format(Locale.US, "%.2f", outcome.hitUvV)})"
        )
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.undoPaintStroke() {
    val scene = _shell.value.project?.state3D ?: return
    val nextTex = paintUndoStack.popUndo(scene.textures) ?: return
    mutateProject(recordUndo = false, statusMsg = "Undid paint stroke") { doc ->
        doc.copy(state3D = doc.state3D.copy(textures = nextTex))
    }
    _ui3D.update {
        it.copy(paintStrokeCanUndo = paintUndoStack.canUndo, paintStrokeCanRedo = paintUndoStack.canRedo)
    }
    bumpMaterialRevision()
}

fun WorkspaceViewModel.redoPaintStroke() {
    val scene = _shell.value.project?.state3D ?: return
    val nextTex = paintUndoStack.popRedo(scene.textures) ?: return
    mutateProject(recordUndo = false, statusMsg = "Redid paint stroke") { doc ->
        doc.copy(state3D = doc.state3D.copy(textures = nextTex))
    }
    _ui3D.update {
        it.copy(paintStrokeCanUndo = paintUndoStack.canUndo, paintStrokeCanRedo = paintUndoStack.canRedo)
    }
    bumpMaterialRevision()
}

// =========================================================================
// TEXTURE BAKING ENGINE (ASYNC JOB WITH PROGRESS & CANCEL)
// =========================================================================

fun WorkspaceViewModel.updateBakeSettings(fn: (TextureBakeSettings) -> TextureBakeSettings) {
    _ui3D.update { it.copy(bakeSettings = fn(it.bakeSettings)) }
}

fun WorkspaceViewModel.startTextureBakeJob() {
    val scene = _shell.value.project?.state3D ?: return
    val ui = _ui3D.value
    val targetObj = scene.objects.firstOrNull { it.id in ui.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH && it.isVisible }
        ?: run {
            _shell.update { it.copy(statusHint = "Select a mesh object to bake textures") }
            return
        }

    if (ui.bakeSettings.selectedChannels.isEmpty()) {
        _shell.update { it.copy(statusHint = "Select at least one bake channel") }
        return
    }

    bakeBackgroundJob?.cancel()
    _ui3D.update { it.copy(bakeJobActive = true, bakeJobProgress = 0.05f, bakeJobMessage = "Preparing UVs & scene…") }

    val settings = ui.bakeSettings
    val highPoly = settings.highPolySourceObjectId?.let { hid -> scene.objects.firstOrNull { it.id == hid } }
    val matsById = scene.materials.associateBy { it.id }
    val texById = scene.textures.associateBy { it.id }

    bakeBackgroundJob = viewModelScope.launch(Dispatchers.Default) {
        val result = TextureBakingEngine.bakeTexturesForObject(
            obj = targetObj,
            materialsById = matsById,
            texturesById = texById,
            settings = settings,
            highPolySource = highPoly,
            shouldCancel = { !_ui3D.value.bakeJobActive },
            onProgress = { pct, msg ->
                _ui3D.update { it.copy(bakeJobProgress = pct, bakeJobMessage = msg) }
            }
        )

        withContext(Dispatchers.Main) {
            if (result.bakedTextures.isEmpty()) {
                _ui3D.update { it.copy(bakeJobActive = false, bakeJobProgress = 0f, bakeJobMessage = result.summary) }
                _shell.update { it.copy(statusHint = result.summary) }
                return@withContext
            }

            val bakedList = buildList {
                addAll(result.bakedTextures.values)
                result.packedOrmTexture?.let { add(it) }
            }
            val bakedIds = bakedList.map { it.id }.toSet()

            mutateProject(statusMsg = result.summary) { doc ->
                val activeMatId = targetObj.materialId ?: doc.state3D.materials.firstOrNull()?.id
                var nextMats = doc.state3D.materials
                var nextObjs = doc.state3D.objects
                val targetMatId = activeMatId ?: run {
                    val created = MaterialSlot3D(id = "mat_baked_${targetObj.id}", name = "${targetObj.name}_BakedMat")
                    nextMats = nextMats + created
                    nextObjs = nextObjs.map { if (it.id == targetObj.id) it.copy(materialId = created.id) else it }
                    created.id
                }
                nextMats = nextMats.map { m ->
                    if (m.id != targetMatId) m
                    else {
                        val added = result.bakedTextures.entries.associate { (bakeCh, tex) ->
                            bakeCh.outputChannel to TextureMapSlotBinding(bakeCh.outputChannel, tex.id)
                        }
                        m.copy(textureBindings = m.textureBindings + added)
                    }
                }
                val remTex = doc.state3D.textures.filterNot { it.id in bakedIds }
                doc.copy(state3D = doc.state3D.copy(textures = remTex + bakedList, materials = nextMats, objects = nextObjs))
            }
            _ui3D.update {
                it.copy(
                    bakeJobActive = false,
                    bakeJobProgress = 1f,
                    bakeJobMessage = result.summary,
                    lastBakeReport = buildString {
                        append(result.summary)
                        if (result.uvValidationWarnings.isNotEmpty()) {
                            append("\n").append(result.uvValidationWarnings.joinToString("\n"))
                        }
                    },
                    selectedTextureId = bakedList.firstOrNull()?.id ?: it.selectedTextureId
                )
            }
            bumpMaterialRevision()
        }
    }
}

fun WorkspaceViewModel.cancelTextureBakeJob() {
    _ui3D.update { it.copy(bakeJobActive = false, bakeJobMessage = "Cancelling bake…") }
    bakeBackgroundJob?.cancel()
}
