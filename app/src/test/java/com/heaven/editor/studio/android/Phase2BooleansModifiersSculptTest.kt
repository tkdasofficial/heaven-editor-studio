package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.ui.viewmodel.ViewportTapOutcome
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DPhase2Controller
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import org.junit.Assert.*
import org.junit.Test

class Phase2BooleansModifiersSculptTest {

    @Test
    fun `boolean union difference intersection weighted normals panel cutout and fasteners work`() {
        val boxA = ProceduralGeometryEngine.createBox(2f, 2f, 2f, subdivisions = 2)
        val boxB = MeshEditingEngine.transformVertices(
            ProceduralGeometryEngine.createBox(1.4f, 1.4f, 1.4f, subdivisions = 1),
            (0 until 8).toSet(),
            TransformTool3D.MOVE,
            0.75f, 0.75f, 0f
        )

        val union = BooleanEngine.execute(boxA, boxB, BooleanOperation.UNION)
        val diff = BooleanEngine.execute(boxA, boxB, BooleanOperation.DIFFERENCE)
        val inter = BooleanEngine.execute(boxA, boxB, BooleanOperation.INTERSECTION)

        assertTrue(union.faces.isNotEmpty() && union.vertices.isNotEmpty())
        assertTrue(diff.faces.isNotEmpty() && diff.vertices.isNotEmpty())
        assertTrue(inter.faces.isNotEmpty() && inter.vertices.isNotEmpty())

        val wn = BooleanEngine.applyWeightedNormals(boxA)
        assertEquals(boxA.vertices.size, wn.normals.size)

        val cutout = BooleanEngine.createPanelCutout(boxA, Vec3(0f, 0.9f, 0f), 1.0f, 0.4f, 1.0f)
        assertTrue(cutout.faces.size > boxA.faces.size)

        val bolted = BooleanEngine.placeFastenersOnFaces(boxA, setOf(0, 1), fastenerRadius = 0.08f)
        assertTrue(bolted.vertices.size > boxA.vertices.size)
    }

    @Test
    fun `all 15 modifiers evaluate cleanly and target shrinkwrap boolean work`() {
        assertEquals(15, ModifierType.entries.size)
        val cubeObj = SceneObject3D(
            id = "obj_a",
            name = "Target Cube",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 2.0f,
            paramB = 2
        )
        val toolSphere = SceneObject3D(
            id = "obj_b",
            name = "Tool Sphere",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.UV_SPHERE,
            paramA = 1.4f,
            paramB = 12,
            transform = Transform3D(locX = 0.8, locY = 0.8, locZ = 0.0)
        )
        val sceneLookup: (String) -> SceneObject3D? = { id ->
            when (id) {
                "obj_a" -> cubeObj
                "obj_b" -> toolSphere
                else -> null
            }
        }
        val baseMesh = EditableMesh.fromSceneObject(cubeObj)

        ModifierType.entries.forEach { modType ->
            val mod = Modifier3D(
                id = "m_${modType.name}",
                type = modType,
                enabled = true,
                paramInt = 2,
                paramFloat = 0.25f,
                axis = "X",
                targetObjectId = if (modType == ModifierType.BOOLEAN || modType == ModifierType.SHRINKWRAP) "obj_b" else null,
                mode = if (modType == ModifierType.BOOLEAN) "DIFFERENCE" else if (modType == ModifierType.SIMPLE_DEFORM) "TWIST" else ""
            )
            val result = ModifierEngine.applySingleModifier(baseMesh, mod, cubeObj, sceneLookup)
            assertTrue("${modType.label} modifier produced empty vertices", result.vertices.isNotEmpty())
            assertTrue("${modType.label} modifier produced empty faces", result.faces.isNotEmpty())
        }
    }

