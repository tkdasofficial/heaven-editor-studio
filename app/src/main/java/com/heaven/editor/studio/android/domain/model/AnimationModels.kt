package com.heaven.editor.studio.android.domain.model

import kotlin.math.PI

// ==================== KEYFRAME & INTERPOLATION ====================

enum class KeyframeInterpolationType(val label: String) {
    STEPPED("Stepped / Constant"),
    LINEAR("Linear"),
    BEZIER("Bezier"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    EASE_IN_OUT("Ease In-Out"),
    SMOOTH("Smooth"),
    CUSTOM("Custom Curve")
}

enum class TangentHandleMode(val label: String) {
    AUTO("Auto / Smooth"),
    ALIGNED("Aligned"),
    BROKEN("Broken / Free"),
    VECTOR("Vector / Linear")
}

enum class ExtrapolationMode(val label: String) {
    CONSTANT("Constant (Hold)"),
    LINEAR("Linear"),
    CYCLIC("Cyclic (Repeat)"),
    PING_PONG("Ping-Pong")
}

data class BezierHandle(
    val x: Float = 0f, // Relative frame offset from keyframe (in = negative, out = positive)
    val y: Float = 0f  // Relative value offset from keyframe value
)

data class AnimationKeyframe(
    val id: String,
    val frame: Float,
    val value: Float,
    val interpolation: KeyframeInterpolationType = KeyframeInterpolationType.BEZIER,
    val handleMode: TangentHandleMode = TangentHandleMode.AUTO,
    val handleIn: BezierHandle = BezierHandle(-3f, 0f),
    val handleOut: BezierHandle = BezierHandle(3f, 0f),
    val selected: Boolean = false
)

data class QuaternionKeyframe(
    val id: String,
    val frame: Float,
    val qx: Float = 0f,
    val qy: Float = 0f,
    val qz: Float = 0f,
    val qw: Float = 1f,
    val interpolation: KeyframeInterpolationType = KeyframeInterpolationType.LINEAR
)

// ==================== TRACKS & CHANNELS ====================

enum class AnimationTargetKind(val label: String) {
    OBJECT("Object"),
    BONE("Bone"),
    SHAPE_KEY("Shape Key"),
    CAMERA("Camera"),
    LIGHT("Light"),
    MATERIAL("Material"),
    MECHANICAL("Mechanical")
}

enum class AnimationProperty(val label: String, val shortLabel: String, val unitSuffix: String = "") {
    LOC_X("Location X", "Loc X", "m"),
    LOC_Y("Location Y", "Loc Y", "m"),
    LOC_Z("Location Z", "Loc Z", "m"),
    ROT_X("Rotation X", "Rot X", "°"),
    ROT_Y("Rotation Y", "Rot Y", "°"),
    ROT_Z("Rotation Z", "Rot Z", "°"),
    SCALE_X("Scale X", "Scale X", ""),
    SCALE_Y("Scale Y", "Scale Y", ""),
    SCALE_Z("Scale Z", "Scale Z", ""),
    IK_FK_BLEND("IK/FK Blend", "IK Blend", ""),
    SHAPE_KEY_WEIGHT("Shape Key Weight", "Morph", ""),
    LIGHT_INTENSITY("Light Intensity", "Intensity", "W"),
    LIGHT_COLOR_R("Light Red", "Color R", ""),
    LIGHT_COLOR_G("Light Green", "Color G", ""),
    LIGHT_COLOR_B("Light Blue", "Color B", ""),
    CAMERA_FOV("Camera FOV", "FOV", "°"),
    CAMERA_FOCAL_MM("Focal Length", "Focal", "mm"),
    MATERIAL_METALLIC("Metallic", "Metal", ""),
    MATERIAL_ROUGHNESS("Roughness", "Rough", ""),
    MATERIAL_ALPHA("Opacity", "Alpha", ""),
    MATERIAL_EMISSION("Emission Strength", "Emission", ""),
    DRIVER_VALUE("Mechanical Driver", "Driver", "")
}

data class AnimationChannel(
    val id: String,
    val property: AnimationProperty,
    val subTargetId: String? = null, // e.g., shapeKeyId or driverId
    val keyframes: List<AnimationKeyframe> = emptyList(),
    val preExtrapolation: ExtrapolationMode = ExtrapolationMode.CONSTANT,
    val postExtrapolation: ExtrapolationMode = ExtrapolationMode.CONSTANT,
    val visible: Boolean = true,
    val muted: Boolean = false,
    val locked: Boolean = false,
    val solo: Boolean = false,
    val colorArgb: Long = 0xFF38BDF8L
)

data class AnimationTrack(
    val id: String,
    val name: String,
    val targetKind: AnimationTargetKind,
    val targetObjectId: String,
    val targetBoneId: String? = null,
    val channels: List<AnimationChannel> = emptyList(),
    val quatRotationKeys: List<QuaternionKeyframe> = emptyList(),
    val useQuaternionRotation: Boolean = false,
    val muted: Boolean = false,
    val locked: Boolean = false,
    val expanded: Boolean = true
)

// ==================== CLIPS, MARKERS & EVENTS ====================

data class AnimationMarker(
    val id: String,
    val frame: Float,
    val name: String,
    val colorArgb: Long = 0xFFF59E0BL
)

data class AnimationEvent(
    val id: String,
    val frame: Float,
    val name: String,
    val category: String = "Gameplay", // Footstep, FX, Audio, Custom
    val payload: String = ""
)

data class AnimationClipData(
    val id: String,
    val name: String,
    val startFrame: Int = 1,
    val endFrame: Int = 120,
    val fps: Int = 24,
    val loopEnabled: Boolean = true,
    val tracks: List<AnimationTrack> = emptyList(),
    val layers: List<AnimationLayer> = listOf(AnimationLayer("layer_base", "Base Layer")),
    val markers: List<AnimationMarker> = emptyList(),
    val events: List<AnimationEvent> = emptyList(),
    val visemeTracks: List<VisemeTrack> = emptyList(),
    val audioTrack: AudioTrackRef? = null,
    val rootMotionSettings: RootMotionSettings = RootMotionSettings()
)

// ==================== ANIMATION LAYERS & BONE MASKS ====================

enum class AnimationBlendMode(val label: String) {
    OVERRIDE("Override"),
    ADDITIVE("Additive")
}

enum class BodyRegionMaskPreset(val label: String) {
    FULL_BODY("Full Body"),
    UPPER_BODY("Upper Body"),
    LOWER_BODY("Lower Body"),
    HEAD_FACE("Head & Face"),
    LEFT_ARM("Left Arm"),
    RIGHT_ARM("Right Arm"),
    HANDS_FINGERS("Hands & Fingers"),
    LEGS_FEET("Legs & Feet"),
    CUSTOM("Custom Bones")
}

data class BoneMask(
    val id: String,
    val name: String,
    val preset: BodyRegionMaskPreset = BodyRegionMaskPreset.FULL_BODY,
    val includedBoneIds: Set<String> = emptySet(),
    val invert: Boolean = false
)

data class AnimationLayer(
    val id: String,
    val name: String,
    val blendMode: AnimationBlendMode = AnimationBlendMode.OVERRIDE,
    val weight: Float = 1.0f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val locked: Boolean = false,
    val boneMask: BoneMask? = null,
    val tracks: List<AnimationTrack> = emptyList()
)

// ==================== MORPH TARGETS / SHAPE KEYS ====================

data class ShapeKeySpec(
    val id: String,
    val name: String,
    val weight: Float = 0f,
    val minWeight: Float = 0f,
    val maxWeight: Float = 1f,
    val muted: Boolean = false,
    // Vertex index -> (dx, dy, dz) packed as vertexIndices + deltaFloats for compact JSON & memory
    val vertexIndices: IntArray = IntArray(0),
    val positionDeltas: FloatArray = FloatArray(0), // 3 floats per entry in vertexIndices
    val normalDeltas: FloatArray = FloatArray(0),   // optional 3 floats per entry in vertexIndices
    val category: String = "Face" // Basis / Face / Expression / Viseme / Corrective
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShapeKeySpec) return false
        return id == other.id &&
            name == other.name &&
            weight == other.weight &&
            minWeight == other.minWeight &&
            maxWeight == other.maxWeight &&
            muted == other.muted &&
            category == other.category &&
            vertexIndices.contentEquals(other.vertexIndices) &&
            positionDeltas.contentEquals(other.positionDeltas) &&
            normalDeltas.contentEquals(other.normalDeltas)
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + name.hashCode()
        r = 31 * r + weight.toBits()
        r = 31 * r + vertexIndices.size
        r = 31 * r + positionDeltas.contentHashCode()
        return r
    }
}

