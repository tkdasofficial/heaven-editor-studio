package com.heaven.editor.studio.android.engine3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.*

/**
 * 100% Offline Computer Vision & Multi-View 3D Geometry Reconstruction Engine.
 *
 * Pure Kotlin image processing, foreground segmentation, orientation normalization,
 * multi-view visual-hull / relief volume solving, Dual Surface Nets iso-surface extraction,
 * Taubin smoothing, and 3D half-space geometric symmetry with centerline seam welding.
 *
 * Zero network calls, zero external AI APIs, bounded memory footprint.
 */
object OfflineReconstructionEngine {

    data class ProcessedReferenceView(
        val slotId: String,
        val role: ReferenceViewRole,
        val width: Int,
        val height: Int,
        val argbPixels: IntArray,
        val foregroundMask: BooleanArray,
        val lumaRelief: FloatArray,
        val distanceField: FloatArray,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val foregroundRatio: Float,
        val appliedRotationDeg: Int,
        val appliedFlipH: Boolean,
        val azimuthDeg: Float,
        val elevationDeg: Float,
        val averageColorArgb: Long,
        val autoNote: String
    ) {
        val bboxWidth: Int get() = (maxX - minX + 1).coerceAtLeast(1)
        val bboxHeight: Int get() = (maxY - minY + 1).coerceAtLeast(1)
    }

    data class ProgressUpdate(
        val stage: AiReconstructionStage,
        val progress: Float,
        val message: String
    )

    // ==================== ANDROID URI LOADING & 2D PNG OUTPUTS ====================

    fun loadAndSegmentViewsAndroid(
        context: Context,
        slots: List<ReferenceImageSlot>,
        maxDimPx: Int,
        shouldCancel: () -> Boolean,
        onProgress: (ProgressUpdate) -> Unit
    ): List<ProcessedReferenceView> {
        val loaded = ArrayList<ProcessedReferenceView>(slots.size)
        val resolver = context.contentResolver
        for (idx in slots.indices) {
            if (shouldCancel()) throw InterruptedException("Cancelled")
            val slot = slots[idx]
            onProgress(
                ProgressUpdate(
                    stage = AiReconstructionStage.LOADING_NORMALIZING,
                    progress = 0.05f + 0.18f * (idx.toFloat() / slots.size.coerceAtLeast(1)),
                    message = "Decoding ${slot.role.label} (${idx + 1}/${slots.size})…"
                )
            )
            val uri = Uri.parse(slot.uriString)
            val decoded = decodeDownsampledPixels(resolver, uri, maxDimPx)
                ?: throw IllegalStateException("Could not decode ${slot.role.label} image (${slot.displayName.ifBlank { "selected file" }}).")

            val transformed = applyManualPixelTransform(
                pixels = decoded.first,
                width = decoded.second,
                height = decoded.third,
                rotateDeg = slot.manualRotateDeg,
                flipH = slot.manualFlipH
            )
            if (shouldCancel()) throw InterruptedException("Cancelled")
            onProgress(
                ProgressUpdate(
                    stage = AiReconstructionStage.SEGMENTATION,
                    progress = 0.24f + 0.12f * ((idx + 1f) / slots.size.coerceAtLeast(1)),
                    message = "Segmenting ${slot.role.label} silhouette…"
                )
            )
            loaded += segmentRawImage(
                slot = slot,
                argbPixels = transformed.first,
                width = transformed.second,
                height = transformed.third
            )
        }
        return loaded
    }

    private fun decodeDownsampledPixels(
        resolver: android.content.ContentResolver,
        uri: Uri,
        maxDimPx: Int
    ): Triple<IntArray, Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null

        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        val longest = maxOf(rawW, rawH)
        while (longest / (sample * 2) >= maxDimPx) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        var decoded: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val curW = decoded.width
            val curH = decoded.height
            val factor = maxDimPx.toFloat() / maxOf(curW, curH).coerceAtLeast(1)
            val targetBmp = if (factor < 0.98f) {
                val tw = (curW * factor).roundToInt().coerceAtLeast(16)
                val th = (curH * factor).roundToInt().coerceAtLeast(16)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also { scaled = it }
            } else {
                decoded
            }

