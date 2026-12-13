package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.UniversalMesh
import com.heaven.editor.studio.android.io.UniversalScene3D
import com.heaven.editor.studio.android.io.UniversalUvChannel
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Core UV Map Management, Multi-UV channel CRUD, and Phase 5 prep metadata.
 */
object UVMappingEngine {

    /**
     * Ensures a mesh has valid per-face-corner [MeshUvData].
     * Reuses existing [MeshUvData] if valid; migrates flat per-vertex [EditableMesh.uvs]
     * when present; otherwise builds a clean initial Box/Cubic UV map so every mesh is editable.
     */
    fun ensureUvData(mesh: EditableMesh, existing: MeshUvData? = null): MeshUvData {
        if (existing != null && existing.maps.isNotEmpty()) {
            val active = existing.activeMap ?: existing.maps.first()
            if (active.faceCount == mesh.faces.size) {
                val rebuilt = if (active.islands.isEmpty() && active.uvVertexCount > 0) {
                    val r = UVIslandManager.rebuildIslands(mesh, active)
                    existing.copy(
                        maps = existing.maps.map { if (it.id == r.id) r else it },
                        activeMapId = r.id
                    )
                } else existing.copy(activeMapId = active.id)
                return rebuilt
            }
        }

        val initialMap = if (mesh.uvs.size == mesh.vertices.size && mesh.vertices.isNotEmpty() && mesh.faces.isNotEmpty()) {
            val coords = FloatArray(mesh.uvs.size * 2)
            for (i in mesh.uvs.indices) {
                coords[i * 2] = mesh.uvs[i].first.takeIf { it.isFinite() } ?: 0f
                coords[i * 2 + 1] = mesh.uvs[i].second.takeIf { it.isFinite() } ?: 0f
            }
            val counts = IntArray(mesh.faces.size) { mesh.faces[it].size }
            val total = counts.sum()
            val indices = IntArray(total)
            var cursor = 0
            for (poly in mesh.faces) {
                for (vi in poly) indices[cursor++] = vi
            }
            val raw = UvMapData(
                id = "uv_0",
                name = "UVMap",
                channelIndex = 0,
                purpose = UvMapPurpose.MATERIAL,
                uvCoords = coords,
                faceUvCounts = counts,
                faceUvIndices = indices,
                lastUnwrapMethod = "Imported / Base"
            )
            UVIslandManager.rebuildIslands(mesh, raw)
        } else {
            val empty = UvMapData(
                id = "uv_0",
                name = "UVMap",
                channelIndex = 0,
                purpose = UvMapPurpose.MATERIAL,
                uvCoords = FloatArray(0),
                faceUvCounts = IntArray(0),
                faceUvIndices = IntArray(0)
            )
            if (mesh.faces.isNotEmpty()) {
                UVProjectionSystem.projectBoxCubic(mesh, empty, UvProjectionSettings())
            } else empty
        }

        val base = existing ?: MeshUvData()
        return base.copy(
            maps = listOf(initialMap),
            activeMapId = initialMap.id
        )
    }

    fun createUvMap(
        mesh: EditableMesh,
        uvData: MeshUvData,
        name: String? = null,
        purpose: UvMapPurpose = UvMapPurpose.MATERIAL,
        resolution: Int = 1024,
        initializeWithProjection: Boolean = true
    ): MeshUvData {
        val ensured = if (uvData.maps.isEmpty()) ensureUvData(mesh, uvData) else uvData
        val nextIdx = (ensured.maps.maxOfOrNull { it.channelIndex } ?: -1) + 1
        val finalName = name?.trim()?.takeIf { it.isNotEmpty() } ?: when (purpose) {
            UvMapPurpose.LIGHTMAP -> "LightmapUV"
            UvMapPurpose.ATLAS -> "AtlasUV_$nextIdx"
            UvMapPurpose.DECAL -> "DecalUV_$nextIdx"
            else -> "UVMap.$nextIdx"
        }
        val id = "uv_${nextIdx}_${System.nanoTime() and 0xFFFF}"
        val blank = UvMapData(
            id = id,
            name = finalName,
            channelIndex = nextIdx,
            purpose = purpose,
            textureWidth = resolution,
            textureHeight = resolution,
            uvCoords = FloatArray(0),
            faceUvCounts = IntArray(mesh.faces.size) { mesh.faces[it].size },
            faceUvIndices = IntArray(mesh.faces.sumOf { it.size }) { -1 },
            lastUnwrapMethod = if (initializeWithProjection) "Box Projection" else "Empty"
        )
        val built = if (initializeWithProjection && mesh.faces.isNotEmpty()) {
            UVProjectionSystem.projectBoxCubic(mesh, blank, UvProjectionSettings())
        } else blank

        return ensured.copy(
            maps = ensured.maps + built,
            activeMapId = built.id,
            lightmapMapId = if (purpose == UvMapPurpose.LIGHTMAP) built.id else ensured.lightmapMapId
        )
    }

    fun createLightmapUvMap(
        mesh: EditableMesh,
        uvData: MeshUvData,
        resolution: Int = 512,
        margin: Float = 0.032f
    ): MeshUvData {
        val ensured = if (uvData.maps.isEmpty()) ensureUvData(mesh, uvData) else uvData
        val existingLm = ensured.maps.firstOrNull { it.id == ensured.lightmapMapId || it.purpose == UvMapPurpose.LIGHTMAP }
        val targetId: String
        val withMap: MeshUvData
        if (existingLm != null) {
            targetId = existingLm.id
            withMap = ensured
        } else {
            val created = createUvMap(mesh, ensured, name = "LightmapUV", purpose = UvMapPurpose.LIGHTMAP, resolution = resolution, initializeWithProjection = false)
            targetId = created.activeMapId
            withMap = created
        }
        val lmTemplate = withMap.maps.first { it.id == targetId }.copy(
            textureWidth = resolution,
            textureHeight = resolution,
            purpose = UvMapPurpose.LIGHTMAP,
            intentionalOverlapIslandIds = emptySet()
        )
        val smartSettings = SmartUvSettings(
            angleThresholdDeg = 55f,
            islandMargin = margin,
            seamSensitivity = 0.6f,
            resolution = resolution,
            useExistingSeams = false
        )
        val (smartMap, _) = AutomaticUVUnwrapper.smartUvProject(mesh, withMap, lmTemplate, smartSettings)
        val packed = UVPackingEngine.packIslands(
            mesh, smartMap,
            UvPackingSettings(
                textureResolution = resolution,
                islandMargin = margin,
                pixelPadding = 4,
                allowRotation = true,
                allowScaling = true,
                efficiency = UvPackingEfficiency.HIGH
            )
        ).uvMap.copy(
            purpose = UvMapPurpose.LIGHTMAP,
            intentionalOverlapIslandIds = emptySet(),
            lastUnwrapMethod = "Lightmap UV (Non-Overlapping)"
        )
        return withMap.copy(
            maps = withMap.maps.map { if (it.id == targetId) packed else it },
            activeMapId = targetId,
            lightmapMapId = targetId
        )
    }

