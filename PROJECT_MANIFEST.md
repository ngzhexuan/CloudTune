# 云韵音乐（CloudTune / MusicHub）项目档案

> 本文档为 CloudTune（MusicHub）的完整架构索引与功能清单，涵盖 PC 端（Windows 单文件 EXE / FastAPI + PWA）与安卓原生端（Jetpack Media3 APK，支持手机、11~13 寸平板大屏及 Android Auto 车机）。

---

## 1. 项目概览与锁定约束

| 配置项 | 当前锁定值 | 说明 |
| :--- | :--- | :--- |
| 应用桌面名称（`app_name` / `android:label`） | **云韵音乐** | 锁死于 `android/res/values/strings.xml` 与 `app/config.py`，严禁改动 |
| 安卓包名（`applicationId` / `namespace`） | `com.cloudtune.musichub` | 锁死于 `android/build.gradle`，严禁改动 |
| 安卓签名密钥库 | `android/cloudtune_release.jks` | alias `cloudtune`，启用 v1 + v2 签名，严禁替换 |
| 当前版本 | 安卓 `versionCode 28` (`2.0.0-p2.8`) / PC 桌面端 `2.0.0-p3.3` | 安卓端含 OAuth 回调修复、列表去卡片化、全局 BottomSheet、放大黑胶质感、平板/车机/真随机；PC 端融合 Apple Music 流体沉浸感与 Spotify 极简三栏骨架，内置三套界面风格预设（流体极简 / 暗黑效率 / 发烧专业）、5 套主题色 + 封面取色 + 自定义背景图、同戳华语/双语歌词合并高亮与 Google Drive 云盘互通 |
| 目标 SDK / 编译 SDK | `minSdk 26` / `targetSdk 34` / `compileSdk 34` | Java 11，Gradle 8.7 + AGP 8.5.2 |
| 安卓项目目录结构 | **扁平根目录** (`MusicHub/android/`) | `build.gradle`、`AndroidManifest.xml`、`local.properties`、`build_apk.py`、`cloudtune_release.jks` 均位于 `android/` 根目录 |
| PC 端服务端口 | HTTP `8765` / UDP 局域网发现 `18765` | 环境变量 `MUSICHUB_PORT` 可覆盖 HTTP 端口 |
| 发布输出目录 | `release_out/` | 汇总输出最新签名 APK 与干净的 PC 单文件 EXE |

---

## 2. 完整功能清单

### 2.1 安卓原生端（Jetpack Media3）
- **发烧级播放与音频管线 (`MusicService`, `AudiophileDspProcessor`, `AudioOutputController`)**
  - Media3 ExoPlayer 原生解码 FLAC / WAV / ALAC / APE / OGG / Opus / MP3 / M4A / AAC，支持无缝播放（Gapless）与可调淡入淡出（Crossfade 0~5s）。
  - 自研 10 段 64-bit 浮点 Biquad DSP 均衡器（31Hz~16kHz、±12dB、前置增益、左右声道平衡、防破音软限幅器 + 车载低音/人声/柔和/自定义预设）。
  - 自动读取 ReplayGain（曲目/专辑增益 + 峰值保护）。
  - 三档音频输出策略：标准兼容 / AAudio 高精度通路 / Android 14+ USB Bit-Perfect 源码直通（启用直通时硬旁路全部软件 DSP、淡入淡出与回放增益）。
  - 实时音频链路侦测（`AudioChainSnapshot`）与 4 段链路详情弹窗。
- **真随机洗牌与状态持久化 (`MusicService`)**
  - 独立原始队列（`originalQueue`）与洗牌播放队列（`queue`），基于 Fisher-Yates 算法洗牌，当前曲目置顶不中断播放；播完一整轮绝不重复后再自动重洗且避免跨轮首尾连播。
  - 通过 `SharedPreferences` 永久保存播放模式（顺序循环 / 真随机播放 / 单曲循环），重启 App 或进出驾驶模式不重置。
