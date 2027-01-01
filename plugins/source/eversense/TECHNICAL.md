# Eversense plugin: architecture and behavior


How the Eversense E3 and 365 driver in this module works: who owns what, how data flows, what happens on a failure,
and what is not known yet. It is not a claim that every transmitter and firmware works.

See the [Eversense user guide](README.md) for the settings and status screens. The pairing wizard is on the plugin's screen.
The [AAPS 4.1 screenshots](docs/screenshots/4.1/README.md) show the connected status, transmitter alarm editor, glucose history, pairing, calibration, and placement.

## Status screen and related views

**Manage → CGM → Eversense** opens `EversenseComposeContent`. Its Status tab displays the connection and transmitter rows supplied by `EversenseStatusViewModel`. **Sync now** refreshes the transmitter, and **Transmitter Placement** opens `EversensePlacementScreen`, which shows live signal quality and guidance. **Calibrate transmitter** routes to the shared AAPS calibration form. With no transmitter paired, **Pair transmitter** opens the full pairing wizard. With one paired, **Unpair** (asked first) forgets it instead, as on a pump. The second tab uses the shared `BgSourceScreen` to show recorded glucose readings and their source.

The status, placement, pairing, and transmitter alarm text is defined in the Eversense string resources. Eversense also supplies the transmitter-specific calibration notices. Android and iOS use the shared `EversenseStrings` generated from those resources. Common controls and labels in the glucose and calibration views use the AAPS translations.

The status screen labels the serial rows **Transmitter** and **Sensor**. The 365 reads both from the existing sensor information response. The linked sensor serial uses the manufacturer's display byte order and excludes the last two protocol bytes. For E3, the driver reads the linked sensor register and displays the lower three bytes as a decimal number. Firmware that rejects that read can still complete a sync. The driver associates each serial with the active Bluetooth device ID, which is used only to choose whether to show it or a dash. The E3 driver has no separate hardware serial for the transmitter.

**Transmitter Placement** in the Eversense settings opens the same guide as the status screen. Both entry points use `EversensePlacementViewModel` and the same lifecycle to stop diagnostic readings when the guide closes or the app moves to the background.

The placement guide's diagnostic signal reading is already scaled to 0–100%. In the status row, the stored signal can also come from an Eversense 365 glucose packet. The status view model clamps that value to 0–100% before formatting it and selecting the signal label.

**Sync now** forces the driver to refresh over the existing Bluetooth connection before reading glucose. On 365 it also lets the existing glucose reader check for missing records. The DMS uploader runs hourly and can also be started from Eversense settings.

The short labels follow these names in the manufacturer's localized materials.

