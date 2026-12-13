package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.DomainAssetGenerators
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.MeshEditingEngine
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.rigging.SkeletonGenerationEngine
import com.heaven.editor.studio.android.engine3d.rigging.SkinningAndWeightEngine
import com.heaven.editor.studio.android.engine3d.uv.*
import com.heaven.editor.studio.android.io.ExportOptions3D
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * Phase 4 Functional JVM Verification Suite — Automatic & Manual UV Mapping,
 * Seam Management, Island Ops, Packing, Texel Density, Distortion/Validation,
 * Multi-UV Channels, 26 Specialized Presets, Multi-Object Atlas, Phase 2 Mesh Sync,
 * Phase 3 Rigging Integrity, Phase 1 Universal I/O Round-Trips, and High-Poly Benchmark.
 */
class Phase4UvEngineTest {

    private fun makePrimitiveObj(
        id: String,
        name: String,
        primitive: PrimitiveType,
        paramA: Float = primitive.defaultParamA,
        segments: Int = primitive.defaultParamB,
        posX: Double = 0.0
    ): SceneObject3D = SceneObject3D(
        id = id,
        name = name,
        kind = ObjectKind3D.MESH,
        primitiveType = primitive,
        paramA = paramA,
        paramB = segments,
        transform = Transform3D(locX = posX)
    )

    private fun makeDoc(objects: List<SceneObject3D>, name: String = "Phase4UvTest"): ProjectDocument {
        val now = 1_700_000_000_000L
        return ProjectDocument(
            metadata = ProjectMetadata(
                id = "proj_uv_test",
                name = name,
                type = ProjectType.MODELING_3D,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now
            ),
            state3D = Workspace3DDocument(objects = objects)
        )
    }

    private fun assertAllFiniteAndMapped(mesh: EditableMesh, map: UvMapData, label: String) {
        assertEquals("$label: face count mismatch", mesh.faces.size, map.faceCount)
        assertTrue("$label: uvVertexCount must be > 0", map.uvVertexCount > 0)
        for (i in map.uvCoords.indices) {
            assertTrue("$label: non-finite UV coord at $i", map.uvCoords[i].isFinite())
        }
        var mappedCorners = 0
        for (idx in map.faceUvIndices) {
            assertTrue("$label: unmapped corner (-1)", idx in 0 until map.uvVertexCount)
            mappedCorners++
        }
        assertTrue("$label: must map corners", mappedCorners >= mesh.faces.size * 3)
    }

    private fun faceCenterY(mesh: EditableMesh, fi: Int): Float {
        val poly = mesh.faces[fi]
        var sy = 0f
        for (vi in poly) sy += mesh.vertices[vi].y
        return if (poly.isEmpty()) 0f else sy / poly.size
    }

    // -------------------------------------------------------------------------
    // 1. ALL 10 AUTOMATIC & PROJECTION UNWRAP METHODS + SEAM-WRAP CHECKS
    // -------------------------------------------------------------------------

