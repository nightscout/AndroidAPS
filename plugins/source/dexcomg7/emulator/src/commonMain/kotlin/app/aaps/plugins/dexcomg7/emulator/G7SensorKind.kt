package app.aaps.plugins.dexcomg7.emulator

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * The sensors the emulator offers. One of each kind that no phone has paired yet is always in range, so a check can be
 * repeated, and two sensors can run at the same time (a sensor in use and a pre-soak).
 *
 * The pairing code of a sensor is [codeBase] plus its number. The name it advertises ends with that code, so nobody has to
 * remember it: `DX021001` has the code 1001, `DX022002` has the code 2002.
 *
 * The warm-up and the session (grace period included) are what a real sensor of that length says about itself, see
 * [G7SensorMessages.sensorInfo].
 *
 * @param letter the kind in the serial number
 * @param ageAtPairing how long the sensor has been on the body when a phone pairs with it for the first time
 */
enum class G7SensorKind(val letter: Char, val codeBase: Int, val ageAtPairing: Duration, val warmupSeconds: Int, val sessionSeconds: Int) {

    /** A G7 15-day sensor, just applied: it warms up first, as long as a real one (62 minutes). */
    NEW(letter = 'N', codeBase = 1000, ageAtPairing = 1.minutes, warmupSeconds = 3_720, sessionSeconds = 1_339_200),

    /** A 10-day sensor, on the body for three days: it has readings at once, and three hours of them to fill a gap. */
    RUNNING(letter = 'R', codeBase = 2000, ageAtPairing = 3.days, warmupSeconds = 1_620, sessionSeconds = 907_200),

    /**
     * A 10-day sensor whose session ended weeks ago. Seen on 2026-12-18 on four expired G7 sensors, 14 to 34 days old:
     * each still advertised every 5 minutes, took a pairing with its code, and answered the glucose request with no
     * value and the state 0x19 (`SensorFailed7`). One of them said 0x18 (`SensorExpired`) once. Unlike a sensor that
     * expires while a phone uses it, it is never taken away.
     */
    EXPIRED(letter = 'X', codeBase = 3000, ageAtPairing = 30.days, warmupSeconds = 1_620, sessionSeconds = 907_200),
}
