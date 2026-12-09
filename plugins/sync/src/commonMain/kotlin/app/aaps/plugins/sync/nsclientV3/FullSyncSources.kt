package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile

/**
 * Which records a Full sync on a master takes from Nightscout: only those that an AAPS master wrote. So a new
 * main phone gets its history back, but nothing that other people or apps put into Nightscout.
 *
 * The writer of a record is its `subject`. Nightscout sets it from the token the record was written with (API
 * v3), and a writer cannot set it itself. A record without it (written through API v1) is not taken. The masters
 * are the subjects that wrote pump records (a treatment with a `pumpSerial`): only a master writes those. There can
 * be more than one, for example an earlier phone that had its own token.
 *
 * The marker file [ExternalOptions.FULL_SYNC_ALL] is the way out when that is not enough (a history written through
 * API v1, or a master that never wrote a pump record): the next Full sync takes every record, and the file is
 * deleted, so only that one.
 *
 * Food is not filtered. A client takes everything from Nightscout and does not use this.
 */
@SingleIn(AppScope::class)
@Inject
class FullSyncSources(
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val nsClientRepository: NSClientRepository
) {

    /** What the running Full sync takes. */
    private sealed interface Sources {

        /** Every record: the marker file was there. */
        data object All : Sources

        /** Records written by one of these masters. */
        data class Masters(val subjects: Set<String>) : Sources
    }

    /** Null until [load] has decided, for this Full sync. */
    @Volatile private var sources: Sources? = null

    /**
     * Decides what this Full sync takes, once per Full sync; the loads of BG, treatments and the profile call it
     * before they take anything. Does nothing on a client. Throws when Nightscout does not answer, so that load
     * fails and the next round tries again.
     */
    suspend fun load(client: NSAndroidClient) {
        if (config.AAPSCLIENT || sources != null) return
        if (config.useOnce(ExternalOptions.FULL_SYNC_ALL)) {
            sources = Sources.All
            aapsLogger.warn(LTag.NSCLIENT, "Full sync takes all records: ${ExternalOptions.FULL_SYNC_ALL.filename} found")
            nsClientRepository.addLog("● FULL SYNC", "File ${ExternalOptions.FULL_SYNC_ALL.filename} found: this Full sync takes all records")
            return
        }
        val found = mutableListOf<String>()
        while (found.size < MAX_MASTERS) {
            val subject = client.findPumpRecordSubject(found.toList())
            // A subject seen before means the server did not apply the filter: stop instead of asking for ever.
            if (subject.isNullOrEmpty() || subject in found) break
            found += subject
        }
        sources = Sources.Masters(found.toSet())
        aapsLogger.info(LTag.NSCLIENT, "Full sync takes records of: $found")
        nsClientRepository.addLog(
            "● FULL SYNC",
            if (found.isEmpty()) "No records of an AAPS master found, only food is taken. To take all records, put the file ${ExternalOptions.FULL_SYNC_ALL.filename} into AAPS/extra and run Full sync again"
            else "Takes records of ${found.joinToString(", ")}"
        )
    }

    /** Whether the running Full sync takes a record written by [subject]. False before [load]. */
    fun accepts(subject: String?): Boolean = when (val taken = sources) {
        Sources.All        -> true
        is Sources.Masters -> subject != null && subject in taken.subjects
        null               -> false
    }

    /** The Full sync has ended: the next one decides again. */
    fun clear() {
        sources = null
    }

    companion object {

        /** More would be a server that ignores the filter; it also keeps the list of known subjects in the URL short. */
        const val MAX_MASTERS = 20
    }
}
