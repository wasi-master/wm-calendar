<div align="center">

<img alt="WM Calendar. Your days, on your phone." src=".github/media/banner.png" width="1000">

### No account. No ads. Open source.

A calendar from the WM Suite with tasks, habits, countdowns and a quick add that reads plain
sentences. It keeps your days on your own devices, and syncs only with the accounts you connect.

<a href="https://github.com/wasi-master/wm-calendar/actions/workflows/terminal-app.yml"><img src="https://img.shields.io/github/actions/workflow/status/wasi-master/wm-calendar/terminal-app.yml?style=flat-square&label=Terminal%20app&logo=githubactions&logoColor=white" alt="Terminal app build"></a>
<a href="https://wmcalendar.pages.dev"><img src="https://img.shields.io/badge/Site-wmcalendar.pages.dev-F38020?style=flat-square&logo=cloudflarepages&logoColor=white" alt="Site"></a>
<a href="https://github.com/wasi-master/wm-suite"><img src="https://img.shields.io/badge/WM%20Suite-Keyboard%20%C2%B7%20Pass%20%C2%B7%20Calendar-40180F?style=flat-square" alt="Part of the WM Suite"></a>
<a href="https://supportkori.com/wasimaster"><img src="https://img.shields.io/badge/SupportKori-Sponsor-FFDD00?style=flat-square&labelColor=101828" alt="Sponsor on SupportKori"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-1f6feb?style=flat-square&logo=spdx&logoColor=white" alt="MIT license"></a>

<a href="#install">Install</a> · <a href="#the-tour">Tour</a> · <a href="#every-platform">Platforms</a> · <a href="#privacy">Privacy</a> · <a href="#builds">Builds</a> · <a href="#faq">FAQ</a> · <a href="#build-it-yourself">Build</a> · <a href="FEATURES.md"><b>Every feature</b></a>

</div>

## Why it exists

Many calendar apps are the front of an account. Your events live on a company's server, and the
app shows you its copy. The apps that skip the account often leave sync, invitations and tasks
to others, and trust the phone to ring reminders on time.

WM Calendar works with no account at all, and the calendar it keeps is its own. Connect Google,
Outlook, any CalDAV server or the phone's own calendars, and they show up beside it. It rings its
own reminders, records each one so it can't ring twice, and shows you which phone settings could
hold one back. Every change can be undone. The same core runs on a phone, a desktop, a browser tab
and a terminal, so a repeating event follows the same rules on all four.

It is the fourth app in the WM Suite, after WM Keyboard, WM Pass and WM Translate, and it is in
early development. [FEATURES.md](FEATURES.md) lists everything the Android app does today.

## A few screenshots

<table>
  <tr>
    <td><img src=".github/media/shots/1.png" width="130" alt="Your calendar, on your phone: the month view"></td>
    <td><img src=".github/media/shots/2.png" width="130" alt="Type it the way you'd say it: quick add reading a sentence"></td>
    <td><img src=".github/media/shots/3.png" width="130" alt="Every view, one pinch apart: the week view"></td>
    <td><img src=".github/media/shots/4.png" width="130" alt="Tasks beside your events: the task list"></td>
    <td><img src=".github/media/shots/5.png" width="130" alt="Habits that keep a streak: the habits screen"></td>
    <td><img src=".github/media/shots/6.png" width="130" alt="Your day at a glance: the day dial"></td>
    <td><img src=".github/media/shots/7.png" width="130" alt="Answer invites, hold back the spam: the invitations screen"></td>
    <td><img src=".github/media/shots/8.png" width="130" alt="Make it yours: the month view in a dark theme"></td>
  </tr>
</table>

## The tour

