package com.heaven.editor.studio.android.domain.model

enum class Mode3D(val label: String) {
    OBJECT("Object"),
    EDIT("Edit"),
    SCULPT("Sculpt"),
    SKELETON("Skeleton"),
    RIGGING("Rigging"),
    UV_EDIT("UV Edit"),
    TEXTURE_PAINT("Tex Paint"),
    ANIMATE("Animate")
}

enum class ViewportDisplayMode(val label: String) {
    WIREFRAME("Wireframe"),
    SOLID("Solid"),
    MATERIAL_PREVIEW("Material"),
    RENDERED_PREVIEW("Rendered"),
    X_RAY("X-Ray")
}

enum class ProjectionMode(val label: String) {
    PERSPECTIVE("Perspective"),
    ORTHOGRAPHIC("Orthographic")
}

enum class TransformTool3D(val label: String) {
    SELECT("Select"),
    MOVE("Move"),
    ROTATE("Rotate"),
    SCALE("Scale")
}

enum class SidePanel3D {
    NONE,
    LEFT,
    RIGHT
}

enum class LeftPanelPage3D(val title: String) {
    MAIN_MENU("Tools & Scene"),
    OBJECT_CREATION("Object Creation"),
    PRIMITIVE_SHAPES("Primitive Shapes"),
    PRIMITIVE_SETTINGS("Primitive Settings"),
    PROCEDURAL_CREATE("Procedural & Array"),
    CURVE_SPLINE("Curves & Splines"),
    CHARACTER_STUDIO("Character Studio"),
    VEHICLE_STUDIO("Vehicle Studio"),
    ENVIRONMENT_STUDIO("Environment Studio"),
    SCENE_HIERARCHY("Scene Hierarchy"),
    OBJECT_SELECTION("Object Selection"),
    EDIT_MODE("Edit Mode"),
    MESH_EDITING("Mesh Editing"),
    BOOLEAN_HARD_SURFACE("Boolean & Hard Surface"),
    SCULPTING("Sculpting"),
    MODIFIERS("Modifiers"),
    RETOPOLOGY_CLEANUP("Retopology & Cleanup"),
    SKELETON_STUDIO("Skeleton & Bones"),
    RIGGING_STUDIO("Rigging & Weights"),
    IK_CONSTRAINTS_STUDIO("IK / FK & Constraints"),
    RIG_VALIDATION_POSE("Validation & Pose Test"),
    UV_UNWRAP_STUDIO("UV Unwrap & Maps"),
    UV_SEAMS_ISLANDS("Seams & Islands"),
    UV_PACK_DENSITY("Packing & Texel Density"),
    UV_VALIDATION_PREP("UV Validation & Prep"),
    MATERIAL_STUDIO("Material Studio"),
    TEXTURE_PAINT_STUDIO("Texture & Paint"),
    TEXTURE_BAKE_STUDIO("Bake & Optimize"),
    ANIMATION_STUDIO("Animation Studio")
}

enum class RightPanelPage3D(val title: String) {
    MAIN_MENU("Properties"),
    TRANSFORM("Transform"),
    PIVOT_SNAPPING("Pivot & Snapping"),
    GEOMETRY("Geometry Properties"),
    MATERIAL("Material Properties"),
    SHADER_NODES("Shader Node Graph"),
    MODIFIER_SETTINGS("Modifier Settings"),
    BONE_RIG_PROPERTIES("Bone & Rig Properties"),
    UV_PROPERTIES("UV Properties"),
    VISIBILITY("Visibility & Lock"),
    RENDER_VIEWPORT("Render & Viewport"),
    ANIMATION("Animation Timeline"),
    AI_CREATE("AI Create")
}

enum class AxisConstraint3D(val label: String) {
    X("X"),
    Y("Y"),
    Z("Z"),
    ALL("All")
}

enum class TransformOrientation(val label: String) {
    GLOBAL("Global"),
    LOCAL("Local"),
    NORMAL("Normal"),
    VIEW("View")
}

enum class BooleanOperation(val label: String) {
    UNION("Union"),
    DIFFERENCE("Difference"),
    INTERSECTION("Intersection")
}

