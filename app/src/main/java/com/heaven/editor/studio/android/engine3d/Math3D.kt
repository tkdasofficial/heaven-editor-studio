package com.heaven.editor.studio.android.engine3d

import kotlin.math.*

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }
}

// Double-precision vector for large-world coordinates and origin rebasing
data class Vec3d(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3d) = Vec3d(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3d) = Vec3d(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3d(x * s, y * s, z * s)
    fun dot(o: Vec3d): Double = x * o.x + y * o.y + z * o.z
    fun lengthSquared(): Double = x * x + y * y + z * z
    fun length(): Double = sqrt(lengthSquared())
    fun toVec3(): Vec3 = Vec3(x.toFloat(), y.toFloat(), z.toFloat())
}

// 6 clip-space frustum planes (ax + by + cz + d >= 0 means inside)
data class FrustumPlane(val a: Float, val b: Float, val c: Float, val d: Float) {
    fun distanceToPoint(x: Float, y: Float, z: Float): Float = a * x + b * y + c * z + d
}

data class FrustumPlanes(val planes: List<FrustumPlane>) {
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        for (i in 0 until planes.size) {
            val p = planes[i]
            if (p.a * cx + p.b * cy + p.c * cz + p.d < -radius) return false
        }
        return true
    }
}

/**
 * Zero-allocation 6-plane frustum stored flat (6 * 4 = 24 floats) for hot-loop culling.
 */
class FrustumPlanesArray {
    val data = FloatArray(24)

    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        val negR = -radius
        var base = 0
        while (base < 24) {
            val dist = data[base] * cx + data[base + 1] * cy + data[base + 2] * cz + data[base + 3]
            if (dist < negR) return false
            base += 4
        }
        return true
    }

    fun toFrustumPlanes(): FrustumPlanes {
        val list = ArrayList<FrustumPlane>(6)
        var base = 0
        while (base < 24) {
            list.add(FrustumPlane(data[base], data[base + 1], data[base + 2], data[base + 3]))
            base += 4
        }
        return FrustumPlanes(list)
    }
}

object Math3D {

    fun identity(): FloatArray = FloatArray(16).apply { identityInto(this) }