    fun renameUvMap(uvData: MeshUvData, mapId: String, newName: String): MeshUvData {
        val clean = newName.trim().take(48)
        if (clean.isEmpty()) return uvData
        return uvData.copy(maps = uvData.maps.map { if (it.id == mapId) it.copy(name = clean) else it })
    }

    fun duplicateUvMap(uvData: MeshUvData, mapId: String): MeshUvData {
        val src = uvData.maps.firstOrNull { it.id == mapId } ?: return uvData
        val nextIdx = (uvData.maps.maxOfOrNull { it.channelIndex } ?: 0) + 1
        val copy = src.copy(
            id = "uv_${nextIdx}_${System.nanoTime() and 0xFFFF}",
            name = "${src.name} Copy",
            channelIndex = nextIdx,
            uvCoords = src.uvCoords.copyOf(),
            faceUvCounts = src.faceUvCounts.copyOf(),
            faceUvIndices = src.faceUvIndices.copyOf(),
            pinnedUvVertices = src.pinnedUvVertices.copyOf(),
            revision = 1L
        )
        return uvData.copy(maps = uvData.maps + copy, activeMapId = copy.id)
    }

    fun deleteUvMap(uvData: MeshUvData, mapId: String): MeshUvData {
        if (uvData.maps.size <= 1) return uvData
        val remaining = uvData.maps.filter { it.id != mapId }
            .mapIndexed { idx, m -> m.copy(channelIndex = idx) }
        val nextActive = if (uvData.activeMapId == mapId) remaining.first().id else uvData.activeMapId
        val nextLm = if (uvData.lightmapMapId == mapId) remaining.firstOrNull { it.purpose == UvMapPurpose.LIGHTMAP }?.id else uvData.lightmapMapId
        return uvData.copy(maps = remaining, activeMapId = nextActive, lightmapMapId = nextLm)
    }

    fun setActiveUvMap(uvData: MeshUvData, mapId: String): MeshUvData {
        if (uvData.maps.none { it.id == mapId }) return uvData
        return uvData.copy(activeMapId = mapId)
    }

    fun toggleUvMapVisibility(uvData: MeshUvData, mapId: String): MeshUvData =
        uvData.copy(maps = uvData.maps.map { if (it.id == mapId) it.copy(isVisible = !it.isVisible) else it })

    fun setMapResolution(mesh: EditableMesh, uvData: MeshUvData, mapId: String, width: Int, height: Int = width): MeshUvData {
        val w = width.coerceIn(64, 8192); val h = height.coerceIn(64, 8192)
        return uvData.copy(maps = uvData.maps.map { m ->
            if (m.id == mapId) UVIslandManager.rebuildIslands(mesh, m.copy(textureWidth = w, textureHeight = h, revision = m.revision + 1))
            else m
        })
    }

    fun setPreviewTextureLabel(uvData: MeshUvData, mapId: String, label: String): MeshUvData =
        uvData.copy(maps = uvData.maps.map { if (it.id == mapId) it.copy(previewTextureLabel = label.trim().take(48)) else it })

    fun setIntentionalOverlap(uvData: MeshUvData, mapId: String, islandIds: Set<String>, intentional: Boolean): MeshUvData =
        uvData.copy(maps = uvData.maps.map { m ->
            if (m.id != mapId) m else {
                val next = if (intentional) m.intentionalOverlapIslandIds + islandIds else m.intentionalOverlapIslandIds - islandIds
                m.copy(intentionalOverlapIslandIds = next, revision = m.revision + 1)
            }
        })

    fun replaceActiveMap(uvData: MeshUvData, updated: UvMapData): MeshUvData =
        uvData.copy(maps = uvData.maps.map { if (it.id == updated.id) updated else it })

    fun bakePhase5PrepInfo(mesh: EditableMesh, uvData: MeshUvData): UvPhase5BakePrepInfo {
        val map = uvData.activeMap ?: ensureUvData(mesh, uvData).activeMap!!
        val metrics = UVDistortionAnalyzer.analyze(mesh, map)
        val lm = uvData.maps.firstOrNull { it.id == uvData.lightmapMapId || it.purpose == UvMapPurpose.LIGHTMAP }
        val lmReady = if (lm != null) {
            UVValidationEngine.validate("prep", mesh, uvData, lm).isLightmapReady
        } else {
            metrics.overlappingFaces.isEmpty() && metrics.intentionalOverlapFaces.isEmpty() &&
                metrics.perFaceOutOfBounds.none { it } && metrics.perFaceMissing.none { it }
        }
        val hasOverlap = metrics.overlappingFaces.isNotEmpty()
        val hasOob = metrics.perFaceOutOfBounds.any { it }
        val hasMissing = metrics.perFaceMissing.any { it }
        return UvPhase5BakePrepInfo(
            activeMapName = map.name,
            activeChannelIndex = map.channelIndex,
            lightmapMapName = lm?.name,
            textureWidth = map.textureWidth,
            textureHeight = map.textureHeight,
            bakeMarginPx = uvData.bakeMarginPx,
            coveragePercent = metrics.uvCoveragePercent,
            averageTexelDensity = metrics.averageTexelDensity,
            hasUnintendedOverlaps = hasOverlap,
            hasOutOfBounds = hasOob,
            hasMissingUvs = hasMissing,
            readyForTexturePainting = !hasMissing && !hasOob,
            readyForNormalBaking = !hasMissing && !hasOverlap,
            readyForLightmapBaking = lmReady
        )
    }

    /**
     * Generates a flat per-3D-vertex UV array (first valid corner) to keep legacy
     * [CustomMeshData.uvs] synchronized without splitting 3D vertices.
     */
    fun toFlatPerVertexUvs(mesh: EditableMesh, uvMap: UvMapData): FloatArray {
        val out = FloatArray(mesh.vertices.size * 2)
        val set = BooleanArray(mesh.vertices.size)
        val offsets = uvMap.buildFaceOffsets()
        for (fi in 0 until min(mesh.faces.size, uvMap.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            for (k in 0 until cnt) {
                val vi = poly[k]
                if (vi !in mesh.vertices.indices || set[vi]) continue
                val ui = uvMap.faceUvIndices[off + k]
                if (ui in 0 until uvMap.uvVertexCount) {
                    val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
                    if (u.isFinite() && v.isFinite()) {
                        out[vi * 2] = u; out[vi * 2 + 1] = v; set[vi] = true
                    }
                }
            }
        }
        return out
    }
}

/**
 * Multi-Object UV Workflows (Batch Unwrap, Independent Pack, Shared Atlas Pack WITHOUT Merging 3D Geometry,
 * and Cross-Object Texel Density Matching).
 */
object MultiObjectUVManager {

