package com.heaven.editor.studio.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.R
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.LodTier
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.Vec3d
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.LocalStudioMetrics
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import java.text.SimpleDateFormat
import java.util.*

enum class BadgeTone {
    NEUTRAL,
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

@Composable
fun HeavenStudioBrandLogo(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val sc = LocalStudioColors.current

    Row(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("brand_logo"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(7.dp),
            border = BorderStroke(1.dp, sc.hairlineBorder),
            modifier = Modifier.size(28.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_hds_launcher_fg),
                contentDescription = "HEAVEN EDITOR STUDIO Logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .testTag("header_app_icon")
            )
        }
        Text(
            text = "HEAVEN EDITOR STUDIO",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = sc.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StudioIconButton(
    icon: ImageVector,
    label: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    shape: Shape = CircleShape,
    outlined: Boolean = true,
    compact: Boolean = false
) {
    val metrics = LocalStudioMetrics.current
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = enabled && (isHovered || isFocused)

    val bg = when {
        !enabled -> if (outlined) sc.panelElevated else Color.Transparent
        selected -> sc.activeFill
        isHoverOrFocus -> sc.buttonHoverFill
        outlined -> sc.buttonIdleFill
        else -> Color.Transparent
    }
    val border = when {
        !enabled -> if (outlined) sc.hairlineBorder else Color.Transparent
        selected -> sc.activeFill
        isHoverOrFocus -> sc.buttonHoverBorder
        tint != null -> tint.copy(alpha = 0.72f)
        outlined -> sc.buttonIdleBorder
        else -> Color.Transparent
    }
    val iconColor = tint ?: when {
        !enabled -> sc.textDisabled
        selected -> sc.onActiveFill
        isHoverOrFocus -> sc.textPrimary
        else -> sc.buttonIdleLabel
    }
    val minSize = if (compact) 40.dp else metrics.minTouchTarget
    val iconSize = if (compact) 19.dp else 21.dp
    val effectiveShape = if (shape == CircleShape || !metrics.alwaysShowIconLabels) CircleShape else shape

    Box(
        modifier = modifier
            .then(
                if (metrics.alwaysShowIconLabels) {
                    Modifier
                        .defaultMinSize(minWidth = minSize, minHeight = minSize)
                        .padding(horizontal = 0.dp)
                } else {
                    Modifier.size(minSize)
                }
            )
            .clip(effectiveShape)
            .background(bg)
            .then(
                if (border != Color.Transparent) Modifier.border(1.dp, border, effectiveShape) else Modifier
            )
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick
            )
            .then(
                if (metrics.alwaysShowIconLabels) {
                    Modifier.padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 4.dp)
                } else {
                    Modifier
                }
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        if (metrics.alwaysShowIconLabels) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, contentDescription = label, tint = iconColor, modifier = Modifier.size(iconSize))
                Text(label, style = MaterialTheme.typography.labelSmall, color = iconColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Icon(icon, contentDescription = label, tint = iconColor, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
fun StudioSegmentedTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = enabled && (isHovered || isFocused)

    val bg = when {
        !enabled -> sc.panelElevated
        selected -> sc.activeFill
        isHoverOrFocus -> sc.buttonHoverFill
        else -> sc.buttonIdleFill
    }
    val fg = when {
        !enabled -> sc.textDisabled
        selected -> sc.onActiveFill
        isHoverOrFocus -> sc.textPrimary
        else -> sc.buttonIdleLabel
    }
    val border = when {
        !enabled -> sc.hairlineBorder
        selected -> sc.activeFill
        isHoverOrFocus -> sc.buttonHoverBorder
        else -> sc.buttonIdleBorder
    }

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick
            ),
        color = bg,
        shape = CircleShape,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun StudioPanelHeader(
    title: String,
    showBack: Boolean,
    backTestTag: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val sc = LocalStudioColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(sc.panelElevated)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showBack) {
                val interactionSource = remember { MutableInteractionSource() }
                val isHovered by interactionSource.collectIsHoveredAsState()
                val isFocused by interactionSource.collectIsFocusedAsState()
                val isHoverOrFocus = isHovered || isFocused
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (isHoverOrFocus) sc.buttonHoverFill else sc.buttonIdleFill)
                        .border(
                            1.dp,
                            if (isHoverOrFocus) sc.buttonHoverBorder else sc.buttonIdleBorder,
                            CircleShape
                        )
                        .hoverable(interactionSource = interactionSource)
                        .focusable(interactionSource = interactionSource)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = LocalIndication.current,
                            onClick = onBack
                        )
                        .testTag(backTestTag),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = if (isHoverOrFocus) sc.textPrimary else sc.buttonIdleLabel,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = sc.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailingContent != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = trailingContent
                )
            }
        }
        HorizontalDivider(color = sc.hairlineBorder)
    }
}

