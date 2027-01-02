package app.aaps.pump.tandem.common.util

import app.aaps.pump.tandem.common.util.PumpIdRounds.Kind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PumpIdRoundsTest {

    private val serial = "1234567"

    /** Stored state, as the preference would hold it. */
    private var stored = ""

    private fun newRounds() = PumpIdRounds(load = { stored }, save = { stored = it })

    // fullId: the rule

    @Test
    fun `with no last id the id is in round 0`() {
        assertThat(PumpIdRounds.fullId(null, 13404)).isEqualTo(13404)
    }

    @Test
    fun `a newer id in the same round`() {
        assertThat(PumpIdRounds.fullId(13404, 13405)).isEqualTo(13405)
    }

    @Test
    fun `the same id gives the same full id`() {
        assertThat(PumpIdRounds.fullId(13404, 13404)).isEqualTo(13404)
    }

    @Test
    fun `an id after 65535 goes into the next round`() {
        assertThat(PumpIdRounds.fullId(65534, 3)).isEqualTo(65536 + 3)
        assertThat(PumpIdRounds.fullId(65535, 0)).isEqualTo(65536)
    }

    @Test
    fun `an older id stays in its round`() {
        assertThat(PumpIdRounds.fullId(13404, 13403)).isEqualTo(13403)
    }

    @Test
    fun `an id from before 65535 stays in the round before`() {
        // last full id 65540 is raw id 4 in round 1; raw id 65534 is 6 ids before it
        assertThat(PumpIdRounds.fullId(65540, 65534)).isEqualTo(65534)
    }

    @Test
    fun `a long time away still goes forward`() {
        assertThat(PumpIdRounds.fullId(60000, 10000)).isEqualTo(65536 + 10000)
    }

    @Test
    fun `the border between forward and back`() {
        assertThat(PumpIdRounds.fullId(0, 32767)).isEqualTo(32767)
        assertThat(PumpIdRounds.fullId(0, 32768)).isEqualTo(-32768)
    }

    @Test
    fun `a later round works the same`() {
        val round3 = 3 * 65536L
        assertThat(PumpIdRounds.fullId(round3 + 65535, 2)).isEqualTo(4 * 65536L + 2)
        assertThat(PumpIdRounds.fullId(round3 + 5, 65530)).isEqualTo(round3 - 6)
    }

    @Test
    fun `an id outside 16 bits is refused`() {
        assertThrows<IllegalArgumentException> { PumpIdRounds.fullId(0, 65536) }
        assertThrows<IllegalArgumentException> { PumpIdRounds.fullId(0, -1) }
    }

    // toFullId: the stored state

    @Test
    fun `ids before the fix keep their value`() {
        val rounds = newRounds()
        assertThat(rounds.toFullId(serial, Kind.TBR, 13404)).isEqualTo(13404)
        assertThat(rounds.toFullId(serial, Kind.BOLUS, 812)).isEqualTo(812)
    }

    @Test
    fun `TBR ids go into the next round after 65535`() {
        val rounds = newRounds()
        assertThat(rounds.toFullId(serial, Kind.TBR, 65534)).isEqualTo(65534)
        assertThat(rounds.toFullId(serial, Kind.TBR, 65535)).isEqualTo(65535)
        assertThat(rounds.toFullId(serial, Kind.TBR, 0)).isEqualTo(65536)
        assertThat(rounds.toFullId(serial, Kind.TBR, 1)).isEqualTo(65537)
    }

    @Test
    fun `a history record older than the last id does not move it back`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 13404)       // the driver starts TBR 13404
        assertThat(rounds.toFullId(serial, Kind.TBR, 13403)).isEqualTo(13403)  // history brings the one before
        assertThat(rounds.toFullId(serial, Kind.TBR, 13405)).isEqualTo(13405)  // the next start
    }

    @Test
    fun `the driver and the history give the same id after a turn`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 65535)
        val driverId = rounds.toFullId(serial, Kind.TBR, 2)      // the driver starts TBR 2, next round
        val historyId = rounds.toFullId(serial, Kind.TBR, 2)     // later the history brings TBR 2
        assertThat(driverId).isEqualTo(65538)
        assertThat(historyId).isEqualTo(driverId)
    }

    @Test
    fun `a running TBR read again after a turn stays in its round`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 65534)
        rounds.toFullId(serial, Kind.TBR, 3)                     // history moves the last id into round 1
        assertThat(rounds.toFullId(serial, Kind.TBR, 65534)).isEqualTo(65534)  // the TBR read again
        assertThat(rounds.toFullId(serial, Kind.TBR, 4)).isEqualTo(65540)      // the next one is still in round 1
    }

    @Test
    fun `a quick bolus on the pump moves the last id forward`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.BOLUS, 100)                 // bolus of the driver
        assertThat(rounds.toFullId(serial, Kind.BOLUS, 102)).isEqualTo(102)    // history: two boluses on the pump
        assertThat(rounds.toFullId(serial, Kind.BOLUS, 101)).isEqualTo(101)
        assertThat(rounds.toFullId(serial, Kind.BOLUS, 103)).isEqualTo(103)    // the next of the driver
    }

    @Test
    fun `TBR and bolus have separate rounds`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 65535)
        rounds.toFullId(serial, Kind.TBR, 0)                     // TBR goes into round 1
        assertThat(rounds.toFullId(serial, Kind.BOLUS, 500)).isEqualTo(500)    // bolus is still in round 0
    }

    @Test
    fun `two pumps have separate rounds`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 65535)
        rounds.toFullId(serial, Kind.TBR, 0)
        assertThat(rounds.toFullId("7654321", Kind.TBR, 0)).isEqualTo(0)
        assertThat(rounds.toFullId(serial, Kind.TBR, 1)).isEqualTo(65537)
    }

    @Test
    fun `the rounds are kept after a restart`() {
        newRounds().apply {
            toFullId(serial, Kind.TBR, 65535)
            toFullId(serial, Kind.TBR, 5)
        }
        val afterRestart = newRounds()
        assertThat(afterRestart.toFullId(serial, Kind.TBR, 6)).isEqualTo(65542)
    }

    @Test
    fun `an older id does not store anything`() {
        val rounds = newRounds()
        rounds.toFullId(serial, Kind.TBR, 13404)
        val before = stored
        rounds.toFullId(serial, Kind.TBR, 13400)
        assertThat(stored).isEqualTo(before)
    }

    @Test
    fun `a state that cannot be read starts again at round 0 and is reported`() {
        stored = "not json"
        var error: Exception? = null
        val rounds = PumpIdRounds(load = { stored }, save = { stored = it }, onReadError = { error = it })
        assertThat(rounds.toFullId(serial, Kind.TBR, 7)).isEqualTo(7)
        assertThat(error).isNotNull()
    }
}
