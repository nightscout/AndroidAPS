package app.aaps.plugins.sync.healthconnect

import app.aaps.core.data.model.GV

/** What [HealthConnectSync] needs of Health Connect. */
interface HealthGlucoseStore {

    fun isAvailable(): Boolean

    suspend fun hasPermission(): Boolean

    /**
     * Writes [values]. A value that is already there is replaced, so there is never a copy.
     *
     * @throws SecurityException without the permission
     * @throws IllegalArgumentException when Health Connect does not take one of the values. Then none is written.
     */
    suspend fun write(values: List<GV>)

    /**
     * Removes what AAPS wrote for [value]. Does nothing when there is nothing. Records of other apps stay.
     *
     * @throws SecurityException without the permission
     */
    suspend fun remove(value: GV)
}
