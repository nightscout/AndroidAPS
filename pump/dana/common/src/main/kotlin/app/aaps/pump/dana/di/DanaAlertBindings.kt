package app.aaps.pump.dana.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.dana.alerts.DanaAlertCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Dana kinds of alert, for the alert settings (`_docs/ALARMS.md`, section 6). Once for every Dana driver. */
@ContributesTo(AppScope::class)
@BindingContainer
object DanaAlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: DanaAlertCatalogue): AlertKindCatalogue = catalogue
}
