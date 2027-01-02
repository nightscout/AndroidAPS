package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandCTS
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandRTS
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.pump.omnipod.common.bledriver.pod.util.PodAdvertisement
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The emulated pod as a device of Bluetooth version 2, [PodEmulatorPeripheral], behind an [EmulatedBleCentral]: what
 * a scan finds, what a connect gets, and that packets pass in both directions.
 */
class PodEmulatorPeripheralTest {

    private val logger = AAPSLoggerTest()
    private val config = mock<Config>()

    private class Pod(val central: EmulatedBleCentral, val peripheral: PodEmulatorPeripheral, val type: PodType) {

        val cmd = CharacteristicId(PodEmulatorPeripheral.SERVICE, BleUuid.of(BluetoothServiceUuids.COMMAND_CHARACTERISTIC_UUID))
        val data = CharacteristicId(PodEmulatorPeripheral.SERVICE, BleUuid.of(BluetoothServiceUuids.dataCharacteristicUuid(type)))

        /** The filter the driver scans with for a pod that is not paired yet. */
        val newPodFilter = if (type.isO5) o5Filter(BluetoothServiceUuids.O5_UNPAIRED_PDM_ID) else ScanFilter(services = listOf(BleUuid.of(PodScanner.SCAN_FOR_SERVICE_UUID)))

        fun o5Filter(controllerId: Long) = ScanFilter(services = BluetoothServiceUuids.o5AdvertisementUuidsForPdmId(controllerId).map { BleUuid.of(it) })

        suspend fun scan(filter: ScanFilter = newPodFilter): Advertisement? = withTimeoutOrNull(SHORT) { central.scan(filter).first() }

        suspend fun connect(): BleLink = (central.connect(peripheral.device) as BleResult.Ok).value
    }

    private fun pod(type: PodType = PodType.DASH, now: () -> Long = System::currentTimeMillis): Pod {
        val central = EmulatedBleCentral(logger)
        val emulator = if (type.isO5) PodEmulator(logger, now = now, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5) else PodEmulator(logger, now = now)
        lateinit var peripheral: PodEmulatorPeripheral
        peripheral = PodEmulatorPeripheral(emulator, logger, config, type) { old ->
            central.remove(old)
            central.add(peripheral)
        }
        central.add(peripheral)
        return Pod(central, peripheral, type)
    }

    @Test
    fun `a new Dash pod advertises as a real one`() = runBlocking {
        val pod = pod()

        val found = pod.scan()!!

        assertThat(found.device).isEqualTo(pod.peripheral.device)
        assertThat(found.serviceUuids).hasSize(9)
        val advertisement = PodAdvertisement.parse(found.serviceUuids, PodType.DASH)!!
        assertThat(advertisement.podId).isEqualTo(0xFFFFFFFEL)
        assertThat(advertisement.pairable).isTrue()
    }

    @Test
    fun `a new Omnipod 5 pod advertises as a real one`() = runBlocking {
        val pod = pod(PodType.OMNIPOD_5)

        val found = pod.scan()!!

        // The id a real pod advertised, see PodAdvertisementTest.
        assertThat(found.serviceUuids.map { it.value }).containsExactly("ce1f923d-c539-48ea-7300-0afffffffe00")
        assertThat(PodAdvertisement.parse(found.serviceUuids, PodType.OMNIPOD_5)!!.pairable).isTrue()
    }

    @Test
    fun `a paired Dash pod advertises its pod id`() = runBlocking {
        val pod = pod()
        pod.peripheral.emulator.paired(ByteArray(16), podId = 0x1091L, controllerId = 0x1092L)

        val advertisement = PodAdvertisement.parse(pod.scan()!!.serviceUuids, PodType.DASH)!!

        assertThat(advertisement.podId).isEqualTo(0x1091L)
        assertThat(advertisement.pairable).isFalse()
    }

    @Test
    fun `a scan for a new Omnipod 5 pod does not find a paired one`() = runBlocking {
        val pod = pod(PodType.OMNIPOD_5)
        pod.peripheral.emulator.paired(ByteArray(16), podId = 0x1093L, controllerId = 0x1092L)

        assertThat(pod.scan()).isNull()
        val paired = pod.scan(ScanFilter(services = listOf(BleUuid.of(BluetoothServiceUuids.o5AdvertisementUuidForPdmId(0x1092L)))))!!
        assertThat(PodAdvertisement.parse(paired.serviceUuids, PodType.OMNIPOD_5)!!.pdmId).isEqualTo(0x1092L)
    }

