package app.aaps.pump.omnipod.common.bledriver.comm.legacy.scan

import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.PodAdvertisement
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.BleDiscoveredDevice as BleDiscoveredDeviceInterface

/**
 * A scan result that is the Dash pod with [podId]. Anything else is refused with a [DiscoveredInvalidPodException].
 *
 * What a pod advertises is read by [PodAdvertisement], which has no Android types. Only the address and the log line
 * come from the Android scan classes here.
 */
class BleDiscoveredDevice(
    val scanResult: ScanResult,
    private val scanRecord: ScanRecord,
    private val podId: Long
) : BleDiscoveredDeviceInterface {

    override val address: String get() = scanResult.device.address

    private val advertisement: PodAdvertisement

    override fun toString(): String {
        return "BleDiscoveredDevice{scanRecord=$scanRecord, podID=$podId, scanResult=$scanResult, " +
            "sequenceNo=${advertisement.sequenceNo}, lotNo=${advertisement.lotNo}}"
    }

    init {
        val serviceUuids = scanRecord.serviceUuids.orEmpty().map { BleUuid.of(it.toString()) }
        advertisement = PodAdvertisement.parse(serviceUuids, PodType.DASH)
            ?: throw DiscoveredInvalidPodException("This is not the advertisement of a Dash pod", serviceUuids)
        if (advertisement.podId != podId) {
            throw DiscoveredInvalidPodException(
                "This is not the POD we are looking for: $podId . Found: ${advertisement.podId}",
                serviceUuids
            )
        }
    }
}
