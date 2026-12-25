package io.github.spotifylyricshook.config

import io.github.spotifylyricshook.lyrics.LyricLine
import io.github.spotifylyricshook.lyrics.LyricSyllable
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.SpotifyLyricsProtobuf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtobufAndConfigRegressionTest {

    @Test
    fun protobuf_buildsResponseAndPreservesExtractedColors() {
        val lyrics = LyricsResult(
            provider = "QQ Music",
            isSynced = true,
            lines = listOf(
                LyricLine(1200L, "说了再见\nSaid goodbye"),
                LyricLine(5400L, "才发现再也见不到")
            )
        )

        val customColors = byteArrayOf(0x08, 0x01, 0x10, 0x02, 0x18, 0x03)
        val built = SpotifyLyricsProtobuf.encodeRoot(lyrics, customColors)
        assertTrue(built.isNotEmpty())

        val extracted = SpotifyLyricsProtobuf.extractRawColorsBytes(built)
        assertNotNull(extracted)
        assertArrayEquals(customColors, extracted)

        val asUtf8 = String(built, Charsets.UTF_8)
        assertTrue(asUtf8.contains("说了再见"))
        assertTrue(asUtf8.contains("QQ Music"))
    }

    @Test
    fun hookConfig_activeSourcesRespectsOrderAndEnabledFilter() {
        val cfg = HookConfig(
            sourceOrder = listOf(LyricsSource.QQ, LyricsSource.KUGOU, LyricsSource.NETEASE, LyricsSource.LRCLIB),
            enabledSources = setOf(LyricsSource.KUGOU, LyricsSource.QQ)
        )
        assertEquals(listOf(LyricsSource.QQ, LyricsSource.KUGOU), cfg.activeSources())
    }

    @Test
    fun overrideStore_roundTripsLyricsWithSyllablesAndEndTime() {
        val original = LyricsResult(
            provider = "KuGou Music",
            isSynced = true,
            lines = listOf(
                LyricLine(
                    startTimeMs = 1500L,
                    words = "天凉了\nIt's cold",
                    endTimeMs = 3200L,
                    syllables = listOf(
                        LyricSyllable(1500L, 500L, "天"),
                        LyricSyllable(2000L, 600L, "凉"),
                        LyricSyllable(2600L, 600L, "了")
                    )
                )
            )
        )

        val json = LyricsOverrideStore.serializeResult(
            result = original,
            trackId = "track_kugou_1",
            title = "天凉了",
            artist = "测试歌手",
            savedAtMs = 1_700_000_000_000L
        )
        val restored = LyricsOverrideStore.deserializeResult(json)
        assertNotNull(restored)
        assertEquals(original.provider, restored!!.provider)
        assertEquals(original.isSynced, restored.isSynced)
        assertEquals(1, restored.lines.size)
        assertEquals(1500L, restored.lines[0].startTimeMs)
        assertEquals(3200L, restored.lines[0].endTimeMs)
        assertEquals("天凉了\nIt's cold", restored.lines[0].words)
        assertEquals(3, restored.lines[0].syllables.size)
        assertEquals(LyricSyllable(2000L, 600L, "凉"), restored.lines[0].syllables[1])
    }

    @Test
    fun displayPreferences_convertsTraditionalToSimplifiedAndAppliesBilingualModes() {
        val sample = LyricsResult(
            provider = "QQ Music",
            isSynced = true,
            lines = listOf(
                LyricLine(
                    startTimeMs = 1000L,
                    words = "Look at the stars\n看那滿天星辰為你閃耀",
                    endTimeMs = 3000L,
                    syllables = listOf(
                        LyricSyllable(1000L, 500L, "Look"),
                        LyricSyllable(1500L, 500L, " stars")
                    )
                ),
                LyricLine(
                    startTimeMs = 4000L,
                    words = "說了再見還記得愛過",
                    endTimeMs = 6000L,
                    syllables = listOf(
                        LyricSyllable(4000L, 500L, "說"),
                        LyricSyllable(4500L, 500L, "了"),
                        LyricSyllable(5000L, 1000L, "再見")
                    )
                )
            )
        )

        // 1. 原文 + 译文 + 繁转简
        val origFirst = io.github.spotifylyricshook.lyrics.LyricsEngine.applyDisplayPreferences(
            sample,
            HookConfig(bilingualMode = BilingualMode.ORIGINAL_FIRST, convertToSimplified = true)
        )
        assertEquals("Look at the stars\n看那满天星辰为你闪耀", origFirst.lines[0].words)
        assertEquals(2, origFirst.lines[0].syllables.size)
        assertEquals("说了再见还记得爱过", origFirst.lines[1].words)
        assertEquals("说", origFirst.lines[1].syllables[0].text)
        assertEquals("再见", origFirst.lines[1].syllables[2].text)

        // 2. 译文优先 + 繁转简
        val transFirst = io.github.spotifylyricshook.lyrics.LyricsEngine.applyDisplayPreferences(
            sample,
            HookConfig(bilingualMode = BilingualMode.TRANSLATION_FIRST, convertToSimplified = true)
        )
        assertEquals("看那满天星辰为你闪耀\nLook at the stars", transFirst.lines[0].words)
        assertTrue(transFirst.lines[0].syllables.isEmpty())
        assertEquals("说了再见还记得爱过", transFirst.lines[1].words)
        assertEquals(3, transFirst.lines[1].syllables.size)

        // 3. 仅显示中文译文
        val transOnly = io.github.spotifylyricshook.lyrics.LyricsEngine.applyDisplayPreferences(
            sample,
            HookConfig(bilingualMode = BilingualMode.TRANSLATION_ONLY, convertToSimplified = true)
        )
        assertEquals("看那满天星辰为你闪耀", transOnly.lines[0].words)
        assertEquals("说了再见还记得爱过", transOnly.lines[1].words)

        // 4. 仅显示原文 + 关闭繁转简
        val origOnly = io.github.spotifylyricshook.lyrics.LyricsEngine.applyDisplayPreferences(
            sample,
            HookConfig(bilingualMode = BilingualMode.ORIGINAL_ONLY, convertToSimplified = false)
        )
        assertEquals("Look at the stars", origOnly.lines[0].words)
        assertEquals("說了再見還記得愛過", origOnly.lines[1].words)
    }

    @Test
    fun hookConfig_legacyEnableBilingualFalseMapsToOriginalOnly() {
        val legacyOff = HookConfig(enableBilingual = false)
        assertEquals(BilingualMode.ORIGINAL_ONLY, legacyOff.effectiveBilingualMode)
    }
}