    @Test
    fun `an Omnipod 5 pod with a fault advertises that it wants attention`() = runBlocking {
        val pod = pod(PodType.OMNIPOD_5)

        pod.peripheral.emulator.state.alarmType = 0x14

        assertThat(pod.scan()!!.serviceUuids.single().value).isEqualTo("ce1f923d-c539-48ea-7300-0afffffffe02")
    }

    /** As a real one that was filled 12 hours before (pull request 204 of loopandlearn OmnipodKit). Its alert of slot 7 was active. */
    @Test
    fun `a new Omnipod 5 pod that waited too long for its activation advertises the normal status`() = runBlocking {
        val pod = pod(PodType.OMNIPOD_5)

        assertThat(pod.peripheral.emulator.waitTooLongWithActivation()).isTrue()

        assertThat(pod.peripheral.emulator.state.podStatus).isEqualTo(EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED)
        assertThat(pod.peripheral.emulator.state.activeAlerts).isEqualTo(0x80)
        assertThat(pod.scan()!!.serviceUuids.single().value).isEqualTo("ce1f923d-c539-48ea-7300-0afffffffe00")
    }

    /** As a real one with its expiration alert (public report in pull request 2545 of LoopKit Loop). */
    @Test
    fun `a paired Omnipod 5 pod with only an alert advertises the normal status`() = runBlocking {
        val pod = pod(PodType.OMNIPOD_5)
        pod.peripheral.emulator.paired(ByteArray(16), podId = 0x1093L, controllerId = 0x1092L)

        pod.peripheral.emulator.state.activeAlerts = 0x80

        assertThat(pod.scan(pod.o5Filter(0x1092L))!!.serviceUuids.single().value).isEqualTo("ce1f923d-c539-48ea-7300-0a0000109200")
    }

    /** As a real one: it stopped with no contact, and the next scan found it with status 2. */
    @Test
    fun `a paired Omnipod 5 pod advertises that it wants attention once its 80 hours are over`() = runBlocking {
        var clock = 1_700_000_000_000L
        val pod = pod(PodType.OMNIPOD_5, now = { clock })
        pod.peripheral.emulator.paired(ByteArray(16), podId = 0x1093L, controllerId = 0x1092L)
        pod.peripheral.emulator.state.podStatus = EmulatedPodState.STATUS_RUNNING_ABOVE_MIN_VOLUME
        pod.peripheral.emulator.state.activatedAt = clock

        clock += 80 * 3_600_000L - 1
        assertThat(pod.scan(pod.o5Filter(0x1092L))!!.serviceUuids.single().value).isEqualTo("ce1f923d-c539-48ea-7300-0a0000109200")
        clock += 1
        assertThat(pod.scan(pod.o5Filter(0x1092L))!!.serviceUuids.single().value).isEqualTo("ce1f923d-c539-48ea-7300-0a0000109202")
    }

    @Test
    fun `the characteristics are those of the real pods`() {
        val dash = pod()
        val omnipod5 = pod(PodType.OMNIPOD_5)
        val indicated = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.INDICATE)

