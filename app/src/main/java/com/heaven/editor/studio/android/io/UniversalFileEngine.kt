package com.heaven.editor.studio.android.io

import com.heaven.editor.studio.android.domain.model.ProjectDocument
import com.heaven.editor.studio.android.io.codecs2d.PlatformRasterCodecHook
import com.heaven.editor.studio.android.io.codecs2d.Universal2DEngine
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import com.heaven.editor.studio.android.io.media.MediaAndArchiveEngine

/**
 * Single pure-JVM entry point for universal detection, validation, import parsing, and export encoding.
 */
object UniversalFileEngine {

    fun inspectAndDecode(
        fileName: String,
        bytes: ByteArray,
        mimeType: String? = null,
        options: ImportOptions = ImportOptions(),
        rasterHook: PlatformRasterCodecHook? = null,
        projectDecoder: ((String) -> ProjectDocument)? = null,
        mediaInspector: ((FileFormatId, ByteArray, String) -> MediaAssetInfo?)? = null
    ): UniversalImportResult {
        val detected = FileDetectionEngine.detect(fileName, bytes, mimeType)
        val validation = FileValidationEngine.validate(
            detected = detected,
            bytes = bytes,
            availableSiblings = options.siblingFiles.keys,
            maxBytes = options.maxBytes
        )
        StudioIoLogger.info("Detect", "Detected ${detected.fileName} -> ${detected.format.label} via ${detected.detectionSource}")

        if (!validation.isValid) {
            val errMsg = validation.errors.firstOrNull() ?: "File validation failed."
            StudioIoLogger.error("Validate", "${detected.fileName}: $errMsg")
            return UniversalImportResult(detected, validation, null, errMsg)
        }

        return runCatching {
            when (detected.category) {
                IoAssetCategory.PROJECT -> {
                    val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                    val doc = projectDecoder?.invoke(text)
                        ?: throw IllegalStateException("Project JSON decoder unavailable.")
                    val summary = "HEAVEN EDITOR STUDIO ${doc.metadata.type.label} project '${doc.metadata.name}'."
                    UniversalImportResult(detected, validation, UniversalImportPayload.Project(doc), summary)
                }
                IoAssetCategory.MODEL_3D -> {
                    val scene = Universal3DEngine.importScene3D(detected.format, bytes, fileName, options)
                    val mergedIssues = validation.issues.toMutableList()
                    scene.warnings.forEach { w -> mergedIssues += ValidationIssue(ValidationSeverity.WARNING, "CODEC_WARN", w) }
                    val finalReport = validation.copy(
                        issues = mergedIssues.distinctBy { it.message },
                        dependencies = (validation.dependencies + scene.dependencies).distinctBy { it.rawPath }
                    )
                    val summary = if (scene.meshes.isEmpty() && scene.skins.isNotEmpty()) {
                        "${detected.format.label}: ${scene.skins.sumOf { it.jointNames.size }} joint(s), ${scene.animations.size} animation clip(s)"
                    } else {
                        "${detected.format.label}: ${scene.meshes.size} mesh(es), ${scene.totalVertices} verts, ${scene.totalTriangles} tris" +
                            if (scene.animations.isNotEmpty()) ", ${scene.animations.size} animation clip(s)" else ""
                    }
                    UniversalImportResult(detected, finalReport, UniversalImportPayload.Scene3D(scene), summary)
                }
                IoAssetCategory.IMAGE_2D -> {
                    val doc2d = Universal2DEngine.importDocument2D(detected.format, bytes, fileName, rasterHook)
                    val mergedIssues = validation.issues.toMutableList()
                    doc2d.warnings.forEach { w -> mergedIssues += ValidationIssue(ValidationSeverity.WARNING, "IMG_WARN", w) }
                    val summary = "${detected.format.label}: ${doc2d.width}×${doc2d.height} px, ${doc2d.frames.size} frame(s), ${doc2d.frames.firstOrNull()?.layers?.size ?: 1} layer(s)"
                    UniversalImportResult(detected, validation.copy(issues = mergedIssues), UniversalImportPayload.Doc2D(doc2d), summary)
                }
                IoAssetCategory.VIDEO -> {
                    val info = mediaInspector?.invoke(detected.format, bytes, fileName)
                        ?: if (detected.format == FileFormatId.MP4) MediaAndArchiveEngine.inspectMp4(bytes, fileName)
                        else MediaAndArchiveEngine.inspectWebm(bytes, fileName)
                    val durText = info.durationMs?.let { "${it / 1000.0}s" } ?: "unknown duration"
                    UniversalImportResult(detected, validation, UniversalImportPayload.Media(info, bytes), "${info.codecSummary} ($durText)")
                }
                IoAssetCategory.AUDIO -> {
                    val info = when (detected.format) {
                        FileFormatId.WAV -> MediaAndArchiveEngine.inspectWav(bytes, fileName)
                        FileFormatId.MP3 -> MediaAndArchiveEngine.inspectMp3(bytes, fileName)
                        FileFormatId.OGG -> MediaAndArchiveEngine.inspectOgg(bytes, fileName)
                        else -> mediaInspector?.invoke(detected.format, bytes, fileName)
                            ?: throw IllegalArgumentException("Unsupported audio format.")
                    }
                    val durText = info.durationMs?.let { String.format(java.util.Locale.US, "%.2fs", it / 1000.0) } ?: "stream"
                    UniversalImportResult(detected, validation, UniversalImportPayload.Media(info, bytes), "${info.codecSummary} ($durText)")
                }
                IoAssetCategory.DATA_TEXT -> {
                    val (content, meta) = MediaAndArchiveEngine.inspectTextData(detected.format, bytes, fileName)
                    UniversalImportResult(
                        detected, validation,
                        UniversalImportPayload.TextData(detected.format, fileName, content, meta),
                        "${detected.format.label}: ${meta.entries.joinToString { "${it.key}=${it.value}" }}"
                    )
                }
                IoAssetCategory.ARCHIVE -> {
                    val (inspection, extracted) = MediaAndArchiveEngine.inspectZipArchive(bytes, fileName)
                    val primaryCandidates = extracted.entries.filter { (name, _) ->
                        val f = FileFormatId.fromExtension(FileDetectionEngine.extractExtension(name))
                        f.category == IoAssetCategory.MODEL_3D || f.category == IoAssetCategory.IMAGE_2D || f == FileFormatId.HSTUDIO
                    }.take(16)
                    val nested = primaryCandidates.mapNotNull { (entryPath, entryBytes) ->
                        val siblingOpts = options.copy(siblingFiles = extracted + options.siblingFiles)
                        runCatching {
                            inspectAndDecode(
                                fileName = entryPath.substringAfterLast('/'),
                                bytes = entryBytes,
                                options = siblingOpts,
                                rasterHook = rasterHook,
                                projectDecoder = projectDecoder
                            )
                        }.getOrNull()
                    }
                    UniversalImportResult(
                        detected, validation,
                        UniversalImportPayload.Archive(inspection, nested),
                        "ZIP archive: ${inspection.totalEntries} safe entries (${nested.size} importable asset(s))"
                    )
                }
                IoAssetCategory.UNSUPPORTED -> {
                    UniversalImportResult(detected, validation, null, "Unsupported file format '${detected.extension}'.")
                }
            }
        }.getOrElse { err ->
            val msg = err.localizedMessage ?: err.javaClass.simpleName
            StudioIoLogger.error("Import", "$fileName failed: $msg")
            val failedReport = validation.copy(
                isValid = false,
                issues = validation.issues + ValidationIssue(ValidationSeverity.ERROR, "DECODE_FAILED", msg)
            )
            UniversalImportResult(detected, failedReport, null, msg)
        }
    }

