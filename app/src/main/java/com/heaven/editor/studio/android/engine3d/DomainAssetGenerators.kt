package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.MaterialSlot3D
import com.heaven.editor.studio.android.domain.model.ObjectKind3D
import com.heaven.editor.studio.android.domain.model.PrimitiveParams
import com.heaven.editor.studio.android.domain.model.PrimitiveType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import com.heaven.editor.studio.android.domain.model.Transform3D
import kotlin.math.*

data class GeneratedAssembly(
    val objects: List<SceneObject3D>,
    val materials: List<MaterialSlot3D>
)

/**
 * Multi-Part Domain Generators (Parts 7, 8 & 9):
 * - Human Character Studio (hierarchical anatomical skeleton + optional fingers, hair & clothing)
 * - Sports Hypercar Studio (multi-part body, bumpers, glass, lights, mirrors, wing, interior & 4 wheels/tires/rims/brakes)
 * - Environmental Modeling (procedural branching trees, displaced rocks, sculptable terrain, prop scatter)
 */
object DomainAssetGenerators {

    fun generateHumanCharacter(
        idPrefix: String,
        originX: Double = 0.0,
        originY: Double = 0.0,
        originZ: Double = 0.0,
        scale: Float = 1.0f,
        includeFingers: Boolean = true,
        includeClothing: Boolean = true,
        includeHair: Boolean = true
    ): GeneratedAssembly {
        val matSkin = MaterialSlot3D("${idPrefix}_skin", "Human Skin", baseColorArgb = 0xFFE6B89C, roughness = 0.58f, metallic = 0.02f)
        val matEye = MaterialSlot3D("${idPrefix}_eye", "Eye Iris", baseColorArgb = 0xFF38BDF8, roughness = 0.15f, metallic = 0.05f)
        val matHair = MaterialSlot3D("${idPrefix}_hair", "Dark Hair", baseColorArgb = 0xFF292524, roughness = 0.72f, metallic = 0.04f)
        val matCloth = MaterialSlot3D("${idPrefix}_cloth", "Apparel Jacket", baseColorArgb = 0xFF1E3A8A, roughness = 0.78f, metallic = 0.05f)
        val matPants = MaterialSlot3D("${idPrefix}_pants", "Apparel Trousers", baseColorArgb = 0xFF1F2937, roughness = 0.82f, metallic = 0.03f)
        val matTeeth = MaterialSlot3D("${idPrefix}_teeth", "Teeth Enamel", baseColorArgb = 0xFFF8FAFC, roughness = 0.25f, metallic = 0.02f)

        val rootId = "${idPrefix}_root"
        val pelvisId = "${idPrefix}_pelvis"
        val torsoId = "${idPrefix}_torso"
        val neckId = "${idPrefix}_neck"
        val headId = "${idPrefix}_head"

        val objs = ArrayList<SceneObject3D>()
        fun part(
            suffix: String,
            name: String,
            parent: String,
            prim: PrimitiveType,
            paramA: Float,
            paramB: Int,
            pp: PrimitiveParams? = null,
            lx: Double = 0.0, ly: Double = 0.0, lz: Double = 0.0,
            rx: Float = 0f, ry: Float = 0f, rz: Float = 0f,
            sx: Double = 1.0, sy: Double = 1.0, sz: Double = 1.0,
            matId: String = matSkin.id,
            taper: Float = 0f
        ): SceneObject3D = SceneObject3D(
            id = "${idPrefix}_$suffix",
            name = name,
            kind = ObjectKind3D.MESH,
            primitiveType = prim,
            paramA = paramA,
            paramB = paramB,
            collection = "Character Rig",
            parentId = parent,
            transform = Transform3D(lx, ly, lz, rx, ry, rz, sx, sy, sz),
            materialId = matId,
            primitiveParams = pp,
            taperFactor = taper
        )

        objs += SceneObject3D(
            id = rootId,
            name = "Human_Character_Root",
            kind = ObjectKind3D.EMPTY,
            collection = "Character Rig",
            transform = Transform3D(originX, originY, originZ, 0f, 0f, 0f, scale.toDouble(), scale.toDouble(), scale.toDouble())
        )

        objs += part("pelvis", "Pelvis", rootId, PrimitiveType.CAPSULE, 0.22f, 14, ly = 1.0, sx = 1.15, sy = 0.72, sz = 0.82, matId = if (includeClothing) matPants.id else matSkin.id)
        objs += part("torso", "Torso", pelvisId, PrimitiveType.CAPSULE, 0.26f, 16, ly = 0.34, sx = 1.25, sy = 1.15, sz = 0.80, matId = if (includeClothing) matCloth.id else matSkin.id, taper = -0.22f)
        objs += part("neck", "Neck", torsoId, PrimitiveType.CYLINDER, 0.09f, 12, ly = 0.34, sy = 0.55)
        objs += part("head", "Head", neckId, PrimitiveType.SPHERE, 0.165f, 3, ly = 0.21, sx = 0.88, sy = 1.12, sz = 0.96)
        objs += part("eye_l", "Eye_L", headId, PrimitiveType.UV_SPHERE, 0.025f, 10, lx = 0.055, ly = 0.025, lz = 0.135, matId = matEye.id)
        objs += part("eye_r", "Eye_R", headId, PrimitiveType.UV_SPHERE, 0.025f, 10, lx = -0.055, ly = 0.025, lz = 0.135, matId = matEye.id)
        objs += part("brow_l", "Eyebrow_L", headId, PrimitiveType.CAPSULE, 0.012f, 8, lx = 0.055, ly = 0.068, lz = 0.145, rz = 90f, sy = 1.2, matId = matHair.id)
        objs += part("brow_r", "Eyebrow_R", headId, PrimitiveType.CAPSULE, 0.012f, 8, lx = -0.055, ly = 0.068, lz = 0.145, rz = 90f, sy = 1.2, matId = matHair.id)
        objs += part("nose", "Nose", headId, PrimitiveType.PYRAMID, 0.032f, 4, lx = 0.0, ly = -0.01, lz = 0.16, rx = 85f, sy = 0.7)
        objs += part("teeth", "Teeth_Jaw", headId, PrimitiveType.CUBE, 0.07f, 1, lx = 0.0, ly = -0.075, lz = 0.12, sx = 1.0, sy = 0.35, sz = 0.45, matId = matTeeth.id)

        if (includeHair) {
            objs += part("hair", "Hair_Sculpt", headId, PrimitiveType.SPHERE, 0.175f, 2, lx = 0.0, ly = 0.045, lz = -0.02, sx = 0.95, sy = 0.95, sz = 1.04, matId = matHair.id)
        }

        // Arms & Hands
        for (side in listOf(1.0, -1.0)) {
            val tag = if (side > 0) "L" else "R"
            val upperId = "${idPrefix}_upper_arm_$tag"
            val foreId = "${idPrefix}_forearm_$tag"
            val handId = "${idPrefix}_hand_$tag"
            objs += part("upper_arm_$tag", "UpperArm_$tag", torsoId, PrimitiveType.CAPSULE, 0.07f, 12, lx = side * 0.35, ly = 0.14, rz = (side * -14).toFloat(), sy = 1.15, matId = if (includeClothing) matCloth.id else matSkin.id)
            objs += part("forearm_$tag", "Forearm_$tag", upperId, PrimitiveType.CAPSULE, 0.058f, 12, ly = -0.28, sy = 1.1)
            objs += part("hand_$tag", "Hand_$tag", foreId, PrimitiveType.CUBE, 0.09f, 1, ly = -0.22, sx = 0.55, sy = 1.1, sz = 0.9)
            if (includeFingers) {
                val fNames = listOf("Thumb", "Index", "Middle", "Ring", "Pinky")
                for ((fi, fname) in fNames.withIndex()) {
                    val fz = (fi - 2) * 0.021
                    val fy = if (fi == 0) -0.035 else -0.085
                    val fx = if (fi == 0) side * -0.035 else 0.0
                    objs += part("finger_${tag}_$fi", "${fname}_$tag", handId, PrimitiveType.CAPSULE, 0.011f, 8, lx = fx, ly = fy, lz = fz, sy = if (fi == 0) 0.7 else 1.0)
                }
            }
        }

        // Legs & Feet
        for (side in listOf(1.0, -1.0)) {
            val tag = if (side > 0) "L" else "R"
            val thighId = "${idPrefix}_thigh_$tag"
            val shinId = "${idPrefix}_shin_$tag"
            objs += part("thigh_$tag", "Thigh_$tag", pelvisId, PrimitiveType.CAPSULE, 0.105f, 12, lx = side * 0.15, ly = -0.28, sy = 1.35, matId = if (includeClothing) matPants.id else matSkin.id, taper = 0.18f)
            objs += part("shin_$tag", "Shin_$tag", thighId, PrimitiveType.CAPSULE, 0.082f, 12, ly = -0.44, sy = 1.35, matId = if (includeClothing) matPants.id else matSkin.id, taper = 0.22f)
            objs += part("foot_$tag", "Foot_$tag", shinId, PrimitiveType.CUBE, 0.12f, 1, ly = -0.25, lz = 0.06, sx = 0.85, sy = 0.52, sz = 1.9, matId = matHair.id)
        }

        return GeneratedAssembly(objs, listOf(matSkin, matEye, matHair, matCloth, matPants, matTeeth))
    }

