package io.github.spotifylyricshook.lyrics

import android.icu.text.Transliterator
import android.os.Build
import io.github.spotifylyricshook.config.BilingualMode
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.SecondaryContentMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.math.abs

data class TrackInfo(
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

data class LyricSyllable(
    val startTimeMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val startTimeMs: Long,
    val words: String,
    val endTimeMs: Long = 0L,
    val syllables: List<LyricSyllable> = emptyList(),
    val translation: String = "",
    val romanization: String = ""
)

data class LyricsResult(
    val provider: String,
    val isSynced: Boolean,
    val lines: List<LyricLine>
) {
    fun hasSyllables(): Boolean = lines.any { it.syllables.isNotEmpty() }

    fun hasTranslation(): Boolean = lines.any { it.translation.isNotBlank() || it.words.contains('\n') }

    fun hasRomanization(): Boolean = lines.any { it.romanization.isNotBlank() }

    fun withOffset(offsetMs: Long): LyricsResult {
        if (offsetMs == 0L || lines.isEmpty()) return this
        return copy(
            lines = lines.map { line ->
                val newStart = (line.startTimeMs + offsetMs).coerceAtLeast(0L)
                val newEnd = if (line.endTimeMs > 0L) (line.endTimeMs + offsetMs).coerceAtLeast(newStart + 1L) else 0L
                val newSyls = if (line.syllables.isEmpty()) emptyList() else line.syllables.map { s ->
                    s.copy(startTimeMs = (s.startTimeMs + offsetMs).coerceAtLeast(0L))
                }
                line.copy(startTimeMs = newStart, endTimeMs = newEnd, syllables = newSyls)
            }.sortedBy { it.startTimeMs }
        )
    }
}

data class SearchCandidate(
    val source: LyricsSource,
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val extraHash: String = ""
) {
    fun formatDuration(): String {
        if (durationMs <= 0L) return "-"
        val totalSec = durationMs / 1000L
        return String.format("%02d:%02d", totalSec / 60L, totalSec % 60L)
    }
}

data class SourceAttempt(
    val source: LyricsSource,
    val hit: Boolean,
    val lineCount: Int,
    val elapsedMs: Long
) {
    fun formatShort(): String = if (hit) {
        "${source.shortLabel}(命中 ${lineCount}行/${elapsedMs}ms)"
    } else {
        "${source.shortLabel}(未命中/${elapsedMs}ms)"
    }
}

data class FetchTraceResult(
    val result: LyricsResult?,
    val attempts: List<SourceAttempt>
) {
    fun formatChain(): String = if (attempts.isEmpty()) {
        "无启用歌词源"
    } else {
        attempts.joinToString(" → ") { it.formatShort() }
    }
}

data class TestFetchReport(
    val success: Boolean,
    val queryLabel: String,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val provider: String = "",
    val syncMode: String = "",
    val lineCount: Int = 0,
    val hasSyllables: Boolean = false,
    val totalElapsedMs: Long = 0L,
    val attempts: List<SourceAttempt> = emptyList(),
    val previewLines: List<LyricLine> = emptyList(),
    val errorMessage: String? = null
) {
    fun toPlainSummary(): String = buildString {
        if (success) {
            appendLine("曲目: ${listOf(trackTitle, trackArtist).filter { it.isNotBlank() }.joinToString(" - ")}")
            appendLine("命中源: $provider · $syncMode · ${lineCount}行 (${totalElapsedMs}ms)")
            if (attempts.isNotEmpty()) {
                appendLine("链路: ${attempts.joinToString(" → ") { it.formatShort() }}")
            }
            if (previewLines.isNotEmpty()) {
                appendLine()
                previewLines.forEach { l ->
                    val min = l.startTimeMs / 60_000L
                    val sec = (l.startTimeMs % 60_000L) / 1000L
                    val cs = (l.startTimeMs % 1000L) / 10L
                    appendLine(String.format("[%02d:%02d.%02d] %s", min, sec, cs, l.words.replace("\n", " / ")))
                }
            }
        } else {
            appendLine("测试失败: ${errorMessage ?: "未命中歌词"}")
            if (attempts.isNotEmpty()) {
                appendLine("链路: ${attempts.joinToString(" → ") { it.formatShort() }}")
            }
        }
    }
}

/**
 * 纯 JDK HttpURLConnection + Android 内置 org.json 实现，
 * 避免在 Spotify 进程中与宿主混淆版 OkHttp / Kotlin Serialization 产生类冲突。
 */
object LyricsEngine {

    private val TIME_TAG_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val OFFSET_TAG_REGEX = Regex("\\[offset\\s*:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val YRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
    private val YRC_WORD_REGEX = Regex("\\((\\d+),(\\d+),\\d+\\)([^(]*)")
    private val SPOTIFY_TRACK_URL_REGEX = Regex("(?:track/|spotify:track:)([A-Za-z0-9]{15,30})")
    private val RAW_TRACK_ID_REGEX = Regex("^[A-Za-z0-9]{22}$")

    private val PLACEHOLDER_PHRASES = listOf(
        "此歌曲为没有填词的纯音乐",
        "没有填词的纯音乐",
        "纯音乐，请欣赏",
        "纯音乐,请欣赏",
        "纯音乐 请欣赏",
        "纯音乐，敬请欣赏",
        "暂无歌词",
        "该歌曲暂无歌词",
        "此歌曲暂无歌词",
        "暂未收录歌词"
    )

    private val UNWANTED_VERSION_TAGS = listOf(
        "伴奏", "纯音乐", "instrumental", "karaoke", "ktv", "消音",
        "和声", "dj", "remix", "翻唱", "cover", "live", "现场",
        "钢琴版", "吉他版", "八音盒", "音乐盒", "铃声", "片段", "试听", "acapella"
    )

    // 供 Android 8-9 或离线单测兜底的高频歌词繁简映射（Android 10+ 优先使用系统完整 ICU Transliterator）
    private val FALLBACK_TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '愛' to '爱', '說' to '说', '這' to '这', '還' to '还', '來' to '来', '時' to '时', '過' to '过',
        '後' to '后', '無' to '无', '為' to '为', '們' to '们', '個' to '个', '會' to '会', '裡' to '里',
        '裏' to '里', '讓' to '让', '給' to '给', '對' to '对', '從' to '从', '開' to '开', '關' to '关',
        '見' to '见', '聽' to '听', '覺' to '觉', '夢' to '梦', '淚' to '泪', '眼' to '眼', '風' to '风',
        '雲' to '云', '飛' to '飞', '點' to '点', '點' to '点', '遠' to '远', '邊' to '边', '誰' to '谁',
        '麼' to '么', '嗎' to '吗', '問' to '问', '間' to '间', '門' to '门', '聲' to '声', '響' to '响',
        '頭' to '头', '臉' to '脸', '話' to '话', '語' to '语', '詞' to '词', '歌' to '歌', '樂' to '乐',
        '歡' to '欢', '傷' to '伤', '痛' to '痛', '戀' to '恋', '擁' to '拥', '溫' to '温', '輕' to '轻',
        '轉' to '转', '變' to '变', '動' to '动', '畫' to '画', '寫' to '写', '書' to '书', '紙' to '纸',
        '燈' to '灯', '燒' to '烧', '熱' to '热', '盡' to '尽', '終' to '终', '結' to '结', '經' to '经',
        '總' to '总', '線' to '线', '紅' to '红', '藍' to '蓝', '綠' to '绿', '黃' to '黄', '銀' to '银',
        '錯' to '错', '鐘' to '钟', '鏡' to '镜', '長' to '长', '離' to '离', '難' to '难', '電' to '电',
        '雙' to '双', '隻' to '只', '鳥' to '鸟', '魚' to '鱼', '龍' to '龙', '齊' to '齐', '國' to '国',
        '圖' to '图', '圓' to '圆', '場' to '场', '壞' to '坏', '塵' to '尘', '實' to '实', '寫' to '写',
        '對' to '对', '導' to '导', '歲' to '岁', '帶' to '带', '張' to '张', '當' to '当', '錄' to '录',
        '徹' to '彻', '懷' to '怀', '應' to '应', '戰' to '战', '戲' to '戏', '戶' to '户', '執' to '执',
        '揚' to '扬', '換' to '换', '揮' to '挥', '損' to '损', '搖' to '摇', '攜' to '携', '斷' to '断',
        '舊' to '旧', '曉' to '晓', '暖' to '暖', '書' to '书', '機' to '机', '樣' to '样', '橋' to '桥',
        '樹' to '树', '殘' to '残', '氣' to '气', '決' to '决', '沒' to '没', '滿' to '满', '漸' to '渐',
        '潔' to '洁', '滅' to '灭', '煙' to '烟', '煩' to '烦', '獨' to '独', '現' to '现', '環' to '环',
        '產' to '产', '發' to '发', '盡' to '尽', '睜' to '睁', '確' to '确', '種' to '种', '稱' to '称',
        '穩' to '稳', '空' to '空', '窗' to '窗', '節' to '节', '範' to '范', '萬' to '万', '葉' to '叶',
        '蒼' to '苍', '蓋' to '盖', '藏' to '藏', '藥' to '药', '蘇' to '苏', '裝' to '装', '親' to '亲',
        '計' to '计', '記' to '记', '許' to '许', '訴' to '诉', '試' to '试', '詩' to '诗', '該' to '该',
        '認' to '认', '誓' to '誓', '調' to '调', '談' to '谈', '請' to '请', '諾' to '诺', '謝' to '谢',
        '證' to '证', '識' to '识', '變' to '变', '讓' to '让', '財' to '财', '貴' to '贵', '費' to '费',
        '賀' to '贺', '賞' to '赏', '質' to '质', '賣' to '卖', '賽' to '赛', '贊' to '赞', '贈' to '赠',
        '贏' to '赢', '趕' to '赶', '跡' to '迹', '躍' to '跃', '車' to '车', '輪' to '轮', '輝' to '辉',
        '輩' to '辈', '輸' to '输', '辭' to '辞', '辦' to '办', '達' to '达', '違' to '违', '連' to '连',
        '週' to '周', '進' to '进', '運' to '运', '過' to '过', '遙' to '遥', '遺' to '遗', '還' to '还',
        '鄉' to '乡', '醉' to '醉', '醒' to '醒', '釋' to '释', '針' to '针', '錄' to '录', '鋼' to '钢',
        '錢' to '钱', '鎖' to '锁', '鐵' to '铁', '鑄' to '铸', '閃' to '闪', '閉' to '闭', '開' to '开',
        '閒' to '闲', '陰' to '阴', '陽' to '阳', '階' to '阶', '際' to '际', '隨' to '随', '隱' to '隐',
        '難' to '难', '雨' to '雨', '雲' to '云', '零' to '零', '雷' to '雷', '霧' to '雾', '露' to '露',
        '靈' to '灵', '靜' to '静', '響' to '响', '頁' to '页', '頂' to '顶', '順' to '顺', '須' to '须',
        '預' to '预', '領' to '领', '願' to '愿', '類' to '类', '顧' to '顾', '顫' to '颤', '顯' to '显',
        '飄' to '飘', '飛' to '飞', '飲' to '饮', '飯' to '饭', '飽' to '饱', '飾' to '饰', '養' to '养',
        '餘' to '余', '館' to '馆', '馬' to '马', '駐' to '驻', '駕' to '驾', '駛' to '驶', '駝' to '驼',
        '驚' to '惊', '驗' to '验', '體' to '体', '髮' to '发', '鬆' to '松', '鬧' to '闹', '鬱' to '郁',
        '魚' to '鱼', '鮮' to '鲜', '鳴' to '鸣', '鳳' to '凤', '鴉' to '鸦', '鶴' to '鹤', '麗' to '丽',
        '麥' to '麦', '黃' to '黄', '點' to '点', '黨' to '党', '齊' to '齐', '齒' to '齿', '齡' to '龄',
        '龍' to '龙', '龜' to '龟', '麼' to '么', '與' to '与', '專' to '专', '業' to '业', '東' to '东',
        '絲' to '丝', '兩' to '两', '嚴' to '严', '喪' to '丧', '豐' to '丰', '臨' to '临', '為' to '为',
        '麗' to '丽', '舉' to '举', '義' to '义', '烏' to '乌', '樂' to '乐', '喬' to '乔', '習' to '习',
        '買' to '买', '亂' to '乱', '爭' to '争', '亞' to '亚', '產' to '产', '親' to '亲', '億' to '亿',
        '僅' to '仅', '從' to '从', '倉' to '仓', '儀' to '仪', '們' to '们', '價' to '价', '眾' to '众',
        '優' to '优', '會' to '会', '傳' to '传', '傷' to '伤', '倫' to '伦', '偽' to '伪', '體' to '体',
        '餘' to '余', '傑' to '杰', '備' to '备', '傢' to '家', '億' to '亿', '兒' to '儿', '兌' to '兑',
        '黨' to '党', '蘭' to '兰', '關' to '关', '興' to '兴', '茲' to '兹', '養' to '养', '獸' to '兽',
        '內' to '内', '岡' to '冈', '冊' to '册', '寫' to '写', '軍' to '军', '農' to '农', '衝' to '冲',
        '決' to '决', '況' to '况', '凍' to '冻', '淨' to '净', '涼' to '凉', '減' to '减', '湊' to '凑',
        '準' to '准', '幾' to '几', '鳳' to '凤', '憑' to '凭', '凱' to '凯', '擊' to '击', '劃' to '划',
        '劉' to '刘', '則' to '则', '剛' to '刚', '創' to '创', '刪' to '删', '別' to '别', '劊' to '刽',
        '劑' to '剂', '劍' to '剑', '劇' to '剧', '勸' to '劝', '辦' to '办', '務' to '务', '動' to '动',
        '助' to '助', '勁' to '劲', '勞' to '劳', '勢' to '势', '勳' to '勋', '區' to '区', '醫' to '医',
        '華' to '华', '協' to '协', '單' to '单', '賣' to '卖', '盧' to '卢', '衛' to '卫', '卻' to '却',
        '廠' to '厂', '廳' to '厅', '歷' to '历', '厲' to '厉', '壓' to '压', '厭' to '厌', '廁' to '厕',
        '縣' to '县', '參' to '参', '雙' to '双', '發' to '发', '變' to '变', '敘' to '叙', '疊' to '叠',
        '葉' to '叶', '號' to '号', '嘆' to '叹', '嗎' to '吗', '吳' to '吴', '吸' to '吸', '吶' to '呐',
        '呂' to '吕', '員' to '员', '唄' to '呗', '詠' to '咏', '響' to '响', '啞' to '哑', '喚' to '唤',
        '喪' to '丧', '喬' to '乔', '單' to '单', '喲' to '哟', '嗚' to '呜', '嘗' to '尝', '嘩' to '哗',
        '嘆' to '叹', '噴' to '喷', '嚇' to '吓', '嚴' to '严', '囉' to '啰', '蘇' to '苏', '囑' to '嘱',
        '團' to '团', '園' to '园', '圍' to '围', '國' to '国', '圖' to '图', '圓' to '圆', '聖' to '圣',
        '場' to '场', '壞' to '坏', '塊' to '块', '堅' to '坚', '壇' to '坛', '墜' to '坠', '墊' to '垫',
        '墳' to '坟', '墨' to '墨', '壁' to '壁', '壯' to '壮', '聲' to '声', '殼' to '壳', '壺' to '壶',
        '處' to '处', '備' to '备', '復' to '复', '夠' to '够', '夢' to '梦', '夥' to '伙', '夾' to '夹',
        '奪' to '夺', '奮' to '奋', '獎' to '奖', '奧' to '奥', '妝' to '妆', '婦' to '妇', '媽' to '妈',
        '娛' to '娱', '婁' to '娄', '嬌' to '娇', '學' to '学', '孫' to '孙', '寧' to '宁', '寶' to '宝',
        '實' to '实', '寵' to '宠', '審' to '审', '憲' to '宪', '寬' to '宽', '尋' to '寻', '對' to '对',
        '導' to '导', '爾' to '尔', '塵' to '尘', '嘗' to '尝', '堯' to '尧', '盡' to '尽', '層' to '层',
        '屆' to '届', '屬' to '属', '岡' to '冈', '歲' to '岁', '豈' to '岂', '島' to '岛', '峽' to '峡',
        '嶺' to '岭', '嶽' to '岳', '巔' to '巅', '幣' to '币', '帥' to '帅', '師' to '师', '帳' to '帐',
        '帶' to '带', '幀' to '帧', '幫' to '帮', '廣' to '广', '莊' to '庄', '慶' to '庆', '廬' to '庐',
        '庫' to '库', '應' to '应', '廟' to '庙', '廢' to '废', '開' to '开', '異' to '异', '棄' to '弃',
        '張' to '张', '彌' to '弥', '彎' to '弯', '彈' to '弹', '強' to '强', '歸' to '归', '當' to '当',
        '錄' to '录', '彥' to '彦', '徹' to '彻', '徑' to '径', '復' to '复', '微' to '微', '徵' to '征',
        '憶' to '忆', '憂' to '忧', '懷' to '怀', '態' to '态', '總' to '总', '戀' to '恋', '懇' to '恳',
        '惡' to '恶', '惱' to '恼', '驚' to '惊', '慘' to '惨', '慣' to '惯', '憤' to '愤', '願' to '愿',
        '憑' to '凭', '慶' to '庆', '憐' to '怜', '憑' to '凭', '懂' to '懂', '應' to '应', '戲' to '戏',
        '戰' to '战', '拋' to '抛', '掙' to '挣', '掛' to '挂', '採' to '采', '揀' to '拣', '揚' to '扬',
        '換' to '换', '揮' to '挥', '損' to '损', '搖' to '摇', '搶' to '抢', '撥' to '拨', '擇' to '择',
        '擊' to '击', '擋' to '挡', '擠' to '挤', '擦' to '擦', '擬' to '拟', '擴' to '扩', '擺' to '摆',
        '擾' to '扰', '攝' to '摄', '攤' to '摊', '攪' to '搅', '攬' to '揽', '敵' to '敌', '數' to '数',
        '斂' to '敛', '整' to '整', '斷' to '断', '無' to '无', '時' to '时', '晉' to '晋', '晝' to '昼',
        '暈' to '晕', '暉' to '晖', '暢' to '畅', '暫' to '暂', '曆' to '历', '曉' to '晓', '曖' to '暧',
        '曠' to '旷', '曬' to '晒', '書' to '书', '會' to '会', '朧' to '胧', '東' to '东', '條' to '条',
        '來' to '来', '楊' to '杨', '極' to '极', '構' to '构', '槍' to '枪', '楓' to '枫', '葉' to '叶',
        '夢' to '梦', '樓' to '楼', '樂' to '乐', '標' to '标', '樹' to '树', '橋' to '桥', '機' to '机',
        '橫' to '横', '櫻' to '樱', '欄' to '栏', '權' to '权', '歡' to '欢', '歐' to '欧', '歲' to '岁',
        '歷' to '历', '歸' to '归', '殘' to '残', '毀' to '毁', '畢' to '毕', '氣' to '气', '漢' to '汉',
        '沒' to '没', '溝' to '沟', '溫' to '温', '滄' to '沧', '滅' to '灭', '滋' to '滋', '滾' to '滚',
        '滿' to '满', '漁' to '渔', '漂' to '漂', '漆' to '漆', '漏' to '漏', '演' to '演', '漠' to '漠',
        '漫' to '漫', '漲' to '涨', '漸' to '渐', '漿' to '浆', '潔' to '洁', '潛' to '潜', '潤' to '润',
        '潮' to '潮', '潰' to '溃', '澀' to '涩', '澄' to '澄', '澆' to '浇', '濁' to '浊', '濃' to '浓',
        '濕' to '湿', '濟' to '济', '濤' to '涛', '濫' to '滥', '濱' to '滨', '濺' to '溅', '濾' to '滤',
        '瀉' to '泻', '瀏' to '浏', '瀑' to '瀑', '瀕' to '濒', '瀟' to '潇', '瀠' to '瀠', '灣' to '湾',
        '災' to '灾', '為' to '为', '烏' to '乌', '煙' to '烟', '無' to '无', '煉' to '炼', '煥' to '焕',
        '煩' to '烦', '熱' to '热', '燈' to '灯', '燒' to '烧', '燙' to '烫', '營' to '营', '燦' to '灿',
        '燭' to '烛', '爆' to '爆', '爍' to '烁', '爐' to '炉', '爛' to '烂', '爭' to '争', '為' to '为',
        '愛' to '爱', '爺' to '爷', '牆' to '墙', '牘' to '牍', '牽' to '牵', '犧' to '牺', '狀' to '状',
        '狹' to '狭', '獨' to '独', '獄' to '狱', '獅' to '狮', '獎' to '奖', '獲' to '获', '獵' to '猎',
        '獸' to '兽', '獻' to '献', '瑪' to '玛', '現' to '现', '瑣' to '琐', '瑤' to '瑶', '瑩' to '莹',
        '環' to '环', '璽' to '玺', '瓊' to '琼', '電' to '电', '畫' to '画', '暢' to '畅', '異' to '异',
        '當' to '当', '疊' to '叠', '療' to '疗', '癡' to '痴', '癢' to '痒', '癱' to '瘫', '發' to '发',
        '皚' to '皑', '皺' to '皱', '盞' to '盏', '監' to '监', '盤' to '盘', '盧' to '卢', '盡' to '尽',
        '眾' to '众', '睜' to '睁', '睡' to '睡', '瞞' to '瞒', '瞭' to '了', '瞧' to '瞧', '矚' to '瞩',
        '矯' to '矫', '碼' to '码', '確' to '确', '礙' to '碍', '礦' to '矿', '礫' to '砾', '禮' to '礼',
        '禱' to '祷', '禍' to '祸', '禦' to '御', '禪' to '禅', '離' to '离', '禿' to '秃', '種' to '种',
        '稱' to '称', '積' to '积', '穎' to '颖', '穆' to '穆', '穩' to '稳', '窮' to '穷', '窯' to '窑',
        '窺' to '窥', '竅' to '窍', '競' to '竞', '筆' to '笔', '箏' to '筝', '策' to '策', '築' to '筑',
        '簡' to '简', '算' to '算', '箋' to '笺', '節' to '节', '範' to '范', '篇' to '篇', '籃' to '篮',
        '籌' to '筹', '簽' to '签', '籠' to '笼', '籟' to '籁', '紛' to '纷', '純' to '纯', '紙' to '纸',
        '級' to '级', '納' to '纳', '紐' to '纽', '紓' to '纾', '線' to '线', '細' to '细', '紳' to '绅',
        '織' to '织', '終' to '终', '組' to '组', '結' to '结', '絕' to '绝', '絡' to '络', '給' to '给',
        '統' to '统', '絲' to '丝', '經' to '经', '綜' to '综', '綠' to '绿', '維' to '维', '綿' to '绵',
        '緊' to '紧', '緋' to '绯', '緒' to '绪', '續' to '续', '綺' to '绮', '綻' to '绽', '綴' to '缀',
        '編' to '编', '緩' to '缓', '緬' to '缅', '緯' to '纬', '練' to '练', '縛' to '缚', '縫' to '缝',
        '縮' to '缩', '縱' to '纵', '縷' to '缕', '總' to '总', '績' to '绩', '繁' to '繁', '繞' to '绕',
        '繪' to '绘', '繭' to '茧', '繹' to '绎', '繼' to '继', '纏' to '缠', '纖' to '纤', '纜' to '缆',
        '網' to '网', '羅' to '罗', '罰' to '罚', '罷' to '罢', '羈' to '羁', '義' to '义', '習' to '习',
        '翹' to '翘', '翻' to '翻', '翼' to '翼', '耀' to '耀', '聖' to '圣', '聞' to '闻', '聯' to '联',
        '聰' to '聪', '聲' to '声', '職' to '职', '聽' to '听', '肅' to '肃', '勝' to '胜', '脈' to '脉',
        '脫' to '脱', '腦' to '脑', '腳' to '脚', '臉' to '脸', '騰' to '腾', '臟' to '脏', '臨' to '临',
        '臺' to '台', '與' to '与', '興' to '兴', '舉' to '举', '舊' to '旧', '艙' to '舱', '艦' to '舰',
        '艱' to '艰', '艷' to '艳', '藝' to '艺', '節' to '节', '芻' to '刍', '榮' to '荣', '蕩' to '荡',
        '夢' to '梦', '蒼' to '苍', '蘇' to '苏', '萬' to '万', '落' to '落', '葉' to '叶', '著' to '著',
        '藍' to '蓝', '藏' to '藏', '藥' to '药', '蕾' to '蕾', '蘊' to '蕴', '薔' to '蔷', '蘭' to '兰',
        '處' to '处', '虛' to '虚', '號' to '号', '虧' to '亏', '蟲' to '虫', '雖' to '虽', '蝕' to '蚀',
        '螢' to '萤', '融' to '融', '蟬' to '蝉', '蝶' to '蝶', '補' to '补', '裝' to '装', '裡' to '里',
        '製' to '制', '複' to '复', '褲' to '裤', '襲' to '袭', '見' to '见', '規' to '规', '視' to '视',
        '親' to '亲', '覺' to '觉', '覽' to '览', '觀' to '观', '解' to '解', '觸' to '触', '訂' to '订',
        '計' to '计', '訊' to '讯', '討' to '讨', '訓' to '训', '託' to '托', '記' to '记', '訟' to '讼',
        '訪' to '访', '設' to '设', '許' to '许', '訴' to '诉', '診' to '诊', '註' to '注', '證' to '证',
        '評' to '评', '詞' to '词', '詠' to '咏', '詢' to '询', '試' to '试', '詩' to '诗', '話' to '话',
        '該' to '该', '詳' to '详', '誇' to '夸', '認' to '认', '誕' to '诞', '誘' to '诱', '語' to '语',
        '誠' to '诚', '誤' to '误', '說' to '说', '誰' to '谁', '課' to '课', '調' to '调', '談' to '谈',
        '請' to '请', '諒' to '谅', '論' to '论', '諸' to '诸', '諾' to '诺', '謀' to '谋', '謂' to '谓',
        '謎' to '谜', '謝' to '谢', '謠' to '谣', '謙' to '谦', '講' to '讲', '證' to '证', '議' to '议',
        '護' to '护', '譽' to '誉', '讀' to '读', '變' to '变', '讓' to '让', '讚' to '赞', '豐' to '丰',
        '貝' to '贝', '貞' to '贞', '負' to '负', '財' to '财', '責' to '责', '賢' to '贤', '敗' to '败',
        '貨' to '货', '質' to '质', '貪' to '贪', '貧' to '贫', '購' to '购', '貫' to '贯', '貴' to '贵',
        '買' to '买', '費' to '费', '貼' to '贴', '貿' to '贸', '賀' to '贺', '資' to '资', '賞' to '赏',
        '賜' to '赐', '賠' to '赔', '賦' to '赋', '賭' to '赌', '賴' to '赖', '賺' to '赚', '賽' to '赛',
        '贈' to '赠', '贊' to '赞', '贏' to '赢', '贖' to '赎', '趙' to '赵', '趕' to '赶', '趨' to '趋',
        '跡' to '迹', '踐' to '践', '踴' to '踊', '踏' to '踏', '蹤' to '踪', '躍' to '跃', '車' to '车',
        '軌' to '轨', '軍' to '军', '軒' to '轩', '軟' to '软', '較' to '较', '載' to '载', '輔' to '辅',
        '輕' to '轻', '輛' to '辆', '輝' to '辉', '輩' to '辈', '輪' to '轮', '輸' to '输', '轉' to '转',
        '轟' to '轰', '辭' to '辞', '辯' to '辩', '邊' to '边', '遼' to '辽', '達' to '达', '遷' to '迁',
        '過' to '过', '邁' to '迈', '運' to '运', '還' to '还', '這' to '这', '進' to '进', '遠' to '远',
        '違' to '违', '連' to '连', '遲' to '迟', '適' to '适', '選' to '选', '遺' to '遗', '遙' to '遥',
        '鄧' to '邓', '鄭' to '郑', '鄰' to '邻', '鬱' to '郁', '醜' to '丑', '醫' to '医', '釋' to '释',
        '釐' to '厘', '針' to '针', '釣' to '钓', '鈴' to '铃', '銀' to '银', '銅' to '铜', '銘' to '铭',
        '銷' to '销', '鋒' to '锋', '鋼' to '钢', '錄' to '录', '錢' to '钱', '錦' to '锦', '錯' to '错',
        '鍋' to '锅', '鍵' to '键', '鍾' to '钟', '鎖' to '锁', '鎮' to '镇', '鏡' to '镜', '鐘' to '钟',
        '鐵' to '铁', '鑄' to '铸', '鑒' to '鉴', '鑰' to '钥', '鑲' to '镶', '長' to '长', '門' to '门',
        '閃' to '闪', '閉' to '闭', '問' to '问', '閒' to '闲', '間' to '间', '悶' to '闷', '鬧' to '闹',
        '聞' to '闻', '閱' to '阅', '閣' to '阁', '闊' to '阔', '關' to '关', '闡' to '阐', '隊' to '队',
        '陽' to '阳', '陰' to '阴', '陣' to '阵', '階' to '阶', '際' to '际', '陸' to '陆', '陳' to '陈',
        '險' to '险', '隨' to '随', '隱' to '隐', '隻' to '只', '雙' to '双', '雜' to '杂', '雞' to '鸡',
        '離' to '离', '難' to '难', '電' to '电', '霧' to '雾', '靈' to '灵', '靜' to '静', '響' to '响',
        '頁' to '页', '頂' to '顶', '項' to '项', '順' to '顺', '須' to '须', '頑' to '顽', '顧' to '顾',
        '頓' to '顿', '頒' to '颁', '頌' to '颂', '預' to '预', '領' to '领', '頗' to '颇', '頻' to '频',
        '題' to '题', '額' to '额', '顏' to '颜', '願' to '愿', '顛' to '颠', '類' to '类', '顫' to '颤',
        '顯' to '显', '風' to '风', '飄' to '飘', '飛' to '飞', '飢' to '饥', '飯' to '饭', '飲' to '饮',
        '飾' to '饰', '飽' to '饱', '養' to '养', '餘' to '余', '館' to '馆', '馬' to '马', '馳' to '驰',
        '馴' to '驯', '駁' to '驳', '駐' to '驻', '駕' to '驾', '駛' to '驶', '驕' to '骄', '驗' to '验',
        '驚' to '惊', '驛' to '驿', '驟' to '骤', '體' to '体', '髮' to '发', '鬆' to '松', '鬧' to '闹',
        '鬱' to '郁', '魂' to '魂', '魅' to '魅', '魔' to '魔', '魚' to '鱼', '鮮' to '鲜', '鯨' to '鲸',
        '鳥' to '鸟', '鳳' to '凤', '鳴' to '鸣', '鴉' to '鸦', '鷗' to '鸥', '鴻' to '鸿', '鶴' to '鹤',
        '鷹' to '鹰', '麥' to '麦', '麵' to '面', '黃' to '黄', '點' to '点', '黨' to '党', '鼓' to '鼓',
        '齊' to '齐', '齒' to '齿', '齡' to '龄', '龍' to '龙', '龜' to '龟'
    )

    private val tradToSimpTransliterator: Transliterator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
        } else {
            null
        }
    }

    internal fun toSimplifiedChinese(text: String): String {
        if (text.isBlank()) return text
        val icu = runCatching { tradToSimpTransliterator?.transliterate(text) }.getOrNull()
        if (!icu.isNullOrEmpty()) return icu
        // Fallback 映射：避免 Android 8-9 或离线单测无法调用 ICU 时漏转常见繁体字
        val sb = StringBuilder(text.length)
        var changed = false
        for (ch in text) {
            val mapped = FALLBACK_TRAD_TO_SIMP[ch]
            if (mapped != null) {
                sb.append(mapped)
                changed = true
            } else {
                sb.append(ch)
            }
        }
        return if (changed) sb.toString() else text
    }

    private val fetchExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "slh-fetch").apply { isDaemon = true }
    }

    private val SPOTIFY_NOISE_SUFFIX_REGEX = Regex(
        """(?i)(?:\s*[-–—]\s*(?:\d{4}\s+)?(?:remaster(?:ed)?|mono|stereo|single\s+version|album\s+version|radio\s+edit|explicit).*$|\s*[(\[](?:remaster(?:ed)?(?:\s+\d{4})?|feat\.?[^)\]]*|ft\.?[^)\]]*|official\s+audio|official\s+video|explicit)[)\]])"""
    )

    private fun cleanAuxText(text: String, orig: String): String {
        val t = text.trim()
        if (t.isBlank() || t == "//" || t == "/" || t == "-") return ""
        if (t.equals(orig.trim(), ignoreCase = true)) return ""
        return t
    }

    /**
     * 按用户展示偏好对歌词进行后处理：
     * 1. 副行内容策略（智能双行 / 仅中文翻译 / 粤拼与罗马音 / 三行全显）；
     * 2. 双语排版模式（原文+副行 / 副行优先 / 仅副行 / 仅原文）；
     * 3. 简体中文输出（繁转简，同时转换整行文本、翻译与逐字音节）。
     */
    fun applyDisplayPreferences(result: LyricsResult, config: HookConfig): LyricsResult {
        val mode = config.effectiveBilingualMode
        val secMode = config.secondaryMode
        val simp = config.convertToSimplified

        val transformedLines = result.lines.map { line ->
            val raw = line.words
            val parts = raw.split("\n", limit = 2)
            val rawOrig = parts[0].trim()
            val rawTrans = line.translation.ifBlank { parts.getOrNull(1).orEmpty() }
            val rawRoma = line.romanization

            val orig = if (simp) toSimplifiedChinese(rawOrig) else rawOrig
            val trans = cleanAuxText(if (simp) toSimplifiedChinese(rawTrans) else rawTrans, orig)
            val roma = cleanAuxText(if (simp) toSimplifiedChinese(rawRoma) else rawRoma, orig)

            val secondaryLines = when (secMode) {
                SecondaryContentMode.SMART -> listOfNotNull(trans.ifBlank { roma }.ifBlank { null })
                SecondaryContentMode.TRANSLATION_ONLY -> listOfNotNull(trans.ifBlank { null })
                SecondaryContentMode.ROMANIZATION_ONLY -> listOfNotNull(roma.ifBlank { null })
                SecondaryContentMode.BOTH -> buildList {
                    if (roma.isNotBlank()) add(roma)
                    if (trans.isNotBlank() && trans != roma) add(trans)
                }
            }
            val secondaryJoined = secondaryLines.joinToString("\n")

            val (formattedWords, keepSyllables) = when (mode) {
                BilingualMode.ORIGINAL_FIRST -> {
                    val text = if (secondaryJoined.isNotBlank()) "$orig\n$secondaryJoined" else orig
                    text to true
                }
                BilingualMode.TRANSLATION_FIRST -> {
                    if (secondaryJoined.isNotBlank()) {
                        "$secondaryJoined\n$orig" to false
                    } else {
                        orig to true
                    }
                }
                BilingualMode.TRANSLATION_ONLY -> {
                    if (secondaryJoined.isNotBlank()) {
                        secondaryJoined to false
                    } else {
                        orig to true
                    }
                }
                BilingualMode.ORIGINAL_ONLY -> {
                    orig to true
                }
            }

            val finalSyllables = when {
                !keepSyllables || line.syllables.isEmpty() -> emptyList()
                simp -> line.syllables.map { syl -> syl.copy(text = toSimplifiedChinese(syl.text)) }
                else -> line.syllables
            }

            val outTrans = if (mode == BilingualMode.ORIGINAL_ONLY) "" else when (secMode) {
                SecondaryContentMode.ROMANIZATION_ONLY -> ""
                else -> trans
            }
            val outRoma = if (mode == BilingualMode.ORIGINAL_ONLY) "" else when (secMode) {
                SecondaryContentMode.TRANSLATION_ONLY -> ""
                else -> roma
            }

            line.copy(
                words = formattedWords,
                syllables = finalSyllables,
                translation = outTrans,
                romanization = outRoma
            )
        }
        return result.copy(lines = transformedLines)
    }

    internal fun cleanTrackTitleForSearch(title: String): String {
        val simp = toSimplifiedChinese(title).trim()
        if (simp.isBlank()) return ""
        val cleaned = simp.replace(SPOTIFY_NOISE_SUFFIX_REGEX, "").trim()
        return cleaned.ifBlank { simp }
    }

    internal fun buildSearchKeyword(meta: TrackInfo): String {
        val t = cleanTrackTitleForSearch(meta.title)
        val a = toSimplifiedChinese(meta.artist).trim()
        return listOf(t, a).filter { it.isNotBlank() }.joinToString(" ")
    }

    internal fun isUsableLyrics(result: LyricsResult?): Boolean {
        if (result == null || result.lines.isEmpty()) return false
        val nonBlank = result.lines.map { it.words.trim() }.filter { it.isNotEmpty() }
        if (nonBlank.isEmpty()) return false
        if (nonBlank.size <= 3) {
            val joined = toSimplifiedChinese(nonBlank.joinToString(" ")).lowercase()
            if (PLACEHOLDER_PHRASES.any { joined.contains(it) }) return false
            if (nonBlank.size <= 2 && (joined == "instrumental" || joined == "no lyrics")) return false
        }
        return true
    }

    internal fun scoreCandidate(
        meta: TrackInfo,
        candTitle: String,
        candArtist: String,
        candDurationMs: Long
    ): Int {
        val wantTitle = toSimplifiedChinese(meta.title).lowercase()
        val wantArtist = toSimplifiedChinese(meta.artist).lowercase()
        val gotTitle = toSimplifiedChinese(candTitle).lowercase()
        val gotArtist = toSimplifiedChinese(candArtist).lowercase()

        var score = 0

        // 1. 强惩罚：伴奏 / 纯音乐 / Cover / Live / DJ 等非原曲版本（除非原曲名本身包含该词）
        for (tag in UNWANTED_VERSION_TAGS) {
            if (gotTitle.contains(tag) && !wantTitle.contains(tag)) {
                score += 500_000
                break
            }
        }

        // 2. 歌手匹配惩罚：防止翻唱/同名异曲因时长接近抢占原唱
        if (wantArtist.isNotBlank() && gotArtist.isNotBlank()) {
            val wantTokens = wantArtist.split(Regex("""[/,&、\s]+""")).filter { it.length >= 2 }
            val artistMatched = gotArtist.contains(wantArtist) ||
                wantArtist.contains(gotArtist) ||
                wantTokens.any { gotArtist.contains(it) }
            if (!artistMatched) {
                score += 120_000
            }
        }

        // 3. 歌名匹配加权
        val cleanWantTitle = wantTitle.replace(Regex("""[\s\p{Punct}（）()【】\[\]]+"""), "")
        val cleanGotTitle = gotTitle.replace(Regex("""[\s\p{Punct}（）()【】\[\]]+"""), "")
        if (cleanWantTitle.isNotBlank() && cleanGotTitle.isNotBlank()) {
            if (cleanGotTitle != cleanWantTitle && !cleanGotTitle.contains(cleanWantTitle) && !cleanWantTitle.contains(cleanGotTitle)) {
                score += 80_000
            }
        }

        // 4. 时长差（毫秒，最多计 60 秒）
        if (meta.durationMs > 0L && candDurationMs > 0L) {
            score += abs(candDurationMs - meta.durationMs).coerceAtMost(60_000L).toInt()
        }

        return score
    }

    /**
     * 优先级感知并发竞速算法（Hedged Parallel Racing）：
     * - 同时并行请求所有已启用的歌词源，彻底消除串行等待累加延迟；
     * - 若最高优先级源率先命中，零等待立即返回；
     * - 若低优先级源率先命中，仅等待极短宽限窗口（默认 450ms）给更高优先级源，超时即立刻返回已就绪歌词。
     */
    internal fun raceSourcesByPriority(
        active: List<LyricsSource>,
        graceWindowMs: Long = 450L,
        totalTimeoutMs: Long = 4200L,
        fetcher: (LyricsSource) -> LyricsResult?
    ): FetchTraceResult {
        if (active.isEmpty()) return FetchTraceResult(null, emptyList())
        if (active.size == 1) {
            val src = active[0]
            val t0 = System.currentTimeMillis()
            val res = runCatching { fetcher(src) }.getOrNull()
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            return if (isUsableLyrics(res) && res != null) {
                FetchTraceResult(res, listOf(SourceAttempt(src, true, res.lines.size, elapsed)))
            } else {
                FetchTraceResult(null, listOf(SourceAttempt(src, false, 0, elapsed)))
            }
        }

        val n = active.size
        val results = arrayOfNulls<LyricsResult>(n)
        val done = BooleanArray(n)
        val elapsedArr = LongArray(n)
        val lock = Object()
        val startMs = System.currentTimeMillis()

        for (i in 0 until n) {
            val src = active[i]
            fetchExecutor.execute {
                val t0 = System.currentTimeMillis()
                val res = runCatching { fetcher(src) }.getOrNull()
                val usable = if (isUsableLyrics(res)) res else null
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                synchronized(lock) {
                    results[i] = usable
                    elapsedArr[i] = dt
                    done[i] = true
                    lock.notifyAll()
                }
            }
        }

        val totalDeadline = startMs + totalTimeoutMs
        var graceDeadline = Long.MAX_VALUE
        var winnerIdx = -1

        synchronized(lock) {
            while (true) {
                val now = System.currentTimeMillis()
                var bestIdx = -1
                for (i in 0 until n) {
                    if (done[i] && results[i] != null) {
                        bestIdx = i
                        break
                    }
                }

                val allDone = done.all { it }
                if (bestIdx >= 0) {
                    var higherPending = false
                    for (j in 0 until bestIdx) {
                        if (!done[j]) {
                            higherPending = true
                            break
                        }
                    }
                    if (!higherPending) {
                        winnerIdx = bestIdx
                        break
                    }
                    if (graceDeadline == Long.MAX_VALUE) {
                        graceDeadline = minOf(totalDeadline, now + graceWindowMs)
                    }
                    if (now >= graceDeadline) {
                        winnerIdx = bestIdx
                        break
                    }
                }

                if (allDone || now >= totalDeadline) {
                    winnerIdx = bestIdx
                    break
                }

                val waitUntil = minOf(totalDeadline, graceDeadline)
                val waitMs = (waitUntil - now).coerceAtLeast(1L)
                runCatching { lock.wait(waitMs) }
            }

            val totalNow = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            val attempts = (0 until n).map { i ->
                val hit = done[i] && results[i] != null
                val dt = if (done[i]) elapsedArr[i] else totalNow
                SourceAttempt(active[i], hit, results[i]?.lines?.size ?: 0, dt)
            }
            val winner = if (winnerIdx >= 0) results[winnerIdx] else null
            return FetchTraceResult(winner, attempts)
        }
    }

    fun fetchWithTrace(meta: TrackInfo, config: HookConfig): FetchTraceResult {
        val active = config.activeSources()
        if (active.isEmpty()) return FetchTraceResult(null, emptyList())

        val needSecondary = config.effectiveBilingualMode.needsTranslation
        val rawTrace = raceSourcesByPriority(active) { source ->
            when (source) {
                LyricsSource.NETEASE -> fetchNetEase(meta, needSecondary)
                LyricsSource.QQ -> QqMusicLyricsProvider.fetch(meta, needSecondary)
                LyricsSource.KUGOU -> KuGouLyricsProvider.fetch(meta, needSecondary)
                LyricsSource.LRCLIB -> fetchLrcLib(meta)
            }
        }
        val processed = rawTrace.result?.let { applyDisplayPreferences(it, config) }
        return FetchTraceResult(processed, rawTrace.attempts)
    }

    /**
     * 供配置端「连通性测试」使用：同时支持 Spotify 分享链接 / URI / Track ID / 「歌名 歌手」直接测试。
     */
    fun testFetch(rawInput: String, config: HookConfig): TestFetchReport {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            return TestFetchReport(success = false, queryLabel = "", errorMessage = "请输入歌名、Spotify 分享链接或 Track ID")
        }
        val tStart = System.currentTimeMillis()
        val extractedTrackId = SPOTIFY_TRACK_URL_REGEX.find(trimmed)?.groupValues?.get(1)
            ?: trimmed.takeIf { RAW_TRACK_ID_REGEX.matches(it) }

        val meta = if (extractedTrackId != null) {
            resolveTrackInfo(extractedTrackId, null)
                ?: return TestFetchReport(
                    success = false,
                    queryLabel = trimmed,
                    totalElapsedMs = (System.currentTimeMillis() - tStart).coerceAtLeast(0L),
                    errorMessage = "无法解析 Spotify 曲目信息 (trackId=$extractedTrackId)，可尝试直接输入「歌名 歌手」"
                )
        } else {
            val dashSplit = trimmed.split(Regex("\\s+-\\s+"), limit = 2)
            if (dashSplit.size == 2) {
                TrackInfo("", dashSplit[0].trim(), dashSplit[1].trim(), 0L)
            } else {
                TrackInfo("", trimmed, "", 0L)
            }
        }

        val trace = fetchWithTrace(meta, config)
        val totalMs = (System.currentTimeMillis() - tStart).coerceAtLeast(0L)
        val hit = trace.result?.withOffset(config.globalOffsetMs.toLong())
        if (hit == null) {
            return TestFetchReport(
                success = false,
                queryLabel = trimmed,
                trackTitle = meta.title,
                trackArtist = meta.artist,
                totalElapsedMs = totalMs,
                attempts = trace.attempts,
                errorMessage = if (config.activeSources().isEmpty()) {
                    "当前未启用任何歌词源，请在上方开启至少一个平台"
                } else {
                    "全部已启用歌词源均未命中（${meta.title}）"
                }
            )
        }

        val syncMode = when {
            hit.hasSyllables() -> "逐字同步"
            hit.isSynced -> "逐行同步"
            else -> "纯文本"
        }
        return TestFetchReport(
            success = true,
            queryLabel = trimmed,
            trackTitle = meta.title,
            trackArtist = meta.artist,
            provider = hit.provider,
            syncMode = syncMode,
            lineCount = hit.lines.size,
            hasSyllables = hit.hasSyllables(),
            totalElapsedMs = totalMs,
            attempts = trace.attempts,
            previewLines = hit.lines.take(18)
        )
    }

    fun fetchByPriority(meta: TrackInfo, config: HookConfig): LyricsResult? =
        fetchWithTrace(meta, config).result

    fun fetchReplacementJson(
        trackId: String,
        cachedMeta: TrackInfo?,
        authHeader: String?,
        originalBody: String?,
        config: HookConfig
    ): Pair<String, String>? {
        if (config.useCustomHost && config.customHost.isNotBlank()) {
            val host = config.customHost.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
            val url = "https://$host/color-lyrics/v2/track/$trackId?format=json&market=from_token"
            val headers = buildMap {
                put("User-Agent", "Spotify/8.9.0 Android")
                if (!authHeader.isNullOrBlank()) put("Authorization", authHeader)
            }
            val body = httpGet(url, headers)
            if (!body.isNullOrBlank() && body.contains("\"lyrics\"")) {
                return body to "CustomHost($host)"
            }
        }

        val meta = cachedMeta?.takeIf { it.title.isNotBlank() }
            ?: resolveTrackInfo(trackId, authHeader)
            ?: return null

        val trace = fetchWithTrace(meta, config)
        val fetched = trace.result ?: return null

        val colorsObj = if (config.preserveOriginalColors && !originalBody.isNullOrBlank()) {
            runCatching { JSONObject(originalBody).optJSONObject("colors") }.getOrNull()
        } else {
            null
        }

        val rebuilt = buildSpotifyColorLyricsV2(fetched, colorsObj)
        return rebuilt to "${fetched.provider} (${meta.title}, ${fetched.lines.size} 行)\n链路: ${trace.formatChain()}"
    }

    fun resolveTrackInfo(trackId: String, authHeader: String?): TrackInfo? {
        if (!authHeader.isNullOrBlank()) {
            val apiJson = httpGet(
                "https://api.spotify.com/v1/tracks/$trackId",
                mapOf("Authorization" to authHeader)
            )
            if (!apiJson.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(apiJson)
                    val title = obj.optString("name")
                    val artistsArr = obj.optJSONArray("artists")
                    val artists = buildList {
                        if (artistsArr != null) {
                            for (i in 0 until artistsArr.length()) {
                                val name = artistsArr.optJSONObject(i)?.optString("name").orEmpty()
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }.joinToString(" ")
                    val durationMs = obj.optLong("duration_ms", 0L)
                    if (title.isNotBlank()) {
                        return TrackInfo(trackId, title, artists, durationMs)
                    }
                }
            }
        }

        val encoded = URLEncoder.encode("https://open.spotify.com/track/$trackId", "UTF-8")
        val oembed = httpGet("https://open.spotify.com/oembed?url=$encoded") ?: return null
        return runCatching {
            val rawTitle = JSONObject(oembed).optString("title")
            if (rawTitle.isBlank()) return null
            val parts = rawTitle.split(" - ", limit = 2)
            val title = parts[0].trim()
            val artist = if (parts.size > 1) {
                parts[1].replace(Regex("(?i)song and lyrics by\\s*"), "").trim()
            } else {
                ""
            }
            TrackInfo(trackId, title, artist, 0L)
        }.getOrNull()
    }

    fun searchCandidates(keyword: String, sources: List<LyricsSource>): List<SearchCandidate> {
        val q = toSimplifiedChinese(keyword).trim()
        if (q.isBlank() || sources.isEmpty()) return emptyList()
        if (sources.size == 1) {
            return searchSingleSourceCandidates(q, sources[0])
        }
        val futures = sources.map { src ->
            CompletableFuture.supplyAsync({ searchSingleSourceCandidates(q, src) }, fetchExecutor)
        }
        val out = mutableListOf<SearchCandidate>()
        for (f in futures) {
            val found = runCatching { f.get(4000L, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
            out.addAll(found)
        }
        return out
    }

    private fun searchSingleSourceCandidates(q: String, src: LyricsSource): List<SearchCandidate> {
        return runCatching {
            when (src) {
                LyricsSource.NETEASE -> searchNetEaseCandidates(q, limit = 8)
                LyricsSource.QQ -> QqMusicLyricsProvider.searchCandidates(q, pageSize = 8)
                LyricsSource.KUGOU -> KuGouLyricsProvider.searchCandidates(q, pageSize = 8)
                LyricsSource.LRCLIB -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    fun fetchLyricsForCandidate(candidate: SearchCandidate, enableBilingual: Boolean): LyricsResult? {
        return runCatching {
            when (candidate.source) {
                LyricsSource.NETEASE -> candidate.id.toLongOrNull()?.let { fetchNetEaseById(it, enableBilingual) }
                LyricsSource.QQ -> QqMusicLyricsProvider.fetchCandidate(candidate, enableBilingual)
                LyricsSource.KUGOU -> KuGouLyricsProvider.fetchCandidate(candidate, enableBilingual)
                LyricsSource.LRCLIB -> fetchLrcLib(TrackInfo("", candidate.title, candidate.artist, candidate.durationMs))
            }
        }.getOrNull()
    }

    private fun searchNetEaseCandidates(keyword: String, limit: Int = 8): List<SearchCandidate> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val searchRaw = httpGet(
            "https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=$limit",
            headers
        ) ?: return emptyList()

        return runCatching {
            val songs = JSONObject(searchRaw)
                .optJSONObject("result")
                ?.optJSONArray("songs") ?: return emptyList()
            val list = mutableListOf<SearchCandidate>()
            for (i in 0 until songs.length()) {
                val item = songs.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                val name = item.optString("name")
                if (id <= 0L || name.isBlank()) continue
                val artistsArr = item.optJSONArray("artists")
                val artist = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.joinToString("/")
                val album = item.optJSONObject("album")?.optString("name").orEmpty()
                val dur = item.optLong("duration", 0L)
                list.add(SearchCandidate(LyricsSource.NETEASE, id.toString(), name, artist, album, dur))
            }
            list
        }.getOrDefault(emptyList())
    }

    internal fun parseNetEaseLyricPayload(lyricRaw: String, enableSecondary: Boolean): LyricsResult? {
        return runCatching {
            val root = JSONObject(lyricRaw)
            val yrc = root.optJSONObject("yrc")?.optString("lyric").orEmpty()
            val lrc = root.optJSONObject("lrc")?.optString("lyric").orEmpty()
            val tLrc = root.optJSONObject("tlyric")?.optString("lyric").orEmpty()
            val yRomaLrc = root.optJSONObject("yromalrc")?.optString("lyric").orEmpty()
            val romaLrc = root.optJSONObject("romalrc")?.optString("lyric").orEmpty()
            if (yrc.isBlank() && lrc.isBlank()) return@runCatching null

            val yrcLines = if (yrc.isNotBlank()) parseYrc(yrc) else emptyList()
            val mainLines = if (yrcLines.isNotEmpty()) yrcLines else parseLrc(lrc)
            if (mainLines.isEmpty()) return@runCatching null

            val finalLines = if (enableSecondary && (tLrc.isNotBlank() || yRomaLrc.isNotBlank() || romaLrc.isNotBlank())) {
                val transLines = if (tLrc.isNotBlank()) parseLrc(tLrc) else emptyList()
                val romaLines = when {
                    yRomaLrc.isNotBlank() -> parseYrc(yRomaLrc).ifEmpty { parseLrc(yRomaLrc) }
                    romaLrc.isNotBlank() -> parseLrc(romaLrc)
                    else -> emptyList()
                }
                mergeLyricsExtras(mainLines, transLines, romaLines)
            } else {
                mainLines
            }

            LyricsResult(
                provider = "NetEase Cloud Music",
                isSynced = finalLines.any { it.startTimeMs > 0L },
                lines = finalLines
            )
        }.getOrNull()
    }

    private fun fetchNetEaseById(songId: Long, enableBilingual: Boolean): LyricsResult? {
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val lyricRaw = httpGet(
            "https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=1&yv=1&rv=1&yrv=1",
            headers
        ) ?: return null

        return parseNetEaseLyricPayload(lyricRaw, enableBilingual)
    }

    fun fetchNetEase(meta: TrackInfo, enableBilingual: Boolean): LyricsResult? {
        val keyword = buildSearchKeyword(meta)
        if (keyword.isBlank()) return null
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val headers = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://music.163.com/"
        )
        val searchRaw = httpGet(
            "https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=8",
            headers
        ) ?: return null

        val rankedIds = runCatching {
            val songs = JSONObject(searchRaw)
                .optJSONObject("result")
                ?.optJSONArray("songs") ?: return null
            if (songs.length() == 0) return null

            val list = mutableListOf<Pair<Long, Int>>()
            for (i in 0 until songs.length()) {
                val item = songs.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                if (id <= 0L) continue
                val name = item.optString("name")
                val artistsArr = item.optJSONArray("artists")
                val artist = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.joinToString("/")
                val dur = item.optLong("duration", 0L)
                list.add(id to scoreCandidate(meta, name, artist, dur))
            }
            list.sortedBy { it.second }.map { it.first }
        }.getOrNull() ?: return null

        for (songId in rankedIds.take(2)) {
            val lyricRaw = httpGet(
                "https://music.163.com/api/song/lyric?id=$songId&lv=1&tv=1&yv=1&rv=1&yrv=1",
                headers
            ) ?: continue

            val res = parseNetEaseLyricPayload(lyricRaw, enableBilingual)
            if (isUsableLyrics(res)) return res
        }
        return null
    }

    fun fetchLrcLib(meta: TrackInfo): LyricsResult? {
        val url = buildString {
            append("https://lrclib.net/api/get?track_name=")
            append(URLEncoder.encode(cleanTrackTitleForSearch(meta.title).ifBlank { meta.title }, "UTF-8"))
            if (meta.artist.isNotBlank()) {
                append("&artist_name=")
                append(URLEncoder.encode(meta.artist, "UTF-8"))
            }
            if (meta.durationMs > 0L) {
                append("&duration=")
                append(meta.durationMs / 1000L)
            }
        }
        val body = httpGet(url, mapOf("User-Agent" to "SpotifyLyricsHook/1.0")) ?: return null
        return runCatching {
            val obj = JSONObject(body)
            val synced = obj.optString("syncedLyrics")
            val plain = obj.optString("plainLyrics")
            when {
                synced.isNotBlank() -> {
                    val lines = parseLrc(synced)
                    if (lines.isEmpty()) null else LyricsResult("LRCLIB", true, lines)
                }
                plain.isNotBlank() -> {
                    val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        .map { LyricLine(0L, it) }
                    if (lines.isEmpty()) null else LyricsResult("LRCLIB", false, lines)
                }
                else -> null
            }
        }.getOrNull()
    }

    internal fun parseOffsetTag(raw: String): Long {
        val m = OFFSET_TAG_REGEX.find(raw) ?: return 0L
        return m.groupValues[1].toLongOrNull() ?: 0L
    }

    fun parseLrc(raw: String): List<LyricLine> {
        val tagOffset = parseOffsetTag(raw)
        val list = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { line ->
            val matches = TIME_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val words = line.replace(TIME_TAG_REGEX, "").trim()
            if (words.isEmpty()) return@forEach
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100L
                    2 -> frac.toLong() * 10L
                    else -> frac.take(3).toLong()
                }
                list.add(LyricLine((min * 60_000L + sec * 1_000L + ms - tagOffset).coerceAtLeast(0L), words))
            }
        }
        return list.sortedBy { it.startTimeMs }
    }

    fun parseYrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val tagOffset = parseOffsetTag(raw)
        val list = mutableListOf<LyricLine>()
        raw.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || !line.startsWith("[")) return@forEach
            val m = YRC_LINE_REGEX.matchEntire(line) ?: return@forEach
            val lineStart = ((m.groupValues[1].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
            val lineDur = m.groupValues[2].toLongOrNull() ?: 0L
            val content = m.groupValues[3]
            val syls = mutableListOf<LyricSyllable>()
            val sb = StringBuilder()
            YRC_WORD_REGEX.findAll(content).forEach { wm ->
                val wStart = ((wm.groupValues[1].toLongOrNull() ?: 0L) - tagOffset).coerceAtLeast(0L)
                val wDur = (wm.groupValues[2].toLongOrNull() ?: 1L).coerceAtLeast(1L)
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    sb.append(wText)
                    syls.add(LyricSyllable(wStart, wDur, wText))
                }
            }
            val text = sb.toString().trim()
            if (text.isNotEmpty()) {
                val endMs = if (lineDur > 0L) lineStart + lineDur else 0L
                list.add(LyricLine(lineStart, text, endMs, syls))
            }
        }
        return list.sortedBy { it.startTimeMs }
    }

    internal fun mergeLyricsExtras(
        main: List<LyricLine>,
        trans: List<LyricLine>,
        roma: List<LyricLine> = emptyList()
    ): List<LyricLine> {
        if (trans.isEmpty() && roma.isEmpty()) return main
        return main.map { line ->
            val matchedTrans = if (trans.isNotEmpty()) {
                trans.minByOrNull { abs(it.startTimeMs - line.startTimeMs) }
                    ?.takeIf { abs(it.startTimeMs - line.startTimeMs) <= 850L }
                    ?.words?.trim()
                    ?.takeIf { it.isNotBlank() && it != "//" && !it.equals(line.words, ignoreCase = true) }
                    .orEmpty()
            } else {
                ""
            }
            val matchedRoma = if (roma.isNotEmpty()) {
                roma.minByOrNull { abs(it.startTimeMs - line.startTimeMs) }
                    ?.takeIf { abs(it.startTimeMs - line.startTimeMs) <= 850L }
                    ?.words?.trim()
                    ?.takeIf { it.isNotBlank() && it != "//" && !it.equals(line.words, ignoreCase = true) }
                    .orEmpty()
            } else {
                ""
            }
            val secondary = matchedTrans.ifBlank { matchedRoma }
            val mergedWords = if (secondary.isNotBlank()) "${line.words}\n$secondary" else line.words
            line.copy(
                words = mergedWords,
                translation = matchedTrans,
                romanization = matchedRoma
            )
        }
    }

    private fun buildSpotifyColorLyricsV2(result: LyricsResult, originalColors: JSONObject?): String {
        val linesArray = JSONArray()
        for (line in result.lines) {
            linesArray.put(JSONObject().apply {
                put("startTimeMs", line.startTimeMs.toString())
                put("words", line.words)
                put("syllables", JSONArray())
                put("endTimeMs", "0")
            })
        }

        val lyricsObj = JSONObject().apply {
            put("syncType", if (result.isSynced) "LINE_SYNCED" else "UNSYNCED")
            put("lines", linesArray)
            put("provider", result.provider)
            put("providerLyricsId", "slh-hook")
            put("providerDisplayName", "${result.provider} (Lyrics Hook)")
            put("syncLyricsUri", "")
            put("isDenseTypeface", false)
            put("alternatives", JSONArray())
            put("language", "zh")
            put("isRtlLanguage", false)
            put("fullscreenAction", "FULLSCREEN_LYRICS")
        }

        val colorsObj = originalColors ?: JSONObject().apply {
            put("background", -13619152)
            put("text", -1)
            put("highlightText", -1)
        }

        return JSONObject().apply {
            put("lyrics", lyricsObj)
            put("colors", colorsObj)
            put("hasVocalRemoval", false)
        }.toString()
    }

    private fun readResponseBody(conn: HttpURLConnection): String {
        val isGzip = conn.contentEncoding?.contains("gzip", ignoreCase = true) == true
        val stream = if (isGzip) GZIPInputStream(conn.inputStream) else conn.inputStream
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    internal fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1800
                readTimeout = 2500
                setRequestProperty("Accept-Encoding", "gzip")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode !in 200..299) return null
            readResponseBody(conn)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    internal fun httpPostJson(
        urlStr: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap()
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            val payload = jsonBody.toByteArray(Charsets.UTF_8)
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 1800
                readTimeout = 2500
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Content-Length", payload.size.toString())
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.outputStream.use { it.write(payload) }
            if (conn.responseCode !in 200..299) return null
            readResponseBody(conn)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
