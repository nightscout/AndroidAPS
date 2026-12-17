package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.scan.G7AdvWaitResult
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanListener
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** Hears the advertisements of the emulated [sensors]. */
internal class EmulatedG7Scanner(private val sensors: G7EmulatedSensors, private val clock: G7EmulatorClock) : G7BleScanner {

    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher)
    private val jobLock = AapsLock()
    private var job: Job? = null

    override fun startScan(listener: G7ScanListener) = jobLock.withLock {
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                sensors.advertisements().forEach(listener::onDevice)
                delay(1.seconds)
            }
        }
    }

    override fun stopScan() = jobLock.withLock {
        job?.cancel()
        job = null
    }

    override fun isScanning(): Boolean = jobLock.withLock { job != null }

    override fun awaitTarget(address: String, timeoutMs: Long): G7AdvWaitResult {
        val foreign = LinkedHashMap<String, G7ScanResult>()
        val endMs = clock.elapsedMs() + timeoutMs
        while (true) {
            val (target, others) = sensors.advertisements().partition { it.address.equals(address, ignoreCase = true) }
            others.forEach { foreign[it.address] = it }
            if (target.isNotEmpty() || clock.elapsedMs() >= endMs) return G7AdvWaitResult(target.firstOrNull(), foreign.values.toList())
            clock.sleep(POLL_MS)
        }
    }

    private companion object {

        const val POLL_MS = 100L
    }
}
