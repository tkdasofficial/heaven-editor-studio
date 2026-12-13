package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import java.util.UUID
import kotlin.math.*

object MechanicalAnimationEngine {

    fun autoDetectDrivers(objects: List<SceneObject3D>): List<MechanicalDriverSpec> {
        val drivers = ArrayList<MechanicalDriverSpec>()
        val rootObj = objects.firstOrNull {
            val n = it.name.lowercase()
            it.kind == ObjectKind3D.MESH && ("chassis" in n || "body" in n || "car" in n || "vehicle" in n)
        } ?: objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }

        objects.forEach { obj ->
            val n = obj.name.lowercase()
            when {
                obj.kind == ObjectKind3D.MESH && ("wheel" in n || "tire" in n || "rim" in n) -> {
                    val estRadius = estimateWheelRadius(obj)
                    drivers += MechanicalDriverSpec(
                        id = "drv_wheel_${obj.id}",
                        name = "${obj.name} Spin",
                        kind = MechanicalDriverKind.WHEEL_SPIN,
                        targetObjectId = obj.id,
                        driverSourceObjectId = rootObj?.id?.takeIf { it != obj.id },
                        axis = "X",
                        wheelRadiusMeters = estRadius,
                        rpmOrSpeed = 180f
                    )
                    if ("front" in n || "_fl" in n || "_fr" in n || ".l" in n && "front" in n) {
                        drivers += MechanicalDriverSpec(
                            id = "drv_steer_${obj.id}",
                            name = "${obj.name} Steer",
                            kind = MechanicalDriverKind.STEERING_PIVOT,
                            targetObjectId = obj.id,
                            axis = "Y",
                            minLimit = -35f,
                            maxLimit = 35f,
                            steeringAngleDeg = 0f
                        )
                    }
                }
                obj.kind == ObjectKind3D.MESH && ("rotor" in n || "propeller" in n || "turbine" in n || "fan" in n) -> {
                    drivers += MechanicalDriverSpec(
                        id = "drv_rotor_${obj.id}",
                        name = "${obj.name} Rotor",
                        kind = MechanicalDriverKind.ROTOR_BLADE,
                        targetObjectId = obj.id,
                        axis = "Y",
                        rpmOrSpeed = 240f
                    )
                }
                obj.kind == ObjectKind3D.MESH && ("door" in n || "wing" in n || "hood" in n || "trunk" in n) -> {
                    drivers += MechanicalDriverSpec(
                        id = "drv_hinge_${obj.id}",
                        name = "${obj.name} Hinge",
                        kind = MechanicalDriverKind.HINGE_DOOR,
                        targetObjectId = obj.id,
                        axis = "Y",
                        minLimit = 0f,
                        maxLimit = 72f,
                        currentValue = 0f
                    )
                }
                obj.kind == ObjectKind3D.ARMATURE && obj.armatureData != null -> {
                    obj.armatureData.bones.forEach { b ->
                        val bn = b.name.lowercase()
                        when (b.mechanicalJoint) {
                            MechanicalJointType.WHEEL_AXLE -> {
                                drivers += MechanicalDriverSpec(
                                    id = "drv_bw_${b.id}",
                                    name = "${b.name} Wheel Spin",
                                    kind = MechanicalDriverKind.WHEEL_SPIN,
                                    targetObjectId = obj.id,
                                    targetBoneId = b.id,
                                    driverSourceObjectId = obj.id,
                                    axis = "X",
                                    wheelRadiusMeters = 0.35f,
                                    rpmOrSpeed = 160f
                                )
                            }
                            MechanicalJointType.STEERING -> {
                                drivers += MechanicalDriverSpec(
                                    id = "drv_bs_${b.id}",
                                    name = "${b.name} Steering",
                                    kind = MechanicalDriverKind.STEERING_PIVOT,
                                    targetObjectId = obj.id,
                                    targetBoneId = b.id,
                                    axis = "Y",
                                    minLimit = -35f,
                                    maxLimit = 35f
                                )
                            }
                            MechanicalJointType.HINGE -> {
                                drivers += MechanicalDriverSpec(
                                    id = "drv_bh_${b.id}",
                                    name = "${b.name} Hinge",
                                    kind = MechanicalDriverKind.HINGE_DOOR,
                                    targetObjectId = obj.id,
                                    targetBoneId = b.id,
                                    axis = "Z",
                                    minLimit = -15f,
                                    maxLimit = 85f
                                )
                            }
                            MechanicalJointType.SLIDER -> {
                                drivers += MechanicalDriverSpec(
                                    id = "drv_bp_${b.id}",
                                    name = "${b.name} Piston",
                                    kind = MechanicalDriverKind.PISTON_STROKE,
                                    targetObjectId = obj.id,
                                    targetBoneId = b.id,
                                    axis = "Y",
                                    suspensionTravelMeters = 0.16f,
                                    rpmOrSpeed = 90f
                                )
                            }
                            else -> Unit
                        }
                        if (b.mechanicalJoint == MechanicalJointType.NONE && ("wheel" in bn || "rotor" in bn)) {
                            drivers += MechanicalDriverSpec(
                                id = "drv_bn_${b.id}",
                                name = "${b.name} Spin",
                                kind = if ("rotor" in bn) MechanicalDriverKind.ROTOR_BLADE else MechanicalDriverKind.WHEEL_SPIN,
                                targetObjectId = obj.id,
                                targetBoneId = b.id,
                                driverSourceObjectId = obj.id,
                                axis = "X",
                                wheelRadiusMeters = 0.35f,
                                rpmOrSpeed = 180f
                            )
                        }
                    }
                }
            }
        }
        return drivers.distinctBy { "${it.targetObjectId}:${it.targetBoneId ?: ""}:${it.kind.name}" }
    }

    fun evaluateMechanicalDrivers(
        objects: List<SceneObject3D>,
        drivers: List<MechanicalDriverSpec>,
        frame: Float,
        startFrame: Int,
        fps: Int,
        driverChannelOverrides: Map<String, Float> = emptyMap()
    ): List<SceneObject3D> {
        val active = drivers.filter { it.enabled }
        if (active.isEmpty()) return objects

        val byId = objects.associateBy { it.id }.toMutableMap()
        val timeSec = ((frame - startFrame) / fps.coerceAtLeast(1).toFloat()).coerceAtLeast(0f)

        for (drv in active) {
            val target = byId[drv.targetObjectId] ?: continue
            val animOverride = driverChannelOverrides[drv.id]
            val srcObj = drv.driverSourceObjectId?.let { byId[it] }

            val deltaRotDeg: Float
            val deltaOffsetMeters: Float
            when (drv.kind) {
                MechanicalDriverKind.WHEEL_SPIN -> {
                    val dist = if (srcObj != null) {
                        hypot(srcObj.transform.locX, srcObj.transform.locZ).toFloat()
                    } else 0f
                    val radius = drv.wheelRadiusMeters.coerceAtLeast(0.05f)
                    deltaRotDeg = if (srcObj != null && dist > 1e-4f) {
                        val sign = if (srcObj.transform.locZ >= 0.0) 1f else -1f
                        sign * (dist / radius) * (180f / PI.toFloat())
                    } else {
                        timeSec * (drv.rpmOrSpeed / 60f) * 360f
                    }
                    deltaOffsetMeters = 0f
                }
                MechanicalDriverKind.STEERING_PIVOT -> {
                    val raw = animOverride ?: drv.steeringAngleDeg
                    deltaRotDeg = raw.coerceIn(drv.minLimit, drv.maxLimit)
                    deltaOffsetMeters = 0f
                }
                MechanicalDriverKind.SUSPENSION_BOUNCE -> {
                    deltaRotDeg = 0f
                    val dist = srcObj?.let { hypot(it.transform.locX, it.transform.locZ).toFloat() } ?: timeSec
                    deltaOffsetMeters = (sin(dist * 3.5f + animOverrideOrZero(animOverride)) * drv.suspensionTravelMeters)
                        .coerceIn(-abs(drv.suspensionTravelMeters), abs(drv.suspensionTravelMeters))
                }
                MechanicalDriverKind.PISTON_STROKE -> {
                    deltaRotDeg = 0f
                    val phase = timeSec * (drv.rpmOrSpeed / 60f) * 2f * PI.toFloat() + animOverrideOrZero(animOverride)
                    deltaOffsetMeters = sin(phase) * drv.suspensionTravelMeters
                }
                MechanicalDriverKind.HINGE_DOOR -> {
                    val raw = animOverride ?: drv.currentValue
                    deltaRotDeg = raw.coerceIn(drv.minLimit, drv.maxLimit)
                    deltaOffsetMeters = 0f
                }
                MechanicalDriverKind.ROTOR_BLADE -> {
                    deltaRotDeg = timeSec * ((animOverride ?: drv.rpmOrSpeed) / 60f) * 360f
                    deltaOffsetMeters = 0f
                }
            }

            if (drv.targetBoneId != null && target.kind == ObjectKind3D.ARMATURE && target.armatureData != null) {
                val arm = target.armatureData
                val updatedBones = arm.bones.map { b ->
                    if (b.id != drv.targetBoneId) b
                    else {
                        val ax = drv.axis.uppercase()
                        b.copy(
                            poseRotX = if (ax == "X") deltaRotDeg else b.poseRotX,
                            poseRotY = if (ax == "Y") deltaRotDeg else b.poseRotY,
                            poseRotZ = if (ax == "Z") deltaRotDeg else b.poseRotZ,
                            poseLocX = if (ax == "X") deltaOffsetMeters else b.poseLocX,
                            poseLocY = if (ax == "Y") deltaOffsetMeters else b.poseLocY,
                            poseLocZ = if (ax == "Z") deltaOffsetMeters else b.poseLocZ
                        )
                    }
                }
                byId[target.id] = target.copy(armatureData = arm.copy(bones = updatedBones, isPoseTesting = true))
            } else {
                val ax = drv.axis.uppercase()
                val tr = target.transform
                byId[target.id] = target.copy(
                    transform = tr.copy(
                        rotX = if (ax == "X" && deltaRotDeg != 0f) deltaRotDeg else tr.rotX,
                        rotY = if (ax == "Y" && deltaRotDeg != 0f) deltaRotDeg else tr.rotY,
                        rotZ = if (ax == "Z" && deltaRotDeg != 0f) deltaRotDeg else tr.rotZ,
                        locX = if (ax == "X" && deltaOffsetMeters != 0f) tr.locX + deltaOffsetMeters else tr.locX,
                        locY = if (ax == "Y" && deltaOffsetMeters != 0f) tr.locY + deltaOffsetMeters else tr.locY,
                        locZ = if (ax == "Z" && deltaOffsetMeters != 0f) tr.locZ + deltaOffsetMeters else tr.locZ
                    )
                )
            }
        }

        return objects.map { byId[it.id] ?: it }
    }

    private fun animOverrideOrZero(v: Float?): Float = v ?: 0f

    private fun estimateWheelRadius(obj: SceneObject3D): Float {
        val cm = obj.customMesh
        if (cm != null && cm.vertices.size >= 3) {
            var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
            var i = 1
            while (i < cm.vertices.size) {
                val y = cm.vertices[i]
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                i += 3
            }
            return ((maxY - minY) * 0.5f * abs(obj.transform.scaleY.toFloat())).coerceIn(0.12f, 2.0f)
        }
        return (obj.paramA * 0.45f).coerceIn(0.15f, 1.8f)
    }

    fun newCustomDriver(
        name: String,
        kind: MechanicalDriverKind,
        targetObjectId: String,
        targetBoneId: String? = null,
        driverSourceObjectId: String? = null,
        axis: String = "X"
    ): MechanicalDriverSpec = MechanicalDriverSpec(
        id = "drv_${UUID.randomUUID().toString().take(8)}",
        name = name.ifBlank { kind.label },
        kind = kind,
        targetObjectId = targetObjectId,
        targetBoneId = targetBoneId,
        driverSourceObjectId = driverSourceObjectId,
        axis = axis
    )
}
