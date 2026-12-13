package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.LodTier
import com.heaven.editor.studio.android.engine3d.OfflineReconstructionEngine
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pure JVM tests for the 100% offline Computer Vision & Multi-View 3D Reconstruction engine,
 * 3D symmetry seam welding, auto-orientation diagnostics, and CustomMeshData pipeline integration.
 */
class OfflineReconstructionEngineTest {

    private fun makeSyntheticImage(
        w: Int = 96,
        h: Int = 96,
        bgArgb: Int = 0xFF202024.toInt(),
        fgArgb: Int = 0xFF38BDF8.toInt(),
        pixelInFg: (x: Int, y: Int, w: Int, h: Int) -> Boolean
    ): IntArray {
        val pixels = IntArray(w * h) { bgArgb }
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (pixelInFg(x, y, w, h)) {
                    pixels[y * w + x] = fgArgb
                }
            }
        }
        return pixels
    }

    @Test
    fun `segmentRawImage isolates foreground silhouette and computes tight bounds`() {
        val pixels = makeSyntheticImage(96, 96, fgArgb = 0xFFE63946.toInt()) { x, y, _, _ ->
            val dx = (x - 48) / 20f
            val dy = (y - 48) / 30f
            dx * dx + dy * dy <= 1f
        }
        val slot = ReferenceImageSlot(id = "s1", role = ReferenceViewRole.FRONT, uriString = "mem://front")
        val view = OfflineReconstructionEngine.segmentRawImage(slot, pixels, 96, 96)

        assertTrue("Foreground ratio should be substantial", view.foregroundRatio in 0.10f..0.45f)
        assertTrue("MinX should be near circle left", view.minX in 24..32)
        assertTrue("MaxX should be near circle right", view.maxX in 64..72)
        assertTrue("MinY should be near circle top", view.minY in 14..22)
        assertTrue("MaxY should be near circle bottom", view.maxY in 74..82)
        assertEquals(0xFFE63946L and 0xFFFFFFL, view.averageColorArgb and 0xFFFFFFL)
    }

    @Test
    fun `quick single-image reconstruction produces valid closed mesh with unit normals and vertex colors`() {
        val pixels = makeSyntheticImage(96, 96, fgArgb = 0xFFF4A261.toInt()) { x, y, _, _ ->
            val dx = (x - 48) / 22f
            val dy = (y - 48) / 26f
            dx * dx + dy * dy <= 1f
        }
        val frontView = OfflineReconstructionEngine.segmentRawImage(
            ReferenceImageSlot(id = "f", role = ReferenceViewRole.FRONT, uriString = "mem://f"),
            pixels,
            96,
            96
        )

        val result = OfflineReconstructionEngine.reconstructFromProcessedViews(
            viewsInput = listOf(frontView),
            options = AiCreateOptions(
                mode = AiReconstructionMode.QUICK,
                quality = ReconstructionQuality.FAST,
                smoothingIterations = 2,
                depthThickness = 0.72f
            ),
            cutoutAssetPath = "studio_assets/p1/cutout.png",
            reliefAssetPath = "studio_assets/p1/relief.png"
        )

        val mesh = requireNotNull(result.customMesh)
        assertTrue("Vertex count > 8", mesh.vertexCount > 8)
        assertTrue("Triangle count > 12", mesh.triangleCount > 12)
        assertEquals(mesh.vertices.size, mesh.normals.size)
        assertEquals(mesh.vertices.size, mesh.vertexColors?.size ?: -1)
        assertTrue("Processing time should stay compact (< 1500ms)", result.processingMs < 1500L)

        // Validate indices & unit-length normals
        for (idx in mesh.triangleIndices) {
            val u = idx.toInt() and 0xFFFF
            assertTrue("Triangle index out of bounds: $u / ${mesh.vertexCount}", u < mesh.vertexCount)
        }
        for (i in 0 until mesh.vertexCount) {
            val nx = mesh.normals[i * 3]
            val ny = mesh.normals[i * 3 + 1]
            val nz = mesh.normals[i * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("Vertex normal must be unit length", 1.0f, len, 0.05f)
        }
        assertTrue(result.widthMeters > 0.1f && result.heightMeters > 0.1f && result.depthMeters > 0.1f)
    }

    @Test
    fun `multi-view reconstruction carves visual hull across orthogonal and extra angles`() {
        val frontPx = makeSyntheticImage(96, 96, fgArgb = 0xFF60A5FA.toInt()) { x, y, _, _ ->
            x in 26..70 && y in 18..78
        }
        val sidePx = makeSyntheticImage(96, 96, fgArgb = 0xFF60A5FA.toInt()) { x, y, _, _ ->
            x in 34..62 && y in 18..78
        }
        val topPx = makeSyntheticImage(96, 96, fgArgb = 0xFF60A5FA.toInt()) { x, y, _, _ ->
            x in 26..70 && y in 34..62
        }
        val extraPx = makeSyntheticImage(96, 96, fgArgb = 0xFF60A5FA.toInt()) { x, y, _, _ ->
            x in 28..68 && y in 20..76
        }

        val views = listOf(
            OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("f", ReferenceViewRole.FRONT, "m://f"), frontPx, 96, 96),
            OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("b", ReferenceViewRole.BACK, "m://b"), frontPx, 96, 96),
            OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("l", ReferenceViewRole.LEFT, "m://l"), sidePx, 96, 96),
            OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("r", ReferenceViewRole.RIGHT, "m://r"), sidePx, 96, 96),
            OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("t", ReferenceViewRole.TOP, "m://t"), topPx, 96, 96),
            OfflineReconstructionEngine.segmentRawImage(
                ReferenceImageSlot("e", ReferenceViewRole.EXTRA_ANGLE, "m://e", azimuthDeg = 45f),
                extraPx,
                96,
                96
            )
        )

        val result = OfflineReconstructionEngine.reconstructFromProcessedViews(
            viewsInput = views,
            options = AiCreateOptions(
                mode = AiReconstructionMode.MULTI_VIEW,
                quality = ReconstructionQuality.BALANCED,
                autoSymmetry = true,
                centerAxis = SymmetryAxis3D.X
            )
        )

        val mesh = requireNotNull(result.customMesh)
        assertTrue(mesh.vertexCount > 24)
        assertTrue(mesh.triangleCount > 32)
        assertEquals(6, result.alignmentPreview.viewDiagnostics.size)
        assertTrue(result.depthMeters < result.heightMeters)
    }

    @Test
    fun `auto orientation detects 90-degree sideways view and upside-down back view`() {
        // Tall upright Front asymmetric silhouette (narrow top, wide bottom-left base)
        val frontPx = makeSyntheticImage(96, 96) { x, y, _, _ ->
            val topStem = y in 16..52 && x in 42..56
            val wideBase = y in 53..82 && x in 24..64
            topStem || wideBase
        }
        // Side view accidentally rotated 90 degrees sideways (wide horizontally instead of tall vertically)
        val rotatedSidePx = OfflineReconstructionEngine.applyManualPixelTransform(frontPx, 96, 96, rotateDeg = 90, flipH = false)
        // Back view upside-down (180 deg inverted)
        val invertedBackPx = OfflineReconstructionEngine.applyManualPixelTransform(frontPx, 96, 96, rotateDeg = 180, flipH = false)

        val frontView = OfflineReconstructionEngine.segmentRawImage(ReferenceImageSlot("f", ReferenceViewRole.FRONT, "m://f"), frontPx, 96, 96)
        val sideView = OfflineReconstructionEngine.segmentRawImage(
            ReferenceImageSlot("l", ReferenceViewRole.LEFT, "m://l"),
            rotatedSidePx.first,
            rotatedSidePx.second,
            rotatedSidePx.third
        )
        val backView = OfflineReconstructionEngine.segmentRawImage(
            ReferenceImageSlot("b", ReferenceViewRole.BACK, "m://b"),
            invertedBackPx.first,
            invertedBackPx.second,
            invertedBackPx.third
        )

        val (_, preview) = OfflineReconstructionEngine.alignAndNormalizeViews(
            views = listOf(frontView, sideView, backView),
            autoOrientation = true
        )
        val sideDiag = preview.viewDiagnostics.first { it.slotId == "l" }
        val backDiag = preview.viewDiagnostics.first { it.slotId == "b" }

        assertTrue("Side view should auto-detect 90 or 270 deg rotation (got ${sideDiag.detectedRotationDeg})",
            sideDiag.detectedRotationDeg == 90 || sideDiag.detectedRotationDeg == 270)
        assertEquals("Upside-down Back view should auto-detect 180 deg inversion", 180, backDiag.detectedRotationDeg)
    }

    @Test
    fun `geometric 3D symmetry welds centerline seams without duplicate seam vertices across X, Y, Z axes`() {
        // Wedge crossing x=0, y=0, z=0 slightly skewed so both half-space clip & seam weld execute
        val verts = floatArrayOf(
            -0.5f, 0.0f, 0.4f,   // 0 (left)
            0.8f, 0.0f, 0.4f,    // 1 (right)
            0.0f, 1.0f, 0.4f,    // 2 (centerline top front -> seam on X=0)
            -0.5f, 0.0f, -0.4f,  // 3
            0.8f, 0.0f, -0.4f,   // 4
            0.0f, 1.0f, -0.4f    // 5 (seam on X=0)
        )
        val tris = intArrayOf(
            0, 1, 2,
            5, 4, 3,
            0, 2, 5,
            0, 5, 3,
            1, 4, 5,
            1, 5, 2,
            0, 3, 4,
            0, 4, 1
        )
        val raw = OfflineReconstructionEngine.TempMesh(verts, colors = null, tris = tris)

        SymmetryAxis3D.entries.forEach { axis ->
            val axisIdx = when (axis) {
                SymmetryAxis3D.X -> 0
                SymmetryAxis3D.Y -> 1
                SymmetryAxis3D.Z -> 2
            }
            val sym = OfflineReconstructionEngine.applyGeometricSymmetry3D(
                mesh = raw,
                axis = axis,
                autoSymmetry = true,
                preserveAsymmetricDetails = false
            )
            assertEquals(1.0f, sym.symmetryScore, 1e-4f)
            assertFalse(sym.asymmetricPreserved)

            val finalMesh = OfflineReconstructionEngine.finalizeMeshNormalsAndWires(
                vertices = sym.vertices,
                triangleIndices = sym.triangleIndices,
                vertexColors = sym.vertexColors,
                meshId = "sym_${axis.name}",
                doubleSided = false,
                sourceSummary = "test",
                symmetryAxis = axis.label,
                symmetryScore = sym.symmetryScore
            )

            // Verify zero duplicate seam vertices on centerline plane coord[axis] == 0
            val seamCoords = HashSet<String>()
            for (v in 0 until finalMesh.vertexCount) {
                val cx = finalMesh.vertices[v * 3]
                val cy = finalMesh.vertices[v * 3 + 1]
                val cz = finalMesh.vertices[v * 3 + 2]
                val coord = when (axisIdx) {
                    0 -> cx; 1 -> cy; else -> cz
                }
                if (abs(coord) < 1e-4f) {
                    val key = "${(cx * 100f).toInt()},${(cy * 100f).toInt()},${(cz * 100f).toInt()}"
                    assertTrue("Duplicate seam vertex detected on $axis axis at $key", seamCoords.add(key))
                }
            }
        }
    }

    @Test
    fun `PrimitiveMeshGenerator builds LOD0 to LOD3 and estimates bounding radius for custom AI mesh`() {
        val pixels = makeSyntheticImage(80, 80) { x, y, _, _ ->
            (x - 40) * (x - 40) + (y - 40) * (y - 40) <= 22 * 22
        }
        val view = OfflineReconstructionEngine.segmentRawImage(
            ReferenceImageSlot("p", ReferenceViewRole.FRONT, "m://p"),
            pixels,
            80,
            80
        )
        val aiRes = OfflineReconstructionEngine.reconstructFromProcessedViews(
            viewsInput = listOf(view),
            options = AiCreateOptions(mode = AiReconstructionMode.QUICK, quality = ReconstructionQuality.FAST)
        )
        val obj = SceneObject3D(
            id = "ai_obj_1",
            name = "Quick AI Mesh",
            kind = ObjectKind3D.MESH,
            primitiveType = null,
            customMesh = aiRes.customMesh,
            modifiers = listOf(Modifier3D("m_mir", ModifierType.MIRROR, enabled = true, axis = "X"))
        )

        val lod0 = PrimitiveMeshGenerator.generateForObject(obj, lodTier = LodTier.LOD0_HIGH)
        val lod3 = PrimitiveMeshGenerator.generateForObject(obj, lodTier = LodTier.LOD3_PROXY_BOX)
        assertTrue(lod0.vertexCount > 0)
        assertNotNull(lod0.vertexColors)
        assertTrue("LOD3 proxy should reduce triangle count", lod3.triangleIndices.size < lod0.triangleIndices.size)

        val radius = PrimitiveMeshGenerator.estimateBoundingRadius(obj)
        assertTrue("Bounding radius ($radius) should reflect actual custom mesh extent", radius > 0.25f)
    }
}
