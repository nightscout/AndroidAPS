package app.aaps.core.interfaces.alerts

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Dismiss of a BG alarm on one phone, for every paired phone (`_docs/ALARMS.md`, decision 21). Silence is for the phone
 * where it is given and is never here.
 *
 * The phones share one set of BG rules, so each one raises the same alarm from the same readings. The alarm goes away, and
 * rings again after [until] when it is still there. [isFor] says which alarm it is for. [sentAt] is the sender's clock when
 * it was given: one from a phone whose clock is ahead is refused ([accepts]).
 *
 * The master keeps the list of the silences that hold now in `StringNonKey.AlertSharedSilences` and sends it to every
 * client in its hot status doc; a client sends its own to the master over the client-control link. The phone that
 * silences does it at once on itself, never waiting for this way round: a client that is not connected still stops
 * ringing.
 */
@Serializable
data class SharedSilence(
    val source: String,
    val key: String,
    val until: Long,
    val sentAt: Long,
    /** How bad the alarm was on the phone that dismissed it, or null for an alarm that has no stages (missed readings). */
    val stage: AlertStage? = null
) {

    /** Whether this phone, its clock at [now], takes this silence: not from a clock far ahead, not over, not too long. */
    fun accepts(now: Long): Boolean =
        sentAt <= now + MAX_CLOCK_AHEAD_MS && until > now && until - now <= MAX_LENGTH_MS

    /**
     * Whether it is for [alert]: the same alarm, one that had begun when it was given, and that is not worse here than it was
     * there. So a Dismiss of a low never quiets an urgent low that the user has not seen.
     */
    fun isFor(alert: Alert): Boolean =
        source == alert.source && key == alert.key && alert.raisedAt <= sentAt + BEGAN_TOLERANCE_MS &&
            (alert.stage == null || stage?.covers(alert.stage) == true)

    companion object {

        /** A silence from a phone whose clock is this far ahead of this one is refused. */
        const val MAX_CLOCK_AHEAD_MS = 5 * 60_000L

        /** No silence is longer than the longest one the alarm screen offers. */
        const val MAX_LENGTH_MS = 240 * 60_000L

        /**
         * A rate or a predicted low takes its time from the reading that raised it, and the phones may raise it one reading
         * apart. So an alarm that begins this soon after the answer is still the one that was answered.
         */
        const val BEGAN_TOLERANCE_MS = 6 * 60_000L

        private val listSerializer = ListSerializer(serializer())
        private val json = Json { ignoreUnknownKeys = true }

        /** The stored list; nothing readable is an empty list. */
        fun parse(text: String): List<SharedSilence> = runCatching { json.decodeFromString(listSerializer, text) }.getOrDefault(emptyList())

        fun toJson(list: List<SharedSilence>): String = json.encodeToString(listSerializer, list)

        /** [list] with [silence] added: one per alarm, the newest given wins; the ones that are over are dropped. */
        fun merge(list: List<SharedSilence>, silence: SharedSilence, now: Long): List<SharedSilence> =
            (list.filterNot { it.source == silence.source && it.key == silence.key } + silence).filter { it.until > now }
    }
}

/**
 * The client-control link, for Dismiss on a client (`_docs/ALARMS.md`, decision 21). Implemented by the
 * Nightscout client; the alert core sends through it and knows nothing of Nightscout.
 */
interface SharedSilenceLink {

    /**
     * Whether an alarm can be dismissed on every phone from here: on the master, client control is on and a client is
     * paired; on a client, it is paired, client control is on and its role may silence the master's alarms.
     */
    fun available(): Boolean

    /** Client: sends [silence] to the master, which applies it and passes it to the other clients. Fire and forget. */
    fun send(silence: SharedSilence)
}
