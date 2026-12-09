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

### D. Driver rules

| Rule | Result | Main problem |
|---|---|---|
| D1 Start/stop | PASS (code review, not tested) | Done: `onStart` makes a new `coroutineScope` before `super.onStart()`; `onStop` resets `firstRun`, `isDriverInitialized`, the TBR (`clearTbr`) and calls `resetPumpSettings()`, which clears `tandemPumpFirmware`, `settings`, `featuresV1`/`featuresV2`, `tandemPumpVersion`, `tandemAlerts`/`tandemAlarms`, `tandemLastBolus`, `tandemSiteReminder`, `apiVersionResponse`, `currentTempBasalInternal`, `preventQueueExecution` and the semaphores (`clearSemaphore()`). What must survive is loaded again on start: serial and site reminder from preferences (`initPumpStatusData`), profile and running TBR from the pump (`initializePump`), `LastTbrId` stays in preferences. `TandemService.onDestroy` always calls `disconnectFromPumpWithDispose()`: the old communication manager is released and `btAddressUsed` cleared; `TandemPumpConnectionManager.disconnectFromPump` clears `inConnectMode` and passes `disposeConnection` on. In `TandemPumpConnector.disconnectFromPump` the `preventReconnect` reset now runs after `c.disconnect()` and only when `dispose` is true, so the latch set by `forceResetBluetoothHandler()` no longer blocks the next start, and other disconnects (pairing wizard) keep it; `bolusId` and `activeBolusData` are cleared there too. The dispose reset also runs when no communication manager is left (an earlier teardown, for example the pairing wizard, already released it), so `preventReconnect`, `bolusId` and `activeBolusData` are always cleared on dispose. Firmware after a reload: the service is only bound (no `startService`), so `unbindService` in `onStop` always destroys it and the next `bindService` makes a new instance; the old `onDestroy` (dispose) runs first. Every start therefore does a new handshake, and `receiveMessageInConnectMode` sets `tandemPumpFirmware` from `ApiVersionResponse` before `TimeSinceResetResponse` marks the pump connected, so no queue command runs with `Unknown` firmware. Left over, not a D1 problem: `retrieveFirmwareVersion` reads `PumpApiVersion` from preferences but only logs it. Still to do: test a driver reload (settings import) on a device or emulator, or in the scenario test. |
| D2 Queue owns the pump | FAIL | Screens send commands directly through `TandemUiController.sendPumpCommands` / `TandemUICommunication.sendCommand`, not the queue: suspend/resume (`StartStopInsulinScreen`), `FillCannulaScreen`, `ChangeCartridgeScreen`, `FillTubingScreen`, `DismissNotificationRequest`. `sendCommand` swaps the shared `communicationListener`, so UI and history traffic can take each other's answers. |
| D3 No test code | FAIL | `DebugCommands` builds any pumpx2 request by reflection (`constructor.newInstance`), bolus and temp rate included. Opened by a double tap in `PumpInfo`, no engineering-mode gate. |
| D4 Follow-up commands | FAIL | Nothing is queued after a command; `readPumpHistoryAfterAction` is commented out. History is read only in `getFullPumpStatus` (every 5 min). `refreshAfterUI` queues a status read only after the screen closes. |
| D5 Amounts | PARTIAL | Done: `sendBolus` rounds to the pump step (`determineCorrectBolusSize`) and sends `roundToLong`; `TandemDataConverter.getIDPSegmentsFromProfile` rounds basal rate, target, carb ratio and ISF. Still cut: `setTempBasalAbsolute` (`unroundedPercentage ... .toInt()`), `applyBasalPercentConstraints` (`percent.toInt()`, and `maxBasalBySettings / baseBasalRate.cU` still looks like a missing `* 100`), DIA in `CreateIDPRequest` (`dia?.toInt()`, 5.5 h becomes 5 h), max basal limit (`SetMaxBasalLimitRequest((basalAmount * 1000).toLong())`). `FillCannulaScreen` uses `InsulinUnit.from1To1000(it).toInt()`: not checked whether pumpx2 rounds there. |
| D6 Writes kept apart | PARTIAL | Limits are kept in preferences (good). Done: `PumpConnectionManager.checkAdditionalResponseData` now needs `isSuccess`, so a refused TBR is no longer written into `currentTempBasal` (this is in `pump/common`, so other drivers on `PumpConnectionManager` get it too). Still open: `setNewBasalProfile` stores the requested profile in `basalsByHour` without reading it back. |
| D7 Pump's answer checked | FAIL | Bolus: a lost answer, no status for 30 s, or a failed `getBolus()` after delivery is reported as failed without a check on the pump, so a double bolus is possible. TBR set/cancel: a lost answer is reported as failed, no check. Profile: `deleteIDPSegment` result ignored, a failure halfway leaves a half written profile, success is only the last segment. `checkThatSettingsAreEnforced` ignores the results of the setting writes and still says "updated". |
| D8 User told | FAIL | A bolus not given in full records `amountImmediateDelivered` but returns `success(true)`, with no alarm. `getBolus` reads `LastBolusStatusV2` without matching the `bolusId`, so an older bolus can be stored. |
| D9 Remove a dead pump | FAIL | `TandemMobiConnectionWizardViewModel.tearDownExistingPump` never tries the pump and never says if it was reached. `pumpSync.connectNewPump()` is called only on a new pairing (`TandemPairingManager`), so the old TBR keeps counting. `LastTbrId` and status caches are not cleared. The removal depends on the wizard screen. `startRePairing` calls `pairingManager?.clearPairingData()` while `pairingManager` is usually null. `resetPumpSettings()` is called only from `onStop`, not on unpair, and it no longer clears `tandemPumpFirmware` (that line is commented out). |

### Other sections

- **E Emulator:** FAIL. No `PumpEmulatorControl` implementation.
- **S Scenarios:** FAIL. No `app/src/androidTestPumps/tandem`, no `TandemScenarioTest`.
- **U Screens:** FAIL. No `TandemUiTest`.
- **T1 Real bytes:** FAIL. No test parses real pump bytes (parsing is in pumpx2, could be a written exception).
  15 of 18 tests in `TandemDataConverterTest` are empty and test nothing.
- **T2 BLE contract:** FAIL. The link is pumpx2 + blessed, not the shared BLE transport.
- **T3 Service on JVM:** FAIL. `HistoryRetrieverTest` uses mocks only.
- **C CI / coverage:** FAIL. Not in CircleCI, not in `part_seconds`.
- **R Real pump:** not checked (needs a person and a pump).

### Other safety points (from the review, not each checked)

- `TandemPumpConnector.getTime` uses an unsafe cast `as TimeSinceResetResponse`: a lost answer gives an NPE.
- `stopBolusDelivering` ignores the cancel answer; the bolus is not checked again on the pump.
- `sendBasalProfile` keeps only `MAX_BOLUS_SEGMENTS` segments and still reports success.
- `deliverBolus` checks the reservoir against an old `reservoirRemainingUnits`, then subtracts locally.
- `resetTbrInDatabaseIfTbrCancelled` ends a TBR in AAPS from an estimated end time, not from the pump.
- The `isBusy()` latch depends on the UI to release it; a comment in the code records a Loop lockout of about 5.4 h.
- The `EventPumpForceDisconnect` handler uses `tandemService!!`, which throws when the service is not bound.

### Order of work

As in `.claude/skills/pump-emulator-scenarios/SKILL.md`: capture on a real pump, write the emulator, write the
scenario class, then fix the driver one bug at a time, each fix proven by a failing scenario first.


***

## Opened Issues (Mobi)


