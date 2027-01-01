---
name: pump-driver-v2
description: Bring an existing pump driver to the current acceptance requirements ("version 2") - pump alerts, Bluetooth version 2 (BleCentral and BleLink in place of BleTransport) and shared code (KMP) - with a real-pump test after each step. Use when moving a driver off BleTransport, when a driver moves to Alerts or to commonMain, or when planning which driver moves next.
---

# Moving a pump driver to version 2

"Version 2" is what `_docs/PUMP_DRIVER_ACCEPTANCE.md` asks of a driver today. A driver that passed the first version
of that file still has to meet:

- **A1-A10 and T4:** its alarms go through `Alerts` (`_docs/PUMP_DESIGN.md`, sections 2 and 4).
- **T2:** it talks through `BleCentral` and `BleLink` (Bluetooth version 2), and its emulator is an
  `EmulatedPeripheral`.
- **K1-K3:** its code is in commonMain, it is registered per platform, and its shared tests run on iOS.
- **T1** with the date and the firmware of each real packet, and **R14**.
- The R tests that each change touches, on a real pump.

Seven drivers have moved: Carelevo (November 2026, the first one; Bluetooth version 2 itself came with it,
`e65ec50654`), Dana RS / Dana-i, Diaconn G8, Equil and Medtrum (December 2026), and Omnipod Dash and Omnipod 5 (December
2026, on the branch `o5`; the real-pod tests of the move are still owed). This skill is written from them. Each step names the Dana commits:
read them when a step is not clear. How to flip a module to KMP is in the `kmp-module-flip` skill, how to build an
emulator and its scenarios is in the `pump-emulator-scenarios` skill. This skill does not repeat them.

**Keep this file up to date.** When you move a driver and hit something that is not written here, add it. When a
driver has moved, remove it from "Drivers still on version 1" at the end.

## Rules

- **One step, one commit, one real-pump test.** Each step below changes one thing and is tested on the real pump
  before the next one starts. With two changes in one test, a failure does not say which one broke the pump. (The
  user, 2026-12-01: "test every step on pump to not break it".)
- **Tests first.** Before a step, cover what it touches with tests that pass on the old code. The same tests then
  show that the step changed nothing. (The user, on Carelevo: "make sure everything we touch is covered by tests
  before migration".)
- **Capture before you change.** Real bytes and real timing come from the pump, not from the code (step 0).
- **Move the calls, not the protocol.** The Bluetooth step changes how the driver reaches the radio. The packets,
  their order and the rest of the pump's protocol stay as they are. Do not write a class that copies version 1 on
  top of version 2 (decided 2026-12-01). A driver that already has a seam of its own implements that seam on
  `BleLink`, as Carelevo did with its `GattConnection` (`BleLinkGattConnection`).
- **Keep each wait that the pump was tested with**, unless the real pump has been seen to work without it. Remove
  only the waits that were there for the Android Bluetooth stack: version 2 runs the operations of a link one at a
  time and waits for each result. Say at each kept wait that it is not known whether the pump needs it, as
  `BLEComm.WRITE_DELAY` does (50 ms before each 20-byte piece).
- **An update must keep the user's pairing.** Users update the app and do not pair again. Every step except the
  wizard's must work with the keys, the bond and the device id that the old build stored. Install over the old build
  and test before you pair again. Dana's keys were stored with Android's Base64, which ends them with a line break,
  and the Kotlin decoder refuses that until it is trimmed (`BLEComm.decodeStoredKey`). Equil keeps its
  pairing in a state that Gson saved, with joda fields in it. The move to kotlinx reads it
  (`EquilStateJsonTest`, with states from a phone log). Then the real phone must show the pump as paired
  after the update, and after one more app start, which reads the state that kotlinx saved.
- No driver change is pushed before its real-pump test. Run the checks of
  `CLAUDE.md`, "Verify Before You Push", before each push.

## Order of work

| # | Step | Dana commits | Real pump after it |
|---|---|---|---|
| 0 | Capture: the pump's packets, timing and alarms | `54155b6433` | - |
| 1 | Alarms through `Alerts` | `90dbaab35b` (Omnipod: `04d291ea99`, `b8a4ce8277`, `3332a29d8e`) | a status read; R14 (on the emulator if no alarm is harmless) |
| 2 | Emulator: one pump side behind both radios | `cdff353260` | - (emulator only) |
| 3 | Pair wizard: scan and bond through the central | `7ed7ff7919` | R1 with a new pairing |
| 4 | The driver's link on `BleCentral`/`BleLink`, version 1 deleted | `f5865993d4` | R1-R12 |
| 5 | Shared code, K1-K3 | `15456539ff` ... `8d058db1b1` | after each part: status, screens, a bolus, the loop's temp basals |
| 6 | History database shared, iOS registration | `5a90da2ee0`, `2d76c81c61`, `5f117feba8` | old records still there, every history category read |
| 7 | T1 and the R list complete | `6a08cca8ae` ... `8b2378d06e` | what is still missing of R1-R14 |

Steps 1 and 4 both come before step 5: the old alarm code (Android notifications) and the version 1 transport
(Android only) cannot go to commonMain. Their order between them is free. Copy Dana's: the alarms first, while the
capture of step 0 is fresh. (Carelevo moved its Bluetooth first, because `Alerts` did not exist yet.)

## Step 0: capture

- Turn on the driver's Bluetooth log, make the phone's log buffer larger (`adb logcat -G 16M`) and write the log to
  a file for the whole test (`adb logcat -v threadtime > file`). Keep requests and answers.
- Do what the driver does: a status read, a bolus, a bolus stopped by the user, a temp basal and its cancel, an
  extended bolus and its cancel, a profile write, a read of every history category, a saved setting, a clock set.
  Keep the bytes and the times.
- Find out how the pump sends its alarms: which message, at once or at the next link, and what the user must
  confirm on the pump. Raise only alarms that do no harm. A Dana-i2 set to switch itself off after 1 hour without a
  button press never did, because AAPS connected every 5 minutes: an alarm that the loop's links reset is no test.
- Each packet becomes a T1 test with its date and firmware (`DanaRsRealPacketsTest`,
  `DanaRsRealHistoryPacketsTest`).
- Make sure that each command logs its answer. A command that overrides the shared answer handling can skip the log
  line: the Equil fill commands did, and their answers needed a second capture.
- Do not log the packets of a pairing or an unpair when they carry keys. The Equil encrypts them with a key made from
  the serial number, which the pump shows in its Bluetooth name. Such a command sets `carriesKeys`, and the link logs
  only the size of its packets.

## Step 1: alarms

- `PUMP_DESIGN.md` section 4 has a row for each driver with what changes. The acceptance file, section A, says what
  has to pass.
- One kind per title the user sees. A kind is protected when one of its causes affects dosing. T4 checks every cause
  (`DanaAlertKindTest`, `CarelevoAlertKindTest`).
- An alarm that the user confirms on the pump is an EVENT: the answer in AAPS ends only the AAPS alert, and there is
  no action for the pump (A5 is not possible; write the exception). A state that the pump's status shows (Dana: bolus
  block, time difference, daily limit near) is a CONDITION. Never guess the pump's alarm state from the link.
