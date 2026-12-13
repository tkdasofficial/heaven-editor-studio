package com.heaven.editor.studio.android.data.local

import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

sealed class NameValidationResult {
    data object Valid : NameValidationResult()
    data class Invalid(val reason: String) : NameValidationResult()
    data class Conflict(val suggestedAlternative: String) : NameValidationResult()
}

class ProjectRepository(
    private val dao: ProjectDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val encodeJson: (ProjectDocument) -> String = ProjectJsonCodec::encode,
    private val decodeJson: (String) -> ProjectDocument = ProjectJsonCodec::decode,
    private val storageDir: File? = null,
    private val folderStorageManager: ProjectFolderStorageManager? = null
) {

    companion object {
        private const val FILE_POINTER_PREFIX = "@file:"
        private const val INLINE_SQLITE_MAX_CHARS = 4096
        private const val MAX_CACHE_ENTRIES = 48
        private const val MAX_CACHE_TOTAL_CHARS = 12_000_000L
    }

    private val mutationMutex = Mutex()

    private data class CachedDecodedDoc(
        val jsonLength: Int,
        val jsonHash: Int,
        val document: ProjectDocument
    )

    private var cachedTotalChars: Long = 0L
    private val decodedDocCache = object : LinkedHashMap<String, CachedDecodedDoc>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDecodedDoc>?): Boolean {
            val shouldEvict = size > MAX_CACHE_ENTRIES || cachedTotalChars > MAX_CACHE_TOTAL_CHARS
            if (shouldEvict && eldest != null) {
                cachedTotalChars = (cachedTotalChars - eldest.value.jsonLength.toLong()).coerceAtLeast(0L)
            }
            return shouldEvict
        }
    }

    fun trimMemory(aggressive: Boolean = false) {
        synchronized(decodedDocCache) {
            if (aggressive) {
                decodedDocCache.clear()
                cachedTotalChars = 0L
            } else {
                val targetSize = (decodedDocCache.size / 2).coerceAtLeast(4)
                val it = decodedDocCache.entries.iterator()
                while (decodedDocCache.size > targetSize && it.hasNext()) {
                    val entry = it.next()
                    cachedTotalChars = (cachedTotalChars - entry.value.jsonLength.toLong()).coerceAtLeast(0L)
                    it.remove()
                }
            }
        }
    }

    private fun docsDir(): File? {
        val root = storageDir ?: return null
        return File(root, "project_docs").apply { if (!exists()) mkdirs() }
    }

    private fun safeProjectFileName(id: String, suffix: String): String {
        val safeId = id.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        return "$safeId$suffix"
    }

    private fun persistPayloadForDb(projectId: String, suffix: String, rawJson: String): String {
        if (rawJson.length <= INLINE_SQLITE_MAX_CHARS) return rawJson
        val dir = docsDir() ?: return rawJson
        val fileName = safeProjectFileName(projectId, suffix)
        val targetFile = File(dir, fileName)
        val tmpFile = File(dir, "$fileName.tmp")
        return runCatching {
            tmpFile.writeText(rawJson, Charsets.UTF_8)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tmpFile.renameTo(targetFile)) {
                targetFile.writeText(rawJson, Charsets.UTF_8)
                tmpFile.delete()
            }
            "$FILE_POINTER_PREFIX$fileName"
        }.getOrElse { err ->
            runCatching { tmpFile.delete() }
            if (rawJson.length > INLINE_SQLITE_MAX_CHARS) {
                throw IOException("Failed to persist project payload externally ($fileName): ${err.message}", err)
            }
            rawJson
        }
    }

    private fun deleteExternalDocFile(projectId: String, suffix: String) {
        val dir = docsDir() ?: return
        runCatching {
            val file = File(dir, safeProjectFileName(projectId, suffix))
            if (file.exists()) file.delete()
        }
    }

    private fun resolveExternalDocFileById(projectId: String, suffix: String): String? {
        val dir = docsDir() ?: return null
        val file = File(dir, safeProjectFileName(projectId, suffix))
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    private fun resolvePayloadFromDb(storedValue: String): String? {
        if (!storedValue.startsWith(FILE_POINTER_PREFIX)) return storedValue
        val root = storageDir ?: return null
        val dir = File(root, "project_docs")
        val relName = storedValue.removePrefix(FILE_POINTER_PREFIX).trim()
        if (relName.isEmpty() || relName.contains("..") || relName.contains('/') || relName.contains('\\')) {
            return null
        }
        val file = File(dir, relName)
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    private fun decodeEntityCached(entity: ProjectEntity, archivedOverride: Boolean? = null): ProjectDocument? {
        val raw = resolvePayloadFromDb(entity.documentJson) ?: return null
        val hash = raw.hashCode()
        val len = raw.length
        val baseDoc = synchronized(decodedDocCache) {
            val cached = decodedDocCache[entity.id]
            if (cached != null && cached.jsonLength == len && cached.jsonHash == hash) {
                cached.document
            } else null
        } ?: runCatching {
            decodeJson(raw).also { parsed ->
                cacheEncodedDocument(entity.id, raw, parsed)
            }
        }.getOrNull() ?: return null

        val effectiveLastOpened = maxOf(baseDoc.metadata.lastOpenedAt, entity.lastOpenedAt)
        return baseDoc.copy(
            metadata = baseDoc.metadata.copy(
                isArchived = archivedOverride ?: entity.isArchived,
                lastOpenedAt = effectiveLastOpened,
                hasRecoverySnapshot = entity.recoveryJson != null,
                estimatedBytes = len.toLong()
            )
        )
    }

    private suspend fun safeLoadProjectForList(id: String, archivedOverride: Boolean? = null): ProjectDocument? {
        val entityAttempt = runCatching { dao.getById(id) }
        val entity = entityAttempt.getOrElse {
            // Self-heal SQLite CursorWindow overflow if a large inline recovery blob poisoned the row.
            runCatching { dao.clearRecoveryById(id) }
            runCatching { dao.getById(id) }.getOrNull()
        }
        if (entity != null) {
            // Migrate legacy inline large documentJson out to external file if present
            if (!entity.documentJson.startsWith(FILE_POINTER_PREFIX) && entity.documentJson.length > INLINE_SQLITE_MAX_CHARS && storageDir != null) {
                runCatching {
                    mutationMutex.withLock {
                        val ptr = persistPayloadForDb(entity.id, ".json", entity.documentJson)
                        dao.upsert(entity.copy(documentJson = ptr))
                    }
                }
            }
            return withContext(defaultDispatcher) {
                decodeEntityCached(entity, archivedOverride)
            }
        }
        // Fallback: try external document file if SQLite row itself overflowed CursorWindow
        val extRaw = resolveExternalDocFileById(id, ".json")
        if (extRaw != null) {
            val recoveredDoc = withContext(defaultDispatcher) {
                runCatching {
                    decodeJson(extRaw).also { parsed -> cacheEncodedDocument(id, extRaw, parsed) }
                }.getOrNull()
            }
            if (recoveredDoc != null) {
                runCatching {
                    mutationMutex.withLock {
                        val ptr = persistPayloadForDb(id, ".json", extRaw)
                        dao.upsert(
                            ProjectEntity(
                                id = id,
                                name = recoveredDoc.metadata.name,
                                typeName = recoveredDoc.metadata.type.name,
                                createdAt = recoveredDoc.metadata.createdAt,
                                modifiedAt = recoveredDoc.metadata.modifiedAt,
                                lastOpenedAt = recoveredDoc.metadata.lastOpenedAt,
                                isArchived = archivedOverride ?: recoveredDoc.metadata.isArchived,
                                summaryDims = recoveredDoc.metadata.summaryDims,
                                itemCount = recoveredDoc.metadata.itemCount,
                                documentJson = ptr
                            )
                        )
                    }
                }
                return recoveredDoc.copy(
                    metadata = recoveredDoc.metadata.copy(
                        isArchived = archivedOverride ?: recoveredDoc.metadata.isArchived,
                        estimatedBytes = extRaw.length.toLong()
                    )
                )
            }
        }
        // Last resort: quarantine unrecoverable poison row so startup doesn't crash forever
        runCatching { dao.deleteById(id) }
        return null
    }

    private fun cacheEncodedDocument(id: String, json: String, doc: ProjectDocument) {
        synchronized(decodedDocCache) {
            val prev = decodedDocCache.remove(id)
            if (prev != null) {
                cachedTotalChars = (cachedTotalChars - prev.jsonLength.toLong()).coerceAtLeast(0L)
            }
            val len = json.length
            // Avoid caching huge multi-MB documents that would bloat heap
            if (len <= 3_500_000) {
                decodedDocCache[id] = CachedDecodedDoc(len, json.hashCode(), doc)
                cachedTotalChars += len.toLong()
            }
        }
    }

    val activeProjectsFlow: Flow<List<ProjectDocument>> = dao.observeActiveProjectIds().map { ids ->
        withContext(ioDispatcher) {
            ids.mapNotNull { id -> safeLoadProjectForList(id) }
        }
    }.catch { emit(emptyList()) }.flowOn(defaultDispatcher)

    val archivedProjectsFlow: Flow<List<ProjectDocument>> = dao.observeArchivedProjectIds().map { ids ->
        withContext(ioDispatcher) {
            ids.mapNotNull { id -> safeLoadProjectForList(id, archivedOverride = true) }
        }
    }.catch { emit(emptyList()) }.flowOn(defaultDispatcher)

    suspend fun validateName(name: String, excludeProjectId: String? = null): NameValidationResult =
        withContext(ioDispatcher) {
            PerformanceDiagnostics.noteSlowCallIfMainThread("ProjectRepository.validateName")
            val trimmed = name.trim()
            val coreFormatValidation = com.heaven.editor.studio.android.bridge.NativeCoreBridge.validateProjectName(
                rawName = name,
                existingNames = emptyList()
            )
            if (coreFormatValidation !is NameValidationResult.Valid) {
                return@withContext coreFormatValidation
            }
            val existingId = dao.findIdByName(trimmed)
            if (existingId != null && existingId != excludeProjectId) {
                var counter = 2
                var candidate = "$trimmed ($counter)"
                while (dao.findIdByName(candidate) != null) {
                    counter++
                    candidate = "$trimmed ($counter)"
                }
                return@withContext NameValidationResult.Conflict(candidate)
            }
            NameValidationResult.Valid
        }

    suspend fun createProject(
        name: String,
        type: ProjectType,
        canvas2D: Canvas2DConfig,
        config3D: Scene3DConfig,
        videoConfig: VideoEditorConfig = VideoEditorConfig()
    ): ProjectDocument = withContext(defaultDispatcher) {
        PerformanceDiagnostics.noteSlowCallIfMainThread("ProjectRepository.createProject")
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()

        val coreMeta = com.heaven.editor.studio.android.bridge.NativeCoreBridge.processProjectCreationMetadata(
            rawName = name,
            kindId = type.name,
            widthPx = if (type == ProjectType.VIDEO_EDITOR) videoConfig.widthPx else canvas2D.widthPx,
            heightPx = if (type == ProjectType.VIDEO_EDITOR) videoConfig.heightPx else canvas2D.heightPx,
            dpiOrFps = if (type == ProjectType.VIDEO_EDITOR) videoConfig.frameRateFps else canvas2D.dpi,
            orientationOrAspect = if (type == ProjectType.VIDEO_EDITOR) videoConfig.aspectRatio else canvas2D.orientation.name,
            backgroundMode = canvas2D.backgroundMode.name,
            colorMode = canvas2D.colorMode
        ).getOrNull()

        val initial3DState = if (type.is3D) {
            val starterObjects = if (config3D.starterPrimitive != null) {
                listOf(
                    SceneObject3D(
                        id = "obj_starter_1",
                        name = config3D.starterPrimitive.label,
                        kind = ObjectKind3D.MESH,
                        primitiveType = config3D.starterPrimitive,
                        paramA = config3D.starterPrimitive.defaultParamA,
                        paramB = config3D.starterPrimitive.defaultParamB
                    )
                )
            } else {
                emptyList()
            }
            Workspace3DDocument(
                objects = starterObjects,
                showGrid = config3D.showGrid,
                showAxes = config3D.showAxes,
                camera = Camera3DState(projection = config3D.startupViewportMode)
            )
        } else {
            Workspace3DDocument()
        }

        val initial2DState = if (!type.is3D) {
            Workspace2DDocument(
                showGrid = canvas2D.backgroundMode == CanvasBackgroundMode.GRID_PREVIEW || canvas2D.backgroundMode == CanvasBackgroundMode.TRANSPARENT_CHECKER
            )
        } else {
            Workspace2DDocument()
        }

        val summaryDims = when {
            type == ProjectType.VIDEO_EDITOR ->
                coreMeta?.summaryDims?.ifBlank { null } ?: "${videoConfig.widthPx}×${videoConfig.heightPx} • ${videoConfig.frameRateFps} fps"
            type == ProjectType.IMAGE_EDITOR ->
                coreMeta?.summaryDims?.ifBlank { null } ?: "${canvas2D.widthPx}×${canvas2D.heightPx}"
            type.is3D -> config3D.units.label
            else -> "${canvas2D.widthPx}×${canvas2D.heightPx}"
        }
        val initialVideoState = if (type == ProjectType.VIDEO_EDITOR) {
            VideoWorkspaceDocument()
        } else {
            VideoWorkspaceDocument(tracks = emptyList())
        }

        val itemCount = when {
            type == ProjectType.VIDEO_EDITOR -> initialVideoState.allClips().size.coerceAtLeast(1)
            type.is3D -> initial3DState.objects.size
            else -> initial2DState.frames.firstOrNull()?.layers?.size ?: 1
        }

        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = id,
                name = name.trim(),
                type = type,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now,
                isArchived = false,
                summaryDims = summaryDims,
                itemCount = itemCount
            ),
            canvas2D = canvas2D,
            state2D = initial2DState,
            config3D = config3D,
            state3D = initial3DState,
            videoConfig = videoConfig,
            videoState = initialVideoState
        )
        val json = encodeJson(doc)
        val enrichedDoc = doc.copy(metadata = doc.metadata.copy(estimatedBytes = json.length.toLong()))
        cacheEncodedDocument(id, json, enrichedDoc)

        withContext(ioDispatcher) {
            mutationMutex.withLock {
                val dbPayload = persistPayloadForDb(id, ".json", json)
                dao.upsert(
                    ProjectEntity(
                        id = id,
                        name = enrichedDoc.metadata.name,
                        typeName = type.name,
                        createdAt = now,
                        modifiedAt = now,
                        lastOpenedAt = now,
                        isArchived = false,
                        summaryDims = summaryDims,
                        itemCount = itemCount,
                        documentJson = dbPayload
                    )
                )
            }
            folderStorageManager?.saveProjectJson(id, json)
        }
        enrichedDoc
    }

    suspend fun getProjectById(id: String): ProjectDocument? = withContext(ioDispatcher) {
        PerformanceDiagnostics.noteSlowCallIfMainThread("ProjectRepository.getProjectById")
        safeLoadProjectForList(id)
    }

    suspend fun markOpened(id: String) = withContext(ioDispatcher) {
        PerformanceDiagnostics.noteSlowCallIfMainThread("ProjectRepository.markOpened")
        runCatching { dao.updateLastOpenedAt(id, System.currentTimeMillis()) }
    }

    suspend fun saveProject(doc: ProjectDocument): ProjectDocument = withContext(defaultDispatcher) {
        PerformanceDiagnostics.noteSlowCallIfMainThread("ProjectRepository.saveProject")
        val now = System.currentTimeMillis()
        val itemCount = when {
            doc.metadata.type == ProjectType.VIDEO_EDITOR -> maxOf(1, doc.videoState.allClips().size)
            doc.metadata.type.is3D -> doc.state3D.objects.size
            else -> doc.state2D.frames.firstOrNull()?.layers?.size ?: 1
        }
        val summaryDims = when {
            doc.metadata.type == ProjectType.VIDEO_EDITOR ->
                "${doc.videoConfig.widthPx}×${doc.videoConfig.heightPx} • ${doc.videoConfig.frameRateFps} fps"
            doc.metadata.type.is3D -> doc.config3D.units.label
            else -> "${doc.canvas2D.widthPx}×${doc.canvas2D.heightPx}"
        }
        val updated = doc.copy(
            metadata = doc.metadata.copy(
                modifiedAt = now,
                summaryDims = summaryDims,
                itemCount = itemCount,
                hasRecoverySnapshot = false
            )
        )
        val json = encodeJson(updated)
        val enriched = updated.copy(metadata = updated.metadata.copy(estimatedBytes = json.length.toLong()))
        cacheEncodedDocument(enriched.metadata.id, json, enriched)

        withContext(NonCancellable + ioDispatcher) {
            mutationMutex.withLock {
                val dbPayload = persistPayloadForDb(enriched.metadata.id, ".json", json)
                deleteExternalDocFile(enriched.metadata.id, ".rec.json")
                dao.upsert(
                    ProjectEntity(
                        id = enriched.metadata.id,
                        name = enriched.metadata.name,
                        typeName = enriched.metadata.type.name,
                        createdAt = enriched.metadata.createdAt,
                        modifiedAt = now,
                        lastOpenedAt = enriched.metadata.lastOpenedAt,
                        isArchived = enriched.metadata.isArchived,
                        summaryDims = summaryDims,
                        itemCount = itemCount,
                        documentJson = dbPayload,
                        recoveryJson = null,
                        recoveryTimestamp = null
                    )
                )
            }
            folderStorageManager?.saveProjectJson(enriched.metadata.id, json)
        }
        enriched
    }

    suspend fun saveRecoverySnapshot(doc: ProjectDocument) = withContext(defaultDispatcher) {
        val json = encodeJson(doc)
        withContext(ioDispatcher) {
            mutationMutex.withLock {
                if (dao.getById(doc.metadata.id) == null) return@withLock
                val dbRecPayload = persistPayloadForDb(doc.metadata.id, ".rec.json", json)
                dao.updateRecovery(doc.metadata.id, dbRecPayload, System.currentTimeMillis())
            }
        }
    }

    suspend fun getRecoveryCandidates(): List<ProjectDocument> = withContext(ioDispatcher) {
        val ids = runCatching { dao.getProjectIdsWithRecovery() }.getOrElse { emptyList() }
        val resolvedPairs = ids.mapNotNull { id ->
            val entity = runCatching { dao.getById(id) }.getOrNull()
            val recRaw = if (entity != null) {
                entity.recoveryJson?.let { resolvePayloadFromDb(it) }
            } else {
                resolveExternalDocFileById(id, ".rec.json")
            }
            if (recRaw == null) {
                runCatching { dao.clearRecoveryById(id) }
                deleteExternalDocFile(id, ".rec.json")
                null
            } else {
                id to recRaw
            }
        }
        withContext(defaultDispatcher) {
            resolvedPairs.mapNotNull { (id, recJson) ->
                runCatching {
                    decodeJson(recJson).let { doc ->
                        doc.copy(metadata = doc.metadata.copy(hasRecoverySnapshot = true))
                    }
                }.getOrElse {
                    withContext(ioDispatcher) {
                        runCatching { dao.clearRecoveryById(id) }
                        deleteExternalDocFile(id, ".rec.json")
                    }
                    null
                }
            }
        }
    }

    suspend fun discardRecoverySnapshot(id: String) = withContext(ioDispatcher) {
        mutationMutex.withLock {
            deleteExternalDocFile(id, ".rec.json")
            runCatching { dao.clearRecoveryById(id) }
        }
    }

    suspend fun renameProject(id: String, newName: String) = withContext(ioDispatcher) {
        mutationMutex.withLock {
            val entity = dao.getById(id) ?: return@withLock
            val rawJson = resolvePayloadFromDb(entity.documentJson) ?: return@withLock
            val now = System.currentTimeMillis()
            val trimmed = newName.trim()
            val encoded = withContext(defaultDispatcher) {
                val doc = decodeJson(rawJson)
                val updatedDoc = doc.copy(metadata = doc.metadata.copy(name = trimmed, modifiedAt = now))
                encodeJson(updatedDoc).also { json ->
                    cacheEncodedDocument(id, json, updatedDoc)
                }
            }
            val dbPayload = persistPayloadForDb(id, ".json", encoded)
            dao.upsert(
                entity.copy(
                    name = trimmed,
                    modifiedAt = now,
                    documentJson = dbPayload
                )
            )
            folderStorageManager?.saveProjectJson(id, encoded)
        }
    }

    suspend fun duplicateProject(sourceId: String, newName: String): ProjectDocument? = withContext(ioDispatcher) {
        mutationMutex.withLock {
            val entity = dao.getById(sourceId) ?: return@withLock null
            val rawJson = resolvePayloadFromDb(entity.documentJson) ?: return@withLock null
            val (copyDoc, json, now) = withContext(defaultDispatcher) {
                val sourceDoc = decodeJson(rawJson)
                val ts = System.currentTimeMillis()
                val newId = UUID.randomUUID().toString()
                val doc = sourceDoc.copy(
                    metadata = sourceDoc.metadata.copy(
                        id = newId,
                        name = newName.trim(),
                        createdAt = ts,
                        modifiedAt = ts,
                        lastOpenedAt = ts,
                        isArchived = false,
                        hasRecoverySnapshot = false
                    )
                )
                Triple(doc, encodeJson(doc), ts)
            }
            val enriched = copyDoc.copy(metadata = copyDoc.metadata.copy(estimatedBytes = json.length.toLong()))
            cacheEncodedDocument(enriched.metadata.id, json, enriched)
            val dbPayload = persistPayloadForDb(enriched.metadata.id, ".json", json)
            dao.upsert(
                ProjectEntity(
                    id = enriched.metadata.id,
                    name = enriched.metadata.name,
                    typeName = enriched.metadata.type.name,
                    createdAt = now,
                    modifiedAt = now,
                    lastOpenedAt = now,
                    isArchived = false,
                    summaryDims = enriched.metadata.summaryDims,
                    itemCount = enriched.metadata.itemCount,
                    documentJson = dbPayload
                )
            )
            folderStorageManager?.saveProjectJson(enriched.metadata.id, json)
            enriched
        }
    }

    suspend fun archiveProject(id: String, archived: Boolean) = withContext(ioDispatcher) {
        mutationMutex.withLock {
            dao.setArchived(id, archived, System.currentTimeMillis())
        }
    }

    suspend fun deleteProject(id: String) = withContext(ioDispatcher) {
        mutationMutex.withLock {
            synchronized(decodedDocCache) {
                val removed = decodedDocCache.remove(id)
                if (removed != null) {
                    cachedTotalChars = (cachedTotalChars - removed.jsonLength.toLong()).coerceAtLeast(0L)
                }
            }
            deleteExternalDocFile(id, ".json")
            deleteExternalDocFile(id, ".rec.json")
            dao.deleteById(id)
            folderStorageManager?.deleteProjectData(id)
        }
    }

    suspend fun findProjectIdByName(name: String): String? = withContext(ioDispatcher) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) null else dao.findIdByName(trimmed)
    }

    suspend fun importNativeProject(
        doc: ProjectDocument,
        replaceExistingId: String?,
        forcedTargetId: String? = null
    ): ProjectDocument =
        withContext(defaultDispatcher) {
            val now = System.currentTimeMillis()
            val targetId = replaceExistingId ?: forcedTargetId ?: UUID.randomUUID().toString()
            val finalName = if (replaceExistingId != null) doc.metadata.name else {
                when (val res = validateName(doc.metadata.name)) {
                    is NameValidationResult.Conflict -> res.suggestedAlternative
                    else -> doc.metadata.name
                }
            }
            val imported = doc.copy(
                metadata = doc.metadata.copy(
                    id = targetId,
                    name = finalName,
                    modifiedAt = now,
                    lastOpenedAt = now,
                    isArchived = false,
                    hasRecoverySnapshot = false
                )
            )
            val json = encodeJson(imported)
            val enriched = imported.copy(metadata = imported.metadata.copy(estimatedBytes = json.length.toLong()))
            cacheEncodedDocument(targetId, json, enriched)
            withContext(ioDispatcher) {
                mutationMutex.withLock {
                    val dbPayload = persistPayloadForDb(targetId, ".json", json)
                    dao.upsert(
                        ProjectEntity(
                            id = targetId,
                            name = enriched.metadata.name,
                            typeName = enriched.metadata.type.name,
                            createdAt = enriched.metadata.createdAt,
                            modifiedAt = now,
                            lastOpenedAt = now,
                            isArchived = false,
                            summaryDims = enriched.metadata.summaryDims,
                            itemCount = enriched.metadata.itemCount,
                            documentJson = dbPayload
                        )
                    )
                }
                folderStorageManager?.saveProjectJson(targetId, json)
            }
            enriched
        }
}