    fun generateSportsHypercar(
        idPrefix: String,
        originX: Double = 0.0,
        originY: Double = 0.0,
        originZ: Double = 0.0,
        scale: Float = 1.0f,
        includeInterior: Boolean = true,
        paintColorArgb: Long = 0xFFDC2626
    ): GeneratedAssembly {
        val matPaint = MaterialSlot3D("${idPrefix}_paint", "Hypercar Paint", baseColorArgb = paintColorArgb, metallic = 0.68f, roughness = 0.18f)
        val matCarbon = MaterialSlot3D("${idPrefix}_carbon", "Carbon Aero", baseColorArgb = 0xFF1E293B, metallic = 0.25f, roughness = 0.42f)
        val matGlass = MaterialSlot3D("${idPrefix}_glass", "Cockpit Glass", baseColorArgb = 0xFF0F172A, alpha = 0.65f, metallic = 0.15f, roughness = 0.08f)
        val matTire = MaterialSlot3D("${idPrefix}_tire", "Sport Tire", baseColorArgb = 0xFF171717, metallic = 0.02f, roughness = 0.88f)
        val matAlloy = MaterialSlot3D("${idPrefix}_alloy", "Forged Alloy", baseColorArgb = 0xFFE2E8F0, metallic = 0.92f, roughness = 0.22f)
        val matBrake = MaterialSlot3D("${idPrefix}_brake", "Ceramic Caliper", baseColorArgb = 0xFFF59E0B, metallic = 0.45f, roughness = 0.35f)
        val matHeadlight = MaterialSlot3D("${idPrefix}_hl", "LED Matrix", baseColorArgb = 0xFFE0F2FE, emissionArgb = 0xFFBAE6FD, emissionStrength = 2.4f)
        val matTaillight = MaterialSlot3D("${idPrefix}_tl", "Taillight LED", baseColorArgb = 0xFFEF4444, emissionArgb = 0xFFEF4444, emissionStrength = 2.2f)

        val rootId = "${idPrefix}_root"
        val bodyId = "${idPrefix}_body"
        val objs = ArrayList<SceneObject3D>()

        objs += SceneObject3D(
            id = rootId,
            name = "Hypercar_Root",
            kind = ObjectKind3D.EMPTY,
            collection = "Vehicle Assembly",
            transform = Transform3D(originX, originY, originZ, 0f, 0f, 0f, scale.toDouble(), scale.toDouble(), scale.toDouble())
        )

        // Sculpted main body aero profile extruded side-to-side (X width)
        val sideProfile = listOf(
            -2.15f to 0.25f, -1.95f to 0.62f, -1.05f to 0.82f, -0.35f to 1.18f,
            0.75f to 1.16f, 1.55f to 0.88f, 2.15f to 0.78f, 2.08f to 0.28f
        )
        val aeroMesh = ProceduralGeometryEngine.extrudeProfile(sideProfile, height = 1.92f, steps = 2)
        // Rotate extruded profile so height runs along X and length along Z
        for (i in aeroMesh.vertices.indices) {
            val v = aeroMesh.vertices[i]
            aeroMesh.vertices[i] = Vec3(v.y, v.z, v.x)
        }
        aeroMesh.recomputeNormals()
        val bodyCustom = aeroMesh.toCustomMeshData("${idPrefix}_body_mesh", summaryOverride = "Hypercar Monocoque")

        objs += SceneObject3D(
            id = bodyId,
            name = "Main_Car_Body",
            kind = ObjectKind3D.MESH,
            collection = "Vehicle Assembly",
            parentId = rootId,
            transform = Transform3D(locY = 0.15),
            materialId = matPaint.id,
            customMesh = bodyCustom
        )

        fun comp(
            suffix: String,
            name: String,
            parent: String,
            prim: PrimitiveType,
            paramA: Float,
            paramB: Int,
            lx: Double = 0.0, ly: Double = 0.0, lz: Double = 0.0,
            rx: Float = 0f, ry: Float = 0f, rz: Float = 0f,
            sx: Double = 1.0, sy: Double = 1.0, sz: Double = 1.0,
            matId: String
        ): SceneObject3D = SceneObject3D(
            id = "${idPrefix}_$suffix",
            name = name,
            kind = ObjectKind3D.MESH,
            primitiveType = prim,
            paramA = paramA,
            paramB = paramB,
            collection = "Vehicle Assembly",
            parentId = parent,
            transform = Transform3D(lx, ly, lz, rx, ry, rz, sx, sy, sz),
            materialId = matId
        )

        // Bumpers, Canopy, Windows, Lights, Mirrors, Spoiler
        objs += comp("bumper_f", "Front_Splitter_Bumper", bodyId, PrimitiveType.CUBE, 1.0f, 1, lz = -2.18, ly = 0.28, sx = 2.04, sy = 0.24, sz = 0.36, matId = matCarbon.id)
        objs += comp("bumper_r", "Rear_Diffuser_Bumper", bodyId, PrimitiveType.CUBE, 1.0f, 1, lz = 2.12, ly = 0.32, sx = 2.02, sy = 0.36, sz = 0.32, matId = matCarbon.id)
        objs += comp("windshield", "Windshield_Glass", bodyId, PrimitiveType.CUBE, 1.0f, 1, ly = 0.96, lz = -0.58, rx = -34f, sx = 1.56, sy = 0.06, sz = 0.95, matId = matGlass.id)
        objs += comp("cabin_glass", "Side_Windows_Canopy", bodyId, PrimitiveType.CAPSULE, 0.56f, 14, ly = 0.92, lz = 0.15, rx = 90f, sx = 1.48, sy = 1.25, sz = 0.65, matId = matGlass.id)
        objs += comp("hl_l", "Headlight_L", bodyId, PrimitiveType.CUBE, 0.35f, 1, lx = 0.72, ly = 0.56, lz = -2.02, ry = -12f, sx = 1.15, sy = 0.28, sz = 0.45, matId = matHeadlight.id)
        objs += comp("hl_r", "Headlight_R", bodyId, PrimitiveType.CUBE, 0.35f, 1, lx = -0.72, ly = 0.56, lz = -2.02, ry = 12f, sx = 1.15, sy = 0.28, sz = 0.45, matId = matHeadlight.id)
        objs += comp("tl_bar", "Taillight_Strip", bodyId, PrimitiveType.CUBE, 1.0f, 1, ly = 0.74, lz = 2.15, sx = 1.78, sy = 0.11, sz = 0.12, matId = matTaillight.id)
        objs += comp("mirror_l", "Side_Mirror_L", bodyId, PrimitiveType.CAPSULE, 0.09f, 10, lx = 1.08, ly = 0.84, lz = -0.55, rz = 90f, sy = 1.1, matId = matCarbon.id)
        objs += comp("mirror_r", "Side_Mirror_R", bodyId, PrimitiveType.CAPSULE, 0.09f, 10, lx = -1.08, ly = 0.84, lz = -0.55, rz = 90f, sy = 1.1, matId = matCarbon.id)
        objs += comp("spoiler", "GT_Rear_Spoiler", bodyId, PrimitiveType.CUBE, 1.0f, 1, ly = 1.14, lz = 1.98, rx = 8f, sx = 2.12, sy = 0.07, sz = 0.42, matId = matCarbon.id)

        if (includeInterior) {
            objs += comp("dash", "Interior_Dashboard", bodyId, PrimitiveType.CUBE, 1.0f, 1, ly = 0.68, lz = -0.62, sx = 1.48, sy = 0.24, sz = 0.36, matId = matCarbon.id)
            objs += comp("steer", "Steering_Wheel", bodyId, PrimitiveType.TORUS, 0.16f, 16, lx = 0.38, ly = 0.74, lz = -0.44, rx = 72f, matId = matAlloy.id)
            objs += comp("seat_l", "Sport_Seat_Driver", bodyId, PrimitiveType.CUBE, 0.5f, 1, lx = 0.38, ly = 0.56, lz = 0.12, rx = -14f, sx = 0.92, sy = 1.4, sz = 0.85, matId = matTire.id)
            objs += comp("seat_r", "Sport_Seat_Passenger", bodyId, PrimitiveType.CUBE, 0.5f, 1, lx = -0.38, ly = 0.56, lz = 0.12, rx = -14f, sx = 0.92, sy = 1.4, sz = 0.85, matId = matTire.id)
        }

        // Four complete Wheel -> Tire + Rim + Brake Disc assemblies
        val wheels = listOf(
            Triple("FL", 1.02, -1.38),
            Triple("FR", -1.02, -1.38),
            Triple("RL", 1.05, 1.42),
            Triple("RR", -1.05, 1.42)
        )
        for ((wTag, wx, wz) in wheels) {
            val wHubId = "${idPrefix}_wheel_$wTag"
            objs += SceneObject3D(
                id = wHubId,
                name = "Wheel_Assembly_$wTag",
                kind = ObjectKind3D.EMPTY,
                collection = "Vehicle Assembly",
                parentId = rootId,
                transform = Transform3D(locX = wx, locY = 0.38, locZ = wz)
            )
            objs += comp("tire_$wTag", "Tire_$wTag", wHubId, PrimitiveType.TORUS, 0.30f, 22, rz = 90f, sx = 1.0, sy = 1.65, sz = 1.0, matId = matTire.id)
            objs += comp("rim_$wTag", "Alloy_Rim_$wTag", wHubId, PrimitiveType.CYLINDER, 0.21f, 16, rz = 90f, sx = 1.0, sy = 0.18, sz = 1.0, matId = matAlloy.id)
            objs += comp("brake_$wTag", "Brake_Disc_$wTag", wHubId, PrimitiveType.CYLINDER, 0.15f, 14, lx = (if (wx > 0) -0.05 else 0.05), rz = 90f, sx = 1.0, sy = 0.06, sz = 1.0, matId = matBrake.id)
        }

        return GeneratedAssembly(objs, listOf(matPaint, matCarbon, matGlass, matTire, matAlloy, matBrake, matHeadlight, matTaillight))
    }

