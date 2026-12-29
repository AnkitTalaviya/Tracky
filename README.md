# Shift Tracker

An Android app that starts and ends your work shifts when you arrive at and leave work, reminds you
of planned shifts and works out your pay. Your data stays on the phone: there is no server and no
account. The app uses the internet only for the optional map.

Built with Kotlin, Jetpack Compose, Material 3, Room and DataStore. It runs on Android 8.0 (API 26)
and later. Automatic tracking also needs Google Play services. Without them, everything else works
and you clock in and out by hand.

## Open and run it

1. Install a current stable Android Studio that supports Android Gradle Plugin 9.5.
2. Choose **File > Open** and select this folder. Let the Gradle sync finish. It downloads the
   libraries and, if needed, Android SDK Platform 37.2.
3. Choose a device and press **Run**.
   - **Phone:** turn on Developer options and USB debugging, then connect it.
   - **Emulator:** in Device Manager, create one with a **Google Play** system image. Images without
     Google Play services cannot track automatically.

From a terminal, with `JAVA_HOME` set to a JDK 17 or later:

```
./gradlew installDebug        # Windows: gradlew.bat installDebug
```

A release build (`./gradlew assembleRelease`) is not signed. To make one you can install, use
**Build > Generate Signed App Bundle or APK**. Keep the signing key: updates that keep your shifts
must be signed with the same one. If you want to publish the app, first change `applicationId` in
`app/build.gradle.kts` to a name you own.

### If the sync fails with "PKIX path building failed"

An antivirus program such as Norton is probably inspecting encrypted connections, and Java does not
trust its certificate. On Windows, add this line to `C:\Users\<you>\.gradle\gradle.properties`:

```
systemProp.javax.net.ssl.trustStoreType=Windows-ROOT
```

If that is not enough, install a full JDK 17 or later and choose it in **Settings > Build,
Execution, Deployment > Build Tools > Gradle > Gradle JDK**.

## Set up a workplace

1. In **Workplaces**, tap **Add workplace** and enter a name.
2. Set the location. At work, tap **Use current location** and allow the *precise* location. From
   anywhere else, tap **Pick on a map**, then search for the shop or address, or tap the place. The map opens
   where you are, if the app may read your position. Tapping the symbol or name of a shop or cafe
   selects that place and fills in its name.
3. Adjust the radius if needed. 150 m suits most places. Below that, Android misses more arrivals.
   Tap **Save**.
4. In **Schedule**, tap **+** and then **Set a weekly shift**. Set your start and end times and choose
   your workdays. Arriving from an hour before the start until the end counts
   as coming to that shift.
5. On **Home**, tap **Turn on** and follow the steps. For background location, choose **Allow all
   the time**.

Arriving alone does nothing, because you may only be shopping. After 50 minutes you are asked whether
to start a shift, with the nearest full hour (11:00 if you came at 10:50) or a time of your own. When
you leave for longer than the grace period (15 minutes), you are asked the same about the end. If you
miss the question and leave after a long stay, you are asked whether to add the whole visit. Settings
lets you change the minimum stay, the grace period and the rounding, or let shifts start and end by
themselves. The exact arrival and departure times always stay with the shift.

## Schedule

**Schedule** is one calendar, by **Week** or **Month**. The arrows lead to the weeks and months ahead.
Tap a day to add a shift, or to change one.

- **+** adds the same shift to as many days as you like: tap them in the calendar and set the hours once.
- A shift takes place once, or every week on the days you choose, for good or until the end of a month.
- For a weekly shift, you can change or take off a single day without touching the other weeks.
- **Vacation, sick days and public holidays** are entered by tapping a day in the schedule. Choose
  the days and the paid hours. Weekly shifts do not count on these days, and are back if you delete the
  entry.

**Settings > Show my shifts in Google Calendar** also puts the schedule for the next 3 months into your
own Google calendar. The app writes it there and never reads or changes your other events. Change shifts in
the app: what you change in Google Calendar is put back.

**Plan with a co-worker** (the people icon) shows both your shifts in one schedule, through a Google
calendar you share. One of you creates it at calendar.google.com and lets the other make changes to
events. Then both choose it in the app. Each phone writes only its own shifts, 13 weeks ahead. A
co-worker without the app can add events to the calendar by hand.

A shift that takes place once also has these features:

- It can remind you by notification or by alarm, as long before the start as you choose. An alarm
  rings for up to 5 minutes, or until you stop it.
- Reminders need notifications. To be on time, they also need **Alarms & reminders**, which Android
  leaves off for new apps. The app shows what is missing and opens the right setting.
- It counts as scheduled for automatic tracking.
- If it passes without a recorded shift, the app asks whether you worked it. It never assumes so.

## Language

