# Pump driver acceptance

What a pump driver must pass before it counts as done. A driver is not reviewed against a plan of its own: it passes
these requirements, or a requirement is marked as not possible for that pump, with the reason.

Each requirement has an id (D1, E1, S1, ...) so a review, a PR or a test can name it. **Must** is required. **Should**
is expected; a driver that does not do it says why.

How to build the emulator and the tests is in the skill `.claude/skills/pump-emulator-scenarios/SKILL.md`, and how to
bring a driver that passed an older version of this file to it in `.claude/skills/pump-driver-v2/SKILL.md`. This file
says what has to pass, not how.

**A new driver meets every Must before it is merged, sections K and T2 included.** Only section I waits for a release of
the iOS app. "Android first, the rest later" does not pass. Only the drivers named under "Exceptions" are still on the
way, and no driver is added to them.

## D. Driver rules (checked in review)

- **D1 Start and stop.** `onStart` loads everything the driver needs from storage and the pump. `onStop` leaves
  nothing in memory that the next start would trust. A reload, as a settings import does it, gives the same pump.
  `onStop` also closes the link: after a switch to another pump the queue talks to that pump, so nothing else would.
- **D2 The queue owns the pump.** All talk to the pump goes through the command queue. A screen or a ViewModel does not
  talk to the pump directly. The one exception is pairing: until the pump is set up (`isConfigured()`), the pairing
  wizard may talk to it directly, so it can show the user each step as it happens (connecting, confirm on the pump, a
  PIN). The queue does not run for a pump that is not set up, so the two never meet. From the moment the pump is set
  up, everything goes through the queue, the first status read too. The queue also opens and closes the link
  (`connect`, `disconnect`): a driver does not keep the link up after the queue's `disconnect`, and does not close it
  behind the queue. Only its own stop (D1) closes the link without the queue.
- **D3 No test code.** Faults, events and speed live in the emulator and its transport. The driver cannot tell a test
  from a real pump.
- **D4 Follow-up commands.** A command the driver queues after a command (a history read after a temp basal) is in the
  queue before the first one ends, so the queue is never empty in between.
- **D5 Amounts.** An amount sent to the pump is rounded to the pump's units, never cut. `1.15 * 100` is
  `114.99999...`, and a cut gave 1.14 U.
- **D6 A setting to write is kept apart.** A value the user wants written is not stored where a status read stores the
  pump's values, or a read in between writes the old value back.
- **D7 The answer of the pump is checked.** A setting is done only when the pump said so. A command whose answer was
  lost is checked on the pump before it is reported as done or failed.
- **D8 What the user is told.** A bolus the pump stopped or did not give in full is reported as not given, with an
  alarm. A refused setting is reported as failed, a done one as done. The result of a dose command says what the pump
  did, as the records do, also when its answer was lost: a bolus the pump gave is reported as given, and one the pump
  never took as not given, also on a pump that gave a bolus before. A wrong "failed" makes the user give the bolus
  again.
- **D9 A pump that does not answer can be removed.** Unpairing or discarding tries the pump first. When the queue gives
  up on the link, the pump is removed from AAPS anyway, and the user is told that the pump was not reached, so they take
  it off: a pump that is only out of range still gives its basal. AAPS then counts nothing more from that pump: its
  temp basal and extended bolus end with the removal (`PumpSync.connectNewPump`), or a 0 U/h stop starts. The removal
  does not depend on the screen that started it. When the same pump is paired again, with no other pump in between,
  AAPS counts again what it still runs: the history read puts it back. So the status read after it must end a temp basal
  or extended bolus that the pump no longer runs, also when its history has no stop record for it. After the removal
  nothing of the old pump is shown: its reservoir, its battery, its last bolus and its last connection are cleared at
  once, not at the next status read.
- **D10 Unpairing.** Unpair leaves no link: when the pump is no longer set up, the queue closes the link it opened. A
  pump that is still connected does not advertise, and the next pairing would not find it. Unpair also removes the
  phone's bond where the platform can (Android). Where it cannot (iOS), the user is told to forget the pump in the
  Bluetooth settings before pairing again. A new pairing first removes a bond the phone still has with that pump: a
  pump that has lost its side of the bond does not answer the old one.
- **D11 Settings export and import.** A settings export holds what the driver needs to find its pump again: the driver
  lists every key of its own in `ownPreferences`, because the export holds only keys that a plugin lists. A key that
  must not leave the phone is marked `exportable = false`. An import with the pump settings brings the same pump back,
  also into a driver that runs (D1), and the status read after it makes AAPS count what the pump runs: it ends a record
  that the pump does not run, as in D9.
- **D12 A patch pump opens its own change.** A driver whose pump type is a patch pump implements `PatchPump`. After
  `requestPatchChange()` its screen starts the change when it opens: the old patch or pod off first, then the new one,
  or the new one at once when none is on. The request comes from the Patch row of the status lights, and from the Manage
  sheet, quick launch and search, after the Bolus protection there, so the screen does not ask again. Each activation,
  deactivation, discard and reservoir change that the screen starts by itself asks for the Bolus protection: it changes
  insulin delivery, as Fill does, and it is not a setting. The shared Cannula change is not offered for such a driver:
  the driver records the change itself. `PatchPumpInterfaceTest` in `:app` checks the type and the interface against
  each other.
- **D13 The driver defines its pump in its own module.** The pump with its limits (`PumpModel`), its catalogue
  (`PumpModelCatalogue`), its names in the user log (`LogSourceOwner.logSources`), its settings, its alert kinds, its
  icon and pictures, and the switch for its emulator (`ExternalOptionCatalogue`) are in the driver's module. A new driver
  adds nothing to a shared list such as `Sources`, `ExternalOptions` or the keys in `:core:keys`, and no
  icon to `:core:ui`. As `EquilPumpModel`, `EquilOptions` and `EquilRegistration`. `PumpLimitsRecordTest` in `:app`
  checks that the list of all pumps has the pump of each driver, and that no two pumps share an id.
  `ExternalOptionFilesTest` checks that no two switches share a file. The files of the driver are where
  `PUMP_DESIGN.md`, section 1, "Structure of a driver module", puts them, and the PR changes only the files outside the
  module that are listed there. Every other change outside the module has its reason in the PR.

