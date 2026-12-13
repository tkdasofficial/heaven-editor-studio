package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full ASCII + Binary STL and ASCII + Binary (LE/BE) PLY importer & exporter.
 */
object StlPlyCodec {

    // ==================== STL ====================

    fun importStl(bytes: ByteArray, fileName: String): UniversalScene3D {
        val isBinary = isLikelyBinaryStl(bytes)
        val mesh = if (isBinary) parseBinaryStl(bytes, fileName) else parseAsciiStl(bytes, fileName)
        return UniversalScene3D(
            sourceFormat = FileFormatId.STL,
            name = mesh.name,
            meshes = listOf(mesh),
            nodes = listOf(UniversalNode3D("node_0", mesh.name, meshIndices = listOf(0))),
            metadata = mapOf("variant" to if (isBinary) "binary" else "ascii"),
            warnings = listOf("STL carries geometry only (no UVs, materials, or hierarchy).")
        )
    }

    fun exportStl(
        scene: UniversalScene3D,
        baseName: String,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_model" }
        val totalTris = scene.meshes.sumOf { it.triangleCount }
        val bytes = if (options.binaryVariant) {
            val bb = ByteBuffer.allocate(84 + totalTris * 50).order(ByteOrder.LITTLE_ENDIAN)
            val header = "HEAVEN EDITOR STUDIO STL: $cleanBase".toByteArray(Charsets.US_ASCII)
            bb.put(header, 0, min(header.size, 80))
            bb.position(80)
            bb.putInt(totalTris)
            val s = options.scaleFactor
            for (mesh in scene.meshes) {
                val p = mesh.positions
                val idx = mesh.indices
                var t = 0
                while (t + 2 < idx.size) {
                    val i0 = idx[t] * 3
                    val i1 = idx[t + 1] * 3
                    val i2 = idx[t + 2] * 3
                    val (nx, ny, nz) = faceNormal(
                        p[i0], p[i0 + 1], p[i0 + 2],
                        p[i1], p[i1 + 1], p[i1 + 2],
                        p[i2], p[i2 + 1], p[i2 + 2]
                    )
                    bb.putFloat(nx); bb.putFloat(ny); bb.putFloat(nz)
                    bb.putFloat(p[i0] * s); bb.putFloat(p[i0 + 1] * s); bb.putFloat(p[i0 + 2] * s)
                    bb.putFloat(p[i1] * s); bb.putFloat(p[i1 + 1] * s); bb.putFloat(p[i1 + 2] * s)
                    bb.putFloat(p[i2] * s); bb.putFloat(p[i2 + 1] * s); bb.putFloat(p[i2 + 2] * s)
                    bb.putShort(0)
                    t += 3
                }
            }
            bb.array()
        } else {
            val sb = StringBuilder(totalTris * 160 + 64)
            sb.appendLine("solid $cleanBase")
            val s = options.scaleFactor
            for (mesh in scene.meshes) {
                val p = mesh.positions
                val idx = mesh.indices
                var t = 0
                while (t + 2 < idx.size) {
                    val i0 = idx[t] * 3
                    val i1 = idx[t + 1] * 3
                    val i2 = idx[t + 2] * 3
                    val (nx, ny, nz) = faceNormal(
                        p[i0], p[i0 + 1], p[i0 + 2],
                        p[i1], p[i1 + 1], p[i1 + 2],
                        p[i2], p[i2 + 1], p[i2 + 2]
                    )
                    sb.appendLine(String.format(Locale.US, "  facet normal %.6f %.6f %.6f", nx, ny, nz))
                    sb.appendLine("    outer loop")
                    sb.appendLine(String.format(Locale.US, "      vertex %.6f %.6f %.6f", p[i0] * s, p[i0 + 1] * s, p[i0 + 2] * s))
                    sb.appendLine(String.format(Locale.US, "      vertex %.6f %.6f %.6f", p[i1] * s, p[i1 + 1] * s, p[i1 + 2] * s))
                    sb.appendLine(String.format(Locale.US, "      vertex %.6f %.6f %.6f", p[i2] * s, p[i2 + 1] * s, p[i2 + 2] * s))
                    sb.appendLine("    endloop")
                    sb.appendLine("  endfacet")
                    t += 3
                }
            }
            sb.appendLine("endsolid $cleanBase")
            sb.toString().toByteArray(Charsets.UTF_8)
        }
        return UniversalExportOutput(FileFormatId.STL, "$cleanBase.stl", bytes)
    }

