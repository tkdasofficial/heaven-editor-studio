package com.heaven.editor.studio.android.engine3d.textures

import com.heaven.editor.studio.android.domain.model.*
import java.util.UUID
import kotlin.math.*

/**
 * Memory-aware Texture Asset Manager, Multi-Layer Compositor,
 * 2D Texture Manipulation Tools, and Tile-Patch Paint Undo Manager.
 */
object TextureAssetManager {

    data class MemoryValidation(
        val allowed: Boolean,
        val safeResolution: Int,
        val estimatedBytes: Long,
        val warningMessage: String? = null
    )

    fun validateTextureAllocation(width: Int, height: Int): MemoryValidation {
        val w = width.coerceIn(64, 8192)
        val h = height.coerceIn(64, 8192)
        // Layer + flattenedRGBA = ~8 bytes per pixel minimum
        val est = w.toLong() * h.toLong() * 8L
        val maxHeap = Runtime.getRuntime().maxMemory().coerceAtLeast(64L * 1024L * 1024L)
        val freeHeadroom = (maxHeap / 3L)
        return when {
            w >= 8192 || h >= 8192 -> {
                val ok = est <= freeHeadroom && maxHeap >= 512L * 1024L * 1024L
                MemoryValidation(
                    allowed = ok,
                    safeResolution = if (ok) 8192 else 4096,
                    estimatedBytes = est,
                    warningMessage = if (ok) "8K texture (~${est / (1024 * 1024)} MB) uses heavy device RAM."
                    else "8K exceeds safe mobile heap limit (${maxHeap / (1024 * 1024)} MB); clamped to 4K."
                )
            }
            est > freeHeadroom -> MemoryValidation(
                allowed = false,
                safeResolution = 2048,
                estimatedBytes = est,
                warningMessage = "Clamped to 2048px to prevent out-of-memory crash."
            )
            else -> MemoryValidation(allowed = true, safeResolution = w, estimatedBytes = est)
        }
    }

    private fun clampDimensionsToBudget(width: Int, height: Int, minDim: Int = 32, maxDim: Int = 8192): Pair<Int, Int> {
        var safeW = width.coerceIn(minDim, maxDim)
        var safeH = height.coerceIn(minDim, maxDim)
        val validation = validateTextureAllocation(safeW, safeH)
        if (!validation.allowed) {
            val limit = validation.safeResolution.coerceAtLeast(minDim)
            val largest = max(safeW, safeH).coerceAtLeast(1)
            if (largest > limit) {
                val scale = limit.toFloat() / largest.toFloat()
                safeW = (safeW * scale).roundToInt().coerceAtLeast(minDim)
                safeH = (safeH * scale).roundToInt().coerceAtLeast(minDim)
            }
        }
        return safeW to safeH
    }

