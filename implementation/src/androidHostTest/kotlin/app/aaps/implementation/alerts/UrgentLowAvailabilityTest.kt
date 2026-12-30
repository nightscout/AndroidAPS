package app.aaps.implementation.alerts

import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Urgent low exists only while AAPS, on a client its master, reads the sensor itself (`_docs/ALARMS.md`, decision 20). */
class UrgentLowAvailabilityTest {

    private val activePlugin: ActivePlugin = mock()
    private val preferences: Preferences = mock()
    private val config: Config = mock()
    private val rxBus: RxBus = mock()
    private val sourceSwitches = MutableSharedFlow<EventConfigBuilderChange>()
    private val masterReadsSensor = MutableStateFlow(false)

    private val sut = UrgentLowAvailability(activePlugin, preferences, config, rxBus)

    @BeforeEach
    fun setUp() {
        whenever(rxBus.toFlow(EventConfigBuilderChange::class)).thenReturn(sourceSwitches)
        whenever(preferences.observe(BooleanNonKey.MasterReadsSensor)).thenReturn(masterReadsSensor)
        whenever(preferences.get(BooleanNonKey.MasterReadsSensor)).thenAnswer { masterReadsSensor.value }
    }

    @Test
    fun `a master has it only while its source is a CGM driver`() {
        whenever(activePlugin.activeBgSource).thenReturn(mock<CgmDriver>())
        assertThat(sut.isAvailable()).isTrue()

        whenever(activePlugin.activeBgSource).thenReturn(mock<BgSource>())
        assertThat(sut.isAvailable()).isFalse()
    }

    /** No source is selected before the app start is done: that must not stop the caller. */
    @Test
    fun `without a source there is none`() {
        whenever(activePlugin.activeBgSource).thenThrow(IllegalStateException("No bg source selected"))

        assertThat(sut.isAvailable()).isFalse()
    }

    /** The flag belongs to a client. One left from an imported file or an earlier role must not change a master. */
    @Test
    fun `a master does not look at the flag of a client`() {
        whenever(activePlugin.activeBgSource).thenReturn(mock<BgSource>())
        masterReadsSensor.value = true

        assertThat(sut.isAvailable()).isFalse()
    }

    @Test
    fun `a client has it when its master has it`() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(activePlugin.activeBgSource).thenReturn(mock<BgSource>())
        assertThat(sut.isAvailable()).isFalse()

        masterReadsSensor.value = true
        assertThat(sut.isAvailable()).isTrue()
    }

    /** The alarm must end or start at the change, not at the next reading: there may be no next reading. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `it tells about a change of the source, here and on the master`() = runTest {
        var changes = 0
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { sut.changes().collect { changes++ } }
        changes = 0

        sourceSwitches.emit(EventConfigBuilderChange())
        assertThat(changes).isEqualTo(1)

        masterReadsSensor.value = true
        assertThat(changes).isEqualTo(2)
        job.cancel()
    }

    /** The settings have no card for it then. A saved booking still finds the kind ([BgAlertCatalogue.kinds]). */
    @Test
    fun `the alert settings have every BG alarm, and urgent low only while it exists`() {
        val catalogue = BgAlertCatalogue(sut)
        whenever(activePlugin.activeBgSource).thenReturn(mock<CgmDriver>())
        assertThat(catalogue.kindsInUse()).isEqualTo(BgAlert.entries)

        whenever(activePlugin.activeBgSource).thenReturn(mock<BgSource>())
        assertThat(catalogue.kindsInUse()).isEqualTo(BgAlert.entries - BgAlert.URGENT_LOW)
        assertThat(catalogue.kinds).isEqualTo(BgAlert.entries)
    }
}
