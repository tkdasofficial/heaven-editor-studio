package com.heaven.editor.studio.android.data.local

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.textures.TextureLayerEngine
import com.heaven.editor.studio.android.engine3d.uv.UVDataSerializer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

object ProjectJsonCodec {

    private const val SCHEMA_VERSION = 1

    private fun Double.finite(fallback: Double = 0.0): Double = if (isFinite()) this else fallback
    private fun Float.finiteD(fallback: Double = 0.0): Double = if (isFinite()) toDouble() else fallback
    private fun JSONObject.optFiniteFloat(key: String, default: Float): Float {
        val v = optDouble(key, default.toDouble())
        return if (v.isFinite()) v.toFloat() else default
    }
    private fun JSONObject.optFiniteDouble(key: String, default: Double): Double {
        val v = optDouble(key, default)
        return if (v.isFinite()) v else default
    }

    fun encode(doc: ProjectDocument): String {
        val root = JSONObject()
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("format", "heaven_studio_project")

        val meta = JSONObject().apply {
            put("id", doc.metadata.id)
            put("name", doc.metadata.name)
            put("type", doc.metadata.type.name)
            put("createdAt", doc.metadata.createdAt)
            put("modifiedAt", doc.metadata.modifiedAt)
            put("lastOpenedAt", doc.metadata.lastOpenedAt)
            put("isArchived", doc.metadata.isArchived)
            put("summaryDims", doc.metadata.summaryDims)
            put("itemCount", doc.metadata.itemCount)
        }
        root.put("metadata", meta)

        val c2d = JSONObject().apply {
            put("widthPx", doc.canvas2D.widthPx)
            put("heightPx", doc.canvas2D.heightPx)
            put("orientation", doc.canvas2D.orientation.name)
            put("dpi", doc.canvas2D.dpi)
            put("backgroundMode", doc.canvas2D.backgroundMode.name)
            put("backgroundColorHex", doc.canvas2D.backgroundColorHex)
            put("colorMode", doc.canvas2D.colorMode)
        }
        root.put("canvas2D", c2d)
        root.put("state2D", encode2DState(doc.state2D))

        val c3d = JSONObject().apply {
            put("units", doc.config3D.units.name)
            put("showGrid", doc.config3D.showGrid)
            put("showAxes", doc.config3D.showAxes)
            put("gridSpacing", doc.config3D.gridSpacing.finiteD(1.0))
            put("startupViewportMode", doc.config3D.startupViewportMode.name)
            put("starterPrimitive", doc.config3D.starterPrimitive?.name ?: JSONObject.NULL)
        }
        root.put("config3D", c3d)
        root.put("state3D", encode3DState(doc.state3D))

        val vCfg = JSONObject().apply {
            put("widthPx", doc.videoConfig.widthPx)
            put("heightPx", doc.videoConfig.heightPx)
            put("frameRateFps", doc.videoConfig.frameRateFps)
            put("aspectRatio", doc.videoConfig.aspectRatio)
            put("audioSampleRateHz", doc.videoConfig.audioSampleRateHz)
        }
        root.put("videoConfig", vCfg)
        root.put("videoState", VideoWorkspaceJsonCodec.encode(doc.videoState))

        return root.toString()
    }

    fun decode(jsonString: String): ProjectDocument {
        val root = JSONObject(jsonString)
        val metaObj = root.getJSONObject("metadata")
        val type = enumOrDefault(metaObj.optString("type", ProjectType.IMAGE_EDITOR.name), ProjectType.IMAGE_EDITOR)
        val metadata = ProjectMetadata(
            id = metaObj.optString("id").ifEmpty { java.util.UUID.randomUUID().toString() },
            name = metaObj.optString("name", "Untitled"),
            type = type,
            createdAt = metaObj.optLong("createdAt", System.currentTimeMillis()),
            modifiedAt = metaObj.optLong("modifiedAt", System.currentTimeMillis()),
            lastOpenedAt = metaObj.optLong("lastOpenedAt", System.currentTimeMillis()),
            isArchived = metaObj.optBoolean("isArchived", false),
            estimatedBytes = jsonString.length.toLong(),
            summaryDims = metaObj.optString("summaryDims", ""),
            itemCount = metaObj.optInt("itemCount", 0)
        )

        val c2dObj = root.optJSONObject("canvas2D")
        val canvas2D = if (c2dObj != null) {
            Canvas2DConfig(
                widthPx = c2dObj.optInt("widthPx", 1920),
                heightPx = c2dObj.optInt("heightPx", 1080),
                orientation = enumOrDefault(c2dObj.optString("orientation"), CanvasOrientation.LANDSCAPE),
                dpi = c2dObj.optInt("dpi", 300),
                backgroundMode = enumOrDefault(c2dObj.optString("backgroundMode"), CanvasBackgroundMode.TRANSPARENT_CHECKER),
                backgroundColorHex = c2dObj.optLong("backgroundColorHex", 0xFFFFFFFF),
                colorMode = c2dObj.optString("colorMode", "RGB (8-bit)")
            )
        } else Canvas2DConfig()

        val state2D = root.optJSONObject("state2D")?.let { runCatching { decode2DState(it) }.getOrNull() } ?: Workspace2DDocument()

        val c3dObj = root.optJSONObject("config3D")
        val config3D = if (c3dObj != null) {
            val primStr = c3dObj.optString("starterPrimitive", "")
            Scene3DConfig(
                units = enumOrDefault(c3dObj.optString("units"), SceneUnits.METRIC),
                showGrid = c3dObj.optBoolean("showGrid", true),
                showAxes = c3dObj.optBoolean("showAxes", true),
                gridSpacing = c3dObj.optFiniteFloat("gridSpacing", 1.0f),
                startupViewportMode = enumOrDefault(c3dObj.optString("startupViewportMode"), ProjectionMode.PERSPECTIVE),
                starterPrimitive = if (primStr.isNotEmpty() && primStr != "null") runCatching { PrimitiveType.valueOf(primStr) }.getOrNull() else null
            )
        } else Scene3DConfig()

        val state3D = root.optJSONObject("state3D")?.let { runCatching { decode3DState(it) }.getOrNull() } ?: Workspace3DDocument()

        val vObj = root.optJSONObject("videoConfig")
        val videoConfig = if (vObj != null) {
            VideoEditorConfig(
                widthPx = vObj.optInt("widthPx", 1920),
                heightPx = vObj.optInt("heightPx", 1080),
                frameRateFps = vObj.optInt("frameRateFps", 30),
                aspectRatio = vObj.optString("aspectRatio", "16:9"),
                audioSampleRateHz = vObj.optInt("audioSampleRateHz", 48000)
            )
        } else VideoEditorConfig()

        val videoState = VideoWorkspaceJsonCodec.decode(root.optJSONObject("videoState"))

        return ProjectDocument(
            metadata = metadata,
            canvas2D = canvas2D,
            state2D = state2D,
            config3D = config3D,
            state3D = state3D,
            videoConfig = videoConfig,
            videoState = videoState
        )
    }

    private fun encode2DState(s: Workspace2DDocument): JSONObject = JSONObject().apply {
        put("currentFrameIndex", s.currentFrameIndex)
        put("activeLayerId", s.activeLayerId)
        put("showGrid", s.showGrid)
        put("showRulers", s.showRulers)
        put("showGuides", s.showGuides)
        put("snapToGrid", s.snapToGrid)
        put("onionSkinPrev", s.onionSkinPrev)
        put("onionSkinNext", s.onionSkinNext)
        put("onionSkinOpacity", s.onionSkinOpacity.finiteD(0.35))
        put("playbackFps", s.playbackFps)
        put("loopPlayback", s.loopPlayback)
        put("frames", JSONArray().apply {
            s.frames.forEach { frame ->
                put(JSONObject().apply {
                    put("id", frame.id)
                    put("name", frame.name)
                    put("durationMs", frame.durationMs)
                    put("layers", JSONArray().apply {
                        frame.layers.forEach { layer ->
                            put(JSONObject().apply {
                                put("id", layer.id)
                                put("name", layer.name)
                                put("isVisible", layer.isVisible)
                                put("isLocked", layer.isLocked)
                                put("opacity", layer.opacity.finiteD(1.0))
                                put("blendMode", layer.blendMode.name)
                                put("isGroup", layer.isGroup)
                                put("isClippingMask", layer.isClippingMask)
                                put("strokes", JSONArray().apply {
                                    layer.strokes.forEach { st ->
                                        put(JSONObject().apply {
                                            put("id", st.id)
                                            put("colorArgb", st.colorArgb)
                                            put("width", st.width.finiteD(8.0))
                                            put("opacity", st.opacity.finiteD(1.0))
                                            put("hardness", st.hardness.finiteD(0.85))
                                            put("isEraser", st.isEraser)
                                            put("points", JSONArray().apply {
                                                st.points.forEach { p ->
                                                    put(JSONObject().put("x", p.x.finiteD()).put("y", p.y.finiteD()))
                                                }
                                            })
                                        })
                                    }
                                })
                                put("shapes", JSONArray().apply {
                                    layer.shapes.forEach { sh ->
                                        put(JSONObject().apply {
                                            put("id", sh.id)
                                            put("kind", sh.kind.name)
                                            put("x", sh.x.finiteD())
                                            put("y", sh.y.finiteD())
                                            put("width", sh.width.finiteD(120.0))
                                            put("height", sh.height.finiteD(120.0))
                                            put("rotationDeg", sh.rotationDeg.finiteD())
                                            put("fillArgb", sh.fillArgb)
                                            put("strokeArgb", sh.strokeArgb)
                                            put("strokeWidth", sh.strokeWidth.finiteD(3.0))
                                            put("cornerRadius", sh.cornerRadius.finiteD())
                                            put("sides", sh.sides)
                                            put("opacity", sh.opacity.finiteD(1.0))
                                            put("useGradient", sh.useGradient)
                                            put("gradientEndArgb", sh.gradientEndArgb)
                                            put("gradientType", sh.gradientType.name)
                                            put("gradientAngleDeg", sh.gradientAngleDeg.finiteD(45.0))
                                            put("innerRadiusRatio", sh.innerRadiusRatio.finiteD(0.45))
                                            if (sh.gradientStopsArgb.isNotEmpty()) {
                                                put("gradientStopsArgb", JSONArray().apply {
                                                    sh.gradientStopsArgb.forEach { stop -> put(stop) }
                                                })
                                            }
                                        })
                                    }
                                })
                                put("texts", JSONArray().apply {
                                    layer.texts.forEach { tx ->
                                        put(JSONObject().apply {
                                            put("id", tx.id)
                                            put("text", tx.text)
                                            put("x", tx.x.finiteD())
                                            put("y", tx.y.finiteD())
                                            put("fontSizeSp", tx.fontSizeSp.finiteD(36.0))
                                            put("fontFamily", tx.fontFamily)
                                            put("bold", tx.bold)
                                            put("align", tx.align.name)
                                            put("lineSpacing", tx.lineSpacing.finiteD(1.2))
                                            put("colorArgb", tx.colorArgb)
                                            put("rotationDeg", tx.rotationDeg.finiteD())
                                        })
                                    }
                                })
                                put("paths", JSONArray().apply {
                                    layer.paths.forEach { bp ->
                                        put(JSONObject().apply {
                                            put("id", bp.id)
                                            put("nodeType", bp.nodeType.name)
                                            put("closed", bp.closed)
                                            put("strokeArgb", bp.strokeArgb)
                                            put("fillArgb", bp.fillArgb ?: JSONObject.NULL)
                                            put("strokeWidth", bp.strokeWidth.finiteD(3.0))
                                            put("nodes", JSONArray().apply {
                                                bp.nodes.forEach { n ->
                                                    put(JSONObject().put("x", n.x.finiteD()).put("y", n.y.finiteD()))
                                                }
                                            })
                                        })
                                    }
                                })
                                if (layer.images.isNotEmpty()) {
                                    put("images", JSONArray().apply {
                                        layer.images.forEach { img ->
                                            put(JSONObject().apply {
                                                put("id", img.id)
                                                put("label", img.label)
                                                put("filePath", img.filePath)
                                                put("x", img.x.finiteD())
                                                put("y", img.y.finiteD())
                                                put("width", img.width.finiteD(256.0))
                                                put("height", img.height.finiteD(256.0))
                                                put("rotationDeg", img.rotationDeg.finiteD())
                                                put("opacity", img.opacity.finiteD(1.0))
                                            })
                                        }
                                    })
                                }
                            })
                        }
                    })
                })
            }
        })
    }