    fun createBlankTexture(
        name: String,
        width: Int = 512,
        height: Int = 512,
        fillArgb: Int = 0xFFFFFFFF.toInt(),
        channelHint: TextureMapChannel = TextureMapChannel.BASE_COLOR,
        purpose: TextureAssetPurpose = TextureAssetPurpose.PAINTED
    ): TextureAsset {
        var (safeW, safeH) = clampDimensionsToBudget(width, height)
        var pixels: IntArray
        var flattened: IntArray
        try {
            pixels = IntArray(safeW * safeH) { fillArgb }
            flattened = pixels.copyOf()
        } catch (_: OutOfMemoryError) {
            safeW = (safeW / 2).coerceAtLeast(32)
            safeH = (safeH / 2).coerceAtLeast(32)
            pixels = IntArray(safeW * safeH) { fillArgb }
            flattened = pixels.copyOf()
        }
        val layer = TextureLayer(
            id = "tlay_${UUID.randomUUID().toString().take(8)}",
            name = "Base Layer",
            width = safeW,
            height = safeH,
            pixelsArgb = pixels
        )
        return TextureAsset(
            id = "tex_${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { "Texture" },
            width = safeW,
            height = safeH,
            channelHint = channelHint,
            colorSpace = if (channelHint.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB,
            purpose = purpose,
            layers = listOf(layer),
            activeLayerId = layer.id,
            flattenedArgb = flattened,
            revision = 1L
        )
    }

    fun createFromArgb(
        name: String,
        width: Int,
        height: Int,
        argb: IntArray,
        channelHint: TextureMapChannel = TextureMapChannel.BASE_COLOR,
        purpose: TextureAssetPurpose = TextureAssetPurpose.IMPORTED,
        recipe: ProceduralTextureRecipe? = null,
        idOverride: String? = null
    ): TextureAsset {
        val safeSrcW = width.coerceAtLeast(1)
        val safeSrcH = height.coerceAtLeast(1)
        val (targetW, targetH) = clampDimensionsToBudget(safeSrcW, safeSrcH, minDim = 1)
        val expectedSrc = safeSrcW * safeSrcH
        val basePx = if (argb.size == expectedSrc) argb else IntArray(expectedSrc) { i ->
            argb.getOrElse(i) { 0xFFFFFFFF.toInt() }
        }
        val finalPx = if (targetW != safeSrcW || targetH != safeSrcH) {
            resampleArgb(basePx, safeSrcW, safeSrcH, targetW, targetH, bilinear = true)
        } else {
            basePx.copyOf()
        }
        val layer = TextureLayer(
            id = "tlay_${UUID.randomUUID().toString().take(8)}",
            name = "Layer 1",
            width = targetW,
            height = targetH,
            pixelsArgb = finalPx
        )
        return TextureAsset(
            id = idOverride ?: "tex_${UUID.randomUUID().toString().take(8)}",
            name = name,
            width = targetW,
            height = targetH,
            channelHint = channelHint,
            colorSpace = if (channelHint.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB,
            purpose = purpose,
            layers = listOf(layer),
            activeLayerId = layer.id,
            flattenedArgb = finalPx.copyOf(),
            revision = 1L,
            proceduralRecipe = recipe
        )
    }

    fun resizeTexture(asset: TextureAsset, newW: Int, newH: Int, bilinear: Boolean = true): TextureAsset {
        val (w, h) = clampDimensionsToBudget(newW, newH, minDim = 32, maxDim = 4096)
        if (w == asset.width && h == asset.height) return asset
        val resizedLayers = asset.layers.map { l ->
            l.copy(
                width = w,
                height = h,
                pixelsArgb = resampleArgb(l.pixelsArgb, l.width, l.height, w, h, bilinear),
                maskAlpha = l.maskAlpha?.let { resampleAlpha(it, l.width, l.height, w, h) }
            )
        }
        return TextureLayerEngine.recomposite(
            asset.copy(width = w, height = h, layers = resizedLayers, revision = asset.revision + 1L)
        )
    }

    fun cropTexture(asset: TextureAsset, x0: Int, y0: Int, cropW: Int, cropH: Int): TextureAsset {
        val sx = x0.coerceIn(0, (asset.width - 1).coerceAtLeast(0))
        val sy = y0.coerceIn(0, (asset.height - 1).coerceAtLeast(0))
        val cw = cropW.coerceIn(8, asset.width - sx)
        val ch = cropH.coerceIn(8, asset.height - sy)
        val croppedLayers = asset.layers.map { l ->
            val out = IntArray(cw * ch)
            for (y in 0 until ch) {
                System.arraycopy(l.pixelsArgb, (sy + y) * l.width + sx, out, y * cw, cw)
            }
            val maskOut = l.maskAlpha?.let { m ->
                ByteArray(cw * ch).also { mo ->
                    for (y in 0 until ch) {
                        System.arraycopy(m, (sy + y) * l.width + sx, mo, y * cw, cw)
                    }
                }
            }
            l.copy(width = cw, height = ch, pixelsArgb = out, maskAlpha = maskOut)
        }
        return TextureLayerEngine.recomposite(
            asset.copy(width = cw, height = ch, layers = croppedLayers, revision = asset.revision + 1L)
        )
    }

    fun flipTexture(asset: TextureAsset, horizontal: Boolean): TextureAsset {
        val w = asset.width; val h = asset.height
        val flipped = asset.layers.map { l ->
            val out = IntArray(w * h)
            for (y in 0 until h) {
                val dy = if (horizontal) y else (h - 1 - y)
                for (x in 0 until w) {
                    val dx = if (horizontal) (w - 1 - x) else x
                    out[dy * w + dx] = l.pixelsArgb[y * w + x]
                }
            }
            l.copy(pixelsArgb = out)
        }
        return TextureLayerEngine.recomposite(asset.copy(layers = flipped, revision = asset.revision + 1L))
    }

    fun rotateTexture90(asset: TextureAsset, clockwise: Boolean = true): TextureAsset {
        val w = asset.width; val h = asset.height
        val nw = h; val nh = w
        val rotated = asset.layers.map { l ->
            val out = IntArray(nw * nh)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val nx = if (clockwise) h - 1 - y else y
                    val ny = if (clockwise) x else w - 1 - x
                    out[ny * nw + nx] = l.pixelsArgb[y * w + x]
                }
            }
            l.copy(width = nw, height = nh, pixelsArgb = out, maskAlpha = null)
        }
        return TextureLayerEngine.recomposite(asset.copy(width = nw, height = nh, layers = rotated, revision = asset.revision + 1L))
    }

