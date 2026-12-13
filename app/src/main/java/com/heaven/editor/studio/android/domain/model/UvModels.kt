package com.heaven.editor.studio.android.domain.model

/**
 * Phase 4: Professional UV Mapping, UV Unwrapping & UV Editing data models.
 *
 * Uses indexed per-face-corner (loop) UV coordinates so a single 3D mesh vertex can hold
 * distinct UV coordinates across seams without splitting 3D geometry or disrupting Phase 3
 * skeleton/skinning vertex indices.
 */

enum class UvWorkflowMode(val label: String) {
    AUTOMATIC("Automatic"),
    MANUAL("Manual")
}

enum class UvMapPurpose(val label: String) {
    MATERIAL("Material UV"),
    LIGHTMAP("Lightmap UV"),
    ATLAS("Texture Atlas"),
    DECAL("Decal / Detail"),
    CUSTOM("Custom Channel")
}

enum class UvUnwrapMethod(val label: String, val shortLabel: String, val description: String) {
    SMART_UV_PROJECT(
        "Smart UV Project",
        "Smart UV",
        "Angle-clustered automatic seam detection, tangent-plane unwrapping, and packed island layout."
    ),
    ANGLE_BASED(
        "Angle-Based (ABF)",
        "ABF",
        "Minimizes interior triangle angular deficit across seams before flattening."
    ),
    CONFORMAL(
        "Conformal (Harmonic)",
        "Conformal",
        "Discrete cotangent-Laplacian harmonic parameterization preserving local angles."
    ),
    LSCM(
        "LSCM",
        "LSCM",
        "Least-Squares Conformal Mapping solved via preconditioned conjugate gradient."
    ),
    PLANAR(
        "Planar Projection",
        "Planar",
        "Orthographic projection along a primary or custom axis."
    ),
    BOX_CUBIC(
        "Box / Cubic Projection",
        "Box",
        "Six-sided normal-dominant projection ideal for architecture and hard-surface meshes."
    ),
    CYLINDRICAL(
        "Cylindrical Projection",
        "Cylinder",
        "Azimuth-height mapping with automatic back-seam unwrapping."
    ),
    SPHERICAL(
        "Spherical Projection",
        "Sphere",
        "Equirectangular azimuth-polar mapping with seam and pole handling."
    ),
    CAMERA(
        "Camera Projection",
        "Camera",
        "Projects visible geometry from the current 3D viewport camera perspective."
    ),
    CUSTOM_DIRECTION(
        "Custom Direction",
        "Custom Dir",
        "Planar projection aligned to an arbitrary user-specified 3D vector."
    )
}

enum class UvProjectionAxis(val label: String) {
    AUTO("Auto"),
    X("X Axis"),
    Y("Y Axis"),
    Z("Z Axis"),
    VIEW("Camera View"),
    CUSTOM("Custom Vector")
}

enum class UvSelectionMode(val label: String) {
    VERTEX("Vertex"),
    EDGE("Edge"),
    FACE("Face"),
    ISLAND("Island")
}

enum class UvTransformTool(val label: String) {
    SELECT("Select"),
    BOX_SELECT("Box"),
    LASSO_SELECT("Lasso"),
    MOVE("Move"),
    ROTATE("Rotate"),
    SCALE("Scale")
}

enum class UvOverlayMode(val label: String) {
    NONE("Wire"),
    CHECKER("Checker"),
    STRETCH("Stretch"),
    DISTORTION("Distortion"),
    OVERLAP("Overlap"),
    TEXEL_DENSITY("Texel Density"),
    MISSING("Missing UV"),
    OUT_OF_BOUNDS("Out of Bounds")
}

enum class UvEditorLayoutMode(val label: String) {
    SPLIT("Split 3D+UV"),
    UV_ONLY("Full UV"),
    VIEWPORT_ONLY("Full 3D")
}

enum class UvAlignMode(val label: String) {
    LEFT("Align Left"),
    RIGHT("Align Right"),
    TOP("Align Top"),
    BOTTOM("Align Bottom"),
    CENTER_H("Center H"),
    CENTER_V("Center V"),
    DISTRIBUTE_H("Distribute H"),
    DISTRIBUTE_V("Distribute V")
}

