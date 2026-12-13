package com.heaven.editor.studio.android.data.local

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.heaven.editor.studio.android.domain.model.FolderAccessStatus
import com.heaven.editor.studio.android.domain.model.ProjectDocument
import com.heaven.editor.studio.android.domain.model.ProjectFolderInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Abstraction over Android Storage Access Framework (SAF) operations so production code
 * strictly uses DocumentsContract + ContentResolver while unit/Robolectric tests can
 * deterministically simulate grant persistence, folder creation, I/O, and revocation.
 */
interface SafDocumentGateway {
    fun takePersistableReadWritePermission(uri: Uri): Result<Unit>
    fun releasePersistableReadWritePermission(uri: Uri): Result<Unit>
    fun hasPersistedReadWritePermission(uri: Uri): Boolean
    fun queryTreeDisplayNameAndValid(treeUri: Uri): String?
    fun writeDocumentBytes(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): Result<Unit>
    fun readDocumentBytes(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String
    ): ByteArray?
    fun deleteDocument(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String
    ): Boolean
    fun deleteSubTree(treeUri: Uri, subDirectories: List<String>): Boolean
}

class AndroidSafDocumentGateway(private val context: Context) : SafDocumentGateway {

    private val resolver: ContentResolver
        get() = context.contentResolver

    override fun takePersistableReadWritePermission(uri: Uri): Result<Unit> = runCatching {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(uri, flags)
    }

    override fun releasePersistableReadWritePermission(uri: Uri): Result<Unit> = runCatching {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.releasePersistableUriPermission(uri, flags)
    }

    override fun hasPersistedReadWritePermission(uri: Uri): Boolean {
        return runCatching {
            resolver.persistedUriPermissions.any { perm ->
                perm.uri == uri && perm.isReadPermission && perm.isWritePermission
            }
        }.getOrDefault(false)
    }

    override fun queryTreeDisplayNameAndValid(treeUri: Uri): String? {
        return runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val projection = arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE
            )
            resolver.query(rootDocUri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val mimeIdx = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else Document.MIME_TYPE_DIR
                if (mime != Document.MIME_TYPE_DIR) return null
                val nameIdx = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                name.ifBlank { deriveNameFromTreeUri(treeUri) }
            }
        }.getOrNull()
    }

    override fun writeDocumentBytes(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): Result<Unit> = runCatching {
        val parentDocId = resolveOrCreateDirPath(treeUri, subDirectories)
            ?: throw SecurityException("Project folder directory is inaccessible or was revoked.")
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val existing = findChildDocument(treeUri, parentDocId, fileName)
        val targetUri = if (existing != null && !existing.isDirectory) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.documentId)
        } else {
            DocumentsContract.createDocument(resolver, parentDocUri, mimeType, fileName)
                ?: throw IllegalStateException("Unable to create SAF document '$fileName'")
        }
        val mode = "wt"
        val stream = runCatching { resolver.openOutputStream(targetUri, mode) }.getOrNull()
            ?: resolver.openOutputStream(targetUri)
            ?: throw IllegalStateException("Unable to open SAF output stream for '$fileName'")
        stream.use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    override fun readDocumentBytes(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String
    ): ByteArray? {
        return runCatching {
            val parentDocId = resolveExistingDirPath(treeUri, subDirectories) ?: return null
            val child = findChildDocument(treeUri, parentDocId, fileName) ?: return null
            if (child.isDirectory) return null
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId)
            resolver.openInputStream(docUri)?.use { input ->
                readBounded(input, MAX_ASSET_BYTES)
            }
        }.getOrNull()
    }

    override fun deleteDocument(
        treeUri: Uri,
        subDirectories: List<String>,
        fileName: String
    ): Boolean {
        return runCatching {
            val parentDocId = resolveExistingDirPath(treeUri, subDirectories) ?: return false
            val child = findChildDocument(treeUri, parentDocId, fileName) ?: return false
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId)
            DocumentsContract.deleteDocument(resolver, docUri)
        }.getOrDefault(false)
    }

    override fun deleteSubTree(treeUri: Uri, subDirectories: List<String>): Boolean {
        if (subDirectories.isEmpty()) return false
        return runCatching {
            val dirId = resolveExistingDirPath(treeUri, subDirectories) ?: return false
            val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dirId)
            DocumentsContract.deleteDocument(resolver, dirUri)
        }.getOrDefault(false)
    }

    private data class ChildDoc(
        val documentId: String,
        val displayName: String,
        val isDirectory: Boolean
    )

    private fun resolveExistingDirPath(treeUri: Uri, subDirectories: List<String>): String? {
        var currentId = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
        for (segment in subDirectories) {
            val clean = segment.trim()
            if (clean.isEmpty()) continue
            val child = findChildDocument(treeUri, currentId, clean) ?: return null
            if (!child.isDirectory) return null
            currentId = child.documentId
        }
        return currentId
    }

    private fun resolveOrCreateDirPath(treeUri: Uri, subDirectories: List<String>): String? {
        var currentId = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
        for (segment in subDirectories) {
            val clean = segment.trim()
            if (clean.isEmpty()) continue
            val existing = findChildDocument(treeUri, currentId, clean)
            currentId = if (existing != null && existing.isDirectory) {
                existing.documentId
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentId)
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    parentUri,
                    Document.MIME_TYPE_DIR,
                    clean
                ) ?: return null
                DocumentsContract.getDocumentId(createdUri) ?: return null
            }
        }
        return currentId
    }

    private fun findChildDocument(treeUri: Uri, parentDocId: String, targetName: String): ChildDoc? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE
        )
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getString(idIdx) else null
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                if (id != null && name == targetName) {
                    return ChildDoc(id, name, mime == Document.MIME_TYPE_DIR)
                }
            }
        }
        return null
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_ASSET_BYTES = 64 * 1024 * 1024
    }
}