    internal fun resampleArgb(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int, bilinear: Boolean): IntArray {
        val out = IntArray(dw * dh)
        if (src.isEmpty() || sw <= 0 || sh <= 0) return out
        for (y in 0 until dh) {
            val fy = (y + 0.5f) / dh * sh - 0.5f
            val y0 = floor(fy).toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceIn(0, sh - 1)
            val ty = (fy - floor(fy)).coerceIn(0f, 1f)
            for (x in 0 until dw) {
                val fx = (x + 0.5f) / dw * sw - 0.5f
                val x0 = floor(fx).toInt().coerceIn(0, sw - 1)
                if (!bilinear) {
                    out[y * dw + x] = src[y0 * sw + x0]
                    continue
                }
                val x1 = (x0 + 1).coerceIn(0, sw - 1)
                val tx = (fx - floor(fx)).coerceIn(0f, 1f)
                val c00 = src[y0 * sw + x0]; val c10 = src[y0 * sw + x1]
                val c01 = src[y1 * sw + x0]; val c11 = src[y1 * sw + x1]
                fun b(shift: Int): Int {
                    val v00 = (c00 ushr shift) and 0xFF
                    val v10 = (c10 ushr shift) and 0xFF
                    val v01 = (c01 ushr shift) and 0xFF
                    val v11 = (c11 ushr shift) and 0xFF
                    val top = v00 + (v10 - v00) * tx
                    val bot = v01 + (v11 - v01) * tx
                    return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
                }
                out[y * dw + x] = (b(24) shl 24) or (b(16) shl 16) or (b(8) shl 8) or b(0)
            }
        }
        return out
    }

    private fun resampleAlpha(src: ByteArray, sw: Int, sh: Int, dw: Int, dh: Int): ByteArray {
        val out = ByteArray(dw * dh)
        for (y in 0 until dh) {
            val sy = ((y + 0.5f) / dh * sh).toInt().coerceIn(0, sh - 1)
            for (x in 0 until dw) {
                val sx = ((x + 0.5f) / dw * sw).toInt().coerceIn(0, sw - 1)
                out[y * dw + x] = src[sy * sw + sx]
            }
        }
        return out
    }
}

object TextureLayerEngine {

    fun addLayer(asset: TextureAsset, name: String = "Layer ${asset.layers.size + 1}", fillArgb: Int = 0x00000000): TextureAsset {
        val nl = TextureLayer(
            name = name,
            width = asset.width,
            height = asset.height,
            pixelsArgb = IntArray(asset.width * asset.height) { fillArgb }
        )
        return recomposite(asset.copy(layers = listOf(nl) + asset.layers, activeLayerId = nl.id))
    }

    fun deleteLayer(asset: TextureAsset, layerId: String): TextureAsset {
        if (asset.layers.size <= 1) return asset
        val rem = asset.layers.filterNot { it.id == layerId }
        val nextAct = if (asset.activeLayerId == layerId) rem.firstOrNull()?.id else asset.activeLayerId
        return recomposite(asset.copy(layers = rem, activeLayerId = nextAct))
    }

