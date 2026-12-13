# Tandem
At the moment it seems that t:slim X2 won't have capabilities to support closed loop, so that part
of the project is put on hold now. I refactored code, so that Mobi code Slim code are separate where
needed and common where it isn't. Project is now targeting Tandem Mobi device and if at some point
Slim will support all required remote commands, that part of project can be resurected and made
work with current code.


# Tandem Mobi

Mobi work is completed, but not yet merged into main repository.



# Tandem Slim X2

At the time of creation of project there were only versions of pump available that don't support
any kind of looping (Tandem is extending pump with bolus and hoping something more)

### Tandem Slim X2
For successful looping pump must support at least 2 commands: setting TBR and setting Bolus. At
the moment (according to official sources), Slim X2 will support only one of them, which will
make Closed-Loop impossible. So if you have Slim X2, you will be able to Open Loop only (unless
they add support for TBR too), but you be able to receive all information from the pump and AAPS
will give you pointers what to do.

Most of work that will be done here, will be precursor for next device (t:Sport or t:Mobi), which
 will support everything.


***

## Pump driver acceptance check (2026-12-08)

Checked against `_docs/PUMP_DRIVER_ACCEPTANCE.md`. Code only, no real pump. The driver does not pass yet: almost
every section fails. Fix D5, D7 and D8 first (they change how much insulin is given or counted), then D1.

Rechecked on 2026-12-08 after the lifecycle and rounding changes (code only): D1 and D5 went from FAIL to PARTIAL,
D6 is better but still PARTIAL. D2, D3, D4, D7, D8 and D9 did not change.
D1 rechecked again on 2026-12-09 (fifth time): PASS from code review, cleanup done, `:pump:tandem` compiles. Not yet
tested on a pump or emulator (a driver reload must give the same pump).

### What needs to be fixed (list, 2026-12-11)

In order: safety first. In brackets: the acceptance point (and the scenario test that shows it, if there is one).
The details are in the table and the findings below. A fixed item is taken off the list and the list is
numbered again. Taken off: the `readTBR` fix (2026-12-12), the profile read back (2026-12-12), the alarms (2026-12-13),
the bolus checks, old items 1 to 6 (2026-12-13, see finding 2), removing a dead pump and the `tandemService!!` crash in
the `EventPumpForceDisconnect` handler, old items 6 and 11 (2026-12-13, see D9), the "Unidentified version" error,
old item 10 (2026-12-13, see the test totals): it came from the test setup, not from the driver, the max basal and max
bolus cut to whole units, old item 7 (2026-12-13, see D5).

**Temp basal (insulin given or counted wrong)**

