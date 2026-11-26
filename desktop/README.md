# WM Calendar for the desktop

The desktop app is a window, a menu bar and a tray icon around the shared screens in `:shared`, running on the JVM with Compose Multiplatform. It keeps the calendar in a SQLite file that the terminal app (`tui/`) opens too.

## Run

```bash
./gradlew :desktop:run
```

A development run uses the real data folder unless you point it elsewhere, for example with `-Dwmcalendar.dataDir=/tmp/wm-calendar-dev` in `jvmArgs` or `JAVA_TOOL_OPTIONS`.

Arguments open what they name, as a double-click would: an `.ics` path imports it, a `webcal:` or `https:` address subscribes to it, and `--quick-add "lunch with Sam friday 1pm"` opens quick add. A second launch passes its arguments to the window already open and exits.

## Package

```bash
./gradlew :desktop:packageDistributionForCurrentOS
```

jpackage builds only for the system it runs on: a `.dmg` on macOS, `.msi` and `.exe` on Windows (WiX 3 must be installed), `.deb` and `.rpm` on Linux (`dpkg` and `rpmbuild`). The output is under `desktop/build/compose/binaries/`.

The packages take their version from `wmcalendar.versionName` in `gradle.properties`. macOS will not take a version that starts with 0, so while the app is at 0.x.y the Mac package says 1.x.y; Windows and Linux carry the real number.

The Mac and Windows icons come from `desktop/tools/make_icons.py`, which turns the PNGs in `assets/icon/` into `desktop/icons/wm-calendar.icns` and `.ico` (it needs Pillow). Until it has been run, those two packages get jpackage's default icon.

What each package registers:

| System | `.ics` files | `webcal:` links |
|---|---|---|
| macOS | Yes | Yes |
| Windows | Yes | No: jpackage has no way to add a URL scheme |
| Linux | Yes, as `text/calendar` | No: the `.desktop` entry jpackage writes takes no extra MIME types |

ProGuard is off: Ktor, kotlinx.serialization and JNA find classes by name, and the app gains little from shrinking.

## Where the data lives

| System | Folder |
|---|---|
| macOS | `~/Library/Application Support/WM Calendar/` |
| Linux | `$XDG_DATA_HOME/wm-calendar/` (`~/.local/share/wm-calendar/`) |
| Windows | `%APPDATA%\WM Calendar\` |

| File | What it holds |
|---|---|
| `calendar.db` | The calendar, shared with the terminal app. The desktop app checks `PRAGMA data_version` every two seconds and reloads when the terminal app writes. |
| `settings.json` | The settings, a flat map from key to text with the phone's key names. Shared with the terminal app; a change made there shows up here within two seconds. |
| `desktop.json` | Only the desktop app's own: where the window was, and whether it has said that closing the window leaves it in the tray. |
| `desktop.lock`, `desktop.port` | The single-instance lock, and the loopback port a second launch hands its arguments to. |
| `secrets.json` | Only where the system has no secret store, readable by the owner alone. |

Passwords and sign-in tokens go in the macOS Keychain (service `WM Calendar`), the Secret Service on Linux (`secret-tool`, attribute `app` = `wm-calendar`), or `secrets.dat` on Windows, encrypted with DPAPI for the signed-in Windows account. On POSIX systems the data folder is readable by its owner alone.

Closing the window keeps the app running in the tray, or the menu bar on macOS, so reminders still ring. Quit from the tray menu, the File menu or Command-Q. On a Linux desktop with no tray, closing the window quits.

Notifications go through `osascript` on macOS, `notify-send` on Linux (with buttons where it supports `--action`) and the tray icon's balloon on Windows. A macOS notification has no buttons, and clicking it opens Script Editor rather than the app.

## Client ids

Google and Outlook sign-in need OAuth client ids, given as Gradle properties, in `local.properties`, or as environment variables of the same name. A build without one leaves that service out.

- `wmcalendar.googleDesktopClientId`: a Google OAuth client of type "Desktop app". The phone's iOS-type client does not work here.
- `wmcalendar.googleDesktopClientSecret`: that client's secret. Google requires it with a Desktop client's token request, but it is not secret in any real sense, since it ships inside the app.
- `wmcalendar.msClientId`: the same public client the phone uses, with `http://127.0.0.1/callback` added as a redirect under "Mobile and desktop applications". Microsoft ignores the port of a loopback redirect, so the one the app picks matches.

Sign-in opens the service's page in your browser, which returns to a one-time server on `127.0.0.1` at a port the system picks.
