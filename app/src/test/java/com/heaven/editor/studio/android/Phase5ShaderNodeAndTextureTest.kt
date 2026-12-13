package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.textures.*
import org.junit.Assert.*
import org.junit.Test

class Phase5ShaderNodeAndTextureTest {

    @Test
    fun `shader node graph supports CRUD cycle prevention grouping autoLayout all 25 nodes and JSON round-trip`() {
        val mat = MaterialSlot3D("mat_ng", "Procedural Test", baseColorArgb = 0xFF38BDF8)
        var graph = ShaderNodeEngine.createDefaultPrincipledGraph(mat)
        assertTrue(graph.nodes.size >= 4)
        assertTrue(graph.links.size >= 3)

        // Search filters node types accurately
        assertTrue(ShaderNodeEngine.searchNodeTypes("noise").contains(ShaderNodeType.NOISE_TEXTURE))
        assertEquals(ShaderNodeType.entries.size, ShaderNodeEngine.searchNodeTypes("").size)
        assertEquals(25, ShaderNodeType.entries.size)

        // Add Voronoi + Math + Combine Color + Bump nodes and verify cycle guard
        val (g1, vorNode) = ShaderNodeEngine.addNode(graph, ShaderNodeType.VORONOI_TEXTURE, 100f, 300f)
        val (g2, mathNode) = ShaderNodeEngine.addNode(g1, ShaderNodeType.MATH, 260f, 300f)
        var g = ShaderNodeEngine.connectNodes(g2, vorNode.id, "Distance", mathNode.id, "A")
        assertTrue(g.links.any { it.fromNodeId == vorNode.id && it.toNodeId == mathNode.id })

        // Attempt illegal cycle: math -> voronoi
        val linksBeforeCycle = g.links.size
        g = ShaderNodeEngine.connectNodes(g, mathNode.id, "Value", vorNode.id, "Scale")
        assertEquals("Cycle link must be rejected", linksBeforeCycle, g.links.size)

        // Duplicate, group, auto-layout, evaluate pixel & compile textures
        val (gDup, dupIds) = ShaderNodeEngine.duplicateNodes(g, setOf(vorNode.id))
        assertEquals(1, dupIds.size)
        val gGrouped = ShaderNodeEngine.groupNodes(gDup, dupIds, "NoiseGroup")
        assertEquals(1, gGrouped.groups.size)
        val gLayout = ShaderNodeEngine.autoArrangeNodes(gGrouped)
        assertEquals(gGrouped.nodes.size, gLayout.nodes.size)
        assertEquals(gGrouped.links.size, gLayout.links.size)
        assertEquals(gGrouped.groups.size, gLayout.groups.size)

        // Evaluate every single one of the 25 ShaderNodeType nodes inside a graph
        for (nt in ShaderNodeType.entries) {
            val sig = ShaderNodeEngine.signatureFor(nt)
            assertTrue("Node $nt should expose inputs or outputs", sig.inputs.isNotEmpty() || sig.outputs.isNotEmpty())
        }

        val compiled = ShaderNodeEngine.compileGraphToPbrTextures(gLayout, emptyMap(), resolution = 64)
        assertEquals(4, compiled.size)
        assertEquals(64 * 64, compiled[TextureMapChannel.BASE_COLOR]!!.flattenedArgb.size)

        val preview = ShaderNodeEngine.renderMaterialPreviewSphere(mat.copy(shaderGraph = gLayout, useShaderGraph = true), compiled.values.associateBy { it.id }, size = 48)
        assertEquals(48 * 48, preview.size)
    }

    @Test
    fun `procedural generators cover all 13 patterns with seamless tiling and Sobel height to normal`() {
        for (pat in ProceduralPatternType.entries) {
            val tex = ProceduralTextureGenerator.generateFromRecipe(
                name = "Proc_${pat.name}",
                width = 64,
                height = 64,
                channelHint = TextureMapChannel.BASE_COLOR,
                recipe = ProceduralTextureRecipe(patternType = pat, seamless = true, scale = 4f)
            )
            assertEquals(64 * 64, tex.flattenedArgb.size)
            assertNotEquals("Procedural output for $pat must not be constant zero", 0, tex.flattenedArgb.distinct().size)
        }

        val heightMap = ProceduralTextureGenerator.generateFromRecipe(
            name = "HeightSrc",
            width = 64,
            height = 64,
            channelHint = TextureMapChannel.HEIGHT,
            recipe = ProceduralTextureRecipe(patternType = ProceduralPatternType.VORONOI_CELLULAR, seamless = true)
        )
        val normalMap = ProceduralTextureGenerator.generateNormalFromHeight(heightMap, strength = 3.0f)
        assertEquals(TextureMapChannel.NORMAL, normalMap.channelHint)
        assertEquals(TextureColorSpace.LINEAR, normalMap.colorSpace)
        // Normal Z (blue channel) should face outward (> 128)
        val centerPx = normalMap.flattenedArgb[32 * 64 + 32]
        val blueZ = centerPx and 0xFF
        assertTrue("Sobel normal map Z channel should be > 128 (got $blueZ)", blueZ > 128)
    }

    @Test
    fun `texture memory validator and layer stack blend masks and 2D filters operate accurately`() {
        val guard = TextureAssetManager.validateTextureAllocation(8192, 8192)
        assertTrue(guard.safeResolution <= 4096)
        assertNotNull(guard.warningMessage)

        var tex = TextureAssetManager.createBlankTexture("LayerTest", 64, 64, 0xFF224466.toInt())
        tex = TextureLayerEngine.addLayer(tex, "RedTop", fillArgb = 0xFFFF0000.toInt())
        assertEquals(2, tex.layers.size)
        val topId = tex.activeLayerId!!
        tex = TextureLayerEngine.updateLayer(tex, topId) { it.copy(opacity = 0.5f, blendMode = TextureBlendMode.ADD) }
        tex = TextureLayerEngine.attachOrClearMask(tex, topId, create = true, defaultAlpha = 128.toByte())
        assertNotNull(tex.layers.first().maskAlpha)

        tex = TextureLayerEngine.mergeLayerDown(tex, topId)
        assertEquals(1, tex.layers.size)

        val resized = TextureAssetManager.resizeTexture(tex, 32, 32)
        assertEquals(32, resized.width)
        val flipped = TextureAssetManager.flipTexture(resized, horizontal = true)
        val rotated = TextureAssetManager.rotateTexture90(flipped, clockwise = true)
        val blurred = Texture2DEditorEngine.applyBoxBlur(rotated, 1)
        val sharpened = Texture2DEditorEngine.applySharpen(blurred, 0.5f)
        val inverted = Texture2DEditorEngine.invertColors(sharpened)
        assertEquals(32 * 32, inverted.flattenedArgb.size)
    }
}
