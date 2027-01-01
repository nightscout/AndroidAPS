package app.aaps.pump.common.sync

import app.aaps.core.data.pump.defs.PumpModel

interface PumpSyncEntriesCreator {

    fun generateTempId(objectA: Any): Long
    fun model(): PumpModel
    fun serialNumber(): String
}