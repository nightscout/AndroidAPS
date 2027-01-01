package app.aaps.core.interfaces.pump

/**
 * Functionality supported by Medtrum* pumps only
 */
interface Medtrum {

    suspend fun loadEvents(): PumpEnactResult               // events history to build treatments from
    suspend fun setUserOptions(): PumpEnactResult           // set user settings
    suspend fun clearAlarms(): PumpEnactResult              // clear alarms
    suspend fun deactivate(): PumpEnactResult               // deactivate patch
    suspend fun updateTime(): PumpEnactResult               // update time
}
