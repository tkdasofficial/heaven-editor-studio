package com.heaven.editor.studio.android.engine3d.textures

import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.*

/**
 * Tileable Procedural Texture Generators + Sobel Height-to-Normal Generator.
 * All seamless generators wrap periodically across [0..1] UVs for zero seam artifacts.
 */
object ProceduralTextureGenerator {

    fun generateFromRecipe(
        name: String,
        width: Int,
        height: Int,
        channelHint: TextureMapChannel,
        recipe: ProceduralTextureRecipe
    ): TextureAsset {
        val w = width.coerceIn(64, 4096)
        val h = height.coerceIn(64, 4096)
        val out = IntArray(w * h)
        val period = maxOf(2, recipe.scale.roundToInt())

        val rad = Math.toRadians(recipe.angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()

        val ca = recipe.colorAArgb
        val cb = recipe.colorBArgb
        val ar = ((ca ushr 16) and 0xFF) / 255f
        val ag = ((ca ushr 8) and 0xFF) / 255f
        val ab = (ca and 0xFF) / 255f
        val br = ((cb ushr 16) and 0xFF) / 255f
        val bg = ((cb ushr 8) and 0xFF) / 255f
        val bb = (cb and 0xFF) / 255f

        for (y in 0 until h) {
            val vRaw = y.toFloat() / h
            for (x in 0 until w) {
                val uRaw = x.toFloat() / w
                val u = if (abs(recipe.angleDeg) > 0.1f) (uRaw - 0.5f) * cosA - (vRaw - 0.5f) * sinA + 0.5f else uRaw
                val v = if (abs(recipe.angleDeg) > 0.1f) (uRaw - 0.5f) * sinA + (vRaw - 0.5f) * cosA + 0.5f else vRaw

                val rawVal = evaluatePattern(u, v, period, recipe)
                val t = (((rawVal - 0.5f) * recipe.contrast) + recipe.balance).coerceIn(0f, 1f)

                val rr = ar + (br - ar) * t
                val rg = ag + (bg - ag) * t
                val rb = ab + (bb - ab) * t
                val ri = (rr * 255f).roundToInt().coerceIn(0, 255)
                val gi = (rg * 255f).roundToInt().coerceIn(0, 255)
                val bi = (rb * 255f).roundToInt().coerceIn(0, 255)
                out[y * w + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }

        val finalAsset = TextureAssetManager.createFromArgb(
            name = name.ifBlank { recipe.patternType.label },
            width = w,
            height = h,
            argb = out,
            channelHint = channelHint,
            purpose = if (recipe.patternType.isMaskUtility) TextureAssetPurpose.MASK else TextureAssetPurpose.PROCEDURAL,
            recipe = recipe
        )

        return if (channelHint == TextureMapChannel.NORMAL) {
            generateNormalFromHeight(finalAsset, strength = recipe.normalStrength, outName = finalAsset.name)
        } else {
            finalAsset
        }
    }

    /**
     * Converts any height/grayscale or color TextureAsset into a tangent-space Normal Map using 3x3 Sobel gradients.
     */
    fun generateNormalFromHeight(
        source: TextureAsset,
        strength: Float = 2.4f,
        outName: String = "${source.name}_Normal"
    ): TextureAsset {
        val w = source.width
        val h = source.height
        val px = source.flattenedArgb
        val out = IntArray(w * h)

        fun luma(x: Int, y: Int): Float {
            val sx = ((x % w) + w) % w
            val sy = ((y % h) + h) % h
            val c = px[sy * w + sx]
            val r = ((c ushr 16) and 0xFF) / 255f
            val g = ((c ushr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            return 0.2126f * r + 0.7152f * g + 0.0722f * b
        }

        val str = strength.coerceIn(0.2f, 10f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val tl = luma(x - 1, y - 1); val t = luma(x, y - 1); val tr = luma(x + 1, y - 1)
                val l = luma(x - 1, y); val r = luma(x + 1, y)
                val bl = luma(x - 1, y + 1); val b = luma(x, y + 1); val br = luma(x + 1, y + 1)

                val dX = (tr + 2f * r + br) - (tl + 2f * l + bl)
                val dY = (bl + 2f * b + br) - (tl + 2f * t + tr)

                val nx = -dX * str
                val ny = -dY * str
                val nz = 1.0f
                val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)

                val cr = (((nx / len) * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                val cg = (((ny / len) * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                val cb = (((nz / len) * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                out[y * w + x] = (0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb
            }
        }
        return TextureAssetManager.createFromArgb(
            name = outName,
            width = w,
            height = h,
            argb = out,
            channelHint = TextureMapChannel.NORMAL,
            purpose = TextureAssetPurpose.PROCEDURAL,
            recipe = source.proceduralRecipe
        )
    }

    private fun evaluatePattern(uIn: Float, vIn: Float, period: Int, recipe: ProceduralTextureRecipe): Float {
        val u = uIn - floor(uIn)
        val v = vIn - floor(vIn)
        val seed = recipe.seed
        val oct = recipe.detailOctaves.coerceIn(1, 6)
        val scale = recipe.scale.coerceIn(1f, 64f)

        return when (recipe.patternType) {
            ProceduralPatternType.PERLIN_FBM -> fbmTileable(u, v, period, oct, recipe.roughness, seed)
            ProceduralPatternType.VORONOI_CELLULAR -> voronoiTileable(u, v, period.coerceAtLeast(2), seed)
            ProceduralPatternType.CHECKERBOARD -> {
                val c = period.coerceAtLeast(2)
                val ix = floor(u * c).toInt()
                val iy = floor(v * c).toInt()
                if (((ix + iy) and 1) == 0) 0.1f else 0.9f
            }
            ProceduralPatternType.GRADIENT_LINEAR -> u.coerceIn(0f, 1f)
            ProceduralPatternType.GRADIENT_RADIAL -> {
                val d = hypot(u - 0.5f, v - 0.5f) * 2f
                (1f - d).coerceIn(0f, 1f)
            }
            ProceduralPatternType.WOOD_GRAIN -> {
                val n = fbmTileable(u, v, period, 3, 0.5f, seed)
                val ring = sin((u * scale * 2.2f + n * (1.5f + recipe.distortion * 4f)) * PI.toFloat() * 2f)
                (ring * 0.5f + 0.5f) * 0.8f + n * 0.2f
            }
            ProceduralPatternType.MARBLE_VEINS -> {
                val n = fbmTileable(u, v, period, oct, 0.6f, seed + 13)
                val vein = abs(sin((u * scale + v * scale * 0.5f + n * (2.5f + recipe.distortion * 5f)) * PI.toFloat()))
                vein.pow(0.45f)
            }
            ProceduralPatternType.STONE_CONCRETE -> {
                val base = fbmTileable(u, v, period, oct, 0.65f, seed + 3)
                val pits = voronoiTileable(u, v, (period * 2).coerceAtLeast(4), seed + 29)
                (base * 0.72f + (1f - pits) * 0.28f).coerceIn(0f, 1f)
            }
            ProceduralPatternType.WOVEN_FABRIC -> {
                val threads = (period * 6).coerceAtLeast(12)
                val wx = sin(u * threads * PI.toFloat() * 2f) * 0.5f + 0.5f
                val wy = sin(v * threads * PI.toFloat() * 2f) * 0.5f + 0.5f
                val ix = floor(u * threads).toInt()
                val iy = floor(v * threads).toInt()
                val over = ((ix + iy) and 1) == 0
                val weave = if (over) wx * 0.85f + wy * 0.15f else wy * 0.85f + wx * 0.15f
                (weave * 0.8f + fbmTileable(u, v, period, 2, 0.5f, seed) * 0.2f).coerceIn(0f, 1f)
            }
            ProceduralPatternType.BRUSHED_METAL -> {
                val streaks = fbmTileable(u * 0.2f, v * 4f, maxOf(2, period), 3, 0.6f, seed + 71)
                (0.35f + streaks * 0.5f).coerceIn(0f, 1f)
            }
            ProceduralPatternType.SCRATCHES -> {
                var accum = 0f
                for (k in 0 until 8) {
                    val ang = hashFloat(seed, k, 11) * PI.toFloat() * 2f
                    val cu = cos(ang) * (u - 0.5f) - sin(ang) * (v - 0.5f)
                    val cv = sin(ang) * (u - 0.5f) + cos(ang) * (v - 0.5f)
                    val offset = (hashFloat(seed, k, 23) - 0.5f) * 0.8f
                    val dist = abs(cv - offset)
                    val mask = (1f - (dist / 0.008f)).coerceIn(0f, 1f)
                    val seg = fbmTileable(cu + 0.5f, 0.5f, period, 2, 0.5f, seed + k)
                    accum = maxOf(accum, mask * seg)
                }
                accum.coerceIn(0f, 1f)
            }
            ProceduralPatternType.DIRT_GRIME -> {
                val macro = fbmTileable(u, v, period, oct, 0.72f, seed + 99)
                val micro = fbmTileable(u, v, (period * 3).coerceAtLeast(6), 3, 0.75f, seed + 199)
                ((macro * 0.65f + micro * 0.35f).pow(1.4f)).coerceIn(0f, 1f)
            }
            ProceduralPatternType.RUST_WEAR -> {
                val edgeNoise = fbmTileable(u, v, period, oct, 0.68f, seed + 41)
                val vor = voronoiTileable(u, v, period.coerceAtLeast(3), seed + 83)
                ((edgeNoise * 0.7f + vor * 0.3f - 0.25f) * 1.6f).coerceIn(0f, 1f)
            }
        }
    }

    private fun fbmTileable(u: Float, v: Float, basePeriod: Int, octaves: Int, roughness: Float, seed: Int): Float {
        var total = 0f
        var amp = 1f
        var norm = 0f
        var per = basePeriod.coerceAtLeast(2)
        val pers = roughness.coerceIn(0.2f, 0.85f)
        for (o in 0 until octaves) {
            total += periodicNoise(u * per, v * per, per, seed + o * 31) * amp
            norm += amp
            amp *= pers
            per *= 2
        }
        return if (norm > 0f) total / norm else 0.5f
    }

    private fun periodicNoise(x: Float, y: Float, period: Int, seed: Int): Float {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val xf = x - xi
        val yf = y - yi
        val ux = xf * xf * (3f - 2f * xf)
        val uy = yf * yf * (3f - 2f * yf)
        val ix0 = ((xi % period) + period) % period
        val ix1 = (ix0 + 1) % period
        val iy0 = ((yi % period) + period) % period
        val iy1 = (iy0 + 1) % period

        val a = hashFloat(ix0, iy0, seed)
        val b = hashFloat(ix1, iy0, seed)
        val c = hashFloat(ix0, iy1, seed)
        val d = hashFloat(ix1, iy1, seed)
        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uy
    }

    private fun voronoiTileable(u: Float, v: Float, period: Int, seed: Int): Float {
        val x = u * period
        val y = v * period
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        var bestD = 9f
        for (dy in -1..1) {
            for (dx in -1..1) {
                val cx = ((ix + dx) % period + period) % period
                val cy = ((iy + dy) % period + period) % period
                val px = (ix + dx) + hashFloat(cx, cy, seed)
                val py = (iy + dy) + hashFloat(cx, cy, seed + 7)
                val d = hypot(px - x, py - y)
                if (d < bestD) bestD = d
            }
        }
        return bestD.coerceIn(0f, 1f)
    }

    private fun hashFloat(ix: Int, iy: Int, seed: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) ushr 8) / 16777215f
    }
}
