package io.github.spotifylyricshook.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

enum class LyricsSource(
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val tag: String
) {
    NETEASE("网易云音乐", "网易云", "中文 / 日韩曲库全，支持逐字与翻译", "逐字 · 双语"),
    QQ("QQ 音乐", "QQ音乐", "QRC 逐字主源，多路线防风控", "QRC 逐字"),
    KUGOU("酷狗音乐", "酷狗", "KRC 词库丰富，支持内置双语翻译", "KRC 逐字"),
    LRCLIB("LRCLIB", "LRCLIB", "开源国际曲库，欧美冷门兜底", "国际兜底")
}

enum class BilingualMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    ORIGINAL_FIRST("原文 + 副行", "原+副", "上方原文，下方附翻译或粤拼/罗马音"),
    TRANSLATION_FIRST("副行优先", "副+原", "上方显示翻译或粤拼/罗马音，下方保留原文"),
    TRANSLATION_ONLY("仅显示副行", "仅中文", "有翻译/音译时直接展示副行，无则显示原文"),
    ORIGINAL_ONLY("仅显示原文", "仅原文", "关闭双行显示，仅展示歌曲原词");

    val needsTranslation: Boolean
        get() = this != ORIGINAL_ONLY
}

/**
 * 副行内容策略：原生支持粤语粤拼、日韩罗马音与中文翻译的组合展示。
 */
enum class SecondaryContentMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    SMART("智能双行", "智能", "有中文翻译优先显示翻译；粤语/无译曲目自动回退显示粤拼或罗马音"),
    TRANSLATION_ONLY("仅中文翻译", "仅翻译", "仅显示中文翻译，不展示粤拼与罗马音"),
    ROMANIZATION_ONLY("粤拼 / 罗马音", "粤拼·罗马音", "优先显示粤语注音、日韩罗马音或音译，适合跟唱"),
    BOTH("三行全显", "音译+翻译", "同时展示原文、粤拼/罗马音与中文翻译");

    val wantsTranslation: Boolean
        get() = this == SMART || this == TRANSLATION_ONLY || this == BOTH

    val wantsRomanization: Boolean
        get() = this == SMART || this == ROMANIZATION_ONLY || this == BOTH
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    DARK("暗夜深色"),
    LIGHT("清新浅色")
}

data class HookConfig(
    val enabled: Boolean = true,
    val sourceOrder: List<LyricsSource> = LyricsSource.entries.toList(),
    val enabledSources: Set<LyricsSource> = LyricsSource.entries.toSet(),
    val enableBilingual: Boolean = true,
    val bilingualMode: BilingualMode = if (enableBilingual) BilingualMode.ORIGINAL_FIRST else BilingualMode.ORIGINAL_ONLY,
    val secondaryMode: SecondaryContentMode = SecondaryContentMode.SMART,
    val convertToSimplified: Boolean = true,
    val preserveOriginalColors: Boolean = true,
    val sendToLyricon: Boolean = true,
    val globalOffsetMs: Int = 0,
    val lyriconOffsetMs: Int = -300,
    val useCustomHost: Boolean = false,
    val customHost: String = "",
    val verboseLog: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
) {
    fun activeSources(): List<LyricsSource> =
        sourceOrder.filter { it in enabledSources }

    val effectiveBilingualMode: BilingualMode
        get() = if (!enableBilingual && bilingualMode == BilingualMode.ORIGINAL_FIRST) {
            BilingualMode.ORIGINAL_ONLY
        } else {
            bilingualMode
        }
}

object ModuleStatus {
    /**
     * 模块激活后由 SpotifyLyricsHookEntry 自 Hook 返回 true。
     */
    @JvmStatic
    fun isActivated(): Boolean = false
}

object HookPrefs {
    const val MODULE_PACKAGE = "io.github.spotifylyricshook"
    const val PREFS_NAME = "spotify_lyrics_hook_prefs"