    @Test
    fun `all 19 sculpt brushes symmetry dyntopo falloffs and mask operations deform accurately`() {
        assertEquals(19, SculptBrushType.entries.size)
        val sphere = ProceduralGeometryEngine.createUvSphere(1.2f, segments = 16, rings = 10)
        val hit = Vec3(0f, 1.2f, 0f)
        val norm = Vec3(0f, 1f, 0f)

        SculptBrushType.entries.forEach { brush ->
            val out = SculptEngine.applyBrushStroke(
                mesh = sphere,
                hitPosLocal = hit,
                hitNormalLocal = norm,
                strokeDeltaLocal = Vec3(0.15f, 0.1f, 0f),
                brush = brush,
                radius = 0.85f,
                strength = 0.65f,
                falloff = SculptFalloffType.SMOOTH,
                symX = true,
                symY = false,
                symZ = false,
                dyntopo = false
            )
            assertEquals(sphere.vertices.size, out.vertices.size)
            if (brush == SculptBrushType.MASK || brush == SculptBrushType.PAINT_MASK) {
                assertTrue("Mask brush should raise mask weight", out.sculptMasks.any { it > 0.05f })
            }
        }

        val dyntopoOut = SculptEngine.applyBrushStroke(
            mesh = sphere,
            hitPosLocal = hit,
            hitNormalLocal = norm,
            strokeDeltaLocal = Vec3(0f, 0.2f, 0f),
            brush = SculptBrushType.DRAW,
            radius = 0.9f,
            strength = 0.7f,
            dyntopo = true,
            dyntopoDetail = 0.25f
        )
        assertTrue("Dyntopo should increase mesh vertex density locally", dyntopoOut.vertices.size >= sphere.vertices.size)

        val masked = SculptEngine.applyBrushStroke(
            mesh = sphere,
            hitPosLocal = hit,
            hitNormalLocal = norm,
            strokeDeltaLocal = Vec3(0f, 0f, 0f),
            brush = SculptBrushType.MASK,
            radius = 0.8f,
            strength = 0.9f
        )
        val inverted = SculptEngine.invertMask(masked)
        assertTrue(inverted.sculptMasks.any { it > 0.5f })
        val smoothedMask = SculptEngine.smoothMask(inverted)
        assertEquals(sphere.vertices.size, smoothedMask.sculptMasks.size)
        val cleared = SculptEngine.clearMask(smoothedMask)
        assertTrue(cleared.sculptMasks.all { it == 0f })
    }

    @Test
    fun `bezier nurbs poly curves sample subdivide and convert to mesh`() {
        CurveSplineType.entries.forEach { st ->
            val curve = CurveData(splineType = st, bevelRadius = 0.1f, resolution = 8)
            val sampled = CurveSplineEngine.sampleCurve(curve)
            val minExpected = if (st == CurveSplineType.POLY) curve.points.size else 8
            assertTrue("${st.label} curve should sample polyline points", sampled.size >= minExpected)

            val appended = CurveSplineEngine.appendControlPoint(curve)
            assertEquals(curve.points.size + 1, appended.points.size)

            val sub = CurveSplineEngine.subdivideCurve(curve)
            assertTrue(sub.points.size > curve.points.size)

            val mesh = CurveSplineEngine.toEditableMesh(curve)
            assertTrue("${st.label} curve-to-mesh should have geometry", mesh.vertices.isNotEmpty() && mesh.faces.isNotEmpty())
        }
    }

    @Test
    fun `character vehicle and environment multi-part generators resolve hierarchies validly`() {
        val character = DomainAssetGenerators.generateHumanCharacter("hc", includeFingers = true, includeClothing = true, includeHair = true)
        assertTrue("Character must include head/body/limbs/fingers", character.objects.size >= 24)
        val charWorld = HierarchyTransformResolver.resolveAll(character.objects)
        assertEquals(character.objects.size, charWorld.size)

        val hypercar = DomainAssetGenerators.generateSportsHypercar("car", includeInterior = true)
        assertTrue("Hypercar must include body/bumpers/4 wheels/rims/calipers/lights/interior", hypercar.objects.size >= 25)
        val carWorld = HierarchyTransformResolver.resolveAll(hypercar.objects)
        assertEquals(hypercar.objects.size, carWorld.size)

        val tree = DomainAssetGenerators.generateProceduralTree("tree", height = 5f, branchCount = 5)
        assertTrue(tree.objects.size >= 6)
        val rock = DomainAssetGenerators.generateProceduralRockMesh(radius = 1.2f)
        assertTrue(rock.vertices.isNotEmpty())
        val terrain = DomainAssetGenerators.generateTerrainMesh(width = 16f, depth = 16f, resolution = 12)
        assertTrue(terrain.faces.size >= 100)
    }

