/**
 * Lightweight Chinese / English UI i18n helper for CloudTune Desktop.
 * Default language is "zh" (zero overhead, exact original text).
 * Only translates visible UI labels; never modifies song/artist/album/lyric content.
 */

const STORAGE_KEY = "ct_lang";

const EXACT_MAP = {
  // Brand & Sidebar
  "云韵音乐": "CloudTune",
  "无损桌面播放器": "Lossless Desktop Player",
  "返回全部歌曲": "Back to All Songs",
  "音乐库": "Library",
  "全部歌曲": "All Songs",
  "分类": "Browse",
  "云盘": "Cloud",
  "Google 云盘状态": "Google Drive Status",
  "均衡器": "Equalizer",
  "开": "ON",
  "手机互传": "Phone Sync",
  "局域网连接就绪": "LAN Ready",
  "外观与个性化": "Appearance",
  "设置": "Settings",
  "我的歌单": "Playlists",
  "新建歌单": "New Playlist",
  "我喜欢": "Favorites",
  "我喜欢的音乐": "Favorite Songs",
  "最近添加": "Recently Added",
  "最近播放": "Recently Played",

  // Topbar & Search
  "菜单": "Menu",
  "搜索歌名、歌手或专辑...": "Search songs, artists or albums...",
  "清除": "Clear",
  "刷新曲库": "Rescan",
  "刷新曲库（查找新增歌曲）": "Rescan Library",

  // Right Dock & Queue Drawer
  "播放队列与歌词侧栏": "Queue & Lyrics Panel",
  "播放队列": "Queue",
  "歌词": "Lyrics",
  "收起侧栏": "Close Panel",
  "顺序播放": "Loop All",
  "顺序循环": "Loop All",
  "随机播放": "Shuffle",
  "单曲循环": "Repeat One",
  "定位当前": "Locate",
  "定位到当前播放歌曲": "Scroll to current track",
  "播放歌曲后在此查看歌词": "Play a track to view lyrics",
  "队列为空，点击任意歌曲开始播放": "Queue is empty. Pick a song to play.",
  "关闭": "Close",

  // Bottom Player Bar & Immersive Player
  "点击展开播放页与歌词 (L)": "Open Now Playing & Lyrics (L)",
  "未在播放": "Not Playing",
  "点击任意歌曲开始聆听": "Click any song to start listening",
  "喜欢": "Favorite",
  "切换播放模式 (S)": "Play Mode (S)",
  "顺序循环 (S)": "Loop All (S)",
  "随机播放 (S)": "Shuffle (S)",
  "单曲循环 (S)": "Repeat One (S)",
  "上一首": "Previous",
  "上一首 (Ctrl+←)": "Previous (Ctrl+←)",
  "播放/暂停": "Play / Pause",
  "播放/暂停 (空格)": "Play / Pause (Space)",
  "下一首": "Next",
  "下一首 (Ctrl+→)": "Next (Ctrl+→)",
  "展开播放页与歌词 (L)": "Now Playing & Lyrics (L)",
  "词": "LRC",
  "点击查看当前音质与播放设备详情": "Audio quality & output details",
  "静音 (M)": "Mute (M)",
  "侧边歌词": "Side Lyrics",
  "收起": "Hide",
  "收起 (Esc / L)": "Hide (Esc / L)",
  "歌曲名称": "Track Title",
  "歌手": "Artist",
  "歌手：未知": "Artist: Unknown",
  "切换播放页风格：方形封面 / 黑胶唱片 / 大字歌词优先": "Player style: Cover / Vinyl / Lyrics",
  "方形封面": "Cover",
  "黑胶唱片": "Vinyl",
  "大字歌词": "Lyrics",
  "切换歌词字体": "Lyric Font",
  "思源宋": "Serif",
  "华文楷": "Script",
  "思源黑": "Sans",
  "双语": "Bilingual",
  "原文": "Original",
  "双语翻译开关": "Toggle Bilingual Lyrics",
  "歌词提前 0.5 秒": "Lyrics -0.5s",
  "歌词延后 0.5 秒": "Lyrics +0.5s",
  "歌词与封面": "Lyrics & Art",
  "全屏": "Fullscreen",
  "全屏切换": "Toggle Fullscreen",
  "编辑信息与歌单": "Edit Info & Playlist",
  "打开均衡器": "Open Equalizer",
  "保存原文件": "Download File",
  "暂无歌词，点击右上角「歌词与封面」匹配": "No lyrics yet. Click \"Lyrics & Art\" to fetch.",

  // Library & Categories
  "播放全部": "Play All",
  "添加音乐": "Add Music",
  "多选歌曲": "Select",
  "退出多选": "Done",
  "导入歌曲": "Import",
  "管理分类": "Customize",
  "新建分类": "New Filter",
  "新建自定义分类": "New Custom Category",
  "文件夹": "Folders",
  "分层文件夹": "Folder Tree",
  "专辑": "Albums",
  "专辑歌手": "Album Artists",
  "歌单": "Playlists",
  "年份": "Years",
  "流派": "Genres",
  "自定义分类": "Custom",
  "按本地与云盘目录平铺": "Flat local & cloud folders",
  "多级目录树层级浏览": "Nested directory browser",
  "多版本区分 · 多碟分段": "Multi-edition & multi-disc",
  "按演唱者聚合全部作品": "Grouped by track artist",
  "按主专辑艺术家规整": "Grouped by album artist",
  "智能歌单 · M3U8 导入导出": "Smart playlists & M3U8",
  "按发行年代回顾音乐": "Browse by release year",
  "按风格流派筛选聆听": "Browse by music genre",
  "红心收藏精选": "Your liked tracks",
  "最新入库曲目": "Newest additions",
  "常听与历史回味": "Recently played tracks",
  "根目录": "Root",
  "全部根目录": "All Roots",
  "单曲 / 未知专辑": "Single / Unknown Album",
  "未知歌手": "Unknown Artist",
  "未知专辑歌手": "Unknown Album Artist",
  "未知年份": "Unknown Year",
  "未分类流派": "Uncategorized",
  "群星": "Various Artists",
  "自定义筛选分类": "Custom Filter",
  "默认排序": "Default",
  "按歌名": "Title",
  "按歌手": "Artist",
  "按音质": "Quality",
  "按时长": "Duration",
  "返回": "Back",
  "返回分类": "Back to Browse",
  "歌名": "Title",
  "时长": "Time",
  "音质": "Quality",
  "操作": "More",
  "全": "All",
  "显示全部": "Show All",
  "A-Z 首字母拼音快查": "A-Z Quick Jump",
  "导入 .m3u8": "Import .m3u8",
  "导出歌单 (.m3u8)": "Export .m3u8",
  "删除歌单": "Delete Playlist",
  "重命名": "Rename",

  // Context Menu & Bulk Bar
  "下一首播放": "Play Next",
  "下一首插队": "Play Next",
  "取消喜欢": "Remove Favorite",
  "加入我喜欢": "Add to Favorites",
  "加入喜欢": "Favorite",
  "加入歌单...": "Add to Playlist...",
  "批量加入歌单": "Add to Playlist",
  "多选批量管理": "Multi-Select",
  "歌词管理（搜词 / 编辑 / 导入）": "Lyrics (Search / Edit / Import)",
  "更换单曲封面": "Change Track Cover",
  "更换整张专辑封面": "Change Album Cover",
  "上传到 Google 云盘": "Upload to Google Drive",
  "上传 Google Drive": "Upload to Drive",
  "发送到手机": "Send to Phone",
  "打开文件所在位置": "Show in Explorer",
  "编辑歌曲信息": "Edit Track Info",
  "删除歌曲": "Delete Track",

  // Settings View
  "语言 / Language": "Language / 语言",
  "切换界面显示语言（中文 / English），切换后立即生效": "Switch UI language (中文 / English) immediately",
  "外观与播放": "Appearance & Playback",
  "外观与界面风格": "Theme & Layout Style",
  "前往自定义": "Customize",
  "播放设备": "Audio Output Device",
  "选择输出声音的耳机、音箱或外接声卡，切换立即生效": "Select headphones, speakers, or external DAC",
  "当前跟随 Windows 系统默认声音设备": "Following Windows default audio output device",
  "关闭或最小化窗口时留在托盘": "Minimize to System Tray",
  "收起到右下角托盘后继续后台播歌，右键托盘图标可随时切歌或退出": "Keep playing in background tray when minimized or closed",
  "在列表显示简洁音质标": "Show Quality Badges in List",
  "开启后在每首歌名旁常驻显示 FLAC / Hi-Res 小标签（发烧专业模式下自动展示完整参数）": "Show FLAC / Hi-Res tags next to track titles",
  "云盘与传歌": "Cloud & Transfer",
  "Google 云盘账号": "Google Drive Account",
  "未登录，登录后可与手机双向同步云端歌曲": "Not signed in. Connect to sync tracks with your phone.",
  "管理": "Manage",
  "连接账号": "Connect",
  "退出": "Sign Out",
  "传歌到手机不压缩原文件": "Lossless Passthrough to Phone",
  "把无损音乐传给手机时保持原始文件，不重新压缩": "Send original lossless files to phone without transcoding",
  "曲库整理": "Library Management",
  "重新检查音乐文件夹，导入新增歌曲并移除已删除的记录": "Scan music folders for new tracks and remove missing ones",
  "自动补全缺失封面与歌词": "Auto-Match Covers & Lyrics",
  "联网为缺少封面或歌词的歌曲自动匹配": "Fetch missing album art and synced lyrics online",
  "开始补全": "Start Match",
  "补全中...": "Matching...",
  "重新整理老歌曲的专辑与音质信息": "Rebuild Track Metadata & Specs",
  "为早期导入的歌曲补齐年份、流派与音质参数": "Backfill year, genre, sample rate and bit depth",
  "立即整理": "Rebuild",
  "整理中...": "Rebuilding...",
  "打开软件时自动刷新曲库": "Auto-Scan on Startup",
  "启动后在后台悄悄检查是否有新放入的歌曲": "Silently scan for newly added tracks on launch",
  "音乐文件夹": "Music Folders",
  "添加文件夹": "Add Folder",
  "打开文件夹": "Open Folder",
  "Google 云盘本地同步目录": "Google Drive Local Sync Folder",
  "自动同步": "Auto Sync",
  "已关联的音乐文件夹": "Linked Music Folder",
  "移除": "Remove",
  "桌面快捷方式": "Desktop Shortcut",
  "在电脑桌面生成一个图标，方便随时双击打开": "Create a CloudTune shortcut icon on Desktop",
  "创建图标": "Create",
  "常用快捷键": "Keyboard Shortcuts",
  "播放 / 暂停": "Play / Pause",
  "上一首 / 下一首": "Prev / Next Track",
  "快退 / 快进 5 秒": "Seek -5s / +5s",
  "调高 / 调低音量": "Volume Up / Down",
  "静音": "Mute",
  "切换播放模式": "Cycle Play Mode",
  "展开 / 收起播放页": "Toggle Now Playing",
  "搜索歌曲": "Search Tracks",
  "键盘 / 耳机媒体键": "Media Keys",
  "直接支持": "Supported",

  // Appearance View
  "三套整体风格与手机端同步，支持自定义主题色、背景图和播放页样式": "Customize UI style, accent color, backdrop and player layout",
  "界面风格预设": "UI Style Presets",
  "流体极简": "Fluid Minimal",
  "Apple Music 风": "Apple Music Style",
  "柔和封面流光、圆润通透层次与大字沉浸歌词": "Soft ambient glow, glass depth & large immersive lyrics",
  "暗黑效率": "Dark Efficiency",
  "Spotify 风": "Spotify Style",
  "纯黑哑光卡片与紧凑列表，专注高效找歌": "Matte black surfaces and compact lists for fast browsing",
  "发烧专业": "Audiophile Pro",
  "完整音质参数": "Full Audio Specs",
  "在列表与播放条直接展示采样率、位深与码率": "Display sample rate, bit depth and bitrate inline",
  "主题强调色": "Accent Color",
  "暗夜红": "Crimson",
  "经典云韵红": "Classic Red",
  "黑金": "Obsidian Gold",
  "温润流金": "Warm Gold",
  "极光蓝": "Aurora Blue",
  "清透科技蓝": "Crisp Blue",
  "森林绿": "Forest Green",
  "静谧松林绿": "Calm Green",
  "极简白": "Pure White",
  "纯粹高对比": "High Contrast",
  "跟随当前封面自动取色": "Adaptive Cover Accent",
  "切换歌曲时，自动提取专辑封面主色调作为界面高亮色": "Automatically adapt accent color from album art",
  "背景氛围": "Background Style",
  "纯粹暗黑": "Pure Dark",
  "沉静极简，最护眼也最省电": "Minimal dark backdrop for low glare",
  "封面微光渐变": "Cover Glow",
  "随正在播放的歌曲透出柔和氛围光": "Subtle ambient tint from the active album cover",
  "自定义本地背景图": "Custom Wallpaper",
  "用自己喜欢的壁纸，可调暗度与模糊度": "Use a local image with adjustable dim & blur",
  "选择本地图片": "Choose Image",
  "清除背景图": "Clear Image",
  "已设置自定义背景图，可随时更换或微调遮罩效果": "Custom wallpaper active. Adjust dim & blur below.",
  "请先选择一张本地图片（支持 JPG / PNG / WebP）": "Pick a local image (JPG / PNG / WebP)",
  "背景暗度": "Dimness",
  "背景模糊度": "Blur",
  "播放页风格": "Now Playing Style",
  "大气方形封面": "Large Cover",
  "左侧高清大图封面，右侧居中滚动歌词": "Large HD album art on the left, synced lyrics on the right",
  "经典黑胶唱片": "Classic Vinyl",
  "旋转黑胶唱片与唱臂动画，仪式感拉满": "Spinning vinyl disc & tonearm animation",
  "大字歌词优先": "Lyrics Focus",
  "隐藏封面，居中大字专注欣赏每一句歌词": "Centered large typography lyrics without cover distraction",

  // Equalizer View
  "选择风格预设或手动拖动滑块调音，修改即时生效并自动记住": "Choose a preset or drag 10-band sliders — changes apply live",
  "已开启": "Enabled",
  "已关闭": "Disabled",
  "恢复默认": "Reset",
  "整体音量补偿": "Preamp Gain",
  "把低音拉得很高时，稍微调低这里可以避免破音": "Lower preamp slightly when boosting bass to prevent clipping",
  "左右声道平衡": "L/R Balance",
  "居中": "Center",
  "微调桌面音箱或左右耳机的声音偏移": "Fine-tune left/right stereo balance",
  "防破音保护": "Soft Limiter",
  "自动压住突然过大的声音峰值，听重低音时人声更干净": "Prevents digital clipping on heavy bass peaks",
  "原声平坦": "Flat",
  "深沉低音": "Bass Boost",
  "人声清澈": "Vocal Clear",
  "流行现场": "Pop Live",
  "摇滚能量": "Rock",
  "古典厅堂": "Classical",
  "深夜柔和": "Soft Night",
  "自定义": "Custom",

  // Phone Sync View
  "电脑和手机连接同一个 Wi-Fi，就能直接互相传歌": "Connect PC and phone to the same Wi-Fi for instant lossless sync",
  "刷新状态": "Refresh",
  "电脑连接地址": "PC Sync Address",
  "电脑名称：": "PC Name: ",
  "本机电脑": "This PC",
  "手机可自动搜到电脑，也可手动输入以下地址": "Auto-discovered on phone, or enter this URL manually",
  "复制地址": "Copy URL",
  "其他可用地址：": "Other IPs: ",
  "开启后直接传输原始无损文件，保持最高音质": "Transfer original lossless files at full quality",
  "已连接的手机": "Connected Phones",
  "等待手机连接": "Waiting for Phone",
  "清空清单": "Clear List",
  "传输进度与记录": "Transfer Activity",
  "当前空闲": "Idle",
  "1. 扫码安装手机端": "1. Scan to Install Android APK",
  "下载手机安装包": "Download APK",
  "安装包尚未就绪": "APK not ready",
  "2. 手机扫码配对": "2. Scan to Pair Phone",
  "在手机端打开「导入与同步」，点击自动发现或扫描此码": "Open Transfer & Sync on phone, tap Auto-Discover or scan QR",
  "暂无传输活动。手机一键增量同步或回传无损音乐时，这里会实时展示进度条。": "No transfers yet. Live progress appears here during Wi-Fi sync.",
  "在线": "Online",
  "已连接": "Connected",

  // Cloud View
  "Google 云盘": "Google Drive",
  "连接后可与手机互通云端曲库，支持在线试听与双向传歌": "Connect to stream and sync your CloudTune_Music library",
  "登录你的 Google 账号": "Sign in with Google",
  "点击下方按钮在浏览器完成授权即可使用，只访问云韵音乐专属文件夹，不会读取你的其他云盘文件": "Authorize in your browser. Scoped strictly to CloudTune's own folder.",
  "登录 Google 云盘": "Sign in to Google Drive",
  "重新打开登录页": "Reopen Sign-in",
  "正在打开浏览器...": "Opening browser...",
  "正在检查云盘连接组件...": "Checking Drive config...",
  "• 登录一次后会自动记住登录状态，下次打开无需重新登录。": "• Your sign-in session is saved locally for future launches.",
  "• 尚未检测到云盘登录配置，如果你刚更新了软件，请右键退出右下角托盘中的旧版本后再重新打开。": "• No OAuth credentials configured. Place desktop_oauth.local.json beside the app to enable Google Drive.",
  "上传文件夹": "Upload Folder",
  "上传歌单": "Upload Playlist",
  "刷新": "Refresh",
  "重试失败": "Retry Failed",
  "清除已完成": "Clear Done",
  "上传": "Upload",
  "下载": "Download",
  "重新下载": "Re-download",
  "试听": "Stream",
  "本地已有": "Local",
  "仅在云端": "Cloud Only",
  "一键下载未保存的歌曲": "Download Missing Tracks",
  "正在读取云盘歌曲...": "Loading Google Drive library...",
  "云盘里还没有歌曲": "No tracks in Google Drive yet",
  "点击右上角「上传文件夹」或「上传歌单」，就能把歌曲存到云盘并和手机同步。": "Use Upload Folder or Upload Playlist above to back up tracks.",

  // Common buttons & toasts
  "保存": "Save",
  "保存修改": "Save Changes",
  "保存分类": "Save",
  "保存歌词": "Save Lyrics",
  "保存设置": "Save",
  "取消": "Cancel",
  "确认": "Confirm",
  "删除": "Delete",
  "先选一首歌播放吧": "Pick a song to play first",
  "已静音": "Muted",
  "已刷新云盘列表": "Cloud library refreshed",
  "已刷新连接状态": "Sync status refreshed",
  "均衡器已恢复默认": "Equalizer reset to Flat",
  "已退出 Google 账号": "Signed out of Google",
  "已清除自定义背景图": "Custom wallpaper cleared",
  "已更换自定义背景图": "Custom wallpaper updated",
  "已开启最小化到托盘": "Minimize to tray enabled",
  "已关闭最小化到托盘": "Minimize to tray disabled",
  "已开启启动自动刷新曲库": "Auto-scan on startup enabled",
  "已关闭启动自动刷新": "Auto-scan on startup disabled",
  "传歌时将保留无损原文件": "Lossless passthrough enabled",
  "已关闭原文件直传": "Lossless passthrough disabled",
  "已移除该文件夹（电脑上的原文件未被删除）": "Folder removed from library (local files untouched)",
  "已开启：跟随当前封面自动取色": "Adaptive cover accent enabled",
  "已恢复为预设主题色": "Preset accent restored",
  "系统默认播放设备": "System Default Audio",
  "系统默认输出设备": "System Default Audio",
  "系统默认音频输出": "System Default Audio",
};

