# WM Calendar

WM Calendar is the fourth app in the WM suite, after WM Keyboard, WM Pass and WM Translate. It is an Android calendar, free under the MIT licence, with no ads and no tracking.

It is in early development. This file lists what works today.

## Views

- Month, as pages that swipe, with spans across days, lanes and "+N" when a day is full.
- Week, three days and one day, all one grid that morphs between them. Pinch to change the hour height. A second time zone can sit beside the hours.
- Schedule, a list of what is coming.
- Year, a heat map of busy days.
- Day dial: the day's events as arcs on a 24-hour clock face, with a hand at the current time. Swipe sideways for the next day (Settings, Navigation, to add it to the views).

## Making and changing events

- Long-press a day or an empty hour to make an event there. Drag an event to move it, across days and into the all-day strip, or drag its edge to change its length.
- Repeating events follow RFC 5545. A change to one asks whether it applies to this occurrence, this and the following ones, or all of them, and says how many it touches first.
- Every change can be undone, and each event keeps its own history of changes.
- Search covers every event ever saved, not only recent ones.

## Quick add

- Type an event the way you would say it: "Lunch with Sam tomorrow at 1 for an hour at Cafe Luna", "Standup every weekday at 9:30", "Dentist 3/4 remind me 1 day before". The words read as a date, a time, a length, a repeat, a reminder or a place light up as you type, and what will be saved shows underneath with the calendar it goes to.
- It reads English, German, Spanish and French, on the phone, with nothing sent anywhere. It can follow the phone's language or read any of the four (Settings, Creating and editing).
- A date that could be read two ways, like 3/4, offers the other reading. With no time given, it offers the next free stretches in your working hours. Past titles that start with what you typed come up with how long they ran and where.
- Save what you type often as a template; long-press a template to delete it. More details opens the full editor with everything filled in.
- The microphone button takes speech through WM Keyboard's recogniser when it is installed, otherwise the phone's.
- Quick add opens from a long press on the new-event button (Settings, Navigation and layout, to swap it with a tap), from the app icon's menu, from text shared to WM Calendar, and from "Add to calendar" in other apps' text selection menu.
- **AI reading** is off unless you turn it on (Settings, Creating and editing, AI reading). Then Ask AI sends the sentence to a model, and its reading shows beside the phone's for you to pick. The model can be the one already set up in WM Keyboard, so there is one key to keep, or your own: Claude, OpenAI, Gemini, Grok, DeepSeek, a local Ollama or LM Studio, any OpenAI-compatible service, or your own server. Only the text you typed, today's date and your time zone are sent. Sharing from WM Keyboard needs a WM Keyboard version that offers it to WM Calendar; until then WM Calendar says so.

## Invitations

- An event someone else organises, with you on the guest list, shows who sent it and Yes, Maybe and No. The answer goes back the way the event came: Google and Outlook tell the organiser, a CalDAV server with scheduling (iCloud, Fastmail, Nextcloud and most others) sends the reply, and on the phone's own calendars the account's sync does. Every answer can be undone.
- **Invitations** in the side menu lists everything still waiting for an answer, with a count.
- Opening an invitation file (the .ics attached to an invitation email) shows what it is: a new invitation to add and answer, an update with what moved (time, place, guests…), a cancellation to remove, or a guest's answer to record. When the event lives only on this phone, the answer can go to the organiser by email: the mail app opens with the reply attached, and you send it.
- Calendar spam arrives as invitations that services add by themselves. **Hold back invitations from strangers** (Settings, Creating and editing) keeps unanswered invitations from senders you have not trusted out of the calendar until you look at them. A sender can be trusted, or blocked so their invitations never show. Blocking sends nothing, since even a No tells a spammer the address is read. Saying yes or maybe trusts the sender; an entry like @example.com covers a whole domain.
- WM Calendar knows which guest is you from your accounts' addresses; any other address invitations reach you at can be added under Invitations.

## Tasks, habits and countdowns

- **Tasks** (side menu) are grouped as overdue, today, tomorrow, this week, later, no date and done. Type in the field at the top to add one. A task can have notes, a date with or without a time, a priority, a repeat, a reminder and subtasks. Ticking a repeating task moves it to its next date. The same tasks can be shown as a board of to do, doing and done.
- Dated tasks show on their day in every view with their box, struck through once done (Settings, Tasks, habits and countdowns).
- **Plan the day** lays out the day's events with the free time between them inside your working hours. Pick tasks and tap a free stretch, or Fit, and they are put there, each as long as the task length setting.
- Lists from **OpenTasks** and **Tasks.org** can show here (Calendars, Task apps). Ticks and changes made here go back to the app.
- **Habits**: every day, on chosen weekdays, or a number of times a week, with a target count for things like glasses of water. Hold today's ring to check in, so a brushed tap does not count. The last days can be filled in or cleared with a tap. Each habit shows its streak and its best, and streak milestones are marked once each.
- **Countdowns** to trips, deadlines and dates that come round every year. Any event's menu has Count down to this.
- Three more widgets: **Tasks**, ticked from the home screen; **Countdown**; and **Habits**, checked in with a tap.
- Backups carry habits with every check-in, and countdowns.

