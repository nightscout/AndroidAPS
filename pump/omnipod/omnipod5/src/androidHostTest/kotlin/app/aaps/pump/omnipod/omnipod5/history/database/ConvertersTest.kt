package app.aaps.pump.omnipod.omnipod5.history.database

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import com.google.common.truth.Truth.assertThat
import com.google.gson.GsonBuilder
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ConvertersTest {

    private val converters = Converters()

    /** The rows on the phones were written by Gson. It stays here as the reference of the text. */
    private val gson = GsonBuilder().create()

    @Test
    fun `the basal segments are written and read as Gson did`() {
        val random = Random(7)
        repeat(300) {
            val values = List(random.nextInt(0, 25)) {
                Profile.ProfileValue(random.nextInt(0, 48) * 1800, random.nextInt(0, 3500) / 100.0 + random.nextDouble() / 1000)
            }

            val text = converters.fromSegments(values)

            assertThat(text).isEqualTo(gson.toJson(values))
            assertThat(converters.toSegments(gson.toJson(values)).map { it.timeAsSeconds to it.value })
                .isEqualTo(values.map { it.timeAsSeconds to it.value })
        }
        assertThat(converters.toSegments(null)).isEmpty()
    }

    @Test
    fun `old basal drift history reads as a shared basal correction`() {
        assertThat(converters.toBolusType("BASAL_DRIFT_COMPENSATION")).isEqualTo(BolusType.BASAL_CORRECTION)
        assertThat(converters.toBolusType("BASAL_CORRECTION")).isEqualTo(BolusType.BASAL_CORRECTION)
    }

    @Test
    fun `basal corrections keep the old stored name`() {
        assertThat(converters.fromBolusType(BolusType.BASAL_CORRECTION)).isEqualTo("BASAL_DRIFT_COMPENSATION")
    }

    @Test
    fun `every shared bolus type round trips`() {
        BolusType.entries.forEach { type ->
            assertThat(converters.toBolusType(converters.fromBolusType(type))).isEqualTo(type)
            if (type != BolusType.BASAL_CORRECTION) {
                assertThat(converters.fromBolusType(type)).isEqualTo(type.name)
            }
        }
    }

    @Test
    fun `null bolus types stay null`() {
        assertThat(converters.toBolusType(null)).isNull()
        assertThat(converters.fromBolusType(null)).isNull()
    }

    @Test
    fun `unknown bolus types are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { converters.toBolusType("UNKNOWN") }
    }

    @Test
    fun `shared result states keep their stored names`() {
        InitialResult.entries.forEach { result ->
            assertThat(converters.fromInitialResult(result)).isEqualTo(result.name)
            assertThat(converters.toInitialResult(result.name)).isEqualTo(result)
        }
        ResolvedResult.entries.forEach { result ->
            assertThat(converters.fromResolvedResult(result)).isEqualTo(result.name)
            assertThat(converters.toResolvedResult(result.name)).isEqualTo(result)
        }
        assertThat(converters.toResolvedResult(null)).isNull()
        assertThat(converters.fromResolvedResult(null)).isNull()
    }
}
