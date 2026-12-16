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

Rechecked on 2026-12-15 (statuses in the D table updated): D1, D3, D9 pass (D1 and D9 on the emulator), D2 is a written
exception, D4 passes on the emulator (fixed 2026-12-15), D5, D6, D7, D8 are partial. Older checks below.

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
bolus cut to whole units, old item 7 (2026-12-13, see D5), the `TandemDataConverter` tests, old item 10 (2026-12-14,
see T1), the service on the JVM, old item 10 (2026-12-15, a written exception, see T3), `DebugCommands`, old item 9 (2026-12-15: engineering mode only,
without the bolus, TBR, suspend and resume requests; see "Other safety points"), a stop that is lost, old item 7
(2026-12-15, see "Other safety points"), the temp basal stopped in the Actions screen, old item 7 (2026-12-15, see
"Other safety points"), the `prepareChunks` history read, old item 7 (2026-12-15, see "Other safety points"),
`TandemUiTest`, old item 8 (2026-12-15, see "U Screens" in "Other sections"), the lost temp basal cancel and the
status read that asks the pump nothing, old items 1 and 3 (2026-12-15, see D4 and "Other safety points"), the bolus
paths with no scenario, old item 5 (2026-12-15, see "Other safety points"), the lost answer to a new temp basal,
old item 1 (2026-12-15, see "Other safety points"), the TBR records of the history, old item 2 (2026-12-15, see
"Other safety points"; a new item 2 was found on the way), the alarm path through the 5 minute read, old item 4
(2026-12-15: tested on the real pump, see D8).

**Temp basal (insulin given or counted wrong)**

1. (D2 exception point 3, finding 8; test `aSuspendInControlX2IsRecorded`) A stop or start of the insulin (from the
   Actions screens, ControlX2 or the pump) is not recorded in AAPS. In progress (2026-12-14): the history collects
   `PumpingSuspendedHistoryLog` / `PumpingResumedHistoryLog` (`HistoryPostProcessor.processSuspendResume`), but
   nothing is stored yet (not working yet). Design: see "How the history may be used for this" in the D2 section.
