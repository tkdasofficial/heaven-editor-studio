package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.HierarchyTransformResolver
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.Vec3
import java.util.Locale
import kotlin.math.*

data class MeshSliceStats(
    val normalizedY: Float,
    val widthX: Float,
    val depthZ: Float,
    val leftSpanX: Float,
    val rightSpanX: Float,
    val centerX: Float,
    val centerZ: Float,
    val vertexCount: Int
)

data class MeshAnalysisResult(
    val targetObjectIds: List<String>,
    val rootObjectId: String,
    val isMultiPartAssembly: Boolean,
    val boundsMin: Vec3,
    val boundsMax: Vec3,
    val center: Vec3,
    val sizeX: Float,
    val sizeY: Float,
    val sizeZ: Float,
    val totalVertices: Int,
    val symmetryScore: Float,
    val suspectedProfile: SkeletonProfile,
    val detectedLandmarks: List<String>,
    val uncertainRegions: List<String>,
    val sliceStats: List<MeshSliceStats>,
    val worldPointsSampled: List<Vec3>,
    val wheelPartCenters: Map<String, Vec3>,
    val partNamesByObjectId: Map<String, String>
)

object SkeletonAnalysisEngine {

    fun collectTargetParts(
        selectedObject: SceneObject3D,
        allObjects: List<SceneObject3D>
    ): List<SceneObject3D> {
        val byId = allObjects.associateBy { it.id }
        val root = findAssemblyRoot(selectedObject, byId)
        val result = mutableListOf<SceneObject3D>()
        val childrenByParent = allObjects.groupBy { it.parentId }

        fun gather(o: SceneObject3D) {
            if (o.kind == ObjectKind3D.MESH || o.kind == ObjectKind3D.CURVE) {
                result += o
            }
            childrenByParent[o.id]?.forEach { child ->
                if (child.kind != ObjectKind3D.ARMATURE) gather(child)
            }
        }
        gather(root)
        if (result.isEmpty() && (selectedObject.kind == ObjectKind3D.MESH || selectedObject.kind == ObjectKind3D.CURVE)) {
            result += selectedObject
        }
        return result.distinctBy { it.id }
    }

    private fun findAssemblyRoot(obj: SceneObject3D, byId: Map<String, SceneObject3D>): SceneObject3D {
        var cur = obj
        val seen = HashSet<String>()
        while (cur.parentId != null && cur.id !in seen) {
            seen += cur.id
            val p = byId[cur.parentId] ?: break
            if (p.kind == ObjectKind3D.ARMATURE) break
            cur = p
        }
        return cur
    }

