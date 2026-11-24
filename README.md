<div align="center">

<img alt="WM Calendar. Your days, on your phone." src=".github/media/banner.png" width="1000">

### Your days, on your phone.

An open-source Android calendar with tasks, habits, countdowns and a quick add that reads plain
sentences, all on the phone. No account, no ads, no tracking.

<a href="https://github.com/wasi-master/wm-calendar/releases/latest"><img src="https://img.shields.io/github/v/release/wasi-master/wm-calendar?style=flat-square&label=Release&color=E5533D&logo=android&logoColor=white" alt="Latest release"></a>
<a href="https://github.com/wasi-master/wm-calendar/releases"><img src="https://img.shields.io/github/downloads/wasi-master/wm-calendar/total?style=flat-square&label=Downloads&color=FF8F6B&logo=github&logoColor=white" alt="Downloads"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-1f6feb?style=flat-square&logo=spdx&logoColor=white" alt="MIT license"></a>
<a href="https://github.com/wasi-master/wm-suite"><img src="https://img.shields.io/badge/WM%20Suite-Keyboard%20%C2%B7%20Pass%20%C2%B7%20Calendar-40180F?style=flat-square" alt="Part of the WM Suite"></a>

<a href="#install">Install</a> · <a href="#the-tour">Tour</a> · <a href="#privacy">Privacy</a> · <a href="#builds">Builds</a> · <a href="#build-it-yourself">Build</a> · <a href="FEATURES.md"><b>Every feature</b></a>

</div>

WM Calendar is the fourth app in the WM Suite, after WM Keyboard, WM Pass and WM Translate. It shows your events by month, week, day, schedule or year and keeps them on your phone. It works with no account at all, and it can also sync with the phone's own calendars, Google Calendar, Outlook and any CalDAV server.

It is in early development. [FEATURES.md](FEATURES.md) lists everything that works today.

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

## Install

