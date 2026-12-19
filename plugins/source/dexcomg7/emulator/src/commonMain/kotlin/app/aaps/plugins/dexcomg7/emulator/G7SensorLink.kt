package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.dexcomg7.emulator.G7EmulatedSensor.Fault
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.BACKFILL
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.CALIBRATE
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.CALIBRATION_STATE
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.GLUCOSE
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.SESSION_INFO
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.read

/** The phone's end of a link: what the sensor sends arrives here. Called with the lock of the sensors held. */
internal interface G7LinkPhone {

    fun onAuthentication(payload: ByteArray)
    fun onExtraData(payload: ByteArray)
    fun onControl(payload: ByteArray)
    fun onBackfill(payload: ByteArray)
}

/**
 * One connection of an emulated sensor, from the sensor's side. The sensor answers at once, in the call that brings the
 * request. Every function is called with the lock of the sensors held.
 */
internal class G7SensorLink(
    private val sensor: G7EmulatedSensor,
    private val clock: G7EmulatorClock,
    private val phone: G7LinkPhone,
) {

    private val login = G7SensorLogin(sensor, phone) { end(STATUS_SLOT_REFUSED) }

    /** The phone turned the notifications of the characteristic on. Without that, nothing sent there arrives. */
    private var controlOn = false
    private var backfillOn = false

    private var lastTrafficMs = clock.elapsedMs()
    private var servedReadingMs: Long? = null

    /** When the backfill was sent, or null before. The sensor closes the link soon after it. */
    private var backfillSentMs: Long? = null

    /** The status Android gives for the end of this link, or null while it is up. */
    var downStatus: Int? = null
        private set

    fun isUp(): Boolean {
        when {
            downStatus != null                                -> Unit
            !sensor.inRange                                   -> end(STATUS_TIMEOUT)
            clock.elapsedMs() - lastTrafficMs >= IDLE_CLOSE_MS -> end(STATUS_CLOSED_BY_SENSOR)
            backfillSentMs?.let { clock.elapsedMs() - it >= CLOSE_AFTER_BACKFILL_MS } == true -> end(STATUS_CLOSED_BY_SENSOR)
        }
        return downStatus == null
    }

    fun end(status: Int) {
        if (downStatus != null) return
        downStatus = status
        sensor.linkEnded(servedReadingMs)
    }

    fun writeAuthentication(payload: ByteArray) {
        traffic()
        login.onAuthentication(payload)
    }

    fun writeExtraData(payload: ByteArray) {
        traffic()
        login.onExtraData(payload)
    }

    fun turnControlOn() {
        traffic()
        controlOn = true
    }

    fun turnBackfillOn() {
        traffic()
        backfillOn = true
    }

    /** The system has made the bond. */
    fun bonded() {
        traffic()
        sensor.bond()
        login.onBonded()
    }

    fun writeControl(payload: ByteArray) {
        traffic()
        // Field logs of the driver's G7BondRepair: with a bond that only the phone still has, the sensor accepts the
        // login and closes the link at the first request.
        if (!login.done || !sensor.bonded) return end(STATUS_CLOSED_BY_SENSOR)
        when (read(payload, at = 0, size = 1)) {
            GLUCOSE           -> {
                servedReadingMs = sensor.lastReading()?.atMs
                answer(EmulatedCgmRequest.READING) { sendControl(G7SensorMessages.glucose(sensor)) }
            }

            CALIBRATE         -> {
                val glucose = read(payload, at = 1, size = 2) ?: return
                val time = read(payload, at = 3, size = 4) ?: return
                val taken = sensor.calibrate(glucose, time)
                answer(EmulatedCgmRequest.CALIBRATION) { sendControl(G7SensorMessages.calibration(taken)) }
            }

            CALIBRATION_STATE -> sendControl(G7SensorMessages.calibrationState(sensor))
            // UNVERIFIED whether the sensor ignores other requests after the backfill too, so it still answers them.
            SESSION_INFO      -> if (backfillSentMs == null && !sensor.ignoresSensorInfo) sendControl(G7SensorMessages.sensorInfo(sensor.kind))

            BACKFILL          -> {
                val from = read(payload, at = 1, size = 4) ?: return
                val to = read(payload, at = 5, size = 4) ?: return
                answer(EmulatedCgmRequest.HISTORY) {
                    sendControl(G7SensorMessages.BACKFILL_STARTS)
                    if (backfillOn) sensor.history(from, to).forEach { phone.onBackfill(G7SensorMessages.backfill(sensor, it)) }
                    backfillSentMs = clock.elapsedMs()
                }
            }
        }
    }

    /** Sends the answer to a [request] the sensor has done, unless a test wants it lost. */
    private fun answer(request: EmulatedCgmRequest, send: () -> Unit) = when (sensor.takeFault(request)) {
        null              -> send()
        Fault.ANSWER_LOST -> Unit
        Fault.LINK_LOST   -> end(STATUS_TIMEOUT)
    }

    private fun sendControl(message: ByteArray) {
        if (controlOn) phone.onControl(message)
    }

    private fun traffic() {
        lastTrafficMs = clock.elapsedMs()
    }

    companion object {

        /**
         * The driver waits 3 s after the last packet of a backfill, so a real sensor must wait longer than that.
         * UNVERIFIED: how long exactly.
         */
        private const val IDLE_CLOSE_MS = 4_000L

        /**
         * Seen on a real G7 15-day sensor on 2026-12-16, three times: it closed the link 3.27 s after its last backfill
         * packet, and a 0x52 request sent 3.1 s after that packet got no answer and did not keep the link open.
         */
        private const val CLOSE_AFTER_BACKFILL_MS = 3_270L

        /** What Android reports for the end of a link. Both seen in field logs of real sensors. */
        private const val STATUS_CLOSED_BY_SENSOR = 19
        private const val STATUS_TIMEOUT = 8

        /** What a Pixel 10a reported when a sensor closed the link after a request for a slot it refuses (2026-12-18). */
        private const val STATUS_SLOT_REFUSED = 257

        const val STATUS_CLOSED_BY_PHONE = 0
    }
}