    fun analyzeTarget(
        targetParts: List<SceneObject3D>,
        allObjects: List<SceneObject3D>,
        armatureOrigin: Vec3 = Vec3(0f, 0f, 0f)
    ): MeshAnalysisResult {
        val byId = allObjects.associateBy { it.id }
        val meshParts = targetParts.filter { it.kind == ObjectKind3D.MESH || it.kind == ObjectKind3D.CURVE }
        val points = ArrayList<Vec3>(4096)
        val partNames = LinkedHashMap<String, String>()
        val wheelCenters = LinkedHashMap<String, Vec3>()

        val worldMap = HierarchyTransformResolver.resolveAll(allObjects)
        val originD = com.heaven.editor.studio.android.engine3d.Vec3d(
            armatureOrigin.x.toDouble(),
            armatureOrigin.y.toDouble(),
            armatureOrigin.z.toDouble()
        )

        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY

        for (part in meshParts) {
            partNames[part.id] = part.name
            val bufs = PrimitiveMeshGenerator.generateForObject(part, maxSegmentsCap = 24)
            val worldMat = FloatArray(16)
            val wt = worldMap[part.id]
            if (wt != null) {
                wt.writeRelativeMatrix(worldMat, originD)
            } else {
                Math3D.trsMatrixRelativeInto(
                    worldMat,
                    part.transform.locX, part.transform.locY, part.transform.locZ,
                    originD,
                    part.transform.rotX, part.transform.rotY, part.transform.rotZ,
                    part.transform.scaleX, part.transform.scaleY, part.transform.scaleZ
                )
            }
            var pMinX = Float.POSITIVE_INFINITY; var pMinY = Float.POSITIVE_INFINITY; var pMinZ = Float.POSITIVE_INFINITY
            var pMaxX = Float.NEGATIVE_INFINITY; var pMaxY = Float.NEGATIVE_INFINITY; var pMaxZ = Float.NEGATIVE_INFINITY
            val vCount = bufs.vertexCount
            val step = (vCount / 600).coerceAtLeast(1)
            for (v in 0 until vCount) {
                val vx = bufs.vertices[v * 3]
                val vy = bufs.vertices[v * 3 + 1]
                val vz = bufs.vertices[v * 3 + 2]
                val wp = BoneHierarchySolver.transformPoint(worldMat, vx, vy, vz)
                if (wp.x < minX) minX = wp.x; if (wp.x > maxX) maxX = wp.x
                if (wp.y < minY) minY = wp.y; if (wp.y > maxY) maxY = wp.y
                if (wp.z < minZ) minZ = wp.z; if (wp.z > maxZ) maxZ = wp.z
                if (wp.x < pMinX) pMinX = wp.x; if (wp.x > pMaxX) pMaxX = wp.x
                if (wp.y < pMinY) pMinY = wp.y; if (wp.y > pMaxY) pMaxY = wp.y
                if (wp.z < pMinZ) pMinZ = wp.z; if (wp.z > pMaxZ) pMaxZ = wp.z
                if (v % step == 0) points += wp
            }
            val lower = part.name.lowercase()
            if ("wheel" in lower || "tire" in lower || "rim" in lower) {
                wheelCenters[part.name] = Vec3((pMinX + pMaxX) * 0.5f, (pMinY + pMaxY) * 0.5f, (pMinZ + pMaxZ) * 0.5f)
            }
        }

        if (points.isEmpty()) {
            minX = -0.5f; minY = 0f; minZ = -0.3f
            maxX = 0.5f; maxY = 1.8f; maxZ = 0.3f
        }

        val sizeX = (maxX - minX).coerceAtLeast(0.05f)
        val sizeY = (maxY - minY).coerceAtLeast(0.05f)
        val sizeZ = (maxZ - minZ).coerceAtLeast(0.05f)
        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)

        // 10 horizontal cross-section slices along Y
        val sliceCount = 10
        val sliceBins = Array(sliceCount) { ArrayList<Vec3>() }
        for (p in points) {
            val ny = ((p.y - minY) / sizeY).coerceIn(0f, 0.9999f)
            sliceBins[(ny * sliceCount).toInt()] += p
        }
        val sliceStats = sliceBins.mapIndexed { idx, bin ->
            if (bin.isEmpty()) {
                MeshSliceStats((idx + 0.5f) / sliceCount, 0f, 0f, 0f, 0f, center.x, center.z, 0)
            } else {
                var sx0 = Float.POSITIVE_INFINITY; var sx1 = Float.NEGATIVE_INFINITY
                var sz0 = Float.POSITIVE_INFINITY; var sz1 = Float.NEGATIVE_INFINITY
                var cx = 0f; var cz = 0f
                for (p in bin) {
                    if (p.x < sx0) sx0 = p.x; if (p.x > sx1) sx1 = p.x
                    if (p.z < sz0) sz0 = p.z; if (p.z > sz1) sz1 = p.z
                    cx += p.x; cz += p.z
                }
                val inv = 1f / bin.size
                MeshSliceStats(
                    normalizedY = (idx + 0.5f) / sliceCount,
                    widthX = sx1 - sx0,
                    depthZ = sz1 - sz0,
                    leftSpanX = (cx * inv) - sx0,
                    rightSpanX = sx1 - (cx * inv),
                    centerX = cx * inv,
                    centerZ = cz * inv,
                    vertexCount = bin.size
                )
            }
        }

        // Compute X-axis symmetry score around bounds center X
        var symMatches = 0
        val sampleLimit = minOf(points.size, 320)
        val tolerance = maxOf(sizeX, sizeY, sizeZ) * 0.14f
        for (i in 0 until sampleLimit) {
            val p = points[(i * points.size) / sampleLimit]
            val mirrorX = center.x - (p.x - center.x)
            var found = false
            for (j in 0 until points.size) {
                val q = points[j]
                if (abs(q.x - mirrorX) <= tolerance && abs(q.y - p.y) <= tolerance && abs(q.z - p.z) <= tolerance) {
                    found = true
                    break
                }
            }
            if (found) symMatches++
        }
        val symmetryScore = if (sampleLimit > 0) (symMatches.toFloat() / sampleLimit).coerceIn(0f, 1f) else 1f

