package app.aaps.pump.diaconn.service

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.alerts.DiaconnAlertKind
import app.aaps.pump.diaconn.alerts.DiaconnAlerts
import app.aaps.pump.diaconn.di.DiaconnCentral
import app.aaps.pump.diaconn.packet.BatteryWarningReportPacket
import app.aaps.pump.diaconn.packet.BigLogInquirePacket
import app.aaps.pump.diaconn.packet.BigLogInquireResponsePacket
import app.aaps.pump.diaconn.packet.DiaconnG8Packet
import app.aaps.pump.diaconn.packet.DiaconnG8ResponseMessageHashTable
import app.aaps.pump.diaconn.packet.DiaconnG8SettingResponseMessageHashTable
import app.aaps.pump.diaconn.packet.InjectionBlockReportPacket
import app.aaps.pump.diaconn.packet.InsulinLackReportPacket
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Bluetooth link to the Diaconn G8 pump. It sends request packets and passes each answer from the pump to the packet
 * that reads it.
 *
 * It talks through the driver's Bluetooth central (version 2, [BleCentral]): the phone's, or the emulated one of the
 * in-tree emulator. A connection is one [BleLink]: the pump sends on its notify characteristic and is written on its
 * write characteristic, without response, one 20-byte request each ([DiaconnGatt]).
 */
