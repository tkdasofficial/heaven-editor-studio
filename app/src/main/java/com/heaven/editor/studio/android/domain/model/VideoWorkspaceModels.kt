package com.heaven.editor.studio.android.domain.model

import java.util.Locale
import kotlin.math.roundToInt

enum class VideoTrackType(val label: String, val badge: String) {
    VIDEO("Video", "VID"),
    OBJECT_3D("3D Object", "3D"),
    IMAGE("Image", "IMG"),
    TEXT("Text", "TXT"),
    AUDIO("Audio", "AUD")
}

enum class VideoBlendMode(val label: String) {
    NORMAL("Normal"),
    MULTIPLY("Multiply"),
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    ADD("Add"),
    DARKEN("Darken"),
    LIGHTEN("Lighten")
}

enum class VideoTransitionType(val label: String) {
    NONE("None"),
    FADE("Fade"),
    CROSS_DISSOLVE("Cross Dissolve"),
    SLIDE("Slide"),
    ZOOM("Zoom"),
    WIPE("Wipe")
}

enum class VideoEffectKind(val label: String) {
    FILTER("Video Filter"),
    BLUR("Blur"),
    SHARPEN("Sharpen"),
    GLOW("Glow"),
    VIGNETTE("Vignette"),
    GRAIN("Grain")
}

enum class VideoFilterPreset(val label: String) {
    NONE("Original"),
    MONO("Monochrome"),
    CINEMA("Cinema"),
    WARM("Warm Studio"),
    COOL("Cool Slate"),
    VINTAGE("Matte Film"),
    HIGH_CONTRAST("Crisp Contrast")
}

enum class VideoMaskShape(val label: String) {
    NONE("No Mask"),
    RECTANGLE("Rectangle"),
    CIRCLE("Circle"),
    FREEFORM("Freeform")
}

enum class VideoAspectPreset(val label: String, val widthPx: Int, val heightPx: Int) {
    LANDSCAPE_16_9("16:9", 1920, 1080),
    PORTRAIT_9_16("9:16", 1080, 1920),
    SQUARE_1_1("1:1", 1080, 1080),
    CINEMA_21_9("21:9", 2560, 1080),
    CLASSIC_4_3("4:3", 1440, 1080);

    val ratio: Float get() = widthPx.toFloat() / heightPx.coerceAtLeast(1).toFloat()
}

data class VideoColorGradeSpec(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val exposure: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val hueShiftDeg: Float = 0f,
    val hslSatBoost: Float = 0f,
    val hslLightShift: Float = 0f,
    val liftR: Float = 0f,
    val liftG: Float = 0f,
    val liftB: Float = 0f,
    val gammaR: Float = 0f,
    val gammaG: Float = 0f,
    val gammaB: Float = 0f,
    val gainR: Float = 0f,
    val gainG: Float = 0f,
    val gainB: Float = 0f,
    val curveShadows: Float = 0f,
    val curveMidtones: Float = 0f,
    val curveHighlights: Float = 0f,
    val lutName: String = "",
    val lutIntensity: Float = 1f
)

data class VideoEffectNode(
    val id: String,
    val kind: VideoEffectKind,
    val name: String = kind.label,
    val intensity: Float = 0.5f,
    val enabled: Boolean = true,
    val filterPreset: VideoFilterPreset = VideoFilterPreset.NONE
)

data class VideoPoint2F(
    val x: Float,
    val y: Float
)

data class VideoMaskSpec(
    val shape: VideoMaskShape = VideoMaskShape.NONE,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val widthNorm: Float = 0.65f,
    val heightNorm: Float = 0.65f,
    val feather: Float = 0.10f,
    val invert: Boolean = false,
    val freeformPoints: List<VideoPoint2F> = listOf(
        VideoPoint2F(-0.32f, -0.28f),
        VideoPoint2F(0.32f, -0.28f),
        VideoPoint2F(0.24f, 0.28f),
        VideoPoint2F(-0.24f, 0.28f)
    ),
    val chromaKeyEnabled: Boolean = false,
    val chromaKeyColorArgb: Long = 0xFF2E7D32,
    val chromaKeyTolerance: Float = 0.28f,
    val backgroundRemovalEnabled: Boolean = false
)

