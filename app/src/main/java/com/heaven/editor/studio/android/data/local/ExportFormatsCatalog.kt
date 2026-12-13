package com.heaven.editor.studio.android.data.local

import com.heaven.editor.studio.android.domain.model.ExportCategory
import com.heaven.editor.studio.android.domain.model.ExportFormatSpec
import com.heaven.editor.studio.android.io.FileFormatId

object ExportFormatsCatalog {

    private fun fromFormat3D(
        id: String,
        label: String,
        format: FileFormatId,
        category: ExportCategory = ExportCategory.MODEL_3D,
        supportsAxisScale: Boolean = format.canExport,
        isImplementedNow: Boolean = format.canExport,
        noteOverride: String? = null
    ): ExportFormatSpec {
        val c = format.capabilities
        return ExportFormatSpec(
            id = id,
            label = label,
            extension = format.primaryExtension,
            category = category,
            supportsTextures = c.textures,
            supportsMaterials = c.materials,
            supportsRigging = c.skeletons || c.skinning,
            supportsAnimation = c.animation,
            supportsCamerasAndLights = false,
            supportsAxisScale = supportsAxisScale,
            isImplementedNow = isImplementedNow,
            compatibilityNote = noteOverride ?: c.variantNotes.ifBlank { format.capabilitySummary },
            supportsGeometry = c.geometry,
            supportsHierarchy = c.hierarchy,
            supportsUvs = c.uvs,
            supportsSkeletons = c.skeletons,
            supportsSkinning = c.skinning,
            supportsMorphTargets = c.morphTargets
        )
    }

