package app.aaps.pump.omnipod.omnipod5.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.formatControllerId
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One row of the currently installed certificates list shown in the import screen. */
data class InstalledCredentialRow(
    val controllerId: Long,
    val source: O5RegistrationData.O5RegistrationSource
)

/** Result of the last certificate store action, so the screen can show a message. */
sealed class ImportResult {
    object None : ImportResult()
    object RemoveBlocked : ImportResult()
    data class Success(val controllerId: Long) : ImportResult()
    data class Failure(val reason: String) : ImportResult()
}

/**
 * Drives a settings screen for importing an Omnipod 5 certificate and viewing/removing
 * already-installed certificates. Accepts either format, auto-detected from the pasted
 * text:
 * - a `.o5keypair`-shaped JSON object (as produced by OmnipodKit's own `toJSON()` on
 *   iOS - `controllerId`/`privateKey`/`publicKey`/`intermediateCA`/`tlsCertificate`,
 *   keys hex-encoded and certs base64-encoded) - see [O5RegistrationData.fromJsonMap]
 * - the packed `"controllerId|priv|pub|ica|tls"` string format - see
 *   [O5RegistrationData.fromPacked]
 *
 * Deliberately has no dosing-related functionality whatsoever - this only manages which
 * certificates [O5RegistrationData] knows about, nothing about pairing, connection, or
 * pod control.
 */
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
class O5CredentialImportViewModel @Inject constructor(
    private val secureO5RegistrationStorage: SecureO5RegistrationStorage,
    private val podStateManager: O5PodStateManager,
    private val preferences: Preferences,
    private val rh: TextResolver
) : ViewModel() {

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText

    private val _importResult = MutableStateFlow<ImportResult>(ImportResult.None)
    val importResult: StateFlow<ImportResult> = _importResult

    private val _installedCredentials = MutableStateFlow<List<InstalledCredentialRow>>(emptyList())
    val installedCredentials: StateFlow<List<InstalledCredentialRow>> = _installedCredentials

    // PodState preference updates signal that persisted pod state changed; re-read the
    // active-pod state from podStateManager because it owns the parsed state.
    val canRemoveCertificate: StateFlow<Boolean> = preferences.observe(O5StringNonPreferenceKey.PodState)
        .map { !hasActivePod() }
        .onEach { canRemove ->
            if (canRemove && _importResult.value == ImportResult.RemoveBlocked) {
                _importResult.value = ImportResult.None
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, !hasActivePod())

    init {
        refreshInstalledCredentials()
    }

    fun onInputChanged(text: String) {
        _inputText.value = text
        if (_importResult.value != ImportResult.None) {
            _importResult.value = ImportResult.None
        }
    }

    /**
     * Attempts to parse and install [inputText]'s current value, auto-detecting whether
     * it's a `.o5keypair`-shaped JSON object or a packed certificate string (see class doc).
     * On success, also persists it (encrypted) so it survives app restarts, and clears the
     * input field. On failure, leaves the input as-is so the user can correct it.
     */
    fun importCurrentInput() {
        val text = _inputText.value.trim()
        if (text.isEmpty()) {
            _importResult.value = ImportResult.Failure(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_paste_first))
            return
        }

        importText(text)
    }

    /**
     * Imports a certificate JSON/packed string received from the pairing web page (via the
     * WebView message bridge). Runs the same parse/install path as a manual paste and
     * returns whether a certificate was successfully installed.
     */
    fun importFromWebMessage(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _importResult.value = ImportResult.Failure(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_empty))
            return false
        }
        importText(trimmed)
        return _importResult.value is ImportResult.Success
    }

    fun importError(throwable: Throwable) {
        _importResult.value = ImportResult.Failure(throwable.message ?: rh.gs(Omnipod5Strings.omnipod_5_certificate_import_failed))
    }

    private fun importText(text: String) {
        val data = if (text.startsWith("{")) parseJsonCredential(text) else O5RegistrationData.fromPacked(text)
        if (data == null) {
            _importResult.value = ImportResult.Failure(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_parse_error))
            return
        }
        if (replacesCertificateOfPod(data)) {
            _importResult.value = ImportResult.Failure(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_pod_in_use))
            return
        }

        // Installed before it is saved: the driver looks for the certificate of its pod when the stored ones change
        val previous = O5RegistrationData.get(data.controllerId)
        val previousSource = O5RegistrationData.source(data.controllerId)
        O5RegistrationData.install(data, O5RegistrationData.O5RegistrationSource.IMPORTED)
        if (!secureO5RegistrationStorage.persistEntry(data, O5RegistrationData.O5RegistrationSource.IMPORTED)) {
            // Not kept in memory either: a pod paired with it could not be reached after the next app start
            if (previous != null && previousSource != null) O5RegistrationData.install(previous, previousSource)
            else O5RegistrationData.remove(data.controllerId)
            _importResult.value = ImportResult.Failure(rh.gs(Omnipod5Strings.omnipod_5_certificate_import_not_saved))
            return
        }
        _importResult.value = ImportResult.Success(data.controllerId)
        _inputText.value = ""
        refreshInstalledCredentials()
    }

    /**
     * Whether [data] has another key than the certificate the pod in use was paired with. The pod takes only commands
     * signed with that key, so it would be out of reach for the rest of its life. The same key again is fine, and so is
     * the certificate of a pod that this phone has none for (a settings import brings the pod without it).
     */
    private fun replacesCertificateOfPod(data: O5RegistrationData): Boolean {
        if (!hasActivePod() || podStateManager.controllerId != data.controllerId) return false
        val inUse = O5RegistrationData.get(data.controllerId) ?: return false
        return !inUse.privateKeyHex.equals(data.privateKeyHex, ignoreCase = true)
    }

    /**
     * Parses [text] as the `.o5keypair`-shaped JSON object OmnipodKit's own `toJSON()`
     * produces on iOS. Returns null if the text wasn't valid JSON or was missing a required field.
     */
    private fun parseJsonCredential(text: String): O5RegistrationData? {
        val json = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return null
        // A number is taken as the text it was written as, as org.json's optString took it.
        val map = REQUIRED_JSON_KEYS.associateWith { key -> (json[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content }
        return O5RegistrationData.fromJsonMap(map)
    }

    /** Removes a certificate from both the in-memory registry and persisted storage. */
    fun removeCredential(controllerId: Long) {
        if (hasActivePod()) {
            _importResult.value = ImportResult.RemoveBlocked
            return
        }
        O5RegistrationData.remove(controllerId)
        secureO5RegistrationStorage.removeEntry(controllerId)
        _importResult.value = ImportResult.None
        refreshInstalledCredentials()
    }

    /** A pod needs its certificate from the pairing on, not only when it is activated: each session with it is signed. */
    private fun hasActivePod(): Boolean =
        podStateManager.ltk != null || podStateManager.activationProgress != ActivationProgress.NOT_STARTED

    private fun refreshInstalledCredentials() {
        _installedCredentials.value = O5RegistrationData.allValues.mapNotNull { data ->
            O5RegistrationData.source(data.controllerId)?.let { source ->
                InstalledCredentialRow(data.controllerId, source)
            }
        }
    }

    private companion object {
        /** Matches the keys OmnipodKit's `O5RegistrationData.toJSON()` produces on iOS. */
        val REQUIRED_JSON_KEYS = listOf("controllerId", "privateKey", "publicKey", "intermediateCA", "tlsCertificate")
    }
}
