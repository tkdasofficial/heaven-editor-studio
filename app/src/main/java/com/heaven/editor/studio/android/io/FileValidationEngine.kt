package com.heaven.editor.studio.android.io

import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/**
 * Validates structural file integrity, discovers external dependencies (.mtl, .bin, textures),
 * flags missing companion assets, and blocks unsafe archive traversal (zip-slip) paths.
 */
object FileValidationEngine {

    private const val DEFAULT_MAX_FILE_BYTES = 64 * 1024 * 1024

    fun validate(
        detected: DetectedFileInfo,
        bytes: ByteArray,
        availableSiblings: Set<String> = emptySet(),
        maxBytes: Int = DEFAULT_MAX_FILE_BYTES
    ): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        val deps = mutableListOf<DependencyRef>()

        if (bytes.isEmpty()) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "EMPTY_FILE", "File '${detected.fileName}' is empty (0 bytes).")
            return ValidationReport(false, detected.format, issues, deps)
        }
        if (bytes.size > maxBytes) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "FILE_TOO_LARGE", "File exceeds safety limit (${maxBytes / (1024 * 1024)} MB).")
            return ValidationReport(false, detected.format, issues, deps)
        }
        if (detected.format == FileFormatId.UNKNOWN || !detected.format.canImport) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "UNSUPPORTED", "Format '${detected.extension.ifBlank { "unknown" }}' is not supported.")
            return ValidationReport(false, detected.format, issues, deps)
        }

        when (detected.format) {
            FileFormatId.HSTUDIO -> validateHStudioJson(bytes, issues)
            FileFormatId.GLB, FileFormatId.VRM -> validateGlbHeader(bytes, issues)
            FileFormatId.GLTF -> discoverGltfDependencies(bytes, availableSiblings, deps, issues)
            FileFormatId.OBJ -> discoverObjDependencies(bytes, availableSiblings, deps, issues)
            FileFormatId.DAE -> discoverXmlHrefDependencies(bytes, availableSiblings, deps, issues, "<init_from>")
            FileFormatId.PNG -> validatePng(bytes, issues)
            FileFormatId.BMP -> validateBmp(bytes, issues)
            FileFormatId.PSD -> validatePsd(bytes, issues)
            FileFormatId.EXR -> validateExr(bytes, issues)
            FileFormatId.WAV -> validateWav(bytes, issues)
            FileFormatId.BVH -> validateBvh(bytes, issues)
            FileFormatId.ZIP, FileFormatId.USDZ, FileFormatId.FMT_3MF -> validateZipSafety(bytes, detected.format, issues)
            else -> Unit
        }

        val missing = deps.filter { !it.resolved }.map { it.rawPath }.distinct()
        if (missing.isNotEmpty()) {
            issues += ValidationIssue(
                ValidationSeverity.WARNING,
                "MISSING_DEPENDENCIES",
                "Missing ${missing.size} external dependency file(s): ${missing.take(4).joinToString(", ")}"
            )
        }

        val hasError = issues.any { it.severity == ValidationSeverity.ERROR }
        return ValidationReport(
            isValid = !hasError,
            format = detected.format,
            issues = issues,
            dependencies = deps,
            missingDependencies = missing
        )
    }

    fun isSafeArchiveEntryPath(rawPath: String): Boolean {
        return NativeCoreBridge.isSafeArchivePath(rawPath)
    }

    private fun validateHStudioJson(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        val text = String(bytes, Charsets.UTF_8)
        if (!NativeCoreBridge.validateHStudioJson(text)) {
            issues += ValidationIssue(
                ValidationSeverity.ERROR,
                "HSTUDIO_INVALID",
                "Invalid HEAVEN EDITOR STUDIO project file."
            )
        }
    }

    private fun validateGlbHeader(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 20) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "GLB_TRUNCATED", "GLB container header is truncated (< 20 bytes).")
            return
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bb.getInt(0) != 0x46546C67) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "GLB_MAGIC", "Invalid GLB magic header.")
            return
        }
        val version = bb.getInt(4)
        if (version != 2) {
            issues += ValidationIssue(ValidationSeverity.WARNING, "GLB_VERSION", "Unexpected glTF binary version $version (expected 2).")
        }
        val declaredLen = bb.getInt(8)
        if (declaredLen > bytes.size) {
            issues += ValidationIssue(ValidationSeverity.WARNING, "GLB_LENGTH", "GLB declared length ($declaredLen) exceeds actual bytes (${bytes.size}); attempting partial read.")
        }
    }

    private fun discoverGltfDependencies(
        bytes: ByteArray,
        siblings: Set<String>,
        deps: MutableList<DependencyRef>,
        issues: MutableList<ValidationIssue>
    ) {
        val text = String(bytes, Charsets.UTF_8)
        val root = runCatching { PureJsonCodec.parseObject(text) }.getOrNull()
        if (root == null) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "GLTF_JSON", "Invalid GLTF JSON structure.")
            return
        }
        @Suppress("UNCHECKED_CAST")
        val buffers = root["buffers"] as? List<Map<String, Any?>> ?: emptyList()
        for (buf in buffers) {
            val uri = buf["uri"] as? String ?: continue
            if (!uri.startsWith("data:", ignoreCase = true)) {
                val baseName = uri.substringAfterLast('/').substringAfterLast('\\')
                val resolved = hasSiblingMatch(siblings, uri, baseName)
                deps += DependencyRef(uri, "glTF binary buffer", resolved, baseName.takeIf { resolved })
            }
        }
        @Suppress("UNCHECKED_CAST")
        val images = root["images"] as? List<Map<String, Any?>> ?: emptyList()
        for (img in images) {
            val uri = img["uri"] as? String ?: continue
            if (!uri.startsWith("data:", ignoreCase = true)) {
                val baseName = uri.substringAfterLast('/').substringAfterLast('\\')
                val resolved = hasSiblingMatch(siblings, uri, baseName)
                deps += DependencyRef(uri, "glTF texture image", resolved, baseName.takeIf { resolved })
            }
        }
    }

    private fun discoverObjDependencies(
        bytes: ByteArray,
        siblings: Set<String>,
        deps: MutableList<DependencyRef>,
        issues: MutableList<ValidationIssue>
    ) {
        val text = String(bytes, 0, minOf(bytes.size, 512 * 1024), Charsets.UTF_8)
        text.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.startsWith("mtllib ", ignoreCase = true)) {
                val mtlName = trimmed.substring(7).trim()
                if (mtlName.isNotEmpty()) {
                    val base = mtlName.substringAfterLast('/').substringAfterLast('\\')
                    val found = hasSiblingMatch(siblings, mtlName, base)
                    deps += DependencyRef(mtlName, "OBJ Material Library", found, base.takeIf { found })
                }
            }
        }
        if (text.contains('\u0000')) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "OBJ_BINARY", "OBJ file contains null bytes and appears corrupted or binary.")
        }
    }

    private fun discoverXmlHrefDependencies(
        bytes: ByteArray,
        siblings: Set<String>,
        deps: MutableList<DependencyRef>,
        issues: MutableList<ValidationIssue>,
        tagName: String
    ) {
        val text = String(bytes, 0, minOf(bytes.size, 512 * 1024), Charsets.UTF_8)
        val open = tagName
        val close = tagName.replace("<", "</")
        var idx = 0
        while (true) {
            val s = text.indexOf(open, idx, ignoreCase = true)
            if (s < 0) break
            val e = text.indexOf(close, s + open.length, ignoreCase = true)
            if (e < 0) break
            val rawPath = text.substring(s + open.length, e).trim()
            if (rawPath.isNotEmpty() && !rawPath.startsWith("data:")) {
                val base = rawPath.substringAfterLast('/').substringAfterLast('\\')
                val found = hasSiblingMatch(siblings, rawPath, base)
                deps += DependencyRef(rawPath, "External Texture", found, base.takeIf { found })
            }
            idx = e + close.length
        }
        if (!text.contains("<") || !text.contains(">")) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "XML_INVALID", "File does not contain valid XML markup.")
        }
    }

    private fun validatePng(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 24) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "PNG_TRUNCATED", "PNG file header is truncated.")
            return
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val ihdrLen = bb.getInt(8)
        val ihdrTag = String(bytes, 12, 4, Charsets.US_ASCII)
        if (ihdrTag != "IHDR" || ihdrLen != 13) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "PNG_IHDR", "PNG is missing a valid IHDR chunk.")
        }
    }

    private fun validateBmp(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 26 || bytes[0] != 'B'.code.toByte() || bytes[1] != 'M'.code.toByte()) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "BMP_HEADER", "Invalid BMP file signature.")
        }
    }

    private fun validatePsd(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 26 || String(bytes, 0, 4, Charsets.US_ASCII) != "8BPS") {
            issues += ValidationIssue(ValidationSeverity.ERROR, "PSD_HEADER", "Invalid PSD 8BPS header.")
            return
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.getShort(4).toInt()
        if (version != 1) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "PSD_PSB", "PSD version $version (PSB large document) is not supported; standard PSD v1 required.")
        }
    }

    private fun validateExr(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 16 || bytes[0] != 0x76.toByte() || bytes[1] != 0x2F.toByte() ||
            bytes[2] != 0x31.toByte() || bytes[3] != 0x01.toByte()
        ) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "EXR_HEADER", "Invalid OpenEXR magic header.")
        }
    }

    private fun validateWav(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        if (bytes.size < 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "WAV_HEADER", "Invalid RIFF/WAVE audio header.")
        }
    }

    private fun validateBvh(bytes: ByteArray, issues: MutableList<ValidationIssue>) {
        val text = String(bytes, 0, minOf(bytes.size, 262_144), Charsets.UTF_8)
        if (!text.contains("HIERARCHY", ignoreCase = true) || !text.contains("ROOT", ignoreCase = true)) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "BVH_HIERARCHY", "BVH file is missing HIERARCHY / ROOT section.")
        }
        if (!text.contains("MOTION", ignoreCase = true)) {
            issues += ValidationIssue(ValidationSeverity.WARNING, "BVH_NO_MOTION", "BVH contains skeleton hierarchy but no MOTION frame section.")
        }
    }

    private fun validateZipSafety(bytes: ByteArray, format: FileFormatId, issues: MutableList<ValidationIssue>) {
        var unsafeCount = 0
        var entryCount = 0
        val ok = runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (!isSafeArchiveEntryPath(entry.name)) {
                        unsafeCount++
                    }
                    if (entryCount > 20_000) break
                }
            }
        }
        if (ok.isFailure) {
            issues += ValidationIssue(ValidationSeverity.ERROR, "ZIP_CORRUPT", "${format.label} ZIP structure is corrupted or truncated.")
            return
        }
        if (unsafeCount > 0) {
            issues += ValidationIssue(
                ValidationSeverity.ERROR,
                "ZIP_SLIP",
                "Archive contains $unsafeCount unsafe path traversal entry(ies) and was rejected."
            )
        }
    }

    private fun hasSiblingMatch(siblings: Set<String>, rawPath: String, baseName: String): Boolean {
        return siblings.any { cand ->
            cand.equals(rawPath, ignoreCase = true) ||
                cand.substringAfterLast('/').substringAfterLast('\\').equals(baseName, ignoreCase = true)
        }
    }
}
