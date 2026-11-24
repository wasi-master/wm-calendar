# Security

Please report a vulnerability privately, through [GitHub's private reporting](https://github.com/wasi-master/wm-calendar/security/advisories/new). Do not open a public issue. Only the latest release gets fixes.

## What WM Calendar keeps, and where

- Events, tasks, habits and countdowns live in the app's own SQLite database on the phone. Nothing is sent anywhere unless you connect an account, subscribe to a calendar, turn on the weather or turn on AI reading.
- CalDAV passwords and Google and Microsoft sign-in tokens are encrypted with a key held by Android's keystore, which never leaves the phone. They are left out of backups, and removing an account removes them.
- Google and Microsoft sign-in happens on the service's own page in the browser. WM Calendar never sees those passwords.
- Backups are plain .ics files and settings in a zip, unencrypted, in a folder you choose. Treat them as you would the calendar itself.

## What leaves the phone

- To a calendar account you connect: the events in the calendars you sync with it.
- To Open-Meteo, when the weather is on: the coordinates of the place you chose by name. Never the phone's location.
- To the model you chose, when AI reading is on: the sentence typed into quick add, today's date and the time zone.
- To other apps: the bridges in [BRIDGES.md](BRIDGES.md). The suite's own provider answers only apps signed with the same key, and other apps ask before they read.

## Limits you should know

- **The database is not encrypted at rest.** It relies on Android's app sandbox and the phone's own storage encryption. A rooted or compromised phone can read it.
- **Reminders keep event details off the lock screen** by default. Turning that on (Settings, Notifications) shows titles to anyone holding the phone.
- **No third-party audit** has been done.