- Delete what the driver had of its own: notification ids, an alarm reporter, its sounds. A new preference key (the
  times the alerts were raised) goes into the golden list, `prefs-schema.txt` in the folder of the driver's module.
- The emulator raises the pump's alarms with the real bytes, so S9 runs. Before, the Dana RS emulator sent none and
  S9 was `@Ignore`d, which looked like a pass.
- A pump that the user changes (a pod, a patch): no new alert while the change runs, the user is already at it. A
  fault first found then still goes into the history once: the alert core writes the announcement only of an alert
  that rings, so the driver writes this one (`OmnipodAlerts.update` gives it back; Dash and Omnipod 5, 2026-12-09).
- A fault rings in the words of the user's own device when two drivers share kinds: the kind's title stays neutral
  for the alert settings, and each driver gives the title and text of the alert (`PodFaultTexts`).
- Before deleting a notification id, a string or a key, search every source type (`.kt`, `.java`, `.xml`). Eros is
  Java: a search in `.kt` only removed two ids that Eros still used, and only the Eros compile found it.
- A new `pluginScope.launch` (an announcement written in the background, for example) goes into the golden list of
  `PluginLifetimeWorkScanTest`, with what a cancel would do.
- R14 needs an alarm that does no harm on the real pump. With none, test the alarm screen on the emulator
  (`DanaRSUiTest.aPumpAlarmRingsAndIsSilencedOrDismissed`, `acf2d5105f`) and write the exception. Only a CRITICAL alert
  opens the alarm screen; a WARNING is a card with one sound. A screen test that pairs through the screens waits for
  the queue after it (`awaitQueueIdle`): a pump that writes its profile after the pairing keeps the link up meanwhile,
  the Diaconn G8 for 30 s, and `readStatusOnNewLink` waits for the link to close.
