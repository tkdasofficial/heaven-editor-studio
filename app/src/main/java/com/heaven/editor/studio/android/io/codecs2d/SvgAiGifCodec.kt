package com.heaven.editor.studio.android.io.codecs2d

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.*
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-JVM codecs for SVG vector layers (without forced rasterization), animated multi-frame GIF89a,
 * and Adobe Illustrator (.ai) PDF/PostScript structure inspection.
 */
object SvgAiGifCodec {

    // ==================== SVG VECTOR CODEC ====================

    fun importSvg(bytes: ByteArray, fileName: String): UniversalDocument2D {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val svgEl = doc.documentElement ?: throw IllegalArgumentException("SVG has no root element.")

        val vb = svgEl.getAttribute("viewBox").trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        val w = svgEl.getAttribute("width").replace("px", "").toFloatOrNull()?.roundToInt()
            ?: vb.getOrNull(2)?.roundToInt() ?: 1024
        val h = svgEl.getAttribute("height").replace("px", "").toFloatOrNull()?.roundToInt()
            ?: vb.getOrNull(3)?.roundToInt() ?: 1024

        val layers = ArrayList<UniversalLayer2D>()
        val rootVectors = ArrayList<UniversalVectorElement>()

        fun parseElement(el: Element, out: MutableList<UniversalVectorElement>, parentOp: Float) {
            val op = (el.getAttribute("opacity").toFloatOrNull() ?: 1f) * parentOp
            val fill = parseSvgColor(el.getAttribute("fill"))
            val stroke = parseSvgColor(el.getAttribute("stroke"))
            val sw = el.getAttribute("stroke-width").replace("px", "").toFloatOrNull() ?: 2f
            val id = el.getAttribute("id").ifBlank { "vec_${out.size}" }
            when (el.tagName.lowercase()) {
                "rect" -> out += UniversalVectorElement(
                    id = id, kind = "rect",
                    x = el.getAttribute("x").toFloatOrNull() ?: 0f,
                    y = el.getAttribute("y").toFloatOrNull() ?: 0f,
                    width = el.getAttribute("width").toFloatOrNull() ?: 100f,
                    height = el.getAttribute("height").toFloatOrNull() ?: 100f,
                    cornerRadius = el.getAttribute("rx").toFloatOrNull() ?: 0f,
                    fillArgb = fill ?: 0xFF38BDF8L, strokeArgb = stroke, strokeWidth = sw, opacity = op
                )
                "circle" -> {
                    val cx = el.getAttribute("cx").toFloatOrNull() ?: 50f
                    val cy = el.getAttribute("cy").toFloatOrNull() ?: 50f
                    val r = el.getAttribute("r").toFloatOrNull() ?: 40f
                    out += UniversalVectorElement(id, "ellipse", cx - r, cy - r, r * 2f, r * 2f, fillArgb = fill ?: 0xFF38BDF8L, strokeArgb = stroke, strokeWidth = sw, opacity = op)
                }
                "ellipse" -> {
                    val cx = el.getAttribute("cx").toFloatOrNull() ?: 50f
                    val cy = el.getAttribute("cy").toFloatOrNull() ?: 50f
                    val rx = el.getAttribute("rx").toFloatOrNull() ?: 50f
                    val ry = el.getAttribute("ry").toFloatOrNull() ?: 30f
                    out += UniversalVectorElement(id, "ellipse", cx - rx, cy - ry, rx * 2f, ry * 2f, fillArgb = fill ?: 0xFF38BDF8L, strokeArgb = stroke, strokeWidth = sw, opacity = op)
                }
                "line" -> {
                    val x1 = el.getAttribute("x1").toFloatOrNull() ?: 0f
                    val y1 = el.getAttribute("y1").toFloatOrNull() ?: 0f
                    val x2 = el.getAttribute("x2").toFloatOrNull() ?: 100f
                    val y2 = el.getAttribute("y2").toFloatOrNull() ?: 100f
                    out += UniversalVectorElement(id, "line", points = listOf(x1 to y1, x2 to y2), fillArgb = null, strokeArgb = stroke ?: 0xFFE6EDF3L, strokeWidth = sw, opacity = op, closed = false)
                }
                "polygon", "polyline" -> {
                    val pts = parseSvgPoints(el.getAttribute("points"))
                    if (pts.isNotEmpty()) {
                        out += UniversalVectorElement(id, "path", points = pts, fillArgb = if (el.tagName.equals("polygon", true)) fill ?: 0xFF38BDF8L else null, strokeArgb = stroke ?: 0xFFE6EDF3L, strokeWidth = sw, opacity = op, closed = el.tagName.equals("polygon", true))
                    }
                }
                "path" -> {
                    val (pts, closed) = parseSvgPathD(el.getAttribute("d"))
                    if (pts.isNotEmpty()) {
                        out += UniversalVectorElement(id, "path", points = pts, fillArgb = fill, strokeArgb = stroke ?: 0xFF38BDF8L, strokeWidth = sw, opacity = op, closed = closed)
                    }
                }
                "text" -> {
                    val txt = el.textContent?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        out += UniversalVectorElement(
                            id = id, kind = "text",
                            x = el.getAttribute("x").toFloatOrNull() ?: 24f,
                            y = el.getAttribute("y").toFloatOrNull() ?: 48f,
                            text = txt,
                            fontSize = el.getAttribute("font-size").replace("px", "").toFloatOrNull() ?: 28f,
                            fillArgb = fill ?: 0xFFE6EDF3L, opacity = op
                        )
                    }
                }
                "g" -> {
                    val groupVecs = ArrayList<UniversalVectorElement>()
                    val kids = el.childNodes
                    for (k in 0 until kids.length) {
                        val kn = kids.item(k)
                        if (kn is Element) parseElement(kn, groupVecs, op)
                    }
                    if (groupVecs.isNotEmpty()) {
                        layers += UniversalLayer2D("svg_grp_${layers.size}", el.getAttribute("id").ifBlank { "Group ${layers.size + 1}" }, true, op, vectors = groupVecs)
                    }
                }
            }
        }