enum class BottomOp3D(val label: String) {
    SELECT("Select"),
    MOVE("Move"),
    ROTATE("Rotate"),
    SCALE("Scale"),
    STRETCH("Stretch"),
    TAPER("Taper"),
    UNIFORM_THICKNESS("Thickness"),
    EXTRUDE("Extrude"),
    INSET("Inset"),
    BEVEL("Bevel"),
    SUBDIVIDE("Subdivide"),
    LOOP_CUT("Loop Cut"),
    KNIFE("Knife"),
    PROPORTIONAL("Proportional"),
    SYMMETRY_SCALE("Sym Scale"),
    AXIS_CONSTRAINT("Axis"),
    SNAP("Snap"),
    FOCUS("Focus"),
    FRAME_ALL("Frame")
}

enum class PivotMode(val label: String) {
    MEDIAN_POINT("Median Point"),
    INDIVIDUAL_ORIGINS("Individual Origins"),
    CURSOR_3D("3D Cursor"),
    OBJECT_ORIGIN("Object Origin")
}

enum class SnapMode(val label: String) {
    NONE("Off"),
    GRID("Grid"),
    VERTEX("Vertex"),
    EDGE("Edge"),
    FACE("Face"),
    INCREMENT("Increment"),
    ANGLE("Angle"),
    SURFACE("Surface")
}

enum class AxisViewPreset(val label: String) {
    FRONT("Front"),
    BACK("Back"),
    LEFT("Left"),
    RIGHT("Right"),
    TOP("Top"),
    BOTTOM("Bottom")
}

enum class PrimitiveType(
    val label: String,
    val description: String,
    val defaultParamA: Float,
    val paramALabel: String,
    val defaultParamB: Int,
    val paramBLabel: String
) {
    CUBE("Cube", "Box primitive with adjustable width, height, depth, and cuts", 1.5f, "Size", 1, "Subdivisions"),
    UV_SPHERE("UV Sphere", "Latitude/longitude segmented sphere", 1.0f, "Radius", 16, "Segments"),
    ICOSPHERE("Icosphere", "Uniform geodesic icosahedron sphere", 1.0f, "Radius", 2, "Subdivisions"),
    PLANE("Plane", "Flat rectangular quad surface", 2.5f, "Size", 2, "Subdivisions"),
    CIRCLE("Circle", "Flat polygon circle or N-gon cap", 1.0f, "Radius", 24, "Vertices"),
    CYLINDER("Cylinder", "Circular extruded cylinder with caps", 0.8f, "Radius", 20, "Segments"),
    CONE("Cone", "Tapered cone solid with base cap", 0.9f, "Radius", 20, "Vertices"),
    TORUS("Torus", "Revolved donut ring primitive", 1.0f, "Major Radius", 24, "Segments"),
    CAPSULE("Capsule", "Rounded hemisphere-capped cylinder", 0.6f, "Radius", 16, "Segments"),
    SPHERE("Sphere", "Normalized quad-cube sphere with clean quad topology", 1.0f, "Radius", 3, "Resolution"),
    PYRAMID("Pyramid", "Tapered square/polygonal pyramid solid", 1.2f, "Base Size", 4, "Sides"),
    GRID("Grid", "Multi-resolution deformable quad grid", 4.0f, "Width", 10, "Resolution"),
    TUBE("Tube", "Hollow cylindrical pipe with wall thickness", 1.0f, "Outer Radius", 20, "Segments"),
    CUSTOM_POLYGON("Custom Polygon", "Extrudable custom N-sided or custom profile polygon", 1.0f, "Radius", 6, "Sides")
}

data class PrimitiveParams(
    val width: Float = 1.5f,
    val height: Float = 1.5f,
    val depth: Float = 1.5f,
    val radius: Float = 1.0f,
    val innerRadius: Float = 0.65f,
    val segments: Int = 20,
    val rings: Int = 12,
    val resolution: Int = 4,
    val subdivisions: Int = 1,
    val sides: Int = 6,
    val polygonPoints: List<Float> = emptyList() // flat (x, z) coordinates for CUSTOM_POLYGON
)

enum class ObjectKind3D(val label: String) {
    MESH("Mesh"),
    LIGHT("Light"),
    CAMERA("Camera"),
    EMPTY("Empty / Group"),
    CURVE("Curve"),
    ARMATURE("Skeleton")
}

enum class CurveSplineType(val label: String) {
    BEZIER("Bezier"),
    NURBS("NURBS"),
    POLY("Poly")
}

data class CurveControlPoint(
    val x: Float,
    val y: Float,
    val z: Float,
    val handleInX: Float = x - 0.35f,
    val handleInY: Float = y,
    val handleInZ: Float = z,
    val handleOutX: Float = x + 0.35f,
    val handleOutY: Float = y,
    val handleOutZ: Float = z,
    val weight: Float = 1.0f
)

