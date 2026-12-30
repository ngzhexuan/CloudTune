package com.cloudtune.musichub;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight Chinese / English UI text mapper for CloudTune Android.
 * - Default language is "zh" (exact original strings, zero runtime overhead).
 * - Only translates curated UI labels & standard templates; never modifies song/artist/album/lyric data.
 */
public final class AppI18n {

    private static final String PREFS = "cloudtune_prefs";
    private static final String KEY_LANG = "app_lang";

    private static volatile boolean sEnglish = false;

    private static final Map<String, String> EXACT = new HashMap<>();

    private static final Pattern PAT_DRIVE_TIMER = Pattern.compile("^本次驾驶\\s+([0-9:]+)$");
    private static final Pattern PAT_PAUSED_TIMER = Pattern.compile("^已暂停\\s+([0-9:]+)$");
    private static final Pattern PAT_PICK_COUNT = Pattern.compile("^选歌列表\\s+(\\d+)$");
    private static final Pattern PAT_QUEUE_SUB = Pattern.compile("^当前队列\\s*·\\s*(\\d+)\\s*首$");
    private static final Pattern PAT_QUEUE_TAB = Pattern.compile("^当前队列\\s+(\\d+)$");
    private static final Pattern PAT_ALL_TAB = Pattern.compile("^全部歌曲\\s+(\\d+)$");
    private static final Pattern PAT_LIKED_TAB = Pattern.compile("^我喜欢\\s+(\\d+)$");
    private static final Pattern PAT_LAST_SYNC = Pattern.compile("^上次同步：(.+)$");
    private static final Pattern PAT_COUNT_SONGS = Pattern.compile("^(\\d+)\\s*首$");
    private static final Pattern PAT_COUNT_ITEMS = Pattern.compile("^(\\d+)\\s*项$");
    private static final Pattern PAT_COUNT_PL = Pattern.compile("^(\\d+)\\s*个$");
    private static final Pattern PAT_USER_PL = Pattern.compile("^我的歌单与文件夹歌单\\s*\\((\\d+)\\)$");
    private static final Pattern PAT_LIB_STATS = Pattern.compile(
            "^共\\s*(\\d+)\\s*首歌曲\\s*·\\s*(\\d+)\\s*个歌单\\s*·\\s*(\\d+)\\s*位歌手\\s*·\\s*(\\d+)\\s*张专辑\\n封面缓存：(.+)$"
    );
    private static final Pattern PAT_BACK_ARROW = Pattern.compile("^←\\s*(.+)$");
    private static final Pattern PAT_SELECTED_CNT = Pattern.compile("^已选\\s*(\\d+)\\s*首$");
    private static final Pattern PAT_LEFT_BAL = Pattern.compile("^偏左\\s*(\\d+)%$");
    private static final Pattern PAT_RIGHT_BAL = Pattern.compile("^偏右\\s*(\\d+)%$");
    private static final Pattern PAT_CLEAR_CACHE = Pattern.compile("^已清理\\s*(\\d+)\\s*条封面缓存$");

