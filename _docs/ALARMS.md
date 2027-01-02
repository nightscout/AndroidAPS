# Alarms and notifications

What AAPS uses to tell the user something, where each one is shown and who uses it. Written 2026-11-21 from the code
on branch `eversense`. The counts and lists of users change quickly: re-derive them with the commands at the end
before you plan work from them.

Sections 1 to 5 describe the code as it is. Section 6 is the target design, decided on 2026-11-21 and not built.
How a pump alert works is in `PUMP_DESIGN.md` (sections 2 and 8). How a CGM raises its alarms is in `CGM_DESIGN.md`
(section 5).

## 1. The kinds, and how each is used

| # | Kind | API | What the user gets | Sound | Platforms | Used by |
|---|---|---|---|---|---|---|
| 1 | **In-app notification card** | `NotificationManager.post(NotificationId, text, level, sound?)` | A card in the overview list. Levels: URGENT, IMPORTANT, NORMAL, LOW, INFO, ANNOUNCEMENT | Only URGENT **with** a sound: a rising volume and the alarm screen | Android, iOS, desktop | Most modules; on 2026-11-21 about 70 files in 28 modules, most of them in core, DanaR, DanaRS, sync and constraints |
| 2 | **Alerts** | `Alerts.raise(Alert)`. Severity CRITICAL, WARNING or INFO; lifetime CONDITION or EVENT | A card. CRITICAL: the alarm screen, or its Android notification while that screen is not up. WARNING: one Android notification with one sound. Dismiss and Silence, see "Dismiss and Silence" in section 6; both survive a restart; the watch is told | CRITICAL rings until answered, WARNING once | Android, iOS, desktop (since 2026-11-24) | Carelevo, the `runAlarm` shim (row 3), the BG alarms, Nightscout announcements, and the core's own alarms (step 4: `CoreAlert`) |
| 3 | **App alarms** | `UiInteraction.runAlarm(...)`. Now a shim: it raises an EVENT alert with the source `"aaps"` | As row 2: the alarm screen until it is answered | `BOLUS_ERROR`, `EAT_REMINDER`, `ALARM` | Android, iOS, desktop | A command that failed (overview, main activity), an insulin change not written, the eat reminder, the automation reminder, and the drivers' own alarms: DanaR v2, DanaRS, Diaconn, EOPatch, Medtronic, Omnipod Dash and Eros |
| 4 | **Local alerts** | `LocalAlertUtils` | **Pump unreachable** as a CRITICAL alert since step 4 (also an SMS) | `ALARM` | Android, iOS, desktop | Core |
| 5 | **Nightscout announcements** | `NsIncomingDataProcessor` | A careportal announcement as a WARNING alert (source `"nightscout"`), when "NS announcements" is on. Nightscout's level 1 and 2 alarms were removed on 2026-11-23 (step 3) | One chime | Android, iOS, desktop | NS client |
| 6 | **Automation** | `ActionNotification`, `ActionAlarm`, `ActionSendSMS` | A card (`AUTOMATION_MESSAGE`); an alarm (a reminder, then row 3); an SMS | The alarm only | Android, iOS (a booked alert since 2026-11-22) | The user's rules |
| 7 | **Loop notifier** | `LoopNotifier` (`AndroidLoopNotifier`, `IosLoopNotifier`, `DesktopLoopNotifier`) | A system notification: the open-loop suggestion. Carbs required is an alert since step 6 | The channel's sound; silent while Do Not Disturb is on and its override is off | Android, iOS, desktop (a card) | Loop |
| 8 | **Ongoing notification** | `NotificationHolder`, `PersistentNotificationPlugin` | The permanent notification of the foreground service, with BG, IOB and the loop status | None | Android | Services, the persistent notification plugin |
| 9 | **Eat reminder countdown** | `AndroidEatReminderAlarm`, `IosEatReminderAlarm` | A quiet countdown notification, then the alarm (row 3) with "+5 min" | At the end | Android, iOS, watch | The wizard's "time to eat" |
| 10 | **Watch** | `PhoneAlarmWatch`, `DataHandlerWear`, `EatReminderWatch` | The phone's alarm on the watch with Dismiss and Silence, the bolus progress, open-loop suggestions, the eat timer | The watch's channels | Wear OS | Rows 2, 3, 7 and 9 |
| 11 | **A driver's own notification** | The Insight `ALERT_CHANNEL_ID` | Insight alerts on a channel of their own | Its own | Android | Insight (an exception to `PUMP_DRIVER_ACCEPTANCE.md` A2) |
| 12 | **Short messages** | `ToastUtils`, snackbars | A message that goes away by itself, with no history | None | Android; iOS for snackbars | Screens, the result of an action |

## 2. How an in-app card reaches the Android tray

`AndroidSystemNotificationPlatform` decides it for each card:

| Card | What Android shows |
|---|---|
| The card of an alert (`NotificationId.ALERT`) | Nothing. An alert that waits for an answer has a notification of its own, posted by `AndroidAlertPlatform` (section 6, "One place at a time"), and one that was answered has none. Only a kind set to Silent and an INFO alert have their card in the tray, without a sound, as the last row says |
| Any other URGENT card with a sound (the drivers not on alerts yet, the plugin cards) | A **silent** notification on an alarm channel. The sound comes from `AlarmSoundPlayer`, with a rising volume, so the user is not alerted twice for one alarm |
| Any other card | Shown in the tray when "Show AAPS cards in the Android notification bar" (`BooleanKey.AlertCardsInNotificationBar`, on by default; called "Raise urgent alarms as Android notifications" until 2026-12-20) is on **and** the card has no buttons, **at any level**. A card with buttons is answered in the app |

**A card in the tray makes a sound.** The tray channel `AndroidAPS-Overview` is created with HIGH importance and no
`setSound(null)`, and the notification has priority MAX: the phone plays its default notification sound and shows a
heads-up, for a card of any level, INFO included (checked on a Pixel, 2026-11-21: `mImportance=4`,
`mSound=.../notification_sound`). The setting's name says "urgent" and the code comment says "no-sound, visual
only", but neither is true: the 2017 version sent only URGENT cards to the tray, and its level check is gone.
The card of an alert (`NotificationId.ALERT`) is the exception since 2026-11-22: it made no sound in the tray, because
the alert core already decides what is heard. Since 2026-12-17 it is in the tray only as the table above says: a
WARNING alert had two entries there, its chime and its card.

## 3. Android notification channels

| Channel | Created in | Importance | Used for |
|---|---|---|---|
| Notifications | `AndroidSystemNotificationPlatform`, `SettingsUnreadableNotification` | HIGH | Cards in the tray; "settings unreadable" at the start |
| Alarm: standard, bolus error, error, urgent, eat reminder | `AlarmNotificationManager` (one per `AlarmSound`, in one group) | HIGH | Sounding cards and alerts |
| Alarm silent, silent urgent | `AlarmNotificationManager` | HIGH | The same, while Do Not Disturb is on and its override is off (`DoNotDisturbRule`) |
| Ongoing | `NotificationHolderImpl` | HIGH | The foreground service and the status notification |
| Loop, loop silent | `AndroidLoopNotifier` | HIGH | The open-loop suggestion |
| Eat reminder | `AndroidEatReminderAlarm` | LOW | The countdown |
| Insight alert | `InsightPlugin` | HIGH | Insight's own alerts |
| Watch: phone alarm (and silent), bolus progress (and silent), open loop, eat reminder (and silent), the service | The wear module | HIGH or LOW | On the watch |

## 4. iOS

| Class | What it does |
|---|---|
| `IosSystemNotificationPlatform` | Gives a card its sound while the app is in the background |
| `IosAlertPlatform` | Shows the alarm screen, chimes, and schedules the ring after a silence as a local notification, because a suspended app runs no timer |
| `IosAlarmSoundPlayer` | Plays the alarm sounds |
| `IosMissedReadingAlarm` | The missed BG readings alarm |
| `IosEatReminderAlarm` | The eat reminder |
| `IosLoopNotifier` | The loop's notifications |

The desktop runs the same alert core since 2026-11-24 (step 4), with `DesktopAlertPlatform`: the shared alarm screen
drawn by the window, a tray message and a beep for a WARNING, and the core's own timers for a silence and a booking,
which ring only while the app runs. Its only sound is the system beep.

## 5. What is not uniform yet

- **Pump alerts are new.** Only Carelevo and the `runAlarm` shim use them. Seven drivers still ring through
  `runAlarm`, and Insight has its own channel. Each driver moves when it is next reworked (`PUMP_DESIGN.md`, section 5).
- **Some cards ring outside the alert path.** Plugin start failed, plugin work failed and the drivers'
  own cards are URGENT cards with a sound, not alerts. The sound owner is the same (the notification list), but the
  silence is not: "mute all" stops them all, while an alert's silence is for that alert only and it rings again after
  30 minutes. The two plugin cards stay so (decided 2026-11-24): `PluginBase` posts them, and about 50 plugins would
  have to pass the alert core to it.
- **Every card in the tray makes a sound** (section 2): any card without buttons, at any level, dings with the
  phone's notification sound while the tray setting is on. Only the cards of alerts do not.
