package app.aaps.core.interfaces.rx.weardata

import app.aaps.core.interfaces.alerts.EatReminderAction
import app.aaps.core.data.model.CarbsType
import app.aaps.core.interfaces.overview.InsulinDirection
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.interfaces.rx.events.Event
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable
sealed class EventData : Event() {

    var sourceNodeId = ""

    fun serialize() = Json.encodeToString(serializer(), this)

    @ExperimentalSerializationApi
    fun serializeByte() = ProtoBuf.encodeToByteArray(serializer(), this)

    companion object {

        /**
         * Tolerates unknown keys so an app on an older build can still decode payloads from a
         * newer peer that added fields (phone and wear are not always updated together).
         */
        private val lenientJson = Json { ignoreUnknownKeys = true }

        fun deserialize(json: String) = try {
            lenientJson.decodeFromString(serializer(), json)
        } catch (_: Exception) {
            Error(Clock.System.now().toEpochMilliseconds())
        }

        @ExperimentalSerializationApi
        fun deserializeByte(byteArray: ByteArray) = try {
            ProtoBuf.decodeFromByteArray(serializer(), byteArray)
        } catch (_: Exception) {
            Error(Clock.System.now().toEpochMilliseconds())
        }
    }

    // Mobile <- Wear
    @Serializable
    data class ActionPong(val timeStamp: Long, val apiLevel: Int) : EventData()

    /**
     * What the watch did with `StringKey.WearPushedWatchface`. Sent after the startup sync, after
     * every install, and in reply to [Preferences], so the phone shows the face choice only on a
     * watch that has Watch Face Push (Wear OS 6+) and can tell when the watch still holds the other
     * face. [installedFace] is a `PushedWatchfaceId` value, or null when no face of ours is installed.
     *
     * [knownFaces] are the `PushedWatchfaceId` values this wear app can install. A wear app made before a
     * face was added does not have that face: it took the unknown id as the Custom watchface and installed
     * that in its place. So the phone offers only the faces in this list. Empty from a wear app that does
     * not send the list yet, see `PushedWatchfaceId.installable`.
     */
    @Serializable
    data class WatchFacePushStatus(
        val supported: Boolean,
        val installedFace: String? = null,
        val knownFaces: List<String> = emptyList()
    ) : EventData()

    @Serializable
    data class WearException(
        val timeStamp: Long,
        val exception: ByteArray,
        val board: String,
        val fingerprint: String,
        val sdk: String,
        val model: String,
        val manufacturer: String,
        val product: String
    ) : EventData() {

        override fun equals(other: Any?): Boolean =
            when (other) {
                !is WearException -> false
                else              -> timeStamp == other.timeStamp && fingerprint == other.fingerprint
            }

        override fun hashCode(): Int {
            return 31 * timeStamp.hashCode() + fingerprint.hashCode()
        }
    }

    @Serializable
    data class Error(val timeStamp: Long) : EventData() // ignored