    static {
        // App & Navigation
        EXACT.put("云韵音乐", "CloudTune");
        EXACT.put("歌曲", "Songs");
        EXACT.put("全部歌曲", "All Songs");
        EXACT.put("分类", "Browse");
        EXACT.put("曲库", "Library");
        EXACT.put("均衡器", "EQ");
        EXACT.put("设置", "Settings");
        EXACT.put("驾车", "Drive");
        EXACT.put("驾车模式", "Car Mode");
        EXACT.put("驾驶模式", "Car Mode");
        EXACT.put("导入", "Sync");
        EXACT.put("搜索歌名、歌手或专辑...", "Search songs, artists, albums...");
        EXACT.put("搜索结果", "Search Results");
        EXACT.put("播放全部", "Play All");
        EXACT.put("随机畅听", "Shuffle");
        EXACT.put("随机播放", "Shuffle");
        EXACT.put("顺序循环", "Loop All");
        EXACT.put("顺序播放", "Loop All");
        EXACT.put("单曲循环", "Repeat 1");
        EXACT.put("收起", "Hide");
        EXACT.put("更多", "More");
        EXACT.put("取消", "Cancel");
        EXACT.put("确定", "OK");
        EXACT.put("保存", "Save");
        EXACT.put("重置", "Reset");
        EXACT.put("关闭", "Off");
        EXACT.put("已开启", "On");
        EXACT.put("已关闭", "Off");
        EXACT.put("居中", "Center");
        EXACT.put("切换", "Switch");
        EXACT.put("使用中", "Active");
        EXACT.put("去选择 ›", "Choose ›");

        // Car Mode (short, layout-safe English labels)
        EXACT.put("本次驾驶 00:00:00", "Driving 00:00:00");
        EXACT.put("退出", "Exit");
        EXACT.put("选择歌曲开始播放", "Tap to pick a song");
        EXACT.put("点此快速选歌", "Open song picker");
        EXACT.put("专注驾驶 · 畅享音乐", "Drive Safe · Enjoy Music");
        EXACT.put("选歌列表", "Songs");
        EXACT.put("驾车选歌", "Car Picker");
        EXACT.put("本次驾驶计时已归零", "Driving timer reset");
        EXACT.put("请先回到首页同步或导入歌曲", "Import or sync songs first");
        EXACT.put("播放服务启动较慢，请再点一次", "Audio service starting, tap again");

        // Queue Sheet
        EXACT.put("播放队列", "Queue");
        EXACT.put("当前队列", "Queue");
        EXACT.put("定位当前", "Locate");
        EXACT.put("当前播放歌曲不在此列表中", "Current track is not in this list");
        EXACT.put("当前曲库暂时没有歌曲", "Your library is empty");

        // Categories & Library Home
        EXACT.put("文件夹", "Folders");
        EXACT.put("分层文件夹", "Folder Tree");
        EXACT.put("专辑", "Albums");
        EXACT.put("歌手", "Artists");
        EXACT.put("专辑歌手", "Album Artists");
        EXACT.put("歌单", "Playlists");
        EXACT.put("年份", "Years");
        EXACT.put("流派", "Genres");
        EXACT.put("年份 / 流派", "Years / Genres");
        EXACT.put("我喜欢", "Favorites");
        EXACT.put("最近添加", "Recently Added");
        EXACT.put("最近播放", "Recently Played");
        EXACT.put("智能歌单", "Smart Playlists");
        EXACT.put("自定义分类", "Customize");
        EXACT.put("按首字母快查 · 长按多选", "A-Z jump · long-press multi-select");
        EXACT.put("按音乐文件夹卡片浏览", "Browse by music folder");
        EXACT.put("按手机原始目录逐级浏览", "Nested directory tree");
        EXACT.put("按专辑归类 · 自动区分多碟", "Grouped by album & disc");
        EXACT.put("按演唱歌手分类浏览", "Browse by artist");
        EXACT.put("按专辑主创聚合整张专辑", "Grouped by album artist");
        EXACT.put("我喜欢、最近播放与自建歌单", "Smart & user playlists");
        EXACT.put("按专辑发行年份归类", "Browse by release year");
        EXACT.put("按音乐风格流派归类", "Browse by genre");
        EXACT.put("点击展开按发行年份或流派浏览", "Tap to expand Years & Genres");
        EXACT.put("点击收起更多分类", "Tap to collapse");
        EXACT.put("收藏喜爱的歌曲", "Your liked songs");
        EXACT.put("最近导入的 100 首歌曲", "Latest 100 imported tracks");
        EXACT.put("最近听过的 100 首歌曲", "Latest 100 played tracks");
        EXACT.put("新建歌单", "New Playlist");
        EXACT.put("导入 .m3u8", "Import .m3u8");
        EXACT.put("歌单管理", "Playlist Options");
        EXACT.put("歌单管理 ⋮", "Manage ⋮");
        EXACT.put("调整顺序", "Reorder");
        EXACT.put("调整歌单顺序", "Reorder Tracks");
        EXACT.put("歌单去重", "Deduplicate");
        EXACT.put("排序方式", "Sort By");
        EXACT.put("按歌名排序", "Title A-Z");
        EXACT.put("歌名 A-Z", "Title A-Z");
        EXACT.put("按添加时间", "Date Added");
        EXACT.put("添加时间", "Date Added");
        EXACT.put("按曲目序号", "Track No.");
        EXACT.put("曲目号", "Track No.");
        EXACT.put("按音质排序", "Audio Quality");
        EXACT.put("曲库还是空的", "Library is empty");
        EXACT.put("当前列表暂时没有歌曲", "No songs in this list");
        EXACT.put("点此展开沉浸黑胶歌词页", "Tap to open Now Playing");
        EXACT.put("词", "LRC");
        EXACT.put("译 双语", "Bi-LRC");
        EXACT.put("译 原文", "Orig");
        EXACT.put("搜/改歌词", "Lyrics");
        EXACT.put("换封面", "Cover");

        // Settings BottomSheet
        EXACT.put("语言 / Language", "Language / 语言");
        EXACT.put("外观与个性化", "Appearance");
        EXACT.put("风格模板与个性化外观", "Themes, Styles & Player");
        EXACT.put("列表显示音质与词标", "Show Quality & LRC Badges");
        EXACT.put("关闭后歌曲列表仅显示封面、歌名与歌手", "Hide FLAC/LRC tags in song list");
        EXACT.put("播放与音质", "Playback & Audio");
        EXACT.put("音效预设与十段频响微调", "Presets & 10-band parametric EQ");
        EXACT.put("音质与输出", "Audio Output");
        EXACT.put("输出模式、淡入淡出与音量均衡", "Output mode, crossfade & ReplayGain");
        EXACT.put("超大歌词与大按钮盲操", "Large lyrics & driver-friendly controls");
        EXACT.put("无损原文件直传", "Lossless File Passthrough");
        EXACT.put("同步高解析音乐时不压缩转码", "Keep original lossless files during sync");
        EXACT.put("云盘与传歌", "Cloud & Sync");
        EXACT.put("云盘备份与传歌", "Upload & Cloud Backup");
        EXACT.put("上传歌曲至 Google Drive 或电脑", "Upload tracks to Google Drive or PC");
        EXACT.put("无线同步曲库", "Wi-Fi Library Sync");
        EXACT.put("尚未同步", "Never");
        EXACT.put("曲库整理", "Library");
        EXACT.put("导入手机文件夹", "Import Local Folder");
        EXACT.put("扫描本地文件夹加入曲库", "Zero-copy scan local music folders");
        EXACT.put("自动补全封面与歌词", "Auto-Fetch Art & Lyrics");
        EXACT.put("后台静默匹配缺失的封面和歌词", "Silently match missing covers & lyrics");
        EXACT.put("首页分类显示", "Visible Categories");
        EXACT.put("自由勾选想看的曲库分类", "Choose which categories to show");
        EXACT.put("清理封面缓存", "Clear Cover Cache");
        EXACT.put("重新加载本地专辑封面", "Reload album art thumbnails");

        // Appearance Sheet & Presets
        EXACT.put("外观", "Appearance");
        EXACT.put("一键切换整套风格，也能自由微调配色与播放页", "Switch UI style, accent color & player layout");
        EXACT.put("界面风格", "UI Style");
        EXACT.put("流体极简", "Fluid Minimal");
        EXACT.put("暗黑效率", "Dark Efficiency");
        EXACT.put("发烧专业", "Audiophile Pro");
        EXACT.put("主题配色", "Accent Color");
        EXACT.put("暗夜红", "Crimson");
        EXACT.put("黑金", "Obsidian Gold");
        EXACT.put("极光蓝", "Aurora Blue");
        EXACT.put("森林绿", "Forest Green");
        EXACT.put("极简白", "Pure White");
        EXACT.put("封面取色", "Adaptive");
        EXACT.put("大气封面", "Large Cover");
        EXACT.put("黑胶唱片", "Classic Vinyl");
        EXACT.put("纯粹歌词", "Lyrics Focus");
        EXACT.put("从相册选择壁纸", "Pick Custom Wallpaper");
        EXACT.put("列表显示", "List Display");
        EXACT.put("关闭后只保留封面、歌名与歌手", "Show only cover, title & artist");

        // Transfer / Sync / Track Menus
        EXACT.put("导入与同步", "Import & Sync");
        EXACT.put("上传与云盘备份", "Upload & Cloud");
        EXACT.put("直传 Google Drive", "Google Drive");
        EXACT.put("上传到电脑", "Upload to PC");
        EXACT.put("传到电脑", "Send to PC");
        EXACT.put("无线同步电脑曲库", "Wi-Fi Sync from PC");
        EXACT.put("同一 Wi-Fi 与电脑同步歌曲和歌词", "Sync songs & lyrics over Wi-Fi");
        EXACT.put("自动发现电脑", "Auto-Discover PC");
        EXACT.put("搜电脑", "Find PC");
        EXACT.put("电脑连接地址", "PC Address");
        EXACT.put("电脑端地址（同一 Wi-Fi 下）", "PC URL (same Wi-Fi)");
        EXACT.put("一键增量同步", "Sync Now");
        EXACT.put("一键登录 Google 账号", "Sign in with Google");
        EXACT.put("Google 账号已授权", "Google Drive Connected");
        EXACT.put("切换云盘目录", "Change Drive Folder");
        EXACT.put("同名低音质自动升级", "Upgrade Lower Quality");
        EXACT.put("上传无损版本时自动替换电脑端旧音质", "Replace lower quality files on PC");
        EXACT.put("云盘存在同名文件时覆盖", "Overwrite Existing Files");
        EXACT.put("下一首播放", "Play Next");
        EXACT.put("加入我喜欢", "Add to Favorites");
        EXACT.put("取消喜欢", "Remove Favorite");
        EXACT.put("加入歌单", "Add to Playlist");
        EXACT.put("更换专辑封面", "Change Album Cover");
        EXACT.put("扫描本机音频文件夹", "Scan Local Folder");
        EXACT.put("直接读取手机原文件，不占用额外存储空间", "Zero-copy local folder access");

        // Equalizer & Audio Output & Audio Chain
        EXACT.put("预放增益", "Preamp");
        EXACT.put("左右平衡", "Balance");
        EXACT.put("音频与输出设置", "Audio Output Settings");
        EXACT.put("USB 源码直通中 · 音效已自动旁路", "USB Bit-Perfect active · DSP bypassed");
        EXACT.put("已重置为原声", "Reset to Flat");
        EXACT.put("输出模式", "Output Mode");
        EXACT.put("标准模式", "Standard");
        EXACT.put("兼容所有耳机、蓝牙与扬声器", "Compatible with all headphones & Bluetooth");
        EXACT.put("高清原生", "AAudio Hi-Res");
        EXACT.put("低延迟高清播放，减少系统重采样", "Low-latency high-precision audio path");
        EXACT.put("USB 独占直通", "USB Bit-Perfect");
        EXACT.put("外接 USB 声卡直通输出，自动关闭音效", "Direct USB DAC output (bypasses DSP)");
        EXACT.put("播放与音量", "Playback & Loudness");
        EXACT.put("无缝播放", "Gapless Playback");
        EXACT.put("切歌平滑衔接，没有静音停顿", "Seamless track transitions");
        EXACT.put("切歌淡入淡出", "Crossfade");
        EXACT.put("音量均衡", "ReplayGain");
        EXACT.put("自动平衡不同歌曲之间的音量大小", "Normalize loudness across tracks");
        EXACT.put("增益策略", "Gain Mode");
        EXACT.put("曲目增益", "Track Gain");
        EXACT.put("专辑增益", "Album Gain");
        EXACT.put("防破音保护", "Soft Limiter");
        EXACT.put("音量增益过高时自动柔和防破音", "Prevent clipping at high gain");
        EXACT.put("查看音质详情", "Audio Signal Chain");
        EXACT.put("查看当前歌曲格式、采样率与输出状态", "Inspect codec, sample rate & output path");
        EXACT.put("音频链路详情", "Audio Signal Chain");
        EXACT.put("1. 音源解码", "1. Source Decoder");
        EXACT.put("2. 回放增益", "2. ReplayGain");
        EXACT.put("3. 均衡器与电平", "3. EQ & Level");
        EXACT.put("4. 硬件输出", "4. Hardware Output");
        EXACT.put("等待解码", "Idle");
        EXACT.put("原声", "Flat");
        EXACT.put("车载低音", "Car Bass");
        EXACT.put("流行人声", "Vocal");
        EXACT.put("柔和护耳", "Soft");
        EXACT.put("发烧通透", "Clarity");
        EXACT.put("自定义", "Custom");
    }

