package io.github.spotifylyricshook.xposed

import io.github.spotifylyricshook.config.BilingualMode
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.SecondaryContentMode
import io.github.spotifylyricshook.lyrics.LyricLine
import io.github.spotifylyricshook.lyrics.LyricSyllable
import io.github.spotifylyricshook.lyrics.LyricsEngine
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyriconBridgeTest {

    private val mixedSample = LyricsResult(
        provider = "KuGou Music",
        isSynced = true,
        lines = listOf(
            // 粤语行：仅粤拼无翻译
            LyricLine(
                startTimeMs = 1000L,
                words = "原諒我這一生",
                endTimeMs = 3000L,
                syllables = listOf(
                    LyricSyllable(1000L, 1000L, "原諒"),
                    LyricSyllable(2000L, 1000L, "我這一生")
                ),
                translation = "",
                romanization = "jyun4 loeng6 ngo5 ze2 jat1 sang1"
            ),
            // 日语行：同时具备翻译和罗马音
            LyricLine(
                startTimeMs = 4000L,
                words = "夜に駆ける",
                endTimeMs = 6500L,
                syllables = listOf(
                    LyricSyllable(4000L, 1000L, "夜に"),
                    LyricSyllable(5000L, 1500L, "駆ける")
                ),
                translation = "奔向夜晚",
                romanization = "yo ru ni ka ke ru"
            )
        )
    )

    @Test
    fun smartMode_cantoneseUsesRomaAndJapaneseUsesTranslationOnly() {
        val cfg = HookConfig(
            bilingualMode = BilingualMode.ORIGINAL_FIRST,
            secondaryMode = SecondaryContentMode.SMART,
            convertToSimplified = true
        )
        val processed = LyricsEngine.applyDisplayPreferences(mixedSample, cfg)
        val built = LyriconBridge.buildRichLyricLines(processed, 10_000L, cfg)

        assertTrue(built.hasTranslation)
        assertTrue(built.hasRoma)
        assertEquals(2, built.lines.size)

        // 粤语行：主行简体 + 逐字 + roma 粤拼
        val cantonese = built.lines[0]
        assertEquals("原谅我这一生", cantonese.text)
        assertNull(cantonese.translation)
        assertEquals("jyun4 loeng6 ngo5 ze2 jat1 sang1", cantonese.roma)
        assertEquals(2, cantonese.words?.size)
        assertEquals("原谅", cantonese.words?.get(0)?.text)

        // 日语行：SMART 下有翻译时只推 translation，不重复推 roma
        val japanese = built.lines[1]
        assertEquals("夜に駆ける", japanese.text)
        assertEquals("奔向夜晚", japanese.translation)
        assertNull(japanese.roma)
        assertEquals(2, japanese.words?.size)
    }

    @Test
    fun translationFirstMode_keepsOriginalAsSecondaryInLyricon() {
        val cfg = HookConfig(
            bilingualMode = BilingualMode.TRANSLATION_FIRST,
            secondaryMode = SecondaryContentMode.SMART,
            convertToSimplified = true
        )
        val processed = LyricsEngine.applyDisplayPreferences(mixedSample, cfg)
        val built = LyriconBridge.buildRichLyricLines(processed, 10_000L, cfg)

        assertTrue(built.hasTranslation)
        assertFalse(built.hasRoma)

        // 粤语行：主行为粤拼，副行为粤语原词
        assertEquals("jyun4 loeng6 ngo5 ze2 jat1 sang1", built.lines[0].text)
        assertEquals("原谅我这一生", built.lines[0].translation)
        assertNull(built.lines[0].roma)

        // 日语行：主行为中文翻译，副行为日语原词
        assertEquals("奔向夜晚", built.lines[1].text)
        assertEquals("夜に駆ける", built.lines[1].translation)
        assertNull(built.lines[1].roma)
    }

    @Test
    fun bothMode_sendsBothTranslationAndRomaToLyricon() {
        val cfg = HookConfig(
            bilingualMode = BilingualMode.ORIGINAL_FIRST,
            secondaryMode = SecondaryContentMode.BOTH,
            convertToSimplified = true
        )
        val processed = LyricsEngine.applyDisplayPreferences(mixedSample, cfg)
        val built = LyriconBridge.buildRichLyricLines(processed, 10_000L, cfg)

        assertTrue(built.hasTranslation)
        assertTrue(built.hasRoma)
        assertEquals("夜に駆ける", built.lines[1].text)
        assertEquals("奔向夜晚", built.lines[1].translation)
        assertEquals("yo ru ni ka ke ru", built.lines[1].roma)
    }

    @Test
    fun singleLineModes_doNotAttachSecondaryLinesInLyricon() {
        val transOnlyCfg = HookConfig(
            bilingualMode = BilingualMode.TRANSLATION_ONLY,
            secondaryMode = SecondaryContentMode.SMART,
            convertToSimplified = true
        )
        val processed = LyricsEngine.applyDisplayPreferences(mixedSample, transOnlyCfg)
        val built = LyriconBridge.buildRichLyricLines(processed, 10_000L, transOnlyCfg)

        assertFalse(built.hasTranslation)
        assertFalse(built.hasRoma)
        assertEquals("jyun4 loeng6 ngo5 ze2 jat1 sang1", built.lines[0].text)
        assertEquals("奔向夜晚", built.lines[1].text)
        assertNull(built.lines[1].translation)
        assertNull(built.lines[1].roma)
    }

    @Test
    fun pushSignature_differsOnNegativeOffsetEvenWhenFirstLineClampsToZero() {
        val track = TrackInfo(trackId = "5VmKEe5ZAa4KwejAQHmsyx", title = "我太笨", artist = "锤娜丽莎", durationMs = 264_596L)
        val raw = LyricsResult(
            provider = "QQ Music",
            isSynced = true,
            lines = listOf(
                LyricLine(0L, "我太笨 - 锤娜丽莎", 1200L),
                LyricLine(15_000L, "第一句歌词", 19_000L),
                LyricLine(20_000L, "第二句歌词", 24_000L)
            )
        )
        val cfg = HookConfig(lyriconOffsetMs = -300)
        val sigZero = LyriconBridge.computePushSignature(track, raw.withOffset(0L).withOffset(-300L), cfg)
        val sigEarly500 = LyriconBridge.computePushSignature(track, raw.withOffset(-500L).withOffset(-300L), cfg)
        val sigEarly1500 = LyriconBridge.computePushSignature(track, raw.withOffset(-1500L).withOffset(-300L), cfg)

        assertNotEquals("首行归零时 -500ms 偏移签名不得与 0ms 碰撞", sigZero, sigEarly500)
        assertNotEquals("不同负偏移签名必须唯一", sigEarly500, sigEarly1500)
    }

    @Test
    fun isSameTrack_blocksPreloadedNextTrackFromOverwritingCurrent() {
        val playing = TrackInfo(trackId = "trackA123", title = "当前歌曲", artist = "歌手A", durationMs = 200_000L)
        val sameByMeta = TrackInfo(trackId = "", title = "当前歌曲", artist = "歌手A", durationMs = 200_000L)
        val nextPreloaded = TrackInfo(trackId = "trackB456", title = "下一首歌", artist = "歌手B", durationMs = 210_000L)
        val sameNoId = TrackInfo(trackId = "", title = "当前歌曲", artist = "歌手A", durationMs = 200_000L)

        assertTrue(LyriconBridge.isSameTrack(playing, sameByMeta))
        assertTrue(LyriconBridge.isSameTrack(sameNoId, playing))
        assertFalse(LyriconBridge.isSameTrack(playing, nextPreloaded))
        assertFalse(LyriconBridge.isSameTrack(sameNoId, nextPreloaded))
    }
}