// ==================== POSE LIBRARY ====================

data class BonePoseSnapshot(
    val boneId: String,
    val boneName: String,
    val locX: Float = 0f,
    val locY: Float = 0f,
    val locZ: Float = 0f,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val rotZ: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val scaleZ: Float = 1f,
    val ikFkBlend: Float = 1f
)

data class PoseAsset(
    val id: String,
    val name: String,
    val category: String = "General",
    val armatureProfile: SkeletonProfile = SkeletonProfile.HUMAN,
    val createdAt: Long = System.currentTimeMillis(),
    val bones: List<BonePoseSnapshot> = emptyList()
)

// ==================== CHARACTER & MOTION TOOLS ====================

data class RootMotionSettings(
    val enabled: Boolean = false,
    val rootBoneId: String? = null,
    val extractHorizontalTranslation: Boolean = true,
    val extractVerticalTranslation: Boolean = false,
    val extractYawRotation: Boolean = true,
    val strideScale: Float = 1.0f,
    val applyOffsetToArmatureObject: Boolean = true
)

data class MotionArcPoint(
    val frame: Float,
    val x: Float,
    val y: Float,
    val z: Float,
    val speed: Float = 0f
)

// ==================== RETARGETING ====================

enum class HumanoidCanonicalBone(val label: String, val aliases: List<String>) {
    HIPS("Hips / Pelvis", listOf("hips", "pelvis", "root_hips", "mixamorig:hips", "bip01 pelvis")),
    SPINE("Spine", listOf("spine", "spine_01", "mixamorig:spine", "spine1")),
    CHEST("Chest / Spine2", listOf("chest", "spine_02", "spine2", "upperchest", "mixamorig:spine2")),
    NECK("Neck", listOf("neck", "neck_01", "mixamorig:neck")),
    HEAD("Head", listOf("head", "mixamorig:head")),
    JAW("Jaw", listOf("jaw", "chin")),
    LEFT_SHOULDER("Shoulder L", listOf("clavicle.l", "shoulder.l", "leftshoulder", "clavicle_l", "mixamorig:leftshoulder")),
    LEFT_UPPER_ARM("Upper Arm L", listOf("upper_arm.l", "upperarm.l", "leftupperarm", "upperarm_l", "arm_l", "mixamorig:leftarm")),
    LEFT_FOREARM("Forearm L", listOf("forearm.l", "lowerarm.l", "leftlowerarm", "lowerarm_l", "mixamorig:leftforearm")),
    LEFT_HAND("Hand L", listOf("hand.l", "wrist.l", "lefthand", "hand_l", "mixamorig:lefthand")),
    RIGHT_SHOULDER("Shoulder R", listOf("clavicle.r", "shoulder.r", "rightshoulder", "clavicle_r", "mixamorig:rightshoulder")),
    RIGHT_UPPER_ARM("Upper Arm R", listOf("upper_arm.r", "upperarm.r", "rightupperarm", "upperarm_r", "arm_r", "mixamorig:rightarm")),
    RIGHT_FOREARM("Forearm R", listOf("forearm.r", "lowerarm.r", "rightlowerarm", "lowerarm_r", "mixamorig:rightforearm")),
    RIGHT_HAND("Hand R", listOf("hand.r", "wrist.r", "righthand", "hand_r", "mixamorig:righthand")),
    LEFT_THIGH("Thigh L", listOf("thigh.l", "upperleg.l", "leftupperleg", "thigh_l", "mixamorig:leftupleg")),
    LEFT_SHIN("Shin L", listOf("shin.l", "calf.l", "lowerleg.l", "leftlowerleg", "calf_l", "mixamorig:leftleg")),
    LEFT_FOOT("Foot L", listOf("foot.l", "ankle.l", "leftfoot", "foot_l", "mixamorig:leftfoot")),
    LEFT_TOE("Toe L", listOf("toe.l", "ball.l", "lefttoes", "toebase.l", "mixamorig:lefttoebase")),
    RIGHT_THIGH("Thigh R", listOf("thigh.r", "upperleg.r", "rightupperleg", "thigh_r", "mixamorig:rightupleg")),
    RIGHT_SHIN("Shin R", listOf("shin.r", "calf.r", "lowerleg.r", "rightlowerleg", "calf_r", "mixamorig:rightleg")),
    RIGHT_FOOT("Foot R", listOf("foot.r", "ankle.r", "rightfoot", "foot_r", "mixamorig:rightfoot")),
    RIGHT_TOE("Toe R", listOf("toe.r", "ball.r", "righttoes", "toebase.r", "mixamorig:righttoebase"))
}