    fun duplicateLayer(asset: TextureAsset, layerId: String): TextureAsset {
        val idx = asset.layers.indexOfFirst { it.id == layerId }
        if (idx < 0) return asset
        val src = asset.layers[idx]
        val copy = src.copy(
            id = "tlay_${UUID.randomUUID().toString().take(8)}",
            name = "${src.name} Copy",
            pixelsArgb = src.pixelsArgb.copyOf(),
            maskAlpha = src.maskAlpha?.copyOf()
        )
        val mut = asset.layers.toMutableList()
        mut.add(idx, copy)
        return recomposite(asset.copy(layers = mut, activeLayerId = copy.id))
    }

    fun reorderLayer(asset: TextureAsset, layerId: String, moveUp: Boolean): TextureAsset {
        val list = asset.layers.toMutableList()
        val idx = list.indexOfFirst { it.id == layerId }
        if (idx < 0) return asset
        val tgt = if (moveUp) idx - 1 else idx + 1
        if (tgt !in list.indices) return asset
        val item = list.removeAt(idx)
        list.add(tgt, item)
        return recomposite(asset.copy(layers = list))
    }

    fun updateLayer(asset: TextureAsset, layerId: String, fn: (TextureLayer) -> TextureLayer): TextureAsset {
        val next = asset.layers.map { if (it.id == layerId) fn(it) else it }
        return recomposite(asset.copy(layers = next))
    }

    fun mergeLayerDown(asset: TextureAsset, layerId: String): TextureAsset {
        val list = asset.layers.toMutableList()
        val idx = list.indexOfFirst { it.id == layerId }
        if (idx < 0 || idx + 1 >= list.size) return asset
        val upper = list[idx]
        val lower = list[idx + 1]
        val mergedPx = compositePair(lower, upper, asset.width * asset.height)
        list[idx + 1] = lower.copy(pixelsArgb = mergedPx)
        list.removeAt(idx)
        return recomposite(asset.copy(layers = list, activeLayerId = list[idx].id))
    }

    fun flattenAllLayers(asset: TextureAsset): TextureAsset {
        val flat = asset.flattenedArgb.copyOf()
        val single = TextureLayer(
            name = "Flattened",
            width = asset.width,
            height = asset.height,
            pixelsArgb = flat
        )
        return asset.copy(layers = listOf(single), activeLayerId = single.id, revision = asset.revision + 1L)
    }

    fun createLayerGroup(asset: TextureAsset, groupName: String, layerIds: Set<String>): TextureAsset {
        val grp = TextureLayerGroup("tgrp_${UUID.randomUUID().toString().take(6)}", groupName.ifBlank { "Group" })
        val nextLayers = asset.layers.map { if (it.id in layerIds) it.copy(groupId = grp.id) else it }
        return recomposite(asset.copy(groups = asset.groups + grp, layers = nextLayers))
    }

    fun attachOrClearMask(asset: TextureAsset, layerId: String, create: Boolean, defaultAlpha: Byte = (-1).toByte()): TextureAsset {
        val next = asset.layers.map { l ->
            if (l.id != layerId) l
            else l.copy(maskAlpha = if (create) ByteArray(l.width * l.height) { defaultAlpha } else null)
        }
        return recomposite(asset.copy(layers = next))
    }

    /**
     * Recomposites bottom-to-top layers (layers[last] is bottom, layers[0] is top).
     */
    fun recomposite(asset: TextureAsset): TextureAsset {
        val n = asset.width * asset.height
        val out = IntArray(n) { 0x00000000 }
        val groupMap = asset.groups.associateBy { it.id }

        // Iterate from bottom (lastIndex) to top (0)
        for (li in asset.layers.lastIndex downTo 0) {
            val layer = asset.layers[li]
            if (!layer.isVisible || layer.opacity <= 0.001f) continue
            val grp = layer.groupId?.let { groupMap[it] }
            if (grp != null && !grp.isVisible) continue
            val effOpacity = (layer.opacity * (grp?.opacity ?: 1f)).coerceIn(0f, 1f)
            blendLayerInto(out, layer, effOpacity, n)
        }
        return asset.copy(flattenedArgb = out, revision = asset.revision + 1L)
    }

