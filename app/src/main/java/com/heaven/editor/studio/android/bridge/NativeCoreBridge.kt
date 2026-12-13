package com.heaven.editor.studio.android.bridge

import android.os.Build
import com.heaven.editor.studio.android.data.local.NameValidationResult
import java.util.concurrent.atomic.AtomicBoolean

data class CoreProcessedCreationMetadata(
    val summaryDims: String,
    val metadataJson: String
)

data class CoreImportInspection(
    val isValid: Boolean,
    val detectionSource: String,
    val summary: String,
    val errorMessage: String?
)

/**
 * Android JNI bridge to the platform-independent C++23 core (`libheaven_core.so`).
 * Safe in Robolectric / pure-JVM tests where Android NDK `.so` libraries are absent.
 */
object NativeCoreBridge {

    private const val FALLBACK_APP_NAME = "HEAVEN EDITOR STUDIO"
    private const val FALLBACK_LAUNCHER_NAME = "HEAVEN ES"
    private const val FALLBACK_PACKAGE_ID = "com.heaven.editor.studio.android"
    private const val FALLBACK_VERSION_SUMMARY =
        "HEAVEN EDITOR STUDIO | HEAVEN | 1.000.2-alpha (10002) | C++23 Core | Target: Android"

    private val loaded = AtomicBoolean(false)

    private fun isRobolectricOrJvmTest(): Boolean {
        val fingerprint = runCatching { Build.FINGERPRINT }.getOrNull() ?: return true
        return fingerprint.equals("robolectric", ignoreCase = true)
    }

    fun ensureNativeLoaded(): Boolean {
        if (loaded.get()) return true
        if (isRobolectricOrJvmTest()) return false
        return synchronized(this) {
            if (loaded.get()) return@synchronized true
            runCatching {
                System.loadLibrary("heaven_core")
                loaded.set(true)
                true
            }.getOrDefault(false)
        }
    }

    fun isLoaded(): Boolean = loaded.get()

    fun officialAppName(): String =
        if (ensureNativeLoaded()) runCatching { nativeGetOfficialName() }.getOrDefault(FALLBACK_APP_NAME)
        else FALLBACK_APP_NAME

    fun launcherAppName(): String =
        if (ensureNativeLoaded()) runCatching { nativeGetLauncherName() }.getOrDefault(FALLBACK_LAUNCHER_NAME)
        else FALLBACK_LAUNCHER_NAME

    fun packageId(): String =
        if (ensureNativeLoaded()) runCatching { nativeGetPackageId() }.getOrDefault(FALLBACK_PACKAGE_ID)
        else FALLBACK_PACKAGE_ID

    fun coreVersionSummary(): String =
        if (ensureNativeLoaded()) runCatching { nativeGetCoreVersionSummary() }.getOrDefault(FALLBACK_VERSION_SUMMARY)
        else FALLBACK_VERSION_SUMMARY

    fun initializedEngineCount(): Int =
        if (ensureNativeLoaded()) runCatching { nativeGetInitializedEngineCount() }.getOrDefault(0)
        else 0

    fun validateProjectName(rawName: String, existingNames: List<String> = emptyList()): NameValidationResult {
        if (ensureNativeLoaded()) {
            val encoded = runCatching {
                nativeValidateProjectName(rawName, existingNames.toTypedArray())
            }.getOrNull()
            if (encoded != null) {
                val parts = encoded.split('|', limit = 3)
                when (parts.getOrNull(0)) {
                    "OK" -> return NameValidationResult.Valid
                    "CONFLICT" -> return NameValidationResult.Conflict(
                        parts.getOrNull(2).orEmpty().ifBlank { "${rawName.trim()} (2)" }
                    )
                    "INVALID" -> return NameValidationResult.Invalid(
                        parts.getOrNull(1).orEmpty().ifBlank { "Invalid project name." }
                    )
                }
            }
        }
        return validateProjectNameFallback(rawName, existingNames)
    }

    fun processProjectCreationMetadata(
        rawName: String,
        kindId: String,
        widthPx: Int,
        heightPx: Int,
        dpiOrFps: Int,
        orientationOrAspect: String,
        backgroundMode: String,
        colorMode: String,
        existingNames: List<String> = emptyList()
    ): Result<CoreProcessedCreationMetadata> {
        if (ensureNativeLoaded()) {
            val raw = runCatching {
                nativeProcessProjectCreationMetadata(
                    rawName = rawName,
                    kindId = kindId,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    dpiOrFps = dpiOrFps,
                    orientationOrAspect = orientationOrAspect,
                    backgroundMode = backgroundMode,
                    colorMode = colorMode,
                    existingNames = existingNames.toTypedArray()
                )
            }.getOrNull()
            if (raw != null) {
                val parts = raw.split('|', limit = 3)
                if (parts.getOrNull(0) == "OK") {
                    return Result.success(
                        CoreProcessedCreationMetadata(
                            summaryDims = parts.getOrNull(1).orEmpty(),
                            metadataJson = parts.getOrNull(2).orEmpty()
                        )
                    )
                }
                if (parts.getOrNull(0) == "ERROR") {
                    return Result.failure(IllegalArgumentException(parts.getOrNull(1).orEmpty().ifBlank { "Invalid project specification." }))
                }
            }
        }
        val validation = validateProjectNameFallback(rawName, existingNames)
        if (validation is NameValidationResult.Invalid) {
            return Result.failure(IllegalArgumentException(validation.reason))
        }
        val isVideo = kindId.equals("VIDEO_EDITOR", ignoreCase = true) ||
            kindId.equals("ANIMATION_2D", ignoreCase = true)
        val summary = if (isVideo) {
            "${widthPx}×${heightPx} • $dpiOrFps fps"
        } else {
            "${widthPx}×${heightPx} • $dpiOrFps DPI"
        }
        val json = """{"app":"$FALLBACK_APP_NAME","coreStandard":"C++23","name":"${rawName.trim()}","type":"$kindId","summaryDims":"$summary"}"""
        return Result.success(CoreProcessedCreationMetadata(summary, json))
    }

