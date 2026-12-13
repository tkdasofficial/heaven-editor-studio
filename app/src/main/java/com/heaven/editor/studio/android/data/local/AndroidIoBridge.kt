package com.heaven.editor.studio.android.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs2d.PlatformRasterCodecHook
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Android platform adapter connecting Android Bitmap, PdfRenderer, and MediaMetadataRetriever
 * to the pure-JVM UniversalFileEngine codecs without leaking Android classes into core I/O.
 */
class AndroidPlatformIoHook(private val context: Context) : PlatformRasterCodecHook {

    override fun decodeStandardRaster(bytes: ByteArray, format: FileFormatId): UniversalRasterImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= 2048) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return try {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            UniversalRasterImage(bmp.width, bmp.height, pixels, hasAlpha = bmp.hasAlpha(), sourceFormat = format)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    override fun encodeStandardRaster(image: UniversalRasterImage, format: FileFormatId, quality: Int): ByteArray? {
        val bmp = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        return try {
            bmp.setPixels(image.argbPixels, 0, image.width, 0, 0, image.width, image.height)
            val baos = ByteArrayOutputStream()
            val compressFmt = when (format) {
                FileFormatId.JPG -> Bitmap.CompressFormat.JPEG
                FileFormatId.WEBP -> {
                    @Suppress("DEPRECATION")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                }
                else -> Bitmap.CompressFormat.PNG
            }
            if (!bmp.compress(compressFmt, quality.coerceIn(1, 100), baos)) return null
            baos.toByteArray()
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    override fun renderPdfFirstPage(bytes: ByteArray): UniversalRasterImage? {
        val tmp = File.createTempFile("hs_ai_preview_", ".pdf", context.cacheDir)
        return try {
            tmp.writeBytes(bytes)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val w = page.width.coerceIn(64, 1536)
                        val h = page.height.coerceIn(64, 1536)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val px = IntArray(w * h)
                            bmp.getPixels(px, 0, w, 0, 0, w, h)
                            UniversalRasterImage(w, h, px, hasAlpha = false, sourceFormat = FileFormatId.AI)
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    override fun renderProjectComposition(doc: ProjectDocument, options: ExportOptions2D): UniversalRasterImage? {
        return Canvas2DCompositionRenderer.renderToUniversalImage(
            doc = doc,
            options = options,
            filesDir = context.filesDir,
            folderStorageManager = ProjectFolderStorageRegistry.getInstance(context)
        )
    }

    fun inspectMediaWithAndroid(format: FileFormatId, bytes: ByteArray, fileName: String): MediaAssetInfo? {
        val tmp = File.createTempFile("hs_media_", ".${format.primaryExtension}", context.cacheDir)
        val mmr = MediaMetadataRetriever()
        return try {
            tmp.writeBytes(bytes)
            mmr.setDataSource(tmp.absolutePath)
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val br = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
            val thumbBmp = if (format.category == IoAssetCategory.VIDEO) {
                runCatching { mmr.getFrameAtTime(0L) }.getOrNull()
            } else null
            val thumb = thumbBmp?.let { b ->
                val scaled = Bitmap.createScaledBitmap(b, b.width.coerceAtMost(512), b.height.coerceAtMost(512), true)
                val sw = scaled.width
                val sh = scaled.height
                val px = IntArray(sw * sh)
                scaled.getPixels(px, 0, sw, 0, 0, sw, sh)
                if (scaled !== b && !b.isRecycled) b.recycle()
                if (!scaled.isRecycled) scaled.recycle()
                UniversalRasterImage(sw, sh, px, hasAlpha = false)
            }
            MediaAssetInfo(
                format = format, fileName = fileName, durationMs = dur,
                width = w, height = h, bitrateBps = br,
                codecSummary = "${format.label} (${w ?: "-"}x${h ?: "-"})",
                previewImage = thumb
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
            runCatching { tmp.delete() }
        }
    }
}