@Composable
fun StudioSectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp
        ),
        color = sc.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(top = 4.dp, bottom = 2.dp)
    )
}

@Composable
fun StudioCategoryRow(
    icon: ImageVector,
    title: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingCount: String? = null,
    enabled: Boolean = true
) {
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = enabled && (isHovered || isFocused)

    val rowBg = when {
        !enabled -> sc.panelElevated
        isHoverOrFocus -> sc.buttonHoverFill
        else -> sc.buttonIdleFill
    }
    val rowBorder = when {
        !enabled -> sc.hairlineBorder
        isHoverOrFocus -> sc.buttonHoverBorder
        else -> sc.buttonIdleBorder
    }
    val labelTint = when {
        !enabled -> sc.textDisabled
        else -> sc.textPrimary
    }
    val iconTint = when {
        !enabled -> sc.textDisabled
        isHoverOrFocus -> sc.textPrimary
        else -> sc.buttonIdleLabel
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick
            )
            .testTag(testTag),
        color = rowBg,
        shape = CircleShape,
        border = BorderStroke(1.dp, rowBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = labelTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailingCount != null) {
                Text(
                    text = trailingCount,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) sc.textSecondary else sc.textDisabled
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = if (enabled) sc.textSecondary else sc.textDisabled,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun StudioCollapsibleGroup(
    title: String,
    icon: ImageVector,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val sc = LocalStudioColors.current
    val metrics = LocalStudioMetrics.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = sc.panelElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 38.dp)
                    .clickable(onClick = onToggle)
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = sc.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    ),
                    color = sc.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (badgeText != null) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = sc.textSecondary
                    )
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse $title" else "Expand $title",
                    tint = sc.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
            if (metrics.reducedMotion) {
                if (isExpanded) {
                    HorizontalDivider(color = sc.hairlineBorder)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        content = content
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = sc.hairlineBorder)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            content = content
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StudioActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    testTag: String? = null
) {
    val sc = LocalStudioColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isHoverOrFocus = enabled && (isHovered || isFocused)

    val borderCol = when {
        !enabled -> sc.hairlineBorder
        tone == BadgeTone.ERROR -> sc.danger.copy(alpha = 0.65f)
        tone == BadgeTone.WARNING -> sc.warning.copy(alpha = 0.65f)
        isHoverOrFocus -> sc.buttonHoverBorder
        else -> sc.buttonIdleBorder
    }
    val fgCol = when {
        !enabled -> sc.textDisabled
        tone == BadgeTone.ERROR -> sc.danger
        tone == BadgeTone.WARNING -> sc.warning
        isHoverOrFocus -> sc.textPrimary
        else -> sc.buttonIdleLabel
    }

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = CircleShape,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (isHoverOrFocus) sc.buttonHoverFill else sc.buttonIdleFill,
            contentColor = fgCol,
            disabledContainerColor = sc.panelElevated,
            disabledContentColor = sc.textDisabled
        ),
        border = BorderStroke(1.dp, borderCol),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = modifier
            .defaultMinSize(minHeight = 38.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StudioPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val sc = LocalStudioColors.current
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = sc.activeFill,
            contentColor = sc.onActiveFill,
            disabledContainerColor = sc.buttonIdleFill,
            disabledContentColor = sc.textDisabled
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StudioSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    sliderTestTag: String? = null
) {
    val sc = LocalStudioColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = sc.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(valueText, style = StudioMonoTextStyle, color = sc.textSecondary)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = sc.activeFill,
                activeTrackColor = sc.activeFill,
                inactiveTrackColor = sc.buttonIdleBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .then(if (sliderTestTag != null) Modifier.testTag(sliderTestTag) else Modifier)
        )
    }
}