data class VideoSpeedRampPoint(
    val normalizedTime: Float,
    val speedMultiplier: Float
)

data class VideoAudioSpec(
    val volume: Float = 1f,
    val fadeInFrames: Int = 0,
    val fadeOutFrames: Int = 0,
    val pan: Float = 0f,
    val mute: Boolean = false,
    val eqLowDb: Float = 0f,
    val eqMidDb: Float = 0f,
    val eqHighDb: Float = 0f,
    val compressorAmount: Float = 0f,
    val noiseReductionEnabled: Boolean = false
)

data class VideoTextSpec(
    val text: String = "Title",
    val fontFamily: String = "SansSerif",
    val fontSizeSp: Float = 34f,
    val colorArgb: Long = 0xFFFFFFFF,
    val alignMode: Int = 0,
    val outlineWidth: Float = 1.5f,
    val outlineColorArgb: Long = 0xFF000000,
    val shadowRadius: Float = 4f,
    val shadowColorArgb: Long = 0xAA000000,
    val bold: Boolean = true
)

data class VideoTransitionSpec(
    val type: VideoTransitionType = VideoTransitionType.NONE,
    val durationFrames: Int = 15
)

data class VideoStabilizationSpec(
    val enabled: Boolean = false,
    val strength: Float = 0.5f,
    val smoothness: Float = 0.5f
)

data class VideoFrameInterpolationSpec(
    val enabled: Boolean = false,
    val targetMultiplier: Int = 2,
    val methodName: String = "Optical Flow (Foundation)"
)

data class VideoClip(
    val id: String,
    val trackId: String,
    val type: VideoTrackType,
    val name: String,
    val startFrame: Int,
    val durationFrames: Int,
    val trimInFrames: Int = 0,
    val trimOutFrames: Int = 0,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationDeg: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val opacity: Float = 1f,
    val layerOrder: Int = 0,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 0f,
    val cropBottom: Float = 0f,
    val blendMode: VideoBlendMode = VideoBlendMode.NORMAL,
    val speed: Float = 1f,
    val reverse: Boolean = false,
    val isFreezeFrame: Boolean = false,
    val freezeSourceFrame: Int? = null,
    val speedRampEnabled: Boolean = false,
    val speedRampPoints: List<VideoSpeedRampPoint> = listOf(
        VideoSpeedRampPoint(0.0f, 1.0f),
        VideoSpeedRampPoint(0.5f, 1.5f),
        VideoSpeedRampPoint(1.0f, 1.0f)
    ),
    val linked3DObjectId: String? = null,
    val sourceUri: String = "",
    val accentGrayTone: Float = 0.24f,
    val colorGrade: VideoColorGradeSpec = VideoColorGradeSpec(),
    val effects: List<VideoEffectNode> = emptyList(),
    val mask: VideoMaskSpec = VideoMaskSpec(),
    val audio: VideoAudioSpec = VideoAudioSpec(),
    val text: VideoTextSpec = VideoTextSpec(),
    val transitionIn: VideoTransitionSpec = VideoTransitionSpec(),
    val transitionOut: VideoTransitionSpec = VideoTransitionSpec(),
    val stabilization: VideoStabilizationSpec = VideoStabilizationSpec(),
    val frameInterpolation: VideoFrameInterpolationSpec = VideoFrameInterpolationSpec()
) {
    val endFrameExclusive: Int get() = startFrame + durationFrames.coerceAtLeast(1)

    fun containsFrame(frame: Int): Boolean = frame >= startFrame && frame < endFrameExclusive
}

data class VideoTrack(
    val id: String,
    val name: String,
    val type: VideoTrackType,
    val muted: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val clips: List<VideoClip> = emptyList()
)

