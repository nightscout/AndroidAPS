# Omnipod Dash and Omnipod 5: tests on real pods

The Omnipod Dash and Omnipod 5 drivers moved to shared code (Kotlin Multiplatform) on the branch `o5`, which is in
`dev41` since 2026-12-24. The move must not change what the drivers do. It was tested on the JVM, on the emulator and
with the screen and scenario tests, but not with a real pod. This file lists the tests that need real pods, and what
is still open in `_docs/PUMP_DRIVER_ACCEPTANCE.md` for the two drivers.

Use a build of the branch `dev41`, commit `655ce64c0f` or later.

## Before you start

- This is a test build. Keep insulin, a spare pod and something to treat a low near you.
- **Do not go back to an older build after this one.** A build with an older database deletes the whole AAPS database
  when it starts.
- Export your settings before the update. For Omnipod 5, the certificate is not in the export: keep your certificate.
- Only one phone may talk to a pod. Before you use a pod on a second phone, stop AAPS on the first phone.
- Turn on the pump logs (PUMP, PUMPCOMM, PUMPBTCOMM) and keep the log of each test day.
- Write down the time of each test, so that we can find it in the log.
- Leave "Use bonding" as it is.
- A pod runs 80 hours and cannot be paired again. Plan the tests over the life of a pod. Test 13 discards a pod: do it
  at the end of a pod.

Send logs by a private message, not in a public comment. Never post a certificate.

## What is done and what is open

The results are in the comments of #5784, from 2026-12-19 to 2026-12-24: Omnipod Dash with pod firmware 4.10.0, Omnipod 5
with pod firmware 9.0.4.

| Test | Omnipod Dash | Omnipod 5 |
|---|---|---|
| 1. The update keeps the pod | OK | OK |
| R1, R2, R3, R4, R6, R8, R10, R11, R12, R13, R14 | OK | OK |
| Every Pod screen, the loop for some hours | OK | OK (3 days) |
| 3.1 A basal correction, then a bolus | OK, also Stop during a correction | OK in normal use. **Open:** Stop during a correction |
| 3.2, 3.3, 3.6 | - | OK |
| 3.4 | OK, also a bolus to a pod with a fault | - |
| 3.5 The certificate store | - | The certificate of a running pod cannot be removed: OK. **Open:** the import of another certificate of the same controller |
| The alerts at the end of a pod | OK | OK, also "Pod Expired" at 80 hours |
| A deactivation where the first connect fails (#5219) | OK | Not seen |

Changed after most of these tests:

- #5814 and #5816: the basal count of Dash after an app restart and on a pod with a fault. R3, R12, 3.1 and 3.4 were
  done again on a real Dash pod with these changes.
- #5825: Omnipod 5 never asks for a Bluetooth bond, also when the Dash setting "Use bonding" is on. Not tested on a
  real pod yet. Use a build with it for the open Omnipod 5 tests.
- `655ce64c0f`: two findings of these tests are fixed. Omnipod Dash ends the loop's 0 % temp basal record when it
  sees a fault. A basal correction writes nothing into the progress box of a bolus that waits behind it (Dash and
  Omnipod 5). Not tested on a real pod yet.
- `bf97fd65f3` (on `dev`, in `dev41` with the next merge of `dev`): after a discard, the Pod screen no longer keeps
  "DEACTIVATE POD". The command queue now tells the screens when it drops its commands.

## 1. The update keeps the pod (do this first)

With a running pod on your current build:

1. Wait until no command runs (no bolus, no temp basal being set). An install stops the app, also in the middle of a
   bolus.
2. Install the new build over the old one. Do not uninstall.
3. Check:
   - AAPS shows the same pod: the time left, the reservoir, the basal rate.
   - A status read (Refresh on the Pod screen) works.
   - Pod History shows the records from before the update.
   - The loop runs and sets temp basals.
   - Omnipod 5: no alert "The certificate of the Pod is missing".

## 2. The standard tests (both pod kinds)

| # | Do | Check |
|---|---|---|
| R1 | Activate a new pod (at your next pod change), then Refresh. | The pod pairs and the status shows. |
| R2 | A bolus of 1.15 U. | It is given in full, and AAPS records 1.15 U. |
| R3 | A bolus of 2 U, press Stop after about 10 s. Then a bolus of 0.5 U. | AAPS records what the pod gave (less than 2 U). The 0.5 U bolus is given in full. |
| R4 | Set a temp basal, then cancel it. Set a temp basal, and while it runs set another one. | Each command ends as a success. The pod runs what AAPS shows. If the pod faults, stop and send the log at once. |
| R6 | A profile switch with a different basal. | The pod's basal on the Pod screen is the new one. |
| R8 | Change the time zone of the phone, with a temp basal running. Then change it back. | AAPS sets the pod's time, the pod runs again, and the temp basal state is right. |
| R10 | a) Put the phone in a metal tin (or out of range) while a command runs, then take it out. b) Switch the phone's Bluetooth off and on. | In both cases, the next command works. |
| R11 | Change one pod alert setting, for example the units of the low reservoir alert. | AAPS sends it to the pod with no error. |
| R12 | Start a bolus of 1 U. During it, force-stop AAPS (Android settings > Apps > AAPS > Force stop), then start AAPS. | The bolus has one record, with the amount the pod gave. |
| R13 | At the end of a pod: take the phone out of range of the pod, then "Discard Pod". | AAPS says that it did not reach the pod, and counts no temp basal of that pod after the discard. |
| R14 | When the reservoir shows less than 50 U, set the low reservoir alert a few units under the current level. | The pod beeps and AAPS shows the alert as a card with a sound (a warning has no alarm screen). The action on the card clears it on the pod: the pod stops beeping and the card goes away. The alarm screen of a critical alert is tested on the emulator, because no critical pod alert is harmless. |
| - | Open every Pod screen: overview, Pod management, Pod History. Let the loop run for some hours. | No error, and the screens show the pod. |