- `Alerts` writes the careportal note of every alert that is not INFO (on the master, when "Create announcements from
  errors" is on). A driver that wrote its own note for a pump alarm writes it now only for what does not ring, or the
  same record is written twice. Equil writes its own only for an alarm read late (INFO) and for "battery empty", which
  is no alarm (`EquilManager.recordInCareportal`).
- An alarm from the pump log takes the pump's time as `raisedAt`. A pump clock set in whole seconds, with records in
  whole seconds, is more than 2 s behind the phone at times (2.1 s seen), so the shared alarm scenarios allow 3 s
  (`PUMP_CLOCK_BEHIND_MS`).
- A level the pump sends (battery, reservoir) with several steps is one condition per kind, with the step in its key:
  a lower step ends the one before and is a new occurrence, which rings. A higher reading before the reservoir change
  is noise and keeps the step (`EquilAlerts.level`). A driver setting that turned such an alarm off goes: the kind is
  protected, and the user's choice is in the alert settings.

- One alert per occurrence, but a key per alarm code where a kind has many codes (`ComboAlerts`): while the user has not
  answered one error, another one must still ring. The cards that were posted under one id replaced each other.
- A text resource is not resolved as an argument of another one (`TextRef.AndroidRes` passes its arguments as they are).
  Give an alert its code as the argument, and the meaning of the code as its title.

## Step 2: emulator

- Split the emulator into the pump side (state, answers, history, timing; `DanaRsPumpSide`) and its radio. While
  the driver moves, the version 1 `BleTransport` and the version 2 `EmulatedPeripheral` both drive the same pump
  side, so the scenarios keep running at every step. The version 1 radio goes in step 4.
- The peripheral is short: copy `DanaRsEmulatorPeripheral` (device, services, advertisement, `onConnect`,
  `onWrite`, `onDisconnect`). It advertises what the real pump advertises, and nothing while it is out of range.
  Only the link that is up now may end the pump side's link: a late end of an older link must not. Give the pump
  side's link a number, and end only that number (`DiaconnPumpSide.linkDown`).
- `EmulatedBleCentral` records a subscription only after `onSubscribe` has returned. A pump side that sends at once
  from a thread of its own, as an alarm it held for the next link, sends before that and the packet is lost. Send a
  packet that did not arrive again for a short while, as long as its link is up (`DiaconnPumpSide`).
- The emulator module depends on the driver's common module, never on the driver. Then the driver can depend on the
  emulator without a cycle.
- A version 1 radio may hide link faults. The Equil one handled a write with no link up, and sent an answer after
  the driver's `disconnect()`. The pump side takes a packet only on the link that is up, and sends an answer only on
  the link it is for (`EquilPumpSide.received`, `deliverResponse`). Run the scenarios after the split: such a change
  can show a driver fault that the old radio hid.
- What only version 1 has stays in its radio: the write callback (`onCharacteristicWritten`), a new serial at a
  discovery scan, the raw scan record. Build the raw record from the pump side in the real pump's layout, so that
  version 1 reads the same bytes as before and version 2 gets them as sections (the Equil emulator did, until step 4
  removed its version 1 radio).
- One characteristic can carry both ways: the Equil's f001 is written and notifies (`EquilEmulatorPeripheral.UART`).

## Step 3: pair wizard

- Scan with `central.scan(ScanFilter(...))` in a job, and give the scan an end with `WizardScan` (`:core:ui`). A scan
  that cannot run ends with a `BleException`: catch it. `WizardScan` tells the user why (Bluetooth off, not allowed).
- Before the scan, the shared `BleReadyCheck` (`:core:ui`) with the driver's own central.
- Bond through `central.bonding`. It is null on iOS, where the system pairs by itself, so the code must work without
  it. A new pairing removes a bond the phone still has with that pump and waits until it is gone: a Dana does not
  answer a phone whose bond it has lost (`BleBonding.removeBondAndWait`). Then wait for `BONDED`. A pump that needs an
  encrypted link gets nothing while the state is `BONDING`.
- **Unpair (D10):** the queue closes its link when the pump is no longer set up, so the driver must not keep the link
  up by itself: Diaconn kept it for ever on firmware 3.58 ("permanent connection"), and its stop left it open (D1,
  D2). The unpair removes the phone's bond; with no app bonding (iOS) the screen tells the user to forget the pump in
  the Bluetooth settings.
- **The unpair calls `PumpSync.connectNewPump()` before it changes the state of the driver.** A driver that writes "no
  insulin runs" when its state changes writes it with the new serial. AAPS still knew the old pump then, so it refused the
  record and showed the card "Data is coming from different pump". Medtrum left the call to the observer of the serial
  setting, which came later (`MedtrumService.forgetBase`). The scenario of the unpair checks that there is no such card
  (`checkNoCard(NotificationId.WRONG_PUMP_DATA)`). An unpair that a screen starts runs to its end (`NonCancellable`): a user
  who leaves the screen at once otherwise stops it in the middle, with the link closed and the pump still paired.
- **An unpair must work with Bluetooth off.** The Combo asked for its pump object first, and with Bluetooth off that throws.
  Nothing was deleted then, and the pump was paired again after an app start. Delete what the driver stored in each case,
  and let the next pairing remove a bond that Android still has. Test it: switch the Bluetooth of the phone off
  (`svc bluetooth disable`), unpair, `am force-stop` the app and start it again. The pump must still be "not paired".
- Store the `DeviceId` as the scan gave it, and compare it as it is. Never connect to a MAC address that the pump
  reports in its own protocol: iOS has no MAC addresses.
- **A driver that keeps its device only in memory cannot connect on iOS in the background.** After an app start it has to
  scan, and iOS gives results in the background only for a scan with a service that the device advertises. A filter with
  only a manufacturer id or a name gives nothing there. So write down in step 0 which services the pump advertises, and
  store the `DeviceId`. Medtrum did neither (`MedtrumConnection.storedBase`, 2027-01-01). When a connect to the stored id
  fails, scan once and then take the stored id again: in the background the scan finds nothing. Do not store the address of
  a pump with a random address on Android: Android forgets the kind of the address, and the connect gets no answer.
- The wizard may talk to the pump directly, not through the queue (acceptance D2).
- **The same pump paired again is not a new pump.** Call `pumpSync.connectNewPump()` only when the serial differs
  from the stored one. Otherwise AAPS ends the temp basal that the pump still runs (`40124b33af`, with
  `DanaRSScenarioTest.theSamePumpPairedAgainKeepsItsTempBasal`). Check this in every wizard.
- **What the unpair ended comes back only with the same pump id** (D9, R15). The unpair ends the running temp basal and
  extended bolus in AAPS, and `PumpSync` puts them back after the new pairing only when the driver sends them with the
  pump id it used before. A driver that keeps the pump log it has read does not read their start again, and a record
  made from the status has another id: Diaconn counted its temp basal from the new pairing only, and no extended bolus
  at all. It now sends them again from the stored start records (`DiaconnLogStart`).
- **Another pump paired removes the old one**, so no alert of the old pump stays (A6). Compare with the name stored
  before the pairing, not with what the driver holds: the Dana RS wizard sets the new name for the handshake, so the
  plugin compared the new name with itself and kept the old pump's alerts (`DanaRSPlugin.changePump(previousName)`).
- **A device can send two manufacturer blocks with one company id.** A real Equil 5.4 does: its state in the
  advertisement packet, its device info in the scan response. `Advertisement.manufacturerData` keeps one block per
  company (Android keeps the last), so read such a device from `Advertisement.manufacturerBlocks`, which keeps every
  block in order. Android fills it from the raw record. iOS joins the blocks of one company into one (the Equil's state
  and device info as 26 bytes), and its first report of a scan, before the scan response, holds the state only. So
  find the state in a way that works for every form: `EquilAdvertisement.statusOf` takes the first 20 bytes of the
  first block that is long enough. Test it with the real bytes of both phones (`EquilAdvertisementTest`). The emulator
  advertises both blocks and puts the wrong one in `manufacturerData`, as Android does, so a driver that reads the map
  fails its tests.
- **A wizard keeps the newest advertisement of each pump of the scan**, not only its name: the Equil wizard takes the
  newest log index from the state of the pump the user selects.
- **The emulator gives a new pump its serial the first time it advertises**, and keeps it. Each pairing of the tests
  then has a pump of its own, and the driver finds no records of an earlier one under its serial. The version 1
  scanner of the Equil emulator gave a new serial at every wizard scan; an emulated peripheral cannot see a scan start.
- **A wizard step that fails and goes on must show its error after the move.** The move to the next step clears the
  error. The Equil detach set its "Connection error" first and then moved, so the user never saw that the pump was not
  reached (`EquilWizardViewModel.startUnpairDetach`, 2026-12-13). Test each failure path for the error on the next
  step.
- **Store the address before the first command that does not carry one.** A wizard step talks to a pump that the
  state does not hold yet, so the first commands carry the address themselves (the Equil's `CmdDevicesOldGet` and
  `CmdPair` do). The command after them does not, and the driver reads the address from the state: it must be stored
  before that command is sent, not after it has succeeded. **Android hides this**, because the command queue holds
  the link of the step before for 5 s (`defaultDisconnectWaitSeconds`) and the command goes out on the open link
  without an address. On iOS the wait is 0, the link closes at once, and the command has to connect again: with no
  address the Equil connected to nothing and failed only when the connect timeout ran out, which the user saw as
  "pairing error" (a real Equil on a real iPhone, 2026-12-13, `EquilWizardViewModel.pumpSettings`). So **run the
  wizard of every moved driver on an iPhone with the real pump**, not on Android alone: the order of the steps is
  shared code, and only the iOS timing shows an order that is wrong. A driver that cannot connect because it has no
  address says so in the log and fails at once (`EquilBLE.writeCmd`); it does not wait for the timeout.

## Step 4: the driver's link

| Version 1 (`BleTransport`) | Version 2 |
|---|---|
| `adapter.enable()` | nothing: the app cannot switch Bluetooth on; read `central.adapterState`, ask with `BleReadyCheck` |
| a permission check, or a Bluetooth broadcast receiver of the driver | `central.adapterState` |
| `scanner.startScan()`, `scannedDevices`, `stopScan()` | `central.scan(filter)`, collected while it should run |
| `ScannedDevice.scanRecordBytes` | `Advertisement.manufacturerData` (or `manufacturerBlocks`, see step 3), `serviceData`, `serviceUuids`; there is no raw record (iOS has none) |
| `adapter.createBond`, `isDeviceBonded`, `bondState`, `removeBond` | `central.bonding`: `createBond(device, timeout)` waits for the end, `bondState(device)` is a flow |
| `gatt.connect(address)`, `discoverServices()`, `findCharacteristics()` | `central.connect(DeviceId)`: one call, a `BleResult<BleLink>` with its `services` |
| `enableNotifications()` and `onDescriptorWritten` | `link.subscribe(characteristic)`, Ok when the device has confirmed it |
| `onCharacteristicChanged` | `link.incoming`, collected once |
| `writeCharacteristic(data)` and `onCharacteristicWritten` | `link.write(characteristic, data, type)` and its result; the driver cuts to `maxWriteLength` |
| `onConnectionStateChanged(false)` | `link.state` leaves `LinkState.Up` |
| `disconnect()`, `close()` | `link.close()` |
| `pairingState` of the transport | a `SharedFlow` of the driver |

How Dana RS runs a link (`BLEComm.runLink`):

- One job per connection. `connect` starts a new job after the old one has ended. Data and the end of an old link
  must not touch the new connection: each check compares the job (`linkJob === self`).
- One collector of `incoming` and one writer coroutine, which takes the pieces from a channel in order. The handshake
  starts when `subscribe` is Ok.
- The job waits until `link.state` leaves `Up`, then closes the link in `finally`, under `NonCancellable`, and resets
  what AAPS knows of the connection.
- At the end of a link, stop the writer but let the reader finish (with a short limit) before the rest is cancelled.
  `incoming` ends with the link, so the wait is short. A reader cancelled at once can lose the last packet: one that
  was waiting gets the packet just as the link ends, and the cancel reaches it before it runs. Packets already in the
  buffer are not at risk; a test cannot time this case (`EquilBLE.runLink`, `READ_REST_LIMIT`). Dana RS and Diaconn
  still cancel at once.
- Give the driver's scope a `CoroutineExceptionHandler` that logs. An exception in a link or scan job otherwise goes
  to the thread and ends the app, after `finally` has already reset the connection.
- A sender that waits for an answer stops when the link ends: `finally` first completes the link's `LinkOut.ended`, and
  the sender waits for the answer or that end. A real Dana-i waited its whole 5 s after Bluetooth was switched off
  (2026-12-11). The link must count as down before the sender goes on, and a status read checks it before it sets
  the last connection: a read cut by the end of the link counted as a connection, with the values of the read before.
  Dana's `sendMessage` calls `disconnect()` after a missed answer; Diaconn calls `linkEnded` before it completes `ended`.
- An exception in the handling of what the pump sent is caught and logged. In version 1 the Bluetooth callback caught
  it; in a coroutine it ends the link, or the app.
- A failed write is logged. `WITHOUT_RESPONSE` Ok means only that the phone sent it: whether the pump got it shows in
  its answer.
- Subscribe with the kind version 1 turned on. `Subscription.AUTO` takes indications where the pump offers them: the
  Diaconn driver wrote `ENABLE_NOTIFICATION_VALUE`, so it subscribes with `Subscription.NOTIFY`.
- The pairing steps are a `SharedFlow` with `replay = 1`, not a `StateFlow`: a `StateFlow` gives a slow collector
  only the last value, and the wizard missed "wrong password" when "idle" came right after it.

Bindings and tests:

- A qualifier for the driver's central (`@DanaRSCentral`, `@CarelevoCentral`) and one provider in the driver module:
  an `EmulatedBleCentral` that holds the emulated pump when the emulator is on, else the phone's `BleCentral`.
- Delete the version 1 transport, its bindings, the driver's `<Pump>BleTransportContractTest` and the version 1 radio
  of the emulator. The central's own tests (`AndroidBleCentralTest`, the iOS tests) cover the platform now.
- The driver's link code is tested on the JVM against `EmulatedBleCentral` (`BLECommTest`,
  `BLECommIntegrationTest`): the handshake, a link lost in the middle, a new connect while an old link ends.