## A. Pump alerts (checked in review)

How the core shows, rings and silences an alert is in `PUMP_DESIGN.md`, section 2.

- **A1** Every alert the pump reports, and every delivery problem the user must act on, goes through `Alerts`.
  Messages that are not pump alerts (wrong driver, wrong password, the time was updated) stay plain cards.
- **A2** The driver plays no sound and has no notification channel, alarm screen or foreground check of its own.
- **A3** The severity follows what the pump's event does to dosing (`DosingEffect`, decided 2026-11-24): insulin
  stopped, or not what AAPS thinks it gives, is `NOW` (CRITICAL); affected soon unless the user acts is `SOON`
  (WARNING); something to do that does not affect dosing is `ACTION` (WARNING); the rest is `INFO`. The driver says
  the effect, and the severity comes from it.
- **A4** `onStart` raises again what the pump still holds, with the same key and `raisedAt`. `raisedAt` comes from the
  pump or the driver's own store, never from the time of the call: a silence the user gave holds for that occurrence
  only.
- **A5** The pump-side step (clear, confirm, silence on the pump) is the alert's action, and it runs through the queue.
- **A6** The driver resolves an alert when the pump drops it, and all of them when the pump is removed or the driver
  stops.
- **A7** Each alert has a kind of the driver's own (`AlertKind`): one kind per title the user sees, not one per alarm
  cause, with the `DosingEffect` of the causes shown under it. Its group follows from those (`AlertGroup.of`), and a
  kind with a cause that affects dosing is protected: the user cannot set it to Silent or Off. As `CarelevoAlertKind`.
- **A8** The kinds are in the driver's `AlertKindCatalogue`, bound in its DI registration (`@Provides @IntoSet`), with
  `inUse()` true while the driver is the active pump. Then they are in Settings > Alerts > Alert kinds, under the pump,
  and the user's choice for each applies.
- **A9** An alert that stays while the pump holds it is `AlertLifetime.CONDITION`, and the driver resolves it (A6). A
  message that only needs to be read is `AlertLifetime.EVENT`, and answering it ends it. The lifetime decides the
  alarm screen: a button per silence length for a condition, Dismiss and "Silence for 5 min" for an event, all closing it.
- **A10** The title and the text are `TextRef`s - string resources, with a pump value as an argument - never resolved
  text, so each phone shows them in its own language, iOS too.

## K. A driver in shared code (KMP)

Must for a new driver. A driver that is Android only today meets these when it moves (see Exceptions). How to move one
is in the `kmp-module-flip` skill and in `PUMP_DESIGN.md`, section 3.

- **K1** The driver logic, its screens and its view models are in commonMain; platform work is behind ports, with the
  Android implementation in androidMain. The protocol and its encryption are driver logic: they are Kotlin, not a native
  library, which would need a build of its own for each platform.
- **K2** A platform without the driver's ports has no such pump: the driver is registered by a binding container that
  each platform includes, not contributed from commonMain.
- **K3** The driver's shared tests run on iOS (`.github/workflows/ios-ci.yml`).

## E. Emulator (in the tree, next to the driver)

- **E1** The emulator implements `PumpEmulatorControl`. A hook the pump cannot do returns false (or null), so a missing
  hook never looks like a passed test.
- **E2** Each behaviour copies something seen on a real pump, with the source and the date in a comment. A guess is
  marked `UNVERIFIED`, with what is guessed.
- **E3** FAST speed only makes actions shorter. The pump clock is the phone clock.
- **E4** The emulator saves and restores its state (`saveState`), for the app restart test.
- **E5** An emulated pump never reaches a vendor cloud or a real pump's identity.
- **E6** Timing copied from the real pump where the driver depends on it: a setting the pump carries out later, a
  request the pump holds, a report that comes before the pump is ready.

## S. Scenario suite (the driver against its emulator, through the real queue)

The emulator tests of a driver (scenarios and screens) are in its own module, in `src/appTest/kotlin`. `:app` finds and
compiles them, so a new driver adds no test file there.

A class `<Pump>ScenarioTest : AbstractPumpScenarioTest()` runs all of these. A scenario the pump cannot do is
`@Ignore`d in that class with the reason (for example: the report of a real empty reservoir was never seen).

- **S1** `fullRun`: pairing, a status read shown on the overview, a bolus, a bolus the user stops, a temp basal and its
  cancel (also in percent where the pump takes one), an extended bolus and its cancel, the daily totals, a profile
  switch the pump gives hour by hour, unpairing. No alarm where there is nothing to alarm about.
- **S2** `theAmountsReachThePumpAsAsked`: odd amounts reach the pump as asked, also as a percent of the base rate.
- **S3** `theLoopsTempBasalsReachThePump`: 12 temp basal steps of the loop in a row.
- **S4** Bolus faults: `aBolusWhoseAnswerIsLostIsCounted`, `aBolusStartThatIsLostGivesNoRecord`,
  `aBolusThePumpStopsCountsWhatItGave`, `aLinkLostDuringABolusIsCountedOnce`, `aStopWhoseAnswerIsLostCountsWhatThePumpGave`,
  `aStopThatIsLostCountsWhatThePumpGave`.
- **S5** Temp basal faults: `aTempBasalWhoseAnswerIsLostIsKnown`, `aTempBasalCancelWhoseAnswerIsLostIsKnown`,
  `aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead`, `aLostTempBasalIsKnownAsThePumpRunsIt`,
  `aTempBasalCancelThatIsLostKeepsTheTempBasal`.
- **S6** Other lost answers: `aProfileWhoseAnswerIsLostIsKnown`, `anExtendedBolusWhoseAnswerIsLostIsKnown`,
  `anExtendedBolusCancelWhoseAnswerIsLostIsKnown`.
