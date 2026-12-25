package io.github.spotifylyricshook.lyrics

import io.github.spotifylyricshook.config.BilingualMode
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.SecondaryContentMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ParallelRacingAndRomaTest {

    private fun validLyrics(provider: String, text: String = "海阔天空") = LyricsResult(
        provider = provider,
        isSynced = true,
        lines = listOf(
            LyricLine(1000L, text),
            LyricLine(4000L, "原谅我这一生不羁放纵爱自由")
        )
    )

    @Test
    fun raceSources_highestPriorityHitsFast_returnsImmediatelyWithoutWaitingForSlowSources() {
        val t0 = System.currentTimeMillis()
        val trace = LyricsEngine.raceSourcesByPriority(
            active = listOf(LyricsSource.NETEASE, LyricsSource.QQ, LyricsSource.KUGOU),
            graceWindowMs = 300L,
            totalTimeoutMs = 2000L
        ) { src ->
            when (src) {
                LyricsSource.NETEASE -> {
                    Thread.sleep(30)
                    validLyrics("NetEase Cloud Music")
                }
                else -> {
                    Thread.sleep(800)
                    validLyrics(src.label)
                }
            }
        }
        val elapsed = System.currentTimeMillis() - t0
        assertNotNull(trace.result)
        assertEquals("NetEase Cloud Music", trace.result!!.provider)
        assertTrue("Highest priority should return fast without waiting for slow sources, took ${elapsed}ms", elapsed < 450L)
    }

    @Test
    fun raceSources_lowerPriorityHitsFirst_prefersHigherPriorityWithinGraceWindow() {
        val trace = LyricsEngine.raceSourcesByPriority(
            active = listOf(LyricsSource.NETEASE, LyricsSource.QQ),
            graceWindowMs = 350L,
            totalTimeoutMs = 2000L
        ) { src ->
            when (src) {
                LyricsSource.QQ -> {
                    Thread.sleep(20)
                    validLyrics("QQ Music")
                }
                LyricsSource.NETEASE -> {
                    Thread.sleep(140)
                    validLyrics("NetEase Cloud Music")
                }
                else -> null
            }
        }
        assertNotNull(trace.result)
        assertEquals("NetEase Cloud Music", trace.result!!.provider)
    }

    @Test
    fun raceSources_lowerPriorityHitsFirst_returnsAfterGraceWindowWhenHigherPriorityStalls() {
        val t0 = System.currentTimeMillis()
        val trace = LyricsEngine.raceSourcesByPriority(
            active = listOf(LyricsSource.NETEASE, LyricsSource.QQ),
            graceWindowMs = 150L,
            totalTimeoutMs = 2000L
        ) { src ->
            when (src) {
                LyricsSource.QQ -> {
                    Thread.sleep(20)
                    validLyrics("QQ Music")
                }
                LyricsSource.NETEASE -> {
                    Thread.sleep(1200)
                    validLyrics("NetEase Cloud Music")
                }
                else -> null
            }
        }
        val elapsed = System.currentTimeMillis() - t0
        assertNotNull(trace.result)
        assertEquals("QQ Music", trace.result!!.provider)
        assertTrue("Should return shortly after grace window, took ${elapsed}ms", elapsed < 600L)
    }

    @Test
    fun raceSources_exceptionInHigherPriorityDoesNotBlockLowerPriority() {
        val trace = LyricsEngine.raceSourcesByPriority(
            active = listOf(LyricsSource.NETEASE, LyricsSource.KUGOU),
            graceWindowMs = 200L,
            totalTimeoutMs = 1500L
        ) { src ->
            when (src) {
                LyricsSource.NETEASE -> error("simulated network error")
                LyricsSource.KUGOU -> validLyrics("KuGou Music")
                else -> null
            }
        }
        assertNotNull(trace.result)
        assertEquals("KuGou Music", trace.result!!.provider)
        assertEquals(2, trace.attempts.size)
        assertEquals(false, trace.attempts[0].hit)
        assertEquals(true, trace.attempts[1].hit)
    }

    @Test
    fun raceSources_allMissOrPlaceholder_returnsNullWithCompleteTrace() {
        val trace = LyricsEngine.raceSourcesByPriority(
            active = listOf(LyricsSource.NETEASE, LyricsSource.QQ),
            graceWindowMs = 100L,
            totalTimeoutMs = 1000L
        ) { src ->
            when (src) {
                LyricsSource.NETEASE -> LyricsResult("NetEase", true, listOf(LyricLine(0L, "纯音乐，请欣赏")))
                else -> null
            }
        }
        assertNull(trace.result)
        assertEquals(2, trace.attempts.size)
        assertTrue(trace.attempts.none { it.hit })
    }

    @Test
    fun kugouKrc_parsesCantoneseJyutpingType0AndTranslationType1() {
        val langJson = JSONObject().apply {
            put("content", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", 0)
                    put("lyricContent", JSONArray().apply {
                        put(JSONArray(listOf("jyun4", "loeng6", "ngo5")))
                        put(JSONArray(listOf("jin4", "ji4", "jau5", "jan4")))
                    })
                })
                put(JSONObject().apply {
                    put("type", 1)
                    put("lyricContent", JSONArray().apply {
                        put(JSONArray(listOf("原谅我这一生")))
                        put(JSONArray(listOf("")))
                    })
                })
            })
        }.toString()
        val langBase64 = Base64.getEncoder().encodeToString(langJson.toByteArray(Charsets.UTF_8))

        val krc = """
            [language:$langBase64]
            [1000,1500]<0,500,0>原<500,500,0>諒<1000,500,0>我
            [3000,1600]<0,400,0>仍<400,400,0>然<800,400,0>自<1200,400,0>由
        """.trimIndent()

        val lines = KuGouLyricsProvider.parseKrc(krc, enableBilingual = true)
        assertEquals(2, lines.size)
        assertEquals("jyun4 loeng6 ngo5", lines[0].romanization)
        assertEquals("原谅我这一生", lines[0].translation)
        assertEquals("原諒我\n原谅我这一生", lines[0].words)

        // 第二行没有翻译时自动回退粤拼作为副行
        assertEquals("jin4 ji4 jau5 jan4", lines[1].romanization)
        assertEquals("", lines[1].translation)
        assertEquals("仍然自由\njin4 ji4 jau5 jan4", lines[1].words)
    }

    @Test
    fun neteasePayload_parsesYrcWithTlyricAndRomalrc() {
        val payload = JSONObject().apply {
            put("yrc", JSONObject().put("lyric", "[1000,2000](1000,1000,0)夜に(2000,1000,0)駆ける"))
            put("tlyric", JSONObject().put("lyric", "[00:01.00]奔向夜晚"))
            put("romalrc", JSONObject().put("lyric", "[00:01.05]yo ru ni ka ke ru"))
        }.toString()

        val parsed = LyricsEngine.parseNetEaseLyricPayload(payload, enableSecondary = true)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.lines.size)
        val line = parsed.lines[0]
        assertEquals(2, line.syllables.size)
        assertEquals("奔向夜晚", line.translation)
        assertEquals("yo ru ni ka ke ru", line.romanization)
        assertEquals("夜に駆ける\n奔向夜晚", line.words)
    }

    @Test
    fun qqMerge_mergesBothTranslationAndCantoneseRoma() {
        val main = listOf(
            LyricLine(1000L, "海闊天空", 3000L),
            LyricLine(4000L, "Hello world", 6000L)
        )
        val trans = listOf(
            LyricLine(4050L, "你好世界")
        )
        val roma = listOf(
            LyricLine(1020L, "hoi2 fut3 tin1 hung1"),
            LyricLine(4020L, "he lo wo ld")
        )

        val merged = QqMusicLyricsProvider.mergeQqBilingual(main, trans, roma)
        // 第一行粤语歌无翻译 -> 自动使用粤拼
        assertEquals("hoi2 fut3 tin1 hung1", merged[0].romanization)
        assertEquals("海闊天空\nhoi2 fut3 tin1 hung1", merged[0].words)
        // 第二行同时携带翻译和罗马音
        assertEquals("你好世界", merged[1].translation)
        assertEquals("he lo wo ld", merged[1].romanization)
        assertEquals("Hello world\n你好世界", merged[1].words)
    }

    @Test
    fun displayPreferences_supportsCantoneseSmartFallbackRomaOnlyAndThreeLines() {
        val raw = LyricsResult(
            provider = "KuGou Music",
            isSynced = true,
            lines = listOf(
                LyricLine(
                    startTimeMs = 1000L,
                    words = "原諒我這一生",
                    translation = "",
                    romanization = "jyun4 loeng6 ngo5 ze2 jat1 sang1"
                ),
                LyricLine(
                    startTimeMs = 4000L,
                    words = "夜に駆ける",
                    translation = "奔向夜晚",
                    romanization = "yo ru ni ka ke ru"
                )
            )
        )

        // 1. SMART：粤语自动落粤拼 + 日语显示翻译 + 繁转简
        val smart = LyricsEngine.applyDisplayPreferences(
            raw,
            HookConfig(
                bilingualMode = BilingualMode.ORIGINAL_FIRST,
                secondaryMode = SecondaryContentMode.SMART,
                convertToSimplified = true
            )
        )
        assertEquals("原谅我这一生\njyun4 loeng6 ngo5 ze2 jat1 sang1", smart.lines[0].words)
        assertEquals("夜に駆ける\n奔向夜晚", smart.lines[1].words)

        // 2. ROMANIZATION_ONLY：统一显示粤拼/罗马音
        val romaOnly = LyricsEngine.applyDisplayPreferences(
            raw,
            HookConfig(
                bilingualMode = BilingualMode.ORIGINAL_FIRST,
                secondaryMode = SecondaryContentMode.ROMANIZATION_ONLY,
                convertToSimplified = true
            )
        )
        assertEquals("原谅我这一生\njyun4 loeng6 ngo5 ze2 jat1 sang1", romaOnly.lines[0].words)
        assertEquals("夜に駆ける\nyo ru ni ka ke ru", romaOnly.lines[1].words)

        // 3. BOTH：原文 + 音译 + 翻译三行全显
        val both = LyricsEngine.applyDisplayPreferences(
            raw,
            HookConfig(
                bilingualMode = BilingualMode.ORIGINAL_FIRST,
                secondaryMode = SecondaryContentMode.BOTH,
                convertToSimplified = true
            )
        )
        assertEquals("夜に駆ける\nyo ru ni ka ke ru\n奔向夜晚", both.lines[1].words)
    }

    @Test
    fun cleanTrackTitleForSearch_stripsSpotifyRemasterAndFeatNoise() {
        assertEquals("海阔天空", LyricsEngine.cleanTrackTitleForSearch("海闊天空 - 2011 Remastered"))
        assertEquals("Yellow", LyricsEngine.cleanTrackTitleForSearch("Yellow (Remastered 2020)"))
        assertEquals("Stay", LyricsEngine.cleanTrackTitleForSearch("Stay (feat. Justin Bieber)"))
        assertEquals("说了再见", LyricsEngine.cleanTrackTitleForSearch("說了再見 [Official Audio]"))
    }
}
