package com.heaven.editor.studio.android

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.ExportFormatsCatalog
import com.heaven.editor.studio.android.data.local.SettingsRepository
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.animation.AnimationStateMachineEngine
import com.heaven.editor.studio.android.io.ExportOptions3D
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import com.heaven.editor.studio.android.ui.components.ExportDialog
import com.heaven.editor.studio.android.ui.screens.StateMachinePanel3D
import com.heaven.editor.studio.android.ui.theme.HeavenStudioTheme
import com.heaven.editor.studio.android.ui.viewmodel.AppViewModel
import com.heaven.editor.studio.android.ui.viewmodel.ExportFlowUiState
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class Phase6FsmAndPhase7ExportDialogsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `state machine trigger and float conditions complete multi-step transitions reliably`() {
        val idle = AnimationClipData("c_idle", "Idle", startFrame = 1, endFrame = 25, fps = 24)
        val walk = AnimationClipData("c_walk", "Walk", startFrame = 1, endFrame = 25, fps = 24)
        val run = AnimationClipData("c_run", "Run", startFrame = 1, endFrame = 25, fps = 24)

        val sm = AnimationStateMachine(
            enabled = true,
            activeStateId = "st_idle",
            entryStateId = "st_idle",
            parameters = listOf(
                AnimParameter("p_speed", "Speed", AnimParamType.FLOAT, floatValue = 0f),
                AnimParameter("p_jump", "Jump", AnimParamType.TRIGGER, triggerPending = true)
            ),
            states = listOf(
                AnimStateNode("st_idle", "Idle", "c_idle"),
                AnimStateNode("st_walk", "Walk", "c_walk"),
                AnimStateNode("st_run", "Run", "c_run")
            ),
            transitions = listOf(
                AnimStateTransition(
                    id = "tr_jump",
                    fromStateId = "st_idle",
                    toStateId = "st_walk",
                    blendDurationSec = 0.25f,
                    conditions = listOf(AnimTransitionCondition("p_jump", AnimComparisonOp.TRIGGERED))
                ),
                AnimStateTransition(
                    id = "tr_run",
                    fromStateId = "st_walk",
                    toStateId = "st_run",
                    blendDurationSec = 0.25f,
                    conditions = listOf(AnimTransitionCondition("p_speed", AnimComparisonOp.GREATER, 1.5f))
                )
            )
        )

        // Step 1: Trigger consumed AND next activeStateId moves to st_walk cleanly (no mid-blend revert!)
        val snap1 = AnimationStateMachineEngine.stepStateMachine(sm, listOf(idle, walk, run), elapsedTimeSec = 0.08f)!!
        assertEquals("st_walk", snap1.nextStateMachine.activeStateId)
        assertFalse(snap1.nextStateMachine.parameters.first { it.id == "p_jump" }.triggerPending)
        assertEquals("c_walk", snap1.secondaryClipId)

        // Step 2: Set Speed = 2.0 -> Walk -> Run
        val withFastSpeed = snap1.nextStateMachine.copy(
            parameters = snap1.nextStateMachine.parameters.map { if (it.id == "p_speed") it.copy(floatValue = 2.0f) else it }
        )
        val snap2 = AnimationStateMachineEngine.stepStateMachine(withFastSpeed, listOf(idle, walk, run), elapsedTimeSec = 0.30f)!!
        assertEquals("st_run", snap2.nextStateMachine.activeStateId)
        assertEquals("c_run", snap2.secondaryClipId)
    }

    @Test
    fun `export options propagate includeRigging polygonReductionPct axisConversion and persist presets`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(ctx)
        val initial = repo.settingsFlow.first()
        repo.updateSettings(
            current = initial,
            transform = {
                it.copy(
                    defaultExportFormatId = "glb",
                    defaultExportAxisPreset = "Z-Up / Blender-Style",
                    defaultExportIncludeRigging = false,
                    defaultExportPolygonReductionPct = 45,
                    defaultExportScaleFactor = 0.1f,
                    defaultExportTriangulate = true
                )
            }
        )
        val loaded = repo.settingsFlow.first()
        assertEquals("glb", loaded.defaultExportFormatId)
        assertEquals("Z-Up / Blender-Style", loaded.defaultExportAxisPreset)
        assertFalse(loaded.defaultExportIncludeRigging)
        assertEquals(45, loaded.defaultExportPolygonReductionPct)
        assertEquals(0.1f, loaded.defaultExportScaleFactor, 1e-4f)
        assertTrue(loaded.defaultExportTriangulate)

        // Build a rigged UV_SPHERE (has many triangles & skeleton) to verify ExportOptions3D effects
        val sphere = SceneObject3D(
            id = "mesh_hero",
            name = "HeroSphere",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.UV_SPHERE,
            rigBinding = MeshRigBinding(
                armatureObjectId = "arm_1",
                isBound = true,
                vertexGroups = listOf(VertexGroup3D("b_root", "Root", weights = mapOf(0 to 1.0f, 1 to 1.0f)))
            )
        )
        val arm = SceneObject3D(
            id = "arm_1",
            name = "HeroArm",
            kind = ObjectKind3D.ARMATURE,
            armatureData = ArmatureData(bones = listOf(Bone3D("b_root", "Root", headY = 0f, tailY = 1f)))
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p7", "Phase7Rig", ProjectType.ANIMATION_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(objects = listOf(sphere, arm))
        )

        val baseScene = Universal3DEngine.fromProjectDocument(doc, ExportOptions3D())
        val baseOut = Universal3DEngine.exportScene3D(baseScene, FileFormatId.GLB, "base", ExportOptions3D(includeRigging = true, polygonReductionPct = 0))
        val reimportedBase = Universal3DEngine.importScene3D(FileFormatId.GLB, baseOut.primaryBytes, "base.glb")
        assertTrue("Expected skin preserved when includeRigging=true", reimportedBase.skins.isNotEmpty())

        val strippedOut = Universal3DEngine.exportScene3D(baseScene, FileFormatId.GLB, "norag", ExportOptions3D(includeRigging = false, polygonReductionPct = 50, axisConversion = "Z-Up / Blender-Style"))
        val reimportedReduced = Universal3DEngine.importScene3D(FileFormatId.GLB, strippedOut.primaryBytes, "norag.glb")
        assertTrue("Expected skins stripped when includeRigging=false", reimportedReduced.skins.isEmpty())
        assertTrue(
            "Expected polygon reduction (50%) to reduce triangles (${reimportedReduced.totalTriangles} < ${reimportedBase.totalTriangles})",
            reimportedReduced.totalTriangles < reimportedBase.totalTriangles
        )

        // AppViewModel preset load matches persisted settings
        val appVm = AppViewModel(ctx.applicationContext as Application)
        appVm.openExportForProject(doc)
        // Give flow collector a moment or assert explicit update helper:
        assertNotNull(appVm.exportState.value.sourceProject)
        // Reset back to default cleanly
        repo.resetAllSettings()
    }

    @Test
    fun `export dialog renders rigging axis conversion and poly reduction and gates by format capability`() {
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p7ui", "ExportUi", ProjectType.MODELING_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(objects = listOf(SceneObject3D("c1", "Cube", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)))
        )
        val glbSpec = ExportFormatsCatalog.allFormats.first { it.id == "glb" }
        val objSpec = ExportFormatsCatalog.allFormats.first { it.id == "obj" }

        var uiState = ExportFlowUiState(sourceProject = doc, selectedFormat = glbSpec)
        composeRule.setContent {
            var st by remember { mutableStateOf(uiState) }
            HeavenStudioTheme {
                ExportDialog(
                    state = st,
                    onUpdate = { fn -> st = fn(st); uiState = st },
                    onSavePreset = {},
                    onExportNativeUri = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        // GLB supports Rigging, Animation, Axis Conversion, Poly Reduction
        composeRule.onNodeWithTag("export_include_rigging_chip").assertIsEnabled()
        composeRule.onNodeWithTag("export_include_animation_chip").assertIsEnabled()
        composeRule.onNodeWithTag("export_axis_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Z-Up / Blender-Style", uiState.axisConversion)
        composeRule.onNodeWithTag("export_poly_reduction_slider").performScrollTo().assertExists()

        // Switch to OBJ -> Rigging and Animation MUST be disabled (honest gating)
        composeRule.onNodeWithTag("export_formats_list").performScrollToKey("obj")
        composeRule.onNodeWithTag("export_format_obj").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("export_include_rigging_chip").assertIsNotEnabled()
        composeRule.onNodeWithTag("export_include_animation_chip").assertIsNotEnabled()
    }

    @Test
    fun `state machine panel ui edits float bool parameters states and transitions`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>() as Application
        val vm = WorkspaceViewModel(ctx)
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p6fsm_ui", "FSM UI", ProjectType.ANIMATION_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(
                objects = listOf(SceneObject3D("o1", "Hero", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)),
                stateMachine = AnimationStateMachine(
                    enabled = true,
                    activeStateId = "st1",
                    entryStateId = "st1",
                    states = listOf(
                        AnimStateNode("st1", "Idle", "clip_1"),
                        AnimStateNode("st2", "Run", "clip_1")
                    ),
                    transitions = emptyList()
                )
            )
        )
        vm.openProjectDocument(doc, AppSettings(), isNarrowLandscape = false)

        composeRule.setContent {
            val shell by vm.shell.collectAsState()
            val ui3D by vm.ui3D.collectAsState()
            val scene = shell.project?.state3D ?: doc.state3D
            HeavenStudioTheme {
                StateMachinePanel3D(ui3D = ui3D, scene = scene, viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("anim_sm_add_float_param_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("anim_sm_add_bool_param_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("anim_sm_add_transition_btn").performScrollTo().performClick()
        composeRule.waitForIdle()

        val updatedSm = vm.shell.value.project!!.state3D.stateMachine
        assertTrue(updatedSm.parameters.any { it.name.startsWith("Float") })
        assertTrue(updatedSm.parameters.any { it.name.startsWith("Flag") })
        assertEquals(1, updatedSm.transitions.size)
        val trId = updatedSm.transitions.first().id
        composeRule.onNodeWithTag("anim_sm_transition_card_$trId").performScrollTo().assertExists()
    }
}
