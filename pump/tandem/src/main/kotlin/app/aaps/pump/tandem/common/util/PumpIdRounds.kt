package app.aaps.pump.tandem.common.util

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Makes the ids of the pump unique for AAPS.
 *
 * The pump gives each TBR (`tempRateId`) and each bolus (`bolusId`) a 16-bit id, 0 to 65535. After 65535 the ids
 * come again. AAPS finds a record by its pump id with no time limit, so an id that comes again would change a record
 * of about a year before. This class turns the 16-bit id into a full id: round × 65536 + id.
 *
 * The round is not stored. For each pump serial and each kind, only the last full id (`lastFull`) is stored. A new
 * id is put at the place nearest to `lastFull`: up to 32767 steps after it, or up to 32768 steps before it. So:
 * - an id after 65535 (for example 3 after 65534) goes into the next round,
 * - an older id (a history record, or a running TBR read again) stays in its own round.
 *
 * The driver and the history use the same `lastFull`, so the same pump id always gives the same full id.
 * With no stored value the round is 0, so the records stored before this class keep their ids.
 *
 * Not caught: more than 32767 ids while the pump is away from AAPS.
 *
 * @param load gives the stored state (JSON), or an empty string when there is none.
 * @param save stores the state (JSON).
 * @param onReadError is called when the stored state cannot be read. The state then starts again at round 0.
 */
class PumpIdRounds(
    private val load: () -> String,
    private val save: (String) -> Unit,
    private val onReadError: (Exception) -> Unit = {}
) {

    enum class Kind { TBR, BOLUS }

    /** The last full ids of one pump. Null: no id of this kind seen yet. */
    private data class LastIds(
        var tbr: Long? = null,
        var bolus: Long? = null
    )

    private val gson = Gson()

    /** Pump serial to its last full ids. Null until the first call reads it. */
    private var state: MutableMap<String, LastIds>? = null

    /**
     * Gives the full id of [rawId] and stores the new `lastFull` when the full id is after it.
     *
     * @param serial the serial number of the pump.
     * @param rawId the 16-bit id from the pump, 0 to 65535.
     */
    @Synchronized
    fun toFullId(serial: String, kind: Kind, rawId: Long): Long {
        val all = state ?: read().also { state = it }
        val lastIds = all.getOrPut(serial) { LastIds() }
        val lastFull = when (kind) {
            Kind.TBR   -> lastIds.tbr
            Kind.BOLUS -> lastIds.bolus
        }

        val fullId = fullId(lastFull, rawId)

        if (lastFull == null || fullId > lastFull) {
            when (kind) {
                Kind.TBR   -> lastIds.tbr = fullId
                Kind.BOLUS -> lastIds.bolus = fullId
            }
            save(gson.toJson(all))
        }
        return fullId
    }

    private fun read(): MutableMap<String, LastIds> {
        val json = load()
        if (json.isBlank()) return mutableMapOf()
        return try {
            gson.fromJson<MutableMap<String, LastIds>>(json, object : TypeToken<MutableMap<String, LastIds>>() {}.type)
                ?: mutableMapOf()
        } catch (e: Exception) {
            onReadError(e)
            mutableMapOf()
        }
    }

    companion object {

        /** Number of different ids of the pump: 0 to 65535. */
        const val ID_RANGE = 65536L

        /** An id up to this many steps after `lastFull` is after it; an id further away is before it. */
        const val HALF_RANGE = 32768L

        /**
         * Gives the full id of [rawId] that is nearest to [lastFull]. With no [lastFull], the full id is [rawId]
         * (round 0). The result can be negative: an id before the first id ever seen, in the round before.
         */
        fun fullId(lastFull: Long?, rawId: Long): Long {
            require(rawId in 0 until ID_RANGE) { "Pump id $rawId is not in 0 to ${ID_RANGE - 1}" }
            if (lastFull == null) return rawId
            val stepsForward = (rawId - lastFull).mod(ID_RANGE)
            return if (stepsForward < HALF_RANGE) lastFull + stepsForward
            else lastFull - (ID_RANGE - stepsForward)
        }
    }
}
