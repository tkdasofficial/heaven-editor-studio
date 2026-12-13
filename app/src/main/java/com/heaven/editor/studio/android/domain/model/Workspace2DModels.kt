package com.heaven.editor.studio.android.domain.model

enum class ToolGroup2D(val label: String) {
    SELECTION("Selection"),
    DRAWING("Drawing"),
    SHAPES("Basic Shapes"),
    VECTOR("Vector"),
    COLOR("Color"),
    TEXT("Text"),
    CANVAS("Canvas")
}

enum class Tool2D(
    val label: String,
    val group: ToolGroup2D,
    val isPrototypeOnly: Boolean = false
) {
    // Selection
    SELECT_MOVE("Select / Move", ToolGroup2D.SELECTION),
    TRANSFORM("Transform", ToolGroup2D.SELECTION),
    RECT_SELECT("Rect Select", ToolGroup2D.SELECTION),
    LASSO_SELECT("Lasso Select", ToolGroup2D.SELECTION),
    MAGIC_WAND("Magic Wand", ToolGroup2D.SELECTION),

    // Drawing
    PENCIL("Pencil", ToolGroup2D.DRAWING),
    BRUSH("Brush", ToolGroup2D.DRAWING),
    ERASER("Eraser", ToolGroup2D.DRAWING),
    LINE_DRAW("Line", ToolGroup2D.DRAWING),
    FREEHAND_PATH("Freehand Path", ToolGroup2D.DRAWING),

    // Basic shapes (asset-free geometric shapes only)
    SHAPE_CIRCLE("Circle / Ellipse", ToolGroup2D.SHAPES),
    SHAPE_RECT("Rectangle / Square", ToolGroup2D.SHAPES),
    SHAPE_TRIANGLE("Triangle", ToolGroup2D.SHAPES),
    SHAPE_POLYGON("Polygon", ToolGroup2D.SHAPES),
    SHAPE_STAR("Star", ToolGroup2D.SHAPES),
    SHAPE_LINE("Line Shape", ToolGroup2D.SHAPES),
    SHAPE_ARROW("Arrow", ToolGroup2D.SHAPES),

    // Vector
    PEN_BEZIER("Pen / Bezier", ToolGroup2D.VECTOR),
    NODE_SELECT("Node Select", ToolGroup2D.VECTOR),
    PATH_EDIT("Path Edit", ToolGroup2D.VECTOR),

    // Color
    EYEDROPPER("Color Picker", ToolGroup2D.COLOR),
    SOLID_FILL("Solid Fill", ToolGroup2D.COLOR),
    GRADIENT_FILL("Gradient", ToolGroup2D.COLOR),

    // Text
    TEXT_TOOL("Text", ToolGroup2D.TEXT),

    // Canvas
    CROP("Crop", ToolGroup2D.CANVAS),
    RESIZE_CANVAS("Resize", ToolGroup2D.CANVAS),
    ROTATE_CANVAS("Rotate Canvas", ToolGroup2D.CANVAS),
    FLIP_CANVAS("Flip Canvas", ToolGroup2D.CANVAS)
}

enum class BlendMode2D(val label: String) {
    NORMAL("Normal"),
    MULTIPLY("Multiply"),
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    DARKEN("Darken"),
    LIGHTEN("Lighten")
}

enum class TextAlign2D(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right")
}

enum class GradientType2D(val label: String) {
    LINEAR("Linear"),
    RADIAL("Radial")
}

enum class BezierNodeType(val label: String) {
    CORNER("Corner"),
    SMOOTH("Smooth")
}

data class Point2D(val x: Float, val y: Float)

data class Rect2D(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right: Float get() = x + width
    val bottom: Float get() = y + height
}

data class Stroke2D(
    val id: String,
    val points: List<Point2D>,
    val colorArgb: Long,
    val width: Float,
    val opacity: Float = 1f,
    val hardness: Float = 1f,
    val isEraser: Boolean = false
)

enum class ShapeKind2D(val label: String) {
    RECTANGLE("Rectangle"),
    ELLIPSE("Circle / Ellipse"),
    TRIANGLE("Triangle"),
    POLYGON("Polygon"),
    STAR("Star"),
    LINE("Line"),
    ARROW("Arrow")
}

