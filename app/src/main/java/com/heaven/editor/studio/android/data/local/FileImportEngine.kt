package com.heaven.editor.studio.android.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.MeshImportResult
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs2d.Universal2DEngine
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

sealed interface PendingImportPayload {
    data class NativeProject(val document: ProjectDocument) : PendingImportPayload
    data class RasterImage(val uriString: String, val widthPx: Int, val heightPx: Int) : PendingImportPayload
    data class Mesh3D(val parsed: MeshImportResult) : PendingImportPayload
    data class Scene3D(val scene: UniversalScene3D) : PendingImportPayload
    data class Doc2D(val document: UniversalDocument2D) : PendingImportPayload
    data class MediaAsset(val info: MediaAssetInfo, val rawBytes: ByteArray? = null) : PendingImportPayload
    data class TextDocument(val format: FileFormatId, val title: String, val content: String, val metadata: Map<String, String>) : PendingImportPayload
    data class ArchivePack(val inspection: ArchiveInspectionResult, val nestedResults: List<UniversalImportResult>) : PendingImportPayload
}

data class ImportInspectionOutcome(
    val candidate: ImportFileCandidate,
    val uiState: ImportUiState,
    val compatibilitySummary: String,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
    val conflictProjectId: String? = null,
    val payload: PendingImportPayload? = null,
    val detectedCategory: IoAssetCategory = IoAssetCategory.UNSUPPORTED,
    val detectedFormat: FileFormatId = FileFormatId.UNKNOWN,
    val missingDependencies: List<String> = emptyList(),
    val metadataDetails: Map<String, String> = emptyMap(),
    val nestedImportCount: Int = 0
)

object FileImportEngine {

    private const val MAX_FILE_BYTES = 48 * 1024 * 1024

    private data class ReadUriRecord(
        val uri: Uri,
        val fileName: String,
        val extension: String,
        val mime: String,
        val fileSize: Long?,
        val bytes: ByteArray?
    )

    suspend fun inspectUri(
        context: Context,
        uri: Uri,
        findConflictIdByName: suspend (String) -> String?
    ): ImportInspectionOutcome {
        return inspectMultipleUris(context, listOf(uri), findConflictIdByName).first()
    }

    suspend fun inspectMultipleUris(
        context: Context,
        uris: List<Uri>,
        findConflictIdByName: suspend (String) -> String?
    ): List<ImportInspectionOutcome> {
        if (uris.isEmpty()) return emptyList()
        val hook = AndroidPlatformIoHook(context)
        val records = uris.map { readUriRecord(context, it) }

        val siblingFiles = HashMap<String, ByteArray>()
        records.forEach { rec ->
            if (rec.bytes != null && rec.fileName.isNotBlank()) {
                siblingFiles[rec.fileName] = rec.bytes
                siblingFiles[rec.fileName.lowercase()] = rec.bytes
            }
        }

        val hasPrimary3DBatch = records.any { r ->
            val fmt = FileFormatId.fromExtension(r.extension)
            fmt == FileFormatId.OBJ || fmt == FileFormatId.GLTF || fmt == FileFormatId.DAE
        }

        val filteredRecords = if (records.size > 1 && hasPrimary3DBatch) {
            records.filterNot { r -> r.extension == "mtl" || r.extension == "bin" }
        } else records

        return filteredRecords.map { rec ->
            inspectRecord(rec, siblingFiles, hook, findConflictIdByName)
        }
    }