Download the APK from [the latest release](https://github.com/wasi-master/wm-calendar/releases/latest). It needs Android 8.0 or later.

The F-Droid recipe is in [packaging/fdroid](packaging/fdroid/com.wasimaster.wmcalendar.yml), and the store listings for F-Droid and Google Play are under [fastlane/](fastlane).

## The tour

### Views

Month, week, three days, day, schedule and year, plus a small month above the chosen day's events. Week, three days and day are one grid that morphs between them; pinch to change the hour height or to move between views. The day dial draws a day's events as arcs on a 24-hour clock. Long-press an empty hour to make an event there, drag it to move it, or drag its edge to change its length.

### Quick add

Type an event the way you would say it:

| You type | You get |
|---|---|
| Lunch with Sam tomorrow at 1 for an hour at Cafe Luna | Tomorrow, 1:00 to 2:00 PM, at Cafe Luna |
| Standup every weekday at 9:30 | A series, Monday to Friday at 9:30 |
| Dentist 3/4 remind me 1 day before | 3/4 read the phone's way, the other reading offered, and a reminder the day before |

It reads English, German, Spanish and French on the phone, with nothing sent anywhere. The words it read as a date, time, length, repeat, reminder or place light up as you type. With no time given, it offers the next free stretches in your working hours. Reading by an AI model of your choice is there too, and off until you turn it on.

### Reminders that ring

WM Calendar rings its own reminders instead of leaving them to the system, and records each one so it can never ring twice. Reminder Health reads every phone setting that can silence or delay a reminder and opens the screen that fixes it, and it can send a real test reminder and show how late it rang.

### Tasks, habits and countdowns

Tasks with dates, priorities, repeats, reminders and subtasks show on their day in every view, as a list or a board. Plan the day lays tasks into the free time between events. Habits keep a streak, every day, on chosen days or a few times a week. Countdowns run to trips, deadlines and yearly dates. Lists from OpenTasks and Tasks.org show here too.

### Invitations

Yes, Maybe and No go back the way the invitation came: Google and Outlook tell the organiser, and a CalDAV server with scheduling sends the reply. Invitations from senders you have not trusted can be held back until you look at them, and blocking a sender sends nothing, since even a No tells a spammer the address is read.

### Safe changes

A change to a repeating event asks whether it covers this occurrence, the following ones or all of them, and says how many first. Every change can be undone, each event keeps its own history, and Look back shows the calendar as it was before any change. After a sync, one line says what moved while you were away.

### Sync

| Source | How |
|---|---|
| This phone's calendars | Google, Samsung, Outlook, DAVx5 and the rest, through Android's calendar provider |
| Google Calendar and Google Tasks | Directly, without the phone's Google sync |
| Outlook.com and Microsoft 365 | Directly, through Microsoft Graph |
| CalDAV | Nextcloud, iCloud, Fastmail, mailbox.org, Posteo and any other server |
| Subscriptions and files | webcal links and .ics files, with backups as plain .ics in a zip |

A calendar that reaches the phone two ways is shown once, with the other copy kept hidden.

### Make it yours

A theme studio with ready-made looks (Wallpaper, Paper, Midnight, Forest, Terminal, Sunrise), any accent colour, true black, typefaces and corner shapes, saved as `.wmtheme` files. Seven home-screen widgets, two Quick Settings tiles, calendar sets, keyboard shortcuts, a command palette on Ctrl+K and right-click menus. Weather from Open-Meteo and public holidays for any country, both optional.

## Privacy

- No account is needed, and nothing about you or your calendar is collected. There is no analytics or advertising SDK.
- Passwords and sign-in tokens are encrypted on the phone with a key that never leaves it, and are left out of Android's backups. Google and Microsoft sign-in happens on the service's own page, so WM Calendar never sees the password.
- The weather sends only the coordinates of the place you choose by name. The phone's location is never asked for.
- AI reading of quick add is off until you turn it on. Then only the sentence you typed, today's date and your time zone are sent, to the model you picked.
- The offline build has no INTERNET permission at all.

To report a security problem, see [SECURITY.md](SECURITY.md).

## Builds

| Build | What it is |
|---|---|
| Standard | Every sync service |
| F-Droid | `-Pwmcalendar.fdroid=true`: no Google artifact. Google Calendar is reached over plain REST in every build, so nothing is missing |
| Offline | `-Pwmcalendar.offline=true`: no INTERNET permission. Local, phone, contacts and folder calendars only |

## What is where

| Path | What it holds |
|---|---|
| `engine/` | The model, recurrence expansion, edits to series, habits, insights, invitations and working days. Plain Kotlin, no Android |
| `data/` | The SQLite store, its schema, the journal behind undo and history, and the reminder ledger |
| `sync/` | CalDAV, Google, Microsoft Graph, ICS subscriptions and the AI reader |
| `platform/` | Android's calendar provider, task apps, birthdays and encrypted secrets |
| `prefs/`, `reminders/` | Settings, and the reminders and their receivers |
| `ui/kit/`, `ui/grids/` | Theme and motion, and the month and time grids |
| `app/` | The app: screens, widgets, tiles, bridges and settings |
| `vendor/wm-suite/` | The suite's shared libraries, as a submodule |
| `play/` | The script that draws the store graphics |
| `fastlane/` | Store text and graphics: `metadata/` for F-Droid, `play/metadata/` for Google Play |
| `packaging/` | The F-Droid recipe |

## Build it yourself

```bash
git submodule update --init
```

```bash
./gradlew :app:assembleDebug
```

Online accounts need client ids, given as Gradle properties (or in `local.properties`):

- `wmcalendar.googleClientId`: an iOS-type OAuth client. Google sends the sign-in back on its reversed id, which the build registers.
- `wmcalendar.msClientId`: a public client with the redirect `wmcalendar://oauth`.

The F-Droid recipe builds the `vendor/wm-suite` submodule too, so the suite commit it points at has to be published first.

### Store graphics

The screenshots are drawn by the real app over a made-up calendar, in a Robolectric test, then framed by a script:

```bash
./gradlew :app:testDebugUnitTest --tests 'com.wasimaster.wmcalendar.PlayShots'
```

```bash
python3 play/slides.py
```

That writes every phone slide for F-Droid, the first eight for Google Play (which takes no more), 7-inch and 10-inch tablet sets, the feature graphic, the icon, and the banner and screenshots in this README. It needs Pillow.

## Licence

MIT. See [LICENSE](LICENSE).
