# WM Calendar bridges

How other apps talk to WM Calendar, and what WM Calendar expects from WM Keyboard. Every call is `ContentResolver.call(uri, method, arg, extras)`. Answers are Bundles with `state` (`ok` or `error`), `version` (now 1), `error` (a code, when `state` is `error`) and `json` (the body, when there is one). A provider never throws: a failure is a state.

Times are wall times in the phone's time zone, written `2026-12-03T10:00`. Days are ISO dates.

## For WM suite apps: `content://com.wasimaster.wmcalendar.keyboard`

Answered only to apps signed with the same key as WM Calendar (`PackageManager.checkSignatures`). Anything else gets `error=untrusted`.

| method | arg / extras | json |
|---|---|---|
| `status` | | `{calendars, ready}` |
| `calendars` | | `[{id, title, color, writable, visible, default}]` |
| `instances` | `from`, `to` (days; at most 92 days apart) | `[{item, master, occurrence, calendar, title, location, color, start, end, allDay, task, done, recurring, readOnly}]` |
| `parse` | arg: the text | `{title, start?, end?, allDay, rrule?, location?, reminders, language}`, read as quick add reads it |
| `save` | arg: a draft (below) | `{id}` |
| `busy` | `from`, `to` (at most 31 days) | `[{start, end}]` of busy timed events |
| `delete` | `master` (long), `occurrence` | one occurrence; undoable in the app |
| `undo` | | takes back the last change |
| `tasks` | | open tasks `[{id, title, due, calendar}]` |
| `task_toggle` | `id` (long) | ticks or reopens a task |

A draft is `{title, start, end?, allDay?, location?, notes?, calendar?, rrule?, reminders?, task?}`, or `{text}` to have the text read as quick add reads it (any field given alongside wins over the reading). With no `calendar`, the default calendar is used; with no reminders, the calendar's defaults.

Changes made through the bridge are journalled with the actor `suite:<package>`, so they show in an event's history and can be undone like any other.

## For any other app: `content://com.wasimaster.wmcalendar.api`

The same calls except `delete`, `undo` and `task_toggle`. The first call from an app returns `error=ask` and puts the app under Settings, Other apps, where the person allows or refuses it. A refused app keeps getting `error=ask` and is not listed again. WM suite apps are allowed without asking.

## Broadcasts and actions

- `com.wasimaster.wmcalendar.SYNC_NOW` (broadcast, to `com.wasimaster.wmcalendar`): syncs every account. Repeated sends while one runs are folded into it.
- `com.wasimaster.wmcalendar.QUICK_ADD` (activity, optional `android.intent.extra.TEXT`): opens quick add.
- `android.intent.action.INSERT` with `vnd.android.cursor.dir/event`: the editor, filled from the usual `CalendarContract` extras.
- Tasker and other Locale-plugin hosts: the action "Add to WM Calendar". Each saved action carries a key made on the phone, so another app sending the fire broadcast cannot add anything.

## What WM Calendar asks WM Keyboard: `content://com.wasimaster.wmkeyboard.calendar`

Not in WM Keyboard yet. Until it is, WM Calendar's AI screen reports the keyboard as too old for sharing, and quick add says it cannot read pictures yet.

WM Calendar calls method `ai_config` with no arguments. The keyboard checks that the caller is signed like itself, then answers:

- `state=off` when the person has not shared the keyboard's AI with WM Calendar;
- `state=ok` with `values`: a JSON object holding the keyboard's `provider_credentials` (the array of `{id, typeId, name, apiKey, url, model, extra}`) and `provider_chains` (the map from tool to `{entries: [{typeId, credentialId, enabled}], mode}`). Either value may be a JSON string or inline JSON. WM Calendar reads the chain under `"ai"`, keeps the enabled entries in order, and uses the first whose `typeId` it knows (`anthropic`, `openai`, `gemini`, `xai`, `deepseek`, `ollama`, `lmstudio`, `openai_compatible`, `translate_server`).

The share setting follows the keyboard's existing pattern for WM Translate: none, once (a copy now), or follow (always the current setup).

### `read_image`

Text out of a picture, read by the keyboard's own text reader on the phone, for quick add.

WM Calendar copies the picture (at most 12 MB) into its cache, serves it from its own FileProvider (`com.wasimaster.wmcalendar.files`), grants the keyboard read access to that one URI, calls, then revokes the grant and deletes the copy.

- Call: method `read_image`, extras `uri` (the `content://` URI as a string).
- The keyboard checks the caller is signed like itself, reads the picture with its on-device reader, and answers:
  - `state=ok`, `text`: the text found, lines kept;
  - `state=off`: the person has not shared the text reader with WM Calendar;
  - `state=error`, `error=no_text`: nothing found;
  - `state=error`, `error=failed`: anything else. The picture is never sent off the phone; with only a cloud reader set up, the answer is `failed`.
- An unknown method answers `state=error`, `error=unknown_call`, which WM Calendar reports as a keyboard too old to read pictures.

## What WM Keyboard can use from here

A `CalendarBackend` in the keyboard with two implementations behind one setting: the phone's calendar provider as today, and WM Calendar through `content://com.wasimaster.wmcalendar.keyboard`. `instances`, `calendars`, `save` (with the keyboard's `EventDraft` mapped to the draft above), `parse` and `busy` cover what the keyboard's calendar panel does now.