data class VideoWorkspaceDocument(
    val currentFrame: Int = 0,
    val totalFrames: Int = 300,
    val playbackSpeed: Float = 1.0f,
    val tracks: List<VideoTrack> = defaultVideoTracks(),
    val previewBackgroundArgb: Long = 0xFF0E0E10
) {
    fun allClips(): List<VideoClip> = tracks.flatMap { it.clips }

    fun findClip(clipId: String?): VideoClip? {
        if (clipId == null) return null
        return tracks.asSequence().flatMap { it.clips.asSequence() }.firstOrNull { it.id == clipId }
    }

    fun activeClipsAt(frame: Int): List<VideoClip> =
        tracks.filter { !it.hidden }.flatMap { tr -> tr.clips.filter { it.containsFrame(frame) } }

    fun recomputeTotalFrames(): Int {
        val maxEnd = allClips().maxOfOrNull { it.endFrameExclusive } ?: 0
        return maxOf(300, maxEnd + 60)
    }

    companion object {
        fun defaultVideoTracks(): List<VideoTrack> = listOf(
            VideoTrack(
                id = "track_v1",
                name = "Video 1",
                type = VideoTrackType.VIDEO,
                clips = listOf(
                    VideoClip(
                        id = "clip_v1_intro",
                        trackId = "track_v1",
                        type = VideoTrackType.VIDEO,
                        name = "Main Clip 01",
                        startFrame = 0,
                        durationFrames = 150,
                        accentGrayTone = 0.22f
                    )
                )
            ),
            VideoTrack(
                id = "track_3d",
                name = "3D Object",
                type = VideoTrackType.OBJECT_3D
            ),
            VideoTrack(
                id = "track_image",
                name = "Image",
                type = VideoTrackType.IMAGE
            ),
            VideoTrack(
                id = "track_text",
                name = "Text",
                type = VideoTrackType.TEXT
            ),
            VideoTrack(
                id = "track_a1",
                name = "Audio 1",
                type = VideoTrackType.AUDIO
            )
        )
    }
}

enum class VideoLeftToolCategory(val label: String) {
    VIDEO_ADJUSTMENTS("Video Adjustments"),
    EFFECTS_FILTERS("Effects and Filters"),
    COLOR_GRADING("Color Grading"),
    COMPOSITING_MASKING("Compositing and Masking"),
    TRANSITIONS("Transitions")
}

enum class VideoLeftToolId(val label: String, val category: VideoLeftToolCategory, val isFoundation: Boolean = false) {
    SPEED_SLOW_MOTION("Speed & Slow Motion", VideoLeftToolCategory.VIDEO_ADJUSTMENTS),
    SPEED_RAMPING("Speed Ramping", VideoLeftToolCategory.VIDEO_ADJUSTMENTS),
    TIME_REMAPPING("Time Remapping", VideoLeftToolCategory.VIDEO_ADJUSTMENTS),
    REVERSE_CLIP("Reverse", VideoLeftToolCategory.VIDEO_ADJUSTMENTS),
    STABILIZATION("Stabilization", VideoLeftToolCategory.VIDEO_ADJUSTMENTS, isFoundation = true),
    FRAME_INTERPOLATION("Frame Interpolation", VideoLeftToolCategory.VIDEO_ADJUSTMENTS, isFoundation = true),

    VIDEO_FILTERS("Video Filters", VideoLeftToolCategory.EFFECTS_FILTERS),
    BLUR_SHARPEN_GLOW("Blur / Sharpen / Glow", VideoLeftToolCategory.EFFECTS_FILTERS),
    VIGNETTE_GRAIN("Vignette & Grain", VideoLeftToolCategory.EFFECTS_FILTERS),
    EFFECT_STACK("Effect Stack & Order", VideoLeftToolCategory.EFFECTS_FILTERS),

