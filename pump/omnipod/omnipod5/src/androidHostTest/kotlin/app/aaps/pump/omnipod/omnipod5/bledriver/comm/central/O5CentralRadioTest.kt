package app.aaps.pump.omnipod.omnipod5.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.pump.omnipod.common.keys.DashBooleanPreferenceKey
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.time.Duration.Companion.milliseconds
import org.mockito.kotlin.whenever

/**
 * The scan of the Omnipod 5 driver for a new pod, [O5CentralRadio.scanForNewPod], against devices of a central with no
 * radio. Each device only advertises. The ids are those of real pods: a new Omnipod 5 pod advertises one long id with
 * `fffffffe` in the place of the controller's id (firmware 9.0.3, 2026-12-11).
 */
class O5CentralRadioTest {

    private val logger = AAPSLoggerTest()
    private val central = EmulatedBleCentral(logger)

    private val preferences = mock<Preferences>()

    private val radio = O5CentralRadio(
        central, logger, mock<Config>(), preferences, mock<O5PodStateManager>(), scanDuration = SCAN_DURATION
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

    private fun newPod(address: String) = AdvertisingDevice(address, listOf(BluetoothServiceUuids.O5_UNPAIRED_ADVERTISEMENT_UUID))

    @Test
    fun `the one new pod in range is found`() {
        central.add(newPod(ADDRESS))

        assertThat(radio.scanForNewPod()).isEqualTo(ADDRESS)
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
    fun `with Bluetooth off the scan says that it could not run`() {
        central.add(newPod(ADDRESS))
        central.setAdapterState(AdapterState.OFF)

        val failure = assertThrows(ScanException::class.java) { radio.scanForNewPod() }

        assertThat(failure).hasMessageThat().startsWith("The scan could not run")
    }

    private fun bondState(): BondState = runBlocking { central.bonding.bondState(DeviceId(ADDRESS)).first() }

    /** The setting is of the Dash driver. A user who had it on for Dash must not get a bond with an Omnipod 5 pod. */
    @Test
    fun `no bond is asked for, also when the bonding setting of Dash is on`() {
        whenever(preferences.get(DashBooleanPreferenceKey.UseBonding)).thenReturn(true)
        central.add(newPod(ADDRESS))

        assertThat(radio.deviceManager.ensureBondedIfRequired(ADDRESS)).isTrue()

        assertThat(bondState()).isEqualTo(BondState.NONE)
    }

    @Test
    fun `a bond that an older version made stays at a connect and goes with the pod`() {
        central.add(newPod(ADDRESS))
        runBlocking { central.bonding.createBond(DeviceId(ADDRESS), 1.seconds) }

        radio.deviceManager.ensureBondedIfRequired(ADDRESS)
        assertThat(bondState()).isEqualTo(BondState.BONDED)

        radio.deviceManager.removeBond(ADDRESS)
        assertThat(bondState()).isEqualTo(BondState.NONE)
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
