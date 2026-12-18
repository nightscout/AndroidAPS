package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile

/**
 * What the alerts need to know of the pod. The driver makes it from its pod state after each answer of the pod, and
 * in `onStart` from the stored pod state.
 */
data class PodAlertState(
    /** The pod's unique id, or null when there is no pod. The stored start times belong to this pod. */
    val podId: Long?,
    /** False while a pod change runs: the pod uses some slots for other things then. */
    val activationComplete: Boolean,
    /** The pod's fault, or null (or [AlarmType.NONE]) when there is none. */
    val fault: AlarmType?,
    /** The PDM-style reference of the fault ("Ref: ..."), shown for support calls. */
    val faultRef: String?,
    /** The alert slots the pod reports as active. */
    val activeSlots: Set<AlertType>,
    /** The delivery status the pod reports is SUSPENDED. Not the driver's own flag. */
    val suspended: Boolean,
    /** A profile write, a time change or a pod change runs now: a suspend is a step of it. */
    val deliveryChangeRunning: Boolean,
    /**
     * A deactivation waits in the queue or runs: the pod goes out, so what it reports now is no news. No new alert
     * rings; one that already rang stays until the pod is gone.
     */
    val deactivating: Boolean
)

/**
 * How the Omnipod Dash and Omnipod 5 drivers tell the user what the pod reports, through [Alerts]
 * (`_docs/PUMP_DESIGN.md`, section 2; the rules for the pods are in section 4).
 *
 * Every alert is an [AlertLifetime.CONDITION]: the pod holds a fault until it is deactivated and a slot until it is
 * silenced, and reports both in each status ([update]). The driver's own three ([deliveryNotConfirmed],
 * [timeDifference], [certificateMissing]) last until the driver knows that they are over.
 *
 * When an alert started is kept in [DashStringNonPreferenceKey.AlertsRaisedAt], with the pod's id, so the same
 * occurrence is raised again after an app restart and a silence the user gave still holds (A4).
 */
