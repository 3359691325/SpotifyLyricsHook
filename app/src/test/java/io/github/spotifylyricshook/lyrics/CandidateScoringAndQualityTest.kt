package io.github.spotifylyricshook.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateScoringAndQualityTest {

    @Test
    fun isUsableLyrics_rejectsInstrumentalPlaceholderAndEmpty() {
        val placeholder = LyricsResult(
            provider = "NetEase Cloud Music",
            isSynced = true,
            lines = listOf(
                LyricLine(0L, "此歌曲为没有填词的纯音乐，请您欣赏")
            )
        )
        assertFalse(LyricsEngine.isUsableLyrics(placeholder))

        val noLyrics = LyricsResult(
            provider = "QQ Music",
            isSynced = false,
            lines = listOf(LyricLine(0L, "暂无歌词"))
        )
        assertFalse(LyricsEngine.isUsableLyrics(noLyrics))

        val valid = LyricsResult(
            provider = "QQ Music",
            isSynced = true,
            lines = listOf(
                LyricLine(1000L, "天凉了 雨下了 你走了"),
                LyricLine(5000L, "清楚了 我爱的 遗失了")
            )
        )
        assertTrue(LyricsEngine.isUsableLyrics(valid))
    }

    @Test
    fun scoreCandidate_prefersOriginalOverInstrumentalCoverAndLive() {
        val meta = TrackInfo(
            trackId = "track123",
            title = "说了再见",
            artist = "周杰伦",
            durationMs = 282_000L
        )

        val originalScore = LyricsEngine.scoreCandidate(meta, "说了再见", "周杰伦", 282_500L)
        val instrumentalScore = LyricsEngine.scoreCandidate(meta, "说了再见 (伴奏)", "周杰伦", 282_000L)
        val coverScore = LyricsEngine.scoreCandidate(meta, "说了再见 (翻唱)", "某翻唱歌手", 280_000L)
        val liveScore = LyricsEngine.scoreCandidate(meta, "说了再见 (Live)", "周杰伦", 310_000L)
        val wrongArtistScore = LyricsEngine.scoreCandidate(meta, "说了再见", "其他歌手", 282_000L)

        // Lower score = better match
        assertTrue("Original should beat instrumental", originalScore < instrumentalScore)
        assertTrue("Original should beat cover", originalScore < coverScore)
        assertTrue("Original should beat live", originalScore < liveScore)
        assertTrue("Original should beat wrong artist", originalScore < wrongArtistScore)
    }

    @Test
    fun mergeQqBilingual_attachesMatchingTranslationWithinWindow() {
        val main = listOf(
            LyricLine(1000L, "Hello world", 3000L, listOf(LyricSyllable(1000L, 1000L, "Hello"))),
            LyricLine(4000L, "Goodbye", 6000L)
        )
        val trans = listOf(
            LyricLine(1050L, "你好世界"),
            LyricLine(4100L, "再见")
        )

        val merged = QqMusicLyricsProvider.mergeQqBilingual(main, trans)
        assertTrue(merged[0].words == "Hello world\n你好世界")
        assertTrue(merged[0].syllables.size == 1)
        assertTrue(merged[1].words == "Goodbye\n再见")
    }
}
