package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object ManualSkeletonEditor {

    fun addBone(
        armature: ArmatureData,
        name: String? = null,
        parentId: String? = armature.activeBoneId,
        head: Vec3? = null,
        tail: Vec3? = null,
        connectedToParent: Boolean = parentId != null,
        isControlBone: Boolean = false,
        collection: String = "Main Bones",
        mirrorIfEnabled: Boolean = armature.mirrorEditX
    ): ArmatureData {
        val parent = parentId?.let { pid -> armature.bones.firstOrNull { it.id == pid } }
        val h = head ?: if (parent != null) {
            Vec3(parent.tailX, parent.tailY, parent.tailZ)
        } else {
            Vec3(0f, 0f, 0f)
        }
        val t = tail ?: if (parent != null) {
            val dir = Vec3(parent.tailX - parent.headX, parent.tailY - parent.headY, parent.tailZ - parent.headZ)
            val len = dir.length().coerceIn(0.15f, 0.55f)
            h + dir.normalized() * len
        } else {
            h + Vec3(0f, 0.45f, 0f)
        }

        val baseIdx = armature.bones.size + 1
        val boneName = name?.takeIf { it.isNotBlank() } ?: "bone_${baseIdx.toString().padStart(2, '0')}"
        val boneId = "bone_${System.nanoTime()}_${baseIdx}"
        val primary = Bone3D(
            id = boneId,
            name = boneName,
            parentId = parent?.id,
            connectedToParent = connectedToParent && parent != null,
            headX = h.x, headY = h.y, headZ = h.z,
            tailX = t.x, tailY = t.y, tailZ = t.z,
            isDeformBone = !isControlBone,
            isControlBone = isControlBone,
            controlShape = if (isControlBone) ControlShapeType.DIAMOND else ControlShapeType.NONE,
            collection = collection
        )

        val added = mutableListOf(primary)
        if (mirrorIfEnabled && abs(h.x) > 0.015f || (mirrorIfEnabled && hasSideSuffix(boneName))) {
            val mirrorName = swapSideName(boneName)
            val mirrorParentId = parent?.mirrorBoneId ?: parent?.id
            val mh = Vec3(-h.x, h.y, h.z)
            val mt = Vec3(-t.x, t.y, t.z)
            val mirrorBone = primary.copy(
                id = "${boneId}_mir",
                name = mirrorName,
                parentId = mirrorParentId,
                headX = mh.x, headY = mh.y, headZ = mh.z,
                tailX = mt.x, tailY = mt.y, tailZ = mt.z,
                mirrorBoneId = primary.id
            )
            added[0] = added[0].copy(mirrorBoneId = mirrorBone.id)
            added += mirrorBone
        }

        val updated = SkeletonGenerationEngine.linkSymmetricMirrors(armature.bones + added)
        return armature.copy(
            bones = updated,
            activeBoneId = primary.id,
            selectedBoneIds = setOf(primary.id)
        )
    }

    fun extrudeBoneChain(
        armature: ArmatureData,
        sourceBoneId: String? = armature.activeBoneId,
        dx: Float = 0f,
        dy: Float = 0.3f,
        dz: Float = 0f,
        segments: Int = 1
    ): ArmatureData {
        var curArm = armature
        var curParentId = sourceBoneId
        val count = segments.coerceIn(1, 12)
        val step = Vec3(dx / count, dy / count, dz / count)
        for (i in 0 until count) {
            val p = curParentId?.let { pid -> curArm.bones.firstOrNull { it.id == pid } }
            val h = if (p != null) Vec3(p.tailX, p.tailY, p.tailZ) else Vec3(0f, 0f, 0f)
            val t = h + step
            val suffix = if (count > 1) "_0${i + 1}" else ""
            val name = p?.let { "${it.name}_ext$suffix" } ?: "chain_0${i + 1}"
            curArm = addBone(
                armature = curArm,
                name = name,
                parentId = curParentId,
                head = h,
                tail = t,
                connectedToParent = curParentId != null,
                collection = p?.collection ?: "Main Bones",
                mirrorIfEnabled = curArm.mirrorEditX
            )
            curParentId = curArm.activeBoneId
        }
        return curArm
    }

    fun subdivideBone(armature: ArmatureData, boneId: String, cuts: Int = 1): ArmatureData {
        val target = armature.bones.firstOrNull { it.id == boneId } ?: return armature
        val parts = (cuts + 1).coerceIn(2, 8)
        val head = Vec3(target.headX, target.headY, target.headZ)
        val tail = Vec3(target.tailX, target.tailY, target.tailZ)
        val step = (tail - head) * (1f / parts)

        val newChain = mutableListOf<Bone3D>()
        var prevId: String? = target.parentId
        for (i in 0 until parts) {
            val p0 = head + step * i.toFloat()
            val p1 = head + step * (i + 1).toFloat()
            val seg = if (i == 0) {
                target.copy(tailX = p1.x, tailY = p1.y, tailZ = p1.z)
            } else {
                target.copy(
                    id = "${target.id}_sub$i",
                    name = "${target.name}_$i",
                    parentId = prevId,
                    connectedToParent = true,
                    headX = p0.x, headY = p0.y, headZ = p0.z,
                    tailX = p1.x, tailY = p1.y, tailZ = p1.z,
                    mirrorBoneId = null,
                    constraints = emptyList()
                )
            }
            newChain += seg
            prevId = seg.id
        }
        val lastSegId = prevId
        val rebuilt = mutableListOf<Bone3D>()
        for (b in armature.bones) {
            when {
                b.id == target.id -> rebuilt.addAll(newChain)
                b.parentId == target.id -> rebuilt += b.copy(parentId = lastSegId)
                else -> rebuilt += b
            }
        }
        return armature.copy(
            bones = SkeletonGenerationEngine.linkSymmetricMirrors(rebuilt),
            activeBoneId = target.id
        )
    }

    fun editBoneHeadTail(
        armature: ArmatureData,
        boneId: String,
        newHead: Vec3? = null,
        newTail: Vec3? = null,
        rollDeg: Float? = null,
        applyMirrorX: Boolean = armature.mirrorEditX
    ): ArmatureData {
        val target = armature.bones.firstOrNull { it.id == boneId } ?: return armature
        if (target.isLocked) return armature
        val finalHead = newHead ?: Vec3(target.headX, target.headY, target.headZ)
        val finalTail = newTail ?: Vec3(target.tailX, target.tailY, target.tailZ)
        // Guard against degenerate zero-length bone
        val adjustedTail = if ((finalTail - finalHead).length() < 0.005f) finalHead + Vec3(0f, 0.05f, 0f) else finalTail

        val updated = armature.bones.map { b ->
            when {
                b.id == boneId -> b.copy(
                    headX = finalHead.x, headY = finalHead.y, headZ = finalHead.z,
                    tailX = adjustedTail.x, tailY = adjustedTail.y, tailZ = adjustedTail.z,
                    rollDeg = rollDeg ?: b.rollDeg
                )
                applyMirrorX && b.id == target.mirrorBoneId && !b.isLocked -> b.copy(
                    headX = -finalHead.x, headY = finalHead.y, headZ = finalHead.z,
                    tailX = -adjustedTail.x, tailY = adjustedTail.y, tailZ = adjustedTail.z,
                    rollDeg = rollDeg?.let { -it } ?: b.rollDeg
                )
                // Keep connected children's head attached to parent's tail
                b.parentId == boneId && b.connectedToParent -> b.copy(
                    headX = adjustedTail.x, headY = adjustedTail.y, headZ = adjustedTail.z
                )
                applyMirrorX && target.mirrorBoneId != null && b.parentId == target.mirrorBoneId && b.connectedToParent -> b.copy(
                    headX = -adjustedTail.x, headY = adjustedTail.y, headZ = adjustedTail.z
                )
                else -> b
            }
        }
        return armature.copy(bones = updated)
    }

    fun scaleBoneLength(armature: ArmatureData, boneId: String, newLength: Float): ArmatureData {
        val b = armature.bones.firstOrNull { it.id == boneId } ?: return armature
        val h = Vec3(b.headX, b.headY, b.headZ)
        val t = Vec3(b.tailX, b.tailY, b.tailZ)
        val dir = (t - h).normalized()
        val nextTail = h + dir * newLength.coerceIn(0.02f, 20f)
        return editBoneHeadTail(armature, boneId, newHead = h, newTail = nextTail)
    }

    fun connectToParent(armature: ArmatureData, boneId: String, connect: Boolean): ArmatureData {
        val target = armature.bones.firstOrNull { it.id == boneId } ?: return armature
        val parent = target.parentId?.let { pid -> armature.bones.firstOrNull { it.id == pid } } ?: return armature
        val updated = armature.bones.map { b ->
            if (b.id == boneId) {
                if (connect) {
                    val len = BoneHierarchySolver.boneLength(b).coerceAtLeast(0.05f)
                    val dir = Vec3(b.tailX - b.headX, b.tailY - b.headY, b.tailZ - b.headZ).normalized()
                    val nh = Vec3(parent.tailX, parent.tailY, parent.tailZ)
                    val nt = nh + dir * len
                    b.copy(connectedToParent = true, headX = nh.x, headY = nh.y, headZ = nh.z, tailX = nt.x, tailY = nt.y, tailZ = nt.z)
                } else {
                    b.copy(connectedToParent = false)
                }
            } else b
        }
        return armature.copy(bones = updated)
    }

    fun reparentBone(armature: ArmatureData, boneId: String, newParentId: String?): ArmatureData {
        if (boneId == newParentId) return armature
        val byId = armature.bones.associateBy { it.id }
        // Prevent cycles: walk ancestors of newParentId to ensure boneId is not among them
        var cur = newParentId?.let { byId[it] }
        val seen = HashSet<String>()
        while (cur != null && cur.id !in seen) {
            if (cur.id == boneId) return armature
            seen += cur.id
            cur = cur.parentId?.let { byId[it] }
        }
        val updated = armature.bones.map { b ->
            if (b.id == boneId) b.copy(parentId = newParentId, connectedToParent = if (newParentId == null) false else b.connectedToParent)
            else b
        }
        return armature.copy(bones = updated)
    }

    fun alignBoneAxesAndRoll(armature: ArmatureData, boneIds: Set<String> = armature.selectedBoneIds, targetRollDeg: Float = 0f): ArmatureData {
        val targets = boneIds.ifEmpty { armature.bones.map { it.id }.toSet() }
        val updated = armature.bones.map { b ->
            if (b.id in targets && !b.isLocked) b.copy(rollDeg = targetRollDeg) else b
        }
        return armature.copy(bones = updated)
    }

    fun alignBonesToCardinalAxis(armature: ArmatureData, boneId: String, axis: AxisConstraint3D): ArmatureData {
        val b = armature.bones.firstOrNull { it.id == boneId } ?: return armature
        val h = Vec3(b.headX, b.headY, b.headZ)
        val len = BoneHierarchySolver.boneLength(b).coerceAtLeast(0.05f)
        val dir = when (axis) {
            AxisConstraint3D.X -> Vec3(1f, 0f, 0f)
            AxisConstraint3D.Y -> Vec3(0f, 1f, 0f)
            AxisConstraint3D.Z -> Vec3(0f, 0f, 1f)
            AxisConstraint3D.ALL -> Vec3(0f, 1f, 0f)
        }
        return editBoneHeadTail(armature, boneId, newHead = h, newTail = h + dir * len)
    }

    fun mirrorSelectedBonesX(armature: ArmatureData, boneIds: Set<String> = armature.selectedBoneIds): ArmatureData {
        val ids = boneIds.ifEmpty { setOfNotNull(armature.activeBoneId) }
        val byId = armature.bones.associateBy { it.id }
        val nextBones = armature.bones.toMutableList()
        val idMapping = HashMap<String, String>()

        // Pre-allocate mirrored IDs
        for (id in ids) {
            val orig = byId[id] ?: continue
            val existingMirror = orig.mirrorBoneId?.let { byId[it] }
            if (existingMirror != null) {
                idMapping[id] = existingMirror.id
            } else {
                idMapping[id] = "${orig.id}_mir_${System.nanoTime() % 10000}"
            }
        }

        for (id in ids) {
            val orig = byId[id] ?: continue
            val mId = idMapping[id] ?: continue
            val mParent = orig.parentId?.let { idMapping[it] ?: byId[it]?.mirrorBoneId ?: it }
            val mirrored = orig.copy(
                id = mId,
                name = swapSideName(orig.name),
                parentId = mParent,
                headX = -orig.headX,
                tailX = -orig.tailX,
                rollDeg = -orig.rollDeg,
                mirrorBoneId = orig.id,
                poseLocX = -orig.poseLocX,
                poseRotY = -orig.poseRotY,
                poseRotZ = -orig.poseRotZ
            )
            val idx = nextBones.indexOfFirst { it.id == mId }
            if (idx >= 0) nextBones[idx] = mirrored else nextBones += mirrored
        }
        return armature.copy(bones = SkeletonGenerationEngine.linkSymmetricMirrors(nextBones))
    }

    fun duplicateSelectedBones(armature: ArmatureData, boneIds: Set<String> = armature.selectedBoneIds, offset: Vec3 = Vec3(0.2f, 0f, 0f)): ArmatureData {
        val ids = boneIds.ifEmpty { setOfNotNull(armature.activeBoneId) }
        if (ids.isEmpty()) return armature
        val idMap = ids.associateWith { "${it}_dup_${System.nanoTime() % 100000}" }
        val dups = armature.bones.filter { it.id in ids }.map { b ->
            b.copy(
                id = idMap[b.id]!!,
                name = "${b.name}_Copy",
                parentId = b.parentId?.let { idMap[it] ?: it },
                headX = b.headX + offset.x, headY = b.headY + offset.y, headZ = b.headZ + offset.z,
                tailX = b.tailX + offset.x, tailY = b.tailY + offset.y, tailZ = b.tailZ + offset.z,
                mirrorBoneId = null
            )
        }
        return armature.copy(
            bones = SkeletonGenerationEngine.linkSymmetricMirrors(armature.bones + dups),
            activeBoneId = dups.firstOrNull()?.id,
            selectedBoneIds = dups.map { it.id }.toSet()
        )
    }

    fun deleteBones(armature: ArmatureData, boneIds: Set<String>): ArmatureData {
        if (boneIds.isEmpty()) return armature
        val byId = armature.bones.associateBy { it.id }
        val remaining = armature.bones.filter { it.id !in boneIds || it.isLocked }
        val removed = armature.bones.filter { it.id in boneIds && !it.isLocked }.map { it.id }.toSet()
        val relinked = remaining.map { b ->
            var p = b.parentId
            while (p != null && p in removed) {
                p = byId[p]?.parentId
            }
            val cleanedConstraints = b.constraints.filter { it.targetBoneId !in removed && it.poleBoneId !in removed }
            b.copy(
                parentId = p,
                connectedToParent = if (p != b.parentId) false else b.connectedToParent,
                mirrorBoneId = b.mirrorBoneId?.takeIf { it !in removed },
                ikTargetBoneId = b.ikTargetBoneId?.takeIf { it !in removed },
                ikPoleBoneId = b.ikPoleBoneId?.takeIf { it !in removed },
                useIk = if (b.ikTargetBoneId in removed) false else b.useIk,
                constraints = cleanedConstraints
            )
        }
        val nextActive = armature.activeBoneId?.takeIf { it !in removed } ?: relinked.firstOrNull()?.id
        return armature.copy(
            bones = relinked,
            activeBoneId = nextActive,
            selectedBoneIds = (armature.selectedBoneIds - removed).ifEmpty { setOfNotNull(nextActive) }
        )
    }

    fun renameBone(armature: ArmatureData, boneId: String, newName: String): ArmatureData {
        val clean = newName.trim().takeIf { it.isNotEmpty() } ?: return armature
        val updated = armature.bones.map { if (it.id == boneId) it.copy(name = clean) else it }
        return armature.copy(bones = SkeletonGenerationEngine.linkSymmetricMirrors(updated))
    }

    fun selectChainFromBone(armature: ArmatureData, startBoneId: String): ArmatureData {
        val children = armature.bones.groupBy { it.parentId }
        val collected = LinkedHashSet<String>()
        fun dfs(id: String) {
            if (!collected.add(id)) return
            children[id]?.forEach { dfs(it.id) }
        }
        dfs(startBoneId)
        return armature.copy(activeBoneId = startBoneId, selectedBoneIds = collected)
    }

    fun setCollectionVisibility(armature: ArmatureData, collection: String, visible: Boolean): ArmatureData {
        return armature.copy(
            bones = armature.bones.map { b ->
                if (b.collection == collection) b.copy(isVisible = visible) else b
            }
        )
    }

    fun toggleIsolateSelectedBones(armature: ArmatureData): ArmatureData {
        val anyIsolated = armature.bones.any { it.isIsolated }
        val targets = armature.selectedBoneIds.ifEmpty { setOfNotNull(armature.activeBoneId) }
        return if (anyIsolated) {
            armature.copy(bones = armature.bones.map { it.copy(isIsolated = false, isVisible = true) })
        } else {
            armature.copy(bones = armature.bones.map { b ->
                val keep = b.id in targets
                b.copy(isIsolated = keep, isVisible = keep)
            })
        }
    }

    fun resetAllPoseTransforms(armature: ArmatureData): ArmatureData {
        return armature.copy(
            bones = armature.bones.map {
                it.copy(
                    poseLocX = 0f, poseLocY = 0f, poseLocZ = 0f,
                    poseRotX = 0f, poseRotY = 0f, poseRotZ = 0f,
                    poseScaleX = 1f, poseScaleY = 1f, poseScaleZ = 1f
                )
            }
        )
    }

    private fun hasSideSuffix(name: String): Boolean =
        name.endsWith(".L") || name.endsWith(".R") || name.endsWith("_L") || name.endsWith("_R") ||
            name.startsWith("Left") || name.startsWith("Right")

    fun swapSideName(name: String): String = when {
        name.endsWith(".L") -> name.removeSuffix(".L") + ".R"
        name.endsWith(".R") -> name.removeSuffix(".R") + ".L"
        name.endsWith("_L") -> name.removeSuffix("_L") + "_R"
        name.endsWith("_R") -> name.removeSuffix("_R") + "_L"
        name.startsWith("Left") -> "Right" + name.removePrefix("Left")
        name.startsWith("Right") -> "Left" + name.removePrefix("Right")
        else -> "${name}.R"
    }
}
