package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.HierarchyTransformResolver
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

data class DualQuat(
    val rx: Float, val ry: Float, val rz: Float, val rw: Float,
    val dx: Float, val dy: Float, val dz: Float, val dw: Float
) {
    operator fun plus(o: DualQuat) = DualQuat(
        rx + o.rx, ry + o.ry, rz + o.rz, rw + o.rw,
        dx + o.dx, dy + o.dy, dz + o.dz, dw + o.dw
    )

    operator fun times(s: Float) = DualQuat(
        rx * s, ry * s, rz * s, rw * s,
        dx * s, dy * s, dz * s, dw * s
    )

    fun dotReal(o: DualQuat): Float = rx * o.rx + ry * o.ry + rz * o.rz + rw * o.rw

    fun normalized(): DualQuat {
        val len = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
        if (len < 1e-6f) return IDENTITY
        val inv = 1f / len
        val nrx = rx * inv; val nry = ry * inv; val nrz = rz * inv; val nrw = rw * inv
        val ndx = dx * inv; val ndy = dy * inv; val ndz = dz * inv; val ndw = dw * inv
        // Enforce orthogonality between real and dual part
        val d = nrx * ndx + nry * ndy + nrz * ndz + nrw * ndw
        return DualQuat(
            nrx, nry, nrz, nrw,
            ndx - d * nrx, ndy - d * nry, ndz - d * nrz, ndw - d * nrw
        )
    }

    fun toMatrix4(): FloatArray {
        val norm = normalized()
        val x = norm.rx; val y = norm.ry; val z = norm.rz; val w = norm.rw
        val m = FloatArray(16)
        m[0] = 1f - 2f * (y * y + z * z)
        m[1] = 2f * (x * y + z * w)
        m[2] = 2f * (x * z - y * w)
        m[3] = 0f

        m[4] = 2f * (x * y - z * w)
        m[5] = 1f - 2f * (x * x + z * z)
        m[6] = 2f * (y * z + x * w)
        m[7] = 0f

        m[8] = 2f * (x * z + y * w)
        m[9] = 2f * (y * z - x * w)
        m[10] = 1f - 2f * (x * x + y * y)
        m[11] = 0f

        // Translation t = 2 * q_dual * conj(q_real)
        val t0 = norm.dw; val t1 = norm.dx; val t2 = norm.dy; val t3 = norm.dz
        m[12] = 2f * (-t0 * x + t1 * w - t2 * z + t3 * y)
        m[13] = 2f * (-t0 * y + t1 * z + t2 * w - t3 * x)
        m[14] = 2f * (-t0 * z - t1 * y + t2 * x + t3 * w)
        m[15] = 1f
        return m
    }

    companion object {
        val IDENTITY = DualQuat(0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f)

        fun fromMatrix4(m: FloatArray): DualQuat {
            val trace = m[0] + m[5] + m[10]
            val qx: Float; val qy: Float; val qz: Float; val qw: Float
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                qw = 0.25f * s
                qx = (m[6] - m[9]) / s
                qy = (m[8] - m[2]) / s
                qz = (m[1] - m[4]) / s
            } else if (m[0] > m[5] && m[0] > m[10]) {
                val s = sqrt(1f + m[0] - m[5] - m[10]).coerceAtLeast(1e-6f) * 2f
                qw = (m[6] - m[9]) / s
                qx = 0.25f * s
                qy = (m[4] + m[1]) / s
                qz = (m[8] + m[2]) / s
            } else if (m[5] > m[10]) {
                val s = sqrt(1f + m[5] - m[0] - m[10]).coerceAtLeast(1e-6f) * 2f
                qw = (m[8] - m[2]) / s
                qx = (m[4] + m[1]) / s
                qy = 0.25f * s
                qz = (m[9] + m[6]) / s
            } else {
                val s = sqrt(1f + m[10] - m[0] - m[5]).coerceAtLeast(1e-6f) * 2f
                qw = (m[1] - m[4]) / s
                qx = (m[8] + m[2]) / s
                qy = (m[9] + m[6]) / s
                qz = 0.25f * s
            }
            val qLen = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
            val rx = qx / qLen; val ry = qy / qLen; val rz = qz / qLen; val rw = qw / qLen
            val tx = m[12]; val ty = m[13]; val tz = m[14]
            val dw = -0.5f * (tx * rx + ty * ry + tz * rz)
            val dx = 0.5f * (tx * rw + ty * rz - tz * ry)
            val dy = 0.5f * (-tx * rz + ty * rw + tz * rx)
            val dz = 0.5f * (tx * ry - ty * rx + tz * rw)
            return DualQuat(rx, ry, rz, rw, dx, dy, dz, dw)
        }
    }
}

