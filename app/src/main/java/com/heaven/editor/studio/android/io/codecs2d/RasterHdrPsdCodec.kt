package com.heaven.editor.studio.android.io.codecs2d

import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * Pure-JVM 2D binary raster, HDR, and layered document codecs:
 * BMP, ICO, TIFF, Radiance HDR (.hdr), OpenEXR (.exr), and Adobe Photoshop PSD (.psd).
 */
object RasterHdrPsdCodec {

    // ==================== BMP ====================

    fun decodeBmp(bytes: ByteArray): UniversalRasterImage {
        if (bytes.size < 26 || bytes[0] != 'B'.code.toByte() || bytes[1] != 'M'.code.toByte()) {
            throw IllegalArgumentException("Invalid BMP header.")
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val pixOffset = bb.getInt(10)
        val w = bb.getInt(18)
        val rawH = bb.getInt(22)
        val h = abs(rawH)
        val topDown = rawH < 0
        val bpp = bb.getShort(28).toInt() and 0xFFFF
        val compression = bb.getInt(30)
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384) throw IllegalArgumentException("Invalid BMP dimensions ${w}x$h.")
        if (compression != 0 && compression != 3) throw IllegalArgumentException("Unsupported compressed BMP (mode $compression).")
        if (bpp != 24 && bpp != 32) throw IllegalArgumentException("Only 24-bit and 32-bit BMP images are supported (found $bpp-bit).")

        val bytesPerPx = bpp / 8
        val rowStride = ((w * bpp + 31) / 32) * 4
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val srcRow = if (topDown) y else (h - 1 - y)
            val rowOff = pixOffset + srcRow * rowStride
            if (rowOff + w * bytesPerPx > bytes.size) break
            for (x in 0 until w) {
                val p = rowOff + x * bytesPerPx
                val b = bytes[p].toInt() and 0xFF
                val g = bytes[p + 1].toInt() and 0xFF
                val r = bytes[p + 2].toInt() and 0xFF
                val a = if (bpp == 32) bytes[p + 3].toInt() and 0xFF else 255
                pixels[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return UniversalRasterImage(w, h, pixels, hasAlpha = bpp == 32, sourceFormat = FileFormatId.BMP)
    }

    fun encodeBmp(image: UniversalRasterImage): ByteArray {
        val w = image.width; val h = image.height
        val rowSize = w * 4
        val totalSize = 54 + rowSize * h
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put('B'.code.toByte()); bb.put('M'.code.toByte())
        bb.putInt(totalSize)
        bb.putInt(0)
        bb.putInt(54)
        bb.putInt(40)
        bb.putInt(w)
        bb.putInt(h)
        bb.putShort(1)
        bb.putShort(32)
        bb.putInt(0)
        bb.putInt(rowSize * h)
        bb.putInt(2835); bb.putInt(2835); bb.putInt(0); bb.putInt(0)
        for (y in h - 1 downTo 0) {
            for (x in 0 until w) {
                val c = image.argbPixels[y * w + x]
                bb.put((c and 0xFF).toByte())
                bb.put(((c ushr 8) and 0xFF).toByte())
                bb.put(((c ushr 16) and 0xFF).toByte())
                bb.put(((c ushr 24) and 0xFF).toByte())
            }
        }
        return bb.array()
    }

    // ==================== ICO ====================

    fun decodeIco(bytes: ByteArray, pngDecoder: ((ByteArray) -> UniversalRasterImage?)? = null): UniversalRasterImage {
        if (bytes.size < 22) throw IllegalArgumentException("ICO file is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bb.getShort(4).toInt() and 0xFFFF
        if (count <= 0) throw IllegalArgumentException("ICO contains 0 icon images.")
        var bestW = -1; var bestOffset = 0; var bestSize = 0
        for (i in 0 until count) {
            val base = 6 + i * 16
            if (base + 16 > bytes.size) break
            val w = (bytes[base].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val sz = bb.getInt(base + 8)
            val off = bb.getInt(base + 12)
            if (w >= bestW && off >= 0 && off + sz <= bytes.size) {
                bestW = w; bestOffset = off; bestSize = sz
            }
        }
        if (bestSize < 16) throw IllegalArgumentException("No valid ICO entry found.")
        val sub = bytes.copyOfRange(bestOffset, bestOffset + bestSize)
        if (sub[0] == 0x89.toByte() && sub[1] == 0x50.toByte() && pngDecoder != null) {
            pngDecoder(sub)?.let { return it.copy(sourceFormat = FileFormatId.ICO) }
        }
        // Raw DIB entry (height is stored doubled because XOR + AND masks)
        val sbb = ByteBuffer.wrap(sub).order(ByteOrder.LITTLE_ENDIAN)
        val hdrSize = sbb.getInt(0)
        val w = sbb.getInt(4)
        val h = abs(sbb.getInt(8)) / 2
        val bpp = sbb.getShort(14).toInt() and 0xFFFF
        if (w <= 0 || h <= 0 || (bpp != 32 && bpp != 24)) {
            throw IllegalArgumentException("Unsupported ICO DIB format (${w}x$h @ ${bpp}bpp).")
        }
        val pixels = IntArray(w * h)
        val bppBytes = bpp / 8
        for (y in 0 until h) {
            val rowOff = hdrSize + (h - 1 - y) * w * bppBytes
            if (rowOff + w * bppBytes > sub.size) break
            for (x in 0 until w) {
                val p = rowOff + x * bppBytes
                val b = sub[p].toInt() and 0xFF
                val g = sub[p + 1].toInt() and 0xFF
                val r = sub[p + 2].toInt() and 0xFF
                val a = if (bpp == 32) sub[p + 3].toInt() and 0xFF else 255
                pixels[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return UniversalRasterImage(w, h, pixels, hasAlpha = true, sourceFormat = FileFormatId.ICO)
    }

    fun encodeIco(image: UniversalRasterImage, pngBytes: ByteArray? = null): ByteArray {
        val w = image.width.coerceAtMost(256)
        val h = image.height.coerceAtMost(256)
        val payload = pngBytes ?: buildRawIcoDib32(TextureAndMaterialSystem.resizeBilinearArgb(image, w, h))
        val bb = ByteBuffer.allocate(22 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0); bb.putShort(1); bb.putShort(1)
        bb.put(if (w == 256) 0.toByte() else w.toByte())
        bb.put(if (h == 256) 0.toByte() else h.toByte())
        bb.put(0); bb.put(0)
        bb.putShort(1); bb.putShort(32)
        bb.putInt(payload.size)
        bb.putInt(22)
        bb.put(payload)
        return bb.array()
    }

    private fun buildRawIcoDib32(img: UniversalRasterImage): ByteArray {
        val w = img.width; val h = img.height
        val andStride = ((w + 31) / 32) * 4
        val bb = ByteBuffer.allocate(40 + w * h * 4 + andStride * h).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(40); bb.putInt(w); bb.putInt(h * 2); bb.putShort(1); bb.putShort(32)
        bb.putInt(0); bb.putInt(w * h * 4); bb.putInt(0); bb.putInt(0); bb.putInt(0); bb.putInt(0)
        for (y in h - 1 downTo 0) {
            for (x in 0 until w) {
                val c = img.argbPixels[y * w + x]
                bb.put((c and 0xFF).toByte())
                bb.put(((c ushr 8) and 0xFF).toByte())
                bb.put(((c ushr 16) and 0xFF).toByte())
                bb.put(((c ushr 24) and 0xFF).toByte())
            }
        }
        repeat(andStride * h) { bb.put(0.toByte()) }
        return bb.array()
    }

    // ==================== TIFF (IFD RGB/RGBA + PACKBITS) ====================

    fun decodeTiff(bytes: ByteArray): UniversalRasterImage {
        if (bytes.size < 16) throw IllegalArgumentException("TIFF file is truncated.")
        val order = when {
            bytes[0] == 0x49.toByte() && bytes[1] == 0x49.toByte() -> ByteOrder.LITTLE_ENDIAN
            bytes[0] == 0x4D.toByte() && bytes[1] == 0x4D.toByte() -> ByteOrder.BIG_ENDIAN
            else -> throw IllegalArgumentException("Invalid TIFF byte-order marker.")
        }
        val bb = ByteBuffer.wrap(bytes).order(order)
        if ((bb.getShort(2).toInt() and 0xFFFF) != 42) throw IllegalArgumentException("Invalid TIFF magic 42.")
        val ifdOffset = bb.getInt(4)
        if (ifdOffset + 2 > bytes.size) throw IllegalArgumentException("TIFF IFD offset out of bounds.")
        val entryCount = bb.getShort(ifdOffset).toInt() and 0xFFFF

        var w = 0; var h = 0; var spp = 3; var compression = 1
        var stripOffsets = IntArray(0); var stripCounts = IntArray(0)

        fun readTagInts(type: Int, count: Int, valOrOffPos: Int): IntArray {
            val typeSize = when (type) { 1 -> 1; 3 -> 2; 4 -> 4; else -> 4 }
            val total = count * typeSize
            val dataPos = if (total <= 4) valOrOffPos else bb.getInt(valOrOffPos)
            if (dataPos < 0 || dataPos + total > bytes.size) return IntArray(0)
            return IntArray(count) { idx ->
                val p = dataPos + idx * typeSize
                when (type) {
                    1 -> bytes[p].toInt() and 0xFF
                    3 -> bb.getShort(p).toInt() and 0xFFFF
                    else -> bb.getInt(p)
                }
            }
        }

        for (i in 0 until entryCount) {
            val ePos = ifdOffset + 2 + i * 12
            if (ePos + 12 > bytes.size) break
            val tag = bb.getShort(ePos).toInt() and 0xFFFF
            val type = bb.getShort(ePos + 2).toInt() and 0xFFFF
            val count = bb.getInt(ePos + 4)
            val valPos = ePos + 8
            when (tag) {
                256 -> w = readTagInts(type, 1, valPos).firstOrNull() ?: w
                257 -> h = readTagInts(type, 1, valPos).firstOrNull() ?: h
                259 -> compression = readTagInts(type, 1, valPos).firstOrNull() ?: compression
                273 -> stripOffsets = readTagInts(type, count, valPos)
                277 -> spp = readTagInts(type, 1, valPos).firstOrNull() ?: spp
                279 -> stripCounts = readTagInts(type, count, valPos)
            }
        }

        if (w <= 0 || h <= 0) throw IllegalArgumentException("TIFF missing valid dimensions.")
        if (compression != 1 && compression != 32773) {
            throw IllegalArgumentException("TIFF compression mode $compression is unsupported (supports uncompressed and PackBits).")
        }
        val raw = ByteArrayOutputStream(w * h * spp)
        for (i in stripOffsets.indices) {
            val off = stripOffsets[i]
            val cnt = stripCounts.getOrElse(i) { w * h * spp }.coerceAtMost(bytes.size - off)
            if (off < 0 || cnt <= 0) continue
            if (compression == 1) raw.write(bytes, off, cnt)
            else raw.write(decodePackBits(bytes, off, cnt))
        }
        val buf = raw.toByteArray()
        val pixels = IntArray(w * h)
        for (p in 0 until w * h) {
            val b = p * spp
            if (b + minOf(spp, 3) > buf.size) break
            val r = buf[b].toInt() and 0xFF
            val g = if (spp >= 2) buf[b + 1].toInt() and 0xFF else r
            val bl = if (spp >= 3) buf[b + 2].toInt() and 0xFF else r
            val a = if (spp >= 4) buf[b + 3].toInt() and 0xFF else 255
            pixels[p] = (a shl 24) or (r shl 16) or (g shl 8) or bl
        }
        return UniversalRasterImage(w, h, pixels, hasAlpha = spp >= 4, sourceFormat = FileFormatId.TIFF)
    }

    fun encodeTiff(image: UniversalRasterImage): ByteArray {
        val w = image.width; val h = image.height
        val pixelBytesLen = w * h * 4
        val imgOffset = 8
        val ifdOffset = imgOffset + pixelBytesLen
        val numEntries = 7
        val total = ifdOffset + 2 + numEntries * 12 + 4
        val bb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x49); bb.put(0x49); bb.putShort(42); bb.putInt(ifdOffset)
        for (px in image.argbPixels) {
            bb.put(((px ushr 16) and 0xFF).toByte())
            bb.put(((px ushr 8) and 0xFF).toByte())
            bb.put((px and 0xFF).toByte())
            bb.put(((px ushr 24) and 0xFF).toByte())
        }
        bb.putShort(numEntries.toShort())
        fun writeTag(tag: Int, type: Int, count: Int, value: Int) {
            bb.putShort(tag.toShort()); bb.putShort(type.toShort()); bb.putInt(count); bb.putInt(value)
        }
        writeTag(256, 4, 1, w)
        writeTag(257, 4, 1, h)
        writeTag(259, 3, 1, 1) // uncompressed
        writeTag(262, 3, 1, 2) // RGB
        writeTag(273, 4, 1, imgOffset)
        writeTag(277, 3, 1, 4) // RGBA
        writeTag(279, 4, 1, pixelBytesLen)
        bb.putInt(0)
        return bb.array()
    }

    // ==================== RADIANCE HDR (.hdr) ====================

    fun decodeHdr(bytes: ByteArray): UniversalRasterImage {
        var pos = 0
        var w = 0; var h = 0
        while (pos < bytes.size) {
            val lineStart = pos
            while (pos < bytes.size && bytes[pos] != '\n'.code.toByte()) pos++
            val line = String(bytes, lineStart, pos - lineStart, Charsets.US_ASCII).trim()
            if (pos < bytes.size) pos++
            if (line.startsWith("-Y") || line.startsWith("+Y")) {
                val tok = line.split(Regex("\\s+"))
                h = tok.getOrNull(1)?.toIntOrNull() ?: 0
                w = tok.getOrNull(3)?.toIntOrNull() ?: 0
                break
            }
        }
        if (w <= 0 || h <= 0) throw IllegalArgumentException("HDR missing resolution line.")
        val floatRgba = FloatArray(w * h * 4)
        val argb = IntArray(w * h)
        val scan = ByteArray(w * 4)
        for (y in 0 until h) {
            if (pos + 4 > bytes.size) break
            val b0 = bytes[pos].toInt() and 0xFF
            val b1 = bytes[pos + 1].toInt() and 0xFF
            val rleWidth = ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
            if (b0 == 2 && b1 == 2 && rleWidth == w) {
                pos += 4
                for (ch in 0 until 4) {
                    var x = 0
                    while (x < w && pos < bytes.size) {
                        val code = bytes[pos++].toInt() and 0xFF
                        if (code > 128) {
                            val run = code - 128
                            val v = if (pos < bytes.size) bytes[pos++] else 0
                            repeat(run) { if (x < w) scan[ch * w + x++] = v }
                        } else {
                            val cnt = code
                            repeat(cnt) { if (x < w && pos < bytes.size) scan[ch * w + x++] = bytes[pos++] }
                        }
                    }
                }
                for (x in 0 until w) {
                    val idx = y * w + x
                    rgbeToRgb(scan[x], scan[w + x], scan[2 * w + x], scan[3 * w + x], floatRgba, argb, idx)
                }
            } else {
                for (x in 0 until w) {
                    if (pos + 4 > bytes.size) break
                    val idx = y * w + x
                    rgbeToRgb(bytes[pos], bytes[pos + 1], bytes[pos + 2], bytes[pos + 3], floatRgba, argb, idx)
                    pos += 4
                }
            }
        }
        return UniversalRasterImage(w, h, argb, hasAlpha = false, bitDepth = 32, floatRgba = floatRgba, colorSpaceLabel = "Linear RGBE", sourceFormat = FileFormatId.HDR)
    }

    fun encodeHdr(image: UniversalRasterImage): ByteArray {
        val baos = ByteArrayOutputStream(image.width * image.height * 4 + 128)
        baos.write("#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y ${image.height} +X ${image.width}\n".toByteArray(Charsets.US_ASCII))
        val hdr = image.floatRgba
        for (i in 0 until image.width * image.height) {
            val r: Float; val g: Float; val b: Float
            if (hdr != null && hdr.size >= (i + 1) * 4) {
                r = hdr[i * 4]; g = hdr[i * 4 + 1]; b = hdr[i * 4 + 2]
            } else {
                val c = image.argbPixels[i]
                r = (((c ushr 16) and 0xFF) / 255f).pow(2.2f)
                g = (((c ushr 8) and 0xFF) / 255f).pow(2.2f)
                b = ((c and 0xFF) / 255f).pow(2.2f)
            }
            val maxV = maxOf(r, g, b)
            if (maxV < 1e-32f) {
                baos.write(0); baos.write(0); baos.write(0); baos.write(0)
            } else {
                val exp = ceil(ln(maxV.toDouble()) / ln(2.0)).toInt() + 128
                val scale = 256.0 / (2.0.pow((exp - 128).toDouble()))
                baos.write((r * scale).toInt().coerceIn(0, 255))
                baos.write((g * scale).toInt().coerceIn(0, 255))
                baos.write((b * scale).toInt().coerceIn(0, 255))
                baos.write(exp.coerceIn(0, 255))
            }
        }
        return baos.toByteArray()
    }

    // ==================== OPENEXR (.exr SCANLINE UNCOMPRESSED) ====================

    fun decodeExr(bytes: ByteArray): UniversalRasterImage {
        if (bytes.size < 16) throw IllegalArgumentException("EXR file is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bb.getInt(0) != 20000630) throw IllegalArgumentException("Invalid OpenEXR magic header.")
        var pos = 8
        var minX = 0; var minY = 0; var maxX = -1; var maxY = -1
        val channelTypes = ArrayList<Pair<String, Int>>() // name -> 1=HALF, 2=FLOAT
        var compression = 0
        while (pos < bytes.size) {
            val attrName = readCString(bytes, pos)
            pos += attrName.length + 1
            if (attrName.isEmpty()) break
            val attrType = readCString(bytes, pos)
            pos += attrType.length + 1
            val attrSize = bb.getInt(pos)
            pos += 4
            if (pos + attrSize > bytes.size) break
            when (attrName) {
                "dataWindow" -> if (attrSize == 16) {
                    minX = bb.getInt(pos); minY = bb.getInt(pos + 4); maxX = bb.getInt(pos + 8); maxY = bb.getInt(pos + 12)
                }
                "compression" -> if (attrSize >= 1) compression = bytes[pos].toInt() and 0xFF
                "channels" -> {
                    var cp = pos
                    val end = pos + attrSize
                    while (cp < end && bytes[cp] != 0.toByte()) {
                        val chName = readCString(bytes, cp); cp += chName.length + 1
                        val pxType = bb.getInt(cp); cp += 16
                        channelTypes += chName to pxType
                    }
                    channelTypes.sortBy { it.first }
                }
            }
            pos += attrSize
        }
        val w = maxX - minX + 1; val h = maxY - minY + 1
        if (w <= 0 || h <= 0) throw IllegalArgumentException("EXR missing valid dataWindow.")
        if (compression != 0) throw IllegalArgumentException("OpenEXR compression mode $compression requires uncompressed (NO_COMPRESSION) scanline EXR.")

        val argb = IntArray(w * h)
        val floatRgba = FloatArray(w * h * 4) { 1f }
        // Offset table: h * 8 bytes
        val tablePos = pos
        for (line in 0 until h) {
            val off = bb.getLong(tablePos + line * 8).toInt()
            if (off + 8 > bytes.size) break
            val yCoord = bb.getInt(off) - minY
            val dataLen = bb.getInt(off + 4)
            var dPos = off + 8
            if (yCoord !in 0 until h || dPos + dataLen > bytes.size) continue
            for ((chName, pxType) in channelTypes) {
                val chIdx = when (chName.uppercase()) { "R" -> 0; "G" -> 1; "B" -> 2; "A" -> 3; else -> -1 }
                val step = if (pxType == 1) 2 else 4
                for (x in 0 until w) {
                    if (dPos + step > bytes.size) break
                    val v = if (pxType == 1) halfToFloat(bb.getShort(dPos).toInt() and 0xFFFF) else bb.getFloat(dPos)
                    dPos += step
                    if (chIdx >= 0) floatRgba[(yCoord * w + x) * 4 + chIdx] = v
                }
            }
        }
        for (i in 0 until w * h) {
            val r = toneMapSrgb(floatRgba[i * 4])
            val g = toneMapSrgb(floatRgba[i * 4 + 1])
            val b = toneMapSrgb(floatRgba[i * 4 + 2])
            val a = (floatRgba[i * 4 + 3].coerceIn(0f, 1f) * 255f).roundToInt()
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return UniversalRasterImage(w, h, argb, hasAlpha = channelTypes.any { it.first == "A" }, bitDepth = 32, floatRgba = floatRgba, colorSpaceLabel = "Linear EXR", sourceFormat = FileFormatId.EXR)
    }

    fun encodeExr(image: UniversalRasterImage): ByteArray {
        val w = image.width; val h = image.height
        val hdrOut = ByteArrayOutputStream(256)
        fun writeAttr(name: String, type: String, body: ByteArray) {
            hdrOut.write(name.toByteArray(Charsets.US_ASCII)); hdrOut.write(0)
            hdrOut.write(type.toByteArray(Charsets.US_ASCII)); hdrOut.write(0)
            val l = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array()
            hdrOut.write(l); hdrOut.write(body)
        }
        val chBuf = ByteArrayOutputStream()
        for (c in listOf("A", "B", "G", "R")) {
            chBuf.write(c.toByteArray(Charsets.US_ASCII)); chBuf.write(0)
            chBuf.write(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(0).putInt(1).putInt(1).array())
        }
        chBuf.write(0)
        writeAttr("channels", "chlist", chBuf.toByteArray())
        writeAttr("compression", "compression", byteArrayOf(0))
        val box = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(0).putInt(w - 1).putInt(h - 1).array()
        writeAttr("dataWindow", "box2i", box)
        writeAttr("displayWindow", "box2i", box)
        writeAttr("lineOrder", "lineOrder", byteArrayOf(0))
        writeAttr("pixelAspectRatio", "float", ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).array())
        hdrOut.write(0)

        val headerBytes = hdrOut.toByteArray()
        val scanlineDataBytes = w * 4 * 4 // 4 FLOAT channels
        val rowBlockSize = 8 + scanlineDataBytes
        val dataStart = 8 + headerBytes.size + h * 8
        val out = ByteBuffer.allocate(dataStart + h * rowBlockSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(20000630); out.putInt(2)
        out.put(headerBytes)
        for (y in 0 until h) out.putLong((dataStart + y * rowBlockSize).toLong())
        val floatBuf = image.floatRgba
        for (y in 0 until h) {
            out.putInt(y); out.putInt(scanlineDataBytes)
            // EXR channel order is alphabetical: A, B, G, R
            for (chIdx in listOf(3, 2, 1, 0)) {
                for (x in 0 until w) {
                    val p = y * w + x
                    val v = if (floatBuf != null && floatBuf.size >= (p + 1) * 4) {
                        floatBuf[p * 4 + chIdx]
                    } else {
                        val c = image.argbPixels[p]
                        when (chIdx) {
                            0 -> (((c ushr 16) and 0xFF) / 255f).pow(2.2f)
                            1 -> (((c ushr 8) and 0xFF) / 255f).pow(2.2f)
                            2 -> ((c and 0xFF) / 255f).pow(2.2f)
                            else -> ((c ushr 24) and 0xFF) / 255f
                        }
                    }
                    out.putFloat(v)
                }
            }
        }
        return out.array()
    }

    // ==================== PSD (LAYERED 8BPS) ====================

    fun decodePsd(bytes: ByteArray, fileName: String): UniversalDocument2D {
        if (bytes.size < 26 || String(bytes, 0, 4, Charsets.US_ASCII) != "8BPS") {
            throw IllegalArgumentException("Invalid PSD header.")
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val channels = bb.getShort(12).toInt() and 0xFFFF
        val h = bb.getInt(14)
        val w = bb.getInt(18)
        val depth = bb.getShort(22).toInt() and 0xFFFF
        val colorMode = bb.getShort(24).toInt() and 0xFFFF
        if (w <= 0 || h <= 0 || depth != 8 || colorMode != 3) {
            throw IllegalArgumentException("PSD must be 8-bit RGB/RGBA (${w}x$h, depth=$depth, mode=$colorMode).")
        }

        var pos = 26
        pos += 4 + bb.getInt(pos) // Color Mode Data
        pos += 4 + bb.getInt(pos) // Image Resources

        val layers = ArrayList<UniversalLayer2D>()
        val layerMaskLen = if (pos + 4 <= bytes.size) bb.getInt(pos) else 0
        pos += 4
        if (layerMaskLen > 0 && pos + layerMaskLen <= bytes.size) {
            val layerInfoLen = bb.getInt(pos)
            if (layerInfoLen > 0 && pos + 6 <= bytes.size) {
                var lp = pos + 4
                val rawCount = bb.getShort(lp).toInt()
                lp += 2
                val layerCount = abs(rawCount)
                data class PsdRec(val top: Int, val left: Int, val bot: Int, val right: Int, val chIds: IntArray, val chLens: IntArray, val opacity: Float, val visible: Boolean, val blend: String, val name: String)
                val recs = ArrayList<PsdRec>(layerCount)
                for (i in 0 until layerCount) {
                    if (lp + 18 > bytes.size) break
                    val top = bb.getInt(lp); val left = bb.getInt(lp + 4); val bot = bb.getInt(lp + 8); val right = bb.getInt(lp + 12)
                    val chCount = bb.getShort(lp + 16).toInt() and 0xFFFF
                    lp += 18
                    val chIds = IntArray(chCount); val chLens = IntArray(chCount)
                    for (c in 0 until chCount) {
                        chIds[c] = bb.getShort(lp).toInt()
                        chLens[c] = bb.getInt(lp + 2)
                        lp += 6
                    }
                    lp += 4 // '8BIM'
                    val blendKey = String(bytes, lp, 4, Charsets.US_ASCII); lp += 4
                    val opacity = (bytes[lp].toInt() and 0xFF) / 255f; lp += 2
                    val flags = bytes[lp].toInt() and 0xFF; lp += 2
                    val visible = (flags and 0x02) == 0
                    val extraLen = bb.getInt(lp); lp += 4
                    val extraEnd = (lp + extraLen).coerceAtMost(bytes.size)
                    val maskLen = bb.getInt(lp); val p2 = lp + 4 + maskLen
                    val rangeLen = if (p2 + 4 <= extraEnd) bb.getInt(p2) else 0
                    val nameStart = p2 + 4 + rangeLen
                    val name = if (nameStart < extraEnd) {
                        val nLen = bytes[nameStart].toInt() and 0xFF
                        String(bytes, nameStart + 1, minOf(nLen, extraEnd - nameStart - 1), Charsets.UTF_8)
                    } else "PSD Layer ${i + 1}"
                    lp = extraEnd
                    val blendName = when (blendKey) {
                        "mul " -> "MULTIPLY"; "scrn" -> "SCREEN"; "over" -> "OVERLAY"; "dark" -> "DARKEN"; "lite" -> "LIGHTEN"; else -> "NORMAL"
                    }
                    recs += PsdRec(top, left, bot, right, chIds, chLens, opacity, visible, blendName, name.ifBlank { "Layer ${i + 1}" })
                }

                for ((idx, rec) in recs.withIndex()) {
                    val lw = (rec.right - rec.left).coerceAtLeast(0)
                    val lh = (rec.bot - rec.top).coerceAtLeast(0)
                    val chPlanes = HashMap<Int, ByteArray>()
                    for (c in rec.chIds.indices) {
                        val len = rec.chLens[c]
                        if (lp + len > bytes.size || len < 2) { lp += len; continue }
                        val comp = bb.getShort(lp).toInt() and 0xFFFF
                        if (lw > 0 && lh > 0) {
                            chPlanes[rec.chIds[c]] = decodePsdChannel(bytes, lp + 2, len - 2, comp, lw, lh, bb)
                        }
                        lp += len
                    }
                    val raster = if (lw > 0 && lh > 0) {
                        val px = IntArray(lw * lh)
                        val rP = chPlanes[0]; val gP = chPlanes[1]; val bP = chPlanes[2]; val aP = chPlanes[-1]
                        for (p in 0 until lw * lh) {
                            val r = rP?.getOrNull(p)?.toInt()?.and(0xFF) ?: 200
                            val g = gP?.getOrNull(p)?.toInt()?.and(0xFF) ?: r
                            val b = bP?.getOrNull(p)?.toInt()?.and(0xFF) ?: r
                            val a = aP?.getOrNull(p)?.toInt()?.and(0xFF) ?: 255
                            px[p] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                        UniversalRasterImage(lw, lh, px, hasAlpha = aP != null, sourceFormat = FileFormatId.PSD)
                    } else null
                    layers += UniversalLayer2D("psd_layer_$idx", rec.name, rec.visible, rec.opacity, rec.blend, rec.left, rec.top, raster)
                }
            }
            pos += layerMaskLen
        }

        // Fallback merged composite image at tail of PSD if no layers present
        if (layers.isEmpty() && pos + 2 < bytes.size) {
            val comp = bb.getShort(pos).toInt() and 0xFFFF
            val merged = decodePsdMergedComposite(bytes, pos + 2, comp, w, h, channels, bb)
            layers += UniversalLayer2D("psd_merged", "Background", true, 1f, "NORMAL", raster = merged)
        }

        return UniversalDocument2D(
            sourceFormat = FileFormatId.PSD,
            name = fileName.substringBeforeLast('.', fileName),
            width = w,
            height = h,
            hasAlpha = channels >= 4,
            frames = listOf(UniversalFrame2D("frame_1", "Frame 1", layers = layers)),
            metadata = mapOf("psdLayers" to layers.size.toString())
        )
    }

    fun encodePsd(doc: UniversalDocument2D): ByteArray {
        val w = doc.width; val h = doc.height
        val layers = doc.frames.firstOrNull()?.layers.orEmpty()
        val baos = ByteArrayOutputStream(w * h * 4 + 1024)
        fun writeInt(v: Int) { baos.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()) }
        fun writeShort(v: Int) { baos.write(ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(v.toShort()).array()) }

        baos.write("8BPS".toByteArray(Charsets.US_ASCII))
        writeShort(1); baos.write(ByteArray(6)); writeShort(4); writeInt(h); writeInt(w); writeShort(8); writeShort(3)
        writeInt(0); writeInt(0) // ColorModeData & ImageResources

        val layerRecords = ByteArrayOutputStream()
        val channelPayloads = ByteArrayOutputStream()
        val exportLayers = layers.filter { it.raster != null }
        val layerCount = exportLayers.size
        if (layerCount > 0) {
            val lCountBuf = ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(layerCount.toShort()).array()
            layerRecords.write(lCountBuf)
            for (layer in exportLayers) {
                val img = layer.raster!!
                val lw = img.width; val lh = img.height
                val planeSize = 2 + lw * lh
                val lrb = ByteBuffer.allocate(18 + 4 * 6 + 12).order(ByteOrder.BIG_ENDIAN)
                lrb.putInt(layer.offsetY); lrb.putInt(layer.offsetX); lrb.putInt(layer.offsetY + lh); lrb.putInt(layer.offsetX + lw)
                lrb.putShort(4)
                for (cid in listOf(0, 1, 2, -1)) {
                    lrb.putShort(cid.toShort()); lrb.putInt(planeSize)
                }
                lrb.put("8BIM".toByteArray(Charsets.US_ASCII))
                lrb.put("norm".toByteArray(Charsets.US_ASCII))
                lrb.put((layer.opacity.coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                lrb.put(0)
                lrb.put(if (layer.visible) 0.toByte() else 0x02.toByte())
                lrb.put(0)
                val nameBytes = layer.name.take(31).toByteArray(Charsets.UTF_8)
                val paddedNameLen = ((1 + nameBytes.size + 3) / 4) * 4
                val extraLen = 8 + paddedNameLen
                val lb = ByteBuffer.allocate(4 + extraLen).order(ByteOrder.BIG_ENDIAN)
                lb.putInt(extraLen); lb.putInt(0); lb.putInt(0)
                lb.put(nameBytes.size.toByte()); lb.put(nameBytes)
                repeat(paddedNameLen - 1 - nameBytes.size) { lb.put(0.toByte()) }
                layerRecords.write(lrb.array()); layerRecords.write(lb.array())

                for (cid in listOf(0, 1, 2, -1)) {
                    channelPayloads.write(0); channelPayloads.write(0) // compression 0 raw
                    for (px in img.argbPixels) {
                        val bVal = when (cid) {
                            0 -> (px ushr 16) and 0xFF; 1 -> (px ushr 8) and 0xFF; 2 -> px and 0xFF; else -> (px ushr 24) and 0xFF
                        }
                        channelPayloads.write(bVal)
                    }
                }
            }
            val rawInfo = layerRecords.toByteArray() + channelPayloads.toByteArray()
            val paddedInfo = if (rawInfo.size % 2 == 1) rawInfo + byteArrayOf(0) else rawInfo
            writeInt(4 + paddedInfo.size)
            writeInt(paddedInfo.size)
            baos.write(paddedInfo)
        } else {
            writeInt(0)
        }

        // Write merged composite at tail (compression 0 raw)
        writeShort(0)
        val merged = exportLayers.firstOrNull()?.raster
        for (chShift in listOf(16, 8, 0, 24)) {
            for (p in 0 until w * h) {
                val c = merged?.argbPixels?.getOrNull(p) ?: 0xFFFFFFFF.toInt()
                baos.write((c ushr chShift) and 0xFF)
            }
        }
        return baos.toByteArray()
    }

    // ==================== BINARY HELPERS ====================

    private fun decodePsdChannel(bytes: ByteArray, start: Int, len: Int, comp: Int, w: Int, h: Int, bb: ByteBuffer): ByteArray {
        if (comp == 0) {
            return bytes.copyOfRange(start, minOf(bytes.size, start + w * h))
        }
        if (comp == 1) {
            val out = ByteArray(w * h)
            var rowLensPos = start
            var dataPos = start + h * 2
            for (y in 0 until h) {
                val rLen = if (rowLensPos + 2 <= bytes.size) bb.getShort(rowLensPos).toInt() and 0xFFFF else 0
                rowLensPos += 2
                val dec = decodePackBits(bytes, dataPos, minOf(rLen, bytes.size - dataPos))
                System.arraycopy(dec, 0, out, y * w, minOf(dec.size, w))
                dataPos += rLen
            }
            return out
        }
        return ByteArray(w * h)
    }

    private fun decodePsdMergedComposite(bytes: ByteArray, start: Int, comp: Int, w: Int, h: Int, channels: Int, bb: ByteBuffer): UniversalRasterImage {
        val chCount = channels.coerceIn(1, 4)
        val planes = Array(chCount) { ByteArray(w * h) }
        var pos = start
        if (comp == 0) {
            for (c in 0 until chCount) {
                val avail = minOf(w * h, (bytes.size - pos).coerceAtLeast(0))
                if (avail > 0) System.arraycopy(bytes, pos, planes[c], 0, avail)
                pos += w * h
            }
        } else if (comp == 1) {
            val countsPos = start
            var dPos = start + chCount * h * 2
            var rowIdx = 0
            for (c in 0 until chCount) {
                for (y in 0 until h) {
                    val rLen = if (countsPos + rowIdx * 2 + 2 <= bytes.size) bb.getShort(countsPos + rowIdx * 2).toInt() and 0xFFFF else 0
                    rowIdx++
                    val dec = decodePackBits(bytes, dPos, minOf(rLen, bytes.size - dPos))
                    System.arraycopy(dec, 0, planes[c], y * w, minOf(dec.size, w))
                    dPos += rLen
                }
            }
        }
        val px = IntArray(w * h)
        for (i in 0 until w * h) {
            val r = planes[0][i].toInt() and 0xFF
            val g = if (chCount >= 2) planes[1][i].toInt() and 0xFF else r
            val b = if (chCount >= 3) planes[2][i].toInt() and 0xFF else r
            val a = if (chCount >= 4) planes[3][i].toInt() and 0xFF else 255
            px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return UniversalRasterImage(w, h, px, hasAlpha = chCount >= 4, sourceFormat = FileFormatId.PSD)
    }

    private fun decodePackBits(src: ByteArray, off: Int, len: Int): ByteArray {
        val out = ByteArrayOutputStream(len * 2)
        var i = off
        val end = minOf(src.size, off + len)
        while (i < end) {
            val n = src[i++].toInt()
            when {
                n in 0..127 -> {
                    val cnt = minOf(n + 1, end - i)
                    out.write(src, i, cnt); i += cnt
                }
                n in -127..-1 -> {
                    val cnt = -n + 1
                    val b = if (i < end) src[i++] else 0
                    repeat(cnt) { out.write(b.toInt()) }
                }
            }
        }
        return out.toByteArray()
    }

    private fun rgbeToRgb(r: Byte, g: Byte, b: Byte, e: Byte, floatOut: FloatArray, argbOut: IntArray, idx: Int) {
        val exp = e.toInt() and 0xFF
        val fr: Float; val fg: Float; val fb: Float
        if (exp == 0) {
            fr = 0f; fg = 0f; fb = 0f
        } else {
            val scale = 2.0.pow((exp - 136).toDouble()).toFloat()
            fr = (r.toInt() and 0xFF) * scale
            fg = (g.toInt() and 0xFF) * scale
            fb = (b.toInt() and 0xFF) * scale
        }
        floatOut[idx * 4] = fr; floatOut[idx * 4 + 1] = fg; floatOut[idx * 4 + 2] = fb; floatOut[idx * 4 + 3] = 1f
        argbOut[idx] = (0xFF shl 24) or (toneMapSrgb(fr) shl 16) or (toneMapSrgb(fg) shl 8) or toneMapSrgb(fb)
    }

    private fun toneMapSrgb(linear: Float): Int {
        val v = linear.coerceAtLeast(0f)
        val mapped = v / (1f + v)
        return (mapped.pow(1f / 2.2f).coerceIn(0f, 1f) * 255f).roundToInt()
    }

    private fun halfToFloat(h: Int): Float {
        val s = (h ushr 15) and 1
        val e = (h ushr 10) and 0x1F
        val m = h and 0x3FF
        return when (e) {
            0 -> if (m == 0) 0f else (if (s == 1) -1f else 1f) * 2f.pow(-14) * (m / 1024f)
            31 -> 0f
            else -> (if (s == 1) -1f else 1f) * 2f.pow(e - 15) * (1f + m / 1024f)
        }
    }

    private fun readCString(bytes: ByteArray, start: Int): String {
        var p = start
        while (p < bytes.size && bytes[p] != 0.toByte()) p++
        return String(bytes, start, (p - start).coerceAtLeast(0), Charsets.US_ASCII)
    }
}