- **The alarm screen over another app (Android).** Android does not let an app in the background put a screen over
  another app (#5338): the alarm rings, its notification pops up with Dismiss and Silence, and the alarm screen shows
  when AAPS is opened. On a locked phone the screen wake brings it up. Since 2026-11-22 the user can allow "Display over other
  apps" (Settings > Alerts), and then the alarm screen opens at once also over another app (checked on the
  Pixel, Android 16: `BAL_ALLOW_SAW_PERMISSION`). It is optional, but recommended since 2026-11-26: the permissions
  sheet lists it as "Recommended" with "Not now" (`PermissionGroup.optional`). Declined, it no longer opens the sheet
  by itself, and stays in the list and under Alerts.
- **Eversense** raises its transmitter's alarms as alerts since 2026-11-24 (step 5), sorted by what they do to
  dosing. Its glucose alarms went: AAPS's own BG alarms raise those.
- **Nightscout alarms** were the glucose alarms of an AAPSClient until 2026-11-23. Every phone has its own BG alarms
  now, so they were removed (step 3).

## 6. Target design (decided 2026-11-21, not built)

### Three ways to tell the user something

| Tier | For | API | Noise |
|---|---|---|---|
| **Alert** | The user must notice it and answer | `Alerts` (named `PumpAlerts` until 2026-11-21) | Yes. The raiser gives the severity and the lifetime; the core picks the sound, the alarm screen, the watch, the silence and the announcement |
| **Card** | Information that stays until it is dismissed or ends | `NotificationManager.post`, without a sound | No |
| **Snackbar** | Feedback on an action, in the screen that is open | Event hoisting (see CLAUDE.md) | No |

The ongoing Android notification (the foreground service and the status) and the watch's channels stay what they
are: they show things, they do not warn.

### Levels

Alerts keep their three severities: CRITICAL, WARNING, INFO. The list of cards has four levels instead of six:

| Level | Who makes it | Colour | Sound | Android tray |
|---|---|---|---|---|
| **URGENT** ("Critical") | Only the alert core: the card of a CRITICAL alert | red | The alarm, until answered | Alarm channel (HIGH) |
| **IMPORTANT** ("Warning") | The card of a WARNING alert, or a silent card from code | orange | One chime, only for an alert | The only level in the tray, silent |
| **NORMAL** | Code; the card of an INFO alert | salmon | None | No |
| **INFO** | Code: good news, done, information | green | None | No |

- **LOW** goes into NORMAL: its colour can hardly be told from NORMAL's, and it had 6 ids and 3 posts.
- **ANNOUNCEMENT** goes: its only user, the Nightscout announcement, becomes a WARNING alert.
- **IMPORTANT gets orange.** Today URGENT and IMPORTANT are the same red and differ only by the word; with orange the
  user sees at once whether something rings or only needs to be done soon. Orange is free once ANNOUNCEMENT goes.

### The alert core

- **One core, named `Alerts`.** `PumpAlerts` was renamed (`Alerts`, `Alert`, `AlertSeverity`, `AlertAction`,
  `AlertPlatform`, in `core.interfaces.alerts` and `implementation.alerts`; done 2026-11-21): it carries pumps, CGMs,
  BG alarms, core errors, the eat reminder and automation, not only pumps. This reverses decision 4 of
  `PUMP_DESIGN.md`. The stored key of the silences keeps its first name, `pump_alert_silences`.
- **A silence length per alert, and the user's choice of it.** A high can wait an hour or two, an urgent low 15
  minutes. Built 2026-11-22: the alarm screen of an alert that lasts (CONDITION) has a row of lengths, 15 min, 30 min,
  1 h, 2 h and 4 h, with 30 min picked, and its two Silence buttons use the one picked. A protected kind offers only
  15 and 30 min, and the core never silences it for longer than 30 min, whoever asks. A swipe, the watch and the card
  silence for 30 min. One of the app's own alarms ends when it is answered, so it has no row. The alert's own
  default (a high longer, an urgent low shorter) comes with the BG alarms, its first user.
  Changed 2026-11-26 (the user: "you have to decide upfront snooze time"): one button per length, 15 min, 30 min and
  1 h (a protected kind 15 and 30), and one tap silences and closes; no row to pick from, no Mute 5 min. A BG alarm
  adds "On every phone", a checkbox for those buttons, and "Pause all BG alarms for 1 h", a pause of this phone
  that never takes urgent low (`AlertScreen`; it was "Silence all BG alarms" until 2026-11-27, when the user found
  the buttons unclear: "silence" is now for this alarm only). A rule has no silence length any more: where there is no button (a
  swipe, the watch, Mute), the BG kind decides (`BgAlert.silenceMinutes`: urgent low 15 min, lows and missed
  readings 30 min, highs 1 h). The pause planned ahead is only "Pause all BG alarms" on the BG alarms screen.
  Changed 2026-12-17: Dismiss next to the lengths, and no "On every phone" any more (the next point).