    fun batchUnwrap(
        objects: List<SceneObject3D>,
        method: UvUnwrapMethod,
        smartSettings: SmartUvSettings = SmartUvSettings(),
        projectionSettings: UvProjectionSettings = UvProjectionSettings(),
        packingSettings: UvPackingSettings = UvPackingSettings(),
        camera: Camera3DState = Camera3DState()
    ): List<SceneObject3D> = objects.map { obj ->
        if (obj.kind != ObjectKind3D.MESH) return@map obj
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val (newMap, newSeams) = AutomaticUVUnwrapper.unwrap(
            mesh, ensured, method, smartSettings, projectionSettings, packingSettings, camera, obj.transform
        )
        val updatedUv = UVMappingEngine.replaceActiveMap(ensured, newMap).copy(
            seamEdges = newSeams,
            invalidatedFaces = IntArray(0),
            needsReunwrapWarning = false,
            invalidationReason = ""
        )
        UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, updatedUv)
    }

    fun batchPackIndependent(
        objects: List<SceneObject3D>,
        settings: UvPackingSettings = UvPackingSettings()
    ): List<SceneObject3D> = objects.map { obj ->
        if (obj.kind != ObjectKind3D.MESH) return@map obj
        val mesh = EditableMesh.fromSceneObject(obj)
        val ensured = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val active = ensured.activeMap ?: return@map obj
        val packed = UVPackingEngine.packIslands(mesh, active, settings).uvMap
        UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, UVMappingEngine.replaceActiveMap(ensured, packed))
    }

    /**
     * Packs UV islands of multiple independent [SceneObject3D] instances into ONE shared [0, 1]^2
     * texture atlas with ZERO overlaps and WITHOUT merging their 3D meshes!
     */
    fun packSharedAtlas(
        objects: List<SceneObject3D>,
        settings: UvPackingSettings = UvPackingSettings()
    ): List<SceneObject3D> {
        val entries = ArrayList<Triple<String, EditableMesh, UvMapData>>()
        val meshes = HashMap<String, EditableMesh>()
        val datas = HashMap<String, MeshUvData>()
        for (obj in objects) {
            if (obj.kind != ObjectKind3D.MESH) continue
            val m = EditableMesh.fromSceneObject(obj)
            val d = UVMappingEngine.ensureUvData(m, obj.uvData)
            val active = d.activeMap ?: continue
            meshes[obj.id] = m
            datas[obj.id] = d
            entries += Triple(obj.id, m, active)
        }
        val packedMapById = UVPackingEngine.packSharedAtlas(entries, settings)
        return objects.map { obj ->
            val packed = packedMapById[obj.id] ?: return@map obj
            val m = meshes[obj.id]!!
            val d = datas[obj.id]!!
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, m, UVMappingEngine.replaceActiveMap(d, packed))
        }
    }

    fun matchTexelDensityAcrossObjects(
        objects: List<SceneObject3D>,
        explicitTargetDensity: Float? = null
    ): List<SceneObject3D> {
        val entries = ArrayList<Triple<String, EditableMesh, UvMapData>>()
        val meshes = HashMap<String, EditableMesh>()
        val datas = HashMap<String, MeshUvData>()
        for (obj in objects) {
            if (obj.kind != ObjectKind3D.MESH) continue
            val m = EditableMesh.fromSceneObject(obj)
            val d = UVMappingEngine.ensureUvData(m, obj.uvData)
            val active = d.activeMap ?: continue
            meshes[obj.id] = m
            datas[obj.id] = d
            entries += Triple(obj.id, m, active)
        }
        val matched = TexelDensityManager.matchAcrossObjects(entries, explicitTargetDensity)
        return objects.map { obj ->
            val u = matched[obj.id] ?: return@map obj
            UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, meshes[obj.id]!!, UVMappingEngine.replaceActiveMap(datas[obj.id]!!, u))
        }
    }
}

/**
 * Phase 2 Mesh Editing & Modeling UV Synchronization.
 * Preserves per-face-corner UVs across transforms, sculpts, extrudes, insets, subdivisions,
 * deletions, separations, joins, and warns cleanly when destructive remesh/boolean occurs.
 */
object UVMeshIntegration {

    private fun faceSignature(poly: IntArray): String = poly.sorted().joinToString(",")