    private fun compositePair(lower: TextureLayer, upper: TextureLayer, n: Int): IntArray {
        val buf = lower.pixelsArgb.copyOf()
        if (upper.isVisible && upper.opacity > 0.001f) {
            blendLayerInto(buf, upper, upper.opacity, n)
        }
        return buf
    }

    private fun blendLayerInto(dst: IntArray, layer: TextureLayer, opacity: Float, n: Int) {
        val src = layer.pixelsArgb
        val mask = layer.maskAlpha
        val limit = minOf(n, dst.size, src.size)
        for (i in 0 until limit) {
            val sp = src[i]
            val maskFactor = if (mask != null && i < mask.size) (mask[i].toInt() and 0xFF) / 255f else 1f
            val sa = (((sp ushr 24) and 0xFF) / 255f) * opacity * maskFactor
            if (sa <= 0.002f) continue

            val dp = dst[i]
            val da = ((dp ushr 24) and 0xFF) / 255f
            val sr = ((sp ushr 16) and 0xFF) / 255f
            val sg = ((sp ushr 8) and 0xFF) / 255f
            val sb = (sp and 0xFF) / 255f

            if (da <= 0.001f || layer.blendMode == TextureBlendMode.NORMAL) {
                val outA = sa + da * (1f - sa)
                if (outA <= 1e-4f) continue
                val dr = ((dp ushr 16) and 0xFF) / 255f
                val dg = ((dp ushr 8) and 0xFF) / 255f
                val db = (dp and 0xFF) / 255f
                val rr = (sr * sa + dr * da * (1f - sa)) / outA
                val rg = (sg * sa + dg * da * (1f - sa)) / outA
                val rb = (sb * sa + db * da * (1f - sa)) / outA
                dst[i] = packArgb(rr, rg, rb, outA)
            } else {
                val dr = ((dp ushr 16) and 0xFF) / 255f
                val dg = ((dp ushr 8) and 0xFF) / 255f
                val db = (dp and 0xFF) / 255f
                val (br, bg, bb) = blendRgb(dr, dg, db, sr, sg, sb, layer.blendMode)
                val outA = sa + da * (1f - sa)
                val rr = dr + (br - dr) * sa
                val rg = dg + (bg - dg) * sa
                val rb = db + (bb - db) * sa
                dst[i] = packArgb(rr, rg, rb, outA)
            }
        }
    }

    internal fun blendRgb(
        dr: Float, dg: Float, db: Float,
        sr: Float, sg: Float, sb: Float,
        mode: TextureBlendMode
    ): Triple<Float, Float, Float> = when (mode) {
        TextureBlendMode.NORMAL -> Triple(sr, sg, sb)
        TextureBlendMode.MULTIPLY -> Triple(dr * sr, dg * sg, db * sb)
        TextureBlendMode.SCREEN -> Triple(1f - (1f - dr) * (1f - sr), 1f - (1f - dg) * (1f - sg), 1f - (1f - db) * (1f - sb))
        TextureBlendMode.ADD -> Triple((dr + sr).coerceIn(0f, 1f), (dg + sg).coerceIn(0f, 1f), (db + sb).coerceIn(0f, 1f))
        TextureBlendMode.SUBTRACT -> Triple((dr - sr).coerceIn(0f, 1f), (dg - sg).coerceIn(0f, 1f), (db - sb).coerceIn(0f, 1f))
        TextureBlendMode.OVERLAY -> Triple(
            if (dr < 0.5f) 2f * dr * sr else 1f - 2f * (1f - dr) * (1f - sr),
            if (dg < 0.5f) 2f * dg * sg else 1f - 2f * (1f - dg) * (1f - sg),
            if (db < 0.5f) 2f * db * sb else 1f - 2f * (1f - db) * (1f - sb)
        )
        TextureBlendMode.SOFT_LIGHT -> Triple(
            ((1f - 2f * sr) * dr * dr + 2f * sr * dr).coerceIn(0f, 1f),
            ((1f - 2f * sg) * dg * dg + 2f * sg * dg).coerceIn(0f, 1f),
            ((1f - 2f * sb) * db * db + 2f * sb * db).coerceIn(0f, 1f)
        )
    }

