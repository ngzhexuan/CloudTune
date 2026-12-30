package com.cloudtune.musichub;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Android Auto Media3 Browse Tree & Playback Resolver.
 * Exposes four root browse tabs tailored for in-car head units:
 * 1. 全部歌曲 (tab:all)
 * 2. 歌单 (tab:playlists -> 我喜欢 / 最近添加 / 用户歌单)
 * 3. 文件夹 (tab:folders -> flat music folders)
 * 4. 最近播放 (tab:recent)
 */
@UnstableApi
public class AutoLibraryTree {

    public static final String ROOT_ID = "cloudtune_root";
    public static final String TAB_ALL = "tab:all";
    public static final String TAB_PLAYLISTS = "tab:playlists";
    public static final String TAB_FOLDERS = "tab:folders";
    public static final String TAB_RECENT = "tab:recent";

    public static final String PREFIX_SMART = "pl_smart:";
    public static final String PREFIX_PLAYLIST = "pl:";
    public static final String PREFIX_FOLDER = "dir:";

    public static final String ITEM_ALL = "item:all:";
    public static final String ITEM_RECENT = "item:recent:";
    public static final String ITEM_SMART = "item:smart:";
    public static final String ITEM_PL = "item:pl:";
    public static final String ITEM_DIR = "item:dir:";

    public static class PlaybackSelection {
        public final List<Models.Track> tracks;
        public final int startIndex;

        public PlaybackSelection(List<Models.Track> tracks, int startIndex) {
            this.tracks = tracks;
            this.startIndex = startIndex;
        }
    }

    public static MediaItem buildRootItem() {
        MediaMetadata meta = new MediaMetadata.Builder()
                .setTitle("云韵音乐")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build();
        return new MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(meta)
                .build();
    }

