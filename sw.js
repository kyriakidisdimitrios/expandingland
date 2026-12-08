/**
 * Service Worker for Expanding Land PWA
 * Strategy: Network-first with offline fallback
 * - Always tries network first (game needs live WebSocket via iframe)
 * - Caches the landing page for faster subsequent loads
 * - Works on both Android (TWA/PWA) and iOS (Add to Home Screen)
 */

var CACHE_NAME = 'expandingland-v2';
var LEGACY_OWNED_CACHES = ['expandingland-v1'];
var PUBLIC_SHELL_PATHS = new Set([
    '/',
    '/index.html',
    '/manifest.json',
    '/privacy.html',
    '/terms.html',
    '/robots.txt',
    '/opensearch.xml'
]);
var PRECACHE = [
    '/',
    '/index.html',
    '/manifest.json'
];

function isPublicCacheCandidate(request, origin) {
    if (!request || request.method !== 'GET') return false;
    try {
        var url = new URL(request.url);
        if (url.origin !== origin || url.search) return false;
        if (url.pathname.indexOf('/auth/') === 0) return false;
        return PUBLIC_SHELL_PATHS.has(url.pathname);
    } catch (_) {
        return false;
    }
}

/* Install — precache essential public shell assets */
self.addEventListener('install', function (e) {
    e.waitUntil(
        caches.open(CACHE_NAME).then(function (cache) {
            return cache.addAll(PRECACHE);
        }).then(function () {
            return self.skipWaiting();
        })
    );
});

/* Activate — clean only Expanding Land's own legacy caches and any stray auth entries */
self.addEventListener('activate', function (e) {
    e.waitUntil(
        caches.keys().then(function (names) {
            return Promise.all(
                names.filter(function (n) {
                    return n !== CACHE_NAME && (LEGACY_OWNED_CACHES.indexOf(n) !== -1 || n.indexOf('expandingland-v') === 0);
                }).map(function (n) { return caches.delete(n); })
            );
        }).then(function () {
            return caches.open(CACHE_NAME).then(function (cache) {
                return cache.keys().then(function (reqs) {
                    return Promise.all(reqs.filter(function (req) {
                        return !isPublicCacheCandidate(req, self.location.origin);
                    }).map(function (req) {
                        return cache.delete(req);
                    }));
                });
            }).catch(function () {});
        }).then(function () {
            return self.clients.claim();
        })
    );
});

/* Fetch — network-first strategy restricted to approved public shell routes */
self.addEventListener('fetch', function (e) {
    /* Never intercept OAuth/callback, cross-origin, non-GET, or query-bearing URLs */
    if (!isPublicCacheCandidate(e.request, self.location.origin)) return;

    e.respondWith(
        fetch(e.request).then(function (response) {
            var cc = (response && response.headers && response.headers.get('cache-control')) || '';
            if (response && response.ok && !/\bno-store\b/i.test(cc)) {
                var clone = response.clone();
                e.waitUntil(
                    caches.open(CACHE_NAME).then(function (cache) {
                        return cache.put(e.request, clone);
                    }).catch(function () { /* keep network response even if quota/cache write fails */ })
                );
            }
            return response;
        }).catch(function () {
            return caches.open(CACHE_NAME).then(function (cache) {
                return cache.match(e.request, { ignoreSearch: false }).then(function (cached) {
                    if (cached) return cached;
                    if (e.request.mode === 'navigate') {
                        return cache.match('/index.html').then(function (shell) {
                            return shell || Response.error();
                        });
                    }
                    return Response.error();
                });
            }).catch(function () {
                return Response.error();
            });
        })
    );
});
