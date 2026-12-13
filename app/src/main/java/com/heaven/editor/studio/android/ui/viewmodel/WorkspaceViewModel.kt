package com.heaven.editor.studio.android.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.heaven.editor.studio.android.MemoryTrimDispatcher
import com.heaven.editor.studio.android.data.local.Canvas2DCompositionRenderer
import com.heaven.editor.studio.android.data.local.HeavenStudioDatabase
import com.heaven.editor.studio.android.data.local.NameValidationResult
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.data.local.ProjectRepository
import com.heaven.editor.studio.android.data.local.SettingsRepository
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine2d.Canvas2DTransformOps
import com.heaven.editor.studio.android.engine3d.AdaptiveScalabilityConfig
import com.heaven.editor.studio.android.engine3d.BooleanEngine
import com.heaven.editor.studio.android.engine3d.CurveSplineEngine
import com.heaven.editor.studio.android.engine3d.DomainAssetGenerators
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.GeneratedAssembly
import com.heaven.editor.studio.android.engine3d.HierarchyTransformResolver
import com.heaven.editor.studio.android.engine3d.LodTier
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.MeshDiagnostics
import com.heaven.editor.studio.android.engine3d.MeshEditingEngine
import com.heaven.editor.studio.android.engine3d.MeshSelectionEngine
import com.heaven.editor.studio.android.engine3d.MeshSelectionSet
import com.heaven.editor.studio.android.engine3d.MeshTopologyEngine
import com.heaven.editor.studio.android.engine3d.ModifierEngine
import com.heaven.editor.studio.android.engine3d.NativeRendererBridge
import com.heaven.editor.studio.android.engine3d.OfflineReconstructionEngine
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.ProceduralGeometryEngine
import com.heaven.editor.studio.android.engine3d.RetopologyEngine
import com.heaven.editor.studio.android.engine3d.uv.*
import com.heaven.editor.studio.android.engine3d.SculptEngine
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.Vec3d
import com.heaven.editor.studio.android.engine3d.WorldRenderTelemetry
import com.heaven.editor.studio.android.engine3d.rigging.*
import com.heaven.editor.studio.android.engine3d.materials.*
import com.heaven.editor.studio.android.engine3d.textures.*
import com.heaven.editor.studio.android.engine3d.animation.*
import com.heaven.editor.studio.android.io.FileDetectionEngine
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.UniversalScene3D
import com.heaven.editor.studio.android.io.codecs3d.BvhCodec
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sqrt

data class PrecisionControllerState(
    val enabled: Boolean = false,
    val settingsExpanded: Boolean = false,
    val offsetX: Float = 24f,
    val offsetY: Float = 84f,
    val sizeScale: Float = 1.0f,
    val sensitivity: Float = 1.0f
)

enum class SelectedTool3D(val label: String) {
    EDIT("Edit Mode"),
    SCULPT("Sculpt"),
    SKELETON("Skeleton"),
    RIGGING("Rigging"),
    UV_EDIT("UV Edit"),
    TEXTURE_PAINT("3D Paint"),
    ANIMATE("Animate"),
    MOVE("Move"),
    ROTATE("Rotate"),
    SCALE("Scale"),
    STRETCH("Stretch"),
    TAPER("Taper"),
    UNIFORM_THICKNESS("Thickness"),
    EXTRUDE("Extrude"),
    INSET("Inset"),
    BEVEL("Bevel"),
    LOOP_CUT("Loop Cut"),
    KNIFE("Knife"),
    AXIS_CONSTRAINT("Axis")
}

fun Mode3D.toSelectedTool3D(): SelectedTool3D? = when (this) {
    Mode3D.OBJECT -> null
    Mode3D.EDIT -> SelectedTool3D.EDIT
    Mode3D.SCULPT -> SelectedTool3D.SCULPT
    Mode3D.SKELETON -> SelectedTool3D.SKELETON
    Mode3D.RIGGING -> SelectedTool3D.RIGGING
    Mode3D.UV_EDIT -> SelectedTool3D.UV_EDIT
    Mode3D.TEXTURE_PAINT -> SelectedTool3D.TEXTURE_PAINT
    Mode3D.ANIMATE -> SelectedTool3D.ANIMATE
}

fun BottomOp3D.toSelectedTool3D(): SelectedTool3D? = when (this) {
    BottomOp3D.MOVE -> SelectedTool3D.MOVE
    BottomOp3D.ROTATE -> SelectedTool3D.ROTATE
    BottomOp3D.SCALE -> SelectedTool3D.SCALE
    BottomOp3D.STRETCH -> SelectedTool3D.STRETCH
    BottomOp3D.TAPER -> SelectedTool3D.TAPER
    BottomOp3D.UNIFORM_THICKNESS -> SelectedTool3D.UNIFORM_THICKNESS
    BottomOp3D.EXTRUDE -> SelectedTool3D.EXTRUDE
    BottomOp3D.INSET -> SelectedTool3D.INSET
    BottomOp3D.BEVEL -> SelectedTool3D.BEVEL
    BottomOp3D.LOOP_CUT -> SelectedTool3D.LOOP_CUT
    BottomOp3D.KNIFE -> SelectedTool3D.KNIFE
    BottomOp3D.AXIS_CONSTRAINT -> SelectedTool3D.AXIS_CONSTRAINT
    else -> null
}

data class HeaderActiveFeature(
    val id: String,
    val label: String,
    val checked: Boolean
)

data class WorkspaceShellState(
    val project: ProjectDocument? = null,
    val saveState: SaveState = SaveState.NEW,
    val saveErrorMessage: String? = null,
    val lastSavedTimestamp: Long? = null,
    val leftPanelOpen: Boolean = true,
    val rightPanelOpen: Boolean = true,
    val bottomPanelOpen: Boolean = false,
    val viewportFocusMode: Boolean = false,
    val contextualToolbarVisible: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val statusHint: String = ""
)

data class Workspace2DUiState(
    val activeTool: Tool2D = Tool2D.BRUSH,
    val toolActive2D: Boolean = true,
    val toolSettings: ToolSettings2D = ToolSettings2D(),
    val zoom: Float = 1.0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val selectedElementId: String? = null,
    val selectedElementIds: Set<String> = emptySet(),
    val selectionRect: Rect2D? = null,
    val lassoPolygon: List<Point2D> = emptyList(),
    val cropRect: Rect2D? = null,
    val eyedropperSampledArgb: Long? = null,
    val activeBezierNodeHit: Canvas2DTransformOps.BezierNodeHit? = null,
    val precisionMode: Boolean = false,
    val precisionController: PrecisionControllerState = PrecisionControllerState(),
    val precisionCursorX: Float? = null,
    val precisionCursorY: Float? = null,
    val isPlaying: Boolean = false,
    val aiCreateActive: Boolean = false,
    val activeLeftTab: Int = 0, // 0=Tools, 1=Layers, 2=Shapes, 3=Swatches
    val activeRightTab: Int = 0 // 0=Tool Props, 1=Color, 2=Layer/Transform
)