## Weather, holidays and working days

- **Weather** in month cells and on each event: sixteen days of forecast from Open-Meteo for a place you choose by name. The phone's location is never asked for, and only that place's coordinates are sent (Settings, Weather, moon and other calendars).
- **Public holidays** for any country, from Calendars, add, Public holidays. Holiday days get a dot in the month.
- A repeating event can **skip holidays**, skip holidays and weekends, or **move to the working day after or before**. The result is written into the event as ordinary skipped and moved occurrences, so other calendar apps show the same days. When a holiday calendar changes, the events that follow it are moved again.

## Widgets and shortcuts

- Home-screen widgets (three more under Tasks, habits and countdowns): **Schedule** (the coming days, event by event, with a button for a new event), **Today**, **Next event** (with how long until it) and **Month** (today ringed, days with events marked, each day opens there). They follow the theme's colours, light and dark, with a solid, see-through or no backdrop and their own text size (Settings, Widgets). They redraw at every change, every quarter hour, at midnight and when the clock or time zone changes.
- Two Quick Settings tiles: **New event**, and **Next event**, which shows the next event's name and how soon it starts.
- Long-press the app icon for New event, Quick add, Today and Search.

## Making it yours

- **Theme studio** (Settings, Look and theme): ready-made looks (Wallpaper, Paper, Midnight, Forest, Terminal, Sunrise), any accent colour at all, a true-black theme, typeface, corner roundness and how events are drawn, with a small calendar above that changes as you do. Every change can be undone. A look can be saved as a `.wmtheme` file and opened on another phone; opening one changes only the look.
- **Calendar sets** in the side menu: save which calendars are shown as "Work" or "Family" and switch with one tap.
- Views can be switched from the month name at the top or from a bar along the bottom. Pinching sideways moves between year, month, week, three days and day.
- The new-event button can sit on the right, the left or in the middle, for when something else on the screen covers it.

## Insights, time zones and places

- **Insights** (side menu) says where the time went in a week, a month, a quarter or a year: hours of events, how many had guests, the fullest day and tasks done, against the same stretch before it. Bars show hours per calendar and per weekday, and a grid shows which hours of which days fill up. Free-time markers, cancelled events and declined invitations are left out.
- **Time zones** lays zones side by side for a day. Tap an hour and every zone shows what time that is there, with its working hours lit; New event at that hour opens the editor.
- **Places** lists where events are, most visited first, each opening in the phone's map app, with the next event there one tap away.
- Hold Ctrl while dropping a dragged event to leave the original and put a copy where it lands, or turn on Dragging copies events (Settings, Day and week views) to always copy.

## Help that reads the calendar

