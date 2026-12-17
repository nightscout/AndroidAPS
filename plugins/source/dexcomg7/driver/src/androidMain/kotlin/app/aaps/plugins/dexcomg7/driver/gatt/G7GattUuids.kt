package app.aaps.plugins.dexcomg7.driver.gatt

import java.util.UUID

/**
 * The shared [G7BluetoothUuids] text, as the `java.util.UUID` values the Android BLE stack
 * takes. Built once, so a `when` branch can compare them by identity the way it always did.
 */
object G7GattUuids {

    val DeviceInfo: UUID = UUID.fromString(G7BluetoothUuids.DeviceInfo)
    val Advertisement: UUID = UUID.fromString(G7BluetoothUuids.Advertisement)
    val CgmService: UUID = UUID.fromString(G7BluetoothUuids.CgmService)
    val ServiceB: UUID = UUID.fromString(G7BluetoothUuids.ServiceB)

    val ManufacturerNameString: UUID = UUID.fromString(G7BluetoothUuids.ManufacturerNameString)

    val Communication: UUID = UUID.fromString(G7BluetoothUuids.Communication)
    val Control: UUID = UUID.fromString(G7BluetoothUuids.Control)
    val Authentication: UUID = UUID.fromString(G7BluetoothUuids.Authentication)
    val ProbablyBackfill: UUID = UUID.fromString(G7BluetoothUuids.ProbablyBackfill)
    val ExtraData: UUID = UUID.fromString(G7BluetoothUuids.ExtraData)

    val CharacteristicE: UUID = UUID.fromString(G7BluetoothUuids.CharacteristicE)
    val CharacteristicF: UUID = UUID.fromString(G7BluetoothUuids.CharacteristicF)

    val CharacteristicUpdateNotification: UUID = UUID.fromString(G7BluetoothUuids.CharacteristicUpdateNotification)
}
