package app.aaps.pump.medtrum.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.pump.medtrum.alerts.MedtrumAlertCatalogue
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Medtrum alert kinds in the alert settings. */
@BindingContainer
object MedtrumAlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: MedtrumAlertCatalogue): AlertKindCatalogue = catalogue
}
