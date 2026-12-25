package app.aaps.plugins.dexcomg7.logs

import app.aaps.plugins.dexcomg7.driver.G7LogMarkers

/**
 * The lines of the iOS log file: `2026-12-25T10:23:45Z DEBUG CORE: DEXCOM_G7_SESSION: …`. The driver has no tag of its
 * own there, but each of its lines starts with one of its markers. In shared code, so its tests run on every platform.
 */
internal object IosLogLines {

    private val LINE_START = Regex("""^\d{4}-\d{2}-\d{2}T\S+ [A-Z]+ [^:]+: (.*)""")

    /** For [keepDriverLines]. */
    fun ours(line: String): Boolean? = LINE_START.find(line)?.let { it.groupValues[1].startsWith(G7LogMarkers.TAG) }

    fun starts(line: String): Boolean = LINE_START.containsMatchIn(line)
}
