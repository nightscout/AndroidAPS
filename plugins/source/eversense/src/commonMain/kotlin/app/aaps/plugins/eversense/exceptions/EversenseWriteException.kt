package app.aaps.plugins.eversense.exceptions

open class EversenseWriteException(override val message: String) : Exception(message)

internal class EversenseLinkUnavailableException(message: String) : EversenseWriteException(message)