    private fun packArgb(r: Float, g: Float, b: Float, a: Float): Int {
        val ai = (a.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

object Texture2DEditorEngine {

    fun adjustColor(
        asset: TextureAsset,
        brightness: Float = 0f,     // -0.5..0.5
        contrast: Float = 1f,       // 0.2..2.0
        saturation: Float = 1f,     // 0.0..2.0
        hueShiftDeg: Float = 0f     // -180..180
    ): TextureAsset {
        val activeId = asset.activeLayerId ?: asset.layers.firstOrNull()?.id ?: return asset
        return TextureLayerEngine.updateLayer(asset, activeId) { layer ->
            val out = IntArray(layer.pixelsArgb.size)
            val hueShift = hueShiftDeg / 360f
            for (i in layer.pixelsArgb.indices) {
                val c = layer.pixelsArgb[i]
                val a = c and 0xFF000000.toInt()
                var r = (((c ushr 16) and 0xFF) / 255f - 0.5f) * contrast + 0.5f + brightness
                var g = (((c ushr 8) and 0xFF) / 255f - 0.5f) * contrast + 0.5f + brightness
                var b = ((c and 0xFF) / 255f - 0.5f) * contrast + 0.5f + brightness
                r = r.coerceIn(0f, 1f); g = g.coerceIn(0f, 1f); b = b.coerceIn(0f, 1f)

                if (abs(saturation - 1f) > 1e-3f || abs(hueShift) > 1e-3f) {
                    val (h, s, v) = rgbToHsv(r, g, b)
                    val (nr, ng, nb) = hsvToRgb((h + hueShift).mod(1f), (s * saturation).coerceIn(0f, 1f), v)
                    r = nr; g = ng; b = nb
                }
                val ri = (r * 255f).roundToInt().coerceIn(0, 255)
                val gi = (g * 255f).roundToInt().coerceIn(0, 255)
                val bi = (b * 255f).roundToInt().coerceIn(0, 255)
                out[i] = a or (ri shl 16) or (gi shl 8) or bi
            }
            layer.copy(pixelsArgb = out)
        }
    }

    fun invertColors(asset: TextureAsset): TextureAsset {
        val activeId = asset.activeLayerId ?: asset.layers.firstOrNull()?.id ?: return asset
        return TextureLayerEngine.updateLayer(asset, activeId) { layer ->
            val out = IntArray(layer.pixelsArgb.size) { i ->
                val c = layer.pixelsArgb[i]
                val a = c and 0xFF000000.toInt()
                val r = 255 - ((c ushr 16) and 0xFF)
                val g = 255 - ((c ushr 8) and 0xFF)
                val b = 255 - (c and 0xFF)
                a or (r shl 16) or (g shl 8) or b
            }
            layer.copy(pixelsArgb = out)
        }
    }

    fun applyBoxBlur(asset: TextureAsset, radius: Int = 2): TextureAsset {
        val activeId = asset.activeLayerId ?: asset.layers.firstOrNull()?.id ?: return asset
        val rad = radius.coerceIn(1, 6)
        return TextureLayerEngine.updateLayer(asset, activeId) { layer ->
            val w = layer.width; val h = layer.height
            val src = layer.pixelsArgb
            val out = IntArray(src.size)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var r = 0; var g = 0; var b = 0; var a = 0; var cnt = 0
                    for (ky in -rad..rad) {
                        val sy = (y + ky).coerceIn(0, h - 1)
                        for (kx in -rad..rad) {
                            val sx = (x + kx).coerceIn(0, w - 1)
                            val c = src[sy * w + sx]
                            a += (c ushr 24) and 0xFF
                            r += (c ushr 16) and 0xFF
                            g += (c ushr 8) and 0xFF
                            b += c and 0xFF
                            cnt++
                        }
                    }
                    out[y * w + x] = ((a / cnt) shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (b / cnt)
                }
            }
            layer.copy(pixelsArgb = out)
        }
    }

    fun applySharpen(asset: TextureAsset, amount: Float = 0.7f): TextureAsset {
        val activeId = asset.activeLayerId ?: asset.layers.firstOrNull()?.id ?: return asset
        val k = amount.coerceIn(0.1f, 2f)
        return TextureLayerEngine.updateLayer(asset, activeId) { layer ->
            val w = layer.width; val h = layer.height
            val src = layer.pixelsArgb
            val out = IntArray(src.size)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val center = src[y * w + x]
                    val left = src[y * w + (x - 1).coerceAtLeast(0)]
                    val right = src[y * w + (x + 1).coerceAtMost(w - 1)]
                    val up = src[(y - 1).coerceAtLeast(0) * w + x]
                    val down = src[(y + 1).coerceAtMost(h - 1) * w + x]
                    fun sh(shift: Int): Int {
                        val c = (center ushr shift) and 0xFF
                        val avg = (((left ushr shift) and 0xFF) + ((right ushr shift) and 0xFF) +
                            ((up ushr shift) and 0xFF) + ((down ushr shift) and 0xFF)) * 0.25f
                        return (c + (c - avg) * k).roundToInt().coerceIn(0, 255)
                    }
                    out[y * w + x] = (center and 0xFF000000.toInt()) or (sh(16) shl 16) or (sh(8) shl 8) or sh(0)
                }
            }
            layer.copy(pixelsArgb = out)
        }
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val max = maxOf(r, g, b); val min = minOf(r, g, b)
        val d = max - min
        val h = when {
            d <= 1e-5f -> 0f
            max == r -> ((g - b) / d + (if (g < b) 6f else 0f)) / 6f
            max == g -> ((b - r) / d + 2f) / 6f
            else -> ((r - g) / d + 4f) / 6f
        }
        val s = if (max <= 1e-5f) 0f else d / max
        return Triple(h, s, max)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): Triple<Float, Float, Float> {
        val i = floor(h * 6f).toInt()
        val f = h * 6f - i
        val p = v * (1f - s)
        val q = v * (1f - f * s)
        val t = v * (1f - (1f - f) * s)
        return when (i % 6) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
    }
}

