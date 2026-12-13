package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.*

enum class LodTier(val label: String, val segmentScale: Float) {
    LOD0_HIGH("LOD0", 1.0f),
    LOD1_MEDIUM("LOD1", 0.55f),
    LOD2_LOW("LOD2", 0.30f),
    LOD3_PROXY_BOX("LOD3 Proxy", 0.0f)
}

data class ChunkCoord(val cx: Int, val cy: Int, val cz: Int)

data class WorldOriginState(
    val origin: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val rebaseCount: Int = 0
)

object FloatingOriginManager {
    fun rebaseIfNeeded(
        current: WorldOriginState,
        cameraTarget: Vec3d,
        thresholdMeters: Double,
        enabled: Boolean
    ): WorldOriginState {
        if (!enabled) {
            return if (current.origin.lengthSquared() == 0.0) current
            else WorldOriginState(Vec3d(0.0, 0.0, 0.0), current.rebaseCount)
        }
        val delta = cameraTarget - current.origin
        val safeThreshold = thresholdMeters.coerceAtLeast(64.0)
        return if (delta.length() > safeThreshold) {
            WorldOriginState(
                origin = cameraTarget,
                rebaseCount = current.rebaseCount + 1
            )
        } else {
            current
        }
    }

    fun rebaseToTarget(current: WorldOriginState, target: Vec3d): WorldOriginState =
        WorldOriginState(origin = target, rebaseCount = current.rebaseCount + 1)
}

data class AdaptiveScalabilityConfig(
    val maxRenderDistanceMeters: Double,
    val maxLoadedChunks: Int,
    val maxDrawInstancesPerFrame: Int,
    val lodMultiplier: Float,
    val meshCacheLimit: Int,
    val qualityTier: ViewportQuality,
    val isInteracting: Boolean = false
) {
    companion object {
        fun fromDevice(
            capabilities: DeviceCapabilities?,
            selectedQuality: ViewportQuality,
            customRenderDistanceMeters: Double?,
            isInteracting: Boolean = false
        ): AdaptiveScalabilityConfig {
            val effectiveTier = when {
                capabilities == null -> selectedQuality
                capabilities.tier == DevicePerformanceTier.LOW && selectedQuality == ViewportQuality.HIGH -> ViewportQuality.BALANCED
                capabilities.isLowRamDevice && selectedQuality == ViewportQuality.HIGH -> ViewportQuality.BALANCED
                else -> selectedQuality
            }
            val isLowTier = capabilities?.isLowRamDevice == true || capabilities?.tier == DevicePerformanceTier.LOW
            val coreScale = when {
                capabilities == null -> 1.0f
                isLowTier -> 0.72f
                capabilities.cpuCores <= 4 -> 0.80f
                capabilities.tier == DevicePerformanceTier.HIGH && capabilities.cpuCores >= 8 -> 1.15f
                else -> 1.0f
            }
            val baseConfig = when (effectiveTier) {
                ViewportQuality.LOW_BATTERY -> AdaptiveScalabilityConfig(
                    maxRenderDistanceMeters = 3_500.0,
                    maxLoadedChunks = if (isLowTier) 64 else 96,
                    maxDrawInstancesPerFrame = (512 * coreScale).toInt().coerceAtLeast(256),
                    lodMultiplier = if (isInteracting) 0.52f else 0.70f,
                    meshCacheLimit = if (isLowTier) 24 else 32,
                    qualityTier = effectiveTier,
                    isInteracting = isInteracting
                )
                ViewportQuality.BALANCED -> AdaptiveScalabilityConfig(
                    maxRenderDistanceMeters = 20_000.0,
                    maxLoadedChunks = if (isLowTier) 128 else 256,
                    maxDrawInstancesPerFrame = (1_800 * coreScale).toInt().coerceAtLeast(1_024),
                    lodMultiplier = if (isInteracting) 0.76f else 1.0f,
                    meshCacheLimit = if (isLowTier) 40 else 64,
                    qualityTier = effectiveTier,
                    isInteracting = isInteracting
                )
                ViewportQuality.HIGH -> AdaptiveScalabilityConfig(
                    maxRenderDistanceMeters = 120_000.0,
                    maxLoadedChunks = 640,
                    maxDrawInstancesPerFrame = (4_800 * coreScale).toInt().coerceAtLeast(3_072),
                    lodMultiplier = if (isInteracting) 1.08f else 1.45f,
                    meshCacheLimit = 128,
                    qualityTier = effectiveTier,
                    isInteracting = isInteracting
                )
            }
            return if (customRenderDistanceMeters != null && customRenderDistanceMeters > 10.0) {
                baseConfig.copy(maxRenderDistanceMeters = customRenderDistanceMeters)
            } else {
                baseConfig
            }
        }
    }
}

