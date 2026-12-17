package app.aaps.core.ui.clientcontrol

import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.clientcontrol.isNotDeliveryError
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.ui.CoreUiStrings

/**
 * Show why the master refused an action of a list screen, in a dialog with the title [label].
 *
 * On a client the round-trip modal already shows a failure that came back from the master. Only the block before
 * sending (master offline, remote control off) has no modal. On a master every failure is shown here. A commit that
 * was already used (a double tap) stays silent: the action ran once.
 */
fun showActionFailure(rejected: ActionProgress.Rejected, label: String, rh: TextResolver, rxBus: RxBus, config: Config) {
    if (rejected.reason == FailureReason.NoPendingBolus) return
    val message = when {
        rejected.reason.isNotDeliveryError() -> rh.gs(rejected.reason.failText())
        config.AAPSCLIENT                    -> return
        else                                 -> rejected.detail ?: rh.gs(rejected.reason.failText())
    }
    rxBus.send(EventShowDialog.Ok(title = label, message = message))
}