Not for pods: R5 (a pod has no extended bolus in AAPS), R7 and R9 (a pod has no buttons and no history to read), R15
(a pod cannot be paired again).

## 3. Fixes that need a real pod

These changes were made before the move and are tested only on the JVM.

1. **Both: a basal correction, then a bolus.** The driver gives a small bolus by itself (0.05 U) when the pod gave less
   basal than planned. The log shows "basal correction". If you press Stop while a basal correction runs, the next
   bolus must still be given in full. In normal use: each bolus is given in full, also right after a basal correction.
2. **Omnipod 5: a bolus stopped by the user.** Part of R3: the next bolus goes out.
3. **Omnipod 5: a new pod after a time with no pod.** Deactivate the old pod, wait at least 30 minutes with no pod, and
   activate a new pod. Check that AAPS shows no temp basal for the time with no pod, and that the loop sets its first
   temp basal on the new pod.
4. **Omnipod Dash: each command that the pod takes ends as a success.** A bolus, a temp basal and its cancel, a profile
   switch, a time change and a deactivation show no error. A bolus that the pod does not take (a pod with a fault)
   must end at once with "The Pod did not get the bolus command. No insulin was given." This cannot be made on
   purpose: if it happens, send the log.
5. **Omnipod 5: the certificate store.** With a pod running:
   - The certificate of the running pod cannot be removed ("Certificate can only be removed when there is no active
     pod").
   - An import of another certificate of the same controller is refused with "The Pod in use was paired with another
     certificate of this controller...".
   - If the phone cannot save a certificate, AAPS says "The certificate could not be saved on this phone, so it was not
     imported."
6. **Omnipod 5: the alert "The certificate of the Pod is missing".** When you move to another phone, or install AAPS
   new: stop AAPS on the old phone, import the settings, and do not import the certificate yet. The alert comes and
   says which certificate is missing. Import the certificate in the certificate store: the alert ends and AAPS reaches
   the pod.

If the import of a certificate that worked before now fails, tell us. The new code reads the certificate text more
strictly.

## 4. Not seen on a real pod yet: watch for these

- A fault or a blockage during a bolus. Do not cause it, but if it happens, send the log.
- Omnipod 5: a deactivation where the first connect fails: the driver tries again (#5219). Seen on Dash.

## 5. What to send back

For each test: the pod kind, the pod firmware (on the Pod screen), the build commit, the time, OK or not OK. For each
not OK: the log of that day, by a private message.

## 6. Other open items (developers)

These are in `_docs/PUMP_DRIVER_ACCEPTANCE.md`. The testers do not need to do anything for them.

- **iOS (K2, K3):** iOS registers both drivers, with the ports they need there. Neither driver has run with a real pod
  on an iPhone.
- **Coverage (C3):** on Codecov at `715a9fba9c`, with the instrumented results: Omnipod Dash 82.4 %, Omnipod 5 82.8 %, the
  shared Omnipod code 83.8 %.
- **Emulator (E2, E6):** the places marked `UNVERIFIED` in `PodEmulator` were not seen on a real pod. The pulse timing of
  the emulator is that of a real Dash pod (#5803); an Omnipod 5 pod was not measured. A real Dash pod gave 4.0 U more
  after it reported 0, and then stopped with the fault "empty reservoir" (2026-12-24, one pod). The emulator does the
  same since #5836. What an Omnipod 5 pod does after 0 was not measured: there the emulator gives nothing more.
- **Found on real pods, fixed after the tests, not run on a real pod yet:**
  - Omnipod Dash: after a fault, a running 0 % temp basal of the loop stayed in the history until its planned end.
    Now the "pump suspended" record starts when AAPS sees the fault, as on Omnipod 5 (`655ce64c0f`).
  - While a basal correction ran, the progress box of a user bolus that waited behind it showed the text of the
    correction. Now a correction writes nothing into that box, on both pods (`655ce64c0f`).
  - After a discard, the Pod screen showed "DEACTIVATE POD" for some time after the command had ended. The command
    queue did not tell the screens when it dropped its commands after no connection was possible (`bf97fd65f3`, on
    `dev`).
- **Left for later on purpose** (the same in `master`, each a change of its own):
  - The card "No Active Pod" shows beside the alert of a pod that has stopped, while that pod is still paired.
  - With "Use bonding" on, the driver waits 10 s for a bond and Android 30 s.
  - After the deactivation of a pod that had stopped, the loop changes from "suspended by the pump" to running.
- **Omnipod Eros** is not part of the move. It stays Android only (RileyLink), raises its alarms on its own, and its
  activation wizard calls the pod directly (D2). It waits for a tester with an Eros pod and a RileyLink.