    private fun decode2DState(obj: JSONObject): Workspace2DDocument {
        val framesArr = obj.optJSONArray("frames")
        val frames = mutableListOf<Frame2D>()
        if (framesArr != null) {
            for (i in 0 until framesArr.length()) {
                val fObj = framesArr.getJSONObject(i)
                val layersArr = fObj.optJSONArray("layers") ?: JSONArray()
                val layers = mutableListOf<Layer2D>()
                for (j in 0 until layersArr.length()) {
                    val lObj = layersArr.getJSONObject(j)
                    val strokes = mutableListOf<Stroke2D>()
                    val stArr = lObj.optJSONArray("strokes") ?: JSONArray()
                    for (k in 0 until stArr.length()) {
                        val sObj = stArr.getJSONObject(k)
                        val ptsArr = sObj.optJSONArray("points") ?: JSONArray()
                        val pts = List(ptsArr.length()) { pIdx ->
                            val p = ptsArr.getJSONObject(pIdx)
                            Point2D(p.optDouble("x", 0.0).toFloat(), p.optDouble("y", 0.0).toFloat())
                        }
                        strokes += Stroke2D(
                            id = sObj.getString("id"),
                            points = pts,
                            colorArgb = sObj.optLong("colorArgb", 0xFF38BDF8),
                            width = sObj.optDouble("width", 8.0).toFloat(),
                            opacity = sObj.optDouble("opacity", 1.0).toFloat(),
                            hardness = sObj.optDouble("hardness", 0.85).toFloat(),
                            isEraser = sObj.optBoolean("isEraser", false)
                        )
                    }
                    val shapes = mutableListOf<ShapeElement2D>()
                    val shArr = lObj.optJSONArray("shapes") ?: JSONArray()
                    for (k in 0 until shArr.length()) {
                        val shObj = shArr.getJSONObject(k)
                        val stopsArr = shObj.optJSONArray("gradientStopsArgb")
                        val stops = if (stopsArr != null) {
                            List(stopsArr.length()) { idx -> stopsArr.optLong(idx, 0xFF38BDF8) }
                        } else emptyList()
                        shapes += ShapeElement2D(
                            id = shObj.getString("id"),
                            kind = enumOrDefault(shObj.optString("kind"), ShapeKind2D.RECTANGLE),
                            x = shObj.optDouble("x", 0.0).toFloat(),
                            y = shObj.optDouble("y", 0.0).toFloat(),
                            width = shObj.optDouble("width", 120.0).toFloat(),
                            height = shObj.optDouble("height", 120.0).toFloat(),
                            rotationDeg = shObj.optDouble("rotationDeg", 0.0).toFloat(),
                            fillArgb = shObj.optLong("fillArgb", 0xFF38BDF8),
                            strokeArgb = shObj.optLong("strokeArgb", 0xFFE6EDF3),
                            strokeWidth = shObj.optDouble("strokeWidth", 3.0).toFloat(),
                            cornerRadius = shObj.optDouble("cornerRadius", 0.0).toFloat(),
                            sides = shObj.optInt("sides", 6),
                            opacity = shObj.optDouble("opacity", 1.0).toFloat(),
                            useGradient = shObj.optBoolean("useGradient", false),
                            gradientEndArgb = shObj.optLong("gradientEndArgb", 0xFF818CF8),
                            gradientType = enumOrDefault(shObj.optString("gradientType"), GradientType2D.LINEAR),
                            gradientAngleDeg = shObj.optDouble("gradientAngleDeg", 45.0).toFloat(),
                            innerRadiusRatio = shObj.optDouble("innerRadiusRatio", 0.45).toFloat(),
                            gradientStopsArgb = stops
                        )
                    }
                    val texts = mutableListOf<TextElement2D>()
                    val txArr = lObj.optJSONArray("texts") ?: JSONArray()
                    for (k in 0 until txArr.length()) {
                        val tObj = txArr.getJSONObject(k)
                        texts += TextElement2D(
                            id = tObj.getString("id"),
                            text = tObj.optString("text", "Text"),
                            x = tObj.optDouble("x", 0.0).toFloat(),
                            y = tObj.optDouble("y", 0.0).toFloat(),
                            fontSizeSp = tObj.optDouble("fontSizeSp", 36.0).toFloat(),
                            fontFamily = tObj.optString("fontFamily", "Inter"),
                            bold = tObj.optBoolean("bold", false),
                            align = enumOrDefault(tObj.optString("align"), TextAlign2D.LEFT),
                            lineSpacing = tObj.optDouble("lineSpacing", 1.2).toFloat(),
                            colorArgb = tObj.optLong("colorArgb", 0xFFE6EDF3),
                            rotationDeg = tObj.optDouble("rotationDeg", 0.0).toFloat()
                        )
                    }
                    val paths = mutableListOf<BezierPath2D>()
                    val bpArr = lObj.optJSONArray("paths") ?: JSONArray()
                    for (k in 0 until bpArr.length()) {
                        val bObj = bpArr.getJSONObject(k)
                        val nArr = bObj.optJSONArray("nodes") ?: JSONArray()
                        val nodes = List(nArr.length()) { nIdx ->
                            val n = nArr.getJSONObject(nIdx)
                            Point2D(n.optDouble("x", 0.0).toFloat(), n.optDouble("y", 0.0).toFloat())
                        }
                        paths += BezierPath2D(
                            id = bObj.getString("id"),
                            nodes = nodes,
                            nodeType = enumOrDefault(bObj.optString("nodeType"), BezierNodeType.SMOOTH),
                            closed = bObj.optBoolean("closed", false),
                            strokeArgb = bObj.optLong("strokeArgb", 0xFF38BDF8),
                            fillArgb = if (bObj.isNull("fillArgb")) null else bObj.optLong("fillArgb"),
                            strokeWidth = bObj.optDouble("strokeWidth", 3.0).toFloat()
                        )
                    }
                    val images = mutableListOf<RasterImageElement2D>()
                    val imgArr = lObj.optJSONArray("images")
                    if (imgArr != null) {
                        for (k in 0 until imgArr.length()) {
                            val imObj = imgArr.getJSONObject(k)
                            images += RasterImageElement2D(
                                id = imObj.getString("id"),
                                label = imObj.optString("label", imObj.optString("name", "Image ${k + 1}")),
                                filePath = imObj.optString("filePath", ""),
                                x = imObj.optDouble("x", 0.0).toFloat(),
                                y = imObj.optDouble("y", 0.0).toFloat(),
                                width = imObj.optDouble("width", 256.0).toFloat(),
                                height = imObj.optDouble("height", 256.0).toFloat(),
                                rotationDeg = imObj.optDouble("rotationDeg", 0.0).toFloat(),
                                opacity = imObj.optDouble("opacity", 1.0).toFloat()
                            )
                        }
                    }
                    layers += Layer2D(
                        id = lObj.getString("id"),
                        name = lObj.optString("name", "Layer ${j + 1}"),
                        isVisible = lObj.optBoolean("isVisible", true),
                        isLocked = lObj.optBoolean("isLocked", false),
                        opacity = lObj.optDouble("opacity", 1.0).toFloat(),
                        blendMode = enumOrDefault(lObj.optString("blendMode"), BlendMode2D.NORMAL),
                        isGroup = lObj.optBoolean("isGroup", false),
                        isClippingMask = lObj.optBoolean("isClippingMask", false),
                        strokes = strokes,
                        shapes = shapes,
                        texts = texts,
                        paths = paths,
                        images = images
                    )
                }
                frames += Frame2D(
                    id = fObj.getString("id"),
                    name = fObj.optString("name", "Frame ${i + 1}"),
                    durationMs = fObj.optInt("durationMs", 100),
                    layers = layers.ifEmpty { listOf(Layer2D(id = "layer_1", name = "Layer 1")) }
                )
            }
        }
        return Workspace2DDocument(
            frames = frames.ifEmpty { Workspace2DDocument().frames },
            currentFrameIndex = obj.optInt("currentFrameIndex", 0),
            activeLayerId = obj.optString("activeLayerId", "layer_1"),
            showGrid = obj.optBoolean("showGrid", true),
            showRulers = obj.optBoolean("showRulers", true),
            showGuides = obj.optBoolean("showGuides", true),
            snapToGrid = obj.optBoolean("snapToGrid", false),
            onionSkinPrev = obj.optBoolean("onionSkinPrev", true),
            onionSkinNext = obj.optBoolean("onionSkinNext", false),
            onionSkinOpacity = obj.optDouble("onionSkinOpacity", 0.35).toFloat(),
            playbackFps = obj.optInt("playbackFps", 12),
            loopPlayback = obj.optBoolean("loopPlayback", true)
        )
    }

