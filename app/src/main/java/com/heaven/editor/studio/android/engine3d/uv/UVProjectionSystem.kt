package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

/**
 * Projection-Based UV Unwrapping System:
 * - Planar projection (auto PCA/dominant-normal, X/Y/Z axis, or custom direction)
 * - Box / Cubic 6-plane projection with clean per-face-corner seam splits
 * - Cylindrical projection with automatic back-seam U-wrap correction & optional end-cap planar projection
 * - Spherical equirectangular projection with seam-crossing unwrap & pole clamping
 * - Camera-based perspective/orthographic projection using live [Camera3DState]
 * - Custom direction projection
 *
 * All projections support orientation rotation, U/V scale, offset, bounds alignment,
 * and subset-of-faces unwrapping without mutating 3D mesh topology.
 */
object UVProjectionSystem {

    fun projectPlanar(
        mesh: EditableMesh,
        baseMap: UvMapData,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null,
        methodLabel: String = "Planar Projection"
    ): UvMapData {
        val dir = resolveProjectionDirection(mesh, settings, targetFaces)
        val (uAxis, vAxis) = buildOrthonormalBasis(dir, settings.rotationDeg)
        return projectWithBasis(mesh, baseMap, uAxis, vAxis, settings, targetFaces, methodLabel)
    }

    fun projectCustomDirection(
        mesh: EditableMesh,
        baseMap: UvMapData,
        dirX: Float,
        dirY: Float,
        dirZ: Float,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null
    ): UvMapData {
        val s = settings.copy(
            axis = UvProjectionAxis.CUSTOM,
            customDirX = dirX,
            customDirY = dirY,
            customDirZ = dirZ
        )
        return projectPlanar(mesh, baseMap, s, targetFaces, "Custom Direction Projection")
    }