- **While you were away.** When a sync, an import or an invitation added, moved, cancelled or took away events since you last looked, one line at the top of the calendar says so ("While you were away: 3 moved, 1 new"). Tap it for the list, each opening its event; Seen puts it away. For a day after something else moves an event, a dashed outline stays in the day and week views where it used to be. Both can be turned off (Settings, General; Settings, Day and week views).
- **Look back** (side menu, or Ctrl+K) shows the calendar as it was before any change the history holds. A slider and Earlier and Later step through the changes one at a time, with what each was ("Before “Move Gym”, Tue 14:02"). Nothing can be changed while looking back.
- **Moving a run of events.** After you drag an event that others followed with no break, a button offers to move them by the same amount, as one change. With a keyboard, hold Shift while dropping to move the run at once. Moving them without asking, and how long a break still counts, are under Settings, Day and week views. Only your own events move; invitations from others stay put.
- **Running late.** A reminder has a Late button (10 minutes, or what you set). It pushes the event and your own back-to-back events after it later, which can be undone in the app, and when there are guests it starts an email to them for you to send or not.
- **Join and Dial in.** A Zoom, Meet, Teams, Webex, Whereby, Jitsi or other meeting link in an event becomes a Join button in its details and its reminder. A dial-in number with its meeting code becomes one Dial in that sends the code after the number.
- **The event's own time zone.** An event set in another time zone shows its time there too ("10:00 in Europe/London"), and says when it falls in your night (Settings, Creating and editing, Invitations, for the hours).
- **Repeating events.** When most recent meetings of a weekly event were moved to the same other day and time, its details say so and offer to move the series there from the next meeting on. When you declined or never answered the last six of an invitation, they offer to decline the rest. Insights lists every such series.
- **Your usual week**, off at first: the hours you are usually busy, drawn faintly behind the day and week grid, learned from the eight weeks before (Settings, Day and week views).
- **Share free times** (side menu) writes your free times over the next days as text, in the other person's time zone with yours beside it, to copy or share. It uses your working hours and leaves out days off. No booking page and no server.
- **Search reads dates.** "dentist last year", "meetings with Sam in March", "gym this week" and "standup last 3 weeks" search those days only. An exact date in your language ("3 March") works too.
- **Pictures.** Share a screenshot or a photo of a poster or ticket to WM Calendar, or tap the scanner button in quick add, and WM Keyboard's text reader reads it on the phone; quick add takes the text from there. It needs a WM Keyboard that shares its reader (see BRIDGES.md).
- **Leaving on time**, off at first: a reminder when it is time to set off, from the distance between where you will be (the last event before, or where you start the day) and where the event is, on foot, by bike, by bus or by car, with time to spare. Your location is never read. Places written as coordinates or map links work as they are; looking up written addresses sends them to Open-Meteo's place search, and is a separate switch (Settings, Notifications).
- **Weather at the event's place**, off at first: the forecast for the hour an event starts, where it happens, in its reminder.
- **Wake me before my first event**, off at first: an alarm on the days that have something on, 90 minutes (or what you set) before the first event, never later than 10:00 (or what you set), every day or only working days.

## Big screens, keyboard and mouse

- In a wide window (a tablet, an unfolded foldable, a desktop window) the side menu stays open beside the calendar, and an event's details open in a pane at the side instead of over the calendar (Settings, Navigation and layout, to turn the pane off).
- With a keyboard: T goes to today, the arrow keys page back and on, N makes a new event, Q opens quick add, / searches, D, 3, W, M, Y and A switch views, Ctrl+Z undoes and Ctrl+, opens settings. Every key can be changed or taken away (Settings, Navigation and layout, Keyboard shortcuts), and Tasks and Invitations can be given keys of their own.
- **Ctrl+K** finds any command by typing: views, screens, settings pages, showing or hiding a calendar. A date typed there ("dec 3", "next friday") jumps to it, and anything else can be added as an event through quick add.
- With a mouse, the pointer turns into a hand over events, and a right click opens a menu: open, edit, duplicate or delete an event, or make one in the slot under the pointer.
- Text dragged in from another window opens quick add with it; a calendar file dragged in opens the import.

## Reminders

WM Calendar rings its own reminders instead of leaving them to the system.

- Each reminder is recorded once, so a restart, a time zone change or a sync can never ring it twice.
- The next eight are set with Android's exact alarms. A copy of the next 64 is kept where the phone can read it before it is unlocked, so a phone that restarted overnight still rings in the morning.
- A check runs every hour. A reminder whose moment passed while nothing could ring it is shown as late, with the time it was due.
- A reminder can be a notification, an alarm that rings until answered, or a full screen alarm. Snooze lengths are set in Settings, Notifications.

**Reminder Health** (Settings, Notifications) reads every switch on the phone that can silence or delay a reminder: notification permission, reminder types turned off, exact alarms, full screen permission, battery optimisation, background restriction and Android's standby ranking. Each one opens the system screen that fixes it. On phones whose maker adds its own app killer, it links to the steps for that maker. It can send a real test reminder and shows how late it rang, and it lists the next reminders and what rang recently.

## This phone's calendars

