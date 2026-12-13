package com.heaven.editor.studio.android.io.media

import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-JVM asset processors for Video (MP4/WebM), Audio (WAV/MP3/OGG),
 * Structured Data/Text (JSON/XML/TXT), and ZIP safe archive inspection/bundling.
 */
object MediaAndArchiveEngine {

    // ==================== AUDIO: WAV / MP3 / OGG ====================

    fun inspectWav(bytes: ByteArray, fileName: String): MediaAssetInfo {
        if (bytes.size < 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) {
            throw IllegalArgumentException("Invalid RIFF/WAVE audio file.")
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 0; var sampleRate = 0; var byteRate = 0; var bitsPerSample = 0; var dataBytes = 0
        while (pos + 8 <= bytes.size) {
            val tag = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = bb.getInt(pos + 4).coerceAtLeast(0)
            val body = pos + 8
            if (tag == "fmt " && body + 16 <= bytes.size) {
                channels = bb.getShort(body + 2).toInt() and 0xFFFF
                sampleRate = bb.getInt(body + 4)
                byteRate = bb.getInt(body + 8)
                bitsPerSample = bb.getShort(body + 14).toInt() and 0xFFFF
            } else if (tag == "data") {
                dataBytes = len
            }
            pos += 8 + len + (len and 1)
        }
        val durationMs = if (byteRate > 0) (dataBytes.toLong() * 1000L) / byteRate else null
        return MediaAssetInfo(
            format = FileFormatId.WAV,
            fileName = fileName,
            durationMs = durationMs,
            sampleRateHz = sampleRate.takeIf { it > 0 },
            channels = channels.takeIf { it > 0 },
            bitDepth = bitsPerSample.takeIf { it > 0 },
            bitrateBps = (byteRate * 8).takeIf { it > 0 },
            codecSummary = "PCM WAV ${sampleRate}Hz ${channels}ch ${bitsPerSample}-bit"
        )
    }

    fun inspectMp3(bytes: ByteArray, fileName: String): MediaAssetInfo {
        var offset = 0
        if (bytes.size >= 10 && String(bytes, 0, 3, Charsets.US_ASCII) == "ID3") {
            val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or (bytes[9].toInt() and 0x7F)
            offset = 10 + tagSize
        }
        var sampleRate: Int? = null; var bitrateKbps: Int? = null; var channels: Int? = null
        val bitratesMpeg1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
        val ratesMpeg1 = intArrayOf(44100, 48000, 32000, 0)
        while (offset + 4 <= bytes.size) {
            if (bytes[offset] == 0xFF.toByte() && (bytes[offset + 1].toInt() and 0xE0) == 0xE0) {
                val b1 = bytes[offset + 1].toInt() and 0xFF
                val b2 = bytes[offset + 2].toInt() and 0xFF
                val b3 = bytes[offset + 3].toInt() and 0xFF
                val brIdx = (b2 ushr 4) and 0x0F
                val srIdx = (b2 ushr 2) and 0x03
                val mode = (b3 ushr 6) and 0x03
                if (brIdx in 1..14 && srIdx in 0..2 && ((b1 ushr 1) and 0x03) == 1) {
                    bitrateKbps = bitratesMpeg1L3[brIdx]
                    sampleRate = ratesMpeg1[srIdx]
                    channels = if (mode == 3) 1 else 2
                    break
                }
            }
            offset++
        }
        val audioBytes = (bytes.size - offset).coerceAtLeast(0)
        val durationMs = if (bitrateKbps != null && bitrateKbps > 0) (audioBytes.toLong() * 8L) / bitrateKbps else null
        return MediaAssetInfo(
            format = FileFormatId.MP3,
            fileName = fileName,
            durationMs = durationMs,
            sampleRateHz = sampleRate,
            channels = channels,
            bitrateBps = bitrateKbps?.times(1000),
            codecSummary = "MPEG Audio (${bitrateKbps ?: "?"} kbps, ${sampleRate ?: "?"} Hz)"
        )
    }

    fun inspectOgg(bytes: ByteArray, fileName: String): MediaAssetInfo {
        if (bytes.size < 27 || String(bytes, 0, 4, Charsets.US_ASCII) != "OggS") {
            throw IllegalArgumentException("Invalid Ogg bitstream container.")
        }
        var channels: Int? = null; var sampleRate: Int? = null
        var lastGranule = 0L
        var pos = 0
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        while (pos + 27 <= bytes.size) {
            if (bytes[pos] != 'O'.code.toByte() || bytes[pos + 1] != 'g'.code.toByte()) break
            val gran = bb.getLong(pos + 6)
            if (gran > 0) lastGranule = gran
            val segs = bytes[pos + 26].toInt() and 0xFF
            val segTableEnd = pos + 27 + segs
            if (segTableEnd > bytes.size) break
            var payloadLen = 0
            for (i in 0 until segs) payloadLen += bytes[pos + 27 + i].toInt() and 0xFF
            if (channels == null && segTableEnd + 16 <= bytes.size &&
                String(bytes, segTableEnd + 1, 6, Charsets.US_ASCII) == "vorbis"
            ) {
                channels = bytes[segTableEnd + 11].toInt() and 0xFF
                sampleRate = bb.getInt(segTableEnd + 12)
            }
            pos = segTableEnd + payloadLen
        }
        val durMs = if (sampleRate != null && sampleRate > 0 && lastGranule > 0) (lastGranule * 1000L) / sampleRate else null
        return MediaAssetInfo(
            format = FileFormatId.OGG,
            fileName = fileName,
            durationMs = durMs,
            sampleRateHz = sampleRate,
            channels = channels,
            codecSummary = "Ogg Vorbis (${sampleRate ?: "?"} Hz, ${channels ?: "?"} ch)"
        )
    }

    // ==================== VIDEO: MP4 / WEBM ====================

    fun inspectMp4(bytes: ByteArray, fileName: String): MediaAssetInfo {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        var timescale = 1000L; var durationUnits = 0L
        var maxW = 0; var maxH = 0; var majorBrand = "mp42"

        fun walkBoxes(start: Int, end: Int) {
            var p = start
            while (p + 8 <= end) {
                val sz = bb.getInt(p).toLong() and 0xFFFFFFFFL
                val type = String(bytes, p + 4, 4, Charsets.US_ASCII)
                val boxSize = if (sz == 0L) end - p else sz.toInt()
                if (boxSize < 8 || p + boxSize > end) break
                val body = p + 8
                when (type) {
                    "ftyp" -> if (body + 4 <= end) majorBrand = String(bytes, body, 4, Charsets.US_ASCII).trim()
                    "mvhd" -> if (body + 24 <= end) {
                        val ver = bytes[body].toInt() and 0xFF
                        if (ver == 0) {
                            timescale = bb.getInt(body + 12).toLong() and 0xFFFFFFFFL
                            durationUnits = bb.getInt(body + 16).toLong() and 0xFFFFFFFFL
                        }
                    }
                    "tkhd" -> if (body + 84 <= end) {
                        val w = (bb.getInt(body + 76) ushr 16) and 0xFFFF
                        val h = (bb.getInt(body + 80) ushr 16) and 0xFFFF
                        if (w in 16..8192 && h in 16..8192) {
                            if (w > maxW) maxW = w; if (h > maxH) maxH = h
                        }
                    }
                    "moov", "trak", "mdia" -> walkBoxes(body, p + boxSize)
                }
                p += boxSize
            }
        }
        walkBoxes(0, bytes.size)
        val durMs = if (timescale > 0 && durationUnits > 0) (durationUnits * 1000L) / timescale else null
        return MediaAssetInfo(
            format = FileFormatId.MP4,
            fileName = fileName,
            durationMs = durMs,
            width = maxW.takeIf { it > 0 },
            height = maxH.takeIf { it > 0 },
            codecSummary = "ISO-BMFF MP4 ($majorBrand)"
        )
    }

    fun inspectWebm(bytes: ByteArray, fileName: String): MediaAssetInfo {
        if (bytes.size < 16 || bytes[0] != 0x1A.toByte() || bytes[1] != 0x45.toByte() ||
            bytes[2] != 0xDF.toByte() || bytes[3] != 0xA3.toByte()
        ) {
            throw IllegalArgumentException("Invalid EBML/WebM container header.")
        }
        val ascii = String(bytes, 0, minOf(bytes.size, 65536), Charsets.ISO_8859_1)
        val codec = when {
            ascii.contains("V_VP9") -> "VP9"
            ascii.contains("V_VP8") -> "VP8"
            ascii.contains("V_AV1") -> "AV1"
            else -> "WebM"
        }
        return MediaAssetInfo(
            format = FileFormatId.WEBM,
            fileName = fileName,
            durationMs = null,
            codecSummary = "Matroska / WebM ($codec)"
        )
    }

    // ==================== DATA & TEXT (JSON / XML / TXT) ====================

    fun inspectTextData(format: FileFormatId, bytes: ByteArray, fileName: String): Pair<String, Map<String, String>> {
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        return when (format) {
            FileFormatId.JSON -> {
                val parsed = PureJsonCodec.parse(text)
                val kind = when (parsed) {
                    is Map<*, *> -> "JSON Object (${parsed.size} top-level keys)"
                    is List<*> -> "JSON Array (${parsed.size} items)"
                    else -> "JSON Value"
                }
                text to mapOf("structure" to kind, "bytes" to bytes.size.toString())
            }
            FileFormatId.XML -> {
                val dbf = DocumentBuilderFactory.newInstance().apply {
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                }
                val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
                val root = doc.documentElement?.tagName ?: "root"
                text to mapOf("rootElement" to root, "bytes" to bytes.size.toString())
            }
            else -> {
                val lines = text.lines().size
                text to mapOf("lines" to lines.toString(), "chars" to text.length.toString())
            }
        }
    }

    // ==================== SAFE ZIP ARCHIVE ENGINE ====================

    fun inspectZipArchive(bytes: ByteArray, archiveName: String): Pair<ArchiveInspectionResult, Map<String, ByteArray>> {
        val entries = ArrayList<ArchiveEntryInfo>()
        val extracted = LinkedHashMap<String, ByteArray>()
        val blocked = ArrayList<String>()
        val warnings = ArrayList<String>()
        var totalUncompressed = 0L
        val maxTotalUncompressed = 96L * 1024L * 1024L

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (entries.size < 4096) {
                val entry = zis.nextEntry ?: break
                val safe = FileValidationEngine.isSafeArchiveEntryPath(entry.name)
                if (!safe) {
                    blocked += entry.name
                    entries += ArchiveEntryInfo(entry.name, entry.compressedSize, entry.size, entry.isDirectory, false, FileFormatId.UNKNOWN)
                    StudioIoLogger.warn("ZipSecurity", "Blocked unsafe ZIP entry traversal path: ${entry.name}")
                    continue
                }
                if (entry.isDirectory) {
                    entries += ArchiveEntryInfo(entry.name, 0L, 0L, true, true, FileFormatId.UNKNOWN)
                    continue
                }
                val payload = readBoundedZipEntry(zis, maxTotalUncompressed - totalUncompressed)
                if (payload == null) {
                    warnings += "Archive extraction capped at 96 MB uncompressed safety limit."
                    break
                }
                totalUncompressed += payload.size
                val detected = FileDetectionEngine.detect(entry.name.substringAfterLast('/'), payload)
                extracted[entry.name] = payload
                entries += ArchiveEntryInfo(entry.name, entry.compressedSize, payload.size.toLong(), false, true, detected.format)
            }
        }

        if (blocked.isNotEmpty()) {
            throw SecurityException("Archive rejected: blocked ${blocked.size} path traversal entry(ies) such as '${blocked.first()}'.")
        }
        return ArchiveInspectionResult(archiveName, entries.size, blocked, entries, warnings) to extracted
    }

    fun bundleFilesAsZip(files: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream(8192)
        ZipOutputStream(baos).use { zos ->
            files.forEach { (rawName, content) ->
                val safeName = rawName.trimStart('/', '\\').replace("..", "_")
                zos.putNextEntry(ZipEntry(safeName))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun readBoundedZipEntry(zis: ZipInputStream, remainingBudget: Long): ByteArray? {
        if (remainingBudget <= 0) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val r = zis.read(buf)
            if (r <= 0) break
            total += r
            if (total > remainingBudget) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }
}