    /**
     * Six-sided Box / Cubic projection: assigns each face to its dominant cardinal axis
     * (+X, -X, +Y, -Y, +Z, -Z), creates independent UV vertices per axis bucket so seams
     * remain crisp with zero cross-face stretching, then arranges the 6 side buckets cleanly.
     */
    fun projectBoxCubic(
        mesh: EditableMesh,
        baseMap: UvMapData,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null,
        margin: Float = 0.018f
    ): UvMapData {
        val fCount = mesh.faces.size
        if (fCount == 0 || mesh.vertices.isEmpty()) return baseMap

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val rotRad = Math.toRadians(settings.rotationDeg.toDouble()).toFloat()
        val cosR = cos(rotRad)
        val sinR = sin(rotRad)

        val (bMin, bMax) = computeTargetBounds(mesh, targetFaces)
        val span = maxOf(bMax.x - bMin.x, bMax.y - bMin.y, bMax.z - bMin.z, 1e-4f)
        val invSpan = 1f / span

        // Map (sideBucket 0..5, meshVertexIdx) -> uvVertexIdx so coplanar faces share UV vertices
        val cache = HashMap<Long, Int>(mesh.vertices.size * 2)

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val poly = mesh.faces[fi]
            val n = mesh.faceNormal(fi)
            val ax = abs(n.x); val ay = abs(n.y); val az = abs(n.z)
            val bucket = when {
                ax >= ay && ax >= az -> if (n.x >= 0f) 0 else 1
                ay >= ax && ay >= az -> if (n.y >= 0f) 2 else 3
                else -> if (n.z >= 0f) 4 else 5
            }
            val tileCol = bucket % 3
            val tileRow = bucket / 3
            val tileW = (1f - margin * 4f) / 3f
            val tileH = (1f - margin * 3f) / 2f
            val tileOffU = margin + tileCol * (tileW + margin)
            val tileOffV = margin + tileRow * (tileH + margin)

            for (k in poly.indices) {
                val vi = poly[k]
                val key = (bucket.toLong() shl 32) or (vi.toLong() and 0xFFFFFFFFL)
                val uvIdx = cache.getOrPut(key) {
                    val p = mesh.vertices[vi]
                    val nx = (p.x - bMin.x) * invSpan
                    val ny = (p.y - bMin.y) * invSpan
                    val nz = (p.z - bMin.z) * invSpan
                    val rawU: Float
                    val rawV: Float
                    when (bucket) {
                        0 -> { rawU = 1f - nz; rawV = ny } // +X
                        1 -> { rawU = nz; rawV = ny }      // -X
                        2 -> { rawU = nx; rawV = 1f - nz } // +Y
                        3 -> { rawU = nx; rawV = nz }      // -Y
                        4 -> { rawU = nx; rawV = ny }      // +Z
                        else -> { rawU = 1f - nx; rawV = ny } // -Z
                    }
                    val cu = rawU - 0.5f
                    val cv = rawV - 0.5f
                    val ru = (cu * cosR - cv * sinR) * settings.scaleU + 0.5f + settings.offsetU
                    val rv = (cu * sinR + cv * cosR) * settings.scaleV + 0.5f + settings.offsetV
                    val fu = if (settings.fitToUnitSquare) tileOffU + ru * tileW else ru
                    val fv = if (settings.fitToUnitSquare) tileOffV + rv * tileH else rv
                    builder.addUv(fu, fv)
                }
                builder.setCorner(fi, k, uvIdx)
            }
        }
        val built = builder.build(baseMap, "Box / Cubic Projection")
        return UVIslandManager.rebuildIslands(mesh, built)
    }

    /**
     * Cylindrical projection around X, Y (default), or Z axis.
     * Detects triangles/polygons crossing the ±PI azimuth wrap boundary and duplicates
     * seam-side UV vertices shifted by +1.0 so no triangle stretches across the canvas!
     */
    fun projectCylindrical(
        mesh: EditableMesh,
        baseMap: UvMapData,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null
    ): UvMapData {
        val fCount = mesh.faces.size
        if (fCount == 0 || mesh.vertices.isEmpty()) return baseMap

        val axis = resolveMajorAxis(mesh, settings.axis)
        val (bMin, bMax) = computeTargetBounds(mesh, targetFaces)
        val center = Vec3((bMin.x + bMax.x) * 0.5f, (bMin.y + bMax.y) * 0.5f, (bMin.z + bMax.z) * 0.5f)
        val rotRad = Math.toRadians(settings.rotationDeg.toDouble()).toFloat()

        val hMin = axisComp(bMin, axis)
        val hSpan = (axisComp(bMax, axis) - hMin).coerceAtLeast(1e-4f)
        val rSpan = maxOf(
            if (axis == 0) bMax.y - bMin.y else bMax.x - bMin.x,
            if (axis == 2) bMax.y - bMin.y else bMax.z - bMin.z,
            1e-4f
        )

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val baseCache = HashMap<Int, Int>(mesh.vertices.size)
        val wrapCache = HashMap<Int, Int>(mesh.vertices.size / 4)
        val topCapCache = HashMap<Int, Int>()
        val botCapCache = HashMap<Int, Int>()

        fun cylCoords(p: Vec3): Pair<Float, Float> {
            val dx: Float; val dz: Float; val h: Float
            when (axis) {
                0 -> { dx = p.z - center.z; dz = p.y - center.y; h = (p.x - hMin) / hSpan }
                2 -> { dx = p.x - center.x; dz = p.y - center.y; h = (p.z - hMin) / hSpan }
                else -> { dx = p.x - center.x; dz = p.z - center.z; h = (p.y - hMin) / hSpan }
            }
            var angle = atan2(dz, dx) + rotRad
            while (angle < -PI.toFloat()) angle += (2.0 * PI).toFloat()
            while (angle > PI.toFloat()) angle -= (2.0 * PI).toFloat()
            val u = (angle / (2.0 * PI).toFloat()) + 0.5f
            return u to h
        }

        val hasCaps = settings.capCylindricalEnds
        val sideHeight = if (hasCaps) 0.66f else 0.96f
        val sideOffV = 0.02f

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val poly = mesh.faces[fi]
            val n = mesh.faceNormal(fi)
            val axisDot = axisComp(n, axis)

            if (hasCaps && abs(axisDot) > 0.82f) {
                val isTop = axisDot > 0f
                val capCache = if (isTop) topCapCache else botCapCache
                val cx = if (isTop) 0.25f else 0.72f
                val cy = 0.83f
                val rad = 0.14f
                for (k in poly.indices) {
                    val vi = poly[k]
                    val uvIdx = capCache.getOrPut(vi) {
                        val p = mesh.vertices[vi]
                        val px: Float; val py: Float
                        when (axis) {
                            0 -> { px = (p.z - center.z) / rSpan; py = (p.y - center.y) / rSpan }
                            2 -> { px = (p.x - center.x) / rSpan; py = (p.y - center.y) / rSpan }
                            else -> { px = (p.x - center.x) / rSpan; py = (p.z - center.z) / rSpan }
                        }
                        val u = cx + px * rad * 2f * settings.scaleU + settings.offsetU
                        val v = cy + py * rad * 2f * settings.scaleV + settings.offsetV
                        builder.addUv(u, v)
                    }
                    builder.setCorner(fi, k, uvIdx)
                }
                continue
            }

            // Detect wrap across the 0/1 U seam inside this polygon
            val rawU = FloatArray(poly.size)
            val rawV = FloatArray(poly.size)
            var minU = Float.POSITIVE_INFINITY
            var maxU = Float.NEGATIVE_INFINITY
            for (k in poly.indices) {
                val (u, v) = cylCoords(mesh.vertices[poly[k]])
                rawU[k] = u; rawV[k] = v
                if (u < minU) minU = u
                if (u > maxU) maxU = u
            }
            val crossesSeam = (maxU - minU) > 0.5f

            for (k in poly.indices) {
                val vi = poly[k]
                val shifted = crossesSeam && rawU[k] < 0.5f
                val cache = if (shifted) wrapCache else baseCache
                val uvIdx = cache.getOrPut(vi) {
                    val u0 = if (shifted) rawU[k] + 1f else rawU[k]
                    val u = (if (settings.fitToUnitSquare) 0.02f + u0 * 0.96f else u0) * settings.scaleU + settings.offsetU
                    val v = (if (settings.fitToUnitSquare) sideOffV + rawV[k] * sideHeight else rawV[k]) * settings.scaleV + settings.offsetV
                    builder.addUv(u, v)
                }
                builder.setCorner(fi, k, uvIdx)
            }
        }
        val built = builder.build(baseMap, "Cylindrical Projection")
        return if (settings.fitToUnitSquare) {
            normalizeSubsetBounds(mesh, built, targetFaces, 0.015f)
        } else {
            UVIslandManager.rebuildIslands(mesh, built)
        }
    }

    /**
     * Equirectangular spherical projection with seam-wrap correction & pole handling.
     */
    fun projectSpherical(
        mesh: EditableMesh,
        baseMap: UvMapData,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null
    ): UvMapData {
        val fCount = mesh.faces.size
        if (fCount == 0 || mesh.vertices.isEmpty()) return baseMap

        val axis = resolveMajorAxis(mesh, settings.axis)
        val (bMin, bMax) = computeTargetBounds(mesh, targetFaces)
        val center = Vec3((bMin.x + bMax.x) * 0.5f, (bMin.y + bMax.y) * 0.5f, (bMin.z + bMax.z) * 0.5f)
        val rotRad = Math.toRadians(settings.rotationDeg.toDouble()).toFloat()

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val baseCache = HashMap<Int, Int>(mesh.vertices.size)
        val wrapCache = HashMap<Int, Int>(mesh.vertices.size / 4)

        fun sphCoords(p: Vec3): Pair<Float, Float> {
            val rx: Float; val ry: Float; val rz: Float
            when (axis) {
                0 -> { rx = p.z - center.z; ry = p.x - center.x; rz = p.y - center.y }
                2 -> { rx = p.x - center.x; ry = p.z - center.z; rz = p.y - center.y }
                else -> { rx = p.x - center.x; ry = p.y - center.y; rz = p.z - center.z }
            }
            val len = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6f)
            var theta = atan2(rz, rx) + rotRad
            while (theta < -PI.toFloat()) theta += (2.0 * PI).toFloat()
            while (theta > PI.toFloat()) theta -= (2.0 * PI).toFloat()
            val u = (theta / (2.0 * PI).toFloat()) + 0.5f
            val v = (1f - (acos((ry / len).coerceIn(-1f, 1f)) / PI.toFloat())).coerceIn(0.002f, 0.998f)
            return u to v
        }

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val poly = mesh.faces[fi]
            val rawU = FloatArray(poly.size)
            val rawV = FloatArray(poly.size)
            var minU = Float.POSITIVE_INFINITY
            var maxU = Float.NEGATIVE_INFINITY
            for (k in poly.indices) {
                val (u, v) = sphCoords(mesh.vertices[poly[k]])
                rawU[k] = u; rawV[k] = v
                if (u < minU) minU = u
                if (u > maxU) maxU = u
            }
            val crossesSeam = (maxU - minU) > 0.5f
            for (k in poly.indices) {
                val vi = poly[k]
                val shifted = crossesSeam && rawU[k] < 0.5f
                val isPole = rawV[k] < 0.015f || rawV[k] > 0.985f
                val uvIdx = if (isPole) {
                    // Use face-average U for pole vertices so triangles form clean fans without pinching artifacts
                    var avgU = 0f; var cnt = 0
                    for (j in poly.indices) {
                        if (rawV[j] in 0.015f..0.985f) {
                            avgU += if (crossesSeam && rawU[j] < 0.5f) rawU[j] + 1f else rawU[j]
                            cnt++
                        }
                    }
                    val pu = if (cnt > 0) avgU / cnt else rawU[k]
                    builder.addUv(pu * settings.scaleU + settings.offsetU, rawV[k] * settings.scaleV + settings.offsetV)
                } else {
                    val cache = if (shifted) wrapCache else baseCache
                    cache.getOrPut(vi) {
                        val u0 = if (shifted) rawU[k] + 1f else rawU[k]
                        builder.addUv(u0 * settings.scaleU + settings.offsetU, rawV[k] * settings.scaleV + settings.offsetV)
                    }
                }
                builder.setCorner(fi, k, uvIdx)
            }
        }
        val built = builder.build(baseMap, "Spherical Projection")
        return if (settings.fitToUnitSquare) {
            normalizeSubsetBounds(mesh, built, targetFaces, 0.015f)
        } else {
            UVIslandManager.rebuildIslands(mesh, built)
        }
    }

    /**
     * Camera-based projection using the live 3D viewport camera matrix (perspective or orthographic).
     */
    fun projectCamera(
        mesh: EditableMesh,
        baseMap: UvMapData,
        camera: Camera3DState,
        objTransform: Transform3D = Transform3D(),
        aspect: Float = 16f / 9f,
        settings: UvProjectionSettings = UvProjectionSettings(),
        targetFaces: Set<Int>? = null
    ): UvMapData {
        val fCount = mesh.faces.size
        if (fCount == 0 || mesh.vertices.isEmpty()) return baseMap

        val eye = Math3D.cameraEyeD(camera.targetX, camera.targetY, camera.targetZ, camera.yawDeg, camera.pitchDeg, camera.distance).toVec3()
        val target = Vec3(camera.targetX.toFloat(), camera.targetY.toFloat(), camera.targetZ.toFloat())
        val view = Math3D.lookAt(eye, target, Vec3(0f, 1f, 0f))
        val proj = if (camera.projection == ProjectionMode.PERSPECTIVE) {
            Math3D.perspective(camera.fovDeg, aspect.coerceAtLeast(0.1f), 0.05f, 2000f)
        } else {
            val h = camera.orthoScale.toFloat().coerceAtLeast(0.1f)
            Math3D.ortho(h * aspect, h, 0.05f, 2000f)
        }
        val model = Math3D.trsMatrix(
            objTransform.locX.toFloat(), objTransform.locY.toFloat(), objTransform.locZ.toFloat(),
            objTransform.rotX, objTransform.rotY, objTransform.rotZ,
            objTransform.scaleX.toFloat(), objTransform.scaleY.toFloat(), objTransform.scaleZ.toFloat()
        )
        val mvp = Math3D.multiply(Math3D.multiply(proj, view), model)

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val cache = HashMap<Int, Int>(mesh.vertices.size)
        val rotRad = Math.toRadians(settings.rotationDeg.toDouble()).toFloat()
        val cosR = cos(rotRad); val sinR = sin(rotRad)

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val poly = mesh.faces[fi]
            for (k in poly.indices) {
                val vi = poly[k]
                val uvIdx = cache.getOrPut(vi) {
                    val p = mesh.vertices[vi]
                    val cx = mvp[0] * p.x + mvp[4] * p.y + mvp[8] * p.z + mvp[12]
                    val cy = mvp[1] * p.x + mvp[5] * p.y + mvp[9] * p.z + mvp[13]
                    val cw = mvp[3] * p.x + mvp[7] * p.y + mvp[11] * p.z + mvp[15]
                    val wSafe = if (abs(cw) > 1e-5f) cw else if (cw >= 0f) 1e-5f else -1e-5f
                    val ndcX = (cx / wSafe) * 0.5f
                    val ndcY = (cy / wSafe) * 0.5f
                    val u = (ndcX * cosR - ndcY * sinR) * settings.scaleU + 0.5f + settings.offsetU
                    val v = (ndcX * sinR + ndcY * cosR) * settings.scaleV + 0.5f + settings.offsetV
                    builder.addUv(u, v)
                }
                builder.setCorner(fi, k, uvIdx)
            }
        }
        val built = builder.build(baseMap, "Camera Projection")
        return if (settings.fitToUnitSquare) {
            normalizeSubsetBounds(mesh, built, targetFaces, 0.02f)
        } else {
            UVIslandManager.rebuildIslands(mesh, built)
        }
    }

    internal fun projectWithBasis(
        mesh: EditableMesh,
        baseMap: UvMapData,
        uAxis: Vec3,
        vAxis: Vec3,
        settings: UvProjectionSettings,
        targetFaces: Set<Int>?,
        methodLabel: String
    ): UvMapData {
        val fCount = mesh.faces.size
        if (fCount == 0 || mesh.vertices.isEmpty()) return baseMap

        val builder = UvMapBuilder.fromExistingForPartialUpdate(mesh, baseMap, targetFaces)
        val cache = HashMap<Int, Int>(mesh.vertices.size)
        val rawU = HashMap<Int, Float>(mesh.vertices.size)
        val rawV = HashMap<Int, Float>(mesh.vertices.size)
        var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            for (vi in mesh.faces[fi]) {
                if (vi !in rawU) {
                    val p = mesh.vertices[vi]
                    val u = p.dot(uAxis)
                    val v = p.dot(vAxis)
                    rawU[vi] = u; rawV[vi] = v
                    if (u < minU) minU = u; if (u > maxU) maxU = u
                    if (v < minV) minV = v; if (v > maxV) maxV = v
                }
            }
        }
        val spanU = (maxU - minU).coerceAtLeast(1e-5f)
        val spanV = (maxV - minV).coerceAtLeast(1e-5f)
        val uniSpan = max(spanU, spanV)
        val margin = if (settings.fitToUnitSquare) 0.02f else 0f
        val inner = 1f - margin * 2f

        for (fi in 0 until fCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val poly = mesh.faces[fi]
            for (k in poly.indices) {
                val vi = poly[k]
                val uvIdx = cache.getOrPut(vi) {
                    val ru = rawU[vi] ?: 0f
                    val rv = rawV[vi] ?: 0f
                    val nu = if (settings.fitToUnitSquare) {
                        val base = if (settings.alignToBounds) (ru - minU) / uniSpan else (ru - minU) / spanU
                        margin + base * inner
                    } else ru
                    val nv = if (settings.fitToUnitSquare) {
                        val base = if (settings.alignToBounds) (rv - minV) / uniSpan else (rv - minV) / spanV
                        margin + base * inner
                    } else rv
                    builder.addUv(
                        (nu - 0.5f) * settings.scaleU + 0.5f + settings.offsetU,
                        (nv - 0.5f) * settings.scaleV + 0.5f + settings.offsetV
                    )
                }
                builder.setCorner(fi, k, uvIdx)
            }
        }
        val built = builder.build(baseMap, methodLabel)
        return UVIslandManager.rebuildIslands(mesh, built)
    }

    internal fun buildOrthonormalBasis(normal: Vec3, rotationDeg: Float = 0f): Pair<Vec3, Vec3> {
        val n = normal.normalized().let { if (it.length() < 1e-4f) Vec3(0f, 0f, 1f) else it }
        val ref = if (abs(n.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        val t0 = ref.cross(n).normalized()
        val b0 = n.cross(t0).normalized()
        if (abs(rotationDeg) < 1e-4f) return t0 to b0
        val rad = Math.toRadians(rotationDeg.toDouble()).toFloat()
        val c = cos(rad); val s = sin(rad)
        return (t0 * c + b0 * s).normalized() to (b0 * c - t0 * s).normalized()
    }

    private fun resolveProjectionDirection(
        mesh: EditableMesh,
        settings: UvProjectionSettings,
        targetFaces: Set<Int>?
    ): Vec3 = when (settings.axis) {
        UvProjectionAxis.X -> Vec3(1f, 0f, 0f)
        UvProjectionAxis.Y -> Vec3(0f, 1f, 0f)
        UvProjectionAxis.Z -> Vec3(0f, 0f, 1f)
        UvProjectionAxis.CUSTOM -> Vec3(settings.customDirX, settings.customDirY, settings.customDirZ)
            .let { if (it.length() > 1e-5f) it.normalized() else Vec3(0f, 0f, 1f) }
        UvProjectionAxis.AUTO, UvProjectionAxis.VIEW -> {
            // Area-weighted average face normal; falls back to thinnest bounding axis
            var nx = 0f; var ny = 0f; var nz = 0f
            for (fi in mesh.faces.indices) {
                if (targetFaces != null && fi !in targetFaces) continue
                val n = mesh.faceNormal(fi)
                val a = mesh.faceArea(fi).coerceAtLeast(1e-5f)
                nx += n.x * a; ny += n.y * a; nz += n.z * a
            }
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-3f) Vec3(nx / len, ny / len, nz / len)
            else {
                val (mn, mx) = computeTargetBounds(mesh, targetFaces)
                val sx = mx.x - mn.x; val sy = mx.y - mn.y; val sz = mx.z - mn.z
                when {
                    sy <= sx && sy <= sz -> Vec3(0f, 1f, 0f)
                    sx <= sy && sx <= sz -> Vec3(1f, 0f, 0f)
                    else -> Vec3(0f, 0f, 1f)
                }
            }
        }
    }

    private fun resolveMajorAxis(mesh: EditableMesh, axis: UvProjectionAxis): Int = when (axis) {
        UvProjectionAxis.X -> 0
        UvProjectionAxis.Y -> 1
        UvProjectionAxis.Z -> 2
        else -> {
            val (mn, mx) = mesh.bounds()
            val sx = mx.x - mn.x; val sy = mx.y - mn.y; val sz = mx.z - mn.z
            when {
                sy >= sx && sy >= sz -> 1
                sx >= sy && sx >= sz -> 0
                else -> 2
            }
        }
    }

    private fun axisComp(v: Vec3, axis: Int): Float = when (axis) {
        0 -> v.x; 1 -> v.y; else -> v.z
    }

    internal fun computeTargetBounds(mesh: EditableMesh, targetFaces: Set<Int>?): Pair<Vec3, Vec3> {
        if (targetFaces == null) return mesh.bounds()
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (fi in targetFaces) {
            val poly = mesh.faces.getOrNull(fi) ?: continue
            for (vi in poly) {
                val p = mesh.vertices.getOrNull(vi) ?: continue
                if (p.x < minX) minX = p.x; if (p.x > maxX) maxX = p.x
                if (p.y < minY) minY = p.y; if (p.y > maxY) maxY = p.y
                if (p.z < minZ) minZ = p.z; if (p.z > maxZ) maxZ = p.z
            }
        }
        if (!minX.isFinite()) return mesh.bounds()
        return Vec3(minX, minY, minZ) to Vec3(maxX, maxY, maxZ)
    }

    internal fun normalizeSubsetBounds(
        mesh: EditableMesh,
        map: UvMapData,
        targetFaces: Set<Int>?,
        margin: Float
    ): UvMapData {
        val touched = HashSet<Int>()
        val offsets = map.buildFaceOffsets()
        for (fi in 0 until map.faceCount) {
            if (targetFaces != null && fi !in targetFaces) continue
            val off = offsets[fi]
            for (k in 0 until map.faceUvCounts[fi]) {
                val ui = map.faceUvIndices[off + k]
                if (ui >= 0 && ui * 2 + 1 < map.uvCoords.size) touched.add(ui)
            }
        }
        if (touched.isEmpty()) return UVIslandManager.rebuildIslands(mesh, map)
        var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
        for (ui in touched) {
            val u = map.uvCoords[ui * 2]; val v = map.uvCoords[ui * 2 + 1]
            if (u.isFinite() && v.isFinite()) {
                if (u < minU) minU = u; if (u > maxU) maxU = u
                if (v < minV) minV = v; if (v > maxV) maxV = v
            }
        }
        val spanU = (maxU - minU).coerceAtLeast(1e-5f)
        val spanV = (maxV - minV).coerceAtLeast(1e-5f)
        val inner = (1f - margin * 2f).coerceAtLeast(0.1f)
        val coords = map.uvCoords.copyOf()
        for (ui in touched) {
            coords[ui * 2] = margin + ((coords[ui * 2] - minU) / spanU) * inner
            coords[ui * 2 + 1] = margin + ((coords[ui * 2 + 1] - minV) / spanV) * inner
        }
        return UVIslandManager.rebuildIslands(mesh, map.copy(uvCoords = coords, revision = map.revision + 1))
    }
}

