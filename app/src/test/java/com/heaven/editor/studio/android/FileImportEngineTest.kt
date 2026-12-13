package com.heaven.editor.studio.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.FileImportEngine
import com.heaven.editor.studio.android.data.local.HeavenStudioDatabase
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.data.local.ProjectRepository
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.MeshFileImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FileImportEngineTest {

    @Test
    fun `mesh importer parses OBJ quads, negative indices, and vertex colors`() {
        val obj = """
            o TestQuadPrism
            v -1.0 -1.0 0.0 1.0 0.2 0.2
            v  1.0 -1.0 0.0 0.2 1.0 0.2
            v  1.0  1.0 0.0 0.2 0.2 1.0
            v -1.0  1.0 0.0 1.0 1.0 0.2
            f 1 2 3 4
            f -4 -3 -2
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val result = MeshFileImporter.parseMesh(obj, "obj", "prism.obj")
        assertEquals("TestQuadPrism", result.suggestedName)
        assertEquals(4, result.mesh.vertexCount)
        assertEquals(3, result.mesh.triangleCount)
        assertNotNull(result.mesh.vertexColors)
        assertTrue(result.mesh.wireIndices.isNotEmpty())
    }

    @Test
    fun `mesh importer parses binary STL and auto-normalizes large millimeter scale`() {
        // Build 1-triangle binary STL spanning 200mm -> should auto-scale to viewport range
        val buf = ByteBuffer.allocate(84 + 50).order(ByteOrder.LITTLE_ENDIAN)
        val header = "solid mm_part".toByteArray(Charsets.US_ASCII)
        buf.put(header)
        buf.position(80)
        buf.putInt(1) // 1 triangle
        // Normal
        buf.putFloat(0f); buf.putFloat(0f); buf.putFloat(1f)
        // V0, V1, V2
        buf.putFloat(0f); buf.putFloat(0f); buf.putFloat(0f)
        buf.putFloat(200f); buf.putFloat(0f); buf.putFloat(0f)
        buf.putFloat(0f); buf.putFloat(200f); buf.putFloat(0f)
        buf.putShort(0)

        val result = MeshFileImporter.parseMesh(buf.array(), "stl", "bracket.stl")
        assertEquals(3, result.mesh.vertexCount)
        assertEquals(1, result.mesh.triangleCount)
        assertTrue("Large 200u STL should be auto-scaled", result.wasNormalizedScale)
        assertTrue("Normalized radius should fit viewport", result.boundingRadius < 5f)
    }

    @Test
    fun `mesh importer parses ASCII PLY with vertex colors`() {
        val ply = """
            ply
            format ascii 1.0
            element vertex 3
            property float x
            property float y
            property float z
            property uchar red
            property uchar green
            property uchar blue
            element face 1
            property list uchar int vertex_indices
            end_header
            0 0 0 255 0 0
            1 0 0 0 255 0
            0 1 0 0 0 255
            3 0 1 2
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val res = MeshFileImporter.parseMesh(ply, "ply", "tri.ply")
        assertEquals(3, res.mesh.vertexCount)
        assertEquals(1, res.mesh.triangleCount)
        assertNotNull(res.mesh.vertexColors)
    }

    @Test
    fun `mesh importer parses GLB v2 binary glTF container`() {
        val verts = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val idx = shortArrayOf(0, 1, 2)
        val binBuf = ByteBuffer.allocate(verts.size * 4 + idx.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        verts.forEach { binBuf.putFloat(it) }
        idx.forEach { binBuf.putShort(it) }
        val rawBin = binBuf.array()
        val paddedBinLen = ((rawBin.size + 3) / 4) * 4
        val binChunk = rawBin.copyOf(paddedBinLen)

        val jsonStr = """
            {
              "asset":{"version":"2.0"},
              "buffers":[{"byteLength":${rawBin.size}}],
              "bufferViews":[
                {"buffer":0,"byteOffset":0,"byteLength":36},
                {"buffer":0,"byteOffset":36,"byteLength":6}
              ],
              "accessors":[
                {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}
              ],
              "meshes":[{"name":"GlbTri","primitives":[{"attributes":{"POSITION":0},"indices":1}]}]
            }
        """.trimIndent()
        val jsonRaw = jsonStr.toByteArray(Charsets.UTF_8)
        val paddedJsonLen = ((jsonRaw.size + 3) / 4) * 4
        val jsonChunk = ByteArray(paddedJsonLen) { ' '.code.toByte() }
        System.arraycopy(jsonRaw, 0, jsonChunk, 0, jsonRaw.size)

        val totalLen = 12 + 8 + paddedJsonLen + 8 + paddedBinLen
        val glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        glb.putInt(0x46546C67) // glTF
        glb.putInt(2)
        glb.putInt(totalLen)
        glb.putInt(paddedJsonLen)
        glb.putInt(0x4E4F534A) // JSON
        glb.put(jsonChunk)
        glb.putInt(paddedBinLen)
        glb.putInt(0x004E4942) // BIN
        glb.put(binChunk)

        val parsed = MeshFileImporter.parseMesh(glb.array(), "glb", "tri.glb")
        assertEquals("GlbTri", parsed.suggestedName)
        assertEquals(3, parsed.mesh.vertexCount)
        assertEquals(1, parsed.mesh.triangleCount)
    }

    @Test
    fun `file import engine imports hstudio with BOM, PNG image, OBJ mesh, and rejects unsupported formats`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HeavenStudioDatabase.getInstance(context)
        val repo = ProjectRepository(db.projectDao())

        val tempDir = File(context.cacheDir, "import_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            // 1. Native .hstudio.json with UTF-8 BOM + round-trip conflict detection
            val sampleDoc = ProjectDocument(
                metadata = ProjectMetadata(
                    id = "src_import_1",
                    name = "Exported Studio Scene",
                    type = ProjectType.MODELING_3D,
                    createdAt = 100L,
                    modifiedAt = 200L,
                    lastOpenedAt = 200L
                ),
                state3D = Workspace3DDocument(
                    objects = listOf(
                        SceneObject3D("o1", "Cube", ObjectKind3D.MESH, PrimitiveType.CUBE)
                    )
                )
            )
            val hstudioFile = File(tempDir, "scene.hstudio.json")
            hstudioFile.writeText("\uFEFF" + ProjectJsonCodec.encode(sampleDoc), Charsets.UTF_8)

            val hOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(hstudioFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertEquals("hstudio", hOutcome.candidate.extension)
            assertEquals(ImportUiState.READY, hOutcome.uiState)
            val importedHstudio = FileImportEngine.importIntoRepository(
                context, hOutcome.candidate, hOutcome.payload, null, repo
            )
            assertNotNull(repo.getProjectById(importedHstudio.metadata.id))
            assertEquals(1, importedHstudio.state3D.objects.size)

            // Re-inspecting same file detects conflict cleanly
            val conflictOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(hstudioFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertEquals(ImportUiState.COMPATIBILITY_WARNING, conflictOutcome.uiState)
            assertEquals(importedHstudio.metadata.id, conflictOutcome.conflictProjectId)

            // 2. Real PNG image import -> creates DESIGN_2D project + copied asset file
            val pngFile = File(tempDir, "reference_sprite.png")
            val bmp = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.CYAN)
            pngFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()

            val imgOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(pngFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertEquals(ImportUiState.READY, imgOutcome.uiState)
            val imported2D = FileImportEngine.importIntoRepository(
                context, imgOutcome.candidate, imgOutcome.payload, null, repo
            )
            assertEquals(ProjectType.DESIGN_2D, imported2D.metadata.type)
            assertEquals(128, imported2D.canvas2D.widthPx)
            assertEquals(96, imported2D.canvas2D.heightPx)
            val rasterElem = imported2D.state2D.frames.first().layers.first().images.first()
            assertTrue(File(context.filesDir, rasterElem.filePath).exists())

            // 3. Real OBJ 3D model import -> creates MODELING_3D project with CustomMeshData
            val objFile = File(tempDir, "pyramid_asset.obj")
            objFile.writeText(
                """
                v 0 1 0
                v -1 0 1
                v 1 0 1
                v 0 0 -1
                f 1 2 3
                f 1 3 4
                f 1 4 2
                f 2 4 3
                """.trimIndent()
            )
            val objOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(objFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertTrue(objOutcome.uiState == ImportUiState.READY || objOutcome.uiState == ImportUiState.COMPATIBILITY_WARNING)
            val imported3D = FileImportEngine.importIntoRepository(
                context, objOutcome.candidate, objOutcome.payload, null, repo
            )
            assertEquals(ProjectType.MODELING_3D, imported3D.metadata.type)
            val meshObj = imported3D.state3D.objects.first()
            assertNotNull(meshObj.customMesh)
            assertEquals(4, meshObj.customMesh!!.triangleCount)

            // 4. Corrupted FBX bytes fail cleanly as FAILED; unknown format returns UNSUPPORTED_FORMAT
            val fbxFile = File(tempDir, "rigged_char.fbx")
            fbxFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val fbxOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(fbxFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertEquals(ImportUiState.FAILED, fbxOutcome.uiState)
            assertNull(fbxOutcome.payload)

            val unknownFile = File(tempDir, "alien_asset.xyz_unknown")
            unknownFile.writeBytes(byteArrayOf(9, 8, 7, 6))
            val unknownOutcome = FileImportEngine.inspectUri(context, Uri.fromFile(unknownFile)) { name ->
                repo.findProjectIdByName(name)
            }
            assertEquals(ImportUiState.UNSUPPORTED_FORMAT, unknownOutcome.uiState)
            assertNull(unknownOutcome.payload)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