    private fun encode3DState(s: Workspace3DDocument): JSONObject = JSONObject().apply {
        put("activeClipId", s.activeClipId)
        put("currentFrame", s.currentFrame)
        put("startFrame", s.startFrame)
        put("endFrame", s.endFrame)
        put("fps", s.fps)
        put("loopPlayback", s.loopPlayback)
        put("displayMode", s.displayMode.name)
        put("showGrid", s.showGrid)
        put("showAxes", s.showAxes)
        put("showNormals", s.showNormals)
        put("pivotMode", s.pivotMode.name)
        put("snapMode", s.snapMode.name)
        put("camera", JSONObject().apply {
            put("targetX", s.camera.targetX.finite())
            put("targetY", s.camera.targetY.finite())
            put("targetZ", s.camera.targetZ.finite())
            put("yawDeg", s.camera.yawDeg.finiteD(38.0))
            put("pitchDeg", s.camera.pitchDeg.finiteD(26.0))
            put("distance", s.camera.distance.finite(7.5))
            put("orthoScale", s.camera.orthoScale.finite(4.5))
            put("fovDeg", s.camera.fovDeg.finiteD(48.0))
            put("projection", s.camera.projection.name)
        })
        put("largeWorld", JSONObject().apply {
            put("chunkSizeMeters", s.largeWorld.chunkSizeMeters.finite(256.0))
            put("floatingOriginEnabled", s.largeWorld.floatingOriginEnabled)
            put("originRebaseThresholdMeters", s.largeWorld.originRebaseThresholdMeters.finite(512.0))
            put("frustumCullingEnabled", s.largeWorld.frustumCullingEnabled)
            put("occlusionCullingEnabled", s.largeWorld.occlusionCullingEnabled)
            put("lodEnabled", s.largeWorld.lodEnabled)
            put("gpuInstancingEnabled", s.largeWorld.gpuInstancingEnabled)
            put("customRenderDistanceMeters", s.largeWorld.customRenderDistanceMeters?.takeIf { it.isFinite() } ?: JSONObject.NULL)
        })
        put("environment", JSONObject().apply {
            put("backgroundArgb", s.environment.backgroundArgb)
            put("ambientStrength", s.environment.ambientStrength.finiteD(0.45))
            put("renderQuality", s.environment.renderQuality)
            put("renderResolution", s.environment.renderResolution)
            put("renderSamples", s.environment.renderSamples)
            put("transparentBackground", s.environment.transparentBackground)
        })
        put("materials", JSONArray().apply {
            s.materials.forEach { m -> put(encodeMaterialSlot(m)) }
        })
        if (s.textures.isNotEmpty()) {
            put("textures", encodeTexturesArray(s.textures))
        }
        put("materialPreviewChannel", s.materialPreviewChannel.name)
        put("objects", JSONArray().apply {
            s.objects.forEach { o -> put(encodeSceneObject(o)) }
        })
        put("keyframes", JSONArray().apply {
            s.keyframes.forEach { kf ->
                put(JSONObject().apply {
                    put("id", kf.id)
                    put("objectId", kf.objectId)
                    put("frame", kf.frame)
                    put("locX", kf.locX.finite())
                    put("locY", kf.locY.finite())
                    put("locZ", kf.locZ.finite())
                    put("rotX", kf.rotX.finiteD())
                    put("rotY", kf.rotY.finiteD())
                    put("rotZ", kf.rotZ.finiteD())
                    put("scaleX", kf.scaleX.finite(1.0))
                    put("scaleY", kf.scaleY.finite(1.0))
                    put("scaleZ", kf.scaleZ.finite(1.0))
                    put("interpolation", kf.interpolation.name)
                })
            }
        })
        put("clips", JSONArray().apply {
            s.clips.forEach { clip ->
                put(JSONObject().apply {
                    put("id", clip.id)
                    put("name", clip.name)
                    put("startFrame", clip.startFrame)
                    put("endFrame", clip.endFrame)
                })
            }
        })
        if (s.animationClips.isNotEmpty()) {
            put("animationClips", JSONArray().apply {
                s.animationClips.forEach { put(AnimationJsonCodec.encodeClipData(it)) }
            })
        }
        if (s.poseLibrary.isNotEmpty()) {
            put("poseLibrary", AnimationJsonCodec.encodePoseLibrary(s.poseLibrary))
        }
        if (s.retargetProfiles.isNotEmpty()) {
            put("retargetProfiles", AnimationJsonCodec.encodeRetargetProfiles(s.retargetProfiles))
        }
        if (s.mechanicalDrivers.isNotEmpty()) {
            put("mechanicalDrivers", AnimationJsonCodec.encodeMechanicalDrivers(s.mechanicalDrivers))
        }
        put("stateMachine", AnimationJsonCodec.encodeStateMachine(s.stateMachine))
        put("animPreferences", AnimationJsonCodec.encodeAnimPreferences(s.animPreferences))
    }