data class ShapeElement2D(
    val id: String,
    val kind: ShapeKind2D,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotationDeg: Float = 0f,
    val fillArgb: Long = 0xFF38BDF8,
    val strokeArgb: Long = 0xFFE6EDF3,
    val strokeWidth: Float = 3f,
    val cornerRadius: Float = 0f,
    val sides: Int = 6,
    val opacity: Float = 1f,
    val useGradient: Boolean = false,
    val gradientEndArgb: Long = 0xFF818CF8,
    val gradientType: GradientType2D = GradientType2D.LINEAR,
    val gradientAngleDeg: Float = 45f,
    val innerRadiusRatio: Float = 0.45f,
    val gradientStopsArgb: List<Long> = emptyList()
) {
    fun effectiveGradientStops(): List<Long> =
        if (gradientStopsArgb.size >= 2) gradientStopsArgb else listOf(fillArgb, gradientEndArgb)
}

data class TextElement2D(
    val id: String,
    val text: String = "Text",
    val x: Float,
    val y: Float,
    val fontSizeSp: Float = 36f,
    val fontFamily: String = "Inter",
    val bold: Boolean = false,
    val align: TextAlign2D = TextAlign2D.LEFT,
    val lineSpacing: Float = 1.2f,
    val colorArgb: Long = 0xFFE6EDF3,
    val rotationDeg: Float = 0f
)

data class BezierPath2D(
    val id: String,
    val nodes: List<Point2D>,
    val nodeType: BezierNodeType = BezierNodeType.SMOOTH,
    val closed: Boolean = false,
    val strokeArgb: Long = 0xFF38BDF8,
    val fillArgb: Long? = null,
    val strokeWidth: Float = 3f
)

data class RasterImageElement2D(
    val id: String,
    val label: String,
    val filePath: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotationDeg: Float = 0f,
    val opacity: Float = 1f
)

data class Layer2D(
    val id: String,
    val name: String,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val opacity: Float = 1f,
    val blendMode: BlendMode2D = BlendMode2D.NORMAL,
    val isGroup: Boolean = false,
    val isClippingMask: Boolean = false,
    val strokes: List<Stroke2D> = emptyList(),
    val shapes: List<ShapeElement2D> = emptyList(),
    val texts: List<TextElement2D> = emptyList(),
    val paths: List<BezierPath2D> = emptyList(),
    val images: List<RasterImageElement2D> = emptyList()
)

data class Frame2D(
    val id: String,
    val name: String,
    val durationMs: Int = 100,
    val layers: List<Layer2D>
)

data class ToolSettings2D(
    val brushSize: Float = 12f,
    val hardness: Float = 0.85f,
    val opacity: Float = 1.0f,
    val flow: Float = 1.0f,
    val spacing: Float = 0.15f,
    val smoothing: Float = 0.35f,
    val shapeCornerRadius: Float = 8f,
    val strokeWidth: Float = 4f,
    val aspectLock: Boolean = false,
    val polygonSides: Int = 6,
    val starInnerRatio: Float = 0.45f,
    val feather: Float = 0f,
    val expandContract: Float = 0f,
    val magicWandTolerance: Float = 32f,
    val gradientType: GradientType2D = GradientType2D.LINEAR,
    val gradientAngleDeg: Float = 45f,
    val gradientStopsArgb: List<Long> = listOf(0xFF38BDF8L, 0xFF818CF8L),
    val bezierNodeType: BezierNodeType = BezierNodeType.SMOOTH,
    val closeBezierPath: Boolean = false,
    val textFontFamily: String = "Inter",
    val textSize: Float = 36f,
    val textBold: Boolean = false,
    val textAlign: TextAlign2D = TextAlign2D.LEFT,
    val textLineSpacing: Float = 1.2f,
    val foregroundArgb: Long = 0xFF38BDF8,
    val backgroundArgb: Long = 0xFF1E293B,
    val useFill: Boolean = true,
    val useStroke: Boolean = true
)

data class Workspace2DDocument(
    val frames: List<Frame2D> = listOf(
        Frame2D(
            id = "frame_1",
            name = "Frame 1",
            durationMs = 100,
            layers = listOf(Layer2D(id = "layer_1", name = "Layer 1"))
        )
    ),
    val currentFrameIndex: Int = 0,
    val activeLayerId: String = "layer_1",
    val showGrid: Boolean = true,
    val showRulers: Boolean = true,
    val showGuides: Boolean = true,
    val snapToGrid: Boolean = false,
    val onionSkinPrev: Boolean = true,
    val onionSkinNext: Boolean = false,
    val onionSkinOpacity: Float = 0.35f,
    val playbackFps: Int = 12,
    val loopPlayback: Boolean = true
)