- The names of the root graph's accessors change: update `GraphScopeStabilityTest`. Compile the instrumented tests
  too (`:app:assembleFullDebugAndroidTest`): the CI unit gate does not, and a removed binding broke them once
  (`d9e067094b`).

What the central does now, so the driver must not do it again:

- the operations of a link one at a time, each with a time limit (a stack that does not answer closes the link);
- the connect time limit, and closing the GATT of a failed connect (one left open gives status 133 on the next one);
- after a close, a new connect to the same device waits until Android reports the old link down, at most 6 s
  (`e4df3f093f`). Android keeps a link up for about 4 s after a close; a quick reconnect got that old link, and the
  Dana-i2 never answered on it;
- Bluetooth broadcast receivers registered as exported: these broadcasts come from the Bluetooth process, not from
  the system, and a receiver that is not exported never gets them;
- the bond state read every 100 ms while a bond is awaited: the bond broadcast came 3 s late, and the Carelevo patch
  had dropped the link by then. This and the receivers made Carelevo's first two pairings fail (`fa097fa1fd`);
- the bond order a device needs (`ConnectOptions.androidBondBeforeDiscovery`, for Carelevo);
- several scans at the same time, each with its own filter. A CGM scans most of the time, and a pump's scan does not wait
  for it. `ScanFilter.orDevice` also lets one known device through, whatever it advertises;
