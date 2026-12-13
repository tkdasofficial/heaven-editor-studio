package com.heaven.editor.studio.android.engine3d.materials

import com.heaven.editor.studio.android.domain.model.*
import java.util.UUID
import kotlin.math.*

/**
 * Phase 5: Physically-Based Material Catalog, Specular-Glossiness <-> Metallic-Roughness
 * conversion, Multi-Material & Face-Slot Assignment, Auto-Material Creation,
 * Layered Material Compositing, and Game-Ready ORM Packing.
 */
object MaterialPresetsAndWorkflows {

    val builtInPresets: List<MaterialPresetSpec> = listOf(
        // Metals (metallic = 1.0, dielectric F0 bypassed in GGX metal BRDF)
        MaterialPresetSpec("preset_metal", "Metal (Brushed)", MaterialPresetCategory.METALS, 0xFF9CA3AF, 1.0f, 0.34f, ior = 2.4f, proceduralHint = ProceduralPatternType.BRUSHED_METAL, description = "Brushed industrial metal"),
        MaterialPresetSpec("preset_chrome", "Chrome", MaterialPresetCategory.METALS, 0xFFE5E7EB, 1.0f, 0.05f, clearcoat = 0.25f, clearcoatRoughness = 0.04f, description = "Mirror-polished chromium"),
        MaterialPresetSpec("preset_gold", "Gold", MaterialPresetCategory.METALS, 0xFFD4AF37, 1.0f, 0.16f, description = "24K specular yellow gold"),
        MaterialPresetSpec("preset_silver", "Silver", MaterialPresetCategory.METALS, 0xFFF1F5F9, 1.0f, 0.12f, description = "Bright sterling silver"),
        MaterialPresetSpec("preset_copper", "Copper", MaterialPresetCategory.METALS, 0xFFC87551, 1.0f, 0.22f, description = "Warm raw copper"),
        MaterialPresetSpec("preset_steel", "Steel", MaterialPresetCategory.METALS, 0xFF7B848C, 1.0f, 0.28f, proceduralHint = ProceduralPatternType.BRUSHED_METAL, description = "Machined structural steel"),
        MaterialPresetSpec("preset_aluminum", "Aluminum", MaterialPresetCategory.METALS, 0xFFD1D5DB, 1.0f, 0.26f, description = "Anodized bright aluminum"),

        // Synthetics (Plastics, Rubber, Ceramic)
        MaterialPresetSpec("preset_plastic", "Plastic (ABS)", MaterialPresetCategory.PLASTICS_RUBBER, 0xFF38BDF8, 0.0f, 0.28f, specular = 0.55f, ior = 1.49f, clearcoat = 0.15f, description = "Molded satin ABS polymer"),
        MaterialPresetSpec("preset_rubber", "Rubber", MaterialPresetCategory.PLASTICS_RUBBER, 0xFF1F2937, 0.0f, 0.86f, specular = 0.25f, ior = 1.52f, description = "Matte vulcanized tire rubber"),
        MaterialPresetSpec("preset_ceramic", "Ceramic", MaterialPresetCategory.PLASTICS_RUBBER, 0xFFF8FAFC, 0.0f, 0.14f, specular = 0.65f, ior = 1.54f, clearcoat = 0.85f, clearcoatRoughness = 0.05f, description = "Glazed porcelain ceramic"),

        // Organic & Natural Surfaces
        MaterialPresetSpec("preset_leather", "Leather", MaterialPresetCategory.ORGANIC_SURFACE, 0xFF6B3E26, 0.0f, 0.62f, specular = 0.42f, sheen = 0.28f, sheenTintArgb = 0xFFD6A88A, proceduralHint = ProceduralPatternType.VORONOI_CELLULAR, description = "Tanned grain leather"),
        MaterialPresetSpec("preset_wood", "Wood", MaterialPresetCategory.ORGANIC_SURFACE, 0xFF8B5A2B, 0.0f, 0.64f, specular = 0.4f, ior = 1.5f, proceduralHint = ProceduralPatternType.WOOD_GRAIN, description = "Natural oak timber grain"),
        MaterialPresetSpec("preset_concrete", "Concrete", MaterialPresetCategory.ORGANIC_SURFACE, 0xFF8C8F94, 0.0f, 0.88f, specular = 0.35f, proceduralHint = ProceduralPatternType.STONE_CONCRETE, description = "Raw poured concrete"),
        MaterialPresetSpec("preset_stone", "Stone", MaterialPresetCategory.ORGANIC_SURFACE, 0xFF64748B, 0.0f, 0.82f, specular = 0.4f, proceduralHint = ProceduralPatternType.MARBLE_VEINS, description = "Hewn granite & slate stone"),
        MaterialPresetSpec("preset_fabric", "Fabric", MaterialPresetCategory.ORGANIC_SURFACE, 0xFF475569, 0.0f, 0.90f, specular = 0.25f, sheen = 0.78f, sheenTintArgb = 0xFFE2E8F0, doubleSided = true, proceduralHint = ProceduralPatternType.WOVEN_FABRIC, description = "Woven cloth with micro-sheen"),
        MaterialPresetSpec("preset_skin", "Skin (Character)", MaterialPresetCategory.ORGANIC_SURFACE, 0xFFE5B293, 0.0f, 0.46f, specular = 0.48f, ior = 1.40f, sheen = 0.35f, sheenTintArgb = 0xFFFFB5A7, description = "Soft character skin response"),

        // Glass & Liquids
        MaterialPresetSpec("preset_glass", "Glass", MaterialPresetCategory.GLASS_LIQUID, 0xFFE0F2FE, 0.0f, 0.04f, specular = 0.9f, ior = 1.52f, transmission = 0.92f, alpha = 0.28f, alphaMode = MaterialAlphaMode.BLEND, clearcoat = 0.4f, description = "Clear architectural glass"),
        MaterialPresetSpec("preset_water", "Water Surface", MaterialPresetCategory.GLASS_LIQUID, 0xFF38BDF8, 0.0f, 0.06f, specular = 0.88f, ior = 1.333f, transmission = 0.86f, alpha = 0.42f, alphaMode = MaterialAlphaMode.BLEND, proceduralHint = ProceduralPatternType.PERLIN_FBM, description = "Reflective transmissive water"),

        // Emissive & Specialized Workflow Templates
        MaterialPresetSpec("preset_emissive", "Emissive Neon", MaterialPresetCategory.EMISSIVE, 0xFF0EA5E9, 0.0f, 0.25f, emissionArgb = 0xFF38BDF8, emissionStrength = 2.4f, description = "Self-illuminated emitter"),
        MaterialPresetSpec("preset_car_paint", "Vehicle Clearcoat Paint", MaterialPresetCategory.SPECIALIZED, 0xFFDC2626, 0.65f, 0.24f, ior = 1.5f, clearcoat = 1.0f, clearcoatRoughness = 0.04f, description = "Metallic flake automotive coat"),
        MaterialPresetSpec("preset_env_terrain", "Environment Terrain", MaterialPresetCategory.SPECIALIZED, 0xFF5C6B4B, 0.0f, 0.86f, specular = 0.35f, proceduralHint = ProceduralPatternType.PERLIN_FBM, description = "Macro terrain & moss rock"),
        MaterialPresetSpec("preset_game_pbr", "Game-Ready Prop PBR", MaterialPresetCategory.SPECIALIZED, 0xFF94A3B8, 0.35f, 0.48f, specular = 0.5f, description = "ORM-ready game prop baseline")
    )

