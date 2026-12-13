package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import com.heaven.editor.studio.android.io.*
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Pure-JVM XML & OPC-ZIP 3D codecs for DAE (Collada), X3D, AMF, and 3MF.
 */
object ColladaX3dAmf3mfCodec {

    // ==================== DAE (COLLADA 1.4/1.5) ====================

    private data class DaeEffectInfo(
        val diffuseRgba: FloatArray = floatArrayOf(0.78f, 0.8f, 0.84f, 1f),
        val emissiveRgb: FloatArray = floatArrayOf(0f, 0f, 0f),
        val metallic: Float = 0.05f,
        val roughness: Float = 0.5f,
        val opacity: Float = 1f,
        val diffuseTexId: String? = null,
        val emissiveTexId: String? = null
    )

    fun importDae(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        val doc = parseXmlSecure(bytes)
        val materials = ArrayList<UniversalMaterial>()
        val deps = ArrayList<DependencyRef>()
        val textures = ArrayList<UniversalTexture>()
        val warnings = ArrayList<String>()

        // 1. Collect <image> references
        val imageMap = HashMap<String, String>()
        val imgs = doc.getElementsByTagName("image")
        for (i in 0 until imgs.length) {
            val el = imgs.item(i) as? Element ?: continue
            val id = el.getAttribute("id")
            val initFrom = el.getElementsByTagName("init_from").item(0)?.textContent?.trim().orEmpty()
            if (initFrom.isNotEmpty()) {
                val base = initFrom.replace('\\', '/').substringAfterLast('/')
                val hit = lookupSibling(siblingFiles, initFrom)
                deps += DependencyRef(initFrom, "Collada Texture", hit != null, base.takeIf { hit != null })
                if (hit != null) {
                    val texId = "dae_tex_${textures.size}"
                    textures += UniversalTexture(texId, base, guessMime(base), encodedBytes = hit)
                    imageMap[id] = texId
                } else {
                    warnings += "Missing Collada texture '$initFrom'."
                }
            }
        }

        // 2. Parse <effect> (newparam surface/sampler2D chain + phong/blinn/lambert params)
        val effectMap = HashMap<String, DaeEffectInfo>()
        val effects = doc.getElementsByTagName("effect")
        for (i in 0 until effects.length) {
            val eff = effects.item(i) as? Element ?: continue
            val eid = eff.getAttribute("id")
            val surfaces = HashMap<String, String>()   // surface sid -> imageId
            val samplers = HashMap<String, String>()   // sampler sid -> surface sid
            val newParams = eff.getElementsByTagName("newparam")
            for (k in 0 until newParams.length) {
                val np = newParams.item(k) as? Element ?: continue
                val sid = np.getAttribute("sid")
                val surf = np.getElementsByTagName("surface").item(0) as? Element
                if (surf != null) {
                    val imgId = surf.getElementsByTagName("init_from").item(0)?.textContent?.trim().orEmpty()
                    if (imgId.isNotEmpty()) surfaces[sid] = imgId
                }
                val samp = np.getElementsByTagName("sampler2D").item(0) as? Element
                if (samp != null) {
                    val srcSid = samp.getElementsByTagName("source").item(0)?.textContent?.trim().orEmpty()
                    if (srcSid.isNotEmpty()) samplers[sid] = srcSid
                }
            }

            fun resolveSamplerTexId(holderTag: String): String? {
                val holder = eff.getElementsByTagName(holderTag).item(0) as? Element ?: return null
                val texEl = holder.getElementsByTagName("texture").item(0) as? Element ?: return null
                val ref = texEl.getAttribute("texture")
                val imgId = samplers[ref]?.let { surfaces[it] } ?: surfaces[ref] ?: ref
                return imageMap[imgId]
            }

            fun readColor4(holderTag: String): FloatArray? {
                val holder = eff.getElementsByTagName(holderTag).item(0) as? Element ?: return null
                val colText = holder.getElementsByTagName("color").item(0)?.textContent ?: return null
                val floats = parseFloatList(colText)
                return if (floats.size >= 3) floatArrayOf(floats[0], floats[1], floats[2], floats.getOrElse(3) { 1f }) else null
            }

            val diffColor = readColor4("diffuse") ?: floatArrayOf(0.78f, 0.8f, 0.84f, 1f)
            val emisColor = readColor4("emission")
            val specColor = readColor4("specular")
            val shininess = (eff.getElementsByTagName("shininess").item(0) as? Element)
                ?.getElementsByTagName("float")?.item(0)?.textContent?.trim()?.toFloatOrNull()
            val transparency = (eff.getElementsByTagName("transparency").item(0) as? Element)
                ?.getElementsByTagName("float")?.item(0)?.textContent?.trim()?.toFloatOrNull()
            val opacity = (transparency ?: diffColor[3]).coerceIn(0f, 1f)
            val metallic = specColor?.let { ((it[0] + it[1] + it[2]) / 3f).coerceIn(0f, 1f) } ?: 0.05f
            val roughness = if (shininess != null) (1f - (shininess / 128f).coerceIn(0f, 1f)).coerceIn(0.05f, 1f) else 0.5f

            effectMap[eid] = DaeEffectInfo(
                diffuseRgba = floatArrayOf(diffColor[0], diffColor[1], diffColor[2], opacity),
                emissiveRgb = if (emisColor != null) floatArrayOf(emisColor[0], emisColor[1], emisColor[2]) else floatArrayOf(0f, 0f, 0f),
                metallic = metallic,
                roughness = roughness,
                opacity = opacity,
                diffuseTexId = resolveSamplerTexId("diffuse"),
                emissiveTexId = resolveSamplerTexId("emission")
            )
        }

        // 3. Parse <material>
        val matEls = doc.getElementsByTagName("material")
        val matIdxById = HashMap<String, Int>()
        for (i in 0 until matEls.length) {
            val mEl = matEls.item(i) as? Element ?: continue
            val mid = mEl.getAttribute("id").ifBlank { "mat_$i" }
            val mName = mEl.getAttribute("name").ifBlank { mid }
            val instEff = (mEl.getElementsByTagName("instance_effect").item(0) as? Element)?.getAttribute("url")?.removePrefix("#")
            val eff = instEff?.let { effectMap[it] } ?: DaeEffectInfo()
            matIdxById[mid] = materials.size
            materials += UniversalMaterial(
                id = mid,
                name = mName,
                baseColorRgba = eff.diffuseRgba,
                metallic = eff.metallic,
                roughness = eff.roughness,
                emissionRgb = eff.emissiveRgb,
                opacity = eff.opacity,
                baseColorTextureId = eff.diffuseTexId,
                emissiveTextureId = eff.emissiveTexId
            )
        }

        // 4. Parse <geometry> primitives (storing geomId -> list of mesh indices for bind_material linking)
        val rawMeshes = ArrayList<UniversalMesh>()
        val rawMeshTriMatRefs = ArrayList<String>()
        val geomIdToMeshIndices = HashMap<String, MutableList<Int>>()
        val geomNodes = doc.getElementsByTagName("geometry")
        for (g in 0 until geomNodes.length) {
            val geom = geomNodes.item(g) as? Element ?: continue
            val gid = geom.getAttribute("id").ifBlank { "geom_$g" }
            val gName = geom.getAttribute("name").ifBlank { gid }
            val meshEl = geom.getElementsByTagName("mesh").item(0) as? Element ?: continue
            val sources = HashMap<String, FloatArray>()
            val srcEls = meshEl.getElementsByTagName("source")
            for (s in 0 until srcEls.length) {
                val sEl = srcEls.item(s) as? Element ?: continue
                val sid = sEl.getAttribute("id")
                val fa = sEl.getElementsByTagName("float_array").item(0)?.textContent ?: continue
                sources[sid] = parseFloatList(fa)
            }
            val vertsEls = meshEl.getElementsByTagName("vertices")
            val vertSourceAlias = HashMap<String, String>()
            for (v in 0 until vertsEls.length) {
                val vEl = vertsEls.item(v) as? Element ?: continue
                val vid = vEl.getAttribute("id")
                val inp = vEl.getElementsByTagName("input")
                for (k in 0 until inp.length) {
                    val inEl = inp.item(k) as? Element ?: continue
                    if (inEl.getAttribute("semantic") == "POSITION") {
                        vertSourceAlias[vid] = inEl.getAttribute("source").removePrefix("#")
                    }
                }
            }

            fun extractPrimitives(tagName: String, isPolylist: Boolean) {
                val els = meshEl.getElementsByTagName(tagName)
                for (pIdx in 0 until els.length) {
                    val el = els.item(pIdx) as? Element ?: continue
                    val inputs = el.getElementsByTagName("input")
                    var stride = 0
                    var posOff = -1; var posKey = ""
                    var nrmOff = -1; var nrmKey = ""
                    val uvInputs = ArrayList<Triple<Int, Int, String>>()
                    for (k in 0 until inputs.length) {
                        val inEl = inputs.item(k) as? Element ?: continue
                        val off = inEl.getAttribute("offset").toIntOrNull() ?: 0
                        if (off + 1 > stride) stride = off + 1
                        val sem = inEl.getAttribute("semantic").uppercase()
                        val rawSrc = inEl.getAttribute("source").removePrefix("#")
                        val resolvedSrc = vertSourceAlias[rawSrc] ?: rawSrc
                        when (sem) {
                            "VERTEX", "POSITION" -> if (posOff < 0) { posOff = off; posKey = resolvedSrc }
                            "NORMAL" -> if (nrmOff < 0) { nrmOff = off; nrmKey = resolvedSrc }
                            "TEXCOORD" -> {
                                val setIdx = inEl.getAttribute("set").toIntOrNull() ?: uvInputs.size
                                uvInputs += Triple(setIdx, off, resolvedSrc)
                            }
                        }
                    }
                    uvInputs.sortBy { it.first }
                    if (posOff < 0 || stride <= 0) continue
                    val srcPos = sources[posKey] ?: continue
                    val srcNrm = sources[nrmKey]
                    val activeUvSources = uvInputs.mapNotNull { (setIdx, off, key) ->
                        sources[key]?.let { arr -> Triple(setIdx, off, arr) }
                    }
                    val rawIdx = el.getElementsByTagName("p").item(0)?.textContent?.let { parseIntList(it) } ?: continue
                    val vcounts = if (isPolylist) {
                        el.getElementsByTagName("vcount").item(0)?.textContent?.let { parseIntList(it) }
                    } else null

                    val outPos = ArrayList<Float>()
                    val outNrm = if (srcNrm != null) ArrayList<Float>() else null
                    val outUvs = Array(activeUvSources.size) { ArrayList<Float>() }
                    val outIdx = ArrayList<Int>()
                    val cache = HashMap<String, Int>()

                    fun internCorner(cBase: Int): Int {
                        val vi = rawIdx.getOrElse(cBase + posOff) { 0 }
                        val ni = if (nrmOff >= 0) rawIdx.getOrElse(cBase + nrmOff) { -1 } else -1
                        val key = if (activeUvSources.isEmpty()) "$vi/$ni" else buildString {
                            append(vi).append('/').append(ni)
                            for ((_, uOff, _) in activeUvSources) {
                                append('/').append(rawIdx.getOrElse(cBase + uOff) { -1 })
                            }
                        }
                        return cache.getOrPut(key) {
                            val idx = outPos.size / 3
                            outPos.add(srcPos.getOrElse(vi * 3) { 0f })
                            outPos.add(srcPos.getOrElse(vi * 3 + 1) { 0f })
                            outPos.add(srcPos.getOrElse(vi * 3 + 2) { 0f })
                            if (outNrm != null && srcNrm != null) {
                                outNrm.add(srcNrm.getOrElse(ni * 3) { 0f })
                                outNrm.add(srcNrm.getOrElse(ni * 3 + 1) { 1f })
                                outNrm.add(srcNrm.getOrElse(ni * 3 + 2) { 0f })
                            }
                            activeUvSources.forEachIndexed { ui, (_, uOff, srcArr) ->
                                val ti = rawIdx.getOrElse(cBase + uOff) { -1 }
                                outUvs[ui].add(srcArr.getOrElse(ti * 2) { 0f })
                                outUvs[ui].add(srcArr.getOrElse(ti * 2 + 1) { 0f })
                            }
                            idx
                        }
                    }

                    if (vcounts != null) {
                        var cursor = 0
                        for (polyLen in vcounts) {
                            if (polyLen >= 3 && cursor + polyLen * stride <= rawIdx.size) {
                                val v0 = internCorner(cursor)
                                for (k in 1 until polyLen - 1) {
                                    outIdx.add(v0)
                                    outIdx.add(internCorner(cursor + k * stride))
                                    outIdx.add(internCorner(cursor + (k + 1) * stride))
                                }
                            }
                            cursor += polyLen * stride
                        }
                    } else {
                        var cursor = 0
                        while (cursor + 3 * stride <= rawIdx.size) {
                            outIdx.add(internCorner(cursor))
                            outIdx.add(internCorner(cursor + stride))
                            outIdx.add(internCorner(cursor + 2 * stride))
                            cursor += 3 * stride
                        }
                    }

                    if (outIdx.size >= 3) {
                        val matRef = el.getAttribute("material")
                        val primaryUv = outUvs.firstOrNull()?.toFloatArray()
                        val extraChannels = if (outUvs.size > 1) {
                            (1 until outUvs.size).map { ci ->
                                UniversalUvChannel("UVMap.$ci", ci, outUvs[ci].toFloatArray(), false)
                            }
                        } else emptyList()
                        val mIdx = rawMeshes.size
                        geomIdToMeshIndices.getOrPut(gid) { ArrayList() }.add(mIdx)
                        rawMeshTriMatRefs += matRef
                        rawMeshes += UniversalMesh(
                            id = "dae_mesh_$mIdx",
                            name = gName,
                            positions = outPos.toFloatArray(),
                            normals = outNrm?.toFloatArray(),
                            uvs = primaryUv,
                            indices = outIdx.toIntArray(),
                            materialIndex = matIdxById[matRef] ?: 0,
                            extraUvChannels = extraChannels
                        )
                    }
                }
            }
            extractPrimitives("triangles", isPolylist = false)
            extractPrimitives("polylist", isPolylist = true)
        }

        // 5. Parse <library_controllers> Skins
        val skins = ArrayList<UniversalSkin>()
        val skinEls = doc.getElementsByTagName("skin")
        val ctrlIdToGeomId = HashMap<String, String>()
        val finalMeshes = rawMeshes.toMutableList()
        val skinnedMeshIndices = HashSet<Int>()

        // Walk <node type="JOINT"> cleanly
        val nodeEls = doc.getElementsByTagName("node")
        val jointNodes = ArrayList<UniversalNode3D>()
        val jointIdToIdx = HashMap<String, Int>()
        val daeJointParentIds = HashMap<String, String?>()
        val jointElements = ArrayList<Element>()
        val daeRawIdToUnifiedNodeId = HashMap<String, String>()

        for (i in 0 until nodeEls.length) {
            val nEl = nodeEls.item(i) as? Element ?: continue
            if (nEl.getAttribute("type").equals("JOINT", ignoreCase = true)) {
                val jid = nEl.getAttribute("id").ifBlank { "joint_${jointElements.size}" }
                val unifiedId = "dae_joint_${jointElements.size}"
                jointIdToIdx[jid] = jointElements.size
                daeRawIdToUnifiedNodeId[jid] = unifiedId
                jointElements += nEl
                val pEl = nEl.parentNode as? Element
                daeJointParentIds[jid] = if (pEl != null && pEl.tagName == "node" && pEl.getAttribute("type").equals("JOINT", ignoreCase = true)) {
                    pEl.getAttribute("id").ifBlank { null }
                } else null
            }
        }
        jointElements.forEachIndexed { ji, el ->
            val jid = el.getAttribute("id").ifBlank { "joint_$ji" }
            val jName = el.getAttribute("name").ifBlank { jid }
            val (t, r, s) = parseDaeNodeTransform(el)
            jointNodes += UniversalNode3D(
                id = daeRawIdToUnifiedNodeId[jid]!!,
                name = jName,
                parentId = daeJointParentIds[jid]?.let { pid -> daeRawIdToUnifiedNodeId[pid] },
                translation = t,
                rotationEulerDeg = r,
                scale = s,
                extraAttributes = mapOf("isJoint" to "true")
            )
        }

        if (skinEls.length > 0 || jointNodes.isNotEmpty()) {
            var jointNames = jointNodes.map { it.name }
            var ibmFloats: FloatArray? = null
            for (sIdx in 0 until skinEls.length) {
                val skinEl = skinEls.item(sIdx) as? Element ?: continue
                val ctrlEl = skinEl.parentNode as? Element
                val ctrlId = ctrlEl?.getAttribute("id").orEmpty()
                val sourceGeomId = skinEl.getAttribute("source").removePrefix("#")
                if (ctrlId.isNotEmpty() && sourceGeomId.isNotEmpty()) {
                    ctrlIdToGeomId[ctrlId] = sourceGeomId
                }
                val targetIndices = geomIdToMeshIndices[sourceGeomId]
                    ?: listOf(sIdx.coerceIn(0, (finalMeshes.size - 1).coerceAtLeast(0)))

                val srcNamesMap = HashMap<String, List<String>>()
                val naEls = skinEl.getElementsByTagName("Name_array")
                for (i in 0 until naEls.length) {
                    val na = naEls.item(i) as? Element ?: continue
                    val pSrc = (na.parentNode as? Element)?.getAttribute("id").orEmpty()
                    srcNamesMap[pSrc] = na.textContent.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                }
                val faMap = HashMap<String, FloatArray>()
                val faEls = skinEl.getElementsByTagName("float_array")
                for (i in 0 until faEls.length) {
                    val fa = faEls.item(i) as? Element ?: continue
                    val pSrc = (fa.parentNode as? Element)?.getAttribute("id").orEmpty()
                    faMap[pSrc] = parseFloatList(fa.textContent)
                }

                val jointsEl = skinEl.getElementsByTagName("joints").item(0) as? Element
                var jointKey = ""; var ibmKey = ""
                if (jointsEl != null) {
                    val jIn = jointsEl.getElementsByTagName("input")
                    for (i in 0 until jIn.length) {
                        val el = jIn.item(i) as? Element ?: continue
                        when (el.getAttribute("semantic").uppercase()) {
                            "JOINT" -> jointKey = el.getAttribute("source").removePrefix("#")
                            "INV_BIND_MATRIX" -> ibmKey = el.getAttribute("source").removePrefix("#")
                        }
                    }
                }
                if (sIdx == 0) {
                    srcNamesMap[jointKey]?.takeIf { it.isNotEmpty() }?.let { jointNames = it }
                    ibmFloats = faMap[ibmKey]
                }

                val vwEl = skinEl.getElementsByTagName("vertex_weights").item(0) as? Element
                if (vwEl != null) {
                    var wKey = ""; var jOff = 0; var wOff = 1
                    val vwIn = vwEl.getElementsByTagName("input")
                    for (i in 0 until vwIn.length) {
                        val el = vwIn.item(i) as? Element ?: continue
                        val off = el.getAttribute("offset").toIntOrNull() ?: 0
                        when (el.getAttribute("semantic").uppercase()) {
                            "JOINT" -> jOff = off
                            "WEIGHT" -> { wOff = off; wKey = el.getAttribute("source").removePrefix("#") }
                        }
                    }
                    val stride = maxOf(jOff, wOff) + 1
                    val wArr = faMap[wKey]
                    val vcounts = vwEl.getElementsByTagName("vcount").item(0)?.textContent?.let { parseIntList(it) }
                    val vRaw = vwEl.getElementsByTagName("v").item(0)?.textContent?.let { parseIntList(it) }
                    if (wArr != null && vcounts != null && vRaw != null) {
                        for (targetMeshIdx in targetIndices) {
                            if (targetMeshIdx !in finalMeshes.indices) continue
                            val targetMesh = finalMeshes[targetMeshIdx]
                            val vc = targetMesh.vertexCount
                            val jIdxOut = IntArray(vc * 4)
                            val jWOut = FloatArray(vc * 4)
                            var cur = 0
                            for (v in 0 until minOf(vc, vcounts.size)) {
                                val nInf = vcounts[v]
                                val list = ArrayList<Pair<Int, Float>>(nInf)
                                for (k in 0 until nInf) {
                                    if (cur + stride <= vRaw.size) {
                                        val ji = vRaw[cur + jOff].coerceAtLeast(0)
                                        val wi = vRaw[cur + wOff]
                                        val w = wArr.getOrElse(wi) { 0f }
                                        if (w > 1e-4f) list += ji to w
                                    }
                                    cur += stride
                                }
                                val top = list.sortedByDescending { it.second }.take(4)
                                val sum = top.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
                                top.forEachIndexed { slot, (ji, w) ->
                                    jIdxOut[v * 4 + slot] = ji
                                    jWOut[v * 4 + slot] = w / sum
                                }
                            }
                            finalMeshes[targetMeshIdx] = targetMesh.copy(jointIndices = jIdxOut, jointWeights = jWOut)
                            skinnedMeshIndices += targetMeshIdx
                        }
                    }
                }
            }

            val pJointIdx = jointElements.map { el ->
                val jid = el.getAttribute("id")
                val pid = daeJointParentIds[jid]
                if (pid != null) jointIdToIdx[pid] ?: -1 else -1
            }
            if (jointNames.isNotEmpty()) {
                skins += UniversalSkin(
                    id = "dae_skin_0",
                    name = "ColladaSkin",
                    jointNames = jointNames,
                    parentJointIndices = pJointIdx,
                    jointNodeIds = jointNodes.map { it.id },
                    inverseBindMatrices = ibmFloats
                )
            }
        }

        // 6. Parse Visual Scene Hierarchy (<node type="NODE">) & bind_material links
        val sceneNodes = ArrayList<UniversalNode3D>()
        val linkedMeshIndices = HashSet<Int>()
        for (i in 0 until nodeEls.length) {
            val nEl = nodeEls.item(i) as? Element ?: continue
            if (nEl.getAttribute("type").equals("JOINT", ignoreCase = true)) continue
            val rawId = nEl.getAttribute("id").ifBlank { "dae_node_${sceneNodes.size}" }
            val nName = nEl.getAttribute("name").ifBlank { rawId }
            val pEl = nEl.parentNode as? Element
            val rawParentId = if (pEl != null && pEl.tagName == "node" && !pEl.getAttribute("type").equals("JOINT", ignoreCase = true)) {
                pEl.getAttribute("id").takeIf { it.isNotBlank() }
            } else null

            val attachedMeshes = ArrayList<Int>()
            var nodeHasSkin = false
            val children = nEl.childNodes
            for (c in 0 until children.length) {
                val ch = children.item(c) as? Element ?: continue
                when (ch.tagName) {
                    "instance_geometry" -> {
                        val gid = ch.getAttribute("url").removePrefix("#")
                        val mIndices = geomIdToMeshIndices[gid].orEmpty()
                        val symbolMap = extractInstanceMaterialBindings(ch)
                        mIndices.forEach { mi ->
                            attachedMeshes += mi
                            linkedMeshIndices += mi
                            val sym = rawMeshTriMatRefs.getOrNull(mi).orEmpty()
                            val targetMatId = symbolMap[sym] ?: symbolMap.values.firstOrNull()
                            val matIdx = targetMatId?.let { matIdxById[it] }
                            if (matIdx != null) {
                                finalMeshes[mi] = finalMeshes[mi].copy(materialIndex = matIdx)
                            }
                        }
                    }
                    "instance_controller" -> {
                        nodeHasSkin = true
                        val cid = ch.getAttribute("url").removePrefix("#")
                        val gid = ctrlIdToGeomId[cid]
                        val mIndices = gid?.let { geomIdToMeshIndices[it] }.orEmpty()
                        val symbolMap = extractInstanceMaterialBindings(ch)
                        mIndices.forEach { mi ->
                            attachedMeshes += mi
                            linkedMeshIndices += mi
                            val sym = rawMeshTriMatRefs.getOrNull(mi).orEmpty()
                            val targetMatId = symbolMap[sym] ?: symbolMap.values.firstOrNull()
                            val matIdx = targetMatId?.let { matIdxById[it] }
                            if (matIdx != null) {
                                finalMeshes[mi] = finalMeshes[mi].copy(materialIndex = matIdx)
                            }
                        }
                    }
                }
            }

            val (tr, rotDeg, scl) = parseDaeNodeTransform(nEl)
            daeRawIdToUnifiedNodeId[rawId] = rawId
            sceneNodes += UniversalNode3D(
                id = rawId,
                name = nName,
                parentId = rawParentId,
                meshIndices = attachedMeshes,
                translation = tr,
                rotationEulerDeg = rotDeg,
                scale = scl,
                skinIndex = if (skins.isNotEmpty() && (nodeHasSkin || attachedMeshes.any { it in skinnedMeshIndices })) 0 else null
            )
        }

        // Ensure orphan meshes without <node> bindings still get a node
        finalMeshes.forEachIndexed { idx, m ->
            if (idx !in linkedMeshIndices) {
                sceneNodes += UniversalNode3D(
                    id = "dae_node_$idx",
                    name = m.name,
                    meshIndices = listOf(idx),
                    skinIndex = if (skins.isNotEmpty() && (idx in skinnedMeshIndices || idx == 0)) 0 else null
                )
            }
        }

        // 7. Parse <library_animations>
        val animations = parseDaeAnimations(doc, daeRawIdToUnifiedNodeId)

        val name = finalMeshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName)
        return UniversalScene3D(
            sourceFormat = FileFormatId.DAE,
            name = name,
            meshes = finalMeshes,
            materials = materials,
            textures = textures,
            nodes = sceneNodes + jointNodes,
            skins = skins,
            animations = animations,
            dependencies = deps,
            warnings = warnings.distinct()
        )
    }

    private fun extractInstanceMaterialBindings(instEl: Element): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val instMats = instEl.getElementsByTagName("instance_material")
        for (k in 0 until instMats.length) {
            val im = instMats.item(k) as? Element ?: continue
            val sym = im.getAttribute("symbol")
            val target = im.getAttribute("target").removePrefix("#")
            if (sym.isNotEmpty() && target.isNotEmpty()) map[sym] = target
        }
        return map
    }

    private fun parseDaeNodeTransform(nodeEl: Element): Triple<DoubleArray, FloatArray, DoubleArray> {
        var tx = 0.0; var ty = 0.0; var tz = 0.0
        var rx = 0f; var ry = 0f; var rz = 0f
        var sx = 1.0; var sy = 1.0; var sz = 1.0
        var sawMatrix = false

        val children = nodeEl.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            when (el.tagName) {
                "matrix" -> {
                    val m = parseFloatList(el.textContent)
                    if (m.size >= 16) {
                        sawMatrix = true
                        // COLLADA <matrix> is row-major 4x4
                        tx = m[3].toDouble(); ty = m[7].toDouble(); tz = m[11].toDouble()
                        val col0 = sqrt(m[0] * m[0] + m[4] * m[4] + m[8] * m[8]).coerceAtLeast(1e-6f)
                        val col1 = sqrt(m[1] * m[1] + m[5] * m[5] + m[9] * m[9]).coerceAtLeast(1e-6f)
                        val col2 = sqrt(m[2] * m[2] + m[6] * m[6] + m[10] * m[10]).coerceAtLeast(1e-6f)
                        sx = col0.toDouble(); sy = col1.toDouble(); sz = col2.toDouble()
                        val r00 = m[0] / col0; val r10 = m[4] / col0; val r20 = m[8] / col0
                        val r21 = m[9] / col1; val r22 = m[10] / col2
                        val r01 = m[1] / col1; val r02 = m[2] / col2
                        val syEuler = -r20.coerceIn(-1f, 1f)
                        ry = Math.toDegrees(asin(syEuler.toDouble())).toFloat()
                        if (abs(syEuler) < 0.999f) {
                            rx = Math.toDegrees(atan2(r21.toDouble(), r22.toDouble())).toFloat()
                            rz = Math.toDegrees(atan2(r10.toDouble(), r00.toDouble())).toFloat()
                        } else {
                            rx = Math.toDegrees(atan2(-r01.toDouble(), r02.toDouble())).toFloat()
                            rz = 0f
                        }
                    }
                }
                "translate" -> if (!sawMatrix) {
                    val v = parseFloatList(el.textContent)
                    if (v.size >= 3) { tx = v[0].toDouble(); ty = v[1].toDouble(); tz = v[2].toDouble() }
                }
                "rotate" -> if (!sawMatrix) {
                    val v = parseFloatList(el.textContent)
                    if (v.size >= 4) {
                        val ax = v[0]; val ay = v[1]; val az = v[2]; val ang = v[3]
                        when {
                            abs(ax) > 0.5f && abs(ay) < 0.3f && abs(az) < 0.3f -> rx += ang * if (ax >= 0f) 1f else -1f
                            abs(ay) > 0.5f && abs(ax) < 0.3f && abs(az) < 0.3f -> ry += ang * if (ay >= 0f) 1f else -1f
                            abs(az) > 0.5f && abs(ax) < 0.3f && abs(ay) < 0.3f -> rz += ang * if (az >= 0f) 1f else -1f
                        }
                    }
                }
                "scale" -> if (!sawMatrix) {
                    val v = parseFloatList(el.textContent)
                    if (v.size >= 3) { sx = v[0].toDouble(); sy = v[1].toDouble(); sz = v[2].toDouble() }
                }
            }
        }
        return Triple(doubleArrayOf(tx, ty, tz), floatArrayOf(rx, ry, rz), doubleArrayOf(sx, sy, sz))
    }

    private fun parseDaeAnimations(
        doc: Document,
        nodeIdMap: Map<String, String>
    ): List<UniversalAnimationClip> {
        val libAnim = doc.getElementsByTagName("library_animations").item(0) as? Element ?: return emptyList()
        val animEls = libAnim.getElementsByTagName("animation")
        if (animEls.length == 0) return emptyList()

        // Collect all sources across library_animations
        val sourcesFloat = HashMap<String, FloatArray>()
        val sourcesName = HashMap<String, List<String>>()
        val allSources = libAnim.getElementsByTagName("source")
        for (i in 0 until allSources.length) {
            val sEl = allSources.item(i) as? Element ?: continue
            val sid = sEl.getAttribute("id")
            if (sid.isEmpty()) continue
            val fa = sEl.getElementsByTagName("float_array").item(0)?.textContent
            if (fa != null) sourcesFloat[sid] = parseFloatList(fa)
            val na = sEl.getElementsByTagName("Name_array").item(0)?.textContent
            if (na != null) sourcesName[sid] = na.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        }

        val tracks = ArrayList<UniversalKeyframeTrack>()
        // Buffer scalar rotation channels per target node so X/Y/Z merge cleanly into quat track
        data class ScalarAngleCurve(val times: FloatArray, val degs: FloatArray, val interp: String)
        val rotChannelsByNode = LinkedHashMap<String, MutableMap<Char, ScalarAngleCurve>>()
        var maxDur = 0f

        for (i in 0 until animEls.length) {
            val aEl = animEls.item(i) as? Element ?: continue
            // Only process <animation> blocks that directly hold a <channel>
            var chanEl: Element? = null
            var sampEl: Element? = null
            val kids = aEl.childNodes
            for (k in 0 until kids.length) {
                val child = kids.item(k) as? Element ?: continue
                if (child.tagName == "channel") chanEl = child
                if (child.tagName == "sampler") sampEl = child
            }
            if (chanEl == null || sampEl == null) continue

            val targetRaw = chanEl.getAttribute("target")
            val targetRawNode = targetRaw.substringBefore('/')
            val propPart = targetRaw.substringAfter('/', "").lowercase()
            val mappedNodeId = nodeIdMap[targetRawNode] ?: targetRawNode

            var inKey = ""; var outKey = ""; var interpKey = ""
            val inputs = sampEl.getElementsByTagName("input")
            for (k in 0 until inputs.length) {
                val inp = inputs.item(k) as? Element ?: continue
                val src = inp.getAttribute("source").removePrefix("#")
                when (inp.getAttribute("semantic").uppercase()) {
                    "INPUT" -> inKey = src
                    "OUTPUT" -> outKey = src
                    "INTERPOLATION" -> interpKey = src
                }
            }
            val times = sourcesFloat[inKey] ?: continue
            val values = sourcesFloat[outKey] ?: continue
            if (times.isEmpty() || values.isEmpty()) continue
            maxDur = maxOf(maxDur, times.last())
            val rawInterp = sourcesName[interpKey]?.firstOrNull()?.uppercase() ?: "LINEAR"
            val normInterp = when (rawInterp) {
                "STEP", "STEPPED", "CONSTANT" -> "STEP"
                "BEZIER", "HERMITE", "CARDINAL", "BSPLINE" -> "CUBICSPLINE"
                else -> "LINEAR"
            }

            when {
                propPart.startsWith("translate") || propPart.startsWith("location") -> {
                    if (values.size >= times.size * 3) {
                        tracks += UniversalKeyframeTrack(mappedNodeId, "translation", times, values.copyOf(times.size * 3), 3, normInterp)
                    }
                }
                propPart.startsWith("scale") -> {
                    if (values.size >= times.size * 3) {
                        tracks += UniversalKeyframeTrack(mappedNodeId, "scale", times, values.copyOf(times.size * 3), 3, normInterp)
                    }
                }
                propPart.contains("rotatex") -> {
                    rotChannelsByNode.getOrPut(mappedNodeId) { LinkedHashMap() }['X'] = ScalarAngleCurve(times, values, normInterp)
                }
                propPart.contains("rotatey") -> {
                    rotChannelsByNode.getOrPut(mappedNodeId) { LinkedHashMap() }['Y'] = ScalarAngleCurve(times, values, normInterp)
                }
                propPart.contains("rotatez") -> {
                    rotChannelsByNode.getOrPut(mappedNodeId) { LinkedHashMap() }['Z'] = ScalarAngleCurve(times, values, normInterp)
                }
            }
        }

        // Merge X/Y/Z angle channels into quaternion rotation tracks
        for ((nid, axisMap) in rotChannelsByNode) {
            val allTimes = axisMap.values.flatMap { it.times.toList() }.distinct().sorted().toFloatArray()
            if (allTimes.isEmpty()) continue
            val interp = axisMap.values.first().interp
            fun evalAxis(c: ScalarAngleCurve?, t: Float): Float {
                if (c == null || c.times.isEmpty()) return 0f
                if (t <= c.times.first()) return c.degs.first()
                if (t >= c.times.last()) return c.degs.last()
                for (j in 0 until c.times.lastIndex) {
                    val t0 = c.times[j]; val t1 = c.times[j + 1]
                    if (t <= t1) {
                        if (interp == "STEP" || t1 <= t0 + 1e-6f) return c.degs[j]
                        val alpha = (t - t0) / (t1 - t0)
                        return c.degs[j] + (c.degs[j + 1] - c.degs[j]) * alpha
                    }
                }
                return c.degs.last()
            }
            val qOut = FloatArray(allTimes.size * 4)
            allTimes.forEachIndexed { ti, t ->
                val rx = evalAxis(axisMap['X'], t)
                val ry = evalAxis(axisMap['Y'], t)
                val rz = evalAxis(axisMap['Z'], t)
                val q = InterpolationEngine.eulerDegToQuat(rx, ry, rz)
                qOut[ti * 4] = q.x; qOut[ti * 4 + 1] = q.y; qOut[ti * 4 + 2] = q.z; qOut[ti * 4 + 3] = q.w
            }
            tracks += UniversalKeyframeTrack(nid, "rotation", allTimes, qOut, 4, interp)
        }

        return if (tracks.isEmpty()) emptyList() else listOf(
            UniversalAnimationClip("dae_clip_0", "ColladaAnim", maxDur.coerceAtLeast(0.1f), tracks)
        )
    }

    fun exportDae(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_scene" }
        val sb = StringBuilder(4096)
        val companionFiles = LinkedHashMap<String, ByteArray>()
        val texById = scene.textures.associateBy { it.id }

        sb.appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
        sb.appendLine("""<COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">""")
        sb.appendLine("""  <asset><contributor><authoring_tool>HEAVEN EDITOR STUDIO</authoring_tool></contributor><up_axis>Y_UP</up_axis></asset>""")

        // 1. <library_images>
        val emittedImageIdByTexId = HashMap<String, String>()
        if (options.includeMaterials && options.includeTextures) {
            val usedTexIds = scene.materials.flatMap { listOfNotNull(it.baseColorTextureId, it.emissiveTextureId) }.distinct()
            val imagesXml = StringBuilder()
            usedTexIds.forEachIndexed { idx, tid ->
                val ut = texById[tid] ?: return@forEachIndexed
                val tBytes = ut.encodedBytes ?: return@forEachIndexed
                val cleanTexName = ut.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tex_$idx" }
                val relPath = if (cleanTexName.endsWith(".png", true) || cleanTexName.endsWith(".jpg", true)) {
                    "textures/$cleanTexName"
                } else {
                    "textures/$cleanTexName.png"
                }
                val imgId = "img_$idx"
                emittedImageIdByTexId[tid] = imgId
                companionFiles[relPath] = tBytes
                imagesXml.appendLine("""    <image id="$imgId" name="${escapeXml(ut.name)}"><init_from>${escapeXml(relPath)}</init_from></image>""")
            }
            if (imagesXml.isNotEmpty()) {
                sb.appendLine("""  <library_images>""")
                sb.append(imagesXml)
                sb.appendLine("""  </library_images>""")
            }
        }

        // 2. <library_effects> & <library_materials>
        val matIdByIdx = HashMap<Int, String>()
        if (options.includeMaterials && scene.materials.isNotEmpty()) {
            sb.appendLine("""  <library_effects>""")
            scene.materials.forEachIndexed { idx, mat ->
                val eid = "eff_$idx"
                val imgDiff = mat.baseColorTextureId?.let { emittedImageIdByTexId[it] }
                val imgEmis = mat.emissiveTextureId?.let { emittedImageIdByTexId[it] }
                val r = mat.baseColorRgba.getOrElse(0) { 0.8f }
                val g = mat.baseColorRgba.getOrElse(1) { 0.8f }
                val b = mat.baseColorRgba.getOrElse(2) { 0.8f }
                val er = mat.emissionRgb.getOrElse(0) { 0f }
                val eg = mat.emissionRgb.getOrElse(1) { 0f }
                val eb = mat.emissionRgb.getOrElse(2) { 0f }
                val spec = mat.metallic.coerceIn(0f, 1f)
                val shiny = ((1f - mat.roughness).coerceIn(0f, 1f) * 128f)
                sb.appendLine("""    <effect id="$eid" name="${escapeXml(mat.name)}_effect"><profile_COMMON>""")
                if (imgDiff != null) {
                    sb.appendLine("""      <newparam sid="surf_diff_$idx"><surface type="2D"><init_from>$imgDiff</init_from></surface></newparam>""")
                    sb.appendLine("""      <newparam sid="samp_diff_$idx"><sampler2D><source>surf_diff_$idx</source></sampler2D></newparam>""")
                }
                if (imgEmis != null) {
                    sb.appendLine("""      <newparam sid="surf_emis_$idx"><surface type="2D"><init_from>$imgEmis</init_from></surface></newparam>""")
                    sb.appendLine("""      <newparam sid="samp_emis_$idx"><sampler2D><source>surf_emis_$idx</source></sampler2D></newparam>""")
                }
                sb.appendLine("""      <technique sid="common"><phong>""")
                if (imgEmis != null) {
                    sb.appendLine("""        <emission><texture texture="samp_emis_$idx" texcoord="TEX0"/></emission>""")
                } else {
                    sb.appendLine("""        <emission><color>$er $eg $eb 1</color></emission>""")
                }
                if (imgDiff != null) {
                    sb.appendLine("""        <diffuse><texture texture="samp_diff_$idx" texcoord="TEX0"/></diffuse>""")
                } else {
                    sb.appendLine("""        <diffuse><color>$r $g $b ${mat.opacity}</color></diffuse>""")
                }
                sb.appendLine("""        <specular><color>$spec $spec $spec 1</color></specular>""")
                sb.appendLine("""        <shininess><float>$shiny</float></shininess>""")
                sb.appendLine("""        <transparency><float>${mat.opacity}</float></transparency>""")
                sb.appendLine("""      </phong></technique>""")
                sb.appendLine("""    </profile_COMMON></effect>""")
            }
            sb.appendLine("""  </library_effects>""")

            sb.appendLine("""  <library_materials>""")
            scene.materials.forEachIndexed { idx, mat ->
                val mid = "mat_$idx"
                matIdByIdx[idx] = mid
                sb.appendLine("""    <material id="$mid" name="${escapeXml(mat.name)}"><instance_effect url="#eff_$idx"/></material>""")
            }
            sb.appendLine("""  </library_materials>""")
        }

        // 3. <library_geometries> (with positions, normals, UVs, and material symbol)
        sb.appendLine("""  <library_geometries>""")
        scene.meshes.forEachIndexed { i, mesh ->
            val gid = "geom_$i"
            val s = options.scaleFactor
            val scaledPos = FloatArray(mesh.positions.size) { k -> mesh.positions[k] * s }
            sb.appendLine("""    <geometry id="$gid" name="${escapeXml(mesh.name)}"><mesh>""")
            sb.appendLine("""      <source id="${gid}_pos"><float_array id="${gid}_pos_arr" count="${scaledPos.size}">${scaledPos.joinToString(" ")}</float_array>""")
            sb.appendLine("""        <technique_common><accessor source="#${gid}_pos_arr" count="${mesh.vertexCount}" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>""")
            val hasNormals = mesh.normals?.size == mesh.positions.size
            if (hasNormals) {
                val nArr = mesh.normals!!
                sb.appendLine("""      <source id="${gid}_norm"><float_array id="${gid}_norm_arr" count="${nArr.size}">${nArr.joinToString(" ")}</float_array>""")
                sb.appendLine("""        <technique_common><accessor source="#${gid}_norm_arr" count="${mesh.vertexCount}" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>""")
            }
            val uvSets = ArrayList<Pair<Int, FloatArray>>()
            mesh.uvs?.takeIf { it.size == mesh.vertexCount * 2 }?.let { uvSets += 0 to it }
            mesh.extraUvChannels.take(3).forEachIndexed { ei, ch ->
                if (ch.uvs.size == mesh.vertexCount * 2) uvSets += (ei + 1) to ch.uvs
            }
            for ((setIdx, arr) in uvSets) {
                sb.appendLine("""      <source id="${gid}_uv_$setIdx"><float_array id="${gid}_uv_${setIdx}_arr" count="${arr.size}">${arr.joinToString(" ")}</float_array>""")
                sb.appendLine("""        <technique_common><accessor source="#${gid}_uv_${setIdx}_arr" count="${mesh.vertexCount}" stride="2"><param name="S" type="float"/><param name="T" type="float"/></accessor></technique_common></source>""")
            }
            sb.appendLine("""      <vertices id="${gid}_verts"><input semantic="POSITION" source="#${gid}_pos"/></vertices>""")
            val normInputXml = if (hasNormals) """<input semantic="NORMAL" source="#${gid}_norm" offset="0"/>""" else ""
            val uvInputsXml = uvSets.joinToString("") { (setIdx, _) ->
                """<input semantic="TEXCOORD" source="#${gid}_uv_$setIdx" offset="0" set="$setIdx"/>"""
            }
            val matSymAttr = if (options.includeMaterials && mesh.materialIndex in matIdByIdx) {
                """ material="mat_sym_${mesh.materialIndex}""""
            } else ""
            sb.appendLine("""      <triangles count="${mesh.triangleCount}"$matSymAttr><input semantic="VERTEX" source="#${gid}_verts" offset="0"/>$normInputXml$uvInputsXml<p>${mesh.indices.joinToString(" ")}</p></triangles>""")
            sb.appendLine("""    </mesh></geometry>""")
        }
        sb.appendLine("""  </library_geometries>""")

        // 4. <library_controllers> (only when includeRigging is true)
        val primarySkin = if (options.includeRigging) scene.skins.firstOrNull() else null
        val hasSkin = primarySkin != null && primarySkin.jointNames.isNotEmpty() && scene.meshes.isNotEmpty()
        val skinnedMeshSet = HashSet<Int>()
        if (hasSkin && primarySkin != null) {
            val jc = primarySkin.jointNames.size
            val jNames = primarySkin.jointNames.joinToString(" ") { escapeXml(it.replace(' ', '_')) }
            val ibmFloats = primarySkin.inverseBindMatrices?.takeIf { it.size == jc * 16 } ?: FloatArray(jc * 16).apply {
                for (j in 0 until jc) {
                    val b = j * 16
                    this[b] = 1f; this[b + 5] = 1f; this[b + 10] = 1f; this[b + 15] = 1f
                }
            }
            sb.appendLine("""  <library_controllers>""")
            scene.meshes.forEachIndexed { mIdx, mesh ->
                val jiArr = mesh.jointIndices
                val jwArr = mesh.jointWeights
                if (mIdx > 0 && (jiArr == null || jwArr == null)) return@forEachIndexed
                skinnedMeshSet += mIdx
                val weightsList = ArrayList<Float>()
                val vcounts = IntArray(mesh.vertexCount)
                val pairs = ArrayList<Int>()
                for (v in 0 until mesh.vertexCount) {
                    var cnt = 0
                    if (jiArr != null && jwArr != null) {
                        for (slot in 0 until 4) {
                            val ji = jiArr[v * 4 + slot]
                            val w = jwArr[v * 4 + slot]
                            if (w > 1e-4f && ji in 0 until jc) {
                                val wIdx = weightsList.size
                                weightsList += w
                                pairs += ji
                                pairs += wIdx
                                cnt++
                            }
                        }
                    }
                    vcounts[v] = cnt
                }
                if (weightsList.isEmpty()) weightsList += 1.0f
                val ctrlPrefix = "skin_${mIdx}"
                sb.appendLine("""    <controller id="skin_ctrl_$mIdx" name="${escapeXml("${primarySkin.name}_$mIdx")}">""")
                sb.appendLine("""      <skin source="#geom_$mIdx">""")
                sb.appendLine("""        <bind_shape_matrix>1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1</bind_shape_matrix>""")
                sb.appendLine("""        <source id="${ctrlPrefix}_joints"><Name_array id="${ctrlPrefix}_joints_arr" count="$jc">$jNames</Name_array><technique_common><accessor source="#${ctrlPrefix}_joints_arr" count="$jc" stride="1"><param name="JOINT" type="name"/></accessor></technique_common></source>""")
                sb.appendLine("""        <source id="${ctrlPrefix}_ibm"><float_array id="${ctrlPrefix}_ibm_arr" count="${ibmFloats.size}">${ibmFloats.joinToString(" ")}</float_array><technique_common><accessor source="#${ctrlPrefix}_ibm_arr" count="$jc" stride="16"><param name="TRANSFORM" type="float4x4"/></accessor></technique_common></source>""")
                sb.appendLine("""        <source id="${ctrlPrefix}_weights"><float_array id="${ctrlPrefix}_weights_arr" count="${weightsList.size}">${weightsList.joinToString(" ")}</float_array><technique_common><accessor source="#${ctrlPrefix}_weights_arr" count="${weightsList.size}" stride="1"><param name="WEIGHT" type="float"/></accessor></technique_common></source>""")
                sb.appendLine("""        <joints><input semantic="JOINT" source="#${ctrlPrefix}_joints"/><input semantic="INV_BIND_MATRIX" source="#${ctrlPrefix}_ibm"/></joints>""")
                sb.appendLine("""        <vertex_weights count="${mesh.vertexCount}"><input semantic="JOINT" source="#${ctrlPrefix}_joints" offset="0"/><input semantic="WEIGHT" source="#${ctrlPrefix}_weights" offset="1"/><vcount>${vcounts.joinToString(" ")}</vcount><v>${pairs.joinToString(" ")}</v></vertex_weights>""")
                sb.appendLine("""      </skin>""")
                sb.appendLine("""    </controller>""")
            }
            sb.appendLine("""  </library_controllers>""")
        }

        // 5. <library_visual_scenes> preserving scene node hierarchy, TRS transforms, and bind_material
        val nodeIdToDaeId = HashMap<String, String>()
        sb.appendLine("""  <library_visual_scenes><visual_scene id="Scene" name="Scene">""")
        val firstRootJointId = if (hasSkin && primarySkin != null) {
            val nodeById = scene.nodes.associateBy { it.id }
            val childrenByParent = HashMap<Int, MutableList<Int>>()
            val roots = ArrayList<Int>()
            primarySkin.jointNames.indices.forEach { ji ->
                val p = primarySkin.parentJointIndices.getOrNull(ji) ?: -1
                if (p >= 0 && p != ji) childrenByParent.getOrPut(p) { ArrayList() }.add(ji) else roots += ji
                primarySkin.jointNodeIds.getOrNull(ji)?.let { jnId -> nodeIdToDaeId[jnId] = "joint_$ji" }
            }
            fun emitJointNode(ji: Int, indent: String) {
                val jName = escapeXml(primarySkin.jointNames[ji].replace(' ', '_'))
                val node = primarySkin.jointNodeIds.getOrNull(ji)?.let { nodeById[it] }
                val tx = (node?.translation?.getOrNull(0) ?: 0.0) * options.scaleFactor
                val ty = (node?.translation?.getOrNull(1) ?: 0.0) * options.scaleFactor
                val tz = (node?.translation?.getOrNull(2) ?: 0.0) * options.scaleFactor
                sb.appendLine("""$indent<node id="joint_$ji" name="$jName" sid="$jName" type="JOINT">""")
                sb.appendLine("""$indent  <translate sid="translate">$tx $ty $tz</translate>""")
                childrenByParent[ji]?.forEach { childIdx -> emitJointNode(childIdx, "$indent  ") }
                sb.appendLine("""$indent</node>""")
            }
            roots.forEach { emitJointNode(it, "    ") }
            roots.firstOrNull()?.let { "joint_$it" } ?: "joint_0"
        } else null

        fun bindMaterialXml(meshIdx: Int, indent: String): String {
            val matIdx = scene.meshes.getOrNull(meshIdx)?.materialIndex ?: return ""
            val mid = matIdByIdx[matIdx] ?: return ""
            if (!options.includeMaterials) return ""
            return """
$indent<bind_material><technique_common><instance_material symbol="mat_sym_$matIdx" target="#$mid"><bind_vertex_input semantic="TEX0" input_semantic="TEXCOORD" input_set="0"/></instance_material></technique_common></bind_material>"""
        }

        val nonJointNodes = scene.nodes.filter { it.extraAttributes["isJoint"] != "true" }
        val nonJointIds = nonJointNodes.map { it.id }.toSet()
        nonJointNodes.forEachIndexed { idx, n ->
            val safeId = n.id.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "node_$idx" }
            nodeIdToDaeId[n.id] = safeId
        }
        val childrenByNodeId = nonJointNodes.groupBy { it.parentId?.takeIf { pid -> pid in nonJointIds } }
        val emittedMeshIndices = HashSet<Int>()

        fun emitSceneNode(n: UniversalNode3D, indent: String) {
            val daeId = nodeIdToDaeId[n.id] ?: n.id
            sb.appendLine("""$indent<node id="$daeId" name="${escapeXml(n.name)}" type="NODE">""")
            val tx = n.translation.getOrElse(0) { 0.0 } * options.scaleFactor
            val ty = n.translation.getOrElse(1) { 0.0 } * options.scaleFactor
            val tz = n.translation.getOrElse(2) { 0.0 } * options.scaleFactor
            val rx = n.rotationEulerDeg.getOrElse(0) { 0f }
            val ry = n.rotationEulerDeg.getOrElse(1) { 0f }
            val rz = n.rotationEulerDeg.getOrElse(2) { 0f }
            val sx = n.scale.getOrElse(0) { 1.0 }
            val sy = n.scale.getOrElse(1) { 1.0 }
            val sz = n.scale.getOrElse(2) { 1.0 }
            sb.appendLine("""$indent  <translate sid="translate">$tx $ty $tz</translate>""")
            sb.appendLine("""$indent  <rotate sid="rotateZ">0 0 1 $rz</rotate>""")
            sb.appendLine("""$indent  <rotate sid="rotateY">0 1 0 $ry</rotate>""")
            sb.appendLine("""$indent  <rotate sid="rotateX">1 0 0 $rx</rotate>""")
            sb.appendLine("""$indent  <scale sid="scale">$sx $sy $sz</scale>""")
            n.meshIndices.forEach { mi ->
                if (mi !in scene.meshes.indices) return@forEach
                emittedMeshIndices += mi
                val bm = bindMaterialXml(mi, "$indent    ")
                if (mi in skinnedMeshSet && firstRootJointId != null) {
                    sb.appendLine("""$indent  <instance_controller url="#skin_ctrl_$mi"><skeleton>#$firstRootJointId</skeleton>$bm</instance_controller>""")
                } else {
                    sb.appendLine("""$indent  <instance_geometry url="#geom_$mi">$bm</instance_geometry>""")
                }
            }
            childrenByNodeId[n.id]?.forEach { child -> emitSceneNode(child, "$indent  ") }
            sb.appendLine("""$indent</node>""")
        }

        childrenByNodeId[null]?.forEach { root -> emitSceneNode(root, "    ") }
        scene.meshes.forEachIndexed { i, m ->
            if (i !in emittedMeshIndices) {
                val bm = bindMaterialXml(i, "      ")
                if (i in skinnedMeshSet && firstRootJointId != null) {
                    sb.appendLine("""    <node id="node_$i" name="${escapeXml(m.name)}" type="NODE"><instance_controller url="#skin_ctrl_$i"><skeleton>#$firstRootJointId</skeleton>$bm</instance_controller></node>""")
                } else {
                    sb.appendLine("""    <node id="node_$i" name="${escapeXml(m.name)}" type="NODE"><instance_geometry url="#geom_$i">$bm</instance_geometry></node>""")
                }
            }
        }
        sb.appendLine("""  </visual_scene></library_visual_scenes>""")

        // 6. <library_animations> when animated
        if (options.includeAnimation && scene.animations.isNotEmpty()) {
            val animSb = StringBuilder()
            var animCounter = 0
            scene.animations.forEach { clip ->
                clip.tracks.forEach { trk ->
                    val targetDaeId = nodeIdToDaeId[trk.targetNodeId] ?: return@forEach
                    if (trk.timesSec.isEmpty()) return@forEach
                    val interpToken = when (trk.interpolation.uppercase()) {
                        "STEP", "STEPPED", "CONSTANT" -> "STEP"
                        "CUBIC", "CUBICSPLINE", "BEZIER" -> "BEZIER"
                        else -> "LINEAR"
                    }
                    val timesStr = trk.timesSec.joinToString(" ")
                    val interpList = trk.timesSec.indices.joinToString(" ") { interpToken }
                    when (trk.property.lowercase()) {
                        "translation", "scale" -> {
                            val isTrans = trk.property.equals("translation", true)
                            val aid = "anim_${animCounter++}"
                            val arrCount = trk.timesSec.size * 3
                            val valsStr = (0 until trk.timesSec.size).flatMap { k ->
                                val scaleMul = if (isTrans) options.scaleFactor else 1f
                                listOf(
                                    trk.values.getOrElse(k * trk.componentsPerSample) { 0f } * scaleMul,
                                    trk.values.getOrElse(k * trk.componentsPerSample + 1) { 0f } * scaleMul,
                                    trk.values.getOrElse(k * trk.componentsPerSample + 2) { 0f } * scaleMul
                                )
                            }.joinToString(" ")
                            val targetProp = if (isTrans) "translate" else "scale"
                            animSb.appendLine("""    <animation id="$aid">""")
                            animSb.appendLine("""      <source id="${aid}_in"><float_array id="${aid}_in_arr" count="${trk.timesSec.size}">$timesStr</float_array><technique_common><accessor source="#${aid}_in_arr" count="${trk.timesSec.size}" stride="1"><param name="TIME" type="float"/></accessor></technique_common></source>""")
                            animSb.appendLine("""      <source id="${aid}_out"><float_array id="${aid}_out_arr" count="$arrCount">$valsStr</float_array><technique_common><accessor source="#${aid}_out_arr" count="${trk.timesSec.size}" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>""")
                            animSb.appendLine("""      <source id="${aid}_interp"><Name_array id="${aid}_interp_arr" count="${trk.timesSec.size}">$interpList</Name_array><technique_common><accessor source="#${aid}_interp_arr" count="${trk.timesSec.size}" stride="1"><param name="INTERPOLATION" type="name"/></accessor></technique_common></source>""")
                            animSb.appendLine("""      <sampler id="${aid}_samp"><input semantic="INPUT" source="#${aid}_in"/><input semantic="OUTPUT" source="#${aid}_out"/><input semantic="INTERPOLATION" source="#${aid}_interp"/></sampler>""")
                            animSb.appendLine("""      <channel source="#${aid}_samp" target="$targetDaeId/$targetProp"/>""")
                            animSb.appendLine("""    </animation>""")
                        }
                        "rotation", "rotation_euler" -> {
                            val axisTargets = arrayOf("rotateX.ANGLE", "rotateY.ANGLE", "rotateZ.ANGLE")
                            val axisVals = Array(3) { FloatArray(trk.timesSec.size) }
                            for (ki in trk.timesSec.indices) {
                                val (rx, ry, rz) = if (trk.property == "rotation" && trk.componentsPerSample >= 4) {
                                    InterpolationEngine.quatToEulerDeg(
                                        Quat4(
                                            trk.values.getOrElse(ki * 4) { 0f },
                                            trk.values.getOrElse(ki * 4 + 1) { 0f },
                                            trk.values.getOrElse(ki * 4 + 2) { 0f },
                                            trk.values.getOrElse(ki * 4 + 3) { 1f }
                                        )
                                    )
                                } else {
                                    Triple(
                                        trk.values.getOrElse(ki * trk.componentsPerSample) { 0f },
                                        trk.values.getOrElse(ki * trk.componentsPerSample + 1) { 0f },
                                        trk.values.getOrElse(ki * trk.componentsPerSample + 2) { 0f }
                                    )
                                }
                                axisVals[0][ki] = rx; axisVals[1][ki] = ry; axisVals[2][ki] = rz
                            }
                            for (axis in 0..2) {
                                val aid = "anim_${animCounter++}"
                                val outStr = axisVals[axis].joinToString(" ")
                                animSb.appendLine("""    <animation id="$aid">""")
                                animSb.appendLine("""      <source id="${aid}_in"><float_array id="${aid}_in_arr" count="${trk.timesSec.size}">$timesStr</float_array><technique_common><accessor source="#${aid}_in_arr" count="${trk.timesSec.size}" stride="1"><param name="TIME" type="float"/></accessor></technique_common></source>""")
                                animSb.appendLine("""      <source id="${aid}_out"><float_array id="${aid}_out_arr" count="${trk.timesSec.size}">$outStr</float_array><technique_common><accessor source="#${aid}_out_arr" count="${trk.timesSec.size}" stride="1"><param name="ANGLE" type="float"/></accessor></technique_common></source>""")
                                animSb.appendLine("""      <source id="${aid}_interp"><Name_array id="${aid}_interp_arr" count="${trk.timesSec.size}">$interpList</Name_array><technique_common><accessor source="#${aid}_interp_arr" count="${trk.timesSec.size}" stride="1"><param name="INTERPOLATION" type="name"/></accessor></technique_common></source>""")
                                animSb.appendLine("""      <sampler id="${aid}_samp"><input semantic="INPUT" source="#${aid}_in"/><input semantic="OUTPUT" source="#${aid}_out"/><input semantic="INTERPOLATION" source="#${aid}_interp"/></sampler>""")
                                animSb.appendLine("""      <channel source="#${aid}_samp" target="$targetDaeId/${axisTargets[axis]}"/>""")
                                animSb.appendLine("""    </animation>""")
                            }
                        }
                    }
                }
            }
            if (animSb.isNotEmpty()) {
                sb.appendLine("""  <library_animations>""")
                sb.append(animSb)
                sb.appendLine("""  </library_animations>""")
            }
        }

        sb.appendLine("""  <scene><instance_visual_scene url="#Scene"/></scene>""")
        sb.appendLine("""</COLLADA>""")
        return UniversalExportOutput(
            format = FileFormatId.DAE,
            primaryFileName = "$cleanBase.dae",
            primaryBytes = sb.toString().toByteArray(Charsets.UTF_8),
            companionFiles = companionFiles
        )
    }

    private fun lookupSibling(siblings: Map<String, ByteArray>, rawPath: String): ByteArray? {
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

    private fun guessMime(name: String): String = when {
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".webp", true) -> "image/webp"
        else -> "image/png"
    }

    // ==================== X3D ====================

    fun importX3d(bytes: ByteArray, fileName: String): UniversalScene3D {
        val doc = parseXmlSecure(bytes)
        val ifsList = doc.getElementsByTagName("IndexedFaceSet")
        val meshes = ArrayList<UniversalMesh>()
        for (i in 0 until ifsList.length) {
            val ifs = ifsList.item(i) as? Element ?: continue
            val coordIndex = parseIntList(ifs.getAttribute("coordIndex"))
            val coordEl = ifs.getElementsByTagName("Coordinate").item(0) as? Element ?: continue
            val pts = parseFloatList(coordEl.getAttribute("point"))
            if (pts.size < 9) continue
            val tris = triangulateIndexedMinusOne(coordIndex)
            if (tris.size < 3) continue
            val nrmEl = ifs.getElementsByTagName("Normal").item(0) as? Element
            val norms = nrmEl?.getAttribute("vector")?.let { parseFloatList(it) }?.takeIf { it.size == pts.size }
            val tcEl = ifs.getElementsByTagName("TextureCoordinate").item(0) as? Element
            val uvs = tcEl?.getAttribute("point")?.let { parseFloatList(it) }?.takeIf { it.size == (pts.size / 3) * 2 }
            meshes += UniversalMesh("x3d_$i", "X3DShape_$i", pts, norms, uvs, null, tris)
        }
        val name = fileName.substringBeforeLast('.', fileName)
        return UniversalScene3D(FileFormatId.X3D, name, meshes)
    }

    fun exportX3d(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_x3d" }
        val sb = StringBuilder(2048)
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<X3D profile="Interchange" version="3.3"><Scene>""")
        scene.meshes.forEach { m ->
            val s = options.scaleFactor
            val pts = FloatArray(m.positions.size) { k -> m.positions[k] * s }
            val cIdx = StringBuilder()
            var t = 0
            while (t + 2 < m.indices.size) {
                cIdx.append("${m.indices[t]} ${m.indices[t + 1]} ${m.indices[t + 2]} -1 ")
                t += 3
            }
            sb.appendLine("""  <Shape><IndexedFaceSet coordIndex="${cIdx.toString().trim()}"><Coordinate point="${pts.joinToString(" ")}"/></IndexedFaceSet></Shape>""")
        }
        sb.appendLine("""</Scene></X3D>""")
        return UniversalExportOutput(FileFormatId.X3D, "$cleanBase.x3d", sb.toString().toByteArray(Charsets.UTF_8))
    }

    // ==================== AMF ====================

    fun importAmf(bytes: ByteArray, fileName: String): UniversalScene3D {
        val xmlBytes = if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            extractFirstZipEntryBytes(bytes) ?: throw IllegalArgumentException("Compressed AMF archive is empty.")
        } else bytes
        val doc = parseXmlSecure(xmlBytes)
        val meshes = ArrayList<UniversalMesh>()
        val objEls = doc.getElementsByTagName("object")
        for (oi in 0 until objEls.length) {
            val objEl = objEls.item(oi) as? Element ?: continue
            val meshEl = objEl.getElementsByTagName("mesh").item(0) as? Element ?: continue
            val vertsList = ArrayList<Float>()
            val vertEls = meshEl.getElementsByTagName("vertex")
            for (vi in 0 until vertEls.length) {
                val vEl = vertEls.item(vi) as? Element ?: continue
                val coords = vEl.getElementsByTagName("coordinates").item(0) as? Element ?: continue
                val x = coords.getElementsByTagName("x").item(0)?.textContent?.trim()?.toFloatOrNull() ?: 0f
                val y = coords.getElementsByTagName("y").item(0)?.textContent?.trim()?.toFloatOrNull() ?: 0f
                val z = coords.getElementsByTagName("z").item(0)?.textContent?.trim()?.toFloatOrNull() ?: 0f
                vertsList.add(x); vertsList.add(y); vertsList.add(z)
            }
            val trisList = ArrayList<Int>()
            val triEls = meshEl.getElementsByTagName("triangle")
            for (ti in 0 until triEls.length) {
                val tEl = triEls.item(ti) as? Element ?: continue
                val v1 = tEl.getElementsByTagName("v1").item(0)?.textContent?.trim()?.toIntOrNull() ?: continue
                val v2 = tEl.getElementsByTagName("v2").item(0)?.textContent?.trim()?.toIntOrNull() ?: continue
                val v3 = tEl.getElementsByTagName("v3").item(0)?.textContent?.trim()?.toIntOrNull() ?: continue
                trisList.add(v1); trisList.add(v2); trisList.add(v3)
            }
            if (vertsList.isNotEmpty() && trisList.size >= 3) {
                meshes += UniversalMesh("amf_$oi", "AmfObject_$oi", vertsList.toFloatArray(), indices = trisList.toIntArray(), doubleSided = true)
            }
        }
        return UniversalScene3D(FileFormatId.AMF, fileName.substringBeforeLast('.', fileName), meshes)
    }

    fun exportAmf(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_amf" }
        val sb = StringBuilder(2048)
        sb.appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
        sb.appendLine("""<amf unit="millimeter" version="1.1">""")
        scene.meshes.forEachIndexed { idx, m ->
            val s = options.scaleFactor
            sb.appendLine("""  <object id="$idx"><mesh><vertices>""")
            for (i in 0 until m.vertexCount) {
                sb.appendLine(String.format(Locale.US, "    <vertex><coordinates><x>%.5f</x><y>%.5f</y><z>%.5f</z></coordinates></vertex>", m.positions[i * 3] * s, m.positions[i * 3 + 1] * s, m.positions[i * 3 + 2] * s))
            }
            sb.appendLine("""  </vertices><volume>""")
            var t = 0
            while (t + 2 < m.indices.size) {
                sb.appendLine("    <triangle><v1>${m.indices[t]}</v1><v2>${m.indices[t + 1]}</v2><v3>${m.indices[t + 2]}</v3></triangle>")
                t += 3
            }
            sb.appendLine("""  </volume></mesh></object>""")
        }
        sb.appendLine("""</amf>""")
        return UniversalExportOutput(FileFormatId.AMF, "$cleanBase.amf", sb.toString().toByteArray(Charsets.UTF_8))
    }

    // ==================== 3MF (OPC ZIP PACKAGE) ====================

    fun import3mf(bytes: ByteArray, fileName: String): UniversalScene3D {
        var modelXml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!FileValidationEngine.isSafeArchiveEntryPath(entry.name)) {
                    throw SecurityException("Blocked unsafe 3MF entry '${entry.name}'.")
                }
                if (entry.name.lowercase().endsWith(".model")) {
                    modelXml = zis.readBytes()
                    break
                }
            }
        }
        val xmlBytes = modelXml ?: throw IllegalArgumentException("3MF container has no .model payload.")
        val doc = parseXmlSecure(xmlBytes)
        val meshes = ArrayList<UniversalMesh>()
        val objEls = doc.getElementsByTagName("object")
        for (oi in 0 until objEls.length) {
            val objEl = objEls.item(oi) as? Element ?: continue
            val meshEl = objEl.getElementsByTagName("mesh").item(0) as? Element ?: continue
            val verts = ArrayList<Float>()
            val vEls = meshEl.getElementsByTagName("vertex")
            for (vi in 0 until vEls.length) {
                val v = vEls.item(vi) as? Element ?: continue
                verts.add(v.getAttribute("x").toFloatOrNull() ?: 0f)
                verts.add(v.getAttribute("y").toFloatOrNull() ?: 0f)
                verts.add(v.getAttribute("z").toFloatOrNull() ?: 0f)
            }
            val tris = ArrayList<Int>()
            val tEls = meshEl.getElementsByTagName("triangle")
            for (ti in 0 until tEls.length) {
                val t = tEls.item(ti) as? Element ?: continue
                val v1 = t.getAttribute("v1").toIntOrNull() ?: continue
                val v2 = t.getAttribute("v2").toIntOrNull() ?: continue
                val v3 = t.getAttribute("v3").toIntOrNull() ?: continue
                tris.add(v1); tris.add(v2); tris.add(v3)
            }
            if (verts.isNotEmpty() && tris.size >= 3) {
                val name = objEl.getAttribute("name").ifBlank { "Part_${oi + 1}" }
                meshes += UniversalMesh("3mf_$oi", name, verts.toFloatArray(), indices = tris.toIntArray(), doubleSided = true)
            }
        }
        return UniversalScene3D(FileFormatId.FMT_3MF, fileName.substringBeforeLast('.', fileName), meshes)
    }

    fun export3mf(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_3mf" }
        val modelSb = StringBuilder(2048)
        modelSb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        modelSb.appendLine("""<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">""")
        modelSb.appendLine("""  <resources>""")
        scene.meshes.forEachIndexed { idx, m ->
            val oid = idx + 1
            val s = options.scaleFactor
            modelSb.appendLine("""    <object id="$oid" name="${escapeXml(m.name)}" type="model"><mesh><vertices>""")
            for (i in 0 until m.vertexCount) {
                modelSb.appendLine(String.format(Locale.US, """      <vertex x="%.5f" y="%.5f" z="%.5f" />""", m.positions[i * 3] * s, m.positions[i * 3 + 1] * s, m.positions[i * 3 + 2] * s))
            }
            modelSb.appendLine("""    </vertices><triangles>""")
            var t = 0
            while (t + 2 < m.indices.size) {
                modelSb.appendLine("""      <triangle v1="${m.indices[t]}" v2="${m.indices[t + 1]}" v3="${m.indices[t + 2]}" />""")
                t += 3
            }
            modelSb.appendLine("""    </triangles></mesh></object>""")
        }
        modelSb.appendLine("""  </resources><build>""")
        scene.meshes.indices.forEach { idx -> modelSb.appendLine("""    <item objectid="${idx + 1}" />""") }
        modelSb.appendLine("""  </build></model>""")

        val contentTypes = """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>"""

        val baos = ByteArrayOutputStream(4096)
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml")); zos.write(contentTypes.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            zos.putNextEntry(ZipEntry("_rels/.rels")); zos.write(rels.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            zos.putNextEntry(ZipEntry("3D/3dmodel.model")); zos.write(modelSb.toString().toByteArray(Charsets.UTF_8)); zos.closeEntry()
        }
        return UniversalExportOutput(FileFormatId.FMT_3MF, "$cleanBase.3mf", baos.toByteArray())
    }

    // ==================== XML HELPERS ====================

    private fun parseXmlSecure(bytes: ByteArray): Document {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return dbf.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun parseFloatList(s: String): FloatArray {
        val parts = s.trim().split(Regex("[\\s,]+"))
        val out = ArrayList<Float>(parts.size)
        for (p in parts) p.toFloatOrNull()?.let { out.add(it) }
        return out.toFloatArray()
    }

    private fun parseIntList(s: String): IntArray {
        val parts = s.trim().split(Regex("[\\s,]+"))
        val out = ArrayList<Int>(parts.size)
        for (p in parts) p.toIntOrNull()?.let { out.add(it) }
        return out.toIntArray()
    }

    private fun triangulateIndexedMinusOne(indices: IntArray): IntArray {
        val tris = ArrayList<Int>()
        val poly = ArrayList<Int>(8)
        for (v in indices) {
            if (v < 0) {
                if (poly.size >= 3) {
                    for (k in 1 until poly.size - 1) {
                        tris.add(poly[0]); tris.add(poly[k]); tris.add(poly[k + 1])
                    }
                }
                poly.clear()
            } else {
                poly.add(v)
            }
        }
        if (poly.size >= 3) {
            for (k in 1 until poly.size - 1) {
                tris.add(poly[0]); tris.add(poly[k]); tris.add(poly[k + 1])
            }
        }
        return tris.toIntArray()
    }

    private fun extractFirstZipEntryBytes(bytes: ByteArray): ByteArray? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory && FileValidationEngine.isSafeArchiveEntryPath(e.name)) {
                    return zis.readBytes()
                }
            }
        }
        return null
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