@Composable
fun StudioColorSwatchStrip(
    colors: List<Long>,
    selectedArgb: Long,
    testTagPrefix: String,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        colors.forEachIndexed { idx, argb ->
            val selected = selectedArgb == argb
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) sc.activeFill else sc.hairlineBorder,
                        shape = CircleShape
                    )
                    .clickable { onSelect(argb) }
                    .testTag("${testTagPrefix}_$idx")
            )
        }
    }
}

@Composable
fun StudioOnOffToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitle: String? = null,
    testTag: String? = null
) {
    val sc = LocalStudioColors.current
    val bg = when {
        !enabled -> sc.panelElevated
        checked -> sc.activeFill.copy(alpha = 0.14f)
        else -> sc.buttonIdleFill
    }
    val border = when {
        !enabled -> sc.hairlineBorder
        checked -> sc.activeFill
        else -> sc.buttonIdleBorder
    }
    val badgeBg = when {
        !enabled -> sc.panelBg
        checked -> sc.activeFill
        else -> sc.panelBg
    }
    val badgeFg = when {
        !enabled -> sc.textDisabled
        checked -> sc.onActiveFill
        else -> sc.textSecondary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .semantics {
                stateDescription = if (checked) "ON" else "OFF"
            }
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (!enabled) sc.textDisabled else sc.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = sc.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeBg)
                    .border(0.75.dp, if (checked && enabled) sc.activeFill else sc.hairlineBorder, CircleShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (checked) "ON" else "OFF",
                    style = StudioMonoTextStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = badgeFg
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = sc.onActiveFill,
                    checkedTrackColor = sc.activeFill,
                    checkedBorderColor = sc.activeFill,
                    uncheckedThumbColor = sc.textSecondary,
                    uncheckedTrackColor = sc.panelBg,
                    uncheckedBorderColor = sc.strongBorder
                )
            )
        }
    }
}

@Composable
fun StudioToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    testTag: String? = null
) {
    val sc = LocalStudioColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(if (checked) sc.activeFill.copy(alpha = 0.10f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (checked) sc.activeFill.copy(alpha = 0.55f) else sc.hairlineBorder.copy(alpha = 0.45f),
                shape = CircleShape
            )
            .semantics { stateDescription = if (checked) "ON" else "OFF" }
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = sc.textPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = sc.onActiveFill,
                checkedTrackColor = sc.activeFill,
                checkedBorderColor = sc.activeFill,
                uncheckedThumbColor = sc.textSecondary,
                uncheckedTrackColor = sc.panelBg,
                uncheckedBorderColor = sc.strongBorder
            )
        )
    }
}

@Composable
fun StudioInfoCard(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    badgeText: String? = null,
    badgeTone: BadgeTone = BadgeTone.NEUTRAL
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = sc.cardBg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (title != null || badgeText != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = sc.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (badgeText != null) {
                        CapabilityBadge(text = badgeText, tone = badgeTone)
                    }
                }
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary
            )
        }
    }
}

@Composable
fun StudioStatusPill(
    label: String,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    modifier: Modifier = Modifier
) {
    CapabilityBadge(text = label, tone = tone, modifier = modifier)
}

@Composable
fun StudioNumericInput(
    label: String,
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = LocalStudioColors.current.textPrimary,
    suffix: String = "",
    testTag: String? = null
) {
    val sc = LocalStudioColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            color = accentColor.copy(alpha = 0.16f),
            shape = CircleShape,
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f))
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = accentColor,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
            )
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            singleLine = true,
            suffix = if (suffix.isNotEmpty()) {
                { Text(suffix, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary) }
            } else null,
            textStyle = StudioMonoTextStyle,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .weight(1f)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        )
    }
}