This is the Android app, the fullest version. [Every platform](#every-platform) covers the others.

### Views

- **Month, week, three days, day, schedule and year**, plus a small month above the chosen day's
  events. Week, three days and day are one grid that morphs between them. Pinch to change the hour
  height or to move between views.
- **The day dial** draws a day's events as arcs on a 24-hour clock.
- **Drag to change things.** Long-press an empty hour to make an event there. Drag an event to move
  it, or drag its edge to change its length.

[All the views](FEATURES.md#views) · [Making and changing events](FEATURES.md#making-and-changing-events)

### Quick add

Type an event the way you would say it:

| You type | You get |
|---|---|
| Lunch with Sam tomorrow at 1 for an hour at Cafe Luna | Tomorrow, 1:00 to 2:00 PM, at Cafe Luna |
| Standup every weekday at 9:30 | A series, Monday to Friday at 9:30 |
| Dentist 3/4 remind me 1 day before | 3/4 read the phone's way, the other reading offered, and a reminder the day before |

- **It reads English, German, Spanish and French** on the phone, with nothing sent anywhere. The
  words it read as a date, time, length, repeat, reminder or place light up as you type.
- **With no time given**, it offers the next free stretches in your working hours.
- **Reading by an AI model** of your choice is there too, and off until you turn it on.

[How quick add reads](FEATURES.md#quick-add)

### Reminders that ring

- **Its own reminders.** WM Calendar rings them instead of leaving them to the system, and records
  each one so it can never ring twice.
- **Reminder Health** reads the phone settings that can silence or delay a reminder, and opens the
  screen that fixes each one. It can send a real test reminder and show how late it rang.

[Reminders](FEATURES.md#reminders)

### Tasks, habits and countdowns

- **Tasks** have dates, priorities, repeats, reminders and subtasks, as a list or a board. Dated
  ones show on their day in every view. Lists from OpenTasks and Tasks.org show here too.
- **Plan the day** lays tasks into the free time between events.
- **Habits** keep a streak: every day, on chosen days or a few times a week.
- **Countdowns** run to trips, deadlines and yearly dates.

[Tasks, habits and countdowns](FEATURES.md#tasks-habits-and-countdowns)

### Invitations

- **Yes, Maybe and No** go back the way the invitation came. Google and Outlook tell the organiser,
  and a CalDAV server with scheduling sends the reply.
- **Calendar spam** can be held back until you look at it. Blocking a sender sends nothing, since
  even a No tells a spammer the address is read.

[Invitations](FEATURES.md#invitations)

### Safe changes

- **Repeating events** ask whether a change covers this occurrence, the following ones or all of
  them, and say how many first.
- **Undo and history.** Every change can be undone, and each event keeps its own history. Look back
  shows the calendar as it was before any change the history holds.
- **While you were away** is one line after a sync, saying what moved.

[Help that reads the calendar](FEATURES.md#help-that-reads-the-calendar)

### Sync

| Source | How |
|---|---|
| This phone's calendars | Google, Samsung, Outlook, DAVx5 and the rest, through Android's calendar provider |
| Google Calendar and Google Tasks | Directly, without the phone's Google sync |
| Outlook.com and Microsoft 365 | Directly, through Microsoft Graph |
| CalDAV | Nextcloud, iCloud, Fastmail, mailbox.org, Posteo and any other server |
| Subscriptions and files | webcal links and .ics files, with backups as plain .ics in a zip |

A calendar that reaches the phone two ways is shown once, with the other copy kept hidden.

[Google and Microsoft](FEATURES.md#google-and-microsoft-accounts) · [CalDAV](FEATURES.md#caldav-accounts) · [Files, subscriptions and backups](FEATURES.md#files-subscriptions-and-backups)

### Make it yours

- **A theme studio** with ready-made looks (Wallpaper, Paper, Midnight, Forest, Terminal, Sunrise),
  any accent colour, true black, typefaces and corner shapes, saved as `.wmtheme` files.
- **Seven home-screen widgets**, two Quick Settings tiles and calendar sets you switch with a tap.
- **Keyboard shortcuts**, a command palette on Ctrl+K and right-click menus.
- **Weather** from Open-Meteo and public holidays for any country, both optional.

[Making it yours](FEATURES.md#making-it-yours) · [Widgets and shortcuts](FEATURES.md#widgets-and-shortcuts) · [Keyboard and mouse](FEATURES.md#big-screens-keyboard-and-mouse)

## Every platform

| | What it is |
|---|---|
| **Android** | The fullest version, with widgets, tiles, exact alarms and the phone's own calendars. Android 8.0 or newer |
| **Desktop** | macOS, Windows and Linux. Stays in the tray or menu bar so reminders still ring, and keeps passwords in the system's own store where there is one |
| **Web** | The calendar in a browser tab, running as WebAssembly. You host it yourself as static files, and the calendar stays in the browser's storage |
| **Terminal** | `wmcal`, for macOS and Linux: a full-screen app with themes and Nerd Font icons, and subcommands for scripts. It opens the desktop app's calendar, so both show the same one |

[How they share one core](MULTIPLATFORM.md) · [Desktop](desktop/README.md) · [Web](web/README.md) · [Terminal](tui/README.md)

## Privacy

WM Calendar has no account of its own, no analytics and no advertising SDK. Nothing about you or
your calendar is collected.

- **Passwords and sign-in tokens** are encrypted on the phone with a key that never leaves it, and
  are left out of Android's backups. The desktop and terminal apps use the macOS Keychain, the
  Secret Service on Linux or DPAPI on Windows. Where none of these exists, they use a file only
  you can read.
- **Google and Microsoft sign-in** happens on the service's own page, so WM Calendar never sees the
  password.
- **Weather** sends the coordinates of the place you choose by name. If you turn on weather at an
  event's place or leaving on time, coordinates or written addresses from your events can be sent
  to Open-Meteo too. Looking up addresses is a separate switch, and your device's location is never
  asked for.
- **AI reading** is off until you turn it on. Then only the sentence you typed, today's date and
  your time zone are sent, to the model you picked.
- **The web app's proxy** for calendar servers is one you set up yourself. It sees the passwords and
  events that pass through it, so there is no default one.
- **The offline Android build** has no INTERNET permission at all.

[What it keeps and what leaves the phone](SECURITY.md) · [Privacy policy](https://wmcalendar.pages.dev/privacy/)

## Builds

The Android app comes in three builds:

| Build | What it is |
|---|---|
| Standard | Every sync service |
| F-Droid | `-Pwmcalendar.fdroid=true`: no Google artifact. Google Calendar is reached over plain REST in every build, so nothing is missing |
| Offline | `-Pwmcalendar.offline=true`: no INTERNET permission. Local, phone, contacts and folder calendars only |

## Install

There are no releases yet. Until the first one, [build it yourself](#build-it-yourself).

- **Android:** needs Android 8.0 or later. The [F-Droid recipe](packaging/fdroid/com.wasimaster.wmcalendar.yml)
  and the store listings under [fastlane/](fastlane) are ready for the first release.
- **Desktop:** packages as `.dmg` on macOS, `.msi` and `.exe` on Windows, and `.deb` and `.rpm` on Linux.
- **Web:** needs Chrome or Edge 119, Firefox 120, or Safari 18.2, or anything later.
- **Terminal:** one file, `wmcal`. The [Terminal app workflow](https://github.com/wasi-master/wm-calendar/actions/workflows/terminal-app.yml)
  builds it for Macs with Apple silicon, and keeps each build for 3 days. Downloading one needs a
  GitHub account.

## FAQ

<details>
<summary><b>Do I need an account?</b></summary>
<br>
No. Without one, your calendars are kept on the device. Connect an account only if you want its
events here.
</details>

<details>
<summary><b>How do I get the same calendar on my phone and my computer?</b></summary>
<br>
Connect the same Google, Microsoft or CalDAV account on both. A calendar kept only on one device
stays there, but you can move it with a backup or an <code>.ics</code> file. The desktop and terminal
apps on one computer already share a calendar.
</details>

<details>
<summary><b>Will my reminders ring twice if I keep my old calendar app?</b></summary>
<br>
They shouldn't. On Android, when another app already rings the reminders for the phone's calendars,
WM Calendar asks once which of the two should.
</details>

<details>
<summary><b>My reminders come late. What can I do?</b></summary>
<br>
On Android, open Settings, Notifications, Reminder Health. It checks the phone settings that can
delay a reminder, including battery optimisation and background limits, and links to each fix. On
the web, reminders ring only while a tab with the app is open.
</details>

<details>
<summary><b>Why can't the web app reach my calendar server?</b></summary>
<br>
A browser can reach a server only when that server allows it, and most CalDAV servers don't. You can
deploy the small proxy in <a href="web/proxy/"><code>web/proxy/</code></a> and set it under
Settings, Sync. Google Calendar and Microsoft work without it.
</details>

<details>
<summary><b>The terminal app shows boxes instead of icons.</b></summary>
<br>
Its icons need a <a href="https://www.nerdfonts.com">Nerd Font</a> set as the terminal's font. Press
<kbd>i</kbd> to turn them off.
</details>

<details>
<summary><b>Is my calendar encrypted? Has the app been audited?</b></summary>
<br>
The database isn't encrypted by the app. On Android it relies on the app sandbox and the phone's own
storage encryption. Backups aren't encrypted either. There has been no third-party audit.
<a href="SECURITY.md">SECURITY.md</a> has the details for Android.
</details>

## Documentation

| Start here | Go deeper |
|---|---|
| [Every feature](FEATURES.md) | [One core, four apps](MULTIPLATFORM.md) |
| [The desktop app](desktop/README.md) | [How other apps talk to it](BRIDGES.md) |
| [The web app](web/README.md) | [The core's JSON API](native/API.md) |
| [The terminal app](tui/README.md) | [Security](SECURITY.md) |

The site at [wmcalendar.pages.dev](https://wmcalendar.pages.dev) lives in [`site/`](site/).

## Build it yourself

```bash
git submodule update --init
```

```bash
./gradlew :app:assembleDebug
```

```bash
./gradlew :desktop:run
```

```bash
./gradlew :web:wasmJsBrowserDevelopmentRun
```

```bash
./gradlew :native:linkReleaseStaticMacosArm64
```

```bash
cd tui && cargo run --release
```

Gradle needs the Android SDK even when you build only one of the other apps. The terminal app needs
the core library, which is what `:native:linkReleaseStaticMacosArm64` builds. On a Mac that step
needs the full Xcode, not only its command line tools. [tui/README.md](tui/README.md) has the tasks
for other systems. `-Pwm.kmp.targets=jvm` builds the Android app alone, without the Node or
Kotlin/Native tools.

<details>
<summary><b>Sign-in client ids</b></summary>

<br>

Google and Microsoft sign-in need client ids. A build without one for a service can't offer its
sign-in, unless you enter your own client id on the sign-in page.

For Android, give them as Gradle properties or in `local.properties`:

- `wmcalendar.googleClientId`: an iOS-type OAuth client. Google sends the sign-in back on its reversed id, which the build registers.
- `wmcalendar.msClientId`: a public client with the redirect `wmcalendar://oauth`.

The [desktop](desktop/README.md#client-ids) and [web](web/README.md#deploy) apps have their own.

</details>

<details>
<summary><b>Releases and F-Droid</b></summary>

<br>

The F-Droid recipe builds the `vendor/wm-suite` submodule too, so the suite commit it points at has
to be published first.

</details>

<details>
<summary><b>Store graphics</b></summary>

<br>

The screenshots are drawn by the real app over a made-up calendar, in a Robolectric test, then
framed by a script:

```bash
./gradlew :app:testDebugUnitTest --tests 'com.wasimaster.wmcalendar.PlayShots'
```

```bash
python3 play/slides.py
```

That writes every phone slide for F-Droid, the first eight for Google Play (which takes no more),
7-inch and 10-inch tablet sets, the feature graphic, the icon, and the banner and screenshots in
this README. It needs Pillow.

</details>

<details>
<summary><b>Project layout</b></summary>

<br>

```
engine/             The model, recurrence, edits to series, habits, insights, invitations
                    and working days. No Android
data/               The store, its schema, the journal behind undo and history, and the
                    reminder ledger
sync/               CalDAV, Google, Microsoft Graph, ICS subscriptions and the AI reader
sqlite/             Bundled SQLite for the desktop and the terminal
app/                The Android app: screens, widgets, tiles, bridges and settings
platform/           Android's calendar provider, task apps, birthdays and encrypted secrets
prefs/, reminders/  Android's settings, and its reminders and their receivers
ui/kit/, ui/grids/  Android's theme and motion, and its month and time grids
shared/             The screens the desktop and web apps share
desktop/            The desktop app
web/                The web app, and proxy/, a CORS proxy to host yourself
native/             The core as a C library with a JSON API
tui/                wmcal, the terminal app, in Rust
vendor/wm-suite/    The suite's shared libraries, as a submodule
site/               wmcalendar.pages.dev
assets/             The app icon
play/, tools/       Scripts that draw the store graphics and the widget previews
fastlane/           Store text and graphics for F-Droid and Google Play
packaging/          The F-Droid recipe
```

</details>

## Contributing

Bug reports and feature requests go to [GitHub issues](https://github.com/wasi-master/wm-calendar/issues).
Open an issue first for anything larger than a fix, so we can agree on its shape. Before you open a
pull request, run the tests for what you changed, such as `./gradlew :engine:jvmTest` for the
calendar's rules or `cargo test` in `tui/` for the terminal app.

## Security

Report a vulnerability privately through [GitHub's private reporting](https://github.com/wasi-master/wm-calendar/security/advisories/new),
not a public issue. [SECURITY.md](SECURITY.md) says what WM Calendar keeps, what leaves the phone,
and the limits you should know about.

## Credits

WM Calendar is built on open work, among it [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html)
for the shared core, [Jetpack Compose](https://developer.android.com/compose) and
[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) for the screens,
[Ktor](https://ktor.io) and [OkHttp](https://square.github.io/okhttp/) for the network,
[SQLite](https://sqlite.org) for the store, with [sql.js](https://sql.js.org) in the browser, and
[ratatui](https://ratatui.rs) for the terminal app. [tui/README.md](tui/README.md#add-ons) lists the
terminal app's other crates. Weather and place search come from [Open-Meteo](https://open-meteo.com).

## License

MIT. See [LICENSE](LICENSE).
