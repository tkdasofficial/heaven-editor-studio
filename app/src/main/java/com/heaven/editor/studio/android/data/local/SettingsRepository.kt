package com.heaven.editor.studio.android.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.heaven.editor.studio.android.domain.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "heaven_studio_prefs")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val UI_SCALE = floatPreferencesKey("ui_scale")
        val DENSITY_MODE = stringPreferencesKey("density_mode")
        val SHOW_ICON_LABELS = booleanPreferencesKey("show_icon_labels")
        val PANEL_BEHAVIOR = stringPreferencesKey("panel_behavior")
        val VIEWPORT_LAYOUT_MODE = stringPreferencesKey("viewport_layout_mode")
        val DEFAULT_GRID = booleanPreferencesKey("default_grid")
        val DEFAULT_PROJECTION = stringPreferencesKey("default_projection")
        val GESTURE_MAPPING = stringPreferencesKey("gesture_mapping")
        val INVERT_ORBIT_Y = booleanPreferencesKey("invert_orbit_y")
        val LONG_PRESS = stringPreferencesKey("long_press")
        val DEFAULT_PRECISION = booleanPreferencesKey("default_precision")
        val TOUCH_SENSITIVITY = floatPreferencesKey("touch_sensitivity")
        val VIEWPORT_QUALITY = stringPreferencesKey("viewport_quality")
        val ADAPTIVE_RES = booleanPreferencesKey("adaptive_res")
        val TEXTURE_LIMIT = stringPreferencesKey("texture_limit")
        val FPS_CAP = intPreferencesKey("fps_cap")
        val AUTOSAVE_ENABLED = booleanPreferencesKey("autosave_enabled")
        val AUTOSAVE_INTERVAL = intPreferencesKey("autosave_interval")
        val RECOVERY_PROMPT = booleanPreferencesKey("recovery_prompt")
        val RECOVERY_LIMIT = intPreferencesKey("recovery_limit")
        val DEFAULT_2D_WIDTH = intPreferencesKey("default_2d_width")
        val DEFAULT_2D_HEIGHT = intPreferencesKey("default_2d_height")
        val DEFAULT_3D_UNITS = stringPreferencesKey("default_3d_units")
        val DEFAULT_NAMING = stringPreferencesKey("default_naming")
        val DEFAULT_EXPORT_FMT = stringPreferencesKey("default_export_fmt")
        val DEFAULT_EXPORT_TEX = stringPreferencesKey("default_export_tex")
        val DEFAULT_EXPORT_AXIS = stringPreferencesKey("default_export_axis")
        val DEFAULT_EXPORT_INC_TEX = booleanPreferencesKey("default_export_inc_tex")
        val DEFAULT_EXPORT_INC_MAT = booleanPreferencesKey("default_export_inc_mat")
        val DEFAULT_EXPORT_INC_RIG = booleanPreferencesKey("default_export_inc_rig")
        val DEFAULT_EXPORT_INC_ANIM = booleanPreferencesKey("default_export_inc_anim")
        val DEFAULT_EXPORT_POLY_RED = intPreferencesKey("default_export_poly_red")
        val DEFAULT_EXPORT_SCALE = floatPreferencesKey("default_export_scale")
        val DEFAULT_EXPORT_TRI = booleanPreferencesKey("default_export_tri")
        val EXTERNAL_KB = booleanPreferencesKey("external_kb")
        val SWAP_UNDO = booleanPreferencesKey("swap_undo")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val LARGER_TARGETS = booleanPreferencesKey("larger_targets")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val USER_SKELETON_TEMPLATES = stringPreferencesKey("user_skeleton_templates")
        val USER_MATERIAL_TEMPLATES = stringPreferencesKey("user_material_templates")
        val PROJECT_FOLDER_TREE_URI = stringPreferencesKey("project_folder_tree_uri")
        val PROJECT_FOLDER_DISPLAY_NAME = stringPreferencesKey("project_folder_display_name")
        val PROJECT_FOLDER_ONBOARDING_DISMISSED = booleanPreferencesKey("project_folder_onboarding_dismissed")
        val PROJECT_FOLDER_REVOKED_DISMISSED = booleanPreferencesKey("project_folder_revoked_dismissed")
    }

    data class StoredProjectFolderPrefs(
        val treeUriString: String? = null,
        val displayName: String? = null,
        val onboardingDismissed: Boolean = false,
        val revokedNoticeDismissed: Boolean = false
    )

    private val cachedCapabilities: DeviceCapabilities by lazy {
        DeviceCapabilities.detect(context)
    }

    val settingsFlow: Flow<AppSettings> = context.studioDataStore.data.map { p ->
        val caps = cachedCapabilities
        AppSettings(
            themeMode = enumOrDefault(p[Keys.THEME_MODE], ThemeMode.DARK),
            uiScale = p[Keys.UI_SCALE] ?: 1.0f,
            densityMode = enumOrDefault(p[Keys.DENSITY_MODE], DensityMode.COMFORTABLE),
            showIconLabels = p[Keys.SHOW_ICON_LABELS] ?: false,
            defaultPanelBehavior = enumOrDefault(p[Keys.PANEL_BEHAVIOR], PanelStartupBehavior.AUTO),
            viewportLayoutMode = enumOrDefault(p[Keys.VIEWPORT_LAYOUT_MODE], ViewportLayoutMode.AUTO_FIT),
            defaultGridVisible = p[Keys.DEFAULT_GRID] ?: true,
            defaultViewportProjection = enumOrDefault(p[Keys.DEFAULT_PROJECTION], ProjectionMode.PERSPECTIVE),
            gestureMapping = enumOrDefault(p[Keys.GESTURE_MAPPING], GestureMapping.STANDARD),
            invertOrbitY = p[Keys.INVERT_ORBIT_Y] ?: false,
            longPressBehavior = enumOrDefault(p[Keys.LONG_PRESS], LongPressBehavior.CONTEXT_MENU),
            defaultPrecisionMode = p[Keys.DEFAULT_PRECISION] ?: false,
            touchSensitivity = p[Keys.TOUCH_SENSITIVITY] ?: 1.0f,
            viewportQuality = enumOrDefault(p[Keys.VIEWPORT_QUALITY], caps.recommendedQuality),
            adaptiveResolution = p[Keys.ADAPTIVE_RES] ?: true,
            texturePreviewLimit = p[Keys.TEXTURE_LIMIT] ?: "1K",
            fpsCap = p[Keys.FPS_CAP] ?: 60,
            autosaveEnabled = p[Keys.AUTOSAVE_ENABLED] ?: true,
            autosaveIntervalSec = p[Keys.AUTOSAVE_INTERVAL] ?: 60,
            recoveryPromptEnabled = p[Keys.RECOVERY_PROMPT] ?: true,
            localRecoveryHistoryLimit = p[Keys.RECOVERY_LIMIT] ?: 5,
            default2DWidth = p[Keys.DEFAULT_2D_WIDTH] ?: 1920,
            default2DHeight = p[Keys.DEFAULT_2D_HEIGHT] ?: 1080,
            default3DUnits = enumOrDefault(p[Keys.DEFAULT_3D_UNITS], SceneUnits.METRIC),
            defaultNamingTemplate = p[Keys.DEFAULT_NAMING] ?: "Untitled",
            defaultExportFormatId = p[Keys.DEFAULT_EXPORT_FMT] ?: "hstudio",
            defaultExportTextureSize = p[Keys.DEFAULT_EXPORT_TEX] ?: "1K",
            defaultExportAxisPreset = p[Keys.DEFAULT_EXPORT_AXIS] ?: "Y-Up / Right-Handed",
            defaultExportIncludeTextures = p[Keys.DEFAULT_EXPORT_INC_TEX] ?: true,
            defaultExportIncludeMaterials = p[Keys.DEFAULT_EXPORT_INC_MAT] ?: true,
            defaultExportIncludeRigging = p[Keys.DEFAULT_EXPORT_INC_RIG] ?: true,
            defaultExportIncludeAnimation = p[Keys.DEFAULT_EXPORT_INC_ANIM] ?: true,
            defaultExportPolygonReductionPct = (p[Keys.DEFAULT_EXPORT_POLY_RED] ?: 0).coerceIn(0, 90),
            defaultExportScaleFactor = (p[Keys.DEFAULT_EXPORT_SCALE] ?: 1.0f).coerceIn(0.01f, 100f),
            defaultExportTriangulate = p[Keys.DEFAULT_EXPORT_TRI] ?: false,
            externalKeyboardEnabled = p[Keys.EXTERNAL_KB] ?: true,
            swapUndoShortcuts = p[Keys.SWAP_UNDO] ?: false,
            highContrast = p[Keys.HIGH_CONTRAST] ?: false,
            largerTouchTargets = p[Keys.LARGER_TARGETS] ?: false,
            reducedMotion = p[Keys.REDUCED_MOTION] ?: false
        )
    }

    val recentSearchesFlow: Flow<List<String>> = context.studioDataStore.data.map { p ->
        val raw = p[Keys.RECENT_SEARCHES] ?: return@map emptyList()
        runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.getString(i) }
        }.getOrDefault(emptyList())
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings, current: AppSettings) {
        val next = transform(current)
        context.studioDataStore.edit { p ->
            p[Keys.THEME_MODE] = next.themeMode.name
            p[Keys.UI_SCALE] = next.uiScale
            p[Keys.DENSITY_MODE] = next.densityMode.name
            p[Keys.SHOW_ICON_LABELS] = next.showIconLabels
            p[Keys.PANEL_BEHAVIOR] = next.defaultPanelBehavior.name
            p[Keys.VIEWPORT_LAYOUT_MODE] = next.viewportLayoutMode.name
            p[Keys.DEFAULT_GRID] = next.defaultGridVisible
            p[Keys.DEFAULT_PROJECTION] = next.defaultViewportProjection.name
            p[Keys.GESTURE_MAPPING] = next.gestureMapping.name
            p[Keys.INVERT_ORBIT_Y] = next.invertOrbitY
            p[Keys.LONG_PRESS] = next.longPressBehavior.name
            p[Keys.DEFAULT_PRECISION] = next.defaultPrecisionMode
            p[Keys.TOUCH_SENSITIVITY] = next.touchSensitivity
            p[Keys.VIEWPORT_QUALITY] = next.viewportQuality.name
            p[Keys.ADAPTIVE_RES] = next.adaptiveResolution
            p[Keys.TEXTURE_LIMIT] = next.texturePreviewLimit
            p[Keys.FPS_CAP] = next.fpsCap
            p[Keys.AUTOSAVE_ENABLED] = next.autosaveEnabled
            p[Keys.AUTOSAVE_INTERVAL] = next.autosaveIntervalSec
            p[Keys.RECOVERY_PROMPT] = next.recoveryPromptEnabled
            p[Keys.RECOVERY_LIMIT] = next.localRecoveryHistoryLimit
            p[Keys.DEFAULT_2D_WIDTH] = next.default2DWidth
            p[Keys.DEFAULT_2D_HEIGHT] = next.default2DHeight
            p[Keys.DEFAULT_3D_UNITS] = next.default3DUnits.name
            p[Keys.DEFAULT_NAMING] = next.defaultNamingTemplate
            p[Keys.DEFAULT_EXPORT_FMT] = next.defaultExportFormatId
            p[Keys.DEFAULT_EXPORT_TEX] = next.defaultExportTextureSize
            p[Keys.DEFAULT_EXPORT_AXIS] = next.defaultExportAxisPreset
            p[Keys.DEFAULT_EXPORT_INC_TEX] = next.defaultExportIncludeTextures
            p[Keys.DEFAULT_EXPORT_INC_MAT] = next.defaultExportIncludeMaterials
            p[Keys.DEFAULT_EXPORT_INC_RIG] = next.defaultExportIncludeRigging
            p[Keys.DEFAULT_EXPORT_INC_ANIM] = next.defaultExportIncludeAnimation
            p[Keys.DEFAULT_EXPORT_POLY_RED] = next.defaultExportPolygonReductionPct
            p[Keys.DEFAULT_EXPORT_SCALE] = next.defaultExportScaleFactor
            p[Keys.DEFAULT_EXPORT_TRI] = next.defaultExportTriangulate
            p[Keys.EXTERNAL_KB] = next.externalKeyboardEnabled
            p[Keys.SWAP_UNDO] = next.swapUndoShortcuts
            p[Keys.HIGH_CONTRAST] = next.highContrast
            p[Keys.LARGER_TARGETS] = next.largerTouchTargets
            p[Keys.REDUCED_MOTION] = next.reducedMotion
        }
    }

    suspend fun resetAllSettings() {
        context.studioDataStore.edit { p ->
            val savedSearches = p[Keys.RECENT_SEARCHES]
            p.clear()
            if (savedSearches != null) p[Keys.RECENT_SEARCHES] = savedSearches
        }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        context.studioDataStore.edit { p ->
            val current = p[Keys.RECENT_SEARCHES]?.let { raw ->
                runCatching {
                    val arr = JSONArray(raw)
                    List(arr.length()) { i -> arr.getString(i) }
                }.getOrDefault(emptyList())
            } ?: emptyList()
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) }).take(6)
            p[Keys.RECENT_SEARCHES] = JSONArray(updated).toString()
        }
    }

    val userSkeletonTemplatesFlow: Flow<List<SkeletonTemplate>> = context.studioDataStore.data.map { p ->
        val raw = p[Keys.USER_SKELETON_TEMPLATES] ?: return@map emptyList()
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                ProjectJsonCodec.decodeSkeletonTemplateJson(arr.getString(i))
            }
        }.getOrDefault(emptyList())
    }

    suspend fun saveUserSkeletonTemplates(templates: List<SkeletonTemplate>) {
        val customOnly = templates.filter { !it.isBuiltIn }
        context.studioDataStore.edit { p ->
            val arr = JSONArray()
            customOnly.forEach { tpl ->
                arr.put(ProjectJsonCodec.encodeSkeletonTemplateJson(tpl))
            }
            p[Keys.USER_SKELETON_TEMPLATES] = arr.toString()
        }
    }

    val userMaterialTemplatesFlow: Flow<List<MaterialLibraryTemplate>> = context.studioDataStore.data.map { p ->
        val raw = p[Keys.USER_MATERIAL_TEMPLATES] ?: return@map emptyList()
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                ProjectJsonCodec.decodeMaterialTemplateJson(arr.getString(i))
            }
        }.getOrDefault(emptyList())
    }

    suspend fun saveUserMaterialTemplates(templates: List<MaterialLibraryTemplate>) {
        context.studioDataStore.edit { p ->
            val arr = JSONArray()
            templates.forEach { tpl ->
                arr.put(ProjectJsonCodec.encodeMaterialTemplateJson(tpl))
            }
            p[Keys.USER_MATERIAL_TEMPLATES] = arr.toString()
        }
    }

    val projectFolderPrefsFlow: Flow<StoredProjectFolderPrefs> = context.studioDataStore.data.map { p ->
        StoredProjectFolderPrefs(
            treeUriString = p[Keys.PROJECT_FOLDER_TREE_URI]?.takeIf { it.isNotBlank() },
            displayName = p[Keys.PROJECT_FOLDER_DISPLAY_NAME]?.takeIf { it.isNotBlank() },
            onboardingDismissed = p[Keys.PROJECT_FOLDER_ONBOARDING_DISMISSED] ?: false,
            revokedNoticeDismissed = p[Keys.PROJECT_FOLDER_REVOKED_DISMISSED] ?: false
        )
    }

    suspend fun saveProjectFolderPrefs(
        treeUriString: String?,
        displayName: String?,
        onboardingDismissed: Boolean = true,
        revokedNoticeDismissed: Boolean = false
    ) {
        context.studioDataStore.edit { p ->
            if (treeUriString.isNullOrBlank()) {
                p.remove(Keys.PROJECT_FOLDER_TREE_URI)
                p.remove(Keys.PROJECT_FOLDER_DISPLAY_NAME)
            } else {
                p[Keys.PROJECT_FOLDER_TREE_URI] = treeUriString
                if (!displayName.isNullOrBlank()) {
                    p[Keys.PROJECT_FOLDER_DISPLAY_NAME] = displayName
                } else {
                    p.remove(Keys.PROJECT_FOLDER_DISPLAY_NAME)
                }
            }
            p[Keys.PROJECT_FOLDER_ONBOARDING_DISMISSED] = onboardingDismissed
            p[Keys.PROJECT_FOLDER_REVOKED_DISMISSED] = revokedNoticeDismissed
        }
    }

    suspend fun setProjectFolderOnboardingDismissed(dismissed: Boolean) {
        context.studioDataStore.edit { p ->
            p[Keys.PROJECT_FOLDER_ONBOARDING_DISMISSED] = dismissed
        }
    }

    suspend fun setProjectFolderRevokedDismissed(dismissed: Boolean) {
        context.studioDataStore.edit { p ->
            p[Keys.PROJECT_FOLDER_REVOKED_DISMISSED] = dismissed
        }
    }

    suspend fun clearRecentSearches() {
        context.studioDataStore.edit { p -> p.remove(Keys.RECENT_SEARCHES) }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T {
        if (name.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }
}
