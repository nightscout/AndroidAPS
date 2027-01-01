package app.aaps.core.interfaces.userEntry

import app.aaps.core.data.ue.LogSource

/** A driver that writes into the user log. */
interface LogSourceOwner {

    /**
     * Every name this driver writes, or once wrote, into the user log. The log shows the icon of the plugin that returns
     * the name. Several drivers of one family can return the same name.
     */
    val logSources: List<LogSource>
}
