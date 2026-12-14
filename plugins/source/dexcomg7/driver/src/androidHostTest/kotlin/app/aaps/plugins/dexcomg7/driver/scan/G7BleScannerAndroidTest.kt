package app.aaps.plugins.dexcomg7.driver.scan

import android.bluetooth.le.ScanCallback
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7BleScannerAndroidTest {

    @Test
    fun `nameMatches accepts DX02 and DXCM only and never the DX01 Stelo`() {
        assertThat(G7BleScannerAndroid.nameMatches("DXCM12")).isTrue()
        assertThat(G7BleScannerAndroid.nameMatches("DX02aS")).isTrue()
        assertThat(G7BleScannerAndroid.nameMatches("DX01xx")).isFalse()
        assertThat(G7BleScannerAndroid.nameMatches("DexcomONE")).isFalse()
        assertThat(G7BleScannerAndroid.nameMatches("Dexcom65")).isFalse()
    }

    @Test
    fun `one silent scan window is not enough to back off`() {
        val state = G7BleScannerAndroid.nextSilentScanState(previousSilentScans = 0, heardAnything = false)

        assertThat(state.silentScans).isEqualTo(1)
        assertThat(state.backOff).isFalse()
    }

    @Test
    fun `two silent windows in a row trigger the cool-down and restart the counter`() {
        val first = G7BleScannerAndroid.nextSilentScanState(previousSilentScans = 0, heardAnything = false)
        val second = G7BleScannerAndroid.nextSilentScanState(first.silentScans, heardAnything = false)

        assertThat(second.backOff).isTrue()
        assertThat(second.silentScans).isEqualTo(0)
    }

    @Test
    fun `a still blind scanner backs off again after the next pair of silent windows`() {
        // The back-off must be repeatable, not a one-shot: a sensor out of range for hours keeps the
        // app scanning less until it answers again.
        var silent = 0
        val backOffs = (1..4).count {
            val state = G7BleScannerAndroid.nextSilentScanState(silent, heardAnything = false)
            silent = state.silentScans
            state.backOff
        }

        assertThat(backOffs).isEqualTo(2)
    }

    @Test
    fun `hearing any advertisement clears the silent counter`() {
        val state = G7BleScannerAndroid.nextSilentScanState(previousSilentScans = 1, heardAnything = true)

        assertThat(state.silentScans).isEqualTo(0)
        assertThat(state.backOff).isFalse()
    }

    @Test
    fun `filtered silence does not itself request a probe until five windows`() {
        assertThat(G7BleScannerAndroid.shouldRunUnfilteredThrottleProbe(0)).isFalse()
        assertThat(G7BleScannerAndroid.shouldRunUnfilteredThrottleProbe(2)).isFalse()
        assertThat(G7BleScannerAndroid.shouldRunUnfilteredThrottleProbe(4)).isFalse()
        assertThat(G7BleScannerAndroid.shouldRunUnfilteredThrottleProbe(5)).isTrue()
        assertThat(G7BleScannerAndroid.shouldRunUnfilteredThrottleProbe(10)).isTrue()
    }

    @Test
    fun `scan-failed back-off is the OS refusal codes only`() {
        assertThat(
            G7BleScannerAndroid.shouldBackOffOnScanFailed(
                ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED,
            ),
        ).isTrue()
        assertThat(
            G7BleScannerAndroid.shouldBackOffOnScanFailed(
                ScanCallback.SCAN_FAILED_ALREADY_STARTED,
            ),
        ).isFalse()
    }

    @Test
    fun `nameMatches rejects unrelated names`() {
        assertThat(G7BleScannerAndroid.nameMatches(null)).isFalse()
        assertThat(G7BleScannerAndroid.nameMatches("")).isFalse()
        assertThat(G7BleScannerAndroid.nameMatches("Eversense365")).isFalse()
        assertThat(G7BleScannerAndroid.nameMatches("Galaxy Watch")).isFalse()
    }

    @Test
    fun `target address is normalized for hardware scan filter`() {
        assertThat(
            G7BleScannerAndroid.normalizeTargetAddress("da:3b:12:0d:5b:b7"),
        ).isEqualTo("DA:3B:12:0D:5B:B7")
    }

    @Test
    fun `FEBC neighbours count as G7 family unless they carry a G6 marketing name`() {
        // G7 / ONE+ frequently advertise without a local name.
        assertThat(G7BleScannerAndroid.isG7FamilyAdvertisement(null)).isTrue()
        assertThat(G7BleScannerAndroid.isG7FamilyAdvertisement("DX021H")).isTrue()
        assertThat(G7BleScannerAndroid.isG7FamilyAdvertisement("DXCM99")).isTrue()
        assertThat(G7BleScannerAndroid.isG7FamilyAdvertisement("Dexcom65")).isFalse()
        assertThat(G7BleScannerAndroid.isG7FamilyAdvertisement("Galaxy Watch")).isFalse()
    }

    @Test
    fun `wait result exposes the strongest foreign transmitter for the stale-MAC diagnostic`() {
        val weak = G7ScanResult(address = "AA:BB:CC:DD:EE:01", name = "DX021H", rssi = -88)
        val strong = G7ScanResult(address = "AA:BB:CC:DD:B8:92", name = "DX021H", rssi = -51)

        val result = G7AdvWaitResult(target = null, foreign = listOf(weak, strong))

        assertThat(result.strongestForeign()).isEqualTo(strong)
        assertThat(G7AdvWaitResult().strongestForeign()).isNull()
    }

    // ------------ autoSelectSingle(): what the screen may decide on its own ------------

    @Test
    fun `nothing heard is nothing to connect to`() {
        assertThat(G7BleScannerAndroid.autoSelectSingle(emptyList())).isNull()
    }

    @Test
    fun `one sensor in range may be selected for the user`() {
        val only = G7ScanResult(address = "AA:BB:CC:DD:EE:01", name = "DX021H", rssi = -60)

        assertThat(G7BleScannerAndroid.autoSelectSingle(listOf(only))).isEqualTo(only)
    }

    @Test
    fun `two sensors in range are a question for the user, not a score`() {
        // The 4-digit code is not in the advertisement, so nothing here can tell them apart.
        val near = G7ScanResult(address = "AA:BB:CC:DD:EE:01", name = "DX021H", rssi = -45)
        val far = G7ScanResult(address = "AA:BB:CC:DD:EE:02", name = "DX02aS", rssi = -85)

        assertThat(G7BleScannerAndroid.autoSelectSingle(listOf(near, far))).isNull()
    }

    @Test
    fun `the sensor being replaced is not picked again when another one answers`() {
        // Old sensor still on the arm and loud, new sensor just applied and quiet. Selecting the
        // loud one would connect the user back to the sensor they are replacing.
        val storedSensor = G7ScanResult(address = "AA:BB:CC:DD:EE:FF", name = "DX02aS", rssi = -45)
        val newSensor = G7ScanResult(address = "11:22:33:44:55:66", name = "DX021H", rssi = -80)

        assertThat(G7BleScannerAndroid.autoSelectSingle(listOf(storedSensor, newSensor))).isNull()
    }

    // ------------ autoSelect(): the code on screen decides whether anything is sticky ------------

    @Test
    fun `a new code selects nothing while two sensors answer`() {
        // scanHintFor drops the stored MAC when the code is another sensor's, so nothing is sticky.
        val hintForNewSensor = G7StoredSession(identity = G7SensorIdentity(pin = "5678"))
        val first = G7ScanResult(address = STORED_MAC, name = "DX02aS", rssi = -45)
        val second = G7ScanResult(address = "11:22:33:44:55:66", name = "DX021H", rssi = -80)

        assertThat(G7BleScannerAndroid.autoSelect(listOf(first, second), hintForNewSensor)).isNull()
    }

    @Test
    fun `a new code still takes the single sensor that answers`() {
        val hintForNewSensor = G7StoredSession(identity = G7SensorIdentity(pin = "5678"))
        val only = G7ScanResult(address = "11:22:33:44:55:66", name = "DX021H", rssi = -70)

        assertThat(G7BleScannerAndroid.autoSelect(listOf(only), hintForNewSensor)).isEqualTo(only)
    }

    @Test
    fun `the stored sensor stays selected while its own code is on screen`() {
        // A reconnect: the user is not choosing a sensor, so it is theirs even among several, and
        // even before the scan has heard it.
        val reconnect = storedSession()
        val neighbour = G7ScanResult(address = "11:22:33:44:55:66", name = "DX021H", rssi = -50)

        val beforeAnyScan = G7BleScannerAndroid.autoSelect(emptyList(), reconnect)!!
        assertThat(beforeAnyScan.address).isEqualTo(STORED_MAC)
        assertThat(beforeAnyScan.name).isEqualTo("DX02aS")

        val amongOthers = G7BleScannerAndroid.autoSelect(listOf(neighbour), reconnect)!!
        assertThat(amongOthers.address).isEqualTo(STORED_MAC)
    }

    @Test
    fun `a live sighting of the stored sensor wins over the stored one`() {
        // The live hit carries the fresh ADV the driver connects in-window with.
        val live = G7ScanResult(address = STORED_MAC, name = "DX02aS", rssi = -62)
        val neighbour = G7ScanResult(address = "11:22:33:44:55:66", name = "DX021H", rssi = -50)

        val picked = G7BleScannerAndroid.autoSelect(listOf(neighbour, live), storedSession())

        assertThat(picked).isSameInstanceAs(live)
    }

    private fun storedSession() = G7StoredSession(
        identity = G7SensorIdentity(pin = "1234"),
        lastMac = STORED_MAC,
        lastDeviceName = "DX02aS",
    )

    private companion object {

        const val STORED_MAC = "AA:BB:CC:DD:EE:FF"
    }
}
