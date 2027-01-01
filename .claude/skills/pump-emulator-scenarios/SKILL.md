---
name: pump-emulator-scenarios
description: Test a pump driver against its emulator through the real command queue - pairing, bolus, temp basal, lost commands and answers, driver reload, app restart - or a CGM driver through the plugin and the database. Use when adding a pump or a CGM to the scenario tests, when a scenario fails locally or in the CI work list, or when changing a driver or its emulator in a way these tests cover.
---

# Pump emulator scenario tests

Instrumented tests that run a real pump driver against its in-tree emulator, through the real command queue,
PumpSync and database, with no screen. After each step they compare what AAPS stored with what the emulated pump did.
They test the core of AAPS and the driver; the screens have their own tests.

What a driver must pass to count as done (driver rules, emulator, scenarios, screens, real pump, CI) is in
`_docs/PUMP_DRIVER_ACCEPTANCE.md`. This skill is how to build and run it.

Code: `app/src/androidTest/kotlin/app/aaps/e2e/scenario/` (engine `PumpScenario`, shared scenarios
`AbstractPumpScenarioTest`). The adapter and the test classes of a pump are in its own module, in
`pump/<pump>/src/appTest/kotlin`. `:app` compiles them, because they start the whole app. The test hooks of an
emulator are `PumpEmulatorControl` in `:core:interfaces`. The app start, the app restart and the waits are in
`AppScenario`, which the CGM scenarios use too (see "CGM scenarios").

## Rules for drivers

- **The start loads everything, the stop drops everything.** `onStart` reads all the driver needs from storage and
  the pump, and `onStop` leaves nothing in memory that the next start would trust. Then a driver reload, as a settings
  import does it, gives the same pump as before. `aDriverReloadKeepsThePump` checks it. A switch to another pump and
  back is a stop and a start too, with a pump that went on alone: `aPumpSwitchedAwayAndBackKeepsItsTempBasal`.
- **No test code in drivers.** Faults, events and speed live in the emulator and its transport only, so the driver
  cannot tell a test from a real pump.

## Rules for emulators

- Each hook copies something seen on a real pump. Mark a guess `UNVERIFIED`, with what is guessed.
- A hook the pump cannot do returns false (or null for `saveState`). The scenario then fails with that, so a missing
  hook never looks like a passed test.
- A case no real pump has shown, and that cannot be made on one to look, is not guessed when a scenario judges the
  driver by it: a wrong guess would show as a driver bug. The hook returns false, says why in its KDoc, and the pump's
  test class skips that scenario with an `@Ignore("<why>")` override (the shared scenario is `open` for that). Example:
  a blockage during an Equil bolus.
- Speed: shorter actions (`EmulatorSpeed.FAST`), never a faster clock. The pump clock is the phone clock, or the
  history has times no real pump gives. Things that wait for a time, as the end of a temp basal, are raised as events.
- The emulator object lives in `PumpEmulators`, a graph input, not in the graph. Bind it with
  `pumpEmulators.getOrCreate(<its key>) { ... }`.