        val joinedNames = partNames.values.joinToString(" ").lowercase()
        val landmarks = mutableListOf<String>()
        val uncertain = mutableListOf<String>()

        val suspectedProfile = when {
            wheelCenters.isNotEmpty() || "car" in joinedNames || "wheel" in joinedNames || "chassis" in joinedNames || "door" in joinedNames -> {
                landmarks += "Chassis Bounding Box (${String.format(Locale.US, "%.2f", sizeX)} x ${String.format(Locale.US, "%.2f", sizeY)} x ${String.format(Locale.US, "%.2f", sizeZ)})"
                if (wheelCenters.isNotEmpty()) landmarks += "${wheelCenters.size} Wheel Assemblies Detected"
                SkeletonProfile.MECHANICAL
            }
            sizeZ > sizeY * 1.25f && sizeY < sizeZ -> {
                landmarks += "Horizontal Spine Axis (Z=${String.format(Locale.US, "%.2f", sizeZ)}m)"
                landmarks += "Front & Rear Stance Envelope"
                if ("wing" in joinedNames || "dragon" in joinedNames) SkeletonProfile.CREATURE else SkeletonProfile.QUADRUPED
            }
            "wing" in joinedNames || "creature" in joinedNames || "tail" in joinedNames -> {
                landmarks += "Creature Torso & Appendage Envelope"
                SkeletonProfile.CREATURE
            }
            "stylized" in joinedNames || ("finger" !in joinedNames && "pelvis" !in joinedNames && "jaw" !in joinedNames && sliceStats[8].widthX > sliceStats[5].widthX * 0.85f && sizeY > 0.5f) -> {
                landmarks += "Stylized Character Proportions"
                landmarks += "Pelvis / Shoulder / Head Slices"
                SkeletonProfile.STYLIZED
            }
            else -> {
                landmarks += "Pelvis Center @ Y=${String.format(Locale.US, "%.2f", minY + sizeY * 0.48f)}"
                landmarks += "Shoulder Span @ Y=${String.format(Locale.US, "%.2f", minY + sizeY * 0.78f)}"
                landmarks += "Cranial Apex @ Y=${String.format(Locale.US, "%.2f", maxY)}"
                if ("finger" in joinedNames || "eye" in joinedNames || partNames.size >= 8) {
                    landmarks += "Facial & Finger Sub-Parts Detected"
                    SkeletonProfile.HUMAN
                } else {
                    SkeletonProfile.HUMAN
                }
            }
        }

        if (symmetryScore < 0.72f) {
            uncertain += "Asymmetric mesh geometry (X-symmetry ${(symmetryScore * 100).toInt()}%) — verify left/right limb placement"
        }
        val emptySlices = sliceStats.count { it.vertexCount == 0 }
        if (emptySlices >= 3) {
            uncertain += "Sparse/hollow vertical cross-sections ($emptySlices empty slices) — review spine & neck joints"
        }
        if (meshParts.size == 1 && points.size < 36) {
            uncertain += "Low-poly geometry (${points.size} sampled vertices) — consider Subdivision or manual joint tweak"
        }
        if (suspectedProfile == SkeletonProfile.HUMAN && partNames.none { "finger" in it.value.lowercase() || "hand" in it.value.lowercase() } && sliceStats[5].widthX < sizeX * 0.38f) {
            uncertain += "T-Pose / A-Pose arms not strongly extended — confirm clavicle & arm orientation"
        }

        val rootId = meshParts.firstOrNull()?.let { findAssemblyRoot(it, byId).id } ?: (targetParts.firstOrNull()?.id ?: "")
        return MeshAnalysisResult(
            targetObjectIds = meshParts.map { it.id },
            rootObjectId = rootId,
            isMultiPartAssembly = meshParts.size > 1,
            boundsMin = Vec3(minX, minY, minZ),
            boundsMax = Vec3(maxX, maxY, maxZ),
            center = center,
            sizeX = sizeX,
            sizeY = sizeY,
            sizeZ = sizeZ,
            totalVertices = meshParts.sumOf { PrimitiveMeshGenerator.generateForObject(it, maxSegmentsCap = 24).vertexCount },
            symmetryScore = symmetryScore,
            suspectedProfile = suspectedProfile,
            detectedLandmarks = landmarks,
            uncertainRegions = uncertain,
            sliceStats = sliceStats,
            worldPointsSampled = points,
            wheelPartCenters = wheelCenters,
            partNamesByObjectId = partNames
        )
    }
}
