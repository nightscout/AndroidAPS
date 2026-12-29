package app.aaps.plugins.sync.nsclientV3.workers

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.sync.NsVersion
import app.aaps.core.objects.workflow.WorkOutcome
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientTokenNotice
import app.aaps.plugins.sync.nsclientV3.clientcontrol.isTokenRefused
import dev.zacsweers.metro.Inject

/**
 * Reads the Nightscout server status once and records the outcome on the plugin, so a failure shows
 * up in the client log and in the plugin's own status line rather than only being thrown away.
 *
 * It also checks the version: a Nightscout older than `Config.SUPPORTED_NS_VERSION` gets a notice, which goes
 * away when a newer one answers. The sync goes on: most of it still works, and the user can update Nightscout.
 * On a client it tells [ClientTokenNotice] what the token may do.
 */
@Inject
class LoadStatusRunner(

    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val rh: TextResolver,
    private val notificationManager: NotificationManager,
    private val nsClientV3Plugin: NSClientV3Plugin,
    private val nsClientRepository: NSClientRepository,
    private val clientTokenNotice: ClientTokenNotice
) {

    suspend fun run(): WorkOutcome {
        val nsAndroidClient = nsClientV3Plugin.nsAndroidClient ?: return WorkOutcome.Failure("AndroidClient is null")

        try {
            val status = nsAndroidClient.getStatus()
            aapsLogger.debug(LTag.NSCLIENT, "STATUS: $status")
            checkVersion(status.version)
            clientTokenNotice.accepted(mayWrite = status.apiPermissions.mayWriteSettings())
        } catch (error: Exception) {
            aapsLogger.error("Error: ", error)
            if (error.isTokenRefused()) clientTokenNotice.refused()
            nsClientRepository.addLog("◄ ERROR", error.message)
            nsClientV3Plugin.lastOperationError = error.message
            nsClientRepository.updateStatus(nsClientV3Plugin.status)
            return WorkOutcome.Failure(error.message ?: "error")
        }
        nsClientV3Plugin.lastOperationError = null
        nsClientRepository.updateStatus(nsClientV3Plugin.status)
        return WorkOutcome.Success
    }

    /** A version text that cannot be read gets no notice: it is not known to be too old. */
    private fun checkVersion(version: String) {
        val number = NsVersion.parse(version)
        if (number != null && number < config.SUPPORTED_NS_VERSION) {
            aapsLogger.warn(LTag.NSCLIENT, "Nightscout $version is older than supported ${NsVersion.text(config.SUPPORTED_NS_VERSION)}")
            notificationManager.post(NotificationId.OLD_NS, rh.gs(SyncStrings.unsupported_ns_version, version, NsVersion.text(config.SUPPORTED_NS_VERSION)))
        } else notificationManager.dismiss(NotificationId.OLD_NS)
    }
}
