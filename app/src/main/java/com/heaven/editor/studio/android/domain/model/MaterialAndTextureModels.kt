package com.heaven.editor.studio.android.domain.model

import java.util.UUID

// =========================================================================
// PHASE 5: MATERIALS, PBR SHADING, NODES, TEXTURES, PAINTING & BAKING MODELS
// =========================================================================

enum class PbrWorkflowMode(val label: String) {
    METALLIC_ROUGHNESS("Metallic-Roughness"),
    SPECULAR_GLOSSINESS("Specular-Glossiness")
}

enum class MaterialAlphaMode(val label: String) {
    OPAQUE("Opaque"),
    MASK("Alpha Mask"),
    BLEND("Alpha Blend")
}

enum class TextureMapChannel(val label: String, val shortLabel: String, val isLinear: Boolean) {
    BASE_COLOR("Base Color (Albedo)", "Albedo", false),
    NORMAL("Normal Map", "Normal", true),
    ROUGHNESS("Roughness Map", "Rough", true),
    METALLIC("Metallic Map", "Metal", true),
    AMBIENT_OCCLUSION("Ambient Occlusion", "AO", true),
    EMISSIVE("Emissive Map", "Emissive", false),
    OPACITY("Opacity / Alpha Map", "Alpha", true),
    HEIGHT("Height Map", "Height", true),
    DISPLACEMENT("Displacement Map", "Displace", true),
    SPECULAR("Specular Map", "Spec", true),
    CLEARCOAT("Clearcoat Map", "Coat", true)
}

enum class MaterialPreviewChannel(val label: String, val shaderModeIndex: Int) {
    COMBINED_PBR("Combined PBR", 0),
    BASE_COLOR("Albedo Only", 1),
    NORMAL("Normals", 2),
    ROUGHNESS("Roughness", 3),
    METALLIC("Metallic", 4),
    AMBIENT_OCCLUSION("AO", 5),
    EMISSIVE("Emission", 6),
    ALPHA("Opacity", 7),
    UV_GRID("UV / Checker", 8)
}

enum class TextureWrapMode(val label: String) {
    REPEAT("Repeat"),
    CLAMP("Clamp"),
    MIRROR("Mirror")
}

enum class TextureFilterMode(val label: String) {
    LINEAR("Bilinear"),
    NEAREST("Nearest (Pixel)"),
    TRILINEAR("Trilinear (Mipmap)")
}

enum class TextureColorSpace(val label: String) {
    SRGB("sRGB (Color)"),
    LINEAR("Linear (Data)")
}

enum class TextureFormatKind(val label: String, val extension: String) {
    PNG("PNG (Lossless RGBA)", "png"),
    JPG("JPEG (Compact Color)", "jpg"),
    WEBP("WebP (RGBA)", "webp"),
    BMP("BMP (Uncompressed)", "bmp"),
    TIFF("TIFF (16/8-bit Raster)", "tiff"),
    EXR("EXR (HDR Linear)", "exr"),
    HDR("HDR (RGBE Linear)", "hdr")
}

data class TextureUvTransform(
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val rotationDeg: Float = 0f,
    val tilingEnabled: Boolean = true,
    val wrapMode: TextureWrapMode = TextureWrapMode.REPEAT,
    val filterMode: TextureFilterMode = TextureFilterMode.TRILINEAR,
    val uvChannelIndex: Int = 0
)

