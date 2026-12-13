package com.heaven.editor.studio.android.domain.model

enum class SkeletonProfile(val label: String, val description: String) {
    HUMAN("Human", "Full anatomical biped: pelvis, spine, chest, neck, head, jaw/eyes, arms, hands, fingers, legs & feet"),
    HUMANOID("Humanoid", "Standard game-ready humanoid armature compatible with GLTF/VRM/FBX retargeting"),
    STYLIZED("Stylized", "Exaggerated head/limb proportion armature with bendy spine and expressive limb chains"),
    QUADRUPED("Quadruped", "4-legged animal armature with front/rear limb chains, spine, neck, head & tail"),
    CREATURE("Creature", "Multi-limb / winged / tailed custom anatomy armature"),
    MECHANICAL("Mechanical", "Vehicle & robotics rig with rigid chassis, wheels, steering, suspension, doors & hinges"),
    CUSTOM("Custom", "Freeform custom hierarchy built bone-by-bone")
}

enum class BoneDisplayStyle(val label: String) {
    OCTAHEDRAL("Octahedral"),
    STICK("Stick"),
    B_BONE("B-Bone"),
    ENVELOPE("Envelope"),
    WIRE("Wire")
}

enum class ControlShapeType(val label: String) {
    NONE("None"),
    CIRCLE("Circle"),
    BOX("Box"),
    SPHERE("Sphere"),
    DIAMOND("Diamond"),
    ARROW("Arrow"),
    AXIS("Axis")
}

enum class BoneConstraintType(val label: String) {
    PARENT("Parent"),
    COPY_LOCATION("Copy Location"),
    COPY_ROTATION("Copy Rotation"),
    COPY_TRANSFORM("Copy Transform"),
    AIM("Aim / Track To"),
    LIMIT_ROTATION("Limit Rotation"),
    LIMIT_LOCATION("Limit Location"),
    IK("Inverse Kinematics"),
    POLE_TARGET("Pole Target")
}

enum class MechanicalJointType(val label: String) {
    NONE("Standard Bone"),
    HINGE("Hinge Joint"),
    SLIDER("Linear Slider"),
    WHEEL_AXLE("Wheel Axle"),
    STEERING("Steering Pivot"),
    BALL("Ball Socket")
}

enum class SkinningMethod(val label: String) {
    LINEAR_BLEND("Linear Blend (LBS)"),
    DUAL_QUATERNION("Dual Quaternion (DQS)"),
    RIGID_ATTACHMENT("Rigid Attachment")
}

enum class RigWorkflowMode(val label: String) {
    AUTOMATIC("Automatic"),
    MANUAL("Manual"),
    HYBRID("Hybrid (Auto + Manual)")
}

enum class WeightPaintTool(val label: String) {
    ADD("Add"),
    SUBTRACT("Subtract"),
    REPLACE("Mix / Set"),
    SMOOTH("Smooth"),
    GRADIENT("Gradient")
}

data class BoneConstraint3D(
    val id: String,
    val type: BoneConstraintType,
    val enabled: Boolean = true,
    val targetArmatureId: String? = null,
    val targetBoneId: String? = null,
    val poleBoneId: String? = null,
    val chainLength: Int = 2,
    val influence: Float = 1.0f,
    val minX: Float = -180f,
    val minY: Float = -180f,
    val minZ: Float = -180f,
    val maxX: Float = 180f,
    val maxY: Float = 180f,
    val maxZ: Float = 180f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val offsetZ: Float = 0f,
    val trackAxis: String = "Z"
)

data class BoneRotationLimits(
    val enabledX: Boolean = false,
    val enabledY: Boolean = false,
    val enabledZ: Boolean = false,
    val minDegX: Float = -160f,
    val maxDegX: Float = 160f,
    val minDegY: Float = -120f,
    val maxDegY: Float = 120f,
    val minDegZ: Float = -160f,
    val maxDegZ: Float = 160f
)

data class Bone3D(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val connectedToParent: Boolean = true,
    val headX: Float = 0f,
    val headY: Float = 0f,
    val headZ: Float = 0f,
    val tailX: Float = 0f,
    val tailY: Float = 0.5f,
    val tailZ: Float = 0f,
    val rollDeg: Float = 0f,
    // Runtime Pose transform offsets relative to rest pose
    val poseLocX: Float = 0f,
    val poseLocY: Float = 0f,
    val poseLocZ: Float = 0f,
    val poseRotX: Float = 0f,
    val poseRotY: Float = 0f,
    val poseRotZ: Float = 0f,
    val poseScaleX: Float = 1f,
    val poseScaleY: Float = 1f,
    val poseScaleZ: Float = 1f,
    // Deformation & Kinematics
    val isDeformBone: Boolean = true,
    val isControlBone: Boolean = false,
    val useIk: Boolean = false,
    val ikTargetBoneId: String? = null,
    val ikPoleBoneId: String? = null,
    val ikChainLength: Int = 2,
    val ikIterations: Int = 12,
    val ikFkBlend: Float = 1.0f, // 0f = FK, 1f = IK
    val envelopeRadius: Float = 0.22f,
    val weightMultiplier: Float = 1.0f,
    val twistFactor: Float = 0f,
    val isTwistBone: Boolean = false,
    val bendySegments: Int = 1,
    val mechanicalJoint: MechanicalJointType = MechanicalJointType.NONE,
    // Organization, Visibility, Control Shapes & Constraints
    val collection: String = "Main Bones",
    val mirrorBoneId: String? = null,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val isIsolated: Boolean = false,
    val controlShape: ControlShapeType = ControlShapeType.NONE,
    val controlSize: Float = 0.14f,
    val colorArgb: Long = 0xFF38BDF8L,
    val rotationLimits: BoneRotationLimits = BoneRotationLimits(),
    val constraints: List<BoneConstraint3D> = emptyList()
)

