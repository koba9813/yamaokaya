const CACHE_NAME = 'yamaokaya-is-doko-v5';
const ASSETS = [
  './',
  './index.html',
  './iphone.html',
  './iphone-guide.css',
  './style.css',
  './app.js',
  './manifest.json',
  './shops.json',
  './img/yamaokaya.png',
  './img/icon.png',
  './img/ios-install/step-01-share.svg',
  './img/ios-install/step-02-home-screen.svg',
  './img/ios-install/step-03-add.svg'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(ASSETS))
  );
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => {
      return Promise.all(
        keys.filter((key) => key !== CACHE_NAME).map((key) => caches.delete(key))
      );
    })
  );
  self.clients.claim();
});

self.addEventListener('fetch', (event) => {
  event.respondWith(
    caches.match(event.request).then((response) => {
      return response || fetch(event.request);
    })
  );
});
