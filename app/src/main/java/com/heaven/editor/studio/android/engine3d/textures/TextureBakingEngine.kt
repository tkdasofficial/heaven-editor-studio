package com.heaven.editor.studio.android.engine3d.textures

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.materials.MaterialPresetsAndWorkflows
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import com.heaven.editor.studio.android.engine3d.uv.UVValidationEngine
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.*

/**
 * Phase 5: Texture Baking Engine & Pure-Kotlin PNG Codec.
 * Supports Base Color, Normal (Tangent & Object Space, including High-to-Low Poly cage raycasting),
 * Ambient Occlusion (hemisphere raycast), Roughness, Metallic, Emission, Height, and Combined PBR lighting,
 * plus border dilation (UV bake padding) and ORM packing.
 */
object TextureBakingEngine {

    data class BakeResult(
        val bakedTextures: Map<BakeTargetChannel, TextureAsset>,
        val packedOrmTexture: TextureAsset? = null,
        val uvValidationWarnings: List<String> = emptyList(),
        val summary: String
    )

    fun bakeTexturesForObject(
        obj: SceneObject3D,
        materialsById: Map<String, MaterialSlot3D>,
        texturesById: Map<String, TextureAsset>,
        settings: TextureBakeSettings,
        highPolySource: SceneObject3D? = null,
        shouldCancel: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): BakeResult {
        val lowMesh = EditableMesh.fromSceneObject(obj)
        val uvData = UVMappingEngine.ensureUvData(lowMesh, obj.uvData)
        val uvMap = uvData.maps.firstOrNull { it.channelIndex == settings.uvChannelIndex }
            ?: uvData.activeMap
            ?: return BakeResult(emptyMap(), summary = "Object has no UV map to bake onto.")

        val valReport = UVValidationEngine.validate(obj.id, lowMesh, uvData)
        val warnings = valReport.issues.map { "${it.severity.label}: ${it.title}" }

        val w = settings.resolution.coerceIn(64, 2048)
        val h = settings.resolution.coerceIn(64, 2048)
        val totalPx = w * h

        val highMesh = highPolySource?.let { EditableMesh.fromSceneObject(it) }
        val highTriCache = highMesh?.let { buildTriangleCache(it) }

        val buffers = settings.selectedChannels.associateWith { IntArray(totalPx) }
        val filledMask = BooleanArray(totalPx)

        // Precompute smooth vertex normals on low mesh
        val vertNorms = Array(lowMesh.vertices.size) { Vec3(0f, 0f, 0f) }
        val lowTriCache = buildTriangleCache(lowMesh)
        for (fi in lowMesh.faces.indices) {
            val fn = lowMesh.faceNormal(fi)
            for (vi in lowMesh.faces[fi]) {
                if (vi in vertNorms.indices) vertNorms[vi] = vertNorms[vi] + fn
            }
        }
        for (vi in vertNorms.indices) {
            val n = vertNorms[vi]
            vertNorms[vi] = if (n.length() > 1e-5f) n.normalized() else Vec3(0f, 1f, 0f)
        }

        val totalFaces = lowMesh.faces.size.coerceAtLeast(1)
        val samples = settings.samples.coerceIn(1, 32)
        val marginPx = settings.dilationMarginPx.coerceIn(0, 32)

        val preparedGraphs = HashMap<String, Pair<ShaderNodeEngine.PreparedShaderGraph, ShaderNodeEngine.EvalContext>>()
        val faceOffsets = uvMap.buildFaceOffsets()
        for (fi in lowMesh.faces.indices) {
            if (shouldCancel()) break
            if (fi % maxOf(1, totalFaces / 16) == 0) {
                onProgress((fi.toFloat() / totalFaces) * 0.8f, "Baking face ${fi + 1} / $totalFaces…")
            }
            val face = lowMesh.faces[fi]
            if (face.size < 3 || fi >= uvMap.faceUvCounts.size) continue
            val count = uvMap.faceUvCounts[fi]
            if (count < face.size) continue
            val startIndex = faceOffsets[fi]
            if (startIndex + count > uvMap.faceUvIndices.size) continue

            val matId = obj.materialIdForFace(fi) ?: obj.materialId
            val mat = matId?.let { materialsById[it] } ?: MaterialSlot3D("default_bake", "Default")

            for (k in 1 until face.size - 1) {
                val i0 = face[0]; val i1 = face[k]; val i2 = face[k + 1]
                val p0 = lowMesh.vertices[i0]; val p1 = lowMesh.vertices[i1]; val p2 = lowMesh.vertices[i2]
                val n0 = vertNorms[i0]; val n1 = vertNorms[i1]; val n2 = vertNorms[i2]

                val uvIdx0 = uvMap.faceUvIndices[startIndex]
                val uvIdx1 = uvMap.faceUvIndices[startIndex + k]
                val uvIdx2 = uvMap.faceUvIndices[startIndex + k + 1]
                if (uvIdx0 < 0 || uvIdx1 < 0 || uvIdx2 < 0) continue
                val u0 = uvMap.uvCoords.getOrElse(uvIdx0 * 2) { 0f }; val v0 = uvMap.uvCoords.getOrElse(uvIdx0 * 2 + 1) { 0f }
                val u1 = uvMap.uvCoords.getOrElse(uvIdx1 * 2) { 0f }; val v1 = uvMap.uvCoords.getOrElse(uvIdx1 * 2 + 1) { 0f }
                val u2 = uvMap.uvCoords.getOrElse(uvIdx2 * 2) { 0f }; val v2 = uvMap.uvCoords.getOrElse(uvIdx2 * 2 + 1) { 0f }

                val x0 = u0 * w; val y0 = v0 * h
                val x1 = u1 * w; val y1 = v1 * h
                val x2 = u2 * w; val y2 = v2 * h

                val minX = floor(minOf(x0, x1, x2)).toInt().coerceIn(0, w - 1)
                val maxX = ceil(maxOf(x0, x1, x2)).toInt().coerceIn(0, w - 1)
                val minY = floor(minOf(y0, y1, y2)).toInt().coerceIn(0, h - 1)
                val maxY = ceil(maxOf(y0, y1, y2)).toInt().coerceIn(0, h - 1)
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (abs(area) < 1e-4f) continue
                val invArea = 1f / area

                // Tangent basis per triangle for Tangent-Space Normal baking
                val (tangent, bitangent) = computeTriangleTangentBasis(p0, p1, p2, u0, v0, u1, v1, u2, v2, lowMesh.faceNormal(fi))

                for (py in minY..maxY) {
                    val cy = py + 0.5f
                    for (px in minX..maxX) {
                        val cx = px + 0.5f
                        val w0 = ((x1 - cx) * (y2 - cy) - (y1 - cy) * (x2 - cx)) * invArea
                        val w1 = ((x2 - cx) * (y0 - cy) - (y2 - cy) * (x0 - cx)) * invArea
                        val w2 = 1f - w0 - w1
                        if (w0 < -0.01f || w1 < -0.01f || w2 < -0.01f) continue

                        val idx = py * w + px
                        filledMask[idx] = true
                        val bw0 = w0.coerceIn(0f, 1f); val bw1 = w1.coerceIn(0f, 1f); val bw2 = (1f - bw0 - bw1).coerceIn(0f, 1f)

                        val surfPos = p0 * bw0 + p1 * bw1 + p2 * bw2
                        val surfNorm = (n0 * bw0 + n1 * bw1 + n2 * bw2).normalized()
                        val u = (u0 * bw0 + u1 * bw1 + u2 * bw2).coerceIn(0f, 1f)
                        val v = (v0 * bw0 + v1 * bw1 + v2 * bw2).coerceIn(0f, 1f)

                        val shaderSample = sampleMaterialAtUv(mat, texturesById, u, v, preparedGraphs)

                        var highNorm = surfNorm
                        var rayHeight = 0.5f
                        if (highTriCache != null) {
                            val hpHit = raycastHighPolyCage(surfPos, surfNorm, settings.rayDistance, highTriCache)
                            if (hpHit != null) {
                                highNorm = hpHit.first
                                rayHeight = ((hpHit.second / settings.rayDistance.coerceAtLeast(1e-4f)) * 0.5f + 0.5f).coerceIn(0f, 1f)
                            }
                        }

                        for ((channel, buf) in buffers) {
                            buf[idx] = when (channel) {
                                BakeTargetChannel.BASE_COLOR -> packArgb(shaderSample.baseR, shaderSample.baseG, shaderSample.baseB, shaderSample.alpha)
                                BakeTargetChannel.ROUGHNESS -> packArgb(shaderSample.roughness, shaderSample.roughness, shaderSample.roughness, 1f)
                                BakeTargetChannel.METALLIC -> packArgb(shaderSample.metallic, shaderSample.metallic, shaderSample.metallic, 1f)
                                BakeTargetChannel.EMISSIVE -> packArgb(shaderSample.emissionR, shaderSample.emissionG, shaderSample.emissionB, 1f)
                                BakeTargetChannel.HEIGHT -> packArgb(rayHeight, rayHeight, rayHeight, 1f)
                                BakeTargetChannel.NORMAL -> {
                                    if (settings.normalSpace == NormalBakeSpace.OBJECT) {
                                        packArgb(highNorm.x * 0.5f + 0.5f, highNorm.y * 0.5f + 0.5f, highNorm.z * 0.5f + 0.5f, 1f)
                                    } else {
                                        val tx = highNorm.dot(tangent)
                                        val ty = highNorm.dot(bitangent)
                                        val tz = highNorm.dot(surfNorm).coerceAtLeast(0.05f)
                                        val len = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5f)
                                        packArgb((tx / len) * 0.5f + 0.5f, (ty / len) * 0.5f + 0.5f, (tz / len) * 0.5f + 0.5f, 1f)
                                    }
                                }
                                BakeTargetChannel.AMBIENT_OCCLUSION -> {
                                    val ao = computeHemisphereAo(surfPos, surfNorm, lowTriCache, samples, settings.rayDistance)
                                    packArgb(ao, ao, ao, 1f)
                                }
                                BakeTargetChannel.COMBINED -> {
                                    val ao = computeHemisphereAo(surfPos, surfNorm, lowTriCache, minOf(samples, 4), settings.rayDistance)
                                    val lightDir = Vec3(0.55f, 0.72f, 0.42f).normalized()
                                    val ndotl = maxOf(0f, highNorm.dot(lightDir))
                                    val direct = 0.25f * ao + ndotl * 0.85f * (0.4f + 0.6f * ao)
                                    val r = (shaderSample.baseR * direct + shaderSample.emissionR).coerceIn(0f, 1f)
                                    val g = (shaderSample.baseG * direct + shaderSample.emissionG).coerceIn(0f, 1f)
                                    val b = (shaderSample.baseB * direct + shaderSample.emissionB).coerceIn(0f, 1f)
                                    packArgb(r, g, b, 1f)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (shouldCancel()) {
            return BakeResult(emptyMap(), uvValidationWarnings = warnings, summary = "Bake cancelled.")
        }

        onProgress(0.88f, "Dilating UV margins (${marginPx}px)…")
        val outputTextures = LinkedHashMap<BakeTargetChannel, TextureAsset>()
        for ((ch, buf) in buffers) {
            dilateTextureBorders(buf, filledMask, w, h, marginPx)
            outputTextures[ch] = TextureAssetManager.createFromArgb(
                name = "${obj.name}_${ch.outputChannel.shortLabel}_Baked",
                width = w,
                height = h,
                argb = buf,
                channelHint = ch.outputChannel,
                purpose = TextureAssetPurpose.BAKED
            )
        }

        val ormTex = if (settings.packOrmTexture) {
            MaterialPresetsAndWorkflows.packOrmTexture(
                name = "${obj.name}_ORM_Baked",
                aoTex = outputTextures[BakeTargetChannel.AMBIENT_OCCLUSION],
                roughTex = outputTextures[BakeTargetChannel.ROUGHNESS],
                metalTex = outputTextures[BakeTargetChannel.METALLIC],
                targetWidth = w,
                targetHeight = h
            )
        } else null

        onProgress(1.0f, "Bake complete (${outputTextures.size} map(s))")
        return BakeResult(
            bakedTextures = outputTextures,
            packedOrmTexture = ormTex,
            uvValidationWarnings = warnings,
            summary = "Baked ${outputTextures.size} texture map(s) at ${w}x${h} (margin ${marginPx}px)"
        )
    }

    private fun sampleMaterialAtUv(
        mat: MaterialSlot3D,
        texturesById: Map<String, TextureAsset>,
        u: Float,
        v: Float,
        preparedGraphs: MutableMap<String, Pair<ShaderNodeEngine.PreparedShaderGraph, ShaderNodeEngine.EvalContext>>? = null
    ): ShaderNodeEngine.EvaluatedShaderSample {
        if (mat.useShaderGraph && mat.shaderGraph != null) {
            val pair = preparedGraphs?.getOrPut(mat.id) {
                val p = ShaderNodeEngine.prepareGraph(mat.shaderGraph, texturesById)
                p to p.createContext()
            }
            return if (pair != null) pair.first.evaluatePixel(u, v, pair.second)
            else ShaderNodeEngine.evaluatePixel(mat.shaderGraph, texturesById, u, v)
        }
        val albTex = mat.textureIdFor(TextureMapChannel.BASE_COLOR)?.let { texturesById[it] }
        val rghTex = mat.textureIdFor(TextureMapChannel.ROUGHNESS)?.let { texturesById[it] }
        val metTex = mat.textureIdFor(TextureMapChannel.METALLIC)?.let { texturesById[it] }
        val emiTex = mat.textureIdFor(TextureMapChannel.EMISSIVE)?.let { texturesById[it] }

        val bc = if (albTex != null) MaterialPresetsAndWorkflows.sampleBilinear(albTex, u, v) else mat.baseColorArgb.toInt()
        val rgh = if (rghTex != null) ((MaterialPresetsAndWorkflows.sampleBilinear(rghTex, u, v) ushr 16) and 0xFF) / 255f else mat.roughness
        val met = if (metTex != null) ((MaterialPresetsAndWorkflows.sampleBilinear(metTex, u, v) ushr 16) and 0xFF) / 255f else mat.metallic
        val emC = if (emiTex != null) MaterialPresetsAndWorkflows.sampleBilinear(emiTex, u, v) else mat.emissionArgb.toInt()

        return ShaderNodeEngine.EvaluatedShaderSample(
            baseR = ((bc ushr 16) and 0xFF) / 255f,
            baseG = ((bc ushr 8) and 0xFF) / 255f,
            baseB = (bc and 0xFF) / 255f,
            metallic = met,
            roughness = rgh,
            emissionR = (((emC ushr 16) and 0xFF) / 255f) * mat.emissionStrength,
            emissionG = (((emC ushr 8) and 0xFF) / 255f) * mat.emissionStrength,
            emissionB = ((emC and 0xFF) / 255f) * mat.emissionStrength,
            alpha = mat.alpha
        )
    }

    /**
     * Multi-pass dilation spreads valid UV island pixels into empty texels up to `marginPx` pixels,
     * eliminating black/transparent bilinear seams during mipmapping.
     */
    fun dilateTextureBorders(pixels: IntArray, validMask: BooleanArray, w: Int, h: Int, marginPx: Int) {
        if (marginPx <= 0) return
        var curMask = validMask.copyOf()
        val nextMask = BooleanArray(curMask.size)
        val nextPx = pixels.copyOf()

        for (step in 0 until marginPx) {
            var anyExpanded = false
            System.arraycopy(curMask, 0, nextMask, 0, curMask.size)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    if (curMask[idx]) continue
                    var r = 0; var g = 0; var b = 0; var a = 0; var cnt = 0
                    for (oy in -1..1) {
                        val ny = y + oy
                        if (ny !in 0 until h) continue
                        for (ox in -1..1) {
                            val nx = x + ox
                            if (nx !in 0 until w) continue
                            val nIdx = ny * w + nx
                            if (curMask[nIdx]) {
                                val c = pixels[nIdx]
                                a += (c ushr 24) and 0xFF
                                r += (c ushr 16) and 0xFF
                                g += (c ushr 8) and 0xFF
                                b += c and 0xFF
                                cnt++
                            }
                        }
                    }
                    if (cnt > 0) {
                        nextPx[idx] = ((a / cnt) shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (b / cnt)
                        nextMask[idx] = true
                        anyExpanded = true
                    }
                }
            }
            System.arraycopy(nextPx, 0, pixels, 0, pixels.size)
            System.arraycopy(nextMask, 0, curMask, 0, curMask.size)
            if (!anyExpanded) break
        }
    }

    private data class BakeTri(val a: Vec3, val b: Vec3, val c: Vec3, val n: Vec3)

    private fun buildTriangleCache(mesh: EditableMesh): List<BakeTri> {
        val list = ArrayList<BakeTri>(mesh.faces.size * 2)
        for (fi in mesh.faces.indices) {
            val f = mesh.faces[fi]
            if (f.size < 3) continue
            val fn = mesh.faceNormal(fi)
            val p0 = mesh.vertices[f[0]]
            for (k in 1 until f.size - 1) {
                list += BakeTri(p0, mesh.vertices[f[k]], mesh.vertices[f[k + 1]], fn)
            }
        }
        return list
    }

    private fun raycastHighPolyCage(
        origin: Vec3, normal: Vec3, cageDist: Float, tris: List<BakeTri>
    ): Pair<Vec3, Float>? {
        val cageOrigin = origin + normal * cageDist
        val dir = normal * -1f
        var bestT = Float.POSITIVE_INFINITY
        var bestNorm: Vec3? = null
        val maxT = cageDist * 2.2f
        for (tri in tris) {
            val t = rayTriDist(cageOrigin, dir, tri.a, tri.b, tri.c) ?: continue
            if (t in 1e-4f..maxT && t < bestT) {
                bestT = t
                bestNorm = tri.n
            }
        }
        return bestNorm?.let { it to (cageDist - bestT) }
    }

    private fun computeHemisphereAo(
        pos: Vec3, norm: Vec3, tris: List<BakeTri>, samples: Int, maxDist: Float
    ): Float {
        if (tris.isEmpty() || samples <= 0) return 1f
        val up = if (abs(norm.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        val t1 = norm.cross(up).normalized()
        val t2 = norm.cross(t1).normalized()
        val rayOrigin = pos + norm * 0.005f
        val distCap = maxDist.coerceIn(0.1f, 3.0f)

        var occluded = 0
        for (s in 0 until samples) {
            val phi = s * 2.399963f // Golden angle hemisphere distribution
            val cosTheta = ((s + 0.5f) / samples).coerceIn(0.05f, 0.98f)
            val sinTheta = sqrt(1f - cosTheta * cosTheta)
            val dir = (t1 * (cos(phi) * sinTheta) + t2 * (sin(phi) * sinTheta) + norm * cosTheta).normalized()
            var hit = false
            for (tri in tris) {
                val t = rayTriDist(rayOrigin, dir, tri.a, tri.b, tri.c)
                if (t != null && t > 1e-4f && t < distCap) {
                    hit = true
                    break
                }
            }
            if (hit) occluded++
        }
        return (1f - occluded.toFloat() / samples).coerceIn(0.08f, 1f)
    }

    private fun rayTriDist(orig: Vec3, dir: Vec3, v0: Vec3, v1: Vec3, v2: Vec3): Float? {
        val e1 = v1 - v0; val e2 = v2 - v0
        val pv = dir.cross(e2)
        val det = e1.dot(pv)
        if (abs(det) < 1e-6f) return null
        val inv = 1f / det
        val tv = orig - v0
        val u = tv.dot(pv) * inv
        if (u < 0f || u > 1f) return null
        val qv = tv.cross(e1)
        val v = dir.dot(qv) * inv
        if (v < 0f || u + v > 1f) return null
        val t = e2.dot(qv) * inv
        return if (t > 1e-4f) t else null
    }

    private fun computeTriangleTangentBasis(
        p0: Vec3, p1: Vec3, p2: Vec3,
        u0: Float, v0: Float, u1: Float, v1: Float, u2: Float, v2: Float,
        normal: Vec3
    ): Pair<Vec3, Vec3> {
        val e1 = p1 - p0; val e2 = p2 - p0
        val du1 = u1 - u0; val dv1 = v1 - v0
        val du2 = u2 - u0; val dv2 = v2 - v0
        val det = du1 * dv2 - du2 * dv1
        if (abs(det) < 1e-6f) {
            val up = if (abs(normal.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
            val t = normal.cross(up).normalized()
            return t to normal.cross(t).normalized()
        }
        val f = 1f / det
        val tan = Vec3(
            f * (dv2 * e1.x - dv1 * e2.x),
            f * (dv2 * e1.y - dv1 * e2.y),
            f * (dv2 * e1.z - dv1 * e2.z)
        ).normalized()
        val bitan = normal.cross(tan).normalized()
        return tan to bitan
    }

    private fun packArgb(r: Float, g: Float, b: Float, a: Float): Int {
        val ai = (a.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

/**
 * Dependency-free Pure-JVM & Android PNG Encoder for RGBA IntArrays.
 * Guarantees crisp PNG byte payloads in glTF/GLB/OBJ exports AND Robolectric/JVM unit tests.
 */
object PngEncoderPure {

    fun encodeArgbToPng(width: Int, height: Int, argb: IntArray): ByteArray {
        val rawRows = ByteArray(height * (1 + width * 4))
        var dst = 0
        for (y in 0 until height) {
            rawRows[dst++] = 0 // Filter type None
            val rowStart = y * width
            for (x in 0 until width) {
                val c = argb.getOrElse(rowStart + x) { 0xFFFFFFFF.toInt() }
                rawRows[dst++] = ((c ushr 16) and 0xFF).toByte() // R
                rawRows[dst++] = ((c ushr 8) and 0xFF).toByte()  // G
                rawRows[dst++] = (c and 0xFF).toByte()           // B
                rawRows[dst++] = ((c ushr 24) and 0xFF).toByte() // A
            }
        }

        val deflater = Deflater(Deflater.BEST_SPEED)
        deflater.setInput(rawRows)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) compressed.write(buf, 0, n) else break
        }
        deflater.end()

        val out = ByteArrayOutputStream()
        // PNG Signature
        out.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
        // IHDR
        val ihdr = ByteArrayOutputStream()
        writeIntBE(ihdr, width)
        writeIntBE(ihdr, height)
        ihdr.write(8) // bit depth
        ihdr.write(6) // RGBA
        ihdr.write(0); ihdr.write(0); ihdr.write(0)
        writeChunk(out, "IHDR", ihdr.toByteArray())
        // IDAT
        writeChunk(out, "IDAT", compressed.toByteArray())
        // IEND
        writeChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        writeIntBE(out, data.size)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        writeIntBE(out, crc.value.toInt())
    }

    private fun writeIntBE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}

/**
 * Pure-Kotlin 8-bit PNG Decoder supporting Grayscale (0), RGB (2), Palette (3),
 * Grayscale+Alpha (4), and RGBA (6) with PNG filter types 0..4.
 */
object PngDecoderPure {

    data class DecodedPng(val width: Int, val height: Int, val argbPixels: IntArray)

    fun decode(bytes: ByteArray): DecodedPng? {
        if (bytes.size < 33) return null
        val sig = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
        for (i in sig.indices) if (bytes[i] != sig[i]) return null

        var pos = 8
        var w = 0
        var h = 0
        var bitDepth = 8
        var colorType = 6
        var interlace = 0
        var palette: ByteArray? = null
        var trns: ByteArray? = null
        val idat = ByteArrayOutputStream()

        fun readInt(off: Int): Int =
            ((bytes[off].toInt() and 0xFF) shl 24) or
                ((bytes[off + 1].toInt() and 0xFF) shl 16) or
                ((bytes[off + 2].toInt() and 0xFF) shl 8) or
                (bytes[off + 3].toInt() and 0xFF)

        while (pos + 12 <= bytes.size) {
            val len = readInt(pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val dataPos = pos + 8
            if (len < 0 || dataPos + len + 4 > bytes.size) break
            when (type) {
                "IHDR" -> if (len >= 13) {
                    w = readInt(dataPos)
                    h = readInt(dataPos + 4)
                    bitDepth = bytes[dataPos + 8].toInt() and 0xFF
                    colorType = bytes[dataPos + 9].toInt() and 0xFF
                    interlace = bytes[dataPos + 12].toInt() and 0xFF
                }
                "PLTE" -> palette = bytes.copyOfRange(dataPos, dataPos + len)
                "tRNS" -> trns = bytes.copyOfRange(dataPos, dataPos + len)
                "IDAT" -> idat.write(bytes, dataPos, len)
                "IEND" -> break
            }
            pos = dataPos + len + 4
        }

        if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || bitDepth != 8 || interlace != 0) return null
        val bpp = when (colorType) {
            0 -> 1
            2 -> 3
            3 -> 1
            4 -> 2
            6 -> 4
            else -> return null
        }

        val compressed = idat.toByteArray()
        if (compressed.isEmpty()) return null
        val inflater = java.util.zip.Inflater()
        inflater.setInput(compressed)
        val stride = w * bpp
        val raw = ByteArray(h * (1 + stride))
        var totalRead = 0
        val tmp = ByteArray(8192)
        val baos = ByteArrayOutputStream(raw.size)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(tmp)
                if (n > 0) {
                    baos.write(tmp, 0, n)
                    totalRead += n
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
        } finally {
            inflater.end()
        }
        val inflated = baos.toByteArray()
        if (inflated.size < h * (1 + stride)) return null

        val prev = ByteArray(stride)
        val curr = ByteArray(stride)
        val out = IntArray(w * h)

        for (y in 0 until h) {
            val rowOff = y * (1 + stride)
            val filter = inflated[rowOff].toInt() and 0xFF
            for (x in 0 until stride) {
                val rawByte = inflated[rowOff + 1 + x].toInt() and 0xFF
                val left = if (x >= bpp) curr[x - bpp].toInt() and 0xFF else 0
                val up = prev[x].toInt() and 0xFF
                val upLeft = if (x >= bpp) prev[x - bpp].toInt() and 0xFF else 0
                val recon = when (filter) {
                    0 -> rawByte
                    1 -> (rawByte + left) and 0xFF
                    2 -> (rawByte + up) and 0xFF
                    3 -> (rawByte + ((left + up) ushr 1)) and 0xFF
                    4 -> (rawByte + paethPredictor(left, up, upLeft)) and 0xFF
                    else -> rawByte
                }
                curr[x] = recon.toByte()
            }
            for (x in 0 until w) {
                val p = x * bpp
                val argb = when (colorType) {
                    0 -> {
                        val g = curr[p].toInt() and 0xFF
                        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                    }
                    2 -> {
                        val r = curr[p].toInt() and 0xFF
                        val g = curr[p + 1].toInt() and 0xFF
                        val b = curr[p + 2].toInt() and 0xFF
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    3 -> {
                        val idx = (curr[p].toInt() and 0xFF)
                        val pal = palette
                        if (pal != null && idx * 3 + 2 < pal.size) {
                            val r = pal[idx * 3].toInt() and 0xFF
                            val g = pal[idx * 3 + 1].toInt() and 0xFF
                            val b = pal[idx * 3 + 2].toInt() and 0xFF
                            val a = trns?.getOrNull(idx)?.toInt()?.and(0xFF) ?: 255
                            (a shl 24) or (r shl 16) or (g shl 8) or b
                        } else 0xFFFFFFFF.toInt()
                    }
                    4 -> {
                        val g = curr[p].toInt() and 0xFF
                        val a = curr[p + 1].toInt() and 0xFF
                        (a shl 24) or (g shl 16) or (g shl 8) or g
                    }
                    else -> {
                        val r = curr[p].toInt() and 0xFF
                        val g = curr[p + 1].toInt() and 0xFF
                        val b = curr[p + 2].toInt() and 0xFF
                        val a = curr[p + 3].toInt() and 0xFF
                        (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                out[y * w + x] = argb
            }
            System.arraycopy(curr, 0, prev, 0, stride)
        }
        return DecodedPng(w, h, out)
    }

    private fun paethPredictor(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }
}
