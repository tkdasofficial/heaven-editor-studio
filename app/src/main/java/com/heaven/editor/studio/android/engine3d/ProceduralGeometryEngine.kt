package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.PrimitiveParams
import com.heaven.editor.studio.android.domain.model.PrimitiveType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import kotlin.math.*

/**
 * Procedural Geometry & Parametric Primitives Engine (Part 1).
 * Builds clean quad/tri topology for all 14 primitives plus profile extrusion,
 * revolve/lathe, sweep, linear/grid/radial arrays, symmetry, and mechanical gears/bolts.
 */
object ProceduralGeometryEngine {

    fun buildPrimitiveEditable(obj: SceneObject3D, maxSegmentsCap: Int = 32): EditableMesh {
        val pp = obj.primitiveParams
        val a = obj.paramA.coerceAtLeast(0.05f)
        val b = obj.paramB.coerceIn(1, maxSegmentsCap.coerceAtLeast(32))
        val prim = obj.primitiveType ?: return EditableMesh.fromMeshBuffers(PrimitiveMeshGenerator.createEmptyGizmoPublic())
        return when (prim) {
            PrimitiveType.CUBE -> createBox(
                width = pp?.width ?: a,
                height = pp?.height ?: a,
                depth = pp?.depth ?: a,
                subdivisions = (pp?.subdivisions ?: b).coerceIn(1, 8)
            )
            PrimitiveType.UV_SPHERE -> createUvSphere(
                radius = pp?.radius ?: a,
                segments = (pp?.segments ?: b).coerceIn(6, maxSegmentsCap),
                rings = (pp?.rings ?: (b / 2)).coerceIn(4, maxSegmentsCap / 2)
            )
            PrimitiveType.ICOSPHERE -> createIcosphere(
                radius = pp?.radius ?: a,
                subdivisions = (pp?.subdivisions ?: b).coerceIn(0, 3)
            )
            PrimitiveType.SPHERE -> createQuadCubeSphere(
                radius = pp?.radius ?: a,
                resolution = (pp?.resolution ?: b).coerceIn(1, 6)
            )
            PrimitiveType.PLANE -> createGrid(
                width = pp?.width ?: a,
                depth = pp?.depth ?: a,
                subX = (pp?.subdivisions ?: b).coerceIn(1, 16),
                subZ = (pp?.subdivisions ?: b).coerceIn(1, 16)
            )
            PrimitiveType.GRID -> createGrid(
                width = pp?.width ?: a,
                depth = pp?.depth ?: a,
                subX = (pp?.resolution ?: b).coerceIn(2, 24),
                subZ = (pp?.resolution ?: b).coerceIn(2, 24)
            )
            PrimitiveType.CIRCLE -> createCircle(
                radius = pp?.radius ?: a,
                segments = (pp?.segments ?: b).coerceIn(3, maxSegmentsCap)
            )
            PrimitiveType.CYLINDER -> createCylinder(
                radius = pp?.radius ?: a,
                height = pp?.height ?: (a * 2f),
                segments = (pp?.segments ?: b).coerceIn(5, maxSegmentsCap)
            )
            PrimitiveType.CONE -> createCone(
                radius = pp?.radius ?: a,
                height = pp?.height ?: (a * 2f),
                segments = (pp?.segments ?: b).coerceIn(5, maxSegmentsCap)
            )
            PrimitiveType.TORUS -> createTorus(
                majorR = pp?.radius ?: a,
                minorR = pp?.innerRadius?.coerceIn(0.05f, (pp.radius * 0.9f)) ?: (a * 0.35f),
                majorSegs = (pp?.segments ?: b).coerceIn(8, maxSegmentsCap),
                minorSegs = (pp?.rings ?: (b / 2)).coerceIn(6, 18)
            )
            PrimitiveType.CAPSULE -> createCapsule(
                radius = pp?.radius ?: a,
                bodyHeight = pp?.height ?: (a * 1.6f),
                segments = (pp?.segments ?: b).coerceIn(8, maxSegmentsCap)
            )
            PrimitiveType.PYRAMID -> createPyramid(
                radius = pp?.radius ?: a,
                height = pp?.height ?: (a * 1.6f),
                sides = (pp?.sides ?: b).coerceIn(3, 16)
            )
            PrimitiveType.TUBE -> createTube(
                outerRadius = pp?.radius ?: a,
                innerRadius = (pp?.innerRadius ?: (a * 0.62f)).coerceIn(0.04f, (pp?.radius ?: a) * 0.92f),
                height = pp?.height ?: (a * 2.0f),
                segments = (pp?.segments ?: b).coerceIn(6, maxSegmentsCap)
            )
            PrimitiveType.CUSTOM_POLYGON -> createCustomPolygon(
                radius = pp?.radius ?: a,
                sides = (pp?.sides ?: b).coerceIn(3, 32),
                depth = pp?.depth ?: (a * 0.45f),
                customPts = pp?.polygonPoints ?: emptyList()
            )
        }
    }

