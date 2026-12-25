package io.github.spotifylyricshook.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class DebugLyricLine(
    val startTimeMs: Long,
    val words: String
) {
    fun formatTimestamp(): String {
        val totalMs = startTimeMs.coerceAtLeast(0L)
        val min = totalMs / 60_000L
        val sec = (totalMs % 60_000L) / 1000L
        val cs = (totalMs % 1000L) / 10L
        return String.format("%02d:%02d.%02d", min, sec, cs)
    }
}

data class DebugSnapshot(
    val updatedAtMs: Long = 0L,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val trackId: String = "",
    val durationMs: Long = 0L,
    val provider: String = "",
    val syncMode: String = "",
    val attemptChain: String = "",
    val cardStatus: String = "",
    val priorityOrder: String = "",
    val lyrics: List<DebugLyricLine> = emptyList(),
    val logs: List<String> = emptyList()
) {
    fun hasData(): Boolean = updatedAtMs > 0L || trackTitle.isNotBlank() || logs.isNotEmpty()

    fun formatDuration(): String {
        if (durationMs <= 0L) return "-"
        val totalSec = durationMs / 1000L
        return String.format("%02d:%02d", totalSec / 60L, totalSec % 60L)
    }

    fun toLrcText(): String = lyrics.joinToString("\n") { line ->
        "[${line.formatTimestamp()}] ${line.words.replace("\n", " / ")}"
    }

    fun toSummaryText(): String = buildString {
        appendLine("曲目: ${listOf(trackTitle, trackArtist).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { "-" }}")
        appendLine("TrackID: ${trackId.ifBlank { "-" }}  时长: ${formatDuration()}")
        appendLine("歌词源: ${provider.ifBlank { "-" }} (${syncMode.ifBlank { "-" }}, ${lyrics.size} 行)")
        appendLine("命中链路: ${attemptChain.ifBlank { "-" }}")
        appendLine("底部卡片: ${cardStatus.ifBlank { "-" }}")
        appendLine("源顺序: ${priorityOrder.ifBlank { "-" }}")
    }

    fun toJsonString(): String {
        val lyricsArr = JSONArray()
        for (line in lyrics) {
            lyricsArr.put(JSONObject().apply {
                put("t", line.startTimeMs)
                put("w", line.words)
            })
        }
        val logsArr = JSONArray()
        for (l in logs) logsArr.put(l)

        return JSONObject().apply {
            put("updatedAtMs", updatedAtMs)
            put("trackTitle", trackTitle)
            put("trackArtist", trackArtist)
            put("trackId", trackId)
            put("durationMs", durationMs)
            put("provider", provider)
            put("syncMode", syncMode)
            put("attemptChain", attemptChain)
            put("cardStatus", cardStatus)
            put("priorityOrder", priorityOrder)
            put("lyrics", lyricsArr)
            put("logs", logsArr)
        }.toString()
    }

    companion object {
        const val ACTION_DEBUG_SNAPSHOT = "io.github.spotifylyricshook.ACTION_DEBUG_SNAPSHOT"
        const val EXTRA_PAYLOAD_JSON = "payload_json"

        fun fromJsonString(json: String): DebugSnapshot? {
            return runCatching {
                val obj = JSONObject(json)
                val lyricsArr = obj.optJSONArray("lyrics")
                val lyrics = buildList {
                    if (lyricsArr != null) {
                        for (i in 0 until lyricsArr.length()) {
                            val item = lyricsArr.optJSONObject(i) ?: continue
                            add(DebugLyricLine(item.optLong("t", 0L), item.optString("w")))
                        }
                    }
                }
                val logsArr = obj.optJSONArray("logs")
                val logs = buildList {
                    if (logsArr != null) {
                        for (i in 0 until logsArr.length()) {
                            val s = logsArr.optString(i)
                            if (s.isNotBlank()) add(s)
                        }
                    }
                }
                DebugSnapshot(
                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                    trackTitle = obj.optString("trackTitle"),
                    trackArtist = obj.optString("trackArtist"),
                    trackId = obj.optString("trackId"),
                    durationMs = obj.optLong("durationMs", 0L),
                    provider = obj.optString("provider"),
                    syncMode = obj.optString("syncMode"),
                    attemptChain = obj.optString("attemptChain"),
                    cardStatus = obj.optString("cardStatus"),
                    priorityOrder = obj.optString("priorityOrder"),
                    lyrics = lyrics,
                    logs = logs
                )
            }.getOrNull()
        }
    }
}

object DebugSnapshotStore {
    private const val FILE_NAME = "live_debug_snapshot.json"
    private val _snapshot = MutableStateFlow(DebugSnapshot())
    val snapshot: StateFlow<DebugSnapshot> = _snapshot.asStateFlow()

    fun loadFromDisk(context: Context) {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return
        val parsed = runCatching { DebugSnapshot.fromJsonString(file.readText(Charsets.UTF_8)) }.getOrNull()
        if (parsed != null) {
            _snapshot.value = parsed
        }
    }

    fun saveAndEmit(context: Context, json: String) {
        val parsed = DebugSnapshot.fromJsonString(json) ?: return
        _snapshot.value = parsed
        runCatching {
            val target = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    fun clear(context: Context) {
        _snapshot.value = DebugSnapshot()
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }
}

class DebugSnapshotReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != DebugSnapshot.ACTION_DEBUG_SNAPSHOT) return
        val json = intent.getStringExtra(DebugSnapshot.EXTRA_PAYLOAD_JSON) ?: return
        DebugSnapshotStore.saveAndEmit(context.applicationContext, json)
    }
}