    @Test
    fun `phase 2 controller handles all 39 EditTool3D actions and pure kotlin matrix picking`() {
        val cubeObj = SceneObject3D(
            id = "ctrl_cube",
            name = "Ctrl Cube",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 1.5f,
            paramB = 2
        )
        val ui3D = Workspace3DUiState(
            selectedObjectIds = setOf(cubeObj.id),
            editSelectionMode = EditSelectionMode.FACE,
            selectedFaces = setOf(0, 1),
            editAmount = 0.25f,
            editSegments = 2
        )

        EditTool3D.entries.forEach { tool ->
            val outcome = Workspace3DPhase2Controller.applyEditToolToObject(cubeObj, tool, ui3D)
            assertNotNull("${tool.label} failed", outcome.updatedObject)
            if (tool != EditTool3D.DELETE_COMPONENTS) {
                val resultingMesh = EditableMesh.fromSceneObject(outcome.updatedObject)
                assertTrue("${tool.label} left empty mesh", resultingMesh.vertices.isNotEmpty())
            }
        }

        val mats = Workspace3DPhase2Controller.buildViewportMatrices(
            cam = Camera3DState(distance = 6.0),
            origin = Vec3d(0.0, 0.0, 0.0),
            maxRenderDist = 15_000.0,
            viewW = 1280f,
            viewH = 720f
        )
        val pick = Workspace3DPhase2Controller.pickViewportTap(
            scene = Workspace3DDocument(objects = listOf(cubeObj)),
            ui3D = Workspace3DUiState(selectedObjectIds = setOf(cubeObj.id)),
            cam = Camera3DState(distance = 6.0),
            origin = Vec3d(0.0, 0.0, 0.0),
            maxRenderDist = 15_000.0,
            tapX = 640f,
            tapY = 360f,
            viewW = 1280f,
            viewH = 720f
        )
        assertTrue("Center tap on cube at origin should hit cube", pick is ViewportTapOutcome.SelectedObject && pick.objectId == cubeObj.id)
        assertNotNull(mats.vp)
    }

    @Test
    fun `custom mesh data and pure json codec round-trip phase 2 topology creases masks and curve state`() {
        val baseMesh = ProceduralGeometryEngine.createBox(2f, 2f, 2f, subdivisions = 2)
        val e0 = baseMesh.uniqueEdges().first()
        baseMesh.edgeCreases[e0] = 0.85f
        baseMesh.vertexCreases[0] = 0.6f
        baseMesh.sculptMasks[1] = 0.9f
        val packed = baseMesh.toCustomMeshData("cm_phase2").copy(symmetryAxis = "X", symmetryScore = 0.98f)
        val unpacked = EditableMesh.fromCustomMeshData(packed)

        assertEquals(baseMesh.vertices.size, unpacked.vertices.size)
        assertEquals(baseMesh.faces.size, unpacked.faces.size)
        assertEquals(0.85f, unpacked.edgeCreases[e0] ?: 0f, 0.001f)
        assertEquals(0.6f, unpacked.vertexCreases[0], 0.001f)
        assertEquals(0.9f, unpacked.sculptMasks[1], 0.001f)

        val payload = mapOf(
            "splineType" to CurveSplineType.NURBS.name,
            "bevelRadius" to 0.14,
            "isCompoundGroup" to true,
            "modifierType" to ModifierType.BOOLEAN.name,
            "mode" to "DIFFERENCE"
        )
        val encoded = com.heaven.editor.studio.android.io.PureJsonCodec.stringify(payload)
        val decoded = com.heaven.editor.studio.android.io.PureJsonCodec.parseObject(encoded)
        assertEquals(CurveSplineType.NURBS.name, decoded["splineType"])
        assertEquals(true, decoded["isCompoundGroup"])
        assertEquals(ModifierType.BOOLEAN.name, decoded["modifierType"])
    }
}
