# Spotify Lyrics Hook (LSPosed + DexKit)

免修补直接 Hook Spotify 歌词接口的 LSPosed 模块 + Jetpack Compose 配置端二合一应用。

## 工作原理
1. **MediaSession 元数据捕获**：Hook `MediaSession.setMetadata` 实时缓存当前播放曲目的歌名、歌手与时长。
2. **DexKit 动态定位 OkHttp**：在 `com.spotify.music` 主进程加载时按特征字符串动态定位混淆后的 OkHttp `RealCall.getResponseWithInterceptorChain()`。
3. **进程内无代理替换**：仅拦截路径包含 `/color-lyrics/v2/track/{trackId}` 的响应，通过纯 JDK `HttpURLConnection` 拉取 **网易云音乐（支持 `tlyric` 双语合并）** 或 **LRCLIB** 歌词，保留 Spotify 原响应 `colors` 背景配色并重建 `Response` 返回。

## 使用步骤
1. 安装 `SpotifyLyricsHook-debug.apk`。
2. 打开 **LSPosed 管理器** -> 启用 **Spotify Lyrics Hook** -> 勾选作用域 **Spotify (`com.spotify.music`)**。
3. 打开本应用确认顶部显示「LSPosed 模块已激活」，按需调整歌词源与双语开关。
4. 强行停止并重新打开 Spotify 播放歌曲查看歌词；如有异常可在 LSPosed 日志筛选 `[SpotifyLyricsHook]`。
仅在此版本测试
https://drive.google.com/drive/folders/1JjtyyeCmGPorzeAWpOj7R5SdWogcM2dH