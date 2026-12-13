package com.heaven.editor.studio.android.data.local

import android.util.Base64
import com.heaven.editor.studio.android.domain.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

object AnimationJsonCodec {

    private fun Float.finiteD(fallback: Double = 0.0): Double = if (isFinite()) toDouble() else fallback
    private fun JSONObject.optFiniteFloat(key: String, default: Float): Float {
        val v = optDouble(key, default.toDouble())
        return if (v.isFinite()) v.toFloat() else default
    }

    fun encodeShapeKeys(keys: List<ShapeKeySpec>): JSONArray = JSONArray().apply {
        keys.forEach { sk ->
            put(JSONObject().apply {
                put("id", sk.id)
                put("name", sk.name)
                put("weight", sk.weight.finiteD())
                put("minWeight", sk.minWeight.finiteD())
                put("maxWeight", sk.maxWeight.finiteD(1.0))
                put("muted", sk.muted)
                put("category", sk.category)
                if (sk.vertexIndices.isNotEmpty()) put("idxB64", intsToB64(sk.vertexIndices))
                if (sk.positionDeltas.isNotEmpty()) put("posB64", floatsToB64(sk.positionDeltas))
                if (sk.normalDeltas.isNotEmpty()) put("nrmB64", floatsToB64(sk.normalDeltas))
            })
        }
    }