- **平板大屏全面适配（11~13 寸横竖屏 + 分屏/小窗）**
  - `sw600dp` 或横屏状态自动将底部 4-Tab 导航栏切换为**左侧竖向侧边栏（Navigation Rail）**，手机竖屏维持原有底栏。
  - 宽屏分类页（专辑、歌手、专辑歌手、文件夹、分层文件夹、年份、流派）自动适配 3~5 列多列网格卡片；在平板大屏（`>= 760dp`）点击分类或进入歌单时自动切换为**「左分类 + 右歌曲列表」双栏分屏（Master-Detail）**，切换分类即时联动右侧歌单不跳页。
  - 平板横屏打开沉浸播放页自动采用**左半屏黑胶唱片 + 音质徽标 + 快捷操作 + 进度与播控，右半屏独立大字高亮滚动歌词**双栏布局；手机竖屏保持原有 5 段纵向布局。
  - `AndroidManifest.xml` 对 `MainActivity`、`CarModeActivity`、`EqualizerActivity`、`AudioOutputActivity` 配置完整 `configChanges` 与 `resizeableActivity="true"`，结合 `onConfigurationChanged` 与 `onSaveInstanceState`，旋转屏幕或分屏缩放时音乐不中断、播放队列与进度不重置。
- **Poweramp 级本地曲库引擎 (`LibraryEngine`, `LocalImporter`, `EmbeddedTagReader`, `CoverCacheManager`)**
  - 零拷贝本地文件夹导入（SAF 持久 URI 授权直连原文件）、单文件导入、Wi-Fi 局域网增量同步与母带原文件直传。
  - 智能缺失标签回退推断、多版本专辑区分、多碟片（Disc 1 / Disc 2）自动分组、专辑歌手聚合、A-Z 拼音首字母侧栏快查、长按多选批量操作。
  - 智能歌单（我喜欢 / 最近添加 / 最近播放）+ 用户歌单排序/去重 + `.m3u / .m3u8` 导入导出。
  - 双语同步 LRC 歌词解析、手动时间偏移微调、在线搜词/编辑/导入本地 `.lrc`、相册自定义单曲/整张专辑封面。
- **跨设备传输与云备份 (`SyncManager`, `GoogleDriveClient`, `OAuthCallbackActivity`)**
  - 局域网 UDP 自动发现电脑、后台 Wi-Fi 增量同步、手机无损音乐回传电脑（含高音质替换策略）。
  - Google Drive OAuth 2.0 独立 PKCE 授权与断点续传分块直传：`build.gradle` 读取 `local.properties` 中的 `CLOUDTUNE_GDRIVE_ANDROID_CLIENT_ID` 动态生成单斜杠回调 `com.googleusercontent.apps.<前缀>:/oauth2redirect` 并注入 `BuildConfig` 与 `manifestPlaceholders`，`AndroidManifest.xml` 仅匹配 `android:scheme="${gdriveRedirectScheme}"`，`OAuthCallbackActivity` 在 `onCreate`/`onNewIntent` 完成 PKCE 换取 Token 后通过 `FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP` 自动关闭 Chrome Custom Tabs 并切回主界面即时刷新登录态。
- **高质感极简列表、全局 BottomSheet 与精修播放/驾驶体验 (`MainActivity`, `HomeSheets`, `VinylView`, `CarModeActivity`)**
  - 主界面「全部歌曲」采用通透无边框列表 + 极细暗分割线（当前播放曲仅用柔和半透明暗红底 + 律动条标识）；`FLAC` 与 `词` 降噪收敛至副标题行歌手左侧（`9sp` 低饱和微透明小字），行尾仅保留单颗 `⋮` 按钮，彻底解放歌名宽度。
  - 全 App 淘汰原生 `AlertDialog`，所有歌曲 `⋮`、播放页「更多」、排序、加入歌单、歌单管理、专辑操作、队列、同步与上传弹窗全部统一为深色圆角底部滑出 BottomSheet（顶抓手条 + 迷你封面/歌名/音质信息头 + 统一线性矢量图标单行选项 + 下拉/点空白关闭，移除多余“取消”文字）。
  - 沉浸播放页黑胶光碟放大至手机屏宽 `72%~76%`（中心封面按比例放大至 `67.5%` 半径），采用暗银/深灰金属质感唱针、精细微纹光泽与极暗封面模糊氛围光，与下方双语高亮歌词严格分区不重叠。
  - 驾驶模式采用当前封面极暗高斯模糊 + 深黑渐变背景、极简顶栏（严格居中「本次驾驶 00:00:00」计时胶囊 + 右上角「退出」）、无白边放大圆角封面与标题、无边框高亮大字同步歌词（当前句更粗放大 + 主题高亮色，下一句弱化半透明灰字）、无硬边框大圆角半透明毛玻璃触控块及纯矢量图标大字选歌弹窗（防折行精简副标题）。
