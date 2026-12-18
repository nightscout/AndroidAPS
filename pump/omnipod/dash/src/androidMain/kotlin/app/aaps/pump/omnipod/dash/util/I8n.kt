package app.aaps.pump.omnipod.dash.util

import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.NotConnectedException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.dash.OmnipodDashStrings

class I8n {
    companion object {

        fun textFromException(exception: Throwable, rs: TextResolver): String {
            return when (exception) {
                is FailedToConnectException      -> rs.gs(OmnipodDashStrings.omnipod_dash_failed_to_connect)
                is ScanFailFoundTooManyException -> rs.gs(OmnipodDashStrings.omnipod_dash_found_too_many_pods)
                is ScanException                 -> rs.gs(OmnipodDashStrings.omnipod_dash_scan_failed)
                is NotConnectedException         -> rs.gs(OmnipodDashStrings.omnipod_dash_connection_lost)
                else                             ->
                    rs.gs(OmnipodDashStrings.omnipod_dash_generic_error, exception.toString())
            }
        }
    }
}