    private static MediaItem buildBrowsableNode(String mediaId, String title, String subtitle, int mediaType) {
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType);
        if (subtitle != null && !subtitle.isEmpty()) {
            mb.setSubtitle(subtitle);
        }
        return new MediaItem.Builder()
                .setMediaId(mediaId)
                .setMediaMetadata(mb.build())
                .build();
    }

    public static MediaItem buildPlayableMediaItem(Models.Track t, String mediaId, boolean embedArtwork) {
        Uri uri;
        if (t.localAudioPath != null && t.localAudioPath.startsWith("content://")) {
            uri = Uri.parse(t.localAudioPath);
        } else {
            uri = Uri.fromFile(new File(t.localAudioPath == null ? "" : t.localAudioPath));
        }
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .setTitle(t.title != null && !t.title.isEmpty() ? t.title : "未命名")
                .setArtist(t.artist != null && !t.artist.isEmpty() ? t.artist : "未知歌手")
                .setAlbumTitle(t.album != null && !t.album.isEmpty() ? t.album : "云韵音乐")
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC);

        if (t.localCoverPath != null && !t.localCoverPath.isEmpty()) {
            File cf = new File(t.localCoverPath);
            if (cf.exists() && cf.length() > 0) {
                if (embedArtwork) {
                    byte[] artBytes = encodeCompactCoverBytes(t.localCoverPath);
                    if (artBytes != null) {
                        mb.setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
                    }
                } else {
                    mb.setArtworkUri(Uri.fromFile(cf));
                }
            }
        }

        return new MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri(uri)
                .setMediaMetadata(mb.build())
                .build();
    }

    @Nullable
    private static byte[] encodeCompactCoverBytes(String coverPath) {
        try {
            Bitmap bmp = LocalStore.decodeCover(coverPath, 192);
            if (bmp == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos);
            bmp.recycle();
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static LocalStore.LibraryData loadEnriched(LocalStore store) {
        LocalStore.LibraryData lib = store.loadLibrary();
        for (Models.Track t : lib.tracks) {
            LibraryEngine.enrichTrackFallbacks(t);
        }
        return lib;
    }

    public static List<MediaItem> getChildren(@NonNull LocalStore store, @NonNull String parentId, int page, int pageSize) {
        LocalStore.LibraryData lib = loadEnriched(store);
        List<MediaItem> all = new ArrayList<>();

        if (ROOT_ID.equals(parentId)) {
            int total = lib.tracks.size();
            int plCount = lib.playlists.size() + 2;
            int folderCount = LibraryEngine.buildFlatFolders(lib.tracks, "").size();
            int recentCount = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_played").size();
            if (recentCount == 0) recentCount = Math.min(total, 50);

            all.add(buildBrowsableNode(TAB_ALL, "全部歌曲", total + " 首", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED));
            all.add(buildBrowsableNode(TAB_PLAYLISTS, "歌单", plCount + " 个", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS));
            all.add(buildBrowsableNode(TAB_FOLDERS, "文件夹", folderCount + " 个", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED));
            all.add(buildBrowsableNode(TAB_RECENT, "最近播放", recentCount + " 首", MediaMetadata.MEDIA_TYPE_PLAYLIST));
            return paginate(all, page, pageSize);
        }

        if (TAB_ALL.equals(parentId)) {
            List<Models.Track> sorted = new ArrayList<>(lib.tracks);
            LibraryEngine.sortTracks(sorted, LibraryEngine.SORT_TITLE);
            List<Models.Track> slice = paginateTracks(sorted, page, pageSize);
            for (Models.Track t : slice) {
                all.add(buildPlayableMediaItem(t, ITEM_ALL + t.id, true));
            }
            return all;
        }

        if (TAB_RECENT.equals(parentId)) {
            List<Models.Track> recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_played");
            if (recent.isEmpty()) {
                recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_added");
            }
            List<Models.Track> slice = paginateTracks(recent, page, pageSize);
            for (Models.Track t : slice) {
                all.add(buildPlayableMediaItem(t, ITEM_RECENT + t.id, true));
            }
            return all;
        }

        if (TAB_PLAYLISTS.equals(parentId)) {
            int likedCnt = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "liked").size();
            int recentAddCnt = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_added").size();
            all.add(buildBrowsableNode(PREFIX_SMART + "liked", "我喜欢", likedCnt + " 首", MediaMetadata.MEDIA_TYPE_PLAYLIST));
            all.add(buildBrowsableNode(PREFIX_SMART + "recent_added", "最近添加", recentAddCnt + " 首", MediaMetadata.MEDIA_TYPE_PLAYLIST));
            for (Models.Playlist p : lib.playlists) {
                List<Models.Track> pt = LibraryEngine.getOrderedPlaylistTracks(lib.tracks, p);
                if (!pt.isEmpty()) {
                    all.add(buildBrowsableNode(PREFIX_PLAYLIST + p.id, p.name, pt.size() + " 首", MediaMetadata.MEDIA_TYPE_PLAYLIST));
                }
            }
            return paginate(all, page, pageSize);
        }

        if (TAB_FOLDERS.equals(parentId)) {
            List<LibraryEngine.FlatFolder> folders = LibraryEngine.buildFlatFolders(lib.tracks, "");
            for (LibraryEngine.FlatFolder f : folders) {
                all.add(buildBrowsableNode(PREFIX_FOLDER + f.dirPath, f.displayName, f.tracks.size() + " 首", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED));
            }
            return paginate(all, page, pageSize);
        }

        if (parentId.startsWith(PREFIX_SMART)) {
            String key = parentId.substring(PREFIX_SMART.length());
            List<Models.Track> tracks = LibraryEngine.getSmartPlaylistTracks(lib.tracks, key);
            List<Models.Track> slice = paginateTracks(tracks, page, pageSize);
            for (Models.Track t : slice) {
                all.add(buildPlayableMediaItem(t, ITEM_SMART + key + ":" + t.id, true));
            }
            return all;
        }

        if (parentId.startsWith(PREFIX_PLAYLIST)) {
            int pid = parseIntSafe(parentId.substring(PREFIX_PLAYLIST.length()), -1);
            Models.Playlist pl = findPlaylist(lib.playlists, pid);
            if (pl != null) {
                List<Models.Track> tracks = LibraryEngine.getOrderedPlaylistTracks(lib.tracks, pl);
                List<Models.Track> slice = paginateTracks(tracks, page, pageSize);
                for (Models.Track t : slice) {
                    all.add(buildPlayableMediaItem(t, ITEM_PL + pid + ":" + t.id, true));
                }
            }
            return all;
        }

        if (parentId.startsWith(PREFIX_FOLDER)) {
            String dirPath = parentId.substring(PREFIX_FOLDER.length());
            List<Models.Track> tracks = findFolderTracks(lib.tracks, dirPath);
            List<Models.Track> slice = paginateTracks(tracks, page, pageSize);
            for (Models.Track t : slice) {
                all.add(buildPlayableMediaItem(t, ITEM_DIR + dirPath + ":" + t.id, true));
            }
            return all;
        }

        return all;
    }

    @Nullable
    public static MediaItem getItem(@NonNull LocalStore store, @NonNull String mediaId) {
        if (ROOT_ID.equals(mediaId)) return buildRootItem();
        if (TAB_ALL.equals(mediaId)) return buildBrowsableNode(TAB_ALL, "全部歌曲", "", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED);
        if (TAB_PLAYLISTS.equals(mediaId)) return buildBrowsableNode(TAB_PLAYLISTS, "歌单", "", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS);
        if (TAB_FOLDERS.equals(mediaId)) return buildBrowsableNode(TAB_FOLDERS, "文件夹", "", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED);
        if (TAB_RECENT.equals(mediaId)) return buildBrowsableNode(TAB_RECENT, "最近播放", "", MediaMetadata.MEDIA_TYPE_PLAYLIST);

        LocalStore.LibraryData lib = loadEnriched(store);
        int tid = extractTrackId(mediaId);
        if (tid > 0) {
            for (Models.Track t : lib.tracks) {
                if (t.id == tid) {
                    return buildPlayableMediaItem(t, mediaId, true);
                }
            }
        }
        return null;
    }

    public static List<MediaItem> search(@NonNull LocalStore store, @NonNull String query, int page, int pageSize) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return Collections.emptyList();
        LocalStore.LibraryData lib = loadEnriched(store);
        List<Models.Track> matched = new ArrayList<>();
        for (Models.Track t : lib.tracks) {
            if ((t.title != null && t.title.toLowerCase(Locale.ROOT).contains(q))
                    || (t.artist != null && t.artist.toLowerCase(Locale.ROOT).contains(q))
                    || (t.album != null && t.album.toLowerCase(Locale.ROOT).contains(q))
                    || (t.albumArtist != null && t.albumArtist.toLowerCase(Locale.ROOT).contains(q))) {
                matched.add(t);
            }
        }
        List<Models.Track> slice = paginateTracks(matched, page, pageSize);
        List<MediaItem> out = new ArrayList<>(slice.size());
        for (Models.Track t : slice) {
            out.add(buildPlayableMediaItem(t, ITEM_ALL + t.id, true));
        }
        return out;
    }

    /**
     * Resolve a clicked Android Auto MediaItem (song or container) into the full parent track list
     * and starting index so next/prev buttons continue smoothly through that playlist/folder/tab.
     */
    @Nullable
    public static PlaybackSelection resolveSelection(@NonNull LocalStore store, @NonNull String mediaId) {
        LocalStore.LibraryData lib = loadEnriched(store);
        if (lib.tracks.isEmpty()) return null;

        // 1) All songs item
        if (mediaId.startsWith(ITEM_ALL)) {
            int tid = parseIntSafe(mediaId.substring(ITEM_ALL.length()), -1);
            List<Models.Track> sorted = new ArrayList<>(lib.tracks);
            LibraryEngine.sortTracks(sorted, LibraryEngine.SORT_TITLE);
            return makeSelection(sorted, tid);
        }

        // 2) Recent played item
        if (mediaId.startsWith(ITEM_RECENT)) {
            int tid = parseIntSafe(mediaId.substring(ITEM_RECENT.length()), -1);
            List<Models.Track> recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_played");
            if (recent.isEmpty()) recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_added");
            return makeSelection(recent, tid);
        }

        // 3) Smart playlist item: item:smart:<key>:<trackId>
        if (mediaId.startsWith(ITEM_SMART)) {
            String rest = mediaId.substring(ITEM_SMART.length());
            int lastColon = rest.lastIndexOf(':');
            if (lastColon > 0) {
                String key = rest.substring(0, lastColon);
                int tid = parseIntSafe(rest.substring(lastColon + 1), -1);
                return makeSelection(LibraryEngine.getSmartPlaylistTracks(lib.tracks, key), tid);
            }
        }

        // 4) User playlist item: item:pl:<pid>:<trackId>
        if (mediaId.startsWith(ITEM_PL)) {
            String rest = mediaId.substring(ITEM_PL.length());
            int lastColon = rest.lastIndexOf(':');
            if (lastColon > 0) {
                int pid = parseIntSafe(rest.substring(0, lastColon), -1);
                int tid = parseIntSafe(rest.substring(lastColon + 1), -1);
                Models.Playlist pl = findPlaylist(lib.playlists, pid);
                if (pl != null) {
                    return makeSelection(LibraryEngine.getOrderedPlaylistTracks(lib.tracks, pl), tid);
                }
            }
        }

        // 5) Folder item: item:dir:<dirPath>:<trackId>
        if (mediaId.startsWith(ITEM_DIR)) {
            String rest = mediaId.substring(ITEM_DIR.length());
            int lastColon = rest.lastIndexOf(':');
            if (lastColon >= 0) {
                String dirPath = rest.substring(0, lastColon);
                int tid = parseIntSafe(rest.substring(lastColon + 1), -1);
                return makeSelection(findFolderTracks(lib.tracks, dirPath), tid);
            }
        }

        // 6) Container direct play
        if (TAB_ALL.equals(mediaId)) {
            List<Models.Track> sorted = new ArrayList<>(lib.tracks);
            LibraryEngine.sortTracks(sorted, LibraryEngine.SORT_TITLE);
            return new PlaybackSelection(sorted, 0);
        }
        if (TAB_RECENT.equals(mediaId)) {
            List<Models.Track> recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_played");
            if (recent.isEmpty()) recent = LibraryEngine.getSmartPlaylistTracks(lib.tracks, "recent_added");
            return recent.isEmpty() ? null : new PlaybackSelection(recent, 0);
        }
        if (mediaId.startsWith(PREFIX_SMART)) {
            List<Models.Track> list = LibraryEngine.getSmartPlaylistTracks(lib.tracks, mediaId.substring(PREFIX_SMART.length()));
            return list.isEmpty() ? null : new PlaybackSelection(list, 0);
        }
        if (mediaId.startsWith(PREFIX_PLAYLIST)) {
            Models.Playlist pl = findPlaylist(lib.playlists, parseIntSafe(mediaId.substring(PREFIX_PLAYLIST.length()), -1));
            if (pl != null) {
                List<Models.Track> list = LibraryEngine.getOrderedPlaylistTracks(lib.tracks, pl);
                return list.isEmpty() ? null : new PlaybackSelection(list, 0);
            }
        }
        if (mediaId.startsWith(PREFIX_FOLDER)) {
            List<Models.Track> list = findFolderTracks(lib.tracks, mediaId.substring(PREFIX_FOLDER.length()));
            return list.isEmpty() ? null : new PlaybackSelection(list, 0);
        }

        // 7) Fallback: bare numeric trackId
        int bareId = extractTrackId(mediaId);
        if (bareId > 0) {
            return makeSelection(lib.tracks, bareId);
        }
        return null;
    }

    private static PlaybackSelection makeSelection(List<Models.Track> tracks, int trackId) {
        if (tracks == null || tracks.isEmpty()) return null;
        int idx = 0;
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).id == trackId) {
                idx = i;
                break;
            }
        }
        return new PlaybackSelection(tracks, idx);
    }

    private static List<Models.Track> findFolderTracks(List<Models.Track> allTracks, String dirPath) {
        List<LibraryEngine.FlatFolder> folders = LibraryEngine.buildFlatFolders(allTracks, "");
        for (LibraryEngine.FlatFolder f : folders) {
            if (f.dirPath.equals(dirPath)) {
                return new ArrayList<>(f.tracks);
            }
        }
        List<Models.Track> fallback = new ArrayList<>();
        for (Models.Track t : allTracks) {
            if (LibraryEngine.getDirPath(t).equals(dirPath)) {
                fallback.add(t);
            }
        }
        return fallback;
    }

    @Nullable
    private static Models.Playlist findPlaylist(List<Models.Playlist> playlists, int pid) {
        if (playlists == null) return null;
        for (Models.Playlist p : playlists) {
            if (p.id == pid) return p;
        }
        return null;
    }

    private static int extractTrackId(String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) return -1;
        int colon = mediaId.lastIndexOf(':');
        String tail = colon >= 0 ? mediaId.substring(colon + 1) : mediaId;
        return parseIntSafe(tail, -1);
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static List<MediaItem> paginate(List<MediaItem> items, int page, int pageSize) {
        if (items.isEmpty()) return items;
        if (pageSize <= 0 || pageSize == Integer.MAX_VALUE) return items;
        int from = Math.max(0, page * pageSize);
        if (from >= items.size()) return Collections.emptyList();
        int to = Math.min(items.size(), from + pageSize);
        return new ArrayList<>(items.subList(from, to));
    }

    private static List<Models.Track> paginateTracks(List<Models.Track> items, int page, int pageSize) {
        if (items.isEmpty()) return items;
        if (pageSize <= 0 || pageSize == Integer.MAX_VALUE) return items;
        int from = Math.max(0, page * pageSize);
        if (from >= items.size()) return Collections.emptyList();
        int to = Math.min(items.size(), from + pageSize);
        return new ArrayList<>(items.subList(from, to));
    }
}
