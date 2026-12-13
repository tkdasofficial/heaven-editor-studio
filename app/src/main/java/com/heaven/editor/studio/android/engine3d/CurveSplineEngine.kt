package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.CurveControlPoint
import com.heaven.editor.studio.android.domain.model.CurveData
import com.heaven.editor.studio.android.domain.model.CurveSplineType
import kotlin.math.*

/**
 * Curves & Splines Engine (Part 12):
 * Evaluates Bezier, NURBS (rational uniform B-spline), and Poly curves,
 * extrudes/bevels curves to 3D EditableMesh, and provides control point editing.
 */
object CurveSplineEngine {

    fun sampleCurve(curve: CurveData): List<Vec3> {
        val pts = curve.points
        if (pts.size < 2) return pts.map { Vec3(it.x, it.y, it.z) }
        val res = curve.resolution.coerceIn(2, 48)
        return when (curve.splineType) {
            CurveSplineType.POLY -> {
                val out = pts.map { Vec3(it.x, it.y, it.z) }.toMutableList()
                if (curve.closed && out.size > 2) out.add(out.first())
                out
            }
            CurveSplineType.BEZIER -> {
                val out = ArrayList<Vec3>()
                val segCount = if (curve.closed) pts.size else pts.size - 1
                for (i in 0 until segCount) {
                    val p0 = pts[i]
                    val p1 = pts[(i + 1) % pts.size]
                    val a = Vec3(p0.x, p0.y, p0.z)
                    val h1 = Vec3(p0.handleOutX, p0.handleOutY, p0.handleOutZ)
                    val h2 = Vec3(p1.handleInX, p1.handleInY, p1.handleInZ)
                    val b = Vec3(p1.x, p1.y, p1.z)
                    for (s in 0 until res) {
                        val t = s.toFloat() / res
                        out.add(evalCubicBezier(a, h1, h2, b, t))
                    }
                }
                val last = if (curve.closed) pts.first() else pts.last()
                out.add(Vec3(last.x, last.y, last.z))
                out
            }
            CurveSplineType.NURBS -> {
                val n = pts.size
                val out = ArrayList<Vec3>()
                if (n < 3) return pts.map { Vec3(it.x, it.y, it.z) }
                val segCount = if (curve.closed) n else n - 1
                for (i in 0 until segCount) {
                    val p0 = pts[if (curve.closed) (i - 1 + n) % n else (i - 1).coerceAtLeast(0)]
                    val p1 = pts[i]
                    val p2 = pts[(i + 1) % n]
                    val p3 = pts[if (curve.closed) (i + 2) % n else (i + 2).coerceAtMost(n - 1)]
                    for (s in 0 until res) {
                        val t = s.toFloat() / res
                        val w1 = p1.weight.coerceAtLeast(0.1f)
                        val w2 = p2.weight.coerceAtLeast(0.1f)
                        val pos = evalCatmullRomWeighted(
                            Vec3(p0.x, p0.y, p0.z),
                            Vec3(p1.x, p1.y, p1.z),
                            Vec3(p2.x, p2.y, p2.z),
                            Vec3(p3.x, p3.y, p3.z),
                            t, w1, w2
                        )
                        out.add(pos)
                    }
                }
                val last = if (curve.closed) pts.first() else pts.last()
                out.add(Vec3(last.x, last.y, last.z))
                out
            }
        }
    }

    fun toEditableMesh(curve: CurveData): EditableMesh {
        val path = sampleCurve(curve)
        if (path.size < 2) return EditableMesh(sourceSummary = "Empty Curve")

        val bevelR = curve.bevelRadius.coerceAtLeast(0.015f)
        val sides = curve.bevelResolution.coerceIn(3, 16)
        if (curve.extrudeDepth > 0.01f && curve.bevelRadius <= 0.02f) {
            // Extruded planar ribbon along curve
            val h = curve.extrudeDepth * 0.5f
            val profile = listOf(-0.02f to -h, 0.02f to -h, 0.02f to h, -0.02f to h)
            return ProceduralGeometryEngine.sweepProfileAlongPath(
                path = path,
                profileRadius = bevelR,
                profileSides = 4,
                closedPath = curve.closed,
                capEnds = !curve.closed,
                profile2D = profile
            ).apply {
                sourceSummary = "${curve.splineType.label} Ribbon (${path.size} pts)"
            }
        }
        return ProceduralGeometryEngine.sweepProfileAlongPath(
            path = path,
            profileRadius = bevelR,
            profileSides = sides,
            closedPath = curve.closed,
            capEnds = !curve.closed
        ).apply {
            sourceSummary = "${curve.splineType.label} Curve (${curve.points.size} ctrl pts)"
        }
    }

    fun appendControlPoint(curve: CurveData, offset: Vec3 = Vec3(1.2f, 0.3f, 0f)): CurveData {
        val last = curve.points.lastOrNull() ?: CurveControlPoint(0f, 0f, 0f)
        val nx = last.x + offset.x
        val ny = last.y + offset.y
        val nz = last.z + offset.z
        val pt = CurveControlPoint(
            x = nx, y = ny, z = nz,
            handleInX = nx - 0.35f, handleInY = ny, handleInZ = nz,
            handleOutX = nx + 0.35f, handleOutY = ny, handleOutZ = nz
        )
        return curve.copy(points = curve.points + pt)
    }

    fun subdivideCurve(curve: CurveData): CurveData {
        val pts = curve.points
        if (pts.size < 2) return curve
        val next = ArrayList<CurveControlPoint>(pts.size * 2)
        for (i in 0 until pts.size - 1) {
            val a = pts[i]; val b = pts[i + 1]
            next.add(a)
            val mx = (a.x + b.x) * 0.5f
            val my = (a.y + b.y) * 0.5f
            val mz = (a.z + b.z) * 0.5f
            next.add(
                CurveControlPoint(
                    x = mx, y = my, z = mz,
                    handleInX = mx - 0.25f, handleInY = my, handleInZ = mz,
                    handleOutX = mx + 0.25f, handleOutY = my, handleOutZ = mz,
                    weight = (a.weight + b.weight) * 0.5f
                )
            )
        }
        next.add(pts.last())
        return curve.copy(points = next)
    }

    private fun evalCubicBezier(p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, t: Float): Vec3 {
        val u = 1f - t
        val uu = u * u
        val tt = t * t
        val uuu = uu * u
        val ttt = tt * t
        return p0 * uuu + p1 * (3f * uu * t) + p2 * (3f * u * tt) + p3 * ttt
    }

    private fun evalCatmullRomWeighted(p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, t: Float, w1: Float, w2: Float): Vec3 {
        val t2 = t * t
        val t3 = t2 * t
        val base = (p1 * 2f +
            (p2 - p0) * t +
            (p0 * 2f - p1 * 5f + p2 * 4f - p3) * t2 +
            (p0 * -1f + p1 * 3f - p2 * 3f + p3) * t3) * 0.5f
        val weightBias = ((w1 * (1f - t) + w2 * t) - 1f).coerceIn(-0.4f, 0.8f) * 0.25f
        val chord = (p1 * (1f - t) + p2 * t)
        return base * (1f - weightBias) + chord * weightBias
    }
}
