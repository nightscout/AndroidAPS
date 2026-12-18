package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanListener
import kotlin.concurrent.Volatile

/**
 * A driver that never connects. Emits FAILED on connect.
 *
 * Production never uses it; it is for tests. It never reports a reading and never claims a
 * session, so nothing downstream can mistake it for a working sensor.
 */
class G7CgmDriverStub : G7CgmDriver {

    /**
     * Watchers, copied before every walk.
     *
     * Was a `CopyOnWriteArrayList`, which is JVM only. The list is read far more often than it is
     * written, so a lock around the two writes plus a copy on read is the same bargain.
     */
    private val watcherLock = AapsLock()
    private val watchers = mutableListOf<G7GlucoseWatcher>()

    @Volatile
    private var platform: G7Platform? = null

    @Volatile
    private var warmup = G7WarmupState(phase = G7WarmupState.Phase.IDLE)

    @Volatile
    private var sessionUp = false

    override fun attach(platform: G7Platform) {
        this.platform = platform
    }

    override fun addWatcher(watcher: G7GlucoseWatcher) = watcherLock.withLock {
        if (!watchers.contains(watcher)) watchers.add(watcher)
        Unit
    }

    override fun removeWatcher(watcher: G7GlucoseWatcher) = watcherLock.withLock {
        watchers.remove(watcher)
        Unit
    }

    private fun watcherSnapshot(): List<G7GlucoseWatcher> = watcherLock.withLock { watchers.toList() }

    override fun startScan(listener: G7ScanListener) {
        G7Log.i("${G7LogMarkers.SCAN}: stub start (no LE scan)")
    }

    override fun stopScan() {
        G7Log.i("${G7LogMarkers.SCAN}: stub stop")
    }

    override fun connect(deviceAddress: String, pairingCode: String) {
        val msg = "${G7LogMarkers.STUB}: stub driver, no BLE"
        warmup = G7WarmupState(
            phase = G7WarmupState.Phase.FAILED,
            message = msg,
        )
        sessionUp = false
        G7Log.i("${G7LogMarkers.SESSION}: stub connect → FAILED")
        G7Log.i(
            "${G7LogMarkers.WARMUP}: phase=${warmup.phase} remainingMs=null msg=${warmup.message}",
        )
        G7Log.e("${G7LogMarkers.ERROR}: $msg fatal=false")
        val current = watcherSnapshot()
        current.forEach { it.onWarmup(warmup) }
        current.forEach { it.onError(msg, fatal = false) }
        current.forEach { it.onSession(false, msg) }
    }

    override fun disconnect() {
        sessionUp = false
        warmup = G7WarmupState(phase = G7WarmupState.Phase.IDLE)
        G7Log.i("${G7LogMarkers.SESSION}: stub disconnect")
        watcherSnapshot().forEach { it.onSession(false, "disconnect") }
    }

    override fun shutdown() {
        disconnect()
        watcherLock.withLock { watchers.clear() }
        G7Log.i("${G7LogMarkers.SESSION}: stub shutdown")
    }

    override fun warmupState(): G7WarmupState = warmup

    override fun isSessionUp(): Boolean = sessionUp

    companion object {
        val instance: G7CgmDriverStub by lazy { G7CgmDriverStub() }
    }
}