    fun decodeShapeKeys(arr: JSONArray?): List<ShapeKeySpec> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            ShapeKeySpec(
                id = o.optString("id", "sk_$i"),
                name = o.optString("name", "Key_${i + 1}"),
                weight = o.optFiniteFloat("weight", 0.0f),
                minWeight = o.optFiniteFloat("minWeight", 0.0f),
                maxWeight = o.optFiniteFloat("maxWeight", 1.0f),
                muted = o.optBoolean("muted", false),
                vertexIndices = o.optString("idxB64", "").takeIf { it.isNotEmpty() }?.let { b64ToInts(it) } ?: IntArray(0),
                positionDeltas = o.optString("posB64", "").takeIf { it.isNotEmpty() }?.let { b64ToFloats(it) } ?: FloatArray(0),
                normalDeltas = o.optString("nrmB64", "").takeIf { it.isNotEmpty() }?.let { b64ToFloats(it) } ?: FloatArray(0),
                category = o.optString("category", "Face")
            )
        }
    }

    fun encodeClipData(clip: AnimationClipData): JSONObject = JSONObject().apply {
        put("id", clip.id)
        put("name", clip.name)
        put("startFrame", clip.startFrame)
        put("endFrame", clip.endFrame)
        put("fps", clip.fps)
        put("loopEnabled", clip.loopEnabled)
        put("tracks", encodeTracks(clip.tracks))
        put("layers", JSONArray().apply { clip.layers.forEach { put(encodeLayer(it)) } })
        put("markers", JSONArray().apply {
            clip.markers.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id); put("frame", m.frame.finiteD(1.0)); put("name", m.name); put("colorArgb", m.colorArgb)
                })
            }
        })
        put("events", JSONArray().apply {
            clip.events.forEach { e ->
                put(JSONObject().apply {
                    put("id", e.id); put("frame", e.frame.finiteD(1.0)); put("name", e.name)
                    put("category", e.category); put("payload", e.payload)
                })
            }
        })
        put("visemeTracks", JSONArray().apply {
            clip.visemeTracks.forEach { vt ->
                put(JSONObject().apply {
                    put("id", vt.id); put("targetObjectId", vt.targetObjectId); put("muted", vt.muted)
                    put("keys", JSONArray().apply {
                        vt.keys.forEach { k ->
                            put(JSONObject().apply {
                                put("id", k.id); put("frame", k.frame.finiteD(1.0))
                                put("viseme", k.viseme.name); put("intensity", k.intensity.finiteD(1.0))
                                put("holdFrames", k.holdFrames.finiteD(1.0))
                            })
                        }
                    })
                })
            }
        })
        clip.audioTrack?.let { a ->
            put("audioTrack", JSONObject().apply {
                put("id", a.id); put("fileName", a.fileName); put("formatLabel", a.formatLabel)
                put("durationMs", a.durationMs); put("sampleRateHz", a.sampleRateHz); put("channels", a.channels)
                put("startOffsetFrame", a.startOffsetFrame.finiteD(1.0)); put("summary", a.summary)
                put("waveformPeaks", JSONArray().apply { a.waveformPeaks.forEach { put(it.finiteD()) } })
            })
        }
        put("rootMotionSettings", JSONObject().apply {
            val rm = clip.rootMotionSettings
            put("enabled", rm.enabled)
            put("rootBoneId", rm.rootBoneId ?: JSONObject.NULL)
            put("extractHorizontalTranslation", rm.extractHorizontalTranslation)
            put("extractVerticalTranslation", rm.extractVerticalTranslation)
            put("extractYawRotation", rm.extractYawRotation)
            put("strideScale", rm.strideScale.finiteD(1.0))
            put("applyOffsetToArmatureObject", rm.applyOffsetToArmatureObject)
        })
    }

    fun decodeClipData(o: JSONObject, idx: Int): AnimationClipData {
        val layersArr = o.optJSONArray("layers")
        val layers = if (layersArr != null && layersArr.length() > 0) {
            (0 until layersArr.length()).mapNotNull { i ->
                layersArr.optJSONObject(i)?.let { l -> runCatching { decodeLayer(l) }.getOrNull() }
            }.ifEmpty { listOf(AnimationLayer("layer_base", "Base Layer")) }
        } else listOf(AnimationLayer("layer_base", "Base Layer"))

        val markersArr = o.optJSONArray("markers") ?: JSONArray()
        val markers = (0 until markersArr.length()).mapNotNull { i ->
            val m = markersArr.optJSONObject(i) ?: return@mapNotNull null
            AnimationMarker(m.optString("id", "m_$i"), m.optFiniteFloat("frame", 1.0f), m.optString("name", "M$i"), m.optLong("colorArgb", 0xFFF59E0BL))
        }

        val eventsArr = o.optJSONArray("events") ?: JSONArray()
        val events = (0 until eventsArr.length()).mapNotNull { i ->
            val e = eventsArr.optJSONObject(i) ?: return@mapNotNull null
            AnimationEvent(e.optString("id", "ev_$i"), e.optFiniteFloat("frame", 1.0f), e.optString("name", "Event"), e.optString("category", "Gameplay"), e.optString("payload", ""))
        }

        val vtArr = o.optJSONArray("visemeTracks") ?: JSONArray()
        val visemeTracks = (0 until vtArr.length()).mapNotNull { i ->
            val vt = vtArr.optJSONObject(i) ?: return@mapNotNull null
            val ks = vt.optJSONArray("keys") ?: JSONArray()
            VisemeTrack(
                id = vt.optString("id", "vt_$i"),
                targetObjectId = vt.optString("targetObjectId", ""),
                muted = vt.optBoolean("muted", false),
                keys = (0 until ks.length()).mapNotNull { ki ->
                    val ko = ks.optJSONObject(ki) ?: return@mapNotNull null
                    VisemeKeyframe(
                        id = ko.optString("id", "vk_$ki"),
                        frame = ko.optFiniteFloat("frame", 1.0f),
                        viseme = enumOrDefault(ko.optString("viseme"), VisemeId.REST),
                        intensity = ko.optFiniteFloat("intensity", 1.0f),
                        holdFrames = ko.optFiniteFloat("holdFrames", 1.0f)
                    )
                }
            )
        }

        val audioObj = o.optJSONObject("audioTrack")
        val audio = audioObj?.let { a ->
            val pk = a.optJSONArray("waveformPeaks")
            AudioTrackRef(
                id = a.optString("id", "audio_1"),
                fileName = a.optString("fileName", "audio.wav"),
                formatLabel = a.optString("formatLabel", "WAV"),
                durationMs = a.optLong("durationMs", 0L),
                sampleRateHz = a.optInt("sampleRateHz", 44100),
                channels = a.optInt("channels", 1),
                startOffsetFrame = a.optFiniteFloat("startOffsetFrame", 1.0f),
                waveformPeaks = if (pk != null) List(pk.length()) { pi -> pk.optDouble(pi, 0.0).let { if (it.isFinite()) it.toFloat() else 0f } } else emptyList(),
                summary = a.optString("summary", "")
            )
        }

        val rmObj = o.optJSONObject("rootMotionSettings")
        val rm = if (rmObj != null) {
            RootMotionSettings(
                enabled = rmObj.optBoolean("enabled", false),
                rootBoneId = rmObj.optString("rootBoneId", "").takeIf { it.isNotEmpty() && it != "null" },
                extractHorizontalTranslation = rmObj.optBoolean("extractHorizontalTranslation", true),
                extractVerticalTranslation = rmObj.optBoolean("extractVerticalTranslation", false),
                extractYawRotation = rmObj.optBoolean("extractYawRotation", true),
                strideScale = rmObj.optFiniteFloat("strideScale", 1.0f),
                applyOffsetToArmatureObject = rmObj.optBoolean("applyOffsetToArmatureObject", true)
            )
        } else RootMotionSettings()

        return AnimationClipData(
            id = o.optString("id", "clip_$idx"),
            name = o.optString("name", "Action_${idx + 1}"),
            startFrame = o.optInt("startFrame", 1),
            endFrame = o.optInt("endFrame", 120),
            fps = o.optInt("fps", 24),
            loopEnabled = o.optBoolean("loopEnabled", true),
            tracks = decodeTracks(o.optJSONArray("tracks")),
            layers = layers,
            markers = markers,
            events = events,
            visemeTracks = visemeTracks,
            audioTrack = audio,
            rootMotionSettings = rm
        )
    }

    private fun encodeLayer(l: AnimationLayer): JSONObject = JSONObject().apply {
        put("id", l.id); put("name", l.name); put("blendMode", l.blendMode.name)
        put("weight", l.weight.finiteD(1.0)); put("muted", l.muted); put("solo", l.solo); put("locked", l.locked)
        l.boneMask?.let { m ->
            put("boneMask", JSONObject().apply {
                put("id", m.id); put("name", m.name); put("preset", m.preset.name); put("invert", m.invert)
                put("includedBoneIds", JSONArray(m.includedBoneIds.toList()))
            })
        }
        put("tracks", encodeTracks(l.tracks))
    }

    private fun decodeLayer(o: JSONObject): AnimationLayer {
        val mObj = o.optJSONObject("boneMask")
        val mask = mObj?.let { m ->
            val bArr = m.optJSONArray("includedBoneIds") ?: JSONArray()
            BoneMask(
                id = m.getString("id"),
                name = m.optString("name", "Mask"),
                preset = enumOrDefault(m.optString("preset"), BodyRegionMaskPreset.FULL_BODY),
                includedBoneIds = (0 until bArr.length()).mapNotNull { i -> bArr.optString(i).takeIf { it.isNotBlank() } }.toSet(),
                invert = m.optBoolean("invert", false)
            )
        }
        return AnimationLayer(
            id = o.getString("id"),
            name = o.optString("name", "Layer"),
            blendMode = enumOrDefault(o.optString("blendMode"), AnimationBlendMode.OVERRIDE),
            weight = o.optDouble("weight", 1.0).toFloat(),
            muted = o.optBoolean("muted", false),
            solo = o.optBoolean("solo", false),
            locked = o.optBoolean("locked", false),
            boneMask = mask,
            tracks = decodeTracks(o.optJSONArray("tracks"))
        )
    }

    private fun encodeTracks(tracks: List<AnimationTrack>): JSONArray = JSONArray().apply {
        tracks.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id); put("name", t.name); put("targetKind", t.targetKind.name)
                put("targetObjectId", t.targetObjectId); put("targetBoneId", t.targetBoneId ?: JSONObject.NULL)
                put("useQuat", t.useQuaternionRotation); put("muted", t.muted); put("locked", t.locked); put("expanded", t.expanded)
                put("channels", JSONArray().apply {
                    t.channels.forEach { ch ->
                        put(JSONObject().apply {
                            put("id", ch.id); put("property", ch.property.name)
                            put("subTargetId", ch.subTargetId ?: JSONObject.NULL)
                            put("preExtrap", ch.preExtrapolation.name); put("postExtrap", ch.postExtrapolation.name)
                            put("visible", ch.visible); put("muted", ch.muted); put("locked", ch.locked)
                            put("solo", ch.solo); put("colorArgb", ch.colorArgb)
                            put("keyframes", JSONArray().apply {
                                ch.keyframes.forEach { kf ->
                                    put(JSONObject().apply {
                                        put("id", kf.id); put("frame", kf.frame.finiteD(1.0)); put("value", kf.value.finiteD())
                                        put("interp", kf.interpolation.name); put("hMode", kf.handleMode.name)
                                        put("inX", kf.handleIn.x.finiteD(-3.0)); put("inY", kf.handleIn.y.finiteD())
                                        put("outX", kf.handleOut.x.finiteD(3.0)); put("outY", kf.handleOut.y.finiteD())
                                    })
                                }
                            })
                        })
                    }
                })
                if (t.quatRotationKeys.isNotEmpty()) {
                    put("quatKeys", JSONArray().apply {
                        t.quatRotationKeys.forEach { q ->
                            put(JSONObject().apply {
                                put("id", q.id); put("frame", q.frame.finiteD(1.0))
                                put("qx", q.qx.finiteD()); put("qy", q.qy.finiteD())
                                put("qz", q.qz.finiteD()); put("qw", q.qw.finiteD(1.0))
                                put("interp", q.interpolation.name)
                            })
                        }
                    })
                }
            })
        }
    }

    private fun decodeTracks(arr: JSONArray?): List<AnimationTrack> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { ti ->
            val o = arr.optJSONObject(ti) ?: return@mapNotNull null
            val chArr = o.optJSONArray("channels") ?: JSONArray()
            val channels = (0 until chArr.length()).mapNotNull { ci ->
                val co = chArr.optJSONObject(ci) ?: return@mapNotNull null
                val kfArr = co.optJSONArray("keyframes") ?: JSONArray()
                val kfs = (0 until kfArr.length()).mapNotNull { ki ->
                    val ko = kfArr.optJSONObject(ki) ?: return@mapNotNull null
                    AnimationKeyframe(
                        id = ko.optString("id", "kf_$ki"),
                        frame = ko.optFiniteFloat("frame", 1.0f),
                        value = ko.optFiniteFloat("value", 0.0f),
                        interpolation = enumOrDefault(ko.optString("interp"), KeyframeInterpolationType.BEZIER),
                        handleMode = enumOrDefault(ko.optString("hMode"), TangentHandleMode.AUTO),
                        handleIn = BezierHandle(ko.optFiniteFloat("inX", -3.0f), ko.optFiniteFloat("inY", 0.0f)),
                        handleOut = BezierHandle(ko.optFiniteFloat("outX", 3.0f), ko.optFiniteFloat("outY", 0.0f))
                    )
                }
                AnimationChannel(
                    id = co.optString("id", "ch_$ci"),
                    property = enumOrDefault(co.optString("property"), AnimationProperty.LOC_X),
                    subTargetId = co.optString("subTargetId", "").takeIf { it.isNotEmpty() && it != "null" },
                    keyframes = kfs,
                    preExtrapolation = enumOrDefault(co.optString("preExtrap"), ExtrapolationMode.CONSTANT),
                    postExtrapolation = enumOrDefault(co.optString("postExtrap"), ExtrapolationMode.CONSTANT),
                    visible = co.optBoolean("visible", true),
                    muted = co.optBoolean("muted", false),
                    locked = co.optBoolean("locked", false),
                    solo = co.optBoolean("solo", false),
                    colorArgb = co.optLong("colorArgb", 0xFF38BDF8L)
                )
            }
            val qArr = o.optJSONArray("quatKeys") ?: JSONArray()
            val quats = (0 until qArr.length()).mapNotNull { qi ->
                val qo = qArr.optJSONObject(qi) ?: return@mapNotNull null
                QuaternionKeyframe(
                    id = qo.optString("id", "qk_$qi"),
                    frame = qo.optFiniteFloat("frame", 1.0f),
                    qx = qo.optFiniteFloat("qx", 0.0f),
                    qy = qo.optFiniteFloat("qy", 0.0f),
                    qz = qo.optFiniteFloat("qz", 0.0f),
                    qw = qo.optFiniteFloat("qw", 1.0f),
                    interpolation = enumOrDefault(qo.optString("interp"), KeyframeInterpolationType.LINEAR)
                )
            }
            AnimationTrack(
                id = o.optString("id", "trk_$ti"),
                name = o.optString("name", "Track_${ti + 1}"),
                targetKind = enumOrDefault(o.optString("targetKind"), AnimationTargetKind.OBJECT),
                targetObjectId = o.optString("targetObjectId", ""),
                targetBoneId = o.optString("targetBoneId", "").takeIf { it.isNotEmpty() && it != "null" },
                channels = channels,
                quatRotationKeys = quats,
                useQuaternionRotation = o.optBoolean("useQuat", false),
                muted = o.optBoolean("muted", false),
                locked = o.optBoolean("locked", false),
                expanded = o.optBoolean("expanded", true)
            )
        }
    }

    fun encodePoseLibrary(poses: List<PoseAsset>): JSONArray = JSONArray().apply {
        poses.forEach { p ->
            put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("category", p.category)
                put("profile", p.armatureProfile.name); put("createdAt", p.createdAt)
                put("bones", JSONArray().apply {
                    p.bones.forEach { b ->
                        put(JSONObject().apply {
                            put("boneId", b.boneId); put("boneName", b.boneName)
                            put("lx", b.locX.finiteD()); put("ly", b.locY.finiteD()); put("lz", b.locZ.finiteD())
                            put("rx", b.rotX.finiteD()); put("ry", b.rotY.finiteD()); put("rz", b.rotZ.finiteD())
                            put("sx", b.scaleX.finiteD(1.0)); put("sy", b.scaleY.finiteD(1.0)); put("sz", b.scaleZ.finiteD(1.0))
                            put("ikFk", b.ikFkBlend.finiteD(1.0))
                        })
                    }
                })
            })
        }
    }

    fun decodePoseLibrary(arr: JSONArray?): List<PoseAsset> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val bArr = o.optJSONArray("bones") ?: JSONArray()
            PoseAsset(
                id = o.optString("id", "pose_$i"),
                name = o.optString("name", "Pose_${i + 1}"),
                category = o.optString("category", "General"),
                armatureProfile = enumOrDefault(o.optString("profile"), SkeletonProfile.HUMAN),
                createdAt = o.optLong("createdAt", 0L),
                bones = (0 until bArr.length()).mapNotNull { bi ->
                    val bo = bArr.optJSONObject(bi) ?: return@mapNotNull null
                    BonePoseSnapshot(
                        boneId = bo.optString("boneId", "bone_$bi"),
                        boneName = bo.optString("boneName", "Bone"),
                        locX = bo.optFiniteFloat("lx", 0.0f),
                        locY = bo.optFiniteFloat("ly", 0.0f),
                        locZ = bo.optFiniteFloat("lz", 0.0f),
                        rotX = bo.optFiniteFloat("rx", 0.0f),
                        rotY = bo.optFiniteFloat("ry", 0.0f),
                        rotZ = bo.optFiniteFloat("rz", 0.0f),
                        scaleX = bo.optFiniteFloat("sx", 1.0f),
                        scaleY = bo.optFiniteFloat("sy", 1.0f),
                        scaleZ = bo.optFiniteFloat("sz", 1.0f),
                        ikFkBlend = bo.optFiniteFloat("ikFk", 1.0f)
                    )
                }
            )
        }
    }

    fun encodeRetargetProfiles(profiles: List<RetargetProfile>): JSONArray = JSONArray().apply {
        profiles.forEach { rp ->
            put(JSONObject().apply {
                put("id", rp.id); put("name", rp.name); put("sourceLabel", rp.sourceLabel)
                put("targetArmatureId", rp.targetArmatureId)
                put("hipHeightRatio", rp.hipHeightRatio.finiteD(1.0)); put("preserveRootMotion", rp.preserveRootMotion)
                put("mappings", JSONArray().apply {
                    rp.mappings.forEach { m ->
                        put(JSONObject().apply {
                            put("src", m.sourceBoneName); put("tgtId", m.targetBoneId ?: JSONObject.NULL)
                            put("tgtName", m.targetBoneName ?: JSONObject.NULL)
                            put("tag", m.canonicalTag?.name ?: JSONObject.NULL)
                            put("conf", m.confidence.finiteD(1.0)); put("manual", m.manualOverride)
                        })
                    }
                })
            })
        }
    }

    fun decodeRetargetProfiles(arr: JSONArray?): List<RetargetProfile> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val mArr = o.optJSONArray("mappings") ?: JSONArray()
            RetargetProfile(
                id = o.optString("id", "rp_$i"),
                name = o.optString("name", "Profile_${i + 1}"),
                sourceLabel = o.optString("sourceLabel", "BVH/External"),
                targetArmatureId = o.optString("targetArmatureId", ""),
                hipHeightRatio = o.optFiniteFloat("hipHeightRatio", 1.0f),
                preserveRootMotion = o.optBoolean("preserveRootMotion", true),
                mappings = (0 until mArr.length()).mapNotNull { mi ->
                    val mo = mArr.optJSONObject(mi) ?: return@mapNotNull null
                    val tagStr = mo.optString("tag", "")
                    BoneMappingEntry(
                        sourceBoneName = mo.optString("src", ""),
                        targetBoneId = mo.optString("tgtId", "").takeIf { it.isNotEmpty() && it != "null" },
                        targetBoneName = mo.optString("tgtName", "").takeIf { it.isNotEmpty() && it != "null" },
                        canonicalTag = if (tagStr.isNotEmpty() && tagStr != "null") runCatching { HumanoidCanonicalBone.valueOf(tagStr) }.getOrNull() else null,
                        confidence = mo.optFiniteFloat("conf", 1.0f),
                        manualOverride = mo.optBoolean("manual", false)
                    )
                }
            )
        }
    }

    fun encodeMechanicalDrivers(drivers: List<MechanicalDriverSpec>): JSONArray = JSONArray().apply {
        drivers.forEach { d ->
            put(JSONObject().apply {
                put("id", d.id); put("name", d.name); put("kind", d.kind.name)
                put("targetObjectId", d.targetObjectId); put("targetBoneId", d.targetBoneId ?: JSONObject.NULL)
                put("driverSourceObjectId", d.driverSourceObjectId ?: JSONObject.NULL)
                put("axis", d.axis); put("wheelRadius", d.wheelRadiusMeters.finiteD(0.34))
                put("steerAngle", d.steeringAngleDeg.finiteD()); put("suspTravel", d.suspensionTravelMeters.finiteD(0.08))
                put("minLimit", d.minLimit.finiteD(-35.0)); put("maxLimit", d.maxLimit.finiteD(35.0))
                put("rpm", d.rpmOrSpeed.finiteD(120.0)); put("val", d.currentValue.finiteD())
                put("enabled", d.enabled); put("syncPath", d.syncFollowPath)
            })
        }
    }

    fun decodeMechanicalDrivers(arr: JSONArray?): List<MechanicalDriverSpec> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            MechanicalDriverSpec(
                id = o.optString("id", "drv_$i"),
                name = o.optString("name", "Driver_${i + 1}"),
                kind = enumOrDefault(o.optString("kind"), MechanicalDriverKind.WHEEL_SPIN),
                targetObjectId = o.optString("targetObjectId", ""),
                targetBoneId = o.optString("targetBoneId", "").takeIf { it.isNotEmpty() && it != "null" },
                driverSourceObjectId = o.optString("driverSourceObjectId", "").takeIf { it.isNotEmpty() && it != "null" },
                axis = o.optString("axis", "X"),
                wheelRadiusMeters = o.optFiniteFloat("wheelRadius", 0.34f),
                steeringAngleDeg = o.optFiniteFloat("steerAngle", 0.0f),
                suspensionTravelMeters = o.optFiniteFloat("suspTravel", 0.08f),
                minLimit = o.optFiniteFloat("minLimit", -35.0f),
                maxLimit = o.optFiniteFloat("maxLimit", 35.0f),
                rpmOrSpeed = o.optFiniteFloat("rpm", 120.0f),
                currentValue = o.optFiniteFloat("val", 0.0f),
                enabled = o.optBoolean("enabled", true),
                syncFollowPath = o.optBoolean("syncPath", false)
            )
        }
    }

    fun encodeStateMachine(sm: AnimationStateMachine): JSONObject = JSONObject().apply {
        put("id", sm.id); put("name", sm.name); put("enabled", sm.enabled)
        put("entryStateId", sm.entryStateId ?: JSONObject.NULL)
        put("activeStateId", sm.activeStateId ?: JSONObject.NULL)
        put("states", JSONArray().apply {
            sm.states.forEach { st ->
                put(JSONObject().apply {
                    put("id", st.id); put("name", st.name); put("clipId", st.clipId)
                    put("speed", st.speed.finiteD(1.0)); put("loop", st.loop)
                    put("posX", st.posX.finiteD()); put("posY", st.posY.finiteD())
                })
            }
        })
        put("transitions", JSONArray().apply {
            sm.transitions.forEach { tr ->
                put(JSONObject().apply {
                    put("id", tr.id); put("from", tr.fromStateId); put("to", tr.toStateId)
                    put("blend", tr.blendDurationSec.finiteD(0.25))
                    put("hasExit", tr.hasExitTime); put("exitNorm", tr.exitTimeNormalized.finiteD(0.9))
                    put("conditions", JSONArray().apply {
                        tr.conditions.forEach { c ->
                            put(JSONObject().apply {
                                put("paramId", c.parameterId); put("op", c.op.name); put("thresh", c.threshold.finiteD(0.1))
                            })
                        }
                    })
                })
            }
        })
        put("parameters", JSONArray().apply {
            sm.parameters.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id); put("name", p.name); put("type", p.type.name)
                    put("floatVal", p.floatValue.finiteD()); put("boolVal", p.boolValue)
                })
            }
        })
    }

    fun decodeStateMachine(o: JSONObject?): AnimationStateMachine {
        if (o == null) return AnimationStateMachine()
        val stArr = o.optJSONArray("states") ?: JSONArray()
        val trArr = o.optJSONArray("transitions") ?: JSONArray()
        val pArr = o.optJSONArray("parameters") ?: JSONArray()
        return AnimationStateMachine(
            id = o.optString("id", "sm_main"),
            name = o.optString("name", "Character Controller"),
            enabled = o.optBoolean("enabled", false),
            entryStateId = o.optString("entryStateId", "").takeIf { it.isNotEmpty() && it != "null" },
            activeStateId = o.optString("activeStateId", "").takeIf { it.isNotEmpty() && it != "null" },
            states = (0 until stArr.length()).mapNotNull { i ->
                val s = stArr.optJSONObject(i) ?: return@mapNotNull null
                AnimStateNode(
                    id = s.optString("id", "st_$i"),
                    name = s.optString("name", "State_$i"),
                    clipId = s.optString("clipId", ""),
                    speed = s.optFiniteFloat("speed", 1.0f),
                    loop = s.optBoolean("loop", true),
                    posX = s.optFiniteFloat("posX", 0.0f),
                    posY = s.optFiniteFloat("posY", 0.0f)
                )
            },
            transitions = (0 until trArr.length()).mapNotNull { i ->
                val t = trArr.optJSONObject(i) ?: return@mapNotNull null
                val cArr = t.optJSONArray("conditions") ?: JSONArray()
                AnimStateTransition(
                    id = t.optString("id", "tr_$i"),
                    fromStateId = t.optString("from", ""),
                    toStateId = t.optString("to", ""),
                    blendDurationSec = t.optFiniteFloat("blend", 0.25f),
                    hasExitTime = t.optBoolean("hasExit", false),
                    exitTimeNormalized = t.optFiniteFloat("exitNorm", 0.9f),
                    conditions = (0 until cArr.length()).mapNotNull { ci ->
                        val c = cArr.optJSONObject(ci) ?: return@mapNotNull null
                        AnimTransitionCondition(
                            parameterId = c.optString("paramId", ""),
                            op = enumOrDefault(c.optString("op"), AnimComparisonOp.GREATER),
                            threshold = c.optFiniteFloat("thresh", 0.1f)
                        )
                    }
                )
            },
            parameters = if (pArr.length() == 0) AnimationStateMachine().parameters else (0 until pArr.length()).mapNotNull { i ->
                val p = pArr.optJSONObject(i) ?: return@mapNotNull null
                AnimParameter(
                    id = p.optString("id", "param_$i"),
                    name = p.optString("name", "Param_$i"),
                    type = enumOrDefault(p.optString("type"), AnimParamType.FLOAT),
                    floatValue = p.optFiniteFloat("floatVal", 0.0f),
                    boolValue = p.optBoolean("boolVal", false)
                )
            }
        )
    }

    fun encodeAnimPreferences(p: AnimTimelinePreferences): JSONObject = JSONObject().apply {
        put("playbackSpeed", p.playbackSpeed.finiteD(1.0))
        put("autoKeyEnabled", p.autoKeyEnabled)
        put("showSecondsInRuler", p.showSecondsInRuler)
        put("showMotionArcs", p.showMotionArcs)
        put("enableSnapToFrames", p.enableSnapToFrames)
        put("previewAudioScrub", p.previewAudioScrub)
        put("liveRetargetingScale", p.liveRetargetingScale.finiteD(1.0))
    }

    fun decodeAnimPreferences(o: JSONObject?): AnimTimelinePreferences {
        if (o == null) return AnimTimelinePreferences()
        return AnimTimelinePreferences(
            playbackSpeed = o.optFiniteFloat("playbackSpeed", 1.0f),
            autoKeyEnabled = o.optBoolean("autoKeyEnabled", false),
            showSecondsInRuler = o.optBoolean("showSecondsInRuler", false),
            showMotionArcs = o.optBoolean("showMotionArcs", false),
            enableSnapToFrames = o.optBoolean("enableSnapToFrames", true),
            previewAudioScrub = o.optBoolean("previewAudioScrub", true),
            liveRetargetingScale = o.optFiniteFloat("liveRetargetingScale", 1.0f)
        )
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T {
        if (name.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    private fun floatsToB64(arr: FloatArray): String {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(arr)
        return Base64.encodeToString(bb.array(), Base64.NO_WRAP)
    }

    private fun b64ToFloats(b64: String): FloatArray = runCatching {
        val raw = Base64.decode(b64, Base64.DEFAULT)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(raw.size / 4)
        bb.asFloatBuffer().get(out)
        out
    }.getOrDefault(FloatArray(0))

    private fun intsToB64(arr: IntArray): String {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asIntBuffer().put(arr)
        return Base64.encodeToString(bb.array(), Base64.NO_WRAP)
    }

    private fun b64ToInts(b64: String): IntArray = runCatching {
        val raw = Base64.decode(b64, Base64.DEFAULT)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val out = IntArray(raw.size / 4)
        bb.asIntBuffer().get(out)
        out
    }.getOrDefault(IntArray(0))
}