    private suspend fun inspectRecord(
        rec: ReadUriRecord,
        siblingFiles: Map<String, ByteArray>,
        hook: AndroidPlatformIoHook,
        findConflictIdByName: suspend (String) -> String?
    ): ImportInspectionOutcome {
        val baseCandidate = ImportFileCandidate(
            uriString = rec.uri.toString(),
            fileName = rec.fileName,
            extension = rec.extension,
            fileSizeBytes = rec.fileSize,
            detectedContentType = rec.mime,
            rawContentIfReadable = null
        )

        val bytes = rec.bytes ?: return ImportInspectionOutcome(
            candidate = baseCandidate,
            uiState = ImportUiState.FAILED,
            compatibilitySummary = "",
            errorMessage = "Unable to read '${rec.fileName}' (unreadable stream or exceeds 48 MB safety limit)."
        )

        val decoded = UniversalFileEngine.inspectAndDecode(
            fileName = rec.fileName,
            bytes = bytes,
            mimeType = rec.mime,
            options = ImportOptions(maxBytes = MAX_FILE_BYTES, siblingFiles = siblingFiles),
            rasterHook = hook,
            projectDecoder = { json -> ProjectJsonCodec.decode(json) },
            mediaInspector = { fmt, b, name -> hook.inspectMediaWithAndroid(fmt, b, name) }
        )

        val fmt = decoded.detected.format
        val correctedCandidate = baseCandidate.copy(
            extension = fmt.primaryExtension.ifEmpty { rec.extension },
            fileSizeBytes = rec.fileSize ?: bytes.size.toLong(),
            detectedContentType = "${rec.mime} (${decoded.detected.detectionSource})"
        )

        if (fmt == FileFormatId.UNKNOWN) {
            return ImportInspectionOutcome(
                candidate = correctedCandidate,
                uiState = ImportUiState.UNSUPPORTED_FORMAT,
                compatibilitySummary = "",
                errorMessage = "Unsupported format '.${rec.extension.ifEmpty { "unknown" }}'.",
                detectedCategory = decoded.detected.category,
                detectedFormat = fmt
            )
        }

        if (!decoded.validation.isValid || decoded.payload == null) {
            val errMsg = decoded.validation.errors.firstOrNull() ?: decoded.summary
            return ImportInspectionOutcome(
                candidate = correctedCandidate,
                uiState = ImportUiState.FAILED,
                compatibilitySummary = decoded.detected.signatureSummary,
                warnings = decoded.validation.warnings,
                errorMessage = errMsg,
                detectedCategory = decoded.detected.category,
                detectedFormat = fmt,
                missingDependencies = decoded.validation.missingDependencies
            )
        }

        val warnings = decoded.validation.warnings.toMutableList()
        val missingDeps = decoded.validation.dependencies.filter { !it.resolved }.map { it.rawPath }
            .ifEmpty { decoded.validation.missingDependencies }

        val (pendingPayload, suggestedProjectName, metadataMap, nestedCount) = when (val p = decoded.payload) {
            is UniversalImportPayload.Project -> {
                Quadruple(
                    PendingImportPayload.NativeProject(p.document),
                    p.document.metadata.name,
                    mapOf("Type" to p.document.metadata.type.label, "Items" to p.document.metadata.itemCount.toString()),
                    0
                )
            }
            is UniversalImportPayload.Scene3D -> {
                val scene = p.scene
                val meta = linkedMapOf(
                    "Meshes" to scene.meshes.size.toString(),
                    "Vertices" to scene.totalVertices.toString(),
                    "Triangles" to scene.totalTriangles.toString(),
                    "Materials" to scene.materials.size.toString()
                )
                if (scene.textures.isNotEmpty()) meta["Textures"] = scene.textures.size.toString()
                if (scene.skins.isNotEmpty()) meta["Rigs/Skins"] = scene.skins.size.toString()
                if (scene.animations.isNotEmpty()) meta["Animations"] = scene.animations.size.toString()
                Quadruple(
                    PendingImportPayload.Scene3D(scene),
                    deriveCleanProjectName(rec.fileName, scene.name.ifBlank { "Imported 3D Scene" }),
                    meta,
                    0
                )
            }
            is UniversalImportPayload.Doc2D -> {
                val doc2D = p.document
                val layerCount = doc2D.frames.firstOrNull()?.layers?.size ?: 1
                val vectorCount = doc2D.frames.firstOrNull()?.layers?.sumOf { it.vectors.size } ?: 0
                val meta = linkedMapOf(
                    "Dimensions" to "${doc2D.width}×${doc2D.height} px",
                    "Frames" to doc2D.frames.size.toString(),
                    "Layers" to layerCount.toString(),
                    "Color" to doc2D.colorMode
                )
                if (vectorCount > 0) meta["Vector Elements"] = vectorCount.toString()
                Quadruple(
                    PendingImportPayload.Doc2D(doc2D),
                    deriveCleanProjectName(rec.fileName, doc2D.name.ifBlank { "Imported 2D" }),
                    meta,
                    0
                )
            }
            is UniversalImportPayload.Media -> {
                val m = p.info
                val meta = linkedMapOf("Format" to m.format.label)
                m.durationMs?.let { meta["Duration"] = String.format(java.util.Locale.US, "%.2fs", it / 1000.0) }
                if (m.width != null && m.height != null) meta["Resolution"] = "${m.width}×${m.height}"
                m.sampleRateHz?.let { meta["Audio"] = "$it Hz, ${m.channels ?: 1} ch" }
                m.bitrateBps?.let { meta["Bitrate"] = "${it / 1000} kbps" }
                Quadruple(
                    PendingImportPayload.MediaAsset(m, p.rawBytes),
                    deriveCleanProjectName(rec.fileName, "Media Asset"),
                    meta,
                    0
                )
            }
            is UniversalImportPayload.TextData -> {
                Quadruple(
                    PendingImportPayload.TextDocument(p.format, p.title, p.textContent, p.metadata),
                    deriveCleanProjectName(rec.fileName, "Imported Document"),
                    p.metadata,
                    0
                )
            }
            is UniversalImportPayload.Archive -> {
                val meta = linkedMapOf(
                    "Safe Entries" to p.inspection.totalEntries.toString(),
                    "Importable Assets" to p.nestedAssets.size.toString()
                )
                if (p.inspection.blockedUnsafeEntries.isNotEmpty()) {
                    meta["Blocked Paths"] = p.inspection.blockedUnsafeEntries.size.toString()
                }
                Quadruple(
                    PendingImportPayload.ArchivePack(p.inspection, p.nestedAssets),
                    deriveCleanProjectName(rec.fileName, "ZIP Import"),
                    meta,
                    p.nestedAssets.size
                )
            }
        }

        val conflictId = findConflictIdByName(suggestedProjectName)
        if (conflictId != null) {
            warnings += "A local project named '$suggestedProjectName' already exists. Choose Replace or Keep Both."
        }
        val finalState = if (warnings.isNotEmpty() || missingDeps.isNotEmpty()) {
            ImportUiState.COMPATIBILITY_WARNING
        } else {
            ImportUiState.READY
        }

        return ImportInspectionOutcome(
            candidate = correctedCandidate,
            uiState = finalState,
            compatibilitySummary = decoded.summary,
            warnings = warnings.distinct(),
            conflictProjectId = conflictId,
            payload = pendingPayload,
            detectedCategory = decoded.detected.category,
            detectedFormat = fmt,
            missingDependencies = missingDeps,
            metadataDetails = metadataMap,
            nestedImportCount = nestedCount
        )
    }