- **Android Auto 车机基础接入 (`MusicService`, `AutoLibraryTree`, `res/xml/automotive_app_desc.xml`)**
  - 基于 Media3 `MediaLibraryService` 实现标准车机媒体浏览服务，提供「全部歌曲 / 歌单 / 文件夹 / 最近播放」四栏浏览树、车机语音搜索、封面内嵌下发与断线恢复播放。

### 2.2 PC 端（Windows 单文件 EXE / FastAPI + 手机端全面对齐桌面无损播放器）
- **Google Drive 桌面端一键登录与 `CloudTune_Music` 双向互通 (`app/gdrive_auth.py`)**
  - 读取根目录 `desktop_oauth.local.json`（已加入 `.gitignore` 防开源泄露，并在 `build_exe.py` 作为内置资源安全打入单文件 EXE，朋友拿到 `.exe` 同样零配置一键登录）。
  - 标准 Desktop OAuth 2.0（PKCE S256 + 本地临时 `http://127.0.0.1` 回环端口监听 + 拉起系统默认浏览器授权），权限范围严格锁死为 `https://www.googleapis.com/auth/drive.file`。
  - 支持 Refresh Token 本地安全保存与静默续期；支持本地歌曲/多选曲目/文件夹/歌单排队 Resumable 分块上传至 `CloudTune_Music`（附带 `.lrc` 歌词），以及云盘浏览、带 `Range` 拖动进度的云端流式试听、一键下载回本地曲库并自动入库。
- **六大核心导航 & 手机端全分类体系对齐 (`app/static/js/library.js`, `app.js`, `views_extra.js`)**
  - `全部歌曲`：默认首页，深邃暗黑去框风格 + 低饱和 `FLAC` / `词` 徽标 + 主题红高亮；支持 A-Z 中文拼音/字母快查侧栏、顶部 `Ctrl+F` 实时检索、表头排序与多选批量操作工具栏。
  - `分类`：完整保留手机端全部维度——`文件夹`、`分层文件夹`（多级目录树与面包屑）、`专辑`（多版本区分 + `Disc 1 / Disc 2` 多碟自动分段）、`歌手`、`专辑歌手`、`歌单`（我喜欢 / 最近添加 / 最近播放 / 用户歌单 / `.m3u8` 导入导出）、`年份`、`流派`、以及`自定义分类`（可自定义显隐内置项并创建筛选规则）。
  - `云盘`：Google Drive 账号状态、一键登录/退出、`CloudTune_Music` 目录浏览、试听/下载与后台传输任务队列实时进度。
  - `均衡器`：Web Audio 32-bit 浮点 10 段实时 EQ（31Hz~16kHz、±12dB）、HiDPI 贝塞尔频率响应曲线、多套预设 + 自定义、前置增益 Preamp、左右声道平衡与防破音软限幅器。
  - `手机互传`：局域网双向传歌、本机优选/全部 IP 一键复制、UDP 18765 自动发现状态、在线手机设备、待发送到手机清单、实时传输进度与扫码装 APK/配对。
  - `设置`：音频输出设备热切换（`setSinkId`）、4 段实时音频信号链路详情、本地/Google Drive 扫描目录管理、Google 账号状态、系统托盘行为与快捷键一览。
- **歌曲完整右键 / `⋮` 上下文菜单**
  - 支持下一首插队播放、加入/取消我喜欢、加入歌单、批量加入歌单/多选、歌词管理（在线搜词 / 编辑 / 导入本地 `.lrc`）、更换单曲封面、更换整张专辑封面、上传至 Google Drive、发送到手机、打开文件所在位置（Explorer 选中原文件）、编辑全量标签与删除。
