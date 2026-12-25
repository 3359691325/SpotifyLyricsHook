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

        val json = LyricsOverrideStore.serializeResult(original)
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
}