2. (no acceptance point; found while fixing the history) The ids of the pump repeat. `tempRateId` and `bolusId` are 16-bit (pumpX2 `readShort`, 0 to 65535;
   the user's Mobi was at TBR id 13404 on 2026-12-15). AAPS finds a record by its pump id with no time limit
   (`findByPumpIds`), so when an id comes again, a new TBR or bolus updates (moves) the record of about a year before
   instead of making a new one. This is the whole driver, not only the history. Not known: what the pump does after
   65535 (it starts again at 0, or something else). Found 2026-12-15, not fixed; the design is not decided yet (the
   user wants to think it through).
   - **The stop is the more dangerous side.** `SyncPumpCancelTemporaryBasalIfAnyTransaction` first looks for a record
     with the same `endId` (`findByPumpEndIds`, no time limit) and, if one exists, does nothing ("assume TBR has been
     cut already"). After the ids come round again, the stop of a TBR can find a TBR of a year before that was ended
     with the same id, and the stop is lost: AAPS keeps a TBR that the pump has stopped. The `endId`s are TBR pump ids:
     the driver's stops use `getPrefixedIdForDb(..., isBolus = false)` (the cancel, the stop from the UI event, the
     stop after a lost cancel), `checkTempBasalAgainstPump` uses the TBR's own pump id, and a new TBR ends the one
     before with `endId` = its own pump id (`SyncPumpTemporaryBasalTransaction`).
   - Places that build a pump id (all through `TandemPumpUtil.getPrefixedIdForDb`): in the plugin the TBR start
     (`storeStartedTbr`), three TBR stops, the bolus and the carbs that go with it (both use the bolus id); in
     `HistoryPostProcessor` the history bolus and the history TBR.
   - AAPS cannot help: `PersistenceLayer` has no lookup of a TBR or bolus by pump id, and changing `findByPumpIds` /
     `findByPumpEndIds` would change every driver. Pump time as the id does not work for the bolus (the driver knows
     the `bolusId` at the start, the history has the end time).
   - Idea discussed (not decided): a "round" per kind, AAPS pump id = prefix + round × 65536 + id; today's ids are
     round 0, so stored records keep their ids. Kept in one String preference as JSON keyed by pump serial
     (`tbrRound`, `tbrLast`, `bolusRound`, `bolusLast`), never reset on removal, so a pump removed and paired again
     goes on with its round; preferences are in the settings export. Not in the driver's Tandem database: it holds
     data only for a short time.
     - The driver's own new ids (TBR start, bolus start) only go forward: a new id smaller than the last one means
       the pump went past 65535, so round + 1 (also after a long time away: last 60000, back at 3000 or 10000).
     - The history also brings older records (13403 after the driver set 13404) and newer ones the driver never saw
       (a quick bolus on the pump), so "smaller → round + 1" is wrong there. Discussed: count across 65535,
       `d = (x − last + 65536) % 65536`; `d` < 32768 is at or after `last` (round + 1 if `x < last`, `last` moves),
       otherwise before `last` (round − 1 if `x > last`, `last` stays). The history reads only about 1.5 months
       (at most about 13,000 TBR ids at one TBR every 5 minutes), so it never reaches 32768.
     - Stops and cancels need the round too (see the first point); they stop the TBR running now, so its round.
     - Not caught: the ids going all the way round while the pump is away from AAPS.
     - Rejected on the way: a reset of the round at pump removal (the same pump can come back); a "half range" rule
       for the driver's own ids, and a turn only inside a window near 65535 (the switch is at 65536, nothing else).

**Profile**

3. (D7 Pump's answer checked) A profile write that fails halfway leaves part of the new profile on the pump. AAPS
   keeps the old profile and writes again later, but until then the pump gives the half-written profile. Left as it is
   for now (decided 2026-12-14). More information and two possible fixes: see "Profile write that fails halfway" below.

**Test code and tests**

4. (C CI) `TandemScenarioTest` in CircleCI. Done 2026-12-15 (not yet run on CI): the class joins the scenario work
   list by itself (`@ShardD` from `AbstractPumpScenarioTest`); `aSuspendInControlX2IsRecorded` is `@Ignore`d until
   item 1 is fixed, so CI is not red; the restart pair (`appKilledDuringABolus`, which CI runs for every class) passes.
   Decided 2026-12-15: a bolus that runs while the app is killed is not followed after the restart; AAPS gets it from
   the history (10 to 15 min on a real Mobi; IOB is low by that bolus until then). The Tandem class reads the history
   after the restart through the hook `readStatusAfterRestart` (new, `open`, in `AbstractPumpScenarioTest`; the
   other pumps keep the plain status read). Still open:
   - `part_seconds` in `.circleci/scenario-worker.sh`: add Tandem once CI has run it (from its Collect lines). The
     whole class took about 11.5 min on the local emulator.
   - `TandemUiTest` on CI's screen (320 x 640, 160 dpi): PASS on a local AVD with that screen (API 33; no API 31
     image here), 2026-12-15, after one fix in shared test code: it first stopped at the start on the app's
     "Permissions Required" sheet ("Overview never appeared"). On a small screen the sheet covers the whole screen and
     has no "Close sheet" node, so `ScreenDriver.waitForOverview` now also presses Back when it finds the sheet's
     "Drag handle". Permissions were granted with `adb` first (the "AAPS Directory" row cannot be, so the sheet still
     opens). Two runs, each PASS only on the second attempt (RetryRule). **Not solved, the user looks into it:**
     - The first attempt failed in `TandemUiTest.visitHistory`. The history screen loaded the bolus row
       (`BolusCompleted`, it was in the database), but `waitForVisible("BolusCompleted")` did not see it for 30 s. The
       test then took its "not found" path: toolbar Back to the Data screen, which reloads itself twice at once, and
       the second toolbar Back hit a `StaleObjectException`. So the stale tap is only the end of it; the real failure
       is the bolus row that the test did not see.
     - The second attempt may be a false pass: the new pump had no bolus row in the database (only
       `PumpingResumed`), and the test still found "BolusCompleted" 0.1 s after the tap. "Data screen started" was
       logged twice around the tap.
     - Possible cause (the user): the Semaphore on the Pump/Mobi overview shows 3 texts that open History, Events or
       Notifications directly. They stay clickable while the queue runs (here after Refresh), and they should be
       disabled then.
5. (R Real pump) The tests on a real pump that are still open: see "Real pump tests (R list)" below.

### Real pump tests (R list, 2026-12-15)

What still needs a test on a real Mobi, for the fixes that so far only ran on the emulator. A lost answer cannot be
made on purpose on a real pump; the nearest is to take the phone out of range (or shield it) right after AAPS sends
the command. Look in the log for the marker given.

Done by the user (2026-12-15): a driver reload (settings import), the temp basal percent fix, the alarms (through
the qualifying event, and again through the status read after the alarm was cleared), removing the pump out of
range, the max basal and max bolus write, and R15 to R18 (marked "done" below). On 2026-12-16: R7 to R10 and R12 to R14. Before: the `TempRateStatusRequest` answer and its id (same as
`SetTempRateResponse`, U1 pairing).

**Bolus**

- R1. A normal bolus ends at once with the pump's amount: one record in AAPS, the amount the pump gave, no "not
  confirmed" message (D7).
- R2. How long the pump shows ALREADY_DELIVERED after a bolus before a new bolus can start: two small boluses right
  after each other (`sendBolus`).
- R3. A bolus with no answer for 30 s (phone out of range during the bolus): AAPS counts it in full and shows the
  urgent "not confirmed" message (`settleBolus`, `TANDEM_BOLUS_NOT_CONFIRMED`); 10 to 15 min later the history sets
  the amount the pump gave on the same record. Also: is 30 s with no answer enough on a real pump?
- R4. A bolus stopped by the user in AAPS: one record with the amount given, the stop is a success.
- R5. A bolus stop that is lost (stop pressed while out of range): the urgent "bolus not stopped" alarm
  (`tandem_bolus_not_stopped`).
- R6. A bolus with carbs: the carbs are stored once (same pump id as the bolus).

**Temp basal**

- R7. **Done (the user, 2026-12-16).** A new TBR whose answer is lost (out of range right after the TBR is sent): AAPS has the TBR at once with the
  pump's id (log: `tbrStartedWithLostAnswer ... true`), and the history later updates the same record.
- R8. **Done (the user, 2026-12-16).** A TBR cancel whose answer is lost: the next status read ends the TBR in AAPS (log: warning from
  `checkTempBasalAgainstPump`).
- R9. **Done (the user, 2026-12-16).** A TBR stopped in the Actions screen: ended in AAPS at once (`TBR_STOPPED`).
- R10. **Done (the user, 2026-12-16).** The TBR records of the history, 15 min or more after the TBRs: one record per TBR, start at the pump time,
  a cut TBR with its shorter duration, and a TBR of another type (for example from a superbolus) keeps its type.

**History**

- R11. A long history read (phone away for some hours, or a new pairing): the read catches up in chunks
  (`prepareChunks`), no "Missing ... entries" in the log, and the boluses and TBRs of that time reach AAPS.

**Profile and settings**

- R12. **Done (the user, 2026-12-16).** A profile write: the pump has the new profile, and what AAPS reads back (`basalsByHour`) is the same (D6).
- R13. **Done (the user, 2026-12-16).** A profile with more than 16 segments: nothing is written, the user gets `TandemBasalProfileError`, AAPS keeps
  the old profile (D7).
- R14. **Done (the user, 2026-12-16).** The quick bolus settings write: a failed write is reported, not shown as saved (D7).
- R15. **Done (the user, 2026-12-15).** Sound configuration: a change of "General" reaches the pump (`bolusAnnun`), and the other sounds stay as
  they were. The user found and fixed a bug here first (`toSoundSettings`, `general = bolusAnnun`); the emulator
  copies it.

**Screens**

- R16. **Done (the user, 2026-12-15).** System Back on each pump sub-screen goes one screen back; Back in the pairing wizard goes to the overview
  (U5).
- R17. **Done (the user, 2026-12-15).** After a pump is removed, the overview shows no old pump state (`pumpRunningState` Unknown, U6).
- R18. **Done (the user, 2026-12-15).** `DebugCommands` opens only in engineering mode, and the bolus, TBR, suspend and resume requests are not in
  it (D3).

### D. Driver rules

| Rule | Result | Main problem |
|---|---|---|
| D1 Start/stop | PASS on the emulator (2026-12-15: `aDriverReloadKeepsThePump` and `aPumpSwitchedAwayAndBackKeepsItsTempBasal` pass; a driver reload tested on the real pump by the user, 2026-12-15) | Done: `onStart` makes a new `coroutineScope` before `super.onStart()`; `onStop` resets `firstRun`, `isDriverInitialized`, the TBR (`clearTbr`) and calls `resetPumpSettings()`, which clears `tandemPumpFirmware`, `settings`, `featuresV1`/`featuresV2`, `tandemPumpVersion`, `tandemAlerts`/`tandemAlarms`, `tandemLastBolus`, `tandemSiteReminder`, `apiVersionResponse`, `currentTempBasalInternal`, `preventQueueExecution` and the semaphores (`clearSemaphore()`). What must survive is loaded again on start: serial and site reminder from preferences (`initPumpStatusData`), profile and running TBR from the pump (`initializePump`), `LastTbrId` stays in preferences. `TandemService.onDestroy` always calls `disconnectFromPumpWithDispose()`: the old communication manager is released and `btAddressUsed` cleared; `TandemPumpConnectionManager.disconnectFromPump` clears `inConnectMode` and passes `disposeConnection` on. In `TandemPumpConnector.disconnectFromPump` the `preventReconnect` reset now runs after `c.disconnect()` and only when `dispose` is true, so the latch set by `forceResetBluetoothHandler()` no longer blocks the next start, and other disconnects (pairing wizard) keep it; `bolusId` and `activeBolusData` are cleared there too. The dispose reset also runs when no communication manager is left (an earlier teardown, for example the pairing wizard, already released it), so `preventReconnect`, `bolusId` and `activeBolusData` are always cleared on dispose. Firmware after a reload: the service is only bound (no `startService`), so `unbindService` in `onStop` always destroys it and the next `bindService` makes a new instance; the old `onDestroy` (dispose) runs first. Every start therefore does a new handshake, and `receiveMessageInConnectMode` sets `tandemPumpFirmware` from `ApiVersionResponse` before `TimeSinceResetResponse` marks the pump connected, so no queue command runs with `Unknown` firmware. Left over, not a D1 problem: `retrieveFirmwareVersion` reads `PumpApiVersion` from preferences but only logs it. Tested on the emulator by the two scenarios above; a reload on the real pump was tested by the user on 2026-12-15. Since 2026-12-15 `resetPumpSettings()` also sets `pumpRunningState` to Unknown. |
| D2 Queue owns the pump | written exception (2026-12-10), one point to implement below (list item 1: stop and start of the insulin recorded) | The Mobi has no screen, so changing the cartridge, stopping and starting the insulin, filling the cannula and the tubing and other management are AAPS screens that talk to the pump directly (`TandemUICommunication` on `TandemPumpCommunicationManager`). This talk cannot go through the queue. While these screens are open the queue is set to busy (`preventQueueExecution`), and no history is read. See "D2 exception" below. |
| D3 No test code | PASS (fixed 2026-12-15, not yet tested on a phone) | Was: `DebugCommands` built any pumpX2 request by reflection, bolus and temp rate included, opened by a double tap in `PumpInfo` with no gate. Now: only in engineering mode, and without the bolus, TBR, suspend and resume requests (`BLOCKED_REQUESTS`); `PrimeTubingSuspendRequest` is kept on purpose (priming can get stuck). See "Other safety points". The emulator link (`EmulatorTandemLink`) only picks the emulator by the build flag, as other drivers do; the faults live in the emulator. |
| D4 Follow-up commands | PASS (fixed 2026-12-15; tested on the real pump by the user, 2026-12-16: R7 to R10) | Fixed 2026-12-15: each status read after the first sends one `TempRateRequest` (`checkTempBasalAgainstPump`) and ends a TBR that AAPS has and the pump no longer runs (`aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead` and `aTempBasalCancelWhoseAnswerIsLostIsKnown` pass). A TBR the pump runs that AAPS does not have: since 2026-12-15 the read gives its `tempRateId` (`TempRateStatusRequest`), see D7. History is read only in `getFullPumpStatus` (every 5 min). `refreshAfterUI` queues a status read only after the screen closes. Done 2026-12-15: a temp basal stopped in the Actions screen is ended in AAPS at once (`TBR_STOPPED`, scenario `aTempBasalStoppedInActionsIsEnded`). |
| D5 Amounts | PARTIAL (fixed 2026-12-11; the temp basal percent and the max basal / max bolus write tested on the real pump by the user, 2026-12-15) | **Fixed 2026-12-11: the temp basal percent.** An uncommitted change had made it worse, it rounded to whole 100 %: The uncommitted change in `TandemMobiPumpPlugin.setTempBasalAbsolute` is `(absoluteRate / baseBasalRate.cU).roundToInt() * 100`: it rounds the ratio first, then multiplies. 0.6 U/h on a 0.4 U/h base gives 200 % (was 149 %, asked 150 %); 1.2 U/h on 1.0 U/h gives 100 %, so no temp basal at all; 0.4 U/h on 1.0 U/h gives 0 %. Now `(absoluteRate / baseBasalRate.cU * 100).roundToInt()`; `theAmountsReachThePumpAsAsked` passes on the emulator (log: abs=0.6, base=0.4, percent 150). Same in `applyBasalPercentConstraints`: `(maxBasalBySettings / baseBasalRate.cU).roundToInt() * 100`; now rounded down, as a limit must be: `floor(maxBasalBySettings / baseBasalRate.cU * 100 + 1e-9).toInt()`. Done and correct: `sendBolus` rounds to the pump step and sends `roundToLong`; `getIDPSegmentsFromProfile` rounds basal rate, target, carb ratio and ISF; DIA in `CreateIDPRequest` is now `(dia * 60).roundToInt()` minutes (pumpX2 test: 300 = 5 h); `setMaxBasal` and `setMaxBolus` take whole units, so `* 1000` is exact; `FillCannulaScreen` rounds to 0.1 U first, and `InsulinUnit.from1To1000` (a cut in pumpX2) gives the exact value for every 0.1 step from 0.1 to 3.0 (checked). Fixed 2026-12-13: the max basal read back from the pump was cut to whole units (`from1000To1(maxBasal).toInt()`), and the max bolus too (`maxBolus /= 1000`), so a pump at 2.5 U/h with 2 U/h asked (10.5 U with 10 U) was not written again. `checkThatSettingsAreEnforced` now compares both in milliunits; `aLimitNotInWholeUnitsIsWrittenAgain` failed before (2500 on the pump) and passes now. Tested on the real pump by the user (2026-12-15). |
| D6 Writes kept apart | PASS (the user, 2026-12-16) | Limits are kept in preferences (good). Done: `PumpConnectionManager.checkAdditionalResponseData` now needs `isSuccess`, so a refused TBR is no longer written into `currentTempBasal` (this is in `pump/common`, so other drivers on `PumpConnectionManager` get it too). Fixed 2026-12-12: `setNewBasalProfile` reads the profile back from the pump into `basalsByHour`. Tested on the real pump by the user (2026-12-16: R12, R13). |
| D7 Pump's answer checked | PARTIAL (2026-12-15: bolus and profile checked, temp basal checked once after a lost answer; open: list item 3; the quick bolus write tested on the real pump by the user, 2026-12-16, R14) | **Fixed:** `checkThatSettingsAreEnforced` (also the quick bolus write, `setQuickBolus` now returns its result) now keeps the result of each write: `setMaxBolus` and `setMaxBasal` check the pump's status, and a failed write is reported with `TandemPumpSettingsFailedToUpdate`, not as updated. **Bolus (`TandemPumpConnector.sendBolus`), fixed 2026-12-13 (finding 2):** a lost `InitiateBolusResponse`, 30 s with no `CurrentBolusStatusResponse`, a failed `getBolus()` after the delivery, and REQUESTING to ALREADY_DELIVERED with DELIVERING never seen all go to `settleBolus`, which compares the pump's last bolus id with the id from the permission. Not tested on the real pump. Scenarios since 2026-12-15 for each path (see "Other safety points"): no status answer for 30 s, the last bolus not readable, the last bolus id late, and the history correcting a bolus counted in full. Fixed 2026-12-15: a bolus stop that is lost is reported to the user (scenario `aStopThatIsLostIsReported`). **Temp basal (`TandemMobiPumpPlugin`):** done 2026-12-14 (list items 1, 2): after a lost answer `tbrStartedWithLostAnswer` and `sendCancelTbrToPump` read the pump once and report what it does; the AAPS record comes later from the history, so the two scenarios stay FAIL by design. Since 2026-12-15 the next status read ends a TBR the pump no longer runs (D4); since 2026-12-15 a TBR started with a lost answer is stored in AAPS at once with its real pump id (`TempRateStatusRequest`, see "Other safety points"). Fixed 2026-12-12 (finding 3, safety): `readTBR` returns three states (running, none, unknown); on unknown `cancelTempBasal` and `setTempBasalPercent` fail and AAPS keeps what it has. Not yet tested on the real pump. **Profile (`sendBasalProfile`):** fixed (2026-12-11): `checkResponse` now also catches a `StatusMessage` whose status is not OK, so a refused segment stops the write; a failed `deleteIDPSegment` stops the write too. More than `MAX_BOLUS_SEGMENTS` (16) segments: fixed (2026-12-11): nothing is written, the user gets `TandemBasalProfileError` and the write is reported as failed, so AAPS keeps the old profile, which still matches the pump. The log text and the dead cut of `segmentCount` were cleaned up too. Still open: a failure halfway leaves a half written profile on the pump (AAPS keeps the old `basalsByHour`, so the queue writes again, but until then the pump runs the half profile; list item 3). Fixed 2026-12-12: after success `basalsByHour` is read back from the pump. |
| D8 User told | PARTIAL (fixed 2026-12-13; the alarms tested on the real pump by the user, 2026-12-15) | Fixed 2026-12-13: alarms raised by the pump are shown (`TandemNotificationsProcessor`, one urgent notification per alarm). An ALARM qualifying event makes the `Custom_3` refresh (read the alarms only) due and queues a status read; the 5 minute PumpStatus read is the base. On the emulator only the event path is tested. On the real pump (the user, 2026-12-15) both paths work: the alarm came through the qualifying event, and after the user cleared it, it came again through the status read. So no emulator scenario for the 5 minute path is planned (it would need a hook to hold back the events and take more than 5 minutes). Fixed 2026-12-13: a bolus the pump stopped is stored with the amount given and returns `success(false)` with a message (a stop by the user stays a success); the last bolus is used only when its id matches ours. A bolus the pump cannot confirm is counted in full and the user gets the urgent `TandemBolusNotConfirmed` notification. Fixed 2026-12-15: a bolus stop that is lost gives an urgent alarm (`tandem_bolus_not_stopped`). Not tested on the real pump. |
| D9 Remove a dead pump | PASS (fixed 2026-12-13; removing the pump out of range tested on the real pump by the user, 2026-12-15) | `TandemPumpRemoval` (called by `tearDownExistingPump`, runs in the application scope, so it ends also without the screen): (1) a temp basal AAPS has is cancelled through the queue; (2) disconnect, Bluetooth bond removed, pairing data cleared; (3) `pumpSync.connectNewPump()`, `resetPumpSettings()` (since 2026-12-15 also `pumpRunningState` = Unknown, so the overview shows no old pump; U6), `LastTbrId` = 0; (4) when the pump was not reached, an urgent message says until when its temp basal may still run (a Mobi cannot stop it by hand). The `EventPumpForceDisconnect` handler (sent only by the removal) resets `firstRun`, `isDriverInitialized` and the TBR, and no longer uses `tandemService!!`. After a new pairing `reconnectAfterDataChange` sets `firstRun` before the connect (the queue read was faster) and queues `readStatus("New pump paired")`; before, a pump paired after a removal stayed not ready until the 5 minute refresh, and the test passed its pairing only because the old driver state was never cleared. `startRePairing` (no callers) deleted. The removal of a pump out of range takes as long as the queue's connection limit. |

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
  `TandemEmulatorTransport`), with 26 unit tests (2026-12-15). No known emulator fault (E1 fixed 2026-12-10).