    suspend fun importIntoRepository(
        context: Context,
        candidate: ImportFileCandidate,
        payload: PendingImportPayload?,
        replaceExistingId: String?,
        repository: ProjectRepository,
        folderStorageManager: ProjectFolderStorageManager? = null
    ): ProjectDocument {
        val hook = AndroidPlatformIoHook(context)
        return when (payload) {
            is PendingImportPayload.NativeProject -> {
                repository.importNativeProject(payload.document, replaceExistingId)
            }

            is PendingImportPayload.Scene3D -> {
                val targetId = replaceExistingId ?: UUID.randomUUID().toString()
                val safeDirId = targetId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                saveSceneTexturesLocally(context, safeDirId, payload.scene.textures, folderStorageManager)
                val projectName = deriveCleanProjectName(candidate.fileName, payload.scene.name.ifBlank { "Imported 3D" })
                val doc = Universal3DEngine.toProjectDocument(payload.scene, projectName, replaceExistingId = targetId)
                repository.importNativeProject(doc, replaceExistingId, forcedTargetId = targetId)
            }

            is PendingImportPayload.Doc2D -> {
                val targetId = replaceExistingId ?: UUID.randomUUID().toString()
                val safeDirId = targetId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val projectName = deriveCleanProjectName(candidate.fileName, payload.document.name.ifBlank { "Imported 2D" })
                val doc = Universal2DEngine.toProjectDocument(payload.document, projectName, replaceExistingId = targetId) { layerKey, img ->
                    saveRasterImageLocally(context, hook, safeDirId, layerKey, img, folderStorageManager)
                }
                repository.importNativeProject(doc, replaceExistingId, forcedTargetId = targetId)
            }

            is PendingImportPayload.MediaAsset -> {
                val targetId = replaceExistingId ?: UUID.randomUUID().toString()
                val safeDirId = targetId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val projectName = deriveCleanProjectName(candidate.fileName, payload.info.fileName)
                val w = (payload.info.width ?: 1280).coerceIn(320, 1920)
                val h = (payload.info.height ?: 720).coerceIn(240, 1080)
                val previewElem = payload.info.previewImage?.let { img ->
                    val path = saveRasterImageLocally(context, hook, safeDirId, "media_poster", img, folderStorageManager)
                    RasterImageElement2D("img_poster", payload.info.fileName, path, 0f, 0f, w.toFloat(), h.toFloat(), 1f)
                }
                val summaryText = buildString {
                    append("${payload.info.format.label}: ${payload.info.fileName}")
                    payload.info.durationMs?.let { append(" • ${String.format(java.util.Locale.US, "%.1fs", it / 1000.0)}") }
                    if (payload.info.sampleRateHz != null) append(" • ${payload.info.sampleRateHz} Hz")
                }
                val doc = createInfoOverlay2DProject(targetId, projectName, w, h, summaryText, previewElem)
                repository.importNativeProject(doc, replaceExistingId, forcedTargetId = targetId)
            }

            is PendingImportPayload.TextDocument -> {
                val targetId = replaceExistingId ?: UUID.randomUUID().toString()
                val projectName = deriveCleanProjectName(candidate.fileName, payload.title)
                val snippet = payload.content.lines().take(12).joinToString("\n").take(480)
                val doc = createInfoOverlay2DProject(targetId, projectName, 1280, 720, snippet, null)
                repository.importNativeProject(doc, replaceExistingId, forcedTargetId = targetId)
            }

            is PendingImportPayload.ArchivePack -> {
                var lastDoc: ProjectDocument? = null
                for (nested in payload.nestedResults) {
                    val subOutcome = when (val np = nested.payload) {
                        is UniversalImportPayload.Project -> np.document
                        is UniversalImportPayload.Scene3D -> {
                            val subId = UUID.randomUUID().toString()
                            val safeDirId = subId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                            saveSceneTexturesLocally(context, safeDirId, np.scene.textures, folderStorageManager)
                            val subName = deriveCleanProjectName(nested.detected.fileName, np.scene.name)
                            Universal3DEngine.toProjectDocument(np.scene, subName, replaceExistingId = subId)
                        }
                        is UniversalImportPayload.Doc2D -> {
                            val subId = UUID.randomUUID().toString()
                            val safeDirId = subId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                            val subName = deriveCleanProjectName(nested.detected.fileName, np.document.name)
                            Universal2DEngine.toProjectDocument(np.document, subName, replaceExistingId = subId) { lk, img ->
                                saveRasterImageLocally(context, hook, safeDirId, lk, img, folderStorageManager)
                            }
                        }
                        else -> null
                    }
                    if (subOutcome != null) {
                        lastDoc = repository.importNativeProject(subOutcome, if (payload.nestedResults.size == 1) replaceExistingId else null)
                    }
                }
                lastDoc ?: run {
                    val targetId = replaceExistingId ?: UUID.randomUUID().toString()
                    val manifest = payload.inspection.entries.take(12).joinToString("\n") { it.entryPath }
                    val doc = createInfoOverlay2DProject(targetId, deriveCleanProjectName(candidate.fileName, "ZIP Archive"), 1280, 720, "Archive contents:\n$manifest", null)
                    repository.importNativeProject(doc, replaceExistingId, forcedTargetId = targetId)
                }
            }

            is PendingImportPayload.Mesh3D -> {
                val now = System.currentTimeMillis()
                val projectName = deriveCleanProjectName(candidate.fileName, payload.parsed.suggestedName ?: "Imported Model")
                val mesh = payload.parsed.mesh
                val mat = MaterialSlot3D("mat_import_1", "Imported Surface", baseColorArgb = if (mesh.vertexColors != null) 0xFFF4F5F7L else 0xFFC2C8D0L)
                val obj = SceneObject3D(
                    id = "obj_import_1",
                    name = payload.parsed.suggestedName?.takeIf { it.isNotBlank() } ?: projectName,
                    kind = ObjectKind3D.MESH,
                    materialId = mat.id,
                    customMesh = mesh
                )
                val fitDist = (payload.parsed.boundingRadius * 2.8).coerceIn(3.5, 42.0)
                val doc = ProjectDocument(
                    metadata = ProjectMetadata(
                        id = replaceExistingId ?: UUID.randomUUID().toString(),
                        name = projectName,
                        type = ProjectType.MODELING_3D,
                        createdAt = now,
                        modifiedAt = now,
                        lastOpenedAt = now,
                        summaryDims = "${mesh.vertexCount}v / ${mesh.triangleCount}t",
                        itemCount = 1
                    ),
                    state3D = Workspace3DDocument(
                        objects = listOf(obj),
                        materials = listOf(mat),
                        camera = Camera3DState(yawDeg = 38f, pitchDeg = 24f, distance = fitDist)
                    )
                )
                repository.importNativeProject(doc, replaceExistingId)
            }

            is PendingImportPayload.RasterImage -> {
                throw IllegalStateException("Legacy RasterImage payload replaced by Doc2D.")
            }

            null -> {
                val raw = candidate.rawContentIfReadable
                    ?: throw IllegalStateException("Import payload missing. Please browse and select the file again.")
                val doc = ProjectJsonCodec.decode(raw)
                repository.importNativeProject(doc, replaceExistingId)
            }
        }
    }