data class TextureMapSlotBinding(
    val channel: TextureMapChannel,
    val textureId: String,
    val strength: Float = 1.0f,
    val uvChannelIndex: Int = 0,
    val colorSpace: TextureColorSpace = if (channel.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB
)

enum class MaterialLayerBlendMode(val label: String) {
    NORMAL("Normal"),
    MULTIPLY("Multiply"),
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    ADD("Add"),
    HEIGHT_LERP("Height Blend"),
    EDGE_WEAR("Edge Wear Mask"),
    DIRT_CAVITY("Dirt / AO Mask")
}

data class MaterialLayerSpec(
    val id: String = "mlay_${UUID.randomUUID().toString().take(8)}",
    val name: String = "Overlay Layer",
    val enabled: Boolean = true,
    val blendMode: MaterialLayerBlendMode = MaterialLayerBlendMode.NORMAL,
    val opacity: Float = 0.75f,
    val baseColorArgb: Long = 0xFF94A3B8,
    val metallic: Float = 0.2f,
    val roughness: Float = 0.65f,
    val normalStrength: Float = 1.0f,
    val maskTextureId: String? = null,
    val heightThreshold: Float = 0.5f,
    val heightContrast: Float = 0.3f,
    val proceduralMaskSeed: Int = 42
)

// =========================================================================
// SHADER & MATERIAL NODE SYSTEM (25 Functional Node Types)
// =========================================================================

enum class ShaderNodeType(val label: String, val category: String) {
    PRINCIPLED_PBR("Principled PBR", "Shader"),
    DIFFUSE_BSDF("Diffuse BSDF", "Shader"),
    GLOSSY_BSDF("Glossy BSDF", "Shader"),
    EMISSION_SHADER("Emission", "Shader"),
    TRANSPARENT_BSDF("Transparent BSDF", "Shader"),
    MIX_SHADER("Mix Shader", "Shader"),
    ADD_SHADER("Add Shader", "Shader"),
    IMAGE_TEXTURE("Image Texture", "Texture"),
    UV_COORDS("UV Coordinates", "Input"),
    GENERATED_COORDS("Generated Coords", "Input"),
    NORMAL_MAP("Normal Map", "Vector"),
    BUMP("Bump", "Vector"),
    COLOR_RAMP("Color Ramp", "Converter"),
    RGB_COLOR("RGB", "Input"),
    VALUE_SCALAR("Value", "Input"),
    MATH("Math", "Converter"),
    VECTOR_MATH("Vector Math", "Vector"),
    MAPPING("Mapping", "Vector"),
    NOISE_TEXTURE("Noise Texture", "Texture"),
    VORONOI_TEXTURE("Voronoi Texture", "Texture"),
    CHECKER_TEXTURE("Checker Texture", "Texture"),
    GRADIENT_TEXTURE("Gradient Texture", "Texture"),
    FRESNEL("Fresnel", "Input"),
    SEPARATE_COLOR("Separate Color", "Converter"),
    COMBINE_COLOR("Combine Color", "Converter")
}

enum class ShaderMathOp(val label: String) {
    ADD("Add"),
    SUBTRACT("Subtract"),
    MULTIPLY("Multiply"),
    DIVIDE("Divide"),
    POWER("Power"),
    MIN("Minimum"),
    MAX("Maximum"),
    CLAMP("Clamp 0..1"),
    SMOOTHSTEP("Smoothstep"),
    INVERT("1 - X")
}

enum class ShaderVectorOp(val label: String) {
    ADD("Add"),
    SUBTRACT("Subtract"),
    SCALE("Scale"),
    NORMALIZE("Normalize"),
    DOT("Dot Product"),
    CROSS("Cross Product")
}

data class ColorRampStop(
    val position: Float,
    val colorArgb: Long
)

data class ShaderNodeGroup(
    val id: String,
    val name: String,
    val colorArgb: Long = 0xFF334155
)

data class ShaderNode(
    val id: String = "snode_${UUID.randomUUID().toString().take(8)}",
    val type: ShaderNodeType,
    val title: String = type.label,
    val x: Float = 0f,
    val y: Float = 0f,
    val groupId: String? = null,
    val isOutputRoot: Boolean = (type == ShaderNodeType.PRINCIPLED_PBR),
    val floatParams: Map<String, Float> = emptyMap(),
    val colorParams: Map<String, Long> = emptyMap(),
    val stringParams: Map<String, String> = emptyMap(),
    val rampStops: List<ColorRampStop> = listOf(
        ColorRampStop(0f, 0xFF000000),
        ColorRampStop(1f, 0xFFFFFFFF)
    )
)

data class ShaderLink(
    val id: String = "slink_${UUID.randomUUID().toString().take(8)}",
    val fromNodeId: String,
    val fromSocket: String,
    val toNodeId: String,
    val toSocket: String
)

data class ShaderNodeGraph(
    val id: String = "graph_${UUID.randomUUID().toString().take(8)}",
    val name: String = "Material Graph",
    val nodes: List<ShaderNode> = emptyList(),
    val links: List<ShaderLink> = emptyList(),
    val groups: List<ShaderNodeGroup> = emptyList(),
    val outputNodeId: String? = null
)

// =========================================================================
// TEXTURE ASSETS, LAYERS, PROCEDURAL GENERATORS & 2D EDITOR
// =========================================================================

enum class TextureAssetPurpose(val label: String) {
    PAINTED("Painted Texture"),
    PROCEDURAL("Procedural Texture"),
    IMPORTED("Imported Image"),
    BAKED("Baked Map"),
    MASK("Utility / Mask")
}

enum class TextureBlendMode(val label: String) {
    NORMAL("Normal"),
    MULTIPLY("Multiply"),
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    ADD("Add"),
    SUBTRACT("Subtract"),
    SOFT_LIGHT("Soft Light")
}

enum class ProceduralPatternType(val label: String, val isMaskUtility: Boolean = false) {
    PERLIN_FBM("Noise / FBM"),
    VORONOI_CELLULAR("Voronoi / Cellular"),
    CHECKERBOARD("Checkerboard"),
    GRADIENT_LINEAR("Linear Gradient"),
    GRADIENT_RADIAL("Radial Gradient"),
    WOOD_GRAIN("Wood Grain"),
    MARBLE_VEINS("Marble Veins"),
    STONE_CONCRETE("Stone / Concrete"),
    WOVEN_FABRIC("Fabric Weave"),
    BRUSHED_METAL("Brushed Metal"),
    SCRATCHES("Scratches Mask", true),
    DIRT_GRIME("Dirt / Grime Mask", true),
    RUST_WEAR("Rust / Wear Mask", true)
}

data class ProceduralTextureRecipe(
    val patternType: ProceduralPatternType = ProceduralPatternType.PERLIN_FBM,
    val seed: Int = 101,
    val scale: Float = 6.0f,
    val detailOctaves: Int = 4,
    val roughness: Float = 0.55f,
    val distortion: Float = 0.25f,
    val angleDeg: Float = 0f,
    val colorAArgb: Long = 0xFF1F2937,
    val colorBArgb: Long = 0xFFE5E7EB,
    val seamless: Boolean = true,
    val contrast: Float = 1.0f,
    val balance: Float = 0.5f,
    val normalStrength: Float = 2.0f
)

data class TextureLayerGroup(
    val id: String,
    val name: String,
    val isVisible: Boolean = true,
    val isExpanded: Boolean = true,
    val opacity: Float = 1.0f
)

data class TextureLayer(
    val id: String = "tlay_${UUID.randomUUID().toString().take(8)}",
    val name: String = "Layer 1",
    val width: Int,
    val height: Int,
    val pixelsArgb: IntArray,
    val isVisible: Boolean = true,
    val opacity: Float = 1.0f,
    val blendMode: TextureBlendMode = TextureBlendMode.NORMAL,
    val isLocked: Boolean = false,
    val groupId: String? = null,
    val maskAlpha: ByteArray? = null,
    val clipToBelow: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TextureLayer) return false
        return id == other.id &&
            name == other.name &&
            width == other.width &&
            height == other.height &&
            isVisible == other.isVisible &&
            opacity == other.opacity &&
            blendMode == other.blendMode &&
            isLocked == other.isLocked &&
            groupId == other.groupId &&
            clipToBelow == other.clipToBelow &&
            pixelsArgb.contentEquals(other.pixelsArgb) &&
            (maskAlpha?.contentEquals(other.maskAlpha) ?: (other.maskAlpha == null))
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + width
        r = 31 * r + height
        r = 31 * r + pixelsArgb.contentHashCode()
        return r
    }
}

