package app.aaps.pump.ap550s.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

/**
 * Text values the AP550 driver stores but does not show on its own preference screen: the identity
 * of the paired pump. They are written by the pairing screen and read by the driver and the
 * execution service.
 */
enum class Ap550StringNonKey(
    override val key: String,
    override val defaultValue: String
) : StringNonPreferenceKey {

    /** Bluetooth device name of the paired pump, as chosen on the pairing screen. */
    BtDeviceName("ap550_bt_device_name", ""),

    /** Bluetooth address of the paired pump. */
    MacAddress("ap550_mac_address", ""),

    /** Serial number read from the paired pump. */
    SerialNumber("ap550_serial_number", ""),

    /**
     * Pairing code shown on the pump and typed in once. The authentication handshake sends it again
     * after a pump restart, so it is kept for as long as the pump is paired.
     */
    PairingCode("ap550_pairing_code", ""),

    /** Last date (yyyy-MM-dd) the pump TDD was fetched successfully. */
    LastPumpTddSyncDate("ap550_last_pump_tdd_sync_date", ""),

    /** Raw JSON of the pump TDD records, uploaded to the cloud. */
    CloudPumpTddRaw("ap550_cloud_pump_tdd_raw", ""),

    /** Serial number of the pump whose temp basal was running when the link dropped. */
    TempBasalRunningSerialNumber("ap550_temp_basal_running_serial_number", ""),
}