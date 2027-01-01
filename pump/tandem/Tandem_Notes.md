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

Rechecked on 2026-12-28 (the user): D5, D7 and D8 pass. Their last open item was the profile write that fails
halfway, now fixed and tested on the real pump (R25). The lost-answer paths of D7 and D8 (TBR, bolus stop) are tested
on the emulator only, because they are hard to make on a real pump. D6 passes since 2026-12-16.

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
(2026-12-15: tested on the real pump, see D8), CI, old item 4 (2026-12-20: the scenarios and `TandemUiTest` run
on the fork's own CI, see C in "Other sections"), the ids of the pump that repeat, old item 2 (2026-12-20: fixed
in `c82ee62e96`, see "Pump ids that repeat"), the stop and start of the insulin not recorded, old item 1 (2026-12-22:
fixed by the user, `aSuspendInControlX2IsRecorded` passes; not committed; tested on the real pump by the user, 2026-12-28, R20 to R22; see
"Suspend and resume from the history"), the profile write that fails halfway, old item 1 (2026-12-28: fixed by
the user with two AAPS profiles, unit tests and scenarios pass; not committed; tested on the real pump by the user, 2026-12-28, R25; see
"Profile write with two AAPS profiles"), the emulator that did not answer the new profile requests, old item 2
(2026-12-28, see the same section).

**Real pump**

1. (R Real pump) **R1 to R25 are all done (the last ones, R19 to R25, by the user on 2026-12-28).** See "Real pump
   tests (R list)" below. Nothing is open.

### Pump ids that repeat (old list item 2, done 2026-12-20)

