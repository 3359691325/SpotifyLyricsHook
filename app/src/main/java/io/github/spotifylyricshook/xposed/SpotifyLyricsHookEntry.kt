package io.github.spotifylyricshook.xposed

import android.app.AndroidAppHelper
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.os.Build
import android.media.session.MediaSession
import android.media.session.PlaybackState
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.spotifylyricshook.config.HookConfig
import io.github.spotifylyricshook.config.HookPrefs
import io.github.spotifylyricshook.config.LyricsOverrideStore
import io.github.spotifylyricshook.lyrics.LyricsEngine
import io.github.spotifylyricshook.lyrics.LyricsResult
import io.github.spotifylyricshook.lyrics.SpotifyLyricsProtobuf
import io.github.spotifylyricshook.lyrics.TrackInfo
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Proxy
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 免修补 LSPosed Hook 入口 (v1.0.9)：
 * 1. 通过 DexKit 定位所有 @GET("color-lyrics/...") Retrofit 接口，挂钩 Proxy.newProxyInstance 包装其返回的 RxJava3 Single；
 * 2. Single.map 拦截 Spotify 正常返回的 ColorLyricsResponse（保留专辑取色并用 Protobuf 重建）；
 * 3. Single.onErrorResumeNext 兜底拦截 Spotify 返回 404 / 无歌词异常，直接用网易云 / LRCLIB 从零构建 ColorLyricsResponse；
 * 4. 强制开启无官方歌词曲目的歌词入口：DexKit 定位 "has_lyrics" 判断方法 + Hook ContextTrack.metadata() 注入 has_lyrics=true。
 */
