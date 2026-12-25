package app.aaps.core.interfaces.source

import kotlinx.coroutines.flow.StateFlow

/**
 * A temporary problem of the CGM sensor in use: the sensor is linked and sends, but it gives no usable glucose value
 * (for example too much noise). It has not failed and has not ended, and it often passes by itself.
 *
 * The UI shows it at once, so the user sees why no glucose comes. An alert of the source may come later.
 *
 * @param sinceEpochMs when the sensor reported it first, wall-clock epoch ms.
 */
data class CgmSensorProblem(val sinceEpochMs: Long)

/**
 * Implemented by a [BgSource] plugin that can report a [CgmSensorProblem].
 *
 * Consumers cast the active BG source: `(activeBgSource as? CgmSensorProblemProvider)?.sensorProblem`.
 */
interface CgmSensorProblemProvider {

    /** The problem of now, or null when the sensor reports none. */
    val sensorProblem: StateFlow<CgmSensorProblem?>
}
