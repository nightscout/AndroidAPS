package app.aaps.implementation.remotekeys.keys

import app.aaps.core.keys.interfaces.StringComposedNonPreferenceKey

/**
 * The settings key under which `RemoteKeyStoreImpl` keeps a downloaded key file.
 *
 * One key per source: `remote_keys_<id>`, for example `remote_keys_sensor_name`. The value is the
 * unpacked file in Base64.
 *
 * Not exportable and not synced. The file holds a private key of a device driver, and there is no
 * need to copy it anywhere: a phone that does not have it downloads it again from the addresses of
 * the source. Keeping it out of the export also keeps it out of every place an export file ends up.
 */
enum class RemoteKeyStringKey(
    override val key: String,
    override val format: String,
    override val defaultValue: String,
) : StringComposedNonPreferenceKey {

    Payload("remote_keys_", "%s", "");

    override val exportable = false
}
