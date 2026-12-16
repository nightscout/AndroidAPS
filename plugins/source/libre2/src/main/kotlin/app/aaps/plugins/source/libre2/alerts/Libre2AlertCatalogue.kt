package app.aaps.plugins.source.libre2.alerts

import app.aaps.plugins.source.libre2.Libre2SourcePlugin
import app.aaps.plugins.source.libre2.R
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.Inject

/** The Libre 2 kinds in the alert settings, shown while Libre 2 is the BG source (acceptance A8). */
@Inject
class Libre2AlertCatalogue(private val activePlugin: ActivePlugin) : AlertKindCatalogue {

    override val title: TextRef = TextRef.AndroidRes(R.string.libre2_name)
    override val kinds: List<AlertKind> = Libre2AlertKind.all
    override fun inUse(): Boolean = runCatching { activePlugin.activeBgSource }.getOrNull() is Libre2SourcePlugin
}
