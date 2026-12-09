# Omnipod Dash and Omnipod 5: acceptance status

Where the two drivers stand against `_docs/PUMP_DRIVER_ACCEPTANCE.md` (version 2). This is a working file for the
pull request into `dev41` (nightscout/AndroidAPS #5722). When the work is done, what is still open goes into the "Exceptions" part of the acceptance
file and this file is deleted.

**Omnipod Eros is not part of this work.** The pod is discontinued, few people still use it, and nobody here can test it on one, so its code and its
tests stay as they are. A change in `:pump:omnipod:common` must not change what Eros does.

First filled in on 2026-12-07, on `o5` (`cd36f8f705`) merged with `dev41` (`e696e600e5`). The rows come from reading
the code. What was built and run is in section 0: the scenario and screen tests that "exist" below passed on an
emulator on 2026-12-08. Nothing was run on a real pod.

## How to update this file

- The work is on the branch `phone/feat/omnipod_acceptance_v2` of the fork `olorinmaia/AndroidAPS`. To add to it, open
  a pull request from your own fork into that branch (base repository `olorinmaia/AndroidAPS`, not `nightscout`).
- When you start on something, open a draft pull request at once. Its first commit puts your GitHub name in "Who"
  on the rows you take. The status word stays as it is, so the row still says what is missing: a row with a name
  and an open pull request is in progress. The list of open pull requests on the fork then shows what is being
  worked on, so two people do not do the same work.
- One open pull request per person at a time. When the work is done and tested, set it to "Ready for review". Its
  last commit sets the final status of the rows.
- Only one open pull request at a time may change the Bluetooth code in `:pump:omnipod:common`: Dash and Omnipod 5
  share it. Say so in the title of the pull request.
- Status words: **MET**, **PARTLY**, **NOT MET**, **EXCEPTION** (the pod cannot do it; the reason must also be written
  where the acceptance file asks for it), **NOT RUN**, **UNKNOWN**.
- A real-pod result (section R) has the date, the pod firmware and who ran it. A result from a pod simulator is not
  a real-pod result: a simulator does not always behave as a pod. It goes into section 0 or into the row of its
  requirement, and it says "simulator".
- Name classes and functions, not line numbers.

## Short version

| Part | Dash | Omnipod 5 |
|---|---|---|
| D. Driver rules | MET, D7 and D8 PARTLY | the same, and D3 PARTLY |
| A. Pump alerts (A1-A10), T4 | NOT MET | NOT MET |
| K. Shared code (K1-K3) | NOT MET | NOT MET |
| E. Emulator | MET, E2 and E6 PARTLY | the same |
| S. Scenarios | pass on an emulator (0.6); `anOcclusionIsARingingAlert` is ignored until the alarms move | the same |
| U. Screens | pass on an emulator (0.6); U2 PARTLY | the same |
| T2. Bluetooth version 2 | NOT MET | NOT MET |
| T1, T3. JVM tests | PARTLY | PARTLY |
| R. Real pod | R1-R4, R6 and R10-R12 passed on 2026-12-08, R8 on 2026-12-09; R13 not run yet | NOT RUN on this branch |
| C. CI | C1 PARTLY, C3 UNKNOWN | the same |

## 0. Before anything else: the branch must build and its tests must run

| # | What | Who | Status |
|---|---|---|---|
| 0.1 | `O5ScenarioTest.aProfileWriteBetweenTheActivationStepsDoesNotReachThePod` did not compile: `checkNoAlarm` takes an `AlertKind` now. It checks `CoreAlert.PROFILE_UPDATE_FAILED` with `checkNoAlarm`, and the two cards with `checkNoCard`. | olorinmaia | done, the test passes (0.6) |
| 0.2 | `anOcclusionIsARingingAlert` (new, A1) would fail for `DashScenarioTest` and `O5ScenarioTest`. Both have an `@Ignore` with the reason until the alarms move (step 1). | olorinmaia | done |
| 0.3 | `part_seconds` in `.circleci/scenario-worker.sh` has no line for `DashScenarioTest` and `O5ScenarioTest` (C1). | | open |
| 0.4 | Build the app and the instrumented tests (`:app:assembleFullDebug`, `:app:assembleFullDebugAndroidTest`). | olorinmaia | passed, 2026-12-07 |
| 0.5 | The CI unit suite, with the Omnipod modules in it. | olorinmaia | 2026-12-07: the Omnipod modules passed. Three tests failed in other modules, none in code this branch changes: `NumberFormatParityTest` (fails on a PC with a Norwegian locale), and one test each of `BlePreCheckHostTest` and `TidepoolUploaderTest`, which both pass when the class runs alone. |
| 0.6 | Both scenario classes and both screen tests on an emulator (API 36). | olorinmaia | passed, 2026-12-08: `O5ScenarioTest` 26 tests, `DashScenarioTest` 24 tests, the two restart runs of each, `O5UiTest` 3 tests, `DashUiTest` 3 tests. The screen tests also passed on an emulator made as CI does (API 31, 320 x 640, 160 dpi). |
| 0.7 | The Dash bolus result fix (D8): the unit tests of the Dash module, `DashScenarioTest` with its two new scenarios, and a run against a pod simulator on an ESP32 (`loudestnoise/ESP32-DiabetesDevice-Simulator`) over real Bluetooth, from a Galaxy Z Flip5 (Android 17). | olorinmaia | passed, 2026-12-08: the 24 scenarios of `DashScenarioTest` in one run, and the two new ones in a run of their own. On the simulator: a plain 0.5 U bolus is reported as given; with `pod crashNextCommand after` (the answer is lost) it is reported as given and the pod gave 0.5 U; with `pod ignoreNextMessages 1` (the pod does not get the command) it is reported as failed, with the "Bolus failed" alarm, and the pod gave nothing. A simulator is not a real pod: not run on a real Dash yet. |
| 0.8 | The Omnipod 5 suspend fix (D8): the driver stops the delivery before it writes a basal program. When the answer to that stop was lost, nothing checked the pod, so a stopped pod was shown as running until the next profile write, about five minutes later. The stop now keeps its own unconfirmed record (`PendingDoseType.SUSPEND`), and the next status read settles it by the delivery status. | olorinmaia | passed, 2026-12-09: the unit tests of the Omnipod 5 module (428 tests, four new ones in `O5DoseRecoveryTest`), and the whole `O5ScenarioTest` on an emulator (API 31). The pod emulator cannot lose the answer of a stop, so there is no scenario for it. Not run on a real Omnipod 5 pod or on a pod simulator yet. |
| 0.9 | The Dash fix for commands the pod did not confirm (D8): a temp basal cancel, a resume, and a silence of the alerts were reported as done when the pod gave no answer, and the alert settings were stored as written without the confirmation. All of them now end as failed until the pod confirms them, and the status read that is queued finds out. The alert settings are stored only after the confirmation, and they are sent again (three times in a row at most) when a status read settles the command later. | olorinmaia | passed, 2026-12-09: the unit tests of the Dash module (175 tests, 13 new ones in `OmnipodDashUnconfirmedCommandTest`), and the whole `DashScenarioTest` on an emulator (API 31): 23 passed, none failed. No scenario loses the answer of one of these commands, so the unit tests are the proof for the lost answer. On a real Dash pod, 2026-12-09, 4.1.0-dev-a (233fa76), olorinmaia: a temp basal cancel and two changes of the expiry reminder (10 to 11 hours and back) were confirmed by the pod and reported as done. The new hours were in the stored pod state only after the confirmation, and the settings were sent once for each change. The lost answer is not run on a real pod or on a pod simulator yet. |

## D. Driver rules

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| D1 | MET | MET | Read on 2026-12-08, not run. `onStop` of `OmnipodDashPumpPlugin` and of `O5PumpPlugin` closes the link and calls `podStateManager.onStop()`, which stores the pod state and drops it from memory; the next start loads it again. A pod state written from outside, as by a settings import, is loaded by `reloadPodWrittenFromOutside`. Test: `aDriverReloadKeepsThePump`. | |
| D2 | MET | MET | Both wizards send `CommandInitializePod`, `CommandInsertCannula` and `CommandDeactivatePod` through the queue (Omnipod 5 also `CommandPairNewPod`). | |
| D3 | MET | PARTLY | Read on 2026-12-08. Neither driver has a test or an emulator branch. The emulator is chosen only in DI: `OmnipodDashBindings.provideBleDeviceManager` and `O5RadioBindings.provideO5Radio`. Omnipod 5 keeps three test things in main code: `InMemoryO5PodStateManager` (only tests use it), the hooks `bolusSleep` and `bolusTimeSource` in `O5PumpPlugin`, and `O5EmulatorRadio`, which is in the driver module and not in `:pump:omnipod:emulator`. | |
| D4 | MET | MET | Read on 2026-12-08. A follow-up command is queued with `pluginScope.launch(start = CoroutineStart.UNDISPATCHED)`, so it is in the queue before the first command ends. Dash: `queueStatusReadWhenUnconfirmed` and `handleCommandConfirmation`. Omnipod 5: `withDoseLock` and `queueBasalCorrectionIfNeeded`. | |
| D5 | MET | MET | Read on 2026-12-08. Both drivers use the same code. Bolus: `Math.round(numberOfUnits * 20)` in `ProgramBolusCommand.Builder`. Temp basal: `(rateInUnitsPerHour * 20).roundToInt()` in `ProgramTempBasalUtil`. Basal program: `roundToInt()` after `determineCorrectBasalSize` in `mapProfileToBasalProgram`. A pod has no percent temp basal. Test: `theAmountsReachThePumpAsAsked`. | |
| D6 | MET | MET | Read on 2026-12-08. A value to write waits in the command that is not confirmed yet (Dash: `ActiveCommand.basalProgram`, Omnipod 5: `PendingDoseCommand.requestedBasalProgram`) and goes into the pod state only after the pod confirmed it. A status read does not write it. | |
| D7 | PARTLY | PARTLY | Read on 2026-12-08. A dose command whose answer was lost is checked against the next status of the pod. Not every command is checked this way. The details go to the maintainers, not into this file. | |
| D8 | PARTLY | PARTLY | Read on 2026-12-08. A bolus the pod stopped is reported as not given, with what it gave counted (`aBolusThePumpStopsCountsWhatItGave`). Dash, fixed on 2026-12-08: `waitForBolusDeliveryToComplete` takes the amount from the record of the bolus that was sent, so a bolus whose answer was lost is reported as given, and a bolus start the pod never took as not given (`aBolusWhoseAnswerIsLostIsReportedAsGiven`, `aBolusStartThatIsLostAfterABolusIsReportedAsNotGiven`, and 0.7). Some other results told to the user do not follow the check of D7. The details go to the maintainers, not into this file. | olorinmaia |
| D9 | MET, one question | MET, one question | `aDeadPumpCanBeRemoved` exists for both. After a failed deactivation the user taps "Discard Pod"; the pod is not removed by itself. Dash: `removePod()` and a 0 U/h stop. Omnipod 5: `removeDiscardedPod()` and `recordNoDelivery`. Question: is the tap enough for D9? | |

## A. Pump alerts, and T4

Neither driver uses `Alerts` yet. There is no `AlertKind` under `pump/omnipod`. Both drivers have the same status in
every row.

| Req | Status | What was seen | What is missing | Who |
|---|---|---|---|---|
| A1 | NOT MET | Pod fault, "delivery suspended" and uncertain delivery are cards (`showNotification`, `notifyUncertain`, `checkPodFault`). Dash also uses `runAlarm` in `showErrorDialog`. The pod's own alerts (low reservoir, expiry, reminders) are only text on the overview. | All of these raise through `Alerts`. | |
| A2 | PARTLY | No sound file and no channel of its own, but the driver picks the sound and the level. | Remove the sound and level arguments, and the sound preferences. | |
| A3 | NOT MET | The sound comes from preferences or is fixed. | A `DosingEffect` for each cause. | |
| A4 | NOT MET | `alarmSynced` lets a fault raise only once; `onStart` raises nothing. | Raise again from the stored pod state. Omnipod 5 stores the pod's times. Dash stores none and needs a store of its own. | |
| A5 | PARTLY | `CommandSilenceAlerts` runs through the queue, from a button on the overview. It silences all alerts at once. | It becomes the alert's action. | |
| A6 | NOT MET | Only cards are dismissed. | Resolve when the pod drops the alert, and all of them in `onStop` and when the pod is removed. | |
| A7 | NOT MET | The causes are in `AlertType` (8 slots) and `AlarmType` (about 190 fault codes, in 5 groups by `pdmFaultCategory`), both in `:pump:omnipod:common`. | The kinds, one per title. | |
| A8 | NOT MET | | The catalogue and its `@IntoSet` binding. | |
| A9 | NOT MET | | A lifetime for each kind. | |
| A10 | NOT MET | Resolved strings (`rh.gs`) and `alarmType.toString()`. | `TextRef`s. | |
| T4 | NOT MET | | A test that every cause has a kind. | |

## K. Shared code

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| K1 | NOT MET | NOT MET | All Omnipod modules are Android libraries with `src/main` only. In the way: RxJava, `android.bluetooth`, JVM crypto (`javax.crypto`, `java.security`), Room, and for Omnipod 5 the Android Keystore and a WebView. | |
| K2 | NOT MET | NOT MET | The plugins and their bindings are contributed to the app graph directly. There is no registration per platform. | |
| K3 | NOT MET | NOT MET | Follows from K1. | |

## E. Emulator (one emulator for both drivers)

| Req | Status | What was seen | Who |
|---|---|---|---|
| E1 | MET | `OmnipodEmulatorTransport` is the `PumpEmulatorControl`. `shiftPumpClock`, `bolusOnPump` and `suspendOnPump` return false. `PodEmulator.raise` does occlusion, empty reservoir and low reservoir. | |
| E2 | PARTLY | 14 `UNVERIFIED` marks. Some behaviour has a real-pod note with a date. 2026-12-09: the answers of the real Dash pod of the R rows were compared with the emulator. One difference was found and is noted in `PodEmulator.endBolus`: the emulator counts all 52 pulses of the first priming step, the real pod counted 46. No mark could be taken away yet: the marks that a Dash pod can settle need a pod fault, a blockage during a bolus, or a deactivated pod, which come at the end of that pod's life. | olorinmaia |
| E3 | MET | FAST only makes the scan shorter. The pod clock is the phone clock. | |
| E4 | MET | `PodEmulator.saveState` and `restore`. | |
| E5 | MET | The emulator module has no network code, and the Omnipod 5 emulator radio uses made-up credentials. | |
| E6 | PARTLY | Priming and pulse timing are real. The rest depends on E2. | |

## S. Scenarios

| Scenario | Dash | Omnipod 5 | Who |
|---|---|---|---|
| S1 `fullRun`, S2, S3 | exists | exists | |
| S4 bolus faults (6) | exist | exist | |
| S5 temp basal faults (5) | exist | exist | |
| S6 `aProfileWhoseAnswerIsLostIsKnown` | exists | exists | |
| S6 the two extended bolus scenarios | skipped by the base: a pod has no extended bolus | the same | |
| S7 (4) | exist | exist | |
| S8 (3) | `@Ignore`: a pod has no buttons, no clock and no history | the same | |
| S9 `anOcclusionRaisesAnAlarm`, `anEmptyReservoirRaisesAnAlarm` | exist. The check is stricter now: the card must have a sound. | the same | |
| S9 `anOcclusionIsARingingAlert` | `@Ignore`: not pump alerts yet (A1). Remove it in step 1. | the same | |
| S10 `appKilledDuringABolus` | exists | exists | |
| S11 | none | `aPairingWhoseKeyGivesNoSessionIsMadeAgain`, `aProfileWriteBetweenTheActivationStepsDoesNotReachThePod` | |

## U. Screens

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| U1 | exists | exists | `OmnipodScreens.pair` goes through the activation wizard. | |
| U2 | PARTLY | PARTLY | The history screen is opened and shows the activation records. There is no Refresh step. A pod has no history to read: is this an exception? | |
| U3 | exists | exists | AAPS offers only the start: `aStoppedPodIsResumedFromTheScreens`. | |
| U4 | exists | exists | The low reservoir setting, checked on the emulator. | |
| U5 | exists | exists | Back on the history screen and on the settings screen. | |
| U6 | exists | exists | Deactivate with its confirm; discard in `aPodThatDoesNotAnswerIsDiscardedFromTheScreens`. | |

## T. JVM tests

| Req | Dash | Omnipod 5 | What was seen | What is missing | Who |
|---|---|---|---|---|---|
| T1 | PARTLY | PARTLY | Dash: about 18 command and response tests with real bytes. Omnipod 5: `SessionResponseCrcTest`, `SessionResponseValidationTest`, `O5AidSetupCommandsTest`. | The date and the firmware on each real packet. Only two comments in `PodEmulatorTest` have both. Dash, 2026-12-09: `RealDashPodResponseTest` parses 16 answers of a real Dash pod (firmware 4.10.0, taken on 2026-12-08 and 2026-12-09): the version answer, the answer to the pod id, 12 status answers from the activation to a suspended pod, and the status before and after a test beep. The test beep moved the sequence number of the pod's last programming command (14 to 2), as an alert setting does; a status read does not move it. Still missing for Dash: a status with an active alert, a status below 50 U, the answer of a pod with a fault, a refused command, and the date and the firmware of the older tests, whose source is not known. | olorinmaia (Dash) |
| T2 | NOT MET | NOT MET | Both use the Omnipod Bluetooth code in `:pump:omnipod:common` (`SharedBleConnection`, `BleCommCallbacks`, `LegacyBleDeviceManager`, `PodScanner`). Omnipod 5 adds `O5Radio`, `O5Connection` and its own scanner. The emulator plugs in below that, as `OmnipodEmulatorTransport` (Dash) and `O5EmulatorRadio`. | The link on `BleCentral` and `BleLink`, and the emulator as an `EmulatedPeripheral`. | |
| T3 | PARTLY | PARTLY | `DashEmulatorLinkTest` and `O5EmulatorLinkTest` run the Bluetooth manager against the emulator. | A test of the manager or the plugin against the emulator, as `DanaRSServiceIntegrationTest`. | |
| T4 | NOT MET | NOT MET | See section A. | | |

## R. Real pod

Each change is tested on a real pod (not on a body) before it is called done. Nothing was run on a real Omnipod 5
pod on this branch yet.

The Dash rows of 2026-12-08 were run by olorinmaia on one real pod filled with water (firmware 4.10.0, Bluetooth
1.4.0), with the app built from `52c9ccf4ba` on a Galaxy Z Flip5 (Android 17). The phone was driven over adb, and
each result was read from the AAPS log and from the pulse count the pod reports.

| Req | Dash: date, firmware, who, result | Omnipod 5: date, firmware, who, result |
|---|---|---|
| R1 Pairing and a status read | 2026-12-08, 4.10.0, olorinmaia: passed. Activation from the wizard (priming took 52 s), then status reads. | |
| R2 A bolus of an odd amount | 2026-12-08, 4.10.0, olorinmaia: passed. 1.15 U was reported as given, and the pod counted 23 pulses. | |
| R3 A bolus stopped by the user | 2026-12-08, 4.10.0, olorinmaia: passed. A 2.00 U bolus stopped at about 0.45 U on the screen: AAPS counted 0.50 U and the pod gave 10 pulses. The bolus record went from 2.0 U to 0.5 U. | |
| R4 A temp basal, its cancel, one replaced | 2026-12-08, 4.10.0, olorinmaia: passed. 0.55 U/h for 30 min started and cancelled from the dialog, both confirmed by the pod. The loop replaced a running temp basal by another: the driver cancels and then sets. | |
| R5 Extended bolus | a pod has none | a pod has none |
| R6 A profile switch, read back | 2026-12-08, 4.10.0, olorinmaia: passed. A switch to 110 %: the driver stopped the delivery, wrote the basal program and turned the "suspended" alert off, and the pod confirmed all three. A pod cannot be read back; `isThisProfileSet` was true after it. | |
| R7 History read, a bolus given on the pump | to decide: a pod has no history and no buttons | the same |
| R8 The pump clock | 2026-12-09, 4.10.0, olorinmaia: passed. A pod has no clock that can be read. The driver keeps the time zone it wrote to the pod and checks it when the time zone of the phone changes. The phone went from Europe/Oslo to Europe/London and back. Both times the driver stopped the delivery, wrote the basal program for the new time and turned the "suspended" alert off, all within three seconds, and the pod confirmed all three. The new time zone was stored only after the pod confirmed. The temp basal that ran at the second change ended with it, and AAPS recorded its end. | not run yet: the same test, the driver has the same time update |
| R9 Insulin stopped and started on the pump | to decide: a pod has no buttons. Seen on 2026-12-08: the Dash screens offer no stop of the delivery either. The pod is stopped only inside a profile write, and that was confirmed in R6. | the same |
| R10 The link lost and back | 2026-12-08, 4.10.0, olorinmaia: passed. The pod was carried out of range for about three minutes: five status reads got no answer (`ConnectException`). Back in range the status read worked again, and a 0.10 U bolus after it was given (2 pulses). | |
| R11 One setting saved from the screens | 2026-12-08, 4.10.0, olorinmaia: passed. The low reservoir alert changed from 50 U to 49 U in the Dash settings: the command to the pod carried 49.0 U, and the pod confirmed it. | |
| R12 The app restarted during a bolus | 2026-12-08, 4.10.0, olorinmaia: passed. The app was stopped by force at 0.30 U of a 2.00 U bolus and started again. AAPS has one bolus record of 2.0 U, and the pod gave 40 pulses. | |
| R13 A pod out of range, removed in AAPS | | |
| R14 A pod alarm that does no harm rings in AAPS and is silenced on the pod | after section A | after section A |

## C. CI

| Req | Status | What was seen | Who |
|---|---|---|---|
| C1 | PARTLY | Both scenario classes get `@ShardD` from the base class. The `part_seconds` lines are missing (0.3). | |
| C2 | MET | The screen tests have no shard annotation, so they run in shard C. | |
| C3 | UNKNOWN | `codecov.yml` has no target per module. The Codecov numbers for `pump/omnipod/*` settle it. | |

## Order of work

From the `pump-driver-v2` skill. One step, one commit, one real-pod test.

| Step | What | Requirements | Who |
|---|---|---|---|
| 0 | Capture real packets, timing and alarms, with date and firmware | T1 | |
| 1 | Alarms through `Alerts` | A1-A10, T4, S9, R14 | |
| 2 | Emulator: a pod side, and an `EmulatedPeripheral` next to the transport of today | T2 | |
| 3 | Pairing: scan and bond through the central | T2, R1 | |
| 4 | The link on `BleCentral` and `BleLink`, the old Bluetooth code deleted | T2, R1-R12 | |
| 5 | Shared code | K1-K3 | |
| 6 | What is still missing of T1 and the R list | T1, R | |

## Questions to decide

The answers to 1-7 are what olorinmaia and nl-ruud agreed on 2026-12-08. premnirmal has not answered yet, and the
maintainers have the last word.

1. Which driver moves first? The skill says Dash moves last. Both use the same Bluetooth code in
   `:pump:omnipod:common`, so a change to it touches both.
   **Answer:** the order is free. Both must be ready before the merge.
2. One set of alert kinds for Dash and Omnipod 5 in `:pump:omnipod:common`, as Dana has, or one per driver?
   `PUMP_DESIGN.md`, section 4, has one row for "Omnipod Dash, Eros" and none for Omnipod 5: it needs a row for
   Omnipod 5, and Eros a row of its own, because Eros does not move now.
   **Answer:** one set for both, in `:pump:omnipod:common`.
3. One "Pod fault" kind, or one per fault group (occlusion, empty reservoir, expired, auto off, pod error)?
   **Answer:** one kind per fault group.
4. Which alerts are a condition and which an event? A fault stays until the pod is deactivated.
   **Answer:** a fault is a condition until the pod is deactivated. The reminders are events.
5. The `DosingEffect` of each cause. Faults and uncertain delivery look like `NOW`, low reservoir and expiry soon like
   `SOON`, the reminders like `ACTION`.
   **Answer:** as written here.
6. Does the silence action clear only its own alert or all of them?
   **Answer:** only its own alert, but it must be checked on a real pod first. Today `silenceAlerts()` of
   `OmnipodDashPumpPlugin` sends all active alerts at once; the command takes a set of alert slots.
7. Are "delivery suspended" and "pod not attached" pump alerts or plain cards?
   **Answer:** plain cards.
8. Do the sound preferences of Dash go away (A2)?
9. Are R7, R8, R9 and the Refresh of U2 exceptions for a pod?
10. Is the "Discard Pod" tap after a failed deactivation enough for D9?
