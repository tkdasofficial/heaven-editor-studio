package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.*

data class Quat4(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f) {
    fun normalized(): Quat4 {
        val len = sqrt(x * x + y * y + z * z + w * w)
        return if (len > 1e-6f) Quat4(x / len, y / len, z / len, w / len) else Quat4()
    }
}

/**
 * Pure-JVM Keyframe, Bezier F-Curve, Extrapolation, Quaternion SLERP, and Euler Continuity engine.
 */
object InterpolationEngine {

    fun evaluateChannel(
        channel: AnimationChannel,
        frame: Float,
        defaultValue: Float = 0f
    ): Float {
        if (channel.muted) return defaultValue
        val keys = channel.keyframes
        if (keys.isEmpty()) return defaultValue
        val sorted = if (isSortedByFrame(keys)) keys else keys.sortedBy { it.frame }
        if (sorted.size == 1) return sorted[0].value

        val first = sorted.first()
        val last = sorted.last()
        val span = (last.frame - first.frame).coerceAtLeast(1e-4f)

        // Pre-extrapolation
        if (frame < first.frame) {
            return when (channel.preExtrapolation) {
                ExtrapolationMode.CONSTANT -> first.value
                ExtrapolationMode.LINEAR -> {
                    val k1 = sorted[1]
                    val dx = (k1.frame - first.frame).coerceAtLeast(1e-4f)
                    val slope = if (first.interpolation == KeyframeInterpolationType.BEZIER && abs(first.handleOut.x) > 1e-3f) {
                        first.handleOut.y / first.handleOut.x
                    } else {
                        (k1.value - first.value) / dx
                    }
                    first.value + slope * (frame - first.frame)
                }
                ExtrapolationMode.CYCLIC -> {
                    val offset = (frame - first.frame).mod(span)
                    evaluateInBounds(sorted, first.frame + offset)
                }
                ExtrapolationMode.PING_PONG -> {
                    val cycles = floor((first.frame - frame) / span).toInt()
                    val rem = (first.frame - frame) - cycles * span
                    val mapped = if (cycles % 2 == 0) first.frame + rem else last.frame - rem
                    evaluateInBounds(sorted, mapped)
                }
            }
        }

        // Post-extrapolation
        if (frame > last.frame) {
            return when (channel.postExtrapolation) {
                ExtrapolationMode.CONSTANT -> last.value
                ExtrapolationMode.LINEAR -> {
                    val prev = sorted[sorted.size - 2]
                    val dx = (last.frame - prev.frame).coerceAtLeast(1e-4f)
                    val slope = if (last.interpolation == KeyframeInterpolationType.BEZIER && abs(last.handleIn.x) > 1e-3f) {
                        last.handleIn.y / last.handleIn.x
                    } else {
                        (last.value - prev.value) / dx
                    }
                    last.value + slope * (frame - last.frame)
                }
                ExtrapolationMode.CYCLIC -> {
                    val offset = (frame - first.frame).mod(span)
                    evaluateInBounds(sorted, first.frame + offset)
                }
                ExtrapolationMode.PING_PONG -> {
                    val over = frame - last.frame
                    val cycles = floor(over / span).toInt()
                    val rem = over - cycles * span
                    val mapped = if (cycles % 2 == 0) last.frame - rem else first.frame + rem
                    evaluateInBounds(sorted, mapped)
                }
            }
        }

        return evaluateInBounds(sorted, frame)
    }