    private fun saveRasterImageLocally(
        context: Context,
        hook: AndroidPlatformIoHook,
        safeDirId: String,
        layerKey: String,
        img: UniversalRasterImage,
        folderStorageManager: ProjectFolderStorageManager?
    ): String {
        val dir = File(context.filesDir, "studio_assets/$safeDirId")
        if (!dir.exists()) dir.mkdirs()
        val safeKey = layerKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
        val relPath = "studio_assets/$safeDirId/${safeKey}_${System.currentTimeMillis()}.png"
        val pngBytes = hook.encodeStandardRaster(img, FileFormatId.PNG, 100)
            ?: throw IllegalStateException("Failed to encode imported PNG asset.")
        File(context.filesDir, relPath).writeBytes(pngBytes)
        folderStorageManager?.saveRelativeAssetBlocking(relPath, pngBytes, "image/png")
        return relPath
    }

    private fun saveSceneTexturesLocally(
        context: Context,
        safeDirId: String,
        textures: List<UniversalTexture>,
        folderStorageManager: ProjectFolderStorageManager?
    ) {
        if (textures.isEmpty()) return
        val dir = File(context.filesDir, "studio_assets/$safeDirId/textures")
        if (!dir.exists()) dir.mkdirs()
        textures.forEachIndexed { idx, tex ->
            val bytes = tex.encodedBytes ?: return@forEachIndexed
            val safeName = tex.name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tex_$idx.bin" }
            runCatching { File(dir, safeName).writeBytes(bytes) }
            val relPath = "studio_assets/$safeDirId/textures/$safeName"
            val mime = when {
                safeName.endsWith(".png", true) -> "image/png"
                safeName.endsWith(".jpg", true) || safeName.endsWith(".jpeg", true) -> "image/jpeg"
                safeName.endsWith(".webp", true) -> "image/webp"
                else -> "application/octet-stream"
            }
            folderStorageManager?.saveRelativeAssetBlocking(relPath, bytes, mime)
        }
    }