enum class UvPackingEfficiency(val label: String, val rotationSteps: Int) {
    FAST("Fast", 2),
    BALANCED("Balanced", 4),
    HIGH("High", 12)
}

enum class UvSymmetryAxis(val label: String) {
    X("X (Left/Right)"),
    Y("Y (Top/Bottom)"),
    Z("Z (Front/Back)")
}

enum class UvSpecializedCategory(val label: String) {
    CHARACTER("Character"),
    VEHICLE("Vehicle"),
    ENVIRONMENT("Environment"),
    GAME_ASSET("Game Asset")
}

enum class UvSpecializedPreset(
    val label: String,
    val category: UvSpecializedCategory,
    val description: String,
    val defaultResolution: Int,
    val defaultMargin: Float,
    val defaultAngleDeg: Float
) {
    // 11.1 Human Characters
    CHAR_BODY("Body (Full)", UvSpecializedCategory.CHARACTER, "Symmetrical torso/limb seam placement with LSCM unwrap.", 2048, 0.015f, 52f),
    CHAR_HEAD("Head", UvSpecializedCategory.CHARACTER, "Back-of-skull seam with high-texel front face area.", 2048, 0.018f, 48f),
    CHAR_FACE("Face Focus", UvSpecializedCategory.CHARACTER, "Front-weighted planar/conformal layout minimizing facial stretch.", 2048, 0.02f, 42f),
    CHAR_HANDS("Hands & Fingers", UvSpecializedCategory.CHARACTER, "Side-edge seam splits separating dorsal & palmar islands.", 1024, 0.02f, 55f),
    CHAR_CLOTHING("Clothing", UvSpecializedCategory.CHARACTER, "Garment-style side-seam cuts using ABF flattening.", 2048, 0.015f, 56f),
    CHAR_FOOTWEAR("Footwear", UvSpecializedCategory.CHARACTER, "Sole-perimeter & heel seam unwrap.", 1024, 0.018f, 58f),
    CHAR_ACCESSORIES("Accessories", UvSpecializedCategory.CHARACTER, "Compact angle-based unwrap for belts, props, jewelry.", 1024, 0.015f, 62f),

    // 11.2 Vehicles
    VEH_BODY("Vehicle Body", UvSpecializedCategory.VEHICLE, "Hard-surface box/smart projection aligned to chassis axes.", 2048, 0.012f, 44f),
    VEH_DOORS_PANELS("Doors & Panels", UvSpecializedCategory.VEHICLE, "Low-distortion planar-oriented panel islands.", 2048, 0.012f, 38f),
    VEH_WINDOWS("Windows / Glass", UvSpecializedCategory.VEHICLE, "Flat distortion-free planar glass sheets.", 1024, 0.016f, 35f),
    VEH_WHEELS_TIRES("Wheels & Tires", UvSpecializedCategory.VEHICLE, "Cylindrical tread unwrap + planar rim caps.", 1024, 0.014f, 50f),
    VEH_INTERIOR("Interior", UvSpecializedCategory.VEHICLE, "Smart UV angle unwrap with balanced texel density.", 2048, 0.014f, 58f),
    VEH_DASHBOARD("Dashboard", UvSpecializedCategory.VEHICLE, "High-density front instrument planar/smart unwrap.", 2048, 0.016f, 45f),
    VEH_MECHANICAL("Mechanical Parts", UvSpecializedCategory.VEHICLE, "Box/smart UV with tight margin for repeated hardware.", 1024, 0.012f, 64f),

    // 11.3 Environment Assets
    ENV_TREE_TRUNK("Tree Trunk", UvSpecializedCategory.ENVIRONMENT, "Cylindrical bark unwrap with vertical back seam.", 2048, 0.012f, 60f),
    ENV_LEAVES("Leaves / Foliage", UvSpecializedCategory.ENVIRONMENT, "Planar alpha-card ready overlapping/packed leaf layout.", 1024, 0.01f, 70f),
    ENV_BRANCHES("Branches", UvSpecializedCategory.ENVIRONMENT, "Continuous cylindrical/conformal tube unwrapping.", 1024, 0.012f, 62f),
    ENV_ROCKS("Rocks / Cliffs", UvSpecializedCategory.ENVIRONMENT, "Organic Smart UV reducing harsh seam visibility.", 2048, 0.014f, 66f),
    ENV_MOUNTAINS("Mountains", UvSpecializedCategory.ENVIRONMENT, "Top-down blended planar/ABF slope-safe unwrap.", 4096, 0.01f, 68f),
    ENV_TERRAIN("Terrain Tile", UvSpecializedCategory.ENVIRONMENT, "Clean seamless 0..1 top-down Y-planar projection.", 2048, 0.0f, 89f),
    ENV_BUILDINGS("Buildings", UvSpecializedCategory.ENVIRONMENT, "Axis-aligned cubic projection with uniform texel density.", 2048, 0.01f, 40f),
    ENV_PROPS("Props", UvSpecializedCategory.ENVIRONMENT, "Compact Smart UV packed for prop atlasing.", 1024, 0.015f, 58f),

    // 11.4 Game Asset Optimization
    GAME_READY("Game-Ready UV", UvSpecializedCategory.GAME_ASSET, "Low-fragmentation Smart UV + high-efficiency pixel-padded pack.", 1024, 0.016f, 56f),
    GAME_ATLAS("Texture Atlas", UvSpecializedCategory.GAME_ASSET, "Uniform texel-density layout prepared for shared multi-object atlas.", 2048, 0.012f, 58f),
    GAME_LIGHTMAP("Lightmap UV (UV1)", UvSpecializedCategory.GAME_ASSET, "Creates dedicated non-overlapping Lightmap channel with safe bleed padding.", 512, 0.032f, 55f),
    GAME_LOW_RES("Low-Res Optimized", UvSpecializedCategory.GAME_ASSET, "Pixel-snapped low-fragmentation layout for 256/512px textures.", 256, 0.03f, 65f)
}

