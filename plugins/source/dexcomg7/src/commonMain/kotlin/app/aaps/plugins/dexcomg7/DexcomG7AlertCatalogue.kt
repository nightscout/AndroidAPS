package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.Inject

/** The sensor's kinds in the alert settings, shown while the Dexcom G7 / ONE+ driver is the BG source. */
@Inject
class DexcomG7AlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = DexcomG7Strings.dexcom_g7_native
    override val kinds: List<AlertKind> = DexcomG7AlertKind.entries
    override fun inUse(): Boolean = activePlugin.activeBgSource is DexcomG7Plugin
}
