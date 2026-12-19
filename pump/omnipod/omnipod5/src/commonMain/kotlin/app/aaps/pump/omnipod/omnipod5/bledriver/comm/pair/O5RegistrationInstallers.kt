package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

/**
 * The installers of optional modules that supply built-in registration data. Android and the desktop find them through
 * `META-INF/services`. iOS has no such lookup: there the data comes only from an import or a direct
 * [O5RegistrationData.install].
 */
internal expect fun optionalRegistrationInstallers(): Iterable<O5RegistrationData.Installer>