data class SmartUvSettings(
    val angleThresholdDeg: Float = 56f,
    val islandMargin: Float = 0.018f,
    val seamSensitivity: Float = 0.55f,
    val islandSeparation: Float = 1.0f,
    val stretchingTolerance: Float = 0.35f,
    val resolution: Int = 1024,
    val relaxIterations: Int = 6,
    val useExistingSeams: Boolean = true,
    val correctAspect: Boolean = true
)

data class UvProjectionSettings(
    val axis: UvProjectionAxis = UvProjectionAxis.AUTO,
    val customDirX: Float = 0f,
    val customDirY: Float = 0f,
    val customDirZ: Float = 1f,
    val rotationDeg: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val fitToUnitSquare: Boolean = true,
    val alignToBounds: Boolean = true,
    val capCylindricalEnds: Boolean = true
)

data class UvPackingSettings(
    val textureResolution: Int = 1024,
    val islandMargin: Float = 0.015f,
    val pixelPadding: Int = 4,
    val allowRotation: Boolean = true,
    val allowScaling: Boolean = true,
    val efficiency: UvPackingEfficiency = UvPackingEfficiency.BALANCED,
    val preserveIslandScale: Boolean = false,
    val preserveRelativeProportions: Boolean = true,
    val targetUdimTile: Int = 1001,
    val allowMultiTileOverflow: Boolean = false,
    val packSelectedOnly: Boolean = false
)

data class UvNumericTransform(
    val translateU: Float = 0f,
    val translateV: Float = 0f,
    val rotationDeg: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val pivotU: Float = 0.5f,
    val pivotV: Float = 0.5f
)

