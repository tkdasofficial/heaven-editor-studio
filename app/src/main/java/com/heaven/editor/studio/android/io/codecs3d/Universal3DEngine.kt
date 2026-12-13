package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.RetopologyEngine
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.rigging.BoneHierarchySolver
import com.heaven.editor.studio.android.engine3d.textures.PngDecoderPure
import com.heaven.editor.studio.android.engine3d.textures.PngEncoderPure
import com.heaven.editor.studio.android.engine3d.textures.TextureAssetManager
import com.heaven.editor.studio.android.engine3d.uv.UVImportExportAdapter
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs2d.RasterHdrPsdCodec
import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Facade routing every 3D format to its real parser/exporter and bridging UniversalScene3D
 * seamlessly to/from HEAVEN STUDIO ProjectDocument (meshes, UVs, hierarchy, materials, morphs, animations).
 */
object Universal3DEngine {

    private const val MAX_VERTS_SHORT = 24_000
    private const val MAX_TRIS = 32_000

    fun importScene3D(
        format: FileFormatId,
        bytes: ByteArray,
        fileName: String,
        options: ImportOptions = ImportOptions()
    ): UniversalScene3D {
        return when (format) {
            FileFormatId.GLB -> GltfGlbCodec.importGlb(bytes, fileName, isVrm = false)
            FileFormatId.VRM -> if (bytes.size >= 4 && bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() && bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()) {
                GltfGlbCodec.importGlb(bytes, fileName, isVrm = true)
            } else {
                GltfGlbCodec.importGltf(bytes, fileName, options.siblingFiles)
            }
            FileFormatId.GLTF -> GltfGlbCodec.importGltf(bytes, fileName, options.siblingFiles)
            FileFormatId.BVH -> BvhCodec.importBvh(bytes, fileName)
            FileFormatId.OBJ -> ObjMtlCodec.importObj(bytes, fileName, options.siblingFiles)
            FileFormatId.STL -> StlPlyCodec.importStl(bytes, fileName)
            FileFormatId.PLY -> StlPlyCodec.importPly(bytes, fileName)
            FileFormatId.DAE -> ColladaX3dAmf3mfCodec.importDae(bytes, fileName, options.siblingFiles)
            FileFormatId.X3D -> ColladaX3dAmf3mfCodec.importX3d(bytes, fileName)
            FileFormatId.AMF -> ColladaX3dAmf3mfCodec.importAmf(bytes, fileName)
            FileFormatId.FMT_3MF -> ColladaX3dAmf3mfCodec.import3mf(bytes, fileName)
            FileFormatId.FMT_3DS -> Fbx3dsCodec.import3ds(bytes, fileName, options.siblingFiles)
            FileFormatId.FBX -> Fbx3dsCodec.importFbx(bytes, fileName, options.siblingFiles)
            FileFormatId.USD, FileFormatId.USDA -> UsdAndCadInspector.importUsda(bytes, fileName, options.siblingFiles)
            FileFormatId.USDC -> UsdAndCadInspector.inspectUsdc(bytes, fileName)
            FileFormatId.USDZ -> UsdAndCadInspector.importUsdz(bytes, fileName)
            FileFormatId.STEP -> UsdAndCadInspector.inspectStep(bytes, fileName)
            FileFormatId.IGES -> UsdAndCadInspector.inspectIges(bytes, fileName)
            FileFormatId.BLEND -> UsdAndCadInspector.inspectBlend(bytes, fileName)
            else -> throw IllegalArgumentException("Format '${format.label}' is not a 3D model format.")
        }.also { scene ->
            if (scene.meshes.isEmpty() && scene.skins.isEmpty() && scene.animations.isEmpty()) {
                throw IllegalArgumentException("No valid 3D mesh, skeleton, or animation data was found in '$fileName'.")
            }
        }
    }

    fun exportScene3D(
        scene: UniversalScene3D,
        format: FileFormatId,
        baseName: String,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        if (!format.canExport || format.category != IoAssetCategory.MODEL_3D) {
            throw IllegalArgumentException("Export to ${format.label} is not supported (${format.capabilitySummary}).")
        }
        val effectiveScene = applyExportFiltersAndAxis(scene, options)
        val rawOut = when (format) {
            FileFormatId.GLB -> GltfGlbCodec.exportGltfOrGlb(effectiveScene, baseName, FileFormatId.GLB, options)
            FileFormatId.GLTF -> GltfGlbCodec.exportGltfOrGlb(effectiveScene, baseName, FileFormatId.GLTF, options)
            FileFormatId.VRM -> GltfGlbCodec.exportGltfOrGlb(effectiveScene, baseName, FileFormatId.VRM, options)
            FileFormatId.BVH -> BvhCodec.exportBvh(effectiveScene, baseName, options)
            FileFormatId.OBJ -> ObjMtlCodec.exportObj(effectiveScene, baseName, options)
            FileFormatId.STL -> StlPlyCodec.exportStl(effectiveScene, baseName, options)
            FileFormatId.PLY -> StlPlyCodec.exportPly(effectiveScene, baseName, options)
            FileFormatId.DAE -> ColladaX3dAmf3mfCodec.exportDae(effectiveScene, baseName, options)
            FileFormatId.X3D -> ColladaX3dAmf3mfCodec.exportX3d(effectiveScene, baseName, options)
            FileFormatId.AMF -> ColladaX3dAmf3mfCodec.exportAmf(effectiveScene, baseName, options)
            FileFormatId.FMT_3MF -> ColladaX3dAmf3mfCodec.export3mf(effectiveScene, baseName, options)
            FileFormatId.FMT_3DS -> Fbx3dsCodec.export3ds(effectiveScene, baseName, options)
            FileFormatId.FBX -> Fbx3dsCodec.exportFbx(effectiveScene, baseName, options)
            FileFormatId.USD, FileFormatId.USDA -> UsdAndCadInspector.exportUsda(effectiveScene, baseName, options)
            FileFormatId.USDZ -> UsdAndCadInspector.exportUsdz(effectiveScene, baseName, options)
            else -> throw IllegalArgumentException("Export to ${format.label} is unsupported.")
        }
        val hasRig = effectiveScene.skins.isNotEmpty() || effectiveScene.meshes.any { it.jointWeights != null }
        val hasConstraints = effectiveScene.skins.any { it.constraintsSummary.isNotEmpty() }
        val compat = inspectRigExportCompatibility(hasRig, effectiveScene.meshes.any { it.jointWeights != null }, hasConstraints, format)
        val hasAnyUv = effectiveScene.meshes.any { it.uvs != null || it.extraUvChannels.isNotEmpty() }
        val uvCompat = UVImportExportAdapter.inspectUvExportCompatibility(format, effectiveScene)
        val matCompat = inspectMaterialExportCompatibility(format, effectiveScene)
        val animCompat = inspectAnimationExportCompatibility(format, effectiveScene)
        return rawOut.copy(
            warnings = (rawOut.warnings +
                (if (hasRig) compat.warnings else emptyList()) +
                (if (hasAnyUv && (!uvCompat.supportsUvs || uvCompat.warnings.isNotEmpty())) uvCompat.warnings else emptyList()) +
                matCompat.warnings +
                animCompat.warnings
                ).distinct(),
            rigCompatibilityReport = compat,
            uvCompatibilityReport = uvCompat,
            materialCompatibilityReport = matCompat,
            animationCompatibilityReport = animCompat
        )
    }

    fun inspectAnimationExportCompatibility(
        format: FileFormatId,
        scene: Workspace3DDocument
    ): AnimationExportCompatibilityReport {
        val clipCount = scene.animationClips.size.coerceAtLeast(if (scene.keyframes.isNotEmpty()) 1 else 0)
        val trackCount = scene.animationClips.sumOf { it.tracks.size } + (if (scene.keyframes.isNotEmpty()) 1 else 0)
        val hasMorphs = scene.objects.any { it.shapeKeys.isNotEmpty() }
        val hasSkelAnim = scene.animationClips.any { c -> c.tracks.any { it.targetKind == AnimationTargetKind.BONE } } ||
            scene.objects.any { it.kind == ObjectKind3D.ARMATURE }
        return buildAnimCompatReport(format, clipCount, trackCount, hasSkelAnim, hasMorphs)
    }

    fun inspectAnimationExportCompatibility(
        format: FileFormatId,
        scene: UniversalScene3D
    ): AnimationExportCompatibilityReport {
        val clipCount = scene.animations.size
        val trackCount = scene.animations.sumOf { it.tracks.size }
        val hasMorphs = scene.meshes.any { it.morphTargets.isNotEmpty() } ||
            scene.animations.any { a -> a.tracks.any { it.property == "weights" } }
        val hasSkelAnim = scene.skins.isNotEmpty() && scene.animations.isNotEmpty()
        return buildAnimCompatReport(format, clipCount, trackCount, hasSkelAnim, hasMorphs)
    }

