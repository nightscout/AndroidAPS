package app.aaps.pump.omnipod.common.bledriver.comm.legacy.scan

import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Which scan results the Dash scan takes as the pod it looks for, on mocked Android scan classes.
 *
 * The pod emulator takes the place of the scanner, so without this test the code would run for the first time on a
 * real pod.
 *
 * The advertisements are from the AAPS log of 2026-12-08 (`ScanCollector.onScanResult` logs each scan result), with a
 * Galaxy Z Flip5 on Android 17. [NEW_POD] is a real Dash pod, firmware 4.10.0, before its activation: its pod id is
 * `fffffffe`, "not activated". [PAIRED_POD] is a second device that was in range in the same scan and advertised as a
 * Dash pod that is paired already. Each id is the short form of an advertised service id, as `4024` for
 * `00004024-0000-1000-8000-00805f9b34fb`.
 */
class ScanCollectorTest {

    private fun ids(vararg short: String): List<ParcelUuid> = short.map { id ->
        mock<ParcelUuid>().also { whenever(it.toString()).thenReturn("0000$id-0000-1000-8000-00805f9b34fb") }
    }

    private fun scanResult(address: String, serviceIds: List<ParcelUuid>): ScanResult {
        val device = mock<BluetoothDevice>()
        whenever(device.address).thenReturn(address)
        val record = mock<ScanRecord>()
        whenever(record.serviceUuids).thenReturn(serviceIds)
        val result = mock<ScanResult>()
        whenever(result.device).thenReturn(device)
        whenever(result.scanRecord).thenReturn(record)
        return result
    }

    private fun found(wantedPodId: Long, vararg results: ScanResult): List<String> {
        val collector = ScanCollector(AAPSLoggerTest(), wantedPodId)
        results.forEach { collector.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
        return collector.collect().map { it.address }
    }

    @Test
    fun `a new pod is found and a paired pod in range is left out`() {
        // The real scan: three results of the paired device, then five of the new pod.
        val results = List(3) { scanResult(PAIRED_ADDRESS, ids(*PAIRED_POD)) } + List(5) { scanResult(NEW_ADDRESS, ids(*NEW_POD)) }

        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, *results.toTypedArray())).containsExactly(NEW_ADDRESS)
    }

    @Test
    fun `a paired pod is found by its pod id`() {
        val results = arrayOf(scanResult(PAIRED_ADDRESS, ids(*PAIRED_POD)), scanResult(NEW_ADDRESS, ids(*NEW_POD)))

        assertThat(found(PAIRED_POD_ID, *results)).containsExactly(PAIRED_ADDRESS)
    }

    @Test
    fun `no pod is found when none has the wanted pod id`() {
        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, scanResult(PAIRED_ADDRESS, ids(*PAIRED_POD)))).isEmpty()
    }

    @Test
    fun `two new pods in range are both found`() {
        val results = arrayOf(scanResult(NEW_ADDRESS, ids(*NEW_POD)), scanResult(OTHER_ADDRESS, ids(*NEW_POD)))

        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, *results)).containsExactly(NEW_ADDRESS, OTHER_ADDRESS)
    }

    @Test
    fun `an advertisement with eight ids is not a pod`() {
        val eightIds = ids(*NEW_POD.copyOfRange(0, 8))

        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, scanResult(NEW_ADDRESS, eightIds))).isEmpty()
    }

    @Test
    fun `an advertisement whose first id is not 4024 is not a pod`() {
        val wrongFirst = ids("4025", *NEW_POD.copyOfRange(1, 9))

        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, scanResult(NEW_ADDRESS, wrongFirst))).isEmpty()
    }

    @Test
    fun `an advertisement whose third id is not 000a is not a pod`() {
        val wrongThird = ids(NEW_POD[0], NEW_POD[1], "000b", *NEW_POD.copyOfRange(3, 9))

        assertThat(found(PodScanner.POD_ID_NOT_ACTIVATED, scanResult(NEW_ADDRESS, wrongThird))).isEmpty()
    }

    private companion object {

        val NEW_POD = arrayOf("4024", "2470", "000a", "ffff", "fffe", "085a", "0442", "0022", "0975")
        val PAIRED_POD = arrayOf("4024", "2470", "000a", "0000", "1091", "0899", "98d1", "0010", "cc1d")
        const val PAIRED_POD_ID = 0x1091L

        // Not the real addresses.
        const val NEW_ADDRESS = "AA:AA:AA:AA:AA:01"
        const val PAIRED_ADDRESS = "AA:AA:AA:AA:AA:02"
        const val OTHER_ADDRESS = "AA:AA:AA:AA:AA:03"
    }
}
