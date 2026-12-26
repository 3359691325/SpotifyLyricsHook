package io.github.spotifylyricshook.xposed

import android.app.AndroidAppHelper
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import de.robv.android.xposed.XposedBridge
import io.github.proify.lyricon.lyric.model.LyricWord
import io.github.proify.lyricon.lyric.model.RichLyricLine
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.ConnectionListener
import io.github.proify.lyricon.provider.LyriconProvider
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.HookPrefs
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.TrackInfo
import java.util.concurrent.atomic.AtomicReference

/**
 * 词幕 (Lyricon) 状态栏歌词桥接器：
 * 运行在 Spotify 主进程内，通过官方 Lyricon Provider SDK 将替换后的中文/双语歌词
 * 以及 MediaSession 的 PlaybackState 实时同步给系统界面的 Lyricon 中心服务。
 */
object LyriconBridge {

    private const val TAG = "[SpotifyLyricsHook][Lyricon]"
    private const val SPOTIFY_PKG = "com.spotify.music"

    private val lock = Any()
    @Volatile private var provider: LyriconProvider? = null
    @Volatile private var isRegistered: Boolean = false
    @Volatile private var lastPushedSignature: String = ""
    private val lastPlaybackStateRef = AtomicReference<PlaybackState?>(null)
    private val resyncScheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "slh-lyricon-sync").apply { isDaemon = true }
    }
    private val pendingResyncTask = AtomicReference<ScheduledFuture<*>?>(null)

    private fun ensureProvider(config: HookConfig): LyriconProvider? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null

        if (!config.enabled || !config.sendToLyricon) {
            synchronized(lock) {
                if (isRegistered) {
                    runCatching {
                        provider?.player?.setSong(null)
                        provider?.unregister()
                    }
                    isRegistered = false
                    lastPushedSignature = ""
                    XposedBridge.log("$TAG 已关闭词幕推送并注销连接")
                }
            }
            return null
        }

        synchronized(lock) {
            var current = provider
            if (current == null) {
                val appCtx = runCatching { AndroidAppHelper.currentApplication() }.getOrNull() ?: return null
                current = runCatching {
                    LyriconFactory.createProvider(
                        context = appCtx,
                        providerPackageName = HookPrefs.MODULE_PACKAGE,
                        playerPackageName = SPOTIFY_PKG,
                        processName = SPOTIFY_PKG
                    ).apply {
                        autoSync = true
                        service.addConnectionListener(object : ConnectionListener {
                            override fun onConnected(provider: LyriconProvider) {
                                XposedBridge.log("$TAG 已连接词幕中心服务")
                                DebugSnapshotReporter.log("词幕状态栏已连接")
                            }

                            override fun onReconnected(provider: LyriconProvider) {
                                XposedBridge.log("$TAG 已重连词幕中心服务")
                                DebugSnapshotReporter.log("词幕状态栏已重连")
                            }

                            override fun onDisconnected(provider: LyriconProvider) {
                                XposedBridge.log("$TAG 词幕中心服务已断开")
                            }

                            override fun onConnectTimeout(provider: LyriconProvider) {
                                XposedBridge.log("$TAG 连接词幕中心服务超时（请确认词幕模块已在 LSPosed 启用并勾选系统界面）")
                                DebugSnapshotReporter.log("词幕连接超时，请检查词幕模块")
                            }
                        })
                    }
                }.onFailure {
                    XposedBridge.log("$TAG 创建 LyriconProvider 失败: ${it.message}")
                }.getOrNull() ?: return null
                provider = current
            }

            if (!isRegistered) {
                runCatching {
                    current.register()
                    isRegistered = true
                    XposedBridge.log("$TAG 已向词幕中心服务发起注册 (provider=${HookPrefs.MODULE_PACKAGE}, player=$SPOTIFY_PKG)")
                }.onFailure {
                    XposedBridge.log("$TAG 注册 LyriconProvider 失败: ${it.message}")
                }
            }
            return current
        }
    }

    fun onTrackChanged(track: TrackInfo, config: HookConfig) {
        val p = ensureProvider(config) ?: return
        lastPushedSignature = ""
        // 仅清理上一首歌残留的高进度 PlaybackState（>5s），保留 Spotify 先于 setMetadata 发出的新歌起始状态
        lastPlaybackStateRef.get()?.let { prev ->
            if (prev.position > 5_000L) {
                lastPlaybackStateRef.set(null)
            }
        }
        val songId = buildStableSongId(track)
        runCatching {
            p.player.setSong(
                Song(
                    id = songId,
                    name = track.title.ifBlank { null },
                    artist = track.artist.ifBlank { null },
                    duration = track.durationMs.coerceAtLeast(0L),
                    lyrics = emptyList()
                )
            )
        }.onFailure {
            XposedBridge.log("$TAG 同步切歌占位失败: ${it.message}")
        }
    }

    fun onPlaybackStateChanged(state: PlaybackState?, config: HookConfig) {
        lastPlaybackStateRef.set(state)
        val p = ensureProvider(config) ?: return
        runCatching {
            p.player.setPlaybackState(state)
        }.onFailure {
            XposedBridge.log("$TAG 同步 PlaybackState 失败: ${it.message}")
        }
    }

    fun pushLyrics(
        track: TrackInfo,
        result: LyricsResult,
        config: HookConfig,
        force: Boolean = false,
        appliedTrackAndGlobalOffsetMs: Long = 0L
    ) {
        val p = ensureProvider(config) ?: return
        if (result.lines.isEmpty()) return

        val adjusted = result.withOffset(config.lyriconOffsetMs.toLong())
        val songId = buildStableSongId(track)
        val mode = config.effectiveBilingualMode
        val sig = computePushSignature(track, adjusted, config)
        if (!force && sig == lastPushedSignature) return
        lastPushedSignature = sig

        val built = buildRichLyricLines(adjusted, track.durationMs, config)
        val richLines = built.lines
        if (richLines.isEmpty()) return
        val hasWords = richLines.any { !it.words.isNullOrEmpty() }

        val computedDuration = maxOf(
            track.durationMs,
            richLines.lastOrNull()?.end ?: 0L
        )

        val song = Song(
            id = songId,
            name = track.title.ifBlank { null },
            artist = track.artist.ifBlank { null },
            duration = computedDuration,
            lyrics = richLines
        )

        runCatching {
            p.player.setSong(song)
            p.player.setDisplayTranslation(mode.needsTranslation && built.hasTranslation)
            p.player.setDisplayRoma(mode.needsTranslation && built.hasRoma)
            val curState = lastPlaybackStateRef.get()
            if (curState != null) {
                p.player.setPlaybackState(curState)
                // 词幕服务端 setSong 走异步解码队列且 LyricPlayerView.song=value 会 reset()；
                // 延迟 80ms 补发一次 seekTo(当前实时进度) 强制视图层立刻重排当前行与逐字进度，无需手动刷新/暂停
                val nextTask = resyncScheduler.schedule({
                    runCatching {
                        val latest = lastPlaybackStateRef.get() ?: curState
                        val nowPos = estimateCurrentPositionMs(latest)
                        p.player.setPlaybackState(latest)
                        p.player.seekTo(nowPos)
                    }
                }, 100L, TimeUnit.MILLISECONDS)
                pendingResyncTask.getAndSet(nextTask)?.cancel(false)
            }
            val modeLabel = if (hasWords) "逐字" else "逐行"
            val totalOff = appliedTrackAndGlobalOffsetMs + config.lyriconOffsetMs
            if (config.verboseLog) {
                XposedBridge.log("$TAG 已推送词幕($modeLabel): ${track.title} -> ${result.provider} (${richLines.size} 行, 翻译=${built.hasTranslation}, 音译=${built.hasRoma}, 总偏移=${totalOff}ms[单曲+全局=${appliedTrackAndGlobalOffsetMs}ms, 词幕=${config.lyriconOffsetMs}ms])")
            }
            DebugSnapshotReporter.log("已推送词幕($modeLabel): ${track.title} (${richLines.size}行, 总偏移=${totalOff}ms)")
        }.onFailure {
            XposedBridge.log("$TAG 推送歌词到词幕失败: ${it.message}")
        }
    }

    internal data class BuiltRichLyrics(
        val lines: List<RichLyricLine>,
        val hasTranslation: Boolean,
        val hasRoma: Boolean
    )

    /**
     * 判断候选曲目是否就是当前正在播放的曲目，防止 Spotify 后台预加载队列下一首歌时误覆盖词幕状态栏。
     */
    internal fun isSameTrack(current: TrackInfo?, candidate: TrackInfo): Boolean {
        if (current == null || current.title.isBlank()) return true
        if (current.trackId.isNotBlank() && candidate.trackId.isNotBlank()) {
            return current.trackId == candidate.trackId
        }
        val titleMatch = current.title.trim().equals(candidate.title.trim(), ignoreCase = true)
        if (!titleMatch) return false
        if (current.artist.isBlank() || candidate.artist.isBlank()) return true
        return current.artist.trim().equals(candidate.artist.trim(), ignoreCase = true)
    }

    internal fun computePushSignature(track: TrackInfo, adjusted: LyricsResult, config: HookConfig): String {
        val songId = buildStableSongId(track)
        val firstLine = adjusted.lines.firstOrNull()
        // 使用全行时间戳指纹，避免首行 00:00.00 在负偏移钳制为 0 后发生签名碰撞导致推送被丢弃
        val timeFingerprint = adjusted.lines.fold(17L) { acc, line ->
            acc * 31L + line.startTimeMs
        }
        val mode = config.effectiveBilingualMode
        val secMode = config.secondaryMode
        return "$songId|${adjusted.provider}|${adjusted.lines.size}|$timeFingerprint|${firstLine?.words.hashCode()}|bm=${mode.name}|sm=${secMode.name}|s=${config.convertToSimplified}|lo=${config.lyriconOffsetMs}"
    }

    private fun estimateCurrentPositionMs(state: PlaybackState): Long {
        val base = state.position.coerceAtLeast(0L)
        if (state.state != PlaybackState.STATE_PLAYING || state.lastPositionUpdateTime <= 0L) {
            return base
        }
        val delta = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
        val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1f
        return (base + (delta * speed).toLong()).coerceAtLeast(0L)
    }

    private fun buildStableSongId(track: TrackInfo): String {
        // 统一使用纯歌名作为稳定 ID（避免 MediaSession 与 ContextTrack 繁简/副歌手差异导致重复推送）
        val normTitle = track.title.trim().lowercase()
        return if (normTitle.isNotBlank()) {
            "spotify:$normTitle"
        } else {
            "spotify:${track.trackId.ifBlank { "unknown" }}"
        }
    }

    internal fun buildRichLyricLines(
        result: LyricsResult,
        trackDurationMs: Long,
        config: HookConfig = HookConfig()
    ): BuiltRichLyrics {
        val sorted = result.lines
            .filter { it.words.isNotBlank() }
            .sortedBy { it.startTimeMs }
        if (sorted.isEmpty()) return BuiltRichLyrics(emptyList(), hasTranslation = false, hasRoma = false)

        val mode = config.effectiveBilingualMode
        val secMode = config.secondaryMode
        var hasTranslation = false
        var hasRoma = false
        val out = ArrayList<RichLyricLine>(sorted.size)

        for (i in sorted.indices) {
            val cur = sorted[i]
            val begin = cur.startTimeMs.coerceAtLeast(0L)
            val nextBegin = if (i + 1 < sorted.size) {
                sorted[i + 1].startTimeMs
            } else {
                maxOf(trackDurationMs, begin + 5000L)
            }
            val baseEnd = when {
                cur.endTimeMs > begin -> cur.endTimeMs
                nextBegin > begin -> nextBegin
                else -> begin + 3000L
            }

            val raw = cur.words.trim()
            val parts = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            val mainText = parts.firstOrNull().orEmpty()
            if (mainText.isBlank()) continue

            val fallbackExtra = parts.drop(1).joinToString(" / ").ifBlank { null }
            val explicitTrans = cur.translation.trim().takeIf { it.isNotBlank() && it != mainText }
            val explicitRoma = cur.romanization.trim().takeIf { it.isNotBlank() && it != mainText }

            val (transText, romaText) = when (mode) {
                io.github.spotifylyricshook.config.BilingualMode.ORIGINAL_ONLY,
                io.github.spotifylyricshook.config.BilingualMode.TRANSLATION_ONLY -> null to null

                io.github.spotifylyricshook.config.BilingualMode.TRANSLATION_FIRST -> {
                    // 副行优先模式下主行已是译文/音译，将剩余行（原词）放到 translation 副行位展示
                    val second = fallbackExtra?.takeIf { it != mainText }
                    second to null
                }

                io.github.spotifylyricshook.config.BilingualMode.ORIGINAL_FIRST -> when (secMode) {
                    io.github.spotifylyricshook.config.SecondaryContentMode.SMART -> when {
                        explicitTrans != null -> explicitTrans to null
                        explicitRoma != null -> null to explicitRoma
                        fallbackExtra != null && fallbackExtra != mainText -> fallbackExtra to null
                        else -> null to null
                    }
                    io.github.spotifylyricshook.config.SecondaryContentMode.TRANSLATION_ONLY -> {
                        val t = explicitTrans ?: fallbackExtra?.takeIf { it != mainText }
                        t to null
                    }
                    io.github.spotifylyricshook.config.SecondaryContentMode.ROMANIZATION_ONLY -> {
                        null to explicitRoma
                    }
                    io.github.spotifylyricshook.config.SecondaryContentMode.BOTH -> {
                        explicitTrans to explicitRoma?.takeIf { it != explicitTrans }
                    }
                }
            }

            if (transText != null) hasTranslation = true
            if (romaText != null) hasRoma = true

            val wordList = if (cur.syllables.isNotEmpty()) {
                val built = ArrayList<LyricWord>(cur.syllables.size)
                for (syl in cur.syllables) {
                    if (syl.text.isEmpty()) continue
                    val wBegin = syl.startTimeMs.coerceAtLeast(begin)
                    val wDur = syl.durationMs.coerceAtLeast(1L)
                    val wEnd = (wBegin + wDur).coerceAtLeast(wBegin + 1L)
                    built.add(LyricWord(begin = wBegin, end = wEnd, duration = wEnd - wBegin, text = syl.text))
                }
                built.ifEmpty { null }
            } else {
                null
            }

            val finalEnd = maxOf(baseEnd, wordList?.maxOfOrNull { it.end } ?: baseEnd, begin + 1L)
            out.add(
                RichLyricLine(
                    begin = begin,
                    end = finalEnd,
                    duration = (finalEnd - begin).coerceAtLeast(1L),
                    text = mainText,
                    words = wordList,
                    translation = transText,
                    roma = romaText
                )
            )
        }
        return BuiltRichLyrics(out, hasTranslation, hasRoma)
    }
}
