package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale
import java.util.zip.Inflater
import kotlin.math.sqrt

/**
 * Pure-JVM Autodesk 3DS binary chunk codec and FBX ASCII 7.x + Binary 7100-7700 codec.
 *
 * Feature Scope Notice:
 * - 3DS: Binary geometry, UVs, diffuse/specular/shininess/transparency materials, texture map filenames (0xA200/0xA300),
 *   face material groups (0x4130), and smoothing groups (0x4150). Vertex normals are recomputed on import.
 * - FBX ASCII 7.4: Geometry, normals, multi-UVs, hierarchy, Lcl transforms, Materials, companion/embedded Textures,
 *   LimbNode skeleton hierarchy, Skin/Cluster weights, and AnimationStack/Curve keyframes with KeyAttrFlags interpolation.
 * - FBX Binary (7100-7700): Geometry, normals, UVs, and Model Lcl transforms; ASCII-only material/skin/animation blocks
 *   are explicitly flagged in warnings when binary assets are inspected/imported.
 */
object Fbx3dsCodec {

    // ==================== 3DS BINARY CODEC ====================

    fun import3ds(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        if (bytes.size < 16) throw IllegalArgumentException("3DS file is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootId = bb.getShort(0).toInt() and 0xFFFF
        if (rootId != 0x4D4D) throw IllegalArgumentException("Invalid 3DS main chunk magic (expected 0x4D4D).")
        val rootLen = bb.getInt(2)
        val limit = if (rootLen in 16..bytes.size) rootLen else bytes.size

        val meshes = ArrayList<UniversalMesh>()
        val materials = ArrayList<UniversalMaterial>()
        val matIdxByName = HashMap<String, Int>()
        val textures = ArrayList<UniversalTexture>()
        val texIdByPath = HashMap<String, String>()
        val deps = ArrayList<DependencyRef>()
        val warnings = ArrayList<String>()

        fun readCString(pos: Int, end: Int): Pair<String, Int> {
            var p = pos
            while (p < end && bytes[p] != 0.toByte()) p++
            val str = String(bytes, pos, (p - pos).coerceAtLeast(0), Charsets.US_ASCII)
            return str to (if (p < end) p + 1 else p)
        }

        fun resolveTexture(rawPath: String): String? {
            val clean = rawPath.trim()
            if (clean.isEmpty()) return null
            texIdByPath[clean.lowercase()]?.let { return it }
            val hit = lookupSiblingFile(siblingFiles, clean)
            val base = clean.substringAfterLast('/').substringAfterLast('\\')
            deps += DependencyRef(clean, "3DS Texture", hit != null, base.takeIf { hit != null })
            if (hit != null) {
                val tid = "3ds_tex_${textures.size}"
                textures += UniversalTexture(tid, base, guessImageMime(base), encodedBytes = hit)
                texIdByPath[clean.lowercase()] = tid
                return tid
            }
            warnings += "Missing 3DS texture '$clean'."
            return null
        }

        fun readColorSubchunk(start: Int, end: Int): FloatArray? {
            var off = start
            var fallback: FloatArray? = null
            while (off + 6 <= end) {
                val cid = bb.getShort(off).toInt() and 0xFFFF
                val clen = bb.getInt(off + 2)
                if (clen < 6 || off + clen > end) break
                val body = off + 6
                when (cid) {
                    0x0010, 0x0013 -> if (body + 12 <= off + clen) {
                        val c = floatArrayOf(
                            bb.getFloat(body).coerceIn(0f, 1f),
                            bb.getFloat(body + 4).coerceIn(0f, 1f),
                            bb.getFloat(body + 8).coerceIn(0f, 1f),
                            1f
                        )
                        if (cid == 0x0013) return c
                        fallback = c
                    }
                    0x0011, 0x0012 -> if (body + 3 <= off + clen) {
                        val c = floatArrayOf(
                            (bytes[body].toInt() and 0xFF) / 255f,
                            (bytes[body + 1].toInt() and 0xFF) / 255f,
                            (bytes[body + 2].toInt() and 0xFF) / 255f,
                            1f
                        )
                        if (cid == 0x0012) return c
                        if (fallback == null) fallback = c
                    }
                }
                off += clen
            }
            return fallback
        }

        fun readPercentageSubchunk(start: Int, end: Int): Float? {
            var off = start
            while (off + 6 <= end) {
                val cid = bb.getShort(off).toInt() and 0xFFFF
                val clen = bb.getInt(off + 2)
                if (clen < 6 || off + clen > end) break
                val body = off + 6
                when (cid) {
                    0x0030 -> if (body + 2 <= off + clen) return (bb.getShort(body).toInt() and 0xFFFF) / 100f
                    0x0031 -> if (body + 4 <= off + clen) return bb.getFloat(body) / 100f
                }
                off += clen
            }
            return null
        }

        fun readTexMapSubchunk(start: Int, end: Int): String? {
            var off = start
            while (off + 6 <= end) {
                val cid = bb.getShort(off).toInt() and 0xFFFF
                val clen = bb.getInt(off + 2)
                if (clen < 6 || off + clen > end) break
                if (cid == 0xA300) {
                    val (texPath, _) = readCString(off + 6, off + clen)
                    return texPath
                }
                off += clen
            }
            return null
        }

        fun parseMaterialChunk(start: Int, end: Int): UniversalMaterial {
            var matName = "Material3DS_${materials.size}"
            val diffuse = floatArrayOf(0.8f, 0.8f, 0.82f, 1f)
            var shininess = 0.4f
            var opacity = 1f
            var metallic = 0f
            var baseColorTexId: String? = null
            var off = start
            while (off + 6 <= end) {
                val id = bb.getShort(off).toInt() and 0xFFFF
                val len = bb.getInt(off + 2)
                if (len < 6 || off + len > end) break
                val body = off + 6
                val cEnd = off + len
                when (id) {
                    0xA000 -> matName = readCString(body, cEnd).first.ifBlank { matName }
                    0xA020 -> readColorSubchunk(body, cEnd)?.let {
                        diffuse[0] = it[0]; diffuse[1] = it[1]; diffuse[2] = it[2]
                    }
                    0xA030 -> readColorSubchunk(body, cEnd)?.let { spec ->
                        metallic = ((spec[0] + spec[1] + spec[2]) / 3f).coerceIn(0f, 1f)
                    }
                    0xA040 -> readPercentageSubchunk(body, cEnd)?.let { shininess = it.coerceIn(0f, 1f) }
                    0xA050 -> readPercentageSubchunk(body, cEnd)?.let { opacity = (1f - it).coerceIn(0f, 1f) }
                    0xA200 -> readTexMapSubchunk(body, cEnd)?.let { texPath ->
                        baseColorTexId = resolveTexture(texPath)
                    }
                }
                off = cEnd
            }
            diffuse[3] = opacity
            return UniversalMaterial(
                id = "3ds_mat_${materials.size}",
                name = matName,
                baseColorRgba = diffuse,
                metallic = metallic,
                roughness = (1f - shininess).coerceIn(0.05f, 1f),
                opacity = opacity,
                baseColorTextureId = baseColorTexId
            )
        }

        var currentObjName = "3dsObject"
        var pendingVerts: FloatArray? = null
        var pendingUvs: FloatArray? = null
        var pendingTris: IntArray? = null
        var pendingMatIndex = 0

        fun flushMesh() {
            val v = pendingVerts
            val t = pendingTris
            if (v != null && t != null && v.size >= 9 && t.size >= 3) {
                val nrm = computeSmoothNormals(v, t)
                meshes += UniversalMesh(
                    id = "3ds_${meshes.size}",
                    name = currentObjName,
                    positions = v,
                    normals = nrm,
                    uvs = pendingUvs?.takeIf { it.size == (v.size / 3) * 2 },
                    indices = t,
                    materialIndex = pendingMatIndex.coerceIn(0, (materials.size - 1).coerceAtLeast(0)),
                    doubleSided = true
                )
            }
            pendingVerts = null; pendingUvs = null; pendingTris = null; pendingMatIndex = 0
        }

        fun walkChunks(start: Int, end: Int) {
            var off = start
            while (off + 6 <= end) {
                val id = bb.getShort(off).toInt() and 0xFFFF
                val len = bb.getInt(off + 2)
                if (len < 6 || off + len > end) break
                val body = off + 6
                val chunkEnd = off + len
                when (id) {
                    0x3D3D -> walkChunks(body, chunkEnd)
                    0xAFFF -> {
                        val mat = parseMaterialChunk(body, chunkEnd)
                        val mIdx = materials.size
                        materials += mat
                        matIdxByName[mat.name.lowercase()] = mIdx
                    }
                    0x4000 -> {
                        flushMesh()
                        val (name, nextPos) = readCString(body, chunkEnd)
                        currentObjName = name.ifBlank { "Object_${meshes.size}" }
                        walkChunks(nextPos, chunkEnd)
                        flushMesh()
                    }
                    0x4100 -> walkChunks(body, chunkEnd)
                    0x4110 -> if (body + 2 <= chunkEnd) {
                        val declared = bb.getShort(body).toInt() and 0xFFFF
                        val maxFit = ((chunkEnd - (body + 2)) / 12).coerceAtLeast(0)
                        val count = minOf(declared, maxFit)
                        val arr = FloatArray(count * 3)
                        var p = body + 2
                        for (i in 0 until count) {
                            arr[i * 3] = bb.getFloat(p)
                            arr[i * 3 + 1] = bb.getFloat(p + 8) // 3DS is Z-up -> Y-up
                            arr[i * 3 + 2] = -bb.getFloat(p + 4)
                            p += 12
                        }
                        pendingVerts = arr
                    }
                    0x4120 -> if (body + 2 <= chunkEnd) {
                        val declared = bb.getShort(body).toInt() and 0xFFFF
                        val maxFit = ((chunkEnd - (body + 2)) / 8).coerceAtLeast(0)
                        val count = minOf(declared, maxFit)
                        val tris = IntArray(count * 3)
                        var p = body + 2
                        for (i in 0 until count) {
                            tris[i * 3] = bb.getShort(p).toInt() and 0xFFFF
                            tris[i * 3 + 1] = bb.getShort(p + 2).toInt() and 0xFFFF
                            tris[i * 3 + 2] = bb.getShort(p + 4).toInt() and 0xFFFF
                            p += 8
                        }
                        pendingTris = tris
                        val subStart = body + 2 + declared * 8
                        if (subStart + 6 <= chunkEnd) {
                            walkChunks(subStart, chunkEnd)
                        }
                    }
                    0x4130 -> { // MshMatGroup nested inside 0x4120
                        val (mName, _) = readCString(body, chunkEnd)
                        matIdxByName[mName.lowercase()]?.let { pendingMatIndex = it }
                    }
                    0x4140 -> if (body + 2 <= chunkEnd) {
                        val declared = bb.getShort(body).toInt() and 0xFFFF
                        val maxFit = ((chunkEnd - (body + 2)) / 8).coerceAtLeast(0)
                        val count = minOf(declared, maxFit)
                        val uvs = FloatArray(count * 2)
                        var p = body + 2
                        for (i in 0 until count) {
                            uvs[i * 2] = bb.getFloat(p)
                            uvs[i * 2 + 1] = bb.getFloat(p + 4)
                            p += 8
                        }
                        pendingUvs = uvs
                    }
                }
                off = chunkEnd
            }
        }

        walkChunks(6, limit)
        flushMesh()
        val sceneName = meshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName)
        return UniversalScene3D(
            sourceFormat = FileFormatId.FMT_3DS,
            name = sceneName,
            meshes = meshes,
            materials = materials,
            textures = textures,
            dependencies = deps,
            warnings = warnings.distinct(),
            metadata = mapOf("normalNote" to "3DS binary does not store explicit vertex normals; smooth normals computed from geometry.")
        )
    }

