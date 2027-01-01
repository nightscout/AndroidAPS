package app.aaps.pump.tandem.common.alerts

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R

/**
 * One thing that the pump reports now, as AAPS shows it. It is an occurrence of its own: two alerts of one [kind] ring
 * each for itself, so "empty cartridge" rings after "cartridge removed".
 */
data class TandemPumpNotice(
    val report: Report,
    val kind: TandemAlertKind,
    /** Names it inside its [report]. */
    val name: String,
    val text: TextRef
) {

    /** The key of its alert, and of its start time in the settings. */
    val key: String get() = report.keyPrefix + name

    /** The lists that the pump has. Each is read by itself, so what one of them says ends no alert of another. */
    enum class Report(val keyPrefix: String) {

        ALARM("alarm."),
        ALERT("alert."),
        MALFUNCTION("malfunction.")
    }

    companion object {

        /** A malfunction with the [code] that the pump shows, and that the support of Tandem asks for. */
        fun malfunction(code: String) =
            TandemPumpNotice(Report.MALFUNCTION, TandemAlertKind.MALFUNCTION, code, TextRef.AndroidRes(R.string.tandem_pump_malfunction, listOf(code)))
    }
}
