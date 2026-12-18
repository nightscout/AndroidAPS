package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs

/**
 * How often one sensor has refused our authentication in a row.
 *
 * A G7 / ONE+ locks itself for a while after repeated failed authentications: four refusals in a
 * row lock the sensor (this is what nightscout/AndroidAPS PR 5397 and LoopKit G7SensorKit work
 * around). A locked sensor sends no readings to anyone, so the loop loses its glucose. Our session
 * loop retries on its own, and the plugin watchdog starts a new session when one ends, so without a
 * count that survives both, a wrong code or a slot held by another phone could be tried until the
 * sensor locks.
 *
 * The count belongs to the sensor, see [G7AuthRefusalStore]: the sensor counts every refusal, whatever
 * code, sensor slot or app start it came from.
 *
 * @property count refusals in a row since the last successful authentication.
 * @property lastAtMs wall clock of the last refusal, 0 when none.
 * @property lastWithSavedKey the last refusal was of a saved shared key (short auth), which is
 *   fixed without the user by running the full pairing once.
 * @property lastCode the pairing code of the last refusal, so a corrected code is told from the same one.
 * @property userStarted the user has started this sensor again since the last refusal, which allows one
 *   try more after [G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW] refusals.
 */
data class G7AuthRefusals(
    val count: Int = 0,
    val lastAtMs: Long = 0L,
    val lastWithSavedKey: Boolean = false,
    val lastCode: String? = null,
    val userStarted: Boolean = false,
)

/** Where the [G7AuthRefusals] of each sensor live between sessions. */
interface G7AuthRefusalLedger {

    /** The refusals of the sensor at [address], empty when it never refused us. */
    fun load(address: String): G7AuthRefusals

    /** A count of 0 forgets the sensor at [address]. */
    fun save(address: String, refusals: G7AuthRefusals)
}

/** Keeps nothing. For tests and for sessions built without a store. */
class G7AuthRefusalLedgerInMemory : G7AuthRefusalLedger {

    private val values = mutableMapOf<String, G7AuthRefusals>()

    override fun load(address: String): G7AuthRefusals = values[address.uppercase()] ?: G7AuthRefusals()

    override fun save(address: String, refusals: G7AuthRefusals) {
        values[address.uppercase()] = refusals
    }
}

/**
 * The refusals of each sensor in a private file of the app.
 *
 * One file for the phone, not one per sensor slot. A slot's own file is wiped when a pre-soak is
 * cancelled, and the same sensor can be tried in the other slot: both would start the count again
 * while the sensor goes on counting.
 *
 * @param prefs the file [PREFS_FILE] of this phone or watch
 */
class G7AuthRefusalStore(private val prefs: G7SensorPrefs) : G7AuthRefusalLedger {

    override fun load(address: String): G7AuthRefusals {
        val parts = prefs.getString(address.uppercase())?.split(SEPARATOR) ?: return G7AuthRefusals()
        return G7AuthRefusals(
            count = parts.getOrNull(0)?.toIntOrNull() ?: return G7AuthRefusals(),
            lastAtMs = parts.getOrNull(1)?.toLongOrNull() ?: 0L,
            lastWithSavedKey = parts.getOrNull(2).toBoolean(),
            lastCode = parts.getOrNull(3)?.takeIf { it.isNotEmpty() },
            userStarted = parts.getOrNull(4).toBoolean(),
        )
    }

    override fun save(address: String, refusals: G7AuthRefusals) = prefs.edit {
        if (refusals.count <= 0) remove(address.uppercase())
        else putString(
            address.uppercase(),
            with(refusals) { listOf(count, lastAtMs, lastWithSavedKey, lastCode.orEmpty(), userStarted) }.joinToString(SEPARATOR),
        )
    }

    companion object {

        const val PREFS_FILE = "dexcom_g7_refusals"
        private const val SEPARATOR = ";"
    }
}

/**
 * The rule: never let the sensor reach the refusal that locks it.
 *
 * - After a refusal we wait [pauseMs] before we ask that sensor again. The one exception is a
 *   refused saved key: the next try is the full pairing with the code, which is what fixes it, so
 *   it may go at once.
 * - After [MAX_REFUSALS_IN_A_ROW] refusals in a row we stop. That is one below the four that lock
 *   the sensor. Only the user can start again.
 * - A successful authentication clears the count.
 *
 * Only refusals count. A dropped link, a timeout or a missing advertisement is not a refusal and
 * keeps the normal retry policy.
 */
class G7AuthRefusalPolicy(
    private val pauseMs: Long = REFUSAL_PAUSE_MS,
) {

    sealed class Decision {

        /** The sensor may be asked now. */
        data object Allowed : Decision()

        /** The sensor refused us recently. Do not ask before [untilMs] (wall clock). */
        data class Wait(val untilMs: Long) : Decision()

        /** The sensor refused us too often. Do not ask again until the user starts it again. */
        data object Locked : Decision()
    }

    fun decide(refusals: G7AuthRefusals, nowMs: Long): Decision {
        if (refusals.count <= 0) return Decision.Allowed
        if (refusals.count >= MAX_REFUSALS_IN_A_ROW && !refusals.userStarted) return Decision.Locked
        if (refusals.lastWithSavedKey) return Decision.Allowed
        val untilMs = refusals.lastAtMs + pauseMs
        return if (nowMs >= untilMs) Decision.Allowed else Decision.Wait(untilMs)
    }

    /** One more refusal, of the pairing with [code] or, when [withSavedKey], of the saved key. */
    fun afterRefusal(refusals: G7AuthRefusals, nowMs: Long, withSavedKey: Boolean, code: String): G7AuthRefusals =
        G7AuthRefusals(count = refusals.count + 1, lastAtMs = nowMs, lastWithSavedKey = withSavedKey, lastCode = code)

    /** The sensor took our key: the count is over. */
    fun afterSuccess(): G7AuthRefusals = G7AuthRefusals()

    /**
     * The user pressed Connect. The count stays, also with another code: the sensor counts every
     * refusal, whatever the code was, and locks at four.
     *
     * A changed code may be tried at once, because a typing mistake is fixed that way. The same code
     * has to wait for the pause: pressing Connect again and again must not turn into refusals in a
     * row. After [MAX_REFUSALS_IN_A_ROW] refusals every code has to wait for the pause, and there is
     * one try and no more: the next refusal stops us again.
     */
    fun afterUserStart(refusals: G7AuthRefusals, code: String): G7AuthRefusals {
        val mayGoAtOnce = refusals.count < MAX_REFUSALS_IN_A_ROW && code != refusals.lastCode
        return refusals.copy(userStarted = true, lastAtMs = if (mayGoAtOnce) 0L else refusals.lastAtMs)
    }

    companion object {

        /** One below the four refusals in a row that lock a G7 / ONE+. */
        const val MAX_REFUSALS_IN_A_ROW = 3

        /** The pause after a refusal. The same 15 minutes PR 5397 uses. */
        const val REFUSAL_PAUSE_MS = 15L * 60L * 1000L

        /** Warm-up message while we wait after a refusal. Mapped to plain text by the screens. */
        const val MESSAGE_PAUSED = "G7_REFUSED_PAUSE"

        /** Warm-up message once we stopped. Mapped to plain text by the screens. */
        const val MESSAGE_LOCKED = "G7_REFUSED_STOP"
    }
}