    private AppI18n() {}

    public static void init(Context ctx) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sEnglish = "en".equalsIgnoreCase(sp.getString(KEY_LANG, "zh"));
    }

    public static boolean isEnglish() {
        return sEnglish;
    }

    public static String getLang(Context ctx) {
        init(ctx);
        return sEnglish ? "en" : "zh";
    }

    public static void setLang(Context ctx, String lang) {
        boolean en = "en".equalsIgnoreCase(lang);
        sEnglish = en;
        if (ctx != null) {
            ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LANG, en ? "en" : "zh")
                    .apply();
        }
    }

    public static String t(String zh) {
        if (!sEnglish || zh == null || zh.isEmpty()) return zh;
        String trimmed = zh.trim();
        String exact = EXACT.get(trimmed);
        if (exact != null) return exact;

        Matcher m;
        if ((m = PAT_DRIVE_TIMER.matcher(trimmed)).matches()) {
            return "Driving " + m.group(1);
        }
        if ((m = PAT_PAUSED_TIMER.matcher(trimmed)).matches()) {
            return "Paused " + m.group(1);
        }
        if ((m = PAT_PICK_COUNT.matcher(trimmed)).matches()) {
            return "Songs (" + m.group(1) + ")";
        }
        if ((m = PAT_QUEUE_SUB.matcher(trimmed)).matches()) {
            return "Queue · " + m.group(1) + " tracks";
        }
        if ((m = PAT_QUEUE_TAB.matcher(trimmed)).matches()) {
            return "Queue " + m.group(1);
        }
        if ((m = PAT_ALL_TAB.matcher(trimmed)).matches()) {
            return "All " + m.group(1);
        }
        if ((m = PAT_LIKED_TAB.matcher(trimmed)).matches()) {
            return "Liked " + m.group(1);
        }
        if ((m = PAT_LAST_SYNC.matcher(trimmed)).matches()) {
            String val = m.group(1);
            return "Last sync: " + (EXACT.containsKey(val) ? EXACT.get(val) : val);
        }
        if ((m = PAT_COUNT_SONGS.matcher(trimmed)).matches()) {
            return m.group(1) + " tracks";
        }
        if ((m = PAT_COUNT_ITEMS.matcher(trimmed)).matches()) {
            return m.group(1) + " items";
        }
        if ((m = PAT_COUNT_PL.matcher(trimmed)).matches()) {
            return m.group(1) + " lists";
        }
        if ((m = PAT_USER_PL.matcher(trimmed)).matches()) {
            return "Playlists (" + m.group(1) + ")";
        }
        if ((m = PAT_LIB_STATS.matcher(trimmed)).matches()) {
            return String.format(Locale.US,
                    "%s tracks · %s playlists · %s artists · %s albums\nCover cache: %s",
                    m.group(1), m.group(2), m.group(3), m.group(4), m.group(5));
        }
        if ((m = PAT_BACK_ARROW.matcher(trimmed)).matches()) {
            String inner = m.group(1).trim();
            return "← " + (EXACT.containsKey(inner) ? EXACT.get(inner) : inner);
        }
        if ((m = PAT_SELECTED_CNT.matcher(trimmed)).matches()) {
            return m.group(1) + " selected";
        }
        if ((m = PAT_LEFT_BAL.matcher(trimmed)).matches()) {
            return "L " + m.group(1) + "%";
        }
        if ((m = PAT_RIGHT_BAL.matcher(trimmed)).matches()) {
            return "R " + m.group(1) + "%";
        }
        if ((m = PAT_CLEAR_CACHE.matcher(trimmed)).matches()) {
            return "Cleared " + m.group(1) + " cached covers";
        }
        // Compound style summary in Settings card: "流体极简 · 暗夜红 · 大气封面"
        if (trimmed.contains(" · ")) {
            String[] parts = trimmed.split(" · ");
            boolean anyChanged = false;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(" · ");
                String p = parts[i].trim();
                String repl = EXACT.get(p);
                if (repl != null) {
                    sb.append(repl);
                    anyChanged = true;
                } else {
                    sb.append(p);
                }
            }
            if (anyChanged) return sb.toString();
        }
        return zh;
    }

    /**
     * Walks a view hierarchy when English mode is active and translates matched UI TextViews/hints.
     * Skips AbsListView children (song rows) to keep scrolling fast and song metadata untouched.
     */
    public static void applyTree(View root) {
        if (!sEnglish || root == null) return;
        applyNode(root);
    }

    private static void applyNode(View v) {
        if (v == null) return;
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            CharSequence cs = tv.getText();
            if (cs != null && cs.length() > 0) {
                String orig = cs.toString();
                String tr = t(orig);
                if (!orig.equals(tr)) {
                    tv.setText(tr);
                }
            }
            CharSequence hint = tv.getHint();
            if (hint != null && hint.length() > 0) {
                String origH = hint.toString();
                String trH = t(origH);
                if (!origH.equals(trH)) {
                    tv.setHint(trH);
                }
            }
        }
        if (v instanceof AbsListView) {
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                applyNode(vg.getChildAt(i));
            }
        }
    }
}