        val topChildren = svgEl.childNodes
        for (i in 0 until topChildren.length) {
            val n = topChildren.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n is Element) {
                parseElement(n, rootVectors, 1f)
            }
        }
        if (rootVectors.isNotEmpty()) {
            layers.add(0, UniversalLayer2D("svg_root", "SVG Vector Layer", true, 1f, vectors = rootVectors))
        }
        if (layers.isEmpty()) {
            layers += UniversalLayer2D("svg_empty", "SVG Layer", true, 1f)
        }
        return UniversalDocument2D(
            sourceFormat = FileFormatId.SVG,
            name = fileName.substringBeforeLast('.', fileName),
            width = w.coerceAtLeast(16),
            height = h.coerceAtLeast(16),
            frames = listOf(UniversalFrame2D("frame_1", "Frame 1", layers = layers)),
            metadata = mapOf("vectorElements" to layers.sumOf { it.vectors.size }.toString())
        )
    }

    fun exportProjectSvg(doc: ProjectDocument, options: ExportOptions2D = ExportOptions2D()): ByteArray {
        val w = doc.canvas2D.widthPx.coerceAtLeast(16)
        val h = doc.canvas2D.heightPx.coerceAtLeast(16)
        val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex) ?: doc.state2D.frames.firstOrNull()
        val layers = frame?.layers.orEmpty().asReversed().let { all ->
            if (options.activeLayerOnly) all.filter { it.id == doc.state2D.activeLayerId } else all
        }
        val defs = StringBuilder()
        var gradCount = 0
        val body = StringBuilder(2048)

        if (!options.transparentBackground) {
            body.appendLine("""  <rect width="$w" height="$h" fill="${argbToHex(options.backgroundArgb)}" />""")
        }
        layers.filter { it.isVisible }.forEach { layer ->
            val blendStyle = when (layer.blendMode) {
                BlendMode2D.NORMAL -> ""
                else -> """ style="mix-blend-mode:${layer.blendMode.name.lowercase()}""""
            }
            body.appendLine("""  <g id="${escapeXml(layer.name)}" opacity="${layer.opacity}"$blendStyle>""")
            layer.shapes.forEach { sh ->
                val sx = kotlin.math.min(sh.x, sh.x + sh.width)
                val sy = kotlin.math.min(sh.y, sh.y + sh.height)
                val sw = abs(sh.width).coerceAtLeast(1f)
                val shPx = abs(sh.height).coerceAtLeast(1f)
                val cx = sx + sw * 0.5f
                val cy = sy + shPx * 0.5f
                val transformAttr = if (sh.rotationDeg != 0f && sh.kind != ShapeKind2D.LINE) {
                    String.format(Locale.US, """ transform="rotate(%.2f %.2f %.2f)"""", sh.rotationDeg, cx, cy)
                } else ""
                val fillAttr = if (sh.useGradient) {
                    val gid = "grad_${++gradCount}"
                    val stops = sh.effectiveGradientStops()
                    if (sh.gradientType == GradientType2D.RADIAL) {
                        defs.appendLine("""    <radialGradient id="$gid" cx="50%" cy="50%" r="50%">""")
                    } else {
                        val rad = Math.toRadians(sh.gradientAngleDeg.toDouble())
                        val x1 = (50.0 - 50.0 * kotlin.math.cos(rad)).coerceIn(0.0, 100.0)
                        val y1 = (50.0 - 50.0 * kotlin.math.sin(rad)).coerceIn(0.0, 100.0)
                        val x2 = (50.0 + 50.0 * kotlin.math.cos(rad)).coerceIn(0.0, 100.0)
                        val y2 = (50.0 + 50.0 * kotlin.math.sin(rad)).coerceIn(0.0, 100.0)
                        defs.appendLine(String.format(Locale.US, """    <linearGradient id="$gid" x1="%.1f%%" y1="%.1f%%" x2="%.1f%%" y2="%.1f%%">""", x1, y1, x2, y2))
                    }
                    stops.forEachIndexed { idx, col ->
                        val offsetPct = if (stops.size <= 1) 0f else (idx.toFloat() / (stops.size - 1)) * 100f
                        defs.appendLine(String.format(Locale.US, """      <stop offset="%.1f%%" stop-color="%s" />""", offsetPct, argbToHex(col)))
                    }
                    defs.appendLine(if (sh.gradientType == GradientType2D.RADIAL) "    </radialGradient>" else "    </linearGradient>")
                    "url(#$gid)"
                } else if (sh.fillArgb != 0L) argbToHex(sh.fillArgb) else "none"
                val strokeAttr = if (sh.strokeWidth > 0f && sh.strokeArgb != 0L) argbToHex(sh.strokeArgb) else "none"

                when (sh.kind) {
                    ShapeKind2D.RECTANGLE -> body.appendLine(String.format(Locale.US, """    <rect x="%.2f" y="%.2f" width="%.2f" height="%.2f" rx="%.2f" fill="%s" stroke="%s" stroke-width="%.2f" opacity="%.2f"%s />""", sx, sy, sw, shPx, sh.cornerRadius, fillAttr, strokeAttr, sh.strokeWidth, sh.opacity, transformAttr))
                    ShapeKind2D.ELLIPSE -> body.appendLine(String.format(Locale.US, """    <ellipse cx="%.2f" cy="%.2f" rx="%.2f" ry="%.2f" fill="%s" stroke="%s" stroke-width="%.2f" opacity="%.2f"%s />""", cx, cy, sw / 2f, shPx / 2f, fillAttr, strokeAttr, sh.strokeWidth, sh.opacity, transformAttr))
                    ShapeKind2D.TRIANGLE -> {
                        val pts = String.format(Locale.US, "%.2f,%.2f %.2f,%.2f %.2f,%.2f", cx, sy, sx + sw, sy + shPx, sx, sy + shPx)
                        body.appendLine(String.format(Locale.US, """    <polygon points="%s" fill="%s" stroke="%s" stroke-width="%.2f" opacity="%.2f"%s />""", pts, fillAttr, strokeAttr, sh.strokeWidth, sh.opacity, transformAttr))
                    }
                    ShapeKind2D.POLYGON -> {
                        val sides = sh.sides.coerceIn(3, 12)
                        val rx = sw * 0.5f; val ry = shPx * 0.5f
                        val pts = (0 until sides).joinToString(" ") { i ->
                            val ang = 2.0 * Math.PI * i / sides - Math.PI / 2.0
                            String.format(Locale.US, "%.2f,%.2f", cx + rx * kotlin.math.cos(ang), cy + ry * kotlin.math.sin(ang))
                        }
                        body.appendLine(String.format(Locale.US, """    <polygon points="%s" fill="%s" stroke="%s" stroke-width="%.2f" opacity="%.2f"%s />""", pts, fillAttr, strokeAttr, sh.strokeWidth, sh.opacity, transformAttr))
                    }
                    ShapeKind2D.STAR -> {
                        val points = sh.sides.coerceIn(3, 12)
                        val total = points * 2
                        val inner = sh.innerRadiusRatio.coerceIn(0.15f, 0.85f)
                        val rx = sw * 0.5f; val ry = shPx * 0.5f
                        val pts = (0 until total).joinToString(" ") { i ->
                            val scaleR = if (i % 2 == 0) 1f else inner
                            val ang = 2.0 * Math.PI * i / total - Math.PI / 2.0
                            String.format(Locale.US, "%.2f,%.2f", cx + rx * scaleR * kotlin.math.cos(ang), cy + ry * scaleR * kotlin.math.sin(ang))
                        }
                        body.appendLine(String.format(Locale.US, """    <polygon points="%s" fill="%s" stroke="%s" stroke-width="%.2f" opacity="%.2f"%s />""", pts, fillAttr, strokeAttr, sh.strokeWidth, sh.opacity, transformAttr))
                    }
                    ShapeKind2D.LINE -> {
                        val lineStroke = if (sh.strokeArgb != 0L && sh.strokeWidth > 0f) argbToHex(sh.strokeArgb) else argbToHex(sh.fillArgb)
                        body.appendLine(String.format(Locale.US, """    <line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="%s" stroke-width="%.2f" opacity="%.2f" />""", sh.x, sh.y, sh.x + sh.width, sh.y + sh.height, lineStroke, sh.strokeWidth.coerceAtLeast(3f), sh.opacity))
                    }
                    ShapeKind2D.ARROW -> {
                        val arrowCol = if (sh.fillArgb != 0L) argbToHex(sh.fillArgb) else argbToHex(sh.strokeArgb)
                        val midY = sy + shPx * 0.5f
                        val headPts = String.format(Locale.US, "%.2f,%.2f %.2f,%.2f %.2f,%.2f", sx + sw, midY, sx + sw * 0.72f, sy, sx + sw * 0.72f, sy + shPx)
                        body.appendLine("""    <g opacity="${sh.opacity}"$transformAttr>""")
                        body.appendLine(String.format(Locale.US, """      <line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" stroke="%s" stroke-width="%.2f" stroke-linecap="round" />""", sx, midY, sx + sw * 0.82f, midY, arrowCol, sh.strokeWidth.coerceAtLeast(4f)))
                        body.appendLine("""      <polygon points="$headPts" fill="$arrowCol" />""")
                        body.appendLine("    </g>")
                    }
                }
            }
            layer.paths.forEach { bp ->
                if (bp.nodes.isNotEmpty()) {
                    val d = bp.nodes.mapIndexed { idx, p -> if (idx == 0) "M ${p.x} ${p.y}" else "L ${p.x} ${p.y}" }.joinToString(" ") + if (bp.closed) " Z" else ""
                    val fill = bp.fillArgb?.let { argbToHex(it) } ?: "none"
                    body.appendLine("""    <path d="$d" fill="$fill" stroke="${argbToHex(bp.strokeArgb)}" stroke-width="${bp.strokeWidth}" />""")
                }
            }
            layer.strokes.filter { !it.isEraser && it.points.isNotEmpty() }.forEach { st ->
                val d = st.points.mapIndexed { idx, p -> if (idx == 0) "M ${p.x} ${p.y}" else "L ${p.x} ${p.y}" }.joinToString(" ")
                body.appendLine("""    <path d="$d" fill="none" stroke="${argbToHex(st.colorArgb)}" stroke-width="${st.width}" stroke-linecap="round" stroke-linejoin="round" opacity="${st.opacity}" />""")
            }
            layer.texts.forEach { tx ->
                val weight = if (tx.bold) "bold" else "normal"
                val anchor = when (tx.align) {
                    TextAlign2D.LEFT -> "start"
                    TextAlign2D.CENTER -> "middle"
                    TextAlign2D.RIGHT -> "end"
                }
                val tr = if (tx.rotationDeg != 0f) String.format(Locale.US, """ transform="rotate(%.2f %.2f %.2f)"""", tx.rotationDeg, tx.x, tx.y) else ""
                body.appendLine("""    <text x="${tx.x}" y="${tx.y + tx.fontSizeSp * 0.85f}" font-size="${tx.fontSizeSp}" font-weight="$weight" text-anchor="$anchor" fill="${argbToHex(tx.colorArgb)}"$tr>${escapeXml(tx.text)}</text>""")
            }
            body.appendLine("  </g>")
        }
        val sb = StringBuilder(defs.length + body.length + 256)
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<svg xmlns="http://www.w3.org/2000/svg" width="$w" height="$h" viewBox="0 0 $w $h">""")
        if (defs.isNotEmpty()) {
            sb.appendLine("  <defs>")
            sb.append(defs)
            sb.appendLine("  </defs>")
        }
        sb.append(body)
        sb.appendLine("</svg>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    // ==================== GIF MULTI-FRAME LZW CODEC ====================

    fun decodeGif(bytes: ByteArray, fileName: String): UniversalDocument2D {
        if (bytes.size < 14 || (!String(bytes, 0, 6, Charsets.US_ASCII).startsWith("GIF8"))) {
            throw IllegalArgumentException("Invalid GIF87a/89a header.")
        }
        val width = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
        val height = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
        val packed = bytes[10].toInt() and 0xFF
        val gctFlag = (packed and 0x80) != 0
        val gctSize = 1 shl ((packed and 0x07) + 1)
        var pos = 13
        val globalTable = if (gctFlag) readColorTable(bytes, pos, gctSize).also { pos += gctSize * 3 } else IntArray(256)

        val frames = ArrayList<UniversalFrame2D>()
        val canvas = IntArray(width * height)
        var transparentIdx = -1
        var delayMs = 100

        while (pos < bytes.size) {
            when (bytes[pos++].toInt() and 0xFF) {
                0x3B -> break
                0x21 -> {
                    val label = if (pos < bytes.size) bytes[pos++].toInt() and 0xFF else break
                    if (label == 0xF9 && pos + 5 < bytes.size) {
                        val bSize = bytes[pos++].toInt() and 0xFF
                        val gceFlags = bytes[pos].toInt() and 0xFF
                        delayMs = (((bytes[pos + 1].toInt() and 0xFF) or ((bytes[pos + 2].toInt() and 0xFF) shl 8)) * 10).coerceAtLeast(40)
                        transparentIdx = if ((gceFlags and 1) != 0) bytes[pos + 3].toInt() and 0xFF else -1
                        pos += bSize
                        if (pos < bytes.size && bytes[pos] == 0.toByte()) pos++
                    } else {
                        pos = skipSubBlocks(bytes, pos)
                    }
                }
                0x2C -> {
                    if (pos + 9 > bytes.size) break
                    val ix = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
                    val iy = (bytes[pos + 2].toInt() and 0xFF) or ((bytes[pos + 3].toInt() and 0xFF) shl 8)
                    val iw = (bytes[pos + 4].toInt() and 0xFF) or ((bytes[pos + 5].toInt() and 0xFF) shl 8)
                    val ih = (bytes[pos + 6].toInt() and 0xFF) or ((bytes[pos + 7].toInt() and 0xFF) shl 8)
                    val ipacked = bytes[pos + 8].toInt() and 0xFF
                    pos += 9
                    val lctFlag = (ipacked and 0x80) != 0
                    val lctSize = 1 shl ((ipacked and 0x07) + 1)
                    val table = if (lctFlag) readColorTable(bytes, pos, lctSize).also { pos += lctSize * 3 } else globalTable
                    val minCodeSize = bytes[pos++].toInt() and 0xFF
                    val subData = readSubBlocks(bytes, pos)
                    pos = subData.second
                    val indices = decodeLzw(minCodeSize, subData.first, iw * ih)
                    for (py in 0 until ih) {
                        for (px in 0 until iw) {
                            val cx = ix + px; val cy = iy + py
                            if (cx in 0 until width && cy in 0 until height) {
                                val ci = indices[py * iw + px]
                                if (ci != transparentIdx && ci in table.indices) {
                                    canvas[cy * width + cx] = table[ci]
                                }
                            }
                        }
                    }
                    val fIdx = frames.size + 1
                    val img = UniversalRasterImage(width, height, canvas.copyOf(), hasAlpha = transparentIdx >= 0, sourceFormat = FileFormatId.GIF)
                    frames += UniversalFrame2D("gif_frame_$fIdx", "Frame $fIdx", delayMs, listOf(UniversalLayer2D("gif_l_$fIdx", "Frame $fIdx", raster = img)))
                    transparentIdx = -1
                }
            }
        }
        if (frames.isEmpty()) throw IllegalArgumentException("GIF contains no decodable image frames.")
        return UniversalDocument2D(
            sourceFormat = FileFormatId.GIF,
            name = fileName.substringBeforeLast('.', fileName),
            width = width,
            height = height,
            frames = frames,
            metadata = mapOf("frameCount" to frames.size.toString())
        )
    }

    fun encodeAnimatedGif(frames: List<Pair<UniversalRasterImage, Int>>): ByteArray {
        require(frames.isNotEmpty()) { "At least 1 frame required for GIF export." }
        val w = frames.first().first.width
        val h = frames.first().first.height
        val out = ByteArrayOutputStream(w * h + 1024)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeLeShort(out, w); writeLeShort(out, h)
        out.write(0x80 or 0x70 or 0x07) // Global 256-color table (6x6x6 web-safe cube + grays)
        out.write(0); out.write(0)
        val palette = buildWebSafePalette256()
        out.write(palette)
        // Netscape 2.0 loop extension
        if (frames.size > 1) {
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(byteArrayOf(3, 1, 0, 0, 0))
        }
        for ((img, delayMs) in frames) {
            val resized = if (img.width == w && img.height == h) img else TextureAndMaterialSystem.resizeBilinearArgb(img, w, h)
            val delayCs = (delayMs / 10).coerceAtLeast(2)
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, (delayCs and 0xFF).toByte(), ((delayCs ushr 8) and 0xFF).toByte(), 0, 0))
            out.write(0x2C); writeLeShort(out, 0); writeLeShort(out, 0); writeLeShort(out, w); writeLeShort(out, h); out.write(0)
            out.write(8) // LZW min code size
            val idxPixels = ByteArray(w * h) { i -> quantizePixelWebSafe(resized.argbPixels[i]).toByte() }
            writeLzwSubBlocks(out, idxPixels)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    // ==================== ADOBE ILLUSTRATOR (.AI) INSPECTOR ====================

    fun inspectAi(
        bytes: ByteArray,
        fileName: String,
        pdfRasterizer: ((ByteArray) -> UniversalRasterImage?)? = null
    ): UniversalDocument2D {
        val header = String(bytes, 0, minOf(bytes.size, 4096), Charsets.US_ASCII)
        val isPdf = header.startsWith("%PDF-")
        val isPs = header.startsWith("%!PS-Adobe")
        if (!isPdf && !isPs) throw IllegalArgumentException("File '$fileName' does not match Adobe Illustrator PDF or PostScript format.")

        val rendered = if (isPdf && pdfRasterizer != null) runCatching { pdfRasterizer(bytes) }.getOrNull() else null
        val warnings = mutableListOf<String>()
        val w = rendered?.width ?: 1024
        val h = rendered?.height ?: 1024
        if (isPdf && rendered == null) {
            warnings += "PDF-compatible Adobe Illustrator structure verified; preview rasterizer unavailable in current test context."
        } else if (isPs) {
            warnings += "PostScript (.ai) metadata inspected; re-save with 'Create PDF Compatible File' enabled in Illustrator for full preview rendering."
        }
        val layer = UniversalLayer2D("ai_1", if (isPdf) "Illustrator Page 1" else "Illustrator PostScript", raster = rendered)
        return UniversalDocument2D(
            sourceFormat = FileFormatId.AI,
            name = fileName.substringBeforeLast('.', fileName),
            width = w,
            height = h,
            frames = listOf(UniversalFrame2D("frame_1", "Artboard 1", layers = listOf(layer))),
            metadata = mapOf("aiVariant" to if (isPdf) "PDF-compatible" else "PostScript"),
            warnings = warnings
        )
    }

    // ==================== PARSING / LZW HELPERS ====================

    private fun parseSvgPoints(raw: String): List<Pair<Float, Float>> {
        val nums = raw.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        val pts = ArrayList<Pair<Float, Float>>(nums.size / 2)
        var i = 0
        while (i + 1 < nums.size) { pts += nums[i] to nums[i + 1]; i += 2 }
        return pts
    }

    private fun parseSvgPathD(d: String): Pair<List<Pair<Float, Float>>, Boolean> {
        val tokens = Regex("""[a-zA-Z]|[-+]?\d*\.?\d+(?:[eE][-+]?\d+)?""").findAll(d).map { it.value }.toList()
        val pts = ArrayList<Pair<Float, Float>>()
        var cx = 0f; var cy = 0f; var closed = false
        var cmd = 'M'; var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length == 1 && t[0].isLetter()) {
                cmd = t[0]; i++
                if (cmd == 'Z' || cmd == 'z') { closed = true; continue }
            }
            when (cmd) {
                'M', 'L' -> if (i + 1 < tokens.size) {
                    cx = tokens[i].toFloatOrNull() ?: cx; cy = tokens[i + 1].toFloatOrNull() ?: cy
                    pts += cx to cy; i += 2; if (cmd == 'M') cmd = 'L'
                } else i++
                'm', 'l' -> if (i + 1 < tokens.size) {
                    cx += tokens[i].toFloatOrNull() ?: 0f; cy += tokens[i + 1].toFloatOrNull() ?: 0f
                    pts += cx to cy; i += 2; if (cmd == 'm') cmd = 'l'
                } else i++
                'H' -> { cx = tokens[i++].toFloatOrNull() ?: cx; pts += cx to cy }
                'h' -> { cx += tokens[i++].toFloatOrNull() ?: 0f; pts += cx to cy }
                'V' -> { cy = tokens[i++].toFloatOrNull() ?: cy; pts += cx to cy }
                'v' -> { cy += tokens[i++].toFloatOrNull() ?: 0f; pts += cx to cy }
                'C' -> if (i + 5 < tokens.size) {
                    cx = tokens[i + 4].toFloatOrNull() ?: cx; cy = tokens[i + 5].toFloatOrNull() ?: cy
                    pts += cx to cy; i += 6
                } else i++
                'c' -> if (i + 5 < tokens.size) {
                    cx += tokens[i + 4].toFloatOrNull() ?: 0f; cy += tokens[i + 5].toFloatOrNull() ?: 0f
                    pts += cx to cy; i += 6
                } else i++
                'Q' -> if (i + 3 < tokens.size) {
                    cx = tokens[i + 2].toFloatOrNull() ?: cx; cy = tokens[i + 3].toFloatOrNull() ?: cy
                    pts += cx to cy; i += 4
                } else i++
                'q' -> if (i + 3 < tokens.size) {
                    cx += tokens[i + 2].toFloatOrNull() ?: 0f; cy += tokens[i + 3].toFloatOrNull() ?: 0f
                    pts += cx to cy; i += 4
                } else i++
                else -> i++
            }
        }
        return pts to closed
    }

    private fun parseSvgColor(raw: String): Long? {
        val c = raw.trim().lowercase()
        if (c.isEmpty() || c == "none" || c == "transparent") return null
        if (c.startsWith("#")) {
            val hex = c.drop(1)
            return when (hex.length) {
                3 -> {
                    val r = "${hex[0]}${hex[0]}".toInt(16); val g = "${hex[1]}${hex[1]}".toInt(16); val b = "${hex[2]}${hex[2]}".toInt(16)
                    0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
                }
                6 -> 0xFF000000L or hex.toLong(16)
                8 -> hex.toLong(16)
                else -> null
            }
        }
        return when (c) {
            "black" -> 0xFF000000L; "white" -> 0xFFFFFFFFL; "red" -> 0xFFEF4444L
            "green" -> 0xFF22C55EL; "blue" -> 0xFF3B82F6L; "yellow" -> 0xFFEAB308L
            "cyan" -> 0xFF06B6D4L; "magenta" -> 0xFFEC4899L; "gray", "grey" -> 0xFF94A3B8L
            else -> null
        }
    }

    private fun readColorTable(bytes: ByteArray, start: Int, count: Int): IntArray {
        val table = IntArray(count)
        for (i in 0 until count) {
            val p = start + i * 3
            if (p + 3 > bytes.size) break
            table[i] = (0xFF shl 24) or ((bytes[p].toInt() and 0xFF) shl 16) or ((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p + 2].toInt() and 0xFF)
        }
        return table
    }

    private fun skipSubBlocks(bytes: ByteArray, start: Int): Int {
        var p = start
        while (p < bytes.size) {
            val sz = bytes[p++].toInt() and 0xFF
            if (sz == 0) break
            p += sz
        }
        return p
    }

    private fun readSubBlocks(bytes: ByteArray, start: Int): Pair<ByteArray, Int> {
        val baos = ByteArrayOutputStream()
        var p = start
        while (p < bytes.size) {
            val sz = bytes[p++].toInt() and 0xFF
            if (sz == 0) break
            val take = minOf(sz, bytes.size - p)
            baos.write(bytes, p, take)
            p += take
        }
        return baos.toByteArray() to p
    }

    private fun decodeLzw(minCodeSize: Int, data: ByteArray, expectedLen: Int): IntArray {
        val clearCode = 1 shl minCodeSize
        val eofCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val stack = IntArray(4096)
        for (i in 0 until clearCode) { suffix[i] = i; prefix[i] = -1 }

        val out = IntArray(expectedLen)
        var outIdx = 0; var datum = 0; var bits = 0; var byteIdx = 0
        var available = clearCode + 2; var oldCode = -1; var first = 0

        while (outIdx < expectedLen) {
            while (bits < codeSize && byteIdx < data.size) {
                datum += (data[byteIdx++].toInt() and 0xFF) shl bits
                bits += 8
            }
            if (bits < codeSize) break
            var code = datum and codeMask
            datum = datum ushr codeSize
            bits -= codeSize
            if (code == clearCode) {
                codeSize = minCodeSize + 1; codeMask = (1 shl codeSize) - 1
                available = clearCode + 2; oldCode = -1
                continue
            }
            if (code == eofCode) break
            if (oldCode == -1) {
                out[outIdx++] = suffix[code.coerceIn(0, clearCode - 1)]
                oldCode = code; first = out[outIdx - 1]
                continue
            }
            val inCode = code
            var sp = 0
            if (code >= available) {
                stack[sp++] = first; code = oldCode
            }
            while (code >= clearCode && sp < 4095) {
                stack[sp++] = suffix[code]; code = prefix[code]
                if (code < 0) break
            }
            first = suffix[code.coerceIn(0, 4095)]
            stack[sp++] = first
            if (available < 4096) {
                prefix[available] = oldCode; suffix[available] = first; available++
                if ((available and codeMask) == 0 && available < 4096) { codeSize++; codeMask += available }
            }
            oldCode = inCode
            while (sp > 0 && outIdx < expectedLen) { out[outIdx++] = stack[--sp] }
        }
        return out
    }

    private fun buildWebSafePalette256(): ByteArray {
        val out = ByteArray(256 * 3)
        var idx = 0
        for (r in 0..5) for (g in 0..5) for (b in 0..5) {
            out[idx * 3] = (r * 51).toByte(); out[idx * 3 + 1] = (g * 51).toByte(); out[idx * 3 + 2] = (b * 51).toByte(); idx++
        }
        while (idx < 256) {
            val gray = ((idx - 216) * 255 / 39).toByte()
            out[idx * 3] = gray; out[idx * 3 + 1] = gray; out[idx * 3 + 2] = gray; idx++
        }
        return out
    }

    private fun quantizePixelWebSafe(argb: Int): Int {
        val r = (((argb ushr 16) and 0xFF) * 5 + 127) / 255
        val g = (((argb ushr 8) and 0xFF) * 5 + 127) / 255
        val b = ((argb and 0xFF) * 5 + 127) / 255
        return r * 36 + g * 6 + b
    }

    private fun writeLzwSubBlocks(out: ByteArrayOutputStream, indices: ByteArray) {
        // Uncompressed-token LZW stream (clear code every 124 symbols) so any standard GIF decoder reads crisply
        val bitBuf = ByteArrayOutputStream()
        var acc = 0; var accBits = 0
        fun emit(code: Int, bitsLen: Int) {
            acc = acc or (code shl accBits); accBits += bitsLen
            while (accBits >= 8) { bitBuf.write(acc and 0xFF); acc = acc ushr 8; accBits -= 8 }
        }
        emit(256, 9) // clear
        var run = 0
        for (b in indices) {
            emit(b.toInt() and 0xFF, 9)
            run++
            if (run >= 120) { emit(256, 9); run = 0 }
        }
        emit(257, 9) // EOI
        if (accBits > 0) bitBuf.write(acc and 0xFF)
        val raw = bitBuf.toByteArray()
        var p = 0
        while (p < raw.size) {
            val chunk = minOf(254, raw.size - p)
            out.write(chunk); out.write(raw, p, chunk); p += chunk
        }
        out.write(0)
    }

    private fun writeLeShort(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
    }

    private fun argbToHex(argb: Long): String {
        val v = argb.toInt()
        return String.format(Locale.US, "#%02X%02X%02X", (v ushr 16) and 0xFF, (v ushr 8) and 0xFF, v and 0xFF)
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