    fun generateProceduralTree(
        idPrefix: String,
        originX: Double = 0.0,
        originY: Double = 0.0,
        originZ: Double = 0.0,
        height: Float = 4.2f,
        branchCount: Int = 5,
        seed: Int = 42
    ): GeneratedAssembly {
        val matBark = MaterialSlot3D("${idPrefix}_bark", "Tree Bark", baseColorArgb = 0xFF5C4033, roughness = 0.9f, metallic = 0.01f)
        val matLeaves = MaterialSlot3D("${idPrefix}_leaf", "Canopy Foliage", baseColorArgb = 0xFF2E7D32, roughness = 0.78f, metallic = 0.02f)

        val rootId = "${idPrefix}_tree_root"
        val trunkId = "${idPrefix}_trunk"
        val objs = ArrayList<SceneObject3D>()
        objs += SceneObject3D(
            id = rootId, name = "Tree_Root", kind = ObjectKind3D.EMPTY,
            collection = "Environment", transform = Transform3D(originX, originY, originZ)
        )
        objs += SceneObject3D(
            id = trunkId, name = "Tree_Trunk", kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CYLINDER, paramA = 0.26f, paramB = 12,
            collection = "Environment", parentId = rootId,
            transform = Transform3D(locY = height * 0.36, scaleY = (height * 0.72 / 0.52)),
            materialId = matBark.id, taperFactor = 0.45f
        )

        val rng = java.util.Random(seed.toLong())
        val bCnt = branchCount.coerceIn(3, 8)
        for (i in 0 until bCnt) {
            val angle = (360f * i / bCnt) + (rng.nextFloat() * 24f - 12f)
            val bY = height * (0.45f + 0.25f * rng.nextFloat())
            val bId = "${idPrefix}_branch_$i"
            objs += SceneObject3D(
                id = bId, name = "Branch_${i + 1}", kind = ObjectKind3D.MESH,
                primitiveType = PrimitiveType.CYLINDER, paramA = 0.11f, paramB = 8,
                collection = "Environment", parentId = trunkId,
                transform = Transform3D(locY = bY.toDouble(), rotY = angle, rotZ = 38f + rng.nextFloat() * 14f, scaleY = 0.9),
                materialId = matBark.id, taperFactor = 0.4f
            )
            objs += SceneObject3D(
                id = "${idPrefix}_foliage_$i", name = "Foliage_Crown_${i + 1}", kind = ObjectKind3D.MESH,
                primitiveType = PrimitiveType.ICOSPHERE, paramA = 0.85f + rng.nextFloat() * 0.35f, paramB = 2,
                collection = "Environment", parentId = bId,
                transform = Transform3D(locX = -0.35, locY = 0.65),
                materialId = matLeaves.id
            )
        }
        objs += SceneObject3D(
            id = "${idPrefix}_crown_top", name = "Foliage_Top_Crown", kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.ICOSPHERE, paramA = 1.15f, paramB = 2,
            collection = "Environment", parentId = trunkId,
            transform = Transform3D(locY = height * 0.85),
            materialId = matLeaves.id
        )
        return GeneratedAssembly(objs, listOf(matBark, matLeaves))
    }

