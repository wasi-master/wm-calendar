/*
 * The browser side of WM Calendar's web shell. The Kotlin side (WebHost.kt, SqlJsSql.kt) calls
 * these functions through the global `wmcal`; everything that needs promises, events or the
 * browser's storage lives here, in plain JavaScript, so the Kotlin side stays a thin layer.
 *
 * Storage. The calendar is one SQLite database, run in memory by sql.js. Its bytes are kept in
 * the Origin Private File System where the browser can write files there, otherwise in
 * IndexedDB (the choice is remembered, so a browser that gains OPFS keeps reading its IndexedDB
 * copy). After each committed write the database is exported and saved, 500 ms after the last
 * change and at most 3 s after the first, and again when the page is hidden or closed.
 *
 * Tabs. A database in memory cannot be shared, so one tab at a time owns the calendar. The tab
 * that holds the Web Lock "wm-calendar-writer" runs the app; it keeps the lock until it closes.
 * Any other tab waits in the lock's queue and says that the calendar is open elsewhere, with a
 * button that asks the owner (over a BroadcastChannel) to save and step aside: the owner saves,
 * then reloads, which lets the lock go to the tab in the queue and puts the old owner in the
 * queue behind it. Closing the owner's tab hands the calendar to the next waiting tab the same
 * way. The new owner reads the bytes the old one saved, so nothing is written by two tabs.
 *
 * Browsers without Web Locks (they are rare now) run the app in every tab. Each tab announces its
 * saves on the BroadcastChannel, and the others reload the database from storage and tell the app
 * (externalChanges), unless they have unsaved changes of their own: then the later save wins.
 *
 * Secrets (passwords, sign-in tokens) are kept in IndexedDB, encrypted with AES-GCM under a key
 * the page generated as non-extractable: script can use it but never read it, and it never leaves
 * this browser's storage for the site.
 */