@SingleIn(AppScope::class)
@Inject
class OmnipodAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    /** One lock for the whole object, as its monitor was for `@Synchronized` and `synchronized(this)`. */
    private val lock = AapsLock()

    /** The pod of the last [update]. The driver's own alerts are stored under it. */
    @Volatile private var podId: Long? = null

    /** The pod whose fault was found during its deactivation and given to the driver to announce. Once per pod. */
    private var faultAnnouncedFor: Long? = null

    /**
     * Raises what the pod reports in [state] and resolves what it no longer reports. A fault has the title and text of
     * [faultTexts], in the words of the user's own device. [silence] silences the given
     * slots on the pod through the command queue, and returns whether the pod took it. It is the action of each slot's
     * alert. Its alert is resolved by the next [update] that no longer shows the slot, not by the action.
     *
     * Returns the fault the driver must write as an announcement itself: a fault first found while
     * [PodAlertState.deactivating]. It does not ring then, so the alert core does not record it. Once per pod; else null.
     */
    fun update(state: PodAlertState, faultTexts: PodFaultTexts, silence: suspend (Set<AlertType>) -> Boolean): AlarmType? {
        lock.withLock {
            if (state.podId == null) {
                podRemoved()
                return null
            }
            podId = state.podId
            val wanted = podAlerts(state)
            var unannouncedFault: AlarmType? = null
            OmnipodAlertKind.entries.filter { it.fromPod }.forEach { kind ->
                val slots = wanted[kind]
                when {
                    slots == null                              -> end(kind)

                    state.deactivating && active(kind) == null ->
                        if (kind.isFault() && faultAnnouncedFor != state.podId) {
                            faultAnnouncedFor = state.podId
                            unannouncedFault = state.fault
                        }

                    kind.isFault()                             -> {
                        // UNKNOWN has no PDM category: it is a pod error
                        val category = state.fault?.pdmFaultCategory ?: PdmFaultCategory.POD_ERROR
                        raise(kind, title = faultTexts.title(category), text = faultTexts.text(category, state.faultRef), action = null)
                    }

                    else                                       -> raise(kind, text = null, action = silenceAction(slots, silence))
                }
            }
            if (unannouncedFault != null) aapsLogger.debug(LTag.PUMP, "Pod fault found during deactivation, not raised: $unannouncedFault")
            return unannouncedFault
        }
    }

    /**
     * The result of a dose command is not known, or is known again. [text] says which command, with its amount. While
     * [active], the alert stays; the driver ends it when a status read settled the command.
     */
    fun deliveryNotConfirmed(active: Boolean, text: TextRef? = null) {
        lock.withLock {
            if (active) raise(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED, text, action = null)
            else end(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
        }
    }

    /**
     * The pod time is wrong and AAPS could not set it, or it is right again. The text says that the loop waits for the
     * time update, as the loop is not allowed to run until then.
     */
    fun timeDifference(active: Boolean) {
        lock.withLock {
            if (active) raise(OmnipodAlertKind.TIME_DIFFERENCE, OmnipodCommonStrings.omnipod_common_automatic_time_update_failed, action = null)
            else end(OmnipodAlertKind.TIME_DIFFERENCE)
        }
    }

    /** This phone has no certificate of the pod in use, or it has one again. [text] says which one, and what to do. */
    fun certificateMissing(active: Boolean, text: TextRef? = null) {
        lock.withLock {
            if (active) raise(OmnipodAlertKind.CERTIFICATE_MISSING, text, action = null)
            else end(OmnipodAlertKind.CERTIFICATE_MISSING)
        }
    }

    /**
     * Whether a status read is needed to judge a stop of the pod: the pod reported [podSuspended], but "delivery
     * suspended" is not raised. A failed profile write, time change or resume can leave the pod stopped. The driver's
     * status read in that command came while the command still ran, and then a stop is a step of the change, not an
     * alert. Without one more read after the command, the alert would wait for the next read of the loop.
     */
    fun suspendedNotRaised(podSuspended: Boolean): Boolean = lock.withLock { podSuspended && active(OmnipodAlertKind.DELIVERY_SUSPENDED) == null }

    /** The driver stops: none of its alerts is left. They come back with the stored pod state at the next start. */
    fun resolveAll() = lock.withLock { alerts.resolveAll(OmnipodAlertKind.SOURCE) }

    /** The pod was deactivated or discarded: nothing of it is left. */
    fun podRemoved() {
        lock.withLock {
            if (alerts.active.value.any { it.source == OmnipodAlertKind.SOURCE }) aapsLogger.debug(LTag.PUMP, "Pod removed: its alerts are resolved")
            alerts.resolveAll(OmnipodAlertKind.SOURCE)
            preferences.put(DashStringNonPreferenceKey.AlertsRaisedAt, "")
            podId = null
            faultAnnouncedFor = null
        }
    }

    /** The kinds the pod's state asks for, with the slots behind each. A fault has none. */
    private fun podAlerts(state: PodAlertState): Map<OmnipodAlertKind, Set<AlertType>> {
        val wanted = mutableMapOf<OmnipodAlertKind, Set<AlertType>>()
        val faultKind = state.fault?.let { OmnipodAlertKind.of(it) }
        if (faultKind != null) {
            // The pod has stopped for good and alarms until it is deactivated: what else it reports does not matter
            wanted[faultKind] = emptySet()
            return wanted
        }
        // During a pod change the pod uses the EXPIRATION slot as the timer to finish the setup, and a suspend is a
        // step of the change
        if (!state.activationComplete) return wanted
        state.activeSlots.forEach { slot ->
            val kind = OmnipodAlertKind.of(slot)
            wanted[kind] = (wanted[kind] ?: emptySet()) + slot
        }
        // While a change of the delivery runs, a stop is a step of it and does not ring. A stop that rang before the
        // change stays: it ends when the pod delivers again, not when a try to start it begins. Else a write that
        // fails again would raise it as a new alert, without the silence the user gave.
        val stopCounts = !state.deliveryChangeRunning || active(OmnipodAlertKind.DELIVERY_SUSPENDED) != null
        if (state.suspended && stopCounts && OmnipodAlertKind.DELIVERY_SUSPENDED !in wanted)
            wanted[OmnipodAlertKind.DELIVERY_SUSPENDED] = emptySet()
        return wanted
    }

    private fun OmnipodAlertKind.isFault(): Boolean =
        this == OmnipodAlertKind.OCCLUSION || this == OmnipodAlertKind.EMPTY_RESERVOIR || this == OmnipodAlertKind.POD_EXPIRED ||
            this == OmnipodAlertKind.POD_SHUT_OFF || this == OmnipodAlertKind.POD_ERROR

    /** Silences [slots] on the pod. None for an alert that no slot is behind. */
    private fun silenceAction(slots: Set<AlertType>, silence: suspend (Set<AlertType>) -> Boolean): AlertAction? =
        // UNKNOWN is 0xff on the wire, which names every slot: never send it
        (slots - AlertType.UNKNOWN).takeIf { it.isNotEmpty() }?.let { known ->
            AlertAction(OmnipodCommonStrings.omnipod_common_alert_action_silence) { silence(known) }
        }

    private fun raise(kind: OmnipodAlertKind, text: TextRef?, action: AlertAction?, title: TextRef = kind.title) {
        val active = active(kind)
        if (active == null) aapsLogger.debug(LTag.PUMP, "Pod alert: ${kind.name}")
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = kind.severity,
                title = title,
                text = text,
                raisedAt = active?.raisedAt ?: raisedAt(kind),
                action = action,
                lifetime = AlertLifetime.CONDITION
            )
        )
    }

    private fun end(kind: OmnipodAlertKind) {
        if (active(kind) != null) {
            aapsLogger.debug(LTag.PUMP, "Pod alert ended: ${kind.name}")
            alerts.resolve(OmnipodAlertKind.SOURCE, kind.key)
        }
        storeRaisedAt(kind, null)
    }

    private fun active(kind: OmnipodAlertKind): Alert? =
        alerts.active.value.firstOrNull { it.source == OmnipodAlertKind.SOURCE && it.key == kind.key }

    /** The stored start of this occurrence, else now, which is then stored. */
    private fun raisedAt(kind: OmnipodAlertKind): Long {
        storedRaisedAt()[kind.key]?.let { return it }
        return dateUtil.now().also { storeRaisedAt(kind, it) }
    }

    /**
     * The stored start times of this pod's alerts. Written as `podId|key=time,key=time`: the times of another pod (the
     * pod changed while the app did not run) are not used.
     */
    private fun storedRaisedAt(): Map<String, Long> {
        val stored = preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)
        val pod = stored.substringBefore('|', missingDelimiterValue = "")
        if (pod.isEmpty() || pod != podId?.toString()) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun storeRaisedAt(kind: OmnipodAlertKind, raisedAt: Long?) {
        val pod = podId ?: return
        val current = storedRaisedAt()
        if (raisedAt == null && kind.key !in current) return
        val updated = if (raisedAt == null) current - kind.key else current + (kind.key to raisedAt)
        preferences.put(
            DashStringNonPreferenceKey.AlertsRaisedAt,
            if (updated.isEmpty()) "" else "$pod|" + updated.entries.joinToString(",") { "${it.key}=${it.value}" }
        )
    }
}
