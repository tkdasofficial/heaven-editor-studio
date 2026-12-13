package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import org.junit.Assert.*
import org.junit.Test

class Phase2GeometryAndTopologyTest {

    private fun testCube(subdiv: Int = 1): EditableMesh =
        ProceduralGeometryEngine.createBox(2f, 2f, 2f, subdivisions = subdiv)

    @Test
    fun `all 14 primitives and PrimitiveParams generate valid non-empty topology`() {
        assertEquals(14, PrimitiveType.entries.size)
        PrimitiveType.entries.forEach { prim ->
            val customParams = PrimitiveParams(
                width = 3.0f,
                height = 2.0f,
                depth = 1.5f,
                radius = 1.25f,
                innerRadius = 0.55f,
                segments = 16,
                rings = 10,
                resolution = 6,
                subdivisions = 2,
                sides = 7
            )
            val obj = SceneObject3D(
                id = "p_${prim.name}",
                name = prim.label,
                kind = ObjectKind3D.MESH,
                primitiveType = prim,
                paramA = prim.defaultParamA,
                paramB = prim.defaultParamB,
                primitiveParams = customParams
            )
            val editable = ProceduralGeometryEngine.buildPrimitiveEditable(obj)
            val buffers = PrimitiveMeshGenerator.generateForObject(obj)
            assertTrue("${prim.label} should produce vertices", editable.vertices.isNotEmpty())
            assertTrue("${prim.label} should produce faces", editable.faces.isNotEmpty())
            assertTrue("${prim.label} should produce GPU triangles", buffers.triangleIndices.isNotEmpty())
            assertTrue("${prim.label} should produce GPU wire edges", buffers.wireIndices.isNotEmpty())
        }
    }

