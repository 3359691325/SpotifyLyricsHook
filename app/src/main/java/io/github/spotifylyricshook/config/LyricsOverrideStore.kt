package io.github.spotifylyricshook.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import io.github.spotifylyricshook.lyrics.LyricLine
import io.github.spotifylyricshook.lyrics.LyricSyllable
import io.github.spotifylyricshook.lyrics.LyricsResult
import org.json.JSONArray
import org.json.JSONObject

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
        val json = serializeResult(result)
        val editor = prefs.edit()
        if (!trackId.isNullOrBlank()) {
            editor.putString(buildTrackKey(trackId), json)
        }
        if (title.isNotBlank()) {
            editor.putString(buildMetaKey(title, artist), json)
        }
        editor.putLong(KEY_VERSION, System.currentTimeMillis())
        editor.apply()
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
        editor.apply()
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
        editor.apply()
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

    internal fun serializeResult(result: LyricsResult): String {
        val arr = JSONArray()
        for (line in result.lines) {
            arr.put(JSONObject().apply {
                put("t", line.startTimeMs)
                put("w", line.words)
                if (line.endTimeMs > 0L) put("e", line.endTimeMs)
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
                lines.add(LyricLine(item.optLong("t", 0L), item.optString("w"), item.optLong("e", 0L), syls))
            }
            if (lines.isEmpty()) null else LyricsResult(provider, isSynced, lines)
        }.getOrNull()
    }
}
