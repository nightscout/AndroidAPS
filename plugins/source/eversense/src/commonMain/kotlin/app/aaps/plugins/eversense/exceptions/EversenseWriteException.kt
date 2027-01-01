package app.aaps.plugins.eversense.exceptions

open class EversenseWriteException(
    override val message: String,
    val mayHaveReachedTransmitter: Boolean = false
) : Exception(message)

internal class EversenseLinkUnavailableException(message: String, mayHaveReachedTransmitter: Boolean = false) :
    EversenseWriteException(message, mayHaveReachedTransmitter)

internal class EversenseCalibrationUnconfirmedException(message: String) : EversenseWriteException(message, mayHaveReachedTransmitter = true)
