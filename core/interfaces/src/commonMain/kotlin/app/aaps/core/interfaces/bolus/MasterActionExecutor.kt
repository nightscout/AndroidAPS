package app.aaps.core.interfaces.bolus

import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.interfaces.rx.weardata.EventData

/**
 * The master's side of every user action: **prepare → confirm → apply**. It runs only on the master. A client
 * reaches it through [BatchExecutor] or [WizardExecutor], which send the request to the master.
 *
 * Boluses and carbs (wizard, quick wizard, fixed amounts) are the main part. A batch ([prepareBatch]) can also hold
 * other actions, for example a temp target, a profile switch, removing records or a calibration ([BatchAction]). Owns the single consume-once "pending" slot shared by all prechecks, computes the dose on the
 * master's own current state, and delivers via the command queue (which re-applies bolus constraints — the safety cap
 * holds regardless of caller).
 *
 * One audited path for every trigger (local UI, client, watch, SMS, Garmin): callers adapt only the transport —
 * render the [PrepareResult.Preview], surface errors via the `onError` sink, and tag the user entry with a [Sources].
 *
 * Declared here (interfaces only — no `core:objects` dependency, so it exposes primitives, not the
 * `BolusWizard` compute object); impl lives in `:implementation`. Idempotency: [confirm] drains the slot
 * and requires the bolusId to match, so a re-sent confirm finds it empty → never a double-bolus.
 */
interface MasterActionExecutor {

    /**
     * Park a pending bolus directly. **Test-only seeding seam** for the consume-once [confirm] contract — there is
     * no production caller: every surface now parks via [prepareWizard] / [prepareQuickWizard] / [prepareBatch].
     */
    fun setPending(insulin: Double, carbs: Int, bolusCalculatorResult: BCR?, bolusId: Long)

    /** Drop any pending bolus (a non-wizard precheck supersedes it). */
    fun clearPending()

    /**
     * Quick-wizard prepare: gate → compute on current state → constraint-cap → park in the slot.
     * Returns the computed [PrepareResult.Preview] (or an [PrepareResult.Error]); the caller renders it
     * and, on the user's OK, calls [confirm] with the preview's `bolusId`.
     *
     * Every prepare parks for its [caller] only (null: the master itself); see [RemoteCaller].
     */
    suspend fun prepareQuickWizard(guid: String, caller: RemoteCaller? = null): PrepareResult

    /**
     * Manual-wizard prepare: recompute the dose on the master's own profile / temp target / COB / IOB from the
     * client's raw wizard [inputs], constraint-cap, and park. Same shape + [confirm] as [prepareQuickWizard],
     * but driven by inputs rather than a synced QuickWizard entry — so the master is authoritative for a
     * client's manual wizard bolus too.
     */
    suspend fun prepareWizard(inputs: WizardInputs, caller: RemoteCaller? = null): PrepareResult

    /**
     * Multi-action prepare (the unified Insulin / Carbs / Treatment path): cap a FIXED bolus/carbs (or keep a
     * record-only as given, uncapped), build the MERGED confirmation lines for the WHOLE batch (bolus + carbs + TT)
     * — the master is the sole author the client renders — park the bundle, and return the [PrepareResult.Preview].
     * [confirm] then delivers + applies the TT in decision-B order (raising TT first, bolus, lowering TT only if
     * accepted). At most one [BatchAction.Bolus] and one [BatchAction.TempTarget].
     */
    suspend fun prepareBatch(actions: List<BatchAction>, caller: RemoteCaller? = null): PrepareResult

