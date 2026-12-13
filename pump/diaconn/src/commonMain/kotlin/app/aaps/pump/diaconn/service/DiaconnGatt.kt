package app.aaps.pump.diaconn.service

import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId

/** The Bluetooth service of the Diaconn G8 (the Nordic UART service) and its two characteristics. */
object DiaconnGatt {

    /** Only Diaconn pumps advertise it among the pumps: the pair wizard scans for it. */
    val SERVICE: BleUuid = BleUuid.of("6e400001-b5a3-f393-e0a9-e50e24dcca9e")

    /** The pump sends its answers and reports on it, with notifications. */
    val NOTIFY = CharacteristicId(SERVICE, BleUuid.of("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))

    /** The pump is written on it, without response, one 20-byte request each. */
    val WRITE = CharacteristicId(SERVICE, BleUuid.of("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))
}
