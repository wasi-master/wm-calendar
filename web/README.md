# WM Calendar on the web

The web app runs the shared screens (`:shared`) and the calendar core in a browser tab, on Kotlin/Wasm. This module is the shell around them:

| Part | Where |
|---|---|
| Entry point, time zone data, service worker registration | `src/wasmJsMain/kotlin/.../web/Main.kt` |
| `Host` for the browser: settings, secrets, files, notifications, sign-in, the proxy | `WebHost.kt` |
| `Sql` over sql.js | `SqlJsSql.kt` |
| The bridge to the page (`js()` calls) | `Interop.kt` |
| The browser side: storage, tabs, notifications, files, sign-in | `src/wasmJsMain/resources/wmcal.js` |
| The page, its manifest, the service worker, the sign-in return page | `index.html`, `manifest.webmanifest`, `sw.js`, `oauth.html` |
| Sign-in client ids for one copy of the app | `config.js` |
| sql.js copied next to the page | `webpack.config.d/sqljs.js` |
| A CORS proxy for calendar servers | `proxy/` |

## Run

```bash
./gradlew :web:wasmJsBrowserDevelopmentRun
```

This builds the app, starts webpack's development server and opens the app in a browser. Add `--continuous` to rebuild on every change.

## Build

```bash
./gradlew :web:wasmJsBrowserDistribution
```

The files land in `web/build/dist/wasmJs/productionExecutable/`: `index.html`, `wmcalendar.js` and the app's `.wasm` files, `sql-wasm.js` and `sql-wasm.wasm`, Compose's `skiko` files, the icons, `manifest.webmanifest`, `sw.js`, `oauth.html` and `config.js`.

## Deploy

The build is plain static files and needs no server code. Every path in it is relative, so the app runs from a site's root or from a folder; on Cloudflare Pages next to the existing site it could live at `wmcalendar.pages.dev/app/`. Copy the whole folder there.

The host has to:

- serve the site over `https://`, because service workers, Web Locks, the clipboard and WebCrypto exist only on secure pages (`http://localhost` counts as secure);
- send `.wasm` files as `application/wasm`, which Cloudflare Pages, GitHub Pages and Netlify already do;
- leave `sw.js` and `config.js` uncached, or cached briefly, so updates arrive.

To offer sign-in, put the client ids in `config.js` where the app is served, and register `<the app's address>/oauth.html` as the redirect address with Google and Microsoft. `config.js` explains which client types work.

## How it keeps the calendar

The calendar is one SQLite database, run in the tab's memory by sql.js. It is saved to the Origin Private File System, or to IndexedDB where the browser can't write files there, half a second after each change and again when the tab is hidden. Settings are in `localStorage` (keys behind `wmcal:`), and passwords and tokens are in IndexedDB, encrypted with a key the browser keeps and won't hand out.

One tab owns the calendar at a time, through a Web Lock. Another tab shows that the calendar is open elsewhere and offers to move it; the owner then saves and steps aside. `wmcal.js` describes the details.

## Limits

- Calendar servers that send no CORS headers (most CalDAV servers and `.ics` hosts) are reachable only through a proxy set in Settings, Sync. `proxy/` is one to deploy yourself; it sees passwords and events, so the app has no default proxy. The proxy renames `WWW-Authenticate` to `X-WWW-Authenticate`, and the CalDAV client has to read that name when it goes through the proxy.
- Reminders ring only while a tab with the app is open. Notification buttons need the service worker; without it a notification has no buttons.
- The calendar lives in this browser's storage for this site. Clearing the site's data deletes it, and a backup (Settings, Backup) is the way to move it. The app asks the browser to keep its storage (`navigator.storage.persist()`), and browsers may still clear it.
- Google sign-in needs a client that allows PKCE without a client secret (see `config.js`). Microsoft sign-in works with a single-page application registration.
- Sign-in opens a popup, so the browser must allow popups from the app.
- Reading text out of a picture for quick add isn't available in the browser.
- The app needs WebAssembly garbage collection: Chrome or Edge 119, Firefox 120, Safari 18.2 or later.
