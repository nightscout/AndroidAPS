package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import kotlin.concurrent.Volatile

/**
 * Hears a sensor of the ONE+ / G7 family that a scan found.
 *
 * [onDevice] is called on a background thread: go to the main thread for the UI.
 */
fun interface G7ScanListener {
    fun onDevice(result: G7ScanResult)
}

/**
 * Outcome of a bounded pre-connect ADV wait.
 *
 * @param target the awaited MAC, or null when it stayed silent for the whole window.
 * @param foreign other ONE+ / G7-family transmitters heard during the same window. A non-empty
 *   [foreign] with a null [target] is the signature of a **stale stored MAC** (sensor replaced, or
 *   started into the other slot): a ONE+ is right there, it is simply not the one we wait for.
 */
data class G7AdvWaitResult(
    val target: G7ScanResult? = null,
    val foreign: List<G7ScanResult> = emptyList(),
) {

    /** Strongest foreign transmitter heard, for the "wrong MAC?" diagnostic. */
    fun strongestForeign(): G7ScanResult? = foreign.maxByOrNull { it.rssi }
}

interface G7BleScanner {
    fun startScan(listener: G7ScanListener)
    fun stopScan()
    fun isScanning(): Boolean

    /**
     * Tell the scanner what the slot's store now knows about its sensor, so later advertisements
     * are ranked and sticky-matched against it.
     *
     * Called after a successful authentication and after the identity is saved. The default does
     * nothing, which is right for a scanner that does not rank anything.
     */
    fun updateSessionHint(session: G7StoredSession?) = Unit

    /**
     * Block until [address] is seen in ADV (or timeout), also reporting any other ONE+ family
     * transmitter heard in the same window.
     *
     * A [stopScan] from the screen does not cut this wait short: it is a scan of its own.
     */
    fun awaitTarget(address: String, timeoutMs: Long): G7AdvWaitResult = G7AdvWaitResult()
}

/**
 * A system that gives no more results to an app that starts scans too often: Android. See [G7ScanBudget]. iOS and the
 * emulator have no such limit.
 */
fun interface G7ScanLimit {

    /** Whether the screen is on. Android gives no results of a scan without a filter while it is off. */
    fun screenOn(): Boolean
}

/**
 * No-op scanner for unit tests / Stub driver path.
 */
class G7BleScannerStub : G7BleScanner {
    @Volatile
    private var scanning = false

    override fun startScan(listener: G7ScanListener) {
        scanning = true
    }

    override fun stopScan() {
        scanning = false
    }

    override fun isScanning(): Boolean = scanning
}
