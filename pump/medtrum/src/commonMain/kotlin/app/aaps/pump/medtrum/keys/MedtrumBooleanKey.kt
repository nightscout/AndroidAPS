package app.aaps.pump.medtrum.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumStrings

enum class MedtrumBooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
) : BooleanPreferenceKey {

    MedtrumPatchExpiration(
        key = "patch_expiration",
        defaultValue = true,
        title = MedtrumStrings.patch_expiration_title,
        summary = MedtrumStrings.patch_expiration_summary
    ),
    MedtrumScanOnConnectionErrors(
        key = "scan_on_connection_error",
        defaultValue = false,
        title = MedtrumStrings.scan_on_connection_error_title,
        summary = MedtrumStrings.scan_on_connection_error_summary
    ),
    ;
}
