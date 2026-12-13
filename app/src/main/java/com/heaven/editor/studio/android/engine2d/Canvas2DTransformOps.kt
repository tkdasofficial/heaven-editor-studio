package com.heaven.editor.studio.android.engine2d

import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin coordinate transforms, hit testing, crop, resize, flip, and 90° rotation
 * operations for 2D Studio documents. Preserves full fidelity across all frames & layers.
 */
object Canvas2DTransformOps {

    fun cropDocument(doc: ProjectDocument, crop: Rect2D): ProjectDocument {
        val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
        val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
        val x0 = crop.x.coerceIn(0f, cw - 16f)
        val y0 = crop.y.coerceIn(0f, ch - 16f)
        val newW = crop.width.coerceIn(16f, cw - x0).roundToInt().coerceAtLeast(16)
        val newH = crop.height.coerceIn(16f, ch - y0).roundToInt().coerceAtLeast(16)

        val updatedFrames = doc.state2D.frames.map { frame ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(
                    strokes = layer.strokes.map { st ->
                        st.copy(points = st.points.map { Point2D(it.x - x0, it.y - y0) })
                    },
                    shapes = layer.shapes.map { sh ->
                        sh.copy(x = sh.x - x0, y = sh.y - y0)
                    },
                    texts = layer.texts.map { tx ->
                        tx.copy(x = tx.x - x0, y = tx.y - y0)
                    },
                    paths = layer.paths.map { bp ->
                        bp.copy(nodes = bp.nodes.map { Point2D(it.x - x0, it.y - y0) })
                    },
                    images = layer.images.map { im ->
                        im.copy(x = im.x - x0, y = im.y - y0)
                    }
                )
            })
        }
        return withUpdatedCanvasDims(doc, newW, newH, updatedFrames)
    }

    fun resizeDocument(
        doc: ProjectDocument,
        targetW: Int,
        targetH: Int,
        scaleElements: Boolean
    ): ProjectDocument {
        val oldW = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
        val oldH = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
        val newW = targetW.coerceIn(16, 4096)
        val newH = targetH.coerceIn(16, 4096)
        if (!scaleElements) {
            return withUpdatedCanvasDims(doc, newW, newH, doc.state2D.frames)
        }
        val sx = newW.toFloat() / oldW
        val sy = newH.toFloat() / oldH
        val avg = (sx + sy) * 0.5f

        val updatedFrames = doc.state2D.frames.map { frame ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(
                    strokes = layer.strokes.map { st ->
                        st.copy(
                            points = st.points.map { Point2D(it.x * sx, it.y * sy) },
                            width = (st.width * avg).coerceAtLeast(1f)
                        )
                    },
                    shapes = layer.shapes.map { sh ->
                        sh.copy(
                            x = sh.x * sx,
                            y = sh.y * sy,
                            width = sh.width * sx,
                            height = sh.height * sy,
                            strokeWidth = sh.strokeWidth * avg,
                            cornerRadius = sh.cornerRadius * avg
                        )
                    },
                    texts = layer.texts.map { tx ->
                        tx.copy(
                            x = tx.x * sx,
                            y = tx.y * sy,
                            fontSizeSp = (tx.fontSizeSp * avg).coerceAtLeast(6f)
                        )
                    },
                    paths = layer.paths.map { bp ->
                        bp.copy(
                            nodes = bp.nodes.map { Point2D(it.x * sx, it.y * sy) },
                            strokeWidth = (bp.strokeWidth * avg).coerceAtLeast(1f)
                        )
                    },
                    images = layer.images.map { im ->
                        im.copy(
                            x = im.x * sx,
                            y = im.y * sy,
                            width = (im.width * sx).coerceAtLeast(4f),
                            height = (im.height * sy).coerceAtLeast(4f)
                        )
                    }
                )
            })
        }
        return withUpdatedCanvasDims(doc, newW, newH, updatedFrames)
    }

    fun flipDocument(doc: ProjectDocument, horizontal: Boolean): ProjectDocument {
        val w = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
        val h = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)

        val updatedFrames = doc.state2D.frames.map { frame ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(
                    strokes = layer.strokes.map { st ->
                        st.copy(points = st.points.map { p ->
                            if (horizontal) Point2D(w - p.x, p.y) else Point2D(p.x, h - p.y)
                        })
                    },
                    shapes = layer.shapes.map { sh -> flipShape(sh, w, h, horizontal) },
                    texts = layer.texts.map { tx ->
                        if (horizontal) {
                            tx.copy(
                                x = w - tx.x,
                                rotationDeg = normalizeDeg(-tx.rotationDeg),
                                align = when (tx.align) {
                                    TextAlign2D.LEFT -> TextAlign2D.RIGHT
                                    TextAlign2D.RIGHT -> TextAlign2D.LEFT
                                    TextAlign2D.CENTER -> TextAlign2D.CENTER
                                }
                            )
                        } else {
                            tx.copy(
                                y = h - tx.y,
                                rotationDeg = normalizeDeg(-tx.rotationDeg)
                            )
                        }
                    },
                    paths = layer.paths.map { bp ->
                        bp.copy(nodes = bp.nodes.map { p ->
                            if (horizontal) Point2D(w - p.x, p.y) else Point2D(p.x, h - p.y)
                        })
                    },
                    images = layer.images.map { im ->
                        if (horizontal) {
                            im.copy(x = w - (im.x + im.width), rotationDeg = normalizeDeg(-im.rotationDeg))
                        } else {
                            im.copy(y = h - (im.y + im.height), rotationDeg = normalizeDeg(-im.rotationDeg))
                        }
                    }
                )
            })
        }
        return doc.copy(state2D = doc.state2D.copy(frames = updatedFrames))
    }

    fun rotateDocument90(doc: ProjectDocument, clockwise: Boolean = true): ProjectDocument {
        val oldW = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
        val oldH = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
        val newW = doc.canvas2D.heightPx.coerceAtLeast(16)
        val newH = doc.canvas2D.widthPx.coerceAtLeast(16)
        val deltaDeg = if (clockwise) 90f else -90f

        fun rotPt(x: Float, y: Float): Point2D =
            if (clockwise) Point2D(oldH - y, x) else Point2D(y, oldW - x)

        val updatedFrames = doc.state2D.frames.map { frame ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(
                    strokes = layer.strokes.map { st ->
                        st.copy(points = st.points.map { rotPt(it.x, it.y) })
                    },
                    shapes = layer.shapes.map { sh ->
                        when (sh.kind) {
                            ShapeKind2D.LINE -> {
                                val p1 = rotPt(sh.x, sh.y)
                                val p2 = rotPt(sh.x + sh.width, sh.y + sh.height)
                                sh.copy(x = p1.x, y = p1.y, width = p2.x - p1.x, height = p2.y - p1.y)
                            }
                            ShapeKind2D.ARROW, ShapeKind2D.TRIANGLE -> {
                                val c = rotPt(sh.x + sh.width * 0.5f, sh.y + sh.height * 0.5f)
                                sh.copy(
                                    x = c.x - sh.width * 0.5f,
                                    y = c.y - sh.height * 0.5f,
                                    rotationDeg = normalizeDeg(sh.rotationDeg + deltaDeg),
                                    gradientAngleDeg = normalizeDeg(sh.gradientAngleDeg + deltaDeg)
                                )
                            }
                            else -> {
                                val c = rotPt(sh.x + sh.width * 0.5f, sh.y + sh.height * 0.5f)
                                val axisAligned = abs(sh.rotationDeg % 180f) < 0.05f
                                if (axisAligned) {
                                    sh.copy(
                                        x = c.x - sh.height * 0.5f,
                                        y = c.y - sh.width * 0.5f,
                                        width = sh.height,
                                        height = sh.width,
                                        gradientAngleDeg = normalizeDeg(sh.gradientAngleDeg + deltaDeg)
                                    )
                                } else {
                                    sh.copy(
                                        x = c.x - sh.width * 0.5f,
                                        y = c.y - sh.height * 0.5f,
                                        rotationDeg = normalizeDeg(sh.rotationDeg + deltaDeg),
                                        gradientAngleDeg = normalizeDeg(sh.gradientAngleDeg + deltaDeg)
                                    )
                                }
                            }
                        }
                    },
                    texts = layer.texts.map { tx ->
                        val p = rotPt(tx.x, tx.y)
                        tx.copy(x = p.x, y = p.y, rotationDeg = normalizeDeg(tx.rotationDeg + deltaDeg))
                    },
                    paths = layer.paths.map { bp ->
                        bp.copy(nodes = bp.nodes.map { rotPt(it.x, it.y) })
                    },
                    images = layer.images.map { im ->
                        val c = rotPt(im.x + im.width * 0.5f, im.y + im.height * 0.5f)
                        val axisAligned = abs(im.rotationDeg % 180f) < 0.05f
                        if (axisAligned) {
                            im.copy(
                                x = c.x - im.height * 0.5f,
                                y = c.y - im.width * 0.5f,
                                width = im.height,
                                height = im.width
                            )
                        } else {
                            im.copy(
                                x = c.x - im.width * 0.5f,
                                y = c.y - im.height * 0.5f,
                                rotationDeg = normalizeDeg(im.rotationDeg + deltaDeg)
                            )
                        }
                    }
                )
            })
        }
        return withUpdatedCanvasDims(doc, newW, newH, updatedFrames)
    }

    private fun flipShape(sh: ShapeElement2D, w: Float, h: Float, horizontal: Boolean): ShapeElement2D {
        if (sh.kind == ShapeKind2D.LINE) {
            val x1 = sh.x
            val y1 = sh.y
            val x2 = sh.x + sh.width
            val y2 = sh.y + sh.height
            return if (horizontal) {
                val nx1 = w - x1
                val nx2 = w - x2
                sh.copy(x = nx1, width = nx2 - nx1)
            } else {
                val ny1 = h - y1
                val ny2 = h - y2
                sh.copy(y = ny1, height = ny2 - ny1)
            }
        }
        val boxX = min(sh.x, sh.x + sh.width)
        val boxY = min(sh.y, sh.y + sh.height)
        val bw = abs(sh.width)
        val bh = abs(sh.height)
        val newX = if (horizontal) w - (boxX + bw) else boxX
        val newY = if (horizontal) boxY else h - (boxY + bh)
        val newGradAngle = if (horizontal) normalizeDeg(180f - sh.gradientAngleDeg) else normalizeDeg(-sh.gradientAngleDeg)
        val newRot = when {
            horizontal && sh.kind == ShapeKind2D.ARROW -> normalizeDeg(180f - sh.rotationDeg)
            !horizontal && sh.kind == ShapeKind2D.TRIANGLE -> normalizeDeg(180f - sh.rotationDeg)
            else -> normalizeDeg(-sh.rotationDeg)
        }
        return sh.copy(
            x = newX,
            y = newY,
            width = bw,
            height = bh,
            rotationDeg = newRot,
            gradientAngleDeg = newGradAngle
        )
    }

    private fun withUpdatedCanvasDims(
        doc: ProjectDocument,
        newW: Int,
        newH: Int,
        frames: List<Frame2D>
    ): ProjectDocument {
        val orientation = when {
            newW > newH -> CanvasOrientation.LANDSCAPE
            newH > newW -> CanvasOrientation.PORTRAIT
            else -> CanvasOrientation.SQUARE
        }
        return doc.copy(
            metadata = doc.metadata.copy(summaryDims = "${newW}×${newH}"),
            canvas2D = doc.canvas2D.copy(
                widthPx = newW,
                heightPx = newH,
                orientation = orientation
            ),
            state2D = doc.state2D.copy(frames = frames)
        )
    }

    fun shapeBounds(sh: ShapeElement2D): Rect2D {
        val x = min(sh.x, sh.x + sh.width)
        val y = min(sh.y, sh.y + sh.height)
        val w = abs(sh.width).coerceAtLeast(8f)
        val h = abs(sh.height).coerceAtLeast(8f)
        return Rect2D(x, y, w, h)
    }

    fun imageBounds(im: RasterImageElement2D): Rect2D = Rect2D(im.x, im.y, im.width, im.height)

    fun textBounds(tx: TextElement2D): Rect2D {
        val lines = tx.text.split('\n')
        val maxChars = (lines.maxOfOrNull { it.length } ?: 1).coerceAtLeast(1)
        val estW = maxChars * tx.fontSizeSp * 0.6f + 16f
        val estH = lines.size * tx.fontSizeSp * tx.lineSpacing.coerceAtLeast(1f) + 12f
        val left = when (tx.align) {
            TextAlign2D.LEFT -> tx.x - 4f
            TextAlign2D.CENTER -> tx.x - estW * 0.5f
            TextAlign2D.RIGHT -> tx.x - estW + 4f
        }
        return Rect2D(left, tx.y - 4f, estW, estH)
    }

    fun pathBounds(bp: BezierPath2D): Rect2D? {
        if (bp.nodes.isEmpty()) return null
        val minX = bp.nodes.minOf { it.x }
        val maxX = bp.nodes.maxOf { it.x }
        val minY = bp.nodes.minOf { it.y }
        val maxY = bp.nodes.maxOf { it.y }
        return Rect2D(minX, minY, (maxX - minX).coerceAtLeast(12f), (maxY - minY).coerceAtLeast(12f))
    }

    fun rectsIntersect(a: Rect2D, b: Rect2D): Boolean {
        return a.x <= b.right && a.right >= b.x && a.y <= b.bottom && a.bottom >= b.y
    }

    fun pointInPolygon(pt: Point2D, poly: List<Point2D>): Boolean {
        if (poly.size < 3) return false
        var inside = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val xi = poly[i].x
            val yi = poly[i].y
            val xj = poly[j].x
            val yj = poly[j].y
            val intersect = ((yi > pt.y) != (yj > pt.y)) &&
                (pt.x < (xj - xi) * (pt.y - yi) / ((yj - yi).let { if (abs(it) < 1e-6f) 1e-6f else it }) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    private fun rectTouchesPolygon(rect: Rect2D, poly: List<Point2D>): Boolean {
        if (poly.size < 3) return false
        val cx = rect.x + rect.width * 0.5f
        val cy = rect.y + rect.height * 0.5f
        val samplePts = listOf(
            Point2D(cx, cy),
            Point2D(rect.x, rect.y),
            Point2D(rect.right, rect.y),
            Point2D(rect.x, rect.bottom),
            Point2D(rect.right, rect.bottom)
        )
        if (samplePts.any { pointInPolygon(it, poly) }) return true
        return poly.any { p -> p.x in rect.x..rect.right && p.y in rect.y..rect.bottom }
    }

    fun selectElementsInRect(frame: Frame2D, rect: Rect2D): List<String> {
        val ids = LinkedHashSet<String>()
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            layer.texts.forEach { if (rectsIntersect(textBounds(it), rect)) ids += it.id }
            layer.shapes.forEach { if (rectsIntersect(shapeBounds(it), rect)) ids += it.id }
            layer.paths.forEach { bp -> pathBounds(bp)?.let { if (rectsIntersect(it, rect)) ids += bp.id } }
            layer.images.forEach { if (rectsIntersect(imageBounds(it), rect)) ids += it.id }
        }
        return ids.toList()
    }

    fun selectElementsInPolygon(frame: Frame2D, poly: List<Point2D>): List<String> {
        if (poly.size < 3) return emptyList()
        val ids = LinkedHashSet<String>()
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            layer.texts.forEach { if (rectTouchesPolygon(textBounds(it), poly)) ids += it.id }
            layer.shapes.forEach { if (rectTouchesPolygon(shapeBounds(it), poly)) ids += it.id }
            layer.paths.forEach { bp ->
                if (bp.nodes.any { pointInPolygon(it, poly) } || pathBounds(bp)?.let { rectTouchesPolygon(it, poly) } == true) {
                    ids += bp.id
                }
            }
            layer.images.forEach { if (rectTouchesPolygon(imageBounds(it), poly)) ids += it.id }
        }
        return ids.toList()
    }

    fun findTopmostHitElement(frame: Frame2D, x: Float, y: Float): Pair<String, String>? {
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            layer.texts.asReversed().firstOrNull { tx ->
                val b = textBounds(tx)
                x in b.x..b.right && y in b.y..b.bottom
            }?.let { return layer.id to it.id }

            layer.shapes.asReversed().firstOrNull { sh ->
                val b = shapeBounds(sh)
                x in b.x..b.right && y in b.y..b.bottom
            }?.let { return layer.id to it.id }

            layer.paths.asReversed().firstOrNull { bp ->
                val b = pathBounds(bp) ?: return@firstOrNull false
                x in (b.x - 10f)..(b.right + 10f) && y in (b.y - 10f)..(b.bottom + 10f)
            }?.let { return layer.id to it.id }

            layer.images.asReversed().firstOrNull { im ->
                x in im.x..(im.x + im.width) && y in im.y..(im.y + im.height)
            }?.let { return layer.id to it.id }
        }
        return null
    }

    data class BezierNodeHit(val layerId: String, val pathId: String, val nodeIndex: Int)

    fun findNearestBezierNode(frame: Frame2D, x: Float, y: Float, maxDistPx: Float = 36f): BezierNodeHit? {
        var best: BezierNodeHit? = null
        var bestDistSq = maxDistPx * maxDistPx
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            for (bp in layer.paths.asReversed()) {
                bp.nodes.forEachIndexed { idx, n ->
                    val dx = n.x - x
                    val dy = n.y - y
                    val d2 = dx * dx + dy * dy
                    if (d2 <= bestDistSq) {
                        bestDistSq = d2
                        best = BezierNodeHit(layer.id, bp.id, idx)
                    }
                }
            }
        }
        return best
    }

    private fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
    }
}