        assertThat(dash.peripheral.services.characteristics).containsExactly(dash.cmd, indicated, dash.data, indicated)
        assertThat(omnipod5.peripheral.services.characteristics).containsExactly(
            omnipod5.cmd, indicated,
            omnipod5.data, setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY)
        )
        assertThat(dash.data).isNotEqualTo(omnipod5.data)
    }

    @Test
    fun `a pod out of range does not advertise and does not connect`() = runBlocking {
        val pod = pod()
        pod.peripheral.setOutOfRange(true)

        assertThat(pod.scan()).isNull()
        val connect = pod.central.connect(pod.peripheral.device, ConnectOptions(timeout = SHORT))
        assertThat((connect as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.TIMEOUT)

        pod.peripheral.setOutOfRange(false)
        assertThat(pod.scan()).isNotNull()
    }

    @Test
    fun `the pod answers a request to send with a clear to send`() = runBlocking {
        val pod = pod()
        val link = pod.connect()
        // As the driver: the hello packet, then the two subscriptions.
        assertThat(link.write(pod.cmd, BleCommandHello(DashBleManager.CONTROLLER_ID).data, WriteType.WITHOUT_RESPONSE)).isEqualTo(BleResult.Ok(Unit))
        assertThat(link.subscribe(pod.cmd)).isEqualTo(BleResult.Ok(Unit))
        assertThat(link.subscribe(pod.data)).isEqualTo(BleResult.Ok(Unit))

        assertThat(link.write(pod.cmd, BleCommandRTS.data, WriteType.WITHOUT_RESPONSE)).isEqualTo(BleResult.Ok(Unit))

        val answer = withTimeout(LONG) { link.incoming.first() }
        assertThat(answer.characteristic).isEqualTo(pod.cmd)
        assertThat(answer.data).isEqualTo(BleCommandCTS.data)
        assertThat(pod.peripheral.state().linkUp).isTrue()

        link.close()
        assertThat(pod.peripheral.state().linkUp).isFalse()
    }

    @Test
    fun `a broken link is lost for the phone`() = runBlocking {
        val pod = pod()
        val link = pod.connect()

        pod.peripheral.breakLink()

        val state = withTimeout(LONG) { link.state.first { it != LinkState.Up } }
        assertThat(state).isInstanceOf(LinkState.Lost::class.java)
        assertThat(link.write(pod.cmd, BleCommandRTS.data, WriteType.WITHOUT_RESPONSE)).isInstanceOf(BleResult.Failed::class.java)
        assertThat(pod.peripheral.state().linkUp).isFalse()
    }

    @Test
    fun `a new pod has a new address and the old pod is gone`() = runBlocking {
        val pod = pod()
        val old = pod.peripheral.device

        pod.peripheral.replaceWithNewPump()

        assertThat(pod.peripheral.device).isNotEqualTo(old)
        assertThat(pod.scan()!!.device).isEqualTo(pod.peripheral.device)
        assertThat(pod.central.connect(old, ConnectOptions(timeout = SHORT))).isInstanceOf(BleResult.Failed::class.java)
        pod.connect().close()
    }

    @Test
    fun `after a deactivation a scan finds a new pod and the old one is gone`() = runBlocking {
        for (type in listOf(PodType.DASH, PodType.OMNIPOD_5)) {
            val pod = pod(type)
            val old = pod.peripheral.device
            val oldLink = pod.connect()
            pod.peripheral.emulator.paired(ByteArray(16), podId = 0x1093L, controllerId = 0x1092L)
            pod.peripheral.emulator.state.podStatus = EmulatedPodState.STATUS_DEACTIVATED
            // Nothing changes before the scan.
            assertThat(pod.peripheral.device).isEqualTo(old)
            assertThat(oldLink.state.value).isEqualTo(LinkState.Up)

            val found = pod.scan()!!

            assertThat(found.device).isNotEqualTo(old)
            assertThat(found.device).isEqualTo(pod.peripheral.device)
            assertThat(PodAdvertisement.parse(found.serviceUuids, type)!!.pairable).isTrue()
            assertThat(withTimeout(LONG) { oldLink.state.first { it != LinkState.Up } }).isInstanceOf(LinkState.Lost::class.java)
            assertThat(pod.central.connect(old, ConnectOptions(timeout = SHORT))).isInstanceOf(BleResult.Failed::class.java)
            pod.connect().close()
            // The next scan finds the same new pod.
            assertThat(pod.scan()!!.device).isEqualTo(found.device)
        }
    }

    @Test
    fun `a deactivated pod does not answer a connect`() = runBlocking {
        val pod = pod()
        val old = pod.peripheral.device
        pod.peripheral.emulator.state.podStatus = EmulatedPodState.STATUS_DEACTIVATED

        val connect = pod.central.connect(old, ConnectOptions(timeout = SHORT))

        assertThat((connect as BleResult.Failed).failure.kind).isEqualTo(BleFailure.Kind.TIMEOUT)
        assertThat(pod.peripheral.device).isEqualTo(old)
    }

    @Test
    fun `out of range there is no new pod after a deactivation`() = runBlocking {
        val pod = pod()
        val old = pod.peripheral.device
        pod.peripheral.emulator.state.podStatus = EmulatedPodState.STATUS_DEACTIVATED
        pod.peripheral.setOutOfRange(true)

        assertThat(pod.scan()).isNull()
        assertThat(pod.peripheral.device).isEqualTo(old)

        pod.peripheral.setOutOfRange(false)
        assertThat(pod.scan()!!.device).isNotEqualTo(old)
    }

    private companion object {

        val SHORT = 300.milliseconds
        val LONG = 10.seconds
    }
}
