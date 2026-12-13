package com.heaven.editor.studio.android.engine3d

import android.util.Base64
import com.heaven.editor.studio.android.domain.model.CustomMeshData
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class MeshImportResult(
    val mesh: CustomMeshData,
    val suggestedName: String?,
    val boundingRadius: Float,
    val originalBoundsSpan: Float,
    val wasNormalizedScale: Boolean,
    val wasDecimated: Boolean,
    val warnings: List<String>
)

object MeshFileImporter {

    private const val MAX_VERTEX_COUNT_FOR_SHORT_INDEX = 24_000
    private const val MAX_TRIANGLE_COUNT = 32_000

    fun parseMesh(
        bytes: ByteArray,
        extension: String,
        fileName: String
    ): MeshImportResult {
        if (bytes.isEmpty()) {
            throw IllegalArgumentException("Selected 3D file '$fileName' is empty.")
        }
        val ext = extension.lowercase()
        val raw = when (ext) {
            "obj" -> parseObj(bytes)
            "stl" -> parseStl(bytes)
            "ply" -> parsePly(bytes)
            "glb" -> parseGlb(bytes)
            "gltf" -> parseGltfJson(bytes)
            else -> throw IllegalArgumentException("Unsupported 3D format '.${ext.ifBlank { "unknown" }}'.")
        }

        if (raw.vertices.size < 9 || raw.triangles.size < 3) {
            throw IllegalArgumentException("No valid 3D triangles were found inside '$fileName'.")
        }

        val warnings = mutableListOf<String>()
        when (ext) {
            "obj" -> warnings += "OBJ imports geometry and vertex colors; external .mtl textures, rigging, and animations are not preserved."
            "stl" -> warnings += "STL is a triangle-only format without materials, textures, or animation."
            "ply" -> warnings += "PLY imports polygon geometry and per-vertex colors; rigging and animation are not supported."
            "glb", "gltf" -> warnings += "Mesh geometry and node transforms imported; skeletal skins and keyframe animations are not imported yet."
        }

        val (fittedVertices, span, wasScaled) = centerAndNormalizeVertices(raw.vertices)
        if (wasScaled) {
            warnings += "Mesh was auto-scaled from ${String.format(Locale.US, "%.2f", span)} units to fit the studio viewport."
        }

        val rawVertCount = fittedVertices.size / 3
        val rawTriCount = raw.triangles.size / 3

        val finalMeshData = if (rawVertCount > MAX_VERTEX_COUNT_FOR_SHORT_INDEX || rawTriCount > MAX_TRIANGLE_COUNT) {
            warnings += "High-poly mesh ($rawVertCount verts, $rawTriCount tris) was simplified to fit real-time mobile viewport limits."
            decimateToFitShortLimit(
                vertices = fittedVertices,
                normals = raw.normals,
                colors = raw.colors,
                triangles = raw.triangles,
                maxVerts = MAX_VERTEX_COUNT_FOR_SHORT_INDEX,
                maxTris = MAX_TRIANGLE_COUNT,
                sourceSummary = "Imported ${ext.uppercase()} ($rawVertCount→simplified)"
            ) to true
        } else {
            val mesh = OfflineReconstructionEngine.finalizeMeshNormalsAndWires(
                vertices = fittedVertices,
                triangleIndices = raw.triangles,
                vertexColors = raw.colors,
                meshId = "imp_${UUID.randomUUID().toString().take(8)}",
                doubleSided = ext == "stl" || ext == "obj" || ext == "ply",
                sourceSummary = "Imported ${ext.uppercase()} ($rawVertCount verts, $rawTriCount tris)",
                symmetryAxis = "X",
                symmetryScore = 1f
            ).let { built ->
                val srcNormals = raw.normals
                if (srcNormals != null && srcNormals.size == built.vertices.size && hasValidNormals(srcNormals)) {
                    built.copy(normals = srcNormals)
                } else {
                    built
                }
            }
            mesh to false
        }

        val mesh = finalMeshData.first
        val wasDecimated = finalMeshData.second
        if (mesh.triangleCount <= 0 || mesh.vertexCount <= 0) {
            throw IllegalArgumentException("Imported mesh '$fileName' contained only degenerate faces.")
        }

        val radius = computeBoundingRadius(mesh.vertices).coerceAtLeast(0.45f)
        return MeshImportResult(
            mesh = mesh,
            suggestedName = raw.objectName,
            boundingRadius = radius,
            originalBoundsSpan = span,
            wasNormalizedScale = wasScaled,
            wasDecimated = wasDecimated,
            warnings = warnings
        )
    }

