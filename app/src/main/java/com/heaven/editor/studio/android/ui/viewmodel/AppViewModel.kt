package com.heaven.editor.studio.android.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.MemoryTrimDispatcher
import com.heaven.editor.studio.android.data.local.*
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.domain.service.ProjectCreationOutcome
import com.heaven.editor.studio.android.domain.service.ProjectCreationPipeline
import com.heaven.editor.studio.android.domain.service.ProjectCreationRequest
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.media.MediaAndArchiveEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class HomeUiState(
    val projects: List<ProjectDocument> = emptyList(),
    val archivedProjects: List<ProjectDocument> = emptyList(),
    val filter: ProjectFilter = ProjectFilter.ALL,
    val sort: ProjectSort = ProjectSort.RECENTLY_MODIFIED,
    val searchQuery: String = "",
    val isGridMode: Boolean = true,
    val selectedProjectIds: Set<String> = emptySet(),
    val multiSelectMode: Boolean = false,
    val recoveryCandidates: List<ProjectDocument> = emptyList()
)

data class CreateProjectUiState(
    val step: Int = 0, // 0 = Type Selection, 1 = Setup
    val selectedChoice: CreateChoice? = null,
    val targetProjectType: ProjectType = ProjectType.IMAGE_EDITOR,
    val name: String = "Untitled Image Project",
    val nameError: String? = null,
    val conflictSuggestion: String? = null,
    val isCreating: Boolean = false,
    val creationStageMessage: String = "",
    val creationError: String? = null,
    // Image Editor setup
    val widthPx: Int = 1920,
    val heightPx: Int = 1080,
    val orientation: CanvasOrientation = CanvasOrientation.LANDSCAPE,
    val dpi: Int = 300,
    val backgroundMode: CanvasBackgroundMode = CanvasBackgroundMode.TRANSPARENT_CHECKER,
    val colorMode: String = "RGB (8-bit)",
    // Video Editor setup
    val videoWidthPx: Int = 1920,
    val videoHeightPx: Int = 1080,
    val videoFps: Int = 30,
    val videoAspectRatio: String = "16:9",
    val videoAudioSampleRateHz: Int = 48000,
    // Preserved reusable 3D defaults
    val sceneTemplate: SceneTemplate3D = SceneTemplate3D.EMPTY,
    val units: SceneUnits = SceneUnits.METRIC,
    val showGrid: Boolean = true,
    val viewportMode: ProjectionMode = ProjectionMode.PERSPECTIVE,
    val starterPrimitive: PrimitiveType? = null
)

data class ImportFlowUiState(
    val category: ImportCategory = ImportCategory.PROJECT_FILE,
    val uiState: ImportUiState = ImportUiState.NO_FILE_SELECTED,
    val isInspecting: Boolean = false,
    val candidate: ImportFileCandidate? = null,
    val compatibilitySummary: String = "",
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
    val conflictProjectId: String? = null,
    val replaceExisting: Boolean = false,
    val importedProjectId: String? = null,
    val importedProject: ProjectDocument? = null,
    val batchOutcomes: List<ImportInspectionOutcome> = emptyList(),
    val activeOutcomeIndex: Int = 0,
    val batchImportedCount: Int = 0,
    val detectedCategoryLabel: String = "",
    val detectedFormatLabel: String = "",
    val missingDependencies: List<String> = emptyList(),
    val metadataDetails: Map<String, String> = emptyMap(),
    val ioLogsSummary: String = ""
)

