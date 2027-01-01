package app.aaps.core.nssdk.localmodel.configuration

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Typed payload of the NS `settings/aaps` doc's `runningConfig` block.
 *
 * Carries the master AAPS install's currently selected plugin set and their owned
 * preference values, applied by clients via [app.aaps.core.nssdk.interfaces.RunningConfiguration].
 *
 * Lives in the settings collection, not in devicestatus — though the field shape
 * was originally introduced for the (now-removed) devicestatus piggyback channel.
 */
@Serializable
data class NSRunningConfiguration(
    // The name of the pump. Every master sends it, and a client of version 4.0 knows nothing else of the pump.
    val pump: String? = null,
    // Cold doc: the pump with its limits (`SentPumpModel` in core/data), so a client needs no driver for it. Null: an
    // older master, and the client takes the limits from its own list, by the name.
    val pumpModel: JsonObject? = null,
    val version: String? = null,
    // Master-computed flag mirrored READ-ONLY by clients: whether the master's ACTIVE pump fakes temp basals via
    // extended boluses (e.g. Dana "Use Extended"). Cold-doc pump-config state alongside [pump]; the client applies it
    // verbatim to its VirtualPump.fakeDataDetected and must NOT derive it itself. Null = an older master that doesn't
    // publish it → client leaves its own flag untouched.
    val isFakingTempsByExtendedBoluses: Boolean? = null,
    val activeScene: NSActiveScene? = null,
    // Hot doc, like [activeScene]: the master's running "time to eat" timer. Null = none (or an older master).
    val eatReminder: NSEatReminder? = null,
    // Hot doc: the BG alarm silences given for every phone that hold now (`SharedSilence` in core/interfaces, step 2f),
    // as the master keeps them. Null: none, or an older master.
    val alertSilences: JsonArray? = null,
    // Hot doc: what the BG source of the master tells about its sensors (`CgmSensorState` in core/interfaces: warm-up,
    // sensor issue, second sensor). Null: nothing to tell, or an older master.
    val sensorState: JsonObject? = null,
    // Flat block of cold-channel synced preference values (key string → value serialized as string),
    // driven by each key's SyncSpec. Applied with "master wins" on the client; client→master edits
    // travel separately via the signed Client-Control PreferencesUpdate channel.
    val syncedPrefs: Map<String, String>? = null,
    // Whether autosens is in use on the master, computed there from cold settings. In the cold doc, because the hot doc
    // ([activeScene], [eatReminder]) is sent only when one of them changes.
    val usedAutosensOnMainPhone: Boolean? = null,
    // Cold doc: whether AAPS on the master reads the sensor itself (a CGM driver), or takes the readings from another app.
    // A client needs it because its own BG source is always Nightscout. Null: an older master, the same as false.
    val readsSensorItself: Boolean? = null,
    // Cold doc: how the BG source of the master takes calibrations, the name of a `CalibrationMode` (SOURCE, OWN_APP,
    // PUMP, AAPS). A client offers Calibration from it. Null: an older master.
    val calibrationMode: String? = null,
    val authorizedClients: NSAuthorizedClients? = null
)

/**
 * Master-published roster of clientIds that are currently authorized to issue commands.
 * Only `Active` entries are exposed — Pending pairings (not yet handshook) are omitted
 * so a client checking membership doesn't get false-positives during the pairing window.
 *
 * Block presence is the backward-compat marker:
 * - **Block absent** (null): older master, no signal. Clients must not infer orphan status.
 * - **Block present with our clientId in [clientIds]**: authorized.
 * - **Block present without our clientId**: orphan (revoked or master-wiped) — surface re-pair UI.
 *
 * Only `clientId` strings are exposed, plus each client's role. Names, timestamps, secrets stay master-local.
 */
@Serializable
data class NSAuthorizedClients(
    val clientIds: List<String> = emptyList(),
    /**
     * clientId -> role name (`ClientRole` in core/keys), for the same Active clients as [clientIds]. A client
     * reads its own entry to know which controls to show; the master enforces the role on every command.
     * Null: an older master without roles, so every client keeps full control (Admin).
     */
    val roles: Map<String, String>? = null
)

/**
 * Wire view of the currently running scene published by the master.
 *
 * Carries the scene definition id, activation timing, lifecycle phase, and the **NS
 * identifiers** of the records the scene created (TempTarget / ProfileSwitch /
 * RunningMode / TherapyEvent). Local Room IDs and the master-only `priorSmb` flag are
 * deliberately not shipped.
 *
 * [lifecycle] is master-owned: "ACTIVE" while the scene is running, "EXPIRED" once
 * master has run its expiry side-effects (revert SMB, chain scheduling). Encoded as
 * String so this DTO stays free of any core/data dependency; consumers map back to the
 * [app.aaps.core.data.model.SceneLifecycle] enum. Null is treated as ACTIVE for
 * backward compatibility with masters that pre-date this field.
 *
 * NS IDs may be null transiently while the corresponding record is still uploading on the
 * master; they fill in on subsequent publishes. Master clears the entire `activeScene`
 * block when the scene is dismissed.
 */
@Serializable
data class NSActiveScene(
    val sceneId: String,
    val activatedAt: Long,
    val durationMs: Long,
    val lifecycle: String? = null,
    val ttNsId: String? = null,
    val psNsId: String? = null,
    val rmNsId: String? = null,
    val teNsId: String? = null,
    /**
     * Why the follow-up scene did not start, in the master's words. Null when there was no follow-up,
     * when it started, or when the master pre-dates this field. The client shows it on the banner of
     * the ended scene, which is the only place it is said.
     */
    val chainSkipReason: String? = null,
    /**
     * The running scene itself as text (the scene list's format for one scene): what it does now, which can
     * differ from its definition, and a scene with no definition at all. Null from an older master, which
     * sends only [sceneId]. An older client ignores it and looks the definition up as before.
     */
    val scene: String? = null
)

/**
 * Wire view of the master's running "time to eat" timer, so a client can show it. Times are the master's clock.
 * [durationMs] is the length the user set; [endsAt] moves later with each +5 min. The master drops the block when
 * the timer ends.
 */
@Serializable
data class NSEatReminder(
    val startedAt: Long,
    val endsAt: Long,
    val durationMs: Long
)
