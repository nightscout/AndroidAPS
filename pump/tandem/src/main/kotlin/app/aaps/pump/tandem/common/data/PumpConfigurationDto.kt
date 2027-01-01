package app.aaps.pump.tandem.common.data

data class PumpConfigurationDto(
    val pumpAddress: String,
    var validSharedConfiguration: Boolean,
    var sharedConfigurationAlreadyApplied: Boolean,
    var pumpSerial: String,
    val pumpBondStatus: Int,
    val useSharedConnection: Boolean,
    val sharedConnectionData: String? = null
) {

    /** For the log. The shared connection data hold the pairing code and the keys, so only their presence is told. */
    override fun toString(): String =
        "PumpConfigurationDto(pumpAddress=$pumpAddress, validSharedConfiguration=$validSharedConfiguration, " +
            "sharedConfigurationAlreadyApplied=$sharedConfigurationAlreadyApplied, pumpSerial=$pumpSerial, pumpBondStatus=$pumpBondStatus, " +
            "useSharedConnection=$useSharedConnection, sharedConnectionData stored=${!sharedConnectionData.isNullOrEmpty()})"
}