- **S7** The driver itself: `aDriverReloadKeepsThePump`, `aPumpSwitchedAwayAndBackKeepsItsTempBasal`,
  `aPumpOutOfRangeFailsCleanly`, `aDeadPumpCanBeRemoved` (D9), `aPumpPairedAgainKeepsWhatItRuns` (a pump that can be
  paired again after its unpair).
- **S8** What happens on the pump: `aSuspendOnThePumpIsRecorded`, `aBolusGivenOnThePumpIsImported`,
  `aBolusWithThePumpClockOffIsStoredAtItsTime`.
- **S9** Alarms: `anOcclusionRaisesAnAlarm`, `anEmptyReservoirRaisesAnAlarm` (an alarm the user hears: an URGENT card
  with a sound, or the full-screen alarm), and `anOcclusionIsARingingAlert` (A1: it is a ringing pump alert).
- **S10** App restart: `appKilledDuringABolus`, in its two runs (`killRestart 1` and `2`).
- **S11** Pump-specific behaviour has a scenario of its own in the pump's class (for example a log that wraps, a
  setting the pump carries out later).

## U. Screens (one test per pump)

A class `<Pump>UiTest : AbstractPumpUiTest()` with the pump's `PumpScreens`. The screens that are the same for every
pump (bolus, temp basal and extended bolus dialogs) are tested once, not per pump.

- **U1** Pairing through the pump's own wizard screens, against the emulator.
- **U2** The pump history screen shows a record read from the pump, and Refresh reads it again.
- **U3** Stop and start of the insulin from the screens, when AAPS offers it for that pump.
- **U4** One pump setting saved to the pump from the pump settings screen, checked on the emulator.
- **U5** The system Back on each pump sub-screen leads to the pump overview, not out of the pump page.
- **U6** Unpair, with its confirm dialog.

## T. JVM tests

- **T1** Must: each packet seen on a real pump is parsed in a unit test with the real bytes, with the date and the
  firmware in a comment.
- **T2** Must, for a Bluetooth pump: the driver talks through the shared `BleCentral` (version 2 of the Bluetooth
  layer, one implementation for Android and one for iOS), and its emulator is an `EmulatedPeripheral` on
  `EmulatedBleCentral`. A new driver has no Bluetooth code of its own. A driver still on version 1 (`BleTransport`)
  passes the version 1 contract test (`<Pump>BleTransportContractTest`) until it moves; each move is tested on a real
  pump.
- **T3** Should: the driver's service against the emulator on the JVM (as `DanaRSServiceIntegrationTest`), so the unit
  run covers the service too.
- **T4** Must, with A7: every alarm cause of the pump has its kind, a kind is protected exactly when one of its causes
  affects dosing, and it is in the pump group of its effects (as `CarelevoAlertKindTest`).

## R. Real pump (a person runs these, the pump not on a body)

Each driver change is tested on a real pump before it is called done. The full list is run once for a new driver, and
again for what a change touches. The result goes in the PR, with the date and the pump firmware.

- **R1** Pairing and a status read.
- **R2** A bolus of an odd amount (1.15 U or the nearest step), given in full.
- **R3** A bolus stopped by the user: AAPS counts what the pump gave.
- **R4** A temp basal start and its cancel, and a temp basal replaced by another.
- **R5** An extended bolus start and its cancel, if the pump has one.
- **R6** A profile switch written to the pump, read back.
- **R7** A history read with new records, and a bolus given on the pump imported.
- **R8** The pump clock checked, and set when off.
- **R9** The insulin stopped and started on the pump: AAPS records both.
- **R10** The link lost and back: the next command works. Both ways: the pump out of range during a command, and the
  phone's Bluetooth switched off and on.
- **R11** One pump setting saved from the screens.
- **R12** The app restarted during a bolus: AAPS counts it once.
- **R13** The pump switched off (or out of range) and removed in AAPS: AAPS says it was not reached, and counts no
  temp basal of it.
