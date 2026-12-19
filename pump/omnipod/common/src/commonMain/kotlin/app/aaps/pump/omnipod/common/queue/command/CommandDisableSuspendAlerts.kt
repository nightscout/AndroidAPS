package app.aaps.pump.omnipod.common.queue.command

import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.OmnipodCommonStrings

class CommandDisableSuspendAlerts(private val rh: TextResolver) : CustomCommand {

    override val statusDescription: String
        get() = rh.gs(OmnipodCommonStrings.omnipod_common_disable_suspend_alerts)
}
