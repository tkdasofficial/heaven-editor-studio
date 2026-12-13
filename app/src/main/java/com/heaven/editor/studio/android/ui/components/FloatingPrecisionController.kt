package com.heaven.editor.studio.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import com.heaven.editor.studio.android.ui.viewmodel.PrecisionControllerState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun FloatingPrecisionController(
    state: PrecisionControllerState,
    workspaceWidth: Dp,
    workspaceHeight: Dp,
    activeLabel: String,
    stepLabel: String,
    is3D: Boolean,
    axisConstraint: AxisConstraint3D = AxisConstraint3D.Y,
    activeTransformTool: TransformTool3D = TransformTool3D.MOVE,
    canApplyAction2D: Boolean = false,
    onDragOffsetDelta: (dxPx: Float, dyPx: Float, workspaceW: Float, workspaceH: Float, panelW: Float, panelH: Float) -> Unit,
    onSizeScaleChange: (Float) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onToggleSettings: (Boolean) -> Unit,
    onNudgeDrag: (dxPx: Float, dyPx: Float) -> Unit,
    onNudgeEnd: () -> Unit,
    onStep: (sign: Float) -> Unit,
    onSelectAxis3D: ((AxisConstraint3D) -> Unit)? = null,
    onSelectTransformTool3D: ((TransformTool3D) -> Unit)? = null,
    onApply2DAction: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!state.enabled) return

    val sc = LocalStudioColors.current
    val density = LocalDensity.current
    val workspaceWpx = with(density) { workspaceWidth.toPx().coerceAtLeast(1f) }
    val workspaceHpx = with(density) { workspaceHeight.toPx().coerceAtLeast(1f) }
    var panelSizePx by remember { mutableStateOf(IntSize(400, 320)) }
    val scale = state.sizeScale.coerceIn(0.75f, 1.35f)
    val panelWidth = (224.dp * scale).coerceAtMost((workspaceWidth - 16.dp).coerceAtLeast(168.dp))
    val padSize = (96.dp * scale).coerceIn(72.dp, 132.dp)

    val maxX = (workspaceWpx - panelSizePx.width.toFloat()).coerceAtLeast(0f)
    val maxY = (workspaceHpx - panelSizePx.height.toFloat()).coerceAtLeast(0f)
    val clampedX = state.offsetX.coerceIn(0f, maxX).roundToInt()
    val clampedY = state.offsetY.coerceIn(0f, maxY).roundToInt()

    var padPuckOffset by remember { mutableStateOf(Offset.Zero) }
    val latestWorkspaceW by rememberUpdatedState(workspaceWpx)
    val latestWorkspaceH by rememberUpdatedState(workspaceHpx)

    Surface(
        modifier = modifier
            .offset { IntOffset(clampedX, clampedY) }
            .width(panelWidth)
            .onSizeChanged { panelSizePx = it }
            .testTag("floating_precision_controller"),
        color = sc.panelElevated.copy(alpha = 0.96f),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.2.dp, sc.selectionPrimary.copy(alpha = 0.72f)),
        shadowElevation = 12.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Draggable Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(sc.cardBg)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDragOffsetDelta(
                                dragAmount.x,
                                dragAmount.y,
                                latestWorkspaceW,
                                latestWorkspaceH,
                                panelSizePx.width.toFloat(),
                                panelSizePx.height.toFloat()
                            )
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("precision_controller_drag_handle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DragIndicator,
                    contentDescription = "Drag precision controller",
                    tint = sc.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = activeLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = sc.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { onToggleSettings(!state.settingsExpanded) },
                    modifier = Modifier.size(30.dp).clip(CircleShape).testTag("precision_settings_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Controller Size and Sensitivity",
                        tint = if (state.settingsExpanded) sc.selectionPrimary else sc.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(30.dp).clip(CircleShape).testTag("precision_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Disable Precision Controller",
                        tint = sc.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // Collapsible Size & Sensitivity Settings
            if (state.settingsExpanded) {
                Surface(
                    color = sc.cardBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, sc.hairlineBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Size", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("S" to 0.85f, "M" to 1.0f, "L" to 1.25f).forEach { (tag, target) ->
                                    val selected = kotlin.math.abs(state.sizeScale - target) < 0.08f
                                    Surface(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { onSizeScaleChange(target) }
                                            .testTag("precision_size_preset_${tag.lowercase()}"),
                                        color = if (selected) sc.activeFill else sc.buttonIdleFill,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, if (selected) sc.activeFill else sc.buttonIdleBorder)
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) sc.onActiveFill else sc.textPrimary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Slider(
                            value = state.sizeScale.coerceIn(0.75f, 1.35f),
                            onValueChange = onSizeScaleChange,
                            valueRange = 0.75f..1.35f,
                            modifier = Modifier.fillMaxWidth().height(24.dp).testTag("precision_size_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Sensitivity", style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
                            Text(
                                text = String.format(Locale.US, "%.2fx", state.sensitivity),
                                style = StudioMonoTextStyle,
                                color = sc.selectionPrimary
                            )
                        }
                        Slider(
                            value = state.sensitivity.coerceIn(0.10f, 2.50f),
                            onValueChange = onSensitivityChange,
                            valueRange = 0.10f..2.50f,
                            modifier = Modifier.fillMaxWidth().height(24.dp).testTag("precision_sensitivity_slider")
                        )
                    }
                }
            }

            // 3D Mode Quick Op + Axis Selectors
            if (is3D && onSelectTransformTool3D != null && onSelectAxis3D != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        TransformTool3D.MOVE to "Move",
                        TransformTool3D.ROTATE to "Rot",
                        TransformTool3D.SCALE to "Scale"
                    ).forEach { (tool, lbl) ->
                        val active = activeTransformTool == tool || (activeTransformTool == TransformTool3D.SELECT && tool == TransformTool3D.MOVE)
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 32.dp)
                                .clip(CircleShape)
                                .clickable { onSelectTransformTool3D(tool) }
                                .testTag("precision_op_${tool.name.lowercase()}"),
                            color = if (active) sc.activeFill else sc.buttonIdleFill,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (active) sc.activeFill else sc.buttonIdleBorder)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(
                                    text = lbl,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = if (active) sc.onActiveFill else sc.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AxisConstraint3D.entries.forEach { ax ->
                        val sel = axisConstraint == ax
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 30.dp)
                                .clip(CircleShape)
                                .clickable { onSelectAxis3D(ax) }
                                .testTag("precision_axis_${ax.name.lowercase()}"),
                            color = if (sel) sc.selectionPrimary.copy(alpha = 0.22f) else sc.buttonIdleFill,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (sel) sc.selectionPrimary else sc.buttonIdleBorder)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 3.dp)) {
                                Text(
                                    text = ax.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (sel) sc.selectionPrimary else sc.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Center Precision Touchpad + Fine Step Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val padColor = sc.cardBg
                val ringColor = sc.hairlineBorder
                val puckColor = sc.selectionPrimary
                Box(
                    modifier = Modifier
                        .size(padSize)
                        .clip(CircleShape)
                        .background(padColor, CircleShape)
                        .border(1.dp, ringColor, CircleShape)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = {
                                    padPuckOffset = Offset.Zero
                                    onNudgeEnd()
                                },
                                onDragCancel = {
                                    padPuckOffset = Offset.Zero
                                    onNudgeEnd()
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                val maxR = (size.width * 0.34f).coerceAtLeast(12f)
                                val nextX = (padPuckOffset.x + dragAmount.x * 0.45f).coerceIn(-maxR, maxR)
                                val nextY = (padPuckOffset.y + dragAmount.y * 0.45f).coerceIn(-maxR, maxR)
                                padPuckOffset = Offset(nextX, nextY)
                                onNudgeDrag(dragAmount.x, dragAmount.y)
                            }
                        }
                        .testTag("precision_joystick_pad"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val c = Offset(size.width * 0.5f, size.height * 0.5f)
                        drawLine(ringColor, Offset(12f, c.y), Offset(size.width - 12f, c.y), 1f)
                        drawLine(ringColor, Offset(c.x, 12f), Offset(c.x, size.height - 12f), 1f)
                        drawCircle(ringColor, radius = size.minDimension * 0.34f, center = c, style = Stroke(1.2f))
                        val puck = c + padPuckOffset
                        drawCircle(puckColor.copy(alpha = 0.25f), radius = 16f, center = puck)
                        drawCircle(puckColor, radius = 8f, center = puck)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stepLabel,
                        style = StudioMonoTextStyle.copy(fontSize = 11.sp),
                        color = sc.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onStep(-1f) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp),
                            border = BorderStroke(1.dp, sc.buttonIdleBorder),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp).testTag("precision_step_minus")
                        ) {
                            Icon(Icons.Outlined.Remove, contentDescription = "Step Minus", modifier = Modifier.size(16.dp))
                        }
                        OutlinedButton(
                            onClick = { onStep(1f) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(0.dp),
                            border = BorderStroke(1.dp, sc.buttonIdleBorder),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp).testTag("precision_step_plus")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "Step Plus", modifier = Modifier.size(16.dp))
                        }
                    }
                    if (!is3D && canApplyAction2D && onApply2DAction != null) {
                        Button(
                            onClick = onApply2DAction,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = sc.activeFill, contentColor = sc.onActiveFill),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp).testTag("precision_2d_apply")
                        ) {
                            Text("Apply", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold))
                        }
                    } else {
                        Text(
                            text = "Drag pad • ${String.format(Locale.US, "%.1fx", state.sensitivity)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = sc.textDisabled,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