/**
 * Helper for constructing or partially updating an indexed per-face-corner [UvMapData]
 * cleanly with unused UV vertex compaction and pinned-vertex preservation.
 */
internal class UvMapBuilder(
    private val faceCounts: IntArray,
    private val faceOffsets: IntArray,
    private val faceIndices: IntArray,
    private val coords: ArrayList<Float>,
    private val pinnedOld: Set<Int>
) {
    fun addUv(u: Float, v: Float): Int {
        val idx = coords.size / 2
        coords.add(if (u.isFinite()) u else 0f)
        coords.add(if (v.isFinite()) v else 0f)
        return idx
    }

    fun setCorner(faceIndex: Int, cornerInFace: Int, uvVertexIndex: Int) {
        val off = faceOffsets[faceIndex]
        if (cornerInFace in 0 until faceCounts[faceIndex]) {
            faceIndices[off + cornerInFace] = uvVertexIndex
        }
    }

    fun build(template: UvMapData, methodLabel: String): UvMapData {
        // Compact unreferenced UV vertices so memory stays tight after partial re-unwraps
        val totalUv = coords.size / 2
        val remap = IntArray(totalUv) { -1 }
        val newCoords = ArrayList<Float>(coords.size)
        val newPinned = ArrayList<Int>(pinnedOld.size)
        val newIndices = IntArray(faceIndices.size) { -1 }

        for (i in faceIndices.indices) {
            val old = faceIndices[i]
            if (old !in 0 until totalUv) {
                newIndices[i] = -1
                continue
            }
            var mapped = remap[old]
            if (mapped < 0) {
                mapped = newCoords.size / 2
                remap[old] = mapped
                newCoords.add(coords[old * 2])
                newCoords.add(coords[old * 2 + 1])
                if (old in pinnedOld) newPinned.add(mapped)
            }
            newIndices[i] = mapped
        }

        return template.copy(
            uvCoords = newCoords.toFloatArray(),
            faceUvCounts = faceCounts,
            faceUvIndices = newIndices,
            pinnedUvVertices = newPinned.toIntArray(),
            lastUnwrapMethod = methodLabel,
            revision = template.revision + 1
        )
    }

    companion object {
        fun fromExistingForPartialUpdate(
            mesh: EditableMesh,
            existing: UvMapData,
            targetFaces: Set<Int>?
        ): UvMapBuilder {
            val fCount = mesh.faces.size
            val counts = IntArray(fCount) { mesh.faces[it].size }
            val offsets = IntArray(fCount)
            var total = 0
            for (i in 0 until fCount) {
                offsets[i] = total
                total += counts[i]
            }
            val indices = IntArray(total) { -1 }
            val coords = ArrayList<Float>(if (targetFaces == null) total * 2 else existing.uvCoords.size + total)
            val pinned = HashSet<Int>()

            if (targetFaces != null && existing.faceCount == fCount) {
                for (v in existing.uvCoords) coords.add(v)
                val exOff = existing.buildFaceOffsets()
                for (fi in 0 until fCount) {
                    if (fi in targetFaces) continue
                    val c = min(counts[fi], existing.faceUvCounts[fi])
                    for (k in 0 until c) {
                        indices[offsets[fi] + k] = existing.faceUvIndices[exOff[fi] + k]
                    }
                }
                for (p in existing.pinnedUvVertices) pinned.add(p)
            }
            return UvMapBuilder(counts, offsets, indices, coords, pinned)
        }
    }
}
