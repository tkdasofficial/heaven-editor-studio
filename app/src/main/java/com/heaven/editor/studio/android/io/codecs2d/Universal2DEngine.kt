package com.heaven.editor.studio.android.io.codecs2d

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.*
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Callback interface separating Android Bitmap/PDF codecs from pure-JVM 2D logic.
 */
interface PlatformRasterCodecHook {
    fun decodeStandardRaster(bytes: ByteArray, format: FileFormatId): UniversalRasterImage?
    fun encodeStandardRaster(image: UniversalRasterImage, format: FileFormatId, quality: Int): ByteArray?
    fun renderPdfFirstPage(bytes: ByteArray): UniversalRasterImage? = null
    fun renderProjectComposition(doc: ProjectDocument, options: ExportOptions2D): UniversalRasterImage? = null
}

/**
 * Unified 2D import/export engine supporting PNG, JPG/JPEG, WebP, BMP, TIFF, GIF,
 * SVG, ICO, EXR, HDR, PSD, and AI while preserving layers, vectors, and animation frames.
 */
object Universal2DEngine {

    fun importDocument2D(
        format: FileFormatId,
        bytes: ByteArray,
        fileName: String,
        hook: PlatformRasterCodecHook? = null
    ): UniversalDocument2D {
        return when (format) {
            FileFormatId.SVG -> SvgAiGifCodec.importSvg(bytes, fileName)
            FileFormatId.GIF -> SvgAiGifCodec.decodeGif(bytes, fileName)
            FileFormatId.PSD -> RasterHdrPsdCodec.decodePsd(bytes, fileName)
            FileFormatId.AI -> SvgAiGifCodec.inspectAi(bytes, fileName) { b -> hook?.renderPdfFirstPage(b) }
            FileFormatId.BMP -> wrapSingleRaster(RasterHdrPsdCodec.decodeBmp(bytes), fileName, format)
            FileFormatId.TIFF -> wrapSingleRaster(RasterHdrPsdCodec.decodeTiff(bytes), fileName, format)
            FileFormatId.HDR -> wrapSingleRaster(RasterHdrPsdCodec.decodeHdr(bytes), fileName, format)
            FileFormatId.EXR -> wrapSingleRaster(RasterHdrPsdCodec.decodeExr(bytes), fileName, format)
            FileFormatId.ICO -> {
                val decoded = RasterHdrPsdCodec.decodeIco(bytes) { pngBytes ->
                    hook?.decodeStandardRaster(pngBytes, FileFormatId.PNG)
                }
                wrapSingleRaster(decoded, fileName, format)
            }
            FileFormatId.PNG, FileFormatId.JPG, FileFormatId.WEBP -> {
                val decoded = hook?.decodeStandardRaster(bytes, format)
                    ?: throw IllegalStateException("${format.label} decoder requires Android Bitmap runtime.")
                wrapSingleRaster(decoded, fileName, format)
            }
            else -> throw IllegalArgumentException("Format '${format.label}' is not a 2D image/vector format.")
        }
    }