    COLOR_BASIC("Light & Tone", VideoLeftToolCategory.COLOR_GRADING),
    COLOR_HSL("HSL & Temp / Tint", VideoLeftToolCategory.COLOR_GRADING),
    COLOR_WHEELS("Color Wheels", VideoLeftToolCategory.COLOR_GRADING),
    COLOR_CURVES("Tone Curves", VideoLeftToolCategory.COLOR_GRADING),
    LUT_IMPORT("LUT & Intensity", VideoLeftToolCategory.COLOR_GRADING),

    BLEND_MODES("Blend Modes", VideoLeftToolCategory.COMPOSITING_MASKING),
    MASK_CREATION("Mask Shapes & Feather", VideoLeftToolCategory.COMPOSITING_MASKING),
    CHROMA_KEY("Chroma Key", VideoLeftToolCategory.COMPOSITING_MASKING),
    BACKGROUND_REMOVAL("Background Removal", VideoLeftToolCategory.COMPOSITING_MASKING, isFoundation = true),

    TRANSITION_CONTROLS("Transition Controls", VideoLeftToolCategory.TRANSITIONS)
}

data class VideoWorkspaceUiState(
    val selectedTrackId: String? = "track_v1",
    val selectedClipId: String? = "clip_v1_intro",
    val isPlaying: Boolean = false,
    val leftPanelOpen: Boolean = false,
    val rightPanelOpen: Boolean = false,
    val expandedCategories: Set<VideoLeftToolCategory> = setOf(VideoLeftToolCategory.VIDEO_ADJUSTMENTS),
    val activeLeftTool: VideoLeftToolId? = null,
    val timelineZoom: Float = 1.0f,
    val previewZoom: Float = 1.0f,
    val previewFitToScreen: Boolean = true,
    val showSafeAreaGuides: Boolean = true,
    val showGridGuides: Boolean = false,
    val showWaveforms: Boolean = true,
    val timelineCompactMode: Boolean = false,
    val activeQuickDialog: VideoQuickDialog = VideoQuickDialog.NONE
)

enum class VideoQuickDialog {
    NONE,
    TRIM,
    CROP,
    SPEED_PRESETS,
    ADD_TEXT,
    ADD_TRANSITION,
    ADD_3D_OBJECT,
    WORKSPACE_CUSTOMIZE
}

fun formatVideoTimecode(frame: Int, fps: Int): String {
    val safeFps = fps.coerceIn(1, 120)
    val safeFrame = frame.coerceAtLeast(0)
    val totalSeconds = safeFrame / safeFps
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    val remFrames = safeFrame % safeFps
    return String.format(Locale.US, "%02d:%02d:%02d", minutes, seconds, remFrames)
}

fun parseVideoAspectRatio(aspectRatio: String, widthPx: Int, heightPx: Int): Float {
    val parts = aspectRatio.split(":")
    if (parts.size == 2) {
        val w = parts[0].trim().toFloatOrNull()
        val h = parts[1].trim().toFloatOrNull()
        if (w != null && h != null && w > 0f && h > 0f) {
            return (w / h).coerceIn(0.25f, 4f)
        }
    }
    return (widthPx.toFloat() / heightPx.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
}

fun effectiveSpeedAtClipFrame(clip: VideoClip, localFrame: Int): Float {
    if (!clip.speedRampEnabled || clip.speedRampPoints.size < 2) return clip.speed
    val t = (localFrame.toFloat() / clip.durationFrames.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val pts = clip.speedRampPoints.sortedBy { it.normalizedTime }
    for (i in 0 until pts.size - 1) {
        val a = pts[i]
        val b = pts[i + 1]
        if (t >= a.normalizedTime && t <= b.normalizedTime) {
            val span = (b.normalizedTime - a.normalizedTime).coerceAtLeast(0.0001f)
            val f = ((t - a.normalizedTime) / span).coerceIn(0f, 1f)
            return a.speedMultiplier + (b.speedMultiplier - a.speedMultiplier) * f
        }
    }
    return pts.last().speedMultiplier.coerceIn(0.1f, 8f)
}

fun Float.round2(): Float = (this * 100f).roundToInt() / 100f