    private fun evaluateInBounds(sorted: List<AnimationKeyframe>, frame: Float): Float {
        if (frame <= sorted.first().frame) return sorted.first().value
        if (frame >= sorted.last().frame) return sorted.last().value

        // Binary search segment
        var lo = 0
        var hi = sorted.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].frame <= frame) lo = mid else hi = mid
        }
        val k0 = sorted[lo]
        val k1 = sorted[hi]
        val dt = k1.frame - k0.frame
        if (dt <= 1e-5f) return k1.value
        val u = ((frame - k0.frame) / dt).coerceIn(0f, 1f)

        return when (k0.interpolation) {
            KeyframeInterpolationType.STEPPED -> k0.value
            KeyframeInterpolationType.LINEAR -> k0.value + (k1.value - k0.value) * u
            KeyframeInterpolationType.EASE_IN -> {
                val e = u * u * u
                k0.value + (k1.value - k0.value) * e
            }
            KeyframeInterpolationType.EASE_OUT -> {
                val inv = 1f - u
                val e = 1f - inv * inv * inv
                k0.value + (k1.value - k0.value) * e
            }
            KeyframeInterpolationType.EASE_IN_OUT,
            KeyframeInterpolationType.SMOOTH -> {
                val e = u * u * (3f - 2f * u)
                k0.value + (k1.value - k0.value) * e
            }
            KeyframeInterpolationType.BEZIER,
            KeyframeInterpolationType.CUSTOM -> evaluateCubicBezierSegment(k0, k1, frame)
        }
    }

    /**
     * Evaluates a weighted 2D cubic Bezier curve between k0 and k1 by solving X(t) == frame
     * with monotonic handle clamping + Newton-Raphson / bisection hybrid refinement.
     */
    fun evaluateCubicBezierSegment(
        k0: AnimationKeyframe,
        k1: AnimationKeyframe,
        frame: Float
    ): Float {
        val x0 = k0.frame
        val x3 = k1.frame
        val span = (x3 - x0).coerceAtLeast(1e-5f)
        if (frame <= x0) return k0.value
        if (frame >= x3) return k1.value

        val y0 = k0.value
        val y3 = k1.value

        val rawH0x = k0.handleOut.x.let { if (it <= 1e-4f) span * 0.333f else it }
        val rawH1x = k1.handleIn.x.let { if (it >= -1e-4f) -span * 0.333f else it }

        // Clamp handles horizontally so X(t) stays single-valued (monotonic)
        var x1 = (x0 + rawH0x).coerceIn(x0, x3)
        var x2 = (x3 + rawH1x).coerceIn(x0, x3)
        if (x1 > x2) {
            val mid = (x1 + x2) * 0.5f
            x1 = mid
            x2 = mid
        }

        val y1 = y0 + k0.handleOut.y
        val y2 = y3 + k1.handleIn.y

        // Initial guess
        var t = ((frame - x0) / span).coerceIn(0f, 1f)
        var tLo = 0f
        var tHi = 1f

        for (iter in 0 until 14) {
            val mt = 1f - t
            val xAt = mt * mt * mt * x0 +
                3f * mt * mt * t * x1 +
                3f * mt * t * t * x2 +
                t * t * t * x3
            val err = xAt - frame
            if (abs(err) < 1e-4f) break
            if (err < 0f) tLo = t else tHi = t
            val dxdt = 3f * mt * mt * (x1 - x0) +
                6f * mt * t * (x2 - x1) +
                3f * t * t * (x3 - x2)
            val next = if (abs(dxdt) > 1e-5f) t - err / dxdt else (tLo + tHi) * 0.5f
            t = if (next > tLo && next < tHi) next else (tLo + tHi) * 0.5f
        }

        val mt = 1f - t
        return mt * mt * mt * y0 +
            3f * mt * mt * t * y1 +
            3f * mt * t * t * y2 +
            t * t * t * y3
    }

    /**
     * Recomputes smooth C1 auto-handles for keyframes whose handleMode is AUTO or VECTOR.
     */
    fun recomputeAutoHandles(keyframes: List<AnimationKeyframe>): List<AnimationKeyframe> {
        if (keyframes.isEmpty()) return keyframes
        val sorted = keyframes.sortedBy { it.frame }
        return sorted.mapIndexed { idx, kf ->
            when (kf.handleMode) {
                TangentHandleMode.BROKEN, TangentHandleMode.ALIGNED -> kf
                TangentHandleMode.VECTOR -> {
                    val prev = sorted.getOrNull(idx - 1)
                    val next = sorted.getOrNull(idx + 1)
                    val inH = if (prev != null) BezierHandle((prev.frame - kf.frame) / 3f, (prev.value - kf.value) / 3f) else BezierHandle(-2f, 0f)
                    val outH = if (next != null) BezierHandle((next.frame - kf.frame) / 3f, (next.value - kf.value) / 3f) else BezierHandle(2f, 0f)
                    kf.copy(handleIn = inH, handleOut = outH)
                }
                TangentHandleMode.AUTO -> {
                    val prev = sorted.getOrNull(idx - 1)
                    val next = sorted.getOrNull(idx + 1)
                    val dxLeft = if (prev != null) (kf.frame - prev.frame).coerceAtLeast(1f) else 6f
                    val dxRight = if (next != null) (next.frame - kf.frame).coerceAtLeast(1f) else 6f
                    val slope = when {
                        prev != null && next != null -> {
                            // Catmull-Rom weighted tangent clamped on local extrema
                            val dv1 = kf.value - prev.value
                            val dv2 = next.value - kf.value
                            if (dv1 * dv2 <= 0f) 0f else (next.value - prev.value) / (dxLeft + dxRight)
                        }
                        else -> 0f
                    }
                    val hInX = -(dxLeft / 3f)
                    val hOutX = (dxRight / 3f)
                    kf.copy(
                        handleIn = BezierHandle(hInX, hInX * slope),
                        handleOut = BezierHandle(hOutX, hOutX * slope)
                    )
                }
            }
        }
    }

    // ==================== QUATERNION & EULER CONTINUITY ====================

    fun eulerDegToQuat(rxDeg: Float, ryDeg: Float, rzDeg: Float): Quat4 {
        val hx = Math.toRadians(rxDeg.toDouble()) * 0.5
        val hy = Math.toRadians(ryDeg.toDouble()) * 0.5
        val hz = Math.toRadians(rzDeg.toDouble()) * 0.5
        val cx = cos(hx); val sx = sin(hx)
        val cy = cos(hy); val sy = sin(hy)
        val cz = cos(hz); val sz = sin(hz)
        return Quat4(
            x = (sx * cy * cz - cx * sy * sz).toFloat(),
            y = (cx * sy * cz + sx * cy * sz).toFloat(),
            z = (cx * cy * sz - sx * sy * cz).toFloat(),
            w = (cx * cy * cz + sx * sy * sz).toFloat()
        ).normalized()
    }

    fun quatToEulerDeg(q: Quat4): Triple<Float, Float, Float> {
        val n = q.normalized()
        val sinr = 2.0 * (n.w * n.x + n.y * n.z)
        val cosr = 1.0 - 2.0 * (n.x * n.x + n.y * n.y)
        val rx = atan2(sinr, cosr)
        val sinp = (2.0 * (n.w * n.y - n.z * n.x)).coerceIn(-1.0, 1.0)
        val ry = asin(sinp)
        val siny = 2.0 * (n.w * n.z + n.x * n.y)
        val cosy = 1.0 - 2.0 * (n.y * n.y + n.z * n.z)
        val rz = atan2(siny, cosy)
        val deg = (180.0 / PI).toFloat()
        return Triple(rx.toFloat() * deg, ry.toFloat() * deg, rz.toFloat() * deg)
    }

    fun slerpShortestPath(a: Quat4, bRaw: Quat4, tRaw: Float): Quat4 {
        val t = tRaw.coerceIn(0f, 1f)
        val q0 = a.normalized()
        var b = bRaw.normalized()
        var dot = q0.x * b.x + q0.y * b.y + q0.z * b.z + q0.w * b.w
        if (dot < 0f) {
            b = Quat4(-b.x, -b.y, -b.z, -b.w)
            dot = -dot
        }
        if (dot > 0.9995f) {
            return Quat4(
                q0.x + t * (b.x - q0.x),
                q0.y + t * (b.y - q0.y),
                q0.z + t * (b.z - q0.z),
                q0.w + t * (b.w - q0.w)
            ).normalized()
        }
        val theta0 = acos(dot.coerceIn(-1f, 1f))
        val theta = theta0 * t
        val sinTheta = sin(theta)
        val sinTheta0 = sin(theta0).coerceAtLeast(1e-6f)
        val s0 = cos(theta) - dot * sinTheta / sinTheta0
        val s1 = sinTheta / sinTheta0
        return Quat4(
            s0 * q0.x + s1 * b.x,
            s0 * q0.y + s1 * b.y,
            s0 * q0.z + s1 * b.z,
            s0 * q0.w + s1 * b.w
        ).normalized()
    }

    fun evaluateQuaternionKeys(keys: List<QuaternionKeyframe>, frame: Float): Quat4? {
        if (keys.isEmpty()) return null
        val sorted = if (keys.size == 1) keys else keys.sortedBy { it.frame }
        if (sorted.size == 1 || frame <= sorted.first().frame) {
            val k = sorted.first()
            return Quat4(k.qx, k.qy, k.qz, k.qw).normalized()
        }
        if (frame >= sorted.last().frame) {
            val k = sorted.last()
            return Quat4(k.qx, k.qy, k.qz, k.qw).normalized()
        }
        var lo = 0
        var hi = sorted.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].frame <= frame) lo = mid else hi = mid
        }
        val k0 = sorted[lo]
        val k1 = sorted[hi]
        val dt = (k1.frame - k0.frame).coerceAtLeast(1e-5f)
        val u = ((frame - k0.frame) / dt).coerceIn(0f, 1f)
        val q0 = Quat4(k0.qx, k0.qy, k0.qz, k0.qw)
        if (k0.interpolation == KeyframeInterpolationType.STEPPED) return q0.normalized()
        val shapedU = when (k0.interpolation) {
            KeyframeInterpolationType.EASE_IN -> u * u * u
            KeyframeInterpolationType.EASE_OUT -> 1f - (1f - u) * (1f - u) * (1f - u)
            KeyframeInterpolationType.EASE_IN_OUT, KeyframeInterpolationType.SMOOTH -> u * u * (3f - 2f * u)
            else -> u
        }
        return slerpShortestPath(q0, Quat4(k1.qx, k1.qy, k1.qz, k1.qw), shapedU)
    }

    /**
     * Eliminates 360-degree branch discontinuities along an ordered sequence of Euler angles.
     */
    fun unwrapEulerSequence(anglesDeg: List<Float>): List<Float> {
        if (anglesDeg.size <= 1) return anglesDeg
        val out = ArrayList<Float>(anglesDeg.size)
        var prev = anglesDeg[0]
        out += prev
        for (i in 1 until anglesDeg.size) {
            var curr = anglesDeg[i]
            while (curr - prev > 180f) curr -= 360f
            while (curr - prev < -180f) curr += 360f
            out += curr
            prev = curr
        }
        return out
    }

    private fun isSortedByFrame(keys: List<AnimationKeyframe>): Boolean {
        for (i in 1 until keys.size) {
            if (keys[i].frame < keys[i - 1].frame) return false
        }
        return true
    }
}