    fun identityInto(out: FloatArray) {
        out.fill(0f)
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
    }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        multiplyInto(out, a, b)
        return out
    }

    fun multiplyInto(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (col in 0..3) {
            val c4 = col * 4
            val b0 = b[c4]
            val b1 = b[c4 + 1]
            val b2 = b[c4 + 2]
            val b3 = b[c4 + 3]
            out[c4]     = a[0] * b0 + a[4] * b1 + a[8]  * b2 + a[12] * b3
            out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9]  * b2 + a[13] * b3
            out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3
            out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3
        }
    }

    fun perspective(fovDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val out = FloatArray(16)
        perspectiveInto(out, fovDeg, aspect, near, far)
        return out
    }

    fun perspectiveInto(out: FloatArray, fovDeg: Float, aspect: Float, near: Float, far: Float) {
        val safeNear = near.coerceAtLeast(0.01f)
        val safeFar = far.coerceAtLeast(safeNear + 10f)
        out.fill(0f)
        val f = 1f / tan(Math.toRadians(fovDeg.toDouble()) * 0.5).toFloat()
        out[0] = f / aspect.coerceAtLeast(0.1f)
        out[5] = f
        out[10] = (safeFar + safeNear) / (safeNear - safeFar)
        out[11] = -1f
        out[14] = (2f * safeFar * safeNear) / (safeNear - safeFar)
    }

    fun ortho(halfW: Float, halfH: Float, near: Float, far: Float): FloatArray {
        val out = FloatArray(16)
        orthoInto(out, halfW, halfH, near, far)
        return out
    }

    fun orthoInto(out: FloatArray, halfW: Float, halfH: Float, near: Float, far: Float) {
        out.fill(0f)
        out[0] = 1f / halfW.coerceAtLeast(0.01f)
        out[5] = 1f / halfH.coerceAtLeast(0.01f)
        out[10] = -2f / (far - near)
        out[14] = -(far + near) / (far - near)
        out[15] = 1f
    }

    fun lookAt(eye: Vec3, center: Vec3, up: Vec3): FloatArray {
        val out = FloatArray(16)
        lookAtInto(out, eye.x, eye.y, eye.z, center.x, center.y, center.z, up.x, up.y, up.z)
        return out
    }

    fun lookAtInto(
        out: FloatArray,
        ex: Float, ey: Float, ez: Float,
        cx: Float, cy: Float, cz: Float,
        ux: Float, uy: Float, uz: Float
    ) {
        var fx = cx - ex
        var fy = cy - ey
        var fz = cz - ez
        val fLen = sqrt(fx * fx + fy * fy + fz * fz)
        if (fLen > 1e-6f) {
            val inv = 1f / fLen
            fx *= inv; fy *= inv; fz *= inv
        } else {
            fx = 0f; fy = 1f; fz = 0f
        }

        // s = f x up
        var sx = fy * uz - fz * uy
        var sy = fz * ux - fx * uz
        var sz = fx * uy - fy * ux
        val sLen = sqrt(sx * sx + sy * sy + sz * sz)
        if (sLen > 1e-6f) {
            val inv = 1f / sLen
            sx *= inv; sy *= inv; sz *= inv
        } else {
            sx = 1f; sy = 0f; sz = 0f
        }

        // u = s x f
        val uux = sy * fz - sz * fy
        val uuy = sz * fx - sx * fz
        val uuz = sx * fy - sy * fx

        out[0] = sx;  out[4] = sy;  out[8]  = sz;  out[12] = -(sx * ex + sy * ey + sz * ez)
        out[1] = uux; out[5] = uuy; out[9]  = uuz; out[13] = -(uux * ex + uuy * ey + uuz * ez)
        out[2] = -fx; out[6] = -fy; out[10] = -fz; out[14] = (fx * ex + fy * ey + fz * ez)
        out[3] = 0f;  out[7] = 0f;  out[11] = 0f;  out[15] = 1f
    }

    // Dynamic near/far planes prevent depth-buffer z-fighting at close range AND clipping at multi-km range
    fun computeDynamicNearFar(cameraDistance: Double, maxRenderDistance: Double): Pair<Float, Float> {
        val near = (cameraDistance * 0.04).coerceIn(0.18, 80.0).toFloat()
        val adaptiveFar = maxOf(cameraDistance * 140.0, 1050.0)
        val far = maxOf(minOf(maxRenderDistance, adaptiveFar), cameraDistance * 6.0, 600.0)
            .coerceAtMost(2_000_000.0)
            .toFloat()
        return near to far
    }

    fun trsMatrix(
        tx: Float, ty: Float, tz: Float,
        rxDeg: Float, ryDeg: Float, rzDeg: Float,
        sx: Float, sy: Float, sz: Float
    ): FloatArray {
        val out = FloatArray(16)
        trsMatrixInto(out, tx, ty, tz, rxDeg, ryDeg, rzDeg, sx, sy, sz)
        return out
    }

    fun trsMatrixInto(
        out: FloatArray,
        tx: Float, ty: Float, tz: Float,
        rxDeg: Float, ryDeg: Float, rzDeg: Float,
        sx: Float, sy: Float, sz: Float
    ) {
        val rx = Math.toRadians(rxDeg.toDouble()).toFloat()
        val ry = Math.toRadians(ryDeg.toDouble()).toFloat()
        val rz = Math.toRadians(rzDeg.toDouble()).toFloat()

        val cx = cos(rx); val sxr = sin(rx)
        val cy = cos(ry); val syr = sin(ry)
        val cz = cos(rz); val szr = sin(rz)

        val r00 = cy * cz
        val r01 = cz * sxr * syr - cx * szr
        val r02 = cx * cz * syr + sxr * szr

        val r10 = cy * szr
        val r11 = cx * cz + sxr * syr * szr
        val r12 = cx * syr * szr - cz * sxr

        val r20 = -syr
        val r21 = cy * sxr
        val r22 = cx * cy

        out[0] = r00 * sx; out[1] = r10 * sx; out[2] = r20 * sx;  out[3] = 0f
        out[4] = r01 * sy; out[5] = r11 * sy; out[6] = r21 * sy;  out[7] = 0f
        out[8] = r02 * sz; out[9] = r12 * sz; out[10] = r22 * sz; out[11] = 0f
        out[12] = tx;      out[13] = ty;      out[14] = tz;       out[15] = 1f
    }

    // Subtracts Double worldOrigin BEFORE narrowing to 32-bit Float matrix for GPU precision
    fun trsMatrixRelative(
        worldX: Double, worldY: Double, worldZ: Double,
        origin: Vec3d,
        rxDeg: Float, ryDeg: Float, rzDeg: Float,
        sx: Double, sy: Double, sz: Double
    ): FloatArray {
        val out = FloatArray(16)
        trsMatrixRelativeInto(out, worldX, worldY, worldZ, origin, rxDeg, ryDeg, rzDeg, sx, sy, sz)
        return out
    }

    fun trsMatrixRelativeInto(
        out: FloatArray,
        worldX: Double, worldY: Double, worldZ: Double,
        origin: Vec3d,
        rxDeg: Float, ryDeg: Float, rzDeg: Float,
        sx: Double, sy: Double, sz: Double
    ) {
        trsMatrixInto(
            out,
            (worldX - origin.x).toFloat(),
            (worldY - origin.y).toFloat(),
            (worldZ - origin.z).toFloat(),
            rxDeg, ryDeg, rzDeg,
            sx.toFloat(), sy.toFloat(), sz.toFloat()
        )
    }

    fun cameraEye(
        targetX: Float, targetY: Float, targetZ: Float,
        yawDeg: Float, pitchDeg: Float, distance: Float
    ): Vec3 {
        val yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
        val pitch = Math.toRadians(pitchDeg.coerceIn(-85f, 85f).toDouble()).toFloat()
        val cosP = cos(pitch)
        val x = targetX + distance * cosP * sin(yaw)
        val y = targetY + distance * sin(pitch)
        val z = targetZ + distance * cosP * cos(yaw)
        return Vec3(x, y, z)
    }

    fun cameraEyeD(
        targetX: Double, targetY: Double, targetZ: Double,
        yawDeg: Float, pitchDeg: Float, distance: Double
    ): Vec3d {
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.coerceIn(-85f, 85f).toDouble())
        val cosP = cos(pitch)
        val x = targetX + distance * cosP * sin(yaw)
        val y = targetY + distance * sin(pitch)
        val z = targetZ + distance * cosP * cos(yaw)
        return Vec3d(x, y, z)
    }

    fun extractFrustumPlanes(vp: FloatArray): FrustumPlanes {
        val arr = FrustumPlanesArray()
        extractFrustumPlanesInto(vp, arr)
        return arr.toFrustumPlanes()
    }

    // Zero-allocation Gribb-Hartmann frustum plane extraction from column-major VP matrix
    fun extractFrustumPlanesInto(vp: FloatArray, out: FrustumPlanesArray) {
        fun setNormalizedPlane(slot: Int, a: Float, b: Float, c: Float, d: Float) {
            val inv = 1f / sqrt(a * a + b * b + c * c).coerceAtLeast(1e-6f)
            val base = slot * 4
            out.data[base] = a * inv
            out.data[base + 1] = b * inv
            out.data[base + 2] = c * inv
            out.data[base + 3] = d * inv
        }
        val r00 = vp[0]; val r01 = vp[4]; val r02 = vp[8];  val r03 = vp[12]
        val r10 = vp[1]; val r11 = vp[5]; val r12 = vp[9];  val r13 = vp[13]
        val r20 = vp[2]; val r21 = vp[6]; val r22 = vp[10]; val r23 = vp[14]
        val r30 = vp[3]; val r31 = vp[7]; val r32 = vp[11]; val r33 = vp[15]

        setNormalizedPlane(0, r30 + r00, r31 + r01, r32 + r02, r33 + r03) // Left
        setNormalizedPlane(1, r30 - r00, r31 - r01, r32 - r02, r33 - r03) // Right
        setNormalizedPlane(2, r30 + r10, r31 + r11, r32 + r12, r33 + r13) // Bottom
        setNormalizedPlane(3, r30 - r10, r31 - r11, r32 - r12, r33 - r13) // Top
        setNormalizedPlane(4, r30 + r20, r31 + r21, r32 + r22, r33 + r23) // Near
        setNormalizedPlane(5, r30 - r20, r31 - r21, r32 - r22, r33 - r23) // Far
    }

    fun projectPoint(point: Vec3, mvp: FloatArray, viewW: Float, viewH: Float): Pair<Float, Float>? {
        val cx = mvp[0] * point.x + mvp[4] * point.y + mvp[8] * point.z + mvp[12]
        val cy = mvp[1] * point.x + mvp[5] * point.y + mvp[9] * point.z + mvp[13]
        val cw = mvp[3] * point.x + mvp[7] * point.y + mvp[11] * point.z + mvp[15]
        if (cw <= 0.001f) return null
        val ndcX = cx / cw
        val ndcY = cy / cw
        val sx = (ndcX * 0.5f + 0.5f) * viewW
        val sy = (0.5f - ndcY * 0.5f) * viewH
        return sx to sy
    }

    fun distancePointToRay(point: Vec3, rayOrigin: Vec3, rayDir: Vec3): Float {
        val toPoint = point - rayOrigin
        val proj = toPoint.dot(rayDir).coerceAtLeast(0f)
        val closest = rayOrigin + rayDir * proj
        return (point - closest).length()
    }
}
