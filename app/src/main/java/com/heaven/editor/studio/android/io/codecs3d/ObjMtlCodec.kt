package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.sqrt

/**
 * Full Wavefront OBJ + MTL parser and writer preserving UVs, normals, vertex colors,
 * object names, materials, and external texture dependency resolution.
 */
object ObjMtlCodec {

    fun importObj(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        val rawPositions = ArrayList<Float>(1024)
        val rawColors = ArrayList<Float>(1024)
        var hasAnyColor = false
        val rawUvs = ArrayList<Float>(1024)
        val rawNorms = ArrayList<Float>(1024)

        val mtlMaterials = LinkedHashMap<String, UniversalMaterial>()
        val deps = ArrayList<DependencyRef>()
        val textures = ArrayList<UniversalTexture>()
        val warnings = ArrayList<String>()

        class MeshBucket(val name: String, var materialName: String?) {
            val pos = ArrayList<Float>(512)
            val norm = ArrayList<Float>(512)
            val uv = ArrayList<Float>(512)
            val col = ArrayList<Float>(512)
            val tris = ArrayList<Int>(512)
            val cache = HashMap<String, Int>(512)
            var hasN = false
            var hasUv = false
            var hasCol = false
        }

        val buckets = ArrayList<MeshBucket>()
        var currentObjName = fileName.substringBeforeLast('.', fileName).ifBlank { "ObjModel" }
        var currentMaterial: String? = null
        var currentBucket = MeshBucket(currentObjName, null)
        buckets += currentBucket

        fun switchBucket(objName: String, matName: String?) {
            if (currentBucket.tris.isEmpty()) {
                currentBucket = MeshBucket(objName, matName)
                buckets[buckets.lastIndex] = currentBucket
            } else {
                val existing = buckets.firstOrNull { it.name == objName && it.materialName == matName }
                if (existing != null) {
                    currentBucket = existing
                } else {
                    currentBucket = MeshBucket(objName, matName)
                    buckets += currentBucket
                }
            }
        }

        fun resolveSibling(rawRef: String): Pair<String, ByteArray>? {
            val base = rawRef.substringAfterLast('/').substringAfterLast('\\')
            siblingFiles[rawRef]?.let { return rawRef to it }
            siblingFiles[base]?.let { return base to it }
            return siblingFiles.entries.firstOrNull { (k, _) ->
                k.equals(rawRef, ignoreCase = true) || k.substringAfterLast('/').equals(base, ignoreCase = true)
            }?.let { it.key to it.value }
        }

        ByteArrayInputStream(bytes).bufferedReader(Charsets.UTF_8).forEachLine { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line[0] == '#') return@forEachLine
            val tok = splitWs(line)
            if (tok.isEmpty()) return@forEachLine
            when (tok[0].lowercase()) {
                "mtllib" -> {
                    val mtlRef = line.substring(6).trim()
                    if (mtlRef.isNotEmpty()) {
                        val hit = resolveSibling(mtlRef)
                        if (hit != null) {
                            deps += DependencyRef(mtlRef, "MTL Material Library", true, hit.first)
                            val parsedMats = TextureAndMaterialSystem.parseMtl(String(hit.second, Charsets.UTF_8))
                            parsedMats.forEach { m ->
                                mtlMaterials[m.name] = m
                                listOfNotNull(
                                    m.baseColorTextureId,
                                    m.normalTextureId,
                                    m.roughnessTextureId,
                                    m.metallicTextureId,
                                    m.aoTextureId,
                                    m.emissiveTextureId,
                                    m.opacityTextureId
                                ).forEach { texPath ->
                                    val texHit = resolveSibling(texPath)
                                    deps += DependencyRef(texPath, "MTL Texture", texHit != null, texHit?.first)
                                    if (texHit != null && textures.none { it.id == texPath }) {
                                        textures += UniversalTexture(
                                            id = texPath,
                                            name = texHit.first,
                                            uriOrPath = texHit.first,
                                            encodedBytes = texHit.second
                                        )
                                    } else if (texHit == null) {
                                        warnings += "Missing texture '$texPath' referenced by material '${m.name}'."
                                    }
                                }
                            }
                        } else {
                            deps += DependencyRef(mtlRef, "MTL Material Library", false)
                            warnings += "Missing external material library '$mtlRef'."
                        }
                    }
                }
                "o", "g" -> {
                    val name = line.substring(1).trim().ifBlank { currentObjName }
                    currentObjName = name
                    switchBucket(currentObjName, currentMaterial)
                }
                "usemtl" -> {
                    val matName = line.substring(6).trim().ifBlank { null }
                    currentMaterial = matName
                    if (matName != null && matName !in mtlMaterials) {
                        mtlMaterials[matName] = UniversalMaterial("mtl_${mtlMaterials.size}", matName)
                    }
                    switchBucket(currentObjName, currentMaterial)
                }
                "v" -> if (tok.size >= 4) {
                    val x = tok[1].toFloatOrNull() ?: return@forEachLine
                    val y = tok[2].toFloatOrNull() ?: return@forEachLine
                    val z = tok[3].toFloatOrNull() ?: return@forEachLine
                    rawPositions.add(x); rawPositions.add(y); rawPositions.add(z)
                    if (tok.size >= 7) {
                        val r = tok[4].toFloatOrNull()
                        val g = tok[5].toFloatOrNull()
                        val b = tok[6].toFloatOrNull()
                        if (r != null && g != null && b != null) {
                            hasAnyColor = true
                            val s = if (r > 1f || g > 1f || b > 1f) 1f / 255f else 1f
                            rawColors.add((r * s).coerceIn(0f, 1f))
                            rawColors.add((g * s).coerceIn(0f, 1f))
                            rawColors.add((b * s).coerceIn(0f, 1f))
                        } else {
                            rawColors.add(0.78f); rawColors.add(0.78f); rawColors.add(0.82f)
                        }
                    } else {
                        rawColors.add(0.78f); rawColors.add(0.78f); rawColors.add(0.82f)
                    }
                }
                "vt" -> if (tok.size >= 3) {
                    rawUvs.add(tok[1].toFloatOrNull() ?: 0f)
                    rawUvs.add(tok[2].toFloatOrNull() ?: 0f)
                }
                "vn" -> if (tok.size >= 4) {
                    val nx = tok[1].toFloatOrNull() ?: 0f
                    val ny = tok[2].toFloatOrNull() ?: 1f
                    val nz = tok[3].toFloatOrNull() ?: 0f
                    val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
                    rawNorms.add(nx / len); rawNorms.add(ny / len); rawNorms.add(nz / len)
                }
                "f" -> if (tok.size >= 4) {
                    val pCount = rawPositions.size / 3
                    val tCount = rawUvs.size / 2
                    val nCount = rawNorms.size / 3
                    val faceIdx = IntArray(tok.size - 1)
                    var valid = 0
                    for (i in 1 until tok.size) {
                        val segs = tok[i].split('/')
                        val rv = segs.getOrNull(0)?.toIntOrNull() ?: continue
                        val vi = if (rv > 0) rv - 1 else pCount + rv
                        if (vi !in 0 until pCount) continue

                        val rvt = segs.getOrNull(1)?.toIntOrNull()
                        val ti = if (rvt != null) {
                            val r = if (rvt > 0) rvt - 1 else tCount + rvt
                            if (r in 0 until tCount) { currentBucket.hasUv = true; r } else -1
                        } else -1

                        val rvn = segs.getOrNull(2)?.toIntOrNull()
                        val ni = if (rvn != null) {
                            val r = if (rvn > 0) rvn - 1 else nCount + rvn
                            if (r in 0 until nCount) { currentBucket.hasN = true; r } else -1
                        } else -1

                        val key = "$vi/$ti/$ni"
                        val outIdx = currentBucket.cache.getOrPut(key) {
                            val idx = currentBucket.pos.size / 3
                            currentBucket.pos.add(rawPositions[vi * 3])
                            currentBucket.pos.add(rawPositions[vi * 3 + 1])
                            currentBucket.pos.add(rawPositions[vi * 3 + 2])
                            if (hasAnyColor) {
                                currentBucket.hasCol = true
                                currentBucket.col.add(rawColors[vi * 3])
                                currentBucket.col.add(rawColors[vi * 3 + 1])
                                currentBucket.col.add(rawColors[vi * 3 + 2])
                            }
                            if (ti >= 0) {
                                currentBucket.uv.add(rawUvs[ti * 2])
                                currentBucket.uv.add(rawUvs[ti * 2 + 1])
                            } else {
                                currentBucket.uv.add(0f); currentBucket.uv.add(0f)
                            }
                            if (ni >= 0) {
                                currentBucket.norm.add(rawNorms[ni * 3])
                                currentBucket.norm.add(rawNorms[ni * 3 + 1])
                                currentBucket.norm.add(rawNorms[ni * 3 + 2])
                            } else {
                                currentBucket.norm.add(0f); currentBucket.norm.add(0f); currentBucket.norm.add(0f)
                            }
                            idx
                        }
                        faceIdx[valid++] = outIdx
                    }
                    if (valid >= 3) {
                        val v0 = faceIdx[0]
                        for (k in 1 until valid - 1) {
                            currentBucket.tris.add(v0)
                            currentBucket.tris.add(faceIdx[k])
                            currentBucket.tris.add(faceIdx[k + 1])
                        }
                    }
                }
            }
        }