data class WorldRenderTelemetry(
    val worldOrigin: Vec3d = Vec3d(0.0, 0.0, 0.0),
    val rebaseCount: Int = 0,
    val cameraDistanceMeters: Double = 7.5,
    val adaptiveRenderDistanceMeters: Double = 20_000.0,
    val chunkSizeMeters: Double = 256.0,
    val totalActiveChunks: Int = 0,
    val loadedChunkCount: Int = 0,
    val unloadedChunkCount: Int = 0,
    val totalObjects: Int = 0,
    val totalInstances: Int = 0,
    val visibleObjects: Int = 0,
    val visibleInstances: Int = 0,
    val culledByDistanceOrChunk: Int = 0,
    val culledByFrustum: Int = 0,
    val culledByOcclusion: Int = 0,
    val drawCalls: Int = 0,
    val instancedBatches: Int = 0,
    val lod0Count: Int = 0,
    val lod1Count: Int = 0,
    val lod2Count: Int = 0,
    val lod3ProxyCount: Int = 0
)

class InstanceTransformEntry(
    var objectId: String = "",
    var instanceIndex: Int = 0,
    var worldX: Double = 0.0,
    var worldY: Double = 0.0,
    var worldZ: Double = 0.0,
    var relX: Float = 0f,
    var relY: Float = 0f,
    var relZ: Float = 0f,
    var boundingRadius: Float = 0f,
    var isSelected: Boolean = false,
    var isPrimarySelected: Boolean = false,
    val modelMatrix: FloatArray = FloatArray(16)
) {
    val worldPos: Vec3d get() = Vec3d(worldX, worldY, worldZ)
    val relPos: Vec3 get() = Vec3(relX, relY, relZ)
}

class InstancedDrawBatch(
    var batchKey: String,
    var prototypeObj: SceneObject3D,
    var lodTier: LodTier,
    var instances: MutableList<InstanceTransformEntry>
)

data class LargeWorldFramePlan(
    val originState: WorldOriginState,
    val frustum: FrustumPlanes,
    val nearPlane: Float,
    val farPlane: Float,
    val viewMatrix: FloatArray,
    val projMatrix: FloatArray,
    val vpMatrix: FloatArray,
    val batches: List<InstancedDrawBatch>,
    val telemetry: WorldRenderTelemetry
)

/**
 * Cycle-safe hierarchical world transform evaluator for parented objects.
 */
object HierarchyTransformResolver {
    data class WorldTransform(
        val worldX: Double,
        val worldY: Double,
        val worldZ: Double,
        // Column-major 3x3 linear part (rotation + scale)
        val m00: Float, val m10: Float, val m20: Float,
        val m01: Float, val m11: Float, val m21: Float,
        val m02: Float, val m12: Float, val m22: Float
    ) {
        fun writeRelativeMatrix(out: FloatArray, origin: Vec3d, offsetX: Double = 0.0, offsetY: Double = 0.0, offsetZ: Double = 0.0) {
            out[0] = m00; out[1] = m10; out[2] = m20; out[3] = 0f
            out[4] = m01; out[5] = m11; out[6] = m21; out[7] = 0f
            out[8] = m02; out[9] = m12; out[10] = m22; out[11] = 0f
            out[12] = (worldX + offsetX - origin.x).toFloat()
            out[13] = (worldY + offsetY - origin.y).toFloat()
            out[14] = (worldZ + offsetZ - origin.z).toFloat()
            out[15] = 1f
        }
    }

