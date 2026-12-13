package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import org.junit.Assert.*
import org.junit.Test

/**
 * Pure JVM tests and performance benchmarks covering procedural mesh caching,
 * zero-allocation Math3D paths, persistent spatial chunk indexing, floating origin
 * precision, hardware-adaptive scalability, and large-scene planning latency.
 */
class EngineOptimizationBenchmarkTest {

    @Test
    fun `all 9 procedural primitives and modifiers build valid meshes and hit CPU cache`() {
        PrimitiveMeshGenerator.clearCache()
        assertEquals(0, PrimitiveMeshGenerator.cacheSize())

        PrimitiveType.entries.forEach { prim ->
            val obj = SceneObject3D(
                id = "bench_${prim.name}",
                name = prim.label,
                kind = ObjectKind3D.MESH,
                primitiveType = prim,
                paramA = prim.defaultParamA,
                paramB = prim.defaultParamB,
                modifiers = listOf(Modifier3D("m1", ModifierType.MIRROR, enabled = true, axis = "X"))
            )
            val first = PrimitiveMeshGenerator.generateForObject(obj, maxSegmentsCap = 24, lodTier = LodTier.LOD0_HIGH)
            val second = PrimitiveMeshGenerator.generateForObject(obj, maxSegmentsCap = 24, lodTier = LodTier.LOD0_HIGH)
            assertTrue("${prim.label} vertices > 0", first.vertexCount > 0)
            assertTrue("${prim.label} wire edges > 0", first.wireIndices.isNotEmpty())
            assertSame("CPU mesh cache must reuse identical MeshBuffers reference", first, second)
        }

        assertEquals(PrimitiveType.entries.size, PrimitiveMeshGenerator.cacheSize())
        PrimitiveMeshGenerator.clearCache()
        assertEquals(0, PrimitiveMeshGenerator.cacheSize())
    }

    @Test
    fun `zero-allocation Math3D Into methods match allocating outputs exactly`() {
        val outProj = FloatArray(16)
        val allocProj = Math3D.perspective(48f, 16f / 9f, 0.1f, 5000f)
        Math3D.perspectiveInto(outProj, 48f, 16f / 9f, 0.1f, 5000f)
        assertArrayEquals(allocProj, outProj, 1e-6f)

        val outOrtho = FloatArray(16)
        val allocOrtho = Math3D.ortho(8f, 4.5f, 0.1f, 2000f)
        Math3D.orthoInto(outOrtho, 8f, 4.5f, 0.1f, 2000f)
        assertArrayEquals(allocOrtho, outOrtho, 1e-6f)

        val outView = FloatArray(16)
        val allocView = Math3D.lookAt(Vec3(12f, 8f, 15f), Vec3(0f, 1f, 0f), Vec3(0f, 1f, 0f))
        Math3D.lookAtInto(outView, 12f, 8f, 15f, 0f, 1f, 0f, 0f, 1f, 0f)
        assertArrayEquals(allocView, outView, 1e-5f)

        val outVp = FloatArray(16)
        val allocVp = Math3D.multiply(allocProj, allocView)
        Math3D.multiplyInto(outVp, outProj, outView)
        assertArrayEquals(allocVp, outVp, 1e-5f)

        val frustumAlloc = Math3D.extractFrustumPlanes(allocVp)
        val frustumScratch = FrustumPlanesArray()
        Math3D.extractFrustumPlanesInto(outVp, frustumScratch)
        val converted = frustumScratch.toFrustumPlanes()
        assertEquals(6, converted.planes.size)
        for (i in 0 until 6) {
            assertEquals(frustumAlloc.planes[i].a, converted.planes[i].a, 1e-5f)
            assertEquals(frustumAlloc.planes[i].b, converted.planes[i].b, 1e-5f)
            assertEquals(frustumAlloc.planes[i].c, converted.planes[i].c, 1e-5f)
            assertEquals(frustumAlloc.planes[i].d, converted.planes[i].d, 1e-5f)
        }
    }

