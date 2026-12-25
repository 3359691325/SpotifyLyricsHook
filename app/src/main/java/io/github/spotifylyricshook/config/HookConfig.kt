package io.github.spotifylyricshook.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

enum class LyricsSource(
    val label: String,
    val shortLabel: String,
    val subtitle: String
) {
    NETEASE("网易云音乐", "网易云", "中文/日韩曲库全，支持双语翻译"),
    QQ("QQ 音乐", "QQ音乐", "QRC 逐字源 + 多路线防风控，支持双语"),
    KUGOU("酷狗音乐", "酷狗", "KRC 词库全，支持 [language] 双语翻译"),
    LRCLIB("LRCLIB", "LRCLIB", "开源国际曲库，欧美冷门兜底")
}

data class HookConfig(
    val enabled: Boolean = true,
    val sourceOrder: List<LyricsSource> = LyricsSource.entries.toList(),
    val enabledSources: Set<LyricsSource> = LyricsSource.entries.toSet(),
    val enableBilingual: Boolean = true,
    val preserveOriginalColors: Boolean = true,
    val sendToLyricon: Boolean = true,
    val globalOffsetMs: Int = 0,
    val lyriconOffsetMs: Int = -300,
    val useCustomHost: Boolean = false,
    val customHost: String = "",
    val verboseLog: Boolean = true
) {
    fun activeSources(): List<LyricsSource> =
        sourceOrder.filter { it in enabledSources }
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
    const val KEY_PRESERVE_COLORS = "preserve_colors"
    const val KEY_SEND_TO_LYRICON = "send_to_lyricon"
    const val KEY_GLOBAL_OFFSET_MS = "global_offset_ms"
    const val KEY_LYRICON_OFFSET_MS = "lyricon_offset_ms"
    const val KEY_USE_CUSTOM_HOST = "use_custom_host"
    const val KEY_CUSTOM_HOST = "custom_host"
    const val KEY_VERBOSE_LOG = "verbose_log"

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

        return HookConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            sourceOrder = parsedOrder,
            enabledSources = parsedEnabled,
            enableBilingual = prefs.getBoolean(KEY_BILINGUAL, true),
            preserveOriginalColors = prefs.getBoolean(KEY_PRESERVE_COLORS, true),
            sendToLyricon = prefs.getBoolean(KEY_SEND_TO_LYRICON, true),
            globalOffsetMs = prefs.getInt(KEY_GLOBAL_OFFSET_MS, 0),
            lyriconOffsetMs = prefs.getInt(KEY_LYRICON_OFFSET_MS, -300),
            useCustomHost = prefs.getBoolean(KEY_USE_CUSTOM_HOST, false),
            customHost = prefs.getString(KEY_CUSTOM_HOST, "").orEmpty(),
            verboseLog = prefs.getBoolean(KEY_VERBOSE_LOG, true)
        )
    }

    fun write(prefs: SharedPreferences, config: HookConfig) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_SOURCE_ORDER, config.sourceOrder.joinToString(",") { it.name })
            .putString(KEY_ENABLED_SOURCES, config.enabledSources.joinToString(",") { it.name })
            .putBoolean(KEY_BILINGUAL, config.enableBilingual)
            .putBoolean(KEY_PRESERVE_COLORS, config.preserveOriginalColors)
            .putBoolean(KEY_SEND_TO_LYRICON, config.sendToLyricon)
            .putInt(KEY_GLOBAL_OFFSET_MS, config.globalOffsetMs)
            .putInt(KEY_LYRICON_OFFSET_MS, config.lyriconOffsetMs)
            .putBoolean(KEY_USE_CUSTOM_HOST, config.useCustomHost)
            .putString(KEY_CUSTOM_HOST, config.customHost.trim())
            .putBoolean(KEY_VERBOSE_LOG, config.verboseLog)
            .apply()
    }
}
