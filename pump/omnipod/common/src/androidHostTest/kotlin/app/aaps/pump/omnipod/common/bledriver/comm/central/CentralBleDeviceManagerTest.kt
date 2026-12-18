package app.aaps.pump.omnipod.common.bledriver.comm.central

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
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.pump.omnipod.common.keys.DashBooleanPreferenceKey
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds

/**
 * The scan and the bond of the Dash driver on Bluetooth version 2, against a central with no radio.
 *
 * The advertisements are from the AAPS log of 2026-12-08, with a Galaxy Z Flip5 on Android 17. [NEW_POD] is a real
 * Dash pod, firmware 4.10.0, before its activation: its pod id is `fffffffe`, "not activated". [PAIRED_POD] is a second
 * device that was in range in the same scan and advertised as a Dash pod that is paired already. Each id is the short
 * form of an advertised service id.
 */
class CentralBleDeviceManagerTest {

    private val logger = AAPSLoggerTest()
    private val preferences = mock<Preferences>()
    private val central = EmulatedBleCentral(logger)

    /** A device that only advertises. */
    private class Advertiser(address: String, private val ids: Array<String>) : EmulatedPeripheral {

        override val device = DeviceId(address)
        override val services = GattServices(emptyMap())
        override fun advertisement() = Advertisement(device, name = null, rssi = -60, serviceUuids = ids.map { BleUuid.of(it) }, manufacturerData = emptyMap(), serviceData = emptyMap())
        override suspend fun onConnect(link: PeripheralLink): Boolean = false
        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? = null
    }

    private fun inRange(address: String, ids: Array<String>) = central.add(Advertiser(address, ids))

    private fun manager(bonding: Boolean = false, androidVersion: Int = ANDROID_15): CentralBleDeviceManager {
        whenever(preferences.get(DashBooleanPreferenceKey.UseBonding)).thenReturn(bonding)
        return CentralBleDeviceManager(central, logger, preferences, scanDuration = 200.milliseconds, androidVersion = androidVersion)
    }

    private fun scan(podId: Long = PodScanner.POD_ID_NOT_ACTIVATED): String =
        manager().createPodScanner().scanForPod(PodScanner.SCAN_FOR_SERVICE_UUID, podId).address

    private fun bondState(address: String): BondState = runBlocking { central.bonding.bondState(DeviceId(address)).first() }

    @Test
    fun `a new pod is found and a paired pod in range is left out`() {
        inRange(PAIRED_ADDRESS, PAIRED_POD)
        inRange(NEW_ADDRESS, NEW_POD)

        assertThat(scan()).isEqualTo(NEW_ADDRESS)
    }

    @Test
    fun `a paired pod is found by its pod id`() {
        inRange(PAIRED_ADDRESS, PAIRED_POD)
        inRange(NEW_ADDRESS, NEW_POD)

        assertThat(scan(PAIRED_POD_ID)).isEqualTo(PAIRED_ADDRESS)
    }

    @Test
    fun `no pod is found when none has the wanted pod id`() {
        inRange(PAIRED_ADDRESS, PAIRED_POD)

        assertThat(assertThrows(ScanException::class.java) { scan() }).hasMessageThat().isEqualTo("Not found")
    }

    @Test
    fun `two new pods in range are too many`() {
        inRange(NEW_ADDRESS, NEW_POD)
        inRange(OTHER_ADDRESS, NEW_POD)

        val tooMany = assertThrows(ScanFailFoundTooManyException::class.java) { scan() }

        assertThat(tooMany.discoveredDevices.map { it.address }).containsExactly(NEW_ADDRESS, OTHER_ADDRESS)
    }

    @Test
    fun `an advertisement that is not of a Dash pod is left out`() {
        inRange(NEW_ADDRESS, NEW_POD.copyOfRange(0, 8))
        inRange(OTHER_ADDRESS, arrayOf("4024", "2470", "000b", "ffff", "fffe", "085a", "0442", "0022", "0975"))

        assertThrows(ScanException::class.java) { scan() }
    }

