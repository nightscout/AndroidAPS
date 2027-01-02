package app.aaps.core.nssdk.localmodel.clientcontrol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * The closed family of payloads a paired client can send to a master inside a
 * [SignedEnvelope]. New message types must extend this sealed hierarchy — that
 * gives the receiver compile-time exhaustiveness in `when` dispatch and avoids
 * the silent-typo failure mode of string-keyed message types.
 *
 * Wire format: each variant is serialized polymorphically via kotlinx
 * serialization. The discriminator field on the wire is named `type` (kotlinx's
 * default). The signed bytes are the JSON of the variant including the
 * discriminator — see [SignedEnvelope.payload].
 *
 * **The `@SerialName` strings are the wire contract — once shipped they cannot
 * be renamed without a flag day.** The Kotlin class names can be refactored
 * freely; the SerialNames cannot. Add new variants, do not rename existing.
 */
@Serializable
sealed class ClientControlMessage {

    /**
     * First signed message a freshly paired client sends to the master.
     * Promotes the master's pairing entry from Pending → Active. Sent with
     * counter = 1 (the first envelope after pairing).
     *
     * `protocolVersion` lets either side reject a peer it cannot speak to.
     *
     * [publicKey] starts the key exchange that replaces the pairing secret (`ClientControlKeyExchangeCrypto`): the
     * master answers with a [KeyExchangeEnvelope]. A paired client whose secret was not replaced yet sends a hello again
     * on each connection until it is, so a client paired before this existed gets a new secret too.
     */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val protocolVersion: Int = 1,
        val publicKey: String? = null
    ) : ClientControlMessage()

    /**
     * Liveness probe. The master does nothing but acknowledge it — the signed ACK ("pong") is an
     * authenticated, real-time "master alive now" signal the client folds into `masterReachable`,
     * clearing the offline banner without waiting for the next devicestatus heartbeat. Sent with
     * `wantsAck = true`.
     */
    @Serializable
    @SerialName("ping")
    data object Ping : ClientControlMessage()

    /**
     * Client asks the master to PREPARE activating the named scene: the master resolves the scene against ITS OWN
     * state, gates it (validateActivation), authors the confirmation lines from the scene's actions, parks it, and
     * returns the preview in the signed ack. TWO-STEP — a [SceneCommit] follows and actually activates it. Nothing
     * runs until commit. `durationMinutes = null` → the scene's stored default; an explicit value overrides.
     */
    @Serializable
    @SerialName("scene_prepare")
    data class ScenePrepare(
        val sceneId: String,
        val durationMinutes: Int? = null
    ) : ClientControlMessage()

    /**
     * Client confirms a prepared scene: the master activates the parked scene matching [bolusId] EXACTLY once
     * (a re-sent commit finds the slot drained → no double-activate). Separate from [BolusCommit] so the scene and
     * bolus consume-once id-spaces never collide.
     */
    @Serializable
    @SerialName("scene_commit")
    data class SceneCommit(
        val bolusId: Long
    ) : ClientControlMessage()

    /**
     * Client asks the master to PREPARE a change of the running scene: the master checks it against ITS running scene,
     * authors the confirmation lines, parks it, and returns the preview in the signed ack. TWO-STEP — a
     * [SceneChangeCommit] follows and actually changes it. A null field leaves that part as it is: [endsAt] the new end
     * (epoch ms, the master's clock), [profilePercentage], [targetMgdl], [smb] the scene's own SMB setting.
     *
     * A master older than this message cannot read it and answers with a plain failure.
     */
    @Serializable
    @SerialName("scene_change_prepare")
    data class SceneChangePrepare(
        val endsAt: Long? = null,
        val profilePercentage: Int? = null,
        val targetMgdl: Double? = null,
        val smb: Boolean? = null
    ) : ClientControlMessage()

    /** Client confirms a prepared change: the master applies the change parked under [bolusId] EXACTLY once. */
    @Serializable
    @SerialName("scene_change_commit")
    data class SceneChangeCommit(
        val bolusId: Long
    ) : ClientControlMessage()

    /**
     * Tells the master to deactivate whatever scene is currently active.
     *
     * `triggerChain = true` mirrors master's "Skip to <ChainTarget>" choice — after deactivating,
     * the master re-checks canChain (target enabled, loop running, pump initialized, profile set)
     * and activates the active scene's configured chain target if all are met. `false` is a plain
     * stop (chain dies). Wire intentionally carries no target id: the master uses its own current
     * chain config so client-side staleness can't trigger an unintended scene.
     */
    @Serializable
    @SerialName("scene_stop")
    data class SceneStop(
        val triggerChain: Boolean = false
    ) : ClientControlMessage()

    /**
     * Generic client→master push of plain, bidirectionally-synced preference values (keys carrying a
     * `SyncSpec(direction = Bidirectional)`). One message batches every locally-changed synced key, so
     * new synced settings need no new wire type — they just appear as another entry in [prefs].
     *
     * Each entry's value is the preference serialized as a string (the master parses it back using the
     * key's declared type), plus a per-key `lastModified` the master applies last-writer-wins by.
     * Master adopts strictly-newer values and republishes via the running-config doc.
     */
    @Serializable
    @SerialName("preferences_update")
    data class PreferencesUpdate(
        val prefs: Map<String, PrefEntry>
    ) : ClientControlMessage()

    /**
     * Client asks the master to PREPARE a QuickWizard (WIZARD-mode) bolus: the master computes + constraint-caps
     * the dose on its own live state and returns the preview in the signed ack. Nothing is delivered yet. [guid]
     * identifies the QuickWizard entry (defs are synced to the client).
     */
    @Serializable
    @SerialName("bolus_prepare")
    data class BolusPrepare(
        val guid: String
    ) : ClientControlMessage()

    /**
     * Client confirms a prepared bolus: the master delivers the parked dose matching [bolusId] exactly once
     * (a re-sent commit finds the slot drained → no double-dose). [asAdvisor] = the user took the high-BG
     * "correct now, eat later" branch → deliver the correction-only advisor bolus instead of the carb wizard bolus.
     */
    @Serializable
    @SerialName("bolus_commit")
    data class BolusCommit(
        val bolusId: Long,
        val asAdvisor: Boolean = false,
        val correctionU: Double = 0.0,
    ) : ClientControlMessage()

    /**
     * Client asks the master to PREPARE a MANUAL bolus-wizard bolus from these raw inputs: the master recomputes
     * the dose on its OWN profile/COB/IOB, constraint-caps it, and returns the preview in the signed ack. Nothing
     * is delivered yet (a `BolusCommit` follows). Mirrors `BolusPrepare` (QuickWizard) but carries the full wizard
     * inputs instead of a synced guid.
     */
    @Serializable
    @SerialName("wizard_prepare")
    data class WizardPrepare(
        val bg: Double,
        val carbs: Int,
        val percentage: Int,
        val directCorrection: Double,
        val carbTime: Int,
        val useBg: Boolean,
        val useCob: Boolean,
        val useIob: Boolean,
        val useTt: Boolean,
        val useTrend: Boolean,
        val alarm: Boolean,
        val notes: String,
        val eCarbsGrams: Int = 0,
        val eCarbsDelayMinutes: Int = 0,
        val eCarbsDurationHours: Int = 0,
        // null → the master's active profile; a name → that stored profile (additive, default keeps old clients wire-compatible).
        val profileName: String? = null
    ) : ClientControlMessage()

    /**
     * Client asks the master to PREPARE a multi-action batch (≤1 FIXED bolus/carbs + ≤1 temp target): the master caps
     * the delivery (a record-only is kept as given), builds the MERGED confirmation lines for the whole batch, parks,
     * and returns the preview in the signed ack. TWO-STEP — a [BolusCommit] follows and applies the bundle (the TT per
     * the ordering rule). The replacement for the one-step [BatchApply].
     */
    @Serializable
    @SerialName("batch_prepare")
    data class BatchPrepare(
        val actions: List<BatchActionDto>
    ) : ClientControlMessage()

    /**
     * Client acknowledged (dismissed/muted) the relayed bolus-delivery-failure alarm on its side → ask the master to
     * clear ITS copy too. One-directional by design: the master silencing its own alarm must NOT clear the client's
     * (the remote initiator has to see its failed bolus). Fire-and-forget (no ack) — see ClientControlReceiver.
     */
    @Serializable
    @SerialName("dismiss_alarm")
    data object DismissAlarm : ClientControlMessage()

    /**
     * Dismiss of a BG alarm on a client (`_docs/ALARMS.md`, decision 21): the same alarm goes away on the master, which
     * passes it to every client in its hot status doc. It is already gone on the client, so there is no ACK: the client sends
     * it again after an outage until that doc shows it.
     * [until] is when it rings again if it is still there, [sentAt] the client's clock when it was given, both epoch ms.
     * [stage] is how bad the alarm was there (`AlertStage` as JSON): a phone where it is worse keeps ringing. Null for missed
     * readings.
     */
    @Serializable
    @SerialName("alert_silence")
    data class AlertSilence(
        val source: String,
        val key: String,
        val until: Long,
        val sentAt: Long,
        val stage: JsonElement? = null
    ) : ClientControlMessage()

    /**
     * Client asks the master to abort the in-progress bolus it initiated (the one being mirrored to this client).
     * Fire-and-forget: the master calls commandQueue.cancelAllBoluses() and the resulting progress terminal mirrors
     * back. Safe (only ever delivers less) and idempotent.
     */
    @Serializable
    @SerialName("stop_bolus")
    data object StopBolus : ClientControlMessage()

    /**
     * Client asks the master to stop or extend its "time to eat" timer. [action] is `EatReminderAction` by name
     * ("STOP", "EXTEND"); the master refuses a name it does not know. The changed timer reaches the client with
     * the running configuration.
     */
    @Serializable
    @SerialName("eat_reminder")
    data class EatReminderControl(
        val action: String
    ) : ClientControlMessage()
}