data class Workspace3DUiState(
    val activeSidePanel: SidePanel3D = SidePanel3D.NONE,
    val organizePanelOpen: Boolean = false,
    val leftNavStack: List<LeftPanelPage3D> = listOf(LeftPanelPage3D.MAIN_MENU),
    val rightNavStack: List<RightPanelPage3D> = listOf(RightPanelPage3D.MAIN_MENU),
    val pendingPrimitive: PrimitiveType = PrimitiveType.CUBE,
    val activeBottomOp: BottomOp3D = BottomOp3D.SELECT,
    val axisConstraint: AxisConstraint3D = AxisConstraint3D.Y,
    val symmetricalScale: Boolean = false,
    val mode: Mode3D = Mode3D.OBJECT,
    val transformTool: TransformTool3D = TransformTool3D.SELECT,
    val selectedObjectIds: Set<String> = emptySet(),
    val primarySelectedObjectId: String? = null,
    val editSelectionMode: EditSelectionMode = EditSelectionMode.VERTEX,
    val selectedEditIndex: Int = 0,
    val activeEditTool: EditTool3D? = null,
    val mirrorX: Boolean = false,
    val mirrorY: Boolean = false,
    val mirrorZ: Boolean = false,
    val proportionalEditing: Boolean = false,
    val proportionalRadius: Float = 1.0f,
    val selectionMagnifier: Boolean = false,
    val activeSculptBrush: SculptBrushType = SculptBrushType.DRAW,
    val sculptBrushSize: Float = 0.45f,
    val sculptBrushStrength: Float = 0.5f,
    val sculptSymmetryX: Boolean = true,
    val isPlaying: Boolean = false,
    val activeLeftTab: Int = 0,
    val activeRightTab: Int = 0,
    val objectMoveMode: Boolean = false,
    val transformOrientation: TransformOrientation = TransformOrientation.GLOBAL,
    val boxSelectMode: Boolean = false,
    val selectedVertices: Set<Int> = emptySet(),
    val selectedEdges: Set<Long> = emptySet(),
    val selectedFaces: Set<Int> = emptySet(),
    val editAmount: Float = 0.25f,
    val editSegments: Int = 2,
    val bevelProfile: Float = 0.5f,
    val sculptFalloff: SculptFalloffType = SculptFalloffType.SMOOTH,
    val sculptSymmetryY: Boolean = false,
    val sculptSymmetryZ: Boolean = false,
    val sculptDyntopo: Boolean = false,
    val sculptDyntopoDetail: Float = 0.14f,
    val sculptVoxelResolution: Int = 16,
    val sculptMultiresLevel: Int = 0,
    val isolatedObjectIds: Set<String> = emptySet(),
    val selectedCurvePointIdx: Int = 0,
    // Phase 3: Skeleton & Rigging Studio state
    val activeRigWorkflow: RigWorkflowMode = RigWorkflowMode.AUTOMATIC,
    val skeletonSubMode: String = "EDIT",
    val weightPaintMode: Boolean = false,
    val weightPaintTool: WeightPaintTool = WeightPaintTool.ADD,
    val weightPaintValue: Float = 0.75f,
    val weightPaintRadius: Float = 0.22f,
    val weightHeatmapEnabled: Boolean = false,
    val showBoneOverlay: Boolean = true,
    val savedSkeletonTemplates: List<SkeletonTemplate> = SkeletonTemplateCatalog.builtInTemplates,
    val lastRigAnalysisReport: SkeletonGenerationReport? = null,
    val lastRigValidationReport: RigValidationReport? = null,
    val lastActivePreset: PoseTestPreset = PoseTestPreset.REST_POSE,
    val rigPoseRevision: Long = 0L,
    val tapToPlaceBoneMode: Boolean = false,
    val pendingSkeletonPreviewArmId: String? = null,
    val pendingSkeletonPreviousArm: SceneObject3D? = null,
    val rigJobActive: Boolean = false,
    val rigJobMessage: String = "",
    val rigJobProgress: Float = 0f,
    // Phase 4: Professional UV Mapping, Unwrapping & Editing Engine State
    val uvWorkflowMode: UvWorkflowMode = UvWorkflowMode.AUTOMATIC,
    val uvEditorLayoutMode: UvEditorLayoutMode = UvEditorLayoutMode.SPLIT,
    val uvSelection: UvSelectionState = UvSelectionState(),
    val uvTransformTool: UvTransformTool = UvTransformTool.SELECT,
    val uvOverlayMode: UvOverlayMode = UvOverlayMode.CHECKER,
    val uvSnapToGrid: Boolean = false,
    val uvGridSubdivisions: Int = 16,
    val uvSnapToPixels: Boolean = false,
    val uvSymmetryEnabled: Boolean = false,
    val uvSymmetryAxis: UvSymmetryAxis = UvSymmetryAxis.X,
    val uvUnwrapMethod: UvUnwrapMethod = UvUnwrapMethod.SMART_UV_PROJECT,
    val smartUvSettings: SmartUvSettings = SmartUvSettings(),
    val uvProjectionSettings: UvProjectionSettings = UvProjectionSettings(),
    val uvPackingSettings: UvPackingSettings = UvPackingSettings(),
    val showSeamsIn3D: Boolean = true,
    val uvPreviewBeforeApply: Boolean = false,
    val lastUvValidationReport: UvValidationReport? = null,
    val pendingUvPreview: UvPreviewSnapshot? = null,
    val uvJobActive: Boolean = false,
    val uvJobMessage: String = "",
    val uvJobProgress: Float = 0f,
    val uvRevision: Long = 0L,
    // Phase 5: Professional Material, PBR Shading, Shader Nodes, Texture Painting & Baking State
    val paintSettings: TexturePaintSettings = TexturePaintSettings(),
    val bakeSettings: TextureBakeSettings = TextureBakeSettings(),
    val selectedNodeIds: Set<String> = emptySet(),
    val activeNodeGraphMaterialId: String? = null,
    val selectedTextureId: String? = null,
    val nodeEditorOpen: Boolean = false,
    val texture2DEditorOpen: Boolean = false,
    val savedMaterialLibrary: List<MaterialLibraryTemplate> = emptyList(),
    val bakeJobActive: Boolean = false,
    val bakeJobProgress: Float = 0f,
    val bakeJobMessage: String = "",
    val lastBakeReport: String = "",
    val lastPaintHitInfo: String = "",
    val materialRevision: Long = 0L,
    val paintStrokeCanUndo: Boolean = false,
    val paintStrokeCanRedo: Boolean = false,
    // Phase 6: Professional 3D Animation Engine State
    val animDockExpanded: Boolean = false,
    val animGraphExpanded: Boolean = false,
    val animSubTab: AnimWorkspaceSubTab = AnimWorkspaceSubTab.TIMELINE,
    val animRightSubTab: AnimWorkspaceSubTab = AnimWorkspaceSubTab.CLIPS,
    val subFrame: Float = 1f,
    val selectedKeyframeIds: Set<String> = emptySet(),
    val selectedTrackId: String? = null,
    val selectedChannelId: String? = null,
    val selectedLayerId: String = "layer_base",
    val selectedVisemeId: VisemeId = VisemeId.AA,
    val graphZoomX: Float = 1f,
    val graphZoomY: Float = 1f,
    val graphPanX: Float = 0f,
    val graphPanY: Float = 0f,
    val pendingBakePreview: BakePreviewSummary? = null,
    val pendingBakeOp: BakeOperationType? = null,
    val lastRetargetReport: RetargetingReport? = null,
    val lastImportedBvhScene: UniversalScene3D? = null,
    val lastAnimationEvents: List<AnimationEvent> = emptyList(),
    val stateMachineElapsedSec: Float = 0f,
    val stateMachineStatusText: String = "",
    val stateMachineBlendProgress: Float = 0f,
    val motionArcPoints: List<MotionArcPoint> = emptyList(),
    val activeFacialCapabilities: FacialRigCapabilities? = null,
    val lastSelectedTool3D: SelectedTool3D? = null,
    val precisionController: PrecisionControllerState = PrecisionControllerState()
) {
    val currentLeftPage: LeftPanelPage3D get() = leftNavStack.lastOrNull() ?: LeftPanelPage3D.MAIN_MENU
    val currentRightPage: RightPanelPage3D get() = rightNavStack.lastOrNull() ?: RightPanelPage3D.MAIN_MENU

    val isHeaderToolActive: Boolean
        get() = when (lastSelectedTool3D) {
            null -> false
            SelectedTool3D.EDIT -> mode == Mode3D.EDIT
            SelectedTool3D.SCULPT -> mode == Mode3D.SCULPT
            SelectedTool3D.SKELETON -> mode == Mode3D.SKELETON
            SelectedTool3D.RIGGING -> mode == Mode3D.RIGGING
            SelectedTool3D.UV_EDIT -> mode == Mode3D.UV_EDIT
            SelectedTool3D.TEXTURE_PAINT -> mode == Mode3D.TEXTURE_PAINT
            SelectedTool3D.ANIMATE -> mode == Mode3D.ANIMATE
            SelectedTool3D.MOVE -> objectMoveMode || activeBottomOp == BottomOp3D.MOVE
            SelectedTool3D.ROTATE -> activeBottomOp == BottomOp3D.ROTATE
            SelectedTool3D.SCALE -> activeBottomOp == BottomOp3D.SCALE
            SelectedTool3D.STRETCH -> activeBottomOp == BottomOp3D.STRETCH
            SelectedTool3D.TAPER -> activeBottomOp == BottomOp3D.TAPER
            SelectedTool3D.UNIFORM_THICKNESS -> activeBottomOp == BottomOp3D.UNIFORM_THICKNESS
            SelectedTool3D.EXTRUDE -> activeBottomOp == BottomOp3D.EXTRUDE
            SelectedTool3D.INSET -> activeBottomOp == BottomOp3D.INSET
            SelectedTool3D.BEVEL -> activeBottomOp == BottomOp3D.BEVEL
            SelectedTool3D.LOOP_CUT -> activeBottomOp == BottomOp3D.LOOP_CUT
            SelectedTool3D.KNIFE -> activeBottomOp == BottomOp3D.KNIFE
            SelectedTool3D.AXIS_CONSTRAINT -> activeBottomOp == BottomOp3D.AXIS_CONSTRAINT
        }
}

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ProjectRepository(
        HeavenStudioDatabase.getInstance(application).projectDao(),
        storageDir = application.filesDir,
        folderStorageManager = com.heaven.editor.studio.android.data.local.ProjectFolderStorageRegistry.getInstance(application)
    )
    internal val settingsRepo = SettingsRepository(application)
    private val trimUnregister = MemoryTrimDispatcher.register { aggressive ->
        onMemoryTrim(aggressive)
    }
    val deviceCapabilities: DeviceCapabilities
        get() = DeviceCapabilities.getCachedOrFallback()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { DeviceCapabilities.detect(getApplication()) }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                settingsRepo.userSkeletonTemplatesFlow.collect { custom ->
                    _ui3D.update { st ->
                        st.copy(savedSkeletonTemplates = SkeletonTemplateCatalog.builtInTemplates + custom)
                    }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                settingsRepo.userMaterialTemplatesFlow.collect { matTemplates ->
                    _ui3D.update { st ->
                        st.copy(savedMaterialLibrary = matTemplates)
                    }
                }
            }
        }
    }

    internal val _shell = MutableStateFlow(WorkspaceShellState())
    val shell: StateFlow<WorkspaceShellState> = _shell.asStateFlow()

    private val _ui2D = MutableStateFlow(Workspace2DUiState())
    val ui2D: StateFlow<Workspace2DUiState> = _ui2D.asStateFlow()

    internal val _ui3D = MutableStateFlow(Workspace3DUiState())
    val ui3D: StateFlow<Workspace3DUiState> = _ui3D.asStateFlow()

    internal val _videoUi = MutableStateFlow(VideoWorkspaceUiState())
    val videoUi: StateFlow<VideoWorkspaceUiState> = _videoUi.asStateFlow()

    internal val _renderTick = MutableStateFlow(0L)
    val renderTick: StateFlow<Long> = _renderTick.asStateFlow()

    private val _manualRebaseNonce = MutableStateFlow(0L)
    val manualRebaseNonce: StateFlow<Long> = _manualRebaseNonce.asStateFlow()

    internal val _worldTelemetry = MutableStateFlow(WorldRenderTelemetry())
    val worldTelemetry: StateFlow<WorldRenderTelemetry> = _worldTelemetry.asStateFlow()

    private val _isInteracting3D = MutableStateFlow(false)
    val isInteracting3D: StateFlow<Boolean> = _isInteracting3D.asStateFlow()

    internal val _liveCamera3D = MutableStateFlow(Camera3DState())
    val liveCamera3D: StateFlow<Camera3DState> = _liveCamera3D.asStateFlow()

    private val _aiCreate = MutableStateFlow(AiCreateUiState())
    val aiCreate: StateFlow<AiCreateUiState> = _aiCreate.asStateFlow()

    private val undoStack = ArrayDeque<ProjectDocument>()
    private val redoStack = ArrayDeque<ProjectDocument>()
    internal val paintUndoStack = TexturePaintUndoStack()
    internal var lastPaintPointerX: Float? = null
    internal var lastPaintPointerY: Float? = null

    private var autosaveJob: Job? = null
    private var activeSaveJob: Job? = null
    private val pendingSaveCallbacks = mutableListOf<() -> Unit>()
    private var playbackJob: Job? = null
    internal var videoPlaybackJob: Job? = null
    private var recoveryJob: Job? = null
    private var interactionResetJob: Job? = null
    private var aiCreateJob: Job? = null
    private var openProjectJob: Job? = null
    private var rigBackgroundJob: Job? = null
    private var uvBackgroundJob: Job? = null
    internal var bakeBackgroundJob: Job? = null
    private var geomBackgroundJob: Job? = null
    private var continuousUndoArmed = false
    @Volatile private var projectMutationGeneration: Long = 0L

    fun updateWorldTelemetry(telemetry: WorldRenderTelemetry) {
        if (_worldTelemetry.value != telemetry) {
            _worldTelemetry.value = telemetry
        }
    }

    fun setInteracting3D(active: Boolean) {
        interactionResetJob?.cancel()
        if (active) {
            if (!_isInteracting3D.value) {
                _isInteracting3D.value = true
            }
        } else {
            interactionResetJob = viewModelScope.launch {
                delay(150L)
                _isInteracting3D.value = false
                continuousUndoArmed = false
                commitLiveCameraToProject()
            }
        }
    }

    fun notifyInteraction3D(timeoutMs: Long = 160L) {
        interactionResetJob?.cancel()
        if (!_isInteracting3D.value) {
            _isInteracting3D.value = true
        }
        interactionResetJob = viewModelScope.launch {
            delay(timeoutMs)
            _isInteracting3D.value = false
            continuousUndoArmed = false
            commitLiveCameraToProject()
        }
    }

    fun finishInteractiveEdit3D() {
        continuousUndoArmed = false
        setInteracting3D(false)
        scheduleRecoverySnapshot()
    }

    fun commitLiveCameraToProject() {
        val cur = _shell.value.project ?: return
        if (!cur.metadata.type.is3D) return
        val liveCam = _liveCamera3D.value
        if (cur.state3D.camera == liveCam) return
        projectMutationGeneration++
        _shell.update { state ->
            val p = state.project ?: return@update state
            if (!p.metadata.type.is3D || p.state3D.camera == liveCam) state
            else state.copy(project = p.copy(state3D = p.state3D.copy(camera = liveCam)))
        }
    }

    private fun scheduleRecoverySnapshot() {
        val doc = _shell.value.project ?: return
        val synced = if (doc.metadata.type.is3D && doc.state3D.camera != _liveCamera3D.value) {
            doc.copy(state3D = doc.state3D.copy(camera = _liveCamera3D.value))
        } else doc
        recoveryJob?.cancel()
        recoveryJob = viewModelScope.launch {
            delay(1500L)
            runCatching { repo.saveRecoverySnapshot(synced) }
        }
    }

    fun requestManualOriginRebase() {
        _manualRebaseNonce.value++
        _shell.update { it.copy(statusHint = "World Origin rebased to camera target") }
        _renderTick.value++
    }

    fun adaptiveConfigFor(
        settings: AppSettings,
        scene: Workspace3DDocument,
        isInteracting: Boolean = _isInteracting3D.value
    ): AdaptiveScalabilityConfig =
        AdaptiveScalabilityConfig.fromDevice(
            capabilities = deviceCapabilities,
            selectedQuality = settings.viewportQuality,
            customRenderDistanceMeters = scene.largeWorld.customRenderDistanceMeters,
            isInteracting = isInteracting
        )

    fun openProjectDocument(doc: ProjectDocument, settings: AppSettings, isNarrowLandscape: Boolean) {
        openProjectJob?.cancel()
        val openSpan = PerformanceDiagnostics.startSpan("Workspace.OpenInMemory")
        applyOpenedDocument(doc, settings, isNarrowLandscape)
        val elapsed = PerformanceDiagnostics.endSpan(openSpan)
        if (doc.metadata.type.is3D) {
            PerformanceDiagnostics.record3DOpenDuration(elapsed)
        } else {
            PerformanceDiagnostics.record2DOpenDuration(elapsed)
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repo.markOpened(doc.metadata.id) }
        }
        if (doc.metadata.type.is3D) {
            viewModelScope.launch(Dispatchers.Default) {
                val objs = doc.state3D.objects
                val preloadCount = minOf(objs.size, 12)
                val segCap = settings.viewportQuality.maxSegments
                for (i in 0 until preloadCount) {
                    PrimitiveMeshGenerator.generateForObject(objs[i], segCap, LodTier.LOD0_HIGH)
                }
                NativeRendererBridge.prewarmAsync()
            }
        }
    }

    fun openProject(projectId: String, settings: AppSettings, isNarrowLandscape: Boolean) {
        openProjectJob?.cancel()
        openProjectJob = viewModelScope.launch {
            val openSpan = PerformanceDiagnostics.startSpan("Workspace.OpenProject")
            val doc = repo.getProjectById(projectId) ?: return@launch
            if (doc.metadata.type.is3D) {
                withContext(Dispatchers.Default) {
                    val objs = doc.state3D.objects
                    val preloadCount = minOf(objs.size, 12)
                    val segCap = settings.viewportQuality.maxSegments
                    for (i in 0 until preloadCount) {
                        PrimitiveMeshGenerator.generateForObject(objs[i], segCap, LodTier.LOD0_HIGH)
                    }
                    NativeRendererBridge.prewarmAsync()
                }
            }
            applyOpenedDocument(doc, settings, isNarrowLandscape)
            val elapsed = PerformanceDiagnostics.endSpan(openSpan)
            if (doc.metadata.type.is3D) {
                PerformanceDiagnostics.record3DOpenDuration(elapsed)
            } else {
                PerformanceDiagnostics.record2DOpenDuration(elapsed)
            }
            launch(Dispatchers.IO) {
                runCatching { repo.markOpened(projectId) }
            }
        }
    }

    private fun applyOpenedDocument(doc: ProjectDocument, settings: AppSettings, isNarrowLandscape: Boolean) {
        projectMutationGeneration++
        undoStack.clear()
        redoStack.clear()
        continuousUndoArmed = false
        _isInteracting3D.value = false

        val panelsDefault = when (settings.defaultPanelBehavior) {
            PanelStartupBehavior.AUTO -> !isNarrowLandscape
            PanelStartupBehavior.EXPANDED -> true
            PanelStartupBehavior.COLLAPSED -> false
        }

        _shell.value = WorkspaceShellState(
            project = doc,
            saveState = if (doc.metadata.hasRecoverySnapshot) SaveState.RECOVERED else SaveState.SAVED,
            lastSavedTimestamp = doc.metadata.modifiedAt,
            leftPanelOpen = panelsDefault,
            rightPanelOpen = panelsDefault,
            bottomPanelOpen = doc.metadata.type.isAnimated,
            viewportFocusMode = false,
            contextualToolbarVisible = true
        )

        aiCreateJob?.cancel()
        _aiCreate.value = AiCreateUiState()
        _ui2D.value = Workspace2DUiState(
            precisionMode = settings.defaultPrecisionMode,
            toolActive2D = true,
            precisionController = PrecisionControllerState(),
            precisionCursorX = doc.canvas2D.widthPx * 0.5f,
            precisionCursorY = doc.canvas2D.heightPx * 0.5f
        )
        _liveCamera3D.value = doc.state3D.camera

        // 3D workspace: Both side panels closed by default for maximum central viewport space
        val initialArmature = doc.state3D.objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }
        paintUndoStack.clear()
        bakeBackgroundJob?.cancel()
        lastPaintPointerX = null
        lastPaintPointerY = null
        val savedLib = _ui3D.value.savedMaterialLibrary
        val initialMode = if (doc.metadata.type == ProjectType.ANIMATION_3D) Mode3D.ANIMATE else Mode3D.OBJECT
        val firstObjId = doc.state3D.objects.firstOrNull()?.id
        _ui3D.value = Workspace3DUiState(
            activeSidePanel = SidePanel3D.NONE,
            organizePanelOpen = false,
            leftNavStack = listOf(LeftPanelPage3D.MAIN_MENU),
            rightNavStack = listOf(RightPanelPage3D.MAIN_MENU),
            activeBottomOp = BottomOp3D.SELECT,
            mode = initialMode,
            lastSelectedTool3D = initialMode.toSelectedTool3D(),
            precisionController = PrecisionControllerState(),
            selectedObjectIds = firstObjId?.let { setOf(it) } ?: emptySet(),
            primarySelectedObjectId = firstObjId,
            selectionMagnifier = settings.defaultPrecisionMode,
            lastRigAnalysisReport = initialArmature?.armatureData?.generationReport,
            savedMaterialLibrary = savedLib,
            selectedTextureId = doc.state3D.textures.firstOrNull()?.id,
            animDockExpanded = doc.metadata.type == ProjectType.ANIMATION_3D,
            activeFacialCapabilities = FacialAndLipSyncEngine.inspectFacialRigCapabilities(
                doc.state3D.objects,
                doc.state3D.objects.firstOrNull()?.id
            )
        )
        RigRenderPoseRegistry.syncScene(
            objects = doc.state3D.objects,
            showWeightHeatmap = false,
            activeWeightBoneId = initialArmature?.armatureData?.activeBoneId
        )

        videoPlaybackJob?.cancel()
        val firstVideoClip = doc.videoState.allClips().firstOrNull()
        _videoUi.value = VideoWorkspaceUiState(
            selectedTrackId = firstVideoClip?.trackId ?: doc.videoState.tracks.firstOrNull()?.id,
            selectedClipId = firstVideoClip?.id,
            isPlaying = false,
            leftPanelOpen = false,
            rightPanelOpen = false
        )

        startAutosaveLoop(settings)
    }

    private fun startAutosaveLoop(settings: AppSettings) {
        autosaveJob?.cancel()
        if (!settings.autosaveEnabled) return
        autosaveJob = viewModelScope.launch {
            val intervalMs = (settings.autosaveIntervalSec.coerceAtLeast(15) * 1000L)
            while (isActive) {
                delay(intervalMs)
                val current = _shell.value
                if (current.saveState == SaveState.MODIFIED && current.project != null) {
                    saveNow(isAutosave = true)
                }
            }
        }
    }

    fun closeProjectSession() {
        openProjectJob?.cancel()
        autosaveJob?.cancel()
        activeSaveJob?.cancel()
        activeSaveJob = null
        playbackJob?.cancel()
        videoPlaybackJob?.cancel()
        recoveryJob?.cancel()
        interactionResetJob?.cancel()
        aiCreateJob?.cancel()
        geomBackgroundJob?.cancel()
        rigBackgroundJob?.cancel()
        uvBackgroundJob?.cancel()
        bakeBackgroundJob?.cancel()
        pendingSaveCallbacks.clear()
        undoStack.clear()
        redoStack.clear()
        continuousUndoArmed = false
        _isInteracting3D.value = false
        _aiCreate.value = AiCreateUiState()
        _videoUi.value = VideoWorkspaceUiState()
        _shell.value = WorkspaceShellState()
    }

    private fun undoHistoryCap(doc: ProjectDocument): Int {
        var bytesEstimate = 0L
        val frames = doc.state2D.frames
        for (i in frames.indices) {
            val layers = frames[i].layers
            for (j in layers.indices) {
                val l = layers[j]
                bytesEstimate += (l.strokes.size * 512L) + (l.shapes.size * 128L) + 1024L
            }
        }
        val objects = doc.state3D.objects
        for (i in objects.indices) {
            val o = objects[i]
            bytesEstimate += (o.customMesh?.vertexCount ?: 0) * 48L
            for (s in o.joinedSourceSnapshots) bytesEstimate += s.length
        }
        return when {
            bytesEstimate > 1_500_000L -> 8
            deviceCapabilities.tier == DevicePerformanceTier.LOW || deviceCapabilities.isLowRamDevice -> 15
            deviceCapabilities.tier == DevicePerformanceTier.MID -> 25
            else -> 35
        }
    }

    private fun onMemoryTrim(aggressive: Boolean) {
        repo.trimMemory(aggressive)
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (aggressive) {
                redoStack.clear()
                while (undoStack.size > 4) undoStack.removeFirst()
            } else {
                while (redoStack.size > 5) redoStack.removeFirst()
                while (undoStack.size > 10) undoStack.removeFirst()
            }
            _shell.update {
                it.copy(
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
        }
    }

    internal fun mutateProject(
        recordUndo: Boolean = true,
        isContinuous: Boolean = false,
        statusMsg: String = "",
        mutator: (ProjectDocument) -> ProjectDocument
    ) {
        val baseCur = _shell.value.project ?: return
        val cur = if (baseCur.metadata.type.is3D && baseCur.state3D.camera != _liveCamera3D.value) {
            baseCur.copy(state3D = baseCur.state3D.copy(camera = _liveCamera3D.value))
        } else {
            baseCur
        }
        if (recordUndo) {
            if (!isContinuous || !continuousUndoArmed) {
                val cap = undoHistoryCap(cur)
                undoStack.addLast(cur)
                while (undoStack.size > cap) undoStack.removeFirst()
                redoStack.clear()
                if (isContinuous) {
                    continuousUndoArmed = true
                }
            }
        }
        val next = mutator(cur)
        projectMutationGeneration++
        if (next.metadata.type.is3D && next.state3D.camera != _liveCamera3D.value) {
            _liveCamera3D.value = next.state3D.camera
        }
        if (next.metadata.type.is3D) {
            val activeArm = resolveTargetArmatureFromList(next.state3D.objects)
            RigRenderPoseRegistry.syncScene(
                objects = next.state3D.objects,
                showWeightHeatmap = _ui3D.value.weightHeatmapEnabled,
                activeWeightBoneId = activeArm?.armatureData?.activeBoneId
            )
        }
        _shell.update {
            it.copy(
                project = next,
                saveState = SaveState.MODIFIED,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusHint = statusMsg
            )
        }
        _renderTick.value++

        // Skip disk recovery scheduling mid-drag/slider; finishInteractiveEdit3D/2D triggers it once on release
        if (!isContinuous) {
            recoveryJob?.cancel()
            recoveryJob = viewModelScope.launch {
                delay(1500L)
                runCatching { repo.saveRecoverySnapshot(next) }
            }
        }
    }

    fun undo() {
        val cur = _shell.value.project ?: return
        val prev = undoStack.removeLastOrNull() ?: return
        projectMutationGeneration++
        continuousUndoArmed = false
        val cap = undoHistoryCap(cur)
        redoStack.addLast(cur)
        while (redoStack.size > cap) redoStack.removeFirst()
        if (prev.metadata.type.is3D) {
            _liveCamera3D.value = prev.state3D.camera
            val activeArm = resolveTargetArmatureFromList(prev.state3D.objects)
            RigRenderPoseRegistry.syncScene(
                objects = prev.state3D.objects,
                showWeightHeatmap = _ui3D.value.weightHeatmapEnabled,
                activeWeightBoneId = activeArm?.armatureData?.activeBoneId
            )
        }
        _shell.update {
            it.copy(
                project = prev,
                saveState = SaveState.MODIFIED,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusHint = "Undid action"
            )
        }
        if (prev.metadata.type == ProjectType.VIDEO_EDITOR) {
            reconcileVideoSelectionAfterHistory(prev)
        }
        _renderTick.value++
    }

    fun redo() {
        val cur = _shell.value.project ?: return
        val next = redoStack.removeLastOrNull() ?: return
        projectMutationGeneration++
        continuousUndoArmed = false
        val cap = undoHistoryCap(cur)
        undoStack.addLast(cur)
        while (undoStack.size > cap) undoStack.removeFirst()
        if (next.metadata.type.is3D) {
            _liveCamera3D.value = next.state3D.camera
            val activeArm = resolveTargetArmatureFromList(next.state3D.objects)
            RigRenderPoseRegistry.syncScene(
                objects = next.state3D.objects,
                showWeightHeatmap = _ui3D.value.weightHeatmapEnabled,
                activeWeightBoneId = activeArm?.armatureData?.activeBoneId
            )
        }
        _shell.update {
            it.copy(
                project = next,
                saveState = SaveState.MODIFIED,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusHint = "Redid action"
            )
        }
        if (next.metadata.type == ProjectType.VIDEO_EDITOR) {
            reconcileVideoSelectionAfterHistory(next)
        }
        _renderTick.value++
    }

    fun saveNow(isAutosave: Boolean = false, onSaved: (() -> Unit)? = null) {
        commitLiveCameraToProject()
        val doc = _shell.value.project
        if (doc == null) {
            onSaved?.invoke()
            return
        }
        if (onSaved != null) {
            pendingSaveCallbacks.add(onSaved)
        }
        if (activeSaveJob?.isActive == true || _shell.value.saveState == SaveState.SAVING) {
            return
        }
        val savedGen = projectMutationGeneration
        recoveryJob?.cancel()
        activeSaveJob = viewModelScope.launch {
            _shell.update { it.copy(saveState = SaveState.SAVING, saveErrorMessage = null) }
            var shouldFollowUpSave = false
            try {
                val savedDoc = repo.saveProject(doc)
                val latestProject = _shell.value.project
                if (latestProject == null) {
                    pendingSaveCallbacks.clear()
                } else if (projectMutationGeneration == savedGen) {
                    _shell.update {
                        it.copy(
                            project = savedDoc,
                            saveState = SaveState.SAVED,
                            lastSavedTimestamp = savedDoc.metadata.modifiedAt,
                            saveErrorMessage = null,
                            statusHint = if (isAutosave) "Autosaved locally" else "Saved locally"
                        )
                    }
                    val callbacks = pendingSaveCallbacks.toList()
                    pendingSaveCallbacks.clear()
                    callbacks.forEach { it.invoke() }
                } else {
                    _shell.update { state ->
                        val curProj = state.project ?: return@update state
                        state.copy(
                            project = curProj.copy(
                                metadata = curProj.metadata.copy(
                                    modifiedAt = savedDoc.metadata.modifiedAt,
                                    hasRecoverySnapshot = false
                                )
                            ),
                            saveState = SaveState.MODIFIED,
                            lastSavedTimestamp = savedDoc.metadata.modifiedAt,
                            saveErrorMessage = null
                        )
                    }
                    shouldFollowUpSave = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                pendingSaveCallbacks.clear()
                _shell.update {
                    it.copy(
                        saveState = SaveState.SAVE_FAILED,
                        saveErrorMessage = err.localizedMessage ?: "Failed to save project locally."
                    )
                }
            } finally {
                if (activeSaveJob === coroutineContext[Job]) {
                    activeSaveJob = null
                }
            }
            if (shouldFollowUpSave) {
                saveNow(isAutosave = isAutosave)
            }
        }
    }

    fun discardRecoverySnapshotForCurrentProject() {
        recoveryJob?.cancel()
        val id = _shell.value.project?.metadata?.id ?: return
        viewModelScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching { repo.discardRecoverySnapshot(id) }
        }
    }

    fun saveAsCopy(newName: String, onResult: (String?) -> Unit) {
        commitLiveCameraToProject()
        val doc = _shell.value.project ?: return
        viewModelScope.launch {
            when (val v = repo.validateName(newName)) {
                is NameValidationResult.Invalid -> onResult(v.reason)
                is NameValidationResult.Conflict -> onResult("Name exists. Try '${v.suggestedAlternative}'.")
                NameValidationResult.Valid -> {
                    val savedFirst = repo.saveProject(doc)
                    repo.duplicateProject(savedFirst.metadata.id, newName)
                    onResult(null)
                }
            }
        }
    }

    fun renameCurrentProject(newName: String, onResult: (String?) -> Unit) {
        val doc = _shell.value.project ?: return
        viewModelScope.launch {
            when (val v = repo.validateName(newName, excludeProjectId = doc.metadata.id)) {
                is NameValidationResult.Invalid -> onResult(v.reason)
                is NameValidationResult.Conflict -> onResult("Name exists. Try '${v.suggestedAlternative}'.")
                NameValidationResult.Valid -> {
                    mutateProject(recordUndo = true, statusMsg = "Renamed project") {
                        it.copy(metadata = it.metadata.copy(name = newName.trim()))
                    }
                    onResult(null)
                }
            }
        }
    }

    // Shell panel toggles (2D workspace)
    fun toggleLeftPanel() { _shell.update { it.copy(leftPanelOpen = !it.leftPanelOpen, viewportFocusMode = false) } }
    fun toggleRightPanel() {
        _shell.update { it.copy(rightPanelOpen = !it.rightPanelOpen, viewportFocusMode = false) }
        if (!_shell.value.rightPanelOpen) {
            _ui2D.update { it.copy(aiCreateActive = false) }
        }
    }
    fun toggleBottomPanel() { _shell.update { it.copy(bottomPanelOpen = !it.bottomPanelOpen, viewportFocusMode = false) } }
    fun toggleViewportFocus() {
        _shell.update {
            val nextFocus = !it.viewportFocusMode
            it.copy(
                viewportFocusMode = nextFocus,
                leftPanelOpen = if (nextFocus) false else true,
                rightPanelOpen = if (nextFocus) false else true,
                bottomPanelOpen = if (nextFocus) false else (it.project?.metadata?.type?.isAnimated == true)
            )
        }
    }
    fun setContextualToolbarVisible(visible: Boolean) { _shell.update { it.copy(contextualToolbarVisible = visible) } }

    // ======================== 2D WORKSPACE ACTIONS ========================

    fun select2DTool(tool: Tool2D) {
        val doc = _shell.value.project
        _ui2D.update { cur ->
            val nextCrop = if (tool == Tool2D.CROP) {
                if (cur.cropRect != null) cur.cropRect
                else if (doc != null) {
                    val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f)
                    val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
                    Rect2D(cw * 0.08f, ch * 0.08f, (cw * 0.84f).coerceAtLeast(16f), (ch * 0.84f).coerceAtLeast(16f))
                } else null
            } else null
            cur.copy(
                activeTool = tool,
                toolActive2D = true,
                cropRect = nextCrop,
                activeBezierNodeHit = if (tool == Tool2D.NODE_SELECT || tool == Tool2D.PATH_EDIT) cur.activeBezierNodeHit else null
            )
        }
        _shell.update { it.copy(contextualToolbarVisible = true, statusHint = "Tool: ${tool.label}") }
    }

    fun update2DToolSettings(transform: (ToolSettings2D) -> ToolSettings2D) {
        _ui2D.update { it.copy(toolSettings = transform(it.toolSettings)) }
    }

    fun set2DLeftTab(tab: Int) { _ui2D.update { it.copy(activeLeftTab = tab) } }
    fun set2DRightTab(tab: Int) { _ui2D.update { it.copy(activeRightTab = tab, aiCreateActive = false) } }
    fun toggleAiCreate2D() {
        val currentlyActive = _ui2D.value.aiCreateActive && _shell.value.rightPanelOpen && !_shell.value.viewportFocusMode
        if (currentlyActive) {
            _ui2D.update { it.copy(aiCreateActive = false) }
        } else {
            _ui2D.update { it.copy(aiCreateActive = true) }
            _shell.update { it.copy(rightPanelOpen = true, viewportFocusMode = false, statusHint = "AI Create (Offline Engine)") }
        }
    }
    fun closeAiCreate2D() {
        _ui2D.update { it.copy(aiCreateActive = false) }
    }
    fun toggle2DPrecisionMode() { _ui2D.update { it.copy(precisionMode = !it.precisionMode) } }
    fun set2DZoom(zoom: Float) { _ui2D.update { it.copy(zoom = zoom.coerceIn(0.2f, 6.0f)) } }
    fun pan2D(dx: Float, dy: Float) { _ui2D.update { it.copy(panX = it.panX + dx, panY = it.panY + dy) } }
    fun reset2DView(fitZoom: Float = 1.0f) { _ui2D.update { it.copy(zoom = fitZoom, panX = 0f, panY = 0f) } }

    private fun updateCurrent2DFrame(
        recordUndo: Boolean = true,
        isContinuous: Boolean = false,
        status: String = "",
        fn: (Frame2D, Workspace2DDocument) -> Frame2D
    ) {
        mutateProject(recordUndo = recordUndo, isContinuous = isContinuous, statusMsg = status) { doc ->
            val st = doc.state2D
            val idx = st.currentFrameIndex.coerceIn(0, st.frames.lastIndex)
            val updatedFrames = st.frames.toMutableList()
            updatedFrames[idx] = fn(updatedFrames[idx], st)
            doc.copy(state2D = st.copy(frames = updatedFrames))
        }
    }

    fun add2DStroke(points: List<Point2D>) {
        if (points.size < 2) return
        val ui = _ui2D.value
        val activeLayerId = _shell.value.project?.state2D?.activeLayerId ?: return
        val isEraser = ui.activeTool == Tool2D.ERASER
        val stroke = Stroke2D(
            id = "st_${UUID.randomUUID().toString().take(8)}",
            points = points,
            colorArgb = ui.toolSettings.foregroundArgb,
            width = ui.toolSettings.brushSize,
            opacity = ui.toolSettings.opacity,
            hardness = ui.toolSettings.hardness,
            isEraser = isEraser
        )
        updateCurrent2DFrame(status = if (isEraser) "Erased stroke" else "Added stroke") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.id == activeLayerId && !layer.isLocked) {
                    layer.copy(strokes = layer.strokes + stroke)
                } else layer
            })
        }
    }

    fun add2DShape(kind: ShapeKind2D, x: Float, y: Float, w: Float, h: Float) {
        val ui = _ui2D.value
        val activeLayerId = _shell.value.project?.state2D?.activeLayerId ?: return
        val adjH = if (ui.toolSettings.aspectLock && kind != ShapeKind2D.LINE) w else h
        val normalizedW = if (kind == ShapeKind2D.LINE) w else w.coerceAtLeast(24f)
        val normalizedH = if (kind == ShapeKind2D.LINE) adjH else adjH.coerceAtLeast(24f)
        val stops = ui.toolSettings.gradientStopsArgb
        val shape = ShapeElement2D(
            id = "sh_${UUID.randomUUID().toString().take(8)}",
            kind = kind,
            x = x,
            y = y,
            width = normalizedW,
            height = normalizedH,
            fillArgb = if (ui.toolSettings.useFill) ui.toolSettings.foregroundArgb else 0x00000000,
            strokeArgb = if (ui.toolSettings.useStroke) ui.toolSettings.backgroundArgb else 0x00000000,
            strokeWidth = ui.toolSettings.strokeWidth,
            cornerRadius = ui.toolSettings.shapeCornerRadius,
            sides = ui.toolSettings.polygonSides,
            opacity = ui.toolSettings.opacity,
            useGradient = ui.activeTool == Tool2D.GRADIENT_FILL,
            gradientEndArgb = stops.lastOrNull() ?: ui.toolSettings.backgroundArgb,
            gradientType = ui.toolSettings.gradientType,
            gradientAngleDeg = ui.toolSettings.gradientAngleDeg,
            innerRadiusRatio = ui.toolSettings.starInnerRatio,
            gradientStopsArgb = if (ui.activeTool == Tool2D.GRADIENT_FILL) stops else emptyList()
        )
        updateCurrent2DFrame(status = "Added ${kind.label}") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.id == activeLayerId && !layer.isLocked) {
                    layer.copy(shapes = layer.shapes + shape)
                } else layer
            })
        }
        _ui2D.update { it.copy(selectedElementId = shape.id, selectedElementIds = setOf(shape.id)) }
    }

    fun add2DText(text: String, x: Float, y: Float) {
        val ui = _ui2D.value
        val activeLayerId = _shell.value.project?.state2D?.activeLayerId ?: return
        val el = TextElement2D(
            id = "tx_${UUID.randomUUID().toString().take(8)}",
            text = text.ifBlank { "Studio Text" },
            x = x,
            y = y,
            fontSizeSp = ui.toolSettings.textSize,
            fontFamily = ui.toolSettings.textFontFamily,
            bold = ui.toolSettings.textBold,
            align = ui.toolSettings.textAlign,
            lineSpacing = ui.toolSettings.textLineSpacing,
            colorArgb = ui.toolSettings.foregroundArgb
        )
        updateCurrent2DFrame(status = "Added text") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.id == activeLayerId && !layer.isLocked) {
                    layer.copy(texts = layer.texts + el)
                } else layer
            })
        }
        _ui2D.update { it.copy(selectedElementId = el.id, selectedElementIds = setOf(el.id)) }
    }

    fun add2DBezierNode(point: Point2D) {
        val ui = _ui2D.value
        val activeLayerId = _shell.value.project?.state2D?.activeLayerId ?: return
        updateCurrent2DFrame(status = "Added Bezier node") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.id != activeLayerId || layer.isLocked) layer
                else {
                    val existing = layer.paths.lastOrNull()?.takeIf { !it.closed && it.id == ui.selectedElementId }
                    if (existing != null) {
                        val updated = existing.copy(nodes = existing.nodes + point)
                        layer.copy(paths = layer.paths.dropLast(1) + updated)
                    } else {
                        val newPath = BezierPath2D(
                            id = "bp_${UUID.randomUUID().toString().take(8)}",
                            nodes = listOf(point),
                            nodeType = ui.toolSettings.bezierNodeType,
                            closed = ui.toolSettings.closeBezierPath,
                            strokeArgb = ui.toolSettings.foregroundArgb,
                            fillArgb = if (ui.toolSettings.useFill) ui.toolSettings.backgroundArgb else null,
                            strokeWidth = ui.toolSettings.strokeWidth
                        )
                        _ui2D.update { it.copy(selectedElementId = newPath.id, selectedElementIds = setOf(newPath.id)) }
                        layer.copy(paths = layer.paths + newPath)
                    }
                }
            })
        }
    }

    fun selectNearest2DBezierNode(x: Float, y: Float) {
        val st = _shell.value.project?.state2D ?: return
        val frame = st.frames.getOrNull(st.currentFrameIndex) ?: return
        val hit = Canvas2DTransformOps.findNearestBezierNode(frame, x, y, maxDistPx = 40f)
        if (hit != null) {
            _ui2D.update {
                it.copy(
                    activeBezierNodeHit = hit,
                    selectedElementId = hit.pathId,
                    selectedElementIds = setOf(hit.pathId)
                )
            }
            mutateProject(recordUndo = false) { d -> d.copy(state2D = d.state2D.copy(activeLayerId = hit.layerId)) }
            _shell.update { it.copy(statusHint = "Selected Bezier node #${hit.nodeIndex + 1}") }
        } else {
            _ui2D.update { it.copy(activeBezierNodeHit = null) }
            select2DElementAt(x, y)
        }
    }

    fun moveActive2DBezierNode(dx: Float, dy: Float, isContinuous: Boolean = true) {
        val hit = _ui2D.value.activeBezierNodeHit
        if (hit == null) {
            moveSelected2DElement(dx, dy, isContinuous)
            return
        }
        updateCurrent2DFrame(recordUndo = true, isContinuous = isContinuous, status = "Edited Bezier node") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.id != hit.layerId || layer.isLocked) layer else layer.copy(
                    paths = layer.paths.map { bp ->
                        if (bp.id != hit.pathId || hit.nodeIndex !in bp.nodes.indices) bp
                        else {
                            val updatedNodes = bp.nodes.toMutableList()
                            val cur = updatedNodes[hit.nodeIndex]
                            updatedNodes[hit.nodeIndex] = Point2D(cur.x + dx, cur.y + dy)
                            bp.copy(nodes = updatedNodes)
                        }
                    }
                )
            })
        }
    }

    fun toggleSelectedBezierClosed2D() {
        val selId = _ui2D.value.selectedElementId ?: return
        updateCurrent2DFrame(status = "Toggled path closed") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.isLocked) layer else layer.copy(
                    paths = layer.paths.map { bp -> if (bp.id == selId) bp.copy(closed = !bp.closed) else bp }
                )
            })
        }
    }

    fun select2DElementAt(x: Float, y: Float) {
        val st = _shell.value.project?.state2D ?: return
        val frame = st.frames.getOrNull(st.currentFrameIndex) ?: return
        val hit = Canvas2DTransformOps.findTopmostHitElement(frame, x, y)
        if (hit != null) {
            _ui2D.update { u -> u.copy(selectedElementId = hit.second, selectedElementIds = setOf(hit.second), selectionRect = null, lassoPolygon = emptyList()) }
            mutateProject(recordUndo = false) { d -> d.copy(state2D = d.state2D.copy(activeLayerId = hit.first)) }
        } else {
            _ui2D.update { it.copy(selectedElementId = null, selectedElementIds = emptySet()) }
        }
    }

    fun select2DElementsInRect(rect: Rect2D) {
        val st = _shell.value.project?.state2D ?: return
        val frame = st.frames.getOrNull(st.currentFrameIndex) ?: return
        val ids = Canvas2DTransformOps.selectElementsInRect(frame, rect)
        _ui2D.update {
            it.copy(
                selectionRect = rect,
                lassoPolygon = emptyList(),
                selectedElementIds = ids.toSet(),
                selectedElementId = ids.firstOrNull()
            )
        }
        _shell.update {
            it.copy(statusHint = if (ids.isEmpty()) "Marquee selection (${rect.width.toInt()}×${rect.height.toInt()})" else "Selected ${ids.size} element(s)")
        }
    }

    fun select2DElementsInPolygon(polygon: List<Point2D>) {
        if (polygon.size < 3) return
        val st = _shell.value.project?.state2D ?: return
        val frame = st.frames.getOrNull(st.currentFrameIndex) ?: return
        val ids = Canvas2DTransformOps.selectElementsInPolygon(frame, polygon)
        val minX = polygon.minOf { it.x }
        val maxX = polygon.maxOf { it.x }
        val minY = polygon.minOf { it.y }
        val maxY = polygon.maxOf { it.y }
        _ui2D.update {
            it.copy(
                lassoPolygon = polygon,
                selectionRect = Rect2D(minX, minY, (maxX - minX).coerceAtLeast(4f), (maxY - minY).coerceAtLeast(4f)),
                selectedElementIds = ids.toSet(),
                selectedElementId = ids.firstOrNull()
            )
        }
        _shell.update {
            it.copy(statusHint = if (ids.isEmpty()) "Lasso region (${polygon.size} pts)" else "Lasso selected ${ids.size} element(s)")
        }
    }

    fun magicWandSelect2D(x: Float, y: Float) {
        val doc = _shell.value.project ?: return
        val tol = _ui2D.value.toolSettings.magicWandTolerance
        val filesDir = getApplication<Application>().filesDir
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Selecting region…") }
        geomBackgroundJob = viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                val result = Canvas2DCompositionRenderer.magicWandRegion(
                    doc = doc,
                    canvasX = x,
                    canvasY = y,
                    tolerance = tol,
                    filesDir = filesDir
                )
                val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex)
                val hitIds = if (frame != null) {
                    Canvas2DTransformOps.findTopmostHitElement(frame, x, y)?.second?.let { listOf(it) }
                        ?: Canvas2DTransformOps.selectElementsInRect(frame, result.boundsCanvas)
                } else emptyList()
                result to hitIds
            }
            if (!isActive) return@launch
            val (result, hitIds) = outcome
            _ui2D.update {
                it.copy(
                    selectionRect = result.boundsCanvas,
                    lassoPolygon = emptyList(),
                    eyedropperSampledArgb = result.sampledArgb,
                    selectedElementIds = hitIds.toSet(),
                    selectedElementId = hitIds.firstOrNull()
                )
            }
            val hex = String.format(Locale.US, "#%06X", (result.sampledArgb.toInt() and 0x00FFFFFF))
            _shell.update { it.copy(statusHint = "Magic Wand: ${result.boundsCanvas.width.toInt()}×${result.boundsCanvas.height.toInt()} region ($hex)") }
        }
    }

    fun clear2DSelection() {
        _ui2D.update {
            it.copy(
                selectedElementId = null,
                selectedElementIds = emptySet(),
                selectionRect = null,
                lassoPolygon = emptyList(),
                activeBezierNodeHit = null
            )
        }
    }

    fun sample2DColorAt(x: Float, y: Float): Long? {
        val doc = _shell.value.project ?: return null
        val sampled = Canvas2DCompositionRenderer.sampleColorAt(
            doc = doc,
            canvasX = x,
            canvasY = y,
            filesDir = getApplication<Application>().filesDir
        )
        val opaque = if ((sampled ushr 24) == 0L) 0xFF000000L or (sampled and 0x00FFFFFFL) else sampled
        _ui2D.update {
            it.copy(
                eyedropperSampledArgb = opaque,
                toolSettings = it.toolSettings.copy(foregroundArgb = opaque)
            )
        }
        val hex = String.format(Locale.US, "#%06X", (opaque.toInt() and 0x00FFFFFF))
        _shell.update { it.copy(statusHint = "Picked color $hex") }
        return opaque
    }

    fun solidFill2DAt(x: Float, y: Float) {
        val doc = _shell.value.project ?: return
        val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex) ?: return
        val fg = _ui2D.value.toolSettings.foregroundArgb
        val hit = Canvas2DTransformOps.findTopmostHitElement(frame, x, y)
        if (hit != null) {
            updateCurrent2DFrame(status = "Filled element") { curFrame, _ ->
                curFrame.copy(layers = curFrame.layers.map { layer ->
                    if (layer.id != hit.first || layer.isLocked) layer else layer.copy(
                        shapes = layer.shapes.map { sh ->
                            if (sh.id == hit.second) sh.copy(fillArgb = fg, useGradient = false) else sh
                        },
                        paths = layer.paths.map { bp ->
                            if (bp.id == hit.second) bp.copy(fillArgb = fg) else bp
                        },
                        texts = layer.texts.map { tx ->
                            if (tx.id == hit.second) tx.copy(colorArgb = fg) else tx
                        }
                    )
                })
            }
            _ui2D.update { it.copy(selectedElementId = hit.second, selectedElementIds = setOf(hit.second)) }
            return
        }

        // Fill active selection bounds or full active layer canvas
        val region = _ui2D.value.selectionRect ?: Rect2D(
            0f, 0f,
            doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f),
            doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
        )
        val activeLayerId = doc.state2D.activeLayerId
        val fillShape = ShapeElement2D(
            id = "fill_${UUID.randomUUID().toString().take(8)}",
            kind = ShapeKind2D.RECTANGLE,
            x = region.x,
            y = region.y,
            width = region.width,
            height = region.height,
            fillArgb = fg,
            strokeArgb = 0x00000000L,
            strokeWidth = 0f,
            opacity = _ui2D.value.toolSettings.opacity
        )
        updateCurrent2DFrame(status = "Solid fill applied") { curFrame, _ ->
            curFrame.copy(layers = curFrame.layers.map { layer ->
                if (layer.id == activeLayerId && !layer.isLocked) {
                    layer.copy(shapes = listOf(fillShape) + layer.shapes)
                } else layer
            })
        }
        _ui2D.update { it.copy(selectedElementId = fillShape.id, selectedElementIds = setOf(fillShape.id)) }
    }

    fun applyGradientFill2D(start: Point2D, end: Point2D) {
        val doc = _shell.value.project ?: return
        val ui = _ui2D.value
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dist = sqrt(dx * dx + dy * dy)
        val angleDeg = if (dist > 8f) {
            var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            if (deg < 0f) deg += 360f
            deg
        } else {
            ui.toolSettings.gradientAngleDeg
        }
        _ui2D.update { it.copy(toolSettings = it.toolSettings.copy(gradientAngleDeg = angleDeg)) }

        val stops = ui.toolSettings.gradientStopsArgb.ifEmpty {
            listOf(ui.toolSettings.foregroundArgb, ui.toolSettings.backgroundArgb)
        }
        val frame = doc.state2D.frames.getOrNull(doc.state2D.currentFrameIndex) ?: return
        val hit = Canvas2DTransformOps.findTopmostHitElement(frame, start.x, start.y)
        val targetShapeId = when {
            hit != null -> hit.second
            ui.selectedElementId != null -> ui.selectedElementId
            else -> null
        }

        val hasShapeTarget = targetShapeId != null && frame.layers.any { l -> l.shapes.any { it.id == targetShapeId } }
        if (hasShapeTarget && (hit != null || dist < 48f)) {
            updateCurrent2DFrame(status = "Applied ${ui.toolSettings.gradientType.label} gradient") { curFrame, _ ->
                curFrame.copy(layers = curFrame.layers.map { layer ->
                    if (layer.isLocked) layer else layer.copy(
                        shapes = layer.shapes.map { sh ->
                            if (sh.id != targetShapeId) sh else sh.copy(
                                useGradient = true,
                                fillArgb = stops.first(),
                                gradientEndArgb = stops.last(),
                                gradientType = ui.toolSettings.gradientType,
                                gradientAngleDeg = angleDeg,
                                gradientStopsArgb = stops,
                                opacity = ui.toolSettings.opacity
                            )
                        }
                    )
                })
            }
            return
        }

        val region = if (dist >= 48f) {
            Rect2D(
                minOf(start.x, end.x),
                minOf(start.y, end.y),
                abs(end.x - start.x).coerceAtLeast(48f),
                abs(end.y - start.y).coerceAtLeast(48f)
            )
        } else {
            ui.selectionRect ?: Rect2D(
                0f, 0f,
                doc.canvas2D.widthPx.toFloat().coerceAtLeast(16f),
                doc.canvas2D.heightPx.toFloat().coerceAtLeast(16f)
            )
        }
        val activeLayerId = doc.state2D.activeLayerId
        val gradShape = ShapeElement2D(
            id = "grad_${UUID.randomUUID().toString().take(8)}",
            kind = ShapeKind2D.RECTANGLE,
            x = region.x,
            y = region.y,
            width = region.width,
            height = region.height,
            fillArgb = stops.first(),
            strokeArgb = if (ui.toolSettings.useStroke) ui.toolSettings.backgroundArgb else 0x00000000L,
            strokeWidth = if (dist >= 48f && ui.toolSettings.useStroke) ui.toolSettings.strokeWidth else 0f,
            cornerRadius = ui.toolSettings.shapeCornerRadius,
            opacity = ui.toolSettings.opacity,
            useGradient = true,
            gradientEndArgb = stops.last(),
            gradientType = ui.toolSettings.gradientType,
            gradientAngleDeg = angleDeg,
            gradientStopsArgb = stops
        )
        updateCurrent2DFrame(status = "Created ${ui.toolSettings.gradientType.label} gradient") { curFrame, _ ->
            curFrame.copy(layers = curFrame.layers.map { layer ->
                if (layer.id == activeLayerId && !layer.isLocked) {
                    layer.copy(shapes = layer.shapes + gradShape)
                } else layer
            })
        }
        _ui2D.update { it.copy(selectedElementId = gradShape.id, selectedElementIds = setOf(gradShape.id)) }
    }

    fun syncGradientSettingsToSelected2D(transform: (ToolSettings2D) -> ToolSettings2D) {
        val updated = transform(_ui2D.value.toolSettings)
        _ui2D.update { it.copy(toolSettings = updated) }
        val selId = _ui2D.value.selectedElementId ?: return
        val stops = updated.gradientStopsArgb
        updateCurrent2DFrame(isContinuous = true, status = "Updated gradient") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.isLocked) layer else layer.copy(
                    shapes = layer.shapes.map { sh ->
                        if (sh.id == selId && sh.useGradient) {
                            sh.copy(
                                gradientType = updated.gradientType,
                                gradientAngleDeg = updated.gradientAngleDeg,
                                fillArgb = stops.firstOrNull() ?: sh.fillArgb,
                                gradientEndArgb = stops.lastOrNull() ?: sh.gradientEndArgb,
                                gradientStopsArgb = stops
                            )
                        } else sh
                    }
                )
            })
        }
    }

    fun set2DCropRect(rect: Rect2D?) {
        _ui2D.update { it.copy(cropRect = rect) }
    }

    fun applyActive2DCrop() {
        val crop = _ui2D.value.cropRect ?: return
        apply2DCrop(crop)
    }

    fun apply2DCrop(crop: Rect2D) {
        mutateProject(statusMsg = "Cropped canvas to ${crop.width.roundToInt()}×${crop.height.roundToInt()}") { doc ->
            Canvas2DTransformOps.cropDocument(doc, crop)
        }
        _ui2D.update { it.copy(cropRect = null, selectionRect = null, lassoPolygon = emptyList()) }
    }

    fun cancel2DCrop() {
        _ui2D.update { it.copy(cropRect = null, activeTool = Tool2D.SELECT_MOVE) }
        _shell.update { it.copy(statusHint = "Crop cancelled") }
    }

    fun resize2DCanvas(newW: Int, newH: Int, scaleElements: Boolean = true) {
        val tw = newW.coerceIn(16, 4096)
        val th = newH.coerceIn(16, 4096)
        mutateProject(statusMsg = "Resized canvas to ${tw}×${th}") { doc ->
            Canvas2DTransformOps.resizeDocument(doc, tw, th, scaleElements)
        }
    }

    fun flip2DCanvas(horizontal: Boolean) {
        mutateProject(statusMsg = if (horizontal) "Flipped canvas horizontally" else "Flipped canvas vertically") { doc ->
            Canvas2DTransformOps.flipDocument(doc, horizontal)
        }
    }

    fun rotate2DCanvas(clockwise: Boolean = true) {
        mutateProject(statusMsg = if (clockwise) "Rotated canvas 90° CW" else "Rotated canvas 90° CCW") { doc ->
            Canvas2DTransformOps.rotateDocument90(doc, clockwise)
        }
    }

    fun moveSelected2DElement(dx: Float, dy: Float, isContinuous: Boolean = true) {
        val ids = _ui2D.value.selectedElementIds.ifEmpty { setOfNotNull(_ui2D.value.selectedElementId) }
        if (ids.isEmpty()) return
        updateCurrent2DFrame(recordUndo = true, isContinuous = isContinuous, status = "Moved element") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.isLocked) layer else layer.copy(
                    shapes = layer.shapes.map { if (it.id in ids) it.copy(x = it.x + dx, y = it.y + dy) else it },
                    texts = layer.texts.map { if (it.id in ids) it.copy(x = it.x + dx, y = it.y + dy) else it },
                    paths = layer.paths.map { bp ->
                        if (bp.id in ids) bp.copy(nodes = bp.nodes.map { Point2D(it.x + dx, it.y + dy) }) else bp
                    },
                    images = layer.images.map { if (it.id in ids) it.copy(x = it.x + dx, y = it.y + dy) else it }
                )
            })
        }
    }

    fun resizeSelected2DElement(dw: Float, dh: Float, anchorX: Float = 0f, anchorY: Float = 0f, isContinuous: Boolean = true) {
        val selId = _ui2D.value.selectedElementId ?: return
        val deltaMag = if (kotlin.math.abs(dw) >= kotlin.math.abs(dh)) dw else dh
        updateCurrent2DFrame(recordUndo = true, isContinuous = isContinuous, status = "Transformed element") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.isLocked) layer else layer.copy(
                    shapes = layer.shapes.map { sh ->
                        if (sh.id != selId) sh else {
                            val nextW = if (sh.kind == ShapeKind2D.LINE) sh.width + dw else (sh.width + dw).coerceAtLeast(24f)
                            val nextH = if (sh.kind == ShapeKind2D.LINE) sh.height + dh else (sh.height + dh).coerceAtLeast(24f)
                            sh.copy(x = sh.x + anchorX, y = sh.y + anchorY, width = nextW, height = nextH)
                        }
                    },
                    texts = layer.texts.map { tx ->
                        if (tx.id != selId) tx else tx.copy(
                            x = tx.x + anchorX,
                            y = tx.y + anchorY,
                            fontSizeSp = (tx.fontSizeSp + deltaMag * 0.25f).coerceIn(8f, 160f)
                        )
                    },
                    paths = layer.paths.map { bp ->
                        if (bp.id != selId || bp.nodes.isEmpty()) bp else {
                            val minX = bp.nodes.minOf { it.x }
                            val maxX = bp.nodes.maxOf { it.x }
                            val minY = bp.nodes.minOf { it.y }
                            val maxY = bp.nodes.maxOf { it.y }
                            val spanW = (maxX - minX).coerceAtLeast(24f)
                            val spanH = (maxY - minY).coerceAtLeast(24f)
                            val cx = (minX + maxX) * 0.5f
                            val cy = (minY + maxY) * 0.5f
                            val sx = ((spanW + dw) / spanW).coerceIn(0.25f, 4f)
                            val sy = ((spanH + dh) / spanH).coerceIn(0.25f, 4f)
                            bp.copy(nodes = bp.nodes.map { pt ->
                                Point2D(cx + (pt.x - cx) * sx + anchorX, cy + (pt.y - cy) * sy + anchorY)
                            })
                        }
                    },
                    images = layer.images.map { im ->
                        if (im.id != selId) im else im.copy(
                            x = im.x + anchorX,
                            y = im.y + anchorY,
                            width = (im.width + dw).coerceAtLeast(24f),
                            height = (im.height + dh).coerceAtLeast(24f)
                        )
                    }
                )
            })
        }
    }

    fun setSelected2DRotation(angleDeg: Float, isContinuous: Boolean = true) {
        val selId = _ui2D.value.selectedElementId ?: return
        var norm = angleDeg % 360f
        if (norm < 0f) norm += 360f
        updateCurrent2DFrame(recordUndo = true, isContinuous = isContinuous, status = "Rotated element ${norm.roundToInt()}°") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                if (layer.isLocked) layer else layer.copy(
                    shapes = layer.shapes.map { if (it.id == selId) it.copy(rotationDeg = norm) else it },
                    texts = layer.texts.map { if (it.id == selId) it.copy(rotationDeg = norm) else it },
                    images = layer.images.map { if (it.id == selId) it.copy(rotationDeg = norm) else it }
                )
            })
        }
    }

    fun finishInteractiveEdit2D() {
        continuousUndoArmed = false
        scheduleRecoverySnapshot()
    }

    fun updateSelected2DShape(transform: (ShapeElement2D) -> ShapeElement2D) {
        val selId = _ui2D.value.selectedElementId ?: return
        updateCurrent2DFrame(status = "Updated shape") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(shapes = layer.shapes.map { if (it.id == selId) transform(it) else it })
            })
        }
    }

    fun deleteSelected2DElement() {
        val ids = _ui2D.value.selectedElementIds.ifEmpty { setOfNotNull(_ui2D.value.selectedElementId) }
        if (ids.isEmpty()) return
        updateCurrent2DFrame(status = "Deleted element") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                layer.copy(
                    shapes = layer.shapes.filterNot { it.id in ids },
                    texts = layer.texts.filterNot { it.id in ids },
                    paths = layer.paths.filterNot { it.id in ids },
                    images = layer.images.filterNot { it.id in ids }
                )
            })
        }
        _ui2D.update { it.copy(selectedElementId = null, selectedElementIds = emptySet(), activeBezierNodeHit = null) }
    }

    fun duplicateSelected2DElement() {
        val ids = _ui2D.value.selectedElementIds.ifEmpty { setOfNotNull(_ui2D.value.selectedElementId) }
        if (ids.isEmpty()) return
        val newIds = mutableListOf<String>()
        updateCurrent2DFrame(status = "Duplicated element") { frame, _ ->
            frame.copy(layers = frame.layers.map { layer ->
                var next = layer
                layer.shapes.filter { it.id in ids }.forEach { shape ->
                    val copy = shape.copy(id = "sh_${UUID.randomUUID().toString().take(8)}", x = shape.x + 28f, y = shape.y + 28f)
                    next = next.copy(shapes = next.shapes + copy)
                    newIds += copy.id
                }
                layer.texts.filter { it.id in ids }.forEach { text ->
                    val copy = text.copy(id = "tx_${UUID.randomUUID().toString().take(8)}", x = text.x + 28f, y = text.y + 28f)
                    next = next.copy(texts = next.texts + copy)
                    newIds += copy.id
                }
                layer.paths.filter { it.id in ids }.forEach { bp ->
                    val copy = bp.copy(id = "bp_${UUID.randomUUID().toString().take(8)}", nodes = bp.nodes.map { Point2D(it.x + 28f, it.y + 28f) })
                    next = next.copy(paths = next.paths + copy)
                    newIds += copy.id
                }
                layer.images.filter { it.id in ids }.forEach { img ->
                    val copy = img.copy(id = "img_${UUID.randomUUID().toString().take(8)}", x = img.x + 28f, y = img.y + 28f)
                    next = next.copy(images = next.images + copy)
                    newIds += copy.id
                }
                next
            })
        }
        if (newIds.isNotEmpty()) {
            _ui2D.update { it.copy(selectedElementId = newIds.last(), selectedElementIds = newIds.toSet()) }
        }
    }

    // 2D Layer operations
    fun addLayer2D(isGroup: Boolean = false) {
        val newId = "layer_${UUID.randomUUID().toString().take(6)}"
        updateCurrent2DFrame(status = if (isGroup) "Created layer group" else "Created layer") { frame, _ ->
            val newLayer = Layer2D(
                id = newId,
                name = if (isGroup) "Group ${frame.layers.size + 1}" else "Layer ${frame.layers.size + 1}",
                isGroup = isGroup
            )
            frame.copy(layers = listOf(newLayer) + frame.layers)
        }
        mutateProject(recordUndo = false) { it.copy(state2D = it.state2D.copy(activeLayerId = newId)) }
    }

    fun selectLayer2D(layerId: String) {
        mutateProject(recordUndo = false) { it.copy(state2D = it.state2D.copy(activeLayerId = layerId)) }
    }

    fun toggleLayerVisible2D(layerId: String) {
        updateCurrent2DFrame(status = "Toggled layer visibility") { frame, _ ->
            frame.copy(layers = frame.layers.map { if (it.id == layerId) it.copy(isVisible = !it.isVisible) else it })
        }
    }

    fun toggleLayerLock2D(layerId: String) {
        updateCurrent2DFrame(status = "Toggled layer lock") { frame, _ ->
            frame.copy(layers = frame.layers.map { if (it.id == layerId) it.copy(isLocked = !it.isLocked) else it })
        }
    }

    fun updateLayerProps2D(layerId: String, fn: (Layer2D) -> Layer2D) {
        updateCurrent2DFrame(status = "Updated layer") { frame, _ ->
            frame.copy(layers = frame.layers.map { if (it.id == layerId) fn(it) else it })
        }
    }

    fun duplicateLayer2D(layerId: String) {
        updateCurrent2DFrame(status = "Duplicated layer") { frame, _ ->
            val src = frame.layers.firstOrNull { it.id == layerId } ?: return@updateCurrent2DFrame frame
            val copy = src.copy(id = "layer_${UUID.randomUUID().toString().take(6)}", name = "${src.name} Copy")
            val idx = frame.layers.indexOf(src)
            val list = frame.layers.toMutableList()
            list.add(idx, copy)
            frame.copy(layers = list)
        }
    }

    fun deleteLayer2D(layerId: String) {
        updateCurrent2DFrame(status = "Deleted layer") { frame, _ ->
            val next = frame.layers.filterNot { it.id == layerId }
            frame.copy(layers = next)
        }
    }

    fun moveLayer2D(layerId: String, up: Boolean) {
        updateCurrent2DFrame(status = "Reordered layers") { frame, _ ->
            val list = frame.layers.toMutableList()
            val idx = list.indexOfFirst { it.id == layerId }
            if (idx < 0) return@updateCurrent2DFrame frame
            val target = if (up) idx - 1 else idx + 1
            if (target in list.indices) {
                val item = list.removeAt(idx)
                list.add(target, item)
            }
            frame.copy(layers = list)
        }
    }

    fun mergeLayerDown2D(layerId: String) {
        updateCurrent2DFrame(status = "Merged layer down") { frame, _ ->
            val list = frame.layers.toMutableList()
            val idx = list.indexOfFirst { it.id == layerId }
            if (idx < 0 || idx + 1 >= list.size) return@updateCurrent2DFrame frame
            val upper = list[idx]
            val lower = list[idx + 1]
            list[idx + 1] = lower.copy(
                strokes = lower.strokes + upper.strokes,
                shapes = lower.shapes + upper.shapes,
                texts = lower.texts + upper.texts,
                paths = lower.paths + upper.paths,
                images = lower.images + upper.images
            )
            list.removeAt(idx)
            frame.copy(layers = list)
        }
    }

    // 2D Canvas Toggles & Animation Frames
    fun update2DState(status: String = "", fn: (Workspace2DDocument) -> Workspace2DDocument) {
        mutateProject(statusMsg = status) { it.copy(state2D = fn(it.state2D)) }
    }

    fun update2DCanvasConfig(status: String = "", fn: (Canvas2DConfig) -> Canvas2DConfig) {
        mutateProject(statusMsg = status) { it.copy(canvas2D = fn(it.canvas2D)) }
    }

    fun addFrame2D(duplicateCurrent: Boolean = false) {
        mutateProject(statusMsg = if (duplicateCurrent) "Duplicated frame" else "Added frame") { doc ->
            val st = doc.state2D
            val cur = st.frames.getOrNull(st.currentFrameIndex)
            val nextNum = st.frames.size + 1
            val newFrame = if (duplicateCurrent && cur != null) {
                cur.copy(id = "frame_${UUID.randomUUID().toString().take(6)}", name = "Frame $nextNum")
            } else {
                Frame2D(
                    id = "frame_${UUID.randomUUID().toString().take(6)}",
                    name = "Frame $nextNum",
                    layers = listOf(Layer2D(id = "layer_${UUID.randomUUID().toString().take(6)}", name = "Layer 1"))
                )
            }
            val nextFrames = st.frames + newFrame
            doc.copy(
                state2D = st.copy(
                    frames = nextFrames,
                    currentFrameIndex = nextFrames.lastIndex,
                    activeLayerId = newFrame.layers.first().id
                )
            )
        }
    }

    fun deleteFrame2D(index: Int) {
        mutateProject(statusMsg = "Deleted frame") { doc ->
            val st = doc.state2D
            if (st.frames.size <= 1) return@mutateProject doc
            val nextFrames = st.frames.toMutableList().apply { removeAt(index) }
            val nextIdx = st.currentFrameIndex.coerceIn(0, nextFrames.lastIndex)
            doc.copy(state2D = st.copy(frames = nextFrames, currentFrameIndex = nextIdx))
        }
    }

    fun togglePlayback2D() {
        val next = !_ui2D.value.isPlaying
        _ui2D.update { it.copy(isPlaying = next) }
        playbackJob?.cancel()
        if (next) {
            playbackJob = viewModelScope.launch {
                while (isActive && _ui2D.value.isPlaying) {
                    val st = _shell.value.project?.state2D ?: break
                    val frame = st.frames.getOrNull(st.currentFrameIndex)
                    delay((frame?.durationMs ?: (1000 / st.playbackFps.coerceAtLeast(1))).toLong())
                    val nextIdx = st.currentFrameIndex + 1
                    if (nextIdx < st.frames.size) {
                        mutateProject(recordUndo = false) { it.copy(state2D = it.state2D.copy(currentFrameIndex = nextIdx)) }
                    } else if (st.loopPlayback) {
                        mutateProject(recordUndo = false) { it.copy(state2D = it.state2D.copy(currentFrameIndex = 0)) }
                    } else {
                        _ui2D.update { it.copy(isPlaying = false) }
                    }
                }
            }
        }
    }

    // ======================== 3D WORKSPACE ACTIONS ========================

    fun toggle3DLeftPanel() {
        _ui3D.update {
            val next = if (it.activeSidePanel == SidePanel3D.LEFT) SidePanel3D.NONE else SidePanel3D.LEFT
            it.copy(activeSidePanel = next)
        }
    }

    fun toggle3DRightPanel() {
        _ui3D.update {
            val next = if (it.activeSidePanel == SidePanel3D.RIGHT) SidePanel3D.NONE else SidePanel3D.RIGHT
            it.copy(activeSidePanel = next)
        }
    }

    fun toggleOrganizePanel3D() {
        _ui3D.update { state ->
            state.copy(organizePanelOpen = !state.organizePanelOpen)
        }
    }

    fun closeOrganizePanel3D() {
        _ui3D.update { state ->
            state.copy(organizePanelOpen = false)
        }
    }

    fun toggleAiCreate3D() {
        _ui3D.update { state ->
            val isAlreadyShowing = state.activeSidePanel == SidePanel3D.RIGHT && state.currentRightPage == RightPanelPage3D.AI_CREATE
            if (isAlreadyShowing) {
                state.copy(activeSidePanel = SidePanel3D.NONE)
            } else {
                state.copy(
                    activeSidePanel = SidePanel3D.RIGHT,
                    rightNavStack = listOf(RightPanelPage3D.MAIN_MENU, RightPanelPage3D.AI_CREATE)
                )
            }
        }
        _shell.update { it.copy(statusHint = "AI Create (Offline Engine)") }
    }

    fun openAiCreate3D() {
        _ui3D.update { state ->
            state.copy(
                activeSidePanel = SidePanel3D.RIGHT,
                rightNavStack = if (state.currentRightPage == RightPanelPage3D.AI_CREATE) {
                    state.rightNavStack
                } else {
                    listOf(RightPanelPage3D.MAIN_MENU, RightPanelPage3D.AI_CREATE)
                }
            )
        }
    }

    fun close3DPanels() {
        _ui3D.update { it.copy(activeSidePanel = SidePanel3D.NONE) }
    }

    fun navigateLeft3D(page: LeftPanelPage3D) {
        _ui3D.update { state ->
            val stack = if (state.currentLeftPage == page) state.leftNavStack else state.leftNavStack + page
            state.copy(activeSidePanel = SidePanel3D.LEFT, leftNavStack = stack)
        }
    }

    fun openPrimitiveSettings3D(primitive: PrimitiveType) {
        _ui3D.update { state ->
            val stack = if (state.currentLeftPage == LeftPanelPage3D.PRIMITIVE_SETTINGS) {
                state.leftNavStack
            } else {
                state.leftNavStack + LeftPanelPage3D.PRIMITIVE_SETTINGS
            }
            state.copy(
                activeSidePanel = SidePanel3D.LEFT,
                pendingPrimitive = primitive,
                leftNavStack = stack
            )
        }
    }

    fun navigateLeftBack3D() {
        _ui3D.update { state ->
            val nextStack = if (state.leftNavStack.size > 1) state.leftNavStack.dropLast(1) else listOf(LeftPanelPage3D.MAIN_MENU)
            state.copy(leftNavStack = nextStack)
        }
    }

    fun navigateLeftRoot3D() {
        _ui3D.update { it.copy(leftNavStack = listOf(LeftPanelPage3D.MAIN_MENU)) }
    }

    fun navigateRight3D(page: RightPanelPage3D) {
        _ui3D.update { state ->
            val stack = if (state.currentRightPage == page) state.rightNavStack else state.rightNavStack + page
            state.copy(activeSidePanel = SidePanel3D.RIGHT, rightNavStack = stack)
        }
    }

    fun navigateRightBack3D() {
        _ui3D.update { state ->
            val nextStack = if (state.rightNavStack.size > 1) state.rightNavStack.dropLast(1) else listOf(RightPanelPage3D.MAIN_MENU)
            state.copy(rightNavStack = nextStack)
        }
    }

    fun navigateRightRoot3D() {
        _ui3D.update { it.copy(rightNavStack = listOf(RightPanelPage3D.MAIN_MENU)) }
    }

    fun setAxisConstraint3D(axis: AxisConstraint3D) {
        _ui3D.update { it.copy(axisConstraint = axis) }
        _shell.update { it.copy(statusHint = "Axis constraint: ${axis.label}") }
    }

    fun selectBottomOp3D(op: BottomOp3D) {
        when (op) {
            BottomOp3D.FOCUS -> {
                focusSelected3D()
                return
            }
            BottomOp3D.FRAME_ALL -> {
                frameAll3D()
                return
            }
            BottomOp3D.SNAP -> {
                update3DScene("Toggled Snapping") { scene ->
                    val nextSnap = if (scene.snapMode == SnapMode.NONE) SnapMode.GRID else SnapMode.NONE
                    scene.copy(snapMode = nextSnap)
                }
                return
            }
            BottomOp3D.PROPORTIONAL -> {
                val nextProp = !_ui3D.value.proportionalEditing
                _ui3D.update {
                    it.copy(
                        proportionalEditing = nextProp,
                        activeBottomOp = if (nextProp) BottomOp3D.PROPORTIONAL else BottomOp3D.SELECT
                    )
                }
                _shell.update { it.copy(statusHint = "Proportional Editing: ${if (nextProp) "On" else "Off"}") }
                return
            }
            BottomOp3D.SYMMETRY_SCALE -> {
                val nextSym = !_ui3D.value.symmetricalScale
                _ui3D.update {
                    it.copy(
                        symmetricalScale = nextSym,
                        activeBottomOp = if (nextSym) BottomOp3D.SCALE else it.activeBottomOp
                    )
                }
                _shell.update { it.copy(statusHint = "Symmetrical Scaling: ${if (nextSym) "On" else "Off"}") }
                return
            }
            BottomOp3D.SUBDIVIDE -> {
                if (_ui3D.value.mode == Mode3D.EDIT) {
                    triggerEditTool(EditTool3D.SUBDIVIDE)
                } else {
                    updateSelectedObjects3D("Subdivided mesh") {
                        it.copy(extraSubdivisions = (it.extraSubdivisions + 1).coerceAtMost(3))
                    }
                }
                return
            }
            BottomOp3D.LOOP_CUT -> {
                triggerEditTool(EditTool3D.LOOP_CUT)
                return
            }
            BottomOp3D.KNIFE -> {
                triggerEditTool(EditTool3D.KNIFE)
                return
            }
            else -> Unit
        }
        val mappedTool = when (op) {
            BottomOp3D.SELECT -> TransformTool3D.SELECT
            BottomOp3D.MOVE -> TransformTool3D.MOVE
            BottomOp3D.ROTATE -> TransformTool3D.ROTATE
            BottomOp3D.SCALE, BottomOp3D.STRETCH, BottomOp3D.UNIFORM_THICKNESS -> TransformTool3D.SCALE
            else -> _ui3D.value.transformTool
        }
        _ui3D.update {
            val toggled = if (it.activeBottomOp == op && op != BottomOp3D.SELECT) BottomOp3D.SELECT else op
            val opTool = op.toSelectedTool3D()
            val nextHeaderTool = when {
                op == BottomOp3D.SELECT -> it.mode.toSelectedTool3D() ?: it.lastSelectedTool3D
                it.mode == Mode3D.OBJECT && opTool != null -> opTool
                else -> it.lastSelectedTool3D ?: opTool
            }
            it.copy(
                activeBottomOp = toggled,
                objectMoveMode = if (toggled == BottomOp3D.MOVE) true else if (toggled == BottomOp3D.SELECT) false else it.objectMoveMode,
                transformTool = if (toggled == BottomOp3D.SELECT) TransformTool3D.SELECT else mappedTool,
                lastSelectedTool3D = nextHeaderTool
            )
        }
    }

    fun stretchSelected3D(axis: AxisConstraint3D, targetAxisScale: Double, isContinuous: Boolean = false) {
        val clamped = targetAxisScale.coerceIn(0.05, 10_000.0)
        if (isContinuous) notifyInteraction3D()
        updateSelectedObjects3D("Stretched along ${axis.label}", isContinuous = isContinuous) { obj ->
            val t = obj.transform
            val next = when (axis) {
                AxisConstraint3D.X -> t.copy(scaleX = clamped)
                AxisConstraint3D.Y -> t.copy(scaleY = clamped)
                AxisConstraint3D.Z -> t.copy(scaleZ = clamped)
                AxisConstraint3D.ALL -> t.copy(scaleX = clamped, scaleY = clamped, scaleZ = clamped)
            }
            obj.copy(transform = next)
        }
    }

    fun setUniformThickness3D(scaleValue: Double, isContinuous: Boolean = false) {
        val clamped = scaleValue.coerceIn(0.05, 10_000.0)
        val axis = _ui3D.value.axisConstraint
        if (isContinuous) notifyInteraction3D()
        updateSelectedObjects3D("Adjusted Uniform Thickness", isContinuous = isContinuous) { obj ->
            val t = obj.transform
            val next = if (axis == AxisConstraint3D.Y) {
                t.copy(scaleX = clamped, scaleZ = clamped)
            } else {
                t.copy(scaleX = clamped, scaleY = clamped, scaleZ = clamped)
            }
            obj.copy(transform = next)
        }
    }

    fun setTaperSelected3D(taper: Float, isContinuous: Boolean = false) {
        val clamped = taper.coerceIn(-0.85f, 1.50f)
        if (isContinuous) notifyInteraction3D()
        updateSelectedObjects3D("Taper ${String.format(Locale.US, "%.2f", clamped)}", isContinuous = isContinuous) { obj ->
            obj.copy(taperFactor = clamped)
        }
    }

    fun setExtrudeOffsetSelected3D(offset: Float, isContinuous: Boolean = false) {
        val clamped = offset.coerceIn(-0.5f, 1.25f)
        if (isContinuous) notifyInteraction3D()
        updateSelectedObjects3D("Extrude offset ${String.format(Locale.US, "%.2f", clamped)}", isContinuous = isContinuous) { obj ->
            obj.copy(vertexOffsetScale = clamped)
        }
    }

    fun selectAll3D() {
        val allIds = _shell.value.project?.state3D?.objects?.map { it.id }?.toSet().orEmpty()
        _ui3D.update { st ->
            val keepPrimary = st.primarySelectedObjectId?.takeIf { it in allIds } ?: allIds.firstOrNull()
            st.copy(selectedObjectIds = allIds, primarySelectedObjectId = keepPrimary)
        }
        _shell.update { it.copy(statusHint = "Selected ${allIds.size} object(s)") }
        _renderTick.value++
    }

    fun invertSelection3D() {
        val allIds = _shell.value.project?.state3D?.objects?.map { it.id }?.toSet().orEmpty()
        _ui3D.update { state ->
            val inv = allIds - state.selectedObjectIds
            val keepPrimary = state.primarySelectedObjectId?.takeIf { it in inv } ?: inv.firstOrNull()
            state.copy(selectedObjectIds = inv, primarySelectedObjectId = keepPrimary)
        }
        _renderTick.value++
    }

    fun selectByKind3D(kind: ObjectKind3D) {
        val ids = _shell.value.project?.state3D?.objects?.filter { it.kind == kind }?.map { it.id }?.toSet().orEmpty()
        _ui3D.update { st ->
            val keepPrimary = st.primarySelectedObjectId?.takeIf { it in ids } ?: ids.firstOrNull()
            st.copy(selectedObjectIds = ids, primarySelectedObjectId = keepPrimary)
        }
        _shell.update { it.copy(statusHint = "Selected ${ids.size} ${kind.label}(s)") }
        _renderTick.value++
    }

    fun set3DMode(mode: Mode3D) {
        _ui3D.update {
            val isEditBottomOp = it.activeBottomOp == BottomOp3D.EXTRUDE ||
                it.activeBottomOp == BottomOp3D.INSET ||
                it.activeBottomOp == BottomOp3D.BEVEL ||
                it.activeBottomOp == BottomOp3D.LOOP_CUT ||
                it.activeBottomOp == BottomOp3D.KNIFE
            val nextOp = when (mode) {
                Mode3D.EDIT -> BottomOp3D.EXTRUDE
                Mode3D.UV_EDIT -> BottomOp3D.SELECT
                Mode3D.TEXTURE_PAINT -> BottomOp3D.SELECT
                Mode3D.SKELETON -> BottomOp3D.SELECT
                Mode3D.RIGGING -> BottomOp3D.SELECT
                else -> if (isEditBottomOp) BottomOp3D.SELECT else it.activeBottomOp
            }
            val nextHeatmap = if (mode == Mode3D.RIGGING) it.weightHeatmapEnabled else it.weightHeatmapEnabled && (mode == Mode3D.SKELETON)
            val nextSelectedHeader = mode.toSelectedTool3D() ?: it.lastSelectedTool3D
            it.copy(
                mode = mode,
                activeBottomOp = nextOp,
                editSelectionMode = if (mode == Mode3D.UV_EDIT) EditSelectionMode.EDGE else it.editSelectionMode,
                boxSelectMode = if (mode == Mode3D.EDIT) it.boxSelectMode else false,
                tapToPlaceBoneMode = if (mode == Mode3D.SKELETON) it.tapToPlaceBoneMode else false,
                weightHeatmapEnabled = nextHeatmap,
                weightPaintMode = if (mode == Mode3D.RIGGING) it.weightPaintMode else false,
                animDockExpanded = if (mode == Mode3D.ANIMATE) true else it.animDockExpanded,
                lastSelectedTool3D = nextSelectedHeader
            )
        }
        if (mode == Mode3D.UV_EDIT) {
            ensureActiveMeshHasUvData()
        }
        if (mode == Mode3D.TEXTURE_PAINT) {
            ensureActivePaintTextureIfMissing()
        }
        if (mode == Mode3D.ANIMATE) {
            refreshFacialCapabilities3D()
        }
        syncRigRegistryNow()
        _shell.update { it.copy(statusHint = "${mode.label} Mode") }
        _renderTick.value++
    }

    fun set3DTransformTool(tool: TransformTool3D) {
        _ui3D.update { it.copy(transformTool = tool) }
    }

    fun set3DLeftTab(tab: Int) { _ui3D.update { it.copy(activeLeftTab = tab) } }
    fun set3DRightTab(tab: Int) { _ui3D.update { it.copy(activeRightTab = tab) } }

    fun addPrimitive3D(
        type: PrimitiveType,
        paramA: Float = type.defaultParamA,
        paramB: Int = type.defaultParamB,
        primitiveParams: PrimitiveParams? = null
    ) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val count = (_shell.value.project?.state3D?.objects?.count { it.primitiveType == type } ?: 0) + 1
        val obj = SceneObject3D(
            id = "obj_${UUID.randomUUID().toString().take(8)}",
            name = if (count == 1) type.label else "${type.label} $count",
            kind = ObjectKind3D.MESH,
            primitiveType = type,
            paramA = paramA,
            paramB = paramB,
            primitiveParams = primitiveParams,
            transform = Transform3D(
                locX = cam.targetX,
                locY = cam.targetY + if (type == PrimitiveType.PLANE || type == PrimitiveType.CIRCLE || type == PrimitiveType.GRID) 0.0 else 0.75,
                locZ = cam.targetZ
            )
        )
        mutateProject(statusMsg = "Added ${type.label}") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + obj))
        }
        _ui3D.update {
            it.copy(
                selectedObjectIds = setOf(obj.id),
                primarySelectedObjectId = obj.id,
                selectedVertices = emptySet(),
                selectedEdges = emptySet(),
                selectedFaces = emptySet()
            )
        }
    }

    fun addLight3D(lightType: LightType) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val count = (_shell.value.project?.state3D?.objects?.count { it.kind == ObjectKind3D.LIGHT } ?: 0) + 1
        val obj = SceneObject3D(
            id = "light_${UUID.randomUUID().toString().take(8)}",
            name = "${lightType.label} Light $count",
            kind = ObjectKind3D.LIGHT,
            transform = Transform3D(locX = cam.targetX + 2.5, locY = cam.targetY + 4.0, locZ = cam.targetZ + 2.5),
            lightProps = LightProperties3D(lightType = lightType)
        )
        mutateProject(statusMsg = "Added ${lightType.label} Light") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + obj))
        }
        _ui3D.update { it.copy(selectedObjectIds = setOf(obj.id), primarySelectedObjectId = obj.id) }
    }

    fun addCamera3D() {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val count = (_shell.value.project?.state3D?.objects?.count { it.kind == ObjectKind3D.CAMERA } ?: 0) + 1
        val obj = SceneObject3D(
            id = "cam_${UUID.randomUUID().toString().take(8)}",
            name = "Camera $count",
            kind = ObjectKind3D.CAMERA,
            transform = Transform3D(locX = cam.targetX, locY = cam.targetY + 2.0, locZ = cam.targetZ + 6.0),
            cameraProps = CameraObjectProperties3D()
        )
        mutateProject(statusMsg = "Added Camera") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + obj))
        }
        _ui3D.update { it.copy(selectedObjectIds = setOf(obj.id), primarySelectedObjectId = obj.id) }
    }

    fun selectObject3D(id: String, multiSelect: Boolean = false) {
        _ui3D.update {
            if (multiSelect) {
                if (id in it.selectedObjectIds) {
                    val next = it.selectedObjectIds - id
                    val nextPrimary = if (it.primarySelectedObjectId == id) next.lastOrNull() else it.primarySelectedObjectId
                    it.copy(selectedObjectIds = next, primarySelectedObjectId = nextPrimary)
                } else {
                    it.copy(selectedObjectIds = it.selectedObjectIds + id, primarySelectedObjectId = id)
                }
            } else {
                it.copy(selectedObjectIds = setOf(id), primarySelectedObjectId = id)
            }
        }
        _renderTick.value++
    }

    fun clearSelection3D() {
        _ui3D.update { it.copy(selectedObjectIds = emptySet(), primarySelectedObjectId = null, mode = Mode3D.OBJECT) }
        _renderTick.value++
    }

    fun selectObjectAtTap3D(tapX: Float, tapY: Float, viewW: Float, viewH: Float) {
        val scene = _shell.value.project?.state3D ?: return
        val ui = _ui3D.value
        if (ui.precisionController.enabled && ui.mode != Mode3D.OBJECT) return
        if (ui.mode == Mode3D.SKELETON || ui.mode == Mode3D.RIGGING) {
            if (ui.mode == Mode3D.SKELETON && ui.skeletonSubMode == "EDIT" && ui.tapToPlaceBoneMode) {
                val targetArm = resolveTargetArmatureFromList(scene.objects) ?: run {
                    createEmptyArmature("Armature")
                    _shell.value.project?.state3D?.objects?.let { resolveTargetArmatureFromList(it) }
                }
                if (targetArm != null) {
                    val curScene = _shell.value.project?.state3D ?: scene
                    val placed = Workspace3DRigController.placeOrExtendBoneAtTap(
                        armObj = targetArm,
                        allObjects = curScene.objects,
                        cam = _liveCamera3D.value,
                        origin = _worldTelemetry.value.worldOrigin,
                        maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
                        tapX = tapX,
                        tapY = tapY,
                        viewW = viewW,
                        viewH = viewH
                    )
                    updateObjectById3D(placed.id, "Placed Bone in Viewport") { placed }
                    _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
                    return
                }
            }
            val boneHit = Workspace3DRigController.pickBoneTap(
                scene = scene,
                ui3D = ui,
                cam = _liveCamera3D.value,
                origin = _worldTelemetry.value.worldOrigin,
                maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
                tapX = tapX,
                tapY = tapY,
                viewW = viewW,
                viewH = viewH
            )
            if (boneHit != null) {
                selectBoneInArmature(boneHit.armatureObjectId, boneHit.boneId)
                return
            }
            // In Skeleton/Rigging mode, tapping empty/weight area can paint a dab if Weight Paint is ON
            if (ui.mode == Mode3D.RIGGING && ui.weightPaintMode) {
                val targetMesh = resolvePrimaryRiggedMesh(scene.objects)
                if (targetMesh != null) {
                    val armObj = scene.objects.firstOrNull { it.id == targetMesh.rigBinding?.armatureObjectId }
                        ?: resolveTargetArmatureFromList(scene.objects)
                    val painted = Workspace3DRigController.applyWeightPaintDrag(
                        meshObj = targetMesh,
                        armatureObj = armObj,
                        allObjects = scene.objects,
                        cam = _liveCamera3D.value,
                        origin = _worldTelemetry.value.worldOrigin,
                        maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
                        pointerX = tapX,
                        pointerY = tapY,
                        viewW = viewW,
                        viewH = viewH,
                        ui = ui
                    )
                    if (painted != null) {
                        updateObjectById3D(painted.id, "Painted weight on ${boneHit?.boneName ?: "bone"}") { painted }
                    }
                }
            }
            return
        }

        if (ui.mode == Mode3D.TEXTURE_PAINT) {
            onTexturePaintTap3D(tapX, tapY, viewW, viewH)
            return
        }

        val outcome = Workspace3DPhase2Controller.pickViewportTap(
            scene = scene,
            ui3D = ui,
            cam = _liveCamera3D.value,
            origin = _worldTelemetry.value.worldOrigin,
            maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
            tapX = tapX,
            tapY = tapY,
            viewW = viewW,
            viewH = viewH
        )
        when (outcome) {
            is ViewportTapOutcome.SelectedCurvePoint -> {
                _ui3D.update { it.copy(selectedCurvePointIdx = outcome.pointIndex) }
                _shell.update { it.copy(statusHint = "Selected curve point #${outcome.pointIndex + 1}") }
                _renderTick.value++
            }
            is ViewportTapOutcome.SelectedMeshElements -> {
                _ui3D.update { st ->
                    val s = outcome.selection
                    st.copy(
                        selectedVertices = s.vertices,
                        selectedEdges = s.edges,
                        selectedFaces = s.faces
                    )
                }
                _renderTick.value++
            }
            is ViewportTapOutcome.SelectedObject -> {
                selectObject3D(outcome.objectId, multiSelect = false)
            }
            ViewportTapOutcome.None -> Unit
        }
    }

    fun onBoxSelectComplete3D(minX: Float, minY: Float, maxX: Float, maxY: Float, viewW: Float, viewH: Float) {
        val scene = _shell.value.project?.state3D ?: return
        val hit = Workspace3DPhase2Controller.boxSelectInEditMode(
            scene = scene,
            ui3D = _ui3D.value,
            cam = _liveCamera3D.value,
            origin = _worldTelemetry.value.worldOrigin,
            maxRenderDist = _worldTelemetry.value.adaptiveRenderDistanceMeters,
            minX = minX, minY = minY, maxX = maxX, maxY = maxY,
            viewW = viewW, viewH = viewH
        )
        _ui3D.update {
            it.copy(
                selectedVertices = hit.vertices,
                selectedEdges = hit.edges,
                selectedFaces = hit.faces
            )
        }
        val count = hit.vertices.size + hit.edges.size + hit.faces.size
        _shell.update { it.copy(statusHint = "Box selected $count element(s)") }
        _renderTick.value++
    }

    fun onViewportDragAction3D(
        dxPx: Float,
        dyPx: Float,
        pointerX: Float,
        pointerY: Float,
        viewW: Float,
        viewH: Float,
        phase: Int // 0=start, 1=move, 2=end
    ) {
        if (_ui3D.value.mode == Mode3D.TEXTURE_PAINT) {
            if (phase == 0) notifyInteraction3D(250L)
            onTexturePaintDrag3D(pointerX, pointerY, viewW, viewH, phase)
            if (phase == 2) finishInteractiveEdit3D()
            return
        }
        if (phase == 2) {
            finishInteractiveEdit3D()
            return
        }
        if (phase == 0) {
            notifyInteraction3D(250L)
            return
        }
        val scene = _shell.value.project?.state3D ?: return
        val ui = _ui3D.value
        val cam = _liveCamera3D.value
        val origin = _worldTelemetry.value.worldOrigin
        val maxDist = _worldTelemetry.value.adaptiveRenderDistanceMeters
        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxDist, viewW, viewH)

        when (ui.mode) {
            Mode3D.SCULPT -> {
                val activeId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull() ?: return
                val obj = scene.objects.firstOrNull { it.id == activeId }
                    ?: scene.objects.firstOrNull { it.id in ui.selectedObjectIds }
                    ?: return
                val updated = Workspace3DPhase2Controller.applySculptDrag(
                    obj, scene.objects, cam, origin, maxDist, dxPx, dyPx, pointerX, pointerY, viewW, viewH, ui
                ) ?: return
                updateObjectById3D(obj.id, "${ui.activeSculptBrush.label} Sculpt", isContinuous = true) { updated }
            }
            Mode3D.SKELETON -> {
                val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
                val updated = Workspace3DRigController.applySkeletonOrPoseDrag(
                    armObj, scene.objects, cam, origin, maxDist, dxPx, dyPx, viewW, viewH, ui
                ) ?: return
                updateObjectById3D(armObj.id, if (ui.skeletonSubMode == "EDIT") "Edit Bone" else "Test Pose", isContinuous = true) { updated }
            }
            Mode3D.RIGGING -> {
                if (ui.weightPaintMode) {
                    val targetMesh = resolvePrimaryRiggedMesh(scene.objects) ?: return
                    val armObj = scene.objects.firstOrNull { it.id == targetMesh.rigBinding?.armatureObjectId }
                        ?: resolveTargetArmatureFromList(scene.objects)
                    val updated = Workspace3DRigController.applyWeightPaintDrag(
                        targetMesh, armObj, scene.objects, cam, origin, maxDist, pointerX, pointerY, viewW, viewH, ui
                    ) ?: return
                    updateObjectById3D(targetMesh.id, "${ui.weightPaintTool.label} Weight Paint", isContinuous = true) { updated }
                } else {
                    val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
                    val updated = Workspace3DRigController.applySkeletonOrPoseDrag(
                        armObj, scene.objects, cam, origin, maxDist, dxPx, dyPx, viewW, viewH, ui
                    ) ?: return
                    updateObjectById3D(armObj.id, "Rig Pose Test", isContinuous = true) { updated }
                }
            }
            Mode3D.EDIT -> {
                val activeId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull() ?: return
                val obj = scene.objects.firstOrNull { it.id == activeId }
                    ?: scene.objects.firstOrNull { it.id in ui.selectedObjectIds }
                    ?: return
                val updated = Workspace3DPhase2Controller.applyEditDrag(
                    obj, scene.objects, cam, origin, maxDist, dxPx, dyPx, viewW, viewH, ui
                ) ?: return
                updateObjectById3D(obj.id, "Edit Transform", isContinuous = true) { updated }
            }
            Mode3D.UV_EDIT -> {
                // Dragging directly on the 3D pane in UV Edit mode orbits camera cleanly; UV drag edits live in UvEditorPane
            }
            Mode3D.TEXTURE_PAINT -> Unit
            Mode3D.OBJECT, Mode3D.ANIMATE -> {
                if (!ui.objectMoveMode && ui.transformTool == TransformTool3D.SELECT) return
                val tool = if (ui.transformTool == TransformTool3D.SELECT) TransformTool3D.MOVE else ui.transformTool
                val step = (cam.distance * 0.0024).coerceIn(0.002, 50.0)
                val deltaWorld = mats.camRight * (dxPx * step.toFloat()) - mats.camUp * (dyPx * step.toFloat())
                val ax = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) deltaWorld.x.toDouble() else 0.0
                val ay = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) deltaWorld.y.toDouble() else 0.0
                val az = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) deltaWorld.z.toDouble() else 0.0
                updateSelectedObjects3D("${tool.label} Object", isContinuous = true) { obj ->
                    val t = obj.transform
                    val nextT = when (tool) {
                        TransformTool3D.MOVE, TransformTool3D.SELECT -> t.copy(
                            locX = t.locX + ax, locY = t.locY + ay, locZ = t.locZ + az
                        )
                        TransformTool3D.ROTATE -> t.copy(
                            rotX = t.rotX + (if (ui.axisConstraint == AxisConstraint3D.X) -dyPx * 0.45f else 0f),
                            rotY = t.rotY + (if (ui.axisConstraint == AxisConstraint3D.Y || ui.axisConstraint == AxisConstraint3D.ALL) dxPx * 0.45f else 0f),
                            rotZ = t.rotZ + (if (ui.axisConstraint == AxisConstraint3D.Z) -dyPx * 0.45f else 0f)
                        )
                        TransformTool3D.SCALE -> {
                            val f = (1.0 + (dxPx - dyPx) * 0.004).coerceIn(0.2, 5.0)
                            t.copy(
                                scaleX = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) (t.scaleX * f).coerceAtLeast(0.01) else t.scaleX,
                                scaleY = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) (t.scaleY * f).coerceAtLeast(0.01) else t.scaleY,
                                scaleZ = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) (t.scaleZ * f).coerceAtLeast(0.01) else t.scaleZ
                            )
                        }
                    }
                    obj.copy(transform = nextT)
                }
            }
        }
    }

    fun orbitCamera3D(dx: Float, dy: Float, sensitivity: Float = 1.0f, invertY: Boolean = false) {
        val mult = sensitivity * 0.35f
        val ySign = if (invertY) -1f else 1f
        _liveCamera3D.update { cam ->
            cam.copy(
                yawDeg = (cam.yawDeg - dx * mult) % 360f,
                pitchDeg = (cam.pitchDeg + dy * mult * ySign).coerceIn(-85f, 85f)
            )
        }
    }

    fun panCamera3D(dx: Float, dy: Float) {
        _liveCamera3D.update { cam ->
            val yawRad = Math.toRadians(cam.yawDeg.toDouble())
            val scale = cam.distance * 0.0022
            val rightX = kotlin.math.cos(yawRad)
            val rightZ = -kotlin.math.sin(yawRad)
            cam.copy(
                targetX = cam.targetX - dx * scale * rightX,
                targetY = cam.targetY + dy * scale,
                targetZ = cam.targetZ - dx * scale * rightZ
            )
        }
    }

    fun zoomCamera3D(factor: Float) {
        val safeFactor = factor.coerceIn(0.25f, 4.0f).toDouble()
        val maxCamDist = maxOf(_worldTelemetry.value.adaptiveRenderDistanceMeters * 4.0, 500_000.0)
        _liveCamera3D.update { cam ->
            cam.copy(
                distance = (cam.distance / safeFactor).coerceIn(0.1, maxCamDist),
                orthoScale = (cam.orthoScale / safeFactor).coerceIn(0.05, maxCamDist * 0.6)
            )
        }
    }

    fun setCameraPreset3D(preset: AxisViewPreset) {
        val (yaw, pitch) = when (preset) {
            AxisViewPreset.FRONT -> 0f to 0f
            AxisViewPreset.BACK -> 180f to 0f
            AxisViewPreset.RIGHT -> 90f to 0f
            AxisViewPreset.LEFT -> -90f to 0f
            AxisViewPreset.TOP -> 0f to 84f
            AxisViewPreset.BOTTOM -> 0f to -84f
        }
        mutateProject(recordUndo = false, statusMsg = "${preset.label} View") { doc ->
            doc.copy(state3D = doc.state3D.copy(camera = doc.state3D.camera.copy(yawDeg = yaw, pitchDeg = pitch)))
        }
    }

    fun focusSelected3D() {
        val selId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull()
        val scene = _shell.value.project?.state3D ?: return
        val obj = scene.objects.firstOrNull { it.id == selId }
        if (obj != null) {
            val radius = PrimitiveMeshGenerator.estimateBoundingRadius(obj)
            val focusDist = (radius * 3.2).coerceAtLeast(2.5)
            mutateProject(recordUndo = false, statusMsg = "Focused ${obj.name}") { doc ->
                doc.copy(
                    state3D = doc.state3D.copy(
                        camera = doc.state3D.camera.copy(
                            targetX = obj.transform.locX,
                            targetY = obj.transform.locY,
                            targetZ = obj.transform.locZ,
                            distance = focusDist,
                            orthoScale = focusDist * 0.65
                        )
                    )
                )
            }
        } else {
            frameAll3D()
        }
    }

    fun frameAll3D() {
        mutateProject(recordUndo = false, statusMsg = "Framed all objects") { doc ->
            val objs = doc.state3D.objects.filter { it.isVisible }
            if (objs.isEmpty()) {
                doc.copy(state3D = doc.state3D.copy(camera = Camera3DState(projection = doc.state3D.camera.projection)))
            } else {
                var minX = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY
                var minY = Double.POSITIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
                var minZ = Double.POSITIVE_INFINITY; var maxZ = Double.NEGATIVE_INFINITY
                for (o in objs) {
                    val r = PrimitiveMeshGenerator.estimateBoundingRadius(o)
                    minX = minOf(minX, o.transform.locX - r); maxX = maxOf(maxX, o.transform.locX + r)
                    minY = minOf(minY, o.transform.locY - r); maxY = maxOf(maxY, o.transform.locY + r)
                    minZ = minOf(minZ, o.transform.locZ - r); maxZ = maxOf(maxZ, o.transform.locZ + r)
                }
                val cx = (minX + maxX) * 0.5
                val cy = (minY + maxY) * 0.5
                val cz = (minZ + maxZ) * 0.5
                val span = sqrt((maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) + (maxZ - minZ) * (maxZ - minZ))
                val fitDist = (span * 1.45).coerceAtLeast(6.5)
                doc.copy(
                    state3D = doc.state3D.copy(
                        camera = doc.state3D.camera.copy(
                            targetX = cx,
                            targetY = cy,
                            targetZ = cz,
                            distance = fitDist,
                            orthoScale = fitDist * 0.65
                        )
                    )
                )
            }
        }
    }

    fun updateSelectedObjects3D(
        status: String = "",
        isContinuous: Boolean = false,
        fn: (SceneObject3D) -> SceneObject3D
    ) {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.isEmpty()) return
        if (isContinuous) notifyInteraction3D()
        mutateProject(isContinuous = isContinuous, statusMsg = status) { doc ->
            val before = doc.state3D
            val after = before.copy(
                objects = before.objects.map { if (it.id in sel && !it.isLocked) fn(it) else it }
            )
            val withAutoKey = Workspace3DPhase6AnimationController.autoKeyDifferencesIfEnabled(before, after, sel)
            doc.copy(state3D = withAutoKey)
        }
    }

    fun updateObjectById3D(
        id: String,
        status: String = "",
        isContinuous: Boolean = false,
        fn: (SceneObject3D) -> SceneObject3D
    ) {
        if (isContinuous) notifyInteraction3D()
        mutateProject(isContinuous = isContinuous, statusMsg = status) { doc ->
            val before = doc.state3D
            val after = before.copy(objects = before.objects.map { if (it.id == id) fn(it) else it })
            val withAutoKey = Workspace3DPhase6AnimationController.autoKeyDifferencesIfEnabled(before, after, setOf(id))
            doc.copy(state3D = withAutoKey)
        }
    }

    fun renameObject3D(id: String, newName: String) {
        val trimmed = newName.trim().take(48)
        if (trimmed.isEmpty()) return
        updateObjectById3D(id, "Renamed to $trimmed") { obj ->
            if (obj.name == trimmed) obj else obj.copy(name = trimmed)
        }
    }

    fun duplicateSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.isEmpty()) return
        val newIds = mutableSetOf<String>()
        mutateProject(statusMsg = "Duplicated selection") { doc ->
            val copies = doc.state3D.objects.filter { it.id in sel }.map { src ->
                val nid = "obj_${UUID.randomUUID().toString().take(8)}"
                newIds += nid
                val step = maxOf(1.2, PrimitiveMeshGenerator.estimateBoundingRadius(src) * 1.2)
                src.copy(
                    id = nid,
                    name = "${src.name} Copy",
                    transform = src.transform.copy(locX = src.transform.locX + step)
                )
            }
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + copies))
        }
        _ui3D.update { it.copy(selectedObjectIds = newIds, primarySelectedObjectId = newIds.firstOrNull()) }
    }

    fun groupSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.size < 2) return
        val groupId = "grp_${UUID.randomUUID().toString().take(8)}"
        mutateProject(statusMsg = "Grouped ${sel.size} objects") { doc ->
            val groupObj = SceneObject3D(
                id = groupId,
                name = "Group (${sel.size})",
                kind = ObjectKind3D.EMPTY
            )
            val updated = doc.state3D.objects.map { if (it.id in sel) it.copy(parentId = groupId) else it }
            doc.copy(state3D = doc.state3D.copy(objects = updated + groupObj))
        }
        _ui3D.update { it.copy(selectedObjectIds = setOf(groupId), primarySelectedObjectId = groupId) }
    }

    fun alignSelectedToOrigin3D() {
        val origin = _worldTelemetry.value.worldOrigin
        updateSelectedObjects3D("Aligned selection to origin") { obj ->
            obj.copy(transform = obj.transform.copy(locX = origin.x, locZ = origin.z))
        }
    }

    fun deleteSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.isEmpty()) return
        mutateProject(statusMsg = "Deleted ${sel.size} object(s)") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.filterNot { it.id in sel },
                    keyframes = doc.state3D.keyframes.filterNot { it.objectId in sel }
                )
            )
        }
        _ui3D.update { it.copy(selectedObjectIds = emptySet(), primarySelectedObjectId = null, mode = Mode3D.OBJECT) }
    }

    fun update3DScene(status: String = "", fn: (Workspace3DDocument) -> Workspace3DDocument) {
        mutateProject(statusMsg = status) { it.copy(state3D = fn(it.state3D)) }
    }

    // Materials (S-11)
    fun createMaterialAndAssign() {
        val selId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull()
        val count = (_shell.value.project?.state3D?.materials?.size ?: 0) + 1
        val mat = MaterialSlot3D(
            id = "mat_${UUID.randomUUID().toString().take(8)}",
            name = "Material $count",
            baseColorArgb = listOf(0xFF38BDF8, 0xFFF472B6, 0xFF34D399, 0xFFFBBF24, 0xFFA78BFA)[(count - 1) % 5]
        )
        mutateProject(statusMsg = "Created ${mat.name}") { doc ->
            val nextMats = doc.state3D.materials + mat
            val selSet = _ui3D.value.selectedObjectIds
            val nextObjs = if (selSet.isNotEmpty()) {
                doc.state3D.objects.map { if (it.id in selSet || it.id == selId) it.copy(materialId = mat.id) else it }
            } else doc.state3D.objects
            doc.copy(state3D = doc.state3D.copy(materials = nextMats, objects = nextObjs))
        }
    }

    fun updateMaterial(matId: String, isContinuous: Boolean = false, fn: (MaterialSlot3D) -> MaterialSlot3D) {
        if (isContinuous) notifyInteraction3D()
        mutateProject(isContinuous = isContinuous, statusMsg = "Updated material") { doc ->
            doc.copy(state3D = doc.state3D.copy(materials = doc.state3D.materials.map { if (it.id == matId) fn(it) else it }))
        }
    }

    fun duplicateMaterial(matId: String) {
        mutateProject(statusMsg = "Duplicated material") { doc ->
            val src = doc.state3D.materials.firstOrNull { it.id == matId } ?: return@mutateProject doc
            val copy = src.copy(id = "mat_${UUID.randomUUID().toString().take(8)}", name = "${src.name} Copy")
            doc.copy(state3D = doc.state3D.copy(materials = doc.state3D.materials + copy))
        }
    }

    // Modifiers (Part 11 — Non-Destructive Stack & Bake)
    fun addModifier3D(type: ModifierType) {
        val scene = _shell.value.project?.state3D
        val sel = _ui3D.value.selectedObjectIds
        val otherMesh = scene?.objects?.firstOrNull { it.id !in sel && it.kind == ObjectKind3D.MESH }
        val mod = Modifier3D(
            id = "mod_${UUID.randomUUID().toString().take(8)}",
            type = type,
            paramInt = when (type) {
                ModifierType.ARRAY -> 3
                ModifierType.REMESH -> 14
                ModifierType.SUBDIVISION -> 1
                else -> 2
            },
            paramFloat = when (type) {
                ModifierType.DECIMATE -> 0.5f
                ModifierType.ARRAY -> 1.1f
                ModifierType.SOLIDIFY -> 0.08f
                ModifierType.BEVEL -> 0.10f
                ModifierType.MIRROR -> 0.0f
                else -> 0.25f
            },
            paramFloat2 = if (type == ModifierType.BEVEL) 0.5f else 0.0f,
            targetObjectId = if (type == ModifierType.BOOLEAN || type == ModifierType.SHRINKWRAP) otherMesh?.id else null,
            mode = if (type == ModifierType.BOOLEAN) "DIFFERENCE" else if (type == ModifierType.SIMPLE_DEFORM) "TWIST" else ""
        )
        updateSelectedObjects3D("Added ${type.label} modifier") { obj ->
            obj.copy(modifiers = obj.modifiers + mod)
        }
    }

    fun toggleModifierEnabled3D(modId: String) {
        updateSelectedObjects3D("Toggled modifier") { obj ->
            obj.copy(modifiers = obj.modifiers.map { if (it.id == modId) it.copy(enabled = !it.enabled) else it })
        }
    }

    fun updateModifier3D(modId: String, fn: (Modifier3D) -> Modifier3D) {
        updateSelectedObjects3D("Updated modifier") { obj ->
            obj.copy(modifiers = obj.modifiers.map { if (it.id == modId) fn(it) else it })
        }
    }

    fun moveModifier3D(modId: String, up: Boolean) {
        updateSelectedObjects3D("Reordered modifier") { obj ->
            val list = obj.modifiers.toMutableList()
            val idx = list.indexOfFirst { it.id == modId }
            val target = if (up) idx - 1 else idx + 1
            if (idx >= 0 && target in list.indices) {
                val item = list.removeAt(idx)
                list.add(target, item)
            }
            obj.copy(modifiers = list)
        }
    }

    fun applyOrRemoveModifier3D(modId: String, apply: Boolean) {
        if (!apply) {
            updateSelectedObjects3D("Removed modifier") { obj ->
                obj.copy(modifiers = obj.modifiers.filterNot { it.id == modId })
            }
            return
        }
        val allObjects = _shell.value.project?.state3D?.objects.orEmpty()
        val sel = _ui3D.value.selectedObjectIds
        val targets = allObjects.filter { it.id in sel && it.modifiers.any { m -> m.id == modId } }
        if (targets.isEmpty()) return
        val byId = allObjects.associateBy { it.id }
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Baking modifier…") }
        geomBackgroundJob = viewModelScope.launch {
            val bakedById = withContext(Dispatchers.Default) {
                val out = HashMap<String, SceneObject3D>(targets.size)
                for (obj in targets) {
                    if (!isActive) throw CancellationException()
                    val mod = obj.modifiers.firstOrNull { it.id == modId } ?: continue
                    val base = EditableMesh.fromSceneObject(obj)
                    val baked = ModifierEngine.applySingleModifier(base, mod.copy(enabled = true), obj, { byId[it] })
                    val custom = baked.toCustomMeshData(
                        meshId = obj.customMesh?.meshId ?: "mod_${obj.id}",
                        summaryOverride = "Baked ${mod.type.label}"
                    )
                    out[obj.id] = obj.copy(
                        kind = ObjectKind3D.MESH,
                        primitiveType = null,
                        curveData = null,
                        customMesh = custom,
                        modifiers = obj.modifiers.filterNot { it.id == modId }
                    )
                }
                out
            }
            if (!isActive || bakedById.isEmpty()) return@launch
            mutateProject(statusMsg = "Applied modifier to mesh") { doc ->
                doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { bakedById[it.id] ?: it }))
            }
        }
    }

    // Edit & Sculpt Mode Actions
    fun setEditSelectionMode(mode: EditSelectionMode) {
        _ui3D.update { it.copy(editSelectionMode = mode) }
        _renderTick.value++
    }

    fun setEditSymmetry(x: Boolean = _ui3D.value.mirrorX, y: Boolean = _ui3D.value.mirrorY, z: Boolean = _ui3D.value.mirrorZ) {
        _ui3D.update { it.copy(mirrorX = x, mirrorY = y, mirrorZ = z) }
    }

    fun setProportionalEditing(enabled: Boolean, radius: Float = _ui3D.value.proportionalRadius) {
        _ui3D.update { it.copy(proportionalEditing = enabled, proportionalRadius = radius) }
    }

    fun toggleSelectionMagnifier() {
        _ui3D.update { it.copy(selectionMagnifier = !it.selectionMagnifier) }
    }

    fun updateEditToolParams(amount: Float? = null, segments: Int? = null, bevelProfile: Float? = null) {
        _ui3D.update {
            it.copy(
                editAmount = amount?.coerceIn(-1.5f, 2.5f) ?: it.editAmount,
                editSegments = segments?.coerceIn(1, 8) ?: it.editSegments,
                bevelProfile = bevelProfile?.coerceIn(0.05f, 1.0f) ?: it.bevelProfile
            )
        }
    }

    fun toggleBoxSelectMode3D() {
        _ui3D.update { it.copy(boxSelectMode = !it.boxSelectMode) }
        _shell.update { it.copy(statusHint = "Box Select: ${if (_ui3D.value.boxSelectMode) "ON (drag marquee)" else "OFF"}") }
    }

    private fun primaryMeshForEdit3D(scene: Workspace3DDocument): SceneObject3D? {
        val ui = _ui3D.value
        val activeId = ui.primarySelectedObjectId
        return activeId?.let { aid -> scene.objects.firstOrNull { it.id == aid && it.kind == ObjectKind3D.MESH } }
            ?: scene.objects.firstOrNull { it.id in ui.selectedObjectIds && it.kind == ObjectKind3D.MESH }
    }

    fun selectAllComponents3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        _ui3D.update {
            it.copy(
                selectedVertices = mesh.vertices.indices.toSet(),
                selectedEdges = mesh.uniqueEdges().toSet(),
                selectedFaces = mesh.faces.indices.toSet()
            )
        }
        _shell.update { it.copy(statusHint = "Selected all (${mesh.vertices.size}v / ${mesh.faces.size}f)") }
        _renderTick.value++
    }

    fun selectEdgeLoop3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val sel = MeshSelectionSet(_ui3D.value.selectedVertices, _ui3D.value.selectedEdges, _ui3D.value.selectedFaces)
        val seedEdge = sel.resolvedEdges(mesh, _ui3D.value.editSelectionMode).firstOrNull() ?: mesh.uniqueEdges().firstOrNull() ?: return
        val loop = MeshSelectionEngine.selectEdgeLoop(mesh, seedEdge)
        _ui3D.update { it.copy(editSelectionMode = EditSelectionMode.EDGE, selectedEdges = loop) }
        _shell.update { it.copy(statusHint = "Selected edge loop (${loop.size} edges)") }
        _renderTick.value++
    }

    fun selectEdgeRing3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val sel = MeshSelectionSet(_ui3D.value.selectedVertices, _ui3D.value.selectedEdges, _ui3D.value.selectedFaces)
        val seedEdge = sel.resolvedEdges(mesh, _ui3D.value.editSelectionMode).firstOrNull() ?: mesh.uniqueEdges().firstOrNull() ?: return
        val ring = MeshSelectionEngine.selectEdgeRing(mesh, seedEdge)
        _ui3D.update { it.copy(editSelectionMode = EditSelectionMode.EDGE, selectedEdges = ring) }
        _shell.update { it.copy(statusHint = "Selected edge ring (${ring.size} edges)") }
        _renderTick.value++
    }

    fun selectLinked3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val sel = MeshSelectionSet(_ui3D.value.selectedVertices, _ui3D.value.selectedEdges, _ui3D.value.selectedFaces)
        val seedV = sel.resolvedVertices(mesh, _ui3D.value.editSelectionMode).ifEmpty { setOf(0) }
        val linkedV = MeshSelectionEngine.selectLinked(mesh, seedV)
        val linkedFaces = mesh.faces.indices.filter { fi -> mesh.faces[fi].all { it in linkedV } }.toSet()
        _ui3D.update { it.copy(selectedVertices = linkedV, selectedFaces = linkedFaces) }
        _shell.update { it.copy(statusHint = "Selected linked (${linkedV.size} verts)") }
        _renderTick.value++
    }

    fun growSelection3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val cur = MeshSelectionSet(_ui3D.value.selectedVertices, _ui3D.value.selectedEdges, _ui3D.value.selectedFaces)
        val next = MeshSelectionEngine.growSelection(mesh, cur, _ui3D.value.editSelectionMode)
        _ui3D.update { it.copy(selectedVertices = next.vertices, selectedEdges = next.edges, selectedFaces = next.faces) }
        _renderTick.value++
    }

    fun shrinkSelection3D() {
        val scene = _shell.value.project?.state3D ?: return
        val obj = primaryMeshForEdit3D(scene) ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val cur = MeshSelectionSet(_ui3D.value.selectedVertices, _ui3D.value.selectedEdges, _ui3D.value.selectedFaces)
        val next = MeshSelectionEngine.shrinkSelection(mesh, cur, _ui3D.value.editSelectionMode)
        _ui3D.update { it.copy(selectedVertices = next.vertices, selectedEdges = next.edges, selectedFaces = next.faces) }
        _renderTick.value++
    }

    fun triggerEditTool(tool: EditTool3D) {
        _ui3D.update { it.copy(activeEditTool = tool) }
        val scene = _shell.value.project?.state3D ?: return
        val sel = _ui3D.value.selectedObjectIds
        val targetObjs = scene.objects.filter { it.id in sel && !it.isLocked && it.kind == ObjectKind3D.MESH }
        if (targetObjs.isEmpty()) {
            _shell.update { it.copy(statusHint = "Select a mesh object first") }
            return
        }
        val ui = _ui3D.value
        val spawned = ArrayList<SceneObject3D>()
        var lastOutcome: EditToolOutcome? = null

        mutateProject(statusMsg = "${tool.label} completed") { doc ->
            val updated = doc.state3D.objects.map { obj ->
                if (obj.id in sel && !obj.isLocked && obj.kind == ObjectKind3D.MESH) {
                    val outcome = Workspace3DPhase2Controller.applyEditToolToObject(obj, tool, ui)
                    outcome.spawnedObject?.let { spawned.add(it) }
                    lastOutcome = outcome
                    outcome.updatedObject
                } else obj
            }
            doc.copy(state3D = doc.state3D.copy(objects = updated + spawned))
        }
        lastOutcome?.let { out ->
            _ui3D.update {
                it.copy(
                    selectedVertices = out.nextSelection.vertices,
                    selectedEdges = out.nextSelection.edges,
                    selectedFaces = out.nextSelection.faces
                )
            }
            _shell.update { it.copy(statusHint = out.statusMessage) }
        }
    }

    fun selectSculptBrush(brush: SculptBrushType) {
        _ui3D.update { it.copy(activeSculptBrush = brush) }
        _shell.update { it.copy(statusHint = "Sculpt Brush: ${brush.label}") }
    }

    fun updateSculptSettings(
        size: Float? = null,
        strength: Float? = null,
        symX: Boolean? = null,
        symY: Boolean? = null,
        symZ: Boolean? = null,
        falloff: SculptFalloffType? = null,
        dyntopo: Boolean? = null,
        dyntopoDetail: Float? = null,
        voxelRes: Int? = null
    ) {
        _ui3D.update {
            it.copy(
                sculptBrushSize = size ?: it.sculptBrushSize,
                sculptBrushStrength = strength ?: it.sculptBrushStrength,
                sculptSymmetryX = symX ?: it.sculptSymmetryX,
                sculptSymmetryY = symY ?: it.sculptSymmetryY,
                sculptSymmetryZ = symZ ?: it.sculptSymmetryZ,
                sculptFalloff = falloff ?: it.sculptFalloff,
                sculptDyntopo = dyntopo ?: it.sculptDyntopo,
                sculptDyntopoDetail = dyntopoDetail ?: it.sculptDyntopoDetail,
                sculptVoxelResolution = voxelRes ?: it.sculptVoxelResolution
            )
        }
    }

    fun applySculptPreviewBump() {
        val ui = _ui3D.value
        updateSelectedObjects3D("Sculpt stroke (${ui.activeSculptBrush.label})") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val mesh = EditableMesh.fromSceneObject(obj)
            if (mesh.vertices.isEmpty()) return@updateSelectedObjects3D obj
            val (_, mx) = mesh.bounds()
            val hitPos = Vec3(0f, mx.y * 0.7f, mx.z * 0.5f)
            val hitNorm = hitPos.normalized()
            val sculpted = SculptEngine.applyBrushStroke(
                mesh = mesh,
                hitPosLocal = hitPos,
                hitNormalLocal = hitNorm,
                strokeDeltaLocal = hitNorm * 0.14f,
                brush = ui.activeSculptBrush,
                radius = ui.sculptBrushSize,
                strength = ui.sculptBrushStrength,
                falloff = ui.sculptFalloff,
                symX = ui.sculptSymmetryX,
                symY = ui.sculptSymmetryY,
                symZ = ui.sculptSymmetryZ,
                dyntopo = ui.sculptDyntopo,
                dyntopoDetail = ui.sculptDyntopoDetail
            )
            obj.copy(
                primitiveType = null,
                customMesh = sculpted.toCustomMeshData(obj.customMesh?.meshId ?: "sculpt_${obj.id}")
            )
        }
    }

    fun applySculptMaskAction(action: String) {
        updateSelectedObjects3D("Sculpt Mask: $action") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val m = EditableMesh.fromSceneObject(obj)
            val next = when (action.uppercase()) {
                "INVERT" -> SculptEngine.invertMask(m)
                "SMOOTH" -> SculptEngine.smoothMask(m)
                else -> SculptEngine.clearMask(m)
            }
            obj.copy(primitiveType = null, customMesh = next.toCustomMeshData(obj.customMesh?.meshId ?: "mask_${obj.id}"))
        }
    }

    fun applySculptVoxelRemesh3D() {
        val res = _ui3D.value.sculptVoxelResolution.coerceIn(8, 24)
        val sel = _ui3D.value.selectedObjectIds
        val objects = _shell.value.project?.state3D?.objects.orEmpty()
        val targets = objects.filter { it.id in sel && it.kind == ObjectKind3D.MESH }
        if (targets.isEmpty()) return
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Voxel Remeshing (${res}^3)…") }
        geomBackgroundJob = viewModelScope.launch {
            val remeshedById = withContext(Dispatchers.Default) {
                val out = HashMap<String, SceneObject3D>(targets.size)
                for (obj in targets) {
                    if (!isActive) throw CancellationException()
                    val m = EditableMesh.fromSceneObject(obj)
                    val remeshed = RetopologyEngine.voxelRemesh(m, resolution = res)
                    out[obj.id] = obj.copy(primitiveType = null, customMesh = remeshed.toCustomMeshData("voxel_${obj.id}"))
                }
                out
            }
            if (!isActive || remeshedById.isEmpty()) return@launch
            mutateProject(statusMsg = "Voxel Remesh (${res}^3)") { doc ->
                doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { remeshedById[it.id] ?: it }))
            }
        }
    }

    // ======================== PHASE 2 OBJECT MOVE MODE, HIERARCHY, BOOLEANS, CURVES & STUDIOS ========================

    fun toggleObjectMoveMode(enabled: Boolean? = null) {
        _ui3D.update { st ->
            val next = enabled ?: !st.objectMoveMode
            val nextTool = when {
                next && st.transformTool == TransformTool3D.SELECT -> TransformTool3D.MOVE
                !next && st.transformTool == TransformTool3D.MOVE -> TransformTool3D.SELECT
                else -> st.transformTool
            }
            val nextBottom = if (next && st.activeBottomOp == BottomOp3D.SELECT) BottomOp3D.MOVE
            else if (!next && st.activeBottomOp == BottomOp3D.MOVE) BottomOp3D.SELECT
            else st.activeBottomOp
            val nextHeader = if (st.mode == Mode3D.OBJECT || st.lastSelectedTool3D == null) SelectedTool3D.MOVE else st.lastSelectedTool3D
            st.copy(
                objectMoveMode = next,
                transformTool = nextTool,
                activeBottomOp = nextBottom,
                lastSelectedTool3D = nextHeader
            )
        }
        val on = _ui3D.value.objectMoveMode
        _shell.update { it.copy(statusHint = if (on) "Move Mode ON — drag viewport to transform object(s)" else "Move Mode OFF — drag viewport to orbit camera") }
    }

    fun setTransformOrientation(orientation: TransformOrientation) {
        _ui3D.update { it.copy(transformOrientation = orientation) }
        _shell.update { it.copy(statusHint = "Orientation: ${orientation.label}") }
    }

    fun parentSelectedToActive3D() {
        val ui = _ui3D.value
        val sel = ui.selectedObjectIds.toList()
        if (sel.size < 2) {
            _shell.update { it.copy(statusHint = "Select at least 2 objects to parent") }
            return
        }
        val parentId = ui.primarySelectedObjectId?.takeIf { it in ui.selectedObjectIds } ?: sel.last()
        val children = sel.filterNot { it == parentId }.toSet()
        mutateProject(statusMsg = "Parented ${children.size} object(s) cleanly") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map {
                if (it.id in children && it.id != parentId) it.copy(parentId = parentId) else it
            }))
        }
    }

    fun unparentSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.isEmpty()) return
        mutateProject(statusMsg = "Cleared parent hierarchy") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map {
                if (it.id in sel) it.copy(parentId = null) else it
            }))
        }
    }

    fun ungroupSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        val scene = _shell.value.project?.state3D ?: return
        val activeId = _ui3D.value.primarySelectedObjectId
        val firstObj = (activeId?.let { id -> scene.objects.firstOrNull { it.id == id && it.id in sel } })
            ?: scene.objects.firstOrNull { it.id in sel }
            ?: return
        if (firstObj.joinedSourceSnapshots.isNotEmpty()) {
            // Restore original independent objects from non-destructive compound snapshot
            val restored = firstObj.joinedSourceSnapshots.mapNotNull { json ->
                runCatching { ProjectJsonCodec.decodeSceneObjectJson(json) }.getOrNull()
            }
            if (restored.isNotEmpty()) {
                mutateProject(statusMsg = "Unjoined compound into ${restored.size} parts") { doc ->
                    doc.copy(state3D = doc.state3D.copy(
                        objects = doc.state3D.objects.filterNot { it.id == firstObj.id } + restored
                    ))
                }
                _ui3D.update {
                    val restoredIds = restored.map { r -> r.id }.toSet()
                    it.copy(selectedObjectIds = restoredIds, primarySelectedObjectId = restored.firstOrNull()?.id)
                }
                return
            }
        }
        mutateProject(statusMsg = "Ungrouped objects") { doc ->
            val nextObjs = doc.state3D.objects.mapNotNull { obj ->
                when {
                    obj.id in sel && obj.kind == ObjectKind3D.EMPTY -> null
                    obj.parentId in sel -> obj.copy(parentId = null)
                    else -> obj
                }
            }
            doc.copy(state3D = doc.state3D.copy(objects = nextObjs))
        }
    }

    fun joinSelected3D(preserveCompound: Boolean = true) {
        val sel = _ui3D.value.selectedObjectIds
        if (sel.size < 2) {
            _shell.update { it.copy(statusHint = "Select 2+ meshes to join") }
            return
        }
        val scene = _shell.value.project?.state3D ?: return
        val targets = scene.objects.filter { it.id in sel && it.kind == ObjectKind3D.MESH }
        if (targets.size < 2) {
            groupSelected3D()
            return
        }
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Joining ${targets.size} meshes…") }
        geomBackgroundJob = viewModelScope.launch {
            val resultObj = withContext(Dispatchers.Default) {
                if (preserveCompound) {
                    val worldMap = HierarchyTransformResolver.resolveAll(scene.objects)
                    val anchor = targets.first()
                    val anchorWt = worldMap[anchor.id]
                    val originZero = Vec3d(0.0, 0.0, 0.0)
                    val mAnchor = FloatArray(16).also {
                        anchorWt?.writeRelativeMatrix(it, originZero) ?: Math3D.identityInto(it)
                    }
                    val invAnchor = Workspace3DPhase2Controller.invert4x4(mAnchor) ?: Math3D.identity()

                    val transformedParts = targets.map { part ->
                        if (!isActive) throw CancellationException()
                        val mPart = FloatArray(16).also {
                            worldMap[part.id]?.writeRelativeMatrix(it, originZero) ?: Math3D.identityInto(it)
                        }
                        val rel = Math3D.multiply(invAnchor, mPart)
                        val em = EditableMesh.fromSceneObject(part)
                        for (i in em.vertices.indices) em.vertices[i] = Workspace3DPhase2Controller.transformPoint(rel, em.vertices[i])
                        em.recomputeNormals()
                        em
                    }
                    val combined = MeshEditingEngine.mergeMeshes(transformedParts)
                    val mergedUv = UVMeshIntegration.mergeUvDataForJoin(
                        targets.mapIndexed { idx, part -> transformedParts[idx] to part.uvData },
                        combined
                    )
                    val combinedCustomBase = combined.toCustomMeshData("joined_${UUID.randomUUID().toString().take(6)}")
                    val combinedCustom = mergedUv?.activeMap?.let {
                        combinedCustomBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(combined, it))
                    } ?: combinedCustomBase
                    val snapshots = targets.map { ProjectJsonCodec.encodeSceneObjectJson(it) }
                    anchor.copy(
                        id = "joined_${UUID.randomUUID().toString().take(8)}",
                        name = "${anchor.name} +${targets.size - 1}",
                        primitiveType = null,
                        customMesh = combinedCustom,
                        isCompoundGroup = true,
                        joinedSourceSnapshots = snapshots,
                        uvData = mergedUv
                    )
                } else {
                    val meshes = targets.map {
                        if (!isActive) throw CancellationException()
                        EditableMesh.fromSceneObject(it)
                    }
                    val merged = MeshEditingEngine.mergeMeshes(meshes)
                    val mergedUv = UVMeshIntegration.mergeUvDataForJoin(
                        targets.mapIndexed { idx, part -> meshes[idx] to part.uvData },
                        merged
                    )
                    val mergedCustomBase = merged.toCustomMeshData("merged_${UUID.randomUUID().toString().take(6)}")
                    val mergedCustom = mergedUv?.activeMap?.let {
                        mergedCustomBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(merged, it))
                    } ?: mergedCustomBase
                    targets.first().copy(
                        id = "merged_${UUID.randomUUID().toString().take(8)}",
                        name = "${targets.first().name} Merged",
                        primitiveType = null,
                        customMesh = mergedCustom,
                        uvData = mergedUv
                    )
                }
            }
            if (!isActive) return@launch
            val msg = if (preserveCompound) {
                "Joined ${targets.size} meshes (non-destructive snapshots saved)"
            } else {
                "Merged ${targets.size} meshes"
            }
            mutateProject(statusMsg = msg) { doc ->
                doc.copy(state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.filterNot { it.id in sel && it.kind == ObjectKind3D.MESH } + resultObj
                ))
            }
            _ui3D.update { it.copy(selectedObjectIds = setOf(resultObj.id), primarySelectedObjectId = resultObj.id) }
        }
    }

    fun separateLooseParts3D() {
        val selId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull() ?: return
        val scene = _shell.value.project?.state3D ?: return
        val src = scene.objects.firstOrNull { it.id == selId && it.kind == ObjectKind3D.MESH } ?: return
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Separating loose parts…") }
        geomBackgroundJob = viewModelScope.launch {
            val created = withContext(Dispatchers.Default) {
                val parts = MeshEditingEngine.separateLooseParts(EditableMesh.fromSceneObject(src))
                if (parts.size <= 1) emptyList()
                else parts.mapIndexed { idx, part ->
                    src.copy(
                        id = "part_${UUID.randomUUID().toString().take(8)}",
                        name = "${src.name}_Part_${idx + 1}",
                        primitiveType = null,
                        customMesh = part.toCustomMeshData("part_${idx}_${UUID.randomUUID().toString().take(6)}"),
                        modifiers = emptyList(),
                        isCompoundGroup = false,
                        joinedSourceSnapshots = emptyList()
                    )
                }
            }
            if (!isActive) return@launch
            if (created.isEmpty()) {
                _shell.update { it.copy(statusHint = "Mesh has only 1 connected component") }
                return@launch
            }
            mutateProject(statusMsg = "Separated into ${created.size} loose parts") { doc ->
                doc.copy(state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.filterNot { it.id == src.id } + created
                ))
            }
            _ui3D.update {
                val ids = created.map { p -> p.id }.toSet()
                it.copy(selectedObjectIds = ids, primarySelectedObjectId = created.firstOrNull()?.id)
            }
        }
    }

    fun toggleIsolateSelected3D() {
        val sel = _ui3D.value.selectedObjectIds
        _ui3D.update { st ->
            val nextIso = if (st.isolatedObjectIds.isNotEmpty() || sel.isEmpty()) emptySet() else sel
            st.copy(isolatedObjectIds = nextIso)
        }
        val iso = _ui3D.value.isolatedObjectIds
        _shell.update { it.copy(statusHint = if (iso.isEmpty()) "Showing all scene objects" else "Isolated ${iso.size} object(s)") }
        _renderTick.value++
    }

    fun setOriginToGeometry3D() {
        updateSelectedObjects3D("Moved origin to geometry center") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val mesh = EditableMesh.fromSceneObject(obj)
            val center = mesh.centerOfBounds()
            if (center.length() < 1e-4f) return@updateSelectedObjects3D obj
            for (i in mesh.vertices.indices) mesh.vertices[i] = mesh.vertices[i] - center
            obj.copy(
                primitiveType = null,
                customMesh = mesh.toCustomMeshData(obj.customMesh?.meshId ?: "orig_${obj.id}"),
                pivotX = 0f, pivotY = 0f, pivotZ = 0f,
                transform = obj.transform.copy(
                    locX = obj.transform.locX + center.x * obj.transform.scaleX,
                    locY = obj.transform.locY + center.y * obj.transform.scaleY,
                    locZ = obj.transform.locZ + center.z * obj.transform.scaleZ
                )
            )
        }
    }

    fun executeBooleanAction3D(targetObjectId: String, op: BooleanOperation) {
        val scene = _shell.value.project?.state3D ?: return
        val primaryId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull() ?: return
        val primary = scene.objects.firstOrNull { it.id == primaryId && it.kind == ObjectKind3D.MESH } ?: return
        val target = scene.objects.firstOrNull { it.id == targetObjectId && it.kind == ObjectKind3D.MESH && it.id != primaryId } ?: return
        geomBackgroundJob?.cancel()
        _shell.update { it.copy(statusHint = "Computing Boolean ${op.label}…") }
        geomBackgroundJob = viewModelScope.launch {
            val resultObj = withContext(Dispatchers.Default) {
                Workspace3DPhase2Controller.executeBoolean(primary, target, scene.objects, op)
            }
            if (!isActive) return@launch
            mutateProject(statusMsg = "Boolean ${op.label}: ${primary.name} / ${target.name}") { doc ->
                doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { if (it.id == primary.id) resultObj else it }))
            }
        }
    }

    fun applyWeightedNormals3D() {
        updateSelectedObjects3D("Applied Face-Weighted Normals") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val wn = BooleanEngine.applyWeightedNormals(EditableMesh.fromSceneObject(obj))
            obj.copy(primitiveType = null, customMesh = wn.toCustomMeshData(obj.customMesh?.meshId ?: "wn_${obj.id}"))
        }
    }

    fun addHardSurfacePanelCutout3D() {
        updateSelectedObjects3D("Carved recessed hard-surface panel cutout") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val m = EditableMesh.fromSceneObject(obj)
            val (mn, mx) = m.bounds()
            val w = ((mx.x - mn.x) * 0.55f).coerceAtLeast(0.2f)
            val h = ((mx.y - mn.y) * 0.35f).coerceAtLeast(0.15f)
            val d = ((mx.z - mn.z) * 0.55f).coerceAtLeast(0.2f)
            val res = BooleanEngine.createPanelCutout(m, center = Vec3(0f, mx.y * 0.85f, 0f), width = w, height = h, depth = d)
            obj.copy(primitiveType = null, customMesh = res.toCustomMeshData("panel_${obj.id}"))
        }
    }

    fun addHardSurfaceFasteners3D() {
        val selFaces = _ui3D.value.selectedFaces
        updateSelectedObjects3D("Placed mechanical hex bolts") { obj ->
            if (obj.kind != ObjectKind3D.MESH) return@updateSelectedObjects3D obj
            val m = EditableMesh.fromSceneObject(obj)
            val bolted = BooleanEngine.placeFastenersOnFaces(m, selFaces, fastenerRadius = 0.06f)
            obj.copy(primitiveType = null, customMesh = bolted.toCustomMeshData("bolts_${obj.id}"))
        }
    }

    fun addProceduralMesh3D(name: String, mesh: EditableMesh) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val obj = SceneObject3D(
            id = "obj_${UUID.randomUUID().toString().take(8)}",
            name = name,
            kind = ObjectKind3D.MESH,
            customMesh = mesh.toCustomMeshData("proc_${UUID.randomUUID().toString().take(8)}"),
            transform = Transform3D(locX = cam.targetX, locY = cam.targetY + 0.5, locZ = cam.targetZ)
        )
        mutateProject(statusMsg = "Created $name") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + obj))
        }
        _ui3D.update { it.copy(selectedObjectIds = setOf(obj.id), primarySelectedObjectId = obj.id) }
    }

    fun createCurveObject3D(splineType: CurveSplineType = CurveSplineType.BEZIER) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val count = (_shell.value.project?.state3D?.objects?.count { it.kind == ObjectKind3D.CURVE } ?: 0) + 1
        val obj = SceneObject3D(
            id = "curve_${UUID.randomUUID().toString().take(8)}",
            name = "${splineType.label} Curve $count",
            kind = ObjectKind3D.CURVE,
            curveData = CurveData(splineType = splineType),
            transform = Transform3D(locX = cam.targetX, locY = cam.targetY + 0.5, locZ = cam.targetZ)
        )
        mutateProject(statusMsg = "Created ${splineType.label} Curve") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + obj))
        }
        _ui3D.update { it.copy(selectedObjectIds = setOf(obj.id), primarySelectedObjectId = obj.id, selectedCurvePointIdx = 0) }
    }

    fun updateSelectedCurve3D(status: String = "Updated Curve", fn: (CurveData) -> CurveData) {
        updateSelectedObjects3D(status) { obj ->
            if (obj.kind != ObjectKind3D.CURVE) obj
            else obj.copy(curveData = fn(obj.curveData ?: CurveData()))
        }
    }

    fun convertSelectedCurveToMesh3D() {
        updateSelectedObjects3D("Converted Curve to Editable Mesh") { obj ->
            val cd = obj.curveData ?: return@updateSelectedObjects3D obj
            val mesh = CurveSplineEngine.toEditableMesh(cd)
            obj.copy(
                kind = ObjectKind3D.MESH,
                curveData = null,
                customMesh = mesh.toCustomMeshData("curve_mesh_${obj.id}")
            )
        }
    }

    fun addGeneratedAssembly3D(title: String, assembly: GeneratedAssembly) {
        mutateProject(statusMsg = "Generated $title (${assembly.objects.size} parts)") { doc ->
            val existingMatIds = doc.state3D.materials.map { it.id }.toSet()
            val newMats = assembly.materials.filter { it.id !in existingMatIds }
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = doc.state3D.objects + assembly.objects,
                    materials = doc.state3D.materials + newMats
                )
            )
        }
        val root = assembly.objects.firstOrNull()
        if (root != null) {
            _ui3D.update { it.copy(selectedObjectIds = setOf(root.id), primarySelectedObjectId = root.id) }
        }
    }

    fun addHumanCharacter3D(scale: Float = 1.0f, includeFingers: Boolean = true, includeClothing: Boolean = true, includeHair: Boolean = true) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val prefix = "char_${UUID.randomUUID().toString().take(6)}"
        val asm = DomainAssetGenerators.generateHumanCharacter(prefix, cam.targetX, cam.targetY, cam.targetZ, scale, includeFingers, includeClothing, includeHair)
        addGeneratedAssembly3D("Human Character", asm)
    }

    fun addHypercarVehicle3D(scale: Float = 1.0f, includeInterior: Boolean = true, paintColorArgb: Long = 0xFFDC2626) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val prefix = "car_${UUID.randomUUID().toString().take(6)}"
        val asm = DomainAssetGenerators.generateSportsHypercar(prefix, cam.targetX, cam.targetY, cam.targetZ, scale, includeInterior, paintColorArgb)
        addGeneratedAssembly3D("Sports Hypercar", asm)
    }

    fun addProceduralTree3D(height: Float = 4.2f, branches: Int = 5) {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val prefix = "tree_${UUID.randomUUID().toString().take(6)}"
        val asm = DomainAssetGenerators.generateProceduralTree(prefix, cam.targetX, cam.targetY, cam.targetZ, height, branches, seed = (System.currentTimeMillis() % 1000).toInt())
        addGeneratedAssembly3D("Procedural Tree", asm)
    }

    fun addProceduralRock3D(radius: Float = 1.0f) {
        val mesh = DomainAssetGenerators.generateProceduralRockMesh(radius = radius, seed = (System.currentTimeMillis() % 1000).toInt())
        addProceduralMesh3D("Procedural Boulder", mesh)
    }

    fun addProceduralTerrain3D(width: Float = 18f, resolution: Int = 20, amplitude: Float = 2.0f) {
        val mesh = DomainAssetGenerators.generateTerrainMesh(width, width, resolution, amplitude, seed = (System.currentTimeMillis() % 1000).toInt())
        addProceduralMesh3D("Terrain Mesh", mesh)
    }

    fun inspectMeshDiagnostics3D(obj: SceneObject3D): MeshDiagnostics? {
        if (obj.kind != ObjectKind3D.MESH && obj.kind != ObjectKind3D.CURVE) return null
        return EditableMesh.fromSceneObject(obj).diagnostics()
    }

    // 3D Animation Timeline & Phase 6 Evaluator
    fun insertKeyframe3D(interpolation: KeyframeInterpolation = KeyframeInterpolation.BEZIER) {
        val mappedInterp = when (interpolation) {
            KeyframeInterpolation.CONSTANT -> KeyframeInterpolationType.STEPPED
            KeyframeInterpolation.LINEAR -> KeyframeInterpolationType.LINEAR
            KeyframeInterpolation.BEZIER -> KeyframeInterpolationType.BEZIER
        }
        insertSmartKeyframe3D(mappedInterp)
    }

    fun deleteKeyframeAtCurrentFrame3D() {
        val selId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull() ?: return
        val frame = _ui3D.value.subFrame
        mutateProject(statusMsg = "Deleted keyframe at frame ${frame.roundToInt()}") { doc ->
            doc.copy(
                state3D = Workspace3DPhase6AnimationController.deleteKeyframesAtFrame(
                    doc.state3D,
                    frame,
                    selId
                )
            )
        }
    }

    fun scrubFrame3D(frame: Int) {
        scrubFrameFloat3D(frame.toFloat())
    }

    fun scrubFrameFloat3D(frameFloat: Float, previousFrame: Float? = null) {
        val scene = _shell.value.project?.state3D ?: return
        val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
        val clampedFloat = frameFloat.coerceIn(activeClip.startFrame.toFloat(), activeClip.endFrame.coerceAtLeast(activeClip.startFrame).toFloat())
        val clampedInt = clampedFloat.roundToInt()

        val evalResult = AnimationEvaluator.evaluateSceneAtFrame(
            clip = activeClip,
            objects = scene.objects,
            materials = scene.materials,
            frame = clampedFloat,
            legacyKeyframes = scene.keyframes,
            drivers = scene.mechanicalDrivers,
            previousFrame = previousFrame,
            syncPoseRegistry = false
        )

        val arcPoints = if (scene.animPreferences.showMotionArcs) {
            val activeId = _ui3D.value.primarySelectedObjectId ?: _ui3D.value.selectedObjectIds.firstOrNull()
            val selObj = activeId?.let { id -> evalResult.objects.firstOrNull { it.id == id } }
                ?: _ui3D.value.selectedObjectIds.firstOrNull()?.let { id ->
                    evalResult.objects.firstOrNull { it.id == id }
                }
            if (selObj != null) {
                PoseAndCharacterEngine.computeMotionArc(
                    clip = activeClip,
                    objects = evalResult.objects,
                    targetObjectId = selObj.id,
                    targetBoneId = selObj.armatureData?.activeBoneId,
                    startFrame = activeClip.startFrame,
                    endFrame = activeClip.endFrame,
                    step = 2,
                    drivers = scene.mechanicalDrivers
                )
            } else emptyList()
        } else emptyList()

        _ui3D.update { st ->
            st.copy(
                subFrame = clampedFloat,
                rigPoseRevision = st.rigPoseRevision + 1L,
                lastAnimationEvents = if (evalResult.triggeredEvents.isNotEmpty()) evalResult.triggeredEvents else st.lastAnimationEvents,
                motionArcPoints = arcPoints
            )
        }

        val eventHint = evalResult.triggeredEvents.firstOrNull()?.let { "Event: ${it.name}" }
        mutateProject(recordUndo = false, statusMsg = eventHint ?: "") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    currentFrame = clampedInt,
                    objects = evalResult.objects,
                    materials = evalResult.materials
                )
            )
        }
    }

    fun togglePlayback3D() {
        val next = !_ui3D.value.isPlaying
        _ui3D.update { it.copy(isPlaying = next) }
        playbackJob?.cancel()
        if (next) {
            playbackJob = viewModelScope.launch {
                while (isActive && _ui3D.value.isPlaying) {
                    val scene = _shell.value.project?.state3D ?: break
                    val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
                    val fps = activeClip.fps.coerceIn(1, 120)
                    val speed = scene.animPreferences.playbackSpeed.coerceIn(0.1f, 4.0f)
                    val stepDelayMs = (1000f / (fps * speed)).toLong().coerceIn(8L, 500L)
                    delay(stepDelayMs)

                    if (scene.stateMachine.enabled && scene.stateMachine.states.isNotEmpty()) {
                        stepStateMachinePlayback3D(dtSec = stepDelayMs / 1000f)
                    } else {
                        val prevF = _ui3D.value.subFrame
                        val nf = scene.currentFrame + 1
                        if (nf <= activeClip.endFrame) {
                            scrubFrameFloat3D(nf.toFloat(), prevF)
                        } else if (activeClip.loopEnabled) {
                            scrubFrameFloat3D(activeClip.startFrame.toFloat(), null)
                        } else {
                            _ui3D.update { it.copy(isPlaying = false) }
                        }
                    }
                }
            }
        }
    }

    fun addAnimationClip3D(name: String) {
        mutateProject(statusMsg = "Added clip $name") { doc ->
            doc.copy(state3D = Workspace3DPhase6AnimationController.createClip(doc.state3D, name))
        }
    }

    // ======================== SHARED OFFLINE AI CREATE ========================

    fun setAiCreateMode(mode: AiReconstructionMode) {
        _aiCreate.update { state ->
            val opts = state.options.copy(
                mode = mode,
                quality = when (mode) {
                    AiReconstructionMode.QUICK -> ReconstructionQuality.BALANCED
                    AiReconstructionMode.MULTI_VIEW -> state.options.quality
                    AiReconstructionMode.ADVANCED -> ReconstructionQuality.DETAILED
                }
            )
            state.copy(options = opts, errorMessage = null)
        }
    }

    fun updateAiCreateOptions(fn: (AiCreateOptions) -> AiCreateOptions) {
        _aiCreate.update { it.copy(options = fn(it.options), errorMessage = null) }
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) cursor.getString(col) else null
                } else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "image"
    }

    private fun mapSlotById(state: AiCreateUiState, slotId: String, fn: (ReferenceImageSlot) -> ReferenceImageSlot): AiCreateUiState {
        return when (slotId) {
            state.primarySlot.id -> state.copy(primarySlot = fn(state.primarySlot))
            state.frontSlot.id -> state.copy(frontSlot = fn(state.frontSlot))
            state.backSlot.id -> state.copy(backSlot = fn(state.backSlot))
            state.leftSlot.id -> state.copy(leftSlot = fn(state.leftSlot))
            state.rightSlot.id -> state.copy(rightSlot = fn(state.rightSlot))
            state.topSlot.id -> state.copy(topSlot = fn(state.topSlot))
            state.bottomSlot.id -> state.copy(bottomSlot = fn(state.bottomSlot))
            else -> state.copy(extraSlots = state.extraSlots.map { if (it.id == slotId) fn(it) else it })
        }
    }

    fun assignAiReferenceImage(slotId: String, uri: Uri, context: Context) {
        val appContext = context.applicationContext
        val fallbackName = uri.lastPathSegment?.substringAfterLast('/') ?: "image"
        _aiCreate.update { st ->
            mapSlotById(st, slotId) { slot ->
                slot.copy(
                    uriString = uri.toString(),
                    displayName = fallbackName,
                    manualRotateDeg = 0,
                    manualFlipH = false
                )
            }.copy(errorMessage = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedName = resolveUriDisplayName(appContext, uri)
            if (resolvedName != fallbackName) {
                _aiCreate.update { st ->
                    mapSlotById(st, slotId) { slot ->
                        if (slot.uriString == uri.toString()) slot.copy(displayName = resolvedName) else slot
                    }
                }
            }
        }
    }

    fun addAiExtraAngles(uris: List<Uri>, context: Context) {
        if (uris.isEmpty()) return
        val appContext = context.applicationContext
        val defaultAzimuths = listOf(45f, -45f, 135f, -135f, 22.5f, -22.5f, 67.5f, -67.5f)
        val slotPairs = uris.map { uri ->
            "slot_extra_${UUID.randomUUID().toString().take(8)}" to uri
        }
        _aiCreate.update { st ->
            val currentCount = st.extraSlots.size
            val appended = slotPairs.mapIndexed { idx, (slotId, uri) ->
                val az = defaultAzimuths[(currentCount + idx) % defaultAzimuths.size]
                ReferenceImageSlot(
                    id = slotId,
                    role = ReferenceViewRole.EXTRA_ANGLE,
                    uriString = uri.toString(),
                    displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "image",
                    azimuthDeg = az,
                    elevationDeg = 0f
                )
            }
            st.copy(extraSlots = (st.extraSlots + appended).take(12), errorMessage = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val namesBySlotId = slotPairs.associate { (slotId, uri) ->
                slotId to resolveUriDisplayName(appContext, uri)
            }
            _aiCreate.update { st ->
                st.copy(
                    extraSlots = st.extraSlots.map { slot ->
                        namesBySlotId[slot.id]?.let { slot.copy(displayName = it) } ?: slot
                    }
                )
            }
        }
    }

    fun removeAiSlotImage(slotId: String) {
        _aiCreate.update { st ->
            if (st.extraSlots.any { it.id == slotId }) {
                st.copy(extraSlots = st.extraSlots.filterNot { it.id == slotId }, errorMessage = null)
            } else {
                mapSlotById(st, slotId) { slot ->
                    slot.copy(uriString = "", displayName = "", manualRotateDeg = 0, manualFlipH = false)
                }.copy(errorMessage = null)
            }
        }
    }

    fun rotateAiSlot(slotId: String) {
        _aiCreate.update { st ->
            mapSlotById(st, slotId) { slot ->
                slot.copy(manualRotateDeg = (slot.manualRotateDeg + 90) % 360)
            }
        }
    }

    fun flipAiSlotH(slotId: String) {
        _aiCreate.update { st ->
            mapSlotById(st, slotId) { slot ->
                slot.copy(manualFlipH = !slot.manualFlipH)
            }
        }
    }

    fun updateAiExtraAngleAzimuth(slotId: String, azimuthDeg: Float) {
        val wrapped = ((azimuthDeg + 180f).mod(360f)) - 180f
        _aiCreate.update { st ->
            mapSlotById(st, slotId) { slot ->
                slot.copy(azimuthDeg = wrapped)
            }
        }
    }

    private fun isAssetPathReferencedIn2D(doc: ProjectDocument?, relPath: String?): Boolean {
        if (doc == null || relPath.isNullOrBlank()) return false
        return doc.state2D.frames.any { frame ->
            frame.layers.any { layer ->
                layer.images.any { it.filePath == relPath }
            }
        }
    }

    private fun deleteUnreferencedAiPreviewAssets(context: Context, doc: ProjectDocument?, prev: AiPreviewResult?) {
        if (prev == null) return
        listOfNotNull(prev.cutoutAssetPath, prev.reliefAssetPath).forEach { rel ->
            if (!isAssetPathReferencedIn2D(doc, rel)) {
                runCatching { File(context.filesDir, rel).delete() }
            }
        }
    }

    fun generateAiAsset(context: Context) {
        val snapshot = _aiCreate.value
        val activeSlots = snapshot.activeSlotsForCurrentMode()
        if (activeSlots.isEmpty()) {
            _aiCreate.update {
                it.copy(
                    stage = AiReconstructionStage.FAILED,
                    errorMessage = "Pick at least one reference photo before generating."
                )
            }
            return
        }
        val projectId = _shell.value.project?.metadata?.id ?: "temp_studio"
        val previousPreview = snapshot.preview
        val currentDoc = _shell.value.project

        aiCreateJob?.cancel()
        aiCreateJob = viewModelScope.launch(Dispatchers.Default) {
            _aiCreate.update {
                it.copy(
                    isGenerating = true,
                    progress = 0.04f,
                    stage = AiReconstructionStage.LOADING_NORMALIZING,
                    stageMessage = "Decoding & normalizing ${activeSlots.size} reference image(s)…",
                    errorMessage = null
                )
            }
            try {
                val maxDim = snapshot.options.quality.sampleMaxDimPx.let { raw ->
                    if (snapshot.options.mode == AiReconstructionMode.QUICK) raw.coerceAtMost(240) else raw
                }
                val views = OfflineReconstructionEngine.loadAndSegmentViewsAndroid(
                    context = context.applicationContext,
                    slots = activeSlots,
                    maxDimPx = maxDim,
                    shouldCancel = { !isActive },
                    onProgress = { upd ->
                        _aiCreate.update {
                            it.copy(progress = upd.progress, stage = upd.stage, stageMessage = upd.message)
                        }
                    }
                )
                if (!isActive) throw CancellationException("Cancelled")

                val primaryView = views.firstOrNull { it.role == ReferenceViewRole.FRONT } ?: views.first()
                val (cutoutRel, reliefRel) = OfflineReconstructionEngine.save2DAssetsAndroid(
                    context = context.applicationContext,
                    projectId = projectId,
                    primaryView = primaryView,
                    widthMeters = 1.0f,
                    heightMeters = 1.0f
                )

                val result = OfflineReconstructionEngine.reconstructFromProcessedViews(
                    viewsInput = views,
                    options = snapshot.options,
                    capabilities = deviceCapabilities,
                    cutoutAssetPath = cutoutRel,
                    reliefAssetPath = reliefRel,
                    shouldCancel = { !isActive },
                    onProgress = { upd ->
                        _aiCreate.update {
                            it.copy(progress = upd.progress, stage = upd.stage, stageMessage = upd.message)
                        }
                    }
                )

                // Remove old unreferenced preview PNGs so repeated regenerations don't bloat disk
                deleteUnreferencedAiPreviewAssets(context.applicationContext, currentDoc, previousPreview)

                _aiCreate.update {
                    it.copy(
                        isGenerating = false,
                        progress = 1.0f,
                        stage = AiReconstructionStage.COMPLETE,
                        stageMessage = "Ready in ${result.processingMs} ms • ${result.customMesh?.vertexCount ?: 0} verts",
                        preview = result,
                        errorMessage = null
                    )
                }
            } catch (_: CancellationException) {
                _aiCreate.update {
                    it.copy(
                        isGenerating = false,
                        stage = AiReconstructionStage.CANCELLED,
                        stageMessage = "Reconstruction cancelled."
                    )
                }
            } catch (_: InterruptedException) {
                _aiCreate.update {
                    it.copy(
                        isGenerating = false,
                        stage = AiReconstructionStage.CANCELLED,
                        stageMessage = "Reconstruction cancelled."
                    )
                }
            } catch (t: Throwable) {
                _aiCreate.update {
                    it.copy(
                        isGenerating = false,
                        stage = AiReconstructionStage.FAILED,
                        stageMessage = "Reconstruction failed.",
                        errorMessage = t.localizedMessage ?: "Unable to reconstruct asset from the selected image(s)."
                    )
                }
            }
        }
    }

    fun cancelAiGeneration() {
        aiCreateJob?.cancel()
        aiCreateJob = null
        _aiCreate.update {
            it.copy(
                isGenerating = false,
                stage = AiReconstructionStage.CANCELLED,
                stageMessage = "Reconstruction cancelled."
            )
        }
    }

    fun applyGeneratedAiAssetToWorkspace(is3D: Boolean, insertReliefToo2D: Boolean = false) {
        val st = _aiCreate.value
        val preview = st.preview ?: return
        val doc = _shell.value.project ?: return

        if (is3D) {
            val mesh = preview.customMesh ?: return
            val cam = doc.state3D.camera
            val existingAiCount = doc.state3D.objects.count { it.customMesh != null } + 1
            val matId = if (st.options.generateMaterialTint) {
                "mat_ai_${UUID.randomUUID().toString().take(8)}"
            } else null
            val newMat = matId?.let { id ->
                MaterialSlot3D(
                    id = id,
                    name = "AI Tint $existingAiCount",
                    baseColorArgb = if (mesh.vertexColors != null) 0xFFF4F5F7L else preview.averageColorArgb,
                    metallic = 0.08f,
                    roughness = 0.62f,
                    specular = 0.45f
                )
            }
            val baseName = "${preview.mode.label} AI Mesh"
            val newObj = SceneObject3D(
                id = "obj_${UUID.randomUUID().toString().take(8)}",
                name = if (existingAiCount == 1) baseName else "$baseName $existingAiCount",
                kind = ObjectKind3D.MESH,
                primitiveType = null,
                customMesh = mesh,
                materialId = matId,
                paramA = maxOf(preview.widthMeters, preview.heightMeters, preview.depthMeters) * 0.5f,
                transform = Transform3D(
                    locX = cam.targetX,
                    locY = cam.targetY + (preview.heightMeters * 0.5).coerceAtLeast(0.35),
                    locZ = cam.targetZ
                )
            )
            mutateProject(statusMsg = "Inserted ${newObj.name} (${mesh.triangleCount} tris)") { d ->
                val nextMats = if (newMat != null) d.state3D.materials + newMat else d.state3D.materials
                d.copy(
                    state3D = d.state3D.copy(
                        objects = d.state3D.objects + newObj,
                        materials = nextMats
                    )
                )
            }
            _ui3D.update {
                it.copy(
                    selectedObjectIds = setOf(newObj.id),
                    primarySelectedObjectId = newObj.id,
                    activeSidePanel = SidePanel3D.NONE,
                    mode = Mode3D.OBJECT
                )
            }
            _renderTick.value++
        } else {
            val cutoutPath = preview.cutoutAssetPath ?: return
            val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(120f)
            val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(120f)
            val targetMax = minOf(cw, ch) * 0.56f
            val aspectW = preview.alignmentPreview.normalizedAspectW.coerceAtLeast(0.15f)
            val aspectH = preview.alignmentPreview.normalizedAspectH.coerceAtLeast(0.15f)
            val ratio = (aspectW / aspectH).coerceIn(0.25f, 4.0f)
            val imgW = if (ratio >= 1f) targetMax else targetMax * ratio
            val imgH = if (ratio >= 1f) targetMax / ratio else targetMax
            val baseX = (cw - imgW) * 0.5f
            val baseY = (ch - imgH) * 0.5f

            val cutoutElem = RasterImageElement2D(
                id = "img_${UUID.randomUUID().toString().take(8)}",
                label = "AI Cutout",
                filePath = cutoutPath,
                x = baseX,
                y = baseY,
                width = imgW,
                height = imgH,
                opacity = 1.0f
            )
            val extraRelief = if (insertReliefToo2D && preview.reliefAssetPath != null) {
                RasterImageElement2D(
                    id = "img_${UUID.randomUUID().toString().take(8)}",
                    label = "AI Shaded Relief",
                    filePath = preview.reliefAssetPath,
                    x = (baseX + 36f).coerceAtMost((cw - imgW).coerceAtLeast(0f)),
                    y = (baseY + 36f).coerceAtMost((ch - imgH).coerceAtLeast(0f)),
                    width = imgW,
                    height = imgH,
                    opacity = 0.92f
                )
            } else null

            val elementsToAdd = listOfNotNull(extraRelief, cutoutElem)
            var resolvedLayerId = doc.state2D.activeLayerId
            updateCurrent2DFrame(
                status = if (extraRelief != null) "Inserted AI Cutout + Shaded Relief" else "Inserted AI Cutout"
            ) { frame, st2D ->
                val target = frame.layers.firstOrNull { it.id == st2D.activeLayerId && !it.isLocked && it.isVisible }
                if (target != null) {
                    resolvedLayerId = target.id
                    frame.copy(layers = frame.layers.map { layer ->
                        if (layer.id == target.id) layer.copy(images = layer.images + elementsToAdd) else layer
                    })
                } else {
                    val aiLayerId = "layer_${UUID.randomUUID().toString().take(6)}"
                    resolvedLayerId = aiLayerId
                    val aiLayer = Layer2D(
                        id = aiLayerId,
                        name = "AI Asset Layer",
                        images = elementsToAdd
                    )
                    frame.copy(layers = listOf(aiLayer) + frame.layers)
                }
            }
            if (resolvedLayerId != doc.state2D.activeLayerId) {
                mutateProject(recordUndo = false) { d ->
                    d.copy(state2D = d.state2D.copy(activeLayerId = resolvedLayerId))
                }
            }
            _ui2D.update {
                it.copy(
                    selectedElementId = cutoutElem.id,
                    activeTool = Tool2D.SELECT_MOVE,
                    aiCreateActive = false
                )
            }
        }
    }

    // ======================== PHASE 3: SKELETON & RIGGING STUDIO ========================

    fun resolveTargetArmatureFromList(objects: List<SceneObject3D>): SceneObject3D? {
        val sel = _ui3D.value.selectedObjectIds
        objects.firstOrNull { it.id in sel && it.kind == ObjectKind3D.ARMATURE }?.let { return it }
        objects.firstOrNull { it.id in sel && it.rigBinding != null }?.rigBinding?.armatureObjectId?.let { armId ->
            objects.firstOrNull { it.id == armId && it.kind == ObjectKind3D.ARMATURE }?.let { return it }
        }
        return objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }
    }

    fun resolvePrimaryRiggedMesh(objects: List<SceneObject3D>): SceneObject3D? {
        val sel = _ui3D.value.selectedObjectIds
        objects.firstOrNull { it.id in sel && it.kind == ObjectKind3D.MESH && it.rigBinding != null }?.let { return it }
        objects.firstOrNull { it.id in sel && it.kind == ObjectKind3D.MESH }?.let { return it }
        return objects.firstOrNull { it.kind == ObjectKind3D.MESH && it.rigBinding != null }
            ?: objects.firstOrNull { it.kind == ObjectKind3D.MESH }
    }

    private fun syncRigRegistryNow() {
        val objs = _shell.value.project?.state3D?.objects.orEmpty()
        val activeArm = resolveTargetArmatureFromList(objs)
        RigRenderPoseRegistry.syncScene(
            objects = objs,
            showWeightHeatmap = _ui3D.value.weightHeatmapEnabled,
            activeWeightBoneId = activeArm?.armatureData?.activeBoneId
        )
    }

    private fun mutateTargetArmature(
        statusMsg: String,
        isContinuous: Boolean = false,
        fn: (SceneObject3D, ArmatureData) -> ArmatureData
    ) {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
        val armData = armObj.armatureData ?: return
        val nextData = fn(armObj, armData)
        updateObjectById3D(armObj.id, statusMsg, isContinuous = isContinuous) { obj ->
            obj.copy(armatureData = nextData)
        }
        _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
    }

    fun setSkeletonSubMode(subMode: String) {
        _ui3D.update { it.copy(skeletonSubMode = subMode) }
        _shell.update { it.copy(statusHint = "Skeleton Sub-Mode: $subMode") }
    }

    fun switchRigWorkflowMode(mode: RigWorkflowMode) {
        _ui3D.update {
            it.copy(
                activeRigWorkflow = mode,
                weightPaintMode = if (mode == RigWorkflowMode.AUTOMATIC) false else it.weightPaintMode
            )
        }
        val objs = _shell.value.project?.state3D?.objects.orEmpty()
        val riggedMeshes = objs.filter { it.kind == ObjectKind3D.MESH && it.rigBinding != null }
        if (riggedMeshes.isNotEmpty()) {
            mutateProject(recordUndo = true, statusMsg = "Switched Rig Workflow to ${mode.label} (data preserved)") { doc ->
                doc.copy(
                    state3D = doc.state3D.copy(
                        objects = doc.state3D.objects.map { obj ->
                            val rb = obj.rigBinding
                            if (rb != null) obj.copy(rigBinding = rb.copy(workflowMode = mode)) else obj
                        }
                    )
                )
            }
        } else {
            _shell.update { it.copy(statusHint = "Rig Workflow: ${mode.label}") }
        }
    }

    fun selectBoneInArmature(armatureObjectId: String, boneId: String, multiSelect: Boolean = false) {
        mutateProject(recordUndo = false, statusMsg = "Selected Bone") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.map { obj ->
                        if (obj.id == armatureObjectId && obj.armatureData != null) {
                            val arm = obj.armatureData
                            val nextSel = if (multiSelect) {
                                if (boneId in arm.selectedBoneIds) arm.selectedBoneIds - boneId else arm.selectedBoneIds + boneId
                            } else setOf(boneId)
                            obj.copy(armatureData = arm.copy(activeBoneId = boneId, selectedBoneIds = nextSel))
                        } else obj
                    }
                )
            )
        }
        syncRigRegistryNow()
        _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
    }

    fun createEmptyArmature(name: String = "Armature") {
        val cam = _shell.value.project?.state3D?.camera ?: Camera3DState()
        val arm = ArmatureData(profile = SkeletonProfile.CUSTOM)
        val rootBone = Bone3D(
            id = "bone_${UUID.randomUUID().toString().take(8)}",
            name = "Root",
            connectedToParent = false,
            headX = 0f, headY = 0f, headZ = 0f,
            tailX = 0f, tailY = 0.45f, tailZ = 0f
        )
        val armData = arm.copy(bones = listOf(rootBone), activeBoneId = rootBone.id, selectedBoneIds = setOf(rootBone.id))
        val armObj = SceneObject3D(
            id = "arm_${UUID.randomUUID().toString().take(8)}",
            name = name,
            kind = ObjectKind3D.ARMATURE,
            transform = Transform3D(locX = cam.targetX, locY = cam.targetY, locZ = cam.targetZ),
            armatureData = armData
        )
        mutateProject(statusMsg = "Created Manual Armature") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + armObj))
        }
        _ui3D.update {
            it.copy(
                mode = Mode3D.SKELETON,
                skeletonSubMode = "EDIT",
                selectedObjectIds = setOf(armObj.id),
                primarySelectedObjectId = armObj.id,
                activeRigWorkflow = RigWorkflowMode.MANUAL
            )
        }
    }

    fun generateAutomaticSkeleton(
        profile: SkeletonProfile? = null,
        includeFingers: Boolean = true,
        includeFacial: Boolean = true,
        includeTwistBones: Boolean = true,
        generateIkControls: Boolean = true,
        previewOnly: Boolean = false
    ) {
        val scene = _shell.value.project?.state3D ?: return
        val selected = scene.objects.filter { it.id in _ui3D.value.selectedObjectIds && it.kind != ObjectKind3D.ARMATURE }
        val anchor = selected.firstOrNull { it.kind == ObjectKind3D.MESH }
            ?: selected.firstOrNull()
            ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }
        if (anchor == null) {
            _shell.update { it.copy(statusHint = "Select or create a 3D mesh/assembly first") }
            return
        }

        val (generated, analysis) = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = anchor,
            allObjects = scene.objects,
            requestedProfile = profile,
            includeFacialBones = includeFacial,
            includeFingers = includeFingers,
            includeTwistBones = includeTwistBones,
            includeIkControls = generateIkControls
        )
        applyGeneratedArmature(anchor, scene, generated, analysis, previewOnly)
    }

    fun generateAutomaticSkeletonAsync(
        profile: SkeletonProfile? = null,
        includeFingers: Boolean = true,
        includeFacial: Boolean = true,
        includeTwistBones: Boolean = true,
        generateIkControls: Boolean = true,
        previewOnly: Boolean = true
    ) {
        val scene = _shell.value.project?.state3D ?: return
        val selected = scene.objects.filter { it.id in _ui3D.value.selectedObjectIds && it.kind != ObjectKind3D.ARMATURE }
        val anchor = selected.firstOrNull { it.kind == ObjectKind3D.MESH }
            ?: selected.firstOrNull()
            ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }
        if (anchor == null) {
            _shell.update { it.copy(statusHint = "Select or create a 3D mesh/assembly first") }
            return
        }
        rigBackgroundJob?.cancel()
        rigBackgroundJob = viewModelScope.launch {
            _ui3D.update { it.copy(rigJobActive = true, rigJobMessage = "Analyzing mesh geometry & anatomy...", rigJobProgress = 0.25f) }
            try {
                val pair = withContext(Dispatchers.Default) {
                    val parts = SkeletonAnalysisEngine.collectTargetParts(anchor, scene.objects)
                    val rootWorld = BoneHierarchySolver.objectWorldMatrix(anchor, scene.objects)
                    val rootOrigin = Vec3(rootWorld[12], rootWorld[13], rootWorld[14])
                    val analysis = SkeletonAnalysisEngine.analyzeTarget(parts, scene.objects, armatureOrigin = rootOrigin)
                    val chosenProf = profile ?: analysis.suspectedProfile
                    val armature = SkeletonGenerationEngine.generateFromAnalysis(
                        analysis = analysis,
                        profile = chosenProf,
                        includeFacialBones = includeFacial,
                        includeFingers = includeFingers,
                        includeTwistBones = includeTwistBones,
                        includeIkControls = generateIkControls
                    )
                    armature to analysis
                }
                if (!isActive) return@launch
                _ui3D.update { it.copy(rigJobProgress = 0.9f, rigJobMessage = "Synthesizing skeleton preview...") }
                applyGeneratedArmature(anchor, scene, pair.first, pair.second, previewOnly)
            } catch (_: CancellationException) {
                _shell.update { it.copy(statusHint = "Skeleton generation cancelled") }
            } finally {
                _ui3D.update { it.copy(rigJobActive = false, rigJobMessage = "", rigJobProgress = 0f) }
            }
        }
    }

    private fun applyGeneratedArmature(
        anchor: SceneObject3D,
        scene: Workspace3DDocument,
        generated: ArmatureData,
        analysis: MeshAnalysisResult,
        previewOnly: Boolean
    ) {
        val chosenProfile = generated.profile
        val rootWorld = BoneHierarchySolver.objectWorldMatrix(anchor, scene.objects)
        val armRootPos = Vec3(rootWorld[12], rootWorld[13], rootWorld[14])

        val existingArm = scene.objects.firstOrNull {
            it.kind == ObjectKind3D.ARMATURE && it.armatureData?.targetMeshIds?.any { tid -> tid in analysis.targetObjectIds } == true
        }
        val armId = existingArm?.id ?: "arm_${UUID.randomUUID().toString().take(8)}"
        val armObj = SceneObject3D(
            id = armId,
            name = "${anchor.name}_${chosenProfile.label}_Rig",
            kind = ObjectKind3D.ARMATURE,
            transform = Transform3D(locX = armRootPos.x.toDouble(), locY = armRootPos.y.toDouble(), locZ = armRootPos.z.toDouble()),
            armatureData = generated.copy(targetMeshIds = analysis.targetObjectIds)
        )

        mutateProject(
            recordUndo = !previewOnly,
            statusMsg = if (previewOnly) "Previewing ${chosenProfile.label} Skeleton (${generated.bones.size} bones) — Confirm or Cancel"
            else "Generated ${chosenProfile.label} Skeleton (${generated.bones.size} bones)"
        ) { doc ->
            val withoutOld = doc.state3D.objects.filterNot { it.id == armId }
            doc.copy(state3D = doc.state3D.copy(objects = withoutOld + armObj))
        }
        _ui3D.update {
            it.copy(
                mode = Mode3D.SKELETON,
                skeletonSubMode = "EDIT",
                selectedObjectIds = setOf(armObj.id) + analysis.targetObjectIds.take(1),
                primarySelectedObjectId = armObj.id,
                lastRigAnalysisReport = generated.generationReport,
                rigPoseRevision = it.rigPoseRevision + 1L,
                pendingSkeletonPreviewArmId = if (previewOnly) armId else null,
                pendingSkeletonPreviousArm = if (previewOnly) existingArm else null
            )
        }
    }

    fun confirmPendingSkeletonPreview() {
        val previewId = _ui3D.value.pendingSkeletonPreviewArmId ?: return
        val scene = _shell.value.project?.state3D ?: return
        val armObj = scene.objects.firstOrNull { it.id == previewId }
        _ui3D.update { it.copy(pendingSkeletonPreviewArmId = null, pendingSkeletonPreviousArm = null) }
        if (armObj != null) {
            mutateProject(recordUndo = true, statusMsg = "Confirmed Skeleton (${armObj.armatureData?.bones?.size ?: 0} bones)") { it }
        }
    }

    fun discardPendingSkeletonPreview() {
        val previewId = _ui3D.value.pendingSkeletonPreviewArmId ?: return
        val prev = _ui3D.value.pendingSkeletonPreviousArm
        mutateProject(recordUndo = false, statusMsg = "Cancelled Skeleton Preview") { doc ->
            val filtered = doc.state3D.objects.filterNot { it.id == previewId }
            val restored = if (prev != null) filtered + prev else filtered
            doc.copy(state3D = doc.state3D.copy(objects = restored))
        }
        _ui3D.update {
            it.copy(
                pendingSkeletonPreviewArmId = null,
                pendingSkeletonPreviousArm = null,
                rigPoseRevision = it.rigPoseRevision + 1L
            )
        }
    }

    fun cancelRigBackgroundJob() {
        rigBackgroundJob?.cancel()
        rigBackgroundJob = null
        _ui3D.update { it.copy(rigJobActive = false, rigJobMessage = "", rigJobProgress = 0f) }
        _shell.update { it.copy(statusHint = "Cancelled background rig operation") }
    }

    fun toggleTapToPlaceBoneMode() {
        _ui3D.update {
            val next = !it.tapToPlaceBoneMode
            it.copy(tapToPlaceBoneMode = next, mode = Mode3D.SKELETON, skeletonSubMode = "EDIT")
        }
        _shell.update {
            it.copy(statusHint = if (_ui3D.value.tapToPlaceBoneMode) "Tap 3D Viewport to place/extend bones" else "Viewport Bone Tap-Place OFF")
        }
    }

    fun selectBoneChain() {
        mutateTargetArmature("Selected Bone Chain") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.selectChainFromBone(arm, id)
        }
    }

    // Manual Bone Operations
    fun addManualBone(length: Float = 0.45f) {
        val scene = _shell.value.project?.state3D ?: return
        if (resolveTargetArmatureFromList(scene.objects) == null) {
            createEmptyArmature()
            return
        }
        mutateTargetArmature("Added Bone") { _, arm ->
            val added = ManualSkeletonEditor.addBone(arm, parentId = arm.activeBoneId, connectedToParent = true)
            val newId = added.activeBoneId
            if (newId != null && kotlin.math.abs(length - 0.45f) > 1e-3f) {
                ManualSkeletonEditor.scaleBoneLength(added, newId, length)
            } else added
        }
    }

    fun extrudeActiveBone(offsetX: Float = 0f, offsetY: Float = 0.35f, offsetZ: Float = 0f) {
        mutateTargetArmature("Extruded Bone") { _, arm ->
            ManualSkeletonEditor.extrudeBoneChain(arm, arm.activeBoneId, dx = offsetX, dy = offsetY, dz = offsetZ)
        }
    }

    fun subdivideActiveBone(cuts: Int = 2) {
        mutateTargetArmature("Subdivided Bone") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.subdivideBone(arm, id, cuts)
        }
    }

    fun connectOrDisconnectActiveBone() {
        mutateTargetArmature("Toggled Bone Connection") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            val bone = arm.bones.firstOrNull { it.id == id } ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.connectToParent(arm, id, !bone.connectedToParent)
        }
    }

    fun reparentActiveBone(newParentId: String?) {
        mutateTargetArmature("Reparented Bone") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.reparentBone(arm, id, newParentId)
        }
    }

    fun mirrorSelectedBonesX() {
        mutateTargetArmature("Mirrored Bones Across X") { _, arm ->
            ManualSkeletonEditor.mirrorSelectedBonesX(arm)
        }
    }

    fun duplicateSelectedBones() {
        mutateTargetArmature("Duplicated Bone(s)") { _, arm ->
            ManualSkeletonEditor.duplicateSelectedBones(arm)
        }
    }

    fun deleteSelectedBones() {
        mutateTargetArmature("Deleted Bone(s)") { _, arm ->
            val targets = arm.selectedBoneIds.ifEmpty { setOfNotNull(arm.activeBoneId) }
            ManualSkeletonEditor.deleteBones(arm, targets)
        }
    }

    fun renameActiveBone(newName: String) {
        mutateTargetArmature("Renamed Bone") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.renameBone(arm, id, newName)
        }
    }

    fun editActiveBoneTransform(
        newHead: Vec3? = null,
        newTail: Vec3? = null,
        rollDeg: Float? = null,
        lengthScale: Float? = null
    ) {
        mutateTargetArmature("Edited Bone Geometry", isContinuous = true) { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            var res = arm
            if (newHead != null || newTail != null) {
                res = ManualSkeletonEditor.editBoneHeadTail(
                    armature = res,
                    boneId = id,
                    newHead = newHead,
                    newTail = newTail,
                    applyMirrorX = res.mirrorEditX
                )
            }
            if (rollDeg != null) {
                res = ManualSkeletonEditor.alignBoneAxesAndRoll(res, setOf(id), rollDeg)
            }
            if (lengthScale != null) {
                res = ManualSkeletonEditor.scaleBoneLength(res, id, lengthScale)
            }
            res
        }
    }

    fun alignActiveBoneToAxis(axis: AxisConstraint3D) {
        mutateTargetArmature("Aligned Bone to ${axis.label}") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            ManualSkeletonEditor.alignBonesToCardinalAxis(arm, id, axis)
        }
    }

    fun updateArmatureDisplaySettings(fn: (ArmatureData) -> ArmatureData) {
        mutateTargetArmature("Updated Skeleton Display") { _, arm -> fn(arm) }
    }

    fun toggleBoneCollectionVisibility(collection: String) {
        mutateTargetArmature("Toggled Collection: $collection") { _, arm ->
            val anyHidden = arm.bones.filter { it.collection == collection }.any { !it.isVisible }
            ManualSkeletonEditor.setCollectionVisibility(arm, collection, visible = anyHidden)
        }
    }

    fun toggleActiveBoneLock() {
        mutateTargetArmature("Toggled Bone Lock") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(bones = arm.bones.map { if (it.id == id) it.copy(isLocked = !it.isLocked) else it })
        }
    }

    fun toggleIsolateSelectedBones() {
        mutateTargetArmature("Toggled Bone Isolation") { _, arm ->
            ManualSkeletonEditor.toggleIsolateSelectedBones(arm)
        }
    }

    private fun persistTemplatesAsync(list: List<SkeletonTemplate>) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { settingsRepo.saveUserSkeletonTemplates(list) }
        }
    }

    fun saveCurrentArmatureAsTemplate(templateName: String) {
        val scene = _shell.value.project?.state3D ?: return
        val arm = resolveTargetArmatureFromList(scene.objects)?.armatureData ?: return
        val tpl = SkeletonTemplate(
            id = "tpl_${UUID.randomUUID().toString().take(8)}",
            name = templateName.trim().ifEmpty { "${arm.profile.label} Template" },
            profile = arm.profile,
            description = "Saved user skeleton (${arm.bones.size} bones)",
            isBuiltIn = false,
            bones = arm.bones
        )
        val updatedList = _ui3D.value.savedSkeletonTemplates + tpl
        _ui3D.update { it.copy(savedSkeletonTemplates = updatedList) }
        persistTemplatesAsync(updatedList)
        _shell.update { it.copy(statusHint = "Saved template: ${tpl.name}") }
    }

    fun renameSkeletonTemplate(templateId: String, newName: String) {
        val clean = newName.trim().takeIf { it.isNotEmpty() } ?: return
        val updatedList = _ui3D.value.savedSkeletonTemplates.map { tpl ->
            if (tpl.id == templateId && !tpl.isBuiltIn) tpl.copy(name = clean) else tpl
        }
        _ui3D.update { it.copy(savedSkeletonTemplates = updatedList) }
        persistTemplatesAsync(updatedList)
        _shell.update { it.copy(statusHint = "Renamed template: $clean") }
    }

    fun duplicateSkeletonTemplate(templateId: String) {
        val orig = _ui3D.value.savedSkeletonTemplates.firstOrNull { it.id == templateId } ?: return
        val dup = orig.copy(
            id = "tpl_${UUID.randomUUID().toString().take(8)}",
            name = "${orig.name} Copy",
            isBuiltIn = false
        )
        val updatedList = _ui3D.value.savedSkeletonTemplates + dup
        _ui3D.update { it.copy(savedSkeletonTemplates = updatedList) }
        persistTemplatesAsync(updatedList)
        _shell.update { it.copy(statusHint = "Duplicated template: ${dup.name}") }
    }

    fun deleteSkeletonTemplate(templateId: String) {
        val target = _ui3D.value.savedSkeletonTemplates.firstOrNull { it.id == templateId } ?: return
        if (target.isBuiltIn) return
        val updatedList = _ui3D.value.savedSkeletonTemplates.filterNot { it.id == templateId }
        _ui3D.update { it.copy(savedSkeletonTemplates = updatedList) }
        persistTemplatesAsync(updatedList)
        _shell.update { it.copy(statusHint = "Deleted template: ${target.name}") }
    }

    fun applySkeletonTemplate(template: SkeletonTemplate) {
        val scene = _shell.value.project?.state3D ?: return
        val targetMesh = scene.objects.firstOrNull { it.id in _ui3D.value.selectedObjectIds && it.kind == ObjectKind3D.MESH }
            ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }
        val parts = if (targetMesh != null) SkeletonAnalysisEngine.collectTargetParts(targetMesh, scene.objects) else emptyList()
        val armData = if (parts.isNotEmpty()) {
            val analysis = SkeletonAnalysisEngine.analyzeTarget(parts, scene.objects)
            SkeletonTemplateCatalog.fitTemplateToAnalysis(template, analysis)
        } else {
            ArmatureData(
                profile = template.profile,
                bones = template.bones,
                activeBoneId = template.bones.firstOrNull()?.id
            )
        }
        val existingArm = resolveTargetArmatureFromList(scene.objects)
        if (existingArm != null) {
            mutateTargetArmature("Applied Template: ${template.name}") { _, _ -> armData }
        } else {
            val cam = scene.camera
            val armObj = SceneObject3D(
                id = "arm_${UUID.randomUUID().toString().take(8)}",
                name = "${template.name}_Rig",
                kind = ObjectKind3D.ARMATURE,
                transform = Transform3D(locX = cam.targetX, locY = cam.targetY, locZ = cam.targetZ),
                armatureData = armData
            )
            mutateProject(statusMsg = "Created Armature from ${template.name}") { doc ->
                doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects + armObj))
            }
            _ui3D.update { it.copy(mode = Mode3D.SKELETON, selectedObjectIds = setOf(armObj.id), primarySelectedObjectId = armObj.id) }
        }
    }

    // Skinning, Weights, Heatmaps & Deformation
    fun runAutomaticSkinning(method: SkinningMethod = SkinningMethod.LINEAR_BLEND) {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects)
        if (armObj == null) {
            _shell.update { it.copy(statusHint = "Create or generate a Skeleton first") }
            return
        }
        val armData = armObj.armatureData ?: return
        val linkedIds = armData.targetMeshIds.toSet()
        val targetMeshes = scene.objects.filter {
            it.kind == ObjectKind3D.MESH && (it.id in _ui3D.value.selectedObjectIds || it.id in linkedIds || linkedIds.isEmpty())
        }
        if (targetMeshes.isEmpty()) {
            _shell.update { it.copy(statusHint = "No target mesh found for skin binding") }
            return
        }

        mutateProject(statusMsg = "Auto-Skinned ${targetMeshes.size} mesh(es) (${method.label})") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.map { obj ->
                        if (obj.kind == ObjectKind3D.MESH && targetMeshes.any { it.id == obj.id }) {
                            val boundObj = SkinningAndWeightEngine.bindAutomatic(
                                meshObj = obj,
                                armatureObj = armObj,
                                armature = armData,
                                allObjects = doc.state3D.objects,
                                skinningMethod = method
                            )
                            val wf = _ui3D.value.activeRigWorkflow
                            boundObj.copy(rigBinding = boundObj.rigBinding?.copy(workflowMode = wf))
                        } else obj
                    }
                )
            )
        }
        _ui3D.update { it.copy(mode = Mode3D.RIGGING, rigPoseRevision = it.rigPoseRevision + 1L) }
        runRigValidation()
    }

    fun runAutomaticSkinningAsync(method: SkinningMethod = SkinningMethod.LINEAR_BLEND) {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects)
        if (armObj == null) {
            _shell.update { it.copy(statusHint = "Create or generate a Skeleton first") }
            return
        }
        val armData = armObj.armatureData ?: return
        val linkedIds = armData.targetMeshIds.toSet()
        val targetMeshes = scene.objects.filter {
            it.kind == ObjectKind3D.MESH && (it.id in _ui3D.value.selectedObjectIds || it.id in linkedIds || linkedIds.isEmpty())
        }
        if (targetMeshes.isEmpty()) {
            _shell.update { it.copy(statusHint = "No target mesh found for skin binding") }
            return
        }

        rigBackgroundJob?.cancel()
        rigBackgroundJob = viewModelScope.launch {
            _ui3D.update { it.copy(rigJobActive = true, rigJobMessage = "Computing automatic weights...", rigJobProgress = 0.2f) }
            try {
                val wf = _ui3D.value.activeRigWorkflow
                val boundById = withContext(Dispatchers.Default) {
                    val out = HashMap<String, SceneObject3D>(targetMeshes.size)
                    targetMeshes.forEachIndexed { idx, mesh ->
                        if (!isActive) throw CancellationException()
                        val b = SkinningAndWeightEngine.bindAutomatic(
                            meshObj = mesh,
                            armatureObj = armObj,
                            armature = armData,
                            allObjects = scene.objects,
                            skinningMethod = method
                        )
                        out[mesh.id] = b.copy(rigBinding = b.rigBinding?.copy(workflowMode = wf))
                        val prog = 0.2f + 0.75f * ((idx + 1).toFloat() / targetMeshes.size.coerceAtLeast(1))
                        _ui3D.update { it.copy(rigJobProgress = prog) }
                    }
                    out
                }
                if (!isActive) return@launch
                mutateProject(statusMsg = "Auto-Skinned ${boundById.size} mesh(es) (${method.label})") { doc ->
                    doc.copy(
                        state3D = doc.state3D.copy(
                            objects = doc.state3D.objects.map { obj -> boundById[obj.id] ?: obj }
                        )
                    )
                }
                _ui3D.update { it.copy(mode = Mode3D.RIGGING, rigPoseRevision = it.rigPoseRevision + 1L) }
                runRigValidation()
            } catch (_: CancellationException) {
                _shell.update { it.copy(statusHint = "Auto-skinning cancelled") }
            } finally {
                _ui3D.update { it.copy(rigJobActive = false, rigJobMessage = "", rigJobProgress = 0f) }
            }
        }
    }

    fun bindManualEmptyRig(method: SkinningMethod = SkinningMethod.LINEAR_BLEND) {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
        val armData = armObj.armatureData ?: return
        val targetMesh = resolvePrimaryRiggedMesh(scene.objects) ?: return
        mutateProject(statusMsg = "Bound Empty Manual Rig (ready for painting)") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = doc.state3D.objects.map { obj ->
                        if (obj.id == targetMesh.id) {
                            SkinningAndWeightEngine.bindManualEmpty(
                                meshObj = obj,
                                armatureObj = armObj,
                                armature = armData,
                                skinningMethod = method
                            )
                        } else obj
                    }
                )
            )
        }
        _ui3D.update {
            it.copy(
                mode = Mode3D.RIGGING,
                activeRigWorkflow = RigWorkflowMode.MANUAL,
                weightPaintMode = true,
                weightHeatmapEnabled = true,
                selectedObjectIds = setOf(targetMesh.id),
                primarySelectedObjectId = targetMesh.id
            )
        }
        syncRigRegistryNow()
    }

    fun unbindMeshRig(clearWeights: Boolean = false) {
        val scene = _shell.value.project?.state3D ?: return
        val targetMesh = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = targetMesh.rigBinding ?: return
        updateObjectById3D(targetMesh.id, if (clearWeights) "Detached Rig" else "Unbound Rig (weights kept)") { obj ->
            if (clearWeights) obj.copy(rigBinding = null)
            else obj.copy(rigBinding = rb.copy(isBound = false))
        }
        _ui3D.update { it.copy(weightPaintMode = false, rigPoseRevision = it.rigPoseRevision + 1L) }
        syncRigRegistryNow()
    }

    fun removeVertexGroup(boneId: String) {
        val scene = _shell.value.project?.state3D ?: return
        val meshObj = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = meshObj.rigBinding ?: return
        val nextGroups = rb.vertexGroups.filterNot { it.boneId == boneId }
        val nextRigid = if (rb.rigidAttachedBoneId == boneId) null else rb.rigidAttachedBoneId
        updateObjectById3D(meshObj.id, "Removed Bone Influence") {
            it.copy(rigBinding = rb.copy(vertexGroups = nextGroups, rigidAttachedBoneId = nextRigid))
        }
        _ui3D.update { it.copy(rigPoseRevision = it.rigPoseRevision + 1L) }
        syncRigRegistryNow()
    }

    fun setWeightThreshold(threshold: Float) {
        val scene = _shell.value.project?.state3D ?: return
        val meshObj = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = meshObj.rigBinding ?: return
        val t = threshold.coerceIn(0.0001f, 0.25f)
        updateObjectById3D(meshObj.id, "Weight Threshold: ${String.format(Locale.US, "%.3f", t)}", isContinuous = true) {
            it.copy(rigBinding = rb.copy(weightThreshold = t))
        }
    }

    fun recalculateWeightsOnly() {
        val scene = _shell.value.project?.state3D ?: return
        val targetMesh = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val method = targetMesh.rigBinding?.skinningMethod ?: SkinningMethod.LINEAR_BLEND
        runAutomaticSkinning(method)
    }

    fun setMeshSkinningMethod(method: SkinningMethod) {
        val scene = _shell.value.project?.state3D ?: return
        val targetMesh = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = targetMesh.rigBinding ?: return
        updateObjectById3D(targetMesh.id, "Skinning: ${method.label}") {
            it.copy(rigBinding = rb.copy(skinningMethod = method))
        }
    }

    fun toggleWeightHeatmap() {
        _ui3D.update { it.copy(weightHeatmapEnabled = !it.weightHeatmapEnabled) }
        syncRigRegistryNow()
        _renderTick.value++
    }

    fun toggleWeightPaintMode() {
        _ui3D.update {
            val nextPaint = !it.weightPaintMode
            it.copy(
                weightPaintMode = nextPaint,
                weightHeatmapEnabled = if (nextPaint) true else it.weightHeatmapEnabled
            )
        }
        syncRigRegistryNow()
        _renderTick.value++
    }

    fun updateWeightPaintSettings(
        tool: WeightPaintTool? = null,
        value: Float? = null,
        radius: Float? = null
    ) {
        _ui3D.update {
            it.copy(
                weightPaintTool = tool ?: it.weightPaintTool,
                weightPaintValue = value?.coerceIn(0f, 1f) ?: it.weightPaintValue,
                weightPaintRadius = radius?.coerceIn(0.03f, 2.0f) ?: it.weightPaintRadius
            )
        }
    }

    fun applyBatchWeightOperation(op: String, numericWeight: Float = 1.0f) {
        val scene = _shell.value.project?.state3D ?: return
        val meshObj = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val binding = meshObj.rigBinding ?: return
        val armObj = scene.objects.firstOrNull { it.id == binding.armatureObjectId }
            ?: resolveTargetArmatureFromList(scene.objects)
        val activeBone = armObj?.armatureData?.bones?.firstOrNull { it.id == armObj.armatureData.activeBoneId }

        val restBufs = SkinningAndWeightEngine.captureRestMeshBuffers(meshObj)
        val vCount = restBufs.vertexCount
        val updatedBinding = when (op) {
            "SMOOTH" -> SkinningAndWeightEngine.smoothWeights(binding, restBufs.triangleIndices, vCount, iterations = 2, factor = 0.45f)
            "NORMALIZE" -> SkinningAndWeightEngine.normalizeAllWeights(binding, vCount)
            "LIMIT4" -> SkinningAndWeightEngine.limitAndNormalize(binding, vCount, 4, binding.weightThreshold)
            "CLEAN" -> SkinningAndWeightEngine.cleanWeights(binding, binding.weightThreshold.coerceAtLeast(0.01f))
            "MIRROR_X" -> {
                val armData = armObj?.armatureData
                if (armData != null) SkinningAndWeightEngine.mirrorWeightsX(binding, restBufs.vertices, armData)
                else binding
            }
            "ASSIGN_SELECTED" -> {
                if (activeBone == null) binding else {
                    val verts = _ui3D.value.selectedVertices.ifEmpty { (0 until vCount).toSet() }
                    SkinningAndWeightEngine.assignVertexWeight(
                        binding = binding,
                        boneId = activeBone.id,
                        boneName = activeBone.name,
                        vertexIndices = verts,
                        weight = numericWeight,
                        vertexCount = vCount,
                        normalizeAfter = true
                    )
                }
            }
            "TRANSFER_SOURCE" -> {
                val otherMesh = scene.objects.firstOrNull {
                    it.id != meshObj.id && it.kind == ObjectKind3D.MESH && it.rigBinding != null && it.rigBinding.vertexGroups.isNotEmpty()
                }
                if (otherMesh != null) {
                    SkinningAndWeightEngine.transferWeightsFromMesh(otherMesh, meshObj, scene.objects).rigBinding ?: binding
                } else binding
            }
            else -> binding
        }
        updateObjectById3D(meshObj.id, "Weight Tool: $op") { it.copy(rigBinding = updatedBinding) }
    }

    fun toggleVertexGroupLock(boneId: String) {
        val scene = _shell.value.project?.state3D ?: return
        val meshObj = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = meshObj.rigBinding ?: return
        val nextGroups = rb.vertexGroups.map {
            if (it.boneId == boneId) it.copy(locked = !it.locked) else it
        }
        updateObjectById3D(meshObj.id, "Toggled Vertex Group Lock") { it.copy(rigBinding = rb.copy(vertexGroups = nextGroups)) }
    }

    fun setRigidBoneAttachment(boneId: String?) {
        val scene = _shell.value.project?.state3D ?: return
        val meshObj = resolvePrimaryRiggedMesh(scene.objects) ?: return
        val rb = targetOrFirstBinding(meshObj) ?: return
        updateObjectById3D(meshObj.id, "Updated Rigid Attachment") {
            it.copy(
                rigBinding = rb.copy(
                    skinningMethod = if (boneId != null) SkinningMethod.RIGID_ATTACHMENT else rb.skinningMethod,
                    rigidAttachedBoneId = boneId
                )
            )
        }
    }

    private fun targetOrFirstBinding(meshObj: SceneObject3D): MeshRigBinding? = meshObj.rigBinding

    // Pose, IK / FK, Rotation Limits, Constraints & Control Shapes
    fun setActiveBonePoseTransform(
        rotX: Float? = null,
        rotY: Float? = null,
        rotZ: Float? = null,
        locX: Float? = null,
        locY: Float? = null,
        locZ: Float? = null,
        isContinuous: Boolean = false
    ) {
        if (isContinuous) notifyInteraction3D()
        mutateTargetArmature("Updated Bone Pose", isContinuous = isContinuous) { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                isPoseTesting = true,
                bones = arm.bones.map { b ->
                    if (b.id != id) b else b.copy(
                        poseRotX = rotX ?: b.poseRotX,
                        poseRotY = rotY ?: b.poseRotY,
                        poseRotZ = rotZ ?: b.poseRotZ,
                        poseLocX = locX ?: b.poseLocX,
                        poseLocY = locY ?: b.poseLocY,
                        poseLocZ = locZ ?: b.poseLocZ
                    )
                }
            )
        }
    }

    fun updateBoneTwistAndBendy(
        twistFactor: Float? = null,
        bendySegments: Int? = null,
        isTwistBone: Boolean? = null
    ) {
        mutateTargetArmature("Updated Twist / B-Bone") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id != id) b else b.copy(
                        twistFactor = twistFactor?.coerceIn(0f, 1f) ?: b.twistFactor,
                        bendySegments = bendySegments?.coerceIn(1, 8) ?: b.bendySegments,
                        isTwistBone = isTwistBone ?: b.isTwistBone
                    )
                }
            )
        }
    }

    fun configureActiveBoneIk(
        useIk: Boolean? = null,
        targetBoneId: String? = null,
        poleBoneId: String? = null,
        chainLength: Int? = null,
        ikFkBlend: Float? = null,
        isContinuous: Boolean = false
    ) {
        if (isContinuous) notifyInteraction3D()
        mutateTargetArmature("Updated IK Settings", isContinuous = isContinuous) { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id != id) b else b.copy(
                        useIk = useIk ?: b.useIk,
                        ikTargetBoneId = targetBoneId ?: b.ikTargetBoneId,
                        ikPoleBoneId = poleBoneId ?: b.ikPoleBoneId,
                        ikChainLength = (chainLength ?: b.ikChainLength).coerceIn(1, 6),
                        ikFkBlend = (ikFkBlend ?: b.ikFkBlend).coerceIn(0f, 1f)
                    )
                }
            )
        }
    }

    fun addConstraintToActiveBone(
        type: BoneConstraintType,
        targetBoneId: String? = null,
        poleBoneId: String? = null
    ) {
        mutateTargetArmature("Added ${type.label} Constraint") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            val fallbackTarget = targetBoneId ?: arm.bones.firstOrNull { it.id != id }?.id
            val c = BoneConstraint3D(
                id = "c_${UUID.randomUUID().toString().take(6)}",
                type = type,
                targetArmatureId = null,
                targetBoneId = fallbackTarget,
                poleBoneId = poleBoneId,
                chainLength = if (type == BoneConstraintType.IK) 2 else 1
            )
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id == id) b.copy(constraints = b.constraints + c) else b
                }
            )
        }
    }

    fun updateConstraintOnActiveBone(
        constraintId: String,
        isContinuous: Boolean = false,
        transform: (BoneConstraint3D) -> BoneConstraint3D
    ) {
        if (isContinuous) notifyInteraction3D()
        mutateTargetArmature("Updated Constraint", isContinuous = isContinuous) { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id == id) b.copy(
                        constraints = b.constraints.map { if (it.id == constraintId) transform(it) else it }
                    ) else b
                }
            )
        }
    }

    fun toggleConstraintOnActiveBone(constraintId: String) {
        mutateTargetArmature("Toggled Constraint") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id == id) b.copy(
                        constraints = b.constraints.map { if (it.id == constraintId) it.copy(enabled = !it.enabled) else it }
                    ) else b
                }
            )
        }
    }

    fun removeConstraintFromActiveBone(constraintId: String) {
        mutateTargetArmature("Removed Constraint") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id == id) b.copy(constraints = b.constraints.filterNot { it.id == constraintId }) else b
                }
            )
        }
    }

    fun updateActiveBoneLimits(
        limits: BoneRotationLimits? = null,
        mechJoint: MechanicalJointType? = null,
        isDeform: Boolean? = null,
        isControl: Boolean? = null,
        controlShape: ControlShapeType? = null,
        controlSize: Float? = null
    ) {
        mutateTargetArmature("Updated Rig Controls") { _, arm ->
            val id = arm.activeBoneId ?: return@mutateTargetArmature arm
            arm.copy(
                bones = arm.bones.map { b ->
                    if (b.id != id) b else b.copy(
                        rotationLimits = limits ?: b.rotationLimits,
                        mechanicalJoint = mechJoint ?: b.mechanicalJoint,
                        isDeformBone = isDeform ?: b.isDeformBone,
                        isControlBone = isControl ?: b.isControlBone,
                        controlShape = controlShape ?: b.controlShape,
                        controlSize = controlSize ?: b.controlSize
                    )
                }
            )
        }
    }

    // Rig Validation & Non-Destructive Pose Test Mode
    fun runRigValidation() {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
        val report = RigValidationEngine.validateRig(armObj, scene.objects)
        _ui3D.update { it.copy(lastRigValidationReport = report) }
        _shell.update {
            it.copy(
                statusHint = if (report.isRigReady) "Rig Validated: Ready (${report.passedChecks.size} checks passed)"
                else "Rig Validation: ${report.errorCount} error(s), ${report.warningCount} warning(s)"
            )
        }
    }

    fun applyRigValidationFix(actionId: String) {
        val scene = _shell.value.project?.state3D ?: return
        val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
        val fixedObjects = RigValidationEngine.applyAutoFix(actionId, armObj, scene.objects)
        mutateProject(statusMsg = "Applied Auto-Fix: $actionId") { doc ->
            doc.copy(
                state3D = doc.state3D.copy(
                    objects = fixedObjects
                )
            )
        }
        runRigValidation()
    }

    fun applyPoseTestPreset(preset: PoseTestPreset) {
        mutateTargetArmature("Pose Test: ${preset.label}") { _, arm ->
            PoseTestPresets.applyPosePreset(arm, preset)
        }
        _ui3D.update { it.copy(lastActivePreset = preset) }
    }

    fun resetPoseToRest() {
        mutateTargetArmature("Reset Pose to Rest") { _, arm ->
            ManualSkeletonEditor.resetAllPoseTransforms(arm)
        }
        _ui3D.update { it.copy(lastActivePreset = PoseTestPreset.REST_POSE) }
    }

    fun inspectExportCompatibilityForFormat(formatId: FileFormatId): RigExportCompatibilityReport? {
        val scene = _shell.value.project?.state3D ?: return null
        return Universal3DEngine.inspectRigExportCompatibility(formatId, scene)
    }

    // ==================== PHASE 4: UV MAPPING, UNWRAPPING & EDITING ====================

    fun resolveActiveUvMeshObject(): SceneObject3D? {
        val scene = _shell.value.project?.state3D ?: return null
        return Workspace3DUvController.resolveTargetMeshObject(scene, _ui3D.value)
    }

    fun ensureActiveMeshHasUvData() {
        val obj = resolveActiveUvMeshObject() ?: return
        if (obj.uvData != null && obj.uvData.maps.isNotEmpty()) return
        val initialized = Workspace3DUvController.ensureObjectUvInitialized(obj)
        if (initialized != obj) {
            _shell.update { st ->
                val proj = st.project ?: return@update st
                st.copy(
                    project = proj.copy(
                        state3D = proj.state3D.copy(
                            objects = proj.state3D.objects.map { if (it.id == obj.id) initialized else it }
                        )
                    )
                )
            }
            _ui3D.update { it.copy(uvRevision = it.uvRevision + 1) }
            _renderTick.value++
        }
    }

    fun setUvWorkflowMode(mode: UvWorkflowMode) = _ui3D.update { it.copy(uvWorkflowMode = mode) }
    fun setUvEditorLayoutMode(layout: UvEditorLayoutMode) = _ui3D.update { it.copy(uvEditorLayoutMode = layout) }
    fun setUvSelectionMode(mode: UvSelectionMode) = _ui3D.update { it.copy(uvSelection = it.uvSelection.copy(mode = mode)) }
    fun setUvTransformTool(tool: UvTransformTool) = _ui3D.update { it.copy(uvTransformTool = tool) }
    fun setUvOverlayMode(mode: UvOverlayMode) = _ui3D.update { it.copy(uvOverlayMode = mode) }
    fun cycleUvOverlayMode() = _ui3D.update { st ->
        val entries = UvOverlayMode.entries
        st.copy(uvOverlayMode = entries[(entries.indexOf(st.uvOverlayMode) + 1) % entries.size])
    }
    fun setUvSnapToGrid(enabled: Boolean) = _ui3D.update { it.copy(uvSnapToGrid = enabled) }
    fun setUvGridSubdivisions(subs: Int) = _ui3D.update { it.copy(uvGridSubdivisions = subs.coerceIn(4, 32)) }
    fun setUvSnapToPixels(enabled: Boolean) = _ui3D.update { it.copy(uvSnapToPixels = enabled) }
    fun setUvSymmetry(enabled: Boolean, axis: UvSymmetryAxis = _ui3D.value.uvSymmetryAxis) =
        _ui3D.update { it.copy(uvSymmetryEnabled = enabled, uvSymmetryAxis = axis) }
    fun setShowSeamsIn3D(show: Boolean) {
        _ui3D.update { it.copy(showSeamsIn3D = show, uvRevision = it.uvRevision + 1) }
        _renderTick.value++
    }
    fun setUvPreviewBeforeApply(enabled: Boolean) = _ui3D.update { it.copy(uvPreviewBeforeApply = enabled) }
    fun setUvUnwrapMethod(method: UvUnwrapMethod) = _ui3D.update { it.copy(uvUnwrapMethod = method) }
    fun updateSmartUvSettings(block: (SmartUvSettings) -> SmartUvSettings) =
        _ui3D.update { it.copy(smartUvSettings = block(it.smartUvSettings)) }
    fun updateUvProjectionSettings(block: (UvProjectionSettings) -> UvProjectionSettings) =
        _ui3D.update { it.copy(uvProjectionSettings = block(it.uvProjectionSettings)) }
    fun updateUvPackingSettings(block: (UvPackingSettings) -> UvPackingSettings) =
        _ui3D.update { it.copy(uvPackingSettings = block(it.uvPackingSettings)) }

    fun cancelActiveUvJob() {
        uvBackgroundJob?.cancel()
        uvBackgroundJob = null
        _ui3D.update { it.copy(uvJobActive = false, uvJobMessage = "", uvJobProgress = 0f) }
        _shell.update { it.copy(statusHint = "UV task cancelled") }
    }

    private fun commitUvOutcome(outcome: UvOperationOutcome, isContinuous: Boolean = false) {
        updateObjectById3D(outcome.updatedObject.id, outcome.statusMessage, isContinuous = isContinuous) { outcome.updatedObject }
        _ui3D.update { st ->
            st.copy(
                uvSelection = outcome.nextSelection ?: st.uvSelection,
                lastUvValidationReport = outcome.report ?: st.lastUvValidationReport,
                uvRevision = st.uvRevision + 1
            )
        }
    }

    fun runUvUnwrap(
        method: UvUnwrapMethod = _ui3D.value.uvUnwrapMethod,
        selectedFacesOnly: Boolean = false,
        asPreview: Boolean = _ui3D.value.uvPreviewBeforeApply,
        synchronous: Boolean = false
    ) {
        val obj = resolveActiveUvMeshObject() ?: run {
            _shell.update { it.copy(statusHint = "Select a 3D mesh first") }
            return
        }
        val ui = _ui3D.value
        val cam = _liveCamera3D.value
        val targetFaces = if (selectedFacesOnly) {
            val meshFaces = ui.selectedFaces
            val uvFaces = obj.uvData?.activeMap?.let { UVSelectionSystem.resolveSelectedFaces(it, ui.uvSelection) }.orEmpty()
            (meshFaces + uvFaces).takeIf { it.isNotEmpty() }
        } else null

        if (synchronous || (obj.customMesh?.triangleCount ?: 0) <= 400) {
            if (asPreview) {
                val snap = Workspace3DUvController.buildUnwrapPreview(
                    obj, method, ui.smartUvSettings, ui.uvProjectionSettings, ui.uvPackingSettings, cam, targetFaces
                )
                _ui3D.update { it.copy(pendingUvPreview = snap, uvRevision = it.uvRevision + 1) }
                _shell.update { it.copy(statusHint = "Previewing ${method.shortLabel} (${snap.islandCount} islands)") }
            } else {
                val outcome = Workspace3DUvController.runUnwrap(
                    obj, method, ui.smartUvSettings, ui.uvProjectionSettings, ui.uvPackingSettings, cam, targetFaces
                )
                _ui3D.update { it.copy(pendingUvPreview = null) }
                commitUvOutcome(outcome)
            }
            return
        }

        uvBackgroundJob?.cancel()
        _ui3D.update { it.copy(uvJobActive = true, uvJobMessage = "Unwrapping (${method.shortLabel})…", uvJobProgress = 0.08f) }
        uvBackgroundJob = viewModelScope.launch(Dispatchers.Default) {
            val progressCb: (Float, String) -> Unit = { p, msg ->
                _ui3D.update { it.copy(uvJobProgress = p.coerceIn(0f, 1f), uvJobMessage = msg) }
            }
            if (asPreview) {
                val snap = Workspace3DUvController.buildUnwrapPreview(
                    obj, method, ui.smartUvSettings, ui.uvProjectionSettings, ui.uvPackingSettings, cam, targetFaces, progressCb
                )
                _ui3D.update { it.copy(pendingUvPreview = snap, uvJobActive = false, uvJobProgress = 1f, uvRevision = it.uvRevision + 1) }
                _shell.update { it.copy(statusHint = "Previewing ${method.shortLabel} (${snap.islandCount} islands)") }
            } else {
                val outcome = Workspace3DUvController.runUnwrap(
                    obj, method, ui.smartUvSettings, ui.uvProjectionSettings, ui.uvPackingSettings, cam, targetFaces, progressCb
                )
                _ui3D.update { it.copy(pendingUvPreview = null, uvJobActive = false, uvJobProgress = 1f) }
                commitUvOutcome(outcome)
            }
        }
    }

    fun confirmUvPreview() {
        val snap = _ui3D.value.pendingUvPreview ?: return
        val scene = _shell.value.project?.state3D ?: return
        val obj = scene.objects.firstOrNull { it.id == snap.objectId } ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val applied = UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, snap.previewUvData)
        _ui3D.update { it.copy(pendingUvPreview = null) }
        commitUvOutcome(UvOperationOutcome(applied, statusMessage = "Applied UV preview: ${snap.label} (${snap.islandCount} islands)"))
    }

    fun discardUvPreview() {
        if (_ui3D.value.pendingUvPreview == null) return
        _ui3D.update { it.copy(pendingUvPreview = null, uvRevision = it.uvRevision + 1) }
        _shell.update { it.copy(statusHint = "Discarded UV preview") }
    }

    fun applyUvSpecializedPreset(preset: UvSpecializedPreset) {
        val obj = resolveActiveUvMeshObject() ?: return
        val outcome = Workspace3DUvController.applySpecializedPreset(obj, preset)
        _ui3D.update { it.copy(pendingUvPreview = null) }
        commitUvOutcome(outcome)
    }

    // UV Map CRUD
    fun createUvMap(name: String? = null, purpose: UvMapPurpose = UvMapPurpose.MATERIAL, resolution: Int = _ui3D.value.smartUvSettings.resolution) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.createUvMap(obj, name, purpose, resolution))
    }

    fun renameUvMap(mapId: String, newName: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.renameUvMap(obj, mapId, newName))
    }

    fun duplicateUvMap(mapId: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.duplicateUvMap(obj, mapId))
    }

    fun deleteUvMap(mapId: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.deleteUvMap(obj, mapId))
    }

    fun setActiveUvMap(mapId: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.setActiveUvMap(obj, mapId))
    }

    fun toggleUvMapVisibility(mapId: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.toggleUvMapVisibility(obj, mapId))
    }

    fun setActiveUvMapResolution(resolution: Int) {
        val obj = resolveActiveUvMeshObject() ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val data = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val activeId = data.activeMap?.id ?: return
        val next = UVMappingEngine.setMapResolution(mesh, data, activeId, resolution, resolution)
        commitUvOutcome(UvOperationOutcome(UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, next), statusMessage = "UV resolution set to ${resolution}px"))
    }

    fun updateUvBakePrepSettings(bakeMarginPx: Int? = null, previewLabel: String? = null, targetTd: Float? = null) {
        val obj = resolveActiveUvMeshObject() ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        var data = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        if (bakeMarginPx != null) data = data.copy(bakeMarginPx = bakeMarginPx.coerceIn(0, 64))
        if (targetTd != null) data = data.copy(targetTexelDensity = targetTd.coerceIn(16f, 8192f))
        if (previewLabel != null && data.activeMap != null) {
            data = UVMappingEngine.setPreviewTextureLabel(data, data.activeMap!!.id, previewLabel)
        }
        commitUvOutcome(UvOperationOutcome(UVRiggingCompatibility.applyUvSafelyToRiggedObject(obj, mesh, data), statusMessage = "Updated UV texture prep settings"))
    }

    // Seam management
    fun markSelectedEdgesAsSeams() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        val mesh = EditableMesh.fromSceneObject(obj)
        val edges = ui.selectedEdges.ifEmpty {
            // Also resolve from selected faces boundary or UV edge selection
            val fromFaces = MeshSelectionSet(ui.selectedVertices, ui.selectedEdges, ui.selectedFaces)
                .resolvedEdges(mesh, ui.editSelectionMode)
            fromFaces.ifEmpty {
                obj.uvData?.activeMap?.let { UVSelectionSystem.syncToMeshSelection(mesh, it, ui.uvSelection).second }.orEmpty()
            }
        }
        if (edges.isEmpty()) {
            _shell.update { it.copy(statusHint = "Select 3D or UV edges first to mark seams") }
            return
        }
        commitUvOutcome(Workspace3DUvController.markOrClearSeams(obj, edges, clear = false, ui.uvSymmetryEnabled, ui.uvSymmetryAxis))
    }

    fun clearSelectedEdgeSeams() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        val mesh = EditableMesh.fromSceneObject(obj)
        val edges = ui.selectedEdges.ifEmpty {
            obj.uvData?.activeMap?.let { UVSelectionSystem.syncToMeshSelection(mesh, it, ui.uvSelection).second }.orEmpty()
        }
        if (edges.isEmpty()) {
            _shell.update { it.copy(statusHint = "Select seam edges to clear") }
            return
        }
        commitUvOutcome(Workspace3DUvController.markOrClearSeams(obj, edges, clear = true, ui.uvSymmetryEnabled, ui.uvSymmetryAxis))
    }

    fun clearAllUvSeams() {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(Workspace3DUvController.clearAllSeams(obj))
    }

    fun autoSuggestUvSeams() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        commitUvOutcome(
            Workspace3DUvController.autoSuggestSeams(
                obj, ui.smartUvSettings.angleThresholdDeg, ui.smartUvSettings.seamSensitivity, ui.uvSymmetryEnabled
            )
        )
    }

    fun selectAllUvSeamsIn3D() {
        val obj = resolveActiveUvMeshObject() ?: return
        val seams = obj.uvData?.seamSet().orEmpty()
        _ui3D.update { it.copy(selectedEdges = seams, editSelectionMode = EditSelectionMode.EDGE) }
        _shell.update { it.copy(statusHint = "Selected ${seams.size} UV seam edge(s)") }
        _renderTick.value++
    }

    fun selectUvSeamLoopsIn3D() {
        val obj = resolveActiveUvMeshObject() ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val data = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val loop = SeamManagementSystem.selectSeamLoops(mesh, data, _ui3D.value.selectedEdges, followGeometryLoop = true)
        _ui3D.update { it.copy(selectedEdges = loop, editSelectionMode = EditSelectionMode.EDGE) }
        _shell.update { it.copy(statusHint = "Selected seam loop (${loop.size} edges)") }
        _renderTick.value++
    }

    // UV 2D Selection actions
    fun tapSelectUv(u: Float, v: Float, hitRadiusUv: Float, additive: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val map = _ui3D.value.pendingUvPreview?.previewUvData?.activeMap ?: obj.uvData?.activeMap ?: return
        val next = UVSelectionSystem.pickTap(map, u, v, hitRadiusUv, _ui3D.value.uvSelection, additive)
        _ui3D.update { it.copy(uvSelection = next) }
    }

    fun boxSelectUv(u0: Float, v0: Float, u1: Float, v1: Float, additive: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val map = obj.uvData?.activeMap ?: return
        val next = UVSelectionSystem.boxSelect(map, u0, v0, u1, v1, _ui3D.value.uvSelection, additive)
        _ui3D.update { it.copy(uvSelection = next) }
    }

    fun lassoSelectUv(poly: List<Pair<Float, Float>>, additive: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val map = obj.uvData?.activeMap ?: return
        val next = UVSelectionSystem.lassoSelect(map, poly, _ui3D.value.uvSelection, additive)
        _ui3D.update { it.copy(uvSelection = next) }
    }

    fun selectAllUvs() {
        val map = resolveActiveUvMeshObject()?.uvData?.activeMap ?: return
        _ui3D.update { it.copy(uvSelection = UVSelectionSystem.selectAll(map, it.uvSelection.mode)) }
    }

    fun clearUvSelection() {
        _ui3D.update { it.copy(uvSelection = UVSelectionSystem.clearSelection(it.uvSelection.mode)) }
    }

    fun invertUvSelection() {
        val map = resolveActiveUvMeshObject()?.uvData?.activeMap ?: return
        _ui3D.update { it.copy(uvSelection = UVSelectionSystem.invertSelection(map, it.uvSelection)) }
    }

    fun selectUvSmart(kind: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        val mesh = EditableMesh.fromSceneObject(obj)
        val map = UVMappingEngine.ensureUvData(mesh, obj.uvData).activeMap ?: return
        val next = when (kind) {
            "linked" -> UVSelectionSystem.selectLinkedUvs(map, _ui3D.value.uvSelection)
            "overlapping" -> UVSelectionSystem.selectOverlappingUvs(mesh, map, includeIntentional = false)
            "pinned" -> UVSelectionSystem.selectPinnedUvs(map)
            "distorted" -> UVSelectionSystem.selectDistortedUvs(mesh, map)
            "oob" -> UVSelectionSystem.selectOutOfBoundsUvs(map)
            "boundaries" -> UVSelectionSystem.selectBoundaryUvs(map)
            else -> _ui3D.value.uvSelection
        }
        _ui3D.update { it.copy(uvSelection = next) }
        val cnt = maxOf(next.selectedUvVertices.size, next.selectedUvEdges.size, next.selectedFaces.size, next.selectedIslandIds.size)
        _shell.update { it.copy(statusHint = "Selected $cnt $kind UV element(s)") }
    }

    fun selectUvIslandById(islandId: String, additive: Boolean = false) {
        _ui3D.update { st ->
            val cur = if (additive) st.uvSelection.selectedIslandIds else emptySet()
            val next = if (additive && islandId in cur) cur - islandId else cur + islandId
            st.copy(uvSelection = UvSelectionState(mode = UvSelectionMode.ISLAND, selectedIslandIds = next))
        }
    }

    fun selectUvValidationIssue(issue: UvValidationIssue) {
        val sel = when {
            issue.affectedFaces.isNotEmpty() -> UvSelectionState(UvSelectionMode.FACE, selectedFaces = issue.affectedFaces)
            issue.affectedIslandIds.isNotEmpty() -> UvSelectionState(UvSelectionMode.ISLAND, selectedIslandIds = issue.affectedIslandIds)
            issue.affectedUvVertices.isNotEmpty() -> UvSelectionState(UvSelectionMode.VERTEX, selectedUvVertices = issue.affectedUvVertices)
            else -> return
        }
        _ui3D.update { it.copy(uvSelection = sel) }
        _shell.update { it.copy(statusHint = "Highlighted: ${issue.title}") }
    }

    // Manual UV Transform, Pin, Relax, Optimize, Straighten, Symmetry, Island Ops
    fun dragTransformUv(du: Float, dv: Float, tool: UvTransformTool) {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        val outcome = Workspace3DUvController.transformActiveMap(obj, "${tool.label} UVs") { mesh, map ->
            val verts = UVSelectionSystem.resolveSelectedUvVertices(map, ui.uvSelection)
            when (tool) {
                UvTransformTool.MOVE -> {
                    if (ui.uvSymmetryEnabled && verts.isNotEmpty()) {
                        UVSymmetrySystem.applySymmetricalMove(mesh, map, verts, du, dv, ui.uvSymmetryAxis)
                    } else {
                        UVTransformTools.moveUvs(mesh, map, verts, du, dv)
                    }
                }
                UvTransformTool.ROTATE -> UVTransformTools.rotateUvs(mesh, map, verts, angleDeg = (du - dv) * 180f)
                UvTransformTool.SCALE -> {
                    val f = (1f + (du + dv) * 1.8f).coerceIn(0.25f, 4f)
                    UVTransformTools.scaleUvs(mesh, map, verts, f, f)
                }
                else -> map
            }
        }
        commitUvOutcome(outcome, isContinuous = true)
    }

    fun finishDragTransformUv() {
        val obj = resolveActiveUvMeshObject()
        val ui = _ui3D.value
        if (obj != null && (ui.uvSnapToGrid || ui.uvSnapToPixels)) {
            val outcome = Workspace3DUvController.transformActiveMap(obj, "Snap UVs") { mesh, map ->
                val verts = UVSelectionSystem.resolveSelectedUvVertices(map, ui.uvSelection)
                var m = map
                if (ui.uvSnapToGrid) m = UVTransformTools.snapToGrid(mesh, m, verts, ui.uvGridSubdivisions)
                if (ui.uvSnapToPixels) m = UVTransformTools.snapToPixels(mesh, m, verts, m.textureWidth, m.textureHeight)
                m
            }
            commitUvOutcome(outcome, isContinuous = true)
        }
        finishInteractiveEdit3D()
    }

    fun applyUvNumericTransform(transform: UvNumericTransform) {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Numeric UV Transform") { mesh, map ->
                val verts = UVSelectionSystem.resolveSelectedUvVertices(map, ui.uvSelection)
                UVTransformTools.applyNumericTransform(mesh, map, verts, transform, useSelectionCentroid = true)
            }
        )
    }

    fun mirrorSelectedUvs(horizontal: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, if (horizontal) "Mirror UVs H" else "Mirror UVs V") { mesh, map ->
                UVTransformTools.mirrorUvs(mesh, map, UVSelectionSystem.resolveSelectedUvVertices(map, sel), horizontal)
            }
        )
    }

    fun flipSelectedUvIslands(horizontal: Boolean = true) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Flip UV Island(s)") { mesh, map ->
                UVTransformTools.flipIslands(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel), horizontal)
            }
        )
    }

    fun alignUvIslands(mode: UvAlignMode) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, mode.label) { mesh, map ->
                UVTransformTools.alignOrDistributeIslands(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel), mode)
            }
        )
    }

    fun pinOrUnpinSelectedUvs(pin: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, if (pin) "Pin UVs" else "Unpin UVs") { _, map ->
                val verts = UVSelectionSystem.resolveSelectedUvVertices(map, sel)
                if (pin) UVTransformTools.pinVertices(map, verts) else UVTransformTools.unpinVertices(map, verts)
            }
        )
    }

    fun relaxSelectedUvs(iterations: Int = 8) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Relax UVs") { mesh, map ->
                UVTransformTools.relaxUvs(mesh, map, UVSelectionSystem.resolveSelectedUvVertices(map, sel), iterations, 0.42f)
            }
        )
    }

    fun optimizeSelectedUvs() {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Optimize UV Stretch") { mesh, map ->
                UVTransformTools.optimizeUvs(mesh, map, UVSelectionSystem.resolveSelectedUvVertices(map, sel), iterations = 10)
            }
        )
    }

    fun snapSelectedUvsNow(toPixels: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, if (toPixels) "Snap UVs to Pixels" else "Snap UVs to Grid") { mesh, map ->
                val verts = UVSelectionSystem.resolveSelectedUvVertices(map, ui.uvSelection)
                if (toPixels) UVTransformTools.snapToPixels(mesh, map, verts)
                else UVTransformTools.snapToGrid(mesh, map, verts, ui.uvGridSubdivisions)
            }
        )
    }

    fun straightenSelectedUvs(wholeIslandBoundary: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, if (wholeIslandBoundary) "Straighten Island Bounds" else "Straighten UV Edges") { mesh, map ->
                if (wholeIslandBoundary) {
                    UVIslandManager.straightenIslandBoundaries(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel))
                } else {
                    UVIslandManager.straightenUvEdges(mesh, map, sel.selectedUvEdges)
                }
            }
        )
    }

    fun applySymmetryMatchUvs(overlapMirrored: Boolean) {
        val obj = resolveActiveUvMeshObject() ?: return
        val axis = _ui3D.value.uvSymmetryAxis
        val label = if (overlapMirrored) "Generate Mirrored Overlapping UVs (${axis.name})" else "Match Symmetrical UVs (${axis.name})"
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, label) { mesh, map ->
                UVSymmetrySystem.matchLeftRightUvs(mesh, map, axis, mirrorCenterU = 0.5f, overlapMirrored = overlapMirrored)
            }
        )
    }

    // Island CRUD
    fun splitSelectedUvIsland() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Split UV Island") { mesh, map ->
                val faces = UVSelectionSystem.resolveSelectedFaces(map, ui.uvSelection).ifEmpty { ui.selectedFaces }
                if (faces.isEmpty()) map else UVIslandManager.splitIsland(mesh, map, faces)
            }
        )
    }

    fun mergeSelectedUvIslands() {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Merge Compatible UV Islands") { mesh, map ->
                UVIslandManager.mergeCompatibleIslands(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel)).first
            }
        )
    }

    fun duplicateSelectedUvIsland() {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Detach / Offset Island UVs") { mesh, map ->
                UVIslandManager.detachDuplicateIslandUvs(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel))
            }
        )
    }

    fun deleteSelectedFaceUvs() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Delete Selected Face UVs") { mesh, map ->
                val faces = UVSelectionSystem.resolveSelectedFaces(map, ui.uvSelection).ifEmpty { ui.selectedFaces }
                if (faces.isEmpty()) map else UVIslandManager.deleteUvForFaces(mesh, map, faces)
            }
        )
    }

    fun renameUvIsland(islandId: String, newName: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Rename UV Island") { _, map ->
                UVIslandManager.renameIsland(map, islandId, newName)
            }
        )
    }

    fun groupSelectedUvIslands(groupName: String) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Group UV Islands") { _, map ->
                UVIslandManager.groupIslands(map, UVSelectionSystem.resolveSelectedIslands(map, sel), groupName)
            }
        )
    }

    fun moveSelectedUvIslandsToUdim(udimTile: Int) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Move to UDIM $udimTile") { mesh, map ->
                UVIslandManager.moveIslandsToUdimTile(mesh, map, UVSelectionSystem.resolveSelectedIslands(map, sel), udimTile)
            }
        )
    }

    // Packing & Texel Density
    fun packActiveUvIslands() {
        val obj = resolveActiveUvMeshObject() ?: return
        val ui = _ui3D.value
        val selIds = obj.uvData?.activeMap?.let { UVSelectionSystem.resolveSelectedIslands(it, ui.uvSelection) }.orEmpty()
        commitUvOutcome(Workspace3DUvController.packIslands(obj, ui.uvPackingSettings, selIds))
    }

    fun applyTargetTexelDensity(targetPxPerMeter: Float, preserveRelative: Boolean = false) {
        val obj = resolveActiveUvMeshObject() ?: return
        val sel = _ui3D.value.uvSelection
        val outcome = Workspace3DUvController.transformActiveMap(obj, "Set Texel Density ${targetPxPerMeter.toInt()} px/m") { mesh, map ->
            TexelDensityManager.applyTargetDensity(
                mesh, map, targetPxPerMeter, UVSelectionSystem.resolveSelectedIslands(map, sel), preserveRelative
            )
        }
        val withTarget = outcome.updatedObject.copy(uvData = outcome.updatedObject.uvData?.copy(targetTexelDensity = targetPxPerMeter))
        commitUvOutcome(outcome.copy(updatedObject = withTarget))
    }

    fun matchIslandTexelDensity() {
        val obj = resolveActiveUvMeshObject() ?: return
        val refId = _ui3D.value.uvSelection.selectedIslandIds.firstOrNull()
        commitUvOutcome(
            Workspace3DUvController.transformActiveMap(obj, "Matched island texel density") { mesh, map ->
                TexelDensityManager.matchIslandsDensity(mesh, map, refId)
            }
        )
    }

    // Multi-Object UV workflows (never merges 3D meshes!)
    fun batchUnwrapSelectedObjects() {
        val scene = _shell.value.project?.state3D ?: return
        val targets = Workspace3DUvController.resolveSelectedMeshObjects(scene, _ui3D.value)
        if (targets.isEmpty()) return
        val ui = _ui3D.value
        val updated = MultiObjectUVManager.batchUnwrap(
            targets, ui.uvUnwrapMethod, ui.smartUvSettings, ui.uvProjectionSettings, ui.uvPackingSettings, _liveCamera3D.value
        ).associateBy { it.id }
        mutateProject(statusMsg = "Batch unwrapped ${updated.size} object(s) (${ui.uvUnwrapMethod.shortLabel})") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { updated[it.id] ?: it }))
        }
        _ui3D.update { it.copy(uvRevision = it.uvRevision + 1) }
    }

    fun packSharedAtlasAcrossSelectedObjects() {
        val scene = _shell.value.project?.state3D ?: return
        val targets = scene.objects.filter { it.id in _ui3D.value.selectedObjectIds && it.kind == ObjectKind3D.MESH }
            .ifEmpty { scene.objects.filter { it.kind == ObjectKind3D.MESH && it.isVisible } }
        if (targets.size < 2) {
            _shell.update { it.copy(statusHint = "Select 2+ visible meshes for shared atlas packing") }
            return
        }
        val packed = MultiObjectUVManager.packSharedAtlas(targets, _ui3D.value.uvPackingSettings).associateBy { it.id }
        mutateProject(statusMsg = "Packed ${packed.size} separate meshes into shared UV atlas") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { packed[it.id] ?: it }))
        }
        _ui3D.update { it.copy(uvRevision = it.uvRevision + 1) }
    }

    fun matchTexelDensityAcrossSelectedObjects() {
        val scene = _shell.value.project?.state3D ?: return
        val targets = scene.objects.filter { it.id in _ui3D.value.selectedObjectIds && it.kind == ObjectKind3D.MESH }
            .ifEmpty { scene.objects.filter { it.kind == ObjectKind3D.MESH && it.isVisible } }
        if (targets.size < 2) {
            _shell.update { it.copy(statusHint = "Select 2+ visible meshes to match texel density") }
            return
        }
        val matched = MultiObjectUVManager.matchTexelDensityAcrossObjects(targets).associateBy { it.id }
        mutateProject(statusMsg = "Matched texel density across ${matched.size} meshes") { doc ->
            doc.copy(state3D = doc.state3D.copy(objects = doc.state3D.objects.map { matched[it.id] ?: it }))
        }
        _ui3D.update { it.copy(uvRevision = it.uvRevision + 1) }
    }

    // Validation & Safe Auto-Fix
    fun runUvValidation() {
        val obj = resolveActiveUvMeshObject() ?: return
        val report = Workspace3DUvController.validateObject(obj)
        _ui3D.update { it.copy(lastUvValidationReport = report) }
        _shell.update { it.copy(statusHint = "UV Score ${report.score}/100 · ${report.summary}") }
    }

    fun runUvAutoFix(allowRemoveIntentionalOverlaps: Boolean = false) {
        val obj = resolveActiveUvMeshObject() ?: return
        val outcome = Workspace3DUvController.autoFixObject(obj, allowRemoveIntentionalOverlaps)
        commitUvOutcome(outcome)
    }

    fun inspectUvExportCompatibility(formatId: FileFormatId): UvExportCompatibilityReport? {
        val doc = _shell.value.project ?: return null
        val uScene = Universal3DEngine.fromProjectDocument(doc)
        return UVImportExportAdapter.inspectUvExportCompatibility(formatId, uScene)
    }

    // ======================== DYNAMIC HEADER TOOL & FLOATING PRECISION CONTROLLER ========================

    fun activeFeatures3D(scene: Workspace3DDocument? = _shell.value.project?.state3D): List<HeaderActiveFeature> {
        val ui = _ui3D.value
        val features = ArrayList<HeaderActiveFeature>(6)
        when (ui.mode) {
            Mode3D.EDIT -> features += HeaderActiveFeature("mode_edit", "Edit Mode", true)
            Mode3D.SCULPT -> features += HeaderActiveFeature("mode_sculpt", "Sculpt Mode", true)
            Mode3D.SKELETON -> features += HeaderActiveFeature("mode_skeleton", "Skeleton Mode", true)
            Mode3D.RIGGING -> features += HeaderActiveFeature("mode_rigging", "Rigging Mode", true)
            Mode3D.UV_EDIT -> features += HeaderActiveFeature("mode_uv", "UV Edit Mode", true)
            Mode3D.TEXTURE_PAINT -> features += HeaderActiveFeature("mode_paint", "3D Texture Paint", true)
            Mode3D.ANIMATE -> features += HeaderActiveFeature("mode_animate", "Animate Mode", true)
            Mode3D.OBJECT -> Unit
        }
        val hasSeparateOpFeature = (ui.mode == Mode3D.OBJECT && (ui.objectMoveMode || ui.activeBottomOp in setOf(
            BottomOp3D.MOVE, BottomOp3D.ROTATE, BottomOp3D.SCALE,
            BottomOp3D.STRETCH, BottomOp3D.TAPER, BottomOp3D.UNIFORM_THICKNESS, BottomOp3D.AXIS_CONSTRAINT
        ))) || (ui.mode == Mode3D.EDIT && ui.activeBottomOp in setOf(
            BottomOp3D.MOVE, BottomOp3D.ROTATE, BottomOp3D.SCALE,
            BottomOp3D.STRETCH, BottomOp3D.TAPER, BottomOp3D.INSET, BottomOp3D.BEVEL, BottomOp3D.AXIS_CONSTRAINT
        ))
        if (hasSeparateOpFeature) {
            features += HeaderActiveFeature("bottom_op", ui.activeBottomOp.label, true)
        }
        if (ui.precisionController.enabled) {
            features += HeaderActiveFeature("precision_controller", "Precision Controller", true)
        }
        if (ui.mode == Mode3D.EDIT && ui.boxSelectMode) {
            features += HeaderActiveFeature("box_select", "Box Select", true)
        }
        if (ui.proportionalEditing) {
            features += HeaderActiveFeature("proportional", "Proportional Edit", true)
        }
        if (ui.mode == Mode3D.SKELETON && ui.tapToPlaceBoneMode) {
            features += HeaderActiveFeature("tap_place_bone", "Tap Place Bone", true)
        }
        if (ui.mode == Mode3D.RIGGING && ui.weightPaintMode) {
            features += HeaderActiveFeature("weight_paint", "Weight Paint Brush", true)
        }
        if (ui.isolatedObjectIds.isNotEmpty()) {
            features += HeaderActiveFeature("isolate_selected", "Isolate Selected", true)
        }
        if (scene != null && scene.snapMode != SnapMode.NONE) {
            features += HeaderActiveFeature("grid_snap", "Grid Snap", true)
        }
        return features
    }

    fun onDynamicHeaderToolClick3D() {
        val ui = _ui3D.value
        val features = activeFeatures3D()
        if (features.size > 1) return // Multi-feature popover handles individual toggles
        when {
            ui.lastSelectedTool3D == null && !ui.precisionController.enabled -> return // Neutral disabled: do not activate any tool
            ui.lastSelectedTool3D == null && ui.precisionController.enabled -> {
                setPrecisionControllerEnabled3D(false)
            }
            ui.isHeaderToolActive -> deactivateHeaderTool3D()
            else -> reactivateHeaderTool3D()
        }
    }

    fun deactivateHeaderTool3D() {
        val ui = _ui3D.value
        val tool = ui.lastSelectedTool3D ?: return
        when (tool) {
            SelectedTool3D.EDIT -> closeModeAndSubPanels3D(
                leftPagesToClose = setOf(
                    LeftPanelPage3D.EDIT_MODE,
                    LeftPanelPage3D.MESH_EDITING,
                    LeftPanelPage3D.BOOLEAN_HARD_SURFACE
                ),
                rightPagesToClose = emptySet()
            )
            SelectedTool3D.SCULPT -> closeModeAndSubPanels3D(
                leftPagesToClose = setOf(LeftPanelPage3D.SCULPTING),
                rightPagesToClose = emptySet()
            )
            SelectedTool3D.SKELETON -> closeModeAndSubPanels3D(
                leftPagesToClose = setOf(LeftPanelPage3D.SKELETON_STUDIO, LeftPanelPage3D.IK_CONSTRAINTS_STUDIO),
                rightPagesToClose = setOf(RightPanelPage3D.BONE_RIG_PROPERTIES)
            )
            SelectedTool3D.RIGGING -> closeModeAndSubPanels3D(
                leftPagesToClose = setOf(LeftPanelPage3D.RIGGING_STUDIO, LeftPanelPage3D.RIG_VALIDATION_POSE),
                rightPagesToClose = setOf(RightPanelPage3D.BONE_RIG_PROPERTIES)
            )
            SelectedTool3D.UV_EDIT -> closeModeAndSubPanels3D(
                leftPagesToClose = setOf(
                    LeftPanelPage3D.UV_UNWRAP_STUDIO,
                    LeftPanelPage3D.UV_SEAMS_ISLANDS,
                    LeftPanelPage3D.UV_PACK_DENSITY,
                    LeftPanelPage3D.UV_VALIDATION_PREP
                ),
                rightPagesToClose = setOf(RightPanelPage3D.UV_PROPERTIES)
            )
            SelectedTool3D.TEXTURE_PAINT -> {
                _ui3D.update { it.copy(texture2DEditorOpen = false) }
                closeModeAndSubPanels3D(
                    leftPagesToClose = setOf(LeftPanelPage3D.TEXTURE_PAINT_STUDIO),
                    rightPagesToClose = emptySet()
                )
            }
            SelectedTool3D.ANIMATE -> {
                _ui3D.update { it.copy(animDockExpanded = false, animGraphExpanded = false) }
                closeModeAndSubPanels3D(
                    leftPagesToClose = setOf(LeftPanelPage3D.ANIMATION_STUDIO),
                    rightPagesToClose = setOf(RightPanelPage3D.ANIMATION)
                )
            }
            SelectedTool3D.MOVE,
            SelectedTool3D.ROTATE,
            SelectedTool3D.SCALE,
            SelectedTool3D.STRETCH,
            SelectedTool3D.TAPER,
            SelectedTool3D.UNIFORM_THICKNESS,
            SelectedTool3D.EXTRUDE,
            SelectedTool3D.INSET,
            SelectedTool3D.BEVEL,
            SelectedTool3D.LOOP_CUT,
            SelectedTool3D.KNIFE,
            SelectedTool3D.AXIS_CONSTRAINT -> {
                _ui3D.update {
                    it.copy(
                        activeBottomOp = BottomOp3D.SELECT,
                        objectMoveMode = false,
                        transformTool = TransformTool3D.SELECT
                    )
                }
                _shell.update { it.copy(statusHint = "${tool.label} deactivated") }
            }
        }
        _renderTick.value++
    }

    private fun closeModeAndSubPanels3D(
        leftPagesToClose: Set<LeftPanelPage3D>,
        rightPagesToClose: Set<RightPanelPage3D>
    ) {
        val current = _ui3D.value
        val prunedLeft = current.leftNavStack.filterNot { it in leftPagesToClose }.ifEmpty { listOf(LeftPanelPage3D.MAIN_MENU) }
        val prunedRight = current.rightNavStack.filterNot { it in rightPagesToClose }.ifEmpty { listOf(RightPanelPage3D.MAIN_MENU) }

        set3DMode(Mode3D.OBJECT)
        _ui3D.update { st ->
            st.copy(
                leftNavStack = prunedLeft,
                rightNavStack = prunedRight
            )
        }
    }

    fun reactivateHeaderTool3D() {
        val tool = _ui3D.value.lastSelectedTool3D ?: return
        when (tool) {
            SelectedTool3D.EDIT -> set3DMode(Mode3D.EDIT)
            SelectedTool3D.SCULPT -> set3DMode(Mode3D.SCULPT)
            SelectedTool3D.SKELETON -> set3DMode(Mode3D.SKELETON)
            SelectedTool3D.RIGGING -> set3DMode(Mode3D.RIGGING)
            SelectedTool3D.UV_EDIT -> set3DMode(Mode3D.UV_EDIT)
            SelectedTool3D.TEXTURE_PAINT -> set3DMode(Mode3D.TEXTURE_PAINT)
            SelectedTool3D.ANIMATE -> set3DMode(Mode3D.ANIMATE)
            SelectedTool3D.MOVE -> selectBottomOp3D(BottomOp3D.MOVE)
            SelectedTool3D.ROTATE -> selectBottomOp3D(BottomOp3D.ROTATE)
            SelectedTool3D.SCALE -> selectBottomOp3D(BottomOp3D.SCALE)
            SelectedTool3D.STRETCH -> selectBottomOp3D(BottomOp3D.STRETCH)
            SelectedTool3D.TAPER -> selectBottomOp3D(BottomOp3D.TAPER)
            SelectedTool3D.UNIFORM_THICKNESS -> selectBottomOp3D(BottomOp3D.UNIFORM_THICKNESS)
            SelectedTool3D.EXTRUDE -> selectBottomOp3D(BottomOp3D.EXTRUDE)
            SelectedTool3D.INSET -> selectBottomOp3D(BottomOp3D.INSET)
            SelectedTool3D.BEVEL -> selectBottomOp3D(BottomOp3D.BEVEL)
            SelectedTool3D.LOOP_CUT -> {
                _ui3D.update { it.copy(activeBottomOp = BottomOp3D.LOOP_CUT, lastSelectedTool3D = SelectedTool3D.LOOP_CUT) }
            }
            SelectedTool3D.KNIFE -> {
                _ui3D.update { it.copy(activeBottomOp = BottomOp3D.KNIFE, lastSelectedTool3D = SelectedTool3D.KNIFE) }
            }
            SelectedTool3D.AXIS_CONSTRAINT -> selectBottomOp3D(BottomOp3D.AXIS_CONSTRAINT)
        }
    }

    fun toggleHeaderFeature3D(featureId: String) {
        when (featureId) {
            "mode_edit" -> closeModeAndSubPanels3D(
                setOf(LeftPanelPage3D.EDIT_MODE, LeftPanelPage3D.MESH_EDITING, LeftPanelPage3D.BOOLEAN_HARD_SURFACE),
                emptySet()
            )
            "mode_sculpt" -> closeModeAndSubPanels3D(setOf(LeftPanelPage3D.SCULPTING), emptySet())
            "mode_skeleton" -> closeModeAndSubPanels3D(
                setOf(LeftPanelPage3D.SKELETON_STUDIO, LeftPanelPage3D.IK_CONSTRAINTS_STUDIO),
                setOf(RightPanelPage3D.BONE_RIG_PROPERTIES)
            )
            "mode_rigging" -> closeModeAndSubPanels3D(
                setOf(LeftPanelPage3D.RIGGING_STUDIO, LeftPanelPage3D.RIG_VALIDATION_POSE),
                setOf(RightPanelPage3D.BONE_RIG_PROPERTIES)
            )
            "mode_uv" -> closeModeAndSubPanels3D(
                setOf(LeftPanelPage3D.UV_UNWRAP_STUDIO, LeftPanelPage3D.UV_SEAMS_ISLANDS, LeftPanelPage3D.UV_PACK_DENSITY, LeftPanelPage3D.UV_VALIDATION_PREP),
                setOf(RightPanelPage3D.UV_PROPERTIES)
            )
            "mode_paint" -> {
                _ui3D.update { it.copy(texture2DEditorOpen = false) }
                closeModeAndSubPanels3D(setOf(LeftPanelPage3D.TEXTURE_PAINT_STUDIO), emptySet())
            }
            "mode_animate" -> {
                _ui3D.update { it.copy(animDockExpanded = false, animGraphExpanded = false) }
                closeModeAndSubPanels3D(setOf(LeftPanelPage3D.ANIMATION_STUDIO), setOf(RightPanelPage3D.ANIMATION))
            }
            "bottom_op" -> _ui3D.update {
                it.copy(
                    activeBottomOp = BottomOp3D.SELECT,
                    objectMoveMode = false,
                    transformTool = TransformTool3D.SELECT
                )
            }
            "precision_controller" -> setPrecisionControllerEnabled3D(false)
            "box_select" -> if (_ui3D.value.boxSelectMode) toggleBoxSelectMode3D()
            "proportional" -> setProportionalEditing(false)
            "tap_place_bone" -> if (_ui3D.value.tapToPlaceBoneMode) toggleTapToPlaceBoneMode()
            "weight_paint" -> if (_ui3D.value.weightPaintMode) toggleWeightPaintMode()
            "isolate_selected" -> if (_ui3D.value.isolatedObjectIds.isNotEmpty()) toggleIsolateSelected3D()
            "grid_snap" -> update3DScene("Grid Snap Off") { it.copy(snapMode = SnapMode.NONE) }
        }
    }

    fun activeFeatures2D(): List<HeaderActiveFeature> {
        val ui = _ui2D.value
        val features = ArrayList<HeaderActiveFeature>(3)
        if (ui.toolActive2D) {
            features += HeaderActiveFeature("tool_2d", ui.activeTool.label, true)
        }
        if (ui.precisionController.enabled) {
            features += HeaderActiveFeature("precision_controller", "Precision Controller", true)
        }
        if (ui.precisionMode) {
            features += HeaderActiveFeature("precision_reticle", "Selection Reticle", true)
        }
        return features
    }

    fun onDynamicHeaderToolClick2D() {
        val features = activeFeatures2D()
        if (features.size > 1) return
        val cur = _ui2D.value
        if (cur.toolActive2D) {
            deactivateActiveTool2D()
        } else {
            _ui2D.update { it.copy(toolActive2D = true) }
            _shell.update { it.copy(contextualToolbarVisible = true, statusHint = "Tool reactivated: ${cur.activeTool.label}") }
        }
    }

    private fun deactivateActiveTool2D() {
        val cur = _ui2D.value
        _ui2D.update {
            it.copy(
                toolActive2D = false,
                cropRect = if (it.activeTool == Tool2D.CROP) null else it.cropRect
            )
        }
        // Close only tool-specific floating contextual strip; never close the Right Panel itself
        _shell.update { sh ->
            sh.copy(
                contextualToolbarVisible = false,
                statusHint = "${cur.activeTool.label} deactivated"
            )
        }
    }

    fun toggleHeaderFeature2D(featureId: String) {
        when (featureId) {
            "tool_2d" -> deactivateActiveTool2D()
            "precision_controller" -> setPrecisionControllerEnabled2D(false)
            "precision_reticle" -> if (_ui2D.value.precisionMode) toggle2DPrecisionMode()
        }
    }

    // ---- Floating Precision Controller (3D) ----

    fun togglePrecisionController3D() {
        setPrecisionControllerEnabled3D(!_ui3D.value.precisionController.enabled)
    }

    fun setPrecisionControllerEnabled3D(enabled: Boolean) {
        // Independent from selected editing tool: never resets mode, activeBottomOp, transformTool, or lastSelectedTool3D
        _ui3D.update { st ->
            st.copy(precisionController = st.precisionController.copy(enabled = enabled))
        }
        _shell.update {
            it.copy(statusHint = if (enabled) "Precision Controller ON — 1-finger drag orbits camera" else "Precision Controller OFF — direct touch editing restored")
        }
    }

    fun updatePrecisionControllerPosition3D(
        dxPx: Float,
        dyPx: Float,
        workspaceWidthPx: Float,
        workspaceHeightPx: Float,
        panelWidthPx: Float,
        panelHeightPx: Float
    ) {
        val maxX = (workspaceWidthPx - panelWidthPx).coerceAtLeast(0f)
        val maxY = (workspaceHeightPx - panelHeightPx).coerceAtLeast(0f)
        _ui3D.update { st ->
            val cur = st.precisionController
            st.copy(
                precisionController = cur.copy(
                    offsetX = (cur.offsetX + dxPx).coerceIn(0f, maxX),
                    offsetY = (cur.offsetY + dyPx).coerceIn(0f, maxY)
                )
            )
        }
    }

    fun updatePrecisionControllerSettings3D(
        sizeScale: Float? = null,
        sensitivity: Float? = null,
        settingsExpanded: Boolean? = null
    ) {
        _ui3D.update { st ->
            val cur = st.precisionController
            st.copy(
                precisionController = cur.copy(
                    sizeScale = sizeScale?.coerceIn(0.75f, 1.35f) ?: cur.sizeScale,
                    sensitivity = sensitivity?.coerceIn(0.10f, 2.50f) ?: cur.sensitivity,
                    settingsExpanded = settingsExpanded ?: cur.settingsExpanded
                )
            )
        }
    }

    fun applyPrecisionNudge3D(dxPx: Float, dyPx: Float, isContinuous: Boolean = true) {
        val ui = _ui3D.value
        val sens = ui.precisionController.sensitivity.coerceIn(0.10f, 2.50f)
        val scene = _shell.value.project?.state3D ?: return
        val cam = _liveCamera3D.value
        val origin = _worldTelemetry.value.worldOrigin
        val maxDist = _worldTelemetry.value.adaptiveRenderDistanceMeters

        val scaledDx = dxPx * sens
        val scaledDy = dyPx * sens

        when (ui.mode) {
            Mode3D.EDIT -> {
                val activeId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull() ?: return
                val obj = scene.objects.firstOrNull { it.id == activeId } ?: return
                val selSet = MeshSelectionSet(ui.selectedVertices, ui.selectedEdges, ui.selectedFaces)
                val mesh = EditableMesh.fromSceneObject(obj)
                val resolved = selSet.resolvedVertices(mesh, ui.editSelectionMode)
                if (resolved.isEmpty()) {
                    // Transform selected object subtly if no component selection exists yet
                    val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxDist, 800f, 600f)
                    applyObjectTransformDelta3D(scaledDx, scaledDy, mats.camRight, mats.camUp, isContinuous)
                } else {
                    val tool = if (ui.transformTool == TransformTool3D.SELECT) TransformTool3D.MOVE else ui.transformTool
                    val step = (cam.distance * 0.0020).toFloat().coerceIn(0.001f, 1.5f)
                    val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxDist, 800f, 600f)
                    val deltaWorld = mats.camRight * (scaledDx * step) - mats.camUp * (scaledDy * step)
                    val ax = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) deltaWorld.x else 0f
                    val ay = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) deltaWorld.y else 0f
                    val az = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) deltaWorld.z else 0f
                    val modified = MeshEditingEngine.transformVertices(
                        mesh = mesh,
                        selectedVerts = resolved,
                        tool = tool,
                        dx = ax,
                        dy = ay,
                        dz = az,
                        axisConstraint = ui.axisConstraint,
                        proportional = ui.proportionalEditing,
                        proportionalRadius = ui.proportionalRadius,
                        symmetryX = ui.mirrorX,
                        symmetryY = ui.mirrorY,
                        symmetryZ = ui.mirrorZ
                    )
                    val syncedUv = UVMeshIntegration.syncAfterEdit(mesh, modified, obj.uvData, "Precision Edit")
                    val customBase = modified.toCustomMeshData(
                        meshId = obj.customMesh?.meshId ?: "edit_${obj.id}",
                        summaryOverride = "Edited (${modified.vertices.size}v / ${modified.faces.size}f)"
                    )
                    val custom = syncedUv?.activeMap?.let { customBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(modified, it)) } ?: customBase
                    updateObjectById3D(obj.id, "Precision Edit", isContinuous = isContinuous) {
                        obj.copy(customMesh = custom, uvData = syncedUv)
                    }
                }
            }
            Mode3D.SCULPT -> {
                val activeId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull() ?: return
                val obj = scene.objects.firstOrNull { it.id == activeId } ?: return
                val updated = Workspace3DPhase2Controller.applySculptDrag(
                    obj = obj,
                    allObjects = scene.objects,
                    cam = cam,
                    origin = origin,
                    maxRenderDist = maxDist,
                    dxPx = scaledDx,
                    dyPx = scaledDy,
                    ptrX = 400f,
                    ptrY = 300f,
                    viewW = 800f,
                    viewH = 600f,
                    ui3D = ui
                ) ?: return
                updateObjectById3D(obj.id, "Precision ${ui.activeSculptBrush.label}", isContinuous = isContinuous) { updated }
            }
            Mode3D.SKELETON, Mode3D.RIGGING -> {
                val armObj = resolveTargetArmatureFromList(scene.objects) ?: return
                val updated = Workspace3DRigController.applySkeletonOrPoseDrag(
                    armObj, scene.objects, cam, origin, maxDist, scaledDx, scaledDy, 800f, 600f, ui
                ) ?: return
                updateObjectById3D(armObj.id, "Precision Rig Transform", isContinuous = isContinuous) { updated }
            }
            else -> {
                val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxDist, 800f, 600f)
                applyObjectTransformDelta3D(scaledDx, scaledDy, mats.camRight, mats.camUp, isContinuous)
            }
        }
    }

    private fun applyObjectTransformDelta3D(
        scaledDx: Float,
        scaledDy: Float,
        camRight: Vec3,
        camUp: Vec3,
        isContinuous: Boolean
    ) {
        val ui = _ui3D.value
        val cam = _liveCamera3D.value
        val tool = when (ui.activeBottomOp) {
            BottomOp3D.ROTATE -> TransformTool3D.ROTATE
            BottomOp3D.SCALE, BottomOp3D.STRETCH, BottomOp3D.UNIFORM_THICKNESS -> TransformTool3D.SCALE
            else -> if (ui.transformTool == TransformTool3D.SELECT) TransformTool3D.MOVE else ui.transformTool
        }
        val step = (cam.distance * 0.0020).coerceIn(0.001, 40.0)
        val deltaWorld = camRight * (scaledDx * step.toFloat()) - camUp * (scaledDy * step.toFloat())
        val ax = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) deltaWorld.x.toDouble() else 0.0
        val ay = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) deltaWorld.y.toDouble() else 0.0
        val az = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) deltaWorld.z.toDouble() else 0.0
        updateSelectedObjects3D("Precision ${tool.label}", isContinuous = isContinuous) { obj ->
            val t = obj.transform
            val nextT = when (tool) {
                TransformTool3D.MOVE, TransformTool3D.SELECT -> t.copy(
                    locX = t.locX + ax, locY = t.locY + ay, locZ = t.locZ + az
                )
                TransformTool3D.ROTATE -> t.copy(
                    rotX = t.rotX + (if (ui.axisConstraint == AxisConstraint3D.X) -scaledDy * 0.45f else 0f),
                    rotY = t.rotY + (if (ui.axisConstraint == AxisConstraint3D.Y || ui.axisConstraint == AxisConstraint3D.ALL) scaledDx * 0.45f else 0f),
                    rotZ = t.rotZ + (if (ui.axisConstraint == AxisConstraint3D.Z) -scaledDy * 0.45f else 0f)
                )
                TransformTool3D.SCALE -> {
                    val f = (1.0 + (scaledDx - scaledDy) * 0.004).coerceIn(0.2, 5.0)
                    t.copy(
                        scaleX = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.X) (t.scaleX * f).coerceAtLeast(0.01) else t.scaleX,
                        scaleY = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Y) (t.scaleY * f).coerceAtLeast(0.01) else t.scaleY,
                        scaleZ = if (ui.axisConstraint == AxisConstraint3D.ALL || ui.axisConstraint == AxisConstraint3D.Z) (t.scaleZ * f).coerceAtLeast(0.01) else t.scaleZ
                    )
                }
            }
            obj.copy(transform = nextT)
        }
    }

    fun applyPrecisionStep3D(sign: Float) {
        val ui = _ui3D.value
        val sens = ui.precisionController.sensitivity.coerceIn(0.10f, 2.50f)
        val scene = _shell.value.project?.state3D ?: return
        val primaryId = ui.primarySelectedObjectId ?: ui.selectedObjectIds.firstOrNull()
        val primary = scene.objects.firstOrNull { it.id == primaryId } ?: scene.objects.firstOrNull { it.id in ui.selectedObjectIds }
        val effectiveRotate = ui.activeBottomOp == BottomOp3D.ROTATE || ui.transformTool == TransformTool3D.ROTATE
        val effectiveScale = ui.activeBottomOp == BottomOp3D.SCALE || ui.activeBottomOp == BottomOp3D.STRETCH || ui.transformTool == TransformTool3D.SCALE

        if (ui.mode == Mode3D.EDIT && primary != null && primary.kind == ObjectKind3D.MESH &&
            ui.activeBottomOp !in setOf(BottomOp3D.UNIFORM_THICKNESS, BottomOp3D.TAPER, BottomOp3D.EXTRUDE, BottomOp3D.INSET, BottomOp3D.BEVEL)
        ) {
            val mesh = EditableMesh.fromSceneObject(primary)
            val selSet = MeshSelectionSet(ui.selectedVertices, ui.selectedEdges, ui.selectedFaces)
            val resolved = selSet.resolvedVertices(mesh, ui.editSelectionMode)
            if (resolved.isNotEmpty()) {
                val tool = when {
                    effectiveRotate -> TransformTool3D.ROTATE
                    effectiveScale -> TransformTool3D.SCALE
                    else -> TransformTool3D.MOVE
                }
                val mag = when (tool) {
                    TransformTool3D.ROTATE -> 0.14f * sens * sign
                    TransformTool3D.SCALE -> 0.08f * sens * sign
                    else -> (maxOf(0.04, scene.camera.distance * 0.020) * sens * sign).toFloat()
                }
                val (ax, ay, az) = when (ui.axisConstraint) {
                    AxisConstraint3D.X -> Triple(mag, 0f, 0f)
                    AxisConstraint3D.Y -> Triple(0f, mag, 0f)
                    AxisConstraint3D.Z -> Triple(0f, 0f, mag)
                    AxisConstraint3D.ALL -> if (tool == TransformTool3D.SCALE) Triple(mag, mag, mag) else Triple(mag, 0f, 0f)
                }
                val modified = MeshEditingEngine.transformVertices(
                    mesh = mesh,
                    selectedVerts = resolved,
                    tool = tool,
                    dx = ax,
                    dy = ay,
                    dz = az,
                    axisConstraint = ui.axisConstraint,
                    proportional = ui.proportionalEditing,
                    proportionalRadius = ui.proportionalRadius,
                    symmetryX = ui.mirrorX,
                    symmetryY = ui.mirrorY,
                    symmetryZ = ui.mirrorZ
                )
                val syncedUv = UVMeshIntegration.syncAfterEdit(mesh, modified, primary.uvData, "Precision ${tool.label}")
                val customBase = modified.toCustomMeshData(
                    meshId = primary.customMesh?.meshId ?: "edit_${primary.id}",
                    summaryOverride = "Edited (${modified.vertices.size}v / ${modified.faces.size}f)"
                )
                val custom = syncedUv?.activeMap?.let { customBase.copy(uvs = UVMappingEngine.toFlatPerVertexUvs(modified, it)) } ?: customBase
                updateObjectById3D(primary.id, "Precision ${tool.label}") {
                    primary.copy(primitiveType = null, customMesh = custom, uvData = syncedUv)
                }
                return
            }
        }

        when {
            ui.activeBottomOp == BottomOp3D.UNIFORM_THICKNESS -> {
                val t = primary?.transform ?: return
                val cur = (t.scaleX + t.scaleY + t.scaleZ) / 3.0
                setUniformThickness3D(cur + 0.1 * sens * sign)
            }
            ui.activeBottomOp == BottomOp3D.TAPER -> {
                val cur = primary?.taperFactor ?: 0f
                setTaperSelected3D(cur + 0.08f * sens * sign)
            }
            ui.activeBottomOp == BottomOp3D.EXTRUDE -> {
                val cur = primary?.vertexOffsetScale ?: 0f
                setExtrudeOffsetSelected3D(cur + 0.08f * sens * sign)
            }
            ui.activeBottomOp == BottomOp3D.INSET || ui.activeBottomOp == BottomOp3D.BEVEL -> {
                updateEditToolParams(amount = ui.editAmount + 0.04f * sens * sign)
            }
            effectiveRotate -> {
                val degStep = 5f * sens * sign
                updateSelectedObjects3D("Precision Rotate") { obj ->
                    val t = obj.transform
                    obj.copy(
                        transform = when (ui.axisConstraint) {
                            AxisConstraint3D.X -> t.copy(rotX = t.rotX + degStep)
                            AxisConstraint3D.Z -> t.copy(rotZ = t.rotZ + degStep)
                            else -> t.copy(rotY = t.rotY + degStep)
                        }
                    )
                }
            }
            effectiveScale -> {
                val t = primary?.transform ?: return
                val axis = ui.axisConstraint
                val cur = when (axis) {
                    AxisConstraint3D.X -> t.scaleX
                    AxisConstraint3D.Y -> t.scaleY
                    AxisConstraint3D.Z -> t.scaleZ
                    AxisConstraint3D.ALL -> (t.scaleX + t.scaleY + t.scaleZ) / 3.0
                }
                stretchSelected3D(axis, cur + 0.1 * sens * sign)
            }
            else -> {
                val step = maxOf(0.05, scene.camera.distance * 0.025) * sens * sign
                val (dx, dy, dz) = when (ui.axisConstraint) {
                    AxisConstraint3D.X -> Triple(step, 0.0, 0.0)
                    AxisConstraint3D.Y -> Triple(0.0, step, 0.0)
                    AxisConstraint3D.Z -> Triple(0.0, 0.0, step)
                    AxisConstraint3D.ALL -> Triple(step, 0.0, 0.0)
                }
                updateSelectedObjects3D("Precision Move") { obj ->
                    val t = obj.transform
                    obj.copy(transform = t.copy(locX = t.locX + dx, locY = t.locY + dy, locZ = t.locZ + dz))
                }
            }
        }
    }

    // ---- Floating Precision Controller (2D) ----

    fun togglePrecisionController2D() {
        setPrecisionControllerEnabled2D(!_ui2D.value.precisionController.enabled)
    }

    fun setPrecisionControllerEnabled2D(enabled: Boolean) {
        // Independent from active 2D tool: never resets activeTool or toolActive2D
        val doc = _shell.value.project
        _ui2D.update { st ->
            st.copy(
                precisionController = st.precisionController.copy(enabled = enabled),
                precisionCursorX = st.precisionCursorX ?: (doc?.canvas2D?.widthPx?.toFloat()?.times(0.5f) ?: 512f),
                precisionCursorY = st.precisionCursorY ?: (doc?.canvas2D?.heightPx?.toFloat()?.times(0.5f) ?: 512f)
            )
        }
        _shell.update {
            it.copy(statusHint = if (enabled) "Precision Controller ON — direct canvas touch editing locked" else "Precision Controller OFF — normal canvas touch restored")
        }
    }

    fun updatePrecisionControllerPosition2D(
        dxPx: Float,
        dyPx: Float,
        workspaceWidthPx: Float,
        workspaceHeightPx: Float,
        panelWidthPx: Float,
        panelHeightPx: Float
    ) {
        val maxX = (workspaceWidthPx - panelWidthPx).coerceAtLeast(0f)
        val maxY = (workspaceHeightPx - panelHeightPx).coerceAtLeast(0f)
        _ui2D.update { st ->
            val cur = st.precisionController
            st.copy(
                precisionController = cur.copy(
                    offsetX = (cur.offsetX + dxPx).coerceIn(0f, maxX),
                    offsetY = (cur.offsetY + dyPx).coerceIn(0f, maxY)
                )
            )
        }
    }

    fun updatePrecisionControllerSettings2D(
        sizeScale: Float? = null,
        sensitivity: Float? = null,
        settingsExpanded: Boolean? = null
    ) {
        _ui2D.update { st ->
            val cur = st.precisionController
            st.copy(
                precisionController = cur.copy(
                    sizeScale = sizeScale?.coerceIn(0.75f, 1.35f) ?: cur.sizeScale,
                    sensitivity = sensitivity?.coerceIn(0.10f, 2.50f) ?: cur.sensitivity,
                    settingsExpanded = settingsExpanded ?: cur.settingsExpanded
                )
            )
        }
    }

    fun applyPrecisionNudge2D(dxPx: Float, dyPx: Float, isContinuous: Boolean = true) {
        val ui = _ui2D.value
        val doc = _shell.value.project ?: return
        val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(1f)
        val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(1f)
        val sens = ui.precisionController.sensitivity.coerceIn(0.10f, 2.50f)
        val dx = dxPx * sens
        val dy = dyPx * sens
        when (ui.activeTool) {
            Tool2D.SELECT_MOVE, Tool2D.TRANSFORM -> moveSelected2DElement(dx, dy, isContinuous = isContinuous)
            Tool2D.NODE_SELECT -> moveActive2DBezierNode(dx, dy, isContinuous = isContinuous)
            else -> {
                _ui2D.update { st ->
                    val cx = ((st.precisionCursorX ?: (cw * 0.5f)) + dx).coerceIn(0f, cw)
                    val cy = ((st.precisionCursorY ?: (ch * 0.5f)) + dy).coerceIn(0f, ch)
                    st.copy(precisionCursorX = cx, precisionCursorY = cy)
                }
            }
        }
    }

    fun applyPrecisionStep2D(sign: Float) {
        val ui = _ui2D.value
        val sens = ui.precisionController.sensitivity.coerceIn(0.10f, 2.50f)
        when (ui.activeTool) {
            Tool2D.TRANSFORM -> resizeSelected2DElement(12f * sens * sign, 12f * sens * sign, isContinuous = false)
            Tool2D.SELECT_MOVE -> moveSelected2DElement(8f * sens * sign, 0f, isContinuous = false)
            else -> update2DToolSettings { it.copy(brushSize = (it.brushSize + 2f * sens * sign).coerceIn(1f, 200f)) }
        }
    }

    fun applyPrecisionAction2D() {
        val ui = _ui2D.value
        val doc = _shell.value.project ?: return
        val cx = ui.precisionCursorX ?: (doc.canvas2D.widthPx * 0.5f)
        val cy = ui.precisionCursorY ?: (doc.canvas2D.heightPx * 0.5f)
        val step = 24f * ui.precisionController.sensitivity.coerceIn(0.10f, 2.50f)
        when (ui.activeTool) {
            Tool2D.BRUSH, Tool2D.PENCIL, Tool2D.ERASER, Tool2D.FREEHAND_PATH, Tool2D.LINE_DRAW -> {
                add2DStroke(listOf(Point2D(cx - step, cy), Point2D(cx + step, cy)))
            }
            Tool2D.PEN_BEZIER, Tool2D.PATH_EDIT -> add2DBezierNode(Point2D(cx, cy))
            Tool2D.SOLID_FILL -> solidFill2DAt(cx, cy)
            Tool2D.SHAPE_CIRCLE -> add2DShape(ShapeKind2D.ELLIPSE, cx - 80f, cy - 80f, 160f, 160f)
            Tool2D.SHAPE_RECT -> add2DShape(ShapeKind2D.RECTANGLE, cx - 90f, cy - 65f, 180f, 130f)
            Tool2D.SHAPE_TRIANGLE -> add2DShape(ShapeKind2D.TRIANGLE, cx - 80f, cy - 70f, 160f, 140f)
            Tool2D.SHAPE_POLYGON -> add2DShape(ShapeKind2D.POLYGON, cx - 80f, cy - 80f, 160f, 160f)
            Tool2D.SHAPE_STAR -> add2DShape(ShapeKind2D.STAR, cx - 80f, cy - 80f, 160f, 160f)
            Tool2D.SHAPE_LINE -> add2DShape(ShapeKind2D.LINE, cx - 90f, cy, 180f, 20f)
            Tool2D.SHAPE_ARROW -> add2DShape(ShapeKind2D.ARROW, cx - 90f, cy - 35f, 180f, 70f)
            Tool2D.SELECT_MOVE, Tool2D.TRANSFORM -> select2DElementAt(cx, cy)
            else -> Unit
        }
    }

    override fun onCleared() {
        super.onCleared()
        trimUnregister()
        openProjectJob?.cancel()
        autosaveJob?.cancel()
        activeSaveJob?.cancel()
        activeSaveJob = null
        playbackJob?.cancel()
        recoveryJob?.cancel()
        interactionResetJob?.cancel()
        aiCreateJob?.cancel()
        geomBackgroundJob?.cancel()
        rigBackgroundJob?.cancel()
        uvBackgroundJob?.cancel()
        bakeBackgroundJob?.cancel()
    }
}
