package app.aaps.di.metro

import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.userEntry.LogSourceOwner
import app.aaps.pump.omnipod.dash.OmnipodDashPumpModel
import app.aaps.pump.omnipod.eros.OmnipodErosPumpModel
import app.aaps.pump.omnipod.omnipod5.Omnipod5PumpModel
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

/** The names under which the drivers write into the user log. Each driver defines its own, so only the graph has them all. */
class DriverLogSourcesTest {

    private val root = testRoot()
    private val plugins = (root.contributedPlugins + root.contributedPumpDriverPlugins).values.filter { it is LogSourceOwner }
    private fun owners(name: String) = plugins.filter { plugin -> (plugin as LogSourceOwner).logSources.any { it.name == name } }
    private val driverNames = plugins.flatMap { (it as LogSourceOwner).logSources }.filterIsInstance<DriverLogSource>().map { it.name }.toSet()

    @Test
    fun `every driver has a name`() {
        assertThat(plugins).isNotEmpty()
        for (plugin in plugins) assertWithMessage(plugin::class.simpleName).that((plugin as LogSourceOwner).logSources).isNotEmpty()
    }

    /** A name in the database never changes. A driver that is new adds a name of its own and needs no change here. */
    @Test
    fun `the names that older versions stored still belong to a driver`() {
        assertThat(driverNames).containsAtLeast(
            "Aidex", "Dexcom", "DexcomG7", "Eversense", "Glimp", "Glunovo", "Instara", "Intelligo", "MM640g", "NotificationReader", "Ottai", "PocTech",
            "Random", "SiBionic", "Sino", "SyaiTag", "Tomato",
            "Carelevo", "Combo", "Dana", "DanaI", "DanaI2", "DanaR", "DanaRC", "DanaRS", "DanaRv2", "DiaconnG8", "EOPatch2", "Equil", "Insight", "Medtronic",
            "Medtrum", "Omnipod5", "OmnipodDash", "OmnipodEros", "VirtualPump"
        )
    }

    /** The app would take the entry of such a driver for its own. */
    @Test
    fun `no driver uses a name of the app`() {
        assertThat(driverNames.intersect(Sources.entries.map { it.name }.toSet())).isEmpty()
    }

    /** The log shows the icon of the first plugin with the name, so two drivers may share one only inside a family. */
    @Test
    fun `drivers with the same name have the same icon`() {
        for (name in driverNames) assertWithMessage(name).that(owners(name).map { it.pluginDescription.icon }.distinct()).hasSize(1)
    }

    /** The entries that `PumpSync` writes for a pump take the name from its model. */
    @Test
    fun `the name of every pump belongs to a driver`() {
        for (model in root.pumpModels.all) (model.source as? DriverLogSource)?.let { assertWithMessage(model.id.name).that(driverNames).contains(it.name) }
    }

    /** Dash and Omnipod 5 once had no name, and the default made their entries show "VirtualPump" (a real pod, 2026-12-11). */
    @Test
    fun `each Omnipod has its own name`() {
        assertThat(listOf(OmnipodErosPumpModel, OmnipodDashPumpModel, Omnipod5PumpModel).map { it.source.name })
            .containsExactly("OmnipodEros", "OmnipodDash", "Omnipod5").inOrder()
    }
}