data class UvIslandInfo(
    val id: String,
    val name: String,
    val groupName: String = "Default",
    val faceIndices: IntArray,
    val uvVertexIndices: IntArray,
    val minU: Float,
    val minV: Float,
    val maxU: Float,
    val maxV: Float,
    val areaUv: Float,
    val area3D: Float,
    val texelDensity: Float,
    val udimTile: Int = 1001,
    val isMirrored: Boolean = false,
    val averageStretch: Float = 1f
) {
    val width: Float get() = (maxU - minU).coerceAtLeast(0f)
    val height: Float get() = (maxV - minV).coerceAtLeast(0f)
    val centerU: Float get() = (minU + maxU) * 0.5f
    val centerV: Float get() = (minV + maxV) * 0.5f

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UvIslandInfo) return false
        return id == other.id &&
            name == other.name &&
            groupName == other.groupName &&
            udimTile == other.udimTile &&
            isMirrored == other.isMirrored &&
            minU == other.minU && minV == other.minV &&
            maxU == other.maxU && maxV == other.maxV &&
            areaUv == other.areaUv && area3D == other.area3D &&
            texelDensity == other.texelDensity &&
            faceIndices.contentEquals(other.faceIndices) &&
            uvVertexIndices.contentEquals(other.uvVertexIndices)
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + name.hashCode()
        r = 31 * r + faceIndices.size
        r = 31 * r + udimTile
        return r
    }
}

/**
 * A single UV channel (e.g., "UVMap", "LightmapUV") with independent per-face-corner indexing.
 * A corner index of -1 explicitly represents a missing / deleted UV coordinate for that face corner.
 */
data class UvMapData(
    val id: String,
    val name: String,
    val channelIndex: Int = 0,
    val purpose: UvMapPurpose = UvMapPurpose.MATERIAL,
    val isVisible: Boolean = true,
    val textureWidth: Int = 1024,
    val textureHeight: Int = 1024,
    val uvCoords: FloatArray,         // length = uvVertexCount * 2 (u0, v0, u1, v1, ...)
    val faceUvCounts: IntArray,       // length = mesh face count (corners per polygon)
    val faceUvIndices: IntArray,      // length = sum(faceUvCounts), -1 = missing UV corner
    val pinnedUvVertices: IntArray = IntArray(0),
    val islands: List<UvIslandInfo> = emptyList(),
    val intentionalOverlapIslandIds: Set<String> = emptySet(),
    val previewTextureLabel: String = "UV Checker 1K",
    val lastUnwrapMethod: String = "Unassigned",
    val revision: Long = 1L
) {
    val uvVertexCount: Int get() = uvCoords.size / 2
    val faceCount: Int get() = faceUvCounts.size

    fun faceCornerOffset(faceIndex: Int): Int {
        var off = 0
        val limit = faceIndex.coerceAtMost(faceUvCounts.size)
        for (i in 0 until limit) off += faceUvCounts[i]
        return off
    }

    fun buildFaceOffsets(): IntArray {
        val offsets = IntArray(faceUvCounts.size)
        var acc = 0
        for (i in faceUvCounts.indices) {
            offsets[i] = acc
            acc += faceUvCounts[i]
        }
        return offsets
    }

    fun hasValidCorner(cornerIndex: Int): Boolean {
        if (cornerIndex !in faceUvIndices.indices) return false
        val uvIdx = faceUvIndices[cornerIndex]
        if (uvIdx < 0 || uvIdx * 2 + 1 >= uvCoords.size) return false
        val u = uvCoords[uvIdx * 2]
        val v = uvCoords[uvIdx * 2 + 1]
        return u.isFinite() && v.isFinite()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UvMapData) return false
        return id == other.id &&
            name == other.name &&
            channelIndex == other.channelIndex &&
            purpose == other.purpose &&
            isVisible == other.isVisible &&
            textureWidth == other.textureWidth &&
            textureHeight == other.textureHeight &&
            previewTextureLabel == other.previewTextureLabel &&
            lastUnwrapMethod == other.lastUnwrapMethod &&
            revision == other.revision &&
            intentionalOverlapIslandIds == other.intentionalOverlapIslandIds &&
            uvCoords.contentEquals(other.uvCoords) &&
            faceUvCounts.contentEquals(other.faceUvCounts) &&
            faceUvIndices.contentEquals(other.faceUvIndices) &&
            pinnedUvVertices.contentEquals(other.pinnedUvVertices) &&
            islands == other.islands
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + name.hashCode()
        r = 31 * r + channelIndex
        r = 31 * r + revision.hashCode()
        r = 31 * r + uvCoords.size
        r = 31 * r + faceUvIndices.size
        return r
    }
}