@Suppress("SpellCheckingInspection")
@SingleIn(AppScope::class)
@Inject
class BLECommonService internal constructor(
    private val injector: MetroMemberInjector,
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val diaconnG8ResponseMessageHashTable: DiaconnG8ResponseMessageHashTable,
    private val diaconnG8SettingResponseMessageHashTable: DiaconnG8SettingResponseMessageHashTable,
    private val diaconnG8Pump: DiaconnG8Pump,
    private val diaconnAlerts: DiaconnAlerts,
    @param:DiaconnCentral private val central: BleCentral,
    @param:ApplicationScope private val appScope: CoroutineScope
) {

    private var processedMessage: DiaconnG8Packet? = null
    private val mSendQueue = ArrayList<SentRequest>()

    /** For the link and the connection state: [connect] holds it while it starts a newer link, see [linkEnded]. */
    private val lock = AapsLock()

    /** For [mSendQueue] only. */
    private val sendQueueLock = AapsLock()

    /** The pump of the connection, for the log. */
    private var connectAddress: String? = null

    /** The job that connects and runs the link of now (see [runLink]). */
    @Volatile private var linkJob: Job? = null

    /**
     * One link as [sendMessage] sees it: the requests to write on it, in order (a writer of the link sends them), and its
     * end. Both in one object, so a sender never takes the end of an old link for the new one.
     */
    private class LinkOut {

        val requests = Channel<ByteArray>(Channel.UNLIMITED)

        /** Completed when the link ends: the wait for an answer ends with it. */
        val ended = CompletableDeferred<Unit>()
    }

    /** The link of now, null while no link is up. */
    @Volatile private var writes: LinkOut? = null

    @Volatile var isConnected = false
    @Volatile var isConnecting = false

    private var mSequence: Int = 0

    private fun getMsgSequence(): Int {
        val seq = mSequence % 255
        mSequence++
        if (mSequence == 255) {
            mSequence = 0
        }
        return seq
    }

    fun connect(from: String, address: String?): Boolean = lock.withLock {
        // As the central last saw it. The queue checks the permission before each connect too.
        if (central.adapterState.value == AdapterState.UNAUTHORIZED) {
            rxBus.send(EventShowSnackbar(rh.gs(CoreUiStrings.need_connect_permission), EventShowSnackbar.Type.Error))
            aapsLogger.error(LTag.PUMPBTCOMM, "missing permission: $from")
            return false
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Initializing Bluetooth ")
        if (address == null) {
            aapsLogger.error("unspecified address.")
            return false
        }

        // No bond yet: ask for one. It goes on by itself, and a later connect finds the pump bonding or bonded. (Version 1
        // waited 10 s here, and the queue with it.) Without app bonding, on iOS, the system pairs by itself.
        val device = DeviceId(address)
        val bonding = central.bonding
        if (bonding != null && bondStateNow(bonding, device) == BondState.NONE) {
            appScope.launch { bonding.createBond(device, BOND_TIMEOUT) }
            aapsLogger.debug(LTag.PUMPBTCOMM, "Bond requested, will retry after bonding completes from: $from")
            return false
        }

        aapsLogger.debug(LTag.PUMPBTCOMM, "Trying to create a new connection from: $from")
        connectAddress = address
        isConnected = false
        isConnecting = true

        // One link at a time: a link of before is closed before the new connect. The new job is the link of now before the
        // old one is cancelled, so the end of the old one does not reset the new connection.
        val before = linkJob
        val job = appScope.launch(start = CoroutineStart.LAZY) {
            before?.join()
            runLink(device, from)
        }
        linkJob = job
        writes = null
        before?.cancel()
        job.start()
        return true
    }

    /**
     * Connects to [device], turns on the pump's notifications and runs the link until it ends: what the pump sends goes to
     * [onAnswer], what is written goes out in order. However the link ends - lost, closed or this job cancelled -
     * [linkEnded] follows.
     */
    private suspend fun runLink(device: DeviceId, from: String) {
        val self = currentCoroutineContext()[Job]
        var current: BleLink? = null
        val out = LinkOut()
        val requests = out.requests
        try {
            current = when (val result = central.connect(device)) {
                is BleResult.Ok     -> result.value
                is BleResult.Failed -> {
                    aapsLogger.error(LTag.PUMPBTCOMM, "Connect failed from $from: ${result.failure}")
                    return
                }
            }
            if (!current.services.has(DiaconnGatt.NOTIFY) || !current.services.has(DiaconnGatt.WRITE)) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Not a Diaconn G8: its characteristics are missing")
                return
            }
            if (!linkUp(self, out)) return
            val up = current
            coroutineScope {
                // What comes on an old link once a newer connection has started is not for that connection
                val reader = launch { up.incoming.collect { if (it.characteristic == DiaconnGatt.NOTIFY && linkJob === self) onAnswer(it.data) } }
                val writer = launch {
                    for (request in requests) {
                        delay(WRITE_DELAY)
                        val result = up.write(DiaconnGatt.WRITE, request, WriteType.WITHOUT_RESPONSE)
                        if (result is BleResult.Failed) aapsLogger.error(LTag.PUMPBTCOMM, "Write failed: ${result.failure}")
                    }
                }
                // Notifications, as version 1 turned on: the default would take indications where the pump offers them.
                when (val subscribed = up.subscribe(DiaconnGatt.NOTIFY, Subscription.NOTIFY)) {
                    is BleResult.Ok     -> {
                        delay(NOTIFICATIONS_ON_WAIT)
                        onNotificationsOn(self)
                    }

                    is BleResult.Failed -> {
                        aapsLogger.error(LTag.PUMPBTCOMM, "Notifications not turned on: ${subscribed.failure}")
                        up.close()
                    }
                }
                up.state.first { it != LinkState.Up }
                // What the pump sent before the link ended is still read, as version 1 got the last answer before the
                // "disconnected" callback. The data of a link ends with the link, so this wait is short.
                writer.cancel()
                withTimeoutOrNull(READ_REST_LIMIT) { reader.join() }
                coroutineContext.cancelChildren()
            }
        } finally {
            // First AAPS takes the pump as disconnected, then a request that waits for its answer stops waiting. So the
            // request and what comes after it see the link down: a status read cut by the end of the link must not count
            // as a connection. Before, a request waited its whole time after the link had ended (seen on a real Dana-i
            // with Bluetooth switched off, 2026-12-11; this code waited the same way). No sender holds the lock while it
            // waits, so linkEnded can run here.
            linkEnded(self)
            out.ended.complete(Unit)
            requests.close()
            withContext(NonCancellable) { current?.close() }
        }
    }

    /** The link of [job] is up: what is written from now on goes out on it. False when a newer connection has started. */
    private fun linkUp(job: Job?, out: LinkOut): Boolean = lock.withLock {
        if (linkJob !== job) return false
        writes = out
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
        return true
    }

    /** The pump can send to us on the link of [job]: AAPS takes it as connected. Not for an old link. */
    private fun onNotificationsOn(job: Job?): Unit = lock.withLock {
        if (linkJob !== job) return
        isConnected = true
        isConnecting = false
    }

    /**
     * The link of [job] ended - lost, closed, or a connect that did not come up - and AAPS takes the pump as
     * disconnected. Unless a newer connection has started meanwhile: its state is not this link's to reset. Checked
     * under the lock that [connect] holds while it starts the newer one.
     */
    private fun linkEnded(job: Job?): Unit = lock.withLock {
        if (linkJob !== job) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "An older link ended")
            return
        }
        writes = null
        isConnected = false
        isConnecting = false
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
        aapsLogger.debug(LTag.PUMPBTCOMM, "Device was disconnected $connectAddress")
    }

    /** The bond state now. A device the phone cannot use (no Bluetooth, not an address) counts as not bonded. */
    private fun bondStateNow(bonding: BleBonding, device: DeviceId): BondState =
        try {
            runBlocking { bonding.bondState(device).first() }
        } catch (e: BleException) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Bond state of ${device.value} not known: ${e.failure}")
            BondState.NONE
        }

    fun stopConnecting(): Unit = lock.withLock {
        isConnecting = false
    }

    // No permission check: closing a link of the central needs none.
    fun disconnect(from: String): Unit = lock.withLock {
        aapsLogger.debug(LTag.PUMPBTCOMM, "disconnect from: $from")
        val job = linkJob
        if (job == null || !job.isActive) {
            aapsLogger.error("disconnect is not possible: no link")
            isConnected = false
            return
        }
        // Ends the link, or a connect still running: runLink closes the link, and linkEnded resets the rest. (Version 1
        // waited 2 s here for the Android stack; the central waits for the old link to be down before the next connect.)
        job.cancel()
        isConnected = false
    }

    // An answer or a report from the pump.
    private fun onAnswer(data: ByteArray) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "(answer) onCharacteristicChanged: " + DiaconnG8Packet.toHex(data))
        // An exception here would end the link: it is logged, and the link goes on.
        try {
            // handle the big log answer.
            if (data[1] == 0xb2.toByte()) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "(big log answer) onCharacteristicChanged: " + DiaconnG8Packet.toHex(data))
                // The page request that waits for it. The answer has a number of the pump's own, not the request's (real
                // G8: request 54 got 0x27, request 55 got 0x29), so it cannot be matched by number. It woke nothing: each
                // page waited its whole time, and the history read could not tell a read page from a lost one.
                val request = processedMessage as? BigLogInquirePacket
                // Answered now, also when storing its records takes longer than the request waits (the first record of
                // a new pump took 1.8 s on an emulator).
                request?.setReceived()
                val message = BigLogInquireResponsePacket(injector)
                message.handleMessage(data)

                // reset
                sendQueueLock.withLock { mSendQueue.clear() }
                // The request goes on only now, with the records of the page stored. A history read that ended before
                // them let a check find no temp basal while the pump ran one (scenario test, 2026-12-07).
                request?.wakeSender()
            } else {
                processResponseMessage(data)
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "A pump message could not be read: " + DiaconnG8Packet.toHex(data), e)
        }
    }

    // the rest of packets
    /** Sends [message] to the pump and waits for its answer, at most [waitMillis]. */
    fun sendMessage(message: DiaconnG8Packet, waitMillis: Long) {
        // keep the request before it goes to the pump, to check the last request later.
        processedMessage = message
        val sequence = getMsgSequence()
        aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> " + message.friendlyName + "  Sequence >>" + sequence)
        // request
        val bytes = message.encode(sequence)

        val link = writes
        if (link == null) {
            aapsLogger.debug(LTag.PUMPBTCOMM, ">>>>> IGNORING (NOT CONNECTED) " + message.friendlyName)
            return
        }
        val requests = link.requests

        // The request is in the send queue before it is written: an answer is matched to it there, and one that came
        // before the add was dropped as an unknown message.
        sendQueueLock.withLock {
            if (mSendQueue.size > 10) mSendQueue.clear()
            mSendQueue.add(SentRequest(message, bytes))
        }
        // Written in order after what is queued before, by the writer of the link
        if (requests.trySend(bytes).isFailure) aapsLogger.warn(LTag.PUMPBTCOMM, "The link ended, " + message.friendlyName + " not sent")

        // Waits until the answer is in or the link has ended, at most waitMillis. The answer wakes this request in
        // processResponseMessage. It woke only the answer packet, so each request waited its whole time: 5 s a message, a
        // status read 41 s on a real G8 that answered each one in 0.1 s. This blocks the thread as the wait on the
        // packet's monitor did. That wait was skipped when the answer was marked received before it started, so the
        // sender of a log page could go on before the page's records were stored. This one waits for the wake, which
        // comes after them.
        runBlocking { withTimeoutOrNull(waitMillis) { awaitWhileLinkUp(link) { message.awaitWake() } } }
    }

    /** Waits for [answer], or until [link] ends: no answer comes on a link that has ended. */
    private suspend fun awaitWhileLinkUp(link: LinkOut, answer: suspend () -> Unit) = coroutineScope {
        val answered = launch { answer() }
        select<Unit> {
            answered.onJoin {}
            link.ended.onAwait {}
        }
        answered.cancel()
    }

    // process common packet response
    private fun processResponseMessage(data: ByteArray) {
        isConnected = true
        isConnecting = false

        // answer info
        val receivedCommand = DiaconnG8Packet(injector).getCmd(data)
        val receivedSeq = DiaconnG8Packet(injector).getSeq(data)
        val receivedType = DiaconnG8Packet(injector).getType(data)

        aapsLogger.debug(LTag.PUMPBTCOMM, "receivedSeq :: $receivedSeq")
        aapsLogger.debug(LTag.PUMPBTCOMM, "receivedCommand :: $receivedCommand")

        // must find out if the answer is to an inquiry or to a setting.
        var message: DiaconnG8Packet? = null
        // The request this answers, taken before the answer is handled. The sender goes on as soon as it sees the
        // confirmation code in the answer: when the last sent request was taken after that, it was the confirm. It
        // counted as answered, and a temp basal the pump started was reported as not set (2026-12-15).
        var request: DiaconnG8Packet? = null
        // handled only when the sequence of the request and of the answer are the same.
        // handle a report that the pump sent
        if (receivedType == 3) {
            message = diaconnG8ResponseMessageHashTable.findMessage(receivedCommand)
            // The pump's alarm reports: alerts the user answers (DiaconnAlerts).
            // injection Blocked Report
            if (message is InjectionBlockReportPacket) {
                message.handleMessage(data)
                diaconnG8Pump.bolusBlocked = true
                raiseReport(message, DiaconnAlertKind.INJECTION_BLOCKED, diaconnG8Pump.injectionBlockGrade, diaconnG8Pump.injectionBlockProcess)
                return
            }
            // battery warning report
            if (message is BatteryWarningReportPacket) {
                message.handleMessage(data)
                raiseReport(message, DiaconnAlertKind.BATTERY, diaconnG8Pump.batteryWaningGrade, diaconnG8Pump.batteryWaningProcess)
                return
            }

            // insulin lack warning report
            if (message is InsulinLackReportPacket) {
                message.handleMessage(data)
                raiseReport(message, DiaconnAlertKind.INSULIN_LACK, diaconnG8Pump.insulinWarningGrade, diaconnG8Pump.insulinWarningProcess)
                return
            }

        } else {
            // find the waiting request in the send queue.
            sendQueueLock.withLock {
                val sendQueueSize = mSendQueue.size
                if (sendQueueSize > 0) {
                    for (i in sendQueueSize - 1 downTo 0) {
                        val sendQueueSeq = DiaconnG8Packet(injector).getSeq(mSendQueue[i].bytes)
                        val sendQueueType = DiaconnG8Packet(injector).getType(mSendQueue[i].bytes)
                        if (sendQueueSeq == receivedSeq) {
                            // answer to a setting command
                            if (sendQueueType == 0) {
                                message = diaconnG8SettingResponseMessageHashTable.findMessage(receivedCommand)

                                // answer to an inquiry command
                            } else if (sendQueueType == 1) {
                                message = diaconnG8ResponseMessageHashTable.findMessage(receivedCommand)
                            }
                            // remove it from the queue after it is handled.
                            request = mSendQueue.removeAt(i).message
                            break
                        }
                    }
                }
            }
        }

        message?.let {
            aapsLogger.debug(LTag.PUMPBTCOMM, "<<<<< " + it.friendlyName + " " + DiaconnG8Packet.toHex(data))
            // process received data
            try {
                it.handleMessage(data)
            } catch (e: Exception) {
                // A pump clock at 00:70 threw here on the Bluetooth thread: Android dropped the rest of the answer, with
                // nothing in the AAPS log.
                it.failed = true
                aapsLogger.error(LTag.PUMPBTCOMM, "The answer " + it.friendlyName + " could not be read", e)
            }
            it.setReceived()
            // The answer is another packet than the request that sendMessage waits on: wake the request it answers.
            request?.let { answered ->
                answered.setReceived()
                answered.wakeSender()
            }
        } ?: aapsLogger.error("Unknown message received " + DiaconnG8Packet.toHex(data))
    }

    /**
     * Raises the alert of an alarm [report] with the [grade] and [process] it had. A report that could not be read
     * keeps the values of an older one, so it is raised as the worst it can be: a broken field must not hide an alarm.
     */
    private fun raiseReport(report: DiaconnG8Packet, kind: DiaconnAlertKind, grade: Int, process: Int) =
        if (report.failed) diaconnAlerts.report(kind, DiaconnAlertKind.GRADE_CRITICAL, DiaconnAlertKind.PROCESS_STOP)
        else diaconnAlerts.report(kind, grade, process)

    /** A request that waits for its answer, and its [bytes] as they went to the pump. */
    private class SentRequest(val message: DiaconnG8Packet, val bytes: ByteArray)

    private companion object {

        /**
         * The wait before each request is written, as the version 1 transport had it. Not known whether the pump needs it;
         * kept so the move to version 2 does not change the timing the pump was tested with.
         */
        val WRITE_DELAY = 50.milliseconds

        /**
         * The wait after the notifications are on, before the pump counts as connected, as version 1 had it. Not known
         * whether the pump needs it.
         */
        val NOTIFICATIONS_ON_WAIT = 1600.milliseconds

        /** How long the wait for a bond may take. The connect does not wait for it: the queue connects again. */
        val BOND_TIMEOUT = 60.seconds

        /** How long the end of a link waits for what the pump sent before it ended, see `runLink`. */
        val READ_REST_LIMIT = 1.seconds
    }
}
