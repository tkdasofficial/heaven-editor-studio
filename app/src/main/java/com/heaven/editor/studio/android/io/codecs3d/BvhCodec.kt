package com.heaven.editor.studio.android.io.codecs3d

import com.heaven.editor.studio.android.engine3d.animation.InterpolationEngine
import com.heaven.editor.studio.android.engine3d.animation.Quat4
import com.heaven.editor.studio.android.io.*
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-JVM Biovision Hierarchy (.bvh) Motion Capture Codec.
 * Parses HIERARCHY (ROOT, JOINT, End Site, OFFSET, CHANNELS in arbitrary channel order)
 * and MOTION (Frames, Frame Time, per-frame sample lines) into UniversalScene3D,
 * and exports UniversalSkin + UniversalAnimationClip cleanly back to standard ASCII BVH.
 */
object BvhCodec {

    private data class BvhJointDef(
        val index: Int,
        val name: String,
        val parentIndex: Int,
        val offsetX: Double,
        val offsetY: Double,
        val offsetZ: Double,
        val channels: List<String>,
        var isEndSite: Boolean = false
    )

    fun importBvh(bytes: ByteArray, fileName: String): UniversalScene3D {
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) throw IllegalArgumentException("BVH file '$fileName' is empty.")

        val hierarchyIdx = lines.indexOfFirst { it.equals("HIERARCHY", ignoreCase = true) }
        if (hierarchyIdx < 0) {
            throw IllegalArgumentException("Invalid BVH: missing HIERARCHY section in '$fileName'.")
        }
        val motionIdx = lines.indexOfFirst { it.equals("MOTION", ignoreCase = true) }
        val hierarchyEnd = if (motionIdx >= 0) motionIdx else lines.size

        val joints = ArrayList<BvhJointDef>()
        val stack = ArrayDeque<Int>()
        var nextIsEndSite = false
        var insideEndSite = false

        var li = hierarchyIdx + 1
        while (li < hierarchyEnd) {
            val line = lines[li]
            val tokens = line.split(Regex("\\s+"))
            val head = tokens.firstOrNull().orEmpty()
            when {
                head.equals("ROOT", ignoreCase = true) || head.equals("JOINT", ignoreCase = true) -> {
                    val jName = tokens.drop(1).joinToString("_").ifBlank { "Joint_${joints.size}" }
                    val pIdx = stack.lastOrNull() ?: -1
                    val jIdx = joints.size
                    joints += BvhJointDef(jIdx, jName, pIdx, 0.0, 0.0, 0.0, emptyList())
                    stack.addLast(jIdx)
                    nextIsEndSite = false
                }
                line.equals("End Site", ignoreCase = true) -> {
                    nextIsEndSite = true
                }
                head == "{" -> {
                    if (nextIsEndSite) {
                        insideEndSite = true
                        nextIsEndSite = false
                    }
                }
                head == "}" -> {
                    if (insideEndSite) {
                        insideEndSite = false
                    } else if (stack.isNotEmpty()) {
                        stack.removeLast()
                    }
                }
                head.equals("OFFSET", ignoreCase = true) && tokens.size >= 4 -> {
                    val ox = tokens[1].toDoubleOrNull() ?: 0.0
                    val oy = tokens[2].toDoubleOrNull() ?: 0.0
                    val oz = tokens[3].toDoubleOrNull() ?: 0.0
                    if (!insideEndSite && stack.isNotEmpty()) {
                        val cur = stack.last()
                        val old = joints[cur]
                        joints[cur] = old.copy(offsetX = ox, offsetY = oy, offsetZ = oz)
                    }
                }
                head.equals("CHANNELS", ignoreCase = true) && tokens.size >= 2 -> {
                    if (!insideEndSite && stack.isNotEmpty()) {
                        val count = tokens[1].toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val chs = tokens.drop(2).take(count)
                        val cur = stack.last()
                        val old = joints[cur]
                        joints[cur] = old.copy(channels = chs)
                    }
                }
            }
            li++
        }