data class BoneMappingEntry(
    val sourceBoneName: String,
    val targetBoneId: String?,
    val targetBoneName: String?,
    val canonicalTag: HumanoidCanonicalBone? = null,
    val confidence: Float = 1f,
    val manualOverride: Boolean = false
)

data class RetargetProfile(
    val id: String,
    val name: String,
    val sourceLabel: String,
    val targetArmatureId: String,
    val mappings: List<BoneMappingEntry> = emptyList(),
    val hipHeightRatio: Float = 1.0f,
    val preserveRootMotion: Boolean = true
)

data class RetargetingReport(
    val profile: RetargetProfile,
    val mappedCount: Int,
    val unmappedSourceBones: List<String>,
    val unmappedTargetBones: List<String>,
    val warnings: List<String>,
    val transferredKeyframes: Int
)

// ==================== FACIAL ANIMATION & LIP-SYNC ====================

enum class VisemeId(val label: String, val phonemes: String) {
    REST("Rest / Neutral", "sil"),
    MBP("M / B / P", "m, b, p"),
    FV("F / V", "f, v"),
    TH("TH", "th"),
    L("L", "l"),
    TD("T / D / N", "t, d, n"),
    KG("K / G", "k, g, ng"),
    CH_SH("CH / SH / J", "ch, sh, j"),
    S_Z("S / Z", "s, z"),
    WQ("W / OO", "w, oo"),
    R("R", "r"),
    AA("AA (Open Jaw)", "a, ah"),
    E("E (Spread)", "e, eh"),
    I("I (Wide)", "i, ee"),
    O("O (Round)", "o, oh"),
    U("U (Pucker)", "u, uh")
}

