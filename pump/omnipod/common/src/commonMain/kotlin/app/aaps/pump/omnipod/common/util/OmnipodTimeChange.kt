package app.aaps.pump.omnipod.common.util

import app.aaps.core.data.time.systemUtcOffsetAt
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.Serializable
import kotlin.time.Clock


/** The time zone used to build a basal command, not the time zone at a later confirmation. */
@Serializable
data class PodTimeZone(val id: String, val offset: Int, val updatedAt: Long) {

    companion object {

        /**
         * The zone is read fresh, not through the kept `SystemTimeZone`, like the offset: the two must belong to the
         * same zone. This runs at most once a minute.
         */
        fun now(timestamp: Long = Clock.System.now().toEpochMilliseconds()): PodTimeZone =
            PodTimeZone(TimeZoneContext.System.currentTimeZone().id, systemUtcOffsetAt(timestamp).toInt(), timestamp)
    }
}

/**
 * Shared automatic DST/time-zone policy for Dash and O5.
 *
 * The drivers check stored offsets on startup and every minute, so a missed Android time event
 * still gets handled. They block loop invocation until the basal program is confirmed. A bolus or
 * a user-suspended pod is left alone. An automatic suspend can be recovered after restart.
 *
 * Any active temp basal is lost when the pod is suspended to reprogram its clock, the same way the
 * Medtrum driver accepts a temp basal may be cancelled by its own time update: the loop sets a new
 * one next cycle rather than this driver reconstructing the old one.
 */
class OmnipodTimeChange {

    /** One lock for the whole object, as its monitor was for `@Synchronized` and `synchronized(this)`. */
    private val lock = AapsLock()

    private var inProgress = false
    private var retryAt = Long.MIN_VALUE

    fun isInProgress(): Boolean = lock.withLock { inProgress }

    fun tryStart(now: Long): Boolean {
        lock.withLock {
            if (inProgress || now < retryAt) return false
            inProgress = true
            return true
        }
    }

    fun finish(now: Long) {
        lock.withLock {
            inProgress = false
            retryAt = now + 60000
        }
    }

    /** Back to the state of a new start. For a driver that stops. */
    fun reset() {
        lock.withLock {
            inProgress = false
            retryAt = Long.MIN_VALUE
        }
    }

    companion object {

        fun needsCorrection(podOffset: Int?, phoneOffset: Int, recovering: Boolean): Boolean =
            recovering || (podOffset != null && podOffset != phoneOffset)

        fun canProgram(running: Boolean, suspended: Boolean, bolusActive: Boolean, unconfirmed: Boolean, recovering: Boolean): Boolean =
            running && !bolusActive && !unconfirmed && (!suspended || recovering)
    }
}