data class TextureAsset(
    val id: String = "tex_${UUID.randomUUID().toString().take(8)}",
    val name: String = "Texture",
    val width: Int = 512,
    val height: Int = 512,
    val channelHint: TextureMapChannel = TextureMapChannel.BASE_COLOR,
    val colorSpace: TextureColorSpace = TextureColorSpace.SRGB,
    val purpose: TextureAssetPurpose = TextureAssetPurpose.PAINTED,
    val layers: List<TextureLayer> = emptyList(),
    val groups: List<TextureLayerGroup> = emptyList(),
    val activeLayerId: String? = null,
    val flattenedArgb: IntArray = IntArray(width * height),
    val revision: Long = 1L,
    val proceduralRecipe: ProceduralTextureRecipe? = null,
    val sourceFormat: TextureFormatKind = TextureFormatKind.PNG
) {
    val estimatedMemoryBytes: Long
        get() = (flattenedArgb.size.toLong() * 4L) + layers.sumOf {
            (it.pixelsArgb.size.toLong() * 4L) + (it.maskAlpha?.size?.toLong() ?: 0L)
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TextureAsset) return false
        return id == other.id &&
            name == other.name &&
            width == other.width &&
            height == other.height &&
            channelHint == other.channelHint &&
            colorSpace == other.colorSpace &&
            purpose == other.purpose &&
            activeLayerId == other.activeLayerId &&
            revision == other.revision &&
            proceduralRecipe == other.proceduralRecipe &&
            sourceFormat == other.sourceFormat &&
            groups == other.groups &&
            layers == other.layers &&
            flattenedArgb.contentEquals(other.flattenedArgb)
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + width
        r = 31 * r + height
        r = 31 * r + revision.hashCode()
        return r
    }
}

