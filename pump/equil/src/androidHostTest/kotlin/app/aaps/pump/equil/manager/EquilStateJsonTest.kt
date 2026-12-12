package app.aaps.pump.equil.manager

import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.BolusType
import app.aaps.pump.equil.driver.definition.ActivationProgress
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BasalScheduleEntry
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.manager.EquilManager.EquilState
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * The saved pump state (`EquilStringKey.State`) moved from Gson to kotlinx. An app update must read the state the old
 * build saved, or the driver starts as not paired. The samples are states that Gson wrote on a real phone (Pixel,
 * Equil firmware 5.4, 2026-12-12), one of each set of keys, with the address and the serial changed.
 */
class EquilStateJsonTest {

    private val samples: List<String> =
        javaClass.getResourceAsStream("/equil-state-samples.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }

    private fun read(text: String): EquilState = equilStateJson.decodeFromString(EquilState.serializer(), text)
    private fun write(state: EquilState): String = equilStateJson.encodeToString(EquilState.serializer(), state)

    @Test
    fun `every saved state is written back with the same keys and values`() {
        assertThat(samples).hasSize(13)
        for (sample in samples) {
            // Android gave Gson the fields in a different order, so compare the keys and values, not the text
            assertThat(Json.parseToJsonElement(write(read(sample)))).isEqualTo(Json.parseToJsonElement(sample))
        }
    }

    @Test
    fun `a full saved state is read with all its values`() {
        val sample = samples.first { it.contains("\"tempBasal\"") && it.contains("\"bolusRecord\"") && it.contains("\"reportedBasal\"") }
        val keys = (Json.parseToJsonElement(sample) as JsonObject).keys
        val state = read(sample)

        assertThat(keys).containsAtLeast("activationProgress", "basalSchedule", "runMode", "tempBasal", "bolusRecord", "reportedBasal")
        assertThat(state.activationProgress).isEqualTo(ActivationProgress.COMPLETED)
        assertThat(state.runMode).isEqualTo(RunMode.RUN)
        assertThat(state.address).isEqualTo("00:11:22:33:44:55")
        assertThat(state.serialNumber).isEqualTo("Equil - 0A1B2C  ")
        assertThat(state.firmwareVersion).isEqualTo("5.4")
        assertThat(state.bluetoothConnectionState).isNotNull()
        assertThat(state.bolusRecord!!.bolusType).isEqualTo(BolusType.SMB)
        assertThat(state.tempBasal!!.duration).isGreaterThan(0)
        assertThat(state.reportedBasal).hasSize(24)
        val entries = state.basalSchedule!!.getEntries()
        assertThat(entries).hasSize(24)
        entries.forEachIndexed { hour, entry -> assertThat(entry.startTime).isEqualTo(hour.hours) }
    }

    @Test
    fun `the basal schedule start is written as the joda Duration was`() {
        val state = EquilState().apply {
            basalSchedule = BasalSchedule(listOf(BasalScheduleEntry(0.5, Duration.ZERO), BasalScheduleEntry(0.75, 23.hours)))
        }

        assertThat(write(state)).contains("\"basalSchedule\":{\"entries\":[{\"rate\":0.5,\"startTime\":{\"iMillis\":0}},{\"rate\":0.75,\"startTime\":{\"iMillis\":82800000}}]}")
    }

    @Test
    fun `an empty state reads as the defaults`() {
        val state = read("{}")

        assertThat(state.activationProgress).isNull()
        assertThat(state.serialNumber).isNull()
        assertThat(state.basalSchedule).isNull()
        assertThat(state.bluetoothConnectionState).isEqualTo(BluetoothConnectionState.DISCONNECTED)
        assertThat(write(state)).isEqualTo(
            "{\"lastDataTime\":0,\"currentInsulin\":0,\"startInsulin\":0,\"rate\":0.0,\"historyIndex\":0," +
                "\"bluetoothConnectionState\":\"DISCONNECTED\",\"startHistoryIndex\":0}"
        )
    }

    @Test
    fun `a key this build does not know is skipped`() {
        val state = read("{\"serialNumber\":\"Equil - 0A1B2C  \",\"futureField\":{\"a\":1}}")

        assertThat(state.serialNumber).isEqualTo("Equil - 0A1B2C  ")
    }

    @Test
    fun `an enum name this build does not know gives the default of the field`() {
        val state = read("{\"activationProgress\":\"NEW_STEP\",\"runMode\":\"NEW_MODE\",\"bluetoothConnectionState\":\"NEW_STATE\",\"historyIndex\":7}")

        assertThat(state.activationProgress).isNull()
        assertThat(state.runMode).isNull()
        assertThat(state.bluetoothConnectionState).isEqualTo(BluetoothConnectionState.DISCONNECTED)
        assertThat(state.historyIndex).isEqualTo(7)
    }

    @Test
    fun `a nested part that cannot be read is null and the rest is kept`() {
        val state = read(
            "{\"serialNumber\":\"Equil - 0A1B2C  \"," +
                "\"tempBasal\":{\"duration\":\"long\",\"rate\":1.0,\"startTime\":1}," +
                "\"bolusRecord\":{\"amount\":0.5,\"bolusType\":\"NEW_TYPE\",\"startTime\":1}," +
                "\"basalSchedule\":{\"entries\":[]}}"
        )

        assertThat(state.serialNumber).isEqualTo("Equil - 0A1B2C  ")
        assertThat(state.tempBasal).isNull()
        assertThat(state.bolusRecord).isNull()
        assertThat(state.basalSchedule).isNull()
    }

    @Test
    fun `a basal schedule that does not start at midnight is not read`() {
        val state = read("{\"basalSchedule\":{\"entries\":[{\"rate\":0.5,\"startTime\":{\"iMillis\":3600000}}]},\"historyIndex\":3}")

        assertThat(state.basalSchedule).isNull()
        assertThat(state.historyIndex).isEqualTo(3)
    }

    @Test
    fun `a null part is read as null`() {
        val state = read("{\"tempBasal\":null,\"bolusRecord\":null,\"basalSchedule\":null,\"reportedBasal\":null}")

        assertThat(state.tempBasal).isNull()
        assertThat(state.bolusRecord).isNull()
        assertThat(state.basalSchedule).isNull()
        assertThat(state.reportedBasal).isNull()
    }
}
