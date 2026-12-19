package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

/** iOS has no lookup of optional modules. */
internal actual fun optionalRegistrationInstallers(): Iterable<O5RegistrationData.Installer> = emptyList()
