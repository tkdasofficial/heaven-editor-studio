package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.PureJsonCodec.arr
import com.heaven.editor.studio.android.io.PureJsonCodec.boolVal
import com.heaven.editor.studio.android.io.PureJsonCodec.intVal
import com.heaven.editor.studio.android.io.PureJsonCodec.num
import com.heaven.editor.studio.android.io.PureJsonCodec.obj
import com.heaven.editor.studio.android.io.PureJsonCodec.str
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.*

/**
 * Pure-JVM glTF 2.0, GLB v2, and VRM 0.x/1.0 codec preserving meshes, UVs, normals,
 * vertex colors, PBR materials, embedded/sibling textures, node hierarchy, skins, and animations.
 */
object GltfGlbCodec {

    fun importGlb(bytes: ByteArray, fileName: String, isVrm: Boolean = false): UniversalScene3D {
        if (bytes.size < 20) throw IllegalArgumentException("GLB container is truncated.")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bb.getInt(0) != 0x46546C67) throw IllegalArgumentException("Invalid GLB magic header.")
        var off = 12
        var jsonBytes: ByteArray? = null
        var binBytes: ByteArray? = null
        while (off + 8 <= bytes.size) {
            val len = bb.getInt(off)
            val type = bb.getInt(off + 4)
            off += 8
            if (len < 0 || off + len > bytes.size) break
            when (type) {
                0x4E4F534A -> jsonBytes = bytes.copyOfRange(off, off + len)
                0x004E4942 -> binBytes = bytes.copyOfRange(off, off + len)
            }
            off += len
        }
        val json = jsonBytes ?: throw IllegalArgumentException("GLB missing JSON scene chunk.")
        return parseGltfJson(
            String(json, Charsets.UTF_8), fileName, binBytes, emptyMap(),
            if (isVrm) FileFormatId.VRM else FileFormatId.GLB
        )
    }

    fun importGltf(bytes: ByteArray, fileName: String, siblingFiles: Map<String, ByteArray> = emptyMap()): UniversalScene3D {
        return parseGltfJson(String(bytes, Charsets.UTF_8), fileName, null, siblingFiles, FileFormatId.GLTF)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseGltfJson(
        jsonText: String,
        fileName: String,
        glbBin: ByteArray?,
        siblings: Map<String, ByteArray>,
        format: FileFormatId
    ): UniversalScene3D {
        val root = PureJsonCodec.parseObject(jsonText)
        val warnings = ArrayList<String>()
        val deps = ArrayList<DependencyRef>()
        val meta = LinkedHashMap<String, String>()

        val extensions = root.obj("extensions")
        val vrmDetected = format == FileFormatId.VRM || extensions?.containsKey("VRM") == true || extensions?.containsKey("VRMC_vrm") == true
        val effectiveFmt = if (vrmDetected) FileFormatId.VRM else format
        if (vrmDetected) meta["vrm"] = if (extensions?.containsKey("VRMC_vrm") == true) "1.0" else "0.x"

        val bufList = (root.arr("buffers") as? List<Map<String, Any?>>).orEmpty()
        val resolvedBuffers = ArrayList<ByteArray?>(bufList.size)
        bufList.forEachIndexed { i, b ->
            val uri = b.str("uri").orEmpty()
            when {
                i == 0 && uri.isEmpty() && glbBin != null -> resolvedBuffers += glbBin
                uri.startsWith("data:", ignoreCase = true) -> {
                    resolvedBuffers += TextureAndMaterialSystem.decodeDataUri(uri)?.second
                }
                uri.isNotEmpty() -> {
                    val base = uri.substringAfterLast('/').substringAfterLast('\\')
                    val hit = siblings[uri] ?: siblings[base]
                    deps += DependencyRef(uri, "glTF Buffer", hit != null, base.takeIf { hit != null })
                    if (hit == null) warnings += "Missing external glTF buffer '$uri'."
                    resolvedBuffers += hit
                }
                else -> resolvedBuffers += null
            }
        }
        if (resolvedBuffers.isEmpty() && glbBin != null) resolvedBuffers += glbBin

        val bufferViews = (root.arr("bufferViews") as? List<Map<String, Any?>>).orEmpty()
        val accessors = (root.arr("accessors") as? List<Map<String, Any?>>).orEmpty()

        fun readAccessor(idx: Int): Triple<ByteBuffer, Int, Map<String, Any?>>? {
            val acc = accessors.getOrNull(idx) ?: return null
            val bvIdx = acc.intVal("bufferView", -1)
            val bv = bufferViews.getOrNull(bvIdx) ?: return null
            val bytes = resolvedBuffers.getOrNull(bv.intVal("buffer", 0)) ?: return null
            val offset = bv.intVal("byteOffset", 0) + acc.intVal("byteOffset", 0)
            if (offset < 0 || offset >= bytes.size) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(offset)
            return Triple(bb, bv.intVal("byteStride", 0), acc)
        }

        fun compSize(ct: Int) = when (ct) { 5120, 5121 -> 1; 5122, 5123 -> 2; else -> 4 }

        fun readFloats(accIdx: Int, expectedComps: Int): FloatArray? {
            val (bb, strideVal, acc) = readAccessor(accIdx) ?: return null
            val count = acc.intVal("count", 0)
            val ct = acc.intVal("componentType", 5126)
            val srcComps = when (acc.str("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> return null
            }
            val cs = compSize(ct)
            val stride = if (strideVal > 0) strideVal else srcComps * cs
            val base = bb.position()
            val out = FloatArray(count * expectedComps)
            for (i in 0 until count) {
                val p = base + i * stride
                if (p + expectedComps.coerceAtMost(srcComps) * cs > bb.limit()) break
                for (c in 0 until expectedComps) {
                    val v = if (c < srcComps) {
                        val cp = p + c * cs
                        when (ct) {
                            5126 -> bb.getFloat(cp)
                            5121 -> (bb.get(cp).toInt() and 0xFF) / 255f
                            5123 -> (bb.getShort(cp).toInt() and 0xFFFF) / 65535f
                            else -> 0f
                        }
                    } else 0f
                    out[i * expectedComps + c] = v
                }
            }
            return out
        }

        fun readFloatsFlat(accIdx: Int): FloatArray? {
            val (bb, strideVal, acc) = readAccessor(accIdx) ?: return null
            val count = acc.intVal("count", 0)
            val ct = acc.intVal("componentType", 5126)
            val srcComps = when (acc.str("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> return null
            }
            val cs = compSize(ct)
            val stride = if (strideVal > 0) strideVal else srcComps * cs
            val base = bb.position()
            val out = FloatArray(count * srcComps)
            for (i in 0 until count) {
                val p = base + i * stride
                if (p + srcComps * cs > bb.limit()) break
                for (c in 0 until srcComps) {
                    val cp = p + c * cs
                    out[i * srcComps + c] = when (ct) {
                        5126 -> bb.getFloat(cp)
                        5121 -> (bb.get(cp).toInt() and 0xFF) / 255f
                        5123 -> (bb.getShort(cp).toInt() and 0xFFFF) / 65535f
                        else -> 0f
                    }
                }
            }
            return out
        }

        fun readJointInts(accIdx: Int, expectedComps: Int = 4): IntArray? {
            val (bb, strideVal, acc) = readAccessor(accIdx) ?: return null
            val count = acc.intVal("count", 0)
            val ct = acc.intVal("componentType", 5121)
            val srcComps = when (acc.str("type")) {
                "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> return null
            }
            val cs = compSize(ct)
            val stride = if (strideVal > 0) strideVal else srcComps * cs
            val base = bb.position()
            val out = IntArray(count * expectedComps)
            for (i in 0 until count) {
                val p = base + i * stride
                if (p + expectedComps.coerceAtMost(srcComps) * cs > bb.limit()) break
                for (c in 0 until expectedComps) {
                    out[i * expectedComps + c] = if (c < srcComps) {
                        val cp = p + c * cs
                        when (ct) {
                            5121 -> bb.get(cp).toInt() and 0xFF
                            5123 -> bb.getShort(cp).toInt() and 0xFFFF
                            5125 -> bb.getInt(cp)
                            else -> 0
                        }
                    } else 0
                }
            }
            return out
        }

        fun readIndices(accIdx: Int, fallback: Int): IntArray {
            val (bb, strideVal, acc) = readAccessor(accIdx) ?: return IntArray(fallback) { it }
            val count = acc.intVal("count", 0)
            val ct = acc.intVal("componentType", 5123)
            val cs = compSize(ct)
            val stride = if (strideVal > 0) strideVal else cs
            val base = bb.position()
            val out = IntArray(count)
            for (i in 0 until count) {
                val p = base + i * stride
                if (p + cs > bb.limit()) break
                out[i] = when (ct) {
                    5121 -> bb.get(p).toInt() and 0xFF
                    5123 -> bb.getShort(p).toInt() and 0xFFFF
                    5125 -> bb.getInt(p)
                    else -> 0
                }
            }
            return out
        }

        // Textures & images
        val imagesJson = (root.arr("images") as? List<Map<String, Any?>>).orEmpty()
        val texturesJson = (root.arr("textures") as? List<Map<String, Any?>>).orEmpty()
        val textures = imagesJson.mapIndexed { idx, img ->
            val uri = img.str("uri")
            val bvIdx = img.intVal("bufferView", -1)
            val name = img.str("name") ?: uri?.substringAfterLast('/') ?: "Texture_$idx"
            var bytesOut: ByteArray? = null
            var mime = img.str("mimeType") ?: "image/png"
            if (bvIdx >= 0) {
                val bv = bufferViews.getOrNull(bvIdx)
                val buf = bv?.let { resolvedBuffers.getOrNull(it.intVal("buffer", 0)) }
                if (bv != null && buf != null) {
                    val off = bv.intVal("byteOffset", 0)
                    val len = bv.intVal("byteLength", 0)
                    if (off >= 0 && off + len <= buf.size) bytesOut = buf.copyOfRange(off, off + len)
                }
            } else if (!uri.isNullOrBlank()) {
                if (uri.startsWith("data:", true)) {
                    val dec = TextureAndMaterialSystem.decodeDataUri(uri)
                    if (dec != null) { mime = dec.first; bytesOut = dec.second }
                } else {
                    val base = uri.substringAfterLast('/')
                    val hit = siblings[uri] ?: siblings[base]
                    deps += DependencyRef(uri, "Texture", hit != null, base.takeIf { hit != null })
                    if (hit == null) warnings += "Missing external texture '$uri'." else bytesOut = hit
                }
            }
            UniversalTexture("tex_$idx", name, uri, mime, bytesOut)
        }

        fun texIdFromInfo(info: Map<String, Any?>?): String? {
            val texIdx = info?.intVal("index", -1) ?: -1
            val srcImgIdx = texturesJson.getOrNull(texIdx)?.intVal("source", texIdx) ?: return null
            return textures.getOrNull(srcImgIdx)?.id
        }

        // Materials
        val materials = ((root.arr("materials") as? List<Map<String, Any?>>).orEmpty()).mapIndexed { idx, m ->
            val pbr = m.obj("pbrMetallicRoughness")
            val bc = (pbr?.arr("baseColorFactor") as? List<Number>)?.map { it.toFloat() }
            val em = (m.arr("emissiveFactor") as? List<Number>)?.map { it.toFloat() }
            val mExt = m.obj("extensions")
            val ccExt = mExt?.obj("KHR_materials_clearcoat")
            val iorExt = mExt?.obj("KHR_materials_ior")
            val transExt = mExt?.obj("KHR_materials_transmission")
            val sheenExt = mExt?.obj("KHR_materials_sheen")
            val sheenCol = (sheenExt?.arr("sheenColorFactor") as? List<Number>)?.map { it.toFloat() }
            val sheenStrength = sheenCol?.maxOrNull() ?: 0f
            UniversalMaterial(
                id = "gltf_mat_$idx",
                name = m.str("name") ?: "Material_$idx",
                baseColorRgba = floatArrayOf(
                    bc?.getOrNull(0) ?: 0.8f, bc?.getOrNull(1) ?: 0.8f,
                    bc?.getOrNull(2) ?: 0.82f, bc?.getOrNull(3) ?: 1f
                ),
                metallic = pbr?.num("metallicFactor")?.toFloat() ?: 0.1f,
                roughness = pbr?.num("roughnessFactor")?.toFloat() ?: 0.55f,
                emissionRgb = floatArrayOf(em?.getOrNull(0) ?: 0f, em?.getOrNull(1) ?: 0f, em?.getOrNull(2) ?: 0f),
                opacity = bc?.getOrNull(3) ?: 1f,
                doubleSided = m.boolVal("doubleSided", false),
                baseColorTextureId = texIdFromInfo(pbr?.obj("baseColorTexture")),
                normalTextureId = texIdFromInfo(m.obj("normalTexture")),
                metallicRoughnessTextureId = texIdFromInfo(pbr?.obj("metallicRoughnessTexture")),
                aoTextureId = texIdFromInfo(m.obj("occlusionTexture")),
                emissiveTextureId = texIdFromInfo(m.obj("emissiveTexture")),
                clearcoat = ccExt?.num("clearcoatFactor")?.toFloat() ?: 0f,
                clearcoatRoughness = ccExt?.num("clearcoatRoughnessFactor")?.toFloat() ?: 0.1f,
                transmission = transExt?.num("transmissionFactor")?.toFloat() ?: 0f,
                ior = iorExt?.num("ior")?.toFloat() ?: 1.5f,
                sheen = sheenStrength.coerceIn(0f, 1f),
                sheenTintRgb = floatArrayOf(
                    sheenCol?.getOrNull(0) ?: 1f,
                    sheenCol?.getOrNull(1) ?: 1f,
                    sheenCol?.getOrNull(2) ?: 1f
                ),
                alphaMode = m.str("alphaMode") ?: "OPAQUE",
                alphaCutoff = m.num("alphaCutoff")?.toFloat() ?: 0.5f
            )
        }

        // Meshes
        val outMeshes = ArrayList<UniversalMesh>()
        val gltfMeshStart = ArrayList<Int>()
        val meshesJson = (root.arr("meshes") as? List<Map<String, Any?>>).orEmpty()
        meshesJson.forEachIndexed { mIdx, mObj ->
            gltfMeshStart += outMeshes.size
            val mName = mObj.str("name") ?: "Mesh_$mIdx"
            val prims = (mObj.arr("primitives") as? List<Map<String, Any?>>).orEmpty()
            prims.forEachIndexed { pIdx, prim ->
                if (prim.intVal("mode", 4) != 4) return@forEachIndexed
                val attrs = prim.obj("attributes") ?: return@forEachIndexed
                val posIdx = attrs.intVal("POSITION", -1)
                val pos = readFloats(posIdx, 3) ?: return@forEachIndexed
                val norm = attrs.intVal("NORMAL", -1).takeIf { it >= 0 }?.let { readFloats(it, 3) }
                val uv = attrs.intVal("TEXCOORD_0", -1).takeIf { it >= 0 }?.let { readFloats(it, 2) }
                val uvNames = ((prim.obj("extras")?.arr("uvChannelNames")) as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                val lmFlags = ((prim.obj("extras")?.arr("uvChannelLightmap")) as? List<*>)?.map { it == true }.orEmpty()
                val extraUvs = ArrayList<UniversalUvChannel>()
                for (ch in 1..3) {
                    val accIdx = attrs.intVal("TEXCOORD_$ch", -1)
                    if (accIdx >= 0) {
                        val chFloats = readFloats(accIdx, 2)
                        if (chFloats != null && chFloats.size == (pos.size / 3) * 2) {
                            val chName = uvNames.getOrNull(ch)?.takeIf { it.isNotBlank() } ?: "UVMap.$ch"
                            val isLm = lmFlags.getOrNull(ch) == true || chName.contains("lightmap", true)
                            extraUvs += UniversalUvChannel(chName, ch, chFloats, isLm)
                        }
                    }
                }
                val col = attrs.intVal("COLOR_0", -1).takeIf { it >= 0 }?.let { readFloats(it, 3) }
                val joints0 = attrs.intVal("JOINTS_0", -1).takeIf { it >= 0 }?.let { readJointInts(it, 4) }
                val weights0 = attrs.intVal("WEIGHTS_0", -1).takeIf { it >= 0 }?.let { readFloats(it, 4) }
                val idx = prim.num("indices")?.toInt()?.let { readIndices(it, pos.size / 3) } ?: IntArray(pos.size / 3) { it }
                val matIdx = prim.intVal("material", 0).coerceAtLeast(0)
                val ds = materials.getOrNull(matIdx)?.doubleSided ?: false
                val targetNames = ((prim.obj("extras")?.arr("targetNames")) as? List<*>)?.mapNotNull { it?.toString() }
                    ?: ((mObj.obj("extras")?.arr("targetNames")) as? List<*>)?.mapNotNull { it?.toString() }
                    ?: emptyList()
                val rawTargets = (prim.arr("targets") as? List<Map<String, Any?>>).orEmpty()
                val parsedTargets = rawTargets.mapIndexedNotNull { tIdx, tgt ->
                    val tPosAcc = tgt.intVal("POSITION", -1)
                    val tPos = tPosAcc.takeIf { it >= 0 }?.let { readFloats(it, 3) } ?: return@mapIndexedNotNull null
                    val tNorm = tgt.intVal("NORMAL", -1).takeIf { it >= 0 }?.let { readFloats(it, 3) }
                    val tName = targetNames.getOrNull(tIdx)?.takeIf { it.isNotBlank() } ?: "Key_${tIdx + 1}"
                    UniversalMorphTarget(tName, tPos, tNorm)
                }
                val defaultWeights = (mObj.arr("weights") as? List<Number>)?.map { it.toFloat() }?.toFloatArray()
                val subName = if (prims.size > 1) "${mName}_$pIdx" else mName
                outMeshes += UniversalMesh(
                    id = "mesh_${outMeshes.size}",
                    name = subName,
                    positions = pos,
                    normals = norm,
                    uvs = uv,
                    colors = col,
                    indices = idx,
                    materialIndex = matIdx,
                    doubleSided = ds,
                    jointIndices = joints0,
                    jointWeights = weights0,
                    uvChannelName = uvNames.firstOrNull()?.takeIf { it.isNotBlank() } ?: "UVMap",
                    extraUvChannels = extraUvs,
                    morphTargets = parsedTargets,
                    morphWeights = defaultWeights
                )
            }
        }

        // Nodes + parent map
        val nodesJson = (root.arr("nodes") as? List<Map<String, Any?>>).orEmpty()
        val parentOf = HashMap<Int, Int>()
        nodesJson.forEachIndexed { pIdx, n ->
            (n.arr("children") as? List<Number>)?.forEach { c -> parentOf[c.toInt()] = pIdx }
        }
        val nodes = nodesJson.mapIndexed { nIdx, n ->
            val tr = (n.arr("translation") as? List<Number>)?.let {
                doubleArrayOf(it.getOrNull(0)?.toDouble() ?: 0.0, it.getOrNull(1)?.toDouble() ?: 0.0, it.getOrNull(2)?.toDouble() ?: 0.0)
            } ?: doubleArrayOf(0.0, 0.0, 0.0)
            val rotQ = (n.arr("rotation") as? List<Number>)?.let {
                quatToEulerDeg(
                    it.getOrNull(0)?.toFloat() ?: 0f, it.getOrNull(1)?.toFloat() ?: 0f,
                    it.getOrNull(2)?.toFloat() ?: 0f, it.getOrNull(3)?.toFloat() ?: 1f
                )
            } ?: floatArrayOf(0f, 0f, 0f)
            val sc = (n.arr("scale") as? List<Number>)?.let {
                doubleArrayOf(it.getOrNull(0)?.toDouble() ?: 1.0, it.getOrNull(1)?.toDouble() ?: 1.0, it.getOrNull(2)?.toDouble() ?: 1.0)
            } ?: doubleArrayOf(1.0, 1.0, 1.0)
            val gMeshIdx = n.num("mesh")?.toInt()
            val mappedMeshes = if (gMeshIdx != null && gMeshIdx in gltfMeshStart.indices) {
                val s = gltfMeshStart[gMeshIdx]
                val e = gltfMeshStart.getOrElse(gMeshIdx + 1) { outMeshes.size }
                (s until e).toList()
            } else emptyList()
            UniversalNode3D(
                id = "node_$nIdx",
                name = n.str("name") ?: "Node_$nIdx",
                parentId = parentOf[nIdx]?.let { "node_$it" },
                meshIndices = mappedMeshes,
                translation = tr,
                rotationEulerDeg = rotQ,
                scale = sc,
                skinIndex = n.num("skin")?.toInt()
            )
        }

        // Skins
        val skins = ((root.arr("skins") as? List<Map<String, Any?>>).orEmpty()).mapIndexed { sIdx, sk ->
            val jointIndicesList = (sk.arr("joints") as? List<Number>)?.map { it.toInt() }.orEmpty()
            val joints = jointIndicesList.map { j -> nodesJson.getOrNull(j)?.str("name") ?: "Joint_$j" }
            val nodeIdxToJointIdx = jointIndicesList.withIndex().associate { (ji, ni) -> ni to ji }
            val parentJointIndices = jointIndicesList.map { ni ->
                val pNode = parentOf[ni]
                if (pNode != null) nodeIdxToJointIdx[pNode] ?: -1 else -1
            }
            val jointNodeIds = jointIndicesList.map { "node_$it" }
            val ibmAcc = sk.num("inverseBindMatrices")?.toInt()
            val ibmFloats = ibmAcc?.let { readFloats(it, 16) }
            val skelRootId = sk.num("skeleton")?.toInt()?.let { "node_$it" }
            UniversalSkin(
                id = "skin_$sIdx",
                name = sk.str("name") ?: "Skin_$sIdx",
                jointNames = joints,
                parentJointIndices = parentJointIndices,
                jointNodeIds = jointNodeIds,
                inverseBindMatrices = ibmFloats,
                skeletonRootNodeId = skelRootId
            )
        }

        // Animations
        val animations = ((root.arr("animations") as? List<Map<String, Any?>>).orEmpty()).mapIndexed { aIdx, anim ->
            val samplers = (anim.arr("samplers") as? List<Map<String, Any?>>).orEmpty()
            val channels = (anim.arr("channels") as? List<Map<String, Any?>>).orEmpty()
            var maxDur = 0f
            val tracks = channels.mapNotNull { ch ->
                val target = ch.obj("target") ?: return@mapNotNull null
                val targetNode = target.num("node")?.toInt() ?: return@mapNotNull null
                val path = target.str("path") ?: return@mapNotNull null
                val sampler = samplers.getOrNull(ch.intVal("sampler", -1)) ?: return@mapNotNull null
                val interp = sampler.str("interpolation") ?: "LINEAR"
                val times = sampler.num("input")?.toInt()?.let { readFloats(it, 1) } ?: return@mapNotNull null
                if (times.isEmpty()) return@mapNotNull null
                val outAccIdx = sampler.num("output")?.toInt() ?: return@mapNotNull null
                val rawVals = readFloatsFlat(outAccIdx) ?: return@mapNotNull null
                val comps = when (path) {
                    "rotation" -> 4
                    "weights" -> {
                        val meshMorphCount = nodes.getOrNull(targetNode)?.meshIndices?.firstOrNull()
                            ?.let { outMeshes.getOrNull(it)?.morphTargets?.size }
                        val inferred = if (interp == "CUBICSPLINE") {
                            rawVals.size / (times.size * 3).coerceAtLeast(1)
                        } else {
                            rawVals.size / times.size.coerceAtLeast(1)
                        }
                        (meshMorphCount?.takeIf { it > 0 } ?: inferred).coerceAtLeast(1)
                    }
                    else -> 3
                }
                // Collapse CUBICSPLINE [inTangent, value, outTangent] triplets down to evaluated key values
                val vals = if (interp == "CUBICSPLINE" && rawVals.size >= times.size * comps * 3) {
                    FloatArray(times.size * comps).also { collapsed ->
                        for (k in times.indices) {
                            val srcBase = (k * 3 + 1) * comps
                            for (c in 0 until comps) {
                                collapsed[k * comps + c] = rawVals.getOrElse(srcBase + c) { 0f }
                            }
                        }
                    }
                } else rawVals
                times.maxOrNull()?.let { if (it > maxDur) maxDur = it }
                UniversalKeyframeTrack("node_$targetNode", path, times, vals, comps, interp)
            }
            UniversalAnimationClip("anim_$aIdx", anim.str("name") ?: "Action_${aIdx + 1}", maxDur, tracks)
        }

        val sceneName = outMeshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName)
        return UniversalScene3D(
            sourceFormat = effectiveFmt,
            name = sceneName,
            meshes = outMeshes,
            materials = materials,
            textures = textures,
            nodes = nodes,
            skins = skins,
            animations = animations,
            metadata = meta,
            dependencies = deps,
            warnings = warnings.distinct()
        )
    }

    fun exportGltfOrGlb(
        scene: UniversalScene3D,
        baseName: String,
        targetFormat: FileFormatId,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_scene" }
        val binStream = ByteArrayOutputStream(8192)
        val bufferViews = ArrayList<Map<String, Any?>>()
        val accessors = ArrayList<Map<String, Any?>>()
        val gltfMeshes = ArrayList<Map<String, Any?>>()

        fun appendBytes(raw: ByteArray, target: Int? = null): Int {
            while (binStream.size() % 4 != 0) binStream.write(0)
            val offset = binStream.size()
            binStream.write(raw)
            val bvIdx = bufferViews.size
            val bv = LinkedHashMap<String, Any?>()
            bv["buffer"] = 0
            bv["byteOffset"] = offset
            bv["byteLength"] = raw.size
            if (target != null) bv["target"] = target
            bufferViews += bv
            return bvIdx
        }

        scene.meshes.forEachIndexed { idx, mesh ->
            val vCount = mesh.vertexCount
            val pos = FloatArray(mesh.positions.size) { i -> mesh.positions[i] * options.scaleFactor }
            var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
            for (i in 0 until vCount) {
                val x = pos[i * 3]; val y = pos[i * 3 + 1]; val z = pos[i * 3 + 2]
                if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
            }
            val posBv = appendBytes(floatsToLeBytes(pos), 34962)
            val posAcc = accessors.size
            accessors += mapOf(
                "bufferView" to posBv, "componentType" to 5126, "count" to vCount, "type" to "VEC3",
                "min" to listOf(minX, minY, minZ), "max" to listOf(maxX, maxY, maxZ)
            )

            val attrs = LinkedHashMap<String, Int>()
            attrs["POSITION"] = posAcc
            mesh.normals?.takeIf { it.size == pos.size }?.let { n ->
                val bv = appendBytes(floatsToLeBytes(n), 34962)
                attrs["NORMAL"] = accessors.size
                accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to vCount, "type" to "VEC3")
            }
            val exportedUvNames = ArrayList<String>()
            val exportedLmFlags = ArrayList<Boolean>()
            mesh.uvs?.takeIf { it.size == vCount * 2 }?.let { u ->
                val bv = appendBytes(floatsToLeBytes(u), 34962)
                attrs["TEXCOORD_0"] = accessors.size
                accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to vCount, "type" to "VEC2")
                exportedUvNames += mesh.uvChannelName.ifBlank { "UVMap" }
                exportedLmFlags += mesh.uvChannelName.contains("lightmap", true)
            }
            mesh.extraUvChannels.take(3).forEachIndexed { eIdx, ch ->
                if (ch.uvs.size == vCount * 2) {
                    val slot = eIdx + 1
                    val bv = appendBytes(floatsToLeBytes(ch.uvs), 34962)
                    attrs["TEXCOORD_$slot"] = accessors.size
                    accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to vCount, "type" to "VEC2")
                    exportedUvNames += ch.name.ifBlank { "UVMap.$slot" }
                    exportedLmFlags += ch.isLightmap
                }
            }
            mesh.colors?.takeIf { it.size == pos.size }?.let { c ->
                val bv = appendBytes(floatsToLeBytes(c), 34962)
                attrs["COLOR_0"] = accessors.size
                accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to vCount, "type" to "VEC3")
            }
            mesh.jointIndices?.takeIf { it.size == vCount * 4 }?.let { jIdx ->
                val shorts = ShortArray(jIdx.size) { k -> jIdx[k].coerceIn(0, 65535).toShort() }
                val bv = appendBytes(shortsToLeBytes(shorts), 34962)
                attrs["JOINTS_0"] = accessors.size
                accessors += mapOf("bufferView" to bv, "componentType" to 5123, "count" to vCount, "type" to "VEC4")
            }
            mesh.jointWeights?.takeIf { it.size == vCount * 4 }?.let { jW ->
                val bv = appendBytes(floatsToLeBytes(jW), 34962)
                attrs["WEIGHTS_0"] = accessors.size
                accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to vCount, "type" to "VEC4")
            }

            val idxBv = appendBytes(intsToLeBytes(mesh.indices), 34963)
            val idxAcc = accessors.size
            accessors += mapOf("bufferView" to idxBv, "componentType" to 5125, "count" to mesh.indices.size, "type" to "SCALAR")

            val prim = LinkedHashMap<String, Any?>()
            prim["attributes"] = attrs
            prim["indices"] = idxAcc
            if (options.includeMaterials && mesh.materialIndex in scene.materials.indices) {
                prim["material"] = mesh.materialIndex
            }
            val exportedTargetNames = ArrayList<String>()
            if (mesh.morphTargets.isNotEmpty()) {
                val targetDicts = ArrayList<Map<String, Int>>(mesh.morphTargets.size)
                mesh.morphTargets.forEach { mt ->
                    if (mt.positionDeltas.size == vCount * 3) {
                        var tMinX = Float.POSITIVE_INFINITY; var tMinY = Float.POSITIVE_INFINITY; var tMinZ = Float.POSITIVE_INFINITY
                        var tMaxX = Float.NEGATIVE_INFINITY; var tMaxY = Float.NEGATIVE_INFINITY; var tMaxZ = Float.NEGATIVE_INFINITY
                        val scaledDeltas = FloatArray(mt.positionDeltas.size) { k -> mt.positionDeltas[k] * options.scaleFactor }
                        for (vi in 0 until vCount) {
                            val dx = scaledDeltas[vi * 3]; val dy = scaledDeltas[vi * 3 + 1]; val dz = scaledDeltas[vi * 3 + 2]
                            if (dx < tMinX) tMinX = dx; if (dy < tMinY) tMinY = dy; if (dz < tMinZ) tMinZ = dz
                            if (dx > tMaxX) tMaxX = dx; if (dy > tMaxY) tMaxY = dy; if (dz > tMaxZ) tMaxZ = dz
                        }
                        val tPosBv = appendBytes(floatsToLeBytes(scaledDeltas), 34962)
                        val tPosAcc = accessors.size
                        accessors += mapOf(
                            "bufferView" to tPosBv, "componentType" to 5126, "count" to vCount, "type" to "VEC3",
                            "min" to listOf(tMinX, tMinY, tMinZ), "max" to listOf(tMaxX, tMaxY, tMaxZ)
                        )
                        val tMap = LinkedHashMap<String, Int>()
                        tMap["POSITION"] = tPosAcc
                        mt.normalDeltas?.takeIf { it.size == vCount * 3 }?.let { nd ->
                            val tNormBv = appendBytes(floatsToLeBytes(nd), 34962)
                            tMap["NORMAL"] = accessors.size
                            accessors += mapOf("bufferView" to tNormBv, "componentType" to 5126, "count" to vCount, "type" to "VEC3")
                        }
                        targetDicts += tMap
                        exportedTargetNames += mt.name
                    }
                }
                if (targetDicts.isNotEmpty()) {
                    prim["targets"] = targetDicts
                }
            }
            val extrasMap = LinkedHashMap<String, Any?>()
            if (exportedUvNames.isNotEmpty()) {
                extrasMap["uvChannelNames"] = exportedUvNames
                extrasMap["uvChannelLightmap"] = exportedLmFlags
            }
            if (exportedTargetNames.isNotEmpty()) {
                extrasMap["targetNames"] = exportedTargetNames
            }
            if (extrasMap.isNotEmpty()) prim["extras"] = extrasMap

            val meshMap = LinkedHashMap<String, Any?>()
            meshMap["name"] = mesh.name.ifBlank { "Mesh_$idx" }
            meshMap["primitives"] = listOf(prim)
            if (exportedTargetNames.isNotEmpty()) {
                val weightsList = FloatArray(exportedTargetNames.size) { wi ->
                    mesh.morphWeights?.getOrElse(wi) { 0f } ?: 0f
                }.toList()
                meshMap["weights"] = weightsList
            }
            gltfMeshes += meshMap
        }

        // Export Images, Samplers, and Textures when present
        val gltfImages = ArrayList<Map<String, Any?>>()
        val gltfTextures = ArrayList<Map<String, Any?>>()
        val gltfSamplers = ArrayList<Map<String, Any?>>()
        val companionImages = LinkedHashMap<String, ByteArray>()
        val texIdToGltfTexIdx = HashMap<String, Int>()
        if (options.includeTextures && scene.textures.isNotEmpty()) {
            val usedTexBytes = scene.textures.filter { it.encodedBytes != null }
            if (usedTexBytes.isNotEmpty()) {
                gltfSamplers += mapOf("magFilter" to 9729, "minFilter" to 9987, "wrapS" to 10497, "wrapT" to 10497)
            }
            usedTexBytes.forEachIndexed { tIdx, tex ->
                val rawBytes = tex.encodedBytes ?: return@forEachIndexed
                val imgIdx = gltfImages.size
                if (targetFormat == FileFormatId.GLTF) {
                    val safeName = tex.name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        .let { if (it.endsWith(".png", true) || it.endsWith(".jpg", true)) it else "$it.png" }
                    val uniqueName = if (companionImages.containsKey(safeName)) "${tIdx}_$safeName" else safeName
                    companionImages[uniqueName] = rawBytes
                    gltfImages += mapOf("name" to tex.name, "uri" to uniqueName, "mimeType" to tex.mimeType)
                } else {
                    val bv = appendBytes(rawBytes)
                    gltfImages += mapOf("name" to tex.name, "bufferView" to bv, "mimeType" to tex.mimeType)
                }
                val gltfTexIdx = gltfTextures.size
                gltfTextures += mapOf("sampler" to 0, "source" to imgIdx)
                texIdToGltfTexIdx[tex.id] = gltfTexIdx
            }
        }

        val usedMatExtensions = LinkedHashSet<String>()
        val gltfMaterials = if (options.includeMaterials) {
            scene.materials.map { m ->
                val pbr = LinkedHashMap<String, Any?>()
                pbr["baseColorFactor"] = m.baseColorRgba.toList()
                pbr["metallicFactor"] = m.metallic
                pbr["roughnessFactor"] = m.roughness
                texIdToGltfTexIdx[m.baseColorTextureId]?.let { tIdx ->
                    pbr["baseColorTexture"] = mapOf("index" to tIdx)
                }
                val mrTexId = m.metallicRoughnessTextureId ?: m.roughnessTextureId ?: m.metallicTextureId
                texIdToGltfTexIdx[mrTexId]?.let { tIdx ->
                    pbr["metallicRoughnessTexture"] = mapOf("index" to tIdx)
                }

                val matMap = LinkedHashMap<String, Any?>()
                matMap["name"] = m.name
                matMap["doubleSided"] = m.doubleSided
                matMap["pbrMetallicRoughness"] = pbr
                if (m.alphaMode != "OPAQUE") {
                    matMap["alphaMode"] = m.alphaMode
                    if (m.alphaMode == "MASK") matMap["alphaCutoff"] = m.alphaCutoff
                }
                if (m.emissionRgb.any { it > 0.001f }) {
                    matMap["emissiveFactor"] = m.emissionRgb.map { it.coerceIn(0f, 1f) }
                }
                texIdToGltfTexIdx[m.normalTextureId]?.let { tIdx ->
                    matMap["normalTexture"] = mapOf("index" to tIdx)
                }
                texIdToGltfTexIdx[m.aoTextureId]?.let { tIdx ->
                    matMap["occlusionTexture"] = mapOf("index" to tIdx)
                }
                texIdToGltfTexIdx[m.emissiveTextureId]?.let { tIdx ->
                    matMap["emissiveTexture"] = mapOf("index" to tIdx)
                }

                val matExts = LinkedHashMap<String, Any?>()
                if (m.clearcoat > 0.001f) {
                    usedMatExtensions += "KHR_materials_clearcoat"
                    matExts["KHR_materials_clearcoat"] = mapOf(
                        "clearcoatFactor" to m.clearcoat,
                        "clearcoatRoughnessFactor" to m.clearcoatRoughness
                    )
                }
                if (abs(m.ior - 1.5f) > 0.01f) {
                    usedMatExtensions += "KHR_materials_ior"
                    matExts["KHR_materials_ior"] = mapOf("ior" to m.ior)
                }
                if (m.transmission > 0.001f) {
                    usedMatExtensions += "KHR_materials_transmission"
                    matExts["KHR_materials_transmission"] = mapOf("transmissionFactor" to m.transmission)
                }
                if (m.sheen > 0.001f) {
                    usedMatExtensions += "KHR_materials_sheen"
                    matExts["KHR_materials_sheen"] = mapOf(
                        "sheenColorFactor" to listOf(
                            m.sheenTintRgb.getOrElse(0) { 1f } * m.sheen,
                            m.sheenTintRgb.getOrElse(1) { 1f } * m.sheen,
                            m.sheenTintRgb.getOrElse(2) { 1f } * m.sheen
                        ),
                        "sheenRoughnessFactor" to 0.5f
                    )
                }
                if (matExts.isNotEmpty()) matMap["extensions"] = matExts
                matMap
            }
        } else emptyList()

        // Build complete node hierarchy: meshes + joint/armature nodes if skins are present
        val gltfNodes = ArrayList<MutableMap<String, Any?>>()
        val childrenOfNode = HashMap<Int, MutableList<Int>>()
        val nodeIdToGltfIdx = HashMap<String, Int>()
        val rootNodeIndices = ArrayList<Int>()

        if (scene.nodes.isNotEmpty()) {
            scene.nodes.forEachIndexed { nIdx, n ->
                nodeIdToGltfIdx[n.id] = nIdx
            }
            scene.nodes.forEachIndexed { nIdx, n ->
                val pIdx = n.parentId?.let { nodeIdToGltfIdx[it] }
                if (pIdx != null) {
                    childrenOfNode.getOrPut(pIdx) { ArrayList() }.add(nIdx)
                } else {
                    rootNodeIndices += nIdx
                }
            }
            scene.nodes.forEachIndexed { nIdx, n ->
                val m = LinkedHashMap<String, Any?>()
                m["name"] = n.name
                n.meshIndices.firstOrNull()?.takeIf { it in gltfMeshes.indices }?.let { m["mesh"] = it }
                n.skinIndex?.takeIf { it in scene.skins.indices }?.let { m["skin"] = it }
                if (n.translation.any { abs(it) > 1e-6 }) {
                    m["translation"] = listOf(n.translation[0].toFloat(), n.translation[1].toFloat(), n.translation[2].toFloat())
                }
                if (n.rotationEulerDeg.any { abs(it) > 1e-4f }) {
                    m["rotation"] = eulerDegToQuat(n.rotationEulerDeg[0], n.rotationEulerDeg[1], n.rotationEulerDeg[2]).toList()
                }
                if (n.scale.any { abs(it - 1.0) > 1e-5 }) {
                    m["scale"] = listOf(n.scale[0].toFloat(), n.scale[1].toFloat(), n.scale[2].toFloat())
                }
                childrenOfNode[nIdx]?.takeIf { it.isNotEmpty() }?.let { m["children"] = it }
                gltfNodes += m
            }
        } else {
            gltfMeshes.indices.forEach { i ->
                gltfNodes += mutableMapOf("name" to scene.meshes[i].name, "mesh" to i)
                rootNodeIndices += i
            }
        }

        // Emit glTF skins array when present
        val gltfSkins = ArrayList<Map<String, Any?>>()
        if (scene.skins.isNotEmpty()) {
            scene.skins.forEach { sk ->
                val jointNodeIndices = if (sk.jointNodeIds.isNotEmpty()) {
                    sk.jointNodeIds.mapNotNull { nodeIdToGltfIdx[it] }
                } else {
                    sk.jointNames.mapNotNull { jName ->
                        scene.nodes.indexOfFirst { it.name == jName }.takeIf { it >= 0 }
                    }
                }
                if (jointNodeIndices.isNotEmpty()) {
                    val skinMap = LinkedHashMap<String, Any?>()
                    skinMap["name"] = sk.name
                    skinMap["joints"] = jointNodeIndices
                    sk.skeletonRootNodeId?.let { nodeIdToGltfIdx[it] }?.let { skinMap["skeleton"] = it }
                    val ibm = sk.inverseBindMatrices?.takeIf { it.size == jointNodeIndices.size * 16 }
                    if (ibm != null) {
                        val bv = appendBytes(floatsToLeBytes(ibm))
                        val accIdx = accessors.size
                        accessors += mapOf("bufferView" to bv, "componentType" to 5126, "count" to jointNodeIndices.size, "type" to "MAT4")
                        skinMap["inverseBindMatrices"] = accIdx
                    }
                    gltfSkins += skinMap
                }
            }
        }

        val gltfAnimations = ArrayList<Map<String, Any?>>()
        if (options.includeAnimation && scene.animations.isNotEmpty()) {
            scene.animations.forEach { clip ->
                val samplers = ArrayList<Map<String, Any?>>()
                val channels = ArrayList<Map<String, Any?>>()
                clip.tracks.forEach { trk ->
                    val nodeIdx = nodeIdToGltfIdx[trk.targetNodeId] ?: return@forEach
                    val ts = trk.timesSec
                    if (ts.isEmpty()) return@forEach
                    var tMin = Float.POSITIVE_INFINITY
                    var tMax = Float.NEGATIVE_INFINITY
                    for (t in ts) {
                        if (t < tMin) tMin = t
                        if (t > tMax) tMax = t
                    }
                    val inputBv = appendBytes(floatsToLeBytes(ts))
                    val inputAcc = accessors.size
                    accessors += mapOf(
                        "bufferView" to inputBv,
                        "componentType" to 5126,
                        "count" to ts.size,
                        "type" to "SCALAR",
                        "min" to listOf(tMin),
                        "max" to listOf(tMax)
                    )

                    val (outPath, outComps, baseValues) = when (trk.property.lowercase()) {
                        "translation" -> Triple("translation", 3, trk.values)
                        "scale" -> Triple("scale", 3, trk.values)
                        "rotation" -> Triple("rotation", 4, trk.values)
                        "rotation_euler" -> {
                            val qVals = FloatArray(ts.size * 4)
                            for (k in ts.indices) {
                                val rx = trk.values.getOrElse(k * trk.componentsPerSample) { 0f }
                                val ry = trk.values.getOrElse(k * trk.componentsPerSample + 1) { 0f }
                                val rz = trk.values.getOrElse(k * trk.componentsPerSample + 2) { 0f }
                                val q = eulerDegToQuat(rx, ry, rz)
                                qVals[k * 4] = q[0]; qVals[k * 4 + 1] = q[1]; qVals[k * 4 + 2] = q[2]; qVals[k * 4 + 3] = q[3]
                            }
                            Triple("rotation", 4, qVals)
                        }
                        "weights" -> Triple("weights", trk.componentsPerSample.coerceAtLeast(1), trk.values)
                        else -> return@forEach
                    }

                    val interp = when (trk.interpolation.uppercase()) {
                        "STEP", "STEPPED" -> "STEP"
                        "CUBICSPLINE" -> "CUBICSPLINE"
                        else -> "LINEAR"
                    }

                    val gltfOutType = when {
                        outPath == "weights" -> "SCALAR"
                        outComps == 4 -> "VEC4"
                        else -> "VEC3"
                    }
                    val packedVals = if (interp == "CUBICSPLINE") {
                        // glTF 2.0 spec requires [inTangent, value, outTangent] triplets
                        FloatArray(ts.size * outComps * 3).also { out ->
                            for (k in ts.indices) {
                                val srcOff = k * outComps
                                val dstValOff = (k * 3 + 1) * outComps
                                for (c in 0 until outComps) {
                                    out[dstValOff + c] = baseValues.getOrElse(srcOff + c) { 0f }
                                }
                            }
                        }
                    } else {
                        baseValues
                    }
                    val outAccessorCount = if (outPath == "weights") {
                        packedVals.size
                    } else {
                        ts.size * if (interp == "CUBICSPLINE") 3 else 1
                    }
                    val outBv = appendBytes(floatsToLeBytes(packedVals))
                    val outAcc = accessors.size
                    accessors += mapOf(
                        "bufferView" to outBv,
                        "componentType" to 5126,
                        "count" to outAccessorCount,
                        "type" to gltfOutType
                    )

                    val sIdx = samplers.size
                    samplers += mapOf("input" to inputAcc, "interpolation" to interp, "output" to outAcc)
                    channels += mapOf("sampler" to sIdx, "target" to mapOf("node" to nodeIdx, "path" to outPath))
                }
                if (channels.isNotEmpty()) {
                    gltfAnimations += mapOf("name" to clip.name, "samplers" to samplers, "channels" to channels)
                }
            }
        }

        val binRaw = binStream.toByteArray()

        val root = LinkedHashMap<String, Any?>()
        root["asset"] = mapOf("version" to "2.0", "generator" to "HEAVEN STUDIO Universal I/O")
        root["scene"] = 0
        root["scenes"] = listOf(mapOf("nodes" to rootNodeIndices.ifEmpty { gltfNodes.indices.toList() }))
        root["nodes"] = gltfNodes
        root["meshes"] = gltfMeshes
        if (gltfSkins.isNotEmpty()) root["skins"] = gltfSkins
        if (gltfAnimations.isNotEmpty()) root["animations"] = gltfAnimations
        if (gltfMaterials.isNotEmpty()) root["materials"] = gltfMaterials
        if (gltfTextures.isNotEmpty()) root["textures"] = gltfTextures
        if (gltfImages.isNotEmpty()) root["images"] = gltfImages
        if (gltfSamplers.isNotEmpty()) root["samplers"] = gltfSamplers
        root["bufferViews"] = bufferViews
        root["accessors"] = accessors

        val allExtUsed = ArrayList<String>(usedMatExtensions)
        if (targetFormat == FileFormatId.VRM) {
            allExtUsed.add("VRM")
            val humanBones = ArrayList<Map<String, Any?>>()
            scene.skins.firstOrNull()?.let { sk ->
                sk.jointNames.forEachIndexed { ji, jName ->
                    val nodeIdx = sk.jointNodeIds.getOrNull(ji)?.let { nodeIdToGltfIdx[it] } ?: return@forEachIndexed
                    val vrmBone = mapJointNameToVrmBone(jName)
                    if (vrmBone != null) {
                        humanBones += mapOf("bone" to vrmBone, "node" to nodeIdx, "useDefaultValues" to true)
                    }
                }
            }
            root["extensions"] = mapOf(
                "VRM" to mapOf(
                    "exporterVersion" to "HEAVEN EDITOR STUDIO ${com.heaven.editor.studio.android.BuildConfig.VERSION_NAME}",
                    "meta" to mapOf("title" to cleanBase, "author" to "Tushar Kanti Das"),
                    "humanoid" to mapOf("humanBones" to humanBones)
                )
            )
        }
        if (allExtUsed.isNotEmpty()) {
            root["extensionsUsed"] = allExtUsed.distinct()
        }

        if (targetFormat == FileFormatId.GLTF) {
            val binName = "$cleanBase.bin"
            root["buffers"] = listOf(mapOf("uri" to binName, "byteLength" to binRaw.size))
            val jsonBytes = PureJsonCodec.stringify(root, pretty = true).toByteArray(Charsets.UTF_8)
            val companions = LinkedHashMap<String, ByteArray>()
            companions[binName] = binRaw
            companions.putAll(companionImages)
            return UniversalExportOutput(FileFormatId.GLTF, "$cleanBase.gltf", jsonBytes, companions)
        }

        // GLB or VRM binary container
        root["buffers"] = listOf(mapOf("byteLength" to binRaw.size))
        val jsonRaw = PureJsonCodec.stringify(root, pretty = false).toByteArray(Charsets.UTF_8)
        val jsonPad = ((jsonRaw.size + 3) / 4) * 4
        val binPad = ((binRaw.size + 3) / 4) * 4
        val totalLen = 12 + 8 + jsonPad + 8 + binPad
        val glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        glb.putInt(0x46546C67)
        glb.putInt(2)
        glb.putInt(totalLen)
        glb.putInt(jsonPad)
        glb.putInt(0x4E4F534A)
        glb.put(jsonRaw)
        repeat(jsonPad - jsonRaw.size) { glb.put(' '.code.toByte()) }
        glb.putInt(binPad)
        glb.putInt(0x004E4942)
        glb.put(binRaw)
        repeat(binPad - binRaw.size) { glb.put(0.toByte()) }

        val ext = if (targetFormat == FileFormatId.VRM) "vrm" else "glb"
        return UniversalExportOutput(targetFormat, "$cleanBase.$ext", glb.array())
    }

    private fun shortsToLeBytes(arr: ShortArray): ByteArray {
        val bb = ByteBuffer.allocate(arr.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(arr)
        return bb.array()
    }

    private fun eulerDegToQuat(rxDeg: Float, ryDeg: Float, rzDeg: Float): FloatArray {
        val hx = Math.toRadians(rxDeg.toDouble()) * 0.5
        val hy = Math.toRadians(ryDeg.toDouble()) * 0.5
        val hz = Math.toRadians(rzDeg.toDouble()) * 0.5
        val cx = cos(hx); val sx = sin(hx)
        val cy = cos(hy); val sy = sin(hy)
        val cz = cos(hz); val sz = sin(hz)
        val qw = (cx * cy * cz + sx * sy * sz).toFloat()
        val qx = (sx * cy * cz - cx * sy * sz).toFloat()
        val qy = (cx * sy * cz + sx * cy * sz).toFloat()
        val qz = (cx * cy * sz - sx * sy * cz).toFloat()
        return floatArrayOf(qx, qy, qz, qw)
    }

    private fun mapJointNameToVrmBone(name: String): String? {
        val l = name.lowercase()
        return when {
            l == "hips" || l == "pelvis" -> "hips"
            "spine" in l -> "spine"
            "chest" in l -> "chest"
            "neck" in l -> "neck"
            "head" in l -> "head"
            "jaw" in l -> "jaw"
            "upper_arm.l" in l || l == "leftupperarm" -> "leftUpperArm"
            "forearm.l" in l || l == "leftlowerarm" -> "leftLowerArm"
            "hand.l" in l || l == "lefthand" -> "leftHand"
            "upper_arm.r" in l || l == "rightupperarm" -> "rightUpperArm"
            "forearm.r" in l || l == "rightlowerarm" -> "rightLowerArm"
            "hand.r" in l || l == "righthand" -> "rightHand"
            "thigh.l" in l || l == "leftupperleg" -> "leftUpperLeg"
            "shin.l" in l || l == "leftlowerleg" -> "leftLowerLeg"
            "foot.l" in l || l == "leftfoot" -> "leftFoot"
            "thigh.r" in l || l == "rightupperleg" -> "rightUpperLeg"
            "shin.r" in l || l == "rightlowerleg" -> "rightLowerLeg"
            "foot.r" in l || l == "rightfoot" -> "rightFoot"
            else -> null
        }
    }

    private fun floatsToLeBytes(arr: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(arr)
        return bb.array()
    }

    private fun intsToLeBytes(arr: IntArray): ByteArray {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asIntBuffer().put(arr)
        return bb.array()
    }

    private fun quatToEulerDeg(x: Float, y: Float, z: Float, w: Float): FloatArray {
        val sinr = 2.0 * (w * x + y * z)
        val cosr = 1.0 - 2.0 * (x * x + y * y)
        val rx = atan2(sinr, cosr)
        val sinp = (2.0 * (w * y - z * x)).coerceIn(-1.0, 1.0)
        val ry = asin(sinp)
        val siny = 2.0 * (w * z + x * y)
        val cosy = 1.0 - 2.0 * (y * y + z * z)
        val rz = atan2(siny, cosy)
        val deg = (180.0 / PI).toFloat()
        return floatArrayOf(rx.toFloat() * deg, ry.toFloat() * deg, rz.toFloat() * deg)
    }
}