data class CurveData(
    val splineType: CurveSplineType = CurveSplineType.BEZIER,
    val points: List<CurveControlPoint> = listOf(
        CurveControlPoint(-1.5f, 0f, 0f, -2.0f, 0f, 0f, -0.8f, 0f, 0.8f),
        CurveControlPoint(0f, 0.8f, 0.6f, -0.6f, 0.8f, 0.4f, 0.6f, 0.8f, 0.8f),
        CurveControlPoint(1.5f, 0f, 0f, 0.8f, 0f, -0.8f, 2.0f, 0f, 0f)
    ),
    val closed: Boolean = false,
    val resolution: Int = 12,
    val extrudeDepth: Float = 0.0f,
    val bevelRadius: Float = 0.08f,
    val bevelResolution: Int = 6
)

enum class LightType(val label: String) {
    POINT("Point"),
    SPOT("Spot"),
    AREA("Area"),
    DIRECTIONAL("Directional")
}

// Double-precision world location & scale so multi-kilometer+ worlds never lose coordinate precision
data class Transform3D(
    val locX: Double = 0.0,
    val locY: Double = 0.0,
    val locZ: Double = 0.0,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val rotZ: Float = 0f,
    val scaleX: Double = 1.0,
    val scaleY: Double = 1.0,
    val scaleZ: Double = 1.0
)

enum class ModifierType(val label: String, val isPreviewInteractive: Boolean = true) {
    MIRROR("Mirror", true),
    ARRAY("Array", true),
    BEVEL("Bevel", true),
    SOLIDIFY("Solidify", true),
    SUBDIVISION("Subdivision", true),
    BOOLEAN("Boolean", true),
    REMESH("Remesh", true),
    DECIMATE("Decimate", true),
    SMOOTH("Smooth", true),
    WEIGHTED_NORMAL("Weighted Normal", true),
    WIREFRAME("Wireframe", true),
    DISPLACE("Displace", true),
    SHRINKWRAP("Shrinkwrap", true),
    SIMPLE_DEFORM("Simple Deform", true),
    LATTICE_DEFORM("Lattice Deform", true)
}

data class Modifier3D(
    val id: String,
    val type: ModifierType,
    val enabled: Boolean = true,
    val paramInt: Int = 2,
    val paramFloat: Float = 0.25f,
    val axis: String = "X",
    val paramFloat2: Float = 0.0f,
    val paramInt2: Int = 1,
    val targetObjectId: String? = null,
    val mode: String = "",
    val subMode: String = ""
)

data class TextureSlot3D(
    val channel: String,
    val assignedLabel: String = "None (Unassigned)",
    val resolution: String = "1K",
    val uvChannel: Int = 0
)

data class MaterialSlot3D(
    val id: String,
    val name: String,
    val baseColorArgb: Long = 0xFFB8B8B8,
    val alpha: Float = 1.0f,
    val metallic: Float = 0.1f,
    val roughness: Float = 0.55f,
    val specular: Float = 0.5f,
    val emissionArgb: Long = 0xFF000000,
    val emissionStrength: Float = 0f,
    val normalMapLabel: String = "PBR Micro-Normal",
    val textureResolution: String = "1K",
    val uvChannel: Int = 0,
    // Phase 5 PBR, Workflows, Texture Maps, UV Transform, Layering & Shader Node Graph
    val workflow: PbrWorkflowMode = PbrWorkflowMode.METALLIC_ROUGHNESS,
    val specularTintArgb: Long = 0xFFFFFFFF,
    val glossiness: Float = 0.45f,
    val ior: Float = 1.5f,
    val transmission: Float = 0f,
    val clearcoat: Float = 0f,
    val clearcoatRoughness: Float = 0.1f,
    val sheen: Float = 0f,
    val sheenTintArgb: Long = 0xFFFFFFFF,
    val sheenRoughness: Float = 0.5f,
    val aoStrength: Float = 1.0f,
    val normalScale: Float = 1.0f,
    val heightScale: Float = 0.05f,
    val displacementStrength: Float = 0f,
    val doubleSided: Boolean = false,
    val alphaMode: MaterialAlphaMode = MaterialAlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val textureBindings: Map<TextureMapChannel, TextureMapSlotBinding> = emptyMap(),
    val uvTransform: TextureUvTransform = TextureUvTransform(),
    val materialLayers: List<MaterialLayerSpec> = emptyList(),
    val shaderGraph: ShaderNodeGraph? = null,
    val useShaderGraph: Boolean = false,
    val presetId: String? = null,
    val category: MaterialPresetCategory = MaterialPresetCategory.METALS
) {
    fun textureIdFor(channel: TextureMapChannel): String? = textureBindings[channel]?.textureId
    fun bindingFor(channel: TextureMapChannel): TextureMapSlotBinding? = textureBindings[channel]
}

