package com.heaven.editor.studio.android.domain.model

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ConfigurationInfo

enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class DensityMode(val label: String) {
    COMPACT("Compact"),
    COMFORTABLE("Comfortable")
}

enum class PanelStartupBehavior(val label: String) {
    AUTO("Auto (Adaptive)"),
    EXPANDED("Expanded"),
    COLLAPSED("Collapsed")
}

enum class ViewportLayoutMode(val label: String) {
    AUTO_FIT("Auto Fit"),
    COMPACT("Compact"),
    EXPANDED("Expanded")
}

enum class DevicePerformanceTier(val label: String) {
    LOW("Low-End"),
    MID("Mid-Range"),
    HIGH("High-End")
}

enum class ViewportQuality(val label: String, val resolutionScale: Float, val maxSegments: Int) {
    LOW_BATTERY("Low / Battery", 0.75f, 14),
    BALANCED("Balanced", 1.0f, 24),
    HIGH("High", 1.0f, 32)
}

enum class GestureMapping(val label: String) {
    STANDARD("1-Finger Select/Tool, 2-Finger Pan/Zoom"),
    ORBIT_PRIMARY("1-Finger Orbit, 2-Finger Pan/Zoom"),
    STYLUS_PRIORITY("Stylus Draw, Touch Navigate")
}

enum class LongPressBehavior(val label: String) {
    CONTEXT_MENU("Open Context Menu"),
    FINE_SELECT("Precision Magnifier")
}

data class AppSettings(
    // Appearance
    val themeMode: ThemeMode = ThemeMode.DARK,
    val uiScale: Float = 1.0f,
    val densityMode: DensityMode = DensityMode.COMFORTABLE,
    val showIconLabels: Boolean = false,

    // Workspace
    val defaultPanelBehavior: PanelStartupBehavior = PanelStartupBehavior.AUTO,
    val viewportLayoutMode: ViewportLayoutMode = ViewportLayoutMode.AUTO_FIT,
    val defaultGridVisible: Boolean = true,
    val defaultViewportProjection: ProjectionMode = ProjectionMode.PERSPECTIVE,

    // Interaction
    val gestureMapping: GestureMapping = GestureMapping.STANDARD,
    val invertOrbitY: Boolean = false,
    val longPressBehavior: LongPressBehavior = LongPressBehavior.CONTEXT_MENU,
    val defaultPrecisionMode: Boolean = false,
    val touchSensitivity: Float = 1.0f,

    // Performance
    val viewportQuality: ViewportQuality = ViewportQuality.BALANCED,
    val adaptiveResolution: Boolean = true,
    val texturePreviewLimit: String = "1K",
    val fpsCap: Int = 60,

    // Autosave & Recovery
    val autosaveEnabled: Boolean = true,
    val autosaveIntervalSec: Int = 60,
    val recoveryPromptEnabled: Boolean = true,
    val localRecoveryHistoryLimit: Int = 5,

    // Project Defaults
    val default2DWidth: Int = 1920,
    val default2DHeight: Int = 1080,
    val default3DUnits: SceneUnits = SceneUnits.METRIC,
    val defaultNamingTemplate: String = "Untitled",

    // Files & Export Defaults
    val defaultExportFormatId: String = "hstudio",
    val defaultExportTextureSize: String = "1K",
    val defaultExportAxisPreset: String = "Y-Up / Right-Handed",
    val defaultExportIncludeTextures: Boolean = true,
    val defaultExportIncludeMaterials: Boolean = true,
    val defaultExportIncludeRigging: Boolean = true,
    val defaultExportIncludeAnimation: Boolean = true,
    val defaultExportPolygonReductionPct: Int = 0,
    val defaultExportScaleFactor: Float = 1.0f,
    val defaultExportTriangulate: Boolean = false,

    // Keyboard & Shortcuts
    val externalKeyboardEnabled: Boolean = true,
    val swapUndoShortcuts: Boolean = false,

    // Accessibility
    val highContrast: Boolean = false,
    val largerTouchTargets: Boolean = false,
    val reducedMotion: Boolean = false
)

data class DeviceCapabilities(
    val totalRamMb: Long,
    val isLowRamDevice: Boolean,
    val cpuCores: Int,
    val glEsVersion: String,
    val tier: DevicePerformanceTier,
    val recommendedQuality: ViewportQuality
) {
    companion object {
        @Volatile
        private var cached: DeviceCapabilities? = null

        fun getCachedOrFallback(): DeviceCapabilities {
            return cached ?: DeviceCapabilities(
                totalRamMb = 4096L,
                isLowRamDevice = false,
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                glEsVersion = "3.0",
                tier = DevicePerformanceTier.MID,
                recommendedQuality = ViewportQuality.BALANCED
            )
        }

        fun detect(context: Context): DeviceCapabilities {
            cached?.let { return it }
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(512L)
            val isLowRam = am?.isLowRamDevice ?: (totalMb <= 2048L)
            val memClass = am?.memoryClass ?: 256
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val configInfo: ConfigurationInfo? = am?.deviceConfigurationInfo
            val glVersion = configInfo?.glEsVersion ?: "2.0"
            val tier = when {
                isLowRam || totalMb < 3600L || memClass <= 192 || cores <= 4 -> DevicePerformanceTier.LOW
                totalMb < 6000L || memClass <= 384 || cores <= 6 -> DevicePerformanceTier.MID
                else -> DevicePerformanceTier.HIGH
            }
            val recommended = when (tier) {
                DevicePerformanceTier.LOW -> ViewportQuality.LOW_BATTERY
                DevicePerformanceTier.MID -> ViewportQuality.BALANCED
                DevicePerformanceTier.HIGH -> ViewportQuality.HIGH
            }
            return DeviceCapabilities(
                totalRamMb = totalMb,
                isLowRamDevice = isLowRam,
                cpuCores = cores,
                glEsVersion = glVersion,
                tier = tier,
                recommendedQuality = recommended
            ).also { cached = it }
        }
    }
}

enum class FolderAccessStatus(val label: String) {
    NOT_CONFIGURED("Not Configured"),
    GRANTED("Connected"),
    REVOKED_OR_INVALID("Access Lost")
}

data class ProjectFolderInfo(
    val status: FolderAccessStatus = FolderAccessStatus.NOT_CONFIGURED,
    val treeUriString: String? = null,
    val displayName: String? = null,
    val statusMessage: String? = null,
    val onboardingDismissed: Boolean = false,
    val revokedNoticeDismissed: Boolean = false
)

enum class SettingsCategory(val label: String) {
    APPEARANCE("Appearance"),
    WORKSPACE("Workspace"),
    INTERACTION("Interaction"),
    PERFORMANCE("Performance"),
    AUTOSAVE("Autosave & Recovery"),
    STORAGE("Project Storage"),
    PROJECT_DEFAULTS("Project Defaults"),
    EXPORT_DEFAULTS("Files & Export Defaults"),
    KEYBOARD_SHORTCUTS("Keyboard & Shortcuts"),
    ACCESSIBILITY("Accessibility"),
    ABOUT("About"),
    RESET("Reset")
}

data class ToolSearchItem(
    val id: String,
    val name: String,
    val category: String,
    val availabilityLabel: String,
    val availableInCurrentMode: Boolean,
    val onSelect: () -> Unit
)