    @Test
    fun `all 10 automatic and projection unwrap methods produce valid finite corner UVs across cube sphere cylinder torus`() {
        val meshes = listOf(
            "Cube" to EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE)),
            "Sphere" to EditableMesh.fromSceneObject(makePrimitiveObj("s", "Sphere", PrimitiveType.UV_SPHERE, segments = 12)),
            "Cylinder" to EditableMesh.fromSceneObject(makePrimitiveObj("cy", "Cyl", PrimitiveType.CYLINDER, segments = 12)),
            "Torus" to EditableMesh.fromSceneObject(makePrimitiveObj("t", "Torus", PrimitiveType.TORUS, segments = 12))
        )

        val cam = Camera3DState(distance = 6.0, yawDeg = 35f, pitchDeg = 22f)
        val customProj = UvProjectionSettings(customDirX = 0.5f, customDirY = 0.7f, customDirZ = 0.4f)

        for ((meshName, mesh) in meshes) {
            val baseUv = UVMappingEngine.ensureUvData(mesh)
            for (method in UvUnwrapMethod.entries) {
                val (resultMap, _) = AutomaticUVUnwrapper.unwrap(
                    mesh = mesh,
                    uvData = baseUv,
                    method = method,
                    smartSettings = SmartUvSettings(angleThresholdDeg = 55f, islandMargin = 0.02f),
                    projectionSettings = customProj,
                    camera = cam
                )
                assertAllFiniteAndMapped(mesh, resultMap, "$meshName/${method.name}")
                assertTrue("$meshName/${method.name}: islands must be populated", resultMap.islands.isNotEmpty())
            }
        }
    }

    @Test
    fun `cylindrical and spherical projections handle back-seam wrap without full-width triangle stretching`() {
        val cyl = EditableMesh.fromSceneObject(makePrimitiveObj("cy", "Cyl", PrimitiveType.CYLINDER, segments = 16))
        val cylMap = UVProjectionSystem.projectCylindrical(cyl, UVMappingEngine.ensureUvData(cyl).activeMap!!, UvProjectionSettings())
        val cylOffsets = cylMap.buildFaceOffsets()
        for (fi in 0 until cylMap.faceCount) {
            val off = cylOffsets[fi]; val cnt = cylMap.faceUvCounts[fi]
            var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
            for (k in 0 until cnt) {
                val vi = cylMap.faceUvIndices[off + k]
                val u = cylMap.uvCoords[vi * 2]
                if (u < minU) minU = u
                if (u > maxU) maxU = u
            }
            assertTrue("Cylinder face $fi spans back seam (dU=${maxU - minU})", (maxU - minU) < 0.65f)
        }

        val sph = EditableMesh.fromSceneObject(makePrimitiveObj("s", "Sphere", PrimitiveType.UV_SPHERE, segments = 16))
        val sphMap = UVProjectionSystem.projectSpherical(sph, UVMappingEngine.ensureUvData(sph).activeMap!!, UvProjectionSettings())
        val sphOffsets = sphMap.buildFaceOffsets()
        for (fi in 0 until sphMap.faceCount) {
            val off = sphOffsets[fi]; val cnt = sphMap.faceUvCounts[fi]
            var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
            for (k in 0 until cnt) {
                val vi = sphMap.faceUvIndices[off + k]
                val u = sphMap.uvCoords[vi * 2]
                if (u < minU) minU = u
                if (u > maxU) maxU = u
            }
            assertTrue("Sphere face $fi spans back seam (dU=${maxU - minU})", (maxU - minU) < 0.65f)
        }
    }

    @Test
    fun `smart uv project angle threshold and sensitivity produce real distinct charts and per-corner seam splits`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val baseUv = UVMappingEngine.ensureUvData(cube)
        val (smartMap, seams) = AutomaticUVUnwrapper.smartUvProject(
            cube, baseUv, baseUv.activeMap!!,
            SmartUvSettings(angleThresholdDeg = 45f, islandMargin = 0.025f, seamSensitivity = 0.6f)
        )
        // A cube has 6 faces at 90 degrees -> per-corner UV vertices must exceed 8 unique 3D vertices!
        assertEquals("Cube 3D vertex count should stay 8 (un-split internally)", 8, cube.vertices.size)
        assertTrue("Cube per-corner UV vertex count (${smartMap.uvVertexCount}) must exceed 8 for seam splits", smartMap.uvVertexCount > 8)
        assertTrue("Smart UV should emit auto seams or 6 islands", seams.isNotEmpty() || smartMap.islands.size >= 6)
        val metrics = UVDistortionAnalyzer.analyze(cube, smartMap)
        assertTrue("Smart UV cube should have zero unintended overlaps", metrics.overlappingFaces.isEmpty())
        assertEquals("Smart UV cube should have zero missing UV faces", 0, metrics.perFaceMissing.count { it })
        assertEquals("Smart UV cube should fit cleanly inside [0,1]", 0, metrics.perFaceOutOfBounds.count { it })
    }

    @Test
    fun `LSCM ABF and Conformal Harmonic produce distinct valid parameterizations on open hemisphere`() {
        val sphere = EditableMesh.fromSceneObject(makePrimitiveObj("s", "Sphere", PrimitiveType.UV_SPHERE, segments = 10))
        val topFaces = sphere.faces.indices.filter { fi -> faceCenterY(sphere, fi) >= -0.05f }
        val hemi = EditableMesh(sphere.vertices.toMutableList(), topFaces.map { sphere.faces[it].copyOf() }.toMutableList())
        val baseUv = UVMappingEngine.ensureUvData(hemi)

        val (lscm, _) = AutomaticUVUnwrapper.unwrap(hemi, baseUv, UvUnwrapMethod.LSCM)
        val (abf, _) = AutomaticUVUnwrapper.unwrap(hemi, baseUv, UvUnwrapMethod.ANGLE_BASED)
        val (harm, _) = AutomaticUVUnwrapper.unwrap(hemi, baseUv, UvUnwrapMethod.CONFORMAL)

        assertAllFiniteAndMapped(hemi, lscm, "LSCM")
        assertAllFiniteAndMapped(hemi, abf, "ABF")
        assertAllFiniteAndMapped(hemi, harm, "Conformal")

        fun diffCoords(a: UvMapData, b: UvMapData): Float {
            val n = minOf(a.uvCoords.size, b.uvCoords.size)
            var sum = 0f
            for (i in 0 until n) sum += abs(a.uvCoords[i] - b.uvCoords[i])
            return sum / max(1, n)
        }
        assertTrue("LSCM and Conformal should differ geometrically", diffCoords(lscm, harm) > 1e-4f || lscm.uvVertexCount != harm.uvVertexCount)
        assertTrue("ABF and Conformal should differ geometrically", diffCoords(abf, harm) > 1e-4f || abf.uvVertexCount != harm.uvVertexCount)
    }

    // -------------------------------------------------------------------------
    // 2. MANUAL SEAMS, PARTIAL UNWRAP, SELECTION, TRANSFORMS, ISLANDS, PINNING
    // -------------------------------------------------------------------------

    @Test
    fun `seam mark clear toggle loops symmetry and auto suggest work accurately`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        var uv = UVMappingEngine.ensureUvData(cube)
        val allEdges = cube.buildEdgeToFaces().keys.toList()
        val firstEdge = allEdges.first()

        uv = SeamManagementSystem.markSeams(uv, setOf(firstEdge), cube, mirrorSymmetry = true, symmetryAxis = UvSymmetryAxis.X)
        assertTrue(firstEdge in uv.seamSet())
        assertTrue("Symmetric X seam mark on cube should select >= 1 edge", uv.seamEdges.isNotEmpty())

        uv = SeamManagementSystem.toggleSeams(uv, setOf(firstEdge))
        assertFalse(firstEdge in uv.seamSet())

        val loop = SeamManagementSystem.selectSeamLoops(cube, uv, setOf(firstEdge), followGeometryLoop = true)
        assertTrue("Cube edge loop should trace >= 2 edges (got ${loop.size})", loop.size >= 2)

        uv = SeamManagementSystem.clearAllSeams(uv)
        assertEquals(0, uv.seamEdges.size)

        val sphere = EditableMesh.fromSceneObject(makePrimitiveObj("s", "Sphere", PrimitiveType.UV_SPHERE, segments = 10))
        val suggested = SeamManagementSystem.suggestAutoSeams(sphere, angleThresholdDeg = 40f, symmetricX = true)
        assertTrue("Auto seams on closed sphere must cut topology", suggested.isNotEmpty())
    }

    @Test
    fun `partial selected-face unwrap preserves unselected face UVs`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val baseUv = UVMappingEngine.ensureUvData(cube)
        val before = baseUv.activeMap!!
        val beforeOffsets = before.buildFaceOffsets()
        val keptFace = 5
        val keptCoordsBefore = (0 until before.faceUvCounts[keptFace]).map { k ->
            val vi = before.faceUvIndices[beforeOffsets[keptFace] + k]
            before.uvCoords[vi * 2] to before.uvCoords[vi * 2 + 1]
        }

        val (after, _) = AutomaticUVUnwrapper.unwrap(
            cube, baseUv, UvUnwrapMethod.PLANAR,
            projectionSettings = UvProjectionSettings(axis = UvProjectionAxis.Y, scaleU = 0.5f, scaleV = 0.5f),
            targetFaces = setOf(0, 1)
        )
        assertAllFiniteAndMapped(cube, after, "PartialPlanar")
        val afterOffsets = after.buildFaceOffsets()
        val keptCoordsAfter = (0 until after.faceUvCounts[keptFace]).map { k ->
            val vi = after.faceUvIndices[afterOffsets[keptFace] + k]
            after.uvCoords[vi * 2] to after.uvCoords[vi * 2 + 1]
        }
        for (i in keptCoordsBefore.indices) {
            assertEquals(keptCoordsBefore[i].first, keptCoordsAfter[i].first, 1e-4f)
            assertEquals(keptCoordsBefore[i].second, keptCoordsAfter[i].second, 1e-4f)
        }
    }

    @Test
    fun `uv selection modes sync transforms align snap straighten and island CRUD work end-to-end`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val baseUv = UVMappingEngine.ensureUvData(cube)
        var map = UVProjectionSystem.projectBoxCubic(cube, baseUv.activeMap!!, UvProjectionSettings())
        assertTrue("Box cube should have multiple islands", map.islands.size >= 4)

        val allSel = UVSelectionSystem.selectAll(map, UvSelectionMode.ISLAND)
        assertEquals(map.islands.size, allSel.selectedIslandIds.size)
        val invSel = UVSelectionSystem.invertSelection(map, allSel)
        assertTrue(invSel.selectedIslandIds.isEmpty())

        val firstIsl = map.islands.first()
        val cu = (firstIsl.minU + firstIsl.maxU) * 0.5f
        val cv = (firstIsl.minV + firstIsl.maxV) * 0.5f
        val tapSel = UVSelectionSystem.pickTap(map, cu, cv, 0.2f, UvSelectionState(UvSelectionMode.ISLAND), additive = false)
        assertTrue("Tap inside island centroid should select island", tapSel.selectedIslandIds.isNotEmpty())

        val boxSel = UVSelectionSystem.boxSelect(map, 0f, 0f, 1f, 1f, UvSelectionState(UvSelectionMode.VERTEX), additive = false)
        assertEquals(map.uvVertexCount, boxSel.selectedUvVertices.size)

        val lassoPoly = listOf(-0.1f to -0.1f, 1.1f to -0.1f, 1.1f to 1.1f, -0.1f to 1.1f)
        val lassoSel = UVSelectionSystem.lassoSelect(map, lassoPoly, UvSelectionState(UvSelectionMode.FACE), additive = false)
        assertEquals(map.faceCount, lassoSel.selectedFaces.size)

        val boundSel = UVSelectionSystem.selectBoundaryUvs(map)
        assertTrue(boundSel.selectedUvEdges.isNotEmpty() || boundSel.selectedUvVertices.isNotEmpty())

        val from3D = UVSelectionSystem.syncFromMeshSelection(cube, map, emptySet(), emptySet(), setOf(0, 1), UvSelectionMode.FACE)
        assertEquals(setOf(0, 1), from3D.selectedFaces)
        val (v3, _, f3) = UVSelectionSystem.syncToMeshSelection(cube, map, from3D)
        assertTrue(0 in f3 && 1 in f3 && v3.isNotEmpty())

        val verts0 = UVSelectionSystem.resolveSelectedUvVertices(map, UvSelectionState(UvSelectionMode.ISLAND, selectedIslandIds = setOf(firstIsl.id)))
        val origU0 = map.uvCoords[verts0.first() * 2]
        map = UVTransformTools.moveUvs(cube, map, verts0, 0.05f, -0.02f)
        assertEquals(origU0 + 0.05f, map.uvCoords[verts0.first() * 2], 1e-4f)

        map = UVTransformTools.rotateUvs(cube, map, verts0, 45f)
        map = UVTransformTools.scaleUvs(cube, map, verts0, 1.1f, 0.9f)
        map = UVTransformTools.scaleIslandsAroundCentroids(cube, map, setOf(firstIsl.id), 0.85f, 0.85f)
        map = UVTransformTools.applyNumericTransform(cube, map, verts0, UvNumericTransform(translateU = 0.01f, rotationDeg = 15f, scaleU = 1f, scaleV = 1f))
        map = UVTransformTools.mirrorUvs(cube, map, verts0, horizontal = true)
        map = UVTransformTools.flipIslands(cube, map, setOf(firstIsl.id), horizontal = false)
        for (am in UvAlignMode.entries) {
            map = UVTransformTools.alignOrDistributeIslands(cube, map, map.islands.map { it.id }.toSet(), am)
        }
        map = UVTransformTools.snapToGrid(cube, map, verts0, subdivisions = 8)
        for (vi in verts0) {
            val u = map.uvCoords[vi * 2]
            assertEquals("Grid snap at 1/8", Math.round(u * 8f) / 8f, u, 1e-4f)
        }
        map = UVTransformTools.snapToPixels(cube, map, verts0)

        // Straighten edges & island boundaries
        val sampleEdges = boundSel.selectedUvEdges.take(2).toSet()
        map = UVIslandManager.straightenUvEdges(cube, map, sampleEdges)
        map = UVIslandManager.straightenIslandBoundaries(cube, map, setOf(map.islands.first().id))

        // Island CRUD: rename, group, UDIM 1002, split, merge, detach, delete face UVs
        val targetId = map.islands.first().id
        map = UVIslandManager.renameIsland(map, targetId, "HeroPanel")
        assertEquals("HeroPanel", map.islands.first { it.id == targetId }.name)

        map = UVIslandManager.groupIslands(map, setOf(targetId), "Chassis")
        assertEquals("Chassis", map.islands.first { it.id == targetId }.groupName)

        map = UVIslandManager.moveIslandsToUdimTile(cube, map, setOf(targetId), 1002)
        val movedIsl = map.islands.first { it.id == targetId }
        assertTrue("Island moved to UDIM 1002 must have minU >= 1.0 (was ${movedIsl.minU})", movedIsl.minU >= 0.99f)

        val planarCube = UVProjectionSystem.projectPlanar(cube, baseUv.activeMap!!, UvProjectionSettings())
        val splitMap = UVIslandManager.splitIsland(cube, planarCube, setOf(0, 1))
        assertTrue("Split should produce >= 2 islands (got ${splitMap.islands.size})", splitMap.islands.size >= 2)
        val (mergedMap, mergedCount) = UVIslandManager.mergeCompatibleIslands(cube, splitMap, splitMap.islands.map { it.id }.toSet())
        assertTrue("Merge should stitch vertices or reduce island count", mergedCount > 0 || mergedMap.islands.size < splitMap.islands.size)

        val detached = UVIslandManager.detachDuplicateIslandUvs(cube, splitMap, setOf(splitMap.islands.first().id))
        assertEquals(splitMap.faceCount, detached.faceCount)

        val deleted = UVIslandManager.deleteUvForFaces(cube, splitMap, setOf(0))
        val delMetrics = UVDistortionAnalyzer.analyze(cube, deleted)
        assertTrue("Deleting face 0 UV should report missing UV face", delMetrics.perFaceMissing.count { it } >= 1)
    }

    @Test
    fun `pinning holds pinned UV coordinates strictly across relaxUvs and optimizeUvs reduces stretch`() {
        val verts = ArrayList<Vec3>()
        val faces = ArrayList<IntArray>()
        val n = 4
        for (j in 0..n) {
            for (i in 0..n) {
                verts += Vec3(i.toFloat(), 0f, j.toFloat())
            }
        }
        for (j in 0 until n) {
            for (i in 0 until n) {
                val a = j * (n + 1) + i
                val b = a + 1
                val c = a + (n + 1) + 1
                val d = a + (n + 1)
                faces += intArrayOf(a, b, c, d)
            }
        }
        val grid = EditableMesh(verts, faces)
        val uvData = UVMappingEngine.ensureUvData(grid)
        var map = UVProjectionSystem.projectPlanar(grid, uvData.activeMap!!, UvProjectionSettings(axis = UvProjectionAxis.Y))

        val pinA = 0
        val pinB = map.uvVertexCount - 1
        val pinSet = setOf(pinA, pinB)
        map = UVTransformTools.pinVertices(map, pinSet)
        val pinnedSel = UVSelectionSystem.selectPinnedUvs(map)
        assertEquals(pinSet, pinnedSel.selectedUvVertices)

        val ax = map.uvCoords[pinA * 2]; val ay = map.uvCoords[pinA * 2 + 1]
        val bx = map.uvCoords[pinB * 2]; val by = map.uvCoords[pinB * 2 + 1]

        val center = map.uvVertexCount / 2
        val perturbedCoords = map.uvCoords.copyOf()
        perturbedCoords[center * 2] += 0.22f
        perturbedCoords[center * 2 + 1] -= 0.18f
        val stretchedMap = UVIslandManager.rebuildIslands(grid, map.copy(uvCoords = perturbedCoords))
        val stretchBefore = UVDistortionAnalyzer.analyze(grid, stretchedMap).maxStretch

        val relaxed = UVTransformTools.relaxUvs(grid, stretchedMap, iterations = 15, strength = 0.5f, lockBoundary = true)
        assertEquals(ax, relaxed.uvCoords[pinA * 2], 1e-5f)
        assertEquals(ay, relaxed.uvCoords[pinA * 2 + 1], 1e-5f)
        assertEquals(bx, relaxed.uvCoords[pinB * 2], 1e-5f)
        assertEquals(by, relaxed.uvCoords[pinB * 2 + 1], 1e-5f)
        val stretchAfterRelax = UVDistortionAnalyzer.analyze(grid, relaxed).maxStretch
        assertTrue("Relax should reduce peak stretch ($stretchAfterRelax < $stretchBefore)", stretchAfterRelax < stretchBefore)

        val optimized = UVTransformTools.optimizeUvs(grid, stretchedMap, iterations = 12)
        val stretchAfterOpt = UVDistortionAnalyzer.analyze(grid, optimized).maxStretch
        assertTrue("Optimize should reduce peak stretch ($stretchAfterOpt < $stretchBefore)", stretchAfterOpt < stretchBefore)

        val unpinned = UVTransformTools.unpinVertices(relaxed, pinSet)
        assertEquals(0, unpinned.pinnedUvVertices.size)
    }

    // -------------------------------------------------------------------------
    // 3. PACKING, UDIM OVERFLOW, TEXEL DENSITY, VALIDATION & INTENTIONAL MIRROR OVERLAP
    // -------------------------------------------------------------------------

    @Test
    fun `packing produces non-overlapping bounds and supports multi-tile UDIM overflow`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val base = UVProjectionSystem.projectBoxCubic(cube, UVMappingEngine.ensureUvData(cube).activeMap!!, UvProjectionSettings())
        val packed = UVPackingEngine.packIslands(
            cube, base,
            UvPackingSettings(textureResolution = 1024, islandMargin = 0.02f, pixelPadding = 8, allowRotation = true, allowScaling = true, efficiency = UvPackingEfficiency.HIGH)
        )
        assertTrue("Coverage must be > 0 (got ${packed.coveragePercent})", packed.coveragePercent > 5f)
        val metrics = UVDistortionAnalyzer.analyze(cube, packed.uvMap)
        assertTrue("Packed cube must have 0 overlaps", metrics.overlappingFaces.isEmpty())
        assertEquals("Packed cube must have 0 OOB faces", 0, metrics.perFaceOutOfBounds.count { it })

        val hugeCoords = base.uvCoords.copyOf()
        for (i in hugeCoords.indices) hugeCoords[i] *= 2.8f
        val hugeMap = UVIslandManager.rebuildIslands(cube, base.copy(uvCoords = hugeCoords))
        val udimPacked = UVPackingEngine.packIslands(
            cube, hugeMap,
            UvPackingSettings(allowScaling = false, preserveIslandScale = true, allowMultiTileOverflow = true, islandMargin = 0.02f)
        )
        assertTrue("UDIM overflow should spill onto >= 2 tiles (got ${udimPacked.usedUdimTiles.size})", udimPacked.usedUdimTiles.size >= 2)
    }

    @Test
    fun `validation detects stretch overlap OOB missing NaN and autoFixSafe preserves intentional mirrored overlaps until confirmed`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        var uvData = UVMappingEngine.ensureUvData(cube)
        val base = UVProjectionSystem.projectBoxCubic(cube, uvData.activeMap!!, UvProjectionSettings())
        assertTrue(base.islands.size >= 2)

        val i0 = base.islands[0]
        val i1 = base.islands[1]
        val i1Verts = UVSelectionSystem.resolveSelectedUvVertices(base, UvSelectionState(UvSelectionMode.ISLAND, selectedIslandIds = setOf(i1.id)))
        val du = (i0.minU + i0.maxU) * 0.5f - (i1.minU + i1.maxU) * 0.5f
        val dv = (i0.minV + i0.maxV) * 0.5f - (i1.minV + i1.maxV) * 0.5f
        var stacked = UVTransformTools.moveUvs(cube, base, i1Verts, du, dv)

        // 1) Without intentional flag -> reported as unintended overlap
        val rawMetrics = UVDistortionAnalyzer.analyze(cube, stacked)
        assertTrue("Stacked islands must be detected as unintended overlap", rawMetrics.overlappingFaces.isNotEmpty())

        // 2) Mark island pair as intentional mirrored overlap -> autoFixSafe(false) MUST preserve it!
        val intentionalIds = setOf(i0.id, i1.id)
        stacked = stacked.copy(intentionalOverlapIslandIds = intentionalIds)
        val mirroredMetrics = UVDistortionAnalyzer.analyze(cube, stacked)
        assertTrue("Should classify overlap as intentional mirrored", mirroredMetrics.intentionalOverlapFaces.isNotEmpty())
        assertTrue("Unintended overlap count should be 0 when explicitly mirrored", mirroredMetrics.overlappingFaces.isEmpty())

        uvData = UVMappingEngine.replaceActiveMap(uvData, stacked)
        val (safeFixed, _) = UVValidationEngine.autoFixSafe(cube, uvData, allowRemoveIntentionalOverlaps = false)
        val safeMetrics = UVDistortionAnalyzer.analyze(cube, safeFixed.activeMap!!)
        assertTrue(
            "autoFixSafe(allowRemoveIntentionalOverlaps=false) MUST preserve intentional mirrored overlaps",
            safeMetrics.intentionalOverlapFaces.isNotEmpty()
        )

        // 3) Explicitly confirming allowRemoveIntentionalOverlaps = true separates them
        val (forcedFixed, _) = UVValidationEngine.autoFixSafe(cube, uvData, allowRemoveIntentionalOverlaps = true)
        val forcedMetrics = UVDistortionAnalyzer.analyze(cube, forcedFixed.activeMap!!)
        assertTrue("Confirmed autofix should resolve all unintended overlaps", forcedMetrics.overlappingFaces.isEmpty())
        assertTrue("Confirmed autofix should clear intentional overlap count", forcedMetrics.intentionalOverlapFaces.isEmpty())

        // 4) NaN + OOB + missing UV detection & sanitization
        val badCoords = base.uvCoords.copyOf()
        badCoords[0] = Float.NaN
        badCoords[2] = 2.5f
        val badMap = base.copy(uvCoords = badCoords, faceUvIndices = base.faceUvIndices.copyOf().also { it[it.size - 1] = -1 })
        val badData = UVMappingEngine.replaceActiveMap(uvData, badMap)
        val report = UVValidationEngine.validate("c", cube, badData)
        assertTrue("Report should flag issues on NaN/OOB/missing map", report.issues.isNotEmpty())
        assertTrue("Score should drop below 100 (got ${report.score})", report.score < 100)
        val (sanitized, actions) = UVValidationEngine.autoFixSafe(cube, badData)
        assertTrue("Sanitize actions should be non-empty", actions.isNotEmpty())
        assertAllFiniteAndMapped(cube, sanitized.activeMap!!, "SanitizedAutoFix")
    }

    @Test
    fun `texel density summary applyTarget and matchIslands equalize densities`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE, paramA = 2.0f))
        var map = UVProjectionSystem.projectBoxCubic(cube, UVMappingEngine.ensureUvData(cube).activeMap!!, UvProjectionSettings())
        val firstId = map.islands.first().id
        map = UVTransformTools.scaleIslandsAroundCentroids(cube, map, setOf(firstId), 0.35f, 0.35f)
        val before = TexelDensityManager.calculateSummary(cube, map)
        assertTrue("Shrunk island should create texel variance", before.varianceRatio > 1.5f)

        val matched = TexelDensityManager.matchIslandsDensity(cube, map)
        val afterMatch = TexelDensityManager.calculateSummary(cube, matched)
        assertTrue("matchIslandsDensity should reduce variance (${afterMatch.varianceRatio} < ${before.varianceRatio})", afterMatch.varianceRatio < before.varianceRatio)

        val targeted = TexelDensityManager.applyTargetDensity(cube, matched, targetPxPerMeter = 256f)
        val afterTarget = TexelDensityManager.calculateSummary(cube, targeted)
        assertEquals("Average texel density should approach 256 px/m", 256f, afterTarget.averageDensity, 25f)
    }

    // -------------------------------------------------------------------------
    // 4. MULTIPLE UV MAPS & 26 SPECIALIZED PRESETS (INCLUDING SEPARATE LIGHTMAP UV1)
    // -------------------------------------------------------------------------

    @Test
    fun `multiple UV maps CRUD and last-map guard work cleanly`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        var uv = UVMappingEngine.ensureUvData(cube)
        assertEquals(1, uv.maps.size)

        val guarded = UVMappingEngine.deleteUvMap(uv, uv.activeMapId)
        assertEquals(1, guarded.maps.size)

        uv = UVMappingEngine.createUvMap(cube, uv, name = "DetailUV", purpose = UvMapPurpose.DECAL, resolution = 2048)
        assertEquals(2, uv.maps.size)
        val detailId = uv.activeMapId
        assertEquals("DetailUV", uv.activeMap?.name)

        uv = UVMappingEngine.renameUvMap(uv, detailId, "DecalUV")
        assertEquals("DecalUV", uv.activeMap?.name)

        uv = UVMappingEngine.duplicateUvMap(uv, detailId)
        assertEquals(3, uv.maps.size)

        val visBefore = uv.activeMap!!.isVisible
        uv = UVMappingEngine.toggleUvMapVisibility(uv, uv.activeMapId)
        assertEquals(!visBefore, uv.activeMap!!.isVisible)

        uv = UVMappingEngine.deleteUvMap(uv, uv.activeMapId)
        assertEquals(2, uv.maps.size)

        uv = UVMappingEngine.createLightmapUvMap(cube, uv, resolution = 512)
        assertEquals(3, uv.maps.size)
        assertNotNull(uv.lightmapMapId)
        val lm = uv.maps.first { it.id == uv.lightmapMapId }
        assertEquals(UvMapPurpose.LIGHTMAP, lm.purpose)
        assertTrue(UVDistortionAnalyzer.analyze(cube, lm).overlappingFaces.isEmpty())
    }

    @Test
    fun `all 26 specialized presets execute cleanly and GAME_LIGHTMAP creates separate UV1 without overwriting UV0`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val initialUv = UVMappingEngine.ensureUvData(cube)
        val uv0Id = initialUv.activeMapId
        val uv0CoordsSnapshot = initialUv.activeMap!!.uvCoords.copyOf()

        assertEquals(26, UvSpecializedPreset.entries.size)
        for (preset in UvSpecializedPreset.entries) {
            val (outUv, summary) = AutomaticUVUnwrapper.applySpecializedPreset(cube, initialUv, preset)
            assertTrue("Preset ${preset.name} summary blank", summary.isNotBlank())
            assertAllFiniteAndMapped(cube, outUv.activeMap!!, preset.name)
        }

        val (withLm, _) = AutomaticUVUnwrapper.applySpecializedPreset(cube, initialUv, UvSpecializedPreset.GAME_LIGHTMAP)
        assertEquals("GAME_LIGHTMAP must add separate UV channel", 2, withLm.maps.size)
        val preservedUv0 = withLm.maps.first { it.id == uv0Id }
        assertArrayEquals("UV0 coords must NOT be overwritten by GAME_LIGHTMAP", uv0CoordsSnapshot, preservedUv0.uvCoords, 1e-6f)
        val lm = withLm.maps.first { it.id == withLm.lightmapMapId }
        assertEquals(UvMapPurpose.LIGHTMAP, lm.purpose)
        assertTrue(UVDistortionAnalyzer.analyze(cube, lm).overlappingFaces.isEmpty())

        val prep = UVMappingEngine.bakePhase5PrepInfo(cube, withLm)
        assertNotNull("Prep info should report separate lightmap channel", prep.lightmapMapName)
        assertTrue("Prep info should report lightmap bake ready", prep.readyForLightmapBaking)
        assertTrue("Prep info should report texture painting ready", prep.readyForTexturePainting)
    }

    // -------------------------------------------------------------------------
    // 5. MULTI-OBJECT SHARED ATLAS (WITHOUT MERGING 3D GEOMETRY)
    // -------------------------------------------------------------------------

    @Test
    fun `multi-object batch unwrap shared atlas keeps objects separate with non-overlapping combined UVs`() {
        val objA = makePrimitiveObj("a", "BoxA", PrimitiveType.CUBE, posX = -2.0)
        val objB = makePrimitiveObj("b", "BoxB", PrimitiveType.CUBE, paramA = 1.5f, posX = 2.0)
        val unwrapped = MultiObjectUVManager.batchUnwrap(listOf(objA, objB), UvUnwrapMethod.BOX_CUBIC)
        assertEquals(2, unwrapped.size)

        val matched = MultiObjectUVManager.matchTexelDensityAcrossObjects(unwrapped, explicitTargetDensity = 256f)
        assertEquals(2, matched.size)

        val atlasPacked = MultiObjectUVManager.packSharedAtlas(matched, UvPackingSettings(textureResolution = 1024, islandMargin = 0.02f, pixelPadding = 6))
        assertEquals("Shared atlas must NOT merge 3D objects", 2, atlasPacked.size)
        assertEquals("a", atlasPacked[0].id)
        assertEquals("b", atlasPacked[1].id)

        val islsA = atlasPacked[0].uvData!!.activeMap!!.islands
        val islsB = atlasPacked[1].uvData!!.activeMap!!.islands
        assertTrue(islsA.isNotEmpty() && islsB.isNotEmpty())
        for (ia in islsA) {
            assertTrue("Island A inside [0,1]", ia.minU >= -1e-3f && ia.maxU <= 1.001f && ia.minV >= -1e-3f && ia.maxV <= 1.001f)
            for (ib in islsB) {
                val overlapU = ia.minU < ib.maxU - 1e-3f && ia.maxU > ib.minU + 1e-3f
                val overlapV = ia.minV < ib.maxV - 1e-3f && ia.maxV > ib.minV + 1e-3f
                assertFalse("Shared atlas overlap between A(${ia.id}) and B(${ib.id})", overlapU && overlapV)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 6. PHASE 2 MESH EDITING INTEGRATION & PHASE 3 RIGGING INTEGRITY
    // -------------------------------------------------------------------------

    @Test
    fun `phase 2 mesh edits extrude inset subdivide transform join and separate sync uvData safely`() {
        val cube = EditableMesh.fromSceneObject(makePrimitiveObj("c", "Cube", PrimitiveType.CUBE))
        val uv0 = UVMappingEngine.ensureUvData(cube)

        val moved = MeshEditingEngine.transformVertices(cube, setOf(0), TransformTool3D.MOVE, 0.3f, 0.2f, 0f)
        val afterMove = UVMeshIntegration.syncAfterEdit(cube, moved, uv0, "Move Vertex")!!
        assertEquals(uv0.activeMap!!.uvVertexCount, afterMove.activeMap!!.uvVertexCount)
        assertFalse(afterMove.needsReunwrapWarning)

        val (extruded, _) = MeshEditingEngine.extrudeFaces(cube, setOf(0), amount = 0.5f)
        val afterExtrude = UVMeshIntegration.syncAfterEdit(cube, extruded, uv0, "Extrude")!!
        assertEquals(extruded.faces.size, afterExtrude.activeMap!!.faceCount)

        val (inset, _) = MeshEditingEngine.insetFaces(cube, setOf(0), thickness = 0.25f)
        val afterInset = UVMeshIntegration.syncAfterEdit(cube, inset, uv0, "Inset")!!
        assertEquals(inset.faces.size, afterInset.activeMap!!.faceCount)

        val sub = MeshEditingEngine.subdivideSimple(cube, levels = 1)
        val afterSub = UVMeshIntegration.syncAfterEdit(cube, sub, uv0, "Subdivide")!!
        assertEquals(sub.faces.size, afterSub.activeMap!!.faceCount)

        val mergedMesh = MeshEditingEngine.mergeMeshes(listOf(cube, cube))
        val joinedUv = UVMeshIntegration.mergeUvDataForJoin(listOf(cube to uv0, cube to uv0), mergedMesh)!!
        assertEquals(mergedMesh.faces.size, joinedUv.activeMap!!.faceCount)

        val sepFaces = setOf(0, 1)
        val sepMesh = EditableMesh(cube.vertices.toMutableList(), sepFaces.map { cube.faces[it].copyOf() }.toMutableList())
        val sepUv = UVMeshIntegration.extractUvDataForSeparated(cube, sepMesh, uv0)!!
        assertEquals(2, sepUv.activeMap!!.faceCount)
    }

    @Test
    fun `phase 3 rigged humanoid mesh retains 100 percent bone weights rest vertices and topology after UV unwrap edit and pack`() {
        val humanAsm = DomainAssetGenerators.generateHumanCharacter("hum_uv")
        val torso = humanAsm.objects.first { it.kind == ObjectKind3D.MESH }
        val (armatureData, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(torso, humanAsm.objects, SkeletonProfile.HUMANOID)
        val armObj = SceneObject3D(id = "arm_1", name = "HumanoidRig", kind = ObjectKind3D.ARMATURE, armatureData = armatureData)
        val boundTorso = SkinningAndWeightEngine.bindAutomatic(torso, armObj, armatureData, humanAsm.objects)
        assertNotNull("Test fixture must be bound", boundTorso.rigBinding)

        val mesh = EditableMesh.fromSceneObject(boundTorso)
        val ensured = UVMappingEngine.ensureUvData(mesh, boundTorso.uvData)
        val (unwrapped, seams) = AutomaticUVUnwrapper.unwrap(mesh, ensured, UvUnwrapMethod.SMART_UV_PROJECT)
        val packed = UVPackingEngine.packIslands(mesh, unwrapped, UvPackingSettings()).uvMap
        val withLm = UVMappingEngine.createLightmapUvMap(mesh, UVMappingEngine.replaceActiveMap(ensured, packed).copy(seamEdges = seams))

        val after = UVRiggingCompatibility.applyUvSafelyToRiggedObject(boundTorso, mesh, withLm)
        val check = UVRiggingCompatibility.verifyRigIntegrity(boundTorso, after)
        assertTrue("Rig integrity broken after UV workflow: ${check.message}", check.intact)
        assertTrue("Bone weights preserved", check.weightGroupsIntact)
        assertTrue("Rest pose preserved", check.restPoseIntact)
        assertEquals(check.vertexCountBefore, check.vertexCountAfter)
        assertEquals(2, after.uvData!!.maps.size)
    }

    // -------------------------------------------------------------------------
    // 7. PHASE 1 UNIVERSAL I/O ROUND-TRIP (MULTI-UV + CORNER SEAMS + WARNINGS)
    // -------------------------------------------------------------------------

    @Test
    fun `universal 3D export and import preserve primary and lightmap UV channels across GLB GLTF VRM OBJ FBX DAE USDA and report honest STL 3MF AMF warnings`() {
        val rawObj = makePrimitiveObj("cube_io", "ExportCube", PrimitiveType.CUBE)
        val mesh = EditableMesh.fromSceneObject(rawObj)
        var uv = UVMappingEngine.ensureUvData(mesh)
        val (smart, seams) = AutomaticUVUnwrapper.smartUvProject(mesh, uv, uv.activeMap!!)
        uv = UVMappingEngine.replaceActiveMap(uv, smart).copy(seamEdges = seams)
        uv = UVMappingEngine.createLightmapUvMap(mesh, uv, resolution = 512)
        val objWithTwoUvs = UVRiggingCompatibility.applyUvSafelyToRiggedObject(rawObj, mesh, uv)
        assertEquals(2, objWithTwoUvs.uvData!!.maps.size)

        val doc = makeDoc(listOf(objWithTwoUvs), "UvRoundTrip")
        val uScene = Universal3DEngine.fromProjectDocument(doc)
        assertEquals("UniversalMesh should carry 1 extra UV channel", 1, uScene.meshes.first().extraUvChannels.size)
        assertTrue(
            "Corner-expanded export mesh should split cube seam verts (> 8, got ${uScene.meshes.first().positions.size / 3})",
            uScene.meshes.first().positions.size / 3 > 8
        )

        val multiUvFormats = listOf(
            FileFormatId.GLB,
            FileFormatId.GLTF,
            FileFormatId.VRM,
            FileFormatId.FBX,
            FileFormatId.DAE,
            FileFormatId.USDA
        )
        for (fmt in multiUvFormats) {
            val exported = Universal3DEngine.exportScene3D(uScene, fmt, "uv_cube", ExportOptions3D())
            assertTrue("${fmt.name}: export bytes empty", exported.primaryBytes.isNotEmpty())
            assertNotNull("${fmt.name}: uvCompatibilityReport should be attached", exported.uvCompatibilityReport)
            assertTrue("${fmt.name}: supportsUvs should be true", exported.uvCompatibilityReport!!.supportsUvs)
            assertTrue("${fmt.name}: supportsMultipleUvMaps should be true", exported.uvCompatibilityReport!!.supportsMultipleUvMaps)

            val reimported = Universal3DEngine.importScene3D(
                fmt,
                exported.primaryBytes,
                exported.primaryFileName,
                com.heaven.editor.studio.android.io.ImportOptions(siblingFiles = exported.companionFiles)
            )
            assertTrue("${fmt.name}: reimported meshes empty", reimported.meshes.isNotEmpty())
            val rm = reimported.meshes.first()
            assertTrue("${fmt.name}: primary UVs lost on round-trip", rm.uvs != null && rm.uvs!!.isNotEmpty())
            assertTrue("${fmt.name}: extra UV1/Lightmap channel lost on round-trip", rm.extraUvChannels.isNotEmpty())

            val reDoc = Universal3DEngine.toProjectDocument(reimported, "Re_${fmt.name}")
            val reObj = reDoc.state3D.objects.first { it.kind == ObjectKind3D.MESH }
            assertNotNull("${fmt.name}: reconstructed MeshUvData missing", reObj.uvData)
            assertTrue("${fmt.name}: expected >= 2 reconstructed UV maps", reObj.uvData!!.maps.size >= 2)
        }

        // OBJ: single UV channel preserved + honest multi-UV drop warning
        val objExp = Universal3DEngine.exportScene3D(uScene, FileFormatId.OBJ, "uv_cube", ExportOptions3D())
        assertTrue(objExp.uvCompatibilityReport!!.supportsUvs)
        assertFalse(objExp.uvCompatibilityReport!!.supportsMultipleUvMaps)
        assertTrue("OBJ should warn about extra UV channel drop", objExp.uvCompatibilityReport!!.warnings.isNotEmpty())
        val objRe = Universal3DEngine.importScene3D(FileFormatId.OBJ, objExp.primaryBytes, objExp.primaryFileName)
        assertTrue("OBJ primary UVs preserved", objRe.meshes.first().uvs != null && objRe.meshes.first().uvs!!.isNotEmpty())

        // STL / 3MF / AMF: honest supportsUvs == false warning
        for (noUvFmt in listOf(FileFormatId.STL, FileFormatId.FMT_3MF, FileFormatId.AMF)) {
            val rep = UVImportExportAdapter.inspectUvExportCompatibility(noUvFmt, uScene)
            assertFalse("${noUvFmt.name} must report supportsUvs=false", rep.supportsUvs)
            assertTrue("${noUvFmt.name} must include UV drop warning", rep.warnings.isNotEmpty())
        }
    }

    // -------------------------------------------------------------------------
    // 8. HIGH-POLY PERFORMANCE & STABILITY BENCHMARK (~2,880+ TRIANGLES)
    // -------------------------------------------------------------------------

    @Test
    fun `high-poly sphere UV smart unwrap packing and validation complete stably within budget`() {
        val hiObj = makePrimitiveObj("hi", "HiSphere", PrimitiveType.UV_SPHERE, segments = 48)
        val baseMesh = EditableMesh.fromSceneObject(hiObj)
        val mesh = MeshEditingEngine.subdivideSimple(baseMesh, levels = 1)
        val triCount = mesh.faces.sumOf { (it.size - 2).coerceAtLeast(0) }
        assertTrue("Expected high-poly mesh >= 2500 tris (got $triCount)", triCount >= 2500)

        val t0 = System.nanoTime()
        val base = UVMappingEngine.ensureUvData(mesh)
        val (smart, seams) = AutomaticUVUnwrapper.smartUvProject(
            mesh, base, base.activeMap!!,
            SmartUvSettings(angleThresholdDeg = 60f, islandMargin = 0.015f)
        )
        val t1 = System.nanoTime()
        val packed = UVPackingEngine.packIslands(mesh, smart, UvPackingSettings(efficiency = UvPackingEfficiency.BALANCED))
        val t2 = System.nanoTime()
        val report = UVValidationEngine.validate("hi", mesh, UVMappingEngine.replaceActiveMap(base, packed.uvMap).copy(seamEdges = seams))
        val t3 = System.nanoTime()

        val unwrapMs = (t1 - t0) / 1_000_000.0
        val packMs = (t2 - t1) / 1_000_000.0
        val validateMs = (t3 - t2) / 1_000_000.0
        println("PHASE4_BENCHMARK: tris=$triCount islands=${packed.uvMap.islands.size} unwrapMs=${"%.1f".format(unwrapMs)} packMs=${"%.1f".format(packMs)} validateMs=${"%.1f".format(validateMs)} score=${report.score}")

        assertAllFiniteAndMapped(mesh, packed.uvMap, "HiSphere")
        assertTrue("Unwrap+Pack+Validate exceeded 15s budget", (unwrapMs + packMs + validateMs) < 15_000.0)
    }
}