        if (joints.isEmpty()) {
            throw IllegalArgumentException("Invalid BVH: no ROOT/JOINT skeleton nodes parsed in '$fileName'.")
        }

        // Heuristic centimeter -> meter normalization if skeleton offsets are in cm (> 3.0 height span)
        val maxAbsOffset = joints.maxOfOrNull { maxOf(abs(it.offsetX), abs(it.offsetY), abs(it.offsetZ)) } ?: 1.0
        val unitScale = if (maxAbsOffset > 5.0) 0.01 else 1.0

        val nodes = joints.map { j ->
            UniversalNode3D(
                id = "bvh_joint_${j.index}",
                name = j.name,
                parentId = if (j.parentIndex >= 0) "bvh_joint_${j.parentIndex}" else null,
                translation = doubleArrayOf(j.offsetX * unitScale, j.offsetY * unitScale, j.offsetZ * unitScale),
                extraAttributes = mapOf("isJoint" to "true", "bvhChannels" to j.channels.joinToString(","))
            )
        }
        val skin = UniversalSkin(
            id = "bvh_skin_0",
            name = fileName.substringBeforeLast('.', fileName).ifBlank { "BVH_Skeleton" },
            jointNames = joints.map { it.name },
            parentJointIndices = joints.map { it.parentIndex },
            jointNodeIds = nodes.map { it.id }
        )

        val clips = ArrayList<UniversalAnimationClip>()
        val warnings = ArrayList<String>()
        if (motionIdx >= 0 && motionIdx + 1 < lines.size) {
            var declaredFrames = 0
            var frameTimeSec = 1f / 30f
            val frameRows = ArrayList<FloatArray>()
            var mi = motionIdx + 1
            while (mi < lines.size) {
                val line = lines[mi]
                when {
                    line.startsWith("Frames:", ignoreCase = true) -> {
                        val parsedFrames = line.substringAfter(':').trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Invalid BVH: malformed Frames header '$line' in '$fileName'.")
                        if (parsedFrames <= 0) {
                            throw IllegalArgumentException("Invalid BVH: frame count must be positive (got $parsedFrames) in '$fileName'.")
                        }
                        declaredFrames = parsedFrames
                    }
                    line.startsWith("Frame Time:", ignoreCase = true) -> {
                        val parsedDt = line.substringAfter(':').trim().toFloatOrNull()
                            ?: throw IllegalArgumentException("Invalid BVH: malformed Frame Time header '$line' in '$fileName'.")
                        if (parsedDt <= 0f) {
                            throw IllegalArgumentException("Invalid BVH: Frame Time must be positive in '$fileName'.")
                        }
                        frameTimeSec = parsedDt.coerceIn(0.001f, 1.0f)
                    }
                    else -> {
                        val parts = line.split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
                        if (parts.isNotEmpty()) frameRows += parts.toFloatArray()
                    }
                }
                mi++
            }

            if (frameRows.isEmpty()) {
                throw IllegalArgumentException("Invalid BVH: MOTION section contains no frame samples in '$fileName'.")
            }

            val totalChannels = joints.sumOf { it.channels.size }
            if (frameRows.isNotEmpty() && totalChannels > 0) {
                val frameCount = frameRows.size
                if (declaredFrames > 0 && frameCount != declaredFrames) {
                    warnings += "BVH header declared $declaredFrames frame(s), parsed $frameCount row(s)."
                }
                val times = FloatArray(frameCount) { f -> f * frameTimeSec }
                val tracks = ArrayList<UniversalKeyframeTrack>()
                var chCursor = 0
                joints.forEach { j ->
                    val chList = j.channels
                    val hasPos = chList.any { it.contains("position", ignoreCase = true) }
                    val hasRot = chList.any { it.contains("rotation", ignoreCase = true) }
                    val locArr = if (hasPos) FloatArray(frameCount * 3) else null
                    val rotArr = if (hasRot) FloatArray(frameCount * 3) else null

                    for (f in 0 until frameCount) {
                        val row = frameRows[f]
                        var lx = (j.offsetX * unitScale).toFloat()
                        var ly = (j.offsetY * unitScale).toFloat()
                        var lz = (j.offsetZ * unitScale).toFloat()
                        var rx = 0f; var ry = 0f; var rz = 0f
                        chList.forEachIndexed { ci, chName ->
                            val v = row.getOrElse(chCursor + ci) { 0f }
                            when (chName.lowercase()) {
                                "xposition" -> lx = v * unitScale.toFloat()
                                "yposition" -> ly = v * unitScale.toFloat()
                                "zposition" -> lz = v * unitScale.toFloat()
                                "xrotation" -> rx = v
                                "yrotation" -> ry = v
                                "zrotation" -> rz = v
                            }
                        }
                        if (locArr != null) {
                            locArr[f * 3] = lx; locArr[f * 3 + 1] = ly; locArr[f * 3 + 2] = lz
                        }
                        if (rotArr != null) {
                            rotArr[f * 3] = rx; rotArr[f * 3 + 1] = ry; rotArr[f * 3 + 2] = rz
                        }
                    }
                    chCursor += chList.size

                    val nodeId = "bvh_joint_${j.index}"
                    if (locArr != null) {
                        tracks += UniversalKeyframeTrack(nodeId, "translation", times, locArr, 3, "LINEAR")
                    }
                    if (rotArr != null) {
                        tracks += UniversalKeyframeTrack(nodeId, "rotation_euler", times, rotArr, 3, "LINEAR")
                    }
                }
                val dur = ((frameCount - 1).coerceAtLeast(1)) * frameTimeSec
                clips += UniversalAnimationClip(
                    id = "bvh_clip_0",
                    name = fileName.substringBeforeLast('.', fileName).ifBlank { "MocapAction" },
                    durationSec = dur,
                    tracks = tracks
                )
            }
        }