    fun syncAfterEdit(
        prevMesh: EditableMesh,
        nextMesh: EditableMesh,
        prevUvData: MeshUvData?,
        operationLabel: String
    ): MeshUvData? {
        if (prevUvData == null || prevUvData.maps.isEmpty()) return null

        // Fast path: identical face topology (sculpt, grab/move/rotate/scale vertices, smooth, etc.)
        val sameTopology = prevMesh.faces.size == nextMesh.faces.size &&
            prevMesh.faces.indices.all { prevMesh.faces[it].contentEquals(nextMesh.faces[it]) }
        if (sameTopology) {
            val updatedMaps = prevUvData.maps.map { UVIslandManager.rebuildIslands(nextMesh, it) }
            return prevUvData.copy(maps = updatedMaps)
        }

        // Build lookup from old face vertex signatures & vertex-to-UV average for newly created faces
        val sigToOldFace = HashMap<String, Int>(prevMesh.faces.size * 2)
        for (fi in prevMesh.faces.indices) {
            sigToOldFace[faceSignature(prevMesh.faces[fi])] = fi
        }

        val invalidated = ArrayList<Int>()
        val syncedMaps = prevUvData.maps.map { oldMap ->
            val oldOffsets = oldMap.buildFaceOffsets()
            // Representative UV per old 3D vertex for interpolating split/subdivided/extruded corners
            val vertUvU = HashMap<Int, Float>()
            val vertUvV = HashMap<Int, Float>()
            for (fi in 0 until min(prevMesh.faces.size, oldMap.faceCount)) {
                val poly = prevMesh.faces[fi]
                val off = oldOffsets[fi]
                val cnt = min(poly.size, oldMap.faceUvCounts[fi])
                for (k in 0 until cnt) {
                    val ui = oldMap.faceUvIndices[off + k]
                    if (ui in 0 until oldMap.uvVertexCount && poly[k] !in vertUvU) {
                        val u = oldMap.uvCoords[ui * 2]; val v = oldMap.uvCoords[ui * 2 + 1]
                        if (u.isFinite() && v.isFinite()) {
                            vertUvU[poly[k]] = u; vertUvV[poly[k]] = v
                        }
                    }
                }
            }

            val newCoords = ArrayList<Float>(oldMap.uvCoords.size + 64)
            for (c in oldMap.uvCoords) newCoords.add(c)
            val newCounts = IntArray(nextMesh.faces.size) { nextMesh.faces[it].size }
            val newIndices = IntArray(newCounts.sum()) { -1 }

            // Track spatial bounds for local tangent-plane fallback on completely new faces
            var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
            for (v in nextMesh.vertices) {
                if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
                if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
                if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
            }
            val span = maxOf(maxX - minX, maxY - minY, maxZ - minZ, 1e-4f)

            var cursor = 0
            val newlyInvalid = ArrayList<Int>()
            for (fi in nextMesh.faces.indices) {
                val poly = nextMesh.faces[fi]
                val matchIdx = sigToOldFace[faceSignature(poly)]
                if (matchIdx != null && matchIdx < oldMap.faceCount && oldMap.faceUvCounts[matchIdx] == poly.size) {
                    val oldPoly = prevMesh.faces[matchIdx]
                    val oldOff = oldOffsets[matchIdx]
                    for (k in poly.indices) {
                        val v = poly[k]
                        val ok = oldPoly.indexOf(v).takeIf { it >= 0 } ?: k
                        newIndices[cursor + k] = oldMap.faceUvIndices[oldOff + ok]
                    }
                } else {
                    // Created or modified face: reuse nearest old vertex UV or project onto face tangent plane
                    newlyInvalid.add(fi)
                    val fn = nextMesh.faceNormal(fi)
                    val (uAxis, vAxis) = UVProjectionSystem.buildOrthonormalBasis(fn, 0f)
                    for (k in poly.indices) {
                        val vi = poly[k]
                        val inheritedU = vertUvU[vi]
                        val inheritedV = vertUvV[vi]
                        val u: Float
                        val v: Float
                        if (inheritedU != null && inheritedV != null && vi < prevMesh.vertices.size) {
                            // Keep continuity along shared edge vertices when close to original pos
                            val moved = (nextMesh.vertices[vi] - prevMesh.vertices[vi]).length()
                            if (moved < span * 0.05f) {
                                u = inheritedU; v = inheritedV
                            } else {
                                val p = nextMesh.vertices[vi]
                                u = ((p.dot(uAxis) / span) + 0.5f).coerceIn(0f, 1f)
                                v = ((p.dot(vAxis) / span) + 0.5f).coerceIn(0f, 1f)
                            }
                        } else {
                            val p = nextMesh.vertices[vi]
                            u = ((p.dot(uAxis) / span) + 0.5f).coerceIn(0f, 1f)
                            v = ((p.dot(vAxis) / span) + 0.5f).coerceIn(0f, 1f)
                        }
                        val ui = newCoords.size / 2
                        newCoords.add(u); newCoords.add(v)
                        newIndices[cursor + k] = ui
                    }
                }
                cursor += poly.size
            }
            if (oldMap.id == prevUvData.activeMapId) invalidated.addAll(newlyInvalid)

            val built = oldMap.copy(
                uvCoords = newCoords.toFloatArray(),
                faceUvCounts = newCounts,
                faceUvIndices = newIndices,
                revision = oldMap.revision + 1
            )
            UVIslandManager.rebuildIslands(nextMesh, UVIslandManager.compactMap(built))
        }

        // Preserve still-valid seam edges
        val validEdges = nextMesh.buildEdgeToFaces().keys
        val keptSeams = prevUvData.seamEdges.filter { it in validEdges }.toLongArray()
        val destructiveRatio = if (nextMesh.faces.isNotEmpty()) invalidated.size.toFloat() / nextMesh.faces.size else 0f
        val warn = invalidated.isNotEmpty() && (
            destructiveRatio > 0.25f ||
                operationLabel.contains("Boolean", true) ||
                operationLabel.contains("Remesh", true) ||
                operationLabel.contains("Decimate", true)
            )

        return prevUvData.copy(
            maps = syncedMaps,
            seamEdges = keptSeams,
            invalidatedFaces = invalidated.distinct().toIntArray(),
            needsReunwrapWarning = warn || invalidated.isNotEmpty(),
            invalidationReason = if (invalidated.isNotEmpty()) {
                "$operationLabel modified/added ${invalidated.size} face(s); surviving faces preserved their UVs."
            } else ""
        )
    }

    fun mergeUvDataForJoin(
        sources: List<Pair<EditableMesh, MeshUvData?>>,
        joinedMesh: EditableMesh
    ): MeshUvData? {
        if (sources.all { it.second == null }) return null
        val coords = ArrayList<Float>()
        val counts = ArrayList<Int>()
        val indices = ArrayList<Int>()
        val seams = LinkedHashSet<Long>()
        var vertBase = 0

        for ((mesh, rawUv) in sources) {
            val data = UVMappingEngine.ensureUvData(mesh, rawUv)
            val map = data.activeMap!!
            val uvBase = coords.size / 2
            for (c in map.uvCoords) coords.add(c)
            for (cnt in map.faceUvCounts) counts.add(cnt)
            for (ui in map.faceUvIndices) indices.add(if (ui >= 0) ui + uvBase else -1)
            for (ek in data.seamEdges) {
                val a = EditableMesh.edgeA(ek) + vertBase
                val b = EditableMesh.edgeB(ek) + vertBase
                seams.add(EditableMesh.edgeKey(a, b))
            }
            vertBase += mesh.vertices.size
        }

        val mergedMap = UVIslandManager.rebuildIslands(
            joinedMesh,
            UvMapData(
                id = "uv_0",
                name = "UVMap",
                channelIndex = 0,
                uvCoords = coords.toFloatArray(),
                faceUvCounts = counts.toIntArray(),
                faceUvIndices = indices.toIntArray(),
                lastUnwrapMethod = "Joined Objects"
            )
        )
        return MeshUvData(
            maps = listOf(mergedMap),
            activeMapId = mergedMap.id,
            seamEdges = seams.toLongArray()
        )
    }

