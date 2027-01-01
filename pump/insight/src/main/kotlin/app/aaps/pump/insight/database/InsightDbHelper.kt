package app.aaps.pump.insight.database

import kotlinx.coroutines.runBlocking

class InsightDbHelper(val insightDatabaseDao: InsightDatabaseDao) {

    fun getInsightBolusID(pumpSerial: String, bolusID: Int, timestamp: Long): InsightBolusID? = runBlocking { insightDatabaseDao.getInsightBolusID(pumpSerial, bolusID, timestamp) }

    fun createOrUpdate(insightBolusID: InsightBolusID) = runBlocking { insightDatabaseDao.createOrUpdate(insightBolusID) }

    fun getInsightHistoryOffset(pumpSerial: String): InsightHistoryOffset? = runBlocking { insightDatabaseDao.getInsightHistoryOffset(pumpSerial) }

    fun createOrUpdate(insightHistoryOffset: InsightHistoryOffset) = runBlocking { insightDatabaseDao.createOrUpdate(insightHistoryOffset) }

    fun getPumpStoppedEvent(pumpSerial: String, timestamp: Long): InsightPumpID? =
        runBlocking { insightDatabaseDao.getPumpStoppedEvent(pumpSerial, timestamp, InsightPumpID.EventType.PumpStopped, InsightPumpID.EventType.PumpPaused) }

    fun createOrUpdate(insightPumpID: InsightPumpID) = runBlocking { insightDatabaseDao.createOrUpdate(insightPumpID) }

}