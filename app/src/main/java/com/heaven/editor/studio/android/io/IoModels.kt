package com.heaven.editor.studio.android.io

import com.heaven.editor.studio.android.domain.model.AnimationExportCompatibilityReport
import com.heaven.editor.studio.android.domain.model.MaterialExportCompatibilityReport
import com.heaven.editor.studio.android.domain.model.ProjectDocument
import com.heaven.editor.studio.android.domain.model.RigExportCompatibilityReport
import com.heaven.editor.studio.android.domain.model.UvExportCompatibilityReport

enum class IoAssetCategory(val label: String) {
    PROJECT("HEAVEN EDITOR STUDIO Project"),
    MODEL_3D("3D Model / Scene"),
    IMAGE_2D("2D Image / Vector / Layered"),
    VIDEO("Video"),
    AUDIO("Audio"),
    DATA_TEXT("Data / Document"),
    ARCHIVE("Archive"),
    UNSUPPORTED("Unsupported")
}

enum class IoSupportTier(val label: String) {
    FULL("Full Read/Write"),
    READ_ONLY_FULL("Full Import"),
    PARTIAL_INSPECT("Partial / Structural Inspect"),
    UNSUPPORTED("Unsupported")
}

data class FormatCapabilities(
    val geometry: Boolean = false,
    val hierarchy: Boolean = false,
    val materials: Boolean = false,
    val textures: Boolean = false,
    val uvs: Boolean = false,
    val skeletons: Boolean = false,
    val skinning: Boolean = false,
    val animation: Boolean = false,
    val morphTargets: Boolean = false,
    val importSupported: Boolean = true,
    val exportSupported: Boolean = false,
    val variantNotes: String = ""
)

