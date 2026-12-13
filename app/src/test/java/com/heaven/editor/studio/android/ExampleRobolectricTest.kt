package com.heaven.editor.studio.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app metadata and offline permissions comply with PRD`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("HEAVEN EDITOR STUDIO", context.getString(R.string.app_name))
        assertEquals("HEAVEN ES", context.getString(R.string.launcher_app_name))
        assertEquals("com.heaven.editor.studio.android", context.packageName)
        val internetGranted = context.checkSelfPermission(Manifest.permission.INTERNET)
        assertNotEquals(PackageManager.PERMISSION_GRANTED, internetGranted)
    }

    @Test
    fun `all 9 procedural primitives and modifiers generate valid geometry`() {
        PrimitiveType.entries.forEach { prim ->
            val obj = SceneObject3D(
                id = "test_${prim.name}",
                name = prim.label,
                kind = ObjectKind3D.MESH,
                primitiveType = prim,
                paramA = prim.defaultParamA,
                paramB = prim.defaultParamB,
                modifiers = listOf(Modifier3D("m1", ModifierType.MIRROR, enabled = true, axis = "X"))
            )
            val mesh = PrimitiveMeshGenerator.generateForObject(obj)
            assertTrue("${prim.label} should have vertices", mesh.vertexCount > 0)
            assertTrue("${prim.label} should have wire edges", mesh.wireIndices.isNotEmpty())
        }
    }

    @Test
    fun `procedural taperFactor deforms vertices along Y cleanly`() {
        val baseCube = SceneObject3D(
            id = "cube_base",
            name = "Base Cube",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 2.0f,
            paramB = 2,
            taperFactor = 0f
        )
        val taperedCube = baseCube.copy(taperFactor = 0.75f)
        val baseMesh = PrimitiveMeshGenerator.generateForObject(baseCube)
        val taperedMesh = PrimitiveMeshGenerator.generateForObject(taperedCube)
        assertEquals(baseMesh.vertexCount, taperedMesh.vertexCount)

        var maxTopXBase = 0f
        var maxTopXTaper = 0f
        for (i in 0 until baseMesh.vertexCount) {
            val by = baseMesh.vertices[i * 3 + 1]
            val bx = kotlin.math.abs(baseMesh.vertices[i * 3])
            val tx = kotlin.math.abs(taperedMesh.vertices[i * 3])
            if (by > 0.5f) {
                if (bx > maxTopXBase) maxTopXBase = bx
                if (tx > maxTopXTaper) maxTopXTaper = tx
            }
        }
        assertTrue("Positive taper should narrow top vertices ($maxTopXTaper < $maxTopXBase)", maxTopXTaper < maxTopXBase)
    }

    @Test
    fun `large world double precision and floating origin rebasing preserve accuracy at 500km`() {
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
    fun `large world engine streams chunks, culls frustum and occlusion, selects LODs, and batches GPU instances`() {
        val engine = LargeWorldEngine()
        val lowCaps = DeviceCapabilities(
            totalRamMb = 1536,
            isLowRamDevice = true,
            cpuCores = 4,
            glEsVersion = "2.0",
            tier = DevicePerformanceTier.LOW,
            recommendedQuality = ViewportQuality.LOW_BATTERY
        )
        val highCaps = DeviceCapabilities(
            totalRamMb = 8192,
            isLowRamDevice = false,
            cpuCores = 8,
            glEsVersion = "3.2",
            tier = DevicePerformanceTier.HIGH,
            recommendedQuality = ViewportQuality.HIGH
        )

        val lowCfg = AdaptiveScalabilityConfig.fromDevice(lowCaps, ViewportQuality.HIGH, null)
        val balCfg = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.BALANCED, null)
        val highCfg = AdaptiveScalabilityConfig.fromDevice(highCaps, ViewportQuality.HIGH, null)

        assertEquals(ViewportQuality.BALANCED, lowCfg.qualityTier)
        assertTrue(highCfg.maxRenderDistanceMeters > balCfg.maxRenderDistanceMeters)
        val trueLow = AdaptiveScalabilityConfig.fromDevice(lowCaps, ViewportQuality.LOW_BATTERY, null)
        assertTrue(balCfg.maxRenderDistanceMeters > trueLow.maxRenderDistanceMeters)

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
    fun `project json codec round trips 2D, 3D double coordinates, taperFactor, and largeWorld settings`() {
        val doc3D = ProjectDocument(
            metadata = ProjectMetadata(
                id = "p3d",
                name = "Large World 3D",
                type = ProjectType.MODELING_3D,
                createdAt = 100L,
                modifiedAt = 200L,
                lastOpenedAt = 200L
            ),
            state3D = Workspace3DDocument(
                objects = listOf(
                    SceneObject3D(
                        id = "o1",
                        name = "MegaCube",
                        kind = ObjectKind3D.MESH,
                        primitiveType = PrimitiveType.CUBE,
                        paramA = 12.5f,
                        paramB = 1,
                        transform = Transform3D(
                            locX = 250_000.75,
                            locY = 42.5,
                            locZ = -180_000.25,
                            scaleX = 1200.5,
                            scaleY = 1200.5,
                            scaleZ = 1200.5
                        ),
                        instanceCount = 64,
                        instanceSpacing = 45.0,
                        lodBias = 1.5f,
                        taperFactor = 0.45f
                    )
                ),
                largeWorld = LargeWorldSettings(
                    chunkSizeMeters = 1024.0,
                    floatingOriginEnabled = true,
                    customRenderDistanceMeters = 500_000.0
                )
            )
        )
        val encoded = ProjectJsonCodec.encode(doc3D)
        val decoded = ProjectJsonCodec.decode(encoded)
        assertEquals("Large World 3D", decoded.metadata.name)
        assertEquals(1, decoded.state3D.objects.size)
        val obj = decoded.state3D.objects.first()
        assertEquals(250_000.75, obj.transform.locX, 1e-4)
        assertEquals(-180_000.25, obj.transform.locZ, 1e-4)
        assertEquals(1200.5, obj.transform.scaleX, 1e-4)
        assertEquals(64, obj.instanceCount)
        assertEquals(45.0, obj.instanceSpacing, 1e-4)
        assertEquals(0.45f, obj.taperFactor, 1e-4f)
        assertEquals(1024.0, decoded.state3D.largeWorld.chunkSizeMeters, 1e-4)
        assertEquals(500_000.0, decoded.state3D.largeWorld.customRenderDistanceMeters ?: 0.0, 1e-4)

        // Round-trip CustomMeshData + RasterImageElement2D (used by offline AI Create)
        val customMesh = CustomMeshData(
            meshId = "cm_roundtrip",
            vertices = floatArrayOf(-0.5f, 0f, 0f, 0.5f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            triangleIndices = shortArrayOf(0, 1, 2),
            wireIndices = shortArrayOf(0, 1, 1, 2, 2, 0),
            vertexColors = floatArrayOf(0.8f, 0.2f, 0.2f, 0.2f, 0.8f, 0.2f, 0.2f, 0.2f, 0.8f),
            doubleSided = true,
            sourceSummary = "Quick (1 view)",
            symmetryAxis = "X",
            symmetryScore = 0.98f
        )
        val aiDoc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "pai",
                name = "AI Codec Test",
                type = ProjectType.MODELING_3D,
                createdAt = 100L,
                modifiedAt = 200L,
                lastOpenedAt = 200L
            ),
            state2D = Workspace2DDocument(
                frames = listOf(
                    Frame2D(
                        id = "f1",
                        name = "Frame 1",
                        layers = listOf(
                            Layer2D(
                                id = "l1",
                                name = "AI Layer",
                                images = listOf(
                                    RasterImageElement2D(
                                        id = "img_1",
                                        label = "AI Cutout",
                                        filePath = "studio_assets/pai/ai_cutout_1.png",
                                        x = 120f,
                                        y = 80f,
                                        width = 400f,
                                        height = 320f,
                                        rotationDeg = 15f,
                                        opacity = 0.9f
                                    )
                                )
                            )
                        )
                    )
                )
            ),
            state3D = Workspace3DDocument(
                objects = listOf(
                    SceneObject3D(
                        id = "ai_obj",
                        name = "Quick AI Mesh",
                        kind = ObjectKind3D.MESH,
                        primitiveType = null,
                        customMesh = customMesh
                    )
                )
            )
        )
        val aiDecoded = ProjectJsonCodec.decode(ProjectJsonCodec.encode(aiDoc))
        val rtMesh = requireNotNull(aiDecoded.state3D.objects.first().customMesh)
        assertEquals("cm_roundtrip", rtMesh.meshId)
        assertTrue(rtMesh.doubleSided)
        assertEquals(3, rtMesh.vertexCount)
        assertArrayEquals(customMesh.vertices, rtMesh.vertices, 1e-5f)
        assertArrayEquals(customMesh.vertexColors, rtMesh.vertexColors, 1e-5f)
        val rtImg = aiDecoded.state2D.frames.first().layers.first().images.first()
        assertEquals("AI Cutout", rtImg.label)
        assertEquals("studio_assets/pai/ai_cutout_1.png", rtImg.filePath)
        assertEquals(400f, rtImg.width, 1e-4f)
    }

    @Test
    fun `3D top bar organize and viewport controls, removed AI Create, and toggleable viewport info dot work cleanly`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Clean TopBar 3D",
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "viewport_3d_frame"
        )

        // AI Create button is removed; top bar Organize + 4 viewport controls are present
        composeTestRule.onNodeWithTag("ai_create_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("top_organize_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_display_mode_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_projection_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("object_move_mode_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_animate_mode_toggle").assertIsDisplayed()

        // Viewport info starts collapsed as a dot, expands on tap, and collapses back on second tap
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_info_readout_text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("viewport_info_readout_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("viewport_info_readout_text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").assertIsDisplayed()

        // Top Organize button opens the independent Organize panel without opening Left Panel
        composeTestRule.onNodeWithTag("top_organize_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("organize_panel_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithText("Organize", substring = false).assertIsDisplayed()

        // Right Panel Customize menu does not contain AI Create
        composeTestRule.onNodeWithTag("right_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("right_panel_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("right_cat_ai_create").assertDoesNotExist()
    }

    @Test
    fun `home screen renders offline header, actions, inline search bar, and opens settings`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("HEAVEN EDITOR STUDIO").assertIsDisplayed()
        composeTestRule.onNodeWithTag("header_app_icon").assertIsDisplayed()
        composeTestRule.onNodeWithText("Workspace").assertDoesNotExist()
        composeTestRule.onNodeWithTag("filter_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_image_editor").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_video_editor").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_search_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_new_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_new_design_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_import_file_button").assertIsDisplayed()

        // Tap search button -> header transforms in-place into search bar with no Filter button
        composeTestRule.onNodeWithTag("home_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithText("Filter").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_search_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("brand_logo").assertIsDisplayed()

        // Open Settings and verify Light/Dark theme toggle + About version
        composeTestRule.onNodeWithTag("home_settings_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_cat_appearance").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_theme_light").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_theme_dark").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_cat_performance").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_cat_about").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("1.000.2-alpha", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("10002", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("HEAVEN ES", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_cat_reset").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_back_button").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `3D workspace dynamic panels, 16x9 viewport layout, contextual toolbar, and modeling workflows`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Workspace 3D Test",
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "viewport_3d_frame"
        )

        // Default state -> BOTH Left and Right panels are CLOSED; viewport is visible; Organize is in Header; Object Mode text is removed
        composeTestRule.onNodeWithTag("left_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithTag("empty_3d_scene_hint").assertIsDisplayed()
        composeTestRule.onNodeWithTag("top_organize_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_mode_label").assertDoesNotExist()
        composeTestRule.onNodeWithText("Object Mode").assertDoesNotExist()

        // Verify strict 16:9 viewport bounds with both panels closed
        val closedBounds = composeTestRule.onNodeWithTag("viewport_3d_frame").fetchSemanticsNode().boundsInRoot
        assertEquals(16f / 9f, closedBounds.width / closedBounds.height, 0.03f)

        // Open Left Panel via Hamburger toggle -> Left slides in full height over top bar and hides left_panel_toggle
        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_edge_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("left_cat_object_organization").assertDoesNotExist()
        composeTestRule.onNodeWithText("Tools & Scene").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_panel_container").assertDoesNotExist()

        val leftBounds = composeTestRule.onNodeWithTag("left_panel_container").fetchSemanticsNode().boundsInRoot
        val vpWithLeft = composeTestRule.onNodeWithTag("viewport_3d_frame").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, leftBounds.left, 2f)
        assertEquals(0f, leftBounds.top, 2f)
        assertEquals(closedBounds.width, vpWithLeft.width, 1f)
        assertEquals(closedBounds.height, vpWithLeft.height, 1f)

        // Navigate Left Panel -> Object Creation -> Primitive Selection -> Cube Settings -> Add Cube
        composeTestRule.onNodeWithTag("left_cat_object_creation").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_back").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_sub_primitives").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_primitive_cube").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_add_primitive").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("empty_3d_scene_hint").assertDoesNotExist()

        // Back button inside Left Panel returns cleanly toward Main Menu
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_primitive_cube").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_sub_primitives").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_object_creation").assertIsDisplayed()

        // Tap Right Panel toggle while Left is open -> Left closes (restoring left_panel_toggle), Right slides in full height (hiding right_panel_toggle)
        composeTestRule.onNodeWithTag("right_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithTag("left_panel_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("right_panel_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("right_panel_edge_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("right_panel_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithText("Properties").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_mode_label").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_selection_label").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_group_object").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_group_mesh").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_cat_transform").assertIsDisplayed()
        composeTestRule.onNodeWithTag("right_cat_modifiers").assertIsDisplayed()

        val rightBounds = composeTestRule.onNodeWithTag("right_panel_container").fetchSemanticsNode().boundsInRoot
        val vpWithRight = composeTestRule.onNodeWithTag("viewport_3d_frame").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, rightBounds.top, 2f)
        assertEquals(closedBounds.width, vpWithRight.width, 1f)
        assertEquals(closedBounds.height, vpWithRight.height, 1f)

        composeTestRule.onNodeWithTag("right_cat_transform").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("loc_x_input").performTextReplacement("25000")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("loc_x_input").assertTextContains("25000")
        composeTestRule.onNodeWithTag("right_panel_back").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("right_cat_render_viewport").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("large_world_settings_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("rebase_origin_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Edge close arrow buttons close Right and Left panels cleanly and restore opening buttons
        composeTestRule.onNodeWithTag("right_panel_edge_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("right_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithTag("right_panel_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("left_panel_edge_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_container").assertDoesNotExist()
        composeTestRule.onNodeWithTag("left_panel_toggle").assertIsDisplayed()

        composeTestRule.onNodeWithTag("bottom_context_toolbar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bottom_op_stretch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("active_op_control_strip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("op_stretch_inc").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("bottom_op_taper").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("op_taper_slider").assertIsDisplayed()

        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_edit_mode").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mode3d_edit").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_edge_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bottom_op_extrude").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("op_extrude_step").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bottom_op_extrude").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("op_extrude_step").assertDoesNotExist()
        composeTestRule.onNodeWithTag("bottom_op_extrude").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("op_extrude_step").assertIsDisplayed()

        composeTestRule.onNodeWithTag("workspace_home_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Unsaved Changes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save & Leave").assertIsDisplayed()
        composeTestRule.onNodeWithText("Leave Without Saving").assertIsDisplayed()
    }

    @Test
    fun `create 2D project, insert basic shape, and toggle timeline`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Workspace 2D Test",
            type = ProjectType.DESIGN_2D,
            expectedNodeTag = "2d_left_tab_2"
        )

        composeTestRule.onNodeWithTag("2d_left_tab_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("insert_shape_rectangle").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("floating_contextual_toolbar").assertIsDisplayed()

        composeTestRule.onNodeWithTag("workspace_toggle_timeline_bar").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("timeline2d_add_frame").assertIsDisplayed()
    }

    @Test
    fun `import dialog and help dialog open and remain honest offline`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_import_file_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Import Project / File").assertIsDisplayed()
        composeTestRule.onNodeWithText("Browse Local Files").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import_close_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("home_help_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Offline Help & Shortcuts").assertIsDisplayed()
        composeTestRule.onNodeWithTag("help_close_button").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `project json codec round-trips phase 2 objects curves custom meshes and compound snapshots`() {
        val curveObj = SceneObject3D(
            id = "c1",
            name = "Spline",
            kind = ObjectKind3D.CURVE,
            curveData = CurveData(splineType = CurveSplineType.NURBS, closed = true, bevelRadius = 0.14f)
        )
        val partSnap = ProjectJsonCodec.encodeSceneObjectJson(
            SceneObject3D(id = "snap1", name = "Wheel", kind = ObjectKind3D.MESH, primitiveType = PrimitiveType.TORUS)
        )
        val compound = SceneObject3D(
            id = "comp1",
            name = "Compound",
            kind = ObjectKind3D.MESH,
            customMesh = ProceduralGeometryEngine.createBox(1f, 1f, 1f).toCustomMeshData("cm1"),
            primitiveParams = PrimitiveParams(width = 2f, height = 3f, depth = 4f),
            modifiers = listOf(Modifier3D("m1", ModifierType.BEVEL, paramInt = 2, paramFloat = 0.15f, targetObjectId = "c1", mode = "PERCENT")),
            isCompoundGroup = true,
            joinedSourceSnapshots = listOf(partSnap)
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "p1",
                name = "Phase2Scene",
                type = ProjectType.MODELING_3D,
                createdAt = 1000L,
                modifiedAt = 1000L,
                lastOpenedAt = 1000L
            ),
            state3D = Workspace3DDocument(objects = listOf(curveObj, compound))
        )

        val json = ProjectJsonCodec.encode(doc)
        val decoded = ProjectJsonCodec.decode(json)
        val decCurve = decoded.state3D.objects.first { it.id == "c1" }
        assertEquals(ObjectKind3D.CURVE, decCurve.kind)
        assertEquals(CurveSplineType.NURBS, decCurve.curveData?.splineType)
        assertEquals(true, decCurve.curveData?.closed)

        val decComp = decoded.state3D.objects.first { it.id == "comp1" }
        assertTrue(decComp.isCompoundGroup)
        assertEquals(1, decComp.joinedSourceSnapshots.size)
        val restoredPart = ProjectJsonCodec.decodeSceneObjectJson(decComp.joinedSourceSnapshots.first())
        assertEquals(PrimitiveType.TORUS, restoredPart.primitiveType)
    }
}
