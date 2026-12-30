const DB_NAME = "CloudTuneOfflineDB";
const DB_VERSION = 1;

function openDB() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains("meta")) {
        db.createObjectStore("meta", { keyPath: "key" });
      }
      if (!db.objectStoreNames.contains("audio")) {
        db.createObjectStore("audio", { keyPath: "trackId" });
      }
      if (!db.objectStoreNames.contains("covers")) {
        db.createObjectStore("covers", { keyPath: "coverFile" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function idbPut(storeName, value) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(storeName, "readwrite");
    tx.objectStore(storeName).put(value);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

async function idbGet(storeName, key) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(storeName, "readonly");
    const req = tx.objectStore(storeName).get(key);
    req.onsuccess = () => resolve(req.result || null);
    req.onerror = () => reject(req.error);
  });
}

async function idbDelete(storeName, key) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(storeName, "readwrite");
    tx.objectStore(storeName).delete(key);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

async function idbGetAllKeys(storeName) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(storeName, "readonly");
    const req = tx.objectStore(storeName).getAllKeys();
    req.onsuccess = () => resolve(req.result || []);
    req.onerror = () => reject(req.error);
  });
}

async function idbClear(storeName) {
  const db = await openDB();
  return new Promise((resolve, reject) => {
    const tx = db.transaction(storeName, "readwrite");
    tx.objectStore(storeName).clear();
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

export const offlineStore = {
  async saveSnapshot(tracks, playlists) {
    try {
      await idbPut("meta", { key: "snapshot", tracks, playlists, savedAt: Date.now() });
    } catch (_) {}
  },

  async loadSnapshot() {
    try {
      const rec = await idbGet("meta", "snapshot");
      return rec || { tracks: [], playlists: [] };
    } catch (_) {
      return { tracks: [], playlists: [] };
    }
  },

  async getCachedTrackIds() {
    try {
      const keys = await idbGetAllKeys("audio");
      return new Set(keys.map((k) => Number(k)));
    } catch (_) {
      return new Set();
    }
  },

  async getCachedAudioBlob(trackId) {
    try {
      const rec = await idbGet("audio", Number(trackId));
      return rec ? rec.blob : null;
    } catch (_) {
      return null;
    }
  },

  async getCachedCoverBlob(coverFile) {
    if (!coverFile) return null;
    try {
      const rec = await idbGet("covers", coverFile);
      return rec ? rec.blob : null;
    } catch (_) {
      return null;
    }
  },

  async cacheTrack(track) {
    const resp = await fetch(`/api/tracks/${track.id}/stream`);
    if (!resp.ok) throw new Error(`下载音频失败: ${track.title}`);
    const blob = await resp.blob();
    await idbPut("audio", {
      trackId: Number(track.id),
      blob,
      size: blob.size,
      cachedAt: Date.now(),
    });
    if (track.cover_file) {
      try {
        const cResp = await fetch(`/api/covers/${track.cover_file}`);
        if (cResp.ok) {
          const cBlob = await cResp.blob();
          await idbPut("covers", { coverFile: track.cover_file, blob: cBlob });
        }
      } catch (_) {}
    }
    return blob.size;
  },

  async cacheTrackList(tracks, onProgress) {
    const existing = await this.getCachedTrackIds();
    let done = 0;
    let newlyCached = 0;
    for (const t of tracks) {
      if (!existing.has(Number(t.id))) {
        await this.cacheTrack(t);
        newlyCached += 1;
      }
      done += 1;
      if (onProgress) onProgress(done, tracks.length, t);
    }
    return { total: tracks.length, newlyCached };
  },

  async removeCachedTrack(trackId) {
    await idbDelete("audio", Number(trackId));
  },

  async clearAllCache() {
    await idbClear("audio");
    await idbClear("covers");
  },

  async getCacheUsageBytes() {
    try {
      const db = await openDB();
      return await new Promise((resolve) => {
        const tx = db.transaction("audio", "readonly");
        const req = tx.objectStore("audio").getAll();
        req.onsuccess = () => {
          const total = (req.result || []).reduce((acc, r) => acc + (r.size || 0), 0);
          resolve(total);
        };
        req.onerror = () => resolve(0);
      });
    } catch (_) {
      return 0;
    }
  },
};
