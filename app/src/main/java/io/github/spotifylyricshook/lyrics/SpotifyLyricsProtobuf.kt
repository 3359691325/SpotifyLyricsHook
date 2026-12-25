package io.github.spotifylyricshook.lyrics

import java.io.ByteArrayOutputStream

/**
 * 严格按照 Spotify Mobile color-lyrics/v2 Protobuf 定义实现的零依赖 Wire-Format 编解码器：
 *
 * message LyricLine { int64 startTimeMs = 1; string words = 2; repeated string syllables = 3; int64 endTimeMs = 4; }
 * message Lyrics { optional int32 syncType = 1; repeated LyricLine lines = 2; string provider = 3; string providerLyricsId = 4; string providerDisplayName = 5; string language = 10; }
 * message Colors { int64 background = 1; int64 text = 2; int64 highlightText = 3; }
 * message Root { Lyrics lyrics = 1; Colors colors = 2; optional bool hasVocalRemoval = 3; }
 */
object SpotifyLyricsProtobuf {

    /**
     * 从原版 Spotify Protobuf 响应中直接提取 field 2 (Colors) 的原始字节块，保留原生专辑取色。
     */
    fun extractRawColorsBytes(rootBytes: ByteArray?): ByteArray? {
        if (rootBytes == null || rootBytes.isEmpty()) return null
        return runCatching {
            var pos = 0
            while (pos < rootBytes.size) {
                val (tag, nextPos) = readVarint(rootBytes, pos) ?: return null
                pos = nextPos
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()
                when (wireType) {
                    0 -> { // varint
                        val (_, p2) = readVarint(rootBytes, pos) ?: return null
                        pos = p2
                    }
                    1 -> pos += 8 // 64-bit
                    2 -> { // length-delimited
                        val (len, p2) = readVarint(rootBytes, pos) ?: return null
                        val length = len.toInt()
                        if (length < 0 || p2 + length > rootBytes.size) return null
                        if (fieldNumber == 2) {
                            return rootBytes.copyOfRange(p2, p2 + length)
                        }
                        pos = p2 + length
                    }
                    5 -> pos += 4 // 32-bit
                    else -> return null
                }
            }
            null
        }.getOrNull()
    }

    fun encodeRoot(
        result: LyricsResult,
        rawColorsBytes: ByteArray?
    ): ByteArray {
        val lyricsBytes = encodeLyrics(result)
        val colorsBytes = rawColorsBytes ?: encodeDefaultColors()

        val out = ByteArrayOutputStream()
        // Root.lyrics = 1 (length-delimited)
        writeBytesField(out, 1, lyricsBytes)
        // Root.colors = 2 (length-delimited)
        writeBytesField(out, 2, colorsBytes)
        // Root.hasVocalRemoval = 3 (varint 0 = false)
        writeVarintField(out, 3, 0L)
        return out.toByteArray()
    }

    private fun encodeLyrics(result: LyricsResult): ByteArray {
        val out = ByteArrayOutputStream()
        // syncType = 1 (1 = LINE_SYNCED; unsynced omits or uses 0)
        if (result.isSynced) {
            writeVarintField(out, 1, 1L)
        }
        // lines = 2 (repeated LyricLine)
        for (line in result.lines) {
            writeBytesField(out, 2, encodeLyricLine(line))
        }
        // provider = 3
        writeStringField(out, 3, result.provider)
        // providerLyricsId = 4
        writeStringField(out, 4, "slh-hook")
        // providerDisplayName = 5
        writeStringField(out, 5, "${result.provider} (Lyrics Hook)")
        // language = 10
        writeStringField(out, 10, "zh")
        return out.toByteArray()
    }

    private fun encodeLyricLine(line: LyricLine): ByteArray {
        val out = ByteArrayOutputStream()
        if (line.startTimeMs != 0L) {
            writeVarintField(out, 1, line.startTimeMs)
        }
        writeStringField(out, 2, line.words)
        return out.toByteArray()
    }

