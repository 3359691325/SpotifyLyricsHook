package io.github.spotifylyricshook

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.ui.HookViewModel
import io.github.spotifylyricshook.ui.theme.SpotifyLyricsHookTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SpotifyLyricsHookTheme {
                val vm: HookViewModel = viewModel()
                HookManagerApp(vm)
            }
        }
    }
}

@Composable
private fun HookManagerApp(vm: HookViewModel) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = { Text("配置", fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null) },
                    label = { Text("实时", fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Science, contentDescription = null) },
                    label = { Text("测试", fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Normal) }
                )
            }
        }
    ) { padding ->
        Crossfade(
            targetState = selectedTab,
            modifier = Modifier.padding(padding),
            label = "mainTabCrossfade"
        ) { tab ->
            when (tab) {
                0 -> StatusAndConfigScreen(vm)
                1 -> LiveDebugScreen(vm)
                else -> LyricsTestScreen(vm)
            }
        }
    }
}

@Composable
private fun StatusAndConfigScreen(vm: HookViewModel, modifier: Modifier = Modifier) {
    val config by vm.config.collectAsState()
    val activated = vm.isModuleActivated
    var isDraggingPriority by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState(), enabled = !isDraggingPriority)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 顶部品牌标题行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Spotify Lyrics",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "多源中文逐字歌词 · 词幕状态栏联动",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(
                text = "v${BuildConfig.VERSION_NAME}",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }

        // 模块激活状态 Hero 卡片
        val heroBrush = if (activated) {
            Brush.horizontalGradient(
                listOf(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.secondaryContainer
                )
            )
        } else {
            Brush.horizontalGradient(
                listOf(
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                )
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Color.Transparent,
            border = BorderStroke(
                1.dp,
                if (activated) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(heroBrush)
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(
                            if (activated) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (activated) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = if (activated) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activated) "LSPosed 模块已激活" else "模块尚未在 LSPosed 激活",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (activated) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        }
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (activated) {
                            "配置已与 Spotify 实时同步，切歌或重播立即生效"
                        } else {
                            "请在 LSPosed 启用本模块并勾选 com.spotify.music 后重启 Spotify"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activated) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                        }
                    )
                }
            }
        }

        // 核心功能开关分组
        SectionHeader(icon = Icons.Rounded.Tune, title = "核心功能")
        SectionCard {
            SettingToggleRow(
                icon = Icons.Rounded.Lyrics,
                title = "启用歌词源替换 Hook",
                subtitle = "拦截 /color-lyrics/v2/track 并注入中文/逐字歌词",
                checked = config.enabled,
                onCheckedChange = { v -> vm.updateConfig { it.copy(enabled = v) } }
            )
            InsetDivider()
            SettingToggleRow(
                icon = Icons.Rounded.Subtitles,
                title = "发送到词幕（状态栏歌词）",
                subtitle = "同步逐字/双语歌词与实时进度到 Lyricon",
                checked = config.sendToLyricon,
                onCheckedChange = { v -> vm.updateConfig { it.copy(sendToLyricon = v) } }
            )
            InsetDivider()
            SettingToggleRow(
                icon = Icons.Rounded.Translate,
                title = "中英双语翻译合并",
                subtitle = "QQ / 网易云 / 酷狗命中时自动附带中文翻译",
                checked = config.enableBilingual,
                onCheckedChange = { v -> vm.updateConfig { it.copy(enableBilingual = v) } }
            )
            InsetDivider()
            SettingToggleRow(
                icon = Icons.Rounded.Palette,
                title = "保留 Spotify 原生配色",
                subtitle = "无损复用原响应专辑取色，避免歌词背景发黑",
                checked = config.preserveOriginalColors,
                onCheckedChange = { v -> vm.updateConfig { it.copy(preserveOriginalColors = v) } }
            )
            InsetDivider()
            SettingToggleRow(
                icon = Icons.Rounded.Terminal,
                title = "输出详细 LSPosed 日志",
                subtitle = "便于在「实时」页与 logcat 中排查匹配状态",
                checked = config.verboseLog,
                onCheckedChange = { v -> vm.updateConfig { it.copy(verboseLog = v) } }
            )
        }

        // 时间轴偏移校准（滑动进度条）
        SectionHeader(icon = Icons.Rounded.Schedule, title = "时间轴偏移校准", badge = "拖动调节")
        SectionCard {
            OffsetSliderControl(
                title = "全局歌词偏移",
                subtitle = "同时作用于 Spotify 应用内与词幕状态栏",
                offsetMs = config.globalOffsetMs,
                rangeMs = -2000..2000,
                onChange = { next ->
                    vm.updateConfig { it.copy(globalOffsetMs = next) }
                }
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )
            OffsetSliderControl(
                title = "词幕状态栏额外偏移",
                subtitle = "仅作用于词幕，默认 -0.30s 补偿动画与跨进程延迟",
                offsetMs = config.lyriconOffsetMs,
                rangeMs = -2000..2000,
                onChange = { next ->
                    vm.updateConfig { it.copy(lyriconOffsetMs = next) }
                }
            )
        }

        // 歌词源优先级（拖动排序）
        SectionHeader(icon = Icons.AutoMirrored.Rounded.Sort, title = "歌词源优先级", badge = "按住左侧拖动")
        SectionCard {
            DraggableSourcePriorityList(
                sources = config.sourceOrder,
                enabledSources = config.enabledSources,
                onDraggingChanged = { dragging -> isDraggingPriority = dragging },
                onMove = { fromIdx, toIdx ->
                    vm.updateConfig { cur ->
                        val list = cur.sourceOrder.toMutableList()
                        if (fromIdx in list.indices && toIdx in list.indices) {
                            val item = list.removeAt(fromIdx)
                            list.add(toIdx, item)
                        }
                        cur.copy(sourceOrder = list)
                    }
                },
                onToggle = { source, checked ->
                    vm.updateConfig { cur ->
                        val nextSet = cur.enabledSources.toMutableSet()
                        if (checked) nextSet.add(source) else nextSet.remove(source)
                        cur.copy(enabledSources = nextSet)
                    }
                }
            )
        }

        // 自定义远程歌词源
        SectionHeader(icon = Icons.Rounded.CloudQueue, title = "高级设置")
        SectionCard {
            SettingToggleRow(
                icon = Icons.Rounded.CloudQueue,
                title = "自定义远程歌词 Host",
                subtitle = "若自建了 color-lyrics/v2 反代服务可开启",
                checked = config.useCustomHost,
                onCheckedChange = { v -> vm.updateConfig { it.copy(useCustomHost = v) } }
            )
            AnimatedVisibility(visible = config.useCustomHost) {
                OutlinedTextField(
                    value = config.customHost,
                    onValueChange = { host -> vm.updateConfig { it.copy(customHost = host) } },
                    label = { Text("自定义域名（如 lyrics.example.com）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                )
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LiveDebugScreen(vm: HookViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val snap by vm.debugSnapshot.collectAsState()
    var subTab by remember { mutableIntStateOf(0) }
    var showManualDialog by remember { mutableStateOf(false) }
    var overrideRefreshTick by remember { mutableIntStateOf(0) }
    val hasOverride = remember(snap.trackId, snap.trackTitle, snap.trackArtist, overrideRefreshTick) {
        vm.hasCurrentTrackOverride()
    }
    var trackOffsetMs by remember(snap.trackId, snap.trackTitle, snap.trackArtist, overrideRefreshTick) {
        mutableIntStateOf(vm.getCurrentTrackOffsetMs())
    }

    LaunchedEffect(Unit) {
        vm.refreshDebugSnapshot()
    }

    val updatedText = remember(snap.updatedAtMs) {
        if (snap.updatedAtMs <= 0L) "等待 Spotify 同步"
        else SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snap.updatedAtMs))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 顶部标题与同步时间
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "实时调试",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "当前播放追踪 · 手动搜词 · 单曲偏移",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(
                text = updatedText,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 当前曲目信息 Hero 卡片
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = snap.trackTitle.ifBlank { "尚未捕获到曲目" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(snap.trackArtist.ifBlank { "请在 Spotify 播放任意歌曲" })
                                if (snap.durationMs > 0L) {
                                    append(" · ${snap.formatDuration()}")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hasOverride) {
                        StatusPill(
                            text = "已手动绑定",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }

                // 状态徽章行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        text = snap.provider.ifBlank { "未命中" },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    StatusPill(
                        text = snap.syncMode.ifBlank { "待同步" },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    StatusPill(
                        text = "${snap.lyrics.size} 行",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                }

                // 链路与卡片状态摘要
                if (snap.attemptChain.isNotBlank() || snap.cardStatus.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "链路: ${snap.attemptChain.ifBlank { "-" }}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "卡片: ${snap.cardStatus.ifBlank { "-" }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 手动搜词与解绑操作
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showManualDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("手动搜词修正", fontWeight = FontWeight.Medium)
                    }
                    if (hasOverride) {
                        FilledTonalButton(
                            onClick = {
                                vm.clearCurrentTrackOverride {
                                    overrideRefreshTick++
                                    Toast.makeText(context, "已清除手动绑定，切歌恢复自动匹配", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("解绑")
                        }
                    }
                }
            }
        }

        // 当前曲目单独偏移滑动条
        if (snap.trackTitle.isNotBlank() || snap.trackId.isNotBlank()) {
            SectionCard(padding = 14.dp) {
                OffsetSliderControl(
                    title = "当前曲目单独偏移",
                    subtitle = "仅对这首歌生效，拖动后词幕实时刷新",
                    offsetMs = trackOffsetMs,
                    rangeMs = -3000..3000,
                    onChange = { next ->
                        trackOffsetMs = vm.adjustCurrentTrackOffsetMs(next - trackOffsetMs, reset = next == 0)
                    }
                )
            }
        }

        if (showManualDialog) {
            ManualMatchPickerDialog(
                vm = vm,
                initialQuery = listOf(snap.trackTitle, snap.trackArtist).filter { it.isNotBlank() }.joinToString(" "),
                onDismiss = { showManualDialog = false },
                onBound = { msg ->
                    overrideRefreshTick++
                    showManualDialog = false
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            )
        }

        // 子标签与快捷工具栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = subTab == 0,
                    onClick = { subTab = 0 },
                    label = { Text("歌词 (${snap.lyrics.size})") },
                    shape = RoundedCornerShape(12.dp)
                )
                FilterChip(
                    selected = subTab == 1,
                    onClick = { subTab = 1 },
                    label = { Text("日志 (${snap.logs.size})") },
                    shape = RoundedCornerShape(12.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(
                    onClick = {
                        val text = if (subTab == 0) {
                            snap.toLrcText()
                        } else {
                            snap.toSummaryText() + "\n--- Logs ---\n" + snap.logs.joinToString("\n")
                        }
                        if (text.isNotBlank()) {
                            copyToClipboard(context, "SLH_Debug", text)
                            Toast.makeText(context, if (subTab == 0) "已复制 LRC 歌词" else "已复制调试日志", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", modifier = Modifier.size(18.dp))
                }
                FilledTonalIconButton(
                    onClick = { vm.refreshDebugSnapshot() },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", modifier = Modifier.size(18.dp))
                }
                FilledTonalIconButton(
                    onClick = { vm.clearDebugSnapshot() },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Rounded.ClearAll, contentDescription = "清空", modifier = Modifier.size(18.dp))
                }
            }
        }

        // 歌词 / 日志主内容卡片
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            if (subTab == 0) {
                if (snap.lyrics.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lyrics,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "暂无已抓取歌词",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "在 Spotify 播放歌曲后，时间轴与双语歌词会自动同步至此",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        itemsIndexed(snap.lyrics) { idx, line ->
                            val parts = line.words.split("\n", limit = 2)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                ) {
                                    Text(
                                        text = line.formatTimestamp(),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = parts[0],
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (parts.size > 1 && parts[1].isNotBlank()) {
                                        Text(
                                            text = parts[1],
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            if (idx < snap.lyrics.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                        }
                    }
                }
            } else {
                if (snap.logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂无调试日志",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(snap.logs.asReversed()) { _, logLine ->
                            Text(
                                text = logLine,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualMatchPickerDialog(
    vm: HookViewModel,
    initialQuery: String,
    onDismiss: () -> Unit,
    onBound: (String) -> Unit
) {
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

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "手动搜索并绑定歌词",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("歌名 / 歌手") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { vm.searchManualCandidates(query, selectedSource) },
                        enabled = !isSearching && query.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        Text(if (isSearching) "..." else "搜索")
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
                        label = { Text("全部") }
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
                                .height(220.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                                Text("正在检索多源候选...", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    candidates.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "未搜到候选结果，可精简歌名或切换平台重试",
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
                                .height(320.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(candidates) { _, cand ->
                                val key = "${cand.source.name}:${cand.id}"
                                val preview = previewMap[key]
                                val isPrevLoading = previewingKey == key

                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            StatusPill(
                                                text = cand.source.shortLabel,
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            Text(
                                                text = cand.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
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
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHighest
                                            ) {
                                                Text(
                                                    text = preview,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(8.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace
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
                                                contentPadding = PaddingValues(vertical = 6.dp)
                                            ) {
                                                Text(if (isPrevLoading) "加载中..." else "预览歌词")
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    vm.applyCandidateOverride(cand) { ok, msg ->
                                                        if (ok) onBound(msg)
                                                    }
                                                },
                                                enabled = !isApplying,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.weight(1f),
                                                contentPadding = PaddingValues(vertical = 6.dp)
                                            ) {
                                                Text(if (isApplying) "绑定中..." else "使用此词")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}

@Composable
private fun LyricsTestScreen(vm: HookViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val result by vm.testResult.collectAsState()
    val isTesting by vm.isTesting.collectAsState()
    var trackInput by remember { mutableStateOf("4cOdK2wGLETKBW3PvgPWqT") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Text(
                text = "歌词源测试",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "按当前配置优先级测试抓取与 Spotify JSON 构造",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = trackInput,
                    onValueChange = { trackInput = it },
                    label = { Text("Spotify Track ID 或歌曲分享链接") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { vm.testLyricsFetch(trackInput) },
                        enabled = !isTesting && trackInput.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 12.dp)
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("正在抓取...")
                        } else {
                            Icon(Icons.Rounded.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("开始连通性测试", fontWeight = FontWeight.Medium)
                        }
                    }
                    if (!result.isNullOrBlank()) {
                        FilledTonalIconButton(
                            onClick = {
                                copyToClipboard(context, "SLH_Test", result!!)
                                Toast.makeText(context, "已复制测试结果", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制结果")
                        }
                    }
                }
            }
        }

        if (!result.isNullOrBlank()) {
            SectionHeader(icon = Icons.Rounded.Terminal, title = "抓取结果")
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            ) {
                Text(
                    text = result!!,
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * 精美可拖动时间轴偏移进度条控件（50ms 步进 + 触感反馈 + 精准微调按钮）
 */
@Composable
private fun OffsetSliderControl(
    title: String,
    subtitle: String,
    offsetMs: Int,
    rangeMs: IntRange,
    onChange: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var sliderValue by remember(offsetMs) { mutableFloatStateOf(offsetMs.toFloat()) }
    var lastSnapped by remember(offsetMs) { mutableIntStateOf(offsetMs) }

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
            "0.00s（默认）",
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(text = badgeText, containerColor = badgeBg, contentColor = badgeFg)
        }

        Slider(
            value = sliderValue.coerceIn(rangeMs.first.toFloat(), rangeMs.last.toFloat()),
            onValueChange = { raw ->
                val snapped = (raw / 50f).roundToInt() * 50
                sliderValue = snapped.toFloat()
                if (snapped != lastSnapped) {
                    lastSnapped = snapped
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "提前 ${-rangeMs.first / 1000}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = { onChange((offsetMs - 100).coerceIn(rangeMs.first, rangeMs.last)) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("0.1s", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onChange(0) },
                    enabled = offsetMs != 0,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("归零", style = MaterialTheme.typography.labelSmall)
                }
                FilledTonalButton(
                    onClick = { onChange((offsetMs + 100).coerceIn(rangeMs.first, rangeMs.last)) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("0.1s", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                text = "延后 ${rangeMs.last / 1000}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun SectionHeader(
    icon: ImageVector,
    title: String,
    badge: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.weight(1f))
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionCard(
    padding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(padding)) {
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(
                    if (checked) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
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
private fun InsetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 50.dp, top = 4.dp, bottom = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    )
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = CircleShape,
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 固定槽位 + 弹簧动画拖动排序列表（按住左侧图标上下拖动调整歌词源优先级）
 */
@Composable
private fun DraggableSourcePriorityList(
    sources: List<LyricsSource>,
    enabledSources: Set<LyricsSource>,
    onDraggingChanged: (Boolean) -> Unit,
    onMove: (Int, Int) -> Unit,
    onToggle: (LyricsSource, Boolean) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val itemHeightDp = 68.dp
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
                    targetValue = if (isDragging) 1.03f else 1f,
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
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    },
                    label = "bg_${source.name}"
                )
                val borderColor by animateColorAsState(
                    targetValue = if (isDragging) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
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
                    shape = RoundedCornerShape(16.dp),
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
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(48.dp)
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
                                imageVector = Icons.Rounded.DragHandle,
                                contentDescription = "拖动排序",
                                tint = if (isDragging) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isEnabled) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${slotIndex + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = source.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isEnabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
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

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