    fun exportProject(
        doc: ProjectDocument,
        format: FileFormatId,
        baseName: String,
        options3D: ExportOptions3D = ExportOptions3D(),
        options2D: ExportOptions2D = ExportOptions2D(),
        projectEncoder: ((ProjectDocument) -> String)? = null,
        rasterHook: PlatformRasterCodecHook? = null
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { doc.metadata.name.ifBlank { "heaven_export" } }
        return when (format.category) {
            IoAssetCategory.PROJECT -> {
                val json = projectEncoder?.invoke(doc) ?: throw IllegalStateException("Project encoder missing.")
                UniversalExportOutput(FileFormatId.HSTUDIO, "$cleanBase.hstudio.json", json.toByteArray(Charsets.UTF_8))
            }
            IoAssetCategory.MODEL_3D -> {
                val scene = Universal3DEngine.fromProjectDocument(doc, options3D)
                Universal3DEngine.exportScene3D(scene, format, cleanBase, options3D)
            }
            IoAssetCategory.IMAGE_2D -> {
                Universal2DEngine.export2D(doc, format, cleanBase, options2D, rasterHook)
            }
            IoAssetCategory.DATA_TEXT -> {
                if (format == FileFormatId.JSON && projectEncoder != null) {
                    UniversalExportOutput(FileFormatId.JSON, "$cleanBase.json", projectEncoder(doc).toByteArray(Charsets.UTF_8))
                } else {
                    throw IllegalArgumentException("Cannot export project as ${format.label}.")
                }
            }
            else -> throw IllegalArgumentException("Export to ${format.label} is not supported.")
        }
    }
}