data class ExportFlowUiState(
    val sourceProject: ProjectDocument? = null,
    val selectedFormat: ExportFormatSpec = ExportFormatsCatalog.allFormats.first(),
    val contentScope: ExportContentScope = ExportContentScope.FULL_PROJECT,
    val selectedObjectIds: Set<String> = emptySet(),
    val includeTextures: Boolean = true,
    val includeMaterials: Boolean = true,
    val includeRigging: Boolean = true,
    val includeAnimation: Boolean = true,
    val includeCamerasLights: Boolean = true,
    val includeMetadata: Boolean = true,
    val textureResolution: String = "1K",
    val polygonReductionPct: Int = 0,
    val imageResolutionScale: Int = 100,
    val compressionLevel: Int = 85,
    val transparentBackground: Boolean = true,
    val activeLayerOnly: Boolean = false,
    val activeFrameOnly: Boolean = true,
    val binaryVariant: Boolean = true,
    val samples: Int = 32,
    val scaleFactor: Float = 1.0f,
    val axisConversion: String = "Y-Up / Right-Handed",
    val triangulate: Boolean = false,
    val applyModifiers: Boolean = true,
    val statusMessage: String? = null,
    val isExporting: Boolean = false,
    val lastBundleSummary: String? = null
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = HeavenStudioDatabase.getInstance(application)
    val settingsRepository = SettingsRepository(application)
    val folderStorageManager: ProjectFolderStorageManager = ProjectFolderStorageRegistry.getInstance(application)
    val projectFolderInfo: StateFlow<ProjectFolderInfo> = folderStorageManager.folderInfo
    val projectRepository = ProjectRepository(
        dao = db.projectDao(),
        storageDir = application.filesDir,
        folderStorageManager = folderStorageManager
    )
    private val creationPipeline = ProjectCreationPipeline(projectRepository)
    private val trimUnregister = MemoryTrimDispatcher.register { aggressive ->
        projectRepository.trimMemory(aggressive)
    }

    val deviceCapabilities: DeviceCapabilities
        get() = DeviceCapabilities.getCachedOrFallback()

    private var createProjectJob: Job? = null
    private var importJob: Job? = null
    private var pendingImportPayload: PendingImportPayload? = null
    private var pendingBatchOutcomes: List<ImportInspectionOutcome> = emptyList()

    val ioJobManager = ImportExportJobManager(viewModelScope)
    val ioJobs: StateFlow<List<IoJobProgress>> = ioJobManager.jobs

    fun cancelIoJob(jobId: String) = ioJobManager.cancelJob(jobId)
    fun clearFinishedIoJobs() = ioJobManager.clearFinished()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val recentSearches: StateFlow<List<String>> = settingsRepository.recentSearchesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _filter = MutableStateFlow(ProjectFilter.ALL)
    private val _sort = MutableStateFlow(ProjectSort.RECENTLY_MODIFIED)
    private val _searchQuery = MutableStateFlow("")
    private val _isGridMode = MutableStateFlow(true)
    private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
    private val _multiSelectMode = MutableStateFlow(false)
    private val _recoveryCandidates = MutableStateFlow<List<ProjectDocument>>(emptyList())

    val homeState: StateFlow<HomeUiState> = combine(
        projectRepository.activeProjectsFlow.catch { emit(emptyList()) },
        projectRepository.archivedProjectsFlow.catch { emit(emptyList()) },
        _filter,
        _sort,
        _searchQuery,
        _isGridMode,
        _selectedIds,
        _multiSelectMode,
        _recoveryCandidates
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val active = arr[0] as List<ProjectDocument>
        @Suppress("UNCHECKED_CAST")
        val archived = arr[1] as List<ProjectDocument>
        val filter = arr[2] as ProjectFilter
        val sort = arr[3] as ProjectSort
        val query = arr[4] as String
        val isGrid = arr[5] as Boolean
        @Suppress("UNCHECKED_CAST")
        val selIds = arr[6] as Set<String>
        val multi = arr[7] as Boolean
        @Suppress("UNCHECKED_CAST")
        val recovery = arr[8] as List<ProjectDocument>

        val filtered = active.filter { doc ->
            val matchesFilter = when (filter) {
                ProjectFilter.ALL -> true
                ProjectFilter.IMAGE_EDITOR -> !doc.metadata.type.is3D
                ProjectFilter.VIDEO_EDITOR -> doc.metadata.type.is3D
            }
            val q = query.trim()
            val matchesQuery = q.isEmpty() ||
                doc.metadata.name.contains(q, ignoreCase = true) ||
                doc.metadata.type.label.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }

        val sorted = when (sort) {
            ProjectSort.RECENTLY_MODIFIED -> filtered.sortedByDescending { it.metadata.modifiedAt }
            ProjectSort.RECENTLY_OPENED -> filtered.sortedByDescending { it.metadata.lastOpenedAt }
            ProjectSort.NAME_ASC -> filtered.sortedBy { it.metadata.name.lowercase() }
            ProjectSort.NAME_DESC -> filtered.sortedByDescending { it.metadata.name.lowercase() }
            ProjectSort.CREATED_DATE -> filtered.sortedByDescending { it.metadata.createdAt }
            ProjectSort.PROJECT_TYPE -> filtered.sortedBy { it.metadata.type.label }
        }

        HomeUiState(
            projects = sorted,
            archivedProjects = archived,
            filter = filter,
            sort = sort,
            searchQuery = query,
            isGridMode = isGrid,
            selectedProjectIds = selIds,
            multiSelectMode = multi,
            recoveryCandidates = recovery
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    private val _createState = MutableStateFlow(CreateProjectUiState())
    val createState: StateFlow<CreateProjectUiState> = _createState.asStateFlow()

    private val _importState = MutableStateFlow(ImportFlowUiState())
    val importState: StateFlow<ImportFlowUiState> = _importState.asStateFlow()

    private val _exportState = MutableStateFlow(ExportFlowUiState())
    val exportState: StateFlow<ExportFlowUiState> = _exportState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { DeviceCapabilities.detect(getApplication()) }
            runCatching { folderStorageManager.initializeAndValidate() }
        }
        refreshRecoveryCandidates()
    }

    fun revalidateProjectFolder() {
        viewModelScope.launch {
            runCatching { folderStorageManager.revalidate() }
        }
    }

    fun onProjectFolderSelected(treeUri: Uri?) {
        viewModelScope.launch {
            val info = folderStorageManager.onUserSelectedTreeUri(treeUri)
            if (info.status == FolderAccessStatus.GRANTED) {
                runCatching {
                    val active = projectRepository.activeProjectsFlow.first()
                    val archived = projectRepository.archivedProjectsFlow.first()
                    folderStorageManager.syncExistingProjectsToFolder(
                        projects = active + archived,
                        appFilesDir = getApplication<Application>().filesDir
                    )
                }
            }
        }
    }

    fun dismissProjectFolderOnboarding() {
        viewModelScope.launch {
            folderStorageManager.dismissFirstLaunchPrompt()
        }
    }

    fun dismissProjectFolderRevokedNotice() {
        viewModelScope.launch {
            folderStorageManager.dismissRevokedPrompt()
        }
    }

    fun disconnectProjectFolder() {
        viewModelScope.launch {
            folderStorageManager.disconnectFolder()
        }
    }

    fun refreshRecoveryCandidates() {
        viewModelScope.launch {
            runCatching {
                if (settings.value.recoveryPromptEnabled) {
                    _recoveryCandidates.value = projectRepository.getRecoveryCandidates()
                }
            }
        }
    }

    fun recoverProject(projectId: String, onRecovered: (String) -> Unit) {
        viewModelScope.launch {
            val candidate = _recoveryCandidates.value.firstOrNull { it.metadata.id == projectId } ?: return@launch
            runCatching { projectRepository.saveProject(candidate) }
                .onSuccess {
                    _recoveryCandidates.value = _recoveryCandidates.value.filterNot { it.metadata.id == projectId }
                    onRecovered(projectId)
                }
        }
    }

    fun discardRecovery(projectId: String) {
        viewModelScope.launch {
            runCatching { projectRepository.discardRecoverySnapshot(projectId) }
            _recoveryCandidates.value = _recoveryCandidates.value.filterNot { it.metadata.id == projectId }
        }
    }

    // Home Browser Actions
    fun setFilter(filter: ProjectFilter) { _filter.value = filter }
    fun setSort(sort: ProjectSort) { _sort.value = sort }
    fun setSearchQuery(q: String) { _searchQuery.value = q }
    fun commitSearchToHistory(q: String) {
        viewModelScope.launch { settingsRepository.addRecentSearch(q) }
    }
    fun clearRecentSearches() {
        viewModelScope.launch { settingsRepository.clearRecentSearches() }
    }
    fun toggleGridMode() { _isGridMode.value = !_isGridMode.value }

    fun toggleSelectProject(id: String) {
        val cur = _selectedIds.value
        _selectedIds.value = if (id in cur) cur - id else if (_multiSelectMode.value) cur + id else setOf(id)
    }

    fun enterMultiSelect(initialId: String) {
        _multiSelectMode.value = true
        _selectedIds.value = _selectedIds.value + initialId
    }

    fun clearSelection() {
        _multiSelectMode.value = false
        _selectedIds.value = emptySet()
    }

    fun renameProject(id: String, newName: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            when (val v = projectRepository.validateName(newName, excludeProjectId = id)) {
                is NameValidationResult.Invalid -> onResult(v.reason)
                is NameValidationResult.Conflict -> onResult("A project with that name already exists. Try '${v.suggestedAlternative}'.")
                NameValidationResult.Valid -> {
                    projectRepository.renameProject(id, newName)
                    onResult(null)
                }
            }
        }
    }

    fun duplicateProject(id: String, newName: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            when (val v = projectRepository.validateName(newName)) {
                is NameValidationResult.Invalid -> onResult(v.reason)
                is NameValidationResult.Conflict -> onResult("Name already exists. Suggested: '${v.suggestedAlternative}'.")
                NameValidationResult.Valid -> {
                    projectRepository.duplicateProject(id, newName)
                    clearSelection()
                    onResult(null)
                }
            }
        }
    }

    fun archiveProjects(ids: Set<String>) {
        viewModelScope.launch {
            ids.forEach { runCatching { projectRepository.archiveProject(it, true) } }
            clearSelection()
        }
    }

    fun restoreProject(id: String) {
        viewModelScope.launch { runCatching { projectRepository.archiveProject(id, false) } }
    }

    fun deleteProjects(ids: Set<String>) {
        val appFilesDir = getApplication<Application>().filesDir
        viewModelScope.launch {
            ids.forEach { id ->
                runCatching { projectRepository.deleteProject(id) }
                withContext(Dispatchers.IO) {
                    val safeId = id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                    val assetDir = java.io.File(appFilesDir, "studio_assets/$safeId")
                    if (assetDir.exists()) {
                        runCatching { assetDir.deleteRecursively() }
                    }
                }
            }
            clearSelection()
        }
    }

    // Direct Creation Flows ("New Video" -> 3D Workspace, "New Design" -> 2D Workspace)
    fun createAndOpenDirectProject(type: ProjectType, onCreated: (ProjectDocument) -> Unit) {
        if (_createState.value.isCreating || createProjectJob?.isActive == true) return
        val s = settings.value
        val prefix = s.defaultNamingTemplate.trim().ifBlank { "Untitled" }
        val baseName = if (type.is3D) "$prefix Video" else "$prefix Design"
        val canvas2D = Canvas2DConfig(
            widthPx = s.default2DWidth.coerceIn(16, 8192),
            heightPx = s.default2DHeight.coerceIn(16, 8192)
        )
        val config3D = Scene3DConfig(
            units = s.default3DUnits,
            showGrid = s.defaultGridVisible,
            showAxes = true,
            startupViewportMode = s.defaultViewportProjection
        )
        val videoConfig = VideoEditorConfig()

        _createState.update {
            it.copy(
                targetProjectType = type,
                isCreating = true,
                creationStageMessage = "Creating project…",
                nameError = null,
                conflictSuggestion = null,
                creationError = null
            )
        }

        createProjectJob = viewModelScope.launch {
            try {
                val resolvedName = when (val validation = projectRepository.validateName(baseName)) {
                    is NameValidationResult.Conflict -> validation.suggestedAlternative
                    is NameValidationResult.Invalid -> if (type.is3D) "Untitled Video" else "Untitled Design"
                    NameValidationResult.Valid -> baseName
                }
                val request = ProjectCreationRequest(
                    name = resolvedName,
                    type = type,
                    canvas2D = canvas2D,
                    config3D = config3D,
                    videoConfig = videoConfig
                )
                when (
                    val outcome = creationPipeline.execute(request) { stageMsg ->
                        _createState.update { it.copy(creationStageMessage = stageMsg) }
                    }
                ) {
                    is ProjectCreationOutcome.Success -> {
                        _createState.update { it.copy(isCreating = false, creationStageMessage = "") }
                        onCreated(outcome.document)
                    }
                    is ProjectCreationOutcome.ValidationFailed -> {
                        _createState.update {
                            it.copy(
                                isCreating = false,
                                creationStageMessage = "",
                                nameError = outcome.reason,
                                conflictSuggestion = outcome.suggestedAlternative
                            )
                        }
                    }
                    is ProjectCreationOutcome.Error -> {
                        _createState.update {
                            it.copy(
                                isCreating = false,
                                creationStageMessage = "",
                                creationError = outcome.message
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                _createState.update {
                    it.copy(isCreating = false, creationStageMessage = "")
                }
            }
        }
    }

    fun resetCreateFlow() {
        createProjectJob?.cancel()
        createProjectJob = null
        val s = settings.value
        _createState.value = CreateProjectUiState(
            widthPx = s.default2DWidth,
            heightPx = s.default2DHeight,
            units = s.default3DUnits,
            showGrid = s.defaultGridVisible,
            viewportMode = s.defaultViewportProjection
        )
    }

    fun selectCreateChoice(choice: CreateChoice) {
        if (_createState.value.isCreating) return
        val s = settings.value
        val type = when (choice) {
            CreateChoice.IMAGE_EDITOR -> ProjectType.IMAGE_EDITOR
            CreateChoice.VIDEO_EDITOR -> ProjectType.VIDEO_EDITOR
        }
        val baseName = "${s.defaultNamingTemplate} ${type.badge} Project"
        _createState.update {
            it.copy(
                selectedChoice = choice,
                targetProjectType = type,
                name = baseName,
                nameError = null,
                conflictSuggestion = null,
                creationError = null
            )
        }
    }

    fun proceedToSetup() {
        if (_createState.value.selectedChoice != null && !_createState.value.isCreating) {
            _createState.update { it.copy(step = 1) }
        }
    }

    fun backToTypeSelection() {
        cancelCreateProject()
        _createState.update { it.copy(step = 0, creationError = null) }
    }

    fun updateCreateState(transform: (CreateProjectUiState) -> CreateProjectUiState) {
        if (_createState.value.isCreating) return
        _createState.update {
            val next = transform(it)
            next.copy(nameError = null, conflictSuggestion = null, creationError = null)
        }
    }

    fun cancelCreateProject() {
        createProjectJob?.cancel()
        createProjectJob = null
        _createState.update {
            it.copy(
                isCreating = false,
                creationStageMessage = "",
                creationError = null
            )
        }
    }

    fun submitCreateProject(onCreated: (ProjectDocument) -> Unit) {
        val cur = _createState.value
        if (cur.isCreating || createProjectJob?.isActive == true) return

        val canvas2D = Canvas2DConfig(
            widthPx = cur.widthPx.coerceIn(16, 8192),
            heightPx = cur.heightPx.coerceIn(16, 8192),
            orientation = cur.orientation,
            dpi = cur.dpi,
            backgroundMode = cur.backgroundMode,
            colorMode = cur.colorMode
        )
        val config3D = Scene3DConfig(
            units = cur.units,
            showGrid = cur.showGrid,
            showAxes = true,
            startupViewportMode = cur.viewportMode,
            starterPrimitive = if (cur.sceneTemplate == SceneTemplate3D.PRIMITIVE_STARTER) {
                cur.starterPrimitive ?: PrimitiveType.CUBE
            } else {
                cur.starterPrimitive
            }
        )
        val videoConfig = VideoEditorConfig(
            widthPx = cur.videoWidthPx.coerceIn(16, 8192),
            heightPx = cur.videoHeightPx.coerceIn(16, 8192),
            frameRateFps = cur.videoFps,
            aspectRatio = cur.videoAspectRatio,
            audioSampleRateHz = cur.videoAudioSampleRateHz
        )
        val request = ProjectCreationRequest(
            name = cur.name,
            type = cur.targetProjectType,
            canvas2D = canvas2D,
            config3D = config3D,
            videoConfig = videoConfig
        )

        _createState.update {
            it.copy(
                isCreating = true,
                creationStageMessage = "Validating project…",
                nameError = null,
                conflictSuggestion = null,
                creationError = null
            )
        }

        createProjectJob = viewModelScope.launch {
            try {
                when (
                    val outcome = creationPipeline.execute(request) { stageMsg ->
                        _createState.update { it.copy(creationStageMessage = stageMsg) }
                    }
                ) {
                    is ProjectCreationOutcome.ValidationFailed -> {
                        _createState.update {
                            it.copy(
                                isCreating = false,
                                creationStageMessage = "",
                                nameError = outcome.reason,
                                conflictSuggestion = outcome.suggestedAlternative
                            )
                        }
                    }
                    is ProjectCreationOutcome.Error -> {
                        _createState.update {
                            it.copy(
                                isCreating = false,
                                creationStageMessage = "",
                                creationError = outcome.message
                            )
                        }
                    }
                    is ProjectCreationOutcome.Success -> {
                        _createState.update {
                            it.copy(isCreating = false, creationStageMessage = "")
                        }
                        onCreated(outcome.document)
                    }
                }
            } catch (_: CancellationException) {
                _createState.update {
                    it.copy(isCreating = false, creationStageMessage = "")
                }
            }
        }
    }

    fun loadProjectForOpen(projectId: String, onLoaded: (ProjectDocument?) -> Unit) {
        viewModelScope.launch {
            val fastDoc = homeState.value.projects.firstOrNull { it.metadata.id == projectId }
                ?: homeState.value.recoveryCandidates.firstOrNull { it.metadata.id == projectId }
                ?: _importState.value.importedProject?.takeIf { it.metadata.id == projectId }
            if (fastDoc != null) {
                onLoaded(fastDoc)
                return@launch
            }
            val loaded = runCatching { projectRepository.getProjectById(projectId) }.getOrNull()
            onLoaded(loaded)
        }
    }

    // Import Flow (S-04 — Universal Local Offline File Inspection & Batch Import)
    fun resetImportFlow() {
        importJob?.cancel()
        importJob = null
        pendingImportPayload = null
        pendingBatchOutcomes = emptyList()
        _importState.value = ImportFlowUiState(ioLogsSummary = StudioIoLogger.formatSummary())
    }

    fun setImportCategory(category: ImportCategory) {
        _importState.update { it.copy(category = category) }
    }

    fun inspectPickedUri(context: Context, uri: Uri) {
        inspectPickedUris(context, listOf(uri))
    }

    fun inspectPickedUris(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val appContext = context.applicationContext
        importJob?.cancel()
        pendingImportPayload = null
        pendingBatchOutcomes = emptyList()
        _importState.update {
            it.copy(
                isInspecting = true,
                errorMessage = null,
                importedProjectId = null,
                importedProject = null,
                batchOutcomes = emptyList(),
                activeOutcomeIndex = 0
            )
        }
        importJob = viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                FileImportEngine.inspectMultipleUris(appContext, uris) { name ->
                    projectRepository.findProjectIdByName(name)
                }
            }
            pendingBatchOutcomes = outcomes
            applyOutcomeSelection(0)
        }
    }

    fun selectImportBatchIndex(index: Int) {
        if (index in pendingBatchOutcomes.indices) {
            applyOutcomeSelection(index)
        }
    }

    private fun applyOutcomeSelection(index: Int) {
        val outcome = pendingBatchOutcomes.getOrNull(index) ?: return
        pendingImportPayload = outcome.payload
        _importState.update {
            it.copy(
                isInspecting = false,
                uiState = outcome.uiState,
                candidate = outcome.candidate,
                compatibilitySummary = outcome.compatibilitySummary,
                warnings = outcome.warnings,
                errorMessage = outcome.errorMessage,
                conflictProjectId = outcome.conflictProjectId,
                replaceExisting = false,
                importedProjectId = null,
                importedProject = null,
                batchOutcomes = pendingBatchOutcomes,
                activeOutcomeIndex = index,
                detectedCategoryLabel = outcome.detectedCategory.label,
                detectedFormatLabel = outcome.detectedFormat.label,
                missingDependencies = outcome.missingDependencies,
                metadataDetails = outcome.metadataDetails,
                ioLogsSummary = StudioIoLogger.formatSummary()
            )
        }
    }

    fun setReplaceExistingImport(replace: Boolean) {
        _importState.update { it.copy(replaceExisting = replace) }
    }

    fun executeImport() {
        val cur = _importState.value
        val candidate = cur.candidate ?: return
        if (cur.isInspecting || cur.uiState == ImportUiState.IMPORTING) return

        val importables = pendingBatchOutcomes.filter {
            it.uiState == ImportUiState.READY || it.uiState == ImportUiState.COMPATIBILITY_WARNING
        }
        val canImport = importables.isNotEmpty() || cur.uiState == ImportUiState.READY || cur.uiState == ImportUiState.COMPATIBILITY_WARNING
        if (!canImport) return

        val appContext = getApplication<Application>()
        val targets = importables.ifEmpty {
            listOf(
                ImportInspectionOutcome(
                    candidate = candidate,
                    uiState = cur.uiState,
                    compatibilitySummary = cur.compatibilitySummary,
                    warnings = cur.warnings,
                    conflictProjectId = cur.conflictProjectId,
                    payload = pendingImportPayload
                )
            )
        }
        val activeFmt = targets.firstOrNull()?.detectedFormat ?: FileFormatId.UNKNOWN

        importJob?.cancel()
        _importState.update { it.copy(uiState = ImportUiState.IMPORTING, errorMessage = null) }
        ioJobManager.submitJob(
            label = if (targets.size == 1) candidate.fileName else "Batch (${targets.size} files)",
            isExport = false,
            format = activeFmt
        ) { report ->
            try {
                var lastImported: ProjectDocument? = null
                var count = 0
                for ((idx, item) in targets.withIndex()) {
                    val frac = (idx + 0.5f) / targets.size.coerceAtLeast(1)
                    report(frac, "Importing ${item.candidate.fileName}…")
                    val replaceId = if (cur.replaceExisting && item.candidate.uriString == candidate.uriString) {
                        item.conflictProjectId
                    } else null
                    val imported = withContext(Dispatchers.IO) {
                        FileImportEngine.importIntoRepository(
                            context = appContext,
                            candidate = item.candidate,
                            payload = item.payload,
                            replaceExistingId = replaceId,
                            repository = projectRepository,
                            folderStorageManager = folderStorageManager
                        )
                    }
                    lastImported = imported
                    count++
                }
                pendingImportPayload = null
                pendingBatchOutcomes = emptyList()
                _importState.update {
                    it.copy(
                        uiState = ImportUiState.COMPLETED,
                        importedProjectId = lastImported?.metadata?.id,
                        importedProject = lastImported,
                        batchImportedCount = count,
                        errorMessage = null,
                        ioLogsSummary = StudioIoLogger.formatSummary()
                    )
                }
            } catch (ce: CancellationException) {
                _importState.update {
                    it.copy(uiState = ImportUiState.READY, errorMessage = "Import cancelled.", ioLogsSummary = StudioIoLogger.formatSummary())
                }
                throw ce
            } catch (t: Throwable) {
                _importState.update {
                    it.copy(uiState = ImportUiState.FAILED, errorMessage = t.localizedMessage ?: "Import failed.", ioLogsSummary = StudioIoLogger.formatSummary())
                }
                throw t
            }
        }
    }

    // Export Flow (S-13)
    fun openExportForProject(doc: ProjectDocument, selectedIds: Set<String> = emptySet()) {
        val s = settings.value
        val defaultFmt = ExportFormatsCatalog.allFormats.firstOrNull { it.id == s.defaultExportFormatId }
            ?: if (doc.metadata.type.is3D) ExportFormatsCatalog.allFormats.first { it.id == "glb" }
            else ExportFormatsCatalog.allFormats.first { it.id == "png" }
        _exportState.value = ExportFlowUiState(
            sourceProject = doc,
            selectedFormat = defaultFmt,
            selectedObjectIds = selectedIds,
            includeTextures = s.defaultExportIncludeTextures,
            includeMaterials = s.defaultExportIncludeMaterials,
            includeRigging = s.defaultExportIncludeRigging,
            includeAnimation = s.defaultExportIncludeAnimation,
            polygonReductionPct = s.defaultExportPolygonReductionPct,
            scaleFactor = s.defaultExportScaleFactor,
            triangulate = s.defaultExportTriangulate,
            textureResolution = s.defaultExportTextureSize,
            axisConversion = s.defaultExportAxisPreset,
            transparentBackground = doc.canvas2D.backgroundMode == CanvasBackgroundMode.TRANSPARENT_CHECKER
        )
    }

    fun updateExportState(transform: (ExportFlowUiState) -> ExportFlowUiState) {
        _exportState.update { transform(it).copy(statusMessage = null, lastBundleSummary = null) }
    }

    fun saveExportPresetToSettings() {
        val cur = _exportState.value
        viewModelScope.launch {
            settingsRepository.updateSettings(
                current = settings.value,
                transform = {
                    it.copy(
                        defaultExportFormatId = cur.selectedFormat.id,
                        defaultExportTextureSize = cur.textureResolution,
                        defaultExportAxisPreset = cur.axisConversion,
                        defaultExportIncludeTextures = cur.includeTextures,
                        defaultExportIncludeMaterials = cur.includeMaterials,
                        defaultExportIncludeRigging = cur.includeRigging,
                        defaultExportIncludeAnimation = cur.includeAnimation,
                        defaultExportPolygonReductionPct = cur.polygonReductionPct,
                        defaultExportScaleFactor = cur.scaleFactor,
                        defaultExportTriangulate = cur.triangulate
                    )
                }
            )
            _exportState.update { it.copy(statusMessage = "Export preset saved to Settings defaults.") }
        }
    }

    fun performNativeExportToUri(context: Context, uri: Uri) {
        val cur = _exportState.value
        val doc = cur.sourceProject ?: return
        val appContext = context.applicationContext
        val mappedFormat = resolveExportFormatId(cur.selectedFormat.id) ?: return

        _exportState.update { it.copy(isExporting = true, statusMessage = null, lastBundleSummary = null) }
        ioJobManager.submitJob(
            label = "Export ${doc.metadata.name}.${cur.selectedFormat.extension}",
            isExport = true,
            format = mappedFormat
        ) { report ->
            try {
                report(0.2f, "Encoding ${cur.selectedFormat.label}…")
                val hook = AndroidPlatformIoHook(appContext)
                val baseName = doc.metadata.name.ifBlank { "heaven_studio_export" }

                val output: UniversalExportOutput = withContext(Dispatchers.IO) {
                    if (cur.selectedFormat.id == "img_seq") {
                        val seqFiles = LinkedHashMap<String, ByteArray>()
                        val total = doc.state2D.frames.size.coerceAtLeast(1)
                        val opts2D = ExportOptions2D(
                            scalePercent = cur.imageResolutionScale,
                            quality = cur.compressionLevel,
                            transparentBackground = cur.transparentBackground,
                            activeLayerOnly = cur.activeLayerOnly,
                            activeFrameOnly = true
                        )
                        doc.state2D.frames.forEachIndexed { idx, _ ->
                            val frameDoc = doc.copy(state2D = doc.state2D.copy(currentFrameIndex = idx))
                            val single = UniversalFileEngine.exportProject(
                                doc = frameDoc,
                                format = FileFormatId.PNG,
                                baseName = "${baseName}_frame_${String.format(Locale.US, "%03d", idx + 1)}",
                                options2D = opts2D,
                                rasterHook = hook
                            )
                            seqFiles[single.primaryFileName] = single.primaryBytes
                            if (idx == 0 && total > 1) report(0.5f, "Rendering $total frames…")
                        }
                        val zipBytes = MediaAndArchiveEngine.bundleFilesAsZip(seqFiles)
                        UniversalExportOutput(FileFormatId.ZIP, "${baseName}_frames.zip", zipBytes)
                    } else {
                        val scopeIds = if (cur.contentScope == ExportContentScope.SELECTED_OBJECTS && cur.selectedObjectIds.isNotEmpty()) {
                            cur.selectedObjectIds
                        } else null
                        val opts3D = ExportOptions3D(
                            scaleFactor = cur.scaleFactor,
                            triangulate = cur.triangulate,
                            applyModifiers = cur.applyModifiers,
                            includeMaterials = cur.includeMaterials && cur.selectedFormat.supportsMaterials,
                            includeTextures = cur.includeTextures && cur.selectedFormat.supportsTextures,
                            includeAnimation = cur.includeAnimation && cur.selectedFormat.supportsAnimation,
                            binaryVariant = cur.binaryVariant,
                            selectedObjectIdsOnly = scopeIds,
                            includeRigging = cur.includeRigging && cur.selectedFormat.supportsRigging,
                            axisConversion = cur.axisConversion,
                            polygonReductionPct = if (cur.selectedFormat.supportsGeometry) cur.polygonReductionPct else 0
                        )
                        val opts2D = ExportOptions2D(
                            scalePercent = cur.imageResolutionScale,
                            quality = cur.compressionLevel,
                            transparentBackground = cur.transparentBackground,
                            activeLayerOnly = cur.activeLayerOnly,
                            activeFrameOnly = if (cur.selectedFormat.id == "gif_anim") false else cur.activeFrameOnly
                        )
                        UniversalFileEngine.exportProject(
                            doc = doc,
                            format = mappedFormat,
                            baseName = baseName,
                            options3D = opts3D,
                            options2D = opts2D,
                            projectEncoder = { d -> ProjectJsonCodec.encode(d) },
                            rasterHook = hook
                        )
                    }
                }

                report(0.8f, "Writing destination stream…")
                val bundleFilesWritten: List<String> = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        if (output.requiresBundleZip) {
                            val allEntries = linkedMapOf(output.primaryFileName to output.primaryBytes)
                            allEntries.putAll(output.companionFiles)
                            out.write(MediaAndArchiveEngine.bundleFilesAsZip(allEntries))
                            allEntries.keys.toList()
                        } else {
                            out.write(output.primaryBytes)
                            listOf(output.primaryFileName)
                        }
                    } ?: error("Could not open destination stream.")
                }

                val warnText = if (output.warnings.isNotEmpty()) " (${output.warnings.first()})" else ""
                val summary = if (bundleFilesWritten.size > 1) {
                    "Bundled ${bundleFilesWritten.size} files into ZIP: ${bundleFilesWritten.joinToString()}"
                } else null
                _exportState.update {
                    it.copy(
                        isExporting = false,
                        statusMessage = "Exported ${cur.selectedFormat.label} successfully.$warnText",
                        lastBundleSummary = summary
                    )
                }
            } catch (ce: CancellationException) {
                _exportState.update { it.copy(isExporting = false, statusMessage = "Export cancelled.") }
                throw ce
            } catch (t: Throwable) {
                _exportState.update { it.copy(isExporting = false, statusMessage = "Export failed: ${t.localizedMessage ?: "I/O error"}") }
                throw t
            }
        }
    }

    internal fun resolveExportFormatId(catalogId: String): FileFormatId? = when (catalogId) {
        "hstudio" -> FileFormatId.HSTUDIO
        "json" -> FileFormatId.JSON
        "glb", "gltf_anim" -> FileFormatId.GLB
        "gltf" -> FileFormatId.GLTF
        "vrm" -> FileFormatId.VRM
        "fbx", "fbx_anim" -> FileFormatId.FBX
        "bvh" -> FileFormatId.BVH
        "obj" -> FileFormatId.OBJ
        "stl" -> FileFormatId.STL
        "ply" -> FileFormatId.PLY
        "dae" -> FileFormatId.DAE
        "3ds" -> FileFormatId.FMT_3DS
        "usd" -> FileFormatId.USD
        "usda" -> FileFormatId.USDA
        "usdz" -> FileFormatId.USDZ
        "3mf" -> FileFormatId.FMT_3MF
        "amf" -> FileFormatId.AMF
        "x3d" -> FileFormatId.X3D
        "png", "img_seq" -> FileFormatId.PNG
        "jpg" -> FileFormatId.JPG
        "webp" -> FileFormatId.WEBP
        "bmp" -> FileFormatId.BMP
        "tiff" -> FileFormatId.TIFF
        "gif", "gif_anim" -> FileFormatId.GIF
        "svg" -> FileFormatId.SVG
        "ico" -> FileFormatId.ICO
        "exr" -> FileFormatId.EXR
        "hdr" -> FileFormatId.HDR
        "psd" -> FileFormatId.PSD
        else -> null
    }

    // Settings Mutations (S-15)
    fun updateSetting(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(transform, settings.value)
        }
    }

    fun resetAllSettings() {
        viewModelScope.launch {
            settingsRepository.resetAllSettings()
        }
    }

    override fun onCleared() {
        super.onCleared()
        trimUnregister()
    }
}