    private fun createInfoOverlay2DProject(
        targetId: String,
        projectName: String,
        w: Int,
        h: Int,
        summaryText: String,
        poster: RasterImageElement2D?
    ): ProjectDocument {
        val now = System.currentTimeMillis()
        val texts = listOf(TextElement2D("txt_info", summaryText, x = 48f, y = 64f, fontSizeSp = 22f, colorArgb = 0xFFE2E8F0L))
        val imgs = if (poster != null) listOf(poster) else emptyList()
        return ProjectDocument(
            metadata = ProjectMetadata(
                id = targetId,
                name = projectName,
                type = ProjectType.DESIGN_2D,
                createdAt = now, modifiedAt = now, lastOpenedAt = now,
                summaryDims = "${w}×${h}",
                itemCount = imgs.size + texts.size
            ),
            canvas2D = Canvas2DConfig(widthPx = w, heightPx = h, backgroundMode = CanvasBackgroundMode.SOLID_DARK),
            state2D = Workspace2DDocument(
                frames = listOf(Frame2D("frame_1", "Frame 1", 100, listOf(Layer2D("layer_1", "Imported Asset", texts = texts, images = imgs)))),
                activeLayerId = "layer_1",
                showGrid = false
            )
        )
    }

    private fun readUriRecord(context: Context, uri: Uri): ReadUriRecord {
        val resolver = context.contentResolver
        var resolvedName = ""
        var fileSize: Long? = null

        runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0) resolvedName = cursor.getString(nameIdx)?.trim().orEmpty()
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        val sz = cursor.getLong(sizeIdx)
                        if (sz >= 0L) fileSize = sz
                    }
                }
            }
        }

        if (resolvedName.isBlank()) {
            resolvedName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim().orEmpty()
        }
        val mime = resolver.getType(uri)?.lowercase()?.trim() ?: "application/octet-stream"
        var ext = extractExtension(resolvedName)
        if (ext.isEmpty()) {
            val mimeExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.lowercase()?.trim().orEmpty()
            if (mimeExt.isNotEmpty()) {
                ext = mimeExt
                if (resolvedName.isNotBlank() && '.' !in resolvedName) resolvedName = "$resolvedName.$ext"
            }
        }
        if (resolvedName.isBlank()) {
            resolvedName = if (ext.isNotEmpty()) "imported_file.$ext" else "imported_file"
        }
        val bytes = readBoundedBytes(context, uri, MAX_FILE_BYTES)
        if (fileSize == null && bytes != null) fileSize = bytes.size.toLong()
        return ReadUriRecord(uri, resolvedName, ext, mime, fileSize, bytes)
    }

    internal fun extractExtension(fileName: String): String = FileDetectionEngine.extractExtension(fileName)

    internal fun deriveCleanProjectName(fileName: String, fallback: String): String {
        val coreName = if (fileName.isBlank()) fallback else NativeCoreBridge.deriveSuggestedProjectName(fileName)
        val chosen = coreName.replace(Regex("[/\\\\:*?\"<>|]"), "_").trim().ifBlank { fallback }
        return if (chosen.length > 64) chosen.take(64).trim() else chosen
    }

    private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> readStreamBounded(input, maxBytes) }
        }.getOrNull()
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