/** One synced preference on the wire: its value (serialized as a string) and edit timestamp. */
@Serializable
data class PrefEntry(
    val value: String,
    val lastModified: Long
)

/**
 * One action on the wire for [ClientControlMessage.BatchPrepare] — a flat, type-tagged union (avoids polymorphic
 * serializer setup). [type] selects which fields are meaningful (`bolus` vs `temp_target` vs `profile_switch` vs
 * `running_mode`). [durationMinutes] is shared by `temp_target`, `profile_switch`, and `running_mode`.
 *
 * Because every field carries a default, ANY field combination deserializes; this DTO does NOT self-validate. The
 * MASTER is the single authority: per [type] it validates that the required fields for that action are present/sane
 * and REJECTS an unknown [type] value (the `TYPE_*` constants below are the closed set). A client cannot smuggle an
 * action by setting the wrong fields — the master only reads the fields its `when(type)` branch consumes.
 */
@Serializable
data class BatchActionDto(
    val type: String,
    // bolus
    val insulin: Double = 0.0,
    val carbs: Int = 0,
    val carbsTimeOffsetMinutes: Int = 0,
    val carbsDurationHours: Int = 0,
    val recordOnly: Boolean = false,
    val notes: String = "",
    val timestamp: Long = 0L,
    val iCfgJson: String? = null,
    // temp_target
    val reason: String? = null,
    val lowMgdl: Double = 0.0,
    val highMgdl: Double = 0.0,
    val durationMinutes: Int = 0,
    val startOffsetMinutes: Int = 0,
    // profile_switch (also reuses [notes]; [profileName] null → active-profile switch)
    val percentage: Int = 0,
    val timeShiftHours: Int = 0,
    val profileName: String? = null,
    // running_mode ([RM.Mode] name; reuses [durationMinutes] for the temporary modes)
    val runningMode: String? = null,
    // temp_basal ([rate] = percent or absolute U/h per [isPercent]; reuses [durationMinutes]).
    // extended_bolus reuses [insulin] + [durationMinutes].
    val rate: Double = 0.0,
    val isPercent: Boolean = false,
    // therapy_event (careportal): reuses [timestamp], [notes], [durationMinutes]; carries its own glucose/type/site
    val teType: String? = null,
    val glucoseMgdl: Double? = null,
    val meterType: String? = null,
    val location: String? = null,
    val arrow: String? = null,
    val source: String? = null, // round-trips for symmetry; the master ignores it (relayed events are logged as Sources.NSClient)
    // bolus eCarbs split: extended carbs amount, delay, and duration (0 = no eCarbs)
    val eCarbsGrams: Int = 0,
    val eCarbsDelayMinutes: Int = 0,
    val eCarbsDurationHours: Int = 0,
    // bolus: originating QuickWizard guid (INSULIN/CARBS mode) so the master marks the entry used on commit (lastUsed)
    val quickWizardGuid: String? = null,
    // bolus: start the master's "time to eat" timer for carbsTimeOffsetMinutes once the entry is done
    val alarm: Boolean = false,
    // remove: the record type and the Nightscout ids of the records, the only ids every instance shares.
    // [localOnlyCount] counts the records without a Nightscout id: only the client has them, the master names them
    // in its confirmation. calibration reuses [glucoseMgdl] (the fingerstick value).
    val recordKind: String? = null,
    val nsIds: List<String> = emptyList(),
    val localOnlyCount: Int = 0,
    // food_save: the food's values. [nsIds] holds the Nightscout id of the food to change, and is empty for a new
    // food. Reuses [carbs].
    val foodName: String? = null,
    val foodCategory: String? = null,
    val foodSubCategory: String? = null,
    val portion: Double = 0.0,
    val unit: String? = null,
    val fat: Int? = null,
    val protein: Int? = null,
    val energy: Int? = null,
    // food_save since AAPS 4.1: the same values with their decimals, and the new fields. [carbs], [fat], [protein] and
    // [energy] still carry the rounded values, so an older master, which ignores these fields, can store the food.
    val foodCarbs: Double? = null,
    val foodFat: Double? = null,
    val foodProtein: Double? = null,
    val foodEnergy: Double? = null,
    val foodFiber: Double? = null,
    val foodBarcode: String? = null,
    val foodNote: String? = null,
    val foodImage: String? = null
) {

    companion object {

        const val TYPE_BOLUS = "bolus"
        const val TYPE_TEMP_TARGET = "temp_target"
        const val TYPE_PROFILE_SWITCH = "profile_switch"
        const val TYPE_RUNNING_MODE = "running_mode"
        const val TYPE_TEMP_BASAL = "temp_basal"
        const val TYPE_EXTENDED_BOLUS = "extended_bolus"

        // cancel_temp_basal / cancel_extended_bolus carry no fields — the master cancels its CURRENT TBR / extended bolus.
        const val TYPE_CANCEL_TEMP_BASAL = "cancel_temp_basal"
        const val TYPE_CANCEL_EXTENDED_BOLUS = "cancel_extended_bolus"

        // insulin_activate reuses [iCfgJson] — the master re-applies its active profile with this insulin config.
        const val TYPE_INSULIN_ACTIVATE = "insulin_activate"

        // therapy_event (careportal): the master persists a TherapyEvent (it is the sole writer; syncs back via NS).
        const val TYPE_THERAPY_EVENT = "therapy_event"

        // therapy_event_edit: the master UPDATES an existing TherapyEvent it locates by teType+timestamp (reuses the
        // teType/timestamp/location/arrow/notes/source fields). Distinct from create so it never insert-if-news.
        const val TYPE_THERAPY_EVENT_EDIT = "therapy_event_edit"

        // remove: the master removes its own copies of [nsIds] of [recordKind]; ids it does not have are skipped.
        const val TYPE_REMOVE = "remove"

        // remove_start_events: the master removes every "AndroidAPS started" event, matched by its own text. No fields.
        const val TYPE_REMOVE_START_EVENTS = "remove_start_events"

        // calibration: the master stores the fingerstick [glucoseMgdl] paired with its own latest sensor reading.
        const val TYPE_CALIBRATION = "calibration"

        // second_sensor_switch: the loop of the master uses its second CGM sensor (the pre-soak) from now on. No fields.
        const val TYPE_SECOND_SENSOR_SWITCH = "second_sensor_switch"

        // food_save: the master adds a food, or changes its own copy of the food with the Nightscout id in [nsIds].
        const val TYPE_FOOD_SAVE = "food_save"
    }
}
