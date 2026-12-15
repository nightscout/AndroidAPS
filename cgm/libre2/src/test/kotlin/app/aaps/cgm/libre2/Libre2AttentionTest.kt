package app.aaps.cgm.libre2

import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.readsSensorItself
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class Libre2AttentionTest {

    private fun sensor(address: String? = "E0:00:00:00:01:00", state: Int = 3) =
        Libre2Sensor(uid = byteArrayOf(1), info = ByteArray(6), generation = 1, serial = "A", address = address, sensorState = state)

    @Test
    fun noSensorIsNotPaired() {
        assertThat(libre2Attention(emptyList())).isEqualTo(CgmAttention.NOT_PAIRED)
    }

    @Test
    fun aStreamingSensorNeedsNothing() {
        assertThat(libre2Attention(listOf(sensor()))).isNull()
        // Also in warm-up.
        assertThat(libre2Attention(listOf(sensor(state = 2)))).isNull()
    }

    /** A lost pairing clears the address: only a scan brings the readings back. */
    @Test
    fun aLostPairingIsNotPaired() {
        assertThat(libre2Attention(listOf(sensor(address = null)))).isEqualTo(CgmAttention.NOT_PAIRED)
    }

    @Test
    fun anEndedOrFailedSensorIsNotPaired() {
        assertThat(libre2Attention(listOf(sensor(state = 5)))).isEqualTo(CgmAttention.NOT_PAIRED)
        assertThat(libre2Attention(listOf(sensor(state = 6)))).isEqualTo(CgmAttention.NOT_PAIRED)
        assertThat(libre2Attention(listOf(sensor(state = 6), sensor()))).isNull()
    }

    /** AAPS reads a Libre 2 itself, so the core has urgent low for it (`_docs/ALARMS.md`, decision 20). */
    @Test
    fun theLibre2ReadsTheSensorItself() {
        val plugin = Libre2SourcePlugin(mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock())
        val activePlugin: ActivePlugin = mock()
        whenever(activePlugin.activeBgSource).thenReturn(plugin)
        assertThat(activePlugin.readsSensorItself()).isTrue()
    }
}
