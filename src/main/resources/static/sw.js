// sw.js - Service Worker Ultra-Acelerador + Modo Offline Linda Mamá Spa
const CACHE_NAME = 'spa-pwa-cache-v16';
const API_CACHE = 'spa-api-cache-v16';

const STATIC_ASSETS = [
  '/',
  '/admin',
  '/pos',
  '/catalogo',
  '/manifest.json',
  '/pwa-init.js',
  '/instant-loader.js',
  '/agenda-admin.js',
  '/offline-sync.js',
  '/spa-fondo.jpg',
  '/logo-spa.png',
  'https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/css/bootstrap.min.css',
  'https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/js/bootstrap.bundle.min.js',
  'https://cdn.jsdelivr.net/npm/bootstrap-icons@1.11.1/font/bootstrap-icons.css',
  'https://cdn.jsdelivr.net/npm/sweetalert2@11',
  'https://cdn.jsdelivr.net/npm/fullcalendar@6.1.11/index.global.min.js'
];

// 1. INSTALACIÓN (Pre-cacheo resiliente individual)
self.addEventListener('install', event => {
  event.waitUntil(
    caches.open(CACHE_NAME).then(cache => {
      return Promise.allSettled(
        STATIC_ASSETS.map(url =>
          cache.add(url).catch(err => {
            console.warn('[SW] No se pudo pre-cachear:', url, err);
          })
        )
      );
    })
  );
  self.skipWaiting();
});

// 2. ACTIVACIÓN (Limpieza de cachés anteriores)
self.addEventListener('activate', event => {
  const validCaches = [CACHE_NAME, API_CACHE];
  event.waitUntil(
    caches.keys().then(keys => {
      return Promise.all(
        keys.map(key => {
          if (!validCaches.includes(key)) {
            console.log('[SW] Borrando caché antigua:', key);
            return caches.delete(key);
          }
        })
      );
    })
  );
  self.clients.claim();
});

// 3. ESTRATEGIA DE RESPUESTA A PETICIONES (FETCH)
self.addEventListener('fetch', event => {
  // Los métodos de escritura (POST, PUT, DELETE) se gestionan en el cliente con offline-sync.js
  if (event.request.method !== 'GET') {
    return;
  }

  const url = new URL(event.request.url);

  // A. Peticiones GET a la API (/api/...): Network-First con fallback a API_CACHE
  if (url.pathname.startsWith('/api/')) {
    event.respondWith(
      fetch(event.request)
        .then(networkResponse => {
          if (networkResponse && networkResponse.status === 200) {
            const clone = networkResponse.clone();
            caches.open(API_CACHE).then(cache => cache.put(event.request, clone));
          }
          return networkResponse;
        })
        .catch(() => {
          return caches.match(event.request).then(cached => {
            if (cached) return cached;
            return new Response(JSON.stringify({ offline: true, error: 'Sin conexión y sin caché local' }), {
              status: 503,
              headers: { 'Content-Type': 'application/json' }
            });
          });
        })
    );
    return;
  }

  // B. Páginas HTML dinámicas (/admin, /pos, navegación): Network-First con fallback a caché
  if (
    event.request.mode === 'navigate' ||
    url.pathname.startsWith('/admin') ||
    url.pathname.startsWith('/pos')
  ) {
    event.respondWith(
      fetch(event.request)
        .then(networkResponse => {
          if (networkResponse && networkResponse.status === 200) {
            const clone = networkResponse.clone();
            caches.open(CACHE_NAME).then(cache => cache.put(event.request, clone));
          }
          return networkResponse;
        })
        .catch(() => {
          return caches.match(event.request).then(cached => {
            if (cached) return cached;
            return caches.match(url.pathname);
          });
        })
    );
    return;
  }

  // C. Recursos estáticos (imágenes, CSS, JS, fuentes, CDNs): Stale-While-Revalidate
  event.respondWith(
    caches.match(event.request).then(cachedResponse => {
      const fetchPromise = fetch(event.request)
        .then(networkResponse => {
          if (networkResponse && (networkResponse.status === 200 || networkResponse.type === 'opaque')) {
            const clone = networkResponse.clone();
            caches.open(CACHE_NAME).then(cache => cache.put(event.request, clone));
          }
          return networkResponse;
        })
        .catch(() => cachedResponse);

      return cachedResponse || fetchPromise;
    })
  );
});