const REGEX_RULES = [
  [/^云韵音乐桌面版 v(.+)$/, "CloudTune Desktop v$1"],
  [/^当前使用「(.+)」，可切换风格、主题色、背景图与播放页样式$/, "Active style: $1 — customize theme, wallpaper & player"],
  [/^已登录：(.+)$/, "Signed in: $1"],
  [/^共\s*(\d+)\s*首歌曲\s*\((.+)\)$/, "$1 tracks ($2)"],
  [/^共\s*(\d+)\s*首(\s*·\s*筛选「(.+)」)?$/, (_, n, __, az) => (az ? `${n} tracks · Filter "${az}"` : `${n} tracks`)],
  [/^(\d+)\s*首$/, "$1 tracks"],
  [/^已选\s*(\d+)\s*首$/, "$1 selected"],
  [/^全选当前\s*\((\d+)\)$/, "Select All ($1)"],
  [/^全部\s*\((\d+)\)$/, "All ($1)"],
  [/^歌手作品集 · 共\s*(\d+)\s*首$/, "Artist · $1 tracks"],
  [/^专辑歌手作品集 · 共\s*(\d+)\s*首$/, "Album Artist · $1 tracks"],
  [/^发行年份归档 · 共\s*(\d+)\s*首$/, "Release Year · $1 tracks"],
  [/^流派归档 · 共\s*(\d+)\s*首$/, "Genre · $1 tracks"],
  [/^(\d{4})\s*年音乐$/, "Year $1"],
  [/^(\d+)\s*台设备在线$/, "$1 device(s) online"],
  [/^正在传输\s*(\d+)\s*项$/, "Transferring $1"],
  [/^最近\s*(\d+)\s*条记录$/, "$1 recent transfers"],
  [/^手机浏览器扫码下载安装\s*\((.+)\)$/, "Scan with phone browser to install ($1)"],
  [/^待发送到手机\s*\((\d+)\s*首 · 手机点「一键同步」即可接收\)$/, "Queued for Phone ($1 tracks · tap Sync on phone)"],
  [/^传输队列（进行中\s*(\d+)\s*·\s*已完成\s*(\d+)(?:\s*·\s*失败\s*(\d+))?）$/, (_, r, d, f) => `Transfer Queue (Active ${r} · Done ${d}${f ? ` · Failed ${f}` : ""})`],
  [/^偏左\s*(\d+)%$/, "Left $1%"],
  [/^偏右\s*(\d+)%$/, "Right $1%"],
  [/^从「(.+)」移出$/, "Remove from \"$1\""],
  [/^音量\s*(\d+)%$/, "Volume $1%"],
  [/^播放模式：(.+)$/, (_, m) => `Play Mode: ${EXACT_MAP[m] || m}`],
  [/^已复制：(.+)$/, "Copied: $1"],
  [/^正在试听：(.+)$/, "Streaming: $1"],
  [/^已切换为「(.+)」风格$/, (_, s) => `Switched to "${EXACT_MAP[s] || s}"`],
  [/^播放页已切换为「(.+)」$/, (_, s) => `Player style: "${EXACT_MAP[s] || s}"`],
  [/^歌词时间偏移：(.+)$/, "Lyrics offset: $1"],
  [/^已切换播放设备：(.+)$/, "Audio output: $1"],
  [/^已将《(.+)》设为下一首播放$/, "Queued next: $1"],
  [/^已将《(.+)》加入手机互传待发清单$/, "Queued for phone sync: $1"],
  [/^已将《(.+)》加入 Google Drive 上传队列$/, "Queued for Google Drive: $1"],
  [/^(\d+)s前$/, "$1s ago"],
  [/^播放队列\s*\($/, "Queue ("],
  [/^歌手：(.+)$/, "Artist: $1"],
];

const SKIP_SELECTOR = [
  "code",
  "script",
  "style",
  "[data-no-i18n]",
  ".track-title-name",
  ".track-sub",
  ".ip-mono",
  ".qr-url",
  ".lyric-main",
  ".lyric-trans",
  ".ctx-head-title",
  ".ctx-head-sub",
  "#immTitle",
  "#immHeaderTitle",
  "#immHeaderSub",
  "#miniTitle",
  "#miniArtist",
].join(",");

// Store original Chinese strings for static DOM nodes so switching EN -> ZH restores verbatim
const staticOrigText = new WeakMap();
const staticOrigAttr = new WeakMap();

export function getLang() {
  return localStorage.getItem(STORAGE_KEY) === "en" ? "en" : "zh";
}

export function isEn() {
  return getLang() === "en";
}

export function setLang(lang) {
  const normalized = lang === "en" ? "en" : "zh";
  localStorage.setItem(STORAGE_KEY, normalized);
  document.documentElement.lang = normalized === "en" ? "en" : "zh-CN";
  return normalized;
}

export function translateText(raw) {
  if (!raw || !isEn()) return raw;
  const trimmed = String(raw).trim();
  if (!trimmed) return raw;
  if (Object.prototype.hasOwnProperty.call(EXACT_MAP, trimmed)) {
    return raw.replace(trimmed, EXACT_MAP[trimmed]);
  }
  for (const [re, repl] of REGEX_RULES) {
    if (re.test(trimmed)) {
      const out = typeof repl === "function" ? trimmed.replace(re, repl) : trimmed.replace(re, repl);
      return raw.replace(trimmed, out);
    }
  }
  return raw;
}

export function t(zh) {
  return translateText(zh);
}

function shouldSkipElement(el) {
  if (!el || el.nodeType !== 1) return false;
  return Boolean(el.closest && el.closest(SKIP_SELECTOR));
}

export function translateSubtree(root, rememberOriginal = false) {
  if (!root) return;
  const en = isEn();
  if (!en && !rememberOriginal) return;

  // Translate element attributes (title, placeholder, aria-label)
  const elems = root.querySelectorAll ? [root, ...root.querySelectorAll("*")] : [root];
  for (const el of elems) {
    if (el.nodeType !== 1) continue;
    for (const attr of ["title", "placeholder", "aria-label"]) {
      const val = el.getAttribute && el.getAttribute(attr);
      if (val == null) continue;
      if (rememberOriginal) {
        let map = staticOrigAttr.get(el);
        if (!map) {
          map = {};
          staticOrigAttr.set(el, map);
        }
        if (map[attr] === undefined) map[attr] = val;
        el.setAttribute(attr, en ? translateText(map[attr]) : map[attr]);
      } else if (en) {
        const tr = translateText(val);
        if (tr !== val) el.setAttribute(attr, tr);
      }
    }
  }

  // Translate text nodes
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let node;
  while ((node = walker.nextNode())) {
    const parent = node.parentElement;
    if (!parent || shouldSkipElement(parent)) continue;
    const cur = node.nodeValue;
    if (!cur || !cur.trim()) continue;
    if (rememberOriginal) {
      if (!staticOrigText.has(node)) staticOrigText.set(node, cur);
      const orig = staticOrigText.get(node);
      const next = en ? translateText(orig) : orig;
      if (node.nodeValue !== next) node.nodeValue = next;
    } else if (en) {
      const next = translateText(cur);
      if (next !== cur) node.nodeValue = next;
    }
  }
}

export function applyStaticI18n() {
  document.documentElement.lang = isEn() ? "en" : "zh-CN";
  document.title = isEn() ? "CloudTune" : "云韵音乐";
  const staticRoots = [
    document.getElementById("sidebar"),
    document.querySelector(".topbar"),
    document.getElementById("rightDock"),
    document.getElementById("playerBar"),
    document.getElementById("immersiveOverlay"),
    document.getElementById("queueDrawer"),
  ];
  for (const r of staticRoots) {
    if (r) translateSubtree(r, true);
  }
  // Translate default idle labels in player bar only when no track is loaded
  const miniTitle = document.getElementById("miniTitle");
  const miniArtist = document.getElementById("miniArtist");
  if (miniTitle && (miniTitle.textContent === "未在播放" || miniTitle.textContent === "Not Playing")) {
    miniTitle.textContent = isEn() ? "Not Playing" : "未在播放";
  }
  if (miniArtist && (miniArtist.textContent === "点击任意歌曲开始聆听" || miniArtist.textContent === "Click any song to start listening")) {
    miniArtist.textContent = isEn() ? "Click any song to start listening" : "点击任意歌曲开始聆听";
  }
}
