package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.NativePbrBatchPacker
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.engine3d.textures.TextureAssetManager
import org.junit.Assert.*
import org.junit.Test

class Phase5MaterialAndPbrTest {

    @Test
    fun `builtInPresets contains 22 physically distinct editable presets covering all requested materials`() {
        val presets = MaterialPresetsAndWorkflows.builtInPresets
        assertEquals(22, presets.size)

        val names = presets.map { it.name.lowercase() }
        listOf("metal", "chrome", "gold", "silver", "copper", "steel", "aluminum",
            "plastic", "rubber", "leather", "wood", "concrete", "stone", "glass",
            "ceramic", "fabric", "skin", "water", "emissive").forEach { req ->
            assertTrue("Expected preset matching '$req'", names.any { it.contains(req) })
        }

        val gold = MaterialPresetsAndWorkflows.createMaterialFromPreset(presets.first { it.id == "preset_gold" })
        assertEquals(1.0f, gold.metallic, 1e-4f)
        assertTrue(gold.roughness < 0.25f)

        val glass = MaterialPresetsAndWorkflows.createMaterialFromPreset(presets.first { it.id == "preset_glass" })
        assertTrue(glass.transmission > 0.8f)
        assertEquals(MaterialAlphaMode.BLEND, glass.alphaMode)
        assertEquals(1.52f, glass.ior, 1e-3f)
    }

    @Test
    fun `metallic roughness and specular glossiness workflow conversion preserves physical roughness and albedo`() {
        val plastic = MaterialPresetsAndWorkflows.createMaterialFromPreset(
            MaterialPresetsAndWorkflows.builtInPresets.first { it.id == "preset_plastic" }
        ).copy(baseColorArgb = 0xFF38BDF8, metallic = 0.0f, roughness = 0.28f)

        val specGloss = MaterialPresetsAndWorkflows.convertMetallicRoughnessToSpecularGlossiness(plastic)
        assertEquals(PbrWorkflowMode.SPECULAR_GLOSSINESS, specGloss.workflow)
        assertEquals(0.72f, specGloss.glossiness, 0.01f)

        val roundTrip = MaterialPresetsAndWorkflows.convertSpecularGlossinessToMetallicRoughness(specGloss)
        assertEquals(PbrWorkflowMode.METALLIC_ROUGHNESS, roundTrip.workflow)
        assertEquals(0.28f, roundTrip.roughness, 0.02f)
        assertTrue(roundTrip.metallic < 0.12f)
    }

    @Test
    fun `autoBuildMaterialFromAvailableTextures matches albedo normal roughness metallic ao emissive by name or hint`() {
        val texAlb = TextureAssetManager.createBlankTexture("HeroArmor_Albedo", 64, 64, 0xFFCC4444.toInt(), TextureMapChannel.BASE_COLOR)
        val texNorm = TextureAssetManager.createBlankTexture("HeroArmor_Normal", 64, 64, 0xFF8080FF.toInt(), TextureMapChannel.NORMAL)
        val texRough = TextureAssetManager.createBlankTexture("HeroArmor_Roughness", 64, 64, 0xFF555555.toInt(), TextureMapChannel.ROUGHNESS)
        val texMetal = TextureAssetManager.createBlankTexture("HeroArmor_Metallic", 64, 64, 0xFFDDDDDD.toInt(), TextureMapChannel.METALLIC)
        val texAo = TextureAssetManager.createBlankTexture("HeroArmor_AO", 64, 64, 0xFFFFFFFF.toInt(), TextureMapChannel.AMBIENT_OCCLUSION)

        val preset = MaterialPresetsAndWorkflows.builtInPresets.first { it.id == "preset_steel" }
        val built = MaterialPresetsAndWorkflows.autoBuildMaterialFromAvailableTextures(
            basePreset = preset,
            availableTextures = listOf(texAlb, texNorm, texRough, texMetal, texAo)
        )
        assertEquals(texAlb.id, built.textureIdFor(TextureMapChannel.BASE_COLOR))
        assertEquals(texNorm.id, built.textureIdFor(TextureMapChannel.NORMAL))
        assertEquals(texRough.id, built.textureIdFor(TextureMapChannel.ROUGHNESS))
        assertEquals(texMetal.id, built.textureIdFor(TextureMapChannel.METALLIC))
        assertEquals(texAo.id, built.textureIdFor(TextureMapChannel.AMBIENT_OCCLUSION))
    }