        val matList = mtlMaterials.values.toList()
        val matIndexByName = matList.withIndex().associate { (i, m) -> m.name to i }

        val meshes = buckets.filter { it.tris.isNotEmpty() }.mapIndexed { idx, b ->
            val vCount = b.pos.size / 3
            UniversalMesh(
                id = "obj_mesh_$idx",
                name = b.name,
                positions = b.pos.toFloatArray(),
                normals = if (b.hasN && b.norm.size == b.pos.size) b.norm.toFloatArray() else null,
                uvs = if (b.hasUv && b.uv.size == vCount * 2) b.uv.toFloatArray() else null,
                colors = if (b.hasCol && b.col.size == b.pos.size) b.col.toFloatArray() else null,
                indices = b.tris.toIntArray(),
                materialIndex = b.materialName?.let { matIndexByName[it] } ?: 0,
                doubleSided = true
            )
        }

        val nodes = meshes.mapIndexed { idx, m ->
            UniversalNode3D(id = "node_$idx", name = m.name, meshIndices = listOf(idx))
        }

        return UniversalScene3D(
            sourceFormat = FileFormatId.OBJ,
            name = meshes.firstOrNull()?.name ?: currentObjName,
            meshes = meshes,
            materials = matList,
            textures = textures,
            nodes = nodes,
            metadata = mapOf("objectCount" to meshes.size.toString(), "materialCount" to matList.size.toString()),
            dependencies = deps,
            warnings = warnings.distinct()
        )
    }

    fun exportObj(
        scene: UniversalScene3D,
        baseName: String,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_scene" }
        val mtlFileName = "$cleanBase.mtl"
        val sb = StringBuilder(4096)
        sb.appendLine("# Wavefront OBJ exported by HEAVEN STUDIO")
        if (options.includeMaterials) {
            sb.appendLine("mtllib $mtlFileName")
        }

        var vOffset = 1
        var vtOffset = 1
        var vnOffset = 1

        scene.meshes.forEachIndexed { meshIdx, mesh ->
            val objName = mesh.name.replace(Regex("[^a-zA-Z0-9_.-]"), "_").ifBlank { "Mesh_$meshIdx" }
            sb.appendLine("o $objName")
            val pos = mesh.positions
            val cols = mesh.colors
            val vCount = mesh.vertexCount
            for (i in 0 until vCount) {
                val x = pos[i * 3] * options.scaleFactor
                val y = pos[i * 3 + 1] * options.scaleFactor
                val z = pos[i * 3 + 2] * options.scaleFactor
                if (cols != null && cols.size >= (i + 1) * 3) {
                    sb.appendLine(String.format(Locale.US, "v %.6f %.6f %.6f %.4f %.4f %.4f", x, y, z, cols[i * 3], cols[i * 3 + 1], cols[i * 3 + 2]))
                } else {
                    sb.appendLine(String.format(Locale.US, "v %.6f %.6f %.6f", x, y, z))
                }
            }
            val uvs = mesh.uvs
            val hasUv = uvs != null && uvs.size >= vCount * 2
            if (hasUv) {
                for (i in 0 until vCount) {
                    sb.appendLine(String.format(Locale.US, "vt %.6f %.6f", uvs!![i * 2], uvs[i * 2 + 1]))
                }
            }
            val norms = mesh.normals
            val hasN = norms != null && norms.size >= vCount * 3
            if (hasN) {
                for (i in 0 until vCount) {
                    sb.appendLine(String.format(Locale.US, "vn %.6f %.6f %.6f", norms!![i * 3], norms[i * 3 + 1], norms[i * 3 + 2]))
                }
            }
            if (options.includeMaterials) {
                val mat = scene.materials.getOrNull(mesh.materialIndex)
                val matName = mat?.name?.replace(Regex("[^a-zA-Z0-9_.-]"), "_")?.ifBlank { "DefaultMaterial" } ?: "DefaultMaterial"
                sb.appendLine("usemtl $matName")
            }

            val idx = mesh.indices
            var t = 0
            while (t + 2 < idx.size) {
                fun ref(localIdx: Int): String {
                    val v = vOffset + localIdx
                    return when {
                        hasUv && hasN -> "$v/${vtOffset + localIdx}/${vnOffset + localIdx}"
                        hasUv -> "$v/${vtOffset + localIdx}"
                        hasN -> "$v//${vnOffset + localIdx}"
                        else -> "$v"
                    }
                }
                sb.appendLine("f ${ref(idx[t])} ${ref(idx[t + 1])} ${ref(idx[t + 2])}")
                t += 3
            }

            vOffset += vCount
            if (hasUv) vtOffset += vCount
            if (hasN) vnOffset += vCount
        }

        val companions = LinkedHashMap<String, ByteArray>()
        val texFileNamesById = LinkedHashMap<String, String>()
        if (options.includeTextures) {
            scene.textures.forEachIndexed { tIdx, tex ->
                val raw = tex.encodedBytes ?: return@forEachIndexed
                val base = tex.name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tex_$tIdx" }
                val withExt = if (base.endsWith(".png", true) || base.endsWith(".jpg", true)) base else "$base.png"
                val finalName = if (companions.containsKey(withExt)) "${tIdx}_$withExt" else withExt
                companions[finalName] = raw
                texFileNamesById[tex.id] = finalName
            }
        }
        if (options.includeMaterials) {
            companions[mtlFileName] = TextureAndMaterialSystem.writeMtl(scene.materials, texFileNamesById).toByteArray(Charsets.UTF_8)
        }

        return UniversalExportOutput(
            format = FileFormatId.OBJ,
            primaryFileName = "$cleanBase.obj",
            primaryBytes = sb.toString().toByteArray(Charsets.UTF_8),
            companionFiles = companions
        )
    }

    private fun splitWs(s: String): List<String> {
        val out = ArrayList<String>(8)
        var i = 0
        while (i < s.length) {
            while (i < s.length && s[i] <= ' ') i++
            if (i >= s.length) break
            val start = i
            while (i < s.length && s[i] > ' ') i++
            out.add(s.substring(start, i))
        }
        return out
    }
}
