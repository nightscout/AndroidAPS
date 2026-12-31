package app.aaps.core.objects.extensions

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpModel
import kotlin.time.Clock

fun TE.Companion.asAnnouncement(error: String, pumpId: Long? = null, pumpType: PumpModel? = null, pumpSerial: String? = null): TE =
    TE(
        timestamp = Clock.System.now().toEpochMilliseconds(),
        type = TE.Type.ANNOUNCEMENT,
        duration = 0, note = error,
        enteredBy = "AAPS",
        glucose = null,
        glucoseType = null,
        glucoseUnit = GlucoseUnit.MGDL,
        ids = IDs(
            pumpId = pumpId,
            pumpType = pumpType?.id,
            pumpSerial = pumpSerial
        )
    )

fun TE.Companion.asSettingsExport(error: String, pumpId: Long? = null, pumpType: PumpModel? = null, pumpSerial: String? = null): TE =
    TE(
        timestamp = Clock.System.now().toEpochMilliseconds(),
        type = TE.Type.SETTINGS_EXPORT,
        duration = 0, note = error,
        enteredBy = "AAPS",
        glucose = null,
        glucoseType = null,
        glucoseUnit = GlucoseUnit.MGDL,
        ids = IDs(
            pumpId = pumpId,
            pumpType = pumpType?.id,
            pumpSerial = pumpSerial
        )
    )