The app is in English and German and follows the phone. On Android 13 and later, **Settings > Language**
sets it for this app alone. The currency and the first day of the week stay those of the phone's region.
CSV and JSON files keep English headings in every language, so that other programs can rely on them.

## Widget

**Settings > Add to home screen** adds a widget that clocks in and out. It starts at the workplace you
are at, the one scheduled now, or the one you used last. The notification that follows can undo it.

## Pay

Set the currency and your usual hourly rate in **Settings**. A workplace can have its own rate, which
is listed there too. When you change a rate, shifts already recorded keep their pay unless you choose
otherwise.

When you edit a shift, you can add an unpaid break, and extra pay as a percentage or an amount, for
example for a holiday. Pay is hours worked times hourly rate, plus extra pay, before tax.

Two things in **Settings > Pay** are optional:

- **Automatic extra pay** adds a percentage for night work, Sundays or overtime to every shift. If two
  apply to the same hour, both are added.
- **Pay period** is the time one payslip covers, such as every 2 weeks or from the 16th to the 15th. Home
  and History then add up that period instead of the calendar month.

## History

**History** lists one shift per row with its hours and pay. Choose a week, a month, a year or everything, pick
one workplace or all of them, and tap **Newest first** to turn the order around. With one workplace
chosen, the shifts become a table of date, hours and pay with the total below. Tap **Date** to sort it.
The totals always match the shifts shown, and the share button starts with the same period and
workplace.

The magnifier searches the workplaces, notes and dates of all time. Vacation, sick days and public
holidays are listed with their pay, but apart from the hours worked.

## Export, back up and restore

- **Shifts:** the share button in **History** creates a PDF, Excel, CSV or JSON file for any period.
  Send it straight to another app or save it. Pay is left out unless you turn on **Include pay**.
- **Google Drive:** **Settings > Back up to Google Drive** keeps one file in your Drive up to date after
  every change. Android's file picker asks once where to put it. The Drive app does the upload, so
  there is no extra login and no cost. **Restore a backup** can open that file on another phone.
- **Backup:** **Settings > Save a backup** writes everything you recorded and set up for work to one
  file: shifts, days off, workplaces, schedules, planned shifts and rates. A shift that is still running and the
  tracking settings are not in it. Keep the file somewhere other than the phone. The app reminds you
  once a month if there are new shifts.
- **Restore a backup** adds what is missing and deletes nothing, but it replaces the usual hourly rate
  and the currency. Restoring the same file twice changes nothing.
- **Send schedule and pay** shares the same file without your shifts, for example with a colleague.

## What to expect from automatic times

Android decides when to report an arrival or departure. It usually takes 2 to 3 minutes, and longer
when the phone has been lying still. Automatic times are therefore labelled as location-based
estimates. You can edit each one, and the detected and reported times are kept next to the saved one.

Tracking pauses, and the app says so, while location is off, a permission is missing, or Google
Location Accuracy is off. After a restart or an app update, it resumes by itself. After a **Force
stop**, Android keeps every app inactive until you open it again. Some manufacturers also stop
background apps to save battery. If arrivals are often missed, allow unrestricted battery use for
Shift Tracker in Android's settings.

## Manual checklist

Use a debug build. On an emulator, set positions under **Extended controls > Location** and open
Google Maps next to the app, because an idle emulator never looks for its location.

| Check | Steps | Expected |
|---|---|---|
| Manual shift | Without granting any permission, tap **Clock in**, then **Clock out**. | One shift in History, marked "Set by hand". **Undo** reverses each step. |
| Arrival | Turn on tracking while away, then go to the workplace. For a quick test, set **Minimum stay** to 10 minutes. | Home shows that you are there. After the minimum stay, a notification offers the nearest full hour and **Custom start**. The app does not open. |
| Short visit | Leave before the minimum stay is over. | No notification and no shift. |
| Missed question | Stay longer than the minimum, ignore the notification and leave. | After the grace period, you are asked whether to add the visit. |
| Departure and return | Leave, then return within the grace period. | Home shows the pending end, then drops it. The shift keeps running. |
| Departure | Leave and stay away longer than the grace period. | A notification offers the nearest full hour and **Custom end**. |
| Permission denied | Deny location, or set it to "Only while using the app". | Manual clocking works. Home says what is missing and how to fix it. |
| Notifications denied | Deny notifications, then arrive and stay. | Home asks the same questions. |
| Restart | Restart the phone during a shift, unlock it, wait two minutes, then leave. | The shift is still running, and leaving starts the grace period. |
| Duplicate events | Send the same arrival twice with the commands below. | Still one question. **Settings > Tracking log** lists the second one as ignored. |
| CSV export | **History > Export or send shifts**, choose CSV, save the file and open it in a spreadsheet. | One row per shift with times, sources, time zone, rate and pay. |
| PDF and Excel | On the same page, choose PDF or Excel and tap **Send to an app**. | Android's share sheet opens, and the app you choose receives the file. |
| Map | Tap **Pick on a map**, search for a shop, then tap the name of another one. | The map opens where you are. The pin and circle move to each place. **Use** puts its position and name into the workplace. |
| Reminder | Add a shift to the schedule 10 minutes ahead with an alarm 5 minutes before, and lock the phone. | The alarm rings on time, and **Stop** silences it. |
| Pay | Set an hourly rate of 20 and add a past shift of 3 hours. | History shows 60.00 for it. |
| Extra pay | Edit that shift and add 25 percent extra. | The editor and History show 75.00, of which 15.00 is extra. |
| Day off | In **Schedule**, tap yesterday and save a sick day with 8 paid hours. | History lists it, with 8 hours of pay and no hours worked. |
| Automatic extra pay | Turn on Sunday work with 50 percent, without keeping earlier pay. | Shifts on a Sunday show the extra pay. |
| Workplace filter | In **History**, choose one workplace. | Only its shifts are listed, and the totals change with them. |
| Backup | Save a backup, then restore it on another phone, or here after **Delete all data**. | Shifts, workplaces, schedules, planned shifts and rates are back. |
| Google Drive backup | Turn it on, choose Drive, then add a shift and wait a minute. | The file in Drive shows a new time, and **Restore a backup** can read it. |
| Widget | Add the widget from **Settings**, then tap **Clock in** and **Clock out** on it. | The app shows the same shift. A notification offers **Undo** each time. |
| Delete everything | **Settings > Delete all data**. | The app is empty, and tracking is off. |