- **Dismiss and Silence** (decided 2026-12-17, the user: "silence = current phone only, dismiss = everywhere, no
  checkbox"). Two answers, with the same meaning in every place:

  | | Silence, for a time | Dismiss |
  |---|---|---|
  | Alarm screen and Android notification of this phone | Go away | Go away |
  | Card in the list of this phone | Stays, without sound, and can still be dismissed | Goes away |
  | The other paired phones | Nothing changes, they ring on | Alarm screen, notification and card go away there too |
  | Rings again when it is still there | After the time, on this phone | After the kind's usual time (`BgAlert.silenceMinutes`), on every phone |

  - Dismiss on a client also stops the master's alarm. There is no exception for the master (decided 2026-12-17).
  - Where Dismiss is for every phone, its button has the small phone badge that the settings have after a shared setting
    (the user's idea, 2026-12-17): on the alarm screen and on the card in the list. The buttons of an Android notification
    take text only, so they have no badge. `Alerts.dismissesEverywhere` has the rule, the same one that sends the Dismiss.
  - **On the alarm screen the words say it too** (2026-12-31): "Dismiss on every phone", and "Silence this phone for" above
    the lengths. In two nights the user tapped the length 1 h on a client and thought that the master would stop as well. Without
    the other phones the button is only "Dismiss".
  - The user entry and the log tell which answer it was: Dismiss is `ERROR_DIALOG_OK`, a silence and the pause are
    `ERROR_DIALOG_MUTE`, and the note has the alarm and the text of the button. All three were `ERROR_DIALOG_OK`.
  - Dismiss is for the other phones only for a BG alarm, because only those ring on more than one phone. A pump's alert
    rings on the master, and a client has the announcement of it: two things, each answered on its own phone.
  - A protected kind (urgent low) keeps its quiet card after Dismiss, on every phone. It is quiet for 30 minutes at most.
  - An EVENT ends with Dismiss. Silence brings it back after 5 minutes.
  - A fault that lasts (a CONDITION of a pump or a CGM) has no Dismiss on the alarm screen and in the notification
    (`Alert.canDismiss`). Its own action, or its end, takes it away.
  - A swipe of the notification, on the phone and on the watch, is a Silence with no length: the kind's usual time, this
    phone only. An EVENT ends.

  | Place | Buttons |
  |---|---|
  | Alarm screen, BG alarm | Dismiss; Silence 15 min, 30 min, 1 h (urgent low: 15 and 30 min); "Pause all BG alarms for 1 h" |
  | Alarm screen, EVENT | Dismiss; Silence for 5 min |
  | Alarm screen, a fault that lasts | Its action; Silence 15 min, 30 min, 1 h (protected: 15 and 30 min) |
  | Notification and watch (`Alert.answers`) | BG alarm: Dismiss, 15 min, and 30 min for a WARNING. EVENT: Dismiss, 5 min. A fault that lasts: 15 and 30 min, and 5 min for a WARNING |
  | Card in the list | Dismiss. A tap on the card opens the alarm screen |

- **One place at a time** (Android, decided 2026-12-17, the user: "alarm appear only on one place depending on
  situation"). Before, one alarm was on the alarm screen and in a notification at the same time, and the list could open
  by itself over both.

  | Situation | Where the alarm is |
  |---|---|
  | AAPS is open, CRITICAL | The alarm screen only. If Android does not open it in 3 seconds, the notification |
  | AAPS in the background, or the phone locked | The notification, until the alarm screen opens |
  | The user leaves AAPS while it rings | The notification |
  | WARNING | One notification with the sound and the buttons, also while AAPS is open |
  | Answered | No notification. The list does not open by itself for it (`AapsNotification.opensList`) |

  - The core tells the platform which alerts wait for an answer (`AlertPlatform.ringing`), and `AndroidAlertPlatform` has
    one notification for each of them. A new text of the same alarm does not pop up or vibrate again.
  - The core also knows whose alarm screen is up (`Alerts.alarmScreen`). It closes when the alarm is answered in any other
    place: the notification, the watch, another phone.
  - The setting "Show AAPS cards in the Android notification bar" (until 2026-12-20 "Raise urgent alarms as Android
    notifications") has no effect on an alert that rings.
  - Not on iOS yet: every card still has a notification there, also while AAPS is open, so an alarm can be in two places.
    The buttons and their meaning are the same as on Android. The desktop is as before.
- **Scheduled alerts: ring at a time, unless cancelled before.** The platform books it in advance (a local
  notification on iOS, `AlarmManager` on Android), so it rings also when the app cannot run. It replaces four
  mechanisms of their own: `IosMissedReadingAlarm`, the eat reminder alarms, the automation reminder
  (`ReminderScheduler`, `TimerReminderReceiver`, `IosReminderScheduler`) and the ring after a silence on iOS.
  Built 2026-11-22 (`Alerts.schedule` and `unschedule`, `AlertPlatform.book` and `unbook`):
  - The core keeps each booking in memory and saved (`alert_bookings`), with its text but without its action, so it
    rings also after the process ended. A raiser whose alert has an action books it again at the app start, and
    the core raises a booking only after the app start, so the alert has it.
  - It is raised by its own timer while the app runs, by an exact alarm to `AlertWakeReceiver` on Android, and on
    iOS by a notification that rings by itself, followed by the real alert when the app comes to the front. A
    booking found more than 2 minutes late (the phone was off) is dropped. A kind the user made silent books no
    sound on iOS.
  - Moved onto it: the automation reminder (`AlertReminderScheduler`, Android and iOS) and the "time to eat" alarm
    (`EatReminderAlarm`, Android keeps its countdown notification). On iOS both are real alerts for the first time:
    card, alarm screen, announcement, and the user's Ring, Silent or Off. Its stored "the alarm rang" mark went:
    after the end time, Stop and +5 min silence its own alarm. The desktop, which runs the alert core since step 4,
    still has its own two timers for these, which post a card.
  - Not yet: the missed readings alarm moves with the BG alarms (step 2, stale data), and the iOS ring after a
    silence stays in `IosAlertPlatform.snoozed`, which already works.
- **The announcement is written under the alert's own source.** Today every alert is written through `PumpSync` with
  the active pump's type and serial, also the app's own alarms. Only a pump alert belongs under the pump.

### The user's choice per kind of alert

The user can make a kind of alert silent, or turn it off. Example: a Combo profile update takes minutes, and a try
that fails rings before the next try succeeds.

- **A catalogue of alert kinds.** Each kind (`AlertKind`) has a stable id, its source and origin, a title, and whether
  it is protected; the severity stays on each alert. Each module has its own catalogue: `CoreAlert` in core for the
  core, `"bg"` and `"nightscout"`, and one per driver. Core does not list the drivers' kinds: `NotificationId` shows
  what that costs (119 entries in one core enum, many of them for one driver). An alert carries its kind, and its
  source and origin come from it. Built 2026-11-22:
  - `CoreAlert` has only the kinds that are alerts today (command failed, insulin change failed, the eat reminder,
    the automation alarm). The core's other alarms join it as they move to alerts. A pump driver that still rings
    through `runAlarm` with its own key gets one protected kind, "pump driver alarm", because the app cannot tell
    which of its alarms are safe to silence.
  - Carelevo has one kind per title the user sees, not per alarm cause: several causes share a title, and two rows
    of the same name, one of them silenced, would only confuse. Its id is the title's string name. Since 2026-11-25 a
    kind is protected when one of its causes affects dosing (decision 14, `AlarmCause.effect`), so the reminders the
    user set (patch age, check the patch, check the BG), the time zone and the LGS notices can be made silent or
    turned off. The patch removed without being stopped has a kind of its own, protected.
    Six names still show two or three times ("Low Insulin", "Low Battery", "Patch Error", ...) because the patch has
    a string per tier; every such row is protected, so none can be silenced without its twin.
  - The ids are pinned by tests (`CoreAlertTest`, `CarelevoAlertKindTest`): a renamed id would drop what users chose.
- **Groups, not one row per kind** (decided 2026-11-26). One row per kind was 78 rows, most of them vendor names and
  most of them protected. The settings now have four sections:
  - **Pump** and **CGM**, each with three groups (`AlertGroup`):
    - Critical: dosing affected now or soon, protected.
    - Needs action: a reminder, something to check.
    - Info: Show or Off only, because an info card has no sound.

    A driver's kind is in the group of its effects (`AlertGroup.of`, decision 14), so a new driver needs no settings
    of its own, and the settings stay when the user changes the pump. The app's own alerts about the pump (bolus
    failed, profile not set, pump unreachable, ...) are in the pump's groups: for the user they are the pump's alerts.
  - **BG alarms**: urgent low (protected, only where it exists, decision 20), the lows and the highs as groups (the same
    sets the Pause buttons pause), missed readings. Each card holds when the alarm rings next to how this phone rings it (decided 2026-11-26, it
    was in three places): urgent low its threshold, the lows and the highs their rules, missed readings its minutes.
    The rules and the urgent low threshold are the same on every phone, so the card says so and draws a line above
    "On this phone"; on a client without the Admin role they are read-only, how it rings is not. The pause planned
    ahead is "Pause all BG alarms" (it was "Pause all for…" until 2026-11-27: the dots looked like cut text), a dialog
    that says how a pause works, with one tap per length (decided 2026-11-26: a
    card of chips picked in advance looked as if something was paused; a pause per card went again the same day, as
    a ringing alarm is silenced from its own screen). It and "Reset rules to default" are the screen's actions,
    pinned at the bottom with the shared `ActionButtons`, as on the pump and sync screens (decided 2026-11-27: they
    were an outlined button on top and a text button at the end, neither like the rest of AAPS). While a pause
    lasts, "Paused until 21:30" is over them, and the pause button is Resume. The urgent low threshold and the
    missed readings left Local alerts, and the BG alarm rules screen is this one.
    **Default rules** (decided 2026-11-26): a phone that never stored rules has low below 70 mg/dl as an alarm, high
    above 250 mg/dl and predicted low below 70 within 20 minutes with one sound (`BgAlarmRules.DEFAULT`, fixed ids);
    also a phone updated from a version without rules. A list the user emptied stays empty. "Reset rules to default"
    (asks first, hidden on a read-only client) stores them, so they sync as any change does. It is always there,
    greyed when it would change nothing (decided 2026-11-27: hidden then, nobody found it). A rule row is as in Automation and Scenes: a checkbox to turn it on and off first, a
    pencil at the end, and a tap on the row opens it (it had a switch only, and did not look as if it could be opened).
  - **AAPS**: the app's other alerts, one row each (time to eat, automation alarm, carbs not saved, carbs required),
    and the Nightscout announcement. Hard limit is not an alert any more (decided 2026-11-26): it comes right after the
    user changed a setting (patient age, profile, profile switch, imported settings), so it is a card, not an alarm
    that chimed at every loop run. A red card with no sound while the loop does not run for it, which says what to
    change; a plain card for a target limited to the limit; each goes by itself when the value is back
    (`HardLimitsImpl`). A stored choice of the old kind is removed (`PreferenceMigrations.hardLimitAlertRetired`).
  - Alert kinds is a list of these four parts, each opening its own screen, as the settings of AAPS are (decided
    2026-11-26). The entry of a part says its devices or what it holds, and how many of its settings are silent or
    off on this phone. Each row of a part is a card, as the other lists of AAPS (with only spacing, a row's sound
    line ran into the next row).
  - **Exceptions:** one kind of a group can be set apart, from the alarm screen ("Silence this kind") or with "Add
    exception" in its group's card, where it is then listed. Its own choice wins over its group's, also when it is Ring. The ✕ removes it. The
    choice of a kind is its exception, else its group's, else its default (`AlertsImpl.choiceFor`): Ring, but Off for
    missed readings (`AlertSetting.defaultChoice`), which was off until the user turned it on. Choices and sounds of
    groups and kinds share the same stored maps, under the `AlertSetting` id; a group's id starts with `group.`.
  - **Missed BG readings** lost its switch "Alert if no BG data is received" (decided 2026-11-26): Off is its
    choice, so it was off twice. A phone that had the switch on gets Ring stored, one that had it off stays Off
    (`PreferenceMigrations.missedBgReadingsAlert`, also on an import). A kind that is Off books nothing on the phone
    (`AlertsImpl.bookOnPlatform`): iOS showed a silent notice for it at the booked time.
- **Vibrate** (decided 2026-11-26), a fourth choice between Ring and Silent: it rings as Ring does (alarm screen,
  urgent card, chime), but the phone and the watch make no sound. An alarm vibrates in a loop until it is answered
  (`AlarmSoundPlayer.vibrate`, on the alarm usage); a chime vibrates once (the silent chime channel); the watch gets
  `AlarmRinging.vibrateOnly` and posts on its vibration-only channel. Offered only where `AlertPlatform.canVibrate`:
  Android with a vibrator. iOS cannot vibrate without a sound from a background notification and the desktop has
  nothing to vibrate, so they do not offer it, and a Vibrate that came with settings from another phone rings there
  (the core maps it to Ring, the players play the sound). Not counted as silent or off.
- **Three choices per kind:** Ring (the default), Silent (a card, no sound, no alarm screen, the watch not told), Off
  (not shown). A silent card is IMPORTANT at most, never URGENT. An alert that is off stays in `Alerts.active`, so its
  raiser resolves it as any other. A choice changed while the alert is active applies at once. Stored in
  `alert_choices` (exported with the phone's settings, never synced).
- **Per phone.** Each phone chooses for itself; the choice is not synced. For the BG alarms, "each phone decides
  whether it rings" is this same choice.
- **The safety kinds are protected.** Urgent low, and insulin delivery stopped or not safe (occlusion, empty
  reservoir, patch or pod stopped), cannot be set to Silent or Off. The settings show them greyed, with the reason.
  A ringing one is still answered and silenced for a while, as every alert. Each kind declares whether it is
  protected.
- **Applied in one place**, the alert core. A driver or a rule does nothing for it.
- **Off is not lost.** An alert that is off is still written to the log and the history; it is only not shown.
- **Visible.** The alert settings and a line at the top of the notification sheet say how many kinds are silent or
  off (since 2026-11-26: groups, kinds and exceptions that are not Ring), so a choice is not forgotten (decided 2026-11-22: the sheet, not a new icon on the overview). The line leads to
  the list. It shows only while the sheet has cards, because the sheet does not open without them. A pause of the BG
  alarms has its own line, "BG alarms paused until 19:32", in the sheet, on top of the settings and on the BG alarms
  entry (2026-11-27: counted with the silent ones, a pause of 7 kinds read as 7 changed settings).
- **Where the user chooses** (decided 2026-11-22): the list in the settings. Each module with kinds adds its group to
  the list (`AlertKindCatalogue`); a driver's group shows only while it is in use. The alarm screen also had "Silence
  this kind on this phone" until 2026-11-27; it was removed because it is a lasting change one tap away from the
  answers, and the user found the buttons unclear. The alarm screen now only answers the alarm.
- **What Ring means is shown** (decided 2026-11-27, the user: "not clear when I can expect an Alarm and when just a
  card", then "how Alarm and Warning map to Ring, Vibrate, Silent, Off"). The top of the settings is a table: the
  levels in the columns (Alarm rings until answered, with the alarm screen; Warning one sound; Info a card), this
  phone's choice in the rows. Each row says its level (`AlertKind.levels`): a device's kind from its effects
  (`DosingEffect.severity`), the app's from `CoreAlert.severity`, which is now the one place its alerts take their
  severity from, so the settings cannot say something else than what rings. A group whose kinds differ says "Alarm or
  warning" and lists them under "Its alerts": the pump's Needs action holds the app's failed commands (alarms) next to
  the patch's reminders (one sound). A BG rule shows its own level, as before. Carelevo's titles were made distinct at
  the same time: the patch's warning and alert of one cause had the same name ("Low Insulin" three times), now
  "Low insulin: delivery stopped", "Low insulin: change patch soon" and "Low insulin reminder" (string names kept, so
  the kind ids and the user's choices stay), and all its titles in sentence case, as the other alerts. The pump's
  Needs action says "Reminders, and things that did not work on the pump": it holds the app's failed commands, which
  can affect insulin, so "insulin is not affected" was not true there (the CGM's keeps that line).
- **Set back to Ring**, a kind rings what is active of it as a new alert does, with the alarm screen: sound with
  nothing on the screen to answer it is worse than both. An alert the user has already answered stays quiet until
  its silence ends (found on the Pixel, 2026-11-22).
- **No delay in the core.** An alert is shown when it is raised. A kind that is noise for one user is silenced by
  that user. The trade-off: a user who silences "profile update failed" also gets a real, lasting failure as a silent
  card only. (Persistent high keeps its own "how long the condition must last"; that is part of the rule, not of
  the core.)

### Review of today's notification ids (2026-11-21)

All 119 `NotificationId`s, with who posts each one. In scope: the core, Carelevo and Eversense. The other pump drivers
and the other BG sources (about 45 ids) are reviewed when each one moves.

**Become alerts of the core** (`CoreAlert`, source `"aaps"`):

| Kind | From today | Severity | Lifetime | Protected |
|---|---|---|---|---|
| Profile update failed | `FAILED_UPDATE_PROFILE`, the write failed (URGENT, bolus-error sound) | CRITICAL | CONDITION: ends with the next successful write, or when the pump is changed (`PumpSync.connectNewPump`) | No: the Combo case |
| Basal far from the profile | `FAILED_UPDATE_PROFILE` too, "basal reported far from profile" | CRITICAL | CONDITION | No |
| Insulin change failed | `runAlarm`: the new insulin is in the pump, the old program runs | CRITICAL | CONDITION: ends when the write succeeds | Yes: delivery not safe |
| Bolus failed | `BOLUS_DELIVERY_FAILED`, on the master and the client | CRITICAL | EVENT | Yes: insulin the user asked for was not given |
| Command failed | `runAlarm` from the overview and the main screen | CRITICAL | EVENT | No |
| Bolus cancelled | `BOLUS_CANCELLED` (IMPORTANT, silent) | WARNING | EVENT | No |
| Carbs not saved | `CARBS_STORE_FAILED` (URGENT, but silent: heard only through the tray) | WARNING | EVENT | No |
| Pump unreachable | `PUMP_UNREACHABLE` | CRITICAL | CONDITION: ends when the pump is reached; its threshold setting stays | No: optional today |
| Pump driver not responding | `PUMP_DRIVER_NOT_RESPONDING` | CRITICAL | CONDITION: ends when the command ends | No |
| Zero delivery not set | `ZERO_DELIVERY_NOT_SET` | CRITICAL | CONDITION | Yes: the pump may give basal while the user thinks it does not |
| Plugin start failed | `PLUGIN_START_FAILED` | CRITICAL | CONDITION: ends when the plugin starts | No |
| Plugin work failed | `PLUGIN_WORK_FAILED` | WARNING | EVENT | No |
| Hard limit | `TOAST_ALARM` from `HardLimits` (error sound) | WARNING | EVENT | No |
| Carbs required | `CARBS_REQUIRED` and the loop notifier | WARNING | CONDITION | No |
| Eat reminder | `runAlarm` | CRITICAL | EVENT, scheduled | No |
| Automation alarm | `ActionAlarm` through `runAlarm` | CRITICAL | EVENT, scheduled | No |

Built 2026-11-24 (step 4), as in the table, with these differences:

- **Plugin start failed and plugin work failed stay URGENT cards with a sound** (decided 2026-11-24). `PluginBase`
  posts them and has only `NotificationManager`; giving it the alert core would change about 50 plugins and their
  tests. Two interfaces stay: cards in `NotificationManager`, noise in `Alerts`.
- **Carbs required** moved in step 6 (built 2026-11-24): `CoreAlert.CARBS_REQUIRED`, WARNING, CONDITION, not
  protected. One chime and a card, the amount updated at each loop run, ended when carbs are no longer needed, when
  the loop is paused or not in closed loop or LGS. User decisions (2026-11-24):
  - The setting "Alert on carbs required" went: the kind's Ring, Silent or Off decides. A phone that had it off gets
    the kind set to Off (`PreferenceMigrations.carbsRequiredAlert`).
  - The three "Ignore 5 / 15 / 30 min" buttons of the loop's notification became silence buttons on the
    notification of **every WARNING alert that lasts** (CONDITION), on Android and iOS (a notification category). Since
    2026-12-17 every alert has the buttons of `Alert.answers` there (Android: `AlertAnswerReceiver`).
  - The loop notifier's carbs notification, its ignore receiver and `Loop.disableCarbSuggestions` went.
  - The announcement keeps its own setting ("Create announcements from carbs required"), now once per occurrence
    instead of at every loop run; the core writes none for this kind (`AlertKind.announced`). The user entry is also
    written once per occurrence.
- A condition that a check finds again and again (pump unreachable, zero basal, profile, pump driver not responding)
  keeps the time it began while it is active (`CoreAlert.raiseCondition`), so it rings once and a silence holds. It
  rings again after its silence while it lasts. The zero basal alarm's own "again every 15 min" went with it.
- Pump unreachable and the hard limit no longer write their own announcement: the core writes one for each alert,
  on the master, while "Create announcements from errors" is on (decided 2026-11-24: the setting is for every alert,
  as pump unreachable followed it before; the hard limit wrote one whatever the setting said). The setting is about
  announcements: with it off, a CRITICAL alert of the pump (a fault, delivery stopped) is still written, as a note.
  Its card goes away when the pump is changed, and without a record the fault would then be only in the log; in
  `master` every Dash pod fault was announced whatever the setting said. A note is in the care portal and in
  Nightscout, but no follower rings for it. An occurrence that a restart raises again is not written a second time,
  also when the setting changed in between (`AlertsImpl.announce`).
- The alert's text where the old card had text that only repeated the title: none (pump unreachable).
- **Pump unreachable on iOS is also booked in advance** (`PumpUnreachableBooking`, 2026-12-28), at the last contact with
  the pump plus the threshold, and booked again at every contact. The check needs AAPS to run, and with Bluetooth off
  and the phone locked nothing wakes it. The phone shows the booking by itself: one notification with one sound, also
  when the user has closed AAPS. A contact ends it. Nothing is booked while the alarm is off, the pump is disconnected
  by the user, there is no pod, or the pump is the virtual one. Android does not start it: its check runs on time.

**Become BG alarms** (source `"bg"`): `BG_READINGS_MISSED` becomes the stale-data rule. Urgent low, the level rules,
persistent high, the rate rules and predictive low are new.

**Become a Nightscout alert:** `NS_ANNOUNCEMENT` (the careportal announcement), WARNING, EVENT. **Removed** after the
BG alarms: `NS_ALARM`, `NS_URGENT_ALARM`. All three done 2026-11-23 (step 3).

**Become driver kinds:**

- Carelevo (`CarelevoAlert`): its pump alerts already are alerts; their keys become the enum. Its
  `PUMP_WARNING` card "the pump was not reached" at the removal (`PUMP_DRIVER_ACCEPTANCE.md` D9) becomes a WARNING
  EVENT alert: the user has to take the pump off, and today it is a silent card.
- Eversense (`EversenseAlertKind`): built 2026-11-24 (step 5). The device and error alarms, sensor expiry, battery
  low, calibration due and the transmitter off the sensor are alerts, with the severity of what they do to dosing
  (`DosingEffect`, below); its glucose alarms went. The five ids went with it; `EVERSENSE_FIRMWARE` stays a card.

**Stay cards**, at the target level:

| Level | Ids |
|---|---|
| IMPORTANT | `INVALID_PROFILE_NOT_ACCEPTED` (from NORMAL: the user has to fix the profile), `INVALID_PHONE_NUMBER`, `DST_LOOP_DISABLED`, `DISK_FULL`, `INVALID_VERSION`, `VERSION_EXPIRE`, `INSULIN_MIGRATION_DEFAULT_USED`, `IMPORTED_INSULIN_ADDED`, `MASTER_PASSWORD_NOT_SET`, `AAPS_DIR_ACCESS_LOST`, `GOOGLE_DRIVE_ERROR`, `SECRETS_NOT_PROTECTED`, `BLUETOOTH_PERMISSION_MISSING`, `SCENE_PROFILE_NOT_RESTORED`, `SCENE_CHAIN_ERROR`, `AUTOMATION_MESSAGE`; and the dev-branch "closed loop disabled" of `SafetyPlugin`, which gets its own id instead of `TOAST_ALARM` |
| NORMAL | `WRONG_DRIVER`, `MINIMAL_BASAL_VALUE_REPLACED`, `MAXIMUM_BASAL_VALUE_REPLACED`, `BASAL_PROFILE_NOT_ALIGNED_TO_HOURS`, `BASAL_VALUE_BELOW_MINIMUM`, `WRONG_PUMP_DATA`, `SMB_FALLBACK`, `DYN_ISF_FALLBACK`, `NSCLIENT_VERSION_DOES_NOT_MATCH`, `NSCLIENT_NO_WRITE_PERMISSION`, `NSCLIENT_PAIRING_ORPHAN`, `OPEN_HUMANS_SIGNED_OUT`, `INVALID_MESSAGE_BODY`, `GARMIN_NOT_ON_CLIENT`, `IDENTIFICATION_NOT_SET`, `AAPS_DIR_NOT_SELECTED`, `NEW_VERSION_DETECTED`, `SNACKBAR_FALLBACK`, `DST_IN_24H` (from LOW) |
| INFO | `PROFILE_SET_OK`, `SENSOR_CHANGE_DETECTED` (from NORMAL), `SETTINGS_EXPORT_RESULT`, `SCENE_CHAINED`, `EVERSENSE_FIRMWARE` |

`ALERT` stays: it is the card of every alert (renamed with the core).

**No user left** (7): `CARELEVO_PATCH_ALERT`, `SHORT_DIA`, `OLD_NS`, `NSCLIENT_NO_WRITE_PERMISSION`, `NS_MALFUNCTION`,
`SCENE_ENDED` (a test only), `SCENE_CHAIN_SKIPPED`. Each lost its last user in a change made on purpose (Nightscout
client v1 removed, the scenes' banner, the insulin concentration work, Carelevo on pump alerts), so they hide no bug.
**They are deleted**, with `NotificationId.fromOrdinal`, which has no caller either. An id's position in the enum is
only the Android number of its card while the app runs: nothing stores it, and the card registry lives in memory. A
deleted entry renumbers the ids after it, and the only effect is once, after the update, on a card left in the tray
from before: a new card with the same number replaces it, or swiping the old one away removes the new card. Nothing
rings because of it (decided 2026-11-21: acceptable). `NSCLIENT_NO_WRITE_PERMISSION` is back since 2026-12-29 with a user
of its own: `ClientTokenNotice`, when the Nightscout token of a client does not work.

**Found on the way:**

- `FAILED_UPDATE_PROFILE` carries two problems (the write failed; the basal reported far from the profile) and
  `TOAST_ALARM` two unrelated ones (a hard limit; the dev-branch closed loop). As kinds they are split, so a user can
  silence one without the other.
- `CARBS_STORE_FAILED` is URGENT but has no sound: today it is heard only through the tray's ding (section 2).
- Carelevo's "the pump was not reached" at the removal was a silent card, though the user must act. Since
  2026-11-25 it is a CRITICAL alert that the user's answer ends (`CarelevoAlarmNotifier.patchNotStopped`): the patch
  was not told to stop and may still give insulin that AAPS does not count.
- The comments in `NotificationId` that say a new id must be "appended at the END", because "`fromOrdinal` maps a stored
  ordinal back", are out of date: nothing calls `fromOrdinal`. They go with the unused ids, and a new id can go where
  it belongs.

### Who raises what

| Source | Raises | Lifetime | Severity |
|---|---|---|---|
| A pump driver (`"carelevo"`, ...) | Its pump's alerts (`PUMP_DRIVER_ACCEPTANCE.md`, A1-A10) | CONDITION, or EVENT for a message only to read | From the pump's `DosingEffect` |
| A CGM driver (`"eversense"`, ...) | **Device and error states only**: sensor failed or expired, battery, calibration, transmitter off the sensor. **Never** a glucose or a missed-readings alarm, also not the transmitter's own (below) | CONDITION, or EVENT when the transmitter never says an alarm ended | From the transmitter |
| `"bg"`: AAPS's own BG alarms | Urgent low, low, high, urgent high, stale data, falling or rising fast, predictive low | CONDITION, with a margin so it does not flap | Urgent low always CRITICAL; the others as the user sets them; never INFO |
| `"aaps"`: the core | Pump unreachable, the pump driver not responding, zero delivery not set | CONDITION | CRITICAL or WARNING |
| `"aaps"`: the core | Bolus delivery failed (master and client), carbs not saved after a bolus (`CARBS_STORE_FAILED`, a silent URGENT card today), profile update failed, basal far from the profile, a hard limit hit, a plugin that failed to start or work | EVENT | CRITICAL or WARNING |
| `"aaps"`: the core | The eat reminder, an automation alarm | EVENT, scheduled | CRITICAL |
| `"aaps"`: the loop | Carbs required | CONDITION | WARNING |
| `"nightscout"` | A careportal announcement | EVENT | WARNING: one chime and a card |

### BG alarms

- **Evaluated in shared code on every stored reading, on the master and on every client.** A client evaluates the
  readings it receives, so a follower does not need the Nightscout server's alarms. The reading checks of
  `CGM_DESIGN.md`, section 3, run first: a reading from the future must neither raise nor end an alarm.
- **On the values the user sees.** The rules use the calibrated and smoothed values of the overview and the loop, not
  the stored ones: a noisy stored value below a threshold that the screen showed above it rang (2026-12-10), and a
  calibration that moves the values down could keep a real low quiet. The stored values are used only while the
  calculation does not run. Missed readings count any stored reading.
- **For every source.** A CGM driver, xDrip and a client get the same alarms from the same rules. Only urgent low
  depends on the source (decision 20).
- **The rules are the master's, the ringing is each phone's.** Thresholds, durations and which alarms are on are set
  on the master and synced to the clients, as the sensor lifetime is. Each phone decides only whether it rings and
  how loud: a parent's client can ring while the master is quiet.
- **On an update**, AAPS can offer the Nightscout thresholds (`bgLow`, `bgHigh` and the others, from the server's
  settings) as the starting values.

#### The rules (the master's, synced to the clients)

- **Level rules are a list.** Any number of low and high rules. Each has a threshold, a time-of-day window (all day,
  or from and to, also across midnight: a night profile), and its severity (WARNING or CRITICAL). A level rule rings at
  the first reading past its threshold and ends by itself once BG is back past it by the end margin: the sound stops,
  the alarm screen closes, the card goes. Decided 2026-11-27, it had a delay before ("Rings after"), which was taken
  out: waiting is the worst thing to do with a low, and a false low (lying on the sensor) ends by itself anyway;
  "only if it stays high" is persistent high. A high stored with a delay is read as persistent high (at least 15
  minutes), a low stored with one rings at once. The silence length is no longer a rule's either (2026-11-26).
- **Urgent low is always there while AAPS reads the sensor itself**, and never with another BG source (decision 20). It
  is protected: it cannot be set to Silent or Off, and it is not paused. When it rings, the user silences it as any
  alert, for a short time. It is CRITICAL and all day; the user sets only its threshold.
- **One BG alarm** (decided 2026-12-17, the user: "there should be only one BG alarm"). A fall could ring as low,
  falling fast and predicted low, each with its own screen and its own answer, for one look at the BG. Now all the rules
  that match make one alert, `BgAlarmsImpl.KEY_GLUCOSE`:
  - **Its name** is the most serious condition: urgent low, low, predicted low, falling fast, persistent high, high,
    rising fast (`BgAlert.seriousness`). An Alarm comes before a Warning: with High as an Alarm and Falling fast as a
    Warning, the name is High.
  - **Its text** is the BG now, then the other conditions: "BG 3.6 mmol/l. Also: Falling fast".
  - **One rule per kind of condition:** the lowest low, the highest high, the fastest rate. Urgent low takes the place
    of the low.
  - **One answer is for all of it.** The alarm rings again when the time of the answer is over and it is still there,
    when it gets worse, or when BG goes to the other side of the range. The time is the shortest of its conditions.
  - **Worse** is a higher severity, a more serious condition, or a rule further past the range. The alert has these as
    its stage (`AlertStage`), one part for the low side and one for the high side, and the alert core compares them. So
    a High over 350 rings after a dismissed Persistent high over 180. A condition that is over is forgotten: when it
    comes back, it is new.
  - **The choices of this phone** (Ring, Vibrate, Silent, Off, a pause) stay per kind. A kind that is Off here is not a
    part of the alarm. A Silent or paused one is in the text, but it does not name the alarm while another one rings.
  - Missed readings is an alert of its own: it says that there is no BG.
- **The other kinds:**
  - **Stale data**, a scheduled alert booked again at every reading, with a grace time after the app starts. It
    replaces the missed BG readings alarm of `LocalAlertUtils` and `IosMissedReadingAlarm`, and also the Nightscout
    stale-data settings, which today only colour the data age on a client: one "data is old" rule for the display
    and the alarm.
  - **Persistent high**: above a threshold for N minutes while not falling (not coming down faster than 0.5 mg/dl per
    minute), and only when the readings in that time are regular (no gap longer than 11 minutes).
  - **Falling or rising fast**: a rate per minute. The least squares line through the last 15 minutes and the last
    step (6 minutes) must both be past it, so one noisy jump does not ring and a fall that has stopped does not either;
    it works for 1-minute and 5-minute sensors alike. It stays on while the 15-minute rate is 3/4 of the rule's.
  - **Predictive low**: from the loop's own prediction; a client uses the master's prediction from the device status.
    It rings when the prediction goes below the threshold within the rule's time ahead, and not when BG is already
    below it (the level rules' job). The curve: with carbs on board the carbs curve, else the unannounced meal curve,
    else the insulin curve; never the zero-temp curve. A prediction older than 15 minutes is not used. It is evaluated
    at every reading and every new prediction. A prediction made more than 4 minutes before the newest reading is not
    used either: it is the one of the reading before. The loop runs once per 5 minutes, also with a 1-minute sensor, a
    few seconds after the reading is stored, and until then predicted low stays as it was (2026-12-22, found on a phone:
    the prediction of BG 50 rang a predicted low for the next reading, 110). (Planned first as an alert booked at the
    predicted time; not done: a new prediction comes every 5 minutes, and when none comes the stale data alarm rings.)
  - All three are rule types in the same list as the level rules (`BgRuleType`), each its own alert kind, so each
    phone chooses Ring, Silent or Off for it. Since 2026-12-17 they are parts of the one BG alarm, not alerts of their
    own.
- **Smart silence.** A silenced level alert does not ring again while BG already moves back towards the range, judged
  from AAPS's trend per minute. It is part of the BG rules, not of the alert core (decision 9). Built (2d): when the
  silence of a low, high or persistent high ends within 6 minutes and both the 15-minute rate and the last step move
  back to the range by at least 0.25 mg/dl per minute, the BG alarms make the silence 5 minutes longer than its end;
  the next reading decides again. Never for urgent low, nor for a high that comes down into a falling fast. The core
  only tells until when an alert is silenced
  (`Alerts.silencedUntil`).
- **Pause.** All BG alarms, the lows or the highs, for a time or until switched on again; and a silence set before an
  alert rings (before sport or a meal). A pause never includes urgent low. Pauses show in the "N alerts silent" mark.
  Built (2d) as a timed Silent choice in the core (`Alerts.pause`, `resume`, `pauses`), per phone, not synced: the
  card is shown, nothing rings, and what is still on rings when the pause ends (booked, so also when the app does not
  run); a silence longer than the pause still holds. "Until switched on again" is the Silent choice in Alert kinds.
  The pause before an alert rings is the same pause. It is at the bottom of the BG alarms screen, also on a client: all
  but urgent low, for 30 minutes to 4 hours. "Pause all BG alarms for 1 h" on a ringing BG alarm gives the same
  pause.
- **Noisy readings** may be marked on the alert, but never hold back urgent low.

#### The ringing (each phone's own)

- Ring, Silent or Off per kind (decision 7), with the protected kinds greyed.
- **The sound per kind:** a bundled AAPS sound, with more of them than today (a different low and high), or on Android
  any ringtone of the phone. iOS can only play sounds bundled with the app, so it gets the bundled ones.
- The rising volume, vibration first, and the Do Not Disturb rule, as today; and no alarm sound during a phone call.
- **A Test button** per rule, which plays it as it will sound.
- Built (2e-1, 2026-11-22): the sound per kind per phone from the five bundled sounds (`Alerts.setSound`,
  `StringNonKey.AlertSounds`, exported, not synced), in Alert kinds; "Its own sound" is the alert's default. It is
  the alarm's sound, and on Android also the chime's (one channel per sound already exists). On iOS the chime keeps
  the system sound: iOS cannot play an mp3 as a notification sound. `Alerts.test` plays a kind as an alert of a
  severity would ring, for 5 seconds, and nothing while an alarm is sounding (the player plays one sound at a time).
  Changed 2026-11-26: the user asked for the test, so it sounds also in Do Not Disturb with the override off (it was
  quiet then, with no word why), and on a row set to Vibrate it vibrates. Test buttons: per kind in Alert kinds (as
  an alarm), and in the rule dialog (at the severity picked there). Changed 2026-12-22: the test of an alarm (CRITICAL)
  also shows as an alarm, with its notification on the phone and the alarm on the watch (`Alerts.TEST_KEY`). Before,
  only its sound played, so Low, Urgent low and Missed readings showed nothing, while a WARNING test showed its
  notification. Silence or a swipe on the watch ends the test. A new test ends the one before. The watch gets no stop
  when a real alarm started during the test. The sound names moved from `:implementation` to `:core:interfaces`
  (`AlarmSound.title`). 2e-2: on Android any sound of the phone (the system ringtone picker, "Sound of the phone…";
  `AlertSound.Ringtone` with its uri and name). The alarm player plays it and falls back to the alert's own sound
  when it cannot be opened or fails while playing (deleted, or a file in the phone's storage the app may not read):
  an alarm is never silent. A WARNING plays it once, at most 5 seconds, with its notification on the silent channel
  (a channel's sound is fixed when it is made). iOS has no picker.
- **The BG alarm sounds of Trio** (decided 2026-12-27; credits in `ACKNOWLEDGEMENTS.md`). Urgent low, Lows and Highs
  also offer three themes: Acoustic, Electronic and Voice. Each theme is one line in the menu. Its variants (mild,
  medium and harsh, or the voices Amy and Bryce) are buttons below the menu. Trio has a separate window for this. The
  other tones of Trio are left out. The level of the files is the level of Trio, which is lower than that of the other
  AAPS sounds. A row plays one tone for all its alarms, but Voice plays the words of the alarm that rings
  (`AlarmSound.forKind`), because "low" is wrong for Falling fast. Persistent high uses the voice of High. On Android a
  BG sound gets its channel at its first chime, so the settings of the phone do not list 60 channels.

#### Between the phones

- **A shared silence, chosen per phone.** A silence of a BG alarm is sent to the other phones, master and clients,
  over the master-client link. Each phone decides whether it takes silences from the others: a parent can silence
  the child's phone, or keep their own ringing. It replaces the Nightscout acknowledgement, which goes away with the
  Nightscout alarms. A silence from a phone whose clock is far off is refused.
- Built (2f, 2026-11-22), changed with the user: not a per-phone "take silences" setting, but the choice at the
  moment of silencing. The alarm screen of a BG alarm has "Silence for N on every phone and close" next to the
  silence of this phone; the notification, the watch, a swipe and the card silence this phone only. Every phone
  uses the same rules for it to mean the same alarm: the BG rules and the urgent low threshold are one set, synced
  both ways (`SyncDirection.Bidirectional`): set on the master, or on a client with the Admin role while the master
  can be reached, the master deciding last writer wins. Each phone keeps only how it rings (Ring, Silent, Off, the
  sound, the pause).
  - The phone that silences does it on itself at once, never waiting for the way round: a client that is not
    connected still stops ringing (`Alerts.dismiss`). The other phones hear of it when the network is back (below).
  - A client sends it to the master as a signed client-control message `alert_silence` (role Meal assistant or
    higher: it quiets the master's phone too). The master keeps its own and its clients' silences that hold now in
    `StringNonKey.AlertSharedSilences`, a hot key, so its hot status doc takes the list to every client within
    seconds. Each phone's BG alarms watch the key and silence the same alarm (`SharedSilence`, matched by source,
    key and the occurrence's time within 10 minutes); one not raised there yet is held and applied when it is.
  - Refused: a silence from a clock more than 5 minutes ahead, one longer than 4 hours, or one that is over.
    Urgent low is silenced from another phone for 30 minutes at most, as on the phone itself.
  - Offered only with client control on: on the master with a paired client, on a client when paired with a role
    that may send it.
- Changed 2026-12-17 (decision 21): the choice at the moment of silencing went, with its checkbox. Dismiss is for every
  phone, Silence for this phone, in every place the alarm can be answered. The way between the phones is the one above.
  What arrives is a Dismiss: the card goes away too, not only the sound. Without the link (not paired, client control
  off, or a role that may not send it) Dismiss is for this phone only, and its button has no phone badge.
  - The message has the stage of the alarm that was dismissed in place of its time (decision 22). It holds on a phone
    where the alarm is not worse, and had begun by then: up to 6 minutes later, because the phones may raise it one
    reading apart. A phone with a worse alarm rings on: the user has not seen that one.
  - **Two alarms that only look worse** (2026-12-31). The master rang on after a Dismiss on a client in both cases, and the
    client did not show it:
    - Falling fast dismissed, and the other phone has a predicted low. A client gets the prediction after the master, so the
      user could not see it. The Dismiss of the fall is for both (`AlertStage.answerOn`). The price: a predicted low that
      nobody has seen is quiet for up to 30 minutes. Not when it is an Alarm and the fall was a Warning.
    - Rising fast dismissed, and High makes no sound on this phone (Silent, Off or paused), so it is not in its stage. The Dismiss
      takes the high that is there with it (`Alert.sharedStage`). This phone still compares its own stage, or the silent high
      would make it ring.
    - A low that is there, an urgent low, and a rule further past the range still ring. So does a low that makes no sound
      on the phone of the Dismiss.
    - The first is a rule of the phone that gets the Dismiss, the second of the phone that sends it: both need this version.
  - Each phone uses a Dismiss once. The master sends its list again with every status document, and an old Dismiss must
    not quiet an alarm that got worse and rang since.
  - **Without network** (2026-12-17; on two phones a Dismiss given offline was lost, and the other one rang on). A client
    sends its Dismiss again until the master's list in the status document shows it, or it is over: after 10 seconds, then
    after growing pauses up to 2 minutes, and at once when the master is back (`SharedSilenceLinkImpl`). That Nightscout
    took it is not enough: a master reads a message only when it comes, and never the ones it missed. The master sends its
    own list again at each reconnect. A late Dismiss keeps the time when it was given, so it does not hold for an alarm that
    began later, and it does not replace a newer one in the master's list (`SharedSilence.merge`). It is not stored: a client that
    restarts before it is back does not send it, and the other phones ring until they are answered there.
- **Escalation (a later step).** A client can be set to ring only when the master has not answered within N minutes;
  optionally an SMS to a contact. It needs the shared silence.

#### Learned from xDrip+ (read from its code, 2026-11-21)

Taken: the list of level rules with time windows, one active alert per direction, a default silence per rule, the
pause and the silence before it rings, smart silence, persistent high, the rate rule with several readings, the grace
after a start, the Test button, the shared snooze between phones, and the escalation (xDrip's "Emergency Assist").

Done better here: the predictive low from the loop's prediction (xDrip fits a curve to the last 12 minutes); every
alert kept in the history (xDrip writes log lines only); one alert engine, with the watch told by the phone (xDrip has
a second copy on the watch); smart silence and the rate rule per minute (xDrip assumes 5-minute readings).

Not copied:

- Two repeat numbers. xDrip has a re-raise interval and a default snooze, and its own code asks what the difference
  is. Here an alert rings until it is answered, and comes back when its silence ends: one number.
- Settings over four or five screens: here one alerts screen.
- Changing the phone's volume, playing on the music stream and no notification channels: xDrip can do these only
  because it targets Android SDK 24.
- Holding back alerts while the readings are noisy, for urgent low.

### CGM drivers and glucose alarms

A CGM driver raises no glucose and no missed-readings alarm; the core raises those for every source. The driver
raises its device and error states. Where they overlap (the transmitter says there is no glucose: a sensor fault,
glucose suspended), the driver's alert says why, and the ringing for the missing readings comes from the core's
stale-data rule.

**No gap:** a driver stops its transmitter's glucose alarms only in the same change that brings the core BG alarms,
or after it. Until then they are the only glucose alarm its user has.

**The transmitter's own body alerts** (decided 2026-11-29, `CGM_DESIGN.md`, section 5). The Eversense transmitter
vibrates on the body at its own glucose limits, also with AAPS; no other CGM in AAPS does this. AAPS never raises
those alarms: the phone rings by the BG alarms only. The driver's status shows them as the transmitter's only, and
the transmitter's limits, if the driver offers them, are on the driver's own screen, labelled as the vibration on the
body, not in the alert settings.

### Nightscout

- **The alarms of level 1 and 2 are removed**, with their snooze that acknowledged them in Nightscout. **Only after**
  the BG alarms run on clients: removing them first would leave a follower with no alarm at all. Done 2026-11-23,
  with the setting "NS alarms" and the whole alarm socket (`/alarm`), which carried only these alarms and the
  announcements.
- **Announcements** arrive as a WARNING alert (`NightscoutAlert.ANNOUNCEMENT`, source `"nightscout"`): one chime and
  a card, ended by the user's answer. Built 2026-11-23. Until then a careportal announcement rang with the alarm
  sound. It comes from the treatment only: the alarm socket sent the same announcement a second time.
  - One alert per announcement, so a second one does not hide the first; one written more than an hour ago does not
    ring; one that arrives again (a reload, a reconnect) does not ring again while the app runs.
  - It rings also when the phone does not store therapy events, as before with the alarm socket.
  - The setting "NS announcements" stays: whether this phone takes them at all (on by default on a client, off on
    the master). The user's Ring, Silent or Off for the kind is on top of it.
  - Its origin is `AlertOrigin.NIGHTSCOUT`: the core writes no announcement for it, or it would come back as a new
    one.
  - It is raised through `NightscoutAnnouncements`, bound where the alerts are (Android, iOS, and the desktop since
    step 4).
- **A BG alarm writes no announcement** (decided 2026-11-23). Every phone raises its own from the same readings and
  rules, so a client would hear the master's low twice: its own alarm and the chime of the announcement. The master's
  other alerts (the pump, the app) are still written, so a parent's client still hears the master's pump alerts.
- What AAPS sends to Nightscout (announcements from errors and from carbs required) does not change, except that
  carbs required is written once per occurrence now (step 6), not at every loop run.

### Cards and short messages

- **An URGENT card is always the card of a CRITICAL alert**, and only the alert core makes one. It works so already:
  each alert is one card in the list (`NotificationId.ALERT`), CRITICAL as an URGENT card with the alarm sound,
  WARNING as IMPORTANT, INFO as NORMAL. No other code posts an URGENT card: what is urgent must be noticed, which is
  what an alert is for.
- A card someone posts makes no sound, in the app and in the tray. The public `post` loses its `sound` parameter and
  the URGENT level once the last pump driver has moved to alerts; until then they stay, marked deprecated. The alert
  core keeps its own way to make its URGENT card with the sound.
- On 2026-11-21, 31 notification ids default to URGENT. The core's become alerts (the review below), and the other
  pump drivers' go as each driver moves.
- **The tray becomes silent in the same step, not before.** Today some users hear a driver's URGENT card only through
  the tray's ding (section 2); it may stop only when everything that must make noise is an alert. The silent tray
  needs a new channel id, because Android does not let an app change a channel's sound once it exists, and the old
  channel is deleted. Only IMPORTANT cards go to the tray: an URGENT card is an alert, which has its own channels.
  The new channel has DEFAULT importance, so it does not pop up either; a pop-up is for alerts. The alarm channels
  stay HIGH.
- The setting "Show AAPS cards in the Android notification bar" then shows only the important cards in the tray. Its
  name changed on 2026-12-20 (it was "Raise urgent alarms as Android notifications"), when it already touched no alert
  that rings.
- `ToastUtils` has one user left (DanaRS) and goes with it.

### Order of work

The order matters: step 3 must not come before step 2.

0. At any time, on its own: delete the 7 unused `NotificationId`s, `fromOrdinal` and the out-of-date "append at the
   END" comments. Done before step 4 (found already done on 2026-11-24).

1. The core: the rename to `Alerts` (done 2026-11-21), the announcement under its own source (done 2026-11-22:
   `AlertOrigin`, one announcement per alert, on the master only), the alert kinds and the choices with their screen
   (done 2026-11-22: Settings > Local alerts settings > Alert kinds, a "Silence this kind on this phone" button on
   the alarm screen of a kind that is not protected - removed 2026-11-27 - and a line in the notification sheet; on Android and iOS, and
   on the desktop since step 4) (`AlertKind`, `CoreAlert`) with the user's Ring, Silent or Off
   per phone and its settings screen, the silence length and its choice (done 2026-11-22), the announcement under its
   own source, the scheduled alerts (done 2026-11-22).
2. The BG alarms, stale data included, on the master and the clients, with the shared silence. Built 2026-11-22:
   2a urgent low (on by default at 54 mg/dl, always rings, also in Do Not Disturb; a one-time card) and the user's own
   low and high rules with their screen (`BgAlarmsImpl`, `BgAlarmRules`); 2b stale data as a booked alert at the last
   reading plus the threshold, with a 5-minute grace after a start (replaces `checkStaleBGAlert` and
   `IosMissedReadingAlarm`; the setting "Alert if no BG data is received" and its threshold stayed, until the switch
   became the choice of the kind on 2026-11-26, section 6); 2c persistent high,
   falling and rising fast and predicted low as rule types of the same screen; 2d smart silence and the pause;
   2e the sound per kind and the Test button; 2f the silence on every phone (since 2026-12-17 Dismiss, decision 21).
   The escalation comes later, after the basics work.
3. The Nightscout alarms removed; announcements as a WARNING alert. Built 2026-11-23: see "Nightscout" above.
4. The core's sounding cards to alerts (the table above). Built 2026-11-24, with the desktop on the alert core: see
   "Review of today's notification ids". The ids that lost their last user went with it.
5. Eversense: its device alarms to alerts, and its glucose alarms dropped (step 2 is done by then). Built
   2026-11-24, with the rule of decision 14; Eversense is the example for the other drivers.
6. Carbs required as an alert. Built 2026-11-24: see "Review of today's notification ids".
7. The cleanups, after the other drivers. Those move to alerts when each is reworked for shared code and the new
   acceptance file; until then the alert work only must not break them (decided 2026-11-25). The `sound` parameter and the URGENT level of the public `post`, the
   silent tray channel with only IMPORTANT cards, the tray setting's name, `ToastUtils`. An alert's card does not go to
   the tray any more when the alert has its own system notification (Android, 2026-12-17, decision 21): a WARNING had two
   entries, the chime with the silence buttons and the card without them. Done on the way
   (2026-11-25): the cards a previous run left in the tray are cleared at start (`NotificationManager.clearLeftovers`),
   and a silenced alert whose text changes books its re-ring again, so the re-ring shows the latest value. And
   Dismiss on the card of a kind that is not protected hides it until its silence ends (30 min), like the old
   "Ignore 30 min" of carbs required; a protected kind keeps its card.

### Decisions (2026-11-21)

1. **One alert core, named `Alerts`**, for everything that makes noise.
2. **AAPS has its own BG alarms.** The rules are the master's, synced to the clients; each phone decides whether it
   rings.
3. **A CGM driver raises no glucose or missed-readings alarm**: the core does, for every source. The driver raises its
   device and error states.
4. **The Nightscout alarms are removed** once the own BG alarms work on clients.
5. **A Nightscout announcement is a WARNING alert:** one chime and a card.
6. **Four card levels:** URGENT (only from the alert core), IMPORTANT (orange), NORMAL, INFO. LOW and ANNOUNCEMENT go.
7. **The user chooses Ring, Silent or Off per kind of alert, per phone**, from a catalogue of alert kinds (an enum per
   module behind `AlertKind`). Since 2026-11-26 (decision 15) mostly per group of kinds, with exceptions per kind.
8. **The safety kinds are protected:** urgent low and insulin delivery stopped or not safe can be neither silenced
   nor turned off. Since 2026-12-13 urgent low exists only with some BG sources (decision 20).
9. **No "raise after" delay in the alert core.** Noise for one user is that user's choice to silence.
10. **BG level rules are a list with time windows**; urgent low is protected, and it is always there while AAPS reads the
    sensor itself (decision 20); one active level alert per direction.
11. **A silence is shared between the phones**, and each phone chooses whether it takes silences from the others. Built
    otherwise: first as a choice at the alarm (2f), since 2026-12-17 as Dismiss (decision 21).
12. **Escalation** (a client rings when the master did not answer, an SMS) is designed now and built later.
13. **The sound per kind, per phone:** a bundled AAPS sound, or on Android any ringtone of the phone. Since 2026-11-26
    a kind of a group plays its group's sound; there is no sound per exception.
14. **A driver sorts its events by what they do to dosing** (2026-11-24, `DosingEffect`): dosing affected now is
    CRITICAL, affected soon unless the user acts is WARNING, both protected; an action that does not affect dosing is
    WARNING, the rest INFO, and the user may set those Silent or Off. A CGM's glucose alarms are not raised. One kind
    per alarm name. Eversense was the first; every other driver follows when it moves (`PUMP_DESIGN.md`, section 4).
15. **The settings are groups, with exceptions** (2026-11-26, section 6): the pump and the CGM by Critical, Needs
    action and Info (from decision 14), the BG alarms by urgent low, lows, highs and missed readings, and the app's
    other alerts one by one. The app's alerts about the pump are in the pump's groups. One kind can be set apart from
    its group, from the alarm screen or the settings.
16. **Vibrate is a choice** (2026-11-26, section 6): as Ring without sound, on the phone and the watch; an alarm
    vibrates until it is answered. Android only; where the phone cannot vibrate it is not offered and rings.
17. **When and how, side by side** (2026-11-26, section 6): Alert kinds is a list of four parts, each its own screen.
    The BG alarms part holds the rules, the urgent low threshold and the missed readings minutes next to how this
    phone rings each; nothing of the BG alarms is left in Local alerts. Missed readings has no switch of its own: Off
    is its default choice. The Test plays also in Do Not Disturb: the user asked for it. A phone with no rules of its
    own has the default ones (low, high, predicted low), also after an update, and they can be reset to. The settings
    category "Local alerts" is "Alerts" and comes right after Safety: at the end of the list it was missed.
18. **When more than one alarm rings** (2026-12-12, #5702): urgent low keeps the sound and the watch until the user
    answers it, also when a newer alarm comes. Next is an alarm with a sound, then an alarm that only vibrates. Of
    equal alarms the newest is first. One function has this rule, `soundingCard()`, and Mute and Test also use it. The
    alarm screen shows the newest alarm. When the user answers it, the screen of the next alarm opens (#5703).
19. **The rising volume starts at 25 %** (2026-12-12, #5705). It started at zero before, and the user could not hear
    the alarm for about a minute. The volume is still full after two minutes. Android and iOS use the same curve,
    `AlarmVolumeRamp`.
20. **Urgent low exists only while AAPS reads the sensor itself** (2026-12-13). With xDrip, the Dexcom app and others,
    the other app can ring for the same low. The user had to stop two alarms, and could not turn off the one of AAPS.
    - AAPS reads the sensor itself when the active BG source is a `CgmDriver`. Then nothing changed: the card is
      locked, shows the threshold, and the alarm always rings.
    - With any other source AAPS acts as if there was no urgent low: no card, no alarm, and no word about it. The
      user's own low rules ring also below its threshold. Those rules are the user's choice with every source.
    - A client does what its master does. Its own source is always Nightscout, so the master sends `readsSensorItself`
      in the cold settings doc. A yes or no, not the name of the source: an older client would not know a new driver.
      A master that does not send it has no `CgmDriver`.
    - A change of the source applies at once. An urgent low that rings ends, also when the readings are old. The
      threshold stays stored.
    - `UrgentLowAvailability` has this rule, for the alarm and for the settings.
21. **Silence is for this phone, Dismiss for every phone, and an alarm is in one place at a time** (2026-12-17, section
    6). It takes the place of the "On every phone" checkbox of 2f, of Mute, and of the alarm screen and the notification
    at the same time. Dismiss on a client also stops the master's alarm: the user decided against an exception. If BG is
    still past the limit, the alarm rings again on every phone after its usual time.
    A silenced alert keeps its card, and the card says until when (2026-12-24). The bell of the overview has the colour of
    the most urgent card that is not silenced. When every card is silenced, the bell is quiet (2026-12-25).
22. **There is one BG alarm** (2026-12-17, section "The rules"), with the name of the most serious condition and one
    answer. First thought of as "Dismiss of any BG alarm clears all of them"; the user made it simpler. The answer is for
    what the user saw, so it ends when the alarm gets worse or goes to the other side of the range. The answer of the
    watch names the alarm the watch shows (`EventData.DismissAlert`): another one may sound on the phone by then.

Open, with a recommendation:

- Do Not Disturb: the urgent low always breaks through; the other alarms follow the existing override setting. With
  the override off an alarm makes no sound (decided 2026-10-30) and vibrates until it is answered, as one set to
  Vibrate (2026-11-27: it stayed still after the card's one buzz of 4 s, found on the Pixel). The same with the phone's
  ringer on vibrate or silent, or its notification volume at 0, while the override is off: the sound would play on a muted
  stream (2026-12-17, found on an S10e).
- An alarm screen that could not open in the background is owed to the user and opens when AAPS comes to the front.
  A silence or a pause ends that (2026-11-27: the screen of a silenced alarm kept coming back, found on the Pixel).

Decided: the silence lengths the alarm screen offers (2026-11-22): 15 min to 4 h, a protected kind 15 and 30 min
only (xDrip offers 10 minutes to 12 hours, with 35 minutes for a low and 2 hours for a high as the defaults).
Changed 2026-11-26: 15 min, 30 min and 1 h, one tap each, and "Pause all BG alarms for 1 h" (section above). Since
2026-12-17 Dismiss is next to them, and an EVENT has Dismiss and 5 min.

## 7. How to find them again

```text
git grep -l -E "notificationManager\.post\(" -- "*.kt" ":!*/src/*[Tt]est*/**"   # cards (row 1)
git grep -l "alerts.raise" -- "*.kt" ":!*/src/*[Tt]est*/**"                   # pump alerts (row 2)
git grep -l "\.runAlarm(" -- "*.kt" ":!*/src/*[Tt]est*/**"                        # app alarms (row 3)
git grep -l "createNotificationChannel(" -- "*.kt" ":!*/src/*[Tt]est*/**"         # Android channels (section 3)
```
