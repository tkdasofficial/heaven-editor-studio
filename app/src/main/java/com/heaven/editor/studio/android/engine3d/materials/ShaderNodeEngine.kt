package com.heaven.editor.studio.android.engine3d.materials

import com.heaven.editor.studio.android.domain.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.*

/**
 * Phase 5 Shader & Material Node Graph Engine.
 * Supports all 25 ShaderNodeType nodes: DAG editing (create, delete, duplicate, select,
 * move, connect with cycle check, disconnect, group, parameter edit, search, auto-layout),
 * pure-Kotlin JSON persistence, and pixel-accurate procedural PBR evaluation & preview rendering.
 */
object ShaderNodeEngine {

    enum class SocketDataType { SHADER, COLOR, FLOAT, VECTOR }

    data class SocketSpec(val name: String, val dataType: SocketDataType)

    data class NodeSignature(
        val inputs: List<SocketSpec>,
        val outputs: List<SocketSpec>
    )

    data class EvaluatedShaderSample(
        val baseR: Float = 0.72f,
        val baseG: Float = 0.72f,
        val baseB: Float = 0.72f,
        val metallic: Float = 0.0f,
        val roughness: Float = 0.5f,
        val emissionR: Float = 0f,
        val emissionG: Float = 0f,
        val emissionB: Float = 0f,
        val normalX: Float = 0f,
        val normalY: Float = 0f,
        val normalZ: Float = 1f,
        val alpha: Float = 1f,
        val specular: Float = 0.5f
    )

    private val shaderOut = listOf(SocketSpec("Shader", SocketDataType.SHADER))
    private val colorOut = listOf(SocketSpec("Color", SocketDataType.COLOR), SocketSpec("Alpha", SocketDataType.FLOAT))
    private val floatOut = listOf(SocketSpec("Value", SocketDataType.FLOAT))
    private val vecOut = listOf(SocketSpec("Vector", SocketDataType.VECTOR))

    fun signatureFor(type: ShaderNodeType): NodeSignature = when (type) {
        ShaderNodeType.PRINCIPLED_PBR -> NodeSignature(
            inputs = listOf(
                SocketSpec("Base Color", SocketDataType.COLOR),
                SocketSpec("Metallic", SocketDataType.FLOAT),
                SocketSpec("Roughness", SocketDataType.FLOAT),
                SocketSpec("Emission", SocketDataType.COLOR),
                SocketSpec("Alpha", SocketDataType.FLOAT),
                SocketSpec("Normal", SocketDataType.VECTOR)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.DIFFUSE_BSDF -> NodeSignature(
            inputs = listOf(
                SocketSpec("Color", SocketDataType.COLOR),
                SocketSpec("Roughness", SocketDataType.FLOAT),
                SocketSpec("Normal", SocketDataType.VECTOR)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.GLOSSY_BSDF -> NodeSignature(
            inputs = listOf(
                SocketSpec("Color", SocketDataType.COLOR),
                SocketSpec("Roughness", SocketDataType.FLOAT),
                SocketSpec("Normal", SocketDataType.VECTOR)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.EMISSION_SHADER -> NodeSignature(
            inputs = listOf(
                SocketSpec("Color", SocketDataType.COLOR),
                SocketSpec("Strength", SocketDataType.FLOAT)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.TRANSPARENT_BSDF -> NodeSignature(
            inputs = listOf(SocketSpec("Color", SocketDataType.COLOR), SocketSpec("Alpha", SocketDataType.FLOAT)),
            outputs = shaderOut
        )
        ShaderNodeType.MIX_SHADER -> NodeSignature(
            inputs = listOf(
                SocketSpec("Factor", SocketDataType.FLOAT),
                SocketSpec("Shader A", SocketDataType.SHADER),
                SocketSpec("Shader B", SocketDataType.SHADER)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.ADD_SHADER -> NodeSignature(
            inputs = listOf(
                SocketSpec("Shader A", SocketDataType.SHADER),
                SocketSpec("Shader B", SocketDataType.SHADER)
            ),
            outputs = shaderOut
        )
        ShaderNodeType.IMAGE_TEXTURE -> NodeSignature(
            inputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR)),
            outputs = colorOut
        )
        ShaderNodeType.UV_COORDS -> NodeSignature(emptyList(), vecOut)
        ShaderNodeType.GENERATED_COORDS -> NodeSignature(emptyList(), vecOut)
        ShaderNodeType.NORMAL_MAP -> NodeSignature(
            inputs = listOf(SocketSpec("Strength", SocketDataType.FLOAT), SocketSpec("Color", SocketDataType.COLOR)),
            outputs = vecOut
        )
        ShaderNodeType.BUMP -> NodeSignature(
            inputs = listOf(SocketSpec("Strength", SocketDataType.FLOAT), SocketSpec("Height", SocketDataType.FLOAT)),
            outputs = vecOut
        )
        ShaderNodeType.COLOR_RAMP -> NodeSignature(
            inputs = listOf(SocketSpec("Fac", SocketDataType.FLOAT)),
            outputs = colorOut
        )
        ShaderNodeType.RGB_COLOR -> NodeSignature(emptyList(), listOf(SocketSpec("Color", SocketDataType.COLOR)))
        ShaderNodeType.VALUE_SCALAR -> NodeSignature(emptyList(), floatOut)
        ShaderNodeType.MATH -> NodeSignature(
            inputs = listOf(SocketSpec("A", SocketDataType.FLOAT), SocketSpec("B", SocketDataType.FLOAT)),
            outputs = floatOut
        )
        ShaderNodeType.VECTOR_MATH -> NodeSignature(
            inputs = listOf(SocketSpec("A", SocketDataType.VECTOR), SocketSpec("B", SocketDataType.VECTOR)),
            outputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR), SocketSpec("Value", SocketDataType.FLOAT))
        )
        ShaderNodeType.MAPPING -> NodeSignature(
            inputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR)),
            outputs = vecOut
        )
        ShaderNodeType.NOISE_TEXTURE -> NodeSignature(
            inputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR), SocketSpec("Scale", SocketDataType.FLOAT)),
            outputs = listOf(SocketSpec("Fac", SocketDataType.FLOAT), SocketSpec("Color", SocketDataType.COLOR))
        )
        ShaderNodeType.VORONOI_TEXTURE -> NodeSignature(
            inputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR), SocketSpec("Scale", SocketDataType.FLOAT)),
            outputs = listOf(SocketSpec("Distance", SocketDataType.FLOAT), SocketSpec("Color", SocketDataType.COLOR))
        )
        ShaderNodeType.CHECKER_TEXTURE -> NodeSignature(
            inputs = listOf(
                SocketSpec("Vector", SocketDataType.VECTOR),
                SocketSpec("Scale", SocketDataType.FLOAT),
                SocketSpec("Color1", SocketDataType.COLOR),
                SocketSpec("Color2", SocketDataType.COLOR)
            ),
            outputs = listOf(SocketSpec("Color", SocketDataType.COLOR), SocketSpec("Fac", SocketDataType.FLOAT))
        )
        ShaderNodeType.GRADIENT_TEXTURE -> NodeSignature(
            inputs = listOf(SocketSpec("Vector", SocketDataType.VECTOR)),
            outputs = listOf(SocketSpec("Color", SocketDataType.COLOR), SocketSpec("Fac", SocketDataType.FLOAT))
        )
        ShaderNodeType.FRESNEL -> NodeSignature(
            inputs = listOf(SocketSpec("IOR", SocketDataType.FLOAT)),
            outputs = listOf(SocketSpec("Fac", SocketDataType.FLOAT))
        )
        ShaderNodeType.SEPARATE_COLOR -> NodeSignature(
            inputs = listOf(SocketSpec("Color", SocketDataType.COLOR)),
            outputs = listOf(
                SocketSpec("Red", SocketDataType.FLOAT),
                SocketSpec("Green", SocketDataType.FLOAT),
                SocketSpec("Blue", SocketDataType.FLOAT)
            )
        )
        ShaderNodeType.COMBINE_COLOR -> NodeSignature(
            inputs = listOf(
                SocketSpec("Red", SocketDataType.FLOAT),
                SocketSpec("Green", SocketDataType.FLOAT),
                SocketSpec("Blue", SocketDataType.FLOAT)
            ),
            outputs = listOf(SocketSpec("Color", SocketDataType.COLOR))
        )
    }

    fun createDefaultPrincipledGraph(mat: MaterialSlot3D): ShaderNodeGraph {
        val uvNode = ShaderNode(id = "n_uv", type = ShaderNodeType.UV_COORDS, x = 40f, y = 140f)
        val noiseNode = ShaderNode(
            id = "n_noise",
            type = ShaderNodeType.NOISE_TEXTURE,
            x = 250f,
            y = 140f,
            floatParams = mapOf("Scale" to 6.0f, "Detail" to 4.0f)
        )
        val rampNode = ShaderNode(
            id = "n_ramp",
            type = ShaderNodeType.COLOR_RAMP,
            x = 460f,
            y = 140f,
            rampStops = listOf(
                ColorRampStop(0.15f, mat.baseColorArgb),
                ColorRampStop(0.85f, lightenArgb(mat.baseColorArgb, 0.25f))
            )
        )
        val pbrNode = ShaderNode(
            id = "n_pbr",
            type = ShaderNodeType.PRINCIPLED_PBR,
            x = 700f,
            y = 120f,
            isOutputRoot = true,
            floatParams = mapOf(
                "Metallic" to mat.metallic,
                "Roughness" to mat.roughness,
                "Alpha" to mat.alpha
            ),
            colorParams = mapOf(
                "Base Color" to mat.baseColorArgb,
                "Emission" to if (mat.emissionStrength > 0f) mat.emissionArgb else 0xFF000000
            )
        )
        val links = listOf(
            ShaderLink("l_uv_noise", uvNode.id, "Vector", noiseNode.id, "Vector"),
            ShaderLink("l_noise_ramp", noiseNode.id, "Fac", rampNode.id, "Fac"),
            ShaderLink("l_ramp_pbr", rampNode.id, "Color", pbrNode.id, "Base Color")
        )
        return ShaderNodeGraph(
            id = "graph_${mat.id}",
            name = "${mat.name} Shader",
            nodes = listOf(uvNode, noiseNode, rampNode, pbrNode),
            links = links,
            outputNodeId = pbrNode.id
        )
    }