    fun resolveAll(objects: List<SceneObject3D>): Map<String, WorldTransform> {
        val byId = HashMap<String, SceneObject3D>(objects.size)
        for (o in objects) byId[o.id] = o
        val cache = HashMap<String, WorldTransform>(objects.size)
        val visiting = HashSet<String>(8)
        val localScratch = FloatArray(16)

        fun resolve(obj: SceneObject3D): WorldTransform {
            cache[obj.id]?.let { return it }
            val t = obj.transform
            Math3D.trsMatrixInto(
                localScratch,
                0f, 0f, 0f,
                t.rotX, t.rotY, t.rotZ,
                t.scaleX.toFloat(), t.scaleY.toFloat(), t.scaleZ.toFloat()
            )
            val parentObj = obj.parentId?.let { byId[it] }
            val result = if (parentObj == null || !visiting.add(obj.id)) {
                WorldTransform(
                    t.locX, t.locY, t.locZ,
                    localScratch[0], localScratch[1], localScratch[2],
                    localScratch[4], localScratch[5], localScratch[6],
                    localScratch[8], localScratch[9], localScratch[10]
                )
            } else {
                val p = resolve(parentObj)
                visiting.remove(obj.id)
                val wx = p.worldX + p.m00 * t.locX + p.m01 * t.locY + p.m02 * t.locZ
                val wy = p.worldY + p.m10 * t.locX + p.m11 * t.locY + p.m12 * t.locZ
                val wz = p.worldZ + p.m20 * t.locX + p.m21 * t.locY + p.m22 * t.locZ
                // 3x3 multiply: P * L
                val r00 = p.m00 * localScratch[0] + p.m01 * localScratch[1] + p.m02 * localScratch[2]
                val r10 = p.m10 * localScratch[0] + p.m11 * localScratch[1] + p.m12 * localScratch[2]
                val r20 = p.m20 * localScratch[0] + p.m21 * localScratch[1] + p.m22 * localScratch[2]

                val r01 = p.m00 * localScratch[4] + p.m01 * localScratch[5] + p.m02 * localScratch[6]
                val r11 = p.m10 * localScratch[4] + p.m11 * localScratch[5] + p.m12 * localScratch[6]
                val r21 = p.m20 * localScratch[4] + p.m21 * localScratch[5] + p.m22 * localScratch[6]

                val r02 = p.m00 * localScratch[8] + p.m01 * localScratch[9] + p.m02 * localScratch[10]
                val r12 = p.m10 * localScratch[8] + p.m11 * localScratch[9] + p.m12 * localScratch[10]
                val r22 = p.m20 * localScratch[8] + p.m21 * localScratch[9] + p.m22 * localScratch[10]

                WorldTransform(wx, wy, wz, r00, r10, r20, r01, r11, r21, r02, r12, r22)
            }
            cache[obj.id] = result
            return result
        }

        for (o in objects) resolve(o)
        return cache
    }
}

/**
 * Persistent chunk spatial partition index: rebuilt ONLY when scene objects,
 * chunk size, or instancing mode change — NOT during camera orbit/pan/zoom.
 */
class SpatialChunkIndex {
    data class ChunkEntry(
        val obj: SceneObject3D,
        val instanceIndex: Int,
        val worldX: Double,
        val worldY: Double,
        val worldZ: Double,
        val worldTransform: HierarchyTransformResolver.WorldTransform,
        val boundingRadius: Double
    )

    data class ChunkBucket(
        val coord: ChunkCoord,
        val centerX: Double,
        val centerY: Double,
        val centerZ: Double,
        val entries: MutableList<ChunkEntry>
    )

    private var cachedObjectsRef: List<SceneObject3D>? = null
    private var cachedChunkSize = -1.0
    private var cachedGpuInstancing = true
    private var cachedMaxPerObjectInstances = 0

    var totalVisibleObjects = 0
        private set
    var totalInstancesCount = 0
        private set
    var rebuildCount = 0
        private set

    private val buckets = LinkedHashMap<ChunkCoord, ChunkBucket>(64)

    fun bucketsList(): Collection<ChunkBucket> = buckets.values

    fun activeChunkCount(): Int = buckets.size