    private fun encodeDefaultColors(): ByteArray {
        val out = ByteArrayOutputStream()
        // Default dark Spotify lyrics palette (ARGB ints as int64)
        writeVarintField(out, 1, -13619152L) // background (#FF303030)
        writeVarintField(out, 2, -1L)        // text (#FFFFFFFF)
        writeVarintField(out, 3, -1L)        // highlightText (#FFFFFFFF)
        return out.toByteArray()
    }

    private fun writeTag(out: ByteArrayOutputStream, fieldNumber: Int, wireType: Int) {
        writeRawVarint(out, ((fieldNumber shl 3) or wireType).toLong())
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Long) {
        writeTag(out, fieldNumber, 0)
        writeRawVarint(out, value)
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, data: ByteArray) {
        writeTag(out, fieldNumber, 2)
        writeRawVarint(out, data.size.toLong())
        out.write(data)
    }

    private fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, text: String) {
        if (text.isEmpty()) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeBytesField(out, fieldNumber, bytes)
    }

    private fun writeRawVarint(out: ByteArrayOutputStream, value: Long) {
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

    /**
     * 在任意 Protobuf Wire-Format 字节流中定位包含指定 elementBytes 的 repeated length-delimited 字段编号。
     */
    fun findRepeatedFieldNumberForElement(parentProtoBytes: ByteArray?, elementBytes: ByteArray?): Int? {
        if (parentProtoBytes == null || elementBytes == null || parentProtoBytes.isEmpty() || elementBytes.isEmpty()) {
            return null
        }
        return runCatching {
            var pos = 0
            while (pos < parentProtoBytes.size) {
                val (tag, nextPos) = readVarint(parentProtoBytes, pos) ?: return null
                pos = nextPos
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()
                when (wireType) {
                    0 -> {
                        val (_, p2) = readVarint(parentProtoBytes, pos) ?: return null
                        pos = p2
                    }
                    1 -> pos += 8
                    2 -> {
                        val (len, p2) = readVarint(parentProtoBytes, pos) ?: return null
                        val length = len.toInt()
                        if (length < 0 || p2 + length > parentProtoBytes.size) return null
                        if (length == elementBytes.size) {
                            var match = true
                            for (i in 0 until length) {
                                if (parentProtoBytes[p2 + i] != elementBytes[i]) {
                                    match = false
                                    break
                                }
                            }
                            if (match) return fieldNumber
                        }
                        pos = p2 + length
                    }
                    5 -> pos += 4
                    else -> return null
                }
            }
            null
        }.getOrNull()
    }

    /**
     * 向 Protobuf 字节流中安全插入一条 repeated length-delimited 元素（用于不可变 ProtobufList 兜底注入底部歌词卡片）。
     */
    fun injectRepeatedLengthDelimitedField(
        parentProtoBytes: ByteArray,
        fieldNumber: Int,
        itemBytes: ByteArray,
        prepend: Boolean = true
    ): ByteArray {
        if (fieldNumber <= 0 || itemBytes.isEmpty()) return parentProtoBytes.copyOf()
        val entry = ByteArrayOutputStream().apply {
            writeBytesField(this, fieldNumber, itemBytes)
        }.toByteArray()

        if (!prepend || parentProtoBytes.isEmpty()) {
            return ByteArrayOutputStream(parentProtoBytes.size + entry.size).apply {
                write(parentProtoBytes)
                write(entry)
            }.toByteArray()
        }

        // 查找目标 fieldNumber 首次出现的字节偏移，插在列表最前面；若当前为空列表则直接追加
        val insertPos = runCatching {
            var pos = 0
            while (pos < parentProtoBytes.size) {
                val fieldStart = pos
                val (tag, nextPos) = readVarint(parentProtoBytes, pos) ?: return@runCatching -1
                pos = nextPos
                val fNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()
                if (fNum == fieldNumber && wireType == 2) {
                    return@runCatching fieldStart
                }
                when (wireType) {
                    0 -> {
                        val (_, p2) = readVarint(parentProtoBytes, pos) ?: return@runCatching -1
                        pos = p2
                    }
                    1 -> pos += 8
                    2 -> {
                        val (len, p2) = readVarint(parentProtoBytes, pos) ?: return@runCatching -1
                        val length = len.toInt()
                        if (length < 0 || p2 + length > parentProtoBytes.size) return@runCatching -1
                        pos = p2 + length
                    }
                    5 -> pos += 4
                    else -> return@runCatching -1
                }
            }
            parentProtoBytes.size
        }.getOrDefault(parentProtoBytes.size)

        val safePos = if (insertPos in 0..parentProtoBytes.size) insertPos else parentProtoBytes.size
        return ByteArrayOutputStream(parentProtoBytes.size + entry.size).apply {
            write(parentProtoBytes, 0, safePos)
            write(entry)
            write(parentProtoBytes, safePos, parentProtoBytes.size - safePos)
        }.toByteArray()
    }

    /**
     * 递归按 Protobuf Wire-Format 精确重写嵌套消息/字符串字段中的 oldTrackId -> newTrackId，
     * 即使新旧 TrackId 长度不同也能自动修正每一层的 varint 长度前缀，避免破坏 Protobuf 结构。
     */
    fun patchTrackIdInProtoBytes(
        protoBytes: ByteArray,
        oldTrackId: String,
        newTrackId: String
    ): ByteArray {
        if (protoBytes.isEmpty() || oldTrackId.isBlank() || newTrackId.isBlank() || oldTrackId == newTrackId) {
            return protoBytes.copyOf()
        }
        val oldAscii = oldTrackId.toByteArray(Charsets.UTF_8)
        if (!containsSubarray(protoBytes, oldAscii)) return protoBytes.copyOf()
        return patchProtoMessageRecursive(protoBytes, oldTrackId, newTrackId, oldAscii, depth = 0)
            ?: protoBytes.copyOf()
    }

    private fun patchProtoMessageRecursive(
        data: ByteArray,
        oldStr: String,
        newStr: String,
        oldBytes: ByteArray,
        depth: Int
    ): ByteArray? {
        if (depth > 8) return null
        val out = ByteArrayOutputStream(data.size + 16)
        var pos = 0
        while (pos < data.size) {
            val fieldStart = pos
            val (tag, nextPos) = readVarint(data, pos) ?: return null
            pos = nextPos
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            if (fieldNumber <= 0) return null

            when (wireType) {
                0 -> {
                    val (_, p2) = readVarint(data, pos) ?: return null
                    out.write(data, fieldStart, p2 - fieldStart)
                    pos = p2
                }
                1 -> {
                    if (pos + 8 > data.size) return null
                    out.write(data, fieldStart, (pos + 8) - fieldStart)
                    pos += 8
                }
                2 -> {
                    val (len, p2) = readVarint(data, pos) ?: return null
                    val length = len.toInt()
                    if (length < 0 || p2 + length > data.size) return null
                    val slice = data.copyOfRange(p2, p2 + length)
                    if (!containsSubarray(slice, oldBytes)) {
                        out.write(data, fieldStart, (p2 + length) - fieldStart)
                    } else {
                        // 优先尝试作为嵌套 Protobuf 消息递归重写；若不是合法子消息则按 UTF-8 字符串重写
                        val nestedPatched = patchProtoMessageRecursive(slice, oldStr, newStr, oldBytes, depth + 1)
                        val replacement = if (nestedPatched != null) {
                            nestedPatched
                        } else {
                            String(slice, Charsets.UTF_8).replace(oldStr, newStr).toByteArray(Charsets.UTF_8)
                        }
                        writeBytesField(out, fieldNumber, replacement)
                    }
                    pos = p2 + length
                }
                5 -> {
                    if (pos + 4 > data.size) return null
                    out.write(data, fieldStart, (pos + 4) - fieldStart)
                    pos += 4
                }
                else -> return null
            }
        }
        return out.toByteArray()
    }

    private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) {
                return result to pos
            }
            shift += 7
        }
        return null
    }
}