1. (D7 Pump's answer checked, finding 5; test `aTempBasalCancelWhoseAnswerIsLostIsKnown`) A lost answer to the temp
   basal cancel is not checked. Fix: read `TempRateRequest`; not active means the cancel was done.
2. (D7 Pump's answer checked; test `aTempBasalWhoseAnswerIsLostIsKnown`) A lost answer to a new temp basal is reported
   as failed, with no check. Fix: read `TempRateRequest`.
3. (D4 Follow-up commands, finding 1; tests `aTempBasalWhoseAnswerIsLostIsKnown`,
   `aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead`) A status read after the first one asks the pump
   nothing, so it cannot repair a temp basal. Fix: each status read sends one `TempRateRequest` and syncs a start or
   a stop to AAPS.
4. (D2 exception point 3, finding 8; test `aSuspendInControlX2IsRecorded`) A stop or start of the insulin (from the
   Actions screens, ControlX2 or the pump) is not recorded in AAPS. In progress: the `PumpingSuspendedHistoryLog` /
   `PumpingResumedHistoryLog` branches in `HistoryPostProcessor` are there but commented out. Design: see "How the
   history may be used for this" in the D2 section.
5. (D2 exception point 3, finding 4) The temp basal records in the history (`TempRateActivatedHistoryLog`,
   `TempRateCompletedHistoryLog`) are ignored. Same design as 4, paired by `tempRateId`.

**Profile**

6. (D7 Pump's answer checked) A profile write that fails halfway leaves part of the new profile on the pump. AAPS
   keeps the old profile and writes again later, but until then the pump gives the half-written profile.

**Other safety points (from the review, not each checked)**

7. (D7) `stopBolusDelivering` does not tell the user when the cancel fails. The amount given is now read from the
   pump (`settleBolus`), but the user does not hear that the bolus went on. Also: when the cancel fails and the pump
   then stops the bolus itself (an occlusion), it is taken as a stop by the user, so no error is reported.
8. (D7) `resetTbrInDatabaseIfTbrCancelled` ends a temp basal in AAPS from an estimated end time, not from the pump.
**Test code and tests**

9. (D3 No test code) `DebugCommands` can build any pumpX2 request (bolus and temp rate too), opened by a double tap
    in `PumpInfo`, with no engineering-mode gate. Remove it or put it behind engineering mode.
10. (T1 Real bytes) Tests of `TandemDataConverter` with real captured bytes, and fill or delete the 15 empty tests in
    `TandemDataConverterTest`.
11. (T3 Service on JVM) `HistoryRetrieverTest` uses mocks only.
12. (U Screens) There is no `TandemUiTest`.
13. (D7 Pump's answer checked) Bolus paths with no scenario yet: (a) no answer to `CurrentBolusStatusRequest` for 30 s
    while the pump delivers; (b) `LastBolusStatusV2` cannot be read after the delivery; (c) `LastBolusStatusV2` still
    gives an older bolus id after the delivery; (d) the bolus counted in full with the `TandemBolusNotConfirmed`
    notification, and the history read then sets the real amount on the same record. (a) needs a fault that loses
    every `STATUS` answer for a while, not only one; (c) needs the emulator to update its last bolus late.
14. (D8 User told) The alarm scenarios pass only through the ALARM qualifying event (the event makes the
    `Custom_3` alarm read due and queues a status read). The pump does not send qualifying events reliably, so on a
    real pump the alarm comes mostly from the 5 minute PumpStatus read, and that path is not tested. Add a scenario
    in which the emulator holds back the qualifying events, and check that the alarm is shown within one refresh
    (needs an emulator hook; the test takes more than 5 minutes).
15. (C CI) Add `TandemScenarioTest` to CircleCI and `part_seconds`.
16. (D1, D5, R Real pump) Test on a real pump: a driver reload (settings import), the temp basal percent fix, the
    alarms (each alarm shows once, and is posted again on each read while it is active), removing the pump out of
    range (the message with the end time of the temp basal; the wizard waits for the queue's connection limit), the
    bolus checks (a normal
    bolus still ends at once with the pump's amount; how long the pump shows ALREADY_DELIVERED before a new bolus
    starts; whether 30 s with no answer is enough), the max basal and max bolus written again when the pump holds a
    value that is not in whole units, and each fix above.

### D. Driver rules

| Rule | Result | Main problem |
|---|---|---|
| D1 Start/stop | PASS (code review, not tested) | Done: `onStart` makes a new `coroutineScope` before `super.onStart()`; `onStop` resets `firstRun`, `isDriverInitialized`, the TBR (`clearTbr`) and calls `resetPumpSettings()`, which clears `tandemPumpFirmware`, `settings`, `featuresV1`/`featuresV2`, `tandemPumpVersion`, `tandemAlerts`/`tandemAlarms`, `tandemLastBolus`, `tandemSiteReminder`, `apiVersionResponse`, `currentTempBasalInternal`, `preventQueueExecution` and the semaphores (`clearSemaphore()`). What must survive is loaded again on start: serial and site reminder from preferences (`initPumpStatusData`), profile and running TBR from the pump (`initializePump`), `LastTbrId` stays in preferences. `TandemService.onDestroy` always calls `disconnectFromPumpWithDispose()`: the old communication manager is released and `btAddressUsed` cleared; `TandemPumpConnectionManager.disconnectFromPump` clears `inConnectMode` and passes `disposeConnection` on. In `TandemPumpConnector.disconnectFromPump` the `preventReconnect` reset now runs after `c.disconnect()` and only when `dispose` is true, so the latch set by `forceResetBluetoothHandler()` no longer blocks the next start, and other disconnects (pairing wizard) keep it; `bolusId` and `activeBolusData` are cleared there too. The dispose reset also runs when no communication manager is left (an earlier teardown, for example the pairing wizard, already released it), so `preventReconnect`, `bolusId` and `activeBolusData` are always cleared on dispose. Firmware after a reload: the service is only bound (no `startService`), so `unbindService` in `onStop` always destroys it and the next `bindService` makes a new instance; the old `onDestroy` (dispose) runs first. Every start therefore does a new handshake, and `receiveMessageInConnectMode` sets `tandemPumpFirmware` from `ApiVersionResponse` before `TimeSinceResetResponse` marks the pump connected, so no queue command runs with `Unknown` firmware. Left over, not a D1 problem: `retrieveFirmwareVersion` reads `PumpApiVersion` from preferences but only logs it. Still to do: test a driver reload (settings import) on a device or emulator, or in the scenario test. |
| D2 Queue owns the pump | written exception (2026-12-10), one point to implement below | The Mobi has no screen, so changing the cartridge, stopping and starting the insulin, filling the cannula and the tubing and other management are AAPS screens that talk to the pump directly (`TandemUICommunication` on `TandemPumpCommunicationManager`). This talk cannot go through the queue. While these screens are open the queue is set to busy (`preventQueueExecution`), and no history is read. See "D2 exception" below. |
| D3 No test code | FAIL | `DebugCommands` builds any pumpx2 request by reflection (`constructor.newInstance`), bolus and temp rate included. Opened by a double tap in `PumpInfo`, no engineering-mode gate. |
| D4 Follow-up commands | FAIL | Nothing is queued after a command; `readPumpHistoryAfterAction` is commented out. History is read only in `getFullPumpStatus` (every 5 min). `refreshAfterUI` queues a status read only after the screen closes. |
| D5 Amounts | PARTIAL (fixed 2026-12-11, not yet tested on the real pump) | **Fixed 2026-12-11: the temp basal percent.** An uncommitted change had made it worse, it rounded to whole 100 %: The uncommitted change in `TandemMobiPumpPlugin.setTempBasalAbsolute` is `(absoluteRate / baseBasalRate.cU).roundToInt() * 100`: it rounds the ratio first, then multiplies. 0.6 U/h on a 0.4 U/h base gives 200 % (was 149 %, asked 150 %); 1.2 U/h on 1.0 U/h gives 100 %, so no temp basal at all; 0.4 U/h on 1.0 U/h gives 0 %. Now `(absoluteRate / baseBasalRate.cU * 100).roundToInt()`; `theAmountsReachThePumpAsAsked` passes on the emulator (log: abs=0.6, base=0.4, percent 150). Same in `applyBasalPercentConstraints`: `(maxBasalBySettings / baseBasalRate.cU).roundToInt() * 100`; now rounded down, as a limit must be: `floor(maxBasalBySettings / baseBasalRate.cU * 100 + 1e-9).toInt()`. Done and correct: `sendBolus` rounds to the pump step and sends `roundToLong`; `getIDPSegmentsFromProfile` rounds basal rate, target, carb ratio and ISF; DIA in `CreateIDPRequest` is now `(dia * 60).roundToInt()` minutes (pumpX2 test: 300 = 5 h); `setMaxBasal` and `setMaxBolus` take whole units, so `* 1000` is exact; `FillCannulaScreen` rounds to 0.1 U first, and `InsulinUnit.from1To1000` (a cut in pumpX2) gives the exact value for every 0.1 step from 0.1 to 3.0 (checked). Fixed 2026-12-13: the max basal read back from the pump was cut to whole units (`from1000To1(maxBasal).toInt()`), and the max bolus too (`maxBolus /= 1000`), so a pump at 2.5 U/h with 2 U/h asked (10.5 U with 10 U) was not written again. `checkThatSettingsAreEnforced` now compares both in milliunits; `aLimitNotInWholeUnitsIsWrittenAgain` failed before (2500 on the pump) and passes now. Not yet tested on the real pump. |
| D6 Writes kept apart | PARTIAL | Limits are kept in preferences (good). Done: `PumpConnectionManager.checkAdditionalResponseData` now needs `isSuccess`, so a refused TBR is no longer written into `currentTempBasal` (this is in `pump/common`, so other drivers on `PumpConnectionManager` get it too). Fixed 2026-12-12: `setNewBasalProfile` reads the profile back from the pump into `basalsByHour`. Not yet tested on the real pump. |
| D7 Pump's answer checked | FAIL (rechecked a third time 2026-12-11, code read) | **Fixed:** `checkThatSettingsAreEnforced` (also the quick bolus write, `setQuickBolus` now returns its result) now keeps the result of each write: `setMaxBolus` and `setMaxBasal` check the pump's status, and a failed write is reported with `TandemPumpSettingsFailedToUpdate`, not as updated. **Bolus (`TandemPumpConnector.sendBolus`), fixed 2026-12-13 (finding 2):** a lost `InitiateBolusResponse`, 30 s with no `CurrentBolusStatusResponse`, a failed `getBolus()` after the delivery, and REQUESTING to ALREADY_DELIVERED with DELIVERING never seen all go to `settleBolus`, which compares the pump's last bolus id with the id from the permission. Not tested on the real pump; (b) and (c) have no scenario yet (list item 13). **Temp basal (`TandemMobiPumpPlugin`), still open:** `setTemporaryBasal` with a lost answer is reported as failed, no check; `sendCancelTbrToPump` the same (finding 5); Fixed 2026-12-12 (finding 3, safety): `readTBR` returns three states (running, none, unknown); on unknown `cancelTempBasal` and `setTempBasalPercent` fail and AAPS keeps what it has. Not yet tested on the real pump. **Profile (`sendBasalProfile`):** fixed (2026-12-11): `checkResponse` now also catches a `StatusMessage` whose status is not OK, so a refused segment stops the write; a failed `deleteIDPSegment` stops the write too. More than `MAX_BOLUS_SEGMENTS` (16) segments: fixed (2026-12-11): nothing is written, the user gets `TandemBasalProfileError` and the write is reported as failed, so AAPS keeps the old profile, which still matches the pump. The log text and the dead cut of `segmentCount` were cleaned up too. Still open: a failure halfway leaves a half written profile on the pump (AAPS keeps the old `basalsByHour`, so the queue writes again, but until then the pump runs the half profile). Fixed 2026-12-12: after success `basalsByHour` is read back from the pump. |
| D8 User told | PARTIAL (fixed 2026-12-13, not yet tested on the real pump; list items 13, 14) | Fixed 2026-12-13: alarms raised by the pump are shown (`TandemNotificationsProcessor`, one urgent notification per alarm). An ALARM qualifying event makes the `Custom_3` refresh (read the alarms only) due and queues a status read; the 5 minute PumpStatus read is the base. Only the event path is tested (item 14), not yet on the real pump. Fixed 2026-12-13: a bolus the pump stopped is stored with the amount given and returns `success(false)` with a message (a stop by the user stays a success); the last bolus is used only when its id matches ours. A bolus the pump cannot confirm is counted in full and the user gets the urgent `TandemBolusNotConfirmed` notification. Not tested on the real pump. |
| D9 Remove a dead pump | PASS on the emulator (fixed 2026-12-13, not yet tested on the real pump) | `TandemPumpRemoval` (called by `tearDownExistingPump`, runs in the application scope, so it ends also without the screen): (1) a temp basal AAPS has is cancelled through the queue; (2) disconnect, Bluetooth bond removed, pairing data cleared; (3) `pumpSync.connectNewPump()`, `resetPumpSettings()`, `LastTbrId` = 0; (4) when the pump was not reached, an urgent message says until when its temp basal may still run (a Mobi cannot stop it by hand). The `EventPumpForceDisconnect` handler (sent only by the removal) resets `firstRun`, `isDriverInitialized` and the TBR, and no longer uses `tandemService!!`. After a new pairing `reconnectAfterDataChange` sets `firstRun` before the connect (the queue read was faster) and queues `readStatus("New pump paired")`; before, a pump paired after a removal stayed not ready until the 5 minute refresh, and the test passed its pairing only because the old driver state was never cleared. `startRePairing` (no callers) deleted. The removal of a pump out of range takes as long as the queue's connection limit. |

### D2 exception: the management screens (2026-12-10)

Why: the Mobi has no screen and only one button. Changing the cartridge, stopping and starting the insulin, filling
the cannula and the tubing and other management run from AAPS screens. They talk to the pump through
`TandemUICommunication`, which is attached to `TandemPumpCommunicationManager` as its listener. This talk cannot go
through the queue (decision of the driver author). While it runs, `TandemUiController.refreshMainAppData`
(`START_ACTIONS`, `START_DATA`) sets `preventQueueExecution`, `isBusy()` is true, and the queue sends nothing, also no
history read. `isQueueExecutionPrevented` releases a lock older than 30 min (added after a 5.4 h Loop lockout).

Points checked inside this design (2026-12-10):

1. **Covered: a screen and a running queue command at the same time.** The Data and Actions buttons are disabled
   while the pump status banner shows (`MobiOverviewViewModel.buildPrimaryActions` gives `primaryActionsDisabled`
   while `PumpCommunicationStatus.statusBanner()` is not null), so these screens cannot open while the driver talks
   to the pump. Once open, the screen sets `preventQueueExecution`, `isBusy()` is true, and the queue starts nothing.
   Only a very short window is left: a command that the queue starts between the tap and the lock.
2. **By design: the Data screen also sets the lock**, because it talks to the pump directly too. While it is open the
   loop sends no temp basal and no SMB. The lock is released when the screen is left, or after 30 min at the latest.
3. **To be implemented: a stop or start of the insulin from these screens must be recorded in AAPS.**
   `StartStopInsulinScreen`, `ChangeCartridgeScreen` and `FillCannulaScreen` send `SuspendPumpingRequest` and
   `ResumePumpingRequest` directly, with no `pumpSync` call. Without a record AAPS counts basal while the pump is
   stopped. Same gap as driver finding 8 (a stop in ControlX2 is not recorded).
   - Decision (2026-12-10): it is implemented in the history handling. The pump's stop and start records
     (`PumpingSuspendedHistoryLog`, `PumpingResumedHistoryLog`) are written to AAPS as a PUMP_SUSPEND temp basal and
     its end. This covers every way the pump can be stopped: these screens, ControlX2, the pump itself (an alarm, an
     empty cartridge).
   - How the history may be used for this (agreed 2026-12-10). The history is read newest first: the current part,
     then older blocks every 5 min (5 chunks of 200 records = 1000), until all is read or 1.5 months back. PumpSync
     needs a start and its end sorted by time, so a stop and its resume in different blocks would be synced wrong (a
     resume ends the temp basal running now, a later stop makes an open 0 U/h record in the past).
     - Stop, start and temp rate records go to PumpSync only from the recent history, and only after the whole
       current read is in, processed as one batch in sequence order. Older records (the backfill) are not put into
       PumpSync; the driver still keeps them in `history_records` for its own history screen.
     - Window: at least the insulin action time (DIA, often 5 to 9 h), because AAPS counts IOB from the basal of the
       last DIA hours. 24 h is the safe choice.
     - The newest stop or resume record is always processed, however old: it says what the pump does now. Example: the
       pump was stopped 30 h ago and is still stopped (after a new pairing or a long time without a link). The status
       read, which reports the pump as stopped, can confirm it.
     - Stops and resumes are paired inside the batch. A pair is synced when its end is inside the window, also when
       the stop is before the window. Temp rate starts and ends are paired the same way, by `tempRateId`.
     - Each pair is one closed record: `syncTemporaryBasalWithPumpId` with type PUMP_SUSPEND and the exact duration,
       no `syncStopTemporaryBasalWithPumpId` (once a record has an `endPumpId`, later updates are ignored). Only a stop
       with no resume after it (the pump is stopped now) is synced open, with a long duration; its resume later syncs
       the same `pumpId` again with the exact duration, which closes it. A second read of the same records then
       changes nothing.
     - Pump id: the stop record's `sequenceNum` with its own prefix (for example `SUSPEND_PREFIX = 300_000_000`), so
       it never meets `TBR_PREFIX + tempRateId` in the same table. Real sequence numbers are already about 57 million.
   - Timing: no history is read while a screen holds the lock. When the Actions screen closes,
     `TandemUiController.disposeTandemUiCommunication` sends `EventRefreshPumpData` with the changes the screens
     collected, and `TandemMobiPumpPlugin.refreshAfterUI` queues a status read, which reads the history too. It does
     so only when the set has `PUMP_STATE_CHANGED` (sent by `StartStopInsulinScreen`), `PUMP_SITE_CHANGED`
     (`FillTubingScreen`) or `PUMP_CANNULA_CHANGED` (`ChangeCartridgeScreen`).
   - `FillCannulaScreen` now also sends `PUMP_STATE_CHANGED` after its suspend and its resume (changed by the
     driver author, 2026-12-10), so every stop or start from the Actions screens queues the status read on close.
   - Test: `aSuspendInControlX2IsRecorded` (scenario), which reads the status after AAPS is back.

### Other sections

- **E Emulator:** IN PROGRESS (2026-12-09). `:pump:tandem:emulator` exists (`TandemPumpEmulator`,
  `TandemEmulatorTransport`), with 22 unit tests. No known emulator fault (E1 fixed 2026-12-10).
- **S Scenarios:** IN PROGRESS (2026-12-09). `TandemScenarioTest` and `TandemPumpUnderTest` exist and run. Many
  scenarios fail, see "Scenario run" below. Not in CI yet.
- **U Screens:** FAIL. No `TandemUiTest`.
- **T1 Real bytes:** PARTLY a written exception (agreed 2026-12-10).
  - Exception: the parsing of the pump bytes. It is done by the external library pumpX2, which has its own tests with
    real pump bytes. Not a full guarantee: pumpX2's `TempRateActivatedHistoryLog` and `TempRateCompletedHistoryLog`
    write the fields at other byte positions in `buildCargo` than `parse` reads them. Real pump bytes only go through
    `parse`, so AAPS is not touched by it.
  - Still open (FAIL): our own converter. `TandemDataConverter` turns pumpX2 messages into AAPS values (units,
    percent, times, history records), and pumpX2's tests do not cover that. Finding 7 (150 % read back as 149 %) is
    in this part. To do: tests of `TandemDataConverter` with real captured bytes (the emulator unit tests already
    have some: the home screen, the SMB bolus), with the date and the firmware in a comment.
  - Still open (FAIL): 15 of 18 tests in `TandemDataConverterTest` are empty and test nothing. Fill them with real
    bytes or delete them.
- **T2 BLE contract:** written exception (agreed 2026-12-10). The link is pumpX2 + blessed, not the shared AAPS
  BLE transport, so the shared contract test (`BleTransportContract`) has nothing to run against.
  - Not covered because of it: the emulator replaces the whole `PumpX2TandemLink`, so our own code between pumpX2
    and the driver never runs in the scenarios. Only the real pump tests (R) run it.
- **T3 Service on JVM:** FAIL. `HistoryRetrieverTest` uses mocks only.
- **C CI / coverage:** FAIL. Not in CircleCI, not in `part_seconds`.
- **R Real pump:** not checked (needs a person and a pump).

### Other safety points (from the review, not each checked)

- `stopBolusDelivering` ignores the cancel answer; the bolus is not checked again on the pump.
- `resetTbrInDatabaseIfTbrCancelled` ends a TBR in AAPS from an estimated end time, not from the pump.
- The `isBusy()` latch depends on the UI to release it; a comment in the code records a Loop lockout of about 5.4 h.
- The `EventPumpForceDisconnect` handler uses `tandemService!!`, which throws when the service is not bound.

### Order of work

As in `.claude/skills/pump-emulator-scenarios/SKILL.md`: capture on a real pump, write the emulator, write the
scenario class, then fix the driver one bug at a time, each fix proven by a failing scenario first.


## Scenario run on the emulator (2026-12-09)

What was built:

- `:pump:tandem:emulator`: the emulated Mobi at the level of pumpX2 messages (`TandemPumpEmulator`, `TandemPumpState`)
  and its link (`TandemEmulatorTransport`, implements `PumpEmulatorControl`). Its values come from the real Mobi
  capture of 2026-12-09 and from the pumpX2 tests. Every guess is marked `UNVERIFIED` in the code.
- In the driver: the link seam `TandemLink` (`PumpX2TandemLink` for the real pump, `EmulatorTandemLink` for the
  emulator), picked in `TandemLinkBindings` by the `emulate_tandem` option. `TandemAccessors` for the tests.
- `app/src/androidTestPumps/tandem`: `TandemPumpUnderTest` and `TandemScenarioTest`.
- The pairing is **not** tested. A Tandem pairs through pumpX2 itself (`TandemPairingManager`), not through the
  link. `TandemPumpUnderTest.pair` stores what a finished pairing stores and sends `EventPumpConnectionParametersChanged`.
- The Tandem driver keeps its pumpX2 link open by design: `TandemPumpUnderTest.keepsLinkOpen = true`, so
  `checkLinkClosed` checks nothing for Tandem.

pumpX2 1.9.3 bug found on the way (worth reporting upstream): `TempRateActivatedHistoryLog.buildCargo` writes the
temp rate id at byte 18, `parse` reads it at byte 20. `TempRateCompletedHistoryLog.buildCargo` writes the id at
byte 10 and the time left at 12, `parse` reads them at 12 and 14 (real records have 0x0003 at bytes 10-11). The
emulator writes the bytes as `parse` reads them.

### Results (FAST speed, temporary Android emulator)

Codes: PASS, FAIL, SKIP (the test does not apply). The run had 27 tests.

| Test | Result | Cause |
|---|---|---|
| aBolusWithThePumpClockOffIsStoredAtItsTime | PASS | |
| aDriverReloadKeepsThePump | PASS | |
| aProfileWhoseAnswerIsLostIsKnown | PASS | |
| aPumpOutOfRangeFailsCleanly | PASS | |
| theLoopsTempBasalsReachThePump | PASS | |
| aBolusGivenOnThePumpIsImported | PASS | |
| aBolusStartThatIsLostGivesNoRecord | PASS | since the bolus fix it waits 30 s for the bolus to start, then reports "not started" |
| aTempBasalCancelThatIsLostKeepsTheTempBasal | PASS | |
| aLostTempBasalIsKnownAsThePumpRunsIt | PASS | |
| aPumpSwitchedAwayAndBackKeepsItsTempBasal | PASS | |
| anExtendedBolusWhoseAnswerIsLostIsKnown | SKIP | no extended bolus |
| anExtendedBolusCancelWhoseAnswerIsLostIsKnown | SKIP | no extended bolus |
| appKilledDuringABolus | SKIP | needs the two restart runs |
| aSuspendOnThePumpIsRecorded | SKIP (`@Ignore`) | a Mobi cannot stop the insulin while AAPS runs, see below |
| aTempBasalWhoseAnswerIsLostIsKnown | FAIL | driver: status read (1), no check after a lost answer |
| aBolusWhoseAnswerIsLostIsCounted | PASS (after the bolus fix, 2026-12-13) | found through the last bolus id ("DELIVERING was not seen") |
| aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead | FAIL | driver: status read (1) |
| aDeadPumpCanBeRemoved | PASS (after the D9 fix, 2026-12-13) | the adapter waits 60 s for the removal now (was 10 s): the removal tries the queue first |
| aBolusThePumpStopsCountsWhatItGave | PASS (after the bolus fix, 2026-12-13) | reported as not given: 0.5 U of 2.0 U |
| aSuspendInControlX2IsRecorded (Tandem only) | FAIL | driver: a stop made in ControlX2 is not recorded (8) |
| anEmptyReservoirRaisesAnAlarm | PASS (after the alarm fix, 2026-12-13) | through the ALARM qualifying event, not the 5 minute read |
| anOcclusionRaisesAnAlarm | PASS (after the alarm fix, 2026-12-13) | through the ALARM qualifying event, not the 5 minute read |
| fullRun | PASS (after E1 fix, 2026-12-10) | |
| aLinkLostDuringABolusIsCountedOnce | PASS (after E1 fix, 2026-12-10) | |
| aStopThatIsLostCountsWhatThePumpGave | PASS (after E1 fix, 2026-12-10) | |
| aStopWhoseAnswerIsLostCountsWhatThePumpGave | PASS (after E1 fix, 2026-12-10) | |
| aTempBasalCancelWhoseAnswerIsLostIsKnown | FAIL | driver: cancel not checked (5), status read (1) |
| theAmountsReachThePumpAsAsked | PASS (after the percent fix, 2026-12-11) | |
| aTempBasalCancelWhoseReadIsLostKeepsTheTempBasal (Tandem only) | PASS (after the `readTBR` fix, 2026-12-12) | failed before the fix: `readTBR` took a lost read as no temp basal |
| aLimitNotInWholeUnitsIsWrittenAgain (Tandem only) | PASS (after the limit fix, 2026-12-13) | failed before the fix: a pump at 2.5 U/h and 10.5 U with 2 U/h and 10 U set kept its limits |

Total (2026-12-13, 30 tests, full class after the max basal and max bolus fix): 22 PASS, 4 SKIP, 4 FAIL, no retries,
0 "Unidentified version". The 4 FAIL are the same known ones (items 1 to 4 of the list). The new test is
`aLimitNotInWholeUnitsIsWrittenAgain`.
Total before (2026-12-13, 29 tests, full class after the test teardown fix): 21 PASS, 4 SKIP, 4 FAIL, no retries. The 4
FAIL are all known (items 1 to 4 of the list: three temp basal items and the ControlX2 stop). The fix: at the test end
`PumpScenario.stopDriver` turned Virtual Pump on but did not call
`verifySelectionInCategories()`, so in the old test graph `activePump` stayed the stopped Mobi. The status read that
Virtual Pump queues 6 s after its start ("Pump driver changed") then ran `initializePump` on the stopped Mobi while
the next test ran, and threw "Unidentified version: Unknown - null" (26 times in the run before). Now the pump is
picked again at the test end: 0 errors, and `initializePump` runs 29 times (one per test), not 55. On the driver side
the `Unknown` branch of `getCorrectRequest` is commented out, so `Unknown` gets the V2 requests (a Mobi always uses V2).
This teardown is shared, so the scenario tests of the other pumps had the same leftover read.
`AbstractDanaEmulatorUiTest` ends its tests the same way; the same line is there as a comment with a TODO for the
Dana owner, not turned on and not tested.
Total before (2026-12-13, full class after the D9 fix): 21 PASS, 4 SKIP, 4 FAIL, no retries.
Total before (2026-12-13, full class after the bolus fix): 20 PASS, 4 SKIP, 5 FAIL, no retries.
Total before (2026-12-13, after the alarm fix): 18 PASS, 4 SKIP, 7 FAIL.
Total before (2026-12-12, with the `readTBR` and profile read back fixes): 16 PASS, 4 SKIP, 9 FAIL, no retries.
The class has 30 tests (29 before the limit test); instrumentation reports one less, because it does not count the `@Ignore` one.
Total before (2026-12-11, 27 tests): 15 PASS, 4 SKIP, 9 FAIL. (Before the E1 fix: 10 PASS, 4 SKIP, 14 FAIL; before the percent fix: 14 PASS.) `aSuspendInControlX2IsRecorded` was run
alone after the change below.

### What a Mobi can do without AAPS (from the user, 2026-12-09)

- The Mobi has no screen and one button. The button can only give a quick bolus, snooze alerts and alarms, and park
  or unpark the pump. It cannot stop or start the insulin, and cannot stop a running bolus or temp basal.
- The ControlX2 app can use the same pump through the shared connection (`UseSharedConnection`), but never at the
  same time as AAPS: one app at a time, without a new pairing.
- So the shared `aSuspendOnThePumpIsRecorded` (a stop while AAPS runs) cannot happen: it is skipped with `@Ignore`.
  In its place the Tandem-only `aSuspendInControlX2IsRecorded`: AAPS goes away (the driver is stopped, as in
  `aPumpSwitchedAwayAndBackKeepsItsTempBasal`), the insulin is stopped as in ControlX2, AAPS comes back and must
  record the stop; then the same for the start. The emulator's `suspendOnPump` returns false while AAPS holds the
  link. `PumpScenario.switchPumpAwayAndBack` got an optional `whileAway` step for this.
- `aBolusThePumpStopsCountsWhatItGave` stays: it is the pump that stops the bolus by itself, at an occlusion, not the
  user. The pumpX2 tests have a real Mobi record of it (2025): `BolusCompletedHistoryLog` with status 1
  (STOPPED_ALARM), 1.89 U of 3 U given.

### Emulator fault

- **E1:** the emulator takes a bolus from the reservoir only when the bolus ends. `PumpScenario.awaitGiven` reads the
  reservoir while the bolus runs, so "the pump gave 0.2 U" never comes. Fix: `TandemPumpEmulator.snapshot` reports
  the reservoir minus what the running bolus gave so far.
  - Fixed 2026-12-10: `snapshot` now does that (`InsulinStatusResponse` to the driver is not changed). Unit test
    "the reservoir goes down while a bolus runs". The 4 scenarios were run again on a temporary emulator: all 4
    pass, with no retry.

### Driver findings (code read, not fixed)

1. **A status read after the first one asks the pump nothing.** `TandemMobiPumpPlugin.getPumpStatus` runs
   `initializePump` only on the first read (`firstRun`). Later reads run `refreshAnyStatusThatNeedsToBeRefreshed`,
   which only runs refresh types that are due: `PumpStatus` (with history) every 5 min, and `GetTemporaryBasal` never
   (`getRefreshTime` gives -1). So a status read right after a failed command sends no command. Nothing compares the
   pump's temp basal with AAPS (`pumpSync.expectedPumpState()`). Qualifying events (BASAL_CHANGE, BOLUS_CHANGE, ...)
   are only stored in the database by `QualifyingEventHandler`, they start no read.
   - Possible fix: each status read sends one `TempRateRequest` and syncs a start or a stop to AAPS; a read with no
     answer changes nothing. Optional: after a lost control answer, make `PumpStatus` due now.
2. **A bolus whose start answer is lost is never checked.** `TandemPumpConnector.sendBolus` returns failure at once
   when `InitiateBolusResponse` is null. It never polls `CurrentBolusStatus` or reads `LastBolusStatusV2`, and it
   leaves `activeBolusData`, `bolusId` and `bolusDeliveryType` set. The bolus comes to AAPS only from the history,
   up to 5 min later.
   - Possible fix: on a null answer, poll `CurrentBolusStatus` with the bolus id from the permission answer; if the
     pump runs it, go on as normal; else read `LastBolusStatusV2` and count it when its id matches. Clear the bolus
     state on every failure path.
   - Fixed 2026-12-13. The bolus id from the permission is kept in a local value (the shared `bolusId` was cleared
     when the bolus ended, so a check against it would fail every bolus). `pollBolusUntilDone` stops after 30 s with
     no answer, or 30 s without our bolus running (it reads the last bolus every 2 s then), or at the deadline (30 s
     per unit + 60 s). `settleBolus` polls again if the bolus still runs, then reads `LastBolusStatusV2` up to 3
     times: our id gives the real amount. Not started and the pump answers: not given, no record. Anything else:
     counted in full with the `TandemBolusNotConfirmed` notification; the history read sets the real amount on the
     same record (`SyncPumpBolusTransaction` matches by pump id). `deliverBolus` returns `success(false)` for a bolus
     the pump stopped. Tests `aBolusWhoseAnswerIsLostIsCounted`, `aBolusStartThatIsLostGivesNoRecord` and
     `aBolusThePumpStopsCountsWhatItGave` pass.
3. **SAFETY: a lost answer is taken as "no temp basal".** `TandemMobiPumpPlugin.readTBR` returns null both when the
   pump runs no temp basal and when the answer is lost. `cancelTempBasal` then clears the temp basal in AAPS and
   returns success **without sending the cancel**: the pump goes on with the temp basal. `setTempBasalPercent` has the
   same mix-up, and `resetTbrInDatabaseIfTbrCancelled` would end a temp basal on a timeout.
   - Fixed 2026-12-12: `readTBR` gives three answers (`TbrReadResult`: running, not running, unknown); on unknown a
     cancel or set fails and AAPS keeps what it has. Test: `aTempBasalCancelWhoseReadIsLostKeepsTheTempBasal`.
4. **The history ignores temp basal records.** `HistoryPostProcessor.postProcessHistory` handles only CannulaFilled,
   CartridgeFilled and BolusCompleted. `TempRateActivatedHistoryLog` and `TempRateCompletedHistoryLog` are ignored,
   so the history cannot repair a temp basal either. Possible fix: sync them with the pump id from `tempRateId`, the
   same id the driver uses from `SetTempRateResponse`. Only from the recent history, paired by `tempRateId`, as in
   "How the history may be used for this" in the D2 section (2026-12-10).
5. **The temp basal cancel does no check after a lost answer.** When the `StopTempRateRequest` answer is lost,
   `sendCancelTbrToPump` keeps the temp basal and returns failure, and no read follows. Possible fix: read
   `TempRateRequest`; not active means the cancel was done.
6. **Alarms raised by the pump are not shown.** The emulator raises the alarm (active in `AlarmStatusResponse`, a
   history record, an ALARM qualifying event). AAPS shows no urgent alarm. Alert and alarm status are read only in
   `initializePump`. Not checked in the code yet.
   - Fixed 2026-12-13: `TandemNotificationsProcessor` posts one urgent notification per active alarm (alarms are read
     first, before alerts and malfunctions). An ALARM qualifying event sends `RefreshData.PUMP_ALARMS`; `refreshAfterUI`
     then makes the `Custom_3` refresh (read the alarms only) due and queues a status read. Tests `anEmptyReservoirRaisesAnAlarm` and
     `anOcclusionRaisesAnAlarm` pass, through the qualifying event only (see item 14 of the list).
7. **A temp basal percent is cut, not rounded.** The loop asks 0.6 U/h; on the test base rate that is 150 %, but a
   float error makes it 149.99..., and the pump gets 149 %. Same kind of bug as the ISF 127/128 (D5). Not checked in
   the code yet: find where the rate is turned into a percent and round it.
   - 2026-12-11: fixed in `setTempBasalAbsolute` (multiply by 100 first, then round) and in
     `applyBasalPercentConstraints` (round down). `theAmountsReachThePumpAsAsked` passes. Not yet tested on the real pump.
8. **A stop of the insulin made outside AAPS is not recorded.** After a stop in ControlX2 and AAPS back, even the
   full first read (`initializePump`) leaves AAPS without the stop: AAPS keeps counting basal the pump does not give.
   Not checked in the code yet. Sources the driver could use: `HomeScreenMirrorResponse.basalStatusIconId` (4 =
   SUSPEND), and the history records `PumpingSuspendedHistoryLog` / `PumpingResumedHistoryLog`, which
   `HistoryPostProcessor` ignores now.

Proposed order (not agreed yet): fix 3 first (safety, stands alone), then 2, then 1. Each fix: the failing scenario first,
then the fix, then a test on the real pump, then a commit.


***

## Opened Issues (Mobi)


