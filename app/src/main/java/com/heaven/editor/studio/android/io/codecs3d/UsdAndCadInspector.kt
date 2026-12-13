package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import com.heaven.editor.studio.android.io.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Handles USD / USDA / USDC / USDZ plus structural inspection & proxy geometry extraction
 * for proprietary/B-Rep CAD containers (STEP, IGES, BLEND).
 */
object UsdAndCadInspector {

    // ==================== USDA AST ====================

    private data class UsdaPrim(
        val spec: String,
        val type: String,
        val name: String,
        val path: String,
        val metadataText: String,
        val directBodyText: String,
        val children: List<UsdaPrim>
    )

    private data class ParsedMaterialShaders(
        val material: UniversalMaterial,
        val referencedDeps: List<DependencyRef>,
        val missingWarnings: List<String>
    )

    // ==================== USDA / USD ====================

    fun importUsda(
        bytes: ByteArray,
        fileName: String,
        siblingFiles: Map<String, ByteArray> = emptyMap()
    ): UniversalScene3D {
        val text = String(bytes, Charsets.UTF_8)
        if (text.startsWith("PXR-USDC")) return inspectUsdc(bytes, fileName)

        val (stageMeta, rootPrims) = parseUsdaDocument(text)
        val fps = extractScalarFloat(stageMeta, "timeCodesPerSecond")?.takeIf { it > 0f } ?: 24f

        val warnings = ArrayList<String>()
        val deps = ArrayList<DependencyRef>()
        val textures = ArrayList<UniversalTexture>()
        val texIdByKey = HashMap<String, String>()

        fun registerTexture(rawFileRef: String): String? {
            val cleaned = rawFileRef.trim().trim('@')
            if (cleaned.isEmpty()) return null
            val existing = texIdByKey[cleaned]
            if (existing != null) return existing
            val base = cleaned.replace('\\', '/').substringAfterLast('/')
            val hit = lookupSibling(siblingFiles, cleaned)
            deps += DependencyRef(cleaned, "USD Texture", hit != null, base.takeIf { hit != null })
            return if (hit != null) {
                val tid = "usda_tex_${textures.size}"
                textures += UniversalTexture(tid, base, guessMime(base), encodedBytes = hit)
                texIdByKey[cleaned] = tid
                texIdByKey[base.lowercase(Locale.ROOT)] = tid
                tid
            } else {
                warnings += "Missing USD texture '$cleaned'."
                null
            }
        }

        // 1. Parse all Material prims & UsdPreviewSurface / UsdUVTexture shaders
        val allPrims = flattenPrims(rootPrims)
        val materials = ArrayList<UniversalMaterial>()
        val matIndexByPath = HashMap<String, Int>()
        val matIndexByName = HashMap<String, Int>()

        allPrims.filter { it.type == "Material" }.forEachIndexed { idx, matPrim ->
            val texShaders = HashMap<String, Pair<String?, FloatArray?>>() // shaderPath -> (texId, scale4)
            matPrim.children.filter { it.type == "Shader" }.forEach { sh ->
                val infoId = extractScalarString(sh.directBodyText, "info:id")
                val fileRef = extractAssetRef(sh.directBodyText, "inputs:file")
                if (infoId == "UsdUVTexture" || fileRef != null) {
                    val tid = fileRef?.let { registerTexture(it) }
                    val scaleArr = extractTuple4(sh.directBodyText, "inputs:scale")
                    val pair = tid to scaleArr
                    texShaders[sh.path] = pair
                    texShaders[sh.name] = pair
                }
            }

            val surfaceShader = matPrim.children.firstOrNull {
                it.type == "Shader" && extractScalarString(it.directBodyText, "info:id") == "UsdPreviewSurface"
            } ?: matPrim.children.firstOrNull {
                it.type == "Shader" && (it.name.contains("Surface", true) || it.name.contains("PBR", true))
            }

            var diffuseRgba = floatArrayOf(0.78f, 0.80f, 0.84f, 1f)
            var metallic = 0.05f
            var roughness = 0.5f
            var emissive = floatArrayOf(0f, 0f, 0f)
            var clearcoat = 0f
            var ior = 1.5f
            var diffTexId: String? = null
            var mrTexId: String? = null
            var normTexId: String? = null
            var emisTexId: String? = null

            if (surfaceShader != null) {
                val b = surfaceShader.directBodyText
                val diffConn = extractConnectionShaderPath(b, "inputs:diffuseColor")
                if (diffConn != null) {
                    val info = texShaders[diffConn] ?: texShaders[diffConn.substringAfterLast('/')]
                    diffTexId = info?.first
                    info?.second?.let { sc ->
                        diffuseRgba = floatArrayOf(sc[0], sc[1], sc[2], sc[3])
                    }
                }
                extractTuple3(b, "inputs:diffuseColor")?.let { dc ->
                    val op = extractScalarFloat(b, "inputs:opacity") ?: 1f
                    diffuseRgba = floatArrayOf(dc[0], dc[1], dc[2], op.coerceIn(0f, 1f))
                } ?: run {
                    extractScalarFloat(b, "inputs:opacity")?.let { op ->
                        diffuseRgba[3] = op.coerceIn(0f, 1f)
                    }
                }

                val emisConn = extractConnectionShaderPath(b, "inputs:emissiveColor")
                if (emisConn != null) {
                    val info = texShaders[emisConn] ?: texShaders[emisConn.substringAfterLast('/')]
                    emisTexId = info?.first
                }
                extractTuple3(b, "inputs:emissiveColor")?.let { ec ->
                    emissive = floatArrayOf(ec[0], ec[1], ec[2])
                }

                val roughConn = extractConnectionShaderPath(b, "inputs:roughness")
                val metalConn = extractConnectionShaderPath(b, "inputs:metallic")
                if (roughConn != null) {
                    mrTexId = (texShaders[roughConn] ?: texShaders[roughConn.substringAfterLast('/')])?.first
                } else if (metalConn != null) {
                    mrTexId = (texShaders[metalConn] ?: texShaders[metalConn.substringAfterLast('/')])?.first
                }
                val normConn = extractConnectionShaderPath(b, "inputs:normal")
                if (normConn != null) {
                    normTexId = (texShaders[normConn] ?: texShaders[normConn.substringAfterLast('/')])?.first
                }

                metallic = (extractScalarFloat(b, "inputs:metallic") ?: 0.05f).coerceIn(0f, 1f)
                roughness = (extractScalarFloat(b, "inputs:roughness") ?: 0.5f).coerceIn(0.04f, 1f)
                clearcoat = (extractScalarFloat(b, "inputs:clearcoat") ?: 0f).coerceIn(0f, 1f)
                ior = (extractScalarFloat(b, "inputs:ior") ?: 1.5f).coerceIn(1f, 3f)
            }

            val matIdx = materials.size
            materials += UniversalMaterial(
                id = "usda_mat_$matIdx",
                name = matPrim.name,
                baseColorRgba = diffuseRgba,
                metallic = metallic,
                roughness = roughness,
                emissionRgb = emissive,
                clearcoat = clearcoat,
                ior = ior,
                baseColorTextureId = diffTexId,
                metallicRoughnessTextureId = mrTexId,
                normalTextureId = normTexId,
                emissiveTextureId = emisTexId,
                alphaMode = if (diffuseRgba[3] < 0.99f) "BLEND" else "OPAQUE"
            )
            matIndexByPath[matPrim.path] = matIdx
            matIndexByName[matPrim.name] = matIdx
        }

        // 2. Parse Skeleton definitions & SkelAnimation timeSamples
        val skins = ArrayList<UniversalSkin>()
        val jointNodes = ArrayList<UniversalNode3D>()
        val jointNodeIdByUsdPath = HashMap<String, String>()
        val animTracks = ArrayList<UniversalKeyframeTrack>()
        var maxAnimSec = 0f

        val skelPrims = allPrims.filter { it.type == "Skeleton" }
        skelPrims.forEachIndexed { skIdx, skelPrim ->
            val jointsField = extractUsdaArrayField(skelPrim.directBodyText, "joints")
            val jointPaths = Regex(""""([^"]+)"""").findAll(jointsField).map { it.groupValues[1] }.toList()
            if (jointPaths.isNotEmpty()) {
                val pathToIdx = jointPaths.withIndex().associate { (i, p) -> p to i }
                val shortNames = jointPaths.map { it.substringAfterLast('/') }
                val parentIndices = jointPaths.map { p ->
                    val parentPath = p.substringBeforeLast('/', "")
                    if (parentPath.isEmpty()) -1 else pathToIdx[parentPath] ?: -1
                }
                val bindField = extractUsdaArrayField(skelPrim.directBodyText, "bindTransforms")
                val ibmNums = Regex("""[-+]?\d*\.?\d+(?:[eE][-+]?\d+)?""")
                    .findAll(bindField).mapNotNull { it.value.toFloatOrNull() }.toList()
                val ibm = if (ibmNums.size >= jointPaths.size * 16) ibmNums.take(jointPaths.size * 16).toFloatArray() else null

                val skelJointIds = ArrayList<String>(jointPaths.size)
                jointPaths.forEachIndexed { i, jp ->
                    val pIdx = parentIndices[i]
                    val jid = "usda_joint_${skIdx}_$i"
                    skelJointIds += jid
                    jointNodeIdByUsdPath[jp] = jid
                    jointNodeIdByUsdPath[shortNames[i]] = jid
                    val tx = if (ibm != null && i * 16 + 14 < ibm.size) ibm[i * 16 + 12].toDouble() else 0.0
                    val ty = if (ibm != null && i * 16 + 14 < ibm.size) ibm[i * 16 + 13].toDouble() else 0.0
                    val tz = if (ibm != null && i * 16 + 14 < ibm.size) ibm[i * 16 + 14].toDouble() else 0.0
                    jointNodes += UniversalNode3D(
                        id = jid,
                        name = shortNames[i],
                        parentId = if (pIdx >= 0) "usda_joint_${skIdx}_$pIdx" else null,
                        translation = doubleArrayOf(tx, ty, tz),
                        extraAttributes = mapOf("isJoint" to "true")
                    )
                }
                skins += UniversalSkin(
                    id = "usda_skin_$skIdx",
                    name = skelPrim.name,
                    jointNames = shortNames,
                    parentJointIndices = parentIndices,
                    jointNodeIds = skelJointIds,
                    inverseBindMatrices = ibm
                )
            }
        }

        // SkelAnimation parsing
        allPrims.filter { it.type == "SkelAnimation" }.forEach { skelAnim ->
            val animJointsField = extractUsdaArrayField(skelAnim.directBodyText, "joints")
            val animJointPaths = Regex(""""([^"]+)"""").findAll(animJointsField).map { it.groupValues[1] }.toList()
            if (animJointPaths.isNotEmpty()) {
                parseSkelAnimationTimeSamples(
                    body = skelAnim.directBodyText,
                    propName = "translations",
                    jointPaths = animJointPaths,
                    jointIdLookup = jointNodeIdByUsdPath,
                    fps = fps,
                    propertyOut = "translation",
                    isUsdQuatWxyz = false
                ) { tr ->
                    animTracks += tr
                    tr.timesSec.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
                }
                parseSkelAnimationTimeSamples(
                    body = skelAnim.directBodyText,
                    propName = "rotations",
                    jointPaths = animJointPaths,
                    jointIdLookup = jointNodeIdByUsdPath,
                    fps = fps,
                    propertyOut = "rotation",
                    isUsdQuatWxyz = true
                ) { tr ->
                    animTracks += tr
                    tr.timesSec.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
                }
                parseSkelAnimationTimeSamples(
                    body = skelAnim.directBodyText,
                    propName = "scales",
                    jointPaths = animJointPaths,
                    jointIdLookup = jointNodeIdByUsdPath,
                    fps = fps,
                    propertyOut = "scale",
                    isUsdQuatWxyz = false
                ) { tr ->
                    animTracks += tr
                    tr.timesSec.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
                }
            }
        }

        // 3. Walk scene hierarchy (Xform / SkelRoot / Mesh), preserving parentId, TRS, meshes, materials, and node timeSamples
        val meshes = ArrayList<UniversalMesh>()
        val sceneNodes = ArrayList<UniversalNode3D>()
        var meshCounter = 0
        var nodeCounter = 0

        fun visitScenePrim(prim: UsdaPrim, parentNodeId: String?) {
            if (prim.type == "Scope" || prim.type == "Material" || prim.type == "Shader" ||
                prim.type == "Skeleton" || prim.type == "SkelAnimation"
            ) {
                return
            }

            val trsT = extractTuple3(prim.directBodyText, "xformOp:translate")
            val trsR = extractTuple3(prim.directBodyText, "xformOp:rotateXYZ")
            val trsS = extractTuple3(prim.directBodyText, "xformOp:scale")

            val nodeId = "usda_node_${nodeCounter++}"

            // Parse animated xformOp timeSamples on this prim
            parseXformTimeSamples3(prim.directBodyText, "xformOp:translate", fps)?.let { (times, vals) ->
                animTracks += UniversalKeyframeTrack(nodeId, "translation", times, vals, 3, "LINEAR")
                times.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
            }
            parseXformTimeSamples3(prim.directBodyText, "xformOp:rotateXYZ", fps)?.let { (times, eulers) ->
                val count = times.size
                val qOut = FloatArray(count * 4)
                for (i in 0 until count) {
                    val q = InterpolationEngine.eulerDegToQuat(eulers[i * 3], eulers[i * 3 + 1], eulers[i * 3 + 2])
                    qOut[i * 4] = q.x; qOut[i * 4 + 1] = q.y; qOut[i * 4 + 2] = q.z; qOut[i * 4 + 3] = q.w
                }
                animTracks += UniversalKeyframeTrack(nodeId, "rotation", times, qOut, 4, "LINEAR")
                times.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
            }
            parseXformTimeSamples3(prim.directBodyText, "xformOp:scale", fps)?.let { (times, vals) ->
                animTracks += UniversalKeyframeTrack(nodeId, "scale", times, vals, 3, "LINEAR")
                times.maxOrNull()?.let { if (it > maxAnimSec) maxAnimSec = it }
            }

            if (prim.type == "Mesh") {
                val points = parseUsdaTuples3(extractUsdaArrayField(prim.directBodyText, "points"))
                val counts = parseUsdaInts(extractUsdaArrayField(prim.directBodyText, "faceVertexCounts"))
                val indices = parseUsdaInts(extractUsdaArrayField(prim.directBodyText, "faceVertexIndices"))
                val rawNormals = parseUsdaTuples3(extractUsdaArrayField(prim.directBodyText, "normals"))
                val rawUvs = parseUsdaTuples2(extractUsdaArrayField(prim.directBodyText, "primvars:st"))
                val jointIdx = parseUsdaInts(extractUsdaArrayField(prim.directBodyText, "primvars:skel:jointIndices"))
                val jointWeights = Regex("""[-+]?\d*\.?\d+(?:[eE][-+]?\d+)?""")
                    .findAll(extractUsdaArrayField(prim.directBodyText, "primvars:skel:jointWeights"))
                    .mapNotNull { it.value.toFloatOrNull() }
                    .toList()
                    .toFloatArray()

                val matRel = extractRelTarget(prim.directBodyText, "material:binding")
                val matIndex = matRel?.let { rel ->
                    matIndexByPath[rel] ?: matIndexByName[rel.substringAfterLast('/')]
                }

                val parsedMeshIdx: Int? = if (points.size >= 9 && indices.size >= 3) {
                    val tris = ArrayList<Int>()
                    var cursor = 0
                    val polyCounts = if (counts.isNotEmpty()) counts else IntArray(indices.size / 3) { 3 }
                    for (c in polyCounts) {
                        if (c >= 3 && cursor + c <= indices.size) {
                            val v0 = indices[cursor]
                            for (k in 1 until c - 1) {
                                tris.add(v0); tris.add(indices[cursor + k]); tris.add(indices[cursor + k + 1])
                            }
                        }
                        cursor += c
                    }
                    if (tris.size >= 3) {
                        val vCount = points.size / 3
                        val resolvedNormals = normalizePerVertexAttr3(rawNormals, vCount, indices)
                        val resolvedUvs = normalizePerVertexAttr2(rawUvs, vCount, indices)
                        val extraUvs = ArrayList<UniversalUvChannel>()
                        for (ch in 1..3) {
                            val key = "primvars:st$ch"
                            val arr = normalizePerVertexAttr2(parseUsdaTuples2(extractUsdaArrayField(prim.directBodyText, key)), vCount, indices)
                            if (arr != null) {
                                val chName = Regex("""custom\s+string\s+uvChannelName$ch\s*=\s*"([^"]+)"""")
                                    .find(prim.directBodyText)?.groupValues?.getOrNull(1) ?: "UVMap.$ch"
                                extraUvs += UniversalUvChannel(chName, ch, arr, chName.contains("lightmap", true))
                            }
                        }
                        val primaryName = Regex("""custom\s+string\s+uvChannelName0\s*=\s*"([^"]+)"""")
                            .find(prim.directBodyText)?.groupValues?.getOrNull(1) ?: "UVMap"
                        val mIdx = meshCounter++
                        meshes += UniversalMesh(
                            id = "usda_$mIdx",
                            name = prim.name,
                            positions = points,
                            normals = resolvedNormals,
                            uvs = resolvedUvs,
                            indices = tris.toIntArray(),
                            materialIndex = matIndex ?: 0,
                            jointIndices = jointIdx.takeIf { it.size == vCount * 4 },
                            jointWeights = jointWeights.takeIf { it.size == vCount * 4 },
                            uvChannelName = primaryName,
                            extraUvChannels = extraUvs
                        )
                        mIdx
                    } else null
                } else null

                sceneNodes += UniversalNode3D(
                    id = nodeId,
                    name = prim.name,
                    parentId = parentNodeId,
                    meshIndices = parsedMeshIdx?.let { listOf(it) } ?: emptyList(),
                    skinIndex = if (skins.isNotEmpty() && parsedMeshIdx != null && meshes[parsedMeshIdx].jointIndices != null) 0 else null,
                    translation = trsT?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                        ?: doubleArrayOf(0.0, 0.0, 0.0),
                    rotationEulerDeg = trsR?.let { floatArrayOf(it[0], it[1], it[2]) }
                        ?: floatArrayOf(0f, 0f, 0f),
                    scale = trsS?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                        ?: doubleArrayOf(1.0, 1.0, 1.0)
                )
            } else {
                // Xform / SkelRoot / Group prim
                val hasTrsOrChildren = trsT != null || trsR != null || trsS != null ||
                    prim.children.any { it.type == "Xform" || it.type == "Mesh" || it.type == "SkelRoot" } ||
                    animTracks.any { it.targetNodeId == nodeId }
                val emittedNodeId = if (hasTrsOrChildren && prim.name != "World") {
                    sceneNodes += UniversalNode3D(
                        id = nodeId,
                        name = prim.name,
                        parentId = parentNodeId,
                        translation = trsT?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                            ?: doubleArrayOf(0.0, 0.0, 0.0),
                        rotationEulerDeg = trsR?.let { floatArrayOf(it[0], it[1], it[2]) }
                            ?: floatArrayOf(0f, 0f, 0f),
                        scale = trsS?.let { doubleArrayOf(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
                            ?: doubleArrayOf(1.0, 1.0, 1.0)
                    )
                    nodeId
                } else {
                    parentNodeId
                }
                prim.children.forEach { child -> visitScenePrim(child, emittedNodeId) }
            }
        }

        rootPrims.forEach { root -> visitScenePrim(root, null) }

        val clips = if (animTracks.isEmpty()) emptyList() else listOf(
            UniversalAnimationClip("usda_clip_0", "UsdTimeline", maxAnimSec.coerceAtLeast(0.1f), animTracks)
        )

        return UniversalScene3D(
            sourceFormat = FileFormatId.USDA,
            name = meshes.firstOrNull()?.name ?: fileName.substringBeforeLast('.', fileName),
            meshes = meshes,
            materials = materials,
            textures = textures,
            nodes = sceneNodes + jointNodes,
            skins = skins,
            animations = clips,
            dependencies = deps,
            warnings = warnings.distinct(),
            metadata = mapOf("variant" to "USDA ASCII", "timeCodesPerSecond" to fps.toString())
        )
    }

    fun exportUsda(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_usd" }
        val sb = StringBuilder(4096)
        val companionFiles = LinkedHashMap<String, ByteArray>()
        val texById = scene.textures.associateBy { it.id }

        val fps = 24f
        val primaryClip = if (options.includeAnimation) scene.animations.firstOrNull() else null
        val endTc = primaryClip?.let { (it.durationSec * fps).coerceAtLeast(1f) }

        val primarySkin = if (options.includeRigging) scene.skins.firstOrNull() else null
        val hasSkel = primarySkin != null && primarySkin.jointNames.isNotEmpty()

        sb.appendLine("#usda 1.0")
        sb.appendLine("(")
        sb.appendLine("  defaultPrim = \"World\"")
        sb.appendLine("  metersPerUnit = 1")
        sb.appendLine("  upAxis = \"Y\"")
        if (endTc != null) {
            sb.appendLine(String.format(Locale.US, "  timeCodesPerSecond = %.0f", fps))
            sb.appendLine("  startTimeCode = 0")
            sb.appendLine(String.format(Locale.US, "  endTimeCode = %.3f", endTc))
        }
        sb.appendLine(")")
        sb.appendLine("def Xform \"World\" {")

        // 1. Emit Materials Scope with UsdPreviewSurface + UsdUVTexture + companion textures
        val matUsdPathByIndex = HashMap<Int, String>()
        if (options.includeMaterials && scene.materials.isNotEmpty()) {
            sb.appendLine("  def Scope \"Materials\" {")
            scene.materials.forEachIndexed { idx, mat ->
                val matName = sanitizeUsdIdent(mat.name, "Mat_$idx") + "_$idx"
                val matUsdPath = "/World/Materials/$matName"
                matUsdPathByIndex[idx] = matUsdPath

                fun stageTexture(texId: String?, roleSuffix: String): String? {
                    if (!options.includeTextures || texId == null) return null
                    val ut = texById[texId] ?: return null
                    val tBytes = ut.encodedBytes ?: return null
                    val cleanTex = ut.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tex_${idx}_$roleSuffix" }
                    val relPath = if (cleanTex.endsWith(".png", true) || cleanTex.endsWith(".jpg", true)) {
                        "textures/$cleanTex"
                    } else {
                        "textures/$cleanTex.png"
                    }
                    companionFiles[relPath] = tBytes
                    return relPath
                }

                val diffTexPath = stageTexture(mat.baseColorTextureId, "diff")
                val mrTexPath = stageTexture(mat.metallicRoughnessTextureId, "mr")
                val normTexPath = stageTexture(mat.normalTextureId, "norm")
                val emisTexPath = stageTexture(mat.emissiveTextureId, "emis")

                val dr = mat.baseColorRgba.getOrElse(0) { 0.8f }
                val dg = mat.baseColorRgba.getOrElse(1) { 0.8f }
                val db = mat.baseColorRgba.getOrElse(2) { 0.8f }
                val da = mat.baseColorRgba.getOrElse(3) { 1.0f }
                val er = mat.emissionRgb.getOrElse(0) { 0f }
                val eg = mat.emissionRgb.getOrElse(1) { 0f }
                val eb = mat.emissionRgb.getOrElse(2) { 0f }

                sb.appendLine("    def Material \"$matName\" {")
                sb.appendLine("      token outputs:surface.connect = <$matUsdPath/PreviewSurface.outputs:surface>")
                sb.appendLine("      def Shader \"PreviewSurface\" {")
                sb.appendLine("        uniform token info:id = \"UsdPreviewSurface\"")
                if (diffTexPath != null) {
                    sb.appendLine("        color3f inputs:diffuseColor.connect = <$matUsdPath/DiffuseTex.outputs:rgb>")
                } else {
                    sb.appendLine(String.format(Locale.US, "        color3f inputs:diffuseColor = (%.4f, %.4f, %.4f)", dr, dg, db))
                }
                if (mrTexPath != null) {
                    sb.appendLine("        float inputs:metallic.connect = <$matUsdPath/MetallicRoughnessTex.outputs:b>")
                    sb.appendLine("        float inputs:roughness.connect = <$matUsdPath/MetallicRoughnessTex.outputs:g>")
                } else {
                    sb.appendLine(String.format(Locale.US, "        float inputs:metallic = %.4f", mat.metallic.coerceIn(0f, 1f)))
                    sb.appendLine(String.format(Locale.US, "        float inputs:roughness = %.4f", mat.roughness.coerceIn(0.04f, 1f)))
                }
                if (normTexPath != null) {
                    sb.appendLine("        normal3f inputs:normal.connect = <$matUsdPath/NormalTex.outputs:rgb>")
                }
                if (emisTexPath != null) {
                    sb.appendLine("        color3f inputs:emissiveColor.connect = <$matUsdPath/EmissiveTex.outputs:rgb>")
                } else if (er > 0.001f || eg > 0.001f || eb > 0.001f) {
                    sb.appendLine(String.format(Locale.US, "        color3f inputs:emissiveColor = (%.4f, %.4f, %.4f)", er, eg, eb))
                }
                sb.appendLine(String.format(Locale.US, "        float inputs:opacity = %.4f", da.coerceIn(0f, 1f)))
                sb.appendLine(String.format(Locale.US, "        float inputs:clearcoat = %.4f", mat.clearcoat.coerceIn(0f, 1f)))
                sb.appendLine(String.format(Locale.US, "        float inputs:ior = %.4f", mat.ior.coerceIn(1f, 3f)))
                sb.appendLine("        token outputs:surface")
                sb.appendLine("      }")

                if (diffTexPath != null || mrTexPath != null || normTexPath != null || emisTexPath != null) {
                    sb.appendLine("      def Shader \"PrimvarReader_st\" {")
                    sb.appendLine("        uniform token info:id = \"UsdPrimvarReader_float2\"")
                    sb.appendLine("        token inputs:varname = \"st\"")
                    sb.appendLine("        float2 outputs:result")
                    sb.appendLine("      }")
                }
                fun emitTexShader(shaderName: String, assetPath: String, scaleRgba: FloatArray? = null, outChannels: List<String> = listOf("rgb")) {
                    sb.appendLine("      def Shader \"$shaderName\" {")
                    sb.appendLine("        uniform token info:id = \"UsdUVTexture\"")
                    sb.appendLine("        asset inputs:file = @$assetPath@")
                    sb.appendLine("        float2 inputs:st.connect = <$matUsdPath/PrimvarReader_st.outputs:result>")
                    if (scaleRgba != null) {
                        sb.appendLine(String.format(Locale.US, "        float4 inputs:scale = (%.4f, %.4f, %.4f, %.4f)", scaleRgba[0], scaleRgba[1], scaleRgba[2], scaleRgba[3]))
                    }
                    outChannels.forEach { ch ->
                        val typeTok = if (ch == "rgb") "float3" else "float"
                        sb.appendLine("        $typeTok outputs:$ch")
                    }
                    sb.appendLine("      }")
                }
                if (diffTexPath != null) emitTexShader("DiffuseTex", diffTexPath, floatArrayOf(dr, dg, db, da), listOf("rgb", "a"))
                if (mrTexPath != null) emitTexShader("MetallicRoughnessTex", mrTexPath, null, listOf("g", "b"))
                if (normTexPath != null) emitTexShader("NormalTex", normTexPath, null, listOf("rgb"))
                if (emisTexPath != null) emitTexShader("EmissiveTex", emisTexPath, null, listOf("rgb"))
                sb.appendLine("    }")
            }
            sb.appendLine("  }")
        }

        // 2. Rigging Skeleton & SkelAnimation
        val jointIds = primarySkin?.jointNodeIds?.toSet() ?: emptySet()
        if (hasSkel && primarySkin != null) {
            sb.appendLine("  def SkelRoot \"SkelRoot\" {")
            val jointPaths = buildUsdaJointPaths(primarySkin)
            val jointsToken = jointPaths.joinToString(", ") { "\"$it\"" }
            val ibm = primarySkin.inverseBindMatrices
            val bindMatsStr = jointPaths.indices.joinToString(", ") { ji ->
                if (ibm != null && (ji + 1) * 16 <= ibm.size) {
                    val b = ji * 16
                    "( (${ibm[b]}, ${ibm[b + 1]}, ${ibm[b + 2]}, ${ibm[b + 3]}), (${ibm[b + 4]}, ${ibm[b + 5]}, ${ibm[b + 6]}, ${ibm[b + 7]}), (${ibm[b + 8]}, ${ibm[b + 9]}, ${ibm[b + 10]}, ${ibm[b + 11]}), (${ibm[b + 12]}, ${ibm[b + 13]}, ${ibm[b + 14]}, ${ibm[b + 15]}) )"
                } else {
                    "( (1, 0, 0, 0), (0, 1, 0, 0), (0, 0, 1, 0), (0, 0, 0, 1) )"
                }
            }
            val skelTracks = primaryClip?.tracks?.filter { it.targetNodeId in jointIds }.orEmpty()
            sb.appendLine("    def Skeleton \"Skeleton\" {")
            sb.appendLine("      uniform token[] joints = [$jointsToken]")
            sb.appendLine("      matrix4d[] bindTransforms = [$bindMatsStr]")
            sb.appendLine("      matrix4d[] restTransforms = [$bindMatsStr]")
            if (skelTracks.isNotEmpty()) {
                sb.appendLine("      rel skel:animationSource = </World/SkelRoot/SkelAnim>")
            }
            sb.appendLine("    }")
            if (skelTracks.isNotEmpty()) {
                emitSkelAnimationUsd(sb, primarySkin, jointPaths, skelTracks, fps, "    ")
            }
        }

        val containerIndent = if (hasSkel) "    " else "  "
        val nonJointNodes = scene.nodes.filter { it.id !in jointIds && it.extraAttributes["isJoint"] != "true" }
        val tracksByNode = primaryClip?.tracks?.groupBy { it.targetNodeId }.orEmpty()
        val emittedMeshIndices = HashSet<Int>()

        fun emitMeshBlock(idx: Int, indentStr: String) {
            val m = scene.meshes.getOrNull(idx) ?: return
            emittedMeshIndices += idx
            val safeName = sanitizeUsdIdent(m.name, "Mesh_$idx") + "_$idx"
            val s = options.scaleFactor
            val ptsStr = (0 until m.vertexCount).joinToString(", ") { i ->
                String.format(Locale.US, "(%.5f, %.5f, %.5f)", m.positions[i * 3] * s, m.positions[i * 3 + 1] * s, m.positions[i * 3 + 2] * s)
            }
            val countsStr = (0 until m.triangleCount).joinToString(", ") { "3" }
            val idxStr = m.indices.joinToString(", ")
            val schemaMeta = if (hasSkel && m.jointIndices != null && m.jointWeights != null) {
                " (prepend apiSchemas = [\"SkelBindingAPI\", \"MaterialBindingAPI\"])"
            } else {
                " (prepend apiSchemas = [\"MaterialBindingAPI\"])"
            }
            sb.appendLine("${indentStr}def Mesh \"$safeName\"$schemaMeta {")
            sb.appendLine("${indentStr}  point3f[] points = [$ptsStr]")
            m.normals?.takeIf { it.size == m.vertexCount * 3 }?.let { nrms ->
                val nrmStr = (0 until m.vertexCount).joinToString(", ") { i ->
                    String.format(Locale.US, "(%.5f, %.5f, %.5f)", nrms[i * 3], nrms[i * 3 + 1], nrms[i * 3 + 2])
                }
                sb.appendLine("${indentStr}  normal3f[] normals = [$nrmStr] (interpolation = \"vertex\")")
            }
            sb.appendLine("${indentStr}  int[] faceVertexCounts = [$countsStr]")
            sb.appendLine("${indentStr}  int[] faceVertexIndices = [$idxStr]")
            m.uvs?.takeIf { it.size == m.vertexCount * 2 }?.let { uvs ->
                val uvStr = (0 until m.vertexCount).joinToString(", ") { i -> String.format(Locale.US, "(%.5f, %.5f)", uvs[i * 2], uvs[i * 2 + 1]) }
                sb.appendLine("${indentStr}  texCoord2f[] primvars:st = [$uvStr] (interpolation = \"vertex\")")
                sb.appendLine("${indentStr}  custom string uvChannelName0 = \"${m.uvChannelName.replace("\"", "")}\"")
            }
            m.extraUvChannels.take(3).forEachIndexed { eIdx, ch ->
                if (ch.uvs.size == m.vertexCount * 2) {
                    val slot = eIdx + 1
                    val uvStr = (0 until m.vertexCount).joinToString(", ") { i -> String.format(Locale.US, "(%.5f, %.5f)", ch.uvs[i * 2], ch.uvs[i * 2 + 1]) }
                    sb.appendLine("${indentStr}  texCoord2f[] primvars:st$slot = [$uvStr] (interpolation = \"vertex\")")
                    sb.appendLine("${indentStr}  custom string uvChannelName$slot = \"${ch.name.replace("\"", "")}\"")
                }
            }
            m.materialIndex?.let { mi ->
                matUsdPathByIndex[mi]?.let { mPath ->
                    sb.appendLine("${indentStr}  rel material:binding = <$mPath>")
                }
            }
            if (hasSkel && m.jointIndices != null && m.jointWeights != null) {
                sb.appendLine("${indentStr}  rel skel:skeleton = </World/SkelRoot/Skeleton>")
                sb.appendLine("${indentStr}  int[] primvars:skel:jointIndices = [${m.jointIndices.joinToString(", ")}] (elementSize = 4; interpolation = \"vertex\")")
                sb.appendLine("${indentStr}  float[] primvars:skel:jointWeights = [${m.jointWeights.joinToString(", ")}] (elementSize = 4; interpolation = \"vertex\")")
            }
            sb.appendLine("${indentStr}}")
        }

        if (nonJointNodes.isNotEmpty()) {
            val nonJointIds = nonJointNodes.map { it.id }.toSet()
            val childrenByParent = nonJointNodes.groupBy { node ->
                node.parentId?.takeIf { it in nonJointIds && it != node.id }
            }
            val emittedNodes = HashSet<String>()

            fun emitNodeTree(node: UniversalNode3D, indentStr: String) {
                if (!emittedNodes.add(node.id)) return
                val nodeName = sanitizeUsdIdent(node.name, "Node") + "_" + emittedNodes.size
                sb.appendLine("${indentStr}def Xform \"$nodeName\" {")
                val s = options.scaleFactor.toDouble()
                val tx = node.translation.getOrElse(0) { 0.0 } * s
                val ty = node.translation.getOrElse(1) { 0.0 } * s
                val tz = node.translation.getOrElse(2) { 0.0 } * s
                val rx = node.rotationEulerDeg.getOrElse(0) { 0f }
                val ry = node.rotationEulerDeg.getOrElse(1) { 0f }
                val rz = node.rotationEulerDeg.getOrElse(2) { 0f }
                val sx = node.scale.getOrElse(0) { 1.0 }
                val sy = node.scale.getOrElse(1) { 1.0 }
                val sz = node.scale.getOrElse(2) { 1.0 }

                val nTracks = tracksByNode[node.id].orEmpty()
                val tTrack = nTracks.firstOrNull { it.property == "translation" && it.componentsPerSample >= 3 }
                val rTrack = nTracks.firstOrNull { it.property == "rotation" && it.componentsPerSample >= 4 }
                val sTrack = nTracks.firstOrNull { it.property == "scale" && it.componentsPerSample >= 3 }

                sb.appendLine(String.format(Locale.US, "${indentStr}  double3 xformOp:translate = (%.5f, %.5f, %.5f)", tx, ty, tz))
                if (tTrack != null && tTrack.timesSec.isNotEmpty()) {
                    val samplesStr = tTrack.timesSec.indices.joinToString(", ") { k ->
                        val tc = tTrack.timesSec[k] * fps
                        String.format(
                            Locale.US,
                            "%.3f: (%.5f, %.5f, %.5f)",
                            tc,
                            tTrack.values[k * 3] * s,
                            tTrack.values[k * 3 + 1] * s,
                            tTrack.values[k * 3 + 2] * s
                        )
                    }
                    sb.appendLine("${indentStr}  double3 xformOp:translate.timeSamples = { $samplesStr }")
                }

                sb.appendLine(String.format(Locale.US, "${indentStr}  float3 xformOp:rotateXYZ = (%.4f, %.4f, %.4f)", rx, ry, rz))
                if (rTrack != null && rTrack.timesSec.isNotEmpty()) {
                    val samplesStr = rTrack.timesSec.indices.joinToString(", ") { k ->
                        val tc = rTrack.timesSec[k] * fps
                        val (ex, ey, ez) = InterpolationEngine.quatToEulerDeg(
                            Quat4(rTrack.values[k * 4], rTrack.values[k * 4 + 1], rTrack.values[k * 4 + 2], rTrack.values[k * 4 + 3])
                        )
                        String.format(Locale.US, "%.3f: (%.4f, %.4f, %.4f)", tc, ex, ey, ez)
                    }
                    sb.appendLine("${indentStr}  float3 xformOp:rotateXYZ.timeSamples = { $samplesStr }")
                }

                sb.appendLine(String.format(Locale.US, "${indentStr}  float3 xformOp:scale = (%.5f, %.5f, %.5f)", sx, sy, sz))
                if (sTrack != null && sTrack.timesSec.isNotEmpty()) {
                    val samplesStr = sTrack.timesSec.indices.joinToString(", ") { k ->
                        val tc = sTrack.timesSec[k] * fps
                        String.format(
                            Locale.US,
                            "%.3f: (%.5f, %.5f, %.5f)",
                            tc,
                            sTrack.values[k * 3],
                            sTrack.values[k * 3 + 1],
                            sTrack.values[k * 3 + 2]
                        )
                    }
                    sb.appendLine("${indentStr}  float3 xformOp:scale.timeSamples = { $samplesStr }")
                }
                sb.appendLine("${indentStr}  uniform token[] xformOpOrder = [\"xformOp:translate\", \"xformOp:rotateXYZ\", \"xformOp:scale\"]")

                node.meshIndices.forEach { mi -> emitMeshBlock(mi, "$indentStr  ") }
                childrenByParent[node.id]?.forEach { child -> emitNodeTree(child, "$indentStr  ") }
                sb.appendLine("${indentStr}}")
            }

            childrenByParent[null].orEmpty().forEach { rootNode -> emitNodeTree(rootNode, containerIndent) }
        }

        // Emit any meshes not referenced by any scene node
        scene.meshes.indices.forEach { idx ->
            if (idx !in emittedMeshIndices) {
                emitMeshBlock(idx, containerIndent)
            }
        }

        if (hasSkel) sb.appendLine("  }")
        sb.appendLine("}")
        return UniversalExportOutput(
            format = FileFormatId.USDA,
            primaryFileName = "$cleanBase.usda",
            primaryBytes = sb.toString().toByteArray(Charsets.UTF_8),
            companionFiles = companionFiles
        )
    }

    private fun emitSkelAnimationUsd(
        sb: StringBuilder,
        skin: UniversalSkin,
        jointPaths: List<String>,
        skelTracks: List<UniversalKeyframeTrack>,
        fps: Float,
        indent: String
    ) {
        val allTimes = skelTracks.flatMap { it.timesSec.toList() }.distinct().sorted()
        if (allTimes.isEmpty()) return
        val jointsToken = jointPaths.joinToString(", ") { "\"$it\"" }
        val trackByJointAndProp = skelTracks.groupBy { it.targetNodeId to it.property }
        val jIds = skin.jointNodeIds

        sb.appendLine("${indent}def SkelAnimation \"SkelAnim\" {")
        sb.appendLine("${indent}  uniform token[] joints = [$jointsToken]")

        fun sampleTrack3(t: Float, tr: UniversalKeyframeTrack?, fallback: Triple<Float, Float, Float>): Triple<Float, Float, Float> {
            if (tr == null || tr.timesSec.isEmpty()) return fallback
            if (t <= tr.timesSec.first()) return Triple(tr.values[0], tr.values[1], tr.values[2])
            if (t >= tr.timesSec.last()) {
                val last = tr.timesSec.lastIndex * 3
                return Triple(tr.values[last], tr.values[last + 1], tr.values[last + 2])
            }
            for (k in 0 until tr.timesSec.lastIndex) {
                val t0 = tr.timesSec[k]; val t1 = tr.timesSec[k + 1]
                if (t <= t1) {
                    val a = if (t1 <= t0 + 1e-6f || tr.interpolation == "STEP") 0f else (t - t0) / (t1 - t0)
                    val b0 = k * 3; val b1 = (k + 1) * 3
                    return Triple(
                        tr.values[b0] + (tr.values[b1] - tr.values[b0]) * a,
                        tr.values[b0 + 1] + (tr.values[b1 + 1] - tr.values[b0 + 1]) * a,
                        tr.values[b0 + 2] + (tr.values[b1 + 2] - tr.values[b0 + 2]) * a
                    )
                }
            }
            return fallback
        }

        fun sampleTrackQuat(t: Float, tr: UniversalKeyframeTrack?): Quat4 {
            if (tr == null || tr.timesSec.isEmpty()) return Quat4(0f, 0f, 0f, 1f)
            if (t <= tr.timesSec.first()) return Quat4(tr.values[0], tr.values[1], tr.values[2], tr.values[3])
            if (t >= tr.timesSec.last()) {
                val b = tr.timesSec.lastIndex * 4
                return Quat4(tr.values[b], tr.values[b + 1], tr.values[b + 2], tr.values[b + 3])
            }
            for (k in 0 until tr.timesSec.lastIndex) {
                val t0 = tr.timesSec[k]; val t1 = tr.timesSec[k + 1]
                if (t <= t1) {
                    val a = if (t1 <= t0 + 1e-6f || tr.interpolation == "STEP") 0f else (t - t0) / (t1 - t0)
                    val b0 = k * 4; val b1 = (k + 1) * 4
                    val qa = Quat4(tr.values[b0], tr.values[b0 + 1], tr.values[b0 + 2], tr.values[b0 + 3])
                    val qb = Quat4(tr.values[b1], tr.values[b1 + 1], tr.values[b1 + 2], tr.values[b1 + 3])
                    return InterpolationEngine.slerpShortestPath(qa, qb, a)
                }
            }
            return Quat4(0f, 0f, 0f, 1f)
        }

        if (skelTracks.any { it.property == "translation" }) {
            val tsLines = allTimes.joinToString(", ") { t ->
                val vecs = jIds.indices.joinToString(", ") { ji ->
                    val jid = jIds[ji]
                    val v = sampleTrack3(t, trackByJointAndProp[jid to "translation"]?.firstOrNull(), Triple(0f, 0f, 0f))
                    String.format(Locale.US, "(%.4f, %.4f, %.4f)", v.first, v.second, v.third)
                }
                String.format(Locale.US, "%.3f: [%s]", t * fps, vecs)
            }
            sb.appendLine("${indent}  float3[] translations.timeSamples = { $tsLines }")
        }
        if (skelTracks.any { it.property == "rotation" }) {
            val rsLines = allTimes.joinToString(", ") { t ->
                val qs = jIds.indices.joinToString(", ") { ji ->
                    val jid = jIds[ji]
                    val q = sampleTrackQuat(t, trackByJointAndProp[jid to "rotation"]?.firstOrNull())
                    // USD quatf is (w, x, y, z)
                    String.format(Locale.US, "(%.5f, %.5f, %.5f, %.5f)", q.w, q.x, q.y, q.z)
                }
                String.format(Locale.US, "%.3f: [%s]", t * fps, qs)
            }
            sb.appendLine("${indent}  quatf[] rotations.timeSamples = { $rsLines }")
        }
        if (skelTracks.any { it.property == "scale" }) {
            val ssLines = allTimes.joinToString(", ") { t ->
                val vecs = jIds.indices.joinToString(", ") { ji ->
                    val jid = jIds[ji]
                    val v = sampleTrack3(t, trackByJointAndProp[jid to "scale"]?.firstOrNull(), Triple(1f, 1f, 1f))
                    String.format(Locale.US, "(%.4f, %.4f, %.4f)", v.first, v.second, v.third)
                }
                String.format(Locale.US, "%.3f: [%s]", t * fps, vecs)
            }
            sb.appendLine("${indent}  half3[] scales.timeSamples = { $ssLines }")
        }
        sb.appendLine("${indent}}")
    }

    private fun buildUsdaJointPaths(skin: UniversalSkin): List<String> {
        val paths = ArrayList<String>(skin.jointNames.size)
        for (i in skin.jointNames.indices) {
            val clean = skin.jointNames[i].replace(Regex("[^a-zA-Z0-9_]"), "_").ifBlank { "Joint_$i" }
            val pIdx = skin.parentJointIndices.getOrNull(i) ?: -1
            val path = if (pIdx in 0 until i) "${paths[pIdx]}/$clean" else clean
            paths += path
        }
        return paths
    }

    // ==================== USDZ (UNCOMPRESSED 64-BYTE ALIGNED ZIP) ====================

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    fun importUsdz(bytes: ByteArray, fileName: String): UniversalScene3D {
        var usdaBytes: ByteArray? = null
        var hasUsdc = false
        val texSiblingMap = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!FileValidationEngine.isSafeArchiveEntryPath(entry.name)) {
                    throw SecurityException("Blocked unsafe USDZ entry '${entry.name}'.")
                }
                if (entry.isDirectory) continue
                val lower = entry.name.lowercase(Locale.ROOT)
                val content = zis.readBytes()
                when {
                    lower.endsWith(".usda") -> if (usdaBytes == null) usdaBytes = content
                    lower.endsWith(".usdc") || lower.endsWith(".usd") -> {
                        if (String(content, 0, minOf(8, content.size), Charsets.US_ASCII) == "PXR-USDC") {
                            hasUsdc = true
                        } else if (usdaBytes == null) {
                            usdaBytes = content
                        }
                    }
                    lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp") -> {
                        texSiblingMap[entry.name] = content
                    }
                }
            }
        }
        if (usdaBytes != null) {
            val scene = importUsda(usdaBytes!!, fileName, texSiblingMap)
            val finalTextures = if (scene.textures.isNotEmpty()) {
                scene.textures
            } else {
                texSiblingMap.entries.mapIndexed { idx, (name, data) ->
                    UniversalTexture("usdz_tex_$idx", name, guessMime(name), encodedBytes = data)
                }
            }
            return scene.copy(
                sourceFormat = FileFormatId.USDZ,
                textures = finalTextures,
                metadata = scene.metadata + mapOf(
                    "variant" to "USDZ (USDA stage)",
                    "texturesBundled" to finalTextures.size.toString()
                )
            )
        }
        if (hasUsdc) {
            throw IllegalArgumentException("USDZ contains binary PXR-USDC crate stage; convert the inner stage to USDA or GLB for mesh import.")
        }
        throw IllegalArgumentException("USDZ archive does not contain a readable USD stage.")
    }

    fun exportUsdz(scene: UniversalScene3D, baseName: String, options: ExportOptions3D): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_ar" }
        val usdaOut = exportUsda(scene, cleanBase, options)
        val baos = ByteArrayOutputStream()
        val counter = CountingOutputStream(baos)
        ZipOutputStream(counter).use { zos ->
            zos.setMethod(ZipOutputStream.STORED)
            // First entry MUST be the USD stage per Pixar USDZ spec
            writeAlignedStoredZipEntry(zos, counter, "$cleanBase.usda", usdaOut.primaryBytes)
            // Next write all companion textures referenced by inputs:file = @textures/...@
            val writtenNames = HashSet<String>().apply { add("$cleanBase.usda") }
            usdaOut.companionFiles.forEach { (relPath, data) ->
                if (writtenNames.add(relPath)) {
                    writeAlignedStoredZipEntry(zos, counter, relPath, data)
                }
            }
            // Any extra textures present on scene that weren't referenced via material slots
            if (options.includeTextures) {
                scene.textures.forEach { t ->
                    val data = t.encodedBytes ?: return@forEach
                    val clean = t.name.replace('\\', '/').trimStart('/')
                    if (clean.isNotBlank() && writtenNames.add(clean) &&
                        !writtenNames.contains("textures/$clean")
                    ) {
                        writeAlignedStoredZipEntry(zos, counter, clean, data)
                    }
                }
            }
        }
        return UniversalExportOutput(
            format = FileFormatId.USDZ,
            primaryFileName = "$cleanBase.usdz",
            primaryBytes = baos.toByteArray(),
            companionFiles = emptyMap()
        )
    }

    private fun writeAlignedStoredZipEntry(
        zos: ZipOutputStream,
        counter: CountingOutputStream,
        name: String,
        data: ByteArray
    ) {
        zos.flush()
        val headerStartOffset = counter.bytesWritten
        val nameLen = name.toByteArray(Charsets.UTF_8).size
        val unpaddedDataStart = headerStartOffset + 30L + nameLen
        val rem = ((64L - (unpaddedDataStart % 64L)) % 64L).toInt()
        val extraBytes = if (rem == 0) {
            null
        } else {
            // Pixar USDZ uses extra-field tag 0x1986; minimum TLV size is 4 bytes (2B tag + 2B len)
            val totalExtra = if (rem < 4) rem + 64 else rem
            val payloadSize = totalExtra - 4
            ByteArray(totalExtra).apply {
                this[0] = 0x86.toByte()
                this[1] = 0x19.toByte()
                this[2] = (payloadSize and 0xFF).toByte()
                this[3] = ((payloadSize ushr 8) and 0xFF).toByte()
            }
        }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            crc = CRC32().apply { update(data) }.value
            if (extraBytes != null) extra = extraBytes
        }
        zos.putNextEntry(entry)
        zos.flush()
        zos.write(data)
        zos.closeEntry()
    }

    // ==================== STRUCTURAL INSPECTORS (USDC / STEP / IGES / BLEND) ====================

    fun inspectUsdc(bytes: ByteArray, fileName: String): UniversalScene3D {
        if (bytes.size < 32 || String(bytes, 0, 8, Charsets.US_ASCII) != "PXR-USDC") {
            throw IllegalArgumentException("Invalid PXR-USDC binary header.")
        }
        val ver = "${bytes[8].toInt() and 0xFF}.${bytes[9].toInt() and 0xFF}.${bytes[10].toInt() and 0xFF}"
        val tocOffset = ByteBuffer.wrap(bytes, 16, 8).order(ByteOrder.LITTLE_ENDIAN).long
        val proxy = createInspectionBoundsBox(1.2f, "USDC_Inspect_${fileName.substringBeforeLast('.')}")
        return UniversalScene3D(
            sourceFormat = FileFormatId.USDC,
            name = fileName.substringBeforeLast('.', fileName),
            meshes = listOf(proxy),
            metadata = mapOf("crateVersion" to ver, "tocOffset" to tocOffset.toString(), "variant" to "USDC Binary Crate"),
            warnings = listOf("Binary PXR-USDC v$ver verified (TOC @ $tocOffset). Full binary Crate decoding is partial/inspection-only; convert to .usda or .glb for full mesh geometry."),
            isPartialRepresentation = true
        )
    }

    fun inspectStep(bytes: ByteArray, fileName: String): UniversalScene3D {
        val text = String(bytes, 0, minOf(bytes.size, 2 * 1024 * 1024), Charsets.UTF_8)
        if (!text.contains("ISO-10303-21", ignoreCase = true)) {
            throw IllegalArgumentException("File does not contain an ISO-10303-21 STEP header.")
        }
        val ptsRegex = Regex("""CARTESIAN_POINT\s*\([^,]*,\s*\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)\s*\)""")
        val extractedPts = ArrayList<Float>()
        for (m in ptsRegex.findAll(text)) {
            val x = m.groupValues[1].toFloatOrNull() ?: continue
            val y = m.groupValues[2].toFloatOrNull() ?: continue
            val z = m.groupValues[3].toFloatOrNull() ?: continue
            extractedPts.add(x); extractedPts.add(y); extractedPts.add(z)
            if (extractedPts.size >= 1500) break
        }
        val mesh = buildPointHullProxy(extractedPts.toFloatArray(), fileName.substringBeforeLast('.', fileName))
        return UniversalScene3D(
            sourceFormat = FileFormatId.STEP,
            name = mesh.name,
            meshes = listOf(mesh),
            metadata = mapOf("cartesianPoints" to (extractedPts.size / 3).toString(), "variant" to "STEP Inspection Proxy"),
            warnings = listOf("STEP CAD ISO-10303-21 validated (${extractedPts.size / 3} CARTESIAN_POINT entries). Loaded inspection bounding proxy only; B-Rep NURBS tessellation/export is not supported."),
            isPartialRepresentation = true
        )
    }

    fun inspectIges(bytes: ByteArray, fileName: String): UniversalScene3D {
        val text = String(bytes, 0, minOf(bytes.size, 2 * 1024 * 1024), Charsets.US_ASCII)
        val lines = text.lines().filter { it.length >= 73 }
        val paramCount = lines.count { it[72] == 'P' }
        val dirCount = lines.count { it[72] == 'D' }
        if (dirCount == 0 && paramCount == 0) {
            throw IllegalArgumentException("IGES file missing directory/parameter 80-column records.")
        }
        val proxy = createInspectionBoundsBox(1.4f, fileName.substringBeforeLast('.', fileName))
        return UniversalScene3D(
            sourceFormat = FileFormatId.IGES,
            name = proxy.name,
            meshes = listOf(proxy),
            metadata = mapOf("directoryLines" to dirCount.toString(), "parameterLines" to paramCount.toString(), "variant" to "IGES Inspection Proxy"),
            warnings = listOf("IGES 80-column CAD validated ($dirCount directory, $paramCount parameter lines). Loaded inspection bounding proxy only; parametric NURBS tessellation requires desktop CAD conversion."),
            isPartialRepresentation = true
        )
    }

    fun inspectBlend(bytes: ByteArray, fileName: String): UniversalScene3D {
        if (bytes.size < 12 || String(bytes, 0, 7, Charsets.US_ASCII) != "BLENDER") {
            throw IllegalArgumentException("Invalid BLENDER file header.")
        }
        val ptrBytes = if (bytes[7] == '-'.code.toByte()) 8 else 4
        val endian = if (bytes[8] == 'v'.code.toByte()) "Little-Endian" else "Big-Endian"
        val ver = String(bytes, 9, 3, Charsets.US_ASCII)
        val proxy = createInspectionBoundsBox(1.5f, fileName.substringBeforeLast('.', fileName))
        return UniversalScene3D(
            sourceFormat = FileFormatId.BLEND,
            name = proxy.name,
            meshes = listOf(proxy),
            metadata = mapOf("blenderVersion" to ver, "pointerBits" to "${ptrBytes * 8}", "endian" to endian, "variant" to "BLEND DNA Inspection"),
            warnings = listOf("Blender DNA header validated (v$ver, ${ptrBytes * 8}-bit $endian). Direct .blend DNA mesh unpacking is partial/inspection-only; export as .glb or .fbx from Blender for full mesh import."),
            isPartialRepresentation = true
        )
    }

    // ==================== USDA PARSING HELPERS ====================

    private val primHeaderRx = Regex("""^\s*(def|over|class)\s+([A-Za-z_][A-Za-z0-9_]*)\s+"([^"]+)"""")

    private fun parseUsdaDocument(text: String): Pair<String, List<UsdaPrim>> {
        val len = text.length
        var i = 0

        fun skipWsAndComments() {
            while (i < len) {
                val c = text[i]
                when {
                    c.isWhitespace() -> i++
                    c == '#' -> {
                        while (i < len && text[i] != '\n') i++
                    }
                    else -> break
                }
            }
        }

        // Optional #usda stage metadata block
        var stageMeta = ""
        skipWsAndComments()
        if (i < len && text[i] == '(') {
            val endParen = findMatchingDelim(text, i, '(', ')')
            if (endParen > i) {
                stageMeta = text.substring(i + 1, endParen)
                i = endParen + 1
            }
        }

        fun parseBlockChildren(startOffset: Int, endOffset: Int, parentPath: String): Pair<String, List<UsdaPrim>> {
            val children = ArrayList<UsdaPrim>()
            val directSb = StringBuilder()
            var p = startOffset
            while (p < endOffset) {
                // Skip comments & blank lines line-by-line or check prim header at start of statement
                val c = text[p]
                if (c == '#') {
                    while (p < endOffset && text[p] != '\n') p++
                    continue
                }
                if (c.isWhitespace()) {
                    directSb.append(c)
                    p++
                    continue
                }
                // Check if a prim definition starts at p (must be line-aligned or after whitespace/})
                val match = primHeaderRx.find(text.substring(p, minOf(endOffset, p + 256)))
                if (match != null && match.range.first == 0) {
                    val spec = match.groupValues[1]
                    val type = match.groupValues[2]
                    val name = match.groupValues[3]
                    var cursor = p + match.range.last + 1
                    var meta = ""
                    while (cursor < endOffset && text[cursor].isWhitespace()) cursor++
                    if (cursor < endOffset && text[cursor] == '(') {
                        val mpEnd = findMatchingDelim(text, cursor, '(', ')')
                        if (mpEnd > cursor) {
                            meta = text.substring(cursor + 1, mpEnd)
                            cursor = mpEnd + 1
                        }
                    }
                    while (cursor < endOffset && (text[cursor].isWhitespace() || text[cursor] == '#')) {
                        if (text[cursor] == '#') {
                            while (cursor < endOffset && text[cursor] != '\n') cursor++
                        } else cursor++
                    }
                    if (cursor < endOffset && text[cursor] == '{') {
                        val braceEnd = findMatchingDelim(text, cursor, '{', '}')
                        val childPath = if (parentPath.isEmpty()) "/$name" else "$parentPath/$name"
                        val (childDirect, subChildren) = parseBlockChildren(cursor + 1, braceEnd, childPath)
                        children += UsdaPrim(spec, type, name, childPath, meta, childDirect, subChildren)
                        p = if (braceEnd < endOffset) braceEnd + 1 else endOffset
                        continue
                    }
                }
                // Otherwise copy until end of statement/line (skipping quoted strings so keywords inside strings aren't mistaken)
                if (c == '"') {
                    val qEnd = findClosingQuote(text, p)
                    directSb.append(text, p, qEnd + 1)
                    p = qEnd + 1
                } else {
                    directSb.append(c)
                    p++
                }
            }
            return directSb.toString() to children
        }

        val (_, roots) = parseBlockChildren(i, len, "")
        return stageMeta to roots
    }

    private fun findClosingQuote(text: String, startQuote: Int): Int {
        var idx = startQuote + 1
        while (idx < text.length) {
            val ch = text[idx]
            if (ch == '\\') {
                idx += 2
                continue
            }
            if (ch == '"') return idx
            idx++
        }
        return text.lastIndex
    }

    private fun findMatchingDelim(text: String, openIdx: Int, openCh: Char, closeCh: Char): Int {
        var depth = 0
        var idx = openIdx
        while (idx < text.length) {
            val ch = text[idx]
            when (ch) {
                '"' -> idx = findClosingQuote(text, idx)
                '#' -> while (idx < text.length && text[idx] != '\n') idx++
                openCh -> depth++
                closeCh -> {
                    depth--
                    if (depth == 0) return idx
                }
            }
            idx++
        }
        return text.length
    }

    private fun flattenPrims(roots: List<UsdaPrim>): List<UsdaPrim> {
        val out = ArrayList<UsdaPrim>()
        fun walk(p: UsdaPrim) {
            out += p
            p.children.forEach { walk(it) }
        }
        roots.forEach { walk(it) }
        return out
    }

    private fun extractUsdaArrayField(section: String, field: String): String {
        val rx = Regex("""\b${Regex.escape(field)}\s*=\s*\[""")
        val m = rx.find(section) ?: return ""
        val lb = m.range.last
        val rb = section.indexOf(']', lb)
        return if (rb > lb) section.substring(lb + 1, rb) else ""
    }

    private fun extractScalarFloat(section: String, field: String): Float? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\s*=\s*([-+0-9.eE]+)""")
        return rx.find(section)?.groupValues?.getOrNull(1)?.toFloatOrNull()
    }

    private fun extractScalarString(section: String, field: String): String? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\s*=\s*"([^"]*)"""")
        return rx.find(section)?.groupValues?.getOrNull(1)
    }

    private fun extractAssetRef(section: String, field: String): String? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\s*=\s*@([^@]+)@""")
        return rx.find(section)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractConnectionShaderPath(section: String, field: String): String? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\.connect\s*=\s*<([^>]+)>""")
        val raw = rx.find(section)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return raw.substringBeforeLast('.')
    }

    private fun extractRelTarget(section: String, field: String): String? {
        val rx = Regex("""\brel\s+${Regex.escape(field)}\s*=\s*<([^>]+)>""")
        return rx.find(section)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractTuple3(section: String, field: String): FloatArray? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\s*=\s*\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        val m = rx.find(section) ?: return null
        return floatArrayOf(
            m.groupValues[1].toFloatOrNull() ?: 0f,
            m.groupValues[2].toFloatOrNull() ?: 0f,
            m.groupValues[3].toFloatOrNull() ?: 0f
        )
    }

    private fun extractTuple4(section: String, field: String): FloatArray? {
        val rx = Regex("""(?<![.\w])${Regex.escape(field)}\s*=\s*\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        val m = rx.find(section) ?: return null
        return floatArrayOf(
            m.groupValues[1].toFloatOrNull() ?: 1f,
            m.groupValues[2].toFloatOrNull() ?: 1f,
            m.groupValues[3].toFloatOrNull() ?: 1f,
            m.groupValues[4].toFloatOrNull() ?: 1f
        )
    }

    private fun parseXformTimeSamples3(section: String, propName: String, fps: Float): Pair<FloatArray, FloatArray>? {
        val header = Regex("""(?<![.\w])${Regex.escape(propName)}\.timeSamples\s*=\s*\{""").find(section) ?: return null
        val start = header.range.last
        val end = findMatchingDelim(section, start, '{', '}')
        if (end <= start) return null
        val body = section.substring(start + 1, end)
        val entryRx = Regex("""([-+0-9.eE]+)\s*:\s*\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        val samples = entryRx.findAll(body).mapNotNull { m ->
            val tc = m.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
            val x = m.groupValues[2].toFloatOrNull() ?: 0f
            val y = m.groupValues[3].toFloatOrNull() ?: 0f
            val z = m.groupValues[4].toFloatOrNull() ?: 0f
            (tc / fps) to floatArrayOf(x, y, z)
        }.sortedBy { it.first }.toList()
        if (samples.isEmpty()) return null
        val times = FloatArray(samples.size)
        val vals = FloatArray(samples.size * 3)
        samples.forEachIndexed { idx, (t, v) ->
            times[idx] = t
            vals[idx * 3] = v[0]; vals[idx * 3 + 1] = v[1]; vals[idx * 3 + 2] = v[2]
        }
        return times to vals
    }

    private fun parseSkelAnimationTimeSamples(
        body: String,
        propName: String,
        jointPaths: List<String>,
        jointIdLookup: Map<String, String>,
        fps: Float,
        propertyOut: String,
        isUsdQuatWxyz: Boolean,
        emitTrack: (UniversalKeyframeTrack) -> Unit
    ) {
        val header = Regex("""(?<![.\w])${Regex.escape(propName)}\.timeSamples\s*=\s*\{""").find(body) ?: return
        val start = header.range.last
        val end = findMatchingDelim(body, start, '{', '}')
        if (end <= start) return
        val mapText = body.substring(start + 1, end)
        val timeEntryRx = Regex("""([-+0-9.eE]+)\s*:\s*\[([^\]]*)\]""")
        val compCount = if (isUsdQuatWxyz) 4 else 3
        val numTupleRx = if (isUsdQuatWxyz) {
            Regex("""\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        } else {
            Regex("""\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        }
        val frames = timeEntryRx.findAll(mapText).mapNotNull { m ->
            val tSec = (m.groupValues[1].toFloatOrNull() ?: return@mapNotNull null) / fps
            val tuples = numTupleRx.findAll(m.groupValues[2]).map { tm ->
                if (isUsdQuatWxyz) {
                    val w = tm.groupValues[1].toFloatOrNull() ?: 1f
                    val x = tm.groupValues[2].toFloatOrNull() ?: 0f
                    val y = tm.groupValues[3].toFloatOrNull() ?: 0f
                    val z = tm.groupValues[4].toFloatOrNull() ?: 0f
                    // Convert USD (w,x,y,z) -> UniversalKeyframeTrack (x,y,z,w)
                    floatArrayOf(x, y, z, w)
                } else {
                    floatArrayOf(
                        tm.groupValues[1].toFloatOrNull() ?: 0f,
                        tm.groupValues[2].toFloatOrNull() ?: 0f,
                        tm.groupValues[3].toFloatOrNull() ?: 0f
                    )
                }
            }.toList()
            if (tuples.isEmpty()) null else tSec to tuples
        }.sortedBy { it.first }.toList()
        if (frames.isEmpty()) return

        jointPaths.forEachIndexed { ji, jp ->
            val targetNodeId = jointIdLookup[jp] ?: jointIdLookup[jp.substringAfterLast('/')] ?: return@forEachIndexed
            val times = FloatArray(frames.size)
            val vals = FloatArray(frames.size * compCount)
            frames.forEachIndexed { fi, (t, list) ->
                times[fi] = t
                val arr = list.getOrNull(ji) ?: if (isUsdQuatWxyz) floatArrayOf(0f, 0f, 0f, 1f) else floatArrayOf(0f, 0f, 0f)
                for (c in 0 until compCount) vals[fi * compCount + c] = arr[c]
            }
            emitTrack(UniversalKeyframeTrack(targetNodeId, propertyOut, times, vals, compCount, "LINEAR"))
        }
    }

    private fun normalizePerVertexAttr3(raw: FloatArray, vertexCount: Int, faceVertexIndices: IntArray): FloatArray? {
        if (raw.isEmpty() || vertexCount <= 0) return null
        if (raw.size == vertexCount * 3) return raw
        if (raw.size == faceVertexIndices.size * 3) {
            val acc = FloatArray(vertexCount * 3)
            val counts = IntArray(vertexCount)
            faceVertexIndices.forEachIndexed { fvi, vi ->
                if (vi in 0 until vertexCount) {
                    acc[vi * 3] += raw[fvi * 3]
                    acc[vi * 3 + 1] += raw[fvi * 3 + 1]
                    acc[vi * 3 + 2] += raw[fvi * 3 + 2]
                    counts[vi]++
                }
            }
            for (v in 0 until vertexCount) {
                val c = counts[v]
                if (c > 0) {
                    acc[v * 3] /= c; acc[v * 3 + 1] /= c; acc[v * 3 + 2] /= c
                }
            }
            return acc
        }
        return null
    }

    private fun normalizePerVertexAttr2(raw: FloatArray, vertexCount: Int, faceVertexIndices: IntArray): FloatArray? {
        if (raw.isEmpty() || vertexCount <= 0) return null
        if (raw.size == vertexCount * 2) return raw
        if (raw.size == faceVertexIndices.size * 2) {
            val acc = FloatArray(vertexCount * 2)
            val seen = BooleanArray(vertexCount)
            faceVertexIndices.forEachIndexed { fvi, vi ->
                if (vi in 0 until vertexCount && !seen[vi]) {
                    acc[vi * 2] = raw[fvi * 2]
                    acc[vi * 2 + 1] = raw[fvi * 2 + 1]
                    seen[vi] = true
                }
            }
            return acc
        }
        return null
    }

    private fun lookupSibling(siblings: Map<String, ByteArray>, ref: String): ByteArray? {
        if (siblings.isEmpty()) return null
        siblings[ref]?.let { return it }
        val normalized = ref.replace('\\', '/').trimStart('/')
        siblings[normalized]?.let { return it }
        val base = normalized.substringAfterLast('/')
        return siblings.entries.firstOrNull { (k, _) ->
            val kn = k.replace('\\', '/')
            kn.equals(normalized, ignoreCase = true) ||
                kn.substringAfterLast('/').equals(base, ignoreCase = true)
        }?.value
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private fun sanitizeUsdIdent(raw: String, fallback: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_]"), "_").trim('_')
        return when {
            cleaned.isEmpty() -> fallback
            cleaned[0].isDigit() -> "_$cleaned"
            else -> cleaned
        }
    }

    private fun parseUsdaTuples3(s: String): FloatArray {
        val rx = Regex("""\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        val out = ArrayList<Float>()
        for (m in rx.findAll(s)) {
            out.add(m.groupValues[1].toFloatOrNull() ?: 0f)
            out.add(m.groupValues[2].toFloatOrNull() ?: 0f)
            out.add(m.groupValues[3].toFloatOrNull() ?: 0f)
        }
        return out.toFloatArray()
    }

    private fun parseUsdaTuples2(s: String): FloatArray {
        val rx = Regex("""\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)""")
        val out = ArrayList<Float>()
        for (m in rx.findAll(s)) {
            out.add(m.groupValues[1].toFloatOrNull() ?: 0f)
            out.add(m.groupValues[2].toFloatOrNull() ?: 0f)
        }
        return out.toFloatArray()
    }

    private fun parseUsdaInts(s: String): IntArray {
        val out = ArrayList<Int>()
        for (tok in s.split(Regex("[,\\s]+"))) tok.toIntOrNull()?.let { out.add(it) }
        return out.toIntArray()
    }

    private fun buildPointHullProxy(pts: FloatArray, name: String): UniversalMesh {
        if (pts.size < 6) return createInspectionBoundsBox(1.2f, name)
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 2 < pts.size) {
            if (pts[i] < minX) minX = pts[i]; if (pts[i + 1] < minY) minY = pts[i + 1]; if (pts[i + 2] < minZ) minZ = pts[i + 2]
            if (pts[i] > maxX) maxX = pts[i]; if (pts[i + 1] > maxY) maxY = pts[i + 1]; if (pts[i + 2] > maxZ) maxZ = pts[i + 2]
            i += 3
        }
        val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        val hx = ((maxX - minX) * 0.5f).coerceAtLeast(0.4f)
        val hy = ((maxY - minY) * 0.5f).coerceAtLeast(0.4f)
        val hz = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.4f)
        return createBox(name, cx - hx, cx + hx, cy - hy, cy + hy, cz - hz, cz + hz)
    }

    private fun createInspectionBoundsBox(half: Float, name: String): UniversalMesh =
        createBox(name, -half, half, -half, half, -half, half)

    private fun createBox(name: String, x0: Float, x1: Float, y0: Float, y1: Float, z0: Float, z1: Float): UniversalMesh {
        val v = floatArrayOf(
            x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1,
            x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0
        )
        val idx = intArrayOf(
            0, 1, 2, 0, 2, 3, 5, 4, 7, 5, 7, 6, 4, 0, 3, 4, 3, 7,
            1, 5, 6, 1, 6, 2, 3, 2, 6, 3, 6, 7, 4, 5, 1, 4, 1, 0
        )
        return UniversalMesh("cad_proxy", name, v, indices = idx, doubleSided = true)
    }
}
