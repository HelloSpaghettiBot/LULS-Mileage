const VERSION = 'luls-mileage-shell-v2';
self.addEventListener('install', event => event.waitUntil((async () => {
  const response = await fetch('/'); const html = await response.text();
  const assets = [...html.matchAll(/(?:src|href)="([^"]+)"/g)].map(m => m[1]).filter(path => path.startsWith('/assets/'));
  const cache = await caches.open(VERSION);
  await cache.addAll([...new Set(['/', '/icon.svg', '/icon-180.png', '/icon-192.png', '/icon-512.png', '/manifest.webmanifest', ...assets])]);
})()));
self.addEventListener('activate', event => event.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k.startsWith('luls-mileage-shell-') && k !== VERSION).map(k => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', event => {
  const u = new URL(event.request.url);
  if (u.origin !== self.location.origin || u.pathname.startsWith('/api/') || event.request.method !== 'GET') return;
  // Cache only the public shell and fingerprinted build assets, never account responses.
  if (event.request.mode === 'navigate') event.respondWith(fetch(event.request).then(response => {
    if(response.ok) { const copy = response.clone(); caches.open(VERSION).then(c => c.put('/', copy)); } return response;
  }).catch(() => caches.match('/', {ignoreVary: true})));
  else if (u.pathname.startsWith('/assets/') || ['/icon.svg', '/icon-180.png', '/icon-192.png', '/icon-512.png', '/manifest.webmanifest'].includes(u.pathname))
    // These allowlisted public assets are identical across Origin request headers.
    // Dev/staging servers may emit Vary: Origin even for same-origin modules.
    event.respondWith(caches.match(event.request, {ignoreVary: true}).then(cached => cached || fetch(event.request).then(response => {
      if (response.ok) {const copy = response.clone(); caches.open(VERSION).then(c => c.put(event.request, copy));} return response;
    })));
});
