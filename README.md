<div align="center">

# 🎵 Spotify Lyrics Hook

**免修补直连的 Spotify 简体中文歌词补全模块 · 多源并发逐字歌词 · 词幕（Lyricon）状态栏联动**

[![Build & Release](https://github.com/3359691325/SpotifyLyricsHook/actions/workflows/build.yml/badge.svg)](https://github.com/3359691325/SpotifyLyricsHook/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/3359691325/SpotifyLyricsHook?color=1ED760&label=Release)](https://github.com/3359691325/SpotifyLyricsHook/releases)
![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-118A3B?logo=android&logoColor=white)
![LSPosed](https://img.shields.io/badge/LSPosed-API%2093%2B-3F51B5)
![Jetpack Compose](https://img.shields.io/badge/UI-Material%203%20Compose-4285F4?logo=jetpackcompose&logoColor=white)

LSPosed Hook 模块 + Jetpack Compose 配置端二合一应用，无需反编译或重打包 Spotify 客户端，即可补全**简体中文、双语翻译、粤语粤拼与日韩罗马音**歌词，并原生同步至**词幕（Lyricon）**状态栏。

</div>

---

## ✨ 核心特性

### 🚀 多源并发竞速引擎
| 歌词源 | 核心能力 | 特色支持 |
| :--- | :--- | :--- |
| **QQ 音乐** | QRC 逐字 + 翻译 + 粤拼/罗马音 | 多路线搜索容灾（zzc 签名 / Client / Desktop / Web）与自动路线记忆 |
| **网易云音乐** | YRC 逐字 + `tlyric` 翻译 + `romalrc` 音译 | 华语 / 日韩曲库全面，支持逐字与罗马音轨道 |
| **酷狗音乐** | KRC 逐字 + `type=0` 音译 + `type=1` 翻译 | 丰富的粤语粤拼 / 音译词库，内置 KRC 解密 |
| **LRCLIB** | 开源同步 / 纯文本歌词 | 欧美与冷门外文曲目自动兜底 |

- **优先级感知并发竞速**：所有启用歌词源并行发起请求，最高优先级源命中零等待立即返回；低优先级源抢先命中时仅等待极短宽限窗口（450ms），兼顾命中速度与用户排序偏好。
- **本地 LRU 磁盘缓存 + Gzip 压缩**：自动缓存近期曲目歌词（最多 80 首），重播或冷启动重启 Spotify 实现毫秒级直出；配置更改自动失效。
- **智能候选过滤与歌名降噪**：自动剥离 Spotify 常见后缀（如 `- 2011 Remastered`、`(feat. ...)`、`[Official Audio]`），过滤伴奏 / 翻唱 / DJ / Live 干扰项。

### 🀄 简体中文补全、粤语双行与罗马音
- **全局繁转简输出**：默认开启，同时转换歌词正文、译文与逐字音节（Android 10+ 优先调用系统 ICU，低版本自动使用内置映射兜底）。
- **四档副行内容策略**：
  - **智能双行（推荐）**：有中文翻译优先显示翻译；粤语歌或无翻译曲目自动回退显示**粤拼 / 罗马音**；
  - **仅中文翻译**：仅展示中文翻译副行；
  - **粤拼 · 罗马音**：专注展示粤语拼音与日韩罗马音，适合跟唱；
  - **三行全显**：同时展示原文 + 粤拼/罗马音 + 中文翻译。
- **四档上下排版**：支持 **原+副**、**副+原**、**仅中文**、**仅原文**，首页内置仿 Spotify 沉浸效果预览盒（支持切换粤语 / 日语示例实时查看）。

### 🃏 底部歌词卡片稳定显示 & 404 无词补全
- **强制解锁无词曲目**：通过 DexKit 动态定位并 Hook `has_lyrics` 判断与 `ContextTrack.metadata()`，让无官方歌词的曲目也能展开歌词页并通过 `onErrorResumeNext` 补全 Protobuf 响应。
- **底部 Scroll 卡片四层兜底注入**：支持可变列表、`ArrayList`、`mutableCopyWithCapacity` 以及 **Protobuf Wire-Format 字节级重建 + 不等长 TrackID 递归重写**，配合磁盘模板缓存与提前预取，显著提升底部卡片出现率与加载速度。
- **无损保留原生专辑配色**：提取并复用 Spotify 原响应 `Colors` 字段，避免歌词页背景发黑。

### 📱 词幕（Lyricon）状态栏原生联动
- 通过官方 Lyricon Provider SDK 直接从 Spotify 进程推送实时 `PlaybackState`、逐字音节（`LyricWord`）、译文（`translation`）与粤拼/罗马音（`roma`）。
- 支持独立设置**词幕额外偏移**（默认提前 `0.30s` 补偿状态栏动画与跨进程延迟），实时拖动立即生效。

### 🎨 全新 Material 3 配置端
- **概览**：一键启动 Spotify、模块状态与主开关 Hero 控制卡、当前播放迷你卡、2×2 Bento 快捷开关、实时双语/粤拼效果预览。
- **实况**：实时追踪当前播放曲目、一键复制歌词与着色诊断日志、全宽底部抽屉式**手动搜词绑定**、折叠式**单曲时间偏移微调**，以及**已存绑定曲目库**统一管理。
- **引擎**：平台品牌色拖动排序、五档胶囊时间轴校准、结构化**连通性测试**（支持直接输入歌名、Spotify 分享链接或 Track ID）、深浅主题切换与自定义远程 Host。

---

## 🧩 工作原理

```mermaid
flowchart LR
    SP["Spotify 主进程"] --> MS["MediaSession & ContextTrack（捕获曲目/进度 · 解锁 has_lyrics）"]
    SP --> RF["DexKit 动态定位 Retrofit（color-lyrics/v2 & NPV Scroll）"]
    MS --> CACHE["手动绑定库 / 内存 & 磁盘 LRU 缓存"]
    RF --> CACHE
    CACHE -- "未命中" --> RACE["优先级感知并发竞速引擎（QQ / 网易云 / 酷狗 / LRCLIB）"]
    RACE --> PROC["繁转简 + 双语/粤拼/罗马音排版 + 时间偏移"]
    CACHE -- "命中" --> PROC
    PROC --> PROTO["Protobuf 重建 ColorLyrics（原专辑配色 + 404 补全）"]
    PROC --> LYRICON["词幕 Lyricon Provider（逐字 + translation + roma）"]
    RF --> CARD["Scroll 歌词卡片模板注入（四层兜底 + Wire-Format 重建）"]
```

---

## 📦 安装与使用步骤

1. **下载安装 APK**
   - 前往 [Releases](https://github.com/3359691325/SpotifyLyricsHook/releases) 或 [GitHub Actions 产物](https://github.com/3359691325/SpotifyLyricsHook/actions) 下载最新版 `SpotifyLyricsHook-v*-release.apk` 并安装。
2. **在 LSPosed 中启用模块**
   - 打开 **LSPosed 管理器** → **模块** → 启用 **Spotify Lyrics Hook** → 仅勾选作用域 **Spotify (`com.spotify.music`)**。
3. **检查模块状态与偏好配置**
   - 打开本应用，确认「概览」顶部显示 **「歌词补全运行中」**；
   - 按需在「概览」调整繁转简、词幕联动与双语/粤拼策略，在「引擎」拖动调整歌词源优先级或使用「连通性测试」验证网络连通性。
4. **重启 Spotify 开始使用**
   - 强行停止并重新打开 Spotify 播放任意歌曲即可生效；
   - 如需使用状态栏歌词，请确保已安装并启用 **词幕（Lyricon）** 模块且勾选系统界面作用域。

> [!NOTE]
> **已验证兼容的 Spotify 版本**
> 目前主要基于以下归档版本完成实测与验证：
> [Google Drive 测试版 Spotify_9.2.10Play版本 归档目录](https://drive.google.com/drive/folders/1JjtyyeCmGPorzeAWpOj7R5SdWogcM2dH)

---

## ❓ 常见问题排查

<details>
<summary><b>1. 首次安装后，无官方歌词的歌曲没有出现底部歌词卡片？</b></summary>

底部歌词卡片注入依赖从 Spotify 响应中提取并缓存一次官方卡片 Protobuf 模板（存盘后冷启动永久有效）。请先播放**任意一首 Spotify 自带官方歌词的热门歌曲**（触发一次模板缓存），之后切换到无官方歌词的歌曲即可稳定注入底部歌词卡片。
</details>

<details>
<summary><b>2. 某首歌歌词匹配错了，或者节奏略微偏快/偏慢怎么办？</b></summary>

- 打开本应用进入 **「实况」** 页：
  - 点击 **「搜词绑定」**，可在全平台重新检索、先预览歌词再一键永久绑定该歌曲；
  - 点击 **「单曲偏移」** 展开时间轴微调面板，拖动或点按 `±0.1s / ±0.5s` 即可单独校准这首歌并实时刷新词幕；
  - 所有绑定与单曲偏移均可在 **「实况 → 绑定库」** 中随时查看或删除。
</details>

<details>
<summary><b>3. 粤语歌或日韩歌想看粤拼 / 罗马音，怎么设置？</b></summary>

在 **「概览 → 双语与粤拼 / 罗马音」** 中：
- 默认 **「智能」** 模式会自动为有翻译的歌曲展示简体中文翻译，为无翻译的粤语歌自动展示粤拼；
- 若希望所有带音译轨道的粤语/日韩歌曲都优先显示粤拼或罗马音，可切换为 **「粤拼·罗马音」** 或 **「音译+翻译」**；
- 酷狗音乐（KRC）与 QQ 音乐（QRC）的粤拼/罗马音覆盖率最高，建议在「引擎」中将它们排在前两位。
</details>

<details>
<summary><b>4. 如何导出日志反馈问题？</b></summary>

- 可直接在应用内 **「实况 → 日志」** 页面点击右上角复制按钮导出完整摘要与匹配链路；
- 或在 LSPosed 日志中筛选关键词 `[SpotifyLyricsHook]`。
</details>

---

## 🛠️ 本地编译与测试

需要 JDK 17+、Android SDK（API 35）与 Gradle 8.9：

```bash
# 运行全部离线单元测试（覆盖并发竞速、粤拼/罗马音解析、繁转简、词幕桥接、Protobuf 卡片注入）
gradle :app:testDebugUnitTest --no-daemon

# 构建 Debug 与 Release APK
gradle :app:assembleDebug :app:assembleRelease --no-daemon
```

---

## ⚠️ 免责声明

本项目仅供学习与个人研究 Android Hook、Protobuf 协议解析及 Jetpack Compose 开发使用，不提供任何音频下载或会员破解功能，所有歌词数据均实时来自第三方公开接口。请支持正版音乐服务。
