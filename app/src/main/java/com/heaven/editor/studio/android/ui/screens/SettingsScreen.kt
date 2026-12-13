package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.BuildConfig
import com.heaven.editor.studio.android.data.local.ExportFormatsCatalog
import com.heaven.editor.studio.android.domain.model.AppSettings
import com.heaven.editor.studio.android.domain.model.DensityMode
import com.heaven.editor.studio.android.domain.model.DeviceCapabilities
import com.heaven.editor.studio.android.domain.model.FolderAccessStatus
import com.heaven.editor.studio.android.domain.model.GestureMapping
import com.heaven.editor.studio.android.domain.model.LongPressBehavior
import com.heaven.editor.studio.android.domain.model.PanelStartupBehavior
import com.heaven.editor.studio.android.domain.model.ProjectFolderInfo
import com.heaven.editor.studio.android.domain.model.ProjectionMode
import com.heaven.editor.studio.android.domain.model.SceneUnits
import com.heaven.editor.studio.android.domain.model.SettingsCategory
import com.heaven.editor.studio.android.domain.model.ThemeMode
import com.heaven.editor.studio.android.domain.model.ViewportLayoutMode
import com.heaven.editor.studio.android.domain.model.ViewportQuality
import com.heaven.editor.studio.android.ui.components.ConfirmationDialog
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    capabilities: DeviceCapabilities,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onResetAll: () -> Unit,
    onBack: () -> Unit,
    folderInfo: ProjectFolderInfo = ProjectFolderInfo(),
    onSelectProjectFolder: () -> Unit = {},
    onVerifyProjectFolder: () -> Unit = {},
    onDisconnectProjectFolder: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val sc = LocalStudioColors.current
    var selectedCategory by remember { mutableStateOf(SettingsCategory.APPEARANCE) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(sc.backdrop)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Surface(color = sc.panelElevated) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StudioIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        label = "Back to Home",
                        testTag = "settings_back_button",
                        shape = CircleShape,
                        compact = true,
                        onClick = onBack
                    )
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = sc.textPrimary
                    )
                }
                statusNotice?.let { notice ->
                    Surface(
                        color = sc.info.copy(alpha = 0.14f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, sc.info.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = sc.info,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val railWidth = if (maxWidth < 600.dp) 164.dp else 216.dp

            Row(modifier = Modifier.fillMaxSize()) {
                // Left Category Rail
                Column(
                    modifier = Modifier
                        .width(railWidth)
                        .fillMaxHeight()
                        .background(sc.panelBg)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SettingsCategory.entries.forEach { cat ->
                        val sel = cat == selectedCategory
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 46.dp)
                                .clip(CircleShape)
                                .clickable { selectedCategory = cat }
                                .testTag("settings_cat_${cat.name.lowercase()}"),
                            color = if (sel) sc.activeFill else sc.buttonIdleFill,
                            shape = CircleShape,
                            border = BorderStroke(
                                1.dp,
                                if (sel) sc.activeFill else sc.hairlineBorder
                            )
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = cat.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (sel) sc.onActiveFill else sc.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                VerticalDivider(color = sc.hairlineBorder)

                // Right Category Details
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    contentAlignment = Alignment.TopStart
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 760.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedCategory.label,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            if (selectedCategory != SettingsCategory.ABOUT &&
                                selectedCategory != SettingsCategory.RESET &&
                                selectedCategory != SettingsCategory.STORAGE
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val def = AppSettings()
                                        onUpdate { cur ->
                                            when (selectedCategory) {
                                                SettingsCategory.APPEARANCE -> cur.copy(
                                                    themeMode = def.themeMode,
                                                    uiScale = def.uiScale,
                                                    densityMode = def.densityMode,
                                                    showIconLabels = def.showIconLabels
                                                )
                                                SettingsCategory.WORKSPACE -> cur.copy(
                                                    defaultPanelBehavior = def.defaultPanelBehavior,
                                                    viewportLayoutMode = def.viewportLayoutMode,
                                                    defaultGridVisible = def.defaultGridVisible,
                                                    defaultViewportProjection = def.defaultViewportProjection
                                                )
                                                SettingsCategory.INTERACTION -> cur.copy(
                                                    gestureMapping = def.gestureMapping,
                                                    invertOrbitY = def.invertOrbitY,
                                                    longPressBehavior = def.longPressBehavior,
                                                    defaultPrecisionMode = def.defaultPrecisionMode,
                                                    touchSensitivity = def.touchSensitivity
                                                )
                                                SettingsCategory.PERFORMANCE -> cur.copy(
                                                    viewportQuality = capabilities.recommendedQuality,
                                                    adaptiveResolution = def.adaptiveResolution,
                                                    texturePreviewLimit = def.texturePreviewLimit,
                                                    fpsCap = def.fpsCap
                                                )
                                                SettingsCategory.AUTOSAVE -> cur.copy(
                                                    autosaveEnabled = def.autosaveEnabled,
                                                    autosaveIntervalSec = def.autosaveIntervalSec,
                                                    recoveryPromptEnabled = def.recoveryPromptEnabled,
                                                    localRecoveryHistoryLimit = def.localRecoveryHistoryLimit
                                                )
                                                SettingsCategory.PROJECT_DEFAULTS -> cur.copy(
                                                    default2DWidth = def.default2DWidth,
                                                    default2DHeight = def.default2DHeight,
                                                    default3DUnits = def.default3DUnits,
                                                    defaultNamingTemplate = def.defaultNamingTemplate
                                                )
                                                SettingsCategory.EXPORT_DEFAULTS -> cur.copy(
                                                    defaultExportFormatId = def.defaultExportFormatId,
                                                    defaultExportTextureSize = def.defaultExportTextureSize,
                                                    defaultExportAxisPreset = def.defaultExportAxisPreset,
                                                    defaultExportIncludeTextures = def.defaultExportIncludeTextures,
                                                    defaultExportIncludeMaterials = def.defaultExportIncludeMaterials,
                                                    defaultExportIncludeRigging = def.defaultExportIncludeRigging,
                                                    defaultExportIncludeAnimation = def.defaultExportIncludeAnimation,
                                                    defaultExportPolygonReductionPct = def.defaultExportPolygonReductionPct,
                                                    defaultExportScaleFactor = def.defaultExportScaleFactor,
                                                    defaultExportTriangulate = def.defaultExportTriangulate
                                                )
                                                SettingsCategory.KEYBOARD_SHORTCUTS -> cur.copy(
                                                    externalKeyboardEnabled = def.externalKeyboardEnabled,
                                                    swapUndoShortcuts = def.swapUndoShortcuts
                                                )
                                                SettingsCategory.ACCESSIBILITY -> cur.copy(
                                                    highContrast = def.highContrast,
                                                    largerTouchTargets = def.largerTouchTargets,
                                                    reducedMotion = def.reducedMotion
                                                )
                                                else -> cur
                                            }
                                        }
                                        statusNotice = "Restored ${selectedCategory.label} defaults"
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = sc.buttonIdleFill,
                                        contentColor = sc.textPrimary
                                    ),
                                    border = BorderStroke(1.dp, sc.strongBorder),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    modifier = Modifier.defaultMinSize(minHeight = 42.dp)
                                ) {
                                    Text(
                                        text = "Restore Defaults",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
                                    )
                                }
                            }
                        }

                        when (selectedCategory) {
                            SettingsCategory.APPEARANCE -> {
                                SettingSection("Theme") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ThemeMode.entries.forEach { m ->
                                            SettingOptionChip(
                                                label = m.label,
                                                selected = settings.themeMode == m,
                                                onClick = {
                                                    onUpdate { it.copy(themeMode = m) }
                                                    statusNotice = "Applied ${m.label} theme"
                                                },
                                                modifier = Modifier.testTag("settings_theme_${m.name.lowercase()}")
                                            )
                                        }
                                    }
                                }
                                SettingSection("UI Scale (${(settings.uiScale * 100).toInt()}%)") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(0.85f to "85%", 1.0f to "100%", 1.15f to "115%").forEach { (s, lbl) ->
                                            SettingOptionChip(
                                                label = lbl,
                                                selected = settings.uiScale == s,
                                                onClick = { onUpdate { it.copy(uiScale = s) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("Layout Density") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        DensityMode.entries.forEach { d ->
                                            SettingOptionChip(
                                                label = d.label,
                                                selected = settings.densityMode == d,
                                                onClick = { onUpdate { it.copy(densityMode = d) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Show Labels Under Icon Buttons", settings.showIconLabels) { v ->
                                    onUpdate { it.copy(showIconLabels = v) }
                                }
                            }

                            SettingsCategory.WORKSPACE -> {
                                SettingSection("Default Side Panel Behavior") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PanelStartupBehavior.entries.forEach { b ->
                                            SettingOptionChip(
                                                label = b.label,
                                                selected = settings.defaultPanelBehavior == b,
                                                onClick = { onUpdate { it.copy(defaultPanelBehavior = b) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("3D Viewport Layout") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ViewportLayoutMode.entries.forEach { mode ->
                                            SettingOptionChip(
                                                label = mode.label,
                                                selected = settings.viewportLayoutMode == mode,
                                                onClick = {
                                                    onUpdate { it.copy(viewportLayoutMode = mode) }
                                                    statusNotice = "Viewport layout: ${mode.label}"
                                                },
                                                modifier = Modifier.testTag("settings_viewport_layout_${mode.name.lowercase()}")
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Default Grid Visible in New Projects", settings.defaultGridVisible) { v ->
                                    onUpdate { it.copy(defaultGridVisible = v) }
                                }
                                SettingSection("3D Startup Projection") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ProjectionMode.entries.forEach { p ->
                                            SettingOptionChip(
                                                label = p.label,
                                                selected = settings.defaultViewportProjection == p,
                                                onClick = { onUpdate { it.copy(defaultViewportProjection = p) } }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsCategory.INTERACTION -> {
                                SettingSection("Touch Gesture Mapping") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        GestureMapping.entries.forEach { gm ->
                                            SettingOptionChip(
                                                label = gm.label,
                                                selected = settings.gestureMapping == gm,
                                                onClick = { onUpdate { it.copy(gestureMapping = gm) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Invert Vertical Orbit Axis", settings.invertOrbitY) { v ->
                                    onUpdate { it.copy(invertOrbitY = v) }
                                }
                                SettingSection("Long-Press Behavior") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        LongPressBehavior.entries.forEach { lp ->
                                            SettingOptionChip(
                                                label = lp.label,
                                                selected = settings.longPressBehavior == lp,
                                                onClick = { onUpdate { it.copy(longPressBehavior = lp) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Enable Selection Precision Mode by Default", settings.defaultPrecisionMode) { v ->
                                    onUpdate { it.copy(defaultPrecisionMode = v) }
                                }
                                SettingSection("Touch Sensitivity (${String.format(java.util.Locale.US, "%.1fx", settings.touchSensitivity)})") {
                                    Slider(
                                        value = settings.touchSensitivity,
                                        onValueChange = { v -> onUpdate { it.copy(touchSensitivity = v) } },
                                        valueRange = 0.5f..2.0f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = sc.activeFill,
                                            activeTrackColor = sc.activeFill,
                                            inactiveTrackColor = sc.buttonIdleBorder
                                        )
                                    )
                                }
                            }

                            SettingsCategory.PERFORMANCE -> {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = sc.cardBg,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sc.hairlineBorder)
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            text = "Detected Device Capabilities",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = sc.textPrimary
                                        )
                                        Text(
                                            text = "Tier: ${capabilities.tier.label} • ${capabilities.cpuCores} CPU cores • RAM: ${capabilities.totalRamMb} MB • OpenGL ES ${capabilities.glEsVersion}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "Auto-recommended preset: ${capabilities.recommendedQuality.label} • Low-RAM Flag: ${capabilities.isLowRamDevice}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                            color = sc.info
                                        )
                                    }
                                }
                                SettingSection("Viewport Quality") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ViewportQuality.entries.forEach { q ->
                                            SettingOptionChip(
                                                label = q.label,
                                                selected = settings.viewportQuality == q,
                                                onClick = { onUpdate { it.copy(viewportQuality = q) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Adaptive Viewport Resolution Scaling", settings.adaptiveResolution) { v ->
                                    onUpdate { it.copy(adaptiveResolution = v) }
                                }
                                SettingSection("Texture Preview Limit") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf("512", "1K", "2K", "4K").forEach { lim ->
                                            SettingOptionChip(
                                                label = lim,
                                                selected = settings.texturePreviewLimit == lim,
                                                onClick = { onUpdate { it.copy(texturePreviewLimit = lim) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("FPS Cap") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(30, 60).forEach { fps ->
                                            SettingOptionChip(
                                                label = "$fps FPS",
                                                selected = settings.fpsCap == fps,
                                                onClick = { onUpdate { it.copy(fpsCap = fps) } }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsCategory.AUTOSAVE -> {
                                SettingToggle("Enable Local Autosave", settings.autosaveEnabled) { v ->
                                    onUpdate { it.copy(autosaveEnabled = v) }
                                }
                                SettingSection("Autosave Interval") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(30 to "30 sec", 60 to "1 min", 180 to "3 min", 300 to "5 min").forEach { (sec, lbl) ->
                                            SettingOptionChip(
                                                label = lbl,
                                                selected = settings.autosaveIntervalSec == sec,
                                                onClick = { onUpdate { it.copy(autosaveIntervalSec = sec) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Prompt to Recover Unsaved Snapshots on Relaunch", settings.recoveryPromptEnabled) { v ->
                                    onUpdate { it.copy(recoveryPromptEnabled = v) }
                                }
                                SettingSection("Local Recovery History Limit") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(3, 5, 10).forEach { lim ->
                                            SettingOptionChip(
                                                label = "$lim snapshots",
                                                selected = settings.localRecoveryHistoryLimit == lim,
                                                onClick = { onUpdate { it.copy(localRecoveryHistoryLimit = lim) } }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsCategory.STORAGE -> {
                                val badgeColor = when (folderInfo.status) {
                                    FolderAccessStatus.GRANTED -> sc.success
                                    FolderAccessStatus.REVOKED_OR_INVALID -> sc.danger
                                    FolderAccessStatus.NOT_CONFIGURED -> sc.info
                                }
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = sc.panelElevated,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sc.hairlineBorder)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Scoped Project Folder (SAF)",
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = sc.textPrimary
                                            )
                                            Surface(
                                                color = badgeColor.copy(alpha = 0.14f),
                                                shape = CircleShape,
                                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                                            ) {
                                                Text(
                                                    text = folderInfo.status.label,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = badgeColor,
                                                    modifier = Modifier
                                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                                        .testTag("settings_storage_status_badge")
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Active Folder: ${folderInfo.displayName ?: "Not selected (using app-private storage)"}",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                            color = sc.textPrimary,
                                            modifier = Modifier.testTag("settings_storage_folder_name")
                                        )
                                        folderInfo.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = sc.textSecondary
                                            )
                                        }
                                        Text(
                                            text = "HEAVEN EDITOR STUDIO requests access strictly to the folder you pick via Android Storage Access Framework (ACTION_OPEN_DOCUMENT_TREE). We never request broad storage or media library permissions.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = onSelectProjectFolder,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = sc.activeFill,
                                                    contentColor = sc.onActiveFill
                                                ),
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_change_project_folder_button")
                                            ) {
                                                Text(
                                                    text = if (folderInfo.status == FolderAccessStatus.GRANTED) {
                                                        "Change Project Folder"
                                                    } else {
                                                        "Select HEAVEN EDITOR STUDIO Folder"
                                                    }
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    onVerifyProjectFolder()
                                                    statusNotice = "Verified folder permission"
                                                },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    containerColor = sc.buttonIdleFill,
                                                    contentColor = sc.textPrimary
                                                ),
                                                border = BorderStroke(1.dp, sc.strongBorder),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_verify_project_folder_button")
                                            ) {
                                                Text("Verify Access")
                                            }
                                            if (!folderInfo.treeUriString.isNullOrBlank()) {
                                                OutlinedButton(
                                                    onClick = {
                                                        onDisconnectProjectFolder()
                                                        statusNotice = "Folder disconnected"
                                                    },
                                                    shape = CircleShape,
                                                    colors = ButtonDefaults.outlinedButtonColors(
                                                        containerColor = sc.buttonIdleFill,
                                                        contentColor = sc.danger
                                                    ),
                                                    border = BorderStroke(1.dp, sc.danger.copy(alpha = 0.5f)),
                                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_clear_project_folder_button")
                                                ) {
                                                    Text("Disconnect")
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SettingsCategory.PROJECT_DEFAULTS -> {
                                SettingSection("Default 2D Canvas Size") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(1080 to 1080, 1920 to 1080, 2048 to 2048, 3840 to 2160).forEach { (w, h) ->
                                            SettingOptionChip(
                                                label = "${w}×${h}",
                                                selected = settings.default2DWidth == w && settings.default2DHeight == h,
                                                onClick = { onUpdate { it.copy(default2DWidth = w, default2DHeight = h) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("Default 3D Units") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SceneUnits.entries.forEach { u ->
                                            SettingOptionChip(
                                                label = u.label,
                                                selected = settings.default3DUnits == u,
                                                onClick = { onUpdate { it.copy(default3DUnits = u) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("Project Naming Template") {
                                    OutlinedTextField(
                                        value = settings.defaultNamingTemplate,
                                        onValueChange = { v -> onUpdate { it.copy(defaultNamingTemplate = v) } },
                                        singleLine = true,
                                        label = { Text("Prefix") },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = sc.textPrimary,
                                            unfocusedTextColor = sc.textPrimary,
                                            focusedBorderColor = sc.activeFill,
                                            unfocusedBorderColor = sc.strongBorder,
                                            focusedLabelColor = sc.textPrimary,
                                            unfocusedLabelColor = sc.textSecondary,
                                            cursorColor = sc.activeFill
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            SettingsCategory.EXPORT_DEFAULTS -> {
                                SettingSection("Default Export Format") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ExportFormatsCatalog.allFormats.take(5).forEach { fmt ->
                                            SettingOptionChip(
                                                label = fmt.extension.uppercase(),
                                                selected = settings.defaultExportFormatId == fmt.id,
                                                onClick = { onUpdate { it.copy(defaultExportFormatId = fmt.id) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("Default Texture Size") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf("512", "1K", "2K", "4K").forEach { sz ->
                                            SettingOptionChip(
                                                label = sz,
                                                selected = settings.defaultExportTextureSize == sz,
                                                onClick = { onUpdate { it.copy(defaultExportTextureSize = sz) } }
                                            )
                                        }
                                    }
                                }
                                SettingSection("Default 3D Axis Preset") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf("Y-Up / Right-Handed", "Z-Up / Blender-Style", "Y-Up / Left-Handed").forEach { ax ->
                                            SettingOptionChip(
                                                label = ax,
                                                selected = settings.defaultExportAxisPreset == ax,
                                                onClick = { onUpdate { it.copy(defaultExportAxisPreset = ax) } }
                                            )
                                        }
                                    }
                                }
                                SettingToggle("Include Rigging / Skin Weights by Default", settings.defaultExportIncludeRigging) { v ->
                                    onUpdate { it.copy(defaultExportIncludeRigging = v) }
                                }
                                SettingToggle("Include Animation by Default", settings.defaultExportIncludeAnimation) { v ->
                                    onUpdate { it.copy(defaultExportIncludeAnimation = v) }
                                }
                                SettingToggle("Triangulate Geometry by Default", settings.defaultExportTriangulate) { v ->
                                    onUpdate { it.copy(defaultExportTriangulate = v) }
                                }
                            }

                            SettingsCategory.KEYBOARD_SHORTCUTS -> {
                                SettingToggle("Enable External Keyboard Shortcuts", settings.externalKeyboardEnabled) { v ->
                                    onUpdate { it.copy(externalKeyboardEnabled = v) }
                                }
                                SettingToggle("Swap Ctrl+Y / Ctrl+Shift+Z Redo Mapping", settings.swapUndoShortcuts) { v ->
                                    onUpdate { it.copy(swapUndoShortcuts = v) }
                                }
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = sc.cardBg,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sc.hairlineBorder)
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            text = "Shortcut Reference (Offline)",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = sc.textPrimary
                                        )
                                        Text(
                                            text = "Ctrl+Z: Undo  •  Ctrl+Shift+Z: Redo  •  Ctrl+S: Save",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "3D: G (Move), R (Rotate), S (Scale), Tab (Object/Edit), Space (Play/Pause)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                    }
                                }
                            }

                            SettingsCategory.ACCESSIBILITY -> {
                                SettingToggle("High-Contrast Studio Palette", settings.highContrast) { v ->
                                    onUpdate { it.copy(highContrast = v) }
                                }
                                SettingToggle("Larger Touch Targets (≥ 52 dp)", settings.largerTouchTargets) { v ->
                                    onUpdate { it.copy(largerTouchTargets = v) }
                                }
                                SettingToggle("Reduced Motion (Minimize UI Transitions)", settings.reducedMotion) { v ->
                                    onUpdate { it.copy(reducedMotion = v) }
                                }
                            }

                            SettingsCategory.ABOUT -> {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = sc.panelElevated,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sc.hairlineBorder)
                                ) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = "HEAVEN EDITOR STUDIO",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = sc.textPrimary
                                        )
                                        Text(
                                            text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Alpha Channel • Image & Video Editor Foundation",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "Launcher Name: HEAVEN ES • Brand: HEAVEN • Slug: heaven-editor-studio",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "Initial Target: Android • Planned Targets: Windows, macOS, iOS",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "Package ID: ${BuildConfig.APPLICATION_ID}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 4.dp),
                                            color = sc.hairlineBorder
                                        )
                                        Text(
                                            text = "Architecture & Credits",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = sc.textPrimary
                                        )
                                        Text(
                                            text = "• Shared C++23 Core (core/) & Android JNI Bridge (platform/android/)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "• Modular Image & Video Engine Interfaces (modules/image/, modules/video/)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "• Kotlin + Jetpack Compose Material 3 UI",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "• AndroidX Room & Preferences DataStore (100% Local Persistence)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                        Text(
                                            text = "• Bundled Fonts: Inter & JetBrains Mono",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textSecondary
                                        )
                                    }
                                }
                            }

                            SettingsCategory.RESET -> {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = sc.danger.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sc.danger.copy(alpha = 0.55f))
                                ) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(
                                            text = "Reset Preferences",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = sc.danger
                                        )
                                        Text(
                                            text = "Restore all appearance, workspace, performance, and interaction preferences back to factory defaults. Your local projects will NOT be deleted.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = sc.textPrimary
                                        )
                                        Button(
                                            onClick = { showResetConfirm = true },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = sc.danger,
                                                contentColor = Color.White
                                            ),
                                            shape = CircleShape,
                                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_reset_all_button")
                                        ) {
                                            Text(
                                                text = "Reset All Settings",
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        ConfirmationDialog(
            title = "Reset All Settings?",
            message = "All global preferences will return to their default values.",
            confirmLabel = "Reset",
            isDestructive = true,
            onConfirm = {
                onResetAll()
                showResetConfirm = false
                statusNotice = "All settings reset to defaults"
            },
            onDismiss = { showResetConfirm = false }
        )
    }
}

@Composable
private fun SettingSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = sc.panelElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = sc.textPrimary
            )
            content()
        }
    }
}

@Composable
private fun SettingOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        color = if (selected) sc.activeFill else sc.buttonIdleFill,
        shape = CircleShape,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) sc.activeFill else sc.buttonIdleBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = sc.onActiveFill,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) sc.onActiveFill else sc.buttonIdleLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) },
        color = sc.panelElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = sc.textPrimary,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            )
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = sc.onActiveFill,
                    checkedTrackColor = sc.activeFill,
                    checkedBorderColor = sc.activeFill,
                    uncheckedThumbColor = sc.textSecondary,
                    uncheckedTrackColor = sc.buttonIdleFill,
                    uncheckedBorderColor = sc.strongBorder
                )
            )
        }
    }
}
