# CGM driver acceptance

What a CGM driver must pass before it counts as done. Section B is for every BG source, also one that only receives
readings from another app. A driver is not reviewed against a plan of its own: it passes these requirements, or a
requirement is marked as not possible for that transmitter, with the reason.

Each requirement has an id (B1, D1, E1, ...) so a review, a PR or a test can name it. **Must** is required.
**Should** is expected; a driver that does not do it says why. How to build it is in `CGM_DESIGN.md`. This file says
what has to pass, not how.

**A new driver meets every Must before it is merged, sections K and T2 included.** Only section I waits for a release of
the iOS app. "Android first, the rest later" does not pass: a driver written without `BleCentral` and shared code has to
be written twice, and tested on a real transmitter twice. Only the drivers named under "Exceptions" are still on the
way, and no driver is added to them. A source that only receives readings from another app is not a driver: only section
B is for it.

## B. Readings (every BG source)

- **B1 No reading from the future.** A reading more than 2 minutes ahead of the phone is not stored. As the newest
  reading it would make every real one look "not newer" until the clock passes it.
- **B2 Only readings are stored.** A value the sensor marks as not a reading (an error code, "glucose unavailable",
  out of the sensor's range) is not passed on as a glucose value.
- **B3 The sensor's time.** A reading is stored with the time the sensor gives it, not the time it arrived.
- **B4 Once.** A reading that arrives again (a backfill, a repeated broadcast) is stored once.
- **B5 The sensor change.** A new sensor is recorded once, at its insertion time. A time of 0, a zero date of the
  device (2000-01-01 on the 365) or a time in the future records nothing.
- **B6 No made-up values.** A value the source does not have (battery, sensor lifetime) is "none", never a number to
  fill the field.
- **B7 The user's settings stay the user's.** A source does not write the user's preferences. What it knows (the
  sensor lifetime) it reports through `BgSource`, and core decides.
- **B8 Calibration.** `calibrationMode` says truly where a calibration goes. A source in `CalibrationMode.SOURCE`
  gives `calibrationRangeMgdl` when the sensor takes less than the dialog offers.

## D. Driver rules (checked in review)

- **D1 Start and stop.** The start loads everything the driver needs from its store. The stop leaves nothing in memory
  that the next start would trust, and nothing of the old link runs on. A reload gives the same transmitter.
- **D2 The driver owns the link.** All talk to the transmitter goes through the driver, on its thread. A screen or a
  ViewModel does not talk to the transmitter directly.
- **D3 No test code.** Faults, events and speed live in the emulator. The driver cannot tell a test from a real
  transmitter.
- **D4 A lost link comes back.** The driver tries again by itself with a back-off. It replaces a link that brings no
  data. It does not loop without a pause, also when the transmitter closes the link each time.
- **D5 The gap is filled.** After a gap, the readings the transmitter keeps are read from its history and stored, each
  once (B4).
- **D6 Pairing.** The wizard uses the shared steps. The scan looks for the transmitter's service, never its name, and
  ends by itself and at once when Bluetooth is off or not allowed.
- **D7 Unpairing.** Unpair closes the link and removes the phone's bond where the platform can. Where it cannot (iOS),
  the user is told how to forget the transmitter before pairing again.
- **D8 Calibration.** A calibration goes through the AAPS dialog. A refused one is reported as failed, with the
  reason, and does not end the link.
- **D9 Vendor account.** The login and the keys are in the driver's store, never in a log. An upload to the vendor
  cloud is the user's choice. A step that needs the vendor server sends nothing while offline.
- **D10 The driver defines what is its own in its own module.** Its names in the user log (`LogSourceOwner.logSources`),
  its icon and pictures, and the switch for its emulator (`ExternalOptionCatalogue`) are in the driver's module, as
  `DexcomG7Options`. A switch of a CGM is no pump emulator: the pump beside an emulated sensor can be a real one.
  The files of the driver are where `CGM_DESIGN.md`, section 2, puts them, and every change outside the module that is
  not listed there has its reason in the PR.

## A. Alarms (checked in review)

How the core shows, rings and silences an alert is in `PUMP_DESIGN.md`, section 2; what is different for a CGM is in
`CGM_DESIGN.md`, section 5.