- **高 DPI 锐利显示、沉浸歌词大窗、真随机与系统托盘**
  - 启动入口启用 Windows `Per-Monitor V2` 高 DPI 感知（`SetProcessDpiAwarenessContext(-4)`），专属 `Data/desktop_profile` 独立窗口；支持最小化自动隐藏至系统托盘后台播歌、右键托盘实时控播切歌与单实例秒唤醒。
  - 底部通栏播放条 + 点击封面或按 `L` 展开沉浸播放大窗（左侧高清大封面 / 经典黑胶转盘 + 封面极暗模糊背景 + HiDPI 频谱，右侧居中大字滚动高亮歌词支持点击跳进度）。
  - Fisher-Yates 真随机洗牌队列 + 双重持久化（`localStorage` + SQLite `/api/desktop/state`）保存播放模式、音量、队列、进度、10 段 EQ 与输出设备；支持全套快捷键与 Windows SMTC 系统媒体键；`os.scandir` 零 I/O 增量扫描 + Google Drive 断盘防误删保护。

---

## 3. 页面结构与导航路由（安卓端）

```text
MainActivity（响应式主壳：手机竖屏=底部 4-Tab 栏 / 平板或横屏=左侧 Navigation Rail）
├── Tab 0: 歌曲（all_songs）— 全部歌曲列表 + A-Z 拼音快查 + 长按多选 + 播放全部/真随机
├── Tab 1: 分类（home）— Poweramp 极简媒体库首页（支持自定义显示分类，宽屏双列卡片）
│   ├── 文件夹（flat_folders） / 分层文件夹（folder_tree）
│   ├── 专辑（albums，多版本 + 多碟分段）
│   ├── 歌手（artists） / 专辑歌手（album_artists）
│   ├── 歌单（playlists：我喜欢 / 最近添加 / 最近播放 / 用户歌单 / M3U 导入导出）
│   └── 年份（years） / 流派（genres）
│   * 宽屏（600dp+）：3~5 列网格卡片；平板大屏（760dp+）：左分类 + 右歌曲列表双栏分屏
├── Tab 2: 均衡器 → EqualizerActivity（10 段贝塞尔曲线 + 垂直推子 + 预放/平衡 + 预设）
├── Tab 3: 设置 → HomeSheets.showSettingsAndLibrarySheet（曲库统计 / 动态氛围 / 缓存 / 音频输出入口）
├── 顶部快捷入口：搜索框 | 导入与传输 BottomSheet (+) | 驾驶模式 → CarModeActivity
├── 底部悬浮毛玻璃迷你播放条 → 展开 Full-Screen Immersive Overlay
│   ├── 手机竖屏：5 段纵向分区（顶栏 / 音质胶囊 / 黑胶转盘 / 同步歌词 / 播控与工具条）
│   ├── 平板横屏：左右双栏（左=黑胶封面+音质徽标+工具+进度+播控，右=全高大字高亮歌词）
│   ├── 「更多」BottomSheet（歌词管理 / 加入歌单 / 更换封面 / 音频链路 / 均衡器 / 输出设置）
│   └── 音质胶囊 → AudioConsoleDialogs.showAudioChainSheet（4 段真实信号链路）
├── AudioOutputActivity（输出模式切换 / 限幅器 / 淡入淡出 / 回放增益）
└── CarModeActivity（极暗封面模糊背景 + 本次驾驶计时胶囊 + 大封面/无边框高亮歌词 + 盲操大按钮 + 选歌弹窗）
```

---

## 4. 核心代码文件索引