            val w = targetBmp.width
            val h = targetBmp.height
            val pixels = IntArray(w * h)
            targetBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            Triple(pixels, w, h)
        } finally {
            scaled?.let { if (!it.isRecycled) it.recycle() }
            decoded?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    fun save2DAssetsAndroid(
        context: Context,
        projectId: String,
        primaryView: ProcessedReferenceView,
        widthMeters: Float,
        heightMeters: Float
    ): Pair<String?, String?> {
        val dir = java.io.File(context.filesDir, "studio_assets/${sanitizeId(projectId)}")
        if (!dir.exists()) dir.mkdirs()

        val pad = maxOf(4, (maxOf(primaryView.bboxWidth, primaryView.bboxHeight) * 0.05f).roundToInt())
        val x0 = (primaryView.minX - pad).coerceAtLeast(0)
        val y0 = (primaryView.minY - pad).coerceAtLeast(0)
        val x1 = (primaryView.maxX + pad).coerceAtMost(primaryView.width - 1)
        val y1 = (primaryView.maxY + pad).coerceAtMost(primaryView.height - 1)
        val outW = (x1 - x0 + 1).coerceAtLeast(16)
        val outH = (y1 - y0 + 1).coerceAtLeast(16)

        val stamp = System.currentTimeMillis()
        val cutoutRel = "studio_assets/${sanitizeId(projectId)}/ai_cutout_$stamp.png"
        val reliefRel = "studio_assets/${sanitizeId(projectId)}/ai_relief_$stamp.png"

        val cutoutPixels = IntArray(outW * outH)
        val reliefPixels = IntArray(outW * outH)

        val avgR = ((primaryView.averageColorArgb ushr 16) and 0xFF).toInt()
        val avgG = ((primaryView.averageColorArgb ushr 8) and 0xFF).toInt()
        val avgB = (primaryView.averageColorArgb and 0xFF).toInt()

        for (ry in 0 until outH) {
            val sy = y0 + ry
            for (rx in 0 until outW) {
                val sx = x0 + rx
                val sIdx = sy * primaryView.width + sx
                val dIdx = ry * outW + rx
                if (!primaryView.foregroundMask[sIdx]) {
                    cutoutPixels[dIdx] = 0
                    reliefPixels[dIdx] = 0
                    continue
                }
                val edgeSoftness = computeMaskAlpha(primaryView.foregroundMask, primaryView.width, primaryView.height, sx, sy)
                val argb = primaryView.argbPixels[sIdx]
                val srcA = ((argb ushr 24) and 0xFF)
                val finalA = ((minOf(srcA, 255) * edgeSoftness).roundToInt()).coerceIn(0, 255)
                cutoutPixels[dIdx] = (finalA shl 24) or (argb and 0x00FFFFFF)

                // Shaded relief map computed from height gradient
                val hL = primaryView.distanceField[sy * primaryView.width + (sx - 1).coerceAtLeast(0)]
                val hR = primaryView.distanceField[sy * primaryView.width + (sx + 1).coerceAtMost(primaryView.width - 1)]
                val hU = primaryView.distanceField[(sy - 1).coerceAtLeast(0) * primaryView.width + sx]
                val hD = primaryView.distanceField[(sy + 1).coerceAtMost(primaryView.height - 1) * primaryView.width + sx]
                val gx = (hL - hR) * 2.2f
                val gy = (hU - hD) * 2.2f
                val gz = 0.85f
                val invL = 1f / sqrt(gx * gx + gy * gy + gz * gz)
                val nx = gx * invL
                val ny = gy * invL
                val nz = gz * invL
                val key = (nx * 0.45f + ny * 0.55f + nz * 0.70f).coerceIn(0.15f, 1.15f)
                val shade = (key * (0.72f + 0.36f * primaryView.lumaRelief[sIdx])).coerceIn(0.12f, 1.0f)
                val rr = (avgR * 0.45f * shade + 210f * 0.55f * shade).roundToInt().coerceIn(0, 255)
                val rg = (avgG * 0.45f * shade + 214f * 0.55f * shade).roundToInt().coerceIn(0, 255)
                val rb = (avgB * 0.45f * shade + 220f * 0.55f * shade).roundToInt().coerceIn(0, 255)
                reliefPixels[dIdx] = (finalA shl 24) or (rr shl 16) or (rg shl 8) or rb
            }
        }

        val cutoutFile = java.io.File(context.filesDir, cutoutRel)
        val reliefFile = java.io.File(context.filesDir, reliefRel)
        writeArgbPng(cutoutFile, cutoutPixels, outW, outH)
        writeArgbPng(reliefFile, reliefPixels, outW, outH)
        val safStorage = com.heaven.editor.studio.android.data.local.ProjectFolderStorageRegistry.getInstance(context)
        runCatching { safStorage.saveRelativeAssetBlocking(cutoutRel, cutoutFile.readBytes(), "image/png") }
        runCatching { safStorage.saveRelativeAssetBlocking(reliefRel, reliefFile.readBytes(), "image/png") }
        return cutoutRel to reliefRel
    }

    private fun writeArgbPng(file: java.io.File, pixels: IntArray, w: Int, h: Int) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            file.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun computeMaskAlpha(mask: BooleanArray, w: Int, h: Int, x: Int, y: Int): Float {
        var count = 0
        for (dy in -1..1) {
            val yy = (y + dy).coerceIn(0, h - 1)
            for (dx in -1..1) {
                val xx = (x + dx).coerceIn(0, w - 1)
                if (mask[yy * w + xx]) count++
            }
        }
        return when {
            count >= 8 -> 1.0f
            count >= 6 -> 0.85f
            else -> 0.65f
        }
    }

    private fun sanitizeId(raw: String): String = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")

    // ==================== PURE KOTLIN CV & GEOMETRY CORE ====================

    fun reconstructFromProcessedViews(
        viewsInput: List<ProcessedReferenceView>,
        options: AiCreateOptions,
        capabilities: DeviceCapabilities? = null,
        cutoutAssetPath: String? = null,
        reliefAssetPath: String? = null,
        shouldCancel: () -> Boolean = { false },
        onProgress: (ProgressUpdate) -> Unit = {}
    ): AiPreviewResult {
        require(viewsInput.isNotEmpty()) { "At least one reference image is required." }
        val startMs = System.currentTimeMillis()

        // 1. Auto orientation & axis alignment across views
        onProgress(
            ProgressUpdate(
                AiReconstructionStage.ORIENTATION_ALIGNMENT,
                0.42f,
                "Normalizing orientation & cross-view proportions…"
            )
        )
        if (shouldCancel()) throw InterruptedException("Cancelled")

        val alignment = alignAndNormalizeViews(viewsInput, options.autoOrientation)
        val alignedViews = alignment.first
        val alignmentPreview = alignment.second

        // 2. Determine hardware-bounded grid resolution
        val effectiveGrid = computeHardwareSafeGridResolution(options, capabilities, alignedViews.size)

        onProgress(
            ProgressUpdate(
                AiReconstructionStage.VOLUME_RECONSTRUCTION,
                0.56f,
                if (options.mode == AiReconstructionMode.QUICK || alignedViews.size == 1) {
                    "Generating foreground depth relief volume (${effectiveGrid}³)…"
                } else {
                    "Carving multi-view visual hull across ${alignedViews.size} view(s) (${effectiveGrid}³)…"
                }
            )
        )
        if (shouldCancel()) throw InterruptedException("Cancelled")

        val volumeResult = buildScalarAndColorVolume(
            views = alignedViews,
            gridN = effectiveGrid,
            options = options,
            aspectW = alignmentPreview.normalizedAspectW,
            aspectH = alignmentPreview.normalizedAspectH,
            aspectD = alignmentPreview.normalizedAspectD,
            shouldCancel = shouldCancel
        )

        onProgress(
            ProgressUpdate(
                AiReconstructionStage.SURFACE_EXTRACTION,
                0.76f,
                "Extracting watertight Surface Nets mesh & smoothing…"
            )
        )
        if (shouldCancel()) throw InterruptedException("Cancelled")

        var rawMesh = extractSurfaceNetsMesh(
            scalar = volumeResult.scalar,
            rVol = volumeResult.colorR,
            gVol = volumeResult.colorG,
            bVol = volumeResult.colorB,
            gridN = effectiveGrid,
            halfExtentX = alignmentPreview.normalizedAspectW * 0.85f,
            halfExtentY = alignmentPreview.normalizedAspectH * 0.85f,
            halfExtentZ = alignmentPreview.normalizedAspectD * 0.85f
        )

        if (rawMesh.vertices.size / 3 < 8 || rawMesh.tris.size / 3 < 4) {
            throw IllegalStateException("Foreground silhouette was too faint to extract valid 3D geometry.")
        }

        val smoothPasses = options.smoothingIterations.coerceIn(0, 6)
        if (smoothPasses > 0) {
            rawMesh = applyTaubinSmoothing(rawMesh, smoothPasses)
        }

        onProgress(
            ProgressUpdate(
                AiReconstructionStage.SYMMETRY_SEAM_WELD,
                0.90f,
                "Evaluating 3D symmetry (${options.centerAxis.label}-axis) & welding seams…"
            )
        )
        if (shouldCancel()) throw InterruptedException("Cancelled")

        val symResult = applyGeometricSymmetry3D(
            mesh = rawMesh,
            axis = options.centerAxis,
            autoSymmetry = options.autoSymmetry,
            preserveAsymmetricDetails = options.preserveAsymmetricDetails
        )

        val finalMesh = finalizeMeshNormalsAndWires(
            vertices = symResult.vertices,
            triangleIndices = symResult.triangleIndices,
            vertexColors = symResult.vertexColors,
            meshId = "ai_${System.currentTimeMillis()}",
            doubleSided = false,
            sourceSummary = "${options.mode.label} (${alignedViews.size} view${if (alignedViews.size == 1) "" else "s"})",
            symmetryAxis = options.centerAxis.label,
            symmetryScore = symResult.symmetryScore
        )

        val bounds = computeMeshBounds(finalMesh.vertices)
        val avgColor = computeAverageViewColor(alignedViews)

        val warnings = alignmentPreview.warnings.toMutableList()
        if (alignedViews.size == 1 && options.mode != AiReconstructionMode.QUICK) {
            warnings += "Only 1 reference image provided — back depth uses estimated thickness relief."
        }

        val elapsed = System.currentTimeMillis() - startMs
        onProgress(
            ProgressUpdate(
                AiReconstructionStage.COMPLETE,
                1.0f,
                "Generated ${finalMesh.vertexCount} vertices / ${finalMesh.triangleCount} triangles in ${elapsed}ms"
            )
        )

        return AiPreviewResult(
            mode = options.mode,
            customMesh = finalMesh,
            cutoutAssetPath = cutoutAssetPath,
            reliefAssetPath = reliefAssetPath,
            averageColorArgb = avgColor,
            alignmentPreview = alignmentPreview.copy(
                symmetryScore = symResult.symmetryScore,
                asymmetricPreserved = symResult.asymmetricPreserved,
                warnings = warnings
            ),
            processingMs = elapsed,
            effectiveGridResolution = effectiveGrid,
            warnings = warnings,
            widthMeters = (bounds.maxX - bounds.minX).coerceAtLeast(0.05f),
            heightMeters = (bounds.maxY - bounds.minY).coerceAtLeast(0.05f),
            depthMeters = (bounds.maxZ - bounds.minZ).coerceAtLeast(0.05f)
        )
    }

    fun computeHardwareSafeGridResolution(
        options: AiCreateOptions,
        capabilities: DeviceCapabilities?,
        viewCount: Int
    ): Int {
        val requested = options.gridResolutionOverride ?: when (options.mode) {
            AiReconstructionMode.QUICK -> options.quality.baseGridResolution.coerceAtMost(32)
            AiReconstructionMode.MULTI_VIEW -> options.quality.baseGridResolution
            AiReconstructionMode.ADVANCED -> (options.quality.baseGridResolution + 6).coerceAtMost(42)
        }
        val deviceCap = when {
            capabilities == null -> 40
            capabilities.isLowRamDevice -> 28
            capabilities.tier == DevicePerformanceTier.LOW -> 30
            capabilities.tier == DevicePerformanceTier.MID -> 36
            else -> 42
        }
        // Keep vertex output safely well within 16-bit index buffer limit (~6k vertices)
        val safeMax = minOf(deviceCap, if (viewCount > 8) 38 else 42)
        return requested.coerceIn(18, safeMax)
    }

    // ==================== FOREGROUND SEGMENTATION & DISTANCE FIELD ====================

    fun segmentRawImage(
        slot: ReferenceImageSlot,
        argbPixels: IntArray,
        width: Int,
        height: Int
    ): ProcessedReferenceView {
        val count = width * height
        val mask = BooleanArray(count)
        val luma = FloatArray(count)

        // Border statistics from 3px margin
        var bgR = 0.0
        var bgG = 0.0
        var bgB = 0.0
        var bgCount = 0
        var transparentBorderCount = 0
        var minAlpha = 255

        for (y in 0 until height) {
            val isYEdge = y < 3 || y >= height - 3
            for (x in 0 until width) {
                val p = argbPixels[y * width + x]
                val a = (p ushr 24) and 0xFF
                if (a < minAlpha) minAlpha = a
                if (isYEdge || x < 3 || x >= width - 3) {
                    if (a < 210) transparentBorderCount++
                    bgR += (p ushr 16) and 0xFF
                    bgG += (p ushr 8) and 0xFF
                    bgB += p and 0xFF
                    bgCount++
                }
            }
        }
        val mR = (bgR / bgCount.coerceAtLeast(1)).toFloat()
        val mG = (bgG / bgCount.coerceAtLeast(1)).toFloat()
        val mB = (bgB / bgCount.coerceAtLeast(1)).toFloat()

        var varSum = 0.0
        for (y in 0 until height) {
            val isYEdge = y < 3 || y >= height - 3
            for (x in 0 until width) {
                if (isYEdge || x < 3 || x >= width - 3) {
                    val p = argbPixels[y * width + x]
                    val dr = ((p ushr 16) and 0xFF) - mR
                    val dg = ((p ushr 8) and 0xFF) - mG
                    val db = (p and 0xFF) - mB
                    varSum += sqrt(dr * dr + dg * dg + db * db)
                }
            }
        }
        val bgStd = (varSum / bgCount.coerceAtLeast(1)).toFloat()
        val hasAlphaChannel = minAlpha < 210 && transparentBorderCount > bgCount * 0.25f
        val colorThreshold = maxOf(22f, bgStd * 2.25f + 16f)

        var fgR = 0L; var fgG = 0L; var fgB = 0L; var fgC = 0L
        for (i in 0 until count) {
            val p = argbPixels[i]
            val a = (p ushr 24) and 0xFF
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f

            val isFg = if (hasAlphaChannel) {
                a >= 96
            } else {
                val dr = r - mR
                val dg = g - mG
                val db = b - mB
                val dist = sqrt(dr * dr + dg * dg + db * db)
                a >= 96 && dist > colorThreshold
            }
            mask[i] = isFg
        }

        // Fast morphological close + speckle clean (3x3)
        val cleaned = cleanMaskMorphology(mask, width, height)
        // Keep largest connected component + substantial secondary components (>= 12% of largest)
        filterConnectedComponents(cleaned, width, height)

        var minX = width; var maxX = -1
        var minY = height; var maxY = -1
        var fgTotal = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                if (cleaned[idx]) {
                    fgTotal++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    val p = argbPixels[idx]
                    fgR += (p ushr 16) and 0xFF
                    fgG += (p ushr 8) and 0xFF
                    fgB += p and 0xFF
                    fgC++
                }
            }
        }
        if (fgTotal == 0 || maxX < minX || maxY < minY) {
            // Fallback center ellipse mask if completely uniform image was passed
            minX = (width * 0.25f).toInt()
            maxX = (width * 0.75f).toInt()
            minY = (height * 0.2f).toInt()
            maxY = (height * 0.8f).toInt()
            val cx = width * 0.5f
            val cy = height * 0.5f
            val rx = (maxX - minX) * 0.5f
            val ry = (maxY - minY) * 0.5f
            for (y in minY..maxY) {
                for (x in minX..maxX) {
                    val nx = (x - cx) / rx.coerceAtLeast(1f)
                    val ny = (y - cy) / ry.coerceAtLeast(1f)
                    if (nx * nx + ny * ny <= 1f) {
                        val idx = y * width + x
                        cleaned[idx] = true
                        fgTotal++
                        val p = argbPixels[idx]
                        fgR += (p ushr 16) and 0xFF
                        fgG += (p ushr 8) and 0xFF
                        fgB += p and 0xFF
                        fgC++
                    }
                }
            }
        }

        val smoothedLuma = smoothField3x3(luma, width, height)
        val distField = computeChamferDistanceField(cleaned, width, height, minX, maxX, minY, maxY)
        val avgArgb = if (fgC > 0L) {
            (0xFFL shl 24) or ((fgR / fgC) shl 16) or ((fgG / fgC) shl 8) or (fgB / fgC)
        } else 0xFFB8BCC2L

        return ProcessedReferenceView(
            slotId = slot.id,
            role = slot.role,
            width = width,
            height = height,
            argbPixels = argbPixels,
            foregroundMask = cleaned,
            lumaRelief = smoothedLuma,
            distanceField = distField,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            foregroundRatio = fgTotal.toFloat() / count.coerceAtLeast(1),
            appliedRotationDeg = slot.manualRotateDeg,
            appliedFlipH = slot.manualFlipH,
            azimuthDeg = slot.azimuthDeg,
            elevationDeg = slot.elevationDeg,
            averageColorArgb = avgArgb,
            autoNote = "Segmented ${(fgTotal * 100f / count.coerceAtLeast(1)).roundToInt()}% fg"
        )
    }

    private fun cleanMaskMorphology(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val dilate = BooleanArray(src.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var cnt = 0
                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy !in 0 until h) continue
                    for (dx in -1..1) {
                        val xx = x + dx
                        if (xx in 0 until w && src[yy * w + xx]) cnt++
                    }
                }
                dilate[y * w + x] = src[y * w + x] || cnt >= 5
            }
        }
        val erode = BooleanArray(src.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (!dilate[y * w + x]) continue
                var cnt = 0
                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy !in 0 until h) continue
                    for (dx in -1..1) {
                        val xx = x + dx
                        if (xx in 0 until w && dilate[yy * w + xx]) cnt++
                    }
                }
                erode[y * w + x] = cnt >= 4
            }
        }
        return erode
    }

    private fun filterConnectedComponents(mask: BooleanArray, w: Int, h: Int) {
        val n = mask.size
        val labels = IntArray(n)
        val queue = IntArray(n)
        val areas = ArrayList<Int>(16)
        areas.add(0) // label 0 unused
        var curLabel = 0

        for (i in 0 until n) {
            if (!mask[i] || labels[i] != 0) continue
            curLabel++
            var head = 0
            var tail = 0
            queue[tail++] = i
            labels[i] = curLabel
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % w
                val cy = cur / w
                if (cx > 0) {
                    val nb = cur - 1
                    if (mask[nb] && labels[nb] == 0) { labels[nb] = curLabel; queue[tail++] = nb }
                }
                if (cx + 1 < w) {
                    val nb = cur + 1
                    if (mask[nb] && labels[nb] == 0) { labels[nb] = curLabel; queue[tail++] = nb }
                }
                if (cy > 0) {
                    val nb = cur - w
                    if (mask[nb] && labels[nb] == 0) { labels[nb] = curLabel; queue[tail++] = nb }
                }
                if (cy + 1 < h) {
                    val nb = cur + w
                    if (mask[nb] && labels[nb] == 0) { labels[nb] = curLabel; queue[tail++] = nb }
                }
            }
            areas.add(tail)
        }
        if (curLabel <= 1) return
        val maxArea = areas.maxOrNull() ?: 0
        val minKeep = (maxArea * 0.12f).toInt().coerceAtLeast(12)
        for (i in 0 until n) {
            val lbl = labels[i]
            if (lbl > 0 && areas[lbl] < minKeep) {
                mask[i] = false
            }
        }
    }

    private fun smoothField3x3(src: FloatArray, w: Int, h: Int): FloatArray {
        val dst = FloatArray(src.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0f
                var cnt = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    val row = yy * w
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        sum += src[row + xx]
                        cnt++
                    }
                }
                dst[y * w + x] = sum / cnt
            }
        }
        return dst
    }

    private fun computeChamferDistanceField(
        mask: BooleanArray,
        w: Int,
        h: Int,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int
    ): FloatArray {
        val dist = FloatArray(mask.size)
        val inf = (w + h).toFloat()
        for (i in mask.indices) {
            dist[i] = if (mask[i]) inf else 0f
        }
        // Forward pass
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val idx = row + x
                if (dist[idx] == 0f) continue
                var d = dist[idx]
                if (x > 0) d = minOf(d, dist[idx - 1] + 1f)
                if (y > 0) {
                    d = minOf(d, dist[idx - w] + 1f)
                    if (x > 0) d = minOf(d, dist[idx - w - 1] + 1.414f)
                    if (x + 1 < w) d = minOf(d, dist[idx - w + 1] + 1.414f)
                }
                dist[idx] = d
            }
        }
        // Backward pass
        var maxDist = 1f
        for (y in h - 1 downTo 0) {
            val row = y * w
            for (x in w - 1 downTo 0) {
                val idx = row + x
                if (dist[idx] == 0f) continue
                var d = dist[idx]
                if (x + 1 < w) d = minOf(d, dist[idx + 1] + 1f)
                if (y + 1 < h) {
                    d = minOf(d, dist[idx + w] + 1f)
                    if (x + 1 < w) d = minOf(d, dist[idx + w + 1] + 1.414f)
                    if (x > 0) d = minOf(d, dist[idx + w - 1] + 1.414f)
                }
                dist[idx] = d
                if (d > maxDist) maxDist = d
            }
        }
        val normScale = 1f / maxDist.coerceAtLeast(1f)
        for (i in dist.indices) {
            dist[i] = (dist[i] * normScale).coerceIn(0f, 1f)
        }
        return dist
    }

    // ==================== ORIENTATION MISMATCH DETECTION & ALIGNMENT ====================

    fun applyManualPixelTransform(
        pixels: IntArray,
        width: Int,
        height: Int,
        rotateDeg: Int,
        flipH: Boolean
    ): Triple<IntArray, Int, Int> {
        val r = ((rotateDeg % 360) + 360) % 360
        if (r == 0 && !flipH) return Triple(pixels, width, height)
        val outW = if (r == 90 || r == 270) height else width
        val outH = if (r == 90 || r == 270) width else height
        val out = IntArray(outW * outH)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sx = if (flipH) (width - 1 - x) else x
                val px = pixels[y * width + sx]
                val (nx, ny) = when (r) {
                    90 -> (height - 1 - y) to x
                    180 -> (width - 1 - x) to (height - 1 - y)
                    270 -> y to (width - 1 - x)
                    else -> x to y
                }
                out[ny * outW + nx] = px
            }
        }
        return Triple(out, outW, outH)
    }

    fun alignAndNormalizeViews(
        views: List<ProcessedReferenceView>,
        autoOrientation: Boolean
    ): Pair<List<ProcessedReferenceView>, AiAlignmentPreview> {
        val anchor = views.firstOrNull { it.role == ReferenceViewRole.FRONT } ?: views.first()
        val anchorSignature = sampleNormalizedSilhouette(anchor, 32)
        val anchorAspect = anchor.bboxWidth.toFloat() / anchor.bboxHeight.coerceAtLeast(1)

        val aligned = ArrayList<ProcessedReferenceView>(views.size)
        val diagnostics = ArrayList<AiViewDiagnostics>(views.size)
        val warnings = ArrayList<String>()

        for (view in views) {
            var chosen = view
            var detRot = 0
            var detFlip = false
            var note = "Aligned (${view.role.label})"

            if (autoOrientation && view !== anchor && view.role != ReferenceViewRole.EXTRA_ANGLE) {
                if (view.role == ReferenceViewRole.BACK || view.role == ReferenceViewRole.LEFT || view.role == ReferenceViewRole.RIGHT) {
                    val vAspect = view.bboxWidth.toFloat() / view.bboxHeight.coerceAtLeast(1)
                    // 1. Check 90/270 sideways orientation mismatch against upright Front anchor
                    if ((anchorAspect < 0.78f && vAspect > 1.28f) || (anchorAspect > 1.28f && vAspect < 0.78f)) {
                        val cand90 = rotateProcessedView(view, 90)
                        val cand270 = rotateProcessedView(view, 270)
                        val iou90 = silhouetteVerticalProfileMatch(anchor, cand90)
                        val iou270 = silhouetteVerticalProfileMatch(anchor, cand270)
                        chosen = if (iou90 >= iou270) cand90 else cand270
                        detRot = if (iou90 >= iou270) 90 else 270
                        note = "Auto-rotated ${detRot}° to match ${anchor.role.label} upright axis"
                    } else {
                        // 2. Check 180° upside-down mismatch (or Back horizontal flip vs mirror)
                        val expectedBackFlip = view.role == ReferenceViewRole.BACK
                        val directSig = sampleNormalizedSilhouette(view, 32, flipH = expectedBackFlip, flipV = false)
                        val rot180Sig = sampleNormalizedSilhouette(view, 32, flipH = expectedBackFlip, flipV = true)
                        val directScore = silhouetteIou(anchorSignature, directSig)
                        val rot180Score = silhouetteIou(anchorSignature, rot180Sig)
                        if (rot180Score > directScore + 0.14f) {
                            chosen = rotateProcessedView(view, 180)
                            detRot = 180
                            note = "Auto-corrected 180° inversion vs ${anchor.role.label}"
                        } else if (view.role == ReferenceViewRole.BACK) {
                            // Check if user already mirrored Back photo horizontally relative to Front
                            val unflippedSig = sampleNormalizedSilhouette(view, 32, flipH = false, flipV = false)
                            val flippedSig = sampleNormalizedSilhouette(view, 32, flipH = true, flipV = false)
                            val iouRaw = silhouetteIou(anchorSignature, unflippedSig)
                            val iouFlip = silhouetteIou(anchorSignature, flippedSig)
                            if (iouRaw > iouFlip + 0.12f) {
                                chosen = flipHorizontalProcessedView(view)
                                detFlip = true
                                note = "Auto-flipped Back silhouette horizontally for world alignment"
                            }
                        }
                    }
                }
            }

            if (chosen.foregroundRatio < 0.03f) {
                warnings += "${chosen.role.label} foreground is very small (${(chosen.foregroundRatio * 100f).roundToInt()}%)."
            } else if (chosen.foregroundRatio > 0.94f) {
                warnings += "${chosen.role.label} fills almost entire image — add background margin for cleaner cutout."
            }

            aligned += chosen
            diagnostics += AiViewDiagnostics(
                slotId = chosen.slotId,
                roleLabel = chosen.role.label,
                detectedRotationDeg = detRot,
                detectedFlipH = detFlip,
                foregroundCoverage = chosen.foregroundRatio,
                note = note
            )
        }

        // Compute normalized Y-up proportional bounding dimensions from views
        val frontOrBack = aligned.filter { it.role == ReferenceViewRole.FRONT || it.role == ReferenceViewRole.BACK }
        val sideViews = aligned.filter { it.role == ReferenceViewRole.LEFT || it.role == ReferenceViewRole.RIGHT }
        val topViews = aligned.filter { it.role == ReferenceViewRole.TOP || it.role == ReferenceViewRole.BOTTOM }

        val refHeightPx = (frontOrBack + sideViews).map { it.bboxHeight.toFloat() }.average().takeIf { !it.isNaN() }?.toFloat()
            ?: aligned.first().bboxHeight.toFloat()
        val widthRatio = frontOrBack.map { it.bboxWidth.toFloat() / it.bboxHeight.coerceAtLeast(1) }.average().takeIf { !it.isNaN() }?.toFloat()
            ?: (aligned.first().bboxWidth.toFloat() / refHeightPx.coerceAtLeast(1f))
        val depthRatio = sideViews.map { it.bboxWidth.toFloat() / it.bboxHeight.coerceAtLeast(1) }.average().takeIf { !it.isNaN() }?.toFloat()
            ?: (topViews.firstOrNull()?.let { widthRatio * (it.bboxHeight.toFloat() / it.bboxWidth.coerceAtLeast(1)) } ?: (widthRatio * 0.72f))

        val maxDim = maxOf(widthRatio, 1f, depthRatio).coerceAtLeast(0.1f)
        val normW = (widthRatio / maxDim).coerceIn(0.25f, 1.0f)
        val normH = (1f / maxDim).coerceIn(0.25f, 1.0f)
        val normD = (depthRatio / maxDim).coerceIn(0.22f, 1.0f)

        val rolesPresent = aligned.map { it.role.label }.distinct().joinToString(" + ")
        val summary = "${aligned.size} view(s) ($rolesPresent)"

        return aligned to AiAlignmentPreview(
            viewDiagnostics = diagnostics,
            coverageSummary = summary,
            symmetryScore = 1f,
            asymmetricPreserved = false,
            normalizedAspectW = normW,
            normalizedAspectH = normH,
            normalizedAspectD = normD,
            warnings = warnings
        )
    }

    private fun rotateProcessedView(v: ProcessedReferenceView, deg: Int): ProcessedReferenceView {
        val rotated = applyManualPixelTransform(v.argbPixels, v.width, v.height, deg, flipH = false)
        return segmentRawImage(
            slot = ReferenceImageSlot(v.slotId, v.role, azimuthDeg = v.azimuthDeg, elevationDeg = v.elevationDeg),
            argbPixels = rotated.first,
            width = rotated.second,
            height = rotated.third
        ).copy(
            appliedRotationDeg = (v.appliedRotationDeg + deg) % 360,
            appliedFlipH = v.appliedFlipH,
            autoNote = "Rotated +${deg}°"
        )
    }

    private fun flipHorizontalProcessedView(v: ProcessedReferenceView): ProcessedReferenceView {
        val flipped = applyManualPixelTransform(v.argbPixels, v.width, v.height, 0, flipH = true)
        return segmentRawImage(
            slot = ReferenceImageSlot(v.slotId, v.role, azimuthDeg = v.azimuthDeg, elevationDeg = v.elevationDeg),
            argbPixels = flipped.first,
            width = flipped.second,
            height = flipped.third
        ).copy(
            appliedRotationDeg = v.appliedRotationDeg,
            appliedFlipH = !v.appliedFlipH,
            autoNote = "Mirrored H"
        )
    }

    private fun sampleNormalizedSilhouette(
        v: ProcessedReferenceView,
        grid: Int,
        flipH: Boolean = false,
        flipV: Boolean = false
    ): BooleanArray {
        val out = BooleanArray(grid * grid)
        val bw = v.bboxWidth
        val bh = v.bboxHeight
        for (gy in 0 until grid) {
            val ty = if (flipV) (1f - (gy + 0.5f) / grid) else ((gy + 0.5f) / grid)
            val sy = (v.minY + (ty * (bh - 1)).roundToInt()).coerceIn(0, v.height - 1)
            for (gx in 0 until grid) {
                val tx = if (flipH) (1f - (gx + 0.5f) / grid) else ((gx + 0.5f) / grid)
                val sx = (v.minX + (tx * (bw - 1)).roundToInt()).coerceIn(0, v.width - 1)
                out[gy * grid + gx] = v.foregroundMask[sy * v.width + sx]
            }
        }
        return out
    }

    private fun silhouetteIou(a: BooleanArray, b: BooleanArray): Float {
        var inter = 0
        var union = 0
        for (i in a.indices) {
            if (a[i] && b[i]) inter++
            if (a[i] || b[i]) union++
        }
        return if (union == 0) 0f else inter.toFloat() / union
    }

    private fun silhouetteVerticalProfileMatch(a: ProcessedReferenceView, b: ProcessedReferenceView): Float {
        val bins = 16
        var diff = 0f
        for (bin in 0 until bins) {
            val t = (bin + 0.5f) / bins
            val ya = (a.minY + (t * (a.bboxHeight - 1)).roundToInt()).coerceIn(0, a.height - 1)
            val yb = (b.minY + (t * (b.bboxHeight - 1)).roundToInt()).coerceIn(0, b.height - 1)
            var ca = 0
            for (x in a.minX..a.maxX) if (a.foregroundMask[ya * a.width + x]) ca++
            var cb = 0
            for (x in b.minX..b.maxX) if (b.foregroundMask[yb * b.width + x]) cb++
            val wa = ca.toFloat() / a.bboxWidth
            val wb = cb.toFloat() / b.bboxWidth
            diff += abs(wa - wb)
        }
        return 1f - (diff / bins).coerceIn(0f, 1f)
    }

    // ==================== 3D VOLUME CARVING & RELIEF SOLVER ====================

    private class VolumeGrid(
        val gridN: Int,
        val scalar: FloatArray,
        val colorR: FloatArray,
        val colorG: FloatArray,
        val colorB: FloatArray
    )

    private fun buildScalarAndColorVolume(
        views: List<ProcessedReferenceView>,
        gridN: Int,
        options: AiCreateOptions,
        aspectW: Float,
        aspectH: Float,
        aspectD: Float,
        shouldCancel: () -> Boolean
    ): VolumeGrid {
        val total = gridN * gridN * gridN
        val scalar = FloatArray(total) { -1f }
        val colorR = FloatArray(total)
        val colorG = FloatArray(total)
        val colorB = FloatArray(total)

        val hx = (aspectW * 0.85f).coerceAtLeast(0.18f)
        val hy = (aspectH * 0.85f).coerceAtLeast(0.18f)
        val hz = if (views.size == 1) {
            (minOf(hx, hy) * options.depthThickness.coerceIn(0.25f, 1.35f) * 0.65f).coerceAtLeast(0.14f)
        } else {
            (aspectD * 0.85f).coerceAtLeast(0.18f)
        }

        val isSingleView = views.size == 1 || options.mode == AiReconstructionMode.QUICK
        val primary = views.first()

        // Precompute cos/sin per view for multi-view projection
        val cosYaw = FloatArray(views.size)
        val sinYaw = FloatArray(views.size)
        val cosPitch = FloatArray(views.size)
        val sinPitch = FloatArray(views.size)
        val viewDirX = FloatArray(views.size)
        val viewDirY = FloatArray(views.size)
        val viewDirZ = FloatArray(views.size)

        for (i in views.indices) {
            val yawRad = Math.toRadians(views[i].azimuthDeg.toDouble())
            val pitchRad = Math.toRadians(views[i].elevationDeg.toDouble())
            cosYaw[i] = cos(yawRad).toFloat()
            sinYaw[i] = sin(yawRad).toFloat()
            cosPitch[i] = cos(pitchRad).toFloat()
            sinPitch[i] = sin(pitchRad).toFloat()
            // Camera optical forward direction in world pointing outward toward camera
            viewDirX[i] = sinYaw[i] * cosPitch[i]
            viewDirY[i] = sinPitch[i]
            viewDirZ[i] = cosYaw[i] * cosPitch[i]
        }

        val hasDepthView = views.any {
            it.role == ReferenceViewRole.LEFT || it.role == ReferenceViewRole.RIGHT || it.role == ReferenceViewRole.EXTRA_ANGLE
        }

        for (gz in 1 until gridN - 1) {
            if (gz % 4 == 0 && shouldCancel()) throw InterruptedException("Cancelled")
            val nz = (gz.toFloat() / (gridN - 1)) * 2f - 1f
            val wz = nz * hz
            for (gy in 1 until gridN - 1) {
                val ny = (gy.toFloat() / (gridN - 1)) * 2f - 1f
                val wy = ny * hy
                val rowOff = (gz * gridN + gy) * gridN
                for (gx in 1 until gridN - 1) {
                    val nx = (gx.toFloat() / (gridN - 1)) * 2f - 1f
                    val wx = nx * hx
                    val idx = rowOff + gx

                    if (isSingleView) {
                        val u = ((wx / hx) * 0.5f + 0.5f)
                        val v = ((-wy / hy) * 0.5f + 0.5f)
                        val sample = sampleViewAtUv(primary, u, v)
                        val silDist = sample.signedDist
                        val reliefMod = (0.80f + 0.40f * sample.luma).coerceIn(0.60f, 1.30f)
                        val profileHalfZ = hz * sqrt(silDist.coerceAtLeast(0f)) * reliefMod
                        val sdfZ = (profileHalfZ - abs(wz)) / hz
                        val sdf2D = silDist
                        // Rounded ellipsoidal bevel inside silhouette
                        val sVal = if (sdf2D <= 0f) {
                            sdf2D - abs(nz) * 0.25f
                        } else {
                            minOf(sdf2D * 0.85f, sdfZ)
                        }
                        scalar[idx] = sVal
                        colorR[idx] = sample.r
                        colorG[idx] = sample.g
                        colorB[idx] = sample.b
                    } else {
                        var minHullSdf = Float.POSITIVE_INFINITY
                        var rAcc = 0f
                        var gAcc = 0f
                        var bAcc = 0f
                        var wAcc = 0f
                        val lenW = sqrt(wx * wx + wy * wy + wz * wz).coerceAtLeast(1e-4f)
                        val dwx = wx / lenW
                        val dwy = wy / lenW
                        val dwz = wz / lenW

                        for (vi in views.indices) {
                            val v = views[vi]
                            // Transform world point (wx, wy, wz) into view vi local plane
                            val cy = cosYaw[vi]; val sy = sinYaw[vi]
                            val cp = cosPitch[vi]; val sp = sinPitch[vi]
                            // Rotate -yaw around Y
                            val rx = wx * cy - wz * sy
                            val rz0 = wx * sy + wz * cy
                            // Rotate -pitch around X
                            val ry = wy * cp - rz0 * sp

                            val viewHalfW = abs(hx * cy) + abs(hz * sy)
                            val viewHalfH = abs(hy * cp) + abs(hz * sp)
                            val uCoord = (rx / viewHalfW.coerceAtLeast(0.15f)) * 0.5f + 0.5f
                            val vCoord = (-ry / viewHalfH.coerceAtLeast(0.15f)) * 0.5f + 0.5f

                            val sample = sampleViewAtUv(v, uCoord, vCoord)
                            // Slight surface relief boost in detailed/advanced modes
                            val reliefBoost = if (options.mode == AiReconstructionMode.ADVANCED && sample.signedDist > 0f) {
                                (sample.luma - 0.5f) * 0.08f
                            } else 0f
                            val viewSdf = sample.signedDist + reliefBoost
                            if (viewSdf < minHullSdf) minHullSdf = viewSdf

                            val alignment = (dwx * viewDirX[vi] + dwy * viewDirY[vi] + dwz * viewDirZ[vi] + 1.0f) * 0.5f
                            val colWeight = alignment * alignment + 0.05f
                            rAcc += sample.r * colWeight
                            gAcc += sample.g * colWeight
                            bAcc += sample.b * colWeight
                            wAcc += colWeight
                        }

                        if (!hasDepthView) {
                            // If only Front/Back provided without side silhouettes, bound thickness softly by front/back chamfer distance
                            val anchorSample = sampleViewAtUv(primary, (wx / hx) * 0.5f + 0.5f, (-wy / hy) * 0.5f + 0.5f)
                            val capZ = hz * sqrt(anchorSample.signedDist.coerceAtLeast(0f))
                            val depthSdf = (capZ - abs(wz)) / hz
                            if (depthSdf < minHullSdf) minHullSdf = depthSdf
                        }

                        scalar[idx] = minHullSdf
                        val invW = 1f / wAcc.coerceAtLeast(1e-4f)
                        colorR[idx] = rAcc * invW
                        colorG[idx] = gAcc * invW
                        colorB[idx] = bAcc * invW
                    }
                }
            }
        }
        return VolumeGrid(gridN, scalar, colorR, colorG, colorB)
    }

    private data class UvSample(
        val signedDist: Float,
        val luma: Float,
        val r: Float,
        val g: Float,
        val b: Float
    )

    private fun sampleViewAtUv(view: ProcessedReferenceView, u: Float, v: Float): UvSample {
        if (u < -0.05f || u > 1.05f || v < -0.05f || v > 1.05f) {
            val outX = maxOf(0f, maxOf(-u, u - 1f))
            val outY = maxOf(0f, maxOf(-v, v - 1f))
            return UvSample(-sqrt(outX * outX + outY * outY) - 0.15f, 0.5f, 0.7f, 0.7f, 0.72f)
        }
        val px = (view.minX + u * (view.bboxWidth - 1)).roundToInt().coerceIn(0, view.width - 1)
        val py = (view.minY + v * (view.bboxHeight - 1)).roundToInt().coerceIn(0, view.height - 1)
        val idx = py * view.width + px
        val signed = if (view.foregroundMask[idx]) {
            view.distanceField[idx].coerceAtLeast(0.02f)
        } else {
            // Distance outside foreground estimated cleanly from bounding proximity
            val dx = if (px < view.minX) (view.minX - px).toFloat() else if (px > view.maxX) (px - view.maxX).toFloat() else 0f
            val dy = if (py < view.minY) (view.minY - py).toFloat() else if (py > view.maxY) (py - view.maxY).toFloat() else 0f
            val localMiss = estimateExteriorMiss(view.foregroundMask, view.width, view.height, px, py)
            -(maxOf(localMiss, sqrt(dx * dx + dy * dy) / maxOf(view.bboxWidth, view.bboxHeight).toFloat()))
        }
        val argb = view.argbPixels[idx]
        return UvSample(
            signedDist = signed,
            luma = view.lumaRelief[idx],
            r = ((argb ushr 16) and 0xFF) / 255f,
            g = ((argb ushr 8) and 0xFF) / 255f,
            b = (argb and 0xFF) / 255f
        )
    }

    private fun estimateExteriorMiss(mask: BooleanArray, w: Int, h: Int, px: Int, py: Int): Float {
        // Fast 3-ring search so scalar field stays continuous just outside the mask boundary
        for (r in 1..3) {
            val yMin = (py - r).coerceAtLeast(0)
            val yMax = (py + r).coerceAtMost(h - 1)
            val xMin = (px - r).coerceAtLeast(0)
            val xMax = (px + r).coerceAtMost(w - 1)
            for (x in xMin..xMax) {
                if (mask[yMin * w + x] || mask[yMax * w + x]) return r * 0.045f
            }
            for (y in yMin..yMax) {
                if (mask[y * w + xMin] || mask[y * w + xMax]) return r * 0.045f
            }
        }
        return 0.25f
    }

    // ==================== DUAL SURFACE NETS ISO-SURFACE EXTRACTION ====================

    private fun extractSurfaceNetsMesh(
        scalar: FloatArray,
        rVol: FloatArray,
        gVol: FloatArray,
        bVol: FloatArray,
        gridN: Int,
        halfExtentX: Float,
        halfExtentY: Float,
        halfExtentZ: Float
    ): TempMesh {
        val cellsN = gridN - 1
        val cellVertIdx = IntArray(cellsN * cellsN * cellsN) { -1 }

        val vertsList = ArrayList<Float>(4096)
        val colorsList = ArrayList<Float>(4096)
        val trisList = ArrayList<Int>(12288)

        val cornerS = FloatArray(8)
        val cornerOffsets = arrayOf(
            intArrayOf(0, 0, 0), intArrayOf(1, 0, 0), intArrayOf(0, 1, 0), intArrayOf(1, 1, 0),
            intArrayOf(0, 0, 1), intArrayOf(1, 0, 1), intArrayOf(0, 1, 1), intArrayOf(1, 1, 1)
        )
        val cubeEdges = arrayOf(
            intArrayOf(0, 1), intArrayOf(2, 3), intArrayOf(4, 5), intArrayOf(6, 7),
            intArrayOf(0, 2), intArrayOf(1, 3), intArrayOf(4, 6), intArrayOf(5, 7),
            intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7)
        )

        fun vIdx(x: Int, y: Int, z: Int) = (z * gridN + y) * gridN + x
        fun cIdx(x: Int, y: Int, z: Int) = (z * cellsN + y) * cellsN + x

        // 1. Allocate 1 dual vertex per surface-crossing cell at centroid of active edge crossings
        for (cz in 0 until cellsN) {
            for (cy in 0 until cellsN) {
                for (cx in 0 until cellsN) {
                    var insideBits = 0
                    for (k in 0 until 8) {
                        val o = cornerOffsets[k]
                        val s = scalar[vIdx(cx + o[0], cy + o[1], cz + o[2])]
                        cornerS[k] = s
                        if (s > 0f) insideBits = insideBits or (1 shl k)
                    }
                    if (insideBits == 0 || insideBits == 0xFF) continue

                    var pxAcc = 0f; var pyAcc = 0f; var pzAcc = 0f
                    var crAcc = 0f; var cgAcc = 0f; var cbAcc = 0f
                    var crossCount = 0

                    for (edge in cubeEdges) {
                        val a = edge[0]; val b = edge[1]
                        val sa = cornerS[a]; val sb = cornerS[b]
                        if ((sa > 0f) == (sb > 0f)) continue
                        val denom = sa - sb
                        val t = if (abs(denom) > 1e-6f) (sa / denom).coerceIn(0.05f, 0.95f) else 0.5f
                        val oa = cornerOffsets[a]; val ob = cornerOffsets[b]
                        pxAcc += oa[0] + t * (ob[0] - oa[0])
                        pyAcc += oa[1] + t * (ob[1] - oa[1])
                        pzAcc += oa[2] + t * (ob[2] - oa[2])

                        val ia = vIdx(cx + oa[0], cy + oa[1], cz + oa[2])
                        val ib = vIdx(cx + ob[0], cy + ob[1], cz + ob[2])
                        crAcc += rVol[ia] + t * (rVol[ib] - rVol[ia])
                        cgAcc += gVol[ia] + t * (gVol[ib] - gVol[ia])
                        cbAcc += bVol[ia] + t * (bVol[ib] - bVol[ia])
                        crossCount++
                    }
                    if (crossCount == 0) continue

                    val invC = 1f / crossCount
                    val gx = cx + pxAcc * invC
                    val gy = cy + pyAcc * invC
                    val gz = cz + pzAcc * invC

                    val wx = ((gx / (gridN - 1)) * 2f - 1f) * halfExtentX
                    val wy = ((gy / (gridN - 1)) * 2f - 1f) * halfExtentY
                    val wz = ((gz / (gridN - 1)) * 2f - 1f) * halfExtentZ

                    val vertIndex = vertsList.size / 3
                    if (vertIndex >= 32000) break
                    cellVertIdx[cIdx(cx, cy, cz)] = vertIndex
                    vertsList.add(wx); vertsList.add(wy); vertsList.add(wz)
                    colorsList.add((crAcc * invC).coerceIn(0f, 1f))
                    colorsList.add((cgAcc * invC).coerceIn(0f, 1f))
                    colorsList.add((cbAcc * invC).coerceIn(0f, 1f))
                }
            }
        }

        fun emitQuad(v0: Int, v1: Int, v2: Int, v3: Int, flip: Boolean) {
            if (v0 < 0 || v1 < 0 || v2 < 0 || v3 < 0) return
            if (!flip) {
                trisList.add(v0); trisList.add(v1); trisList.add(v2)
                trisList.add(v0); trisList.add(v2); trisList.add(v3)
            } else {
                trisList.add(v0); trisList.add(v3); trisList.add(v2)
                trisList.add(v0); trisList.add(v2); trisList.add(v1)
            }
        }

        // 2. Emit 1 dual quad per sign-crossing interior edge with strictly outward CCW winding
        for (z in 0 until gridN - 1) {
            for (y in 0 until gridN - 1) {
                for (x in 0 until gridN - 1) {
                    val s0 = scalar[vIdx(x, y, z)] > 0f

                    // +X edge -> cells around (y-1..y, z-1..z) at cell.x = x
                    if (y >= 1 && z >= 1) {
                        val sX = scalar[vIdx(x + 1, y, z)] > 0f
                        if (s0 != sX) {
                            emitQuad(
                                cellVertIdx[cIdx(x, y - 1, z - 1)],
                                cellVertIdx[cIdx(x, y, z - 1)],
                                cellVertIdx[cIdx(x, y, z)],
                                cellVertIdx[cIdx(x, y - 1, z)],
                                flip = !s0
                            )
                        }
                    }

                    // +Y edge -> cells around (x-1..x, z-1..z) at cell.y = y
                    if (x >= 1 && z >= 1) {
                        val sY = scalar[vIdx(x, y + 1, z)] > 0f
                        if (s0 != sY) {
                            emitQuad(
                                cellVertIdx[cIdx(x - 1, y, z - 1)],
                                cellVertIdx[cIdx(x - 1, y, z)],
                                cellVertIdx[cIdx(x, y, z)],
                                cellVertIdx[cIdx(x, y, z - 1)],
                                flip = !s0
                            )
                        }
                    }

                    // +Z edge -> cells around (x-1..x, y-1..y) at cell.z = z
                    if (x >= 1 && y >= 1) {
                        val sZ = scalar[vIdx(x, y, z + 1)] > 0f
                        if (s0 != sZ) {
                            emitQuad(
                                cellVertIdx[cIdx(x - 1, y - 1, z)],
                                cellVertIdx[cIdx(x, y - 1, z)],
                                cellVertIdx[cIdx(x, y, z)],
                                cellVertIdx[cIdx(x - 1, y, z)],
                                flip = !s0
                            )
                        }
                    }
                }
            }
        }

        return TempMesh(
            vertices = vertsList.toFloatArray(),
            colors = colorsList.toFloatArray(),
            tris = trisList.toIntArray()
        )
    }

    internal data class TempMesh(
        val vertices: FloatArray,
        val colors: FloatArray?,
        val tris: IntArray
    )

    // ==================== TAUBIN VOLUME-PRESERVING SMOOTHING ====================

    private fun applyTaubinSmoothing(mesh: TempMesh, iterations: Int): TempMesh {
        val vCount = mesh.vertices.size / 3
        if (vCount <= 0) return mesh
        val neighbors = Array<IntArrayList>(vCount) { IntArrayList(6) }
        val tris = mesh.tris
        var i = 0
        while (i + 2 < tris.size) {
            val a = tris[i]; val b = tris[i + 1]; val c = tris[i + 2]
            neighbors[a].addUnique(b); neighbors[a].addUnique(c)
            neighbors[b].addUnique(a); neighbors[b].addUnique(c)
            neighbors[c].addUnique(a); neighbors[c].addUnique(b)
            i += 3
        }

        val cur = mesh.vertices.copyOf()
        val tmp = FloatArray(cur.size)

        fun laplacianStep(factor: Float) {
            for (v in 0 until vCount) {
                val nbs = neighbors[v]
                val nLen = nbs.size
                val b = v * 3
                if (nLen == 0) {
                    tmp[b] = cur[b]; tmp[b + 1] = cur[b + 1]; tmp[b + 2] = cur[b + 2]
                    continue
                }
                var sx = 0f; var sy = 0f; var sz = 0f
                for (k in 0 until nLen) {
                    val nb = nbs[k] * 3
                    sx += cur[nb] - cur[b]
                    sy += cur[nb + 1] - cur[b + 1]
                    sz += cur[nb + 2] - cur[b + 2]
                }
                val s = factor / nLen
                tmp[b] = cur[b] + sx * s
                tmp[b + 1] = cur[b + 1] + sy * s
                tmp[b + 2] = cur[b + 2] + sz * s
            }
            System.arraycopy(tmp, 0, cur, 0, cur.size)
        }

        for (pass in 0 until iterations) {
            laplacianStep(0.50f)
            laplacianStep(-0.53f)
        }
        return mesh.copy(vertices = cur)
    }

    private class IntArrayList(cap: Int) {
        private var data = IntArray(cap)
        var size = 0
            private set
        fun addUnique(v: Int) {
            for (i in 0 until size) if (data[i] == v) return
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }
        operator fun get(idx: Int): Int = data[idx]
    }

    // ==================== 3D GEOMETRIC SYMMETRY & SEAM WELDING ====================

    data class SymmetryResult(
        val vertices: FloatArray,
        val triangleIndices: IntArray,
        val vertexColors: FloatArray?,
        val symmetryScore: Float,
        val asymmetricPreserved: Boolean
    )

    fun applyGeometricSymmetry3D(
        mesh: CustomMeshData,
        axis: SymmetryAxis3D,
        autoSymmetry: Boolean,
        preserveAsymmetricDetails: Boolean
    ): SymmetryResult {
        val intTris = IntArray(mesh.triangleIndices.size) { mesh.triangleIndices[it].toInt() and 0xFFFF }
        return applyGeometricSymmetry3D(
            TempMesh(mesh.vertices, mesh.vertexColors, intTris),
            axis = axis,
            autoSymmetry = autoSymmetry,
            preserveAsymmetricDetails = preserveAsymmetricDetails
        )
    }

    internal fun applyGeometricSymmetry3D(
        mesh: TempMesh,
        axis: SymmetryAxis3D,
        autoSymmetry: Boolean,
        preserveAsymmetricDetails: Boolean
    ): SymmetryResult {
        val axisIdx = when (axis) {
            SymmetryAxis3D.X -> 0
            SymmetryAxis3D.Y -> 1
            SymmetryAxis3D.Z -> 2
        }
        val symScore = measureBilateralSymmetryScore(mesh.vertices, axisIdx)
        if (!autoSymmetry) {
            return SymmetryResult(mesh.vertices, mesh.tris, mesh.colors, symScore, asymmetricPreserved = true)
        }

        // Preserve asymmetric details if structural asymmetry is prominent
        if (preserveAsymmetricDetails && symScore < 0.84f) {
            return SymmetryResult(
                vertices = mesh.vertices,
                triangleIndices = mesh.tris,
                vertexColors = mesh.colors,
                symmetryScore = symScore,
                asymmetricPreserved = true
            )
        }

        // Exact half-space triangle clip at plane coord[axis] >= 0 + welded centerline + mirrored triangles
        val vCount = mesh.vertices.size / 3
        val verts = mesh.vertices
        val cols = mesh.colors
        val hasColors = cols != null && cols.size == verts.size

        // Choose better-populated half-space (+1 if >=0 side has more verts, else -1 mirrored via sign flip)
        var posSideCount = 0
        var negSideCount = 0
        for (i in 0 until vCount) {
            val c = verts[i * 3 + axisIdx]
            if (c >= 0f) posSideCount++ else negSideCount++
        }
        val keepSign = if (posSideCount >= negSideCount) 1f else -1f

        val seamEps = 0.008f
        val weldMap = HashMap<Long, Int>(vCount / 2)
        val posOutVerts = ArrayList<Float>(verts.size)
        val posOutCols = if (hasColors) ArrayList<Float>(verts.size) else null
        val isSeamVert = ArrayList<Boolean>(vCount)
        val srcToPosIdx = IntArray(vCount) { -1 }

        fun packKey(x: Float, y: Float, z: Float): Long {
            val qx = (x * 4000f).roundToInt().toLong() and 0x1FFFFFL
            val qy = (y * 4000f).roundToInt().toLong() and 0x1FFFFFL
            val qz = (z * 4000f).roundToInt().toLong() and 0x1FFFFFL
            return (qx shl 42) or (qy shl 21) or qz
        }

        fun addKeptVertex(vx: Float, vy: Float, vz: Float, cr: Float, cg: Float, cb: Float): Int {
            val coord = when (axisIdx) {
                0 -> vx; 1 -> vy; else -> vz
            }
            val onSeam = abs(coord) <= seamEps
            val sx = if (axisIdx == 0 && onSeam) 0f else vx
            val sy = if (axisIdx == 1 && onSeam) 0f else vy
            val sz = if (axisIdx == 2 && onSeam) 0f else vz

            if (onSeam) {
                val key = packKey(sx, sy, sz)
                weldMap[key]?.let { return it }
                val idx = posOutVerts.size / 3
                weldMap[key] = idx
                posOutVerts.add(sx); posOutVerts.add(sy); posOutVerts.add(sz)
                posOutCols?.apply { add(cr); add(cg); add(cb) }
                isSeamVert.add(true)
                return idx
            }

            val idx = posOutVerts.size / 3
            posOutVerts.add(sx); posOutVerts.add(sy); posOutVerts.add(sz)
            posOutCols?.apply { add(cr); add(cg); add(cb) }
            isSeamVert.add(false)
            return idx
        }

        fun signedAxisVal(idx: Int): Float {
            val raw = verts[idx * 3 + axisIdx] * keepSign
            return if (abs(raw) <= seamEps) 0f else raw
        }

        fun getOrMapOriginal(origIdx: Int): Int {
            val cached = srcToPosIdx[origIdx]
            if (cached >= 0) return cached
            val b = origIdx * 3
            val mapped = addKeptVertex(
                verts[b], verts[b + 1], verts[b + 2],
                if (hasColors) cols!![b] else 0.72f,
                if (hasColors) cols!![b + 1] else 0.72f,
                if (hasColors) cols!![b + 2] else 0.72f
            )
            srcToPosIdx[origIdx] = mapped
            return mapped
        }

        fun interpPlaneVertex(a: Int, b: Int, da: Float, db: Float): Int {
            val denom = da - db
            val t = if (abs(denom) > 1e-6f) (da / denom).coerceIn(0f, 1f) else 0.5f
            val ba = a * 3; val bb = b * 3
            var vx = verts[ba] + t * (verts[bb] - verts[ba])
            var vy = verts[ba + 1] + t * (verts[bb + 1] - verts[ba + 1])
            var vz = verts[ba + 2] + t * (verts[bb + 2] - verts[ba + 2])
            if (axisIdx == 0) vx = 0f else if (axisIdx == 1) vy = 0f else vz = 0f
            val cr = if (hasColors) cols!![ba] + t * (cols[bb] - cols[ba]) else 0.72f
            val cg = if (hasColors) cols!![ba + 1] + t * (cols[bb + 1] - cols[ba + 1]) else 0.72f
            val cb = if (hasColors) cols!![ba + 2] + t * (cols[bb + 2] - cols[ba + 2]) else 0.72f
            return addKeptVertex(vx, vy, vz, cr, cg, cb)
        }

        val halfTris = ArrayList<Int>(mesh.tris.size)
        val inTris = mesh.tris
        var tPtr = 0
        while (tPtr + 2 < inTris.size) {
            val i0 = inTris[tPtr]; val i1 = inTris[tPtr + 1]; val i2 = inTris[tPtr + 2]
            tPtr += 3
            val d0 = signedAxisVal(i0)
            val d1 = signedAxisVal(i1)
            val d2 = signedAxisVal(i2)

            val k0 = d0 >= 0f; val k1 = d1 >= 0f; val k2 = d2 >= 0f
            val insideCnt = (if (k0) 1 else 0) + (if (k1) 1 else 0) + (if (k2) 1 else 0)
            when (insideCnt) {
                0 -> Unit
                3 -> {
                    val m0 = getOrMapOriginal(i0); val m1 = getOrMapOriginal(i1); val m2 = getOrMapOriginal(i2)
                    if (m0 != m1 && m1 != m2 && m2 != m0) {
                        halfTris.add(m0); halfTris.add(m1); halfTris.add(m2)
                    }
                }
                1 -> {
                    // Rotate so single inside vertex is first
                    val (va, vb, vc, da, db, dc) = when {
                        k0 -> Tuple6(i0, i1, i2, d0, d1, d2)
                        k1 -> Tuple6(i1, i2, i0, d1, d2, d0)
                        else -> Tuple6(i2, i0, i1, d2, d0, d1)
                    }
                    val ma = getOrMapOriginal(va)
                    val mab = interpPlaneVertex(va, vb, da, db)
                    val mac = interpPlaneVertex(va, vc, da, dc)
                    if (ma != mab && mab != mac && mac != ma) {
                        halfTris.add(ma); halfTris.add(mab); halfTris.add(mac)
                    }
                }
                2 -> {
                    // Rotate so single outside vertex is third
                    val (va, vb, vc, da, db, dc) = when {
                        !k2 -> Tuple6(i0, i1, i2, d0, d1, d2)
                        !k0 -> Tuple6(i1, i2, i0, d1, d2, d0)
                        else -> Tuple6(i2, i0, i1, d2, d0, d1)
                    }
                    val ma = getOrMapOriginal(va)
                    val mb = getOrMapOriginal(vb)
                    val mbc = interpPlaneVertex(vb, vc, db, dc)
                    val mac = interpPlaneVertex(va, vc, da, dc)
                    if (ma != mb && mb != mbc && mbc != ma) {
                        halfTris.add(ma); halfTris.add(mb); halfTris.add(mbc)
                    }
                    if (ma != mbc && mbc != mac && mac != ma) {
                        halfTris.add(ma); halfTris.add(mbc); halfTris.add(mac)
                    }
                }
            }
        }

        if (halfTris.size < 6) {
            return SymmetryResult(mesh.vertices, mesh.tris, mesh.colors, symScore, asymmetricPreserved = true)
        }

        // Mirror off-seam vertices into negative side & weld seam indices
        val keptVertCount = posOutVerts.size / 3
        val mirrorIndexOf = IntArray(keptVertCount)
        val outVerts = ArrayList<Float>(posOutVerts.size * 2).apply { addAll(posOutVerts) }
        val outCols = posOutCols?.let { ArrayList<Float>(it.size * 2).apply { addAll(it) } }

        for (idx in 0 until keptVertCount) {
            if (isSeamVert[idx]) {
                mirrorIndexOf[idx] = idx // Weld directly onto seam vertex!
            } else {
                val mIdx = outVerts.size / 3
                mirrorIndexOf[idx] = mIdx
                val b = idx * 3
                val vx = posOutVerts[b]
                val vy = posOutVerts[b + 1]
                val vz = posOutVerts[b + 2]
                outVerts.add(if (axisIdx == 0) -vx else vx)
                outVerts.add(if (axisIdx == 1) -vy else vy)
                outVerts.add(if (axisIdx == 2) -vz else vz)
                outCols?.let { c ->
                    c.add(c[b]); c.add(c[b + 1]); c.add(c[b + 2])
                }
            }
        }

        // Guard 16-bit vertex limit
        if (outVerts.size / 3 > 32500) {
            return SymmetryResult(mesh.vertices, mesh.tris, mesh.colors, symScore, asymmetricPreserved = true)
        }

        val fullTris = IntArray(halfTris.size * 2)
        var outT = 0
        for (i in halfTris.indices) {
            fullTris[outT++] = halfTris[i]
        }
        var p = 0
        while (p + 2 < halfTris.size) {
            val a = mirrorIndexOf[halfTris[p]]
            val b = mirrorIndexOf[halfTris[p + 1]]
            val c = mirrorIndexOf[halfTris[p + 2]]
            // Reverse winding (a, c, b) so mirrored outward normals stay strictly CCW outward
            fullTris[outT++] = a
            fullTris[outT++] = c
            fullTris[outT++] = b
            p += 3
        }

        return SymmetryResult(
            vertices = outVerts.toFloatArray(),
            triangleIndices = fullTris,
            vertexColors = outCols?.toFloatArray(),
            symmetryScore = 1.0f,
            asymmetricPreserved = false
        )
    }

    private data class Tuple6(val va: Int, val vb: Int, val vc: Int, val da: Float, val db: Float, val dc: Float)

    private fun measureBilateralSymmetryScore(vertices: FloatArray, axisIdx: Int): Float {
        val vCount = vertices.size / 3
        if (vCount == 0) return 1f
        val sampleStep = maxOf(1, vCount / 240)
        var errAcc = 0f
        var maxCoord = 0.001f
        for (i in 0 until vCount) {
            maxCoord = maxOf(maxCoord, abs(vertices[i * 3]), abs(vertices[i * 3 + 1]), abs(vertices[i * 3 + 2]))
        }
        var samples = 0
        var i = 0
        while (i < vCount) {
            val bx = vertices[i * 3]
            val by = vertices[i * 3 + 1]
            val bz = vertices[i * 3 + 2]
            val tx = if (axisIdx == 0) -bx else bx
            val ty = if (axisIdx == 1) -by else by
            val tz = if (axisIdx == 2) -bz else bz

            var bestSq = Float.POSITIVE_INFINITY
            var j = 0
            while (j < vCount) {
                val dx = vertices[j * 3] - tx
                val dy = vertices[j * 3 + 1] - ty
                val dz = vertices[j * 3 + 2] - tz
                val dSq = dx * dx + dy * dy + dz * dz
                if (dSq < bestSq) bestSq = dSq
                j += sampleStep
            }
            errAcc += sqrt(bestSq) / maxCoord
            samples++
            i += sampleStep
        }
        val avgRelErr = if (samples > 0) errAcc / samples else 0f
        return (1f - avgRelErr * 2.1f).coerceIn(0f, 1f)
    }

    // ==================== NORMALS, WIREFRAME & BOUNDS ====================

    fun finalizeMeshNormalsAndWires(
        vertices: FloatArray,
        triangleIndices: IntArray,
        vertexColors: FloatArray?,
        meshId: String,
        doubleSided: Boolean,
        sourceSummary: String,
        symmetryAxis: String,
        symmetryScore: Float
    ): CustomMeshData {
        val vCount = vertices.size / 3
        val normals = FloatArray(vertices.size)
        val validTris = ArrayList<Short>(triangleIndices.size)
        val edgeSet = HashSet<Long>(triangleIndices.size)
        val wires = ArrayList<Short>(triangleIndices.size * 2)

        fun pushEdge(u: Int, v: Int) {
            if (u == v) return
            val lo = minOf(u, v)
            val hi = maxOf(u, v)
            val key = (lo.toLong() shl 16) or hi.toLong()
            if (edgeSet.add(key)) {
                wires.add(lo.toShort())
                wires.add(hi.toShort())
            }
        }

        var t = 0
        while (t + 2 < triangleIndices.size) {
            val i0 = triangleIndices[t]
            val i1 = triangleIndices[t + 1]
            val i2 = triangleIndices[t + 2]
            t += 3
            if (i0 < 0 || i1 < 0 || i2 < 0 || i0 >= vCount || i1 >= vCount || i2 >= vCount) continue
            if (i0 == i1 || i1 == i2 || i2 == i0) continue

            val a = i0 * 3; val b = i1 * 3; val c = i2 * 3
            val e1x = vertices[b] - vertices[a]
            val e1y = vertices[b + 1] - vertices[a + 1]
            val e1z = vertices[b + 2] - vertices[a + 2]
            val e2x = vertices[c] - vertices[a]
            val e2y = vertices[c + 1] - vertices[a + 1]
            val e2z = vertices[c + 2] - vertices[a + 2]

            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            val areaSq = nx * nx + ny * ny + nz * nz
            if (areaSq < 1e-12f) continue

            normals[a] += nx; normals[a + 1] += ny; normals[a + 2] += nz
            normals[b] += nx; normals[b + 1] += ny; normals[b + 2] += nz
            normals[c] += nx; normals[c + 1] += ny; normals[c + 2] += nz

            validTris.add(i0.toShort())
            validTris.add(i1.toShort())
            validTris.add(i2.toShort())

            pushEdge(i0, i1)
            pushEdge(i1, i2)
            pushEdge(i2, i0)
        }

        for (i in 0 until vCount) {
            val base = i * 3
            val nx = normals[base]; val ny = normals[base + 1]; val nz = normals[base + 2]
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 1e-6f) {
                normals[base] = nx / l
                normals[base + 1] = ny / l
                normals[base + 2] = nz / l
            } else {
                normals[base] = 0f; normals[base + 1] = 1f; normals[base + 2] = 0f
            }
        }

        return CustomMeshData(
            meshId = meshId,
            vertices = vertices,
            normals = normals,
            triangleIndices = validTris.toShortArray(),
            wireIndices = wires.toShortArray(),
            vertexColors = vertexColors,
            doubleSided = doubleSided,
            sourceSummary = sourceSummary,
            symmetryAxis = symmetryAxis,
            symmetryScore = symmetryScore
        )
    }

    data class MeshBounds3D(
        val minX: Float, val maxX: Float,
        val minY: Float, val maxY: Float,
        val minZ: Float, val maxZ: Float
    )

    fun computeMeshBounds(vertices: FloatArray): MeshBounds3D {
        if (vertices.isEmpty()) return MeshBounds3D(0f, 0f, 0f, 0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 2 < vertices.size) {
            val x = vertices[i]; val y = vertices[i + 1]; val z = vertices[i + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            i += 3
        }
        return MeshBounds3D(minX, maxX, minY, maxY, minZ, maxZ)
    }

    private fun computeAverageViewColor(views: List<ProcessedReferenceView>): Long {
        if (views.isEmpty()) return 0xFFB8BCC2
        var r = 0L; var g = 0L; var b = 0L
        for (v in views) {
            r += (v.averageColorArgb ushr 16) and 0xFF
            g += (v.averageColorArgb ushr 8) and 0xFF
            b += v.averageColorArgb and 0xFF
        }
        val n = views.size.toLong()
        return (0xFFL shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
    }
}