    const val KEY_ENABLED = "enabled"
    const val KEY_SOURCE_ORDER = "source_order"
    const val KEY_ENABLED_SOURCES = "enabled_sources"
    const val KEY_BILINGUAL = "enable_bilingual"
    const val KEY_BILINGUAL_MODE = "bilingual_mode"
    const val KEY_SECONDARY_MODE = "secondary_mode"
    const val KEY_CONVERT_SIMPLIFIED = "convert_to_simplified"
    const val KEY_PRESERVE_COLORS = "preserve_colors"
    const val KEY_SEND_TO_LYRICON = "send_to_lyricon"
    const val KEY_GLOBAL_OFFSET_MS = "global_offset_ms"
    const val KEY_LYRICON_OFFSET_MS = "lyricon_offset_ms"
    const val KEY_USE_CUSTOM_HOST = "use_custom_host"
    const val KEY_CUSTOM_HOST = "custom_host"
    const val KEY_VERBOSE_LOG = "verbose_log"
    const val KEY_THEME_MODE = "theme_mode"

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun openWritable(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun read(prefs: SharedPreferences): HookConfig {
        val defaultOrder = LyricsSource.entries.toList()
        val rawOrder = prefs.getString(KEY_SOURCE_ORDER, null)
        val parsedOrder = if (!rawOrder.isNullOrBlank()) {
            val fromPrefs = rawOrder.split(",")
                .mapNotNull { name -> runCatching { LyricsSource.valueOf(name.trim()) }.getOrNull() }
                .distinct()
            val missing = defaultOrder.filter { it !in fromPrefs }
            fromPrefs + missing
        } else {
            defaultOrder
        }

        val rawEnabled = prefs.getString(KEY_ENABLED_SOURCES, null)
        val parsedEnabled = if (rawEnabled != null) {
            rawEnabled.split(",")
                .mapNotNull { name -> runCatching { LyricsSource.valueOf(name.trim()) }.getOrNull() }
                .toSet()
        } else {
            defaultOrder.toSet()
        }

        val legacyBilingual = prefs.getBoolean(KEY_BILINGUAL, true)
        val rawMode = prefs.getString(KEY_BILINGUAL_MODE, null)
        val parsedMode = rawMode?.let { runCatching { BilingualMode.valueOf(it) }.getOrNull() }
            ?: if (legacyBilingual) BilingualMode.ORIGINAL_FIRST else BilingualMode.ORIGINAL_ONLY

        val rawSecondary = prefs.getString(KEY_SECONDARY_MODE, null)
        val parsedSecondary = rawSecondary?.let { runCatching { SecondaryContentMode.valueOf(it) }.getOrNull() }
            ?: SecondaryContentMode.SMART

        val rawTheme = prefs.getString(KEY_THEME_MODE, null)
        val parsedTheme = rawTheme?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM

        return HookConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            sourceOrder = parsedOrder,
            enabledSources = parsedEnabled,
            enableBilingual = parsedMode.needsTranslation,
            bilingualMode = parsedMode,
            secondaryMode = parsedSecondary,
            convertToSimplified = prefs.getBoolean(KEY_CONVERT_SIMPLIFIED, true),
            preserveOriginalColors = prefs.getBoolean(KEY_PRESERVE_COLORS, true),
            sendToLyricon = prefs.getBoolean(KEY_SEND_TO_LYRICON, true),
            globalOffsetMs = prefs.getInt(KEY_GLOBAL_OFFSET_MS, 0),
            lyriconOffsetMs = prefs.getInt(KEY_LYRICON_OFFSET_MS, -300),
            useCustomHost = prefs.getBoolean(KEY_USE_CUSTOM_HOST, false),
            customHost = prefs.getString(KEY_CUSTOM_HOST, "").orEmpty(),
            verboseLog = prefs.getBoolean(KEY_VERBOSE_LOG, true),
            themeMode = parsedTheme
        )
    }

    fun write(prefs: SharedPreferences, config: HookConfig) {
        val mode = config.effectiveBilingualMode
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_SOURCE_ORDER, config.sourceOrder.joinToString(",") { it.name })
            .putString(KEY_ENABLED_SOURCES, config.enabledSources.joinToString(",") { it.name })
            .putBoolean(KEY_BILINGUAL, mode.needsTranslation)
            .putString(KEY_BILINGUAL_MODE, mode.name)
            .putString(KEY_SECONDARY_MODE, config.secondaryMode.name)
            .putBoolean(KEY_CONVERT_SIMPLIFIED, config.convertToSimplified)
            .putBoolean(KEY_PRESERVE_COLORS, config.preserveOriginalColors)
            .putBoolean(KEY_SEND_TO_LYRICON, config.sendToLyricon)
            .putInt(KEY_GLOBAL_OFFSET_MS, config.globalOffsetMs)
            .putInt(KEY_LYRICON_OFFSET_MS, config.lyriconOffsetMs)
            .putBoolean(KEY_USE_CUSTOM_HOST, config.useCustomHost)
            .putString(KEY_CUSTOM_HOST, config.customHost.trim())
            .putBoolean(KEY_VERBOSE_LOG, config.verboseLog)
            .putString(KEY_THEME_MODE, config.themeMode.name)
            .commit()
    }
}
