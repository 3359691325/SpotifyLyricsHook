package io.github.spotifylyricshook.config

import android.content.SharedPreferences
import io.github.spotifylyricshook.lyrics.LyricLine
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.SpotifyLyricsProtobuf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ScrollCardProtobufAndStoreTest {

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNum: Int, payload: ByteArray) {
        writeVarint(out, ((fieldNum shl 3) or 2).toLong())
        writeVarint(out, payload.size.toLong())
        out.write(payload)
    }

    private fun buildCardBytes(uri: String): ByteArray {
        val inner = ByteArrayOutputStream().apply {
            writeBytesField(this, 1, "lyrics-card".toByteArray(Charsets.UTF_8))
            writeBytesField(this, 2, uri.toByteArray(Charsets.UTF_8))
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeBytesField(this, 3, inner)
        }.toByteArray()
    }

    @Test
    fun protobuf_findFieldNumberAndInjectScrollCardPrependsCleanly() {
        val card1 = buildCardBytes("spotify:track:AAAAAAAAAAAAAAAAAAAAAA")
        val card2 = buildCardBytes("spotify:track:BBBBBBBBBBBBBBBBBBBBBB")
        val structBytes = ByteArrayOutputStream().apply {
            writeBytesField(this, 4, card1)
            writeBytesField(this, 4, card2)
        }.toByteArray()

        val foundFieldNum = SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(structBytes, card1)
        assertEquals(4, foundFieldNum)

        val newLyricsCard = buildCardBytes("spotify:track:CCCCCCCCCCCCCCCCCCCCCC")
        val injected = SpotifyLyricsProtobuf.injectRepeatedLengthDelimitedField(
            parentProtoBytes = structBytes,
            fieldNumber = 4,
            itemBytes = newLyricsCard,
            prepend = true
        )

        // 新卡片位于最前，且保留全部原有卡片
        assertEquals(4, SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(injected, newLyricsCard))
        assertEquals(4, SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(injected, card1))
        assertEquals(4, SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(injected, card2))
        assertTrue(injected.size > structBytes.size)
    }

    @Test
    fun protobuf_patchTrackIdInProtoBytes_handlesEqualAndDifferentLengths() {
        val oldId = "1111111111111111111111"
        val origCard = buildCardBytes("spotify:track:$oldId")

        // 1. 等长替换
        val sameLenId = "2222222222222222222222"
        val patchedSame = SpotifyLyricsProtobuf.patchTrackIdInProtoBytes(origCard, oldId, sameLenId)
        assertArrayEquals(buildCardBytes("spotify:track:$sameLenId"), patchedSame)

        // 2. 不等长替换（验证每一层嵌套 varint 长度前缀都精确重算）
        val shorterId = "SHORTID12345"
        val patchedShort = SpotifyLyricsProtobuf.patchTrackIdInProtoBytes(origCard, oldId, shorterId)
        assertArrayEquals(buildCardBytes("spotify:track:$shorterId"), patchedShort)

        val longerId = "MUCHLONGERTRACKID1234567890"
        val patchedLong = SpotifyLyricsProtobuf.patchTrackIdInProtoBytes(origCard, oldId, longerId)
        assertArrayEquals(buildCardBytes("spotify:track:$longerId"), patchedLong)
    }

    @Test
    fun overrideStore_roundTripsTranslationRomanizationAndListsSavedEntries() {
        val prefs = InMemorySharedPreferences()
        val lyrics = LyricsResult(
            provider = "KuGou (手动指定)",
            isSynced = true,
            lines = listOf(
                LyricLine(
                    startTimeMs = 1000L,
                    words = "原諒我這一生\njyun4 loeng6 ngo5 ze2 jat1 sang1",
                    endTimeMs = 3500L,
                    translation = "原谅我这一生",
                    romanization = "jyun4 loeng6 ngo5 ze2 jat1 sang1"
                )
            )
        )
        val raw = LyricsOverrideStore.serializeResult(
            result = lyrics,
            trackId = "tid_beyond_1",
            title = "海阔天空",
            artist = "Beyond",
            savedAtMs = 1_700_000_000_000L
        )
        val restored = LyricsOverrideStore.deserializeResult(raw)
        assertNotNull(restored)
        assertEquals("原谅我这一生", restored!!.lines[0].translation)
        assertEquals("jyun4 loeng6 ngo5 ze2 jat1 sang1", restored.lines[0].romanization)

        prefs.edit()
            .putString(LyricsOverrideStore.buildTrackKey("tid_beyond_1"), raw)
            .putString(LyricsOverrideStore.buildMetaKey("海阔天空", "Beyond"), raw)
            .putInt(LyricsOverrideStore.buildOffsetTrackKey("tid_beyond_1"), -250)
            .putInt(LyricsOverrideStore.buildOffsetMetaKey("晴天", "周杰伦"), 400)
            .apply()

        val entries = LyricsOverrideStore.listSavedEntries(prefs)
        assertEquals(2, entries.size)
        val beyond = entries.first { it.title == "海阔天空" }
        assertTrue(beyond.hasManualLyrics)
        assertEquals(-250, beyond.offsetMs)
        assertEquals(1, beyond.lineCount)

        val qingtian = entries.first { it.title == "晴天" }
        assertEquals(false, qingtian.hasManualLyrics)
        assertEquals(400, qingtian.offsetMs)
    }

    @Test
    fun hookPrefs_persistsSecondaryModeBilingualModeSimplifiedAndTheme() {
        val prefs = InMemorySharedPreferences()
        val cfg = HookConfig(
            enabled = true,
            sourceOrder = listOf(LyricsSource.KUGOU, LyricsSource.QQ, LyricsSource.NETEASE, LyricsSource.LRCLIB),
            enabledSources = setOf(LyricsSource.KUGOU, LyricsSource.QQ),
            bilingualMode = BilingualMode.TRANSLATION_FIRST,
            secondaryMode = SecondaryContentMode.ROMANIZATION_ONLY,
            convertToSimplified = false,
            globalOffsetMs = -350,
            lyriconOffsetMs = -150,
            themeMode = ThemeMode.DARK
        )
        HookPrefs.write(prefs, cfg)
        val readBack = HookPrefs.read(prefs)
        assertEquals(cfg.sourceOrder, readBack.sourceOrder)
        assertEquals(cfg.enabledSources, readBack.enabledSources)
        assertEquals(BilingualMode.TRANSLATION_FIRST, readBack.bilingualMode)
        assertEquals(SecondaryContentMode.ROMANIZATION_ONLY, readBack.secondaryMode)
        assertEquals(false, readBack.convertToSimplified)
        assertEquals(-350, readBack.globalOffsetMs)
        assertEquals(-150, readBack.lyriconOffsetMs)
        assertEquals(ThemeMode.DARK, readBack.themeMode)
    }

    /**
     * 轻量内存 SharedPreferences，用于离线单测覆盖 HookPrefs 与 LyricsOverrideStore 的持久化逻辑。
     */
    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
