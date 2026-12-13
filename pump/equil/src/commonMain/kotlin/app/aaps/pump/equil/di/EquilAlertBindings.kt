package app.aaps.pump.equil.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.equil.alerts.EquilAlertCatalogue
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Equil alert kinds in the alert settings. */
@BindingContainer
object EquilAlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: EquilAlertCatalogue): AlertKindCatalogue = catalogue
}
