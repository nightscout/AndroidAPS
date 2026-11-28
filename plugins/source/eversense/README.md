# Eversense in AAPS 4.1

The Eversense plugin reads glucose from an E3 or 365 transmitter over Bluetooth and can send readings to Eversense DMS.

## Sign in to Eversense DMS

1. Open **Settings → Eversense → Eversense account**. You can also use the settings gear on the open Eversense plugin.
2. Select **Eversense E3**, **Eversense 365 (USA)**, or **Eversense 365 (other countries)** to choose the correct server. Enter your Eversense username and password, then tap **Sign in**.
3. Back in Eversense settings, turn on **Enable cloud upload** if you want to upload readings. The **Cloud upload** section lets you choose the interval or send pending readings immediately.

An E3 can connect without an account. A 365 needs an account and internet access for its initial registration. When you reopen **Eversense account**, you can check which account is stored, sign in again, or sign out. A failed sign-in leaves the stored login in place. Credentials are excluded from settings exports.

Use the official Eversense app to link a newly inserted sensor to the transmitter. AAPS pairs your phone with the transmitter that is already set up.

## Status, connection and glucose

Open **Manage → CGM → Eversense** to reach the plugin:

| Screen or action | What it shows or does |
| --- | --- |
| [Status and connection](docs/screenshots/4.1/status-365.png) | Connection, transmitter and linked sensor serial numbers, last sync, battery, placement signal, sensor dates, calibration phase and dates, firmware, and any active transmitter alarm. |
| [Glucose](docs/screenshots/4.1/glucose.png) | Glucose readings recorded by AAPS, with timestamps, trends, and the source of each reading. |
| [Pair transmitter](docs/screenshots/4.1/pairing.png) | Available when no transmitter is paired. Follow the preparation and account steps, then [select the transmitter](docs/screenshots/4.1/pairing-scan.png) in the scan results and wait for the connection. |
| **Sync now** | Refreshes the status and reads the latest glucose over Bluetooth when the transmitter is connected. The 365 also checks for missing glucose records. Use **Upload data now** in settings for a manual DMS upload. |
| [Calibrate transmitter](docs/screenshots/4.1/calibration.png) | Opens the AAPS calibration form. It shows the accepted range and reports if the transmitter cannot take a calibration. |
| [Transmitter placement](docs/screenshots/4.1/placement-365.png) | Shows the live placement signal, the last update time, and guidance based on signal strength. |
| [Unpair](docs/screenshots/4.1/unpair-confirmation.png) | Asks for confirmation before removing the pairing. Your Eversense account remains available for a replacement transmitter. |

The **Transmitter** and **Sensor** rows show the hardware serial numbers available for the current pairing. The **Sensor** row refers to the sensor linked to that transmitter. A dash means the number is unavailable, for example before the first sync or if E3 firmware rejects the sensor serial read. The E3 **Transmitter** row shows a dash because AAPS currently has no separate E3 hardware serial.

## Transmitter alarm thresholds

Open [**Settings → Eversense → Transmitter alarm thresholds**](docs/screenshots/4.1/alarm-thresholds.png) while the transmitter is connected. AAPS shows the low and high warning thresholds stored on the E3 or 365 in mg/dL. Edit either value and tap **Save**. AAPS reads both thresholds back and shows the values the transmitter confirmed. Use the **High glucose alarm on the transmitter** switch and tap **Save** to turn the transmitter alarm on or off.

## Screenshots

[AAPS 4.1 screenshot index](docs/screenshots/4.1/README.md) includes the settings, DMS sign-in, status, and the related screens. The screenshots show the English interface with simulated devices and readings.

See the [technical documentation](TECHNICAL.md) for how pairing, credentials, and cloud upload work.
