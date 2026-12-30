package app.aaps.core.data.ue

/**
 * Who made an entry of the user log: a part of the app ([Sources]) or a driver ([DriverLogSource]).
 *
 * The database stores only the [name], so a name that is in use must never change.
 */
sealed interface LogSource {

    val name: String

    companion object {

        /** The source that was stored as [name]. A name that is not a part of the app belongs to a driver, also to one that this build does not have. */
        fun fromName(name: String): LogSource = Sources.entries.firstOrNull { it.name == name } ?: DriverLogSource(name)
    }
}

/**
 * The name of a pump driver or a CGM driver in the user log.
 *
 * A driver defines it in its own module and returns it from the `logSources` of its plugin. The log shows the icon of
 * that plugin, so nothing outside the driver has to know the name.
 */
data class DriverLogSource(override val name: String) : LogSource