    fun createNode(type: ShaderNodeType, x: Float = 180f, y: Float = 180f): ShaderNode {
        val defaultFloats = when (type) {
            ShaderNodeType.PRINCIPLED_PBR -> mapOf("Metallic" to 0.1f, "Roughness" to 0.45f, "Alpha" to 1.0f)
            ShaderNodeType.DIFFUSE_BSDF -> mapOf("Roughness" to 0.85f)
            ShaderNodeType.GLOSSY_BSDF -> mapOf("Roughness" to 0.12f)
            ShaderNodeType.EMISSION_SHADER -> mapOf("Strength" to 2.0f)
            ShaderNodeType.MIX_SHADER -> mapOf("Factor" to 0.5f)
            ShaderNodeType.NORMAL_MAP -> mapOf("Strength" to 1.0f)
            ShaderNodeType.BUMP -> mapOf("Strength" to 0.6f)
            ShaderNodeType.VALUE_SCALAR -> mapOf("Value" to 0.5f)
            ShaderNodeType.MATH -> mapOf("A" to 0.5f, "B" to 0.5f)
            ShaderNodeType.VECTOR_MATH -> mapOf("Scale" to 1.0f)
            ShaderNodeType.MAPPING -> mapOf("ScaleX" to 1f, "ScaleY" to 1f, "OffsetX" to 0f, "OffsetY" to 0f, "RotDeg" to 0f)
            ShaderNodeType.NOISE_TEXTURE -> mapOf("Scale" to 8.0f, "Detail" to 4.0f)
            ShaderNodeType.VORONOI_TEXTURE -> mapOf("Scale" to 6.0f)
            ShaderNodeType.CHECKER_TEXTURE -> mapOf("Scale" to 8.0f)
            ShaderNodeType.FRESNEL -> mapOf("IOR" to 1.45f)
            else -> emptyMap()
        }
        val defaultColors = when (type) {
            ShaderNodeType.PRINCIPLED_PBR,
            ShaderNodeType.DIFFUSE_BSDF,
            ShaderNodeType.GLOSSY_BSDF,
            ShaderNodeType.RGB_COLOR -> mapOf("Color" to 0xFF38BDF8, "Base Color" to 0xFF38BDF8)
            ShaderNodeType.EMISSION_SHADER -> mapOf("Color" to 0xFF38BDF8)
            ShaderNodeType.CHECKER_TEXTURE -> mapOf("Color1" to 0xFF1E293B, "Color2" to 0xFFE2E8F0)
            else -> emptyMap()
        }
        val defaultStrings = when (type) {
            ShaderNodeType.MATH -> mapOf("op" to ShaderMathOp.MULTIPLY.name)
            ShaderNodeType.VECTOR_MATH -> mapOf("op" to ShaderVectorOp.ADD.name)
            ShaderNodeType.GRADIENT_TEXTURE -> mapOf("mode" to "LINEAR")
            else -> emptyMap()
        }
        return ShaderNode(
            type = type,
            title = type.label,
            x = x,
            y = y,
            isOutputRoot = type == ShaderNodeType.PRINCIPLED_PBR,
            floatParams = defaultFloats,
            colorParams = defaultColors,
            stringParams = defaultStrings
        )
    }

    fun addNode(graph: ShaderNodeGraph, type: ShaderNodeType, x: Float, y: Float): Pair<ShaderNodeGraph, ShaderNode> {
        val node = createNode(type, x, y)
        val outId = graph.outputNodeId ?: if (node.isOutputRoot) node.id else null
        return graph.copy(nodes = graph.nodes + node, outputNodeId = outId) to node
    }

    fun deleteNodes(graph: ShaderNodeGraph, nodeIds: Set<String>): ShaderNodeGraph {
        val remaining = graph.nodes.filterNot { it.id in nodeIds }
        val remainingIds = remaining.map { it.id }.toSet()
        val links = graph.links.filter { it.fromNodeId in remainingIds && it.toNodeId in remainingIds }
        val outId = if (graph.outputNodeId in remainingIds) graph.outputNodeId
        else remaining.firstOrNull { it.isOutputRoot }?.id
        return graph.copy(nodes = remaining, links = links, outputNodeId = outId)
    }

    fun duplicateNodes(graph: ShaderNodeGraph, nodeIds: Set<String>, offsetX: Float = 44f, offsetY: Float = 44f): Pair<ShaderNodeGraph, Set<String>> {
        val toDup = graph.nodes.filter { it.id in nodeIds }
        if (toDup.isEmpty()) return graph to emptySet()
        val idMap = HashMap<String, String>()
        val cloned = toDup.map { src ->
            val nid = "snode_${UUID.randomUUID().toString().take(8)}"
            idMap[src.id] = nid
            src.copy(id = nid, title = "${src.title} Copy", x = src.x + offsetX, y = src.y + offsetY, isOutputRoot = false)
        }
        val clonedLinks = graph.links.mapNotNull { l ->
            val nf = idMap[l.fromNodeId]
            val nt = idMap[l.toNodeId]
            if (nf != null && nt != null) {
                ShaderLink(fromNodeId = nf, fromSocket = l.fromSocket, toNodeId = nt, toSocket = l.toSocket)
            } else null
        }
        return graph.copy(nodes = graph.nodes + cloned, links = graph.links + clonedLinks) to idMap.values.toSet()
    }

    fun moveNode(graph: ShaderNodeGraph, nodeId: String, x: Float, y: Float): ShaderNodeGraph =
        graph.copy(nodes = graph.nodes.map { if (it.id == nodeId) it.copy(x = x, y = y) else it })

    fun connectNodes(
        graph: ShaderNodeGraph,
        fromNodeId: String,
        fromSocket: String,
        toNodeId: String,
        toSocket: String
    ): ShaderNodeGraph {
        if (fromNodeId == toNodeId) return graph
        if (wouldCreateCycle(graph, fromNodeId, toNodeId)) return graph
        val cleaned = graph.links.filterNot { it.toNodeId == toNodeId && it.toSocket == toSocket }
        val link = ShaderLink(fromNodeId = fromNodeId, fromSocket = fromSocket, toNodeId = toNodeId, toSocket = toSocket)
        return graph.copy(links = cleaned + link)
    }

    fun disconnectInput(graph: ShaderNodeGraph, toNodeId: String, toSocket: String): ShaderNodeGraph =
        graph.copy(links = graph.links.filterNot { it.toNodeId == toNodeId && it.toSocket == toSocket })

    fun disconnectLinkById(graph: ShaderNodeGraph, linkId: String): ShaderNodeGraph =
        graph.copy(links = graph.links.filterNot { it.id == linkId })

    fun groupNodes(graph: ShaderNodeGraph, nodeIds: Set<String>, groupName: String): ShaderNodeGraph {
        if (nodeIds.isEmpty()) return graph
        val grp = ShaderNodeGroup("sgrp_${UUID.randomUUID().toString().take(8)}", groupName.ifBlank { "Node Group" })
        return graph.copy(
            groups = graph.groups + grp,
            nodes = graph.nodes.map { if (it.id in nodeIds) it.copy(groupId = grp.id) else it }
        )
    }

    fun autoArrangeNodes(graph: ShaderNodeGraph): ShaderNodeGraph {
        val deps = HashMap<String, MutableList<String>>()
        graph.links.forEach { l -> deps.getOrPut(l.toNodeId) { ArrayList() }.add(l.fromNodeId) }
        val depths = HashMap<String, Int>()
        fun depth(id: String, vis: HashSet<String>): Int {
            depths[id]?.let { return it }
            if (!vis.add(id)) return 0
            val d = (deps[id]?.maxOfOrNull { depth(it, vis) + 1 } ?: 0)
            depths[id] = d
            return d
        }
        graph.nodes.forEach { depth(it.id, HashSet()) }
        val byCol = graph.nodes.groupBy { depths[it.id] ?: 0 }
        val arranged = ArrayList<ShaderNode>(graph.nodes.size)
        byCol.toSortedMap().forEach { (col, list) ->
            list.forEachIndexed { row, node ->
                arranged += node.copy(x = 40f + col * 210f, y = 40f + row * 130f)
            }
        }
        return graph.copy(nodes = arranged)
    }

    fun searchNodeTypes(query: String): List<ShaderNodeType> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return ShaderNodeType.entries
        return ShaderNodeType.entries.filter {
            it.label.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
    }

