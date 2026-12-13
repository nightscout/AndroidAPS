package app.aaps.pump.equil.database

import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.stub

/**
 * Gives mocked history DAOs the results that Room gives. A mock answers null for a suspend function, and the manager
 * keeps the id that an insert returns, so a null fails there.
 */
fun stubHistoryDaos(recordDao: EquilHistoryRecordDao, pumpDao: EquilHistoryPumpDao) {
    recordDao.stub {
        onBlocking { insert(any()) } doReturn 1L
        onBlocking { update(any()) } doReturn 1
    }
    pumpDao.stub {
        onBlocking { insert(any()) } doReturn 1L
    }
}