    fun ensureIndexed(
        objects: List<SceneObject3D>,
        chunkSizeMeters: Double,
        gpuInstancingEnabled: Boolean,
        maxPerObjectInstances: Int
    ): Boolean {
        val safeChunkSize = chunkSizeMeters.coerceAtLeast(16.0)
        val clampedCap = maxPerObjectInstances.coerceIn(1, 2048)
        if (cachedObjectsRef === objects &&
            cachedChunkSize == safeChunkSize &&
            cachedGpuInstancing == gpuInstancingEnabled &&
            cachedMaxPerObjectInstances == clampedCap
        ) {
            return false
        }

        cachedObjectsRef = objects
        cachedChunkSize = safeChunkSize
        cachedGpuInstancing = gpuInstancingEnabled
        cachedMaxPerObjectInstances = clampedCap
        buckets.clear()
        totalVisibleObjects = 0
        totalInstancesCount = 0
        rebuildCount++

        val worldMap = HierarchyTransformResolver.resolveAll(objects)

        for (oIdx in objects.indices) {
            val obj = objects[oIdx]
            if (!obj.isVisible) continue
            totalVisibleObjects++
            val radiusD = PrimitiveMeshGenerator.estimateBoundingRadius(obj)
            val instCount = if (gpuInstancingEnabled) obj.instanceCount.coerceIn(1, clampedCap) else 1
            val cols = ceil(sqrt(instCount.toDouble())).toInt().coerceAtLeast(1)
            val wt = worldMap[obj.id] ?: HierarchyTransformResolver.WorldTransform(
                obj.transform.locX, obj.transform.locY, obj.transform.locZ,
                obj.transform.scaleX.toFloat(), 0f, 0f,
                0f, obj.transform.scaleY.toFloat(), 0f,
                0f, 0f, obj.transform.scaleZ.toFloat()
            )

            for (i in 0 until instCount) {
                totalInstancesCount++
                val gx = i % cols
                val gz = i / cols
                val wx = wt.worldX + gx * obj.instanceSpacing
                val wy = wt.worldY
                val wz = wt.worldZ + gz * obj.instanceSpacing
                val cx = floor(wx / safeChunkSize).toInt()
                val cy = floor(wy / safeChunkSize).toInt()
                val cz = floor(wz / safeChunkSize).toInt()
                val coord = ChunkCoord(cx, cy, cz)
                val bucket = buckets.getOrPut(coord) {
                    ChunkBucket(
                        coord = coord,
                        centerX = (cx + 0.5) * safeChunkSize,
                        centerY = (cy + 0.5) * safeChunkSize,
                        centerZ = (cz + 0.5) * safeChunkSize,
                        entries = ArrayList(4)
                    )
                }
                bucket.entries.add(ChunkEntry(obj, i, wx, wy, wz, wt, radiusD))
            }
        }
        return true
    }
}

class LargeWorldEngine {

    private var originState = WorldOriginState()
    private val loadedChunks = LinkedHashMap<ChunkCoord, Long>(128, 0.75f, true)
    private var frameCounter = 0L

    val spatialIndex = SpatialChunkIndex()

    // Scratch buffers reused per frame to eliminate GC pressure
    private val viewMatScratch = FloatArray(16)
    private val projMatScratch = FloatArray(16)
    private val vpMatScratch = FloatArray(16)
    private val frustumScratch = FrustumPlanesArray()

    private class Candidate {
        lateinit var obj: SceneObject3D
        var instanceIdx: Int = 0
        var worldX: Double = 0.0
        var worldY: Double = 0.0
        var worldZ: Double = 0.0
        lateinit var worldTransform: HierarchyTransformResolver.WorldTransform
        var relX: Float = 0f
        var relY: Float = 0f
        var relZ: Float = 0f
        var radius: Float = 0f
        var camDist: Double = 0.0
        var lod: LodTier = LodTier.LOD0_HIGH
        var isSelected: Boolean = false
        var isPrimarySelected: Boolean = false
    }

    private class Occluder {
        var dx: Float = 0f
        var dy: Float = 0f
        var dz: Float = 0f
        var dist: Double = 0.0
        var halfSin: Double = 0.0
    }