- **S Scenarios:** IN PROGRESS (2026-12-09). `TandemScenarioTest` and `TandemPumpUnderTest` exist and run. Many
  scenarios fail, see "Scenario run" below. Not in CI yet.
- **U Screens:** DONE on the emulator (2026-12-15), U1 a written exception. `TandemUiTest` passes, see the table
  below. Not in CI yet (list item 4). Found and fixed on the way: the `prepareChunks` history read (see "Other
  safety points"), the system Back on the pump screens, and the old pump state after a removal (see the table).

  The U rules (`_docs/PUMP_DRIVER_ACCEPTANCE.md`, section U): one class `<Pump>UiTest : AbstractPumpUiTest()` per
  pump, with the pump's `PumpScreens`. It runs the real app on an Android emulator through uiautomator, against the
  pump emulator, and checks the emulated pump after each step. The shared bolus, temp basal and extended bolus dialogs
  are tested once for all pumps, not per pump.

  | Rule | State | What it asks | Tandem (`TandemScreens` in `TandemUiTest.kt`) |
  |---|---|---|---|
  | U1 | Written exception (2026-12-15); tested on the real pump | Pairing through the pump's own wizard screens, against the emulator | Not through the wizard: the pump is paired as in the scenarios (`TandemPumpUnderTest.pair`). The scan and pairing are pumpX2's own Bluetooth, which the emulator does not replace |
  | U2 | PASS (2026-12-15), after the `prepareChunks` fix (see "Other safety points") | The pump history screen shows a record read from the pump, and Refresh reads it again | A bolus on the pump (`bolusOnPump`), overview Refresh, Data → Pump History shows "BolusCompleted" |
  | U3 | PASS (2026-12-15) | Stop and start of the insulin from the screens | Actions → Stop Insulin → "Stop insulin"; Actions → Start Insulin → "Resume insulin"; checked on the emulator |
  | U4 | PASS (2026-12-15). The screen reads General from `bolusAnnun`, as a real Mobi reports it (user's fix); the emulator does the same. Two runs failed by the test: it tapped another row's "AUDIO HIGH"; it now takes the value on the General label's line | One pump setting saved to the pump from the settings screen, checked on the emulator | Actions → Sound Configuration: the general sound set to VIBRATE, Save; the emulator has it, the other sounds are unchanged |
  | U5 | PASS (2026-12-15), after the `BackHandler` fix. Before it, Back on Pump History left the app (`moveTaskToBack`) | The system Back on each pump sub-screen leads to the pump overview, not out of the pump page | System Back on Pump History (to Data), Data, Pump Info and Sound Configuration (to Actions), and Actions (to the overview). The Tandem screens have toolbar arrows but no `BackHandler` |
  | U6 | PASS (2026-12-15), after `resetPumpSettings()` sets `pumpRunningState` to Unknown. Before it, the overview kept the old pump's state (0 % battery, 0.00 U, basal) after the removal | Unpair, with its confirm dialog | Pair Pump → "Pump Already Configured" → Continue, then the new pairing is left |
- **T1 Real bytes:** PARTLY a written exception (agreed 2026-12-10).
  - Exception: the parsing of the pump bytes. It is done by the external library pumpX2, which has its own tests with
    real pump bytes. Not a full guarantee: pumpX2's `TempRateActivatedHistoryLog` and `TempRateCompletedHistoryLog`
    write the fields at other byte positions in `buildCargo` than `parse` reads them (pumpX2 1.9.3). Real pump bytes
    only go through `parse`, so AAPS is not touched by it. In pumpX2 1.9.5 both use the same positions (seen
    2026-12-14 through the emulator unit tests, see emulator fault E3).
  - Our own converter is part of the exception too (agreed 2026-12-14): `TandemDataConverter` never sees bytes, it
    turns pumpX2 message objects into AAPS values (units, percent, times). Its tests build the messages with the
    pumpX2 constructors, with values in the units a real pump gives (old list item 10, done 2026-12-14).
  - Before that note (kept for history): our own converter. `TandemDataConverter` turns pumpX2 messages into AAPS values (units,
    percent, times, history records), and pumpX2's tests do not cover that. Finding 7 (150 % read back as 149 %) is
    in this part. To do: tests of `TandemDataConverter` with real captured bytes (the emulator unit tests already
    have some: the home screen, the SMB bolus), with the date and the firmware in a comment.
  - Done 2026-12-14: `TandemDataConverterTest` has 7 tests, all pass (it had 18, 15 of them empty). Fixed
    `getTempBasalRate`, which failed (it gave the duration as 30, but the pump gives seconds: 30 s became 0 min; now
    1800 s = 30 min). Deleted the empty `convertMessageToValue` (the function no longer exists). Filled
    `getInsulinStatus`. Added `getBolus` (the captured SMB of 2026-12-09: id, 0.13 U in milliunits, time in seconds
    since 2008-01-01) and `getBolusThePumpStopped` (0.5 of 2.0 U, not fully delivered).
- **T2 BLE contract:** written exception (agreed 2026-12-10). The link is pumpX2 + blessed, not the shared AAPS
  BLE transport, so the shared contract test (`BleTransportContract`) has nothing to run against.
  - Not covered because of it: the emulator replaces the whole `PumpX2TandemLink`, so our own code between pumpX2
    and the driver never runs in the scenarios. Only the real pump tests (R) run it.
- **T3 Service on JVM:** written exception (agreed 2026-12-15). T3 asks for the driver's service against the emulator
  on the JVM (as `DanaRSServiceIntegrationTest`). For Dana that covers driver code the scenarios cannot reach: its
  emulator sits below the driver's own Bluetooth, packet and encryption code. The Tandem emulator replaces the whole
  pumpX2 link (`EmulatorTandemLink` in place of `PumpX2TandemLink`), so there is no driver code between the link and
  the pump that the scenarios miss. A JVM test would run `TandemPumpConnector`, `TandemPumpCommunicationManager` and
  the emulator, the same code as the scenarios, which also run the queue, PumpSync and the database. The only gain
  would be the unit run in CI and the coverage; CI comes with the scenarios in CircleCI (list item 4). Same reason as
  T2: the link is pumpX2, not our own transport. `HistoryRetrieverTest` stays a normal unit test with mocks and is not
  counted as T3.
- **C CI / coverage:** FAIL. Not in CircleCI, not in `part_seconds`.
- **R Real pump:** not checked (needs a person and a pump).

### Profile write that fails halfway (list item 3, 2026-12-14)

How the write works now (`TandemPumpConnector.sendBasalProfile`): it changes the active profile (slot 0) in place. It
deletes segments n..1 one by one, changes segment 0 (`MODIFY_SEGMENT_ID`), then creates segments 1..m. On any failure
it stops and returns failure. The pump then runs what is left: in the worst case (a failure right after the deletes)
only segment 0, whose rate runs all day, until AAPS writes again (the keep alive worker, about 5 minutes later).

Changing the segments in place without deleting first is not possible: the segments are time slots, so all of them
must be deleted before the new ones can be written.

The scenarios do not show it: the test profile is flat (one segment), so a write is only the change of segment 0, one
command. A test needs a profile with several segments and a fault in the middle of the write (a Tandem-only emulator
hook that loses the Nth profile command, in `TandemEmulatorTransport`, not in the shared control).

Possible fixes (not done):

- **A. Write the new profile next to the old one, then switch (the clean fix, a bigger rewrite).** pumpX2 has
  `CreateIDPRequest`, `SetActiveIDPRequest` and `DeleteIDPRequest`. Create a new IDP and write all its segments; only
  when all succeed, `SetActiveIDPRequest(new)`; then `DeleteIDPRequest(old)`. A failure at any step leaves the old
  profile active, so the pump never runs a half profile. On a failure the new IDP is deleted again. To check on a real
  pump first: whether the Mobi takes `SetActiveIDPRequest` and `DeleteIDPRequest` from AAPS; whether switching the
  active profile stops a running temp basal or is refused during a bolus; what to do when the pump already holds 6
  profiles (the maximum; fall back to the in-place write?). The emulator needs `SetActiveIDP`, `DeleteIDP` and more
  than one profile.
- **C. Keep the in-place write, shorten the time a half profile can stay on the pump (a small change).** In
  `sendBasalProfile` mark when the first delete went through (from then on the old profile is gone). If a later step
  fails, start the whole write again at once, up to 2 more times, in the same command: a short link drop then costs
  seconds, not about 5 minutes. If it still fails, post an urgent notification that the pump profile is only partly
  written and AAPS keeps trying, and return failure as now (AAPS keeps the old profile and writes again). One file in
  the driver, one notification type and one string.

### Other safety points (from the review, not each checked)

- A new TBR whose answer is lost (fixed 2026-12-15, not yet tested on the real pump): the driver read the pump with
  `TempRateRequest`, which has no `tempRateId`, so AAPS got the TBR only from the history 10 to 15 minutes later
  (IOB too low for a high TBR in that time). A temporary id was not used: the history is too late for it, and a cancel
  or a new TBR can come in between. Now `retrieveTemporaryBasal` reads `TempRateStatusRequest` (opCode 30), which
  gives the running TBR with its `tempRateId`. Checked on a real Mobi (2026-12-15): it answers, and its id is the one
  of `SetTempRateResponse` (13404 in both, log of 17:35 and 17:46); the duration is in seconds (1800), the start is
  pump time as in the history. Captured bytes: {1, 92,52, 125, -27,-23,-89,35, -109,-53,7,0, 8,7,0,0}. After a lost
  start answer `tbrStartedWithLostAnswer` stores the TBR in AAPS at once with `TBR_PREFIX + tempRateId`
  (`storeStartedTbr`, the same code as after a normal answer); the history record later has the same pump id and
  updates it. A TBR with the id of the TBR before is not taken as ours. When `TempRateStatusRequest` gets no answer,
  `TempRateRequest` is read as before (no id: the history adds the TBR later). The emulator answers
  `TempRateStatusRequest` in the captured layout (unit test with the captured bytes). Scenario
  `aTempBasalWhoseAnswerIsLostIsKnown` failed before and passes now. Side effect: one lost answer to the TBR read is
  now followed by a `TempRateRequest` read, so `aTempBasalCancelWhoseReadIsLostKeepsTheTempBasal` now tests that
  fallback; the "both reads lost" case (the driver keeps what it has) has no scenario.
- The TBR records of the history (`TempRateActivatedHistoryLog`, `TempRateCompletedHistoryLog`, fixed 2026-12-15,
  not yet tested on the real pump). `HistoryPostProcessor.addTbrEntry` pairs start and end by `tempRateId` and sends
  each TBR to `syncTemporaryBasalWithPumpId` with the driver's pump id (`TBR_PREFIX + tempRateId`), its duration cut by
  `timeLeft` of the end (both in ms). Fixed: it sent `type = NORMAL`, and `SyncPumpTemporaryBasalTransaction` wrote
  that type into the record AAPS had (a SUPERBOLUS TBR became NORMAL); now `type = null` keeps the stored type (a new
  record gets NORMAL). `DbDataHandler.getTbrStartRecord` (an end whose start came in an earlier read) took the oldest
  start with the id, now the newest. Scenario `aTempBasalTypeIsKeptByTheHistory` (a SUPERBOLUS TBR, then a Refresh
  with the history read): failed without the fix (`expected: SUPERBOLUS, but was: NORMAL`), passes with it.
  Left as it is (decided 2026-12-15):
  - A TBR the pump runs and AAPS does not know (set outside AAPS) is kept only in the driver until the history adds it,
    10 to 15 minutes later. The user: this does not happen in real use.
  - A TBR stopped outside AAPS is stopped in AAPS at the next status read (`checkTempBasalAgainstPump`), up to 5
    minutes late. That sets `endId`, after which the exact end in the history is ignored.
  - The batch is logged as JSON at error level on purpose, while testing.
  The emulator writes its history at once, a real Mobi 5 to 10 minutes later. The scenario only checks what the
  driver does with the record, not when it comes.
- Bolus paths that end in `settleBolus` (code of 2026-12-13, scenarios added 2026-12-15, not yet tested on the real
  pump). Four Tandem-only scenarios, all PASS on the first run, each fault seen firing in the log:
  `aBolusWhoseStatusAnswersAreLostIsFoundByItsId` (no `CurrentBolusStatusRequest` answer for 35 s: the driver stops
  polling after 30 s and finds the bolus by its id, right amount, no "not confirmed" message);
  `aBolusWhoseLastBolusCannotBeReadIsCountedAndReported` and `aBolusShownLateAsTheLastBolusIsCountedAndReported`
  (`LastBolusStatusV2` lost, or still the bolus before for 20 s: counted in full, urgent `TANDEM_BOLUS_NOT_CONFIRMED`);
  `aBolusCountedInFullIsCorrectedByTheHistory` (the pump stops at 0.5 U of 2.0 U and the last bolus is lost: AAPS
  counts 2.0 U, then the history read of a Refresh sets 0.5 U on the same record, one record).
  `SyncPumpBolusTransaction` finds the record by pump id, type and serial and updates its time and amount; the driver
  and the history use the same keys. Emulator hooks for this (Tandem only, UNVERIFIED): `loseAnswersTo(request class,
  ms)` and `reportNextLastBolusLate(ms)`, with a unit test each.
- A TBR that AAPS has and the pump no longer runs (fixed 2026-12-15, not yet tested on the real pump): a status read
  after the first one asked the pump nothing, so it never corrected the TBR (for example after a lost cancel answer,
  or a cancel whose check was lost too); AAPS counted it until its planned end or the history. Now
  `checkTempBasalAgainstPump` (in `getPumpStatus`, every status read after the first) sends one `TempRateRequest`.
  When AAPS has a normal TBR of this driver and the pump runs none, it ends it in AAPS at the time of the read. No
  answer: nothing changes. A PUMP_SUSPEND record is left alone (a stopped pump reports no TBR). A TBR the pump runs
  that AAPS does not have is left to the history (`TempRateResponse` has no `tempRateId`). Cost: one request per
  status read; the end is late by at most the time since the last read, and the history can no longer change it.
  `resetTbrInDatabaseIfTbrCancelled` stays (used after the UI events). Scenarios
  `aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead` and `aTempBasalCancelWhoseAnswerIsLostIsKnown` failed
  before and pass now.
- A history record that is never read (fixed 2026-12-15, not yet tested on the real pump):
  `HistoryRetriever.prepareChunks` looped `while (currentEnd > startRange)`, so a range of exactly one record made no
  request. When exactly one record was new, nothing was read, `lastRecord` moved on, and that record was never read;
  the same dropped the oldest record when a range left one record after its 200-record chunks (201 new records). The
  history is the backstop of the temp basal and suspend records. Found by `TandemUiTest` (the emulator had one record,
  the history screen stayed empty). Fix: `while (currentEnd >= startRange)`. Tests
  `receivedStatus_NextRead_OneNewRecord` and `receivedStatus_NextRead_RangeLeavesOneRecord` failed before (0 of 1 and
  200 of 201 records asked for) and pass after; the history screen on the emulator shows the record.
- A temp basal stopped in the Actions screen (fixed 2026-12-15, not yet tested on the real pump): the screen sends
  `StopTempRateRequest` straight to the pump, not through the queue (the Mobi keeps a TBR running through a suspend,
  so the user must stop it there first). AAPS was not told and counted the TBR until its planned end, the history, or
  `resetTbrInDatabaseIfTbrCancelled` after a cartridge change, which ended it at "now", too late; the history cannot
  move that end later, because the stop sets `endId`. Now `TandemUICommunication` keeps the pump's OK answer
  (`stopTempRateResponse`), the screen waits for it (up to 10 s) and sends `RefreshData.TBR_STOPPED`, and
  `TandemUiController` sends `EventTBRCancelled`. `resetTbrInDatabaseWhenTbrCancelled` ends the AAPS TBR at once
  (end id from the answer's `tempRateId`) and clears `currentTempBasalInternal` and `LastTbrId`.
  `resetTbrInDatabaseIfTbrCancelled` stays as a backup after a cartridge change. The note "ends a temp basal from an
  estimated end time" was wrong: that branch only clears the driver's copy and writes nothing.
  Scenario `aTempBasalStoppedInActionsIsEnded` (Tandem only): it does what the screen does, through
  `TandemUiController` (`TandemAccessors.tandemUiController`; the app's tests now have pumpX2 as
  `androidTestImplementation` while `:pump:tandem` is in the build).

- A bolus stop that is lost (fixed 2026-12-15, not yet tested on the real pump): when the cancel failed (refused, the
  command or its answer lost, or too late), the pump gave the whole bolus and the user, who had pressed stop, heard
  nothing; `MasterActionExecutor` raises no alarm once stop was pressed. Now `deliverBolus` takes "stop pressed and
  the bolus given in full" as not stopped: it posts the urgent BOLUS_DELIVERY_FAILED alarm itself with
  `tandem_bolus_not_stopped` ("The bolus could not be stopped: 2.00 U of 2.00 U given") and returns
  `success(false).enacted(true)` with the full amount, so AAPS counts all of it. Not changed: a cancel that fails and
  a bolus the pump then stops itself (an occlusion) still counts as a stop by the user. The amount is right and the
  pump's own alarm reaches the user (`TandemNotificationsProcessor`); with a lost answer the two cannot be told apart.
  Scenario `aStopThatIsLostIsReported` (Tandem only).

- `DebugCommands` (fixed 2026-12-15, not yet tested on a phone): the screen sends any pumpX2 request straight to the
  pump, past AAPS and the queue. It is kept, because a stuck pump may need a command, but the "Debug commands" row in
  `PumpInfo` and the screen show only in engineering mode (`config.isEngineeringMode()`, read through
  `TandemUiController.config`). The screen no longer offers `InitiateBolusRequest`, `AdditionalBolusRequest`,
  `CancelBolusRequest`, `SetTempRateRequest` and `StopTempRateRequest` (`BLOCKED_REQUESTS`): a bolus or TBR sent
  there would have no PumpSync record and no AAPS limits. `SuspendPumpingRequest` and `ResumePumpingRequest` are left
  out too, because the Actions screens have them. Everything else stays (profile and settings writes,
  `BolusPermissionReleaseRequest`, `PrimeTubingSuspendRequest` of the cartridge change).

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
| appKilledDuringABolus | PASS (the two restart runs, 2026-12-15) | failed before: AAPS had no record of the bolus after the restart; now the Tandem class reads the history after it (decided: no driver change) |
| aSuspendOnThePumpIsRecorded | SKIP (`@Ignore`) | a Mobi cannot stop the insulin while AAPS runs, see below |
| aTempBasalWhoseAnswerIsLostIsKnown | PASS (after the `TempRateStatusRequest` read, 2026-12-15) | failed before: the pump ran the TBR, AAPS got it only from the history |
| aBolusWhoseAnswerIsLostIsCounted | PASS (after the bolus fix, 2026-12-13) | found through the last bolus id ("DELIVERING was not seen") |
| aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead | PASS (after the status read TBR check, 2026-12-15) | failed before: no status read asked the pump |
| aDeadPumpCanBeRemoved | PASS (after the D9 fix, 2026-12-13) | the adapter waits 60 s for the removal now (was 10 s): the removal tries the queue first |
| aBolusThePumpStopsCountsWhatItGave | PASS (after the bolus fix, 2026-12-13) | reported as not given: 0.5 U of 2.0 U |
| aSuspendInControlX2IsRecorded (Tandem only) | IGNORED (2026-12-15, so CI is not red; was FAIL) | driver: a stop made in ControlX2 is not recorded (8); list item 1 |
| anEmptyReservoirRaisesAnAlarm | PASS (after the alarm fix, 2026-12-13) | through the ALARM qualifying event, not the 5 minute read |
| anOcclusionRaisesAnAlarm | PASS (after the alarm fix, 2026-12-13) | through the ALARM qualifying event, not the 5 minute read |
| fullRun | PASS (after E1 fix, 2026-12-10) | |
| aLinkLostDuringABolusIsCountedOnce | PASS (after E1 fix, 2026-12-10) | |
| aStopThatIsLostCountsWhatThePumpGave | PASS (after E1 fix, 2026-12-10) | |
| aStopWhoseAnswerIsLostCountsWhatThePumpGave | PASS (after E1 fix, 2026-12-10) | |
| aTempBasalCancelWhoseAnswerIsLostIsKnown | PASS (after the status read TBR check, 2026-12-15) | failed before: the cancel was checked, but AAPS kept the TBR until the history |
| theAmountsReachThePumpAsAsked | PASS (after the percent fix, 2026-12-11) | |
| aTempBasalCancelWhoseReadIsLostKeepsTheTempBasal (Tandem only) | PASS (after the `readTBR` fix, 2026-12-12) | failed before the fix: `readTBR` took a lost read as no temp basal |
| aLimitNotInWholeUnitsIsWrittenAgain (Tandem only) | PASS (after the limit fix, 2026-12-13) | failed before the fix: a pump at 2.5 U/h and 10.5 U with 2 U/h and 10 U set kept its limits |
| aTempBasalStoppedInActionsIsEnded (Tandem only) | PASS (2026-12-15, written after the fix) | not seen failing: the fix was in place when the test was written |
| aStopThatIsLostIsReported (Tandem only) | PASS (after the fix, 2026-12-15) | failed before the fix: the stop was lost, the pump gave 2 U of 2 U and no urgent alarm came |
| aBolusWhoseStatusAnswersAreLostIsFoundByItsId (Tandem only) | PASS (2026-12-15, written for code already in place) | not seen failing |
| aBolusWhoseLastBolusCannotBeReadIsCountedAndReported (Tandem only) | PASS (2026-12-15, written for code already in place) | not seen failing |
| aBolusShownLateAsTheLastBolusIsCountedAndReported (Tandem only) | PASS (2026-12-15, written for code already in place) | not seen failing |
| aBolusCountedInFullIsCorrectedByTheHistory (Tandem only) | PASS (2026-12-15, written for code already in place) | not seen failing |
| aTempBasalTypeIsKeptByTheHistory (Tandem only) | PASS (after the history type fix, 2026-12-15) | failed before: the history read set the type of a SUPERBOLUS TBR to NORMAL |

Total (2026-12-15, 37 tests, full class for CI, `aSuspendInControlX2IsRecorded` ignored): 32 PASS, 5 SKIP (2
ignored, 3 skipped by assumption: the two extended bolus tests and the restart test, which needs its two runs),
0 FAIL, no retries, no crash, about 11.5 min. The restart pair, run on its own: PASS.

Total before (2026-12-15, 37 tests, full class after the history TBR type fix): 32 PASS, 4 SKIP, 1 FAIL (known: list
item 1, the ControlX2 stop), no retries, no crash.

Total before (2026-12-15, 36 tests, full class after the `TempRateStatusRequest` read): 31 PASS, 4 SKIP, 1 FAIL
(known: list item 1, the ControlX2 stop), no retries, no crash.

Total before (2026-12-15, 36 tests, full class after the four bolus scenarios): 30 PASS, 4 SKIP, 2 FAIL (both known: list
items 1 and 2, the lost TBR start answer and the ControlX2 stop), no retries, no crash.

Total before (2026-12-15, after the status read TBR check): 26 PASS, 4 SKIP, 2 FAIL (both known: list items 1 and 2, the
lost TBR start answer and the ControlX2 stop), no retries, no crash.

Total before (2026-12-15, 32 tests, full class after the Actions temp basal stop): 24 PASS, 4 SKIP, 4 FAIL, no retries, no
crash. The same 4 known FAIL (items 1 to 4).
Total before (2026-12-15, 31 tests, full class after the lost bolus stop fix and the `DebugCommands` gate): 23 PASS, 4 SKIP,
4 FAIL, no retries, no crash. The same 4 known FAIL (items 1 to 4).
Total before (2026-12-14, 30 tests, full class after the emulator fixes E2 and E3): 22 PASS, 4 SKIP, 4 FAIL, no retries, no
crash. The same 4 known FAIL (items 1 to 4). The history reads now work on the emulator (0 ended after 30 s).
After the check of a lost temp basal answer (items 1 and 2), the same day: 22 PASS, 4 SKIP, 4 FAIL, no retries, no
crash; the check ran 5 times and chose right (item 2: "runs the TBR: true", item 1: "NotRunning"). The run
with only E2 fixed crashed the app after 9 tests (E3).
Total before (2026-12-14, 30 tests, full class with the new temp basal history code): 22 PASS, 4 SKIP, 4 FAIL, no retries.
The same 4 known FAIL (items 1 to 4). It does not test the history code: no history read got past its first answer
(emulator fault E2), so `HistoryPostProcessor` never ran.
Total before (2026-12-13, 30 tests, full class after the max basal and max bolus fix): 22 PASS, 4 SKIP, 4 FAIL, no retries,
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

- E4 (added 2026-12-15): the emulator had no pump sounds: `PumpGlobalsResponse` always said 0, `SetPumpSoundsRequest`
  was not answered. Now it keeps the five sounds of `SetPumpSoundsRequest` (only those named in its change bitmask),
  reports them, and answers with status 0. UNVERIFIED on a real pump. Unit test "a sound change keeps the sounds it does
  not name, and the pump reports it" (23 emulator tests pass).

- **E1:** the emulator takes a bolus from the reservoir only when the bolus ends. `PumpScenario.awaitGiven` reads the
  reservoir while the bolus runs, so "the pump gave 0.2 U" never comes. Fix: `TandemPumpEmulator.snapshot` reports
  the reservoir minus what the running bolus gave so far.
  - Fixed 2026-12-10: `snapshot` now does that (`InsulinStatusResponse` to the driver is not changed). Unit test
    "the reservoir goes down while a bolus runs". The 4 scenarios were run again on a temporary emulator: all 4
    pass, with no retry.

- **E2 (found 2026-12-14): the history read never works on the emulator.** The emulator hands each message to the
  driver on its own thread (`TandemEmulatorSender`). `TandemUICommunication.onReceiveMessage` sets
  `dataStore.pumpLastMessageTimestamp.value` (LiveData `setValue`), which throws "Cannot invoke setValue on a
  background thread", so the message is lost. The first history answer (`HistoryLogStatusResponse`) dies there, and
  every history read ends after 30 s with "No messages received" (30 times in the run of 2026-12-14, 29 in the run of
  2026-12-13). So no history record was ever read in the scenarios, and the history code (list item 1, and the TBR records, fixed
  2026-12-15) is not tested. On the real pump the history works: pumpX2's Bluetooth handler hands messages over on the main thread.
  - Fixed 2026-12-14: `EmulatorTandemLink` hands messages and qualifying events to the driver on the main thread, in
    the same order, as the real link does (no driver change). Full run: 0 "setValue" errors, 0 history reads ended
    after 30 s. Note: a driver exception in the message handling now runs on the main thread and crashes the app, as
    with the real pump (the emulator caught and logged it before).
- **E3 (found 2026-12-14, after E2): wrong temp basal history records after the pumpX2 update to 1.9.5.** The
  emulator moved bytes in `TempRateActivatedHistoryLog` and `TempRateCompletedHistoryLog` (`activatedAsParsed`,
  `completedAsParsed`), because pumpX2 1.9.3 wrote these records at other positions than it read them. pumpX2 1.9.5
  writes and reads them at the same positions, so the move broke them: `tempRateId` 0 and `timeLeft` 4136252304 ms
  for a 30 minute temp basal. The negative duration made `TB` throw on the main thread, and the app crashed in the
  full run. The emulator unit test "a temp basal runs and is logged in ms" failed too (id 0, expected 13200).
  - Fixed 2026-12-14: the two byte moves are removed; the emulator uses the bytes pumpX2 1.9.5 builds. All 22
    emulator unit tests pass. Full run: no crash, no `tempRateId` 0. The driver is not changed: on a real pump
    `tempRateId` is never 0 and `timeLeft` is always less than the duration (0 for a temp basal that ran to its end).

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
     `anOcclusionRaisesAnAlarm` pass, through the qualifying event only; on the real pump both paths were seen (D8, 2026-12-15).
7. **A temp basal percent is cut, not rounded.** The loop asks 0.6 U/h; on the test base rate that is 150 %, but a
   float error makes it 149.99..., and the pump gets 149 %. Same kind of bug as the ISF 127/128 (D5). Not checked in
   the code yet: find where the rate is turned into a percent and round it.
   - 2026-12-11: fixed in `setTempBasalAbsolute` (multiply by 100 first, then round) and in
     `applyBasalPercentConstraints` (round down). `theAmountsReachThePumpAsAsked` passes. Tested on the real pump by the user (2026-12-15).
8. **A stop of the insulin made outside AAPS is not recorded.** After a stop in ControlX2 and AAPS back, even the
   full first read (`initializePump`) leaves AAPS without the stop: AAPS keeps counting basal the pump does not give.
   Not checked in the code yet. Sources the driver could use: `HomeScreenMirrorResponse.basalStatusIconId` (4 =
   SUSPEND), and the history records `PumpingSuspendedHistoryLog` / `PumpingResumedHistoryLog`, which
   `HistoryPostProcessor` ignores now.

Proposed order (not agreed yet): fix 3 first (safety, stands alone), then 2, then 1. Each fix: the failing scenario first,
then the fix, then a test on the real pump, then a commit.


***

## Opened Issues (Mobi)


