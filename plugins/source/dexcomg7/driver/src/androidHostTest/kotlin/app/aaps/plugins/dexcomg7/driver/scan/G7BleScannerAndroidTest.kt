package app.aaps.plugins.dexcomg7.driver.scan

import android.bluetooth.le.ScanCallback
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
}