- **R14** A pump alarm the pump can raise without harm (for example one of its reminders) rings in AAPS with its alarm
  screen. One tap on a length (15 min or 30 min, also 1 h when it is not critical) silences it and closes the screen;
  the card stays, without sound. The alert's action, on the alarm screen or on the card, clears it on the pump. An
  alarm that is an event (the user's answer ends it) has two buttons: "Silence for 5 min" quiets it and brings it back
  in 5 minutes, and "Dismiss" ends it in AAPS.
- **R15** The same pump unpaired right after a status read, while a temp basal and an extended bolus run, and paired
  again (D9, D10): the pump is found again, and AAPS counts both with no gap.

## I. The pump on an iPhone (a person runs these, the pump not on a body)

For a driver that the iOS app registers (K2). The simulator has no Bluetooth, so these tests need a real iPhone. A pass
on Android does not count here.

This section is not needed to merge a driver, because a contributor may have no iPhone. It is needed before a release of
the iOS app offers the pump. Until then the driver has a line under "Exceptions" that says which of these tests have not
run. The result goes in the PR, with the date, the pump firmware, the iPhone model and the iOS version.

iOS stops an app that is not on the screen about 10 seconds after a Bluetooth event. While the app holds background time
(`IosBackgroundTime`), as the command queue does, it is about 30 seconds. The timers of the app stand still then. Most
of the tests here check that.

- **I1 The R tests.** R1 to R15 pass on an iPhone, as far as the pump can do them.
- **I2 A night in the background.** The phone is locked for 8 hours, with AAPS not on the screen and the loop closed.
  Each command of the loop reaches the pump, or ends with an error in the log. No command waits until the user opens
  AAPS. Name the CGM of the test: its readings wake the app.
- **I3 Time limits follow the clock.** A time limit or a wait that stood still while the app was stopped is checked
  against the clock when the app runs again. A step that iOS can stop in the middle, as a connect, ends with an error or
  goes on at the next wake. It does not hold the queue. (A CareLevo connect stopped half way and timed out 50 s later.)
- **I4 A long bolus with the phone locked.** Give a bolus that takes longer than one minute, and lock the phone at once.
  AAPS counts what the pump gave, once, and the end is not late because of the lock. (A CareLevo bolus of 38 s took 3
  minutes in AAPS on a locked phone.)
- **I5 The link lost while the phone is locked.** Take the pump out of range for 30 minutes and bring it back. The next
  command works, and nobody opens AAPS for it. A driver that keeps its link asks iOS for the new connect at once, not
  after a wait.
- **I6 The app ended.** After the next start the pump is still paired, a running temp basal is right, and a bolus that
  ran at the end counts once. Do it in three ways: iOS ends the app, the user swipes it away, the phone restarts. After
  the user swiped it away, iOS does not start AAPS again, and the loop stands still until the user opens it. This is not
  a failure of the driver.
- **I7 A pump alarm with the phone locked.** The alarm of R14 rings with AAPS not on the screen and the phone set to
  silent. When iOS does not let it ring, the exception says what the user sees and hears.
- **I8 No address and no bond.** iOS gives no MAC address, and its id of a pump is different on each phone. The driver
  finds the pump by what it advertises and stores the id that iOS gave. After a settings import from another
  phone (D11), the driver finds the pump again by itself, or says that it must be paired again. It does not try to
  connect for ever.
- **I9 Bluetooth refused or off.** With the Bluetooth permission refused, and with Bluetooth off, the pair screen says
  what is wrong and what to do. A command ends with that reason.

## C. CI and coverage

- **C1** The scenario class runs in CircleCI shard D (it gets there by `@ShardD` on the base class), and has its time
  in `part_seconds` of `.circleci/scenario-worker.sh`.
- **C2** The screens test runs in a CircleCI shard (C by default).
- **C3** The driver's module has at least 80 % line coverage on Codecov, with the instrumented results.

## Exceptions

A requirement that a pump cannot meet stays visible:

- an `@Ignore` with the reason on the scenario or screen test, or
- a `false` from the emulator hook, with a comment, or
- a line in the PR that names the requirement and the reason.

A requirement left out silently counts as not passed.

"Not done yet" is not a reason for a new driver. The reason says what about the pump or the platform makes the requirement
impossible, as classic Bluetooth on an iPhone does for DanaR. The "not yet" lines below are open work of the drivers
named there. Each line goes when its driver meets it.

Known exceptions in drivers that are in the tree now:

- **Every driver but Combo, Diaconn G8, Equil, Medtrum, Omnipod Dash and Omnipod 5, the link parts of D1 and D2, D10 and R15:** added on
  2026-12-11, after a real Diaconn G8 stayed connected after its unpair and could not be found again. The other drivers
  are checked against them when they move next.
- **Every driver but Combo, Medtrum, Omnipod Dash and Omnipod 5, the result of a dose command in D8, what is shown after a removal
  in D9, and D11:** added on 2026-12-13, from open issues of Omnipod Dash (a bolus that was not given reported as
  delivered, the reservoir of a removed pod still on the overview) and from a real Omnipod 5 pod (its state was not in
  a settings export, and a 0 U/h record stayed after an import). The other drivers are checked against them when they
  move next.
- **Every driver but Carelevo, Combo, the Dana drivers, Diaconn G8, Equil, Medtrum, Omnipod Dash and Omnipod 5, A1-A10 and T4:**
  they still raise alarms on their own. They move to `Alerts` one at a time, each with a real-pump test (`PUMP_DESIGN.md`, section 4).
- **Every driver but Carelevo, Dana RS, Diaconn G8, Equil, Medtrum, Omnipod Dash, Omnipod 5 and the virtual pump, K1-K3:**
  Android only. Each moves when
  it is next reworked.
- **Equil, K2 and K3:** its code, its protocol, its emulator and its history database are shared code since
  2026-12-13, and iOS registers it (`EquilIosRegistration`). **The pairing with a real Equil on an iPhone passed on
  2026-12-14.** The status read of R1 and the other real-pump tests (R2-R15) have no result on an iPhone yet. Before
  that, the pairing failed twice on the iPhone (firmware 5.4, 2026-12-13), at the step after the pairing itself: the
  wizard stored the pump address only after that step had succeeded, so the step had no address to connect to. On
  Android the same order works, because the command queue holds the link of the step before for 5 s and the step
  needs no address; on iOS that wait is 0. The wizard now stores the address before the step
  (`EquilWizardViewModel.pumpSettings`, with `EquilWizardViewModelTest`), and a command with no address fails at once
  with a log line in place of a silent timeout (`EquilBLE.writeCmd`). On the
  iOS simulator, the iOS CI opens its history database (`EquilHistoryIosBindingsTest`) and runs its 24 shared test
  classes, 236 tests: in the protocol the packet codec, the CRC, the AES and crypto golden tests, the answers and the
  command model; in the driver the alert kinds, the advertisement, the pump events, the uncertain bolus and extended
  bolus, the wizard flow, the bolus profile, the basal schedule, the state enums and the keys; in the emulator its
  Bluetooth peripheral. The others use Mockito, a JVM reference (Gson, `BigDecimal`, the old code in the parity tests)
  or the emulator with real waits, and run on the JVM only. One of these is `EquilWizardViewModelTest`: the wizard's
  view model takes 17 dependencies, about 520 members, and a fake of each was not worth it (decided 2026-12-13). So
  the wizard's logic is shared code with no test on iOS. That includes the fill, which after a failed step moves the
  pin back and counts again from 0. On Android this fill was tested on a real Equil (2026-12-13).
- **Diaconn G8, K2 and K3:** its code, its emulator, its history database and its cloud client are shared code since
  2026-12-07, and iOS registers it (`DiaconnIosRegistration`), but it has not run with a real pump on an iPhone, and
  its cloud client (`DiaconnHttpCloud`, Ktor, the same on every platform) has not reached the real Diaconn cloud from
  one. On the iOS simulator, the iOS CI opens its history database (`DiaconnHistoryIosBindingsTest`) and runs its 100
  shared test classes, 640 tests: the alert kinds, the log ranges, the amounts, the pump log helpers, the cloud client,
  the parsers of every pump log record, 66 packet tests, and in the emulator its packets and its Bluetooth peripheral.
  The packet tests that need Mockito, the Rx bus or the JVM time zone, and the tests against a JVM reference (joda,
  Apache, `java.time`, `java.nio`, `String.format`) run on the JVM only.
- **DanaR, DanaR Korean and DanaR v2, K1-K3:** they talk over classic Bluetooth (2.0), which an iPhone cannot reach, so
  they stay Android only. `:pump:dana:common`, which they share with Dana RS, is shared code since 2026-12-02 (its
  history database since 2026-12-03), and so are the Dana RS emulator and the Dana RS driver. iOS registers Dana RS
  since 2026-12-04, with its own Bluetooth check before pairing and its own file for the history database; it was not
  run with a real pump on an iPhone yet. On the iOS simulator, the iOS CI runs its 8 shared test classes, 36 tests: the
  CRC, the Bluetooth encryption, the alert kinds, the alarm codes, the packet times, the insulin amounts, and in the
  Dana RS emulator its Bluetooth peripheral and its encryption. The packet
  tests use the Mockito test base with the test profile, and run on the JVM only.
- **Combo, T2 and K1-K3:** it talks over classic Bluetooth (2.0), which an iPhone cannot reach, so it stays Android
  only. `BleCentral` is for Bluetooth LE and has no use here: ComboCtl has its own interface to the phone's Bluetooth
  (`BluetoothInterface`, `BluetoothDevice`).
- **Combo, S1-S11 and E1-E6:** there is no emulator. The driver reads and presses the pump's screens, so an emulator would
  have to draw each of them. The library's tests use screens and packets of a real pump.
- **Combo, A4 and A5 for the pump's alarms:** the driver sees an alarm only while the pump shows it, at a connection.
  An error is confirmed on the pump by the user, on purpose. So an alarm is an event the user's answer ends, with no
  action. A wrong basal profile is a condition and keeps its time over a restart.
- **Combo, D9:** the pump has no command for an unpair, so the driver does not try the pump first. The confirm dialog says
  that the pump keeps giving its basal. An unpair is refused while a bolus runs, because AAPS would never read what the
  pump gave.
- **Combo, R15:** the driver does not count a temp basal again after a new pairing. It knows only a temp basal that it set
  itself, and the unpair deletes that. The first connection stops a temp basal that it does not know, and shows an alert
  (the same as for one that the user set on the pump). The pump has no extended bolus from AAPS.
- **Combo, D11:** an import on another phone does not bring the pump back. The pump accepts only the phone it was paired
  with, and Android does not export that pairing. The driver deletes the imported pump state when Android has no pairing
  with that pump, and the user pairs it again. An import on the same phone keeps the pairing that the phone has now.
- **Combo, U1-U6, C1 and C2:** not yet, because they need the emulator. The view models of the overview and of the pair
  wizard have JVM tests.
- **Combo, C3:** below 80 %. The parser of the pump's screens is above it. Most of the rest runs only with a pump.
- **Combo, T1:** the screens and packets in the library's tests are from a real pump, but the date and the firmware were
  not written down when they were recorded.
- **Combo, R5 and R11:** AAPS gives no extended bolus with a Combo, and it has no screen for the settings of the pump.
- **Every Dana driver, A4 and A5 for the pump's alarms:** AAPS reacts only to what the pump sends, and the user
  confirms an alarm on the pump (decided 2026-12-01). The pump does not say which alarms it still holds, and AAPS
  cannot confirm one, so a pump alarm is an event the user's answer ends, with no action. The states in the pump's
  status (bolus block, a large time difference, the daily limit near) are conditions and keep their time over a
  restart.
- **Diaconn G8, A4 and A5 for the pump's reports:** the reports (injection blocked, battery, insulin lack) are
  messages; the pump does not say which alarms it still holds, and AAPS has no command to answer one on the pump. So a
  report is an event the user's answer ends, with no action. A large time difference and the daily limit near are
  conditions and keep their time over a restart. The meaning of a report's grade and process fields comes from the
  driver's old parser and was not checked on a real G8: a report counts as stopped insulin (critical) when the pump
  says it stopped or the grade is critical (`DiaconnAlertKind.effectOf`).
- **Diaconn G8, R14:** run on the emulator (`DiaconnUiTest.aPumpAlarmIsDismissedOrSilenced`); a real G8 sends a report
  only when its reservoir or battery is low or the insulin is blocked. Not checked on a real G8 yet.
- **Equil, A4 and A5 for the pump log alarms:** the alarms come from the pump log, and each record is read once. The
  pump does not say which alarms it still holds and has no command to clear one, so a log alarm is an event the user's
  answer ends, with no action. One that is still open when the app restarts does not come back. The battery and
  reservoir levels are conditions and keep their time over a restart.
- **Equil, R14:** run on the emulator (`EquilUiTest.aPumpAlarmIsDismissedOrSilenced`); no alarm that does no harm could be
  made on the desk Equil. Not checked with a real Equil alarm yet.
- **Equil, R7, R9 and R13:** the Equil has no buttons, so everything is done from the phone. No bolus can be given on
  the pump: R7 is the history read only. The insulin is stopped and started only from AAPS: R9 is the suspend and the
  resume on the driver's screen, and AAPS records both from the pump log. The pump cannot be switched off: R13 runs
  with the pump out of range. On a real Equil (2026-12-13, firmware 5.4) the detach and the unpair both failed. AAPS
  said that the unpair failed, removed the pump anyway and ended its temp basal. From the detach on, AAPS counts the
  pump as stopped, because the user takes it off the base plate, also when the pump did not get the detach. The pump
  kept its old pairing and took a new one through the wizard.
- **Equil, R3:** the pump log has no amount. A bolus is a start entry with its speed and an end entry, both in whole
  seconds of the pump clock, and the insulin left is in whole units. AAPS counts a stopped bolus from the phone's times
  of the start and the stop, rounded up to 0.05 U, so it can count up to about 0.05 U more than was given, never less.
  On a real pump (2026-12-12, firmware 5.4) a 1 U bolus stopped after 13 s counted 0.35 U, and the log shows 13 s at
  0.025 U/s (0.325 U, but the whole seconds can be 1 s off). The log cannot tell it better, so this stays (decided
  2026-12-12).
- **Equil, R15:** the unpair detaches the pump first, and the detach stops it. So after the new pairing the pump runs
  nothing that AAPS must count again. A real Equil (firmware 5.4) showed this two times:
  - 2026-12-12, with a temp basal: AAPS ended it at the detach, and after the new pairing neither had one
    (`EquilScenarioTest`, `aTempBasalEndsWithTheUnpairOnThePumpAndInAaps`).
  - 2026-12-13, with a temp basal (0 U/h, 120 min) and an extended bolus (0.5 U, 30 min): a status read, then the
    detach 4 s later. AAPS ended both at the detach and counted the pump as stopped until the new pairing, 11 minutes
    later. The first pump record after the pairing has the base basal and no extended bolus, and a read 3 minutes
    later found no temp basal.

  The driver does not read the pump records between the detach and the pairing, because the new pairing starts at the
  newest record. So it is still not known whether the detach or the pairing ends them on the pump. This changes
  nothing that AAPS counts: from the detach to the new pairing, AAPS counts the pump as stopped.
- **Equil, T1 for the pairing and the unpair:** their messages carry the keys of the pump, so the driver does not log
  their content and they have no test with real bytes. `CmdPairTest` and `CmdUnPairTest` use keys made for the test,
  and `EquilCryptoGoldenTest` checks the encryption against values made with Node's crypto. Every other message of a
  real Equil (firmware 5.4, 2026-12-11 to 2026-12-13) is in `EquilRealPacketsTest`.
- **Medtrum, K2 and K3:** its code, its protocol and its emulator are shared code since 2026-12-30, and iOS registers it
  (`MedtrumIosRegistration`), but it has not run with a real patch on an iPhone. The iOS CI runs its 11 shared test
  classes, 58 tests, on the simulator: the framing, the checksum, the encryption, the serial numbers, the patch states
  and real packets in the protocol; the alert kinds, the times, the stored basal profile and the question before the
  wizard is left in the driver; the pump side of the emulator. The others use Mockito or the emulator with real waits,
  and run on the JVM only.
- **Medtrum, I6 and I8, when iOS starts AAPS again in the background:** a scan there gives results only for a service that the
  device advertises. It is not known if a real base advertises its service: the captures do not show it, and there is no
  patch any more to look. So on iOS the driver stores the id that iOS gave the base and connects to it with no scan. When
  that fails, it scans once and then takes the stored id again. After a change of the address of the base, with AAPS in the
  background, the base is found only when the user opens AAPS. Tested on the JVM against the emulated base
  (`MedtrumConnectionTest`), not on an iPhone.
- **Medtrum, R5, R7, R9 and R13:** the driver gives no extended bolus. A patch has no buttons: R7 is the history read
  only, and the driver has no stop of the insulin for R9. A patch stops by itself at the hourly or daily maximum, and the
  alert's "Reset alarms" starts it again (on the emulator, `MedtrumScenarioTest`). A patch cannot be switched off: R13
  runs with the patch out of range. It ran on 2026-12-31 with a patch in a metal tin: AAPS removed the patch at once, its
  alarm ended, and no card about a different pump came.
- **Medtrum, R10:** the real patch was out of range during a status read only, because it had a fault by then. The queue tried
  for 120 s, the Bluetooth watchdog switched Bluetooth off and on, and the base answered again when it was out of the tin.
  A link lost during a bolus or a temp basal was tested on the emulator only.
- **Medtrum, R4:** a temp basal was started and cancelled on a real patch. A temp basal that replaces a running one was not
  tested there: only the loop sends it, and the loop was off.
- **Medtrum, R15:** the wizard stops the patch before it is removed from AAPS, and what is activated after that is a
  new patch for AAPS. So a running patch is never paired a second time, and `aPumpPairedAgainKeepsWhatItRuns` is `@Ignore`d. A patch
  that could not be reached is discarded: it goes on with its basal, and AAPS tells the user to take it off.
- **Medtrum, T1 for the login:** its packet carries a key made from the serial number, so the test with real bytes leaves
  it out. The other real packets (MD0201 base, firmware 1.74.52, 2026-12-30 and 2026-12-31) have the serial number set to 0.
- **Medtrum, R14:** the low battery warning (2026-12-30) and a patch fault during a bolus (2026-12-31) of real patches rang
  in AAPS, firmware 1.74.52. The patch fault opened the alarm screen, and one tap silenced it. Both are conditions with no
  action: only a new patch ends them. An alarm that the action clears was seen on the emulator only. A patch with a fault
  before its activation does not ring: the user is at the wizard, and the wizard says what to do (on the emulator,
  `MedtrumUiTest`).
- **Medtrum, E2:** a blockage, a stop at a maximum and an empty reservoir were not seen on a real patch. The emulator marks
  what it guesses there as `UNVERIFIED`. The status of a patch fault, of a low battery and of a deactivated patch is copied
  from real patches. A bolus stopped by the user and a bolus cut by a patch fault were seen on a real patch on 2026-12-31.
- **Carelevo, R14:** not run yet; the patch raised no alarm since the move to `Alerts`.
- **Dana, R14:** run on the emulator, not on a real pump (decided 2026-12-04): an alarm that does no harm is hard to
  make on a Dana-i, and the AAPS side is the same (`DanaRSUiTest.aPumpAlarmRingsAndIsSilencedOrDismissed`). When a real
  Dana-i sends an alarm, at once or only at the next connection, is still not known.

- **Omnipod Dash and Omnipod 5, R7, R9 and the Refresh of U2:** a pod has no buttons and keeps no history that AAPS can
  read. Every bolus starts in AAPS. Each status answer has the pulse count and the pulses left of a bolus, and a dose
  command whose answer was lost is settled against the next status (D7, D8). The drivers offer no stop of the insulin: a
  pod is stopped only as a step of a profile write or a time change, and the pod confirmed those on real pods (R6, R8).
  A pod that is left stopped raises `DELIVERY_SUSPENDED`, and "Resume Delivery" starts it again. "Pod History" shows the
  commands the driver stored, so there is nothing to read again. The scenarios for a bolus and a stop on the pump are
  `@Ignore`d with the reason.
- **Omnipod Dash and Omnipod 5, R15:** the unpair of a pod is its deactivation, which stops it for good, and a pod can be
  activated only once. After "Discard Pod" AAPS has dropped the keys of the pod. Only a settings import brings it back
  (D11, seen on real pods of both kinds). `aPumpPairedAgainKeepsWhatItRuns` is `@Ignore`d with the reason.
- **Omnipod Dash and Omnipod 5, T1 for the pairing:** the messages that pair a pod and start a session carry the keys of
  the pod, and for Omnipod 5 also data made from the certificates of the phone. They have no test with real bytes. The
  pairing code is tested against the emulator (`DashEmulatorLinkTest`, `O5EmulatorLinkTest`) and on each real pod that
  was activated.
- **Omnipod Dash and Omnipod 5, K2 and K3:** their code is shared code since 2026-12-19, and iOS registers both
  (`DashIosRegistration` since 2026-12-19, `O5IosRegistration` since 2026-12-20). The ports iOS has for them are the
  pod history database (`DashHistoryIosBindings`, `O5HistoryIosBindings`), the plural texts of "how long ago"
  (`OmnipodCommonIosBindings`), and for Omnipod 5 the key store of the controller certificates
  (`SecureEncryptO5RegistrationCipher` over the Keychain, with a key alias of its own so it can never write over the
  key of the Android cipher) and the import of the certificate from the vendor page in a WKWebView
  (`O5CredentialWebImport.ios.kt`). What ran with a real pod on an iPhone is under I1-I9. On the iOS simulator, the
  iOS CI opens both history databases (`DashHistoryIosBindingsTest`, `O5HistoryIosBindingsTest`), checks the rules of
  the iOS certificate web view (`O5CredentialWebViewRulesTest`: which origin may hand over a certificate, which
  navigation is allowed, which load failure asks the user for the internet) and runs the shared tests of
  `:pump:omnipod:common` (34 classes, 151 tests: the packets, the pod commands, the pod answers with bytes of real
  pods, the alert kinds, the advertisement, the time change) and of Omnipod 5 (8 classes, 64 tests: the pod answers,
  the id rotation, the pod faults, the certificate list, the in-memory pod state, the basal segments, the key store
  cipher, what the certificate import screen decides). The WKWebView itself has no test: only its rules are tested.
  The web view needs a real iPhone and a vendor account. The tests that need Mockito, the Rx bus, Gson, the JVM time
  zone or a JVM reference run on the JVM only. The R tests ran on real pods after the whole move, from 2026-12-19 to
  2026-12-24: Omnipod Dash with pod firmware 4.10.0 and Omnipod 5 with pod firmware 9.0.4, the results in #5784. All
  passed. Two findings in the basal count of Dash (an app restart during a bolus, a pod with a fault) were fixed in
  #5814 and done again on the real pod. What an update must keep is in the `pump-driver-v2` skill.
- **Carelevo, Dana RS, Diaconn G8, Equil, Medtrum and Omnipod Dash, I1-I9:** not run as section I asks. What each one has seen on
  an iPhone is in its K2 line.
- **Omnipod 5, I1-I9:** in part, from 2026-12-27 to 2026-12-29, on an iPhone 15 Pro Max (iOS 27.2.1) with pod firmware
  5.28.0 and an Eversense 365 as the CGM. The pod was worn and the loop was closed, so no bolus was given for a test.
  The build of 2026-12-28 was `c98cf86575`. The phone does not lock by itself (Auto-Lock "Never"), so only the test
  under I2 ran with the phone locked. I4, I5 and I7 are open.
  - **I1, passed:** R1. R4 with the temp basals of the loop. R6 (a switch to 95 % for 10 minutes; its end was written
    to the pod with AAPS not on the screen). R8 (the time zone to London and back, noticed with AAPS not on the screen).
    R10 with Bluetooth switched off and on. R11 (the hours of the expiration reminder, changed and put back).
  - **I1, open:** R2 and R3 with a bolus of the user, R10 with the pod out of range, R12, R13, R14 (the low reservoir
    alert, when the pod has less than 50 U). R5, R7, R9 and R15 are not possible with an Omnipod.
  - **R14, seen in part with a real fault** (2026-12-29, build `76b85822dc`): the pod stopped by itself about 42 hours
    after its activation, with the alarm code `ALARM_OCCL_EXCESS_TIMEOUTS1`. No bolus was running. The next status read,
    a Refresh by the user, showed the fault. AAPS was on the screen. It started the alarm sound, opened the alarm
    screen, wrote the careportal note and started the "pump suspended" record in the same second. The user silenced the
    alarm for 30 minutes: the sound stopped, the screen closed and the card stayed. The user then deactivated the pod.
    The pod answered, and the alerts of the pod ended. Open: how loud the alarm is, and an alarm that finds the phone
    locked (I7).
  - **I2, a first run of 2 hours, not the night:** the phone was locked and off the cable for 2 hours and 13 minutes,
    and nobody opened AAPS. All 28 commands of the loop reached the pod (15 SMBs, 12 changes of the temp basal, 1 basal
    correction), each within 19 s of its start in the queue. The loop started 11 s after each reading arrived. With
    AAPS on the screen it was 5 s. The longest run took 35 s from the reading to the end of an SMB of 0.25 U.
  - **I3, nothing against it so far:** in those 2 hours no connect stopped half way, and iOS never ended the background
    time early. But one calculation held it for 29.95 s, and iOS gives about 30 s. A larger SMB takes longer, so its
    end may come only at the next wake. That was not seen yet.
  - **I6, in part:** with the process ended, iOS started AAPS again 28 s later, at the next packet of the CGM. The pod
    was read 9 s after that, and the next loop run set a temp basal, all with AAPS not on the screen. With AAPS swiped
    away, iOS did not start it again. After a start by hand the running temp basal was right. Open: a restart of the
    phone, and an app that ends during a bolus.
  - **I8, not run:** a settings import brings the address that the pod had on the other phone. When the phone does not
    know that address, the driver scans for the pod by its controller id. It stores the new address only when the pod
    has proved that it has our key. Tested against the emulator (`O5EmulatorLinkTest`, `DashEmulatorLinkTest`). It was
    not seen on a real pod what a paired pod advertises.
  - **I9, in part** (build `ca847e87b5`): with Bluetooth off, a status read ended after 10 s with the reason, and a card
    on the main screen and an iOS banner said what to do. The card went away 30 s after Bluetooth was on again, and the
    next status read reached the pod in 3 s. Before that build a command ended after 2 minutes, with the reason only in
    the log. Open: the Bluetooth permission refused, and the pair screen, because a pod was running.
  - **Found:** after a change of the time zone, AAPS calculates the daily totals of 7 days again. With AAPS not on the
    screen this took longer than the 30 s that iOS gives, and the loop ran 44 s after the reading. It happens once for
    each new zone.
- **Omnipod Dash and Omnipod 5, the changes made before the move:** run on real pods after the move (#5784):
  - Omnipod 5: a bolus stopped by the user. The next bolus goes out (`d286d80703`). Seen. Not made on a real pod: the
    same when the answer to the bolus was lost.
  - Omnipod 5: a new pod after a time with no pod has no temp basal from that time. The loop sets its first temp basal
    (`addf649f01`). Seen.
  - Omnipod Dash: each command that the pod takes still ends as a success: a bolus, a temp basal and its cancel, a
    profile write, a time change, a deactivation (`caf72c7988`). Seen. A bolus to a pod with a fault ended at once with
    no insulin, and a profile write to it failed (2026-12-24). A temp basal cannot be set on such a pod from the menu.
  - Omnipod 5: the certificate screen does not remove the certificate of a pod in use (`40ada712b8`): seen. **Not seen
    yet:** an import of another certificate of the same controller is refused. Not made on purpose: an import that the
    phone cannot save says so.
  - Omnipod 5: the alert "The certificate of the Pod is missing" comes for a pod whose certificate is not on the
    phone, and ends when the certificate is imported (`659ac1b07c`). Seen.
  - Both: a basal correction, then a bolus. The bolus is given in full (`063773672d`). Seen on both. Stop during a
    basal correction: seen on Dash, **not seen yet** on Omnipod 5.
- **Omnipod Dash and Omnipod 5, E2 and E6:** what the emulator does at the places marked `UNVERIFIED` (`PodEmulator`)
  was not seen on a real pod, for example a blockage during a bolus or a session after a lost pairing key. The pulse
  timing of the emulator is that of a real Dash pod (#5803); an Omnipod 5 pod was not measured. A real Dash pod gave
  4.0 U more after it reported 0, and then stopped with the fault "empty reservoir" (2026-12-24, one pod). The
  emulator does the same since #5836. What an Omnipod 5 pod does after 0 was not measured.
- **Omnipod Dash and Omnipod 5, D10, the bond:** the drivers never bond with a pod. They remove the bond that an older
  version made, when the pod is deactivated or discarded. Never change the bond of a pod that runs: the phone may then
  not reach the pod any more.
- **Omnipod Dash and Omnipod 5, not seen on a real pod yet:**
  - A fault or a blockage during a bolus.
  - A dose command whose answer is lost (D7, D8): it cannot be made on a real pod. The emulator and the unit tests cover
    it.
  - The second connect when the service list is empty (#5219). The second connect of a deactivation when the first one
    fails was seen on a real Dash pod (2026-12-20).
- **Omnipod Dash and Omnipod 5, C3:** passes. On Codecov at `715a9fba9c`, with the instrumented results: Omnipod Dash
  82.4 %, Omnipod 5 82.8 %, the shared Omnipod code 83.8 %.
- **Omnipod Dash and Omnipod 5, found on real pods, fixed after the tests, not run on a real pod yet:**
  - Omnipod Dash: after a fault, a running 0 % temp basal of the loop stayed in the history until its planned end.
    Now the "pump suspended" record starts when AAPS sees the fault, as on Omnipod 5 (`655ce64c0f`).
  - While a basal correction ran, the progress box of a user bolus that waited behind it showed the text of the
    correction. Now a correction writes nothing into that box, on both pods (`655ce64c0f`).
  - After a discard, the Pod screen showed "DEACTIVATE POD" for some time after the command had ended. The command
    queue did not tell the screens when it dropped its commands after no connection was possible. Fixed for every
    pump (`bf97fd65f3`, on `dev`).
- **Omnipod Dash and Omnipod 5, left for later on purpose.** The same in `master`, each a change of its own:
  - The card "No Active Pod" shows beside the alert of a pod that has stopped, while that pod is still paired
    (`statusChecker`).
  - After the deactivation of a pod that had stopped, the loop changes from "suspended by the pump" to running, with no
    pod.
- **Omnipod Eros, D2:** the activation wizard calls the pod directly for "Initialize Pod" and "Insert Cannula", not
  through the queue. Left as it is until someone can test the change on an Eros pod with a RileyLink. The Dash and
  Omnipod 5 drivers moved these steps to queue commands in #5591; Eros can use the same ones. The code, keys and strings
  that only Eros used moved from `:pump:omnipod:common` to Eros (`ad10234f2a`); this was not run with an Eros pod, only
  its unit tests.
