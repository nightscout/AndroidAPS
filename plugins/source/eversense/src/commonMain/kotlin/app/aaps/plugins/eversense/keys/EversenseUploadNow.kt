package app.aaps.plugins.eversense.keys

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.IntentPreferenceKey
import app.aaps.plugins.eversense.EversenseStrings

internal enum class EversenseUploadNow : IntentPreferenceKey {
    UploadNow;

    override val key = "eversense_force_cloud_upload"
    override val title = EversenseStrings.eversense_force_cloud_upload_title
    override val summary = EversenseStrings.eversense_force_cloud_upload_summary
    override val preferenceType = PreferenceType.CLICK
    override val dependency = EversenseBooleanKey.EversenseCloudUploadEnabled
}
