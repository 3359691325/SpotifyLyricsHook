package io.github.spotifylyricshook.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.HookPrefs
import io.github.spotifylyricshook.config.LyricsOverrideStore
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.ModuleStatus
import io.github.spotifylyricshook.debug.DebugLyricLine
import io.github.spotifylyricshook.debug.DebugSnapshot
import io.github.spotifylyricshook.debug.DebugSnapshotStore
import io.github.spotifylyricshook.lyrics.LyricsEngine
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.SearchCandidate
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

    private val _testResult = MutableStateFlow<String?>(null)
    val testResult: StateFlow<String?> = _testResult.asStateFlow()

    private val _isTesting = MutableStateFlow(false)
    val isTesting: StateFlow<Boolean> = _isTesting.asStateFlow()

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
    }

    fun refreshDebugSnapshot() {
        DebugSnapshotStore.loadFromDisk(getApplication())
    }

    fun clearDebugSnapshot() {
        DebugSnapshotStore.clear(getApplication())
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
        return next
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
        viewModelScope.launch {
            _previewingKey.value = key
            val previewText = withContext(Dispatchers.IO) {
                val res = LyricsEngine.fetchLyricsForCandidate(candidate, _config.value.enableBilingual)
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
        viewModelScope.launch {
            _isApplyingOverride.value = true
            val fetched: LyricsResult? = withContext(Dispatchers.IO) {
                LyricsEngine.fetchLyricsForCandidate(candidate, _config.value.enableBilingual)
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
            val updatedSnap = snap.copy(
                updatedAtMs = System.currentTimeMillis(),
                provider = tagged.provider,
                syncMode = if (tagged.isSynced) "逐行同步" else "纯文本",
                attemptChain = "手动绑定: ${candidate.source.shortLabel}《${candidate.title} - ${candidate.artist}》(${tagged.lines.size}行)",
                lyrics = tagged.lines.map { DebugLyricLine(it.startTimeMs, it.words) }
            )
            DebugSnapshotStore.saveAndEmit(getApplication(), updatedSnap.toJsonString())
            _isApplyingOverride.value = false
            onResult(true, "已绑定《${candidate.title}》(${tagged.lines.size}行)，切回 Spotify 重播/切歌即生效")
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
        onDone()
    }

    fun updateConfig(transform: (HookConfig) -> HookConfig) {
        val next = transform(_config.value)
        _config.value = next
        HookPrefs.write(prefs, next)
    }

    fun testLyricsFetch(input: String) {
        val trackId = Regex("track/([A-Za-z0-9]+)").find(input)?.groupValues?.get(1)
            ?: input.trim()
        if (trackId.isBlank()) return

        viewModelScope.launch {
            _isTesting.value = true
            _testResult.value = withContext(Dispatchers.IO) {
                val res = LyricsEngine.fetchReplacementJson(
                    trackId = trackId,
                    cachedMeta = null,
                    authHeader = null,
                    originalBody = null,
                    config = _config.value
                )
                if (res == null) {
                    "未能从当前歌词源解析或抓取到歌词 (trackId=$trackId)"
                } else {
                    val (json, summary) = res
                    "抓取成功: $summary\nJSON 长度: ${json.length} 字节\n\n预览:\n${json.take(500)}"
                }
            }
            _isTesting.value = false
        }
    }
}
