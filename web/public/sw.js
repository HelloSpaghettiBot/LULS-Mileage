const ROOT = new URL(self.registration.scope).pathname;
const VERSION = 'luls-mileage-shell-v6-local-' + ROOT;
const asset = name => ROOT + name;
const publicFiles = ['icon.svg','icon-180.png','icon-192.png','icon-512.png','manifest.webmanifest','maps/route-map.html','maps/route-map.css','maps/route-map.js','maps/leaflet.js','maps/leaflet.css'].map(asset);
self.addEventListener('install', event => event.waitUntil((async () => {
  await self.skipWaiting();
  const response = await fetch(ROOT); const html = await response.text();
  const assets = [...html.matchAll(/(?:src|href)="([^"]+)"/g)].map(m => m[1]).filter(path => path.startsWith(asset('assets/')));
  const cache = await caches.open(VERSION); await cache.addAll([...new Set([ROOT,...publicFiles,...assets])]);
})()));
self.addEventListener('activate', event => event.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k.startsWith('luls-mileage-shell-') && k !== VERSION).map(k => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', event => {
  const u = new URL(event.request.url);
  if (u.origin !== self.location.origin || !u.pathname.startsWith(ROOT) || u.pathname.startsWith(asset('api/')) || event.request.method !== 'GET') return;
  if (publicFiles.includes(u.pathname)) event.respondWith(caches.match(event.request,{ignoreVary:true}).then(cached=>cached||fetch(event.request)));
  else if (event.request.mode === 'navigate') event.respondWith(fetch(event.request).then(response => {
    if(response.ok) { const copy=response.clone(); caches.open(VERSION).then(c=>c.put(ROOT,copy)); } return response;
  }).catch(()=>caches.match(ROOT,{ignoreVary:true})));
  else if(u.pathname.startsWith(asset('assets/')) || publicFiles.includes(u.pathname))
    event.respondWith(caches.match(event.request,{ignoreVary:true}).then(cached=>cached||fetch(event.request).then(response=>{
      if(response.ok){const copy=response.clone();caches.open(VERSION).then(c=>c.put(event.request,copy));}return response;
    })));
});
