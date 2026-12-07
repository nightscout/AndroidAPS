package app.aaps.pump.diaconn.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.diaconn.alerts.DiaconnAlertCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Diaconn G8 alert kinds in the alert settings. */
@ContributesTo(AppScope::class)
@BindingContainer
object DiaconnAlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: DiaconnAlertCatalogue): AlertKindCatalogue = catalogue
}
