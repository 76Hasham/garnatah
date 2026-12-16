// PhoneDrive service worker: makes the app installable and shows an offline page.
// Network first, so updates appear immediately; the cache is only a fallback.
// Files, uploads and the API are never cached.
const CACHE = 'garnatah-v22';
const SHELL = ['/drive', '/', '/style.css', '/drive.js', '/auth.js', '/manifest.webmanifest', '/icons/icon-192.png?v=21', '/logo.svg?v=21', '/offline.html'];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== location.origin) return;
  if (/^\/(api|s|verify|reset)\b/.test(url.pathname)) return;      // always live
  e.respondWith(
    fetch(e.request)
      .then((res) => {
        if (res.ok && SHELL.includes(url.pathname) && !url.search) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(e.request, copy)); }
        return res;
      })
      .catch(async () => (await caches.match(e.request)) || (e.request.mode === 'navigate' ? caches.match('/offline.html') : Response.error())),
  );
});
