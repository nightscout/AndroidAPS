package app.aaps.database.entities.embedments

import androidx.room3.Ignore

data class InterfaceIDs @Ignore constructor(
    var nightscoutSystemId: String? = null,
    var nightscoutId: String? = null,
    var pumpType: String? = null, // the fixed name of the pump model; if == USER pumpSerial & pumpId can be null
    var pumpSerial: String? = null,
    var temporaryId: Long? = null, // temporary id for pump synchronization, when pump id is not available
    var pumpId: Long? = null,
    var startId: Long? = null,
    var endId: Long? = null
) {

    // Along with @Ignore main constructor eliminate kotlin 1.9 + room warning
    constructor() : this(nightscoutSystemId = null, nightscoutId = null, pumpType = null, pumpSerial = null, temporaryId = null, pumpId = null, startId = null, endId = null)

    companion object {

        /** In [pumpType]: not a pump, but a daily total that AAPS calculated and keeps. */
        const val PUMP_TYPE_CACHE = "CACHE"
    }
}
