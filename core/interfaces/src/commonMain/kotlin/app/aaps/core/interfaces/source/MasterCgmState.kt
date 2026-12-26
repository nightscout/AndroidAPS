package app.aaps.core.interfaces.source

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The state of the CGM sensor on the master, for its clients: what the master shows in the sensor rows of its overview
 * (the warm-up, a sensor issue, the pre-soak sensor). The BG source of an AAPSClient is Nightscout, which carries only
 * the readings: without this the client shows no glucose and no reason.
 *
 * The master keeps it as JSON in `StringNonKey.SharedCgmState` and sends every change of it to its clients in its hot
 * status doc. So it holds only what changes seldom: times are wall-clock times of the master, never a time left, which
 * would change every minute. The last value of the pre-soak sensor changes it with each reading of that sensor.
 *
 * @param warming the sensor in use is in its warm-up.
 * @param warmupEndsAt the end of that warm-up, null when the sensor has not said it.
 * @param warmupTotalMs the full length of the warm-up, null when not known.
 * @param problemSince the sensor in use sends no usable value since then ([CgmSensorProblem]), null when it has no problem.
 * @param secondSensor the pre-soak sensor, null when there is none.
 */
@Serializable
data class SharedCgmState(
    val warming: Boolean = false,
    val warmupEndsAt: Long? = null,
    val warmupTotalMs: Long? = null,
    val problemSince: Long? = null,
    val secondSensor: SecondSensor? = null
) {

    /**
     * @param state the name of a [StagingState], never ABSENT. A name this app does not know is read as no sensor.
     * @param startedAt when the sensor was applied, null when not known.
     * @param readyAt when it has settled long enough for the switch, null when that is over or not known.
     * @param readings how many valid readings it has sent.
     * @param lastValueMgdl its last reading, null when it has sent none. A client has no other place to see it.
     * @param lastValueAt the time of that reading.
     */
    @Serializable
    data class SecondSensor(
        val state: String,
        val startedAt: Long? = null,
        val readyAt: Long? = null,
        val readings: Int = 0,
        val lastValueMgdl: Double? = null,
        val lastValueAt: Long? = null
    )

    /** Nothing to show: the master then sends no state at all. */
    fun isEmpty(): Boolean = this == EMPTY

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {

        val EMPTY = SharedCgmState()

        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        /** The state in [text], or null when there is none or it cannot be read. */
        fun parse(text: String): SharedCgmState? =
            text.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/**
 * Keeps [SharedCgmState] in step, on both sides ([start]):
 * - On the master it writes the state of the active BG source to `StringNonKey.SharedCgmState`.
 * - On a client it reads the master's copy of it and offers it as the three providers below. The client's BG source
 *   hands them on, so the overview shows the rows as it does for a sensor of its own. There is no switch to the
 *   pre-soak sensor from a client: it is [CgmSecondSensorProvider], not [CgmSensorStatusProvider].
 *
 * On the master the three providers report nothing: its screens ask the BG source itself.
 */
interface MasterCgmState : CgmWarmupProvider, CgmSensorProblemProvider, CgmSecondSensorProvider {

    /** Starts the work of this phone's side. Once, after the plugins are there. */
    fun start()
}