    fun toProjectDocument(
        doc2D: UniversalDocument2D,
        projectName: String,
        replaceExistingId: String? = null,
        saveRasterLayerAsset: (layerId: String, image: UniversalRasterImage) -> String
    ): ProjectDocument {
        val now = System.currentTimeMillis()
        val targetId = replaceExistingId ?: UUID.randomUUID().toString()
        val maxDim = 2048
        val isMultiFrame = doc2D.frames.size > 1

        val outFrames = doc2D.frames.mapIndexed { fIdx, uf ->
            val outLayers = uf.layers.mapIndexed { lIdx, ul ->
                val shapes = ArrayList<ShapeElement2D>()
                val paths = ArrayList<BezierPath2D>()
                val texts = ArrayList<TextElement2D>()
                val images = ArrayList<RasterImageElement2D>()

                ul.vectors.forEachIndexed { vIdx, vec ->
                    when (vec.kind) {
                        "rect" -> shapes += ShapeElement2D(
                            id = "${vec.id}_$vIdx",
                            kind = ShapeKind2D.RECTANGLE,
                            x = vec.x, y = vec.y, width = vec.width.coerceAtLeast(2f), height = vec.height.coerceAtLeast(2f),
                            rotationDeg = vec.rotationDeg,
                            fillArgb = vec.fillArgb ?: 0x00000000L,
                            strokeArgb = vec.strokeArgb ?: 0xFFE6EDF3L,
                            strokeWidth = if (vec.strokeArgb != null) vec.strokeWidth else 0f,
                            cornerRadius = vec.cornerRadius,
                            opacity = vec.opacity
                        )
                        "ellipse" -> shapes += ShapeElement2D(
                            id = "${vec.id}_$vIdx",
                            kind = ShapeKind2D.ELLIPSE,
                            x = vec.x, y = vec.y, width = vec.width.coerceAtLeast(2f), height = vec.height.coerceAtLeast(2f),
                            fillArgb = vec.fillArgb ?: 0x00000000L,
                            strokeArgb = vec.strokeArgb ?: 0xFFE6EDF3L,
                            strokeWidth = if (vec.strokeArgb != null) vec.strokeWidth else 0f,
                            opacity = vec.opacity
                        )
                        "line" -> if (vec.points.size >= 2) {
                            val p0 = vec.points.first(); val p1 = vec.points.last()
                            shapes += ShapeElement2D(
                                id = "${vec.id}_$vIdx",
                                kind = ShapeKind2D.LINE,
                                x = p0.first, y = p0.second,
                                width = p1.first - p0.first, height = p1.second - p0.second,
                                fillArgb = 0x00000000L,
                                strokeArgb = vec.strokeArgb ?: 0xFFE6EDF3L,
                                strokeWidth = vec.strokeWidth,
                                opacity = vec.opacity
                            )
                        }
                        "text" -> texts += TextElement2D(
                            id = "${vec.id}_$vIdx",
                            text = vec.text.orEmpty(),
                            x = vec.x, y = vec.y,
                            fontSizeSp = vec.fontSize,
                            colorArgb = vec.fillArgb ?: 0xFFE6EDF3L
                        )
                        else -> if (vec.points.isNotEmpty()) {
                            paths += BezierPath2D(
                                id = "${vec.id}_$vIdx",
                                nodes = vec.points.map { Point2D(it.first, it.second) },
                                nodeType = BezierNodeType.CORNER,
                                closed = vec.closed,
                                strokeArgb = vec.strokeArgb ?: 0xFF38BDF8L,
                                fillArgb = vec.fillArgb,
                                strokeWidth = vec.strokeWidth
                            )
                        }
                    }
                }

                ul.raster?.let { rawImg ->
                    val normalized = normalizeMaxDimension(rawImg, maxDim)
                    val savedPath = saveRasterLayerAsset("${uf.id}_${ul.id}", normalized)
                    images += RasterImageElement2D(
                        id = "img_${fIdx}_${lIdx}",
                        label = ul.name,
                        filePath = savedPath,
                        x = ul.offsetX.toFloat(),
                        y = ul.offsetY.toFloat(),
                        width = normalized.width.toFloat(),
                        height = normalized.height.toFloat(),
                        opacity = ul.opacity
                    )
                }

                Layer2D(
                    id = ul.id,
                    name = ul.name,
                    isVisible = ul.visible,
                    opacity = ul.opacity,
                    blendMode = runCatching { BlendMode2D.valueOf(ul.blendMode) }.getOrDefault(BlendMode2D.NORMAL),
                    shapes = shapes,
                    paths = paths,
                    texts = texts,
                    images = images
                )
            }.ifEmpty { listOf(Layer2D("layer_1", "Layer 1")) }

            Frame2D(uf.id, uf.name, uf.durationMs, outLayers)
        }.ifEmpty { Workspace2DDocument().frames }

        val w = doc2D.width.coerceIn(16, maxDim)
        val h = doc2D.height.coerceIn(16, maxDim)
        val orientation = when {
            w > h -> CanvasOrientation.LANDSCAPE
            h > w -> CanvasOrientation.PORTRAIT
            else -> CanvasOrientation.SQUARE
        }
        return ProjectDocument(
            metadata = ProjectMetadata(
                id = targetId,
                name = projectName,
                type = if (isMultiFrame) ProjectType.ANIMATION_2D else ProjectType.DESIGN_2D,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now,
                summaryDims = "${w}×${h}",
                itemCount = outFrames.sumOf { it.layers.size }
            ),
            canvas2D = Canvas2DConfig(
                widthPx = w,
                heightPx = h,
                orientation = orientation,
                dpi = doc2D.dpi,
                backgroundMode = CanvasBackgroundMode.TRANSPARENT_CHECKER,
                colorMode = doc2D.colorMode
            ),
            state2D = Workspace2DDocument(
                frames = outFrames,
                activeLayerId = outFrames.first().layers.first().id,
                showGrid = false
            )
        )
    }