- Calendars from the phone's accounts (Google, Samsung, Outlook, DAVx5 and the rest) show alongside the ones here, with search, history and reminders like any other. Events made or changed here go back to their account, so its own sync carries them on.
- One calendar reaching the phone two ways (Google's sync and a subscription, or Google and DAVx5) is shown once. The other copy is kept hidden under Calendars, Hidden copies, where you can switch which copy is used.
- An invitation that sits in two of your calendars is drawn once (Settings, Sync and subscriptions).
- Where another calendar app already rings these calendars' reminders, WM Calendar asks once which of the two should, so nothing rings twice.
- Birthdays and anniversaries from contacts can show as a calendar of their own, repeating every year.
- WM Calendar can be the phone's default calendar app: other apps' "add to calendar" opens its editor filled in, and links to an event or a day open here.

## Google and Microsoft accounts

- **Google Calendar and Google Tasks** connect directly from Calendars, add, Google account, without the phone's own Google sync. **Outlook.com and Microsoft 365** calendars connect from Microsoft account. You sign in on the service's own page in your browser, and WM Calendar never sees the password. What it keeps is a sign-in token, encrypted on the phone and left out of backups.
- Changes come down as soon as the service reports them, using Google's sync tokens. If the service has forgotten where WM Calendar left off, everything is read again. Edits made here go up within seconds. A repeating event's changed and cancelled days come across both ways.
- A calendar that already reaches the phone through its Google sync is not shown twice. When you connect, you choose whether to use the direct connection or the phone's copy. The other copy stays hidden under Calendars, Hidden copies, where you can switch.
- Builds made without a client id for a service do not offer it. Anyone can bring their own client id from Google's or Microsoft's console, under "Use my own client id" on the sign-in page. That sign-in comes back to the phone's own loopback address.

## CalDAV accounts

- Connect Nextcloud, iCloud, Fastmail, mailbox.org, Posteo, Yahoo, Zoho, GMX, WEB.DE or any other CalDAV server from Calendars, add, CalDAV account. For a known service you type only your user name and password. For any other server the address is enough, because WM Calendar finds the calendars from it.
- It lists every calendar found and you choose which to add, and nothing is kept until you do. A calendar that already reaches the phone another way, through DAVx5 for example, is added as a hidden copy, so it is never shown twice.
- Edits made here go up within seconds. Changes on the server come down at each sync, asking only for what changed where the server allows it. A write never replaces a newer copy on the server without knowing. When an event was changed in both places, the edit made on this phone wins, and the server's version stays in the event's history.
- The password is kept encrypted on this phone, with a key that never leaves it, and is left out of Android's backups. Removing the account removes the password too.

## Other apps

- WM suite apps signed by the same developer can read events, read text the way quick add does, and add, delete and tick events and tasks, with every change undoable and in the event's history. Any other app can read and add once you allow it under Settings, Sync and accounts, Other apps.
- **Tasker**: an "Add to WM Calendar" action that takes a sentence the way quick add does, Tasker variables included, and adds an event or a task to the default calendar.
- Other apps can ask for a sync with the `com.wasimaster.wmcalendar.SYNC_NOW` broadcast.
- The calls and their answers are in [BRIDGES.md](BRIDGES.md).

## Files, subscriptions and backups

- **Import** any .ics file: from a mail, a browser, a file manager or Settings. Before anything is written it shows how many events the file holds, which are already here, and what will be added or updated. An event imported twice is not doubled, because events are matched by their ID. One Undo takes an import back.
- **Export** any calendar as an .ics file, or **share** one event, which other calendar apps can add.
- Files from Google, Outlook, Apple, Thunderbird and Nextcloud read correctly, including Outlook's Windows time zone names and vendor-prefixed zone names. What WM Calendar does not use itself (extra attendee details, vendor properties, e-mail alarms) is kept and written back out unchanged.
- **Subscribe** to a calendar by its address (webcal or https): holidays, fixtures, a school's term dates, a published work calendar. The address is checked first, so you see the calendar's name and events before subscribing, and a link to a web page instead of a calendar says so. A Google Calendar embed link is turned into its calendar file. Each subscription has its own refresh interval, and is only downloaded again when the server says it changed. Its events do not ring unless you ask them to.
- If a subscription's file suddenly loses most of its events, the old copy is kept until you choose; a server's bad day does not empty a calendar.
- **Sync Health** (Settings, Sync and subscriptions) shows for each subscription and online account when it last came in, what went wrong if anything, when it is next due, and a log of every run. A failing one waits longer each time before trying again.
- **Backups** go to a folder you choose, daily or weekly, keeping as many as you set. Each backup is a zip of plain .ics files plus your settings, so it opens in any calendar app. Each copy is read back and checked before older ones are deleted. Restoring brings calendars back into calendars of the same name and leaves everything already here alone.

## First run

A single page asks for what reminders need, which calendar new events go to, and how many settings to show. Each part can be skipped and changed later.

## Building

```bash
./gradlew :app:assembleDebug
```

The shared suite libraries live in the `vendor/wm-suite` submodule.

Online accounts need client ids, given as Gradle properties (or in `local.properties`):

- `wmcalendar.googleClientId`: an iOS-type OAuth client. Google sends the sign-in back on its reversed id, which the build registers.
- `wmcalendar.msClientId`: a public client with the redirect `wmcalendar://oauth`.

Other builds:

- `-Pwmcalendar.fdroid=true` for F-Droid. Its recipe is `packaging/fdroid/com.wasimaster.wmcalendar.yml`, and the store text is under `fastlane/`. The recipe builds the `vendor/wm-suite` submodule too, so the suite commit it points at has to be published first.
- `-Pwmcalendar.offline=true` leaves out the INTERNET permission: local, phone, contacts and file calendars only.
