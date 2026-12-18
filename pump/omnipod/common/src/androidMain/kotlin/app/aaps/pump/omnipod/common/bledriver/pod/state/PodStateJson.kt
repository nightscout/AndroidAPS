package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.data.json.OrNullSerializer
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.json.Json

/**
 * The JSON of the saved Dash pod state (`DashStringNonPreferenceKey.PodState`). Gson wrote it before. This reads what
 * Gson wrote and writes the same JSON, so an older build can still read it (`DashPodStateJsonTest`):
 * - Gson left a null field out and wrote every other field: `explicitNulls` off, `encodeDefaults` on.
 * - Gson skipped a key it did not know: `ignoreUnknownKeys`.
 * - Gson read an enum name it did not know as null. With `coerceInputValues` the field keeps its default: null for most
 *   enums.
 * - A nested part that cannot be read is null, and the rest of the state is kept ([OrNullSerializer]). Gson failed on
 *   the whole state there, and the pod was lost.
 */
internal val podStateJson: Json = Json {
    explicitNulls = false
    encodeDefaults = true
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal object SoftwareVersionOrNull : OrNullSerializer<SoftwareVersion>(SoftwareVersion.serializer())
internal object BasalProgramOrNull : OrNullSerializer<BasalProgram>(BasalProgram.serializer())
internal object TempBasalOrNull : OrNullSerializer<OmnipodDashPodStateManager.TempBasal>(OmnipodDashPodStateManager.TempBasal.serializer())
internal object ActiveCommandOrNull : OrNullSerializer<OmnipodDashPodStateManager.ActiveCommand>(OmnipodDashPodStateManager.ActiveCommand.serializer())
internal object LastBolusOrNull : OrNullSerializer<OmnipodDashPodStateManager.LastBolus>(OmnipodDashPodStateManager.LastBolus.serializer())

/** A set with an alert name that this build does not know is read as no set; the next status answer gives it again. */
internal object AlertSetOrNull : OrNullSerializer<Set<AlertType>>(SetSerializer(AlertType.serializer()))