    @Test
    fun `multi-material per-face assignment and material layer stack bake work accurately`() {
        val cube = SceneObject3D("cube_1", "Cube", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val faceCount = EditableMesh.fromSceneObject(cube).faces.size
        var obj = MaterialPresetsAndWorkflows.assignPrimaryMaterialToObject(cube, "mat_a")
        obj = MaterialPresetsAndWorkflows.assignMaterialToFaces(obj, "mat_b", setOf(0, 1), faceCount)

        assertEquals(listOf("mat_a", "mat_b"), obj.allAssignedMaterialIds())
        assertEquals("mat_b", obj.materialIdForFace(0))
        assertEquals("mat_b", obj.materialIdForFace(1))
        assertEquals("mat_a", obj.materialIdForFace(2))

        val layeredMat = MaterialSlot3D(
            id = "mat_layered",
            name = "Weathered Steel",
            baseColorArgb = 0xFF64748B,
            metallic = 0.85f,
            roughness = 0.3f,
            materialLayers = listOf(
                MaterialLayerSpec(name = "EdgeWear", blendMode = MaterialLayerBlendMode.EDGE_WEAR, opacity = 0.8f, baseColorArgb = 0xFFF1F5F9, roughness = 0.15f),
                MaterialLayerSpec(name = "DirtCavity", blendMode = MaterialLayerBlendMode.DIRT_CAVITY, opacity = 0.5f, baseColorArgb = 0xFF3F2E21, roughness = 0.9f)
            )
        )
        val baked = MaterialPresetsAndWorkflows.bakeMaterialLayersToTextures(layeredMat, emptyMap(), 64, 64)
        assertNotNull(baked)
        val (alb, rgh, met) = baked!!
        assertEquals(64, alb.width)
        assertEquals(TextureMapChannel.BASE_COLOR, alb.channelHint)
        assertEquals(TextureMapChannel.ROUGHNESS, rgh.channelHint)
        assertEquals(TextureMapChannel.METALLIC, met.channelHint)

        val orm = MaterialPresetsAndWorkflows.packOrmTexture("ORM_Pack", aoTex = null, roughTex = rgh, metalTex = met, targetWidth = 64, targetHeight = 64)
        assertEquals(64 * 64, orm.flattenedArgb.size)
        val samplePx = orm.flattenedArgb[0]
        val rChannel = (samplePx ushr 16) and 0xFF
        assertTrue("AO channel in R should be 255", rChannel >= 250)
    }

    @Test
    fun `nativePbrBatchPacker packs all 11 texture channels, workflow mode, and extended scalars`() {
        val bindings = TextureMapChannel.entries.mapIndexed { idx, ch ->
            ch to TextureMapSlotBinding(channel = ch, textureId = "tex_${ch.name}", strength = 1f)
        }.toMap()
        val keyById = TextureMapChannel.entries.mapIndexed { idx, ch ->
            "tex_${ch.name}" to (101 + idx)
        }.toMap()

        val mat = MaterialSlot3D(
            id = "mat_full_11",
            name = "Full 11 Channel PBR",
            workflow = PbrWorkflowMode.SPECULAR_GLOSSINESS,
            baseColorArgb = 0xFF80C0FF,
            specular = 0.72f,
            specularTintArgb = 0xFFCC8844,
            glossiness = 0.84f,
            heightScale = 0.08f,
            displacementStrength = 0.22f,
            textureBindings = bindings
        )

        val ints = IntArray(NativePbrBatchPacker.INT_STRIDE)
        val floats = FloatArray(NativePbrBatchPacker.FLOAT_STRIDE)

        NativePbrBatchPacker.packBatchParams(
            outInts = ints,
            iBase = 0,
            outFloats = floats,
            fBase = 0,
            instCount = 2,
            matOffset = 0,
            flags = 1,
            triStartIndex = 0,
            triDrawCount = -1,
            alphaModeCode = 0,
            matSlot = mat,
            displayMode = ViewportDisplayMode.RENDERED_PREVIEW,
            isXRay = false,
            showMaterialTextures = true,
            hasVertexColors = true,
            wireR = 1f, wireG = 1f, wireB = 1f, wireA = 1f,
            resolveTexKey = { id -> keyById[id] ?: 0 }
        )

        // All 11 texture channel slots populated in slots 6..16
        assertEquals(101 + TextureMapChannel.BASE_COLOR.ordinal, ints[6])
        assertEquals(101 + TextureMapChannel.NORMAL.ordinal, ints[7])
        assertEquals(101 + TextureMapChannel.ROUGHNESS.ordinal, ints[8])
        assertEquals(101 + TextureMapChannel.METALLIC.ordinal, ints[9])
        assertEquals(101 + TextureMapChannel.AMBIENT_OCCLUSION.ordinal, ints[10])
        assertEquals(101 + TextureMapChannel.EMISSIVE.ordinal, ints[11])
        assertEquals(101 + TextureMapChannel.OPACITY.ordinal, ints[12])
        assertEquals(101 + TextureMapChannel.HEIGHT.ordinal, ints[13])
        assertEquals(101 + TextureMapChannel.DISPLACEMENT.ordinal, ints[14])
        assertEquals(101 + TextureMapChannel.SPECULAR.ordinal, ints[15])
        assertEquals(101 + TextureMapChannel.CLEARCOAT.ordinal, ints[16])
        assertEquals(1, ints[17]) // SPECULAR_GLOSSINESS workflow code

        assertEquals(0.72f, floats[27], 1e-4f)
        assertEquals(0xCC / 255f, floats[28], 1e-3f)
        assertEquals(0x88 / 255f, floats[29], 1e-3f)
        assertEquals(0x44 / 255f, floats[30], 1e-3f)
        assertEquals(0.84f, floats[31], 1e-4f)
        assertEquals(0.08f, floats[32], 1e-4f)
        assertEquals(0.22f, floats[33], 1e-4f)

        // Solid mode suppresses texture channels & resets workflow mode safely
        NativePbrBatchPacker.packBatchParams(
            outInts = ints,
            iBase = 0,
            outFloats = floats,
            fBase = 0,
            instCount = 1,
            matOffset = 0,
            flags = 1,
            triStartIndex = 0,
            triDrawCount = -1,
            alphaModeCode = 0,
            matSlot = mat,
            displayMode = ViewportDisplayMode.SOLID,
            isXRay = false,
            showMaterialTextures = false,
            hasVertexColors = false,
            wireR = 1f, wireG = 1f, wireB = 1f, wireA = 1f,
            resolveTexKey = { id -> keyById[id] ?: 0 }
        )
        for (slot in 6..17) assertEquals(0, ints[slot])
        assertEquals(0f, floats[32], 1e-5f)
        assertEquals(0f, floats[33], 1e-5f)
    }
}
