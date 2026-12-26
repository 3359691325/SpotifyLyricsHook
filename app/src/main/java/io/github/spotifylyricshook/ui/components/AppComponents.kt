package io.github.spotifylyricshook.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.ui.theme.SourceBrandColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    cornerRadius: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun SectionTitleRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun PillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    leadingDotColor: Color? = null,
    icon: ImageVector? = null
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
            }
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Bento 快捷功能磁贴（点按即切换，带状态着色与轻触反馈）
 */
@Composable
fun BentoToggleTile(
    icon: ImageVector,
    title: String,
    statusText: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    val haptic = LocalHapticFeedback.current
    val bgColor by animateColorAsState(
        targetValue = if (active) {
            accentColor.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        label = "bentoBg_$title"
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) {
            accentColor.copy(alpha = 0.38f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        label = "bentoBorder_$title"
    )
    val iconBg by animateColorAsState(
        targetValue = if (active) accentColor else MaterialTheme.colorScheme.surfaceContainerHighest,
        label = "bentoIconBg_$title"
    )
    val iconTint by animateColorAsState(
        targetValue = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "bentoIconTint_$title"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(iconBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (active) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 现代胶囊分段选择器
 */
@Composable
fun SegmentedPillBar(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                val bg by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
                    label = "segBg_$idx"
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    label = "segFg_$idx"
                )
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(idx) },
                    shape = RoundedCornerShape(10.dp),
                    color = bg,
                    shadowElevation = if (selected) 1.dp else 0.dp
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (checked) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun SubtleInsetDivider(startPadding: Dp = 50.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startPadding, top = 4.dp, bottom = 4.dp),
        thickness = 0.75.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    )
}

/**
 * 精致时间轴偏移校准控件（50ms 步进 + 触感反馈 + 多档快捷微调）
 */
@Composable
fun TimingOffsetControl(
    title: String,
    subtitle: String,
    offsetMs: Int,
    rangeMs: IntRange,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    resetKey: Any = Unit,
    onLiveChange: ((Int) -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    var sliderValue by remember(offsetMs, resetKey) { mutableFloatStateOf(offsetMs.toFloat()) }
    var lastSnapped by remember(offsetMs, resetKey) { mutableIntStateOf(offsetMs) }
    var lastLiveEmitMs by remember { mutableStateOf(0L) }

    val displayMs = sliderValue.roundToInt()
    val (badgeText, badgeBg, badgeFg) = when {
        displayMs < 0 -> Triple(
            "提前 ${String.format(Locale.US, "%.2f", -displayMs / 1000f)}s",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        displayMs > 0 -> Triple(
            "延后 ${String.format(Locale.US, "%.2f", displayMs / 1000f)}s",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        else -> Triple(
            "0.00s",
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            PillBadge(text = badgeText, containerColor = badgeBg, contentColor = badgeFg)
        }

        Slider(
            value = sliderValue.coerceIn(rangeMs.first.toFloat(), rangeMs.last.toFloat()),
            enabled = enabled,
            onValueChange = { raw ->
                val snapped = ((raw / 50f).roundToInt() * 50).coerceIn(rangeMs.first, rangeMs.last)
                sliderValue = snapped.toFloat()
                if (snapped != lastSnapped) {
                    lastSnapped = snapped
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (onLiveChange != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastLiveEmitMs >= 120L) {
                            lastLiveEmitMs = now
                            onLiveChange(snapped)
                        }
                    }
                }
            },
            onValueChangeFinished = {
                val finalMs = (sliderValue / 50f).roundToInt() * 50
                onChange(finalMs.coerceIn(rangeMs.first, rangeMs.last))
            },
            valueRange = rangeMs.first.toFloat()..rangeMs.last.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickStepChip("-0.5s", enabled = enabled, modifier = Modifier.weight(1f)) {
                onChange((offsetMs - 500).coerceIn(rangeMs.first, rangeMs.last))
            }
            QuickStepChip("-0.1s", enabled = enabled, modifier = Modifier.weight(1f)) {
                onChange((offsetMs - 100).coerceIn(rangeMs.first, rangeMs.last))
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled && offsetMs != 0) { onChange(0) },
                shape = RoundedCornerShape(10.dp),
                color = if (offsetMs != 0) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        tint = if (offsetMs != 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = "归零",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (offsetMs != 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.outline
                    )
                }
            }
            QuickStepChip("+0.1s", enabled = enabled, modifier = Modifier.weight(1f)) {
                onChange((offsetMs + 100).coerceIn(rangeMs.first, rangeMs.last))
            }
            QuickStepChip("+0.5s", enabled = enabled, modifier = Modifier.weight(1f)) {
                onChange((offsetMs + 500).coerceIn(rangeMs.first, rangeMs.last))
            }
        }
    }
}

@Composable
private fun QuickStepChip(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * 平台品牌配色 + 弹簧动画拖动排序歌词源列表
 */
@Composable
fun DraggableSourcePriorityList(
    sources: List<LyricsSource>,
    enabledSources: Set<LyricsSource>,
    onDraggingChanged: (Boolean) -> Unit,
    onMove: (Int, Int) -> Unit,
    onToggle: (LyricsSource, Boolean) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val itemHeightDp = 72.dp
    val spacingDp = 10.dp
    val slotPitchPx = with(density) { (itemHeightDp + spacingDp).toPx() }
    val totalHeightDp = itemHeightDp * sources.size + spacingDp * (sources.size - 1).coerceAtLeast(0)

    val latestSources by rememberUpdatedState(sources)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestOnDraggingChanged by rememberUpdatedState(onDraggingChanged)

    var draggingSource by remember { mutableStateOf<LyricsSource?>(null) }
    var draggingY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalHeightDp)
    ) {
        LyricsSource.entries.forEach { source ->
            key(source) {
                val slotIndex = sources.indexOf(source).coerceAtLeast(0)
                val isDragging = draggingSource == source
                val isEnabled = source in enabledSources
                val brandColor = SourceBrandColors.colorFor(source)
                val targetY = slotIndex * slotPitchPx

                val animatedY by animateFloatAsState(
                    targetValue = if (isDragging) draggingY else targetY,
                    animationSpec = if (isDragging) {
                        spring(stiffness = Spring.StiffnessHigh)
                    } else {
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    },
                    label = "slotY_${source.name}"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isDragging) 1.025f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "scale_${source.name}"
                )
                val elevation by animateDpAsState(
                    targetValue = if (isDragging) 10.dp else 0.dp,
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "elev_${source.name}"
                )
                val containerColor by animateColorAsState(
                    targetValue = if (isDragging) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    },
                    label = "bg_${source.name}"
                )
                val borderColor by animateColorAsState(
                    targetValue = when {
                        isDragging -> brandColor
                        isEnabled -> brandColor.copy(alpha = 0.25f)
                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    },
                    label = "border_${source.name}"
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeightDp)
                        .zIndex(if (isDragging) 10f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) draggingY else animatedY
                            scaleX = scale
                            scaleY = scale
                        },
                    shape = RoundedCornerShape(18.dp),
                    shadowElevation = elevation,
                    color = containerColor,
                    border = BorderStroke(if (isDragging) 1.5.dp else 1.dp, borderColor)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 左侧拖动手柄
                        Box(
                            modifier = Modifier
                                .width(32.dp)
                                .height(52.dp)
                                .pointerInput(source) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            val startIdx = latestSources.indexOf(source).coerceAtLeast(0)
                                            draggingSource = source
                                            draggingY = startIdx * slotPitchPx
                                            latestOnDraggingChanged(true)
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDragEnd = {
                                            draggingSource = null
                                            latestOnDraggingChanged(false)
                                        },
                                        onDragCancel = {
                                            draggingSource = null
                                            latestOnDraggingChanged(false)
                                        },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            val curList = latestSources
                                            val maxY = (curList.lastIndex * slotPitchPx).coerceAtLeast(0f)
                                            draggingY = (draggingY + dragAmount).coerceIn(0f, maxY)

                                            val curIdx = curList.indexOf(source)
                                            val targetIdx = (draggingY / slotPitchPx)
                                                .roundToInt()
                                                .coerceIn(0, curList.lastIndex)
                                            if (curIdx >= 0 && targetIdx != curIdx) {
                                                latestOnMove(curIdx, targetIdx)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragIndicator,
                                contentDescription = "拖动排序",
                                tint = if (isDragging) brandColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // 平台色序号徽章
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isEnabled) brandColor.copy(alpha = 0.16f)
                                    else MaterialTheme.colorScheme.surfaceContainerHigh
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${slotIndex + 1}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isEnabled) brandColor else MaterialTheme.colorScheme.outline
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = source.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isEnabled) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    }
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isEnabled) {
                                        brandColor.copy(alpha = 0.12f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    }
                                ) {
                                    Text(
                                        text = source.tag,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isEnabled) brandColor else MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                            Text(
                                text = source.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Switch(
                            checked = isEnabled,
                            onCheckedChange = { checked -> onToggle(source, checked) }
                        )
                    }
                }
            }
        }
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun launchSpotifyApp(context: Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launchIntent) }
            .onFailure { Toast.makeText(context, "打开 Spotify 失败", Toast.LENGTH_SHORT).show() }
    } else {
        Toast.makeText(context, "未检测到已安装的 Spotify 客户端", Toast.LENGTH_SHORT).show()
    }
}

fun formatOffsetShort(offsetMs: Int): String = when {
    offsetMs < 0 -> "提前 ${String.format(Locale.US, "%.2f", -offsetMs / 1000f)}s"
    offsetMs > 0 -> "延后 ${String.format(Locale.US, "%.2f", offsetMs / 1000f)}s"
    else -> "0.00s"
}