    private val candidatePool = ArrayList<Candidate>(512)
    private val occluderPool = Array(16) { Occluder() }
    private var occluderCount = 0
    private val candidateDistComparator = Comparator<Candidate> { a, b -> a.camDist.compareTo(b.camDist) }
    private val candidatesScratch = ArrayList<Candidate>(256)
    private val survivingScratch = ArrayList<Candidate>(256)
    private val loadedThisFrameScratch = HashSet<ChunkCoord>(64)
    private val visibleObjIdsScratch = HashSet<String>(128)
    private val batchMapScratch = LinkedHashMap<String, ArrayList<InstanceTransformEntry>>(64)
    private val batchProtoScratch = HashMap<String, Pair<SceneObject3D, LodTier>>(64)
    private val instanceEntryPool = ArrayList<InstanceTransformEntry>(256)
    private val batchListPool = ArrayList<ArrayList<InstanceTransformEntry>>(64)
    private val batchesScratch = ArrayList<InstancedDrawBatch>(64)
    private val batchKeyCache = java.util.IdentityHashMap<SceneObject3D, Array<String?>>(256)
    private var lastBatchKeySegmentsCap = -1

    fun currentOrigin(): WorldOriginState = originState

    fun manualRebase(target: Vec3d) {
        originState = FloatingOriginManager.rebaseToTarget(originState, target)
    }

    fun chunkFor(pos: Vec3d, chunkSizeMeters: Double): ChunkCoord {
        val cs = chunkSizeMeters.coerceAtLeast(16.0)
        return ChunkCoord(
            cx = floor(pos.x / cs).toInt(),
            cy = floor(pos.y / cs).toInt(),
            cz = floor(pos.z / cs).toInt()
        )
    }

    fun selectLodTier(
        distanceMeters: Double,
        boundingRadius: Double,
        lodBias: Float,
        adaptive: AdaptiveScalabilityConfig,
        lodEnabled: Boolean
    ): LodTier {
        if (!lodEnabled) return LodTier.LOD0_HIGH
        val effectiveRadius = (boundingRadius * lodBias.coerceAtLeast(0.1f) * adaptive.lodMultiplier).coerceAtLeast(0.25)
        val ratio = distanceMeters / effectiveRadius
        return when {
            ratio < 18.0 -> LodTier.LOD0_HIGH
            ratio < 60.0 -> LodTier.LOD1_MEDIUM
            ratio < 180.0 -> LodTier.LOD2_LOW
            else -> LodTier.LOD3_PROXY_BOX
        }
    }