    fun extractUvDataForSeparated(
        sourceMesh: EditableMesh,
        separatedMesh: EditableMesh,
        sourceUvData: MeshUvData?
    ): MeshUvData? {
        if (sourceUvData == null || sourceUvData.maps.isEmpty()) return null
        // Match separated vertices by nearest 3D position back to sourceMesh
        val sepToSrcVert = IntArray(separatedMesh.vertices.size) { -1 }
        for (i in separatedMesh.vertices.indices) {
            val p = separatedMesh.vertices[i]
            var best = -1; var bestD2 = 1e-6f
            for (j in sourceMesh.vertices.indices) {
                val d = sourceMesh.vertices[j] - p
                val d2 = d.x * d.x + d.y * d.y + d.z * d.z
                if (d2 < bestD2) { bestD2 = d2; best = j }
            }
            sepToSrcVert[i] = best
        }
        val sigToSrcFace = HashMap<String, Int>(sourceMesh.faces.size * 2)
        for (fi in sourceMesh.faces.indices) sigToSrcFace[faceSignature(sourceMesh.faces[fi])] = fi

        val maps = sourceUvData.maps.map { srcMap ->
            val offsets = srcMap.buildFaceOffsets()
            val newCounts = IntArray(separatedMesh.faces.size) { separatedMesh.faces[it].size }
            val newIndices = IntArray(newCounts.sum()) { -1 }
            var cursor = 0
            for (fi in separatedMesh.faces.indices) {
                val poly = separatedMesh.faces[fi]
                val mapped = IntArray(poly.size) { sepToSrcVert[poly[it]] }
                val srcFi = if (mapped.all { it >= 0 }) sigToSrcFace[faceSignature(mapped)] else null
                if (srcFi != null && srcFi < srcMap.faceCount && srcMap.faceUvCounts[srcFi] == poly.size) {
                    val sPoly = sourceMesh.faces[srcFi]
                    val sOff = offsets[srcFi]
                    for (k in poly.indices) {
                        val sk = sPoly.indexOf(mapped[k]).takeIf { it >= 0 } ?: k
                        newIndices[cursor + k] = srcMap.faceUvIndices[sOff + sk]
                    }
                }
                cursor += poly.size
            }
            val raw = srcMap.copy(faceUvCounts = newCounts, faceUvIndices = newIndices, revision = srcMap.revision + 1)
            UVIslandManager.rebuildIslands(separatedMesh, UVIslandManager.compactMap(raw))
        }
        return sourceUvData.copy(maps = maps, seamEdges = LongArray(0))
    }
}

/**
 * Phase 3 Skeleton & Rigging Integrity Guard.
 * Because Phase 4 stores UV seams in indexed per-face-corner loops, UV unwrapping and editing
 * NEVER splits 3D vertices, never reorders vertex indices, and never mutates bone skinning weights.
 */
data class RigUvIntegrityCheck(
    val intact: Boolean,
    val vertexCountBefore: Int,
    val vertexCountAfter: Int,
    val triangleCountBefore: Int,
    val triangleCountAfter: Int,
    val weightGroupsIntact: Boolean,
    val restPoseIntact: Boolean,
    val armatureIntact: Boolean,
    val message: String
)

object UVRiggingCompatibility {

    fun applyUvSafelyToRiggedObject(
        obj: SceneObject3D,
        mesh: EditableMesh,
        newUvData: MeshUvData
    ): SceneObject3D {
        val active = newUvData.activeMap
        val updatedCustom = if (obj.customMesh != null && active != null && obj.customMesh.vertexCount == mesh.vertices.size) {
            val flatUvs = UVMappingEngine.toFlatPerVertexUvs(mesh, active)
            obj.customMesh.copy(uvs = flatUvs)
        } else obj.customMesh

        return obj.copy(
            customMesh = updatedCustom,
            uvData = newUvData
        )
    }

    fun verifyRigIntegrity(before: SceneObject3D, after: SceneObject3D): RigUvIntegrityCheck {
        val vBefore = before.customMesh?.vertexCount ?: EditableMesh.fromSceneObject(before).vertices.size
        val vAfter = after.customMesh?.vertexCount ?: EditableMesh.fromSceneObject(after).vertices.size
        val tBefore = before.customMesh?.triangleCount ?: 0
        val tAfter = after.customMesh?.triangleCount ?: 0
        val rigBefore = before.rigBinding
        val rigAfter = after.rigBinding
        val weightsOk = (rigBefore == null && rigAfter == null) ||
            (rigBefore != null && rigAfter != null && rigBefore.vertexGroups == rigAfter.vertexGroups &&
                rigBefore.armatureObjectId == rigAfter.armatureObjectId)
        val restOk = (rigBefore == null && rigAfter == null) ||
            (rigBefore != null && rigAfter != null &&
                (rigBefore.restVertices?.contentEquals(rigAfter.restVertices) ?: (rigAfter.restVertices == null)) &&
                (rigBefore.restNormals?.contentEquals(rigAfter.restNormals) ?: (rigAfter.restNormals == null)))
        val armOk = before.armatureData == after.armatureData
        val intact = vBefore == vAfter && tBefore == tAfter && weightsOk && restOk && armOk
        val msg = if (intact) {
            "Rig integrity verified ($vAfter verts, bone weights & rest pose untouched)."
        } else {
            "Rig mismatch: verts $vBefore->$vAfter, tris $tBefore->$tAfter, weightsOk=$weightsOk, restOk=$restOk."
        }
        return RigUvIntegrityCheck(intact, vBefore, vAfter, tBefore, tAfter, weightsOk, restOk, armOk, msg)
    }
}

/**
 * Pure-Kotlin JSON + little-endian Base64 serializer for `.hstudio` project persistence.
 * Works identically on Android (API 24+) and local JVM unit tests without android.util.Base64.
 */
object UVDataSerializer {

    private fun Float.finiteD(fallback: Double = 0.0): Double = if (isFinite()) toDouble() else fallback
    private fun JSONObject.optFiniteFloat(key: String, default: Float): Float {
        val v = optDouble(key, default.toDouble())
        return if (v.isFinite()) v.toFloat() else default
    }