    fun export3ds(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_3ds" }
        val editorChildren = ByteArrayOutputStream()
        val companionFiles = LinkedHashMap<String, ByteArray>()
        val texById = scene.textures.associateBy { it.id }

        val matNamesByIdx = HashMap<Int, String>()
        if (options.includeMaterials && scene.materials.isNotEmpty()) {
            scene.materials.forEachIndexed { mIdx, mat ->
                val rawClean = mat.name.replace(Regex("[^a-zA-Z0-9_]"), "_").ifBlank { "Mat_$mIdx" }
                val dosName = rawClean.take(15)
                val uniqueName = if (dosName in matNamesByIdx.values) "M${mIdx}_${dosName.take(11)}" else dosName
                matNamesByIdx[mIdx] = uniqueName

                val matBody = ByteArrayOutputStream()
                writeChunk(matBody, 0xA000, (uniqueName + "\u0000").toByteArray(Charsets.US_ASCII))

                val r = (mat.baseColorRgba.getOrElse(0) { 0.8f }.coerceIn(0f, 1f) * 255f).toInt()
                val g = (mat.baseColorRgba.getOrElse(1) { 0.8f }.coerceIn(0f, 1f) * 255f).toInt()
                val b = (mat.baseColorRgba.getOrElse(2) { 0.8f }.coerceIn(0f, 1f) * 255f).toInt()

                fun colorChunkBody(cr: Int, cg: Int, cb: Int): ByteArray = ByteArrayOutputStream().also { cbOut ->
                    writeChunk(cbOut, 0x0011, byteArrayOf(cr.toByte(), cg.toByte(), cb.toByte()))
                }.toByteArray()

                fun pctChunkBody(pct: Int): ByteArray = ByteArrayOutputStream().also { pbOut ->
                    val b2 = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(pct.coerceIn(0, 100).toShort()).array()
                    writeChunk(pbOut, 0x0030, b2)
                }.toByteArray()

                writeChunk(matBody, 0xA010, colorChunkBody((r * 0.2f).toInt(), (g * 0.2f).toInt(), (b * 0.2f).toInt()))
                writeChunk(matBody, 0xA020, colorChunkBody(r, g, b))
                val specVal = (mat.metallic.coerceIn(0f, 1f) * 255f).toInt().coerceAtLeast(32)
                writeChunk(matBody, 0xA030, colorChunkBody(specVal, specVal, specVal))
                writeChunk(matBody, 0xA040, pctChunkBody(((1f - mat.roughness).coerceIn(0f, 1f) * 100f).toInt()))
                writeChunk(matBody, 0xA050, pctChunkBody(((1f - mat.opacity).coerceIn(0f, 1f) * 100f).toInt()))

                if (options.includeTextures) {
                    val tex = mat.baseColorTextureId?.let { texById[it] }
                    val texBytes = tex?.encodedBytes
                    if (texBytes != null && texBytes.isNotEmpty()) {
                        val texFileName = "tex_${mIdx}.png"
                        companionFiles[texFileName] = texBytes
                        val mapBody = ByteArrayOutputStream()
                        writeChunk(mapBody, 0x0030, ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(100).array())
                        writeChunk(mapBody, 0xA300, (texFileName + "\u0000").toByteArray(Charsets.US_ASCII))
                        writeChunk(matBody, 0xA200, mapBody.toByteArray())
                    }
                }
                writeChunk(editorChildren, 0xAFFF, matBody.toByteArray())
            }
        }

        scene.meshes.forEachIndexed { idx, mesh ->
            val vCount = mesh.vertexCount.coerceAtMost(65535)
            val tCount = mesh.triangleCount.coerceAtMost(65535)
            val triBody = ByteArrayOutputStream()

            // 0x4110 Vertices (Z-up 3DS convention)
            val vBuf = ByteBuffer.allocate(2 + vCount * 12).order(ByteOrder.LITTLE_ENDIAN)
            vBuf.putShort(vCount.toShort())
            val s = options.scaleFactor
            for (i in 0 until vCount) {
                vBuf.putFloat(mesh.positions[i * 3] * s)
                vBuf.putFloat(-mesh.positions[i * 3 + 2] * s)
                vBuf.putFloat(mesh.positions[i * 3 + 1] * s)
            }
            writeChunk(triBody, 0x4110, vBuf.array())

            // 0x4120 Faces + nested 0x4130 (material group) & 0x4150 (smoothing group)
            val faceChunkStream = ByteArrayOutputStream()
            val fBuf = ByteBuffer.allocate(2 + tCount * 8).order(ByteOrder.LITTLE_ENDIAN)
            fBuf.putShort(tCount.toShort())
            for (t in 0 until tCount) {
                fBuf.putShort(mesh.indices[t * 3].toShort())
                fBuf.putShort(mesh.indices[t * 3 + 1].toShort())
                fBuf.putShort(mesh.indices[t * 3 + 2].toShort())
                fBuf.putShort(0x0007.toShort())
            }
            faceChunkStream.write(fBuf.array())
            if (options.includeMaterials && tCount > 0) {
                val mName = matNamesByIdx[mesh.materialIndex]
                if (mName != null) {
                    val mgBuf = ByteArrayOutputStream()
                    mgBuf.write((mName + "\u0000").toByteArray(Charsets.US_ASCII))
                    val idxBuf = ByteBuffer.allocate(2 + tCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                    idxBuf.putShort(tCount.toShort())
                    for (t in 0 until tCount) idxBuf.putShort(t.toShort())
                    mgBuf.write(idxBuf.array())
                    writeChunk(faceChunkStream, 0x4130, mgBuf.toByteArray())
                }
            }
            if (tCount > 0) {
                val sgBuf = ByteBuffer.allocate(tCount * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (t in 0 until tCount) sgBuf.putInt(1)
                writeChunk(faceChunkStream, 0x4150, sgBuf.array())
            }
            writeChunk(triBody, 0x4120, faceChunkStream.toByteArray())

            // 0x4140 UVs if present
            mesh.uvs?.takeIf { it.size >= vCount * 2 }?.let { uvs ->
                val uBuf = ByteBuffer.allocate(2 + vCount * 8).order(ByteOrder.LITTLE_ENDIAN)
                uBuf.putShort(vCount.toShort())
                for (i in 0 until vCount) {
                    uBuf.putFloat(uvs[i * 2]); uBuf.putFloat(uvs[i * 2 + 1])
                }
                writeChunk(triBody, 0x4140, uBuf.array())
            }

            val triChunk = ByteArrayOutputStream().also { writeChunk(it, 0x4100, triBody.toByteArray()) }.toByteArray()
            val objBody = ByteArrayOutputStream()
            objBody.write((mesh.name.ifBlank { "Mesh_$idx" }.take(24) + "\u0000").toByteArray(Charsets.US_ASCII))
            objBody.write(triChunk)
            writeChunk(editorChildren, 0x4000, objBody.toByteArray())
        }

        val editorChunk = ByteArrayOutputStream().also { writeChunk(it, 0x3D3D, editorChildren.toByteArray()) }.toByteArray()
        val mainChunk = ByteArrayOutputStream().also { writeChunk(it, 0x4D4D, editorChunk) }.toByteArray()
        return UniversalExportOutput(FileFormatId.FMT_3DS, "$cleanBase.3ds", mainChunk, companionFiles = companionFiles)
    }

    private fun writeChunk(out: ByteArrayOutputStream, chunkId: Int, body: ByteArray) {
        val hdr = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
        hdr.putShort(chunkId.toShort())
        hdr.putInt(6 + body.size)
        out.write(hdr.array())
        out.write(body)
    }

    // ==================== FBX ASCII & BINARY CODEC ====================

    fun importFbx(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        val isBinary = bytes.size >= 27 && String(bytes, 0, 18, Charsets.US_ASCII) == "Kaydara FBX Binary"
        return if (isBinary) parseBinaryFbx(bytes, fileName) else parseAsciiFbx(bytes, fileName, siblingFiles)
    }

    private data class FbxCurveData(
        val id: Long,
        val timesSec: FloatArray,
        val values: FloatArray,
        val interpolationMode: String
    )

    private fun parseAsciiFbx(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        val text = String(bytes, Charsets.UTF_8)
        val rawMeshes = ArrayList<UniversalMesh>()
        val geomIds = ArrayList<Long>()
        val warnings = ArrayList<String>()
        val deps = ArrayList<DependencyRef>()

        // 1. Parse Geometry blocks
        var searchPos = 0
        while (true) {
            val geomStart = text.indexOf("Geometry:", searchPos)
            if (geomStart < 0) break
            val openIdx = text.indexOf('{', geomStart)
            val blockEnd = findMatchingBrace(text, openIdx) ?: break
            val block = text.substring(geomStart, blockEnd)
            val header = text.substring(geomStart, minOf(openIdx, text.length))
            val geomId = Regex("""Geometry:\s*(\d+)""").find(header)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: (100_000L + rawMeshes.size * 10L)
            val name = Regex("Geometry::([^\"\\r\\n]+)").find(header)?.groupValues?.getOrNull(1) ?: "FbxMesh_${rawMeshes.size}"

            val verts = extractFbxArrayBlock(block, "Vertices:")?.let { parseDoubleFloats(it) }
            val polyIdx = extractFbxArrayBlock(block, "PolygonVertexIndex:")?.let { parseInts(it) }
            val uvBlock = extractFbxArrayBlock(block, "UV:")
            val nrmBlock = extractFbxArrayBlock(block, "Normals:")

            if (verts != null && polyIdx != null && verts.size >= 9) {
                val tris = triangulateFbxPolygons(polyIdx)
                if (tris.size >= 3) {
                    val vCount = verts.size / 3
                    val layerUvRegex = Regex("""LayerElementUV:\s*(\d+)\s*\{""")
                    val parsedChannels = ArrayList<Pair<String, FloatArray>>()
                    for (lm in layerUvRegex.findAll(block)) {
                        val bStart = block.indexOf('{', lm.range.first)
                        val bEnd = findMatchingBrace(block, bStart) ?: continue
                        val sub = block.substring(bStart, bEnd)
                        val chName = Regex("""Name:\s*"([^"]*)"""").find(sub)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() } ?: "UVMap${if (parsedChannels.isEmpty()) "" else ".${parsedChannels.size}"}"
                        val arrStr = extractFbxArrayBlock(sub, "UV:")
                        val arr = arrStr?.let { parseDoubleFloats(it) }?.takeIf { it.size >= vCount * 2 }?.copyOf(vCount * 2)
                        if (arr != null) parsedChannels += chName to arr
                    }
                    val uvs = parsedChannels.firstOrNull()?.second
                        ?: uvBlock?.let { parseDoubleFloats(it) }?.takeIf { it.size >= vCount * 2 }?.copyOf(vCount * 2)
                    val primaryUvName = parsedChannels.firstOrNull()?.first ?: "UVMap"
                    val extraUvs = if (parsedChannels.size > 1) {
                        parsedChannels.drop(1).mapIndexed { i, (cn, arr) ->
                            UniversalUvChannel(cn, i + 1, arr, cn.contains("lightmap", true))
                        }
                    } else emptyList()
                    val norms = nrmBlock?.let { parseDoubleFloats(it) }?.takeIf { it.size >= verts.size }?.copyOf(verts.size)
                    geomIds += geomId
                    rawMeshes += UniversalMesh(
                        id = "fbx_${rawMeshes.size}",
                        name = name,
                        positions = verts,
                        normals = norms,
                        uvs = uvs,
                        colors = null,
                        indices = tris,
                        uvChannelName = primaryUvName,
                        extraUvChannels = extraUvs
                    )
                }
            }
            searchPos = blockEnd
        }

        // 2. Parse OO and OP Connections cleanly (preserving multi-target relationships)
        val ooSrcToDsts = HashMap<Long, MutableList<Long>>()
        val ooDstToSrcs = HashMap<Long, MutableList<Long>>()
        val opConns = ArrayList<Triple<Long, Long, String>>()
        val ooRegex = Regex("""C:\s*"OO"\s*,\s*(\d+)\s*,\s*(\d+)""")
        for (cm in ooRegex.findAll(text)) {
            val s = cm.groupValues[1].toLongOrNull() ?: continue
            val d = cm.groupValues[2].toLongOrNull() ?: continue
            ooSrcToDsts.getOrPut(s) { ArrayList() }.add(d)
            ooDstToSrcs.getOrPut(d) { ArrayList() }.add(s)
        }
        val opRegex = Regex("""C:\s*"OP"\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*"([^"]+)"""")
        for (cm in opRegex.findAll(text)) {
            val s = cm.groupValues[1].toLongOrNull() ?: continue
            val d = cm.groupValues[2].toLongOrNull() ?: continue
            opConns += Triple(s, d, cm.groupValues[3])
        }

        // 3. Parse Video & Texture objects
        val videoBytesById = HashMap<Long, Pair<String, ByteArray>>()
        val videoRegex = Regex("""Video:\s*(\d+),\s*"Video::([^"]*)"[^\{]*\{""")
        for (vm in videoRegex.findAll(text)) {
            val vid = vm.groupValues[1].toLongOrNull() ?: continue
            val vName = vm.groupValues[2]
            val endIdx = findMatchingBrace(text, text.indexOf('{', vm.range.first)) ?: continue
            val vBlock = text.substring(vm.range.first, endIdx)
            val relFile = Regex("""RelativeFilename:\s*"([^"]+)"""").find(vBlock)?.groupValues?.getOrNull(1)
            val filePath = Regex("""FileName:\s*"([^"]+)"""").find(vBlock)?.groupValues?.getOrNull(1)
            val chosen = relFile ?: filePath ?: vName
            val contentB64 = Regex("""Content:\s*"([^"]+)"""").find(vBlock)?.groupValues?.getOrNull(1)
            val decoded = if (!contentB64.isNullOrBlank()) {
                runCatching { Base64.getDecoder().decode(contentB64.replace(Regex("\\s+"), "")) }.getOrNull()
            } else {
                lookupSiblingFile(siblingFiles, chosen) ?: filePath?.let { lookupSiblingFile(siblingFiles, it) }
            }
            if (decoded != null) {
                videoBytesById[vid] = chosen to decoded
            }
        }

        val textures = ArrayList<UniversalTexture>()
        val texIdByFbxId = HashMap<Long, String>()
        val texRegex = Regex("""Texture:\s*(\d+),\s*"Texture::([^"]*)"[^\{]*\{""")
        for (tm in texRegex.findAll(text)) {
            val tidFbx = tm.groupValues[1].toLongOrNull() ?: continue
            val tName = tm.groupValues[2].ifBlank { "fbx_tex_$tidFbx" }
            val endIdx = findMatchingBrace(text, text.indexOf('{', tm.range.first)) ?: continue
            val tBlock = text.substring(tm.range.first, endIdx)
            val relFile = Regex("""RelativeFilename:\s*"([^"]+)"""").find(tBlock)?.groupValues?.getOrNull(1)
            val filePath = Regex("""FileName:\s*"([^"]+)"""").find(tBlock)?.groupValues?.getOrNull(1)
            val linkedVid = ooDstToSrcs[tidFbx]?.firstOrNull { it in videoBytesById }
            val rawRef = relFile ?: filePath ?: videoBytesById[linkedVid]?.first ?: tName
            val base = rawRef.substringAfterLast('/').substringAfterLast('\\')
            val resolvedBytes = linkedVid?.let { videoBytesById[it]?.second }
                ?: lookupSiblingFile(siblingFiles, rawRef)
                ?: filePath?.let { lookupSiblingFile(siblingFiles, it) }
            deps += DependencyRef(rawRef, "FBX Texture", resolvedBytes != null, base.takeIf { resolvedBytes != null })
            if (resolvedBytes != null) {
                val utId = "fbx_tex_${textures.size}"
                textures += UniversalTexture(utId, base.ifBlank { tName }, guessImageMime(base), encodedBytes = resolvedBytes)
                texIdByFbxId[tidFbx] = utId
            } else if (relFile != null || filePath != null) {
                warnings += "Missing FBX companion texture '$rawRef'."
            }
        }

        // 4. Parse Material blocks + OP texture links
        val materials = ArrayList<UniversalMaterial>()
        val matIdxByFbxId = HashMap<Long, Int>()
        val matRegex = Regex("""Material:\s*(\d+),\s*"Material::([^"]*)"[^\{]*\{""")
        for (mm in matRegex.findAll(text)) {
            val mFbxId = mm.groupValues[1].toLongOrNull() ?: continue
            val mName = mm.groupValues[2].ifBlank { "FBXMat_${materials.size}" }
            val endIdx = findMatchingBrace(text, text.indexOf('{', mm.range.first)) ?: continue
            val mBlock = text.substring(mm.range.first, endIdx)

            val diff = extractFbxPropVec3(mBlock, "DiffuseColor") ?: floatArrayOf(0.8f, 0.8f, 0.82f)
            val diffFactor = extractFbxPropFloat(mBlock, "DiffuseFactor") ?: 1f
            val emissive = extractFbxPropVec3(mBlock, "EmissiveColor") ?: floatArrayOf(0f, 0f, 0f)
            val emissiveFactor = extractFbxPropFloat(mBlock, "EmissiveFactor") ?: 1f
            val spec = extractFbxPropVec3(mBlock, "SpecularColor")
            val shiny = extractFbxPropFloat(mBlock, "ShininessExponent") ?: extractFbxPropFloat(mBlock, "Shininess")
            val opacity = extractFbxPropFloat(mBlock, "Opacity")
                ?: extractFbxPropFloat(mBlock, "TransparencyFactor")?.let { 1f - it }
                ?: 1f

            var baseTex: String? = null
            var normTex: String? = null
            var emissiveTex: String? = null
            var mrTex: String? = null
            for ((src, dst, prop) in opConns) {
                if (dst == mFbxId && src in texIdByFbxId) {
                    val uTexId = texIdByFbxId[src]
                    when {
                        prop.contains("Diffuse", true) || prop.contains("BaseColor", true) -> baseTex = uTexId
                        prop.contains("Normal", true) || prop.contains("Bump", true) -> normTex = uTexId
                        prop.contains("Emissive", true) -> emissiveTex = uTexId
                        prop.contains("Roughness", true) || prop.contains("Shininess", true) || prop.contains("Metallic", true) -> mrTex = uTexId
                    }
                }
            }

            val metallic = spec?.let { ((it[0] + it[1] + it[2]) / 3f).coerceIn(0f, 1f) } ?: 0.05f
            val roughness = if (shiny != null) (1f - (shiny / 128f).coerceIn(0f, 1f)).coerceIn(0.05f, 1f) else 0.5f
            matIdxByFbxId[mFbxId] = materials.size
            materials += UniversalMaterial(
                id = "fbx_mat_${materials.size}",
                name = mName,
                baseColorRgba = floatArrayOf(
                    (diff[0] * diffFactor).coerceIn(0f, 1f),
                    (diff[1] * diffFactor).coerceIn(0f, 1f),
                    (diff[2] * diffFactor).coerceIn(0f, 1f),
                    opacity.coerceIn(0f, 1f)
                ),
                metallic = metallic,
                roughness = roughness,
                emissionRgb = floatArrayOf(emissive[0] * emissiveFactor, emissive[1] * emissiveFactor, emissive[2] * emissiveFactor),
                opacity = opacity.coerceIn(0f, 1f),
                baseColorTextureId = baseTex,
                normalTextureId = normTex,
                metallicRoughnessTextureId = mrTex,
                emissiveTextureId = emissiveTex
            )
        }

        // 5. Parse All Model nodes (Mesh, Null, LimbNode) + transforms
        val modelRegex = Regex("""Model:\s*(\d+),\s*"Model::([^"]*)",\s*"([^"]+)"\s*\{""")
        val limbIds = ArrayList<Pair<Long, String>>()
        val fbxModelIdToNodeId = HashMap<Long, String>()
        data class ParsedModel(
            val fbxId: Long,
            val name: String,
            val kind: String,
            val tr: DoubleArray,
            val rotDeg: FloatArray,
            val scl: DoubleArray
        )
        val parsedModels = ArrayList<ParsedModel>()
        for (mm in modelRegex.findAll(text)) {
            val mId = mm.groupValues[1].toLongOrNull() ?: continue
            val mName = mm.groupValues[2].ifBlank { "Model_$mId" }
            val mKind = mm.groupValues[3]
            val endIdx = findMatchingBrace(text, text.indexOf('{', mm.range.first)) ?: (mm.range.last + 200)
            val block = text.substring(mm.range.first, minOf(endIdx, text.length))
            val t = extractFbxPropVec3(block, "Lcl Translation")?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                ?: doubleArrayOf(0.0, 0.0, 0.0)
            val r = extractFbxPropVec3(block, "Lcl Rotation") ?: floatArrayOf(0f, 0f, 0f)
            val s = extractFbxPropVec3(block, "Lcl Scaling")?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                ?: doubleArrayOf(1.0, 1.0, 1.0)
            parsedModels += ParsedModel(mId, mName, mKind, t, r, s)
            if (mKind.equals("LimbNode", ignoreCase = true)) {
                fbxModelIdToNodeId[mId] = "fbx_joint_${limbIds.size}"
                limbIds += mId to mName
            } else {
                fbxModelIdToNodeId[mId] = "fbx_node_$mId"
            }
        }

        // Link Geometry -> Model -> Material
        val geomIdToMeshIdx = geomIds.withIndex().associate { (idx, gid) -> gid to idx }
        val meshIdxToModelId = HashMap<Int, Long>()
        val modelIdToMeshIndices = HashMap<Long, MutableList<Int>>()
        geomIds.forEachIndexed { mIdx, gId ->
            val parentIds = ooSrcToDsts[gId].orEmpty()
            val ownerModel = parentIds.firstOrNull { it in fbxModelIdToNodeId }
            if (ownerModel != null) {
                meshIdxToModelId[mIdx] = ownerModel
                modelIdToMeshIndices.getOrPut(ownerModel) { ArrayList() }.add(mIdx)
            }
        }
        val finalMeshes = rawMeshes.mapIndexed { mIdx, m ->
            val ownerModel = meshIdxToModelId[mIdx]
            val matIdx = ownerModel?.let { modId ->
                ooDstToSrcs[modId]?.firstNotNullOfOrNull { matIdxByFbxId[it] }
            } ?: 0
            m.copy(materialIndex = matIdx)
        }.toMutableList()

        // 6. LimbNodes + Skin Clusters
        val jointNodes = parsedModels.filter { it.kind.equals("LimbNode", ignoreCase = true) }.map { pm ->
            val parentFbx = ooSrcToDsts[pm.fbxId]?.firstOrNull { p -> p in fbxModelIdToNodeId && p != 0L }
            UniversalNode3D(
                id = fbxModelIdToNodeId[pm.fbxId]!!,
                name = pm.name,
                parentId = parentFbx?.let { fbxModelIdToNodeId[it] },
                translation = pm.tr,
                rotationEulerDeg = pm.rotDeg,
                scale = pm.scl,
                extraAttributes = mapOf("isJoint" to "true")
            )
        }

        val clusterRegex = Regex("""Deformer:\s*(\d+),\s*"SubDeformer::([^"]+)",\s*"Cluster"\s*\{""")
        val clusterList = clusterRegex.findAll(text).toList()
        val skinRegex = Regex("""Deformer:\s*(\d+),\s*"Deformer::[^"]*",\s*"Skin"\s*\{""")
        val skinIdToMeshIdx = HashMap<Long, Int>()
        for (sm in skinRegex.findAll(text)) {
            val sId = sm.groupValues[1].toLongOrNull() ?: continue
            val gId = ooSrcToDsts[sId]?.firstOrNull { it in geomIdToMeshIdx }
            skinIdToMeshIdx[sId] = gId?.let { geomIdToMeshIdx[it] } ?: 0
        }

        val skins = ArrayList<UniversalSkin>()
        val skinnedMeshes = HashSet<Int>()
        if (limbIds.isNotEmpty() || clusterList.isNotEmpty()) {
            val limbIdSet = limbIds.map { it.first }.toSet()
            val limbIndexById = limbIds.withIndex().associate { (i, p) -> p.first to i }
            val limbNameToIndex = limbIds.withIndex().associate { (i, p) -> p.second to i }
            val jointNames = limbIds.map { it.second }.ifEmpty { clusterList.map { it.groupValues[2].removePrefix("Cluster_") } }
            val parentJointIndices = limbIds.map { (id, _) ->
                val p = ooSrcToDsts[id]?.firstOrNull { it in limbIdSet }
                if (p != null) limbIndexById[p] ?: -1 else -1
            }

            if (finalMeshes.isNotEmpty() && clusterList.isNotEmpty()) {
                val perMeshPerVert = Array(finalMeshes.size) { mIdx ->
                    Array(finalMeshes[mIdx].vertexCount) { ArrayList<Pair<Int, Float>>(4) }
                }
                val touchedMeshes = HashSet<Int>()
                clusterList.forEachIndexed { cIdx, cm ->
                    val cId = cm.groupValues[1].toLongOrNull() ?: -1L
                    val parentSkinId = ooSrcToDsts[cId]?.firstOrNull { it in skinIdToMeshIdx }
                    val targetMeshIdx = (parentSkinId?.let { skinIdToMeshIdx[it] } ?: 0).coerceIn(0, finalMeshes.size - 1)
                    val vCount = finalMeshes[targetMeshIdx].vertexCount

                    val cBlockEnd = findMatchingBrace(text, text.indexOf('{', cm.range.first)) ?: cm.range.last
                    val cBlock = text.substring(cm.range.first, minOf(cBlockEnd, text.length))
                    val cVerts = extractFbxArrayBlock(cBlock, "Indexes:")?.let { parseInts(it) } ?: IntArray(0)
                    val cWeights = extractFbxArrayBlock(cBlock, "Weights:")?.let { parseDoubleFloats(it) } ?: FloatArray(0)
                    val linkedLimbIdx = ooDstToSrcs[cId]?.firstNotNullOfOrNull { limbIndexById[it] }
                    val rawName = cm.groupValues[2].removePrefix("Cluster_")
                    val jIdx = linkedLimbIdx ?: limbNameToIndex[rawName] ?: cIdx.coerceAtMost((jointNames.size - 1).coerceAtLeast(0))
                    val pv = perMeshPerVert[targetMeshIdx]
                    for (k in 0 until minOf(cVerts.size, cWeights.size)) {
                        val vi = cVerts[k]
                        if (vi in 0 until vCount && cWeights[k] > 1e-4f) {
                            pv[vi] += jIdx to cWeights[k]
                            touchedMeshes += targetMeshIdx
                        }
                    }
                }
                for (mIdx in touchedMeshes) {
                    val mesh = finalMeshes[mIdx]
                    val vCount = mesh.vertexCount
                    val pv = perMeshPerVert[mIdx]
                    val jIndices = IntArray(vCount * 4)
                    val jWeights = FloatArray(vCount * 4)
                    for (v in 0 until vCount) {
                        val top = pv[v].sortedByDescending { it.second }.take(4)
                        val sum = top.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
                        top.forEachIndexed { slot, (ji, w) ->
                            jIndices[v * 4 + slot] = ji
                            jWeights[v * 4 + slot] = w / sum
                        }
                    }
                    finalMeshes[mIdx] = mesh.copy(jointIndices = jIndices, jointWeights = jWeights)
                    skinnedMeshes += mIdx
                }
            }

            skins += UniversalSkin(
                id = "fbx_skin_0",
                name = "FBXSkin",
                jointNames = jointNames,
                parentJointIndices = parentJointIndices,
                jointNodeIds = limbIds.indices.map { "fbx_joint_$it" }
            )
        }

        // 7. Reconstruct Scene Nodes (preserving Model hierarchy, transforms, and multi-mesh attachment)
        val nonJointModels = parsedModels.filterNot { it.kind.equals("LimbNode", ignoreCase = true) }
        val sceneNodes = if (nonJointModels.isNotEmpty()) {
            val attachedMeshes = HashSet<Int>()
            val list = nonJointModels.map { pm ->
                val mIdxs = modelIdToMeshIndices[pm.fbxId].orEmpty()
                attachedMeshes.addAll(mIdxs)
                val parentFbx = ooSrcToDsts[pm.fbxId]?.firstOrNull { p -> p in fbxModelIdToNodeId && p != 0L }
                val hasSkinned = mIdxs.any { it in skinnedMeshes || (skins.isNotEmpty() && it == 0) }
                UniversalNode3D(
                    id = fbxModelIdToNodeId[pm.fbxId]!!,
                    name = pm.name,
                    parentId = parentFbx?.let { fbxModelIdToNodeId[it] },
                    meshIndices = mIdxs,
                    translation = pm.tr,
                    rotationEulerDeg = pm.rotDeg,
                    scale = pm.scl,
                    skinIndex = if (skins.isNotEmpty() && hasSkinned) 0 else null
                )
            }.toMutableList()
            finalMeshes.forEachIndexed { idx, m ->
                if (idx !in attachedMeshes) {
                    list += UniversalNode3D(
                        id = "fbx_node_$idx",
                        name = m.name,
                        meshIndices = listOf(idx),
                        skinIndex = if (skins.isNotEmpty() && (idx in skinnedMeshes || idx == 0)) 0 else null
                    )
                }
            }
            list
        } else {
            finalMeshes.mapIndexed { idx, m ->
                UniversalNode3D(
                    id = "fbx_node_$idx",
                    name = m.name,
                    meshIndices = listOf(idx),
                    skinIndex = if (skins.isNotEmpty() && (idx in skinnedMeshes || idx == 0)) 0 else null
                )
            }
        }

        // 8. Parse AnimationStack -> AnimationLayer -> AnimationCurveNode -> AnimationCurve
        val kTimeSec = 46186158000.0
        val curvesById = HashMap<Long, FbxCurveData>()
        val curveRegex = Regex("""AnimationCurve:\s*(\d+),\s*"AnimCurve::[^"]*"[^\{]*\{""")
        for (cm in curveRegex.findAll(text)) {
            val cid = cm.groupValues[1].toLongOrNull() ?: continue
            val endIdx = findMatchingBrace(text, text.indexOf('{', cm.range.first)) ?: continue
            val block = text.substring(cm.range.first, endIdx)
            val ktStr = extractFbxArrayBlock(block, "KeyTime:") ?: continue
            val kvStr = extractFbxArrayBlock(block, "KeyValueFloat:") ?: continue
            val timesLong = parseLongs(ktStr)
            val vals = parseDoubleFloats(kvStr)
            val flags = extractFbxArrayBlock(block, "KeyAttrFlags:")?.let { parseLongs(it) } ?: LongArray(0)
            val interp = when {
                flags.any { (it and 0x00000002L) != 0L } -> "STEP"
                flags.any { (it and 0x00000008L) != 0L } -> "CUBICSPLINE"
                else -> "LINEAR"
            }
            val n = minOf(timesLong.size, vals.size)
            if (n > 0) {
                val tSec = FloatArray(n) { i -> (timesLong[i].toDouble() / kTimeSec).toFloat() }
                curvesById[cid] = FbxCurveData(cid, tSec, vals.copyOf(n), interp)
            }
        }

        val curveNodeDefaultVec = HashMap<Long, FloatArray>()
        val cnRegex = Regex("""AnimationCurveNode:\s*(\d+),\s*"AnimCurveNode::([^"]*)"[^\{]*\{""")
        for (cnm in cnRegex.findAll(text)) {
            val cnId = cnm.groupValues[1].toLongOrNull() ?: continue
            val endIdx = findMatchingBrace(text, text.indexOf('{', cnm.range.first)) ?: continue
            val block = text.substring(cnm.range.first, endIdx)
            val dx = extractFbxPropFloat(block, "d|X") ?: 0f
            val dy = extractFbxPropFloat(block, "d|Y") ?: 0f
            val dz = extractFbxPropFloat(block, "d|Z") ?: 0f
            curveNodeDefaultVec[cnId] = floatArrayOf(dx, dy, dz)
        }

        val animations = ArrayList<UniversalAnimationClip>()
        val stackRegex = Regex("""AnimationStack:\s*(\d+),\s*"AnimStack::([^"]*)"[^\{]*\{""")
        val stackMatches = stackRegex.findAll(text).toList()

        fun buildTracksForCurveNodes(cnIds: Collection<Long>): Pair<List<UniversalKeyframeTrack>, Float> {
            val tracks = ArrayList<UniversalKeyframeTrack>()
            var maxT = 0f
            for (cnId in cnIds) {
                val targetOp = opConns.firstOrNull { (s, d, _) -> s == cnId && d in fbxModelIdToNodeId } ?: continue
                val targetNodeId = fbxModelIdToNodeId[targetOp.second] ?: continue
                val propNameRaw = targetOp.third
                val normProp = when {
                    propNameRaw.contains("Translation", true) -> "translation"
                    propNameRaw.contains("Rotation", true) -> "rotation"
                    propNameRaw.contains("Scaling", true) || propNameRaw.contains("Scale", true) -> "scale"
                    else -> continue
                }
                val defVec = curveNodeDefaultVec[cnId] ?: if (normProp == "scale") floatArrayOf(1f, 1f, 1f) else floatArrayOf(0f, 0f, 0f)
                var cx: FbxCurveData? = null; var cy: FbxCurveData? = null; var cz: FbxCurveData? = null
                for ((src, dst, axisProp) in opConns) {
                    if (dst == cnId && src in curvesById) {
                        when (axisProp) {
                            "d|X" -> cx = curvesById[src]
                            "d|Y" -> cy = curvesById[src]
                            "d|Z" -> cz = curvesById[src]
                        }
                    }
                }
                if (cx == null && cy == null && cz == null) continue
                val uniqueTimes = ((cx?.timesSec?.toList().orEmpty() + cy?.timesSec?.toList().orEmpty() + cz?.timesSec?.toList().orEmpty())
                    .distinct().sorted()).toFloatArray()
                if (uniqueTimes.isEmpty()) continue
                maxT = maxOf(maxT, uniqueTimes.last())
                val interp = (cx ?: cy ?: cz)!!.interpolationMode

                fun sampleCurve(c: FbxCurveData?, t: Float, defVal: Float): Float {
                    if (c == null || c.timesSec.isEmpty()) return defVal
                    if (t <= c.timesSec.first()) return c.values.first()
                    if (t >= c.timesSec.last()) return c.values.last()
                    for (i in 0 until c.timesSec.lastIndex) {
                        val t0 = c.timesSec[i]; val t1 = c.timesSec[i + 1]
                        if (t <= t1) {
                            if (interp == "STEP" || t1 <= t0 + 1e-6f) return c.values[i]
                            val alpha = (t - t0) / (t1 - t0)
                            return c.values[i] + (c.values[i + 1] - c.values[i]) * alpha
                        }
                    }
                    return c.values.last()
                }

                if (normProp == "rotation") {
                    val outQ = FloatArray(uniqueTimes.size * 4)
                    uniqueTimes.forEachIndexed { ti, t ->
                        val rx = sampleCurve(cx, t, defVec[0])
                        val ry = sampleCurve(cy, t, defVec[1])
                        val rz = sampleCurve(cz, t, defVec[2])
                        val q = InterpolationEngine.eulerDegToQuat(rx, ry, rz)
                        outQ[ti * 4] = q.x; outQ[ti * 4 + 1] = q.y; outQ[ti * 4 + 2] = q.z; outQ[ti * 4 + 3] = q.w
                    }
                    tracks += UniversalKeyframeTrack(targetNodeId, "rotation", uniqueTimes, outQ, 4, interp)
                } else {
                    val outV = FloatArray(uniqueTimes.size * 3)
                    uniqueTimes.forEachIndexed { ti, t ->
                        outV[ti * 3] = sampleCurve(cx, t, defVec[0])
                        outV[ti * 3 + 1] = sampleCurve(cy, t, defVec[1])
                        outV[ti * 3 + 2] = sampleCurve(cz, t, defVec[2])
                    }
                    tracks += UniversalKeyframeTrack(targetNodeId, normProp, uniqueTimes, outV, 3, interp)
                }
            }
            return tracks to maxT
        }

        if (stackMatches.isNotEmpty()) {
            stackMatches.forEachIndexed { idx, sm ->
                val stackId = sm.groupValues[1].toLongOrNull() ?: return@forEachIndexed
                val clipName = sm.groupValues[2].ifBlank { "FBXAnim_$idx" }
                val endIdx = findMatchingBrace(text, text.indexOf('{', sm.range.first)) ?: (sm.range.last + 200)
                val sBlock = text.substring(sm.range.first, minOf(endIdx, text.length))
                val localStopTicks = Regex("""P:\s*"LocalStop"[^,]*,[^,]*,[^,]*,\s*([-+0-9]+)""")
                    .find(sBlock)?.groupValues?.getOrNull(1)?.toLongOrNull()
                val layerIds = ooDstToSrcs[stackId].orEmpty()
                val cnIds = layerIds.flatMap { lid -> ooDstToSrcs[lid].orEmpty() }
                val (tracks, maxT) = buildTracksForCurveNodes(cnIds)
                if (tracks.isNotEmpty()) {
                    val dur = localStopTicks?.let { (it.toDouble() / kTimeSec).toFloat() }?.takeIf { it > 0f } ?: maxT.coerceAtLeast(0.1f)
                    animations += UniversalAnimationClip("fbx_clip_$idx", clipName, dur, tracks)
                }
            }
        } else if (curveNodeDefaultVec.isNotEmpty() && curvesById.isNotEmpty()) {
            val (tracks, maxT) = buildTracksForCurveNodes(curveNodeDefaultVec.keys)
            if (tracks.isNotEmpty()) {
                animations += UniversalAnimationClip("fbx_clip_0", "Action", maxT.coerceAtLeast(0.1f), tracks)
            }
        }

        val sceneName = finalMeshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName)
        return UniversalScene3D(
            sourceFormat = FileFormatId.FBX,
            name = sceneName,
            meshes = finalMeshes,
            materials = materials,
            textures = textures,
            nodes = sceneNodes + jointNodes,
            skins = skins,
            animations = animations,
            dependencies = deps,
            warnings = warnings.distinct(),
            metadata = mapOf(
                "variant" to "ASCII",
                "asciiSupportedFeatures" to "Geometry, Normals, Multi-UV, Hierarchy, Lcl Transforms, Materials, Textures, Skeleton, Skinning, Animation Curves (KeyAttrFlags)"
            )
        )
    }

    private fun parseBinaryFbx(bytes: ByteArray, fileName: String): UniversalScene3D {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val version = bb.getInt(23)
        val use64Offsets = version >= 7500
        val hdrSize = if (use64Offsets) 25 else 13

        val meshes = ArrayList<UniversalMesh>()
        var currentVerts: FloatArray? = null
        var currentPolyIdx: IntArray? = null
        var currentNormals: FloatArray? = null
        var currentUvs: FloatArray? = null

        fun flushGeom(name: String) {
            val v = currentVerts; val p = currentPolyIdx
            if (v != null && p != null && v.size >= 9) {
                val tris = triangulateFbxPolygons(p)
                if (tris.size >= 3) {
                    val vCount = v.size / 3
                    meshes += UniversalMesh(
                        id = "fbx_bin_${meshes.size}",
                        name = name,
                        positions = v,
                        normals = currentNormals?.takeIf { it.size == v.size },
                        uvs = currentUvs?.takeIf { it.size == vCount * 2 },
                        colors = null,
                        indices = tris
                    )
                }
            }
            currentVerts = null; currentPolyIdx = null; currentNormals = null; currentUvs = null
        }

        fun readNode(offset: Int, limit: Int): Int {
            if (offset + hdrSize > limit) return limit
            val endOffset64 = if (use64Offsets) bb.getLong(offset) else bb.getInt(offset).toLong() and 0xFFFFFFFFL
            val numProps64 = if (use64Offsets) bb.getLong(offset + 8) else bb.getInt(offset + 4).toLong() and 0xFFFFFFFFL
            val propListLen64 = if (use64Offsets) bb.getLong(offset + 16) else bb.getInt(offset + 8).toLong() and 0xFFFFFFFFL
            val nameLen = bytes[offset + hdrSize - 1].toInt() and 0xFF
            if (endOffset64 == 0L) return offset + hdrSize
            if (endOffset64 < (offset + hdrSize).toLong() || endOffset64 > bytes.size.toLong()) return limit
            val endOffset = endOffset64.coerceAtMost(limit.toLong()).toInt()
            val nameStart = offset + hdrSize
            val nodeName = if (nameStart + nameLen <= endOffset) String(bytes, nameStart, nameLen, Charsets.US_ASCII) else ""
            val propsStart = (nameStart + nameLen).coerceAtMost(endOffset)
            val propLen = propListLen64.coerceIn(0L, (endOffset - propsStart).toLong()).toInt()
            val childrenStart = (propsStart + propLen).coerceAtMost(endOffset)

            if (numProps64 > 0L && propsStart < endOffset) {
                val parsedProp = readFirstFbxProp(bytes, bb, propsStart, endOffset)
                when (nodeName) {
                    "Vertices" -> (parsedProp as? FloatArray)?.let { currentVerts = it }
                    "PolygonVertexIndex" -> (parsedProp as? IntArray)?.let { currentPolyIdx = it }
                    "Normals" -> (parsedProp as? FloatArray)?.let { currentNormals = it }
                    "UV" -> (parsedProp as? FloatArray)?.let { currentUvs = it }
                }
            }

            if (childrenStart < endOffset) {
                var childPos = childrenStart
                while (childPos + hdrSize <= endOffset) {
                    val next = readNode(childPos, endOffset)
                    if (next <= childPos) break
                    childPos = next
                    if (childPos + hdrSize <= endOffset) {
                        val peekEnd = if (use64Offsets) bb.getLong(childPos) else bb.getInt(childPos).toLong()
                        if (peekEnd == 0L) break
                    }
                }
            }
            if (nodeName == "Geometry") {
                flushGeom("FbxGeometry_${meshes.size}")
            }
            return endOffset
        }

        var cursor = 27
        while (cursor + hdrSize <= bytes.size) {
            val next = readNode(cursor, bytes.size)
            if (next <= cursor) break
            cursor = next
        }
        val nodes = meshes.mapIndexed { idx, m ->
            UniversalNode3D(id = "fbx_bin_node_$idx", name = m.name, meshIndices = listOf(idx))
        }
        return UniversalScene3D(
            sourceFormat = FileFormatId.FBX,
            name = meshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName),
            meshes = meshes,
            nodes = nodes,
            warnings = listOf("Binary FBX (v$version) unpacked geometry, normals, and UVs only. Binary material, texture, skeleton, skinning, and animation blocks are not unpacked (export ASCII FBX 7.4 or GLB for full scene transfer)."),
            metadata = mapOf(
                "variant" to "Binary v$version",
                "binarySupportedFeatures" to "Geometry, Normals, UVs"
            )
        )
    }

    private fun readFirstFbxProp(bytes: ByteArray, bb: ByteBuffer, pos: Int, limit: Int): Any? {
        if (pos + 1 > limit) return null
        val typeCode = bytes[pos].toInt().toChar()
        if (typeCode !in listOf('d', 'f', 'i', 'l')) return null
        if (pos + 13 > limit) return null
        val arrayLen = bb.getInt(pos + 1)
        val encoding = bb.getInt(pos + 5)
        val compressedLen = bb.getInt(pos + 9)
        val payloadStart = pos + 13
        if (arrayLen <= 0 || arrayLen > 2_000_000) return null

        val rawBytes = if (encoding == 1) {
            if (compressedLen <= 0 || payloadStart + compressedLen > limit) return null
            val out = ByteArray(arrayLen * if (typeCode == 'd' || typeCode == 'l') 8 else 4)
            val inf = Inflater()
            inf.setInput(bytes, payloadStart, compressedLen)
            val n = runCatching { inf.inflate(out) }.getOrDefault(0)
            inf.end()
            if (n <= 0) return null
            out
        } else {
            val elemSize = if (typeCode == 'd' || typeCode == 'l') 8 else 4
            val need = arrayLen.toLong() * elemSize
            if (need <= 0 || payloadStart + need > limit) return null
            bytes.copyOfRange(payloadStart, payloadStart + need.toInt())
        }

        val pbb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        return when (typeCode) {
            'd' -> FloatArray(arrayLen) { pbb.double.toFloat() }
            'f' -> FloatArray(arrayLen) { pbb.float }
            'i' -> IntArray(arrayLen) { pbb.int }
            'l' -> IntArray(arrayLen) { pbb.long.toInt() }
            else -> null
        }
    }

    fun exportFbx(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_fbx" }
        val sb = StringBuilder(4096)
        sb.appendLine("; FBX 7.4.0 project file generated by HEAVEN STUDIO")
        sb.appendLine("""FBXHeaderExtension:  { FBXHeaderVersion: 1003 FBXVersion: 7400 Creator: "HEAVEN STUDIO" }""")
        sb.appendLine("Objects:  {")
        val connections = StringBuilder()
        val companionFiles = LinkedHashMap<String, ByteArray>()
        val texById = scene.textures.associateBy { it.id }

        // 1. Geometries
        val geomIds = LongArray(scene.meshes.size)
        scene.meshes.forEachIndexed { idx, mesh ->
            val geomId = 100_000L + idx * 10L
            geomIds[idx] = geomId
            val s = options.scaleFactor
            val verts = FloatArray(mesh.positions.size) { k -> mesh.positions[k] * s }
            val polyIdx = IntArray(mesh.indices.size)
            for (t in mesh.indices.indices) {
                polyIdx[t] = if (t % 3 == 2) -(mesh.indices[t] + 1) else mesh.indices[t]
            }
            val cleanName = mesh.name.replace("\"", "").ifBlank { "Mesh_$idx" }
            sb.appendLine("""  Geometry: $geomId, "Geometry::$cleanName", "Mesh" {""")
            sb.appendLine("""    Vertices: *${verts.size} { a: ${verts.joinToString(",")} }""")
            sb.appendLine("""    PolygonVertexIndex: *${polyIdx.size} { a: ${polyIdx.joinToString(",")} }""")
            mesh.normals?.takeIf { it.size == mesh.positions.size }?.let { norms ->
                sb.appendLine("""    LayerElementNormal: 0 { Version: 101 MappingInformationType: "ByVertice" ReferenceInformationType: "Direct" Normals: *${norms.size} { a: ${norms.joinToString(",")} } }""")
            }
            mesh.uvs?.takeIf { it.size == mesh.vertexCount * 2 }?.let { uvs ->
                val chName = mesh.uvChannelName.replace("\"", "").ifBlank { "UVMap" }
                sb.appendLine("""    LayerElementUV: 0 { Version: 101 Name: "$chName" MappingInformationType: "ByVertice" ReferenceInformationType: "Direct" UV: *${uvs.size} { a: ${uvs.joinToString(",")} } }""")
            }
            mesh.extraUvChannels.take(7).forEachIndexed { eIdx, ch ->
                if (ch.uvs.size == mesh.vertexCount * 2) {
                    val slot = eIdx + 1
                    val chName = ch.name.replace("\"", "").ifBlank { "UVMap.$slot" }
                    sb.appendLine("""    LayerElementUV: $slot { Version: 101 Name: "$chName" MappingInformationType: "ByVertice" ReferenceInformationType: "Direct" UV: *${ch.uvs.size} { a: ${ch.uvs.joinToString(",")} } }""")
                }
            }
            if (options.includeMaterials && scene.materials.isNotEmpty()) {
                sb.appendLine("""    LayerElementMaterial: 0 { Version: 101 Name: "" MappingInformationType: "AllSame" ReferenceInformationType: "IndexToDirect" Materials: *1 { a: 0 } }""")
            }
            sb.appendLine("""    GeometryVersion: 124""")
            sb.appendLine("  }")
        }

        // 2. Materials & Textures
        val matIds = HashMap<Int, Long>()
        var texUid = 450_000L
        var videoUid = 470_000L
        val emittedTexBySrcId = HashMap<String, Long>()
        if (options.includeMaterials && scene.materials.isNotEmpty()) {
            scene.materials.forEachIndexed { mIdx, mat ->
                val matId = 400_000L + mIdx * 10L
                matIds[mIdx] = matId
                val cleanMatName = mat.name.replace("\"", "").ifBlank { "Mat_$mIdx" }
                val dr = mat.baseColorRgba.getOrElse(0) { 0.8f }
                val dg = mat.baseColorRgba.getOrElse(1) { 0.8f }
                val db = mat.baseColorRgba.getOrElse(2) { 0.8f }
                val er = mat.emissionRgb.getOrElse(0) { 0f }
                val eg = mat.emissionRgb.getOrElse(1) { 0f }
                val eb = mat.emissionRgb.getOrElse(2) { 0f }
                val shiny = ((1f - mat.roughness).coerceIn(0f, 1f) * 128f)
                val spec = mat.metallic.coerceIn(0f, 1f)

                sb.appendLine("""  Material: $matId, "Material::$cleanMatName", "" {""")
                sb.appendLine("""    Version: 102""")
                sb.appendLine("""    ShadingModel: "phong"""")
                sb.appendLine("""    MultiLayer: 0""")
                sb.appendLine("""    Properties70:  {""")
                sb.appendLine("""      P: "DiffuseColor", "Color", "", "A", $dr,$dg,$db""")
                sb.appendLine("""      P: "SpecularColor", "Color", "", "A", $spec,$spec,$spec""")
                sb.appendLine("""      P: "ShininessExponent", "Number", "", "A", $shiny""")
                sb.appendLine("""      P: "EmissiveColor", "Color", "", "A", $er,$eg,$eb""")
                sb.appendLine("""      P: "EmissiveFactor", "Number", "", "A", ${if (er + eg + eb > 0f) 1f else 0f}""")
                sb.appendLine("""      P: "Opacity", "Number", "", "A", ${mat.opacity}""")
                sb.appendLine("""    }""")
                sb.appendLine("""  }""")

                if (options.includeTextures) {
                    val slots = listOf(
                        "DiffuseColor" to mat.baseColorTextureId,
                        "NormalMap" to mat.normalTextureId,
                        "EmissiveColor" to mat.emissiveTextureId,
                        "ShininessExponent" to mat.metallicRoughnessTextureId
                    )
                    for ((propName, rawTexId) in slots) {
                        val ut = rawTexId?.let { texById[it] } ?: continue
                        val tBytes = ut.encodedBytes ?: continue
                        val fbxTexId = emittedTexBySrcId.getOrPut(ut.id) {
                            val tid = texUid; texUid += 10L
                            val vid = videoUid; videoUid += 10L
                            val cleanTexName = ut.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tex_${tid}" }
                            val fileNameRel = if (cleanTexName.endsWith(".png", true) || cleanTexName.endsWith(".jpg", true)) {
                                "textures/$cleanTexName"
                            } else {
                                "textures/$cleanTexName.png"
                            }
                            companionFiles[fileNameRel] = tBytes
                            sb.appendLine("""  Video: $vid, "Video::$cleanTexName", "Clip" {""")
                            sb.appendLine("""    Type: "Clip"""")
                            sb.appendLine("""    FileName: "$fileNameRel"""")
                            sb.appendLine("""    RelativeFilename: "$fileNameRel"""")
                            sb.appendLine("""  }""")
                            sb.appendLine("""  Texture: $tid, "Texture::$cleanTexName", "" {""")
                            sb.appendLine("""    Type: "TextureVideoClip"""")
                            sb.appendLine("""    FileName: "$fileNameRel"""")
                            sb.appendLine("""    RelativeFilename: "$fileNameRel"""")
                            sb.appendLine("""  }""")
                            connections.appendLine("""  C: "OO",$vid,$tid""")
                            tid
                        }
                        connections.appendLine("""  C: "OP",$fbxTexId,$matId,"$propName"""")
                    }
                }
            }
        }

        // 3. Non-joint Model Hierarchy & Local Transforms
        val nonJointNodes = scene.nodes.filter { it.extraAttributes["isJoint"] != "true" }
        val nodeIdToFbxModel = HashMap<String, Long>()
        val meshIndexToFbxModel = HashMap<Int, Long>()

        if (nonJointNodes.isNotEmpty()) {
            nonJointNodes.forEachIndexed { idx, node ->
                val modelId = 200_000L + idx * 10L
                nodeIdToFbxModel[node.id] = modelId
                node.meshIndices.forEach { mi -> meshIndexToFbxModel[mi] = modelId }
            }
            nonJointNodes.forEachIndexed { idx, node ->
                val modelId = 200_000L + idx * 10L
                val nodeType = if (node.meshIndices.isNotEmpty()) "Mesh" else "Null"
                val cleanName = node.name.replace("\"", "").ifBlank { "Node_$idx" }
                val tx = node.translation.getOrElse(0) { 0.0 } * options.scaleFactor
                val ty = node.translation.getOrElse(1) { 0.0 } * options.scaleFactor
                val tz = node.translation.getOrElse(2) { 0.0 } * options.scaleFactor
                val rx = node.rotationEulerDeg.getOrElse(0) { 0f }
                val ry = node.rotationEulerDeg.getOrElse(1) { 0f }
                val rz = node.rotationEulerDeg.getOrElse(2) { 0f }
                val sx = node.scale.getOrElse(0) { 1.0 }
                val sy = node.scale.getOrElse(1) { 1.0 }
                val sz = node.scale.getOrElse(2) { 1.0 }
                sb.appendLine("""  Model: $modelId, "Model::$cleanName", "$nodeType" { Version: 232 Shading: Y Culling: "CullingOff" Properties70: { P: "Lcl Translation", "Lcl Translation", "", "A", $tx,$ty,$tz P: "Lcl Rotation", "Lcl Rotation", "", "A", $rx,$ry,$rz P: "Lcl Scaling", "Lcl Scaling", "", "A", $sx,$sy,$sz } }""")
                val parentFbx = node.parentId?.let { nodeIdToFbxModel[it] } ?: 0L
                connections.appendLine("""  C: "OO",$modelId,$parentFbx""")

                val linkedMatIndices = HashSet<Int>()
                node.meshIndices.forEach { mIdx ->
                    if (mIdx in geomIds.indices) {
                        connections.appendLine("""  C: "OO",${geomIds[mIdx]},$modelId""")
                        val matIdx = scene.meshes[mIdx].materialIndex
                        if (options.includeMaterials && matIdx in matIds && linkedMatIndices.add(matIdx)) {
                            connections.appendLine("""  C: "OO",${matIds[matIdx]},$modelId""")
                        }
                    }
                }
            }
        }
        // Any orphan mesh without a UniversalNode3D still gets its Model node
        scene.meshes.forEachIndexed { mIdx, mesh ->
            if (mIdx !in meshIndexToFbxModel) {
                val modelId = 250_000L + mIdx * 10L
                meshIndexToFbxModel[mIdx] = modelId
                val cleanName = mesh.name.replace("\"", "").ifBlank { "Mesh_$mIdx" }
                sb.appendLine("""  Model: $modelId, "Model::$cleanName", "Mesh" { Version: 232 Shading: Y Culling: "CullingOff" }""")
                connections.appendLine("""  C: "OO",${geomIds[mIdx]},$modelId""")
                connections.appendLine("""  C: "OO",$modelId,0""")
                val matIdx = mesh.materialIndex
                if (options.includeMaterials && matIdx in matIds) {
                    connections.appendLine("""  C: "OO",${matIds[matIdx]},$modelId""")
                }
            }
        }

        // 4. Skeleton LimbNodes + Deformer Skin/Clusters (only when includeRigging is true)
        val primarySkin = if (options.includeRigging) scene.skins.firstOrNull() else null
        val jointModelIds = HashMap<Int, Long>()
        if (primarySkin != null && primarySkin.jointNames.isNotEmpty()) {
            val nodeById = scene.nodes.associateBy { it.id }
            primarySkin.jointNames.forEachIndexed { ji, jName ->
                val limbId = 300_000L + ji * 10L
                val attrId = 350_000L + ji * 10L
                jointModelIds[ji] = limbId
                val node = primarySkin.jointNodeIds.getOrNull(ji)?.let { nodeById[it] }
                val tx = (node?.translation?.getOrNull(0) ?: 0.0) * options.scaleFactor
                val ty = (node?.translation?.getOrNull(1) ?: 0.0) * options.scaleFactor
                val tz = (node?.translation?.getOrNull(2) ?: 0.0) * options.scaleFactor
                sb.appendLine("""  NodeAttribute: $attrId, "NodeAttribute::$jName", "LimbNode" { TypeFlags: "Skeleton" }""")
                sb.appendLine("""  Model: $limbId, "Model::$jName", "LimbNode" { Version: 232 Properties70: { P: "Lcl Translation", "Lcl Translation", "", "A", $tx,$ty,$tz } }""")
                connections.appendLine("""  C: "OO",$attrId,$limbId""")
                val pJi = primarySkin.parentJointIndices.getOrNull(ji) ?: -1
                val parentFbx = if (pJi >= 0) (300_000L + pJi * 10L) else 0L
                connections.appendLine("""  C: "OO",$limbId,$parentFbx""")
            }

            scene.meshes.forEachIndexed { mIdx, targetMesh ->
                val jIndices = targetMesh.jointIndices
                val jWeights = targetMesh.jointWeights
                if (mIdx > 0 && (jIndices == null || jWeights == null)) return@forEachIndexed
                val skinId = 500_000L + mIdx * 1000L
                val geomId = geomIds[mIdx]
                sb.appendLine("""  Deformer: $skinId, "Deformer::${primarySkin.name}_$mIdx", "Skin" { Version: 101 Link_DeformAcuracy: 50 }""")
                connections.appendLine("""  C: "OO",$skinId,$geomId""")
                val vCount = targetMesh.vertexCount
                primarySkin.jointNames.forEachIndexed { ji, jName ->
                    val clusterId = 600_000L + mIdx * 10_000L + ji * 10L
                    val vertIdxList = ArrayList<Int>()
                    val vertWeightList = ArrayList<Float>()
                    if (jIndices != null && jWeights != null) {
                        for (v in 0 until vCount) {
                            for (slot in 0 until 4) {
                                if (jIndices[v * 4 + slot] == ji && jWeights[v * 4 + slot] > 1e-4f) {
                                    vertIdxList += v
                                    vertWeightList += jWeights[v * 4 + slot]
                                }
                            }
                        }
                    }
                    sb.appendLine("""  Deformer: $clusterId, "SubDeformer::Cluster_$jName", "Cluster" {""")
                    if (vertIdxList.isNotEmpty()) {
                        sb.appendLine("""    Indexes: *${vertIdxList.size} { a: ${vertIdxList.joinToString(",")} }""")
                        sb.appendLine("""    Weights: *${vertWeightList.size} { a: ${vertWeightList.joinToString(",")} }""")
                    }
                    sb.appendLine("""    TransformLink: *16 { a: 1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1 }""")
                    sb.appendLine("  }")
                    connections.appendLine("""  C: "OO",$clusterId,$skinId""")
                    jointModelIds[ji]?.let { limbId ->
                        connections.appendLine("""  C: "OO",$limbId,$clusterId""")
                    }
                }
            }
        }

        // 5. AnimationStacks / AnimationLayers / AnimationCurveNodes with KeyAttrFlags
        if (options.includeAnimation && scene.animations.isNotEmpty()) {
            val kTimeSec = 46186158000L
            val jointIdToFbxModel = HashMap<String, Long>()
            primarySkin?.jointNodeIds?.forEachIndexed { ji, jNodeId ->
                jointModelIds[ji]?.let { jointIdToFbxModel[jNodeId] = it }
            }
            nodeIdToFbxModel.forEach { (nid, fbxId) -> jointIdToFbxModel[nid] = fbxId }

            var animUid = 800_000L
            scene.animations.forEachIndexed { clipIdx, clip ->
                val stackId = animUid++
                val layerId = animUid++
                val cleanClip = clip.name.replace("\"", "").ifBlank { "Clip_$clipIdx" }
                sb.appendLine("""  AnimationStack: $stackId, "AnimStack::$cleanClip", "" {""")
                sb.appendLine("""    Properties70: { P: "LocalStop", "KTime", "Time", "",${(clip.durationSec * kTimeSec).toLong()} }""")
                sb.appendLine("  }")
                sb.appendLine("""  AnimationLayer: $layerId, "AnimLayer::BaseLayer_$clipIdx", "" {}""")
                connections.appendLine("""  C: "OO",$layerId,$stackId""")
                clip.tracks.forEach { trk ->
                    val targetModelId = jointIdToFbxModel[trk.targetNodeId] ?: return@forEach
                    val propAttr = when (trk.property.lowercase()) {
                        "translation" -> "Lcl Translation"
                        "rotation", "rotation_euler" -> "Lcl Rotation"
                        "scale" -> "Lcl Scaling"
                        else -> return@forEach
                    }
                    val cnId = animUid++
                    sb.appendLine("""  AnimationCurveNode: $cnId, "AnimCurveNode::$propAttr", "" {""")
                    sb.appendLine("""    Properties70: { P: "d|X", "Number", "", "A",0 P: "d|Y", "Number", "", "A",0 P: "d|Z", "Number", "", "A",0 }""")
                    sb.appendLine("""  }""")
                    connections.appendLine("""  C: "OO",$cnId,$layerId""")
                    connections.appendLine("""  C: "OP",$cnId,$targetModelId,"$propAttr"""")
                    val axisNames = arrayOf("d|X", "d|Y", "d|Z")
                    val timesFbx = trk.timesSec.joinToString(",") { ((it * kTimeSec).toLong()).toString() }
                    val keyAttrFlag = when (trk.interpolation.uppercase()) {
                        "STEP", "STEPPED", "CONSTANT" -> 2
                        "CUBIC", "CUBICSPLINE", "BEZIER" -> 8
                        else -> 4
                    }
                    val flagsCsv = trk.timesSec.indices.joinToString(",") { keyAttrFlag.toString() }
                    for (axis in 0..2) {
                        val cId = animUid++
                        val axisVals = trk.timesSec.indices.joinToString(",") { ki ->
                            if (trk.property == "rotation" && trk.componentsPerSample >= 4) {
                                val euler = InterpolationEngine.quatToEulerDeg(
                                    Quat4(
                                        trk.values.getOrElse(ki * 4) { 0f },
                                        trk.values.getOrElse(ki * 4 + 1) { 0f },
                                        trk.values.getOrElse(ki * 4 + 2) { 0f },
                                        trk.values.getOrElse(ki * 4 + 3) { 1f }
                                    )
                                )
                                when (axis) { 0 -> euler.first; 1 -> euler.second; else -> euler.third }.toString()
                            } else {
                                val rawVal = trk.values.getOrElse(ki * trk.componentsPerSample + axis) { 0f }
                                if (propAttr == "Lcl Translation") (rawVal * options.scaleFactor).toString() else rawVal.toString()
                            }
                        }
                        sb.appendLine("""  AnimationCurve: $cId, "AnimCurve::", "" {""")
                        sb.appendLine("""    KeyTime: *${trk.timesSec.size} { a: $timesFbx }""")
                        sb.appendLine("""    KeyValueFloat: *${trk.timesSec.size} { a: $axisVals }""")
                        sb.appendLine("""    KeyAttrFlags: *${trk.timesSec.size} { a: $flagsCsv }""")
                        sb.appendLine("  }")
                        connections.appendLine("""  C: "OP",$cId,$cnId,"${axisNames[axis]}"""")
                    }
                }
            }
        }

        sb.appendLine("}")
        sb.appendLine("Connections:  {\n$connections}")
        return UniversalExportOutput(
            format = FileFormatId.FBX,
            primaryFileName = "$cleanBase.fbx",
            primaryBytes = sb.toString().toByteArray(Charsets.UTF_8),
            companionFiles = companionFiles
        )
    }

    // ==================== SHARED HELPERS ====================

    private fun computeSmoothNormals(verts: FloatArray, tris: IntArray): FloatArray {
        val out = FloatArray(verts.size)
        val vCount = verts.size / 3
        var t = 0
        while (t + 2 < tris.size) {
            val a = tris[t]; val b = tris[t + 1]; val c = tris[t + 2]
            if (a in 0 until vCount && b in 0 until vCount && c in 0 until vCount) {
                val ax = verts[a * 3]; val ay = verts[a * 3 + 1]; val az = verts[a * 3 + 2]
                val ux = verts[b * 3] - ax; val uy = verts[b * 3 + 1] - ay; val uz = verts[b * 3 + 2] - az
                val vx = verts[c * 3] - ax; val vy = verts[c * 3 + 1] - ay; val vz = verts[c * 3 + 2] - az
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                for (vi in intArrayOf(a, b, c)) {
                    out[vi * 3] += nx; out[vi * 3 + 1] += ny; out[vi * 3 + 2] += nz
                }
            }
            t += 3
        }
        for (i in 0 until vCount) {
            val x = out[i * 3]; val y = out[i * 3 + 1]; val z = out[i * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            if (len > 1e-6f) {
                out[i * 3] = x / len; out[i * 3 + 1] = y / len; out[i * 3 + 2] = z / len
            } else {
                out[i * 3 + 1] = 1f
            }
        }
        return out
    }

    private fun lookupSiblingFile(siblings: Map<String, ByteArray>, rawPath: String): ByteArray? {
        if (siblings.isEmpty()) return null
        val norm = rawPath.replace('\\', '/').trim()
        val base = norm.substringAfterLast('/')
        return siblings[norm]
            ?: siblings[norm.lowercase()]
            ?: siblings[base]
            ?: siblings[base.lowercase()]
            ?: siblings.entries.firstOrNull { (k, _) ->
                val kb = k.replace('\\', '/').substringAfterLast('/')
                k.equals(norm, ignoreCase = true) || kb.equals(base, ignoreCase = true)
            }?.value
    }

    private fun guessImageMime(name: String): String = when {
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".webp", true) -> "image/webp"
        else -> "image/png"
    }

    private fun extractFbxPropVec3(block: String, propName: String): FloatArray? {
        val esc = Regex.escape(propName)
        val m = Regex("""P:\s*"$esc"\s*,[^,]*,[^,]*,[^,]*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)""").find(block)
            ?: return null
        val x = m.groupValues[1].toFloatOrNull() ?: return null
        val y = m.groupValues[2].toFloatOrNull() ?: return null
        val z = m.groupValues[3].toFloatOrNull() ?: return null
        return floatArrayOf(x, y, z)
    }

    private fun extractFbxPropFloat(block: String, propName: String): Float? {
        val esc = Regex.escape(propName)
        val m = Regex("""P:\s*"$esc"\s*,[^,]*,[^,]*,[^,]*,\s*([-+0-9.eE]+)""").find(block) ?: return null
        return m.groupValues[1].toFloatOrNull()
    }

    private fun extractFbxArrayBlock(block: String, key: String): String? {
        val kPos = block.indexOf(key)
        if (kPos < 0) return null
        val aPos = block.indexOf("a:", kPos)
        if (aPos < 0) return null
        val endBrace = block.indexOf('}', aPos)
        if (endBrace < 0) return null
        return block.substring(aPos + 2, endBrace)
    }

    private fun findMatchingBrace(text: String, openIdx: Int): Int? {
        if (openIdx < 0) return null
        var depth = 0
        for (i in openIdx until text.length) {
            if (text[i] == '{') depth++
            else if (text[i] == '}') {
                depth--
                if (depth == 0) return i + 1
            }
        }
        return null
    }

    private fun parseDoubleFloats(csv: String): FloatArray {
        val tok = csv.trim().split(Regex("[,\\s]+"))
        val out = ArrayList<Float>(tok.size)
        for (t in tok) t.toFloatOrNull()?.let { out.add(it) }
        return out.toFloatArray()
    }

    private fun parseInts(csv: String): IntArray {
        val tok = csv.trim().split(Regex("[,\\s]+"))
        val out = ArrayList<Int>(tok.size)
        for (t in tok) t.toIntOrNull()?.let { out.add(it) }
        return out.toIntArray()
    }

    private fun parseLongs(csv: String): LongArray {
        val tok = csv.trim().split(Regex("[,\\s]+"))
        val out = ArrayList<Long>(tok.size)
        for (t in tok) t.toLongOrNull()?.let { out.add(it) }
        return out.toLongArray()
    }

    private fun triangulateFbxPolygons(polyIdx: IntArray): IntArray {
        val tris = ArrayList<Int>(polyIdx.size)
        val poly = ArrayList<Int>(6)
        for (raw in polyIdx) {
            if (raw < 0) {
                poly.add((-raw) - 1)
                if (poly.size >= 3) {
                    for (k in 1 until poly.size - 1) {
                        tris.add(poly[0]); tris.add(poly[k]); tris.add(poly[k + 1])
                    }
                }
                poly.clear()
            } else {
                poly.add(raw)
            }
        }
        return tris.toIntArray()
    }
}