@Composable
fun StudioColorSwatchStrip(
    colors: List<Int>,
    selectedArgb: Int,
    onSelectArgb: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null
) {
    val sc = LocalStudioColors.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = sc.textSecondary)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            colors.forEach { argb ->
                val isSelected = argb == selectedArgb
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) sc.activeFill else sc.hairlineBorder,
                            shape = CircleShape
                        )
                        .clickable { onSelectArgb(argb) }
                )
            }
        }
    }
}

@Composable
fun StudioEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionTestTag: String? = null
) {
    val sc = LocalStudioColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = sc.cardBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, sc.hairlineBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = sc.textSecondary, modifier = Modifier.size(24.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = sc.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = sc.textSecondary
            )
            if (actionLabel != null && onAction != null) {
                StudioActionButton(
                    label = actionLabel,
                    onClick = onAction,
                    testTag = actionTestTag,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun CapabilityBadge(
    text: String,
    isWarning: Boolean = false,
    modifier: Modifier = Modifier,
    tone: BadgeTone = if (isWarning) BadgeTone.WARNING else BadgeTone.NEUTRAL
) {
    val sc = LocalStudioColors.current
    val (bg, fg, borderColor) = when (tone) {
        BadgeTone.NEUTRAL -> Triple(
            sc.cardBg,
            sc.textSecondary,
            sc.hairlineBorder
        )
        BadgeTone.INFO -> Triple(
            sc.info.copy(alpha = 0.16f),
            sc.info,
            sc.info.copy(alpha = 0.55f)
        )
        BadgeTone.SUCCESS -> Triple(
            sc.success.copy(alpha = 0.16f),
            sc.success,
            sc.success.copy(alpha = 0.55f)
        )
        BadgeTone.WARNING -> Triple(
            sc.warning.copy(alpha = 0.16f),
            sc.warning,
            sc.warning.copy(alpha = 0.55f)
        )
        BadgeTone.ERROR -> Triple(
            sc.danger.copy(alpha = 0.16f),
            sc.danger,
            sc.danger.copy(alpha = 0.55f)
        )
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = CircleShape,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1
        )
    }
}

private class PreprojectedWireThumbnail(
    val gridLines: FloatArray,
    val wireLines: FloatArray
)

@Composable
fun ProjectContentThumbnail(
    doc: ProjectDocument,
    modifier: Modifier = Modifier
) {
    val bg = MaterialTheme.colorScheme.surfaceContainerLowest
    val border = MaterialTheme.colorScheme.outlineVariant
    val primaryWire = MaterialTheme.colorScheme.onSurface
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (doc.metadata.type == ProjectType.VIDEO_EDITOR && doc.state3D.objects.none { it.isVisible }) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.VideoLibrary,
                    contentDescription = "Video Project",
                    tint = neutral.copy(alpha = 0.72f),
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = "${doc.videoConfig.widthPx}×${doc.videoConfig.heightPx} • ${doc.videoConfig.frameRateFps}fps",
                    style = MaterialTheme.typography.labelSmall,
                    color = neutral
                )
            }
        } else if (doc.metadata.type.is3D) {
            val objects = remember(doc.metadata.id, doc.metadata.modifiedAt, doc.state3D.objects) {
                doc.state3D.objects.filter { it.isVisible }
            }
            if (objects.isEmpty()) {
                Icon(
                    imageVector = Icons.Outlined.ViewInAr,
                    contentDescription = "Blank 3D Project",
                    tint = neutral.copy(alpha = 0.55f),
                    modifier = Modifier.size(28.dp)
                )
            } else {
                val projected = remember(doc.metadata.id, doc.metadata.modifiedAt, doc.state3D.camera, objects) {
                    runCatching {
                        val cam = doc.state3D.camera
                        val origin = Vec3d(cam.targetX, cam.targetY, cam.targetZ)
                        val eyeRel = Math3D.cameraEyeD(
                            cam.targetX, cam.targetY, cam.targetZ,
                            cam.yawDeg, cam.pitchDeg, cam.distance
                        ) - origin
                        val view = Math3D.lookAt(eyeRel.toVec3(), Vec3(0f, 0f, 0f), Vec3(0f, 1f, 0f))
                        val (nearP, farP) = Math3D.computeDynamicNearFar(cam.distance, 10_000.0)
                        val proj = Math3D.perspective(45f, 1.75f, nearP, farP)
                        val vp = Math3D.multiply(proj, view)

                        val gridOut = ArrayList<Float>(20)
                        for (g in -2..2) {
                            val a = Math3D.projectPoint(Vec3(g.toFloat(), 0f, -2f), vp, 1f, 1f)
                            val b = Math3D.projectPoint(Vec3(g.toFloat(), 0f, 2f), vp, 1f, 1f)
                            if (a != null && b != null &&
                                a.first.isFinite() && a.second.isFinite() &&
                                b.first.isFinite() && b.second.isFinite()
                            ) {
                                gridOut.add(a.first); gridOut.add(a.second)
                                gridOut.add(b.first); gridOut.add(b.second)
                            }
                        }

                        val wireOut = ArrayList<Float>(512)
                        val mvpScratch = FloatArray(16)
                        val maxTotalSegments = 240
                        var totalSegments = 0
                        for (obj in objects.take(5)) {
                            if (totalSegments >= maxTotalSegments) break
                            val mesh = PrimitiveMeshGenerator.generateForObject(obj, 12, LodTier.LOD2_LOW)
                            val model = Math3D.trsMatrixRelative(
                                obj.transform.locX, obj.transform.locY, obj.transform.locZ,
                                origin,
                                obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
                                obj.transform.scaleX, obj.transform.scaleY, obj.transform.scaleZ
                            )
                            Math3D.multiplyInto(mvpScratch, vp, model)
                            val segCount = mesh.wireIndices.size / 2
                            if (segCount <= 0) continue
                            val stride = maxOf(1, segCount / 64) * 2
                            var idx = 0
                            while (idx + 1 < mesh.wireIndices.size && totalSegments < maxTotalSegments) {
                                val ia = (mesh.wireIndices[idx].toInt() and 0xFFFF) * 3
                                val ib = (mesh.wireIndices[idx + 1].toInt() and 0xFFFF) * 3
                                if (ia >= 0 && ib >= 0 && ia + 2 < mesh.vertices.size && ib + 2 < mesh.vertices.size) {
                                    val pa = Math3D.projectPoint(Vec3(mesh.vertices[ia], mesh.vertices[ia + 1], mesh.vertices[ia + 2]), mvpScratch, 1f, 1f)
                                    val pb = Math3D.projectPoint(Vec3(mesh.vertices[ib], mesh.vertices[ib + 1], mesh.vertices[ib + 2]), mvpScratch, 1f, 1f)
                                    if (pa != null && pb != null &&
                                        pa.first.isFinite() && pa.second.isFinite() &&
                                        pb.first.isFinite() && pb.second.isFinite()
                                    ) {
                                        wireOut.add(pa.first); wireOut.add(pa.second)
                                        wireOut.add(pb.first); wireOut.add(pb.second)
                                        totalSegments++
                                    }
                                }
                                idx += stride
                            }
                        }
                        PreprojectedWireThumbnail(gridOut.toFloatArray(), wireOut.toFloatArray())
                    }.getOrElse {
                        PreprojectedWireThumbnail(FloatArray(0), FloatArray(0))
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    if (!w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f) return@Canvas
                    val gLines = projected.gridLines
                    val gridColor = neutral.copy(alpha = 0.22f)
                    var gi = 0
                    while (gi + 3 < gLines.size) {
                        drawLine(
                            gridColor,
                            Offset(gLines[gi] * w, gLines[gi + 1] * h),
                            Offset(gLines[gi + 2] * w, gLines[gi + 3] * h),
                            1f
                        )
                        gi += 4
                    }
                    val wLines = projected.wireLines
                    val wireColor = primaryWire.copy(alpha = 0.88f)
                    var wi = 0
                    while (wi + 3 < wLines.size) {
                        drawLine(
                            wireColor,
                            Offset(wLines[wi] * w, wLines[wi + 1] * h),
                            Offset(wLines[wi + 2] * w, wLines[wi + 3] * h),
                            1.3f
                        )
                        wi += 4
                    }
                }
            }
        } else {
            val frame = doc.state2D.frames.firstOrNull()
            val hasContent = frame != null && frame.layers.any {
                it.strokes.isNotEmpty() || it.shapes.isNotEmpty() || it.texts.isNotEmpty() || it.paths.isNotEmpty()
            }
            if (!hasContent) {
                if (doc.metadata.type == ProjectType.IMAGE_EDITOR) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Image,
                            contentDescription = "Image Editor Project",
                            tint = neutral.copy(alpha = 0.72f),
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = "${doc.canvas2D.widthPx}×${doc.canvas2D.heightPx}",
                            style = MaterialTheme.typography.labelSmall,
                            color = neutral
                        )
                    }
                } else {
                    Icon(
                        imageVector = if (doc.metadata.type.isAnimated) Icons.Outlined.MovieCreation else Icons.Outlined.Brush,
                        contentDescription = "Blank 2D Project",
                        tint = neutral.copy(alpha = 0.55f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            } else {
                val scratchPath = remember { Path() }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cw = doc.canvas2D.widthPx.toFloat().coerceAtLeast(1f)
                    val ch = doc.canvas2D.heightPx.toFloat().coerceAtLeast(1f)
                    val sx = size.width / cw
                    val sy = size.height / ch
                    if (!sx.isFinite() || !sy.isFinite()) return@Canvas
                    frame!!.layers.asReversed().take(4).forEach { layer ->
                        if (!layer.isVisible) return@forEach
                        layer.shapes.take(24).forEach { sh ->
                            if (!sh.x.isFinite() || !sh.y.isFinite() || !sh.width.isFinite() || !sh.height.isFinite()) return@forEach
                            val c = Color(sh.fillArgb)
                            when (sh.kind) {
                                ShapeKind2D.ELLIPSE -> drawOval(c, topLeft = Offset(sh.x * sx, sh.y * sy), size = Size(sh.width * sx, sh.height * sy))
                                ShapeKind2D.LINE, ShapeKind2D.ARROW -> drawLine(c, Offset(sh.x * sx, sh.y * sy), Offset((sh.x + sh.width) * sx, (sh.y + sh.height) * sy), strokeWidth = 2f)
                                else -> drawRect(c, topLeft = Offset(sh.x * sx, sh.y * sy), size = Size(sh.width * sx, sh.height * sy))
                            }
                        }
                        layer.strokes.take(20).forEach { st ->
                            if (st.points.size >= 2) {
                                val step = maxOf(1, st.points.size / 20)
                                val p0 = st.points.first()
                                if (!p0.x.isFinite() || !p0.y.isFinite()) return@forEach
                                scratchPath.rewind()
                                scratchPath.moveTo(p0.x * sx, p0.y * sy)
                                var i = step
                                while (i < st.points.size) {
                                    val pt = st.points[i]
                                    if (pt.x.isFinite() && pt.y.isFinite()) {
                                        scratchPath.lineTo(pt.x * sx, pt.y * sy)
                                    }
                                    i += step
                                }
                                val pLast = st.points.last()
                                if (pLast.x.isFinite() && pLast.y.isFinite()) {
                                    scratchPath.lineTo(pLast.x * sx, pLast.y * sy)
                                }
                                val sw = if (st.width.isFinite()) (st.width * sx).coerceIn(1.5f, 12f) else 2f
                                drawPath(scratchPath, color = Color(st.colorArgb), style = Stroke(width = sw))
                            }
                        }
                        layer.texts.take(20).forEach { tx ->
                            if (!tx.x.isFinite() || !tx.y.isFinite()) return@forEach
                            drawRect(
                                color = primaryWire.copy(alpha = 0.7f),
                                topLeft = Offset(tx.x * sx, tx.y * sy),
                                size = Size(24f, 6f)
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatRelativeTimestamp(timestamp: Long): String {
    val diff = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
    val mins = diff / 60_000L
    val hours = diff / 3_600_000L
    val days = diff / 86_400_000L
    return when {
        mins < 1 -> "Just now"
        mins < 60 -> "${mins}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestamp))
    }
}

fun formatExactTimestamp(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
