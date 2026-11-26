/*
 * WM Calendar's service worker: an offline copy of the app's files, and the notifications'
 * buttons.
 *
 * Files come from the network first, so a new version shows up on the next load, and from the
 * cache when the network fails. The page lists what it loaded (wmcal.js, cacheLoadedFiles), since
 * the first visit runs before this worker does. oauth.html is never cached: its address carries a
 * sign-in code. Nothing here sees the calendar itself, which the page keeps in its own storage.
 *
 * A notification's buttons come back to the page as a message { type: 'wmcal-notice', id,
 * action }; with no tab open, a new one opens with ?notice=&action= and the page reads those.
 */
'use strict';

const CACHE = 'wm-calendar-v1';
const SHELL = [
    './',
    'index.html',
    'manifest.webmanifest',
    'config.js',
    'wmcal.js',
    'wmcalendar.js',
    'sql-wasm.js',
    'sql-wasm.wasm',
    'icon.svg',
    'icon-32.png',
    'icon-192.png',
    'icon-512.png',
];

self.addEventListener('install', (event) => {
    event.waitUntil(
        caches.open(CACHE)
            .then((cache) => Promise.all(SHELL.map((url) => cache.add(url).catch(() => {}))))
            .then(() => self.skipWaiting()),
    );
});

self.addEventListener('activate', (event) => {
    event.waitUntil(
        caches.keys()
            .then((keys) => Promise.all(keys.filter((k) => k.startsWith('wm-calendar-') && k !== CACHE).map((k) => caches.delete(k))))
            .then(() => self.clients.claim()),
    );
});

function cacheable(url) {
    return url.origin === self.location.origin && !url.search && !url.pathname.endsWith('/oauth.html');
}

async function networkFirst(request, url) {
    const cache = await caches.open(CACHE);
    try {
        const response = await fetch(request);
        if (response.ok && response.type === 'basic' && cacheable(url)) {
            cache.put(request, response.clone()).catch(() => {});
        }
        return response;
    } catch (error) {
        const navigation = request.mode === 'navigate';
        // A launch such as ./?subscribe=… is the app's page with parameters.
        const hit = await cache.match(request, { ignoreSearch: navigation });
        if (hit) return hit;
        if (navigation) {
            const shell = (await cache.match('./')) || (await cache.match('index.html'));
            if (shell) return shell;
        }
        throw error;
    }
}

self.addEventListener('fetch', (event) => {
    const request = event.request;
    if (request.method !== 'GET') return;
    const url = new URL(request.url);
    if (url.origin !== self.location.origin || url.pathname.endsWith('/oauth.html')) return;
    event.respondWith(networkFirst(request, url));
});

self.addEventListener('message', (event) => {
    const m = event.data || {};
    if (m.type !== 'cache' || !Array.isArray(m.urls)) return;
    event.waitUntil(caches.open(CACHE).then((cache) => Promise.all(m.urls.map((href) => {
        let url;
        try { url = new URL(href); } catch (e) { return null; }
        if (!cacheable(url)) return null;
        return cache.match(url.href).then((hit) => hit || cache.add(url.href)).catch(() => {});
    }))));
});

self.addEventListener('notificationclick', (event) => {
    const notification = event.notification;
    const id = (notification.data && notification.data.id) || notification.tag;
    const action = event.action || '';
    notification.close();
    event.waitUntil((async () => {
        const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
        if (windows.length) {
            // Every tab hears it; only the one that owns the calendar is running the app.
            for (const client of windows) client.postMessage({ type: 'wmcal-notice', id: id, action: action });
            // Chrome lists the most recently focused window first.
            try { await windows[0].focus(); } catch (e) { /* not allowed */ }
            return;
        }
        const target = new URL('./', self.registration.scope);
        target.searchParams.set('notice', id);
        if (action) target.searchParams.set('action', action);
        await self.clients.openWindow(target.href);
    })());
});
