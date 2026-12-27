package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorProblem
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.StagingState
import app.aaps.plugins.source.libre2.compose.Libre2Phase
import app.aaps.plugins.source.libre2.compose.Libre2StatusInput
import app.aaps.plugins.source.libre2.compose.Libre2StatusState

/**
 * What the status lights of the overview show about the sensors. Made by [libre2Overview].
 *
 * @param nextChangeMs when it changes by time alone, without news from a sensor. Null when it does not.
 */
internal data class Libre2Overview(
    val warmup: CgmWarmupStatus? = null,
    val problem: CgmSensorProblem? = null,
    val secondState: StagingState = StagingState.ABSENT,
    val second: CgmSensorLifecycle? = null,
    val attention: CgmAttention? = CgmAttention.NOT_PAIRED,
    val nextChangeMs: Long? = null
)

/** Pure: no clock, no driver. The sensor in use is the one the Status tab shows. */
internal fun libre2Overview(
    sensors: List<Libre2Sensor>,
    statuses: Map<String, Libre2SensorStatus>,
    storing: Libre2StoringState,
    now: Long
): Libre2Overview {
    val inputs = sensors.map {
        Libre2StatusInput(it, statuses[it.serial] ?: Libre2SensorStatus(), storing.lastGood[it.serial], bluetoothOff = false, nowMs = now)
    }
    val screen = Libre2StatusState.arrange(inputs, storing.serial, bluetoothOff = false)
    val main = screen.main ?: return Libre2Overview()
    // The old sensor can go on sending after a change. Only a newer one is the next sensor.
    val second = screen.others.filter { Libre2StatusState.canGiveValues(it) && it.sensor.start > main.sensor.start }.maxByOrNull { it.sensor.start }
    val phase = Libre2StatusState.phase(main)
    return Libre2Overview(
        warmup = if (phase == Libre2Phase.WARMING_UP && main.sensor.streamingEnabled) warmupOf(main) else null,
        problem = main.sensor.errorSince
            .takeIf { it > 0 && main.sensor.streamingEnabled && (phase == Libre2Phase.ACTIVE || phase == Libre2Phase.SIGNAL_ERROR) }
            ?.let(::CgmSensorProblem),
        secondState = second?.let(::secondStateOf) ?: StagingState.ABSENT,
        second = second?.let { input ->
            val start = Libre2StatusState.startedAt(input)
            CgmSensorLifecycle(startedAtEpochMs = start, ageMs = start?.let { (now - it).coerceAtLeast(0) }, endOfLife = false)
        },
        attention = libre2Attention(sensors, now),
        nextChangeMs = inputs.flatMap { listOfNotNull(warmupEnd(it), Libre2StatusState.endsAt(it)) }.filter { it > now }.minOrNull()
    )
}

/** The wear time in hours of the sensor that stores, whose age the overview shows. Before one stores, of the newest that streams. */
internal fun libre2LifetimeHours(sensors: List<Libre2Sensor>, storingSerial: String?): Int {
    val known = sensors.filter { it.start > 0 }
    val sensor = known.find { it.serial == storingSerial } ?: known.filter { it.streamingEnabled }.maxByOrNull { it.start }
    return sensor?.wearMinutes?.div(60) ?: 0
}

private fun warmupEnd(input: Libre2StatusInput): Long? = Libre2StatusState.startedAt(input)?.let { it + input.sensor.warmupMinutes * 60_000L }

private fun warmupOf(input: Libre2StatusInput): CgmWarmupStatus {
    val end = warmupEnd(input)
    return CgmWarmupStatus(
        active = true,
        phase = CgmWarmupStatus.Phase.WARMING,
        remainingMs = end?.let { (it - input.nowMs).coerceAtLeast(0) },
        endsAtEpochMs = end,
        totalMs = input.sensor.warmupMinutes * 60_000L
    )
}

/** Ready means that it gives good values now, so it can take over when the sensor in use stops. */
private fun secondStateOf(input: Libre2StatusInput): StagingState = when {
    Libre2StatusState.phase(input) == Libre2Phase.WARMING_UP                                         -> StagingState.WARMUP
    input.lastGoodAt?.let { input.nowMs - it <= Libre2StoringSensor.SWITCH_AFTER_MS } == true -> StagingState.READY
    else                                                                                             -> StagingState.SETTLING
}
