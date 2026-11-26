# The core's C API

`:native` builds the calendar's core (engine, store, sync, quick add) as a static library, `libwmcalcore.a`, for the terminal app in `tui/`. It extends the phone's bridge API (`BRIDGES.md`): the same method names and JSON for the calls the bridge has, and more for what a full app needs.

```bash
./gradlew :native:linkReleaseStaticMacosArm64   # or MacosX64, LinuxX64, LinuxArm64
```

The library lands in `native/build/bin/<target>/releaseStatic/`, with its header `libwmcalcore_api.h`.

## Calls

```c
char *wmcal_open(const char *data_dir);
char *wmcal_call(const char *method, const char *args_json);
void  wmcal_free(char *ptr);
void  wmcal_close(void);
```

- `wmcal_open` opens (or makes) the store in `data_dir`: `calendar.db`, `settings.json` and, where no keychain is found, `secrets.json`. The caller picks the folder; the terminal app uses the desktop app's (`MULTIPLATFORM.md`), so both show one calendar. Opening an empty store makes one local calendar, "Personal", as the phone does. Opening the folder already open answers `status`; another folder closes the first.
- `wmcal_call` runs one method with its arguments as a JSON object (`NULL` or `""` for none) and answers when it is done.
- `wmcal_free` gives back any string the other calls returned. Each returned string must be freed once.
- `wmcal_close` closes the store.

Every answer is JSON:

```json
{"state": "ok", "version": 1, "json": <the method's answer>}
{"state": "error", "version": 1, "error": "not_found", "message": "That event is no longer there"}
```

Nothing is thrown across the boundary. `error` is a short code (`not_open`, `bad_json`, `unknown_method`, `missing_<arg>`, `bad_date`, `bad_time`, `bad_scope`, `bad_rrule`, `not_found`, `read_only`, `no_calendar`, `no_start`, `no_file`, `not_own_key`, `sync_network`, `sync_auth`, `sync_not_found`, `sync_server`, `sync_not_a_calendar`, `sync_duplicate`, `failed`, …); `message` is said in words for a person.

Calls are taken one at a time under one lock. `sync`, `subscribe` and `caldav_add` wait on the network, so they hold the lock only to find the store: another thread may go on reading and writing while they run. `wmcal_close` during one of them leaves the database open for it.

## Conventions

- Times are wall times in the computer's time zone, `"2026-12-03T10:00"` (seconds when they are not zero), as in the bridge. Days are ISO dates, `"2026-12-03"`. A whole-day event starts at its day's midnight and ends at the next day's (the end is exclusive): one on the 3rd is `"2026-12-03T00:00"` to `"2026-12-04T00:00"`.
- An occurrence of a repeating event is named by its series (`master`) and `occurrence`, the wall time it starts at in the series' own clock, as `instances` gives it.
- Colours are ARGB numbers (`-14853178`, which is `0xFF1E5BC6`). Where a colour is an argument, `"#1E5BC6"` works too.
- A change answers an undo token, `{"group": 41, "label": "Change “Lunch”"}` (or null when it changed nothing). Give it to `undo` to take that change back.
- Changes are made as "you", like the person's own taps on the phone: they show in history and the global undo takes them back.

## Methods

### From the bridge

