# Omnipod Dash and Omnipod 5: acceptance status

Where the two drivers stand against `_docs/PUMP_DRIVER_ACCEPTANCE.md` (version 2). This is a working file for the
pull request into `dev41` (nightscout/AndroidAPS #5722). When the work is done, what is still open goes into the "Exceptions" part of the acceptance
file and this file is deleted.

**Omnipod Eros is not part of this work.** The pod is discontinued, few people still use it, and nobody here can test it on one, so its code and its
tests stay as they are. A change in `:pump:omnipod:common` must not change what Eros does. The one change in Eros is
that the code, keys and strings only Eros used moved from common to Eros (`ad10234f2a`). Nobody ran Eros on a pod
after that, only its unit tests. See "Translations" below.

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
| D. Driver rules | MET | the same |
| A. Pump alerts (A1-A10), T4 | MET. A1 and A6 since 2026-12-16, when a fault was seen on a real Omnipod 5 pod. Tested on real pods of both kinds (R14) | the same |
| K. Shared code (K1-K3) | NOT MET | NOT MET |
| E. Emulator | MET, E2 and E6 PARTLY | the same |
| S. Scenarios | pass on an emulator (0.6, 0.11), also `anOcclusionIsARingingAlert` | the same |
| U. Screens | pass on an emulator (0.6, 0.10); U2 PARTLY | the same |
| T2. Bluetooth version 2 | MET (olorinmaia, 2026-12-13): written on 2026-12-11, passes on the emulator; all planned real-pod tests passed on 2026-12-11, 2026-12-12 and 2026-12-13 on two pods (the link, a new pairing, R6, R8, R10, R13, a deactivation). Of two small changes of 2026-12-12, the text of a failed connect is seen in the log of a real pod; one more connect try for a deactivation shows only on a pod that has stopped, and was not seen: the second pod was deactivated before it stopped (2026-12-13). On the merged build the second pod passed a pump switch away and back, Bluetooth off during an open link, R13 on a running pod and a normal deactivation | MET (olorinmaia, 2026-12-13): written on 2026-12-12, passes on the emulator; on a real pod (9.0.4) the update kept the pairing and R2, R3, R4, R6, R8, R10 (both ways), R11 and R12 passed; on 2026-12-13 R13, a normal deactivation and a new pairing (a second pod, firmware 7.5.1) passed |
| T1, T3. JVM tests | T1 MET (olorinmaia, 2026-12-17), T3 MET | T1 MET (olorinmaia, 2026-12-16), T3 MET |
| R. Real pod | R1-R4, R6 and R10-R12 passed on 2026-12-08, R8 on 2026-12-09, R14 and R15 on 2026-12-11, R13 on 2026-12-12 (on a pod that had stopped already) | R1-R4, R6 and R10-R12 passed on 2026-12-11; R8 passed on 2026-12-12; R13, R14 and R15 passed on 2026-12-13 |
| C. CI | C1 and C2 MET, C3: 82.09 % measured locally on this branch (79.86 % on `o5`), Codecov to confirm | C1 and C2 MET, C3: 82.11 % measured locally on this branch (72.39 % on `o5`), Codecov to confirm |

## 0. Before anything else: the branch must build and its tests must run

| # | What | Who | Status |
|---|---|---|---|
| 0.1 | `O5ScenarioTest.aProfileWriteBetweenTheActivationStepsDoesNotReachThePod` did not compile: `checkNoAlarm` takes an `AlertKind` now. It checks `CoreAlert.PROFILE_UPDATE_FAILED` with `checkNoAlarm`, and the two cards with `checkNoCard`. | olorinmaia | done, the test passes (0.6) |
| 0.2 | `anOcclusionIsARingingAlert` (new, A1) would fail for `DashScenarioTest` and `O5ScenarioTest`. Both have an `@Ignore` with the reason until the alarms move (step 1). | olorinmaia | done |
| 0.3 | `part_seconds` in `.circleci/scenario-worker.sh` has no line for `DashScenarioTest` and `O5ScenarioTest` (C1). | olorinmaia | done, 2026-12-15: 1500 s for `O5ScenarioTest` and 1165 s for `DashScenarioTest`, from CircleCI 42484 (`o5`, 2026-12-14), where the two parts took 1476 and 1526 s, and 1131 and 1201 s. Each class got two scenarios more after that run (0.12). |
| 0.4 | Build the app and the instrumented tests (`:app:assembleFullDebug`, `:app:assembleFullDebugAndroidTest`). | olorinmaia | passed, 2026-12-07 |
| 0.5 | The CI unit suite, with the Omnipod modules in it. | olorinmaia | 2026-12-07: the Omnipod modules passed. Three tests failed in other modules, none in code this branch changes: `NumberFormatParityTest` (fails on a PC with a Norwegian locale), and one test each of `BlePreCheckHostTest` and `TidepoolUploaderTest`, which both pass when the class runs alone. |
| 0.6 | Both scenario classes and both screen tests on an emulator (API 36). | olorinmaia | passed, 2026-12-08: `O5ScenarioTest` 26 tests, `DashScenarioTest` 24 tests, the two restart runs of each, `O5UiTest` 3 tests, `DashUiTest` 3 tests. The screen tests also passed on an emulator made as CI does (API 31, 320 x 640, 160 dpi). |
| 0.7 | The Dash bolus result fix (D8): the unit tests of the Dash module, `DashScenarioTest` with its two new scenarios, and a run against a pod simulator on an ESP32 (`loudestnoise/ESP32-DiabetesDevice-Simulator`) over real Bluetooth, from a Galaxy Z Flip5 (Android 17). | olorinmaia | passed, 2026-12-08: the 24 scenarios of `DashScenarioTest` in one run, and the two new ones in a run of their own. On the simulator: a plain 0.5 U bolus is reported as given; with `pod crashNextCommand after` (the answer is lost) it is reported as given and the pod gave 0.5 U; with `pod ignoreNextMessages 1` (the pod does not get the command) it is reported as failed, with the "Bolus failed" alarm, and the pod gave nothing. A simulator is not a real pod: not run on a real Dash yet. |
| 0.8 | The Omnipod 5 suspend fix (D8): the driver stops the delivery before it writes a basal program. When the answer to that stop was lost, nothing checked the pod, so a stopped pod was shown as running until the next profile write, about five minutes later. The stop now keeps its own unconfirmed record (`PendingDoseType.SUSPEND`), and the next status read settles it by the delivery status. | olorinmaia | passed, 2026-12-09: the unit tests of the Omnipod 5 module (428 tests, four new ones in `O5DoseRecoveryTest`), and the whole `O5ScenarioTest` on an emulator (API 31). The pod emulator cannot lose the answer of a stop, so there is no scenario for it. Not run on a real Omnipod 5 pod or on a pod simulator yet. |
| 0.9 | The Dash fix for commands the pod did not confirm (D8): a temp basal cancel, a resume, and a silence of the alerts were reported as done when the pod gave no answer, and the alert settings were stored as written without the confirmation. All of them now end as failed until the pod confirms them, and the status read that is queued finds out. The alert settings are stored only after the confirmation, and they are sent again (three times in a row at most) when a status read settles the command later. | olorinmaia | passed, 2026-12-09: the unit tests of the Dash module (175 tests, 13 new ones in `OmnipodDashUnconfirmedCommandTest`), and the whole `DashScenarioTest` on an emulator (API 31): 23 passed, none failed. No scenario loses the answer of one of these commands, so the unit tests are the proof for the lost answer. On a real Dash pod, 2026-12-09, 4.1.0-dev-a (233fa76), olorinmaia: a temp basal cancel and two changes of the expiry reminder (10 to 11 hours and back) were confirmed by the pod and reported as done. The new hours were in the stored pod state only after the confirmation, and the settings were sent once for each change. The lost answer is not run on a real pod or on a pod simulator yet. |
| 0.10 | The screen tests of step 1 (alarms through `Alerts`) on an emulator (API 36). | nl-ruud | passed, 2026-12-09: `DashUiTest` 5 tests, `O5UiTest` 5 tests, all at the first try. The three new ones are `aPodFaultOpensTheAlarmScreen`, `aPodAlertIsSilencedOnThePodFromItsCard` and the resume test that now starts from a pod a failed profile write left stopped. The build had both alert fixes of section A1, before the Omnipod strings were moved to the module that uses them. |
| 0.11 | Both scenario classes on an emulator (API 36), with step 1 and the string moves. | nl-ruud | passed, 2026-12-09: `DashScenarioTest` and `O5ScenarioTest` each 24 passed, 3 `@Ignore` (S8) and 3 skipped by the base (the two extended bolus scenarios, and `appKilledDuringABolus`, which needs the restart runs). No test was run a second time by `RetryRule`. `anOcclusionIsARingingAlert` ran for the first time and passed on both. The two restart runs were not run again. |
| 0.12 | The sequence number fix (D7), both drivers. A pod reports four bits of the sequence number of the last programming command it took, and the drivers use that number to settle a command whose answer was lost. A command never gets that number now: the driver reads the status first, and the command goes out with another number. Dash reads before the command is made, so the answer of that read cannot count as the answer about the command. | olorinmaia | passed, 2026-12-15: the unit tests of the Omnipod modules and of `:app` (four new tests in `OmnipodDashUnconfirmedCommandTest`, one in `O5PluginEmulatorTest`). On an emulator (API 31): `DashScenarioTest` (31 tests) and `O5ScenarioTest` (33 tests) ended OK, and so did the two restart runs of each. No test was run a second time by `RetryRule`. Each class has two new scenarios, a bolus start that is lost and a bolus whose answer is lost while the two numbers are the same (`...WithTheNumberOfTheLastCommand...`), and the log of each shows the read before the command. On the pod simulator (Dash, over real Bluetooth, from a Galaxy Z Flip5), with the two numbers the same: a temp basal the simulator dropped was reported as failed with the "delivery not confirmed" alert, and the next status read settled it as not taken. A 0.5 U bolus whose answer the simulator dropped was reported as given after the next status read, and its record stayed. A temp basal cancel that the simulator dropped with two different numbers was reported as failed and settled the same way (the lost command of row 0.9). On a real Omnipod 5 pod, with the two numbers the same: the status read came first, and the pod took the temp basal with the next number. Not tested: the read before the command on a real Dash pod, and a lost command or a lost answer with the same number on Omnipod 5 outside the emulator (neither can be made on a real pod). |
| 0.13 | The Omnipod 5 result for a bolus whose answer is lost while the pod cannot be read (D7): `bolusFailedResult` reports the whole amount as given, as Dash does, and a bolus the pod answered about and did not take is settled before the result is made. | olorinmaia | passed, 2026-12-16: the unit tests of the Omnipod 5 module, with three new tests in `O5DoseRecoveryTest` (reported as given and not confirmed; the record stays when the next status read shows that the pod took it; the record is set to 0 U when that read shows that the pod did not). On an emulator (API 31): `O5ScenarioTest` ended with 33 of 34 tests OK. The one that failed is the new scenario `aBolusWhoseAnswerAndCheckAreLostIsReportedAsGivenWithNoBolusAlarm`, on its own time limit: the driver waits 75 s for each of the two lost answers, and the scenario waited 120 s. With a limit of 240 s it passed, run alone. Its log shows both lost answers, the "delivery not confirmed" alert raised, the result "success, enacted", and the alert ended by the next status read. The two restart runs and `O5UiTest` (5 tests) ended OK. Not tested on a real pod: a lost answer cannot be made on one. |
| 0.14 | The deactivation of an Omnipod 5 pod that has a fault. A real pod with a fault answers the deactivation with its alarm status, and the link reports each alarm status of an Omnipod 5 pod as an error. So `deactivatePod` ended in "Error deactivating" and the wizard offered only "Discard Pod", although the pod was deactivated (seen on a real pod, see "Found in the Omnipod 5 driver"). Now the deactivation counts as done when the pod state says "deactivated" after that error. The emulator answers as the real pod did, for Omnipod 5 only: a temp basal sent while another runs stops the pod with fault 0x31, and a pod with a fault answers a deactivation with its alarm status. Dash is not changed. | olorinmaia | passed, 2026-12-16: the unit tests of the Omnipod emulator, Omnipod common, Dash and Omnipod 5 (543 tests). New tests: one in `O5PumpPluginTest` (a faulted pod that answers the deactivation with its alarm status is deactivated), one in `O5PluginEmulatorTest` (a pod with a fault is deactivated), five in `PodEmulatorTest` (both answers for Omnipod 5, and the unchanged answers for Dash). Without the fix the two driver tests fail (1 of 141 and 1 of 4). On an emulator (API 31): `DashScenarioTest` ended OK, `O5ScenarioTest` ended OK with 35 tests, with the new scenario `aPodWithAFaultIsDeactivatedWithNoDiscard`. The scenario adapter pressed "Discard Pod" by itself after a failed deactivation, which is why no scenario found this before. It now records that (`lastUnpairDiscarded`), and the scenario fails on it. Both pairs of restart runs, `DashUiTest` and `O5UiTest` (5 tests each) ended OK, and the log has no retry. The new scenario was not run on the emulator without the fix: the test in `O5PluginEmulatorTest` is the control for the same path. Not tested on a real pod: the fix was written after the pod was gone. |
| 0.15 | Two small Dash changes (see "Found in the Dash driver"): a status read with no open command writes no error lines (nl-ruud), and "Play test beep" ends as failed when the pod did not confirm it. | nl-ruud, olorinmaia | passed, 2026-12-17: the unit tests of the Dash module and of the Omnipod emulator, with four new tests in `OmnipodDashUnconfirmedCommandTest` and the three NAK tests of T1 in `RealDashPodResponseTest`. On an emulator (API 31): `DashScenarioTest` (31 tests), its two restart runs and `DashUiTest` (5 tests) ended OK, and the log has no retry. The Omnipod 5 classes were not run again: no Omnipod 5 code changed. Not seen on a real Dash pod yet. |
| 0.16 | Two fixes from a code review of the branch (2026-12-17). The review read the code; neither case was seen on a pod. **Omnipod 5:** `setTempBasalAbsolute` cancels the temp basal that runs before it sends the new one. When the answer to that cancel was lost, the driver raised "delivery not confirmed" before it asked the pod, so a cancel that the pod took rang too. The driver now asks the pod before the alert, as it already did for the new temp basal. **Both drivers:** a "delivery suspended" alert that rang was ended when a change of the delivery started (a profile write, a time change, a resume, a deactivation). When that change failed, the alert came back as a new one, without the silence the user gave. A stop that rang now stays until the pod delivers again. A stop that is only a step of the change still does not ring. | olorinmaia | passed, 2026-12-17: the unit tests of Omnipod common, Dash and Omnipod 5, with one new test in `O5DoseRecoveryTest` and two in `OmnipodAlertsTest`. Without the fixes the new Omnipod 5 test and one of the two alert tests fail, and all others pass (the second alert test checks that the alert still ends when the change starts the pod). On an emulator (API 31): `DashScenarioTest` (31 tests), `O5ScenarioTest` (35 tests), the two restart runs of each, `DashUiTest` and `O5UiTest` (5 tests each) ended OK, and the log has no retry. Not tested on a real pod: a lost answer cannot be made on one. |

## D. Driver rules

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| D1 | MET | MET | Read on 2026-12-08, not run. `onStop` of `OmnipodDashPumpPlugin` and of `O5PumpPlugin` closes the link and calls `podStateManager.onStop()`, which stores the pod state and drops it from memory; the next start loads it again. A pod state written from outside, as by a settings import, is loaded by `reloadPodWrittenFromOutside`. Test: `aDriverReloadKeepsThePump`. | |
| D2 | MET | MET | Both wizards send `CommandInitializePod`, `CommandInsertCannula` and `CommandDeactivatePod` through the queue (Omnipod 5 also `CommandPairNewPod`). | |
| D3 | MET | MET | Read on 2026-12-08. Neither driver has a test or an emulator branch. The emulator is chosen only in DI: `OmnipodDashBindings.provideCentral` and `O5RadioBindings.provideCentral`. Omnipod 5 keeps three test things in main code: `InMemoryO5PodStateManager` (only tests use it), the hooks `bolusSleep` and `bolusTimeSource` in `O5PumpPlugin`, and `O5EmulatedPod` (the central with the emulated pod, and the controller credentials a pairing with it needs), which is in the driver module and not in `:pump:omnipod:emulator`: it writes the credentials into the driver's own store, and the emulator module must not depend on the driver. Changed on 2026-12-13: `InMemoryO5PodStateManager` is in the test sources now, and the two hooks are gone: `O5PumpPlugin` gets the clock of a running bolus from outside (`O5BolusClock`, the real clock bound in DI; tests use `TestO5BolusClock`). Renamed on 2026-12-14 to `O5Clock` and `TestO5Clock`, because the activation waits on the same clock now (see T3). `O5EmulatedPod` stays in the driver module, on purpose: it is the DI choice of the emulator, as `OmnipodDashBindings.provideCentral` is for Dash, and it must write the controller credentials into the driver's own store, which the emulator module cannot reach without depending on the driver. Omnipod 5: MET, confirmed by olorinmaia on 2026-12-14. | |
| D4 | MET | MET | Read on 2026-12-08. A follow-up command is queued with `pluginScope.launch(start = CoroutineStart.UNDISPATCHED)`, so it is in the queue before the first command ends. Dash: `queueStatusReadWhenUnconfirmed` and `handleCommandConfirmation`. Omnipod 5: `withDoseLock` and `queueBasalCorrectionIfNeeded`. | |
| D5 | MET | MET | Read on 2026-12-08. Both drivers use the same code. Bolus: `Math.round(numberOfUnits * 20)` in `ProgramBolusCommand.Builder`. Temp basal: `(rateInUnitsPerHour * 20).roundToInt()` in `ProgramTempBasalUtil`. Basal program: `roundToInt()` after `determineCorrectBasalSize` in `mapProfileToBasalProgram`. A pod has no percent temp basal. Test: `theAmountsReachThePumpAsAsked`. | |
| D6 | MET | MET | Read on 2026-12-08. A value to write waits in the command that is not confirmed yet (Dash: `ActiveCommand.basalProgram`, Omnipod 5: `PendingDoseCommand.requestedBasalProgram`) and goes into the pod state only after the pod confirmed it. A status read does not write it. | |
| D7 | MET | MET | Read on 2026-12-08, PARTLY then. The fixes after it are rows 0.7 to 0.9 and 0.12, and olorinmaia/AndroidAPS#4 for Omnipod 5. A command whose answer was lost is checked against the next status of the pod before it counts as done: a bolus, a temp basal and its cancel, a basal program and the stop inside a profile write, and for Dash also a resume, a silence of the alerts and the alert settings. For most commands the check uses the sequence number of the last programming command the pod took, and a command never gets the number of the command before it (0.12). One case is on purpose, for nl-ruud and premnirmal to object to: when the answer to a bolus was lost and the pod gives no answer to the status reads after it (five reads for Dash, one for Omnipod 5), the driver reports the whole amount as given, with the "delivery not confirmed" alert, and the next status read corrects the record (the same choice as in D8). Until 2026-12-16 Omnipod 5 reported that case as failed, with the "uncertain" comment, so the "bolus failed" alarm rang for insulin the pod can have given. nl-ruud objected on 2026-12-15: Omnipod 5 should count it as given, as Dash does, so that the loop or the user does not give it again. Omnipod 5 does that from 2026-12-16 (row 0.13), by the decision of olorinmaia. premnirmal has not answered yet, and can object or change it. What did not change in Omnipod 5: the bolus record is stored with the whole amount when the command goes out, a status read that shows the pod did not take the bolus sets the record to 0 U, and every later dose command reads the pod first and is refused while the bolus is not settled (`pendingDoseResolved`). A bolus that the pod answered about and did not take is reported as not given, as before. MET for both, confirmed by olorinmaia on 2026-12-15. | olorinmaia |
| D8 | MET | MET | Read on 2026-12-08, PARTLY then. A bolus the pod stopped is reported as not given, with what it gave counted (`aBolusThePumpStopsCountsWhatItGave`). Dash, fixed on 2026-12-08 (issue #5661): `waitForBolusDeliveryToComplete` takes the amount from the record of the bolus that was sent, so a bolus whose answer was lost is reported as given, and a bolus start the pod never took as not given (`aBolusWhoseAnswerIsLostIsReportedAsGiven`, `aBolusStartThatIsLostAfterABolusIsReportedAsNotGiven`, and 0.7). Dash, fixed on 2026-12-10: a bolus whose answer was lost and that the pod then stopped with a fault was counted as 0 U. The record of a bolus now starts with the pulses the pod says are left (`aBolusWhoseAnswerIsLostAndThatThePodStopsCountsWhatItGave`; not tested on a real pod, a lost answer cannot be made on one). Omnipod 5 did not have this fault: the same scenario was added to `O5ScenarioTest` on 2026-12-10 and passed with no driver change. A bolus the pod never took has its own text for the user. On purpose, do not report it: a bolus the pod took, with no status read that gives a count, is reported as given with the whole amount and the "uncertain" comment. That is the safe side, and both drivers do it: Dash after five reads in `waitForBolusDeliveryToComplete`, Omnipod 5 in `startedBolusResult`, and both correct the record at a later status read (premnirmal, 2026-12-09). The other results that did not follow the check of D7 on 2026-12-08 are fixed: see the D7 row, rows 0.8, 0.9 and 0.12, and olorinmaia/AndroidAPS#4. Both scenario classes run every shared scenario of a lost command and of a lost answer (bolus, temp basal, its cancel, profile). MET for both, confirmed by olorinmaia on 2026-12-15. | olorinmaia |
| D9 | MET, one question | MET, one question | `aDeadPumpCanBeRemoved` exists for both. After a failed deactivation the user taps "Discard Pod"; the pod is not removed by itself. Dash: `removePod()` and a 0 U/h stop. Omnipod 5: `removeDiscardedPod()` and `recordNoDelivery`. Question: is the tap enough for D9? | |

## A. Pump alerts, and T4

Step 1 is written for both drivers (parts 1-3, 2026-12-09): `OmnipodAlerts` and `OmnipodAlertKind` in
`:pump:omnipod:common`, one list of kinds for both. It passes the JVM tests and the scenario and screen tests compile,
and the emulator screen and scenario tests passed on 2026-12-09 (0.10, 0.11). It was tested on real pods of both kinds from 2026-12-11 to
2026-12-13 (R14). The status words were set on 2026-12-13: proposed by nl-ruud (a comment in olorinmaia/AndroidAPS#7),
and olorinmaia agrees. Both drivers have the same status in every row.

| Req | Status | What was seen | What is missing | Who |
|---|---|---|---|---|
| A1 | MET | Written: a pod fault, each alert slot the pod reports, a suspended pod, a dose command not confirmed and a pod time that could not be set raise through `Alerts`. A profile write, time change or resume that fails and leaves the pod stopped queues one more status read, so "delivery suspended" rings at once and not at the next read of the loop (`OmnipodAlerts.suspendedNotRaised`; found on the emulator 2026-12-09, where Omnipod 5 did not ring it). Omnipod 5 also judges its alerts at the end of each dose command and after a silence, so a resume or a silenced slot ends its alert at once; Dash already did this on each answer of the pod (found on the emulator the same day: "delivery suspended" stayed after a resume). The cards (`checkPodFault`, `notifyUncertain`, the suspended card) and the Dash `showErrorDialog` are deleted. | Seen on real pods: the slot alerts on both kinds (R14), a fault on Dash ("Pod Expired" at 80 hours, 2026-12-12), and a fault on Omnipod 5 (firmware 7.5.1, fault 0x31, 2026-12-16): "Pod Error" rang in the second the pod answered with its alarm status, the alarm screen showed the reference of that answer (19-00972-04744-049), a 0 U/h record was stored for the stopped delivery, and no other alert came with it ("Profile not set in the pump" did not ring). After an app update with the faulted pod still paired, "Pod Error" rang again from the stored pod state. Seen on the emulator only, and accepted from it: a dose command not confirmed, and a pod time that could not be set. Not seen on a real Omnipod 5 pod: the two alerts of 79 hours and the pod end at 80 hours, because the fault came 7 hours before them (a test build made it, see row 0.14). MET for both drivers, confirmed by olorinmaia on 2026-12-16. | nl-ruud |
| A2 | MET | Written: no sound and no level from the driver. The sound preferences of both drivers are deleted. | Nothing. On real pods of both kinds (R14) each alert gave one chime from the core and a card, and the driver made no sound. | nl-ruud |
| A3 | MET | Written: a `DosingEffect` for each kind (`OmnipodAlertKind.effect`), see "Step 1: alert kinds". | Nothing. On real pods of both kinds low reservoir and the pod change reminder came as cards, not as an alarm screen (R14). The kinds are checked on the JVM (T4). | nl-ruud |
| A4 | MET | Written: each status read raises what the pod reports, also the first after a start. The time each alert started is stored (`DashStringNonPreferenceKey.AlertsRaisedAt`), so after a restart the same occurrence is raised again and a silence holds. `alarmSynced` is deleted. Dash on a real pod, 2026-12-11 (firmware 4.10.0, olorinmaia): the app was stopped by force while "Low Reservoir" was active and not silenced. After the start the alert was raised again before the first status read, with its chime, and its card showed the time from before the restart. Omnipod 5 on a real pod, 2026-12-13 (firmware 9.0.3, nl-ruud): the app was stopped by force twice while the pod change reminder was active and not silenced, and low reservoir had just been silenced on the pod. Each time the reminder was raised again before the first status read (8 seconds before it, both times), with one chime and no alarm screen, and low reservoir did not come back. Dash on a real pod, 2026-12-17 (firmware 4.10.0, nl-ruud): the app was stopped and started while "Pod Expired" was active and its alarm was silenced. After the start the fault was raised again from the stored pod state, as a card with no sound and no alarm screen, and no second note was written (nightscout/AndroidAPS#5753, see "Found outside the Omnipod drivers"). | Nothing on a real pod. A pod alert can be silenced in AAPS only: "Silence for 5/15/30 min" on the notification, a swipe, or Mute on the watch. The pod knows nothing of that, so a restart during such a silence can happen. On real pods only a silence on the pod was tested. The silence in AAPS over a restart is covered by unit tests on both sides: `OmnipodAlertsTest.aRestartRaisesTheSameOccurrenceAgain`, and in `AlertsImplTest` "a silence survives a restart and holds for the same occurrence". | nl-ruud |
| A5 | MET | Written: the action of a slot alert silences only its own slots (`CommandSilenceAlerts(alertTypes)`). A fault has no action: the pod has stopped for good. Screen test on the emulator: `AbstractOmnipodUiTest.aPodAlertIsSilencedOnThePodFromItsCard`. Question 6 on real pods: a pod silences only the slot it is asked for, on Dash (R14, 2026-12-11) and on Omnipod 5 (R14, 2026-12-13). | Nothing. Question 6 is answered on real pods of both kinds. | nl-ruud |
| A6 | MET | Written: a slot alert ends when the pod drops the slot, "delivery suspended" when the pod runs again, "not confirmed" when a status read settles the command, "time difference" when the time is set. `onStop` resolves all; a removed or discarded pod resolves all of the pod. Seen on the emulator (0.10), for both drivers: a slot silenced from its card ends its alert at once, without one more status read, and "delivery suspended" ends at once after a resume. | Seen on real pods: a silenced slot ended at once (both kinds), and "Discard Pod" ended all alerts of the pod (Dash). On a real Omnipod 5 pod with a fault (2026-12-16): the expiry reminder of the user ended when the fault came, "Pod Error" ended when the pod answered the deactivation, and no alert of the pod was left after "Discard Pod". Seen on the emulator only, and accepted from it as for A1: the end of "delivery suspended" and of "time difference". MET for both drivers, confirmed by olorinmaia on 2026-12-16. | nl-ruud |
| A7 | MET | Written: `OmnipodAlertKind`, one kind per title (5 fault groups, 6 slot kinds, 3 kinds of the driver). | Nothing. On real pods of both kinds (R14) each alert had its own title and card, stayed while the pod reported it and ended when the pod dropped it. | nl-ruud |
| A8 | MET | Written: `OmnipodDashAlertCatalogue` and `O5AlertCatalogue`, each bound with `@IntoSet`. | Nothing. On real pods of both kinds (R14) each alert had its own title and card, stayed while the pod reported it and ended when the pod dropped it. | nl-ruud |
| A9 | MET | Written: faults and the driver's kinds are conditions until their cause ends; slots are conditions while the pod reports them. | Nothing. On real pods of both kinds (R14) each alert had its own title and card, stayed while the pod reported it and ended when the pod dropped it. | nl-ruud |
| A10 | MET | Written: titles and texts are `TextRef`s. A fault has the words of the user's own device (`DashPodFaultTexts`, `O5PodFaultTexts`). | Nothing. Seen in the language of the user on real pods. Two new titles ("Pod change reminder", and "Pod will stop soon: change it now", seen on 2026-12-17) are still English on a Dutch phone until Crowdin has their translation; that is not a fault of the code. | nl-ruud |
| T4 | MET | Written: `OmnipodAlertKindTest`: every fault code and every slot has a kind, the fault groups have theirs, a kind that affects dosing is protected. | Nothing. Passes on the JVM. | nl-ruud |

## Step 1: alert kinds (decided 2026-12-08)

This is the plan for step 1. Parts 1 (the shared kinds and raiser), 2 (Dash) and 3 (Omnipod 5) are written, but
not tested on a real pod yet. It follows the answers to questions 1-7 below, with the changes
to answers 4 and 7 made on 2026-12-08 (written there). Question 6 was checked on a real Dash pod on 2026-12-11
(R14); a real Omnipod 5 pod is not checked yet.

**Where.** One enum, `OmnipodAlertKind`, in `:pump:omnipod:common`, with the source `omnipod` (ids such as
`omnipod.occlusion`). Dash and Omnipod 5 use the same kinds: they read the same `AlertType` slots and `AlarmType`
faults. Eros does not use them and does not change.

**Catalogue.** `:pump:omnipod:common` has no DI module, and `O5PumpPlugin` does not implement `OmnipodDash`. So each
driver binds a small catalogue of its own with the same kinds: Dash in its bindings with `inUse()` true while
`OmnipodDash` is the active pump, Omnipod 5 with `inUse()` true while `O5PumpPlugin` is. Only one pump is active, so
the kinds are never shown twice. The ids are the same, so the user's choice for a kind stays when they move from Dash
to Omnipod 5. No new core interface is needed. Two catalogues with the same ids work with the core as it is:
`AlertsImpl` uses `associateBy` on the id, and `AlertKindsSettings` uses `distinctBy` on the id (olorinmaia,
2026-12-08).

### Pod faults: the pod has stopped for good

Source: `AlarmType`, grouped by `pdmFaultCategory`. All are a CONDITION, raised while the status shows the fault and
resolved when the pod is deactivated or discarded. All are `NOW`, so protected. There is no silence action: a pod in
fault alarms until it is deactivated.

The alert of a fault is in the words of the user's own device (decided 2026-12-09): each driver gives the title and
text of each fault group (`PodFaultTexts`), the Dash PDM words for Dash and the Omnipod 5 app words for Omnipod 5.
They differ, for example "Occlusion Detected" and "Blockage detected". The user then sees the names they know, and the
words Insulet support uses. The text ends with the PDM Ref code. The overview row "PDM Notification" uses the same
strings. An occlusion has the same text as the other faults: the device's "Check your BG" is left out, because AAPS
reads the CGM all the time (decided 2026-12-09). The other change from the device: AAPS never sets any pod alert to
auto-off (every `AlertConfiguration` that Dash and Omnipod 5 send has `autoOff = false`), so the faults
`ALARM_ALERT0` to `ALARM_ALERT7` are not expected, and the PDM text for them ("not communicated in the last 4 hours")
is not the cause under AAPS. Their title keeps only the device's name ("Pod stopped (Auto-Off)"). The table below
has the neutral title of each kind, for the alert settings, where one name must fit both drivers.

| Kind | Fault group | Title |
|---|---|---|
| `OCCLUSION` | `ALARM_OCCLUDED` | new: "Occlusion (blockage) detected" |
| `EMPTY_RESERVOIR` | `ALARM_EMPTY_RESERVOIR` | new: "Pod reservoir is empty" |
| `POD_EXPIRED` | `ALARM_PUMP_EXPIRED` | new: "Pod expired" |
| `POD_SHUT_OFF` | `ALARM_ALERT0` to `ALARM_ALERT7` (PDM group AUTO_OFF) | new: "Pod stopped: an alert was not answered" |
| `POD_ERROR` | all other codes | new: "Pod error" |

### Pod alerts: insulin still flows

Source: the `AlertType` slots in the status. A CONDITION while the status reports the slot, resolved when the slot
is gone. The action is `CommandSilenceAlerts` through the queue, for that slot only if question 6 allows it.

| Kind | Slot | Effect | Title |
|---|---|---|---|
| `LOW_RESERVOIR` | `LOW_RESERVOIR` (4) | SOON | "Low Reservoir" (exists) |
| `POD_EXPIRES` | `EXPIRATION` (7), only after the activation is complete | SOON | "Pod will expire soon" (exists) |
| `POD_SHUTS_OFF_SOON` | `EXPIRATION_IMMINENT` (2) | SOON | new: "Pod will stop soon: change it now" |
| `EXPIRY_REMINDER` | `USER_SET_EXPIRATION` (3) | ACTION | new: "Pod change reminder" |
| `AUTO_OFF_SOON` | `AUTO_OFF` (0) | SOON | "Shutdown is imminent" (exists) |
| `DELIVERY_SUSPENDED` | `SUSPEND_IN_PROGRESS` (5), `SUSPEND_ENDED` (6) | NOW | "Insulin delivery is suspended" (exists) |
| `UNKNOWN_POD_ALERT` | `MULTI_COMMAND` (1), `UNKNOWN` | NOW | "Unknown Alert" (exists) |

### Raised by the driver

| Kind | Effect | Lifetime | Title |
|---|---|---|---|
| `DELIVERY_NOT_CONFIRMED` | NOW | CONDITION | new: "Insulin delivery not confirmed". The text says which command. |
| `TIME_DIFFERENCE` | NOW | CONDITION | new: "Pod time is different from phone time" |

14 kinds: 9 `NOW`, 4 `SOON`, 1 `ACTION`.

### Rules agreed with the list

- **Kinds that should never be raised stay.** AAPS does not program the `AUTO_OFF` slot, so `AUTO_OFF_SOON` and
  `POD_SHUT_OFF` are not expected. They stay so that T4 covers every cause and a pod that reports one still rings.
  Each gets a comment that says why.
- **The pod change reminder is a CONDITION, not an EVENT.** The reminder stays in the pod until AAPS silences it. A9
  says that an alert that stays while the pump holds it is a CONDITION, and the driver resolves it when the pump
  drops it. An EVENT is for a message that only needs to be read.
- **Two expiry kinds, not one.** `EXPIRATION` means "plan a pod change", `EXPIRATION_IMMINENT` means "insulin stops
  soon". With one kind, a user who sets the first to Silent would also silence the second.
- **`POD_EXPIRES` only after the activation.** During the activation the `EXPIRATION` slot is not "pod will expire
  soon": both drivers first program it as the timer to finish the setup (5 minutes, lasting 55;
  `REPROGRAMMED_LUMP_OF_COAL_ALERT` in `OmnipodDashManagerImpl` and in `O5PodActivation`). So `POD_EXPIRES` is not
  raised before the activation is complete (olorinmaia, 2026-12-08).
- **Delivery suspended.** A pod does not suspend itself: delivery stops only on a command from AAPS or by a fault
  (the fault kinds). And no user can stop the delivery with these drivers: the suspend button of Dash in
  `DashOverviewViewModel` is always hidden (`visible = false`), and Omnipod 5 never makes a `CommandSuspendDelivery`
  (olorinmaia, 2026-12-08). So every suspend is a step of other work: Dash writes a basal profile as "suspend, then
  program the basal" (`suspendDeliveryIfActive`), and the Omnipod 5 time change does the same
  (`resumeOrHandleTimeChange`). If the second step fails, the pod stays suspended, and nobody wanted that.
  "Suspended" follows the delivery status the pod reports (`deliveryStatus`), not the driver's own flag.
  `DELIVERY_SUSPENDED` is raised:
  - when the pod is suspended and no profile write, time change or pod change is running. This covers a profile
    write or time change that stopped halfway, and a pod state written from outside (`reloadPodWrittenFromOutside`).
    It rings at once and does not wait for the pod's 20 minute timer;
  - when the pod reports `SUSPEND_ENDED` (each suspend command sets it with a 20 minute timer,
    `SuspendDeliveryCommand`) or `SUSPEND_IN_PROGRESS` (AAPS never programs this slot, so it is not expected). An
    alert the pod reports goes through `Alerts` (A1).

  No alert while a profile write, a time change or a pod change is running: AAPS knows it and the overview shows it.
  A suspend command whose answer was lost is
  `DELIVERY_NOT_CONFIRMED`, not this kind. If a suspend button is ever shown to the user, this rule must be looked at
  again: a stop the user chose would then ring at once. Not known yet: whether `SUSPEND_ENDED` beeps again after a
  silence while the pod is still suspended. Check it in the real-pod test of question 6.
- **No new alert during a deactivation** (decided 2026-12-09). While a `CommandDeactivatePod` waits in the queue or
  runs, the user is already changing the pod, so what the pod reports then is no news. Dash has done this since 2021:
  no fault card while a deactivation is in the queue (Andrei Vereha, `88b4830a0c`).
  - No new pod alert is raised then: no fault, no slot and no `DELIVERY_SUSPENDED`.
  - An alert that already rang before the deactivation stays until the pod is gone.
  - A fault that is first found during the deactivation does not ring, but the driver writes one announcement with
    the fault text and its ref, once per pod. The alert core writes the announcement only for an alert that rings,
    and this record tells why insulin stopped before the pod change. It also keeps a pattern of faults (for example
    repeated occlusions) visible, and the ref is needed to report a fault to Insulet.
  - Known limit: if the app stops during the deactivation, the same fault can get a second announcement after the
    restart. "Announced" is not stored.
- **Delivery not confirmed** replaces the cards `OMNIPOD_UNCERTAIN_SMB` and `OMNIPOD_TBR_ALERTS`, and the suspend and
  resume use of `FAILED_UPDATE_PROFILE`. It is resolved when the next status read settles the command (D7). If the
  command did not happen, the user is told what happened (D8). "Setting the basal profile might have failed" raises
  `CoreAlert.PROFILE_UPDATE_FAILED` and not an Omnipod kind.
- **Time difference** is raised only when the pod time is wrong and the update of the pod time failed
  (`PUMP_TIMEZONE_UPDATE_FAILED`). It is resolved when an update works. So a change of daylight saving time does not
  ring at night.
- **Omnipod 5: activation time exceeded.** A pod that was not set up in time stops without a fault code (no
  `alarmType`). It rings as `POD_ERROR`, "Pod Error", without a ref. A pod in alarm whose fault page (status page 2)
  cannot be read rings as `POD_ERROR` too, and becomes its own kind once the page is read.
- **Removed card id:** `FAILED_UPDATE_PROFILE` is no longer used after part 3 and is removed from `NotificationId`.
  `OMNIPOD_POD_FAULT`, `OMNIPOD_UNCERTAIN_SMB`, `OMNIPOD_POD_SUSPENDED` and `OMNIPOD_TBR_ALERTS` stay for Eros.
- **Plain cards stay cards:** `OMNIPOD_POD_NOT_ATTACHED` (no active pod) and `TIME_OR_TIMEZONE_CHANGE`.
- **Dash `showErrorDialog`.** The "bolus delivery status uncertain" call becomes `DELIVERY_NOT_CONFIRMED`. The two
  "temp basal out of sync" calls in `verifyPumpState` raise no alert: the driver already corrects the state, so they
  write an announcement for the history. They raise `DELIVERY_NOT_CONFIRMED` only when the correction fails. After
  this, `showErrorDialog` and its `runAlarm` are deleted.

### Differences from olorinmaia's draft

olorinmaia made a draft of the kinds at the same time. Its two questions (the pod alert slots are conditions; the
pod's suspend slots go through `Alerts`) are answered above as they proposed. Four points differed. olorinmaia
agreed with this list on all four on 2026-12-08, so they are closed. The table keeps the reasons.

| Point | olorinmaia's draft | This list | Reason |
|---|---|---|---|
| Expiry | One kind, "Pod will expire soon", for `EXPIRATION`, `EXPIRATION_IMMINENT` and `USER_SET_EXPIRATION` | Three kinds | A user who sets one kind to Silent to quiet their own reminder would also silence "insulin stops soon". It would also put two effects (`SOON` and `ACTION`) under one kind. |
| Unknown alert | `ACTION` | `NOW` | An unknown slot is not known to do no harm. Dana and Carelevo make an unknown code `NOW` until it is seen on a real pump. |
| Delivery not confirmed | Two kinds: bolus or SMB, and temp basal | One kind, also for a suspend or a resume that is not confirmed | Both splits meet A7, because all are `NOW`. The draft has no kind for a suspend or resume that is not confirmed (today under the id `FAILED_UPDATE_PROFILE`). These are not profile writes, so `CoreAlert.PROFILE_UPDATE_FAILED` does not fit them. Whichever split is chosen, they need a kind. |
| Time zone differs | Stays a plain card | `TIME_DIFFERENCE`, `NOW`, only after the update of the pod time failed | A wrong pod clock gives the basal at the wrong time of day. Raised only after a failed update, it does not ring at night when daylight saving time changes. |

The error dialog of Dash: the draft counts it under "delivery uncertain". This list does that for the bolus call
only. The two "temp basal out of sync" calls write an announcement, because the driver already corrects the state.

## K. Shared code

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| K1 | NOT MET | NOT MET | All Omnipod modules are Android libraries with `src/main` only. `android.bluetooth` is gone since both drivers moved to Bluetooth version 2. In the way: see "For the move to shared code" below. | MilosKozak |
| K2 | NOT MET | NOT MET | The plugins and their bindings are contributed to the app graph directly. There is no registration per platform. | MilosKozak |
| K3 | NOT MET | NOT MET | Follows from K1. | MilosKozak |

### For the move to shared code

Agreed on 2026-12-13: K1-K3 are not an exception. MilosKozak does the move after this branch is merged into `o5`;
olorinmaia and nl-ruud test each part on real pods. This note is what we know that the code does not say. The counts
are of 2026-12-13 and are files, not lines.

**The modules.** `:pump:omnipod:common` (182 files) holds the pod protocol, the Bluetooth link on `BleCentral`, the
pod state of Dash, the alerts and the shared screens. `:pump:omnipod:dash` (21) and `:pump:omnipod:omnipod5` (49) are
the two drivers. `:pump:omnipod:emulator` (6) depends on `:pump:omnipod:common` only, so a driver can depend on it
without a cycle. **`:pump:omnipod:eros` depends on `:pump:omnipod:common` too**, and on `:pump:rileylink`; it stays
Android only, is out of scope here, and nobody of us can test it.

**What is in the way.**

| What | common | Dash | Omnipod 5 | emulator | Note |
|---|---|---|---|---|---|
| `java.nio.ByteBuffer` | 41 | 0 | 2 | 2 | Most of the pod commands and answers are built and read with it. The largest part by files. |
| RxJava | 6 | 6 | 6 | 0 | The managers are `Observable` chains (`OmnipodDashManagerImpl`, `SharedBleManager`). The plugins mix them with coroutines (`rxCompletable`, `blockingAwait`). |
| JVM crypto | 5 | 0 | 6 | 1 | `javax.crypto`, `java.security`, Bouncy Castle. Shared: `EnDecrypt`, `KeyExchange`, `Milenage`, `SessionEstablisher`, `RandomByteGenerator`. Omnipod 5: `O5CertificateStore`, `O5KeyExchange`, `O5LTKExchanger`, `P256Codec`, `P256KeyGenerator`, `AndroidKeystoreAesCipher`. Emulator: `PodCrypto`. |
| Room | 0 | 4 | 4 | 0 | The history of each driver. It is what "Pod History" shows; a pod has no history of its own. |
| Gson | 3 | 1 | 3 | 0 | The stored pod state of both drivers, see below. |
| `java.time` | 3 | 3 | 3 | 0 | The pod clock and the expiry times. |
| Android Keystore, WebView | 0 | 0 | 1 each | 0 | Only Omnipod 5: the registration data is encrypted with a key of the Keystore (`AndroidKeystoreAesCipher`, used by `SecureO5RegistrationStorage`), and the credential import uses a WebView (`O5CredentialWebViewScreen`). |

**The link waits on threads.** The code above the radio calls `BleConnection` and `BleCharacteristicIO` from threads of
the driver and waits. The classes in `comm/central` fill these interfaces on `BleLink` with `runBlocking`
(`CentralBleConnection`, `LinkIO`). They can become suspend when the code above them does. The protocol was not
touched when the link moved, and it should not be touched in this move either.

**An update must keep the pod.** A user updates the app with a pod on the body. So the stored pod state must still
be read after the move, as it is:

- Dash: `DashStringNonPreferenceKey.PodState`, one Gson text. Omnipod 5: `O5StringNonPreferenceKey.PodState`, the
  same way (`PersistedO5PodStateManager`).
- `BasalProgram` has an alternate JSON name for its segments (`mutableSegmentsOrNull`), for pod states written by
  the Omnipod 5 beta builds. A new serializer must read both names.
- The registration data of Omnipod 5 never leaves the phone (`exportable = false`), and the pod state is useless
  without it.
- Both pod states are in a settings export since 2026-12-13, and an import loads them into a running driver
  (`reloadIfChangedOutside`). `PodStateReloadTest` and `O5PumpPluginTest` cover that.
- The history databases must keep their rows.

A test of an update is cheap: install the new build over the old one on a phone with a running pod, and read the
status. We did it at each step of this branch, and a pod of water costs nothing.

**What pins the behaviour.** `RealDashPodResponseTest` and the Omnipod 5 packet tests hold bytes of real pods (T1).
The scenario classes `DashScenarioTest` and `O5ScenarioTest` run each driver against the pod emulator through the
real queue; they take about 50 and 70 minutes on an emulator. The emulator has 14 marks `UNVERIFIED` (E2): what it
does there is a guess.

**Real pods.** Seen with this branch: Dash firmware 4.10.0 (RBV-SAW) and 11.7.0 (RBV-ATLAS), Omnipod 5 firmware
7.5.1, 9.0.3 and 9.0.4. A pod runs 80 hours and cannot be paired again, so each new pairing costs a pod. The R rows
say how each test was done, and the skill `pump-driver-v2` says which tests each kind of change needs.

**Left for later** on purpose, so not to be fixed as part of the move: see "Found in the Dash driver" and "Found
in the Omnipod 5 driver".

## E. Emulator (one emulator for both drivers)

| Req | Status | What was seen | Who |
|---|---|---|---|
| E1 | MET | `PodEmulatorPeripheral` is the `PumpEmulatorControl`, for both drivers since 2026-12-12. `shiftPumpClock`, `bolusOnPump` and `suspendOnPump` return false. `PodEmulator.raise` does occlusion, empty reservoir and low reservoir. | |
| E2 | PARTLY | 14 `UNVERIFIED` marks (15 before 2026-12-17, 14 before 2026-12-16, 16 before 2026-12-15). Some behaviour has a real-pod note with a date. 2026-12-09: the answers of the real Dash pod of the R rows were compared with the emulator. One difference was found and is noted in `PodEmulator.endBolus`: the emulator counts all 52 pulses of the first priming step, the real pod counted 46. 2026-12-15: each mark was compared with the logs of four real pods (Dash 4.10.0 and 11.7.0, Omnipod 5 9.0.4 and 7.5.1, 2026-12-08 to 2026-12-13; about 2450 commands and answers). Two marks are gone. The silence of alerts on Omnipod 5 is seen (R15, nl-ruud). The "AID setup" answers are seen on both Omnipod 5 pods and are not as the emulator: a real pod puts a value after the prefix (the text 0 for a set, the value that was set for a set with a get), the emulator sends only the prefix; the driver checks only the prefix. Three marks are settled in part, and the notes in the code say what differs: the fault answer of the Dash pod that stopped at its 80 hours has the same first 21 bytes as the emulator builds, and other values in the last three; the number of priming pulses counted does not follow the kind of pod (46 and 45 on Dash, 46 and 45 on Omnipod 5), and why fewer than 52 are counted is not known; a real pod starts a new row of pulses with each temp basal and drops the part of a pulse at its end (163 temp basals, each status answer fits), where the emulator keeps that part, so it gives a little more. No behaviour of the emulator was changed. 11 marks have no evidence in the logs: a blockage during a bolus, a second bolus or temp basal while one runs, a command after a deactivation, a status page other than 0 on Dash, the status pages 1 and 5 of Omnipod 5 (asked only with an active alert or after a fault), a session after a lost pairing key, an old session number, the step from which a pod advertises its ids, and the CRC rule of a Dash pod (the Omnipod 5 CRC is as the emulator builds it, on 153 answers). No log has a NAK of a real pod. 2026-12-16, a real Omnipod 5 pod (firmware 7.5.1) settled three marks for Omnipod 5. A status read for a page the pod does not have (0xff) got a NAK (`06 03 07 00 09`, illegal parameter) and the pod went on: as the emulator. A temp basal sent while another ran, with no cancel first (a test build), got no NAK: the pod stopped for good with fault 0x31 (`ALARM_ILLEGAL_PUMP_STATE`) and answered with its alarm status. The emulator had guessed a NAK and now stops with that fault. That pod answered its deactivation with its alarm status ("deactivated", the fault kept), and the emulator now does the same. Status page 1 was read with an active alert (T1). For a Dash pod the three stay marks, and the answer of a faulted Dash pod to a deactivation is a new mark. 2026-12-17, a real Dash pod (RBV-SAW, firmware 4.10.0, nl-ruud): a status read for page 0xff got the same NAK (`06 03 07 00 08`; the last byte is the pod status, and this pod held more than 50 U) and the pod went on, with its temp basal. That mark is gone for a Dash pod too. A temp basal sent while another runs was not tried on it, and must not be. | olorinmaia |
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
| S7 `aPumpPairedAgainKeepsWhatItRuns` | `@Ignore`: a pod is deactivated at its unpair, so the same pod is never paired again | the same | |
| S8 (3) | `@Ignore`: a pod has no buttons, no clock and no history | the same | |
| S9 `anOcclusionRaisesAnAlarm`, `anEmptyReservoirRaisesAnAlarm` | exist. The check is stricter now: the card must have a sound. Passed with it (0.11). | the same | nl-ruud |
| S9 `anOcclusionIsARingingAlert` | exists. The `@Ignore` is removed in step 1 (parts 2 and 3); passed on the emulator on 2026-12-09 (0.11) | the same | nl-ruud |
| S10 `appKilledDuringABolus` | exists | exists | |
| S11 | none | `aPairingWhoseKeyGivesNoSessionIsMadeAgain`, `aProfileWriteBetweenTheActivationStepsDoesNotReachThePod` | |

## U. Screens

| Req | Dash | Omnipod 5 | What was seen | Who |
|---|---|---|---|---|
| U1 | exists | exists | `OmnipodScreens.pair` goes through the activation wizard. | |
| U2 | PARTLY | PARTLY | The history screen is opened and shows the activation records. There is no Refresh step. A pod has no history to read: the Refresh is asked as an exception, see "Exceptions asked for a pod" and question 9. | |
| U3 | exists | exists | AAPS offers only the start: `aStoppedPodIsResumedFromTheScreens`. | |
| U4 | exists | exists | The low reservoir setting, checked on the emulator. | |
| U5 | exists | exists | Back on the history screen and on the settings screen. | |
| U6 | exists | exists | Deactivate with its confirm; discard in `aPodThatDoesNotAnswerIsDiscardedFromTheScreens`. | |

## T. JVM tests

| Req | Dash | Omnipod 5 | What was seen | What is missing | Who |
|---|---|---|---|---|---|
| T1 | MET | MET | Dash: about 18 command and response tests with real bytes. Omnipod 5: `SessionResponseCrcTest`, `SessionResponseValidationTest`, `O5AidSetupCommandsTest`. | The date and the firmware on each real packet. Only two comments in `PodEmulatorTest` have both. Dash, 2026-12-10: `RealDashPodResponseTest` parses 18 answers of a real Dash pod (firmware 4.10.0, taken on 2026-12-08, 2026-12-09 and 2026-12-10): the version answer, the answer to the pod id, 12 status answers from the activation to a suspended pod, the status before and after a test beep, and the status before and after the reservoir went below 50 U. The test beep moved the sequence number of the pod's last programming command (14 to 2), as an alert setting does; a status read does not move it. Below 50 U the pod gives the pulses that are left (904 pulses, 45.20 U) and its status changes to "running below the minimum volume"; with 55.20 U it still reported 1023 pulses. 2026-12-11, the same pod: 8 more answers, with an active alert: low reservoir, the same alert after its limit was programmed again, two alerts together, and the answer to each of three silences (a silence of one slot leaves the other alert, and each silence moves the sequence number). `SilenceAlertsCommandTest` has the three silence commands the pod took. 2026-12-12, the last hour of the same pod: the status with the two alerts of 79 hours (`EXPIRATION_IMMINENT` and `EXPIRATION`), and the answer of the pod after it stopped at 80 hours. The pod got a "stop delivery" for the temp basal three minutes after it stopped, did not run it, and answered with its alarm status: `ALARM_PUMP_EXPIRED`, alarm time 4800 minutes, delivery suspended, the two alerts still in the answer. The test also checks the reference AAPS showed on the alarm card (16-00980-17605-028). `StopDeliveryCommandTest` has the command. 2026-12-17, a second pod (RBV-SAW, firmware 4.10.0, Bluetooth 1.4.0, nl-ruud, on its fourth day): three more answers around a command the pod refuses. A test build that is not committed sent a status read for a page the pod does not have (0xff). The pod answered with a NAK (`06 03 07 00 08`: illegal parameter, no alarm, pod status "running above the minimum volume"), 160 ms after the command. The next status read, half a second later, shows the pod as before: the temp basal runs on, the pulse count is the same, and the refused command did not move the sequence number of the pod's last programming command. That status read had the sequence number 1, the same number as the NAK, and the pod took it. The driver recorded the command as refused (`CommandConfirmationDenied`, `success=false` in its history). MET for Dash, confirmed by olorinmaia on 2026-12-17: each kind of answer has a test with its date and firmware now. The older tests stay without a date and a firmware, because their source is not known; that is accepted, as for Omnipod 5. Omnipod 5, 2026-12-13: `RealO5PodResponseTest` parses 20 answers of two real pods (firmware 9.0.4 and 7.5.1): the version answer, the answer to the pod id, the whole activation, a temp basal cancelled and set, a bolus and its end, and the deactivation of a running pod. The pod ids are left out, because an Omnipod 5 pod id comes from the controller id of the phone; with them, the CRC and the sequence number of each whole answer were checked once on that date. Seen in the bytes: the pod asks for 52 priming pulses and counts 45 in its total, where the emulator counts 52 (E2). 2026-12-16, the pod with firmware 7.5.1: five more tests with six answers. They are the status with an active alert (`USER_SET_EXPIRATION`, the pod change reminder), status page 1 with that alert (raised at 4139 minutes), the NAK to a status read for a page the pod does not have, the status before fault 0x31 and the alarm status after it, and the answer of that pod to its deactivation. The test also checks the reference AAPS showed on the alarm screen (19-00972-04744-049). Omnipod 5 now has the three kinds of answer that were missing: one with an active alert, an alarm answer, and a NAK. The same day: `RealO5AidSetupAnswersTest` runs the eight "AID setup" commands of the driver against the eight answers of the two real pods (firmware 9.0.4 on 2026-12-12 and 7.5.1 on 2026-12-13, the same bytes from both). The pod answers a set that is read back with the value that was set, and a set that is not read back with the text 0. Not in a test with real bytes: the pairing messages, because they carry the keys of the pod. `SessionResponseCrcTest` and `SessionResponseValidationTest` use real traffic from a Trio installation and name no date and no firmware. MET for Omnipod 5, confirmed by olorinmaia on 2026-12-16, with these two accepted as they are: the pairing messages are an exception that is asked for (see "Exceptions asked for a pod"), and the two older tests stay without a date and a firmware, because each kind of answer now also has a test with both. | olorinmaia (Dash), nl-ruud (Omnipod 5) |
| T2 | MET | MET | Dash, 2026-12-11: the driver scans, bonds and connects through `BleCentral` and `BleLink` (`comm/central` in `:pump:omnipod:common`: `CentralBleDeviceManager`, `CentralPodScanner`, `DashCentralConnection`, `LinkIO`), behind the interfaces the driver had already (`BleDeviceManager`, `BleConnection`, `BleCharacteristicIO`), so the pod protocol is not touched. Its emulated pod is an `EmulatedPeripheral` (`PodEmulatorPeripheral`). The Dash classes on Android Bluetooth are deleted. What the code has to choose is taken from a real pod (firmware 4.10.0, 2026-12-08): both characteristics are written without response and send indications, and the pod advertises the old way. On the emulator, with no real pod: `DashScenarioTest` 25 passed and 0 failed, the restart pair passed. **On a real pod, 2026-12-11** (firmware 4.10.0, olorinmaia, app built from `0d2c2877f7`, installed over the old build on a pod that the old build had paired and run for three days): the pairing was kept, and the first status read worked. Passed: a 0.35 U bolus (7 pulses), a 1.00 U bolus stopped after 3 pulses (the pod reported 17 left), a temp basal set and cancelled, an alert setting (R11), a silence of an alert, the pod out of range for about five minutes and back, and the app restarted during a 1.00 U bolus (one bolus record, 20 pulses, the command confirmed after the restart). Out of range each connect ended after 10 seconds with Android status 147 and the driver tried again; when the queue gave up, `stopConnecting` ended the running connect. No write or read failed. Seen also: 2 of 14 connects in range failed at the first try with Android status 133 and worked at the next try; the old build had 1 such failure in about 80 connects that day. And a connect that started within 2 seconds after a disconnect took 4 and 5 seconds (seen twice); the other connects took 1 to 2 seconds. **The night and a new pod, 2026-12-12** (olorinmaia, app built from `76f87dc19d`): from midnight to the end of the old pod the driver made 40 connects; 3 failed at the first try with Android status 133 and worked at the next try, and no connect took more than 6 seconds. With the evening before that is 5 of 54. The pod stopped at 80 hours and the driver got its fault through the new link (see T1). **A new pairing** (a second pod, firmware 11.7.0, Bluetooth 1.6.0): the scan found two pods, the old one that still advertised and the new one, and took the new one; the connect took 1 second, and the activation went to the end in 87 seconds (priming, basal program, alerts, cannula). After it a status read, a 0.35 U bolus, a temp basal set, cancelled and set again were all confirmed by the pod. **Bonding:** with "Use bonding" turned on for the running pod (the second one, RBV-ATLAS), the driver asked Android for a bond before the connect. The pod refused it (the Android log has "Pairing Not Supported" from the pod), the driver logged the failed bond and connected, as the old code did, and the status read worked. So the bond request goes through `BleCentral`, but a bond that a pod accepts was not seen. **A deactivation out of range** (R13): the driver tried one connect, which ended after 10 seconds with Android status 147, and reported the command as failed. **R6, R8 and R10 with the new link** (the second pod, 2026-12-12, the phone driven over adb): a profile switch to 110 % for 10 minutes, and the switch back when it ended: each time a stop of the delivery, the basal program and the alert setting, all confirmed, and `isThisProfileSet` true after it. The time zone of the phone to Europe/London and back: each time a status read, a stop, the basal program and the alert setting, all confirmed, and "The time on the Pod has been updated"; the first within 4 seconds, the second 19 seconds after the change, because the driver does not start two time changes within a minute and the next minute check took it. The phone's Bluetooth off for 62 seconds with a status read waiting: each connect ended at once with `BLUETOOTH_OFF` and was tried again 10 seconds later (6 times); 5 seconds after Bluetooth came back the status read connected and ran, and the temp basal of the loop after it was confirmed. **Omnipod 5, 2026-12-12:** the driver scans, bonds and connects through `BleCentral` and `BleLink` too. Its radio is `O5CentralRadio`, behind the interface the driver had already (`O5Radio`): the scan takes the one new pod in range, the bond uses `CentralBleDeviceManager`, and the link is `O5CentralConnection`, which fills the hooks of the connection class of Dash (a larger MTU before the hello packet, the hello packet with the id of the controller, a session that signs). The pod protocol is not touched. Its emulated pod is the same `PodEmulatorPeripheral`. The old Bluetooth code of both pod drivers is deleted (`SharedBleConnection`, `BleCommCallbacks`, `LegacyBleDeviceManager`, `O5Connection`, the Omnipod 5 scanner) with the old radio of the emulator (`OmnipodEmulatorTransport`), and also `O5PairingCoordinator`, a second way to pair that nothing called. What the code has to choose is taken from real pods (firmware 9.0.3, 2026-12-11, and 9.0.4, 2026-12-12): CMD is written without response and sends indications, DATA is written without response and sends notifications, the MTU is 247, and the pod advertises the old way (the scan results of 2026-12-11 have `eventType=27`). On the emulator, with no real pod: `O5ScenarioTest` 27 passed and 0 failed (4 ignored, 3 skipped), the restart pair passed, `O5UiTest` 5 of 5, no test run again by the retry rule. After this change the Dash tests passed again on the emulator (`DashScenarioTest` 25 passed and 0 failed, the restart pair, `DashUiTest` 5 of 5), and the full unit test command of CI passed on Windows at `05a96f0568` (Eros 138 tests, common 236, Dash 218, emulator 37, Omnipod 5 452), except `NumberFormatParityTest` in `:core:data`, which fails on a PC set to Norwegian and has nothing to do with the pods. The iOS simulator tests were not run. After the merge of `dev41` (`98aff1f51d`): the same full unit test command passed again with the same counts and the same one known failure, and on the emulator `O5ScenarioTest` 27 passed and 0 failed, `DashScenarioTest` 25 passed and 0 failed, both restart pairs passed, `O5UiTest` and `DashUiTest` 5 of 5 each, no test run again by the retry rule. **On a real pod, 2026-12-12** (firmware 9.0.4, olorinmaia, app built from `078b834869`, installed over the old build on a pod that the old build had paired 1.5 hours before): the pairing was kept. The first connect came up in 1.5 seconds with an MTU of 247, and the status read worked. Passed: a 0.35 U bolus (7 pulses), a temp basal cancelled, set (0.55 U/h for 30 min) and cancelled, a profile switch to 110 % for 10 minutes and the switch back when it ended, an alert setting (R11), the app stopped by force during a 1.00 U bolus (one bolus record, 20 pulses; after the restart the driver refused the temp basal of the loop until the pod reported the bolus as done, as it is written to), the time zone to Europe/London and back (R8), and the phone's Bluetooth off for 51 seconds with a status read waiting (each connect ended at once with `BLUETOOTH_OFF` and was tried again 10 seconds later, 5 times; 8 seconds after Bluetooth came back the status read ran). A 2.00 U bolus stopped by the user after 10 pulses (R3): the pod reported 30 pulses left, and the bolus record was changed from 2.0 U to 0.5 U. The pod carried out of range with a status read waiting (R10): 11 connects ended after 10 seconds each with Android status 147 and the driver tried again; after 2 minutes the queue gave up and `stopConnecting` ended the running connect. Back in range, the next status read (the keep-alive check, 4 minutes later) connected and ran. In the first half hour 18 links came up, each with an MTU of 247, and no connect in range failed. With the old code the same pod had 1 failed connect in 8: the driver got the link of the connect before back, 5 seconds after a disconnect, and the pod dropped it. | Dash: the tests of the list are done; of the two small changes of 2026-12-12, the text of a failed connect is seen in the log of a real pod, and one more connect try for a deactivation was not seen on a real pod (it shows only on a pod that has stopped, and the second pod was deactivated on 2026-12-13 before it stopped; `OmnipodDashManagerImplDeactivationTest` covers it). The second pod ended with 73 of 74 links up after the tries; the one that failed was the deactivation out of range. First connects that fail: the first try failed in 5 of 54 connects in range (status 133) on the first pod; the old build had 1 in about 80. On the second pod it was 1 of 48 (see R for the two hardware types), so the many failures may come from the first pod in its last hours and not from the new link. The queue tries again for a normal command, so the connect itself is not changed. Only a deactivation of a pod that has stopped made one connect, because the queue does not connect to a pod that does not run. Changed on 2026-12-12 (olorinmaia and nl-ruud agreed): the deactivation tries the connect once more when it fails (`OmnipodDashManagerImplDeactivationTest`). The text of a failed connect: with the new link the user saw the Bluetooth failure as the code prints it, after the address of the pod; the old link showed the address only. Changed on 2026-12-12: the message has the address only again, and the failure is in the log (`DashCentralConnectionTest` checks the text). Seen in the log of a real pod on 2026-12-12 (app built from `3fe4940ba6`, the phone's Bluetooth off and a status read): the message was "Failed to connect:" and the address, twice, and the status read ran when Bluetooth came back. Not seen on the screen: the driver's text gets there only for a pod that does not run. Does any Dash pod accept a bond? Yes, an RBV-SAW pod (firmware 4.10.0, nl-ruud, 2026-12-13, see D10 under "The list changed on dev41"): with "Use bonding" on before the pairing, and when the user accepts Android's pairing dialog. With the bond, the status reads and the deactivation worked. Two things seen with it are in "Found in the Dash driver". Omnipod 5, on real pods, 2026-12-13 (olorinmaia, app built from `432057aa68`): a pod out of range removed in AAPS passed (see R13), and so did a normal deactivation. **A new pairing through the new link** passed on a second pod (firmware 7.5.1, Bluetooth 2.0.3, an older firmware than the two before): the scan ran 5 seconds and found one new pod, the link came up 4 seconds later with an MTU of 247, the first part of the activation (pairing and priming) took 67 seconds, and the second part (basal program, alerts, cannula) 11 seconds; the pod was running 90 seconds after the first command. The driver kept the link between the two parts ("disconnect ignored, pod activation is running"). The 0 U/h record of the pod before ended when the new pod ran. After it a status read, and a temp basal of the loop on a new link (connect 2.2 seconds, MTU 247), were confirmed by the pod. All planned real-pod tests for Omnipod 5 are passed with this, and olorinmaia confirmed T2 as MET on 2026-12-13. A longer run to count failed connects. | olorinmaia |
| T3 | MET | MET | `DashEmulatorLinkTest` and `O5EmulatorLinkTest` run the Bluetooth manager against the emulator. | Dash, 2026-12-13: `DashManagerEmulatorTest` runs the real manager, the real Bluetooth manager, the real link code and the real pod state against the emulated pod on the JVM: both parts of the activation, a bolus, a temp basal set and cancelled, delivery stopped and started again, and a deactivation. One test clock drives the pod and the timers of the manager, so the 62 seconds of priming take about 2 seconds. Dash: MET, confirmed by olorinmaia on 2026-12-13. Omnipod 5, 2026-12-14: `O5PluginEmulatorTest` runs the real plugin `O5PumpPlugin`, the real Bluetooth manager, the real link code and the real pod state against the emulated pod on the JVM: both parts of the activation, a bolus, a temp basal set and cancelled, and a deactivation. The queue, the history, PumpSync and the alerts of the core are mocks or records. `O5PodActivation` waited with plain `Thread.sleep` for the priming and the cannula (about 62 seconds). It now waits on the clock of the driver, `O5Clock`, which also times a running bolus. On the phone it is the same blocking wait as before. In the test a wait moves one test clock, and the emulated pod gives its pulses by the same clock, so the activation takes about 4 seconds. Omnipod 5: MET, confirmed by olorinmaia on 2026-12-14. | premnirmal (Omnipod 5) |
| T4 | MET | MET | `OmnipodAlertKindTest` passes on the JVM, see section A. | | nl-ruud |

## R. Real pod

Each change is tested on a real pod (not on a body) before it is called done.

The Omnipod 5 rows of 2026-12-11 were run by nl-ruud on one real pod filled with water, about 80 U, and not worn
(firmware 9.0.3, Bluetooth 6.0.2). The pod was past its use-by date. The app was the CI build of `1206f9e683` on a
Pixel 10a (Android 17). The phone was driven over adb, and each result was read from the AAPS log and from the pulse
count the pod reports. The loop was open, except for the closed loop minutes of R4.

The Omnipod 5 rows of 2026-12-12 were run by olorinmaia on one real pod filled with water and not worn (firmware 9.0.4,
Bluetooth 4.0.2), on a Galaxy Z Flip5 (Android 17), with the phone driven over adb. The pod was paired with the old
Bluetooth code (app built from `3fe4940ba6`), and the build with the new link (`078b834869`) was installed over it
1.5 hours later. What passed with the new link is in row T2.

The Dash rows of 2026-12-08 were run by olorinmaia on one real pod filled with water (firmware 4.10.0, Bluetooth
1.4.0), with the app built from `52c9ccf4ba` on a Galaxy Z Flip5 (Android 17). The phone was driven over adb, and
each result was read from the AAPS log and from the pulse count the pod reports.

The two Dash pods are two hardware types, read from the lids of the pods (olorinmaia, 2026-12-12):

- The first pod, used from 2026-12-08 until it stopped on 2026-12-12 (firmware 4.10.0, Bluetooth 1.4.0): FCC ID
  RBV-SAW, made on 2026-01-08.
- The second pod, paired on 2026-12-12 (firmware 11.7.0, Bluetooth 1.6.0): FCC ID RBV-ATLAS, made on 2026-04-14.

Which lid belongs to which pod is taken from the lot number. In hex, the lot number a pod reports ends with the last
two digits of the lot on its lid, and the digit two places before them is the month minus one. This is a pattern seen
on these two pods, not a documented format. What was seen on one type only:

- The refused bond (see T2) was on RBV-ATLAS. An RBV-SAW pod (another pod than the first one) accepted a bond on
  2026-12-13 (see D10).
- The pod that stopped at 80 hours (see "Found in the Dash driver") was RBV-SAW.
- First connects that failed with Android status 133: 5 of 54 on RBV-SAW, from the evening of 2026-12-11 to its end;
  1 of 48 on RBV-ATLAS, from its pairing to 12:05 the same day. The queue never gave up on a connect to the second
  pod, so its overview shows a connection quality of 47/47 (the 6 connects that failed while Bluetooth was off for
  R10 and the one with status 133 all worked at the next try).

| Req | Dash: date, firmware, who, result | Omnipod 5: date, firmware, who, result |
|---|---|---|
| R1 Pairing and a status read | 2026-12-08, 4.10.0, olorinmaia: passed. Activation from the wizard (priming took 52 s), then status reads. 2026-12-12, a second pod, 11.7.0, with the new Bluetooth link (app built from `76f87dc19d`): passed, see T2. | 2026-12-11, 9.0.3, nl-ruud: passed. Activation from the wizard (about 1.5 min) to the end, then status reads. |
| R2 A bolus of an odd amount | 2026-12-08, 4.10.0, olorinmaia: passed. 1.15 U was reported as given, and the pod counted 23 pulses. | 2026-12-11, 9.0.3, nl-ruud: passed. 1.15 U was reported as given and stored as 1.15 U, and the pod counted 23 pulses. The pod beeped twice at the start and once at the end. |
| R3 A bolus stopped by the user | 2026-12-08, 4.10.0, olorinmaia: passed. A 2.00 U bolus stopped at about 0.45 U on the screen: AAPS counted 0.50 U and the pod gave 10 pulses. The bolus record went from 2.0 U to 0.5 U. | 2026-12-11, 9.0.3, nl-ruud: passed. A 2.00 U bolus stopped at about 0.45 U on the screen: the pod gave 10 pulses, and the bolus record went from 2.0 U to 0.5 U. After the stop the pod still reported 30 bolus pulses left, while its delivery status had no bolus. The driver did not take it for a running bolus. |
| R4 A temp basal, its cancel, one replaced | 2026-12-08, 4.10.0, olorinmaia: passed. 0.55 U/h for 30 min started and cancelled from the dialog, both confirmed by the pod. The loop replaced a running temp basal by another: the driver cancels and then sets. | 2026-12-11, 9.0.3, nl-ruud: passed. The loop's temp basal was cancelled from the dialog. 0.55 U/h for 30 min was started from the dialog, both confirmed by the pod. The loop then replaced it by 0.0 U/h for 120 min: the driver cancels and then sets, both confirmed. After a temp basal the driver gives a basal correction bolus of 1 pulse; this is how the Omnipod 5 driver works. |
| R5 Extended bolus | a pod has none | a pod has none |
| R6 A profile switch, read back | 2026-12-08, 4.10.0, olorinmaia: passed. A switch to 110 %: the driver stopped the delivery, wrote the basal program and turned the "suspended" alert off, and the pod confirmed all three. A pod cannot be read back; `isThisProfileSet` was true after it. 2026-12-12, a second pod, 11.7.0, the new Bluetooth link: passed, see T2. | 2026-12-11, 9.0.3, nl-ruud: passed. A switch to 110 % for 60 min: the driver stopped the delivery, wrote the basal program and wrote the alert settings, and the pod confirmed all three. The profile switch was stored. |
| R7 History read, a bolus given on the pump | to decide: a pod has no history and no buttons | the same |
| R8 The pump clock | 2026-12-09, 4.10.0, olorinmaia: passed. A pod has no clock that can be read. The driver keeps the time zone it wrote to the pod and checks it when the time zone of the phone changes. The phone went from Europe/Oslo to Europe/London and back. Both times the driver stopped the delivery, wrote the basal program for the new time and turned the "suspended" alert off, all within three seconds, and the pod confirmed all three. The new time zone was stored only after the pod confirmed. The temp basal that ran at the second change ended with it, and AAPS recorded its end. 2026-12-12, a second pod, 11.7.0, the new Bluetooth link: passed, see T2. | 2026-12-12, 9.0.4, olorinmaia, the new Bluetooth link: passed. The time zone of the phone to Europe/London and back: each time a status read, a stop of the delivery, the basal program and the delivery running again, all confirmed, and "The time on the Pod has been updated"; the first in 5 seconds, the second in 4 |
| R9 Insulin stopped and started on the pump | to decide: a pod has no buttons. Seen on 2026-12-08: the Dash screens offer no stop of the delivery either. The pod is stopped only inside a profile write, and that was confirmed in R6. | the same |
| R10 The link lost and back | 2026-12-08, 4.10.0, olorinmaia: passed. The pod was carried out of range for about three minutes: five status reads got no answer (`ConnectException`). Back in range the status read worked again, and a 0.10 U bolus after it was given (2 pulses). 2026-12-12, a second pod, 11.7.0, the new Bluetooth link: the other way the list asks for since 2026-12-11, the phone's Bluetooth switched off and on, passed, see T2. | 2026-12-11, 9.0.3, nl-ruud: passed. The pod was put in a metal box (a switched-off microwave) for about six minutes. A status read from the screen tried to connect for about two minutes, then ended with "no connection possible". The pod state did not change. Back in range the status read connected in 2 s, and a 0.10 U bolus after it was given (2 pulses). |
| R11 One setting saved from the screens | 2026-12-08, 4.10.0, olorinmaia: passed. The low reservoir alert changed from 50 U to 49 U in the Dash settings: the command to the pod carried 49.0 U, and the pod confirmed it. | 2026-12-11, 9.0.3, nl-ruud: passed. The low reservoir alert changed from 20 U to 19 U in the Omnipod 5 settings, and the pod confirmed it. |
| R12 The app restarted during a bolus | 2026-12-08, 4.10.0, olorinmaia: passed. The app was stopped by force at 0.30 U of a 2.00 U bolus and started again. AAPS has one bolus record of 2.0 U, and the pod gave 40 pulses. | 2026-12-11, 9.0.3, nl-ruud: passed. The app was stopped by force at about 0.30 U of a 2.00 U bolus and started again 5 s later. The first status read showed the bolus still running. AAPS has one bolus record of 2.0 U, and the pod gave 40 pulses. |
| R13 A pod out of range, removed in AAPS | 2026-12-12, 4.10.0, olorinmaia: passed, with the app built from `76f87dc19d` (the new Bluetooth link), on a pod that had stopped by itself at 80 hours 24 minutes before. The pod was put out of range and "Deactivate Pod" was pressed: the driver tried to connect for 10 seconds, the command failed, and AAPS showed a message that it could not connect. "Discard Pod" then removed the pod: its alerts ended, the "Pod Expired" card went away, the pod state was cleared and the screen showed "No Active Pod". AAPS wrote no temp basal for the pod after that. **Weak points:** the pod had no temp basal running that could be counted by mistake, because it had stopped already. The message was technical; it is changed since (see T2). **Seen in the 24 minutes between the stop and the removal:** see "A pod that stopped" under "Found in the Dash driver". **A running pod, 2026-12-12 and 2026-12-13** (firmware 11.7.0, RBV-ATLAS, the merged build `98aff1f51d`, the phone driven over adb): the pod ran, with a temp basal of the loop, and was carried out of range. "Deactivate Pod" went into the queue, 11 connects ended after 10 seconds each with Android status 147, and after 2 minutes the queue gave up. The screen showed "Connection timed out" with "Cancel" and "Discard Pod". "Cancel" left the wizard, and the pod was still "Running" in AAPS. Back in range the pod went on for 1 hour 45 minutes more (see R14). Then "Deactivate Pod" again: the connect took 1.1 seconds, the pod answered the command with the status `DEACTIVATED` 2.4 seconds after the press, the wizard showed "Your Pod has been deactivated", and the screen had no pod after it. This is the first deactivation of a real pod through the new link. "Discard Pod" was not pressed on this pod. | 2026-12-13, 9.0.3, nl-ruud: passed, with the CI build of `1206f9e683` (before the new Bluetooth link, so it does not count for T2). The pod ran, about 58 hours old, and was put in a microwave that was switched off. A status read ended after 2 minutes with "timed out" and "no connection possible". "Deactivate Pod" went into the queue and ended the same way after 2 minutes; the wizard showed "Connection timed out" with "Discard Pod". No command reached the pod. "Discard Pod" removed the pod: the screen said that insulin delivery was not stopped because the pod was not deactivated, the screen showed "No Active Pod", and AAPS wrote its "no delivery" temp basal. **Also tried:** the settings were exported after the pod was out of range and before the deactivation, and imported again after "Discard Pod", to bring the pod back. That did not work: the Omnipod 5 pod state was not in the export. See "Found in the Omnipod 5 driver". **2026-12-13, 9.0.4, olorinmaia, the new Bluetooth link** (app built from `ca4fbacb6b`, the phone driven over adb): passed. The pod ran, 21.5 hours old, with a temp basal of the loop, and was carried out of range. A status read made 11 connects that ended after 10 seconds each with Android status 147, and gave up after 2 minutes. "Deactivate Pod" went into the queue and ended the same way: 11 failed connects, no command sent to the pod, and the wizard showed "Connection timed out" with "Cancel" and "Discard Pod". "Discard Pod" asked once more, then removed the pod: the wizard said that insulin delivery was not stopped because the pod was not deactivated, the screen showed "No Active Pod", and AAPS ended the temp basal of the loop and wrote its 0 U/h record for the pod. The new call that removes the bond ran and did nothing, because the phone had no bond with this pod (D10). **The pod brought back:** see "Found in the Omnipod 5 driver". **A normal deactivation, the same pod, 2026-12-13** (app built from `432057aa68`, the pod in range, 23 hours old): the connect took 1.4 seconds, the driver stopped all delivery, wrote its 0 U/h record, and the pod answered the deactivation with the status `DEACTIVATED` 3.3 seconds after the press. The wizard showed "Your Pod has been deactivated" and the screen "No Active Pod". This is the first deactivation of a real Omnipod 5 pod through the new link. **With Bluetooth off** the wizard does not open ("Bluetooth not enabled"), so "Discard Pod" cannot be reached that way; with Bluetooth switched off after the wizard was open, the deactivation failed after 2 minutes (12 connects that ended at once) and offered "Discard Pod". |
| R14 A pod alarm that does no harm rings in AAPS and is silenced on the pod. First test of step 1: low reservoir and the pod change reminder active together, one silenced (question 6). The AAPS side also has emulator screen tests (`AbstractOmnipodUiTest.aPodFaultOpensTheAlarmScreen`, `aPodAlertIsSilencedOnThePodFromItsCard`, passed on the emulator on 2026-12-09, see 0.10); they do not replace this test | 2026-12-11, 4.10.0, olorinmaia: passed, with the app built from `d2418bf664`. **One alert:** the pod reported `LOW_RESERVOIR` at 19.9 U with the limit at 20 U. AAPS raised "Low Reservoir" with its chime in the same second. "Silence on the pod" on its card sent a silence for that slot only; three seconds later the pod answered with no active alert and the alert ended in AAPS. **The same alert again:** the limit was set to 15 U, and the pod raised the alert again when the reservoir went below it, so a silenced alert comes back after it is programmed again. **Two alerts together (question 6):** the pod reported `USER_SET_EXPIRATION` and `LOW_RESERVOIR` in one status answer and AAPS showed two cards, each with its own button. The reminder was silenced first: the answer of the pod still had `LOW_RESERVOIR`, and so did its answer to a bolus command 4.5 minutes later. Then low reservoir was silenced, and the pod had no active alert. **Also seen:** a pod does not tell AAPS about an alert. AAPS learns of it at the next command or status read, here 4 to 8 minutes after the pod began to beep; when the loop sends no command the status is read about every 15 minutes. The time to connect to the pod makes a silence take about 3 seconds, and the card shows nothing in that time (see "Found outside the Omnipod drivers"). **Not tested:** an app restart while an alert is active (A4), and the sound of the phone (it was in Do Not Disturb). **2026-12-13, 11.7.0 (RBV-ATLAS), olorinmaia, the merged build `98aff1f51d`:** passed for one alert. The limit was set to 50 U and seven boluses of 20 U of water were given, all confirmed. The pod began to beep during the seventh. Its status at the end of that bolus had `LOW_RESERVOIR` with 48.35 U left, and AAPS raised "Low Reservoir" with its chime in the same second. "Silence on the pod" was pressed twice, 0.4 seconds apart: one command went into the queue, the pod answered with no active alert, and the alert ended in AAPS 1.6 seconds after the first press. The second press made no second command and no "action failed" (the fix of #5736, see "Found outside the Omnipod drivers"). The look of the button while the action ran was not read: the action was over before the screen could be read. | 2026-12-13, 9.0.3, nl-ruud: passed, with the CI build of `1206f9e683`. The pod was 56.5 hours old with 31.3 U left. **Two alerts together (question 6):** the pod change reminder was set to 15 hours (so it rang at 9:13) and the low reservoir limit to 40 U. The pod beeped for low reservoir within 2 minutes. A Refresh read `LOW_RESERVOIR`: AAPS showed the card "Low Reservoir" with one chime and no alarm screen, and the Omnipod 5 screen listed the alert. The reminder came 17 minutes later: the next read had `USER_SET_EXPIRATION` and `LOW_RESERVOIR`, and AAPS showed a second card with one chime. "Silence on the pod" on the low reservoir card sent a silence for that slot only: the pod answered with only `USER_SET_EXPIRATION` active, the low reservoir card went away at once (from the answer to the silence, with no status read in between), and the pod went on beeping every minute for the reminder. So an Omnipod 5 pod silences only the slot it is asked for. **App restart (A4):** see A4. **Then** the reminder was silenced from its card, the pod answered with no active alert, and both settings were put back (4 hours, 19 U). **Also seen:** both alerts beep the same rhythm on this pod (long, long, short, short, twice); the reminder repeats every minute. The pod also beeped once after each change of the alert settings, with no alert active after it (see "Found in the Omnipod 5 driver"). The button to silence is only on the card in AAPS; the Android notification has only "Silence for 5/15/30 min", which mutes the phone and not the pod. |
| R15 Which commands move the pod's last programming sequence: a silence of alerts, an alert setting, a test beep | 2026-12-09, 4.10.0, olorinmaia: an alert setting and a test beep both move it (the beep: 14 before, 2 after; `RealDashPodResponseTest`). A status read does not move it. 2026-12-11, the same pod: a silence of alerts moves it too, seen three times in R14 (14 before and 2 after twice, then 4 before and 8 after). So all three commands move it on a real Dash pod. Dash does not depend on the answer: it refuses these commands while a command waits (`observeNoActiveCommand`). | 2026-12-11, 9.0.3, nl-ruud: an alert setting moves it (the command with sequence 0, then a status with 0; at the activation 12 and 12), and a test beep moves it (2 and 2). 2026-12-13, the same pod (R14): a silence of alerts moves it too (4 before, 14 after, the sequence of the silence itself; then 8 after the second silence). No dose waited. So all three commands move it on a real Omnipod 5 pod. Before: send each of the three, then read the status: does its sequence number show the command? The emulator says yes for all three (`UNVERIFIED` for the silence in `PodEmulator.run`). The Omnipod 5 driver confirms a waiting temp basal by the delivery status as well (`O5DoseRecoveryTest`, decided by premnirmal on 2026-12-09). A small bolus has no such second proof: it ends before the next status read, so the sequence number is its only proof that the pod took it. So since 2026-12-10 the driver sends none of the three while a dose command waits (`doseWaits` in `O5PumpPlugin`): a silence and a test beep read the pod and settle the dose first, and the alert settings wait for a later status read. With that the driver does not depend on the answer. |

## C. CI

| Req | Status | What was seen | Who |
|---|---|---|---|
| C1 | MET | Both scenario classes get `@ShardD` from the base class, and both ran in the work list of CircleCI 42484 (`o5`, 2026-12-14): two parts and the restart pair of each ended with rc=0. The `part_seconds` lines are written (0.3). Confirmed as MET by olorinmaia on 2026-12-15. | olorinmaia |
| C2 | MET | The screen tests have no shard annotation, so they run in shard C. | |
| C3 | Both drivers above 80 % locally (Dash 82.09 %, Omnipod 5 82.11 %), Codecov on `o5` to confirm | `codecov.yml` has no target per module. Codecov, line coverage with the instrumented results, for `o5` at `4e740c2bcb` (read on 2026-12-15): `pump/omnipod/dash` 79.86 % (1674 of 2096 lines, 3 lines under 80 %), `pump/omnipod/omnipod5` 72.39 % (3079 of 4253 lines, about 324 lines under 80 %), `pump/omnipod/common` 78.87 %, `pump/omnipod/emulator` 86.11 %. Codecov has no numbers for this pull request (its CircleCI job fails, as for other pull requests from a fork), so the numbers of this branch come with its first run on `o5`. The branch adds tests to both drivers after that commit of `o5`. Where the lines of Omnipod 5 are missing: the credential screens and their storage (`O5CredentialListScreen`, `O5CredentialWebViewScreen`, `O5CredentialManualImportScreen`, `O5CredentialImportWebViewScreen`, `O5CertificateStoreScreen`, `SecureO5RegistrationStorage`; about 320 lines with nearly no test), three helpers with no test on `o5` (`LotDecode`, `PodTypeAwarePodScanner`, `PodAdvertisement`; 170 lines), and parts of `O5PumpPlugin` and `O5OverviewViewModel`. On this branch the three helpers are done: `PodTypeAwarePodScanner` is gone with Bluetooth version 2, `PodAdvertisement` is in `pump/omnipod/common` and has `PodAdvertisementTest`, and `LotDecode` is removed: it had no caller in the driver, and its product table was behind `LotDecode.swift` in OmnipodKit (2026-12-15, premnirmal). The credential classes that are not screens now have unit tests (`O5RegistrationDataTest`, `SecureO5RegistrationStorageTest`, and more cases in `O5CertificateStoreTest` and `O5CredentialImportViewModelTest`). With the unit tests only (Jacoco, without the instrumented results) they miss 15 of 424 lines: `SecureO5RegistrationStorage` 0 of 67, `O5RegistrationData` 3 of 104, `O5CredentialImportViewModel` 2 of 89, `O5CertificateStore` 10 of 164 (2026-12-15, premnirmal). Measured on this branch at `118649674d` (2026-12-15, olorinmaia): the Jacoco report of all modules (`jacocoAllDebugReport`) from the full unit gate and, on an emulator, both scenario classes, their restart runs and both screen test classes. The lines are counted as Codecov counts a Jacoco line (a line with branches is a hit only when each branch is covered), and only for source files that are in the repository (the Room code that the build generates is left out, as on Codecov): `pump/omnipod/dash` 82.09 % (1861 of 2267 lines), `pump/omnipod/omnipod5` 79.36 % (3353 of 4225 lines, 27 lines under 80 %), `pump/omnipod/common` 83.51 % (4852 of 5810 lines), `pump/omnipod/emulator` 87.27 % (665 of 762 lines). Codecov also drops blank lines and lines with only a brace, so its numbers can differ by about one point. The Codecov number comes with the next run on `o5`. Then `O5CredentialScreensTest` was added (12 tests on Robolectric of the certificate list screen and the manual import screen, each with its real view model), and the same measurement with the unit tests of `pump/omnipod/omnipod5` run again gives 82.11 % for Omnipod 5 (3469 of 4225 lines, 89 lines above 80 %). What Omnipod 5 still misses: the two credential screens with a web page (`O5CredentialWebViewScreen` 65 lines, `O5CredentialImportWebViewScreen` 49), the frame around the two tested screens (`O5CertificateStoreScreen`, 40 lines, it takes its view model from the graph), and `AndroidKeystoreAesCipher` (28 of 32 lines). For Dash: `OmnipodDashPumpPlugin` (79 %) and `DashOverviewViewModel` (73.5 %). | olorinmaia |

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

## Translations

A string that moves to another module gets a new name, and its translations do not follow it: they stay in the
`values-xx` files of the old module under the old name, until Crowdin is updated. Only the English file is changed
here. The English text did not change, so Crowdin's translation memory should offer the old translations, but a
translator still has to accept them. Until then:

- **Eros:** 30 strings that only Eros uses moved from Omnipod common to Eros and were renamed `omnipod_eros_*`
  (`ad10234f2a`). Eros users see them in English. Common had them in 31 languages.
- **Dash:** Dash now uses the overview labels of Omnipod common in place of its own copies: Bluetooth address,
  connection quality, delivery status and the firmware value. Dash had them in 31 languages, common has them in
  none yet, so Dash users see these 4 in English. "Insulin delivery is suspended" kept its name
  (`omnipod_common_alert_delivery_suspended`), so the Dash translations of it are still used until Crowdin removes
  them from Dash and has them in common.
- **Omnipod 5:** the strings that moved from common to Omnipod 5 were not in Crowdin yet, so nothing is lost.

## Seen on a pod simulator (2026-12-13)

nl-ruud ran a pod simulator on a Raspberry Pi, which the phone reaches over real Bluetooth, as Dash and as Omnipod 5.
All five fault groups were tried on both.
The app was built from `404b5c2909`, on the Pixel test phone. The simulator says it has firmware 4.10.0 and
Bluetooth 1.3.0, also as Omnipod 5 (a real Omnipod 5 pod has 9.x). This is not a real pod, so it does not count for
an R row. It shows that the driver, the alerts and the screens work over a real Bluetooth link, which the emulator
does not. Each fault was raised on its own new pod, read with a status read, and the pod was deactivated after it.

| Fault (code) | Dash: title | Dash: Ref | Omnipod 5: title | Omnipod 5: Ref |
|---|---|---|---|---|
| Occlusion (0x14) | "Occlusion Detected" | `17-00800-00351-020` | "Blockage detected" | none, as written |
| Empty reservoir (0x18) | "Empty Reservoir" | `14-00800-00351-024` | "Pod Out of Insulin" | none, as written |
| Pod expired (0x1c) | "Pod Expired" | `16-00800-00351-028` | "Pod Expired" | `16-00800-00351-028` |
| Auto-off (0x29) | "Pod stopped (Auto-Off)" | `15-00800-00351-041` | "Pod stopped (Shut-Off)" | none, as written |
| Pod error (0x10) | "Pod error" | `19-00800-00351-016` | "Pod Error" | `19-00800-00351-016` |

What was seen each time:

- The alarm screen opened by itself (CRITICAL), with the text "Insulin delivery stopped. Change Pod now." and the
  Ref where the driver gives one, and the buttons "Silence for" 15 min and 30 min. The card on the overview and the
  Android notification had the same text. The Dash screen showed the pod status ALARM, the fault code and the PDM
  text.
- In every Ref the fault group (the first two digits) and the fault code (the last three) are right.
- The alert ended at once when the pod was deactivated (A6).
- The titles and texts are in English on a phone set to Dutch: they are new strings that Crowdin has not
  translated yet (A10).

What the simulator does that a real pod would not: the reservoir part of each Ref is `51` ("more than 50 U"), also
for an empty reservoir, because the simulator reports a full reservoir in its alarm status. A fault without a Ref
(a code that AAPS does not know) was not tried: the simulator sends only known codes. Unit tests cover it
(`OmnipodAlertsTest.aFaultWithoutAPdmCategoryIsAPodError`). The alerts that leave the insulin running were not
tried on the simulator; most of them are seen on real pods (R14, A5).

Two findings came out of this test. They are in "Found outside the Omnipod drivers": a pod fault leaves no record
when "Create announcements from errors" is off, and "Profile not set in the pump" stays after the pod is gone. The
driver part of the second is fixed in olorinmaia/AndroidAPS#11.

### The pod end of Omnipod 5 on a simulator (2026-12-16)

olorinmaia, with an ESP32 pod simulator (loudestnoise/ESP32-DiabetesDevice-Simulator; it also says firmware 4.10.0
and Bluetooth 1.3.0), a Galaxy Z Flip5 on Android 17 and the app built from `79e26eb2f9`. A real
Omnipod 5 pod has not shown its last hour yet (see A1), so this is what there is for the AAPS side of it. It is not
a real-pod result.

The simulator does not raise an alert or stop by itself when its age is set. The age, the two alert slots and the
fault were each set by hand on its console, and a status read from the Omnipod 5 screen followed each one.

| Set on the simulator | What the pod answered | What AAPS did |
|---|---|---|
| age 79 hours 1 minute, the slots `EXPIRATION_IMMINENT` and `EXPIRATION` | a status with both alerts | raised "Pod will expire soon" and "Pod will stop soon: change it now" in the same second, and read status page 1. The Omnipod 5 screen showed "Pod Hard End" as critical with the time left, and offered "Silence Alerts" |
| age 80 hours 1 minute, fault 0x1c | its alarm status: `ALARM_PUMP_EXPIRED` at 4801 minutes, delivery suspended, both alerts still in the answer | raised "Pod Expired" and ended the two alerts of 79 hours in the same second. The alarm screen opened with "Insulin delivery stopped. Change Pod now." and the Ref `16-00880-00451-028`. A 0 U/h record was stored for the stopped delivery. The screen showed the pod status ALARM |
| "Deactivate Pod" in AAPS | a default status of a new pod | the wizard ended with "Your Pod has been deactivated", with no "Discard Pod". "Pod Expired" ended in the same second, and no alert of the pod was left |

What the simulator does that a real pod did not: it answers the deactivation of a pod with a fault with a default
status in which each count is 0 and the pod status is "uninitialized". The real pod of 2026-12-16 answered with its
alarm status (0.14). So this test does not run the fix of 0.14: on the simulator the deactivation of a pod with a
fault worked before the fix too, as on 2026-12-13. The sound of the phone was not tested (Do Not Disturb).

## Found in the Dash driver

Things seen on a real pod that are not a requirement of the list. Decided on 2026-12-12 (olorinmaia and nl-ruud):
what came with this branch, or is small and safe, is fixed here. What is the same in `master` and needs a pod end to
test is **left for later** on purpose, so the branch stays about the acceptance. It should or could be fixed later,
each in a change of its own.

The second pod (RBV-ATLAS, paired on 2026-12-12) was not kept until it stopped by itself. It was deactivated on
2026-12-13, 18 hours old, to test a deactivation of a running pod (see R13) and to go on with Omnipod 5. So these
are not seen on a real pod, because only a pod that has stopped can show them: the second connect try of a
deactivation (it has unit tests), the text of a failed connect on the screen, the two expiry alerts and "Pod
Expired" on firmware 11.7.0, and what "Dismiss" does on the card of a pod fault.

- **A pod that stopped** (seen 2026-12-12, firmware 4.10.0, RBV-SAW: the pod stopped by itself at 80 hours, and was removed
  24 minutes later). What worked: the pod raised its two last alerts at 79 hours, and AAPS showed "Pod will expire
  soon" and "Pod will stop soon: change it now" 11 minutes later, at the next connect. The pod stopped at 80 hours.
  Three minutes later the loop sent a command; the pod answered with its fault, and AAPS raised "Pod Expired -
  Insulin delivery stopped", ended the two alerts and set the loop to "suspended by the pump". Three things that
  are not good, all with code that is the same in `master`:
    - **A second alarm, "Profile not set in the pump".** `isThisProfileSet` answers no when the pod is suspended,
      and a pod that stopped is suspended. So every 5 minutes the keep-alive check sends "set profile", the driver
      refuses it ("Pod is in an incorrect state"), and the queue raises `CoreAlert.PROFILE_UPDATE_FAILED`. The
      user gets an alarm about a profile on a pod that can do nothing any more. **Fixed on 2026-12-13, for Dash (and
      the same line in Omnipod 5, see below):** `isThisProfileSet` answers yes when the pod has a fault or is deactivated (`isPodKaput`: `ALARM`
      or `DEACTIVATED`, on Omnipod 5 also an activation that timed out), as the code does for a pod that is not
      activated, so no write is tried and the alarm does not come. `DEACTIVATED` is there because a deactivation
      whose answer was lost leaves the pod deactivated and suspended (olorinmaia). A pod that is suspended without
      a fault (a profile write that stopped half way) still answers no, because there the write is needed. Tests:
      `OmnipodDashPumpPluginStateTest` and `O5PumpPluginTest`. Seen on the pod simulator as Omnipod 5 on 2026-12-13
      (app built from `1216dc5e58`, the first version, with `PodStatus.ALARM`): after a pod error, the keep-alive at 5
      and at 10 minutes only read the status, no profile write was tried, and "Profile not set in the pump" did not
      come. That test showed nothing about the fix, because Omnipod 5 did not have this problem: its
      `deliverySuspended` is set by AAPS itself (when the user stops the delivery, or a basal write stops half way),
      not by a fault of the pod. A pod with a fault leaves it false, so `isThisProfileSet` compares the basal program,
      finds it the same, and answers yes. Seen on the simulator on 2026-12-13 with the fix turned off: after a pod
      error the pod reported `ALARM` and delivery suspended, and the next two keep-alives only read the status. So before the fix the alarm came with Dash only (a real pod and the simulator). The line stays in
      Omnipod 5: it does no harm, and it covers a pod that is deactivated or whose activation timed out. A
      deactivated pod (`isPodKaput`) is covered by the unit tests only. It is close to
      question 11 ("One cause, two alarms"): the same alarm, but another cause. Seen again on 2026-12-13 on the pod
      simulator with Dash (raised at 17:18 and 17:28), and there the alarm stayed after the pod was gone: see "Found
      outside the Omnipod drivers". **Seen on a real pod on 2026-12-17** (RBV-SAW, firmware 4.10.0, nl-ruud, app
      built from `b8187099f5`): the pod stopped at 80 hours (`ALARM_PUMP_EXPIRED` at 4800 minutes). In the three
      keep-alives in the 12 minutes after "Pod Expired" no profile write was tried, and "Profile not set in the
      pump" did not come.
    - **The card "No Active Pod"** came one minute after the fault, while the pod was still paired and had to be
      deactivated (`statusChecker` posts it when the pod does not run). Seen again on 2026-12-17: it came 8 minutes
      after "Pod Expired" (the check runs every 15 minutes) and stayed next to the fault card until the
      deactivation. **Left for later.**
    - **A deactivation made one connect.** The command queue does not connect to a pod that does not run, so the
      connect of the deactivation was the only one, and when it failed the user had to press again. A pod that
      has stopped beeps until it is deactivated. **Changed on 2026-12-12:** the deactivation tries the connect
      once more when it fails (`OmnipodDashManagerImplDeactivationTest`). A running pod is not touched: the queue
      connects to it first, with its own tries. Not seen on a real pod yet: on 2026-12-17 the first connect of the
      deactivation of a stopped pod (RBV-SAW, firmware 4.10.0) worked, the pod took the deactivation, the command
      was confirmed, and "Pod Expired" ended with it.
- **Two error lines after each activation** ("HistoryId not found to for updating from state", "No active command
  to update"), at the first status read. The old build logged the same two lines on 2026-12-08, so the new
  Bluetooth link did not bring them. The same two lines came after each status read with no open command, so the
  loop wrote them every 5 minutes. The same in `master`. **Changed on 2026-12-17 (nl-ruud):** a status read
  (`getPodStatus`) and the temp basal cancel after an "out of sync" (`cancelTempBasalThePodRuns`) update the history
  record and the open command only when a command is open (`whenCommandOpen`). With no open command the two steps
  only logged and returned, so nothing else changes. After a programming command the steps run as before, and a
  missing command is still an error line. Two tests in `OmnipodDashUnconfirmedCommandTest` (row 0.15). **Seen on a
  real pod on 2026-12-17** (RBV-SAW, firmware 4.10.0, nl-ruud): with the build of the change (`4c2cb23a6d`), from
  12:12 to 12:37, 24 status reads and 18 command confirmations, all success, and none of the two lines. The same
  with the merged build `b8187099f5` in the checks later that day.
- **"Play test beep" was reported as done when the pod did not confirm it** (seen 2026-12-17, RBV-SAW, firmware
  4.10.0, nl-ruud, in the NAK test of T1). The pod refused the command. The driver recorded that
  (`CommandConfirmationDenied`, the history record says failed), but the queue got "success", so the screen showed
  no error. Every other Dash command already ends as failed while its command is not confirmed (row 0.9); this one
  was left out. **Changed on 2026-12-17:** `playTestBeep` has the same check (`failWhenNotConfirmed`), and the
  screen then shows its "Failed to play test beep" dialog. Two tests in `OmnipodDashUnconfirmedCommandTest`. A beep
  that the pod refuses is not seen on a real pod: a pod refuses a beep only for a test build. A normal beep on a
  real pod, 2026-12-17 (`b8187099f5`): heard, confirmed by the pod, and the queue result was success, so the check
  does not change a normal beep.
- **A command that the pod refuses with its alarm status is reported as done** (seen 2026-12-17, RBV-SAW, firmware
  4.10.0, nl-ruud). The pod had stopped at 80 hours. Four minutes later the user dismissed the notification "Pod will
  stop soon", and AAPS sent `ACKNOWLEDGE_ALERTS`. The pod answered with its alarm status. The driver marked the
  command `CommandConfirmationDenied` at once, but the queue result was `success: true, enacted: true`.
  `failWhenNotConfirmed` fails only while the command is still open (`activeCommand`), and a command that is denied
  at once is not open any more. A NAK is different: the command stays open until a status read, so the check fails
  it (step 11a in olorinmaia/AndroidAPS#13). Here it has no effect, because the pod had stopped. Not checked: what a
  dose command gets when a pod with a fault refuses it this way. **To check, left for later.**
- **A command can be confirmed twice after a restart** (seen 2026-12-17, RBV-SAW, firmware 4.10.0, nl-ruud, the
  build of the change in row 0.15 installed over the app). `updateActiveCommand` clears the open command in memory,
  but does not store the pod state. When AAPS stops soon after, `onStart` reads the stored command and opens it
  again, and the first status read confirms it a second time. No record was there twice, because the records are
  synced by their pump id. This is the safety net for a crash: when AAPS stops after the pod took a command and
  before AAPS handled the confirmation, the command is not lost. Storing the state in `updateActiveCommand` would
  remove the second confirmation, but also this safety net. **No change, on purpose.**
- **After a deactivation the loop writes "Pump is running"** (seen 2026-12-17, RBV-SAW, firmware 4.10.0, nl-ruud).
  The pod had stopped, and the loop was "suspended by the pump". One second after the deactivation the loop changed
  the running mode to running. There is no pod, so no insulin is given; only the history is different. Not checked
  whether `master` does the same. **Left for later.**
- **The driver waits 10 seconds for a bond, Android waits 30** (seen 2026-12-13, RBV-SAW, firmware 4.10.0, "Use
  bonding" on). At each connect without a bond the driver asks Android for one, waits at most 10 seconds
  (`CentralBleDeviceManager`, `BOND_TIMEOUT`), and then connects anyway. Android shows its pairing dialog and keeps
  the request open. At the first activation nobody looked at the dialog in time: the driver logged a timeout after 10
  seconds and went on with the pairing. When the user accepts after 10 seconds, the bond still comes, but the driver
  does not wait for it. The same in `master`: the old code asked for the bond and slept 10 seconds
  (`LegacyBleDeviceManager`). Bonding is off unless the user turns it on. **Left for later.**
- **A failed bond took the link down during priming** (seen 2026-12-13, same pod). The bond request that the driver
  had stopped waiting for was still open in Android. 30 seconds after it started, Android gave up
  (`SMP_RSP_TIMEOUT`) and ended the whole link, in the middle of the priming. The driver connected again and the
  priming ended well. The same can happen during any command that runs at that moment, also a bolus. It happens
  only when bonding is on and the phone has no bond with the pod. The pod also refused the first bond that the user
  accepted (`SMP_ENC_FAIL`), and accepted the next one, a few seconds later. The same in `master`: the old code
  did not end the bond request either. **Left for later.**
- **The 0 U/h record of "Discard Pod" after an import** (seen 2026-12-13, same pod, loop open). "Discard Pod" writes a
  0 U/h record for the time of a whole pod. The pod was brought back with a settings import. At the first status
  read after it (5 minutes after the discard) the driver ended that record by itself (`verifyPumpState`: AAPS had a
  temp basal, the pod had none) and wrote "temp basal out of sync" in the history. No temp basal of the loop was
  needed for it. From the discard to that status read, AAPS counted no basal while the pod gave it. That is the
  case where the pod gives its basal program. When the pod runs a temp basal, `verifyPumpState` left the record
  until that temp basal was over (read in the code; the same thing was seen on Omnipod 5, see below). **Changed
  on 2026-12-13:** the record is ended in that case too, and the temp basal on the pod is then cancelled, as the
  driver already does when AAPS has no record of it. A pod that is stopped or does not run keeps the record, and so
  does a temp basal the driver itself set with the type of a pump suspend. Unit tests in
  `OmnipodDashUnconfirmedCommandTest`. **Seen on a real pod on 2026-12-14** (RBV-SAW, firmware 4.10.0, nl-ruud,
  app built from `4828844486`, bonding off, loop open): a temp basal of 0.50 U/h for 2 hours ran on the pod. The pod
  was put out of range, the settings were exported after the last contact with the pod, "Deactivate Pod" failed
  with a connection time-out, and "Discard Pod" ended the temp basal record and wrote the 0 U/h record. Back in
  range, the settings were imported (with "Replace the pump settings too") and Refresh was pressed. At that status
  read the pod reported the temp basal; the driver ended the 0 U/h record at that moment (it had lasted 3
  minutes), sent "temp basal out of sync" once, and cancelled the temp basal on the pod, which the pod confirmed
  (`BASAL_ACTIVE`). No temp basal record was added. AAPS counts basal again from that status read; for the 3
  minutes from the discard to it AAPS counted no basal while the pod gave 0.50 U/h, about 0.025 U. Right after the
  cancel the driver gave a basal correction of 0.05 U: the pod had given one pulse since the temp basal started
  and 0.083 U was expected, and the driver gives one pulse when that difference is between 0.025 U and 0.1 U
  (`needsBasalCorrection`). That is the existing drift correction, not part of this fix.

## Found in the Omnipod 5 driver

Things seen on a real Omnipod 5 pod (firmware 9.0.3) that are not a requirement of the list.

- **A settings export did not hold the pod state** (found 2026-12-13, in R13). A settings export holds only the keys
  that a plugin lists in `ownPreferences`. Dash lists `DashStringNonPreferenceKey.entries`; `O5PumpPlugin` did not
  list `O5StringNonPreferenceKey.entries`. So the export logged `Not exportable key: AAPS.Omnipod5.pod_state`,
  although the key is marked exportable. For a user: a restore on a new phone, or after a new install, loses the
  running Omnipod 5 pod. **Fixed** in olorinmaia/AndroidAPS#8, with a test. **Seen on a real pod on 2026-12-13**
  (firmware 9.0.4, olorinmaia, app built from `ca4fbacb6b`): the settings were exported while the pod was out of
  range, so no command could change the pod after the export. The export no longer logged the pod state as left
  out; the registration data stayed out. Then "Discard Pod" (R13). With the pod back in range the export was
  imported with "Also replace pump settings" on: the confirm screen said 2 settings would change, the driver
  logged that the pod state was written from outside and loaded it again, and 20 seconds later a status read
  connected in 1.1 seconds and the pod answered. A temp basal of the loop (0.4 U/h) and a 0.35 U bolus after it
  were given (7 pulses). So a discarded pod came back on the same phone. Not tested: another phone, or a new
  install, where the registration data is missing. To think about: an old export gives an old pod state (a pod
  deactivated since, an old sequence number), as on Dash today.
- **The 0 U/h record of "Discard Pod" stayed after an import** (found 2026-12-13, firmware 9.0.4, olorinmaia, in the
  test above). "Discard Pod" writes a 0 U/h record for the time of a whole pod. After the import the status read
  worked, and the pod reported a temp basal, but AAPS still had the 0 U/h record. It ended 3.5 minutes after the
  import, when the loop set a new temp basal. With no loop it would have stayed, and AAPS would have counted no
  basal while the pod gave it. The status read of Omnipod 5 only wrote a temp basal that the pod runs and AAPS does
  not have; it did not end a record that the pod does not run. **Fixed on 2026-12-13:** the status read ends a "no
  delivery" record while the pod delivers, and the record of a temp basal while the pod gives its basal program
  (`endTempBasalRecordThePodDoesNotRun`). It leaves the record of a pod that is stopped or does not run, of a pod
  the driver itself stopped, and of a temp basal the driver set with the type of a pump suspend; and it does
  nothing while a dose command waits for its answer. Unit tests in `O5PumpPluginTest`. **Seen on the same real pod
  on 2026-12-13** (app built from `432057aa68`): export, "Discard Pod", import. The first status read after the
  import logged that AAPS had a record the pod does not run, ended the 0 U/h record, and wrote the rest of the temp
  basal the pod ran (102 minutes of a 0 U/h temp basal of the loop). In this test no status read came by itself in
  the 2 minutes after the import, so the record stayed until a Refresh from the screen; a status read right after
  the pod state is loaded again would close that gap. **After the two fixes (this one and the one for Dash), on the
  emulator** (API 31, 2026-12-13, app built from `10ef7bd815`): `DashScenarioTest` 25 passed and 0 failed,
  `O5ScenarioTest` 27 passed and 0 failed (each 4 ignored, 3 skipped), both restart pairs passed, `DashUiTest` and
  `O5UiTest` 5 of 5 each. No scenario brings a pod back with an import, so the scenarios show only that the fixes
  broke nothing; the new code itself is covered by the unit tests and by the real pod. One screen test was run again
  by the retry rule, the same one as in the run after the bond change: `O5UiTest.pumpScreens_pairUseAndUnpair` failed
  15 seconds after its start with a `StaleObjectException` of uiautomator and passed at the second try. It did that
  in both runs since 2026-12-13 and in neither of the two runs of 2026-12-12. It comes from the order of the test
  classes, not from a change in the drivers: in the two runs with the retry `DashUiTest` ran right before `O5UiTest`
  on the same emulator, and in the runs of 2026-12-12 it did not. Run alone on the same build, `O5UiTest` passed 5
  of 5 with no retry (2026-12-13). What `DashUiTest` leaves behind for it is not found yet. **After the three
  fixes from the open Dash issues** (app built from `abe586cbfc`, 2026-12-13, with `O5UiTest` before `DashUiTest`
  this time): `DashScenarioTest` 25 passed and 0 failed, `O5ScenarioTest` 27 passed and 0 failed (each 4 ignored, 3
  skipped), both restart pairs passed, `O5UiTest` and `DashUiTest` 5 of 5 each, and no test was run again by the
  retry rule. So the retry needs `DashUiTest` right before `O5UiTest`, but that order does not always give it: a
  third run with `DashUiTest` first, the same day, passed both classes 5 of 5 with no retry. The retry rule logged
  only "StaleObjectException: null" with no place; a local change that prints where a failed try broke was ready
  for that run, and had nothing to print. **After the second merge of `dev41`** (app built from `b6c78ab9ec`,
  2026-12-14, `DashUiTest` before `O5UiTest`): `DashScenarioTest` 29 passed, `O5ScenarioTest` 31 passed, both restart
  pairs passed, `DashUiTest` 5 of 5. `O5UiTest` failed 1 of 5: `pumpScreens_pairUseAndUnpair` failed at both tries
  with the same `StaleObjectException`, now with a place: `ScreenDriver.click` in `openVia`, on a "Next" tap of the
  wizard (`OmnipodScreens.pair`, the first try after "Initialize Pod" was done, the second try on "Initialize Pod").
  The stale retries of `click` did not help, so the screen changed again and again. During the test the app's
  notification 4711 was posted again about twice a second; whether that is the cause is not known. After the merge of
  #5754 and fork PR #12 (`cdb8351d8d`, same day) the two screen classes ran again on a new emulator in the same order:
  both 5 of 5, no retry.
- **The pod beeps once when it gets new alert settings** (seen 2026-12-13). After each change of the reminder hours
  or the low reservoir limit the pod beeped one series, and the next status read had no active alert. AAPS shows
  nothing, as it should. Not known whether a Dash pod does the same.
- **A temp basal sent while another runs stops the pod for good** (seen 2026-12-16, firmware 7.5.1, olorinmaia). A
  test build sent a temp basal with no cancel first, to get a NAK for T1. The pod did not refuse the command: it
  answered with its alarm status, fault 0x31 (`ALARM_ILLEGAL_PUMP_STATE`), 7 hours before its two last alerts. The
  driver is not changed by this. `setTempBasalAbsolute` cancels first when the last status of the pod says that a temp
  basal runs, and the pod took each temp basal of the normal build. Not known whether a Dash pod does the same. Do
  not try it on a pod that is still needed.
- **The deactivation of a pod with a fault ended in an error** (same pod). The pod answered the deactivation with its
  alarm status, which said "deactivated". The driver reported "Error deactivating", and the wizard showed the fault
  with only "Cancel" and "Discard Pod". Fixed, see 0.14.
- **The text after "Discard Pod" is wrong for a pod that a fault stopped** (same pod). It says that the insulin
  delivery was not suspended because the pod was not deactivated. This pod had stopped by its fault, and it had
  answered "deactivated". Not changed. With 0.14 the deactivation of such a pod ends well, so the user does not come
  to "Discard Pod".
- **"No Active Pod" came while the pod with the fault was still paired** (same pod). The card is posted when the pod
  does not run, one minute after the app start, and a pod with a fault does not run. "Pod Error" rang at the same
  time, so the user was told the cause. Not changed.

## Found outside the Omnipod drivers

Things we came across while working on Omnipod that do not touch the Omnipod drivers. They are not fixed in this
branch, so the branch stays about Omnipod. Each needs its own change.

- **Stale comments on a failed profile write** (found 2026-12-09). Since `26c2f92513` the command queue raises a
  failed profile write as the alert `CoreAlert.PROFILE_UPDATE_FAILED`
  (`CommandQueueImplementation.onProfileChanged`). Comments in other pump drivers still say that the card
  `FAILED_UPDATE_PROFILE` is "posted centrally": `ComboV2Plugin`, `AbstractDanaRPlugin`, `DanaRSPlugin`,
  `DiaconnG8Plugin`, `InsightPlugin` (3 places), `MedtrumPlugin`, `CarelevoPumpPlugin` and
  `CarelevoBasalProfileUpdateCoordinator`. Step 1 part 3 removes the id `FAILED_UPDATE_PROFILE` from
  `NotificationId`, so these comments now name an id that does not exist. Only comments; no code is wrong. The Eros
  and Dash comments are fixed in this branch.
- **The card of a pump alert shows nothing while its action runs** (found 2026-12-11, in R14 on a real Dash pod).
  The button of the card ("Silence on the pod") starts the action with `Alerts.act`, and the card stays as it was
  until the pump has answered. A pod needs about 3 seconds for that, because the driver connects first. In that
  time the button can be pressed again. The second press starts the action once more; the command queue refuses a
  second custom command of the same kind while the first is in the queue (`CommandQueue.customCommand`), and
  `AlertsImpl.act` then reports "action failed", although the first press worked and the alert ends a moment
  later. Seen once: two presses 0.7 seconds apart, the second action came back as failed, and the pod silenced
  the alert. With one press there was one action and no error. For the same reason the button of a second alert
  is refused while the silence of the first one is in the queue. This is the shared alert code of dev41
  (`AlertsImpl`, `NotificationBottomSheet`, `AlertScreen`), so it is the same for every pump whose alert has an
  action. A fix is in nightscout/AndroidAPS#5736 (opened 2026-12-12, against `dev41`): the button is off and shows
  a ring while the action runs, and a second press does nothing. Seen on the phone with a real pod. It is merged
  into `dev41` and so into this branch; on 2026-12-13 two presses 0.4 seconds apart on a real Dash pod made one
  command and no error (see R14).
- **"Dismiss" on the card of a pod fault brings the card back** (found 2026-12-12, with "Pod Expired" on a real
  Dash pod). The card of a protected alert has a "Dismiss" button. When the card is removed, `AlertsImpl` shows it
  again at once, without sound ("Protected alert card removed while active, shown again silenced"). The log has
  three removals in five seconds; it does not say if they were the button or a swipe, so this needs one more look
  before it is reported. If it is the button, it says something the card does not do. Shared alert code of dev41,
  the same for every pump.
- **A pump fault leaves no record when "Create announcements from errors" is off** (found 2026-12-13, on the pod
  simulator). `AlertsImpl.announce` writes an announcement for each pump alert, with the text of the card, so for a
  pod fault with its Ref (seen in the care portal: "Occlusion Detected / Insulin delivery stopped. / Change Pod now.
  / Ref: 17-00800-00351-020"). But it does this only when `BooleanKey.NsClientCreateAnnouncementsFromErrors` is on
  (decided in the core on 2026-11-24: the setting is for every alert). With the setting off, none of five pod faults
  was written, and after the deactivation the fault is only in the log. In `master` Dash wrote
  `pumpSync.insertAnnouncement` for every fault, with the name of the code only (for example `ALARM_OCCLUDED`), and
  `PumpSyncImplementation.insertAnnouncement` does not look at the setting. So for a user with the setting off this is
  a loss against `master`. olorinmaia and nl-ruud agreed on 2026-12-13 that a pump fault must always leave a record,
  because it is critical information, but that a user who turned the setting off does not want an announcement: on
  an AAPSClient with "Notifications from announcements" on, an announcement chimes. The fix is in the core, for
  every pump driver: nightscout/AndroidAPS#5753 (merged into `dev41` on 2026-12-13, seen on a real pod on 2026-12-17,
  see below):
    - For a CRITICAL pump alert, `AlertsImpl.announce` always writes one therapy event with the text of the card and
      the Ref: an ANNOUNCEMENT when the setting is on (as now), a NOTE when it is off. A note is in the care portal
      and in Nightscout, but chimes on no follower. WARNING and INFO alerts (reminders, a low reservoir) stay behind
      the setting, as they are.
    - Once per fault: a restart raises the same occurrence again (A4). The record is written with
      `insertTherapyEventIfNewWithTimestamp` at `raisedAt`, which is stored, so the same fault is not written twice
      as long as the type is the same. For a setting that changed between the two raises (then the type differs),
      `announce` also looks for an ANNOUNCEMENT or a NOTE with the same text at that time. Both have a test in
      `AlertsImplTest`.
  **Seen on a real pod on 2026-12-17** (Dash, RBV-SAW, firmware 4.10.0, nl-ruud, app built from `b8187099f5`,
  "Create announcements from errors" off): when the pod stopped at 80 hours, AAPS wrote one NOTE in the care portal
  with the text of the card and the Ref, and no ANNOUNCEMENT. After a restart of AAPS while the fault was still
  active, no second note was written.
  A line in the Pod History was looked at and dropped: a record there is a command (`OmnipodCommandType`) with no
  field for a text, so it would need a new command type, a Room migration in two databases and two history
  screens, it would cover only the pods, and it would not be in Nightscout.
- **"Profile not set in the pump" stays after the pod is gone, and after a switch to another pump** (found
  2026-12-13, on the pod simulator). A pod with a fault is suspended, so `isThisProfileSet` answers no, the keep-alive
  check sends "set profile", the driver refuses it ("Pod is in an incorrect state"), and the queue raises
  `CoreAlert.PROFILE_UPDATE_FAILED` (see "Found in the Dash driver"). That alert is a CONDITION of the core and ends
  only when a profile write works (`CommandQueueImplementation.postProfileWriteResult`). Removing the pod ends the
  alerts of the pod, not this one. Seen: raised at 17:18 with a faulted Dash pod; after the last faulted pod was
  deactivated (18:29) the user switched to the virtual pump. The virtual pump always says its profile is set, so no
  write came, and the alarm rang again after each silence (18:34, 19:04, and its alarm screen three times at 19:05),
  still with the text "Pod is in an incorrect state". At 19:06 the pump was switched to Omnipod 5. A new pod
  activated at 19:11 did not end it either: the driver sets the basal itself while it activates the pod, not through
  the queue, so no profile write "worked". It ended only at 19:14, when the user made a profile switch to 100 % and
  the queue wrote it ("Basal profile in pump updated"). A user who changes the pod and does not start a new one at
  once, or goes to another pump, keeps getting a CRITICAL alarm about a profile. Two parts to the fix:
    - **In the drivers:** `isThisProfileSet` answers yes for a pod that has a fault or is deactivated
      (`isPodKaput`), so the alarm is not raised for it. In olorinmaia/AndroidAPS#11. Only Dash had the problem:
      Omnipod 5 answered yes already, see "Found in the Dash driver".
    - **In the core:** nightscout/AndroidAPS#5754 (against `dev41`, opened 2026-12-13). `PumpSync.connectNewPump`
      ends the alert, as it already ends what the old pump ran. Drivers call it for a new pump, pod or patch, and the
      configuration calls it on a pump switch, so it covers the cases the drivers cannot: a new pod that got its
      basal while it was activated, and a switch to another pump. The new pump gets its profile when it is set up;
      if that write fails, the alert comes again. Ending it in `KeepAliveRunner` when `isThisProfileSet` says yes was
      looked at and dropped: most drivers answer yes while they are not connected yet, so after an app restart that
      would end a real failure before the pump was asked. Seen on a phone on 2026-12-13 (the pod simulator as Dash, a
      test build of #5754 on this branch with the driver fix turned off): the alarm came after a pod error, stayed
      after the pod was deactivated, and was gone at once after the switch to the virtual pump; the next keep-alive
      did not raise it again.
- **Equil and Carelevo user entries show the source "Unknown"** (found 2026-12-11, while fixing the same fault for
  Dash and Omnipod 5 in olorinmaia/AndroidAPS#6). `PumpType.EQUIL` has `source = Source.EQuil` and
  `PumpType.CAREMEDI_CARELEVO` has `source = Source.Carelevo`, but `PumpType.Source.toUeSource()`
  (`PumpTypeExtension.kt` in `:implementation`) has no line for either, so both end in `else -> Sources.Unknown`. The
  user entries that go through `PumpSyncImplementation` (for example a site change) then show "Unknown". `Sources.Equil`
  and `Sources.Carelevo` already exist, with their database values. Fix: two lines in `toUeSource()`, and these two
  pumps in `PumpTypeSourceTest` (added in #6). Only what is shown is wrong; the records have the right pump type and
  serial.

## The list changed on dev41 (2026-12-11)

`PUMP_DRIVER_ACCEPTANCE.md` on `dev41` got new parts in `61a62a68dc`, after a real Diaconn G8 stayed connected after
its unpair. This branch has them since `dev41` was merged into it on 2026-12-12 (`e31052cb29`, `dev41` at
`19d3883b62`). The same merge brought three things that touch what is tested here: the Bluetooth central ends every
open link when Bluetooth is switched off (`6b9f799e7c`), the queue disconnects a pump that is unpaired while the queue
keeps its link (`4d1a86749a`), and the button of an alert shows that its action runs (#5736). The real-pod tests
before the merge ran without them. The list says the other drivers "are checked against them when they move next",
and both pod drivers moved now. Not checked yet for either pod driver, except R10, and D10 for Dash (checked on a
real pod on 2026-12-13, passed):

- **D1 and D2, the link:** `onStop` closes the link, and only the queue opens and closes it. To check for Dash: the
  driver ignores the queue's `disconnect` between the two parts of an activation ("disconnect ignored, pod
  activation is running", seen on 2026-12-12). That is inside the pairing, where the list lets the wizard talk to
  the pump. Seen on real pods on 2026-12-12, the merged build: the active pump was switched from Omnipod 5 to Dash,
  and the driver that stopped closed its link at once ("Disconnecting OMNIPOD_5 closeGatt=true"). The Dash pod had
  run by itself for about 8 hours while Omnipod 5 was the active pump. Its pairing was kept: the first status read
  connected in 2.3 seconds, and a 0.35 U bolus after it was given (7 pulses). The switch back on 2026-12-13: the
  Omnipod 5 pod had run by itself for 2 hours 20 minutes, its pairing was kept, and the first status read connected
  in 0.9 seconds.
- **D10 Unpairing:** no link and no bond after an unpair, and a new pairing first removes an old bond. Read in the
  code on 2026-12-12, not run: a deactivation removes the bond before it drops the pod, in both drivers, when
  bonding is on. "Discard Pod" did not: `removePod` (Dash) and `removeDiscardedPod` (Omnipod 5) reset the pod state
  and never called `removeBond`, so a bond with a discarded pod would stay on the phone. Changed on 2026-12-13:
  both remove the bond before they reset the pod state (Dash does it in `removePod` for a deactivation too, so it is
  in one place), and `CentralBleDeviceManager.removeBond` removes a bond the phone has also when the user turned
  bonding off after it was made. Tests: `OmnipodDashPumpPluginStateTest`, `OmnipodDashManagerImplDeactivationTest`,
  `O5PumpPluginTest`, `CentralBleDeviceManagerTest`. After the change the unit tests of the four Omnipod modules and
  of the app passed (common 238, Dash 220, Omnipod 5 453, Eros 138, app 161), and on the emulator (API 31, 2026-12-13)
  `DashScenarioTest` 25 passed and 0 failed, `O5ScenarioTest` 27 passed and 0 failed (each 4 ignored, 3 skipped), both
  restart pairs passed, and `DashUiTest` and `O5UiTest` 5 of 5 each. One screen test was run again by the retry rule:
  `O5UiTest.pumpScreens_pairUseAndUnpair` failed 15 seconds after its start with a `StaleObjectException` of
  uiautomator, before the pairing, and passed at the second try. The emulated phone has no bond, so these tests run
  the new calls but remove nothing. Both drivers close the link when they stop (`closeLink`). A new pod has a new address, so a new pairing
  has no old bond of its own to remove. **On a real pod, 2026-12-13** (RBV-SAW, firmware 4.10.0, nl-ruud, app
  built from `404b5c2909`, Android 17): "Use bonding" was on before the pairing, and the pod accepted a bond during
  the activation (`Bonding with pod resulted Ok`, Android lists the pod as bonded). Two status reads with the bond
  worked. Then the pod was put out of range, the settings were exported, the deactivation failed ("Connection
  timeout") and the user tapped "Discard Pod": the bond was gone at once, and the pod was not in Android's Bluetooth
  list any more. The settings import brought the pod back as active. At the next connect the driver asked for a bond
  again, the user accepted it, and the status read worked. Then a normal deactivation with the pod in range: the pod
  was deactivated, the bond was gone, and the pod was not in Android's Bluetooth list. So both ways remove the bond
  on a real pod.
- **R10 both ways:** out of range, and the phone's Bluetooth off and on. Dash: both passed (2026-12-08 and
  2026-12-12). Omnipod 5: both passed (2026-12-11 and 2026-12-12). In each of those tests Bluetooth went off while no link
  was up. Bluetooth off during an open link, Omnipod 5, 2026-12-12, the merged build (`98aff1f51d`): passed.
  Bluetooth went off 1.2 seconds after a status read, while the link was still up; the central ended the link at once
  ("Bluetooth was switched off"), the connection reported it as lost and the pod state went to disconnected. With
  Bluetooth on again, the next status read connected in 1 second, and a 0.35 U bolus after it was given (7 pulses).
  Dash, the same test on the same day (firmware 11.7.0, RBV-ATLAS): passed. Bluetooth went off 2.3 seconds after
  a status read, the link ended at once in the same way, and with Bluetooth on again the next status read connected
  in 1.9 seconds.
- **A new R15:** the same pump unpaired while a temp basal runs, and paired again. A pod cannot be paired again
  after it is deactivated or discarded, so this is to decide, as R7 and R9. **The R15 of this file is another
  thing** (which commands move the pod's sequence number). It gets another name after nl-ruud's open pull request
  for that row is in, so the two changes do not collide.

## Open issues of Omnipod Dash (2026-12-13)

MilosKozak asked to resolve the open Omnipod issues with this work. The 14 open issues with the label `omnipod dash`
in nightscout/AndroidAPS, and #5566, were read against this branch on 2026-12-13. Each fix was also checked for
Omnipod 5, which has the same code in many places.

| Issue | What | In this branch |
|---|---|---|
| #5661 | A bolus that was not given is reported as delivered, and a late confirmed bolus as failed | Fixed (rows 0.7 and D8). Omnipod 5 had one of the two and is fixed too; both scenario classes have `aBolusWhoseAnswerIsLostIsReportedAsGiven` and `aBolusStartThatIsLostAfterABolusIsReportedAsNotGiven`. |
| #5566 | The overview keeps the reservoir of the old pod after a deactivation | Fixed for Dash: the reset of the pod state sends the event that its values changed. Fixed for Omnipod 5 too, where also a phone with no pod showed "over 50 U"; it is 0 U now. Unit tests. Not seen on a real pod yet. |
| #5219 | The first link to a new pod has an empty service list (a OnePlus 15, Android 16) | Fixed in the connection class of both drivers: such a link is closed and the connect is made once more. Unit tests in `DashCentralConnectionTest`. Not tested on such a phone. The central would be a better place for it, for every driver. |
| #5182 | A crash in `BasalProgram.getSegments()`, and no retry when the link drops during the session setup | The crash is fixed (the list can no longer be null). The session setup is not changed; the reporter is asked to test again on 4.1. |
| #3471 | A pod connects and then stops answering, on Android 15 and 16 | Not known. The old Bluetooth code that these reports are about is gone for Dash. #4305, #4307, #4522, #4527, #4621 and #4851 were closed as duplicates of it, and the reporters are asked to test again on 4.1. |
| #3914 | "Found too many pods for activation" | Not known. The scan of this branch writes each device it found to the log, with its signal strength, so a log from 4.1 will show the two devices. The reporters are asked for it. |
| #3282, #1358, #5400, #792 | Wishes: silence low reservoir during a bolus, a bolus past the reservoir estimate, a back button in the activation, alerts silenced by themselves | Not changed. Of #792, the notes for pod alerts are done by the new alerts. |

With the fixes for #5566 and #5219 built in, both scenario classes, both restart pairs and both screen tests passed
on the emulator on 2026-12-13 (see "Found in the Omnipod 5 driver" for the numbers).

Three requirements were added to `PUMP_DRIVER_ACCEPTANCE.md` from this, each with Dash and Omnipod 5 as the drivers
that are checked: the result of a dose command (in D8, from #5661), what is shown after a removal (in D9, from
#5566), and a settings export and import (D11, from olorinmaia/AndroidAPS#8 and the 0 U/h record that stayed after
an import).

## Exceptions asked for a pod

The list lets a requirement stay open when a pump cannot meet it, if that stays visible: an `@Ignore` with the reason,
or a line in the PR that names the requirement and the reason. These are the lines for Dash and Omnipod 5. They are
proposed by olorinmaia on 2026-12-13. premnirmal agreed on 2026-12-14 (question 9) and nl-ruud on 2026-12-15. The maintainers have the last
word. The lines go into the text of the PR.

- **R7, a bolus given on the pump, and a history read:** a pod has no buttons, and it keeps no history that AAPS
  can read. Every bolus starts in AAPS. What the requirement protects is covered in another way: each status answer
  of the pod has its pulse count and the pulses left of a bolus, and a dose command whose answer was lost is settled
  against the next status (D7 and D8, and R3 and R12 on real pods). The scenarios `aBolusGivenOnThePumpIsImported`
  and `aBolusWithThePumpClockOffIsStoredAtItsTime` are `@Ignore`d with the reason in both scenario classes.
- **R9, the insulin stopped and started on the pump:** a pod has no buttons. The drivers offer the user no stop
  either: Dash has the button but never shows it, Omnipod 5 has none. A pod is stopped only as a step of a profile
  write or a time change, and the pod confirmed each of those on real pods (R6 and R8). A pod that is left stopped
  raises the alert `DELIVERY_SUSPENDED`, and "Resume Delivery" starts it again (`aStoppedPodIsResumedFromTheScreens`).
  The scenario `aSuspendOnThePumpIsRecorded` is `@Ignore`d with the reason in both scenario classes.
- **R15 of the list, the same pump unpaired and paired again:** the unpair of a pod is its deactivation, which stops
  the pod for good, and a pod can be activated only once. After "Discard Pod" AAPS has dropped the keys of the pod and
  cannot talk to it again, unless the pod state is restored from a settings export (seen on real pods on 2026-12-13:
  Dash, see D10, and Omnipod 5 with olorinmaia/AndroidAPS#8). A pod has no extended bolus. What is left of D9 and D10 for a pod is the removal itself:
  AAPS counts no insulin of a removed pod (R13 on real pods, the scenario `aDeadPumpCanBeRemoved`). A switch to
  another pump driver and back is not an unpair; it kept the pairing on real pods of both kinds (2026-12-12 and
  2026-12-13). The scenario `aPumpPairedAgainKeepsWhatItRuns` is `@Ignore`d with the reason in both scenario classes.
- **U2, the Refresh of the history screen:** a pod keeps no history. "Pod History" shows what the driver stored
  itself: each command it sent and how it ended. There is nothing to read again from the pod, so the screen has no
  Refresh. The screen tests open it and find the records of the activation.

- **T1, the pairing messages** (asked 2026-12-16): the messages that pair a pod and start a session carry the keys
  of the pod, and for Omnipod 5 also data made from the certificates of the phone. They are not put in a test with
  real bytes. The acceptance file has the same exception for the pairing and the unpair of Equil. The pairing code
  is tested against the emulator (`DashEmulatorLinkTest`, `O5EmulatorLinkTest`) and on each real pod that was
  activated.

- **K1-K3, shared code: not an exception** (MilosKozak, 2026-12-13: "this must be done", and he offered to do the
  move himself). What olorinmaia and nl-ruud had asked for the same day: K1-K3 stay open for 4.1, because a move to
  shared code changes the Bluetooth link, the crypto and the stored pod state, which is the code that was just
  tested on real pods, and a change that deep needs wide testing. What stays of that: the move is work of its own,
  on top of this branch and not inside it, done in parts as for Dana, and the R tests are run again on real pods
  after each part (nl-ruud has pods of both kinds, olorinmaia has Omnipod 5 pods). The order is not agreed yet.
  In the way today: RxJava, JVM crypto (`javax.crypto`, `java.security`), Room, Gson for the stored pod state, and
  for Omnipod 5 the Android Keystore and a WebView. Omnipod Eros uses `:pump:omnipod:common` too and must keep
  working.

R8 was in question 9 too. It is no exception any more: the time of the pod is updated after a time zone change, on
real pods of both kinds (see R8).

## Questions to decide

The answers to 1-7 are what olorinmaia and nl-ruud agreed on 2026-12-08. premnirmal has not answered 1-7 yet. He
agreed with the proposed answers to 8-12 on 2026-12-14, so those are agreed by all three. The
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
   **Answer:** a fault is a condition until the pod is deactivated. ~~The reminders are events.~~
   **Changed 2026-12-08 (nl-ruud):** the reminders are conditions too. A reminder stays in the pod until AAPS
   silences it, and A9 says that an alert that stays while the pump holds it is a CONDITION, resolved when the pump
   drops it. An EVENT is for a message that only needs to be read. See "Step 1: alert kinds".
5. The `DosingEffect` of each cause. Faults and uncertain delivery look like `NOW`, low reservoir and expiry soon like
   `SOON`, the reminders like `ACTION`.
   **Answer:** as written here.
6. Does the silence action clear only its own alert or all of them?
   **Answer:** only its own alert, but it must be checked on a real pod first. Today `silenceAlerts()` of
   `OmnipodDashPumpPlugin` sends all active alerts at once; the command takes a set of alert slots.
   **Checked on a real Dash pod on 2026-12-11 (R14):** the pod silences only the slot it is asked for. With low
   reservoir and the pod change reminder active together, a silence of the reminder left low reservoir active.
   **Checked on a real Omnipod 5 pod on 2026-12-13 (R14):** the same. A silence of low reservoir left the reminder
   active, and the pod went on beeping for it.
7. Are "delivery suspended" and "pod not attached" pump alerts or plain cards?
   **Answer:** ~~plain cards.~~
   **Changed 2026-12-08 (nl-ruud):** "pod not attached" stays a plain card. "Delivery suspended" is a pump alert,
   `DELIVERY_SUSPENDED`, `NOW`, when the pod is suspended and no profile write, time change or pod change is
   running, or when the pod reports `SUSPEND_ENDED` or `SUSPEND_IN_PROGRESS`. No user can stop the delivery with
   these drivers, so every suspend is a step of other work. See "Step 1: alert kinds".
8. Do the sound preferences of Dash go away (A2)?
   **Proposed 2026-12-13 (olorinmaia and nl-ruud), for premnirmal to object to:** yes, and they are gone: the alerts of step 1
   deleted the sound preferences of both drivers, and A2 is MET.
9. Are R7, R8, R9 and the Refresh of U2 exceptions for a pod?
   **Proposed 2026-12-13 (olorinmaia):** R7, R9, the R15 of the list and the Refresh of U2 are; R8 is tested and is
   not. The lines are in "Exceptions asked for a pod".
10. Is the "Discard Pod" tap after a failed deactivation enough for D9?
   **Proposed 2026-12-13 (olorinmaia and nl-ruud), for premnirmal to object to:** yes. R13 passed on real pods of both kinds with
   the new link (2026-12-12 and 2026-12-13): the deactivation fails, the wizard offers "Discard Pod" and says that the
   insulin is not stopped, the alerts of the pod end, the bond goes, and AAPS counts no insulin of the pod after it.
11. One cause, two alarms (found 2026-12-09 on the emulator). A profile write whose new basal is lost leaves the pod
    stopped. Two alerts then ring, each with its own alarm screen: "Profile not set in the pump" (the core's
    `CoreAlert.PROFILE_UPDATE_FAILED`, ends with the next profile write that works, and with
    nightscout/AndroidAPS#5754, still open, also when the pump or pod is changed) and "Insulin delivery is suspended"
    (`DELIVERY_SUSPENDED`, ends when the pod runs again, for example after "Resume Delivery"). Each says something the
    other does not: what went wrong, and that no insulin goes in now. Keep both, or let one of them stand for the
    other? Only one would mean a change in the core or in the alert design, and it touches every pump driver.
    A related case, seen on a real pod on 2026-12-12: a pod that stopped by itself at 80 hours also got "Profile not
    set in the pump", on top of "Pod Expired". There the cause was in the Dash driver (`isThisProfileSet` answered no
    for a pod that has stopped). It is fixed in olorinmaia/AndroidAPS#11; Omnipod 5 did not have it: see "Found in
    the Dash driver".
    **Proposed 2026-12-13 (olorinmaia and nl-ruud), for premnirmal to object to:** the case of a pod that has stopped
    for good is fixed (olorinmaia/AndroidAPS#11: no profile write, so no second alarm). For a profile write that stops
    half way on a pod that runs, keep both alarms: each says what the other does not, and one alarm for both would be a
    change in the core for every pump.
12. A temp basal cancel whose answer was lost: the drivers do it in two ways, and both are safe. Dash reports it as
    failed, and the status read that is queued settles it (row 0.9). Omnipod 5 reads the pod before it builds the
    result: when the read shows no temp basal, it reports success, so the loop does not send the cancel again; when
    the read fails, the cancel is not reported as done (`checkFailedCommandLocked`). Keep both, or move one driver to
    the way of the other?
    **Proposed 2026-12-13 (olorinmaia and nl-ruud), for premnirmal to object to:** keep both for 4.1, as olorinmaia and
    nl-ruud agreed on 2026-12-09. Both are safe, and each fits how its driver settles a command.
13. A silence on the notification quiets only the phone (asked by nl-ruud, 2026-12-13). The Android notification of
    a pod alert offers "Silence for 5/15/30 min", and the pod goes on beeping, so a user may think the alert is
    handled. "Silence on the pod" is only on the card in AAPS. Should the notification offer "Silence on the pod"
    instead of the time buttons, or next to them? That is a choice in the alert design of the core, so it is not for
    this branch.
