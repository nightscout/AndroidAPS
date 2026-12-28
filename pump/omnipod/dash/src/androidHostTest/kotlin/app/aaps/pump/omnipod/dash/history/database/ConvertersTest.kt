package app.aaps.pump.omnipod.dash.history.database

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import com.google.common.truth.Truth.assertThat
import com.google.gson.GsonBuilder
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The text that the history database of Dash stores. The rows of the phones were written by Gson, so the converters
 * must read that text and write the same text. Gson is kept here as the reference.
 */
class ConvertersTest {

    private val converters = Converters()
    private val gson = GsonBuilder().create()

    @Test
    fun `basal values are written as Gson wrote them`() {
        val values = listOf(Profile.ProfileValue(0, 1.0), Profile.ProfileValue(3600, 0.55), Profile.ProfileValue(81_000, 0.05))

        assertThat(converters.fromBasalValues(values))
            .isEqualTo("""[{"timeAsSeconds":0,"value":1.0},{"timeAsSeconds":3600,"value":0.55},{"timeAsSeconds":81000,"value":0.05}]""")
    }

    @Test
    fun `basal values that Gson wrote are read`() {
        val text = """[{"timeAsSeconds":0,"value":1.0},{"timeAsSeconds":3600,"value":0.55}]"""

        assertThat(converters.toSegments(text)).containsExactly(Profile.ProfileValue(0, 1.0), Profile.ProfileValue(3600, 0.55)).inOrder()
    }

    @Test
    fun `the keys are read in any order`() {
        val text = """[{"value":0.75,"timeAsSeconds":1800}]"""

        assertThat(converters.toSegments(text)).containsExactly(Profile.ProfileValue(1800, 0.75))
    }

    @Test
    fun `no basal values are read as an empty list`() {
        assertThat(converters.toSegments(null)).isEmpty()
    }

    @Test
    fun `an empty list is an empty array`() {
        assertThat(converters.fromBasalValues(emptyList())).isEqualTo("[]")
        assertThat(converters.toSegments("[]")).isEmpty()
    }

    @Test
    fun `the text is the text of Gson for many values`() {
        val random = Random(5)
        repeat(500) {
            val values = List(random.nextInt(0, 25)) {
                Profile.ProfileValue(random.nextInt(0, 48) * 1800, random.nextInt(0, 3500) / 100.0 + random.nextDouble() / 1000)
            }

            val text = converters.fromBasalValues(values)

            assertThat(text).isEqualTo(gson.toJson(values))
            val read = converters.toSegments(text)
            assertThat(read.map { it.timeAsSeconds to it.value }).isEqualTo(values.map { it.timeAsSeconds to it.value })
        }
    }

    @Test
    fun `the names of the enums are stored`() {
        BolusType.entries.forEach { assertThat(converters.toBolusType(converters.fromBolusType(it))).isEqualTo(it) }
        InitialResult.entries.forEach { assertThat(converters.toInitialResult(converters.fromInitialResult(it))).isEqualTo(it) }
        ResolvedResult.entries.forEach { assertThat(converters.toResolvedResult(converters.fromResolvedResult(it))).isEqualTo(it) }
        OmnipodCommandType.entries.forEach { assertThat(converters.toOmnipodCommandType(converters.fromOmnipodCommandType(it))).isEqualTo(it) }
        assertThat(converters.fromBolusType(BolusType.SMB)).isEqualTo("SMB")
        assertThat(converters.toResolvedResult(null)).isNull()
        assertThat(converters.fromResolvedResult(null)).isNull()
    }
}