    fun createMaterialFromPreset(
        preset: MaterialPresetSpec,
        customName: String? = null,
        existingId: String? = null
    ): MaterialSlot3D {
        return MaterialSlot3D(
            id = existingId ?: "mat_${UUID.randomUUID().toString().take(8)}",
            name = customName?.takeIf { it.isNotBlank() } ?: preset.name,
            baseColorArgb = preset.baseColorArgb,
            alpha = preset.alpha,
            metallic = preset.metallic,
            roughness = preset.roughness,
            specular = preset.specular,
            emissionArgb = preset.emissionArgb,
            emissionStrength = preset.emissionStrength,
            normalMapLabel = preset.proceduralHint?.label ?: "PBR Micro-Normal",
            workflow = PbrWorkflowMode.METALLIC_ROUGHNESS,
            glossiness = 1f - preset.roughness,
            ior = preset.ior,
            transmission = preset.transmission,
            clearcoat = preset.clearcoat,
            clearcoatRoughness = preset.clearcoatRoughness,
            sheen = preset.sheen,
            sheenTintArgb = preset.sheenTintArgb,
            doubleSided = preset.doubleSided,
            alphaMode = preset.alphaMode,
            presetId = preset.id,
            category = preset.category
        )
    }

    /**
     * Converts Specular-Glossiness inputs into physically consistent Metallic-Roughness.
     * Follows the Khronos glTF PBR Metallic-Roughness <-> Specular-Glossiness mathematical equivalence.
     */
    fun convertSpecularGlossinessToMetallicRoughness(mat: MaterialSlot3D): MaterialSlot3D {
        val diffR = ((mat.baseColorArgb shr 16) and 0xFF) / 255f
        val diffG = ((mat.baseColorArgb shr 8) and 0xFF) / 255f
        val diffB = (mat.baseColorArgb and 0xFF) / 255f

        val specR = (((mat.specularTintArgb shr 16) and 0xFF) / 255f) * mat.specular.coerceIn(0f, 1f)
        val specG = (((mat.specularTintArgb shr 8) and 0xFF) / 255f) * mat.specular.coerceIn(0f, 1f)
        val specB = ((mat.specularTintArgb and 0xFF) / 255f) * mat.specular.coerceIn(0f, 1f)

        val oneMinusSpecStrength = 1f - maxOf(specR, specG, specB)
        val perceivedDiff = 0.299f * diffR + 0.587f * diffG + 0.114f * diffB
        val perceivedSpec = 0.299f * specR + 0.587f * specG + 0.114f * specB

        val dielectricF0 = 0.04f
        val metallic = if (perceivedSpec <= dielectricF0) {
            0f
        } else {
            val a = dielectricF0
            val b = perceivedDiff * oneMinusSpecStrength / (1f - dielectricF0).coerceAtLeast(1e-4f) + perceivedSpec - 2f * dielectricF0
            val c = dielectricF0 - perceivedSpec
            val disc = maxOf(0f, b * b - 4f * a * c)
            (((-b + sqrt(disc)) / (2f * a))).coerceIn(0f, 1f)
        }

        val factor = (1f - metallic).coerceAtLeast(1e-3f)
        val baseR = ((diffR * oneMinusSpecStrength / factor) * (1f - metallic) + specR * metallic).coerceIn(0f, 1f)
        val baseG = ((diffG * oneMinusSpecStrength / factor) * (1f - metallic) + specG * metallic).coerceIn(0f, 1f)
        val baseB = ((diffB * oneMinusSpecStrength / factor) * (1f - metallic) + specB * metallic).coerceIn(0f, 1f)
        val baseArgb = (0xFFL shl 24) or
            ((baseR * 255f).roundToInt().coerceIn(0, 255).toLong() shl 16) or
            ((baseG * 255f).roundToInt().coerceIn(0, 255).toLong() shl 8) or
            (baseB * 255f).roundToInt().coerceIn(0, 255).toLong()

        val roughness = (1f - mat.glossiness.coerceIn(0f, 1f)).coerceIn(0.02f, 1f)
        return mat.copy(
            workflow = PbrWorkflowMode.METALLIC_ROUGHNESS,
            baseColorArgb = baseArgb,
            metallic = metallic,
            roughness = roughness
        )
    }

