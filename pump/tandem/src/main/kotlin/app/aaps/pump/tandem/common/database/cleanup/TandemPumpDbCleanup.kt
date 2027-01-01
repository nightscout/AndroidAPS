package app.aaps.pump.tandem.common.database.cleanup

import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object PumpDbCleanup {

    private val ran = AtomicBoolean(false)

    /** Deletes the old records, one time in each app start. A delete that fails ends the cleanup with its exception. */
    suspend fun runOnce(db: TandemPumpDatabase, historyDays: Long = 44, qualifyingEventsDays: Long = 4) {
        if (!ran.compareAndSet(false, true)) return

        val now = System.currentTimeMillis()
        val dao = db.cleanupDao()
        dao.deleteOldHistory(now - TimeUnit.DAYS.toMillis(historyDays))
        dao.deleteOldQualifying(now - TimeUnit.DAYS.toMillis(qualifyingEventsDays))

        db.truncateWal()
    }

}