- Lost commands and lost answers are each used in the order the test set them, so a test can name a sequence ("the
  cancel answer is lost, then the answer to the read after it"). Only the first fault can fire.
- `EmulatedCommand.STATUS` is every read of what the pump runs now (its status, its temp basal), not its history. Map
  each such read, or a STATUS fault never fires. Then look in the log that a fault did fire: a scenario whose fault
  never fired passes and tests nothing. The Equil emulator once named no message under 10 bytes, and its reads are 6.
- The emulator reports as its base rate the rate of its active profile. Dana RS takes a temp basal at the base rate as
  no temp basal; while its emulator said 1.0 U/h always, every Dana temp basal scenario passed without a temp basal.
- An answer goes out before anything the pump sends after it. The Dana RS emulator answered a history read with its
  first event and sent the rest and the "done" from its own thread; under CI load the "done" came first, the driver
  ended the read with nothing, and a bolus had no record now and then (CircleCI 42425, 42438, 42448). Its pump side
  (`DanaRsPumpSide`) now holds back what the pump sends by itself until the answers are out. The DanaR emulator had the
  same fault (`EmulatorRfcommTransportTest`), and its link now does the same. A DanaR v2 scenario failed in CircleCI
  43254 and 43405 with a temp basal record missing, which fits this fault, but was not proven: the CI log left the
  history packets out then. It keeps them now, so look at their order when a record is missing.
- What the pump sends by itself is made and queued under one lock, the same one that handles a request. The Medtrum emulator
  made the report of a bolus step under its lock and queued it after that. A stop that came in between was reported before
  the step, and a unit test failed now and then (CI, 2027-01-01). To test it, let the sink of the reports wait 200 ms and
  send the stop meanwhile (`MedtrumPumpSideTest.aStopDuringTheReportOfAStepIsReportedAfterIt`). The Diaconn emulator had
  the same gap.
- A record gets the time when the pump does the thing, never a time ahead. A thing the real pump does a moment later
  is a delayed action in the emulator (shorter at FAST speed), and the scenario waits for it. The Diaconn battery change
  wrote its temp basal stop at once with a time 13 s ahead, as a real G8 stops it 13 s after the reset. AAPS then had a
  temp basal that still ran for 13 s, and the scenario failed on the emulator, not on the driver.
- A status that says how long something runs must count it from its start. The DanaR emulator said 0 s for every
  extended bolus, so each status read moved its start to "now", and 10 s later the driver took it for another one,
  warned "unsupported action in pump" and stored it again. The scenarios checked within 10 s and passed.
- A scanner hands out only what the pump advertises now, as the real one does. A `SharedFlow` with `replay` kept an old
  advertisement for new listeners: Equil's wizard paired with a serial the pump no longer had, and the driver read an
  old log index. Advertise again and again while a scan runs instead, until `stopScan`.
- A pump with a link up does not advertise, when the real one does not. A real Diaconn G8 left connected after its
  unpair was not found by the wizard's scan; its emulator advertised all the time, so a link that the queue left open
  was never seen (2026-12-11).

## Order of work for a new pump

The steps below are the order that worked for the Diaconn G8 (2026-11). The code pieces each step needs are in
"Adding a pump" below. A driver that is in the tree already and moves to alerts, Bluetooth version 2 and shared code
follows the `pump-driver-v2` skill.

1. **Read the current driver against the protocol.** List each message, what the driver expects of it, and the bugs
   you can see. Fix nothing yet: each bug gets a scenario first, so the fix is proven.
2. **Hook points on Android.** The driver talks through the shared BLE transport, with its own binding, and a switch
   picks the emulator in place of the radio. The driver defines the switch in its own module, as `EquilOptions`. `<Pump>Accessors` lets the tests reach the transport and the plugin.
   A vendor cloud is off while the pump is emulated. No test code goes into the driver.
3. **First capture on a real pump**, with the current driver and its logging on: a status read, a bolus, a stop by the
   user, a temp basal and its cancel, an extended bolus, a profile write, a history read, a saved setting. For each,
   keep the bytes and the times: how long the answer takes, when the pump carries a setting out, which requests it
   holds and for how long, the order of its reports, its own sequence numbers, how it rounds minutes. Capture before
   the emulator is written: the Diaconn emulator was written first and had to be changed three times (a setting carried
   out 1.8 s after its confirm, requests held until then, the pump's own numbers on its reports).
4. **Write the emulator** from that capture: its state, answers, history and reports. Every guess is marked
   `UNVERIFIED`. Its unit tests use the real bytes.
5. **Adapter and scenario class.** Run the shared scenarios at FAST speed, then once at real speed. For each failure,
   decide: is the emulator guessing, or is the driver wrong? When not sure, check on the real pump.
6. **Fix the driver, one bug at a time:** the scenario fails, the fix, a test on the real pump, a commit. A driver
   change is never pushed before its real-pump test.
7. **Second capture.** What the scenarios raised (a hold, a report that comes early, a refusal) is checked on the real
   pump, then copied into the emulator with the date and the firmware. A wait that the real pump has not been seen to
   allow is not shortened in the driver.
8. **Screen test** `<Pump>UiTest`: pairing, the history with a record the pump made, a setting saved and seen on the
   pump, System Back, unpairing. The shared treatment dialogs are not tested again.
9. **Acceptance and CI.** Go through `_docs/PUMP_DRIVER_ACCEPTANCE.md`. Add the class to `part_seconds` once CI has
   run it, run the checks of `CLAUDE.md`, push, and check CircleCI and the module's coverage on Codecov.

## Adding a pump

1. The emulator's radio implements `PumpEmulatorControl`. On Bluetooth v2 that is an `EmulatedPeripheral` added to
   an `EmulatedBleCentral`, which the driver gets in place of the phone's central (`CarelevoEmulatorPeripheral`,
   `CarelevoBleBindings`); a v1 driver has an emulator `BleTransport`. Start with what the pump already does, and
   return false for the rest.
2. `<Pump>Accessors` in the pump module (as `CarelevoAccessors`), so the test reaches the emulator and the plugin. On
   v2 the test takes the peripheral from the driver's central: `(central as EmulatedBleCentral).devices.single()`.
3. An adapter `<Pump>PumpUnderTest`: how to pair (through the wizard's own ViewModels from
   `testGraphs.viewModelFactory`, or through its queue commands), how to unpair, how to restore a saved emulator.
4. A test class `<Pump>ScenarioTest : AbstractPumpScenarioTest()` that returns the adapter, in
   `src/appTest/kotlin` of the pump's module. `app/build.gradle.kts` finds that folder by itself. What only a family of drivers does goes in an abstract class between
   the two, as `AbstractDanaRScenarioTest` for the three DanaR drivers (a wrong driver picked, a temp basal set on the
   pump, the history of every record type, the pump clock, the daily limit, the user options).
5. The real radio code: the emulator replaces the transport, so the scenarios never run it. A unit test
   `<Pump>BleTransportContractTest : BleTransportContract()` (`:shared:tests`, package `app.aaps.shared.tests.ble`)
   runs it on Robolectric's Bluetooth: say how to build the transport and give the pump's service and characteristics.
   The module needs `testImplementation(project(":shared:tests"))`, `testImplementation(libs.org.robolectric)` and
   `testRuntimeOnly(libs.org.junit.vintage.engine)`. A transport that reports through its own callback sets
   `reportsThroughListener = false`, and only the shared part runs.
6. Before the push, run the class and then the two restart runs on a temporary emulator. CI runs the restart pair for
   every class, and a normal local run skips it. The saved emulator must hold the bolus that runs and go on with it
   when it is read back (the DanaR emulator once lost it, so the bolus never ended after the restart).

## CGM scenarios

`_docs/CGM_DRIVER_ACCEPTANCE.md` says what a CGM driver must pass. The engine is `CgmScenario`, the shared scenarios are
`AbstractCgmScenarioTest`, and what differs between CGMs is in `CgmUnderTest`. The hooks of an emulator are
`CgmEmulatorControl` in `:core:interfaces`. To add a CGM: its emulator gives a `CgmEmulatorControl`, and a class
`<Cgm>ScenarioTest : AbstractCgmScenarioTest()` returns the adapter (`DexcomG7ScenarioTest` is the example).
`Libre2ScenarioTest` is the example of a CGM with a short history: it overrides `readingInterval` and `readingsIn`.

- A hook that the emulator cannot do returns false, and the scenario then fails and says so. When the real transmitter
  cannot do it either, make the test `open` and override it in the class of that CGM with `@Ignore` and the reason.
- The transmitter clock is the phone clock, so readings cannot be made faster. A driver drops a reading that is close to
  a stored one. Set the age of the last reading, or ask for the next reading when the stored one is old enough.
- Count what AAPS stored (readings, sensor changes, calibrations), not only that one is there. The first run found a
  second sensor change that a "there is one" check would have passed.

## Running

Only on a temporary emulator: the tests clear the app's settings. For example
`emulator -avd <avd> -read-only -no-snapshot -port 5590`, then point every `adb` call at that serial.

- An emulator that ends with exit code 139 when a bottom sheet opens (three times on Windows with `-no-window`, emulator
  37, 2026-12-31): its software graphics fail, not the app. Start it with `-gpu host`.
- Two emulators next to an open Android Studio can be too much for the memory of the PC. Look at the free memory first.
- Build: `./gradlew.bat :app:assembleFullDebug :app:assembleFullDebugAndroidTest` (`./gradlew` on macOS). When
  `Versions.appVersion` has no `-`, as in a release, uncommitted changes stop the build.
- Run: `adb -s <serial> shell am instrument -w -r -e class app.aaps.e2e.<Pump>ScenarioTest
  info.nightscout.androidaps.test/app.aaps.runners.AapsTestRunner`
- At real speed: add `-e emulatorSpeed real`. Use it to look for timing faults.
- Look at the memory of the PC. Three emulators beside a gradle build used it all (57 GB, 2026-12-31), and everything was
  stopped. When the PC goes to standby, Android in the emulator can die: "Can't find service: package", and no test runs.
  Count the tests that ran, not only the failures, and start new emulators.
- Read the driver log of a new scenario once, also when it passes. The log of a passing stop scenario showed a stopped bolus
  with "Success: false" (Medtrum, 2026-12-31). The scenario had not checked the result.
- On an emulator that has just booted, the Play Store updates Google Play services, and Android then kills the test
  process: "Process crashed" after a second, with no test. Switch it off before the run:
  `adb -s <serial> shell pm disable-user --user 0 com.android.vending`. "Process crashed" with no test and "bg anr" in the
  log means that the app start took too long on the busy system. Wait until the first number of
  `adb -s <serial> shell cat /proc/loadavg` is below 5, then run again. It was 27 a minute after the boot (2026-12-31).

### App restart (`@AppRestart`: `appKilledDuringABolus`)

A driver reload is not an app restart: other objects keep their memory, a running command goes on, and the app start
order is not run. So a real restart takes two runs, and a normal run skips the test:

```
adb -s <serial> shell am instrument -w -r -e killRestart 1 -e class app.aaps.e2e.<Pump>ScenarioTest#appKilledDuringABolus <runner>
adb -s <serial> shell am instrument -w -r -e killRestart 2 -e class app.aaps.e2e.<Pump>ScenarioTest#appKilledDuringABolus <runner>
```

Run 1 starts a bolus at real speed, saves the emulator to a file and ends with no cleanup; its process ends with the
run. Run 2 is a new process on the same database file and settings, with the emulator as saved.

### CI

The scenarios (`@ShardD`) are a work list over the CircleCI emulators, `.circleci/scenario-worker.sh`. Its header
says how it works: each class is split in parts (the runner's `numShards`/`shardIndex`), plus one item for the two
restart runs, and every emulator with nothing else to do takes the next item. `@ShardD` is `@Inherited` and set on
`AbstractPumpScenarioTest`, so a new `<Pump>ScenarioTest` lands there with no CI change. Shard C leaves ShardD out. The
restart runs find their test by `@AppRestart`.
The Collect step prints one line per item (emulator, result, seconds); a failed item's output has the driver log of
the failed test. The longest parts go first, by the seconds in `part_seconds` of the script. A class not in it counts
as the longest; once it has run on CI, add its seconds from the Collect lines, or it keeps going first. An emulator
whose system dies ("Can't connect to activity manager") takes no more items and gives its item back; a summary line
"the emulator is lost" says so, and the item's result comes from another emulator.

Shared UI gets one pass. The treatment dialogs run once, in `DanaRsEmulatorUiTest` on BLE5; a driver's commands are
tested through the queue by its scenario class, not again through the dialogs.

The pump UI tests (`AbstractPumpUiTest`, one `PumpScreens` per pump) have no shard annotation, so they run in shard C.
CI makes its AVDs without a device, which gives the emulator default screen: **320 x 640 at 160 dpi**, on API 31. A
test that passes on a phone-sized emulator can fail there: Compose does not lay out what is below the screen, so
uiautomator cannot find it. `ScreenDriver` scrolls for a text to tap. To run a test on the same screen, make the AVD as
CI does (on Windows through `cmd`: PowerShell puts a byte-order mark before the answer, which avdmanager refuses):

```
cmd /c "echo no| <sdk>\cmdline-tools\latest\bin\avdmanager.bat create avd -n citest_local -k system-images;android-31;google_apis_playstore;x86_64"
```

With no `android-31` image at hand, any phone AVD shows the same layout faults once it is set to that screen:
`adb -s <serial> shell wm size 320x640` and `adb -s <serial> shell wm density 160`. On a `-read-only` emulator the
change is gone with the emulator.

What the small screen has shown so far, all in `ScreenDriver`:

- `UiObject2.scroll()` is not used. It did not move a pump settings list (a scrolling Compose column), and it returned
  "at the end" after every step, so a search went one step down and one step up for ever. `ScreenDriver` swipes by
  itself, near the left edge where no slider or button is, and turns around when a step moved nothing.
- A bottom sheet as tall as the screen covers its scrim, so "Close sheet" is not there. The drag handle is the sign
  then. The permissions sheet at the app start is that tall on a newer Android, which asks for more.
- `ScreenDriver.click` also takes a text that only contains the label. While a wizard page slides in, the button is not
  there yet, and "Next" was found in a sentence of the page: the tap did nothing, and the test waited for the prime. For a
  button that is tapped once, wait for idle and use `clickButton` (`MedtrumScreens.tapNextOnce`).
- A tap in `openVia` can fail with a `StaleObjectException` at every try while the next screen is already there: the
  old button went away with the step change. `openVia` then looks for the screen it waits for before it taps again,
  and logs the screen. Seen on the Omnipod wizard ("Next" to "Initialize Pod", `O5UiTest`, 2026-12-14), now and then,
  after `DashUiTest` on the same emulator.

Shard C's logcat can rotate before CI reads it, so the UI base adds the screen to the error, which the test output keeps.

## Traps

- An alert ends a moment after the queue has answered, on a slow emulator some 100 ms later. Check an alert that must end
  with `checkAlarmEnded`. It waits for the end and then checks that the alert does not come back. `checkNoAlarm` does not
  wait: it is for an alert that must never have been there.
- `activePlugin.activePump` is the concentration wrapper. Compare the driver with `activePumpInternal`.
- The loop sends its temp basals with `enforceNew = false` (`loopTempBasal`, `loopCancelTempBasal`), the dialog with
  `true` (`tempBasal`). Only the first reaches the branches where a driver keeps what already runs.
- Only `MasterActionExecutor` raises the BOLUS_DELIVERY_FAILED alarm, when the queue reports a bolus as not given. A
  bolus straight through the queue (`bolus`, `startBolus`) never alarms, so a check of that alarm needs `userBolus`,
  the insulin dialog's path. A bolus the pump cut short must come back as not given, or the user hears nothing.
- The queue drops every command while `isConfigured()` is false, also a profile switch. A wizard that needs the
  profile before pairing takes the requested one, `PumpSync.expectedPumpState().profile`, as Equil does.
- `getBolusesFromTime(..., ascending = true)` returns the newest first. Sort by timestamp.
- An Android service of a driver is made once for the process, but each test has a new graph. Left bound, the next
  test's plugin binds the old service, whose objects belong to the old graph: its link runs there and the wizard waits
  for ever. `tearDown` therefore stops the driver as a real stop does and waits until its services are gone.
- `startBolus` adds the bolus from a coroutine. A stop right after it can come before the queue has the bolus. Then the
  stop does nothing, and the pump gives the whole bolus. At FAST speed the scenario still passes, and it tests nothing:
  only the run at real speed failed, because the bolus took longer than the limit (Medtrum, 2026-12-30). Wait for
  `commandQueue.bolusInQueue()` before the stop, and check that the pump gave less than the whole bolus.
- `commandQueue.clear()` leaves the running command running. A driver stopped under it connects again for it and
  writes its pump into the settings, which the next test has already cleared: that test starts as paired, and its
  pairing hung. `tearDown` waits for the queue before it stops the driver.
- `RetryRule` runs a test once more after a timeout, never after a wrong result (an `AssertionError`). A flake shows
  only in the log: grep the logcat for `RetryRule: `. So a scenario check reports a wrong result with an assertion,
  not with `check`/`checkNotNull`, which throw `IllegalStateException` and would be retried.
- The log buffer of the emulator is too small for a whole class: after a run of 58 minutes its first 6 minutes were
  gone, and a retry in them would not have been seen. Write the log to a file from the start instead: after
  `adb -s <serial> logcat -c`, run `adb -s <serial> logcat > logcat.txt` in the background until the run ends.
- The queue drops a status read while another one waits or runs, and reports it as failed. A driver start queues one,
  and during a bolus it waits for the bolus end. The `readStatus` step waits for that one first, and asks again when the
  driver's own read still came in between (CircleCI 43396, after a driver reload).
- A driver that keeps no pump state is ready (`isInitialized()`) only after its first status read, as at an app start.
  Right after a reload, check `isConfigured()`.
- A driver that cannot tell at once whether a bolus start reached the pump may count the whole amount and decide later,
  from the pump, once the bolus would have ended. Give such a check a longer limit (`checkBolusRecords(BOLUS_TIMEOUT)`).
  A record it sets to 0 U counts as no record.
- A pump clock can be a second or two behind the phone, so the record of the first command can be timed just before the
  first profile. AAPS once dropped it ("No profile running") and the first Dana temp basal failed now and then in CI;
  now PumpSync gives such a record the first profile. `pair()` adds no extra wait after the profile, so the scenarios
  keep checking that.
- A scenario checks the records as soon as the queue is idle. A driver that stores what a status read found from a
  launched coroutine can store it after the check: the Equil decision on an extended bolus whose answer was lost was
  right in the log and still failed the check. Store it before the read ends.
- After a real-pump test, copy what the pump did into the emulator (mark the source and the date). The DanaR emulator
  gives progress in 0.05 U steps, one more step after a stop, writes the bolus to its history 2 s after the end, and
  refuses two connects after a broken link, all as a real DanaRv2 did. Its Korean variant steps 0.1 U and stops at its
  last progress, starts a link with 0x0301, 0x0302, 0x0303, and ends a history read with no "done", as a real Korean
  DanaR did (the driver ends the read after 10 s with nothing from the pump).
- PumpSync takes a record from the last minute before a pump registration as the new pump's. A scenario about records
  from before a registration (a pump paired again, a pump change) at FAST speed passes on that minute, not on the path
  it means to test: wait past it, as `aPumpPairedAgainKeepsWhatItRuns` does, and check in the log which path ran.
- An emulated pump keeps its name (its serial) after an unpair, as a real one. Only `replaceWithNewPump` makes it
  another pump. The Dana RS unpair once removed the emulator's name, so a pump paired again came back as a new one.
- A stop of the insulin on the pump is a 0 U/h temp basal of type PUMP_SUSPEND in AAPS. `checkSuspend` checks it, and a
  temp basal check while the pump is stopped would compare the wrong things.
- A driver may send a command again after no answer (the DanaR sends a temp basal cancel again). Check the end state
  after a status read, not the state between the two sends.
- A pump that gives high temp basals as extended boluses (the DanaR with "Use extended boluses for >200%", on by
  default) stores every extended bolus as one that stands for a temp basal. `checkExtendedBolus` expects what
  `isFakingTempsByExtendedBoluses` says.
- An alarm reaches the user in two ways: from a background thread as the full-screen alarm notification, from the main
  thread as the alarm screen. `checkUrgentAlarmSince` accepts either.
- A driver's own database, as the stored pump log of Aaruy (the driver lives on the `aaruy` branch, not on dev), is a
  file. It outlives the test graph, so a test finds the rows of the tests before it. A driver must not take an old row
  for a new event; Aaruy tells them apart by the row id. It also outlives a run: `adb install -r` keeps it. The Diaconn
  driver keeps its rows by pump id, and an emulated G8 draws its serial at random from 10000 to 19999: after some 160
  emulated pumps on one emulator, a new pump drew the serial of an old one, took that pump's log as read and never read
  its own new records (two missing boluses, 2026-12-07). Two pumps with one id cannot exist for real, so the adapter
  clears the driver's database before the first pairing of a test (`DiaconnPumpUnderTest.forgetEarlierPumps`), and
  never before a second one. Cleared at every pairing, the history read after a second pairing read the start of a
  running temp basal again, and AAPS got it back whole. The real app keeps its database: a real G8 paired again lost
  its temp basal from the unpair to the new pairing, and the scenario passed (2026-12-11).
- After a profile write AAPS stores the switch with the basal the pump reports (`deliveredBasal`), not the asked one. A
  write the driver took as done by mistake therefore does not show as the new basal: AAPS runs the switch with the old
  basal. Check whether AAPS stored the switch (`profileWrittenOnce`), not its basal. A report further than
  max(0.1 U/h, 2 basal steps) from the asked basal is refused with its own FAILED_UPDATE_PROFILE alarm, which hides
  the driver's own result: keep the new basal close to the old one in such a test.
- Both a stored profile switch and `EventProfileChangeRequested` make AAPS write the profile. `switchProfile` sends
  both and tries again until the pump has it; to see the result of one write, only store the switch.
- `pair()` can return while a profile request of the pairing still waits in the queue's profile collector. A switch
  stored right after it is then written twice: once for that request, once for its own. After a lost write the second
  one goes through and PROFILE_SET_OK takes the place of the failure alarm. Check what a write did when it ends
  (`profileWrittenOnce`), not after the queue is idle. A DanaR check of the alarm after `awaitQueueIdle` failed now
  and then in CI (42918, 42920, 42983).
- A temp basal at the base rate of the test profile (`PumpScenario.BASAL_RATE`) is no temp basal: a driver cancels
  instead and AAPS stores none. A pump-specific test that wants a temp basal asks a rate above it.
- A driver may wait a fixed time after a write: the Diaconn G8 waits 30 s after a basal write. The pairing writes the
  profile, so give such a pump a longer pairing limit, and expect each profile step to take that long.
- A pump screen can disable its buttons while the queue has the link, also the 5 s it keeps the link after its last
  command. A tap in that time does nothing, and the test then waits 30 s for a screen that never opens. In a screen test
  wait until the button is enabled, as `TandemScreens.awaitEnabled` does. `awaitQueueIdle` is not enough.
- A pump with a vendor cloud (the Diaconn G8 sends its log there): an emulated pump must never reach it. The driver skips
  the cloud while it is emulated, the emulated serial is random and not a real pump's, and the adapter turns the cloud
  setting off. One run with a copied real serial once asked the real cloud for that pump's log.
- A real pump may carry out a setting a moment after it answered the confirm: a Diaconn G8 starts a temp basal 1.8 s
  later and stops one 1.2 s later. It holds a request that comes in between and answers it when the setting is done. An
  emulator that answers at once with the old state makes failures no real pump gives (a start after a stop refused, a
  history read with no record yet). Copy the hold, not only the delay.
- A driver may take the time of a pump record, in whole seconds, as its id (the Diaconn G8 does). A real pump's own
  timing keeps two records of one kind out of one second; an emulator at FAST speed does not, and AAPS then takes two
  records for one. Keep the FAST time of such an action at 1 s or more.
  The Medtrum driver does this too. Its scenario passed on many runs and then failed, when two temp basals began in one
  second: AAPS had no record of the second one. Its emulator now answers a start when the second of that start is over.
- The queue's idle check passes in the gap when a driver queues a follow-up (a history read) from a launched coroutine
  after its command ends. The check then misses the record the read stores, now and then, in CI only. The driver queues
  it before the command ends: `launch(start = CoroutineStart.UNDISPATCHED)` adds it at once.
- AAPS can run the profile before the pump has it: the write is queued a moment later. `pair()` waits until the pump
  gives the profile's basal, or a fault a test sets right after the pairing hits the pairing's write.
- A report of the pump is not always "ready". The Diaconn G8 reports a basal write at about 23.5 s, then still refuses
  the start of that basal; it took it at 30.5 s. Test a shorter wait on the real pump before the emulator copies it.
- A driver may read "connected" from a value its own radio code writes. The Omnipod drivers keep the link state in the
  pod state, written by the real connection class. The emulator replaces that class, so it must write the same value
  at the same moments, or the queue asks for a connection again and again while the link is up.
- A driver without the shared BLE transport (the Omnipod drivers) needs its own seam: an interface for all it asks of
  Bluetooth (scan, connect, bond), with the real radio and the emulator behind it. Put the emulator at the lowest
  interface the driver has, so its own packet, pairing and encryption code still runs against the emulated pump.
- A pump that reports its reservoir only below a limit (a pod says only "more than 50 U" above 50 U): the scenarios
  follow a bolus by the reservoir, so the emulated pump starts at that limit. Say so in the emulator: it is not what a
  new pump holds.
- A pod has no stop on its screens, but its drivers write a profile as "stop the pod, then send the basal". A test
  that needs a stopped pod loses the second command (`loseCommand(BASAL_PROFILE)`, then `profileWrittenOnce`). That is
  also how a user comes to see "Resume Delivery".
- A percent pump turns the loop's rate into a percent of the base rate. A trap needs a base on which the rate is a
  float error away from a step and still under the limits (1 U/h, 200 %): the amount scenario switches to 80 %.
- The queue keeps a link 5 s after its last command, also after an unpair. A test that pairs again at once sends the
  first pairing command on that link, which no user can do through the wizard's screens: the Equil emulator then
  answered with the ended session, and the pairing hung. Wait with `checkLinkClosed()` (or longer, as a user does)
  before the new pairing.
- A driver may keep its link open by design: the Tandem driver keeps its pumpX2 link. Its adapter sets
  `keepsLinkOpen = true`, and `checkLinkClosed` then checks nothing. Do not `@Ignore` the tests that check the link: seven
  shared tests call it (`fullRun` among them, which is not `open`), and they test much more than the link.
- A pump that only another app can stop, and only while AAPS does not run (a Tandem Mobi with ControlX2): skip the
  shared `aSuspendOnThePumpIsRecorded` and test the stop in `switchPumpAwayAndBack { ... }`, whose `whileAway` step runs
  while the driver is stopped. The emulator's `suspendOnPump` then returns false while a link is up.
- A driver rule that compares times (`SystemClock.elapsedRealtime()`) cannot be tested on the JVM: the Android stub
  gives 0 there, so every time is the same and a `<=` is always true. The Dash driver takes a status answer that came
  after a command was made as the answer about that command. A status read put between "made" and "sent" broke that
  rule, and every JVM test passed. A scenario on the emulator has the real clock: test such a rule there, with a lost
  command and with a lost answer.
- A pod driver reads the status before a command whose sequence number the pod already gives as its last one (the pod
  gives 4 bits). A scenario that needs this reads the status until the numbers meet
  (`readStatusUntilTheNextNumberIsTheLastProgrammingNumber`). Check in the log that the read came: "a status read
  first".
- Records that a test puts into the history of an emulated pump each need a time of their own, also against a record that the
  driver moves. The Dana history keeps one record per time, and a daily total gets the start of its day. A test that put a
  bolus 2 hours back failed when it started at 02:00 (CircleCI 43577). To check such a time, set the clock of a temporary
  emulator: `cmd time_detector set_auto_detection_enabled false`, then `cmd alarm set-time <epoch ms>`. Look in the log that
  the records really had that time.