    fun generateProceduralRockMesh(radius: Float = 1.0f, seed: Int = 7, subdivisions: Int = 2): EditableMesh {
        val mesh = ProceduralGeometryEngine.createIcosphere(radius, subdivisions.coerceIn(1, 3))
        val p0 = seed * 1.37f
        for (i in mesh.vertices.indices) {
            val v = mesh.vertices[i]
            val n = v.normalized()
            val noise = 0.78f +
                0.18f * sin(n.x * 4.1f + p0) * cos(n.y * 3.7f - p0) +
                0.12f * sin(n.z * 6.3f + n.x * 2.9f)
            val flatBottom = if (n.y < -0.35f) 0.72f else 1.0f
            mesh.vertices[i] = Vec3(v.x * noise, v.y * noise * flatBottom, v.z * noise)
        }
        mesh.recomputeNormals()
        mesh.sourceSummary = "Procedural Rock"
        return mesh
    }

    fun generateTerrainMesh(width: Float = 16f, depth: Float = 16f, resolution: Int = 20, heightAmplitude: Float = 1.8f, seed: Int = 11): EditableMesh {
        val grid = ProceduralGeometryEngine.createGrid(width, depth, resolution.coerceIn(6, 28), resolution.coerceIn(6, 28))
        val ph = seed * 0.91f
        for (i in grid.vertices.indices) {
            val p = grid.vertices[i]
            val h = heightAmplitude * (
                0.55f * sin(p.x * 0.35f + ph) * cos(p.z * 0.32f) +
                    0.30f * cos(p.x * 0.75f - p.z * 0.65f + ph) +
                    0.15f * sin(p.x * 1.4f + p.z * 1.2f)
                )
            grid.vertices[i] = Vec3(p.x, h, p.z)
            // Height-graded biome vertex color (valley moss -> rocky slope -> snow peak)
            val normH = ((h / heightAmplitude.coerceAtLeast(0.1f)) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val col = when {
                normH < 0.45f -> Vec3(0.22f, 0.52f, 0.25f)
                normH < 0.75f -> Vec3(0.45f, 0.43f, 0.38f)
                else -> Vec3(0.84f, 0.87f, 0.92f)
            }
            if (grid.vertexColors.size <= i) {
                while (grid.vertexColors.size < i) grid.vertexColors.add(Vec3(0.4f, 0.5f, 0.4f))
                grid.vertexColors.add(col)
            } else {
                grid.vertexColors[i] = col
            }
        }
        grid.doubleSided = true
        grid.recomputeNormals()
        grid.sourceSummary = "Procedural Terrain ${resolution}x${resolution}"
        return grid
    }
}