data class LightProperties3D(
    val lightType: LightType = LightType.POINT,
    val colorArgb: Long = 0xFFFFF7ED,
    val intensity: Float = 1.5f,
    val sizeRadius: Float = 0.5f,
    val spotAngleDeg: Float = 45f,
    val castShadows: Boolean = true
)

data class CameraObjectProperties3D(
    val projection: ProjectionMode = ProjectionMode.PERSPECTIVE,
    val focalLengthMm: Float = 35f,
    val fovDeg: Float = 50f,
    val clipNear: Float = 0.1f,
    val clipFar: Float = 50_000f
)

data class CustomMeshData(
    val meshId: String,
    val vertices: FloatArray,
    val normals: FloatArray,
    val triangleIndices: ShortArray,
    val wireIndices: ShortArray,
    val vertexColors: FloatArray? = null,
    val doubleSided: Boolean = false,
    val sourceSummary: String = "",
    val symmetryAxis: String = "X",
    val symmetryScore: Float = 1f,
    val uvs: FloatArray? = null,
    val polyCounts: IntArray? = null,
    val polyIndices: IntArray? = null,
    val creaseEdges: LongArray? = null,
    val creaseWeights: FloatArray? = null,
    val vertexCreases: FloatArray? = null,
    val sculptMask: FloatArray? = null,
    val geometryRevision: Long = 0L
) {
    val vertexCount: Int get() = vertices.size / 3
    val triangleCount: Int get() = triangleIndices.size / 3
    val edgeCount: Int get() = wireIndices.size / 2
    val polygonFaceCount: Int get() = polyCounts?.size ?: triangleCount

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomMeshData) return false
        return meshId == other.meshId &&
            geometryRevision == other.geometryRevision &&
            doubleSided == other.doubleSided &&
            sourceSummary == other.sourceSummary &&
            symmetryAxis == other.symmetryAxis &&
            symmetryScore == other.symmetryScore &&
            vertices.contentEquals(other.vertices) &&
            normals.contentEquals(other.normals) &&
            triangleIndices.contentEquals(other.triangleIndices) &&
            wireIndices.contentEquals(other.wireIndices) &&
            (vertexColors?.contentEquals(other.vertexColors) ?: (other.vertexColors == null)) &&
            (uvs?.contentEquals(other.uvs) ?: (other.uvs == null)) &&
            (polyCounts?.contentEquals(other.polyCounts) ?: (other.polyCounts == null)) &&
            (polyIndices?.contentEquals(other.polyIndices) ?: (other.polyIndices == null)) &&
            (creaseEdges?.contentEquals(other.creaseEdges) ?: (other.creaseEdges == null)) &&
            (creaseWeights?.contentEquals(other.creaseWeights) ?: (other.creaseWeights == null)) &&
            (vertexCreases?.contentEquals(other.vertexCreases) ?: (other.vertexCreases == null)) &&
            (sculptMask?.contentEquals(other.sculptMask) ?: (other.sculptMask == null))
    }

    override fun hashCode(): Int {
        var result = meshId.hashCode()
        result = 31 * result + geometryRevision.hashCode()
        result = 31 * result + vertices.size
        result = 31 * result + triangleIndices.size
        result = 31 * result + wireIndices.size
        result = 31 * result + doubleSided.hashCode()
        return result
    }
}

