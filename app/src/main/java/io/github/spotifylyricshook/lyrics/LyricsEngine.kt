package io.github.spotifylyricshook.lyrics

import android.icu.text.Transliterator
import android.os.Build
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.LyricsSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

data class TrackInfo(
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

data class LyricSyllable(
    val startTimeMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val startTimeMs: Long,
    val words: String,
    val endTimeMs: Long = 0L,
    val syllables: List<LyricSyllable> = emptyList()
)

data class LyricsResult(
    val provider: String,
    val isSynced: Boolean,
    val lines: List<LyricLine>
) {
    fun hasSyllables(): Boolean = lines.any { it.syllables.isNotEmpty() }

    fun withOffset(offsetMs: Long): LyricsResult {
        if (offsetMs == 0L || lines.isEmpty()) return this
        return copy(
            lines = lines.map { line ->
                val newStart = (line.startTimeMs + offsetMs).coerceAtLeast(0L)
                val newEnd = if (line.endTimeMs > 0L) (line.endTimeMs + offsetMs).coerceAtLeast(newStart + 1L) else 0L
                val newSyls = if (line.syllables.isEmpty()) emptyList() else line.syllables.map { s ->
                    s.copy(startTimeMs = (s.startTimeMs + offsetMs).coerceAtLeast(0L))
                }
                line.copy(startTimeMs = newStart, endTimeMs = newEnd, syllables = newSyls)
            }.sortedBy { it.startTimeMs }
        )
    }
}

data class SearchCandidate(
    val source: LyricsSource,
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val extraHash: String = ""
) {
    fun formatDuration(): String {
        if (durationMs <= 0L) return "-"
        val totalSec = durationMs / 1000L
        return String.format("%02d:%02d", totalSec / 60L, totalSec % 60L)
    }
}

data class SourceAttempt(
    val source: LyricsSource,
    val hit: Boolean,
    val lineCount: Int,
    val elapsedMs: Long
) {
    fun formatShort(): String = if (hit) {
        "${source.shortLabel}(命中 ${lineCount}行/${elapsedMs}ms)"
    } else {
        "${source.shortLabel}(未命中/${elapsedMs}ms)"
    }
}

data class FetchTraceResult(
    val result: LyricsResult?,
    val attempts: List<SourceAttempt>
) {
    fun formatChain(): String = if (attempts.isEmpty()) {
        "无启用歌词源"
    } else {
        attempts.joinToString(" → ") { it.formatShort() }
    }
}

/**
 * 纯 JDK HttpURLConnection + Android 内置 org.json 实现，
 * 避免在 Spotify 进程中与宿主混淆版 OkHttp / Kotlin Serialization 产生类冲突。
 */
object LyricsEngine {

    private val TIME_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val OFFSET_TAG_REGEX = Regex("\\[offset\\s*:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val YRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val YRC_WORD_REGEX = Regex("\\((\\d+),(\\d+),\\d+\\)([^(]*)")

    private val PLACEHOLDER_PHRASES = listOf(
        "此歌曲为没有填词的纯音乐",
        "没有填词的纯音乐",
        "纯音乐，请欣赏",
        "纯音乐,请欣赏",
        "纯音乐 请欣赏",
        "纯音乐，敬请欣赏",
        "暂无歌词",
        "该歌曲暂无歌词",
        "此歌曲暂无歌词",
        "暂未收录歌词"
    )

    private val UNWANTED_VERSION_TAGS = listOf(
        "伴奏", "纯音乐", "instrumental", "karaoke", "ktv", "消音",
        "和声", "dj", "remix", "翻唱", "cover", "live", "现场",
        "钢琴版", "吉他版", "八音盒", "音乐盒", "铃声", "片段", "试听", "acapella"
    )

    private val tradToSimpTransliterator: Transliterator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
        } else {
            null
        }
    }

    internal fun toSimplifiedChinese(text: String): String {
        if (text.isBlank()) return text
        return runCatching {
            tradToSimpTransliterator?.transliterate(text) ?: text
        }.getOrDefault(text)
    }

    internal fun buildSearchKeyword(meta: TrackInfo): String {
        val t = toSimplifiedChinese(meta.title).trim()
        val a = toSimplifiedChinese(meta.artist).trim()
        return listOf(t, a).filter { it.isNotBlank() }.joinToString(" ")
    }

    internal fun isUsableLyrics(result: LyricsResult?): Boolean {
        if (result == null || result.lines.isEmpty()) return false
        val nonBlank = result.lines.map { it.words.trim() }.filter { it.isNotEmpty() }
        if (nonBlank.isEmpty()) return false
        if (nonBlank.size <= 3) {
            val joined = toSimplifiedChinese(nonBlank.joinToString(" ")).lowercase()
            if (PLACEHOLDER_PHRASES.any { joined.contains(it) }) return false
            if (nonBlank.size <= 2 && (joined == "instrumental" || joined == "no lyrics")) return false
        }
        return true
    }

    internal fun scoreCandidate(
        meta: TrackInfo,
        candTitle: String,
        candArtist: String,
        candDurationMs: Long
    ): Int {
        val wantTitle = toSimplifiedChinese(meta.title).lowercase()
        val wantArtist = toSimplifiedChinese(meta.artist).lowercase()
        val gotTitle = toSimplifiedChinese(candTitle).lowercase()
        val gotArtist = toSimplifiedChinese(candArtist).lowercase()

        var score = 0

        // 1. 强惩罚：伴奏 / 纯音乐 / Cover / Live / DJ 等非原曲版本（除非原曲名本身包含该词）
        for (tag in UNWANTED_VERSION_TAGS) {
            if (gotTitle.contains(tag) && !wantTitle.contains(tag)) {
                score += 500_000
                break
            }
        }

        // 2. 歌手匹配惩罚：防止翻唱/同名异曲因时长接近抢占原唱
        if (wantArtist.isNotBlank() && gotArtist.isNotBlank()) {
            val wantTokens = wantArtist.split(Regex("""[/,&、\s]+""")).filter { it.length >= 2 }
            val artistMatched = gotArtist.contains(wantArtist) ||
                wantArtist.contains(gotArtist) ||
                wantTokens.any { gotArtist.contains(it) }
            if (!artistMatched) {
                score += 120_000
            }
        }

        // 3. 歌名匹配加权
        val cleanWantTitle = wantTitle.replace(Regex("""[\s\p{Punct}（）()【】\[\]]+"""), "")
        val cleanGotTitle = gotTitle.replace(Regex("""[\s\p{Punct}（）()【】\[\]]+"""), "")
        if (cleanWantTitle.isNotBlank() && cleanGotTitle.isNotBlank()) {
            if (cleanGotTitle != cleanWantTitle && !cleanGotTitle.contains(cleanWantTitle) && !cleanWantTitle.contains(cleanGotTitle)) {
                score += 80_000
            }
        }

        // 4. 时长差（毫秒，最多计 60 秒）
        if (meta.durationMs > 0L && candDurationMs > 0L) {
            score += abs(candDurationMs - meta.durationMs).coerceAtMost(60_000L).toInt()
        }

        return score
    }

    fun fetchWithTrace(meta: TrackInfo, config: HookConfig): FetchTraceResult {
        val active = config.activeSources()
        if (active.isEmpty()) return FetchTraceResult(null, emptyList())

        val attempts = mutableListOf<SourceAttempt>()
        for (source in active) {
            val t0 = System.currentTimeMillis()
            val res = runCatching {
                when (source) {
                    LyricsSource.NETEASE -> fetchNetEase(meta, config.enableBilingual)
                    LyricsSource.QQ -> QqMusicLyricsProvider.fetch(meta, config.enableBilingual)
                    LyricsSource.KUGOU -> KuGouLyricsProvider.fetch(meta, config.enableBilingual)
                    LyricsSource.LRCLIB -> fetchLrcLib(meta)
                }
            }.getOrNull()
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            if (isUsableLyrics(res) && res != null) {
                attempts.add(SourceAttempt(source, true, res.lines.size, elapsed))
                return FetchTraceResult(res, attempts)
            } else {
                attempts.add(SourceAttempt(source, false, 0, elapsed))
            }
        }
        return FetchTraceResult(null, attempts)
    }

    fun fetchByPriority(meta: TrackInfo, config: HookConfig): LyricsResult? =
        fetchWithTrace(meta, config).result

    fun fetchReplacementJson(
        trackId: String,
        cachedMeta: TrackInfo?,
        authHeader: String?,
        originalBody: String?,
        config: HookConfig
    ): Pair<String, String>? {
        if (config.useCustomHost && config.customHost.isNotBlank()) {
            val host = config.customHost.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
            val url = "https://$host/color-lyrics/v2/track/$trackId?format=json&market=from_token"
            val headers = buildMap {
                put("User-Agent", "Spotify/8.9.0 Android")
                if (!authHeader.isNullOrBlank()) put("Authorization", authHeader)
            }
            val body = httpGet(url, headers)
            if (!body.isNullOrBlank() && body.contains("\"lyrics\"")) {
                return body to "CustomHost($host)"
            }
        }

        val meta = cachedMeta?.takeIf { it.title.isNotBlank() }
            ?: resolveTrackInfo(trackId, authHeader)
            ?: return null

        val trace = fetchWithTrace(meta, config)
        val fetched = trace.result ?: return null

        val colorsObj = if (config.preserveOriginalColors && !originalBody.isNullOrBlank()) {
            runCatching { JSONObject(originalBody).optJSONObject("colors") }.getOrNull()
        } else {
            null
        }

        val rebuilt = buildSpotifyColorLyricsV2(fetched, colorsObj)
        return rebuilt to "${fetched.provider} (${meta.title}, ${fetched.lines.size} 行)\n链路: ${trace.formatChain()}"
    }

    fun resolveTrackInfo(trackId: String, authHeader: String?): TrackInfo? {
        if (!authHeader.isNullOrBlank()) {
            val apiJson = httpGet(
                "https://api.spotify.com/v1/tracks/$trackId",
                mapOf("Authorization" to authHeader)
            )
            if (!apiJson.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(apiJson)
                    val title = obj.optString("name")
                    val artistsArr = obj.optJSONArray("artists")
                    val artists = buildList {
                        if (artistsArr != null) {
                            for (i in 0 until artistsArr.length()) {
                                val name = artistsArr.optJSONObject(i)?.optString("name").orEmpty()
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }.joinToString(" ")
                    val durationMs = obj.optLong("duration_ms", 0L)
                    if (title.isNotBlank()) {
                        return TrackInfo(trackId, title, artists, durationMs)
                    }
                }
            }
        }

        val encoded = URLEncoder.encode("https://open.spotify.com/track/$trackId", "UTF-8")
        val oembed = httpGet("https://open.spotify.com/oembed?url=$encoded") ?: return null
        return runCatching {
            val rawTitle = JSONObject(oembed).optString("title")
            if (rawTitle.isBlank()) return null
            val parts = rawTitle.split(" - ", limit = 2)
            val title = parts[0].trim()
            val artist = if (parts.size > 1) {
                parts[1].replace(Regex("(?i)song and lyrics by\\s*"), "").trim()
            } else {
                ""
            }
            TrackInfo(trackId, title, artist, 0L)
        }.getOrNull()
    }

    fun searchCandidates(keyword: String, sources: List<LyricsSource>): List<SearchCandidate> {
        val q = toSimplifiedChinese(keyword).trim()
        if (q.isBlank()) return emptyList()
        val out = mutableListOf<SearchCandidate>()
        for (src in sources) {
            val found = runCatching {
                when (src) {
                    LyricsSource.NETEASE -> searchNetEaseCandidates(q, limit = 8)
                    LyricsSource.QQ -> QqMusicLyricsProvider.searchCandidates(q, pageSize = 8)
                    LyricsSource.KUGOU -> KuGouLyricsProvider.searchCandidates(q, pageSize = 8)
                    LyricsSource.LRCLIB -> emptyList()
                }
            }.getOrDefault(emptyList())
            out.addAll(found)
        }
        return out
    }

    fun fetchLyricsForCandidate(candidate: SearchCandidate, enableBilingual: Boolean): LyricsResult? {
        return runCatching {
            when (candidate.source) {
                LyricsSource.NETEASE -> candidate.id.toLongOrNull()?.let { fetchNetEaseById(it, enableBilingual) }
                LyricsSource.QQ -> QqMusicLyricsProvider.fetchCandidate(candidate, enableBilingual)
                LyricsSource.KUGOU -> KuGouLyricsProvider.fetchCandidate(candidate, enableBilingual)
                LyricsSource.LRCLIB -> fetchLrcLib(TrackInfo("", candidate.title, candidate.artist, candidate.durationMs))
            }
        }.getOrNull()
    }

    private fun searchNetEaseCandidates(keyword: String, limit: Int = 8): List<SearchCandidate> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val searchRaw = httpGet(
            "https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=$limit",
            headers
        ) ?: return emptyList()

        return runCatching {
            val songs = JSONObject(searchRaw)
                .optJSONObject("result")
                ?.optJSONArray("songs") ?: return emptyList()
            val list = mutableListOf<SearchCandidate>()
            for (i in 0 until songs.length()) {
                val item = songs.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                val name = item.optString("name")
                if (id <= 0L || name.isBlank()) continue
                val artistsArr = item.optJSONArray("artists")
                val artist = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.joinToString("/")
                val album = item.optJSONObject("album")?.optString("name").orEmpty()
                val dur = item.optLong("duration", 0L)
                list.add(SearchCandidate(LyricsSource.NETEASE, id.toString(), name, artist, album, dur))
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun fetchNetEaseById(songId: Long, enableBilingual: Boolean): LyricsResult? {
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val lyricRaw = httpGet(
            "https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=1&yv=1",
            headers
        ) ?: return null

        return runCatching {
            val root = JSONObject(lyricRaw)
            val yrc = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
            val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
            val tLrc = root.optJSONObject("tlyric")?.optString("lyric").orEmpty()
            if (yrc.isBlank() && lrc.isBlank()) return@runCatching null

            val yrcLines = if (yrc.isNotBlank()) parseYrc(yrc) else emptyList()
            val mainLines = if (yrcLines.isNotEmpty()) yrcLines else parseLrc(lrc)
            if (mainLines.isEmpty()) return@runCatching null

            val finalLines = if (enableBilingual && tLrc.isNotBlank()) {
                mergeBilingual(mainLines, parseLrc(tLrc))
            } else {
                mainLines
            }

            LyricsResult(
                provider = "NetEase Cloud Music",
                isSynced = finalLines.any { it.startTimeMs > 0L },
                lines = finalLines
            )
        }.getOrNull()
    }

    fun fetchNetEase(meta: TrackInfo, enableBilingual: Boolean): LyricsResult? {
        val keyword = buildSearchKeyword(meta)
        if (keyword.isBlank()) return null
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val searchRaw = httpGet(
            "https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=8",
            headers
        ) ?: return null

        val rankedIds = runCatching {
            val songs = JSONObject(searchRaw)
                .optJSONObject("result")
                ?.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null

            val list = mutableListOf<Pair<Long, Int>>()
            for (i in 0 until songs.length()) {
                val item = songs.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                if (id <= 0L) continue
                val name = item.optString("name")
                val artistsArr = item.optJSONArray("artists")
                val artist = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.joinToString("/")
                val dur = item.optLong("duration", 0L)
                list.add(id to scoreCandidate(meta, name, artist, dur))
            }
            list.sortedBy { it.second }.map { it.first }
        }.getOrNull() ?: return null

        for (songId in rankedIds.take(3)) {
            val lyricRaw = httpGet(
                "https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=1&yv=1",
                headers
            ) ?: continue

            val res = runCatching {
                val root = JSONObject(lyricRaw)
                val yrc = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
                val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
                val tLrc = root.optJSONObject("tlyric")?.optString("lyric").orEmpty()
                if (yrc.isBlank() && lrc.isBlank()) return@runCatching null

                val yrcLines = if (yrc.isNotBlank()) parseYrc(yrc) else emptyList()
                val mainLines = if (yrcLines.isNotEmpty()) yrcLines else parseLrc(lrc)
                if (mainLines.isEmpty()) return@runCatching null

                val finalLines = if (enableBilingual && tLrc.isNotBlank()) {
                    mergeBilingual(mainLines, parseLrc(tLrc))
                } else {
                    mainLines
                }

                LyricsResult(
                    provider = "NetEase Cloud Music",
                    isSynced = finalLines.any { it.startTimeMs > 0L },
                    lines = finalLines
                )
            }.getOrNull()

            if (isUsableLyrics(res)) return res
        }
        return null
    }

    fun fetchLrcLib(meta: TrackInfo): LyricsResult? {
        val url = buildString {
            append("https://lrclib.net/api/get?track_name=")
            append(URLEncoder.encode(meta.title, "UTF-8"))
            if (meta.artist.isNotBlank()) {
                append("&artist_name=")
                append(URLEncoder.encode(meta.artist, "UTF-8"))
            }
            if (meta.durationMs > 0L) {
                append("&duration=")
                append(meta.durationMs / 1000L)
            }
        }
        val body = httpGet(url, mapOf("User-Agent" to "SpotifyLyricsHook/1.0")) ?: return null
        return runCatching {
            val obj = JSONObject(body)
            val synced = obj.optString("syncedLyrics")
            val plain = obj.optString("plainLyrics")
            when {
                synced.isNotBlank() -> {
                    val lines = parseLrc(synced)
                    if (lines.isEmpty()) null else LyricsResult("LRCLIB", true, lines)
                }
                plain.isNotBlank() -> {
                    val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        .map { LyricLine(0L, it) }
                    if (lines.isEmpty()) null else LyricsResult("LRCLIB", false, lines)
                }
                else -> null
            }
        }.getOrNull()
    }

    internal fun parseOffsetTag(raw: String): Long {
        val m = OFFSET_TAG_REGEX.find(raw) ?: return 0L
        return m.groupValues[1].toLongOrNull() ?: 0L
    }

    fun parseLrc(raw: String): List<LyricLine> {
        val tagOffset = parseOffsetTag(raw)
        val list = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { line ->
            val matches = TIME_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val words = line.replace(TIME_TAG_REGEX, "").trim()
            if (words.isEmpty()) return@forEach
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100L
                    2 -> frac.toLong() * 10L
                    else -> frac.take(3).toLong()
                }
                list.add(LyricLine((min * 60_000L + sec * 1_000L + ms - tagOffset).coerceAtLeast(0L), words))
            }
        }
        return list.sortedBy { it.startTimeMs }
    }

    fun parseYrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val tagOffset = parseOffsetTag(raw)
        val list = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || !line.startsWith("[")) return@forEach
            val m = YRC_LINE_REGEX.matchEntire(line) ?: return@forEach
            val lineStart = ((m.groupValues[1].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
            val lineDur = m.groupValues[2].toLongOrNull() ?: 0L
            val content = m.groupValues[3]
            val syls = mutableListOf<LyricSyllable>()
            val sb = StringBuilder()
            YRC_WORD_REGEX.findAll(content).forEach { wm ->
                val wStart = ((wm.groupValues[1].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
                val wDur = (wm.groupValues[2].toLongOrNull() ?: 1L).coerceAtLeast(1L)
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    sb.append(wText)
                    syls.add(LyricSyllable(wStart, wDur, wText))
                }
            }
            val text = sb.toString().trim()
            if (text.isNotEmpty()) {
                val endMs = if (lineDur > 0L) lineStart + lineDur else 0L
                list.add(LyricLine(lineStart, text, endMs, syls))
            }
        }
        return list.sortedBy { it.startTimeMs }
    }

    private fun mergeBilingual(main: List<LyricLine>, trans: List<LyricLine>): List<LyricLine> {
        if (trans.isEmpty()) return main
        return main.map { line ->
            val matched = trans.minByOrNull { abs(it.startTimeMs - line.startTimeMs) }
                ?.takeIf { abs(it.startTimeMs - line.startTimeMs) <= 800L }
            if (matched != null && matched.words != line.words) {
                line.copy(words = "${line.words}\n${matched.words}")
            } else {
                line
            }
        }
    }

    private fun buildSpotifyColorLyricsV2(result: LyricsResult, originalColors: JSONObject?): String {
        val linesArray = JSONArray()
        for (line in result.lines) {
            linesArray.put(JSONObject().apply {
                put("startTimeMs", line.startTimeMs.toString())
                put("words", line.words)
                put("syllables", JSONArray())
                put("endTimeMs", "0")
            })
        }

        val lyricsObj = JSONObject().apply {
            put("syncType", if (result.isSynced) "LINE_SYNCED" else "UNSYNCED")
            put("lines", linesArray)
            put("provider", result.provider)
            put("providerLyricsId", "slh-hook")
            put("providerDisplayName", "${result.provider} (Lyrics Hook)")
            put("syncLyricsUri", "")
            put("isDenseTypeface", false)
            put("alternatives", JSONArray())
            put("language", "zh")
            put("isRtlLanguage", false)
            put("fullscreenAction", "FULLSCREEN_LYRICS")
        }

        val colorsObj = originalColors ?: JSONObject().apply {
            put("background", -13619152)
            put("text", -1)
            put("highlightText", -1)
        }

        return JSONObject().apply {
            put("lyrics", lyricsObj)
            put("colors", colorsObj)
            put("hasVocalRemoval", false)
        }.toString()
    }

    internal fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 3500
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode !in 200..299) return null
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    internal fun httpPostJson(
        urlStr: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap()
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val payload = jsonBody.toByteArray(Charsets.UTF_8)
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 2000
                readTimeout = 3000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Content-Length", payload.size.toString())
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.outputStream.use { it.write(payload) }
            if (conn.responseCode !in 200..299) return null
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
