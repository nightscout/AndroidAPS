package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

import java.util.ServiceLoader

/** Read lazily, so an installer that cannot be loaded stops the lookup only from there on. */
internal actual fun optionalRegistrationInstallers(): Iterable<O5RegistrationData.Installer> =
    ServiceLoader.load(O5RegistrationData.Installer::class.java)
