package app.aaps.plugins.eversense.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.eversense.EversenseStrings

internal enum class EversenseUploadInterval : IntPreferenceKey {
    Interval;

    override val key = "eversense_cloud_upload_interval_hours"
    override val title = EversenseStrings.eversense_cloud_upload_interval
    override val defaultValue = 1
    override val min = 0
    override val max = 24
    override val preferenceType = PreferenceType.LIST
    override val useDropdown = true
    override val dependency = EversenseBooleanKey.EversenseCloudUploadEnabled
    override val hideParentScreenIfHidden = true
    override val entries: Map<Int, TextRef> = mapOf(
        0 to TextRef.Literal("Live"),
        1 to TextRef.Literal("1 h"),
        3 to TextRef.Literal("3 h"),
        6 to TextRef.Literal("6 h"),
        12 to TextRef.Literal("12 h"),
        24 to TextRef.Literal("24 h")
    )
}

internal enum class EversenseUploadNow : IntentPreferenceKey {
    UploadNow;

    override val key = "eversense_force_cloud_upload"
    override val title = EversenseStrings.eversense_force_cloud_upload_title
    override val summary = EversenseStrings.eversense_force_cloud_upload_summary
    override val preferenceType = PreferenceType.CLICK
    override val dependency = EversenseBooleanKey.EversenseCloudUploadEnabled
}
