package app.aaps.pump.omnipod.omnipod5.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.FoundPod
import app.aaps.pump.omnipod.common.bledriver.comm.central.advertisementsIn
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.pump.omnipod.common.bledriver.pod.util.PodAdvertisement
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5Radio
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import kotlin.time.Duration

/**
 * The radio of the Omnipod 5 driver on Bluetooth version 2: the scan and the link go through one [BleCentral]. That is
 * the phone's central, or one with no radio that holds the emulated pod, so the driver cannot tell an emulated pod from
 * a real one.
 */
class O5CentralRadio(
    private val central: BleCentral,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val podState: O5PodStateManager,
    /** How long a scan listens before it takes what it found. */
    private val scanDuration: Duration = CentralBleDeviceManager.SCAN_DURATION
) : O5Radio {

    override val deviceManager: BleDeviceManager = CentralBleDeviceManager(central, aapsLogger, scanDuration)

    /**
     * A new Omnipod 5 pod does not show who it is before the pairing: it advertises one id that only says "not paired
     * with any controller", and its status. So the scan takes the one pod in range that can be paired, with any status.
     *
     * @throws ScanException when no such pod was found, or the scan could not run (Bluetooth off, not allowed)
     * @throws ScanFailFoundTooManyException when more than one was found
     */
    override fun scanForNewPod(): String {
        val filter = filterFor(BluetoothServiceUuids.O5_UNPAIRED_PDM_ID)
        aapsLogger.debug(LTag.PUMPBTCOMM, "Scanning for $POD_TYPE with filter: $filter")
        val pods = central.advertisementsIn(filter, scanDuration).filter { advertisement ->
            val pod = PodAdvertisement.parse(advertisement.serviceUuids, POD_TYPE)
            aapsLogger.debug(LTag.PUMPBTCOMM, "Scan found: ${advertisement.device.value} ${advertisement.serviceUuids.map { it.value }} rssi=${advertisement.rssi}: $pod")
            pod?.pairable == true
        }.map { FoundPod(it.device.value) }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Scan for $POD_TYPE complete: ${pods.size} pairable pod(s) found")
        return when (pods.size) {
            0    -> throw ScanException("No pairable $POD_TYPE pod found")
            1    -> pods[0].address
            else -> throw ScanFailFoundTooManyException(pods)
        }
    }

    /**
     * A paired pod advertises the id of its controller. The log does not show that id: it belongs to the certificate.
     *
     * @throws ScanException when no such pod was found, or the scan could not run (Bluetooth off, not allowed)
     * @throws ScanFailFoundTooManyException when more than one was found
     */
    override fun scanForPairedPod(controllerId: Long): String {
        val pods = central.advertisementsIn(filterFor(controllerId), scanDuration)
            .filter { PodAdvertisement.parse(it.serviceUuids, POD_TYPE)?.pdmId == controllerId }
            .map { FoundPod(it.device.value) }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Scan for the paired $POD_TYPE complete: ${pods.size} pod(s) of this controller found")
        return when (pods.size) {
            0    -> throw ScanException("The paired $POD_TYPE pod was not found")
            1    -> pods[0].address
            else -> throw ScanFailFoundTooManyException(pods)
        }
    }

    /** A pod with this id and any status, such as a pod with a fault: the last byte of its advertised id then differs. */
    private fun filterFor(controllerId: Long) =
        ScanFilter(services = BluetoothServiceUuids.o5AdvertisementUuidsForPdmId(controllerId).map { BleUuid.of(it) })

    /** The address is the device id of Bluetooth version 2 as it is. */
    override fun createConnection(podAddress: String, controllerId: Long?): BleConnection =
        O5CentralConnection(central, DeviceId(podAddress), aapsLogger, config, podState, controllerId)

    private companion object {

        val POD_TYPE = PodType.OMNIPOD_5
    }
}
