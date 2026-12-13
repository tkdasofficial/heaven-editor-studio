package com.heaven.editor.studio.android.data.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.ExportOptions2D
import com.heaven.editor.studio.android.io.UniversalRasterImage
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class MagicWandResult2D(
    val sampledArgb: Long,
    val boundsCanvas: Rect2D,
    val matchedPixelCount: Int
)

/**
 * Authoritative 2D Android Canvas composition renderer providing export parity for
 * PNG/JPG/WebP/BMP/TIFF/HDR/EXR/ICO/PSD/GIF as well as exact Eyedropper & Magic Wand sampling.
 */
object Canvas2DCompositionRenderer {

    private class SampleCacheEntry(
        val frameRef: Frame2D?,
        val bgMode: CanvasBackgroundMode,
        val cw: Int,
        val ch: Int,
        val bw: Int,
        val bh: Int,
        val filesDirPath: String?,
        val pixels: IntArray
    )

    private data class ImageCacheKey(
        val path: String,
        val lastModified: Long,
        val length: Long
    )

    private val sampleCacheLock = Any()
    @Volatile
    private var lastSampleEntry: SampleCacheEntry? = null
    private const val MAX_DECODED_IMAGE_CACHE = 16
    private val maxCacheBytes: Long
        get() = (Runtime.getRuntime().maxMemory() / 10L).coerceIn(12L * 1024L * 1024L, 64L * 1024L * 1024L)
    private var decodedCacheBytes: Long = 0L
    private val decodedImageCache = object : LinkedHashMap<ImageCacheKey, Bitmap>(MAX_DECODED_IMAGE_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ImageCacheKey, Bitmap>?): Boolean {
            val shouldEvict = size > MAX_DECODED_IMAGE_CACHE || decodedCacheBytes > maxCacheBytes
            if (shouldEvict && eldest != null) {
                decodedCacheBytes = (decodedCacheBytes - eldest.value.allocationByteCount.toLong()).coerceAtLeast(0L)
            }
            return shouldEvict
        }
    }

    @JvmStatic
    fun trimMemory(aggressive: Boolean = false) {
        synchronized(sampleCacheLock) {
            lastSampleEntry = null
        }
        synchronized(decodedImageCache) {
            if (aggressive) {
                decodedImageCache.clear()
                decodedCacheBytes = 0L
            } else {
                val targetBytes = maxCacheBytes / 2L
                val it = decodedImageCache.entries.iterator()
                while (decodedCacheBytes > targetBytes && it.hasNext()) {
                    val entry = it.next()
                    decodedCacheBytes = (decodedCacheBytes - entry.value.allocationByteCount.toLong()).coerceAtLeast(0L)
                    it.remove()
                }
            }
        }
    }

    private fun decodeSampledBitmap(path: String, maxDimPx: Int = 1536): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(path, boundsOpts) }.onFailure { return null }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while ((rawW / sampleSize) > maxDimPx || (rawH / sampleSize) > maxDimPx) {
            sampleSize *= 2
        }

        fun tryDecode(sample: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeFile(path, opts)
        }

        return try {
            tryDecode(sampleSize)
        } catch (_: OutOfMemoryError) {
            trimMemory(aggressive = true)
            try {
                tryDecode(sampleSize * 2)
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }

    fun renderToUniversalImage(
        doc: ProjectDocument,
        options: ExportOptions2D = ExportOptions2D(),
        filesDir: File? = null,
        imageLoader: ((String) -> Bitmap?)? = null,
        folderStorageManager: ProjectFolderStorageManager? = null
    ): UniversalRasterImage {
        val w = doc.canvas2D.widthPx.coerceIn(16, 4096)
        val h = doc.canvas2D.heightPx.coerceIn(16, 4096)
        val bmp = renderToBitmap(doc, options, filesDir, imageLoader, folderStorageManager = folderStorageManager)
        return try {
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            UniversalRasterImage(w, h, px, hasAlpha = options.transparentBackground)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    fun renderToBitmap(
        doc: ProjectDocument,
        options: ExportOptions2D = ExportOptions2D(),
        filesDir: File? = null,
        imageLoader: ((String) -> Bitmap?)? = null,
        targetWidthPx: Int = doc.canvas2D.widthPx.coerceIn(16, 4096),
        targetHeightPx: Int = doc.canvas2D.heightPx.coerceIn(16, 4096),
        folderStorageManager: ProjectFolderStorageManager? = null
    ): Bitmap {
        val canvasW = doc.canvas2D.widthPx.coerceIn(16, 4096)
        val canvasH = doc.canvas2D.heightPx.coerceIn(16, 4096)
        val outW = targetWidthPx.coerceIn(16, 4096)
        val outH = targetHeightPx.coerceIn(16, 4096)
        val sx = outW.toFloat() / canvasW.toFloat()
        val sy = outH.toFloat() / canvasH.toFloat()

        val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val mainCanvas = Canvas(outBmp)
        if (!options.transparentBackground) {
            mainCanvas.drawColor(options.backgroundArgb.toInt())
        } else if (doc.canvas2D.backgroundMode == CanvasBackgroundMode.SOLID_WHITE) {
            mainCanvas.drawColor(Color.WHITE)
        } else if (doc.canvas2D.backgroundMode == CanvasBackgroundMode.SOLID_DARK) {
            mainCanvas.drawColor(0xFF1A1A1E.toInt())
        }

        val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex)
            ?: doc.state2D.frames.firstOrNull()
        val orderedLayers = frame?.layers.orEmpty().asReversed().filter {
            !options.activeLayerOnly || it.id == doc.state2D.activeLayerId
        }

        val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val clipXferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = DST_IN_XFERMODE
        }
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val scratchPath = Path()
        val scratchRectF = RectF()
        val passBitmapCache = if (imageLoader == null) HashMap<String, Bitmap?>() else null

        var activeClipBaseBmp: Bitmap? = null
        try {
            for (idx in orderedLayers.indices) {
                val layer = orderedLayers[idx]
                if (!layer.isVisible) continue

                if (!layer.isClippingMask) {
                    activeClipBaseBmp?.let { if (!it.isRecycled) it.recycle() }
                    activeClipBaseBmp = null
                }

                // Check if a following visible layer clips against this base layer
                var nextVisibleIsClipMask = false
                if (!layer.isClippingMask) {
                    for (j in (idx + 1) until orderedLayers.size) {
                        val nextL = orderedLayers[j]
                        if (nextL.isVisible) {
                            nextVisibleIsClipMask = nextL.isClippingMask
                            break
                        }
                    }
                }

                // Direct draw fast path: NORMAL blend, full opacity, no clipping mask chain, and no eraser strokes
                val canDrawDirectly = !layer.isClippingMask &&
                    !nextVisibleIsClipMask &&
                    layer.blendMode == BlendMode2D.NORMAL &&
                    layer.opacity >= 0.999f &&
                    !layer.strokes.any { it.isEraser }

                if (canDrawDirectly) {
                    mainCanvas.save()
                    mainCanvas.scale(sx, sy)
                    drawLayerContents(
                        canvas = mainCanvas,
                        layer = layer,
                        filesDir = filesDir,
                        imageLoader = imageLoader,
                        paint = drawPaint,
                        scratchPath = scratchPath,
                        scratchRectF = scratchRectF,
                        passBitmapCache = passBitmapCache,
                        folderStorageManager = folderStorageManager
                    )
                    mainCanvas.restore()
                    continue
                }

                val layerBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                try {
                    val layerCanvas = Canvas(layerBmp)
                    layerCanvas.save()
                    layerCanvas.scale(sx, sy)
                    drawLayerContents(
                        canvas = layerCanvas,
                        layer = layer,
                        filesDir = filesDir,
                        imageLoader = imageLoader,
                        paint = drawPaint,
                        scratchPath = scratchPath,
                        scratchRectF = scratchRectF,
                        passBitmapCache = passBitmapCache,
                        folderStorageManager = folderStorageManager
                    )
                    layerCanvas.restore()

                    if (layer.isClippingMask && activeClipBaseBmp != null) {
                        layerCanvas.drawBitmap(activeClipBaseBmp, 0f, 0f, clipXferPaint)
                    } else if (!layer.isClippingMask && nextVisibleIsClipMask) {
                        activeClipBaseBmp = layerBmp
                    }

                    compositePaint.reset()
                    compositePaint.isAntiAlias = true
                    compositePaint.isFilterBitmap = true
                    compositePaint.alpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
                    compositePaint.xfermode = toPorterDuffXfermode(layer.blendMode)
                    mainCanvas.drawBitmap(layerBmp, 0f, 0f, compositePaint)
                } finally {
                    if (activeClipBaseBmp !== layerBmp && !layerBmp.isRecycled) {
                        layerBmp.recycle()
                    }
                }
            }
        } finally {
            activeClipBaseBmp?.let { if (!it.isRecycled) it.recycle() }
        }
        return outBmp
    }

    fun sampleColorAt(
        doc: ProjectDocument,
        canvasX: Float,
        canvasY: Float,
        filesDir: File? = null
    ): Long {
        val cw = doc.canvas2D.widthPx.coerceIn(16, 4096)
        val ch = doc.canvas2D.heightPx.coerceIn(16, 4096)
        val scale = (512f / max(cw, ch).toFloat()).coerceAtMost(1f)
        val bw = (cw * scale).roundToInt().coerceIn(16, 512)
        val bh = (ch * scale).roundToInt().coerceIn(16, 512)
        val curFrame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex)
            ?: doc.state2D.frames.firstOrNull()
        val filesPath = filesDir?.absolutePath

        val bgMode = doc.canvas2D.backgroundMode
        var cached = lastSampleEntry
        val pixels = if (cached != null &&
            (cached.frameRef === curFrame || cached.frameRef == curFrame) &&
            cached.bgMode == bgMode &&
            cached.cw == cw && cached.ch == ch && cached.bw == bw && cached.bh == bh &&
            cached.filesDirPath == filesPath
        ) {
            cached.pixels
        } else {
            val renderedPixels = synchronized(sampleCacheLock) {
                val recheck = lastSampleEntry
                if (recheck != null &&
                    (recheck.frameRef === curFrame || recheck.frameRef == curFrame) &&
                    recheck.bgMode == bgMode &&
                    recheck.cw == cw && recheck.ch == ch && recheck.bw == bw && recheck.bh == bh &&
                    recheck.filesDirPath == filesPath
                ) {
                    recheck.pixels
                } else {
                    val bmp = renderToBitmap(
                        doc = doc,
                        options = ExportOptions2D(transparentBackground = true),
                        filesDir = filesDir,
                        targetWidthPx = bw,
                        targetHeightPx = bh
                    )
                    val arr = IntArray(bw * bh)
                    try {
                        bmp.getPixels(arr, 0, bw, 0, 0, bw, bh)
                    } finally {
                        if (!bmp.isRecycled) bmp.recycle()
                    }
                    lastSampleEntry = SampleCacheEntry(
                        frameRef = curFrame,
                        bgMode = bgMode,
                        cw = cw,
                        ch = ch,
                        bw = bw,
                        bh = bh,
                        filesDirPath = filesPath,
                        pixels = arr
                    )
                    arr
                }
            }
            renderedPixels
        }

        val px = ((canvasX / cw) * bw).roundToInt().coerceIn(0, bw - 1)
        val py = ((canvasY / ch) * bh).roundToInt().coerceIn(0, bh - 1)
        val argb = pixels[py * bw + px]
        return if ((argb ushr 24) and 0xFF == 0) {
            when (doc.canvas2D.backgroundMode) {
                CanvasBackgroundMode.SOLID_WHITE -> 0xFFFFFFFFL
                CanvasBackgroundMode.SOLID_DARK -> 0xFF1A1A1EL
                else -> 0x00000000L
            }
        } else {
            argb.toLong() and 0xFFFFFFFFL
        }
    }

    fun magicWandRegion(
        doc: ProjectDocument,
        canvasX: Float,
        canvasY: Float,
        tolerance: Float = 32f,
        filesDir: File? = null
    ): MagicWandResult2D {
        val cw = doc.canvas2D.widthPx.coerceIn(16, 4096)
        val ch = doc.canvas2D.heightPx.coerceIn(16, 4096)
        val scale = (256f / max(cw, ch).toFloat()).coerceAtMost(1f)
        val bw = (cw * scale).roundToInt().coerceIn(16, 256)
        val bh = (ch * scale).roundToInt().coerceIn(16, 256)
        val bmp = renderToBitmap(
            doc = doc,
            options = ExportOptions2D(transparentBackground = true),
            filesDir = filesDir,
            targetWidthPx = bw,
            targetHeightPx = bh
        )
        return try {
            val pixels = IntArray(bw * bh)
            bmp.getPixels(pixels, 0, bw, 0, 0, bw, bh)
            val sx = ((canvasX / cw) * bw).roundToInt().coerceIn(0, bw - 1)
            val sy = ((canvasY / ch) * bh).roundToInt().coerceIn(0, bh - 1)
            val seed = pixels[sy * bw + sx]
            val seedA = (seed ushr 24) and 0xFF
            val seedR = (seed ushr 16) and 0xFF
            val seedG = (seed ushr 8) and 0xFF
            val seedB = seed and 0xFF
            val tol = tolerance.coerceIn(0f, 255f)

            val visited = BooleanArray(bw * bh)
            val queue = IntArray(bw * bh)
            var head = 0
            var tail = 0
            val startIdx = sy * bw + sx
            visited[startIdx] = true
            queue[tail++] = startIdx

            var minX = sx
            var maxX = sx
            var minY = sy
            var maxY = sy

            while (head < tail) {
                val cur = queue[head++]
                val x = cur % bw
                val y = cur / bw
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                fun tryPush(nx: Int, ny: Int) {
                    if (nx !in 0 until bw || ny !in 0 until bh) return
                    val ni = ny * bw + nx
                    if (visited[ni]) return
                    val c = pixels[ni]
                    val da = abs(((c ushr 24) and 0xFF) - seedA)
                    val dr = abs(((c ushr 16) and 0xFF) - seedR)
                    val dg = abs(((c ushr 8) and 0xFF) - seedG)
                    val db = abs((c and 0xFF) - seedB)
                    if (maxOf(da, dr, dg, db) <= tol) {
                        visited[ni] = true
                        queue[tail++] = ni
                    }
                }
                tryPush(x - 1, y)
                tryPush(x + 1, y)
                tryPush(x, y - 1)
                tryPush(x, y + 1)
            }

            val invScale = 1f / scale
            val rx = (minX * invScale).coerceIn(0f, cw.toFloat())
            val ry = (minY * invScale).coerceIn(0f, ch.toFloat())
            val rw = ((maxX - minX + 1) * invScale).coerceAtLeast(16f).coerceAtMost(cw - rx)
            val rh = ((maxY - minY + 1) * invScale).coerceAtLeast(16f).coerceAtMost(ch - ry)
            MagicWandResult2D(
                sampledArgb = seed.toLong() and 0xFFFFFFFFL,
                boundsCanvas = Rect2D(rx, ry, rw, rh),
                matchedPixelCount = tail
            )
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun drawLayerContents(
        canvas: Canvas,
        layer: Layer2D,
        filesDir: File?,
        imageLoader: ((String) -> Bitmap?)?,
        paint: Paint,
        scratchPath: Path,
        scratchRectF: RectF,
        passBitmapCache: MutableMap<String, Bitmap?>?,
        folderStorageManager: ProjectFolderStorageManager? = null
    ) {
        // 1. Raster Images
        for (ii in layer.images.indices) {
            val imgElem = layer.images[ii]
            val assetBmp = imageLoader?.invoke(imgElem.filePath) ?: run {
                val f = if (filesDir != null) File(filesDir, imgElem.filePath) else null
                if (f != null && !f.exists()) {
                    folderStorageManager?.materializeRelativeAssetToCacheIfMissing(imgElem.filePath, f)
                }
                if (f != null && f.exists()) {
                    val key = f.absolutePath
                    val localHit = passBitmapCache?.get(key)
                    if (localHit != null && !localHit.isRecycled) {
                        localHit
                    } else {
                        val cacheKey = ImageCacheKey(key, f.lastModified(), f.length())
                        val cached = synchronized(decodedImageCache) {
                            decodedImageCache[cacheKey]?.takeIf { !it.isRecycled }
                        } ?: decodeSampledBitmap(key)?.also { decoded ->
                            synchronized(decodedImageCache) {
                                val prev = decodedImageCache.remove(cacheKey)
                                if (prev != null) {
                                    decodedCacheBytes = (decodedCacheBytes - prev.allocationByteCount.toLong()).coerceAtLeast(0L)
                                }
                                decodedImageCache[cacheKey] = decoded
                                decodedCacheBytes += decoded.allocationByteCount.toLong()
                            }
                        }
                        if (passBitmapCache != null && cached != null) {
                            passBitmapCache[key] = cached
                        }
                        cached
                    }
                } else null
            }
            if (assetBmp != null && !assetBmp.isRecycled) {
                paint.reset()
                paint.isAntiAlias = true
                paint.isFilterBitmap = true
                paint.alpha = (imgElem.opacity * 255f).roundToInt().coerceIn(0, 255)
                scratchRectF.set(imgElem.x, imgElem.y, imgElem.x + imgElem.width, imgElem.y + imgElem.height)
                canvas.save()
                if (imgElem.rotationDeg != 0f) {
                    canvas.rotate(imgElem.rotationDeg, scratchRectF.centerX(), scratchRectF.centerY())
                }
                canvas.drawBitmap(assetBmp, null, scratchRectF, paint)
                canvas.restore()
            }
        }

        // 2. Shapes
        for (si in layer.shapes.indices) {
            drawShape(canvas, layer.shapes[si], paint, scratchPath, scratchRectF)
        }

        // 3. Bezier / Vector Paths
        for (bi in layer.paths.indices) {
            val bp = layer.paths[bi]
            if (bp.nodes.isNotEmpty()) {
                buildBezierNativePath(bp, scratchPath)
                bp.fillArgb?.let { f ->
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.FILL
                    paint.color = f.toInt()
                    canvas.drawPath(scratchPath, paint)
                }
                if (bp.strokeWidth > 0f && bp.strokeArgb != 0L) {
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.strokeWidth = bp.strokeWidth
                    paint.color = bp.strokeArgb.toInt()
                    canvas.drawPath(scratchPath, paint)
                }
            }
        }

        // 4. Strokes (including Eraser with CLEAR within isolated layer bitmap)
        for (sti in layer.strokes.indices) {
            val st = layer.strokes[sti]
            if (st.points.size < 2) continue
            scratchPath.rewind()
            scratchPath.moveTo(st.points[0].x, st.points[0].y)
            for (i in 1 until st.points.size) {
                val p = st.points[i]
                scratchPath.lineTo(p.x, p.y)
            }
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = st.width
            if (st.isEraser) {
                paint.color = Color.TRANSPARENT
                paint.xfermode = CLEAR_XFERMODE
            } else {
                paint.color = modulateArgb(st.colorArgb, st.opacity)
            }
            canvas.drawPath(scratchPath, paint)
        }

        // 5. Texts (multi-line, bold, align, lineSpacing, rotation)
        for (ti in layer.texts.indices) {
            val tx = layer.texts[ti]
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = tx.colorArgb.toInt()
            paint.textSize = tx.fontSizeSp
            paint.typeface = if (tx.bold) BOLD_TYPEFACE else NORMAL_TYPEFACE
            paint.textAlign = when (tx.align) {
                TextAlign2D.LEFT -> Paint.Align.LEFT
                TextAlign2D.CENTER -> Paint.Align.CENTER
                TextAlign2D.RIGHT -> Paint.Align.RIGHT
            }
            val lineHeight = tx.fontSizeSp * tx.lineSpacing.coerceIn(0.6f, 3f)
            canvas.save()
            if (tx.rotationDeg != 0f) {
                canvas.rotate(tx.rotationDeg, tx.x, tx.y)
            }
            val baseOffset = tx.fontSizeSp * 0.85f
            if ('\n' in tx.text) {
                val lines = tx.text.split('\n')
                for (idx in lines.indices) {
                    canvas.drawText(lines[idx], tx.x, tx.y + baseOffset + idx * lineHeight, paint)
                }
            } else {
                canvas.drawText(tx.text, tx.x, tx.y + baseOffset, paint)
            }
            canvas.restore()
        }
    }

    private fun drawShape(
        canvas: Canvas,
        sh: ShapeElement2D,
        paint: Paint,
        scratchPath: Path,
        scratchRectF: RectF
    ) {
        val left = min(sh.x, sh.x + sh.width)
        val top = min(sh.y, sh.y + sh.height)
        val w = abs(sh.width).coerceAtLeast(1f)
        val h = abs(sh.height).coerceAtLeast(1f)
        val cx = left + w * 0.5f
        val cy = top + h * 0.5f

        canvas.save()
        if (sh.rotationDeg != 0f && sh.kind != ShapeKind2D.LINE) {
            canvas.rotate(sh.rotationDeg, cx, cy)
        }

        when (sh.kind) {
            ShapeKind2D.LINE -> {
                val col = if (sh.strokeArgb != 0L && sh.strokeWidth > 0f) sh.strokeArgb else sh.fillArgb
                if (col != 0L) {
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeWidth = sh.strokeWidth.coerceAtLeast(3f)
                    paint.color = modulateArgb(col, sh.opacity)
                    canvas.drawLine(sh.x, sh.y, sh.x + sh.width, sh.y + sh.height, paint)
                }
            }
            ShapeKind2D.ARROW -> {
                val col = if (sh.fillArgb != 0L) sh.fillArgb else sh.strokeArgb
                if (col != 0L) {
                    val midY = top + h * 0.5f
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeWidth = sh.strokeWidth.coerceAtLeast(4f)
                    paint.color = modulateArgb(col, sh.opacity)
                    canvas.drawLine(left, midY, left + w * 0.82f, midY, paint)

                    scratchPath.rewind()
                    scratchPath.moveTo(left + w, midY)
                    scratchPath.lineTo(left + w * 0.72f, top)
                    scratchPath.lineTo(left + w * 0.72f, top + h)
                    scratchPath.close()
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.FILL
                    paint.color = modulateArgb(col, sh.opacity)
                    canvas.drawPath(scratchPath, paint)
                }
            }
            else -> {
                buildClosedShapePath(sh.kind, left, top, w, h, sh.cornerRadius, sh.sides, sh.innerRadiusRatio, scratchPath, scratchRectF)
                val shouldFill = sh.useGradient || sh.fillArgb != 0L
                if (shouldFill) {
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.FILL
                    if (sh.useGradient) {
                        val rawStops = sh.effectiveGradientStops()
                        val stops = IntArray(rawStops.size) { i -> modulateArgb(rawStops[i], sh.opacity) }
                        paint.shader = if (sh.gradientType == GradientType2D.RADIAL) {
                            RadialGradient(
                                cx,
                                cy,
                                (max(w, h) * 0.5f).coerceAtLeast(1f),
                                stops,
                                null,
                                Shader.TileMode.CLAMP
                            )
                        } else {
                            val rad = Math.toRadians(sh.gradientAngleDeg.toDouble())
                            val dx = (cos(rad) * w * 0.5).toFloat()
                            val dy = (sin(rad) * h * 0.5).toFloat()
                            LinearGradient(
                                cx - dx, cy - dy, cx + dx, cy + dy,
                                stops, null, Shader.TileMode.CLAMP
                            )
                        }
                    } else {
                        paint.color = modulateArgb(sh.fillArgb, sh.opacity)
                    }
                    canvas.drawPath(scratchPath, paint)
                }
                if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) {
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.style = Paint.Style.STROKE
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.strokeWidth = sh.strokeWidth
                    paint.color = modulateArgb(sh.strokeArgb, sh.opacity)
                    canvas.drawPath(scratchPath, paint)
                }
            }
        }
        canvas.restore()
    }

    private fun buildClosedShapePath(
        kind: ShapeKind2D,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        cornerRadius: Float,
        sides: Int,
        innerRatio: Float,
        path: Path,
        rect: RectF
    ) {
        path.rewind()
        when (kind) {
            ShapeKind2D.RECTANGLE -> {
                rect.set(left, top, left + w, top + h)
                path.addRoundRect(rect, cornerRadius.coerceAtLeast(0f), cornerRadius.coerceAtLeast(0f), Path.Direction.CW)
            }
            ShapeKind2D.ELLIPSE -> {
                rect.set(left, top, left + w, top + h)
                path.addOval(rect, Path.Direction.CW)
            }
            ShapeKind2D.TRIANGLE -> {
                path.moveTo(left + w * 0.5f, top)
                path.lineTo(left + w, top + h)
                path.lineTo(left, top + h)
                path.close()
            }
            ShapeKind2D.POLYGON -> {
                val cx = left + w * 0.5f
                val cy = top + h * 0.5f
                val rx = w * 0.5f
                val ry = h * 0.5f
                val n = sides.coerceIn(3, 12)
                for (i in 0 until n) {
                    val ang = (2.0 * Math.PI * i / n - Math.PI / 2.0)
                    val px = cx + (rx * cos(ang)).toFloat()
                    val py = cy + (ry * sin(ang)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            ShapeKind2D.STAR -> {
                val cx = left + w * 0.5f
                val cy = top + h * 0.5f
                val rx = w * 0.5f
                val ry = h * 0.5f
                val points = sides.coerceIn(3, 12)
                val inner = innerRatio.coerceIn(0.15f, 0.85f)
                val total = points * 2
                for (i in 0 until total) {
                    val rScale = if (i % 2 == 0) 1f else inner
                    val ang = (2.0 * Math.PI * i / total - Math.PI / 2.0)
                    val px = cx + (rx * rScale * cos(ang)).toFloat()
                    val py = cy + (ry * rScale * sin(ang)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            ShapeKind2D.LINE, ShapeKind2D.ARROW -> Unit
        }
    }

    private fun buildBezierNativePath(bp: BezierPath2D, path: Path) {
        path.rewind()
        val nodes = bp.nodes
        if (nodes.isEmpty()) return
        path.moveTo(nodes[0].x, nodes[0].y)
        if (bp.nodeType == BezierNodeType.SMOOTH && nodes.size >= 3) {
            for (i in 1 until nodes.size - 1) {
                val c = nodes[i]
                val next = nodes[i + 1]
                val midX = (c.x + next.x) * 0.5f
                val midY = (c.y + next.y) * 0.5f
                path.quadTo(c.x, c.y, midX, midY)
            }
            val last = nodes.last()
            path.lineTo(last.x, last.y)
        } else {
            for (i in 1 until nodes.size) {
                path.lineTo(nodes[i].x, nodes[i].y)
            }
        }
        if (bp.closed && nodes.size >= 3) path.close()
    }

    private fun modulateArgb(argb: Long, factorAlpha: Float): Int {
        val base = argb.toInt()
        val origA = (base ushr 24) and 0xFF
        val outA = (origA * factorAlpha.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (base and 0x00FFFFFF)
    }

    private val CLEAR_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val DST_IN_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    private val MULTIPLY_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    private val SCREEN_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val OVERLAY_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
    private val DARKEN_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.DARKEN)
    private val LIGHTEN_XFERMODE = PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
    private val NORMAL_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    private val BOLD_TYPEFACE = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private fun toPorterDuffXfermode(mode: BlendMode2D): PorterDuffXfermode? = when (mode) {
        BlendMode2D.NORMAL -> null
        BlendMode2D.MULTIPLY -> MULTIPLY_XFERMODE
        BlendMode2D.SCREEN -> SCREEN_XFERMODE
        BlendMode2D.OVERLAY -> OVERLAY_XFERMODE
        BlendMode2D.DARKEN -> DARKEN_XFERMODE
        BlendMode2D.LIGHTEN -> LIGHTEN_XFERMODE
    }
}