### 4.1 安卓原生端 (`MusicHub/android/`)
| 文件路径 | 职责说明 |
| :--- | :--- |
| `android/build.gradle` | Gradle 8.7 + AGP 8.5.2 构建脚本、签名配置、Media3 1.4.1 依赖、OAuth 占位符 |
| `android/AndroidManifest.xml` | 权限、Activity（含旋转/分屏保活 `configChanges`）、`MusicService` (`MediaLibraryService`) 与 Android Auto 声明 |
| `android/build_apk.py` | 一键离线编译 `assembleRelease`、验证 `apksigner` 证书并输出至 `dist/云韵音乐.apk` |
| `android/res/values/strings.xml` | 锁定 `app_name` = `云韵音乐` |
| `android/res/xml/automotive_app_desc.xml` | Android Auto 车机媒体应用声明 (`<uses name="media" />`) |
| `android/src/.../MainActivity.java` | 主界面、响应式 Navigation Rail / 底栏、多列网格与主从双栏分屏、沉浸黑胶播放页（单/双栏）、迷你播放条 |
| `android/src/.../MusicService.java` | 核心播放服务（继承 Media3 `MediaLibraryService`）、ExoPlayer、DSP 管线、Fisher-Yates 真随机队列与模式持久化、后台同步/上传 |
| `android/src/.../AutoLibraryTree.java` | Android Auto 车机媒体浏览树（全部歌曲 / 歌单 / 文件夹 / 最近播放）与搜索/播放解析引擎 |
| `android/src/.../CarModeActivity.java` | 驾驶模式独立页面：封面极暗模糊背景、顶部驾驶计时胶囊、大封面无边框高亮歌词、矢量图标大字选歌弹窗 |
| `android/src/.../HomeSheets.java` | 底部深色圆角 BottomSheet 集合：导入与传输、双 Tab 上传与 Google Drive 备份、设置与曲库管理、播放页「更多」菜单 |
| `android/src/.../AudioConsoleDialogs.java` | 均衡器/输出设置页面路由入口与 4 段实时音频链路 BottomSheet |
| `android/src/.../EqualizerActivity.java` | 全屏 10 段浮点均衡器界面 |
| `android/src/.../AudioOutputActivity.java` | 全屏音频输出策略（Standard / AAudio / USB Bit-Perfect）、Crossfade、ReplayGain 设置页 |
| `android/src/.../AudiophileDspProcessor.java` | Media3 `AudioProcessor`：64-bit 浮点 10 段 Biquad 滤波、Preamp、Balance、ReplayGain、软限幅器、硬旁路 |
| `android/src/.../AudioOutputController.java` | 音频路由与 Android 14+ USB DAC Bit-Perfect 协商与设备热插拔监听 |
| `android/src/.../AudioConfigStore.java` | DSP、输出模式、Crossfade、ReplayGain 配置持久化（`cloudtune_audio_v2`） |
| `android/src/.../LocalStore.java` | 本地 `library.json` 读写、偏好设置持久化（`cloudtune_prefs`，含播放模式 `play_mode`）、封面/歌词缓存路径管理 |
| `android/src/.../LibraryEngine.java` | 曲库分组与智能引擎：缺失标签推断、多版本专辑、多碟分段、平铺文件夹、智能歌单、排序、拼音索引、M3U8 |
| `android/src/.../LocalImporter.java` | 手机本地文件夹/单文件零拷贝导入与封面/歌词懒提取 |
| `android/src/.../EmbeddedTagReader.java` | FLAC / MP3 / M4A / OGG / WAV 音频容器头、采样率、位深、码率、内嵌封面与 ReplayGain 标签读取 |
| `android/src/.../CoverCacheManager.java` | 封面内存 LRU + 磁盘缩略图缓存与按专辑/目录共享缓存 |
| `android/src/.../LyricsManagerDialogs.java` | 在线搜词、时间轴编辑、手动粘贴与本地 `.lrc` 导入弹窗 |
| `android/src/.../SyncManager.java` | 局域网 UDP 自动发现电脑、Wi-Fi 增量同步下载与无损文件上传电脑 |
| `android/src/.../GoogleDriveClient.java` | Google Drive OAuth 2.0 客户端与 Resumable Upload 分块直传 |
| `android/src/.../OAuthCallbackActivity.java` | Google Drive OAuth 回调接收 Activity |
| `android/src/.../TreeScanner.java` | SAF `DocumentTree` 递归扫描工具 |
| `android/src/.../Models.java` | `Track`、`Playlist`、`LyricLine` 数据模型与双语 LRC 解析器 |
| `android/src/.../UiKit.java` | 统一样式工具、高斯氛围模糊引擎、自定义矢量 `IconView`、均衡器跳动条 |
| `android/src/.../VinylView.java` | 黑胶唱片旋转与唱臂自定义 View |
| `android/src/.../SyncedLyricView.java` | 平滑阻尼滚动高亮双语歌词 View（支持平板横屏大字号模式） |
| `android/src/.../AlphabetIndexBar.java` | 右侧 A-Z 字母快查条 |
| `android/src/.../EqCurveView.java` / `VerticalEqFaderView.java` / `SlimCenterSliderView.java` | 均衡器贝塞尔曲线、垂直推子与中心滑块自定义控件 |