// =========================================================================
// 3D SURFACE & 2D TEXTURE PAINTING ENGINE MODELS
// =========================================================================

enum class PaintBrushTool(val label: String) {
    PAINT_BRUSH("Brush"),
    ERASER("Eraser"),
    SOFT_BRUSH("Soft Brush"),
    HARD_BRUSH("Hard Brush"),
    AIRBRUSH("Airbrush"),
    SMUDGE("Smudge"),
    BLUR("Blur"),
    SHARPEN("Sharpen"),
    CLONE_BRUSH("Clone"),
    FILL_BUCKET("Fill"),
    GRADIENT_TOOL("Gradient"),
    TEXTURE_STAMP("Stamp"),
    PATTERN_BRUSH("Pattern")
}

data class TexturePaintSettings(
    val activeTool: PaintBrushTool = PaintBrushTool.PAINT_BRUSH,
    val activeTextureId: String? = null,
    val targetChannel: TextureMapChannel = TextureMapChannel.BASE_COLOR,
    val sizePx: Float = 24f,
    val opacity: Float = 0.9f,
    val flow: Float = 0.85f,
    val hardness: Float = 0.65f,
    val spacing: Float = 0.25f,
    val angleDeg: Float = 0f,
    val followStrokeAngle: Boolean = false,
    val colorArgb: Long = 0xFF38BDF8,
    val secondaryColorArgb: Long = 0xFF0F172A,
    val blendMode: TextureBlendMode = TextureBlendMode.NORMAL,
    val symmetryX: Boolean = false,
    val symmetryY: Boolean = false,
    val symmetryZ: Boolean = false,
    val stabilizeStroke: Boolean = true,
    val smoothingFactor: Float = 0.45f,
    val isolateActiveUvIsland: Boolean = false,
    val maskToSelectedFaces: Boolean = false,
    val seamBleedPx: Int = 4,
    val patternType: ProceduralPatternType = ProceduralPatternType.CHECKERBOARD,
    val stampTextureId: String? = null,
    val cloneSourceU: Float = 0.5f,
    val cloneSourceV: Float = 0.5f,
    val cloneSourceSet: Boolean = false,
    val pressureMultiplier: Float = 1.0f,
    val texturePaintLayoutSplit: Boolean = false
)