    fun createBox(width: Float, height: Float, depth: Float, subdivisions: Int = 1): EditableMesh {
        val n = subdivisions.coerceIn(1, 8)
        val hw = width * 0.5f; val hh = height * 0.5f; val hd = depth * 0.5f
        val mesh = EditableMesh(sourceSummary = "Cube ${width}x${height}x${depth}")
        val vertMap = HashMap<Triple<Int, Int, Int>, Int>(6 * n * n)

        fun getOrAdd(ix: Int, iy: Int, iz: Int): Int {
            val key = Triple(ix, iy, iz)
            vertMap[key]?.let { return it }
            val x = -hw + (ix.toFloat() / n) * width
            val y = -hh + (iy.toFloat() / n) * height
            val z = -hd + (iz.toFloat() / n) * depth
            val idx = mesh.addVertex(Vec3(x, y, z))
            vertMap[key] = idx
            return idx
        }

        // Front (+Z), Back (-Z), Right (+X), Left (-X), Top (+Y), Bottom (-Y) with consistent CCW outward winding
        for (iy in 0 until n) for (ix in 0 until n) {
            mesh.faces.add(intArrayOf(getOrAdd(ix, iy, n), getOrAdd(ix + 1, iy, n), getOrAdd(ix + 1, iy + 1, n), getOrAdd(ix, iy + 1, n)))
            mesh.faces.add(intArrayOf(getOrAdd(ix + 1, iy, 0), getOrAdd(ix, iy, 0), getOrAdd(ix, iy + 1, 0), getOrAdd(ix + 1, iy + 1, 0)))
        }
        for (iy in 0 until n) for (iz in 0 until n) {
            mesh.faces.add(intArrayOf(getOrAdd(n, iy, iz + 1), getOrAdd(n, iy, iz), getOrAdd(n, iy + 1, iz), getOrAdd(n, iy + 1, iz + 1)))
            mesh.faces.add(intArrayOf(getOrAdd(0, iy, iz), getOrAdd(0, iy, iz + 1), getOrAdd(0, iy + 1, iz + 1), getOrAdd(0, iy + 1, iz)))
        }
        for (iz in 0 until n) for (ix in 0 until n) {
            mesh.faces.add(intArrayOf(getOrAdd(ix, n, iz + 1), getOrAdd(ix + 1, n, iz + 1), getOrAdd(ix + 1, n, iz), getOrAdd(ix, n, iz)))
            mesh.faces.add(intArrayOf(getOrAdd(ix, 0, iz), getOrAdd(ix + 1, 0, iz), getOrAdd(ix + 1, 0, iz + 1), getOrAdd(ix, 0, iz + 1)))
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createQuadCubeSphere(radius: Float, resolution: Int = 3): EditableMesh {
        val box = createBox(2f, 2f, 2f, resolution.coerceIn(1, 6))
        for (i in box.vertices.indices) {
            val v = box.vertices[i]
            val n = v.normalized()
            box.vertices[i] = n * radius
        }
        box.sourceSummary = "Quad Sphere (r=$radius, res=$resolution)"
        box.recomputeNormals()
        return box
    }

    fun createUvSphere(radius: Float, segments: Int, rings: Int): EditableMesh {
        val segs = segments.coerceIn(6, 48)
        val rgs = rings.coerceIn(4, 24)
        val mesh = EditableMesh(sourceSummary = "UV Sphere")
        val topIdx = mesh.addVertex(Vec3(0f, radius, 0f), 0.5f to 1f)
        val ringVerts = Array(rgs - 1) { r ->
            val phi = PI * (r + 1) / rgs
            val y = cos(phi).toFloat() * radius
            val sinP = sin(phi).toFloat() * radius
            IntArray(segs) { s ->
                val theta = 2.0 * PI * s / segs
                val x = (sinP * cos(theta)).toFloat()
                val z = (sinP * sin(theta)).toFloat()
                mesh.addVertex(Vec3(x, y, z), (s.toFloat() / segs) to (1f - (r + 1).toFloat() / rgs))
            }
        }
        val botIdx = mesh.addVertex(Vec3(0f, -radius, 0f), 0.5f to 0f)

        for (s in 0 until segs) {
            val next = (s + 1) % segs
            mesh.faces.add(intArrayOf(topIdx, ringVerts[0][next], ringVerts[0][s]))
            mesh.faces.add(intArrayOf(botIdx, ringVerts[rgs - 2][s], ringVerts[rgs - 2][next]))
        }
        for (r in 0 until rgs - 2) {
            for (s in 0 until segs) {
                val next = (s + 1) % segs
                mesh.faces.add(intArrayOf(ringVerts[r][s], ringVerts[r][next], ringVerts[r + 1][next], ringVerts[r + 1][s]))
            }
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createIcosphere(radius: Float, subdivisions: Int): EditableMesh {
        val buf = PrimitiveMeshGenerator.generateForObject(
            SceneObject3D("tmp_ico", "Ico", com.heaven.editor.studio.android.domain.model.ObjectKind3D.MESH, PrimitiveType.ICOSPHERE, radius, subdivisions.coerceIn(0, 3)),
            useCache = false
        )
        return EditableMesh.fromMeshBuffers(buf, summary = "Icosphere")
    }

    fun createGrid(width: Float, depth: Float, subX: Int, subZ: Int): EditableMesh {
        val nx = subX.coerceIn(1, 32)
        val nz = subZ.coerceIn(1, 32)
        val hw = width * 0.5f; val hd = depth * 0.5f
        val mesh = EditableMesh(doubleSided = true, sourceSummary = "Grid ${nx}x${nz}")
        val grid = Array(nz + 1) { iz ->
            val z = -hd + (iz.toFloat() / nz) * depth
            IntArray(nx + 1) { ix ->
                val x = -hw + (ix.toFloat() / nx) * width
                mesh.addVertex(Vec3(x, 0f, z), (ix.toFloat() / nx) to (iz.toFloat() / nz))
            }
        }
        for (iz in 0 until nz) {
            for (ix in 0 until nx) {
                mesh.faces.add(intArrayOf(grid[iz][ix], grid[iz + 1][ix], grid[iz + 1][ix + 1], grid[iz][ix + 1]))
            }
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createCircle(radius: Float, segments: Int): EditableMesh {
        val s = segments.coerceIn(3, 64)
        val mesh = EditableMesh(doubleSided = true, sourceSummary = "Circle ($s)")
        val ring = IntArray(s) { i ->
            val a = (2.0 * PI * i / s).toFloat()
            mesh.addVertex(Vec3(radius * cos(a), 0f, radius * sin(a)), (cos(a) * 0.5f + 0.5f) to (sin(a) * 0.5f + 0.5f))
        }
        // Single polygon face preserves clean circle topology (no spoke clutter)
        mesh.faces.add(ring.reversedArray())
        mesh.recomputeNormals()
        return mesh
    }

    fun createCylinder(radius: Float, height: Float, segments: Int): EditableMesh {
        val segs = segments.coerceIn(5, 48)
        val hh = height * 0.5f
        val mesh = EditableMesh(sourceSummary = "Cylinder")
        val topRing = IntArray(segs) { i ->
            val a = (2.0 * PI * i / segs).toFloat()
            mesh.addVertex(Vec3(radius * cos(a), hh, radius * sin(a)))
        }
        val botRing = IntArray(segs) { i ->
            val a = (2.0 * PI * i / segs).toFloat()
            mesh.addVertex(Vec3(radius * cos(a), -hh, radius * sin(a)))
        }
        mesh.faces.add(topRing.reversedArray())
        mesh.faces.add(botRing)
        for (i in 0 until segs) {
            val next = (i + 1) % segs
            mesh.faces.add(intArrayOf(topRing[i], topRing[next], botRing[next], botRing[i]))
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createCone(radius: Float, height: Float, segments: Int): EditableMesh {
        val segs = segments.coerceIn(5, 48)
        val hh = height * 0.5f
        val mesh = EditableMesh(sourceSummary = "Cone")
        val tip = mesh.addVertex(Vec3(0f, hh, 0f))
        val ring = IntArray(segs) { i ->
            val a = (2.0 * PI * i / segs).toFloat()
            mesh.addVertex(Vec3(radius * cos(a), -hh, radius * sin(a)))
        }
        mesh.faces.add(ring)
        for (i in 0 until segs) {
            val next = (i + 1) % segs
            mesh.faces.add(intArrayOf(tip, ring[next], ring[i]))
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createPyramid(radius: Float, height: Float, sides: Int = 4): EditableMesh {
        val s = sides.coerceIn(3, 16)
        val hh = height * 0.5f
        val mesh = EditableMesh(sourceSummary = "Pyramid ($s-sided)")
        val tip = mesh.addVertex(Vec3(0f, hh, 0f))
        val angleOffset = if (s == 4) (PI / 4.0) else 0.0
        val base = IntArray(s) { i ->
            val a = (2.0 * PI * i / s + angleOffset).toFloat()
            mesh.addVertex(Vec3(radius * cos(a), -hh, radius * sin(a)))
        }
        mesh.faces.add(base)
        for (i in 0 until s) {
            val next = (i + 1) % s
            mesh.faces.add(intArrayOf(tip, base[next], base[i]))
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createTube(outerRadius: Float, innerRadius: Float, height: Float, segments: Int = 20): EditableMesh {
        val segs = segments.coerceIn(6, 48)
        val rOut = outerRadius.coerceAtLeast(0.08f)
        val rIn = innerRadius.coerceIn(0.02f, rOut * 0.92f)
        val hh = height * 0.5f
        val mesh = EditableMesh(sourceSummary = "Tube")
        val topOut = IntArray(segs)
        val topIn = IntArray(segs)
        val botOut = IntArray(segs)
        val botIn = IntArray(segs)
        for (i in 0 until segs) {
            val a = (2.0 * PI * i / segs).toFloat()
            val ca = cos(a); val sa = sin(a)
            topOut[i] = mesh.addVertex(Vec3(rOut * ca, hh, rOut * sa))
            topIn[i] = mesh.addVertex(Vec3(rIn * ca, hh, rIn * sa))
            botOut[i] = mesh.addVertex(Vec3(rOut * ca, -hh, rOut * sa))
            botIn[i] = mesh.addVertex(Vec3(rIn * ca, -hh, rIn * sa))
        }
        for (i in 0 until segs) {
            val n = (i + 1) % segs
            // Outer wall
            mesh.faces.add(intArrayOf(topOut[i], topOut[n], botOut[n], botOut[i]))
            // Inner wall (reversed winding facing inward)
            mesh.faces.add(intArrayOf(topIn[n], topIn[i], botIn[i], botIn[n]))
            // Top annular cap
            mesh.faces.add(intArrayOf(topOut[n], topOut[i], topIn[i], topIn[n]))
            // Bottom annular cap
            mesh.faces.add(intArrayOf(botOut[i], botOut[n], botIn[n], botIn[i]))
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createTorus(majorR: Float, minorR: Float, majorSegs: Int, minorSegs: Int): EditableMesh {
        val maj = majorSegs.coerceIn(8, 48)
        val min = minorSegs.coerceIn(6, 24)
        val mesh = EditableMesh(sourceSummary = "Torus")
        val grid = Array(maj) { i ->
            val u = 2.0 * PI * i / maj
            val cu = cos(u).toFloat(); val su = sin(u).toFloat()
            IntArray(min) { j ->
                val v = 2.0 * PI * j / min
                val cv = cos(v).toFloat(); val sv = sin(v).toFloat()
                val r = majorR + minorR * cv
                mesh.addVertex(Vec3(r * cu, minorR * sv, r * su), (i.toFloat() / maj) to (j.toFloat() / min))
            }
        }
        for (i in 0 until maj) {
            val ni = (i + 1) % maj
            for (j in 0 until min) {
                val nj = (j + 1) % min
                mesh.faces.add(intArrayOf(grid[i][j], grid[ni][j], grid[ni][nj], grid[i][nj]))
            }
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createCapsule(radius: Float, bodyHeight: Float, segments: Int): EditableMesh {
        val segs = segments.coerceIn(8, 36)
        val rings = (segs / 2).coerceIn(4, 14)
        val halfLen = bodyHeight * 0.5f
        val mesh = EditableMesh(sourceSummary = "Capsule")
        val rows = ArrayList<IntArray>()
        for (r in 0..rings) {
            val phi = PI * r / rings
            val ny = cos(phi).toFloat()
            val sinP = sin(phi).toFloat()
            val yOff = if (r <= rings / 2) halfLen else -halfLen
            rows += IntArray(segs) { s ->
                val theta = 2.0 * PI * s / segs
                mesh.addVertex(Vec3(sinP * cos(theta).toFloat() * radius, ny * radius + yOff, sinP * sin(theta).toFloat() * radius))
            }
        }
        for (r in 0 until rows.size - 1) {
            for (s in 0 until segs) {
                val ns = (s + 1) % segs
                mesh.faces.add(intArrayOf(rows[r][s], rows[r][ns], rows[r + 1][ns], rows[r + 1][s]))
            }
        }
        mesh.recomputeNormals()
        return mesh
    }

    fun createCustomPolygon(
        radius: Float,
        sides: Int = 6,
        depth: Float = 0.4f,
        customPts: List<Float> = emptyList()
    ): EditableMesh {
        val pts2D = if (customPts.size >= 6) {
            val count = customPts.size / 2
            List(count) { i -> customPts[i * 2] to customPts[i * 2 + 1] }
        } else {
            val s = sides.coerceIn(3, 32)
            List(s) { i ->
                val a = (2.0 * PI * i / s).toFloat()
                (radius * cos(a)) to (radius * sin(a))
            }
        }
        return extrudeProfile(pts2D, height = depth.coerceAtLeast(0f), steps = 1, taperTop = 1f)
    }

    /**
     * Profile Extrusion: Converts a 2D (x, z) profile loop into a capped 3D prism with optional steps & taper.
     */
    fun extrudeProfile(
        profileXZ: List<Pair<Float, Float>>,
        height: Float = 1.0f,
        steps: Int = 1,
        taperTop: Float = 1.0f
    ): EditableMesh {
        if (profileXZ.size < 3) return createCircle(1f, 6)
        val mesh = EditableMesh(doubleSided = height <= 1e-4f, sourceSummary = "Profile Extrude")
        if (height <= 1e-4f) {
            val ring = IntArray(profileXZ.size) { i ->
                mesh.addVertex(Vec3(profileXZ[i].first, 0f, profileXZ[i].second))
            }
            mesh.faces.add(ring.reversedArray())
            mesh.recomputeNormals()
            return mesh
        }
        val st = steps.coerceIn(1, 16)
        val hh = height * 0.5f
        val rings = Array(st + 1) { k ->
            val t = k.toFloat() / st
            val y = -hh + t * height
            val sc = 1f + (taperTop - 1f) * t
            IntArray(profileXZ.size) { i ->
                mesh.addVertex(Vec3(profileXZ[i].first * sc, y, profileXZ[i].second * sc))
            }
        }
        mesh.faces.add(rings[0])
        mesh.faces.add(rings[st].reversedArray())
        for (k in 0 until st) {
            for (i in profileXZ.indices) {
                val n = (i + 1) % profileXZ.size
                mesh.faces.add(intArrayOf(rings[k + 1][i], rings[k + 1][n], rings[k][n], rings[k][i]))
            }
        }
        mesh.recomputeNormals()
        return mesh
    }

    /**
     * Revolve / Lathe a 2D (radius, height) profile around the Y axis.
     */
    fun revolveProfile(
        profileRY: List<Pair<Float, Float>>,
        segments: Int = 24,
        angleDeg: Float = 360f,
        capEnds: Boolean = true
    ): EditableMesh {
        if (profileRY.size < 2) return EditableMesh()
        val segs = segments.coerceIn(4, 64)
        val fullCircle = abs(angleDeg) >= 359.5f
        val radTotal = Math.toRadians(angleDeg.toDouble()).toFloat()
        val steps = if (fullCircle) segs else segs + 1
        val mesh = EditableMesh(doubleSided = !fullCircle && !capEnds, sourceSummary = "Revolve/Lathe")

        val cols = Array(steps) { s ->
            val a = if (fullCircle) (radTotal * s / segs) else (radTotal * s / segs)
            val ca = cos(a); val sa = sin(a)
            IntArray(profileRY.size) { p ->
                val (r, y) = profileRY[p]
                mesh.addVertex(Vec3(r * ca, y, r * sa), (s.toFloat() / segs) to (p.toFloat() / (profileRY.size - 1)))
            }
        }

        val spanCount = if (fullCircle) segs else segs
        for (s in 0 until spanCount) {
            val nextS = if (fullCircle) (s + 1) % segs else s + 1
            if (nextS >= cols.size) continue
            for (p in 0 until profileRY.size - 1) {
                mesh.faces.add(intArrayOf(cols[s][p], cols[nextS][p], cols[nextS][p + 1], cols[s][p + 1]))
            }
        }
        if (!fullCircle && capEnds && profileRY.size >= 3) {
            mesh.faces.add(cols.first())
            mesh.faces.add(cols.last().reversedArray())
        }
        mesh.recomputeNormals()
        return mesh
    }

    /**
     * Sweep a 2D (x, y) cross-section along a 3D polyline path using parallel-transport frames.
     */
    fun sweepProfileAlongPath(
        path: List<Vec3>,
        profileRadius: Float = 0.12f,
        profileSides: Int = 8,
        closedPath: Boolean = false,
        capEnds: Boolean = true,
        profile2D: List<Pair<Float, Float>>? = null
    ): EditableMesh {
        if (path.size < 2) return EditableMesh()
        val cross = profile2D?.takeIf { it.size >= 3 } ?: List(profileSides.coerceIn(3, 24)) { i ->
            val a = (2.0 * PI * i / profileSides.coerceIn(3, 24)).toFloat()
            (profileRadius * cos(a)) to (profileRadius * sin(a))
        }
        val mesh = EditableMesh(sourceSummary = "Sweep Mesh")
        val rings = ArrayList<IntArray>(path.size)

        var prevNormal = Vec3(0f, 1f, 0f)
        for (i in path.indices) {
            val tangent = when {
                closedPath -> (path[(i + 1) % path.size] - path[(i - 1 + path.size) % path.size]).normalized()
                i == 0 -> (path[1] - path[0]).normalized()
                i == path.lastIndex -> (path[i] - path[i - 1]).normalized()
                else -> (path[i + 1] - path[i - 1]).normalized()
            }
            if (abs(tangent.dot(prevNormal)) > 0.96f) {
                prevNormal = if (abs(tangent.x) < 0.8f) Vec3(1f, 0f, 0f) else Vec3(0f, 0f, 1f)
            }
            val right = tangent.cross(prevNormal).normalized()
            val up = right.cross(tangent).normalized()
            prevNormal = up

            val p = path[i]
            val ring = IntArray(cross.size) { c ->
                val (cx, cy) = cross[c]
                mesh.addVertex(p + right * cx + up * cy)
            }
            rings.add(ring)
        }

        val segCount = if (closedPath) rings.size else rings.size - 1
        for (i in 0 until segCount) {
            val r0 = rings[i]
            val r1 = rings[(i + 1) % rings.size]
            for (c in cross.indices) {
                val nc = (c + 1) % cross.size
                mesh.faces.add(intArrayOf(r0[c], r0[nc], r1[nc], r1[c]))
            }
        }
        if (!closedPath && capEnds && cross.size >= 3) {
            mesh.faces.add(rings.first().reversedArray())
            mesh.faces.add(rings.last())
        }
        mesh.recomputeNormals()
        return mesh
    }

    /**
     * Radial or Linear Array duplication into a single EditableMesh.
     */
    fun duplicateArray(
        source: EditableMesh,
        count: Int,
        radial: Boolean = false,
        axis: String = "Y",
        spacing: Float = 2.0f,
        angleDeg: Float = 360f
    ): EditableMesh {
        val c = count.coerceIn(1, 24)
        val out = EditableMesh(doubleSided = source.doubleSided, sourceSummary = "Array x$c")
        val maxCopies = if (source.vertices.size * c > 22_000) (22_000 / source.vertices.size.coerceAtLeast(1)).coerceAtLeast(1) else c
        for (k in 0 until maxCopies) {
            val baseV = out.vertices.size
            val angle = if (radial) Math.toRadians((angleDeg * k / maxCopies).toDouble()).toFloat() else 0f
            val ca = cos(angle); val sa = sin(angle)
            for (i in source.vertices.indices) {
                val p = source.vertices[i]
                val np = if (!radial) {
                    when (axis) {
                        "X" -> Vec3(p.x + k * spacing, p.y, p.z)
                        "Z" -> Vec3(p.x, p.y, p.z + k * spacing)
                        else -> Vec3(p.x, p.y + k * spacing, p.z)
                    }
                } else {
                    when (axis) {
                        "X" -> Vec3(p.x, p.y * ca - p.z * sa, p.y * sa + p.z * ca)
                        "Z" -> Vec3(p.x * ca - p.y * sa, p.x * sa + p.y * ca, p.z)
                        else -> Vec3(p.x * ca - p.z * sa, p.y, p.x * sa + p.z * ca)
                    }
                }
                val col = source.vertexColors.getOrNull(i)
                val uv = source.uvs.getOrNull(i)
                out.addVertex(np, uv = uv, color = col)
            }
            for (poly in source.faces) {
                out.faces.add(IntArray(poly.size) { poly[it] + baseV })
            }
        }
        out.recomputeNormals()
        return out
    }

    /**
     * Mechanical Parametric Spur Gear generator (hard-surface engineering preset).
     */
    fun createParametricGear(teeth: Int = 16, outerRadius: Float = 1.0f, thickness: Float = 0.35f, holeRadius: Float = 0.32f): EditableMesh {
        val t = teeth.coerceIn(6, 36)
        val innerR = outerRadius * 0.78f
        val profile = ArrayList<Pair<Float, Float>>(t * 4)
        for (i in 0 until t) {
            val baseA = (2.0 * PI * i / t).toFloat()
            val step = (2.0 * PI / t).toFloat()
            val a0 = baseA
            val a1 = baseA + step * 0.22f
            val a2 = baseA + step * 0.48f
            val a3 = baseA + step * 0.70f
            profile.add(innerR * cos(a0) to innerR * sin(a0))
            profile.add(outerRadius * cos(a1) to outerRadius * sin(a1))
            profile.add(outerRadius * cos(a2) to outerRadius * sin(a2))
            profile.add(innerR * cos(a3) to innerR * sin(a3))
        }
        val gear = extrudeProfile(profile, height = thickness, steps = 1)
        if (holeRadius > 0.05f && holeRadius < innerR * 0.85f) {
            val hole = createCylinder(holeRadius, thickness * 1.4f, 16)
            return BooleanEngine.execute(gear, hole, com.heaven.editor.studio.android.domain.model.BooleanOperation.DIFFERENCE)
        }
        return gear
    }

    /**
     * Hard-surface Hex Bolt / Fastener generator.
     */
    fun createHexBolt(radius: Float = 0.14f, length: Float = 0.5f): EditableMesh {
        val head = createCustomPolygon(radius = radius * 1.8f, sides = 6, depth = radius * 1.1f)
        for (i in head.vertices.indices) {
            val v = head.vertices[i]
            head.vertices[i] = Vec3(v.x, v.y + length * 0.5f, v.z)
        }
        val shaft = createCylinder(radius = radius, height = length, segments = 12)
        return MeshEditingEngine.mergeMeshes(listOf(head, shaft)).apply {
            sourceSummary = "Hex Bolt"
            recomputeNormals()
        }
    }
}