### 4.2 PC 端与打包工具 (`MusicHub/` & `MusicHub/app/`)
| 文件路径 | 职责说明 |
| :--- | :--- |
| `cloudtune_entry.py` | PC 单文件 EXE 启动入口（开启 Windows Per-Monitor V2 高 DPI 感知） |
| `build_exe.py` | PyInstaller 单文件 Windows EXE 打包脚本（内置 `dist/云韵音乐.apk`，默认输出干净公开版至 `release_out/`） |
| `app/config.py` | 路径规划（源码模式 / PyInstaller 冻结模式，含内置 OAuth 资源路径）、音频扩展名、端口配置 |
| `app/server.py` | FastAPI 后端服务、UDP 发现广播、桌面 SSE 遥控与状态持久化、Google Drive 双向 API 与流式代理、局域网实时传输监控、M3U8 导入导出与全量曲库操作 API |
| `app/db.py` | SQLite 曲库与歌单持久化（含音质规格 `sample_rate/bits_per_sample/bitrate_kbps`、全分类标签 `album_artist/year/genre/disc_number/track_number/album_version` 与 `settings` 状态存储） |
| `app/media.py` | `os.scandir` 零 I/O 增量扫描、Google Drive 断盘保护、音频规格与分类标签读取/回填、M3U8 导入导出、Mutagen 标签与封面读写 |
| `app/lyrics.py` | 在线歌词（LRCLIB）与高清封面（iTunes）联网补全与清洗 |
| `app/gdrive_auth.py` | Google Drive Desktop OAuth 2.0（PKCE + 本地临时 127.0.0.1 回环端口 + `drive.file` 权限）、Refresh Token 续期、`CloudTune_Music` 分块上传/下载队列与流式播放客户端 |
| `app/tray.py` | Windows 高 DPI 感知、系统托盘实时播控菜单（播放/暂停/切歌/显隐）、独立桌面窗口管理与最小化隐藏后台播歌 |
| `app/static/` | 现代三栏去框桌面前端（`index.html`, `css/style.css`, `js/app.js`, `js/player.js`, `js/library.js`, `js/ui_helpers.js`, `js/views_extra.js`, `js/api.js`） |

---

## 5. 关键持久化配置键

- **`SharedPreferences("cloudtune_prefs")`** (`LocalStore.java` / `MusicService.java`)
  - `play_mode`: 播放模式持久化（`0` = 顺序循环，`1` = 真随机播放，`2` = 单曲循环）
  - `server_url` / `last_sync`: 电脑端同步地址与上次同步时间
  - `online_enrich` / `audiophile_passthrough` / `dynamic_ambient_bg`: 在线补全、母带直传、动态模糊背景开关
  - `hidden_categories` / `sort_<scope>`: 媒体库隐藏分类与各视图排序记忆
- **`SharedPreferences("cloudtune_audio_v2")`** (`AudioConfigStore.java`)
  - `output_mode`, `dsp_enabled`, `preset_id`, `band_gains`, `custom_band_gains`, `preamp_db`, `balance`, `limiter_enabled`, `crossfade_sec`, `replay_gain_enabled`, `replay_gain_mode`
- **PC 端 SQLite `settings` 表** (`Data/musichub.db`)
  - `desktop_player_state`: 桌面播放器状态持久化（`play_mode`、`volume`、`muted`、`current_track_id`、`current_time`、`queue_ids`、`active_view`、`cover_style`、`lyric_font`、`show_bilingual`、`eq_enabled`、`eq_preset`、`eq_bands`、`eq_preamp`、`eq_balance`、`eq_limiter`、`audio_sink_id`）
  - `custom_categories_v1`: 自定义分类显隐与自定义规则配置
  - `sync_pushed_track_ids`: 「发送到手机」待传歌曲清单
  - `minimize_to_tray`: 最小化窗口自动隐藏至系统托盘后台播歌开关（默认 `true`）
  - `auto_scan_on_start`: 启动时后台极速增量扫描开关（默认 `true`）
  - `audiophile_passthrough`: 发烧直通原文件传输开关
  - `extra_music_dirs`: 关联本地扫描文件夹列表
- **本地敏感凭据（已纳入 `.gitignore`）**
  - `desktop_oauth.local.json`: Google Drive 桌面端 OAuth 客户端配置（PyInstaller 打包时自动内置）
  - `Data/gdrive_oauth.json`: 用户授权后的 Refresh Token / Access Token 本地持久化存储
- **`android/local.properties`**
  - `sdk.dir`: 本地 Android SDK 路径（参见 `android/local.properties.example`）
  - `CLOUDTUNE_GDRIVE_ANDROID_CLIENT_ID`: Google Drive Android OAuth Client ID
