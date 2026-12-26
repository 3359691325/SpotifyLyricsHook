package io.github.spotifylyricshook.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.ThemeMode
import io.github.spotifylyricshook.debug.DebugLyricLine
import io.github.spotifylyricshook.lyrics.TestFetchReport
import io.github.spotifylyricshook.ui.HookViewModel
import io.github.spotifylyricshook.ui.components.AppCard
import io.github.spotifylyricshook.ui.components.DraggableSourcePriorityList
import io.github.spotifylyricshook.ui.components.PillBadge
import io.github.spotifylyricshook.ui.components.SectionTitleRow
import io.github.spotifylyricshook.ui.components.SegmentedPillBar
import io.github.spotifylyricshook.ui.components.SettingToggleItem
import io.github.spotifylyricshook.ui.components.TimingOffsetControl
import io.github.spotifylyricshook.ui.components.copyToClipboard

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EngineScreen(
    vm: HookViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val report by vm.testReport.collectAsState()
    val isTesting by vm.isTesting.collectAsState()

    var isDraggingPriority by remember { mutableStateOf(false) }
    var testInput by remember { mutableStateOf("晴天 - 周杰伦") }
    var showResetConfirm by remember { mutableStateOf(false) }

    val defaultSources = LyricsSource.entries.toList()
    val isDefaultOrder = config.sourceOrder == defaultSources && config.enabledSources == defaultSources.toSet()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState(), enabled = !isDraggingPriority)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 顶部标题
        Column {
            Text(
                text = "引擎与校准",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "多源优先级排序 · 时间轴校准 · 连通性诊断",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 1. 歌词源优先级（平台品牌配色 + 拖动排序）
        SectionTitleRow(
            title = "歌词源优先级",
            subtitle = "按住左侧手柄拖动排序，自上而下依次匹配",
            trailing = {
                if (!isDefaultOrder) {
                    TextButton(
                        onClick = {
                            vm.updateConfig {
                                it.copy(
                                    sourceOrder = defaultSources,
                                    enabledSources = defaultSources.toSet()
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("恢复默认", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        )
        AppCard(padding = 12.dp) {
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

        // 2. 时间轴偏移校准
        SectionTitleRow(
            title = "时间轴校准",
            subtitle = "拖动滑块或轻点下方步进胶囊微调"
        )
        AppCard(padding = 16.dp) {
            TimingOffsetControl(
                title = "全局歌词偏移",
                subtitle = "同时作用于 Spotify 应用内歌词与词幕状态栏",
                offsetMs = config.globalOffsetMs,
                rangeMs = -2000..2000,
                onLiveChange = { live -> vm.previewConfigOffsets(globalOffsetMs = live) },
                onChange = { next -> vm.updateConfig { it.copy(globalOffsetMs = next) } }
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 14.dp),
                thickness = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )
            TimingOffsetControl(
                title = "词幕状态栏额外偏移",
                subtitle = if (config.sendToLyricon) {
                    "仅作用于词幕，默认提前 0.30s 补偿状态栏动画延迟"
                } else {
                    "当前未开启词幕状态栏联动，可在「概览」页启用"
                },
                offsetMs = config.lyriconOffsetMs,
                rangeMs = -2000..2000,
                enabled = config.sendToLyricon,
                onLiveChange = { live -> vm.previewConfigOffsets(lyriconOffsetMs = live) },
                onChange = { next -> vm.updateConfig { it.copy(lyriconOffsetMs = next) } }
            )
        }

        // 3. 歌词源连通性测试
        SectionTitleRow(
            title = "连通性测试",
            subtitle = "按当前优先级与繁简/双语配置实时验证抓取"
        )
        AppCard(padding = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = testInput,
                    onValueChange = { testInput = it },
                    label = { Text("歌名 - 歌手 / Spotify 链接 / Track ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (!isTesting && testInput.isNotBlank()) {
                                vm.testLyricsFetch(testInput)
                            }
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // 一键测试示例胶囊
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "海阔天空 - Beyond",
                        "晴天 - 周杰伦",
                        "Yellow - Coldplay",
                        "4cOdK2wGLETKBW3PvgPWqT"
                    ).forEach { preset ->
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    testInput = preset
                                    vm.testLyricsFetch(preset)
                                },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = if (preset.length > 20) "Track ID 示例" else preset,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { vm.testLyricsFetch(testInput) },
                        enabled = !isTesting && testInput.isNotBlank(),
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
                            Text("正在多源抓取...")
                        } else {
                            Icon(Icons.Rounded.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("测试抓取与输出效果")
                        }
                    }
                    if (report != null) {
                        FilledTonalIconButton(
                            onClick = {
                                copyToClipboard(context, "SLH_TestReport", report!!.toPlainSummary())
                                Toast.makeText(context, "已复制测试报告", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制报告", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                report?.let { r ->
                    TestReportCard(report = r)
                }
            }
        }

        // 4. 外观与高级设置
        SectionTitleRow(
            title = "外观与高级",
            subtitle = "主题配色、反代域名与默认配置恢复"
        )
        AppCard(padding = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "应用主题外观",
                    style = MaterialTheme.typography.titleSmall
                )
                val themes = ThemeMode.entries
                SegmentedPillBar(
                    options = themes.map { it.label },
                    selectedIndex = themes.indexOf(config.themeMode).coerceAtLeast(0),
                    onSelect = { idx ->
                        vm.updateConfig { it.copy(themeMode = themes[idx]) }
                    }
                )

                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )

                SettingToggleItem(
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
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedButton(
                    onClick = { showResetConfirm = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("恢复全部默认配置")
                }
            }
        }

        Spacer(Modifier.height(6.dp))
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            shape = RoundedCornerShape(24.dp),
            title = { Text("恢复默认配置？") },
            text = { Text("将重置歌词源顺序、时间轴偏移、双语排版及繁转简开关为推荐默认值（不会删除已保存的单曲绑定库）。") },
            confirmButton = {
                Button(
                    onClick = {
                        vm.resetDefaultConfig()
                        showResetConfirm = false
                        Toast.makeText(context, "已恢复推荐默认配置", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestReportCard(report: TestFetchReport) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            1.dp,
            if (report.success) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (report.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (report.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (report.success) {
                        "${report.provider} · ${report.syncMode} · ${report.lineCount}行 (${report.totalElapsedMs}ms)"
                    } else {
                        report.errorMessage ?: "抓取失败"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (report.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
            }

            if (report.attempts.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    report.attempts.forEach { att ->
                        PillBadge(
                            text = if (att.hit) {
                                "${att.source.shortLabel} ✓ ${att.elapsedMs}ms"
                            } else {
                                "${att.source.shortLabel} ✗ ${att.elapsedMs}ms"
                            },
                            containerColor = if (att.hit) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (att.hit) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (report.previewLines.isNotEmpty()) {
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    report.previewLines.take(8).forEach { line ->
                        val ts = DebugLyricLine(line.startTimeMs, line.words).formatTimestamp()
                        val parts = line.words.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = ts,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                parts.forEachIndexed { idx, txt ->
                                    Text(
                                        text = txt,
                                        style = if (idx == 0) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,
                                        fontWeight = if (idx == 0) FontWeight.Medium else FontWeight.Normal,
                                        color = if (idx == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    if (report.lineCount > 8) {
                        Text(
                            text = "... 其余 ${report.lineCount - 8} 行已省略",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
        }
    }
}