data class SceneObject3D(
    val id: String,
    val name: String,
    val kind: ObjectKind3D,
    val primitiveType: PrimitiveType? = null,
    val paramA: Float = 1f,
    val paramB: Int = 16,
    val collection: String = "Scene Collection",
    val parentId: String? = null,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val transform: Transform3D = Transform3D(),
    val materialId: String? = null,
    val modifiers: List<Modifier3D> = emptyList(),
    val lightProps: LightProperties3D? = null,
    val cameraProps: CameraObjectProperties3D? = null,
    val vertexOffsetScale: Float = 0f,
    val taperFactor: Float = 0f,
    val extraSubdivisions: Int = 0,
    val instanceCount: Int = 1,
    val instanceSpacing: Double = 4.0,
    val lodBias: Float = 1.0f,
    val customMesh: CustomMeshData? = null,
    val primitiveParams: PrimitiveParams? = null,
    val curveData: CurveData? = null,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val pivotZ: Float = 0f,
    val isCompoundGroup: Boolean = false,
    val joinedSourceSnapshots: List<String> = emptyList(),
    val armatureData: ArmatureData? = null,
    val rigBinding: MeshRigBinding? = null,
    val uvData: MeshUvData? = null,
    // Phase 5 Multi-material & per-face material assignment
    val materialIds: List<String> = emptyList(),
    val faceMaterialIndices: IntArray? = null,
    // Phase 6 Morph Targets / Shape Keys
    val shapeKeys: List<ShapeKeySpec> = emptyList()
) {
    fun allAssignedMaterialIds(): List<String> {
        val out = LinkedHashSet<String>()
        materialId?.let { if (it.isNotBlank()) out.add(it) }
        materialIds.forEach { if (it.isNotBlank()) out.add(it) }
        return out.toList()
    }

    fun materialIdForFace(faceIndex: Int): String? {
        val slotList = allAssignedMaterialIds()
        if (slotList.isEmpty()) return null
        val fmi = faceMaterialIndices
        val slotIdx = if (fmi != null && faceIndex in fmi.indices) fmi[faceIndex].coerceIn(0, slotList.lastIndex) else 0
        return slotList[slotIdx]
    }
}

enum class EditSelectionMode(val label: String) {
    VERTEX("Vertex"),
    EDGE("Edge"),
    FACE("Face")
}

enum class EditTool3D(val label: String, val isStagedPreview: Boolean = false) {
    ADD_VERTEX("Add Vertex", false),
    ADD_EDGE_FACE("Edge / Face", false),
    EXTRUDE("Extrude", false),
    EXTRUDE_INDIVIDUAL("Extrude Indiv.", false),
    INSET("Inset", false),
    INSET_INDIVIDUAL("Inset Indiv.", false),
    BEVEL("Bevel", false),
    SUBDIVIDE("Subdivide", false),
    UNSUBDIVIDE("Un-Subdivide", false),
    LOOP_CUT("Loop Cut", false),
    KNIFE("Knife Cut", false),
    BISECT("Bisect", false),
    CONNECT("Connect", false),
    BRIDGE("Bridge Loops", false),
    FILL("Fill", false),
    GRID_FILL("Grid Fill", false),
    POKE("Poke Faces", false),
    SPIN("Spin", false),
    SCREW("Screw", false),
    EDGE_SLIDE("Edge Slide", false),
    VERTEX_SLIDE("Vertex Slide", false),
    FACE_SLIDE("Face Slide", false),
    EDGE_OFFSET("Edge Offset", false),
    DUPLICATE_GEOMETRY("Duplicate", false),
    MIRROR_EDIT("Mirror Geom", false),
    SHEAR("Shear", false),
    SHRINK_FATTEN("Shrink/Fatten", false),
    PUSH_PULL("Push / Pull", false),
    MERGE("Merge", false),
    WELD("Weld", false),
    DISSOLVE("Dissolve", false),
    EDGE_CREASE("Edge Crease", false),
    VERTEX_CREASE("Vertex Crease", false),
    TRIANGULATE("Triangulate", false),
    QUADRANGULATE("Quadrangulate", false),
    RECALCULATE_NORMALS("Recalc Normals", false),
    FLIP_NORMALS("Flip Normals", false),
    SMOOTH("Smooth", false),
    RANDOMIZE("Randomize", false),
    FLATTEN("Flatten", false),
    DECIMATE("Decimate", false),
    REMESH("Remesh", false),
    RETOPOLOGY("Retopology", false),
    CLEANUP("Mesh Cleanup", false),
    SPLIT("Split", false),
    SEPARATE("Separate", false),
    DELETE_COMPONENTS("Delete", false)
}

enum class SculptFalloffType(val label: String) {
    SMOOTH("Smooth"),
    LINEAR("Linear"),
    SHARP("Sharp"),
    CONSTANT("Constant")
}

