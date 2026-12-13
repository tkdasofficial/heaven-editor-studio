package com.heaven.editor.studio.android.io

import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/**
 * Multi-signal file detector inspecting magic bytes, container headers (ZIP/RIFF/ISO-BMFF),
 * text preambles, MIME types, and file extensions without trusting extensions blindly.
 */
object FileDetectionEngine {

    fun detect(
        fileName: String,
        bytes: ByteArray,
        mimeType: String? = null
    ): DetectedFileInfo {
        val ext = extractExtension(fileName)
        val cleanMime = mimeType?.lowercase()?.trim()?.takeIf { it.isNotEmpty() }

        if (bytes.isEmpty()) {
            val fmt = FileFormatId.fromExtension(ext)
            return DetectedFileInfo(
                fileName = fileName,
                extension = ext,
                mimeType = cleanMime,
                sizeBytes = 0L,
                format = fmt,
                category = fmt.category,
                detectionSource = if (fmt != FileFormatId.UNKNOWN) "extension(empty)" else "none",
                signatureSummary = "Empty file (0 bytes)"
            )
        }

        // 1. Binary Magic Signatures
        detectBinaryMagic(bytes, ext)?.let { (fmt, src, desc) ->
            return DetectedFileInfo(fileName, ext, cleanMime, bytes.size.toLong(), fmt, fmt.category, src, desc)
        }

        // 2. ZIP container differentiation (USDZ vs 3MF vs AMF vs standard ZIP)
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())
        ) {
            val zipDetected = detectZipContainerSubtype(bytes, ext)
            return DetectedFileInfo(
                fileName, ext, cleanMime, bytes.size.toLong(),
                zipDetected.first, zipDetected.first.category,
                "magic(ZIP)", zipDetected.second
            )
        }

        // 3. Textual / XML / JSON preambles
        detectTextSignature(bytes, ext)?.let { (fmt, src, desc) ->
            return DetectedFileInfo(fileName, ext, cleanMime, bytes.size.toLong(), fmt, fmt.category, src, desc)
        }

        // 4. Extension fallback (e.g., OBJ without header comment, IGES/TXT/AMF)
        val byExt = FileFormatId.fromExtension(ext)
        if (byExt != FileFormatId.UNKNOWN) {
            return DetectedFileInfo(
                fileName, ext, cleanMime, bytes.size.toLong(),
                byExt, byExt.category, "extension",
                "Matched .$ext extension (${byExt.label})"
            )
        }

        // 5. MIME fallback
        val byMime = formatFromMime(cleanMime)
        if (byMime != FileFormatId.UNKNOWN) {
            return DetectedFileInfo(
                fileName, ext, cleanMime, bytes.size.toLong(),
                byMime, byMime.category, "mime",
                "Matched MIME $cleanMime (${byMime.label})"
            )
        }

        return DetectedFileInfo(
            fileName, ext, cleanMime, bytes.size.toLong(),
            FileFormatId.UNKNOWN, IoAssetCategory.UNSUPPORTED, "unmatched",
            "No recognized signature, MIME type, or supported extension"
        )
    }

    fun extractExtension(fileName: String): String {
        return NativeCoreBridge.extractExtension(fileName)
    }

    private fun detectBinaryMagic(bytes: ByteArray, ext: String): Triple<FileFormatId, String, String>? {
        val n = bytes.size
        // glTF Binary (GLB / VRM)
        if (n >= 12 && bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()
        ) {
            val isVrm = ext == "vrm" || asciiContains(bytes, minOf(n, 4096), "\"VRM\"") ||
                asciiContains(bytes, minOf(n, 4096), "\"VRMC_vrm\"")
            return if (isVrm) {
                Triple(FileFormatId.VRM, "magic(glTF+VRM)", "VRM binary glTF container")
            } else {
                Triple(FileFormatId.GLB, "magic(glTF)", "Binary glTF 2.0 (GLB)")
            }
        }
        // PNG
        if (n >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return Triple(FileFormatId.PNG, "magic(PNG)", "PNG raster image signature")
        }
        // JPEG
        if (n >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return Triple(FileFormatId.JPG, "magic(JPEG)", "JPEG image signature")
        }
        // GIF
        if (n >= 6 && asciiPrefix(bytes, "GIF87a") || n >= 6 && asciiPrefix(bytes, "GIF89a")) {
            return Triple(FileFormatId.GIF, "magic(GIF)", "GIF87a/89a image stream")
        }
        // RIFF -> WEBP or WAV
        if (n >= 12 && asciiPrefix(bytes, "RIFF")) {
            val form = String(bytes, 8, 4, Charsets.US_ASCII)
            if (form == "WEBP") return Triple(FileFormatId.WEBP, "magic(RIFF+WEBP)", "RIFF WebP container")
            if (form == "WAVE") return Triple(FileFormatId.WAV, "magic(RIFF+WAVE)", "RIFF WAVE audio")
        }
        // BMP
        if (n >= 14 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte() && (ext == "bmp" || ext == "dib" || ext.isEmpty())) {
            return Triple(FileFormatId.BMP, "magic(BM)", "Windows BMP bitmap")
        }
        // TIFF
        if (n >= 4 && ((bytes[0] == 0x49.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x2A.toByte() && bytes[3] == 0x00.toByte()) ||
                (bytes[0] == 0x4D.toByte() && bytes[1] == 0x4D.toByte() && bytes[2] == 0x00.toByte() && bytes[3] == 0x2A.toByte()))
        ) {
            return Triple(FileFormatId.TIFF, "magic(TIFF)", "TIFF IFD raster image")
        }
        // ICO
        if (n >= 6 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() && bytes[2] == 1.toByte() && bytes[3] == 0.toByte() && (ext == "ico" || ext.isEmpty())) {
            return Triple(FileFormatId.ICO, "magic(ICO)", "Windows ICO icon directory")
        }
        // PSD
        if (n >= 4 && asciiPrefix(bytes, "8BPS")) {
            return Triple(FileFormatId.PSD, "magic(8BPS)", "Adobe Photoshop PSD document")
        }
        // OpenEXR
        if (n >= 4 && bytes[0] == 0x76.toByte() && bytes[1] == 0x2F.toByte() && bytes[2] == 0x31.toByte() && bytes[3] == 0x01.toByte()) {
            return Triple(FileFormatId.EXR, "magic(EXR)", "OpenEXR HDR image")
        }
        // Radiance HDR
        if (asciiPrefix(bytes, "#?RADIANCE") || asciiPrefix(bytes, "#?RGBE")) {
            return Triple(FileFormatId.HDR, "magic(RGBE)", "Radiance RGBE HDR image")
        }
        // FBX Binary
        if (asciiPrefix(bytes, "Kaydara FBX Binary")) {
            return Triple(FileFormatId.FBX, "magic(FBX)", "Kaydara FBX binary stream")
        }
        // USDC Crate
        if (asciiPrefix(bytes, "PXR-USDC")) {
            val fmt = if (ext == "usd") FileFormatId.USD else FileFormatId.USDC
            return Triple(fmt, "magic(PXR-USDC)", "Pixar binary USD Crate")
        }
        // BLEND
        if (asciiPrefix(bytes, "BLENDER")) {
            return Triple(FileFormatId.BLEND, "magic(BLENDER)", "Blender DNA binary file")
        }
        // 3DS
        if (n >= 6 && bytes[0] == 0x4D.toByte() && bytes[1] == 0x4D.toByte() && (ext == "3ds" || ext.isEmpty())) {
            return Triple(FileFormatId.FMT_3DS, "magic(0x4D4D)", "Autodesk 3DS main chunk")
        }
        // AI (PDF or PostScript)
        if (ext == "ai" && (asciiPrefix(bytes, "%PDF-") || asciiPrefix(bytes, "%!PS-Adobe"))) {
            val kind = if (asciiPrefix(bytes, "%PDF-")) "PDF-compatible Adobe Illustrator" else "PostScript Adobe Illustrator"
            return Triple(FileFormatId.AI, "magic(AI)", kind)
        }
        // MP4 ISO-BMFF
        if (n >= 12 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()) {
            return Triple(FileFormatId.MP4, "magic(ftyp)", "ISO-BMFF MP4 media container")
        }
        // WebM EBML
        if (n >= 4 && bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() && bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()) {
            return Triple(FileFormatId.WEBM, "magic(EBML)", "EBML/WebM video container")
        }
        // OGG
        if (n >= 4 && asciiPrefix(bytes, "OggS")) {
            return Triple(FileFormatId.OGG, "magic(OggS)", "Ogg bitstream container")
        }
        // MP3 (ID3 or frame sync)
        if (n >= 3 && (asciiPrefix(bytes, "ID3") ||
                (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0 && ext == "mp3"))
        ) {
            return Triple(FileFormatId.MP3, "magic(MP3)", "MP3 MPEG audio stream")
        }
        // Binary STL exact length heuristic (strict to avoid colliding with raw text)
        if (ext == "stl" && n >= 84) {
            val triCount = ByteBuffer.wrap(bytes, 80, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            if (84L + triCount * 50L == n.toLong()) {
                return Triple(FileFormatId.STL, "structure(STL-bin)", "Binary STL ($triCount triangles)")
            }
        }
        return null
    }

    private fun detectZipContainerSubtype(bytes: ByteArray, ext: String): Pair<FileFormatId, String> {
        var has3mfModel = false
        var hasContentTypes = false
        var hasUsdaOrUsdc = false
        var hasAmf = false
        var entryCount = 0
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (entryCount < 128) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    val name = entry.name.lowercase()
                    if (name == "[content_types].xml") hasContentTypes = true
                    if (name.endsWith(".model")) has3mfModel = true
                    if (name.endsWith(".usda") || name.endsWith(".usdc") || name.endsWith(".usd")) hasUsdaOrUsdc = true
                    if (name.endsWith(".amf") && entryCount == 1) hasAmf = true
                }
            }
        }
        return when {
            ext == "usdz" || (hasUsdaOrUsdc && ext != "zip") ->
                FileFormatId.USDZ to "USDZ package ($entryCount entries)"
            ext == "3mf" || (has3mfModel && hasContentTypes) ->
                FileFormatId.FMT_3MF to "3MF manufacturing ZIP package ($entryCount entries)"
            ext == "amf" || hasAmf ->
                FileFormatId.AMF to "Compressed AMF package"
            else -> FileFormatId.ZIP to "Standard ZIP archive ($entryCount+ entries)"
        }
    }

    private fun detectTextSignature(bytes: ByteArray, ext: String): Triple<FileFormatId, String, String>? {
        val sampleLen = minOf(bytes.size, 8192)
        val rawSample = String(bytes, 0, sampleLen, Charsets.UTF_8).removePrefix("\uFEFF")
        val trimmed = rawSample.trimStart()
        val lower = trimmed.lowercase()

        if (lower.startsWith("#usda")) {
            val fmt = if (ext == "usd") FileFormatId.USD else FileFormatId.USDA
            return Triple(fmt, "preamble(#usda)", "ASCII Universal Scene Description")
        }
        if (lower.startsWith("hierarchy") && (ext == "bvh" || lower.contains("root ") || lower.contains("motion"))) {
            return Triple(FileFormatId.BVH, "preamble(HIERARCHY)", "Biovision Hierarchy BVH motion capture")
        }
        if (lower.startsWith("iso-10303-21;")) {
            return Triple(FileFormatId.STEP, "preamble(STEP)", "ISO-10303-21 STEP CAD exchange")
        }
        if (lower.startsWith("ply\n") || lower.startsWith("ply\r\n") || lower.startsWith("ply ")) {
            return Triple(FileFormatId.PLY, "preamble(ply)", "PLY polygon file")
        }
        if (lower.contains("fbxheaderextension:") || (lower.startsWith("; fbx") && ext == "fbx")) {
            return Triple(FileFormatId.FBX, "preamble(FBX-ASCII)", "ASCII Autodesk FBX scene")
        }
        if (lower.startsWith("solid ") && (lower.contains("facet") || ext == "stl")) {
            return Triple(FileFormatId.STL, "preamble(STL-ASCII)", "ASCII STL solid mesh")
        }
        if (lower.startsWith("<svg") || (lower.contains("<svg") && (ext == "svg" || lower.contains("http://www.w3.org/2000/svg")))) {
            return Triple(FileFormatId.SVG, "xml(<svg>)", "Scalable Vector Graphics")
        }
        if (lower.contains("<collada")) {
            return Triple(FileFormatId.DAE, "xml(<COLLADA>)", "Collada DAE 3D document")
        }
        if (lower.contains("<x3d")) {
            return Triple(FileFormatId.X3D, "xml(<X3D>)", "Extensible 3D XML scene")
        }
        if (lower.contains("<amf")) {
            return Triple(FileFormatId.AMF, "xml(<amf>)", "Additive Manufacturing Format XML")
        }
        if (lower.startsWith("{") || lower.startsWith("[")) {
            if (rawSample.contains("\"heaven_studio_project\"") ||
                (rawSample.contains("\"metadata\"") && rawSample.contains("\"schemaVersion\""))
            ) {
                return Triple(FileFormatId.HSTUDIO, "json(hstudio)", "HEAVEN EDITOR STUDIO Project JSON")
            }
            if (ext == "vrm" || rawSample.contains("\"VRM\"") || rawSample.contains("\"VRMC_vrm\"")) {
                return Triple(FileFormatId.VRM, "json(VRM)", "VRM glTF scene")
            }
            if (ext == "gltf" || (rawSample.contains("\"asset\"") && (rawSample.contains("\"meshes\"") || rawSample.contains("\"nodes\"")))) {
                return Triple(FileFormatId.GLTF, "json(glTF)", "glTF 2.0 JSON scene")
            }
            if (ext == "json" || ext == "hstudio" || ext.isEmpty()) {
                return Triple(FileFormatId.JSON, "json", "JSON structured document")
            }
        }
        if (lower.startsWith("<?xml") && ext != "dae" && ext != "x3d" && ext != "svg" && ext != "amf") {
            return Triple(FileFormatId.XML, "preamble(<?xml)", "XML structured document")
        }
        // IGES 80-char fixed columns with section letter at col 73 (index 72)
        if ((ext == "iges" || ext == "igs") && rawSample.length >= 80 && rawSample[72] in listOf('S', 'G', 'D', 'P', 'T')) {
            return Triple(FileFormatId.IGES, "structure(IGES-80col)", "IGES 80-column CAD file")
        }
        return null
    }

    private fun formatFromMime(mime: String?): FileFormatId = when {
        mime == null -> FileFormatId.UNKNOWN
        mime == "image/png" -> FileFormatId.PNG
        mime == "image/jpeg" || mime == "image/jpg" -> FileFormatId.JPG
        mime == "image/webp" -> FileFormatId.WEBP
        mime == "image/bmp" -> FileFormatId.BMP
        mime == "image/tiff" -> FileFormatId.TIFF
        mime == "image/gif" -> FileFormatId.GIF
        mime == "image/svg+xml" -> FileFormatId.SVG
        mime == "image/x-icon" || mime == "image/vnd.microsoft.icon" -> FileFormatId.ICO
        mime == "model/gltf-binary" -> FileFormatId.GLB
        mime == "model/gltf+json" -> FileFormatId.GLTF
        mime == "model/obj" -> FileFormatId.OBJ
        mime == "model/stl" -> FileFormatId.STL
        mime == "model/vnd.usdz+zip" -> FileFormatId.USDZ
        mime == "model/3mf" -> FileFormatId.FMT_3MF
        mime == "video/mp4" -> FileFormatId.MP4
        mime == "video/webm" -> FileFormatId.WEBM
        mime == "audio/wav" || mime == "audio/x-wav" -> FileFormatId.WAV
        mime == "audio/mpeg" -> FileFormatId.MP3
        mime == "audio/ogg" -> FileFormatId.OGG
        mime == "application/json" -> FileFormatId.JSON
        mime == "application/xml" || mime == "text/xml" -> FileFormatId.XML
        mime == "application/zip" -> FileFormatId.ZIP
        mime == "text/plain" -> FileFormatId.TXT
        else -> FileFormatId.UNKNOWN
    }

    private fun asciiPrefix(bytes: ByteArray, prefix: String): Boolean {
        if (bytes.size < prefix.length) return false
        for (i in prefix.indices) {
            if ((bytes[i].toInt() and 0xFF) != prefix[i].code) return false
        }
        return true
    }

    private fun asciiContains(bytes: ByteArray, limit: Int, needle: String): Boolean {
        val text = String(bytes, 0, minOf(bytes.size, limit), Charsets.ISO_8859_1)
        return text.contains(needle)
    }
}