/**
 * Container attached to [SceneObject3D] holding all UV maps, marked 3D edge seams,
 * topology invalidation tracking, and Phase 5 material/baking preparation metadata.
 */
data class MeshUvData(
    val maps: List<UvMapData> = emptyList(),
    val activeMapId: String = "",
    val seamEdges: LongArray = LongArray(0),          // EditableMesh.edgeKey(vA, vB)
    val invalidatedFaces: IntArray = IntArray(0),     // faces changed by Phase 2 topology edit
    val needsReunwrapWarning: Boolean = false,
    val invalidationReason: String = "",
    val materialChannelBinding: Map<String, Int> = emptyMap(),
    val bakeMarginPx: Int = 8,
    val bakeCageExtrusion: Float = 0.05f,
    val targetTexelDensity: Float = 512f,
    val lightmapMapId: String? = null
) {
    val activeMap: UvMapData?
        get() = maps.firstOrNull { it.id == activeMapId } ?: maps.firstOrNull()

    fun seamSet(): LinkedHashSet<Long> = LinkedHashSet<Long>(seamEdges.size * 2 + 4).also { s ->
        for (e in seamEdges) s.add(e)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshUvData) return false
        return activeMapId == other.activeMapId &&
            needsReunwrapWarning == other.needsReunwrapWarning &&
            invalidationReason == other.invalidationReason &&
            bakeMarginPx == other.bakeMarginPx &&
            bakeCageExtrusion == other.bakeCageExtrusion &&
            targetTexelDensity == other.targetTexelDensity &&
            lightmapMapId == other.lightmapMapId &&
            materialChannelBinding == other.materialChannelBinding &&
            maps == other.maps &&
            seamEdges.contentEquals(other.seamEdges) &&
            invalidatedFaces.contentEquals(other.invalidatedFaces)
    }

    override fun hashCode(): Int {
        var r = activeMapId.hashCode()
        r = 31 * r + maps.hashCode()
        r = 31 * r + seamEdges.size
        r = 31 * r + invalidatedFaces.size
        return r
    }
}

data class UvSelectionState(
    val mode: UvSelectionMode = UvSelectionMode.ISLAND,
    val selectedUvVertices: Set<Int> = emptySet(),
    val selectedUvEdges: Set<Long> = emptySet(),   // packed pair of UV vertex indices (lo << 32 | hi)
    val selectedFaces: Set<Int> = emptySet(),
    val selectedIslandIds: Set<String> = emptySet()
) {
    val isEmpty: Boolean
        get() = selectedUvVertices.isEmpty() && selectedUvEdges.isEmpty() &&
            selectedFaces.isEmpty() && selectedIslandIds.isEmpty()

    companion object {
        fun uvEdgeKey(a: Int, b: Int): Long {
            val lo = minOf(a, b).toLong()
            val hi = maxOf(a, b).toLong()
            return (lo shl 32) or (hi and 0xFFFFFFFFL)
        }
        fun uvEdgeA(key: Long): Int = (key ushr 32).toInt()
        fun uvEdgeB(key: Long): Int = (key and 0xFFFFFFFFL).toInt()
    }
}

enum class UvValidationSeverity(val label: String) {
    INFO("Info"),
    WARNING("Warning"),
    ERROR("Error")
}