    private data class RawMesh(
        val vertices: FloatArray,
        val normals: FloatArray?,
        val colors: FloatArray?,
        val triangles: IntArray,
        val objectName: String? = null
    )

    // ==================== OBJ PARSER ====================

    private fun parseObj(bytes: ByteArray): RawMesh {
        val positions = ArrayList<Float>(1024)
        val vertColors = ArrayList<Float>(1024)
        var hasAnyColor = false
        val texNormals = ArrayList<Float>(1024)
        var firstObjectName: String? = null

        val outVerts = ArrayList<Float>(1024)
        val outNorms = ArrayList<Float>(1024)
        val outCols = ArrayList<Float>(1024)
        var useNorms = false
        val outTris = ArrayList<Int>(1024)
        val comboCache = HashMap<Long, Int>(1024)

        val reader = ByteArrayInputStream(bytes).bufferedReader(Charsets.UTF_8)
        reader.forEachLine { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line[0] == '#') return@forEachLine
            val tokens = splitWhitespace(line)
            if (tokens.isEmpty()) return@forEachLine
            when (tokens[0]) {
                "o", "g" -> {
                    if (firstObjectName == null && tokens.size >= 2) {
                        firstObjectName = tokens[1].takeIf { it.isNotBlank() }
                    }
                }
                "v" -> {
                    if (tokens.size >= 4) {
                        val x = tokens[1].toFloatOrNull() ?: return@forEachLine
                        val y = tokens[2].toFloatOrNull() ?: return@forEachLine
                        val z = tokens[3].toFloatOrNull() ?: return@forEachLine
                        positions.add(x); positions.add(y); positions.add(z)
                        if (tokens.size >= 7) {
                            val r = tokens[4].toFloatOrNull()
                            val g = tokens[5].toFloatOrNull()
                            val b = tokens[6].toFloatOrNull()
                            if (r != null && g != null && b != null) {
                                hasAnyColor = true
                                val scale = if (r > 1f || g > 1f || b > 1f) 1f / 255f else 1f
                                vertColors.add((r * scale).coerceIn(0f, 1f))
                                vertColors.add((g * scale).coerceIn(0f, 1f))
                                vertColors.add((b * scale).coerceIn(0f, 1f))
                            } else {
                                vertColors.add(0.75f); vertColors.add(0.75f); vertColors.add(0.78f)
                            }
                        } else {
                            vertColors.add(0.75f); vertColors.add(0.75f); vertColors.add(0.78f)
                        }
                    }
                }
                "vn" -> {
                    if (tokens.size >= 4) {
                        val nx = tokens[1].toFloatOrNull() ?: 0f
                        val ny = tokens[2].toFloatOrNull() ?: 1f
                        val nz = tokens[3].toFloatOrNull() ?: 0f
                        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
                        texNormals.add(nx / len); texNormals.add(ny / len); texNormals.add(nz / len)
                    }
                }
                "f" -> {
                    if (tokens.size < 4) return@forEachLine
                    val posCount = positions.size / 3
                    val normCount = texNormals.size / 3
                    val faceVerts = IntArray(tokens.size - 1)
                    var validCount = 0
                    for (i in 1 until tokens.size) {
                        val parts = tokens[i].split('/')
                        val rawV = parts.getOrNull(0)?.toIntOrNull() ?: continue
                        val vi = if (rawV > 0) rawV - 1 else posCount + rawV
                        if (vi < 0 || vi >= posCount) continue

                        val rawVn = parts.getOrNull(2)?.toIntOrNull()
                        val ni = if (rawVn != null) {
                            val resolved = if (rawVn > 0) rawVn - 1 else normCount + rawVn
                            if (resolved in 0 until normCount) {
                                useNorms = true
                                resolved
                            } else -1
                        } else -1

                        val key = (vi.toLong() shl 32) or (ni.toLong() and 0xFFFFFFFFL)
                        val outIdx = comboCache.getOrPut(key) {
                            val idx = outVerts.size / 3
                            val pBase = vi * 3
                            outVerts.add(positions[pBase])
                            outVerts.add(positions[pBase + 1])
                            outVerts.add(positions[pBase + 2])
                            outCols.add(vertColors[pBase])
                            outCols.add(vertColors[pBase + 1])
                            outCols.add(vertColors[pBase + 2])
                            if (ni >= 0) {
                                val nBase = ni * 3
                                outNorms.add(texNormals[nBase])
                                outNorms.add(texNormals[nBase + 1])
                                outNorms.add(texNormals[nBase + 2])
                            } else {
                                outNorms.add(0f); outNorms.add(0f); outNorms.add(0f)
                            }
                            idx
                        }
                        faceVerts[validCount++] = outIdx
                    }
                    if (validCount >= 3) {
                        val v0 = faceVerts[0]
                        for (k in 1 until validCount - 1) {
                            outTris.add(v0)
                            outTris.add(faceVerts[k])
                            outTris.add(faceVerts[k + 1])
                        }
                    }
                }
            }
        }

