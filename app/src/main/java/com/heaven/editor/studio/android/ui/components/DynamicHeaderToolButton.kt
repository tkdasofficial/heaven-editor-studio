package com.heaven.editor.studio.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.viewmodel.HeaderActiveFeature
import com.heaven.editor.studio.android.ui.viewmodel.SelectedTool3D

fun selectedTool3DIcon(tool: SelectedTool3D): ImageVector = when (tool) {
    SelectedTool3D.EDIT -> Icons.Outlined.Edit
    SelectedTool3D.SCULPT -> Icons.Outlined.Gesture
    SelectedTool3D.SKELETON -> Icons.Outlined.Accessibility
    SelectedTool3D.RIGGING -> Icons.Outlined.Brush
    SelectedTool3D.UV_EDIT -> Icons.Outlined.Texture
    SelectedTool3D.TEXTURE_PAINT -> Icons.Outlined.Brush
    SelectedTool3D.ANIMATE -> Icons.Outlined.Animation
    SelectedTool3D.MOVE -> Icons.Outlined.OpenWith
    SelectedTool3D.ROTATE -> Icons.AutoMirrored.Outlined.RotateRight
    SelectedTool3D.SCALE -> Icons.Outlined.AspectRatio
    SelectedTool3D.STRETCH -> Icons.Outlined.Height
    SelectedTool3D.TAPER -> Icons.Outlined.FilterList
    SelectedTool3D.UNIFORM_THICKNESS -> Icons.Outlined.RadioButtonUnchecked
    SelectedTool3D.EXTRUDE -> Icons.Outlined.UnfoldMore
    SelectedTool3D.INSET -> Icons.Outlined.CenterFocusStrong
    SelectedTool3D.BEVEL -> Icons.Outlined.RoundedCorner
    SelectedTool3D.LOOP_CUT -> Icons.Outlined.ViewStream
    SelectedTool3D.KNIFE -> Icons.Outlined.ContentCut
    SelectedTool3D.AXIS_CONSTRAINT -> Icons.Outlined.Straighten
}

@Composable
fun DynamicHeaderToolButton(
    toolIcon: ImageVector?,
    toolLabel: String?,
    isToolActive: Boolean,
    precisionControllerActive: Boolean,
    activeFeatures: List<HeaderActiveFeature>,
    onSingleActionClick: () -> Unit,
    onToggleFeature: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    var showMultiMenu by remember { mutableStateOf(false) }

    val hasMultipleFeatures = activeFeatures.size > 1
    val effectiveIcon: ImageVector = when {
        toolIcon != null -> toolIcon
        precisionControllerActive -> Icons.Outlined.ControlCamera
        else -> Icons.Outlined.Block
    }
    val hasVisualGlow = (toolIcon != null && isToolActive) || (toolIcon == null && precisionControllerActive)
    val isNeutralUnselected = toolIcon == null && !precisionControllerActive
    val iconTint = when {
        hasVisualGlow -> Color.White
        isNeutralUnselected -> sc.textDisabled
        else -> Color(0xFF8E939D)
    }
    val bgFill = when {
        hasVisualGlow -> Color(0xFF1E232B)
        else -> sc.buttonIdleFill
    }
    val borderColor = when {
        hasVisualGlow -> Color.White.copy(alpha = 0.72f)
        else -> sc.buttonIdleBorder
    }
    val a11yDescription = when {
        hasMultipleFeatures -> "${activeFeatures.size} active features menu"
        isNeutralUnselected -> "No active tool"
        hasVisualGlow -> "${toolLabel ?: "Precision Controller"} active — tap to deactivate"
        else -> "${toolLabel ?: "Tool"} inactive — tap to reactivate"
    }

    LaunchedEffect(hasMultipleFeatures) {
        if (!hasMultipleFeatures) showMultiMenu = false
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .drawBehind {
                    if (hasVisualGlow) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.42f),
                                    Color.White.copy(alpha = 0.14f),
                                    Color.Transparent
                                ),
                                radius = size.minDimension * 0.72f
                            ),
                            radius = size.minDimension * 0.72f
                        )
                    }
                }
                .clip(CircleShape)
                .background(bgFill, CircleShape)
                .border(BorderStroke(1.2.dp, borderColor), CircleShape)
                .semantics { contentDescription = a11yDescription }
                .clickable {
                    if (hasMultipleFeatures) {
                        showMultiMenu = true
                    } else if (!isNeutralUnselected) {
                        onSingleActionClick()
                    }
                }
                .testTag("dynamic_header_tool_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = effectiveIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
            if (hasMultipleFeatures) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(sc.selectionPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${activeFeatures.size}",
                        color = sc.onActiveFill,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            } else if (precisionControllerActive && toolIcon != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(sc.selectionPrimary)
                )
            }
        }

        StudioDropdownMenu(
            expanded = showMultiMenu && hasMultipleFeatures,
            onDismissRequest = { showMultiMenu = false },
            containerColor = sc.panelElevated,
            modifier = Modifier.testTag("dynamic_header_features_menu")
        ) {
            Text(
                text = "Active Features",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = sc.textSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
            HorizontalDivider(color = sc.hairlineBorder)
            activeFeatures.forEach { feature ->
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = feature.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = sc.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 10.dp)
                            )
                            Text(
                                text = if (feature.checked) "ON" else "OFF",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (feature.checked) sc.success else sc.textDisabled,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Switch(
                                checked = feature.checked,
                                onCheckedChange = {
                                    onToggleFeature(feature.id)
                                },
                                modifier = Modifier.testTag("header_feature_toggle_${feature.id}")
                            )
                        }
                    },
                    onClick = { onToggleFeature(feature.id) }
                )
            }
        }
    }
}
