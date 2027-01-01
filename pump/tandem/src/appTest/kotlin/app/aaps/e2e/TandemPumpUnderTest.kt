package app.aaps.e2e

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.tandem.common.events.EventPumpConnectionParametersChanged
import app.aaps.pump.tandem.TandemOptions
import app.aaps.pump.tandem.common.comm.link.EmulatorTandemLinkFactory
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.di.TandemAccessors
import app.aaps.pump.tandem.emulator.TandemEmulatorTransport
import app.aaps.pump.tandem.emulator.TandemPumpEmulator
import app.aaps.pump.tandem.emulator.TandemPumpState
import app.aaps.pump.tandem.mobi.TandemMobiPumpPlugin
import app.aaps.pump.tandem.mobi.ui.wizard.TandemMobiConnectionWizardViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

/**
 * The Tandem Mobi for [PumpScenario].
 *
 * The pairing is not tested here: a Tandem pairs through pumpX2 itself (`TandemPairingManager`, with its own
 * authentication), not through the driver's link, so the emulator cannot take part in it. [pair] therefore stores what a
 * finished pairing stores and sends what the wizard sends at its end. Everything after it goes through the link.
 */
class TandemPumpUnderTest : PumpUnderTest {

    override val emulatorOption = TandemOptions.EMULATE_TANDEM
    override val pluginName: String = TandemMobiPumpPlugin::class.java.simpleName

    /** A first guess with room, to be set from what a run shows: the status reads, the clock and the history. */
    override val maxCommandsPerStatusRead = 30

    /** The driver keeps its pumpX2 link open while it runs, by design. */
    override val keepsLinkOpen = true

    private val accessors get() = testGraphs.rootGraph as TandemAccessors

    private val transport: TandemEmulatorTransport
        get() = checkNotNull(accessors.tandemLinkFactory as? EmulatorTandemLinkFactory) { "The Tandem emulator is not active" }.transport

    override fun control(): PumpEmulatorControl = transport

    /** What the emulated pump holds, for a Tandem test that sets or checks a value the shared control has not. */
    val pumpState: TandemPumpState get() = transport.pumpState

    /** The emulated pump, for the Tandem-only faults (`loseAnswersTo`, `reportNextLastBolusLate`). */
    val emulator: TandemPumpEmulator get() = transport.emulator

    /** The driver talks to the pump through its service, which Android binds a moment after the plugin start. */
    override fun awaitStarted(scenario: PumpScenario) {
        val service = TandemMobiPumpPlugin::class.java.getDeclaredField("tandemService").apply { isAccessible = true }
        scenario.awaitTrue("the Tandem service is bound") { service.get(accessors.tandemMobiPumpPlugin) != null }
    }

    /**
     * As `TandemPairingManager` ends a pairing (address, name, API version, serial, a new pump in PumpSync, status 100),
     * then as the wizard ends (the latches cleared, the reconnect event).
     */
    override fun pair(scenario: PumpScenario) {
        val state = transport.pumpState
        val preferences = testGraphs.preferences
        // The app's tests have no pumpX2, so the version is found by its numbers, as the pairing finds it from the answer.
        val apiVersion = TandemPumpApiVersion.entries.first { it.isMobi() && it.majorVersion == state.apiMajor && it.minorVersion == state.apiMinor }
        preferences.put(TandemStringPreferenceKey.PumpAddress, EMULATED_ADDRESS)
        preferences.put(TandemStringPreferenceKey.PumpName, EMULATED_NAME)
        preferences.put(TandemStringPreferenceKey.PumpApiVersion, apiVersion.name)
        preferences.put(TandemStringPreferenceKey.PumpSerial, state.serialNumber.toString())
        accessors.tandemPumpStatus.serialNumber = state.serialNumber
        accessors.tandemPumpStatus.tandemPumpFirmware = apiVersion
        runBlocking { testGraphs.pumpSync.connectNewPump() }
        preferences.put(TandemIntPreferenceKey.PumpPairStatus, PAIRED)

        accessors.tandemPumpStatus.preventQueueExecution = false
        accessors.tandemPumpUtil.preventReconnect = false
        testGraphs.rxBus.send(EventPumpConnectionParametersChanged())

        // The first connect reads the whole pump: its settings, its profile and its history.
        scenario.awaitTrue("the pump is ready", PAIR_TIMEOUT) { accessors.tandemMobiPumpPlugin.isInitialized() }
        scenario.awaitQueueIdle(PAIR_TIMEOUT)
    }

    /** As the user removes the pump in the wizard: a disconnect, then all pairing data cleared. */
    override fun unpair(scenario: PumpScenario) {
        val viewModels = ViewModelStore()
        val done = CountDownLatch(1)
        try {
            lateinit var wizard: TandemMobiConnectionWizardViewModel
            scenario.onMain {
                wizard = ViewModelProvider(viewModels, testGraphs.viewModelFactory).get(TandemMobiConnectionWizardViewModel::class.java)
                wizard.tearDownExistingPump { done.countDown() }
            }
            check(done.await(UNPAIR_TIMEOUT, TimeUnit.MILLISECONDS)) { "The pump was not removed" }
        } finally {
            scenario.onMain { viewModels.clear() }
        }
        scenario.awaitQueueIdle()
        scenario.awaitTrue("no pump is paired") { testGraphs.preferences.get(TandemStringPreferenceKey.PumpAddress).isEmpty() }
    }

    override fun restoreEmulator(saved: ByteArray, emulators: PumpEmulators) {
        emulators.getOrCreate(TandemPumpEmulator.KEY) { TandemPumpEmulator.restore(saved) }
    }

    private companion object {

        /** Not a real pump's address. The emulator link does not use it. */
        const val EMULATED_ADDRESS = "00:00:00:00:00:00"
        const val EMULATED_NAME = "Tandem Mobi (emulated)"

        /** `TandemPairingManager`: a pairing that is done. */
        const val PAIRED = 100

        /** The first connect reads the settings, the profile and up to 1000 history records. */
        const val PAIR_TIMEOUT = 120_000L
        /** The removal first tries to cancel the temp basal through the queue, which waits for the link. */
        const val UNPAIR_TIMEOUT = 60_000L
    }
}
