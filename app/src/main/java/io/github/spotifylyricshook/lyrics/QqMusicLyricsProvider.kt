package io.github.spotifylyricshook.lyrics

import io.github.spotifylyricshook.config.LyricsSource
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs

/**
 * QQ 音乐歌词接口（同步自 Replica0110/Lyrico-Plugins qq 插件）：
 * - 多路线搜索回退（zzc 签名 musics.fcg -> client_search_cp -> shu6 desktop -> web search）并记忆可用路线
 * - musicu.fcg GetPlayLyricInfo 获取 QRC 加密歌词与双语翻译
 * - 内置 QQ 定制 3DES-EDE + zlib 解密与 XML/QRC/LRC 解析
 */
object QqMusicLyricsProvider {

    private const val QQ_MUSICU_API_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private const val QQ_MUSICS_API_URL = "https://u.y.qq.com/cgi-bin/musics.fcg"
    private const val QQ_MUSICU_DESKTOP_URL = "https://shu6.y.qq.com/cgi-bin/musicu.fcg"
    private const val QQ_CLIENT_SEARCH_URL = "https://shc.y.qq.com/soso/fcgi-bin/client_search_cp"
    private const val QQ_WEB_SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"

    private const val QRC_KEY = "!@#)(*$%123ZXC!@!@#)(NHL"
    private val ZZC_PART_1_INDEXES = intArrayOf(23, 14, 6, 36, 16, 40, 7, 19)
    private val ZZC_PART_2_INDEXES = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
    private val ZZC_SCRAMBLE_VALUES = intArrayOf(
        89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
        186, 123, 120, 64, 242, 133, 143, 161, 121, 179
    )

    private val SBOX = arrayOf(
        intArrayOf(14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13),
        intArrayOf(15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,15,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9),
        intArrayOf(10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12),
        intArrayOf(7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,10,13,8,9,4,5,11,12,7,2,14),
        intArrayOf(2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3),
        intArrayOf(12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13),
        intArrayOf(4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12),
        intArrayOf(13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11)
    )

    private val XML_LYRIC_REGEX = Regex("<Lyric_1 LyricType=\"1\" LyricContent=\"([\\s\\S]*?)\"/>")
    private val TAG_LINE_REGEX = Regex("^\\[(\\w+):([^\\]]*)]$")
    private val QRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val QRC_WORD_TIMING_REGEX = Regex("\\(\\d+,\\d+\\)")
    private val XML_NUM_ENTITY_REGEX = Regex("&#(\\d+);")

    private const val ROUTE_TTL_MS = 10 * 60 * 1000L
    @Volatile private var preferredRoute: String? = null
    @Volatile private var preferredRouteUntil: Long = 0L

    private data class QqSong(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long
    )

    fun searchCandidates(keyword: String, pageSize: Int = 8): List<SearchCandidate> {
        val q = LyricsEngine.toSimplifiedChinese(keyword).trim()
        if (q.isBlank()) return emptyList()
        return searchSongs(q, pageSize).map { s ->
            SearchCandidate(
                source = LyricsSource.QQ,
                id = s.id.toString(),
                title = s.title,
                artist = s.artist,
                album = s.album,
                durationMs = s.durationMs
            )
        }
    }