/**
 * Tile / dirty-region undo manager so paint strokes never store full-scene copies.
 */
class TexturePaintUndoStack(private val maxSteps: Int = 24) {
    data class TilePatch(
        val textureId: String,
        val layerId: String,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val beforePixels: IntArray,
        val afterPixels: IntArray
    )

    private val undo = ArrayDeque<TilePatch>()
    private val redo = ArrayDeque<TilePatch>()

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun recordPatch(patch: TilePatch) {
        if (patch.width <= 0 || patch.height <= 0) return
        if (undo.size >= maxSteps) undo.removeFirst()
        undo.addLast(patch)
        redo.clear()
    }

    fun popUndo(currentTextures: List<TextureAsset>): List<TextureAsset>? {
        val p = undo.removeLastOrNull() ?: return null
        redo.addLast(p)
        return applyPatchPixels(currentTextures, p, useAfter = false)
    }

    fun popRedo(currentTextures: List<TextureAsset>): List<TextureAsset>? {
        val p = redo.removeLastOrNull() ?: return null
        undo.addLast(p)
        return applyPatchPixels(currentTextures, p, useAfter = true)
    }

    fun clear() {
        undo.clear()
        redo.clear()
    }

    private fun applyPatchPixels(textures: List<TextureAsset>, patch: TilePatch, useAfter: Boolean): List<TextureAsset> {
        val srcRect = if (useAfter) patch.afterPixels else patch.beforePixels
        return textures.map { tex ->
            if (tex.id != patch.textureId) tex
            else {
                val nextLayers = tex.layers.map { l ->
                    if (l.id != patch.layerId) l
                    else {
                        val copy = l.pixelsArgb.copyOf()
                        for (row in 0 until patch.height) {
                            val dy = patch.y + row
                            if (dy in 0 until l.height) {
                                for (col in 0 until patch.width) {
                                    val dx = patch.x + col
                                    if (dx in 0 until l.width) {
                                        copy[dy * l.width + dx] = srcRect[row * patch.width + col]
                                    }
                                }
                            }
                        }
                        l.copy(pixelsArgb = copy)
                    }
                }
                TextureLayerEngine.recomposite(tex.copy(layers = nextLayers))
            }
        }
    }
}