    fun encodeMeshUvData(uvData: MeshUvData): JSONObject {
        val mapsArr = JSONArray()
        for (m in uvData.maps) {
            val islArr = JSONArray()
            for (isl in m.islands) {
                islArr.put(
                    JSONObject()
                        .put("id", isl.id)
                        .put("name", isl.name)
                        .put("group", isl.groupName)
                        .put("faces", encodeInts(isl.faceIndices))
                        .put("uvVerts", encodeInts(isl.uvVertexIndices))
                        .put("minU", isl.minU.finiteD())
                        .put("minV", isl.minV.finiteD())
                        .put("maxU", isl.maxU.finiteD(1.0))
                        .put("maxV", isl.maxV.finiteD(1.0))
                        .put("areaUv", isl.areaUv.finiteD())
                        .put("area3D", isl.area3D.finiteD())
                        .put("td", isl.texelDensity.finiteD())
                        .put("udim", isl.udimTile)
                        .put("mirrored", isl.isMirrored)
                        .put("avgStretch", isl.averageStretch.finiteD(1.0))
                )
            }
            val intentArr = JSONArray()
            for (id in m.intentionalOverlapIslandIds) intentArr.put(id)

            mapsArr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.name)
                    .put("channelIndex", m.channelIndex)
                    .put("purpose", m.purpose.name)
                    .put("isVisible", m.isVisible)
                    .put("texW", m.textureWidth)
                    .put("texH", m.textureHeight)
                    .put("uvCoords", encodeFloats(m.uvCoords))
                    .put("faceUvCounts", encodeInts(m.faceUvCounts))
                    .put("faceUvIndices", encodeInts(m.faceUvIndices))
                    .put("pinned", encodeInts(m.pinnedUvVertices))
                    .put("islands", islArr)
                    .put("intentionalOverlap", intentArr)
                    .put("previewLabel", m.previewTextureLabel)
                    .put("lastMethod", m.lastUnwrapMethod)
                    .put("revision", m.revision)
            )
        }
        val bindObj = JSONObject()
        for ((k, v) in uvData.materialChannelBinding) bindObj.put(k, v)

        return JSONObject()
            .put("version", 1)
            .put("activeMapId", uvData.activeMapId)
            .put("maps", mapsArr)
            .put("seamEdges", encodeLongs(uvData.seamEdges))
            .put("invalidatedFaces", encodeInts(uvData.invalidatedFaces))
            .put("needsReunwrapWarning", uvData.needsReunwrapWarning)
            .put("invalidationReason", uvData.invalidationReason)
            .put("materialChannelBinding", bindObj)
            .put("bakeMarginPx", uvData.bakeMarginPx)
            .put("bakeCageExtrusion", uvData.bakeCageExtrusion.finiteD(0.05))
            .put("targetTexelDensity", uvData.targetTexelDensity.finiteD(512.0))
            .put("lightmapMapId", uvData.lightmapMapId ?: JSONObject.NULL)
    }

    fun decodeMeshUvData(obj: JSONObject): MeshUvData {
        val mapsArr = obj.optJSONArray("maps") ?: JSONArray()
        val maps = ArrayList<UvMapData>(mapsArr.length())
        for (i in 0 until mapsArr.length()) {
            val mo = mapsArr.optJSONObject(i) ?: continue
            val islArr = mo.optJSONArray("islands") ?: JSONArray()
            val islands = ArrayList<UvIslandInfo>(islArr.length())
            for (j in 0 until islArr.length()) {
                val io = islArr.optJSONObject(j) ?: continue
                islands += UvIslandInfo(
                    id = io.optString("id", "isl_${j + 1}"),
                    name = io.optString("name", "Island ${j + 1}"),
                    groupName = io.optString("group", "Default"),
                    faceIndices = decodeInts(io.optString("faces", "")),
                    uvVertexIndices = decodeInts(io.optString("uvVerts", "")),
                    minU = io.optFiniteFloat("minU", 0.0f),
                    minV = io.optFiniteFloat("minV", 0.0f),
                    maxU = io.optFiniteFloat("maxU", 1.0f),
                    maxV = io.optFiniteFloat("maxV", 1.0f),
                    areaUv = io.optFiniteFloat("areaUv", 0.0f),
                    area3D = io.optFiniteFloat("area3D", 0.0f),
                    texelDensity = io.optFiniteFloat("td", 0.0f),
                    udimTile = io.optInt("udim", 1001),
                    isMirrored = io.optBoolean("mirrored", false),
                    averageStretch = io.optFiniteFloat("avgStretch", 1.0f)
                )
            }
            val intentSet = LinkedHashSet<String>()
            val intentArr = mo.optJSONArray("intentionalOverlap")
            if (intentArr != null) {
                for (k in 0 until intentArr.length()) {
                    val s = intentArr.optString(k, "")
                    if (s.isNotEmpty()) intentSet.add(s)
                }
            }
            val purpose = runCatching { UvMapPurpose.valueOf(mo.optString("purpose", "MATERIAL")) }
                .getOrDefault(UvMapPurpose.MATERIAL)
            maps += UvMapData(
                id = mo.optString("id", "uv_$i"),
                name = mo.optString("name", "UVMap"),
                channelIndex = mo.optInt("channelIndex", i),
                purpose = purpose,
                isVisible = mo.optBoolean("isVisible", true),
                textureWidth = mo.optInt("texW", 1024),
                textureHeight = mo.optInt("texH", 1024),
                uvCoords = decodeFloats(mo.optString("uvCoords", "")),
                faceUvCounts = decodeInts(mo.optString("faceUvCounts", "")),
                faceUvIndices = decodeInts(mo.optString("faceUvIndices", "")),
                pinnedUvVertices = decodeInts(mo.optString("pinned", "")),
                islands = islands,
                intentionalOverlapIslandIds = intentSet,
                previewTextureLabel = mo.optString("previewLabel", "UV Checker 1K"),
                lastUnwrapMethod = mo.optString("lastMethod", "Loaded"),
                revision = mo.optLong("revision", 1L)
            )
        }
        val bind = LinkedHashMap<String, Int>()
        val bindObj = obj.optJSONObject("materialChannelBinding")
        if (bindObj != null) {
            val keys = bindObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                bind[k] = bindObj.optInt(k, 0)
            }
        }
        val lm = if (obj.isNull("lightmapMapId")) null else obj.optString("lightmapMapId").takeIf { it.isNotEmpty() }
        return MeshUvData(
            maps = maps,
            activeMapId = obj.optString("activeMapId", maps.firstOrNull()?.id.orEmpty()),
            seamEdges = decodeLongs(obj.optString("seamEdges", "")),
            invalidatedFaces = decodeInts(obj.optString("invalidatedFaces", "")),
            needsReunwrapWarning = obj.optBoolean("needsReunwrapWarning", false),
            invalidationReason = obj.optString("invalidationReason", ""),
            materialChannelBinding = bind,
            bakeMarginPx = obj.optInt("bakeMarginPx", 8),
            bakeCageExtrusion = obj.optFiniteFloat("bakeCageExtrusion", 0.05f),
            targetTexelDensity = obj.optFiniteFloat("targetTexelDensity", 512.0f),
            lightmapMapId = lm
        )
    }

    private fun encodeFloats(arr: FloatArray): String {
        if (arr.isEmpty()) return ""
        val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in arr) buf.putFloat(v)
        return b64Encode(buf.array())
    }

    private fun decodeFloats(s: String): FloatArray {
        if (s.isEmpty()) return FloatArray(0)
        val bytes = b64Decode(s)
        val n = bytes.size / 4
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(n) { buf.float }
    }

    private fun encodeInts(arr: IntArray): String {
        if (arr.isEmpty()) return ""
        val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in arr) buf.putInt(v)
        return b64Encode(buf.array())
    }

    private fun decodeInts(s: String): IntArray {
        if (s.isEmpty()) return IntArray(0)
        val bytes = b64Decode(s)
        val n = bytes.size / 4
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(n) { buf.int }
    }

    private fun encodeLongs(arr: LongArray): String {
        if (arr.isEmpty()) return ""
        val buf = ByteBuffer.allocate(arr.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (v in arr) buf.putLong(v)
        return b64Encode(buf.array())
    }

    private fun decodeLongs(s: String): LongArray {
        if (s.isEmpty()) return LongArray(0)
        val bytes = b64Decode(s)
        val n = bytes.size / 8
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return LongArray(n) { buf.long }
    }

    private const val B64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val B64_INV = IntArray(128) { -1 }.apply {
        for (i in B64_CHARS.indices) this[B64_CHARS[i].code] = i
    }

    private fun b64Encode(data: ByteArray): String {
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i++].toInt() and 0xFF
            val hasB1 = i < data.size
            val b1 = if (hasB1) data[i++].toInt() and 0xFF else 0
            val hasB2 = i < data.size
            val b2 = if (hasB2) data[i++].toInt() and 0xFF else 0
            sb.append(B64_CHARS[b0 ushr 2])
            sb.append(B64_CHARS[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            sb.append(if (hasB1) B64_CHARS[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            sb.append(if (hasB2) B64_CHARS[b2 and 0x3F] else '=')
        }
        return sb.toString()
    }

    private fun b64Decode(s: String): ByteArray {
        val out = ByteArray((s.length * 3) / 4 + 3)
        var o = 0; var buf = 0; var bits = 0
        for (ch in s) {
            if (ch == '=') break
            val code = ch.code
            if (code >= 128) continue
            val v = B64_INV[code]
            if (v < 0) continue
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[o++] = ((buf ushr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(o)
    }
}

/**
 * Phase 1 Universal Import/Export UV Adapter:
 * - Expands per-face-corner UV seams ONLY in exported [UniversalMesh] buffers (keeps internal rigged mesh untouched)
 * - Carries primary + extra UV channels (TEXCOORD_0..3, LayerElementUV, Collada set=0..N, USD primvars:st*)
 * - Reconstructs full [MeshUvData] on import including multi-UV channels and Lightmap channel flags
 * - Produces honest per-format [UvExportCompatibilityReport] reports
 */
data class ExpandedUvExportBuffers(
    val positions: FloatArray,
    val normals: FloatArray?,
    val colors: FloatArray?,
    val primaryUvs: FloatArray?,
    val primaryChannelName: String,
    val extraChannels: List<UniversalUvChannel>,
    val indices: IntArray,
    val jointIndices: IntArray?,
    val jointWeights: FloatArray?,
    val seamEdges: LongArray?
)

object UVImportExportAdapter {

    fun expandMeshForCornerAccurateExport(
        mesh: EditableMesh,
        uvData: MeshUvData,
        positions: FloatArray,
        normals: FloatArray?,
        colors: FloatArray?,
        jointIndices: IntArray?,
        jointWeights: FloatArray?
    ): ExpandedUvExportBuffers? {
        val maps = uvData.maps.sortedBy { it.channelIndex }
        if (maps.isEmpty() || mesh.faces.isEmpty()) return null
        val vCount = positions.size / 3
        val mapOffsets = maps.map { it.buildFaceOffsets() }

        // Deduplicate vertices by (3D vertex index, uvIndex_map0, uvIndex_map1, ...)
        val keyToNewIdx = HashMap<String, Int>(vCount * 2)
        val outPos = ArrayList<Float>(positions.size)
        val outNorm = if (normals != null && normals.size == positions.size) ArrayList<Float>(normals.size) else null
        val outCol = if (colors != null && colors.size == positions.size) ArrayList<Float>(colors.size) else null
        val outJointIdx = if (jointIndices != null && jointIndices.size == vCount * 4) ArrayList<Int>(jointIndices.size) else null
        val outJointWt = if (jointWeights != null && jointWeights.size == vCount * 4) ArrayList<Float>(jointWeights.size) else null
        val outUvLists = Array(maps.size) { ArrayList<Float>(vCount * 2) }
        val outIndices = ArrayList<Int>(mesh.faces.size * 6)

        val keyBuilder = StringBuilder(32)
        for (fi in mesh.faces.indices) {
            val poly = mesh.faces[fi]
            if (poly.size < 3) continue
            val cornerNewIdx = IntArray(poly.size)
            for (k in poly.indices) {
                val vi = poly[k]
                if (vi !in 0 until vCount) {
                    cornerNewIdx[k] = 0; continue
                }
                keyBuilder.setLength(0)
                keyBuilder.append(vi)
                val uvIdxPerMap = IntArray(maps.size)
                for (mi in maps.indices) {
                    val m = maps[mi]
                    val ui = if (fi < m.faceCount && k < m.faceUvCounts[fi]) {
                        m.faceUvIndices[mapOffsets[mi][fi] + k]
                    } else -1
                    uvIdxPerMap[mi] = ui
                    keyBuilder.append(':').append(ui)
                }
                val key = keyBuilder.toString()
                var ni = keyToNewIdx[key]
                if (ni == null) {
                    ni = outPos.size / 3
                    keyToNewIdx[key] = ni
                    val ix = vi * 3
                    outPos.add(positions[ix]); outPos.add(positions[ix + 1]); outPos.add(positions[ix + 2])
                    if (outNorm != null && normals != null) {
                        outNorm.add(normals[ix]); outNorm.add(normals[ix + 1]); outNorm.add(normals[ix + 2])
                    }
                    if (outCol != null && colors != null) {
                        outCol.add(colors[ix]); outCol.add(colors[ix + 1]); outCol.add(colors[ix + 2])
                    }
                    if (outJointIdx != null && outJointWt != null && jointIndices != null && jointWeights != null) {
                        val jx = vi * 4
                        for (c in 0 until 4) {
                            outJointIdx.add(jointIndices[jx + c])
                            outJointWt.add(jointWeights[jx + c])
                        }
                    }
                    for (mi in maps.indices) {
                        val m = maps[mi]
                        val ui = uvIdxPerMap[mi]
                        val u = if (ui in 0 until m.uvVertexCount) m.uvCoords[ui * 2].takeIf { it.isFinite() } ?: 0f else 0f
                        val v = if (ui in 0 until m.uvVertexCount) m.uvCoords[ui * 2 + 1].takeIf { it.isFinite() } ?: 0f else 0f
                        outUvLists[mi].add(u); outUvLists[mi].add(v)
                    }
                }
                cornerNewIdx[k] = ni
            }
            for (k in 1 until poly.size - 1) {
                outIndices.add(cornerNewIdx[0])
                outIndices.add(cornerNewIdx[k])
                outIndices.add(cornerNewIdx[k + 1])
            }
        }

        val extras = if (maps.size > 1) {
            (1 until maps.size).map { mi ->
                UniversalUvChannel(
                    name = maps[mi].name,
                    channelIndex = mi,
                    uvs = outUvLists[mi].toFloatArray(),
                    isLightmap = maps[mi].purpose == UvMapPurpose.LIGHTMAP
                )
            }
        } else emptyList()

        return ExpandedUvExportBuffers(
            positions = outPos.toFloatArray(),
            normals = outNorm?.toFloatArray(),
            colors = outCol?.toFloatArray(),
            primaryUvs = outUvLists[0].toFloatArray(),
            primaryChannelName = maps[0].name,
            extraChannels = extras,
            indices = outIndices.toIntArray(),
            jointIndices = outJointIdx?.toIntArray(),
            jointWeights = outJointWt?.toFloatArray(),
            seamEdges = uvData.seamEdges.takeIf { it.isNotEmpty() }
        )
    }

    fun reconstructMeshUvDataFromImport(um: UniversalMesh, mesh: EditableMesh): MeshUvData? {
        val vCount = mesh.vertices.size
        if (vCount == 0 || mesh.faces.isEmpty()) return null
        val maps = ArrayList<UvMapData>()
        val counts = IntArray(mesh.faces.size) { mesh.faces[it].size }
        val indices = IntArray(counts.sum())
        var cursor = 0
        for (poly in mesh.faces) {
            for (vi in poly) indices[cursor++] = vi
        }

        fun buildChannel(idx: Int, name: String, rawUvs: FloatArray, isLightmap: Boolean): UvMapData? {
            if (rawUvs.size < vCount * 2) return null
            val coords = FloatArray(vCount * 2) { i -> rawUvs[i].takeIf { it.isFinite() } ?: 0f }
            val raw = UvMapData(
                id = "uv_$idx",
                name = name.ifBlank { if (isLightmap) "LightmapUV" else "UVMap${if (idx == 0) "" else ".$idx"}" },
                channelIndex = idx,
                purpose = if (isLightmap) UvMapPurpose.LIGHTMAP else UvMapPurpose.MATERIAL,
                uvCoords = coords,
                faceUvCounts = counts.copyOf(),
                faceUvIndices = indices.copyOf(),
                lastUnwrapMethod = "Imported"
            )
            return UVIslandManager.rebuildIslands(mesh, raw)
        }

        val primary = um.uvs?.let {
            buildChannel(0, um.uvChannelName, it, um.uvChannelName.contains("lightmap", true))
        }
        if (primary != null) maps += primary
        for (ex in um.extraUvChannels) {
            val ch = buildChannel(
                maps.size,
                ex.name,
                ex.uvs,
                ex.isLightmap || ex.name.contains("lightmap", true)
            )
            if (ch != null) maps += ch
        }
        if (maps.isEmpty()) return null
        val lmId = maps.firstOrNull { it.purpose == UvMapPurpose.LIGHTMAP }?.id
        return MeshUvData(
            maps = maps,
            activeMapId = maps.first().id,
            seamEdges = um.uvSeams ?: LongArray(0),
            lightmapMapId = lmId
        )
    }

    fun inspectUvExportCompatibility(format: FileFormatId, scene: UniversalScene3D): UvExportCompatibilityReport {
        val maxSceneChannels = scene.meshes.maxOfOrNull { m ->
            (if (m.uvs != null) 1 else 0) + m.extraUvChannels.size
        } ?: 0
        val hasSeams = scene.meshes.any { (it.uvSeams?.isNotEmpty()) == true }
        val warnings = ArrayList<String>()

        return when (format) {
            FileFormatId.GLB, FileFormatId.GLTF, FileFormatId.VRM -> {
                if (maxSceneChannels > 4) warnings += "Scene has $maxSceneChannels UV channels; glTF/VRM codec writes up to 4 (TEXCOORD_0..3)."
                if (hasSeams) warnings += "UV seams are exported accurately as split per-corner seam vertices."
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = true, maxUvChannels = 4,
                    supportsChannelNames = true, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("Primary & extra UV maps (TEXCOORD_0..3)", "Per-corner seam discontinuities", "Channel names in mesh extras", "Rig weights preserved on split seam verts"),
                    lostOrConvertedFeatures = listOf("Editable seam edge tags converted to split vertices"),
                    warnings = warnings,
                    recommendedAlternatives = emptyList()
                )
            }
            FileFormatId.FBX -> {
                if (hasSeams) warnings += "UV seams are exported as split seam vertices; ASCII FBX supports multiple LayerElementUV maps."
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = true, maxUvChannels = 8,
                    supportsChannelNames = true, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("Multiple named LayerElementUV channels", "Per-corner seam UV coordinates", "Lightmap UV channel"),
                    lostOrConvertedFeatures = listOf("Editable seam metadata converted to seam splits"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB", "HSTUDIO")
                )
            }
            FileFormatId.DAE -> {
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = true, maxUvChannels = 4,
                    supportsChannelNames = false, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("Multiple Collada TEXCOORD sets (set=0..3)", "Per-corner seam UV splits"),
                    lostOrConvertedFeatures = listOf("Custom UV channel names & seam tags"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB", "FBX")
                )
            }
            FileFormatId.USDA, FileFormatId.USDZ, FileFormatId.USD -> {
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = true, maxUvChannels = 4,
                    supportsChannelNames = true, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("primvars:st, st1, st2, st3 UV channels", "Per-corner seam splits"),
                    lostOrConvertedFeatures = listOf("Explicit seam edge tags"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB")
                )
            }
            FileFormatId.OBJ -> {
                if (maxSceneChannels > 1) warnings += "OBJ supports only 1 UV channel (vt). ${maxSceneChannels - 1} extra UV map(s) will not be exported."
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = false, maxUvChannels = 1,
                    supportsChannelNames = false, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("Active primary UV map (vt)", "Per-corner seam accuracy"),
                    lostOrConvertedFeatures = listOf("Secondary/Lightmap UV maps", "Pinned vertices & seam edge metadata"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB", "FBX", "USDA")
                )
            }
            FileFormatId.PLY, FileFormatId.FMT_3DS, FileFormatId.X3D -> {
                if (maxSceneChannels > 1) warnings += "${format.label} stores a single primary UV set; extra UV channels will be omitted."
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = true, supportsMultipleUvMaps = false, maxUvChannels = 1,
                    supportsChannelNames = false, supportsPerCornerUvs = true, supportsNativeSeams = false,
                    preservedFeatures = listOf("Primary active UV channel", "Seam-split vertex UVs"),
                    lostOrConvertedFeatures = listOf("Additional UV maps", "Channel names & editable seams"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB", "FBX")
                )
            }
            else -> {
                // STL, 3MF, AMF and manufacturing formats do not carry UV maps
                warnings += "${format.label} does not support UV texture coordinates; all UV maps will be omitted on export."
                UvExportCompatibilityReport(
                    format.id, format.label,
                    supportsUvs = false, supportsMultipleUvMaps = false, maxUvChannels = 0,
                    supportsChannelNames = false, supportsPerCornerUvs = false, supportsNativeSeams = false,
                    preservedFeatures = listOf("3D triangle geometry only"),
                    lostOrConvertedFeatures = listOf("All UV coordinates, multi-UV maps, lightmap UVs, seams"),
                    warnings = warnings,
                    recommendedAlternatives = listOf("GLB", "GLTF", "FBX", "OBJ", "USDA")
                )
            }
        }
    }
}
