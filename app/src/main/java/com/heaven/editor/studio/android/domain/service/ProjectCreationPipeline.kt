package com.heaven.editor.studio.android.domain.service

import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import com.heaven.editor.studio.android.data.local.NameValidationResult
import com.heaven.editor.studio.android.data.local.ProjectRepository
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.LodTier
import com.heaven.editor.studio.android.engine3d.NativeRendererBridge
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ProjectCreationRequest(
    val name: String,
    val type: ProjectType,
    val canvas2D: Canvas2DConfig,
    val config3D: Scene3DConfig,
    val videoConfig: VideoEditorConfig = VideoEditorConfig()
)

sealed class ProjectCreationOutcome {
    data class Success(val document: ProjectDocument, val durationMs: Long) : ProjectCreationOutcome()
    data class ValidationFailed(val reason: String, val suggestedAlternative: String? = null) : ProjectCreationOutcome()
    data class Error(val message: String) : ProjectCreationOutcome()
}

/**
 * Non-blocking, stage-aware project creation coordinator backed by C++23 Core validation
 * and Room/SAF persistence. Heavy rendering engines are never loaded unless explicitly requested.
 */
class ProjectCreationPipeline(
    private val repository: ProjectRepository,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val prepare3DMesh: (SceneObject3D) -> Unit = { obj ->
        PrimitiveMeshGenerator.generateForObject(obj, maxSegmentsCap = 24, lodTier = LodTier.LOD0_HIGH)
        PrimitiveMeshGenerator.generateForObject(obj, maxSegmentsCap = 24, lodTier = LodTier.LOD1_MEDIUM)
    },
    private val prepare3DRenderer: suspend () -> Unit = {
        NativeRendererBridge.prewarmAsync()
    }
) {
    suspend fun execute(
        request: ProjectCreationRequest,
        onStageChanged: (String) -> Unit
    ): ProjectCreationOutcome {
        val totalSpan = PerformanceDiagnostics.startSpan("CreateProjectPipeline.${request.type.name}")
        return try {
            onStageChanged("Validating project…")
            when (val validation = repository.validateName(request.name)) {
                is NameValidationResult.Invalid -> {
                    PerformanceDiagnostics.endSpan(totalSpan)
                    return ProjectCreationOutcome.ValidationFailed(validation.reason)
                }
                is NameValidationResult.Conflict -> {
                    PerformanceDiagnostics.endSpan(totalSpan)
                    return ProjectCreationOutcome.ValidationFailed(
                        reason = "Project name already exists.",
                        suggestedAlternative = validation.suggestedAlternative
                    )
                }
                NameValidationResult.Valid -> Unit
            }

            val specCheck = withContext(defaultDispatcher) {
                NativeCoreBridge.processProjectCreationMetadata(
                    rawName = request.name,
                    kindId = request.type.name,
                    widthPx = if (request.type == ProjectType.VIDEO_EDITOR) request.videoConfig.widthPx else request.canvas2D.widthPx,
                    heightPx = if (request.type == ProjectType.VIDEO_EDITOR) request.videoConfig.heightPx else request.canvas2D.heightPx,
                    dpiOrFps = if (request.type == ProjectType.VIDEO_EDITOR) request.videoConfig.frameRateFps else request.canvas2D.dpi,
                    orientationOrAspect = if (request.type == ProjectType.VIDEO_EDITOR) request.videoConfig.aspectRatio else request.canvas2D.orientation.name,
                    backgroundMode = request.canvas2D.backgroundMode.name,
                    colorMode = request.canvas2D.colorMode
                )
            }
            if (specCheck.isFailure) {
                PerformanceDiagnostics.endSpan(totalSpan)
                return ProjectCreationOutcome.ValidationFailed(
                    specCheck.exceptionOrNull()?.message ?: "Invalid project configuration."
                )
            }

            onStageChanged("Creating project…")
            val createdDoc = repository.createProject(
                name = request.name,
                type = request.type,
                canvas2D = request.canvas2D,
                config3D = request.config3D,
                videoConfig = request.videoConfig
            )

            when {
                createdDoc.metadata.type.is3D -> {
                    onStageChanged("Preparing 3D Workspace…")
                    withContext(defaultDispatcher) {
                        for (obj in createdDoc.state3D.objects) {
                            prepare3DMesh(obj)
                        }
                    }
                    onStageChanged("Initializing rendering…")
                    withContext(defaultDispatcher) {
                        prepare3DRenderer()
                    }
                }
                createdDoc.metadata.type == ProjectType.IMAGE_EDITOR -> {
                    onStageChanged("Preparing Image Project…")
                }
                createdDoc.metadata.type == ProjectType.VIDEO_EDITOR -> {
                    onStageChanged("Preparing Video Project…")
                }
                else -> {
                    onStageChanged("Preparing 2D Workspace…")
                    withContext(defaultDispatcher) {
                        createdDoc.state2D.frames.firstOrNull()?.layers?.size
                    }
                }
            }

            onStageChanged("Finalizing workspace…")
            val elapsedMs = PerformanceDiagnostics.endSpan(totalSpan)
            PerformanceDiagnostics.recordProjectCreateDuration(elapsedMs)
            ProjectCreationOutcome.Success(createdDoc, elapsedMs)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            PerformanceDiagnostics.endSpan(totalSpan)
            ProjectCreationOutcome.Error(
                t.localizedMessage ?: "Failed to create local project."
            )
        }
    }
}
