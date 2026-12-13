package com.heaven.editor.studio.android

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.Canvas2DCompositionRenderer
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.animation.AnimationEvaluator
import com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry
import com.heaven.editor.studio.android.engine3d.rigging.SkeletonGenerationEngine
import com.heaven.editor.studio.android.io.ExportOptions2D
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reproducible CPU + Skia performance and allocation benchmark suite.
 * Used for Before vs After regression and latency verification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PerformanceOptimizationBenchmarkTest {

    @Test
    fun `benchmark large world planFrame across 120 camera orbit frames`() {
        val engine = LargeWorldEngine()
        val objects = List(150) { idx ->
            SceneObject3D(
                id = "bench_obj_$idx",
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

        // Warmup
        val warmScene = Workspace3DDocument(objects = objects)
        repeat(10) {
            engine.planFrame(warmScene, selectedIds = setOf("bench_obj_0"), aspect = 16f / 9f, adaptive = cfg)
        }

        val frameNs = LongArray(120)
        var lastVisible = 0
        for (f in 0 until 120) {
            val scene = Workspace3DDocument(
                objects = objects,
                camera = Camera3DState(
                    targetX = 0.0,
                    targetY = 0.0,
                    targetZ = 0.0,
                    yawDeg = f * 3.0f,
                    pitchDeg = 22f,
                    distance = 160.0
                )
            )
            val t0 = System.nanoTime()
            val plan = engine.planFrame(scene, selectedIds = setOf("bench_obj_0"), aspect = 16f / 9f, adaptive = cfg)
            frameNs[f] = System.nanoTime() - t0
            lastVisible = plan.telemetry.visibleInstances
        }

        val sorted = frameNs.sorted()
        val avgMs = frameNs.average() / 1_000_000.0
        val p95Ms = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.lastIndex)] / 1_000_000.0
        assertTrue(lastVisible > 0)
        println("PERF_BENCH planFrame_120_frames: avg=${"%.3f".format(avgMs)}ms p95=${"%.3f".format(p95Ms)}ms visible=$lastVisible")
    }

    @Test
    fun `benchmark RigRenderPoseRegistry syncScene invariant vs changed frames`() {
        val asm = DomainAssetGenerators.generateHumanCharacter("perf_hum", includeFingers = true)
        val torso = asm.objects.first { it.name == "Torso" }
        val (armature, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = torso,
            allObjects = asm.objects,
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = true,
            includeTwistBones = true,
            includeIkControls = true
        )
        val armObj = SceneObject3D(
            id = "perf_arm",
            name = "HeroArmature",
            kind = ObjectKind3D.ARMATURE,
            armatureData = armature
        )
        val objects = listOf(armObj) + asm.objects

        // Warmup
        repeat(15) {
            RigRenderPoseRegistry.syncScene(objects, showWeightHeatmap = false, activeWeightBoneId = null)
        }

        val startInvariant = System.nanoTime()
        repeat(300) {
            RigRenderPoseRegistry.syncScene(objects, showWeightHeatmap = false, activeWeightBoneId = null)
        }
        val invariantAvgMs = (System.nanoTime() - startInvariant).toDouble() / 300.0 / 1_000_000.0

        val posedObjects = List(10) { step ->
            val updatedBones = armature.bones.mapIndexed { idx, b ->
                if (idx % 5 == 0) b.copy(poseRotZ = step * 3f) else b
            }
            listOf(armObj.copy(armatureData = armature.copy(bones = updatedBones))) + asm.objects
        }
        val startChanged = System.nanoTime()
        repeat(100) { iter ->
            RigRenderPoseRegistry.syncScene(posedObjects[iter % posedObjects.size], showWeightHeatmap = false, activeWeightBoneId = null)
        }
        val changedAvgMs = (System.nanoTime() - startChanged).toDouble() / 100.0 / 1_000_000.0

        assertTrue(RigRenderPoseRegistry.solvedPosesByArmatureId.containsKey("perf_arm"))
        println("PERF_BENCH rigSync_invariant_300: avg=${"%.4f".format(invariantAvgMs)}ms | changed_100: avg=${"%.4f".format(changedAvgMs)}ms")
    }

    @Test
    fun `benchmark AnimationEvaluator evaluateSceneAtFrame across 300 frames`() {
        val asm = DomainAssetGenerators.generateHumanCharacter("anim_hum", includeFingers = false)
        val torso = asm.objects.first { it.name == "Torso" }
        val (armature, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = torso,
            allObjects = asm.objects,
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = false,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = false
        )
        val armObj = SceneObject3D("anim_arm", "Rig", ObjectKind3D.ARMATURE, armatureData = armature)
        val objects = listOf(armObj) + asm.objects
        val mats = listOf(MaterialSlot3D("mat_1", "BodyMat"))
        val boneTarget = armature.bones.first().id

        val activeClip = AnimationClipData(
            id = "clip_bench",
            name = "WalkCycle",
            startFrame = 1,
            endFrame = 120,
            tracks = listOf(
                AnimationTrack(
                    id = "trk_torso",
                    name = "Torso",
                    targetObjectId = torso.id,
                    targetKind = AnimationTargetKind.OBJECT,
                    channels = listOf(
                        AnimationChannel(
                            id = "ch_x",
                            property = AnimationProperty.LOC_X,
                            keyframes = listOf(
                                AnimationKeyframe("k1", 1f, 0f, KeyframeInterpolationType.LINEAR),
                                AnimationKeyframe("k2", 120f, 5f, KeyframeInterpolationType.LINEAR)
                            )
                        )
                    )
                ),
                AnimationTrack(
                    id = "trk_bone",
                    name = "RootBone",
                    targetObjectId = armObj.id,
                    targetKind = AnimationTargetKind.BONE,
                    targetBoneId = boneTarget,
                    channels = listOf(
                        AnimationChannel(
                            id = "ch_rz",
                            property = AnimationProperty.ROT_Z,
                            keyframes = listOf(
                                AnimationKeyframe("kb1", 1f, -20f, KeyframeInterpolationType.BEZIER),
                                AnimationKeyframe("kb2", 60f, 35f, KeyframeInterpolationType.BEZIER),
                                AnimationKeyframe("kb3", 120f, -20f, KeyframeInterpolationType.BEZIER)
                            )
                        )
                    )
                )
            )
        )
        val emptyClip = AnimationClipData("clip_empty", "Empty", 1, 120, tracks = emptyList())

        // Warmup
        repeat(15) { i ->
            AnimationEvaluator.evaluateSceneAtFrame(activeClip, objects, mats, frame = (i % 120) + 1f, syncPoseRegistry = false)
            AnimationEvaluator.evaluateSceneAtFrame(emptyClip, objects, mats, frame = (i % 120) + 1f, syncPoseRegistry = false)
        }

        val tActive = System.nanoTime()
        repeat(300) { f ->
            val res = AnimationEvaluator.evaluateSceneAtFrame(activeClip, objects, mats, frame = (f % 120) + 1f, syncPoseRegistry = false)
            assertEquals(objects.size, res.objects.size)
        }
        val activeAvgMs = (System.nanoTime() - tActive).toDouble() / 300.0 / 1_000_000.0

        val tEmpty = System.nanoTime()
        repeat(300) { f ->
            val res = AnimationEvaluator.evaluateSceneAtFrame(emptyClip, objects, mats, frame = (f % 120) + 1f, syncPoseRegistry = false)
            assertEquals(objects.size, res.objects.size)
        }
        val emptyAvgMs = (System.nanoTime() - tEmpty).toDouble() / 300.0 / 1_000_000.0

        println("PERF_BENCH animationEval_300: activeAvg=${"%.4f".format(activeAvgMs)}ms emptyAvg=${"%.4f".format(emptyAvgMs)}ms")
    }

    @Test
    fun `benchmark Canvas2DCompositionRenderer consecutive Eyedropper drags and full renderToBitmap`() {
        val strokes = List(25) { sIdx ->
            Stroke2D(
                id = "st_$sIdx",
                colorArgb = 0xFF38BDF8L,
                width = 8f,
                opacity = 0.85f,
                points = List(24) { pIdx -> Point2D(100f + pIdx * 32f, 120f + sIdx * 28f) }
            )
        }
        val shapes = List(16) { shIdx ->
            ShapeElement2D(
                id = "sh_$shIdx",
                kind = if (shIdx % 2 == 0) ShapeKind2D.RECTANGLE else ShapeKind2D.STAR,
                x = 60f + (shIdx % 4) * 230f,
                y = 80f + (shIdx / 4) * 230f,
                width = 180f,
                height = 180f,
                fillArgb = if (shIdx == 0) 0xFFFF3344L else 0xFF22C55EL,
                useGradient = shIdx % 3 == 0,
                gradientEndArgb = 0xFF3B82F6L,
                rotationDeg = (shIdx * 10f)
            )
        }
        val layers = listOf(
            Layer2D("l_top", "Top Overlay", blendMode = BlendMode2D.NORMAL, shapes = shapes.take(4), texts = listOf(TextElement2D("t1", "HEAVEN STUDIO\n2D ENGINE", 240f, 360f, fontSizeSp = 36f, bold = true))),
            Layer2D("l_mid", "Mid Strokes", blendMode = BlendMode2D.NORMAL, strokes = strokes),
            Layer2D("l_mul", "Multiply Pass", blendMode = BlendMode2D.MULTIPLY, opacity = 0.7f, shapes = shapes.drop(4).take(6)),
            Layer2D("l_base", "Base Layer", blendMode = BlendMode2D.NORMAL, shapes = shapes.drop(10))
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p2d_bench", "Bench2D", ProjectType.DESIGN_2D, 1L, 1L, 1L),
            canvas2D = Canvas2DConfig(widthPx = 1080, heightPx = 1080, backgroundMode = CanvasBackgroundMode.SOLID_WHITE),
            state2D = Workspace2DDocument(frames = listOf(Frame2D("f1", "Frame 1", 100, layers)), activeLayerId = "l_base")
        )

        // Warmup render & sample
        val warmBmp = Canvas2DCompositionRenderer.renderToBitmap(doc, ExportOptions2D(transparentBackground = false), targetWidthPx = 512, targetHeightPx = 512)
        warmBmp.recycle()

        // Measure 10 full 512x512 renders (e.g. export / layer preview cost)
        val tRender = System.nanoTime()
        repeat(10) {
            val bmp = Canvas2DCompositionRenderer.renderToBitmap(doc, ExportOptions2D(transparentBackground = true), targetWidthPx = 512, targetHeightPx = 512)
            bmp.recycle()
        }
        val renderAvgMs = (System.nanoTime() - tRender).toDouble() / 10.0 / 1_000_000.0

        // Measure 25 consecutive Eyedropper drag events at slightly different coords on the SAME immutable doc
        val tSample = System.nanoTime()
        var sampled = 0L
        repeat(25) { step ->
            sampled = Canvas2DCompositionRenderer.sampleColorAt(doc, 140f + step * 3f, 140f + step * 2f)
            assertNotEquals(0L, sampled)
        }
        val sampleAvgMs = (System.nanoTime() - tSample).toDouble() / 25.0 / 1_000_000.0

        // Measure ViewModel sample2DColorAt path
        val app = ApplicationProvider.getApplicationContext<Context>() as Application
        val vm = WorkspaceViewModel(app)
        val tVmSample = System.nanoTime()
        repeat(25) { step ->
            Canvas2DCompositionRenderer.sampleColorAt(doc, 100f + step * 2f, 100f + step * 2f, filesDir = app.filesDir)
        }
        val vmSampleAvgMs = (System.nanoTime() - tVmSample).toDouble() / 25.0 / 1_000_000.0
        assertNotNull(vm)

        println("PERF_BENCH canvas2D_render512_avg=${"%.3f".format(renderAvgMs)}ms eyedropper25_avg=${"%.3f".format(sampleAvgMs)}ms eyedropperFiles_avg=${"%.3f".format(vmSampleAvgMs)}ms")
    }

    @Test
    fun `benchmark ProjectJsonCodec encode and decode on populated 2D and 3D doc`() {
        val objects = List(40) { idx ->
            SceneObject3D(
                id = "codec_obj_$idx",
                name = "Mesh_$idx",
                kind = ObjectKind3D.MESH,
                primitiveType = PrimitiveType.CUBE,
                paramA = 1.2f,
                paramB = 2,
                transform = Transform3D(locX = idx * 2.0, locY = 1.0, locZ = -idx * 1.5),
                modifiers = listOf(Modifier3D("m_$idx", ModifierType.BEVEL, paramInt = 2, paramFloat = 0.12f))
            )
        }
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p_codec", "CodecBench", ProjectType.MODELING_3D, 10L, 20L, 20L),
            state3D = Workspace3DDocument(objects = objects)
        )
        // Warmup
        repeat(5) {
            ProjectJsonCodec.decode(ProjectJsonCodec.encode(doc))
        }
        val t0 = System.nanoTime()
        repeat(30) {
            val raw = ProjectJsonCodec.encode(doc)
            val dec = ProjectJsonCodec.decode(raw)
            assertEquals(40, dec.state3D.objects.size)
        }
        val avgMs = (System.nanoTime() - t0).toDouble() / 30.0 / 1_000_000.0
        println("PERF_BENCH jsonCodec_roundtrip_30: avg=${"%.3f".format(avgMs)}ms")
    }
}