enum class FileFormatId(
    val id: String,
    val label: String,
    val primaryExtension: String,
    val extensions: Set<String>,
    val category: IoAssetCategory,
    val canImport: Boolean,
    val canExport: Boolean,
    val supportTier: IoSupportTier,
    val capabilitySummary: String
) {
    // Native project
    HSTUDIO(
        id = "hstudio", label = "HEAVEN EDITOR STUDIO Project", primaryExtension = "hstudio",
        extensions = setOf("hstudio", "hstudio.json"), category = IoAssetCategory.PROJECT,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Native offline project preserving 2D layers/frames, 3D objects, materials, UVs, modifiers, and keyframes."
    ),

    // Primary 3D
    GLB(
        id = "glb", label = "GLB (Binary glTF 2.0)", primaryExtension = "glb",
        extensions = setOf("glb"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Binary glTF 2.0 meshes, UVs, PBR materials, embedded textures, node hierarchy, skins, and animation clips."
    ),
    GLTF(
        id = "gltf", label = "GLTF (glTF 2.0)", primaryExtension = "gltf",
        extensions = setOf("gltf"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "JSON glTF 2.0 scene with embedded/data-URI or external .bin/texture dependency detection, UVs, PBR materials, hierarchy, and animations."
    ),
    FBX(
        id = "fbx", label = "FBX (Autodesk)", primaryExtension = "fbx",
        extensions = setOf("fbx"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads ASCII 7.x and Binary FBX 7100-7700 meshes, UVs, normals, materials, hierarchy, and keyframe animations; exports standard ASCII 7.4 FBX."
    ),
    OBJ(
        id = "obj", label = "OBJ (Wavefront)", primaryExtension = "obj",
        extensions = setOf("obj"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes multi-object OBJ geometry, UVs, normals, vertex colors, and paired .mtl material/texture references."
    ),
    STL(
        id = "stl", label = "STL (Stereolithography)", primaryExtension = "stl",
        extensions = setOf("stl"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes ASCII and Binary STL triangle geometry; format itself carries no UVs, materials, or hierarchy."
    ),
    PLY(
        id = "ply", label = "PLY (Polygon File)", primaryExtension = "ply",
        extensions = setOf("ply"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes ASCII and Binary LE/BE PLY meshes with normals, UVs, and vertex colors."
    ),
    DAE(
        id = "dae", label = "DAE (Collada XML)", primaryExtension = "dae",
        extensions = setOf("dae"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes Collada 1.4 XML geometries, UVs, normals, materials/effects, visual scene hierarchy, and animations."
    ),
    FMT_3DS(
        id = "3ds", label = "3DS (3D Studio Binary)", primaryExtension = "3ds",
        extensions = setOf("3ds"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes 3DS binary chunks (meshes, UVs, material slots, hierarchy; 65,535-vertex chunk limit per sub-mesh)."
    ),

    // Additional 3D
    USD(
        id = "usd", label = "USD (Universal Scene Description)", primaryExtension = "usd",
        extensions = setOf("usd"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.PARTIAL_INSPECT,
        capabilitySummary = "Reads/writes ASCII USDA scenes; binary PXR-USDC .usd files are validated and structurally inspected cleanly."
    ),
    USDA(
        id = "usda", label = "USDA (ASCII USD)", primaryExtension = "usda",
        extensions = setOf("usda"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes human-readable ASCII USD Mesh prims, Xform transforms, normals, UVs, and PreviewSurface materials."
    ),
    USDC(
        id = "usdc", label = "USDC (Binary Crate USD)", primaryExtension = "usdc",
        extensions = setOf("usdc"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = false, supportTier = IoSupportTier.PARTIAL_INSPECT,
        capabilitySummary = "Validates PXR-USDC header and binary Crate TOC metadata; convert to .usda or .glb for full binary mesh extraction."
    ),
    USDZ(
        id = "usdz", label = "USDZ (ZIP USD Package)", primaryExtension = "usdz",
        extensions = setOf("usdz"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes uncompressed 64-byte aligned USDZ archives containing .usda stages and bundled textures; flags .usdc payloads honestly."
    ),
    VRM(
        id = "vrm", label = "VRM (Humanoid glTF)", primaryExtension = "vrm",
        extensions = setOf("vrm"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes VRM 0.x/1.0 glTF containers, humanoid meshes, PBR/MToon base colors, embedded textures, skeleton, and VRM metadata."
    ),
    BVH(
        id = "bvh", label = "BVH (Biovision Motion Capture)", primaryExtension = "bvh",
        extensions = setOf("bvh"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes ASCII Biovision Hierarchy (.bvh) skeletal motion capture files with hierarchy, offsets, channels, and frame transforms."
    ),
    FMT_3MF(
        id = "3mf", label = "3MF (3D Manufacturing)", primaryExtension = "3mf",
        extensions = setOf("3mf"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes OPC ZIP 3MF packages with 3D/3dmodel.model meshes, materials, and build transforms."
    ),
    AMF(
        id = "amf", label = "AMF (Additive Manufacturing)", primaryExtension = "amf",
        extensions = setOf("amf"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes AMF XML meshes, multi-volume objects, material colors, and metadata (supports compressed XML AMF)."
    ),
    X3D(
        id = "x3d", label = "X3D (Extensible 3D XML)", primaryExtension = "x3d",
        extensions = setOf("x3d"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = true, supportTier = IoSupportTier.FULL,
        capabilitySummary = "Reads/writes X3D IndexedFaceSet geometry, normals, texture coordinates, Transform nodes, and Appearance materials."
    ),
    STEP(
        id = "step", label = "STEP (ISO 10303-21 CAD)", primaryExtension = "step",
        extensions = setOf("step", "stp"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = false, supportTier = IoSupportTier.PARTIAL_INSPECT,
        capabilitySummary = "Validates ISO-10303-21 CAD entities and extracts CARTESIAN_POINT/product metadata into a point/proxy mesh; exact NURBS B-Rep tessellation requires desktop CAD."
    ),
    IGES(
        id = "iges", label = "IGES (CAD Exchange)", primaryExtension = "iges",
        extensions = setOf("iges", "igs"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = false, supportTier = IoSupportTier.PARTIAL_INSPECT,
        capabilitySummary = "Validates 80-column IGES cards and extracts curve/point entity data; parametric NURBS surfaces are represented as point/wireframe previews."
    ),
    BLEND(
        id = "blend", label = "BLEND (Blender DNA)", primaryExtension = "blend",
        extensions = setOf("blend"), category = IoAssetCategory.MODEL_3D,
        canImport = true, canExport = false, supportTier = IoSupportTier.PARTIAL_INSPECT,
        capabilitySummary = "Validates BLENDER header (endianness, pointer width, version) and scans SDNA/object data blocks; convert to GLB/FBX/OBJ in Blender for full mesh import."
    ),

    // 2D Formats
    PNG("png", "PNG", "png", setOf("png"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Lossless RGBA raster with full alpha transparency."),
    JPG("jpg", "JPG / JPEG", "jpg", setOf("jpg", "jpeg"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Compressed RGB raster (no alpha channel; blends over background)."),
    WEBP("webp", "WebP", "webp", setOf("webp"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Lossless/lossy RGBA WebP raster image."),
    BMP("bmp", "BMP", "bmp", setOf("bmp", "dib"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Uncompressed 24-bit/32-bit Windows bitmap raster."),
    TIFF("tiff", "TIFF", "tiff", setOf("tiff", "tif"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads/writes uncompressed and PackBits RGB/RGBA TIFF images with DPI metadata."),
    GIF("gif", "GIF (Animated/Static)", "gif", setOf("gif"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads/writes multi-frame animated GIF sequences with per-frame durations onto studio Frame2D timeline."),
    SVG("svg", "SVG (Scalable Vector)", "svg", setOf("svg"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Parses/exports editable vector shapes, bezier paths, strokes, and text layers without forced rasterization."),
    ICO("ico", "ICO (Windows Icon)", "ico", setOf("ico"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads multi-resolution ICO entries (PNG/DIB) and exports standard PNG-wrapped ICO."),
    EXR("exr", "EXR (OpenEXR HDR)", "exr", setOf("exr"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads/writes OpenEXR scanline HALF/FLOAT images with tone-mapped preview and HDR channel metadata."),
    HDR("hdr", "HDR (Radiance RGBE)", "hdr", setOf("hdr"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads/writes Radiance RGBE .hdr images (RLE & uncompressed) with exposure-mapped preview."),
    PSD("psd", "PSD (Photoshop Layered)", "psd", setOf("psd"), IoAssetCategory.IMAGE_2D, true, true, IoSupportTier.FULL, "Reads/writes 8-bit RGB/RGBA Photoshop PSD files preserving individual named layers, opacity, blend modes, and visibility."),
    AI("ai", "AI (Adobe Illustrator)", "ai", setOf("ai"), IoAssetCategory.IMAGE_2D, true, false, IoSupportTier.PARTIAL_INSPECT, "Validates Illustrator files; renders PDF-compatible AI previews and extracts PostScript metadata cleanly."),

    // Video & Audio
    MP4("mp4", "MP4 Video", "mp4", setOf("mp4", "m4v"), IoAssetCategory.VIDEO, true, false, IoSupportTier.READ_ONLY_FULL, "Inspects ISO-BMFF ftyp/mvhd/trak metadata, dimensions, duration, and extracts video poster frames on Android."),
    WEBM("webm", "WebM Video", "webm", setOf("webm"), IoAssetCategory.VIDEO, true, false, IoSupportTier.READ_ONLY_FULL, "Inspects EBML/Matroska WebM tracks, codec, resolution, and duration."),
    WAV("wav", "WAV Audio", "wav", setOf("wav"), IoAssetCategory.AUDIO, true, false, IoSupportTier.READ_ONLY_FULL, "Reads RIFF/WAVE header, PCM sample rate, channels, bit depth, and exact duration."),
    MP3("mp3", "MP3 Audio", "mp3", setOf("mp3"), IoAssetCategory.AUDIO, true, false, IoSupportTier.READ_ONLY_FULL, "Reads ID3 tags and MPEG audio frames to report bitrate, sample rate, channels, and duration."),
    OGG("ogg", "OGG Audio", "ogg", setOf("ogg", "oga"), IoAssetCategory.AUDIO, true, false, IoSupportTier.READ_ONLY_FULL, "Reads OggS page stream and Vorbis identification header metadata."),

    // Data & Archive
    JSON("json", "JSON Data", "json", setOf("json"), IoAssetCategory.DATA_TEXT, true, true, IoSupportTier.FULL, "Validates JSON syntax/structure (or imports HEAVEN EDITOR STUDIO project JSON directly)."),
    XML("xml", "XML Data", "xml", setOf("xml"), IoAssetCategory.DATA_TEXT, true, false, IoSupportTier.READ_ONLY_FULL, "Validates well-formed XML structure and inspects root/element hierarchy."),
    TXT("txt", "TXT Document", "txt", setOf("txt", "md", "csv"), IoAssetCategory.DATA_TEXT, true, false, IoSupportTier.READ_ONLY_FULL, "Validates UTF-8/UTF-16 text decoding and imports readable studio text notes."),
    ZIP("zip", "ZIP Archive", "zip", setOf("zip"), IoAssetCategory.ARCHIVE, true, true, IoSupportTier.FULL, "Safe ZIP inspection and extraction with strict zip-slip path traversal rejection and batch asset packaging."),

    UNKNOWN("unknown", "Unknown", "", emptySet(), IoAssetCategory.UNSUPPORTED, false, false, IoSupportTier.UNSUPPORTED, "Unrecognized file format.");

    val capabilities: FormatCapabilities
        get() = when (this) {
            HSTUDIO -> FormatCapabilities(
                geometry = true, hierarchy = true, materials = true, textures = true,
                uvs = true, skeletons = true, skinning = true, animation = true, morphTargets = true,
                importSupported = true, exportSupported = true, variantNotes = "Native lossless project schema"
            )
            GLB, GLTF, VRM -> FormatCapabilities(
                geometry = true, hierarchy = true, materials = true, textures = true,
                uvs = true, skeletons = true, skinning = true, animation = true, morphTargets = true,
                importSupported = true, exportSupported = true,
                variantNotes = if (this == GLB || this == VRM) "Binary container" else "JSON + companion buffers/textures"
            )
            FBX -> FormatCapabilities(
                geometry = true, hierarchy = true, materials = true, textures = true,
                uvs = true, skeletons = true, skinning = true, animation = true, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Exports ASCII 7.4 (full materials, textures, hierarchy, skinning, curves). Imports ASCII 7.x fully; Binary FBX 7100-7700 imports geometry, normals, UVs, and Model transforms only."
            )
            OBJ -> FormatCapabilities(
                geometry = true, hierarchy = false, materials = true, textures = true,
                uvs = true, skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Wavefront OBJ + paired .mtl & textures"
            )
            STL -> FormatCapabilities(
                geometry = true, hierarchy = false, materials = false, textures = false,
                uvs = false, skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Binary or ASCII triangle geometry only"
            )
            PLY -> FormatCapabilities(
                geometry = true, hierarchy = false, materials = false, textures = false,
                uvs = true, skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Binary or ASCII mesh with normals, UVs, and vertex colors"
            )
            DAE -> FormatCapabilities(
                geometry = true, hierarchy = true, materials = true, textures = true,
                uvs = true, skeletons = true, skinning = true, animation = true, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Collada 1.4.1 XML with materials, effects, images, hierarchy, skinning, and keyframe animations"
            )
            FMT_3DS -> FormatCapabilities(
                geometry = true, hierarchy = false, materials = true, textures = true,
                uvs = true, skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Binary 3DS chunks with UVs, diffuse/specular materials, texture map filenames, and face material groups (65,535 verts/mesh cap)"
            )
            USD, USDA, USDZ -> FormatCapabilities(
                geometry = true, hierarchy = true, materials = true, textures = true,
                uvs = true, skeletons = true, skinning = true, animation = true, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = when (this) {
                    USDZ -> "64-byte aligned STORED USDZ archive with USDA stage and bundled textures"
                    USD -> "ASCII USDA stage read/write; binary PXR-USDC .usd is structural inspect-only"
                    else -> "ASCII USDA stage with UsdPreviewSurface, Xform hierarchy, UsdSkel, and timeSamples"
                }
            )
            FMT_3MF, AMF, X3D -> FormatCapabilities(
                geometry = true, hierarchy = false, materials = false, textures = false,
                uvs = (this == X3D), skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Geometry exchange format (materials/textures are not emitted by current ${label} writer)"
            )
            BVH -> FormatCapabilities(
                geometry = false, hierarchy = true, materials = false, textures = false,
                uvs = false, skeletons = true, skinning = false, animation = true, morphTargets = false,
                importSupported = true, exportSupported = true,
                variantNotes = "Skeleton hierarchy and motion curves only"
            )
            USDC, STEP, IGES, BLEND -> FormatCapabilities(
                geometry = false, hierarchy = false, materials = false, textures = false,
                uvs = false, skeletons = false, skinning = false, animation = false, morphTargets = false,
                importSupported = true, exportSupported = false,
                variantNotes = "Structural header inspection & bounding-proxy preview only"
            )
            else -> FormatCapabilities(
                importSupported = canImport, exportSupported = canExport,
                variantNotes = capabilitySummary
            )
        }

    companion object {
        fun fromExtension(ext: String): FileFormatId {
            val clean = ext.trim().lowercase().removePrefix(".")
            if (clean.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it != UNKNOWN && clean in it.extensions } ?: UNKNOWN
        }
    }
}

enum class ValidationSeverity { INFO, WARNING, ERROR }

data class ValidationIssue(
    val severity: ValidationSeverity,
    val code: String,
    val message: String
)

data class DependencyRef(
    val rawPath: String,
    val kind: String,
    val resolved: Boolean,
    val resolvedName: String? = null
)

data class DetectedFileInfo(
    val fileName: String,
    val extension: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val format: FileFormatId,
    val category: IoAssetCategory,
    val detectionSource: String,
    val signatureSummary: String
)

data class ValidationReport(
    val isValid: Boolean,
    val format: FileFormatId,
    val issues: List<ValidationIssue> = emptyList(),
    val dependencies: List<DependencyRef> = emptyList(),
    val missingDependencies: List<String> = emptyList()
) {
    val warnings: List<String> get() = issues.filter { it.severity == ValidationSeverity.WARNING }.map { it.message }
    val errors: List<String> get() = issues.filter { it.severity == ValidationSeverity.ERROR }.map { it.message }
}

data class UniversalTexture(
    val id: String,
    val name: String,
    val uriOrPath: String? = null,
    val mimeType: String = "image/png",
    val encodedBytes: ByteArray? = null,
    val width: Int = 0,
    val height: Int = 0
)

data class UniversalMaterial(
    val id: String,
    val name: String,
    val baseColorRgba: FloatArray = floatArrayOf(0.76f, 0.78f, 0.82f, 1f),
    val metallic: Float = 0.1f,
    val roughness: Float = 0.55f,
    val emissionRgb: FloatArray = floatArrayOf(0f, 0f, 0f),
    val opacity: Float = 1f,
    val doubleSided: Boolean = false,
    val baseColorTextureId: String? = null,
    val normalTextureId: String? = null,
    val metallicRoughnessTextureId: String? = null,
    val aoTextureId: String? = null,
    val emissiveTextureId: String? = null,
    val opacityTextureId: String? = null,
    val roughnessTextureId: String? = null,
    val metallicTextureId: String? = null,
    val clearcoat: Float = 0f,
    val clearcoatRoughness: Float = 0.1f,
    val transmission: Float = 0f,
    val ior: Float = 1.5f,
    val sheen: Float = 0f,
    val sheenTintRgb: FloatArray = floatArrayOf(1f, 1f, 1f),
    val alphaMode: String = "OPAQUE",
    val alphaCutoff: Float = 0.5f
)

data class UniversalUvChannel(
    val name: String,
    val channelIndex: Int,
    val uvs: FloatArray,
    val isLightmap: Boolean = false
)

data class UniversalMorphTarget(
    val name: String,
    val positionDeltas: FloatArray,
    val normalDeltas: FloatArray? = null
)

data class UniversalMesh(
    val id: String,
    val name: String,
    val positions: FloatArray,
    val normals: FloatArray? = null,
    val uvs: FloatArray? = null,
    val colors: FloatArray? = null,
    val indices: IntArray,
    val materialIndex: Int = 0,
    val doubleSided: Boolean = false,
    val jointIndices: IntArray? = null,
    val jointWeights: FloatArray? = null,
    val uvChannelName: String = "UVMap",
    val extraUvChannels: List<UniversalUvChannel> = emptyList(),
    val uvSeams: LongArray? = null,
    val morphTargets: List<UniversalMorphTarget> = emptyList(),
    val morphWeights: FloatArray? = null
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

data class UniversalNode3D(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val meshIndices: List<Int> = emptyList(),
    val translation: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val rotationEulerDeg: FloatArray = floatArrayOf(0f, 0f, 0f),
    val scale: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
    val skinIndex: Int? = null,
    val extraAttributes: Map<String, String> = emptyMap()
)

data class UniversalSkin(
    val id: String,
    val name: String,
    val jointNames: List<String>,
    val parentJointIndices: List<Int> = emptyList(),
    val jointNodeIds: List<String> = emptyList(),
    val inverseBindMatrices: FloatArray? = null,
    val skeletonRootNodeId: String? = null,
    val constraintsSummary: List<String> = emptyList()
)

data class UniversalKeyframeTrack(
    val targetNodeId: String,
    val property: String,
    val timesSec: FloatArray,
    val values: FloatArray,
    val componentsPerSample: Int,
    val interpolation: String = "LINEAR"
)

data class UniversalAnimationClip(
    val id: String,
    val name: String,
    val durationSec: Float,
    val tracks: List<UniversalKeyframeTrack> = emptyList()
)

data class UniversalScene3D(
    val sourceFormat: FileFormatId,
    val name: String,
    val meshes: List<UniversalMesh>,
    val materials: List<UniversalMaterial> = emptyList(),
    val textures: List<UniversalTexture> = emptyList(),
    val nodes: List<UniversalNode3D> = emptyList(),
    val skins: List<UniversalSkin> = emptyList(),
    val animations: List<UniversalAnimationClip> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val dependencies: List<DependencyRef> = emptyList(),
    val warnings: List<String> = emptyList(),
    val isPartialRepresentation: Boolean = false
) {
    val totalVertices: Int get() = meshes.sumOf { it.vertexCount }
    val totalTriangles: Int get() = meshes.sumOf { it.triangleCount }
}

data class UniversalRasterImage(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
    val hasAlpha: Boolean = true,
    val bitDepth: Int = 8,
    val dpiX: Int = 72,
    val dpiY: Int = 72,
    val floatRgba: FloatArray? = null,
    val colorSpaceLabel: String = "sRGB",
    val sourceFormat: FileFormatId = FileFormatId.PNG
)

data class UniversalVectorElement(
    val id: String,
    val kind: String,
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val points: List<Pair<Float, Float>> = emptyList(),
    val text: String? = null,
    val fontSize: Float = 24f,
    val fillArgb: Long? = 0xFF38BDF8L,
    val strokeArgb: Long? = null,
    val strokeWidth: Float = 2f,
    val opacity: Float = 1f,
    val cornerRadius: Float = 0f,
    val closed: Boolean = true,
    val rotationDeg: Float = 0f
)

data class UniversalLayer2D(
    val id: String,
    val name: String,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val blendMode: String = "NORMAL",
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val raster: UniversalRasterImage? = null,
    val vectors: List<UniversalVectorElement> = emptyList()
)

data class UniversalFrame2D(
    val id: String,
    val name: String,
    val durationMs: Int = 100,
    val layers: List<UniversalLayer2D>
)

data class UniversalDocument2D(
    val sourceFormat: FileFormatId,
    val name: String,
    val width: Int,
    val height: Int,
    val dpi: Int = 72,
    val hasAlpha: Boolean = true,
    val colorMode: String = "RGB (8-bit)",
    val frames: List<UniversalFrame2D>,
    val metadata: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList()
)

data class MediaAssetInfo(
    val format: FileFormatId,
    val fileName: String,
    val durationMs: Long?,
    val width: Int? = null,
    val height: Int? = null,
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val bitDepth: Int? = null,
    val bitrateBps: Int? = null,
    val codecSummary: String = "",
    val metadata: Map<String, String> = emptyMap(),
    val previewImage: UniversalRasterImage? = null
)

data class ArchiveEntryInfo(
    val entryPath: String,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val isDirectory: Boolean,
    val isSafePath: Boolean,
    val detectedFormat: FileFormatId
)

data class ArchiveInspectionResult(
    val archiveName: String,
    val totalEntries: Int,
    val blockedUnsafeEntries: List<String>,
    val entries: List<ArchiveEntryInfo>,
    val warnings: List<String> = emptyList()
)

data class ImportOptions(
    val maxBytes: Int = 48 * 1024 * 1024,
    val autoCenterAndScale3D: Boolean = true,
    val maxImageDimension: Int = 2048,
    val siblingFiles: Map<String, ByteArray> = emptyMap()
)

data class ExportOptions3D(
    val scaleFactor: Float = 1.0f,
    val triangulate: Boolean = true,
    val applyModifiers: Boolean = true,
    val includeMaterials: Boolean = true,
    val includeTextures: Boolean = true,
    val includeAnimation: Boolean = true,
    val binaryVariant: Boolean = true,
    val selectedObjectIdsOnly: Set<String>? = null,
    val includeRigging: Boolean = true,
    val axisConversion: String = "Y-Up / Right-Handed",
    val polygonReductionPct: Int = 0
)

data class ExportOptions2D(
    val scalePercent: Int = 100,
    val quality: Int = 92,
    val transparentBackground: Boolean = true,
    val backgroundArgb: Long = 0xFFFFFFFFL,
    val activeLayerOnly: Boolean = false,
    val activeFrameOnly: Boolean = true
)

enum class IoJobState { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED }

data class IoJobProgress(
    val jobId: String,
    val label: String,
    val isExport: Boolean,
    val format: FileFormatId,
    val progress: Float,
    val state: IoJobState,
    val message: String = ""
)

sealed interface UniversalImportPayload {
    data class Project(val document: ProjectDocument) : UniversalImportPayload
    data class Scene3D(val scene: UniversalScene3D) : UniversalImportPayload
    data class Doc2D(val document: UniversalDocument2D) : UniversalImportPayload
    data class Media(val info: MediaAssetInfo, val rawBytes: ByteArray? = null) : UniversalImportPayload
    data class TextData(val format: FileFormatId, val title: String, val textContent: String, val metadata: Map<String, String>) : UniversalImportPayload
    data class Archive(val inspection: ArchiveInspectionResult, val nestedAssets: List<UniversalImportResult> = emptyList()) : UniversalImportPayload
}

data class UniversalImportResult(
    val detected: DetectedFileInfo,
    val validation: ValidationReport,
    val payload: UniversalImportPayload?,
    val summary: String
)

data class UniversalExportOutput(
    val format: FileFormatId,
    val primaryFileName: String,
    val primaryBytes: ByteArray,
    val companionFiles: Map<String, ByteArray> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val rigCompatibilityReport: RigExportCompatibilityReport? = null,
    val uvCompatibilityReport: UvExportCompatibilityReport? = null,
    val materialCompatibilityReport: MaterialExportCompatibilityReport? = null,
    val animationCompatibilityReport: AnimationExportCompatibilityReport? = null
) {
    val requiresBundleZip: Boolean get() = companionFiles.isNotEmpty()
}