- what a Dexcom sensor needs (December 2026), each an option that is off for the others: wait for a bond that is being made
  (`androidWaitForRunningBond`), a bond over LE (`androidBondOverLe`), Android's normal link parameters
  (`androidNormalParameters`), read the services again (`androidForgetServices`). `BleLink.unsubscribe` is there too.

`AndroidBleCentral` is in `:shared:impl`, because the watch uses it. Two traps from the Dexcom move:

- On Android, `adapterState` does not change by itself when the user gives the Bluetooth permission: the system tells no
  app. Only the next scan or connect reads it again. A driver that waits for `ON` before it scans waits for ever, so it
  must scan also at `UNAUTHORIZED`, and wait only after a scan has failed.
- `runBlocking` throws when its thread is interrupted, and a driver that stops with `shutdownNow()` interrupts it. A
  connect that runs inside that `runBlocking` can then leave a link open. Run the connect and the close on a scope of the
  driver's own, and only wait for them on the driver's thread (`G7CentralGattClient`).

How the Diaconn G8 sorted its fixed waits (December 2026, before its real-pump test): kept, with "not known whether the
pump needs it", the 50 ms before each write and the 1.6 s after the notifications are on before the pump counts as
connected; dropped the 200 ms twice around a reconnect and the 2 s after a disconnect (both for the Android stack, which
the central now waits for), and the 10 s after a bond request (it held the queue; the bond goes on by itself).

A driver with Bluetooth interfaces of its own (Omnipod Dash, December 2026, tested on two real pods): its code above
the radio waits on threads (`BleConnection`, `BleCharacteristicIO`). The new classes implement those interfaces on
`BleLink` with `runBlocking` (`comm/central`), and the protocol above them is not touched. They become suspend when the
code moves to commonMain.

- Read three things from a log of the real pump first, because version 2 makes the driver choose what Android chose
  before: the properties of each characteristic (Android wrote without response when the characteristic offers it; the
  driver now names the write type), notifications or indications, and how the pump advertises. The central scans for
  the old kind of advertisement only: the `eventType` of a logged scan result has bit `0x10` for it. A driver that
  scanned with `setLegacy(false)` may have a pump that needs more.
- An operation that gets no result in its time closes the link in version 2. A driver that went on after a late write
  confirmation ("sent, not confirmed") now loses the answer on that link. Look in the logs how often it happened.
- A binding of the driver's old interface with no qualifier may be injected by a sister driver: Omnipod 5 took the
  `BleDeviceManager` of the Dash bindings. Search for every injector before you change what the binding gives.
- When the scan and the link sit behind one emulator, they move in one commit: the test hooks (out of range, a new
  pump) live in one radio, and a driver that scans through one and connects through the other tests neither.
- The emulated pump may get a new address (a new pod). `EmulatedBleCentral` keeps a device under the address it had
  when it was added, so the device is removed and added again then (`PodEmulatorPeripheral`, its `onNewPod`).
- A second driver on the same interfaces (Omnipod 5, December 2026) needs only what differs from the first: its
  connection class fills the hooks of the shared one (`CentralBleConnection`: `prepareLink`, `hello`,
  `createSession`), and it has its own scan. Read how its pump advertises from a logged scan result before you trust
  the scan of the first driver for it.
- A pump whose packets are longer than 20 bytes asks for a larger MTU (`link.requestMtu`) before its first long
  write. Version 2 refuses a write longer than `maxWriteLength`. The emulated central starts every link at 23 too, so
  a driver that forgets the request fails on the emulator already.
- Before you delete the version 1 classes, search for code that only they kept alive. Omnipod 5 had a second pairing
  entry point that nothing called (`O5PairingCoordinator`); it went with them, after a look that the pairing in use
  does all it did.

What the Equil link kept of version 1 (December 2026, `EquilBLE.runLink`):