    fun isSafeArchivePath(entryPath: String): Boolean {
        if (ensureNativeLoaded()) {
            return runCatching { nativeIsSafeArchivePath(entryPath) }.getOrDefault(false)
        }
        if (entryPath.isBlank() || entryPath.contains('\u0000')) return false
        if (entryPath.startsWith("/") || entryPath.startsWith("\\")) return false
        if (entryPath.length >= 2 && entryPath[1] == ':' && entryPath[0].isLetter()) return false
        return entryPath.replace('\\', '/').split('/').none { it == ".." }
    }

    fun extractExtension(fileName: String): String {
        if (ensureNativeLoaded()) {
            return runCatching { nativeExtractExtension(fileName) }.getOrNull() ?: extractExtensionFallback(fileName)
        }
        return extractExtensionFallback(fileName)
    }

    fun deriveSuggestedProjectName(fileName: String): String {
        if (ensureNativeLoaded()) {
            return runCatching { nativeDeriveSuggestedProjectName(fileName) }.getOrNull()
                ?: deriveSuggestedNameFallback(fileName)
        }
        return deriveSuggestedNameFallback(fileName)
    }

    fun validateHStudioJson(jsonText: String): Boolean {
        if (ensureNativeLoaded()) {
            return runCatching { nativeValidateHStudioJson(jsonText) }.getOrDefault(false)
        }
        val t = jsonText.removePrefix("\uFEFF").trim()
        return t.startsWith("{") && t.contains("\"metadata\"") &&
            (t.contains("\"heaven_studio_project\"") || t.contains("\"heaven_editor_studio\"") || t.contains("\"type\""))
    }

    fun inspectImportHeader(fileName: String, headerBytes: ByteArray): CoreImportInspection? {
        if (!ensureNativeLoaded()) return null
        val encoded = runCatching { nativeInspectImportHeader(fileName, headerBytes) }.getOrNull() ?: return null
        val parts = encoded.split('|', limit = 4)
        return CoreImportInspection(
            isValid = parts.getOrNull(0) == "1",
            detectionSource = parts.getOrNull(1).orEmpty(),
            summary = parts.getOrNull(2).orEmpty(),
            errorMessage = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
        )
    }

    private fun validateProjectNameFallback(rawName: String, existingNames: List<String>): NameValidationResult {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return NameValidationResult.Invalid("Project name cannot be empty.")
        if (trimmed.length > 64) return NameValidationResult.Invalid("Project name must be 64 characters or fewer.")
        val forbidden = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
        if (trimmed.any { it in forbidden || it.code < 0x20 }) {
            return NameValidationResult.Invalid("Name cannot contain / \\ : * ? \" < > | characters.")
        }
        if (existingNames.any { it.trim().equals(trimmed, ignoreCase = true) }) {
            var counter = 2
            var candidate = "$trimmed ($counter)"
            while (existingNames.any { it.trim().equals(candidate, ignoreCase = true) }) {
                counter++
                candidate = "$trimmed ($counter)"
            }
            return NameValidationResult.Conflict(candidate)
        }
        return NameValidationResult.Valid
    }

    private fun extractExtensionFallback(fileName: String): String {
        val lower = fileName.trim().lowercase()
        if (lower.endsWith(".hstudio.json")) return "hstudio"
        val dot = lower.lastIndexOf('.')
        if (dot < 0 || dot == lower.length - 1) return ""
        return lower.substring(dot + 1)
    }

    private fun deriveSuggestedNameFallback(fileName: String): String {
        var trimmed = fileName.trim()
        if (trimmed.isEmpty()) return "Imported Project"
        trimmed = if (trimmed.lowercase().endsWith(".hstudio.json")) {
            trimmed.dropLast(13)
        } else {
            val dot = trimmed.lastIndexOf('.')
            if (dot > 0) trimmed.substring(0, dot) else trimmed
        }.trim()
        return trimmed.ifEmpty { "Imported Project" }.take(56)
    }

    private external fun nativeGetOfficialName(): String
    private external fun nativeGetLauncherName(): String
    private external fun nativeGetPackageId(): String
    private external fun nativeGetCoreVersionSummary(): String
    private external fun nativeGetInitializedEngineCount(): Int
    private external fun nativeValidateProjectName(rawName: String, existingNames: Array<String>): String
    private external fun nativeProcessProjectCreationMetadata(
        rawName: String,
        kindId: String,
        widthPx: Int,
        heightPx: Int,
        dpiOrFps: Int,
        orientationOrAspect: String,
        backgroundMode: String,
        colorMode: String,
        existingNames: Array<String>
    ): String
    private external fun nativeIsSafeArchivePath(entryPath: String): Boolean
    private external fun nativeExtractExtension(fileName: String): String
    private external fun nativeDeriveSuggestedProjectName(fileName: String): String
    private external fun nativeValidateHStudioJson(jsonText: String): Boolean
    private external fun nativeInspectImportHeader(fileName: String, headerBytes: ByteArray): String
}