    fun planFrame(
        scene: Workspace3DDocument,
        selectedIds: Set<String>,
        aspect: Float,
        adaptive: AdaptiveScalabilityConfig,
        primarySelectedId: String? = selectedIds.firstOrNull()
    ): LargeWorldFramePlan {
        frameCounter++
        val cam = scene.camera
        val lw = scene.largeWorld
        val camTarget = Vec3d(cam.targetX, cam.targetY, cam.targetZ)

        originState = FloatingOriginManager.rebaseIfNeeded(
            current = originState,
            cameraTarget = camTarget,
            thresholdMeters = lw.originRebaseThresholdMeters,
            enabled = lw.floatingOriginEnabled
        )

        val origin = originState.origin
        val eyeWorld = Math3D.cameraEyeD(cam.targetX, cam.targetY, cam.targetZ, cam.yawDeg, cam.pitchDeg, cam.distance)
        val eyeRelX = (eyeWorld.x - origin.x).toFloat()
        val eyeRelY = (eyeWorld.y - origin.y).toFloat()
        val eyeRelZ = (eyeWorld.z - origin.z).toFloat()
        val targetRelX = (camTarget.x - origin.x).toFloat()
        val targetRelY = (camTarget.y - origin.y).toFloat()
        val targetRelZ = (camTarget.z - origin.z).toFloat()

        val (nearP, farP) = Math3D.computeDynamicNearFar(cam.distance, adaptive.maxRenderDistanceMeters)
        Math3D.lookAtInto(viewMatScratch, eyeRelX, eyeRelY, eyeRelZ, targetRelX, targetRelY, targetRelZ, 0f, 1f, 0f)
        if (cam.projection == ProjectionMode.PERSPECTIVE) {
            Math3D.perspectiveInto(projMatScratch, cam.fovDeg, aspect, nearP, farP)
        } else {
            val h = cam.orthoScale.toFloat()
            Math3D.orthoInto(projMatScratch, h * aspect, h, nearP, farP)
        }
        Math3D.multiplyInto(vpMatScratch, projMatScratch, viewMatScratch)
        Math3D.extractFrustumPlanesInto(vpMatScratch, frustumScratch)

        val chunkSize = lw.chunkSizeMeters.coerceAtLeast(16.0)
        spatialIndex.ensureIndexed(
            objects = scene.objects,
            chunkSizeMeters = chunkSize,
            gpuInstancingEnabled = lw.gpuInstancingEnabled,
            maxPerObjectInstances = adaptive.maxDrawInstancesPerFrame
        )

        val chunkHalfDiag = chunkSize * 0.8660254
        val maxDist = adaptive.maxRenderDistanceMeters
        val chunkMaxDist = maxDist + chunkHalfDiag + 64.0
        val chunkMaxDistSq = chunkMaxDist * chunkMaxDist

        candidatesScratch.clear()
        loadedThisFrameScratch.clear()
        var culledDistance = 0
        var culledFrustum = 0
        var culledOcclusion = 0
        var evaluatedInstances = 0

        for (bucket in spatialIndex.bucketsList()) {
            val dxC = bucket.centerX - eyeWorld.x
            val dyC = bucket.centerY - eyeWorld.y
            val dzC = bucket.centerZ - eyeWorld.z
            val bucketDistSq = dxC * dxC + dyC * dyC + dzC * dzC

            // Coarse chunk culling: skip whole chunks far beyond render distance unless a selected object sits inside
            val chunkInRange = bucketDistSq <= chunkMaxDistSq
            if (!chunkInRange && selectedIds.isEmpty()) {
                culledDistance += bucket.entries.size
                continue
            }

            // Chunk frustum reject when bucket sphere itself is outside frustum (when chunk size << maxRenderDistance)
            val entries = bucket.entries
            var bucketLoadedThisFrame = false
            for (eIdx in entries.indices) {
                val entry = entries[eIdx]
                val obj = entry.obj
                val isSelected = selectedIds.isNotEmpty() && obj.id in selectedIds

                evaluatedInstances++
                if (!chunkInRange && !isSelected) {
                    culledDistance++
                    continue
                }
                if (candidatesScratch.size >= adaptive.maxDrawInstancesPerFrame && !isSelected) {
                    culledDistance++
                    continue
                }

                val dx = entry.worldX - eyeWorld.x
                val dy = entry.worldY - eyeWorld.y
                val dz = entry.worldZ - eyeWorld.z
                val camDist = sqrt(dx * dx + dy * dy + dz * dz)
                val radiusD = entry.boundingRadius
                val radiusF = radiusD.toFloat()

                if (!isSelected && camDist - radiusD > maxDist) {
                    culledDistance++
                    continue
                }

                if (!bucketLoadedThisFrame) {
                    bucketLoadedThisFrame = true
                    loadedChunks[bucket.coord] = frameCounter
                    loadedThisFrameScratch.add(bucket.coord)
                }

                val relX = (entry.worldX - origin.x).toFloat()
                val relY = (entry.worldY - origin.y).toFloat()
                val relZ = (entry.worldZ - origin.z).toFloat()

                if (lw.frustumCullingEnabled && !isSelected) {
                    if (!frustumScratch.intersectsSphere(relX, relY, relZ, radiusF)) {
                        culledFrustum++
                        continue
                    }
                }

                val lod = selectLodTier(camDist, radiusD, obj.lodBias, adaptive, lw.lodEnabled)
                val poolIdx = candidatesScratch.size
                val cand = if (poolIdx < candidatePool.size) {
                    candidatePool[poolIdx]
                } else {
                    Candidate().also { candidatePool.add(it) }
                }
                cand.obj = obj
                cand.instanceIdx = entry.instanceIndex
                cand.worldX = entry.worldX
                cand.worldY = entry.worldY
                cand.worldZ = entry.worldZ
                cand.worldTransform = entry.worldTransform
                cand.relX = relX
                cand.relY = relY
                cand.relZ = relZ
                cand.radius = radiusF
                cand.camDist = camDist
                cand.lod = lod
                cand.isSelected = isSelected
                cand.isPrimarySelected = isSelected && (obj.id == primarySelectedId)
                candidatesScratch.add(cand)
            }
        }

        // Enforce LRU chunk budget eviction for memory efficiency
        while (loadedChunks.size > adaptive.maxLoadedChunks) {
            val eldest = loadedChunks.keys.firstOrNull() ?: break
            loadedChunks.remove(eldest)
        }

        // Conservative front-to-back Occlusion Culling
        if (candidatesScratch.size > 1) {
            candidatesScratch.sortWith(candidateDistComparator)
        }
        occluderCount = 0
        survivingScratch.clear()

        val doOcclusion = lw.occlusionCullingEnabled &&
            scene.displayMode != ViewportDisplayMode.WIREFRAME &&
            scene.displayMode != ViewportDisplayMode.X_RAY

        for (cIdx in candidatesScratch.indices) {
            val c = candidatesScratch[cIdx]
            var occluded = false
            val toX = c.relX - eyeRelX
            val toY = c.relY - eyeRelY
            val toZ = c.relZ - eyeRelZ
            val cDist = c.camDist.coerceAtLeast(0.01)
            val invLen = (1.0 / sqrt((toX * toX + toY * toY + toZ * toZ).toDouble()).coerceAtLeast(1e-6)).toFloat()
            val dirX = toX * invLen
            val dirY = toY * invLen
            val dirZ = toZ * invLen

            if (doOcclusion && !c.isSelected && occluderCount > 0) {
                val cAngSin = (c.radius / cDist).coerceAtMost(0.95)
                for (oIdx in 0 until occluderCount) {
                    val occ = occluderPool[oIdx]
                    if (cDist > occ.dist + c.radius) {
                        val dot = (dirX * occ.dx + dirY * occ.dy + dirZ * occ.dz).toDouble().coerceIn(-1.0, 1.0)
                        if (dot > 0.0) {
                            val sepSin = sqrt((1.0 - dot * dot).coerceAtLeast(0.0))
                            if (sepSin + cAngSin < occ.halfSin * 0.72) {
                                occluded = true
                                break
                            }
                        }
                    }
                }
            }
            if (occluded) {
                culledOcclusion++
                continue
            }
            survivingScratch.add(c)
            if (doOcclusion &&
                occluderCount < 16 &&
                c.obj.kind == ObjectKind3D.MESH &&
                c.obj.primitiveType != PrimitiveType.CIRCLE &&
                c.obj.primitiveType != PrimitiveType.PLANE
            ) {
                val ang = c.radius / c.camDist.coerceAtLeast(0.1)
                if (ang > 0.08) {
                    val occ = occluderPool[occluderCount++]
                    occ.dx = dirX
                    occ.dy = dirY
                    occ.dz = dirZ
                    occ.dist = c.camDist
                    occ.halfSin = ang.coerceAtMost(0.9)
                }
            }
        }

        for (existingList in batchMapScratch.values) {
            existingList.clear()
            batchListPool.add(existingList)
        }
        batchMapScratch.clear()
        batchProtoScratch.clear()
        visibleObjIdsScratch.clear()
        batchesScratch.clear()
        var instancePoolCursor = 0
        val segCap = adaptive.qualityTier.maxSegments
        if (lastBatchKeySegmentsCap != segCap || batchKeyCache.size > 4096) {
            batchKeyCache.clear()
            lastBatchKeySegmentsCap = segCap
        }
        var lod0 = 0; var lod1 = 0; var lod2 = 0; var lod3 = 0

        for (i in survivingScratch.indices) {
            val c = survivingScratch[i]
            visibleObjIdsScratch.add(c.obj.id)
            when (c.lod) {
                LodTier.LOD0_HIGH -> lod0++
                LodTier.LOD1_MEDIUM -> lod1++
                LodTier.LOD2_LOW -> lod2++
                LodTier.LOD3_PROXY_BOX -> lod3++
            }
            var slots = batchKeyCache[c.obj]
            if (slots == null) {
                slots = arrayOfNulls(12) // 4 LOD tiers * 3 selection tiers (unselected, secondary, primary)
                batchKeyCache[c.obj] = slots
            }
            val selTier = when {
                c.isPrimarySelected -> 2
                c.isSelected -> 1
                else -> 0
            }
            val slotIdx = (c.lod.ordinal * 3) + selTier
            var batchKey = slots[slotIdx]
            if (batchKey == null) {
                val meshKey = PrimitiveMeshGenerator.meshSignature(c.obj, segCap, c.lod)
                batchKey = "$meshKey|${c.obj.materialId}|${c.obj.kind}|$selTier"
                slots[slotIdx] = batchKey
            }
            val instEntry = if (instancePoolCursor < instanceEntryPool.size) {
                instanceEntryPool[instancePoolCursor++]
            } else {
                InstanceTransformEntry().also {
                    instanceEntryPool.add(it)
                    instancePoolCursor++
                }
            }
            c.worldTransform.writeRelativeMatrix(
                instEntry.modelMatrix,
                origin,
                offsetX = c.worldX - c.worldTransform.worldX,
                offsetY = c.worldY - c.worldTransform.worldY,
                offsetZ = c.worldZ - c.worldTransform.worldZ
            )
            instEntry.objectId = c.obj.id
            instEntry.instanceIndex = c.instanceIdx
            instEntry.worldX = c.worldX
            instEntry.worldY = c.worldY
            instEntry.worldZ = c.worldZ
            instEntry.relX = c.relX
            instEntry.relY = c.relY
            instEntry.relZ = c.relZ
            instEntry.boundingRadius = c.radius
            instEntry.isSelected = c.isSelected
            instEntry.isPrimarySelected = c.isPrimarySelected

            if (!batchProtoScratch.containsKey(batchKey)) {
                batchProtoScratch[batchKey] = c.obj to c.lod
            }
            var bucketList = batchMapScratch[batchKey]
            if (bucketList == null) {
                bucketList = if (batchListPool.isNotEmpty()) {
                    batchListPool.removeAt(batchListPool.lastIndex)
                } else {
                    ArrayList(8)
                }
                batchMapScratch[batchKey] = bucketList
            }
            bucketList.add(instEntry)
        }

        for ((key, list) in batchMapScratch) {
            val (proto, lod) = batchProtoScratch.getValue(key)
            batchesScratch.add(InstancedDrawBatch(key, proto, lod, list))
        }
        val batches = batchesScratch

        val totalActiveChunks = spatialIndex.activeChunkCount()
        val unloadedCount = (totalActiveChunks - loadedThisFrameScratch.size).coerceAtLeast(0)
        val telemetry = WorldRenderTelemetry(
            worldOrigin = origin,
            rebaseCount = originState.rebaseCount,
            cameraDistanceMeters = cam.distance,
            adaptiveRenderDistanceMeters = adaptive.maxRenderDistanceMeters,
            chunkSizeMeters = chunkSize,
            totalActiveChunks = totalActiveChunks,
            loadedChunkCount = loadedThisFrameScratch.size,
            unloadedChunkCount = unloadedCount,
            totalObjects = spatialIndex.totalVisibleObjects,
            totalInstances = spatialIndex.totalInstancesCount,
            visibleObjects = visibleObjIdsScratch.size,
            visibleInstances = survivingScratch.size,
            culledByDistanceOrChunk = culledDistance,
            culledByFrustum = culledFrustum,
            culledByOcclusion = culledOcclusion,
            drawCalls = survivingScratch.size,
            instancedBatches = batches.size,
            lod0Count = lod0,
            lod1Count = lod1,
            lod2Count = lod2,
            lod3ProxyCount = lod3
        )

        return LargeWorldFramePlan(
            originState = originState,
            frustum = frustumScratch.toFrustumPlanes(),
            nearPlane = nearP,
            farPlane = farP,
            viewMatrix = viewMatScratch.copyOf(),
            projMatrix = projMatScratch.copyOf(),
            vpMatrix = vpMatScratch.copyOf(),
            batches = batches,
            telemetry = telemetry
        )
    }
}
