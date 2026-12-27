package app.aaps.plugins.configuration.configBuilder

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.CgmWarmup
import kotlin.math.abs

/**
 * The state as the clients get it. A warm-up is over at its end time there, also when the sensor has not said so yet: the
 * master can be offline by then, and nobody would end the row on the client. Only a warm-up with no known end stays until
 * the master sends the next state.
 */
internal fun CgmSensorState.forClients(): CgmSensorState = copy(warmup = warmup?.let { it.copy(saidBySensor = it.endsAtMs == null) })

/**
 * Whether the clients that have [sent] can go on with it while the state is [now], so no new doc is needed. A second
 * sensor sends a value every few minutes for many hours: a new value alone is sent only every [VALUE_INTERVAL_MS].
 */
internal fun isSameForClients(sent: CgmSensorState, now: CgmSensorState): Boolean =
    isSameWarmup(sent.warmup, now.warmup) && sent.problemSinceMs == now.problemSinceMs && isSameSecondSensor(sent.secondSensor, now.secondSensor)

private fun isSameWarmup(sent: CgmWarmup?, now: CgmWarmup?): Boolean {
    val sentEnd = sent?.endsAtMs
    val nowEnd = now?.endsAtMs
    return if (sentEnd == null || nowEnd == null) sent == now else abs(nowEnd - sentEnd) < SAME_TIME_MS
}

private fun isSameSecondSensor(sent: CgmSecondSensor?, now: CgmSecondSensor?): Boolean {
    val sentAt = sent?.lastValueAtMs
    val nowAt = now?.lastValueAtMs
    // The first value is sent at once: it shows that the sensor works
    if (sentAt == null || nowAt == null) return sent == now
    return sent.withoutValue() == now.withoutValue() && nowAt - sentAt < VALUE_INTERVAL_MS
}

private fun CgmSecondSensor.withoutValue() = copy(readings = null, lastValueMgdl = null, lastValueAtMs = null)

/** A driver that counts the end from the time left gets a slightly other time with each message. This close it is the same. */
private val SAME_TIME_MS = T.mins(2).msecs()

/** Every third value of a sensor that sends one in 5 minutes. A minute less than 15, because they do not come to the second. */
private val VALUE_INTERVAL_MS = T.mins(14).msecs()
