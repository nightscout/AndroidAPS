# Eversense in AAPS 4.1

Use the Eversense plugin to read glucose from an E3 or 365 transmitter over Bluetooth. You can also upload readings to Eversense DMS, calibrate from AAPS, and change the warning thresholds stored on the transmitter.

## Find the plugin and its settings

Select **Eversense** as your CGM source in the AAPS Config Builder. Open the plugin through **Manage → CGM → Eversense** to see **Status & Connection** and **Glucose**. The gear in the upper right opens the same Eversense settings as **Settings → Eversense**.

<img src="docs/screenshots/4.1/settings.png" width="360" alt="Eversense settings with four collapsed sections">

Tap a section's heading to expand it. **Eversense account** and **Cloud upload** are next to each other because they use the same DMS account. **Transmitter alarm thresholds** is below them. Expand **Documentation**, the last section, and tap **Open documentation** to come back to this guide.

## Sign in to Eversense DMS

Expand **Eversense account**. Choose **Eversense E3**, **Eversense 365 (USA)**, or **Eversense 365 (other countries)**, then enter your Eversense username and password and tap **Sign in**. The model and region determine which Eversense server AAPS uses.

<img src="docs/screenshots/4.1/dms-account.png" width="360" alt="The Eversense account form expanded below its settings heading">

An E3 can connect without a DMS account. A 365 needs an account and internet access for its initial registration. After signing in, expand the same section to check the stored username, sign in again, or sign out. A failed sign-in leaves the stored account available. AAPS excludes your credentials from settings exports.

## Pair your phone with the transmitter

Use the official Eversense app to link a newly inserted sensor to the transmitter. With the sensor already linked, open **Status & Connection** in AAPS and tap **Pair transmitter**. The preparation screen tells you when to close the official app, put your transmitter into pairing mode, and keep it near the phone.

<img src="docs/screenshots/4.1/status-unpaired.png" width="280" alt="Unpaired Eversense status with the Pair transmitter action"> <img src="docs/screenshots/4.1/pairing.png" width="280" alt="Preparation checklist in the transmitter pairing wizard">

Continue through the account step and select your transmitter in the scan results. The number in the list helps identify the device if several are nearby. Wait for the connection to finish, then check the banner at the top of **Status & Connection**.

<img src="docs/screenshots/4.1/pairing-scan.png" width="360" alt="Bluetooth scan results showing an emulated E3 transmitter">

## Check the connection and readings

The banner reports whether AAPS is connected and points out issues that need attention, such as a refused DMS login. The **Transmitter** and **Sensor** rows show the available hardware serial numbers for the current pairing. The sensor number belongs to the sensor linked to that transmitter. A dash means the serial is unavailable. AAPS currently displays a dash for the E3 transmitter serial, and some E3 firmware cannot supply the sensor serial.

<img src="docs/screenshots/4.1/status-365.png" width="360" alt="Connected Eversense 365 status with serial numbers, battery, sensor dates and calibration phase">

Use **Last sync** to see when AAPS refreshed the status. Other rows show the transmitter battery, placement signal, sensor dates, calibration phase and timing, and firmware. If a 365 reports an active alarm, the **Alarm** row shows its reason. The row disappears after an update in which the transmitter stops reporting that alarm.

**Sync now** refreshes the status and reads glucose over Bluetooth while the transmitter is connected. The 365 also checks for missing glucose records. The **Glucose** tab shows readings already recorded in AAPS. The source column helps distinguish a live reading from a recovered one.

<img src="docs/screenshots/4.1/glucose.png" width="360" alt="Glucose history with time, value, trend and reading source">

## Calibrate and check transmitter placement

Tap **Calibrate transmitter** to enter a finger-stick reading in the AAPS calibration form. The form shows the allowed range and reports when the transmitter cannot accept a calibration. Use the calibration dates and phase on the status screen to check what the transmitter reports.

Tap **Transmitter placement** to see the live signal from the sensor. Watch how the signal and its timestamp update as you reposition the transmitter over the sensor. The placement guide and the status row show signal strength on a scale from 0 to 100%.

<img src="docs/screenshots/4.1/calibration.png" width="280" alt="AAPS calibration form opened from the Eversense status"> <img src="docs/screenshots/4.1/placement-365.png" width="280" alt="Live placement signal and last update time for an emulated Eversense 365">

## Upload readings to Eversense DMS

In **Settings → Eversense**, expand **Cloud upload** and turn on **Enable cloud upload**. With an account and an internet connection, AAPS can send pending readings to DMS. The two controls below the switch appear once upload is enabled.

<img src="docs/screenshots/4.1/cloud-upload.png" width="360" alt="Cloud upload expanded with the enable switch, manual upload action and interval">

The default **Upload interval** is **1 h**. Choose **Live** to try sending as new readings arrive, or select **3 h**, **6 h**, **12 h**, or **24 h**. Use **Upload data now** when you want AAPS to try sending pending readings immediately. Use **Sync now** on the status screen when you want to refresh the Bluetooth connection's data instead.

## Set the transmitter's glucose warning thresholds

While the transmitter is connected, expand **Transmitter alarm thresholds** in settings. AAPS reads the lower and upper warning thresholds from the transmitter and shows them in mg/dL. The range under each field shows the values you can enter.

<img src="docs/screenshots/4.1/alarm-thresholds.png" width="360" alt="Expanded transmitter settings with lower and upper glucose thresholds and the high alarm switch">

Edit either value or switch **High glucose alarm on the transmitter** on or off, then tap **Save**. AAPS reads the settings back and shows the values it could confirm. This section controls the warnings on the transmitter. AAPS's own glucose alarms are configured separately.

## Replace or unpair a transmitter

On **Status & Connection**, tap **Unpair** and check the transmitter name in the confirmation before proceeding. Your Eversense account stays available for pairing a replacement. Once the replacement is set up in the official app, use **Pair transmitter** in AAPS again.

<img src="docs/screenshots/4.1/unpair-confirmation.png" width="360" alt="Confirmation dialog showing which transmitter will be unpaired">

The screenshots show simulated devices and readings. See the [screenshot index](docs/screenshots/4.1/README.md) for the individual images or the [technical documentation](TECHNICAL.md) for details on Bluetooth, credentials, and DMS upload.
