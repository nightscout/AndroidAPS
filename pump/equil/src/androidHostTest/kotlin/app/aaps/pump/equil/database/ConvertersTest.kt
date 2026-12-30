package app.aaps.pump.equil.database

import app.aaps.core.interfaces.profile.Profile
import com.google.common.truth.Truth.assertThat
import com.google.gson.GsonBuilder
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The basal of a profile write was stored with Gson. The new converter must read those rows and write the same text,
 * so Gson stays here as the reference.
 */
class ConvertersTest {

    private val sut = Converters()
    private val gson = GsonBuilder().create()

    private fun gsonText(segments: List<Profile.ProfileValue>): String = gson.toJson(segments)
    private fun gsonRead(text: String): List<Profile.ProfileValue> = gson.fromJson(text, Array<Profile.ProfileValue>::class.java).toList()

    private fun basal(vararg values: Pair<Int, Double>) = values.map { Profile.ProfileValue(it.first, it.second) }

    @Test
    fun `a row that Gson wrote is read as Gson read it`() {
        val text = """[{"timeAsSeconds":0,"value":0.85},{"timeAsSeconds":21600,"value":1.0},{"timeAsSeconds":79200,"value":0.05}]"""
        val read = sut.toSegments(text)
        assertThat(read).containsExactlyElementsIn(gsonRead(text)).inOrder()
        assertThat(read.map { it.timeAsSeconds }).containsExactly(0, 21600, 79200).inOrder()
        assertThat(read.map { it.value }).containsExactly(0.85, 1.0, 0.05).inOrder()
    }

    @Test
    fun `a row from the database of a real phone is read and written back as it was`() {
        // Written by Gson in a profile write to a real Equil, 2026-12-12.
        val text = """[{"timeAsSeconds":0,"value":0.54},{"timeAsSeconds":21600,"value":1.08},{"timeAsSeconds":72000,"value":0.81}]"""
        val read = sut.toSegments(text)
        assertThat(read).isEqualTo(basal(0 to 0.54, 21600 to 1.08, 72000 to 0.81))
        assertThat(sut.fromBasalValues(read)).isEqualTo(text)
    }

    @Test
    fun `the text is the text that Gson wrote`() {
        val random = Random(42)
        val cases = listOf(
            emptyList(),
            basal(0 to 1.0),
            basal(0 to 0.0, 3600 to 0.05, 7200 to 0.1, 10800 to 0.15, 14400 to 25.0),
            basal(0 to 0.333, 1800 to 1.005, 86399 to 12.345)
        ) + List(200) { List(random.nextInt(1, 25)) { i -> Profile.ProfileValue(i * 3600, random.nextInt(0, 3500) / 100.0) } }
        cases.forEach { segments ->
            assertThat(sut.fromBasalValues(segments)).isEqualTo(gsonText(segments))
            assertThat(sut.toSegments(sut.fromBasalValues(segments))).containsExactlyElementsIn(segments).inOrder()
        }
    }

    @Test
    fun `no text is no basal`() {
        assertThat(sut.toSegments(null)).isEmpty()
        assertThat(sut.toSegments("[]")).isEmpty()
    }

    @Test
    fun `a field that is not in the text reads as 0 as with Gson`() {
        val text = """[{"value":1.5},{"timeAsSeconds":3600}]"""
        val read = sut.toSegments(text)
        val gsonRead = gsonRead(text)
        assertThat(read.map { it.timeAsSeconds }).isEqualTo(gsonRead.map { it.timeAsSeconds })
        assertThat(read.map { it.value }).isEqualTo(gsonRead.map { it.value })
    }
}