    val allFormats: List<ExportFormatSpec> = listOf(
        // Project
        ExportFormatSpec(
            id = "hstudio",
            label = "HEAVEN EDITOR STUDIO Project (.hstudio)",
            extension = "hstudio",
            category = ExportCategory.NATIVE_PROJECT,
            supportsTextures = true,
            supportsMaterials = true,
            supportsRigging = true,
            supportsAnimation = true,
            supportsCamerasAndLights = true,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Native offline JSON project archive preserving all 2D layers, 3D meshes, UVs, modifiers, materials, and keyframes.",
            supportsGeometry = true,
            supportsHierarchy = true,
            supportsUvs = true,
            supportsSkeletons = true,
            supportsSkinning = true,
            supportsMorphTargets = true
        ),
        ExportFormatSpec(
            id = "json",
            label = "JSON Project Data (.json)",
            extension = "json",
            category = ExportCategory.NATIVE_PROJECT,
            supportsTextures = false,
            supportsMaterials = true,
            supportsRigging = true,
            supportsAnimation = true,
            supportsCamerasAndLights = true,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Standard UTF-8 JSON export of the full HEAVEN EDITOR STUDIO project schema.",
            supportsGeometry = true,
            supportsHierarchy = true,
            supportsUvs = true,
            supportsSkeletons = true,
            supportsSkinning = true,
            supportsMorphTargets = true
        ),

        // 2D
        ExportFormatSpec(
            id = "png",
            label = "PNG",
            extension = "png",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Lossless 2D RGBA raster image with alpha transparency support."
        ),
        ExportFormatSpec(
            id = "jpg",
            label = "JPG / JPEG",
            extension = "jpg",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Compressed RGB image without alpha channel; respects compression quality slider."
        ),
        ExportFormatSpec(
            id = "webp",
            label = "WebP",
            extension = "webp",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Compressed RGBA WebP raster image preserving transparency."
        ),
        ExportFormatSpec(
            id = "svg",
            label = "SVG (Vector)",
            extension = "svg",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Exports editable vector shapes, paths, strokes, and text layers into scalable SVG groups."
        ),
        ExportFormatSpec(
            id = "gif",
            label = "GIF",
            extension = "gif",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = true,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "256-color GIF89a image (supports multi-frame export when Active Frame Only is off)."
        ),
        ExportFormatSpec(
            id = "bmp",
            label = "BMP",
            extension = "bmp",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Uncompressed 32-bit BGRA Windows bitmap preserving alpha channel."
        ),
        ExportFormatSpec(
            id = "tiff",
            label = "TIFF",
            extension = "tiff",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Uncompressed RGBA TIFF raster image with DPI resolution tags."
        ),
        ExportFormatSpec(
            id = "psd",
            label = "PSD (Layered Photoshop)",
            extension = "psd",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Exports 8-bit RGB/RGBA PSD with individual studio layers, names, opacity, and visibility flags."
        ),
        ExportFormatSpec(
            id = "ico",
            label = "ICO (Windows Icon)",
            extension = "ico",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "PNG-encoded Windows .ico icon container (auto-fitted up to 256×256 px)."
        ),
        ExportFormatSpec(
            id = "exr",
            label = "EXR (OpenEXR)",
            extension = "exr",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "OpenEXR 2.0 RGBA HALF-float linear scanline image."
        ),
        ExportFormatSpec(
            id = "hdr",
            label = "HDR (Radiance RGBE)",
            extension = "hdr",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = true,
            compatibilityNote = "Radiance RGBE high-dynamic-range floating-point raster."
        ),
        ExportFormatSpec(
            id = "tga",
            label = "TGA",
            extension = "tga",
            category = ExportCategory.IMAGE_2D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = false,
            compatibilityNote = "Targa raster encoding is not implemented; export PNG, BMP, or TIFF instead."
        ),

        // 3D (capabilities derived from FileFormatId.capabilities)
        fromFormat3D("glb", "GLB (Binary glTF 2.0)", FileFormatId.GLB),
        fromFormat3D("gltf", "GLTF (glTF 2.0 + Bundle)", FileFormatId.GLTF),
        fromFormat3D("vrm", "VRM (Humanoid glTF)", FileFormatId.VRM),
        fromFormat3D("fbx", "FBX (ASCII 7.4 Export / ASCII+Bin Import)", FileFormatId.FBX),
        fromFormat3D("obj", "OBJ (Wavefront + MTL)", FileFormatId.OBJ),
        fromFormat3D("stl", "STL (Binary / ASCII)", FileFormatId.STL),
        fromFormat3D("ply", "PLY (Polygon File)", FileFormatId.PLY),
        fromFormat3D("dae", "DAE (Collada 1.4)", FileFormatId.DAE),
        fromFormat3D("3ds", "3DS (3D Studio Binary)", FileFormatId.FMT_3DS),
        fromFormat3D("usda", "USDA (ASCII USD)", FileFormatId.USDA),
        fromFormat3D("usdz", "USDZ (AR USD Archive)", FileFormatId.USDZ),
        fromFormat3D("3mf", "3MF (Manufacturing)", FileFormatId.FMT_3MF),
        fromFormat3D("amf", "AMF (Additive Mfg)", FileFormatId.AMF),
        fromFormat3D("x3d", "X3D (Extensible 3D)", FileFormatId.X3D),
        fromFormat3D("usd", "USD (ASCII Stage)", FileFormatId.USD),
        ExportFormatSpec(
            id = "abc",
            label = "ABC / Alembic",
            extension = "abc",
            category = ExportCategory.MODEL_3D,
            supportsTextures = false,
            supportsMaterials = false,
            supportsRigging = false,
            supportsAnimation = false,
            supportsCamerasAndLights = false,
            supportsAxisScale = false,
            isImplementedNow = false,
            compatibilityNote = "Alembic Ogawa/HDF5 cache import/export is not implemented.",
            supportsGeometry = false
        ),
        fromFormat3D(
            id = "blend",
            label = "BLEND (Blender Native)",
            format = FileFormatId.BLEND,
            supportsAxisScale = false,
            isImplementedNow = false,
            noteOverride = "BLEND is structural inspect-only (header & bounding preview); export GLB, FBX, or OBJ for full mesh workflows."
        ),
        fromFormat3D(
            id = "step",
            label = "STEP (ISO 10303-21 CAD)",
            format = FileFormatId.STEP,
            supportsAxisScale = false,
            isImplementedNow = false,
            noteOverride = "STEP is structural inspect-only (CARTESIAN_POINT hull preview); CAD B-Rep export is not implemented."
        ),
        fromFormat3D(
            id = "iges",
            label = "IGES (CAD Exchange)",
            format = FileFormatId.IGES,
            supportsAxisScale = false,
            isImplementedNow = false,
            noteOverride = "IGES is structural inspect-only; NURBS CAD export is not implemented."
        ),
        fromFormat3D(
            id = "usdc",
            label = "USDC (Binary USD Crate)",
            format = FileFormatId.USDC,
            supportsAxisScale = false,
            isImplementedNow = false,
            noteOverride = "Binary PXR-USDC Crate is header/TOC inspect-only; export USDA or USDZ instead."
        ),

        // Animation / Motion
        fromFormat3D("fbx_anim", "FBX Scene + Animation (ASCII 7.4)", FileFormatId.FBX, ExportCategory.ANIMATION_MOTION),
        fromFormat3D("gltf_anim", "GLB Scene + Animation", FileFormatId.GLB, ExportCategory.ANIMATION_MOTION),
        ExportFormatSpec("gif_anim", "Animated GIF Loop", "gif", ExportCategory.ANIMATION_MOTION, false, false, false, true, false, false, true, "Exports all 2D timeline frames into a looping GIF89a animation with per-frame durations."),
        ExportFormatSpec("img_seq", "Image Sequence (PNG ZIP)", "zip", ExportCategory.ANIMATION_MOTION, false, false, false, true, false, false, true, "Exports every 2D animation frame as numbered PNGs inside a ZIP package."),
        fromFormat3D("bvh", "BVH (Motion Capture)", FileFormatId.BVH, ExportCategory.ANIMATION_MOTION),
        ExportFormatSpec("alembic_anim", "Alembic Motion", "abc", ExportCategory.ANIMATION_MOTION, false, false, false, false, false, false, false, "Alembic Ogawa/HDF5 animation cache export is not implemented.", supportsGeometry = false),
        ExportFormatSpec("mp4", "MP4 Video", "mp4", ExportCategory.ANIMATION_MOTION, false, false, false, false, false, false, false, "MP4 video muxing/encoding is not implemented; import inspection only.")
    )

    val supported3DImportExtensions = setOf(
        "glb", "gltf", "fbx", "obj", "stl", "ply", "dae", "3ds",
        "usd", "usda", "usdz", "vrm", "bvh", "3mf", "amf", "x3d"
    )
    val partial3DImportExtensions = setOf("usdc", "step", "stp", "iges", "igs", "blend")
    val planned3DImportExtensions = emptySet<String>()
    val supported2DImportExtensions = setOf(
        "png", "jpg", "jpeg", "webp", "bmp", "dib", "tiff", "tif",
        "gif", "svg", "ico", "exr", "hdr", "psd"
    )
    val partial2DImportExtensions = setOf("ai")
    val planned2DImportExtensions = emptySet<String>()
    val supportedMediaExtensions = setOf("mp4", "m4v", "webm", "wav", "mp3", "ogg", "oga")
    val supportedDataAndArchiveExtensions = setOf("json", "xml", "txt", "md", "csv", "zip")
    val plannedAnimImportExtensions = emptySet<String>()
    val supportedProjectExtensions = setOf("hstudio", "json")
}