data class VisemeKeyframe(
    val id: String,
    val frame: Float,
    val viseme: VisemeId,
    val intensity: Float = 1.0f,
    val holdFrames: Float = 1.0f
)

data class VisemeTrack(
    val id: String,
    val targetObjectId: String,
    val keys: List<VisemeKeyframe> = emptyList(),
    val muted: Boolean = false
)

data class AudioTrackRef(
    val id: String,
    val fileName: String,
    val formatLabel: String = "WAV",
    val durationMs: Long = 0L,
    val sampleRateHz: Int = 44100,
    val channels: Int = 1,
    val startOffsetFrame: Float = 1f,
    val waveformPeaks: List<Float> = emptyList(),
    val summary: String = ""
)

data class ExpressionPreset(
    val id: String,
    val name: String,
    val shapeKeyWeights: Map<String, Float> = emptyMap(),
    val bonePoses: Map<String, Triple<Float, Float, Float>> = emptyMap(), // boneNamePattern -> rotXYZ
    val description: String = ""
)

data class FacialRigCapabilities(
    val targetMeshId: String?,
    val armatureId: String?,
    val shapeKeys: List<ShapeKeySpec>,
    val facialBones: List<Bone3D>,
    val hasShapeKeys: Boolean = shapeKeys.isNotEmpty(),
    val hasFacialBones: Boolean = facialBones.isNotEmpty(),
    val supportsFacialAnimation: Boolean = shapeKeys.isNotEmpty() || facialBones.isNotEmpty(),
    val capabilityMessage: String = ""
)

