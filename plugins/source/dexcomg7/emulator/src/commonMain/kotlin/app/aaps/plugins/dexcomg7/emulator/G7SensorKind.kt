package app.aaps.plugins.dexcomg7.emulator

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * The sensors the emulator offers. One of each kind that no phone has paired yet is always in range, so a check can be
 * repeated, and two sensors can run at the same time (a sensor in use and a pre-soak).
 *
 * The name a sensor advertises is `DX02`, the [letter] and its number. Its pairing code is [codeBase] plus the number:
 * `DX02N1` has the code 1001, `DX02R2` has the code 2002.
 *
 * @param ageAtPairing how long the sensor has been on the body when a phone pairs with it for the first time
 */
enum class G7SensorKind(val letter: Char, val codeBase: Int, val ageAtPairing: Duration) {

    /** Just applied: it warms up first, as long as a real one (27 minutes). */
    NEW(letter = 'N', codeBase = 1000, ageAtPairing = 1.minutes),

    /** On the body for three days: it has readings at once, and three hours of them to fill a gap. */
    RUNNING(letter = 'R', codeBase = 2000, ageAtPairing = 3.days),
}