class SpotifyLyricsHookEntry : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[SpotifyLyricsHook]"
        private const val SPOTIFY_PKG = "com.spotify.music"
        private const val SCROLL_TPL_CACHE_FILE = "slh_scroll_card_tpl.dat"
        private const val COLOR_DATA_CACHE_FILE = "slh_color_data.bin"
        private const val LYRICS_DISK_CACHE_DIR = "slh_lyrics_cache_v2"
        private const val MAX_DISK_CACHE_FILES = 80
        private const val SCROLL_TPL_FORMAT_VERSION = 2
        const val ACTION_SYNC_CONFIG = "io.github.spotifylyricshook.ACTION_SYNC_CONFIG"


    }

    private data class ScrollCardTemplate(
        val itemCls: Class<*>,
        val bytes: ByteArray,
        val srcTrackId: String,
        val listFieldName: String = "",
        val protoFieldNum: Int = -1
    )

    private val currentTrackRef = AtomicReference<TrackInfo?>(null)
    private val trackInfoById = ConcurrentHashMap<String, TrackInfo>()
    private val lyricsCacheByKey = ConcurrentHashMap<String, Pair<LyricsResult, String>>()
    private val inFlightLyrics = ConcurrentHashMap<String, CompletableFuture<Pair<LyricsResult?, String>>>()
    private val prefetchExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "slh-prefetch").apply { isDaemon = true }
    }
    @Volatile private var lastSourceSignature: String = ""
    @Volatile private var lastLyriconSyncSig: String = ""
    private val syncReceiverRegistered = AtomicBoolean(false)
    // 进程内热偏移缓存：由广播 Intent 直传立即写入，绕过 XSharedPreferences 异步落盘与秒级 mtime 缓存竞态
    private val liveTrackOffsets = ConcurrentHashMap<String, Long>()
    @Volatile private var liveGlobalOffsetOverride: Int? = null
    @Volatile private var liveLyriconOffsetOverride: Int? = null
    private val scrollLogCounter = AtomicInteger(0)
    private val cachedLyricsCardTemplate = AtomicReference<ScrollCardTemplate?>(null)
    private val loadedScrollTplFromDisk = AtomicBoolean(false)
    private val savedScrollTplToDisk = AtomicBoolean(false)
    private val cardTraceCounter = AtomicInteger(0)
    private val lastValidColorsRef = AtomicReference<ByteArray?>(null)
    private val loadedColorDataFromDisk = AtomicBoolean(false)
    private val savedColorDataToDisk = AtomicBoolean(false)
    @Volatile private var spotifyApkStamp: Long = 0L
    @Volatile private var loggedColorDataOnce = false
    private val xPrefs by lazy {
        XSharedPreferences(HookPrefs.MODULE_PACKAGE, HookPrefs.PREFS_NAME).apply {
            makeWorldReadable()
        }
    }
    private val xOverridePrefs by lazy {
        XSharedPreferences(HookPrefs.MODULE_PACKAGE, LyricsOverrideStore.PREFS_NAME).apply {
            makeWorldReadable()
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == HookPrefs.MODULE_PACKAGE) {
            hookSelfActivation(lpparam.classLoader)
            return
        }

        if (lpparam.packageName != SPOTIFY_PKG) return
        if (lpparam.processName != SPOTIFY_PKG) return

        spotifyApkStamp = runCatching { File(lpparam.appInfo.sourceDir).lastModified() }.getOrDefault(0L)
        val ver = io.github.spotifylyricshook.BuildConfig.VERSION_NAME
        XposedBridge.log("$TAG v$ver 已注入 Spotify 主进程")
        DebugSnapshotReporter.log("v$ver 已注入 Spotify 主进程")
        hookMediaSessionMetadata()
        installLyricsHooks(lpparam)
    }

    private fun hookSelfActivation(cl: ClassLoader) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                "io.github.spotifylyricshook.config.ModuleStatus",
                cl,
                "isActivated",
                XC_MethodReplacement.returnConstant(true)
            )
        }.onFailure {
            XposedBridge.log("$TAG 自激活 Hook 失败: ${it.message}")
        }
    }

    private fun hookMediaSessionMetadata() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                MediaSession::class.java,
                "setMetadata",
                MediaMetadata::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val metadata = param.args.firstOrNull() as? MediaMetadata ?: return
                        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
                        if (title.isNotBlank()) {
                            val prev = currentTrackRef.get()
                            val newTrack = TrackInfo("", title, artist, duration)
                            currentTrackRef.set(newTrack)
                            ensureSyncBroadcastReceiver()
                            if (prev?.title != title || prev.artist != artist) {
                                XposedBridge.log("$TAG 当前曲目: $title - $artist (${duration}ms)")
                                DebugSnapshotReporter.updateTrack(title, artist, null, duration)
                                DebugSnapshotReporter.log("切歌: $title - $artist")
                                val cfg = readConfig()
                                LyriconBridge.onTrackChanged(newTrack, cfg)
                                if (cfg.enabled) {
                                    prefetchLyricsAsync(newTrack, cfg)
                                }
                            }
                        }
                    }
                }
            )
            XposedHelpers.findAndHookMethod(
                MediaSession::class.java,
                "setPlaybackState",
                PlaybackState::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        ensureSyncBroadcastReceiver()
                        val state = param.args.firstOrNull() as? PlaybackState
                        val cfg = readConfig()
                        LyriconBridge.onPlaybackStateChanged(state, cfg)
                        if (cfg.enabled && cfg.sendToLyricon) {
                            runCatching { xOverridePrefs.reload() }
                            val ovVer = LyricsOverrideStore.getVersion(xOverridePrefs)
                            val syncSig = "${cfg.globalOffsetMs}|${cfg.lyriconOffsetMs}|${cfg.effectiveBilingualMode.name}|${cfg.secondaryMode.name}|${cfg.convertToSimplified}|$ovVer"
                            if (lastLyriconSyncSig.isNotEmpty() && syncSig != lastLyriconSyncSig) {
                                lastLyriconSyncSig = syncSig
                                val cur = currentTrackRef.get()
                                if (cur != null && cur.title.isNotBlank()) {
                                    resyncCurrentTrackToLyricon(cur, cfg)
                                }
                            } else if (lastLyriconSyncSig.isEmpty()) {
                                lastLyriconSyncSig = syncSig
                            }
                        }
                    }
                }
            )
            XposedBridge.log("$TAG MediaSession.setMetadata & setPlaybackState Hook 就绪")
        }.onFailure {
            XposedBridge.log("$TAG MediaSession Hook 失败: ${it.message}")
        }
    }

    private fun installLyricsHooks(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            System.loadLibrary("dexkit")
            val targetInterfaceNames = mutableSetOf<String>()
            val scrollInterfaceNames = mutableSetOf<String>()
            val hasLyricsMethodDescs = mutableListOf<Triple<String, String, List<String>>>()
            val contextTrackSubclasses = mutableSetOf<String>()
            val lyricsCardMethodDescs = mutableListOf<Triple<String, String, List<String>>>()

            DexKitBridge.create(lpparam.appInfo.sourceDir).use { bridge ->
                // 1. 定位所有带 color-lyrics 注解的 Retrofit 接口
                val retrofitMethods = bridge.findMethod {
                    matcher {
                        annotations {
                            add {
                                elements {
                                    add {
                                        value {
                                            stringValue("color-lyrics", StringMatchType.Contains)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                for (md in retrofitMethods) {
                    targetInterfaceNames.add(md.className)
                }

                // 2. 定位所有引用了 "has_lyrics" 字符串的方法（控制 Spotify 是否显示歌词卡片）
                val hasLyricsMethods = bridge.findMethod {
                    matcher {
                        usingStrings(listOf("has_lyrics"), StringMatchType.Equals)
                    }
                }
                for (md in hasLyricsMethods) {
                    if (!md.isConstructor && md.name != "<clinit>") {
                        hasLyricsMethodDescs.add(
                            Triple(md.className, md.name, md.paramTypeNames)
                        )
                    }
                }

                // 3. 查找 ContextTrack 子类（如 AutoValue_ContextTrack）以便在 metadata() 中注入 has_lyrics=true
                val ctClasses = bridge.findClass {
                    matcher {
                        superClass("com.spotify.player.model.ContextTrack")
                    }
                }
                for (cd in ctClasses) {
                    contextTrackSubclasses.add(cd.name)
                }
                val ctAutoClasses = bridge.findClass {
                    searchPackages("com.spotify.player.model")
                    matcher {
                        className("ContextTrack", StringMatchType.Contains)
                    }
                }
                for (cd in ctAutoClasses) {
                    contextTrackSubclasses.add(cd.name)
                }

                // 4. Hook lyrics-card 类的无参 boolean 开关方法（如 p.i15.b() -> boolean）
                val cardClasses = bridge.findMethod {
                    matcher { usingStrings(listOf("lyrics-card"), StringMatchType.Contains) }
                }.map { it.className }.toSet()
                for (cn in cardClasses) {
                    val cls = runCatching { lpparam.classLoader.loadClass(cn) }.getOrNull() ?: continue
                    val boolSwitch = cls.declaredMethods.firstOrNull { m ->
                        m.parameterTypes.isEmpty() &&
                            (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == java.lang.Boolean::class.java)
                    }
                    if (boolSwitch != null) {
                        runCatching {
                            XposedBridge.hookMethod(boolSwitch, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    if (param.result == false && readConfig().enabled) {
                                        param.result = true
                                        if (cardTraceCounter.incrementAndGet() <= 10) {
                                            XposedBridge.log("$TAG [Card开关] $cn.${boolSwitch.name}() 强制 false -> true")
                                        }
                                    }
                                }
                            })
                            XposedBridge.log("$TAG [Card开关] 已 Hook $cn.${boolSwitch.name}() -> boolean")
                        }
                    }
                }

                // 5. 定位 NPV scroll Retrofit 接口（如 p.yha1）用于只读观察卡片列表
                val scrollMethods = bridge.findMethod {
                    matcher {
                        annotations {
                            add {
                                elements {
                                    add {
                                        value {
                                            stringValue("scroll", StringMatchType.Contains)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                for (md in scrollMethods) {
                    scrollInterfaceNames.add(md.className)
                }
            }

            // 挂钩 has_lyrics 逻辑，让没有 Spotify 官方歌词的歌曲也展示歌词卡片并触发请求
            installHasLyricsUnlockHooks(lpparam.classLoader, hasLyricsMethodDescs, lyricsCardMethodDescs, contextTrackSubclasses)

            if (targetInterfaceNames.isEmpty()) {
                XposedBridge.log("$TAG 未找到带 color-lyrics 注解的 Retrofit 接口")
                return
            }

            for (ifaceName in targetInterfaceNames) {
                val cls = runCatching { lpparam.classLoader.loadClass(ifaceName) }.getOrNull() ?: continue
                val sigs = cls.declaredMethods.joinToString("; ") { m ->
                    "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }}) -> ${m.genericReturnType}"
                }
                XposedBridge.log("$TAG 锁定歌词 Retrofit 接口: $ifaceName [$sigs]")
            }

            for (sName in scrollInterfaceNames) {
                val cls = runCatching { lpparam.classLoader.loadClass(sName) }.getOrNull() ?: continue
                val sigs = cls.declaredMethods.joinToString("; ") { m ->
                    val paramsDesc = m.parameterTypes.indices.joinToString(",") { i ->
                        val ann = m.parameterAnnotations.getOrNull(i)?.joinToString(" ") { it.toString() }.orEmpty()
                        "${m.parameterTypes[i].simpleName}[$ann]"
                    }
                    "${m.name}($paramsDesc) -> ${m.genericReturnType}"
                }
                XposedBridge.log("$TAG [Scroll接口] $sName [$sigs]")
            }

            // Hook Proxy.newProxyInstance 拦截 Retrofit.create(iface)
            XposedHelpers.findAndHookMethod(
                Proxy::class.java,
                "newProxyInstance",
                ClassLoader::class.java,
                Class.forName("[Ljava.lang.Class;"),
                InvocationHandler::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        @Suppress("UNCHECKED_CAST")
                        val ifaces = param.args[1] as? Array<Class<*>> ?: return
                        val matchedLyrics = ifaces.firstOrNull { it.name in targetInterfaceNames }
                        val matchedScroll = if (matchedLyrics == null) ifaces.firstOrNull { it.name in scrollInterfaceNames } else null
                        if (matchedLyrics == null && matchedScroll == null) return
                        val origHandler = param.args[2] as? InvocationHandler ?: return

                        if (matchedLyrics != null) {
                            XposedBridge.log("$TAG 成功包装 Retrofit 动态代理: ${matchedLyrics.name}")
                            param.args[2] = InvocationHandler { proxy, method, args ->
                                val result = origHandler.invoke(proxy, method, args)
                                if (method.declaringClass == Any::class.java || result == null) {
                                    return@InvocationHandler result
                                }
                                wrapRxSingleIfApplicable(matchedLyrics.name, method, args, result, lpparam.classLoader)
                            }
                        } else if (matchedScroll != null) {
                            XposedBridge.log("$TAG [Scroll接口] 成功包装动态代理: ${matchedScroll.name}")
                            param.args[2] = InvocationHandler { proxy, method, args ->
                                val result = origHandler.invoke(proxy, method, args)
                                if (method.declaringClass != Any::class.java && result != null) {
                                    wrapScrollSingleForInspect(matchedScroll.name, method, args, result, lpparam.classLoader)
                                } else {
                                    result
                                }
                            }
                        }
                    }
                }
            )
            XposedBridge.log("$TAG Proxy.newProxyInstance Hook 就绪，等待歌词请求...")
        }.onFailure { t ->
            XposedBridge.log("$TAG Retrofit Hook 初始化失败: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun installHasLyricsUnlockHooks(
        cl: ClassLoader,
        hasLyricsMethods: List<Triple<String, String, List<String>>>,
        lyricsCardMethods: List<Triple<String, String, List<String>>>,
        contextTrackClasses: Set<String>
    ) {
        var hookedPredicates = 0
        val foundSummary = mutableListOf<String>()

        for ((clsName, methodName, paramNames) in hasLyricsMethods) {
            val cls = runCatching { cl.loadClass(clsName) }.getOrNull() ?: continue
            val candidates = cls.declaredMethods.filter { m ->
                m.name == methodName && m.parameterTypes.size == paramNames.size
            }
            for (m in candidates) {
                foundSummary.add("$clsName.${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }})->${m.returnType.simpleName}")
                val isBoolReturn = m.returnType == Boolean::class.javaPrimitiveType ||
                    m.returnType == java.lang.Boolean::class.java
                if (isBoolReturn && m.name != "equals" && m.parameterTypes.size <= 2) {
                    runCatching {
                        XposedBridge.hookMethod(m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                if (param.result == false && readConfig().enabled) {
                                    param.result = true
                                }
                            }
                        })
                        hookedPredicates++
                    }
                } else if (m.name != "equals") {
                    // 只读追踪非布尔的 has_lyrics 方法（如 FlowCollector.emit / Function3.invoke）
                    runCatching {
                        XposedBridge.hookMethod(m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val arg0 = param.args.firstOrNull()
                                val arg0Str = arg0?.toString() ?: "null"
                                if (arg0Str.contains("timestamp=0")) return
                                if (false && cardTraceCounter.incrementAndGet() <= 40) {
                                    val curTitle = currentTrackRef.get()?.title.orEmpty()
                                    val res = param.result
                                    val resDesc = if (res != null && res.javaClass.name.startsWith("p.")) {
                                        val fs = collectAllFields(res.javaClass)
                                            .filter { !Modifier.isStatic(it.modifiers) }
                                            .take(6)
                                            .joinToString(",") { f ->
                                                f.isAccessible = true
                                                val v = runCatching { f.get(res) }.getOrNull()
                                                "${f.name}=${v?.toString()?.take(30)}"
                                            }
                                        "${res.javaClass.simpleName}{$fs}"
                                    } else {
                                        res?.toString()?.take(80) ?: "null"
                                    }
                                    XposedBridge.log("$TAG [has_lyrics追踪][$curTitle] $clsName.${m.name}(${arg0?.javaClass?.simpleName}:${arg0Str.take(60)}) -> $resDesc")
                                }
                            }
                        })
                    }
                }
            }
        }
        XposedBridge.log(
            "$TAG [has_lyrics] 扫描命中 ${foundSummary.size} 个方法 (已 Hook 布尔判断 $hookedPredicates 个): ${foundSummary.take(8).joinToString("; ")}"
        )

        // 仅追踪返回 List 的 lyrics-card 方法（如 p.i15.a），避免 p.h05.a 刷屏
        for ((clsName, methodName, paramNames) in lyricsCardMethods) {
            val cls = runCatching { cl.loadClass(clsName) }.getOrNull() ?: continue
            val candidates = cls.declaredMethods.filter { m ->
                m.name == methodName && m.parameterTypes.size == paramNames.size && List::class.java.isAssignableFrom(m.returnType)
            }
            for (m in candidates) {
                XposedBridge.log("$TAG [Card追踪就绪] $clsName.${m.name}() -> List")
                runCatching {
                    XposedBridge.hookMethod(m, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val list = param.result as? List<*>
                            XposedBridge.log("$TAG [i15.a] size=${list?.size}, items=${list?.take(5)?.joinToString { it?.javaClass?.simpleName ?: "null" }}")
                        }
                    })
                }
            }
        }

        // 同时 Hook ContextTrack 子类的 metadata() 方法（兼容混淆后的 ImmutableMap，严格校验返回类型防 ClassCastException）
        var hookedMetadataCount = 0
        for (clsName in contextTrackClasses) {
            val cls = runCatching { cl.loadClass(clsName) }.getOrNull() ?: continue
            if (cls.isInterface || Modifier.isAbstract(cls.modifiers)) continue
            val metaMethod = cls.declaredMethods.firstOrNull { m ->
                m.name == "metadata" && m.parameterTypes.isEmpty() && Map::class.java.isAssignableFrom(m.returnType)
            } ?: continue

            val retType = metaMethod.returnType
            val acceptsHashMap = retType.isAssignableFrom(HashMap::class.java)
            val copyOfMethod = if (acceptsHashMap) {
                null
            } else {
                // 在返回类型自身及其父类上查找 static copyOf(Map) -> retType
                var found: Method? = null
                var cur: Class<*>? = retType
                while (cur != null && cur != Any::class.java && found == null) {
                    found = cur.declaredMethods.firstOrNull { m ->
                        Modifier.isStatic(m.modifiers) &&
                            m.parameterTypes.size == 1 &&
                            m.parameterTypes[0] == Map::class.java &&
                            retType.isAssignableFrom(m.returnType)
                    }
                    cur = cur.superclass
                }
                found?.apply { isAccessible = true }
            }

            if (!acceptsHashMap && copyOfMethod == null) {
                XposedBridge.log("$TAG [has_lyrics] 跳过 ContextTrack.metadata(): $clsName (return=${retType.name} 无 copyOf(Map)，仅使用布尔 Hook)")
                continue
            }

            runCatching {
                XposedBridge.hookMethod(metaMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val origMap = param.result as? Map<*, *> ?: return
                        if (origMap.isEmpty()) return
                        // 按 trackId 缓存曲目信息，解决冷启动首曲比 MediaSession 早触发的问题
                        runCatching {
                            val title = origMap["title"] as? String
                            if (!title.isNullOrBlank()) {
                                val artist = (origMap["artist_name"] as? String).orEmpty()
                                val dur = (origMap["duration"] as? String)?.toLongOrNull() ?: 0L
                                val uri = runCatching { XposedHelpers.callMethod(param.thisObject, "uri") as? String }.getOrNull()
                                val tid = uri?.removePrefix("spotify:track:")?.takeIf { it.isNotBlank() && !it.contains(":") }
                                if (tid != null) {
                                    trackInfoById[tid] = TrackInfo(tid, title, artist, dur)
                                }
                            }
                        }
                        if (origMap["has_lyrics"] == "true") return
                        if (!readConfig().enabled) return

                        val copy = HashMap<Any?, Any?>(origMap.size + 1)
                        copy.putAll(origMap)
                        copy["has_lyrics"] = "true"
                        val wrapped = if (acceptsHashMap) {
                            copy
                        } else {
                            runCatching { copyOfMethod?.invoke(null, copy) }.getOrNull()
                        }
                        if (wrapped != null && retType.isInstance(wrapped)) {
                            param.result = wrapped
                        }
                    }
                })
                hookedMetadataCount++
                XposedBridge.log("$TAG [has_lyrics] 已 Hook ContextTrack.metadata(): $clsName (return=${retType.simpleName}, copyOf=${copyOfMethod?.name ?: "HashMap"})")
            }
        }
        if (hookedMetadataCount == 0 && contextTrackClasses.isNotEmpty()) {
            XposedBridge.log("$TAG [has_lyrics] 发现 ContextTrack 相关类 ${contextTrackClasses.size} 个但未匹配到 metadata()")
        }
    }

    private fun extractTrackIdFromArgs(args: Array<out Any?>?): Pair<String, String> {
        val uriRegex = Regex("spotify:track:([A-Za-z0-9]{15,30})")
        val rawIdRegex = Regex("^[A-Za-z0-9]{22}$")
        if (args != null) {
            for (arg in args) {
                val s = arg?.toString() ?: continue
                uriRegex.find(s)?.let { m ->
                    val tid = m.groupValues[1]
                    return "spotify:track:$tid" to tid
                }
            }
            for (arg in args) {
                val s = arg?.toString()?.trim() ?: continue
                if (rawIdRegex.matches(s)) {
                    return "spotify:track:$s" to s
                }
            }
        }
        val curTid = currentTrackRef.get()?.trackId.orEmpty()
        return if (curTid.isNotBlank()) "spotify:track:$curTid" to curTid else "" to ""
    }

    private fun wrapScrollSingleForInspect(
        ifaceName: String,
        method: Method,
        args: Array<out Any?>?,
        result: Any,
        classLoader: ClassLoader
    ): Any {
        val singleClass = runCatching { classLoader.loadClass("io.reactivex.rxjava3.core.Single") }.getOrNull() ?: return result
        if (!singleClass.isInstance(result)) return result
        val rxFunctionClass = runCatching { classLoader.loadClass("io.reactivex.rxjava3.functions.Function") }.getOrNull() ?: return result
        val mapMethod = singleClass.methods.firstOrNull {
            it.name == "map" && it.parameterTypes.size == 1 && it.parameterTypes[0] == rxFunctionClass
        } ?: return result

        val (trackUri, trackId) = extractTrackIdFromArgs(args)
        val mapper = Proxy.newProxyInstance(classLoader, arrayOf(rxFunctionClass)) { _, fnMethod, fnArgs ->
            if (fnMethod.name != "apply" || fnArgs.isNullOrEmpty()) return@newProxyInstance null
            val emitted = fnArgs[0] ?: return@newProxyInstance null
            handleNpvScrollResponse(emitted, trackUri, trackId, classLoader)
        }
        return runCatching { mapMethod.invoke(result, mapper) ?: result }.getOrDefault(result)
    }

    private data class ScrollCardTarget(
        val parentObj: Any,
        val structField: Field?,
        val structObj: Any,
        val listField: Field,
        val cardList: List<*>
    )

    private fun findScrollCardTarget(rootObj: Any, preferredListFieldName: String?, preferredItemCls: Class<*>?): ScrollCardTarget? {
        fun pickListField(container: Any): Pair<Field, List<*>>? {
            val fields = collectAllFields(container.javaClass).filter {
                !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type)
            }
            if (fields.isEmpty()) return null
            // 1. 优先命中已记住的卡片列表字段名
            if (!preferredListFieldName.isNullOrBlank()) {
                fields.firstOrNull { it.name == preferredListFieldName }?.let { f ->
                    f.isAccessible = true
                    (runCatching { f.get(container) }.getOrNull() as? List<*>)?.let { return f to it }
                }
            }
            // 2. 查找包含官方歌词卡或已知卡片类型的 List
            for (f in fields) {
                f.isAccessible = true
                val list = runCatching { f.get(container) }.getOrNull() as? List<*> ?: continue
                if (list.any { item ->
                        item != null && (
                            (preferredItemCls != null && preferredItemCls.isInstance(item)) ||
                                isLyricsScrollCardItem(item)
                            )
                    }
                ) {
                    return f to list
                }
            }
            // 3. 查找首个非空 Protobuf 消息 List，否则退回首个 List
            var firstPair: Pair<Field, List<*>>? = null
            for (f in fields) {
                f.isAccessible = true
                val list = runCatching { f.get(container) }.getOrNull() as? List<*> ?: continue
                if (firstPair == null) firstPair = f to list
                if (list.isNotEmpty() && list.firstOrNull()?.let { invokeToByteArray(it) != null } == true) {
                    return f to list
                }
            }
            return firstPair
        }

        // 路径 A：优先查找字段类型名含 NpvScrollStructure 的容器
        for (f in collectAllFields(rootObj.javaClass)) {
            if (Modifier.isStatic(f.modifiers)) continue
            if (f.type.simpleName.contains("NpvScrollStructure", ignoreCase = true) ||
                f.type.simpleName.contains("ScrollStructure", ignoreCase = true)
            ) {
                f.isAccessible = true
                val structObj = runCatching { f.get(rootObj) }.getOrNull() ?: continue
                val pair = pickListField(structObj)
                if (pair != null) {
                    return ScrollCardTarget(rootObj, f, structObj, pair.first, pair.second)
                }
            }
        }

        // 路径 B：自身直接包含卡片 List
        pickListField(rootObj)?.let { (lf, list) ->
            return ScrollCardTarget(rootObj, null, rootObj, lf, list)
        }

        // 路径 C：递归 1 层非 JDK 子对象（兼容混淆后 NpvScrollStructure 类名变化）
        for (f in collectAllFields(rootObj.javaClass)) {
            if (Modifier.isStatic(f.modifiers)) continue
            if (f.type.isPrimitive || f.type == String::class.java) continue
            if (f.type.name.startsWith("java.") || f.type.name.startsWith("android.")) continue
            f.isAccessible = true
            val child = runCatching { f.get(rootObj) }.getOrNull() ?: continue
            val pair = pickListField(child)
            if (pair != null) {
                return ScrollCardTarget(rootObj, f, child, pair.first, pair.second)
            }
        }
        return null
    }

    private fun handleNpvScrollResponse(emitted: Any, trackUri: String, trackId: String, classLoader: ClassLoader): Any {
        return runCatching {
            val cfg = readConfig()
            val effectiveTrackId = trackId.ifBlank { currentTrackRef.get()?.trackId.orEmpty() }

            // 提前热身外部歌词预取（若内存已有缓存则跳过，避免切回界面刷新 Scroll 卡片时重复推送词幕）
            if (cfg.enabled && effectiveTrackId.isNotBlank()) {
                val warmMeta = trackInfoById[effectiveTrackId]
                    ?: currentTrackRef.get()?.takeIf { it.title.isNotBlank() }
                if (warmMeta != null && !lyricsCacheByKey.containsKey(normalizeMetaKey(warmMeta))) {
                    prefetchLyricsAsync(warmMeta, cfg)
                }
            }

            val unwrapped = unwrapRetrofitResponseBody(emitted) ?: emitted
            val cachedTpl = cachedLyricsCardTemplate.get()
                ?: loadScrollCardTemplateFromDisk(classLoader)?.also { loaded ->
                    cachedLyricsCardTemplate.compareAndSet(null, loaded)
                }

            val target = findScrollCardTarget(
                rootObj = unwrapped,
                preferredListFieldName = cachedTpl?.listFieldName,
                preferredItemCls = cachedTpl?.itemCls
            ) ?: return emitted

            val cardList = target.cardList

            if (scrollLogCounter.incrementAndGet() <= 6) {
                val itemsSummary = cardList.mapIndexed { idx, item ->
                    if (item == null) "$idx:null" else "$idx:${summarizeProtoItem(item)}"
                }.joinToString(" | ")
                XposedBridge.log("$TAG [Scroll卡片][$effectiveTrackId] count=${cardList.size}: $itemsSummary")
            }

            val lyricsItem = cardList.firstOrNull { item -> item != null && isLyricsScrollCardItem(item) }

            if (lyricsItem != null) {
                val bytes = invokeToByteArray(lyricsItem)
                if (bytes != null && bytes.isNotEmpty() && effectiveTrackId.isNotBlank()) {
                    val structBytes = invokeToByteArray(target.structObj)
                    val protoFieldNum = SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(structBytes, bytes) ?: -1
                    val isFirstInMem = cachedLyricsCardTemplate.get() == null
                    val needUpgradeFieldNum = cachedTpl != null && cachedTpl.protoFieldNum <= 0 && protoFieldNum > 0
                    if (isFirstInMem || needUpgradeFieldNum || savedScrollTplToDisk.compareAndSet(false, true)) {
                        val nextTpl = ScrollCardTemplate(
                            itemCls = lyricsItem.javaClass,
                            bytes = bytes,
                            srcTrackId = effectiveTrackId,
                            listFieldName = target.listField.name,
                            protoFieldNum = protoFieldNum
                        )
                        cachedLyricsCardTemplate.set(nextTpl)
                        val saved = saveScrollCardTemplateToDisk(nextTpl)
                        XposedBridge.log("$TAG [Scroll歌词卡] 已缓存模板 (from=$effectiveTrackId, cls=${lyricsItem.javaClass.simpleName}, field=${target.listField.name}#$protoFieldNum, len=${bytes.size}, disk=$saved)")
                        DebugSnapshotReporter.updateCardStatus("官方卡片 (模板已存盘=$saved)")
                        DebugSnapshotReporter.log("卡片模板已缓存(disk=$saved)")
                    }
                }
                return emitted
            }

            // 当前曲目没有官方歌词卡片：用缓存模板为该曲目注入底部歌词卡片
            val tpl = cachedTpl ?: run {
                DebugSnapshotReporter.updateCardStatus("待捕获模板（请先播放一首自带官方歌词的歌曲一次）")
                return emitted
            }
            if (!cfg.enabled || effectiveTrackId.isBlank()) return emitted

            val patchedBytes = SpotifyLyricsProtobuf.patchTrackIdInProtoBytes(tpl.bytes, tpl.srcTrackId, effectiveTrackId)
            val newCardItem = parseProtobufFromClass(tpl.itemCls, patchedBytes)
                ?: parseProtobufFromClass(tpl.itemCls, replaceFixedAsciiBytes(tpl.bytes, tpl.srcTrackId, effectiveTrackId))
                ?: return emitted

            val injected = tryInjectCardIntoScrollResponse(
                responseObj = emitted,
                target = target,
                newCardItem = newCardItem,
                patchedCardBytes = patchedBytes,
                protoFieldNum = tpl.protoFieldNum
            )
            if (injected != null) {
                XposedBridge.log("$TAG [Scroll歌词卡] 已为无官方歌词曲目注入底部歌词卡片: $effectiveTrackId")
                DebugSnapshotReporter.updateCardStatus("已注入底部卡片 ($effectiveTrackId)")
                DebugSnapshotReporter.log("注入底部卡片成功: $effectiveTrackId")
                return injected
            } else {
                XposedBridge.log("$TAG [Scroll歌词卡] 注入失败 (listType=${cardList.javaClass.name}, fieldType=${target.listField.type.name})")
                DebugSnapshotReporter.updateCardStatus("卡片注入失败")
            }
            emitted
        }.onFailure { t ->
            XposedBridge.log("$TAG [Scroll处理异常] ${t.javaClass.simpleName}: ${t.message}")
        }.getOrDefault(emitted)
    }

    private fun invokeToByteArray(obj: Any): ByteArray? {
        val m = obj.javaClass.methods.firstOrNull {
            it.parameterTypes.isEmpty() && it.returnType == ByteArray::class.java &&
                (it.name == "toByteArray" || it.declaringClass == obj.javaClass.superclass || it.declaringClass == obj.javaClass.superclass?.superclass)
        } ?: return null
        return runCatching { m.invoke(obj) as? ByteArray }.getOrNull()
    }

    private fun isLyricsScrollCardItem(item: Any): Boolean {
        if (item.javaClass.name.contains("lyrics", ignoreCase = true)) return true
        for (f in collectAllFields(item.javaClass)) {
            if (Modifier.isStatic(f.modifiers)) continue
            f.isAccessible = true
            val v = runCatching { f.get(item) }.getOrNull() ?: continue
            if (v is String && v.contains("lyrics", ignoreCase = true)) return true
            if (v.javaClass.name.contains("lyrics", ignoreCase = true)) return true
        }
        val bytes = invokeToByteArray(item)
        if (bytes != null) {
            val ascii = String(bytes, Charsets.ISO_8859_1)
            if (ascii.contains("lyrics", ignoreCase = true)) return true
        }
        return false
    }

    private fun summarizeProtoItem(item: Any): String {
        val parts = mutableListOf<String>()
        for (f in collectAllFields(item.javaClass)) {
            if (Modifier.isStatic(f.modifiers)) continue
            if (f.name.startsWith("memoized") || f.name == "unknownFields") continue
            f.isAccessible = true
            val v = runCatching { f.get(item) }.getOrNull() ?: continue
            when (v) {
                is String -> if (v.isNotEmpty()) parts.add("${f.name}='${v.take(24)}'")
                is Int -> if (v != 0) parts.add("${f.name}=$v")
                is Boolean -> if (v) parts.add("${f.name}=true")
                else -> parts.add("${f.name}:${v.javaClass.simpleName}")
            }
        }
        return "${item.javaClass.simpleName}{${parts.joinToString(",")}}"
    }

    private fun tryInjectCardIntoScrollResponse(
        responseObj: Any,
        target: ScrollCardTarget,
        newCardItem: Any,
        patchedCardBytes: ByteArray,
        protoFieldNum: Int
    ): Any? {
        val cardList = target.cardList
        val listField = target.listField
        val structObj = target.structObj

        // 方式 1：直接在可变列表上 add(0, item)
        if (cardList is MutableList<*>) {
            val ok = runCatching {
                @Suppress("UNCHECKED_CAST")
                (cardList as MutableList<Any>).add(0, newCardItem)
                true
            }.getOrDefault(false)
            if (ok) return responseObj
        }

        // 方式 2：若 listField 接受 ArrayList，直接构造新列表写回
        if (listField.type.isAssignableFrom(ArrayList::class.java)) {
            val newList = ArrayList<Any?>(cardList.size + 1)
            newList.add(newCardItem)
            newList.addAll(cardList)
            val ok = runCatching {
                listField.isAccessible = true
                listField.set(structObj, newList)
                true
            }.getOrDefault(false)
            if (ok) return responseObj
        }

        // 方式 3：通过 ProtobufList 的 mutableCopyWithCapacity(int) 生成可变副本再替换字段
        val mutableCopyMethod = cardList.javaClass.methods.firstOrNull { m ->
            m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                listField.type.isAssignableFrom(m.returnType)
        }
        if (mutableCopyMethod != null) {
            val newList = runCatching { mutableCopyMethod.invoke(cardList, cardList.size + 1) }.getOrNull()
            if (newList is MutableList<*> && listField.type.isInstance(newList)) {
                val ok = runCatching {
                    @Suppress("UNCHECKED_CAST")
                    (newList as MutableList<Any>).add(0, newCardItem)
                    listField.isAccessible = true
                    listField.set(structObj, newList)
                    true
                }.getOrDefault(false)
                if (ok) return responseObj
            }
        }

        // 方式 4（兜底）：直接在 Protobuf Wire-Format 字节层插入 repeated 卡片字段并重建 NpvScrollStructure
        val structBytes = invokeToByteArray(structObj)
        if (structBytes != null) {
            val resolvedFieldNum = if (protoFieldNum > 0) {
                protoFieldNum
            } else {
                val firstExisting = cardList.firstOrNull()?.let { invokeToByteArray(it) }
                SpotifyLyricsProtobuf.findRepeatedFieldNumberForElement(structBytes, firstExisting) ?: 1
            }
            val rebuiltBytes = SpotifyLyricsProtobuf.injectRepeatedLengthDelimitedField(
                parentProtoBytes = structBytes,
                fieldNumber = resolvedFieldNum,
                itemBytes = patchedCardBytes,
                prepend = true
            )
            val rebuiltStruct = parseProtobufFromClass(structObj.javaClass, rebuiltBytes, structObj)
            if (rebuiltStruct != null) {
                if (target.structField != null) {
                    val ok = runCatching {
                        target.structField.isAccessible = true
                        target.structField.set(target.parentObj, rebuiltStruct)
                        true
                    }.getOrDefault(false)
                    if (ok) return responseObj
                } else if (responseObj === structObj) {
                    return rebuiltStruct
                }
            }
        }
        return null
    }

    private fun replaceFixedAsciiBytes(data: ByteArray, oldStr: String, newStr: String): ByteArray {
        if (oldStr.length != newStr.length || oldStr.isEmpty()) return data.copyOf()
        val oldBytes = oldStr.toByteArray(Charsets.UTF_8)
        val newBytes = newStr.toByteArray(Charsets.UTF_8)
        if (oldBytes.size != newBytes.size) return data.copyOf()
        val out = data.copyOf()
        var i = 0
        while (i <= out.size - oldBytes.size) {
            var match = true
            for (j in oldBytes.indices) {
                if (out[i + j] != oldBytes[j]) {
                    match = false
                    break
                }
            }
            if (match) {
                System.arraycopy(newBytes, 0, out, i, newBytes.size)
                i += oldBytes.size
            } else {
                i++
            }
        }
        return out
    }

    private fun wrapRxSingleIfApplicable(
        ifaceName: String,
        method: Method,
        args: Array<out Any?>?,
        result: Any,
        classLoader: ClassLoader
    ): Any {
        val singleClass = runCatching {
            classLoader.loadClass("io.reactivex.rxjava3.core.Single")
        }.getOrNull() ?: return result

        if (!singleClass.isInstance(result)) return result

        val trackIdArg = args?.firstOrNull { it is String } as? String
        val trackAtCallTime = currentTrackRef.get()
        val config = readConfig()
        if (!config.enabled) return result

        if (config.verboseLog) {
            XposedBridge.log("$TAG 拦截歌词 Retrofit 调用: $ifaceName.${method.name}(trackId=$trackIdArg)")
        }

        // 与 Spotify 官方请求并行启动外部歌词预取，避免串行等待触发底部卡片超时隐藏
        val prefetchMeta = trackIdArg?.let { trackInfoById[it] }?.takeIf { it.title.isNotBlank() }
            ?: trackAtCallTime?.takeIf { it.title.isNotBlank() }
            ?: currentTrackRef.get()?.takeIf { it.title.isNotBlank() }
        if (prefetchMeta != null) {
            prefetchLyricsAsync(prefetchMeta, config)
        }

        val rxFunctionClass = runCatching {
            classLoader.loadClass("io.reactivex.rxjava3.functions.Function")
        }.getOrNull() ?: return result

        val mapMethod = singleClass.methods.firstOrNull { m ->
            m.name == "map" && m.parameterTypes.size == 1 && m.parameterTypes[0] == rxFunctionClass
        } ?: return result

        // 1. 正常响应（HTTP 200）时替换歌词并保留专辑取色
        val mapper = Proxy.newProxyInstance(
            classLoader,
            arrayOf(rxFunctionClass)
        ) { _, fnMethod, fnArgs ->
            if (fnMethod.name != "apply" || fnArgs.isNullOrEmpty()) return@newProxyInstance null
            val emitted = fnArgs[0] ?: return@newProxyInstance null
            handleEmittedLyricsObject(emitted, trackIdArg, trackAtCallTime, readConfig())
        }

        var wrapped: Any = runCatching { mapMethod.invoke(result, mapper) ?: result }
            .onFailure { XposedBridge.log("$TAG Single.map 包装失败: ${it.message}") }
            .getOrDefault(result)

        // 2. 异常响应（如 Spotify 无官方歌词返回 HTTP 404）时，通过 onErrorResumeNext 从外部歌词源补全
        val targetProtoClass = (method.genericReturnType as? ParameterizedType)
            ?.actualTypeArguments
            ?.firstOrNull() as? Class<*>

        val onErrorResumeNextMethod = singleClass.methods.firstOrNull { m ->
            m.name == "onErrorResumeNext" &&
                m.parameterTypes.size == 1 &&
                m.parameterTypes[0] == rxFunctionClass
        }
        val singleJustMethod = singleClass.methods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) && m.name == "just" && m.parameterTypes.size == 1
        }
        val singleErrorMethod = singleClass.methods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.name == "error" &&
                m.parameterTypes.size == 1 &&
                m.parameterTypes[0] == Throwable::class.java
        }

        if (targetProtoClass != null && onErrorResumeNextMethod != null && singleJustMethod != null && singleErrorMethod != null) {
            val errorResumer = Proxy.newProxyInstance(
                classLoader,
                arrayOf(rxFunctionClass)
            ) { _, fnMethod, fnArgs ->
                if (fnMethod.name != "apply" || fnArgs.isNullOrEmpty()) return@newProxyInstance null
                val err = fnArgs[0] as? Throwable ?: return@newProxyInstance null
                val curCfg = readConfig()
                if (!curCfg.enabled) {
                    return@newProxyInstance singleErrorMethod.invoke(null, err)
                }
                if (curCfg.verboseLog) {
                    XposedBridge.log("$TAG Spotify 原歌词请求失败 (${err.javaClass.simpleName}: ${err.message})，尝试外部歌词源补全 (trackId=$trackIdArg)")
                }
                val fallbackObj = buildFallbackProtobufResponse(targetProtoClass, trackIdArg, trackAtCallTime, curCfg)
                if (fallbackObj != null) {
                    singleJustMethod.invoke(null, fallbackObj)
                } else {
                    singleErrorMethod.invoke(null, err)
                }
            }

            wrapped = runCatching { onErrorResumeNextMethod.invoke(wrapped, errorResumer) ?: wrapped }
                .onFailure { XposedBridge.log("$TAG Single.onErrorResumeNext 包装失败: ${it.message}") }
                .getOrDefault(wrapped)
        }

        return wrapped
    }

    private fun normalizeMetaKey(meta: TrackInfo): String =
        "${meta.title.trim().lowercase()}|${meta.artist.trim().lowercase()}"

    private fun readManualOverride(trackId: String?, title: String, artist: String): LyricsResult? {
        runCatching { xOverridePrefs.reload() }
        return LyricsOverrideStore.readOverride(xOverridePrefs, trackId, title, artist)
    }

    private fun readTrackOffsetMs(trackId: String?, title: String, artist: String): Long {
        if (!trackId.isNullOrBlank()) {
            liveTrackOffsets[LyricsOverrideStore.buildOffsetTrackKey(trackId)]?.let { return it }
        }
        if (title.isNotBlank()) {
            liveTrackOffsets[LyricsOverrideStore.buildOffsetMetaKey(title, artist)]?.let { return it }
            liveTrackOffsets["off_title:${title.trim().lowercase()}"]?.let { return it }
        }
        runCatching { xOverridePrefs.reload() }
        return LyricsOverrideStore.readTrackOffset(xOverridePrefs, trackId, title, artist).toLong()
    }

    private fun applyConfiguredOffset(
        result: LyricsResult,
        trackId: String?,
        meta: TrackInfo,
        config: HookConfig,
        applyDisplayPrefs: Boolean = false
    ): LyricsResult {
        val base = if (applyDisplayPrefs) LyricsEngine.applyDisplayPreferences(result, config) else result
        val totalOffsetMs = config.globalOffsetMs.toLong() + readTrackOffsetMs(trackId ?: meta.trackId, meta.title, meta.artist)
        return base.withOffset(totalOffsetMs)
    }

    private fun pushToLyriconIfCurrent(
        meta: TrackInfo,
        result: LyricsResult,
        config: HookConfig,
        force: Boolean = false
    ) {
        if (LyriconBridge.isSameTrack(currentTrackRef.get(), meta)) {
            val applied = config.globalOffsetMs.toLong() + readTrackOffsetMs(meta.trackId, meta.title, meta.artist)
            LyriconBridge.pushLyrics(meta, result, config, force = force, appliedTrackAndGlobalOffsetMs = applied)
        }
    }

    private fun ensureSyncBroadcastReceiver() {
        if (!syncReceiverRegistered.compareAndSet(false, true)) return
        val app = runCatching { AndroidAppHelper.currentApplication() }.getOrNull()
        if (app == null) {
            syncReceiverRegistered.set(false)
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val cur = currentTrackRef.get()
                if (intent != null) {
                    if (intent.hasExtra("global_offset_ms")) {
                        liveGlobalOffsetOverride = intent.getIntExtra("global_offset_ms", 0)
                    }
                    if (intent.hasExtra("lyricon_offset_ms")) {
                        liveLyriconOffsetOverride = intent.getIntExtra("lyricon_offset_ms", -300)
                    }
                    if (intent.getBooleanExtra("has_track_offset", false)) {
                        val offMs = intent.getIntExtra("track_offset_ms", 0).toLong()
                        val tid = intent.getStringExtra("track_id").orEmpty()
                        val title = intent.getStringExtra("track_title").orEmpty()
                        val artist = intent.getStringExtra("track_artist").orEmpty()
                        if (tid.isNotBlank()) {
                            liveTrackOffsets[LyricsOverrideStore.buildOffsetTrackKey(tid)] = offMs
                        }
                        if (title.isNotBlank()) {
                            liveTrackOffsets[LyricsOverrideStore.buildOffsetMetaKey(title, artist)] = offMs
                            liveTrackOffsets["off_title:${title.trim().lowercase()}"] = offMs
                        }
                        // 同步绑定到当前 MediaSession 曲目键，避免 ContextTrack 与 MediaSession 歌手格式差异导致未命中
                        if (cur != null && cur.title.isNotBlank()) {
                            if (cur.trackId.isNotBlank()) {
                                liveTrackOffsets[LyricsOverrideStore.buildOffsetTrackKey(cur.trackId)] = offMs
                            }
                            liveTrackOffsets[LyricsOverrideStore.buildOffsetMetaKey(cur.title, cur.artist)] = offMs
                            liveTrackOffsets["off_title:${cur.title.trim().lowercase()}"] = offMs
                        }
                    }
                }
                if (cur == null || cur.title.isBlank()) return
                val cfg = readConfig()
                if (!cfg.enabled || !cfg.sendToLyricon) return
                val trackOff = readTrackOffsetMs(cur.trackId, cur.title, cur.artist)
                DebugSnapshotReporter.log("实时同步偏移: 单曲=${trackOff}ms, 全局=${cfg.globalOffsetMs}ms, 词幕=${cfg.lyriconOffsetMs}ms")
                prefetchExecutor.execute {
                    resyncCurrentTrackToLyricon(cur, cfg)
                }
            }
        }
        val filter = IntentFilter(ACTION_SYNC_CONFIG)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
            XposedBridge.log("$TAG 已注册配置实时同步广播监听")
        }.onFailure {
            syncReceiverRegistered.set(false)
            XposedBridge.log("$TAG 注册配置同步广播失败: ${it.message}")
        }
    }

    /**
     * 偏移/双语配置变化时 0ms 重算并强制重推词幕，不再清空缓存重复联网。
     */
    private fun resyncCurrentTrackToLyricon(cur: TrackInfo, config: HookConfig) {
        ensureCacheMatchesConfig(config)
        val effectiveTrackId = cur.trackId.takeIf { it.isNotBlank() }
        val manual = readManualOverride(effectiveTrackId, cur.title, cur.artist)
        if (manual != null) {
            val shifted = applyConfiguredOffset(manual, effectiveTrackId, cur, config, applyDisplayPrefs = true)
            val offMs = config.globalOffsetMs.toLong() + readTrackOffsetMs(effectiveTrackId, cur.title, cur.artist)
            DebugSnapshotReporter.updateLyrics(
                shifted.provider,
                when { shifted.hasSyllables() -> "逐字同步"; shifted.isSynced -> "逐行同步"; else -> "纯文本" },
                "实时偏移 (${offMs}ms) · 手动指定 (${shifted.lines.size}行)",
                shifted.lines
            )
            pushToLyriconIfCurrent(cur, shifted, config, force = true)
            return
        }
        val metaKey = normalizeMetaKey(cur)
        val rawCached = (effectiveTrackId?.let { lyricsCacheByKey[it] } ?: lyricsCacheByKey[metaKey])?.first
            ?: readLyricsFromDiskCache(metaKey, lastSourceSignature)
        if (rawCached != null) {
            val shifted = applyConfiguredOffset(rawCached, effectiveTrackId, cur, config)
            val offMs = config.globalOffsetMs.toLong() + readTrackOffsetMs(effectiveTrackId, cur.title, cur.artist)
            DebugSnapshotReporter.updateLyrics(
                shifted.provider,
                when { shifted.hasSyllables() -> "逐字同步"; shifted.isSynced -> "逐行同步"; else -> "纯文本" },
                "实时偏移 (${offMs}ms) · ${shifted.provider} (${shifted.lines.size}行)",
                shifted.lines
            )
            pushToLyriconIfCurrent(cur, shifted, config, force = true)
            return
        }
        prefetchLyricsAsync(cur, config, forceLyriconPush = true)
    }

    /**
     * 缓存签名仅包含影响歌词文本内容的源顺序、双语/副行模式和繁简开关；
     * 偏移量 (globalOffsetMs / lyriconOffsetMs / 单曲偏移) 在读取时实时叠加，避免微调偏移触发重新联网。
     */
    private fun buildCacheSignature(config: HookConfig): String {
        return config.activeSources().joinToString(",") { it.name } +
            "|bm=${config.effectiveBilingualMode.name}|sm=${config.secondaryMode.name}|s=${config.convertToSimplified}"
    }

    private fun ensureCacheMatchesConfig(config: HookConfig) {
        val orderSig = buildCacheSignature(config)
        if (orderSig != lastSourceSignature) {
            lastSourceSignature = orderSig
            lyricsCacheByKey.clear()
            inFlightLyrics.clear()
        }
    }

    private fun prefetchLyricsAsync(
        meta: TrackInfo,
        config: HookConfig,
        forceLyriconPush: Boolean = false
    ): CompletableFuture<Pair<LyricsResult?, String>> {
        ensureCacheMatchesConfig(config)
        val manual = readManualOverride(meta.trackId, meta.title, meta.artist)
        if (manual != null) {
            val shifted = applyConfiguredOffset(manual, meta.trackId, meta, config, applyDisplayPrefs = true)
            pushToLyriconIfCurrent(meta, shifted, config, force = forceLyriconPush)
            return CompletableFuture.completedFuture(shifted to "手动指定命中 (${shifted.lines.size}行)")
        }
        val metaKey = normalizeMetaKey(meta)
        lyricsCacheByKey[metaKey]?.let { (rawCached, chain) ->
            val shifted = applyConfiguredOffset(rawCached, meta.trackId, meta, config)
            pushToLyriconIfCurrent(meta, shifted, config, force = forceLyriconPush)
            return CompletableFuture.completedFuture(shifted to chain)
        }
        val sig = lastSourceSignature
        readLyricsFromDiskCache(metaKey, sig)?.let { diskHit ->
            val chain = "本地缓存命中 (${diskHit.provider}, ${diskHit.lines.size}行)"
            lyricsCacheByKey[metaKey] = diskHit to chain
            val shifted = applyConfiguredOffset(diskHit, meta.trackId, meta, config)
            pushToLyriconIfCurrent(meta, shifted, config, force = forceLyriconPush)
            return CompletableFuture.completedFuture(shifted to chain)
        }
        return inFlightLyrics.computeIfAbsent(metaKey) {
            CompletableFuture.supplyAsync({
                try {
                    val trace = LyricsEngine.fetchWithTrace(meta, config)
                    val chain = trace.formatChain()
                    val curCfg = readConfig()
                    val rawHit = trace.result
                    if (rawHit != null) {
                        writeLyricsToDiskCache(metaKey, buildCacheSignature(curCfg), rawHit)
                        lyricsCacheByKey[metaKey] = rawHit to chain
                    }
                    val res = rawHit?.let { applyConfiguredOffset(it, meta.trackId, meta, curCfg) }
                    if (res != null) {
                        pushToLyriconIfCurrent(meta, res, curCfg, force = forceLyriconPush)
                    }
                    res to chain
                } finally {
                    inFlightLyrics.remove(metaKey)
                }
            }, prefetchExecutor)
        }
    }

    private fun fetchExternalLyrics(
        trackIdArg: String?,
        trackAtCallTime: TrackInfo?,
        config: HookConfig
    ): Pair<TrackInfo, LyricsResult>? {
        val meta = trackIdArg?.let { trackInfoById[it] }?.takeIf { it.title.isNotBlank() }
            ?: trackAtCallTime?.takeIf { it.title.isNotBlank() }
            ?: currentTrackRef.get()?.takeIf { it.title.isNotBlank() }
            ?: trackIdArg?.let { LyricsEngine.resolveTrackInfo(it, null) }
            ?: run {
                XposedBridge.log("$TAG 无法获取曲目信息，跳过替换")
                return null
            }

        val resolvedTrackId = trackIdArg?.takeIf { it.isNotBlank() } ?: meta.trackId
        val resolvedMeta = if (resolvedTrackId.isNotBlank() && meta.trackId != resolvedTrackId) {
            meta.copy(trackId = resolvedTrackId)
        } else {
            meta
        }

        // 回填当前播放曲目的 trackId，确保单曲偏移同时命中 off_tid 与 off_meta
        if (resolvedTrackId.isNotBlank()) {
            val cur = currentTrackRef.get()
            if (cur != null && cur.trackId.isBlank() && LyriconBridge.isSameTrack(cur, resolvedMeta)) {
                currentTrackRef.set(cur.copy(trackId = resolvedTrackId))
            }
        }

        ensureCacheMatchesConfig(config)
        val isCurrent = LyriconBridge.isSameTrack(currentTrackRef.get(), resolvedMeta)
        if (isCurrent) {
            DebugSnapshotReporter.setPriorityOrder(
                config.activeSources().joinToString(" → ") { it.shortLabel }.ifBlank { "全部关闭" }
            )
            DebugSnapshotReporter.updateTrack(resolvedMeta.title, resolvedMeta.artist, resolvedTrackId, resolvedMeta.durationMs)
        }

        // 0. 优先命中用户在「实况」中手动绑定的歌词覆盖
        val manualOverride = readManualOverride(resolvedTrackId, resolvedMeta.title, resolvedMeta.artist)
            ?.let { applyConfiguredOffset(it, resolvedTrackId, resolvedMeta, config, applyDisplayPrefs = true) }
        if (manualOverride != null) {
            val chain = "手动指定命中 (${manualOverride.lines.size}行)"
            if (isCurrent) {
                DebugSnapshotReporter.updateLyrics(
                    manualOverride.provider,
                    when { manualOverride.hasSyllables() -> "逐字同步"; manualOverride.isSynced -> "逐行同步"; else -> "纯文本" },
                    chain,
                    manualOverride.lines
                )
                DebugSnapshotReporter.log("命中手动覆盖: ${resolvedMeta.title} -> ${manualOverride.provider} (${manualOverride.lines.size}行)")
            }
            pushToLyriconIfCurrent(resolvedMeta, manualOverride, config)
            return resolvedMeta to manualOverride
        }

        val metaKey = normalizeMetaKey(resolvedMeta)
        val tidKey = resolvedTrackId.takeIf { it.isNotBlank() }
        val cachedPair = (tidKey?.let { lyricsCacheByKey[it] } ?: lyricsCacheByKey[metaKey])
        if (cachedPair != null) {
            val (rawCached, chain) = cachedPair
            val shifted = applyConfiguredOffset(rawCached, resolvedTrackId, resolvedMeta, config)
            if (isCurrent) {
                DebugSnapshotReporter.updateLyrics(
                    shifted.provider,
                    "缓存命中 · ${when { shifted.hasSyllables() -> "逐字同步"; shifted.isSynced -> "逐行同步"; else -> "纯文本" }}",
                    chain,
                    shifted.lines
                )
            }
            pushToLyriconIfCurrent(resolvedMeta, shifted, config)
            return resolvedMeta to shifted
        }

        val future = prefetchLyricsAsync(resolvedMeta, config)
        val (fetched, chain) = runCatching {
            future.get(6000L, TimeUnit.MILLISECONDS)
        }.getOrElse { null to "抓取超时" }

        if (fetched == null) {
            XposedBridge.log("$TAG 外部歌词源未命中 (${resolvedMeta.title} - ${resolvedMeta.artist}) | $chain")
            if (isCurrent) {
                DebugSnapshotReporter.updateLyrics("未命中", "全部源无结果", chain, emptyList())
                DebugSnapshotReporter.log("未命中: ${resolvedMeta.title} | $chain")
            }
            return null
        }

        // 将原始未偏移缓存同步索引到 trackId（prefetch 已写入 metaKey）
        if (tidKey != null) {
            lyricsCacheByKey[metaKey]?.let { lyricsCacheByKey[tidKey] = it }
        }
        if (isCurrent) {
            DebugSnapshotReporter.updateLyrics(
                fetched.provider,
                when { fetched.hasSyllables() -> "逐字同步"; fetched.isSynced -> "逐行同步"; else -> "纯文本" },
                chain,
                fetched.lines
            )
            DebugSnapshotReporter.log("命中 ${fetched.provider}(${fetched.lines.size}行) | $chain")
        }
        pushToLyriconIfCurrent(resolvedMeta, fetched, config)
        return resolvedMeta to fetched
    }

    private fun buildFallbackProtobufResponse(
        targetProtoClass: Class<*>,
        trackIdArg: String?,
        trackAtCallTime: TrackInfo?,
        config: HookConfig
    ): Any? {
        return runCatching {
            val (meta, fetched) = fetchExternalLyrics(trackIdArg, trackAtCallTime, config) ?: return null
            val fallbackColors = lastValidColorsRef.get()
                ?: loadColorDataFromDisk()?.also { loaded -> lastValidColorsRef.compareAndSet(null, loaded) }
            val newBytes = SpotifyLyricsProtobuf.encodeRoot(fetched, fallbackColors)
            val constructed = parseProtobufFromClass(targetProtoClass, newBytes)
            if (constructed != null) {
                XposedBridge.log("$TAG [Protobuf-补全] 无原歌词曲目补全成功: ${meta.title} -> ${fetched.provider} (${fetched.lines.size} 行)")
                DebugSnapshotReporter.log("[404补全] ${meta.title} -> ${fetched.provider}")
            } else {
                XposedBridge.log("$TAG [Protobuf-补全] 无法构造 ${targetProtoClass.name}")
            }
            constructed
        }.onFailure { t ->
            XposedBridge.log("$TAG [Protobuf-补全] 异常: ${t.javaClass.simpleName}: ${t.message}")
        }.getOrNull()
    }

    private fun handleEmittedLyricsObject(
        emitted: Any,
        trackIdArg: String?,
        trackAtCallTime: TrackInfo?,
        config: HookConfig
    ): Any {
        return runCatching {
            val bodyObj = unwrapRetrofitResponseBody(emitted)
            val targetObj = bodyObj ?: emitted

            val (meta, fetched) = fetchExternalLyrics(trackIdArg, trackAtCallTime, config)
                ?: return emitted

            // 路径 1：Protobuf GeneratedMessageLite 重建（保留原专辑取色）
            val protoReplaced = tryReplaceProtobufMessage(targetObj, fetched, config.preserveOriginalColors)
            if (protoReplaced != null) {
                XposedBridge.log("$TAG [Protobuf] 歌词替换成功: ${meta.title} -> ${fetched.provider} (${fetched.lines.size} 行)")
                DebugSnapshotReporter.log("[200替换] ${meta.title} -> ${fetched.provider}")
                return if (bodyObj != null) {
                    replaceRetrofitResponseBody(emitted, protoReplaced) ?: emitted
                } else {
                    protoReplaced
                }
            }

            // 路径 2：普通 Kotlin / Java 数据类内存替换
            val mutated = tryMutateLyricsObjectInMemory(targetObj, fetched)
            if (mutated) {
                XposedBridge.log("$TAG [内存替换] 歌词替换成功: ${meta.title} -> ${fetched.provider} (${fetched.lines.size} 行)")
            } else {
                logObjectStructure(targetObj, 0)
            }
            emitted
        }.onFailure { t ->
            XposedBridge.log("$TAG 处理歌词返回对象异常: ${t.javaClass.simpleName}: ${t.message}")
        }.getOrDefault(emitted)
    }

    private fun unwrapRetrofitResponseBody(obj: Any): Any? {
        val name = obj.javaClass.name
        if (!name.contains("Response", ignoreCase = true) && !name.startsWith("retrofit2.")) {
            val hasRawResp = obj.javaClass.declaredFields.any { it.type.name.contains("Response", ignoreCase = true) }
            if (!hasRawResp) return null
        }
        val bodyMethod = obj.javaClass.methods.firstOrNull {
            it.name == "body" && it.parameterTypes.isEmpty()
        }
        if (bodyMethod != null) {
            return runCatching { bodyMethod.invoke(obj) }.getOrNull()
        }
        return null
    }

    private fun replaceRetrofitResponseBody(responseWrapper: Any, newBody: Any): Any? {
        for (f in responseWrapper.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            f.isAccessible = true
            val cur = runCatching { f.get(responseWrapper) }.getOrNull() ?: continue
            if (cur.javaClass == newBody.javaClass) {
                f.set(responseWrapper, newBody)
                return responseWrapper
            }
        }
        return null
    }

    private fun tryReplaceProtobufMessage(
        obj: Any,
        fetched: LyricsResult,
        preserveColors: Boolean
    ): Any? {
        val cls = obj.javaClass
        val superCls = cls.superclass ?: return null
        if (superCls == Any::class.java) return null

        val toByteArrayMethod = cls.methods.firstOrNull { m ->
            m.parameterTypes.isEmpty() && m.returnType == ByteArray::class.java &&
                (m.name == "toByteArray" || m.declaringClass == superCls || m.declaringClass == superCls.superclass)
        } ?: return null

        val origBytes = runCatching { toByteArrayMethod.invoke(obj) as? ByteArray }.getOrNull()
        val origColors = if (preserveColors) SpotifyLyricsProtobuf.extractRawColorsBytes(origBytes) else null
        if (origColors != null && origColors.isNotEmpty()) {
            lastValidColorsRef.set(origColors)
            if (savedColorDataToDisk.compareAndSet(false, true)) {
                saveColorDataToDisk(origColors)
            }
            if (!loggedColorDataOnce) {
                loggedColorDataOnce = true
                val hex = origColors.joinToString("") { "%02x".format(it) }
                XposedBridge.log("$TAG [ColorData样本] len=${origColors.size}, hex=$hex")
            }
        }
        val newBytes = SpotifyLyricsProtobuf.encodeRoot(fetched, origColors)

        return parseProtobufFromClass(cls, newBytes, obj)
    }

    private fun parseProtobufFromClass(
        cls: Class<*>,
        protoBytes: ByteArray,
        defaultInstanceHint: Any? = null
    ): Any? {
        val superCls = cls.superclass ?: return null
        if (superCls == Any::class.java) return null

        // 1. 直接查找 static parseFrom(byte[])
        val directParse = cls.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.returnType == cls &&
                m.parameterTypes.size == 1 &&
                m.parameterTypes[0] == ByteArray::class.java
        }
        if (directParse != null) {
            directParse.isAccessible = true
            return runCatching { directParse.invoke(null, protoBytes) }.getOrNull()
        }

        // 2. 通过 GeneratedMessageLite.parseFrom(defaultInstance, byte[]) 构造
        val baseParse = superCls.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.returnType == superCls &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes[0] == superCls &&
                m.parameterTypes[1] == ByteArray::class.java
        } ?: return null

        val defaultInstance = defaultInstanceHint ?: cls.declaredFields.firstOrNull { f ->
            Modifier.isStatic(f.modifiers) && f.type == cls
        }?.let { f ->
            f.isAccessible = true
            runCatching { f.get(null) }.getOrNull()
        } ?: return null

        baseParse.isAccessible = true
        return runCatching { baseParse.invoke(null, defaultInstance, protoBytes) }.getOrNull()
    }

    private fun tryMutateLyricsObjectInMemory(rootObj: Any, fetched: LyricsResult): Boolean {
        val visited = mutableSetOf<Any>()
        val queue = ArrayDeque<Any>()
        queue.add(rootObj)

        var steps = 0
        while (queue.isNotEmpty() && steps < 25) {
            steps++
            val current = queue.removeFirst()
            if (!visited.add(current)) continue

            for (field in collectAllFields(current.javaClass)) {
                if (Modifier.isStatic(field.modifiers)) continue
                field.isAccessible = true
                val value = runCatching { field.get(current) }.getOrNull() ?: continue

                if (value is List<*> && value.isNotEmpty()) {
                    val sample = value.firstOrNull() ?: continue
                    val newLines = tryBuildLineList(sample, fetched)
                    if (newLines != null) {
                        field.set(current, newLines)
                        return true
                    }
                } else if (value !is String && value !is Number && value !is Boolean &&
                    !value.javaClass.name.startsWith("java.") &&
                    !value.javaClass.name.startsWith("android.")
                ) {
                    queue.add(value)
                }
            }
        }
        return false
    }

    private fun tryBuildLineList(sampleLine: Any, fetched: LyricsResult): List<Any>? {
        val lineClass = sampleLine.javaClass
        val fields = collectAllFields(lineClass).filter { !Modifier.isStatic(it.modifiers) }
        val hasLong = fields.any { it.type == Long::class.javaPrimitiveType || it.type == Long::class.javaObjectType }
        val hasString = fields.any { it.type == String::class.java }
        if (!hasLong || !hasString) return null

        val ctor: Constructor<*> = lineClass.declaredConstructors.firstOrNull { c ->
            val p = c.parameterTypes
            p.any { it == Long::class.javaPrimitiveType || it == Long::class.javaObjectType } &&
                p.any { it == String::class.java }
        } ?: return null
        ctor.isAccessible = true

        val sampleFieldValues = fields.map { f ->
            f.isAccessible = true
            f.type to runCatching { f.get(sampleLine) }.getOrNull()
        }

        val result = ArrayList<Any>(fetched.lines.size)
        for (line in fetched.lines) {
            var assignedStart = false
            var assignedWords = false
            val args = ctor.parameterTypes.map { pType ->
                when {
                    (pType == Long::class.javaPrimitiveType || pType == Long::class.javaObjectType) && !assignedStart -> {
                        assignedStart = true
                        line.startTimeMs
                    }
                    pType == Long::class.javaPrimitiveType || pType == Long::class.javaObjectType -> 0L
                    pType == String::class.java && !assignedWords -> {
                        assignedWords = true
                        line.words
                    }
                    pType == String::class.java -> ""
                    List::class.java.isAssignableFrom(pType) -> emptyList<Any>()
                    pType == Boolean::class.javaPrimitiveType || pType == Boolean::class.javaObjectType -> false
                    pType == Int::class.javaPrimitiveType || pType == Int::class.javaObjectType -> 0
                    else -> sampleFieldValues.firstOrNull { it.first == pType }?.second
                }
            }.toTypedArray()

            val constructed = runCatching { ctor.newInstance(*args) }.getOrNull() ?: return null
            result.add(constructed)
        }
        return result
    }

    private fun logObjectStructure(obj: Any, depth: Int) {
        if (depth > 2) return
        val indent = "  ".repeat(depth)
        val fields = collectAllFields(obj.javaClass).filter { !Modifier.isStatic(it.modifiers) }
        val summary = fields.take(10).joinToString { f ->
            f.isAccessible = true
            val v = runCatching { f.get(obj) }.getOrNull()
            val extra = when (v) {
                is List<*> -> "List(${v.size}:${v.firstOrNull()?.javaClass?.simpleName})"
                is String -> "\"${v.take(24)}\""
                else -> v?.javaClass?.simpleName ?: "null"
            }
            "${f.name}:${f.type.simpleName}=$extra"
        }
        XposedBridge.log("$TAG $indent[结构] ${obj.javaClass.name}: [$summary]")
    }

    private fun collectAllFields(clazz: Class<*>): List<Field> {
        val list = mutableListOf<Field>()
        var c: Class<*>? = clazz
        while (c != null && c != Any::class.java) {
            list.addAll(c.declaredFields)
            c = c.superclass
        }
        return list
    }

    private fun resolveCacheDir(): File? {
        val fromApp = runCatching { AndroidAppHelper.currentApplication()?.cacheDir }.getOrNull()
        if (fromApp != null && (fromApp.exists() || fromApp.mkdirs())) return fromApp
        val fallback = File("/data/data/$SPOTIFY_PKG/cache")
        if (fallback.exists() || fallback.mkdirs()) return fallback
        return null
    }

    private fun saveScrollCardTemplateToDisk(tpl: ScrollCardTemplate): Boolean {
        return runCatching {
            val dir = resolveCacheDir() ?: return false
            val target = File(dir, SCROLL_TPL_CACHE_FILE)
            val tmp = File(dir, "$SCROLL_TPL_CACHE_FILE.tmp")
            DataOutputStream(FileOutputStream(tmp)).use { dos ->
                dos.writeInt(SCROLL_TPL_FORMAT_VERSION)
                dos.writeLong(spotifyApkStamp)
                dos.writeUTF(tpl.itemCls.name)
                dos.writeUTF(tpl.srcTrackId)
                dos.writeUTF(tpl.listFieldName)
                dos.writeInt(tpl.protoFieldNum)
                dos.writeInt(tpl.bytes.size)
                dos.write(tpl.bytes)
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }.getOrDefault(false)
    }

    private fun loadScrollCardTemplateFromDisk(classLoader: ClassLoader): ScrollCardTemplate? {
        if (loadedScrollTplFromDisk.get()) return null
        val dir = resolveCacheDir() ?: return null
        loadedScrollTplFromDisk.set(true)
        return runCatching {
            val file = File(dir, SCROLL_TPL_CACHE_FILE)
            if (!file.exists() || !file.isFile) return null
            DataInputStream(FileInputStream(file)).use { dis ->
                val version = dis.readInt()
                if (version != 1 && version != SCROLL_TPL_FORMAT_VERSION) return null
                val stamp = dis.readLong()
                if (spotifyApkStamp != 0L && stamp != spotifyApkStamp) {
                    XposedBridge.log("$TAG [Scroll歌词卡] Spotify 版本已变化，忽略旧磁盘模板缓存")
                    return null
                }
                val className = dis.readUTF()
                val srcTrackId = dis.readUTF()
                val listFieldName = if (version >= 2) dis.readUTF() else ""
                val protoFieldNum = if (version >= 2) dis.readInt() else -1
                val len = dis.readInt()
                if (len <= 0 || len > 65536 || srcTrackId.isBlank()) return null
                val bytes = ByteArray(len)
                dis.readFully(bytes)

                val cls = runCatching { classLoader.loadClass(className) }.getOrNull() ?: return null
                // 校验反序列化可用，防止陈旧或损坏缓存导致崩溃
                if (parseProtobufFromClass(cls, bytes) == null) return null
                XposedBridge.log("$TAG [Scroll歌词卡] 已从本地缓存加载模板 (from=$srcTrackId, cls=${cls.simpleName}, field=$listFieldName#$protoFieldNum, len=$len)")
                DebugSnapshotReporter.updateCardStatus("已从磁盘加载模板 (from=$srcTrackId)")
                DebugSnapshotReporter.log("磁盘模板加载成功 ($len B)")
                ScrollCardTemplate(cls, bytes, srcTrackId, listFieldName, protoFieldNum)
            }
        }.onFailure { t ->
            XposedBridge.log("$TAG [Scroll歌词卡] 读取本地模板缓存失败: ${t.message}")
        }.getOrNull()
    }

    private fun diskCacheFileName(metaKey: String, configSig: String): String {
        val raw = "$metaKey|$configSig"
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02x", b.toInt() and 0xff))
        return "${sb}.json"
    }

    private fun readLyricsFromDiskCache(metaKey: String, configSig: String): LyricsResult? {
        return runCatching {
            val base = resolveCacheDir() ?: return null
            val dir = File(base, LYRICS_DISK_CACHE_DIR)
            if (!dir.exists()) return null
            val file = File(dir, diskCacheFileName(metaKey, configSig))
            if (!file.exists() || !file.isFile) return null
            file.setLastModified(System.currentTimeMillis())
            LyricsOverrideStore.deserializeResult(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun writeLyricsToDiskCache(metaKey: String, configSig: String, result: LyricsResult) {
        runCatching {
            val base = resolveCacheDir() ?: return
            val dir = File(base, LYRICS_DISK_CACHE_DIR)
            if (!dir.exists() && !dir.mkdirs()) return
            val target = File(dir, diskCacheFileName(metaKey, configSig))
            val tmp = File(dir, "${target.name}.tmp")
            tmp.writeText(LyricsOverrideStore.serializeResult(result), Charsets.UTF_8)
            if (target.exists()) target.delete()
            tmp.renameTo(target)

            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
            if (files.size > MAX_DISK_CACHE_FILES) {
                files.sortBy { it.lastModified() }
                val toDelete = files.size - MAX_DISK_CACHE_FILES
                for (i in 0 until toDelete) {
                    runCatching { files[i].delete() }
                }
            }
        }
    }

    private fun saveColorDataToDisk(bytes: ByteArray) {
        runCatching {
            val dir = resolveCacheDir() ?: return
            val target = File(dir, COLOR_DATA_CACHE_FILE)
            val tmp = File(dir, "$COLOR_DATA_CACHE_FILE.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    private fun loadColorDataFromDisk(): ByteArray? {
        if (loadedColorDataFromDisk.get()) return null
        val dir = resolveCacheDir() ?: return null
        loadedColorDataFromDisk.set(true)
        return runCatching {
            val file = File(dir, COLOR_DATA_CACHE_FILE)
            if (!file.exists() || !file.isFile || file.length() !in 1..1024) return null
            file.readBytes()
        }.getOrNull()
    }

    private fun readConfig(): HookConfig {
        runCatching { xPrefs.reload() }
        val base = HookPrefs.read(xPrefs)
        val liveGo = liveGlobalOffsetOverride
        val liveLo = liveLyriconOffsetOverride
        return if (liveGo != null || liveLo != null) {
            base.copy(
                globalOffsetMs = liveGo ?: base.globalOffsetMs,
                lyriconOffsetMs = liveLo ?: base.lyriconOffsetMs
            )
        } else {
            base
        }
    }
}
