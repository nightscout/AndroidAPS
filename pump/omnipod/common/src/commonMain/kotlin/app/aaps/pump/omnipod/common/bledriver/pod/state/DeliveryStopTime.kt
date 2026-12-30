package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse

/**
 * The time on the phone clock when a pod with a fault stopped its delivery, or null when the pod does not say it.
 *
 * AAPS can find a fault long after it happened, when the pod was out of reach. The pod gives the minute of the fault and
 * the minute it is now, both counted from its activation. AAPS must count no insulin from the fault on.
 *
 * The pod does not know the time of day, so this function counts back from [now]. It does not add the minute of the
 * fault to the activation time: the clock of the pod can be slow. On a real pod it lost about 1.1 seconds per hour, which
 * is about 1.5 minutes after 80 hours. The result would then be too early. When we count back from [now], only the
 * difference since the fault counts.
 *
 * Both numbers are whole minutes, so the real time since the fault can be almost one minute shorter or longer than their
 * difference. The result is the latest possible time. A time that is too early is the worse mistake: AAPS would not count
 * insulin that the pod did give, and could give too much after it.
 *
 * @param lastUpdate the time of the answer before this one. The pod still worked then, so the result is never earlier.
 * @param now the time of this answer. The result is never later.
 */
fun AlarmStatusResponse.deliveryStoppedAt(lastUpdate: Long?, now: Long): Long? {
    if (!alarmType.isFault()) return null
    val faultMinute = alarmTime.toInt() and 0xffff
    if (faultMinute == 0 || faultMinute == 0xffff) return null
    val minutesSinceFault = (minutesSinceActivation.toInt() and 0xffff) - faultMinute
    if (minutesSinceFault < 0) return null
    val latest = now - (minutesSinceFault - 1).coerceAtLeast(0) * MINUTE_MS
    return maxOf(latest, lastUpdate ?: latest).coerceAtMost(now)
}

private const val MINUTE_MS = 60_000L
