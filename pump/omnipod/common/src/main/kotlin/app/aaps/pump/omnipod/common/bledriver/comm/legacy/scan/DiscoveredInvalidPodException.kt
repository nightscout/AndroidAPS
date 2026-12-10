package app.aaps.pump.omnipod.common.bledriver.comm.legacy.scan

import app.aaps.core.interfaces.pump.ble.BleUuid

class DiscoveredInvalidPodException(message: String, serviceUuids: List<BleUuid>) :
    Exception("$message service UUIDs: ${serviceUuids.map { it.value }}")
