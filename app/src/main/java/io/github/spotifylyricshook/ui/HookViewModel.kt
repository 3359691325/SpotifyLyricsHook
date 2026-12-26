package io.github.spotifylyricshook.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.spotifylyricshook.config.BilingualMode
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.HookPrefs
import io.github.spotifylyricshook.config.LyricsOverrideStore
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.ModuleStatus
import io.github.spotifylyricshook.config.SavedTrackEntry
import io.github.spotifylyricshook.debug.DebugLyricLine
import io.github.spotifylyricshook.debug.DebugSnapshot
import io.github.spotifylyricshook.debug.DebugSnapshotStore
import io.github.spotifylyricshook.lyrics.LyricsEngine
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.SearchCandidate
import io.github.spotifylyricshook.lyrics.TestFetchReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HookViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = HookPrefs.openWritable(application)

    private val _config = MutableStateFlow(HookPrefs.read(prefs))
    val config: StateFlow<HookConfig> = _config.asStateFlow()

    val isModuleActivated: Boolean = ModuleStatus.isActivated()

    val debugSnapshot: StateFlow<DebugSnapshot> = DebugSnapshotStore.snapshot

    // 结构化连通性测试报告
    private val _testReport = MutableStateFlow<TestFetchReport?>(null)
    val testReport: StateFlow<TestFetchReport?> = _testReport.asStateFlow()

    private val _isTesting = MutableStateFlow(false)
    val isTesting: StateFlow<Boolean> = _isTesting.asStateFlow()

    // 已保存的手动绑定与单曲偏移库
    private val _savedEntries = MutableStateFlow<List<SavedTrackEntry>>(emptyList())
    val savedEntries: StateFlow<List<SavedTrackEntry>> = _savedEntries.asStateFlow()

    // 手动搜索与匹配修正状态
    private val _manualCandidates = MutableStateFlow<List<SearchCandidate>>(emptyList())
    val manualCandidates: StateFlow<List<SearchCandidate>> = _manualCandidates.asStateFlow()

    private val _isSearchingManual = MutableStateFlow(false)
    val isSearchingManual: StateFlow<Boolean> = _isSearchingManual.asStateFlow()

    private val _previewingKey = MutableStateFlow<String?>(null)
    val previewingKey: StateFlow<String?> = _previewingKey.asStateFlow()

    private val _previewLyricsMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val previewLyricsMap: StateFlow<Map<String, String>> = _previewLyricsMap.asStateFlow()

    private val _isApplyingOverride = MutableStateFlow(false)
    val isApplyingOverride: StateFlow<Boolean> = _isApplyingOverride.asStateFlow()

    init {
        DebugSnapshotStore.loadFromDisk(application)
        refreshSavedEntries()
    }

    fun refreshDebugSnapshot() {
        DebugSnapshotStore.loadFromDisk(getApplication())
        refreshSavedEntries()
    }

    fun clearDebugSnapshot() {
        DebugSnapshotStore.clear(getApplication())
    }

    private fun notifySpotifyConfigChanged(
        trackId: String? = null,
        trackTitle: String? = null,
        trackArtist: String? = null,
        trackOffsetMs: Int? = null
    ) {
        runCatching {
            val cfg = _config.value
            val intent = Intent("io.github.spotifylyricshook.ACTION_SYNC_CONFIG")
                .setPackage("com.spotify.music")
                .putExtra("global_offset_ms", cfg.globalOffsetMs)
                .putExtra("lyricon_offset_ms", cfg.lyriconOffsetMs)
                .putExtra("send_to_lyricon", cfg.sendToLyricon)
                .putExtra("enabled", cfg.enabled)
            if (trackOffsetMs != null) {
                intent.putExtra("has_track_offset", true)
                intent.putExtra("track_offset_ms", trackOffsetMs)
                if (!trackId.isNullOrBlank()) intent.putExtra("track_id", trackId)
                if (!trackTitle.isNullOrBlank()) intent.putExtra("track_title", trackTitle)
                if (!trackArtist.isNullOrBlank()) intent.putExtra("track_artist", trackArtist)
            }
            getApplication<Application>().sendBroadcast(intent)
        }
    }

    fun refreshSavedEntries() {
        _savedEntries.value = LyricsOverrideStore.listSavedEntries(getApplication<Application>())
    }

    fun removeSavedEntry(entry: SavedTrackEntry) {
        LyricsOverrideStore.removeSavedEntry(getApplication(), entry)
        refreshSavedEntries()
        notifySpotifyConfigChanged(entry.trackId, entry.title, entry.artist, 0)
    }

    fun clearAllSavedEntries() {
        LyricsOverrideStore.clearAll(getApplication())
        refreshSavedEntries()
        notifySpotifyConfigChanged()
    }

    fun getCurrentTrackOffsetMs(): Int {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) return 0
        return LyricsOverrideStore.readTrackOffset(
            getApplication<Application>(),
            snap.trackId,
            snap.trackTitle,
            snap.trackArtist
        )
    }

    fun adjustCurrentTrackOffsetMs(deltaMs: Int, reset: Boolean = false): Int {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) return 0
        val current = getCurrentTrackOffsetMs()
        val next = if (reset) 0 else (current + deltaMs).coerceIn(-10_000, 10_000)
        LyricsOverrideStore.saveTrackOffset(
            getApplication(),
            snap.trackId,
            snap.trackTitle,
            snap.trackArtist,
            next
        )
        refreshSavedEntries()
        notifySpotifyConfigChanged(snap.trackId, snap.trackTitle, snap.trackArtist, next)
        return next
    }

    /** 拖动单曲滑块期间零磁盘 IO 实时广播预览，松手后再落盘 */
    fun previewCurrentTrackOffsetMs(targetMs: Int) {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) return
        val clamped = targetMs.coerceIn(-10_000, 10_000)
        notifySpotifyConfigChanged(snap.trackId, snap.trackTitle, snap.trackArtist, clamped)
    }

    /** 拖动全局/词幕滑块期间零磁盘 IO 实时广播预览 */
    fun previewConfigOffsets(globalOffsetMs: Int? = null, lyriconOffsetMs: Int? = null) {
        val cfg = _config.value
        runCatching {
            val intent = Intent("io.github.spotifylyricshook.ACTION_SYNC_CONFIG")
                .setPackage("com.spotify.music")
                .putExtra("global_offset_ms", globalOffsetMs ?: cfg.globalOffsetMs)
                .putExtra("lyricon_offset_ms", lyriconOffsetMs ?: cfg.lyriconOffsetMs)
                .putExtra("send_to_lyricon", cfg.sendToLyricon)
                .putExtra("enabled", cfg.enabled)
            getApplication<Application>().sendBroadcast(intent)
        }
    }

    fun setCurrentTrackOffsetMs(targetMs: Int): Int {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) return 0
        val clamped = targetMs.coerceIn(-10_000, 10_000)
        LyricsOverrideStore.saveTrackOffset(
            getApplication(),
            snap.trackId,
            snap.trackTitle,
            snap.trackArtist,
            clamped
        )
        refreshSavedEntries()
        notifySpotifyConfigChanged(snap.trackId, snap.trackTitle, snap.trackArtist, clamped)
        return clamped
    }

    fun hasCurrentTrackOverride(): Boolean {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) return false
        return LyricsOverrideStore.hasOverride(
            getApplication(),
            snap.trackId,
            snap.trackTitle,
            snap.trackArtist
        )
    }

    fun searchManualCandidates(keyword: String, sourceFilter: LyricsSource?) {
        val q = keyword.trim()
        if (q.isBlank()) return
        val sources = if (sourceFilter != null) {
            listOf(sourceFilter)
        } else {
            listOf(LyricsSource.QQ, LyricsSource.NETEASE, LyricsSource.KUGOU)
        }
        viewModelScope.launch {
            _isSearchingManual.value = true
            _previewLyricsMap.value = emptyMap()
            _manualCandidates.value = withContext(Dispatchers.IO) {
                LyricsEngine.searchCandidates(q, sources)
            }
            _isSearchingManual.value = false
        }
    }

    fun previewCandidate(candidate: SearchCandidate) {
        val key = "${candidate.source.name}:${candidate.id}"
        val cfg = _config.value
        viewModelScope.launch {
            _previewingKey.value = key
            val previewText = withContext(Dispatchers.IO) {
                val raw = LyricsEngine.fetchLyricsForCandidate(candidate, cfg.effectiveBilingualMode.needsTranslation)
                val res = raw?.let { LyricsEngine.applyDisplayPreferences(it, cfg) }
                if (res == null || res.lines.isEmpty()) {
                    "该候选未获取到歌词"
                } else {
                    res.lines.take(8).joinToString("\n") { line ->
                        val dl = DebugLyricLine(line.startTimeMs, line.words)
                        "[${dl.formatTimestamp()}] ${line.words.replace("\n", " / ")}"
                    } + if (res.lines.size > 8) "\n... (共 ${res.lines.size} 行)" else ""
                }
            }
            _previewLyricsMap.value = _previewLyricsMap.value + (key to previewText)
            _previewingKey.value = null
        }
    }

    fun applyCandidateOverride(candidate: SearchCandidate, onResult: (Boolean, String) -> Unit) {
        val snap = debugSnapshot.value
        if (snap.trackTitle.isBlank() && snap.trackId.isBlank()) {
            onResult(false, "当前无正在播放的曲目信息")
            return
        }
        val cfg = _config.value
        viewModelScope.launch {
            _isApplyingOverride.value = true
            // 始终抓取含翻译原数据存入覆盖库，渲染时再按当前双语/繁简配置动态转换
            val fetched: LyricsResult? = withContext(Dispatchers.IO) {
                LyricsEngine.fetchLyricsForCandidate(candidate, enableBilingual = true)
            }
            if (fetched == null || fetched.lines.isEmpty()) {
                _isApplyingOverride.value = false
                onResult(false, "该候选没有可用歌词，请换一个")
                return@launch
            }
            val tagged = fetched.copy(provider = "${candidate.source.shortLabel} (手动指定)")
            LyricsOverrideStore.saveOverride(
                context = getApplication(),
                trackId = snap.trackId,
                title = snap.trackTitle,
                artist = snap.trackArtist,
                result = tagged
            )
            val displayed = LyricsEngine.applyDisplayPreferences(tagged, cfg)
            val updatedSnap = snap.copy(
                updatedAtMs = System.currentTimeMillis(),
                provider = displayed.provider,
                syncMode = when {
                    displayed.hasSyllables() -> "逐字同步"
                    displayed.isSynced -> "逐行同步"
                    else -> "纯文本"
                },
                attemptChain = "手动绑定: ${candidate.source.shortLabel}《${candidate.title} - ${candidate.artist}》(${displayed.lines.size}行)",
                lyrics = displayed.lines.map { DebugLyricLine(it.startTimeMs, it.words) }
            )
            DebugSnapshotStore.saveAndEmit(getApplication(), updatedSnap.toJsonString())
            refreshSavedEntries()
            notifySpotifyConfigChanged()
            _isApplyingOverride.value = false
            onResult(true, "已绑定《${candidate.title}》(${displayed.lines.size}行)，切回 Spotify 即可生效")
        }
    }

    fun clearCurrentTrackOverride(onDone: () -> Unit) {
        val snap = debugSnapshot.value
        LyricsOverrideStore.removeOverride(
            context = getApplication(),
            trackId = snap.trackId,
            title = snap.trackTitle,
            artist = snap.trackArtist
        )
        refreshSavedEntries()
        notifySpotifyConfigChanged()
        onDone()
    }

    fun updateConfig(transform: (HookConfig) -> HookConfig) {
        val rawNext = transform(_config.value)
        val synced = rawNext.copy(enableBilingual = rawNext.bilingualMode.needsTranslation)
        _config.value = synced
        HookPrefs.write(prefs, synced)
        notifySpotifyConfigChanged()
    }

    fun setBilingualMode(mode: BilingualMode) {
        updateConfig { it.copy(bilingualMode = mode, enableBilingual = mode.needsTranslation) }
    }

    fun setSecondaryMode(mode: io.github.spotifylyricshook.config.SecondaryContentMode) {
        updateConfig { it.copy(secondaryMode = mode) }
    }

    fun resetDefaultConfig() {
        val currentTheme = _config.value.themeMode
        val defaults = HookConfig(themeMode = currentTheme)
        _config.value = defaults
        HookPrefs.write(prefs, defaults)
        notifySpotifyConfigChanged()
    }

    fun testLyricsFetch(input: String) {
        val q = input.trim()
        if (q.isBlank()) return
        val cfg = _config.value
        viewModelScope.launch {
            _isTesting.value = true
            _testReport.value = withContext(Dispatchers.IO) {
                LyricsEngine.testFetch(q, cfg)
            }
            _isTesting.value = false
        }
    }
}