    @Test
    fun `floating origin rebasing maintains millimeter accuracy at 500km offset`() {
        val camTarget = Vec3d(500_000.0, 250.0, -420_000.0)
        val rebased = FloatingOriginManager.rebaseIfNeeded(
            current = WorldOriginState(),
            cameraTarget = camTarget,
            thresholdMeters = 512.0,
            enabled = true
        )
        assertEquals(1, rebased.rebaseCount)
        assertEquals(500_000.0, rebased.origin.x, 1e-6)

        val nearbyObject = Vec3d(500_003.25, 251.5, -419_998.75)
        val rel = (nearbyObject - rebased.origin).toVec3()
        assertEquals(3.25f, rel.x, 0.001f)
        assertEquals(1.5f, rel.y, 0.001f)
        assertEquals(1.25f, rel.z, 0.001f)
    }

    @Test
    fun `adaptive scalability scales by device tier, interaction state, and exposes viewport layout modes`() {
        assertEquals(listOf(ViewportLayoutMode.AUTO_FIT, ViewportLayoutMode.COMPACT, ViewportLayoutMode.EXPANDED), ViewportLayoutMode.entries)

        val lowCaps = DeviceCapabilities(
            totalRamMb = 1536L,
            isLowRamDevice = true,
            cpuCores = 4,
            glEsVersion = "2.0",
            tier = DevicePerformanceTier.LOW,
            recommendedQuality = ViewportQuality.LOW_BATTERY
        )
        val highCaps = DeviceCapabilities(
            totalRamMb = 8192L,
            isLowRamDevice = false,
            cpuCores = 8,
            glEsVersion = "3.2",
            tier = DevicePerformanceTier.HIGH,
            recommendedQuality = ViewportQuality.HIGH
        )

        val lowCapped = AdaptiveScalabilityConfig.fromDevice(lowCaps, ViewportQuality.HIGH, null, isInteracting = false)
        assertEquals(ViewportQuality.BALANCED, lowCapped.qualityTier)

        val idleHigh = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.HIGH, null, isInteracting = false)
        val interactingHigh = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.HIGH, null, isInteracting = true)
        assertTrue("Active interaction should lower LOD multiplier", interactingHigh.lodMultiplier < idleHigh.lodMultiplier)
        assertTrue(idleHigh.maxDrawInstancesPerFrame > lowCapped.maxDrawInstancesPerFrame)
    }

    @Test
    fun `spatial chunk index performs zero rebuilds across 100 camera orbit frames and handles 2400 instances under budget`() {
        val engine = LargeWorldEngine()
        val objects = List(150) { idx ->
            SceneObject3D(
                id = "obj_$idx",
                name = "InstanceGroup_$idx",
                kind = ObjectKind3D.MESH,
                primitiveType = if (idx % 2 == 0) PrimitiveType.CUBE else PrimitiveType.UV_SPHERE,
                paramA = 1.5f,
                paramB = 16,
                transform = Transform3D(
                    locX = (idx % 15) * 40.0 - 280.0,
                    locY = (idx % 3) * 8.0,
                    locZ = (idx / 15) * 40.0 - 180.0
                ),
                instanceCount = 16,
                instanceSpacing = 5.0
            )
        }
        val highCaps = DeviceCapabilities(8192L, false, 8, "3.2", DevicePerformanceTier.HIGH, ViewportQuality.HIGH)
        val cfg = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.HIGH, null, isInteracting = true)

        var totalPlanNanos = 0L
        val frames = 100
        for (f in 0 until frames) {
            val scene = Workspace3DDocument(
                objects = objects,
                camera = Camera3DState(
                    targetX = 0.0,
                    targetY = 0.0,
                    targetZ = 0.0,
                    yawDeg = (f * 3.6f),
                    pitchDeg = 24f,
                    distance = 160.0
                )
            )
            val start = System.nanoTime()
            val plan = engine.planFrame(scene, selectedIds = setOf("obj_0"), aspect = 16f / 9f, adaptive = cfg)
            totalPlanNanos += System.nanoTime() - start
            assertEquals(2400, plan.telemetry.totalInstances)
            assertTrue(plan.telemetry.instancedBatches <= plan.telemetry.visibleInstances.coerceAtLeast(1))
        }

        // Key optimization guarantee: SpatialChunkIndex only rebuilt once on frame 0 even across 100 camera movements!
        assertEquals(1, engine.spatialIndex.rebuildCount)
        val avgMs = totalPlanNanos.toDouble() / frames / 1_000_000.0
        assertTrue("Average frame plan across 2,400 instances (${avgMs}ms) should stay well under 16ms", avgMs < 16.0)

        // Modifying scene object list triggers one clean rebuild
        val updatedObjects = objects + objects.first().copy(id = "obj_extra")
        val updatedScene = Workspace3DDocument(objects = updatedObjects)
        engine.planFrame(updatedScene, selectedIds = emptySet(), aspect = 16f / 9f, adaptive = cfg)
        assertEquals(2, engine.spatialIndex.rebuildCount)
    }

    @Test
    fun `large world engine culls distance, frustum, occlusion and assigns LOD tiers accurately`() {
        val engine = LargeWorldEngine()
        val highCaps = DeviceCapabilities(8192L, false, 8, "3.2", DevicePerformanceTier.HIGH, ViewportQuality.HIGH)
        val balCfg = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.BALANCED, null, isInteracting = false)

        val scene = Workspace3DDocument(
            camera = Camera3DState(targetX = 0.0, targetY = 0.0, targetZ = -20.0, yawDeg = 0f, pitchDeg = 0f, distance = 20.0),
            objects = listOf(
                SceneObject3D(
                    id = "fg",
                    name = "Foreground Blocker",
                    kind = ObjectKind3D.MESH,
                    primitiveType = PrimitiveType.CUBE,
                    paramA = 5f,
                    paramB = 1,
                    transform = Transform3D(locX = 0.0, locY = 0.0, locZ = -15.0)
                ),
                SceneObject3D(
                    id = "occluded",
                    name = "Occluded Sphere",
                    kind = ObjectKind3D.MESH,
                    primitiveType = PrimitiveType.UV_SPHERE,
                    paramA = 0.5f,
                    paramB = 16,
                    transform = Transform3D(locX = 0.0, locY = 0.0, locZ = -80.0)
                ),
                SceneObject3D(
                    id = "behind",
                    name = "Behind Camera",
                    kind = ObjectKind3D.MESH,
                    primitiveType = PrimitiveType.CUBE,
                    paramA = 1.5f,
                    paramB = 1,
                    transform = Transform3D(locX = 0.0, locY = 0.0, locZ = 120.0)
                ),
                SceneObject3D(
                    id = "instanced",
                    name = "Distant Array",
                    kind = ObjectKind3D.MESH,
                    primitiveType = PrimitiveType.ICOSPHERE,
                    paramA = 2.0f,
                    paramB = 2,
                    transform = Transform3D(locX = 800.0, locY = 0.0, locZ = -1800.0),
                    instanceCount = 16,
                    instanceSpacing = 12.0
                ),
                SceneObject3D(
                    id = "beyond_horizon",
                    name = "Beyond Horizon",
                    kind = ObjectKind3D.MESH,
                    primitiveType = PrimitiveType.CUBE,
                    paramA = 2.0f,
                    paramB = 1,
                    transform = Transform3D(locX = 0.0, locY = 0.0, locZ = -200_000.0)
                )
            )
        )

        val plan = engine.planFrame(scene, selectedIds = emptySet(), aspect = 1.8f, adaptive = balCfg)
        assertTrue("Beyond-horizon object should be distance/chunk culled", plan.telemetry.culledByDistanceOrChunk >= 1)
        assertTrue("Behind-camera object should be frustum culled", plan.telemetry.culledByFrustum >= 1)
        assertTrue("Tiny sphere behind foreground cube should be occlusion culled", plan.telemetry.culledByOcclusion >= 1)
        assertTrue("Distant instances should downgrade LOD tier", (plan.telemetry.lod2Count + plan.telemetry.lod3ProxyCount) >= 1)
        assertTrue("Instanced objects should share batches fewer than total visible instances", plan.telemetry.instancedBatches < plan.telemetry.visibleInstances)
    }

    @Test
    fun `cylinder and cone split cap normals from side walls and balanced uses native resolution`() {
        assertEquals(1.0f, ViewportQuality.BALANCED.resolutionScale, 1e-5f)

        val cylObj = SceneObject3D(
            id = "cyl_test",
            name = "Cylinder",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CYLINDER,
            paramA = 1.0f,
            paramB = 16
        )
        val cyl = PrimitiveMeshGenerator.generateForObject(cylObj, maxSegmentsCap = 24, lodTier = LodTier.LOD0_HIGH)
        var foundPureUpCap = false
        var foundPureDownCap = false
        var foundPureHorizontalSide = false
        for (i in 0 until cyl.vertexCount) {
            val nx = cyl.normals[i * 3]
            val ny = cyl.normals[i * 3 + 1]
            val nz = cyl.normals[i * 3 + 2]
            if (ny > 0.999f && kotlin.math.abs(nx) < 1e-4f && kotlin.math.abs(nz) < 1e-4f) foundPureUpCap = true
            if (ny < -0.999f && kotlin.math.abs(nx) < 1e-4f && kotlin.math.abs(nz) < 1e-4f) foundPureDownCap = true
            if (kotlin.math.abs(ny) < 1e-4f && kotlin.math.hypot(nx.toDouble(), nz.toDouble()) > 0.999) foundPureHorizontalSide = true
        }
        assertTrue("Cylinder must have pure up-facing top cap normals", foundPureUpCap)
        assertTrue("Cylinder must have pure down-facing bottom cap normals", foundPureDownCap)
        assertTrue("Cylinder must have pure horizontal side wall normals", foundPureHorizontalSide)

        val coneObj = SceneObject3D(
            id = "cone_test",
            name = "Cone",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CONE,
            paramA = 1.0f,
            paramB = 16
        )
        val cone = PrimitiveMeshGenerator.generateForObject(coneObj, maxSegmentsCap = 24, lodTier = LodTier.LOD0_HIGH)
        var coneBottomPure = false
        var coneSidePresent = false
        for (i in 0 until cone.vertexCount) {
            val nx = cone.normals[i * 3]
            val ny = cone.normals[i * 3 + 1]
            val nz = cone.normals[i * 3 + 2]
            if (ny < -0.999f && kotlin.math.abs(nx) < 1e-4f && kotlin.math.abs(nz) < 1e-4f) coneBottomPure = true
            if (ny > 0.1f && ny < 0.95f) coneSidePresent = true
        }
        assertTrue("Cone must have pure down-facing base normals", coneBottomPure)
        assertTrue("Cone must have clean sloped side normals", coneSidePresent)
    }

    @Test
    fun `mirror modifier reverses triangle winding to match mirrored outward normals and near-far stays tight`() {
        val mirrored = PrimitiveMeshGenerator.generateForObject(
            SceneObject3D(
                id = "mirrored_cube",
                name = "MirroredCube",
                kind = ObjectKind3D.MESH,
                primitiveType = PrimitiveType.CUBE,
                paramA = 1.0f,
                paramB = 1,
                modifiers = listOf(Modifier3D("m1", ModifierType.MIRROR, enabled = true, axis = "X"))
            ),
            maxSegmentsCap = 24,
            lodTier = LodTier.LOD0_HIGH
        )
        var positiveAlignedCount = 0
        for (t in 0 until mirrored.triangleIndices.size step 3) {
            val i0 = (mirrored.triangleIndices[t].toInt() and 0xFFFF) * 3
            val i1 = (mirrored.triangleIndices[t + 1].toInt() and 0xFFFF) * 3
            val i2 = (mirrored.triangleIndices[t + 2].toInt() and 0xFFFF) * 3
            val ax = mirrored.vertices[i1] - mirrored.vertices[i0]
            val ay = mirrored.vertices[i1 + 1] - mirrored.vertices[i0 + 1]
            val az = mirrored.vertices[i1 + 2] - mirrored.vertices[i0 + 2]
            val bx = mirrored.vertices[i2] - mirrored.vertices[i0]
            val by = mirrored.vertices[i2 + 1] - mirrored.vertices[i0 + 1]
            val bz = mirrored.vertices[i2 + 2] - mirrored.vertices[i0 + 2]
            val fx = ay * bz - az * by
            val fy = az * bx - ax * bz
            val fz = ax * by - ay * bx
            val dot = fx * mirrored.normals[i0] + fy * mirrored.normals[i0 + 1] + fz * mirrored.normals[i0 + 2]
            if (dot > 0f) positiveAlignedCount++
        }
        assertEquals(
            "All triangles in mirrored cube must wind outward matching vertex normals",
            mirrored.triangleIndices.size / 3,
            positiveAlignedCount
        )

        val (near, far) = Math3D.computeDynamicNearFar(cameraDistance = 7.5, maxRenderDistance = 16000.0)
        assertTrue("Tight depth precision at default camera distance (far/near <= 5000)", far / near <= 5000f)
    }

    @Test
    fun `shader node prepared graph matches evaluatePixel and preview LRU cache accelerates repeated previews`() {
        ShaderNodeEngine.clearPreviewCache()
        assertEquals(0, ShaderNodeEngine.previewCacheSize())

        val baseMat = MaterialSlot3D(
            id = "mat_shader_bench",
            name = "NoiseMetal",
            baseColorArgb = 0xFF38BDF8L,
            roughness = 0.28f,
            metallic = 0.72f,
            useShaderGraph = true
        )
        var graph = ShaderNodeEngine.createDefaultPrincipledGraph(baseMat)
        val (gNoise, noiseNode) = ShaderNodeEngine.addNode(graph, ShaderNodeType.NOISE_TEXTURE, 120f, 120f)
        val (gRamp, rampNode) = ShaderNodeEngine.addNode(gNoise, ShaderNodeType.COLOR_RAMP, 280f, 120f)
        val principledId = gRamp.nodes.first { it.type == ShaderNodeType.PRINCIPLED_PBR }.id
        var connected = ShaderNodeEngine.connectNodes(gRamp, noiseNode.id, "Fac", rampNode.id, "Fac")
        connected = ShaderNodeEngine.connectNodes(connected, rampNode.id, "Color", principledId, "Base Color")

        val prepared = ShaderNodeEngine.prepareGraph(connected, emptyMap())
        val uSamples = floatArrayOf(0.11f, 0.37f, 0.64f, 0.89f)
        val vSamples = floatArrayOf(0.19f, 0.52f, 0.77f, 0.93f)
        for (u in uSamples) {
            for (v in vSamples) {
                val a = ShaderNodeEngine.evaluatePixel(connected, emptyMap(), u, v)
                val b = prepared.evaluatePixel(u, v)
                assertEquals(a.baseR, b.baseR, 1e-5f)
                assertEquals(a.baseG, b.baseG, 1e-5f)
                assertEquals(a.baseB, b.baseB, 1e-5f)
                assertEquals(a.roughness, b.roughness, 1e-5f)
                assertEquals(a.metallic, b.metallic, 1e-5f)
            }
        }

        val compileStart = System.nanoTime()
        val compiled = ShaderNodeEngine.compileGraphToPbrTextures(connected, emptyMap(), resolution = 128)
        val compileMs = (System.nanoTime() - compileStart) / 1_000_000.0
        assertEquals(4, compiled.size)
        assertEquals(128 * 128, compiled[TextureMapChannel.BASE_COLOR]!!.flattenedArgb.size)
        println("BENCHMARK: compileGraphToPbrTextures(128x128)=${compileMs}ms")

        val shaderMat = baseMat.copy(shaderGraph = connected, useShaderGraph = true)
        val missStart = System.nanoTime()
        val firstPreview = ShaderNodeEngine.renderMaterialPreviewSphere(shaderMat, emptyMap(), size = 80)
        val missMs = (System.nanoTime() - missStart) / 1_000_000.0

        val hitStart = System.nanoTime()
        val secondPreview = ShaderNodeEngine.renderMaterialPreviewSphere(shaderMat, emptyMap(), size = 80)
        val hitMs = (System.nanoTime() - hitStart) / 1_000_000.0
        assertArrayEquals(firstPreview, secondPreview)
        assertEquals(1, ShaderNodeEngine.previewCacheSize())
        println("BENCHMARK: renderMaterialPreviewSphere(80x80) miss=${missMs}ms hit=${hitMs}ms")

        // Verify LRU bound <= 32 entries across 40 distinct materials
        for (i in 0 until 40) {
            ShaderNodeEngine.renderMaterialPreviewSphere(
                MaterialSlot3D(id = "lru_$i", name = "Mat $i", roughness = (i % 10) * 0.1f),
                emptyMap(),
                size = 32
            )
        }
        assertTrue("Preview LRU cache size (${ShaderNodeEngine.previewCacheSize()}) must remain bounded <= 32", ShaderNodeEngine.previewCacheSize() <= 32)
        ShaderNodeEngine.clearPreviewCache()
        assertEquals(0, ShaderNodeEngine.previewCacheSize())
    }
}