- **A1** Every device or error alarm the transmitter raises goes through the alert core (`Alerts`). Messages that are
  not alarms stay plain cards.
- **A1b** The driver raises no glucose alarm (low, high, falling or rising fast, predictive) and no missed-readings
  alarm: the core's BG alarms raise those for every source (`ALARMS.md`, section 6). Until the core BG alarms exist,
  the driver keeps its transmitter's glucose alarms ringing, so the user is never without one.
- **A2** The driver plays no sound and has no notification channel, alarm screen or foreground check of its own.
- **A3** The severity follows what the transmitter's event does to dosing (`DosingEffect`, decided 2026-11-24): no
  reading, or one that cannot be trusted, is `NOW` (CRITICAL); affected soon unless the user acts (a battery nearly
  empty, a calibration due) is `SOON` (WARNING); something to do that does not affect dosing is `ACTION` (WARNING);
  the rest is `INFO`. A glucose alarm of the transmitter is `GLUCOSE`, and the driver raises none (A1b).
- **A4** The start raises again what the transmitter still holds, with the same key and `raisedAt`. `raisedAt` comes
  from the transmitter or the driver's store, never from the time of the call.
- **A5** The step on the transmitter (confirm the alarm), where there is one, is the alert's action.
- **A6** The driver resolves an alert when the transmitter drops it, and all of them when it stops, is unpaired or
  another source is chosen.
- **A7** Each alert has a kind of the driver's own (`AlertKind`): one kind per title the user sees, not one per alarm
  code, with the `DosingEffect` of the codes shown under it. Its group follows from those (`AlertGroup.of`), and a
  kind with a code that affects dosing is protected: the user cannot set it to Silent or Off. As `EversenseAlertKind`.
- **A8** The kinds are in the driver's `AlertKindCatalogue`, bound in its DI registration (`@Provides @IntoSet`), with
  `inUse()` true while the driver is the BG source. Then they are in Settings > Alerts > Alert kinds, under the CGM,
  and the user's choice for each applies.
- **A9** An alert that stays while the transmitter holds it is `AlertLifetime.CONDITION`, and the driver resolves it
  (A6). One the transmitter never says has ended, or a message that only needs to be read, is `AlertLifetime.EVENT`,
  and answering it ends it. The lifetime decides the alarm screen: a button per silence length for a condition, Mute
  5 min and Silence for an event, both closing the screen.
- **A10** The title and the text are `TextRef`s - string resources, with a transmitter value as an argument - never
  resolved text, so each phone shows them in its own language, iOS too.

## K. A driver in shared code (KMP)

Must for a new driver. How to do it is in the `kmp-module-flip` skill and in `CGM_DESIGN.md`, section 6. Eversense is the
example.

- **K1** The driver logic, its screens and its view models are in commonMain; platform work is behind ports, with the
  Android implementation in androidMain. The decoding of the readings and the login are driver logic: they are Kotlin,
  not a native library, which would need a build of its own for each platform.
- **K2** A platform without the driver's ports has no such driver: the driver is registered by a binding container
  that each platform includes. A port that iOS does not have yet (NFC, for example) keeps the driver out of the iOS app.
  It does not excuse K1, K3 or T2.
- **K3** The driver's shared code builds for iOS and its shared tests run there (`.github/workflows/ios-ci.yml`), also
  while the iOS app does not have the driver (K2).

## E. Emulator (in the tree, next to the driver)

- **E1** The emulator implements `CgmEmulatorControl`. A hook the transmitter cannot do returns false, so a missing
  hook never looks like a passed test.
- **E2** Each behaviour copies something seen on a real transmitter, with the source and the date in a comment. A
  guess is marked `UNVERIFIED`, with what is guessed.
- **E3** The transmitter clock is the phone clock, unless a test sets it off on purpose. A test does not make readings
  come faster than the transmitter gives them: it asks for the next one.
- **E4** The emulator saves and restores its state, for the app restart test.
- **E5** An emulated transmitter never reaches a vendor cloud, a real account or a real transmitter's identity.
- **E6** Timing copied from the real transmitter where the driver depends on it: the keep-alive, the first data after
  the sign-in, messages in parts.

## S. Scenario suite (the driver against its emulator, through the plugin and the database)