    @Test
    fun `a scan that cannot run is not reported as no pod found`() {
        inRange(NEW_ADDRESS, NEW_POD)
        central.setAdapterState(AdapterState.OFF)

        val failed = assertThrows(ScanException::class.java) { scan() }

        assertThat(failed).isNotInstanceOf(ScanFailFoundTooManyException::class.java)
        assertThat(failed).hasMessageThat().contains("could not run")
    }

    @Test
    fun `the pod is bonded when bonding is on and the phone has Android 15`() {
        inRange(NEW_ADDRESS, NEW_POD)

        assertThat(manager(bonding = true).ensureBondedIfRequired(NEW_ADDRESS)).isTrue()

        assertThat(bondState(NEW_ADDRESS)).isEqualTo(BondState.BONDED)
    }

    @Test
    fun `no bond is asked for when bonding is off or the phone is older`() {
        inRange(NEW_ADDRESS, NEW_POD)

        assertThat(manager(bonding = false).ensureBondedIfRequired(NEW_ADDRESS)).isTrue()
        assertThat(manager(bonding = true, androidVersion = ANDROID_15 - 1).ensureBondedIfRequired(NEW_ADDRESS)).isTrue()

        assertThat(bondState(NEW_ADDRESS)).isEqualTo(BondState.NONE)
    }

    @Test
    fun `a bond that does not come does not stop the connect`() {
        // No such device: the bond is refused.
        assertThat(manager(bonding = true).ensureBondedIfRequired(NEW_ADDRESS)).isTrue()
    }

    @Test
    fun `the bond is removed when bonding is on`() {
        inRange(NEW_ADDRESS, NEW_POD)
        manager(bonding = true).ensureBondedIfRequired(NEW_ADDRESS)

        manager(bonding = true).removeBond(NEW_ADDRESS)

        assertThat(bondState(NEW_ADDRESS)).isEqualTo(BondState.NONE)
    }

    /** The user turned bonding off while the pod was bonded. The bond of a pod that is gone has no use. */
    @Test
    fun `the bond is removed also when bonding was turned off after it was made`() {
        inRange(NEW_ADDRESS, NEW_POD)
        manager(bonding = true).ensureBondedIfRequired(NEW_ADDRESS)

        manager(bonding = false).removeBond(NEW_ADDRESS)

        assertThat(bondState(NEW_ADDRESS)).isEqualTo(BondState.NONE)
    }

    @Test
    fun `a pod with no bond has nothing to remove`() {
        inRange(NEW_ADDRESS, NEW_POD)

        manager(bonding = false).removeBond(NEW_ADDRESS)
        manager(bonding = true).removeBond(NEW_ADDRESS)

        assertThat(bondState(NEW_ADDRESS)).isEqualTo(BondState.NONE)
    }

    @Test
    fun `Bluetooth is there unless the phone has none`() {
        assertThat(manager().isBluetoothAvailable()).isTrue()
        central.setAdapterState(AdapterState.OFF)
        assertThat(manager().isBluetoothAvailable()).isTrue()
        central.setAdapterState(AdapterState.UNSUPPORTED)
        assertThat(manager().isBluetoothAvailable()).isFalse()
    }

    private companion object {

        val NEW_POD = arrayOf("4024", "2470", "000a", "ffff", "fffe", "085a", "0442", "0022", "0975")
        val PAIRED_POD = arrayOf("4024", "2470", "000a", "0000", "1091", "0899", "98d1", "0010", "cc1d")
        const val PAIRED_POD_ID = 0x1091L

        // Not the real addresses.
        const val NEW_ADDRESS = "AA:AA:AA:AA:AA:01"
        const val PAIRED_ADDRESS = "AA:AA:AA:AA:AA:02"
        const val OTHER_ADDRESS = "AA:AA:AA:AA:AA:03"

        const val ANDROID_15 = 35
    }
}
