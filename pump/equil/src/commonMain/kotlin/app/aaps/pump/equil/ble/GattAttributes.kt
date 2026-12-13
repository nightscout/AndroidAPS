package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId

object GattAttributes {

    /** The pump's service. Every Equil has it in its advertisement too. */
    val SERVICE: BleUuid = BleUuid.of("0000f000-0000-1000-8000-00805f9b34fb")

    /** The pump sends on this one characteristic (notifications) and is written on it. */
    val UART = CharacteristicId(SERVICE, BleUuid.of("0000f001-0000-1000-8000-00805f9b34fb"))
}
