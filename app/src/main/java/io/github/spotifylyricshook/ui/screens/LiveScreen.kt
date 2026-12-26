package io.github.spotifylyricshook.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.SavedTrackEntry
import io.github.spotifylyricshook.debug.DebugSnapshot
import io.github.spotifylyricshook.ui.HookViewModel
import io.github.spotifylyricshook.ui.components.AppCard
import io.github.spotifylyricshook.ui.components.PillBadge
import io.github.spotifylyricshook.ui.components.SegmentedPillBar
import io.github.spotifylyricshook.ui.components.TimingOffsetControl
import io.github.spotifylyricshook.ui.components.copyToClipboard
import io.github.spotifylyricshook.ui.components.formatOffsetShort
import io.github.spotifylyricshook.ui.theme.SourceBrandColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LiveScreen(
    vm: HookViewModel,
    openManualSearchSignal: Int,
    onConsumeManualSearchSignal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val snap by vm.debugSnapshot.collectAsState()
    val savedEntries by vm.savedEntries.collectAsState()

    var subTab by remember { mutableIntStateOf(0) }
    var showManualSheet by remember { mutableStateOf(false) }
    var showOffsetDrawer by remember { mutableStateOf(false) }
    var showTimestamps by remember { mutableStateOf(true) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var overrideRefreshTick by remember { mutableIntStateOf(0) }

    val hasTrack = snap.trackTitle.isNotBlank() || snap.trackId.isNotBlank()
    val hasOverride = remember(snap.trackId, snap.trackTitle, snap.trackArtist, overrideRefreshTick, savedEntries) {
        vm.hasCurrentTrackOverride()
    }
    var trackOffsetMs by remember(snap.trackId, snap.trackTitle, snap.trackArtist, overrideRefreshTick, savedEntries) {
        mutableIntStateOf(vm.getCurrentTrackOffsetMs())
    }

    LaunchedEffect(Unit) {
        vm.refreshDebugSnapshot()
    }

    LaunchedEffect(openManualSearchSignal) {
        if (openManualSearchSignal > 0) {
            showManualSheet = true
            onConsumeManualSearchSignal()
        }
    }

    val updatedText = remember(snap.updatedAtMs) {
        if (snap.updatedAtMs <= 0L) "待同步"
        else SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snap.updatedAtMs))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 顶部精简标题栏 + 快捷工具
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "实况与词库",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                PillBadge(
                    text = updatedText,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(
                    onClick = {
                        val text = when (subTab) {
                            0 -> snap.toLrcText()
                            1 -> snap.toSummaryText() + "\n--- Logs ---\n" + snap.logs.joinToString("\n")
                            else -> ""
                        }
                        if (text.isNotBlank()) {
                            copyToClipboard(context, "SLH_Live", text)
                            Toast.makeText(
                                context,
                                if (subTab == 0) "已复制完整 LRC 歌词" else "已复制调试日志",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(context, "当前无内容可复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", modifier = Modifier.size(16.dp))
                }
                FilledTonalIconButton(
                    onClick = { vm.refreshDebugSnapshot() },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", modifier = Modifier.size(16.dp))
                }
                FilledTonalIconButton(
                    onClick = {
                        if (subTab == 2 && savedEntries.isNotEmpty()) {
                            showClearAllConfirm = true
                        } else {
                            vm.clearDebugSnapshot()
                        }
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Rounded.ClearAll, contentDescription = "清空", modifier = Modifier.size(16.dp))
                }
            }
        }

        // 紧凑型当前曲目卡片（将 65%+ 屏幕空间留给歌词与词库）
        AppCard(padding = 14.dp, cornerRadius = 22.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (hasTrack) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = if (hasTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snap.trackTitle.ifBlank { "等待 Spotify 播放曲目" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(snap.trackArtist.ifBlank { "播放歌曲后将自动追踪并同步" })
                            if (snap.durationMs > 0L) append(" · ${snap.formatDuration()}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (snap.provider.isNotBlank()) {
                    PillBadge(
                        text = if (hasOverride) "已手动绑定" else snap.provider,
                        containerColor = if (hasOverride) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (hasOverride) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 紧凑操作栏：搜词修正 + 折叠式单曲偏移 + 解绑
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { showManualSheet = true },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("搜词绑定", style = MaterialTheme.typography.labelLarge)
                }

                if (hasTrack) {
                    val offsetActive = showOffsetDrawer || trackOffsetMs != 0
                    FilledTonalButton(
                        onClick = { showOffsetDrawer = !showOffsetDrawer },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (offsetActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (trackOffsetMs != 0) formatOffsetShort(trackOffsetMs) else "单曲偏移",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                if (hasOverride) {
                    FilledTonalIconButton(
                        onClick = {
                            vm.clearCurrentTrackOverride {
                                overrideRefreshTick++
                                Toast.makeText(context, "已解除手动绑定，切歌恢复自动匹配", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = "解绑", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // 按需展开的单曲偏移校准面板
            AnimatedVisibility(visible = showOffsetDrawer && hasTrack) {
                Column {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        thickness = 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                    TimingOffsetControl(
                        title = "单曲时间轴微调",
                        subtitle = "仅对此歌曲生效，拖动后词幕实时刷新",
                        offsetMs = trackOffsetMs,
                        rangeMs = -3000..3000,
                        compact = true,
                        resetKey = "${snap.trackId}|${snap.trackTitle}|${snap.trackArtist}",
                        onLiveChange = { live ->
                            vm.previewCurrentTrackOffsetMs(live)
                        },
                        onChange = { next ->
                            trackOffsetMs = vm.setCurrentTrackOffsetMs(next)
                        }
                    )
                }
            }
        }

        // 三段式内容切换：歌词 / 日志 / 绑定库
        SegmentedPillBar(
            options = listOf(
                "歌词 (${snap.lyrics.size})",
                "日志 (${snap.logs.size})",
                "绑定库 (${savedEntries.size})"
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it }
        )

        // 主内容区（占据绝大部分视觉空间）
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        ) {
            when (subTab) {
                0 -> LyricsViewerPane(
                    snap = snap,
                    showTimestamps = showTimestamps,
                    onToggleTimestamps = { showTimestamps = !showTimestamps },
                    onCopyLine = { lineText ->
                        copyToClipboard(context, "SLH_Line", lineText)
                        Toast.makeText(context, "已复制该行歌词", Toast.LENGTH_SHORT).show()
                    }
                )
                1 -> DiagnosticLogsPane(snap = snap)
                else -> SavedLibraryPane(
                    entries = savedEntries,
                    onRemove = { entry ->
                        vm.removeSavedEntry(entry)
                        overrideRefreshTick++
                        Toast.makeText(context, "已移除《${entry.title}》的自定义记录", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    if (showManualSheet) {
        ManualMatchBottomSheet(
            vm = vm,
            initialQuery = listOf(snap.trackTitle, snap.trackArtist).filter { it.isNotBlank() }.joinToString(" "),
            onDismiss = { showManualSheet = false },
            onBound = { msg ->
                overrideRefreshTick++
                showManualSheet = false
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        )
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("清空全部自定义绑定？") },
            text = { Text("将移除全部 ${savedEntries.size} 首曲目的手动绑定歌词与单曲时间偏移，之后切歌将恢复自动匹配。") },
            confirmButton = {
                Button(
                    onClick = {
                        vm.clearAllSavedEntries()
                        overrideRefreshTick++
                        showClearAllConfirm = false
                        Toast.makeText(context, "已清空绑定库", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun LyricsViewerPane(
    snap: DebugSnapshot,
    showTimestamps: Boolean,
    onToggleTimestamps: () -> Unit,
    onCopyLine: (String) -> Unit
) {
    if (snap.lyrics.isEmpty()) {
        EmptyStateBox(
            icon = Icons.Rounded.Lyrics,
            title = "暂无已抓取歌词",
            subtitle = "在 Spotify 播放任意歌曲后，中文/逐字歌词会自动同步到这里"
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部精简信息条 + 时间戳显隐开关
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${snap.syncMode.ifBlank { "同步模式" }} · 点击任意行复制",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onToggleTimestamps),
                shape = CircleShape,
                color = if (showTimestamps) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = if (showTimestamps) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (showTimestamps) "时间轴开" else "纯歌词",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (showTimestamps) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(snap.lyrics) { _, line ->
                val parts = line.words.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onCopyLine(line.words) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showTimestamps) {
                        Text(
                            text = line.formatTimestamp(),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        parts.forEachIndexed { lineIdx, text ->
                            Text(
                                text = text,
                                style = if (lineIdx == 0) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
                                fontWeight = if (lineIdx == 0) FontWeight.Medium else FontWeight.Normal,
                                color = when (lineIdx) {
                                    0 -> MaterialTheme.colorScheme.onSurface
                                    1 -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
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
private fun DiagnosticLogsPane(snap: DebugSnapshot) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (snap.attemptChain.isNotBlank() || snap.cardStatus.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "命中链路：${snap.attemptChain.ifBlank { "-" }}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (snap.cardStatus.isNotBlank()) {
                    Text(
                        text = "卡片状态：${snap.cardStatus}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(thickness = 0.75.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }

        if (snap.logs.isEmpty()) {
            EmptyStateBox(
                icon = Icons.Rounded.Terminal,
                title = "暂无调试日志",
                subtitle = "Spotify 触发歌词拦截或词幕推送时，日志将实时显示于此"
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(snap.logs.asReversed()) { _, logLine ->
                    val lineColor = when {
                        logLine.contains("失败") || logLine.contains("未命中") || logLine.contains("超时") ->
                            MaterialTheme.colorScheme.error
                        logLine.contains("命中") || logLine.contains("补全") || logLine.contains("已推送") || logLine.contains("已连接") ->
                            MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                    }
                    Text(
                        text = logLine,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = lineColor
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedLibraryPane(
    entries: List<SavedTrackEntry>,
    onRemove: (SavedTrackEntry) -> Unit
) {
    if (entries.isEmpty()) {
        EmptyStateBox(
            icon = Icons.Rounded.BookmarkBorder,
            title = "还没有保存的自定义曲目",
            subtitle = "当你为歌曲「手动绑定歌词」或设置「单曲偏移」后，可在这里统一管理"
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(entries, key = { it.key }) { entry ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (entry.artist.isNotBlank()) {
                            Text(
                                text = entry.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (entry.hasManualLyrics) {
                                PillBadge(
                                    text = "${entry.provider} · ${entry.lineCount}行",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            if (entry.hasCustomOffset) {
                                PillBadge(
                                    text = "偏移 ${formatOffsetShort(entry.offsetMs)}",
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }
                    IconButton(onClick = { onRemove(entry) }) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除记录",
                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateBox(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * 全宽底部抽屉式「手动搜词与绑定」面板（替代拥挤的弹窗，阅读候选与预览歌词更宽敞）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualMatchBottomSheet(
    vm: HookViewModel,
    initialQuery: String,
    onDismiss: () -> Unit,
    onBound: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates by vm.manualCandidates.collectAsState()
    val isSearching by vm.isSearchingManual.collectAsState()
    val previewingKey by vm.previewingKey.collectAsState()
    val previewMap by vm.previewLyricsMap.collectAsState()
    val isApplying by vm.isApplyingOverride.collectAsState()

    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedSource by remember { mutableStateOf<LyricsSource?>(null) }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) {
            vm.searchManualCandidates(initialQuery, null)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column {
                Text(
                    text = "手动搜词并绑定",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "支持按平台筛选、实时预览歌词，绑定后对该歌曲永久生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("输入歌名或歌手") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (!isSearching && query.isNotBlank()) {
                                vm.searchManualCandidates(query, selectedSource)
                            }
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { vm.searchManualCandidates(query, selectedSource) },
                    enabled = !isSearching && query.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp)
                ) {
                    Text(if (isSearching) "搜索中" else "搜索")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedSource == null,
                    onClick = {
                        selectedSource = null
                        if (query.isNotBlank()) vm.searchManualCandidates(query, null)
                    },
                    label = { Text("全平台") }
                )
                listOf(LyricsSource.QQ, LyricsSource.NETEASE, LyricsSource.KUGOU).forEach { src ->
                    FilterChip(
                        selected = selectedSource == src,
                        onClick = {
                            selectedSource = src
                            if (query.isNotBlank()) vm.searchManualCandidates(query, src)
                        },
                        label = { Text(src.shortLabel) }
                    )
                }
            }

            when {
                isSearching -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                            Text("正在多源检索歌词候选...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                candidates.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂无匹配候选，可精简关键词或切换平台重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(candidates) { _, cand ->
                            val key = "${cand.source.name}:${cand.id}"
                            val preview = previewMap[key]
                            val isPrevLoading = previewingKey == key
                            val brandColor = SourceBrandColors.colorFor(cand.source)

                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    0.75.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PillBadge(
                                            text = cand.source.shortLabel,
                                            containerColor = brandColor.copy(alpha = 0.16f),
                                            contentColor = brandColor
                                        )
                                        Text(
                                            text = cand.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = cand.formatDuration(),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Text(
                                        text = buildString {
                                            append(cand.artist.ifBlank { "未知歌手" })
                                            if (cand.album.isNotBlank()) append(" · ${cand.album}")
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    if (!preview.isNullOrBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLow
                                        ) {
                                            Text(
                                                text = preview,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(10.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { vm.previewCandidate(cand) },
                                            enabled = !isPrevLoading && !isApplying,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 8.dp)
                                        ) {
                                            Text(if (isPrevLoading) "加载中..." else "预览歌词")
                                        }
                                        Button(
                                            onClick = {
                                                vm.applyCandidateOverride(cand) { ok, msg ->
                                                    if (ok) onBound(msg)
                                                }
                                            },
                                            enabled = !isApplying,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 8.dp)
                                        ) {
                                            Text(if (isApplying) "绑定中..." else "绑定此词")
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
}