enum class SculptBrushType(val label: String) {
    DRAW("Draw"),
    DRAW_SHARP("Draw Sharp"),
    CLAY("Clay"),
    CLAY_STRIPS("Clay Strips"),
    CLAY_THUMB("Clay Thumb"),
    INFLATE("Inflate"),
    DEFLATE("Deflate"),
    GRAB("Grab"),
    MOVE("Move"),
    SMOOTH("Smooth"),
    FLATTEN("Flatten"),
    SCRAPE("Scrape"),
    PINCH("Pinch"),
    CREASE("Crease"),
    BLOB("Blob"),
    SNAKE_HOOK("Snake Hook"),
    MASK("Mask"),
    PAINT_MASK("Paint Mask"),
    ELASTIC_DEFORM("Elastic Deform")
}

enum class KeyframeInterpolation(val label: String) {
    LINEAR("Linear"),
    BEZIER("Bezier"),
    CONSTANT("Constant")
}

data class Keyframe3D(
    val id: String,
    val objectId: String,
    val frame: Int,
    val locX: Double,
    val locY: Double,
    val locZ: Double,
    val rotX: Float,
    val rotY: Float,
    val rotZ: Float,
    val scaleX: Double,
    val scaleY: Double,
    val scaleZ: Double,
    val interpolation: KeyframeInterpolation = KeyframeInterpolation.BEZIER
)

data class AnimationClip3D(
    val id: String,
    val name: String,
    val startFrame: Int = 1,
    val endFrame: Int = 120
)

data class Environment3DState(
    val backgroundArgb: Long = 0xFF303030,
    val ambientStrength: Float = 0.45f,
    val renderQuality: String = "Preview",
    val renderResolution: String = "1920x1080",
    val renderSamples: Int = 32,
    val transparentBackground: Boolean = false
)

data class Camera3DState(
    val targetX: Double = 0.0,
    val targetY: Double = 0.0,
    val targetZ: Double = 0.0,
    val yawDeg: Float = 38f,
    val pitchDeg: Float = 26f,
    val distance: Double = 7.5,
    val orthoScale: Double = 4.5,
    val fovDeg: Float = 48f,
    val projection: ProjectionMode = ProjectionMode.PERSPECTIVE
)

data class LargeWorldSettings(
    val chunkSizeMeters: Double = 256.0,
    val floatingOriginEnabled: Boolean = true,
    val originRebaseThresholdMeters: Double = 512.0,
    val frustumCullingEnabled: Boolean = true,
    val occlusionCullingEnabled: Boolean = true,
    val lodEnabled: Boolean = true,
    val gpuInstancingEnabled: Boolean = true,
    val customRenderDistanceMeters: Double? = null
)

data class Workspace3DDocument(
    val objects: List<SceneObject3D> = emptyList(),
    val materials: List<MaterialSlot3D> = emptyList(),
    val keyframes: List<Keyframe3D> = emptyList(),
    val clips: List<AnimationClip3D> = listOf(AnimationClip3D("clip_1", "Action_01", 1, 120)),
    val activeClipId: String = "clip_1",
    val currentFrame: Int = 1,
    val startFrame: Int = 1,
    val endFrame: Int = 120,
    val fps: Int = 24,
    val loopPlayback: Boolean = true,
    val displayMode: ViewportDisplayMode = ViewportDisplayMode.SOLID,
    val showGrid: Boolean = true,
    val showAxes: Boolean = true,
    val showNormals: Boolean = false,
    val pivotMode: PivotMode = PivotMode.MEDIAN_POINT,
    val snapMode: SnapMode = SnapMode.NONE,
    val camera: Camera3DState = Camera3DState(),
    val environment: Environment3DState = Environment3DState(),
    val largeWorld: LargeWorldSettings = LargeWorldSettings(),
    // Phase 5 Project-level Texture Assets & Material Preview Channel
    val textures: List<TextureAsset> = emptyList(),
    val materialPreviewChannel: MaterialPreviewChannel = MaterialPreviewChannel.COMBINED_PBR,
    // Phase 6 3D Animation Engine State
    val animationClips: List<AnimationClipData> = listOf(AnimationClipData("clip_1", "Action_01", 1, 120)),
    val poseLibrary: List<PoseAsset> = emptyList(),
    val retargetProfiles: List<RetargetProfile> = emptyList(),
    val mechanicalDrivers: List<MechanicalDriverSpec> = emptyList(),
    val stateMachine: AnimationStateMachine = AnimationStateMachine(),
    val animPreferences: AnimTimelinePreferences = AnimTimelinePreferences()
)