Found while fixing the history (no acceptance point). The ids of the pump repeat. `tempRateId` and `bolusId` are 16-bit (pumpX2 `readShort`, 0 to 65535;
the user's Mobi was at TBR id 13404 on 2026-12-15). AAPS finds a record by its pump id with no time limit
(`findByPumpIds`), so when an id comes again, a new TBR or bolus updates (moves) the record of about a year before
instead of making a new one. This is the whole driver, not only the history. Not known: what the pump does after
65535 (it starts again at 0, or something else). Found 2026-12-15. **Fixed in the code, 2026-12-17** (the "nearest"
rule, see "Design proposal" below), committed in `c82ee62e96`: tested with unit tests and on the emulator; not
tested on the real pump (no real pump has gone past 65535 yet).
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
- **Design proposal (2026-12-16).** It replaces the round idea above with a simpler form, and it changes two
  points of it (marked below). **Done (2026-12-16; tested on the emulator 2026-12-17, see below; committed in
  `c82ee62e96`; not tested on the real pump):** `PumpIdRounds` (the rule and the stored state, preference `TandemStringNonPreferenceKey.PumpIdRounds`)
  with `PumpIdRoundsTest` (21 tests, pass); `TandemPumpUtil.getPrefixedIdForDb` uses it, with the same signature,
  so the callers did not change. Decided by the user: the "nearest" rule for all ids (change 1); change 2 (the
  database at start) is not done: a user who does not import the settings also loses the objectives, so nobody
  does it. 2026-12-17: the emulator ids go round (`TandemPumpState.takeTempRateId` / `takeBolusId`, UNVERIFIED: a
  TBR goes on with 0, a bolus with 1, because 0 is "no permission"), with 2 emulator tests (pass). Scenario
  `TandemScenarioTest.idsThatComeAgainAfter65535MakeNewRecords`: AAPS has TBR 1 (ended with end id 1) and bolus 1
  from about a year before, then the pump gives TBRs 65534, 65535, 0, 1, the stop of TBR 1, boluses 65535 and 1,
  and a history read. Run 2026-12-17 on a temporary emulator (API 33): without the fix it FAILS ("AAPS has a temp
  basal the pump does not run": the new TBR 1 moved the old record, which kept its end id, and the stop found that
  end id and did nothing); with the fix it PASSES (stored ids 65534 to 65537 for the TBRs, 65535 and 65537 for the
  boluses, the old records not changed). The whole `TandemScenarioTest` class with the fix: OK (36 tests, 2
  ignored), no retry. The restart pair (`appKilledDuringABolus`, killRestart 1 and 2) with the fix: both PASS
  (2026-12-17), no retry. Not tested on the real pump (no real pump has gone past 65535 yet).
  - Seen on the way, fixed 2026-12-17 (not committed): the driver kept `LastTbrId` = 0 as "no TBR", but 0 is a real
    id after 65535. Two places used it: (1) the lost-answer check of a new TBR (`tbrStartedWithLostAnswer`) took
    TBR 0 after a stop for the TBR before and reported that it did not start, so AAPS had no TBR while the pump ran
    one, until the next history read (up to 5 min; see "History read from the wrong end"); (2) the stop at a status read (`resetTbrInDatabaseIfTbrCancelled`, only
    when the running TBR has no id) skipped id 0 (`testTbrId > 0`). Since the TBR read uses
    `TempRateStatusRequest`, the TBR after a restart has its id, so (2) is used only when only `TempRateRequest`
    answered. Fix: the key is removed when no TBR runs (`preferences.remove`, 5 places in the plugin and one in
    `TandemPumpRemoval`), and the check is `!= null`. A `LastTbrId` = 0 kept from an older version now counts as
    id 0, which is harmless. Scenario `TandemScenarioTest.aTempBasalWithId0WhoseAnswerIsLostIsKnown` (TBR 65535,
    its stop, TBR 0 with a lost answer, no status read): without the fix it FAILS (log: "the pump runs the TBR:
    false (... id=0, previous id=0)"), with the fix it PASSES (2026-12-17, temporary emulator). After the fix: the
    whole class OK (37 tests, 2 ignored), the restart pair PASS, no retry; `:pump:tandem` unit tests pass.
  - Keep one number per pump serial and per kind (TBR, bolus): `lastFull`, the last full id = round × 65536 + id.
    A raw id `x` from the pump becomes a full id with `d = (x − lastFull % 65536 + 65536) % 65536`: if `d` <
    32768, the full id is `lastFull + d` (at or after `lastFull`), otherwise `lastFull − (65536 − d)` (before
    `lastFull`). `lastFull` moves only when the result is larger. No round is kept: it comes out of the sum.
  - The driver and the history use the same `lastFull`. So a history record for TBR 13404 gets the same full id
    as the driver gave the start of that TBR (`d` = 0), also after a turn. With two states they could give two
    different rounds for one TBR, and the TBR would be stored twice.
  - All pump ids go through `TandemPumpUtil.getPrefixedIdForDb` already: give it the serial and the kind, and
    let it use the rule above. The prefix stays (`TBR_PREFIX` / `BOLUS_PREFIX` + full id). TBR and bolus are in
    different tables, so their ids cannot meet.
  - The stops do not make the id again from the raw id. The driver keeps the full id of the running TBR when it
    starts it (next to `currentTempBasalInternal`), and the cancel, the stop from the UI event and the stop after
    a lost cancel use that full id as the `endId`.
  - Reads and writes of `lastFull` need a lock: the history post-processing and the command queue can run at the
    same time.
  - Records stored before the fix keep their ids: with no state the round is 0.
  - **Change 1: no "only forward" rule for the driver's own ids.** The driver also gets ids that are not new:
    the running TBR read at start (`initializePump`, `checkTempBasalAgainstPump`), the last bolus status, an id
    read again after a lost answer. If such an id is a little smaller than `lastFull` (the history moved it
    already), "only forward" makes it one round too high: a second record, and `lastFull` stays one round too
    high, so all later records get the wrong round. That is the same bug, but for good. The "nearest" rule
    (`d` < 32768) is wrong only after more than 32768 TBRs while AAPS is not connected, and a Mobi without AAPS
    makes almost no TBRs. To decide: "nearest" for all ids, or "only forward" only for the answer to a start.
  - **Change 2: `lastFull` comes also from the database, not only from the preference.** A Full sync on a new
    main phone takes the boluses and TBRs back from Nightscout with `pumpId`, `pumpType`, `pumpSerial` and
    `endId` (checked 2026-12-16: `NsIncomingDataProcessor.processTreatments`, `TemporaryBasalExtension` /
    `BolusExtension`, only records an AAPS master wrote, see `FullSyncSources`). If the preference is lost (new
    phone, data cleared, no settings import), the driver starts at round 0 and meets these records again: the
    first bug comes back. So at driver start `lastFull` = the larger of the preference and the newest record of
    this pump serial and pump type in the database (`PersistenceLayer.getNewestBolus`,
    `getTemporaryBasalsStartingFromTime(…, ascending = false)`; the TBR read needs a time limit, to check). The
    preference then only saves a database read. A normal master does not take boluses or TBRs from Nightscout
    outside a Full sync (`accept` in `processTreatments`).
  - The same database start also covers the update itself: if the pump goes past 65535 near the time of the
    update, older history records (just below 65535) come out below `lastFull`, in the round before, as they
    should. A test for this case is needed.
  - Not caught (as before): the ids going round while the pump is away from AAPS (more than 32768 TBRs).
  - Not checked: whether an AAPS client can store Tandem pump records itself (it should not; only the master
    talks to the pump).
  - Tests: unit tests of the rule (65534 → 3; 13404 then 13403 from the history; a history id equal to the
    driver's last id; an older id read again at start; a start from the database with no preference). The
    emulator needs a start value for `tempRateId` and `bolusId`, so a scenario can start at 65530, run TBRs, a
    cancel and a bolus past 65535, and show that no old record moves and no stop is lost. It must fail before
    the fix.

### History read from the wrong end (found 2026-12-21, not committed)

- **What the user saw on the real pump:** a Mobi puts a record in its history as soon as the action is done. The
  earlier note "a real Mobi writes its history 5 to 10 minutes later, so AAPS sees a record 10 to 15 minutes late"
  (2026-12-14) was wrong. The delay came from the driver.
- **The bug:** `HistoryRetriever.executeNextLogGet` sent `HistoryLogRequest(startSequence, count)`. The pump answers
  with the `count` records that END at the number sent (it counts back). So the driver got older records. Their
  number was the same as the chunk wanted, so `chunkComplete()` took the chunk as complete, and the newest records
  came only with later reads.
- **The fix (the user):** the request sends `endSequence`. `HistoryRequestInfo.addLogs` keeps only records inside the
  chunk, and `chunkHasAllItems()` checks each number of the chunk, not only the count.
- **Emulator (2026-12-21):** `TandemPumpEmulator.historyLog` read forward from the number in the request, the same
  wrong reading as the old driver, so the scenarios never showed the bug. It now counts back as the real pump does.
  It already added each record at once. Emulator unit tests: 32, 0 failures.
- **Tests:** `HistoryRetrieverMoreTest` expects the request from the newest record (4 for the chunk 0 to 4, and 3 for
  the missing records 1 to 3). New test `records outside the chunk do not count for it` (the old bug: records 5 to 7
  for the chunk 0 to 4 are dropped, and the chunk is not stored). History tests: 58, 0 failures.
- **What changes:** a record now reaches AAPS at the next history read, up to 5 minutes after the action (the
  `PumpStatus` refresh), not 10 to 15 minutes. The places below that said "10 to 15 minutes" are corrected.
- **Run with the fix (2026-12-21, temporary emulator `citest_local`, API 31, 320 x 640, as CI):**
  `TandemScenarioTest` 37 of 37 PASS (1,148 s); the restart pair (killRestart 1 and 2) PASS; `TandemUiTest` PASS
  on the second run (401 s, no RetryRule). Its first run failed at the start ("Overview never appeared"): a system
  "Application Not Responding" dialog of `com.android.systemui` covered the screen, an emulator fault. JVM: Tandem
  848 tests and emulator 32 tests, 0 failures.
- **Real pump:** tested by the user, 2026-12-28 (R19).

### Change cartridge: stop the temp basal first (2026-12-21, not committed)

- **The change (the user):** `ChangeCartridgeScreen` reads `ds.tempRateActive`. While a temp basal runs on a running
  pump, the screen shows `ca_before_stopping_stop_tbr` in place of `ca_before_stop_delivery`, and the Stop insulin
  button is off (`enabled = !hasActiveNotifications && tempRateActive.value == false`).
- **Found in the review:** the screen did not read the temp basal itself. Its request list
  (`changeCartridgeScreenCommands`) had only `HomeScreenMirrorRequest`, `TimeSinceResetRequest` and
  `LoadStatusRequest`, so `tempRateActive` was the value that another screen read last. A temp basal that ended while
  the screen was open kept Stop insulin off.
- **Fix (2026-12-21):** `TempRateRequest()` is added to `changeCartridgeScreenCommands`. The screen sends this list
  when it opens and at each refresh (every 60 s, and on a pull to refresh).
- **Tests (`ChangeCartridgeScreenTest`, now 19):**
    - `a running temp basal must be stopped first, so stop insulin is off and the screen says why`;
    - `when the temp basal ends, stop insulin is offered again`;
    - `the screen reads the temp basal itself and does not keep an old value` (an old "temp basal runs" value, the
      pump answers that none runs, Stop insulin becomes on);
    - `the screen asks for the alerts and the pump state when it opens` also checks for a `TempRateRequest`.
- **Result:** action screen tests (`app.aaps.pump.tandem.mobi.ui.actions.*`) 126, 0 failures.
- **Small difference left:** `StartStopInsulinScreen` checks `tempRateActive != true`, this screen `== false`. They
  differ only for null, and the value starts as false.
- **Real pump:** tested by the user, 2026-12-28 (R24).

### Suspend and resume from the history (old list item 1, done 2026-12-22, not committed)

- **The change (the user), in `HistoryPostProcessor`:**
    - `processSuspendResume` goes through the suspend and resume records of one read in sequence order. A suspend
      and the resume after it make one pair.
    - A resume with no suspend before it in the read asks the database for the previous suspend or resume record
      (`DbDataHandler.getPreviousSuspendResumeRecord`, new DAO query `findPreviousHistoryRecordBlocking`, type ids
      `PUMPING_SUSPENDED_TYPE_ID = 11` and `PUMPING_RESUMED_TYPE_ID = 12`). A stored suspend makes the pair. A stored
      resume, or no record, means the suspend is not known, and the resume is skipped.
    - A suspend with no resume after it (the pump is stopped now) is stored open, for 80 hours.
    - Each suspend is one `syncTemporaryBasalWithPumpId`: rate 0, absolute, type PUMP_SUSPEND, duration = resume time
      minus suspend time. Pump id: `TandemPumpUtil.getSuspendIdForDb` = `SUSPEND_PREFIX` (1,500,000,000) + the
      sequence number of the suspend. The resume later syncs the same id again with the real duration, which closes
      the open record.
    - The TBRs of a read are now processed before the suspends.
    - `postProcessHistory` is now `suspend` (the `runBlocking` blocks inside are gone); `HistoryRetriever` calls it in
      one `runBlocking`.
- **TBR changes in the same work (the user), final state 2026-12-22:**
    - The type is null again (for a short time it was `NORMAL`, which turned a SUPERBOLUS TBR into NORMAL).
    - **TBR length (`addTbrEntry`)**, for a TBR with a stop record:
        1. `start.duration - end.timeLeft` first.
        2. If that is 0: the pump updates `timeLeft` only about once a minute, so the TBR was stopped before the first
           update. Then the length is the pump time of the stop minus the pump time of the start.
        3. If that is 0 or less (start and stop in the same pump second, or the pump clock was set back, for example
           a time zone or summer time change): the full `start.duration`, with a warning in the log.
      A TBR with no stop record keeps `start.duration`. In practice a TBR does not run less than 5 s; step 3 is there
      so that a length of 0 never reaches PumpSync.
    - **Why step 3 is needed:** `TB` requires `duration > 0`. In the first scenario run with lengths from the pump times
      only, `idsThatComeAgainAfter65535MakeNewRecords` gave `duration=0.0 s` (FAST emulator: start and stop in the
      same second), and the `IllegalArgumentException` crashed the whole app: it is thrown on the main thread, in
      the handling of the pump answers, and nothing catches it. The real pump answers come the same way.
    - **Suspend length (`addSuspendRecord`):** the resume time minus the suspend time; if that is 0 or less, 1 minute,
      with a warning in the log.
- **Found in the review and fixed (2026-12-22):** a resume whose suspend was not found stayed in `endEntry`. The next
  suspend of the same read was then paired with that older resume: a PUMP_SUSPEND record with a negative duration,
  and the running suspend got no open record. This can happen in the first read after pairing. Now `endEntry` is
  cleared in every case. `addSuspendRecord` is now `suspend` and calls `pumpSync` with no `runBlocking`.
- **Not in the code from the design in the D2 section:** the 24 h window. All new records of a read are processed.
- **Tests:**
    - `HistoryPostProcessorTest` (36): a pair in one read; an open suspend for 80 h; a resume whose suspend is only in
      the database; a resume after a stored resume, and a resume with no record, are skipped; a resume with no
      suspend found is not paired with a later suspend (the bug); two suspends in one read; TBRs before suspends.
      TBR length: from `timeLeft` first; from the pump times when `timeLeft` did not change (45 s); the full duration
      when the pump times go back, and when start and stop are in the same second. Suspend length: 1 minute when the
      resume has an earlier pump time, and when both are in the same second. The TBR tests expect type null.
      After the `<= 0` change: history tests 71 (`HistoryPostProcessorTest` 36), 0 failures.
    - `DbDataHandlerTest`: `getPreviousSuspendResumeRecord` with and without a record; the type ids 11 and 12 are the
      pumpX2 type ids.
    - `TandemPumpUtilTest`: `getSuspendIdForDb`.
    - `HistoryRetrieverMoreTest`: the checks of `postProcessHistory` run in `runBlocking` (it is `suspend` now).
- **Results:** full JVM run before the fix: Tandem 862 tests, 0 failures, 1 skipped; emulator 32, 0 failures. After the
  fix, the history tests: 66, 0 failures. Coverage: `HistoryPostProcessor` 192 of 192 lines;
  `processSuspendResume` 19 of 20 branches (the missed one: a database record that is neither a suspend nor a resume,
  which the query does not return).
- **Scenarios:** `aSuspendInControlX2IsRecorded` and `aTempBasalTypeIsKeptByTheHistory` are no longer `@Ignore`
  (2026-12-22). `aSuspendOnThePumpIsRecorded` stays `@Ignore`: a Mobi cannot stop the insulin while AAPS runs.
  Run 2026-12-22 (temporary emulator `citest_local`, build before the `<= 0` change, type null, length `timeLeft`
  first): `TandemScenarioTest` OK, 38 tests (1,149 s): 35 PASS, 3 skipped by assumption (the two extended bolus
  tests and `appKilledDuringABolus`, as before), `aSuspendOnThePumpIsRecorded` ignored; no
  RetryRule, no crash. `aSuspendInControlX2IsRecorded`, `aTempBasalTypeIsKeptByTheHistory` and
  `idsThatComeAgainAfter65535MakeNewRecords` PASS. The restart pair and `TandemUiTest` were not run.
- **Real pump:** tested by the user, 2026-12-28 (R20 to R22 suspend and resume, R23 TBR length and type).

### Real pump tests (R list, 2026-12-15)

What still needs a test on a real Mobi, for the fixes that so far only ran on the emulator. A lost answer cannot be
made on purpose on a real pump; the nearest is to take the phone out of range (or shield it) right after AAPS sends
the command. Look in the log for the marker given.

Done by the user (2026-12-15): a driver reload (settings import), the temp basal percent fix, the alarms (through
the qualifying event, and again through the status read after the alarm was cleared), removing the pump out of
range, the max basal and max bolus write, and R15 to R18 (marked "done" below). On 2026-12-16: R7 to R10 and R12 to R14. On 2026-12-17: R4 to R6 and R11. On 2026-12-22: R1 to R3. Before: the `TempRateStatusRequest` answer and its id (same as
`SetTempRateResponse`, U1 pairing).

**Pairing (2027-01-01)**

- **Open.** The end of a pairing (`TandemPairingManager`): AAPS forgets the old pump first, and only then sets the
  status 100, at which the plugin connects. Before, it was the other way round. It now runs in the application scope, so
  it also ends when the wizard is closed. To test: pair the same pump again and another pump, and check that the first
  status read comes and that the history has only one pump change.

**Bolus**

- R1. **Done (the user, 2026-12-22).** A normal bolus ends at once with the pump's amount: one record in AAPS, the amount the pump gave, no "not
  confirmed" message (D7).
- R2. **Done (the user, 2026-12-22).** Two small boluses right after each other (`sendBolus`): the pump takes the
  second one. No time measurement is needed: `ALREADY_DELIVERED_OR_INVALID` only means that no bolus runs.
  `pollBolusUntilDone` stops on it and then reads the last bolus, and it compares the bolus id, so an old status of
  the bolus before cannot be taken for the new one. `cancelBolus` reads it as "finished or never started".
- R3. **Done (the user, 2026-12-22).** A bolus with no answer for 30 s (phone out of range during the bolus): AAPS counts it in full and shows the
  urgent "not confirmed" message (`settleBolus`, now `TandemAlertKind.BOLUS_NOT_CONFIRMED`); at the next history read (up to 5 min
  later, since the fix of 2026-12-21) the history sets the amount the pump gave on the same record. Whether 30 s is
  the best wait is hard to test and is not measured: a wait that is too short only gives an early "not confirmed"
  message. The record is still right: `settleBolus` finds the bolus by its id when the pump answers again, and the
  history sets the amount.
- R4. **Done (the user, 2026-12-17).** A bolus stopped by the user in AAPS: one record with the amount given, the stop is a success.
- R5. **Done (the user, 2026-12-17).** A bolus stop that is lost (stop pressed while out of range): the urgent "bolus not stopped" alarm
  (`tandem_bolus_not_stopped`).
- R6. **Done (the user, 2026-12-17).** A bolus with carbs: the carbs are stored once (same pump id as the bolus).

**Temp basal**

- R7. **Done (the user, 2026-12-16).** A new TBR whose answer is lost (out of range right after the TBR is sent): AAPS has the TBR at once with the
  pump's id (log: `tbrStartedWithLostAnswer ... true`), and the history later updates the same record.
- R8. **Done (the user, 2026-12-16).** A TBR cancel whose answer is lost: the next status read ends the TBR in AAPS (log: warning from
  `checkTempBasalAgainstPump`).
- R9. **Done (the user, 2026-12-16).** A TBR stopped in the Actions screen: ended in AAPS at once (`TBR_STOPPED`).
- R10. **Done (the user, 2026-12-16).** The TBR records of the history, 15 min or more after the TBRs: one record per TBR, start at the pump time,
  a cut TBR with its shorter duration, and a TBR of another type (for example from a superbolus) keeps its type.

**History**

- R11. **Done (the user, 2026-12-17).** A long history read (phone away for some hours, or a new pairing): the read catches up in chunks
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

**Added 2026-12-22, for the changes made after R1 to R18 (R19 to R25 done by the user on 2026-12-28)**

- R19. **Done (the user, 2026-12-28).** History read (see "History read from the wrong end"): a bolus or a TBR made on the pump or in AAPS is in the
  history at the next history read (up to 5 min), not 10 to 15 min later. Log: `HistoryRetriever` asks with the
  newest sequence number of the chunk, and the chunk has all its records.
- R20. **Done (the user, 2026-12-28).** Suspend and resume from the Actions screen (see "Suspend and resume from the history"): stop the insulin, then
  start it again. After the next history read AAPS has one PUMP_SUSPEND record (0 U/h) from the stop to the start,
  with id `SUSPEND_PREFIX` + the sequence number of the stop. While the pump is stopped, before the start: the record
  is open (80 h) and AAPS counts no basal.
- R21. **Done (the user, 2026-12-28).** A stop made in ControlX2 while AAPS is off (the real case of `aSuspendInControlX2IsRecorded`): stop in
  ControlX2, start AAPS, then the same for the start. AAPS records the stop and, later, its end.
- R22. **Done (the user, 2026-12-28).** A pump that stays stopped over a long time without a link (or a new pairing while it is stopped): the open
  PUMP_SUSPEND record is made, and the start closes it with the real length.
- R23. **Done (the user, 2026-12-28).** TBR length from the history (see "TBR changes in the same work"): a TBR cancelled after some minutes gets its
  length from `timeLeft`; a TBR cancelled in less than a minute gets it from the pump times (log: "fallback was time
  difference between records"). A superbolus TBR keeps its type SUPERBOLUS after the history read.
- R24. **Done (the user, 2026-12-28).** Change cartridge with a TBR running (see "Change cartridge: stop the temp basal first"): the screen shows the
  "stop the TBR first" text and Stop insulin is off. Stop the TBR in the Actions screen, go back: after the screen's
  next read (open, pull to refresh, or 60 s) Stop insulin is on.
- R25. **Done (the user, 2026-12-28).** The profile write with two AAPS profiles (see "Profile write with two AAPS profiles"):
    - First AAPS start on a pump with only the user's profile: "AAPS A" and "AAPS B" are made, the user's profile is
      kept, and the profile that was active stays active until the first write.
    - A profile write with several segments: the inactive AAPS profile gets the segments, DIA and carb entry off, then
      becomes active. The next write goes to the other one.
    - What the Mobi does that the unit tests only guess: CREATE with segment index 0 adds at the end; a switch while a
      TBR runs (is the TBR stopped?) and during a bolus (refused?); the carb ratio that the pump stores (rounding, see
      "Open points" in that section); the DIA range that the pump takes.
    - A profile changed in ControlX2 while AAPS is off: at the next AAPS start the setup fixes it.

### D. Driver rules

| Rule | Result | Main problem |
|---|---|---|
| D1 Start/stop | PASS on the emulator (2026-12-15: `aDriverReloadKeepsThePump` and `aPumpSwitchedAwayAndBackKeepsItsTempBasal` pass; a driver reload tested on the real pump by the user, 2026-12-15) | Done: `onStart` makes a new `coroutineScope` before `super.onStart()`; `onStop` resets `firstRun`, `isDriverInitialized`, the TBR (`clearTbr`) and calls `resetPumpSettings()`, which clears `tandemPumpFirmware`, `settings`, `featuresV1`/`featuresV2`, `tandemPumpVersion`, `tandemAlerts`/`tandemAlarms`, `tandemLastBolus`, `tandemSiteReminder`, `apiVersionResponse`, `currentTempBasalInternal`, `preventQueueExecution` and the semaphores (`clearSemaphore()`). What must survive is loaded again on start: serial and site reminder from preferences (`initPumpStatusData`), profile and running TBR from the pump (`initializePump`), `LastTbrId` stays in preferences. `TandemService.onDestroy` always calls `disconnectFromPumpWithDispose()`: the old communication manager is released and `btAddressUsed` cleared; `TandemPumpConnectionManager.disconnectFromPump` clears `inConnectMode` and passes `disposeConnection` on. In `TandemPumpConnector.disconnectFromPump` the `preventReconnect` reset now runs after `c.disconnect()` and only when `dispose` is true, so the latch set by `forceResetBluetoothHandler()` no longer blocks the next start, and other disconnects (pairing wizard) keep it; `bolusId` and `activeBolusData` are cleared there too. The dispose reset also runs when no communication manager is left (an earlier teardown, for example the pairing wizard, already released it), so `preventReconnect`, `bolusId` and `activeBolusData` are always cleared on dispose. Firmware after a reload: the service is only bound (no `startService`), so `unbindService` in `onStop` always destroys it and the next `bindService` makes a new instance; the old `onDestroy` (dispose) runs first. Every start therefore does a new handshake, and `receiveMessageInConnectMode` sets `tandemPumpFirmware` from `ApiVersionResponse` before `TimeSinceResetResponse` marks the pump connected, so no queue command runs with `Unknown` firmware. Left over, not a D1 problem: `retrieveFirmwareVersion` reads `PumpApiVersion` from preferences but only logs it. Tested on the emulator by the two scenarios above; a reload on the real pump was tested by the user on 2026-12-15. Since 2026-12-15 `resetPumpSettings()` also sets `pumpRunningState` to Unknown. |
| D2 Queue owns the pump | written exception (2026-12-10); its point 3 (stop and start of the insulin recorded) done 2026-12-22, old list item 1 | The Mobi has no screen, so changing the cartridge, stopping and starting the insulin, filling the cannula and the tubing and other management are AAPS screens that talk to the pump directly (`TandemUICommunication` on `TandemPumpCommunicationManager`). This talk cannot go through the queue. While these screens are open the queue is set to busy (`preventQueueExecution`), and no history is read. See "D2 exception" below. |
| D3 No test code | PASS (fixed 2026-12-15, not yet tested on a phone) | Was: `DebugCommands` built any pumpX2 request by reflection, bolus and temp rate included, opened by a double tap in `PumpInfo` with no gate. Now: only in engineering mode, and without the bolus, TBR, suspend and resume requests (`BLOCKED_REQUESTS`); `PrimeTubingSuspendRequest` is kept on purpose (priming can get stuck). See "Other safety points". The emulator link (`EmulatorTandemLink`) only picks the emulator by the build flag, as other drivers do; the faults live in the emulator. |
| D4 Follow-up commands | PASS (fixed 2026-12-15; tested on the real pump by the user, 2026-12-16: R7 to R10) | Fixed 2026-12-15: each status read after the first sends one `TempRateRequest` (`checkTempBasalAgainstPump`) and ends a TBR that AAPS has and the pump no longer runs (`aTempBasalCancelWhoseCheckIsLostTooIsKnownAfterAStatusRead` and `aTempBasalCancelWhoseAnswerIsLostIsKnown` pass). A TBR the pump runs that AAPS does not have: since 2026-12-15 the read gives its `tempRateId` (`TempRateStatusRequest`), see D7. History is read only in `getFullPumpStatus` (every 5 min). `refreshAfterUI` queues a status read only after the screen closes. Done 2026-12-15: a temp basal stopped in the Actions screen is ended in AAPS at once (`TBR_STOPPED`, scenario `aTempBasalStoppedInActionsIsEnded`). |
| D5 Amounts | PASS (the user, 2026-12-28; fixed 2026-12-11; the temp basal percent and the max basal / max bolus write tested on the real pump by the user, 2026-12-15) | **Fixed 2026-12-11: the temp basal percent.** An uncommitted change had made it worse, it rounded to whole 100 %: The uncommitted change in `TandemMobiPumpPlugin.setTempBasalAbsolute` is `(absoluteRate / baseBasalRate.cU).roundToInt() * 100`: it rounds the ratio first, then multiplies. 0.6 U/h on a 0.4 U/h base gives 200 % (was 149 %, asked 150 %); 1.2 U/h on 1.0 U/h gives 100 %, so no temp basal at all; 0.4 U/h on 1.0 U/h gives 0 %. Now `(absoluteRate / baseBasalRate.cU * 100).roundToInt()`; `theAmountsReachThePumpAsAsked` passes on the emulator (log: abs=0.6, base=0.4, percent 150). Same in `applyBasalPercentConstraints`: `(maxBasalBySettings / baseBasalRate.cU).roundToInt() * 100`; now rounded down, as a limit must be: `floor(maxBasalBySettings / baseBasalRate.cU * 100 + 1e-9).toInt()`. Done and correct: `sendBolus` rounds to the pump step and sends `roundToLong`; `getIDPSegmentsFromProfile` rounds basal rate, target, carb ratio and ISF; DIA in `CreateIDPRequest` is now `(dia * 60).roundToInt()` minutes (pumpX2 test: 300 = 5 h); `setMaxBasal` and `setMaxBolus` take whole units, so `* 1000` is exact; `FillCannulaScreen` rounds to 0.1 U first, and `InsulinUnit.from1To1000` (a cut in pumpX2) gives the exact value for every 0.1 step from 0.1 to 3.0 (checked). Fixed 2026-12-13: the max basal read back from the pump was cut to whole units (`from1000To1(maxBasal).toInt()`), and the max bolus too (`maxBolus /= 1000`), so a pump at 2.5 U/h with 2 U/h asked (10.5 U with 10 U) was not written again. `checkThatSettingsAreEnforced` now compares both in milliunits; `aLimitNotInWholeUnitsIsWrittenAgain` failed before (2500 on the pump) and passes now. Tested on the real pump by the user (2026-12-15). |
| D6 Writes kept apart | PASS (the user, 2026-12-16) | Limits are kept in preferences (good). Done: `PumpConnectionManager.checkAdditionalResponseData` now needs `isSuccess`, so a refused TBR is no longer written into `currentTempBasal` (this is in `pump/common`, so other drivers on `PumpConnectionManager` get it too). Fixed 2026-12-12: `setNewBasalProfile` reads the profile back from the pump into `basalsByHour`. Tested on the real pump by the user (2026-12-16: R12, R13). |
| D7 Pump's answer checked | PASS (the user, 2026-12-28; the TBR paths after a lost answer are tested on the emulator only, they are hard to make on a real pump. 2026-12-15: bolus and profile checked, temp basal checked once after a lost answer; the profile write that fails halfway fixed by the user 2026-12-28, unit tests and scenarios pass, tested on the real pump by the user 2026-12-28 (R25); the quick bolus write tested on the real pump by the user, 2026-12-16, R14) | **Fixed:** `checkThatSettingsAreEnforced` (also the quick bolus write, `setQuickBolus` now returns its result) now keeps the result of each write: `setMaxBolus` and `setMaxBasal` check the pump's status, and a failed write is reported with `TandemPumpSettingsFailedToUpdate`, not as updated. **Bolus (`TandemPumpConnector.sendBolus`), fixed 2026-12-13 (finding 2):** a lost `InitiateBolusResponse`, 30 s with no `CurrentBolusStatusResponse`, a failed `getBolus()` after the delivery, and REQUESTING to ALREADY_DELIVERED with DELIVERING never seen all go to `settleBolus`, which compares the pump's last bolus id with the id from the permission. The 30 s case was tested on the real pump by the user (2026-12-22, R3); the other paths on the emulator only. Scenarios since 2026-12-15 for each path (see "Other safety points"): no status answer for 30 s, the last bolus not readable, the last bolus id late, and the history correcting a bolus counted in full. Fixed 2026-12-15: a bolus stop that is lost is reported to the user (scenario `aStopThatIsLostIsReported`). **Temp basal (`TandemMobiPumpPlugin`):** done 2026-12-14 (list items 1, 2): after a lost answer `tbrStartedWithLostAnswer` and `sendCancelTbrToPump` read the pump once and report what it does; the AAPS record comes later from the history, so the two scenarios stay FAIL by design. Since 2026-12-15 the next status read ends a TBR the pump no longer runs (D4); since 2026-12-15 a TBR started with a lost answer is stored in AAPS at once with its real pump id (`TempRateStatusRequest`, see "Other safety points"). Fixed 2026-12-12 (finding 3, safety): `readTBR` returns three states (running, none, unknown); on unknown `cancelTempBasal` and `setTempBasalPercent` fail and AAPS keeps what it has. Tested on the emulator only (hard to make on a real pump). **Profile (`sendBasalProfile`):** fixed (2026-12-11): `checkResponse` now also catches a `StatusMessage` whose status is not OK, so a refused segment stops the write; a failed `deleteIDPSegment` stops the write too. More than `MAX_BOLUS_SEGMENTS` (16) segments: fixed (2026-12-11): nothing is written, the user gets `TandemBasalProfileError` and the write is reported as failed, so AAPS keeps the old profile, which still matches the pump. The log text and the dead cut of `segmentCount` were cleaned up too. Fixed 2026-12-28 (the user): a failure halfway no longer leaves a half written profile active. The write goes to the AAPS profile that is not active and switches only after the read-back matches (see "Profile write with two AAPS profiles"). Scenarios pass and tested on the real pump by the user (2026-12-28, R25). Fixed 2026-12-12: after success `basalsByHour` is read back from the pump. |
| D8 User told | PASS (the user, 2026-12-28; fixed 2026-12-13; the alarms tested on the real pump by the user, 2026-12-15; the alarm for a lost bolus stop is tested on the emulator only, it is hard to make on a real pump) | Fixed 2026-12-13: alarms raised by the pump are shown (`TandemNotificationsProcessor`, one urgent notification per alarm). An ALARM qualifying event makes the `Custom_3` refresh (read the alarms only) due and queues a status read; the 5 minute PumpStatus read is the base. On the emulator only the event path is tested. On the real pump (the user, 2026-12-15) both paths work: the alarm came through the qualifying event, and after the user cleared it, it came again through the status read. So no emulator scenario for the 5 minute path is planned (it would need a hook to hold back the events and take more than 5 minutes). Fixed 2026-12-13: a bolus the pump stopped is stored with the amount given and returns `success(false)` with a message (a stop by the user stays a success); the last bolus is used only when its id matches ours. A bolus the pump cannot confirm is counted in full and the user gets the urgent `TandemBolusNotConfirmed` notification. Fixed 2026-12-15: a bolus stop that is lost gives an urgent alarm (`tandem_bolus_not_stopped`). Tested on the emulator only (`aStopThatIsLostIsReported`; hard to make on a real pump). |
| D9 Remove a dead pump | PASS (fixed 2026-12-13; removing the pump out of range tested on the real pump by the user, 2026-12-15) | `TandemPumpRemoval` (called by `tearDownExistingPump`, runs in the application scope, so it ends also without the screen): (1) a temp basal AAPS has is cancelled through the queue; (2) disconnect, Bluetooth bond removed, pairing data cleared; (3) `pumpSync.connectNewPump()`, `resetPumpSettings()` (since 2026-12-15 also `pumpRunningState` = Unknown, so the overview shows no old pump; U6), `LastTbrId` removed (since 2026-12-17; it was set to 0 before); (4) when the pump was not reached, an urgent message says until when its temp basal may still run (a Mobi cannot stop it by hand). The `EventPumpForceDisconnect` handler (sent only by the removal) resets `firstRun`, `isDriverInitialized` and the TBR, and no longer uses `tandemService!!`. After a new pairing `reconnectAfterDataChange` sets `firstRun` before the connect (the queue read was faster) and queues `readStatus("New pump paired")`; before, a pump paired after a removal stayed not ready until the 5 minute refresh, and the test passed its pairing only because the old driver state was never cleared. `startRePairing` (no callers) deleted. The removal of a pump out of range takes as long as the queue's connection limit. |

### A. Alerts (2027-01-01, real pump test OWED)

The driver tells the user everything through `Alerts` of the core, with its own kinds. No entry of the shared
`NotificationId` is used any more. Code: `common/alerts/`.

- `TandemAlertKind`: the 30 kinds, each with what it does to dosing. Never change an id: the user's choice is stored
  under it.
- `TandemPumpAlarm` and `TandemPumpAlert`: the pump's own alarms and alerts, and what each says. One that AAPS does not
  know is shown with the pump's own name: an alarm rings, an alert gives one chime.
- `TandemPumpNotice`: one thing that the pump reports now, also a malfunction with its code.
- `TandemAlerts`: raises and ends them. Only this class talks to `Alerts`.

What changed for the user:

- An alarm of the pump ends in AAPS when the pump does not report it any more. Before, the card stayed until the user
  closed it, and it came back at each read while the alarm was active.
- After an app restart the same alarm is the same occurrence, so a silence the user gave still holds.
- A pairing code that is not valid rings until the pump is paired, also after an app restart. Without a paired pump the
  app's own "pump unreachable" alarm does not come.
- A profile with more than 16 segments and a failed command give one chime. Before, they rang until answered. A profile
  that is not written also rings as the app's own "profile not set" alarm.
- Information (settings changed, time set) ends by itself after 60 minutes.
- Little insulin, a low battery and auto-off soon are warnings that the user cannot switch off. A cartridge change that is
  not finished, a pump restart, a malfunction and the pump's own loop (Control-IQ, Basal-IQ) ring. While one of the
  Actions screens is open the driver reads nothing, so a change that the user does in AAPS does not ring meanwhile.
- Alerts about the pump's own CGM, a pairing that is done and a phone that was away are not shown
  (`TandemPumpAlert.NOT_SHOWN`).

How the pump is read: alarms, alerts and malfunctions, each time all three. Before, the read stopped at the first list that
had something, so with an alarm active nobody saw the rest. A list that was not read ends no alert. An ALARM or MALFUNCTION
event of the pump starts the read at once, an alert waits for the next status read (5 minutes).

**A malfunction was never found before (fixed 2027-01-01).** The driver looked for `MalfunctionBitmaskStatusResponse` in
the `NotificationBundle` of pumpX2, but since 1.9 the bundle gives a `HighestAamResponse` for a malfunction. So neither the
lamp nor the notification screen showed one. Now `getMalfunctions` asks `HighestAamRequest` first. Only when that has an
id, it also reads the alerts, the alarms and the malfunction bits, because the same id can be an alert, an alarm or a
malfunction. The code (`12-0x2071`) is the one that the support of Tandem asks for. The cartridge screens and the
start/stop screen leave a malfunction out of the list that the user must dismiss first: nobody can dismiss it.

Open:

- Not seen on a real pump: which alerts a Mobi really sends, and a malfunction. The emulator's answers for it are those of
  the pumpX2 test (`UNVERIFIED` in the code).
- There is no action for the pump (rule A5): `TandemCustomCommand.DISMISS_ALERT` was never tried with an alarm.
- On a real pump: an alarm rings, it ends when the user clears it on the pump, and it does not ring again after an app
  restart. The same for low insulin or a low battery, which are easy to reach.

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
3. **Implemented (2026-12-22, not committed, see "Suspend and resume from the history"): a stop or start of the
   insulin from these screens must be recorded in AAPS.**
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
  scenarios fail, see "Scenario run" below. In CI since 2026-12-20 (fork's own job, see C).
- **U Screens:** DONE on the emulator (2026-12-15), U1 a written exception. `TandemUiTest` passes, see the table
  below. In CI since 2026-12-20 (fork's own job, see C). Found and fixed on the way: the `prepareChunks` history read (see "Other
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
  would be the unit run in CI and the coverage; CI runs the scenarios since 2026-12-20 (see C). Same reason as
  T2: the link is pumpX2, not our own transport. `HistoryRetrieverTest` stays a normal unit test with mocks and is not
  counted as T3.
- **C CI / coverage:** PASS (2026-12-20), on the fork's own CI, not on CircleCI (old list item 4).
  - **JVM tests:** GitHub "Tandem CI" (`.github/workflows/tandem-ci.yml`), the same tests as `unit-tests.yml` for all
    modules. Green on `853068e084` (2026-12-18, about 39 min) and on PR 5693. Its coverage upload is skipped (no
    `CODECOV_TOKEN` on the fork). Unit test coverage of `:pump:tandem` went from 3.7 % to 65.7 % of the lines (see
    "Unit tests and coverage" below).
  - **Scenarios and screens:** GitHub "Tandem Acceptance CI" (`.github/workflows/tandem-acceptance-ci.yml`, script
    `.github/tandem-acceptance-runner.sh`). Green on `06712b2506` (2026-12-19,
    https://github.com/andyrozman/AndroidAPS/actions/runs/50548363361): APK build 9 min, tests 21.5 min. An emulator on
    a hosted runner, API 31, no device profile (the default 320 x 640 screen, as CircleCI). It runs `TandemUiTest`,
    then `TandemScenarioTest` through `.github/tandem-scenario-worker.sh` (the work list of the CircleCI worker,
    Tandem classes only), with the two app restart runs of `appKilledDuringABolus`. The job fails unless
    `TandemUiTest` prints "OK (n tests)" and every scenario item ends with 0.
  - **Codecov:** the acceptance job uploads the instrumented coverage (flag `instrumented`, `fail_ci_if_error`).
    `pump/tandem/` on `06712b2506`: 78.0 % (8,245 of 10,565 lines).
  - **Why not CircleCI:** CircleCI does not run a PR from a fork on the self-hosted runner. PR 5693 (`b9a125f25a`,
    2026-12-19): job 43196 failed at once with no step run, "Forked prs not allowed to run on OSS projects"
    (`oss-fork-on-runner`; the job needs `resource_class: nightscout/android`). Every PR from `andyrozman/AndroidAPS`
    gets this; it is not a test failure.
  - **Not known:** whether `TandemUiTest` passed on its first try. `RetryRule` runs a test again after a timeout, and
    the job is green when the second try passes. Look for `RetryRule: ` in `logcat.txt` of the
    `tandem-acceptance-results` artifact (kept 7 days).
  - **After a merge into `dev`:** add Tandem to `part_seconds` in `.circleci/scenario-worker.sh`, from the Collect
    lines of the first CircleCI run. Until then the class counts as the longest (999 s) and goes first, which is safe.
    The whole class took about 11.5 min on the local emulator.
  - **Open, `TandemUiTest` History row (from 2026-12-15, the user looks into it):** on a local AVD with CI's screen
    (API 33) it passed twice, each only on the second attempt.
    - The first attempt failed in `TandemUiTest.visitHistory`: the history screen loaded the bolus row
      (`BolusCompleted`, it was in the database), but `waitForVisible("BolusCompleted")` did not see it for 30 s. The
      test then took its "not found" path, and the second toolbar Back hit a `StaleObjectException` (the Data screen
      reloads itself twice at once). The real failure is the bolus row that the test did not see.
    - The second attempt may be a false pass: the new pump had no bolus row (only `PumpingResumed`), and the test
      still found "BolusCompleted" 0.1 s after the tap.
    - Possible cause (the user): the 3 texts on the Pump/Mobi overview that open History, Events or Notifications
      stay clickable while the queue runs, and they should be disabled then.
    - Fixed on the way (2026-12-15): on a small screen the "Permissions Required" sheet covers the whole screen and
      has no "Close sheet" node, so `ScreenDriver.waitForOverview` also presses Back when it finds the sheet's "Drag
      handle".
- **R Real pump:** not checked (needs a person and a pump).

### Unit tests and coverage (2026-12-17)

For C. JVM tests only (`:pump:tandem:testDebugUnitTest`): unit tests with mocks, and Compose screen tests on
Robolectric (see group 2 below); no emulator. They pass on CI with `853068e084` (2026-12-18). Coverage from
`:pump:tandem:createDebugUnitTestCoverageReport` (JaCoCo, lines). Not yet seen on Codecov.

- **Whole module:** 423 of 11,525 lines (3.7 %) before, 4,926 of 11,523 (42.7 %) with the unit tests, 7,596 of
  11,564 (65.7 %) with the screen tests (2026-12-18). 836 tests, 0 failures, 1 skipped (overview bug 4, see below).
  What is left: see "What has no tests yet".
- **Whole module, 2026-12-28, unit and emulator tests merged:** measured locally with the exclusions of
  `jacocoAllDebugReport`, on one build: the unit run (`:pump:tandem:testDebugUnitTest`, 970 tests, 0 failures,
  1 skipped) and `TandemUiTest` and `TandemScenarioTest` (38 tests) with `-e coverage true` on a temporary emulator
  (API 31), from the same classes.

  | Tests | Lines | Branches |
  |---|---|---|
  | Unit only | 8,348 of 12,179 (68.5 %) | 2,772 of 4,723 (58.7 %) |
  | Emulator only | 5,672 of 12,179 (46.6 %) | 1,586 of 4,723 (33.6 %) |
  | **Merged** | **9,853 of 12,179 (80.9 %)** | **3,196 of 4,723 (67.7 %)** |

  What the emulator tests add most (lines, unit only → merged): `mobi/ui/actions` 285 → 810 of 1,440,
  `mobi/ui/overview` 380 → 653 of 810, `mobi/ui/data` 0 → 263 of 701, `common/database/dao` 3 → 185 of 605,
  `common/service` 0 → 108 of 189, `common/comm/link` 0 → 27 of 102. Still low: `mobi/ui/data` (history and
  notification screens), `common/database/dao` (Room code), `common/comm/link` (the real BLE link, which the
  emulator replaces), and the debug, sound and pump info screens in `mobi/ui/actions`. Codecov merges the `unit` and
  `instrumented` uploads the same way, so it should show about 81 %; it can differ a little, because CI runs the
  scenarios in parts with retries and the unit job uses `-Pcoverage`. Not yet seen on Codecov.
- **Run time and test JVMs (2026-12-18):** each test JVM starts Robolectric once, about 20 s alone, but 50 to 85 s
  when all JVMs start it at the same time. Measured on 12 cores, tests already compiled, two runs each: the default
  of 6 JVMs 271 s and 268 s, 2 JVMs 211 s and 209 s, 1 JVM 213 s and 200 s (about 57 s of each is Gradle with no
  test). No failures in any run. `pump/tandem/build.gradle.kts` now sets at most 2 JVMs for this module only. The
  shared setup warns that fewer JVMs can bring out coroutine timing faults in other modules; none seen here. Not yet
  seen on CI.
- **Trap (found 2026-12-18):** a JUnit 5 test written as `fun x() = runBlocking { ... }` whose last line is a
  `verify` or `assertThat` does not return Unit, and JUnit skips it **without a message**. 20 of the 55 tests in
  `TandemMobiPumpPluginTest` never ran because of it (also some in `HistoryPostProcessorTest`,
  `CoreCartridgeActionsModelUnitTest`, `DbDataHandlerTest`). All are now `fun x(): Unit = runBlocking { ... }`; two
  of them then failed on their own setup (a refused cancel needs the pump's answer; a missing `expectedPumpState`) and
  were fixed.
- **`mobi` package:** `TandemMobiPumpPluginTest` (35 tests; plugin 476 of 815 lines), `TandemUiControllerTest` (18),
  `MobiOverviewViewModelTest` (40), `TandemMobiConnectionWizardViewModelTest` (34).
- **`common.comm` package:** 1,375 of 1,557 lines (88 %). New test classes: `TandemPumpCommunicationManagerTest`,
  `alerts/TandemPumpAlarmTest`, `alerts/TandemAlertsTest`, `qe/QualifyingEventHandlerTest`, `maint/TandemPairingManagerTest`,
  `maint/TandemPumpRemovalTest`, `history/HistoryPostProcessorTest`, `history/HistoryRetrieverMoreTest`,
  `ui/TandemUICommunicationTest`, `ui/CoreCartridgeActionsModelUnitTest` (the main file already has a class named
  `CoreCartridgeActionsModelTest`), and 3 tests more in `HistoryRetrieverTest`.
- **`common.database` package (updated 2026-12-21):** 342 of 993 lines; 342 of 349 without the Room generated
  `*_Impl` classes (50 before 2026-12-17). Measured with the package's own tests only (62 tests, 0 failures), so the
  package does not depend on other tests for its coverage. Mocks only, no database, as the user chose:
  `data/TandemHistoryConverterTest` (18 tests; 125 of 132 lines), `data/DbDataHandlerTest` (23; all lines),
  `cleanup/PumpDbCleanupTest` (6; all), `TandemPumpDatabaseTest` (4, with `Room.databaseBuilder` as a static mock).
  Added 2026-12-21: `dao/TandemDaoTest` (4; each DAO and the database class made with its real constructor and real
  calls for methods with a body, the Room queries stubbed), `data/dto/TandemHistoryRecordDtoTest` (2),
  `data/dto/TandemQualifyingEventDtoTest` (2), `data/defs/DatabaseDefsTest` (3). The DAOs have only abstract queries
  now; a DAO method with a body added later is tested in `TandemDaoTest` in the same way.
  - **Not covered:** the private `TandemHistoryConverter.printElement` (7 lines), which nothing calls; kept on
    purpose (user, 2026-12-21). The `*_Impl` classes and the auto-migrations (644 lines) run only with a real Room
    database (Robolectric or an instrumented test); not done. The CI coverage report does not leave `*_Impl` out
    (`buildSrc/.../jacoco-aggregation.gradle.kts`), so they count on Codecov.
  - **Room 3 (2027-01-01):** the database moved to Room 3 with dev41. The DAO functions are `suspend`, and RxJava is no
    longer used here. The mock tests stay. `TandemPumpDatabaseFileTest` (7) is new and opens real files: files of
    versions 1, 4 and 5 keep their records, and each DAO query runs. It is needed because a failed migration makes the
    file empty (`fallbackToDestructiveMigration`) and the user sees no error.
- **Not covered, on purpose:** the connect timeouts of `TandemPumpCommunicationManager` (30 s, 60 s, 180 s) and the
  watchdog of `HistoryRetriever`; they read the clock and sleep directly, so a test would wait that long. The
  pumpX2 link (`PumpX2TandemLink`, see T2).
- **Other test fixes (same day):**
  - `PumpDefsTest` (`:pump:common`) follows the history groups that are now set per pump, the `TextRef` translation
    and `getDisplayValue()`.
  - `PreferenceKeySnapshotTest`: the 30 Tandem keys were missing in `app/src/testFull/resources/prefs-schema.txt`; the
    test wrote them. All Tandem keys are `exportable = true` (the default), also the pair code, the shared connection
    data and the pump state keys (`tandem_last_tbr_id`, `tandem_pump_id_rounds`). To check: should any of them stay
    on the phone? With the new file the test passes (after the KSP caches of `:pump:diaconn` and
    `:pump:omnipod:dash`/`eros` were deleted, they had a broken snapshot).
  - `RawPreferenceStoreScanTest`: it failed on two unused `SP` imports (`TandemDataConverter`, `PumpConnectionManager`
    in `:pump:common`); removed, the test passes. The dead `SP` mocks in `TandemDataConverterTest` and
    `ProfileSegmentTest` are removed too.

Bugs the tests found (all fixed 2026-12-17 in the code, each with a test; not tested on the real pump):

1. **History records read on the second try were never post processed.** `HistoryRetriever.addMissingItemsInChunk`
   made the requests for missing records with `newHistory = false`, so a bolus or TBR in a gap was stored in the
   driver database but never reached PumpSync. Now the requests keep `newHistory` of the chunk.
2. **A missing last record of a chunk was never asked for again.** Same function: a gap of one record at the end of
   a chunk (or a chunk of one record) gave no range. The gap search is rewritten; tests in `HistoryRetrieverTest`.
3. **A cannula fill could stop the whole history batch.** `HistoryPostProcessor.postProcessHistory` read the first
   therapy event with `[0]`. With no event it threw, and no other record of the batch was processed. Now it logs a
   warning and leaves the site change unassigned, so a later history read can try again.
4. **The qualifying event limit was wrong.** `QualifyingEventHandler.filterQualifyingEventsAndLimit` did not use
   `itemLimit` and gave 14 events, not 15. Now `take(itemLimit)`; the list is newest first, so the newest are kept.
5. **Overview battery text** (`MobiOverviewViewModel.updateBattery`): a second line overwrote the "-" for no battery
   value. Removed.
6. **Overview observers were not stopped** (`MobiOverviewViewModel.onCleared`): `ioScope` was not cancelled, so the
   three preference observers kept running. Now cancelled.
7. **The history period TODAY gave all the history.** `DbDataHandler.getHistoryRecords` made the start time with
   `GregorianCalendar(day, month, year, 0, 0)`; the order is (year, month, day), so the start was in about the year
   22. Fixed by the user; the test `the TODAY period reads the history since midnight of today` passes.
8. **A refused or lost bolus permission left the bolus in the overview** (`TandemPumpConnector.sendBolus`):
   `activeBolusData` stayed set, so the overview showed a bolus that did not run. Now cleared (2026-12-18).
9. **The quick bolus setting 2.0 U threw** (`TandemPumpConnector.setQuickBolus`): it looked up
   `QuickBolusIncrement.valueOf(quickBolusType.name)`, and `QuickBolusType.UNITS_2_O` has the letter O. Now it uses
   `quickBolusType.quickBolusIncrement` (2026-12-18). The enum name is not changed: it is stored in the settings.
10. **A bolus status the code does not know crashed the bolus check** (`TandemPumpConnector.pollBolusUntilDone`):
    the status is null for an id other than 0, 1, 2, and the `when` threw. Now it goes to the else branch and the
    poll goes on (2026-12-18).
11. **A planned quick bolus write could break every status read** (`TandemMobiPumpPlugin`, Custom_2 refresh and
    `setQuickBolus`): when a full read had already written the quick bolus (and set `newQuickBolusType` to null), the
    planned Custom_2 refresh threw on `newQuickBolusType!!`, and the entry stayed planned, so each later status read
    threw too. Now `setQuickBolus` takes the type as a parameter, and Custom_2 with no new type does nothing and ends
    the entry (2026-12-18). Test in `TandemMobiPumpPluginMoreTest`.
12. **Notifications with values had a wrong text** (`PumpUtil.sendNotification(type, vararg parameters)` in
    `:pump:common`, used by all drivers on `PumpUtil`): `resourceHelper.gs(id, parameters)` had no spread operator, so
    the array went in as one value (`TimeDifferenceTooBig`, the pump settings notifications). Now `*parameters`
    (2026-12-18). Test in `TandemPumpUtilTest`.
13. **The end of a pump removal took the user back in the wizard** (`TandemMobiConnectionWizard`, `onDone` of
    `tearDownExistingPump`): Continue on the existing pump screen goes on at once, and the removal ends some seconds
    later, then moved to the introduction from whatever step the user was on. Now it moves only when the user is
    still on the existing pump screen (2026-12-18). Test in `TandemMobiConnectionWizardTest`.
14. **A second press on fill cannula sent a second fill** (`FillCannulaScreen`): the button stayed on until the
    pump answered. Now one press sends one `FillCannulaRequest`; the button shows loading until the pump reports the
    fill, or for 10 s with no answer, then the user can try again (2026-12-18).
15. **A failed resume after the cannula fill looked like it worked** (`FillCannulaScreen`, resume dialog): when the
    pump did not report Running after 5 tries, the screen still marked the fill done and went back, with no message.
    Now it stays on the screen and shows the resume failure (`ca_resume_failed_title`, `ca_resume_failed_no_answer`),
    so the user can try again (2026-12-18).
16. **Restart of the tubing fill kept the old pump button state** (`FillTubingScreen`, restart after the exit): Complete
    was on before insulin flowed again. Restart now clears `fillTubingState` and `hasDisplayedFlow` (2026-12-18).
17. **The cannula fill amount was never shown** (`FillCannulaScreen`): `fc_filling_with` had `%1$d` but got a Double,
    so the user saw "FAILED to get string fc_filling_with". The string is now `%1$.1f U` (English only, it has no
    translations yet) (2026-12-18).
18. **Site reminder presets of 4 to 8 days all set 3 days** (`SiteReminderPreset`: all had 72 hours). Now 96, 120,
    144, 168, 192 (2026-12-18).
19. **Save moved the site reminder by one hour across a summer time change** (`SiteReminder`): it used the time zone
    offset of today. Now the offset of the reminder date (2026-12-18).

Not bugs, or open:

- `TandemUiController.disposeTandemUiCommunication` and its `lateinit`: works as expected (the user, 2026-12-17).
- **Open:** the first overview state is built before the preferences are read (`MobiOverviewViewModel`). Its test is
  `@Disabled`.
- **Open, dead code:** the carbs branch in `TandemMobiPumpPlugin.deliverBolus` cannot run (`deliverTreatment` refuses
  carbs).
- **Open, wizard (found by the screen tests 2026-12-18, not fixed):** `ConnectionCompleteScreen` does not scroll, so
  Finish is off screen on a small screen; System Back on the error screen goes back to the error; picking a device
  does not stop the BLE scan; Back from pairing cancels nothing; hard coded texts ("Back", "(selected)", "x/6
  digits", the existing pump labels); `tandem_wizard_existing_pump_message` gets 3 values but has no placeholders.
- **Open, cartridge screens (same, not fixed):** cancel during a cannula fill only goes back and sends no stop (is
  there a stop on the pump?); Back after a finished tubing fill still asks "cancel fill?" and sends the exit again;
  `ChangeCartridgeScreen` and `FillTubingScreen` call `refreshMainAppData` inside composition (harmless now, the
  receiver adds to a set); `ChangeCartridgeScreen` gives `currentStep - 1` to the step indicator, the others
  `currentStep`; in the wait loops of the other screens `return@repeat` does not stop the loop, it only skips one
  wait (fixed only in `FillCannulaScreen`). No path sends a command while an alarm or alert is active.

#### What has no tests yet (2026-12-18)

Unit coverage of `:pump:tandem` on 2026-12-18: 3,485 of 11,517 lines (30 %). The 8,032 lines not covered, in four
groups (the numbers of 2026-12-28 are in "Unit tests and coverage" above: unit 68.5 %, merged with the emulator
tests 80.9 %):

1. **Driver logic (about 1,200 lines). Done 2026-12-18, except `TandemProfileManagement`.** Unit tests with a mocked
   `TandemPumpCommunicationManager` (real pumpX2 answers).
   - `TandemPumpConnector` 1 → 603 of 646 (`TandemPumpConnectorTest`, `TandemPumpConnectorBolusTest`). Not covered:
     the bolus paths that end only after 30 s or more, a connect to a new address. The `ErrorResponse` branches
     cannot be reached (the communication manager matches answers by their opcode); if one came, some casts (as in
     `getTime`) would throw.
   - `TandemProfileManagement` 1 of 355. **Left out on purpose** (the user, 2026-12-18): it will still be extended,
     tests now would have to be written again. **Tests added 2026-12-28**, after the new profile write: 102 tests in
     `TandemProfileManagementSetupTest` and `TandemProfileManagementWriteTest` (see "Profile write with two AAPS
     profiles"). Coverage 581 of 686 lines; without `sendBasalProfileOld` (69 lines, to be removed) 581 of 617 (94 %).
   - `TandemPumpConnectionManager` 0 → 89 of 89, `TandemPumpUtil` 33 → 118 of 136, `TandemPumpStatus` 110 of 110.
   - `TandemMobiPumpPlugin` 476 → 797 of 815 (`TandemMobiPumpPluginMoreTest`, and the 20 tests of
     `TandemMobiPumpPluginTest` that did not run before, see the trap above).
2. **Compose screens (about 5,500 lines, all 0).** Cartridge screens (`FillCannulaScreen`, `FillTubingScreen`,
   `ChangeCartridgeScreen`, `SiteReminder`, workflow and panels), action screens (`DebugCommands`, `Actions`,
   `SoundConfiguration`, `StartStopInsulinScreen`, `PumpInfo`, status header), data screens (History,
   Notifications, `DataDisplayMain`, `QualifyingEvents`), wizard screens, `MobiComposeContent`, `ComposeComponents`.
   A JVM unit test cannot run a Composable: this needs Compose UI tests (Robolectric or a device). `TandemUiTest` on
   CircleCI covers a part, in the instrumented upload only. The ViewModels (overview, wizard) have unit tests.
   - **Started 2026-12-18 with Robolectric**, as Carelevo does it: `id("compose-test-module-dependencies")` in
     `pump/tandem/build.gradle.kts` (Robolectric, compose-ui-test, JUnit 4 through the vintage engine), tests with
     `@RunWith(RobolectricTestRunner)`, `@Config(sdk = [35])`, `@GraphicsMode(NATIVE)`, `createComposeRule()`. They run
     in `testDebugUnitTest`, so the JVM CI job (`unit-tests.yml`) and `jacocoAllDebugReport` take them with no change.
     First screen: `StartStopInsulinScreenTest` (11 tests; each test gives the screen its own `TandemUIDataStore`
     through `LocalTandemDataStore`, and a fake `sendPumpCommands` acts as the pump). `StartStopInsulinScreen.kt` 202 of
     240 lines; not covered: the alert banner, the wait loop of the stop, and the two previews (only `*Previews.kt`
     files are excluded from coverage). The first Robolectric test of a run takes about 25 s to start.
   - **Wizard, 2026-12-18:** 72 tests in `mobi/ui/wizard/` (`WizardNavigationTest`, `TandemMobiConnectionWizardTest`
     and one class per screen). `mobi.ui.wizard` 446 of 452 lines, `mobi.ui.wizard.screens` 497 of 498. Found bug 13
     and the open wizard points above.
   - **Cartridge screens, 2026-12-18:** 112 tests in `mobi/ui/actions/cartridge/` (one class per screen, with
     `CartridgeScreenTestSupport.kt`: a fake pump link, the real strings, the real `CoreCartridgeActionsModel` with
     mocks). 1,728 of 1,804 lines; `FillTubingScreen` is lowest (359 of 407), its site step is switched off in the
     code (`displaySiteStep = false`). Found bugs 14 to 19. Not tested: choosing a site on the body picture (core:ui),
     pull to refresh (a swipe does not start it in Robolectric), the 10 s and 60 s polls. In Robolectric a touch on an
     `ExposedDropdownMenu` item is not taken; the test runs the item's click action instead.
   - **Still 0:** the data screens (`mobi.ui.data`, 691 lines), most of `mobi.ui.actions` (284 of 1,418: debug
     commands, sound configuration, pump info), the overview screen (377 of 784, the ViewModel only).
3. **Android and BLE (about 350 lines).** `TandemService` 0 of 189, `PumpX2TandemLink` 0 of 61 and its factory (T2
   exception), `di` 0 of 12. Need an Android runtime or the radio; the scenarios run the service on CircleCI. No unit
   tests planned.
4. **Room generated code (644 lines, checked 2026-12-21).** The DAO `*_Impl` classes (536), `TandemPumpDatabase_Impl`
   (102) and the two auto-migrations (6). `TandemPumpDatabaseFileTest` runs them since 2027-01-01 (not measured). Counted on
   Codecov (`*_Impl` is not excluded).

Small gaps (about 120 lines): done 2026-12-18 with group 1. Left: about 20 lines in classes with only a constructor
or getters (`PumpStateX2`, `PumpConfigurationDto`, `PumpProfileDto`, the response DTOs with no logic).

### Profile write with two AAPS profiles (old list item 1, done 2026-12-28, not committed)

This is fix A of "Profile write that fails halfway" below, written by the user. Code:
`common/driver/connector/helpers/TandemProfileManagement.kt` (moved from `connector/`). The old write is still there
as `sendBasalProfileOld`, to be removed later. Logging is still at error level, to be changed to debug or info later.

- **The idea:** AAPS keeps two profiles of its own on the pump, "AAPS A" and "AAPS B" (`PROFILE_A_NAME`,
  `PROFILE_B_NAME`). A write always goes to the one that is not active (the target). Only when the target was
  written and read back correctly does AAPS make it active (`SetActiveIDPRequest`). A failure at any step leaves the
  old profile active, so the pump never runs a half profile. The user's own profiles are kept.
- **Setup (`readPumpProfilesStatusAndSetupPumpIfNeeded`), at each AAPS start:**
    - Reads `ProfileStatusRequest` and the settings of each profile. Note: `ProfileStatusResponse.getIdpSlotIds()`
      gives only `numberOfProfiles` entries, not 6. Loops that went to 6 crashed (`IndexOutOfBoundsException`);
      fixed 2026-12-28 (`indices` and `getOrNull`).
    - A second "AAPS A" or "AAPS B" is renamed to `IdpId_<id>`.
    - When an AAPS profile is missing, it is made (`CreateIDPRequest`, with segment 0 of the new profile). With no
      profile on the pump, "AAPS A" is made and active, "AAPS B" is the target. With one profile (the pump's
      default), it is renamed to "AAPS A", "AAPS B" is made and is the target; the old profile stays active until
      the first write (on purpose, the user).
    - After the setup both AAPS profiles are always on the pump, and the target is the one that is not active.
    - Profiles cannot change while AAPS runs (no edit on the Mobi, ControlX2 cannot run with AAPS). A change made
      outside AAPS is fixed at the next start. Later writes only read the status.
- **Write (`sendBasalProfile` → `writeBasalProfileInternal`):**
    1. A Mobi only. More than 16 segments: `TandemBasalProfileError` and failure. `validateProfileSegments`: the
       first segment at 0, the segments in order, not empty.
    2. Setup (see above), then read the target (`getBasalProfileInternalBySlotIndex`).
    3. `updateTargetProfileSettings`: `SetIDPSettingsRequest` for the DIA (`CHANGE_INSULIN_DURATION`, from the AAPS
       profile, default 5 h in `TandemDataConverter`, in minutes) and carb entry off (`CHANGE_CARB_ENTRY`), only
       when they differ. A refused change stops the write.
    4. The old segments of the target are deleted (not when the setup has just made the target: then segment 0
       came with `CreateIDPRequest`). Segment 0 is changed with `MODIFY_SEGMENT_ID`, the others are made with
       `CREATE_SEGMENT`, always with segment index 0: the pump adds it at the end (an index 1..x forces the
       position and gives an error when it is wrong; the user).
    5. Read-back: `validateInactiveProfile` (the target is still not active, DIA and carb entry are right) and
       `verifyBasalProfile` (each segment compared with what was sent).
    6. `switchToTargetProfileAndCheck`: `SetActiveIDPRequest`, then slot 0 must be the target.
- **Tests (2026-12-28)**, with a shared fake pump `FakeProfilePump` (marked UNVERIFIED: its rules come from the
  emulator and from the user, not from a capture of the real pump). It answers all profile requests, keeps the
  emulator's segment rules (CREATE with index 0 adds at the end, 16 at most, no two segments with the same start,
  the last segment cannot be deleted, slot and idpId must match) and has faults: no answer, an answer lost after the
  pump did the work, a refusal (also after N requests), a basal stored with an offset, settings answered OK but not
  changed, no answer to the status read after a switch. Added later the same day: no answer after N requests, a
  switch answered OK but not done, a segment delete answered OK but not done, a segment answer with the wrong index,
  and a profile made active outside AAPS.
    - `TandemProfileManagementSetupTest` (38, then 59): all setup cases (0 to 6 profiles, duplicates, AAPS profiles missing
      or active, changes made outside AAPS found at the next start, failures during the setup). The 20 added: every
      branch of the setup for 2 and for 3 or more profiles (AAPS A or B missing, one or two of each, active or not),
      the fallback when no AAPS profile is active, and a refused rename, create or status read in each branch. The
      last one added: no AAPS A and two AAPS B, the pump refuses the rename of the second AAPS B.
    - `TandemProfileManagementWriteTest` (32, then 43): normal writes (A and B in turn, user profiles not touched, extra
      segments deleted, 16 segments), new profiles (segment 0 not written again), settings, the checks before a
      write, failures during the write (the old profile stays active and the next write is complete), the switch
      refused or its answer lost. The 8 added: no answer to the first status read, the carb entry change refused
      after the DIA change, a segment start after 23:59, a switch answered OK but not done (the next write switches),
      no answer to the settings read of the target, a segment answer with the wrong index, deletes answered OK but not
      done (the read-back finds the segment count), no answer to the status read of the read-back. The 3 added
      last: a target in slot 3, 4 and 5 (AAPS profiles after three or more user profiles; all writes and the switch
      go to that slot, the user profiles do not change).
    - Two old tests changed to match the user's code: `TandemPumpConnectorTest` (stub of `sendBasalProfile`) and
      `TandemMobiPumpPluginMoreTest` (the "Status Refresh (Mobi QE)" read).
    - Result: `:pump:tandem:testDebugUnitTest` 938 tests, 0 failures, 1 skipped. With the 28 added tests: the two
      classes 98 tests, 0 failures. With the last 4 tests: 102 tests, 0 failures; the whole module 970 tests,
      0 failures, 1 skipped.
    - **Coverage of `TandemProfileManagement` (2026-12-28):** 581 of 686 lines, 378 of 523 branches. Without
      `sendBasalProfileOld`: 581 of 617 lines (94 %), was 514 (83 %). Not covered, about 36 lines:
        - The checks in `validateInactiveProfile` and `verifyBasalProfile` that `getPumpProfileDto` already makes
          (no status, wrong settings id, missing or wrong segment): they cannot fail after a read that passed.
        - "Unexpected response" after each request (a cast): the communication manager matches answers by opcode.
        - An invalid slot index in `getPumpProfileDto`, and "too many segments" in `validateProfileSegments`
          (`sendBasalProfile` stops such a profile before).
        - Getters that nothing calls (the injected objects, `getIdpStatusId`); `getActiveBasalProfile` (the connector
          tests mock this class).
- **Open points (small, from the review):**
    - The DIA is not checked against the pump's range (thought to be 2 to 8 h, not checked on the Mobi).
    - The carb ratio is sent ×1000 with no rounding to a pump step. If the pump rounds it, the exact compare in
      `verifyBasalProfile` fails and no write can succeed. Check on the real pump (R25).
    - The `profile` parameter of `verifyBasalProfile` is not used.
    - `TandemDataConverter` makes a new segment only where the basal changes (older code); a change of only carb
      ratio, target or ISF does not make a segment.
- **Emulator (2026-12-28, not committed):** `TandemPumpEmulator` did not answer `RenameIDPRequest`,
  `DeleteIDPRequest`, `SetActiveIDPRequest` and `SetIDPSettingsRequest` (BAD_OPCODE). Now it does, with the rules of
  `FakeProfilePump`, all marked UNVERIFIED:
    - Rename: an unknown id is refused (status 1).
    - Delete: the active profile and an unknown id are refused.
    - Set active: the profile goes to slot 0; an unknown id is refused.
    - Settings: DIA or carb entry; refused when the id is not the one in the slot of the request (as for a segment).
    - Create: refused after 6 profiles (`MAX_PROFILES`).
    - The slot order is in one place now (`profileSlots`). All four requests are `EmulatedCommand.BASAL_PROFILE`, so
      the profile faults of a test hit them too.
    - `TandemPumpEmulatorTest`: 8 new tests; emulator tests 40, 0 failures.
- **Scenarios (2026-12-28, temporary emulator `citest_local`, FAST):** `TandemScenarioTest` OK, 38 tests (932 s):
  34 PASS, 3 skipped by assumption (the two extended bolus tests and `appKilledDuringABolus`, as before),
  `aSuspendOnThePumpIsRecorded` ignored. No RetryRule, no crash, no "no answer known" from the emulator. The log has
  the new requests (create, rename, settings, set active), so the pairing ran the setup and the writes switched
  profiles. The test profile is flat, so a write is one segment; `aProfileWhoseAnswerIsLostIsKnown` passes. The
  restart pair and `TandemUiTest` were not run.
- **Real pump:** tested by the user, 2026-12-28 (R25).
- **Full test run before the check-in (2026-12-28, after the user's last changes in `TandemProfileManagement`,
  `HistoryRetriever`, `HistoryPostProcessor` and `TandemMobiPluginVersion`):**
    - JVM: `:pump:tandem` 938 tests, 0 failures, 1 skipped; `:pump:tandem:emulator` 40 tests, 0 failures.
    - Temporary emulator `citest_local` (API 31, FAST), new build:
        - `TandemScenarioTest` OK, 38 tests (903 s): 34 PASS, 3 skipped by assumption (the two extended bolus tests and
          `appKilledDuringABolus` in a normal run), `aSuspendOnThePumpIsRecorded` ignored.
        - Restart pair (`appKilledDuringABolus`, `killRestart 1` and `2`): both OK (38 s, 43 s).
        - `TandemUiTest` OK (389 s).
        - Logcat of all runs: no RetryRule, no crash, no "no answer known" from the emulator.
    - Full CI JVM suite (`testFullDebugUnitTest testDebugUnitTest jvmTest testAndroidHostTest :desktop:shell:test`,
      `--continue`, 53 min): BUILD FAILED with two failures, none in Tandem code. About 14,000 tests ran in 54 modules
      (some modules came from the build cache), 1 failure, 8 skipped.
        - `:plugins:sync:compileAndroidHostTest`: `LoadBgWorkerTest` does not compile ("No value passed for parameter
          `legacyBgRetriever`"). It comes from the local NS patch, which is never committed; so the `:plugins:sync`
          host tests did not run in this suite.
        - `:pump:dana:danars:emulator`: `EmulatorBleTransportTest.deferredPairingKeyIsDroppedWhenTheConnectionEndedFirst`
          (expected 1 message, got 2). Nothing under `pump/dana` was changed; the class run alone passes (9 of 9), so
          it was a timing failure under the load of the full run.

### Profile write that fails halfway (list item 1, 2026-12-14)

**Fixed 2026-12-28 with fix A, see "Profile write with two AAPS profiles" above.** The text below is the state
before that fix.

How the write worked before (`TandemPumpConnector.sendBasalProfile`): it changes the active profile (slot 0) in place. It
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
  `TempRateRequest`, which has no `tempRateId`, so AAPS got the TBR only from the history, then thought to be 10 to
  15 minutes later (IOB too low for a high TBR in that time; since 2026-12-21 it is up to 5 minutes, see "History read
  from the wrong end"). A temporary id was not used: a cancel or a new TBR can come in before the history read. Now `retrieveTemporaryBasal` reads `TempRateStatusRequest` (opCode 30), which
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
    at the next history read (up to 5 minutes; it was 10 to 15 before the fix of 2026-12-21). The user: this does not happen in real use.
  - A TBR stopped outside AAPS is stopped in AAPS at the next status read (`checkTempBasalAgainstPump`), up to 5
    minutes late. That sets `endId`, after which the exact end in the history is ignored.
  - The batch is logged as JSON at error level on purpose, while testing.
  The emulator writes its history at once, as a real Mobi does (the "5 to 10 minutes later" of 2026-12-15 was the
  driver bug, see "History read from the wrong end"). The scenario only checks what the driver does with the record,
  not when it comes.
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
  pump's own alarm reaches the user (`TandemPumpAlarm`); with a lost answer the two cannot be told apart.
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
- `src/appTest/kotlin` of this module: `TandemPumpUnderTest`, `TandemScenarioTest` and `TandemUiTest`. The app build finds them.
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
| aSuspendInControlX2IsRecorded (Tandem only) | PASS (2026-12-22, after the suspend and resume fix; was IGNORED from 2026-12-15, before that FAIL) | driver: a stop made in ControlX2 was not recorded (8); old list item 1 |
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
   - 2026-12-22: the history records are now used (the user, not committed). See "Suspend and resume from the
     history". `aSuspendInControlX2IsRecorded` is still ignored and has not been run with the change.

Proposed order (not agreed yet): fix 3 first (safety, stands alone), then 2, then 1. Each fix: the failing scenario first,
then the fix, then a test on the real pump, then a commit.


***

## Opened Issues (Mobi)