| method | arguments | answer |
|---|---|---|
| `status` | | `{calendars, ready, version, dataDir, zone, today, now, firstDay, use24h, defaultLength, defaultCalendar, secrets, accounts, dataVersion}`. `firstDay` is `MONDAY`…`SUNDAY` from the phone's `first_day` setting; `use24h` from `time_format`; `defaultLength` (minutes) from `default_length`; `secrets` is where they go: `keychain`, `secret_service` or `file`. |
| `calendars` | | `[{id, title, color, writable, visible, default, events, tasks, account, source, holidays}]`, every calendar in use (shadow copies left out). `events` and `tasks` say what it holds. |
| `instances` | `from`, `to` (days; at most 366 apart; a week from today by default) | `[{item, master, occurrence, calendar, title, location, color, start, end, allDay, task, done, recurring, readOnly, startDay, endDay, busy, status, icon, alarms, attendees, partstat, organizer}]`, from visible calendars, whole days first, then by start. `startDay` and `endDay` are the days it touches here (both included). |
| `parse` | `text` | `{title, start?, end?, allDay, rrule?, location?, reminders, language}`, as quick add reads it. The end uses `default_length`. |
| `save` | a draft, or `{draft}` | `{id, undo}` |
| `busy` | `from`, `to` (at most 31 days) | `[{start, end}]` of busy timed events |
| `delete` | `master` (or an item `id`), `occurrence`, `scope` (`THIS` by default, `FOLLOWING`, `ALL`) | `{undo}` |
| `undo` | `group` and `label` of a token, or nothing for the last change of the person's own | `{undone, label, redo}`; `redo` is the token that takes the undo back |
| `tasks` | `done` (true to list ticked ones too), `all` (true for hidden lists too) | `[{id, title, calendar, color, due, allDay, done, priority, notes, recurring, group}]`, open first, then by date; `due` is null for a task with no date; `group` is `OVERDUE`, `TODAY`, `TOMORROW`, `WEEK`, `LATER`, `SOMEDAY` or `DONE`. |
| `task_toggle` | `id` | `{done, undo}`. Ticking a repeating task moves it to its next date, so `done` can be false. |

A draft is `{title, start, end?, allDay?, location?, notes?, calendar?, rrule?, reminders?, task?}`, or `{text}` to have the text read as quick add reads it (any field given beside it wins). `calendar` is an id or a title. With no `calendar`, the default calendar (`default_calendar`) or the first writable one is used; with no reminders, the calendar's defaults. A task with no start and no date in its text is a task with no date.

### Reading more

| method | arguments | answer |
|---|---|---|
| `item` | `master` and `occurrence`, or an item `id` | The occurrence in full: `{id, master, uid, calendar, calendarTitle, calendarColor, color, type, task, done, title, location, notes, url, allDay, start, end, zone, occurrence, recurring, isOverride, rrule, reminders, attendees: [{email, name, partstat, optional, self, organizer}], organizer, status, busy, privacy, categories, due, priority, readOnly, created, modified}`. `start` and `end` are this occurrence's, here; `zone` is the event's own zone (null for floating and whole-day times); `reminders` are minutes before the start. |
| `digests` | `from`, `to` (at most 400 days; a year from `from` by default) | `[{date, count, busyMinutes, colors}]`, a day each, for the year view |
| `search` | `query`, `limit` (100) | instances, as `instances` gives them. Days named in the query are read out ("dentist last year"). |
| `history` | `uid`, or `master` (or `id`) | `[{at, actor, op, group, undone, before, after}]`, newest first; `before` and `after` are `{title, start, end, allDay, location, calendar}` or null |
| `last_undo` | | the token the next `undo` with no arguments would take back, or null |
| `accounts` | | `[{id, kind, label, user, baseUrl, state, lastSuccess, lastError, syncable, nextDue?, calendars, log}]`; `log` is the last five runs, as `sync` gives them |
| `data_version` | | `{version}`: SQLite's `PRAGMA data_version`, which changes when another process (the desktop app) commits to the file. Poll it and call `reload` when it changes. |
| `reload` | | Reads the store, habits, countdowns and settings again from disk; answers `status` |

### Changing events

| method | arguments | answer |
|---|---|---|
| `edit` | `master`, `occurrence`, `scope`, `fields` | `{undo, edit, moved}` |
| `preview_edit` | as `edit` | `{scope, affected, overridesLost, overridesKept, notified}`: what the edit would do, for the scope prompt. `affected` is null for a series without end. |
| `preview_delete` | as `delete` | as `preview_edit` |
| `duplicate` | `master`, `calendar?` | `{id, undo}` |
| `move` | `master`, `calendar` (id or title) | `{undo}`; the whole series moves |