- **Android's auto connect** (`ConnectOptions.androidAutoConnect`): the link comes up as soon as the pump is in range,
  with no scan first. A scan before each connect took 60-90 s on many phones (#5040). The command's own connect time
  limit ends a connect that does not come up, as before.
- **The write type of the characteristic.** Version 1 wrote with the type Android gives the characteristic, which is
  "without response" when it offers that. Version 2 asks for a type on each write: take it from the characteristic's
  properties in `link.services`, and log them once, so the real pump's properties are on record.
- **A scan beside the connect, to read the state** of a pump that advertises it: the first advertisement of the pump
  is read and the scan ends, with a time limit. The pump stops advertising once the link is up, so the link's start
  ends the scan too.
- **The first command waits for the notifications** (#4910): it goes out when `subscribe` is Ok, not when the link is
  up. A link whose `subscribe` fails ends at once and fails the command, which before waited for its full time.

## Steps 5 and 6: shared code

Follow the `kmp-module-flip` skill, sections "A pump driver: what moves now, and what stays until the platform can run
a pump" and "Moving the plugin and its screens". Dana's order, each part a commit with its tests and a check on the
real pump:

1. The common module with the screens and view models of every Dana (`15456539ff`), then the emulator (`c2f21d389f`).
2. Flip the driver with all code still in androidMain (`976a07a218`).
3. Packets to commonMain, joda time to kotlinx-datetime, with the old code kept as the reference in a parity test
   (`9c810c6d9b`). That test found a last bolus one hour late on the day the clock goes forward (`7802e3b6ee`).
4. Make each class ready where it is: the service a plain class (`8d9f2e7059`), the link with `AapsLock` and
   coroutine waits (`78c52e7ce9`, `f55981a0ea`), plugin and screens with `TextRef` (`4a130f8456`, `5371a12e66`), time
   helpers that take the zone (`6db4a99e1d`), `sleepBlocking` in place of `runBlocking { delay }` (`7053d7c4bc`).
   When a wait on a packet's monitor becomes a coroutine wait, wake the sender where the old code called `notifyAll`,
   not where it set the "received" flag. Diaconn set the flag of a log page before it stored the page's records and
   woke the sender after them. A `CompletableDeferred` completed with the flag let the history read end before the
   records were stored, and a scenario check found no temp basal while the pump ran one (2026-12-07). Keep the flag
   and the wake apart (`DiaconnG8Packet.setReceived` and `wakeSender`), and test the order on the JVM
   (`BLECommonServiceTest`).
5. Move them together (`8d058db1b1`). Register the driver per platform: `DanaRSRegistration`, included by
   `DanaRSAndroidRegistration` and later by `DanaRSIosRegistration`.
   The registration also gives the pump models and the emulator switch of the driver (D13), as `EquilRegistration` does: a
   `PumpModelCatalogue` with `XxxPumpModel.entries` and an `ExternalOptionCatalogue` with `XxxOptions.entries`. A catalogue
   that registers itself with `@ContributesIntoSet` from commonMain puts the pump into the list of each platform, also of
   one that has no driver for it. Look for this after a merge, too: Medtrum had it from `dev41` (2026-12-31). When the
   limits of a pump change on purpose, change `app/src/testFull/resources/pump-limits.txt` in the same commit.
6. The history database in shared code: Room for every target, suspend DAO calls (`5a90da2ee0`). Check on the real
   pump that the old records are still there after the update. When the database is in the driver's own module, as
   Diaconn's is (Dana's is in `:pump:dana:common`), it moves before step 5: the packets and the service that use its
   DAO cannot go to shared code without it. Diaconn's order was: database (`a4967605d2`), then a
   `DiaconnRegistration` that only Android includes (`7d643a50a4`), then the move. Equil's order was: the clock and
   the basal steps without `java.util` (`8283f657d3`), the saved state with kotlinx in place of Gson (`3d7f2c3c26`), no
   unused `Context` (`8e462558ac`), the history text in shared code (`2942d68d8a`), an `EquilRegistration` that only
   Android includes (`a7d4991ecf`), then the move.
7. A vendor cloud on Retrofit goes to Ktor in commonMain, with the platform's engine behind an `expect val` (OkHttp on
   Android and the JVM, Darwin on iOS), as Eversense's `DmsHttpClient`. First capture what the old client sends and how
   it takes each answer: a test that is not committed, with an OkHttp interceptor in front of the old Retrofit
   interface. Then test the new client against that capture with Ktor's `MockEngine` in commonTest
   (`DiaconnHttpCloudTest`). Retrofit gives an HTTP error and a 204 as no body, and calls `onFailure` only when there
   is no connection or the answer cannot be read; keep that. The real cloud is tested only with the real pump, because
   the emulator never reaches it (E5).

Then the module's iOS tests go into `.github/workflows/ios-ci.yml` (the run step, a `check()` line, the upload path),
and its folder (`pump/<name>/**`, never `pump/**`) goes into both `paths` lists of that file. Move each test that
needs no Mockito, no Robolectric and no JVM reference to `commonTest`, so it runs on the iOS simulator too: Diaconn
has 640 shared tests, Equil 236. A test that checks against the old code or against Gson stays on the JVM. A test that
extends `TestBase` and uses nothing from it moves too. The emulator is shared code as well: move its tests, and add
its module to the iOS CI. The iOS parts (opening the database on iOS, the iOS registration)
are built and run on the Mac. Write in the acceptance exceptions that the driver has not run with a real pump on an
iPhone yet.

Before the iOS registration, compile the iOS app's graph on Windows: `:ios:shell:compileKotlinIosArm64` runs Metro's
check of the whole graph, so a binding that only Android has fails there and not at the Mac. Diaconn's did: its packets
fill their own fields through `MetroMemberInjector`, which Android's `MainApp` provides and iOS had not. iOS has it now
(`IosMemberInjection` in `:ios:shell`, tested with a Diaconn packet in `IosMemberInjectionTest`). Dana RS passes its
dependencies to its packets and needs none. The database file goes in Application Support
(`applicationSupportPath` in `:core:interfaces`).

### Omnipod Dash and Omnipod 5: how they moved

Both moved in December 2026 on the branch `o5`, after their alerts and Bluetooth version 2. Each step was one commit
with its tests and an emulator run (`DashScenarioTest`, `O5UiTest`, `O5ScenarioTest` and the app kill pair). The
real pods test the whole move once, at the end (decided 2026-12-18). Only Android registers the two drivers.

1. `:pump:omnipod:common` was flipped with its code in androidMain (`d34d1d366d`) and made ready in place: a shared
   byte buffer for `java.nio.ByteBuffer` (`64a2b12aec`), Kotlin sets and one CRC-32 (`dfbba0390e`), the shared crypto
   of `:core:utils` (`49a031758a`), `AapsLock` (`acb461d28c`), the link and the pod state without Rx and
   `java.time` (`a820ccbb74` ... `e2b4f8828e`), and the saved pod state in kotlinx JSON, with Gson golden tests
   first (`0885652a95` ... `a21a7cae5f`).
2. Dash: the manager on flows (`0056b7aac5`), its history with suspend calls (`a794a7eec4`), the plugin on coroutines
   (`d602ed5cb4`), the flip (`b2cc1dcb16`), the strings (`71d0ace378`), the history database (`a979fbee0f`), the
   emulator (`a9bf0cd52c`, `7b7520c145`), the registration (`5a45c42005`) and the move (`17e06df71f`).
3. Omnipod 5 in the same order: no Rx (`9969e74952`), the flip (`945ba8201b`), strings, time, coroutines, crypto,
   number texts, JSON, the certificate list, the history database (`e32081f53f`), the registration (`9658368062`) and
   the move (`8dd913d932`).
4. The tests without Mockito went to commonTest (`0a871893d6`, `5968fc7276`). The protocol tests in the Dash module
   tested code of `:pump:omnipod:common`, so they went to that module.

What iOS needs before it can register them:

- Omnipod 5: a Keychain implementation of `O5RegistrationCipher` (Android: `AndroidKeystoreAesCipher`), which keeps
  the certificate list, and a web import of the certificate (`O5CredentialWebImport`; iOS and the desktop show "not
  supported"). The optional registration installers come from `ServiceLoader` on Android and the JVM; iOS has none.
- Both: an iOS `OmnipodTimeAgo` (the plural texts), and the history file opened on iOS (Dash has
  `DashHistoryIosBindings`; Omnipod 5 opens its file in `openO5HistoryDatabase`, Android only).

What still holds:

- **`:pump:omnipod:eros` depends on `:pump:omnipod:common` too**, and on `:pump:rileylink`. It stays Android only and
  must keep working, and nobody could test it on a pod so far. Build its instrumented tests in the gate
  (`:pump:omnipod:eros:assembleDebugAndroidTest`).
- **An update must keep the pod on the body.** The code reads the stored pod state of both drivers
  (`DashStringNonPreferenceKey.PodState`, `O5StringNonPreferenceKey.PodState`) as the old build wrote it, with both
  JSON names of the segments of `BasalProgram`. The registration data of Omnipod 5 is never exported, and the pod state
  is useless without it. The history databases keep their rows: Omnipod 5 opens the same file with the same migration
  (`O5HistoryDatabaseAndroidTest`). To test it, install the new build over the old one with a running pod.
- **What pins the behaviour:** `RealDashPodResponseTest` and the Omnipod 5 packet tests (bytes of real pods),
  `PodStateReloadTest`, `O5PumpPluginTest`, `DashScenarioTest` and `O5ScenarioTest`.
- A pod runs 80 hours and cannot be paired again, so each new pairing costs a pod.
- Never send a temp basal while another runs: it stopped a real Omnipod 5 pod for good (fault 0x31, 2026-12-16).

What Medtrum found (December 2026, a real MD0201 base with firmware 1.74.52):

- **A stored address stops working when Bluetooth was off.** A pump that is not bonded can have a random address.
  Android learns the kind of the address from a scan, and forgets it when Bluetooth goes off. A connect to the stored
  address then asks for a public address (`addr_type=public` in the log of the Bluetooth stack), gets no answer, and
  each try ends at the time limit. The Bluetooth watchdog of the queue switches Bluetooth off and on, so it makes the
  same fault. Forget the address when `central.adapterState` leaves `ON`, and find the pump by a scan
  (`MedtrumConnection.allowLinks`). The emulated central knows every address, so the test needs a phone that forgets
  (`MedtrumConnectionTest`). R10 finds it only when a command runs after Bluetooth is on again.
- **A patch that was used before fails its prime.** Four primes with a reused patch ended with a patch fault. Such a
  patch is still good for the wizard, the link and the fault alarm.
- **Do the bolus tests first.** An old patch gave a low battery warning after 2 hours. From then on it took temp basals
  and profiles, and refused each bolus. R2, R3 and R12 then need another patch.
- **Check `PumpEnactResult.enacted` of a bolus.** The driver never set it, and no test looked at it.
- **Give the driver its serial number in one form.** The plugin gave it in upper case and the records in lower case, and
  `PumpSync` compares them as they are.
- **Deactivate a real patch while it has a warning.** The message "I have stopped" still held the low battery warning. The
  driver ended its alerts at "stopped", and the rest of the same message raised the alert again, for a patch that was
  gone. The emulator had left the warnings out of that message, so no test showed it.
- **A patch that fails before its activation must not ring.** The user is at the wizard then. A used patch rang three
  times in the middle of the wizard: patch fault, patch restarted and a skipped record. AAPS has no patch number for it,
  so the driver raises nothing for a patch without a number, and the wizard says what to do. A fault of the active patch
  must still ring, also when its number comes after its state (`MedtrumPump.isDeadBeforeActivation`).
- **A base can get another address when its power is off.** The list of the wizard then had the same base two times, and
  the first address did not answer any more. Keep one row for each serial number, with its newest address, and look for
  the base again after a connect that failed.
- **A wizard dialog says what to do.** "Unexpected state: ERROR" was all that the user saw for a dead patch, a restarted
  patch and a base out of range (`MedtrumPatchViewModel.errorFor`).
- **Try a move by a script on a copy of the module first.** Compile the copy, then run the script on the real one.

## Real-pump tests per change

| Change | Run on the real pump |
|---|---|
| Alarms | a status read; R14, or its emulator test |
| Pair wizard | R1 with a new pairing; the same pump paired again while a temp basal runs; R13 |
| The driver's link | R1-R12 |
| Each shared-code part | a status read, every pump screen, a bolus, the loop's temp basals for an hour |
| History database | old records shown, every category read, today's boluses and daily totals stored |
| Vendor cloud client | the cloud setting on: the log shows the cloud's last log number and the upload accepted |

R7 and R9 test the history parsing. A move that does not change it needs them only once. A person at the pump runs R7
(a bolus given on the pump), R9 (insulin stopped on the pump), R13 (pump switched off) and any alarm that needs a
button on the pump. A pump with no buttons (the Equil) cannot do these on the pump: R7 is then the history read only,
R9 the stop and start from the driver's screen, R13 the pump out of range; write each in the acceptance exceptions.
For "out of range" (R10, R13) the person puts the pump in a closed metal tin. Each command that cannot connect then
takes up to 4 minutes: the queue tries for 120 s, and the Bluetooth watchdog (a user setting, at most once in a while)
switches the phone's Bluetooth off and on and tries 120 s more. Check in the log that the driver ends its link after
each one. Then R13 pairs the same pump again: the pump did not get the unpair and keeps its old pairing.
The rest can run from the phone over adb:

- Phone clock for R8: turn off the automatic time (`cmd time_detector set_auto_detection_enabled false`, and
  `cmd time_zone_detector` for the zone), then `cmd alarm set-time <epoch ms>` or `cmd alarm set-timezone <zone id>`.
  Work out the time on the PC: the phone's shell counts in 32 bits and once set the phone to 1970. Afterwards set the
  right time, turn the automatic time on again and compare `date +%s%3N` with the PC.
- Tap by the element's bounds from `uiautomator dump`, never by a guessed point. Some Compose buttons miss a quick
  `input tap`: press for 150 ms with `input swipe x y x y 150`.
- Before `adb install -r`, look in the log that the queue is idle. An install stops the app, also in the middle of
  a bolus. The pump goes on, but the driver never gets the end of the bolus. An Equil SMB was cut this way at 57 %
  (2026-12-12). The record was right only because Equil stores the whole amount at the start.
- Read the screen again right before each tap, also in the middle of one test. The bolus dialog moves its Stop button
  when the pump connects: an Equil R3 tap at the place read 19 s earlier missed, and the whole bolus was given. The
  bottom bar moves too, when the loop mode changes.
- R8: a running app gets each manual change of the phone time as `timezoneOrDSTChanged(TimeChangeType.TimeChanged)`,
  which hides the driver's own clock check. To test the check, `am force-stop` the app, move the phone time a few
  minutes, and start the app: a stopped app gets no time broadcast, so the first link must find the pump clock off
  and set it. Do it in both directions with a temp basal running, and read the temp basal from the pump afterwards
  (the pump screen's Refresh). A real Equil kept its temp basal through a clock set both ways (2026-12-12).
  A real Medtrum patch ends its temp basal at each clock set, and it moves the start in its record with the clock
  (2026-12-30). After a clock set back, the entry in AAPS then starts later than the basal the patch gives, and an end
  does not reach it. Look in AAPS for a temp basal that the pump does not run, also some minutes later, when the phone
  clock has passed the start of that entry (`MedtrumPump.removeTempBasalsAhead`).
- R12: `am force-stop` the app during the bolus and start it again, then check that the bolus has one record. The
  pump's record of the bolus end may come one link later.
- Instrumented tests run only on a temporary emulator, never on the test phone: they clear the app's settings.

- Stop at every moment of a bolus: before the link, just as the queue gives the bolus to the driver, and while it runs.
  A driver that sends its packets in a `NonCancellable` context does not notice a cancel by itself: the Combo still
  started a bolus that was stopped 1 s before (`Pump.deliverBolus`, #5812).

## Lessons

- **The real pump finds what the emulator cannot.** The quick-reconnect stall, the late bond broadcast and the
  receivers that were not exported passed every emulator test and failed on the first real pump. A Bluetooth change
  is not done before a real pump has paired and run with it.
- **A move finds old bugs.** Dana's found a pairing that ended a running temp basal, a bolus time one hour off on one
  day a year, and a profile export whose screen button an earlier rewrite had lost. Check each against `master`, ask,
  and fix it in a commit of its own with its own test. Do not hide a fix in the move.
- **A card or an alert for a fault that you cannot make:** build a temporary app in which a harmless fault counts (Combo:
  each failed connection attempt counted as one that had waited for another app). Look at the card on the phone and see
  it go. Copy the changed files first and put them back, install the real build again, and repeat the reads with it.
- **A link lost between two commands.** The driver holds the link for some seconds after a command, and it can end then
  with no command to report it. The driver stays in an error state, and the next connect must clear that state first. The
  Combo did not, and it refused to connect for 2 minutes (#5767). Test it: read the status, switch the Bluetooth of the
  phone off and on, and read again.
- **Bluetooth broadcasts belong to every app.** The end of a search of another app ended the search for a new Combo (#5496).
  A search needs an end time of its own.
- **A test by hand on the pump: name the exact hour or value.** A connect of the Combo compares only the basal rate of the
  current hour, so a rate changed for another hour showed nothing. Take the menu steps from the manual of the pump.
- **A failed pairing does not have to come from your change.** The pairing of a Combo was always flaky. Three pairings in a
  row failed after a change of the unpair, and the next two passed with the same build: the pump had let the phone wait for
  the data connection until the time limit. Keep the log of a good pairing, compare the failed one with it step by step,
  and try again before you change code.
- **A passing scenario may test nothing.** S9 passed for Dana only because it was `@Ignore`d; a fault hook that never
  fired passes too. Look in the log.
- **A long instrumented run fails late.** Dana's screen tests failed near the end of a 50-minute run and passed 6 of
  6 when run alone. Run a failed class alone before you look for a bug.
- **Write down what was not tested,** in the acceptance exceptions: R14 only on the emulator, the iOS registration
  not run with a real pump.

## Questions for a review of the link and the bolus

A review of the Medtrum driver found these after all tests had passed (2026-12-30). Ask them for each driver, and write a
test for each answer that is "no":

- **A bolus with an unknown end, and then a new pump or patch.** The history of the new one says nothing about the old
  bolus. Does AAPS go on counting all of it? The Medtrum driver took "no record" as "nothing was given" and set it to 0 U.
- **A pump that says "the bolus runs" and gives nothing.** Does the command end? A new link that brings the same status
  must not start the wait again without end.
- **An answer that the driver can not read.** Does the command end at once, or does it wait for its whole time limit?
- **A command that the pump refuses during the deactivation.** Is the history still read? It is the last time.
- **A stop that ends later than its bolus.** The stop and the bolus are two coroutines. Does the bolus know at its end that
  the user stopped it? The Medtrum stop marked it up to 100 ms too late, and a stopped bolus came back as failed, with an
  alarm. Can a late stop mark or cancel the next bolus? Give each bolus a number, and let the stop check it.
- **Two senders of one command.** The answer to the second cancel took the place of the answer to the first one.

To test such an order, run one side on a slow dispatcher (`slowThread` in `MedtrumServiceTest`). A scenario meets it only
by chance, and a pass then proves nothing.

## Drivers still on version 1

Remove a line when its driver has moved.

- **EOPatch2** (`:pump:eopatch`): has a Bluetooth stack of its own on RxAndroidBle (`Patch`, `PatchScanner`,
  `PatchManagerExecutor`), not `BleTransport`, and RxJava throughout. It needs an emulator before anything moves.
- **Medtronic and Omnipod Eros** talk to a RileyLink with Bluetooth code of their own (`:pump:rileylink`).
- **Not Bluetooth LE**: DanaR, DanaR Korean, DanaR v2, Insight and Combo use classic Bluetooth, which an iPhone
  cannot reach. They stay Android only, so only step 1 (the alarms) applies to them. The Combo has done it (December
  2026).

When the last driver has left `BleTransport`, delete `BleTransport.kt`, `BleTransportContract` in `:shared:tests` and
the version 1 sentences of T2.