    fun export2D(
        doc: ProjectDocument,
        format: FileFormatId,
        baseName: String,
        options: ExportOptions2D = ExportOptions2D(),
        hook: PlatformRasterCodecHook? = null
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { doc.metadata.name.ifBlank { "heaven_2d" } }
        if (format == FileFormatId.SVG) {
            return UniversalExportOutput(FileFormatId.SVG, "$cleanBase.svg", SvgAiGifCodec.exportProjectSvg(doc, options))
        }

        val renderedBase = hook?.renderProjectComposition(doc, options) ?: renderPureFallbackComposition(doc, options)
        val scale = (options.scalePercent / 100f).coerceIn(0.1f, 4f)
        val targetW = (renderedBase.width * scale).roundToInt().coerceAtLeast(16)
        val targetH = (renderedBase.height * scale).roundToInt().coerceAtLeast(16)
        val scaledImg = TextureAndMaterialSystem.resizeBilinearArgb(renderedBase, targetW, targetH)

        val bytes = when (format) {
            FileFormatId.BMP -> RasterHdrPsdCodec.encodeBmp(scaledImg)
            FileFormatId.TIFF -> RasterHdrPsdCodec.encodeTiff(scaledImg)
            FileFormatId.HDR -> RasterHdrPsdCodec.encodeHdr(scaledImg)
            FileFormatId.EXR -> RasterHdrPsdCodec.encodeExr(scaledImg)
            FileFormatId.ICO -> {
                val pngSub = hook?.encodeStandardRaster(TextureAndMaterialSystem.resizeBilinearArgb(scaledImg, minOf(targetW, 256), minOf(targetH, 256)), FileFormatId.PNG, 100)
                RasterHdrPsdCodec.encodeIco(scaledImg, pngSub)
            }
            FileFormatId.PSD -> {
                val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex) ?: doc.state2D.frames.firstOrNull()
                val layers = frame?.layers.orEmpty().mapIndexed { idx, l ->
                    val singleLayerDoc = doc.copy(
                        state2D = doc.state2D.copy(
                            frames = listOf(Frame2D(frame!!.id, frame.name, frame.durationMs, listOf(l))),
                            currentFrameIndex = 0
                        )
                    )
                    val layerRaster = hook?.renderProjectComposition(singleLayerDoc, options.copy(transparentBackground = true))
                        ?: scaledImg
                    UniversalLayer2D(l.id, l.name, l.isVisible, l.opacity, l.blendMode.name, raster = layerRaster)
                }
                RasterHdrPsdCodec.encodePsd(UniversalDocument2D(FileFormatId.PSD, cleanBase, targetW, targetH, frames = listOf(UniversalFrame2D("f1", "Frame 1", layers = layers))))
            }
            FileFormatId.GIF -> {
                val framePairs = if (options.activeFrameOnly || doc.state2D.frames.size <= 1) {
                    listOf(scaledImg to (doc.state2D.frames.firstOrNull()?.durationMs ?: 100))
                } else {
                    doc.state2D.frames.mapIndexed { idx, fr ->
                        val fDoc = doc.copy(state2D = doc.state2D.copy(currentFrameIndex = idx))
                        val fImg = hook?.renderProjectComposition(fDoc, options) ?: renderPureFallbackComposition(fDoc, options)
                        TextureAndMaterialSystem.resizeBilinearArgb(fImg, targetW, targetH) to fr.durationMs
                    }
                }
                SvgAiGifCodec.encodeAnimatedGif(framePairs)
            }
            FileFormatId.PNG, FileFormatId.JPG, FileFormatId.WEBP -> {
                hook?.encodeStandardRaster(scaledImg, format, options.quality)
                    ?: throw IllegalStateException("${format.label} encoding requires Android Bitmap runtime.")
            }
            else -> throw IllegalArgumentException("Export to ${format.label} is not supported.")
        }
        return UniversalExportOutput(format, "$cleanBase.${format.primaryExtension}", bytes)
    }

    private fun wrapSingleRaster(img: UniversalRasterImage, fileName: String, fmt: FileFormatId): UniversalDocument2D {
        return UniversalDocument2D(
            sourceFormat = fmt,
            name = fileName.substringBeforeLast('.', fileName),
            width = img.width,
            height = img.height,
            dpi = img.dpiX,
            hasAlpha = img.hasAlpha,
            bitDepthColorLabel(img),
            frames = listOf(UniversalFrame2D("frame_1", "Frame 1", layers = listOf(UniversalLayer2D("layer_1", "Imported ${fmt.primaryExtension.uppercase()}", raster = img))))
        )
    }

    private fun bitDepthColorLabel(img: UniversalRasterImage): String = "${img.colorSpaceLabel} (${img.bitDepth}-bit)"

    private fun normalizeMaxDimension(img: UniversalRasterImage, maxDim: Int): UniversalRasterImage {
        val longest = maxOf(img.width, img.height)
        if (longest <= maxDim) return img
        val factor = maxDim.toFloat() / longest
        val tw = (img.width * factor).roundToInt().coerceAtLeast(16)
        val th = (img.height * factor).roundToInt().coerceAtLeast(16)
        return TextureAndMaterialSystem.resizeBilinearArgb(img, tw, th)
    }

    private fun renderPureFallbackComposition(doc: ProjectDocument, options: ExportOptions2D): UniversalRasterImage {
        val w = doc.canvas2D.widthPx.coerceIn(16, 1024)
        val h = doc.canvas2D.heightPx.coerceIn(16, 1024)
        val bg = if (options.transparentBackground) 0x00000000 else options.backgroundArgb.toInt()
        val px = IntArray(w * h) { bg }
        return UniversalRasterImage(w, h, px, hasAlpha = options.transparentBackground)
    }
}