    fun fetchCandidate(candidate: SearchCandidate, enableBilingual: Boolean): LyricsResult? {
        val id = candidate.id.toLongOrNull() ?: return null
        return fetchLyricsForSong(
            QqSong(id, candidate.title, candidate.artist, candidate.album, candidate.durationMs),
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

    private fun searchSongs(keyword: String, pageSize: Int): List<QqSong> {
        val baseOrder = listOf("desktop-signed", "client", "desktop-shu6", "web")
        val now = System.currentTimeMillis()
        val cached = preferredRoute?.takeIf { preferredRouteUntil > now }
        val order = if (cached != null && cached in baseOrder) {
            listOf(cached) + baseOrder.filter { it != cached }
        } else {
            baseOrder
        }

        for (route in order) {
            val songs = runCatching {
                when (route) {
                    "desktop-signed" -> searchDesktopSigned(keyword, pageSize)
                    "client" -> searchClient(keyword, pageSize)
                    "desktop-shu6" -> searchDesktopShu6(keyword, pageSize)
                    "web" -> searchWeb(keyword, pageSize)
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())

            if (songs.isNotEmpty()) {
                preferredRoute = route
                preferredRouteUntil = System.currentTimeMillis() + ROUTE_TTL_MS
                return songs
            }
        }
        return emptyList()
    }

    private fun searchDesktopSigned(keyword: String, pageSize: Int): List<QqSong> {
        val body = buildDesktopSearchBody(keyword, pageSize)
        val url = "$QQ_MUSICS_API_URL?sign=${zzcSign(body)}"
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://y.qq.com/"
        )
        // u.y.qq.com 部分节点偶发返回 req_0.code=2001，重试一次
        for (attempt in 0..1) {
            val raw = LyricsEngine.httpPostJson(url, body, headers) ?: return emptyList()
            val root = JSONObject(raw)
            val songs = extractMusicuSongs(root)
            if (songs.isNotEmpty()) return songs
            val reqCode = root.optJSONObject("req_0")?.optInt("code", 0) ?: 0
            if (reqCode != 2001) return emptyList()
        }
        return emptyList()
    }

    private fun searchDesktopShu6(keyword: String, pageSize: Int): List<QqSong> {
        val body = buildDesktopSearchBody(keyword, pageSize)
        val raw = LyricsEngine.httpPostJson(
            QQ_MUSICU_DESKTOP_URL,
            body,
            mapOf("User-Agent" to "Mozilla/5.0")
        ) ?: return emptyList()
        return extractMusicuSongs(JSONObject(raw))
    }

    private fun searchClient(keyword: String, pageSize: Int): List<QqSong> {
        val encoded = URLEncoder.encode(keyword, "UTF-8").replace("+", "%20")
        val url = "$QQ_CLIENT_SEARCH_URL?format=json&aggr=1&cr=1&new_json=1&w=$encoded&n=$pageSize&p=1"
        val raw = LyricsEngine.httpGet(
            url,
            mapOf(
                "User-Agent" to "Mozilla/5.0",
                "Referer" to "https://y.qq.com/"
            )
        ) ?: return emptyList()
        val list = JSONObject(raw).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()
        return parseStandardSongArray(list)
    }

    private fun searchWeb(keyword: String, pageSize: Int): List<QqSong> {
        val encoded = URLEncoder.encode(keyword, "UTF-8").replace("+", "%20")
        val url = "$QQ_WEB_SEARCH_URL?format=json&aggr=1&w=$encoded&n=$pageSize&p=1"
        val raw = LyricsEngine.httpGet(
            url,
            mapOf(
                "User-Agent" to "Mozilla/5.0",
                "Referer" to "https://y.qq.com/"
            )
        ) ?: return emptyList()
        val list = JSONObject(raw).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()
        val out = mutableListOf<QqSong>()
        val seen = mutableSetOf<Long>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val id = item.optLong("songid", 0L)
            val title = item.optString("songname")
            if (id <= 0L || title.isBlank() || !seen.add(id)) continue
            val singersArr = item.optJSONArray("singer")
            val artist = buildList {
                if (singersArr != null) {
                    for (j in 0 until singersArr.length()) {
                        val n = singersArr.optJSONObject(j)?.optString("name").orEmpty()
                        if (n.isNotBlank()) add(n)
                    }
                }
            }.joinToString("/")
            val album = item.optString("albumname")
            val durMs = item.optLong("interval", 0L) * 1000L
            out.add(QqSong(id, title, artist, album, durMs))
        }
        return out
    }

    private fun buildDesktopSearchBody(keyword: String, pageSize: Int): String {
        val comm = JSONObject().apply {
            put("ct", "19")
            put("cv", "1873")
            put("uin", "0")
            put("tmeAppID", "qqmusic")
        }
        val param = JSONObject().apply {
            put("grp", 1)
            put("num_per_page", pageSize)
            put("page_num", 1)
            put("query", keyword)
            put("search_type", 0)
        }
        val req0 = JSONObject().apply {
            put("method", "DoSearchForQQMusicDesktop")
            put("module", "music.search.SearchCgiService")
            put("param", param)
        }
        return JSONObject().apply {
            put("comm", comm)
            put("req_0", req0)
        }.toString()
    }

    private fun extractMusicuSongs(root: JSONObject): List<QqSong> {
        val body = root.optJSONObject("req_0")?.optJSONObject("data")?.optJSONObject("body")
            ?: return emptyList()
        val arr = body.optJSONArray("item_song")
            ?: body.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()
        return parseStandardSongArray(arr)
    }

    private fun parseStandardSongArray(arr: org.json.JSONArray): List<QqSong> {
        val out = mutableListOf<QqSong>()
        val seen = mutableSetOf<Long>()

        fun collect(item: JSONObject) {
            val id = item.optLong("id", 0L)
            val title = item.optString("title")
            if (id > 0L && title.isNotBlank() && seen.add(id)) {
                val singersArr = item.optJSONArray("singer")
                val artist = buildList {
                    if (singersArr != null) {
                        for (j in 0 until singersArr.length()) {
                            val n = singersArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.joinToString("/")
                val album = item.optJSONObject("album")?.optString("name").orEmpty()
                val durMs = item.optLong("interval", 0L) * 1000L
                out.add(QqSong(id, title, artist, album, durMs))
            }
            val grp = item.optJSONArray("grp")
            if (grp != null) {
                for (j in 0 until grp.length()) {
                    grp.optJSONObject(j)?.let { collect(it) }
                }
            }
        }

        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { collect(it) }
        }
        return out
    }

    private fun fetchLyricsForSong(song: QqSong, enableBilingual: Boolean): LyricsResult? {
        val comm = JSONObject().apply {
            put("ct", "11")
            put("cv", "1003006")
            put("v", "1003006")
            put("os_ver", "15")
            put("phonetype", "24122RKC7C")
            put("tmeAppID", "qqmusiclight")
            put("nettype", "NETWORK_WIFI")
        }
        val param = JSONObject().apply {
            put("songID", song.id)
            put("songName", base64EncodeUtf8(song.title))
            put("albumName", base64EncodeUtf8(song.album))
            put("singerName", base64EncodeUtf8(song.artist))
            put("crypt", 1)
            put("qrc", 1)
            put("trans", 1)
            put("roma", 1)
            put("cv", 2111)
            put("ct", 19)
            put("lrc_t", 0)
            put("qrc_t", 0)
            put("roma_t", 0)
            put("trans_t", 0)
            put("type", 0)
            put("interval", (song.durationMs / 1000L).toInt())
        }
        val req0 = JSONObject().apply {
            put("method", "GetPlayLyricInfo")
            put("module", "music.musichallSong.PlayLyricInfo")
            put("param", param)
        }
        val body = JSONObject().apply {
            put("comm", comm)
            put("req_0", req0)
        }.toString()

        val raw = LyricsEngine.httpPostJson(
            QQ_MUSICU_API_URL,
            body,
            mapOf("User-Agent" to "Mozilla/5.0")
        ) ?: return null

        return runCatching {
            val data = JSONObject(raw).optJSONObject("req_0")?.optJSONObject("data") ?: return null
            val rawLyric = data.optString("lyric")
            val rawTrans = data.optString("trans")
            val rawRoma = data.optString("roma")
            if (rawLyric.isBlank()) return null

            val decodedLyric = decodeQqLyricPayload(rawLyric)
            val mainLines = parseQqLyrics(decodedLyric)
            if (mainLines.isEmpty()) return null

            val finalLines = if (enableBilingual && (rawTrans.isNotBlank() || rawRoma.isNotBlank())) {
                val transLines = if (rawTrans.isNotBlank()) {
                    parseQqLyrics(decodeQqLyricPayload(rawTrans))
                } else {
                    emptyList()
                }
                val romaLines = if (rawRoma.isNotBlank()) {
                    parseQqLyrics(decodeQqLyricPayload(rawRoma))
                } else {
                    emptyList()
                }
                if (transLines.isNotEmpty() || romaLines.isNotEmpty()) {
                    mergeQqBilingual(mainLines, transLines, romaLines)
                } else {
                    mainLines
                }
            } else {
                mainLines
            }

            LyricsResult(
                provider = "QQ Music",
                isSynced = finalLines.any { it.startTimeMs > 0L },
                lines = finalLines
            )
        }.getOrNull()
    }

    internal fun zzcSign(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(String.format("%02X", b.toInt() and 0xff))
        }
        val hexStr = hex.toString()

        val part1 = StringBuilder()
        for (idx in ZZC_PART_1_INDEXES) {
            if (idx < hexStr.length) part1.append(hexStr[idx])
        }
        val part2 = StringBuilder()
        for (idx in ZZC_PART_2_INDEXES) {
            if (idx < hexStr.length) part2.append(hexStr[idx])
        }
        val part3Bytes = ByteArray(20)
        for (i in 0 until 20) {
            part3Bytes[i] = ((digest[i].toInt() and 0xff) xor ZZC_SCRAMBLE_VALUES[i]).toByte()
        }
        val part3 = java.util.Base64.getEncoder().encodeToString(part3Bytes)
            .replace("/", "")
            .replace("+", "")
            .replace("=", "")

        return ("zzc$part1$part3$part2").lowercase()
    }

    private fun decodeQqLyricPayload(raw: String): String {
        val decrypted = decryptQrc(raw)
        if (decrypted.isNotBlank()) return decrypted
        return runCatching {
            String(java.util.Base64.getMimeDecoder().decode(raw), Charsets.UTF_8)
        }.getOrDefault(raw)
    }

    internal fun decryptQrc(rawHexString: String): String {
        val bytes = hexToBytes(rawHexString)
        if (bytes.isEmpty() || bytes.size % 8 != 0) return ""
        val decrypted = tripleDesDecrypt(bytes)
        return KuGouLyricsProvider.inflateToUtf8(decrypted)
    }

    private fun parseQqLyrics(text: String): List<LyricLine> {
        val qrc = parseQrcFormat(text)
        return if (qrc.isNotEmpty()) qrc else LyricsEngine.parseLrc(text)
    }

    internal fun parseQrcFormat(text: String): List<LyricLine> {
        if (text.isBlank()) return emptyList()
        var content = text
        val xmlMatch = XML_LYRIC_REGEX.find(content)
        if (xmlMatch != null) {
            content = decodeXmlEntities(xmlMatch.groupValues[1])
        }

        val tagOffset = LyricsEngine.parseOffsetTag(content)
        val wordPairRegex = Regex("([^(]*?)\\((\\d+),(\\d+)\\)")
        val result = mutableListOf<LyricLine>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (TAG_LINE_REGEX.matches(line)) return@forEach
            val m = QRC_LINE_REGEX.matchEntire(line) ?: return@forEach
            val startMs = ((m.groupValues[1].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
            val lineDur = m.groupValues[2].toLongOrNull() ?: 0L
            val body = m.groupValues[3]
            val syls = mutableListOf<LyricSyllable>()
            wordPairRegex.findAll(body).forEach { wm ->
                val wText = wm.groupValues[1]
                val wStart = ((wm.groupValues[2].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
                val wDur = (wm.groupValues[3].toLongOrNull() ?: 1L).coerceAtLeast(1L)
                if (wText.isNotEmpty()) {
                    syls.add(LyricSyllable(wStart, wDur, wText))
                }
            }
            val words = body.replace(QRC_WORD_TIMING_REGEX, "").trim()
            if (words.isNotEmpty()) {
                val endMs = if (lineDur > 0L) startMs + lineDur else 0L
                result.add(LyricLine(startMs, words, endMs, syls))
            }
        }
        return result.sortedBy { it.startTimeMs }
    }

    internal fun mergeQqBilingual(
        main: List<LyricLine>,
        trans: List<LyricLine>,
        roma: List<LyricLine> = emptyList()
    ): List<LyricLine> {
        val sortedTrans = trans.sortedBy { it.startTimeMs }
        val sortedRoma = roma.sortedBy { it.startTimeMs }
        var transIdx = 0
        var romaIdx = 0
        val out = ArrayList<LyricLine>(main.size)

        for (i in main.indices) {
            val orig = main[i]
            val winStart = orig.startTimeMs
            val winEnd = if (i < main.size - 1) main[i + 1].startTimeMs else Long.MAX_VALUE

            var matchedTrans = ""
            while (transIdx < sortedTrans.size) {
                val t = sortedTrans[transIdx]
                if (t.startTimeMs < winStart - 500L) {
                    transIdx++
                    continue
                }
                if (t.startTimeMs >= winEnd) break
                matchedTrans = t.words.trim()
                transIdx++
                break
            }

            var matchedRoma = ""
            while (romaIdx < sortedRoma.size) {
                val r = sortedRoma[romaIdx]
                if (r.startTimeMs < winStart - 500L) {
                    romaIdx++
                    continue
                }
                if (r.startTimeMs >= winEnd) break
                matchedRoma = r.words.trim()
                romaIdx++
                break
            }

            val cleanTrans = matchedTrans.takeIf { it.isNotBlank() && it != "//" && !it.equals(orig.words, ignoreCase = true) }.orEmpty()
            val cleanRoma = matchedRoma.takeIf { it.isNotBlank() && it != "//" && !it.equals(orig.words, ignoreCase = true) }.orEmpty()
            val secondary = cleanTrans.ifBlank { cleanRoma }
            val mergedWords = if (secondary.isNotBlank()) "${orig.words}\n$secondary" else orig.words
            out.add(
                orig.copy(
                    words = mergedWords,
                    translation = cleanTrans,
                    romanization = cleanRoma
                )
            )
        }
        return out
    }

    private fun decodeXmlEntities(text: String): String {
        val basic = text
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        return XML_NUM_ENTITY_REGEX.replace(basic) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null) code.toChar().toString() else m.value
        }
    }

    private fun base64EncodeUtf8(s: String): String =
        java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    private fun hexToBytes(hex: String): ByteArray {
        val sb = StringBuilder(hex.length)
        for (ch in hex) {
            if (ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F') {
                sb.append(ch)
            }
        }
        val len = sb.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            val hi = Character.digit(sb[i * 2], 16)
            val lo = Character.digit(sb[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    // =========================================================================
    // QQ QRC 定制 3DES-EDE 解密实现（精确对齐 Replica0110/Lyrico-Plugins qq/source.js）
    // =========================================================================

    private fun bitnum(bytes: IntArray, b: Int, c: Int): Int {
        val byteIndex = (b / 32) * 4 + 3 - ((b % 32) / 8)
        if (byteIndex >= bytes.size) return 0
        return ((bytes[byteIndex] ushr (7 - (b % 8))) and 1) shl c
    }

    private fun bitnumIntr(value: Int, b: Int, c: Int): Int =
        ((value ushr (31 - b)) and 1) shl c

    private fun bitnumIntl(value: Int, b: Int, c: Int): Int =
        ((value shl b) and 0x80000000.toInt()) ushr c

    private fun sboxBit(value: Int): Int =
        (value and 32) or ((value and 31) ushr 1) or ((value and 1) shl 4)

    private fun initialPermutation(input: IntArray): IntArray {
        val s0 =
            bitnum(input,57,31) or bitnum(input,49,30) or bitnum(input,41,29) or bitnum(input,33,28) or
            bitnum(input,25,27) or bitnum(input,17,26) or bitnum(input,9,25) or bitnum(input,1,24) or
            bitnum(input,59,23) or bitnum(input,51,22) or bitnum(input,43,21) or bitnum(input,35,20) or
            bitnum(input,27,19) or bitnum(input,19,18) or bitnum(input,11,17) or bitnum(input,3,16) or
            bitnum(input,61,15) or bitnum(input,53,14) or bitnum(input,45,13) or bitnum(input,37,12) or
            bitnum(input,29,11) or bitnum(input,21,10) or bitnum(input,13,9) or bitnum(input,5,8) or
            bitnum(input,63,7) or bitnum(input,55,6) or bitnum(input,47,5) or bitnum(input,39,4) or
            bitnum(input,31,3) or bitnum(input,23,2) or bitnum(input,15,1) or bitnum(input,7,0)
        val s1 =
            bitnum(input,56,31) or bitnum(input,48,30) or bitnum(input,40,29) or bitnum(input,32,28) or
            bitnum(input,24,27) or bitnum(input,16,26) or bitnum(input,8,25) or bitnum(input,0,24) or
            bitnum(input,58,23) or bitnum(input,50,22) or bitnum(input,42,21) or bitnum(input,34,20) or
            bitnum(input,26,19) or bitnum(input,18,18) or bitnum(input,10,17) or bitnum(input,2,16) or
            bitnum(input,60,15) or bitnum(input,52,14) or bitnum(input,44,13) or bitnum(input,36,12) or
            bitnum(input,28,11) or bitnum(input,20,10) or bitnum(input,12,9) or bitnum(input,4,8) or
            bitnum(input,62,7) or bitnum(input,54,6) or bitnum(input,46,5) or bitnum(input,38,4) or
            bitnum(input,30,3) or bitnum(input,22,2) or bitnum(input,14,1) or bitnum(input,6,0)
        return intArrayOf(s0, s1)
    }

    private fun inversePermutation(s0: Int, s1: Int): IntArray = intArrayOf(
        (bitnumIntr(s1,4,7) or bitnumIntr(s0,4,6) or bitnumIntr(s1,12,5) or bitnumIntr(s0,12,4) or bitnumIntr(s1,20,3) or bitnumIntr(s0,20,2) or bitnumIntr(s1,28,1) or bitnumIntr(s0,28,0)) and 0xff,
        (bitnumIntr(s1,5,7) or bitnumIntr(s0,5,6) or bitnumIntr(s1,13,5) or bitnumIntr(s0,13,4) or bitnumIntr(s1,21,3) or bitnumIntr(s0,21,2) or bitnumIntr(s1,29,1) or bitnumIntr(s0,29,0)) and 0xff,
        (bitnumIntr(s1,6,7) or bitnumIntr(s0,6,6) or bitnumIntr(s1,14,5) or bitnumIntr(s0,14,4) or bitnumIntr(s1,22,3) or bitnumIntr(s0,22,2) or bitnumIntr(s1,30,1) or bitnumIntr(s0,30,0)) and 0xff,
        (bitnumIntr(s1,7,7) or bitnumIntr(s0,7,6) or bitnumIntr(s1,15,5) or bitnumIntr(s0,15,4) or bitnumIntr(s1,23,3) or bitnumIntr(s0,23,2) or bitnumIntr(s1,31,1) or bitnumIntr(s0,31,0)) and 0xff,
        (bitnumIntr(s1,0,7) or bitnumIntr(s0,0,6) or bitnumIntr(s1,8,5) or bitnumIntr(s0,8,4) or bitnumIntr(s1,16,3) or bitnumIntr(s0,16,2) or bitnumIntr(s1,24,1) or bitnumIntr(s0,24,0)) and 0xff,
        (bitnumIntr(s1,1,7) or bitnumIntr(s0,1,6) or bitnumIntr(s1,9,5) or bitnumIntr(s0,9,4) or bitnumIntr(s1,17,3) or bitnumIntr(s0,17,2) or bitnumIntr(s1,25,1) or bitnumIntr(s0,25,0)) and 0xff,
        (bitnumIntr(s1,2,7) or bitnumIntr(s0,2,6) or bitnumIntr(s1,10,5) or bitnumIntr(s0,10,4) or bitnumIntr(s1,18,3) or bitnumIntr(s0,18,2) or bitnumIntr(s1,26,1) or bitnumIntr(s0,26,0)) and 0xff,
        (bitnumIntr(s1,3,7) or bitnumIntr(s0,3,6) or bitnumIntr(s1,11,5) or bitnumIntr(s0,11,4) or bitnumIntr(s1,19,3) or bitnumIntr(s0,19,2) or bitnumIntr(s1,27,1) or bitnumIntr(s0,27,0)) and 0xff
    )

    private fun desF(state: Int, key: IntArray): Int {
        val t1 = bitnumIntl(state,31,0) or ((state and 0xf0000000.toInt()) ushr 1) or
            bitnumIntl(state,4,5) or bitnumIntl(state,3,6) or ((state and 0x0f000000) ushr 3) or
            bitnumIntl(state,8,11) or bitnumIntl(state,7,12) or ((state and 0x00f00000) ushr 5) or
            bitnumIntl(state,12,17) or bitnumIntl(state,11,18) or ((state and 0x000f0000) ushr 7) or
            bitnumIntl(state,16,23)
        val t2 = bitnumIntl(state,15,0) or ((state and 0x0000f000) shl 15) or
            bitnumIntl(state,20,5) or bitnumIntl(state,19,6) or ((state and 0x00000f00) shl 13) or
            bitnumIntl(state,24,11) or bitnumIntl(state,23,12) or ((state and 0x000000f0) shl 11) or
            bitnumIntl(state,28,17) or bitnumIntl(state,27,18) or ((state and 0x0000000f) shl 9) or
            bitnumIntl(state,0,23)

        val l0 = ((t1 ushr 24) and 255) xor key[0]
        val l1 = ((t1 ushr 16) and 255) xor key[1]
        val l2 = ((t1 ushr 8) and 255) xor key[2]
        val l3 = ((t2 ushr 24) and 255) xor key[3]
        val l4 = ((t2 ushr 16) and 255) xor key[4]
        val l5 = ((t2 ushr 8) and 255) xor key[5]

        val r = (SBOX[0][sboxBit(l0 ushr 2)] shl 28) or
            (SBOX[1][sboxBit(((l0 and 3) shl 4) or (l1 ushr 4))] shl 24) or
            (SBOX[2][sboxBit(((l1 and 15) shl 2) or (l2 ushr 6))] shl 20) or
            (SBOX[3][sboxBit(l2 and 63)] shl 16) or
            (SBOX[4][sboxBit(l3 ushr 2)] shl 12) or
            (SBOX[5][sboxBit(((l3 and 3) shl 4) or (l4 ushr 4))] shl 8) or
            (SBOX[6][sboxBit(((l4 and 15) shl 2) or (l5 ushr 6))] shl 4) or
            SBOX[7][sboxBit(l5 and 63)]

        return bitnumIntl(r,15,0) or bitnumIntl(r,6,1) or bitnumIntl(r,19,2) or bitnumIntl(r,20,3) or
            bitnumIntl(r,28,4) or bitnumIntl(r,11,5) or bitnumIntl(r,27,6) or bitnumIntl(r,16,7) or
            bitnumIntl(r,0,8) or bitnumIntl(r,14,9) or bitnumIntl(r,22,10) or bitnumIntl(r,25,11) or
            bitnumIntl(r,4,12) or bitnumIntl(r,17,13) or bitnumIntl(r,30,14) or bitnumIntl(r,9,15) or
            bitnumIntl(r,1,16) or bitnumIntl(r,7,17) or bitnumIntl(r,23,18) or bitnumIntl(r,13,19) or
            bitnumIntl(r,31,20) or bitnumIntl(r,26,21) or bitnumIntl(r,2,22) or bitnumIntl(r,8,23) or
            bitnumIntl(r,18,24) or bitnumIntl(r,12,25) or bitnumIntl(r,29,26) or bitnumIntl(r,5,27) or
            bitnumIntl(r,21,28) or bitnumIntl(r,10,29) or bitnumIntl(r,3,30) or bitnumIntl(r,24,31)
    }

    private fun keySchedule(key: IntArray, decrypt: Boolean): Array<IntArray> {
        val schedule = Array(16) { IntArray(6) }
        val shifts = intArrayOf(1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1)
        val pc = intArrayOf(56,48,40,32,24,16,8,0,57,49,41,33,25,17,9,1,58,50,42,34,26,18,10,2,59,51,43,35)
        val pd = intArrayOf(62,54,46,38,30,22,14,6,61,53,45,37,29,21,13,5,60,52,44,36,28,20,12,4,27,19,11,3)
        val kc = intArrayOf(13,16,10,23,0,4,2,27,14,5,20,9,22,18,11,3,25,7,15,6,26,19,12,1,40,51,30,36,46,54,29,39,50,44,32,47,43,48,38,55,33,52,45,41,49,35,28,31)

        var c = 0
        var d = 0
        for (i in 0 until 28) {
            c += bitnum(key, pc[i], 31 - i)
            d += bitnum(key, pd[i], 31 - i)
        }
        for (i in 0 until 16) {
            c = ((c shl shifts[i]) or (c ushr (28 - shifts[i]))) and 0xfffffff0.toInt()
            d = ((d shl shifts[i]) or (d ushr (28 - shifts[i]))) and 0xfffffff0.toInt()
            val idx = if (decrypt) 15 - i else i
            for (j in 0 until 24) {
                schedule[idx][j / 8] = schedule[idx][j / 8] or bitnumIntr(c, kc[j], 7 - (j % 8))
            }
            for (j in 24 until 48) {
                schedule[idx][j / 8] = schedule[idx][j / 8] or bitnumIntr(d, kc[j] - 27, 7 - (j % 8))
            }
        }
        return schedule
    }

    private fun cryptBlock(input: IntArray, schedule: Array<IntArray>): IntArray {
        val ip = initialPermutation(input)
        var s0 = ip[0]
        var s1 = ip[1]
        for (i in 0 until 15) {
            val prev = s1
            s1 = desF(s1, schedule[i]) xor s0
            s0 = prev
        }
        s0 = desF(s1, schedule[15]) xor s0
        return inversePermutation(s0, s1)
    }

    private val qrcSchedules: Array<Array<IntArray>> by lazy {
        val key = IntArray(QRC_KEY.length) { QRC_KEY[it].code and 0xff }
        arrayOf(
            keySchedule(key.copyOfRange(16, 24), true),
            keySchedule(key.copyOfRange(8, 16), false),
            keySchedule(key.copyOfRange(0, 8), true)
        )
    }

    private fun tripleDesDecrypt(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size)
        var offset = 0
        while (offset + 8 <= bytes.size) {
            var block = IntArray(8) { bytes[offset + it].toInt() and 0xff }
            for (k in 0 until 3) {
                block = cryptBlock(block, qrcSchedules[k])
            }
            for (j in 0 until 8) {
                out[offset + j] = block[j].toByte()
            }
            offset += 8
        }
        return out
    }
}