The emulator tests of a driver (scenarios and screens) are in its own module, in `src/appTest/kotlin`. `:app` finds and
compiles them, so a new driver adds no test file there.

A class `<Cgm>ScenarioTest : AbstractCgmScenarioTest()` runs all of these. A scenario the transmitter cannot do is
`@Ignore`d in that class, with the reason.

Each scenario also checks that AAPS stored only what the transmitter gave out: the value, the time, and each reading once.

- **S1** `fullRun`: nothing is stored before the first sensor. Then the pairing, the readings that the transmitter had
  before it, the sensor change, a calibration that reaches the transmitter, and the next reading. A transmitter that
  can be unpaired ends with the unpairing. No alarm where there is nothing to alarm about.
- **S2** Readings: `outOfRangeAndBackFillsTheGap`. Not built: `aReadingFromTheFutureIsNotStored` and
  `aTransmitterClockOffIsSet`, for a transmitter that sends times. The first one that does (Eversense) brings them.
- **S3** The sensor: `aFailedSensorAlertsUntilTheNextOne` (the new sensor is recorded once, at its insertion time).
- **S4** The link: `aLostAnswerKeepsTheLink`, `aTransmitterThatForgotThePhoneIsPairedAgain`, `bluetoothOffAndOn`.
- **S5** The driver itself: `aDriverReloadKeepsTheTransmitter`, `aSourceSwitchedAwayAndBackKeepsTheTransmitter`.
- **S6** Alarms: `aFailedSensorAlertsUntilTheNextOne`, `aDroppedAlarmIsResolved`, `aStopResolvesAllAlarms`, and
  `aLowGlucoseIsTheCoresAlarm` (a low reading rings once, from the core's BG alarm, not from the driver).
- **S7** Calibration: `aRefusedCalibrationIsReportedAndKeepsTheLink`, `aCalibrationWhoseAnswerIsLostIsNotSentAgain`.
- **S8** App restart: `appKilledAndStartedAgain` keeps the transmitter and stores no reading twice.
- **S9** Transmitter-specific behaviour has a scenario of its own (Eversense: the placement guide, the 365
  registration with the vendor server).

## U. Screens (one test per driver)

- **U1** Pairing through the driver's own wizard screens, against the emulator.
- **U2** The status screen shows the values read from the transmitter, and "sync now" reads them again.
- **U3** A calibration from the dialog reaches the emulator.
- **U4** The driver's own screens (Eversense: the placement guide) open and close.
- **U5** The system Back on each sub-screen leads to the driver's overview, not out of the page.
- **U6** Unpair, with its confirm dialog.

## T. JVM tests

- **T1** Must: each message seen on a real transmitter is parsed in a unit test with the real bytes, with the date and
  the firmware in a comment.
- **T2** Must: the driver talks through the shared `BleCentral`, and its emulator is an `EmulatedPeripheral` on
  `EmulatedBleCentral`. The driver has no Bluetooth code of its own: no `BluetoothGatt`, no scanner, no bond receiver.
  Something the driver needs and `BleCentral` does not have is added to `BleCentral`, for every driver.
- **T3** Should: the driver against its emulator on the JVM, in virtual time, so the unit run covers the link rules.
- **T4** Must, with A7: every alarm code of the transmitter has its kind or is a glucose alarm the driver does not
  raise, a kind is protected exactly when one of its codes affects dosing, and it is in the CGM group of its effects
  (as `EversenseAlertKindTest`).

## R. Real transmitter (a person runs these)

Each driver change is tested on a real transmitter before it is called done. The full list is run once for a new
driver, and again for what a change touches. The result goes in the PR, with the date, the transmitter and its
firmware.

- **R1** Pairing, the sign-in and the first reading.
- **R2** Readings for an hour: each one stored once, with the values and times the vendor's receiver or app shows.
- **R3** The phone out of range for 30 minutes: the gap is filled from the history.
- **R4** A calibration accepted, and one refused.
- **R5** A new sensor: the sensor change recorded once, with its insertion time, and the sensor age right.
- **R6** A transmitter alarm that can be raised without harm (Eversense: the transmitter off the sensor) rings in AAPS.
  One tap on a length (15 min or 30 min, also 1 h when it is not critical) silences it and closes the screen, and
  the alert ends when the transmitter drops it.
- **R7** Bluetooth off and on, and the phone asleep for an hour: the readings go on.
- **R8** The app restarted: the transmitter is kept, no reading is stored twice.
- **R9** Unpair, then pair again, also with the vendor app after AAPS.
- **R10** The transmitter clock off: set at the next sync.
- **R11** The vendor cloud upload, when the user turned it on, received in the vendor's account.

## I. The transmitter on an iPhone (a person runs these)

For a driver that the iOS app registers (K2). The simulator has no Bluetooth, so these tests need a real iPhone. A pass
on Android does not count here.

This section is not needed to merge a driver, because a contributor may have no iPhone. It is needed before a release of
the iOS app offers the driver. Until then the driver has a line under "Exceptions" that says which of these tests have
not run. The result goes in the PR, with the date, the transmitter and its firmware, the iPhone model and the iOS
version. Never write a serial number there.

iOS stops an app that is not on the screen about 10 seconds after a Bluetooth event. While the app holds background time
(`IosBackgroundTime`), it is about 30 seconds. The timers of the app stand still then. The readings of the CGM wake the
app, so they also keep the loop running.

- **I1 The R tests.** R1 to R11 pass on an iPhone, as far as the transmitter can do them.
- **I2 A night in the background.** The phone is locked for 8 hours, with AAPS not on the screen. Each reading is stored
  once, and in time: no reading waits until the user opens AAPS. Do it once with a pump and once with the virtual pump,
  because a real pump wakes the app too.
- **I3 The next connect waits in iOS, not in the app (checked in review).** After a link lost by the radio, or one that
  went silent, the driver asks iOS for the next connect with no time limit, and no wait of its own comes first. Such a
  wait stands still with the app, and then no reading comes. A pause that D4 needs is short enough to end while iOS
  still runs the app.
- **I4 Out of range while the phone is locked.** Take the phone away for 30 minutes and bring it back. The readings go
  on and the gap is filled from the history, and nobody opens AAPS for it.
- **I5 The app ended.** After the next start the transmitter is still paired and no reading is stored twice. Do it in
  three ways:
  - iOS ends the app: iOS starts AAPS again when the transmitter connects, and the readings go on.
  - The user swipes the app away: iOS does not start AAPS again, so the readings stop until the user opens it. This is
    not a failure of the driver. The missed readings alarm of I6 still rings.
  - The phone restarts: write down what happens before the first unlock and after it.
- **I6 The missed readings alarm with the phone locked.** This alarm is off by default: turn it on first, and write down
  the limit of the test (15 minutes is the lowest). Keep the transmitter out of range for longer than that. The alarm
  rings with AAPS not on the screen, although no reading wakes the app. iOS plays it as the sound of a notification, so
  the phone must not be on silent.
- **I7 A low alarm with the phone locked.** A low reading rings with AAPS not on the screen and the phone set to silent.
  The setting that overrides Do Not Disturb is on, as it is by default. Use a real transmitter, because an emulated one
  does not wake a locked phone. Never make a real low: raise the limit of the low alarm above the reading of now, and
  put it back after the test. Write down what the user gets with that setting off.
- **I8 No address and no bond.** iOS gives no MAC address, and its id of a transmitter is different on each phone. The
  driver finds the transmitter by what it advertises and stores the id that iOS gave. When iOS does
  not know the stored id, the driver finds the transmitter again or says that it must be paired again. It does not try
  to connect for ever.
- **I9 Permission refused or Bluetooth off.** The pair screen says what is wrong and what to do. Test it with Bluetooth
  off, and with each permission that the driver uses on iOS refused (Bluetooth, camera, NFC).

## C. CI and coverage

- **C1** The scenario class runs in CircleCI shard D (it gets there by `@ShardD` on the base class), and has its time in
  `part_seconds` of `.circleci/scenario-worker.sh`.
- **C2** The screens test runs in a CircleCI shard.
- **C3** The driver's module has at least 80 % line coverage on Codecov, with the instrumented results.

## Exceptions

A requirement that a driver cannot meet stays visible:

- an `@Ignore` with the reason on the scenario or screen test, or
- a `false` from the emulator hook, with a comment, or
- a line in the PR that names the requirement and the reason.

A requirement left out silently counts as not passed.

"Not done yet" is not a reason for a new driver. The reason says what about the transmitter, the platform or the available
hardware makes the requirement impossible. The "not yet" lines below are open work of the drivers named there. Each line
goes when its driver meets it.

Known exceptions on 2026-11-21 (the Eversense alarm line went on 2026-11-27: it raises through `Alerts` with kinds of
its own now, and its glucose alarms raise nothing, as the core BG alarms exist):

- **Every receiver, B1 and B5:** only Glunovo and Intelligo refuse a reading from the future; storage checks neither
  time. Decided: one check in storage for every source (`CGM_DESIGN.md`, section 3), not built yet.
- **Eversense, E1 and E4:** the emulator has no `CgmEmulatorControl` and no saved state. E2: it is built from the
  driver's code, so all of it is `UNVERIFIED`.
- **Eversense, S1-S9 and C1:** there is no `EversenseScenarioTest` yet, it needs E1 first. The host tests cover part of
  S2, S4, S6 and S7 against the emulator, without the database.
- **Eversense, U1-U6 and C2:** screen tests exist for the navigation and the status, not one class per this list.
- **Eversense, T1:** no real frames recorded yet. The golden tests pin the output of the first driver, which proves
  "same as before", not "right".
- **Eversense, R:** only R1 in part, on a test 365 without a sensor (2026-11-21): pairing, sign-in, registration,
  full sync; no readings. Nothing on an E3.
- **Eversense, I1-I9:** not run as section I asks. A 365 with a sensor feeds the loop on an iPhone 15 Pro Max (iOS
  27.2.1). Seen there on 2026-12-28: with AAPS not on the screen, the readings came and the loop ran. After Bluetooth
  was off for 3 minutes, the link came back by itself 11 s after Bluetooth was on, and the missed reading was filled in.
  With the process ended (I5), iOS started AAPS again 28 s later, at the next packet of the transmitter. With AAPS
  swiped away, iOS did not start it again. After a start by hand the link was up in 1 s. A first run for I2, 2 hours
  and 13 minutes and not the night: the phone was locked and off the cable, with an Omnipod 5 as the pump, and nobody
  opened AAPS. All 27 readings were stored once, 5 minutes apart, and the packet that wakes AAPS came every minute. The
  night, I2 with the virtual pump, I4, I6, I7 and I8 are open.

Known exceptions of the Dexcom ONE+ / G7 driver on 2026-12-25 (`:plugins:source:dexcomg7`, branch `dexcom`; it is on
`BleCentral` and in shared code since then, so the T2, D2, K1-K3 and S4 lines went):

- **T2, not run with a sensor:** since the driver uses `BleCentral`, it has run only against its emulator: no real
  sensor on a phone or on the watch.
- **K2 and I1-I9, not run on an iPhone:** the driver is in the iOS app, and its rules for an iPhone (a connect without a
  time limit, no scan) pass against the emulator (`EmulatedG7OnIPhoneTest`). It has not paired with a real sensor from
  an iPhone. The iPhone's camera reads the code of a real applicator, with its separators (`0x1D`): seen on 2026-12-26.
- **E2:** the emulator (`:plugins:source:dexcomg7:emulator`) is built from the driver's code and the field logs in its
  comments. Nothing was recorded for it, so all of it is `UNVERIFIED`.
- **S1:** a G7 has no unpairing. **S2:** it sends the age of a reading, not a time, so its clock cannot be off. **S9:**
  the pre-soak has no scenario. Its switch needs 6 readings (about 30 minutes), too long for CI; `DexcomG7UiTest`
  covers the start of a pre-soak.
- **T3:** `EmulatedG7DriverTest`, `EmulatedG7OnIPhoneTest` and `EmulatedG7LoginTest` run on the real clock, not in
  virtual time.
- **U1-U6 and C2:** `DexcomG7UiTest` covers U1 with two sensors, and what the overview shows of them. U2-U6 have no test.
- **A1b:** the watch raises a low alarm of its own with direct-to-watch, only while the phone has sent nothing for 15
  minutes.
- **R1-R10:** not run since the driver moved to the alerts and the calibration of the core.

Known exceptions of the FreeStyle Libre 2 / 2 Plus driver on 2026-12-27 (`:plugins:source:libre2`, branch `libre2plus`):

- **B3:** a reading gets the time of its sensor minute on a clock that the driver keeps for each sensor
  (`Libre2SensorTime`). It starts with the sensor start and follows the phone clock in small steps, because the clock of
  the sensor drifts. After a big difference (a changed phone clock, or a long time without a link) it takes the phone
  time at once. So history values from a long gap can be some minutes off.
- **D6:** pairing is an NFC scan, not the shared wizard steps. The NFC pairing gives the Bluetooth address, so the
  driver never scans: it makes a background connect (`androidAutoConnect`) to that address. When Bluetooth is off, the
  link waits until it is on again and does not end.
- **D7:** the driver makes no bond, so there is no bond to remove.
- **A5:** a Libre 2 has no alarm to confirm on the sensor, so its alerts have no action.
- **T1, met with a local recording, not in CI:** a recording of a real sensor holds the sensor's uid and the glucose
  values of the person who wears it, so it is health data and is not in the repo. `Libre2Recorder` (option file
  `record_libre2`) records the bytes, and `Libre2RecordingReplayTest` decodes each line again and compares it with the
  recording. It is a unit test that gets the path of the recording in `LIBRE2_RECORDING`. Without one it is skipped, so
  CI does not run it (`.gitignore` has `libre2-recording*.jsonl`). Last pass: 2026-12-27, with the Kotlin decoding. The
  recording was made on 2026-12-16 with the C++ code that the driver had then, FreeStyle Libre 2 Plus (EU), Gen 1
  security: 6 NFC scans, 5 Bluetooth frames and 1 unlock. The test shows that the decoding gives the same result as when
  it was recorded, not that the result is correct. The NFC data gives the sensor type, not a firmware version, so the
  firmware is not known. The emulator has a format of its own, so it does not check the decoding. What CI runs instead:
  the decoding against golden files that the C++ code of Juggluco wrote for made-up bytes
  (`plugins/source/libre2/src/commonTest/resources/README.md`).
- **T2, run with a Gen 1 sensor:** on 2026-12-27 the link over `BleCentral` (`Libre2SensorLink`) logged in to a real
  FreeStyle Libre 2 Plus (EU) sensor and stored a value each minute for 3 minutes. The sensor refused the first pairing
  four times, with status 133, and took the second pairing. Why it refused the first one is not known. The gen 2 login
  has run only with made-up bytes. Only R7 covers the wake alarm (`Libre2WakeAlarm`).
- **T3:** the link runs in virtual time, with a scripted sensor (`Libre2SensorLinkTest`) and with the emulated one
  (`Libre2EmulatedLinkTest`). `Libre2ManagerConsentTest` and `Libre2ManagerStoringTest` run the real `Libre2Manager`
  against the emulator, with a stub for the link: the NFC part, and what is stored from scans and frames. No JVM test
  runs the manager and the link together, only the scenarios do.
- **K2:** only the Android app has the driver. iOS has no port for NFC and the wake alarm yet, so `Libre2Registration` is
  included on Android only (`Libre2AndroidRegistration`).
- **E2:** the emulator (`app.aaps.plugins.source.libre2.emulator`) copies the timing of a Libre 2 from the Juggluco sources and the
  NFC and Bluetooth layouts that xDrip+ and Juggluco document. On 2026-12-15 all of it was checked against a real
  FreeStyle Libre 2 Plus (EU) sensor and matched: the reading each minute and the warm-up, what an NFC scan gives, which
  minutes a Bluetooth frame carries (2, 4, 6, 7, 12 and 15 minutes back, and the last 3 quarter hours), the unlock, and
  a failed sensor. The decoding uses the trend minutes, but does not give them out: AAPS gets the newest minute, and the
  quarter hours that are 17 minutes old or more (a frame has the newest one, a scan 31). The emulator gives the same.
- **S1:** `fullRun` makes no calibration (see S7). A sensor can be removed on its screen, but `fullRun` does not end
  with that.
- **S2 and S4, changed:** a Libre 2 keeps only a short history, so a minute counts as given out only when it was in a
  frame or a scan that reached the phone. `CgmUnderTest.readingsIn` is 8 for a Libre 2, against 30 for the G7 (2.5 hours
  at 5 minutes): the history has one value each quarter hour, so `checkNoGap` can only expect the 8 or more quarter hours
  that are always in the last 2.5 hours. `outOfRangeAndBackFillsTheGap`, `bluetoothOffAndOn` and
  `aLostAnswerKeepsTheLink` are its own versions: the missed minutes stay missing, and the values go on after them. A
  longer gap gets its quarter hours (`Libre2ManagerStoringTest`). A Libre 2 does not answer a request, so there is no
  lost history answer.
- **S6:** the driver raises its alert after 3 bad values in a row, with no other wait. One bad NFC scan is enough too, but
  not the scan that pairs the sensor: it can have no value although the sensor is good.
- **S7:** `CalibrationMode.AAPS`: a Libre 2 is calibrated in the factory and takes no calibration. Both tests are
  `@Ignore`d with that reason.
- **S9:** what only a Libre 2 does has JVM tests only, no scenario: one sensor stores while two send
  (`Libre2StoringSensorTest`), and no write to a sensor before the user agrees (`Libre2EmulatorTest`,
  `Libre2ManagerConsentTest`).
- **S3, `aFailedSensorAlertsUntilTheNextOne`, changed:** the alert ends with the scan of the new sensor, as in the
  shared test. But the sensor change is not recorded at the scan: only one Libre 2 stores, and the new sensor takes
  over when it gives values and the failed one has stopped. The new sensor is in its 60 minute warmup, so its sensor
  change comes after the warmup, at its insertion time. The Libre 2 version checks that two frames in the warmup
  record no sensor change. The takeover and its sensor change have JVM tests (`Libre2StoringSensorTest`,
  `Libre2ManagerStoringTest`).
- **`appKilledAndStartedAgain`, changed:** run 1 waits for the first frame. A value comes each minute, so the shared
  "end before the first live reading" leaves no time for that step.
- **U1-U6:** `Libre2UiTest` covers U1 with a new sensor and with one that runs already, U2, U4 (the driver log), U5 and
  U6. The scan steps have buttons in place of NFC, so no test scans over real NFC. For U2 there is no "sync now": a
  Libre 2 does not answer a request. U3 does not apply (see S7). No screen test covers a second sensor
  (`Libre2ViewModelTest`: which sensor is on which tab) and the sensor states with a problem
  (`Libre2StatusStateTest`: what the status shows).
- **C1 and C2, met:** the first run on CircleCI was the one after the merge (43405, 2026-12-27, commit `25e3767aa1`).
  `Libre2ScenarioTest` and its app restart passed in shard D, and `Libre2UiTest` in shard C.
- **C3, not checked:** the unit tests alone give 77.3 % on Codecov. CircleCI sends the instrumented results only when its
  whole run is green, and a DanaR v2 scenario failed in that run.
- **R1:** passed on 2026-12-27 with a real FreeStyle Libre 2 Plus (EU) sensor on a Pixel 8, with the Kotlin decoding and
  the link over `BleCentral` (commit `fd2c99aeba`): pairing, login and the first values. It needed a second pairing, see T2.
- **R2, R3 and R5-R10:** reported as passed by the tester on 2026-12-27, with a real sensor on a Pixel 8 and the same
  commit (`fd2c99aeba`). R4 does not apply: a Libre 2 takes no calibration.
- **R1, R6 and R9, to repeat:** five changes came after `fd2c99aeba`: a sensor past its wear time that still gives values,
  a scan after its end, the alerts at the first pairing, and the text of the alerts. They have JVM tests, but no run with
  a real sensor yet. Repeat the pairing (R1), an alert (R6) and a new pairing after the vendor app (R9), and scan a
  sensor that has ended: its last value must not be stored again.
- **Earlier run of R1-R10:** 2026-12-16, with a real FreeStyle Libre 2 Plus (EU) sensor, before the decoding was in
  Kotlin and before the link used `BleCentral`. "Sensor ends soon" was also checked on a real sensor in its last hour:
  after an app restart, the alert did not come again.
- **R11:** a Libre 2 sends nothing to a vendor cloud from AAPS, so it does not apply.