    @Serializable
    data class CancelBolus(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionResendData(val from: String) : EventData()

    @Serializable
    data class ActionPumpStatus(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionLoopStatus(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionLoopStatusDetailed(
        val timeStamp: Long
    ) : EventData()

    @Serializable
    data class LoopStatusResponse(
        val timeStamp: Long,
        val data: LoopStatusData
    ) : EventData()

    @Serializable
    data class ActionTddStatus(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionECarbsPreCheck(val carbs: Int, val carbsTimeShift: Int, val duration: Int) : EventData()

    @Serializable
    data class ActionBolusPreCheck(val insulin: Double, val carbs: Int) : EventData()

    @Serializable
    data class ActionFillPreCheck(val insulin: Double) : EventData()

    @Serializable
    data class ActionFillPresetPreCheck(val button: Int) : EventData()

    /**
     * The watch asks for the data of the profile switch. The answer is [ActionProfileSwitchOpenActivity].
     *
     * [use] came later. The phone sends it back with its answer, because an answer does not say which request it
     * is for. An older phone sends none back, and the watch then opens the picker or the dialog as before.
     */
    @Serializable
    data class ActionProfileSwitchSendInitialData(val timeStamp: Long, val use: Use = Use.OPEN) : EventData() {

        /** What the watch does with the answer. Keep new values at the END, see [ActionTempTargetPreCheck]. */
        @Serializable
        enum class Use {

            /** The watch opens the profile picker or the dialog. A tile asks so, and a watch without this field. */
            OPEN,

            /** As [OPEN], but a menu asked: the picker then stays open after the wearer chose a profile. */
            OPEN_FROM_MENU,

            /** The profile picker is open and asks for its data again. The watch opens nothing for the answer. */
            REFRESH
        }
    }

    /**
     * [profileName] came later. It names the profile of the phone's profile list that the wearer picked. Without a
     * name the phone changes its last profile switch that has no end, which is what a watch without the profile
     * picker asks for. That is not the profile that runs while a temporary switch to another profile runs, so the
     * picker sends the name for the profile that runs too.
     */
    @Serializable
    data class ActionProfileSwitchPreCheck(val timeShift: Int, val percentage: Int, val duration: Int, val profileName: String? = null) : EventData()

    /**
     * [carbsType] came later. A watch without it sends none, and bread is what it did before: all carbs now, no eCarbs.
     * [carbTime] is minutes from now until the carbs are eaten, as on the phone, and [alarm] starts the "time to eat" timer then.
     */
    @Serializable
    data class ActionWizardPreCheck(val carbs: Int, val percentage: Int, val carbsType: CarbsType = CarbsType.BREAD, val carbTime: Int = 0, val alarm: Boolean = false) : EventData()

    @Serializable
    data class ActionQuickWizardPreCheck(val guid: String) : EventData()

    @Serializable
    data class ActionUserActionPreCheck(val id: String, val title: String) : EventData()

    @Serializable
    data class ActionUserActionConfirmed(val id: String, val title: String) : EventData()

    @Serializable
    data class ActionScenePreCheck(val id: String, val title: String) : EventData()

    @Serializable
    data class ActionSceneConfirmed(val id: String, val title: String, val bolusId: Long? = null) : EventData()

    @Serializable
    class ActionSceneStop : EventData()

    /**
     * The watch asks for the confirmation before ending the active scene. With [triggerChain] the
     * wearer chose "Skip to" the scene's follow-up rather than plain "End"; the phone builds the
     * matching confirmation and echoes the flag in [ActionSceneStopConfirmed].
     */
    @Serializable
    data class ActionSceneStopPreCheck(val triggerChain: Boolean = false) : EventData()

    /** The wearer confirmed. [triggerChain] as in [ActionSceneStopPreCheck]; the master re-derives the target itself. */
    @Serializable
    data class ActionSceneStopConfirmed(val triggerChain: Boolean = false) : EventData()

    /**
     * The watch asks for the confirmation of a change of the running scene. With no scene running the change starts
     * the Ongoing scene, and then [endsAt] must be set. Only what changes is set, as in `SceneChange` of the phone.
     *
     * @param endsAt the new end, epoch ms
     * @param targetMgdl the new temp target in mg/dL
     */
    @Serializable
    data class ActionSceneChangePreCheck(
        val endsAt: Long? = null,
        val profilePercentage: Int? = null,
        val targetMgdl: Double? = null,
        val smb: Boolean? = null
    ) : EventData()

    /** The wearer confirmed the change that the phone keeps under [id]. */
    @Serializable
    data class ActionSceneChangeConfirmed(val id: Long) : EventData()

    /**
     * A scene screen of the watch opened. The phone answers with [SceneList] and [ActiveSceneState], so the screen
     * shows the scenes and the values as they are now.
     */
    @Serializable
    data class SceneStateRequest(val timeStamp: Long) : EventData()

    /**
     * What the phone knows about the active scene, for the scene tile and Loop Status.
     *
     * Everything after [active] is defaulted: a phone from before these fields sends only the
     * boolean, and the watch then behaves as it did, with no name, no end and no Skip button. Keep
     * new fields at the END of this class: the ProtoBuf wire format numbers fields by declaration order.
     *
     * @param sceneName the active scene's name, null when none is active or the phone is old
     * @param endTime when the scene ends, epoch ms; null for an indefinite scene
     * @param chainTargetName the follow-up scene that would start on "Skip to", resolved on the
     *   phone with the master's runtime checks or the client's catalog; null when there is none
     * @param card the values a change starts from; null from a phone that cannot change a scene from the watch, and
     *   then the watch offers no change and no Ongoing scene
     */
    @Serializable
    data class ActiveSceneState(
        val active: Boolean,
        val sceneName: String? = null,
        val endTime: Long? = null,
        val chainTargetName: String? = null,
        val card: SceneCard? = null
    ) : EventData() {

        /**
         * The scene card of the phone: the values of the running scene, or with no scene running what the phone has
         * now, which is where the Ongoing scene starts ([ongoing]).
         *
         * [ongoing] is false only while a scene really runs. [active] is wider: it is still true for a scene that
         * ended and whose banner is not closed yet.
         *
         * @param endsAt when the running scene ends, epoch ms; null for a scene with no end and for [ongoing]
         * @param percentage the profile percentage in use
         * @param targetMgdl the temp target in mg/dL, or null when there is none
         * @param smb whether SMB is on
         * @param startTargetMgdl the target of the profile in mg/dL: the first step starts here when [targetMgdl] is null
         */
        @Serializable
        data class SceneCard(
            val ongoing: Boolean,
            val endsAt: Long? = null,
            val percentage: Int,
            val targetMgdl: Double? = null,
            val smb: Boolean,
            val startTargetMgdl: Double
        )
    }

    @Serializable
    data class RunningModeRequest(val timeStamp: Long) : EventData()

    /**
     * The temp target picker of the watch opened. The phone answers with [TempTargetPresetList] and a [Status],
     * so the picker shows the presets and the target as they are now.
     */
    @Serializable
    data class TempTargetPresetRequest(val timeStamp: Long) : EventData()

    /**
     * The wearer picked a running mode: the position [index] in the [RunningModeList] with the time stamp
     * [timeStamp]. [mode] is the mode that the wearer saw at that position. The phone refuses the choice when its
     * list has another mode there, so a choice from an old list cannot become another mode. Null from a watch
     * app that does not send it.
     */
    @Serializable
    data class RunningModeSelected(
        val timeStamp: Long,
        val index: Int,
        val duration: Int? = null,
        val mode: RunningModeList.AvailableRunningMode.RunningMode? = null
    ) : EventData()

    /** Wear ✓ on a running-mode change → the master's parked, consume-once [bolusId] (the shared batch confirm path). */
    @Serializable
    data class RunningModeConfirmed(val bolusId: Long) : EventData()

    @Serializable
    data class ActionHeartRate(
        val duration: Long,
        val timestamp: Long,
        val beatsPerMinute: Double,
        val device: String
    ) : EventData() {

        override fun toString() =
            "HR ${beatsPerMinute.toInt()} at ${Instant.fromEpochMilliseconds(timestamp)} for ${duration / 1000.0}sec $device"
    }

    @Serializable
    data class ActionStepsRate(
        val duration: Long,
        val timestamp: Long,
        val steps5min: Int,
        val steps10min: Int,
        val steps15min: Int,
        val steps30min: Int,
        val steps60min: Int,
        val steps180min: Int,
        val device: String
    ) : EventData() {

        override fun toString() =
            "STEPS 5min: $steps5min, 10min: $steps10min, 15min: $steps15min, 30min: $steps30min, 60min: $steps60min, 180min: $steps180min at ${Instant.fromEpochMilliseconds(timestamp)} for ${duration / 1000.0}sec $device"
    }

    /**
     * The watch asks for a temp target. Keep new fields and new commands at the END: the ProtoBuf wire format
     * numbers them by declaration order.
     *
     * @param presetId the id of the phone's preset to start, for [TempTargetCommand.PRESET_ID]. The watch has the
     * ids from [TempTargetPresetList].
     */
    @Serializable
    data class ActionTempTargetPreCheck(
        val command: TempTargetCommand,
        val isMgdl: Boolean = true, val duration: Int = 0, val low: Double = 0.0, val high: Double = 0.0, // manual
        val presetId: String = ""
    ) : EventData() {

        @Serializable
        enum class TempTargetCommand {

            PRESET_ACTIVITY, PRESET_HYPO, PRESET_EATING, CANCEL, MANUAL, PRESET_ID
        }

    }

    // Mobile <- Wear return

    /** Wear ✓ on a wizard / quick-wizard bolus → the master's parked, consume-once bolusId ([timeStamp] is the
     *  opaque id field, == the master `wizard.timeStamp`; the wear caller echoes the id `prepareWizard`/`prepareQuickWizard` returned). */
    @Serializable
    data class ActionWizardConfirmed(val timeStamp: Long, val correctionU: Double = 0.0) : EventData()

    @Serializable
    data class ActionTempTargetConfirmed(val bolusId: Long) : EventData()

    @Serializable
    data class ActionBolusConfirmed(val bolusId: Long) : EventData()

    @Serializable
    data class ActionECarbsConfirmed(val bolusId: Long) : EventData()

    @Serializable
    data class ActionFillConfirmed(val insulin: Double) : EventData()

    @Serializable
    data class ActionProfileSwitchConfirmed(val bolusId: Long) : EventData()

    @Serializable
    data class OpenLoopRequestConfirmed(val timeStamp: Long) : EventData()

    @Serializable
    data class RunningModeList(val timeStamp: Long, val states: List<AvailableRunningMode>) : EventData() {

        @Serializable
        data class AvailableRunningMode(
            val state: RunningMode,
            val durations: List<Int>? = null,
            val title: String? = null, // used for FAKE_DIVIDER
        ) {

            @Serializable
            enum class RunningMode {

                // See LoopDialog
                LOOP_OPEN,
                LOOP_LGS,
                LOOP_CLOSED,

                LOOP_DISABLE,

                LOOP_USER_SUSPEND, // 1h, 2h, 3h, 10h
                LOOP_PUMP_SUSPEND,
                LOOP_RESUME,

                PUMP_DISCONNECT, // 15m, 30m, 1h, 2h, 3h
                PUMP_RECONNECT,

                // Returned current statuses
                LOOP_UNKNOWN,
                SUPERBOLUS,
            }
        }
    }

    // Mobile -> Wear
    @Serializable
    data class CancelNotification(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionGetCustomWatchface(
        val customWatchface: ActionSetCustomWatchface,
        val exportFile: Boolean = false,
        val withDate: Boolean = true
    ) : EventData()

    @Serializable
    data class ActionPing(val timeStamp: Long) : EventData()

    @Serializable
    data class OpenSettings(val timeStamp: Long) : EventData()

    @Serializable
    data class BolusProgress(val percent: Int, val status: String) : EventData()

    interface EventDataSet {

        var dataset: Int
    }

    @Serializable
    data class SingleBg(
        override var dataset: Int,
        var timeStamp: Long,
        val sgvString: String = "---",
        val glucoseUnits: String = "-",
        val slopeArrow: String = "--",
        val delta: String = "--",
        val deltaDetailed: String = "--",
        val avgDelta: String = "--",
        val avgDeltaDetailed: String = "--",
        val sgvLevel: Long = 0,
        val sgv: Double,
        val high: Double, // highLine
        val low: Double, // lowLine
        val color: Int = 0,
        val deltaMgdl: Double? = null,
        val avgDeltaMgdl: Double? = null,
        val id: Int = 0,
        // True when the watch read this value from the sensor itself (direct-to-watch), not from the phone.
        // Such a value is for the watch faces only. Keep new fields at the END of this class: the ProtoBuf
        // wire format numbers fields by declaration order.
        val fromSensor: Boolean = false
    ) : EventDataSet, EventData(), Comparable<SingleBg> {

        override fun equals(other: Any?): Boolean =
            when {
                other !is SingleBg   -> false
                color != other.color -> false
                else                 -> timeStamp == other.timeStamp
            }

        override fun hashCode(): Int {
            return 31 * timeStamp.hashCode() + color.hashCode()
        }

        override fun compareTo(other: SingleBg): Int {
            // reverse order endTime get latest first
            if (this.timeStamp < other.timeStamp) return 1
            return if (this.timeStamp > other.timeStamp) -1 else 0
        }
    }

    @Serializable
    data class GraphData(
        val entries: ArrayList<SingleBg>
    ) : EventData()

    @Serializable
    data class TreatmentData(
        val temps: ArrayList<TempBasal>,
        val basals: ArrayList<Basal>,
        val boluses: ArrayList<Treatment>,
        val predictions: ArrayList<SingleBg>,
        /**
         * The SMB size cuts of the phone's IOB graph, taken over a whole day of SMBs, so the watch
         * draws an SMB with the same size as the phone. Both -1 when there is nothing to tell apart
         * (then every SMB is medium), or from a phone that does not send them.
         */
        val smbSmallBelow: Double = -1.0,
        val smbLargeFrom: Double = -1.0,
        /**
         * The same for the manual boluses and for the carbs, the cuts of the phone's BG graph
         * markers, thirds from zero to the day's largest. A piece of extended carbs comes out small
         * next to the meal it belongs to.
         */
        val bolusSmallBelow: Double = -1.0,
        val bolusLargeFrom: Double = -1.0,
        val carbsSmallBelow: Double = -1.0,
        val carbsLargeFrom: Double = -1.0,
        /**
         * The target line of the phone's BG graph, as the points where it changes plus a last one at the end of
         * the range: the temporary target's middle while one runs, else the profile's. Empty from a phone that
         * does not send it.
         */
        val targets: ArrayList<Target> = ArrayList(),
        /**
         * The basal after now, for the basal band of the watch graph: the profile's segments and the part of a
         * running temp basal up to its planned end. [basals] and [temps] end at now, because the code-based
         * faces draw all of them and their chart follows the data. Empty from a phone that does not send them.
         */
        val basalsAhead: ArrayList<Basal> = ArrayList(),
        val tempsAhead: ArrayList<TempBasal> = ArrayList(),
    ) : EventData() {

        /** One point of the target line, [mgdl] from [timeStamp] until the next point. */
        @Serializable
        data class Target(
            val timeStamp: Long,
            val mgdl: Double
        )

        @Serializable
        data class TempBasal(
            val startTime: Long,
            val startBasal: Double,
            val endTime: Long,
            val endBasal: Double,
            val amount: Double
        )

        @Serializable
        data class Basal(
            val startTime: Long,
            val endTime: Long,
            val amount: Double
        )

        @Serializable
        data class Treatment(
            val date: Long,
            val bolus: Double,
            val carbs: Double,
            val isSMB: Boolean,
            val isValid: Boolean,
        )
    }

    @Serializable
    data class Status(
        override var dataset: Int,
        val externalStatus: String,
        val iobSum: String,
        val iobDetail: String,
        val cob: String,
        val currentBasal: String,
        val battery: String,
        val rigBattery: String,
        val openApsStatus: Long,
        val bgi: String,
        val batteryLevel: Int,
        val patientName: String = "",
        val tempTarget: String,
        val tempTargetLevel: Int,
        val tempTargetDuration: Long = -1L,
        val reservoirString: String,
        val reservoir: Double,
        val reservoirLevel: Int,
        // Numeric COB in grams for input bounds on the watch; -1.0 = unknown (older sender or no data)
        val cobValue: Double = -1.0,
        // Current running mode for the wear running-mode complication; UNKNOWN = older sender.
        // Keep new fields at the END of this class: the ProtoBuf wire format numbers fields by declaration order.
        val loopMode: LoopStatusData.LoopMode = LoopStatusData.LoopMode.UNKNOWN,
        // End time (epoch ms) of a temporary running mode (suspend/disconnect/superbolus); null when permanent or older sender
        val modeEndTime: Long? = null,
        // Whether the active scene set the running mode, so the picker can mark it; false from an older sender
        val modeFromScene: Boolean = false,
        // The "time to eat" timer: when it was started and when it rings. Null when none runs, or from an older sender.
        // The watch draws the end in its BG graph and rings itself at that time.
        val eatReminderStartedAt: Long? = null,
        val eatReminderEndsAt: Long? = null,
        // SMB and what the loop does with insulin now, as the overview shows them (InsulinNowProvider), for the
        // overview watchface. The texts are formatted by the phone. Defaults = an older sender: no SMB triangle,
        // no insulin-now line.
        val smbState: SmbState = SmbState.OFF,
        val insulinDirection: InsulinDirection = InsulinDirection.NONE,
        val insulinRateText: String = "",
        val insulinSmbText: String = "",
        // The most the pump can measure (a patch pump, as a pod: 50 U), so the watch measures its reservoir bar
        // against it; -1 = not known (not a patch pump, or an older sender). Above it, reservoir is that limit and
        // reservoirString reads "50+ U" as on the phone.
        val reservoirRangeMax: Double = -1.0,
        // The full length (ms) of the active temp target, so the watch can draw how much of its time is left;
        // -1 = no temp target, or an older sender.
        val tempTargetTotalDuration: Long = -1L,
        // Whether the active scene set the temp target, so the picker can mark it; false from an older sender
        val tempTargetFromScene: Boolean = false
    ) : EventData(), EventDataSet

    @Serializable
    data class Preferences(
        val timeStamp: Long,
        val wearControl: Boolean,
        val unitsMgdl: Boolean,
        val bolusPercentage: Int,
        val maxCarbs: Int,
        val maxBolus: Double,
        val insulinButtonIncrement1: Double,
        val insulinButtonIncrement2: Double,
        val carbsButtonIncrement1: Int,
        val carbsButtonIncrement2: Int,
        /**
         * Which embedded Watch Face Format face the wear app installs through Watch Face Push, as
         * a value of `StringKey.WearPushedWatchface`. Defaulted, so a payload from a phone that
         * predates the field still decodes and keeps the face that was pushed before.
         */
        val pushedWatchface: String = "cwf",
        /**
         * The phone's `AlertOverrideDoNotDisturb`. With it off, the watch's alarms only vibrate while the watch
         * is in Do Not Disturb, as on the phone. Defaulted to on, so a payload from a phone that predates the
         * field keeps the alarms as they were.
         */
        val alertOverrideDnd: Boolean = true
    ) : EventData()

    @Serializable
    data class QuickWizard(
        val entries: ArrayList<QuickWizardEntry>
    ) : EventData() {

        @Serializable
        data class QuickWizardEntry(
            val guid: String,
            val buttonText: String,
            val carbs: Int,
            val validFrom: Int,
            val validTo: Int,
            val lastUsed: Long = 0L,
            val mode: Int = 0,
            val insulin: Double = 0.0
        ) : EventData()
    }

    @Serializable
    data class UserAction(
        val entries: ArrayList<UserActionEntry>
    ) : EventData() {

        @Serializable
        data class UserActionEntry(
            val timeStamp: Long,
            // Stable UUID of the AutomationEvent — survives reload / NS sync, unlike the prior
            // identity-hashCode-as-Int which lost the binding whenever the master reconstructed
            // its event list and silently broke wear taps.
            val id: String,
            val title: String
        ) : EventData()
    }

    @Serializable
    data class SceneList(
        val entries: ArrayList<SceneEntry>
    ) : EventData() {

        @Serializable
        data class SceneEntry(
            val timeStamp: Long,
            val id: String,
            val title: String
        ) : EventData()
    }

    /**
     * The temp target presets of the phone, in the phone's order: the fixed presets first, then the wearer's own.
     * The watch shows them in its temp target picker and starts one with
     * [ActionTempTargetPreCheck.TempTargetCommand.PRESET_ID].
     */
    @Serializable
    data class TempTargetPresetList(
        val entries: ArrayList<PresetEntry>
    ) : EventData() {

        /**
         * @param id the preset's id on the phone
         * @param title the name as the phone shows it
         * @param target the target in the phone's glucose unit, as a text without the unit
         * @param durationMinutes how long the temp target runs
         * @param kind which icon the watch shows
         */
        @Serializable
        data class PresetEntry(
            val id: String,
            val title: String,
            val target: String,
            val durationMinutes: Int,
            val kind: Kind = Kind.CUSTOM
        )

        @Serializable
        enum class Kind {

            EATING_SOON, ACTIVITY, HYPO, CUSTOM
        }
    }

    @Serializable
    data class ActionSetCustomWatchface(val customWatchfaceData: CwfData) : EventData()

    @Serializable
    data class ActionUpdateCustomWatchface(val customWatchfaceData: CwfData) : EventData()

    @Serializable
    data class ActionrequestCustomWatchface(val exportFile: Boolean) : EventData()

    @Serializable
    data class ActionrequestSetDefaultWatchface(val timeStamp: Long) : EventData()

    @Serializable
    data class ActionProfileSwitchOpenActivity(
        val timeShift: Int,
        val percentage: Int,
        val duration: Int,
        /** The names of the stored profiles, in the order of the phone. An older phone sends none. */
        val profiles: List<String> = emptyList(),
        /**
         * The profile that runs now, as the Loop Status screen shows it: its name, how long a temporary switch still
         * runs and the profile that returns after it. The profile picker shows the same. An older phone sends none.
         */
        val profile: ProfileInfo? = null,
        /** The [ActionProfileSwitchSendInitialData.use] of the request that this answers. */
        val use: ActionProfileSwitchSendInitialData.Use = ActionProfileSwitchSendInitialData.Use.OPEN
    ) : EventData()

    @Serializable
    data class OpenLoopRequest(val title: String, val message: String, val returnCommand: EventData?) : EventData()

    /** One master-authored confirmation row the watch renders verbatim. [role] is a [ConfirmationRole] name (color hint). */
    @Serializable
    data class ConfirmActionLine(val role: String, val text: String)

    /**
     * Raw bolus-wizard calculation breakdown sent alongside [ConfirmAction] for wizard/quick-wizard boluses.
     * The watch renders a dedicated "Calculations" page so the user can inspect the full dose breakdown before
     * confirming. Absent (null) for non-wizard actions (TT, PS, RM, scene, batch-only bolus/carbs).
     * All insulin values are in the user's units (U); [sens] and [ic] are in profile units.
     */
    @Serializable
    data class WizardDetail(
        val totalInsulin: Double,
        val unclampedInsulin: Double = totalInsulin,
        val carbs: Int,
        val insulinFromBG: Double,
        val insulinFromTrend: Double,
        val insulinFromCOB: Double,
        val insulinFromCarbs: Double,
        val insulinFromBolusIOB: Double,
        val insulinFromBasalIOB: Double,
        val includeBolusIOB: Boolean,
        val includeBasalIOB: Boolean,
        val percentageCorrection: Int,
        val cob: Double,
        /** Formatted TT target string in profile units (e.g. "5.5" or "5.0-5.5"), null when no TT was used. */
        val tempTargetLabel: String?,
        val ic: Double,
        val sens: Double,
        val eCarbsGrams: Int = 0,
        val eCarbsDelayMinutes: Int = 0,
        val eCarbsDurationHours: Int = 0,
        val carbTimeMinutes: Int = 0,
        val alarm: Boolean = false,
        val maxBolus: Double = 0.0,
        val bolusStep: Double = 0.0,
    )

    @Serializable // returnCommand is sent back to Mobile after confirmation
    data class ConfirmAction(
        val title: String,
        val message: String,
        val returnCommand: EventData?,
        // Master-authored, color-coded confirmation rows (bolus / carbs / eCarbs / temp target / profile switch /
        // running mode): the watch renders these verbatim, the same lines the phone dialog + every client show.
        val lines: List<ConfirmActionLine> = emptyList(),
        // [deferConfirm] = the watch must NOT flash the local success animation on ✓, but instead show the
        // "contacting master" spinner and wait for the real terminal ([RemoteDelivered] = success, or an error
        // [ConfirmAction]). The phone sets it for every action that answers with that terminal (bolus/wizard/TT/PS/RM/
        // eCarbs/scene), on a master and on an AAPSCLIENT: the ✓ of the watch can get lost on its way to the phone,
        // and on a client the commit is also a round-trip to the master. False = the phone sends no terminal for this
        // action (fill, user action, or a phone before this rule on a master) → the watch shows success at once.
        val deferConfirm: Boolean = false,
        // Optional wizard calculation breakdown: populated for bolus-wizard and quick-wizard prepares, null for all
        // other actions. The watch shows an extra "Calculations" page before the confirm page when present.
        val wizardDetail: WizardDetail? = null,
    ) : EventData()

    /**
     * Mobile→Wear: show a transient "Contacting master…" spinner while a CLIENT→master round-trip is in flight (the
     * watch-on-client insulin relay). Dismissed when the resolving [ConfirmAction] (prepare lines / error) or
     * [RemoteDelivered] (commit success) arrives, or by the spinner's own timeout. Emitted only on an AAPSCLIENT.
     */
    @Serializable
    data object ContactingMaster : EventData()

    /**
     * Mobile→Wear: terminal for a deferred commit that the master APPLIED — the watch shows its success
     * animation now (it deferred it on ✓). A master sends it when it took the command, an AAPSCLIENT when its master
     * did. For a bolus this is before the delivery: a pump failure comes later as the delivery alarm.
     */
    @Serializable
    data object RemoteDelivered : EventData()

    /** Wear -> Mobile: the quick snooze of the watch. Every alarm that rings is silenced on this phone. */
    @Serializable
    data class SnoozeAlert(val timeStamp: Long) : EventData()

    /**
     * Wear -> Mobile: the answer to the watch's notification of the phone's alarm ([AlarmRinging]). [everywhere] is
     * Dismiss: the alarm goes away as with Dismiss on the phone, a BG alarm on every paired phone. Without it, it is a swipe
     * of that notification, or Silence of a watch app older than 4.1: silenced on this phone only.
     *
     * [source] and [key] are those of the [AlarmRinging] it answers: another alarm may sound on the phone by now. Null from
     * an older watch app, and for a card that is not an alert: then the answer is for what sounds.
     */
    @Serializable
    data class DismissAlert(val timeStamp: Long, val everywhere: Boolean = false, val source: String? = null, val key: String? = null) : EventData()

    /**
     * Wear -> Mobile: "Silence 15 min" on the watch's notification of the phone's alarm. The alarm is silenced on this
     * phone and rings again after [minutes], on the phone and on the watch. [source] and [key] as in [DismissAlert].
     */
    @Serializable
    data class MuteAlert(val timeStamp: Long, val minutes: Int, val source: String? = null, val key: String? = null) : EventData()

    /**
     * Mobile -> Wear: an alarm rings on the phone, with its title and text. The watch shows them in a notification,
     * so it tells why the phone makes a sound, with the buttons the alarm has on the phone's notification: Dismiss when
     * [dismiss], and Silence for each of [silenceMinutes]. A card that is not an alert has neither, and the watch then shows
     * one Silence. Not sent for the "time to eat" alarm: the watch rings that one by itself.
     *
     * [canMute] is for a watch app older than 4.1, which shows Silence, and Mute 5 min when it is set.
     * [vibrateOnly]: the user chose Vibrate for it on the phone, so the watch vibrates and makes no sound either.
     * [source] and [key] name the alert, for the answer. Null for a card that is not an alert.
     */
    @Serializable
    data class AlarmRinging(
        val timeStamp: Long,
        val title: String,
        val status: String,
        val canMute: Boolean,
        val vibrateOnly: Boolean = false,
        val dismiss: Boolean = false,
        val silenceMinutes: List<Int> = emptyList(),
        val source: String? = null,
        val key: String? = null
    ) : EventData()

    /** Mobile -> Wear: the alarm shown on the phone was stopped, on the phone or from the watch, or replaced. */
    @Serializable
    data class AlarmStopped(val timeStamp: Long) : EventData()

    /**
     * Stop or +5 min of the "time to eat" timer, from the watch's ring screen. The phone runs it on the
     * master, a client relays it to its master.
     */
    @Serializable
    data class ActionEatReminder(val action: EatReminderAction) : EventData()

    // Wear -> Wear (workaround)
    @Serializable
    data class RunningModePreSelect(
        val timeStamp: Long,
        val stateIndex: Int,
        val durations: List<Int>,
        val title: String = "",
        // The mode at stateIndex when the tile or the picker made this action. Null in an action from an older app.
        val mode: RunningModeList.AvailableRunningMode.RunningMode? = null
    ) : EventData()

    // Direct-to-watch. Appended at the END of the class on purpose, so nothing above moves.

    /**
     * Mobile -> Wear: direct-to-watch for the Dexcom ONE+ / G7 the phone reads. With [active] the watch
     * connects to the sensor itself, in the sensor's watch slot, next to the phone. It makes its own key
     * from [pairingCode]; the phone's key never leaves the phone. Without [active] the watch lets the
     * sensor go and forgets it.
     *
     * The watch's readings go to its faces. They come back to the phone only when [sendReadings] is
     * true, as [CgmWatchReadings], and the phone checks them again before the loop gets them.
     *
     * @param sendReadings true when the user lets the loop use the watch's readings while the phone
     *   misses them. False by default: then the watch sends no reading at all.
     * @param pairingCerts the certificates that a sensor asks for at the first pairing, as the sensor
     *   driver encodes them, or null when the phone has none. The user brought them into the phone and
     *   the watch pairs by itself, so it needs them too.
     */
    @Serializable
    data class CgmWatchDirect(
        val active: Boolean,
        val pairingCode: String? = null,
        val address: String? = null,
        val serial: String? = null,
        val sensorName: String? = null,
        val sendReadings: Boolean = false,
        val pairingCerts: String? = null
    ) : EventData() {

        // Never print the pairing code or the certificates in a log line.
        override fun toString(): String =
            "CgmWatchDirect(active=$active, address=$address, serial=$serial, sensorName=$sensorName, sendReadings=$sendReadings, " +
                "pairingCode=${if (pairingCode == null) "null" else "***"}, pairingCerts=${if (pairingCerts == null) "null" else "***"})"
    }

    /**
     * Wear -> Mobile: the readings the watch took from the sensor [address] itself and the phone does
     * not have yet. Sent only when the phone asked for them ([CgmWatchDirect.sendReadings]).
     *
     * @param sentAt the watch's clock when it sent the message. The phone refuses the readings when
     *   it does not agree with its own clock. Null from a watch app that does not send it.
     */
    @Serializable
    data class CgmWatchReadings(
        val address: String,
        val readings: List<CgmWatchReading>,
        val sentAt: Long? = null
    ) : EventData()

    /** One reading of [CgmWatchReadings], in mg/dL, with the sensor's rate of change in mg/dL per minute. */
    @Serializable
    data class CgmWatchReading(
        val timestamp: Long,
        val mgdl: Double,
        val slopeMgdlPerMin: Double? = null
    )

    /** Wear -> Mobile: how the watch's own connection to the sensor is doing (direct-to-watch). */
    @Serializable
    data class CgmWatchStatus(
        val state: CgmWatchState,
        /** The sensor the watch is set up for, so the phone can see when the watch holds an old one. */
        val address: String? = null,
        val latestReadingAt: Long? = null,
        /** The last problem, in plain words, for the phone's status line. */
        val detail: String? = null,
        /** True when the watch may put the app to sleep in the background and miss readings. */
        val batteryRestricted: Boolean = false
    ) : EventData()

    @Serializable
    enum class CgmWatchState {

        /** Direct-to-watch is off. */
        OFF,

        /** The watch runs Android 11 or older; the sensor code needs Android 12. */
        NOT_SUPPORTED,

        /** The wearer has to allow Bluetooth on the watch. */
        NEEDS_PERMISSION,
        BLUETOOTH_OFF,

        /** No key yet: the next connection runs the key exchange and the pairing prompt. */
        PAIRING,

        /** Paired, waiting for the sensor's next reading. The normal state between readings. */
        WAITING,
        CONNECTED,

        /** The sensor refused the watch. [CgmWatchStatus.detail] says why. */
        REFUSED
    }
}
