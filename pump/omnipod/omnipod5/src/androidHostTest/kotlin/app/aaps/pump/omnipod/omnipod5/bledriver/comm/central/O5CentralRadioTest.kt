package app.aaps.pump.omnipod.omnipod5.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.time.Duration.Companion.milliseconds

/**
 * The scans of the Omnipod 5 driver for a new pod, [O5CentralRadio.scanForNewPod], and for the paired pod,
 * [O5CentralRadio.scanForPairedPod], against devices of a central with no radio. Each device only advertises. The ids are those of real pods: a new Omnipod 5 pod advertises one long id with
 * `fffffffe` in the place of the controller's id (firmware 9.0.3, 2026-12-11).
 */
class O5CentralRadioTest {

    private val logger = AAPSLoggerTest()
    private val central = EmulatedBleCentral(logger)

    private val radio = O5CentralRadio(
        central, logger, mock<Config>(), mock<O5PodStateManager>(), scanDuration = SCAN_DURATION
    )

    /** A device that advertises [serviceUuids] and does nothing else. */
    private class AdvertisingDevice(address: String, private val serviceUuids: List<String>) : EmulatedPeripheral {

        override val device = DeviceId(address)
        override val services = GattServices(emptyMap())

        override fun advertisement(): Advertisement =
            Advertisement(device, name = null, rssi = -60, serviceUuids = serviceUuids.map { BleUuid.of(it) }, manufacturerData = emptyMap(), serviceData = emptyMap())

        override suspend fun onConnect(link: PeripheralLink): Boolean = false

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? = null
    }

    private fun newPod(address: String, status: Int = 0) =
        AdvertisingDevice(address, listOf(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(BluetoothServiceUuids.O5_UNPAIRED_PDM_ID, status)))

    @Test
    fun `the one new pod in range is found`() {
        central.add(newPod(ADDRESS))

        assertThat(radio.scanForNewPod()).isEqualTo(ADDRESS)
    }

    /** A real new pod advertised status 2 (pull request 204 of loopandlearn OmnipodKit). */
    @Test
    fun `a new pod is found with each status`() {
        for (status in 0..3) {
            val pod = newPod(ADDRESS, status)
            central.add(pod)

            assertThat(radio.scanForNewPod()).isEqualTo(ADDRESS)
            central.remove(pod.device)
        }
    }

    /** A real paired pod with a fault advertised status 2 (public report in pull request 2545 of LoopKit Loop). */
    @Test
    fun `the paired pod is found when it has a fault, and the pod of another controller is not`() {
        central.add(AdvertisingDevice(PAIRED_ADDRESS, listOf(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x0E0E0E00L, status = 2))))
        central.add(AdvertisingDevice(OTHER_ADDRESS, listOf(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x0E0E0F00L, status = 2))))

        assertThat(radio.scanForPairedPod(0x0E0E0E00L)).isEqualTo(PAIRED_ADDRESS)
    }

    @Test
    fun `a pod that is paired with a controller, a Dash pod and another device are not taken`() {
        central.add(AdvertisingDevice(PAIRED_ADDRESS, listOf(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x0E0E0E00L))))
        central.add(AdvertisingDevice(DASH_ADDRESS, listOf("4024", "2470", "000a", "ffff", "fffe", "0814", "6db1", "0006", "e451")))
        central.add(AdvertisingDevice(OTHER_ADDRESS, listOf("180a")))
        central.add(newPod(ADDRESS))

        assertThat(radio.scanForNewPod()).isEqualTo(ADDRESS)
    }

    @Test
    fun `with no new pod in range the scan fails`() {
        central.add(AdvertisingDevice(PAIRED_ADDRESS, listOf(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x0E0E0E00L))))

        val failure = assertThrows(ScanException::class.java) { radio.scanForNewPod() }

        assertThat(failure).hasMessageThat().isEqualTo("No pairable OMNIPOD_5 pod found")
    }

    /** The driver must not choose between two new pods: the user has only one in the hand. */
    @Test
    fun `two new pods in range fail the scan, with both addresses`() {
        central.add(newPod(ADDRESS))
        central.add(newPod(SECOND_ADDRESS))

        val failure = assertThrows(ScanFailFoundTooManyException::class.java) { radio.scanForNewPod() }

        assertThat(failure.discoveredDevices.map { it.address }).containsExactly(ADDRESS, SECOND_ADDRESS)
    }

    @Test
    fun `two new pods with a different status fail the scan too`() {
        central.add(newPod(ADDRESS))
        central.add(newPod(SECOND_ADDRESS, status = 2))

        val failure = assertThrows(ScanFailFoundTooManyException::class.java) { radio.scanForNewPod() }

        assertThat(failure.discoveredDevices.map { it.address }).containsExactly(ADDRESS, SECOND_ADDRESS)
    }

    @Test
    fun `with Bluetooth off the scan says that it could not run`() {
        central.add(newPod(ADDRESS))
        central.setAdapterState(AdapterState.OFF)

        val failure = assertThrows(ScanException::class.java) { radio.scanForNewPod() }

        assertThat(failure).hasMessageThat().startsWith("The scan could not run")
    }

    private companion object {

        const val ADDRESS = "AA:AA:AA:AA:AA:05"
        const val SECOND_ADDRESS = "AA:AA:AA:AA:AA:06"
        const val PAIRED_ADDRESS = "AA:AA:AA:AA:AA:07"
        const val DASH_ADDRESS = "AA:AA:AA:AA:AA:08"
        const val OTHER_ADDRESS = "AA:AA:AA:AA:AA:09"

        /** The real scan listens for 5 s. */
        val SCAN_DURATION = 200.milliseconds
    }
}