Debug builds can play events without moving the phone:

```
adb shell am broadcast -n com.shifttracker.app/.debug.SimulateGeofenceReceiver --es event arrive
adb shell am broadcast -n com.shifttracker.app/.debug.SimulateGeofenceReceiver --es event leave
```

Add `--ei minutesAgo 20` for an event that is reported late, or `--el workplace 2` for a workplace
other than the first.

## What needs a real phone

An emulator with Google Play services covers permissions, real geofence events from simulated
positions, restarts and notifications. It cannot show:

- how late or how reliably arrivals and departures are reported in your building, on your route and
  with your phone's Wi-Fi, mobile network and GPS
- battery use over a working day
- how loud the alarm is, and what your Do Not Disturb settings let through
- battery-saving rules of manufacturers such as Samsung, Xiaomi or OnePlus
- events after the phone has been in deep sleep for hours

Try it for a few working days and compare it with your real times before relying on it.

## Tests

```
./gradlew testDebugUnitTest              # rules, exports, random schedules and damaged files, no device needed
./gradlew connectedDebugAndroidTest      # tracking, database, backup, security and screens. ERASES the app on the device
./gradlew lintDebug
```

The device tests delete the app's data and uninstall it. Use an emulator, not the phone that holds
your shifts.

## How the code is organised

All packages are below `app/src/main/java/com/shifttracker/app`.

| Package | Contents |
|---|---|
| `model` | Workplaces, schedules, shifts and tracking state |
| `domain` | Rules without Android code: schedules, planned shifts, pay, what a geofence event means, history |
| `data` | Room database and DataStore settings |
| `tracking` | `ShiftEngine`, the only place that starts and ends shifts, plus geofence registration and recovery |
| `plans` | Planned shifts, their reminders and alarm, and the schedule and pay file |
| `pay` | Currency and hourly rates |
| `notifications` | Notifications with their actions |
| `export` | PDF, Excel, CSV and JSON files |
| `ui` | Compose screens |

Times are stored as instants together with the time zone of the shift, so durations stay correct when
the clocks change. Whenever you change a database table, raise the version in `AppDatabase` and add a
migration, so that updates keep existing shifts. Room writes each version to `app/schemas`.

## Privacy

The app stores workplaces, schedules, planned shifts, hourly rates, shifts, and a 60-day log of arrival and departure events for
troubleshooting. It never stores your position in between, and it is excluded from Android's cloud
backup. Exports go only where you save or send them. A Google Drive backup, if you turn it on, goes
to your own Drive through the Drive app. To move to a new phone, restore a backup there.

The app uses the internet only when you open the map or search on it. The map comes from
[OpenFreeMap](https://openfreemap.org), which needs no key or account and sees the area you look at.
Searches go to [Photon](https://photon.komoot.io), which also gets the rough position of the map. If it
finds nothing, the phone's address service, usually Google's, is asked. Your shifts and pay are never part of that.

If you show your shifts in Google Calendar, workplace names and coming shift times go into that calendar.
If you plan with a co-worker, your name, workplace names and coming shift times go into the calendar
you chose, which your calendar account synchronises. Pay, notes and recorded shifts do not.

Google Play services does the watching on the phone. How Google handles Location Accuracy is up to
your Google settings.
