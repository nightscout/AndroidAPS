package app.aaps.pump.omnipod.common.queue.command

import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType

/**
 * Silences alert slots on the pod. [alertTypes] are the slots to silence, or null for every active one (the button on
 * the overview). A pump alert's action names only its own slots.
 */
class CommandSilenceAlerts(val alertTypes: Set<AlertType>? = null) : CustomCommand {

    override val statusDescription = "ACKNOWLEDGE ALERTS"
}
