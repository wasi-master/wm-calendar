# WM Calendar off the phone

WM Calendar runs in three more places besides Android: a desktop app (macOS, Windows, Linux), a web app, and a terminal app. All of them run the same calendar core as the phone: the same recurrence rules, store, undo journal, quick-add reader and sync. Only the screens differ.

| App | Built with | Where the calendar is kept |
|---|---|---|
| Android | Jetpack Compose (`:app`) | The phone's SQLite |
| Desktop | Compose Multiplatform on the JVM (`:desktop`, screens in `:shared`) | SQLite file in the app's data folder |
| Web | Compose Multiplatform on Kotlin/Wasm (`:web`, screens in `:shared`) | sql.js (SQLite in WebAssembly), saved to the browser's storage |
| Terminal | Rust and ratatui (`tui/`) over the core built as a C library (`:native`) | The desktop's SQLite file, so both apps show one calendar |

## Modules

| Path | What it holds | Targets |
|---|---|---|
| `vendor/wm-suite/calendar-core` | Recurrence, RRULE codec, alternate calendars, plus `wmsuite.time` (java.time's words over kotlinx-datetime) and `wmsuite.platform` (randomness, Unicode, locale names) | jvm, wasmJs, macOS, Linux |
| `vendor/wm-suite/when` | The quick-add sentence reader | same |
| `vendor/wm-suite/ai` | Chat with a language model; Ktor transport in common code, OkHttp on the JVM | same |
| `engine/`, `data/`, `sync/` | The calendar's model and rules, the store, and every sync source | same |
| `sqlite/` | `Sql` over androidx.sqlite's bundled SQLite, for the desktop and the terminal | jvm, macOS, Linux |
| `shared/` | Every screen, the theme and the grids in Compose Multiplatform, the services (sync schedule, reminders), and `Host`, the one seam to the platform | jvm ("desktop"), wasmJs |
| `desktop/` | The desktop shell: window, tray, notifications, file dialogs, loopback sign-in, secrets in the OS keychain, packaging | jvm |
| `web/` | The web shell: sql.js storage, notifications, sign-in by redirect, a service worker, and `web/proxy/`, a self-hosted CORS proxy for calendar servers | wasmJs |
| `native/` | The core as a static C library with a JSON API (`native/API.md`) | macOS, Linux |
| `tui/` | The terminal app (Rust, ratatui), linking `:native` | macOS, Linux |

The Android modules (`platform`, `prefs`, `reminders`, `ui/*`, `app`) use the JVM build of the core modules.

## Building

The off-phone modules are part of the build by default. `-Pwm.kmp.targets=jvm` builds the phone alone and leaves every other target out, so no Node, npm or Kotlin/Native toolchain is fetched; the F-Droid recipe passes it.

```bash
./gradlew :desktop:run
```

```bash
./gradlew :desktop:packageDistributionForCurrentOS
```

```bash
./gradlew :web:wasmJsBrowserDistribution
```

```bash
./gradlew :native:linkReleaseStaticMacosArm64
```

```bash
cd tui && cargo build --release
```

`tui/build.rs` looks for the static library under `native/build/bin/<target>/releaseStatic/`, or wherever `WMCAL_CORE_LIB` points.

## Rules the shared code follows

Time:

- Types come from kotlinx-datetime and kotlin.time: `LocalDate`, `LocalDateTime`, `LocalTime`, `DayOfWeek`, `Month` and `YearMonth` from `kotlinx.datetime`; `Instant`, `Duration` and `Clock` from `kotlin.time`. `TimeZone` stands in for both `ZoneId` and `ZoneOffset`, and `ZoneOffset.UTC` becomes `TimeZone.UTC`.
- `com.wasimaster.wmsuite.time` carries java.time's method names (`plusDays`, `withDayOfMonth`, `nextOrSame`, `Duration.ofMinutes`, `toEpochMilli`, `ZonedDateTime.of` and the rest) with java.time's behaviour, so ported code reads as it did. Each module keeps its own extra helpers `internal`.
- A wall time in a gap moves on by the gap, and one in an overlap takes the earlier offset, as in java.time.

Platform:

- `IoDispatcher` and `ReentrantLock` (`engine.platform`) replace `Dispatchers.IO` and `synchronized`.
- `secureRandomBytes`, `nfd`, `randomUuid` and the names of months and days come from `wmsuite.platform`.
- The network is suspending everywhere (`Http.get`, `DavHttp.request`), because a browser has no blocking calls. The phone keeps OkHttp; everything else uses Ktor.
- XML for CalDAV is read by a small parser in common code, not javax.xml.

## Data on the desktop and in the terminal

Both apps keep their files in one folder:

| System | Folder |
|---|---|
| macOS | `~/Library/Application Support/WM Calendar/` |
| Linux | `$XDG_DATA_HOME/wm-calendar/` (`~/.local/share/wm-calendar/`) |
| Windows | `%APPDATA%\WM Calendar\` |

- `calendar.db`: the store, in WAL mode with a busy timeout, so both apps can have it open. Each app watches `PRAGMA data_version` and reloads when the other one writes.
- `settings.json`: the settings, as a flat map from key to text, with the phone's key names.
- Secrets are kept in the macOS Keychain (service `WM Calendar`), in the Secret Service on Linux (`secret-tool`, attribute `app` = `wm-calendar`), and in a DPAPI-encrypted file on Windows. Where none of these exists, they go in `secrets.json` with owner-only permissions. Names follow the phone's: `dav:<account id>` for a CalDAV password, `oauth:<account id>` for a sign-in's refresh token. Beside the token, `oauth_client:<account id>` keeps the client that got it ("id", or "id", a line break and the secret): a refresh token works only with its own client, so the terminal app refreshes the desktop's sign-ins with it.

## The web app's limits

- A browser can reach a calendar server only when the server allows it (CORS). Google Calendar and Microsoft Graph allow it. Most CalDAV servers and `.ics` hosts don't. For those, the web app routes requests through a proxy the person sets up in Settings, Sync. `web/proxy/` is a Cloudflare Worker for that purpose, about a page long. The proxy sees what passes through it, which is why the app has no default proxy.
- The proxy renames `WWW-Authenticate` to `X-WWW-Authenticate`, so the browser doesn't open its own password box, and it reports where redirects ended in `X-Final-URL`. The sync code reads both headers, but only for requests that went through the proxy.
- The browser and the terminal app have no public suffix list. Without one, they can't tell which hosts belong to one site. So a CalDAV password follows a redirect only to the exact host it was typed for, or across the hosts of a few providers known to spread one account over several (iCloud, Google, Yahoo). The desktop and the phone use OkHttp's list, as before.
- The app runs in one tab at a time. Another tab offers to take over, which saves the database and passes the browser lock (Web Locks) to it.
- Reminders ring only while a tab with the app is open.
- The calendar lives in the browser's storage for that site. A backup (Settings, Backup) is the way to move it.
