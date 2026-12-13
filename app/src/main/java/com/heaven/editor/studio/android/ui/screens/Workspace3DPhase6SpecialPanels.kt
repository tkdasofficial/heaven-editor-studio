package com.heaven.editor.studio.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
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
import com.heaven.editor.studio.android.engine3d.animation.FacialAndLipSyncEngine
import com.heaven.editor.studio.android.ui.components.StudioActionButton
import com.heaven.editor.studio.android.ui.components.StudioPrimaryButton
import com.heaven.editor.studio.android.ui.components.StudioSectionLabel
import com.heaven.editor.studio.android.ui.components.StudioSegmentedTab
import com.heaven.editor.studio.android.ui.theme.*
import com.heaven.editor.studio.android.ui.viewmodel.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun FacialAndLipSyncPanel3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val caps = ui3D.activeFacialCapabilities ?: FacialAndLipSyncEngine.inspectFacialRigCapabilities(
        scene.objects,
        ui3D.primarySelectedObjectId ?: ui3D.selectedObjectIds.firstOrNull()
    )
    val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
    val audioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importLipSyncAudioFile3D(uri)
    }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Facial Animation & Lip-Sync")

        // Capability Detection Gate
        Surface(
            color = if (caps.supportsFacialAnimation) sc.cardBg else sc.danger.copy(alpha = 0.14f),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, if (caps.supportsFacialAnimation) sc.success else sc.danger),
            modifier = Modifier.testTag("facial_capability_banner")
        ) {
            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (caps.supportsFacialAnimation) "Facial Controls Available" else "No Facial Controls Detected",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (caps.supportsFacialAnimation) sc.success else sc.danger
                )
                Text(caps.capabilityMessage, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                if (!caps.hasShapeKeys && scene.objects.any { it.kind == ObjectKind3D.MESH }) {
                    StudioPrimaryButton(
                        label = "+ Add Facial Pack (6 Keys)",
                        onClick = { viewModel.addFacialBlendshapePack3D() },
                        testTag = "anim_add_facial_pack_btn",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (caps.supportsFacialAnimation) {
            StudioSectionLabel("Expression Presets")
            val presets = remember { FacialAndLipSyncEngine.standardExpressionPresets() }
            presets.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    pair.forEach { preset ->
                        StudioActionButton(
                            label = preset.name,
                            onClick = { viewModel.applyExpressionPreset3D(preset, insertKeyAtFrame = true) },
                            testTag = "expr_${preset.id}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            HorizontalDivider(color = sc.hairlineBorder)
            StudioSectionLabel("Offline Audio & Phoneme Visemes")
            StudioActionButton(
                label = activeClip.audioTrack?.fileName ?: "Import WAV / MP3 / OGG Audio",
                icon = Icons.Outlined.AudioFile,
                onClick = { audioLauncher.launch(arrayOf("audio/*")) },
                modifier = Modifier.fillMaxWidth()
            )
            activeClip.audioTrack?.let { aud ->
                Text(
                    "${aud.fileName} · ${aud.formatLabel} · ${aud.sampleRateHz}Hz · ${aud.durationMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.info
                )
            }

            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                VisemeId.entries.forEach { v ->
                    StudioSegmentedTab(v.name, ui3D.selectedVisemeId == v, { viewModel.setSelectedViseme3D(v) })
                }
            }
            StudioPrimaryButton(
                label = "+ Place ${ui3D.selectedVisemeId.label} Key @ F${scene.currentFrame}",
                onClick = { viewModel.addVisemeAtCurrentFrame3D() },
                modifier = Modifier.fillMaxWidth()
            )

            val allKeys = activeClip.visemeTracks.flatMap { it.keys }
            allKeys.forEach { vk ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("F${vk.frame.roundToInt()} · ${vk.viseme.label}", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                    TextButton(onClick = { viewModel.deleteVisemeKey3D(vk.id) }, shape = CircleShape) { Text("Rm", style = MaterialTheme.typography.labelSmall, color = sc.danger) }
                }
            }
        }
    }
}

@Composable
internal fun ShapeKeysStudioPanel3D(
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val targetMesh = primarySelected?.takeIf { it.kind == ObjectKind3D.MESH }
        ?: scene.objects.firstOrNull { it.kind == ObjectKind3D.MESH }
    var newKeyName by remember { mutableStateOf("") }

    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Morph Targets / Shape Keys")
        if (targetMesh == null) {
            Text("Select or create a Mesh object to add Shape Keys.", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            return
        }

        Text("Target: ${targetMesh.name} (${targetMesh.shapeKeys.size} keys)", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newKeyName,
                onValueChange = { newKeyName = it },
                placeholder = { Text("Shape key name", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            StudioPrimaryButton(
                label = "+ Key",
                onClick = {
                    viewModel.createShapeKey3D(newKeyName.ifBlank { "Key_${targetMesh.shapeKeys.size + 1}" })
                    newKeyName = ""
                },
                testTag = "anim_create_shape_key_btn"
            )
        }

        StudioActionButton(
            label = "+ Add 6 Facial Blendshapes",
            onClick = { viewModel.addFacialBlendshapePack3D() },
            modifier = Modifier.fillMaxWidth()
        )

        targetMesh.shapeKeys.forEach { sk ->
            Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${sk.name} (${sk.vertexIndices.size} vtx)", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            StudioSegmentedTab("Mute", sk.muted, { viewModel.toggleShapeKeyMute3D(targetMesh.id, sk.id) })
                            TextButton(
                                onClick = { viewModel.insertSmartKeyframe3D(specificShapeKeyId = sk.id) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp)
                            ) { Text("+Key", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary) }
                            IconButton(onClick = { viewModel.deleteShapeKey3D(targetMesh.id, sk.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                Icon(Icons.Outlined.Delete, "Delete Shape Key", tint = sc.danger, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Slider(
                            value = sk.weight.coerceIn(sk.minWeight, sk.maxWeight),
                            onValueChange = { w -> viewModel.setShapeKeyWeight3D(targetMesh.id, sk.id, w, isContinuous = true) },
                            onValueChangeFinished = { viewModel.finishInteractiveEdit3D() },
                            valueRange = sk.minWeight..sk.maxWeight,
                            colors = SliderDefaults.colors(thumbColor = sc.activeFill, activeTrackColor = sc.activeFill, inactiveTrackColor = sc.buttonIdleBorder),
                            modifier = Modifier.weight(1f).testTag("sk_slider_${sk.id}")
                        )
                        Text(String.format(Locale.US, "%.2f", sk.weight), style = StudioMonoTextStyle, color = sc.textPrimary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MechanicalDriversPanel3D(
    scene: Workspace3DDocument,
    primarySelected: SceneObject3D?,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioSectionLabel("Mechanical & Vehicle Drivers")

        StudioPrimaryButton(
            label = "Auto-Detect Wheels / Rotors",
            icon = Icons.Outlined.SettingsSuggest,
            onClick = { viewModel.autoDetectMechanicalDrivers3D() },
            testTag = "anim_auto_detect_drivers_btn",
            modifier = Modifier.fillMaxWidth()
        )

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MechanicalDriverKind.entries.forEach { kind ->
                StudioActionButton(
                    label = "+ ${kind.label.substringBefore(' ')}",
                    onClick = { viewModel.addCustomMechanicalDriver3D(kind) },
                    enabled = primarySelected != null
                )
            }
        }

        scene.mechanicalDrivers.forEach { drv ->
            Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(drv.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary)
                            Text("${drv.kind.label} · Axis ${drv.axis}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = drv.enabled, onCheckedChange = { en -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(enabled = en) } })
                            IconButton(onClick = { viewModel.deleteMechanicalDriver3D(drv.id) }, modifier = Modifier.size(28.dp).clip(CircleShape)) {
                                Icon(Icons.Outlined.Delete, "Delete Driver", tint = sc.danger, modifier = Modifier.size(14.dp))
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("X", "Y", "Z").forEach { ax ->
                            StudioSegmentedTab(ax, drv.axis == ax, { viewModel.updateMechanicalDriver3D(drv.id) { it.copy(axis = ax) } }, Modifier.weight(1f))
                        }
                    }

                    val sliderCols = SliderDefaults.colors(thumbColor = sc.activeFill, activeTrackColor = sc.activeFill, inactiveTrackColor = sc.buttonIdleBorder)
                    when (drv.kind) {
                        MechanicalDriverKind.WHEEL_SPIN -> {
                            Text("Radius ${String.format(Locale.US, "%.2fm", drv.wheelRadiusMeters)} · RPM ${drv.rpmOrSpeed.roundToInt()}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Slider(value = drv.wheelRadiusMeters, onValueChange = { r -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(wheelRadiusMeters = r) } }, valueRange = 0.08f..1.5f, colors = sliderCols)
                            Slider(value = drv.rpmOrSpeed, onValueChange = { rpm -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(rpmOrSpeed = rpm) } }, valueRange = -360f..360f, colors = sliderCols)
                        }
                        MechanicalDriverKind.STEERING_PIVOT -> {
                            Text("Steer Angle ${drv.steeringAngleDeg.roundToInt()}° (Limit ${drv.minLimit.roundToInt()}..${drv.maxLimit.roundToInt()}°)", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Slider(value = drv.steeringAngleDeg, onValueChange = { a -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(steeringAngleDeg = a) } }, valueRange = drv.minLimit..drv.maxLimit, colors = sliderCols)
                        }
                        MechanicalDriverKind.HINGE_DOOR -> {
                            Text("Angle ${drv.currentValue.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Slider(value = drv.currentValue, onValueChange = { a -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(currentValue = a) } }, valueRange = drv.minLimit..drv.maxLimit, colors = sliderCols)
                        }
                        MechanicalDriverKind.ROTOR_BLADE, MechanicalDriverKind.PISTON_STROKE, MechanicalDriverKind.SUSPENSION_BOUNCE -> {
                            Text("Speed ${drv.rpmOrSpeed.roundToInt()} · Travel ${String.format(Locale.US, "%.2fm", drv.suspensionTravelMeters)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Slider(value = drv.rpmOrSpeed, onValueChange = { v -> viewModel.updateMechanicalDriver3D(drv.id) { it.copy(rpmOrSpeed = v) } }, valueRange = 0f..600f, colors = sliderCols)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StateMachinePanel3D(
    ui3D: Workspace3DUiState,
    scene: Workspace3DDocument,
    viewModel: WorkspaceViewModel,
    scrollEnabled: Boolean = true,
    scrollState: ScrollState = rememberScrollState()
) {
    val sc = LocalStudioColors.current
    val sliderCols = SliderDefaults.colors(thumbColor = sc.activeFill, activeTrackColor = sc.activeFill, inactiveTrackColor = sc.buttonIdleBorder)
    val sm = scene.stateMachine
    val clips = scene.animationClips.ifEmpty { listOf(Workspace3DPhase6AnimationController.resolveActiveClip(scene)) }
    Column(
        modifier = if (scrollEnabled) Modifier.fillMaxSize().verticalScroll(scrollState) else Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            StudioSectionLabel("Animation State Machine")
            Switch(
                checked = sm.enabled,
                onCheckedChange = { viewModel.toggleStateMachineEnabled3D() },
                modifier = Modifier.testTag("anim_sm_toggle_btn")
            )
        }

        if (ui3D.stateMachineStatusText.isNotBlank()) {
            Text(
                "Active: ${ui3D.stateMachineStatusText} (Blend ${(ui3D.stateMachineBlendProgress * 100).roundToInt()}%)",
                style = MaterialTheme.typography.labelSmall,
                color = sc.success
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPrimaryButton(
                label = "Step Crossfade",
                onClick = {
                    if (!sm.enabled) viewModel.toggleStateMachineEnabled3D()
                    viewModel.stepStateMachinePlayback3D(0.08f)
                },
                testTag = "anim_sm_step_btn",
                modifier = Modifier.weight(1f)
            )
            StudioActionButton(
                label = "+ State",
                onClick = {
                    val c = clips.last()
                    viewModel.updateStateMachine3D { cur ->
                        val nodeId = "st_${cur.states.size + 1}_${System.currentTimeMillis() % 1000}"
                        val newNode = AnimStateNode(nodeId, "State ${cur.states.size + 1}", c.id)
                        cur.copy(
                            entryStateId = cur.entryStateId ?: newNode.id,
                            activeStateId = cur.activeStateId ?: newNode.id,
                            states = cur.states + newNode
                        )
                    }
                },
                testTag = "anim_sm_add_state_btn",
                modifier = Modifier.weight(1f)
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StudioActionButton(
                label = "+ Trigger",
                onClick = {
                    viewModel.updateStateMachine3D { cur ->
                        val pId = "p_trig_${cur.parameters.size + 1}_${System.currentTimeMillis() % 1000}"
                        val newParam = AnimParameter(pId, "Trigger${cur.parameters.size + 1}", AnimParamType.TRIGGER)
                        cur.copy(parameters = cur.parameters + newParam)
                    }
                },
                testTag = "anim_sm_add_param_btn",
                modifier = Modifier.weight(1f)
            )
            StudioActionButton(
                label = "+ Float",
                onClick = {
                    viewModel.updateStateMachine3D { cur ->
                        val pId = "p_flt_${cur.parameters.size + 1}_${System.currentTimeMillis() % 1000}"
                        val newParam = AnimParameter(pId, "Float${cur.parameters.size + 1}", AnimParamType.FLOAT, floatValue = 0f)
                        cur.copy(parameters = cur.parameters + newParam)
                    }
                },
                testTag = "anim_sm_add_float_param_btn",
                modifier = Modifier.weight(1f)
            )
            StudioActionButton(
                label = "+ Bool",
                onClick = {
                    viewModel.updateStateMachine3D { cur ->
                        val pId = "p_bool_${cur.parameters.size + 1}_${System.currentTimeMillis() % 1000}"
                        val newParam = AnimParameter(pId, "Flag${cur.parameters.size + 1}", AnimParamType.BOOL, boolValue = false)
                        cur.copy(parameters = cur.parameters + newParam)
                    }
                },
                testTag = "anim_sm_add_bool_param_btn",
                modifier = Modifier.weight(1f)
            )
        }

        StudioActionButton(
            label = "+ Add Transition",
            onClick = {
                viewModel.updateStateMachine3D { cur ->
                    if (cur.states.size < 2) return@updateStateMachine3D cur
                    val fromId = cur.activeStateId ?: cur.states.first().id
                    val toId = cur.states.firstOrNull { it.id != fromId }?.id ?: return@updateStateMachine3D cur
                    val conds = cur.parameters.firstOrNull()?.let { p ->
                        val op = when (p.type) {
                            AnimParamType.TRIGGER -> AnimComparisonOp.TRIGGERED
                            AnimParamType.BOOL -> AnimComparisonOp.TRUE
                            AnimParamType.FLOAT -> AnimComparisonOp.GREATER
                        }
                        listOf(AnimTransitionCondition(p.id, op, 0.5f))
                    }.orEmpty()
                    val tr = AnimStateTransition(
                        id = "tr_${cur.transitions.size + 1}_${System.currentTimeMillis() % 1000}",
                        fromStateId = fromId,
                        toStateId = toId,
                        blendDurationSec = 0.25f,
                        conditions = conds
                    )
                    cur.copy(transitions = cur.transitions + tr)
                }
            },
            enabled = sm.states.size >= 2,
            testTag = "anim_sm_add_transition_btn",
            modifier = Modifier.fillMaxWidth()
        )

        StudioSectionLabel("Parameters (${sm.parameters.size})")
        sm.parameters.forEach { param ->
            Surface(color = sc.cardBg, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, sc.hairlineBorder)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.width(78.dp)) {
                        Text(param.name, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(param.type.label, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                    }
                    when (param.type) {
                        AnimParamType.FLOAT -> {
                            Slider(
                                value = param.floatValue.coerceIn(0f, 5f),
                                onValueChange = { v ->
                                    viewModel.updateStateMachine3D { cur ->
                                        cur.copy(parameters = cur.parameters.map { if (it.id == param.id) it.copy(floatValue = v) else it })
                                    }
                                },
                                valueRange = 0f..5f,
                                colors = sliderCols,
                                modifier = Modifier.weight(1f)
                            )
                            Text(String.format(Locale.US, "%.2f", param.floatValue), style = StudioMonoTextStyle, color = sc.textPrimary)
                        }
                        AnimParamType.BOOL -> {
                            Spacer(Modifier.weight(1f))
                            Switch(checked = param.boolValue, onCheckedChange = { b ->
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(parameters = cur.parameters.map { if (it.id == param.id) it.copy(boolValue = b) else it })
                                }
                            })
                        }
                        AnimParamType.TRIGGER -> {
                            Spacer(Modifier.weight(1f))
                            StudioPrimaryButton(
                                label = if (param.triggerPending) "Armed" else "Fire",
                                onClick = { viewModel.triggerStateMachineParameter3D(param.id) }
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            viewModel.updateStateMachine3D { cur ->
                                cur.copy(
                                    parameters = cur.parameters.filterNot { it.id == param.id },
                                    transitions = cur.transitions.map { tr ->
                                        tr.copy(conditions = tr.conditions.filterNot { c -> c.parameterId == param.id })
                                    }
                                )
                            }
                        },
                        modifier = Modifier.size(28.dp).clip(CircleShape)
                    ) {
                        Icon(Icons.Outlined.Delete, "Delete Parameter", tint = sc.danger, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        StudioSectionLabel("States (${sm.states.size})")
        sm.states.forEach { st ->
            val isCur = st.id == sm.activeStateId
            val isEntry = st.id == sm.entryStateId
            val clipObj = clips.firstOrNull { it.id == st.clipId }
            Surface(
                color = if (isCur) sc.buttonHoverFill else sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (isCur) sc.success else sc.hairlineBorder)
            ) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${st.name}${if (isEntry) " [Entry]" else ""}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("Clip: ${clipObj?.name ?: st.clipId} · ${String.format(Locale.US, "%.2fx", st.speed)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { viewModel.updateStateMachine3D { it.copy(activeStateId = st.id) } },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) { Text(if (isCur) "Active" else "Activate", style = MaterialTheme.typography.labelSmall, color = if (isCur) sc.success else sc.textPrimary) }
                            TextButton(
                                onClick = { viewModel.updateStateMachine3D { it.copy(entryStateId = st.id) } },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) { Text("Entry", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary) }
                            if (sm.states.size > 1) {
                                IconButton(
                                    onClick = {
                                        viewModel.updateStateMachine3D { cur ->
                                            val rem = cur.states.filterNot { it.id == st.id }
                                            cur.copy(
                                                states = rem,
                                                activeStateId = if (cur.activeStateId == st.id) rem.firstOrNull()?.id else cur.activeStateId,
                                                entryStateId = if (cur.entryStateId == st.id) rem.firstOrNull()?.id else cur.entryStateId,
                                                transitions = cur.transitions.filterNot { it.fromStateId == st.id || it.toStateId == st.id }
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(28.dp).clip(CircleShape)
                                ) { Icon(Icons.Outlined.Delete, "Delete State", tint = sc.danger, modifier = Modifier.size(14.dp)) }
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StudioActionButton(
                            label = "Clip: ${clipObj?.name ?: "Cycle"}",
                            onClick = {
                                val nextClipIdx = (clips.indexOfFirst { it.id == st.clipId } + 1) % clips.size.coerceAtLeast(1)
                                val nextClip = clips[nextClipIdx]
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(states = cur.states.map { if (it.id == st.id) it.copy(clipId = nextClip.id) else it })
                                }
                            }
                        )
                        StudioSegmentedTab(
                            label = if (st.loop) "Loop" else "Once",
                            selected = st.loop,
                            onClick = {
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(states = cur.states.map { if (it.id == st.id) it.copy(loop = !it.loop) else it })
                                }
                            }
                        )
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Speed", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        Slider(
                            value = st.speed.coerceIn(0.2f, 2.5f),
                            onValueChange = { sp ->
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(states = cur.states.map { if (it.id == st.id) it.copy(speed = sp) else it })
                                }
                            },
                            valueRange = 0.2f..2.5f,
                            colors = sliderCols,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        StudioSectionLabel("Transitions (${sm.transitions.size})")
        if (sm.transitions.isEmpty()) {
            Text("No transitions yet. Tap + Add Transition above when at least 2 states exist.", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        }
        sm.transitions.forEach { tr ->
            val fromName = sm.states.firstOrNull { it.id == tr.fromStateId }?.name ?: tr.fromStateId
            val toName = sm.states.firstOrNull { it.id == tr.toStateId }?.name ?: tr.toStateId
            Surface(
                color = sc.cardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, sc.hairlineBorder),
                modifier = Modifier.testTag("anim_sm_transition_card_${tr.id}")
            ) {
                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("$fromName -> $toName", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(transitions = cur.transitions.filterNot { it.id == tr.id })
                                }
                            },
                            modifier = Modifier.size(28.dp).clip(CircleShape)
                        ) {
                            Icon(Icons.Outlined.Delete, "Delete Transition", tint = sc.danger, modifier = Modifier.size(14.dp))
                        }
                    }

                    // From / To state cyclers
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StudioActionButton(
                            label = "From: $fromName",
                            onClick = {
                                if (sm.states.isNotEmpty()) {
                                    val idx = (sm.states.indexOfFirst { it.id == tr.fromStateId } + 1) % sm.states.size
                                    val nextId = sm.states[idx].id
                                    viewModel.updateStateMachine3D { cur ->
                                        cur.copy(transitions = cur.transitions.map { if (it.id == tr.id) it.copy(fromStateId = nextId) else it })
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "To: $toName",
                            onClick = {
                                if (sm.states.isNotEmpty()) {
                                    val idx = (sm.states.indexOfFirst { it.id == tr.toStateId } + 1) % sm.states.size
                                    val nextId = sm.states[idx].id
                                    viewModel.updateStateMachine3D { cur ->
                                        cur.copy(transitions = cur.transitions.map { if (it.id == tr.id) it.copy(toStateId = nextId) else it })
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Blend Duration + Exit Time
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Blend ${String.format(Locale.US, "%.2fs", tr.blendDurationSec)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        Slider(
                            value = tr.blendDurationSec.coerceIn(0.05f, 1.5f),
                            onValueChange = { b ->
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(transitions = cur.transitions.map { if (it.id == tr.id) it.copy(blendDurationSec = b) else it })
                                }
                            },
                            valueRange = 0.05f..1.5f,
                            colors = sliderCols,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioSegmentedTab(
                            label = if (tr.hasExitTime) "Exit Time On" else "No Exit Time",
                            selected = tr.hasExitTime,
                            onClick = {
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(transitions = cur.transitions.map { if (it.id == tr.id) it.copy(hasExitTime = !it.hasExitTime) else it })
                                }
                            }
                        )
                        if (tr.hasExitTime) {
                            Slider(
                                value = tr.exitTimeNormalized.coerceIn(0.1f, 1.0f),
                                onValueChange = { ex ->
                                    viewModel.updateStateMachine3D { cur ->
                                        cur.copy(transitions = cur.transitions.map { if (it.id == tr.id) it.copy(exitTimeNormalized = ex) else it })
                                    }
                                },
                                valueRange = 0.1f..1.0f,
                                colors = sliderCols,
                                modifier = Modifier.weight(1f)
                            )
                            Text("${(tr.exitTimeNormalized * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary)
                        }
                    }

                    // Conditions editor
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Conditions (${tr.conditions.size})", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                        TextButton(
                            enabled = sm.parameters.isNotEmpty(),
                            onClick = {
                                val p = sm.parameters.firstOrNull() ?: return@TextButton
                                val defOp = when (p.type) {
                                    AnimParamType.TRIGGER -> AnimComparisonOp.TRIGGERED
                                    AnimParamType.BOOL -> AnimComparisonOp.TRUE
                                    AnimParamType.FLOAT -> AnimComparisonOp.GREATER
                                }
                                viewModel.updateStateMachine3D { cur ->
                                    cur.copy(transitions = cur.transitions.map {
                                        if (it.id == tr.id) it.copy(conditions = it.conditions + AnimTransitionCondition(p.id, defOp, 0.5f)) else it
                                    })
                                }
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) { Text("+ Condition", style = MaterialTheme.typography.labelSmall, color = sc.textPrimary) }
                    }

                    tr.conditions.forEachIndexed { cIdx, cond ->
                        val param = sm.parameters.firstOrNull { it.id == cond.parameterId }
                        val validOps = when (param?.type) {
                            AnimParamType.TRIGGER -> listOf(AnimComparisonOp.TRIGGERED)
                            AnimParamType.BOOL -> listOf(AnimComparisonOp.TRUE, AnimComparisonOp.FALSE)
                            AnimParamType.FLOAT -> listOf(AnimComparisonOp.GREATER, AnimComparisonOp.LESS, AnimComparisonOp.EQUALS)
                            null -> AnimComparisonOp.entries
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        if (sm.parameters.isNotEmpty()) {
                                            val pIdx = (sm.parameters.indexOfFirst { it.id == cond.parameterId } + 1) % sm.parameters.size
                                            val np = sm.parameters[pIdx]
                                            val nOp = when (np.type) {
                                                AnimParamType.TRIGGER -> AnimComparisonOp.TRIGGERED
                                                AnimParamType.BOOL -> AnimComparisonOp.TRUE
                                                AnimParamType.FLOAT -> AnimComparisonOp.GREATER
                                            }
                                            viewModel.updateStateMachine3D { cur ->
                                                cur.copy(transitions = cur.transitions.map { t ->
                                                    if (t.id != tr.id) t
                                                    else t.copy(conditions = t.conditions.mapIndexed { ci, cc ->
                                                        if (ci == cIdx) cc.copy(parameterId = np.id, op = nOp) else cc
                                                    })
                                                })
                                            }
                                        }
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.weight(1f).height(28.dp)
                                ) { Text(param?.name ?: cond.parameterId, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }

                                OutlinedButton(
                                    onClick = {
                                        val nextOp = validOps[(validOps.indexOf(cond.op) + 1) % validOps.size]
                                        viewModel.updateStateMachine3D { cur ->
                                            cur.copy(transitions = cur.transitions.map { t ->
                                                if (t.id != tr.id) t
                                                else t.copy(conditions = t.conditions.mapIndexed { ci, cc ->
                                                    if (ci == cIdx) cc.copy(op = nextOp) else cc
                                                })
                                            })
                                        }
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp)
                                ) { Text(cond.op.symbol, style = MaterialTheme.typography.labelSmall) }

                                IconButton(
                                    onClick = {
                                        viewModel.updateStateMachine3D { cur ->
                                            cur.copy(transitions = cur.transitions.map { t ->
                                                if (t.id != tr.id) t
                                                else t.copy(conditions = t.conditions.filterIndexed { ci, _ -> ci != cIdx })
                                            })
                                        }
                                    },
                                    modifier = Modifier.size(28.dp).clip(CircleShape)
                                ) { Icon(Icons.Outlined.Close, "Remove Condition", tint = sc.danger, modifier = Modifier.size(13.dp)) }
                            }
                            if (cond.op in listOf(AnimComparisonOp.GREATER, AnimComparisonOp.LESS, AnimComparisonOp.EQUALS)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Thresh ${String.format(Locale.US, "%.2f", cond.threshold)}", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                                    Slider(
                                        value = cond.threshold.coerceIn(0f, 5f),
                                        onValueChange = { th ->
                                            viewModel.updateStateMachine3D { cur ->
                                                cur.copy(transitions = cur.transitions.map { t ->
                                                    if (t.id != tr.id) t
                                                    else t.copy(conditions = t.conditions.mapIndexed { ci, cc ->
                                                        if (ci == cIdx) cc.copy(threshold = th) else cc
                                                    })
                                                })
                                            }
                                        },
                                        valueRange = 0f..5f,
                                        colors = sliderCols,
                                        modifier = Modifier.weight(1f)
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
