package app.aaps.pump.omnipod.omnipod5.history.database

import app.aaps.core.interfaces.profile.Profile
import com.google.common.truth.Truth.assertThat
import com.google.gson.GsonBuilder
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** The basal segments against Gson, which wrote the rows on the phones. Gson is JVM only, so this runs on the JVM. */
class ConvertersGsonTest {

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
}