    @Test
    fun `procedural extrude revolve sweep arrays gears and hex bolts produce valid geometry`() {
        val star = List(10) { idx ->
            val a = idx * Math.PI * 2.0 / 10.0
            val r = if (idx % 2 == 0) 1.0f else 0.45f
            Pair((kotlin.math.cos(a) * r).toFloat(), (kotlin.math.sin(a) * r).toFloat())
        }
        val extruded = ProceduralGeometryEngine.extrudeProfile(star, height = 1.2f, steps = 3, taperTop = 0.8f)
        assertTrue(extruded.vertices.size >= 40)
        assertEquals(0, extruded.diagnostics().nonManifoldEdges)

        val revolved = ProceduralGeometryEngine.revolveProfile(
            profileRY = listOf(0.4f to -1f, 0.8f to 0f, 0.35f to 1f),
            segments = 16,
            angleDeg = 360f
        )
        assertTrue(revolved.faces.size >= 32)

        val swept = ProceduralGeometryEngine.sweepProfileAlongPath(
            path = listOf(Vec3(0f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(1f, 2f, 0f)),
            profileRadius = 0.25f,
            profileSides = 8
        )
        assertTrue(swept.vertices.size >= 24)

        val radialArr = ProceduralGeometryEngine.duplicateArray(testCube(), count = 5, radial = true, axis = "Y", spacing = 2f)
        assertEquals(testCube().vertices.size * 5, radialArr.vertices.size)

        val gear = ProceduralGeometryEngine.createParametricGear(teeth = 12)
        assertTrue(gear.vertices.size > 40)

        val bolt = ProceduralGeometryEngine.createHexBolt()
        assertTrue(bolt.vertices.size > 20)
    }

    @Test
    fun `mesh selection engine supports loop ring linked grow shrink and box select`() {
        val cube = testCube(subdiv = 3)
        val firstEdge = cube.uniqueEdges().first()
        val loop = MeshSelectionEngine.selectEdgeLoop(cube, firstEdge)
        assertTrue("Edge loop should select multiple connected edges", loop.size >= 2)

        val ring = MeshSelectionEngine.selectEdgeRing(cube, firstEdge)
        assertTrue("Edge ring should select parallel edges across quads", ring.isNotEmpty())

        val linked = MeshSelectionEngine.selectLinked(cube, setOf(0))
        assertEquals(cube.vertices.size, linked.size)

        val startSel = MeshSelectionSet(vertices = setOf(0))
        val grown = MeshSelectionEngine.growSelection(cube, startSel, EditSelectionMode.VERTEX)
        assertTrue(grown.vertices.size > 1)
        val shrunk = MeshSelectionEngine.shrinkSelection(cube, grown, EditSelectionMode.VERTEX)
        assertTrue(shrunk.vertices.size <= grown.vertices.size)
    }

    @Test
    fun `core 25 mesh editing operations produce real topology mutations`() {
        val base = testCube(subdiv = 1)
        val baseVerts = base.vertices.size
        val baseFaces = base.faces.size

        // Extrude Face
        val (extrudeMesh, _) = MeshEditingEngine.extrudeFaces(base, setOf(0), amount = 0.5f)
        assertTrue(extrudeMesh.vertices.size > baseVerts)
        assertTrue(extrudeMesh.faces.size >= baseFaces)

        // Extrude Individual Faces
        val (extrudeIndivMesh, _) = MeshEditingEngine.extrudeFaces(base, setOf(0, 1), amount = 0.4f, individual = true)
        assertTrue(extrudeIndivMesh.vertices.size >= baseVerts + 8)

        // Inset Face + Individual
        val (insetMesh, _) = MeshEditingEngine.insetFaces(base, setOf(0), thickness = 0.25f)
        assertTrue(insetMesh.faces.size > baseFaces)
        val (insetIndivMesh, _) = MeshEditingEngine.insetFaces(base, setOf(0, 1), thickness = 0.2f, individual = true)
        assertTrue(insetIndivMesh.faces.size > baseFaces)

        // Bevel Edges & Vertices
        val edges = base.uniqueEdges().take(2).toSet()
        val bevelE = MeshEditingEngine.bevelEdges(base, edges, width = 0.15f)
        assertTrue(bevelE.vertices.size > baseVerts)
        val bevelV = MeshEditingEngine.bevelVertices(base, setOf(0, 1), width = 0.15f)
        assertTrue(bevelV.vertices.size > baseVerts)

        // Subdivision (Simple + Catmull-Clark)
        val subSimple = MeshEditingEngine.subdivideSimple(base, levels = 1, targetFaces = setOf(0))
        assertTrue(subSimple.faces.size > baseFaces)
        val subCC = MeshEditingEngine.subdivideCatmullClark(base, levels = 1)
        assertEquals(baseFaces * 4, subCC.faces.size)

        // Merge & Weld
        val merged = MeshEditingEngine.mergeVertices(base, setOf(0, 1))
        assertTrue(merged.vertices.size < baseVerts)
        val dupForWeld = MeshEditingEngine.mergeMeshes(listOf(base, base))
        val (welded, mergedCnt) = MeshEditingEngine.weldByDistance(dupForWeld, threshold = 0.01f)
        assertTrue(mergedCnt > 0)
        assertTrue(welded.vertices.size <= baseVerts + 2)

        // Proportional Transform, Shrink/Fatten, Shear, Smooth, Flatten
        val prop = MeshEditingEngine.transformVertices(base, setOf(0), TransformTool3D.MOVE, 0.5f, 0f, 0f, proportional = true, proportionalRadius = 2.5f)
        assertNotEquals(base.vertices[0], prop.vertices[0])
        val fattened = MeshEditingEngine.shrinkFatten(base, setOf(0, 1, 2), distance = 0.2f)
        assertNotEquals(base.vertices[0], fattened.vertices[0])
        val sheared = MeshEditingEngine.shearGeometry(base, setOf(0, 1), amount = 0.3f)
        assertNotEquals(base.vertices[0], sheared.vertices[0])
        val smoothed = MeshEditingEngine.smoothGeometry(testCube(2), testCube(2).vertices.indices.toSet(), iterations = 2)
        assertEquals(testCube(2).vertices.size, smoothed.vertices.size)
        val flattened = MeshEditingEngine.flattenGeometry(testCube(2), setOf(0, 1, 2), strength = 1.0f)
        assertEquals(testCube(2).vertices.size, flattened.vertices.size)

        // Duplicate, Mirror, Separate, Delete
        val (dupedMesh, _) = MeshEditingEngine.duplicateGeometry(base, setOf(0), Vec3(1f, 0f, 0f))
        assertTrue(dupedMesh.vertices.size > baseVerts)
        val mirrored = MeshEditingEngine.mirrorGeometry(base, axis = "X")
        assertTrue(mirrored.faces.size > baseFaces)
        val (kept, detached) = MeshEditingEngine.separateBySelection(base, MeshSelectionSet(faces = setOf(0)), EditSelectionMode.FACE)
        assertTrue(kept.faces.isNotEmpty() && detached.faces.isNotEmpty())
        val twoBoxes = MeshEditingEngine.mergeMeshes(
            listOf(base, MeshEditingEngine.transformVertices(base, base.vertices.indices.toSet(), TransformTool3D.MOVE, 5f, 0f, 0f))
        )
        assertEquals(2, MeshEditingEngine.separateLooseParts(twoBoxes).size)
        val deleted = MeshEditingEngine.deleteSelected(base, MeshSelectionSet(faces = setOf(0)), EditSelectionMode.FACE)
        assertEquals(baseFaces - 1, deleted.faces.size)
    }

    @Test
    fun `part 3 advanced topology construction and cleanup operations execute validly`() {
        val cube = testCube(2)
        val e0 = cube.uniqueEdges().first()

        // Loop Cut, Knife, Bisect
        val (loopCutMesh, _) = MeshTopologyEngine.loopCut(cube, e0, cuts = 2)
        assertTrue(loopCutMesh.vertices.size > cube.vertices.size)
        val knifed = MeshTopologyEngine.knifeCutPlane(cube, Vec3(0f, 0.25f, 0f), Vec3(0f, 1f, 0f))
        assertTrue(knifed.vertices.size > cube.vertices.size)
        val bisected = MeshTopologyEngine.bisectPlane(cube, Vec3(0.25f, 0f, 0f), Vec3(1f, 0f, 0f), clearInner = true, clearOuter = false)
        assertTrue(bisected.faces.isNotEmpty())

        // Bridge, Fill, Grid Fill, Poke
        val openTop = MeshEditingEngine.deleteSelected(testCube(1), MeshSelectionSet(faces = setOf(0)), EditSelectionMode.FACE)
        val holes = MeshSelectionEngine.findHoleBoundaryEdges(openTop)
        assertTrue("Deleted top face must create boundary hole edges", holes.isNotEmpty())
        val filled = MeshTopologyEngine.fillHole(openTop, holes)
        assertTrue(filled.faces.size > openTop.faces.size)
        val gridFilled = MeshTopologyEngine.gridFill(openTop, holes)
        assertTrue(gridFilled.faces.size >= openTop.faces.size + 4)

        val poked = MeshTopologyEngine.pokeFaces(testCube(1), setOf(0))
        assertEquals(testCube(1).faces.size + 3, poked.faces.size)

        val twoLoops = MeshEditingEngine.mergeMeshes(
            listOf(
                ProceduralGeometryEngine.createCircle(1f, 6),
                MeshEditingEngine.transformVertices(
                    ProceduralGeometryEngine.createCircle(1f, 6),
                    (0 until 6).toSet(),
                    TransformTool3D.MOVE,
                    0f, 2f, 0f
                )
            )
        )
        val loopEdges = twoLoops.uniqueEdges()
        val bridged = MeshTopologyEngine.bridgeEdgeLoops(twoLoops, loopEdges.take(6).toSet(), loopEdges.drop(6).toSet())
        assertTrue(bridged.faces.size > twoLoops.faces.size)

        // Spin & Screw
        val profile = ProceduralGeometryEngine.createCircle(0.5f, 6)
        val spun = MeshTopologyEngine.spin(profile, setOf(0), steps = 6, angleDeg = 180f)
        assertTrue(spun.vertices.size > profile.vertices.size)
        val screwed = MeshTopologyEngine.screw(profile, setOf(0), steps = 8, screwOffset = 2f, angleDeg = 360f)
        assertTrue(screwed.vertices.size > profile.vertices.size)

        // Slides, Offset, Creases, Loop Removal, Dissolve
        val edgeSlid = MeshTopologyEngine.edgeSlide(cube, setOf(e0), 0.25f)
        assertEquals(cube.vertices.size, edgeSlid.vertices.size)
        val vertSlid = MeshTopologyEngine.vertexSlide(cube, setOf(0), 0.25f)
        assertEquals(cube.vertices.size, vertSlid.vertices.size)
        val faceSlid = MeshTopologyEngine.faceSlide(cube, setOf(0), 0.2f)
        assertEquals(cube.vertices.size, faceSlid.vertices.size)
        val edgeOffset = MeshTopologyEngine.edgeOffset(cube, setOf(e0), 0.15f)
        assertTrue(edgeOffset.faces.size >= cube.faces.size)

        val creased = MeshTopologyEngine.setVertexCrease(
            MeshTopologyEngine.setEdgeCrease(cube, setOf(e0), 0.9f),
            setOf(0),
            0.85f
        )
        assertEquals(0.9f, creased.edgeCreases[e0] ?: 0f, 0.001f)
        assertEquals(0.85f, creased.vertexCreases[0], 0.001f)

        val tri = MeshTopologyEngine.triangulate(testCube(1))
        assertTrue(tri.faces.all { it.size == 3 })
        val quadBack = MeshTopologyEngine.quadrangulate(tri)
        assertTrue(quadBack.faces.size < tri.faces.size)

        val normalFix = MeshTopologyEngine.recalculateNormalsConsistent(MeshTopologyEngine.flipNormals(testCube(1), setOf(0, 1)))
        assertEquals(testCube(1).faces.size, normalFix.faces.size)

        val dissolvedF = MeshTopologyEngine.dissolveFaces(cube, setOf(0, 1))
        assertTrue(dissolvedF.faces.size < cube.faces.size)

        val messy = testCube(1).also { it.addVertex(Vec3(99f, 99f, 99f)) }
        val cleaned = MeshTopologyEngine.cleanupMesh(messy)
        assertEquals(0, cleaned.diagnostics().looseVertices)
    }

    @Test
    fun `retopology decimation voxel remesh shrinkwrap and LODs succeed`() {
        val sphere = ProceduralGeometryEngine.createUvSphere(1.5f, segments = 20, rings = 12)
        val clustered = RetopologyEngine.decimateByClustering(sphere, targetRatio = 0.45f)
        assertTrue(clustered.vertices.size < sphere.vertices.size)

        val edgeCollapsed = RetopologyEngine.decimateEdgeCollapse(sphere, targetRatio = 0.5f)
        assertTrue(edgeCollapsed.vertices.size < sphere.vertices.size)

        val remeshed = RetopologyEngine.voxelRemesh(sphere, resolution = 10)
        assertTrue(remeshed.faces.isNotEmpty())

        val quadRetopo = RetopologyEngine.retopologizeQuadGrid(sphere, targetResolution = 8)
        assertTrue(quadRetopo.faces.all { it.size == 4 })

        val targetBox = ProceduralGeometryEngine.createBox(1.8f, 1.8f, 1.8f, 1)
        val wrapped = RetopologyEngine.shrinkwrapToTarget(sphere, targetBox)
        assertEquals(sphere.vertices.size, wrapped.vertices.size)

        val (lod0, lod1, lod2) = RetopologyEngine.generateLodVariants(sphere)
        assertTrue(lod0.faces.size >= lod1.faces.size && lod1.faces.size >= lod2.faces.size)
    }

    @Test
    fun `multi-segment rounded bevel generates curved profiles manifold topology and modifier integration`() {
        val cube = testCube(subdiv = 1)
        // Populate UVs on cube to verify UV interpolation across beveled vertices
        while (cube.uvs.size < cube.vertices.size) {
            val v = cube.vertices[cube.uvs.size]
            cube.uvs.add((v.x + 1f) * 0.5f to (v.y + 1f) * 0.5f)
        }
        val firstEdge = cube.uniqueEdges().first()

        // 1. 1-segment chamfer vs 4-segment circular bevel on a single edge
        val flat = MeshEditingEngine.bevelEdges(cube, setOf(firstEdge), width = 0.25f, segments = 1, profile = 0.5f)
        val roundFlat = MeshEditingEngine.bevelEdges(cube, setOf(firstEdge), width = 0.25f, segments = 4, profile = 0.15f)
        val roundCirc = MeshEditingEngine.bevelEdges(cube, setOf(firstEdge), width = 0.25f, segments = 4, profile = 0.5f)
        val roundTight = MeshEditingEngine.bevelEdges(cube, setOf(firstEdge), width = 0.25f, segments = 4, profile = 0.9f)

        assertTrue("4-segment bevel produces more faces than 1-segment chamfer", roundCirc.faces.size > flat.faces.size)
        assertEquals("UV count matches vertex count after bevel", roundCirc.vertices.size, roundCirc.uvs.size)

        val diag1Edge = roundCirc.diagnostics()
        assertEquals("Single-edge 4-seg cube bevel must have 0 non-manifold edges", 0, diag1Edge.nonManifoldEdges)
        assertEquals("Single-edge 4-seg cube bevel must stay watertight (0 holes)", 0, diag1Edge.holeBoundaryEdges)
        assertEquals("Zero degenerate faces allowed", 0, diag1Edge.degenerateFaces)

        // Compare max radial distance on newly created arc vertices for different profiles
        fun maxNewRadius(em: EditableMesh): Float =
            em.vertices.drop(cube.vertices.size).maxOf { v -> kotlin.math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z) }
        val rFlat = maxNewRadius(roundFlat)
        val rCirc = maxNewRadius(roundCirc)
        val rTight = maxNewRadius(roundTight)
        assertTrue("Circular profile (0.5) must bulge out further than flat profile (0.15): $rCirc > $rFlat", rCirc > rFlat)
        assertTrue("Sharp profile (0.9) hugs closer to original corner than circular (0.5): $rTight > $rCirc", rTight > rCirc)

        // 2. Full 12-edge cube bevel (3-edge corners + multi-segment rounded patches)
        val allEdges = cube.uniqueEdges().toSet()
        val fullRound = MeshEditingEngine.bevelEdges(cube, allEdges, width = 0.2f, segments = 3, profile = 0.5f)
        val fullDiag = fullRound.diagnostics()
        assertEquals("Full 12-edge cube bevel must have 0 non-manifold edges", 0, fullDiag.nonManifoldEdges)
        assertEquals("Full 12-edge cube bevel must have 0 boundary hole edges", 0, fullDiag.holeBoundaryEdges)
        assertEquals(0, fullDiag.degenerateFaces)
        assertTrue(fullRound.faces.size >= cube.faces.size + 12 * 3)

        // 3. Boundary edge bevel on single open quad
        val quad = EditableMesh(
            vertices = mutableListOf(Vec3(-1f, 0f, -1f), Vec3(1f, 0f, -1f), Vec3(1f, 0f, 1f), Vec3(-1f, 0f, 1f)),
            faces = mutableListOf(intArrayOf(0, 1, 2, 3))
        ).also { it.recomputeNormals() }
        val boundaryBevel = MeshEditingEngine.bevelEdges(quad, setOf(quad.uniqueEdges().first()), width = 0.2f, segments = 3, profile = 0.5f)
        assertEquals(0, boundaryBevel.diagnostics().degenerateFaces)
        assertEquals(4, boundaryBevel.faces.size) // 1 inner quad + 3 boundary bevel quads

        // 4. ModifierEngine.BEVEL wires segments=4 & profile=0.5f cleanly
        val obj = SceneObject3D(
            id = "b_cube",
            name = "BevelCube",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            modifiers = listOf(Modifier3D("m_bev", ModifierType.BEVEL, paramInt = 4, paramFloat = 0.18f, paramFloat2 = 0.5f))
        )
        val modApplied = ModifierEngine.applyStack(testCube(1), obj)
        assertTrue("BEVEL modifier with 4 segments generates rounded multi-segment mesh", modApplied.faces.size > 40)
        assertEquals(0, modApplied.diagnostics().nonManifoldEdges)
    }
}

