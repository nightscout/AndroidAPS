package app.aaps.implementation.plugin

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

/**
 * That a category elects the plugin this build forces on, also when a stored choice stands before it in the list.
 *
 * The case from a real phone: an AAPSClient is forced to NSClient BG, but xDrip+ BG was still stored as enabled
 * (probably from an imported settings file) and stands earlier in the list. The election took the first enabled plugin, so
 * xDrip+ BG became the active BG source of the client, and NSClient BG was stopped as "one of the others". The
 * tests use the PUMP category, because a pump plugin is the easiest one to build; the election code is the same
 * for every category.
 */
class PluginStoreElectionTest : TestBase() {

    /** A plugin that is also a `Pump`, without hand-writing the ~33 members. */
    private class TestPumpPlugin(
        aapsLogger: AAPSLogger,
        rh: TextResolver,
        notificationManager: NotificationManager,
        delegate: Pump,
        description: PluginDescription,
        private val pumpName: String
    ) : PluginBase(description, aapsLogger, rh, notificationManager), Pump by delegate {

        override val name: String get() = pumpName
    }

    private fun pump(name: String, forcedOn: Boolean = false): PluginBase {
        val description = PluginDescription().mainType(PluginType.PUMP)
        if (forcedOn) description.enforce(EnforcedState.Enabled)
        return TestPumpPlugin(aapsLogger, mock<TextResolver>(), mock<NotificationManager>(), mock<Pump>(), description, name)
    }

    private fun storeWith(vararg plugins: PluginBase): PluginStore =
        PluginStore(aapsLogger, mock<Preferences>(), { mock<PumpWithConcentration>() }).also { it.plugins = plugins.toList() }

    private fun elect(sut: PluginStore, vararg plugins: PluginBase): PluginBase? {
        val jobs = mutableListOf<Job>()
        val elected = sut.getTheOneEnabledInArray(arrayListOf(*plugins), PluginType.PUMP, jobs)
        runBlocking { jobs.joinAll() }
        return elected
    }

    @Test
    fun `a forced plugin is elected before a stored choice that stands earlier`() {
        val stored = pump("Stored choice")
        runBlocking { stored.setPluginEnabledDirectly(PluginType.PUMP, true) }
        val forced = pump("Forced on", forcedOn = true)
        val sut = storeWith(stored, forced)

        assertThat(elect(sut, stored, forced)).isSameInstanceAs(forced)

        // The stored choice is the one that is turned off, not the forced plugin
        assertThat(stored.isEnabled(PluginType.PUMP)).isFalse()
        assertThat(forced.isEnabled(PluginType.PUMP)).isTrue()
    }

    @Test
    fun `without a forced plugin the first enabled one is elected and the rest is disabled`() {
        val first = pump("First")
        val second = pump("Second")
        runBlocking { first.setPluginEnabledDirectly(PluginType.PUMP, true) }
        runBlocking { second.setPluginEnabledDirectly(PluginType.PUMP, true) }
        val sut = storeWith(first, second)

        assertThat(elect(sut, first, second)).isSameInstanceAs(first)

        assertThat(first.isEnabled(PluginType.PUMP)).isTrue()
        assertThat(second.isEnabled(PluginType.PUMP)).isFalse()
    }

    @Test
    fun `with nothing enabled nothing is elected`() {
        val disabled = pump("Disabled")
        val sut = storeWith(disabled)

        assertThat(elect(sut, disabled)).isNull()
    }

    /** The read before any election gives the same answer as the election. */
    @Test
    fun `the read before an election also takes the forced plugin`() {
        val stored = pump("Stored choice")
        runBlocking { stored.setPluginEnabledDirectly(PluginType.PUMP, true) }
        val forced = pump("Forced on", forcedOn = true)
        val sut = storeWith(stored, forced)

        assertThat(sut.activePumpInternal).isSameInstanceAs(forced)

        // A read is a read: the stored choice is still enabled
        assertThat(stored.isEnabled(PluginType.PUMP)).isTrue()
    }
}
