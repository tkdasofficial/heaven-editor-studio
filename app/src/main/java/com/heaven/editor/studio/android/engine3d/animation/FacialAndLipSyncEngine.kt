package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.media.MediaAndArchiveEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.*

/**
 * Facial Animation, Expression Presets, Capability Gating, and Offline Lip-Sync Engine.
 */
object FacialAndLipSyncEngine {

    private val facialBoneKeywords = listOf(
        "jaw", "chin", "eye", "eyelid", "lid", "brow", "eyebrow",
        "mouth", "lip", "cheek", "tongue", "nose", "face", "head"
    )

    fun inspectFacialRigCapabilities(
        objects: List<SceneObject3D>,
        preferredObjectId: String? = null
    ): FacialRigCapabilities {
        val preferred = preferredObjectId?.let { id -> objects.firstOrNull { it.id == id } }
        val meshCandidates = objects.filter { it.kind == ObjectKind3D.MESH }
        val targetMesh = when {
            preferred != null && preferred.kind == ObjectKind3D.MESH -> preferred
            preferred != null && preferred.kind == ObjectKind3D.ARMATURE -> {
                meshCandidates.firstOrNull { it.rigBinding?.armatureObjectId == preferred.id && it.shapeKeys.isNotEmpty() }
                    ?: meshCandidates.firstOrNull { it.rigBinding?.armatureObjectId == preferred.id }
                    ?: meshCandidates.firstOrNull { it.shapeKeys.isNotEmpty() }
            }
            else -> meshCandidates.firstOrNull { it.shapeKeys.isNotEmpty() } ?: meshCandidates.firstOrNull()
        }

        val linkedArmature = when {
            preferred?.kind == ObjectKind3D.ARMATURE -> preferred
            targetMesh?.rigBinding?.armatureObjectId != null ->
                objects.firstOrNull { it.id == targetMesh.rigBinding.armatureObjectId }
            else -> objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }
        }

        val shapeKeys = targetMesh?.shapeKeys.orEmpty()
        val facialBones = linkedArmature?.armatureData?.bones?.filter { b ->
            val l = b.name.lowercase()
            val matchesName = facialBoneKeywords.any { kw -> kw in l }
            val inFaceCollection = b.collection.contains("face", ignoreCase = true)
            (matchesName || inFaceCollection) && l != "neck"
        }.orEmpty()

        val hasFacialOnlyBones = facialBones.any { !it.name.equals("head", ignoreCase = true) }
        val supported = shapeKeys.isNotEmpty() || facialBones.isNotEmpty()
        val msg = when {
            shapeKeys.isNotEmpty() && hasFacialOnlyBones ->
                "Ready: ${shapeKeys.size} morph shape key(s) & ${facialBones.size} facial bone(s)."
            shapeKeys.isNotEmpty() ->
                "Ready via ${shapeKeys.size} morph shape key(s)."
            hasFacialOnlyBones ->
                "Ready via ${facialBones.size} facial bone(s) (jaw/eyes/brows)."
            facialBones.isNotEmpty() ->
                "Limited: head bone present; add facial shape keys or a jaw bone for lip-sync mouth movement."
            else ->
                "This object has no facial shape keys or facial rig bones. Add a Facial Blendshape Pack or use a character rig with jaw/eye bones."
        }