    private fun wouldCreateCycle(graph: ShaderNodeGraph, fromNodeId: String, toNodeId: String): Boolean {
        val visited = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(fromNodeId)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur == toNodeId) return true
            if (visited.add(cur)) {
                for (l in graph.links) {
                    if (l.toNodeId == cur) stack.addLast(l.fromNodeId)
                }
            }
        }
        return false
    }

    // =========================================================================
    // GRAPH EVALUATION (Compiles DAG into PBR Textures & Live Swatch Preview)
    // =========================================================================

    private data class Vec4Val(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f)

    private const val MAX_INPUT_SOCKETS = 6
    private const val MAX_OUTPUT_SOCKETS = 3
    private const val MAX_PREVIEW_CACHE = 32

    private data class PreviewCacheKey(
        val mat: MaterialSlot3D,
        val textureRevisions: List<Pair<String, Long>>,
        val size: Int
    )

    private val previewCacheLock = Any()
    private val previewCache = object : LinkedHashMap<PreviewCacheKey, IntArray>(MAX_PREVIEW_CACHE + 4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PreviewCacheKey, IntArray>?): Boolean {
            return size > MAX_PREVIEW_CACHE
        }
    }

    fun clearPreviewCache() {
        synchronized(previewCacheLock) {
            previewCache.clear()
        }
    }

    fun previewCacheSize(): Int {
        synchronized(previewCacheLock) {
            return previewCache.size
        }
    }

    internal class PreparedNode(
        val type: ShaderNodeType,
        val scaleX: Float,
        val scaleY: Float,
        val offsetX: Float,
        val offsetY: Float,
        val cosR: Float,
        val sinR: Float,
        val paramScale: Float,
        val paramIor: Float,
        val paramMetallic: Float,
        val paramRoughness: Float,
        val paramAlpha: Float,
        val paramStrength: Float,
        val paramFactor: Float,
        val paramValue: Float,
        val paramA: Float,
        val paramB: Float,
        val vecScale: Float,
        val mathOp: ShaderMathOp,
        val vecOp: ShaderVectorOp,
        val gradIsRadial: Boolean,
        val resolvedTex: TextureAsset?,
        val colR: Float, val colG: Float, val colB: Float, val colA: Float,
        val baseColR: Float, val baseColG: Float, val baseColB: Float, val baseColA: Float,
        val emR: Float, val emG: Float, val emB: Float, val emA: Float,
        val c1R: Float, val c1G: Float, val c1B: Float, val c1A: Float,
        val c2R: Float, val c2G: Float, val c2B: Float, val c2A: Float,
        val rampPos: FloatArray,
        val rampR: FloatArray,
        val rampG: FloatArray,
        val rampB: FloatArray,
        val rampA: FloatArray
    )

    class EvalContext(nodeCount: Int) {
        private val cap = nodeCount.coerceAtLeast(1)
        internal var stamp: Int = 1
        internal val vecStamp = IntArray(cap * MAX_OUTPUT_SOCKETS)
        internal val vecX = FloatArray(cap * MAX_OUTPUT_SOCKETS)
        internal val vecY = FloatArray(cap * MAX_OUTPUT_SOCKETS)
        internal val vecZ = FloatArray(cap * MAX_OUTPUT_SOCKETS)
        internal val vecW = FloatArray(cap * MAX_OUTPUT_SOCKETS)

        internal val shaderStamp = IntArray(cap)
        internal val sBaseR = FloatArray(cap)
        internal val sBaseG = FloatArray(cap)
        internal val sBaseB = FloatArray(cap)
        internal val sMetallic = FloatArray(cap)
        internal val sRoughness = FloatArray(cap)
        internal val sEmR = FloatArray(cap)
        internal val sEmG = FloatArray(cap)
        internal val sEmB = FloatArray(cap)
        internal val sNormX = FloatArray(cap)
        internal val sNormY = FloatArray(cap)
        internal val sNormZ = FloatArray(cap)
        internal val sAlpha = FloatArray(cap)
        internal val sSpecular = FloatArray(cap)

        internal var outX: Float = 0f
        internal var outY: Float = 0f
        internal var outZ: Float = 0f
        internal var outW: Float = 1f

        internal var resBaseR: Float = 0.72f
        internal var resBaseG: Float = 0.72f
        internal var resBaseB: Float = 0.72f
        internal var resMetallic: Float = 0f
        internal var resRoughness: Float = 0.5f
        internal var resEmR: Float = 0f
        internal var resEmG: Float = 0f
        internal var resEmB: Float = 0f
        internal var resNormX: Float = 0f
        internal var resNormY: Float = 0f
        internal var resNormZ: Float = 1f
        internal var resAlpha: Float = 1f
        internal var resSpecular: Float = 0.5f

        internal fun nextPixel(): Int {
            if (stamp >= Int.MAX_VALUE - 2) {
                vecStamp.fill(0)
                shaderStamp.fill(0)
                stamp = 1
            } else {
                stamp++
            }
            return stamp
        }
    }

    class PreparedShaderGraph internal constructor(
        private val nodes: Array<PreparedNode>,
        private val inFromNode: IntArray,
        private val inFromOutSlot: IntArray,
        private val rootNodeIndex: Int
    ) {
        fun createContext(): EvalContext = EvalContext(nodes.size)

        fun evaluatePixel(u: Float, v: Float, ctx: EvalContext = createContext()): EvaluatedShaderSample {
            evaluateInto(u, v, ctx)
            return EvaluatedShaderSample(
                baseR = ctx.resBaseR,
                baseG = ctx.resBaseG,
                baseB = ctx.resBaseB,
                metallic = ctx.resMetallic,
                roughness = ctx.resRoughness,
                emissionR = ctx.resEmR,
                emissionG = ctx.resEmG,
                emissionB = ctx.resEmB,
                normalX = ctx.resNormX,
                normalY = ctx.resNormY,
                normalZ = ctx.resNormZ,
                alpha = ctx.resAlpha,
                specular = ctx.resSpecular
            )
        }

        internal fun evaluateInto(u: Float, v: Float, ctx: EvalContext) {
            if (rootNodeIndex < 0 || rootNodeIndex >= nodes.size) {
                ctx.resBaseR = 0.72f; ctx.resBaseG = 0.72f; ctx.resBaseB = 0.72f
                ctx.resMetallic = 0f; ctx.resRoughness = 0.5f
                ctx.resEmR = 0f; ctx.resEmG = 0f; ctx.resEmB = 0f
                ctx.resNormX = 0f; ctx.resNormY = 0f; ctx.resNormZ = 1f
                ctx.resAlpha = 1f; ctx.resSpecular = 0.5f
                return
            }
            val pxStamp = ctx.nextPixel()
            evalShader(rootNodeIndex, 0, u, v, pxStamp, ctx)
            ctx.resBaseR = ctx.sBaseR[rootNodeIndex]
            ctx.resBaseG = ctx.sBaseG[rootNodeIndex]
            ctx.resBaseB = ctx.sBaseB[rootNodeIndex]
            ctx.resMetallic = ctx.sMetallic[rootNodeIndex]
            ctx.resRoughness = ctx.sRoughness[rootNodeIndex]
            ctx.resEmR = ctx.sEmR[rootNodeIndex]
            ctx.resEmG = ctx.sEmG[rootNodeIndex]
            ctx.resEmB = ctx.sEmB[rootNodeIndex]
            ctx.resNormX = ctx.sNormX[rootNodeIndex]
            ctx.resNormY = ctx.sNormY[rootNodeIndex]
            ctx.resNormZ = ctx.sNormZ[rootNodeIndex]
            ctx.resAlpha = ctx.sAlpha[rootNodeIndex]
            ctx.resSpecular = ctx.sSpecular[rootNodeIndex]
        }

        private fun evalValue(nodeIdx: Int, outSlot: Int, depth: Int, u: Float, v: Float, pxStamp: Int, ctx: EvalContext) {
            if (depth > 24 || nodeIdx < 0 || nodeIdx >= nodes.size) {
                ctx.outX = 0f; ctx.outY = 0f; ctx.outZ = 0f; ctx.outW = 1f
                return
            }
            val safeSlot = outSlot.coerceIn(0, MAX_OUTPUT_SOCKETS - 1)
            val cacheIdx = nodeIdx * MAX_OUTPUT_SOCKETS + safeSlot
            if (ctx.vecStamp[cacheIdx] == pxStamp) {
                ctx.outX = ctx.vecX[cacheIdx]
                ctx.outY = ctx.vecY[cacheIdx]
                ctx.outZ = ctx.vecZ[cacheIdx]
                ctx.outW = ctx.vecW[cacheIdx]
                return
            }

            val node = nodes[nodeIdx]
            val inBase = nodeIdx * MAX_INPUT_SOCKETS
            var rx = 0f; var ry = 0f; var rz = 0f; var rw = 1f

            when (node.type) {
                ShaderNodeType.UV_COORDS -> {
                    rx = u; ry = v; rz = 0f; rw = 1f
                }
                ShaderNodeType.GENERATED_COORDS -> {
                    rx = u * 2f - 1f
                    ry = v * 2f - 1f
                    rz = sin((u + v) * 3.14159f) * 0.5f
                    rw = 1f
                }
                ShaderNodeType.MAPPING -> {
                    val fn = inFromNode[inBase + 0]
                    if (fn >= 0) {
                        evalValue(fn, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                    } else {
                        ctx.outX = u; ctx.outY = v; ctx.outZ = 0f
                    }
                    val vx = ctx.outX; val vy = ctx.outY; val vz = ctx.outZ
                    val crx = vx * node.cosR - vy * node.sinR
                    val cry = vx * node.sinR + vy * node.cosR
                    rx = crx * node.scaleX + node.offsetX
                    ry = cry * node.scaleY + node.offsetY
                    rz = vz
                    rw = 1f
                }
                ShaderNodeType.RGB_COLOR -> {
                    rx = node.colR; ry = node.colG; rz = node.colB; rw = node.colA
                }
                ShaderNodeType.VALUE_SCALAR -> {
                    val f = node.paramValue
                    rx = f; ry = f; rz = f; rw = 1f
                }
                ShaderNodeType.FRESNEL -> {
                    val fn = inFromNode[inBase + 0]
                    val ior = if (fn >= 0) {
                        evalValue(fn, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramIor
                    val clampedIor = ior.coerceAtLeast(1.0f)
                    val dx = (u - 0.5f) * 2f; val dy = (v - 0.5f) * 2f
                    val ndotv = sqrt((1f - (dx * dx + dy * dy).coerceIn(0f, 0.99f)))
                    val f0 = ((1f - clampedIor) / (1f + clampedIor)).let { it * it }
                    val omt = 1f - ndotv
                    val f = (f0 + (1f - f0) * omt * omt * omt * omt * omt).coerceIn(0f, 1f)
                    rx = f; ry = f; rz = f; rw = 1f
                }
                ShaderNodeType.NOISE_TEXTURE -> {
                    val fnVec = inFromNode[inBase + 0]
                    val vx: Float; val vy: Float
                    if (fnVec >= 0) {
                        evalValue(fnVec, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        vx = ctx.outX; vy = ctx.outY
                    } else {
                        vx = u; vy = v
                    }
                    val fnScale = inFromNode[inBase + 1]
                    val scaleRaw = if (fnScale >= 0) {
                        evalValue(fnScale, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramScale
                    val scale = scaleRaw.coerceIn(0.2f, 64f)
                    val n = (MaterialPresetsAndWorkflows.valueNoise2D(vx * scale, vy * scale, 17) * 0.6f +
                        MaterialPresetsAndWorkflows.valueNoise2D(vx * scale * 2.1f, vy * scale * 2.1f, 53) * 0.4f).coerceIn(0f, 1f)
                    if (safeSlot == 1) {
                        rx = n; ry = n * 0.92f; rz = 1f - n * 0.25f; rw = 1f
                    } else {
                        rx = n; ry = n; rz = n; rw = 1f
                    }
                }
                ShaderNodeType.VORONOI_TEXTURE -> {
                    val fnVec = inFromNode[inBase + 0]
                    val vx: Float; val vy: Float
                    if (fnVec >= 0) {
                        evalValue(fnVec, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        vx = ctx.outX; vy = ctx.outY
                    } else {
                        vx = u; vy = v
                    }
                    val fnScale = inFromNode[inBase + 1]
                    val scaleRaw = if (fnScale >= 0) {
                        evalValue(fnScale, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramScale
                    val scale = scaleRaw.coerceIn(0.5f, 64f)
                    val sx = vx * scale; val sy = vy * scale
                    val ix = floor(sx).toInt(); val iy = floor(sy).toInt()
                    var minD = 9f; var bestR = 0.5f; var bestG = 0.5f; var bestB = 0.5f
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val cx = ix + dx; val cy = iy + dy
                            val px = cx + hash2(cx, cy, 1)
                            val py = cy + hash2(cx, cy, 2)
                            val d = hypot(px - sx, py - sy)
                            if (d < minD) {
                                minD = d
                                if (safeSlot == 1) {
                                    bestR = hash2(cx, cy, 3)
                                    bestG = hash2(cx, cy, 4)
                                    bestB = hash2(cx, cy, 5)
                                }
                            }
                        }
                    }
                    if (safeSlot == 1) {
                        rx = bestR; ry = bestG; rz = bestB; rw = 1f
                    } else {
                        val d = minD.coerceIn(0f, 1f)
                        rx = d; ry = d; rz = d; rw = 1f
                    }
                }
                ShaderNodeType.CHECKER_TEXTURE -> {
                    val fnVec = inFromNode[inBase + 0]
                    val vx: Float; val vy: Float
                    if (fnVec >= 0) {
                        evalValue(fnVec, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        vx = ctx.outX; vy = ctx.outY
                    } else {
                        vx = u; vy = v
                    }
                    val fnScale = inFromNode[inBase + 1]
                    val scaleRaw = if (fnScale >= 0) {
                        evalValue(fnScale, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramScale
                    val scale = scaleRaw.coerceIn(1f, 64f)
                    val cx = floor(vx * scale).toInt()
                    val cy = floor(vy * scale).toInt()
                    val even = ((cx + cy) and 1) == 0
                    if (safeSlot == 1) {
                        val f = if (even) 0f else 1f
                        rx = f; ry = f; rz = f; rw = 1f
                    } else if (even) {
                        val fnC1 = inFromNode[inBase + 2]
                        if (fnC1 >= 0) {
                            evalValue(fnC1, inFromOutSlot[inBase + 2], depth + 1, u, v, pxStamp, ctx)
                            rx = ctx.outX; ry = ctx.outY; rz = ctx.outZ; rw = ctx.outW
                        } else {
                            rx = node.c1R; ry = node.c1G; rz = node.c1B; rw = node.c1A
                        }
                    } else {
                        val fnC2 = inFromNode[inBase + 3]
                        if (fnC2 >= 0) {
                            evalValue(fnC2, inFromOutSlot[inBase + 3], depth + 1, u, v, pxStamp, ctx)
                            rx = ctx.outX; ry = ctx.outY; rz = ctx.outZ; rw = ctx.outW
                        } else {
                            rx = node.c2R; ry = node.c2G; rz = node.c2B; rw = node.c2A
                        }
                    }
                }
                ShaderNodeType.GRADIENT_TEXTURE -> {
                    val fnVec = inFromNode[inBase + 0]
                    val vx: Float; val vy: Float
                    if (fnVec >= 0) {
                        evalValue(fnVec, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        vx = ctx.outX; vy = ctx.outY
                    } else {
                        vx = u; vy = v
                    }
                    val f = if (node.gradIsRadial) {
                        (1f - hypot(vx - 0.5f, vy - 0.5f) * 2f).coerceIn(0f, 1f)
                    } else {
                        vx.coerceIn(0f, 1f)
                    }
                    rx = f; ry = f; rz = f; rw = 1f
                }
                ShaderNodeType.IMAGE_TEXTURE -> {
                    val tex = node.resolvedTex
                    if (tex != null) {
                        val fnVec = inFromNode[inBase + 0]
                        val vx: Float; val vy: Float
                        if (fnVec >= 0) {
                            evalValue(fnVec, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                            vx = ctx.outX; vy = ctx.outY
                        } else {
                            vx = u; vy = v
                        }
                        val c = MaterialPresetsAndWorkflows.sampleBilinear(tex, vx, vy)
                        val a = ((c ushr 24) and 0xFF) / 255f
                        if (safeSlot == 1) {
                            rx = a; ry = a; rz = a; rw = 1f
                        } else {
                            rx = ((c ushr 16) and 0xFF) / 255f
                            ry = ((c ushr 8) and 0xFF) / 255f
                            rz = (c and 0xFF) / 255f
                            rw = a
                        }
                    } else {
                        rx = 0.8f; ry = 0.8f; rz = 0.8f; rw = 1f
                    }
                }
                ShaderNodeType.COLOR_RAMP -> {
                    val fnFac = inFromNode[inBase + 0]
                    val fac = if (fnFac >= 0) {
                        evalValue(fnFac, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX.coerceIn(0f, 1f)
                    } else 0.5f
                    val pos = node.rampPos
                    val count = pos.size
                    if (count == 0) {
                        rx = fac; ry = fac; rz = fac; rw = 1f
                    } else if (fac <= pos[0]) {
                        rx = node.rampR[0]; ry = node.rampG[0]; rz = node.rampB[0]; rw = node.rampA[0]
                    } else if (fac >= pos[count - 1]) {
                        val last = count - 1
                        rx = node.rampR[last]; ry = node.rampG[last]; rz = node.rampB[last]; rw = node.rampA[last]
                    } else {
                        var found = false
                        for (si in 0 until count - 1) {
                            val p0 = pos[si]; val p1 = pos[si + 1]
                            if (fac in p0..p1) {
                                val local = ((fac - p0) / (p1 - p0).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
                                rx = node.rampR[si] + (node.rampR[si + 1] - node.rampR[si]) * local
                                ry = node.rampG[si] + (node.rampG[si + 1] - node.rampG[si]) * local
                                rz = node.rampB[si] + (node.rampB[si + 1] - node.rampB[si]) * local
                                rw = node.rampA[si] + (node.rampA[si + 1] - node.rampA[si]) * local
                                found = true
                                break
                            }
                        }
                        if (!found) {
                            val last = count - 1
                            rx = node.rampR[last]; ry = node.rampG[last]; rz = node.rampB[last]; rw = node.rampA[last]
                        }
                    }
                }
                ShaderNodeType.MATH -> {
                    val fnA = inFromNode[inBase + 0]
                    val a = if (fnA >= 0) {
                        evalValue(fnA, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramA
                    val fnB = inFromNode[inBase + 1]
                    val b = if (fnB >= 0) {
                        evalValue(fnB, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        ctx.outX
                    } else node.paramB
                    val vOut = when (node.mathOp) {
                        ShaderMathOp.ADD -> a + b
                        ShaderMathOp.SUBTRACT -> a - b
                        ShaderMathOp.MULTIPLY -> a * b
                        ShaderMathOp.DIVIDE -> if (abs(b) > 1e-5f) a / b else 0f
                        ShaderMathOp.POWER -> abs(a).pow(b)
                        ShaderMathOp.MIN -> minOf(a, b)
                        ShaderMathOp.MAX -> maxOf(a, b)
                        ShaderMathOp.CLAMP -> a.coerceIn(0f, 1f)
                        ShaderMathOp.SMOOTHSTEP -> {
                            val t = a.coerceIn(0f, 1f)
                            t * t * (3f - 2f * t)
                        }
                        ShaderMathOp.INVERT -> 1f - a
                    }
                    rx = vOut; ry = vOut; rz = vOut; rw = 1f
                }
                ShaderNodeType.VECTOR_MATH -> {
                    val fnA = inFromNode[inBase + 0]
                    val ax: Float; val ay: Float; val az: Float
                    if (fnA >= 0) {
                        evalValue(fnA, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        ax = ctx.outX; ay = ctx.outY; az = ctx.outZ
                    } else {
                        ax = 0f; ay = 0f; az = 1f
                    }
                    val fnB = inFromNode[inBase + 1]
                    val bx: Float; val by: Float; val bz: Float
                    if (fnB >= 0) {
                        evalValue(fnB, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        bx = ctx.outX; by = ctx.outY; bz = ctx.outZ
                    } else {
                        bx = 0f; by = 0f; bz = 0f
                    }
                    when (node.vecOp) {
                        ShaderVectorOp.ADD -> { rx = ax + bx; ry = ay + by; rz = az + bz; rw = 1f }
                        ShaderVectorOp.SUBTRACT -> { rx = ax - bx; ry = ay - by; rz = az - bz; rw = 1f }
                        ShaderVectorOp.SCALE -> { val s = node.vecScale; rx = ax * s; ry = ay * s; rz = az * s; rw = 1f }
                        ShaderVectorOp.NORMALIZE -> {
                            val len = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-5f)
                            rx = ax / len; ry = ay / len; rz = az / len; rw = 1f
                        }
                        ShaderVectorOp.DOT -> {
                            val d = ax * bx + ay * by + az * bz
                            rx = d; ry = d; rz = d; rw = 1f
                        }
                        ShaderVectorOp.CROSS -> {
                            rx = ay * bz - az * by
                            ry = az * bx - ax * bz
                            rz = ax * by - ay * bx
                            rw = 1f
                        }
                    }
                }
                ShaderNodeType.SEPARATE_COLOR -> {
                    val fn = inFromNode[inBase + 0]
                    if (fn >= 0) {
                        evalValue(fn, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        val comp = when (safeSlot) {
                            0 -> ctx.outX
                            1 -> ctx.outY
                            else -> ctx.outZ
                        }
                        rx = comp; ry = comp; rz = comp; rw = 1f
                    } else {
                        rx = 1f; ry = 1f; rz = 1f; rw = 1f
                    }
                }
                ShaderNodeType.COMBINE_COLOR -> {
                    val fnR = inFromNode[inBase + 0]
                    val r = if (fnR >= 0) { evalValue(fnR, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); ctx.outX } else 0f
                    val fnG = inFromNode[inBase + 1]
                    val g = if (fnG >= 0) { evalValue(fnG, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else 0f
                    val fnB = inFromNode[inBase + 2]
                    val b = if (fnB >= 0) { evalValue(fnB, inFromOutSlot[inBase + 2], depth + 1, u, v, pxStamp, ctx); ctx.outX } else 0f
                    rx = r; ry = g; rz = b; rw = 1f
                }
                ShaderNodeType.NORMAL_MAP -> {
                    val fnStr = inFromNode[inBase + 0]
                    val str = if (fnStr >= 0) { evalValue(fnStr, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramStrength
                    val fnCol = inFromNode[inBase + 1]
                    val cx: Float; val cy: Float; val cz: Float
                    if (fnCol >= 0) {
                        evalValue(fnCol, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx)
                        cx = ctx.outX; cy = ctx.outY; cz = ctx.outZ
                    } else {
                        cx = 0.5f; cy = 0.5f; cz = 1f
                    }
                    val nx = (cx * 2f - 1f) * str
                    val ny = (cy * 2f - 1f) * str
                    val nz = (cz * 2f - 1f).coerceAtLeast(0.05f)
                    val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    rx = nx / len; ry = ny / len; rz = nz / len; rw = 1f
                }
                ShaderNodeType.BUMP -> {
                    val fnStr = inFromNode[inBase + 0]
                    val str = if (fnStr >= 0) { evalValue(fnStr, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramStrength
                    val fnH = inFromNode[inBase + 1]
                    val h0 = if (fnH >= 0) { evalValue(fnH, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else 0.5f
                    val nx = ((h0 - 0.5f) * 2f * str).coerceIn(-0.8f, 0.8f)
                    val ny = ((0.5f - h0) * 1.5f * str).coerceIn(-0.8f, 0.8f)
                    val nz = sqrt((1f - nx * nx - ny * ny).coerceAtLeast(0.1f))
                    rx = nx; ry = ny; rz = nz; rw = 1f
                }
                else -> {
                    rx = 0.75f; ry = 0.75f; rz = 0.75f; rw = 1f
                }
            }

            ctx.vecStamp[cacheIdx] = pxStamp
            ctx.vecX[cacheIdx] = rx
            ctx.vecY[cacheIdx] = ry
            ctx.vecZ[cacheIdx] = rz
            ctx.vecW[cacheIdx] = rw
            ctx.outX = rx; ctx.outY = ry; ctx.outZ = rz; ctx.outW = rw
        }

        private fun writeDefaultShader(nodeIdx: Int, ctx: EvalContext) {
            ctx.sBaseR[nodeIdx] = 0.72f; ctx.sBaseG[nodeIdx] = 0.72f; ctx.sBaseB[nodeIdx] = 0.72f
            ctx.sMetallic[nodeIdx] = 0f; ctx.sRoughness[nodeIdx] = 0.5f
            ctx.sEmR[nodeIdx] = 0f; ctx.sEmG[nodeIdx] = 0f; ctx.sEmB[nodeIdx] = 0f
            ctx.sNormX[nodeIdx] = 0f; ctx.sNormY[nodeIdx] = 0f; ctx.sNormZ[nodeIdx] = 1f
            ctx.sAlpha[nodeIdx] = 1f; ctx.sSpecular[nodeIdx] = 0.5f
        }

        private fun evalShader(nodeIdx: Int, depth: Int, u: Float, v: Float, pxStamp: Int, ctx: EvalContext) {
            if (nodeIdx < 0 || nodeIdx >= nodes.size) return
            if (depth > 20) {
                writeDefaultShader(nodeIdx, ctx)
                return
            }
            if (ctx.shaderStamp[nodeIdx] == pxStamp) return

            val node = nodes[nodeIdx]
            val inBase = nodeIdx * MAX_INPUT_SOCKETS

            when (node.type) {
                ShaderNodeType.PRINCIPLED_PBR -> {
                    val fnCol = inFromNode[inBase + 0]
                    val colR: Float; val colG: Float; val colB: Float
                    if (fnCol >= 0) {
                        evalValue(fnCol, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx)
                        colR = ctx.outX; colG = ctx.outY; colB = ctx.outZ
                    } else {
                        colR = node.baseColR; colG = node.baseColG; colB = node.baseColB
                    }
                    val fnMet = inFromNode[inBase + 1]
                    val met = if (fnMet >= 0) { evalValue(fnMet, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramMetallic
                    val fnRgh = inFromNode[inBase + 2]
                    val rgh = if (fnRgh >= 0) { evalValue(fnRgh, inFromOutSlot[inBase + 2], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramRoughness
                    val fnEm = inFromNode[inBase + 3]
                    val emR: Float; val emG: Float; val emB: Float
                    if (fnEm >= 0) {
                        evalValue(fnEm, inFromOutSlot[inBase + 3], depth + 1, u, v, pxStamp, ctx)
                        emR = ctx.outX; emG = ctx.outY; emB = ctx.outZ
                    } else {
                        emR = node.emR; emG = node.emG; emB = node.emB
                    }
                    val fnAlp = inFromNode[inBase + 4]
                    val alp = if (fnAlp >= 0) { evalValue(fnAlp, inFromOutSlot[inBase + 4], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramAlpha
                    val fnNorm = inFromNode[inBase + 5]
                    val nx: Float; val ny: Float; val nz: Float
                    if (fnNorm >= 0) {
                        evalValue(fnNorm, inFromOutSlot[inBase + 5], depth + 1, u, v, pxStamp, ctx)
                        nx = ctx.outX; ny = ctx.outY; nz = ctx.outZ
                    } else {
                        nx = 0f; ny = 0f; nz = 1f
                    }
                    ctx.sBaseR[nodeIdx] = colR; ctx.sBaseG[nodeIdx] = colG; ctx.sBaseB[nodeIdx] = colB
                    ctx.sMetallic[nodeIdx] = met.coerceIn(0f, 1f)
                    ctx.sRoughness[nodeIdx] = rgh.coerceIn(0.02f, 1f)
                    ctx.sEmR[nodeIdx] = emR; ctx.sEmG[nodeIdx] = emG; ctx.sEmB[nodeIdx] = emB
                    ctx.sNormX[nodeIdx] = nx; ctx.sNormY[nodeIdx] = ny; ctx.sNormZ[nodeIdx] = nz
                    ctx.sAlpha[nodeIdx] = alp.coerceIn(0f, 1f)
                    ctx.sSpecular[nodeIdx] = 0.5f
                }
                ShaderNodeType.DIFFUSE_BSDF -> {
                    val fnCol = inFromNode[inBase + 0]
                    val colR: Float; val colG: Float; val colB: Float
                    if (fnCol >= 0) { evalValue(fnCol, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); colR = ctx.outX; colG = ctx.outY; colB = ctx.outZ }
                    else { colR = node.colR; colG = node.colG; colB = node.colB }
                    val fnRgh = inFromNode[inBase + 1]
                    val rgh = if (fnRgh >= 0) { evalValue(fnRgh, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramRoughness
                    val fnNorm = inFromNode[inBase + 2]
                    val nx: Float; val ny: Float; val nz: Float
                    if (fnNorm >= 0) { evalValue(fnNorm, inFromOutSlot[inBase + 2], depth + 1, u, v, pxStamp, ctx); nx = ctx.outX; ny = ctx.outY; nz = ctx.outZ }
                    else { nx = 0f; ny = 0f; nz = 1f }
                    ctx.sBaseR[nodeIdx] = colR; ctx.sBaseG[nodeIdx] = colG; ctx.sBaseB[nodeIdx] = colB
                    ctx.sMetallic[nodeIdx] = 0f; ctx.sRoughness[nodeIdx] = rgh.coerceIn(0.1f, 1f)
                    ctx.sEmR[nodeIdx] = 0f; ctx.sEmG[nodeIdx] = 0f; ctx.sEmB[nodeIdx] = 0f
                    ctx.sNormX[nodeIdx] = nx; ctx.sNormY[nodeIdx] = ny; ctx.sNormZ[nodeIdx] = nz
                    ctx.sAlpha[nodeIdx] = 1f; ctx.sSpecular[nodeIdx] = 0.25f
                }
                ShaderNodeType.GLOSSY_BSDF -> {
                    val fnCol = inFromNode[inBase + 0]
                    val colR: Float; val colG: Float; val colB: Float
                    if (fnCol >= 0) { evalValue(fnCol, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); colR = ctx.outX; colG = ctx.outY; colB = ctx.outZ }
                    else { colR = node.colR; colG = node.colG; colB = node.colB }
                    val fnRgh = inFromNode[inBase + 1]
                    val rgh = if (fnRgh >= 0) { evalValue(fnRgh, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramRoughness
                    val fnNorm = inFromNode[inBase + 2]
                    val nx: Float; val ny: Float; val nz: Float
                    if (fnNorm >= 0) { evalValue(fnNorm, inFromOutSlot[inBase + 2], depth + 1, u, v, pxStamp, ctx); nx = ctx.outX; ny = ctx.outY; nz = ctx.outZ }
                    else { nx = 0f; ny = 0f; nz = 1f }
                    ctx.sBaseR[nodeIdx] = colR; ctx.sBaseG[nodeIdx] = colG; ctx.sBaseB[nodeIdx] = colB
                    ctx.sMetallic[nodeIdx] = 0.95f; ctx.sRoughness[nodeIdx] = rgh.coerceIn(0.02f, 1f)
                    ctx.sEmR[nodeIdx] = 0f; ctx.sEmG[nodeIdx] = 0f; ctx.sEmB[nodeIdx] = 0f
                    ctx.sNormX[nodeIdx] = nx; ctx.sNormY[nodeIdx] = ny; ctx.sNormZ[nodeIdx] = nz
                    ctx.sAlpha[nodeIdx] = 1f; ctx.sSpecular[nodeIdx] = 1.0f
                }
                ShaderNodeType.EMISSION_SHADER -> {
                    val fnCol = inFromNode[inBase + 0]
                    val colR: Float; val colG: Float; val colB: Float
                    if (fnCol >= 0) { evalValue(fnCol, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); colR = ctx.outX; colG = ctx.outY; colB = ctx.outZ }
                    else { colR = node.colR; colG = node.colG; colB = node.colB }
                    val fnStr = inFromNode[inBase + 1]
                    val str = (if (fnStr >= 0) { evalValue(fnStr, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramStrength).coerceIn(0f, 10f)
                    ctx.sBaseR[nodeIdx] = colR; ctx.sBaseG[nodeIdx] = colG; ctx.sBaseB[nodeIdx] = colB
                    ctx.sMetallic[nodeIdx] = 0f; ctx.sRoughness[nodeIdx] = 0.4f
                    ctx.sEmR[nodeIdx] = colR * str; ctx.sEmG[nodeIdx] = colG * str; ctx.sEmB[nodeIdx] = colB * str
                    ctx.sNormX[nodeIdx] = 0f; ctx.sNormY[nodeIdx] = 0f; ctx.sNormZ[nodeIdx] = 1f
                    ctx.sAlpha[nodeIdx] = 1f; ctx.sSpecular[nodeIdx] = 0.2f
                }
                ShaderNodeType.TRANSPARENT_BSDF -> {
                    val fnCol = inFromNode[inBase + 0]
                    val colR: Float; val colG: Float; val colB: Float
                    if (fnCol >= 0) { evalValue(fnCol, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); colR = ctx.outX; colG = ctx.outY; colB = ctx.outZ }
                    else { colR = node.colR; colG = node.colG; colB = node.colB }
                    val fnAlp = inFromNode[inBase + 1]
                    val alp = (if (fnAlp >= 0) { evalValue(fnAlp, inFromOutSlot[inBase + 1], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramAlpha).coerceIn(0f, 1f)
                    ctx.sBaseR[nodeIdx] = colR; ctx.sBaseG[nodeIdx] = colG; ctx.sBaseB[nodeIdx] = colB
                    ctx.sMetallic[nodeIdx] = 0f; ctx.sRoughness[nodeIdx] = 0.05f
                    ctx.sEmR[nodeIdx] = 0f; ctx.sEmG[nodeIdx] = 0f; ctx.sEmB[nodeIdx] = 0f
                    ctx.sNormX[nodeIdx] = 0f; ctx.sNormY[nodeIdx] = 0f; ctx.sNormZ[nodeIdx] = 1f
                    ctx.sAlpha[nodeIdx] = alp; ctx.sSpecular[nodeIdx] = 0.8f
                }
                ShaderNodeType.MIX_SHADER -> {
                    val fnFac = inFromNode[inBase + 0]
                    val f = (if (fnFac >= 0) { evalValue(fnFac, inFromOutSlot[inBase + 0], depth + 1, u, v, pxStamp, ctx); ctx.outX } else node.paramFactor).coerceIn(0f, 1f)
                    val fnA = inFromNode[inBase + 1]
                    val aBr: Float; val aBg: Float; val aBb: Float; val aMet: Float; val aRgh: Float
                    val aEr: Float; val aEg: Float; val aEb: Float; val aNx: Float; val aNy: Float; val aNz: Float
                    val aAlp: Float; val aSpec: Float
                    if (fnA >= 0) {
                        evalShader(fnA, depth + 1, u, v, pxStamp, ctx)
                        aBr = ctx.sBaseR[fnA]; aBg = ctx.sBaseG[fnA]; aBb = ctx.sBaseB[fnA]
                        aMet = ctx.sMetallic[fnA]; aRgh = ctx.sRoughness[fnA]
                        aEr = ctx.sEmR[fnA]; aEg = ctx.sEmG[fnA]; aEb = ctx.sEmB[fnA]
                        aNx = ctx.sNormX[fnA]; aNy = ctx.sNormY[fnA]; aNz = ctx.sNormZ[fnA]
                        aAlp = ctx.sAlpha[fnA]; aSpec = ctx.sSpecular[fnA]
                    } else {
                        aBr = 0.72f; aBg = 0.72f; aBb = 0.72f; aMet = 0f; aRgh = 0.5f
                        aEr = 0f; aEg = 0f; aEb = 0f; aNx = 0f; aNy = 0f; aNz = 1f
                        aAlp = 1f; aSpec = 0.5f
                    }
                    val fnB = inFromNode[inBase + 2]
                    val bBr: Float; val bBg: Float; val bBb: Float; val bMet: Float; val bRgh: Float
                    val bEr: Float; val bEg: Float; val bEb: Float; val bNx: Float; val bNy: Float; val bNz: Float
                    val bAlp: Float; val bSpec: Float
                    if (fnB >= 0) {
                        evalShader(fnB, depth + 1, u, v, pxStamp, ctx)
                        bBr = ctx.sBaseR[fnB]; bBg = ctx.sBaseG[fnB]; bBb = ctx.sBaseB[fnB]
                        bMet = ctx.sMetallic[fnB]; bRgh = ctx.sRoughness[fnB]
                        bEr = ctx.sEmR[fnB]; bEg = ctx.sEmG[fnB]; bEb = ctx.sEmB[fnB]
                        bNx = ctx.sNormX[fnB]; bNy = ctx.sNormY[fnB]; bNz = ctx.sNormZ[fnB]
                        bAlp = ctx.sAlpha[fnB]; bSpec = ctx.sSpecular[fnB]
                    } else {
                        bBr = 0.72f; bBg = 0.72f; bBb = 0.72f; bMet = 0f; bRgh = 0.5f
                        bEr = 0f; bEg = 0f; bEb = 0f; bNx = 0f; bNy = 0f; bNz = 1f
                        bAlp = 1f; bSpec = 0.5f
                    }
                    ctx.sBaseR[nodeIdx] = aBr + (bBr - aBr) * f
                    ctx.sBaseG[nodeIdx] = aBg + (bBg - aBg) * f
                    ctx.sBaseB[nodeIdx] = aBb + (bBb - aBb) * f
                    ctx.sMetallic[nodeIdx] = aMet + (bMet - aMet) * f
                    ctx.sRoughness[nodeIdx] = aRgh + (bRgh - aRgh) * f
                    ctx.sEmR[nodeIdx] = aEr + (bEr - aEr) * f
                    ctx.sEmG[nodeIdx] = aEg + (bEg - aEg) * f
                    ctx.sEmB[nodeIdx] = aEb + (bEb - aEb) * f
                    ctx.sNormX[nodeIdx] = aNx + (bNx - aNx) * f
                    ctx.sNormY[nodeIdx] = aNy + (bNy - aNy) * f
                    ctx.sNormZ[nodeIdx] = aNz + (bNz - aNz) * f
                    ctx.sAlpha[nodeIdx] = aAlp + (bAlp - aAlp) * f
                    ctx.sSpecular[nodeIdx] = aSpec + (bSpec - aSpec) * f
                }
                ShaderNodeType.ADD_SHADER -> {
                    val fnA = inFromNode[inBase + 0]
                    val aBr: Float; val aBg: Float; val aBb: Float; val aMet: Float; val aRgh: Float
                    val aEr: Float; val aEg: Float; val aEb: Float; val aNx: Float; val aNy: Float; val aNz: Float
                    val aAlp: Float; val aSpec: Float
                    if (fnA >= 0) {
                        evalShader(fnA, depth + 1, u, v, pxStamp, ctx)
                        aBr = ctx.sBaseR[fnA]; aBg = ctx.sBaseG[fnA]; aBb = ctx.sBaseB[fnA]
                        aMet = ctx.sMetallic[fnA]; aRgh = ctx.sRoughness[fnA]
                        aEr = ctx.sEmR[fnA]; aEg = ctx.sEmG[fnA]; aEb = ctx.sEmB[fnA]
                        aNx = ctx.sNormX[fnA]; aNy = ctx.sNormY[fnA]; aNz = ctx.sNormZ[fnA]
                        aAlp = ctx.sAlpha[fnA]; aSpec = ctx.sSpecular[fnA]
                    } else {
                        aBr = 0.72f; aBg = 0.72f; aBb = 0.72f; aMet = 0f; aRgh = 0.5f
                        aEr = 0f; aEg = 0f; aEb = 0f; aNx = 0f; aNy = 0f; aNz = 1f
                        aAlp = 1f; aSpec = 0.5f
                    }
                    val fnB = inFromNode[inBase + 1]
                    val bBr: Float; val bBg: Float; val bBb: Float; val bMet: Float; val bRgh: Float
                    val bEr: Float; val bEg: Float; val bEb: Float
                    val bAlp: Float; val bSpec: Float
                    if (fnB >= 0) {
                        evalShader(fnB, depth + 1, u, v, pxStamp, ctx)
                        bBr = ctx.sBaseR[fnB]; bBg = ctx.sBaseG[fnB]; bBb = ctx.sBaseB[fnB]
                        bMet = ctx.sMetallic[fnB]; bRgh = ctx.sRoughness[fnB]
                        bEr = ctx.sEmR[fnB]; bEg = ctx.sEmG[fnB]; bEb = ctx.sEmB[fnB]
                        bAlp = ctx.sAlpha[fnB]; bSpec = ctx.sSpecular[fnB]
                    } else {
                        bBr = 0.72f; bBg = 0.72f; bBb = 0.72f; bMet = 0f; bRgh = 0.5f
                        bEr = 0f; bEg = 0f; bEb = 0f
                        bAlp = 1f; bSpec = 0.5f
                    }
                    ctx.sBaseR[nodeIdx] = (aBr + bBr).coerceIn(0f, 1f)
                    ctx.sBaseG[nodeIdx] = (aBg + bBg).coerceIn(0f, 1f)
                    ctx.sBaseB[nodeIdx] = (aBb + bBb).coerceIn(0f, 1f)
                    ctx.sMetallic[nodeIdx] = maxOf(aMet, bMet)
                    ctx.sRoughness[nodeIdx] = (aRgh + bRgh) * 0.5f
                    ctx.sEmR[nodeIdx] = aEr + bEr
                    ctx.sEmG[nodeIdx] = aEg + bEg
                    ctx.sEmB[nodeIdx] = aEb + bEb
                    ctx.sNormX[nodeIdx] = aNx; ctx.sNormY[nodeIdx] = aNy; ctx.sNormZ[nodeIdx] = aNz
                    ctx.sAlpha[nodeIdx] = maxOf(aAlp, bAlp)
                    ctx.sSpecular[nodeIdx] = (aSpec + bSpec).coerceIn(0f, 1f)
                }
                else -> writeDefaultShader(nodeIdx, ctx)
            }
            ctx.shaderStamp[nodeIdx] = pxStamp
        }
    }

    private fun inputSocketSlot(type: ShaderNodeType, socketName: String): Int = when (type) {
        ShaderNodeType.PRINCIPLED_PBR -> when (socketName) {
            "Base Color" -> 0; "Metallic" -> 1; "Roughness" -> 2; "Emission" -> 3; "Alpha" -> 4; "Normal" -> 5; else -> -1
        }
        ShaderNodeType.DIFFUSE_BSDF, ShaderNodeType.GLOSSY_BSDF -> when (socketName) {
            "Color" -> 0; "Roughness" -> 1; "Normal" -> 2; else -> -1
        }
        ShaderNodeType.EMISSION_SHADER -> when (socketName) { "Color" -> 0; "Strength" -> 1; else -> -1 }
        ShaderNodeType.TRANSPARENT_BSDF -> when (socketName) { "Color" -> 0; "Alpha" -> 1; else -> -1 }
        ShaderNodeType.MIX_SHADER -> when (socketName) { "Factor" -> 0; "Shader A" -> 1; "Shader B" -> 2; else -> -1 }
        ShaderNodeType.ADD_SHADER -> when (socketName) { "Shader A" -> 0; "Shader B" -> 1; else -> -1 }
        ShaderNodeType.IMAGE_TEXTURE, ShaderNodeType.MAPPING, ShaderNodeType.GRADIENT_TEXTURE -> if (socketName == "Vector") 0 else -1
        ShaderNodeType.NOISE_TEXTURE, ShaderNodeType.VORONOI_TEXTURE -> when (socketName) { "Vector" -> 0; "Scale" -> 1; else -> -1 }
        ShaderNodeType.CHECKER_TEXTURE -> when (socketName) { "Vector" -> 0; "Scale" -> 1; "Color1" -> 2; "Color2" -> 3; else -> -1 }
        ShaderNodeType.FRESNEL -> if (socketName == "IOR") 0 else -1
        ShaderNodeType.COLOR_RAMP -> if (socketName == "Fac") 0 else -1
        ShaderNodeType.MATH, ShaderNodeType.VECTOR_MATH -> when (socketName) { "A" -> 0; "B" -> 1; else -> -1 }
        ShaderNodeType.SEPARATE_COLOR -> if (socketName == "Color") 0 else -1
        ShaderNodeType.COMBINE_COLOR -> when (socketName) { "Red" -> 0; "Green" -> 1; "Blue" -> 2; else -> -1 }
        ShaderNodeType.NORMAL_MAP -> when (socketName) { "Strength" -> 0; "Color" -> 1; else -> -1 }
        ShaderNodeType.BUMP -> when (socketName) { "Strength" -> 0; "Height" -> 1; else -> -1 }
        ShaderNodeType.UV_COORDS, ShaderNodeType.GENERATED_COORDS, ShaderNodeType.RGB_COLOR, ShaderNodeType.VALUE_SCALAR -> -1
    }

    private fun outputSocketSlot(type: ShaderNodeType, socketName: String): Int = when (type) {
        ShaderNodeType.IMAGE_TEXTURE -> if (socketName == "Alpha") 1 else 0
        ShaderNodeType.NOISE_TEXTURE, ShaderNodeType.VORONOI_TEXTURE -> if (socketName == "Color") 1 else 0
        ShaderNodeType.CHECKER_TEXTURE -> if (socketName == "Fac") 1 else 0
        ShaderNodeType.SEPARATE_COLOR -> when (socketName) { "Red" -> 0; "Green" -> 1; else -> 2 }
        else -> 0
    }

    fun prepareGraph(
        graph: ShaderNodeGraph,
        texturesById: Map<String, TextureAsset>
    ): PreparedShaderGraph {
        val count = graph.nodes.size
        val idToIndex = HashMap<String, Int>(count * 2)
        val prepared = Array(count) { i ->
            val n = graph.nodes[i]
            idToIndex[n.id] = i
            val colFallback = when (n.type) {
                ShaderNodeType.EMISSION_SHADER -> 0xFF38BDF8L
                ShaderNodeType.TRANSPARENT_BSDF -> 0xFFFFFFFFL
                ShaderNodeType.GLOSSY_BSDF -> 0xFFE5E7EBL
                ShaderNodeType.DIFFUSE_BSDF -> 0xFFB8B8B8L
                else -> 0xFF38BDF8L
            }
            val colV = colorArgbToVec4(n.colorParams["Color"] ?: colFallback)
            val baseColV = colorArgbToVec4(n.colorParams["Base Color"] ?: 0xFFB8B8B8L)
            val emV = colorArgbToVec4(n.colorParams["Emission"] ?: 0xFF000000L)
            val c1V = colorArgbToVec4(n.colorParams["Color1"] ?: 0xFF1E293BL)
            val c2V = colorArgbToVec4(n.colorParams["Color2"] ?: 0xFFE2E8F0L)
            val rad = Math.toRadians((n.floatParams["RotDeg"] ?: 0f).toDouble())
            val sortedStops = if (n.type == ShaderNodeType.COLOR_RAMP && n.rampStops.isNotEmpty()) {
                n.rampStops.sortedBy { it.position }
            } else emptyList()
            val stopCount = sortedStops.size
            val rampPos = FloatArray(stopCount)
            val rampR = FloatArray(stopCount)
            val rampG = FloatArray(stopCount)
            val rampB = FloatArray(stopCount)
            val rampA = FloatArray(stopCount)
            for (si in 0 until stopCount) {
                val st = sortedStops[si]
                val cv = colorArgbToVec4(st.colorArgb)
                rampPos[si] = st.position
                rampR[si] = cv.x; rampG[si] = cv.y; rampB[si] = cv.z; rampA[si] = cv.w
            }
            PreparedNode(
                type = n.type,
                scaleX = n.floatParams["ScaleX"] ?: 1f,
                scaleY = n.floatParams["ScaleY"] ?: 1f,
                offsetX = n.floatParams["OffsetX"] ?: 0f,
                offsetY = n.floatParams["OffsetY"] ?: 0f,
                cosR = cos(rad).toFloat(),
                sinR = sin(rad).toFloat(),
                paramScale = n.floatParams["Scale"] ?: if (n.type == ShaderNodeType.CHECKER_TEXTURE) 8f else 6f,
                paramIor = n.floatParams["IOR"] ?: 1.45f,
                paramMetallic = n.floatParams["Metallic"] ?: 0.1f,
                paramRoughness = n.floatParams["Roughness"] ?: when (n.type) {
                    ShaderNodeType.DIFFUSE_BSDF -> 0.85f
                    ShaderNodeType.GLOSSY_BSDF -> 0.1f
                    else -> 0.5f
                },
                paramAlpha = n.floatParams["Alpha"] ?: if (n.type == ShaderNodeType.TRANSPARENT_BSDF) 0.25f else 1f,
                paramStrength = n.floatParams["Strength"] ?: when (n.type) {
                    ShaderNodeType.EMISSION_SHADER -> 2f
                    ShaderNodeType.NORMAL_MAP -> 1f
                    else -> 0.5f
                },
                paramFactor = n.floatParams["Factor"] ?: 0.5f,
                paramValue = n.floatParams["Value"] ?: 0.5f,
                paramA = n.floatParams["A"] ?: 0.5f,
                paramB = n.floatParams["B"] ?: 0.5f,
                vecScale = n.floatParams["Scale"] ?: 1f,
                mathOp = runCatching { ShaderMathOp.valueOf(n.stringParams["op"] ?: "MULTIPLY") }.getOrDefault(ShaderMathOp.MULTIPLY),
                vecOp = runCatching { ShaderVectorOp.valueOf(n.stringParams["op"] ?: "ADD") }.getOrDefault(ShaderVectorOp.ADD),
                gradIsRadial = (n.stringParams["mode"] ?: "LINEAR") == "RADIAL",
                resolvedTex = if (n.type == ShaderNodeType.IMAGE_TEXTURE) n.stringParams["textureId"]?.let { texturesById[it] } else null,
                colR = colV.x, colG = colV.y, colB = colV.z, colA = colV.w,
                baseColR = baseColV.x, baseColG = baseColV.y, baseColB = baseColV.z, baseColA = baseColV.w,
                emR = emV.x, emG = emV.y, emB = emV.z, emA = emV.w,
                c1R = c1V.x, c1G = c1V.y, c1B = c1V.z, c1A = c1V.w,
                c2R = c2V.x, c2G = c2V.y, c2B = c2V.z, c2A = c2V.w,
                rampPos = rampPos, rampR = rampR, rampG = rampG, rampB = rampB, rampA = rampA
            )
        }

        val inFromNode = IntArray(count * MAX_INPUT_SOCKETS) { -1 }
        val inFromOutSlot = IntArray(count * MAX_INPUT_SOCKETS)
        for (l in graph.links) {
            val toIdx = idToIndex[l.toNodeId] ?: continue
            val fromIdx = idToIndex[l.fromNodeId] ?: continue
            val slot = inputSocketSlot(prepared[toIdx].type, l.toSocket)
            if (slot in 0 until MAX_INPUT_SOCKETS) {
                val flat = toIdx * MAX_INPUT_SOCKETS + slot
                inFromNode[flat] = fromIdx
                inFromOutSlot[flat] = outputSocketSlot(prepared[fromIdx].type, l.fromSocket)
            }
        }

        val rootIdx = graph.outputNodeId?.let { idToIndex[it] }
            ?: graph.nodes.indexOfFirst {
                it.isOutputRoot ||
                    it.type == ShaderNodeType.PRINCIPLED_PBR ||
                    it.type == ShaderNodeType.MIX_SHADER ||
                    it.type == ShaderNodeType.ADD_SHADER ||
                    it.type == ShaderNodeType.DIFFUSE_BSDF ||
                    it.type == ShaderNodeType.GLOSSY_BSDF ||
                    it.type == ShaderNodeType.EMISSION_SHADER
            }
        return PreparedShaderGraph(prepared, inFromNode, inFromOutSlot, rootIdx)
    }

    fun evaluatePixel(
        graph: ShaderNodeGraph,
        texturesById: Map<String, TextureAsset>,
        u: Float,
        v: Float
    ): EvaluatedShaderSample = prepareGraph(graph, texturesById).evaluatePixel(u, v)

    /**
     * Compiles a ShaderNodeGraph into physical TextureAssets (BaseColor, Normal, Roughness, Metallic)
     * that can be uploaded directly to OpenGL ES 3.0 textures or exported to glTF/OBJ!
     */
    fun compileGraphToPbrTextures(
        graph: ShaderNodeGraph,
        texturesById: Map<String, TextureAsset>,
        resolution: Int = 128
    ): Map<TextureMapChannel, TextureAsset> {
        val n = resolution * resolution
        val basePx = IntArray(n)
        val normPx = IntArray(n)
        val roughPx = IntArray(n)
        val metalPx = IntArray(n)
        val prepared = prepareGraph(graph, texturesById)
        val ctx = prepared.createContext()
        val invRes = 1f / resolution
        for (y in 0 until resolution) {
            val v = (y + 0.5f) * invRes
            val rowOff = y * resolution
            for (x in 0 until resolution) {
                val u = (x + 0.5f) * invRes
                prepared.evaluateInto(u, v, ctx)
                val idx = rowOff + x
                basePx[idx] = MaterialPresetsAndWorkflows.argbFromFloats(ctx.resBaseR, ctx.resBaseG, ctx.resBaseB, ctx.resAlpha)
                normPx[idx] = MaterialPresetsAndWorkflows.argbFromFloats(
                    ctx.resNormX * 0.5f + 0.5f,
                    ctx.resNormY * 0.5f + 0.5f,
                    ctx.resNormZ * 0.5f + 0.5f,
                    1f
                )
                roughPx[idx] = MaterialPresetsAndWorkflows.argbFromFloats(ctx.resRoughness, ctx.resRoughness, ctx.resRoughness, 1f)
                metalPx[idx] = MaterialPresetsAndWorkflows.argbFromFloats(ctx.resMetallic, ctx.resMetallic, ctx.resMetallic, 1f)
            }
        }
        fun wrap(ch: TextureMapChannel, px: IntArray) = TextureAsset(
            id = "tex_ng_${graph.id}_${ch.name}",
            name = "${graph.name}_${ch.shortLabel}",
            width = resolution,
            height = resolution,
            channelHint = ch,
            colorSpace = if (ch.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB,
            purpose = TextureAssetPurpose.BAKED,
            flattenedArgb = px,
            layers = listOf(TextureLayer(name = ch.label, width = resolution, height = resolution, pixelsArgb = px))
        )
        return mapOf(
            TextureMapChannel.BASE_COLOR to wrap(TextureMapChannel.BASE_COLOR, basePx),
            TextureMapChannel.NORMAL to wrap(TextureMapChannel.NORMAL, normPx),
            TextureMapChannel.ROUGHNESS to wrap(TextureMapChannel.ROUGHNESS, roughPx),
            TextureMapChannel.METALLIC to wrap(TextureMapChannel.METALLIC, metalPx)
        )
    }

    /**
     * Renders a compact live PBR Material Sphere swatch (ARGB IntArray) for UI preview cards.
     * Uses a bounded LRU cache keyed on material properties + referenced texture revisions.
     */
    fun renderMaterialPreviewSphere(
        mat: MaterialSlot3D,
        texturesById: Map<String, TextureAsset>,
        size: Int = 80
    ): IntArray {
        val referencedIds = HashSet<String>(8)
        mat.textureBindings.values.forEach { referencedIds += it.textureId }
        val useGraph = mat.useShaderGraph && mat.shaderGraph != null
        if (useGraph) {
            mat.shaderGraph!!.nodes.forEach { n ->
                if (n.type == ShaderNodeType.IMAGE_TEXTURE) {
                    n.stringParams["textureId"]?.let { referencedIds += it }
                }
            }
        }
        val revPairs = if (referencedIds.isEmpty()) {
            emptyList()
        } else {
            referencedIds.sorted().map { id -> id to (texturesById[id]?.revision ?: -1L) }
        }
        val cacheKey = PreviewCacheKey(mat, revPairs, size)
        synchronized(previewCacheLock) {
            previewCache[cacheKey]?.let { return it.copyOf() }
        }

        val out = IntArray(size * size)
        val preparedGraph = if (useGraph) prepareGraph(mat.shaderGraph!!, texturesById) else null
        val graphCtx = preparedGraph?.createContext()
        val baseTex = mat.textureIdFor(TextureMapChannel.BASE_COLOR)?.let { texturesById[it] }
        val roughTex = mat.textureIdFor(TextureMapChannel.ROUGHNESS)?.let { texturesById[it] }
        val metalTex = mat.textureIdFor(TextureMapChannel.METALLIC)?.let { texturesById[it] }
        val emVec = colorArgbToVec4(mat.emissionArgb)
        val fallbackBc = mat.baseColorArgb.toInt()
        val fallbackBaseR = ((fallbackBc ushr 16) and 0xFF) / 255f
        val fallbackBaseG = ((fallbackBc ushr 8) and 0xFF) / 255f
        val fallbackBaseB = (fallbackBc and 0xFF) / 255f
        val fallbackEmR = emVec.x * mat.emissionStrength
        val fallbackEmG = emVec.y * mat.emissionStrength
        val fallbackEmB = emVec.z * mat.emissionStrength

        val lx = 0.52f; val ly = -0.62f; val lz = 0.58f
        val lLen = sqrt(lx * lx + ly * ly + lz * lz)
        val lnx = lx / lLen; val lny = ly / lLen; val lnz = lz / lLen
        val hx = lnx; val hy = lny; val hz = (lnz + 1f)
        val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1e-5f)
        val hnx = hx / hLen; val hny = hy / hLen; val hnz = hz / hLen
        val invTwoPi = 1f / (2f * PI.toFloat())
        val invPi = 1f / PI.toFloat()
        val invSize = 1f / size

        for (py in 0 until size) {
            val nyS = (py + 0.5f) * invSize * 2f - 1f
            val rowOff = py * size
            for (px in 0 until size) {
                val nxS = (px + 0.5f) * invSize * 2f - 1f
                val r2 = nxS * nxS + nyS * nyS
                if (r2 > 0.94f) {
                    val checker = ((px / 8 + py / 8) and 1) == 0
                    out[rowOff + px] = if (checker) 0xFF262626.toInt() else 0xFF333333.toInt()
                    continue
                }
                val nzS = sqrt((1f - r2).coerceAtLeast(0.001f))
                val u = 0.5f + atan2(nxS, nzS) * invTwoPi
                val v = 0.5f - asin(nyS.coerceIn(-1f, 1f)) * invPi

                val sBaseR: Float
                val sBaseG: Float
                val sBaseB: Float
                val sMet: Float
                val sRgh: Float
                val sEmR: Float
                val sEmG: Float
                val sEmB: Float
                if (preparedGraph != null && graphCtx != null) {
                    preparedGraph.evaluateInto(u, v, graphCtx)
                    sBaseR = graphCtx.resBaseR; sBaseG = graphCtx.resBaseG; sBaseB = graphCtx.resBaseB
                    sMet = graphCtx.resMetallic; sRgh = graphCtx.resRoughness
                    sEmR = graphCtx.resEmR; sEmG = graphCtx.resEmG; sEmB = graphCtx.resEmB
                } else {
                    if (baseTex != null) {
                        val bc = MaterialPresetsAndWorkflows.sampleBilinear(baseTex, u, v)
                        sBaseR = ((bc ushr 16) and 0xFF) / 255f
                        sBaseG = ((bc ushr 8) and 0xFF) / 255f
                        sBaseB = (bc and 0xFF) / 255f
                    } else {
                        sBaseR = fallbackBaseR; sBaseG = fallbackBaseG; sBaseB = fallbackBaseB
                    }
                    sRgh = if (roughTex != null) ((MaterialPresetsAndWorkflows.sampleBilinear(roughTex, u, v) ushr 16) and 0xFF) / 255f else mat.roughness
                    sMet = if (metalTex != null) ((MaterialPresetsAndWorkflows.sampleBilinear(metalTex, u, v) ushr 16) and 0xFF) / 255f else mat.metallic
                    sEmR = fallbackEmR; sEmG = fallbackEmG; sEmB = fallbackEmB
                }

                val ndotl = maxOf(0f, nxS * lnx + nyS * lny + nzS * lnz)
                val ndoth = maxOf(0f, nxS * hnx + nyS * hny + nzS * hnz)
                val specPow = (1f - sRgh.coerceIn(0.03f, 0.98f)).let { 4f + it * it * 140f }
                val omz = 1f - nzS
                val omz4 = omz * omz * omz * omz
                val fresnel = 0.04f + (1f - 0.04f) * omz4
                val spec = ndoth.pow(specPow) * (fresnel + sMet * 0.85f) * 1.4f
                val coatSpec = if (mat.clearcoat > 0.01f) ndoth.pow(180f) * mat.clearcoat * 1.1f else 0f

                val diffWeight = (1f - sMet) * (1f - mat.transmission * 0.7f)
                val diffTerm = (0.18f + ndotl * 0.85f) * diffWeight
                val specMix = (1f - sMet)
                val litR = sBaseR * diffTerm + (sBaseR * sMet + specMix) * spec + coatSpec + sEmR
                val litG = sBaseG * diffTerm + (sBaseG * sMet + specMix) * spec + coatSpec + sEmG
                val litB = sBaseB * diffTerm + (sBaseB * sMet + specMix) * spec + coatSpec + sEmB

                out[rowOff + px] = MaterialPresetsAndWorkflows.argbFromFloats(
                    litR / (1f + litR),
                    litG / (1f + litG),
                    litB / (1f + litB),
                    1f
                )
            }
        }
        synchronized(previewCacheLock) {
            previewCache[cacheKey] = out.copyOf()
        }
        return out
    }

    private fun evalVoronoi2D(x: Float, y: Float): Pair<Float, Vec4Val> {
        val ix = floor(x).toInt(); val iy = floor(y).toInt()
        var minD = 9f; var bestR = 0.5f; var bestG = 0.5f; var bestB = 0.5f
        for (dy in -1..1) {
            for (dx in -1..1) {
                val cx = ix + dx; val cy = iy + dy
                val px = cx + hash2(cx, cy, 1)
                val py = cy + hash2(cx, cy, 2)
                val d = hypot(px - x, py - y)
                if (d < minD) {
                    minD = d
                    bestR = hash2(cx, cy, 3)
                    bestG = hash2(cx, cy, 4)
                    bestB = hash2(cx, cy, 5)
                }
            }
        }
        return minD.coerceIn(0f, 1f) to Vec4Val(bestR, bestG, bestB, 1f)
    }

    private fun hash2(ix: Int, iy: Int, salt: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + salt * 1597334677
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) ushr 8) / 16777215f
    }

    private fun sampleColorRamp(stops: List<ColorRampStop>, t: Float): Vec4Val {
        if (stops.isEmpty()) return Vec4Val(t, t, t, 1f)
        val sorted = stops.sortedBy { it.position }
        if (t <= sorted.first().position) return colorArgbToVec4(sorted.first().colorArgb)
        if (t >= sorted.last().position) return colorArgbToVec4(sorted.last().colorArgb)
        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]; val b = sorted[i + 1]
            if (t in a.position..b.position) {
                val local = ((t - a.position) / (b.position - a.position).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
                val ca = colorArgbToVec4(a.colorArgb); val cb = colorArgbToVec4(b.colorArgb)
                return Vec4Val(
                    ca.x + (cb.x - ca.x) * local,
                    ca.y + (cb.y - ca.y) * local,
                    ca.z + (cb.z - ca.z) * local,
                    ca.w + (cb.w - ca.w) * local
                )
            }
        }
        return colorArgbToVec4(sorted.last().colorArgb)
    }

    private fun colorArgbToVec4(argb: Long): Vec4Val = Vec4Val(
        ((argb ushr 16) and 0xFF) / 255f,
        ((argb ushr 8) and 0xFF) / 255f,
        (argb and 0xFF) / 255f,
        ((argb ushr 24) and 0xFF) / 255f
    )

    private fun lightenArgb(argb: Long, factor: Float): Long {
        val c = colorArgbToVec4(argb)
        return MaterialPresetsAndWorkflows.argbFromFloats(
            c.x + (1f - c.x) * factor,
            c.y + (1f - c.y) * factor,
            c.z + (1f - c.z) * factor,
            1f
        ).toLong() and 0xFFFFFFFFL
    }

    // Pure-Kotlin JSON persistence (safe for JVM unit tests + Android)
    private fun Float.finiteD(fallback: Double = 0.0): Double = if (isFinite()) toDouble() else fallback
    private fun JSONObject.optFiniteFloat(key: String, default: Float): Float {
        val v = optDouble(key, default.toDouble())
        return if (v.isFinite()) v.toFloat() else default
    }

    fun encodeGraphJson(g: ShaderNodeGraph): JSONObject = JSONObject().apply {
        put("id", g.id)
        put("name", g.name)
        put("outputNodeId", g.outputNodeId ?: JSONObject.NULL)
        put("groups", JSONArray().apply {
            g.groups.forEach { grp ->
                put(JSONObject().apply {
                    put("id", grp.id); put("name", grp.name); put("colorArgb", grp.colorArgb)
                })
            }
        })
        put("nodes", JSONArray().apply {
            g.nodes.forEach { n ->
                put(JSONObject().apply {
                    put("id", n.id)
                    put("type", n.type.name)
                    put("title", n.title)
                    put("x", n.x.finiteD()); put("y", n.y.finiteD())
                    put("groupId", n.groupId ?: JSONObject.NULL)
                    put("isOutputRoot", n.isOutputRoot)
                    put("floatParams", JSONObject().apply { n.floatParams.forEach { (k, v) -> put(k, v.finiteD()) } })
                    put("colorParams", JSONObject().apply { n.colorParams.forEach { (k, v) -> put(k, v) } })
                    put("stringParams", JSONObject().apply { n.stringParams.forEach { (k, v) -> put(k, v) } })
                    put("rampStops", JSONArray().apply {
                        n.rampStops.forEach { s ->
                            put(JSONObject().apply { put("pos", s.position.finiteD()); put("col", s.colorArgb) })
                        }
                    })
                })
            }
        })
        put("links", JSONArray().apply {
            g.links.forEach { l ->
                put(JSONObject().apply {
                    put("id", l.id)
                    put("fromNodeId", l.fromNodeId); put("fromSocket", l.fromSocket)
                    put("toNodeId", l.toNodeId); put("toSocket", l.toSocket)
                })
            }
        })
    }

    fun decodeGraphJson(obj: JSONObject): ShaderNodeGraph {
        val groupsArr = obj.optJSONArray("groups") ?: JSONArray()
        val groups = (0 until groupsArr.length()).mapNotNull { i ->
            val g = groupsArr.optJSONObject(i) ?: return@mapNotNull null
            ShaderNodeGroup(g.optString("id", "grp_$i"), g.optString("name", "Group"), g.optLong("colorArgb", 0xFF334155))
        }
        val nodesArr = obj.optJSONArray("nodes") ?: JSONArray()
        val nodes = (0 until nodesArr.length()).mapNotNull { i ->
            val n = nodesArr.optJSONObject(i) ?: return@mapNotNull null
            val fp = HashMap<String, Float>()
            n.optJSONObject("floatParams")?.let { o -> o.keys().forEach { k -> fp[k] = o.optFiniteFloat(k, 0.0f) } }
            val cp = HashMap<String, Long>()
            n.optJSONObject("colorParams")?.let { o -> o.keys().forEach { k -> cp[k] = o.optLong(k, 0xFFFFFFFF) } }
            val sp = HashMap<String, String>()
            n.optJSONObject("stringParams")?.let { o -> o.keys().forEach { k -> sp[k] = o.optString(k, "") } }
            val stopsArr = n.optJSONArray("rampStops")
            val stops = if (stopsArr != null) {
                (0 until stopsArr.length()).mapNotNull { j ->
                    val s = stopsArr.optJSONObject(j) ?: return@mapNotNull null
                    ColorRampStop(s.optFiniteFloat("pos", 0.0f), s.optLong("col", 0xFFFFFFFF))
                }
            } else listOf(ColorRampStop(0f, 0xFF000000), ColorRampStop(1f, 0xFFFFFFFF))
            val grpStr = n.optString("groupId", "")
            ShaderNode(
                id = n.optString("id", "node_$i"),
                type = runCatching { ShaderNodeType.valueOf(n.optString("type")) }.getOrDefault(ShaderNodeType.PRINCIPLED_PBR),
                title = n.optString("title", "Node"),
                x = n.optFiniteFloat("x", 0.0f),
                y = n.optFiniteFloat("y", 0.0f),
                groupId = if (grpStr.isNotEmpty() && grpStr != "null") grpStr else null,
                isOutputRoot = n.optBoolean("isOutputRoot", false),
                floatParams = fp,
                colorParams = cp,
                stringParams = sp,
                rampStops = stops
            )
        }
        val linksArr = obj.optJSONArray("links") ?: JSONArray()
        val links = (0 until linksArr.length()).mapNotNull { i ->
            val l = linksArr.optJSONObject(i) ?: return@mapNotNull null
            ShaderLink(
                id = l.optString("id", "slink_$i"),
                fromNodeId = l.optString("fromNodeId", ""),
                fromSocket = l.optString("fromSocket", ""),
                toNodeId = l.optString("toNodeId", ""),
                toSocket = l.optString("toSocket", "")
            )
        }
        val outStr = obj.optString("outputNodeId", "")
        return ShaderNodeGraph(
            id = obj.optString("id", "graph_decoded"),
            name = obj.optString("name", "Material Graph"),
            nodes = nodes,
            links = links,
            groups = groups,
            outputNodeId = if (outStr.isNotEmpty() && outStr != "null") outStr else null
        )
    }
}