// =========================================================================
// TEXTURE BAKING MODELS
// =========================================================================

enum class BakeTargetChannel(val label: String, val outputChannel: TextureMapChannel) {
    BASE_COLOR("Base Color", TextureMapChannel.BASE_COLOR),
    NORMAL("Normal Map", TextureMapChannel.NORMAL),
    AMBIENT_OCCLUSION("Ambient Occlusion", TextureMapChannel.AMBIENT_OCCLUSION),
    ROUGHNESS("Roughness", TextureMapChannel.ROUGHNESS),
    METALLIC("Metallic", TextureMapChannel.METALLIC),
    EMISSIVE("Emission", TextureMapChannel.EMISSIVE),
    COMBINED("Combined Lit PBR", TextureMapChannel.BASE_COLOR),
    HEIGHT("Height / Bump", TextureMapChannel.HEIGHT)
}

enum class NormalBakeSpace(val label: String) {
    TANGENT("Tangent Space"),
    OBJECT("Object Space")
}

data class TextureBakeSettings(
    val selectedChannels: Set<BakeTargetChannel> = setOf(
        BakeTargetChannel.BASE_COLOR,
        BakeTargetChannel.NORMAL,
        BakeTargetChannel.AMBIENT_OCCLUSION
    ),
    val resolution: Int = 512,
    val dilationMarginPx: Int = 8,
    val samples: Int = 8,
    val rayDistance: Float = 0.25f,
    val highPolySourceObjectId: String? = null,
    val uvChannelIndex: Int = 0,
    val normalSpace: NormalBakeSpace = NormalBakeSpace.TANGENT,
    val packOrmTexture: Boolean = false
)

// =========================================================================
// PRESET CATALOG, SPECIALIZED WORKFLOWS, OFFLINE LIBRARY & EXPORT REPORTS
// =========================================================================

enum class MaterialPresetCategory(val label: String) {
    METALS("Metals"),
    PLASTICS_RUBBER("Synthetic"),
    ORGANIC_SURFACE("Organic & Stone"),
    GLASS_LIQUID("Glass & Water"),
    EMISSIVE("Emissive"),
    SPECIALIZED("Workflow Templates"),
    CUSTOM("User Library")
}

data class MaterialPresetSpec(
    val id: String,
    val name: String,
    val category: MaterialPresetCategory,
    val baseColorArgb: Long,
    val metallic: Float,
    val roughness: Float,
    val specular: Float = 0.5f,
    val ior: Float = 1.5f,
    val transmission: Float = 0f,
    val clearcoat: Float = 0f,
    val clearcoatRoughness: Float = 0.1f,
    val sheen: Float = 0f,
    val sheenTintArgb: Long = 0xFFFFFFFF,
    val emissionArgb: Long = 0xFF000000,
    val emissionStrength: Float = 0f,
    val alpha: Float = 1f,
    val alphaMode: MaterialAlphaMode = MaterialAlphaMode.OPAQUE,
    val doubleSided: Boolean = false,
    val proceduralHint: ProceduralPatternType? = null,
    val description: String = ""
)

data class MaterialLibraryTemplate(
    val id: String,
    val name: String,
    val category: MaterialPresetCategory = MaterialPresetCategory.CUSTOM,
    val material: MaterialSlot3D,
    val createdAt: Long = System.currentTimeMillis()
)

data class MaterialExportCompatibilityReport(
    val formatId: String,
    val supportsPbrMetallicRoughness: Boolean,
    val supportsEmbeddedTextures: Boolean,
    val supportsCompanionTextures: Boolean,
    val supportsClearcoatTransmission: Boolean,
    val supportsPerFaceMaterials: Boolean,
    val warnings: List<String> = emptyList(),
    val summary: String = ""
)