| Language | Manufacturer terminology |
| --- | --- |
| English | Smart transmitter, sensor ([365 user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-7702-01-001-Rev-A_Eversense-365-User-Guide_mgdL_R4_web.pdf)) |
| German | Smart Transmitter, Sensor ([E3 user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-4202-04-001_REV_H_Eversense-E3-User-Guide_mgdL_R7_DE.pdf)) |
| Spanish | Transmisor inteligente, sensor ([365 transmitter guide](https://www.eversensecgm.es/eversense-365/resources-365/smart-transmitter/)) |
| French | Smart Transmetteur, capteur ([XL user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-1402-52-101_Rev_F_EversenseXL_User_Guide_mmol_FR.pdf)) |
| Italian | Smart Transmitter, sensore ([E3 user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-4202-05-101-Rev-D_Eversense-E3-User-Guide_mmoL_IT.pdf)) |
| Dutch | Smart-zender, sensor ([user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-1402-53-101_Rev_C_Eversense_User_Guide_mmol_nl-NL.pdf)) |
| Polish | Inteligentny nadajnik, czujnik ([E3 user guide](https://global.eversensediabetes.com/wp-content/uploads/LBL-4202-22-001_REV_K_Eversense_E3_User_Guide_mgdL_R7_PL.pdf)) |
| Portuguese | Transmissor inteligente, sensor ([Senseonics and Roche product announcement](https://www.prnewswire.com/news-releases/a-roche-diabetes-care-e-a-senseonics-anunciam-acordo-de-distribuicao-do-eversensecgm-system-que-apresenta-o-primeiro-sensor-de-glucose-de-longa-duracao-580801481.html)) |

## Module

Everything Eversense is in this module, as a pump driver has its own. All of it is in commonMain and runs on Android
and iOS; the platforms add only small parts.

| Part | What it does | Entry points |
| --- | --- | --- |
| AAPS plugin | BG source, readings into AAPS, notices, cloud queue, calibration | `EversensePlugin` |
| Driver | Connection control, one session per Bluetooth link, packets, 365 authentication | `EversenseDriver`, `EversenseSession` |
| Eversense cloud (DMS) | Sign-in, 365 registration, upload; ktor | `DmsHttpClient`, `EversenseHttp365Util`, `EversenseHttpE3Util` |
| Pairing | The pairing wizard, what the user has to fix | `EversensePairing`, `EversensePairingViewModel`, `cgmAttention` |
| Screens | Status and Glucose tabs; pairing wizard and placement guide inside the same screen. The status tab is the pumps' `PumpOverviewScreen`: a banner (pairing, missing or refused login, or Bluetooth connection), label and value rows, the picture, and the transmitter actions at the bottom (Pair transmitter, or Unpair when one is paired) | `EversenseComposeContent`, `EversenseStatusViewModel`, `EversensePlacementScreen` |
| Account settings | The status row opens a sign-in dialog without starting a Bluetooth scan. | `EversenseAccountDialog`, `EversensePairingViewModel` |
| Shared AAPS code | Bluetooth, calibration routing and the CGM driver contract | `BleCentral`, `BgSource`, `CgmDriver`, `MasterRecordWriter` |

| Platform part | Android | iOS |
| --- | --- | --- |
| Bluetooth | `AndroidBleCentral` (in `:shared:impl`) | `IosBleCentral` (in `:implementation`) |
| HTTP engine (`dmsHttpEngine`) | OkHttp | Darwin (NSURLSession) |
| Crypto (cryptography-kotlin) | JCA | CryptoKit and CommonCrypto |
| Link closed by the transmitter (`closedByTransmitter`) | GATT status 19 | `CBError.peripheralDisconnected` (7) |
| Store of the first driver to import (`EversenseLegacyStore`) | SharedPreferences `EversenseCGMManager` | none |
| Registration | `EversenseAndroidRegistration` | `EversenseIosRegistration` |

Both registrations include `EversenseRegistration` (plugin, pairing, store, ViewModels). The desktop includes neither,
so it has no Eversense at all rather than one that cannot work.

The driver reads and writes `EversenseStore`, not the AAPS preferences directly; `EversenseStateStore` maps it to one
stored JSON object.

## Reading flow

```mermaid
flowchart TD
    T[Transmitter] --> G[Session and packets]
    G --> C[Model communicator]
    C --> W[Watchers]
    W --> S[EversensePlugin]
    S --> P[AAPS glucose storage]
    P --> Q[Cloud queue, with a login only]
    Q --> D[Eversense DMS hourly or on demand]
```

The communicators decode readings and update the driver state. The plugin turns them into `GV` with time, value,
trend and `SourceSensor.EVERSENSE_E3` / `EVERSENSE_365`. A reading is stored before anything is queued for the cloud,
so a cloud failure never loses a reading.

Only a 365 sends the sensor insertion time with readings (it becomes a sensor change). The E3 value drifts, and each new
value would add a sensor change.

## Connection control

`EversenseDriver` owns whether a link is wanted and when to retry; an `EversenseSession` owns one `BleLink`. The
plugin's start and stop are the only user-facing control: there are no Connect or Disconnect buttons.

All driver state is changed on one thread (a dispatcher with parallelism 1), so it needs no locks. Work that sends
packets (sign-in, a sync, a calibration, a signal read) runs as a task of the session, one at a time.

| State | Meaning |
| --- | --- |
| STOPPED | Plugin stopped; no link wanted. |
| PAUSED | Plugin running, no link wanted (no login, no transmitter, or the login changes). |
| DISCONNECTED | Link wanted; a retry may be pending. |
| CONNECTING | Opening or authenticating. |
| READY | Usable; the data watchdog runs. |

A start connects when a transmitter is paired and the link may be opened (see below). Pairing in the wizard connects.
Retries back off through 5, 10, 20, 40 and 60 seconds. If the driver cannot attempt a connection, it checks again after
60 seconds. When an E3 closes the link itself, the next attempt starts after 30 seconds. Three such closes in a row
indicate that the transmitter may be off the sensor. A 365 closes the link as part of its usual cycle, so the next
attempt waits for it in the background (`autoConnect` on Android). If Android refuses that background attempt with
GATT status 133 before the BLE link opens, the next attempt keeps `autoConnect` after the normal backoff.
Direct retries use timers, which can run late while the phone sleeps. The connection log records the attempt mode,
the failure phase, the next mode and the delay before the retry.

On iOS a suspended app runs no timers, so a link lost by radio (or gone silent) is connected again at once with a
connect that has no time limit: iOS keeps it open and wakes the app when the transmitter is back. A link the session
closed itself (no internet for a 365 registration, a failed sign-in) waits on the timers as on Android; at once it
would only fail again. A connect that waited for the transmitter gives the sign-in its full 3 minutes from the moment
the link is up (`reconnectWithoutTimers`).

Each link's work runs in the link's own coroutine scope, which ends with the link: nothing of an old link reaches the
next one, and a sync cut off by a lost link stores nothing. The cloud upload gets a guarded store
(`GuardedStore`) that closes when the driver stops or disconnects, so a sign-out cannot be undone by an upload in
flight.

| Operation | Limit |
| --- | --- |
| Scan | 10 seconds |
| Connection and authentication | 3 minutes |
| Data watchdog | Checked every minute; reconnects after 7 minutes without a new reading |
| Packet answer | 5 seconds; a timeout closes the link, so a late answer cannot be taken for the next one |
| E3 calibration packet | 15 seconds |
| Calibration, reconnect first | 30 seconds |
| Full sync | Skipped if one finished in the last 4 minutes, unless forced |

## Pairing, login and authentication

The wizard asks for the model (E3 USA, E3 other countries, 365 USA, 365 other countries), checks the login with that model's server, scans
for transmitters for 10 seconds and connects. The scan looks for the Eversense Bluetooth service, as Trio does, not
for a name: E3 names start with `T`, but a test transmitter showed `D313640`. A device with no name is left out. The
transmitter is found only in its pairing mode (its button pressed three times). A scan that found nothing says so, and why when
Bluetooth is off or not allowed, with "Scan again". The driver stores the login outside exported settings, so a new phone pairs again. Unpair forgets the transmitter and keeps the login. After the link is closed it also removes the phone's bond, because a bond the transmitter has forgotten can stop the next pairing. Where the phone cannot remove it (iOS), the status banner asks the user to forget the transmitter in the phone's Bluetooth settings. A retry in the wizard keeps the bond it has just made.

**Settings → Eversense** contains the cloud upload switch and **Sync now** for DMS. The **Eversense account** status row opens a modal sign-in form for the known transmitter family (all four models while the family is not known yet), with USA and Other countries as the account regions. The full pairing wizard can reuse a stored account. E3 US authentication uses `apiservice.eversensedms.com/token`. E3 OUS and both 365 regions use `connect/token` on their respective hosts. The status tab displays the account, transmitter alarms, last upload and documentation in compact rows. It updates the cloud status as soon as the upload switch or account changes. A missing or refused login that blocks the connection points to the account row. An E3 operating without an account keeps its Bluetooth status in the banner and shows the sign-in explanation in the cloud upload row when uploads are enabled.

- **E3:** links over Bluetooth alone. "Continue without signing in" stores the model E3 with no login; the link opens,
  and the cloud upload stays off until an account is added.
- **365:** registers this phone with the Eversense server on its first link, so it needs the login and internet then.
  A 365 found without a login records a refused login, which shows the "!" badge and asks for one.

For a 365, `EversenseCrypto365Util` keeps the client identity and a shortcut flag. With the shortcut, a new session is
made locally, also offline. Without it, the driver logs in, gets a certificate and registers the identity, then makes
the local session. Shortcut failures while offline do not count against the identity.

```mermaid
flowchart TD
    Start[365 link] --> Shortcut{Shortcut usable?}
    Shortcut -->|Yes| Local[Local session]
    Shortcut -->|No| Login{Login stored?}
    Login -->|No| Refused[Record refused login, disconnect]
    Login -->|Yes| Internet{Internet?}
    Internet -->|No| Wait[Keep identity, retry later]
    Internet -->|Yes| Register[DMS login and registration]
    Register --> Local
    Local --> Ready[Full sync, glucose read, ready]
```

The official Eversense app is not stopped or coordinated with. Two apps holding the same transmitter is not supported.

## Packets

`EversenseBasePacket` takes a `PacketSpec` (request id, response id, type id, security). The 44 commands the driver
sends are in six files: E3 session, register, history and calibration commands; 365 session commands and data queries.

| In `protocol/` | Role |
| --- | --- |
| `PacketSpec` | Command contract and answer offset |
| `WireEncoding` | E3 frames with CRC16, SecureV2 MTU framing |
| `BinaryFields` | Little-endian fields, packed dates and times, sensor epoch |
| `CalibrationPayload` | E3 and 365 calibration layouts |
| `GlucoseDecoders` | Offsets, validity limits, trend map |
| `NotificationAssembler` | SecureV2 fragment order and duplicates |
| `SecureV2Cipher` | Stateless AES-CCM, built from the AES block (no platform offers CCM on both) |
| `PacketTime` | System time, a fixed clock in tests |

Glucose limits: E3 takes 20 to 450 mg/dL; a 365 reading and a 365 history entry 20 to 449. A 365 reading whose
"glucose unavailable" reason (byte 24 after the sensor id) is not 0 is not taken; that field's place comes from the
frame layout and still has to be confirmed on a transmitter.

The transmitter's alarm settings are neither read nor written: nothing in AAPS showed or changed them. The
transmitter still vibrates on the body at its own glucose limits; AAPS never raises those alarms (`CGM_DESIGN.md`,
section 5, decided 2026-11-29). A glucose alarm in a 365's active list shows on the status tab as "(transmitter
only)", with no colour; a device alarm there stays red.

## Synchronization

E3 reads the current glucose, battery, calibration phase and readiness, dates and versions. It does not backfill
missed readings.

A 365 publishes the current glucose before requesting history. It reads up to five records per Bluetooth request
and saves the last consecutive record number after each block. One sync can read up to four blocks and pauses
before the next scheduled live read, so later syncs can resume at the next record. When there is no
saved record number or previous reading time, it starts with the latest 20 records available. Full sync also
refreshes calibration information and active alarms. A failed full sync disconnects, so the next link starts clean.

A 365 sets its Bluetooth disconnect timeout to 300 seconds ("this firmware rejects zero", from an EU transmitter).
Another implementation sets 0 on US firmware; which one is right is open.

An authenticated 365 session schedules a live glucose read two seconds after the next expected five-minute sample.
Until a new reading arrives, it retries every four seconds through the attempt at 66 seconds. Each attempt must start
within three seconds of its planned time. The schedule follows the transmitter's measurement timestamp, since its
keep-alive cadence can drift relative to the measurements. These reads use the serialized Bluetooth session and only
request current glucose. Keep-alives still handle live readings, history and status, including when timers are suspended.

## Calibration

The user calibrates in the AAPS calibration dialog; an SMS `CAL` and a client go through the master the same way.
The **Calibrate transmitter** entry in Eversense settings opens the same dialog through `ElementType.CALIBRATION`.
The entry is available when Eversense is the active CGM source, including with cloud upload disabled.
The master hands the value to `EversensePlugin.calibrate` (calibration mode `SOURCE`).

- Refused before the confirmation: no transmitter paired, or an E3 that is not ready (glucose changing too fast, too
  soon after the last one, not enough data, sensor or transmitter problem). Not known yet is left to the transmitter.
  A 365 always reads as ready.
- The dialog starts empty for a source that calibrates itself: the sensor's own reading is no finger stick.
- The transmitter takes 40 to 400 mg/dL (`calibrationRangeMgdl`): the dialog offers only these, and the master refuses
  an SMS or client value outside them before the confirmation. The value is rounded, not truncated.
- Not connected: the confirmation says so; the plugin reconnects first and waits up to 30 seconds.
- After a calibration the overview shows a 15-minute countdown (`EversenseCalibrationBanner`). It shows that a
  calibration was sent; it is not a clinical rule.
- A calibration the transmitter took is also stored as a BG check (through `insertCgmSourceData`, as a source that
  reports its calibrations does), so it shows on the graph and in the treatments and syncs to Nightscout (2026-11-29).

A queued calibration expires before sending if it cannot start in time. Once the Bluetooth exchange starts, its
packet response deadline applies. If the transmitter may have received the value but the response is missing or
invalid, AAPS refreshes transmitter status and reports the calibration as unconfirmed.

The calibration time sent is the time of sending, not of the finger stick; an SMS confirmation can make that some
minutes later.

## Notices and alarms

Everything that needs an answer is an alert of the alert core, source `"eversense"` (`EversenseAlertKind`, one kind
per alarm name in the alert settings). AAPS holds the transmitter link, so the vendor app is not there to sound it.

Each event is sorted by what it does to dosing (`DosingEffect`, `EversenseAlarm.effect`, decided 2026-11-24):

| Effect | Severity | Examples |
| --- | --- | --- |
| No reading, or one that cannot be trusted, now | CRITICAL, protected | Transmitter error, sensor temperature, no sensor, calibration expired, empty battery, wrong clock, calibration failed or suspicious, glucose suspended, transmitter not placed |
| The same soon, unless the user acts | WARNING, protected | Low battery, calibration past due or due now |
| Not dosing, but the user has to act | WARNING | Transmitter end of life, vibration motor, sensor ends in 1 to 10 days |
| Information | INFO (a card) | Sensor retiring soon, calibration phase, battery status, sensor ends in 11 to 60 days |
| Glucose alarm (low, high, out of range, rate, predicted) | none | AAPS's own BG alarms raise those from the readings |

A protected kind cannot be set Silent or Off. How each one ends:

| Alert | Key | Ends |
| --- | --- | --- |
| Transmitter alarm | `alarm.<code>` | 365: when its list of active alarms drops it; one that stops dosing rings until then (CONDITION). E3: the user's answer (it only pushes) |
| No sensor detected | `alarm.SENSOR_AWOL` | As a transmitter alarm, and also at the first live reading (at most 10 minutes old): the sensor is seen again. A 365 list that still has it does not raise it again |
| Transmitter not placed | `placement` | When the signal is back (three readings without signal raise it) |
| Battery low | `battery_low` | The user's answer; 10 % or less, once per discharge, armed again above 20 % |
| Calibration due | `calibration_due` | The user's answer; once per calibration day |
| Sensor expiry | `sensor_expiry` | The user's answer; 60, 30 and the last 10 days, after noon |

A repeat of an active alarm keeps its time, so it does not ring again. A stop of the plugin and an unpair end every
alert of the transmitter. An unknown alarm code right after the placement guide closes is dropped (a mode change, not
a fault). Code 0 with a calibration overdue is shown as the calibration alarm. The new firmware is still a plain card
(`EVERSENSE_FIRMWARE`, once per version): information, not an event.

## Transmitter alarm thresholds

The status row is refreshed at each full sync. Its editor uses the ready Bluetooth session and displays integer mg/dL values. The 365 reads patient settings (0x21) for both alarm thresholds, the target bounds, and whether the high alarm is enabled. E3 reads the corresponding flash registers. The driver checks the loaded settings again before writing, so a changed pairing or a change on the device cannot silently overwrite the settings the user opened. It sends only changed warning thresholds and the high alarm switch if edited, then verifies them by reading the device again. After a partially accepted update, the screen displays the values available from the transmitter. The thresholds are stored by the transmitter.

The 365 driver also reads Do not disturb and the high glucose alarm snooze from patient settings. Do not disturb uses the inverted vibrate-mode flag and is written with deep write subtype 0x10. The high alarm repetition interval is written in minutes with subtype 0x1e. A changed interval must be between 15 and 180 minutes in 15-minute steps.

## Cloud upload

The plugin checks every hour. The settings action bypasses the hourly limit and uses the same cursor or queue. A sync already in progress also covers manual requests. The 365 reads its retained glucose and calibration ranges when online and connected.
On Android, the plugin checks the active network at the time of the request. If the 365 cannot read the transmitter log because the phone is offline or the link is unavailable, it checks again after a minute. The hourly upload attempt is reserved just before the first DMS request.

Each DMS history read takes up to five records so a fragmented Bluetooth response can finish within the packet timeout. The range reported at the start of each pass bounds that pass.
Without an acknowledged position, each stream starts 24 hours before the first eligible upload attempt.
The cutoff is kept for retries. Signing out clears the account's positions and cutoff. This avoids replaying
the full transmitter log without relying on DMS to deduplicate the initial upload.
DMS receives the raw glucose record through `PostEssentialLogs`. For `PutDeviceEvents`, the 365 sends the first eight
sensor ID bytes in reverse order in the glucose records and in transmitter order in the alert header. Glucose and calibration streams keep
separate acknowledged record positions per transmitter. Each position advances only after DMS accepts a page.
A failed request leaves the page eligible for the next hour. No 365 payload queue or sent-reading history is stored.

Calibration-only uploads wait for a valid sensor ID. An HTTP 401 during an E3 upload clears the cached access token,
so a later attempt can sign in again.

Glucose recovered for the local AAPS graph uses its own record position and deduplicates against recent live readings.
Cloud uploads do not insert anything into the local glucose database. AAPS sends only its name and version as app metadata.

The E3 still queues live readings because the driver does not read its history. Its queue is bounded to seven days
and 2,016 entries and is excluded from settings exports. E3 sends live readings in PutDeviceEvents.
The previous upload code passed a calibration list for E3, but only 365 populated that list from its transmitter log.

On one Eversense 365, a log from 29 November 2026 reported glucose records 1 through 6,488. At five-minute intervals
that is about 22.5 days of samples. The retained range depends on the transmitter. The driver reads the range rather
than assuming a fixed storage capacity.

## Storage

| Data | Where | Exported |
| --- | --- | --- |
| Login, model, 365 identity, transmitter, tokens, state | `eversense_device_state_json` | No |
| 365 cloud record positions and last success | Eversense device store | No |
| E3 cloud queue | `eversense_cloud_queue_json` | No |
| Cloud upload on/off | AAPS settings | Yes |
| Glucose | AAPS database | As AAPS data |

`EversenseStateStore` imports the store of older builds (`EversenseCGMManager`) once, and deletes it at the next start,
when the import is saved: it held the password and the private key in plain text a second time (kept until 2026-11-27).
The password is stored so the driver can log in again; it is not hashed.

## Logging

Everything logs through `AAPSLogger` with `LTag.BGSOURCE` into the AAPS log, so it is in the log export and is
switched with the other tags in the AAPS log settings. Packet details are debug lines. No session key and no decrypted
frame is logged; logs can still hold glucose and device data. (Two debug lines broke this until 2026-11-27: the 365
data answer in hex after decryption, and the hex of an error answer. Both log only the length now.)

## Tests

```text
./gradlew.bat :plugins:source:eversense:testAndroidHostTest :plugins:source:eversense:jvmTest
./gradlew.bat :plugins:source:eversense:compileTestKotlinIosSimulatorArm64
./gradlew :plugins:source:eversense:iosSimulatorArm64Test        (on the Mac; also run by ios-ci.yml)
./gradlew.bat :app:testFullDebugUnitTest --tests "*SourceGraphTest" --tests "*PreferenceKeySnapshotTest"
```

Two source sets:

- `commonTest` runs on every target, iOS too: the driver's connection rules (`EversenseDriverTest`, with the iOS rule
  of no timers in the background), the session (`EversenseSessionTest`, `GuardedStoreTest`), the emulator tests (the
  whole driver and, for the 365, the platform's crypto against the emulator's), the future-reading check and the 365
  dates. The driver and the session run on a fake `BleLink` and `BleCentral` (`TestFakes.kt`); the 365 crypto is a
  fake subclass (`EversenseCrypto365Util` is `@OpenForTesting`). Only `kotlin.test` and multiplatform code here: no
  Truth, Mockito or `java.*`. The iOS test compile works on Windows; running it needs the Mac.
- The status of a link the transmitter closed differs per platform (`closedByTransmitter`: 19 on Android, 7 on iOS,
  none on the desktop). The driver takes the rule as a parameter, and `DriverHarness` gives every platform one code,
  so the rules after such a close are tested everywhere; the mapping itself is one line per platform.
- `androidHostTest` runs on the JVM only: the tests that need Mockito, Robolectric, a local HTTP server
  (`mockwebserver3`) or JVM resources, which are the golden tests, the Eversense server tests, the plugin and the
  screen tests. The communicators are tested there with a fake `EversenseLink`.

The golden tests (`ProtocolGoldenTest`, `BinaryGoldenTest`, `SecureChannelGoldenTest`, `NotificationGoldenTest`) run
large input sets through the protocol code: every command's request, framing at several MTUs and decoding of many
answers; the packed dates, times and zone offsets; the cloud records; the 365 channel (AES-CCM, its counter, broken
material); the joining of notification chunks. Each group of outputs becomes one SHA-256 in
`src/androidHostTest/resources/golden/`. The digests were recorded on 2026-11-21 in a run where the first driver
(commit `bb0b0373cd`, compiled into the tests at that time) gave the same bytes, so they pin its behaviour; the frozen
sources are gone since. Three commands decode differently on purpose (lower limit, "glucose unavailable", protocol
version text): `DecodingFixesTest` explains them, and their digests pin today's decoding. A failing group writes its new
digest to `build/golden-actual/`; copy it over the recorded one only for a change made on purpose and checked on a real
transmitter. The digests prove "same as before", not "right".

## Emulator

`emulator/` holds an emulated transmitter for the shared emulated Bluetooth (`EmulatedBleCentral`), as the pump
emulators have: `EversenseTransmitterEmulator` (clock, readings, battery, calibrations), `EversenseE3Peripheral`
(CRC frames, register reads, keep-alive pushes) and `Eversense365Peripheral` (the sign-in, AES-CCM both ways,
fragmented notifications, the history log for a backfill, keep-alives and pushed alarms). Its frames use the driver's
own encoders, and the 365 side agrees its session key with its own ECDH and HKDF. Built from the driver's code, not
from captured frames: UNVERIFIED until real frames are recorded.

- Tests: `EmulatedE3Test` and `Emulated365Test` run the real driver against it in virtual time (sign-in, readings,
  keep-alive, backfill of a gap, clock, calibration, signal, alarm, Bluetooth off and on). `EmulatedRegistrationTest`
  runs a 365's first registration against a fake Eversense server on the machine (real time, a few seconds).
- In the app: the `emulate_eversense` option file gives Eversense an emulated E3 (`EversenseCentral`) instead of the
  phone's Bluetooth. Pair it in the wizard with "Continue without signing in". The cloud upload is off while it is
  emulated, so no emulated reading reaches a real Eversense account. A 365 is not offered in the app: its first
  registration needs the real Eversense server.

## To check on a device

- 365 Bluetooth disconnect timeout: 300 seconds or 0, per firmware and region.
- Reconnect after the transmitter was out of range, with the phone asleep.
- The 365 "glucose unavailable" reason field.
- The E3 calibration time zone: sent in UTC; another implementation's note says the iOS app uses local time.
- First registration, Bluetooth off and on, airplane mode, calibration results, placement guide, battery use.
- The rewrite onto the shared Bluetooth layer: the write type (Android chose "without response" when the request
  characteristic offers it; the session does the same), the MTU and the 365 reconnect in the background.
- iOS: all of the above, never run on a transmitter yet. iOS ends a link in the background unless the app is woken by
  Bluetooth; that needs state restoration in `IosBleCentral`, which is not there yet.
