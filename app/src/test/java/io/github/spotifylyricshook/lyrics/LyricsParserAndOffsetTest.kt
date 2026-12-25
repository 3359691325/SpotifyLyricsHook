package io.github.spotifylyricshook.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserAndOffsetTest {

    @Test
    fun parseLrc_handlesCentisecondsMillisecondsMultiTagsAndOffsetTag() {
        val raw = """
            [ti:说了再见]
            [offset:250]
            [00:10.50]天凉了 雨下了 你走了
            [00:15.125][01:02.00]清楚了 我爱的 遗失了
        """.trimIndent()

        val lines = LyricsEngine.parseLrc(raw)
        assertEquals(3, lines.size)
        // [offset:250] shifts lyrics earlier by 250ms
        assertEquals(10_250L, lines[0].startTimeMs)
        assertEquals("天凉了 雨下了 你走了", lines[0].words)
        assertEquals(14_875L, lines[1].startTimeMs)
        assertEquals("清楚了 我爱的 遗失了", lines[1].words)
        assertEquals(61_750L, lines[2].startTimeMs)
        assertEquals("清楚了 我爱的 遗失了", lines[2].words)
    }

    @Test
    fun parseQrc_extractsWordByWordSyllablesAndEndTimeAndOffset() {
        val qrcXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <QrcInfos>
            <Lyric_1 LyricType="1" LyricContent="[offset:200]
            [1000,1500]我(1000,500)爱(1500,400)你(1900,600)
            [3000,1200]Hell(3000,400)o (3400,200)world(3600,600)"/>
            </QrcInfos>
        """.trimIndent()

        val lines = QqMusicLyricsProvider.parseQrcFormat(qrcXml)
        assertEquals(2, lines.size)

        val first = lines[0]
        assertEquals(800L, first.startTimeMs)
        assertEquals(2300L, first.endTimeMs)
        assertEquals("我爱你", first.words)
        assertEquals(3, first.syllables.size)
        assertEquals(LyricSyllable(800L, 500L, "我"), first.syllables[0])
        assertEquals(LyricSyllable(1300L, 400L, "爱"), first.syllables[1])
        assertEquals(LyricSyllable(1700L, 600L, "你"), first.syllables[2])

        val second = lines[1]
        assertEquals(2800L, second.startTimeMs)
        assertEquals("Hello world", second.words)
        assertEquals(3, second.syllables.size)
    }

    @Test
    fun parseKrc_extractsRelativeSyllablesAndOffset() {
        val krc = """
            [offset:100]
            [2000,1800]<0,400,0>天<400,600,0>凉<1000,800,0>了
            [4500,1000]<0,500,0>雨<500,500,0>下
        """.trimIndent()

        val lines = KuGouLyricsProvider.parseKrc(krc, enableBilingual = false)
        assertEquals(2, lines.size)

        val first = lines[0]
        assertEquals(1900L, first.startTimeMs)
        assertEquals(3700L, first.endTimeMs)
        assertEquals("天凉了", first.words)
        assertEquals(3, first.syllables.size)
        assertEquals(LyricSyllable(1900L, 400L, "天"), first.syllables[0])
        assertEquals(LyricSyllable(2300L, 600L, "凉"), first.syllables[1])
        assertEquals(LyricSyllable(2900L, 800L, "了"), first.syllables[2])
    }

    @Test
    fun parseYrc_extractsNetEaseWordByWordSyllables() {
        val yrc = """
            [offset:0]
            [12000,2400](12000,600,0)你(12600,800,0)好(13400,1000,0)吗
        """.trimIndent()

        val lines = LyricsEngine.parseYrc(yrc)
        assertEquals(1, lines.size)
        val line = lines[0]
        assertEquals(12_000L, line.startTimeMs)
        assertEquals(14_400L, line.endTimeMs)
        assertEquals("你好吗", line.words)
        assertEquals(3, line.syllables.size)
        assertEquals(LyricSyllable(12_600L, 800L, "好"), line.syllables[1])
    }

    @Test
    fun withOffset_shiftsLinesEndTimeAndSyllablesAndClampsToZero() {
        val orig = LyricsResult(
            provider = "QQ Music",
            isSynced = true,
            lines = listOf(
                LyricLine(
                    startTimeMs = 200L,
                    words = "第一句",
                    endTimeMs = 1200L,
                    syllables = listOf(
                        LyricSyllable(200L, 400L, "第"),
                        LyricSyllable(600L, 600L, "一句")
                    )
                ),
                LyricLine(
                    startTimeMs = 2000L,
                    words = "第二句",
                    endTimeMs = 3500L,
                    syllables = listOf(LyricSyllable(2000L, 1500L, "第二句"))
                )
            )
        )

        val shiftedEarlier = orig.withOffset(-300L)
        assertTrue(shiftedEarlier.hasSyllables())
        assertEquals(0L, shiftedEarlier.lines[0].startTimeMs)
        assertEquals(900L, shiftedEarlier.lines[0].endTimeMs)
        assertEquals(0L, shiftedEarlier.lines[0].syllables[0].startTimeMs)
        assertEquals(300L, shiftedEarlier.lines[0].syllables[1].startTimeMs)
        assertEquals(1700L, shiftedEarlier.lines[1].startTimeMs)
        assertEquals(3200L, shiftedEarlier.lines[1].endTimeMs)
        assertEquals(1700L, shiftedEarlier.lines[1].syllables[0].startTimeMs)
    }

    @Test
    fun qqSign_producesDeterministicZzcPrefix() {
        val sign1 = QqMusicLyricsProvider.zzcSign("""{"comm":{"ct":"19"}}""")
        val sign2 = QqMusicLyricsProvider.zzcSign("""{"comm":{"ct":"19"}}""")
        assertTrue(sign1.startsWith("zzc"))
        assertEquals(sign1, sign2)
        assertTrue(sign1.length > 10)
    }
}
