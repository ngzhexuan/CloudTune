const CACHE_NAME = "cloudtune-shell-v1";
const SHELL_ASSETS = [
  "/",
  "/manifest.json",
  "/icon-192.png",
  "/icon-512.png",
  "/static/css/style.css",
  "/static/js/api.js",
  "/static/js/offline.js",
  "/static/js/player.js",
  "/static/js/inbox.js",
  "/static/js/app.js",
];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_ASSETS)).then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    ).then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);

  // Never intercept Range media streams or exports
  if (
    url.pathname.startsWith("/api/tracks/") &&
    (url.pathname.endsWith("/stream") || url.pathname.endsWith("/download"))
  ) {
    return;
  }
  if (url.pathname.startsWith("/api/inbox/") || url.pathname.endsWith("/export")) {
    return;
  }

  // App shell: network-first with offline cache fallback
  if (
    url.pathname === "/" ||
    url.pathname.startsWith("/static/") ||
    url.pathname === "/manifest.json" ||
    url.pathname.startsWith("/icon-")
  ) {
    event.respondWith(
      fetch(req)
        .then((resp) => {
          if (resp && resp.status === 200) {
            const copy = resp.clone();
            caches.open(CACHE_NAME).then((c) => c.put(req, copy));
          }
          return resp;
        })
        .catch(() => caches.match(req).then((hit) => hit || caches.match("/")))
    );
  }
});
