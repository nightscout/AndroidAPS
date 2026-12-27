package app.aaps.plugins.source.sibionics.keys

import app.aaps.core.keys.interfaces.PreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.sibionics.SibionicsStrings

/** Minimal P2 pairing path; P3 replaces these fields with the scan/QR wizard. */
enum class SibionicsPluginKey(
    override val key: String,
    override val defaultValue: String,
    override val title: TextRef,
    override val isPassword: Boolean = false,
    override val isPin: Boolean = false,
    override val entries: Map<String, TextRef> = emptyMap(),
) : StringPreferenceKey, PreferenceKey {

    QrPayload("sibionics_qr_payload", "", SibionicsStrings.sibionics_qr_payload),
    BleAddress("sibionics_ble_address", "", SibionicsStrings.sibionics_ble_address),
    Variant(
        "sibionics_variant",
        "eu",
        SibionicsStrings.sibionics_variant,
        entries = linkedMapOf(
            "eu" to SibionicsStrings.sibionics_variant_eu,
            "hematonix" to SibionicsStrings.sibionics_variant_hematonix,
            "chinese" to SibionicsStrings.sibionics_variant_chinese,
            "sibionics2" to SibionicsStrings.sibionics_variant_sibionics2,
            "gs3" to SibionicsStrings.sibionics_variant_gs3,
        ),
    ),
    ;

    companion object {
        const val VARIANT_EU = "eu"
        const val VARIANT_HEMATONIX = "hematonix"
        const val VARIANT_CHINESE = "chinese"
        const val VARIANT_SIBIONICS2 = "sibionics2"
        const val VARIANT_GS3 = "gs3"
    }
}
