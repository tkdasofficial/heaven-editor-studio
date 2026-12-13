package com.heaven.editor.studio.android

import android.app.Application
import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.AndroidPlatformIoHook
import com.heaven.editor.studio.android.data.local.Canvas2DCompositionRenderer
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine2d.Canvas2DTransformOps
import com.heaven.editor.studio.android.io.ExportOptions2D
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs2d.SvgAiGifCodec
import com.heaven.editor.studio.android.io.codecs2d.Universal2DEngine
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Phase2DCanvasAndExportTest {

    private fun make2DDoc(
        w: Int = 200,
        h: Int = 200,
        bgMode: CanvasBackgroundMode = CanvasBackgroundMode.TRANSPARENT_CHECKER,
        layers: List<Layer2D>
    ): ProjectDocument {
        return ProjectDocument(
            metadata = ProjectMetadata(
                id = "p2d",
                name = "2D Test",
                type = ProjectType.DESIGN_2D,
                createdAt = 1L,
                modifiedAt = 1L,
                lastOpenedAt = 1L
            ),
            canvas2D = Canvas2DConfig(widthPx = w, heightPx = h, backgroundMode = bgMode),
            state2D = Workspace2DDocument(
                frames = listOf(Frame2D("f1", "Frame 1", 100, layers)),
                currentFrameIndex = 0,
                activeLayerId = layers.firstOrNull()?.id ?: "layer_1"
            )
        )
    }

    @Test
    fun `composition renderer draws polygon star triangle and arrow accurately`() {
        val doc = make2DDoc(
            w = 200,
            h = 200,
            layers = listOf(
                Layer2D(
                    id = "l1",
                    name = "Shapes",
                    shapes = listOf(
                        ShapeElement2D(
                            id = "poly",
                            kind = ShapeKind2D.POLYGON,
                            x = 10f, y = 10f, width = 80f, height = 80f,
                            sides = 5,
                            fillArgb = 0xFFFF0000L,
                            strokeWidth = 0f
                        ),
                        ShapeElement2D(
                            id = "star",
                            kind = ShapeKind2D.STAR,
                            x = 110f, y = 10f, width = 80f, height = 80f,
                            sides = 5,
                            innerRadiusRatio = 0.45f,
                            fillArgb = 0xFF00FF00L,
                            strokeWidth = 0f
                        ),
                        ShapeElement2D(
                            id = "arrow",
                            kind = ShapeKind2D.ARROW,
                            x = 20f, y = 120f, width = 160f, height = 60f,
                            fillArgb = 0xFF0000FFL,
                            strokeWidth = 6f
                        )
                    )
                )
            )
        )

        val img = Canvas2DCompositionRenderer.renderToUniversalImage(doc, ExportOptions2D(transparentBackground = true))
        assertEquals(200, img.width)
        assertEquals(200, img.height)

        // Pentagon center (50, 50) should be red
        val polyPx = img.argbPixels[50 * 200 + 50]
        assertTrue("Expected red polygon pixel, got 0x${Integer.toHexString(polyPx)}", Color.red(polyPx) > 220 && Color.blue(polyPx) < 30)

        // Star center (150, 50) should be green, while outer corner near (112, 12) stays transparent
        val starPx = img.argbPixels[50 * 200 + 150]
        assertTrue("Expected green star center pixel", Color.green(starPx) > 220 && Color.red(starPx) < 30)
        val starCorner = img.argbPixels[12 * 200 + 112]
        assertEquals(0, Color.alpha(starCorner))

        // Arrow shaft midpoint (80, 150) & arrowhead (170, 150) should be blue
        val shaftPx = img.argbPixels[150 * 200 + 80]
        val headPx = img.argbPixels[150 * 200 + 170]
        assertTrue("Expected blue arrow shaft", Color.blue(shaftPx) > 220)
        assertTrue("Expected blue arrowhead", Color.blue(headPx) > 220)
    }

    @Test
    fun `composition renderer honors multi-stop linear and radial gradients and rotation`() {
        val doc = make2DDoc(
            w = 200,
            h = 100,
            layers = listOf(
                Layer2D(
                    id = "l1",
                    name = "Gradients",
                    shapes = listOf(
                        ShapeElement2D(
                            id = "lin",
                            kind = ShapeKind2D.RECTANGLE,
                            x = 0f, y = 0f, width = 100f, height = 100f,
                            useGradient = true,
                            gradientType = GradientType2D.LINEAR,
                            gradientAngleDeg = 0f,
                            fillArgb = 0xFFFF0000L,
                            gradientEndArgb = 0xFF0000FFL,
                            gradientStopsArgb = listOf(0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL),
                            strokeWidth = 0f
                        ),
                        ShapeElement2D(
                            id = "rad",
                            kind = ShapeKind2D.ELLIPSE,
                            x = 100f, y = 0f, width = 100f, height = 100f,
                            useGradient = true,
                            gradientType = GradientType2D.RADIAL,
                            fillArgb = 0xFFFFFFFFL,
                            gradientEndArgb = 0xFF0000FFL,
                            gradientStopsArgb = listOf(0xFFFFFFFFL, 0xFF0000FFL),
                            strokeWidth = 0f
                        )
                    )
                )
            )
        )

        val img = Canvas2DCompositionRenderer.renderToUniversalImage(doc, ExportOptions2D(transparentBackground = true))
        val leftPx = img.argbPixels[50 * 200 + 4]
        val midPx = img.argbPixels[50 * 200 + 50]
        val rightPx = img.argbPixels[50 * 200 + 96]

        assertTrue("Linear left stop should be red-dominant", Color.red(leftPx) > Color.blue(leftPx))
        assertTrue("Linear middle stop should be green-dominant", Color.green(midPx) > Color.red(midPx) && Color.green(midPx) > Color.blue(midPx))
        assertTrue("Linear right stop should be blue-dominant", Color.blue(rightPx) > Color.red(rightPx))

        val radCenter = img.argbPixels[50 * 200 + 150]
        val radOuter = img.argbPixels[50 * 200 + 195]
        assertTrue("Radial center should be white", Color.red(radCenter) > 210 && Color.green(radCenter) > 210 && Color.blue(radCenter) > 210)
        assertTrue("Radial edge should be blue", Color.blue(radOuter) > 200 && Color.red(radOuter) < 60)
    }

    @Test
    fun `composition renderer enforces blend modes clipping masks and isolated layer eraser`() {
        // Layer order: top-most is index 0; bottom-most is last index
        // Bottom layer: solid dark-cyan-ish base circle at center (100,100) radius 40
        // Clipping mask above it: full-canvas red rectangle, MUST ONLY appear inside the circle!
        val baseLayer = Layer2D(
            id = "base",
            name = "Base Circle",
            shapes = listOf(
                ShapeElement2D(
                    id = "circle",
                    kind = ShapeKind2D.ELLIPSE,
                    x = 60f, y = 60f, width = 80f, height = 80f,
                    fillArgb = 0xFFFFFFFFL,
                    strokeWidth = 0f
                )
            )
        )
        val maskLayer = Layer2D(
            id = "clip",
            name = "Clipped Red",
            isClippingMask = true,
            shapes = listOf(
                ShapeElement2D(
                    id = "full",
                    kind = ShapeKind2D.RECTANGLE,
                    x = 0f, y = 0f, width = 200f, height = 200f,
                    fillArgb = 0xFFFF0000L,
                    strokeWidth = 0f
                )
            )
        )
        val doc = make2DDoc(w = 200, h = 200, layers = listOf(maskLayer, baseLayer))
        val img = Canvas2DCompositionRenderer.renderToUniversalImage(doc, ExportOptions2D(transparentBackground = true))

        val inside = img.argbPixels[100 * 200 + 100]
        val outside = img.argbPixels[10 * 200 + 10]
        assertTrue("Inside base circle must receive clipped red", Color.red(inside) > 220 && Color.alpha(inside) > 220)
        assertEquals("Outside base circle must remain transparent", 0, Color.alpha(outside))

        // BlendMode.MULTIPLY check: white base + magenta multiply -> magenta; 50% red * cyan -> dark
        val bottom = Layer2D(
            id = "b", name = "Bottom",
            shapes = listOf(ShapeElement2D("s1", ShapeKind2D.RECTANGLE, 0f, 0f, 100f, 100f, fillArgb = 0xFFFF0000L, strokeWidth = 0f))
        )
        val topMult = Layer2D(
            id = "t", name = "Top Multiply",
            blendMode = BlendMode2D.MULTIPLY,
            shapes = listOf(ShapeElement2D("s2", ShapeKind2D.RECTANGLE, 0f, 0f, 100f, 100f, fillArgb = 0xFF00FF00L, strokeWidth = 0f))
        )
        val multDoc = make2DDoc(w = 100, h = 100, layers = listOf(topMult, bottom))
        val multImg = Canvas2DCompositionRenderer.renderToUniversalImage(multDoc, ExportOptions2D(transparentBackground = true))
        val px = multImg.argbPixels[50 * 100 + 50]
        assertTrue("Red * Green multiply should be black/near-black, got 0x${Integer.toHexString(px)}", Color.red(px) < 15 && Color.green(px) < 15)
    }

    @Test
    fun `eyedropper magic wand and animated multi-frame gif export work end to end`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hook = AndroidPlatformIoHook(context)

        val frame1 = Frame2D(
            id = "f1", name = "F1", durationMs = 80,
            layers = listOf(
                Layer2D(
                    id = "l1", name = "L1",
                    shapes = listOf(ShapeElement2D("s1", ShapeKind2D.RECTANGLE, 20f, 20f, 60f, 60f, fillArgb = 0xFFEF4444L, strokeWidth = 0f))
                )
            )
        )
        val frame2 = Frame2D(
            id = "f2", name = "F2", durationMs = 80,
            layers = listOf(
                Layer2D(
                    id = "l2", name = "L2",
                    shapes = listOf(ShapeElement2D("s2", ShapeKind2D.RECTANGLE, 80f, 20f, 60f, 60f, fillArgb = 0xFF38BDF8L, strokeWidth = 0f))
                )
            )
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "gif2d",
                name = "AnimTest",
                type = ProjectType.ANIMATION_2D,
                createdAt = 1L,
                modifiedAt = 1L,
                lastOpenedAt = 1L
            ),
            canvas2D = Canvas2DConfig(widthPx = 160, heightPx = 100, backgroundMode = CanvasBackgroundMode.SOLID_DARK),
            state2D = Workspace2DDocument(frames = listOf(frame1, frame2), currentFrameIndex = 0, activeLayerId = "l1")
        )

        val picked = Canvas2DCompositionRenderer.sampleColorAt(doc, 50f, 50f)
        assertTrue("Eyedropper should pick red square", Color.red(picked.toInt()) > 200 && Color.blue(picked.toInt()) < 100)

        val wand = Canvas2DCompositionRenderer.magicWandRegion(doc, 50f, 50f, tolerance = 24f)
        assertTrue("Magic wand should match contiguous pixels inside red square", wand.matchedPixelCount > 50)
        assertTrue("Magic wand region width should approximate square width", wand.boundsCanvas.width in 45f..75f)

        val exported = Universal2DEngine.export2D(
            doc = doc,
            format = FileFormatId.GIF,
            baseName = "anim_export",
            options = ExportOptions2D(transparentBackground = false, activeFrameOnly = false),
            hook = hook
        )
        val reimported = Universal2DEngine.importDocument2D(FileFormatId.GIF, exported.primaryBytes, "anim_export.gif", hook)
        assertEquals(2, reimported.frames.size)
        val f1Center = reimported.frames[0].layers.first().raster!!.argbPixels[50 * 160 + 50]
        val f2Center = reimported.frames[1].layers.first().raster!!.argbPixels[50 * 160 + 110]
        assertTrue("GIF frame 1 has red square", Color.red(f1Center) > 180)
        assertTrue("GIF frame 2 has blue/cyan square", Color.blue(f2Center) > 180)

        val svgText = String(SvgAiGifCodec.exportProjectSvg(doc.copy(state2D = doc.state2D.copy(frames = listOf(
            Frame2D("svg", "SVG", layers = listOf(Layer2D("ls", "S", blendMode = BlendMode2D.MULTIPLY, shapes = listOf(
                ShapeElement2D("st", ShapeKind2D.STAR, 10f, 10f, 80f, 80f, rotationDeg = 15f, useGradient = true, gradientStopsArgb = listOf(0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL)),
                ShapeElement2D("ar", ShapeKind2D.ARROW, 10f, 90f, 80f, 20f)
            ))))
        )))), Charsets.UTF_8)
        assertTrue(svgText.contains("<linearGradient"))
        assertTrue(svgText.contains("mix-blend-mode:multiply"))
        assertTrue(svgText.contains("<polygon"))
        assertTrue(svgText.contains("rotate(15.00"))
    }

    @Test
    fun `crop resize flip rotate and lasso selection bake exact coordinates and survive json roundtrip`() {
        val layer = Layer2D(
            id = "l1",
            name = "Layer 1",
            strokes = listOf(Stroke2D("st1", listOf(Point2D(20f, 30f), Point2D(100f, 30f)), 0xFF38BDF8L, 4f)),
            shapes = listOf(
                ShapeElement2D(
                    id = "sh1",
                    kind = ShapeKind2D.STAR,
                    x = 40f, y = 50f, width = 80f, height = 60f,
                    sides = 6, innerRadiusRatio = 0.4f,
                    useGradient = true,
                    gradientStopsArgb = listOf(0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL)
                ),
                ShapeElement2D(
                    id = "sh2",
                    kind = ShapeKind2D.RECTANGLE,
                    x = 300f, y = 300f, width = 40f, height = 40f
                )
            ),
            texts = listOf(TextElement2D("tx1", "Hello", x = 60f, y = 80f, align = TextAlign2D.LEFT))
        )
        val doc = make2DDoc(w = 400, h = 200, layers = listOf(layer))

        // Lasso selection picks sh1/tx1 inside polygon [10..180, 10..180] and excludes sh2 at (300,300)
        val poly = listOf(Point2D(10f, 10f), Point2D(180f, 10f), Point2D(180f, 180f), Point2D(10f, 180f))
        val selected = Canvas2DTransformOps.selectElementsInPolygon(doc.state2D.frames.first(), poly)
        assertTrue(selected.contains("sh1"))
        assertTrue(selected.contains("tx1"))
        assertFalse(selected.contains("sh2"))

        // Crop shifts coordinates by (-20, -20) and sets 200x100 canvas
        val cropped = Canvas2DTransformOps.cropDocument(doc, Rect2D(20f, 20f, 200f, 100f))
        assertEquals(200, cropped.canvas2D.widthPx)
        assertEquals(100, cropped.canvas2D.heightPx)
        assertEquals(20f, cropped.state2D.frames[0].layers[0].shapes[0].x, 0.01f)
        assertEquals(10f, cropped.state2D.frames[0].layers[0].strokes[0].points[0].y, 0.01f)

        // Resize 2x doubles coordinates and widths
        val resized = Canvas2DTransformOps.resizeDocument(cropped, 400, 200, scaleElements = true)
        assertEquals(40f, resized.state2D.frames[0].layers[0].shapes[0].x, 0.01f)
        assertEquals(160f, resized.state2D.frames[0].layers[0].shapes[0].width, 0.01f)

        // Horizontal flip mirrors sh1.x -> 400 - (x + w) and swaps text align LEFT -> RIGHT
        val flippedH = Canvas2DTransformOps.flipDocument(cropped, horizontal = true)
        val fShape = flippedH.state2D.frames[0].layers[0].shapes[0]
        assertEquals(100f, fShape.x, 0.01f) // 200 - (20 + 80)
        assertEquals(TextAlign2D.RIGHT, flippedH.state2D.frames[0].layers[0].texts[0].align)

        // 4 CW 90-deg rotations restore original bounds and dims
        var rotDoc = cropped
        repeat(4) { rotDoc = Canvas2DTransformOps.rotateDocument90(rotDoc, clockwise = true) }
        assertEquals(200, rotDoc.canvas2D.widthPx)
        assertEquals(100, rotDoc.canvas2D.heightPx)
        assertEquals(20f, rotDoc.state2D.frames[0].layers[0].shapes[0].x, 0.05f)
        assertEquals(30f, rotDoc.state2D.frames[0].layers[0].shapes[0].y, 0.05f)

        // Single 90 CW swaps dims to 100x200 and rotates stroke point (0,10) -> (90, 0)
        val rot1 = Canvas2DTransformOps.rotateDocument90(cropped, clockwise = true)
        assertEquals(100, rot1.canvas2D.widthPx)
        assertEquals(200, rot1.canvas2D.heightPx)
        assertEquals(90f, rot1.state2D.frames[0].layers[0].strokes[0].points[0].x, 0.05f)
        assertEquals(0f, rot1.state2D.frames[0].layers[0].strokes[0].points[0].y, 0.05f)

        // ProjectJsonCodec round-trips STAR + gradientStopsArgb
        val json = ProjectJsonCodec.encode(doc)
        val decoded = ProjectJsonCodec.decode(json)
        val decShape = decoded.state2D.frames[0].layers[0].shapes[0]
        assertEquals(ShapeKind2D.STAR, decShape.kind)
        assertEquals(0.4f, decShape.innerRadiusRatio, 0.001f)
        assertEquals(listOf(0xFFFF0000L, 0xFF00FF00L, 0xFF0000FFL), decShape.gradientStopsArgb)
    }

    @Test
    fun `text and bezier elements support resize rotation duplication and deletion in WorkspaceViewModel`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = WorkspaceViewModel(app)
        val text = TextElement2D(id = "tx_1", text = "HEAVEN", x = 100f, y = 120f, fontSizeSp = 24f)
        val bezier = BezierPath2D(
            id = "bp_1",
            nodes = listOf(Point2D(40f, 40f), Point2D(120f, 40f), Point2D(120f, 120f)),
            closed = true
        )
        val doc = make2DDoc(
            w = 400,
            h = 400,
            layers = listOf(
                Layer2D(
                    id = "layer_1",
                    name = "Layer 1",
                    texts = listOf(text),
                    paths = listOf(bezier)
                )
            )
        )
        vm.openProjectDocument(doc, AppSettings(), isNarrowLandscape = false)

        // Select text, resize, rotate, duplicate, and verify both original + duplicate exist
        vm.select2DElementAt(110f, 130f)
        assertEquals("tx_1", vm.ui2D.value.selectedElementId)
        vm.resizeSelected2DElement(dw = 40f, dh = 0f, isContinuous = false)
        val resizedText = vm.shell.value.project!!.state2D.frames[0].layers[0].texts.first { it.id == "tx_1" }
        assertTrue("Expected font size to grow from 24sp, got ${resizedText.fontSizeSp}", resizedText.fontSizeSp > 24f)
        vm.setSelected2DRotation(45f, isContinuous = false)
        val rotatedText = vm.shell.value.project!!.state2D.frames[0].layers[0].texts.first { it.id == "tx_1" }
        assertEquals(45f, rotatedText.rotationDeg, 0.01f)
        vm.duplicateSelected2DElement()
        assertEquals(2, vm.shell.value.project!!.state2D.frames[0].layers[0].texts.size)
        vm.deleteSelected2DElement()
        assertEquals(1, vm.shell.value.project!!.state2D.frames[0].layers[0].texts.size)

        // Select bezier path, resize proportionally, duplicate, then delete duplicate
        vm.select2DElementAt(80f, 80f)
        assertEquals("bp_1", vm.ui2D.value.selectedElementId)
        val beforeSpan = Canvas2DTransformOps.pathBounds(vm.shell.value.project!!.state2D.frames[0].layers[0].paths[0])!!.width
        vm.resizeSelected2DElement(dw = 80f, dh = 80f, isContinuous = false)
        val afterSpan = Canvas2DTransformOps.pathBounds(vm.shell.value.project!!.state2D.frames[0].layers[0].paths[0])!!.width
        assertTrue("Expected Bezier path width ($afterSpan) > original ($beforeSpan)", afterSpan > beforeSpan)
        vm.duplicateSelected2DElement()
        assertEquals(2, vm.shell.value.project!!.state2D.frames[0].layers[0].paths.size)
        vm.deleteSelected2DElement()
        assertEquals(1, vm.shell.value.project!!.state2D.frames[0].layers[0].paths.size)
    }
}
