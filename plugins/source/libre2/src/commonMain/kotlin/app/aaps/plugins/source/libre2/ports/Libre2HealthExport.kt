package app.aaps.plugins.source.libre2.ports

import app.aaps.plugins.source.libre2.Libre2Reading

/** The health store of the phone, which gets the stored values when the user turned the export on. */
interface Libre2HealthExport {

    /** Whether the phone has the health store. */
    fun isAvailable(): Boolean

    /** Opens the screen that asks the user for the permission. False when it cannot be opened. */
    fun askPermission(): Boolean

    /**
     * Writes [readings]. Does nothing when the export is off, or without the permission. Writing the same value again
     * makes no copy. It never fails: an error is logged, because the values are already in the database.
     */
    suspend fun write(readings: List<Libre2Reading>)
}