        return RawMesh(
            vertices = outVerts.toFloatArray(),
            normals = if (useNorms && outNorms.size == outVerts.size) outNorms.toFloatArray() else null,
            colors = if (hasAnyColor && outCols.size == outVerts.size) outCols.toFloatArray() else null,
            triangles = outTris.toIntArray(),
            objectName = firstObjectName
        )
    }

    // ==================== STL PARSER (ASCII + BINARY) ====================

    private fun parseStl(bytes: ByteArray): RawMesh {
        val isBinary = isLikelyBinaryStl(bytes)
        return if (isBinary) parseBinaryStl(bytes) else parseAsciiStl(bytes)
    }

    private fun isLikelyBinaryStl(bytes: ByteArray): Boolean {
        if (bytes.size < 84) return false
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val triCount = bb.getInt(80).toLong() and 0xFFFFFFFFL
        val expectedLen = 84L + triCount * 50L
        if (triCount > 0 && expectedLen == bytes.size.toLong()) {
            return true
        }
        val sampleStr = String(bytes, 0, min(bytes.size, 512), Charsets.ISO_8859_1).lowercase()
        return !(sampleStr.contains("solid") && sampleStr.contains("facet"))
    }

    private fun parseBinaryStl(bytes: ByteArray): RawMesh {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rawHeader = String(bytes, 0, min(80, bytes.size), Charsets.US_ASCII)
            .replace("\u0000", "")
            .trim()
            .takeIf { it.isNotBlank() && it.all { ch -> ch.code in 32..126 } }
        val triCount = (bb.getInt(80).toLong() and 0xFFFFFFFFL)
            .coerceAtMost(((bytes.size - 84) / 50).toLong().coerceAtLeast(0L))
            .toInt()

        val verts = ArrayList<Float>(triCount * 3)
        val tris = ArrayList<Int>(triCount * 3)
        val weldMap = HashMap<Long, Int>(triCount * 2)

        var offset = 84
        for (t in 0 until triCount) {
            if (offset + 50 > bytes.size) break
            // skip facet normal (12 bytes) and recompute smooth normals after welding
            offset += 12
            val i0 = internQuantizedVertex(bb.getFloat(offset), bb.getFloat(offset + 4), bb.getFloat(offset + 8), verts, weldMap)
            val i1 = internQuantizedVertex(bb.getFloat(offset + 12), bb.getFloat(offset + 16), bb.getFloat(offset + 20), verts, weldMap)
            val i2 = internQuantizedVertex(bb.getFloat(offset + 24), bb.getFloat(offset + 28), bb.getFloat(offset + 32), verts, weldMap)
            offset += 38 // 36 bytes vertices + 2 bytes attribute count
            tris.add(i0); tris.add(i1); tris.add(i2)
        }
        return RawMesh(
            vertices = verts.toFloatArray(),
            normals = null,
            colors = null,
            triangles = tris.toIntArray(),
            objectName = rawHeader?.removePrefix("solid")?.trim()?.takeIf { it.isNotBlank() }
        )
    }

    private fun parseAsciiStl(bytes: ByteArray): RawMesh {
        val verts = ArrayList<Float>(1024)
        val tris = ArrayList<Int>(1024)
        val weldMap = HashMap<Long, Int>(1024)
        val loop = ArrayList<Int>(4)
        var solidName: String? = null

        ByteArrayInputStream(bytes).bufferedReader(Charsets.UTF_8).forEachLine { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEachLine
            val tokens = splitWhitespace(line)
            if (tokens.isEmpty()) return@forEachLine
            when (tokens[0].lowercase()) {
                "solid" -> {
                    if (solidName == null && tokens.size >= 2) {
                        solidName = tokens.drop(1).joinToString(" ").trim().takeIf { it.isNotBlank() }
                    }
                }
                "vertex" -> {
                    if (tokens.size >= 4) {
                        val x = tokens[1].toFloatOrNull() ?: return@forEachLine
                        val y = tokens[2].toFloatOrNull() ?: return@forEachLine
                        val z = tokens[3].toFloatOrNull() ?: return@forEachLine
                        loop.add(internQuantizedVertex(x, y, z, verts, weldMap))
                    }
                }
                "endloop" -> {
                    if (loop.size >= 3) {
                        val v0 = loop[0]
                        for (i in 1 until loop.size - 1) {
                            tris.add(v0); tris.add(loop[i]); tris.add(loop[i + 1])
                        }
                    }
                    loop.clear()
                }
            }
        }
        return RawMesh(
            vertices = verts.toFloatArray(),
            normals = null,
            colors = null,
            triangles = tris.toIntArray(),
            objectName = solidName
        )
    }

    // ==================== ASCII PLY PARSER ====================

    private fun parsePly(bytes: ByteArray): RawMesh {
        val lines = ByteArrayInputStream(bytes).bufferedReader(Charsets.UTF_8).readLines()
        if (lines.isEmpty() || !lines[0].trim().equals("ply", ignoreCase = true)) {
            throw IllegalArgumentException("Invalid PLY header.")
        }
        var format = ""
        var vertexCount = 0
        var faceCount = 0
        var currentElement = ""
        val vertexProps = ArrayList<String>()
        var headerEndIdx = -1

        for (i in 1 until lines.size) {
            val line = lines[i].trim()
            if (line.equals("end_header", ignoreCase = true)) {
                headerEndIdx = i + 1
                break
            }
            if (line.isEmpty() || line.startsWith("comment", ignoreCase = true)) continue
            val tok = splitWhitespace(line)
            if (tok.isEmpty()) continue
            when (tok[0].lowercase()) {
                "format" -> format = tok.getOrNull(1)?.lowercase().orEmpty()
                "element" -> {
                    currentElement = tok.getOrNull(1)?.lowercase().orEmpty()
                    val count = tok.getOrNull(2)?.toIntOrNull() ?: 0
                    if (currentElement == "vertex") vertexCount = count
                    else if (currentElement == "face") faceCount = count
                }
                "property" -> {
                    if (currentElement == "vertex" && tok.size >= 3) {
                        vertexProps.add(tok.last().lowercase())
                    }
                }
            }
        }
        if (headerEndIdx < 0) throw IllegalArgumentException("Incomplete PLY header.")
        if (format != "ascii") {
            throw IllegalArgumentException("Only ASCII PLY files are supported (detected '$format').")
        }

        val ixX = vertexProps.indexOf("x")
        val ixY = vertexProps.indexOf("y")
        val ixZ = vertexProps.indexOf("z")
        if (ixX < 0 || ixY < 0 || ixZ < 0) throw IllegalArgumentException("PLY file does not contain x/y/z vertex properties.")

        val ixNx = vertexProps.indexOf("nx")
        val ixNy = vertexProps.indexOf("ny")
        val ixNz = vertexProps.indexOf("nz")
        val hasNorm = ixNx >= 0 && ixNy >= 0 && ixNz >= 0

        val ixR = vertexProps.indexOfFirst { it == "red" || it == "r" }
        val ixG = vertexProps.indexOfFirst { it == "green" || it == "g" }
        val ixB = vertexProps.indexOfFirst { it == "blue" || it == "b" }
        val hasCol = ixR >= 0 && ixG >= 0 && ixB >= 0

        val verts = FloatArray(vertexCount * 3)
        val norms = if (hasNorm) FloatArray(vertexCount * 3) else null
        val cols = if (hasCol) FloatArray(vertexCount * 3) else null

        var lineCursor = headerEndIdx
        var vRead = 0
        while (vRead < vertexCount && lineCursor < lines.size) {
            val l = lines[lineCursor++].trim()
            if (l.isEmpty()) continue
            val tok = splitWhitespace(l)
            if (tok.size < vertexProps.size) continue
            val b = vRead * 3
            verts[b] = tok[ixX].toFloatOrNull() ?: 0f
            verts[b + 1] = tok[ixY].toFloatOrNull() ?: 0f
            verts[b + 2] = tok[ixZ].toFloatOrNull() ?: 0f
            if (norms != null) {
                norms[b] = tok[ixNx].toFloatOrNull() ?: 0f
                norms[b + 1] = tok[ixNy].toFloatOrNull() ?: 1f
                norms[b + 2] = tok[ixNz].toFloatOrNull() ?: 0f
            }
            if (cols != null) {
                val r = tok[ixR].toFloatOrNull() ?: 180f
                val g = tok[ixG].toFloatOrNull() ?: 180f
                val bCol = tok[ixB].toFloatOrNull() ?: 185f
                val scale = if (r > 1f || g > 1f || bCol > 1f) 1f / 255f else 1f
                cols[b] = (r * scale).coerceIn(0f, 1f)
                cols[b + 1] = (g * scale).coerceIn(0f, 1f)
                cols[b + 2] = (bCol * scale).coerceIn(0f, 1f)
            }
            vRead++
        }

        val tris = ArrayList<Int>(faceCount * 3)
        var fRead = 0
        while (fRead < faceCount && lineCursor < lines.size) {
            val l = lines[lineCursor++].trim()
            if (l.isEmpty()) continue
            val tok = splitWhitespace(l)
            val cnt = tok.getOrNull(0)?.toIntOrNull() ?: continue
            if (cnt >= 3 && tok.size >= cnt + 1) {
                val i0 = tok[1].toIntOrNull() ?: continue
                for (k in 2 until cnt) {
                    val i1 = tok[k].toIntOrNull() ?: continue
                    val i2 = tok[k + 1].toIntOrNull() ?: continue
                    tris.add(i0); tris.add(i1); tris.add(i2)
                }
            }
            fRead++
        }

        return RawMesh(
            vertices = verts,
            normals = norms,
            colors = cols,
            triangles = tris.toIntArray()
        )
    }

    // ==================== GLB & EMBEDDED GLTF 2.0 PARSER ====================

    private fun parseGlb(bytes: ByteArray): RawMesh {
        if (bytes.size < 20) throw IllegalArgumentException("GLB file is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = bb.getInt(0)
        if (magic != 0x46546C67) throw IllegalArgumentException("Invalid GLB magic header.")

        var offset = 12
        var jsonBytes: ByteArray? = null
        var binBytes: ByteArray? = null

        while (offset + 8 <= bytes.size) {
            val chunkLen = bb.getInt(offset)
            val chunkType = bb.getInt(offset + 4)
            offset += 8
            if (chunkLen < 0 || offset + chunkLen > bytes.size) break
            when (chunkType) {
                0x4E4F534A -> jsonBytes = bytes.copyOfRange(offset, offset + chunkLen)
                0x004E4942 -> binBytes = bytes.copyOfRange(offset, offset + chunkLen)
            }
            offset += chunkLen
        }
        val json = jsonBytes ?: throw IllegalArgumentException("GLB file does not contain a JSON scene chunk.")
        return parseGltfSceneJson(String(json, Charsets.UTF_8), binBytes)
    }

    private fun parseGltfJson(bytes: ByteArray): RawMesh {
        return parseGltfSceneJson(String(bytes, Charsets.UTF_8), null)
    }

    private fun parseGltfSceneJson(jsonText: String, glbBin: ByteArray?): RawMesh {
        val root = JSONObject(jsonText)
        val buffersArr = root.optJSONArray("buffers")
        val resolvedBuffers = ArrayList<ByteArray?>()
        if (buffersArr != null) {
            for (i in 0 until buffersArr.length()) {
                val bObj = buffersArr.getJSONObject(i)
                val uri = bObj.optString("uri", "")
                when {
                    i == 0 && uri.isEmpty() && glbBin != null -> resolvedBuffers.add(glbBin)
                    uri.startsWith("data:") -> {
                        val comma = uri.indexOf(',')
                        val b64 = if (comma >= 0) uri.substring(comma + 1) else ""
                        resolvedBuffers.add(runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull())
                    }
                    uri.isNotEmpty() -> {
                        throw IllegalArgumentException("External glTF buffer '$uri' cannot be accessed from a single-file pick. Export as a self-contained .glb file instead.")
                    }
                    else -> resolvedBuffers.add(null)
                }
            }
        } else if (glbBin != null) {
            resolvedBuffers.add(glbBin)
        }

        val bufferViews = root.optJSONArray("bufferViews")
        val accessors = root.optJSONArray("accessors") ?: throw IllegalArgumentException("glTF file has no accessors.")
        val meshes = root.optJSONArray("meshes") ?: throw IllegalArgumentException("glTF file has no 3D meshes.")

        // Optional simple node translation/scale per mesh
        val meshTransforms = HashMap<Int, Pair<FloatArray, FloatArray>>() // meshIdx -> (translation, scale)
        val nodes = root.optJSONArray("nodes")
        if (nodes != null) {
            for (i in 0 until nodes.length()) {
                val n = nodes.getJSONObject(i)
                if (n.has("mesh")) {
                    val mIdx = n.getInt("mesh")
                    val tr = n.optJSONArray("translation")?.let {
                        floatArrayOf(it.optDouble(0, 0.0).toFloat(), it.optDouble(1, 0.0).toFloat(), it.optDouble(2, 0.0).toFloat())
                    } ?: floatArrayOf(0f, 0f, 0f)
                    val sc = n.optJSONArray("scale")?.let {
                        floatArrayOf(it.optDouble(0, 1.0).toFloat(), it.optDouble(1, 1.0).toFloat(), it.optDouble(2, 1.0).toFloat())
                    } ?: floatArrayOf(1f, 1f, 1f)
                    meshTransforms.putIfAbsent(mIdx, tr to sc)
                }
            }
        }

        fun readAccessorBytes(accessorIdx: Int): Triple<ByteBuffer, Int, JSONObject>? {
            val acc = accessors.optJSONObject(accessorIdx) ?: return null
            val bvIdx = acc.optInt("bufferView", -1)
            if (bvIdx < 0 || bufferViews == null) return null
            val bv = bufferViews.optJSONObject(bvIdx) ?: return null
            val bufIdx = bv.optInt("buffer", 0)
            val bufBytes = resolvedBuffers.getOrNull(bufIdx) ?: return null
            val byteOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val byteStride = bv.optInt("byteStride", 0)
            if (byteOffset < 0 || byteOffset >= bufBytes.size) return null
            val bb = ByteBuffer.wrap(bufBytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(byteOffset)
            return Triple(bb, byteStride, acc)
        }

        fun componentSize(componentType: Int): Int = when (componentType) {
            5120, 5121 -> 1 // BYTE, UBYTE
            5122, 5123 -> 2 // SHORT, USHORT
            5125, 5126 -> 4 // UINT, FLOAT
            else -> 4
        }

        fun readVec3Float(accessorIdx: Int): FloatArray? {
            val (bb, explicitStride, acc) = readAccessorBytes(accessorIdx) ?: return null
            val count = acc.optInt("count", 0)
            val compType = acc.optInt("componentType", 5126)
            val typeStr = acc.optString("type", "VEC3")
            val comps = when (typeStr) {
                "VEC4" -> 4
                "VEC3" -> 3
                else -> return null
            }
            val cSize = componentSize(compType)
            val stride = if (explicitStride > 0) explicitStride else comps * cSize
            val basePos = bb.position()
            val out = FloatArray(count * 3)
            for (i in 0 until count) {
                val pos = basePos + i * stride
                if (pos + 3 * cSize > bb.limit()) break
                for (c in 0 until 3) {
                    val cPos = pos + c * cSize
                    out[i * 3 + c] = when (compType) {
                        5126 -> bb.getFloat(cPos)
                        5121 -> (bb.get(cPos).toInt() and 0xFF) / 255f
                        5123 -> (bb.getShort(cPos).toInt() and 0xFFFF) / 65535f
                        else -> 0f
                    }
                }
            }
            return out
        }

        fun readIndices(accessorIdx: Int, fallbackVertCount: Int): IntArray {
            val (bb, explicitStride, acc) = readAccessorBytes(accessorIdx)
                ?: return IntArray(fallbackVertCount) { it }
            val count = acc.optInt("count", 0)
            val compType = acc.optInt("componentType", 5123)
            val cSize = componentSize(compType)
            val stride = if (explicitStride > 0) explicitStride else cSize
            val basePos = bb.position()
            val out = IntArray(count)
            for (i in 0 until count) {
                val pos = basePos + i * stride
                if (pos + cSize > bb.limit()) break
                out[i] = when (compType) {
                    5121 -> bb.get(pos).toInt() and 0xFF
                    5123 -> bb.getShort(pos).toInt() and 0xFFFF
                    5125 -> bb.getInt(pos)
                    else -> 0
                }
            }
            return out
        }

        val allVerts = ArrayList<Float>(1024)
        val allNorms = ArrayList<Float>(1024)
        val allCols = ArrayList<Float>(1024)
        val allTris = ArrayList<Int>(1024)
        var hasNormals = true
        var hasColors = false
        var firstMeshName: String? = null

        for (mIdx in 0 until meshes.length()) {
            val mObj = meshes.getJSONObject(mIdx)
            if (firstMeshName == null) {
                firstMeshName = mObj.optString("name", "").takeIf { it.isNotBlank() }
            }
            val (tr, sc) = meshTransforms[mIdx] ?: (floatArrayOf(0f, 0f, 0f) to floatArrayOf(1f, 1f, 1f))
            val prims = mObj.optJSONArray("primitives") ?: continue
            for (pIdx in 0 until prims.length()) {
                val prim = prims.getJSONObject(pIdx)
                val mode = prim.optInt("mode", 4)
                if (mode != 4) continue // triangles only
                val attrs = prim.optJSONObject("attributes") ?: continue
                val posAcc = attrs.optInt("POSITION", -1)
                if (posAcc < 0) continue
                val posArr = readVec3Float(posAcc) ?: continue
                val vCount = posArr.size / 3
                val vBase = allVerts.size / 3

                for (i in 0 until vCount) {
                    allVerts.add(posArr[i * 3] * sc[0] + tr[0])
                    allVerts.add(posArr[i * 3 + 1] * sc[1] + tr[1])
                    allVerts.add(posArr[i * 3 + 2] * sc[2] + tr[2])
                }

                val normAcc = attrs.optInt("NORMAL", -1)
                val normArr = if (normAcc >= 0) readVec3Float(normAcc) else null
                if (normArr != null && normArr.size == posArr.size) {
                    for (f in normArr) allNorms.add(f)
                } else {
                    hasNormals = false
                    repeat(posArr.size) { allNorms.add(0f) }
                }

                val colAcc = attrs.optInt("COLOR_0", -1)
                val colArr = if (colAcc >= 0) readVec3Float(colAcc) else null
                if (colArr != null && colArr.size == posArr.size) {
                    hasColors = true
                    for (f in colArr) allCols.add(f.coerceIn(0f, 1f))
                } else {
                    repeat(vCount) {
                        allCols.add(0.75f); allCols.add(0.75f); allCols.add(0.78f)
                    }
                }

                val indices = if (prim.has("indices")) {
                    readIndices(prim.getInt("indices"), vCount)
                } else {
                    IntArray(vCount) { it }
                }
                var t = 0
                while (t + 2 < indices.size) {
                    allTris.add(vBase + indices[t])
                    allTris.add(vBase + indices[t + 1])
                    allTris.add(vBase + indices[t + 2])
                    t += 3
                }
            }
        }

        return RawMesh(
            vertices = allVerts.toFloatArray(),
            normals = if (hasNormals && allNorms.size == allVerts.size) allNorms.toFloatArray() else null,
            colors = if (hasColors && allCols.size == allVerts.size) allCols.toFloatArray() else null,
            triangles = allTris.toIntArray(),
            objectName = firstMeshName
        )
    }

    // ==================== HELPERS: NORMALIZATION & DECIMATION ====================

    private fun centerAndNormalizeVertices(src: FloatArray): Triple<FloatArray, Float, Boolean> {
        val bounds = OfflineReconstructionEngine.computeMeshBounds(src)
        val dx = (bounds.maxX - bounds.minX).coerceAtLeast(1e-5f)
        val dy = (bounds.maxY - bounds.minY).coerceAtLeast(1e-5f)
        val dz = (bounds.maxZ - bounds.minZ).coerceAtLeast(1e-5f)
        val span = maxOf(dx, dy, dz)

        val cx = (bounds.minX + bounds.maxX) * 0.5f
        val cy = (bounds.minY + bounds.maxY) * 0.5f
        val cz = (bounds.minZ + bounds.maxZ) * 0.5f

        val needsScale = span > 16f || span < 0.15f
        val targetSpan = 2.6f
        val scale = if (needsScale) targetSpan / span else 1f

        val out = FloatArray(src.size)
        var i = 0
        while (i + 2 < src.size) {
            out[i] = (src[i] - cx) * scale
            out[i + 1] = (src[i + 1] - cy) * scale
            out[i + 2] = (src[i + 2] - cz) * scale
            i += 3
        }
        return Triple(out, span, needsScale)
    }

    private fun decimateToFitShortLimit(
        vertices: FloatArray,
        normals: FloatArray?,
        colors: FloatArray?,
        triangles: IntArray,
        maxVerts: Int,
        maxTris: Int,
        sourceSummary: String
    ): CustomMeshData {
        val bounds = OfflineReconstructionEngine.computeMeshBounds(vertices)
        val span = maxOf(
            bounds.maxX - bounds.minX,
            bounds.maxY - bounds.minY,
            bounds.maxZ - bounds.minZ,
            1e-4f
        )
        // Quantized voxel clustering grid chosen proportionally to target vertex count
        val gridRes = when {
            maxVerts >= 20_000 -> 64f
            else -> 40f
        }
        val invStep = gridRes / span

        val cellMap = HashMap<Long, Int>(maxVerts)
        val oldToNew = IntArray(vertices.size / 3) { -1 }
        val newVerts = ArrayList<Float>(maxVerts * 3)
        val newCols = if (colors != null) ArrayList<Float>(maxVerts * 3) else null
        val counts = ArrayList<Int>(maxVerts)

        val vCount = vertices.size / 3
        for (i in 0 until vCount) {
            val base = i * 3
            val vx = vertices[base]
            val vy = vertices[base + 1]
            val vz = vertices[base + 2]
            val gx = ((vx - bounds.minX) * invStep).roundToInt().coerceIn(0, 1023)
            val gy = ((vy - bounds.minY) * invStep).roundToInt().coerceIn(0, 1023)
            val gz = ((vz - bounds.minZ) * invStep).roundToInt().coerceIn(0, 1023)
            val key = (gx.toLong() shl 20) or (gy.toLong() shl 10) or gz.toLong()

            val existing = cellMap[key]
            if (existing != null) {
                oldToNew[i] = existing
                val ob = existing * 3
                newVerts[ob] += vx
                newVerts[ob + 1] += vy
                newVerts[ob + 2] += vz
                if (newCols != null && colors != null) {
                    newCols[ob] += colors[base]
                    newCols[ob + 1] += colors[base + 1]
                    newCols[ob + 2] += colors[base + 2]
                }
                counts[existing] += 1
            } else if (counts.size < maxVerts) {
                val idx = counts.size
                cellMap[key] = idx
                oldToNew[i] = idx
                newVerts.add(vx); newVerts.add(vy); newVerts.add(vz)
                if (newCols != null && colors != null) {
                    newCols.add(colors[base]); newCols.add(colors[base + 1]); newCols.add(colors[base + 2])
                }
                counts.add(1)
            }
        }

        for (i in counts.indices) {
            val c = counts[i].toFloat().coerceAtLeast(1f)
            val b = i * 3
            newVerts[b] /= c
            newVerts[b + 1] /= c
            newVerts[b + 2] /= c
            if (newCols != null) {
                newCols[b] /= c
                newCols[b + 1] /= c
                newCols[b + 2] /= c
            }
        }

        val triStep = if ((triangles.size / 3) > maxTris) {
            ((triangles.size / 3) / maxTris).coerceAtLeast(1)
        } else 1

        val outTris = ArrayList<Int>(min(triangles.size, maxTris * 3))
        var t = 0
        while (t + 2 < triangles.size) {
            val a = triangles[t].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            val b = triangles[t + 1].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            val c = triangles[t + 2].let { if (it in oldToNew.indices) oldToNew[it] else -1 }
            if (a >= 0 && b >= 0 && c >= 0 && a != b && b != c && c != a) {
                outTris.add(a); outTris.add(b); outTris.add(c)
                if (outTris.size / 3 >= maxTris) break
            }
            t += 3 * triStep
        }

        return OfflineReconstructionEngine.finalizeMeshNormalsAndWires(
            vertices = newVerts.toFloatArray(),
            triangleIndices = outTris.toIntArray(),
            vertexColors = newCols?.toFloatArray(),
            meshId = "imp_${UUID.randomUUID().toString().take(8)}",
            doubleSided = true,
            sourceSummary = sourceSummary,
            symmetryAxis = "X",
            symmetryScore = 1f
        )
    }

    private fun internQuantizedVertex(
        x: Float,
        y: Float,
        z: Float,
        verts: ArrayList<Float>,
        map: HashMap<Long, Int>
    ): Int {
        val qx = (x * 10000f).roundToInt().toLong() and 0x1FFFFFL
        val qy = (y * 10000f).roundToInt().toLong() and 0x1FFFFFL
        val qz = (z * 10000f).roundToInt().toLong() and 0x1FFFFFL
        val key = (qx shl 42) or (qy shl 21) or qz
        map[key]?.let { return it }
        val idx = verts.size / 3
        verts.add(x); verts.add(y); verts.add(z)
        map[key] = idx
        return idx
    }

    private fun hasValidNormals(n: FloatArray): Boolean {
        var i = 0
        while (i + 2 < n.size) {
            val lSq = n[i] * n[i] + n[i + 1] * n[i + 1] + n[i + 2] * n[i + 2]
            if (lSq > 0.01f) return true
            i += 3
        }
        return false
    }

    private fun computeBoundingRadius(v: FloatArray): Float {
        var maxSq = 0f
        var i = 0
        while (i + 2 < v.size) {
            val dSq = v[i] * v[i] + v[i + 1] * v[i + 1] + v[i + 2] * v[i + 2]
            if (dSq > maxSq) maxSq = dSq
            i += 3
        }
        return sqrt(maxSq)
    }

    private fun splitWhitespace(s: String): List<String> {
        val out = ArrayList<String>(8)
        var i = 0
        val n = s.length
        while (i < n) {
            while (i < n && s[i] <= ' ') i++
            if (i >= n) break
            val start = i
            while (i < n && s[i] > ' ') i++
            out.add(s.substring(start, i))
        }
        return out
    }
}