    fun convertMetallicRoughnessToSpecularGlossiness(mat: MaterialSlot3D): MaterialSlot3D {
        val r = ((mat.baseColorArgb shr 16) and 0xFF) / 255f
        val g = ((mat.baseColorArgb shr 8) and 0xFF) / 255f
        val b = (mat.baseColorArgb and 0xFF) / 255f
        val m = mat.metallic.coerceIn(0f, 1f)
        val specR = 0.04f * (1f - m) + r * m
        val specG = 0.04f * (1f - m) + g * m
        val specB = 0.04f * (1f - m) + b * m
        val specTint = (0xFFL shl 24) or
            ((specR * 255f).roundToInt().coerceIn(0, 255).toLong() shl 16) or
            ((specG * 255f).roundToInt().coerceIn(0, 255).toLong() shl 8) or
            (specB * 255f).roundToInt().coerceIn(0, 255).toLong()
        return mat.copy(
            workflow = PbrWorkflowMode.SPECULAR_GLOSSINESS,
            specularTintArgb = specTint,
            specular = maxOf(specR, specG, specB).coerceIn(0f, 1f),
            glossiness = (1f - mat.roughness.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        )
    }

    /**
     * Automatically configures a material using available project textures matching channel hints
     * and analyzes pixel luminance/saturation to initialize accurate base color, metallic, and roughness.
     */
    fun autoBuildMaterialFromAvailableTextures(
        basePreset: MaterialPresetSpec,
        availableTextures: List<TextureAsset>,
        preferredPrefix: String? = null
    ): MaterialSlot3D {
        var mat = createMaterialFromPreset(basePreset)
        val bindings = LinkedHashMap<TextureMapChannel, TextureMapSlotBinding>()

        val orderedCandidates = if (!preferredPrefix.isNullOrBlank()) {
            availableTextures.sortedByDescending { it.name.contains(preferredPrefix, ignoreCase = true) }
        } else {
            availableTextures
        }

        for (channel in TextureMapChannel.entries) {
            val match = orderedCandidates.firstOrNull { tex ->
                tex.channelHint == channel || matchesChannelName(tex.name, channel)
            }
            if (match != null) {
                bindings[channel] = TextureMapSlotBinding(
                    channel = channel,
                    textureId = match.id,
                    strength = 1.0f,
                    uvChannelIndex = mat.uvChannel,
                    colorSpace = if (channel.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB
                )
            }
        }

        // Analyze assigned BaseColor texture average color & Roughness average value
        bindings[TextureMapChannel.BASE_COLOR]?.let { b ->
            val tex = availableTextures.firstOrNull { it.id == b.textureId }
            if (tex != null && tex.flattenedArgb.isNotEmpty()) {
                mat = mat.copy(baseColorArgb = computeAverageArgb(tex.flattenedArgb))
            }
        }
        bindings[TextureMapChannel.ROUGHNESS]?.let { b ->
            val tex = availableTextures.firstOrNull { it.id == b.textureId }
            if (tex != null && tex.flattenedArgb.isNotEmpty()) {
                val avgLuma = computeAverageLuminance(tex.flattenedArgb)
                mat = mat.copy(roughness = avgLuma.coerceIn(0.05f, 1f), glossiness = 1f - avgLuma)
            }
        }
        bindings[TextureMapChannel.METALLIC]?.let { b ->
            val tex = availableTextures.firstOrNull { it.id == b.textureId }
            if (tex != null && tex.flattenedArgb.isNotEmpty()) {
                mat = mat.copy(metallic = computeAverageLuminance(tex.flattenedArgb).coerceIn(0f, 1f))
            }
        }

        return mat.copy(textureBindings = bindings)
    }

    private fun matchesChannelName(name: String, channel: TextureMapChannel): Boolean {
        val l = name.lowercase()
        return when (channel) {
            TextureMapChannel.BASE_COLOR -> "albedo" in l || "diffuse" in l || "basecolor" in l || "base_color" in l || "_col" in l
            TextureMapChannel.NORMAL -> "normal" in l || "nrm" in l || "_nor" in l
            TextureMapChannel.ROUGHNESS -> "rough" in l || "_rgh" in l
            TextureMapChannel.METALLIC -> "metal" in l || "_met" in l
            TextureMapChannel.AMBIENT_OCCLUSION -> "ao" in l || "occlusion" in l
            TextureMapChannel.EMISSIVE -> "emissive" in l || "emission" in l || "glow" in l
            TextureMapChannel.OPACITY -> "opacity" in l || "alpha" in l || "cutout" in l
            TextureMapChannel.HEIGHT -> "height" in l || "bump" in l
            TextureMapChannel.DISPLACEMENT -> "displace" in l || "disp" in l
            TextureMapChannel.SPECULAR -> "spec" in l
            TextureMapChannel.CLEARCOAT -> "coat" in l || "clearcoat" in l
        }
    }

    private fun computeAverageArgb(pixels: IntArray): Long {
        if (pixels.isEmpty()) return 0xFFB8B8B8
        val step = (pixels.size / 1024).coerceAtLeast(1)
        var rSum = 0L; var gSum = 0L; var bSum = 0L; var count = 0L
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            rSum += (c ushr 16) and 0xFF
            gSum += (c ushr 8) and 0xFF
            bSum += c and 0xFF
            count++
            i += step
        }
        if (count == 0L) return 0xFFB8B8B8
        return (0xFFL shl 24) or ((rSum / count) shl 16) or ((gSum / count) shl 8) or (bSum / count)
    }

    private fun computeAverageLuminance(pixels: IntArray): Float {
        if (pixels.isEmpty()) return 0.5f
        val step = (pixels.size / 1024).coerceAtLeast(1)
        var sum = 0.0; var count = 0
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val r = ((c ushr 16) and 0xFF) / 255f
            val g = ((c ushr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
            count++
            i += step
        }
        return if (count == 0) 0.5f else (sum / count).toFloat()
    }

    /**
     * Multi-material assignment helpers:
     * Assigns one material to selected faces while preserving multi-material slot ordering on the object.
     */
    fun assignMaterialToFaces(
        obj: SceneObject3D,
        materialId: String,
        selectedFaces: Set<Int>,
        totalFaceCount: Int
    ): SceneObject3D {
        val currentList = obj.allAssignedMaterialIds().toMutableList()
        var slotIdx = currentList.indexOf(materialId)
        if (slotIdx < 0) {
            currentList.add(materialId)
            slotIdx = currentList.lastIndex
        }
        val fCount = maxOf(totalFaceCount, (obj.faceMaterialIndices?.size ?: 0))
        val indices = if (obj.faceMaterialIndices != null && obj.faceMaterialIndices.size == fCount) {
            obj.faceMaterialIndices.copyOf()
        } else {
            IntArray(fCount) { 0 }
        }
        for (fi in selectedFaces) {
            if (fi in indices.indices) indices[fi] = slotIdx
        }
        return obj.copy(
            materialId = currentList.firstOrNull(),
            materialIds = currentList,
            faceMaterialIndices = indices
        )
    }

    fun assignPrimaryMaterialToObject(obj: SceneObject3D, materialId: String): SceneObject3D {
        val extra = obj.materialIds.filter { it != materialId }
        val newList = listOf(materialId) + extra
        return obj.copy(
            materialId = materialId,
            materialIds = if (obj.faceMaterialIndices != null) newList else listOf(materialId)
        )
    }

    fun removeMaterialFromObject(obj: SceneObject3D, materialId: String): SceneObject3D {
        val remaining = obj.allAssignedMaterialIds().filter { it != materialId }
        val oldList = obj.allAssignedMaterialIds()
        val oldIdx = oldList.indexOf(materialId)
        val fmi = obj.faceMaterialIndices?.let { arr ->
            IntArray(arr.size) { i ->
                val v = arr[i]
                when {
                    remaining.isEmpty() -> 0
                    v == oldIdx -> 0
                    v > oldIdx && oldIdx >= 0 -> (v - 1).coerceIn(0, remaining.lastIndex)
                    else -> v.coerceIn(0, remaining.lastIndex)
                }
            }
        }
        return obj.copy(
            materialId = remaining.firstOrNull(),
            materialIds = remaining,
            faceMaterialIndices = if (remaining.size <= 1) null else fmi
        )
    }

    /**
     * Evaluates stacked MaterialLayerSpecs (blended with height/edge/dirt or mask texture)
     * into flattened BaseColor & Roughness/Metallic textures for rendering & baking.
     */
    fun bakeMaterialLayersToTextures(
        mat: MaterialSlot3D,
        texturesById: Map<String, TextureAsset>,
        width: Int = 256,
        height: Int = 256
    ): Triple<TextureAsset, TextureAsset, TextureAsset>? {
        val activeLayers = mat.materialLayers.filter { it.enabled }
        if (activeLayers.isEmpty()) return null

        val baseTex = mat.textureIdFor(TextureMapChannel.BASE_COLOR)?.let { texturesById[it] }
        val roughTex = mat.textureIdFor(TextureMapChannel.ROUGHNESS)?.let { texturesById[it] }
        val metalTex = mat.textureIdFor(TextureMapChannel.METALLIC)?.let { texturesById[it] }

        val n = width * height
        val outAlbedo = IntArray(n)
        val outRough = IntArray(n)
        val outMetal = IntArray(n)

        for (y in 0 until height) {
            val v = (y + 0.5f) / height
            for (x in 0 until width) {
                val u = (x + 0.5f) / width
                val idx = y * width + x

                val bCol = if (baseTex != null) sampleBilinear(baseTex, u, v) else mat.baseColorArgb.toInt()
                var br = ((bCol ushr 16) and 0xFF) / 255f
                var bg = ((bCol ushr 8) and 0xFF) / 255f
                var bb = (bCol and 0xFF) / 255f
                var rough = if (roughTex != null) ((sampleBilinear(roughTex, u, v) ushr 16) and 0xFF) / 255f else mat.roughness
                var metal = if (metalTex != null) ((sampleBilinear(metalTex, u, v) ushr 16) and 0xFF) / 255f else mat.metallic

                for (layer in activeLayers) {
                    val lr = ((layer.baseColorArgb ushr 16) and 0xFF) / 255f
                    val lg = ((layer.baseColorArgb ushr 8) and 0xFF) / 255f
                    val lb = (layer.baseColorArgb and 0xFF) / 255f
                    val maskSample = layer.maskTextureId?.let { texturesById[it] }?.let { mt ->
                        ((sampleBilinear(mt, u, v) ushr 16) and 0xFF) / 255f
                    } ?: when (layer.blendMode) {
                        MaterialLayerBlendMode.EDGE_WEAR,
                        MaterialLayerBlendMode.DIRT_CAVITY,
                        MaterialLayerBlendMode.HEIGHT_LERP -> {
                            val noise = valueNoise2D(u * 8f, v * 8f, layer.proceduralMaskSeed) * 0.65f +
                                valueNoise2D(u * 24f, v * 24f, layer.proceduralMaskSeed + 7) * 0.35f
                            val k = ((noise - (layer.heightThreshold - layer.heightContrast)) /
                                (layer.heightContrast * 2f).coerceAtLeast(0.02f)).coerceIn(0f, 1f)
                            k
                        }
                        else -> 1f
                    }
                    val alpha = (layer.opacity * maskSample).coerceIn(0f, 1f)
                    val blendedR: Float
                    val blendedG: Float
                    val blendedB: Float
                    when (layer.blendMode) {
                        MaterialLayerBlendMode.MULTIPLY -> {
                            blendedR = br * lr; blendedG = bg * lg; blendedB = bb * lb
                        }
                        MaterialLayerBlendMode.SCREEN -> {
                            blendedR = 1f - (1f - br) * (1f - lr)
                            blendedG = 1f - (1f - bg) * (1f - lg)
                            blendedB = 1f - (1f - bb) * (1f - lb)
                        }
                        MaterialLayerBlendMode.ADD -> {
                            blendedR = (br + lr).coerceIn(0f, 1f)
                            blendedG = (bg + lg).coerceIn(0f, 1f)
                            blendedB = (bb + lb).coerceIn(0f, 1f)
                        }
                        MaterialLayerBlendMode.OVERLAY -> {
                            blendedR = if (br < 0.5f) 2f * br * lr else 1f - 2f * (1f - br) * (1f - lr)
                            blendedG = if (bg < 0.5f) 2f * bg * lg else 1f - 2f * (1f - bg) * (1f - lg)
                            blendedB = if (bb < 0.5f) 2f * bb * lb else 1f - 2f * (1f - bb) * (1f - lb)
                        }
                        else -> {
                            blendedR = lr; blendedG = lg; blendedB = lb
                        }
                    }
                    br = br + (blendedR - br) * alpha
                    bg = bg + (blendedG - bg) * alpha
                    bb = bb + (blendedB - bb) * alpha
                    rough = rough + (layer.roughness - rough) * alpha
                    metal = metal + (layer.metallic - metal) * alpha
                }

                outAlbedo[idx] = argbFromFloats(br, bg, bb, 1f)
                outRough[idx] = argbFromFloats(rough, rough, rough, 1f)
                outMetal[idx] = argbFromFloats(metal, metal, metal, 1f)
            }
        }

        val albedoAsset = TextureAsset(
            id = "tex_layer_alb_${mat.id}",
            name = "${mat.name}_LayeredAlbedo",
            width = width,
            height = height,
            channelHint = TextureMapChannel.BASE_COLOR,
            colorSpace = TextureColorSpace.SRGB,
            purpose = TextureAssetPurpose.BAKED,
            flattenedArgb = outAlbedo,
            layers = listOf(TextureLayer(name = "Baked Layers", width = width, height = height, pixelsArgb = outAlbedo))
        )
        val roughAsset = TextureAsset(
            id = "tex_layer_rgh_${mat.id}",
            name = "${mat.name}_LayeredRoughness",
            width = width,
            height = height,
            channelHint = TextureMapChannel.ROUGHNESS,
            colorSpace = TextureColorSpace.LINEAR,
            purpose = TextureAssetPurpose.BAKED,
            flattenedArgb = outRough,
            layers = listOf(TextureLayer(name = "Baked Roughness", width = width, height = height, pixelsArgb = outRough))
        )
        val metalAsset = TextureAsset(
            id = "tex_layer_met_${mat.id}",
            name = "${mat.name}_LayeredMetallic",
            width = width,
            height = height,
            channelHint = TextureMapChannel.METALLIC,
            colorSpace = TextureColorSpace.LINEAR,
            purpose = TextureAssetPurpose.BAKED,
            flattenedArgb = outMetal,
            layers = listOf(TextureLayer(name = "Baked Metallic", width = width, height = height, pixelsArgb = outMetal))
        )
        return Triple(albedoAsset, roughAsset, metalAsset)
    }

    /**
     * Packs Occlusion (R), Roughness (G), Metallic (B) into a single Game-Ready ORM texture
     * matching the Khronos glTF 2.0 MetallicRoughness / Occlusion channel layout.
     */
    fun packOrmTexture(
        name: String,
        aoTex: TextureAsset?,
        roughTex: TextureAsset?,
        metalTex: TextureAsset?,
        defaultAo: Float = 1.0f,
        defaultRoughness: Float = 0.5f,
        defaultMetallic: Float = 0.0f,
        targetWidth: Int = 512,
        targetHeight: Int = 512
    ): TextureAsset {
        val out = IntArray(targetWidth * targetHeight)
        for (y in 0 until targetHeight) {
            val v = (y + 0.5f) / targetHeight
            for (x in 0 until targetWidth) {
                val u = (x + 0.5f) / targetWidth
                val ao = if (aoTex != null) ((sampleBilinear(aoTex, u, v) ushr 16) and 0xFF) / 255f else defaultAo
                val rgh = if (roughTex != null) ((sampleBilinear(roughTex, u, v) ushr 8) and 0xFF) / 255f else defaultRoughness
                val met = if (metalTex != null) (sampleBilinear(metalTex, u, v) and 0xFF) / 255f else defaultMetallic
                out[y * targetWidth + x] = argbFromFloats(ao, rgh, met, 1f)
            }
        }
        return TextureAsset(
            id = "tex_orm_${UUID.randomUUID().toString().take(8)}",
            name = name,
            width = targetWidth,
            height = targetHeight,
            channelHint = TextureMapChannel.ROUGHNESS,
            colorSpace = TextureColorSpace.LINEAR,
            purpose = TextureAssetPurpose.BAKED,
            flattenedArgb = out,
            layers = listOf(TextureLayer(name = "ORM Packed", width = targetWidth, height = targetHeight, pixelsArgb = out))
        )
    }

    internal fun sampleBilinear(tex: TextureAsset, uIn: Float, vIn: Float): Int {
        val w = tex.width.coerceAtLeast(1)
        val h = tex.height.coerceAtLeast(1)
        val px = tex.flattenedArgb
        if (px.size < w * h) return 0xFFFFFFFF.toInt()
        val u = uIn - floor(uIn)
        val v = vIn - floor(vIn)
        val fx = (u * w - 0.5f).let { if (it < 0f) it + w else it }
        val fy = (v * h - 0.5f).let { if (it < 0f) it + h else it }
        val x0 = floor(fx).toInt().mod(w)
        val y0 = floor(fy).toInt().mod(h)
        val x1 = (x0 + 1) % w
        val y1 = (y0 + 1) % h
        val tx = fx - floor(fx)
        val ty = fy - floor(fy)

        val c00 = px[y0 * w + x0]; val c10 = px[y0 * w + x1]
        val c01 = px[y1 * w + x0]; val c11 = px[y1 * w + x1]

        fun bilerpCh(shift: Int): Int {
            val v00 = (c00 ushr shift) and 0xFF
            val v10 = (c10 ushr shift) and 0xFF
            val v01 = (c01 ushr shift) and 0xFF
            val v11 = (c11 ushr shift) and 0xFF
            val top = v00 + (v10 - v00) * tx
            val bot = v01 + (v11 - v01) * tx
            return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
        }
        return (bilerpCh(24) shl 24) or (bilerpCh(16) shl 16) or (bilerpCh(8) shl 8) or bilerpCh(0)
    }

    internal fun valueNoise2D(x: Float, y: Float, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val xf = x - xi
        val yf = y - yi
        val ux = xf * xf * (3f - 2f * xf)
        val uy = yf * yf * (3f - 2f * yf)
        fun hash(ix: Int, iy: Int): Float {
            var h = ix * 374761393 + iy * 668265263 + seed * 1442695041
            h = (h xor (h ushr 13)) * 1274126177
            return ((h xor (h ushr 16)) ushr 8) / 16777215f
        }
        val a = hash(xi, yi); val b = hash(xi + 1, yi)
        val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uy
    }

    internal fun argbFromFloats(r: Float, g: Float, b: Float, a: Float): Int {
        val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val ai = (a.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}
