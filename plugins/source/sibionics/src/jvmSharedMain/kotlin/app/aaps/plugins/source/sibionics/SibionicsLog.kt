package app.aaps.plugins.source.sibionics

/**
 * Minimal logging facade for the ported Sibionics corpus.
 *
 * The JugglucoNG originals log through `tk.glucodata.Log`. The corpus must stay free of any
 * AAPS or Android dependency (P1 rule), so call sites log through this object instead and P2
 * installs a sink that forwards to `AAPSLogger` (tag `SibionicsSource`) at plugin start.
 * With no sink installed — any JVM test run, iOS target, or pre-P2 usage — calls are no-ops.
 */
object SibionicsLog {
    const val TAG = "SibionicsSource"

    /** Log levels mirroring the AAPSLogger constants this forwards to in P2. */
    const val DEBUG = 3
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6

    @Volatile
    var sink: ((level: Int, tag: String?, message: String) -> Unit)? = null

    fun d(tag: String?, message: String) = dispatch(DEBUG, tag, message)
    fun i(tag: String?, message: String) = dispatch(INFO, tag, message)
    fun w(tag: String?, message: String) = dispatch(WARN, tag, message)
    fun e(tag: String?, message: String) = dispatch(ERROR, tag, message)

    private fun dispatch(level: Int, tag: String?, message: String) {
        sink?.invoke(level, tag, message)
    }
}