    private fun decode3DState(obj: JSONObject): Workspace3DDocument {
        val camObj = obj.optJSONObject("camera")
        val camera = if (camObj != null) {
            Camera3DState(
                targetX = camObj.optFiniteDouble("targetX", 0.0),
                targetY = camObj.optFiniteDouble("targetY", 0.0),
                targetZ = camObj.optFiniteDouble("targetZ", 0.0),
                yawDeg = camObj.optFiniteFloat("yawDeg", 38.0f),
                pitchDeg = camObj.optFiniteFloat("pitchDeg", 26.0f),
                distance = camObj.optFiniteDouble("distance", 7.5),
                orthoScale = camObj.optFiniteDouble("orthoScale", 4.5),
                fovDeg = camObj.optFiniteFloat("fovDeg", 48.0f),
                projection = enumOrDefault(camObj.optString("projection"), ProjectionMode.PERSPECTIVE)
            )
        } else Camera3DState()

        val lwObj = obj.optJSONObject("largeWorld")
        val largeWorld = if (lwObj != null) {
            LargeWorldSettings(
                chunkSizeMeters = lwObj.optFiniteDouble("chunkSizeMeters", 256.0),
                floatingOriginEnabled = lwObj.optBoolean("floatingOriginEnabled", true),
                originRebaseThresholdMeters = lwObj.optFiniteDouble("originRebaseThresholdMeters", 512.0),
                frustumCullingEnabled = lwObj.optBoolean("frustumCullingEnabled", true),
                occlusionCullingEnabled = lwObj.optBoolean("occlusionCullingEnabled", true),
                lodEnabled = lwObj.optBoolean("lodEnabled", true),
                gpuInstancingEnabled = lwObj.optBoolean("gpuInstancingEnabled", true),
                customRenderDistanceMeters = if (lwObj.isNull("customRenderDistanceMeters")) null else lwObj.optFiniteDouble("customRenderDistanceMeters", 2000.0)
            )
        } else LargeWorldSettings()

        val envObj = obj.optJSONObject("environment")
        val environment = if (envObj != null) {
            Environment3DState(
                backgroundArgb = envObj.optLong("backgroundArgb", 0xFF303030),
                ambientStrength = envObj.optFiniteFloat("ambientStrength", 0.45f),
                renderQuality = envObj.optString("renderQuality", "Preview"),
                renderResolution = envObj.optString("renderResolution", "1920x1080"),
                renderSamples = envObj.optInt("renderSamples", 32),
                transparentBackground = envObj.optBoolean("transparentBackground", false)
            )
        } else Environment3DState()

        val matArr = obj.optJSONArray("materials") ?: JSONArray()
        val materials = (0 until matArr.length()).mapNotNull { i ->
            matArr.optJSONObject(i)?.let { m -> runCatching { decodeMaterialSlot(m, i) }.getOrNull() }
        }
        val texArr = obj.optJSONArray("textures")
        val textures = if (texArr != null) runCatching { decodeTexturesArray(texArr) }.getOrElse { emptyList() } else emptyList()
        val previewChannel = enumOrDefault(obj.optString("materialPreviewChannel"), MaterialPreviewChannel.COMBINED_PBR)

        val objArr = obj.optJSONArray("objects") ?: JSONArray()
        val objects = (0 until objArr.length()).mapNotNull { i ->
            objArr.optJSONObject(i)?.let { so -> runCatching { decodeSceneObject(so, i) }.getOrNull() }
        }

        val kfArr = obj.optJSONArray("keyframes") ?: JSONArray()
        val keyframes = (0 until kfArr.length()).mapNotNull { i ->
            val k = kfArr.optJSONObject(i) ?: return@mapNotNull null
            Keyframe3D(
                id = k.optString("id", "kf_$i"),
                objectId = k.optString("objectId", ""),
                frame = k.optInt("frame", 1),
                locX = k.optFiniteDouble("locX", 0.0),
                locY = k.optFiniteDouble("locY", 0.0),
                locZ = k.optFiniteDouble("locZ", 0.0),
                rotX = k.optFiniteFloat("rotX", 0.0f),
                rotY = k.optFiniteFloat("rotY", 0.0f),
                rotZ = k.optFiniteFloat("rotZ", 0.0f),
                scaleX = k.optFiniteDouble("scaleX", 1.0),
                scaleY = k.optFiniteDouble("scaleY", 1.0),
                scaleZ = k.optFiniteDouble("scaleZ", 1.0),
                interpolation = enumOrDefault(k.optString("interpolation"), KeyframeInterpolation.BEZIER)
            )
        }

        val clipsArr = obj.optJSONArray("clips") ?: JSONArray()
        val clips = (0 until clipsArr.length()).mapNotNull { i ->
            val c = clipsArr.optJSONObject(i) ?: return@mapNotNull null
            AnimationClip3D(
                id = c.optString("id", "clip_$i"),
                name = c.optString("name", "Action_${i + 1}"),
                startFrame = c.optInt("startFrame", 1),
                endFrame = c.optInt("endFrame", 120)
            )
        }.ifEmpty { listOf(AnimationClip3D("clip_1", "Action_01", 1, 120)) }

        val animClipsArr = obj.optJSONArray("animationClips")
        val animationClips = if (animClipsArr != null && animClipsArr.length() > 0) {
            (0 until animClipsArr.length()).mapNotNull { i ->
                animClipsArr.optJSONObject(i)?.let { c -> runCatching { AnimationJsonCodec.decodeClipData(c, i) }.getOrNull() }
            }.ifEmpty { clips.map { c -> AnimationClipData(c.id, c.name, c.startFrame, c.endFrame) } }
        } else {
            clips.map { c -> AnimationClipData(c.id, c.name, c.startFrame, c.endFrame) }
        }
        val poseLibrary = AnimationJsonCodec.decodePoseLibrary(obj.optJSONArray("poseLibrary"))
        val retargetProfiles = AnimationJsonCodec.decodeRetargetProfiles(obj.optJSONArray("retargetProfiles"))
        val mechanicalDrivers = AnimationJsonCodec.decodeMechanicalDrivers(obj.optJSONArray("mechanicalDrivers"))
        val stateMachine = AnimationJsonCodec.decodeStateMachine(obj.optJSONObject("stateMachine"))
        val animPreferences = AnimationJsonCodec.decodeAnimPreferences(obj.optJSONObject("animPreferences"))

        return Workspace3DDocument(
            objects = objects,
            materials = materials,
            keyframes = keyframes,
            clips = clips,
            activeClipId = obj.optString("activeClipId", clips.first().id),
            currentFrame = obj.optInt("currentFrame", 1),
            startFrame = obj.optInt("startFrame", 1),
            endFrame = obj.optInt("endFrame", 120),
            fps = obj.optInt("fps", 24),
            loopPlayback = obj.optBoolean("loopPlayback", true),
            displayMode = enumOrDefault(obj.optString("displayMode"), ViewportDisplayMode.SOLID),
            showGrid = obj.optBoolean("showGrid", true),
            showAxes = obj.optBoolean("showAxes", true),
            showNormals = obj.optBoolean("showNormals", false),
            pivotMode = enumOrDefault(obj.optString("pivotMode"), PivotMode.MEDIAN_POINT),
            snapMode = enumOrDefault(obj.optString("snapMode"), SnapMode.NONE),
            camera = camera,
            environment = environment,
            largeWorld = largeWorld,
            textures = textures,
            materialPreviewChannel = previewChannel,
            animationClips = animationClips,
            poseLibrary = poseLibrary,
            retargetProfiles = retargetProfiles,
            mechanicalDrivers = mechanicalDrivers,
            stateMachine = stateMachine,
            animPreferences = animPreferences
        )
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T {
        if (name.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    fun encodeSceneObjectJson(obj: SceneObject3D): String = encodeSceneObject(obj).toString()

    fun decodeSceneObjectJson(json: String): SceneObject3D = decodeSceneObject(JSONObject(json), 0)

    private fun encodeSceneObject(o: SceneObject3D): JSONObject = JSONObject().apply {
        put("id", o.id)
        put("name", o.name)
        put("kind", o.kind.name)
        put("primitiveType", o.primitiveType?.name ?: JSONObject.NULL)
        put("paramA", o.paramA.finiteD(1.0))
        put("paramB", o.paramB)
        put("collection", o.collection)
        put("parentId", o.parentId ?: JSONObject.NULL)
        put("isVisible", o.isVisible)
        put("isLocked", o.isLocked)
        put("materialId", o.materialId ?: JSONObject.NULL)
        if (o.materialIds.isNotEmpty()) {
            put("materialIds", JSONArray(o.materialIds))
        }
        o.faceMaterialIndices?.let { fmi ->
            put("faceMaterialIndicesB64", intArrayToBase64(fmi))
        }
        put("vertexOffsetScale", o.vertexOffsetScale.finiteD())
        put("taperFactor", o.taperFactor.finiteD())
        put("extraSubdivisions", o.extraSubdivisions)
        put("instanceCount", o.instanceCount)
        put("instanceSpacing", o.instanceSpacing.finite(4.0))
        put("lodBias", o.lodBias.finiteD(1.0))
        put("pivotX", o.pivotX.finiteD())
        put("pivotY", o.pivotY.finiteD())
        put("pivotZ", o.pivotZ.finiteD())
        put("isCompoundGroup", o.isCompoundGroup)
        if (o.joinedSourceSnapshots.isNotEmpty()) {
            put("joinedSourceSnapshots", JSONArray(o.joinedSourceSnapshots))
        }
        o.primitiveParams?.let { pp ->
            put("primitiveParams", JSONObject().apply {
                put("width", pp.width.finiteD(1.5))
                put("height", pp.height.finiteD(1.5))
                put("depth", pp.depth.finiteD(1.5))
                put("radius", pp.radius.finiteD(1.0))
                put("innerRadius", pp.innerRadius.finiteD(0.65))
                put("segments", pp.segments)
                put("rings", pp.rings)
                put("resolution", pp.resolution)
                put("subdivisions", pp.subdivisions)
                put("sides", pp.sides)
                if (pp.polygonPoints.isNotEmpty()) {
                    put("polygonPoints", JSONArray(pp.polygonPoints.map { it.finiteD() }))
                }
            })
        }
        o.curveData?.let { cd ->
            put("curveData", JSONObject().apply {
                put("splineType", cd.splineType.name)
                put("closed", cd.closed)
                put("resolution", cd.resolution)
                put("extrudeDepth", cd.extrudeDepth.finiteD())
                put("bevelRadius", cd.bevelRadius.finiteD(0.08))
                put("bevelResolution", cd.bevelResolution)
                put("points", JSONArray().apply {
                    cd.points.forEach { pt ->
                        put(JSONObject().apply {
                            put("x", pt.x.finiteD()); put("y", pt.y.finiteD()); put("z", pt.z.finiteD())
                            put("hInX", pt.handleInX.finiteD()); put("hInY", pt.handleInY.finiteD()); put("hInZ", pt.handleInZ.finiteD())
                            put("hOutX", pt.handleOutX.finiteD()); put("hOutY", pt.handleOutY.finiteD()); put("hOutZ", pt.handleOutZ.finiteD())
                            put("weight", pt.weight.finiteD(1.0))
                        })
                    }
                })
            })
        }
        put("transform", JSONObject().apply {
            put("locX", o.transform.locX.finite())
            put("locY", o.transform.locY.finite())
            put("locZ", o.transform.locZ.finite())
            put("rotX", o.transform.rotX.finiteD())
            put("rotY", o.transform.rotY.finiteD())
            put("rotZ", o.transform.rotZ.finiteD())
            put("scaleX", o.transform.scaleX.finite(1.0))
            put("scaleY", o.transform.scaleY.finite(1.0))
            put("scaleZ", o.transform.scaleZ.finite(1.0))
        })
        put("modifiers", JSONArray().apply {
            o.modifiers.forEach { mod ->
                put(JSONObject().apply {
                    put("id", mod.id)
                    put("type", mod.type.name)
                    put("enabled", mod.enabled)
                    put("paramInt", mod.paramInt)
                    put("paramFloat", mod.paramFloat.finiteD(0.25))
                    put("axis", mod.axis)
                    put("paramFloat2", mod.paramFloat2.finiteD())
                    put("paramInt2", mod.paramInt2)
                    put("targetObjectId", mod.targetObjectId ?: JSONObject.NULL)
                    put("mode", mod.mode)
                    put("subMode", mod.subMode)
                })
            }
        })
        o.lightProps?.let { lp ->
            put("lightProps", JSONObject().apply {
                put("lightType", lp.lightType.name)
                put("colorArgb", lp.colorArgb)
                put("intensity", lp.intensity.finiteD(1.5))
                put("sizeRadius", lp.sizeRadius.finiteD(0.5))
                put("spotAngleDeg", lp.spotAngleDeg.finiteD(45.0))
                put("castShadows", lp.castShadows)
            })
        }
        o.cameraProps?.let { cp ->
            put("cameraProps", JSONObject().apply {
                put("projection", cp.projection.name)
                put("focalLengthMm", cp.focalLengthMm.finiteD(35.0))
                put("fovDeg", cp.fovDeg.finiteD(50.0))
                put("clipNear", cp.clipNear.finiteD(0.1))
                put("clipFar", cp.clipFar.finiteD(50_000.0))
            })
        }
        o.customMesh?.let { cm ->
            put("customMesh", encodeCustomMesh(cm))
        }
        o.armatureData?.let { arm ->
            put("armatureData", encodeArmatureData(arm))
        }
        o.rigBinding?.let { rb ->
            put("rigBinding", encodeMeshRigBinding(rb))
        }
        o.uvData?.let { uv ->
            put("uvData", UVDataSerializer.encodeMeshUvData(uv))
        }
        if (o.shapeKeys.isNotEmpty()) {
            put("shapeKeys", AnimationJsonCodec.encodeShapeKeys(o.shapeKeys))
        }
    }

    private fun decodeSceneObject(o: JSONObject, index: Int): SceneObject3D {
        val tObj = o.optJSONObject("transform")
        val transform = if (tObj != null) {
            Transform3D(
                locX = tObj.optDouble("locX", 0.0),
                locY = tObj.optDouble("locY", 0.0),
                locZ = tObj.optDouble("locZ", 0.0),
                rotX = tObj.optDouble("rotX", 0.0).toFloat(),
                rotY = tObj.optDouble("rotY", 0.0).toFloat(),
                rotZ = tObj.optDouble("rotZ", 0.0).toFloat(),
                scaleX = tObj.optDouble("scaleX", 1.0),
                scaleY = tObj.optDouble("scaleY", 1.0),
                scaleZ = tObj.optDouble("scaleZ", 1.0)
            )
        } else Transform3D()

        val modArr = o.optJSONArray("modifiers") ?: JSONArray()
        val modifiers = List(modArr.length()) { mIdx ->
            val m = modArr.getJSONObject(mIdx)
            val tgtStr = m.optString("targetObjectId", "")
            Modifier3D(
                id = m.getString("id"),
                type = enumOrDefault(m.optString("type"), ModifierType.MIRROR),
                enabled = m.optBoolean("enabled", true),
                paramInt = m.optInt("paramInt", 2),
                paramFloat = m.optDouble("paramFloat", 0.25).toFloat(),
                axis = m.optString("axis", "X"),
                paramFloat2 = m.optDouble("paramFloat2", 0.0).toFloat(),
                paramInt2 = m.optInt("paramInt2", 1),
                targetObjectId = if (tgtStr.isNotEmpty() && tgtStr != "null") tgtStr else null,
                mode = m.optString("mode", ""),
                subMode = m.optString("subMode", "")
            )
        }

        val lpObj = o.optJSONObject("lightProps")
        val lightProps = lpObj?.let {
            LightProperties3D(
                lightType = enumOrDefault(it.optString("lightType"), LightType.POINT),
                colorArgb = it.optLong("colorArgb", 0xFFFFF7ED),
                intensity = it.optDouble("intensity", 1.5).toFloat(),
                sizeRadius = it.optDouble("sizeRadius", 0.5).toFloat(),
                spotAngleDeg = it.optDouble("spotAngleDeg", 45.0).toFloat(),
                castShadows = it.optBoolean("castShadows", true)
            )
        }

        val cpObj = o.optJSONObject("cameraProps")
        val cameraProps = cpObj?.let {
            CameraObjectProperties3D(
                projection = enumOrDefault(it.optString("projection"), ProjectionMode.PERSPECTIVE),
                focalLengthMm = it.optDouble("focalLengthMm", 35.0).toFloat(),
                fovDeg = it.optDouble("fovDeg", 50.0).toFloat(),
                clipNear = it.optDouble("clipNear", 0.1).toFloat(),
                clipFar = it.optDouble("clipFar", 50_000.0).toFloat()
            )
        }

        val ppObj = o.optJSONObject("primitiveParams")
        val primitiveParams = ppObj?.let { pp ->
            val ptsArr = pp.optJSONArray("polygonPoints")
            val polyPts = if (ptsArr != null) List(ptsArr.length()) { k -> ptsArr.optDouble(k, 0.0).toFloat() } else emptyList()
            PrimitiveParams(
                width = pp.optDouble("width", 1.5).toFloat(),
                height = pp.optDouble("height", 1.5).toFloat(),
                depth = pp.optDouble("depth", 1.5).toFloat(),
                radius = pp.optDouble("radius", 1.0).toFloat(),
                innerRadius = pp.optDouble("innerRadius", 0.65).toFloat(),
                segments = pp.optInt("segments", 20),
                rings = pp.optInt("rings", 12),
                resolution = pp.optInt("resolution", 4),
                subdivisions = pp.optInt("subdivisions", 1),
                sides = pp.optInt("sides", 6),
                polygonPoints = polyPts
            )
        }

        val cdObj = o.optJSONObject("curveData")
        val curveData = cdObj?.let { cd ->
            val ptsArr = cd.optJSONArray("points") ?: JSONArray()
            val pts = List(ptsArr.length()) { k ->
                val p = ptsArr.getJSONObject(k)
                val px = p.optDouble("x", 0.0).toFloat()
                val py = p.optDouble("y", 0.0).toFloat()
                val pz = p.optDouble("z", 0.0).toFloat()
                CurveControlPoint(
                    x = px, y = py, z = pz,
                    handleInX = p.optDouble("hInX", px - 0.35).toFloat(),
                    handleInY = p.optDouble("hInY", py.toDouble()).toFloat(),
                    handleInZ = p.optDouble("hInZ", pz.toDouble()).toFloat(),
                    handleOutX = p.optDouble("hOutX", px + 0.35).toFloat(),
                    handleOutY = p.optDouble("hOutY", py.toDouble()).toFloat(),
                    handleOutZ = p.optDouble("hOutZ", pz.toDouble()).toFloat(),
                    weight = p.optDouble("weight", 1.0).toFloat()
                )
            }
            CurveData(
                splineType = enumOrDefault(cd.optString("splineType"), CurveSplineType.BEZIER),
                points = pts,
                closed = cd.optBoolean("closed", false),
                resolution = cd.optInt("resolution", 12),
                extrudeDepth = cd.optDouble("extrudeDepth", 0.0).toFloat(),
                bevelRadius = cd.optDouble("bevelRadius", 0.08).toFloat(),
                bevelResolution = cd.optInt("bevelResolution", 6)
            )
        }

        val snapArr = o.optJSONArray("joinedSourceSnapshots")
        val joinedSnapshots = if (snapArr != null) List(snapArr.length()) { idx -> snapArr.optString(idx) } else emptyList()

        val primName = o.optString("primitiveType", "")
        val parentStr = o.optString("parentId", "")
        val matStr = o.optString("materialId", "")
        val customMesh = o.optJSONObject("customMesh")?.let { decodeCustomMesh(it) }
        val armatureData = o.optJSONObject("armatureData")?.let { decodeArmatureData(it) }
        val rigBinding = o.optJSONObject("rigBinding")?.let { decodeMeshRigBinding(it) }
        val uvData = o.optJSONObject("uvData")?.let { UVDataSerializer.decodeMeshUvData(it) }
        return SceneObject3D(
            id = o.getString("id"),
            name = o.optString("name", "Object ${index + 1}"),
            kind = enumOrDefault(o.optString("kind"), ObjectKind3D.MESH),
            primitiveType = if (primName.isNotEmpty() && primName != "null") runCatching { PrimitiveType.valueOf(primName) }.getOrNull() else null,
            paramA = o.optDouble("paramA", 1.0).toFloat(),
            paramB = o.optInt("paramB", 16),
            collection = o.optString("collection", "Scene Collection"),
            parentId = if (parentStr.isNotEmpty() && parentStr != "null") parentStr else null,
            isVisible = o.optBoolean("isVisible", true),
            isLocked = o.optBoolean("isLocked", false),
            transform = transform,
            materialId = if (matStr.isNotEmpty() && matStr != "null") matStr else null,
            modifiers = modifiers,
            lightProps = lightProps,
            cameraProps = cameraProps,
            vertexOffsetScale = o.optDouble("vertexOffsetScale", 0.0).toFloat(),
            taperFactor = o.optDouble("taperFactor", 0.0).toFloat(),
            extraSubdivisions = o.optInt("extraSubdivisions", 0),
            instanceCount = o.optInt("instanceCount", 1),
            instanceSpacing = o.optDouble("instanceSpacing", 4.0),
            lodBias = o.optDouble("lodBias", 1.0).toFloat(),
            customMesh = customMesh,
            primitiveParams = primitiveParams,
            curveData = curveData,
            pivotX = o.optDouble("pivotX", 0.0).toFloat(),
            pivotY = o.optDouble("pivotY", 0.0).toFloat(),
            pivotZ = o.optDouble("pivotZ", 0.0).toFloat(),
            isCompoundGroup = o.optBoolean("isCompoundGroup", false),
            joinedSourceSnapshots = joinedSnapshots,
            armatureData = armatureData,
            rigBinding = rigBinding,
            uvData = uvData,
            materialIds = run {
                val mArr = o.optJSONArray("materialIds")
                if (mArr != null) List(mArr.length()) { k -> mArr.optString(k) }.filter { it.isNotEmpty() }
                else if (matStr.isNotEmpty() && matStr != "null") listOf(matStr) else emptyList()
            },
            faceMaterialIndices = o.optString("faceMaterialIndicesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToIntArray(it) },
            shapeKeys = AnimationJsonCodec.decodeShapeKeys(o.optJSONArray("shapeKeys"))
        )
    }

    private fun encodeCustomMesh(cm: CustomMeshData): JSONObject = JSONObject().apply {
        put("meshId", cm.meshId)
        put("geometryRevision", cm.geometryRevision)
        put("doubleSided", cm.doubleSided)
        put("sourceSummary", cm.sourceSummary)
        put("symmetryAxis", cm.symmetryAxis)
        put("symmetryScore", cm.symmetryScore.finiteD(1.0))
        put("verticesB64", floatArrayToBase64(cm.vertices))
        put("normalsB64", floatArrayToBase64(cm.normals))
        put("triangleIndicesB64", shortArrayToBase64(cm.triangleIndices))
        put("wireIndicesB64", shortArrayToBase64(cm.wireIndices))
        cm.vertexColors?.let { put("vertexColorsB64", floatArrayToBase64(it)) }
        cm.uvs?.let { put("uvsB64", floatArrayToBase64(it)) }
        cm.polyCounts?.let { put("polyCountsB64", intArrayToBase64(it)) }
        cm.polyIndices?.let { put("polyIndicesB64", intArrayToBase64(it)) }
        cm.creaseEdges?.let { put("creaseEdgesB64", longArrayToBase64(it)) }
        cm.creaseWeights?.let { put("creaseWeightsB64", floatArrayToBase64(it)) }
        cm.vertexCreases?.let { put("vertexCreasesB64", floatArrayToBase64(it)) }
        cm.sculptMask?.let { put("sculptMaskB64", floatArrayToBase64(it)) }
    }

    private fun decodeCustomMesh(obj: JSONObject): CustomMeshData? {
        val verts = base64ToFloatArray(obj.optString("verticesB64", ""))
        val tris = base64ToShortArray(obj.optString("triangleIndicesB64", ""))
        if (verts.isEmpty() || tris.isEmpty()) return null
        val norms = base64ToFloatArray(obj.optString("normalsB64", ""))
        val wires = base64ToShortArray(obj.optString("wireIndicesB64", ""))
        val colors = obj.optString("vertexColorsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        val uvs = obj.optString("uvsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        val polyCounts = obj.optString("polyCountsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToIntArray(it) }
        val polyIndices = obj.optString("polyIndicesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToIntArray(it) }
        val creaseEdges = obj.optString("creaseEdgesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToLongArray(it) }
        val creaseWeights = obj.optString("creaseWeightsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        val vertexCreases = obj.optString("vertexCreasesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        val sculptMask = obj.optString("sculptMaskB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        return CustomMeshData(
            meshId = obj.optString("meshId", "cm_decoded"),
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexColors = colors?.takeIf { it.size == verts.size },
            doubleSided = obj.optBoolean("doubleSided", false),
            sourceSummary = obj.optString("sourceSummary", ""),
            symmetryAxis = obj.optString("symmetryAxis", "X"),
            symmetryScore = obj.optFiniteFloat("symmetryScore", 1.0f),
            uvs = uvs?.takeIf { it.size == (verts.size / 3) * 2 },
            polyCounts = polyCounts,
            polyIndices = polyIndices,
            creaseEdges = creaseEdges,
            creaseWeights = creaseWeights,
            vertexCreases = vertexCreases,
            sculptMask = sculptMask?.takeIf { it.size == verts.size / 3 },
            geometryRevision = obj.optLong("geometryRevision", 0L)
        )
    }

    private fun floatArrayToBase64(arr: FloatArray): String {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(arr)
        return Base64.getEncoder().encodeToString(bb.array())
    }

    private fun base64ToFloatArray(b64: String): FloatArray = runCatching {
        if (b64.isEmpty()) return@runCatching FloatArray(0)
        val bytes = Base64.getDecoder().decode(b64)
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val out = FloatArray(fb.remaining())
        fb.get(out)
        out
    }.getOrDefault(FloatArray(0))

    private fun shortArrayToBase64(arr: ShortArray): String {
        val bb = ByteBuffer.allocate(arr.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(arr)
        return Base64.getEncoder().encodeToString(bb.array())
    }

    private fun base64ToShortArray(b64: String): ShortArray = runCatching {
        if (b64.isEmpty()) return@runCatching ShortArray(0)
        val bytes = Base64.getDecoder().decode(b64)
        val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val out = ShortArray(sb.remaining())
        sb.get(out)
        out
    }.getOrDefault(ShortArray(0))

    private fun intArrayToBase64(arr: IntArray): String {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asIntBuffer().put(arr)
        return Base64.getEncoder().encodeToString(bb.array())
    }

    private fun base64ToIntArray(b64: String): IntArray = runCatching {
        if (b64.isEmpty()) return@runCatching IntArray(0)
        val bytes = Base64.getDecoder().decode(b64)
        val ib = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val out = IntArray(ib.remaining())
        ib.get(out)
        out
    }.getOrDefault(IntArray(0))

    private fun longArrayToBase64(arr: LongArray): String {
        val bb = ByteBuffer.allocate(arr.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        bb.asLongBuffer().put(arr)
        return Base64.getEncoder().encodeToString(bb.array())
    }

    private fun base64ToLongArray(b64: String): LongArray = runCatching {
        if (b64.isEmpty()) return@runCatching LongArray(0)
        val bytes = Base64.getDecoder().decode(b64)
        val lb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
        val out = LongArray(lb.remaining())
        lb.get(out)
        out
    }.getOrDefault(LongArray(0))

    private fun deflateBytesToBase64(raw: ByteArray): String {
        val deflater = Deflater(Deflater.BEST_SPEED)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream(raw.size / 2 + 32)
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n) else break
        }
        deflater.end()
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private fun inflateBase64ToBytes(b64: String): ByteArray {
        if (b64.isEmpty()) return ByteArray(0)
        val compressed = Base64.getDecoder().decode(b64)
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(compressed.size * 2)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) out.write(buf, 0, n) else if (inflater.needsInput() || inflater.needsDictionary()) break
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun deflateIntArrayToBase64(arr: IntArray): String {
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asIntBuffer().put(arr)
        return deflateBytesToBase64(bb.array())
    }

    private fun inflateBase64ToIntArray(b64: String): IntArray {
        if (b64.isEmpty()) return IntArray(0)
        val raw = inflateBase64ToBytes(b64)
        val ib = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val out = IntArray(ib.remaining())
        ib.get(out)
        return out
    }

    private fun encodeArmatureData(arm: ArmatureData): JSONObject = JSONObject().apply {
        put("profile", arm.profile.name)
        put("activeBoneId", arm.activeBoneId ?: JSONObject.NULL)
        put("selectedBoneIds", JSONArray(arm.selectedBoneIds.toList()))
        put("displayStyle", arm.displayStyle.name)
        put("showBoneNames", arm.showBoneNames)
        put("showBoneAxes", arm.showBoneAxes)
        put("showRelationshipLines", arm.showRelationshipLines)
        put("showControlHandles", arm.showControlHandles)
        put("xRayBones", arm.xRayBones)
        put("mirrorEditX", arm.mirrorEditX)
        put("autoAlignRoll", arm.autoAlignRoll)
        put("snapBonesToSurface", arm.snapBonesToSurface)
        put("collections", JSONArray(arm.collections))
        put("targetMeshIds", JSONArray(arm.targetMeshIds))
        put("isPoseTesting", arm.isPoseTesting)
        put("bones", JSONArray().apply { arm.bones.forEach { put(encodeBone3D(it)) } })
        arm.generationReport?.let { rep ->
            put("generationReport", JSONObject().apply {
                put("profile", rep.profile.name)
                put("confidence", rep.confidence.finiteD(0.85))
                put("symmetryScore", rep.symmetryScore.finiteD(0.95))
                put("detectedLandmarks", JSONArray(rep.detectedLandmarks))
                put("uncertainRegions", JSONArray(rep.uncertainRegions))
                put("warnings", JSONArray(rep.warnings))
                put("flaggedBoneIds", JSONArray(rep.flaggedBoneIds))
                put("suggestedCorrections", JSONArray(rep.suggestedCorrections))
            })
        }
    }

    private fun decodeArmatureData(obj: JSONObject): ArmatureData {
        val bonesArr = obj.optJSONArray("bones") ?: JSONArray()
        val bones = (0 until bonesArr.length()).mapNotNull { i ->
            bonesArr.optJSONObject(i)?.let { b -> runCatching { decodeBone3D(b) }.getOrNull() }
        }
        val selArr = obj.optJSONArray("selectedBoneIds") ?: JSONArray()
        val selected = (0 until selArr.length()).map { selArr.optString(it) }.filter { it.isNotEmpty() }.toSet()
        val colArr = obj.optJSONArray("collections")
        val collections = if (colArr != null) (0 until colArr.length()).map { colArr.optString(it) }
        else listOf("Main Bones", "Limbs IK", "Face", "Twist & Helper", "Mechanical")
        val tgtArr = obj.optJSONArray("targetMeshIds") ?: JSONArray()
        val targets = (0 until tgtArr.length()).map { tgtArr.optString(it) }
        val repObj = obj.optJSONObject("generationReport")
        val report = repObj?.let { r ->
            fun arrList(k: String): List<String> {
                val a = r.optJSONArray(k) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            SkeletonGenerationReport(
                profile = enumOrDefault(r.optString("profile"), SkeletonProfile.HUMAN),
                confidence = r.optFiniteFloat("confidence", 0.85f),
                symmetryScore = r.optFiniteFloat("symmetryScore", 0.95f),
                detectedLandmarks = arrList("detectedLandmarks"),
                uncertainRegions = arrList("uncertainRegions"),
                warnings = arrList("warnings"),
                flaggedBoneIds = arrList("flaggedBoneIds"),
                suggestedCorrections = arrList("suggestedCorrections")
            )
        }
        val activeStr = obj.optString("activeBoneId", "")
        return ArmatureData(
            profile = enumOrDefault(obj.optString("profile"), SkeletonProfile.HUMAN),
            bones = bones,
            activeBoneId = if (activeStr.isNotEmpty() && activeStr != "null") activeStr else null,
            selectedBoneIds = selected,
            displayStyle = enumOrDefault(obj.optString("displayStyle"), BoneDisplayStyle.OCTAHEDRAL),
            showBoneNames = obj.optBoolean("showBoneNames", true),
            showBoneAxes = obj.optBoolean("showBoneAxes", false),
            showRelationshipLines = obj.optBoolean("showRelationshipLines", true),
            showControlHandles = obj.optBoolean("showControlHandles", true),
            xRayBones = obj.optBoolean("xRayBones", true),
            mirrorEditX = obj.optBoolean("mirrorEditX", true),
            autoAlignRoll = obj.optBoolean("autoAlignRoll", true),
            snapBonesToSurface = obj.optBoolean("snapBonesToSurface", false),
            collections = collections,
            generationReport = report,
            targetMeshIds = targets,
            isPoseTesting = obj.optBoolean("isPoseTesting", false)
        )
    }

    private fun encodeBone3D(b: Bone3D): JSONObject = JSONObject().apply {
        put("id", b.id)
        put("name", b.name)
        put("parentId", b.parentId ?: JSONObject.NULL)
        put("connectedToParent", b.connectedToParent)
        put("headX", b.headX.finiteD()); put("headY", b.headY.finiteD()); put("headZ", b.headZ.finiteD())
        put("tailX", b.tailX.finiteD()); put("tailY", b.tailY.finiteD(0.5)); put("tailZ", b.tailZ.finiteD())
        put("rollDeg", b.rollDeg.finiteD())
        put("poseLocX", b.poseLocX.finiteD()); put("poseLocY", b.poseLocY.finiteD()); put("poseLocZ", b.poseLocZ.finiteD())
        put("poseRotX", b.poseRotX.finiteD()); put("poseRotY", b.poseRotY.finiteD()); put("poseRotZ", b.poseRotZ.finiteD())
        put("poseScaleX", b.poseScaleX.finiteD(1.0)); put("poseScaleY", b.poseScaleY.finiteD(1.0)); put("poseScaleZ", b.poseScaleZ.finiteD(1.0))
        put("isDeformBone", b.isDeformBone)
        put("isControlBone", b.isControlBone)
        put("useIk", b.useIk)
        put("ikTargetBoneId", b.ikTargetBoneId ?: JSONObject.NULL)
        put("ikPoleBoneId", b.ikPoleBoneId ?: JSONObject.NULL)
        put("ikChainLength", b.ikChainLength)
        put("ikIterations", b.ikIterations)
        put("ikFkBlend", b.ikFkBlend.finiteD(1.0))
        put("envelopeRadius", b.envelopeRadius.finiteD(0.22))
        put("weightMultiplier", b.weightMultiplier.finiteD(1.0))
        put("twistFactor", b.twistFactor.finiteD())
        put("isTwistBone", b.isTwistBone)
        put("bendySegments", b.bendySegments)
        put("mechanicalJoint", b.mechanicalJoint.name)
        put("collection", b.collection)
        put("mirrorBoneId", b.mirrorBoneId ?: JSONObject.NULL)
        put("isVisible", b.isVisible)
        put("isLocked", b.isLocked)
        put("isIsolated", b.isIsolated)
        put("controlShape", b.controlShape.name)
        put("controlSize", b.controlSize.finiteD(0.14))
        put("colorArgb", b.colorArgb)
        put("rotationLimits", JSONObject().apply {
            put("enabledX", b.rotationLimits.enabledX)
            put("enabledY", b.rotationLimits.enabledY)
            put("enabledZ", b.rotationLimits.enabledZ)
            put("minDegX", b.rotationLimits.minDegX.finiteD(-160.0))
            put("maxDegX", b.rotationLimits.maxDegX.finiteD(160.0))
            put("minDegY", b.rotationLimits.minDegY.finiteD(-120.0))
            put("maxDegY", b.rotationLimits.maxDegY.finiteD(120.0))
            put("minDegZ", b.rotationLimits.minDegZ.finiteD(-160.0))
            put("maxDegZ", b.rotationLimits.maxDegZ.finiteD(160.0))
        })
        put("constraints", JSONArray().apply {
            b.constraints.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("type", c.type.name)
                    put("enabled", c.enabled)
                    put("targetArmatureId", c.targetArmatureId ?: JSONObject.NULL)
                    put("targetBoneId", c.targetBoneId ?: JSONObject.NULL)
                    put("poleBoneId", c.poleBoneId ?: JSONObject.NULL)
                    put("chainLength", c.chainLength)
                    put("influence", c.influence.finiteD(1.0))
                    put("minX", c.minX.finiteD(-180.0)); put("minY", c.minY.finiteD(-180.0)); put("minZ", c.minZ.finiteD(-180.0))
                    put("maxX", c.maxX.finiteD(180.0)); put("maxY", c.maxY.finiteD(180.0)); put("maxZ", c.maxZ.finiteD(180.0))
                    put("offsetX", c.offsetX.finiteD()); put("offsetY", c.offsetY.finiteD()); put("offsetZ", c.offsetZ.finiteD())
                    put("trackAxis", c.trackAxis)
                })
            }
        })
    }

    private fun decodeBone3D(o: JSONObject): Bone3D {
        fun optNullable(key: String): String? {
            val s = o.optString(key, "")
            return if (s.isNotEmpty() && s != "null") s else null
        }
        val limObj = o.optJSONObject("rotationLimits")
        val limits = limObj?.let { l ->
            BoneRotationLimits(
                enabledX = l.optBoolean("enabledX", false),
                enabledY = l.optBoolean("enabledY", false),
                enabledZ = l.optBoolean("enabledZ", false),
                minDegX = l.optDouble("minDegX", -160.0).toFloat(),
                maxDegX = l.optDouble("maxDegX", 160.0).toFloat(),
                minDegY = l.optDouble("minDegY", -120.0).toFloat(),
                maxDegY = l.optDouble("maxDegY", 120.0).toFloat(),
                minDegZ = l.optDouble("minDegZ", -160.0).toFloat(),
                maxDegZ = l.optDouble("maxDegZ", 160.0).toFloat()
            )
        } ?: BoneRotationLimits()
        val cArr = o.optJSONArray("constraints") ?: JSONArray()
        val constraints = List(cArr.length()) { i ->
            val c = cArr.getJSONObject(i)
            fun cNullable(k: String): String? {
                val s = c.optString(k, "")
                return if (s.isNotEmpty() && s != "null") s else null
            }
            BoneConstraint3D(
                id = c.optString("id", "c_$i"),
                type = enumOrDefault(c.optString("type"), BoneConstraintType.COPY_ROTATION),
                enabled = c.optBoolean("enabled", true),
                targetArmatureId = cNullable("targetArmatureId"),
                targetBoneId = cNullable("targetBoneId"),
                poleBoneId = cNullable("poleBoneId"),
                chainLength = c.optInt("chainLength", 2),
                influence = c.optDouble("influence", 1.0).toFloat(),
                minX = c.optDouble("minX", -180.0).toFloat(),
                minY = c.optDouble("minY", -180.0).toFloat(),
                minZ = c.optDouble("minZ", -180.0).toFloat(),
                maxX = c.optDouble("maxX", 180.0).toFloat(),
                maxY = c.optDouble("maxY", 180.0).toFloat(),
                maxZ = c.optDouble("maxZ", 180.0).toFloat(),
                offsetX = c.optDouble("offsetX", 0.0).toFloat(),
                offsetY = c.optDouble("offsetY", 0.0).toFloat(),
                offsetZ = c.optDouble("offsetZ", 0.0).toFloat(),
                trackAxis = c.optString("trackAxis", "Z")
            )
        }
        return Bone3D(
            id = o.getString("id"),
            name = o.optString("name", "Bone"),
            parentId = optNullable("parentId"),
            connectedToParent = o.optBoolean("connectedToParent", true),
            headX = o.optDouble("headX", 0.0).toFloat(),
            headY = o.optDouble("headY", 0.0).toFloat(),
            headZ = o.optDouble("headZ", 0.0).toFloat(),
            tailX = o.optDouble("tailX", 0.0).toFloat(),
            tailY = o.optDouble("tailY", 0.5).toFloat(),
            tailZ = o.optDouble("tailZ", 0.0).toFloat(),
            rollDeg = o.optDouble("rollDeg", 0.0).toFloat(),
            poseLocX = o.optDouble("poseLocX", 0.0).toFloat(),
            poseLocY = o.optDouble("poseLocY", 0.0).toFloat(),
            poseLocZ = o.optDouble("poseLocZ", 0.0).toFloat(),
            poseRotX = o.optDouble("poseRotX", 0.0).toFloat(),
            poseRotY = o.optDouble("poseRotY", 0.0).toFloat(),
            poseRotZ = o.optDouble("poseRotZ", 0.0).toFloat(),
            poseScaleX = o.optDouble("poseScaleX", 1.0).toFloat(),
            poseScaleY = o.optDouble("poseScaleY", 1.0).toFloat(),
            poseScaleZ = o.optDouble("poseScaleZ", 1.0).toFloat(),
            isDeformBone = o.optBoolean("isDeformBone", true),
            isControlBone = o.optBoolean("isControlBone", false),
            useIk = o.optBoolean("useIk", false),
            ikTargetBoneId = optNullable("ikTargetBoneId"),
            ikPoleBoneId = optNullable("ikPoleBoneId"),
            ikChainLength = o.optInt("ikChainLength", 2),
            ikIterations = o.optInt("ikIterations", 12),
            ikFkBlend = o.optDouble("ikFkBlend", 1.0).toFloat(),
            envelopeRadius = o.optDouble("envelopeRadius", 0.22).toFloat(),
            weightMultiplier = o.optDouble("weightMultiplier", 1.0).toFloat(),
            twistFactor = o.optDouble("twistFactor", 0.0).toFloat(),
            isTwistBone = o.optBoolean("isTwistBone", false),
            bendySegments = o.optInt("bendySegments", 1),
            mechanicalJoint = enumOrDefault(o.optString("mechanicalJoint"), MechanicalJointType.NONE),
            collection = o.optString("collection", "Main Bones"),
            mirrorBoneId = optNullable("mirrorBoneId"),
            isVisible = o.optBoolean("isVisible", true),
            isLocked = o.optBoolean("isLocked", false),
            isIsolated = o.optBoolean("isIsolated", false),
            controlShape = enumOrDefault(o.optString("controlShape"), ControlShapeType.NONE),
            controlSize = o.optDouble("controlSize", 0.14).toFloat(),
            colorArgb = o.optLong("colorArgb", 0xFF38BDF8L),
            rotationLimits = limits,
            constraints = constraints
        )
    }

    private fun encodeMeshRigBinding(rb: MeshRigBinding): JSONObject = JSONObject().apply {
        put("armatureObjectId", rb.armatureObjectId)
        put("workflowMode", rb.workflowMode.name)
        put("skinningMethod", rb.skinningMethod.name)
        put("rigidAttachedBoneId", rb.rigidAttachedBoneId ?: JSONObject.NULL)
        put("maxInfluencesPerVertex", rb.maxInfluencesPerVertex)
        put("weightThreshold", rb.weightThreshold.finiteD(0.001))
        put("preserveVolume", rb.preserveVolume)
        put("isBound", rb.isBound)
        rb.restVertices?.let { put("restVerticesB64", floatArrayToBase64(it)) }
        rb.restNormals?.let { put("restNormalsB64", floatArrayToBase64(it)) }
        put("vertexGroups", JSONArray().apply {
            rb.vertexGroups.forEach { vg ->
                put(JSONObject().apply {
                    put("boneId", vg.boneId)
                    put("boneName", vg.boneName)
                    put("locked", vg.locked)
                    val sorted = vg.weights.entries.sortedBy { it.key }
                    val idxArr = IntArray(sorted.size) { sorted[it].key }
                    val wArr = FloatArray(sorted.size) { sorted[it].value }
                    put("indicesB64", intArrayToBase64(idxArr))
                    put("weightsB64", floatArrayToBase64(wArr))
                })
            }
        })
    }

    private fun decodeMeshRigBinding(o: JSONObject): MeshRigBinding {
        val rigidStr = o.optString("rigidAttachedBoneId", "")
        val vgArr = o.optJSONArray("vertexGroups") ?: JSONArray()
        val groups = List(vgArr.length()) { i ->
            val vg = vgArr.getJSONObject(i)
            val idxArr = vg.optString("indicesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToIntArray(it) } ?: IntArray(0)
            val wArr = vg.optString("weightsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) } ?: FloatArray(0)
            val map = LinkedHashMap<Int, Float>(idxArr.size)
            for (k in 0 until minOf(idxArr.size, wArr.size)) {
                map[idxArr[k]] = wArr[k]
            }
            VertexGroup3D(
                boneId = vg.getString("boneId"),
                boneName = vg.optString("boneName", "Bone"),
                locked = vg.optBoolean("locked", false),
                weights = map
            )
        }
        val rv = o.optString("restVerticesB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        val rn = o.optString("restNormalsB64", "").takeIf { it.isNotEmpty() }?.let { base64ToFloatArray(it) }
        return MeshRigBinding(
            armatureObjectId = o.optString("armatureObjectId", ""),
            workflowMode = enumOrDefault(o.optString("workflowMode"), RigWorkflowMode.AUTOMATIC),
            skinningMethod = enumOrDefault(o.optString("skinningMethod"), SkinningMethod.LINEAR_BLEND),
            rigidAttachedBoneId = if (rigidStr.isNotEmpty() && rigidStr != "null") rigidStr else null,
            maxInfluencesPerVertex = o.optInt("maxInfluencesPerVertex", 4),
            weightThreshold = o.optDouble("weightThreshold", 0.001).toFloat(),
            preserveVolume = o.optBoolean("preserveVolume", true),
            isBound = o.optBoolean("isBound", true),
            vertexGroups = groups,
            restVertices = rv,
            restNormals = rn
        )
    }

    fun encodeSkeletonTemplateJson(template: SkeletonTemplate): String = JSONObject().apply {
        put("id", template.id)
        put("name", template.name)
        put("profile", template.profile.name)
        put("description", template.description)
        put("isBuiltIn", template.isBuiltIn)
        put("bones", JSONArray().apply { template.bones.forEach { put(encodeBone3D(it)) } })
    }.toString()

    fun decodeSkeletonTemplateJson(json: String): SkeletonTemplate? = runCatching {
        val obj = JSONObject(json)
        val bArr = obj.optJSONArray("bones") ?: JSONArray()
        SkeletonTemplate(
            id = obj.getString("id"),
            name = obj.optString("name", "Custom Template"),
            profile = enumOrDefault(obj.optString("profile"), SkeletonProfile.CUSTOM),
            description = obj.optString("description", ""),
            isBuiltIn = obj.optBoolean("isBuiltIn", false),
            bones = List(bArr.length()) { decodeBone3D(bArr.getJSONObject(it)) }
        )
    }.getOrNull()

    fun encodeMaterialSlot(m: MaterialSlot3D): JSONObject = JSONObject().apply {
        put("id", m.id)
        put("name", m.name)
        put("baseColorArgb", m.baseColorArgb)
        put("alpha", m.alpha.finiteD(1.0))
        put("metallic", m.metallic.finiteD(0.1))
        put("roughness", m.roughness.finiteD(0.55))
        put("specular", m.specular.finiteD(0.5))
        put("emissionArgb", m.emissionArgb)
        put("emissionStrength", m.emissionStrength.finiteD())
        put("normalMapLabel", m.normalMapLabel)
        put("textureResolution", m.textureResolution)
        put("uvChannel", m.uvChannel)
        put("workflow", m.workflow.name)
        put("specularTintArgb", m.specularTintArgb)
        put("glossiness", m.glossiness.finiteD(0.45))
        put("ior", m.ior.finiteD(1.5))
        put("transmission", m.transmission.finiteD())
        put("clearcoat", m.clearcoat.finiteD())
        put("clearcoatRoughness", m.clearcoatRoughness.finiteD(0.1))
        put("sheen", m.sheen.finiteD())
        put("sheenTintArgb", m.sheenTintArgb)
        put("sheenRoughness", m.sheenRoughness.finiteD(0.5))
        put("aoStrength", m.aoStrength.finiteD(1.0))
        put("normalScale", m.normalScale.finiteD(1.0))
        put("heightScale", m.heightScale.finiteD(0.05))
        put("displacementStrength", m.displacementStrength.finiteD())
        put("doubleSided", m.doubleSided)
        put("alphaMode", m.alphaMode.name)
        put("alphaCutoff", m.alphaCutoff.finiteD(0.5))
        put("useShaderGraph", m.useShaderGraph)
        m.presetId?.let { put("presetId", it) }
        put("category", m.category.name)
        put("uvTransform", JSONObject().apply {
            put("offsetU", m.uvTransform.offsetU.finiteD())
            put("offsetV", m.uvTransform.offsetV.finiteD())
            put("scaleU", m.uvTransform.scaleU.finiteD(1.0))
            put("scaleV", m.uvTransform.scaleV.finiteD(1.0))
            put("rotationDeg", m.uvTransform.rotationDeg.finiteD())
            put("tilingEnabled", m.uvTransform.tilingEnabled)
            put("wrapMode", m.uvTransform.wrapMode.name)
            put("filterMode", m.uvTransform.filterMode.name)
            put("uvChannelIndex", m.uvTransform.uvChannelIndex)
        })
        if (m.textureBindings.isNotEmpty()) {
            put("textureBindings", JSONArray().apply {
                m.textureBindings.values.forEach { b ->
                    put(JSONObject().apply {
                        put("channel", b.channel.name)
                        put("textureId", b.textureId)
                        put("strength", b.strength.finiteD(1.0))
                        put("uvChannelIndex", b.uvChannelIndex)
                        put("colorSpace", b.colorSpace.name)
                    })
                }
            })
        }
        if (m.materialLayers.isNotEmpty()) {
            put("materialLayers", JSONArray().apply {
                m.materialLayers.forEach { l ->
                    put(JSONObject().apply {
                        put("id", l.id)
                        put("name", l.name)
                        put("enabled", l.enabled)
                        put("blendMode", l.blendMode.name)
                        put("opacity", l.opacity.finiteD(0.75))
                        put("baseColorArgb", l.baseColorArgb)
                        put("metallic", l.metallic.finiteD(0.2))
                        put("roughness", l.roughness.finiteD(0.65))
                        put("normalStrength", l.normalStrength.finiteD(1.0))
                        l.maskTextureId?.let { put("maskTextureId", it) }
                        put("heightThreshold", l.heightThreshold.finiteD(0.5))
                        put("heightContrast", l.heightContrast.finiteD(0.3))
                        put("proceduralMaskSeed", l.proceduralMaskSeed)
                    })
                }
            })
        }
        m.shaderGraph?.let { graph ->
            put("shaderGraphJson", ShaderNodeEngine.encodeGraphJson(graph))
        }
    }

    fun decodeMaterialSlot(m: JSONObject, index: Int): MaterialSlot3D {
        val uvtObj = m.optJSONObject("uvTransform")
        val uvTransform = if (uvtObj != null) {
            TextureUvTransform(
                offsetU = uvtObj.optDouble("offsetU", 0.0).toFloat(),
                offsetV = uvtObj.optDouble("offsetV", 0.0).toFloat(),
                scaleU = uvtObj.optDouble("scaleU", 1.0).toFloat(),
                scaleV = uvtObj.optDouble("scaleV", 1.0).toFloat(),
                rotationDeg = uvtObj.optDouble("rotationDeg", 0.0).toFloat(),
                tilingEnabled = uvtObj.optBoolean("tilingEnabled", true),
                wrapMode = enumOrDefault(uvtObj.optString("wrapMode"), TextureWrapMode.REPEAT),
                filterMode = enumOrDefault(uvtObj.optString("filterMode"), TextureFilterMode.TRILINEAR),
                uvChannelIndex = uvtObj.optInt("uvChannelIndex", 0)
            )
        } else TextureUvTransform()

        val bindingsMap = LinkedHashMap<TextureMapChannel, TextureMapSlotBinding>()
        val bindArr = m.optJSONArray("textureBindings")
        if (bindArr != null) {
            for (i in 0 until bindArr.length()) {
                val bObj = bindArr.getJSONObject(i)
                val ch = enumOrDefault(bObj.optString("channel"), TextureMapChannel.BASE_COLOR)
                val texId = bObj.optString("textureId", "")
                if (texId.isNotEmpty()) {
                    bindingsMap[ch] = TextureMapSlotBinding(
                        channel = ch,
                        textureId = texId,
                        strength = bObj.optDouble("strength", 1.0).toFloat(),
                        uvChannelIndex = bObj.optInt("uvChannelIndex", 0),
                        colorSpace = enumOrDefault(
                            bObj.optString("colorSpace"),
                            if (ch.isLinear) TextureColorSpace.LINEAR else TextureColorSpace.SRGB
                        )
                    )
                }
            }
        }

        val layers = mutableListOf<MaterialLayerSpec>()
        val lArr = m.optJSONArray("materialLayers")
        if (lArr != null) {
            for (i in 0 until lArr.length()) {
                val lo = lArr.getJSONObject(i)
                val maskStr = lo.optString("maskTextureId", "")
                layers += MaterialLayerSpec(
                    id = lo.optString("id", "mlay_$i"),
                    name = lo.optString("name", "Layer ${i + 1}"),
                    enabled = lo.optBoolean("enabled", true),
                    blendMode = enumOrDefault(lo.optString("blendMode"), MaterialLayerBlendMode.NORMAL),
                    opacity = lo.optDouble("opacity", 0.75).toFloat(),
                    baseColorArgb = lo.optLong("baseColorArgb", 0xFF94A3B8),
                    metallic = lo.optDouble("metallic", 0.2).toFloat(),
                    roughness = lo.optDouble("roughness", 0.65).toFloat(),
                    normalStrength = lo.optDouble("normalStrength", 1.0).toFloat(),
                    maskTextureId = if (maskStr.isNotEmpty() && maskStr != "null") maskStr else null,
                    heightThreshold = lo.optDouble("heightThreshold", 0.5).toFloat(),
                    heightContrast = lo.optDouble("heightContrast", 0.3).toFloat(),
                    proceduralMaskSeed = lo.optInt("proceduralMaskSeed", 42)
                )
            }
        }

        val graphJson = m.optString("shaderGraphJson", "")
        val shaderGraph = if (graphJson.isNotEmpty()) {
            runCatching { ShaderNodeEngine.decodeGraphJson(org.json.JSONObject(graphJson)) }.getOrNull()
        } else null
        val presetStr = m.optString("presetId", "")

        return MaterialSlot3D(
            id = m.getString("id"),
            name = m.optString("name", "Material ${index + 1}"),
            baseColorArgb = m.optLong("baseColorArgb", 0xFFB8B8B8),
            alpha = m.optDouble("alpha", 1.0).toFloat(),
            metallic = m.optDouble("metallic", 0.1).toFloat(),
            roughness = m.optDouble("roughness", 0.55).toFloat(),
            specular = m.optDouble("specular", 0.5).toFloat(),
            emissionArgb = m.optLong("emissionArgb", 0xFF000000),
            emissionStrength = m.optDouble("emissionStrength", 0.0).toFloat(),
            normalMapLabel = m.optString("normalMapLabel", "PBR Micro-Normal"),
            textureResolution = m.optString("textureResolution", "1K"),
            uvChannel = m.optInt("uvChannel", 0),
            workflow = enumOrDefault(m.optString("workflow"), PbrWorkflowMode.METALLIC_ROUGHNESS),
            specularTintArgb = m.optLong("specularTintArgb", 0xFFFFFFFF),
            glossiness = m.optDouble("glossiness", 0.45).toFloat(),
            ior = m.optDouble("ior", 1.5).toFloat(),
            transmission = m.optDouble("transmission", 0.0).toFloat(),
            clearcoat = m.optDouble("clearcoat", 0.0).toFloat(),
            clearcoatRoughness = m.optDouble("clearcoatRoughness", 0.1).toFloat(),
            sheen = m.optDouble("sheen", 0.0).toFloat(),
            sheenTintArgb = m.optLong("sheenTintArgb", 0xFFFFFFFF),
            sheenRoughness = m.optDouble("sheenRoughness", 0.5).toFloat(),
            aoStrength = m.optDouble("aoStrength", 1.0).toFloat(),
            normalScale = m.optDouble("normalScale", 1.0).toFloat(),
            heightScale = m.optDouble("heightScale", 0.05).toFloat(),
            displacementStrength = m.optDouble("displacementStrength", 0.0).toFloat(),
            doubleSided = m.optBoolean("doubleSided", false),
            alphaMode = enumOrDefault(m.optString("alphaMode"), MaterialAlphaMode.OPAQUE),
            alphaCutoff = m.optDouble("alphaCutoff", 0.5).toFloat(),
            textureBindings = bindingsMap,
            uvTransform = uvTransform,
            materialLayers = layers,
            shaderGraph = shaderGraph,
            useShaderGraph = m.optBoolean("useShaderGraph", false),
            presetId = if (presetStr.isNotEmpty() && presetStr != "null") presetStr else null,
            category = enumOrDefault(m.optString("category"), MaterialPresetCategory.METALS)
        )
    }

    private fun encodeTexturesArray(textures: List<TextureAsset>): JSONArray = JSONArray().apply {
        textures.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id)
                put("name", t.name)
                put("width", t.width)
                put("height", t.height)
                put("channelHint", t.channelHint.name)
                put("colorSpace", t.colorSpace.name)
                put("purpose", t.purpose.name)
                put("activeLayerId", t.activeLayerId ?: JSONObject.NULL)
                put("revision", t.revision)
                put("sourceFormat", t.sourceFormat.name)
                t.proceduralRecipe?.let { r ->
                    put("proceduralRecipe", JSONObject().apply {
                        put("patternType", r.patternType.name)
                        put("seed", r.seed)
                        put("scale", r.scale.finiteD(6.0))
                        put("detailOctaves", r.detailOctaves)
                        put("roughness", r.roughness.finiteD(0.55))
                        put("distortion", r.distortion.finiteD(0.25))
                        put("angleDeg", r.angleDeg.finiteD())
                        put("colorAArgb", r.colorAArgb)
                        put("colorBArgb", r.colorBArgb)
                        put("seamless", r.seamless)
                        put("contrast", r.contrast.finiteD(1.0))
                        put("balance", r.balance.finiteD(0.5))
                        put("normalStrength", r.normalStrength.finiteD(2.0))
                    })
                }
                if (t.groups.isNotEmpty()) {
                    put("groups", JSONArray().apply {
                        t.groups.forEach { g ->
                            put(JSONObject().apply {
                                put("id", g.id)
                                put("name", g.name)
                                put("isVisible", g.isVisible)
                                put("isExpanded", g.isExpanded)
                                put("opacity", g.opacity.finiteD(1.0))
                            })
                        }
                    })
                }
                put("layers", JSONArray().apply {
                    t.layers.forEach { l ->
                        put(JSONObject().apply {
                            put("id", l.id)
                            put("name", l.name)
                            put("width", l.width)
                            put("height", l.height)
                            put("isVisible", l.isVisible)
                            put("opacity", l.opacity.finiteD(1.0))
                            put("blendMode", l.blendMode.name)
                            put("isLocked", l.isLocked)
                            l.groupId?.let { put("groupId", it) }
                            put("clipToBelow", l.clipToBelow)
                            put("pixelsZlibB64", deflateIntArrayToBase64(l.pixelsArgb))
                            l.maskAlpha?.let { put("maskZlibB64", deflateBytesToBase64(it)) }
                        })
                    }
                })
                if (t.layers.isEmpty() && t.flattenedArgb.isNotEmpty()) {
                    put("flattenedZlibB64", deflateIntArrayToBase64(t.flattenedArgb))
                }
            })
        }
    }

    private fun decodeTexturesArray(arr: JSONArray): List<TextureAsset> {
        val out = ArrayList<TextureAsset>(arr.length())
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            val w = t.optInt("width", 512).coerceIn(16, 8192)
            val h = t.optInt("height", 512).coerceIn(16, 8192)
            val recObj = t.optJSONObject("proceduralRecipe")
            val recipe = recObj?.let { r ->
                ProceduralTextureRecipe(
                    patternType = enumOrDefault(r.optString("patternType"), ProceduralPatternType.PERLIN_FBM),
                    seed = r.optInt("seed", 101),
                    scale = r.optDouble("scale", 6.0).toFloat(),
                    detailOctaves = r.optInt("detailOctaves", 4),
                    roughness = r.optDouble("roughness", 0.55).toFloat(),
                    distortion = r.optDouble("distortion", 0.25).toFloat(),
                    angleDeg = r.optDouble("angleDeg", 0.0).toFloat(),
                    colorAArgb = r.optLong("colorAArgb", 0xFF1F2937),
                    colorBArgb = r.optLong("colorBArgb", 0xFFE5E7EB),
                    seamless = r.optBoolean("seamless", true),
                    contrast = r.optDouble("contrast", 1.0).toFloat(),
                    balance = r.optDouble("balance", 0.5).toFloat(),
                    normalStrength = r.optDouble("normalStrength", 2.0).toFloat()
                )
            }
            val grpArr = t.optJSONArray("groups")
            val groups = if (grpArr != null) List(grpArr.length()) { gIdx ->
                val g = grpArr.getJSONObject(gIdx)
                TextureLayerGroup(
                    id = g.optString("id", "grp_$gIdx"),
                    name = g.optString("name", "Group ${gIdx + 1}"),
                    isVisible = g.optBoolean("isVisible", true),
                    isExpanded = g.optBoolean("isExpanded", true),
                    opacity = g.optDouble("opacity", 1.0).toFloat()
                )
            } else emptyList()

            val lArr = t.optJSONArray("layers") ?: JSONArray()
            val layers = List(lArr.length()) { lIdx ->
                val lo = lArr.getJSONObject(lIdx)
                val lw = lo.optInt("width", w).coerceIn(16, 8192)
                val lh = lo.optInt("height", h).coerceIn(16, 8192)
                val px = lo.optString("pixelsZlibB64", "").takeIf { it.isNotEmpty() }?.let {
                    runCatching { inflateBase64ToIntArray(it) }.getOrNull()
                } ?: IntArray(lw * lh) { 0xFFFFFFFF.toInt() }
                val mask = lo.optString("maskZlibB64", "").takeIf { it.isNotEmpty() }?.let {
                    runCatching { inflateBase64ToBytes(it) }.getOrNull()
                }
                val grpStr = lo.optString("groupId", "")
                TextureLayer(
                    id = lo.optString("id", "tlay_$lIdx"),
                    name = lo.optString("name", "Layer ${lIdx + 1}"),
                    width = lw,
                    height = lh,
                    pixelsArgb = if (px.size == lw * lh) px else IntArray(lw * lh) { 0xFFFFFFFF.toInt() },
                    isVisible = lo.optBoolean("isVisible", true),
                    opacity = lo.optDouble("opacity", 1.0).toFloat(),
                    blendMode = enumOrDefault(lo.optString("blendMode"), TextureBlendMode.NORMAL),
                    isLocked = lo.optBoolean("isLocked", false),
                    groupId = if (grpStr.isNotEmpty() && grpStr != "null") grpStr else null,
                    maskAlpha = mask,
                    clipToBelow = lo.optBoolean("clipToBelow", false)
                )
            }
            val flatB64 = t.optString("flattenedZlibB64", "")
            val activeStr = t.optString("activeLayerId", "")
            val rawAsset = TextureAsset(
                id = t.getString("id"),
                name = t.optString("name", "Texture ${i + 1}"),
                width = w,
                height = h,
                channelHint = enumOrDefault(t.optString("channelHint"), TextureMapChannel.BASE_COLOR),
                colorSpace = enumOrDefault(t.optString("colorSpace"), TextureColorSpace.SRGB),
                purpose = enumOrDefault(t.optString("purpose"), TextureAssetPurpose.PAINTED),
                layers = layers,
                groups = groups,
                activeLayerId = if (activeStr.isNotEmpty() && activeStr != "null") activeStr else layers.firstOrNull()?.id,
                flattenedArgb = if (flatB64.isNotEmpty()) {
                    runCatching { inflateBase64ToIntArray(flatB64) }.getOrDefault(IntArray(w * h) { 0xFFFFFFFF.toInt() })
                } else IntArray(w * h),
                revision = t.optLong("revision", 1L),
                proceduralRecipe = recipe,
                sourceFormat = enumOrDefault(t.optString("sourceFormat"), TextureFormatKind.PNG)
            )
            out += if (layers.isNotEmpty()) TextureLayerEngine.recomposite(rawAsset) else rawAsset
        }
        return out
    }

    fun encodeMaterialTemplateJson(template: MaterialLibraryTemplate): String = JSONObject().apply {
        put("id", template.id)
        put("name", template.name)
        put("category", template.category.name)
        put("createdAt", template.createdAt)
        put("material", encodeMaterialSlot(template.material))
    }.toString()

    fun decodeMaterialTemplateJson(json: String): MaterialLibraryTemplate? = runCatching {
        val obj = JSONObject(json)
        val matObj = obj.getJSONObject("material")
        MaterialLibraryTemplate(
            id = obj.getString("id"),
            name = obj.optString("name", "Custom Material"),
            category = enumOrDefault(obj.optString("category"), MaterialPresetCategory.CUSTOM),
            material = decodeMaterialSlot(matObj, 0),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }.getOrNull()
}