    private fun buildAnimCompatReport(
        format: FileFormatId,
        clipCount: Int,
        trackCount: Int,
        hasSkelAnim: Boolean,
        hasMorphs: Boolean
    ): AnimationExportCompatibilityReport {
        val hasAnim = clipCount > 0 || trackCount > 0
        return when (format) {
            FileFormatId.HSTUDIO -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = true,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = true,
                supportsCustomInterpolation = true,
                clipCountExported = clipCount,
                trackCountExported = trackCount,
                preservedFeatures = listOf("All clips, stacked layers, bone masks, Bezier handles, IK/FK blend, shape key weights, drivers, visemes & state machine"),
                lostOrSampledFeatures = emptyList(),
                warnings = emptyList()
            )
            FileFormatId.GLB, FileFormatId.GLTF, FileFormatId.VRM -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = true,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = true,
                supportsCustomInterpolation = true,
                clipCountExported = clipCount,
                trackCountExported = trackCount,
                preservedFeatures = listOf("Multi-clip samplers, object & skeleton TRS quaternions, morph targets + weights, STEP/LINEAR/CUBICSPLINE interpolation"),
                lostOrSampledFeatures = if (hasAnim) listOf("Animation layers/IK constraints/mechanical drivers should be baked before export if runtime evaluation is required") else emptyList(),
                warnings = emptyList()
            )
            FileFormatId.FBX -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = true,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = false,
                supportsCustomInterpolation = true,
                clipCountExported = clipCount,
                trackCountExported = trackCount,
                preservedFeatures = listOf("ASCII FBX AnimationStack, AnimationLayer, AnimationCurve keyframes, and KeyAttrFlags interpolation (STEP/LINEAR/CUBIC) for objects and LimbNode bones"),
                lostOrSampledFeatures = buildList {
                    if (hasMorphs) add("Morph target shapes/weights are omitted in ASCII FBX 7.4 (use GLB/GLTF/VRM)")
                },
                warnings = if (hasMorphs) listOf("ASCII FBX does not export morph target curves; use GLB/GLTF to keep facial blendshapes.") else emptyList()
            )
            FileFormatId.DAE -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = true,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = false,
                supportsCustomInterpolation = true,
                clipCountExported = clipCount.coerceAtMost(1),
                trackCountExported = trackCount,
                preservedFeatures = listOf("COLLADA <library_animations> transform/rotation/scale/joint channels with LINEAR/STEP/BEZIER interpolation"),
                lostOrSampledFeatures = buildList {
                    if (clipCount > 1) add("Multiple clips merge into the active COLLADA timeline")
                    if (hasMorphs) add("Morph target blendshapes are omitted in COLLADA export")
                },
                warnings = if (hasMorphs) listOf("COLLADA DAE preserves node and joint animations; morph blendshapes require GLB/GLTF.") else emptyList()
            )
            FileFormatId.USD, FileFormatId.USDA, FileFormatId.USDZ -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = true,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = false,
                supportsCustomInterpolation = false,
                clipCountExported = clipCount.coerceAtMost(1),
                trackCountExported = trackCount,
                preservedFeatures = listOf("USD timeSamples on Xform transforms and UsdSkel SkelAnimation joint channels"),
                lostOrSampledFeatures = buildList {
                    if (hasMorphs) add("Morph target blendshapes are not exported as UsdSkel BlendShapes")
                },
                warnings = if (hasMorphs) listOf("${format.label} exports node/skeleton timeSamples; morph blendshapes require GLB/GLTF.") else emptyList()
            )
            FileFormatId.BVH -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = false,
                supportsSkeletonAnimation = true,
                supportsMorphTargetAnimation = false,
                supportsCustomInterpolation = false,
                clipCountExported = clipCount.coerceAtMost(1),
                trackCountExported = trackCount,
                preservedFeatures = listOf("BVH HIERARCHY joint offsets + per-frame MOTION Euler rotation/root translation channels"),
                lostOrSampledFeatures = listOf("Static meshes, materials, morph targets, and multi-clip stacks (exports active clip only)"),
                warnings = if (!hasSkelAnim && hasAnim) listOf("BVH exports skeleton motion only; non-rigged mesh transforms require GLB/FBX.") else emptyList()
            )
            else -> AnimationExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsClips = false,
                supportsSkeletonAnimation = false,
                supportsMorphTargetAnimation = false,
                supportsCustomInterpolation = false,
                clipCountExported = 0,
                trackCountExported = 0,
                preservedFeatures = listOf("Static evaluated frame pose mesh geometry"),
                lostOrSampledFeatures = if (hasAnim) listOf("Animation clips, skeleton curves, and morph keyframes are NOT supported by ${format.label}") else emptyList(),
                warnings = if (hasAnim) listOf("${format.label} is a static format and does not store animation timelines. Export GLB, GLTF, VRM, FBX, DAE, USDA, USDZ, or BVH to preserve animation.") else emptyList()
            )
        }
    }

    fun inspectMaterialExportCompatibility(
        format: FileFormatId,
        scene: Workspace3DDocument?
    ): MaterialExportCompatibilityReport {
        val hasPbr = scene?.materials?.isNotEmpty() == true
        val hasTex = scene?.textures?.isNotEmpty() == true
        val hasExt = scene?.materials?.any { it.clearcoat > 0f || it.transmission > 0f || it.sheen > 0f } == true
        val hasPerFace = scene?.objects?.any { it.faceMaterialIndices != null && it.allAssignedMaterialIds().size > 1 } == true
        return buildMaterialCompatibilityReport(format, hasPbr, hasTex, hasExt, hasPerFace)
    }

    fun inspectMaterialExportCompatibility(
        format: FileFormatId,
        scene: UniversalScene3D
    ): MaterialExportCompatibilityReport {
        val hasPbr = scene.materials.isNotEmpty()
        val hasTex = scene.textures.isNotEmpty()
        val hasExt = scene.materials.any { it.clearcoat > 0f || it.transmission > 0f || it.sheen > 0f }
        val hasPerFace = scene.meshes.groupBy { it.name.substringBeforeLast("_mat_") }.values.any { it.size > 1 }
        return buildMaterialCompatibilityReport(format, hasPbr, hasTex, hasExt, hasPerFace)
    }

    private fun buildMaterialCompatibilityReport(
        format: FileFormatId,
        hasPbr: Boolean,
        hasTex: Boolean,
        hasExt: Boolean,
        hasPerFace: Boolean
    ): MaterialExportCompatibilityReport {
        return when (format) {
            FileFormatId.HSTUDIO -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = true,
                supportsEmbeddedTextures = true,
                supportsCompanionTextures = false,
                supportsClearcoatTransmission = true,
                supportsPerFaceMaterials = true,
                summary = "Native .hstudio preserves all PBR properties, shader node graphs, layered textures, and per-face materials losslessly."
            )
            FileFormatId.GLB, FileFormatId.VRM -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = true,
                supportsEmbeddedTextures = true,
                supportsCompanionTextures = false,
                supportsClearcoatTransmission = true,
                supportsPerFaceMaterials = true,
                summary = "${format.label} embeds Metallic-Roughness PBR maps, ORM textures, KHR clearcoat/transmission/IOR/sheen, and per-face materials."
            )
            FileFormatId.GLTF -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = true,
                supportsEmbeddedTextures = false,
                supportsCompanionTextures = true,
                supportsClearcoatTransmission = true,
                supportsPerFaceMaterials = true,
                warnings = if (hasTex) listOf("GLTF writes textures as companion PNG files packaged alongside .gltf and .bin.") else emptyList(),
                summary = "glTF 2.0 preserves PBR properties, ORM textures, KHR extensions, and companion PNG maps."
            )
            FileFormatId.OBJ -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = true,
                supportsEmbeddedTextures = false,
                supportsCompanionTextures = true,
                supportsClearcoatTransmission = false,
                supportsPerFaceMaterials = true,
                warnings = if (hasExt) listOf("OBJ/MTL exports PBR extensions as approximate Pr/Pm/Ni/Pc/Ps directives; procedural node graphs are baked to PNG maps.") else emptyList(),
                summary = "OBJ + MTL preserves multi-material groups and companion PBR texture files."
            )
            FileFormatId.DAE, FileFormatId.USDA, FileFormatId.USDZ, FileFormatId.USD, FileFormatId.FBX -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = true,
                supportsEmbeddedTextures = format == FileFormatId.USDZ,
                supportsCompanionTextures = format != FileFormatId.USDZ,
                supportsClearcoatTransmission = format in setOf(FileFormatId.USDA, FileFormatId.USDZ, FileFormatId.USD),
                supportsPerFaceMaterials = true,
                warnings = if (hasTex && format != FileFormatId.USDZ) listOf("${format.label} writes referenced textures as companion PNG files packaged alongside the scene.") else emptyList(),
                summary = "${format.label} preserves material definitions, surface parameters, and texture bindings."
            )
            FileFormatId.FMT_3DS -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = false,
                supportsEmbeddedTextures = false,
                supportsCompanionTextures = true,
                supportsClearcoatTransmission = false,
                supportsPerFaceMaterials = false,
                warnings = if (hasTex) listOf("3DS exports legacy diffuse/specular materials with DOS-short companion map filenames (one primary material per mesh chunk).") else emptyList(),
                summary = "3DS exports diffuse/specular material chunks, face material assignments, and companion texture files."
            )
            else -> MaterialExportCompatibilityReport(
                formatId = format.id,
                supportsPbrMetallicRoughness = false,
                supportsEmbeddedTextures = false,
                supportsCompanionTextures = false,
                supportsClearcoatTransmission = false,
                supportsPerFaceMaterials = false,
                warnings = if (hasPbr || hasTex || hasPerFace) listOf("${format.label} is geometry-only and does not store PBR materials or textures; export GLB, GLTF, FBX, DAE, USDA, USDZ, or OBJ to keep materials.") else emptyList(),
                summary = "${format.label} exports mesh geometry without PBR material or texture maps."
            )
        }
    }

    fun inspectRigExportCompatibility(
        format: FileFormatId,
        scene: Workspace3DDocument
    ): RigExportCompatibilityReport {
        val armatures = scene.objects.filter { it.kind == ObjectKind3D.ARMATURE && it.armatureData != null }
        val hasSkeleton = armatures.any { it.armatureData?.bones?.isNotEmpty() == true }
        val hasSkinWeights = scene.objects.any { it.rigBinding?.isBound == true }
        val hasConstraintsOrIk = armatures.any { arm ->
            arm.armatureData?.bones?.any { b -> b.useIk || b.constraints.isNotEmpty() } == true
        }
        return inspectRigExportCompatibility(
            hasSkeleton = hasSkeleton,
            hasSkinWeights = hasSkinWeights,
            hasConstraintsOrIk = hasConstraintsOrIk,
            format = format
        )
    }

    fun inspectRigExportCompatibility(
        hasSkeleton: Boolean,
        hasSkinWeights: Boolean,
        hasConstraintsOrIk: Boolean,
        format: FileFormatId
    ): RigExportCompatibilityReport {
        return when (format) {
            FileFormatId.HSTUDIO -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = true,
                supportsSkinWeights = true,
                supportsConstraintsNative = true,
                preservedFeatures = listOf("Full bone hierarchy, head/tail/roll, IK/FK, 9 constraint types, custom control shapes, and LBS/DQS/Rigid weights"),
                lostOrBakedFeatures = emptyList(),
                warnings = emptyList(),
                recommendedAlternatives = emptyList()
            )
            FileFormatId.GLB, FileFormatId.GLTF, FileFormatId.VRM -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = true,
                supportsSkinWeights = true,
                supportsConstraintsNative = false,
                preservedFeatures = buildList {
                    add("Bone hierarchy, names, transforms, inverseBindMatrices, JOINTS_0 & WEIGHTS_0")
                    if (format == FileFormatId.VRM) add("VRM humanoid bone table")
                },
                lostOrBakedFeatures = if (hasConstraintsOrIk) listOf("Procedural IK/Constraints are baked/excluded by standard glTF 2.0 spec (bone hierarchy & skinning preserved)") else emptyList(),
                warnings = if (hasSkeleton && hasConstraintsOrIk) listOf("${format.label} exports skeleton hierarchy and skin weights cleanly; runtime IK/constraints remain native to .hstudio.") else emptyList(),
                recommendedAlternatives = emptyList()
            )
            FileFormatId.FBX -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = true,
                supportsSkinWeights = true,
                supportsConstraintsNative = false,
                preservedFeatures = listOf("LimbNode bone hierarchy, bone names, Skin & Cluster per-vertex weights"),
                lostOrBakedFeatures = if (hasConstraintsOrIk) listOf("Procedural IK/Constraints are not written as native Maya/Blender FBX constraints") else emptyList(),
                warnings = if (hasSkeleton && hasConstraintsOrIk) listOf("ASCII FBX preserves LimbNode skeleton & Cluster weights; IK/constraints remain stored in .hstudio.") else emptyList(),
                recommendedAlternatives = listOf("GLB", "HSTUDIO")
            )
            FileFormatId.DAE -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = true,
                supportsSkinWeights = true,
                supportsConstraintsNative = false,
                preservedFeatures = listOf("COLLADA <node type=\"JOINT\"> hierarchy, INV_BIND_MATRIX, and <vertex_weights>"),
                lostOrBakedFeatures = if (hasConstraintsOrIk) listOf("IK & runtime bone constraints are omitted by Collada 1.4.1 schema") else emptyList(),
                warnings = if (hasSkeleton && hasConstraintsOrIk) listOf("Collada DAE preserves joint hierarchy & skin weights; IK solvers remain in .hstudio.") else emptyList(),
                recommendedAlternatives = listOf("GLB", "FBX")
            )
            FileFormatId.USDA, FileFormatId.USDZ, FileFormatId.USD -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = true,
                supportsSkinWeights = true,
                supportsConstraintsNative = false,
                preservedFeatures = listOf("UsdSkel SkelRoot, Skeleton joints & bindTransforms, primvars:skel:jointIndices/jointWeights"),
                lostOrBakedFeatures = if (hasConstraintsOrIk) listOf("Dynamic IK/pole targets are excluded by UsdSkel static bind schema") else emptyList(),
                warnings = if (hasSkeleton && hasConstraintsOrIk) listOf("UsdSkel exports skeleton joints & skin weights; runtime IK constraints remain in .hstudio.") else emptyList(),
                recommendedAlternatives = listOf("GLB", "FBX")
            )
            else -> RigExportCompatibilityReport(
                formatId = format.id,
                formatLabel = format.label,
                supportsSkeleton = false,
                supportsSkinWeights = false,
                supportsConstraintsNative = false,
                preservedFeatures = listOf("Deformed mesh geometry, normals" + if (format == FileFormatId.OBJ || format == FileFormatId.PLY) ", UVs" else ""),
                lostOrBakedFeatures = listOf("Skeleton hierarchy, bone transforms, skin weights, and IK constraints are NOT supported by ${format.label} (exported as posed/static mesh)"),
                warnings = if (hasSkeleton || hasSkinWeights) listOf("${format.label} does not support skeletons or skin weights — pose was baked to static mesh. Export to GLB, GLTF, FBX, DAE, or USDZ to keep rig data.") else emptyList(),
                recommendedAlternatives = listOf("GLB", "GLTF", "FBX", "DAE", "USDZ")
            )
        }
    }

    fun toProjectDocument(
        scene: UniversalScene3D,
        projectName: String,
        replaceExistingId: String? = null,
        autoNormalize: Boolean = true
    ): ProjectDocument {
        val now = System.currentTimeMillis()
        // Decode imported PBR textures into editable TextureAsset objects
        val importedTextures = ArrayList<TextureAsset>()
        val texIdMap = HashMap<String, String>()
        val channelHintByRawTexId = HashMap<String, TextureMapChannel>()
        scene.materials.forEach { m ->
            m.baseColorTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.BASE_COLOR }
            m.normalTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.NORMAL }
            m.aoTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.AMBIENT_OCCLUSION }
            m.emissiveTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.EMISSIVE }
            m.opacityTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.OPACITY }
            m.roughnessTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.ROUGHNESS }
            m.metallicTextureId?.let { channelHintByRawTexId[it] = TextureMapChannel.METALLIC }
            m.metallicRoughnessTextureId?.let { channelHintByRawTexId.putIfAbsent(it, TextureMapChannel.ROUGHNESS) }
        }
        scene.textures.forEachIndexed { tIdx, ut ->
            val raw = ut.encodedBytes ?: return@forEachIndexed
            val hint = channelHintByRawTexId[ut.id] ?: TextureMapChannel.BASE_COLOR
            val decoded = decodeUniversalTextureBytes(ut, raw)
            if (decoded != null) {
                val (w, h, argb) = decoded
                val newId = "tex_imp_${tIdx}_${UUID.randomUUID().toString().take(6)}"
                texIdMap[ut.id] = newId
                importedTextures += TextureAssetManager.createFromArgb(
                    name = ut.name.ifBlank { "Imported_Texture_${tIdx + 1}" },
                    width = w,
                    height = h,
                    argb = argb,
                    channelHint = hint,
                    purpose = TextureAssetPurpose.IMPORTED,
                    idOverride = newId
                )
            }
        }

        val materials = if (scene.materials.isEmpty()) {
            listOf(MaterialSlot3D("mat_imp_0", "Imported Surface", baseColorArgb = 0xFFC2C8D0L))
        } else {
            scene.materials.mapIndexed { idx, m -> TextureAndMaterialSystem.toMaterialSlot3D(m, idx, texIdMap) }
        }

        // Shared bounding box normalization so multi-mesh hierarchy stays aligned in studio viewport
        val (centerX, centerY, centerZ, normScale, maxRadius) = computeSceneNormalization(scene.meshes, autoNormalize)
        val meshIndexToObject = HashMap<Int, SceneObject3D>()
        val objects = ArrayList<SceneObject3D>()

        val skinJointNodeIds = scene.skins.flatMap { it.jointNodeIds }.toSet()
        val nodeById = scene.nodes.associateBy { it.id }

        // Build Armature Object(s) if scene contains skins
        val armatureIdBySkinIdx = HashMap<Int, String>()
        val armatureBonesBySkinIdx = HashMap<Int, List<Bone3D>>()
        val armatureObjects = ArrayList<SceneObject3D>()
        scene.skins.forEachIndexed { sIdx, sk ->
            if (sk.jointNames.isNotEmpty()) {
                val armId = "arm_imp_$sIdx"
                armatureIdBySkinIdx[sIdx] = armId
                val builtBones = reconstructBonesFromSkin(sk, nodeById, centerX, centerY, centerZ, normScale)
                armatureBonesBySkinIdx[sIdx] = builtBones
                armatureObjects += SceneObject3D(
                    id = armId,
                    name = sk.name.ifBlank { "Imported_Armature_${sIdx + 1}" },
                    kind = ObjectKind3D.ARMATURE,
                    armatureData = ArmatureData(
                        profile = inferProfileFromJointNames(sk.jointNames),
                        bones = builtBones,
                        activeBoneId = builtBones.firstOrNull()?.id,
                        selectedBoneIds = setOfNotNull(builtBones.firstOrNull()?.id),
                        targetMeshIds = emptyList()
                    )
                )
            }
        }

        fun buildImportedBinding(um: UniversalMesh, custom: CustomMeshData, skinIdx: Int?): MeshRigBinding? {
            val sIdx = skinIdx ?: if (scene.skins.isNotEmpty() && um.jointIndices != null && um.jointWeights != null) 0 else null
            val armId = sIdx?.let { armatureIdBySkinIdx[it] } ?: return null
            val bones = armatureBonesBySkinIdx[sIdx].orEmpty()
            if (bones.isEmpty()) return null
            val ji = um.jointIndices
            val jw = um.jointWeights
            val vCount = minOf(um.vertexCount, custom.vertices.size / 3)
            val groupMaps = bones.associate { it.id to LinkedHashMap<Int, Float>() }
            if (ji != null && jw != null) {
                for (v in 0 until vCount) {
                    for (slot in 0 until 4) {
                        val bIdx = ji.getOrElse(v * 4 + slot) { -1 }
                        val w = jw.getOrElse(v * 4 + slot) { 0f }
                        if (w > 1e-4f && bIdx in bones.indices) {
                            groupMaps[bones[bIdx].id]?.put(v, w)
                        }
                    }
                }
            }
            val groups = bones.mapNotNull { b ->
                val map = groupMaps[b.id]
                if (map == null || map.isEmpty()) null else VertexGroup3D(b.id, b.name, weights = map)
            }
            return MeshRigBinding(
                armatureObjectId = armId,
                workflowMode = RigWorkflowMode.AUTOMATIC,
                skinningMethod = SkinningMethod.LINEAR_BLEND,
                isBound = true,
                vertexGroups = groups,
                restVertices = custom.vertices.copyOf(),
                restNormals = custom.normals.copyOf()
            )
        }

        // Create scene objects preserving node hierarchy when available (excluding joint nodes already represented inside Armature)
        if (scene.nodes.isNotEmpty() && scene.nodes.any { it.meshIndices.isNotEmpty() }) {
            scene.nodes.forEachIndexed { _, node ->
                if (node.id in skinJointNodeIds && node.meshIndices.isEmpty()) return@forEachIndexed
                if (node.meshIndices.isEmpty()) {
                    objects += SceneObject3D(
                        id = node.id,
                        name = node.name,
                        kind = ObjectKind3D.EMPTY,
                        parentId = node.parentId?.takeIf { it !in skinJointNodeIds },
                        transform = Transform3D(
                            node.translation[0] * normScale,
                            node.translation[1] * normScale,
                            node.translation[2] * normScale,
                            node.rotationEulerDeg[0], node.rotationEulerDeg[1], node.rotationEulerDeg[2],
                            node.scale[0], node.scale[1], node.scale[2]
                        )
                    )
                } else {
                    node.meshIndices.forEachIndexed { subIdx, meshIdx ->
                        val um = scene.meshes.getOrNull(meshIdx) ?: return@forEachIndexed
                        val custom = toCustomMeshData(um, scene.sourceFormat, centerX, centerY, centerZ, normScale)
                        val objId = if (subIdx == 0) node.id else "${node.id}_m$meshIdx"
                        val matId = materials.getOrNull(um.materialIndex)?.id ?: materials.first().id
                        val binding = buildImportedBinding(um, custom, node.skinIndex)
                        val importedUv = if (um.uvs != null || um.extraUvChannels.isNotEmpty()) {
                            UVImportExportAdapter.reconstructMeshUvDataFromImport(um, EditableMesh.fromCustomMeshData(custom))
                        } else null
                        val importedShapes = reconstructShapeKeys(um, custom, normScale)
                        val obj = SceneObject3D(
                            id = objId,
                            name = if (node.meshIndices.size > 1) um.name else node.name,
                            kind = ObjectKind3D.MESH,
                            parentId = node.parentId?.takeIf { it !in skinJointNodeIds },
                            materialId = matId,
                            transform = Transform3D(
                                node.translation[0] * normScale,
                                node.translation[1] * normScale,
                                node.translation[2] * normScale,
                                node.rotationEulerDeg[0], node.rotationEulerDeg[1], node.rotationEulerDeg[2],
                                node.scale[0], node.scale[1], node.scale[2]
                            ),
                            customMesh = custom,
                            rigBinding = binding,
                            uvData = importedUv,
                            shapeKeys = importedShapes
                        )
                        objects += obj
                        meshIndexToObject[meshIdx] = obj
                    }
                }
            }
        } else {
            scene.meshes.forEachIndexed { idx, um ->
                val custom = toCustomMeshData(um, scene.sourceFormat, centerX, centerY, centerZ, normScale)
                val matId = materials.getOrNull(um.materialIndex)?.id ?: materials.first().id
                val binding = buildImportedBinding(um, custom, null)
                val importedUv = if (um.uvs != null || um.extraUvChannels.isNotEmpty()) {
                    UVImportExportAdapter.reconstructMeshUvDataFromImport(um, EditableMesh.fromCustomMeshData(custom))
                } else null
                val importedShapes = reconstructShapeKeys(um, custom, normScale)
                val obj = SceneObject3D(
                    id = "obj_imp_$idx",
                    name = um.name.ifBlank { "Mesh_${idx + 1}" },
                    kind = ObjectKind3D.MESH,
                    materialId = matId,
                    customMesh = custom,
                    rigBinding = binding,
                    uvData = importedUv,
                    shapeKeys = importedShapes
                )
                objects += obj
                meshIndexToObject[idx] = obj
            }
        }
        armatureObjects.forEach { arm ->
            val targetIds = objects.filter { it.rigBinding?.armatureObjectId == arm.id }.map { it.id }
            objects += arm.copy(armatureData = arm.armatureData?.copy(targetMeshIds = targetIds))
        }

        // Map imported node IDs to either bone targets (armatureId, boneId) or scene object IDs
        val jointNodeToArmBone = HashMap<String, Pair<String, String>>()
        scene.skins.forEachIndexed { sIdx, sk ->
            val armId = armatureIdBySkinIdx[sIdx] ?: return@forEachIndexed
            sk.jointNodeIds.forEachIndexed { ji, jNodeId ->
                jointNodeToArmBone[jNodeId] = armId to "imp_bone_$ji"
            }
        }
        val meshNodeToObjId = HashMap<String, String>()
        scene.nodes.forEach { n ->
            n.meshIndices.firstOrNull()?.let { mIdx ->
                meshIndexToObject[mIdx]?.id?.let { meshNodeToObjId[n.id] = it }
            }
        }
        val objById = objects.associateBy { it.id }
        val boneNameByPair = armatureObjects.associate { arm ->
            arm.id to arm.armatureData!!.bones.associate { it.id to it.name }
        }

        // Reconstruct BOTH legacy keyframes AND rich Phase 6 AnimationClipData objects
        val keyframes = ArrayList<Keyframe3D>()
        val richClips = ArrayList<AnimationClipData>()
        val clips = if (scene.animations.isNotEmpty()) {
            scene.animations.mapIndexed { clipIdx, clip ->
                val importFps = 24
                val fpsF = importFps.toFloat()
                val endF = (clip.durationSec * fpsF).roundToInt().coerceAtLeast(24)
                val animTracks = ArrayList<AnimationTrack>()

                // Group imported tracks by target node
                val byNode = clip.tracks.groupBy { it.targetNodeId }
                byNode.forEach { (nodeId, rawTracks) ->
                    val boneMapping = jointNodeToArmBone[nodeId]
                    val targetObjId = boneMapping?.first ?: (meshNodeToObjId[nodeId] ?: nodeId)
                    val targetBoneId = boneMapping?.second
                    val isBone = boneMapping != null
                    val targetKind = when {
                        isBone -> AnimationTargetKind.BONE
                        rawTracks.all { it.property == "weights" } -> AnimationTargetKind.SHAPE_KEY
                        else -> AnimationTargetKind.OBJECT
                    }

                    val channels = ArrayList<AnimationChannel>()
                    val quatKeys = ArrayList<QuaternionKeyframe>()
                    var usesQuat = false

                    rawTracks.forEach { rt ->
                        val interp = when (rt.interpolation.uppercase()) {
                            "STEP", "STEPPED" -> KeyframeInterpolationType.STEPPED
                            "CUBICSPLINE" -> KeyframeInterpolationType.BEZIER
                            else -> KeyframeInterpolationType.LINEAR
                        }
                        when (rt.property.lowercase()) {
                            "translation" -> if (rt.componentsPerSample >= 3) {
                                val lx = ArrayList<AnimationKeyframe>()
                                val ly = ArrayList<AnimationKeyframe>()
                                val lz = ArrayList<AnimationKeyframe>()
                                for (k in rt.timesSec.indices) {
                                    val f = 1f + rt.timesSec[k] * fpsF
                                    val vx = rt.values.getOrElse(k * 3) { 0f } * normScale
                                    val vy = rt.values.getOrElse(k * 3 + 1) { 0f } * normScale
                                    val vz = rt.values.getOrElse(k * 3 + 2) { 0f } * normScale
                                    lx += AnimationKeyframe("k_${clipIdx}_${channels.size}_$k", f, vx, interp)
                                    ly += AnimationKeyframe("k_${clipIdx}_${channels.size + 1}_$k", f, vy, interp)
                                    lz += AnimationKeyframe("k_${clipIdx}_${channels.size + 2}_$k", f, vz, interp)
                                    if (!isBone) {
                                        keyframes += Keyframe3D(
                                            id = "kf_${clipIdx}_${keyframes.size}",
                                            objectId = targetObjId,
                                            frame = f.roundToInt().coerceAtLeast(1),
                                            locX = vx.toDouble(), locY = vy.toDouble(), locZ = vz.toDouble(),
                                            rotX = 0f, rotY = 0f, rotZ = 0f,
                                            scaleX = 1.0, scaleY = 1.0, scaleZ = 1.0
                                        )
                                    }
                                }
                                channels += AnimationChannel("ch_${clipIdx}_lx_$nodeId", AnimationProperty.LOC_X, keyframes = InterpolationEngine.recomputeAutoHandles(lx))
                                channels += AnimationChannel("ch_${clipIdx}_ly_$nodeId", AnimationProperty.LOC_Y, keyframes = InterpolationEngine.recomputeAutoHandles(ly))
                                channels += AnimationChannel("ch_${clipIdx}_lz_$nodeId", AnimationProperty.LOC_Z, keyframes = InterpolationEngine.recomputeAutoHandles(lz))
                            }
                            "rotation" -> if (rt.componentsPerSample >= 4) {
                                usesQuat = true
                                val rx = ArrayList<AnimationKeyframe>()
                                val ry = ArrayList<AnimationKeyframe>()
                                val rz = ArrayList<AnimationKeyframe>()
                                for (k in rt.timesSec.indices) {
                                    val f = 1f + rt.timesSec[k] * fpsF
                                    val qx = rt.values.getOrElse(k * 4) { 0f }
                                    val qy = rt.values.getOrElse(k * 4 + 1) { 0f }
                                    val qz = rt.values.getOrElse(k * 4 + 2) { 0f }
                                    val qw = rt.values.getOrElse(k * 4 + 3) { 1f }
                                    quatKeys += QuaternionKeyframe("qk_${clipIdx}_${nodeId}_$k", f, qx, qy, qz, qw, interp)
                                    val (ex, ey, ez) = InterpolationEngine.quatToEulerDeg(Quat4(qx, qy, qz, qw))
                                    rx += AnimationKeyframe("krx_${clipIdx}_${nodeId}_$k", f, ex, interp)
                                    ry += AnimationKeyframe("kry_${clipIdx}_${nodeId}_$k", f, ey, interp)
                                    rz += AnimationKeyframe("krz_${clipIdx}_${nodeId}_$k", f, ez, interp)
                                }
                                channels += AnimationChannel("ch_${clipIdx}_rx_$nodeId", AnimationProperty.ROT_X, keyframes = InterpolationEngine.recomputeAutoHandles(rx))
                                channels += AnimationChannel("ch_${clipIdx}_ry_$nodeId", AnimationProperty.ROT_Y, keyframes = InterpolationEngine.recomputeAutoHandles(ry))
                                channels += AnimationChannel("ch_${clipIdx}_rz_$nodeId", AnimationProperty.ROT_Z, keyframes = InterpolationEngine.recomputeAutoHandles(rz))
                            }
                            "rotation_euler" -> if (rt.componentsPerSample >= 3) {
                                val rx = ArrayList<AnimationKeyframe>()
                                val ry = ArrayList<AnimationKeyframe>()
                                val rz = ArrayList<AnimationKeyframe>()
                                for (k in rt.timesSec.indices) {
                                    val f = 1f + rt.timesSec[k] * fpsF
                                    rx += AnimationKeyframe("erx_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3) { 0f }, interp)
                                    ry += AnimationKeyframe("ery_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3 + 1) { 0f }, interp)
                                    rz += AnimationKeyframe("erz_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3 + 2) { 0f }, interp)
                                }
                                channels += AnimationChannel("ch_${clipIdx}_erx_$nodeId", AnimationProperty.ROT_X, keyframes = rx)
                                channels += AnimationChannel("ch_${clipIdx}_ery_$nodeId", AnimationProperty.ROT_Y, keyframes = ry)
                                channels += AnimationChannel("ch_${clipIdx}_erz_$nodeId", AnimationProperty.ROT_Z, keyframes = rz)
                            }
                            "scale" -> if (rt.componentsPerSample >= 3) {
                                val sx = ArrayList<AnimationKeyframe>()
                                val sy = ArrayList<AnimationKeyframe>()
                                val sz = ArrayList<AnimationKeyframe>()
                                for (k in rt.timesSec.indices) {
                                    val f = 1f + rt.timesSec[k] * fpsF
                                    sx += AnimationKeyframe("sx_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3) { 1f }, interp)
                                    sy += AnimationKeyframe("sy_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3 + 1) { 1f }, interp)
                                    sz += AnimationKeyframe("sz_${clipIdx}_${nodeId}_$k", f, rt.values.getOrElse(k * 3 + 2) { 1f }, interp)
                                }
                                channels += AnimationChannel("ch_${clipIdx}_sx_$nodeId", AnimationProperty.SCALE_X, keyframes = sx)
                                channels += AnimationChannel("ch_${clipIdx}_sy_$nodeId", AnimationProperty.SCALE_Y, keyframes = sy)
                                channels += AnimationChannel("ch_${clipIdx}_sz_$nodeId", AnimationProperty.SCALE_Z, keyframes = sz)
                            }
                            "weights" -> {
                                val targetShapeKeys = objById[targetObjId]?.shapeKeys.orEmpty()
                                val mCount = rt.componentsPerSample.coerceAtLeast(1)
                                for (mi in 0 until mCount) {
                                    val skId = targetShapeKeys.getOrNull(mi)?.id ?: "sk_imp_$mi"
                                    val wKeys = rt.timesSec.indices.map { k ->
                                        AnimationKeyframe(
                                            id = "mw_${clipIdx}_${nodeId}_${mi}_$k",
                                            frame = 1f + rt.timesSec[k] * fpsF,
                                            value = rt.values.getOrElse(k * mCount + mi) { 0f },
                                            interpolation = interp
                                        )
                                    }
                                    val skChannel = AnimationChannel(
                                        id = "ch_${clipIdx}_w_${nodeId}_$mi",
                                        property = AnimationProperty.SHAPE_KEY_WEIGHT,
                                        subTargetId = skId,
                                        keyframes = wKeys
                                    )
                                    animTracks += AnimationTrack(
                                        id = "trk_${clipIdx}_morph_${nodeId}_$mi",
                                        name = targetShapeKeys.getOrNull(mi)?.name ?: "Shape_$mi",
                                        targetKind = AnimationTargetKind.SHAPE_KEY,
                                        targetObjectId = targetObjId,
                                        channels = listOf(skChannel)
                                    )
                                }
                            }
                        }
                    }

                    if (channels.isNotEmpty() || quatKeys.isNotEmpty()) {
                        val trkName = if (isBone) {
                            boneNameByPair[targetObjId]?.get(targetBoneId) ?: targetBoneId ?: "Bone"
                        } else {
                            objById[targetObjId]?.name ?: targetObjId
                        }
                        animTracks += AnimationTrack(
                            id = "trk_${clipIdx}_$nodeId",
                            name = trkName,
                            targetKind = if (targetKind == AnimationTargetKind.SHAPE_KEY) AnimationTargetKind.OBJECT else targetKind,
                            targetObjectId = targetObjId,
                            targetBoneId = targetBoneId,
                            channels = channels,
                            quatRotationKeys = quatKeys,
                            useQuaternionRotation = usesQuat
                        )
                    }
                }

                richClips += AnimationClipData(
                    id = clip.id,
                    name = clip.name,
                    startFrame = 1,
                    endFrame = endF,
                    fps = importFps,
                    loopEnabled = true,
                    tracks = animTracks,
                    layers = listOf(AnimationLayer("layer_base", "Base Layer"))
                )
                AnimationClip3D(clip.id, clip.name, 1, endF)
            }
        } else {
            richClips += AnimationClipData("clip_1", "Action_01", 1, 120)
            listOf(AnimationClip3D("clip_1", "Action_01", 1, 120))
        }

        val hasAnim = scene.animations.isNotEmpty()
        val pType = if (hasAnim) ProjectType.ANIMATION_3D else ProjectType.MODELING_3D
        val fitDist = (maxRadius * 2.8).coerceIn(3.5, 42.0)

        return ProjectDocument(
            metadata = ProjectMetadata(
                id = replaceExistingId ?: UUID.randomUUID().toString(),
                name = projectName,
                type = pType,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now,
                summaryDims = "${scene.totalVertices}v / ${scene.totalTriangles}t",
                itemCount = objects.size
            ),
            config3D = Scene3DConfig(units = SceneUnits.METRIC, showGrid = true, showAxes = true),
            state3D = Workspace3DDocument(
                objects = objects,
                materials = materials,
                keyframes = keyframes,
                clips = clips,
                activeClipId = clips.first().id,
                endFrame = clips.first().endFrame,
                camera = Camera3DState(yawDeg = 38f, pitchDeg = 24f, distance = fitDist),
                textures = importedTextures,
                animationClips = richClips
            )
        )
    }

    private fun reconstructShapeKeys(
        um: UniversalMesh,
        custom: CustomMeshData,
        normScale: Float
    ): List<ShapeKeySpec> {
        if (um.morphTargets.isEmpty()) return emptyList()
        val maxVerts = custom.vertices.size / 3
        return um.morphTargets.mapIndexed { idx, mt ->
            val vIndices = ArrayList<Int>()
            val posDeltas = ArrayList<Float>()
            val normDeltas = ArrayList<Float>()
            val nArr = mt.normalDeltas
            val targetVertCount = minOf(maxVerts, mt.positionDeltas.size / 3)
            for (v in 0 until targetVertCount) {
                val dx = mt.positionDeltas[v * 3] * normScale
                val dy = mt.positionDeltas[v * 3 + 1] * normScale
                val dz = mt.positionDeltas[v * 3 + 2] * normScale
                if (abs(dx) > 1e-6f || abs(dy) > 1e-6f || abs(dz) > 1e-6f) {
                    vIndices += v
                    posDeltas += dx; posDeltas += dy; posDeltas += dz
                    if (nArr != null && v * 3 + 2 < nArr.size) {
                        normDeltas += nArr[v * 3]; normDeltas += nArr[v * 3 + 1]; normDeltas += nArr[v * 3 + 2]
                    }
                }
            }
            ShapeKeySpec(
                id = "sk_imp_${idx}_${java.util.UUID.randomUUID().toString().take(5)}",
                name = mt.name.ifBlank { "Key_${idx + 1}" },
                weight = um.morphWeights?.getOrElse(idx) { 0f } ?: 0f,
                vertexIndices = vIndices.toIntArray(),
                positionDeltas = posDeltas.toFloatArray(),
                normalDeltas = normDeltas.toFloatArray(),
                category = "Imported"
            )
        }
    }

    private fun decodeUniversalTextureBytes(ut: UniversalTexture, raw: ByteArray): Triple<Int, Int, IntArray>? {
        PngDecoderPure.decode(raw)?.let { return Triple(it.width, it.height, it.argbPixels) }
        val mime = ut.mimeType.lowercase()
        val name = ut.name.lowercase()
        return runCatching {
            when {
                mime.contains("bmp") || name.endsWith(".bmp") -> RasterHdrPsdCodec.decodeBmp(raw).let { Triple(it.width, it.height, it.argbPixels) }
                mime.contains("tiff") || name.endsWith(".tif") || name.endsWith(".tiff") -> RasterHdrPsdCodec.decodeTiff(raw).let { Triple(it.width, it.height, it.argbPixels) }
                name.endsWith(".hdr") -> RasterHdrPsdCodec.decodeHdr(raw).let { Triple(it.width, it.height, it.argbPixels) }
                name.endsWith(".exr") -> RasterHdrPsdCodec.decodeExr(raw).let { Triple(it.width, it.height, it.argbPixels) }
                else -> null
            }
        }.getOrNull()
    }

    fun fromProjectDocument(doc: ProjectDocument, options: ExportOptions3D = ExportOptions3D()): UniversalScene3D {
        val state = doc.state3D
        val targetIds = options.selectedObjectIdsOnly
        val texturesById = LinkedHashMap<String, TextureAsset>(state.textures.associateBy { it.id })
        val exportedTexturesMap = LinkedHashMap<String, UniversalTexture>()

        fun registerTextureForExport(asset: TextureAsset): String {
            if (!exportedTexturesMap.containsKey(asset.id) && options.includeTextures) {
                val pngBytes = PngEncoderPure.encodeArgbToPng(asset.width, asset.height, asset.flattenedArgb)
                exportedTexturesMap[asset.id] = UniversalTexture(
                    id = asset.id,
                    name = asset.name.ifBlank { asset.id },
                    mimeType = "image/png",
                    encodedBytes = pngBytes,
                    width = asset.width,
                    height = asset.height
                )
            }
            return asset.id
        }

        val resolvedSlots = state.materials.map { slot ->
            var working = slot
            if (options.includeMaterials && options.includeTextures) {
                if (working.useShaderGraph && working.shaderGraph != null) {
                    val compiled = ShaderNodeEngine.compileGraphToPbrTextures(
                        graph = working.shaderGraph,
                        texturesById = texturesById,
                        resolution = 256
                    )
                    val extraBindings = LinkedHashMap(working.textureBindings)
                    compiled.forEach { (ch, tex) ->
                        texturesById[tex.id] = tex
                        extraBindings[ch] = TextureMapSlotBinding(ch, tex.id)
                    }
                    working = working.copy(textureBindings = extraBindings)
                } else if (working.materialLayers.any { it.enabled }) {
                    val bakedLayers = MaterialPresetsAndWorkflows.bakeMaterialLayersToTextures(working, texturesById, 256, 256)
                    if (bakedLayers != null) {
                        val (alb, rgh, met) = bakedLayers
                        val extraBindings = LinkedHashMap(working.textureBindings)
                        texturesById[alb.id] = alb
                        texturesById[rgh.id] = rgh
                        texturesById[met.id] = met
                        extraBindings[TextureMapChannel.BASE_COLOR] = TextureMapSlotBinding(TextureMapChannel.BASE_COLOR, alb.id)
                        extraBindings[TextureMapChannel.ROUGHNESS] = TextureMapSlotBinding(TextureMapChannel.ROUGHNESS, rgh.id)
                        extraBindings[TextureMapChannel.METALLIC] = TextureMapSlotBinding(TextureMapChannel.METALLIC, met.id)
                        working = working.copy(textureBindings = extraBindings)
                    }
                }
            }
            working
        }

        val matById = resolvedSlots.withIndex().associate { (idx, slot) ->
            var um = TextureAndMaterialSystem.fromMaterialSlot3D(slot)
            if (options.includeMaterials && options.includeTextures) {
                slot.textureBindings.values.forEach { b ->
                    texturesById[b.textureId]?.let { registerTextureForExport(it) }
                }
                val rghTex = slot.textureIdFor(TextureMapChannel.ROUGHNESS)?.let { texturesById[it] }
                val metTex = slot.textureIdFor(TextureMapChannel.METALLIC)?.let { texturesById[it] }
                val aoTex = slot.textureIdFor(TextureMapChannel.AMBIENT_OCCLUSION)?.let { texturesById[it] }
                if (rghTex != null || metTex != null) {
                    val orm = MaterialPresetsAndWorkflows.packOrmTexture(
                        name = "${slot.name}_ORM",
                        aoTex = aoTex,
                        roughTex = rghTex,
                        metalTex = metTex,
                        defaultAo = 1f,
                        defaultRoughness = slot.roughness,
                        defaultMetallic = slot.metallic,
                        targetWidth = maxOf(rghTex?.width ?: 128, metTex?.width ?: 128).coerceAtMost(1024),
                        targetHeight = maxOf(rghTex?.height ?: 128, metTex?.height ?: 128).coerceAtMost(1024)
                    )
                    texturesById[orm.id] = orm
                    registerTextureForExport(orm)
                    um = um.copy(metallicRoughnessTextureId = orm.id)
                }
            }
            slot.id to (idx to um)
        }
        val outMaterials = if (options.includeMaterials) {
            resolvedSlots.mapNotNull { matById[it.id]?.second }
        } else emptyList()

        val meshes = ArrayList<UniversalMesh>()
        val nodes = ArrayList<UniversalNode3D>()
        val meshObjects = state.objects.filter { obj ->
            obj.kind == ObjectKind3D.MESH && (targetIds == null || obj.id in targetIds)
        }
        val objectsToBake = if (meshObjects.isEmpty() && targetIds != null) {
            state.objects.filter { it.kind == ObjectKind3D.MESH }
        } else meshObjects

        val armObjects = if (options.includeRigging) {
            state.objects.filter { it.kind == ObjectKind3D.ARMATURE && it.armatureData != null }
        } else emptyList()
        val armSkinIndexByArmId = armObjects.withIndex().associate { (i, a) -> a.id to i }
        val armJointIndexByArmId = armObjects.associate { a ->
            val bones = a.armatureData!!.bones
            a.id to bones.withIndex().associate { (bi, b) -> b.id to bi }
        }
        val exportedMeshIds = objectsToBake.map { it.id }.toSet()

        objectsToBake.forEach { obj ->
            val rb = if (options.includeRigging) obj.rigBinding else null
            val jointIndexMap = rb?.armatureObjectId?.let { armJointIndexByArmId[it] }
            val meshWorld = BoneHierarchySolver.objectWorldMatrix(obj, state.objects)
            val assignedMatIds = obj.allAssignedMaterialIds()
            val primaryMatIdx = matById[obj.materialId ?: assignedMatIds.firstOrNull()]?.first ?: 0
            val baked = bakeObjectToUniversalMesh(
                obj = obj,
                applyModifiers = options.applyModifiers,
                matIndex = primaryMatIdx,
                jointIndexByBoneId = jointIndexMap,
                meshWorldMatrix = meshWorld
            )
            val splitMeshes = splitMeshByAssignedMaterialsIfNeeded(obj, baked, assignedMatIds, matById)
            val emittedIndices = ArrayList<Int>(splitMeshes.size)
            splitMeshes.forEach { sm ->
                emittedIndices += meshes.size
                meshes += sm
            }
            val skinIdx = rb?.armatureObjectId?.let { armSkinIndexByArmId[it] }
            nodes += UniversalNode3D(
                id = obj.id,
                name = obj.name,
                parentId = obj.parentId?.takeIf { it in exportedMeshIds },
                meshIndices = emittedIndices,
                translation = doubleArrayOf(0.0, 0.0, 0.0),
                rotationEulerDeg = floatArrayOf(0f, 0f, 0f),
                scale = doubleArrayOf(1.0, 1.0, 1.0),
                skinIndex = skinIdx
            )
        }

        // Export ArmatureData as UniversalSkin + Joint UniversalNode3Ds
        val skins = ArrayList<UniversalSkin>()
        armObjects.forEachIndexed { armIdx, armObj ->
            val arm = armObj.armatureData ?: return@forEachIndexed
            val bones = arm.bones
            if (bones.isEmpty()) return@forEachIndexed
            val armWorld = BoneHierarchySolver.objectWorldMatrix(armObj, state.objects)
            val solved = BoneHierarchySolver.solveArmature(arm, useRestPoseOnly = true)
            val boneIdxById = bones.withIndex().associate { (i, b) -> b.id to i }
            val jointNodeIds = ArrayList<String>(bones.size)
            val parentJointIndices = ArrayList<Int>(bones.size)
            val ibmFloats = FloatArray(bones.size * 16)
            val constraintsSummary = ArrayList<String>()
            val boneWorldById = HashMap<String, FloatArray>(bones.size)

            bones.forEach { b ->
                val localRest = solved.restWorldMatrices[b.id] ?: Math3D.identity()
                boneWorldById[b.id] = Math3D.multiply(armWorld, localRest)
            }

            bones.forEachIndexed { bi, b ->
                val jNodeId = "joint_${armIdx}_$bi"
                jointNodeIds += jNodeId
                val pIdx = b.parentId?.let { boneIdxById[it] } ?: -1
                parentJointIndices += pIdx
                val bWorld = boneWorldById[b.id]!!
                val pWorld = b.parentId?.let { boneWorldById[it] }
                val lx: Double
                val ly: Double
                val lz: Double
                if (pWorld != null) {
                    lx = (bWorld[12] - pWorld[12]).toDouble()
                    ly = (bWorld[13] - pWorld[13]).toDouble()
                    lz = (bWorld[14] - pWorld[14]).toDouble()
                } else {
                    lx = bWorld[12].toDouble()
                    ly = bWorld[13].toDouble()
                    lz = bWorld[14].toDouble()
                }
                val wh = Vec3(bWorld[12], bWorld[13], bWorld[14])
                val wt = BoneHierarchySolver.transformPoint(armWorld, b.tailX, b.tailY, b.tailZ)
                nodes += UniversalNode3D(
                    id = jNodeId,
                    name = b.name,
                    parentId = if (pIdx >= 0) "joint_${armIdx}_$pIdx" else null,
                    translation = doubleArrayOf(lx, ly, lz),
                    extraAttributes = mapOf("isJoint" to "true", "head" to "${wh.x},${wh.y},${wh.z}", "tail" to "${wt.x},${wt.y},${wt.z}")
                )
                val inv = BoneHierarchySolver.invertMatrix4(bWorld)
                System.arraycopy(inv, 0, ibmFloats, bi * 16, 16)
                if (b.useIk) constraintsSummary += "${b.name}:IK"
                b.constraints.forEach { if (it.enabled) constraintsSummary += "${b.name}:${it.type.name}" }
            }

            skins += UniversalSkin(
                id = "skin_${armObj.id}",
                name = armObj.name,
                jointNames = bones.map { it.name },
                parentJointIndices = parentJointIndices,
                jointNodeIds = jointNodeIds,
                inverseBindMatrices = ibmFloats,
                skeletonRootNodeId = jointNodeIds.firstOrNull(),
                constraintsSummary = constraintsSummary.distinct()
            )
        }

        if (meshes.isEmpty()) {
            val fallbackCube = SceneObject3D("fallback", "DefaultCube", ObjectKind3D.MESH, PrimitiveType.CUBE)
            meshes += bakeObjectToUniversalMesh(fallbackCube, true, 0, null)
            nodes += UniversalNode3D("fallback", "DefaultCube", meshIndices = listOf(0))
        }

        val jointNodeMap = HashMap<Pair<String, String>, String>()
        armObjects.forEachIndexed { armIdx, armObj ->
            armObj.armatureData?.bones?.forEachIndexed { bi, b ->
                jointNodeMap[armObj.id to b.id] = "joint_${armIdx}_$bi"
            }
        }

        val animations = if (options.includeAnimation) {
            val outClips = ArrayList<UniversalAnimationClip>()
            val richClips = state.animationClips
            val exportedAnyFromRich = richClips.any { it.tracks.isNotEmpty() || it.layers.any { l -> l.tracks.isNotEmpty() } }

            if (exportedAnyFromRich) {
                richClips.forEach { clip ->
                    val clipFps = clip.fps.coerceAtLeast(1).toFloat()
                    val allClipTracks = clip.tracks + clip.layers.filter { !it.muted }.flatMap { it.tracks }
                    val univTracks = ArrayList<UniversalKeyframeTrack>()

                    // Group Object and Bone tracks cleanly
                    allClipTracks.filter { !it.muted }.forEach { trk ->
                        val targetNodeId = when (trk.targetKind) {
                            AnimationTargetKind.BONE -> trk.targetBoneId?.let { jointNodeMap[trk.targetObjectId to it] } ?: return@forEach
                            AnimationTargetKind.OBJECT, AnimationTargetKind.SHAPE_KEY -> trk.targetObjectId
                            else -> return@forEach
                        }

                        if (trk.targetKind == AnimationTargetKind.SHAPE_KEY) {
                            val shapeKeys = state.objects.firstOrNull { it.id == trk.targetObjectId }?.shapeKeys.orEmpty()
                            if (shapeKeys.isNotEmpty()) {
                                val allFrames = trk.channels.flatMap { ch -> ch.keyframes.map { it.frame } }.distinct().sorted()
                                if (allFrames.isNotEmpty()) {
                                    val times = FloatArray(allFrames.size) { i -> ((allFrames[i] - clip.startFrame).coerceAtLeast(0f)) / clipFps }
                                    val wVals = FloatArray(allFrames.size * shapeKeys.size)
                                    allFrames.forEachIndexed { fi, f ->
                                        shapeKeys.forEachIndexed { si, sk ->
                                            val ch = trk.channels.firstOrNull { it.property == AnimationProperty.SHAPE_KEY_WEIGHT && (it.subTargetId == sk.id || it.subTargetId == sk.name) }
                                            wVals[fi * shapeKeys.size + si] = if (ch != null) InterpolationEngine.evaluateChannel(ch, f, sk.weight) else sk.weight
                                        }
                                    }
                                    univTracks += UniversalKeyframeTrack(targetNodeId, "weights", times, wVals, shapeKeys.size, "LINEAR")
                                }
                            }
                            return@forEach
                        }

                        // Helper to collect unified times across a vector triplet of channels
                        fun collectTripletTrack(px: AnimationProperty, py: AnimationProperty, pz: AnimationProperty, propName: String, def: Float) {
                            val cx = trk.channels.firstOrNull { it.property == px }
                            val cy = trk.channels.firstOrNull { it.property == py }
                            val cz = trk.channels.firstOrNull { it.property == pz }
                            if (cx == null && cy == null && cz == null) return
                            val frames = ((cx?.keyframes.orEmpty() + cy?.keyframes.orEmpty() + cz?.keyframes.orEmpty()).map { it.frame }).distinct().sorted()
                            if (frames.isEmpty()) return
                            val times = FloatArray(frames.size) { i -> ((frames[i] - clip.startFrame).coerceAtLeast(0f)) / clipFps }
                            val vals = FloatArray(frames.size * 3)
                            frames.forEachIndexed { fi, f ->
                                vals[fi * 3] = cx?.let { InterpolationEngine.evaluateChannel(it, f, def) } ?: def
                                vals[fi * 3 + 1] = cy?.let { InterpolationEngine.evaluateChannel(it, f, def) } ?: def
                                vals[fi * 3 + 2] = cz?.let { InterpolationEngine.evaluateChannel(it, f, def) } ?: def
                            }
                            val firstInterp = (cx?.keyframes?.firstOrNull() ?: cy?.keyframes?.firstOrNull() ?: cz?.keyframes?.firstOrNull())?.interpolation
                            val gltfInterp = when (firstInterp) {
                                KeyframeInterpolationType.STEPPED -> "STEP"
                                KeyframeInterpolationType.BEZIER, KeyframeInterpolationType.EASE_IN_OUT, KeyframeInterpolationType.SMOOTH -> "CUBICSPLINE"
                                else -> "LINEAR"
                            }
                            univTracks += UniversalKeyframeTrack(targetNodeId, propName, times, vals, 3, gltfInterp)
                        }

                        collectTripletTrack(AnimationProperty.LOC_X, AnimationProperty.LOC_Y, AnimationProperty.LOC_Z, "translation", 0f)
                        collectTripletTrack(AnimationProperty.SCALE_X, AnimationProperty.SCALE_Y, AnimationProperty.SCALE_Z, "scale", 1f)

                        if (trk.useQuaternionRotation && trk.quatRotationKeys.isNotEmpty()) {
                            val sortedQ = trk.quatRotationKeys.sortedBy { it.frame }
                            val times = FloatArray(sortedQ.size) { i -> ((sortedQ[i].frame - clip.startFrame).coerceAtLeast(0f)) / clipFps }
                            val vals = FloatArray(sortedQ.size * 4)
                            sortedQ.forEachIndexed { qi, q ->
                                vals[qi * 4] = q.qx; vals[qi * 4 + 1] = q.qy; vals[qi * 4 + 2] = q.qz; vals[qi * 4 + 3] = q.qw
                            }
                            univTracks += UniversalKeyframeTrack(targetNodeId, "rotation", times, vals, 4, "LINEAR")
                        } else {
                            val crx = trk.channels.firstOrNull { it.property == AnimationProperty.ROT_X }
                            val cry = trk.channels.firstOrNull { it.property == AnimationProperty.ROT_Y }
                            val crz = trk.channels.firstOrNull { it.property == AnimationProperty.ROT_Z }
                            if (crx != null || cry != null || crz != null) {
                                val frames = ((crx?.keyframes.orEmpty() + cry?.keyframes.orEmpty() + crz?.keyframes.orEmpty()).map { it.frame }).distinct().sorted()
                                if (frames.isNotEmpty()) {
                                    val times = FloatArray(frames.size) { i -> ((frames[i] - clip.startFrame).coerceAtLeast(0f)) / clipFps }
                                    val qVals = FloatArray(frames.size * 4)
                                    frames.forEachIndexed { fi, f ->
                                        val rx = crx?.let { InterpolationEngine.evaluateChannel(it, f, 0f) } ?: 0f
                                        val ry = cry?.let { InterpolationEngine.evaluateChannel(it, f, 0f) } ?: 0f
                                        val rz = crz?.let { InterpolationEngine.evaluateChannel(it, f, 0f) } ?: 0f
                                        val q = InterpolationEngine.eulerDegToQuat(rx, ry, rz)
                                        qVals[fi * 4] = q.x; qVals[fi * 4 + 1] = q.y; qVals[fi * 4 + 2] = q.z; qVals[fi * 4 + 3] = q.w
                                    }
                                    val firstInterp = (crx?.keyframes?.firstOrNull() ?: cry?.keyframes?.firstOrNull() ?: crz?.keyframes?.firstOrNull())?.interpolation
                                    val gltfInterp = if (firstInterp == KeyframeInterpolationType.STEPPED) "STEP" else "LINEAR"
                                    univTracks += UniversalKeyframeTrack(targetNodeId, "rotation", times, qVals, 4, gltfInterp)
                                }
                            }
                        }
                    }

                    // Include legacy keyframes if clip had no object tracks yet
                    if (state.keyframes.isNotEmpty() && univTracks.none { it.targetNodeId !in jointNodeMap.values }) {
                        univTracks += exportLegacyKeyframeTracks(state, clipFps)
                    }

                    val dur = ((clip.endFrame - clip.startFrame).coerceAtLeast(1)) / clipFps
                    if (univTracks.isNotEmpty()) {
                        outClips += UniversalAnimationClip(clip.id, clip.name, dur, univTracks)
                    }
                }
            } else if (state.keyframes.isNotEmpty()) {
                val fps = state.fps.coerceAtLeast(1).toFloat()
                val clipName = state.clips.firstOrNull { it.id == state.activeClipId }?.name ?: "Action_01"
                val dur = ((state.endFrame - state.startFrame).coerceAtLeast(1)) / fps
                outClips += UniversalAnimationClip("clip_export", clipName, dur, exportLegacyKeyframeTracks(state, fps))
            }
            outClips
        } else emptyList()

        return UniversalScene3D(
            sourceFormat = FileFormatId.HSTUDIO,
            name = doc.metadata.name,
            meshes = meshes,
            materials = outMaterials,
            textures = exportedTexturesMap.values.toList(),
            nodes = nodes,
            skins = skins,
            animations = animations
        )
    }

    private fun exportLegacyKeyframeTracks(state: Workspace3DDocument, fps: Float): List<UniversalKeyframeTrack> {
        val byObj = state.keyframes.groupBy { it.objectId }
        val tracks = ArrayList<UniversalKeyframeTrack>()
        byObj.forEach { (objId, kfs) ->
            val sorted = kfs.sortedBy { it.frame }
            val times = FloatArray(sorted.size) { ((sorted[it].frame - state.startFrame).coerceAtLeast(0)) / fps }
            val locs = FloatArray(sorted.size * 3)
            val rots = FloatArray(sorted.size * 4)
            val scales = FloatArray(sorted.size * 3)
            sorted.forEachIndexed { idx, kf ->
                locs[idx * 3] = kf.locX.toFloat()
                locs[idx * 3 + 1] = kf.locY.toFloat()
                locs[idx * 3 + 2] = kf.locZ.toFloat()
                val q = InterpolationEngine.eulerDegToQuat(kf.rotX, kf.rotY, kf.rotZ)
                rots[idx * 4] = q.x; rots[idx * 4 + 1] = q.y; rots[idx * 4 + 2] = q.z; rots[idx * 4 + 3] = q.w
                scales[idx * 3] = kf.scaleX.toFloat()
                scales[idx * 3 + 1] = kf.scaleY.toFloat()
                scales[idx * 3 + 2] = kf.scaleZ.toFloat()
            }
            tracks += UniversalKeyframeTrack(objId, "translation", times, locs, 3, "LINEAR")
            tracks += UniversalKeyframeTrack(objId, "rotation", times, rots, 4, "LINEAR")
            tracks += UniversalKeyframeTrack(objId, "scale", times, scales, 3, "LINEAR")
        }
        return tracks
    }

    private fun splitMeshByAssignedMaterialsIfNeeded(
        obj: SceneObject3D,
        baked: UniversalMesh,
        assignedMatIds: List<String>,
        matById: Map<String, Pair<Int, UniversalMaterial>>
    ): List<UniversalMesh> {
        val fmi = obj.faceMaterialIndices
        if (fmi == null || assignedMatIds.size <= 1) return listOf(baked)
        val triCount = baked.triangleCount
        if (triCount == 0) return listOf(baked)

        // Map polygon face material index onto triangles proportionally when polygon counts differ
        val baseMesh = EditableMesh.fromSceneObject(obj)
        val polyToMatSlot = fmi
        val polyTriStartEnd = ArrayList<Pair<Int, Int>>()
        var runningTri = 0
        for (fi in baseMesh.faces.indices) {
            val fanTris = (baseMesh.faces[fi].size - 2).coerceAtLeast(1)
            polyTriStartEnd += runningTri to (runningTri + fanTris)
            runningTri += fanTris
        }

        val triBucket = Array(triCount) { 0 }
        if (runningTri == triCount) {
            for (fi in polyTriStartEnd.indices) {
                val (s, e) = polyTriStartEnd[fi]
                val slot = polyToMatSlot.getOrElse(fi) { 0 }.coerceIn(0, assignedMatIds.lastIndex)
                for (ti in s until e.coerceAtMost(triCount)) triBucket[ti] = slot
            }
        } else {
            for (ti in 0 until triCount) {
                triBucket[ti] = polyToMatSlot.getOrElse(ti) { 0 }.coerceIn(0, assignedMatIds.lastIndex)
            }
        }

        val bySlot = LinkedHashMap<Int, MutableList<Int>>()
        for (ti in 0 until triCount) {
            bySlot.getOrPut(triBucket[ti]) { ArrayList() }.add(ti)
        }
        if (bySlot.size <= 1) return listOf(baked)

        return bySlot.entries.map { (slotIdx, tris) ->
            val subIdx = IntArray(tris.size * 3)
            for (k in tris.indices) {
                val t = tris[k] * 3
                subIdx[k * 3] = baked.indices[t]
                subIdx[k * 3 + 1] = baked.indices[t + 1]
                subIdx[k * 3 + 2] = baked.indices[t + 2]
            }
            val sceneMatIdx = assignedMatIds.getOrNull(slotIdx)?.let { matById[it]?.first } ?: baked.materialIndex
            baked.copy(
                id = "${baked.id}_mat_$slotIdx",
                name = "${baked.name}_mat_$slotIdx",
                indices = subIdx,
                materialIndex = sceneMatIdx
            )
        }
    }

    private fun bakeObjectToUniversalMesh(
        obj: SceneObject3D,
        applyModifiers: Boolean,
        matIndex: Int,
        jointIndexByBoneId: Map<String, Int>?,
        meshWorldMatrix: FloatArray? = null
    ): UniversalMesh {
        val custom = obj.customMesh
        val rb = obj.rigBinding
        val bakedObj = if (applyModifiers) obj else obj.copy(modifiers = emptyList(), vertexOffsetScale = 0f, taperFactor = 0f)
        val gen = if (custom != null && !applyModifiers) null else PrimitiveMeshGenerator.generateForObject(bakedObj)

        val localVerts = if (rb != null && jointIndexByBoneId != null && rb.restVertices != null) rb.restVertices
        else (custom?.vertices ?: gen!!.vertices)
        val localNorms = if (rb != null && jointIndexByBoneId != null && rb.restNormals != null) rb.restNormals
        else (custom?.normals ?: gen!!.normals)
        val localCols = custom?.vertexColors ?: gen?.vertexColors
        val localUvs = custom?.uvs
        val idxInt = if (custom != null) {
            IntArray(custom.triangleIndices.size) { i -> custom.triangleIndices[i].toInt() and 0xFFFF }
        } else {
            IntArray(gen!!.triangleIndices.size) { i -> gen.triangleIndices[i].toInt() and 0xFFFF }
        }

        // Compute JOINT/WEIGHT tuples if rigged
        val vCount = localVerts.size / 3
        var jointIndices: IntArray? = null
        var jointWeights: FloatArray? = null
        if (rb != null && jointIndexByBoneId != null && rb.isBound && vCount > 0) {
            val jIdxOut = IntArray(vCount * 4)
            val jWOut = FloatArray(vCount * 4)
            if (rb.rigidAttachedBoneId != null) {
                val ji = jointIndexByBoneId[rb.rigidAttachedBoneId] ?: 0
                for (v in 0 until vCount) {
                    jIdxOut[v * 4] = ji
                    jWOut[v * 4] = 1.0f
                }
            } else if (rb.vertexGroups.isNotEmpty()) {
                val perVert = Array(vCount) { ArrayList<Pair<Int, Float>>(4) }
                for (vg in rb.vertexGroups) {
                    val ji = jointIndexByBoneId[vg.boneId] ?: continue
                    for ((vi, w) in vg.weights) {
                        if (vi in 0 until vCount && w > 1e-4f) perVert[vi] += ji to w
                    }
                }
                for (v in 0 until vCount) {
                    val top = perVert[v].sortedByDescending { it.second }.take(4)
                    val sum = top.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
                    top.forEachIndexed { slot, (ji, w) ->
                        jIdxOut[v * 4 + slot] = ji
                        jWOut[v * 4 + slot] = w / sum
                    }
                }
            }
            jointIndices = jIdxOut
            jointWeights = jWOut
        }

        // Apply full resolved hierarchy world transform (translation + rotation + scale) into scene-space vertices & normals
        val wm = meshWorldMatrix ?: Math3D.trsMatrix(
            obj.transform.locX.toFloat(), obj.transform.locY.toFloat(), obj.transform.locZ.toFloat(),
            obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
            obj.transform.scaleX.toFloat(), obj.transform.scaleY.toFloat(), obj.transform.scaleZ.toFloat()
        )
        val outVerts = FloatArray(localVerts.size)
        val outNorms = FloatArray(localNorms.size)
        var i = 0
        while (i + 2 < localVerts.size) {
            val p = BoneHierarchySolver.transformPoint(wm, localVerts[i], localVerts[i + 1], localVerts[i + 2])
            outVerts[i] = p.x
            outVerts[i + 1] = p.y
            outVerts[i + 2] = p.z
            if (i + 2 < localNorms.size) {
                val n = BoneHierarchySolver.transformDir(wm, localNorms[i], localNorms[i + 1], localNorms[i + 2]).normalized()
                outNorms[i] = n.x
                outNorms[i + 1] = n.y
                outNorms[i + 2] = n.z
            }
            i += 3
        }
        // If Phase 4 per-face-corner uvData exists and matches base mesh topology, expand seam corners
        // ONLY in the exported buffers (preserving Phase 3 joint weights & all UV channels).
        val uvData = obj.uvData
        val expanded = if (uvData != null && uvData.maps.isNotEmpty()) {
            val baseMesh = EditableMesh.fromSceneObject(obj)
            val activeFaceMatch = uvData.activeMap?.faceCount == baseMesh.faces.size && baseMesh.faces.isNotEmpty()
            if (activeFaceMatch && baseMesh.vertices.size == vCount) {
                UVImportExportAdapter.expandMeshForCornerAccurateExport(
                    mesh = baseMesh,
                    uvData = uvData,
                    positions = outVerts,
                    normals = outNorms,
                    colors = localCols,
                    jointIndices = jointIndices,
                    jointWeights = jointWeights
                )
            } else if (activeFaceMatch && jointIndices == null && baseMesh.vertices.isNotEmpty()) {
                val bmPos = FloatArray(baseMesh.vertices.size * 3)
                val bmNorm = FloatArray(baseMesh.vertices.size * 3)
                val accNx = FloatArray(baseMesh.vertices.size)
                val accNy = FloatArray(baseMesh.vertices.size)
                val accNz = FloatArray(baseMesh.vertices.size)
                for (fi in baseMesh.faces.indices) {
                    val fn = baseMesh.faceNormal(fi)
                    for (vi in baseMesh.faces[fi]) {
                        if (vi in accNx.indices) {
                            accNx[vi] += fn.x; accNy[vi] += fn.y; accNz[vi] += fn.z
                        }
                    }
                }
                for (vi in baseMesh.vertices.indices) {
                    val v = baseMesh.vertices[vi]
                    val wp = BoneHierarchySolver.transformPoint(wm, v.x, v.y, v.z)
                    bmPos[vi * 3] = wp.x; bmPos[vi * 3 + 1] = wp.y; bmPos[vi * 3 + 2] = wp.z
                    val sn = Vec3(accNx[vi], accNy[vi], accNz[vi]).let { n ->
                        if (n.x == 0f && n.y == 0f && n.z == 0f) Vec3(0f, 1f, 0f) else n.normalized()
                    }
                    val wn = BoneHierarchySolver.transformDir(wm, sn.x, sn.y, sn.z).normalized()
                    bmNorm[vi * 3] = wn.x; bmNorm[vi * 3 + 1] = wn.y; bmNorm[vi * 3 + 2] = wn.z
                }
                UVImportExportAdapter.expandMeshForCornerAccurateExport(
                    mesh = baseMesh,
                    uvData = uvData,
                    positions = bmPos,
                    normals = bmNorm,
                    colors = null,
                    jointIndices = null,
                    jointWeights = null
                )
            } else null
        } else null

        val exportedMorphTargets = if (obj.shapeKeys.isNotEmpty() && vCount > 0) {
            obj.shapeKeys.map { sk ->
                val densePos = FloatArray(vCount * 3)
                val denseNorm = if (sk.normalDeltas.size >= sk.vertexIndices.size * 3) FloatArray(vCount * 3) else null
                sk.vertexIndices.forEachIndexed { k, vi ->
                    if (vi in 0 until vCount && k * 3 + 2 < sk.positionDeltas.size) {
                        densePos[vi * 3] = sk.positionDeltas[k * 3]
                        densePos[vi * 3 + 1] = sk.positionDeltas[k * 3 + 1]
                        densePos[vi * 3 + 2] = sk.positionDeltas[k * 3 + 2]
                        if (denseNorm != null && k * 3 + 2 < sk.normalDeltas.size) {
                            denseNorm[vi * 3] = sk.normalDeltas[k * 3]
                            denseNorm[vi * 3 + 1] = sk.normalDeltas[k * 3 + 1]
                            denseNorm[vi * 3 + 2] = sk.normalDeltas[k * 3 + 2]
                        }
                    }
                }
                UniversalMorphTarget(sk.name, densePos, denseNorm)
            }
        } else emptyList()
        val exportedMorphWeights = if (exportedMorphTargets.isNotEmpty()) {
            obj.shapeKeys.map { it.weight }.toFloatArray()
        } else null

        if (expanded != null) {
            return UniversalMesh(
                id = obj.id,
                name = obj.name,
                positions = expanded.positions,
                normals = expanded.normals,
                uvs = expanded.primaryUvs,
                colors = expanded.colors,
                indices = expanded.indices,
                materialIndex = matIndex,
                doubleSided = custom?.doubleSided ?: false,
                jointIndices = expanded.jointIndices,
                jointWeights = expanded.jointWeights,
                uvChannelName = expanded.primaryChannelName,
                extraUvChannels = expanded.extraChannels,
                uvSeams = expanded.seamEdges
            )
        }

        return UniversalMesh(
            id = obj.id,
            name = obj.name,
            positions = outVerts,
            normals = outNorms,
            uvs = localUvs,
            colors = localCols,
            indices = idxInt,
            materialIndex = matIndex,
            doubleSided = custom?.doubleSided ?: false,
            jointIndices = jointIndices,
            jointWeights = jointWeights,
            morphTargets = exportedMorphTargets,
            morphWeights = exportedMorphWeights
        )
    }

    private fun reconstructBonesFromSkin(
        skin: UniversalSkin,
        nodeById: Map<String, UniversalNode3D>,
        cx: Float,
        cy: Float,
        cz: Float,
        scale: Float
    ): List<Bone3D> {
        val jc = skin.jointNames.size
        val worldHeads = Array(jc) { Vec3(0f, 0f, 0f) }
        val ibm = skin.inverseBindMatrices

        // Compute world heads from node hierarchy OR inverseBindMatrices
        for (i in 0 until jc) {
            val node = skin.jointNodeIds.getOrNull(i)?.let { nodeById[it] }
            val pIdx = skin.parentJointIndices.getOrNull(i) ?: -1
            if (ibm != null && (i + 1) * 16 <= ibm.size) {
                val matInv = FloatArray(16) { k -> ibm[i * 16 + k] }
                val worldM = BoneHierarchySolver.invertMatrix4(matInv)
                worldHeads[i] = Vec3((worldM[12] - cx) * scale, (worldM[13] - cy) * scale, (worldM[14] - cz) * scale)
            } else if (node != null) {
                val pHead = if (pIdx in 0 until i) worldHeads[pIdx] else Vec3(-cx * scale, -cy * scale, -cz * scale)
                worldHeads[i] = Vec3(
                    pHead.x + node.translation[0].toFloat() * scale,
                    pHead.y + node.translation[1].toFloat() * scale,
                    pHead.z + node.translation[2].toFloat() * scale
                )
            } else {
                worldHeads[i] = Vec3(0f, i * 0.12f, 0f)
            }
        }

        val childrenOf = HashMap<Int, MutableList<Int>>()
        for (i in 0 until jc) {
            val p = skin.parentJointIndices.getOrNull(i) ?: -1
            if (p in 0 until jc && p != i) childrenOf.getOrPut(p) { ArrayList() }.add(i)
        }

        return (0 until jc).map { i ->
            val pIdx = skin.parentJointIndices.getOrNull(i) ?: -1
            val h = worldHeads[i]
            val firstChild = childrenOf[i]?.firstOrNull()
            val tail = if (firstChild != null && (worldHeads[firstChild] - h).length() > 0.01f) {
                worldHeads[firstChild]
            } else if (pIdx in 0 until jc) {
                val dir = (h - worldHeads[pIdx]).let { if (it.length() > 0.01f) it.normalized() else Vec3(0f, 1f, 0f) }
                h + dir * 0.16f
            } else {
                h + Vec3(0f, 0.2f, 0f)
            }
            Bone3D(
                id = "imp_bone_$i",
                name = skin.jointNames[i],
                parentId = if (pIdx in 0 until jc && pIdx != i) "imp_bone_$pIdx" else null,
                connectedToParent = firstChild != null || pIdx >= 0,
                headX = h.x, headY = h.y, headZ = h.z,
                tailX = tail.x, tailY = tail.y, tailZ = tail.z
            )
        }
    }

    private fun inferProfileFromJointNames(names: List<String>): SkeletonProfile {
        val joined = names.joinToString(" ").lowercase()
        return when {
            "wheel" in joined || "chassis" in joined || "steering" in joined -> SkeletonProfile.MECHANICAL
            "wing" in joined -> SkeletonProfile.CREATURE
            "front_upper" in joined || "paw" in joined -> SkeletonProfile.QUADRUPED
            "hips" in joined || "pelvis" in joined -> SkeletonProfile.HUMAN
            else -> SkeletonProfile.CUSTOM
        }
    }

    private fun toCustomMeshData(
        um: UniversalMesh,
        fmt: FileFormatId,
        cx: Float,
        cy: Float,
        cz: Float,
        scale: Float
    ): CustomMeshData {
        val vCount = um.vertexCount
        val scaled = FloatArray(um.positions.size)
        for (i in 0 until vCount) {
            scaled[i * 3] = (um.positions[i * 3] - cx) * scale
            scaled[i * 3 + 1] = (um.positions[i * 3 + 1] - cy) * scale
            scaled[i * 3 + 2] = (um.positions[i * 3 + 2] - cz) * scale
        }

        val tCount = um.triangleCount
        val built = if (vCount > MAX_VERTS_SHORT || tCount > MAX_TRIS) {
            decimateForShortIndex(scaled, um.uvs, um.colors, um.indices, MAX_VERTS_SHORT, MAX_TRIS, "Imported ${fmt.primaryExtension.uppercase()}")
        } else {
            finalizeMeshPure(
                vertices = scaled,
                triangleIndices = um.indices,
                vertexColors = um.colors,
                meshId = "imp_${UUID.randomUUID().toString().take(8)}",
                doubleSided = um.doubleSided,
                sourceSummary = "Imported ${fmt.primaryExtension.uppercase()} ($vCount verts, $tCount tris)"
            ).let { m ->
                val normOk = um.normals?.takeIf { it.size == scaled.size }
                m.copy(
                    normals = normOk ?: m.normals,
                    uvs = um.uvs?.takeIf { it.size == vCount * 2 }
                )
            }
        }
        return built
    }

    private data class NormInfo(val cx: Float, val cy: Float, val cz: Float, val scale: Float, val radius: Float)

    private fun computeSceneNormalization(meshes: List<UniversalMesh>, autoNormalize: Boolean): NormInfo {
        if (meshes.isEmpty()) return NormInfo(0f, 0f, 0f, 1f, 1.5f)
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (m in meshes) {
            var i = 0
            while (i + 2 < m.positions.size) {
                val x = m.positions[i]; val y = m.positions[i + 1]; val z = m.positions[i + 2]
                if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
                i += 3
            }
        }
        val span = maxOf(maxX - minX, maxY - minY, maxZ - minZ, 1e-4f)
        val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        val scale = if (autoNormalize && (span > 16f || span < 0.15f)) 2.6f / span else 1f
        val radius = (sqrt(span * span * 0.75f) * scale).coerceAtLeast(0.5f)
        return NormInfo(cx, cy, cz, scale, radius)
    }

    private fun decimateForShortIndex(
        vertices: FloatArray,
        uvs: FloatArray?,
        colors: FloatArray?,
        triangles: IntArray,
        maxVerts: Int,
        maxTris: Int,
        summary: String
    ): CustomMeshData {
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        val vCount = vertices.size / 3
        for (i in 0 until vCount) {
            val x = vertices[i * 3]; val y = vertices[i * 3 + 1]; val z = vertices[i * 3 + 2]
            if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
            if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
        }
        val span = maxOf(maxX - minX, maxY - minY, maxZ - minZ, 1e-4f)
        val invStep = 56f / span
        val map = HashMap<Long, Int>(maxVerts)
        val oldToNew = IntArray(vCount) { -1 }
        val nVerts = ArrayList<Float>(maxVerts * 3)
        val nUvs = if (uvs != null) ArrayList<Float>(maxVerts * 2) else null
        val nCols = if (colors != null) ArrayList<Float>(maxVerts * 3) else null
        val counts = ArrayList<Int>(maxVerts)

        for (i in 0 until vCount) {
            val gx = ((vertices[i * 3] - minX) * invStep).roundToInt().coerceIn(0, 1023)
            val gy = ((vertices[i * 3 + 1] - minY) * invStep).roundToInt().coerceIn(0, 1023)
            val gz = ((vertices[i * 3 + 2] - minZ) * invStep).roundToInt().coerceIn(0, 1023)
            val key = (gx.toLong() shl 20) or (gy.toLong() shl 10) or gz.toLong()
            val ex = map[key]
            if (ex != null) {
                oldToNew[i] = ex
                counts[ex]++
            } else if (counts.size < maxVerts) {
                val id = counts.size
                map[key] = id
                oldToNew[i] = id
                nVerts.add(vertices[i * 3]); nVerts.add(vertices[i * 3 + 1]); nVerts.add(vertices[i * 3 + 2])
                if (nUvs != null && uvs != null) { nUvs.add(uvs[i * 2]); nUvs.add(uvs[i * 2 + 1]) }
                if (nCols != null && colors != null) { nCols.add(colors[i * 3]); nCols.add(colors[i * 3 + 1]); nCols.add(colors[i * 3 + 2]) }
                counts.add(1)
            }
        }
        val step = ((triangles.size / 3) / maxTris).coerceAtLeast(1)
        val outTris = ArrayList<Int>(min(triangles.size, maxTris * 3))
        var t = 0
        while (t + 2 < triangles.size) {
            val a = triangles[t].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            val bIdx = triangles[t + 1].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            val c = triangles[t + 2].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            if (a >= 0 && bIdx >= 0 && c >= 0 && a != bIdx && bIdx != c && c != a) {
                outTris.add(a); outTris.add(bIdx); outTris.add(c)
                if (outTris.size / 3 >= maxTris) break
            }
            t += 3 * step
        }
        return finalizeMeshPure(
            vertices = nVerts.toFloatArray(),
            triangleIndices = outTris.toIntArray(),
            vertexColors = nCols?.toFloatArray(),
            meshId = "imp_${UUID.randomUUID().toString().take(8)}",
            doubleSided = true,
            sourceSummary = "$summary (simplified)"
        ).copy(uvs = nUvs?.toFloatArray())
    }

    private fun finalizeMeshPure(
        vertices: FloatArray,
        triangleIndices: IntArray,
        vertexColors: FloatArray?,
        meshId: String,
        doubleSided: Boolean,
        sourceSummary: String
    ): CustomMeshData {
        val normals = FloatArray(vertices.size)
        val vCount = vertices.size / 3
        val edgeSet = HashSet<Long>(triangleIndices.size)
        val wires = ArrayList<Short>(triangleIndices.size * 2)
        val triShorts = ShortArray(triangleIndices.size) { i -> triangleIndices[i].toShort() }
        var t = 0
        while (t + 2 < triangleIndices.size) {
            val i0 = triangleIndices[t]; val i1 = triangleIndices[t + 1]; val i2 = triangleIndices[t + 2]
            if (i0 in 0 until vCount && i1 in 0 until vCount && i2 in 0 until vCount) {
                val ax = vertices[i0 * 3]; val ay = vertices[i0 * 3 + 1]; val az = vertices[i0 * 3 + 2]
                val ux = vertices[i1 * 3] - ax; val uy = vertices[i1 * 3 + 1] - ay; val uz = vertices[i1 * 3 + 2] - az
                val vx = vertices[i2 * 3] - ax; val vy = vertices[i2 * 3 + 1] - ay; val vz = vertices[i2 * 3 + 2] - az
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                for (vi in intArrayOf(i0, i1, i2)) {
                    normals[vi * 3] += nx; normals[vi * 3 + 1] += ny; normals[vi * 3 + 2] += nz
                }
                for ((a, b) in arrayOf(i0 to i1, i1 to i2, i2 to i0)) {
                    val lo = minOf(a, b).toLong(); val hi = maxOf(a, b).toLong()
                    if (edgeSet.add((lo shl 16) or hi)) {
                        wires.add(a.toShort()); wires.add(b.toShort())
                    }
                }
            }
            t += 3
        }
        for (v in 0 until vCount) {
            val nx = normals[v * 3]; val ny = normals[v * 3 + 1]; val nz = normals[v * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-6f) {
                normals[v * 3] = nx / len; normals[v * 3 + 1] = ny / len; normals[v * 3 + 2] = nz / len
            } else {
                normals[v * 3 + 1] = 1f
            }
        }
        return CustomMeshData(
            meshId = meshId,
            vertices = vertices,
            normals = normals,
            triangleIndices = triShorts,
            wireIndices = wires.toShortArray(),
            vertexColors = vertexColors,
            doubleSided = doubleSided,
            sourceSummary = sourceSummary
        )
    }

    private fun applyExportFiltersAndAxis(scene: UniversalScene3D, options: ExportOptions3D): UniversalScene3D {
        var working = scene

        // 1. Honor includeRigging == false by stripping skin/bone data cleanly
        if (!options.includeRigging && (working.skins.isNotEmpty() || working.meshes.any { it.jointIndices != null })) {
            val jointIds = working.nodes.filter { it.extraAttributes["isJoint"] == "true" }.map { it.id }.toSet()
            working = working.copy(
                meshes = working.meshes.map { it.copy(jointIndices = null, jointWeights = null) },
                nodes = working.nodes.filterNot { it.id in jointIds }.map { it.copy(skinIndex = null) },
                skins = emptyList(),
                animations = working.animations.map { clip ->
                    clip.copy(tracks = clip.tracks.filterNot { it.targetNodeId in jointIds })
                }.filter { it.tracks.isNotEmpty() }
            )
        }

        // 2. Honor polygonReductionPct > 0 via grid-clustering decimation
        val redPct = options.polygonReductionPct.coerceIn(0, 90)
        if (redPct > 0) {
            val keepRatio = ((100 - redPct) / 100f).coerceIn(0.1f, 0.95f)
            working = working.copy(
                meshes = working.meshes.map { um -> decimateUniversalMesh(um, keepRatio) }
            )
        }

        // 3. Honor axisConversion when non-default
        val axis = options.axisConversion.trim()
        if (axis.isNotEmpty() && !axis.equals("Y-Up / Right-Handed", ignoreCase = true)) {
            working = convertSceneAxes(working, axis)
        }

        return working
    }

    private fun decimateUniversalMesh(um: UniversalMesh, targetRatio: Float): UniversalMesh {
        if (um.vertexCount <= 12 || um.triangleCount <= 4) return um
        val em = EditableMesh(doubleSided = um.doubleSided, sourceSummary = um.name)
        for (i in 0 until um.vertexCount) {
            val pos = Vec3(um.positions[i * 3], um.positions[i * 3 + 1], um.positions[i * 3 + 2])
            val uv = um.uvs?.takeIf { it.size >= (i + 1) * 2 }?.let { Pair(it[i * 2], it[i * 2 + 1]) }
            val col = um.colors?.takeIf { it.size >= (i + 1) * 3 }?.let { Vec3(it[i * 3], it[i * 3 + 1], it[i * 3 + 2]) }
            em.addVertex(pos, uv, col)
        }
        var t = 0
        while (t + 2 < um.indices.size) {
            val a = um.indices[t]; val b = um.indices[t + 1]; val c = um.indices[t + 2]
            if (a in 0 until um.vertexCount && b in 0 until um.vertexCount && c in 0 until um.vertexCount) {
                em.faces.add(intArrayOf(a, b, c))
            }
            t += 3
        }
        val dec = RetopologyEngine.decimateByClustering(em, targetRatio)
        if (dec.vertices.isEmpty() || dec.faces.isEmpty()) return um
        val newPos = FloatArray(dec.vertices.size * 3)
        dec.vertices.forEachIndexed { vi, v -> newPos[vi * 3] = v.x; newPos[vi * 3 + 1] = v.y; newPos[vi * 3 + 2] = v.z }
        val newIdxList = ArrayList<Int>(dec.faces.size * 3)
        for (f in dec.faces) {
            if (f.size >= 3) {
                for (k in 1 until f.size - 1) {
                    newIdxList.add(f[0]); newIdxList.add(f[k]); newIdxList.add(f[k + 1])
                }
            }
        }
        if (newIdxList.size < 3) return um
        val newIdx = newIdxList.toIntArray()
        val finalized = finalizeMeshPure(newPos, newIdx, null, um.id, um.doubleSided, um.name)
        val newUvs = if (dec.uvs.size == dec.vertices.size) FloatArray(dec.vertices.size * 2) { i ->
            val uv = dec.uvs[i / 2]; if (i % 2 == 0) uv.first else uv.second
        } else null
        return um.copy(
            positions = newPos,
            normals = finalized.normals,
            uvs = newUvs,
            indices = newIdx,
            jointIndices = null,
            jointWeights = null,
            morphTargets = emptyList(),
            morphWeights = null
        )
    }

    private fun convertSceneAxes(scene: UniversalScene3D, axisSpec: String): UniversalScene3D {
        val zUp = axisSpec.contains("Z-Up", ignoreCase = true)
        val leftHanded = axisSpec.contains("Left-Handed", ignoreCase = true)
        if (!zUp && !leftHanded) return scene

        fun xformVec(x: Float, y: Float, z: Float): Triple<Float, Float, Float> {
            // Apply Z-Up then optional Left-Handed Z-flip
            var rx = x
            var ry = y
            var rz = z
            if (zUp) {
                // Y-up (x,y,z) -> Z-up RH (x, -z, y)
                val ny = -z
                val nz = y
                ry = ny; rz = nz
            }
            if (leftHanded) {
                rz = -rz
            }
            return Triple(rx, ry, rz)
        }

        val flipWinding = leftHanded
        val convMeshes = scene.meshes.map { m ->
            val np = FloatArray(m.positions.size)
            for (i in 0 until m.vertexCount) {
                val (nx, ny, nz) = xformVec(m.positions[i * 3], m.positions[i * 3 + 1], m.positions[i * 3 + 2])
                np[i * 3] = nx; np[i * 3 + 1] = ny; np[i * 3 + 2] = nz
            }
            val nn = m.normals?.let { src ->
                FloatArray(src.size).also { out ->
                    var i = 0
                    while (i + 2 < src.size) {
                        val (nx, ny, nz) = xformVec(src[i], src[i + 1], src[i + 2])
                        out[i] = nx; out[i + 1] = ny; out[i + 2] = nz
                        i += 3
                    }
                }
            }
            val ni = if (flipWinding) {
                IntArray(m.indices.size) { k -> m.indices[k] }.also { arr ->
                    var t = 0
                    while (t + 2 < arr.size) {
                        val tmp = arr[t + 1]; arr[t + 1] = arr[t + 2]; arr[t + 2] = tmp
                        t += 3
                    }
                }
            } else m.indices
            m.copy(positions = np, normals = nn, indices = ni)
        }
        val convNodes = scene.nodes.map { n ->
            val (tx, ty, tz) = xformVec(n.translation[0].toFloat(), n.translation[1].toFloat(), n.translation[2].toFloat())
            n.copy(translation = doubleArrayOf(tx.toDouble(), ty.toDouble(), tz.toDouble()))
        }
        return scene.copy(meshes = convMeshes, nodes = convNodes)
    }
}
