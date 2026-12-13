package com.heaven.editor.studio.android.ui.viewmodel

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.uv.*
import java.util.Locale

/**
 * Pure stateless coordinator for Phase 4 UV Mapping, Unwrapping, Seam Editing,
 * Island Management, Packing, Texel Density, Symmetry, Validation, and Multi-Object UV workflows.
 */
data class UvOperationOutcome(
    val updatedObject: SceneObject3D,
    val nextSelection: UvSelectionState? = null,
    val report: UvValidationReport? = null,
    val statusMessage: String
)

object Workspace3DUvController {

    fun resolveTargetMeshObject(scene: Workspace3DDocument, ui3D: Workspace3DUiState): SceneObject3D? {
        val selected = scene.objects.firstOrNull { it.id in ui3D.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        return selected ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH && it.isVisible }
    }

    fun resolveSelectedMeshObjects(scene: Workspace3DDocument, ui3D: Workspace3DUiState): List<SceneObject3D> {
        val selected = scene.objects.filter { it.id in ui3D.selectedObjectIds && it.kind == ObjectKind3D.MESH }
        if (selected.isNotEmpty()) return selected
        return scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH && it.isVisible }?.let { listOf(it) } ?: emptyList()
    }

    fun ensureObjectUvInitialized(obj: SceneObject3D): SceneObject3D {
        if (obj.kind != ObjectKind3D.MESH) return obj
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        return if (ensured == obj.uvData) obj else UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, ensured)
    }

    fun runUnwrap(
        obj: SceneObject3D,
        method: UvUnwrapMethod,
        smartSettings: SmartUvSettings,
        projectionSettings: UvProjectionSettings,
        packingSettings: UvPackingSettings,
        camera: Camera3DState,
        selectedFacesOnly: Set<Int>? = null,
        onProgress: ((Float, String) -> Unit)? = null
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val targetFaces = selectedFacesOnly?.takeIf { it.isNotEmpty() }
        val (newMap, newSeams) = AutomaticUVUnwrapper.unwrap(
            mesh = mesh,
            uvData = ensured,
            method = method,
            smartSettings = smartSettings,
            projectionSettings = projectionSettings,
            packingSettings = packingSettings,
            camera = camera,
            objTransform = obj.transform,
            targetFaces = targetFaces,
            onProgress = onProgress
        )
        val updatedUv = UVMappingEngine.replaceActiveMap(ensured, newMap).copy(
            seamEdges = newSeams,
            invalidatedFaces = IntArray(0),
            needsReunwrapWarning = false,
            invalidationReason = ""
        )
        val updatedObj = UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, updatedUv)
        val scope = if (targetFaces != null) "${targetFaces.size} face(s)" else "full mesh"
        return UvOperationOutcome(
            updatedObject = updatedObj,
            statusMessage = "${method.shortLabel} unwrapped $scope (${newMap.islands.size} islands)"
        )
    }

    fun buildUnwrapPreview(
        obj: SceneObject3D,
        method: UvUnwrapMethod,
        smartSettings: SmartUvSettings,
        projectionSettings: UvProjectionSettings,
        packingSettings: UvPackingSettings,
        camera: Camera3DState,
        selectedFacesOnly: Set<Int>? = null,
        onProgress: ((Float, String) -> Unit)? = null
    ): UvPreviewSnapshot {
        val mesh = EditableMesh.fromSceneObject(obj)
        val outcome = runUnwrap(obj, method, smartSettings, projectionSettings, packingSettings, camera, selectedFacesOnly, onProgress)
        val previewData = outcome.updatedObject.uvData!!
        val active = previewData.activeMap!!
        val metrics = UVDistortionAnalyzer.analyze(mesh, active)
        return UvPreviewSnapshot(
            objectId = obj.id,
            label = method.label,
            previousUvData = obj.uvData,
            previewUvData = previewData,
            islandCount = active.islands.size,
            coveragePercent = metrics.uvCoveragePercent,
            averageStretch = metrics.averageStretch
        )
    }

    fun applySpecializedPreset(
        obj: SceneObject3D,
        preset: UvSpecializedPreset,
        onProgress: ((Float, String) -> Unit)? = null
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val (updatedUv, presetSummary) = AutomaticUVUnwrapper.applySpecializedPreset(mesh, ensured, preset, onProgress)
        val updatedObj = UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, updatedUv)
        val active = updatedUv.activeMap
        val detail = presetSummary.ifBlank {
            if (preset == UvSpecializedPreset.GAME_LIGHTMAP) {
                "Lightmap UV1 created (${active?.islands?.size ?: 0} non-overlapping islands)"
            } else {
                "Preset ${preset.label} applied (${active?.islands?.size ?: 0} islands, ${active?.textureWidth ?: preset.defaultResolution}px)"
            }
        }
        return UvOperationOutcome(updatedObj, statusMessage = detail)
    }

    fun createUvMap(obj: SceneObject3D, name: String?, purpose: UvMapPurpose, resolution: Int): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = if (purpose == UvMapPurpose.LIGHTMAP) {
            UVMappingEngine.createLightmapUvMap(mesh, ensured, resolution = resolution.coerceAtMost(1024))
        } else {
            UVMappingEngine.createUvMap(mesh, ensured, name = name, purpose = purpose, resolution = resolution)
        }
        val activeName = next.activeMap?.name ?: "UVMap"
        return UvOperationOutcome(
            updatedObject = UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            nextSelection = UvSelectionState(),
            statusMessage = "Created UV map '$activeName'"
        )
    }

    fun renameUvMap(obj: SceneObject3D, mapId: String, newName: String): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = UVMappingEngine.renameUvMap(ensured, mapId, newName)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "Renamed UV map to '${newName.trim()}'"
        )
    }

    fun duplicateUvMap(obj: SceneObject3D, mapId: String): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = UVMappingEngine.duplicateUvMap(ensured, mapId)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "Duplicated UV map '${next.activeMap?.name ?: ""}'"
        )
    }

    fun deleteUvMap(obj: SceneObject3D, mapId: String): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        if (ensured.maps.size <= 1) {
            return UvOperationOutcome(obj, statusMessage = "Cannot delete the last UV map")
        }
        val next = UVMappingEngine.deleteUvMap(ensured, mapId)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            nextSelection = UvSelectionState(),
            statusMessage = "Deleted UV map (${next.maps.size} remaining)"
        )
    }

    fun setActiveUvMap(obj: SceneObject3D, mapId: String): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = UVMappingEngine.setActiveUvMap(ensured, mapId)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            nextSelection = UvSelectionState(),
            statusMessage = "Active UV map: ${next.activeMap?.name ?: "UVMap"}"
        )
    }

    fun toggleUvMapVisibility(obj: SceneObject3D, mapId: String): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = UVMappingEngine.toggleUvMapVisibility(ensured, mapId)
        val m = next.maps.firstOrNull { it.id == mapId }
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "${m?.name ?: "UVMap"} ${if (m?.isVisible == true) "visible" else "hidden"}"
        )
    }

    fun markOrClearSeams(
        obj: SceneObject3D,
        edges: Set<Long>,
        clear: Boolean,
        mirrorSymmetry: Boolean,
        symmetryAxis: UvSymmetryAxis
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = if (clear) {
            SeamManagementSystem.clearSeams(ensured, edges, mesh, mirrorSymmetry, symmetryAxis)
        } else {
            SeamManagementSystem.markSeams(ensured, edges, mesh, mirrorSymmetry, symmetryAxis)
        }
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "${if (clear) "Cleared" else "Marked"} seam(s) · ${next.seamEdges.size} total"
        )
    }

    fun clearAllSeams(obj: SceneObject3D): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val next = SeamManagementSystem.clearAllSeams(ensured)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "Cleared all UV seams"
        )
    }

    fun autoSuggestSeams(
        obj: SceneObject3D,
        angleThresholdDeg: Float,
        sensitivity: Float,
        symmetricX: Boolean
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val seams = SeamManagementSystem.suggestAutoSeams(
            mesh = mesh,
            angleThresholdDeg = angleThresholdDeg,
            sensitivity = sensitivity,
            preferBackSideCut = true,
            symmetricX = symmetricX
        )
        val next = ensured.copy(seamEdges = seams.toLongArray())
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next),
            statusMessage = "Auto-generated ${seams.size} UV seam edges"
        )
    }

    fun transformActiveMap(
        obj: SceneObject3D,
        label: String,
        block: (EditableMesh, UvMapData) -> UvMapData
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val active = ensured.activeMap ?: return UvOperationOutcome(obj, statusMessage = "No active UV map")
        val nextMap = block(mesh, active)
        val nextData = UVMappingEngine.replaceActiveMap(ensured, nextMap)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, nextData),
            statusMessage = label
        )
    }

    fun packIslands(
        obj: SceneObject3D,
        settings: UvPackingSettings,
        selectedIslandIds: Set<String>
    ): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val active = ensured.activeMap ?: return UvOperationOutcome(obj, statusMessage = "No active UV map")
        val res = UVPackingEngine.packIslands(mesh, active, settings, selectedIslandIds)
        val nextData = UVMappingEngine.replaceActiveMap(ensured, res.uvMap)
        return UvOperationOutcome(
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, nextData),
            statusMessage = "Packed ${res.packedIslandCount} island(s) · ${String.format(Locale.US, "%.1f", res.coveragePercent)}% coverage (UDIM ${res.usedUdimTiles.joinToString(",")})"
        )
    }

    fun validateObject(obj: SceneObject3D): UvValidationReport {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        return UVValidationEngine.validate(obj.id, mesh, ensured)
    }

    fun autoFixObject(obj: SceneObject3D, allowRemoveIntentionalOverlaps: Boolean): UvOperationOutcome {
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val (fixed, actions) = UVValidationEngine.autoFixSafe(mesh, ensured, allowRemoveIntentionalOverlaps)
        val updated = UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, fixed)
        val report = UVValidationEngine.validate(obj.id, mesh, fixed)
        return UvOperationOutcome(
            updatedObject = updated,
            report = report,
            statusMessage = actions.firstOrNull() ?: "Auto-Fix completed (score ${report.score}/100)"
        )
    }
}