data class SolvedArmaturePose(
    val restWorldMatrices: Map<String, FloatArray>,
    val restInverseMatrices: Map<String, FloatArray>,
    val poseWorldMatrices: Map<String, FloatArray>,
    val skinMatrices: Map<String, FloatArray>,
    val skinDualQuats: Map<String, DualQuat>,
    val poseHeads: Map<String, Vec3>,
    val poseTails: Map<String, Vec3>,
    val controlPositions: Map<String, Vec3>,
    val orderedBoneIds: List<String>
)

object BoneHierarchySolver {

    fun topologicalOrder(bones: List<Bone3D>): List<Bone3D> {
        if (bones.isEmpty()) return emptyList()
        val byId = bones.associateBy { it.id }
        val visited = HashSet<String>(bones.size)
        val visiting = HashSet<String>(bones.size)
        val out = ArrayList<Bone3D>(bones.size)

        fun dfs(b: Bone3D) {
            if (b.id in visited || b.id in visiting) return
            visiting += b.id
            val p = b.parentId?.let { byId[it] }
            if (p != null) dfs(p)
            visiting -= b.id
            visited += b.id
            out += b
        }
        bones.forEach { dfs(it) }
        return out
    }

    fun hasHierarchyCycle(bones: List<Bone3D>): List<String> {
        val byId = bones.associateBy { it.id }
        val state = HashMap<String, Int>(bones.size) // 0=unvisited, 1=visiting, 2=done
        val cycleIds = mutableListOf<String>()
        for (b in bones) {
            if ((state[b.id] ?: 0) != 0) continue
            var cur: Bone3D? = b
            val path = mutableListOf<String>()
            while (cur != null) {
                val st = state[cur.id] ?: 0
                if (st == 1) {
                    val idx = path.indexOf(cur.id)
                    if (idx >= 0) cycleIds.addAll(path.subList(idx, path.size))
                    break
                }
                if (st == 2) break
                state[cur.id] = 1
                path += cur.id
                cur = cur.parentId?.let { byId[it] }
            }
            path.forEach { state[it] = 2 }
        }
        return cycleIds.distinct()
    }