    private fun isLikelyBinaryStl(bytes: ByteArray): Boolean {
        if (bytes.size < 84) return false
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val triCount = bb.getInt(80).toLong() and 0xFFFFFFFFL
        if (triCount > 0 && 84L + triCount * 50L == bytes.size.toLong()) return true
        val sample = String(bytes, 0, min(bytes.size, 512), Charsets.ISO_8859_1).lowercase()
        return !(sample.contains("solid") && sample.contains("facet"))
    }

    private fun parseBinaryStl(bytes: ByteArray, fileName: String): UniversalMesh {
        if (bytes.size < 84) throw IllegalArgumentException("Binary STL is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rawHdr = String(bytes, 0, 80, Charsets.US_ASCII).replace("\u0000", "").trim()
        val triCount = (bb.getInt(80).toLong() and 0xFFFFFFFFL)
            .coerceAtMost(((bytes.size - 84) / 50).toLong().coerceAtLeast(0L)).toInt()
        val verts = ArrayList<Float>(triCount * 3)
        val tris = ArrayList<Int>(triCount * 3)
        val weld = HashMap<Long, Int>(triCount * 2)
        var off = 84
        for (t in 0 until triCount) {
            if (off + 50 > bytes.size) break
            off += 12
            val a = internVertex(bb.getFloat(off), bb.getFloat(off + 4), bb.getFloat(off + 8), verts, weld)
            val b = internVertex(bb.getFloat(off + 12), bb.getFloat(off + 16), bb.getFloat(off + 20), verts, weld)
            val c = internVertex(bb.getFloat(off + 24), bb.getFloat(off + 28), bb.getFloat(off + 32), verts, weld)
            off += 38
            tris.add(a); tris.add(b); tris.add(c)
        }
        val name = rawHdr.removePrefix("solid").trim().ifBlank { fileName.substringBeforeLast('.', fileName) }
        return UniversalMesh("stl_0", name, verts.toFloatArray(), indices = tris.toIntArray(), doubleSided = true)
    }

    private fun parseAsciiStl(bytes: ByteArray, fileName: String): UniversalMesh {
        val verts = ArrayList<Float>(512)
        val tris = ArrayList<Int>(512)
        val weld = HashMap<Long, Int>(512)
        val loop = ArrayList<Int>(4)
        var solidName: String? = null
        ByteArrayInputStream(bytes).bufferedReader(Charsets.UTF_8).forEachLine { raw ->
            val t = raw.trim().split(Regex("\\s+"))
            if (t.isEmpty()) return@forEachLine
            when (t[0].lowercase()) {
                "solid" -> if (solidName == null && t.size >= 2) solidName = t.drop(1).joinToString(" ").trim()
                "vertex" -> if (t.size >= 4) {
                    val x = t[1].toFloatOrNull() ?: return@forEachLine
                    val y = t[2].toFloatOrNull() ?: return@forEachLine
                    val z = t[3].toFloatOrNull() ?: return@forEachLine
                    loop.add(internVertex(x, y, z, verts, weld))
                }
                "endloop" -> {
                    if (loop.size >= 3) {
                        for (k in 1 until loop.size - 1) {
                            tris.add(loop[0]); tris.add(loop[k]); tris.add(loop[k + 1])
                        }
                    }
                    loop.clear()
                }
            }
        }
        val name = solidName?.ifBlank { null } ?: fileName.substringBeforeLast('.', fileName)
        return UniversalMesh("stl_0", name, verts.toFloatArray(), indices = tris.toIntArray(), doubleSided = true)
    }

    // ==================== PLY (ASCII + BINARY LE/BE) ====================

    private data class PlyProp(val name: String, val type: String, val isList: Boolean = false, val countType: String = "")
    private data class PlyElement(val name: String, val count: Int, val props: MutableList<PlyProp> = mutableListOf())

    fun importPly(bytes: ByteArray, fileName: String): UniversalScene3D {
        // Locate end_header byte offset so binary payload reads cleanly
        val endToken = "end_header"
        var headerEndByte = -1
        var lineStart = 0
        val headerLines = ArrayList<String>()
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] == '\n'.code.toByte()) {
                val line = String(bytes, lineStart, i - lineStart, Charsets.US_ASCII).trimEnd('\r').trim()
                headerLines += line
                if (line.equals(endToken, ignoreCase = true)) {
                    headerEndByte = i + 1
                    break
                }
                lineStart = i + 1
            }
            i++
        }
        if (headerEndByte < 0 || headerLines.isEmpty() || !headerLines[0].equals("ply", ignoreCase = true)) {
            throw IllegalArgumentException("Invalid or truncated PLY header.")
        }

        var format = ""
        val elements = ArrayList<PlyElement>()
        for (line in headerLines.drop(1)) {
            if (line.isEmpty() || line.startsWith("comment", true) || line.startsWith("obj_info", true)) continue
            val tok = line.split(Regex("\\s+"))
            when (tok[0].lowercase()) {
                "format" -> format = tok.getOrNull(1)?.lowercase().orEmpty()
                "element" -> elements += PlyElement(tok.getOrNull(1)?.lowercase().orEmpty(), tok.getOrNull(2)?.toIntOrNull() ?: 0)
                "property" -> {
                    val cur = elements.lastOrNull() ?: continue
                    if (tok.getOrNull(1).equals("list", true) && tok.size >= 5) {
                        cur.props += PlyProp(tok[4].lowercase(), tok[3].lowercase(), isList = true, countType = tok[2].lowercase())
                    } else if (tok.size >= 3) {
                        cur.props += PlyProp(tok[2].lowercase(), tok[1].lowercase())
                    }
                }
            }
        }

        val vElem = elements.firstOrNull { it.name == "vertex" } ?: throw IllegalArgumentException("PLY has no vertex element.")
        val fElem = elements.firstOrNull { it.name == "face" }
        val vCount = vElem.count
        val fCount = fElem?.count ?: 0

        val ixX = vElem.props.indexOfFirst { it.name == "x" }
        val ixY = vElem.props.indexOfFirst { it.name == "y" }
        val ixZ = vElem.props.indexOfFirst { it.name == "z" }
        if (ixX < 0 || ixY < 0 || ixZ < 0) throw IllegalArgumentException("PLY missing x/y/z properties.")
        val ixNx = vElem.props.indexOfFirst { it.name == "nx" }
        val ixNy = vElem.props.indexOfFirst { it.name == "ny" }
        val ixNz = vElem.props.indexOfFirst { it.name == "nz" }
        val ixU = vElem.props.indexOfFirst { it.name in setOf("s", "u", "texture_u") }
        val ixV = vElem.props.indexOfFirst { it.name in setOf("t", "v", "texture_v") }
        val ixR = vElem.props.indexOfFirst { it.name == "red" || it.name == "r" }
        val ixG = vElem.props.indexOfFirst { it.name == "green" || it.name == "g" }
        val ixB = vElem.props.indexOfFirst { it.name == "blue" || it.name == "b" }

        val verts = FloatArray(vCount * 3)
        val norms = if (ixNx >= 0 && ixNy >= 0 && ixNz >= 0) FloatArray(vCount * 3) else null
        val uvs = if (ixU >= 0 && ixV >= 0) FloatArray(vCount * 2) else null
        val cols = if (ixR >= 0 && ixG >= 0 && ixB >= 0) FloatArray(vCount * 3) else null
        val tris = ArrayList<Int>(fCount * 3)

        if (format == "ascii") {
            val bodyLines = String(bytes, headerEndByte, bytes.size - headerEndByte, Charsets.UTF_8).lineSequence()
                .map { it.trim() }.filter { it.isNotEmpty() }.iterator()
            for (elem in elements) {
                for (row in 0 until elem.count) {
                    if (!bodyLines.hasNext()) break
                    val tok = bodyLines.next().split(Regex("\\s+"))
                    when (elem.name) {
                        "vertex" -> {
                            verts[row * 3] = tok.getOrNull(ixX)?.toFloatOrNull() ?: 0f
                            verts[row * 3 + 1] = tok.getOrNull(ixY)?.toFloatOrNull() ?: 0f
                            verts[row * 3 + 2] = tok.getOrNull(ixZ)?.toFloatOrNull() ?: 0f
                            if (norms != null) {
                                norms[row * 3] = tok.getOrNull(ixNx)?.toFloatOrNull() ?: 0f
                                norms[row * 3 + 1] = tok.getOrNull(ixNy)?.toFloatOrNull() ?: 1f
                                norms[row * 3 + 2] = tok.getOrNull(ixNz)?.toFloatOrNull() ?: 0f
                            }
                            if (uvs != null) {
                                uvs[row * 2] = tok.getOrNull(ixU)?.toFloatOrNull() ?: 0f
                                uvs[row * 2 + 1] = tok.getOrNull(ixV)?.toFloatOrNull() ?: 0f
                            }
                            if (cols != null) {
                                val r = tok.getOrNull(ixR)?.toFloatOrNull() ?: 200f
                                val g = tok.getOrNull(ixG)?.toFloatOrNull() ?: 200f
                                val b = tok.getOrNull(ixB)?.toFloatOrNull() ?: 200f
                                val s = if (r > 1f || g > 1f || b > 1f) 1f / 255f else 1f
                                cols[row * 3] = (r * s).coerceIn(0f, 1f)
                                cols[row * 3 + 1] = (g * s).coerceIn(0f, 1f)
                                cols[row * 3 + 2] = (b * s).coerceIn(0f, 1f)
                            }
                        }
                        "face" -> {
                            val cnt = tok.getOrNull(0)?.toIntOrNull() ?: 0
                            if (cnt >= 3 && tok.size >= cnt + 1) {
                                val v0 = tok[1].toIntOrNull() ?: continue
                                for (k in 2 until cnt) {
                                    val v1 = tok[k].toIntOrNull() ?: continue
                                    val v2 = tok[k + 1].toIntOrNull() ?: continue
                                    tris.add(v0); tris.add(v1); tris.add(v2)
                                }
                            }
                        }
                    }
                }
            }
        } else if (format == "binary_little_endian" || format == "binary_big_endian") {
            val order = if (format == "binary_little_endian") ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val bb = ByteBuffer.wrap(bytes, headerEndByte, bytes.size - headerEndByte).order(order)
            for (elem in elements) {
                for (row in 0 until elem.count) {
                    when (elem.name) {
                        "vertex" -> {
                            val vals = DoubleArray(elem.props.size)
                            for (pi in elem.props.indices) {
                                val p = elem.props[pi]
                                if (p.isList) {
                                    val cnt = readPlyScalar(bb, p.countType).toInt()
                                    repeat(cnt) { readPlyScalar(bb, p.type) }
                                } else {
                                    vals[pi] = readPlyScalar(bb, p.type)
                                }
                            }
                            verts[row * 3] = vals[ixX].toFloat()
                            verts[row * 3 + 1] = vals[ixY].toFloat()
                            verts[row * 3 + 2] = vals[ixZ].toFloat()
                            if (norms != null) {
                                norms[row * 3] = vals[ixNx].toFloat()
                                norms[row * 3 + 1] = vals[ixNy].toFloat()
                                norms[row * 3 + 2] = vals[ixNz].toFloat()
                            }
                            if (uvs != null) {
                                uvs[row * 2] = vals[ixU].toFloat()
                                uvs[row * 2 + 1] = vals[ixV].toFloat()
                            }
                            if (cols != null) {
                                val r = vals[ixR].toFloat(); val g = vals[ixG].toFloat(); val b = vals[ixB].toFloat()
                                val s = if (r > 1f || g > 1f || b > 1f) 1f / 255f else 1f
                                cols[row * 3] = (r * s).coerceIn(0f, 1f)
                                cols[row * 3 + 1] = (g * s).coerceIn(0f, 1f)
                                cols[row * 3 + 2] = (b * s).coerceIn(0f, 1f)
                            }
                        }
                        "face" -> {
                            for (p in elem.props) {
                                if (p.isList) {
                                    val cnt = readPlyScalar(bb, p.countType).toInt().coerceIn(0, 64)
                                    val fIdx = IntArray(cnt) { readPlyScalar(bb, p.type).toInt() }
                                    if (cnt >= 3) {
                                        for (k in 1 until cnt - 1) {
                                            tris.add(fIdx[0]); tris.add(fIdx[k]); tris.add(fIdx[k + 1])
                                        }
                                    }
                                } else {
                                    readPlyScalar(bb, p.type)
                                }
                            }
                        }
                        else -> {
                            for (p in elem.props) {
                                if (p.isList) {
                                    val cnt = readPlyScalar(bb, p.countType).toInt().coerceIn(0, 256)
                                    repeat(cnt) { readPlyScalar(bb, p.type) }
                                } else {
                                    readPlyScalar(bb, p.type)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            throw IllegalArgumentException("Unsupported PLY format '$format'.")
        }

        val name = fileName.substringBeforeLast('.', fileName).ifBlank { "PlyMesh" }
        val mesh = UniversalMesh("ply_0", name, verts, norms, uvs, cols, tris.toIntArray(), doubleSided = true)
        return UniversalScene3D(
            sourceFormat = FileFormatId.PLY,
            name = name,
            meshes = listOf(mesh),
            nodes = listOf(UniversalNode3D("node_0", name, meshIndices = listOf(0))),
            metadata = mapOf("format" to format)
        )
    }

    fun exportPly(
        scene: UniversalScene3D,
        baseName: String,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_ply" }
        val merged = mergeSceneForFlatExport(scene, options.scaleFactor)
        val vCount = merged.vertexCount
        val tCount = merged.triangleCount
        val hasNorm = merged.normals != null
        val hasUv = merged.uvs != null
        val hasCol = merged.colors != null

        val header = buildString {
            appendLine("ply")
            appendLine(if (options.binaryVariant) "format binary_little_endian 1.0" else "format ascii 1.0")
            appendLine("comment Exported by HEAVEN EDITOR STUDIO")
            appendLine("element vertex $vCount")
            appendLine("property float x")
            appendLine("property float y")
            appendLine("property float z")
            if (hasNorm) {
                appendLine("property float nx"); appendLine("property float ny"); appendLine("property float nz")
            }
            if (hasUv) {
                appendLine("property float s"); appendLine("property float t")
            }
            if (hasCol) {
                appendLine("property uchar red"); appendLine("property uchar green"); appendLine("property uchar blue")
            }
            appendLine("element face $tCount")
            appendLine("property list uchar int vertex_indices")
            appendLine("end_header")
        }

        val bytes = if (options.binaryVariant) {
            val baos = ByteArrayOutputStream(header.length + vCount * 36 + tCount * 13)
            baos.write(header.toByteArray(Charsets.US_ASCII))
            val vertStride = 12 + (if (hasNorm) 12 else 0) + (if (hasUv) 8 else 0) + (if (hasCol) 3 else 0)
            val vBuf = ByteBuffer.allocate(vCount * vertStride + tCount * 13).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until vCount) {
                vBuf.putFloat(merged.positions[i * 3])
                vBuf.putFloat(merged.positions[i * 3 + 1])
                vBuf.putFloat(merged.positions[i * 3 + 2])
                if (hasNorm) {
                    vBuf.putFloat(merged.normals!![i * 3])
                    vBuf.putFloat(merged.normals[i * 3 + 1])
                    vBuf.putFloat(merged.normals[i * 3 + 2])
                }
                if (hasUv) {
                    vBuf.putFloat(merged.uvs!![i * 2])
                    vBuf.putFloat(merged.uvs[i * 2 + 1])
                }
                if (hasCol) {
                    vBuf.put((merged.colors!![i * 3].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                    vBuf.put((merged.colors[i * 3 + 1].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                    vBuf.put((merged.colors[i * 3 + 2].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
                }
            }
            var t = 0
            while (t + 2 < merged.indices.size) {
                vBuf.put(3.toByte())
                vBuf.putInt(merged.indices[t])
                vBuf.putInt(merged.indices[t + 1])
                vBuf.putInt(merged.indices[t + 2])
                t += 3
            }
            baos.write(vBuf.array())
            baos.toByteArray()
        } else {
            val sb = StringBuilder(header)
            for (i in 0 until vCount) {
                sb.append(String.format(Locale.US, "%.6f %.6f %.6f", merged.positions[i * 3], merged.positions[i * 3 + 1], merged.positions[i * 3 + 2]))
                if (hasNorm) {
                    sb.append(String.format(Locale.US, " %.6f %.6f %.6f", merged.normals!![i * 3], merged.normals[i * 3 + 1], merged.normals[i * 3 + 2]))
                }
                if (hasUv) {
                    sb.append(String.format(Locale.US, " %.6f %.6f", merged.uvs!![i * 2], merged.uvs[i * 2 + 1]))
                }
                if (hasCol) {
                    val r = (merged.colors!![i * 3].coerceIn(0f, 1f) * 255f).roundToInt()
                    val g = (merged.colors[i * 3 + 1].coerceIn(0f, 1f) * 255f).roundToInt()
                    val b = (merged.colors[i * 3 + 2].coerceIn(0f, 1f) * 255f).roundToInt()
                    sb.append(" $r $g $b")
                }
                sb.appendLine()
            }
            var t = 0
            while (t + 2 < merged.indices.size) {
                sb.appendLine("3 ${merged.indices[t]} ${merged.indices[t + 1]} ${merged.indices[t + 2]}")
                t += 3
            }
            sb.toString().toByteArray(Charsets.UTF_8)
        }
        return UniversalExportOutput(FileFormatId.PLY, "$cleanBase.ply", bytes)
    }

    private fun readPlyScalar(bb: ByteBuffer, type: String): Double = when (type) {
        "char", "int8" -> if (bb.hasRemaining()) bb.get().toDouble() else 0.0
        "uchar", "uint8" -> if (bb.hasRemaining()) (bb.get().toInt() and 0xFF).toDouble() else 0.0
        "short", "int16" -> if (bb.remaining() >= 2) bb.short.toDouble() else 0.0
        "ushort", "uint16" -> if (bb.remaining() >= 2) (bb.short.toInt() and 0xFFFF).toDouble() else 0.0
        "int", "int32" -> if (bb.remaining() >= 4) bb.int.toDouble() else 0.0
        "uint", "uint32" -> if (bb.remaining() >= 4) (bb.int.toLong() and 0xFFFFFFFFL).toDouble() else 0.0
        "float", "float32" -> if (bb.remaining() >= 4) bb.float.toDouble() else 0.0
        "double", "float64" -> if (bb.remaining() >= 8) bb.double else 0.0
        else -> 0.0
    }

    private fun internVertex(x: Float, y: Float, z: Float, verts: ArrayList<Float>, map: HashMap<Long, Int>): Int {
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

    private fun faceNormal(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float
    ): Triple<Float, Float, Float> {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        return Triple(nx / len, ny / len, nz / len)
    }

    internal fun mergeSceneForFlatExport(scene: UniversalScene3D, scaleFactor: Float): UniversalMesh {
        val pos = ArrayList<Float>()
        val norm = ArrayList<Float>()
        val uv = ArrayList<Float>()
        val col = ArrayList<Float>()
        val idx = ArrayList<Int>()
        var hasN = scene.meshes.isNotEmpty() && scene.meshes.all { it.normals != null }
        var hasUv = scene.meshes.isNotEmpty() && scene.meshes.all { it.uvs != null }
        var hasCol = scene.meshes.any { it.colors != null }
        for (m in scene.meshes) {
            val base = pos.size / 3
            for (i in 0 until m.vertexCount) {
                pos.add(m.positions[i * 3] * scaleFactor)
                pos.add(m.positions[i * 3 + 1] * scaleFactor)
                pos.add(m.positions[i * 3 + 2] * scaleFactor)
                if (hasN) {
                    norm.add(m.normals!![i * 3]); norm.add(m.normals[i * 3 + 1]); norm.add(m.normals[i * 3 + 2])
                }
                if (hasUv) {
                    uv.add(m.uvs!![i * 2]); uv.add(m.uvs[i * 2 + 1])
                }
                if (hasCol) {
                    if (m.colors != null) {
                        col.add(m.colors[i * 3]); col.add(m.colors[i * 3 + 1]); col.add(m.colors[i * 3 + 2])
                    } else {
                        col.add(0.8f); col.add(0.8f); col.add(0.82f)
                    }
                }
            }
            for (t in m.indices) idx.add(base + t)
        }
        return UniversalMesh(
            id = "merged",
            name = scene.name,
            positions = pos.toFloatArray(),
            normals = if (hasN) norm.toFloatArray() else null,
            uvs = if (hasUv) uv.toFloatArray() else null,
            colors = if (hasCol) col.toFloatArray() else null,
            indices = idx.toIntArray(),
            doubleSided = true
        )
    }
}