/**
 * Safe SAF URI helpers so native/platform decoders never treat content:// URIs as raw filesystem paths.
 */
object SafUriHelper {
    fun openReadOnlyFileDescriptor(context: Context, uri: Uri): ParcelFileDescriptor? {
        return runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
    }

    fun copyToManagedCache(context: Context, uri: Uri, prefix: String, suffix: String): File? {
        return runCatching {
            val tmp = File.createTempFile(prefix, suffix, context.cacheDir)
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
                true
            } ?: false
            if (copied) tmp else {
                tmp.delete()
                null
            }
        }.getOrNull()
    }
}

internal fun deriveNameFromTreeUri(treeUri: Uri): String {
    val seg = treeUri.lastPathSegment.orEmpty()
    val afterColon = seg.substringAfterLast(':', seg)
    val leaf = afterColon.substringAfterLast('/', afterColon).trim()
    return leaf.ifBlank { "HEAVEN EDITOR STUDIO" }
}

/**
 * Manages persisted user-selected SAF project folder access, project JSON + asset mirroring,
 * and automatic revocation detection/recovery without requesting broad storage permissions.
 */
class ProjectFolderStorageManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val gateway: SafDocumentGateway = AndroidSafDocumentGateway(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    companion object {
        const val RECOMMENDED_FOLDER_NAME = "HEAVEN EDITOR STUDIO"
        private const val DIR_PROJECTS = "projects"
        private const val DIR_ASSETS = "studio_assets"
    }

    private val safMutex = Mutex()

    private val _folderInfo = MutableStateFlow(ProjectFolderInfo())
    val folderInfo: StateFlow<ProjectFolderInfo> = _folderInfo.asStateFlow()

    suspend fun initializeAndValidate(): ProjectFolderInfo = withContext(ioDispatcher) {
        safMutex.withLock {
            val prefs = settingsRepository.projectFolderPrefsFlow.first()
            validateFromPrefsLocked(prefs)
        }
    }

    suspend fun revalidate(): ProjectFolderInfo = withContext(ioDispatcher) {
        safMutex.withLock {
            val prefs = settingsRepository.projectFolderPrefsFlow.first()
            validateFromPrefsLocked(prefs)
        }
    }

    private suspend fun validateFromPrefsLocked(
        prefs: SettingsRepository.StoredProjectFolderPrefs
    ): ProjectFolderInfo {
        val rawUri = prefs.treeUriString
        if (rawUri.isNullOrBlank()) {
            return ProjectFolderInfo(
                status = FolderAccessStatus.NOT_CONFIGURED,
                treeUriString = null,
                displayName = null,
                onboardingDismissed = prefs.onboardingDismissed,
                revokedNoticeDismissed = prefs.revokedNoticeDismissed
            ).also { _folderInfo.value = it }
        }
        val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
        val hasPerm = uri != null && gateway.hasPersistedReadWritePermission(uri)
        val validDisplayName = if (uri != null && hasPerm) {
            gateway.queryTreeDisplayNameAndValid(uri)
        } else null

        val next = if (validDisplayName != null) {
            if (validDisplayName != prefs.displayName) {
                settingsRepository.saveProjectFolderPrefs(
                    treeUriString = rawUri,
                    displayName = validDisplayName,
                    onboardingDismissed = true,
                    revokedNoticeDismissed = false
                )
            }
            ProjectFolderInfo(
                status = FolderAccessStatus.GRANTED,
                treeUriString = rawUri,
                displayName = validDisplayName,
                statusMessage = "Connected to '$validDisplayName'",
                onboardingDismissed = true,
                revokedNoticeDismissed = false
            )
        } else {
            val prevStatus = _folderInfo.value.status
            val resetDismiss = prevStatus == FolderAccessStatus.GRANTED
            if (resetDismiss && prefs.revokedNoticeDismissed) {
                settingsRepository.setProjectFolderRevokedDismissed(false)
            }
            ProjectFolderInfo(
                status = FolderAccessStatus.REVOKED_OR_INVALID,
                treeUriString = rawUri,
                displayName = prefs.displayName ?: deriveNameFromTreeUri(Uri.parse(rawUri)),
                statusMessage = "Access to your project folder was revoked or the folder is unavailable.",
                onboardingDismissed = true,
                revokedNoticeDismissed = if (resetDismiss) false else prefs.revokedNoticeDismissed
            )
        }
        _folderInfo.value = next
        return next
    }

    suspend fun onUserSelectedTreeUri(treeUri: Uri?): ProjectFolderInfo = withContext(ioDispatcher) {
        if (treeUri == null) {
            // Respect cancellation without re-prompting in a loop
            safMutex.withLock {
                val cur = _folderInfo.value
                val prefs = settingsRepository.projectFolderPrefsFlow.first()
                if (cur.status == FolderAccessStatus.NOT_CONFIGURED) {
                    settingsRepository.setProjectFolderOnboardingDismissed(true)
                    val next = cur.copy(
                        onboardingDismissed = true,
                        statusMessage = "Folder selection canceled. You can select a folder anytime in Settings."
                    )
                    _folderInfo.value = next
                    return@withContext next
                } else {
                    val next = cur.copy(
                        statusMessage = "Folder selection canceled.",
                        onboardingDismissed = prefs.onboardingDismissed
                    )
                    _folderInfo.value = next
                    return@withContext next
                }
            }
        }

        safMutex.withLock {
            val takeResult = gateway.takePersistableReadWritePermission(treeUri)
            if (takeResult.isFailure) {
                val next = _folderInfo.value.copy(
                    status = FolderAccessStatus.REVOKED_OR_INVALID,
                    treeUriString = treeUri.toString(),
                    displayName = deriveNameFromTreeUri(treeUri),
                    statusMessage = "Permission grant could not be persisted: ${takeResult.exceptionOrNull()?.localizedMessage ?: "Access denied"}",
                    onboardingDismissed = true,
                    revokedNoticeDismissed = false
                )
                _folderInfo.value = next
                return@withContext next
            }

            val displayName = gateway.queryTreeDisplayNameAndValid(treeUri)
            if (displayName == null) {
                val next = ProjectFolderInfo(
                    status = FolderAccessStatus.REVOKED_OR_INVALID,
                    treeUriString = treeUri.toString(),
                    displayName = deriveNameFromTreeUri(treeUri),
                    statusMessage = "Selected folder could not be opened for read/write access.",
                    onboardingDismissed = true,
                    revokedNoticeDismissed = false
                )
                _folderInfo.value = next
                return@withContext next
            }

            val prevUriStr = settingsRepository.projectFolderPrefsFlow.first().treeUriString
            if (!prevUriStr.isNullOrBlank() && prevUriStr != treeUri.toString()) {
                runCatching { gateway.releasePersistableReadWritePermission(Uri.parse(prevUriStr)) }
            }

            settingsRepository.saveProjectFolderPrefs(
                treeUriString = treeUri.toString(),
                displayName = displayName,
                onboardingDismissed = true,
                revokedNoticeDismissed = false
            )
            val granted = ProjectFolderInfo(
                status = FolderAccessStatus.GRANTED,
                treeUriString = treeUri.toString(),
                displayName = displayName,
                statusMessage = "Project folder set to '$displayName'",
                onboardingDismissed = true,
                revokedNoticeDismissed = false
            )
            _folderInfo.value = granted
            granted
        }
    }

    suspend fun dismissFirstLaunchPrompt() = withContext(ioDispatcher) {
        safMutex.withLock {
            settingsRepository.setProjectFolderOnboardingDismissed(true)
            _folderInfo.value = _folderInfo.value.copy(onboardingDismissed = true)
        }
    }

    suspend fun dismissRevokedPrompt() = withContext(ioDispatcher) {
        safMutex.withLock {
            settingsRepository.setProjectFolderRevokedDismissed(true)
            _folderInfo.value = _folderInfo.value.copy(revokedNoticeDismissed = true)
        }
    }

    suspend fun disconnectFolder(): ProjectFolderInfo = withContext(ioDispatcher) {
        safMutex.withLock {
            val prefs = settingsRepository.projectFolderPrefsFlow.first()
            prefs.treeUriString?.let { raw ->
                runCatching { gateway.releasePersistableReadWritePermission(Uri.parse(raw)) }
            }
            settingsRepository.saveProjectFolderPrefs(
                treeUriString = null,
                displayName = null,
                onboardingDismissed = true,
                revokedNoticeDismissed = false
            )
            ProjectFolderInfo(
                status = FolderAccessStatus.NOT_CONFIGURED,
                treeUriString = null,
                displayName = null,
                statusMessage = "External project folder disconnected. Using app-private local storage.",
                onboardingDismissed = true,
                revokedNoticeDismissed = false
            ).also { _folderInfo.value = it }
        }
    }

    suspend fun saveProjectJson(projectId: String, json: String): Boolean = withContext(ioDispatcher) {
        safMutex.withLock {
            val treeUri = activeTreeUriLocked() ?: return@withContext false
            val safeFile = "${sanitizeId(projectId)}.hstudio"
            val result = gateway.writeDocumentBytes(
                treeUri = treeUri,
                subDirectories = listOf(DIR_PROJECTS),
                fileName = safeFile,
                mimeType = "application/json",
                bytes = json.toByteArray(Charsets.UTF_8)
            )
            handleWriteResultLocked(result)
        }
    }

    suspend fun saveRelativeAsset(relPath: String, bytes: ByteArray, mimeType: String = "application/octet-stream"): Boolean =
        withContext(ioDispatcher) {
            safMutex.withLock {
                val treeUri = activeTreeUriLocked() ?: return@withContext false
                val (dirs, fileName) = splitRelPath(relPath) ?: return@withContext false
                val result = gateway.writeDocumentBytes(
                    treeUri = treeUri,
                    subDirectories = dirs,
                    fileName = fileName,
                    mimeType = mimeType,
                    bytes = bytes
                )
                handleWriteResultLocked(result)
            }
        }

    fun saveRelativeAssetBlocking(relPath: String, bytes: ByteArray, mimeType: String = "application/octet-stream"): Boolean {
        val info = _folderInfo.value
        if (info.status != FolderAccessStatus.GRANTED) return false
        val uriStr = info.treeUriString ?: return false
        val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
        val (dirs, fileName) = splitRelPath(relPath) ?: return false
        val result = gateway.writeDocumentBytes(treeUri, dirs, fileName, mimeType, bytes)
        if (result.isFailure) {
            markRevokedNonSuspending(result.exceptionOrNull())
            return false
        }
        return true
    }

    fun materializeRelativeAssetToCacheIfMissing(relPath: String, targetFile: File): Boolean {
        if (targetFile.exists()) return true
        val info = _folderInfo.value
        if (info.status != FolderAccessStatus.GRANTED) return false
        val uriStr = info.treeUriString ?: return false
        val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
        val (dirs, fileName) = splitRelPath(relPath) ?: return false
        val bytes = gateway.readDocumentBytes(treeUri, dirs, fileName) ?: return false
        return runCatching {
            targetFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            targetFile.writeBytes(bytes)
            true
        }.getOrDefault(false)
    }

    suspend fun deleteProjectData(projectId: String) = withContext(ioDispatcher) {
        safMutex.withLock {
            val treeUri = activeTreeUriLocked() ?: return@withContext
            val safeId = sanitizeId(projectId)
            gateway.deleteDocument(treeUri, listOf(DIR_PROJECTS), "$safeId.hstudio")
            gateway.deleteSubTree(treeUri, listOf(DIR_ASSETS, safeId))
        }
    }

    suspend fun syncExistingProjectsToFolder(
        projects: List<ProjectDocument>,
        appFilesDir: File
    ): Int = withContext(ioDispatcher) {
        var synced = 0
        for (doc in projects) {
            val json = ProjectJsonCodec.encode(doc)
            if (saveProjectJson(doc.metadata.id, json)) {
                synced++
            }
            val safeId = sanitizeId(doc.metadata.id)
            val assetDir = File(appFilesDir, "$DIR_ASSETS/$safeId")
            if (assetDir.exists() && assetDir.isDirectory) {
                assetDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(appFilesDir).invariantSeparatorsPath
                    val mime = guessMime(f.name)
                    runCatching { saveRelativeAsset(rel, f.readBytes(), mime) }
                }
            }
        }
        synced
    }

    private fun activeTreeUriLocked(): Uri? {
        val cur = _folderInfo.value
        if (cur.status != FolderAccessStatus.GRANTED) return null
        val uriStr = cur.treeUriString ?: return null
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        if (!gateway.hasPersistedReadWritePermission(uri)) {
            markRevokedNonSuspending(SecurityException("Persistable permission missing"))
            return null
        }
        return uri
    }

    private suspend fun handleWriteResultLocked(result: Result<Unit>): Boolean {
        if (result.isSuccess) return true
        val err = result.exceptionOrNull()
        if (err is SecurityException || !isCurrentGrantStillValidLocked()) {
            settingsRepository.setProjectFolderRevokedDismissed(false)
            _folderInfo.value = _folderInfo.value.copy(
                status = FolderAccessStatus.REVOKED_OR_INVALID,
                statusMessage = "Folder write failed because access was revoked or removed. Please select the folder again.",
                revokedNoticeDismissed = false
            )
        }
        return false
    }

    private fun isCurrentGrantStillValidLocked(): Boolean {
        val uriStr = _folderInfo.value.treeUriString ?: return false
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
        return gateway.hasPersistedReadWritePermission(uri) && gateway.queryTreeDisplayNameAndValid(uri) != null
    }

    private fun markRevokedNonSuspending(err: Throwable?) {
        val cur = _folderInfo.value
        if (cur.status == FolderAccessStatus.GRANTED) {
            _folderInfo.value = cur.copy(
                status = FolderAccessStatus.REVOKED_OR_INVALID,
                statusMessage = "Folder access lost${err?.localizedMessage?.let { ": $it" } ?: ""}. Select your project folder again.",
                revokedNoticeDismissed = false
            )
        }
    }

    private fun splitRelPath(relPath: String): Pair<List<String>, String>? {
        val parts = relPath.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        if (parts.isEmpty()) return null
        return parts.dropLast(1) to parts.last()
    }

    private fun sanitizeId(id: String): String = id.replace(Regex("[^A-Za-z0-9_\\-]"), "_")

    private fun guessMime(fileName: String): String = when {
        fileName.endsWith(".png", ignoreCase = true) -> "image/png"
        fileName.endsWith(".jpg", ignoreCase = true) || fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
        fileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
        fileName.endsWith(".json", ignoreCase = true) || fileName.endsWith(".hstudio", ignoreCase = true) -> "application/json"
        else -> "application/octet-stream"
    }
}

object ProjectFolderStorageRegistry {
    @Volatile
    private var instance: ProjectFolderStorageManager? = null

    fun getInstance(context: Context): ProjectFolderStorageManager {
        return instance ?: synchronized(this) {
            instance ?: ProjectFolderStorageManager(
                context.applicationContext,
                SettingsRepository(context.applicationContext)
            ).also { instance = it }
        }
    }
}