    fun boneLength(b: Bone3D): Float {
        val dx = b.tailX - b.headX
        val dy = b.tailY - b.headY
        val dz = b.tailZ - b.headZ
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun buildRestWorldMatrix(bone: Bone3D): FloatArray {
        val head = Vec3(bone.headX, bone.headY, bone.headZ)
        val tail = Vec3(bone.tailX, bone.tailY, bone.tailZ)
        val diff = tail - head
        val len = diff.length()
        val yAxis = if (len > 1e-5f) diff * (1f / len) else Vec3(0f, 1f, 0f)
        val refUp = if (abs(yAxis.dot(Vec3(0f, 0f, 1f))) < 0.96f) Vec3(0f, 0f, 1f) else Vec3(1f, 0f, 0f)
        var xAxis = yAxis.cross(refUp).normalized()
        var zAxis = xAxis.cross(yAxis).normalized()

        if (abs(bone.rollDeg) > 1e-4f) {
            val rollRad = Math.toRadians(bone.rollDeg.toDouble()).toFloat()
            val c = cos(rollRad); val s = sin(rollRad)
            val rx = xAxis * c + zAxis * s
            val rz = xAxis * (-s) + zAxis * c
            xAxis = rx.normalized()
            zAxis = rz.normalized()
        }

        return floatArrayOf(
            xAxis.x, xAxis.y, xAxis.z, 0f,
            yAxis.x, yAxis.y, yAxis.z, 0f,
            zAxis.x, zAxis.y, zAxis.z, 0f,
            head.x, head.y, head.z, 1f
        )
    }

    fun clampRotation(rx: Float, ry: Float, rz: Float, lim: BoneRotationLimits): Triple<Float, Float, Float> {
        val cx = if (lim.enabledX) rx.coerceIn(minOf(lim.minDegX, lim.maxDegX), maxOf(lim.minDegX, lim.maxDegX)) else rx
        val cy = if (lim.enabledY) ry.coerceIn(minOf(lim.minDegY, lim.maxDegY), maxOf(lim.minDegY, lim.maxDegY)) else ry
        val cz = if (lim.enabledZ) rz.coerceIn(minOf(lim.minDegZ, lim.maxDegZ), maxOf(lim.minDegZ, lim.maxDegZ)) else rz
        return Triple(cx, cy, cz)
    }

    fun solveArmature(
        armature: ArmatureData,
        sceneArmatures: Map<String, ArmatureData> = emptyMap(),
        useRestPoseOnly: Boolean = false
    ): SolvedArmaturePose {
        val ordered = topologicalOrder(armature.bones)
        val byId = armature.bones.associateBy { it.id }

        val restWorld = HashMap<String, FloatArray>(ordered.size)
        val restInv = HashMap<String, FloatArray>(ordered.size)
        val restLocal = HashMap<String, FloatArray>(ordered.size)

        for (b in ordered) {
            val rw = buildRestWorldMatrix(b)
            val ri = invertMatrix4(rw)
            restWorld[b.id] = rw
            restInv[b.id] = ri
            val parentInv = b.parentId?.let { restInv[it] }
            restLocal[b.id] = if (parentInv != null) Math3D.multiply(parentInv, rw) else rw.copyOf()
        }

        val poseWorld = HashMap<String, FloatArray>(ordered.size)
        if (useRestPoseOnly) {
            for (b in ordered) {
                poseWorld[b.id] = restWorld[b.id]!!.copyOf()
            }
        } else {
            // Pass 1: Forward kinematics with rotation limits
            for (b in ordered) {
                val (cx, cy, cz) = clampRotation(b.poseRotX, b.poseRotY, b.poseRotZ, b.rotationLimits)
                val offset = Math3D.trsMatrix(
                    b.poseLocX, b.poseLocY, b.poseLocZ,
                    cx, cy, cz,
                    b.poseScaleX.coerceAtLeast(0.02f),
                    b.poseScaleY.coerceAtLeast(0.02f),
                    b.poseScaleZ.coerceAtLeast(0.02f)
                )
                val localMat = Math3D.multiply(restLocal[b.id]!!, offset)
                val parentWorld = b.parentId?.let { poseWorld[it] }
                poseWorld[b.id] = if (parentWorld != null) Math3D.multiply(parentWorld, localMat) else localMat
            }

            // Pass 2: Evaluate non-IK constraints (PARENT, COPY_LOCATION, COPY_ROTATION, COPY_TRANSFORM, AIM, LIMIT_ROTATION, LIMIT_LOCATION)
            evaluateNonIkConstraints(ordered, sceneArmatures, restWorld, poseWorld)

            // Snapshot parent-relative local transforms after FK + Pass 2 constraints so Pass 3 IK propagates to descendants
            val preIkLocal = HashMap<String, FloatArray>(ordered.size)
            for (b in ordered) {
                val pid = b.parentId
                val pw = poseWorld[b.id] ?: continue
                if (pid != null && pid in poseWorld) {
                    preIkLocal[b.id] = Math3D.multiply(invertMatrix4(poseWorld[pid]!!), pw)
                }
            }

            // Pass 3: Solve IK chains (both bone.useIk and BoneConstraintType.IK)
            val ikSolvedBones = HashSet<String>(ordered.size)
            val ikModifiedBones = HashSet<String>(ordered.size)
            for (b in ordered) {
                val ikConstraint = b.constraints.firstOrNull { it.enabled && it.type == BoneConstraintType.IK }
                val activeIk = b.useIk || ikConstraint != null
                if (!activeIk) continue
                val targetId = ikConstraint?.targetBoneId ?: b.ikTargetBoneId ?: continue
                val targetMat = poseWorld[targetId] ?: continue
                val targetPos = Vec3(targetMat[12], targetMat[13], targetMat[14])
                val poleId = ikConstraint?.poleBoneId ?: b.ikPoleBoneId
                    ?: b.constraints.firstOrNull { it.enabled && it.type == BoneConstraintType.POLE_TARGET }?.poleBoneId
                    ?: b.constraints.firstOrNull { it.enabled && it.type == BoneConstraintType.POLE_TARGET }?.targetBoneId
                val polePos = poleId?.let { pid -> poseWorld[pid]?.let { Vec3(it[12], it[13], it[14]) } }
                val chainLen = (ikConstraint?.chainLength ?: b.ikChainLength).coerceIn(1, 8)
                val blend = (ikConstraint?.influence ?: b.ikFkBlend).coerceIn(0f, 1f)
                if (blend <= 1e-4f) continue

                val solvedIds = solveIkChain(
                    endBone = b,
                    chainLength = chainLen,
                    targetPos = targetPos,
                    polePos = polePos,
                    iterations = b.ikIterations.coerceIn(4, 32),
                    blend = blend,
                    byId = byId,
                    restWorld = restWorld,
                    poseWorld = poseWorld
                )
                ikSolvedBones.addAll(solvedIds)
                ikModifiedBones.addAll(solvedIds)
            }

            // Propagate IK transforms cleanly to descendants (e.g., hand/fingers under forearm, foot/toes under shin, twist bones)
            if (ikModifiedBones.isNotEmpty()) {
                for (b in ordered) {
                    val pid = b.parentId
                    if (b.id !in ikSolvedBones && pid != null && pid in ikModifiedBones) {
                        val localMat = preIkLocal[b.id]
                        val parentMat = poseWorld[pid]
                        if (localMat != null && parentMat != null) {
                            poseWorld[b.id] = Math3D.multiply(parentMat, localMat)
                            ikModifiedBones += b.id
                        }
                    }
                    if (b.id !in ikSolvedBones && b.constraints.any {
                            it.enabled && it.type != BoneConstraintType.IK && it.type != BoneConstraintType.POLE_TARGET &&
                                (it.targetBoneId in ikModifiedBones || b.id in ikModifiedBones)
                        }
                    ) {
                        evaluateBoneConstraints(b, sceneArmatures, restWorld, poseWorld)
                        ikModifiedBones += b.id
                    }
                }
            }
        }

        val skinMats = HashMap<String, FloatArray>(ordered.size)
        val skinDqs = HashMap<String, DualQuat>(ordered.size)
        val heads = HashMap<String, Vec3>(ordered.size)
        val tails = HashMap<String, Vec3>(ordered.size)
        val ctrls = HashMap<String, Vec3>(ordered.size)

        for (b in ordered) {
            val pw = poseWorld[b.id] ?: Math3D.identity()
            val ri = restInv[b.id] ?: Math3D.identity()
            val sm = Math3D.multiply(pw, ri)
            skinMats[b.id] = sm
            skinDqs[b.id] = DualQuat.fromMatrix4(sm)
            val len = boneLength(b).coerceAtLeast(0.05f)
            val head = Vec3(pw[12], pw[13], pw[14])
            val yAxis = Vec3(pw[4], pw[5], pw[6])
            val tail = head + yAxis * len
            heads[b.id] = head
            tails[b.id] = tail
            ctrls[b.id] = if (b.isControlBone) head else (head + tail) * 0.5f
        }

        return SolvedArmaturePose(
            restWorldMatrices = restWorld,
            restInverseMatrices = restInv,
            poseWorldMatrices = poseWorld,
            skinMatrices = skinMats,
            skinDualQuats = skinDqs,
            poseHeads = heads,
            poseTails = tails,
            controlPositions = ctrls,
            orderedBoneIds = ordered.map { it.id }
        )
    }

    private fun evaluateNonIkConstraints(
        ordered: List<Bone3D>,
        sceneArmatures: Map<String, ArmatureData>,
        restWorld: Map<String, FloatArray>,
        poseWorld: MutableMap<String, FloatArray>
    ) {
        for (b in ordered) {
            evaluateBoneConstraints(b, sceneArmatures, restWorld, poseWorld)
        }
    }

    private fun evaluateBoneConstraints(
        b: Bone3D,
        sceneArmatures: Map<String, ArmatureData>,
        restWorld: Map<String, FloatArray>,
        poseWorld: MutableMap<String, FloatArray>
    ) {
        for (c in b.constraints) {
            if (!c.enabled || c.influence <= 1e-4f) continue
            val targetMat = resolveTargetMatrix(c, poseWorld, sceneArmatures)
            val cur = poseWorld[b.id] ?: continue
            val next = when (c.type) {
                BoneConstraintType.COPY_LOCATION -> {
                    val t = targetMat ?: continue
                    val m = cur.copyOf()
                    val inf = c.influence.coerceIn(0f, 1f)
                    m[12] = lerp(cur[12], t[12] + c.offsetX, inf)
                    m[13] = lerp(cur[13], t[13] + c.offsetY, inf)
                    m[14] = lerp(cur[14], t[14] + c.offsetZ, inf)
                    m
                }
                BoneConstraintType.COPY_ROTATION -> {
                    val t = targetMat ?: continue
                    blendRotationPart(cur, t, c.influence.coerceIn(0f, 1f))
                }
                BoneConstraintType.COPY_TRANSFORM, BoneConstraintType.PARENT -> {
                    val t = targetMat ?: continue
                    val off = Math3D.trsMatrix(c.offsetX, c.offsetY, c.offsetZ, 0f, 0f, 0f, 1f, 1f, 1f)
                    val targetWithOffset = Math3D.multiply(t, off)
                    blendMatrix4(cur, targetWithOffset, c.influence.coerceIn(0f, 1f))
                }
                BoneConstraintType.AIM -> {
                    val t = targetMat ?: continue
                    aimMatrixAt(cur, Vec3(t[12], t[13], t[14]), c.trackAxis, c.influence.coerceIn(0f, 1f))
                }
                BoneConstraintType.LIMIT_LOCATION -> {
                    val m = cur.copyOf()
                    m[12] = m[12].coerceIn(minOf(c.minX, c.maxX), maxOf(c.minX, c.maxX))
                    m[13] = m[13].coerceIn(minOf(c.minY, c.maxY), maxOf(c.minY, c.maxY))
                    m[14] = m[14].coerceIn(minOf(c.minZ, c.maxZ), maxOf(c.minZ, c.maxZ))
                    m
                }
                BoneConstraintType.LIMIT_ROTATION -> {
                    val rest = restWorld[b.id] ?: cur
                    val (rx, ry, rz) = extractRelativeEulerDeg(rest, cur)
                    val clamped = Math3D.trsMatrix(
                        0f, 0f, 0f,
                        rx.coerceIn(minOf(c.minX, c.maxX), maxOf(c.minX, c.maxX)),
                        ry.coerceIn(minOf(c.minY, c.maxY), maxOf(c.minY, c.maxY)),
                        rz.coerceIn(minOf(c.minZ, c.maxZ), maxOf(c.minZ, c.maxZ)),
                        1f, 1f, 1f
                    )
                    val rebased = Math3D.multiply(rest, clamped)
                    rebased[12] = cur[12]; rebased[13] = cur[13]; rebased[14] = cur[14]
                    rebased
                }
                BoneConstraintType.IK, BoneConstraintType.POLE_TARGET -> cur
            }
            poseWorld[b.id] = next
        }
    }

    private fun resolveTargetMatrix(
        c: BoneConstraint3D,
        poseWorld: Map<String, FloatArray>,
        sceneArmatures: Map<String, ArmatureData>
    ): FloatArray? {
        val tgtBoneId = c.targetBoneId ?: return null
        if (c.targetArmatureId.isNullOrBlank()) {
            return poseWorld[tgtBoneId]
        }
        val otherArm = sceneArmatures[c.targetArmatureId] ?: return poseWorld[tgtBoneId]
        val otherSolved = solveArmature(otherArm, useRestPoseOnly = false)
        return otherSolved.poseWorldMatrices[tgtBoneId]
    }

    private fun solveIkChain(
        endBone: Bone3D,
        chainLength: Int,
        targetPos: Vec3,
        polePos: Vec3?,
        iterations: Int,
        blend: Float,
        byId: Map<String, Bone3D>,
        restWorld: Map<String, FloatArray>,
        poseWorld: MutableMap<String, FloatArray>
    ): Set<String> {
        // Collect chain from root-most ancestor down to endBone (inclusive)
        val chainReversed = mutableListOf<Bone3D>()
        var cur: Bone3D? = endBone
        while (cur != null && chainReversed.size < chainLength) {
            chainReversed += cur
            cur = cur.parentId?.let { byId[it] }
        }
        if (chainReversed.isEmpty()) return emptySet()
        val chain = chainReversed.reversed()
        val fkBackup = chain.associate { it.id to poseWorld[it.id]!!.copyOf() }

        val lengths = FloatArray(chain.size) { boneLength(chain[it]).coerceAtLeast(0.02f) }
        val joints = Array(chain.size + 1) { Vec3(0f, 0f, 0f) }
        for (i in chain.indices) {
            val m = poseWorld[chain[i].id]!!
            joints[i] = Vec3(m[12], m[13], m[14])
        }
        val lastMat = poseWorld[chain.last().id]!!
        joints[chain.size] = joints[chain.size - 1] + Vec3(lastMat[4], lastMat[5], lastMat[6]).normalized() * lengths.last()

        val rootPos = joints[0]
        if (chain.size == 2) {
            // Exact analytic 2-bone law of cosines with pole plane
            val l0 = lengths[0]
            val l1 = lengths[1]
            val toTarget = targetPos - rootPos
            val rawDist = toTarget.length().coerceAtLeast(1e-4f)
            val maxReach = (l0 + l1 - 0.001f).coerceAtLeast(0.02f)
            val minReach = abs(l0 - l1) + 0.001f
            val d = rawDist.coerceIn(minReach, maxReach)
            val dir = toTarget * (1f / rawDist)

            val cosAngle0 = ((l0 * l0 + d * d - l1 * l1) / (2f * l0 * d)).coerceIn(-1f, 1f)
            val sinAngle0 = sqrt((1f - cosAngle0 * cosAngle0).coerceAtLeast(0f))

            val bendNormal = if (polePos != null) {
                val toPole = polePos - rootPos
                val proj = toPole - dir * toPole.dot(dir)
                if (proj.length() > 1e-4f) proj.normalized()
                else perpendicularFallback(dir)
            } else {
                val origMid = joints[1] - rootPos
                val proj = origMid - dir * origMid.dot(dir)
                if (proj.length() > 1e-4f) proj.normalized() else perpendicularFallback(dir)
            }

            joints[1] = rootPos + dir * (l0 * cosAngle0) + bendNormal * (l0 * sinAngle0)
            joints[2] = rootPos + dir * d
        } else {
            // FABRIK solver for arbitrary 1..N bone chains
            val totalLen = lengths.sum()
            val rootToTarget = targetPos - rootPos
            if (rootToTarget.length() >= totalLen - 1e-4f) {
                val dir = rootToTarget.normalized()
                for (i in chain.indices) {
                    joints[i + 1] = joints[i] + dir * lengths[i]
                }
            } else {
                for (iter in 0 until iterations) {
                    // Forward reaching
                    joints[chain.size] = targetPos
                    for (i in chain.size - 1 downTo 0) {
                        val dir = (joints[i] - joints[i + 1]).normalized()
                        joints[i] = joints[i + 1] + dir * lengths[i]
                    }
                    // Backward reaching
                    joints[0] = rootPos
                    for (i in 0 until chain.size) {
                        var dir = (joints[i + 1] - joints[i]).normalized()
                        // Subtle pole pull for intermediate joints
                        if (polePos != null && i in 0 until chain.size - 1) {
                            val toPole = (polePos - joints[i]).normalized()
                            dir = (dir + toPole * 0.08f).normalized()
                        }
                        joints[i + 1] = joints[i] + dir * lengths[i]
                    }
                    if ((joints[chain.size] - targetPos).length() < 0.002f) break
                }
            }
        }

        // Convert solved joint positions back into bone world matrices
        val solvedIds = HashSet<String>(chain.size)
        for (i in chain.indices) {
            val b = chain[i]
            val segDir = (joints[i + 1] - joints[i]).normalized()
            val curMat = fkBackup[b.id]!!
            val aligned = alignMatrixY(curMat, joints[i], segDir)
            val blended = if (blend < 0.999f) blendMatrix4(curMat, aligned, blend) else aligned
            poseWorld[b.id] = blended
            solvedIds += b.id
        }
        return solvedIds
    }

    private fun alignMatrixY(baseMat: FloatArray, origin: Vec3, newY: Vec3): FloatArray {
        val oldY = Vec3(baseMat[4], baseMat[5], baseMat[6]).normalized()
        val oldX = Vec3(baseMat[0], baseMat[1], baseMat[2]).normalized()
        val newXRaw = oldX - newY * oldX.dot(newY)
        val newX = if (newXRaw.length() > 1e-4f) newXRaw.normalized() else {
            val zFallback = Vec3(baseMat[8], baseMat[9], baseMat[10]).normalized()
            newY.cross(zFallback).let { if (it.length() > 1e-4f) it.normalized() else perpendicularFallback(newY) }
        }
        val newZ = newX.cross(newY).normalized()
        val sx = Vec3(baseMat[0], baseMat[1], baseMat[2]).length().coerceAtLeast(0.01f)
        val sy = Vec3(baseMat[4], baseMat[5], baseMat[6]).length().coerceAtLeast(0.01f)
        val sz = Vec3(baseMat[8], baseMat[9], baseMat[10]).length().coerceAtLeast(0.01f)
        // Guard against unused oldY
        if (oldY.x.isNaN()) return baseMat
        return floatArrayOf(
            newX.x * sx, newX.y * sx, newX.z * sx, 0f,
            newY.x * sy, newY.y * sy, newY.z * sy, 0f,
            newZ.x * sz, newZ.y * sz, newZ.z * sz, 0f,
            origin.x, origin.y, origin.z, 1f
        )
    }

    private fun perpendicularFallback(dir: Vec3): Vec3 {
        val ref = if (abs(dir.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        return dir.cross(ref).normalized()
    }

    private fun aimMatrixAt(cur: FloatArray, target: Vec3, trackAxis: String, influence: Float): FloatArray {
        val origin = Vec3(cur[12], cur[13], cur[14])
        val toTarget = target - origin
        if (toTarget.length() < 1e-5f) return cur
        val dir = toTarget.normalized()
        val aligned = when (trackAxis.uppercase()) {
            "X" -> {
                val z = dir.cross(Vec3(0f, 1f, 0f)).let { if (it.length() > 1e-4f) it.normalized() else Vec3(0f, 0f, 1f) }
                val y = z.cross(dir).normalized()
                floatArrayOf(dir.x, dir.y, dir.z, 0f, y.x, y.y, y.z, 0f, z.x, z.y, z.z, 0f, origin.x, origin.y, origin.z, 1f)
            }
            "Y" -> alignMatrixY(cur, origin, dir)
            else -> {
                val x = Vec3(0f, 1f, 0f).cross(dir).let { if (it.length() > 1e-4f) it.normalized() else Vec3(1f, 0f, 0f) }
                val y = dir.cross(x).normalized()
                floatArrayOf(x.x, x.y, x.z, 0f, y.x, y.y, y.z, 0f, dir.x, dir.y, dir.z, 0f, origin.x, origin.y, origin.z, 1f)
            }
        }
        return blendMatrix4(cur, aligned, influence)
    }

    private fun blendRotationPart(a: FloatArray, b: FloatArray, t: Float): FloatArray {
        val out = blendMatrix4(a, b, t)
        out[12] = a[12]; out[13] = a[13]; out[14] = a[14]
        return out
    }

    fun blendMatrix4(a: FloatArray, b: FloatArray, t: Float): FloatArray {
        val u = t.coerceIn(0f, 1f)
        val qa = DualQuat.fromMatrix4(a)
        val qbRaw = DualQuat.fromMatrix4(b)
        val qb = if (qa.dotReal(qbRaw) < 0f) qbRaw * -1f else qbRaw
        val blended = (qa * (1f - u) + qb * u).toMatrix4()
        blended[12] = lerp(a[12], b[12], u)
        blended[13] = lerp(a[13], b[13], u)
        blended[14] = lerp(a[14], b[14], u)
        return blended
    }

    private fun extractRelativeEulerDeg(rest: FloatArray, pose: FloatArray): Triple<Float, Float, Float> {
        val rel = Math3D.multiply(invertMatrix4(rest), pose)
        val sy = -rel[2].coerceIn(-1f, 1f)
        val ry = asin(sy)
        val rx: Float
        val rz: Float
        if (abs(cos(ry)) > 1e-4f) {
            rx = atan2(rel[6], rel[10])
            rz = atan2(rel[1], rel[0])
        } else {
            rx = atan2(-rel[9], rel[5])
            rz = 0f
        }
        return Triple(
            Math.toDegrees(rx.toDouble()).toFloat(),
            Math.toDegrees(ry.toDouble()).toFloat(),
            Math.toDegrees(rz.toDouble()).toFloat()
        )
    }

    fun invertMatrix4(m: FloatArray): FloatArray {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]

        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]

        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]

        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        val det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-8f) return Math3D.identity()
        val id = 1f / det
        for (i in 0..15) inv[i] *= id
        return inv
    }

    fun objectWorldMatrix(obj: SceneObject3D, allObjects: List<SceneObject3D>): FloatArray {
        val wt = HierarchyTransformResolver.resolveAll(allObjects)[obj.id]
        if (wt != null) {
            val out = FloatArray(16)
            wt.writeRelativeMatrix(out, com.heaven.editor.studio.android.engine3d.Vec3d(0.0, 0.0, 0.0))
            return out
        }
        return Math3D.trsMatrix(
            obj.transform.locX.toFloat(), obj.transform.locY.toFloat(), obj.transform.locZ.toFloat(),
            obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
            obj.transform.scaleX.toFloat(), obj.transform.scaleY.toFloat(), obj.transform.scaleZ.toFloat()
        )
    }

    fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float): Vec3 = Vec3(
        m[0] * x + m[4] * y + m[8] * z + m[12],
        m[1] * x + m[5] * y + m[9] * z + m[13],
        m[2] * x + m[6] * y + m[10] * z + m[14]
    )

    fun transformDir(m: FloatArray, x: Float, y: Float, z: Float): Vec3 = Vec3(
        m[0] * x + m[4] * y + m[8] * z,
        m[1] * x + m[5] * y + m[9] * z,
        m[2] * x + m[6] * y + m[10] * z
    )

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