`fields` holds what changes: `title`, `location`, `notes`, `busy`, `allDay`, `start`, `end`, `rrule` (`""` to stop repeating), `reminders` (minutes before), `calendar`. Times are wall times here; an event kept in another zone stays in that zone. A new `start` with no `end` keeps the event's length. A new `calendar` moves the whole series after the edit; `undo` is then the move's token and `edit` the edit's.

### Calendars

| method | arguments | answer |
|---|---|---|
| `collection_save` | `id?` (none for a new calendar on this computer), `title`, `color`, `type` (`EVENTS`, `TASKS`, `BOTH`), `visible` | `{id}`. A calendar from a server keeps its own name and colour, with these over them. |
| `set_visible` | `id`, `visible` | `calendars` |

### Habits and countdowns

| method | arguments | answer |
|---|---|---|
| `habits` | | `[{id, name, icon, color, target, schedule, archived, due, today, streak, streakInWeeks, best, week}]`; `week` is the last seven days' check-ins, today last |
| `habit_check` | `id`, `day` (today), `count` (one more, or none once the target is met) | `{count, before}` |
| `countdowns` | | `[{id, title, target, next, allDay, color, icon, yearly, past, days, hours, minutes, weeks, months}]` |

### Files

| method | arguments | answer |
|---|---|---|
| `import_ics` | `path`, `calendar` (id or title; the default calendar), `mode` (`skip`, `replace`, `both`), `preview` | `{calendar, events, skipped, added, updated, same, elsewhere, removed, undo}`. One undoable step. With `preview`, nothing is written. |
| `export_ics` | `path`, `calendars` (ids; all of them) | `{path, events, calendars}` |

### Settings

| method | arguments | answer |
|---|---|---|
| `settings_get` | | `{values, firstDay, use24h, defaultLength, defaultCalendar}`; `values` is settings.json as it stands |
| `settings_set` | `values: {key: text or null}` | `settings_get`. Only the terminal's own keys, which start with `tui_`; null removes one. The file is read again just before it is written, so what the desktop app keeps there stays. |

### The network

| method | arguments | answer |
|---|---|---|
| `sync` | `account` (one account, now), or nothing for all, with `force` (true by default; false syncs only those due) | `{runs: [{account, at, ok, message, added, updated, removed, durationMs}]}` |
| `subscribe` | `url`, `name?`, `color?`, `refresh` (minutes; `subscription_refresh`), `remind` (false), `probe` | `{account, name, events}`; with `probe`, only `{url, name, events}` and nothing kept |
| `caldav_add` | `url`, `user`, `password`, `calendars` (their URLs; every calendar that holds events or tasks), `discover` | `{account, calendars, run}`. The password goes to the secret store as `dav:<account>`. With `discover`, only `{home, calendars: [{url, name, color, events, tasks, writable}]}`. |

Google and Microsoft accounts are signed in to in the desktop app; the terminal syncs them with the refresh token the desktop kept (`oauth:<account>`). A refresh token works only with the client id that got it, so the terminal takes the person's own id from settings (`google_own_client_id`, `ms_own_client_id`, with its secret `oauth_google_secret` or `oauth_ms_secret`) or, for the desktop build's own id, `WMCAL_GOOGLE_CLIENT_ID` and `WMCAL_MS_CLIENT_ID` from the environment.

## Secrets

As `MULTIPLATFORM.md` lays down: the macOS Keychain (service `WM Calendar`, account the secret's name) through `/usr/bin/security`; the Secret Service on Linux through `secret-tool` (attributes `app` = `wm-calendar` and `name` = the secret's name); otherwise `secrets.json` in the data folder, mode 0600. A secret is passed to the tool on standard input, never as an argument, except when an older `security` misreads its interactive line and the call is made again with the password, hex-encoded, as an argument.
