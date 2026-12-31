package app.aaps.implementation.configuration

import app.aaps.core.interfaces.configuration.ExternalOption
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.configuration.ExternalOptions
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

/** The switches that belong to no driver. */
@ContributesIntoSet(AppScope::class, binding = binding<ExternalOptionCatalogue>())
@Inject
class GeneralOptionCatalogue : ExternalOptionCatalogue {

    override fun options(): List<ExternalOption> = ExternalOptions.entries
}