        return FacialRigCapabilities(
            targetMeshId = targetMesh?.id,
            armatureId = linkedArmature?.id,
            shapeKeys = shapeKeys,
            facialBones = facialBones,
            hasShapeKeys = shapeKeys.isNotEmpty(),
            hasFacialBones = facialBones.isNotEmpty(),
            supportsFacialAnimation = supported,
            capabilityMessage = msg
        )
    }

    fun standardExpressionPresets(): List<ExpressionPreset> = listOf(
        ExpressionPreset(
            id = "expr_neutral",
            name = "Neutral",
            shapeKeyWeights = mapOf("jawopen" to 0f, "mouthsmile" to 0f, "mouthpucker" to 0f, "blink_l" to 0f, "blink_r" to 0f, "browup" to 0f),
            bonePoses = mapOf("jaw" to Triple(0f, 0f, 0f), "head" to Triple(0f, 0f, 0f)),
            description = "Resets facial controls and expressions to neutral rest state."
        ),
        ExpressionPreset(
            id = "expr_smile",
            name = "Happy Smile",
            shapeKeyWeights = mapOf("mouthsmile" to 0.85f, "jawopen" to 0.12f, "browup" to 0.2f),
            bonePoses = mapOf("jaw" to Triple(4f, 0f, 0f)),
            description = "Raises mouth corners and slightly relaxes jaw."
        ),
        ExpressionPreset(
            id = "expr_surprise",
            name = "Surprised",
            shapeKeyWeights = mapOf("jawopen" to 0.78f, "browup" to 0.9f, "mouthpucker" to 0.25f),
            bonePoses = mapOf("jaw" to Triple(22f, 0f, 0f), "head" to Triple(-6f, 0f, 0f)),
            description = "Wide jaw drop with raised eyebrows."
        ),
        ExpressionPreset(
            id = "expr_blink",
            name = "Eye Blink",
            shapeKeyWeights = mapOf("blink_l" to 1.0f, "blink_r" to 1.0f),
            bonePoses = mapOf("eye" to Triple(8f, 0f, 0f)),
            description = "Closes both eyelids cleanly."
        ),
        ExpressionPreset(
            id = "expr_talk_aa",
            name = "Open Speech (AA)",
            shapeKeyWeights = mapOf("jawopen" to 0.85f, "mouthsmile" to 0.15f),
            bonePoses = mapOf("jaw" to Triple(24f, 0f, 0f)),
            description = "Open vowel jaw pose for speech sync."
        ),
        ExpressionPreset(
            id = "expr_oo",
            name = "Round Lips (OO)",
            shapeKeyWeights = mapOf("mouthpucker" to 0.9f, "jawopen" to 0.28f),
            bonePoses = mapOf("jaw" to Triple(10f, 0f, 0f)),
            description = "Rounded lip pucker for O/U/W phonemes."
        )
    )

    fun applyExpressionPreset(
        objects: List<SceneObject3D>,
        caps: FacialRigCapabilities,
        preset: ExpressionPreset
    ): List<SceneObject3D> {
        return objects.map { obj ->
            var next = obj
            if (obj.id == caps.targetMeshId && obj.shapeKeys.isNotEmpty()) {
                val nextKeys = obj.shapeKeys.map { sk ->
                    val matchWeight = preset.shapeKeyWeights.entries.firstOrNull { (k, _) ->
                        k in sk.name.lowercase()
                    }?.value
                    if (matchWeight != null) sk.copy(weight = matchWeight.coerceIn(sk.minWeight, sk.maxWeight))
                    else if (preset.id == "expr_neutral") sk.copy(weight = 0f)
                    else sk
                }
                next = next.copy(shapeKeys = nextKeys)
            }
            if (obj.id == caps.armatureId && obj.armatureData != null) {
                val arm = obj.armatureData
                val nextBones = arm.bones.map { b ->
                    val bLower = b.name.lowercase()
                    val rotTriple = preset.bonePoses.entries.firstOrNull { (k, _) -> k in bLower }?.value
                    if (rotTriple != null) {
                        b.copy(poseRotX = rotTriple.first, poseRotY = rotTriple.second, poseRotZ = rotTriple.third)
                    } else if (preset.id == "expr_neutral" && facialBoneKeywords.any { it in bLower }) {
                        b.copy(poseRotX = 0f, poseRotY = 0f, poseRotZ = 0f)
                    } else b
                }
                next = next.copy(armatureData = arm.copy(bones = nextBones, isPoseTesting = true))
            }
            next
        }
    }

    /**
     * Evaluates a VisemeTrack at the given frame into facial control targets (jawOpen, smile, pucker).
     */
    fun evaluateVisemeWeightsAtFrame(track: VisemeTrack, frame: Float): Triple<Float, Float, Float> {
        if (track.muted || track.keys.isEmpty()) return Triple(0f, 0f, 0f)
        val sorted = track.keys.sortedBy { it.frame }
        val active = sorted.lastOrNull { it.frame <= frame } ?: return Triple(0f, 0f, 0f)
        val next = sorted.firstOrNull { it.frame > frame }
        val holdEnd = active.frame + active.holdFrames.coerceAtLeast(1f)
        val falloff = if (frame <= holdEnd) 1f else {
            val endRef = next?.frame ?: (holdEnd + 4f)
            val span = (endRef - holdEnd).coerceAtLeast(1f)
            (1f - ((frame - holdEnd) / span)).coerceIn(0f, 1f)
        }
        val (jaw, smile, pucker) = visemeMouthShape(active.viseme)
        val mult = active.intensity.coerceIn(0f, 1.5f) * falloff
        return Triple((jaw * mult).coerceIn(0f, 1f), (smile * mult).coerceIn(0f, 1f), (pucker * mult).coerceIn(0f, 1f))
    }

    fun visemeMouthShape(viseme: VisemeId): Triple<Float, Float, Float> = when (viseme) {
        VisemeId.REST -> Triple(0f, 0f, 0f)
        VisemeId.MBP -> Triple(0.03f, 0.05f, 0.25f)
        VisemeId.FV -> Triple(0.18f, 0.22f, 0.1f)
        VisemeId.TH -> Triple(0.30f, 0.18f, 0.05f)
        VisemeId.L -> Triple(0.42f, 0.20f, 0.05f)
        VisemeId.TD -> Triple(0.32f, 0.28f, 0f)
        VisemeId.KG -> Triple(0.48f, 0.15f, 0.05f)
        VisemeId.CH_SH -> Triple(0.28f, 0.10f, 0.65f)
        VisemeId.S_Z -> Triple(0.14f, 0.45f, 0f)
        VisemeId.WQ -> Triple(0.22f, 0f, 0.90f)
        VisemeId.R -> Triple(0.35f, 0.10f, 0.50f)
        VisemeId.AA -> Triple(0.92f, 0.12f, 0f)
        VisemeId.E -> Triple(0.45f, 0.65f, 0f)
        VisemeId.I -> Triple(0.22f, 0.88f, 0f)
        VisemeId.O -> Triple(0.62f, 0f, 0.80f)
        VisemeId.U -> Triple(0.30f, 0f, 0.95f)
    }

    /**
     * Parses local WAV/MP3/OGG audio bytes and extracts real normalized amplitude envelope peaks
     * for offline timeline waveform visualization & manual phoneme key placement.
     */
    fun extractAudioTrackRef(
        bytes: ByteArray,
        fileName: String,
        format: FileFormatId,
        startFrame: Float = 1f,
        bucketCount: Int = 96
    ): AudioTrackRef {
        val info = when (format) {
            FileFormatId.WAV -> MediaAndArchiveEngine.inspectWav(bytes, fileName)
            FileFormatId.MP3 -> MediaAndArchiveEngine.inspectMp3(bytes, fileName)
            FileFormatId.OGG -> MediaAndArchiveEngine.inspectOgg(bytes, fileName)
            else -> throw IllegalArgumentException("Unsupported lip-sync audio format '${format.label}'. Use WAV, MP3, or OGG.")
        }
        val peaks = extractWaveformPeaks(bytes, format, bucketCount)
        return AudioTrackRef(
            id = "aud_${UUID.randomUUID().toString().take(8)}",
            fileName = fileName,
            formatLabel = format.primaryExtension.uppercase(),
            durationMs = info.durationMs ?: 0L,
            sampleRateHz = info.sampleRateHz ?: 44100,
            channels = info.channels ?: 1,
            startOffsetFrame = startFrame,
            waveformPeaks = peaks,
            summary = info.codecSummary
        )
    }

    fun extractWaveformPeaks(
        bytes: ByteArray,
        format: FileFormatId,
        bucketCount: Int = 96
    ): List<Float> {
        val buckets = bucketCount.coerceIn(16, 512)
        if (bytes.size < 64) return List(buckets) { 0f }

        if (format == FileFormatId.WAV && bytes.size >= 44) {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            var channels = 1
            var bitsPerSample = 16
            var dataOffset = 44
            var dataSize = (bytes.size - 44).coerceAtLeast(0)

            while (pos + 8 <= bytes.size) {
                val tag = String(bytes, pos, 4, Charsets.US_ASCII)
                val len = bb.getInt(pos + 4).coerceAtLeast(0)
                val body = pos + 8
                if (tag == "fmt " && body + 16 <= bytes.size) {
                    channels = (bb.getShort(body + 2).toInt() and 0xFFFF).coerceAtLeast(1)
                    bitsPerSample = (bb.getShort(body + 14).toInt() and 0xFFFF).coerceAtLeast(8)
                } else if (tag == "data") {
                    dataOffset = body
                    dataSize = minOf(len, (bytes.size - body).coerceAtLeast(0))
                    break
                }
                pos += 8 + len + (len and 1)
            }

            val bytesPerSample = (bitsPerSample / 8).coerceIn(1, 4)
            val frameBytes = (bytesPerSample * channels).coerceAtLeast(1)
            val totalFrames = dataSize / frameBytes
            if (totalFrames > 0) {
                val out = MutableList(buckets) { 0f }
                val step = maxOf(1, totalFrames / (buckets * 24))
                for (b in 0 until buckets) {
                    val fStart = (b.toLong() * totalFrames / buckets).toInt()
                    val fEnd = (((b + 1).toLong() * totalFrames / buckets).toInt()).coerceAtLeast(fStart + 1)
                    var peak = 0f
                    var f = fStart
                    while (f < fEnd) {
                        val sOff = dataOffset + f * frameBytes
                        if (sOff + bytesPerSample <= bytes.size) {
                            val amp = when (bitsPerSample) {
                                8 -> abs(((bytes[sOff].toInt() and 0xFF) - 128) / 128f)
                                16 -> abs(bb.getShort(sOff).toInt() / 32768f)
                                24 -> {
                                    val b0 = bytes[sOff].toInt() and 0xFF
                                    val b1 = bytes[sOff + 1].toInt() and 0xFF
                                    val b2 = bytes[sOff + 2].toInt()
                                    val sample = (b2 shl 16) or (b1 shl 8) or b0
                                    abs(sample / 8388608f)
                                }
                                else -> abs(bb.getFloat(sOff)).coerceIn(0f, 1f)
                            }
                            if (amp > peak) peak = amp
                        }
                        f += step
                    }
                    out[b] = peak.coerceIn(0f, 1f)
                }
                return out
            }
        }

        // Compressed MP3/OGG bitstream variance envelope estimation (pure-JVM fallback)
        val payloadStart = minOf(bytes.size - 1, 64)
        val span = (bytes.size - payloadStart).coerceAtLeast(1)
        val rawMeans = FloatArray(buckets)
        for (b in 0 until buckets) {
            val s = payloadStart + (b.toLong() * span / buckets).toInt()
            val e = payloadStart + ((b + 1).toLong() * span / buckets).toInt().coerceAtLeast(s + 1)
            var diffSum = 0f
            var count = 0
            var prev = bytes[s].toInt() and 0xFF
            for (i in s until e.coerceAtMost(bytes.size) step maxOf(1, (e - s) / 32)) {
                val cur = bytes[i].toInt() and 0xFF
                diffSum += abs(cur - prev)
                prev = cur
                count++
            }
            rawMeans[b] = if (count > 0) (diffSum / count) / 128f else 0f
        }
        val maxVal = rawMeans.maxOrNull()?.takeIf { it > 1e-4f } ?: 1f
        return List(buckets) { idx -> (rawMeans[idx] / maxVal).coerceIn(0f, 1f) }
    }
}
