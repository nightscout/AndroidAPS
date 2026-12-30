package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.g7ElapsedMs
import app.aaps.plugins.dexcomg7.driver.g7Sleep
import app.aaps.plugins.dexcomg7.driver.gatt.G7BluetoothUuids
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvCandidate
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/**
 * [G7BleScanner] on the shared Bluetooth layer ([BleCentral]), the same code on every platform.
 *
 * What counts as a sensor (as Juggluco's `isG7`):
 * - the name `DXCM` / `DX02` (never the `DX01` Stelo, see [G7AdvCandidate.isUnsupportedStelo]), or
 * - the advertised service FEBC without a `Dexcom*` name, which a G6 has;
 * - with a [sessionHint], also the stored name and address.
 *
 * The scan of the start wizard has no filter, so a sensor without a name is listed too. The wait for a known sensor has
 * one: Android stops a scan without a filter while the screen is off.
 *
 * The 4-digit pairing code plays no part here. It is the password of the login and is not in the advertisement.
 *
 * [G7ScanListener.onDevice] is called on a background thread.
 *
 * @param slot the sensor slot that owns this scanner, for the log
 * @param limit the system's limit on scan starts, or null where there is none
 */
class G7CentralScanner(
    private val central: BleCentral,
    @Volatile private var sessionHint: G7StoredSession? = null,
    private val slot: String = G7LogMarkers.SLOT_PRODUCTION,
    private val limit: G7ScanLimit? = null,
) : G7BleScanner {

    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher)

    /** Guards [seen], [refusedStelo] and [job]. */
    private val lock = AapsLock()
    private val seen = mutableMapOf<String, G7ScanResult>()

    /** Stelo sensors already logged as refused. */
    private val refusedStelo = mutableSetOf<String>()

    /** The scan of the start wizard. [awaitTarget] has its own, so the wizard's stop does not end that wait. */
    private var job: Job? = null

    /** Filtered waits in a row that heard nothing. Only the driver's thread uses this and [silentScans]. */
    private var filteredSilentWindows = 0

    /** Scans without a filter in a row that heard nothing. */
    private var silentScans = 0

    override fun startScan(listener: G7ScanListener) = lock.withLock {
        job?.cancel()
        seen.clear()
        // The wizard starts this on the main thread, so it takes its place in the budget and never waits for one. The
        // budget keeps one start free for it.
        if (limit != null) G7ScanBudget.record(g7ElapsedMs())
        job = scope.launch {
            try {
                central.scan(ScanFilter()).collect { handle(it, listener) }
            } catch (e: BleException) {
                G7Log.e("${G7LogMarkers.SCAN}: [$slot] failed ${e.failure}")
            }
        }
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] started")
    }

    override fun stopScan() = lock.withLock {
        job?.cancel()
        job = null
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] stopped")
    }

    override fun isScanning(): Boolean = lock.withLock { job?.isActive == true }

    override fun updateSessionHint(session: G7StoredSession?) {
        sessionHint = session
    }

    /**
     * Also hears other sensors of the family, which costs no scan of its own: a wait that never hears its own sensor,
     * but another one, means that the stored address is old.
     */
    override fun awaitTarget(address: String, timeoutMs: Long): G7AdvWaitResult {
        val adapter = central.adapterState.value
        // Not for UNAUTHORIZED: Android tells no app that the user gave a permission, so only the scan below sees it.
        if (adapter != AdapterState.ON && adapter != AdapterState.UNAUTHORIZED) {
            G7Log.e("${G7LogMarkers.SCAN}: [$slot] awaitTarget: Bluetooth is $adapter")
            waitForAdapter(timeoutMs)
            return G7AdvWaitResult()
        }
        if (!awaitScanBudget()) return G7AdvWaitResult()
        // Both platforms write the address in upper case.
        val target = DeviceId(address.trim().uppercase())
        val foreign = mutableMapOf<String, G7ScanResult>()
        var heardAnything = false
        var hit: G7ScanResult? = null
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] awaitTarget started mac=***${address.takeLast(5)} timeoutMs=$timeoutMs")
        try {
            runBlocking {
                withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                    central.scan(ScanFilter(services = listOf(ADVERTISED), orDevice = target)).firstOrNull { advertisement ->
                        heardAnything = true
                        when {
                            G7AdvCandidate.isUnsupportedStelo(advertisement.name) -> noteRefusedStelo(advertisement.device.value)
                            advertisement.device == target                        -> hit = resultOf(advertisement)
                            isG7FamilyAdvertisement(advertisement.name)           -> foreign[advertisement.device.value] = resultOf(advertisement)
                        }
                        hit != null
                    }
                }
            }
        } catch (e: BleException) {
            noteFailure("awaitTarget", e.failure)
            // A refused scan says nothing about the room.
            heardAnything = true
            if (central.adapterState.value != AdapterState.ON) waitForAdapter(minOf(timeoutMs, NOT_ALLOWED_WAIT_MS))
        }
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] awaitTarget stopped")
        // After the scan has ended: this can start one more, and two at once cost twice at the moment when the
        // system's limit is near (CUBOT field log of 20/08/2026).
        noteFilteredWindow(heardAnything)
        return G7AdvWaitResult(target = hit, foreign = foreign.values.toList())
    }

    /**
     * A filtered wait cannot tell "the system gives us no results" from "the sensor sleeps": it hears only sensors, so
     * silence is normal in a home with one (CUBOT field log of 16/08/2026). So after some silent waits a scan of one
     * second without a filter listens for anything at all.
     *
     * Not while the screen is off. Android gives no results of a scan without a filter then, so its silence says nothing,
     * and the probe itself used up the budget (CUBOT field log of 20/08/2026: 16 probes, no valid one).
     */
    private fun noteFilteredWindow(heardAnything: Boolean) {
        if (limit == null) return
        if (heardAnything) {
            filteredSilentWindows = 0
            silentScans = 0
            return
        }
        filteredSilentWindows++
        if (!shouldProbe(filteredSilentWindows)) return
        filteredSilentWindows = 0
        if (!limit.screenOn()) {
            silentScans = 0
            return
        }
        if (!awaitScanBudget()) return
        val next = nextSilentScanState(silentScans, probe())
        silentScans = next.silentScans
        if (!next.backOff) return
        G7Log.w("${G7LogMarkers.SCAN}: [$slot] $SILENT_SCANS_BEFORE_BACKOFF scans without a filter heard nothing — the system may be refusing our scans, backing off")
        G7ScanBudget.blockFor(g7ElapsedMs(), G7ScanBudget.WINDOW_MS)
    }

    /** @return true when a scan without a filter heard any device, or could not run. */
    private fun probe(): Boolean = try {
        runBlocking { withTimeoutOrNull(PROBE_MS) { central.scan(ScanFilter()).first() } } != null
    } catch (e: BleException) {
        noteFailure("probe", e.failure)
        true
    }

    private fun noteFailure(what: String, failure: BleFailure) {
        val backOff = limit != null && shouldBackOff(failure.platformStatus)
        if (backOff) G7ScanBudget.blockFor(g7ElapsedMs(), G7ScanBudget.WINDOW_MS)
        G7Log.w("${G7LogMarkers.SCAN}: [$slot] $what failed $failure${if (backOff) " — backing off" else ""}")
    }

    /**
     * Waits for a place in the shared [G7ScanBudget], so two slots that wait for their sensors do not reach the
     * system's limit together. @return false when the wait was cut short, then no scan may start.
     */
    private fun awaitScanBudget(): Boolean {
        if (limit == null) return true
        var logged = false
        while (true) {
            val wait = G7ScanBudget.reserve(g7ElapsedMs())
            if (wait <= 0L) return true
            if (!logged) G7Log.i("${G7LogMarkers.SCAN}: [$slot] scan budget full, waiting ${wait}ms")
            logged = true
            if (!g7Sleep(wait.coerceAtMost(G7ScanBudget.MAX_SLEEP_SLICE_MS))) return false
        }
    }

    /**
     * Bluetooth is off or not allowed: waits for it here and does not return at once. The caller asks again as soon as this returns, so
     * it asked about 4 times a second (S10+, 22/12/2026).
     */
    private fun waitForAdapter(timeoutMs: Long) {
        runBlocking { withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) { central.adapterState.first { it == AdapterState.ON } } }
    }

    private fun handle(advertisement: Advertisement, listener: G7ScanListener) {
        val address = advertisement.device.value
        val name = advertisement.name
        // Before the FEBC rule: a Stelo advertises the same service.
        if (G7AdvCandidate.isUnsupportedStelo(name)) return noteRefusedStelo(address)
        val hint = sessionHint
        val candidate = G7AdvCandidate.isCandidate(name, address, hint)
        val familyService = ADVERTISED in advertisement.serviceUuids && name?.startsWith("Dexcom", ignoreCase = true) != true
        val familyName = G7AdvCandidate.nameMatchesSoft(name)
        if (!candidate && !familyService && !familyName) return
        // With a known sensor, a nameless neighbour is noise. A hint that has only the code from the screen knows no
        // sensor, and must not hide the nameless advertisement of a new one.
        val knowsSensor = !hint?.lastMac.isNullOrBlank() || !hint?.lastDeviceName.isNullOrBlank()
        if (knowsSensor && !candidate && !familyName) return

        val hit = resultOf(advertisement)
        // The first hit is always reported, later ones when something in them changed.
        val isNews = lock.withLock { seen.put(address, hit) != hit }
        if (!isNews) return
        val score = G7AdvCandidate.rankScore(name, address, hit.rssi, hint, hit.phoneSlotHeld, hit.serialCrc16)
        val crc = hit.serialCrc16?.toString(16)?.padStart(4, '0') ?: "?"
        G7Log.d("${G7LogMarkers.SCAN}: [$slot] device name=${name ?: "?"} rssi=${hit.rssi} slotHeld=${hit.phoneSlotHeld ?: "?"} crc=$crc score=$score addr=***${address.takeLast(5)}")
        listener.onDevice(hit)
    }

    private fun resultOf(advertisement: Advertisement): G7ScanResult {
        val dexcomData = advertisement.manufacturerData[G7AdvSlot.DEXCOM_COMPANY_ID]
        return G7ScanResult(
            address = advertisement.device.value,
            name = advertisement.name,
            rssi = advertisement.rssi,
            phoneSlotHeld = G7AdvSlot.phoneSlotHeld(dexcomData),
            serialCrc16 = G7AdvSlot.serialCrc16(dexcomData),
        ).apply { seenElapsedMs = g7ElapsedMs() }
    }

    private fun noteRefusedStelo(address: String) {
        if (lock.withLock { refusedStelo.add(address.uppercase()) }) {
            G7Log.i("${G7LogMarkers.SCAN}: [$slot] Dexcom Stelo ***${address.takeLast(5)} refused: it reads only every 15 minutes and is not made for insulin dosing")
        }
    }

    companion object {

        /** The wait before the next scan that sees whether the user has given the permission. */
        private const val NOT_ALLOWED_WAIT_MS = 10_000L

        /** The service that a G7 and a ONE+ advertise. */
        val ADVERTISED: BleUuid = BleUuid.of(G7BluetoothUuids.Advertisement)

        /** Silent filtered waits before the probe. Five, so a quiet sensor does not pay for a probe at each second wait. */
        const val SILENT_WINDOWS_BEFORE_PROBE = 5
        private const val PROBE_MS = 1_000L

        /** Silent probes before the system is taken to refuse our scans. Two, so one quiet moment is not enough. */
        const val SILENT_SCANS_BEFORE_BACKOFF = 2

        /** @property silentScans silent probes counted so far. @property backOff whether to scan less now. */
        internal data class SilentScanState(val silentScans: Int, val backOff: Boolean)

        /** The count starts again after a back-off, so a scanner that hears nothing backs off once per two probes. */
        internal fun nextSilentScanState(previous: Int, heardAnything: Boolean): SilentScanState = when {
            heardAnything                                -> SilentScanState(silentScans = 0, backOff = false)
            previous + 1 >= SILENT_SCANS_BEFORE_BACKOFF -> SilentScanState(silentScans = 0, backOff = true)
            else                                         -> SilentScanState(previous + 1, backOff = false)
        }

        internal fun shouldProbe(silentWindows: Int): Boolean = silentWindows > 0 && silentWindows % SILENT_WINDOWS_BEFORE_PROBE == 0

        /**
         * Android's codes of `ScanCallback.onScanFailed` for a scan that the system refused: 2 the app could not be
         * registered, 3 internal error, 5 no free hardware, 6 too many starts. 1 (already started) is not one of them.
         */
        internal fun shouldBackOff(platformStatus: Int?): Boolean = platformStatus in setOf(2, 3, 5, 6)

        /** A device with the family's service that is a sensor of the family: no name, or a name of the family. */
        internal fun isG7FamilyAdvertisement(name: String?): Boolean = name.isNullOrBlank() || G7AdvCandidate.nameMatchesSoft(name)
    }
}
