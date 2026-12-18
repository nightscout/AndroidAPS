package app.aaps.pump.omnipod.common.bledriver.pod.definition

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import java.util.Calendar

/**
 * [BasalProgram] - dosing-schedule encode/query logic. [rateAt] reads the local default
 * timezone via `Calendar.getInstance()`, so test timestamps are built the same way (rather
 * than hardcoded epoch millis) to stay timezone-independent - see this codebase's own
 * O5PodStateManagerExtensionsTest doc comment for the same caution about a previous flaky
 * test caused by exactly this pattern.
 */
class BasalProgramTest {

    private fun millisAt(hour: Int, minute: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, 0)
        return calendar.timeInMillis
    }

    @Test
    fun `rateAt returns the rate of the segment covering that half-hour slot`() {
        val program = BasalProgram(
            listOf(
                BasalProgram.Segment(0, 24, 100),
                BasalProgram.Segment(24, 48, 150)
            )
        )

        assertThat(program.rateAt(millisAt(10, 15), null)).isEqualTo(1.0)
        assertThat(program.rateAt(millisAt(14, 45), null)).isEqualTo(1.5)
    }

    @Test
    fun `rateAt treats startSlotIndex as inclusive and endSlotIndex as exclusive`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(20, 22, 200)))

        assertThat(program.rateAt(millisAt(10, 0), null)).isEqualTo(2.0)
        assertThat(program.rateAt(millisAt(10, 29), null)).isEqualTo(2.0)
        assertThat(program.rateAt(millisAt(11, 0), null)).isEqualTo(0.0)
    }

    @Test
    fun `rateAt returns zero when no segment covers the slot`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 10, 100)))

        assertThat(program.rateAt(millisAt(23, 0), null)).isEqualTo(0.0)
    }

    @Test
    fun `hasZeroUnitSegments is true only when some segment has a zero rate`() {
        val withZero = BasalProgram(listOf(BasalProgram.Segment(0, 24, 0), BasalProgram.Segment(24, 48, 100)))
        val withoutZero = BasalProgram(listOf(BasalProgram.Segment(0, 48, 50)))

        assertThat(withZero.hasZeroUnitSegments()).isTrue()
        assertThat(withoutZero.hasZeroUnitSegments()).isFalse()
    }

    @Test
    fun `addSegment appends to the segment list`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 24, 100)))

        program.addSegment(BasalProgram.Segment(24, 48, 200))

        assertThat(program.segments).hasSize(2)
        assertThat(program.segments[1].basalRateInHundredthUnitsPerHour).isEqualTo(200)
    }

    @Test
    fun `segments cannot be changed from the outside`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 24, 100)))

        @Suppress("UNCHECKED_CAST")
        runCatching { (program.segments as MutableList<BasalProgram.Segment>).add(BasalProgram.Segment(24, 48, 200)) }

        assertThat(program.segments).hasSize(1)
    }

    @Test
    fun `Segment getPulsesPerHour converts hundredth-units-per-hour to pulses using the 0-05U pulse size`() {
        val segment = BasalProgram.Segment(0, 48, 100)

        assertThat(segment.getPulsesPerHour()).isEqualTo(20.toShort())
    }

    @Test
    fun `Segment getNumberOfSlots is the half-open slot range width`() {
        val segment = BasalProgram.Segment(10, 34, 100)

        assertThat(segment.getNumberOfSlots()).isEqualTo(24.toShort())
    }

    @Test
    fun `Segment equals and hashCode are structural`() {
        val a = BasalProgram.Segment(0, 24, 100)
        val b = BasalProgram.Segment(0, 24, 100)
        val different = BasalProgram.Segment(0, 24, 150)

        assertThat(a).isEqualTo(b)
        assertThat(a.hashCode()).isEqualTo(b.hashCode())
        assertThat(a).isNotEqualTo(different)
    }

    /**
     * Pins the actual JSON key this class reads/writes, not just that some key round-trips:
     * Gson serializes by field name (or `@SerializedName`) and this class's backing field has
     * already been renamed once without keeping the annotation in sync, which silently
     * dropped a saved basal program for any user who upgraded across that change (the renamed
     * field never matched their on-disk "segments" key, so it quietly came back empty).
     */
    @Test
    fun `segments round-trips through Gson under the "segments" JSON key, surviving a field rename`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))

        val json = Gson().toJson(program)
        val restoredFromOwnJson = Gson().fromJson(json, BasalProgram::class.java)
        val restoredFromOldFormat = Gson().fromJson("""{"segments":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]}""", BasalProgram::class.java)

        assertThat(json).contains("\"segments\"")
        assertThat(restoredFromOwnJson.segments).isEqualTo(program.segments)
        assertThat(restoredFromOldFormat.segments).isEqualTo(program.segments)
    }

    @Test
    fun `segments self-heals instead of crashing when Gson deserialization bypasses the constructor`() {
        val deserialized = Gson().fromJson("{}", BasalProgram::class.java)

        assertThat(deserialized.segments).isEmpty()
        assertThat(deserialized.rateAt(millisAt(10, 0), null)).isEqualTo(0.0)
    }

    @Test
    fun `the segments are saved under their key and read from the old name too`() {
        val program = BasalProgram(listOf(BasalProgram.Segment(0, 20, 105), BasalProgram.Segment(20, 48, 80)))

        val json = Json.encodeToString(BasalProgram.serializer(), program)

        assertThat(json).isEqualTo(
            """{"segments":[{"startSlotIndex":0,"endSlotIndex":20,"basalRateInHundredthUnitsPerHour":105},""" +
                """{"startSlotIndex":20,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":80}]}"""
        )
        assertThat(Json.decodeFromString(BasalProgram.serializer(), json)).isEqualTo(program)
        val oldName = """{"mutableSegmentsOrNull":[{"startSlotIndex":0,"endSlotIndex":48,"basalRateInHundredthUnitsPerHour":100}]}"""
        assertThat(Json.decodeFromString(BasalProgram.serializer(), oldName).segments).containsExactly(BasalProgram.Segment(0, 48, 100))
        assertThat(Json.decodeFromString(BasalProgram.serializer(), "{}").segments).isEmpty()
    }

    @Test
    fun `BasalProgram equals and hashCode compare by segment list`() {
        val a = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
        val b = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
        val different = BasalProgram(listOf(BasalProgram.Segment(0, 48, 200)))

        assertThat(a).isEqualTo(b)
        assertThat(a.hashCode()).isEqualTo(b.hashCode())
        assertThat(a).isNotEqualTo(different)
    }
}