// ==================== MECHANICAL & VEHICLE RIG ANIMATION ====================

enum class MechanicalDriverKind(val label: String) {
    WHEEL_SPIN("Wheel Spin (from Travel)"),
    STEERING_PIVOT("Steering Pivot"),
    SUSPENSION_BOUNCE("Suspension Bounce"),
    PISTON_STROKE("Piston / Slider Stroke"),
    HINGE_DOOR("Hinge / Door Open-Close"),
    ROTOR_BLADE("Rotor / Fan Continuous Spin")
}

data class MechanicalDriverSpec(
    val id: String,
    val name: String,
    val kind: MechanicalDriverKind,
    val targetObjectId: String,
    val targetBoneId: String? = null,
    val driverSourceObjectId: String? = null,
    val axis: String = "X", // X, Y, Z
    val wheelRadiusMeters: Float = 0.34f,
    val steeringAngleDeg: Float = 0f,
    val suspensionTravelMeters: Float = 0.08f,
    val minLimit: Float = -35f,
    val maxLimit: Float = 35f,
    val rpmOrSpeed: Float = 120f,
    val currentValue: Float = 0f,
    val enabled: Boolean = true,
    val syncFollowPath: Boolean = false
) {
    val wheelCircumferenceMeters: Float get() = (2.0 * PI * wheelRadiusMeters.coerceAtLeast(0.05f)).toFloat()
}

// ==================== ANIMATION STATE MACHINE ====================

enum class AnimParamType(val label: String) {
    FLOAT("Float"),
    BOOL("Bool"),
    TRIGGER("Trigger")
}

data class AnimParameter(
    val id: String,
    val name: String,
    val type: AnimParamType = AnimParamType.FLOAT,
    val floatValue: Float = 0f,
    val boolValue: Boolean = false,
    val triggerPending: Boolean = false
)

enum class AnimComparisonOp(val symbol: String) {
    GREATER(">"),
    LESS("<"),
    EQUALS("=="),
    TRUE("is true"),
    FALSE("is false"),
    TRIGGERED("trigger")
}

data class AnimTransitionCondition(
    val parameterId: String,
    val op: AnimComparisonOp = AnimComparisonOp.GREATER,
    val threshold: Float = 0.1f
)

data class AnimStateNode(
    val id: String,
    val name: String,
    val clipId: String,
    val speed: Float = 1.0f,
    val loop: Boolean = true,
    val posX: Float = 0f,
    val posY: Float = 0f
)

data class AnimStateTransition(
    val id: String,
    val fromStateId: String,
    val toStateId: String,
    val blendDurationSec: Float = 0.25f,
    val hasExitTime: Boolean = false,
    val exitTimeNormalized: Float = 0.9f,
    val conditions: List<AnimTransitionCondition> = emptyList()
)

data class AnimationStateMachine(
    val id: String = "sm_main",
    val name: String = "Character Controller",
    val enabled: Boolean = false,
    val entryStateId: String? = null,
    val activeStateId: String? = null,
    val states: List<AnimStateNode> = emptyList(),
    val transitions: List<AnimStateTransition> = emptyList(),
    val parameters: List<AnimParameter> = listOf(
        AnimParameter("param_speed", "Speed", AnimParamType.FLOAT, floatValue = 0f),
        AnimParameter("param_jump", "Jump", AnimParamType.TRIGGER),
        AnimParameter("param_grounded", "IsGrounded", AnimParamType.BOOL, boolValue = true)
    )
)

