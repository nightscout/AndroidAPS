package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Keeps all that a driver tells. */
internal class Seen : G7GlucoseWatcher {

    // The driver calls from its own thread
    private val allReadings = MutableStateFlow(emptyList<G7GlucoseSample>())
    private val allPhases = MutableStateFlow(emptyList<G7WarmupState>())
    private val allErrors = MutableStateFlow(emptyList<String>())
    val readings get() = allReadings.value
    val phases get() = allPhases.value
    val errors get() = allErrors.value
    override fun onWarmup(state: G7WarmupState) = allPhases.update { it + state }
    override fun onGlucose(sample: G7GlucoseSample) = allReadings.update { it + sample }
    override fun onSession(up: Boolean, reason: String?) = Unit
    override fun onError(message: String, fatal: Boolean) = allErrors.update { it + message }
}

/** Waits on the real clock, as the driver does. */
internal fun await(what: String, seen: Seen, timeout: Duration = 40.seconds, reached: () -> Boolean) {
    val start = TimeSource.Monotonic.markNow()
    while (!reached()) {
        assertTrue(start.elapsedNow() < timeout, "$what. errors=${seen.errors} phases=${seen.phases.map { it.phase to it.message }}")
        sleepBlocking(50)
    }
}