        val fpsEst = if (clips.isNotEmpty() && clips.first().tracks.isNotEmpty()) {
            val ts = clips.first().tracks.first().timesSec
            if (ts.size >= 2 && ts[1] > 1e-4f) (1f / ts[1]).toInt() else 30
        } else 30

        return UniversalScene3D(
            sourceFormat = FileFormatId.BVH,
            name = fileName.substringBeforeLast('.', fileName).ifBlank { "BVH_Capture" },
            meshes = emptyList(),
            nodes = nodes,
            skins = listOf(skin),
            animations = clips,
            metadata = mapOf(
                "joints" to joints.size.toString(),
                "fps" to fpsEst.toString(),
                "unitScale" to unitScale.toString()
            ),
            warnings = warnings
        )
    }

    fun exportBvh(
        scene: UniversalScene3D,
        baseName: String,
        options: ExportOptions3D = ExportOptions3D()
    ): UniversalExportOutput {
        val cleanBase = baseName.substringBeforeLast('.', baseName).ifBlank { "heaven_mocap" }
        val skin = scene.skins.firstOrNull()
        val nodeById = scene.nodes.associateBy { it.id }
        val warnings = ArrayList<String>()

        // Collect joint hierarchy either from UniversalSkin or fallback node hierarchy
        val joints = ArrayList<BvhJointDef>()
        if (skin != null && skin.jointNames.isNotEmpty()) {
            skin.jointNames.forEachIndexed { idx, name ->
                val node = skin.jointNodeIds.getOrNull(idx)?.let { nodeById[it] }
                val parentIdx = skin.parentJointIndices.getOrNull(idx) ?: -1
                val tx = (node?.translation?.getOrNull(0) ?: 0.0) * options.scaleFactor
                val ty = (node?.translation?.getOrNull(1) ?: 0.0) * options.scaleFactor
                val tz = (node?.translation?.getOrNull(2) ?: 0.0) * options.scaleFactor
                val ch = if (parentIdx < 0) {
                    listOf("Xposition", "Yposition", "Zposition", "Zrotation", "Xrotation", "Yrotation")
                } else {
                    listOf("Zrotation", "Xrotation", "Yrotation")
                }
                joints += BvhJointDef(idx, name.replace(Regex("\\s+"), "_"), parentIdx, tx, ty, tz, ch)
            }
        } else {
            warnings += "No rigged skeleton found in scene; exporting default Root node BVH."
            joints += BvhJointDef(0, "Root", -1, 0.0, 0.0, 0.0, listOf("Xposition", "Yposition", "Zposition", "Zrotation", "Xrotation", "Yrotation"))
        }

        val childrenOf = HashMap<Int, MutableList<Int>>()
        val roots = ArrayList<Int>()
        joints.forEach { j ->
            if (j.parentIndex in joints.indices && j.parentIndex != j.index) {
                childrenOf.getOrPut(j.parentIndex) { ArrayList() }.add(j.index)
            } else {
                roots += j.index
            }
        }

        val sb = StringBuilder(4096)
        sb.appendLine("HIERARCHY")
        fun writeJoint(ji: Int, isRoot: Boolean, indent: String) {
            val j = joints[ji]
            val kw = if (isRoot) "ROOT" else "JOINT"
            sb.appendLine("$indent$kw ${j.name}")
            sb.appendLine("$indent{")
            sb.appendLine(String.format(Locale.US, "$indent\tOFFSET %.6f %.6f %.6f", j.offsetX, j.offsetY, j.offsetZ))
            sb.appendLine("$indent\tCHANNELS ${j.channels.size} ${j.channels.joinToString(" ")}")
            val kids = childrenOf[ji].orEmpty()
            if (kids.isEmpty()) {
                sb.appendLine("$indent\tEnd Site")
                sb.appendLine("$indent\t{")
                sb.appendLine("$indent\t\tOFFSET 0.000000 0.150000 0.000000")
                sb.appendLine("$indent\t}")
            } else {
                kids.forEach { childIdx -> writeJoint(childIdx, isRoot = false, indent = "$indent\t") }
            }
            sb.appendLine("$indent}")
        }
        roots.firstOrNull()?.let { writeJoint(it, isRoot = true, indent = "") }

        // Gather animation tracks per joint index in traversal order
        val orderedJoints = ArrayList<Int>(joints.size)
        fun collectPreOrder(ji: Int) {
            orderedJoints += ji
            childrenOf[ji]?.forEach { collectPreOrder(it) }
        }
        roots.firstOrNull()?.let { collectPreOrder(it) }

        val clip = scene.animations.firstOrNull()
        val fps = 24f
        val frameTime = 1f / fps
        val frameCount = if (clip != null && clip.durationSec > 0f && options.includeAnimation) {
            (clip.durationSec * fps).toInt().coerceIn(2, 600)
        } else 2

        val jointNodeIdByIdx = joints.associate { j ->
            val nodeId = skin?.jointNodeIds?.getOrNull(j.index) ?: "bvh_joint_${j.index}"
            j.index to nodeId
        }
        val tracksByNodeId = clip?.tracks?.groupBy { it.targetNodeId }.orEmpty()

        fun sampleTrack3(trk: UniversalKeyframeTrack?, tSec: Float, defX: Float, defY: Float, defZ: Float): Triple<Float, Float, Float> {
            if (trk == null || trk.timesSec.isEmpty()) return Triple(defX, defY, defZ)
            val ts = trk.timesSec
            val vs = trk.values
            val comps = trk.componentsPerSample
            if (tSec <= ts.first() || ts.size == 1) {
                if (trk.property == "rotation" && comps >= 4) {
                    return InterpolationEngine.quatToEulerDeg(Quat4(vs[0], vs[1], vs[2], vs[3]))
                }
                return Triple(vs.getOrElse(0) { defX }, vs.getOrElse(1) { defY }, vs.getOrElse(2) { defZ })
            }
            if (tSec >= ts.last()) {
                val i = ts.lastIndex
                if (trk.property == "rotation" && comps >= 4) {
                    return InterpolationEngine.quatToEulerDeg(Quat4(vs[i * 4], vs[i * 4 + 1], vs[i * 4 + 2], vs[i * 4 + 3]))
                }
                return Triple(vs.getOrElse(i * comps) { defX }, vs.getOrElse(i * comps + 1) { defY }, vs.getOrElse(i * comps + 2) { defZ })
            }
            val hi = ts.indexOfFirst { it >= tSec }.coerceAtLeast(1)
            val lo = hi - 1
            val span = (ts[hi] - ts[lo]).coerceAtLeast(1e-5f)
            val alpha = ((tSec - ts[lo]) / span).coerceIn(0f, 1f)
            if (trk.property == "rotation" && comps >= 4) {
                val qa = Quat4(vs[lo * 4], vs[lo * 4 + 1], vs[lo * 4 + 2], vs[lo * 4 + 3])
                val qb = Quat4(vs[hi * 4], vs[hi * 4 + 1], vs[hi * 4 + 2], vs[hi * 4 + 3])
                return InterpolationEngine.quatToEulerDeg(InterpolationEngine.slerpShortestPath(qa, qb, alpha))
            }
            val x = vs.getOrElse(lo * comps) { defX } + (vs.getOrElse(hi * comps) { defX } - vs.getOrElse(lo * comps) { defX }) * alpha
            val y = vs.getOrElse(lo * comps + 1) { defY } + (vs.getOrElse(hi * comps + 1) { defY } - vs.getOrElse(lo * comps + 1) { defY }) * alpha
            val z = vs.getOrElse(lo * comps + 2) { defZ } + (vs.getOrElse(hi * comps + 2) { defZ } - vs.getOrElse(lo * comps + 2) { defZ }) * alpha
            return Triple(x, y, z)
        }

        sb.appendLine("MOTION")
        sb.appendLine("Frames: $frameCount")
        sb.appendLine(String.format(Locale.US, "Frame Time: %.6f", frameTime))
        for (f in 0 until frameCount) {
            val tSec = f * frameTime
            val vals = ArrayList<String>()
            orderedJoints.forEach { ji ->
                val j = joints[ji]
                val nodeId = jointNodeIdByIdx[ji]
                val jTracks = nodeId?.let { tracksByNodeId[it] }.orEmpty()
                val locTrk = jTracks.firstOrNull { it.property == "translation" }
                val rotTrk = jTracks.firstOrNull { it.property == "rotation" || it.property == "rotation_euler" }
                val (lx, ly, lz) = sampleTrack3(locTrk, tSec, j.offsetX.toFloat(), j.offsetY.toFloat(), j.offsetZ.toFloat())
                val (rx, ry, rz) = sampleTrack3(rotTrk, tSec, 0f, 0f, 0f)
                j.channels.forEach { ch ->
                    val v = when (ch.lowercase()) {
                        "xposition" -> lx
                        "yposition" -> ly
                        "zposition" -> lz
                        "xrotation" -> rx
                        "yrotation" -> ry
                        "zrotation" -> rz
                        else -> 0f
                    }
                    vals += String.format(Locale.US, "%.4f", v)
                }
            }
            sb.appendLine(vals.joinToString(" "))
        }

        return UniversalExportOutput(
            format = FileFormatId.BVH,
            primaryFileName = "$cleanBase.bvh",
            primaryBytes = sb.toString().toByteArray(Charsets.UTF_8),
            warnings = warnings
        )
    }
}
