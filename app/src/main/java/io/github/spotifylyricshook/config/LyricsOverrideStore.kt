package io.github.spotifylyricshook.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import io.github.spotifylyricshook.lyrics.LyricLine
import io.github.spotifylyricshook.lyrics.LyricSyllable
import io.github.spotifylyricshook.lyrics.LyricsResult
import org.json.JSONArray
import org.json.JSONObject

data class SavedTrackEntry(
    val key: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val provider: String?,
    val lineCount: Int,
    val offsetMs: Int,
    val savedAtMs: Long,
    val rawKeys: Set<String>
) {
    val hasManualLyrics: Boolean get() = !provider.isNullOrBlank() && lineCount > 0
    val hasCustomOffset: Boolean get() = offsetMs != 0
}

/**
 * 手动指定的曲目歌词覆盖存储（独立 world-readable SharedPreferences，供 Spotify 内 XSharedPreferences 零延迟读取）。
 */
object LyricsOverrideStore {
    const val PREFS_NAME = "spotify_lyrics_overrides"
    const val KEY_VERSION = "_override_version"

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun openWritable(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun buildMetaKey(title: String, artist: String): String =
        "meta:${title.trim().lowercase()}|${artist.trim().lowercase()}"

    fun buildTrackKey(trackId: String): String = "tid:${trackId.trim()}"

    fun getVersion(prefs: SharedPreferences): Long = prefs.getLong(KEY_VERSION, 0L)

    fun saveOverride(
        context: Context,
        trackId: String?,
        title: String,
        artist: String,
        result: LyricsResult
    ) {
        val prefs = openWritable(context)
        val json = serializeResult(
            result = result,
            trackId = trackId.orEmpty(),
            title = title,
            artist = artist,
            savedAtMs = System.currentTimeMillis()
        )
        val editor = prefs.edit()
        if (!trackId.isNullOrBlank()) {
            editor.putString(buildTrackKey(trackId), json)
        }
        if (title.isNotBlank()) {
            editor.putString(buildMetaKey(title, artist), json)
        }
        editor.putLong(KEY_VERSION, System.currentTimeMillis())
        editor.commit()
    }

    fun removeOverride(
        context: Context,
        trackId: String?,
        title: String,
        artist: String
    ) {
        val prefs = openWritable(context)
        val editor = prefs.edit()
        if (!trackId.isNullOrBlank()) {
            editor.remove(buildTrackKey(trackId))
        }
        if (title.isNotBlank()) {
            editor.remove(buildMetaKey(title, artist))
        }
        editor.putLong(KEY_VERSION, System.currentTimeMillis())
        editor.commit()
    }

    fun hasOverride(
        context: Context,
        trackId: String?,
        title: String,
        artist: String
    ): Boolean {
        val prefs = openWritable(context)
        return readOverride(prefs, trackId, title, artist) != null
    }

    fun readOverride(
        prefs: SharedPreferences,
        trackId: String?,
        title: String,
        artist: String
    ): LyricsResult? {
        val raw = trackId?.takeIf { it.isNotBlank() }?.let { prefs.getString(buildTrackKey(it), null) }
            ?: title.takeIf { it.isNotBlank() }?.let { prefs.getString(buildMetaKey(title, artist), null) }
            ?: return null
        return deserializeResult(raw)
    }

    fun buildOffsetTrackKey(trackId: String): String = "off_tid:${trackId.trim()}"

    fun buildOffsetMetaKey(title: String, artist: String): String =
        "off_meta:${title.trim().lowercase()}|${artist.trim().lowercase()}"

    fun saveTrackOffset(
        context: Context,
        trackId: String?,
        title: String,
        artist: String,
        offsetMs: Int
    ) {
        val prefs = openWritable(context)
        val editor = prefs.edit()
        if (offsetMs == 0) {
            if (!trackId.isNullOrBlank()) editor.remove(buildOffsetTrackKey(trackId))
            if (title.isNotBlank()) editor.remove(buildOffsetMetaKey(title, artist))
        } else {
            if (!trackId.isNullOrBlank()) editor.putInt(buildOffsetTrackKey(trackId), offsetMs)
            if (title.isNotBlank()) editor.putInt(buildOffsetMetaKey(title, artist), offsetMs)
        }
        editor.putLong(KEY_VERSION, System.currentTimeMillis())
        editor.commit()
    }

    fun readTrackOffset(
        prefs: SharedPreferences,
        trackId: String?,
        title: String,
        artist: String
    ): Int {
        if (!trackId.isNullOrBlank()) {
            val k = buildOffsetTrackKey(trackId)
            if (prefs.contains(k)) return prefs.getInt(k, 0)
        }
        if (title.isNotBlank()) {
            val k = buildOffsetMetaKey(title, artist)
            if (prefs.contains(k)) return prefs.getInt(k, 0)
        }
        return 0
    }

    fun readTrackOffset(
        context: Context,
        trackId: String?,
        title: String,
        artist: String
    ): Int = readTrackOffset(openWritable(context), trackId, title, artist)

    fun listSavedEntries(context: Context): List<SavedTrackEntry> =
        listSavedEntries(openWritable(context))

    internal fun listSavedEntries(prefs: SharedPreferences): List<SavedTrackEntry> {
        val all = prefs.all
        if (all.isEmpty()) return emptyList()

        data class MutableEntry(
            var trackId: String = "",
            var title: String = "",
            var artist: String = "",
            var provider: String? = null,
            var lineCount: Int = 0,
            var offsetMs: Int = 0,
            var savedAtMs: Long = 0L,
            val rawKeys: MutableSet<String> = mutableSetOf()
        )

        val grouped = LinkedHashMap<String, MutableEntry>()

        fun canonicalGroupKey(trackId: String, title: String, artist: String): String {
            return if (title.isNotBlank()) {
                "m:${title.trim().lowercase()}|${artist.trim().lowercase()}"
            } else {
                "t:${trackId.trim()}"
            }
        }

        // 1. 解析歌词覆盖项（优先 meta: / tid:）
        for ((k, v) in all) {
            if (v !is String) continue
            if (!k.startsWith("tid:") && !k.startsWith("meta:")) continue
            val parsed = runCatching {
                val obj = JSONObject(v)
                val provider = obj.optString("provider", "手动指定")
                val linesLen = obj.optJSONArray("lines")?.length() ?: 0
                val tid = obj.optString("trackId").ifBlank {
                    if (k.startsWith("tid:")) k.removePrefix("tid:") else ""
                }
                val metaParts = if (k.startsWith("meta:")) k.removePrefix("meta:").split("|", limit = 2) else emptyList()
                val title = obj.optString("title").ifBlank { metaParts.getOrNull(0).orEmpty() }
                val artist = obj.optString("artist").ifBlank { metaParts.getOrNull(1).orEmpty() }
                val savedAt = obj.optLong("savedAtMs", 0L)
                Triple(Triple(tid, title, artist), Triple(provider, linesLen, savedAt), k)
            }.getOrNull() ?: continue

            val (tid, title, artist) = parsed.first
            val (provider, linesLen, savedAt) = parsed.second
            val gk = canonicalGroupKey(tid, title, artist)
            val entry = grouped.getOrPut(gk) { MutableEntry() }
            if (tid.isNotBlank()) entry.trackId = tid
            if (title.isNotBlank()) entry.title = title
            if (artist.isNotBlank()) entry.artist = artist
            entry.provider = provider
            entry.lineCount = linesLen
            entry.savedAtMs = maxOf(entry.savedAtMs, savedAt)
            entry.rawKeys.add(k)
        }

        // 2. 解析单曲偏移项
        for ((k, v) in all) {
            val offsetVal = (v as? Number)?.toInt() ?: continue
            if (offsetVal == 0) continue
            if (!k.startsWith("off_tid:") && !k.startsWith("off_meta:")) continue

            val tid = if (k.startsWith("off_tid:")) k.removePrefix("off_tid:") else ""
            val metaParts = if (k.startsWith("off_meta:")) k.removePrefix("off_meta:").split("|", limit = 2) else emptyList()
            val title = metaParts.getOrNull(0).orEmpty()
            val artist = metaParts.getOrNull(1).orEmpty()

            val matched = grouped.values.firstOrNull { e ->
                (tid.isNotBlank() && e.trackId == tid) ||
                    (title.isNotBlank() && e.title.equals(title, ignoreCase = true) && e.artist.equals(artist, ignoreCase = true))
            }
            if (matched != null) {
                matched.offsetMs = offsetVal
                matched.rawKeys.add(k)
            } else {
                val gk = canonicalGroupKey(tid, title, artist)
                val entry = grouped.getOrPut(gk) { MutableEntry() }
                if (tid.isNotBlank()) entry.trackId = tid
                if (title.isNotBlank()) entry.title = title
                if (artist.isNotBlank()) entry.artist = artist
                entry.offsetMs = offsetVal
                entry.rawKeys.add(k)
            }
        }

        return grouped.entries.map { (gk, e) ->
            SavedTrackEntry(
                key = gk,
                trackId = e.trackId,
                title = e.title.ifBlank { e.trackId.ifBlank { "未知曲目" } },
                artist = e.artist,
                provider = e.provider,
                lineCount = e.lineCount,
                offsetMs = e.offsetMs,
                savedAtMs = e.savedAtMs,
                rawKeys = e.rawKeys.toSet()
            )
        }.sortedByDescending { it.savedAtMs }
    }

    fun removeSavedEntry(context: Context, entry: SavedTrackEntry) {
        val prefs = openWritable(context)
        val editor = prefs.edit()
        entry.rawKeys.forEach { editor.remove(it) }
        if (entry.trackId.isNotBlank()) {
            editor.remove(buildTrackKey(entry.trackId))
            editor.remove(buildOffsetTrackKey(entry.trackId))
        }
        if (entry.title.isNotBlank()) {
            editor.remove(buildMetaKey(entry.title, entry.artist))
            editor.remove(buildOffsetMetaKey(entry.title, entry.artist))
        }
        editor.putLong(KEY_VERSION, System.currentTimeMillis())
        editor.commit()
    }

    fun clearAll(context: Context) {
        val prefs = openWritable(context)
        prefs.edit()
            .clear()
            .putLong(KEY_VERSION, System.currentTimeMillis())
            .commit()
    }

    internal fun serializeResult(
        result: LyricsResult,
        trackId: String = "",
        title: String = "",
        artist: String = "",
        savedAtMs: Long = 0L
    ): String {
        val arr = JSONArray()
        for (line in result.lines) {
            arr.put(JSONObject().apply {
                put("t", line.startTimeMs)
                put("w", line.words)
                if (line.endTimeMs > 0L) put("e", line.endTimeMs)
                if (line.translation.isNotBlank()) put("tr", line.translation)
                if (line.romanization.isNotBlank()) put("rm", line.romanization)
                if (line.syllables.isNotEmpty()) {
                    val sArr = JSONArray()
                    for (syl in line.syllables) {
                        sArr.put(JSONArray().apply {
                            put(syl.startTimeMs)
                            put(syl.durationMs)
                            put(syl.text)
                        })
                    }
                    put("s", sArr)
                }
            })
        }
        return JSONObject().apply {
            put("provider", result.provider)
            put("isSynced", result.isSynced)
            if (trackId.isNotBlank()) put("trackId", trackId)
            if (title.isNotBlank()) put("title", title)
            if (artist.isNotBlank()) put("artist", artist)
            if (savedAtMs > 0L) put("savedAtMs", savedAtMs)
            put("lines", arr)
        }.toString()
    }

    internal fun deserializeResult(raw: String): LyricsResult? {
        return runCatching {
            val obj = JSONObject(raw)
            val provider = obj.optString("provider", "Manual Override")
            val isSynced = obj.optBoolean("isSynced", true)
            val arr = obj.optJSONArray("lines") ?: return null
            val lines = ArrayList<LyricLine>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val sArr = item.optJSONArray("s")
                val syls = if (sArr != null && sArr.length() > 0) {
                    val list = ArrayList<LyricSyllable>(sArr.length())
                    for (j in 0 until sArr.length()) {
                        val sa = sArr.optJSONArray(j) ?: continue
                        if (sa.length() >= 3) {
                            list.add(LyricSyllable(sa.optLong(0, 0L), sa.optLong(1, 1L), sa.optString(2)))
                        }
                    }
                    list
                } else {
                    emptyList()
                }
                lines.add(
                    LyricLine(
                        startTimeMs = item.optLong("t", 0L),
                        words = item.optString("w"),
                        endTimeMs = item.optLong("e", 0L),
                        syllables = syls,
                        translation = item.optString("tr"),
                        romanization = item.optString("rm")
                    )
                )
            }
            if (lines.isEmpty()) null else LyricsResult(provider, isSynced, lines)
        }.getOrNull()
    }
}