    /**
     * Drain the slot, verify [bolusId] matches the parked bolus, and deliver. Idempotent (consume-once): a second
     * confirm finds the slot empty → [ConfirmResult.NoPending], never a second bolus. For a batch the steps run in
     * Decision-B order: target-RAISING TT (unconditional) → bolus/carbs → target-LOWERING TT (only if the bolus passed
     * the synchronous gate) → ProfileSwitch / RunningMode / InsulinActivate. [onError] reports only SYNCHRONOUS failures
     * (the running-mode gate or a record-only persist error); an async pump-delivery failure is surfaced by the
     * executor's URGENT alarm, NOT via [onError]. A pump command dropped from the queue on purpose also reports its
     * comment through [onError], but returns [ConfirmResult.Cancelled] so the caller can tell it apart from a real
     * failure. [asAdvisor] delivers the correction-only advisor bolus (high-BG "eat later" branch) instead of the
     * carb wizard bolus.
     *
     * [onSuccess] runs when the bolus or carbs of the confirmed entry went through the pump (or were recorded, for a
     * record-only entry). That happens after [confirm] has returned, because the delivery is asynchronous. An entry
     * with no bolus and no carbs never calls it: its steps are awaited, so the return value and [onError] already
     * tell the whole story. A dose that was started is followed by [onSuccess] or by [onError].
     *
     * [caller] must be the one the entry was prepared for (null: the master itself); anyone else gets
     * [ConfirmResult.NoPending] and the entry stays for its owner. If the caller's role no longer allows what was
     * prepared, the entry is dropped and [ConfirmResult.NotAllowed] is returned.
     *
     * A dose the pump gives is good only while its [app.aaps.core.interfaces.queue.SmbPause] runs: after that an SMB
     * may have been given that the dose does not include. A later confirm gets [ConfirmResult.NoPending].
     */
    suspend fun confirm(
        bolusId: Long,
        source: Sources,
        onError: (Failure) -> Unit,
        asAdvisor: Boolean = false,
        correctionU: Double = 0.0,
        caller: RemoteCaller? = null,
        onSuccess: () -> Unit = {}
    ): ConfirmResult

    /**
     * The user cancelled the confirmation of [bolusId], prepared on this phone. Drops the parked entry and ends its
     * SMB pause, so the loop can give SMBs again at once.
     */
    fun discard(bolusId: Long)

    /**
     * Correction-only advisor bolus (high BG with carbs imminent) — the canonical `CORRECTION_BOLUS` end
     * state with a `BOLUS_ADVISOR` user entry; the eat reminder is scheduled on delivery success. Shared by
     * the wizard dialog and the quick-wizard advisor branches so the advisor records identically too.
     */
    suspend fun deliverBolusAdvisor(
        insulin: Double,
        mgdlGlucose: Double?,
        bolusCalculatorResult: BCR?,
        notes: String?,
        source: Sources,
        onError: (Failure) -> Unit
    )

    /**
     * Plain correction insulin bolus (e.g. a fixed-amount QuickWizard INSULIN button) — `CORRECTION_BOLUS`
     * with a `BOLUS` user entry. [note] is logged on the user entry; [treatmentNote] (when given) is also
     * stored on the bolus treatment; [timestamp] back/forward-dates it; [onSuccess] runs after a successful
     * submit. When [recordOnly] is true the bolus is persisted directly (no pump command, needs [iCfg]).
     */
    suspend fun deliverInsulin(
        insulin: Double,
        note: String?,
        source: Sources,
        onError: (Failure) -> Unit,
        timestamp: Long? = null,
        treatmentNote: String? = null,
        recordOnly: Boolean = false,
        iCfg: ICfg? = null,
        onSuccess: () -> Unit = {}
    )

    /**
     * Plain instant carbs at "now" (zero insulin, no duration) — `CARBS_CORRECTION` end state with an
     * `Action.CARBS` user entry; [note] is logged on the user entry only (not stored on the treatment).
     * For QuickWizard CARBS buttons and remote carb posts. [carbs] may be negative (COB correction).
     * The caller is responsible for any carbs constraint cap. [onSuccess] runs after a successful queue submit.
     */
    suspend fun deliverCarbs(carbs: Int, note: String?, source: Sources, onError: (Failure) -> Unit, onSuccess: () -> Unit = {})

    /**
     * Build + queue a generic bolus/carbs treatment. [onError] receives the mode-rejection and the async
     * failure; [onSuccess] runs after a successful submit. [eventType] is set on the treatment when given
     * (preserves the dialog's MEAL_BOLUS / CORRECTION_BOLUS / CARBS_CORRECTION classification). When
     * [recordOnly] is true the treatment is persisted directly (no pump command, no mode gate) — the
     * insulin record needs [iCfg]; the user-entry note falls back to the localized "record" marker.
     */
    suspend fun deliver(
        amount: Double,
        carbs: Int,
        carbsTime: Long?,
        carbsDuration: Int,
        bolusCalculatorResult: BCR?,
        notes: String?,
        source: Sources,
        onError: (Failure) -> Unit,
        eventType: TE.Type? = null,
        recordOnly: Boolean = false,
        iCfg: ICfg? = null,
        timestamp: Long? = null,
        onSuccess: () -> Unit = {}
    )

    /**
     * Prime/fill bolus (no carbs), `PRIMING` type so it's excluded from IOB/TDD. [notes] is set on the
     * treatment and logged on the user entry; [onSuccess] runs after a successful queue submit (e.g. the
     * fill dialog's chained profile switch on insulin change).
     */
    suspend fun deliverFillBolus(amount: Double, notes: String?, source: Sources, onError: (Failure) -> Unit, onSuccess: () -> Unit = {})

