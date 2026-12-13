package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.StudioIconButton
import com.heaven.editor.studio.android.ui.components.StudioOnOffToggle
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Left Panel Animation Studio Page routing cleanly across all Phase 6 animation tools.
 */
@Composable
fun LeftAnimationStudioPage3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState(),
    tabScrollStates: Map<AnimWorkspaceSubTab, ScrollState> = emptyMap()
) {
    val sc = LocalStudioColors.current
    val studioTabs = remember {
        listOf(
            AnimWorkspaceSubTab.CLIPS,
            AnimWorkspaceSubTab.LAYERS,
            AnimWorkspaceSubTab.POSES,
            AnimWorkspaceSubTab.CHARACTER_RETARGET,
            AnimWorkspaceSubTab.FACIAL_LIPSYNC,
            AnimWorkspaceSubTab.SHAPE_KEYS,
            AnimWorkspaceSubTab.MECHANICAL,
            AnimWorkspaceSubTab.STATE_MACHINE,
            AnimWorkspaceSubTab.BAKE_CLEANUP
        )
    }
    val activeTab = if (ui3D.animRightSubTab in studioTabs) ui3D.animRightSubTab else AnimWorkspaceSubTab.CLIPS

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 130.dp
        val spacing = if (maxHeight < 210.dp) 4.dp else 6.dp
        val pageScrollModifier = if (isCompactHeight) {
            Modifier.fillMaxSize().verticalScroll(scrollState)
        } else {
            Modifier.fillMaxSize()
        }

        Column(modifier = pageScrollModifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
            // Animation Mode & Timeline Dock Toggles
            StudioOnOffToggle(
                label = "Animate Mode",
                checked = ui3D.mode == Mode3D.ANIMATE,
                onCheckedChange = { on -> viewModel.set3DMode(if (on) Mode3D.ANIMATE else Mode3D.OBJECT) },
                testTag = "anim_mode_toggle_btn"
            )
            StudioOnOffToggle(
                label = "Timeline Dock",
                checked = ui3D.animDockExpanded,
                onCheckedChange = { on -> viewModel.setAnimDockExpanded(on) },
                testTag = "anim_dock_toggle"
            )

            // Studio section pill selector
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                studioTabs.forEach { tab ->
                    StudioSegmentedTab(
                        label = when (tab) {
                            AnimWorkspaceSubTab.CLIPS -> "Clips"
                            AnimWorkspaceSubTab.LAYERS -> "Layers"
                            AnimWorkspaceSubTab.POSES -> "Poses"
                            AnimWorkspaceSubTab.CHARACTER_RETARGET -> "Mocap"
                            AnimWorkspaceSubTab.FACIAL_LIPSYNC -> "Facial"
                            AnimWorkspaceSubTab.SHAPE_KEYS -> "Morphs"
                            AnimWorkspaceSubTab.MECHANICAL -> "Drivers"
                            AnimWorkspaceSubTab.STATE_MACHINE -> "States"
                            AnimWorkspaceSubTab.BAKE_CLEANUP -> "Bake"
                            else -> tab.label
                        },
                        selected = activeTab == tab,
                        onClick = { viewModel.setAnimRightSubTab(tab) },
                        modifier = Modifier.testTag("anim_studio_tab_${tab.name.lowercase()}")
                    )
                }
            }

            HorizontalDivider(color = sc.hairlineBorder)

            val contentBoxModifier = if (isCompactHeight) {
                Modifier.fillMaxWidth()
            } else {
                Modifier.weight(1f).fillMaxWidth()
            }
            Box(modifier = contentBoxModifier) {
                val innerScroll = !isCompactHeight
                val activeTabScroll = tabScrollStates[activeTab] ?: rememberScrollState()
                when (activeTab) {
                    AnimWorkspaceSubTab.CLIPS -> ClipsAndMarkersPanel3D(scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.LAYERS -> LayersAndMasksPanel3D(ui3D, scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.POSES -> PoseLibraryPanel3D(scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.CHARACTER_RETARGET -> CharacterAndRetargetPanel3D(ui3D, scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.FACIAL_LIPSYNC -> FacialAndLipSyncPanel3D(ui3D, scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.SHAPE_KEYS -> ShapeKeysStudioPanel3D(scene, primarySelected, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.MECHANICAL -> MechanicalDriversPanel3D(scene, primarySelected, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.STATE_MACHINE -> StateMachinePanel3D(ui3D, scene, viewModel, innerScroll, activeTabScroll)
                    AnimWorkspaceSubTab.BAKE_CLEANUP -> BakeAndCleanupPanel3D(ui3D, viewModel, innerScroll, activeTabScroll)
                    else -> Unit
                }
            }
        }
    }
}

/**
 * Upgraded Right Animation Page preserving existing testTags (`tl3d_start`, `tl3d_play`,
 * `tl3d_end`, `tl3d_insert_keyframe`) and exposing Phase 6 interpolation & studio shortcuts.
 */
@Composable
fun Workspace3DPhase6RightAnimationPage(
    scene: Workspace3DDocument,
    ui3D: Workspace3DUiState,
    selectedObject: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var interpolation by remember { mutableStateOf(KeyframeInterpolationType.BEZIER) }
    val activeClip = remember(scene.animationClips, scene.activeClipId) {
        Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "${activeClip.name} · Frame ${scene.currentFrame} / ${activeClip.endFrame} (${activeClip.fps} fps)",
            style = MaterialTheme.typography.labelMedium,
            color = sc.textPrimary
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioIconButton(Icons.Outlined.SkipPrevious, "Start", "tl3d_start", compact = true, onClick = { viewModel.scrubFrame3D(activeClip.startFrame) })
            StudioIconButton(
                icon = if (ui3D.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                label = if (ui3D.isPlaying) "Pause" else "Play",
                testTag = "tl3d_play",
                selected = ui3D.isPlaying,
                shape = CircleShape,
                compact = true,
                onClick = { viewModel.togglePlayback3D() }
            )
            StudioIconButton(Icons.Outlined.SkipNext, "End", "tl3d_end", compact = true, onClick = { viewModel.scrubFrame3D(activeClip.endFrame) })
            StudioSegmentedTab("Loop", activeClip.loopEnabled, { viewModel.updateActiveClipTiming3D(loopEnabled = !activeClip.loopEnabled) }, Modifier.weight(1f))
        }
        Slider(
            value = scene.currentFrame.toFloat().coerceIn(activeClip.startFrame.toFloat(), activeClip.endFrame.coerceAtLeast(activeClip.startFrame + 1).toFloat()),
            onValueChange = {
                viewModel.notifyInteraction3D()
                viewModel.scrubFrame3D(it.roundToInt())
            },
            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
            valueRange = activeClip.startFrame.toFloat()..activeClip.endFrame.coerceAtLeast(activeClip.startFrame + 1).toFloat()
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(KeyframeInterpolationType.LINEAR, KeyframeInterpolationType.BEZIER, KeyframeInterpolationType.STEPPED).forEach { interp ->
                StudioSegmentedTab(
                    label = when (interp) {
                        KeyframeInterpolationType.STEPPED -> "Step"
                        else -> interp.label
                    },
                    selected = interpolation == interp,
                    onClick = { interpolation = interp },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { viewModel.insertSmartKeyframe3D(interpolation) },
                enabled = selectedObject != null || scene.materials.isNotEmpty(),
                modifier = Modifier.weight(1f).testTag("tl3d_insert_keyframe"),
                shape = CircleShape
            ) { Text("+ Keyframe", style = MaterialTheme.typography.labelSmall) }
            OutlinedButton(
                onClick = { viewModel.deleteKeyframeAtCurrentFrame3D() },
                enabled = selectedObject != null,
                modifier = Modifier.weight(1f),
                shape = CircleShape
            ) { Text("- Keyframe", style = MaterialTheme.typography.labelSmall) }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioSegmentedTab(
                label = "Auto-Key",
                selected = scene.animPreferences.autoKeyEnabled,
                onClick = { viewModel.toggleAutoKey3D() },
                modifier = Modifier.weight(1f)
            )
            StudioSegmentedTab(
                label = "Open Dock",
                selected = ui3D.animDockExpanded,
                onClick = { viewModel.setAnimDockExpanded(!ui3D.animDockExpanded) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun ClipsAndMarkersPanel3D(
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    var newClipName by remember { mutableStateOf("") }
    var markerName by remember { mutableStateOf("") }
    var eventName by remember { mutableStateOf("") }
    var customFpsText by remember(activeClip.id, activeClip.fps) { mutableStateOf(activeClip.fps.toString()) }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Animation Clips (${scene.animationClips.size})")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = newClipName,
                onValueChange = { newClipName = it },
                placeholder = { Text("Clip name", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            StudioPrimaryButton(
                label = "+ Clip",
                onClick = {
                    viewModel.addAnimationClip3D(newClipName.ifBlank { "Clip_${scene.animationClips.size + 1}" })
                    newClipName = ""
                },
                testTag = "anim_new_clip_btn"
            )
        }

        scene.animationClips.forEach { clip ->
            val isSel = clip.id == activeClip.id
            Surface(
                color = if (isSel) sc.buttonHoverFill else sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (isSel) sc.strongBorder else sc.hairlineBorder),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { viewModel.selectAnimationClip3D(clip.id) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(clip.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${clip.startFrame}..${clip.endFrame} · ${clip.fps}fps · ${clip.tracks.size} trk", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                    if (scene.animationClips.size > 1) {
                        IconButton(onClick = { viewModel.deleteAnimationClip3D(clip.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                            Icon(Icons.Outlined.Delete, "Delete Clip", tint = sc.danger, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { viewModel.duplicateActiveClip3D() }, shape = CircleShape, modifier = Modifier.weight(1f)) {
                Text("Duplicate Clip", style = MaterialTheme.typography.labelSmall)
            }
            StudioSegmentedTab("Loop", activeClip.loopEnabled, { viewModel.updateActiveClipTiming3D(loopEnabled = !activeClip.loopEnabled) }, Modifier.weight(0.7f))
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Frame Rate (FPS) & Range")
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(12, 15, 24, 25, 30, 48, 50, 60).chunked(4).forEach { rowVals ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowVals.forEach { fpsVal ->
                        StudioSegmentedTab(
                            label = "$fpsVal",
                            selected = activeClip.fps == fpsVal,
                            onClick = { viewModel.updateActiveClipTiming3D(fps = fpsVal) },
                            modifier = Modifier.weight(1f).testTag("anim_fps_$fpsVal")
                        )
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = customFpsText,
                onValueChange = { customFpsText = it },
                label = { Text("FPS", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = { customFpsText.toIntOrNull()?.let { viewModel.updateActiveClipTiming3D(fps = it) } }, shape = CircleShape) {
                Text("Set FPS", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { viewModel.updateActiveClipTiming3D(endFrame = (activeClip.endFrame + 30).coerceAtMost(2400)) }, shape = CircleShape) {
                Text("+30f", style = MaterialTheme.typography.labelSmall)
            }
        }

        HorizontalDivider(color = sc.hairlineBorder)
        StudioSectionLabel("Markers (${activeClip.markers.size}) & Events (${activeClip.events.size})")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(value = markerName, onValueChange = { markerName = it }, placeholder = { Text("Marker label", style = MaterialTheme.typography.labelSmall) }, singleLine = true, modifier = Modifier.weight(1f))
            StudioPrimaryButton(label = "+Mark", onClick = { viewModel.addAnimationMarker3D(markerName); markerName = "" })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(value = eventName, onValueChange = { eventName = it }, placeholder = { Text("Event (e.g. Footstep)", style = MaterialTheme.typography.labelSmall) }, singleLine = true, modifier = Modifier.weight(1f))
            StudioPrimaryButton(label = "+Ev", onClick = { viewModel.addAnimationEvent3D(eventName.ifBlank { "Event" }, "Gameplay"); eventName = "" })
        }
        activeClip.markers.forEach { m ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("F${m.frame.roundToInt()} · ${m.name}", style = MaterialTheme.typography.labelSmall, color = sc.warning)
                TextButton(onClick = { viewModel.deleteAnimationMarker3D(m.id) }, shape = CircleShape) { Text("Rm", style = MaterialTheme.typography.labelSmall) }
            }
        }
        activeClip.events.forEach { ev ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("F${ev.frame.roundToInt()} · ${ev.name} [${ev.category}]", style = MaterialTheme.typography.labelSmall, color = sc.info)
                TextButton(onClick = { viewModel.deleteAnimationEvent3D(ev.id) }, shape = CircleShape) { Text("Rm", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
internal fun LayersAndMasksPanel3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    var newLayerName by remember { mutableStateOf("") }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Animation Layers & Bone Masks")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = newLayerName,
                onValueChange = { newLayerName = it },
                placeholder = { Text("Layer name", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            StudioPrimaryButton(
                label = "+ Layer",
                onClick = {
                    viewModel.addAnimationLayer3D(newLayerName.ifBlank { "UpperLayer_${activeClip.layers.size + 1}" })
                    newLayerName = ""
                },
                testTag = "anim_add_layer_btn"
            )
        }

        activeClip.layers.forEach { layer ->
            val isSel = ui3D.selectedLayerId == layer.id
            Surface(
                color = if (isSel) sc.buttonHoverFill else sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (isSel) sc.strongBorder else sc.hairlineBorder),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { viewModel.selectAnimationLayer3D(layer.id) }
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${layer.name} (${layer.tracks.size} trk)", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            StudioSegmentedTab("Mute", layer.muted, { viewModel.updateAnimationLayer3D(layer.id) { it.copy(muted = !it.muted) } })
                            StudioSegmentedTab("Solo", layer.solo, { viewModel.updateAnimationLayer3D(layer.id) { it.copy(solo = !it.solo) } })
                            if (layer.id != "layer_base") {
                                IconButton(onClick = { viewModel.deleteAnimationLayer3D(layer.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                    Icon(Icons.Outlined.Delete, "Delete Layer", tint = sc.danger, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AnimationBlendMode.entries.forEach { bm ->
                            StudioSegmentedTab(bm.label, layer.blendMode == bm, {
                                viewModel.updateAnimationLayer3D(layer.id) { it.copy(blendMode = bm) }
                            }, Modifier.weight(1f))
                        }
                    }
                    Text("Weight ${(layer.weight * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Slider(
                        value = layer.weight,
                        onValueChange = { w -> viewModel.updateAnimationLayer3D(layer.id) { it.copy(weight = w) } },
                        valueRange = 0f..1f
                    )
                    Text("Bone Mask Preset", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        BodyRegionMaskPreset.entries.filter { it != BodyRegionMaskPreset.CUSTOM }.forEach { preset ->
                            StudioSegmentedTab(
                                label = preset.label,
                                selected = layer.boneMask?.preset == preset,
                                onClick = {
                                    viewModel.updateAnimationLayer3D(layer.id) {
                                        it.copy(boneMask = BoneMask("mask_${layer.id}", preset.label, preset))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PoseLibraryPanel3D(
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var poseName by remember { mutableStateOf("") }
    var blendPercent by remember { mutableStateOf(1f) }
    var selectedOnly by remember { mutableStateOf(false) }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Pose Library & Mirroring")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = poseName,
                onValueChange = { poseName = it },
                placeholder = { Text("Pose name", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            StudioPrimaryButton(
                label = "Capture",
                onClick = { viewModel.capturePoseAsset3D(poseName.ifBlank { "Pose_${scene.poseLibrary.size + 1}" }); poseName = "" },
                testTag = "anim_capture_pose_btn"
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { viewModel.mirrorArmaturePose3D() },
                shape = CircleShape,
                modifier = Modifier.weight(1f).testTag("anim_mirror_pose_btn")
            ) { Text("Mirror Pose L↔R", style = MaterialTheme.typography.labelSmall) }
            StudioSegmentedTab("Sel Bones", selectedOnly, { selectedOnly = !selectedOnly }, Modifier.weight(0.8f))
        }
        Text("Apply Blend: ${(blendPercent * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = blendPercent, onValueChange = { blendPercent = it }, valueRange = 0.05f..1f)

        if (scene.poseLibrary.isEmpty()) {
            Text("Pose your skeleton bones and tap Capture to build a reusable pose library.", style = MaterialTheme.typography.bodySmall, color = sc.textSecondary)
        } else {
            scene.poseLibrary.forEach { pose ->
                Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(pose.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                            Text("${pose.bones.size} bones · ${pose.category}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            StudioPrimaryButton(label = "Apply", onClick = { viewModel.applyPoseAsset3D(pose.id, blendPercent, selectedOnly) })
                            IconButton(onClick = { viewModel.deletePoseAsset3D(pose.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                Icon(Icons.Outlined.Delete, "Delete Pose", tint = sc.danger, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CharacterAndRetargetPanel3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    val bvhLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBvhFileToArmature3D(uri)
    }

    val activeArm = scene.objects.firstOrNull { it.kind == ObjectKind3D.ARMATURE }?.armatureData
    var footStart by remember { mutableStateOf(activeClip.startFrame) }
    var footEnd by remember { mutableStateOf(minOf(activeClip.endFrame, activeClip.startFrame + 15)) }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Character Motion & BVH Retargeting")

        StudioPrimaryButton(
            label = "Import & Retarget .BVH Mocap",
            icon = Icons.Outlined.DirectionsRun,
            onClick = { bvhLauncher.launch(arrayOf("*/*")) },
            testTag = "anim_import_bvh_btn",
            modifier = Modifier.fillMaxWidth()
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioSegmentedTab(
                label = "Motion Arcs",
                selected = scene.animPreferences.showMotionArcs,
                onClick = { viewModel.updateAnimPreferences3D { it.copy(showMotionArcs = !it.showMotionArcs) } },
                modifier = Modifier.weight(1f).testTag("anim_motion_arcs_toggle")
            )
            OutlinedButton(
                onClick = { viewModel.makeClipLoopSeamless3D() },
                shape = CircleShape,
                modifier = Modifier.weight(1f).testTag("anim_loop_seamless_btn")
            ) { Text("Clean Loop", style = MaterialTheme.typography.labelSmall) }
        }

        // Root Motion Controls
        val rm = activeClip.rootMotionSettings
        Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Root Motion Extraction", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                    Switch(checked = rm.enabled, onCheckedChange = { en -> viewModel.updateRootMotion3D { it.copy(enabled = en) } })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StudioSegmentedTab("XZ", rm.extractHorizontalTranslation, { viewModel.updateRootMotion3D { it.copy(extractHorizontalTranslation = !it.extractHorizontalTranslation) } }, Modifier.weight(1f))
                    StudioSegmentedTab("Y", rm.extractVerticalTranslation, { viewModel.updateRootMotion3D { it.copy(extractVerticalTranslation = !it.extractVerticalTranslation) } }, Modifier.weight(1f))
                    StudioSegmentedTab("Stride ${rm.strideScale}x", true, {
                        val nextS = if (rm.strideScale > 1.3f) 0.75f else rm.strideScale + 0.25f
                        viewModel.updateRootMotion3D { it.copy(strideScale = nextS) }
                    }, Modifier.weight(1.2f))
                }
            }
        }

        // Foot Contact Stabilization
        if (activeArm != null) {
            val footBone = activeArm.bones.firstOrNull { "foot" in it.name.lowercase() } ?: activeArm.bones.firstOrNull()
            if (footBone != null) {
                Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Foot Lock (${footBone.name})", style = MaterialTheme.typography.labelMedium, color = sc.textPrimary)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Start:", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                TextButton(
                                    onClick = { footStart = (footStart - 1).coerceAtLeast(activeClip.startFrame) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(28.dp).testTag("foot_start_dec")
                                ) { Text("-", style = MaterialTheme.typography.labelMedium) }
                                Text("F$footStart", style = StudioMonoTextStyle, color = sc.textPrimary)
                                TextButton(
                                    onClick = { footStart = (footStart + 1).coerceAtMost(footEnd) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(28.dp).testTag("foot_start_inc")
                                ) { Text("+", style = MaterialTheme.typography.labelMedium) }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("End:", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                TextButton(
                                    onClick = { footEnd = (footEnd - 1).coerceAtLeast(footStart) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(28.dp).testTag("foot_end_dec")
                                ) { Text("-", style = MaterialTheme.typography.labelMedium) }
                                Text("F$footEnd", style = StudioMonoTextStyle, color = sc.textPrimary)
                                TextButton(
                                    onClick = { footEnd = (footEnd + 1).coerceAtMost(activeClip.endFrame) },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier.size(28.dp).testTag("foot_end_inc")
                                ) { Text("+", style = MaterialTheme.typography.labelMedium) }
                            }
                        }
                        StudioPrimaryButton(
                            label = "Pin Foot Contact F$footStart..F$footEnd",
                            onClick = { viewModel.stabilizeFootContact3D(footBone.id, footStart, footEnd) },
                            testTag = "anim_pin_foot_btn",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Retarget Report & Manual Bone Mapping Override Editor
        val activeProfile = scene.retargetProfiles.lastOrNull()
        val report = ui3D.lastRetargetReport
        if (report != null || activeProfile != null) {
            HorizontalDivider(color = sc.hairlineBorder)
            StudioSectionLabel("Retarget Mapping & Diagnostics")
            if (report != null) {
                Text(
                    "Mapped ${report.mappedCount} bone(s) · Transferred ${report.transferredKeyframes} keys · Scale ${String.format(Locale.US, "%.2fx", report.profile.hipHeightRatio)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.success
                )
                report.warnings.forEach { w -> Text("• $w", style = MaterialTheme.typography.labelSmall, color = sc.warning) }
            }
            if (activeProfile != null && activeArm != null && activeArm.bones.isNotEmpty()) {
                val targetBones = activeArm.bones
                activeProfile.mappings.take(12).forEach { entry ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.sourceBoneName, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(
                            onClick = {
                                val curIdx = targetBones.indexOfFirst { it.id == entry.targetBoneId }
                                val nextBone = targetBones[(curIdx + 1) % targetBones.size]
                                viewModel.updateManualBoneMapping3D(activeProfile.id, entry.sourceBoneName, nextBone.id)
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Text(entry.targetBoneName ?: "Unmapped", style = StudioMonoTextStyle)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BakeAndCleanupPanel3D(
    ui3D: Workspace3DUiState,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    var rdpTol by remember { mutableStateOf(0.02f) }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StudioSectionLabel("Baking & Curve Cleanup")
        Text("Reduction Tolerance: ${String.format(Locale.US, "%.3f", rdpTol)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        Slider(value = rdpTol, onValueChange = { rdpTol = it }, valueRange = 0.005f..0.15f)

        val preview = ui3D.pendingBakePreview
        if (preview != null) {
            Surface(
                color = sc.buttonHoverFill,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.strongBorder)
            ) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Preview: ${preview.operation.label}", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = sc.textPrimary)
                    Text("Tracks: ${preview.affectedTracks} · Keys: ${preview.originalKeyframeCount} → ${preview.resultingKeyframeCount}", style = MaterialTheme.typography.labelSmall, color = sc.success)
                    Text(preview.notes, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioPrimaryButton(
                            label = "Apply Bake",
                            onClick = { viewModel.confirmPendingBakeOperation3D(rdpTol) },
                            testTag = "anim_bake_preview_confirm_btn",
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { viewModel.discardPendingBakeOperation3D() },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).testTag("anim_bake_preview_discard_btn")
                        ) { Text("Discard", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        BakeOperationType.entries.forEach { op ->
            OutlinedButton(
                onClick = { viewModel.previewBakeOperation3D(op, rdpTol) },
                modifier = Modifier.fillMaxWidth().testTag("anim_bake_${op.name.lowercase()}"),
                shape = CircleShape
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    Text(op.label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = sc.textPrimary)
                    Text(op.description, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
