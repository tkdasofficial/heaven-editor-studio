package com.heaven.editor.studio.android.data.local

import com.heaven.editor.studio.android.domain.model.*
import org.json.JSONArray
import org.json.JSONObject

object VideoWorkspaceJsonCodec {

    private fun Double.finite(fallback: Double = 0.0): Double = if (isFinite()) this else fallback
    private fun Float.finiteD(fallback: Double = 0.0): Double = if (isFinite()) toDouble() else fallback
    private fun JSONObject.optFiniteFloat(key: String, default: Float): Float {
        val v = optDouble(key, default.toDouble())
        return if (v.isFinite()) v.toFloat() else default
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T {
        if (name.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    fun encode(doc: VideoWorkspaceDocument): JSONObject = JSONObject().apply {
        put("currentFrame", doc.currentFrame)
        put("totalFrames", doc.totalFrames)
        put("playbackSpeed", doc.playbackSpeed.finiteD(1.0))
        put("previewBackgroundArgb", doc.previewBackgroundArgb)
        put("tracks", JSONArray().apply {
            doc.tracks.forEach { tr -> put(encodeTrack(tr)) }
        })
    }

    fun decode(obj: JSONObject?): VideoWorkspaceDocument {
        if (obj == null) return VideoWorkspaceDocument()
        val trArr = obj.optJSONArray("tracks")
        val tracks = if (trArr != null) {
            List(trArr.length()) { idx -> decodeTrack(trArr.getJSONObject(idx), idx) }
        } else {
            VideoWorkspaceDocument.defaultVideoTracks()
        }
        return VideoWorkspaceDocument(
            currentFrame = obj.optInt("currentFrame", 0).coerceAtLeast(0),
            totalFrames = obj.optInt("totalFrames", 300).coerceAtLeast(30),
            playbackSpeed = obj.optFiniteFloat("playbackSpeed", 1.0f).coerceIn(0.1f, 8.0f),
            tracks = tracks,
            previewBackgroundArgb = obj.optLong("previewBackgroundArgb", 0xFF0E0E10)
        )
    }

    private fun encodeTrack(tr: VideoTrack): JSONObject = JSONObject().apply {
        put("id", tr.id)
        put("name", tr.name)
        put("type", tr.type.name)
        put("muted", tr.muted)
        put("hidden", tr.hidden)
        put("locked", tr.locked)
        put("clips", JSONArray().apply {
            tr.clips.forEach { clip -> put(encodeClip(clip)) }
        })
    }

    private fun decodeTrack(obj: JSONObject, idx: Int): VideoTrack {
        val type = enumOrDefault(obj.optString("type"), VideoTrackType.VIDEO)
        val cArr = obj.optJSONArray("clips") ?: JSONArray()
        return VideoTrack(
            id = obj.optString("id", "track_$idx"),
            name = obj.optString("name", type.label),
            type = type,
            muted = obj.optBoolean("muted", false),
            hidden = obj.optBoolean("hidden", false),
            locked = obj.optBoolean("locked", false),
            clips = List(cArr.length()) { cIdx -> decodeClip(cArr.getJSONObject(cIdx), cIdx, type) }
        )
    }

    private fun encodeClip(c: VideoClip): JSONObject = JSONObject().apply {
        put("id", c.id)
        put("trackId", c.trackId)
        put("type", c.type.name)
        put("name", c.name)
        put("startFrame", c.startFrame)
        put("durationFrames", c.durationFrames)
        put("trimInFrames", c.trimInFrames)
        put("trimOutFrames", c.trimOutFrames)
        put("posX", c.posX.finiteD())
        put("posY", c.posY.finiteD())
        put("scaleX", c.scaleX.finiteD(1.0))
        put("scaleY", c.scaleY.finiteD(1.0))
        put("rotationDeg", c.rotationDeg.finiteD())
        put("flipH", c.flipH)
        put("flipV", c.flipV)
        put("opacity", c.opacity.finiteD(1.0))
        put("layerOrder", c.layerOrder)
        put("cropLeft", c.cropLeft.finiteD())
        put("cropTop", c.cropTop.finiteD())
        put("cropRight", c.cropRight.finiteD())
        put("cropBottom", c.cropBottom.finiteD())
        put("blendMode", c.blendMode.name)
        put("speed", c.speed.finiteD(1.0))
        put("reverse", c.reverse)
        put("isFreezeFrame", c.isFreezeFrame)
        put("freezeSourceFrame", c.freezeSourceFrame ?: JSONObject.NULL)
        put("speedRampEnabled", c.speedRampEnabled)
        put("speedRampPoints", JSONArray().apply {
            c.speedRampPoints.forEach { p ->
                put(JSONObject().put("t", p.normalizedTime.finiteD()).put("s", p.speedMultiplier.finiteD(1.0)))
            }
        })
        put("linked3DObjectId", c.linked3DObjectId ?: JSONObject.NULL)
        put("sourceUri", c.sourceUri)
        put("accentGrayTone", c.accentGrayTone.finiteD(0.24))
        put("colorGrade", encodeColorGrade(c.colorGrade))
        put("effects", JSONArray().apply {
            c.effects.forEach { eff ->
                put(JSONObject().apply {
                    put("id", eff.id)
                    put("kind", eff.kind.name)
                    put("name", eff.name)
                    put("intensity", eff.intensity.finiteD(0.5))
                    put("enabled", eff.enabled)
                    put("filterPreset", eff.filterPreset.name)
                })
            }
        })
        put("mask", JSONObject().apply {
            put("shape", c.mask.shape.name)
            put("posX", c.mask.posX.finiteD())
            put("posY", c.mask.posY.finiteD())
            put("widthNorm", c.mask.widthNorm.finiteD(0.65))
            put("heightNorm", c.mask.heightNorm.finiteD(0.65))
            put("feather", c.mask.feather.finiteD(0.10))
            put("invert", c.mask.invert)
            put("freeformPoints", JSONArray().apply {
                c.mask.freeformPoints.forEach { pt ->
                    put(JSONObject().put("x", pt.x.finiteD()).put("y", pt.y.finiteD()))
                }
            })
            put("chromaKeyEnabled", c.mask.chromaKeyEnabled)
            put("chromaKeyColorArgb", c.mask.chromaKeyColorArgb)
            put("chromaKeyTolerance", c.mask.chromaKeyTolerance.finiteD(0.28))
            put("backgroundRemovalEnabled", c.mask.backgroundRemovalEnabled)
        })
        put("audio", JSONObject().apply {
            put("volume", c.audio.volume.finiteD(1.0))
            put("fadeInFrames", c.audio.fadeInFrames)
            put("fadeOutFrames", c.audio.fadeOutFrames)
            put("pan", c.audio.pan.finiteD())
            put("mute", c.audio.mute)
            put("eqLowDb", c.audio.eqLowDb.finiteD())
            put("eqMidDb", c.audio.eqMidDb.finiteD())
            put("eqHighDb", c.audio.eqHighDb.finiteD())
            put("compressorAmount", c.audio.compressorAmount.finiteD())
            put("noiseReductionEnabled", c.audio.noiseReductionEnabled)
        })
        put("text", JSONObject().apply {
            put("text", c.text.text)
            put("fontFamily", c.text.fontFamily)
            put("fontSizeSp", c.text.fontSizeSp.finiteD(34.0))
            put("colorArgb", c.text.colorArgb)
            put("alignMode", c.text.alignMode)
            put("outlineWidth", c.text.outlineWidth.finiteD(1.5))
            put("outlineColorArgb", c.text.outlineColorArgb)
            put("shadowRadius", c.text.shadowRadius.finiteD(4.0))
            put("shadowColorArgb", c.text.shadowColorArgb)
            put("bold", c.text.bold)
        })
        put("transitionIn", JSONObject().put("type", c.transitionIn.type.name).put("durationFrames", c.transitionIn.durationFrames))
        put("transitionOut", JSONObject().put("type", c.transitionOut.type.name).put("durationFrames", c.transitionOut.durationFrames))
        put("stabilization", JSONObject().apply {
            put("enabled", c.stabilization.enabled)
            put("strength", c.stabilization.strength.finiteD(0.5))
            put("smoothness", c.stabilization.smoothness.finiteD(0.5))
        })
        put("frameInterpolation", JSONObject().apply {
            put("enabled", c.frameInterpolation.enabled)
            put("targetMultiplier", c.frameInterpolation.targetMultiplier)
            put("methodName", c.frameInterpolation.methodName)
        })
    }

    private fun decodeClip(o: JSONObject, idx: Int, defaultType: VideoTrackType): VideoClip {
        val srArr = o.optJSONArray("speedRampPoints")
        val rampPts = if (srArr != null && srArr.length() >= 2) {
            List(srArr.length()) { i ->
                val p = srArr.getJSONObject(i)
                VideoSpeedRampPoint(
                    normalizedTime = p.optFiniteFloat("t", 0f),
                    speedMultiplier = p.optFiniteFloat("s", 1f)
                )
            }
        } else {
            listOf(VideoSpeedRampPoint(0f, 1f), VideoSpeedRampPoint(0.5f, 1.5f), VideoSpeedRampPoint(1f, 1f))
        }
        val eArr = o.optJSONArray("effects")
        val effects = if (eArr != null) {
            List(eArr.length()) { i ->
                val e = eArr.getJSONObject(i)
                val kind = enumOrDefault(e.optString("kind"), VideoEffectKind.FILTER)
                VideoEffectNode(
                    id = e.optString("id", "eff_$i"),
                    kind = kind,
                    name = e.optString("name", kind.label),
                    intensity = e.optFiniteFloat("intensity", 0.5f),
                    enabled = e.optBoolean("enabled", true),
                    filterPreset = enumOrDefault(e.optString("filterPreset"), VideoFilterPreset.NONE)
                )
            }
        } else emptyList()

        val mObj = o.optJSONObject("mask")
        val freeArr = mObj?.optJSONArray("freeformPoints")
        val freePts = if (freeArr != null && freeArr.length() >= 3) {
            List(freeArr.length()) { i ->
                val p = freeArr.getJSONObject(i)
                VideoPoint2F(p.optFiniteFloat("x", 0f), p.optFiniteFloat("y", 0f))
            }
        } else VideoMaskSpec().freeformPoints

        val mask = if (mObj != null) VideoMaskSpec(
            shape = enumOrDefault(mObj.optString("shape"), VideoMaskShape.NONE),
            posX = mObj.optFiniteFloat("posX", 0f),
            posY = mObj.optFiniteFloat("posY", 0f),
            widthNorm = mObj.optFiniteFloat("widthNorm", 0.65f),
            heightNorm = mObj.optFiniteFloat("heightNorm", 0.65f),
            feather = mObj.optFiniteFloat("feather", 0.1f),
            invert = mObj.optBoolean("invert", false),
            freeformPoints = freePts,
            chromaKeyEnabled = mObj.optBoolean("chromaKeyEnabled", false),
            chromaKeyColorArgb = mObj.optLong("chromaKeyColorArgb", 0xFF2E7D32),
            chromaKeyTolerance = mObj.optFiniteFloat("chromaKeyTolerance", 0.28f),
            backgroundRemovalEnabled = mObj.optBoolean("backgroundRemovalEnabled", false)
        ) else VideoMaskSpec()

        val aObj = o.optJSONObject("audio")
        val audio = if (aObj != null) VideoAudioSpec(
            volume = aObj.optFiniteFloat("volume", 1f),
            fadeInFrames = aObj.optInt("fadeInFrames", 0),
            fadeOutFrames = aObj.optInt("fadeOutFrames", 0),
            pan = aObj.optFiniteFloat("pan", 0f),
            mute = aObj.optBoolean("mute", false),
            eqLowDb = aObj.optFiniteFloat("eqLowDb", 0f),
            eqMidDb = aObj.optFiniteFloat("eqMidDb", 0f),
            eqHighDb = aObj.optFiniteFloat("eqHighDb", 0f),
            compressorAmount = aObj.optFiniteFloat("compressorAmount", 0f),
            noiseReductionEnabled = aObj.optBoolean("noiseReductionEnabled", false)
        ) else VideoAudioSpec()

        val tObj = o.optJSONObject("text")
        val text = if (tObj != null) VideoTextSpec(
            text = tObj.optString("text", "Title"),
            fontFamily = tObj.optString("fontFamily", "SansSerif"),
            fontSizeSp = tObj.optFiniteFloat("fontSizeSp", 34f),
            colorArgb = tObj.optLong("colorArgb", 0xFFFFFFFF),
            alignMode = tObj.optInt("alignMode", 0),
            outlineWidth = tObj.optFiniteFloat("outlineWidth", 1.5f),
            outlineColorArgb = tObj.optLong("outlineColorArgb", 0xFF000000),
            shadowRadius = tObj.optFiniteFloat("shadowRadius", 4f),
            shadowColorArgb = tObj.optLong("shadowColorArgb", 0xAA000000),
            bold = tObj.optBoolean("bold", true)
        ) else VideoTextSpec()

        val tin = o.optJSONObject("transitionIn")
        val tout = o.optJSONObject("transitionOut")
        val stab = o.optJSONObject("stabilization")
        val interp = o.optJSONObject("frameInterpolation")

        val linkedRaw = o.optString("linked3DObjectId", "")
        return VideoClip(
            id = o.optString("id", "clip_$idx"),
            trackId = o.optString("trackId", "track_v1"),
            type = enumOrDefault(o.optString("type"), defaultType),
            name = o.optString("name", "Clip ${idx + 1}"),
            startFrame = o.optInt("startFrame", 0).coerceAtLeast(0),
            durationFrames = o.optInt("durationFrames", 90).coerceAtLeast(1),
            trimInFrames = o.optInt("trimInFrames", 0),
            trimOutFrames = o.optInt("trimOutFrames", 0),
            posX = o.optFiniteFloat("posX", 0f),
            posY = o.optFiniteFloat("posY", 0f),
            scaleX = o.optFiniteFloat("scaleX", 1f),
            scaleY = o.optFiniteFloat("scaleY", 1f),
            rotationDeg = o.optFiniteFloat("rotationDeg", 0f),
            flipH = o.optBoolean("flipH", false),
            flipV = o.optBoolean("flipV", false),
            opacity = o.optFiniteFloat("opacity", 1f),
            layerOrder = o.optInt("layerOrder", 0),
            cropLeft = o.optFiniteFloat("cropLeft", 0f),
            cropTop = o.optFiniteFloat("cropTop", 0f),
            cropRight = o.optFiniteFloat("cropRight", 0f),
            cropBottom = o.optFiniteFloat("cropBottom", 0f),
            blendMode = enumOrDefault(o.optString("blendMode"), VideoBlendMode.NORMAL),
            speed = o.optFiniteFloat("speed", 1f),
            reverse = o.optBoolean("reverse", false),
            isFreezeFrame = o.optBoolean("isFreezeFrame", false),
            freezeSourceFrame = if (o.isNull("freezeSourceFrame") || !o.has("freezeSourceFrame")) null else o.optInt("freezeSourceFrame"),
            speedRampEnabled = o.optBoolean("speedRampEnabled", false),
            speedRampPoints = rampPts,
            linked3DObjectId = if (linkedRaw.isNotBlank() && linkedRaw != "null") linkedRaw else null,
            sourceUri = o.optString("sourceUri", ""),
            accentGrayTone = o.optFiniteFloat("accentGrayTone", 0.24f),
            colorGrade = decodeColorGrade(o.optJSONObject("colorGrade")),
            effects = effects,
            mask = mask,
            audio = audio,
            text = text,
            transitionIn = if (tin != null) VideoTransitionSpec(
                type = enumOrDefault(tin.optString("type"), VideoTransitionType.NONE),
                durationFrames = tin.optInt("durationFrames", 15).coerceAtLeast(1)
            ) else VideoTransitionSpec(),
            transitionOut = if (tout != null) VideoTransitionSpec(
                type = enumOrDefault(tout.optString("type"), VideoTransitionType.NONE),
                durationFrames = tout.optInt("durationFrames", 15).coerceAtLeast(1)
            ) else VideoTransitionSpec(),
            stabilization = if (stab != null) VideoStabilizationSpec(
                enabled = stab.optBoolean("enabled", false),
                strength = stab.optFiniteFloat("strength", 0.5f),
                smoothness = stab.optFiniteFloat("smoothness", 0.5f)
            ) else VideoStabilizationSpec(),
            frameInterpolation = if (interp != null) VideoFrameInterpolationSpec(
                enabled = interp.optBoolean("enabled", false),
                targetMultiplier = interp.optInt("targetMultiplier", 2),
                methodName = interp.optString("methodName", "Optical Flow (Foundation)")
            ) else VideoFrameInterpolationSpec()
        )
    }

    private fun encodeColorGrade(cg: VideoColorGradeSpec): JSONObject = JSONObject().apply {
        put("brightness", cg.brightness.finiteD())
        put("contrast", cg.contrast.finiteD(1.0))
        put("saturation", cg.saturation.finiteD(1.0))
        put("exposure", cg.exposure.finiteD())
        put("temperature", cg.temperature.finiteD())
        put("tint", cg.tint.finiteD())
        put("hueShiftDeg", cg.hueShiftDeg.finiteD())
        put("hslSatBoost", cg.hslSatBoost.finiteD())
        put("hslLightShift", cg.hslLightShift.finiteD())
        put("liftR", cg.liftR.finiteD())
        put("liftG", cg.liftG.finiteD())
        put("liftB", cg.liftB.finiteD())
        put("gammaR", cg.gammaR.finiteD())
        put("gammaG", cg.gammaG.finiteD())
        put("gammaB", cg.gammaB.finiteD())
        put("gainR", cg.gainR.finiteD())
        put("gainG", cg.gainG.finiteD())
        put("gainB", cg.gainB.finiteD())
        put("curveShadows", cg.curveShadows.finiteD())
        put("curveMidtones", cg.curveMidtones.finiteD())
        put("curveHighlights", cg.curveHighlights.finiteD())
        put("lutName", cg.lutName)
        put("lutIntensity", cg.lutIntensity.finiteD(1.0))
    }

    private fun decodeColorGrade(o: JSONObject?): VideoColorGradeSpec {
        if (o == null) return VideoColorGradeSpec()
        return VideoColorGradeSpec(
            brightness = o.optFiniteFloat("brightness", 0f),
            contrast = o.optFiniteFloat("contrast", 1f),
            saturation = o.optFiniteFloat("saturation", 1f),
            exposure = o.optFiniteFloat("exposure", 0f),
            temperature = o.optFiniteFloat("temperature", 0f),
            tint = o.optFiniteFloat("tint", 0f),
            hueShiftDeg = o.optFiniteFloat("hueShiftDeg", 0f),
            hslSatBoost = o.optFiniteFloat("hslSatBoost", 0f),
            hslLightShift = o.optFiniteFloat("hslLightShift", 0f),
            liftR = o.optFiniteFloat("liftR", 0f),
            liftG = o.optFiniteFloat("liftG", 0f),
            liftB = o.optFiniteFloat("liftB", 0f),
            gammaR = o.optFiniteFloat("gammaR", 0f),
            gammaG = o.optFiniteFloat("gammaG", 0f),
            gammaB = o.optFiniteFloat("gammaB", 0f),
            gainR = o.optFiniteFloat("gainR", 0f),
            gainG = o.optFiniteFloat("gainG", 0f),
            gainB = o.optFiniteFloat("gainB", 0f),
            curveShadows = o.optFiniteFloat("curveShadows", 0f),
            curveMidtones = o.optFiniteFloat("curveMidtones", 0f),
            curveHighlights = o.optFiniteFloat("curveHighlights", 0f),
            lutName = o.optString("lutName", ""),
            lutIntensity = o.optFiniteFloat("lutIntensity", 1f)
        )
    }
}
