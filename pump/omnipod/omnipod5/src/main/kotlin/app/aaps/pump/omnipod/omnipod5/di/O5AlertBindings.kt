package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.omnipod.omnipod5.alerts.O5AlertCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Omnipod kinds for the alert settings (`_docs/ALARMS.md`, section 6). */
@ContributesTo(AppScope::class)
@BindingContainer
object O5AlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: O5AlertCatalogue): AlertKindCatalogue = catalogue
}
