package app.aaps.pump.diaconn.api

/**
 * The Diaconn cloud, where the driver sends the pump log when the user turned on "Send pump logs to the Diaconn Cloud".
 * Never used while the pump is emulated. The Android one is [DiaconnRetrofitCloud].
 */
interface DiaconnCloud {

    /**
     * The newest log the cloud has of this pump, as wrapping count * 10000 + log number, -1 for none; null when the cloud
     * did not answer. Waits for the answer.
     */
    fun lastLogNumber(pumpUid: String, pumpVersion: String, incarnation: Int): Long?

    /** Sends [logs] of this pump. Does not wait for it: [onFailed] runs later, when they did not arrive. */
    fun upload(pumpUid: String, pumpVersion: String, incarnation: Int, logs: List<DiaconnCloudLog>, onFailed: () -> Unit)
}

/** One record of the pump log as the cloud takes it: its number and wrapping count, its 12 bytes in hex, and the kind of send. */
data class DiaconnCloudLog(val number: Long, val wrappingCount: Int, val data: String, val actType: String)