// ==================== BAKING, CLEANUP & EXPORT DIAGNOSTICS ====================

enum class BakeOperationType(val label: String, val description: String) {
    IK_TO_FK("Bake IK to FK", "Samples constrained IK bone chains frame-by-frame into pure FK bone rotation/location keyframes."),
    FK_TO_IK("Bake FK to IK", "Samples FK limb pose positions into IK control target keyframes."),
    FLATTEN_LAYERS("Flatten Animation Layers", "Composites all active additive/override layers and bone masks into a single clean track set."),
    BAKE_MECHANICAL_DRIVERS("Bake Mechanical Drivers", "Samples wheel spin, steering, rotors, hinges, and pistons into editable transform keys."),
    BAKE_ROOT_MOTION("Bake Root Motion", "Transfers extracted root displacement directly onto object/root keyframes cleanly."),
    KEYFRAME_REDUCTION("Keyframe Reduction", "Removes redundant collinear keyframes within tolerance while preserving curve shape."),
    CURVE_SMOOTHING("Curve Smoothing", "Applies weighted neighbor smoothing across dense captured keys without clipping extreme peaks."),
    JITTER_REMOVAL("Jitter / Noise Cleanup", "Applies adaptive Savitzky-style smoothing to clean high-frequency mocap jitter."),
    EULER_UNWRAP("Euler Continuity Unwrap", "Eliminates 360° gimbal wrap flips across adjacent rotation keyframes.")
}

data class BakePreviewSummary(
    val operation: BakeOperationType,
    val affectedTracks: Int,
    val originalKeyframeCount: Int,
    val resultingKeyframeCount: Int,
    val frameRangeStart: Int,
    val frameRangeEnd: Int,
    val maxErrorEstimate: Float = 0f,
    val notes: String = ""
)

data class AnimationExportCompatibilityReport(
    val formatId: String,
    val formatLabel: String,
    val supportsClips: Boolean,
    val supportsSkeletonAnimation: Boolean,
    val supportsMorphTargetAnimation: Boolean,
    val supportsCustomInterpolation: Boolean,
    val clipCountExported: Int,
    val trackCountExported: Int,
    val preservedFeatures: List<String>,
    val lostOrSampledFeatures: List<String>,
    val warnings: List<String>
)

// ==================== WORKSPACE ANIMATION SUB-MODES & EVALUATED STATE ====================

enum class AnimWorkspaceSubTab(val label: String) {
    TIMELINE("Timeline"),
    DOPE_SHEET("Dope Sheet"),
    GRAPH_EDITOR("Graph / F-Curve"),
    CLIPS("Clips & Markers"),
    LAYERS("Layers & Masks"),
    POSES("Pose Library"),
    CHARACTER_RETARGET("Retarget & Mocap"),
    FACIAL_LIPSYNC("Facial & Lip-Sync"),
    SHAPE_KEYS("Shape Keys"),
    MECHANICAL("Mechanical Rig"),
    STATE_MACHINE("State Machine"),
    BAKE_CLEANUP("Bake & Cleanup")
}

data class AnimTimelinePreferences(
    val playbackSpeed: Float = 1.0f,
    val autoKeyEnabled: Boolean = false,
    val showSecondsInRuler: Boolean = false,
    val showMotionArcs: Boolean = false,
    val enableSnapToFrames: Boolean = true,
    val previewAudioScrub: Boolean = true,
    val liveRetargetingScale: Float = 1.0f
)

data class EvaluatedTransform3D(
    val locX: Double,
    val locY: Double,
    val locZ: Double,
    val rotX: Float,
    val rotY: Float,
    val rotZ: Float,
    val scaleX: Double,
    val scaleY: Double,
    val scaleZ: Double
)