(function () {
    'use strict';

    const wmcal = {};
    globalThis.wmcal = wmcal;

    const CHANNEL = 'wm-calendar';
    const OAUTH_CHANNEL = 'wm-calendar-oauth';
    const LOCK = 'wm-calendar-writer';
    const IDB_NAME = 'wm-calendar';
    const DB_FILE = 'calendar.db';
    const STORE_CHOICE = 'wmcal-db-store';
    const tabId = Math.random().toString(36).slice(2) + Date.now().toString(36);
    // The address the page was opened at, before readLaunchParams tidies it.
    const launchHref = location.href;

    // ---- The loading screen ----

    let booted = false;

    function bootStatus(text, buttonLabel, onButton) {
        const status = document.getElementById('boot-status');
        const button = document.getElementById('boot-action');
        if (status) status.textContent = text;
        if (button) {
            if (buttonLabel) {
                button.textContent = buttonLabel;
                button.onclick = onButton;
                button.hidden = false;
            } else {
                button.hidden = true;
                button.onclick = null;
            }
        }
    }

    function bootMode(mode) {
        const boot = document.getElementById('boot');
        if (!boot) return;
        boot.classList.remove('waiting', 'failed');
        if (mode) boot.classList.add(mode);
    }

    /** Called once Compose is drawing: fades the loading screen out. */
    wmcal.booted = function () {
        booted = true;
        const boot = document.getElementById('boot');
        if (boot) {
            requestAnimationFrame(() => requestAnimationFrame(() => {
                boot.classList.add('done');
                setTimeout(() => boot.remove(), 400);
            }));
        }
        setTimeout(cacheLoadedFiles, 3000);
    };

    /** Called when the app could not start. */
    wmcal.bootFailed = function (message) {
        bootMode('failed');
        bootStatus('WM Calendar could not start: ' + message, 'Reload', () => location.reload());
    };

    // An error before the app draws is most often a browser without WebAssembly garbage
    // collection (Kotlin/Wasm needs it: Chrome and Edge 119, Firefox 120, Safari 18.2 or later).
    function earlyError(reason) {
        if (booted) return;
        const text = reason && reason.message ? reason.message : String(reason);
        console.error('WM Calendar:', reason);
        bootMode('failed');
        bootStatus('WM Calendar could not start (' + text + '). It needs a recent Chrome, Edge, Firefox or Safari.', 'Reload', () => location.reload());
    }
    window.addEventListener('error', (e) => earlyError(e.error || e.message));
    window.addEventListener('unhandledrejection', (e) => earlyError(e.reason));

    // ---- Messages to the Kotlin side ----

    // Handlers come from WebHost (setHandlers); what arrives before them waits here.
    let handlers = null;
    let queue = [];

    function emit(kind, ...args) {
        if (handlers && handlers[kind]) {
            try { handlers[kind](...args); } catch (e) { console.error('WM Calendar:', e); }
        } else {
            queue.push([kind, args]);
        }
    }

    /** notice(id, button), subscribe(url), quickAdd(text), file(name, type, latin1), external(). */
    wmcal.setHandlers = function (h) {
        handlers = h;
        const waiting = queue;
        queue = [];
        for (const [kind, args] of waiting) emit(kind, ...args);
        readLaunchParams(location.href, true);
    };

    // ---- Bytes between JavaScript and Kotlin ----
    // As a string with one character per byte: Kotlin/Wasm copies strings across in one go, where
    // a typed array would cross one element at a time.

    function toLatin1(bytes) {
        const parts = [];
        const step = 0x8000;
        for (let i = 0; i < bytes.length; i += step) {
            parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + step)));
        }
        return parts.join('');
    }

    function fromLatin1(text) {
        const bytes = new Uint8Array(text.length);
        for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i) & 0xff;
        return bytes;
    }

    // ---- IndexedDB ----

    let idbPromise = null;

    function idb() {
        if (!idbPromise) {
            idbPromise = new Promise((resolve, reject) => {
                const open = indexedDB.open(IDB_NAME, 1);
                open.onupgradeneeded = () => {
                    const d = open.result;
                    for (const name of ['files', 'secrets', 'keys']) {
                        if (!d.objectStoreNames.contains(name)) d.createObjectStore(name);
                    }
                };
                open.onsuccess = () => resolve(open.result);
                open.onerror = () => reject(open.error);
                open.onblocked = () => reject(new Error('the browser\'s storage is busy in another tab'));
            });
            idbPromise.catch(() => { idbPromise = null; });
        }
        return idbPromise;
    }

    function idbGet(store, key) {
        return idb().then((d) => new Promise((resolve, reject) => {
            const request = d.transaction(store, 'readonly').objectStore(store).get(key);
            request.onsuccess = () => resolve(request.result);
            request.onerror = () => reject(request.error);
        }));
    }

    function idbWrite(store, change) {
        return idb().then((d) => new Promise((resolve, reject) => {
            const t = d.transaction(store, 'readwrite', { durability: 'strict' });
            change(t.objectStore(store));
            t.oncomplete = () => resolve();
            t.onerror = () => reject(t.error);
            t.onabort = () => reject(t.error || new Error('storage write aborted'));
        }));
    }

    const idbPut = (store, key, value) => idbWrite(store, (s) => s.put(value, key));
    const idbDelete = (store, key) => idbWrite(store, (s) => s.delete(key));

    // ---- The database file: OPFS or IndexedDB ----

    function opfsUsable() {
        return !!(navigator.storage && navigator.storage.getDirectory &&
            self.FileSystemFileHandle && FileSystemFileHandle.prototype.createWritable);
    }

    function storeChoice() {
        let choice = null;
        try { choice = localStorage.getItem(STORE_CHOICE); } catch (e) { /* storage blocked */ }
        if (choice === 'opfs' && !opfsUsable()) choice = 'idb';
        return choice || (opfsUsable() ? 'opfs' : 'idb');
    }

    async function opfsHandle(create) {
        const dir = await navigator.storage.getDirectory();
        return dir.getFileHandle(DB_FILE, { create: create });
    }

    async function opfsRead() {
        let handle;
        try {
            handle = await opfsHandle(false);
        } catch (e) {
            if (e && e.name === 'NotFoundError') return null;
            throw e;
        }
        const file = await handle.getFile();
        return file.size ? new Uint8Array(await file.arrayBuffer()) : null;
    }

    async function opfsWrite(bytes) {
        const handle = await opfsHandle(true);
        // A writable writes to a side file and replaces the real one on close, so a save cut
        // short leaves the last whole copy in place.
        const writable = await handle.createWritable();
        try {
            await writable.write(bytes);
            await writable.close();
        } catch (e) {
            try { await writable.abort(); } catch (ignored) { /* already closed */ }
            throw e;
        }
    }

    async function readFile() {
        if (storeChoice() === 'opfs') {
            const bytes = await opfsRead();
            if (bytes) return bytes;
        }
        const kept = await idbGet('files', DB_FILE);
        return kept ? new Uint8Array(kept) : null;
    }

    async function writeFile(bytes) {
        const choice = storeChoice();
        if (choice === 'opfs') {
            await opfsWrite(bytes);
        } else {
            // A view over a larger buffer would store the whole buffer.
            const exact = bytes.byteLength === bytes.buffer.byteLength ? bytes : bytes.slice();
            await idbPut('files', DB_FILE, exact);
        }
        try { localStorage.setItem(STORE_CHOICE, choice); } catch (e) { /* storage blocked */ }
    }

    // ---- Tabs ----

    const channel = ('BroadcastChannel' in self) ? new BroadcastChannel(CHANNEL) : null;
    // 'writer': this tab holds the lock. 'shared': no Web Locks, every tab writes. null: waiting.
    let role = null;
    let handingOver = false;

    function post(message) {
        if (!channel) return;
        try { channel.postMessage(message); } catch (e) { /* channel closed */ }
    }

    if (channel) {
        channel.onmessage = (event) => {
            const m = event.data || {};
            if (m.from === tabId) return;
            if (m.type === 'claim' && role === 'writer') handOver();
            else if (m.type === 'saved' && role === 'shared') reloadFromStorage();
        };
    }

    async function handOver() {
        if (handingOver) return;
        handingOver = true;
        try { await flush(); } catch (e) { console.error('WM Calendar: saving before handing over failed', e); }
        location.reload();
    }

    function showWaiting() {
        bootMode('waiting');
        bootStatus('WM Calendar is open in another tab.', 'Use it here', () => {
            post({ type: 'claim', from: tabId });
            bootStatus('Moving your calendar to this tab');
        });
    }

    function claimWriter() {
        if (!(navigator.locks && navigator.locks.request)) {
            role = 'shared';
            return Promise.resolve();
        }
        return new Promise((resolve, reject) => {
            // The lock is held until this promise settles, which is never: until the tab closes.
            const hold = () => {
                role = 'writer';
                resolve();
                return new Promise(() => {});
            };
            navigator.locks.request(LOCK, { ifAvailable: true }, (lock) => {
                if (lock) return hold();
                showWaiting();
                navigator.locks.request(LOCK, () => {
                    bootMode(null);
                    bootStatus('Opening your calendar');
                    return hold();
                }).catch(reject);
                return undefined;
            }).catch(reject);
        });
    }

    // ---- sql.js ----

    let SQL = null;
    let db = null;
    let opening = null;

    function loadSqlJs() {
        if (typeof initSqlJs !== 'function') return Promise.reject(new Error('sql-wasm.js did not load'));
        return initSqlJs({ locateFile: (file) => new URL(file, document.baseURI).href });
    }

    async function openDatabase(bytes) {
        if (!bytes) return new SQL.Database();
        let candidate = null;
        try {
            candidate = new SQL.Database(bytes);
            candidate.exec('PRAGMA schema_version');
            return candidate;
        } catch (e) {
            // Not a database any more. Keep the bytes aside rather than lose them, and start over.
            console.error('WM Calendar: the saved calendar could not be read; kept as a copy', e);
            if (candidate) try { candidate.close(); } catch (ignored) { /* never opened */ }
            await idbPut('files', DB_FILE + '.unreadable-' + Date.now(), bytes.slice()).catch(() => {});
            return new SQL.Database();
        }
    }

    /** Waits to own the calendar, starts sql.js and opens the saved database. */
    wmcal.openDb = function () {
        if (!opening) {
            opening = (async () => {
                bootStatus('Opening your calendar');
                await claimWriter();
                SQL = await loadSqlJs();
                db = await openDatabase(await readFile());
                if (navigator.storage && navigator.storage.persist) {
                    // Asks the browser not to clear the site's storage when space runs low.
                    navigator.storage.persist().catch(() => {});
                }
            })();
        }
        return opening;
    };

    const BIG = { useBigInt: true };
    const MAX_SAFE = BigInt(Number.MAX_SAFE_INTEGER);
    const MIN_SAFE = -MAX_SAFE;

    // Integers come back as BigInt (useBigInt), so none loses precision on the way; those a JS
    // number holds exactly go on as numbers, the rest as their digits.
    function cell(value) {
        if (typeof value === 'bigint') return (value >= MIN_SAFE && value <= MAX_SAFE) ? Number(value) : value.toString();
        return value;
    }

    function run(sql, args, collect) {
        if (!db) throw new Error('the database is not open');
        const statement = db.prepare(sql);
        try {
            if (args && args.length) statement.bind(args);
            const rows = collect ? [] : null;
            while (statement.step()) {
                if (rows) rows.push(statement.get(null, BIG).map(cell));
            }
            return rows;
        } finally {
            statement.free();
        }
    }

    function errorText(e) {
        return e && e.message ? e.message : String(e);
    }

    /** Runs one statement. Null, or the error's text. */
    wmcal.sqlExec = function (sql, args) {
        try {
            run(sql, args, false);
            return null;
        } catch (e) {
            return errorText(e);
        }
    };

    /** Runs an INSERT: { id: the new row id as text } or { err }. */
    wmcal.sqlInsert = function (sql, args) {
        try {
            run(sql, args, false);
            const rows = run('SELECT last_insert_rowid()', null, true);
            return { id: String(rows[0][0]) };
        } catch (e) {
            return { err: errorText(e) };
        }
    };

    /** Runs a query: { rows: [[cell, ...], ...] } or { err }. */
    wmcal.sqlQuery = function (sql, args) {
        try {
            return { rows: run(sql, args, true) };
        } catch (e) {
            return { err: errorText(e) };
        }
    };

    // ---- Saving ----

    let dirty = false;
    let firstDirty = 0;
    let saveTimer = 0;
    let chain = Promise.resolve();

    /** A write was committed: save soon. */
    wmcal.dbChanged = function () {
        dirty = true;
        const now = Date.now();
        if (!firstDirty) firstDirty = now;
        clearTimeout(saveTimer);
        saveTimer = setTimeout(flush, Math.max(0, Math.min(500, 3000 - (now - firstDirty))));
    };

    function flush() {
        clearTimeout(saveTimer);
        saveTimer = 0;
        chain = chain.then(saveNow, saveNow);
        return chain;
    }

    async function saveNow() {
        if (!dirty || !db || (role !== 'writer' && role !== 'shared')) return;
        dirty = false;
        firstDirty = 0;
        // Sql calls are synchronous and the page has one thread, so no transaction is open here.
        const bytes = db.export();
        try {
            await writeFile(bytes);
            post({ type: 'saved', from: tabId });
        } catch (e) {
            console.error('WM Calendar: saving the calendar failed; trying again shortly', e);
            dirty = true;
            if (!firstDirty) firstDirty = Date.now();
            clearTimeout(saveTimer);
            saveTimer = setTimeout(flush, 10000);
        }
    }

    // A page being hidden may never come back (a phone closes it, the person closes the tab).
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'hidden' && dirty) flush();
    });
    window.addEventListener('pagehide', () => {
        if (dirty) flush();
    });

    async function reloadFromStorage() {
        if (!SQL || !db || dirty) return;
        let next;
        try {
            const bytes = await readFile();
            if (!bytes || dirty) return;
            next = new SQL.Database(bytes);
            next.exec('PRAGMA schema_version');
        } catch (e) {
            console.error('WM Calendar: reading another tab\'s save failed', e);
            if (next) try { next.close(); } catch (ignored) { /* never opened */ }
            return;
        }
        // A write may have come in while the file was read; then this tab's copy wins.
        if (dirty) {
            next.close();
            return;
        }
        const old = db;
        db = next;
        try { old.close(); } catch (e) { /* already closed */ }
        emit('external');
    }

    // ---- Secrets ----

    let keyPromise = null;

    function secretKey() {
        if (!keyPromise) {
            keyPromise = (async () => {
                if (!(self.crypto && crypto.subtle)) throw new Error('secrets need the app on an https:// address');
                let key = await idbGet('keys', 'secrets');
                if (!key) {
                    key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
                    await idbPut('keys', 'secrets', key);
                }
                return key;
            })();
            keyPromise.catch(() => { keyPromise = null; });
        }
        return keyPromise;
    }

    const utf8 = new TextEncoder();

    /** The secret kept under name, or null. */
    wmcal.secretGet = async function (name) {
        try {
            const kept = await idbGet('secrets', name);
            if (!kept) return null;
            const key = await secretKey();
            // The name is bound in as associated data, so a record cannot be passed off as another.
            const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: kept.iv, additionalData: utf8.encode(name) }, key, kept.data);
            return new TextDecoder().decode(plain);
        } catch (e) {
            console.error('WM Calendar: a secret could not be read', e);
            return null;
        }
    };

    /** Keeps value under name; null deletes it. */
    wmcal.secretPut = async function (name, value) {
        if (value == null) {
            await idbDelete('secrets', name);
            return null;
        }
        const key = await secretKey();
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv, additionalData: utf8.encode(name) }, key, utf8.encode(value));
        await idbPut('secrets', name, { iv: iv, data: new Uint8Array(data) });
        return null;
    };

    // ---- Files ----

    async function readPicked(file) {
        return { name: file.name, type: file.type || '', data: toLatin1(new Uint8Array(await file.arrayBuffer())) };
    }

    /** Lets the person pick files: [{ name, type, data }], empty when they cancel. */
    wmcal.openFiles = function (accept, multiple) {
        return new Promise((resolve) => {
            const input = document.createElement('input');
            input.type = 'file';
            if (accept) input.accept = accept;
            input.multiple = !!multiple;
            input.style.display = 'none';
            let done = false;
            const finish = async (files) => {
                if (done) return;
                done = true;
                window.removeEventListener('focus', onFocus);
                input.remove();
                try {
                    resolve(await Promise.all(files.map(readPicked)));
                } catch (e) {
                    console.error('WM Calendar: a file could not be read', e);
                    resolve([]);
                }
            };
            input.addEventListener('change', () => finish(Array.from(input.files || [])));
            input.addEventListener('cancel', () => finish([]));
            // Browsers that send no cancel event for a file picker: the page gets the focus back
            // when the picker closes, and a pick would have come in by then.
            const onFocus = () => setTimeout(() => {
                if (!done && !(input.files && input.files.length)) finish([]);
            }, 2000);
            window.addEventListener('focus', onFocus);
            document.body.appendChild(input);
            input.click();
        });
    };

    /** Offers bytes (as latin1 text) as a download. */
    wmcal.saveFile = function (name, type, data) {
        try {
            const blob = new Blob([fromLatin1(data)], { type: type || 'application/octet-stream' });
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = name;
            a.style.display = 'none';
            document.body.appendChild(a);
            a.click();
            a.remove();
            setTimeout(() => URL.revokeObjectURL(url), 60000);
            return Promise.resolve(true);
        } catch (e) {
            console.error('WM Calendar: the download failed', e);
            return Promise.resolve(false);
        }
    };

    wmcal.openUrl = function (url) {
        window.open(url, '_blank', 'noopener,noreferrer');
    };

    wmcal.copyText = function (text) {
        const fallback = () => {
            const area = document.createElement('textarea');
            area.value = text;
            area.setAttribute('readonly', '');
            area.style.position = 'fixed';
            area.style.opacity = '0';
            document.body.appendChild(area);
            area.select();
            try { document.execCommand('copy'); } catch (e) { /* nothing more to try */ }
            area.remove();
        };
        if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).catch(fallback);
        else fallback();
    };

    // ---- Notifications ----

    // Shown without a service worker, by id, so they can be closed again.
    const pageNotices = new Map();

    wmcal.requestNotifications = async function () {
        if (!('Notification' in self)) return false;
        if (Notification.permission === 'granted') return true;
        if (Notification.permission === 'denied') return false;
        try {
            return (await Notification.requestPermission()) === 'granted';
        } catch (e) {
            return false;
        }
    };

    function registration() {
        if (!('serviceWorker' in navigator)) return Promise.resolve(null);
        return navigator.serviceWorker.getRegistration().then((r) => (r && r.active ? r : null)).catch(() => null);
    }

    /** Shows or replaces the notification with this id; actions: [{ action, title }]. */
    wmcal.notify = function (id, title, body, actions, urgent, silent) {
        if (!('Notification' in self) || Notification.permission !== 'granted') return;
        const base = { body: body, tag: id, data: { id: id }, requireInteraction: !!urgent, silent: !!silent, icon: 'icon-192.png' };
        // Without renotify a replaced notification arrives quietly; a silent one should anyway.
        if (!silent) base.renotify = true;
        registration().then((reg) => {
            if (reg) {
                const max = typeof Notification.maxActions === 'number' ? Notification.maxActions : 2;
                return reg.showNotification(title, Object.assign({ actions: actions.slice(0, max) }, base));
            }
            throw new Error('no service worker');
        }).catch(() => {
            // A page notification has no buttons; pressing it opens the event.
            try {
                const old = pageNotices.get(id);
                if (old) old.close();
                const options = Object.assign({}, base);
                delete options.data;
                const n = new Notification(title, options);
                n.onclick = () => {
                    try { window.focus(); } catch (e) { /* not allowed */ }
                    n.close();
                    emit('notice', id, '');
                };
                n.onclose = () => { if (pageNotices.get(id) === n) pageNotices.delete(id); };
                pageNotices.set(id, n);
            } catch (e) {
                console.error('WM Calendar: the notification could not be shown', e);
            }
        });
    };

    wmcal.cancelNotice = function (id) {
        const n = pageNotices.get(id);
        if (n) {
            pageNotices.delete(id);
            n.close();
        }
        registration().then((reg) => {
            if (!reg) return;
            return reg.getNotifications({ tag: id }).then((list) => list.forEach((each) => each.close()));
        }).catch(() => {});
    };

    // ---- Service worker ----

    wmcal.registerServiceWorker = function () {
        if (!('serviceWorker' in navigator)) return;
        navigator.serviceWorker.register('sw.js', { scope: './' }).catch((e) => console.warn('WM Calendar: no service worker, so no offline copy', e));
    };

    if ('serviceWorker' in navigator) {
        // A notification or one of its buttons pressed (sw.js, notificationclick).
        navigator.serviceWorker.addEventListener('message', (event) => {
            const m = event.data || {};
            // Every tab hears it; a tab waiting for the calendar is not the one showing reminders.
            if (role === null) return;
            if (m.type === 'wmcal-notice' && m.id) emit('notice', String(m.id), m.action ? String(m.action) : '');
        });
        // Messages added with addEventListener wait for this.
        navigator.serviceWorker.startMessages();
    }

    // The first visit loads the app before the service worker runs, so the worker never saw
    // the app's files: hand it the list of what loaded, for the offline copy.
    function cacheLoadedFiles() {
        if (!('serviceWorker' in navigator) || !self.performance || !performance.getEntriesByType) return;
        const urls = performance.getEntriesByType('resource')
            .map((entry) => entry.name)
            .filter((url) => url.startsWith(location.origin + '/') && url.indexOf('?') < 0 && url.indexOf('oauth.html') < 0);
        navigator.serviceWorker.ready.then((reg) => {
            if (reg.active) reg.active.postMessage({ type: 'cache', urls: urls });
        }).catch(() => {});
    }

    // ---- Sign-in ----

    /** <origin><the app's folder>oauth.html */
    wmcal.oauthRedirectUri = function () {
        return location.origin + location.pathname.replace(/[^/]*$/, '') + 'oauth.html';
    };

    /**
     * Opens the authorization page in a popup and waits for oauth.html to send back the address
     * the service redirected to. Null when the popup was blocked or closed, or after 5 minutes.
     *
     * oauth.html answers both to window.opener and on a BroadcastChannel: Google's and
     * Microsoft's sign-in pages send Cross-Origin-Opener-Policy headers, which can cut the popup
     * off from this page, and then window.opener is null over there and popup.closed reads true
     * here although the popup is still open. So popup.closed alone does not mean the person gave
     * up: it counts only once this page has the focus back as well, which is what closing the
     * popup does.
     */
    wmcal.oauthAwait = function (authorizationUrl) {
        return new Promise((resolve) => {
            const redirect = wmcal.oauthRedirectUri();
            const popup = window.open(authorizationUrl, 'wmcal-oauth', 'popup=yes,width=520,height=700');
            if (!popup) {
                resolve(null);
                return;
            }
            const bc = ('BroadcastChannel' in self) ? new BroadcastChannel(OAUTH_CHANNEL) : null;
            let done = false;
            let closedSince = 0;
            const finish = (url) => {
                if (done) return;
                done = true;
                clearInterval(poll);
                clearTimeout(timeout);
                window.removeEventListener('message', onMessage);
                if (bc) bc.close();
                try { popup.close(); } catch (e) { /* cut off or gone */ }
                resolve(url);
            };
            const accept = (data) => {
                if (data && data.type === 'wmcal-oauth' && typeof data.url === 'string' && data.url.startsWith(redirect)) finish(data.url);
            };
            const onMessage = (event) => {
                if (event.origin !== location.origin) return;
                accept(event.data);
            };
            window.addEventListener('message', onMessage);
            if (bc) bc.onmessage = (event) => accept(event.data);
            const poll = setInterval(() => {
                let closed = false;
                try { closed = popup.closed; } catch (e) { /* cut off */ }
                if (!closed || !document.hasFocus()) {
                    closedSince = 0;
                    return;
                }
                if (!closedSince) closedSince = Date.now();
                else if (Date.now() - closedSince > 1500) finish(null);
            }, 500);
            const timeout = setTimeout(() => finish(null), 5 * 60 * 1000);
        });
    };

    /** A value from config.js, or ''. */
    wmcal.config = function (key) {
        const c = globalThis.WMCAL_CONFIG;
        const v = c && c[key];
        return v ? String(v) : '';
    };

    // ---- What the app was opened with ----

    // webcal://…, web+webcal:https://…, web+webcal://… or a plain https address.
    function calendarAddress(value) {
        let s = value.trim();
        if (/^web\+webcal:/i.test(s)) s = s.slice('web+webcal:'.length);
        if (s.startsWith('//')) s = 'webcal:' + s;
        return s;
    }

    // From the share target (manifest.webmanifest): a calendar link subscribes, anything else
    // goes to quick add.
    function shared(title, text, link) {
        const found = link || ((text || '').match(/(webcals?|https?):\/\/\S+/i) || [])[0];
        if (found && (/^webcals?:/i.test(found) || /\.ics([?#]|$)/i.test(found))) {
            emit('subscribe', calendarAddress(found));
            return;
        }
        const parts = [];
        if (title) parts.push(title);
        if (text && text !== title) parts.push(text);
        if (link && !(text || '').includes(link)) parts.push(link);
        if (parts.length) emit('quickAdd', parts.join(' '));
    }

    // ?subscribe= (and the webcal protocol handler), ?add= (quick add), ?title=&text=&url= (the
    // share target), ?notice=&action= (a notification pressed while no tab was open).
    function readLaunchParams(href, tidy) {
        let url;
        try { url = new URL(href); } catch (e) { return; }
        const p = url.searchParams;
        let used = false;
        const take = (key) => {
            const v = p.get(key);
            if (v !== null) {
                p.delete(key);
                used = true;
            }
            return v;
        };
        const subscribe = take('subscribe');
        if (subscribe) emit('subscribe', calendarAddress(subscribe));
        const add = take('add');
        if (add) emit('quickAdd', add);
        const title = take('title');
        const text = take('text');
        const link = take('url');
        if (title || text || link) shared(title, text, link);
        const notice = take('notice');
        const action = take('action');
        if (notice) emit('notice', notice, action || '');
        if (used && tidy) {
            const rest = p.toString();
            history.replaceState(history.state, '', url.pathname + (rest ? '?' + rest : '') + url.hash);
        }
    }

    // File handling, and launches into a window that is already open (launch_handler
    // focus-existing): the file, protocol and share launches arrive here instead of as a new page.
    if ('launchQueue' in self && self.launchQueue && launchQueue.setConsumer) {
        launchQueue.setConsumer(async (params) => {
            if (params.targetURL && params.targetURL !== launchHref) readLaunchParams(params.targetURL, false);
            for (const handle of (params.files || [])) {
                try {
                    const file = await handle.getFile();
                    emit('file', file.name, file.type || '', toLatin1(new Uint8Array(await file.arrayBuffer())));
                } catch (e) {
                    console.error('WM Calendar: an opened file could not be read', e);
                }
            }
        });
    }
})();