enum class UvIssueCategory(val label: String) {
    STRETCHING("UV Stretching"),
    DISTORTION("Angle Distortion"),
    OVERLAP_ISLANDS("Overlapping Islands"),
    OVERLAP_FACES("Overlapping Faces"),
    INTENTIONAL_OVERLAP("Mirrored Overlap"),
    OUT_OF_BOUNDS("Out of Bounds"),
    INVALID_COORDS("Invalid Coords (NaN/Inf)"),
    DEGENERATE_FACES("Degenerate Faces"),
    MISSING_UVS("Missing UVs"),
    ZERO_AREA_ISLANDS("Zero-Area Islands"),
    BOUNDARY_WARNING("Boundary / Open Cut"),
    FRAGMENTATION("Excessive Fragmentation"),
    TEXEL_DENSITY("Texel Density Variance"),
    FLIPPED_WINDING("Inverted / Flipped UVs"),
    INVALIDATED_BY_EDIT("Topology Changed")
}

data class UvValidationIssue(
    val id: String,
    val category: UvIssueCategory,
    val severity: UvValidationSeverity,
    val title: String,
    val detail: String,
    val affectedFaces: Set<Int> = emptySet(),
    val affectedIslandIds: Set<String> = emptySet(),
    val affectedUvVertices: Set<Int> = emptySet(),
    val canAutoFix: Boolean = false
)

data class UvDistortionMetrics(
    val perFaceStretch: FloatArray,         // 1.0 = ideal, >1.35 moderate, >2.0 severe
    val perFaceAngleDistortion: FloatArray, // 0.0 = conformal, 1.0 = severe angular error
    val perFaceAreaRatio: FloatArray,       // normalized UV/3D area ratio (1.0 = ideal)
    val perFaceFlipped: BooleanArray,       // true if negative signed UV area
    val perFaceMissing: BooleanArray,
    val perFaceOutOfBounds: BooleanArray,
    val perFaceDegenerate: BooleanArray,
    val perFaceTexelDensity: FloatArray,
    val overlappingFaces: Set<Int>,
    val intentionalOverlapFaces: Set<Int>,
    val overlappingIslandPairs: List<Pair<String, String>>,
    val averageStretch: Float,
    val maxStretch: Float,
    val averageAngleDistortion: Float,
    val uvCoveragePercent: Float,           // 0..100% of unit [0,1]^2 square filled
    val averageTexelDensity: Float,
    val minTexelDensity: Float,
    val maxTexelDensity: Float,
    val texelDensityVarianceRatio: Float
)

data class UvValidationReport(
    val objectId: String,
    val mapId: String,
    val mapName: String,
    val score: Int,                         // 0..100
    val isValid: Boolean,
    val isLightmapReady: Boolean,
    val isBakeReady: Boolean,
    val islandCount: Int,
    val seamCount: Int,
    val uvVertexCount: Int,
    val faceCount: Int,
    val metrics: UvDistortionMetrics,
    val issues: List<UvValidationIssue>,
    val summary: String
)

data class UvExportCompatibilityReport(
    val formatId: String,
    val formatLabel: String,
    val supportsUvs: Boolean,
    val supportsMultipleUvMaps: Boolean,
    val maxUvChannels: Int,
    val supportsChannelNames: Boolean,
    val supportsPerCornerUvs: Boolean,
    val supportsNativeSeams: Boolean,
    val preservedFeatures: List<String>,
    val lostOrConvertedFeatures: List<String>,
    val warnings: List<String>,
    val recommendedAlternatives: List<String>
)

data class UvPreviewSnapshot(
    val objectId: String,
    val label: String,
    val previousUvData: MeshUvData?,
    val previewUvData: MeshUvData,
    val islandCount: Int,
    val coveragePercent: Float,
    val averageStretch: Float
)

data class UvPhase5BakePrepInfo(
    val activeMapName: String,
    val activeChannelIndex: Int,
    val lightmapMapName: String?,
    val textureWidth: Int,
    val textureHeight: Int,
    val bakeMarginPx: Int,
    val coveragePercent: Float,
    val averageTexelDensity: Float,
    val hasUnintendedOverlaps: Boolean,
    val hasOutOfBounds: Boolean,
    val hasMissingUvs: Boolean,
    val readyForTexturePainting: Boolean,
    val readyForNormalBaking: Boolean,
    val readyForLightmapBaking: Boolean
)
