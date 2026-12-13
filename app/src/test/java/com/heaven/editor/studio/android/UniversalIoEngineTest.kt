package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.data.local.ExportFormatsCatalog
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import com.heaven.editor.studio.android.engine3d.textures.PngEncoderPure
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs2d.RasterHdrPsdCodec
import com.heaven.editor.studio.android.io.codecs2d.SvgAiGifCodec
import com.heaven.editor.studio.android.io.codecs2d.Universal2DEngine
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import com.heaven.editor.studio.android.io.media.MediaAndArchiveEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UniversalIoEngineTest {

    private fun sampleScene3D(): UniversalScene3D {
        val positions = floatArrayOf(
            0f, 0f, 0f,
            1f, 0f, 0f,
            0f, 1f, 0f
        )
        val normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f
        )
        val uvs = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f
        )
        val colors = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )
        val mesh = UniversalMesh(
            id = "m0",
            name = "SampleTri",
            positions = positions,
            normals = normals,
            uvs = uvs,
            colors = colors,
            indices = intArrayOf(0, 1, 2),
            materialIndex = 0
        )
        val mat = UniversalMaterial(
            id = "mat0",
            name = "HeroMat",
            baseColorRgba = floatArrayOf(0.8f, 0.3f, 0.2f, 1f),
            metallic = 0.25f,
            roughness = 0.4f
        )
        val node = UniversalNode3D(
            id = "node0",
            name = "SampleNode",
            meshIndices = listOf(0),
            translation = doubleArrayOf(1.0, 2.0, 3.0)
        )
        val anim = UniversalAnimationClip(
            id = "clip0",
            name = "Bounce",
            durationSec = 1.0f,
            tracks = listOf(
                UniversalKeyframeTrack(
                    targetNodeId = "node0",
                    property = "translation",
                    timesSec = floatArrayOf(0f, 1f),
                    values = floatArrayOf(1f, 2f, 3f, 2f, 4f, 3f),
                    componentsPerSample = 3
                )
            )
        )
        return UniversalScene3D(
            sourceFormat = FileFormatId.HSTUDIO,
            name = "TestScene",
            meshes = listOf(mesh),
            materials = listOf(mat),
            nodes = listOf(node),
            animations = listOf(anim)
        )
    }

    private fun sampleRaster2x2(): UniversalRasterImage {
        val pixels = intArrayOf(
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
            0xFF0000FF.toInt(), 0x80FFFFFF.toInt()
        )
        return UniversalRasterImage(2, 2, pixels, hasAlpha = true, dpiX = 144, dpiY = 144)
    }

    @Test
    fun `file detection identifies magic signatures even with mismatched extension`() {
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
        val detectedPng = FileDetectionEngine.detect("mystery.dat", pngHeader)
        assertEquals(FileFormatId.PNG, detectedPng.format)
        assertEquals(IoAssetCategory.IMAGE_2D, detectedPng.category)

        val psdMagic = "8BPS\u0000\u0001".toByteArray(Charsets.US_ASCII) + ByteArray(20)
        assertEquals(FileFormatId.PSD, FileDetectionEngine.detect("art.bin", psdMagic).format)

        val exrMagic = byteArrayOf(0x76, 0x2F, 0x31, 0x01, 2, 0, 0, 0)
        assertEquals(FileFormatId.EXR, FileDetectionEngine.detect("shot.exr", exrMagic).format)

        val hdrMagic = "#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y 1 +X 1\n".toByteArray(Charsets.US_ASCII)
        assertEquals(FileFormatId.HDR, FileDetectionEngine.detect("env.hdr", hdrMagic).format)
    }

    @Test
    fun `universal 3D codecs round trip all full read-write formats`() {
        val scene = sampleScene3D()
        val formats = listOf(
            FileFormatId.OBJ,
            FileFormatId.STL,
            FileFormatId.PLY,
            FileFormatId.GLB,
            FileFormatId.GLTF,
            FileFormatId.VRM,
            FileFormatId.DAE,
            FileFormatId.X3D,
            FileFormatId.AMF,
            FileFormatId.FMT_3MF,
            FileFormatId.FMT_3DS,
            FileFormatId.FBX,
            FileFormatId.USDA,
            FileFormatId.USDZ
        )

        for (fmt in formats) {
            val out = Universal3DEngine.exportScene3D(scene, fmt, "roundtrip_model", ExportOptions3D())
            assertTrue("${fmt.label} export bytes non-empty", out.primaryBytes.isNotEmpty())

            val opts = ImportOptions(siblingFiles = out.companionFiles, autoCenterAndScale3D = false)
            val decoded = UniversalFileEngine.inspectAndDecode(
                fileName = out.primaryFileName,
                bytes = out.primaryBytes,
                options = opts
            )
            assertTrue("${fmt.label} should validate cleanly (${decoded.validation.errors})", decoded.validation.isValid)
            val importedPayload = decoded.payload as? UniversalImportPayload.Scene3D
            assertNotNull("${fmt.label} should decode into Scene3D", importedPayload)
            val reScene = importedPayload!!.scene
            assertTrue("${fmt.label} mesh count >= 1", reScene.meshes.isNotEmpty())
            assertTrue("${fmt.label} triangle count >= 1", reScene.totalTriangles >= 1)

            if (fmt == FileFormatId.OBJ) {
                assertTrue("OBJ with materials should emit companion .mtl", out.companionFiles.keys.any { it.endsWith(".mtl") })
                assertTrue("OBJ should preserve UVs", reScene.meshes.first().uvs != null)
            }
            if (fmt == FileFormatId.GLB || fmt == FileFormatId.GLTF || fmt == FileFormatId.FBX || fmt == FileFormatId.DAE) {
                assertTrue("${fmt.label} preserves animation clip or hierarchy", reScene.nodes.isNotEmpty())
            }
        }
    }

    @Test
    fun `universal 3D partial inspectors handle USDC STEP IGES and BLEND safely`() {
        val stepData = """
            ISO-10303-21;
            HEADER;
            FILE_NAME('bracket.step','2026-01-01',('Author'),('Org'),'','','');
            ENDSEC;
            DATA;
            #1=CARTESIAN_POINT('p1',(0.0,0.0,0.0));
            #2=CARTESIAN_POINT('p2',(10.0,0.0,0.0));
            #3=CARTESIAN_POINT('p3',(0.0,10.0,0.0));
            ENDSEC;
            END-ISO-10303-21;
        """.trimIndent().toByteArray(Charsets.US_ASCII)

        val stepRes = UniversalFileEngine.inspectAndDecode("bracket.step", stepData)
        assertTrue(stepRes.validation.isValid)
        val stepScene = (stepRes.payload as UniversalImportPayload.Scene3D).scene
        assertTrue(stepScene.isPartialRepresentation)
        assertEquals("3", stepScene.metadata["cartesianPoints"])
        assertEquals(8, stepScene.totalVertices)

        val blendHeader = "BLENDER-v306".toByteArray(Charsets.US_ASCII) + ByteArray(32)
        val blendRes = UniversalFileEngine.inspectAndDecode("hero.blend", blendHeader)
        assertTrue(blendRes.validation.isValid)
        val blendScene = (blendRes.payload as UniversalImportPayload.Scene3D).scene
        assertTrue(blendScene.isPartialRepresentation)
        assertEquals("306", blendScene.metadata["blenderVersion"])

        val usdcHeader = "PXR-USDC".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 8, 0, 0) + ByteArray(28)
        val usdcRes = UniversalFileEngine.inspectAndDecode("stage.usdc", usdcHeader)
        assertTrue(usdcRes.validation.isValid)
        val usdcScene = (usdcRes.payload as UniversalImportPayload.Scene3D).scene
        assertTrue(usdcScene.isPartialRepresentation)
        assertEquals("0.8.0", usdcScene.metadata["crateVersion"])

        val igesLine = "                                                                        D      1\n"
        val igesRes = UniversalFileEngine.inspectAndDecode("part.igs", igesLine.toByteArray(Charsets.US_ASCII))
        assertTrue(igesRes.validation.isValid)
        val igesScene = (igesRes.payload as UniversalImportPayload.Scene3D).scene
        assertTrue(igesScene.isPartialRepresentation)
        assertEquals("1", igesScene.metadata["directoryLines"])
    }

    @Test
    fun `universal 2D codecs round trip BMP ICO TIFF HDR EXR PSD SVG and animated GIF`() {
        val img = sampleRaster2x2()

        // BMP
        val bmpBytes = RasterHdrPsdCodec.encodeBmp(img)
        val bmpDecoded = RasterHdrPsdCodec.decodeBmp(bmpBytes)
        assertEquals(2, bmpDecoded.width)
        assertEquals(2, bmpDecoded.height)

        // TIFF
        val tiffBytes = RasterHdrPsdCodec.encodeTiff(img)
        val tiffDecoded = RasterHdrPsdCodec.decodeTiff(tiffBytes)
        assertEquals(2, tiffDecoded.width)
        assertEquals(2, tiffDecoded.height)

        // HDR RGBE
        val hdrBytes = RasterHdrPsdCodec.encodeHdr(img)
        val hdrDecoded = RasterHdrPsdCodec.decodeHdr(hdrBytes)
        assertEquals(2, hdrDecoded.width)
        assertEquals(2, hdrDecoded.height)

        // EXR
        val exrBytes = RasterHdrPsdCodec.encodeExr(img)
        val exrDecoded = RasterHdrPsdCodec.decodeExr(exrBytes)
        assertEquals(2, exrDecoded.width)
        assertEquals(2, exrDecoded.height)

        // ICO (DIB / BMP payload fallback)
        val icoBytes = RasterHdrPsdCodec.encodeIco(img, pngBytes = null)
        val icoDecoded = RasterHdrPsdCodec.decodeIco(icoBytes)
        assertEquals(2, icoDecoded.width)
        assertEquals(2, icoDecoded.height)

        // PSD layered round-trip
        val psdDoc = UniversalDocument2D(
            sourceFormat = FileFormatId.PSD,
            name = "LayeredArt",
            width = 2,
            height = 2,
            frames = listOf(
                UniversalFrame2D(
                    "f1", "Frame 1",
                    layers = listOf(
                        UniversalLayer2D("l1", "Background", true, 1f, raster = img),
                        UniversalLayer2D("l2", "Highlights", false, 0.5f, raster = img)
                    )
                )
            )
        )
        val psdBytes = RasterHdrPsdCodec.encodePsd(psdDoc)
        val psdDecoded = RasterHdrPsdCodec.decodePsd(psdBytes, "layered.psd")
        assertEquals(2, psdDecoded.frames.first().layers.size)
        assertEquals("Background", psdDecoded.frames.first().layers[0].name)
        assertEquals("Highlights", psdDecoded.frames.first().layers[1].name)

        // Animated GIF 2-frame round-trip -> maps to ANIMATION_2D
        val gifBytes = SvgAiGifCodec.encodeAnimatedGif(listOf(img to 120, img to 250))
        val gifDoc = SvgAiGifCodec.decodeGif(gifBytes, "loop.gif")
        assertEquals(2, gifDoc.frames.size)
        val gifProject = Universal2DEngine.toProjectDocument(gifDoc, "LoopGif") { k, _ -> "$k.png" }
        assertEquals(ProjectType.ANIMATION_2D, gifProject.metadata.type)
        assertEquals(2, gifProject.state2D.frames.size)

        // SVG vector preservation without forced rasterization
        val svgText = """
            <svg xmlns="http://www.w3.org/2000/svg" width="800" height="600">
              <rect x="10" y="20" width="150" height="80" fill="#38BDF8" stroke="#FFFFFF" stroke-width="2"/>
              <circle cx="300" cy="200" r="50" fill="#F43F5E"/>
              <path d="M 10 10 L 90 10 L 50 80 Z" fill="#22C55E"/>
              <text x="40" y="120" font-size="24" fill="#FFFFFF">HEAVEN STUDIO</text>
            </svg>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val svgRes = UniversalFileEngine.inspectAndDecode("logo.svg", svgText)
        assertTrue(svgRes.validation.isValid)
        val svgDoc2D = (svgRes.payload as UniversalImportPayload.Doc2D).document
        val svgProject = Universal2DEngine.toProjectDocument(svgDoc2D, "LogoVec") { k, _ -> "$k.png" }
        val layer1 = svgProject.state2D.frames.first().layers.first()
        assertTrue("SVG should produce vector shapes without rasterizing", layer1.shapes.size >= 2)
        assertTrue("SVG should preserve vector paths", layer1.paths.isNotEmpty())
        assertTrue("SVG should preserve text elements", layer1.texts.any { it.text.contains("HEAVEN STUDIO") })
        assertTrue("SVG layer should contain zero forced raster images", layer1.images.isEmpty())

        val reExportSvg = Universal2DEngine.export2D(svgProject, FileFormatId.SVG, "logo_out")
        val svgOutStr = String(reExportSvg.primaryBytes, Charsets.UTF_8)
        assertTrue(svgOutStr.contains("<svg"))
        assertTrue(svgOutStr.contains("HEAVEN STUDIO"))
    }

    @Test
    fun `media archive inspection blocks zip slip and resolves companion obj mtl dependencies`() {
        val maliciousBaos = ByteArrayOutputStream()
        ZipOutputStream(maliciousBaos).use { zos ->
            zos.putNextEntry(ZipEntry("../../etc/passwd"))
            zos.write("root:x:0:0".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("models/cube.obj"))
            zos.write("v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".toByteArray())
            zos.closeEntry()
        }

        val maliciousRes = UniversalFileEngine.inspectAndDecode("evil_pack.zip", maliciousBaos.toByteArray())
        assertFalse("Zip containing traversal path must be rejected", maliciousRes.validation.isValid)
        assertNull("Rejected zip must not yield unpacked payload", maliciousRes.payload)
        assertTrue(maliciousRes.validation.errors.any { it.contains("traversal", ignoreCase = true) })

        val cleanBaos = ByteArrayOutputStream()
        ZipOutputStream(cleanBaos).use { zos ->
            zos.putNextEntry(ZipEntry("models/cube.mtl"))
            zos.write("newmtl Clay\nKd 0.8 0.2 0.2\n".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("models/cube.obj"))
            zos.write("mtllib cube.mtl\nusemtl Clay\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".toByteArray())
            zos.closeEntry()
        }

        val cleanRes = UniversalFileEngine.inspectAndDecode("asset_pack.zip", cleanBaos.toByteArray())
        assertTrue(cleanRes.validation.isValid)
        val archivePayload = cleanRes.payload as UniversalImportPayload.Archive
        val nestedObj = archivePayload.nestedAssets.firstOrNull { it.detected.format == FileFormatId.OBJ }
        assertNotNull("OBJ inside clean ZIP should be decoded with companion MTL", nestedObj)
        assertTrue(nestedObj!!.validation.missingDependencies.isEmpty())
    }

    @Test
    fun `wav and mp4 and text files are categorized properly rather than forced into 3D`() {
        // Minimal 44-byte WAV header + 4 sample bytes (16-bit mono 44100Hz)
        val wavBuf = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
        wavBuf.put("RIFF".toByteArray(Charsets.US_ASCII))
        wavBuf.putInt(40)
        wavBuf.put("WAVE".toByteArray(Charsets.US_ASCII))
        wavBuf.put("fmt ".toByteArray(Charsets.US_ASCII))
        wavBuf.putInt(16)
        wavBuf.putShort(1) // PCM
        wavBuf.putShort(1) // mono
        wavBuf.putInt(44100)
        wavBuf.putInt(88200)
        wavBuf.putShort(2)
        wavBuf.putShort(16)
        wavBuf.put("data".toByteArray(Charsets.US_ASCII))
        wavBuf.putInt(4)
        wavBuf.putInt(0)

        val wavRes = UniversalFileEngine.inspectAndDecode("click.wav", wavBuf.array())
        assertTrue(wavRes.validation.isValid)
        assertEquals(IoAssetCategory.AUDIO, wavRes.detected.category)
        val wavMedia = (wavRes.payload as UniversalImportPayload.Media).info
        assertEquals(44100, wavMedia.sampleRateHz)

        val jsonRes = UniversalFileEngine.inspectAndDecode("config.json", """{"hello":"world","count":3}""".toByteArray())
        assertTrue(jsonRes.validation.isValid)
        assertEquals(IoAssetCategory.DATA_TEXT, jsonRes.detected.category)

        val projectDoc = ProjectDocument(
            metadata = ProjectMetadata("p1", "RoundTripProj", ProjectType.MODELING_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(objects = listOf(SceneObject3D("o1", "Cube", ObjectKind3D.MESH, PrimitiveType.CUBE)))
        )
        val rawHstudioJson = """{"format":"heaven_studio_project","schemaVersion":1,"metadata":{"id":"p1","name":"RoundTripProj"}}"""
        val hstudioRes = UniversalFileEngine.inspectAndDecode(
            fileName = "demo.hstudio",
            bytes = rawHstudioJson.toByteArray(),
            projectDecoder = { _ -> projectDoc }
        )
        assertTrue(hstudioRes.validation.isValid)
        assertEquals(IoAssetCategory.PROJECT, hstudioRes.detected.category)
    }

    @Test
    fun `job manager handles async progress and cancellation cleanly`() = runBlocking {
        val manager = ImportExportJobManager(this)
        val id = manager.submitJob("LongExport", isExport = true, format = FileFormatId.GLB) { report ->
            report(0.3f, "Working...")
            delay(5000)
        }
        delay(50)
        manager.cancelJob(id)
        delay(50)
        val job = manager.jobs.value.first { it.jobId == id }
        assertEquals(IoJobState.CANCELLED, job.state)
    }

    private fun richRiggedTexturedScene3D(): UniversalScene3D {
        val pngBytes = PngEncoderPure.encodeArgbToPng(
            2,
            2,
            intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFFFF.toInt())
        )
        val tex = UniversalTexture(
            id = "tex_hero_diff",
            name = "hero_diffuse.png",
            mimeType = "image/png",
            width = 2,
            height = 2,
            encodedBytes = pngBytes
        )
        val mat = UniversalMaterial(
            id = "mat_hero",
            name = "HeroPbrMat",
            baseColorRgba = floatArrayOf(0.85f, 0.45f, 0.25f, 1.0f),
            metallic = 0.65f,
            roughness = 0.35f,
            emissionRgb = floatArrayOf(0.1f, 0.2f, 0.3f),
            clearcoat = 0.5f,
            ior = 1.45f,
            baseColorTextureId = "tex_hero_diff"
        )
        val mesh = UniversalMesh(
            id = "mesh_hero",
            name = "HeroBody",
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f
            ),
            uvs = floatArrayOf(
                0f, 0f,
                1f, 0f,
                0f, 1f
            ),
            indices = intArrayOf(0, 1, 2),
            materialIndex = 0,
            jointIndices = intArrayOf(
                0, 0, 0, 0,
                1, 0, 0, 0,
                1, 0, 0, 0
            ),
            jointWeights = floatArrayOf(
                1f, 0f, 0f, 0f,
                0.5f, 0.5f, 0f, 0f,
                0f, 1f, 0f, 0f
            )
        )
        val rootNode = UniversalNode3D(
            id = "root_arm_node",
            name = "RootGroup",
            parentId = null,
            translation = doubleArrayOf(1.5, 2.5, -0.5),
            rotationEulerDeg = floatArrayOf(0f, 45f, 0f),
            scale = doubleArrayOf(1.2, 1.2, 1.2)
        )
        val childMeshNode = UniversalNode3D(
            id = "mesh_node_0",
            name = "HeroMeshNode",
            parentId = "root_arm_node",
            meshIndices = listOf(0),
            skinIndex = 0,
            translation = doubleArrayOf(0.0, 0.5, 0.0)
        )
        val j0 = UniversalNode3D(
            id = "joint_0",
            name = "Hips",
            parentId = null,
            translation = doubleArrayOf(0.0, 0.0, 0.0),
            extraAttributes = mapOf("isJoint" to "true")
        )
        val j1 = UniversalNode3D(
            id = "joint_1",
            name = "Spine",
            parentId = "joint_0",
            translation = doubleArrayOf(0.0, 1.0, 0.0),
            extraAttributes = mapOf("isJoint" to "true")
        )
        val skin = UniversalSkin(
            id = "skin_0",
            name = "HeroRig",
            jointNames = listOf("Hips", "Spine"),
            parentJointIndices = listOf(-1, 0),
            jointNodeIds = listOf("joint_0", "joint_1"),
            inverseBindMatrices = floatArrayOf(
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f,
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 1f
            )
        )
        val q0 = InterpolationEngine.eulerDegToQuat(0f, 0f, 0f)
        val q1 = InterpolationEngine.eulerDegToQuat(0f, 90f, 0f)
        val clip = UniversalAnimationClip(
            id = "clip_walk",
            name = "WalkCycle",
            durationSec = 1.0f,
            tracks = listOf(
                UniversalKeyframeTrack(
                    targetNodeId = "root_arm_node",
                    property = "translation",
                    timesSec = floatArrayOf(0f, 1f),
                    values = floatArrayOf(1.5f, 2.5f, -0.5f, 3.5f, 2.5f, -0.5f),
                    componentsPerSample = 3,
                    interpolation = "LINEAR"
                ),
                UniversalKeyframeTrack(
                    targetNodeId = "root_arm_node",
                    property = "rotation",
                    timesSec = floatArrayOf(0f, 1f),
                    values = floatArrayOf(q0.x, q0.y, q0.z, q0.w, q1.x, q1.y, q1.z, q1.w),
                    componentsPerSample = 4,
                    interpolation = "STEP"
                ),
                UniversalKeyframeTrack(
                    targetNodeId = "joint_1",
                    property = "rotation",
                    timesSec = floatArrayOf(0f, 1f),
                    values = floatArrayOf(q0.x, q0.y, q0.z, q0.w, q1.x, q1.y, q1.z, q1.w),
                    componentsPerSample = 4,
                    interpolation = "LINEAR"
                )
            )
        )
        return UniversalScene3D(
            sourceFormat = FileFormatId.HSTUDIO,
            name = "RichHero",
            meshes = listOf(mesh),
            materials = listOf(mat),
            textures = listOf(tex),
            nodes = listOf(rootNode, childMeshNode, j0, j1),
            skins = listOf(skin),
            animations = listOf(clip)
        )
    }

    @Test
    fun `FBX ASCII round-trips materials companion textures hierarchy transforms rigging and animation curves`() {
        val scene = richRiggedTexturedScene3D()
        val out = Universal3DEngine.exportScene3D(scene, FileFormatId.FBX, "hero_fbx", ExportOptions3D())
        assertTrue("FBX export should emit companion texture", out.companionFiles.keys.any { it.contains("textures/") })
        val fbxText = String(out.primaryBytes, Charsets.UTF_8)
        assertTrue(fbxText.contains("Material:"))
        assertTrue(fbxText.contains("Texture:"))
        assertTrue(fbxText.contains("AnimationCurveNode:"))
        assertTrue(fbxText.contains("KeyAttrFlags:"))

        val re = Universal3DEngine.importScene3D(
            FileFormatId.FBX,
            out.primaryBytes,
            out.primaryFileName,
            ImportOptions(siblingFiles = out.companionFiles, autoCenterAndScale3D = false)
        )
        assertEquals(1, re.meshes.size)
        val m = re.meshes.first()
        assertNotNull("FBX preserves normals", m.normals)
        assertNotNull("FBX preserves UVs", m.uvs)
        assertNotNull("FBX preserves skin weights", m.jointWeights)
        assertTrue("FBX preserves material", re.materials.isNotEmpty())
        assertEquals("HeroPbrMat", re.materials.first().name)
        assertTrue("FBX preserves companion texture", re.textures.isNotEmpty())
        assertTrue("FBX binds material to mesh", m.materialIndex == 0)
        assertTrue("FBX preserves skin", re.skins.isNotEmpty())
        assertTrue("FBX preserves parented node hierarchy", re.nodes.any { it.parentId != null })
        assertTrue("FBX preserves animation tracks", re.animations.firstOrNull()?.tracks?.isNotEmpty() == true)
        assertTrue(
            "FBX preserves STEP keyframe interpolation flag",
            re.animations.first().tracks.any { it.interpolation == "STEP" }
        )

        // Export with includeRigging = false strips skin & joints cleanly
        val noRigOut = Universal3DEngine.exportScene3D(
            scene,
            FileFormatId.FBX,
            "hero_norig",
            ExportOptions3D(includeRigging = false)
        )
        val noRigRe = Universal3DEngine.importScene3D(
            FileFormatId.FBX,
            noRigOut.primaryBytes,
            noRigOut.primaryFileName,
            ImportOptions(siblingFiles = noRigOut.companionFiles)
        )
        assertTrue("includeRigging=false removes skins", noRigRe.skins.isEmpty())
        assertNull("includeRigging=false removes jointWeights", noRigRe.meshes.first().jointWeights)
    }

    @Test
    fun `FBX Binary parses geometry normals UVs and scopes metadata honestly`() {
        // Construct a minimal valid Kaydara Binary FBX 7.4 node tree (13 + 12 = 25-byte node header layout)
        fun writePropDoubleArray(buf: ByteArrayOutputStream, vals: DoubleArray) {
            buf.write('d'.code)
            val hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putInt(vals.size)
            hdr.putInt(0) // encoding = uncompressed
            hdr.putInt(vals.size * 8)
            buf.write(hdr.array())
            val data = ByteBuffer.allocate(vals.size * 8).order(ByteOrder.LITTLE_ENDIAN)
            vals.forEach { data.putDouble(it) }
            buf.write(data.array())
        }
        fun writePropIntArray(buf: ByteArrayOutputStream, vals: IntArray) {
            buf.write('i'.code)
            val hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putInt(vals.size)
            hdr.putInt(0)
            hdr.putInt(vals.size * 4)
            buf.write(hdr.array())
            val data = ByteBuffer.allocate(vals.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            vals.forEach { data.putInt(it) }
            buf.write(data.array())
        }
        fun buildNode(name: String, propBytes: ByteArray, childrenBytes: ByteArray = ByteArray(0), startOffset: Int): ByteArray {
            val nameBytes = name.toByteArray(Charsets.US_ASCII)
            val totalSize = 13 + nameBytes.size + propBytes.size + childrenBytes.size
            val endOffset = startOffset + totalSize
            val out = ByteArrayOutputStream()
            val hdr = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putInt(endOffset)
            hdr.putInt(if (propBytes.isNotEmpty()) 1 else 0)
            hdr.putInt(propBytes.size)
            hdr.put(nameBytes.size.toByte())
            out.write(hdr.array())
            out.write(nameBytes)
            out.write(propBytes)
            out.write(childrenBytes)
            return out.toByteArray()
        }

        // Start after 27-byte FBX header
        val baseOff = 27
        val vProp = ByteArrayOutputStream().apply { writePropDoubleArray(this, doubleArrayOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)) }.toByteArray()
        val iProp = ByteArrayOutputStream().apply { writePropIntArray(this, intArrayOf(0, 1, -3)) }.toByteArray()
        val nProp = ByteArrayOutputStream().apply { writePropDoubleArray(this, doubleArrayOf(0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0)) }.toByteArray()

        // Objects -> Geometry -> Vertices, PolygonVertexIndex, LayerElementNormal -> Normals
        // Build bottom-up by first calculating children at cursor
        val objHeaderSize = 13 + "Objects".length
        val geomHeaderSize = 13 + "Geometry".length
        var cur = baseOff + objHeaderSize + geomHeaderSize
        val vNode = buildNode("Vertices", vProp, startOffset = cur); cur += vNode.size
        val iNode = buildNode("PolygonVertexIndex", iProp, startOffset = cur); cur += iNode.size
        val lenHdrSize = 13 + "LayerElementNormal".length
        val nNode = buildNode("Normals", nProp, startOffset = cur + lenHdrSize); val lenChildren = nNode + ByteArray(13)
        val lenNode = buildNode("LayerElementNormal", ByteArray(0), lenChildren, startOffset = cur); cur += lenNode.size
        val geomChildren = vNode + iNode + lenNode + ByteArray(13)
        val geomNode = buildNode("Geometry", ByteArray(0), geomChildren, startOffset = baseOff + objHeaderSize)
        val objChildren = geomNode + ByteArray(13)
        val objNode = buildNode("Objects", ByteArray(0), objChildren, startOffset = baseOff)

        val fbxBin = ByteArrayOutputStream().apply {
            write("Kaydara FBX Binary  \u0000".toByteArray(Charsets.US_ASCII))
            write(0x1A); write(0x00)
            val ver = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(7400).array()
            write(ver)
            write(objNode)
            write(ByteArray(13)) // root sentinel
        }.toByteArray()

        val decoded = Universal3DEngine.importScene3D(FileFormatId.FBX, fbxBin, "binary_tri.fbx")
        assertEquals(1, decoded.meshes.size)
        assertEquals(3, decoded.meshes.first().vertexCount)
        assertNotNull("Binary FBX extracts normals when present", decoded.meshes.first().normals)
        assertTrue(decoded.metadata["variant"]?.contains("Binary") == true)
        assertEquals("Geometry, Normals, UVs", decoded.metadata["binarySupportedFeatures"])
    }

    @Test
    fun `COLLADA DAE round-trips images effects materials bindings normals hierarchy and animations`() {
        val scene = richRiggedTexturedScene3D()
        val out = Universal3DEngine.exportScene3D(scene, FileFormatId.DAE, "hero_dae", ExportOptions3D())
        val xml = String(out.primaryBytes, Charsets.UTF_8)
        assertTrue(xml.contains("<library_images>"))
        assertTrue(xml.contains("<library_effects>"))
        assertTrue(xml.contains("<library_materials>"))
        assertTrue(xml.contains("<library_animations>"))
        assertTrue(out.companionFiles.keys.any { it.contains("textures/") })

        val re = Universal3DEngine.importScene3D(
            FileFormatId.DAE,
            out.primaryBytes,
            out.primaryFileName,
            ImportOptions(siblingFiles = out.companionFiles, autoCenterAndScale3D = false)
        )
        assertEquals(1, re.meshes.size)
        val m = re.meshes.first()
        assertNotNull("DAE preserves vertex normals", m.normals)
        assertNotNull("DAE preserves UVs", m.uvs)
        assertTrue("DAE preserves material", re.materials.isNotEmpty())
        assertNotNull("DAE resolves diffuse texture", re.materials.first().baseColorTextureId)
        assertTrue("DAE preserves companion texture", re.textures.isNotEmpty())
        assertTrue("DAE preserves node hierarchy", re.nodes.any { it.parentId != null })
        assertTrue("DAE preserves animation tracks", re.animations.firstOrNull()?.tracks?.isNotEmpty() == true)
    }

    @Test
    fun `USDA and USDZ round-trip UsdPreviewSurface textures Xform hierarchy timeSamples and 64-byte ZIP alignment`() {
        val scene = richRiggedTexturedScene3D()

        // 1. USDA round-trip
        val usdaOut = Universal3DEngine.exportScene3D(scene, FileFormatId.USDA, "hero_usd", ExportOptions3D())
        val usdaText = String(usdaOut.primaryBytes, Charsets.UTF_8)
        assertTrue(usdaText.contains("UsdPreviewSurface"))
        assertTrue(usdaText.contains("UsdUVTexture"))
        assertTrue(usdaText.contains("normal3f[] normals"))
        assertTrue(usdaText.contains(".timeSamples"))
        assertTrue(usdaText.contains("SkelAnimation"))
        assertTrue(usdaOut.companionFiles.keys.any { it.contains("textures/") })

        val reUsda = Universal3DEngine.importScene3D(
            FileFormatId.USDA,
            usdaOut.primaryBytes,
            usdaOut.primaryFileName,
            ImportOptions(siblingFiles = usdaOut.companionFiles, autoCenterAndScale3D = false)
        )
        assertEquals(1, reUsda.meshes.size)
        val um = reUsda.meshes.first()
        assertNotNull("USDA preserves normals", um.normals)
        assertNotNull("USDA preserves UVs", um.uvs)
        assertTrue("USDA preserves material", reUsda.materials.isNotEmpty())
        assertNotNull("USDA binds material", um.materialIndex)
        assertNotNull("USDA resolves diffuse texture", reUsda.materials.first().baseColorTextureId)
        assertTrue("USDA preserves parent hierarchy", reUsda.nodes.any { it.parentId != null })
        assertTrue("USDA preserves animation clips", reUsda.animations.firstOrNull()?.tracks?.isNotEmpty() == true)
        assertTrue("USDA preserves skeleton skin", reUsda.skins.isNotEmpty())

        // 2. USDZ packaging + 64-byte payload alignment check
        val usdzOut = Universal3DEngine.exportScene3D(scene, FileFormatId.USDZ, "hero_ar", ExportOptions3D())
        assertTrue("USDZ bundles everything inside archive", usdzOut.companionFiles.isEmpty())
        val bytes = usdzOut.primaryBytes
        var entryHeadersFound = 0
        var idx = 0
        while (idx + 30 <= bytes.size) {
            // Local file header signature 0x04034b50 = PK\x03\x04
            if (bytes[idx] == 0x50.toByte() && bytes[idx + 1] == 0x4B.toByte() &&
                bytes[idx + 2] == 0x03.toByte() && bytes[idx + 3] == 0x04.toByte()
            ) {
                val method = (bytes[idx + 8].toInt() and 0xFF) or ((bytes[idx + 9].toInt() and 0xFF) shl 8)
                assertEquals("USDZ entry must be STORED (uncompressed)", 0, method)
                val compSize = ByteBuffer.wrap(bytes, idx + 18, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val nameLen = (bytes[idx + 26].toInt() and 0xFF) or ((bytes[idx + 27].toInt() and 0xFF) shl 8)
                val extraLen = (bytes[idx + 28].toInt() and 0xFF) or ((bytes[idx + 29].toInt() and 0xFF) shl 8)
                val payloadOffset = idx + 30 + nameLen + extraLen
                assertEquals("USDZ entry payload at offset $payloadOffset must be 64-byte aligned", 0, payloadOffset % 64)
                entryHeadersFound++
                idx = payloadOffset + compSize
            } else {
                idx++
            }
        }
        assertTrue("USDZ should contain at least 2 entries (.usda + texture)", entryHeadersFound >= 2)

        val reUsdz = Universal3DEngine.importScene3D(FileFormatId.USDZ, usdzOut.primaryBytes, usdzOut.primaryFileName)
        assertEquals(1, reUsdz.meshes.size)
        assertTrue("USDZ preserves embedded textures", reUsdz.textures.isNotEmpty())
        assertTrue("USDZ resolves materials", reUsdz.materials.isNotEmpty())
    }

    @Test
    fun `3DS round-trips materials companion textures face material groups UVs and smooth normals`() {
        val scene = richRiggedTexturedScene3D()
        val out = Universal3DEngine.exportScene3D(scene, FileFormatId.FMT_3DS, "hero_3ds", ExportOptions3D())
        assertTrue("3DS emits DOS-safe companion texture", out.companionFiles.isNotEmpty())

        val re = Universal3DEngine.importScene3D(
            FileFormatId.FMT_3DS,
            out.primaryBytes,
            out.primaryFileName,
            ImportOptions(siblingFiles = out.companionFiles, autoCenterAndScale3D = false)
        )
        assertEquals(1, re.meshes.size)
        val m = re.meshes.first()
        assertNotNull("3DS generates vertex normals on import", m.normals)
        assertNotNull("3DS preserves UVs", m.uvs)
        assertEquals(0, m.materialIndex)
        assertTrue("3DS preserves materials", re.materials.isNotEmpty())
        assertTrue("3DS loads companion texture", re.textures.isNotEmpty())
        val mat = re.materials.first()
        assertEquals("HeroPbrMat", mat.name)
        assertNotNull("3DS links texture to material", mat.baseColorTextureId)
    }

    @Test
    fun `export catalog flags match codec capabilities and export filters apply axis and decimation`() {
        // Honest inspect-only / unimplemented statuses
        assertFalse(FileFormatId.STEP.canExport)
        assertFalse(FileFormatId.IGES.canExport)
        assertFalse(FileFormatId.BLEND.canExport)
        assertFalse(FileFormatId.USDC.canExport)

        val tgaSpec = ExportFormatsCatalog.allFormats.first { it.id == "tga" }
        assertFalse("TGA export is not implemented and must not claim implemented", tgaSpec.isImplementedNow)
        val stepSpec = ExportFormatsCatalog.allFormats.first { it.id == "step" }
        assertFalse("STEP must remain inspection-only", stepSpec.isImplementedNow)
        val x3dSpec = ExportFormatsCatalog.allFormats.first { it.id == "x3d" }
        assertFalse("X3D does not write materials and must not advertise materials", x3dSpec.supportsMaterials)
        val fbxSpec = ExportFormatsCatalog.allFormats.first { it.id == "fbx" }
        assertTrue(fbxSpec.supportsMaterials && fbxSpec.supportsTextures && fbxSpec.supportsAnimation && fbxSpec.supportsSkeletons)

        // Axis conversion & decimation
        val sphere = PrimitiveMeshGenerator.generateForObject(
            SceneObject3D("sph", "Sphere", ObjectKind3D.MESH, PrimitiveType.UV_SPHERE)
        )
        val scene = UniversalScene3D(
            sourceFormat = FileFormatId.HSTUDIO,
            name = "DecimateTest",
            meshes = listOf(
                UniversalMesh(
                    id = "sph",
                    name = "Sphere",
                    positions = sphere.vertices,
                    normals = sphere.normals,
                    indices = IntArray(sphere.triangleIndices.size) { sphere.triangleIndices[it].toInt() }
                )
            )
        )
        val reducedOut = Universal3DEngine.exportScene3D(
            scene,
            FileFormatId.OBJ,
            "sphere_zup",
            ExportOptions3D(axisConversion = "Z-Up / Right-Handed", polygonReductionPct = 50)
        )
        val reducedRe = Universal3DEngine.importScene3D(FileFormatId.OBJ, reducedOut.primaryBytes, reducedOut.primaryFileName)
        assertTrue(
            "50% polygon reduction should noticeably reduce triangles (${reducedRe.totalTriangles} < ${sphere.triangleCount})",
            reducedRe.totalTriangles < sphere.triangleCount
        )
    }
}

