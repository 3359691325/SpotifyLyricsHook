package io.github.spotifylyricshook.lyrics

import io.github.spotifylyricshook.config.LyricsSource
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.Inflater
import kotlin.math.abs

/**
 * 酷狗音乐歌词接口（同步自 Replica0110/Lyrico-Plugins kugou 插件）：
 * - complexsearch.kugou.com/v2/search/song（MD5 签名）
 * - lyrics.kugou.com/v1/search & /download
 * - KRC 解密（跳过 4 字节魔数 + 16 字节密钥异或 + zlib 解压）
 * - 解析 [language:<base64>] type=1 双语翻译行
 */
object KuGouLyricsProvider {

    private const val SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    private const val USER_AGENT = "Android14-1070-11070-201-0-SearchSong-wifi"
    private val KRC_KEY = byteArrayOf(
        64, 71, 97, 119, 94, 50, 116, 71,
        81, 54, 49, 45, 206.toByte(), 210.toByte(), 110, 105
    )
    private val DEVICE_MID: String by lazy { md5Hex(System.currentTimeMillis().toString()) }

    private val TAG_LINE_REGEX = Regex("^\\[(\\w+):([^\\]]*)]$")
    private val KRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val KRC_WORD_TAG_REGEX = Regex("<\\d+,\\d+,\\d+>")

    private data class KuGouSong(
        val id: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val fileHash: String
    )

    fun searchCandidates(keyword: String, pageSize: Int = 8): List<SearchCandidate> {
        val q = LyricsEngine.toSimplifiedChinese(keyword).trim()
        if (q.isBlank()) return emptyList()
        return searchSongs(q, pageSize).map { s ->
            SearchCandidate(
                source = LyricsSource.KUGOU,
                id = s.id,
                title = s.title,
                artist = s.artist,
                album = "",
                durationMs = s.durationMs,
                extraHash = s.fileHash
            )
        }
    }

    fun fetchCandidate(candidate: SearchCandidate, enableBilingual: Boolean): LyricsResult? {
        if (candidate.extraHash.isBlank()) return null
        return fetchLyricsForSong(
            KuGouSong(candidate.id, candidate.title, candidate.artist, candidate.durationMs, candidate.extraHash),
            enableBilingual
        )
    }

    fun fetch(meta: TrackInfo, enableBilingual: Boolean): LyricsResult? {
        val keyword = LyricsEngine.buildSearchKeyword(meta)
        if (keyword.isBlank()) return null

        val songs = searchSongs(keyword, pageSize = 8)
        if (songs.isEmpty()) return null

        val ordered = songs.sortedBy {
            LyricsEngine.scoreCandidate(meta, it.title, it.artist, it.durationMs)
        }

        for (song in ordered.take(2)) {
            val result = fetchLyricsForSong(song, enableBilingual)
            if (LyricsEngine.isUsableLyrics(result)) {
                return result
            }
        }
        return null
    }

