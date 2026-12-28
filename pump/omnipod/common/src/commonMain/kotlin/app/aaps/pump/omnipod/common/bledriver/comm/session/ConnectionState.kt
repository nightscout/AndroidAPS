package app.aaps.pump.omnipod.common.bledriver.comm.session


/** Interval (ms) for polling when waiting to stop connecting. Used by `CentralBleConnection`. */
const val STOP_CONNECTING_CHECK_INTERVAL_MS = 500L

sealed class ConnectionState

object Connecting : ConnectionState()
object Connected : ConnectionState()
object NotConnected : ConnectionState()

data class ConnectionWaitCondition(var timeoutMs: Long? = null, val stopConnection: StopConnecting? = null) {
    init {
        if (timeoutMs == null && stopConnection == null) {
            throw IllegalArgumentException("One of timeoutMs or stopConnection has to be non null")
        }
        if (timeoutMs != null && stopConnection != null) {
            throw IllegalArgumentException("One of timeoutMs or stopConnection has to be null")
        }
    }
}
