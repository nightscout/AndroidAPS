package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.CgmWarmup
import app.aaps.plugins.source.libre2.compose.Libre2Phase
import app.aaps.plugins.source.libre2.compose.Libre2StatusInput
import app.aaps.plugins.source.libre2.compose.Libre2StatusState

/**
 * What the status lights of the overview show about the sensors. Made by [libre2Overview].
 *
 * @param state the part that core shows, for `BgSource.sensorState`.
 * @param nextChangeMs when it changes by time alone, without news from a sensor. Null when it does not.
 */
internal data class Libre2Overview(
    val state: CgmSensorState = CgmSensorState(),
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
        state = CgmSensorState(
            warmup = if (phase == Libre2Phase.WARMING_UP && main.sensor.streamingEnabled) warmupOf(main) else null,
            problemSinceMs = main.sensor.errorSince
                .takeIf { it > 0 && main.sensor.streamingEnabled && (phase == Libre2Phase.ACTIVE || phase == Libre2Phase.SIGNAL_ERROR || phase == Libre2Phase.OVERTIME) },
            // The driver takes it into use by itself when the one before stops (see Libre2StoringSensor), so there is no
            // time to wait for and no switch.
            secondSensor = second?.let { CgmSecondSensor(phase = secondPhaseOf(it), startedAtMs = Libre2StatusState.startedAt(it), switchedByUser = false) }
        ),
        attention = libre2Attention(sensors, storing.lastGood, now),
        nextChangeMs = inputs.flatMap(::changesByTime).filter { it > now }.minOrNull()
    )
}

/** The wear time in hours of the sensor that stores, whose age the overview shows. Before one stores, of the newest that streams. */
internal fun libre2LifetimeHours(sensors: List<Libre2Sensor>, storingSerial: String?): Int {
    val known = sensors.filter { it.start > 0 }
    val sensor = known.find { it.serial == storingSerial } ?: known.filter { it.streamingEnabled }.maxByOrNull { it.start }
    return sensor?.wearMinutes?.div(60) ?: 0
}

/** When the clock alone changes what this sensor shows: its warm-up, its end, and a second sensor that is not ready any more. */
private fun changesByTime(input: Libre2StatusInput): List<Long> = listOfNotNull(
    warmupEnd(input),
    Libre2StatusState.endsAt(input),
    Libre2Expiry.endedMillis(input.sensor, input.lastGoodAt),
    input.lastGoodAt?.let { it + Libre2StoringSensor.SWITCH_AFTER_MS + 1 }
)

private fun warmupEnd(input: Libre2StatusInput): Long? = Libre2StatusState.startedAt(input)?.let { it + input.sensor.warmupMinutes * 60_000L }

private fun warmupOf(input: Libre2StatusInput): CgmWarmup = CgmWarmup(
    endsAtMs = warmupEnd(input),
    totalMs = input.sensor.warmupMinutes * 60_000L,
    // In every other state the phase comes from the age, so the warm-up is over at its end.
    saidBySensor = input.sensor.sensorState == SENSOR_WARMING_UP
)

/** Ready means that it gives good values now, so it can take over when the sensor in use stops. */
private fun secondPhaseOf(input: Libre2StatusInput): CgmSecondSensor.Phase = when {
    Libre2StatusState.phase(input) == Libre2Phase.WARMING_UP                                  -> CgmSecondSensor.Phase.WARMUP
    input.lastGoodAt?.let { input.nowMs - it <= Libre2StoringSensor.SWITCH_AFTER_MS } == true -> CgmSecondSensor.Phase.READY
    else                                                                                      -> CgmSecondSensor.Phase.SETTLING
}

/** The state of a sensor that says it warms up, see [Libre2Sensor.sensorState]. */
private const val SENSOR_WARMING_UP = 2