data class SkeletonGenerationReport(
    val profile: SkeletonProfile,
    val confidence: Float,
    val symmetryScore: Float,
    val detectedLandmarks: List<String> = emptyList(),
    val uncertainRegions: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val flaggedBoneIds: List<String> = emptyList(),
    val suggestedCorrections: List<String> = emptyList()
)

data class ArmatureData(
    val profile: SkeletonProfile = SkeletonProfile.HUMAN,
    val bones: List<Bone3D> = emptyList(),
    val activeBoneId: String? = null,
    val selectedBoneIds: Set<String> = emptySet(),
    val displayStyle: BoneDisplayStyle = BoneDisplayStyle.OCTAHEDRAL,
    val showBoneNames: Boolean = true,
    val showBoneAxes: Boolean = false,
    val showRelationshipLines: Boolean = true,
    val showControlHandles: Boolean = true,
    val xRayBones: Boolean = true,
    val mirrorEditX: Boolean = true,
    val autoAlignRoll: Boolean = true,
    val snapBonesToSurface: Boolean = false,
    val collections: List<String> = listOf("Main Bones", "Limbs IK", "Face", "Twist & Helper", "Mechanical"),
    val generationReport: SkeletonGenerationReport? = null,
    val targetMeshIds: List<String> = emptyList(),
    val isPoseTesting: Boolean = false
)

data class SkeletonTemplate(
    val id: String,
    val name: String,
    val profile: SkeletonProfile,
    val description: String,
    val isBuiltIn: Boolean = false,
    val bones: List<Bone3D>
)

data class VertexGroup3D(
    val boneId: String,
    val boneName: String,
    val locked: Boolean = false,
    val weights: Map<Int, Float> = emptyMap()
)

data class MeshRigBinding(
    val armatureObjectId: String,
    val workflowMode: RigWorkflowMode = RigWorkflowMode.AUTOMATIC,
    val skinningMethod: SkinningMethod = SkinningMethod.LINEAR_BLEND,
    val rigidAttachedBoneId: String? = null,
    val maxInfluencesPerVertex: Int = 4,
    val weightThreshold: Float = 0.001f,
    val preserveVolume: Boolean = true,
    val isBound: Boolean = true,
    val vertexGroups: List<VertexGroup3D> = emptyList(),
    val restVertices: FloatArray? = null,
    val restNormals: FloatArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshRigBinding) return false
        return armatureObjectId == other.armatureObjectId &&
            workflowMode == other.workflowMode &&
            skinningMethod == other.skinningMethod &&
            rigidAttachedBoneId == other.rigidAttachedBoneId &&
            maxInfluencesPerVertex == other.maxInfluencesPerVertex &&
            weightThreshold == other.weightThreshold &&
            preserveVolume == other.preserveVolume &&
            isBound == other.isBound &&
            vertexGroups == other.vertexGroups &&
            (restVertices?.contentEquals(other.restVertices) ?: (other.restVertices == null)) &&
            (restNormals?.contentEquals(other.restNormals) ?: (other.restNormals == null))
    }

    override fun hashCode(): Int {
        var result = armatureObjectId.hashCode()
        result = 31 * result + workflowMode.hashCode()
        result = 31 * result + skinningMethod.hashCode()
        result = 31 * result + (rigidAttachedBoneId?.hashCode() ?: 0)
        result = 31 * result + vertexGroups.hashCode()
        result = 31 * result + (restVertices?.size ?: 0)
        return result
    }
}

enum class RigIssueSeverity(val label: String) {
    INFO("Info"),
    WARNING("Warning"),
    ERROR("Error")
}

data class RigValidationIssue(
    val severity: RigIssueSeverity,
    val code: String,
    val message: String,
    val affectedBoneIds: List<String> = emptyList(),
    val affectedVertexCount: Int = 0,
    val suggestedFix: String = "",
    val autoFixActionId: String? = null
)

data class RigValidationReport(
    val passedChecks: List<String> = emptyList(),
    val issues: List<RigValidationIssue> = emptyList(),
    val isRigReady: Boolean = false,
    val weightCoveragePercent: Float = 0f,
    val unweightedVertexCount: Int = 0,
    val overLimitVertexCount: Int = 0,
    val unnormalizedVertexCount: Int = 0
) {
    val errorCount: Int get() = issues.count { it.severity == RigIssueSeverity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == RigIssueSeverity.WARNING }
}

enum class PoseTestPreset(val label: String, val category: String) {
    REST_POSE("Rest Pose", "Reset"),
    A_POSE("A-Pose / Neutral", "Human"),
    ARM_RAISE_ELBOW_BEND("Arm Raise & Elbow Bend", "Human"),
    HAND_FIST_CURL("Hand & Finger Curl", "Human"),
    LEG_KNEE_SQUAT("Leg & Knee Bend", "Human"),
    SPINE_TWIST_NECK("Spine Twist & Neck Turn", "Human"),
    JAW_EYES_TEST("Jaw Open & Eye Look", "Face"),
    QUADRUPED_STRIDE("Quadruped Stride", "Animal"),
    CREATURE_WING_TAIL("Wing Spread & Tail Curl", "Creature"),
    VEHICLE_STEER_ROLL("Wheel Spin, Steer & Wing", "Mechanical")
}

data class RigExportCompatibilityReport(
    val formatId: String,
    val formatLabel: String,
    val supportsSkeleton: Boolean,
    val supportsSkinWeights: Boolean,
    val supportsConstraintsNative: Boolean,
    val preservedFeatures: List<String>,
    val lostOrBakedFeatures: List<String>,
    val warnings: List<String>,
    val recommendedAlternatives: List<String>
)
