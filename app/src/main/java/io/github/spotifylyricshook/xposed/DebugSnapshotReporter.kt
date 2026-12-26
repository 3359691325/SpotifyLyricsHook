package io.github.spotifylyricshook.xposed

import android.app.AndroidAppHelper
import android.content.ComponentName
import android.content.Intent
import de.robv.android.xposed.XposedBridge
import io.github.spotifylyricshook.config.HookPrefs
import io.github.spotifylyricshook.debug.DebugLyricLine
import io.github.spotifylyricshook.debug.DebugSnapshot
import io.github.spotifylyricshook.lyrics.LyricLine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运行在 Spotify 进程内的无侵入式调试上报器：
 * 不在 Spotify 界面上叠加任何悬浮窗，而是将当前曲目、歌词源命中链路、
 * 完整歌词（含毫秒时间戳与双语文本）、底部卡片状态和日志通过显式广播推送给
 * 模块 App 的「实时调试」页面展示。
 */
object DebugSnapshotReporter {

    private const val MAX_LOGS = 80
    private const val RECEIVER_CLASS = "io.github.spotifylyricshook.debug.DebugSnapshotReceiver"

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val logs = CopyOnWriteArrayList<String>()
    private val loggedSendErrorOnce = AtomicBoolean(false)

    @Volatile private var trackTitle: String = ""
    @Volatile private var trackArtist: String = ""
    @Volatile private var trackId: String = ""
    @Volatile private var durationMs: Long = 0L
    @Volatile private var provider: String = ""
    @Volatile private var syncMode: String = ""
    @Volatile private var attemptChain: String = ""
    @Volatile private var cardStatus: String = "未触发"
    @Volatile private var priorityOrder: String = ""
    @Volatile private var lyrics: List<DebugLyricLine> = emptyList()

    fun setPriorityOrder(orderDesc: String) {
        priorityOrder = orderDesc
    }

    fun updateTrack(title: String, artist: String, tid: String?, duration: Long) {
        val trackChanged = !trackTitle.equals(title, ignoreCase = true) ||
            !trackArtist.equals(artist, ignoreCase = true)
        trackTitle = title
        trackArtist = artist
        if (!tid.isNullOrBlank()) {
            trackId = tid
        } else if (trackChanged) {
            // 切歌时清空上一首歌残留的 trackId，防止新歌误读上一首歌的单曲偏移或手动覆盖
            trackId = ""
        }
        if (duration > 0L) durationMs = duration
        dispatch()
    }

    fun updateLyrics(
        providerName: String,
        mode: String,
        chain: String,
        lines: List<LyricLine>
    ) {
        provider = providerName
        syncMode = mode
        attemptChain = chain
        lyrics = lines.map { DebugLyricLine(it.startTimeMs, it.words) }
        dispatch()
    }

    fun updateCardStatus(status: String) {
        cardStatus = status
        dispatch()
    }

    fun log(msg: String) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        logs.add("[$ts] $msg")
        while (logs.size > MAX_LOGS) {
            runCatching { logs.removeAt(0) }
        }
        dispatch()
    }

    private fun dispatch() {
        val app = runCatching { AndroidAppHelper.currentApplication() }.getOrNull() ?: return
        val snapshot = DebugSnapshot(
            updatedAtMs = System.currentTimeMillis(),
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            trackId = trackId,
            durationMs = durationMs,
            provider = provider,
            syncMode = syncMode,
            attemptChain = attemptChain,
            cardStatus = cardStatus,
            priorityOrder = priorityOrder,
            lyrics = lyrics,
            logs = logs.toList()
        )
        runCatching {
            val intent = Intent(DebugSnapshot.ACTION_DEBUG_SNAPSHOT).apply {
                component = ComponentName(HookPrefs.MODULE_PACKAGE, RECEIVER_CLASS)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra(DebugSnapshot.EXTRA_PAYLOAD_JSON, snapshot.toJsonString())
            }
            app.sendBroadcast(intent)
        }.onFailure { t ->
            if (loggedSendErrorOnce.compareAndSet(false, true)) {
                XposedBridge.log("[SpotifyLyricsHook] 调试快照推送失败: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }
}
