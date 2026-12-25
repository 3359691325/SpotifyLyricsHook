package io.github.spotifylyricshook.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.spotifylyricshook.BuildConfig
import io.github.spotifylyricshook.config.BilingualMode
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.lyrics.LyricsEngine
import io.github.spotifylyricshook.ui.HookViewModel
import io.github.spotifylyricshook.ui.components.AppCard
import io.github.spotifylyricshook.ui.components.BentoToggleTile
import io.github.spotifylyricshook.ui.components.PillBadge
import io.github.spotifylyricshook.ui.components.SectionTitleRow
import io.github.spotifylyricshook.ui.components.SegmentedPillBar
import io.github.spotifylyricshook.ui.components.formatOffsetShort
import io.github.spotifylyricshook.ui.components.launchSpotifyApp

@Composable
fun HomeScreen(
    vm: HookViewModel,
    onOpenLiveTab: () -> Unit,
    onOpenManualSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val snap by vm.debugSnapshot.collectAsState()
    val activated = vm.isModuleActivated

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 顶部品牌栏 + 一键打开 Spotify
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Spotify Lyrics",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    PillBadge(
                        text = "v${BuildConfig.VERSION_NAME}",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "简体中文歌词补全 · 逐字词幕同步",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = { launchSpotifyApp(context) },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Spotify", style = MaterialTheme.typography.labelLarge)
            }
        }

        // 模块状态与主控 Hero 卡片
        val isRunning = activated && config.enabled
        val heroGradient = when {
            !activated -> Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                )
            )
            isRunning -> Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.secondaryContainer
                )
            )
            else -> Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.surfaceContainerHigh,
                    MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
        val heroBorderColor = when {
            !activated -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
            isRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        }
        val heroTitleColor = when {
            !activated -> MaterialTheme.colorScheme.onErrorContainer
            isRunning -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
        val heroSubColor = heroTitleColor.copy(alpha = 0.78f)

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, heroBorderColor)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(heroGradient)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(
                                when {
                                    !activated -> MaterialTheme.colorScheme.error
                                    isRunning -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                !activated -> Icons.Rounded.ErrorOutline
                                isRunning -> Icons.Rounded.CheckCircle
                                else -> Icons.Rounded.PauseCircle
                            },
                            contentDescription = null,
                            tint = when {
                                !activated -> MaterialTheme.colorScheme.onError
                                isRunning -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(25.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !activated -> "模块尚未激活"
                                isRunning -> "歌词补全运行中"
                                else -> "歌词替换已暂停"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = heroTitleColor
                        )
                        Text(
                            text = when {
                                !activated -> "请在 LSPosed 启用并勾选 Spotify 后重启"
                                isRunning -> "已注入 Spotify，配置修改后切歌即时生效"
                                else -> "点击右侧开关重新启用中文歌词补全"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = heroSubColor
                        )
                    }
                    Switch(
                        checked = config.enabled,
                        onCheckedChange = { v -> vm.updateConfig { it.copy(enabled = v) } }
                    )
                }

                // 实时配置摘要胶囊行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val activeCount = config.activeSources().size
                    val totalCount = LyricsSource.entries.size
                    val chipBg = if (isRunning) {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.28f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)
                    }
                    PillBadge(
                        text = "歌词源 $activeCount/$totalCount",
                        containerColor = chipBg,
                        contentColor = heroTitleColor
                    )
                    PillBadge(
                        text = config.effectiveBilingualMode.shortLabel,
                        containerColor = chipBg,
                        contentColor = heroTitleColor
                    )
                    if (config.convertToSimplified) {
                        PillBadge(
                            text = "繁→简",
                            containerColor = chipBg,
                            contentColor = heroTitleColor
                        )
                    }
                    if (config.globalOffsetMs != 0) {
                        PillBadge(
                            text = formatOffsetShort(config.globalOffsetMs),
                            containerColor = chipBg,
                            contentColor = heroTitleColor
                        )
                    }
                }
            }
        }

        // 当前播放实时联动卡片
        NowPlayingSummaryCard(
            title = snap.trackTitle,
            artist = snap.trackArtist,
            duration = snap.formatDuration(),
            provider = snap.provider,
            syncMode = snap.syncMode,
            lineCount = snap.lyrics.size,
            onOpenLive = onOpenLiveTab,
            onManualSearch = onOpenManualSearch,
            onLaunchSpotify = { launchSpotifyApp(context) }
        )

        // 2x2 Bento 快捷控制矩阵
        SectionTitleRow(
            title = "快捷开关",
            subtitle = "轻触即可实时同步至 Spotify"
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BentoToggleTile(
                    icon = Icons.Rounded.Translate,
                    title = "简体中文输出",
                    statusText = if (config.convertToSimplified) "自动繁转简" else "保留原字",
                    active = config.convertToSimplified,
                    onClick = {
                        vm.updateConfig { it.copy(convertToSimplified = !it.convertToSimplified) }
                    },
                    modifier = Modifier.weight(1f)
                )
                BentoToggleTile(
                    icon = Icons.Rounded.Subtitles,
                    title = "词幕状态栏",
                    statusText = if (config.sendToLyricon) "逐字联动中" else "已关闭",
                    active = config.sendToLyricon,
                    onClick = {
                        vm.updateConfig { it.copy(sendToLyricon = !it.sendToLyricon) }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BentoToggleTile(
                    icon = Icons.Rounded.Palette,
                    title = "原生专辑配色",
                    statusText = if (config.preserveOriginalColors) "保留取色" else "纯暗底色",
                    active = config.preserveOriginalColors,
                    onClick = {
                        vm.updateConfig { it.copy(preserveOriginalColors = !it.preserveOriginalColors) }
                    },
                    modifier = Modifier.weight(1f)
                )
                BentoToggleTile(
                    icon = Icons.Rounded.Terminal,
                    title = "详细诊断日志",
                    statusText = if (config.verboseLog) "完整记录" else "精简输出",
                    active = config.verboseLog,
                    onClick = {
                        vm.updateConfig { it.copy(verboseLog = !it.verboseLog) }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 双语 / 粤拼 / 罗马音排版 + 实时视觉预览
        SectionTitleRow(
            title = "双语与粤拼 / 罗马音",
            subtitle = config.secondaryMode.description
        )
        BilingualPreviewCard(
            config = config,
            onSelectBilingualMode = { vm.setBilingualMode(it) },
            onSelectSecondaryMode = { vm.setSecondaryMode(it) }
        )

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun NowPlayingSummaryCard(
    title: String,
    artist: String,
    duration: String,
    provider: String,
    syncMode: String,
    lineCount: Int,
    onOpenLive: () -> Unit,
    onManualSearch: () -> Unit,
    onLaunchSpotify: () -> Unit
) {
    val hasTrack = title.isNotBlank()
    AppCard(padding = 14.dp) {
        if (!hasTrack) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onLaunchSpotify)
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "等待 Spotify 播放曲目",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "播放任意歌曲后，这里会显示实时匹配与歌词",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenLive),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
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
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(artist.ifBlank { "Spotify 正在播放" })
                                if (duration != "-") append(" · $duration")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    PillBadge(
                        text = provider.ifBlank { "匹配中" },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        leadingDotColor = MaterialTheme.colorScheme.primary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${syncMode.ifBlank { "待同步" }} · ${lineCount} 行",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onManualSearch),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "换词",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onOpenLive),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "查看歌词",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BilingualPreviewCard(
    config: io.github.spotifylyricshook.config.HookConfig,
    onSelectBilingualMode: (BilingualMode) -> Unit,
    onSelectSecondaryMode: (io.github.spotifylyricshook.config.SecondaryContentMode) -> Unit
) {
    var previewKind by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val sampleLine = when (previewKind) {
        0 -> io.github.spotifylyricshook.lyrics.LyricLine(
            startTimeMs = 1000L,
            words = "原諒我這一生不羈放縱愛自由",
            translation = "",
            romanization = "jyun4 loeng6 ngo5 ze2 jat1 sang1 bat1 gei1 fong3 zung3 oi3 zi6 jau4"
        )
        else -> io.github.spotifylyricshook.lyrics.LyricLine(
            startTimeMs = 1000L,
            words = "騒がしい日々に笑えない君に",
            translation = "給在喧鬧日常中無法展顏的你",
            romanization = "sawagashii hibi ni waraenai kimi ni"
        )
    }
    val rendered = LyricsEngine.applyDisplayPreferences(
        io.github.spotifylyricshook.lyrics.LyricsResult("Preview", true, listOf(sampleLine)),
        config
    ).lines.first().words.split("\n").filter { it.isNotBlank() }

    AppCard(padding = 14.dp) {
        // 仿 Spotify 歌词沉浸预览盒（支持切换粤语 / 日语示例）
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color.Transparent
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF133A26),
                                Color(0xFF0E251A)
                            )
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "SPOTIFY 歌词效果预览",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8BE2A8).copy(alpha = 0.8f),
                            letterSpacing = 0.8.sp
                        )
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { previewKind = if (previewKind == 0) 1 else 0 },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = if (previewKind == 0) "示例：粤语 · 切日语" else "示例：日语 · 切粤语",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f)
                            )
                        }
                    }

                    AnimatedContent(
                        targetState = rendered,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "bilingualPreview"
                    ) { lines ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            lines.forEachIndexed { idx, text ->
                                Text(
                                    text = text,
                                    style = if (idx == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                                    fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal,
                                    color = if (idx == 0) Color.White else Color.White.copy(alpha = if (idx == 1) 0.8f else 0.68f)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "副行内容（粤拼 / 罗马音 / 翻译）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        val secModes = io.github.spotifylyricshook.config.SecondaryContentMode.entries
        SegmentedPillBar(
            options = secModes.map { it.shortLabel },
            selectedIndex = secModes.indexOf(config.secondaryMode).coerceAtLeast(0),
            onSelect = { idx -> onSelectSecondaryMode(secModes[idx]) }
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = "上下排版顺序",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        val modes = BilingualMode.entries
        SegmentedPillBar(
            options = modes.map { it.shortLabel },
            selectedIndex = modes.indexOf(config.effectiveBilingualMode).coerceAtLeast(0),
            onSelect = { idx -> onSelectBilingualMode(modes[idx]) }
        )
    }
}
