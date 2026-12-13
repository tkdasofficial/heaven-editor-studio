package com.heaven.editor.studio.android.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.AdaptiveScalabilityConfig
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.ui.components.BadgeTone
import com.heaven.editor.studio.android.ui.components.CapabilityBadge
import com.heaven.editor.studio.android.ui.components.StudioActionButton
import com.heaven.editor.studio.android.ui.components.StudioCategoryRow
import com.heaven.editor.studio.android.ui.components.StudioCollapsibleGroup
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioPanelHeader
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.AxisXColor
import com.heaven.editor.studio.android.ui.theme.AxisYColor
import com.heaven.editor.studio.android.ui.theme.AxisZColor
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DUiState
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// =========================================================================
// LEFT SIDE PANEL — Dynamic In-Panel Navigation (Creation & Scene Structure)
// =========================================================================

@Composable
internal fun LeftPanelContainer3D(
    width: Dp,
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    selectedObjects: List<SceneObject3D>,
    primarySelected: SceneObject3D?,
    reducedMotion: Boolean,
    viewModel: WorkspaceViewModel,
    leftScrollStates: Map<LeftPanelPage3D, ScrollState> = emptyMap(),
    hierarchyListState: LazyListState = rememberLazyListState(),
    animTabScrollStates: Map<AnimWorkspaceSubTab, ScrollState> = emptyMap()
) {
    val sc = LocalStudioColors.current
    val page = ui3D.currentLeftPage
    val isSubPage = ui3D.leftNavStack.size > 1

    Surface(
        modifier = Modifier
            .requiredWidth(width)
            .fillMaxHeight()
            .clipToBounds()
            .testTag("left_panel_container"),
        color = sc.panelBg,
        shadowElevation = 10.dp
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (isSubPage) {
                    PanelNavHeader3D(
                        title = if (page == LeftPanelPage3D.PRIMITIVE_SETTINGS) ui3D.pendingPrimitive.label else page.title,
                        showBack = true,
                        backTestTag = "left_panel_back",
                        onBack = { viewModel.navigateLeftBack3D() }
                    )
                }

                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            fadeIn(tween(150, easing = FastOutSlowInEasing)) togetherWith
                                fadeOut(tween(100, easing = FastOutSlowInEasing))
                        }
                    },
                    label = "leftPanelNav"
                ) { targetPage ->
                    val pageScroll = leftScrollStates[targetPage] ?: rememberScrollState()
                    when (targetPage) {
                        LeftPanelPage3D.MAIN_MENU -> LeftMainMenu3D(scene, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.OBJECT_CREATION -> LeftObjectCreationPage3D(viewModel, pageScroll)
                        LeftPanelPage3D.PRIMITIVE_SHAPES -> LeftPrimitiveShapesPage3D(viewModel, pageScroll)
                        LeftPanelPage3D.PRIMITIVE_SETTINGS -> LeftPrimitiveSettingsPage3D(ui3D.pendingPrimitive, viewModel, pageScroll)
                        LeftPanelPage3D.PROCEDURAL_CREATE -> LeftProceduralCreatePage3D(primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.CURVE_SPLINE -> LeftCurveSplinePage3D(primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.CHARACTER_STUDIO -> LeftCharacterStudioPage3D(viewModel, pageScroll)
                        LeftPanelPage3D.VEHICLE_STUDIO -> LeftVehicleStudioPage3D(viewModel, pageScroll)
                        LeftPanelPage3D.ENVIRONMENT_STUDIO -> LeftEnvironmentStudioPage3D(viewModel, pageScroll)
                        LeftPanelPage3D.SCENE_HIERARCHY -> LeftSceneHierarchyPage3D(ui3D, scene, viewModel, hierarchyListState)
                        LeftPanelPage3D.OBJECT_SELECTION -> LeftObjectSelectionPage3D(scene, selectedObjects, viewModel, pageScroll)
                        LeftPanelPage3D.EDIT_MODE -> LeftEditModePage3D(ui3D, scene, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.MESH_EDITING -> LeftMeshEditingPage3D(ui3D, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.BOOLEAN_HARD_SURFACE -> LeftBooleanHardSurfacePage3D(ui3D, scene, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.SCULPTING -> LeftSculptingPage3D(ui3D, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.MODIFIERS -> LeftModifiersPage3D(primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.RETOPOLOGY_CLEANUP -> LeftRetopologyCleanupPage3D(primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.SKELETON_STUDIO -> LeftSkeletonStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.RIGGING_STUDIO -> LeftRiggingStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.IK_CONSTRAINTS_STUDIO -> LeftIkConstraintsStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.RIG_VALIDATION_POSE -> LeftRigValidationPosePage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.UV_UNWRAP_STUDIO -> LeftUvUnwrapStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.UV_SEAMS_ISLANDS -> LeftUvSeamsIslandsPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.UV_PACK_DENSITY -> LeftUvPackDensityPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.UV_VALIDATION_PREP -> LeftUvValidationPrepPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.MATERIAL_STUDIO -> LeftMaterialStudioPage3D(ui3D, scene, primarySelected, viewModel, pageScroll)
                        LeftPanelPage3D.TEXTURE_PAINT_STUDIO -> LeftTexturePaintStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.TEXTURE_BAKE_STUDIO -> LeftTextureBakeStudioPage3D(ui3D, scene, viewModel, pageScroll)
                        LeftPanelPage3D.ANIMATION_STUDIO -> LeftAnimationStudioPage3D(ui3D, scene, primarySelected, viewModel, pageScroll, animTabScrollStates)
                    }
                }
            }
            VerticalDivider(color = sc.hairlineBorder)
        }
    }
}

@Composable
private fun LeftMainMenu3D(
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val isMesh = primarySelected?.kind == ObjectKind3D.MESH
    val boneTotal = scene.objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }?.armatureData?.bones?.size
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        PanelCategoryRow3D(
            icon = Icons.Outlined.AddBox,
            title = "Create",
            testTag = "left_cat_object_creation",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.OBJECT_CREATION) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Category,
            title = "Primitives (14)",
            testTag = "left_cat_primitive_shapes",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.PRIMITIVE_SHAPES) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.AutoFixHigh,
            title = "Procedural & Array",
            testTag = "left_cat_procedural_create",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.PROCEDURAL_CREATE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Timeline,
            title = "Curves & Splines",
            testTag = "left_cat_curve_spline",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.CURVE_SPLINE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.AccessibilityNew,
            title = "Character Studio",
            testTag = "left_cat_character_studio",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.CHARACTER_STUDIO) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.DirectionsCar,
            title = "Vehicle Studio",
            testTag = "left_cat_vehicle_studio",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.VEHICLE_STUDIO) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Park,
            title = "Environment Studio",
            testTag = "left_cat_environment_studio",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.ENVIRONMENT_STUDIO) }
        )

        PanelCategoryRow3D(
            icon = Icons.Outlined.AccountTree,
            title = "Hierarchy",
            trailingCount = if (scene.objects.isNotEmpty()) "${scene.objects.size}" else null,
            testTag = "left_cat_scene_hierarchy",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.SCENE_HIERARCHY) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.SelectAll,
            title = "Selection",
            testTag = "left_cat_object_selection",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.OBJECT_SELECTION) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Edit,
            title = "Edit Mode",
            enabled = isMesh,
            testTag = "left_cat_edit_mode",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.EDIT_MODE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Build,
            title = "Mesh Tools",
            enabled = isMesh,
            testTag = "left_cat_mesh_editing",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.MESH_EDITING) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.JoinInner,
            title = "Boolean & Hard Surface",
            enabled = isMesh,
            testTag = "left_cat_boolean_hs",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.BOOLEAN_HARD_SURFACE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Gesture,
            title = "Sculpting (19)",
            enabled = isMesh,
            testTag = "left_cat_sculpting",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.SCULPTING) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Layers,
            title = "Modifiers (15)",
            trailingCount = if (primarySelected != null && isMesh && primarySelected.modifiers.isNotEmpty()) "${primarySelected.modifiers.size}" else null,
            enabled = isMesh,
            testTag = "left_cat_modifiers",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.MODIFIERS) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.AutoAwesomeMosaic,
            title = "Retopo & Cleanup",
            enabled = isMesh,
            testTag = "left_cat_retopology",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.RETOPOLOGY_CLEANUP) }
        )

        PanelCategoryRow3D(
            icon = Icons.Outlined.Accessibility,
            title = "Skeleton & Bones",
            trailingCount = boneTotal?.let { "$it" },
            testTag = "left_cat_skeleton_studio",
            onClick = {
                viewModel.set3DMode(Mode3D.SKELETON)
                viewModel.navigateLeft3D(LeftPanelPage3D.SKELETON_STUDIO)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Brush,
            title = "Rigging & Weights",
            testTag = "left_cat_rigging_studio",
            onClick = {
                viewModel.set3DMode(Mode3D.RIGGING)
                viewModel.navigateLeft3D(LeftPanelPage3D.RIGGING_STUDIO)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Hub,
            title = "IK / FK & Constraints",
            testTag = "left_cat_ik_constraints",
            onClick = {
                viewModel.set3DMode(Mode3D.SKELETON)
                viewModel.navigateLeft3D(LeftPanelPage3D.IK_CONSTRAINTS_STUDIO)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.VerifiedUser,
            title = "Validation & Pose Test",
            testTag = "left_cat_rig_validation",
            onClick = {
                viewModel.set3DMode(Mode3D.RIGGING)
                viewModel.navigateLeft3D(LeftPanelPage3D.RIG_VALIDATION_POSE)
            }
        )

        PanelCategoryRow3D(
            icon = Icons.Outlined.Texture,
            title = "UV Unwrap Studio",
            testTag = "left_cat_uv_unwrap_studio",
            onClick = {
                viewModel.set3DMode(Mode3D.UV_EDIT)
                viewModel.navigateLeft3D(LeftPanelPage3D.UV_UNWRAP_STUDIO)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.ContentCut,
            title = "Seams & Islands",
            testTag = "left_cat_uv_seams_islands",
            onClick = {
                viewModel.set3DMode(Mode3D.UV_EDIT)
                viewModel.navigateLeft3D(LeftPanelPage3D.UV_SEAMS_ISLANDS)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.GridView,
            title = "UV Pack & Density",
            testTag = "left_cat_uv_pack_density",
            onClick = {
                viewModel.set3DMode(Mode3D.UV_EDIT)
                viewModel.navigateLeft3D(LeftPanelPage3D.UV_PACK_DENSITY)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.FactCheck,
            title = "UV Validation & Prep",
            testTag = "left_cat_uv_validation_prep",
            onClick = {
                viewModel.set3DMode(Mode3D.UV_EDIT)
                viewModel.navigateLeft3D(LeftPanelPage3D.UV_VALIDATION_PREP)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Palette,
            title = "Material Studio",
            trailingCount = if (scene.materials.isNotEmpty()) "${scene.materials.size}" else null,
            testTag = "left_cat_material_studio",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.MATERIAL_STUDIO) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Brush,
            title = "Texture & 3D Paint",
            trailingCount = if (scene.textures.isNotEmpty()) "${scene.textures.size}" else null,
            testTag = "left_cat_texture_paint_studio",
            onClick = {
                viewModel.set3DMode(Mode3D.TEXTURE_PAINT)
                viewModel.navigateLeft3D(LeftPanelPage3D.TEXTURE_PAINT_STUDIO)
            }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Layers,
            title = "Texture Baking & ORM",
            testTag = "left_cat_texture_bake_studio",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.TEXTURE_BAKE_STUDIO) }
        )

        PanelCategoryRow3D(
            icon = Icons.Outlined.Animation,
            title = "Animation Studio",
            trailingCount = if (scene.animationClips.isNotEmpty()) "${scene.animationClips.size}" else null,
            testTag = "left_cat_animation_studio",
            onClick = {
                viewModel.set3DMode(Mode3D.ANIMATE)
                viewModel.navigateLeft3D(LeftPanelPage3D.ANIMATION_STUDIO)
            }
        )
    }
}

@Composable
private fun LeftObjectCreationPage3D(
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PanelCategoryRow3D(
            icon = Icons.Outlined.Category,
            title = "Primitives (14 Shapes)",
            testTag = "left_sub_primitives",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.PRIMITIVE_SHAPES) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.AutoFixHigh,
            title = "Procedural, Lathe & Array",
            testTag = "left_sub_procedural",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.PROCEDURAL_CREATE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Timeline,
            title = "Curves & Splines",
            testTag = "left_sub_curves",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.CURVE_SPLINE) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.AccessibilityNew,
            title = "Human Character Studio",
            testTag = "left_sub_character",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.CHARACTER_STUDIO) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.DirectionsCar,
            title = "Sports Hypercar Studio",
            testTag = "left_sub_vehicle",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.VEHICLE_STUDIO) }
        )
        PanelCategoryRow3D(
            icon = Icons.Outlined.Park,
            title = "Environment Studio",
            testTag = "left_sub_environment",
            onClick = { viewModel.navigateLeft3D(LeftPanelPage3D.ENVIRONMENT_STUDIO) }
        )
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Lights")
        LightType.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { lt ->
                    PanelActionButton3D(
                        label = lt.label,
                        onClick = { viewModel.addLight3D(lt) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Camera")
        PanelActionButton3D(
            label = "Add Camera",
            icon = Icons.Outlined.Videocam,
            onClick = { viewModel.addCamera3D() },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun LeftPrimitiveShapesPage3D(
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        PrimitiveType.entries.forEach { prim ->
            PanelCategoryRow3D(
                icon = Icons.Outlined.ViewInAr,
                title = prim.label,
                testTag = "add_primitive_${prim.name.lowercase()}",
                onClick = { viewModel.openPrimitiveSettings3D(prim) }
            )
        }
    }
}

@Composable
private fun LeftPrimitiveSettingsPage3D(
    primitive: PrimitiveType,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var paramA by remember(primitive) { mutableStateOf(primitive.defaultParamA) }
    var paramB by remember(primitive) { mutableStateOf(primitive.defaultParamB) }
    var width by remember(primitive) { mutableStateOf(primitive.defaultParamA) }
    var height by remember(primitive) { mutableStateOf(primitive.defaultParamA) }
    var depth by remember(primitive) { mutableStateOf(primitive.defaultParamA) }
    var innerRadius by remember(primitive) { mutableStateOf(primitive.defaultParamA * 0.55f) }
    var rings by remember(primitive) { mutableStateOf(12) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(primitive.label, style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)

            Text("${primitive.paramALabel}: ${String.format(Locale.US, "%.2f m", paramA)}", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
            Slider(
                value = paramA.coerceIn(0.25f, 50f),
                onValueChange = {
                    paramA = it
                    width = it; height = it; depth = it
                    innerRadius = (it * 0.55f).coerceAtMost(it - 0.05f)
                },
                valueRange = 0.25f..50f
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(1f to "1m", 5f to "5m", 25f to "25m", 100f to "100m").forEach { (sz, lbl) ->
                    StudioSegmentedTab(
                        label = lbl,
                        selected = abs(paramA - sz) < 0.05f,
                        onClick = {
                            paramA = sz; width = sz; height = sz; depth = sz
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Text("${primitive.paramBLabel}: $paramB", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
            Slider(value = paramB.toFloat(), onValueChange = { paramB = it.toInt() }, valueRange = 1f..32f)

            if (primitive == PrimitiveType.CUBE || primitive == PrimitiveType.PLANE || primitive == PrimitiveType.GRID) {
                Text("Width / Height / Depth", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                Text("W: ${String.format(Locale.US, "%.2fm", width)}  H: ${String.format(Locale.US, "%.2fm", height)}  D: ${String.format(Locale.US, "%.2fm", depth)}", style = StudioMonoTextStyle, color = sc.textPrimary)
                Slider(value = width.coerceIn(0.2f, 20f), onValueChange = { width = it }, valueRange = 0.2f..20f)
                Slider(value = height.coerceIn(0.2f, 20f), onValueChange = { height = it }, valueRange = 0.2f..20f)
                Slider(value = depth.coerceIn(0.2f, 20f), onValueChange = { depth = it }, valueRange = 0.2f..20f)
            }
            if (primitive == PrimitiveType.TUBE || primitive == PrimitiveType.TORUS) {
                Text("Inner / Minor Radius: ${String.format(Locale.US, "%.2fm", innerRadius)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                Slider(value = innerRadius.coerceIn(0.05f, 10f), onValueChange = { innerRadius = it }, valueRange = 0.05f..10f)
            }
            if (primitive == PrimitiveType.UV_SPHERE || primitive == PrimitiveType.TORUS) {
                Text("Rings: $rings", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                Slider(value = rings.toFloat(), onValueChange = { rings = it.toInt() }, valueRange = 4f..32f)
            }
        }

        Button(
            onClick = {
                val params = PrimitiveParams(
                    width = width,
                    height = height,
                    depth = depth,
                    radius = paramA,
                    innerRadius = innerRadius,
                    segments = paramB,
                    rings = rings,
                    resolution = paramB,
                    subdivisions = paramB,
                    sides = paramB.coerceAtLeast(3)
                )
                viewModel.addPrimitive3D(primitive, paramA, paramB, params)
            },
            colors = ButtonDefaults.buttonColors(containerColor = sc.activeFill, contentColor = sc.onActiveFill),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).testTag("confirm_add_primitive")
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add ${primitive.label}", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun LeftSceneHierarchyPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    listState: LazyListState = rememberLazyListState()
) {
    val sc = LocalStudioColors.current
    if (scene.objects.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Empty Scene", style = MaterialTheme.typography.titleSmall, color = sc.textPrimary)
                Button(
                    onClick = { viewModel.addPrimitive3D(PrimitiveType.CUBE) },
                    colors = ButtonDefaults.buttonColors(containerColor = sc.activeFill, contentColor = sc.onActiveFill),
                    shape = CircleShape
                ) { Text("Add Cube") }
            }
        }
        return
    }
    var hierarchyMultiSelect by remember { mutableStateOf(false) }
    val primaryId = ui3D.primarySelectedObjectId ?: ui3D.selectedObjectIds.firstOrNull()
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${scene.objects.size} Object(s) · ${ui3D.selectedObjectIds.size} Selected",
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary
            )
            StudioSegmentedTab(
                label = "Multi",
                selected = hierarchyMultiSelect,
                onClick = { hierarchyMultiSelect = !hierarchyMultiSelect },
                modifier = Modifier.testTag("hierarchy_multiselect_toggle")
            )
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(scene.objects, key = { it.id }) { obj ->
                val isSel = obj.id in ui3D.selectedObjectIds
                val isPrimary = isSel && obj.id == primaryId
                val rowBorderColor = when {
                    isPrimary -> sc.selectionPrimary
                    isSel -> sc.selectionSecondary
                    else -> sc.buttonIdleBorder
                }
                val rowBgColor = when {
                    isPrimary -> sc.buttonHoverFill
                    isSel -> sc.buttonHoverFill.copy(alpha = 0.72f)
                    else -> sc.buttonIdleFill
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.selectObject3D(obj.id, multiSelect = hierarchyMultiSelect) }
                        .testTag("outliner_obj_${obj.id}"),
                    color = rowBgColor,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(if (isPrimary) 1.75.dp else if (isSel) 1.5.dp else 1.dp, rowBorderColor)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = when (obj.kind) {
                                ObjectKind3D.LIGHT -> Icons.Outlined.LightMode
                                ObjectKind3D.CAMERA -> Icons.Outlined.Videocam
                                ObjectKind3D.EMPTY -> Icons.Outlined.FolderOpen
                                ObjectKind3D.CURVE -> Icons.Outlined.Timeline
                                ObjectKind3D.MESH -> Icons.Outlined.ViewInAr
                                ObjectKind3D.ARMATURE -> Icons.Outlined.AccessibilityNew
                            },
                            contentDescription = obj.kind.label,
                            tint = when {
                                isPrimary -> sc.selectionPrimary
                                isSel -> sc.selectionSecondary
                                else -> sc.textSecondary
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (isSel) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (isPrimary) sc.selectionPrimary else sc.selectionSecondary)
                                    )
                                }
                                Text(
                                    obj.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = sc.textPrimary,
                                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val parentTag = if (obj.parentId != null) " · Child" else ""
                            Text("${obj.kind.label}$parentTag", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        IconButton(
                            onClick = { viewModel.updateObjectById3D(obj.id, "Toggled visibility") { it.copy(isVisible = !it.isVisible) } },
                            modifier = Modifier.size(30.dp).clip(CircleShape)
                        ) {
                            Icon(
                                if (obj.isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                "Toggle Visibility",
                                tint = if (obj.isVisible) sc.textPrimary else sc.textDisabled,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.updateObjectById3D(obj.id, "Toggled lock") { it.copy(isLocked = !it.isLocked) } },
                            modifier = Modifier.size(30.dp).clip(CircleShape)
                        ) {
                            Icon(
                                if (obj.isLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                                "Toggle Lock",
                                tint = if (obj.isLocked) sc.textPrimary else sc.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeftObjectSelectionPage3D(
    scene: Workspace3DDocument,
    selectedObjects: List<SceneObject3D>,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "${selectedObjects.size} of ${scene.objects.size} object(s) selected",
            style = MaterialTheme.typography.labelSmall,
            color = sc.textSecondary
        )
        PanelActionButton3D("Select All", Icons.Outlined.SelectAll, { viewModel.selectAll3D() }, Modifier.fillMaxWidth())
        PanelActionButton3D("Clear Selection", Icons.Outlined.Deselect, { viewModel.clearSelection3D() }, Modifier.fillMaxWidth())
        PanelActionButton3D("Invert Selection", Icons.Outlined.Flip, { viewModel.invertSelection3D() }, Modifier.fillMaxWidth())
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Select by Type")
        PanelActionButton3D("Select Meshes", Icons.Outlined.ViewInAr, { viewModel.selectByKind3D(ObjectKind3D.MESH) }, Modifier.fillMaxWidth())
        PanelActionButton3D("Select Lights", Icons.Outlined.LightMode, { viewModel.selectByKind3D(ObjectKind3D.LIGHT) }, Modifier.fillMaxWidth())
        PanelActionButton3D("Select Cameras", Icons.Outlined.Videocam, { viewModel.selectByKind3D(ObjectKind3D.CAMERA) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun LeftEditModePage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    selected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab(
                label = "Object Mode",
                selected = ui3D.mode == Mode3D.OBJECT,
                onClick = { viewModel.set3DMode(Mode3D.OBJECT) },
                modifier = Modifier.weight(1f).testTag("mode3d_object")
            )
            StudioSegmentedTab(
                label = "Edit Mode",
                selected = ui3D.mode == Mode3D.EDIT,
                enabled = selected?.kind == ObjectKind3D.MESH,
                onClick = { viewModel.set3DMode(Mode3D.EDIT) },
                modifier = Modifier.weight(1f).testTag("mode3d_edit")
            )
        }
        StudioSectionLabel("Component Selection")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            EditSelectionMode.entries.forEach { sm ->
                StudioSegmentedTab(
                    label = sm.label,
                    selected = ui3D.editSelectionMode == sm,
                    onClick = { viewModel.setEditSelectionMode(sm) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        StudioOnOffToggle(
            label = "Box Select",
            checked = ui3D.boxSelectMode,
            onCheckedChange = { on -> if (on != ui3D.boxSelectMode) viewModel.toggleBoxSelectMode3D() },
            testTag = "edit_box_select_toggle"
        )
        StudioSegmentedTab(
            label = "Select All",
            selected = false,
            onClick = { viewModel.selectAllComponents3D() },
            modifier = Modifier.fillMaxWidth()
        )
        StudioSectionLabel("Topology Selection")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Edge Loop", onClick = { viewModel.selectEdgeLoop3D() }, modifier = Modifier.weight(1f))
            PanelActionButton3D("Edge Ring", onClick = { viewModel.selectEdgeRing3D() }, modifier = Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Linked", onClick = { viewModel.selectLinked3D() }, modifier = Modifier.weight(1f))
            PanelActionButton3D("Grow", onClick = { viewModel.growSelection3D() }, modifier = Modifier.weight(1f))
            PanelActionButton3D("Shrink", onClick = { viewModel.shrinkSelection3D() }, modifier = Modifier.weight(1f))
        }
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Symmetry & Precision")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Mirror X", ui3D.mirrorX, { viewModel.setEditSymmetry(x = !ui3D.mirrorX) }, Modifier.weight(1f))
            StudioSegmentedTab("Y", ui3D.mirrorY, { viewModel.setEditSymmetry(y = !ui3D.mirrorY) })
            StudioSegmentedTab("Z", ui3D.mirrorZ, { viewModel.setEditSymmetry(z = !ui3D.mirrorZ) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Proportional", ui3D.proportionalEditing, { viewModel.setProportionalEditing(!ui3D.proportionalEditing) }, Modifier.weight(1f))
            StudioSegmentedTab("Magnifier", ui3D.selectionMagnifier, { viewModel.toggleSelectionMagnifier() }, Modifier.weight(1f))
        }
        StudioSegmentedTab(
            label = "Display Normals",
            selected = scene.showNormals,
            onClick = { viewModel.update3DScene("Toggled Normals") { it.copy(showNormals = !it.showNormals) } },
            modifier = Modifier.fillMaxWidth()
        )
        if (selected != null) {
            val diag = remember(selected) { viewModel.inspectMeshDiagnostics3D(selected) }
            if (diag != null) {
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Mesh Diagnostics", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                        Text("Selected: ${ui3D.selectedVertices.size}v / ${ui3D.selectedEdges.size}e / ${ui3D.selectedFaces.size}f", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                        Text("Verts: ${diag.vertices} • Edges: ${diag.edges} • Faces: ${diag.faces}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        Text("Non-Manifold: ${diag.nonManifoldEdges} • Holes: ${diag.holeBoundaryEdges}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun LeftMeshEditingPage3D(
    ui3D: Workspace3DUiState,
    selected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val isMesh = selected != null && selected.kind == ObjectKind3D.MESH
        if (isMesh || ui3D.mode == Mode3D.EDIT) {
            StudioOnOffToggle(
                label = "Edit Mode",
                checked = ui3D.mode == Mode3D.EDIT,
                onCheckedChange = { on ->
                    if (on) {
                        if (isMesh) viewModel.set3DMode(Mode3D.EDIT)
                    } else {
                        viewModel.set3DMode(Mode3D.OBJECT)
                    }
                },
                enabled = isMesh || ui3D.mode == Mode3D.EDIT,
                testTag = "mesh_edit_mode_toggle"
            )
        }
        if (!isMesh) {
            Text("Select a mesh object to use mesh editing tools.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }
        Text("Tool Amount: ${String.format(Locale.US, "%.2f", ui3D.editAmount)} · Cuts / Segments: ${ui3D.editSegments}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = ui3D.editAmount.coerceIn(-1f, 1.5f), onValueChange = { viewModel.updateEditToolParams(amount = it) }, valueRange = -1f..1.5f)
        Slider(value = ui3D.editSegments.toFloat().coerceIn(1f, 8f), onValueChange = { viewModel.updateEditToolParams(segments = it.toInt()) }, valueRange = 1f..8f)
        Text("Bevel Profile Convexity: ${String.format(Locale.US, "%.2f", ui3D.bevelProfile)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(
            value = ui3D.bevelProfile.coerceIn(0.05f, 1.0f),
            onValueChange = { viewModel.updateEditToolParams(bevelProfile = it) },
            valueRange = 0.05f..1.0f,
            modifier = Modifier.testTag("edit_bevel_profile_slider")
        )

        StudioSectionLabel("Mesh & Topology Operations")
        EditTool3D.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { tool ->
                    PanelActionButton3D(
                        label = tool.label,
                        onClick = { viewModel.triggerEditTool(tool) },
                        modifier = Modifier.weight(1f).testTag("edit_tool_${tool.name.lowercase()}")
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LeftSculptingPage3D(
    ui3D: Workspace3DUiState,
    selected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Sculpt Brushes (${SculptBrushType.entries.size})", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
        val isMesh = selected != null && selected.kind == ObjectKind3D.MESH
        if (isMesh || ui3D.mode == Mode3D.SCULPT) {
            StudioOnOffToggle(
                label = "Sculpt Mode",
                checked = ui3D.mode == Mode3D.SCULPT,
                onCheckedChange = { on ->
                    if (on) {
                        if (isMesh) viewModel.set3DMode(Mode3D.SCULPT)
                    } else {
                        viewModel.set3DMode(Mode3D.OBJECT)
                    }
                },
                enabled = isMesh || ui3D.mode == Mode3D.SCULPT,
                testTag = "sculpt_mode_toggle"
            )
        }
        SculptBrushType.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { brush ->
                    StudioSegmentedTab(
                        label = brush.label,
                        selected = ui3D.activeSculptBrush == brush,
                        onClick = { viewModel.selectSculptBrush(brush) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)
        Text("Brush Radius: ${String.format(Locale.US, "%.2f", ui3D.sculptBrushSize)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = ui3D.sculptBrushSize, onValueChange = { viewModel.updateSculptSettings(size = it) }, valueRange = 0.1f..1.5f)
        Text("Strength: ${String.format(Locale.US, "%.2f", ui3D.sculptBrushStrength)}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
        Slider(value = ui3D.sculptBrushStrength, onValueChange = { viewModel.updateSculptSettings(strength = it) }, valueRange = 0.05f..1.0f)

        Text("Falloff Curve", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SculptFalloffType.entries.forEach { fo ->
                StudioSegmentedTab(
                    label = fo.label,
                    selected = ui3D.sculptFalloff == fo,
                    onClick = { viewModel.updateSculptSettings(falloff = fo) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text("Symmetry Axes", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Sym X", ui3D.sculptSymmetryX, { viewModel.updateSculptSettings(symX = !ui3D.sculptSymmetryX) }, Modifier.weight(1f))
            StudioSegmentedTab("Sym Y", ui3D.sculptSymmetryY, { viewModel.updateSculptSettings(symY = !ui3D.sculptSymmetryY) }, Modifier.weight(1f))
            StudioSegmentedTab("Sym Z", ui3D.sculptSymmetryZ, { viewModel.updateSculptSettings(symZ = !ui3D.sculptSymmetryZ) }, Modifier.weight(1f))
        }

        StudioOnOffToggle(
            label = "Dyntopo Dynamic Subdiv",
            checked = ui3D.sculptDyntopo,
            onCheckedChange = { on -> viewModel.updateSculptSettings(dyntopo = on) },
            testTag = "sculpt_dyntopo_toggle"
        )
        if (ui3D.sculptDyntopo) {
            Text("Dyntopo Detail Size: ${String.format(Locale.US, "%.2f", ui3D.sculptDyntopoDetail)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(value = ui3D.sculptDyntopoDetail, onValueChange = { viewModel.updateSculptSettings(dyntopoDetail = it) }, valueRange = 0.05f..0.4f)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PanelActionButton3D("Invert Mask", onClick = { viewModel.applySculptMaskAction("INVERT") }, modifier = Modifier.weight(1f))
            PanelActionButton3D("Smooth Mask", onClick = { viewModel.applySculptMaskAction("SMOOTH") }, modifier = Modifier.weight(1f))
            PanelActionButton3D("Clear", onClick = { viewModel.applySculptMaskAction("CLEAR") }, modifier = Modifier.weight(1f))
        }

        Text("Voxel Remesh Resolution: ${ui3D.sculptVoxelResolution}^3", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = ui3D.sculptVoxelResolution.toFloat(), onValueChange = { viewModel.updateSculptSettings(voxelRes = it.toInt()) }, valueRange = 8f..24f)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelActionButton3D("Voxel Remesh", onClick = { viewModel.applySculptVoxelRemesh3D() }, modifier = Modifier.weight(1f))
            Button(
                onClick = { viewModel.applySculptPreviewBump() },
                enabled = selected?.kind == ObjectKind3D.MESH,
                colors = ButtonDefaults.buttonColors(
                    containerColor = sc.activeFill,
                    contentColor = sc.onActiveFill,
                    disabledContainerColor = sc.panelElevated,
                    disabledContentColor = sc.textDisabled
                ),
                shape = CircleShape,
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp)
            ) {
                Text("Stroke", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun LeftModifiersPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (primarySelected == null || primarySelected.kind != ObjectKind3D.MESH) {
            Text("Select a mesh object to add modifiers.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }
        StudioSectionLabel("Add Modifier")
        ModifierType.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { mt ->
                    PanelActionButton3D(
                        label = mt.label,
                        onClick = { viewModel.addModifier3D(mt) },
                        modifier = Modifier.weight(1f).testTag("add_mod_${mt.name.lowercase()}")
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Active Stack (${primarySelected.modifiers.size})")
        ModifierStackList3D(primarySelected, viewModel)
    }
}

// =========================================================================
// INDEPENDENT ORGANIZE PANEL — Object & Scene Organization Only
// =========================================================================

@Composable
internal fun OrganizePanelContainer3D(
    width: Dp,
    maxHeight: Dp,
    ui3D: Workspace3DUiState,
    selectedObjects: List<SceneObject3D>,
    viewModel: WorkspaceViewModel,
    onClose: () -> Unit,
    onRequestDeleteConfirm: () -> Unit,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = Modifier
            .width(width)
            .heightIn(max = maxHeight)
            .clipToBounds()
            .testTag("organize_panel_container"),
        color = sc.panelBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder),
        shadowElevation = 12.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(sc.panelElevated)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Organize",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = sc.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                StudioIconButton(
                    icon = Icons.Outlined.Close,
                    label = "Close Organize",
                    testTag = "organize_panel_close",
                    shape = CircleShape,
                    compact = true,
                    onClick = onClose
                )
            }
            HorizontalDivider(color = sc.hairlineBorder)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isIsolated = ui3D.isolatedObjectIds.isNotEmpty()
                StudioOnOffToggle(
                    label = "Isolate Selected",
                    checked = isIsolated,
                    onCheckedChange = { on ->
                        if (on != isIsolated) viewModel.toggleIsolateSelected3D()
                    },
                    enabled = isIsolated || selectedObjects.isNotEmpty(),
                    testTag = "isolate_selected_toggle"
                )
                if (selectedObjects.isEmpty()) {
                    Text("Select one or more objects", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
                } else {
                    PanelActionButton3D("Duplicate Selected", Icons.Outlined.ContentCopy, { viewModel.duplicateSelected3D() }, Modifier.fillMaxWidth())
                    PanelActionButton3D("Align to Origin", Icons.Outlined.MyLocation, { viewModel.alignSelectedToOrigin3D() }, Modifier.fillMaxWidth())
                    PanelActionButton3D("Origin to Geometry", Icons.Outlined.CenterFocusWeak, { viewModel.setOriginToGeometry3D() }, Modifier.fillMaxWidth())
                    PanelActionButton3D("Separate Loose Parts", Icons.Outlined.CallSplit, { viewModel.separateLooseParts3D() }, Modifier.fillMaxWidth())

                    if (selectedObjects.size > 1) {
                        HorizontalDivider(color = sc.hairlineBorder)
                        StudioSectionLabel("Hierarchy & Join")
                        PanelActionButton3D("Group (${selectedObjects.size})", Icons.Outlined.FolderOpen, { viewModel.groupSelected3D() }, Modifier.fillMaxWidth())
                        PanelActionButton3D("Parent to Active", Icons.Outlined.AccountTree, { viewModel.parentSelectedToActive3D() }, Modifier.fillMaxWidth())
                        PanelActionButton3D("Join (Preserve Parts)", Icons.Outlined.MergeType, { viewModel.joinSelected3D(preserveCompound = true) }, Modifier.fillMaxWidth())
                        PanelActionButton3D("Merge Meshes", Icons.Outlined.Layers, { viewModel.joinSelected3D(preserveCompound = false) }, Modifier.fillMaxWidth())
                    }
                    PanelActionButton3D("Ungroup / Unjoin", Icons.Outlined.FolderOff, { viewModel.ungroupSelected3D() }, Modifier.fillMaxWidth())
                    PanelActionButton3D("Clear Parent", Icons.Outlined.LinkOff, { viewModel.unparentSelected3D() }, Modifier.fillMaxWidth())

                    HorizontalDivider(color = sc.hairlineBorder)
                    OutlinedButton(
                        onClick = onRequestDeleteConfirm,
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = sc.cardBg, contentColor = sc.danger),
                        border = BorderStroke(1.dp, sc.danger.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp)
                    ) {
                        Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete Selected")
                    }
                }
            }
        }
    }
}

// =========================================================================
// RIGHT SIDE PANEL — Dynamic Contextual Properties & Settings
// =========================================================================

@Composable
internal fun RightPanelContainer3D(
    width: Dp,
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    settings: AppSettings,
    primarySelected: SceneObject3D?,
    adaptiveConfig: AdaptiveScalabilityConfig,
    reducedMotion: Boolean,
    viewModel: WorkspaceViewModel,
    onUpdateSetting: ((AppSettings) -> AppSettings) -> Unit,
    onRequestDeleteConfirm: () -> Unit,
    rightScrollStates: Map<RightPanelPage3D, ScrollState> = emptyMap()
) {
    val sc = LocalStudioColors.current
    val page = ui3D.currentRightPage
    val isSubPage = ui3D.rightNavStack.size > 1
    val context = androidx.compose.ui.platform.LocalContext.current

    Surface(
        modifier = Modifier
            .requiredWidth(width)
            .fillMaxHeight()
            .clipToBounds()
            .testTag("right_panel_container"),
        color = sc.panelBg,
        shadowElevation = 10.dp
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            VerticalDivider(color = sc.hairlineBorder)
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (isSubPage) {
                    PanelNavHeader3D(
                        title = page.title,
                        showBack = true,
                        backTestTag = "right_panel_back",
                        onBack = { viewModel.navigateRightBack3D() }
                    )
                }

                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            fadeIn(tween(150, easing = FastOutSlowInEasing)) togetherWith
                                fadeOut(tween(100, easing = FastOutSlowInEasing))
                        }
                    },
                    label = "rightPanelNav"
                ) { targetPage ->
                    val pageScroll = rightScrollStates[targetPage] ?: rememberScrollState()
                    when (targetPage) {
                        RightPanelPage3D.MAIN_MENU -> RightMainMenu3D(scene, ui3D, primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.TRANSFORM -> RightTransformPage3D(primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.PIVOT_SNAPPING -> RightPivotSnappingPage3D(scene, primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.GEOMETRY -> RightGeometryPage3D(primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.MATERIAL -> RightMaterialPage3D(ui3D, scene, primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.SHADER_NODES -> RightShaderNodesSummaryPage3D(ui3D, scene, viewModel, pageScroll)
                        RightPanelPage3D.MODIFIER_SETTINGS -> RightModifiersPage3D(primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.BONE_RIG_PROPERTIES -> RightBoneRigPropertiesPage3D(ui3D, scene, viewModel, pageScroll)
                        RightPanelPage3D.UV_PROPERTIES -> RightUvPropertiesPage3D(ui3D, scene, viewModel, pageScroll)
                        RightPanelPage3D.VISIBILITY -> RightVisibilityPage3D(primarySelected, viewModel, onRequestDeleteConfirm, pageScroll)
                        RightPanelPage3D.RENDER_VIEWPORT -> RightRenderViewportPage3D(
                            scene = scene,
                            settings = settings,
                            adaptiveConfig = adaptiveConfig,
                            viewModel = viewModel,
                            onUpdateSetting = onUpdateSetting,
                            scrollState = pageScroll
                        )
                        RightPanelPage3D.ANIMATION -> RightAnimationPage3D(scene, ui3D, primarySelected, viewModel, pageScroll)
                        RightPanelPage3D.AI_CREATE -> {
                            val aiState by viewModel.aiCreate.collectAsStateWithLifecycle()
                            com.heaven.editor.studio.android.ui.components.AiCreatePanel(
                                is3D = true,
                                state = aiState,
                                capabilities = viewModel.deviceCapabilities,
                                onModeSelected = { viewModel.setAiCreateMode(it) },
                                onUpdateOptions = { viewModel.updateAiCreateOptions(it) },
                                onAssignSlotImage = { slotId, uri -> viewModel.assignAiReferenceImage(slotId, uri, context) },
                                onAddExtraAngles = { uris -> viewModel.addAiExtraAngles(uris, context) },
                                onRemoveSlot = { slotId -> viewModel.removeAiSlotImage(slotId) },
                                onRotateSlot = { slotId -> viewModel.rotateAiSlot(slotId) },
                                onFlipSlotH = { slotId -> viewModel.flipAiSlotH(slotId) },
                                onUpdateExtraAzimuth = { slotId, az -> viewModel.updateAiExtraAngleAzimuth(slotId, az) },
                                onGenerate = { viewModel.generateAiAsset(context) },
                                onCancel = { viewModel.cancelAiGeneration() },
                                onInsertPrimary = { viewModel.applyGeneratedAiAssetToWorkspace(is3D = true) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RightMainMenu3D(
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val hasSel = primarySelected != null
    val kind = primarySelected?.kind
    val isMesh = kind == ObjectKind3D.MESH
    val isMeshOrCurve = isMesh || kind == ObjectKind3D.CURVE
    val hasArmature = scene.objects.any { it.kind == ObjectKind3D.ARMATURE }
    val showUv = isMesh || ui3D.mode == Mode3D.UV_EDIT || ui3D.mode == Mode3D.TEXTURE_PAINT
    val showMaterials = isMeshOrCurve || ui3D.mode == Mode3D.TEXTURE_PAINT
    val showRigging = hasArmature && (
        kind == ObjectKind3D.ARMATURE ||
            (isMesh && primarySelected?.rigBinding != null) ||
            ui3D.mode == Mode3D.SKELETON ||
            ui3D.mode == Mode3D.RIGGING ||
            ui3D.mode == Mode3D.ANIMATE ||
            !hasSel
        )
    val showAnimation = hasSel || ui3D.mode == Mode3D.ANIMATE || ui3D.animDockExpanded || scene.animationClips.any { it.tracks.isNotEmpty() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (primarySelected != null) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.OpenWith,
                title = "Transform & Name",
                testTag = "right_cat_transform",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.TRANSFORM) }
            )
            PanelCategoryRow3D(
                icon = Icons.Outlined.GridOn,
                title = "Pivot & Snap",
                testTag = "right_cat_pivot_snapping",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.PIVOT_SNAPPING) }
            )
            PanelCategoryRow3D(
                icon = Icons.Outlined.Visibility,
                title = "Visibility & Lock",
                testTag = "right_cat_visibility",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.VISIBILITY) }
            )
            PanelCategoryRow3D(
                icon = Icons.Outlined.ViewInAr,
                title = when (kind) {
                    ObjectKind3D.LIGHT -> "Light Settings"
                    ObjectKind3D.CAMERA -> "Camera Lens"
                    else -> "Geometry & LOD"
                },
                testTag = "right_cat_geometry",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.GEOMETRY) }
            )
            if (isMesh) {
                PanelCategoryRow3D(
                    icon = Icons.Outlined.Layers,
                    title = "Modifiers",
                    trailingCount = if (primarySelected.modifiers.isNotEmpty()) "${primarySelected.modifiers.size}" else null,
                    testTag = "right_cat_modifiers",
                    onClick = { viewModel.navigateRight3D(RightPanelPage3D.MODIFIER_SETTINGS) }
                )
            }
        }

        if (showUv) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.Texture,
                title = "UV Properties",
                testTag = "right_cat_uv_properties",
                onClick = {
                    viewModel.ensureActiveMeshHasUvData()
                    viewModel.navigateRight3D(RightPanelPage3D.UV_PROPERTIES)
                }
            )
        }

        if (showMaterials) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.Palette,
                title = "Material",
                trailingCount = if (scene.materials.isNotEmpty()) "${scene.materials.size}" else null,
                testTag = "right_cat_material",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.MATERIAL) }
            )
            PanelCategoryRow3D(
                icon = Icons.Outlined.Hub,
                title = "Shader Nodes",
                testTag = "right_cat_shader_nodes",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.SHADER_NODES) }
            )
        }

        if (showRigging) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.Accessibility,
                title = "Bone & Rig Props",
                testTag = "right_cat_bone_rig_props",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.BONE_RIG_PROPERTIES) }
            )
        }

        if (showAnimation) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.Animation,
                title = "Timeline & Keyframes",
                testTag = "right_cat_animation",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.ANIMATION) }
            )
        }

        PanelCategoryRow3D(
            icon = Icons.Outlined.DisplaySettings,
            title = "Viewport & Large World",
            testTag = "right_cat_render_viewport",
            onClick = { viewModel.navigateRight3D(RightPanelPage3D.RENDER_VIEWPORT) }
        )
        if (primarySelected == null && scene.objects.isNotEmpty()) {
            PanelCategoryRow3D(
                icon = Icons.Outlined.GridOn,
                title = "Pivot & Snap",
                testTag = "right_cat_pivot_snapping",
                onClick = { viewModel.navigateRight3D(RightPanelPage3D.PIVOT_SNAPPING) }
            )
        }
    }
}

@Composable
private fun RightTransformPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    if (primarySelected == null) {
        Text("No object selected.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        return
    }
    val t = primarySelected.transform
    val baseDim = (primarySelected.paramA * 2.0)
    var nameInput by remember(primarySelected.id, primarySelected.name) { mutableStateOf(primarySelected.name) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("Name") },
                singleLine = true,
                textStyle = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f).testTag("object_name_input")
            )
            StudioActionButton(
                label = "Set",
                onClick = { viewModel.renameObject3D(primarySelected.id, nameInput) },
                enabled = nameInput.trim().isNotEmpty() && nameInput.trim() != primarySelected.name,
                testTag = "object_rename_apply_btn"
            )
        }

        HorizontalDivider(color = sc.hairlineBorder)
        Text("Position (m)", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
        DoubleTransformEditor(
            objectId = primarySelected.id,
            prefix = "loc",
            x = t.locX,
            y = t.locY,
            z = t.locZ,
            minVal = Double.NEGATIVE_INFINITY,
            quickSteps = listOf(-100.0 to "-100m", -1.0 to "-1m", 1.0 to "+1m", 100.0 to "+100m")
        ) { nx, ny, nz ->
            viewModel.updateSelectedObjects3D("Transform Location") {
                it.copy(transform = it.transform.copy(locX = nx, locY = ny, locZ = nz))
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        Text("Rotation (°)", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
        RotationAxisSliders(
            x = t.rotX,
            y = t.rotY,
            z = t.rotZ,
            onChangeFinished = { viewModel.finishInteractiveEdit3D() }
        ) { rx, ry, rz ->
            viewModel.updateSelectedObjects3D("Transform Rotation", isContinuous = true) {
                it.copy(transform = it.transform.copy(rotX = rx, rotY = ry, rotZ = rz))
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        Text("Scale (×)", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
        DoubleTransformEditor(
            objectId = primarySelected.id,
            prefix = "scale",
            x = t.scaleX,
            y = t.scaleY,
            z = t.scaleZ,
            minVal = 0.001,
            quickSteps = listOf(-0.5 to "-0.5x", 0.5 to "+0.5x", 1.0 to "+1x", 10.0 to "+10x")
        ) { sx, sy, sz ->
            viewModel.updateSelectedObjects3D("Transform Scale") {
                it.copy(transform = it.transform.copy(scaleX = sx, scaleY = sy, scaleZ = sz))
            }
        }

        Surface(
            color = sc.cardBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Dimensions (${primarySelected.kind.label})", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                Text(
                    "W ${formatCompactMeters(baseDim * t.scaleX)} × H ${formatCompactMeters(baseDim * t.scaleY)} × D ${formatCompactMeters(baseDim * t.scaleZ)}",
                    style = StudioMonoTextStyle,
                    color = sc.textSecondary
                )
            }
        }
    }
}

@Composable
private fun RightPivotSnappingPage3D(
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Pivot Mode")
        PivotMode.entries.forEach { pm ->
            StudioSegmentedTab(
                label = pm.label,
                selected = scene.pivotMode == pm,
                onClick = { viewModel.update3DScene("Pivot: ${pm.label}") { it.copy(pivotMode = pm) } },
                modifier = Modifier.fillMaxWidth()
            )
        }
        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Snapping")
        SnapMode.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { sm ->
                    StudioSegmentedTab(
                        label = sm.label,
                        selected = scene.snapMode == sm,
                        onClick = { viewModel.update3DScene("Snap: ${sm.label}") { it.copy(snapMode = sm) } },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (primarySelected != null) {
            HorizontalDivider(color = sc.hairlineBorder)
            PanelActionButton3D(
                label = "Align Selected to Origin",
                icon = Icons.Outlined.MyLocation,
                onClick = { viewModel.alignSelectedToOrigin3D() },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun RightGeometryPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    if (primarySelected == null) {
        Text("Select an object to inspect geometry.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (primarySelected.kind == ObjectKind3D.MESH) {
            val cm = primarySelected.customMesh
            if (cm != null) {
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Custom Reconstructed Mesh", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                        Text("${cm.vertexCount} verts • ${cm.triangleCount} tris", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        if (cm.sourceSummary.isNotBlank()) {
                            Text(cm.sourceSummary, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                    }
                }
            } else {
                StudioSectionLabel("Shape Parameters")
                Text("Base Size/Radius: ${String.format("%.2f m", primarySelected.paramA)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                Slider(
                    value = primarySelected.paramA.coerceIn(0.25f, 50f),
                    onValueChange = { v -> viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(paramA = v) } },
                    onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                    valueRange = 0.25f..50f
                )
            }
            Text("Taper: ${String.format("%.2f", primarySelected.taperFactor)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = primarySelected.taperFactor.coerceIn(-0.85f, 1.5f),
                onValueChange = { v -> viewModel.setTaperSelected3D(v, isContinuous = true) },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = -0.85f..1.5f
            )
            Text("Surface Extrude Offset: ${String.format("%.2f", primarySelected.vertexOffsetScale)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = primarySelected.vertexOffsetScale.coerceIn(-0.5f, 1.25f),
                onValueChange = { v -> viewModel.setExtrudeOffsetSelected3D(v, isContinuous = true) },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = -0.5f..1.25f
            )
            HorizontalDivider(color = sc.hairlineBorder)
            StudioSectionLabel("GPU Instancing & LOD")
            Text("Instances: ${primarySelected.instanceCount} • Spacing: ${formatCompactMeters(primarySelected.instanceSpacing)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(1, 16, 64, 144, 256).forEach { cnt ->
                    StudioSegmentedTab(
                        label = "x$cnt",
                        selected = primarySelected.instanceCount == cnt,
                        onClick = { viewModel.updateObjectById3D(primarySelected.id, "Instances x$cnt") { it.copy(instanceCount = cnt) } },
                        modifier = Modifier.weight(1f).testTag("instance_preset_$cnt")
                    )
                }
            }
            Slider(
                value = primarySelected.instanceSpacing.toFloat().coerceIn(1f, 500f),
                onValueChange = { sp -> viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(instanceSpacing = sp.toDouble()) } },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 1f..500f
            )
            Text("LOD Bias: ${String.format("%.2fx", primarySelected.lodBias)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = primarySelected.lodBias.coerceIn(0.25f, 3.0f),
                onValueChange = { bias -> viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(lodBias = bias) } },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.25f..3.0f
            )
        }

        primarySelected.lightProps?.let { lp ->
            StudioSectionLabel("Light Settings")
            Text("Intensity: ${String.format("%.1f", lp.intensity)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = lp.intensity,
                onValueChange = { v ->
                    viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(lightProps = lp.copy(intensity = v)) }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 0.1f..10f
            )
            StudioSegmentedTab(
                label = "Cast Shadows",
                selected = lp.castShadows,
                onClick = { viewModel.updateObjectById3D(primarySelected.id) { it.copy(lightProps = lp.copy(castShadows = !lp.castShadows)) } },
                modifier = Modifier.fillMaxWidth()
            )
        }

        primarySelected.cameraProps?.let { cp ->
            StudioSectionLabel("Camera Lens & Clipping")
            Text("Focal Length: ${cp.focalLengthMm.toInt()} mm", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = cp.focalLengthMm,
                onValueChange = { v ->
                    viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(cameraProps = cp.copy(focalLengthMm = v)) }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 14f..120f
            )
            Text("FOV: ${cp.fovDeg.toInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            Slider(
                value = cp.fovDeg,
                onValueChange = { v ->
                    viewModel.updateObjectById3D(primarySelected.id, isContinuous = true) { it.copy(cameraProps = cp.copy(fovDeg = v)) }
                },
                onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                valueRange = 20f..110f
            )
        }
    }
}


// (Phase 5 RightMaterialPage3D & RightShaderNodesSummaryPage3D moved to Workspace3DPhase5RightMaterialPanel.kt)


@Composable
private fun RightModifiersPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (primarySelected == null || primarySelected.kind != ObjectKind3D.MESH) {
            Text("Select a mesh to edit modifier settings.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
            return
        }
        ModifierStackList3D(primarySelected, viewModel)
    }
}

@Composable
private fun RightVisibilityPage3D(
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    onRequestDeleteConfirm: () -> Unit,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    if (primarySelected == null) {
        Text("Select an object.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSegmentedTab(
            label = if (primarySelected.isVisible) "Visible in Viewport" else "Hidden in Viewport",
            selected = primarySelected.isVisible,
            onClick = { viewModel.updateObjectById3D(primarySelected.id, "Toggled visibility") { it.copy(isVisible = !it.isVisible) } },
            modifier = Modifier.fillMaxWidth()
        )
        StudioSegmentedTab(
            label = if (primarySelected.isLocked) "Transform Locked" else "Transform Unlocked",
            selected = primarySelected.isLocked,
            onClick = { viewModel.updateObjectById3D(primarySelected.id, "Toggled lock") { it.copy(isLocked = !it.isLocked) } },
            modifier = Modifier.fillMaxWidth()
        )
        HorizontalDivider(color = sc.hairlineBorder)
        OutlinedButton(
            onClick = onRequestDeleteConfirm,
            shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(containerColor = sc.cardBg, contentColor = sc.danger),
            border = BorderStroke(1.dp, sc.danger.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp)
        ) {
            Text("Delete ${primarySelected.name}")
        }
    }
}

@Composable
private fun RightRenderViewportPage3D(
    scene: Workspace3DDocument,
    settings: AppSettings,
    adaptiveConfig: AdaptiveScalabilityConfig,
    viewModel: WorkspaceViewModel,
    onUpdateSetting: ((AppSettings) -> AppSettings) -> Unit,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val worldTelemetry by viewModel.worldTelemetry.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Viewport Layout")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ViewportLayoutMode.entries.forEach { layoutMode ->
                StudioSegmentedTab(
                    label = layoutMode.label,
                    selected = settings.viewportLayoutMode == layoutMode,
                    onClick = { onUpdateSetting { it.copy(viewportLayoutMode = layoutMode) } },
                    modifier = Modifier.weight(1f).testTag("viewport_layout_${layoutMode.name.lowercase()}")
                )
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Shading Mode")
        ViewportDisplayMode.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { dm ->
                    StudioSegmentedTab(
                        label = dm.label,
                        selected = scene.displayMode == dm,
                        onClick = { viewModel.update3DScene("Display: ${dm.label}") { it.copy(displayMode = dm) } },
                        modifier = Modifier.weight(1f).testTag("display_${dm.name.lowercase()}")
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Camera & View Presets")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ProjectionMode.entries.forEach { pm ->
                StudioSegmentedTab(
                    label = pm.label,
                    selected = scene.camera.projection == pm,
                    onClick = { viewModel.update3DScene("Projection: ${pm.label}") { it.copy(camera = it.camera.copy(projection = pm)) } },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        AxisViewPreset.entries.chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { preset ->
                    PanelActionButton3D(
                        label = preset.label,
                        onClick = { viewModel.setCameraPreset3D(preset) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Guides & Background")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab("Grid", scene.showGrid, { viewModel.update3DScene { it.copy(showGrid = !it.showGrid) } }, Modifier.weight(1f))
            StudioSegmentedTab("Axes", scene.showAxes, { viewModel.update3DScene { it.copy(showAxes = !it.showAxes) } }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0xFF303030L, 0xFF141414L, 0xFF0A0A0AL, 0xFF1C1C1CL, 0xFF262626L).forEach { bg ->
                val isSel = scene.environment.backgroundArgb == bg
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(bg))
                        .border(if (isSel) 2.dp else 1.dp, if (isSel) sc.textPrimary else sc.buttonIdleBorder, CircleShape)
                        .clickable { viewModel.update3DScene("Updated background") { it.copy(environment = it.environment.copy(backgroundArgb = bg)) } }
                )
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        Column(modifier = Modifier.testTag("large_world_settings_section"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Large-World Engine", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                CapabilityBadge(adaptiveConfig.qualityTier.label, tone = BadgeTone.INFO)
            }
            val caps = viewModel.deviceCapabilities
            Text(
                "${caps.tier.label} · ${caps.totalRamMb} MB · GL ${caps.glEsVersion} · Horizon ${formatCompactMeters(adaptiveConfig.maxRenderDistanceMeters)}",
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary
            )
            val lw = scene.largeWorld
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Floating Origin", lw.floatingOriginEnabled, {
                    viewModel.update3DScene { it.copy(largeWorld = it.largeWorld.copy(floatingOriginEnabled = !lw.floatingOriginEnabled)) }
                }, Modifier.weight(1f))
                StudioSegmentedTab("Frustum Cull", lw.frustumCullingEnabled, {
                    viewModel.update3DScene { it.copy(largeWorld = it.largeWorld.copy(frustumCullingEnabled = !lw.frustumCullingEnabled)) }
                }, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedTab("Occlusion", lw.occlusionCullingEnabled, {
                    viewModel.update3DScene { it.copy(largeWorld = it.largeWorld.copy(occlusionCullingEnabled = !lw.occlusionCullingEnabled)) }
                }, Modifier.weight(1f))
                StudioSegmentedTab("Auto LOD", lw.lodEnabled, {
                    viewModel.update3DScene { it.copy(largeWorld = it.largeWorld.copy(lodEnabled = !lw.lodEnabled)) }
                }, Modifier.weight(1f))
            }
            StudioSegmentedTab(
                label = "GPU Instancing",
                selected = lw.gpuInstancingEnabled,
                onClick = { viewModel.update3DScene { it.copy(largeWorld = it.largeWorld.copy(gpuInstancingEnabled = !lw.gpuInstancingEnabled)) } },
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf<Pair<Double?, String>>(
                    null to "Auto",
                    2_500.0 to "2.5km",
                    15_000.0 to "15km",
                    100_000.0 to "100km",
                    500_000.0 to "500km"
                ).forEach { (dist, lbl) ->
                    StudioSegmentedTab(
                        label = lbl,
                        selected = lw.customRenderDistanceMeters == dist,
                        onClick = { viewModel.update3DScene("Horizon: $lbl") { it.copy(largeWorld = it.largeWorld.copy(customRenderDistanceMeters = dist)) } }
                    )
                }
            }
            OutlinedButton(
                onClick = { viewModel.requestManualOriginRebase() },
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(containerColor = sc.buttonIdleFill, contentColor = sc.buttonIdleLabel),
                border = BorderStroke(1.dp, sc.buttonIdleBorder),
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 38.dp).testTag("rebase_origin_button")
            ) {
                Icon(Icons.Outlined.MyLocation, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Rebase Origin to Camera", style = MaterialTheme.typography.labelSmall)
            }
            Surface(
                color = sc.buttonIdleFill,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TelemetryRow("Chunks (Active/Loaded)", "${worldTelemetry.totalActiveChunks} / ${worldTelemetry.loadedChunkCount}")
                    TelemetryRow("Visible / Total Inst.", "${worldTelemetry.visibleInstances} / ${worldTelemetry.totalInstances}", sc.success)
                    TelemetryRow("Culled (Dist/Frustum/Occl)", "${worldTelemetry.culledByDistanceOrChunk}/${worldTelemetry.culledByFrustum}/${worldTelemetry.culledByOcclusion}")
                    TelemetryRow("Batches / Rebases", "${worldTelemetry.instancedBatches} / #${worldTelemetry.rebaseCount}")
                }
            }
        }
    }
}

@Composable
private fun RightAnimationPage3D(
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    selectedObject: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    Workspace3DPhase6RightAnimationPage(
        scene = scene,
        ui3D = ui3D,
        selectedObject = selectedObject,
        viewModel = viewModel,
        scrollState = scrollState
    )
}

// =========================================================================
// SHARED PANEL COMPONENTS & HELPERS
// =========================================================================

@Composable
internal fun PanelNavHeader3D(
    title: String,
    showBack: Boolean,
    backTestTag: String,
    onBack: () -> Unit
) {
    StudioPanelHeader(
        title = title,
        showBack = showBack,
        backTestTag = backTestTag,
        onBack = onBack
    )
}

@Composable
internal fun PanelCategoryRow3D(
    icon: ImageVector,
    title: String,
    testTag: String,
    trailingCount: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    StudioCategoryRow(
        icon = icon,
        title = title,
        testTag = testTag,
        trailingCount = trailingCount,
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
internal fun PanelActionButton3D(
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioActionButton(
        label = label,
        icon = icon,
        onClick = onClick,
        modifier = modifier
    )
}

@Composable
internal fun ModifierStackList3D(
    primarySelected: SceneObject3D,
    viewModel: WorkspaceViewModel
) {
    val sc = LocalStudioColors.current
    if (primarySelected.modifiers.isEmpty()) {
        Text("No modifiers applied.", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        return
    }
    primarySelected.modifiers.forEach { mod ->
        Surface(
            color = sc.cardBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder)
        ) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(mod.type.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = sc.textPrimary)
                    Row {
                        IconButton(onClick = { viewModel.toggleModifierEnabled3D(mod.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                            Icon(if (mod.enabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff, "Toggle Modifier", modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { viewModel.moveModifier3D(mod.id, true) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                            Icon(Icons.Outlined.KeyboardArrowUp, "Move Up", modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { viewModel.applyOrRemoveModifier3D(mod.id, apply = false) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                            Icon(Icons.Outlined.Close, "Remove", modifier = Modifier.size(16.dp), tint = sc.danger)
                        }
                    }
                }
                if (mod.type == ModifierType.MIRROR || mod.type == ModifierType.ARRAY || mod.type == ModifierType.SIMPLE_DEFORM || mod.type == ModifierType.DISPLACE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("X", "Y", "Z").forEach { ax ->
                            StudioSegmentedTab(ax, mod.axis == ax, { viewModel.updateModifier3D(mod.id) { it.copy(axis = ax) } })
                        }
                    }
                }
                if (mod.type == ModifierType.ARRAY || mod.type == ModifierType.SUBDIVISION || mod.type == ModifierType.BEVEL || mod.type == ModifierType.SMOOTH) {
                    val maxInt = if (mod.type == ModifierType.SUBDIVISION) 3f else 10f
                    Text("Iterations / Count: ${mod.paramInt}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Slider(value = mod.paramInt.toFloat().coerceIn(1f, maxInt), onValueChange = { v -> viewModel.updateModifier3D(mod.id) { it.copy(paramInt = v.toInt()) } }, valueRange = 1f..maxInt)
                }
                if (mod.type == ModifierType.SOLIDIFY || mod.type == ModifierType.BEVEL || mod.type == ModifierType.DECIMATE || mod.type == ModifierType.DISPLACE || mod.type == ModifierType.WIREFRAME || mod.type == ModifierType.SIMPLE_DEFORM || mod.type == ModifierType.LATTICE_DEFORM) {
                    val range = if (mod.type == ModifierType.DECIMATE) 0.1f..0.95f else 0.02f..1.5f
                    Text("Strength / Factor: ${String.format("%.2f", mod.paramFloat)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Slider(value = mod.paramFloat.coerceIn(range.start, range.endInclusive), onValueChange = { v -> viewModel.updateModifier3D(mod.id) { it.copy(paramFloat = v) } }, valueRange = range)
                }
                if (mod.type == ModifierType.BEVEL) {
                    val profVal = if (mod.paramFloat2 > 0.01f) mod.paramFloat2.coerceIn(0.05f, 1f) else 0.5f
                    Text("Bevel Profile: ${String.format("%.2f", profVal)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Slider(
                        value = profVal,
                        onValueChange = { v -> viewModel.updateModifier3D(mod.id) { it.copy(paramFloat2 = v) } },
                        valueRange = 0.05f..1.0f,
                        modifier = Modifier.testTag("mod_bevel_profile_slider")
                    )
                }
                if (mod.type == ModifierType.BOOLEAN) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        BooleanOperation.entries.forEach { op ->
                            StudioSegmentedTab(
                                label = op.label.take(4),
                                selected = mod.mode.uppercase() == op.name,
                                onClick = { viewModel.updateModifier3D(mod.id) { it.copy(mode = op.name) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                if (mod.type == ModifierType.SIMPLE_DEFORM) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("TWIST", "BEND", "TAPER", "STRETCH").forEach { m ->
                            StudioSegmentedTab(
                                label = m.lowercase().replaceFirstChar { it.uppercase() },
                                selected = mod.mode.ifBlank { "TWIST" }.uppercase() == m,
                                onClick = { viewModel.updateModifier3D(mod.id) { it.copy(mode = m) } },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.applyOrRemoveModifier3D(mod.id, apply = true) },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 34.dp),
                    shape = CircleShape
                ) {
                    Text("Apply to Mesh", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun AxisConstraintPills3D(
    selected: AxisConstraint3D,
    includeAll: Boolean,
    onSelect: (AxisConstraint3D) -> Unit
) {
    val sc = LocalStudioColors.current
    val entries = if (includeAll) AxisConstraint3D.entries else listOf(AxisConstraint3D.X, AxisConstraint3D.Y, AxisConstraint3D.Z)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        entries.forEach { ax ->
            val isSel = selected == ax
            val interactionSource = remember { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val isFocused by interactionSource.collectIsFocusedAsState()
            val isHoverOrFocus = isHovered || isFocused

            val textColor = when {
                isSel -> sc.onActiveFill
                ax == AxisConstraint3D.X -> AxisXColor
                ax == AxisConstraint3D.Y -> AxisYColor
                ax == AxisConstraint3D.Z -> AxisZColor
                isHoverOrFocus -> sc.textPrimary
                else -> sc.buttonIdleLabel
            }
            val bg = when {
                isSel -> sc.activeFill
                isHoverOrFocus -> sc.buttonHoverFill
                else -> sc.buttonIdleFill
            }
            val border = when {
                isSel -> sc.activeFill
                isHoverOrFocus -> sc.buttonHoverBorder
                else -> sc.buttonIdleBorder
            }
            Surface(
                modifier = Modifier
                    .defaultMinSize(minWidth = 30.dp, minHeight = 30.dp)
                    .clip(CircleShape)
                    .hoverable(interactionSource = interactionSource)
                    .focusable(interactionSource = interactionSource)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current
                    ) { onSelect(ax) }
                    .testTag("axis_constraint_${ax.name.lowercase()}"),
                color = bg,
                shape = CircleShape,
                border = BorderStroke(1.dp, border)
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(ax.label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = textColor)
                }
            }
        }
    }
}

@Composable
internal fun OpStepButton(label: String, testTag: String, onClick: () -> Unit) {
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = isHovered || isFocused

    Surface(
        modifier = Modifier
            .defaultMinSize(minHeight = 30.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick
            )
            .testTag(testTag),
        color = if (isHoverOrFocus) sc.buttonHoverFill else sc.buttonIdleFill,
        shape = CircleShape,
        border = BorderStroke(1.dp, if (isHoverOrFocus) sc.buttonHoverBorder else sc.buttonIdleBorder)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (isHoverOrFocus) sc.textPrimary else sc.buttonIdleLabel
            )
        }
    }
}

@Composable
internal fun TelemetryRow(label: String, value: String, valueColor: Color = LocalStudioColors.current.textPrimary) {
    val sc = LocalStudioColors.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(value, style = StudioMonoTextStyle, color = valueColor, maxLines = 1)
    }
}

@Composable
internal fun DoubleTransformEditor(
    objectId: String,
    prefix: String,
    x: Double,
    y: Double,
    z: Double,
    minVal: Double,
    quickSteps: List<Pair<Double, String>>,
    onApply: (Double, Double, Double) -> Unit
) {
    val sc = LocalStudioColors.current
    var xText by remember(objectId, x) { mutableStateOf(formatEditableDouble(x)) }
    var yText by remember(objectId, y) { mutableStateOf(formatEditableDouble(y)) }
    var zText by remember(objectId, z) { mutableStateOf(formatEditableDouble(z)) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AxisNumericField("X", AxisXColor, xText, "${prefix}_x_input") { raw ->
            xText = raw
            raw.toDoubleOrNull()?.let { parsed ->
                if (parsed.isFinite() && parsed >= minVal) onApply(parsed, y, z)
            }
        }
        AxisNumericField("Y", AxisYColor, yText, "${prefix}_y_input") { raw ->
            yText = raw
            raw.toDoubleOrNull()?.let { parsed ->
                if (parsed.isFinite() && parsed >= minVal) onApply(x, parsed, z)
            }
        }
        AxisNumericField("Z", AxisZColor, zText, "${prefix}_z_input") { raw ->
            zText = raw
            raw.toDoubleOrNull()?.let { parsed ->
                if (parsed.isFinite() && parsed >= minVal) onApply(x, y, parsed)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            quickSteps.forEach { (delta, label) ->
                OutlinedButton(
                    onClick = {
                        if (prefix == "scale") {
                            onApply((x + delta).coerceAtLeast(minVal), (y + delta).coerceAtLeast(minVal), (z + delta).coerceAtLeast(minVal))
                        } else {
                            onApply(x + delta, y, z)
                        }
                    },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 28.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = sc.buttonIdleFill, contentColor = sc.buttonIdleLabel),
                    border = BorderStroke(1.dp, sc.buttonIdleBorder),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)
                ) {
                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun AxisNumericField(
    axisLabel: String,
    axisColor: Color,
    text: String,
    testTag: String,
    onTextChange: (String) -> Unit
) {
    val sc = LocalStudioColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(axisLabel, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = axisColor, modifier = Modifier.width(16.dp))
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = StudioMonoTextStyle.copy(color = sc.textPrimary),
            modifier = Modifier.weight(1f).testTag(testTag)
        )
    }
}

@Composable
internal fun RotationAxisSliders(
    x: Float,
    y: Float,
    z: Float,
    onChangeFinished: () -> Unit = {},
    onChange: (Float, Float, Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AxisSingleSlider("Rot X", AxisXColor, x, -180f..180f, onChangeFinished) { onChange(it, y, z) }
        AxisSingleSlider("Rot Y", AxisYColor, y, -180f..180f, onChangeFinished) { onChange(x, it, z) }
        AxisSingleSlider("Rot Z", AxisZColor, z, -180f..180f, onChangeFinished) { onChange(x, y, it) }
    }
}

@Composable
private fun AxisSingleSlider(
    label: String,
    color: Color,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChangeFinished: () -> Unit = {},
    onChange: (Float) -> Unit
) {
    val sc = LocalStudioColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.width(42.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).height(26.dp)
        )
        Text("${value.roundToInt()}°", style = StudioMonoTextStyle, color = sc.textPrimary, modifier = Modifier.width(38.dp))
    }
}

internal fun axisUnitVector(axis: AxisConstraint3D): Triple<Double, Double, Double> = when (axis) {
    AxisConstraint3D.X -> Triple(1.0, 0.0, 0.0)
    AxisConstraint3D.Y -> Triple(0.0, 1.0, 0.0)
    AxisConstraint3D.Z -> Triple(0.0, 0.0, 1.0)
    AxisConstraint3D.ALL -> Triple(1.0, 1.0, 1.0)
}

internal fun nudgeAxisTransform(
    vm: WorkspaceViewModel,
    tool: TransformTool3D,
    dx: Double,
    dy: Double,
    dz: Double,
    moveStepMeters: Double
) {
    vm.updateSelectedObjects3D("${tool.label} Nudge") { obj ->
        val t = obj.transform
        val next = when (tool) {
            TransformTool3D.MOVE -> t.copy(
                locX = t.locX + dx * moveStepMeters,
                locY = t.locY + dy * moveStepMeters,
                locZ = t.locZ + dz * moveStepMeters
            )
            TransformTool3D.ROTATE -> t.copy(
                rotX = t.rotX + (dx * 15.0).toFloat(),
                rotY = t.rotY + (dy * 15.0).toFloat(),
                rotZ = t.rotZ + (dz * 15.0).toFloat()
            )
            TransformTool3D.SCALE -> t.copy(
                scaleX = (t.scaleX + dx * 0.1).coerceAtLeast(0.001),
                scaleY = (t.scaleY + dy * 0.1).coerceAtLeast(0.001),
                scaleZ = (t.scaleZ + dz * 0.1).coerceAtLeast(0.001)
            )
            TransformTool3D.SELECT -> t
        }
        obj.copy(transform = next)
    }
}

internal fun formatCompactMeters(meters: Double): String {
    val absM = abs(meters)
    val sign = if (meters < 0) "-" else ""
    return when {
        absM >= 1_000.0 -> "${sign}${String.format("%.1fkm", absM / 1_000.0)}"
        absM >= 10.0 -> "${sign}${String.format("%.0fm", absM)}"
        else -> "${sign}${String.format("%.1fm", absM)}"
    }
}

internal fun formatEditableDouble(value: Double): String {
    if (!value.isFinite()) return "0"
    val rounded = kotlin.math.round(value * 1000.0) / 1000.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
}
