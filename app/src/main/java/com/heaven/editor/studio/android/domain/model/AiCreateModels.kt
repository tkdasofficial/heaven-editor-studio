package com.heaven.editor.studio.android.domain.model

enum class AiReconstructionMode(val label: String, val subtitle: String) {
    QUICK("Quick", "Single image relief + 2D cutout"),
    MULTI_VIEW("Multi-View", "Front/Back/Sides + extra angles"),
    ADVANCED("Advanced", "High-density voxel hull + symmetry")
}

enum class ReferenceViewRole(
    val label: String,
    val defaultYawDeg: Float,
    val defaultPitchDeg: Float
) {
    FRONT("Front", 0f, 0f),
    BACK("Back", 180f, 0f),
    LEFT("Left", -90f, 0f),
    RIGHT("Right", 90f, 0f),
    TOP("Top", 0f, 90f),
    BOTTOM("Bottom", 0f, -90f),
    EXTRA_ANGLE("Extra Angle", 45f, 0f)
}

enum class SymmetryAxis3D(val label: String) {
    X("X"),
    Y("Y"),
    Z("Z")
}

enum class ReconstructionQuality(
    val label: String,
    val baseGridResolution: Int,
    val sampleMaxDimPx: Int
) {
    FAST("Fast", 24, 160),
    BALANCED("Balanced", 32, 224),
    DETAILED("Detailed", 40, 288)
}

data class ReferenceImageSlot(
    val id: String,
    val role: ReferenceViewRole,
    val uriString: String = "",
    val displayName: String = "",
    val azimuthDeg: Float = role.defaultYawDeg,
    val elevationDeg: Float = role.defaultPitchDeg,
    val manualRotateDeg: Int = 0,
    val manualFlipH: Boolean = false
) {
    val hasImage: Boolean get() = uriString.isNotBlank()
}

data class AiCreateOptions(
    val mode: AiReconstructionMode = AiReconstructionMode.QUICK,
    val quality: ReconstructionQuality = ReconstructionQuality.BALANCED,
    val gridResolutionOverride: Int? = null,
    val smoothingIterations: Int = 2,
    val depthThickness: Float = 0.72f,
    val autoOrientation: Boolean = true,
    val autoSymmetry: Boolean = true,
    val preserveAsymmetricDetails: Boolean = true,
    val centerAxis: SymmetryAxis3D = SymmetryAxis3D.X,
    val generateMaterialTint: Boolean = true
)

data class AiViewDiagnostics(
    val slotId: String,
    val roleLabel: String,
    val detectedRotationDeg: Int,
    val detectedFlipH: Boolean,
    val foregroundCoverage: Float,
    val note: String
)

data class AiAlignmentPreview(
    val viewDiagnostics: List<AiViewDiagnostics> = emptyList(),
    val coverageSummary: String = "",
    val symmetryScore: Float = 1f,
    val asymmetricPreserved: Boolean = false,
    val normalizedAspectW: Float = 1f,
    val normalizedAspectH: Float = 1f,
    val normalizedAspectD: Float = 1f,
    val warnings: List<String> = emptyList()
)

enum class AiReconstructionStage(val label: String) {
    IDLE("Ready (100% Offline)"),
    LOADING_NORMALIZING("Loading & scaling references…"),
    SEGMENTATION("Segmenting foreground silhouettes…"),
    ORIENTATION_ALIGNMENT("Aligning orientation & axes…"),
    VOLUME_RECONSTRUCTION("Solving 3D volume / relief…"),
    SURFACE_EXTRACTION("Extracting & smoothing surface…"),
    SYMMETRY_SEAM_WELD("Applying 3D symmetry & seam weld…"),
    COMPLETE("Asset Ready"),
    CANCELLED("Cancelled"),
    FAILED("Failed")
}

data class AiPreviewResult(
    val mode: AiReconstructionMode,
    val customMesh: CustomMeshData? = null,
    val cutoutAssetPath: String? = null,
    val reliefAssetPath: String? = null,
    val averageColorArgb: Long = 0xFFB8BCC2,
    val alignmentPreview: AiAlignmentPreview = AiAlignmentPreview(),
    val processingMs: Long = 0L,
    val effectiveGridResolution: Int = 0,
    val warnings: List<String> = emptyList(),
    val widthMeters: Float = 1f,
    val heightMeters: Float = 1f,
    val depthMeters: Float = 1f
)

data class AiCreateUiState(
    val isGenerating: Boolean = false,
    val progress: Float = 0f,
    val stage: AiReconstructionStage = AiReconstructionStage.IDLE,
    val stageMessage: String = "Offline CV & Multi-View Geometry Engine ready.",
    val options: AiCreateOptions = AiCreateOptions(),
    val primarySlot: ReferenceImageSlot = ReferenceImageSlot("slot_primary", ReferenceViewRole.FRONT),
    val frontSlot: ReferenceImageSlot = ReferenceImageSlot("slot_front", ReferenceViewRole.FRONT),
    val backSlot: ReferenceImageSlot = ReferenceImageSlot("slot_back", ReferenceViewRole.BACK),
    val leftSlot: ReferenceImageSlot = ReferenceImageSlot("slot_left", ReferenceViewRole.LEFT),
    val rightSlot: ReferenceImageSlot = ReferenceImageSlot("slot_right", ReferenceViewRole.RIGHT),
    val topSlot: ReferenceImageSlot = ReferenceImageSlot("slot_top", ReferenceViewRole.TOP),
    val bottomSlot: ReferenceImageSlot = ReferenceImageSlot("slot_bottom", ReferenceViewRole.BOTTOM),
    val extraSlots: List<ReferenceImageSlot> = emptyList(),
    val preview: AiPreviewResult? = null,
    val errorMessage: String? = null
) {
    fun activeSlotsForCurrentMode(): List<ReferenceImageSlot> = when (options.mode) {
        AiReconstructionMode.QUICK -> listOfNotNull(primarySlot.takeIf { it.hasImage })
        AiReconstructionMode.MULTI_VIEW, AiReconstructionMode.ADVANCED -> {
            buildList {
                listOf(frontSlot, backSlot, leftSlot, rightSlot, topSlot, bottomSlot).forEach {
                    if (it.hasImage) add(it)
                }
                extraSlots.forEach { if (it.hasImage) add(it) }
            }
        }
    }
}
