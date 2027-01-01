# Eversense in AAPS 4.1

Use the Eversense plugin to read glucose from an E3 or 365 transmitter over Bluetooth. You can also upload readings to Eversense DMS, calibrate from AAPS, and change the warning thresholds stored on the transmitter.

## Find the plugin and its settings

Select **Eversense** as your CGM source in the AAPS Config Builder. Open the plugin through **Manage → CGM → Eversense** to see **Status & Connection** and **Glucose**. The gear in the upper right opens the same Eversense settings as **Settings → Eversense**.

The settings contain **Enable cloud upload** and **Sync now** for Eversense DMS. **Calibrate transmitter** and **Transmitter Placement** appear when Eversense is the active CGM source. The account, transmitter alarms, last upload and documentation are on **Status & Connection**.

<img src="docs/screenshots/4.1/settings-calibration.png" width="360" alt="Eversense settings with cloud upload, Calibrate transmitter and Transmitter Placement">

## Sign in to Eversense DMS

Tap **Eversense account** on **Status & Connection** to add or update the DMS login without starting the pairing wizard. For a known E3 or 365 transmitter, choose **USA** or **Other countries** for your account, enter your username and password, and tap **Sign in**. If AAPS cannot identify a paired transmitter yet, choose the model together with the region.

An E3 can connect without a DMS account. A 365 needs an account and internet access for its initial registration. AAPS excludes your credentials from settings exports.

## Pair your phone with the transmitter

Use the official Eversense app to link a newly inserted sensor to the transmitter. With the sensor already linked, open **Status & Connection** in AAPS and tap **Pair transmitter**. The preparation screen tells you when to close the official app, put your transmitter into pairing mode, and keep it near the phone.

<img src="docs/screenshots/4.1/pairing.png" width="280" alt="Preparation checklist in the transmitter pairing wizard">

Continue through the account step and select your transmitter in the scan results. The number in the list helps identify the device if several are nearby. Wait for the connection to finish, then check the banner at the top of **Status & Connection**.

<img src="docs/screenshots/4.1/pairing-scan.png" width="360" alt="Bluetooth scan results showing an emulated E3 transmitter">

## Check the connection and readings

The banner reports whether AAPS is connected and points out issues that need attention, such as a missing or refused DMS login. Open **Eversense account** if the banner asks you to sign in. The **Transmitter** and **Sensor** rows show the available hardware serial numbers for the current pairing. The sensor number belongs to the sensor linked to that transmitter. A dash means the serial is unavailable. AAPS currently displays a dash for the E3 transmitter serial, and some E3 firmware cannot supply the sensor serial.

On screens with room for two columns, **Sync now** and **Calibrate transmitter** are on the left. **Transmitter Placement** and **Unpair** are on the right.

<img src="docs/screenshots/4.1/status-365.png" width="360" alt="Connected Eversense 365 status with compact rows for the transmitter, sensor, account and cloud upload">

Use **Last sync** to see when AAPS refreshed the status. Other rows show the transmitter battery, placement signal, sensor dates, calibration phase and timing, and firmware. If a 365 reports an active alarm, the **Alarm** row shows its reason. The row disappears after an update in which the transmitter stops reporting that alarm.

**Sync now** refreshes the status and reads glucose over Bluetooth while the transmitter is connected. The 365 also checks for missing glucose records. The **Glucose** tab shows readings already recorded in AAPS. The source column helps distinguish a live reading from a recovered one.

<img src="docs/screenshots/4.1/glucose.png" width="360" alt="Glucose history with time, value, trend and reading source">

## Calibrate and check transmitter placement

Tap **Calibrate transmitter** in the Eversense settings or on **Status & Connection** to open the AAPS calibration form. The form shows the allowed range. If AAPS reports an unconfirmed calibration, check the transmitter status before trying again. The transmitter may have received the value.

<img src="docs/screenshots/4.1/calibration-unconfirmed.png" width="280" alt="Calibration form with a message that the transmitter did not confirm the calibration">

Tap **Transmitter Placement** in the Eversense settings or on **Status & Connection** to open the placement guide. Watch how the signal and its timestamp update as you reposition the transmitter over the sensor. The placement guide and the status row show signal strength on a scale from 0 to 100%.

<img src="docs/screenshots/4.1/calibration.png" width="280" alt="AAPS calibration form opened from the Eversense status"> <img src="docs/screenshots/4.1/placement-365.png" width="280" alt="Live placement signal and last update time for an emulated Eversense 365">

## Upload readings to Eversense DMS

Turn on **Enable cloud upload** under **Settings → Eversense**. AAPS checks once an hour when the phone is online. Use **Sync now** in the Eversense settings to upload pending DMS data immediately while signed in. The 365 also needs an active Bluetooth connection. The first upload after signing in starts with at most the previous 24 hours of readings and calibrations. Once DMS confirms uploads, AAPS resumes from the last confirmed record and can recover newer records still held by the transmitter.

Check **Last cloud upload** on **Status & Connection** for the latest successful upload and any problem with the current attempt. On an E3 used without an account, this row explains why readings are not uploaded while the banner still shows the Bluetooth connection. **Sync now** refreshes transmitter data over Bluetooth.

## Set transmitter glucose alarms

**Transmitter alarms (vibration)** on **Status & Connection** shows the limits read from the transmitter. Tap the row while connected to edit the lower or upper limit in mg/dL or switch the high alarm on or off. The range under each field shows which values the transmitter accepts. Tap **Save** and check the values AAPS reads back.

On the Eversense 365, **High glucose alarm snooze** sets how long the transmitter waits before repeating a high glucose alarm. Choose 15–180 minutes in 15-minute steps. **Do not disturb** silences lower-priority transmitter vibrations. Tap **Save** to apply either setting.

These settings control the transmitter's vibration. The phone uses the AAPS glucose alarm settings.

<img src="docs/screenshots/4.1/alarm-thresholds.png" width="360" alt="Eversense 365 transmitter alarm editor with thresholds, high alarm snooze and Do not disturb">

## Replace or unpair a transmitter

On **Status & Connection**, tap **Unpair** and check the transmitter name in the confirmation. AAPS forgets the transmitter and removes the phone's Bluetooth bond. Your Eversense account stays saved. If the phone cannot remove the bond, the banner asks you to forget the transmitter in the phone's Bluetooth settings. Do that before you pair the same transmitter again.

Once the replacement is set up in the official app, tap **Pair transmitter**. Follow the preparation and account steps, then select the replacement from the scan results. The wizard can reuse the saved login.

The screenshots show simulated devices and readings. See the [screenshot index](docs/screenshots/4.1/README.md) for the individual images or the [technical documentation](TECHNICAL.md) for details on Bluetooth, credentials, and DMS upload.
