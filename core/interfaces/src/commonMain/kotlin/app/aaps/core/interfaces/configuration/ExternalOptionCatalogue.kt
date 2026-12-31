package app.aaps.core.interfaces.configuration

/** The switches that one part of the app defines. Each driver adds its own to the app, so no shared list has to name them. */
fun interface ExternalOptionCatalogue {

    fun options(): List<ExternalOption>
}
