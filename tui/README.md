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

The binary is `tui/target/release/wmcal`. It needs Rust 1.88 or later.

`cargo test` draws every screen at many window sizes and presses keys at random, on an empty calendar in a temporary folder. It needs the core library too.

- `build.rs` picks the library's folder from the Rust target being built. `WMCAL_CORE_LIB=/some/folder` points it elsewhere.
- On Linux, libcurl's development files must be installed (`libcurl4-openssl-dev` on Debian and Ubuntu, `libcurl-devel` on Fedora): Ktor reaches calendar servers through it.
- `WMCAL_EXTRA_LIBS=z,rt` links more system libraries, should a system need them; `WMCAL_LINK_SQLITE=1` links the system's SQLite, for a core built without its own.

## Where the calendar is kept

The desktop app's folder:

| System | Folder |
|---|---|
| macOS | `~/Library/Application Support/WM Calendar/` |
| Linux | `$XDG_DATA_HOME/wm-calendar/` (`~/.local/share/wm-calendar/`) |

The folder is readable by you alone. `--data-dir DIR` uses another one: a new folder is private too, and one that already exists keeps its permissions. Passwords and sign-ins are kept where the desktop app keeps them: the macOS Keychain, the Secret Service on Linux (`secret-tool`), or else `secrets.json` in the folder, readable by you alone.

Google and Microsoft accounts are added in the desktop app; the terminal then syncs them. A sign-in works only with the client id it was made with, so for the desktop build's own ids set `WMCAL_GOOGLE_CLIENT_ID` and `WMCAL_MS_CLIENT_ID` to the same values. Ids of your own, set in the desktop's settings, are read from there.

## Views

| Key | View |
|---|---|
| `1` | Month: six weeks in a grid, each day with its events |
| `2` | Week: a column a day, events over the hours they take |
| `3` | Day: the same for one day |
| `4` | Agenda: the coming 60 days as a list |
| `5` | Year: twelve months, each day shaded by how full it is |

On a wide enough window, a sidebar shows a small month, what is on now or next, the calendars, how full each day of the week is, and open tasks. `b` turns it off and on.

`z` opens a full-screen clock with the current event, how much of it is left, and what comes next.

## How it looks

| What | Key | Environment variable |
|---|---|---|
| Theme | `p` | `WMCAL_THEME=dracula` (the name in lower case, with hyphens) |
| Icons | `i` | `WMCAL_ICONS=nerd` or `plain` |
| Animations | in the command palette | `WMCAL_MOTION=off` |
| Colours | | `WMCAL_COLOR=truecolor` or `256` |

What you choose in the app is remembered. A variable overrides it for that run.

**Themes.** There are 20 choices. Automatic uses Midnight on a dark terminal and Daylight on a light one, and goes by the terminal's background colour when the app starts. A terminal that doesn't report its background counts as dark. The picker shows each theme as you move through the list; `Enter` keeps it and `Esc` goes back. Where a theme's text would be hard to read on its background, the app adjusts the text colour.

**Icons.** Icons need a [Nerd Font](https://www.nerdfonts.com) set as the terminal's font. A program can't find out which font a terminal uses, so icons start on only in Ghostty, kitty and WezTerm, which include the symbols. Elsewhere, press `i`; if you see boxes, press it again. With icons on, an event gets one that suits its title, such as a dumbbell for "Gym". An event with its own emoji always shows that instead. The title matching only knows English words.

**Colours.** The app uses truecolor where the terminal says it has it (`COLORTERM=truecolor`). Otherwise it uses 256 colours, where event backgrounds keep their calendar's hue and past events are grey.

## Keys

| Key | What it does |
|---|---|
| `h` `j` `k` `l`, arrows | move a day; a week in the month and year; an event in the week, day and agenda |
| `J` / `K` | next / previous event of the selected day |
| `H` / `L`, PgUp / PgDn | previous / next month, week, day or year |
| `Tab` / `Shift-Tab`, `1`–`5` | change view |
| `t` | today |
| `Enter` | open the selected event; on an empty day, open the day |
| `:` or `Ctrl-P` | command palette: type a few letters of what you want, `Enter` does it |
| `n` | new event, in the editor |
| `a` | quick add: type "lunch with Sam tomorrow at 1", see how it reads as you type, `Enter` saves |
| `e` | edit the selected event |
| `d` | delete the selected event |
| `y` | duplicate it |
| `x` | tick a task off, or open it again |
| `Y` | copy the event as text. It goes through the terminal, so it works over SSH; some terminals have this turned off |
| `Q` | show this occurrence of the event as a QR code, for a phone to add to its calendar |
| `u` | undo the last change |
| `/` | search; `Enter` opens a result |
| `T` | tasks pane: `space` ticks, `n` adds a task, `D` shows the ticked ones too |
| `c` | calendars pane: `space` shows or hides a calendar |
| `s` | sync every account now |
| `S` | accounts, with their last sync; `Enter` syncs one |
| `z` | the big clock; any key closes it |
| `p`, `i`, `b` | theme, icons, sidebar |
| `r` | read the calendar again from disk |
| `?` | the keys |
| `q`, `Ctrl-C` | quit |

In an event's details: `e` edits, `d` deletes, `y` duplicates, `x` ticks a task off, `h` shows its history, `Y` copies it, `Q` shows its QR code, `↑` `↓` scroll, and `Esc` closes.

In the editor, `Tab` and `Shift-Tab` move between fields, and so do the up and down arrows. `←` `→` and `space` change the all-day switch, the calendar and the repeat. `Ctrl-S` or `F2` saves, and `Esc` leaves without saving.

- Dates take `3 Dec`, `Thu 3 Dec 2026`, `today`, `tomorrow`, `friday`, `+3` (three days from today) or `2026-12-03`. How a date was read appears beside it, and so does the event's length. Without a year, it's the nearest one ahead, or a day up to six months back.
- Times take `9`, `09:30`, `930` or `9:30pm`.
- Notes can have several lines. `Enter` starts a new one, and the arrows leave the notes at the first and last lines.
- Reminders take the time before the event, as `10, 1h, 1d`.

Changing or deleting a repeating event asks which occurrences: this one, this one and those after it, or all of them. It says how many each would touch.

The mouse works too: click a tab, a day, an event, a calendar in the sidebar, or any key shown on screen. Double-click a day to open it, scroll to move through weeks, hours or lists, and click outside a popup to close it (except the editor, quick add, search and the delete and change questions).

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

## Add-ons

| Crate | What it does here |
|---|---|
| [ratatui](https://ratatui.rs) | draws the screen |
| [tachyonfx](https://github.com/ratatui/tachyonfx) | animates views, pages, panes and messages |
| [ratatui-themes](https://crates.io/crates/ratatui-themes) | 17 of the themes |
| [nerd-font-symbols](https://crates.io/crates/nerd-font-symbols) | the icons |
| [terminal-colorsaurus](https://crates.io/crates/terminal-colorsaurus) | tells whether the terminal is light or dark |
| [tui-big-text](https://crates.io/crates/tui-big-text) | the clock's digits |
| [throbber-widgets-tui](https://crates.io/crates/throbber-widgets-tui) | the sync spinner |
| [ratatui-textarea](https://crates.io/crates/ratatui-textarea) | notes of several lines |
| [tui-scrollview](https://crates.io/crates/tui-scrollview) | scrolling through an event's details |
| [tui-qrcode](https://crates.io/crates/tui-qrcode) | QR codes |
| [fuzzy-matcher](https://crates.io/crates/fuzzy-matcher) | the command palette's search |
