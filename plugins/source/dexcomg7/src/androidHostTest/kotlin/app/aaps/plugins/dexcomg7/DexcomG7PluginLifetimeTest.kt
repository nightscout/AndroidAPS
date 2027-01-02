package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverStub
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7InstalledApps
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScannerStub
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import app.aaps.shared.tests.AAPSLoggerTest
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * When the work of the Dexcom ONE+ plugin runs.
 *
 * Nothing may run for a user who never enables the plugin, and nothing may keep running after
 * `onStop`. The state flows must still answer while the plugin is off, because the overview reads
 * them for every BG source.
 */
class DexcomG7PluginLifetimeTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var config: Config
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var activePlugin: ActivePlugin

    private lateinit var driver: G7CgmDriverStub
    private lateinit var host: FakeHost
    private lateinit var plugin: DexcomG7Plugin

    @BeforeEach
    fun setup() = runTest {
        whenever(certsLoader.isLoaded()).thenReturn(true)
        whenever(certsLoader.load()).thenReturn(true)
        whenever(certsLoader.stored).thenReturn(certsStored)
        whenever(persistenceLayer.getBgReadingsDataFromTime(any(), any())).thenReturn(emptyList())
        driver = G7CgmDriverStub()
        host = FakeHost(driver)
        plugin = pluginWith(host)
    }

    private val alertRaiser: DexcomG7AlertRaiser = mock()
    private val certsLoader: DexcomG7CertsLoader = mock()
    private val certsStored = MutableStateFlow(0)

    private fun pluginWith(fakeHost: FakeHost) = DexcomG7Plugin(
        rh, AAPSLoggerTest(), preferences, config, notificationManager, fakeHost, persistenceLayer,
        activePlugin, rxBus, alertRaiser, certsLoader,
    )

    @Test
    fun `a plugin that was never started runs nothing and its flows still answer`() {
        assertThat(plugin.hasRunningWork()).isFalse()
        assertThat(plugin.sensorState.value).isEqualTo(CgmSensorState())
        assertThat(plugin.lifecycle.value).isNull()
    }

    @Test
    fun `the warm-up status follows the driver without a running collector`() {
        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.WARMING, remainingMs = 60_000L))

        assertThat(plugin.sensorState.value.warmup).isNotNull()
        assertThat(plugin.hasRunningWork()).isFalse()

        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY))

        assertThat(plugin.sensorState.value.warmup).isNull()
    }

    @Test
    fun `nothing keeps running after onStop`() = runTest {
        plugin.onStart()
        // A lost link arms the reconnect watchdog: a coroutine that waits five minutes.
        plugin.onSession(up = false, reason = "link lost")
        assertThat(plugin.hasRunningWork()).isTrue()

        plugin.onStop()

        assertThat(plugin.hasRunningWork()).isFalse()
    }

    /** A running sensor can ask for the certificates at any time, so they are here before. */
    @Test
    fun `the start gets the certificates and onStop ends the wait for another try`() = runTest {
        whenever(certsLoader.load()).thenReturn(false)
        plugin.onStart()
        verify(certsLoader, timeout(5_000)).load()

        plugin.onStop()

        assertThat(plugin.hasRunningWork()).isFalse()
    }

    /** Issue 5958: a running sensor asked for the certificates, and nothing brought it back. */
    @Test
    fun `a sensor that stopped without the certificates is connected again when they are here`() = runTest {
        certificatesHere(false)
        // The session that stopped is not let go yet at the first question.
        val stopped = StoppingDriver(refusals = 1)
        val waiting = pluginWith(FakeHost(stopped))
        waiting.onStart()
        verify(certsLoader, timeout(5_000)).load()
        val atStart = stopped.resumeCalls.get()

        certificatesHere(true)
        stopped.stopWithoutCertificates(waiting)

        awaitUntil { stopped.resumeCalls.get() == atStart + 2 }
        assertThat(stopped.resumeCalls.get()).isEqualTo(atStart + 2)
        waiting.onStop()
    }

    @Test
    fun `a pre-soak sensor that stopped without the certificates is connected again and the main sensor is left alone`() = runTest {
        certificatesHere(false)
        val main = StoppingDriver()
        val presoak = StoppingDriver()
        val twoSensors = FakeHost(main, staging = presoak)
        twoSensors.slotStore(twoSensors.stagingNamespace).saveSlotProgress(present = true, validEgvCount = 0)
        val waiting = pluginWith(twoSensors)
        waiting.onStart()
        verify(certsLoader, timeout(5_000)).load()
        val mainAtStart = main.resumeCalls.get()
        val presoakAtStart = presoak.resumeCalls.get()

        certificatesHere(true)
        presoak.stopWithoutCertificates()

        awaitUntil { presoak.resumeCalls.get() > presoakAtStart }
        assertThat(presoak.resumeCalls.get()).isEqualTo(presoakAtStart + 1)
        assertThat(main.resumeCalls.get()).isEqualTo(mainAtStart)
        waiting.onStop()
    }

    /** The wizard downloads them by itself. The plugin waits up to an hour for its own next try. */
    @Test
    fun `a stopped sensor is connected at once when the start wizard has stored the certificates`() = runTest {
        certificatesHere(false)
        val stopped = StoppingDriver()
        val waiting = pluginWith(FakeHost(stopped))
        waiting.onStart()
        verify(certsLoader, timeout(5_000)).load()
        stopped.stopWithoutCertificates(waiting)
        verify(certsLoader, timeout(5_000).times(2)).load()
        val before = stopped.resumeCalls.get()

        certificatesHere(true)
        certsStored.value++

        awaitUntil { stopped.resumeCalls.get() > before }
        assertThat(stopped.resumeCalls.get()).isEqualTo(before + 1)
        waiting.onStop()
    }

    @Test
    fun `a watch without certificates starts the download of the plugin`() = runTest {
        whenever(preferences.get(DexcomG7BooleanKey.WatchDirect)).thenReturn(true)
        whenever(preferences.observe(DexcomG7BooleanKey.WatchDirect)).thenReturn(MutableStateFlow(true))
        whenever(preferences.observe(DexcomG7BooleanKey.WatchReadingsToLoop)).thenReturn(MutableStateFlow(false))
        certificatesHere(false)
        val sent = CopyOnWriteArrayList<EventData.CgmWatchDirect>()
        val withWatch = FakeHost(CountingDriver(), watch = { sent += it })
        withWatch.slotStore(null).apply {
            saveIdentity(G7SensorIdentity(pin = "4826"))
            saveLastMac(MAC)
            saveSharedKey(ByteArray(16))
        }
        val waiting = pluginWith(withWatch)
        waiting.onStart()
        verify(certsLoader, timeout(5_000)).load()
        awaitUntil { sent.isNotEmpty() }
        assertThat(sent.last().active).isTrue()

        rxBus.send(EventData.CgmWatchStatus(EventData.CgmWatchState.REFUSED, address = MAC, detail = "${G7PairingCerts.MESSAGE_MISSING}: test"))

        verify(certsLoader, timeout(5_000).times(2)).load()
        waiting.onStop()
        assertThat(sent.last().active).isFalse()
    }

    /** Each new session ends the "sensor failed" alert and raises it again, so the alarm would ring every few minutes. */
    @Test
    fun `the reconnect watchdog tries the download and not the sensor while the certificates are missing`() = runTest {
        certificatesHere(false)
        val stopped = StoppingDriver()
        val waiting = pluginWith(FakeHost(stopped))
        waiting.reconnectWatchdogMs = 20L
        waiting.onStart()
        val atStart = stopped.resumeCalls.get()

        stopped.stopWithoutCertificates(waiting)
        waiting.onSession(up = false, reason = "${G7PairingCerts.MESSAGE_MISSING}: test")

        verify(certsLoader, timeout(5_000).atLeast(5)).load()
        assertThat(stopped.resumeCalls.get()).isEqualTo(atStart)

        certificatesHere(true)
        awaitUntil { stopped.resumeCalls.get() > atStart }
        assertThat(stopped.resumeCalls.get()).isGreaterThan(atStart)
        waiting.onStop()
    }

    /** A sensor that is connected by a stopped plugin is held by nobody who reads it. */
    @Test
    fun `onStop ends the download before the driver is shut down`() = runTest {
        val ended = AtomicBoolean(false)
        whenever(certsLoader.load()).doSuspendableAnswer {
            try {
                awaitCancellation()
            } finally {
                ended.set(true)
            }
        }
        var endedAtShutdown: Boolean? = null
        val watched = object : G7CgmDriver by G7CgmDriverStub() {
            override fun shutdown() {
                if (endedAtShutdown == null) endedAtShutdown = ended.get()
            }
        }
        val downloading = pluginWith(FakeHost(watched))
        downloading.onStart()
        verify(certsLoader, timeout(5_000)).load()

        downloading.onStop()

        assertThat(endedAtShutdown).isTrue()
    }

    private suspend fun certificatesHere(here: Boolean) {
        whenever(certsLoader.isLoaded()).thenReturn(here)
        whenever(certsLoader.load()).thenReturn(here)
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10L)
    }

    @Test
    fun `a database write still waiting is cancelled by onStop`() = runTest {
        // The write of a reading never returns, so only onStop can end it. The watchdog is not
        // involved here: onStop cancels the watchdog on its own, this checks the rest of the work.
        whenever(persistenceLayer.insertCgmSourceData(any(), any(), any(), anyOrNull())).doSuspendableAnswer { awaitCancellation() }
        plugin.onStart()
        plugin.onGlucose(G7GlucoseSample(mgdl = 120.0, timestampMs = System.currentTimeMillis(), sequence = 900_001L))
        assertThat(plugin.hasRunningWork()).isTrue()

        plugin.onStop()

        assertThat(plugin.hasRunningWork()).isFalse()
    }

    // After the pre-soak sensor took over, or from the watch, a reading has no sequence the phone knows. Then only the
    // times of the stored readings keep it from going in twice, and doubled readings limit the loop.
    @Test
    fun `a reading already stored is not taken again after a start, whichever sensor it was stored for`() = runTest {
        DexcomG7Ingest.clearDedupForTests()
        val stored = System.currentTimeMillis() - 10 * 60_000L
        whenever(persistenceLayer.getBgReadingsDataFromTime(any(), any())).thenReturn(
            listOf(GV(timestamp = stored, value = 120.0, raw = null, noise = null, trendArrow = TrendArrow.FLAT, sourceSensor = SourceSensor.UNKNOWN))
        )

        plugin.onStart()

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = stored + 3_000L, sequence = 5L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 122.0, timestampMs = stored + 5 * 60_000L, sequence = 6L))).isTrue()
        plugin.onStop()
        DexcomG7Ingest.clearDedupForTests()
    }

    @Test
    fun `a start after a stop gets working again`() = runTest {
        plugin.onStart()
        plugin.onStop()

        plugin.onStart()
        plugin.onSession(up = false, reason = "link lost")

        assertThat(plugin.hasRunningWork()).isTrue()
        plugin.onStop()
        assertThat(plugin.hasRunningWork()).isFalse()
    }

    @Test
    fun `late driver callbacks after onStop start no work`() = runTest {
        plugin.onStart()
        plugin.onStop()

        plugin.onSession(up = false, reason = "link lost")
        plugin.onGlucose(G7GlucoseSample(mgdl = 120.0, timestampMs = System.currentTimeMillis(), sequence = 900_002L))
        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.RECONNECTING, message = "late"))

        assertThat(plugin.isStopped()).isTrue()
        assertThat(plugin.hasWorkScope()).isFalse()
        assertThat(plugin.isReconnectWatchdogArmed()).isFalse()
        assertThat(plugin.hasRunningWork()).isFalse()
    }

    @Test
    fun `user actions after onStop are refused and connect nothing`() = runTest {
        plugin.onStart()
        plugin.onStop()
        val attachesBefore = host.attachCount

        assertThat(plugin.beginStaging("AA:BB:CC:DD:EE:FF")).isFalse()
        assertThat(plugin.promoteStagingToProduction(allowEarly = true))
            .isEqualTo(PromotionResult.Rejected(PromotionRejectReason.STAGING_ABSENT))

        // beginStaging attaches the pre-soak driver before it connects. It never got that far.
        assertThat(host.attachCount).isEqualTo(attachesBefore)
        assertThat(plugin.hasWorkScope()).isFalse()
        assertThat(plugin.sensorState.value.secondSensor).isNull()
    }

    @Test
    fun `onStop finishes its work even when the driver throws`() = runTest {
        val throwing = ThrowingDriver()
        val throwingHost = FakeHost(throwing)
        val stopping = pluginWith(throwingHost)
        stopping.onStart()
        stopping.onSession(up = false, reason = "link lost")
        assertThat(stopping.hasRunningWork()).isTrue()

        stopping.onStop()

        assertThat(throwing.shutdownCalls).isEqualTo(2) // production and staging slot, both tried
        assertThat(throwingHost.sessionServiceWanted).contains(false)
        assertThat(stopping.hasWorkScope()).isFalse()
        assertThat(stopping.hasRunningWork()).isFalse()
    }

    @Test
    fun `onStop does not build a driver only to shut it down`() = runTest {
        val noDriverYet = FakeHost(driver, built = false)
        val stopping = pluginWith(noDriverYet)
        stopping.onStart()
        val requestsBefore = noDriverYet.driverRequests

        stopping.onStop()

        assertThat(noDriverYet.driverRequests).isEqualTo(requestsBefore)
        assertThat(noDriverYet.sessionServiceWanted).contains(false)
    }

    @Test
    fun `the reconnect watchdog keeps asking while the session stays down`() = runTest {
        // The session is down and no new "session down" follows: a new session that fails before its
        // link is up reports only an error. One question was all the phone asked before.
        val asked = CountingDriver()
        val asking = pluginWith(FakeHost(asked))
        asking.reconnectWatchdogMs = 20L
        asking.onStart()

        asking.onSession(up = false, reason = "link lost")

        val deadline = System.currentTimeMillis() + 5_000L
        while (asked.resumeCalls.get() < 3 && System.currentTimeMillis() < deadline) Thread.sleep(10L)
        assertThat(asked.resumeCalls.get()).isAtLeast(3)

        asking.onStop()
        assertThat(asking.hasRunningWork()).isFalse()
    }

    @Test
    fun `the reconnect watchdog stops asking when the session is up`() = runTest {
        val asked = CountingDriver()
        val asking = pluginWith(FakeHost(asked))
        asking.reconnectWatchdogMs = 20L
        asking.onStart()
        asking.onSession(up = false, reason = "link lost")

        asking.onSession(up = true, reason = "session_reconnected")

        assertThat(asking.isReconnectWatchdogArmed()).isFalse()
        asking.onStop()
    }

    @Test
    fun `a repair tap says REPAIRING at once, before the session removes the bond`() {
        val asked = AtomicInteger(0)
        val repairing = pluginWith(FakeHost(object : G7CgmDriver by G7CgmDriverStub() {
            override fun requestBondRepair() {
                asked.incrementAndGet()
            }
        }))
        repairing.onBondRepair(G7BondRepairState.BROKEN)

        repairing.requestBondRepair()

        assertThat(asked.get()).isEqualTo(1)
        assertThat(repairing.bondRepair.value).isEqualTo(G7BondRepairState.REPAIRING)
    }

    @Test
    fun `a broken link is handed to the alerts only while a sensor is stored`() = runTest {
        plugin.onStart()
        plugin.onBondRepair(G7BondRepairState.BROKEN)

        verify(alertRaiser, never()).phoneLink(eq(G7BondRepairState.BROKEN), any(), any())

        host.slotStore(null).saveIdentity(G7SensorIdentity(pin = "1001"))
        plugin.onBondRepair(G7BondRepairState.BROKEN)

        verify(alertRaiser).phoneLink(eq(G7BondRepairState.BROKEN), any(), any())
        plugin.onStop()
    }

    @Test
    fun `a repair tap does nothing when the bond is not broken`() {
        val asked = AtomicInteger(0)
        val repairing = pluginWith(FakeHost(object : G7CgmDriver by G7CgmDriverStub() {
            override fun requestBondRepair() {
                asked.incrementAndGet()
            }
        }))

        repairing.requestBondRepair()

        assertThat(asked.get()).isEqualTo(0)
        assertThat(repairing.bondRepair.value).isEqualTo(G7BondRepairState.NONE)
    }

    /** A driver whose session never comes up, and which counts how often it was asked to resume. */
    private class CountingDriver(inner: G7CgmDriver = G7CgmDriverStub()) : G7CgmDriver by inner {

        val resumeCalls = AtomicInteger(0)

        override fun isSessionUp(): Boolean = false

        override fun resumeStoredSession(): Boolean {
            resumeCalls.incrementAndGet()
            return false
        }
    }

    /** A driver whose sensor asks for the certificates. [refusals]: how often it cannot start again after that. */
    private class StoppingDriver(private val refusals: Int = 0, inner: G7CgmDriver = G7CgmDriverStub()) : G7CgmDriver by inner {

        val resumeCalls = AtomicInteger(0)
        private val refusalsLeft = AtomicInteger(0)
        private val watchers = CopyOnWriteArrayList<G7GlucoseWatcher>()

        @Volatile
        private var state = G7WarmupState(phase = G7WarmupState.Phase.IDLE)

        override fun addWatcher(watcher: G7GlucoseWatcher) {
            watchers.addIfAbsent(watcher)
        }

        override fun removeWatcher(watcher: G7GlucoseWatcher) {
            watchers.remove(watcher)
        }

        override fun isSessionUp(): Boolean = false
        override fun warmupState(): G7WarmupState = state

        /** The order of the real session: first the state, then the error. */
        fun stopWithoutCertificates(vararg alsoTell: G7GlucoseWatcher) {
            val message = "${G7PairingCerts.MESSAGE_MISSING}: test"
            refusalsLeft.set(refusals)
            state = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = message)
            (watchers + alsoTell).distinct().forEach { it.onError(message, fatal = true) }
        }

        override fun resumeStoredSession(): Boolean {
            resumeCalls.incrementAndGet()
            if (refusalsLeft.getAndDecrement() > 0) return false
            state = G7WarmupState(phase = G7WarmupState.Phase.CONNECTING)
            return true
        }
    }

    /** A driver whose stop calls all throw, as a broken Bluetooth stack can. */
    private class ThrowingDriver(inner: G7CgmDriver = G7CgmDriverStub()) : G7CgmDriver by inner {

        var shutdownCalls = 0

        override fun removeWatcher(watcher: G7GlucoseWatcher) = throw IllegalStateException("removeWatcher failed")

        override fun shutdown() {
            shutdownCalls++
            throw IllegalStateException("shutdown failed")
        }
    }

    /**
     * Everything the plugin asks of the phone, answered without Bluetooth or a file.
     *
     * @param built whether the registry already holds the driver instances.
     */
    private class FakeHost(
        private val driver: G7CgmDriver, private val built: Boolean = true, private val staging: G7CgmDriver = driver,
        private val watch: DexcomG7WatchTransport? = null,
    ) : DexcomG7Host {

        private val stores = mutableMapOf<String?, G7SensorStore>()

        /** Calls that would build a driver in the real registry. */
        var driverRequests = 0
        var attachCount = 0
        val sessionServiceWanted = mutableListOf<Boolean>()

        override fun watchTransport(rxBus: RxBus): DexcomG7WatchTransport? = watch

        override fun attachPlatform(driver: G7CgmDriver) {
            attachCount++
        }

        override fun slotStore(namespace: String?): G7SensorStore =
            stores.getOrPut(namespace) { G7SensorStore(MemoryPrefs()) }

        override fun pairingCertsStore(): G7PairingCertsStore = G7PairingCertsStore(MemoryPrefs())
        override fun refusalStore(): G7AuthRefusalStore = G7AuthRefusalStore(MemoryPrefs())
        override val stagingNamespace: String = "staging"
        override val installedApps: G7InstalledApps? = null
        override fun productionDriver(): G7CgmDriver = driver.also { driverRequests++ }
        override fun stagingDriver(): G7CgmDriver = staging.also { driverRequests++ }
        override fun existingProductionDriver(): G7CgmDriver? = driver.takeIf { built }
        override fun existingStagingDriver(): G7CgmDriver? = staging.takeIf { built }
        override fun attachProductionDriver(watcher: G7GlucoseWatcher): G7CgmDriver =
            driver.also { it.addWatcher(watcher) }

        override fun promoteStagingInstance(): G7CgmDriver? = null
        override fun setSessionServiceWanted(wanted: Boolean) {
            sessionServiceWanted += wanted
        }
        override fun screenScanner(): G7BleScanner = G7BleScannerStub()
        override suspend fun driverLog(): DexcomG7Host.DriverLog =
            DexcomG7Host.DriverLog(emptyList(), DexcomG7Strings.dexcom_g7_log_note_file)

        override fun shareLog(text: String) = Unit
    }

    /** An empty slot store in memory. */
    private class MemoryPrefs : G7SensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    if (value == null) values.remove(key) else values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }

                override fun clear() {
                    values.clear()
                }
            }.block()
        }
    }

    private companion object {

        const val MAC = "AA:BB:CC:DD:EE:01"
    }
}
