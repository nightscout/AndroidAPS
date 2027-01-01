package app.aaps.pump.tandem.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.tandem.common.alerts.TandemAlertCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The kinds of the Tandem's alerts for the alert settings. */
@ContributesTo(AppScope::class)
@BindingContainer
object TandemAlertBindings {

    @Provides @IntoSet fun alertKinds(catalogue: TandemAlertCatalogue): AlertKindCatalogue = catalogue
}
