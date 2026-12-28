package app.aaps.pump.omnipod.common.bledriver.comm.exceptions

import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.BleDiscoveredDevice

class ScanFailFoundTooManyException(devices: List<BleDiscoveredDevice>) : ScanException("Found more than one Pod") {

    val discoveredDevices: List<BleDiscoveredDevice> = devices.toList()
}
