# wmcal: WM Calendar in the terminal

A full-screen calendar for the terminal, and a handful of commands for scripts. It runs the same calendar core as the phone and the desktop app (the recurrence rules, the store, the undo journal, quick add and sync), built by Kotlin/Native as a static C library (`:native`, described in `native/API.md`). This crate is the screen on top, in Rust with ratatui.

It opens the desktop app's own calendar file, so both apps show one calendar. While both are open, each notices when the other has written and reads the file again.

## Building

The core comes first, then the terminal app. From the repository's root:

```bash
./gradlew :native:linkReleaseStaticMacosArm64
```

Use the task for your machine: `linkReleaseStaticMacosArm64`, `linkReleaseStaticMacosX64`, `linkReleaseStaticLinuxX64` or `linkReleaseStaticLinuxArm64`. The library lands in `native/build/bin/<target>/releaseStatic/libwmcalcore.a`.

```bash
cd tui && cargo build --release
```

The binary is `tui/target/release/wmcal`.

- `build.rs` picks the library's folder from the Rust target being built. `WMCAL_CORE_LIB=/some/folder` points it elsewhere.
- On Linux, libcurl's development files must be installed (`libcurl4-openssl-dev` on Debian and Ubuntu, `libcurl-devel` on Fedora): Ktor reaches calendar servers through it.
- `WMCAL_EXTRA_LIBS=z,rt` links more system libraries, should a system need them; `WMCAL_LINK_SQLITE=1` links the system's SQLite, for a core built without its own.

## Where the calendar is kept

The desktop app's folder:

| System | Folder |
|---|---|
| macOS | `~/Library/Application Support/WM Calendar/` |
| Linux | `$XDG_DATA_HOME/wm-calendar/` (`~/.local/share/wm-calendar/`) |

`--data-dir DIR` uses another folder. Passwords and sign-ins are kept where the desktop app keeps them: the macOS Keychain, the Secret Service on Linux (`secret-tool`), or else `secrets.json` in the folder, readable by you alone.

Google and Microsoft accounts are added in the desktop app; the terminal then syncs them. A sign-in works only with the client id it was made with, so for the desktop build's own ids set `WMCAL_GOOGLE_CLIENT_ID` and `WMCAL_MS_CLIENT_ID` to the same values. Ids of your own, set in the desktop's settings, are read from there.

## Views

| Key | View |
|---|---|
| `1` | Month: six weeks in a grid, each day with its events |
| `2` | Week: a column a day, events over the hours they take |
| `3` | Day: the same for one day |
| `4` | Agenda: the coming 60 days as a list |
| `5` | Year: twelve months, each day shaded by how full it is |

Calendar colours are drawn in truecolor where the terminal says it has it (`COLORTERM=truecolor`), and as the nearest of 256 colours otherwise. `WMCAL_COLOR=256` or `WMCAL_COLOR=truecolor` decides it outright.

## Keys

| Key | What it does |
|---|---|
| `h` `j` `k` `l`, arrows | move a day; a week in the month and year; an event in the week, day and agenda |
| `J` / `K` | next / previous event of the selected day |
| `H` / `L`, PgUp / PgDn | previous / next month, week, day or year |
| `Tab` / `Shift-Tab`, `1`–`5` | change view |
| `t` | today |
| `Enter` | open the selected event; on an empty day, open the day |
| `n` | new event, in the editor |
| `a` | quick add: type "lunch with Sam tomorrow at 1", see how it reads as you type, `Enter` saves |
| `e` | edit the selected event |
| `d` | delete the selected event |
| `y` | duplicate it |
| `x` | tick a task off, or open it again |
| `u` | undo the last change |
| `/` | search; `Enter` opens a result |
| `T` | tasks pane: `space` ticks, `n` adds a task, `D` shows the ticked ones too |
| `c` | calendars pane: `space` shows or hides a calendar |
| `s` | sync every account now |
| `S` | accounts, with their last sync; `Enter` syncs one |
| `r` | read the calendar again from disk |
| `?` | the keys |
| `q`, `Ctrl-C` | quit |

In an event's details: `e` edits, `d` deletes, `y` duplicates, `h` shows its history, `Esc` closes.

In the editor, `Tab` and `Shift-Tab` (or the arrows) move between fields, `←` `→` and `space` change the all-day box, the calendar, and the repeat, `Ctrl-S` (or `F2`, or `Enter` on Save) saves, and `Esc` leaves without saving. Times take `9`, `09:30`, `930` or `9:30pm`; reminders take minutes before, as `10, 1h, 1d`. Changing or deleting a repeating event asks which occurrences: this one, this one and those after it, or all of them, and says how many each would touch.

The mouse works too: click a tab, a day or an event; double-click a day to open it; scroll to move through weeks or hours.

## Commands

```bash
wmcal agenda [--days N] [--json]       # what is coming up; a week by default
wmcal add "dentist friday at 3pm"      # add an event as quick add reads it, and say what was saved
wmcal sync                             # sync every account; exits 1 if any failed
wmcal import FILE.ics [--calendar NAME] [--mode skip|replace|both]
wmcal export FILE.ics [--calendar NAME]
wmcal calendars [--json]
wmcal tasks [--done] [--json]
```

`--data-dir DIR` works with each of them. `--json` prints the core's own answer, as `native/API.md` describes it.
