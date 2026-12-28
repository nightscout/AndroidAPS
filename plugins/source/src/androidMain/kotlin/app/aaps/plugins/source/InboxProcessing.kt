package app.aaps.plugins.source

import androidx.work.ListenableWorker.Result
import androidx.work.workDataOf
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.utils.receivers.DataInbox
import app.aaps.core.utils.receivers.Inbox
import kotlinx.coroutines.CancellationException

/**
 * Takes everything that waits in [slot] and gives it to [process], one value at a time.
 *
 * The inbox is always drained, also when the source is not [enabled]. A drain clears the "work is
 * pending" flag of the inbox. Without it, no new worker would start until the app restarts. Data that
 * arrives while the source is off is thrown away.
 *
 * When WorkManager stops the worker, the value in progress and all values after it go back to the inbox.
 *
 * @return the last failure if there is one, else the result of the last value.
 */
internal suspend fun <T : Any> DataInbox.processAll(
    slot: Inbox<T>,
    enabled: Boolean,
    aapsLogger: AAPSLogger,
    process: suspend (T) -> Result
): Result {
    val values = drain(slot)
    if (!enabled) return Result.success(workDataOf("Result" to "Plugin not enabled"))
    if (values.isEmpty()) return Result.success(workDataOf("Result" to "no data"))

    var last: Result = Result.success()
    var failure: Result? = null
    values.forEachIndexed { index, value ->
        try {
            last = process(value)
            if (last is Result.Failure) failure = last
        } catch (e: CancellationException) {
            requeue(slot, values.subList(index, values.size))
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.BGSOURCE, "Failed to process data from ${slot.workName}", e)
            failure = Result.failure(workDataOf("Error" to e.toString()))
        }
    }
    return failure ?: last
}