    private fun searchSongs(keyword: String, pageSize: Int): List<KuGouSong> {
        val params = signParams(
            customParams = mapOf(
                "keyword" to keyword,
                "page" to "1",
                "pagesize" to pageSize.toString()
            ),
            body = "",
            module = "Search"
        )
        val url = "https://complexsearch.kugou.com/v2/search/song?" + buildQuery(params)
        val raw = LyricsEngine.httpGet(
            url,
            mapOf(
                "User-Agent" to USER_AGENT,
                "x-router" to "complexsearch.kugou.com"
            )
        ) ?: return emptyList()

        return runCatching {
            val root = JSONObject(raw)
            if (root.optInt("error_code", -1) != 0) return emptyList()
            val lists = root.optJSONObject("data")?.optJSONArray("lists") ?: return emptyList()
            val out = mutableListOf<KuGouSong>()
            val seenIds = mutableSetOf<String>()

            fun collect(item: JSONObject) {
                val id = item.optString("ID")
                val hash = item.optString("FileHash")
                val title = item.optString("SongName")
                if (id.isNotBlank() && hash.isNotBlank() && title.isNotBlank() && seenIds.add(id)) {
                    val singersArr = item.optJSONArray("Singers")
                    val artist = buildList {
                        if (singersArr != null) {
                            for (j in 0 until singersArr.length()) {
                                val sObj = singersArr.optJSONObject(j) ?: continue
                                val name = sObj.optString("name").ifBlank { sObj.optString("Name") }
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }.joinToString("/")
                    val durationMs = item.optLong("Duration", 0L) * 1000L
                    out.add(KuGouSong(id, title, artist, durationMs, hash))
                }
                val grp = item.optJSONArray("Grp") ?: item.optJSONArray("group")
                if (grp != null) {
                    for (j in 0 until grp.length()) {
                        grp.optJSONObject(j)?.let { collect(it) }
                    }
                }
            }

            for (i in 0 until lists.length()) {
                lists.optJSONObject(i)?.let { collect(it) }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun fetchLyricsForSong(song: KuGouSong, enableBilingual: Boolean): LyricsResult? {
        val searchParams = signParams(
            customParams = mapOf(
                "album_audio_id" to song.id,
                "duration" to song.durationMs.toString(),
                "hash" to song.fileHash,
                "keyword" to "${song.artist} - ${song.title}",
                "lrctxt" to "1",
                "man" to "no"
            ),
            body = "",
            module = "Lyric"
        )
        val searchUrl = "https://lyrics.kugou.com/v1/search?" + buildQuery(searchParams)
        val searchRaw = LyricsEngine.httpGet(searchUrl, mapOf("User-Agent" to USER_AGENT)) ?: return null

        val (candId, accessKey) = runCatching {
            val candidates = JSONObject(searchRaw).optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val first = candidates.optJSONObject(0) ?: return null
            val id = first.optString("id")
            val key = first.optString("accesskey")
            if (id.isBlank() || key.isBlank()) return null
            id to key
        }.getOrNull() ?: return null

        val downloadParams = signParams(
            customParams = mapOf(
                "accesskey" to accessKey,
                "charset" to "utf8",
                "client" to "mobi",
                "fmt" to "krc",
                "id" to candId,
                "ver" to "1"
            ),
            body = "",
            module = "Lyric"
        )
        val downloadUrl = "https://lyrics.kugou.com/download?" + buildQuery(downloadParams)
        val dlRaw = LyricsEngine.httpGet(downloadUrl, mapOf("User-Agent" to USER_AGENT)) ?: return null

        return runCatching {
            val resp = JSONObject(dlRaw)
            val content = resp.optString("content")
            if (content.isBlank()) return null
            val contentType = resp.optInt("contenttype", 0)
            val lyricText = if (contentType == 2) {
                String(java.util.Base64.getMimeDecoder().decode(content), Charsets.UTF_8)
            } else {
                decryptKrc(content)
            }
            if (lyricText.isBlank()) return null

            val krcLines = parseKrc(lyricText, enableBilingual)
            val finalLines = if (krcLines.isNotEmpty()) krcLines else LyricsEngine.parseLrc(lyricText)
            if (finalLines.isEmpty()) return null

            LyricsResult(
                provider = "KuGou Music",
                isSynced = finalLines.any { it.startTimeMs > 0L },
                lines = finalLines
            )
        }.getOrNull()
    }

    internal fun decryptKrc(base64Content: String): String {
        val raw = runCatching { java.util.Base64.getMimeDecoder().decode(base64Content) }.getOrNull() ?: return ""
        if (raw.size <= 4) return ""
        val xored = ByteArray(raw.size - 4)
        for (i in xored.indices) {
            xored[i] = (raw[i + 4].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
        }
        return inflateToUtf8(xored)
    }

    private data class KrcLanguageExtras(
        val translations: List<String> = emptyList(),
        val romanizations: List<String> = emptyList()
    )

    internal fun parseKrc(krcText: String, enableBilingual: Boolean): List<LyricLine> {
        data class RawKrcLine(
            val startMs: Long,
            val durationMs: Long,
            val text: String,
            val syllables: List<LyricSyllable>
        )
        val tagOffset = LyricsEngine.parseOffsetTag(krcText)
        val krcWordRegex = Regex("<(\\d+),(\\d+),\\d+>([^<]*)")
        val rawLines = mutableListOf<RawKrcLine>()
        var langExtras = KrcLanguageExtras()

        krcText.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || !line.startsWith("[")) return@forEach

            val tagMatch = TAG_LINE_REGEX.matchEntire(line)
            if (tagMatch != null) {
                if (tagMatch.groupValues[1] == "language") {
                    langExtras = parseLanguageExtras(tagMatch.groupValues[2])
                }
                return@forEach
            }

            val lineMatch = KRC_LINE_REGEX.matchEntire(line) ?: return@forEach
            val rawStart = lineMatch.groupValues[1].toLongOrNull() ?: 0L
            val lineDur = lineMatch.groupValues[2].toLongOrNull() ?: 0L
            val content = lineMatch.groupValues[3]
            val syls = mutableListOf<LyricSyllable>()
            krcWordRegex.findAll(content).forEach { wm ->
                val relOffset = wm.groupValues[1].toLongOrNull() ?: 0L
                val wDur = (wm.groupValues[2].toLongOrNull() ?: 1L).coerceAtLeast(1L)
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    val wStart = (rawStart + relOffset - tagOffset).coerceAtLeast(0L)
                    syls.add(LyricSyllable(wStart, wDur, wText))
                }
            }
            val cleanText = content.replace(KRC_WORD_TAG_REGEX, "").trim()
            val effStart = (rawStart - tagOffset).coerceAtLeast(0L)
            rawLines.add(RawKrcLine(effStart, lineDur, cleanText, syls))
        }

        if (rawLines.isEmpty()) return emptyList()

        val result = mutableListOf<LyricLine>()
        for (i in rawLines.indices) {
            val item = rawLines[i]
            if (item.text.isBlank()) continue
            val trans = if (enableBilingual && i < langExtras.translations.size) {
                langExtras.translations[i].trim().takeIf { it != "//" && !it.equals(item.text, ignoreCase = true) }.orEmpty()
            } else {
                ""
            }
            val roma = if (enableBilingual && i < langExtras.romanizations.size) {
                langExtras.romanizations[i].trim().takeIf { it != "//" && !it.equals(item.text, ignoreCase = true) }.orEmpty()
            } else {
                ""
            }
            val secondary = trans.ifBlank { roma }
            val combined = if (secondary.isNotBlank()) "${item.text}\n$secondary" else item.text
            val endMs = if (item.durationMs > 0L) item.startMs + item.durationMs else 0L
            result.add(
                LyricLine(
                    startTimeMs = item.startMs,
                    words = combined,
                    endTimeMs = endMs,
                    syllables = item.syllables,
                    translation = trans,
                    romanization = roma
                )
            )
        }
        return result.sortedBy { it.startTimeMs }
    }

    private fun joinKrcPhoneticTokens(tokens: List<String>): String {
        val nonBlank = tokens.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonBlank.isEmpty()) return ""
        val sb = StringBuilder()
        for (tok in nonBlank) {
            if (sb.isNotEmpty()) {
                val prev = sb[sb.length - 1]
                val next = tok[0]
                val needsSpace = (prev.isLetterOrDigit() && prev.code < 128) || (next.isLetterOrDigit() && next.code < 128)
                if (needsSpace) sb.append(' ')
            }
            sb.append(tok)
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun parseLanguageExtras(base64Tag: String): KrcLanguageExtras {
        if (base64Tag.isBlank()) return KrcLanguageExtras()
        return runCatching {
            val jsonStr = String(java.util.Base64.getMimeDecoder().decode(base64Tag), Charsets.UTF_8)
            val contentArr = JSONObject(jsonStr).optJSONArray("content") ?: return@runCatching KrcLanguageExtras()
            var translations: List<String> = emptyList()
            var romanizations: List<String> = emptyList()

            for (i in 0 until contentArr.length()) {
                val item = contentArr.optJSONObject(i) ?: continue
                val type = item.optInt("type", -1)
                val lyricContent = item.optJSONArray("lyricContent") ?: continue
                when (type) {
                    1 -> if (translations.isEmpty()) {
                        val out = ArrayList<String>(lyricContent.length())
                        for (j in 0 until lyricContent.length()) {
                            val sub = lyricContent.optJSONArray(j)
                            val t = if (sub != null && sub.length() > 0) sub.optString(0).orEmpty() else ""
                            out.add(t)
                        }
                        translations = out
                    }
                    0 -> if (romanizations.isEmpty()) {
                        val out = ArrayList<String>(lyricContent.length())
                        for (j in 0 until lyricContent.length()) {
                            val sub = lyricContent.optJSONArray(j)
                            if (sub == null || sub.length() == 0) {
                                out.add("")
                            } else {
                                val tokens = ArrayList<String>(sub.length())
                                for (k in 0 until sub.length()) {
                                    tokens.add(sub.optString(k).orEmpty())
                                }
                                out.add(joinKrcPhoneticTokens(tokens))
                            }
                        }
                        romanizations = out
                    }
                }
            }
            KrcLanguageExtras(translations = translations, romanizations = romanizations)
        }.getOrDefault(KrcLanguageExtras())
    }

    private fun signParams(
        customParams: Map<String, String>,
        body: String,
        module: String
    ): Map<String, String> {
        val params = LinkedHashMap<String, String>()
        if (module == "Lyric") {
            params["appid"] = "3116"
            params["clientver"] = "11070"
        } else {
            params["userid"] = "0"
            params["appid"] = "3116"
            params["token"] = ""
            params["clienttime"] = (System.currentTimeMillis() / 1000L).toString()
            params["iscorrection"] = "1"
            params["uuid"] = "-"
            params["mid"] = DEVICE_MID
            params["dfid"] = "-"
            params["clientver"] = "11070"
            params["platform"] = "AndroidFilter"
        }
        params.putAll(customParams)
        val sortedStr = params.keys.sorted().joinToString("") { k -> "$k=${params[k]}" }
        params["signature"] = md5Hex(SALT + sortedStr + body + SALT)
        return params
    }

    private fun buildQuery(params: Map<String, String>): String {
        return params.keys.sorted().joinToString("&") { k ->
            val encK = URLEncoder.encode(k, "UTF-8").replace("+", "%20")
            val encV = URLEncoder.encode(params[k].orEmpty(), "UTF-8").replace("+", "%20")
            "$encK=$encV"
        }
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xff))
        }
        return sb.toString()
    }

    internal fun inflateToUtf8(compressed: ByteArray): String {
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val baos = ByteArrayOutputStream(compressed.size * 2)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    baos.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            baos.toString("UTF-8")
        } catch (_: Throwable) {
            ""
        } finally {
            inflater.end()
        }
    }
}