    /**
     * Extended/delayed carbs (zero insulin) — recorded once with the eCarbs timestamp. [delayMinutes] is the
     * delay from now used in the user entry (0 = no `Minute` value); [onSuccess] runs after a successful queue
     * submit. The single audited eCarbs path for the wizard, quick-wizard and wear.
     */
    suspend fun deliverECarbs(carbs: Int, carbsTime: Long, duration: Int, delayMinutes: Int, notes: String?, source: Sources, onError: (Failure) -> Unit, onSuccess: () -> Unit = {})

    sealed interface PrepareResult {

        /**
         * Computed, constraint-capped, parked. [bolusId] is the confirm id; [insulin]/[carbs] are for the master's
         * own log; [lines] are the master-built color-coded confirmation rows every surface (phone, client, watch)
         * renders verbatim; [advisorApplies] (with [advisorLines]) offers the high-BG "correct now, eat later" choice.
         */
        data class Preview(
            val insulin: Double,
            val carbs: Int,
            val bolusId: Long,
            val lines: List<ConfirmationLine> = emptyList(),
            val advisorApplies: Boolean = false,
            val advisorLines: List<ConfirmationLine> = emptyList(),
            val wizardDetail: EventData.WizardDetail? = null,
        ) : PrepareResult

        /**
         * The prepare is refused, and [message] tells why.
         *
         * [nothingToDeliver] is true when the calculation worked but gives no insulin and no carbs ("No insulin
         * required"). This is a normal result, not a failure. A caller that runs more actions after this one can
         * continue with them. Every other refusal (no pump, no profile, a limit) keeps it false.
         */
        data class Error(val message: String, val nothingToDeliver: Boolean = false) : PrepareResult

        /**
         * The prepare resolved to a no-op: nothing to do after caps/clamps (e.g. negative carbs entered with no COB
         * to remove, a back-dated COB removal, or an empty batch). This is NOT a delivery error — the caller should
         * surface it as the neutral "no action selected" message, never the bolus-error alarm/title.
         */
        data object NoAction : PrepareResult
    }

    /**
     * Why a delivery did not happen, handed to every `onError` callback.
     *
     * [cancelled] separates a command **dropped on purpose** — the command queue was cleared, today only by a
     * settings import — from a real pump failure. Nothing was sent and nothing went wrong on the pump, so the
     * caller must NOT raise the delivery alarm for it. It must still say something: unlike a temp basal, which
     * the loop re-issues on its next cycle, nothing re-sends a bolus.
     *
     * [partial] says that the action was done and kept, but a step after it failed. It must not be shown as "not done".
     *
     * [comment] is ready to show: already localized, and already phrased for the case (the executor picks the
     * cancelled wording itself). Callers display it as-is and use [cancelled] only to choose how loudly.
     */
    data class Failure(val comment: String, val cancelled: Boolean = false, val partial: Boolean = false)

    sealed interface ConfirmResult {

        /** Bolus started (async). Its end is reported through `onSuccess` or `onError` of [confirm]. */
        data object Delivered : ConfirmResult

        /** Slot empty, id mismatch, or prepared for another caller — nothing delivered (idempotent retry / stale confirm). */
        data object NoPending : ConfirmResult

        /** The caller's role does not allow what was prepared (it was lowered after the prepare). Nothing delivered. */
        data object NotAllowed : ConfirmResult

        /**
         * A pump command of the batch was dropped from the command queue on purpose — the queue was cleared,
         * today only by a settings import. Nothing was sent to the pump, and nothing failed on it, so the caller
         * must report this as a plain "cancelled" message and NEVER as the delivery alarm. The dropped command
         * still reports its comment through [confirm]'s `onError`, so the caller is not told it was applied.
         */
        data object Cancelled : ConfirmResult
    }

    /**
     * The manual Bolus Wizard's user inputs, sent client→master for [prepareWizard]. Only these user-entered
     * values travel; the master fills in its own live temp target / COB / IOB. [bg] is the value in the client's
     * BG field (user-overridable); the rest mirror the wizard dialog's toggles + amounts. [profileName] is the
     * dialog's profile selection: null → recompute on the master's CURRENT active profile (kept dynamic — the
     * master is authoritative); a name → that stored profile from the master's profile store (the master resolves
     * it, so a client/watch can relay a profile the master owns).
     */
    data class WizardInputs(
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
        val profileName: String? = null,
        val source: Sources = Sources.WizardDialog
    )
}
