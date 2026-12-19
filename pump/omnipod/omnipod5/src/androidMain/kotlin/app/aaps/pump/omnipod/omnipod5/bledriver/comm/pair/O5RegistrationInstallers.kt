package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

import java.util.ServiceLoader

/**
 * The installers of optional modules that supply built-in registration data, found through `META-INF/services`.
 * The list is read lazily, so an installer that cannot be loaded stops the lookup only from there on.
 */
internal fun optionalRegistrationInstallers(): Iterable<O5RegistrationData.Installer> =
    ServiceLoader.load(O5RegistrationData.Installer::class.java)
