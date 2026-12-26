package app.aaps.plugins.source.sibionics

/** Detects a second Sibionics-capable source in the same AAPS instance; two would insert each reading twice. */
internal object SibionicsSourceConflict {

    fun hasDuplicateSource(enabledPluginNames: List<String>): Boolean =
        enabledPluginNames.any {
            it.contains("SiApp", ignoreCase = true) || it.contains("Sino", ignoreCase = true)
        }
}
