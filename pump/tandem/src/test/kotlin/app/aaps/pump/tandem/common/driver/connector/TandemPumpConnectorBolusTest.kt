package app.aaps.pump.tandem.common.driver.connector

import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.tandem.common.defs.BolusType
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.response.ErrorResponse
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse.CurrentBolusStatus
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.kotlin.any
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import java.time.Instant

/**
 * Tests of the bolus in the connector: the permission, the start, the poll of the bolus status, the check of the last
 * bolus when the poll ends, and the stop.
 *
 * The poll waits 500 ms between reads and the check of the last bolus waits 1 s between reads, so each test takes up
 * to about 3 s. Paths that end only after 30 s (no answer for 30 s, bolus not seen running in 30 s, the deadline) are
 * not tested here.
 */
class TandemPumpConnectorBolusTest : TandemPumpConnectorTestBase() {

    /** The answer to BolusPermissionRequest. */
    private var permissionAnswer: Message? = null

    /** The answer to InitiateBolusRequest. */
    private var initiateAnswer: Message? = null

    /** The answers to CurrentBolusStatusRequest, in order. The last one is given again when the others are used. */
    private val bolusStatuses = ArrayDeque<CurrentBolusStatusResponse?>()

    /** The answer to LastBolusStatusV2Request. */
    private var lastBolusAnswer: Message? = null

    /** The answer to CancelBolusRequest. */
    private var cancelAnswer: Message? = null

    @BeforeEach
    fun setUpBolus() {
        permissionAnswer = BolusPermissionResponse(0, BOLUS_ID, 0)
        initiateAnswer = InitiateBolusResponse(0, BOLUS_ID, 0)
        responder = {
            when (it) {
                is BolusPermissionRequest    -> permissionAnswer
                is InitiateBolusRequest      -> initiateAnswer
                is CurrentBolusStatusRequest -> nextBolusStatus()
                is LastBolusStatusV2Request  -> lastBolusAnswer
                is CancelBolusRequest        -> cancelAnswer
                else                         -> null
            }
        }
    }

    // ----- permission and start -----

    @Test
    fun `bolus with no permission answer fails and is not started`() {
        permissionAnswer = null

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
        assertThat(sentOf<InitiateBolusRequest>()).isEmpty()
    }

    @Test
    fun `bolus with a refused permission fails with the reason and is not started`() {
        permissionAnswer = BolusPermissionResponse(1, BOLUS_ID, 1)

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("INVALID_PUMPING_STATE")
        assertThat(sentOf<InitiateBolusRequest>()).isEmpty()
    }

    @Test
    fun `bolus with a refused permission clears the active bolus`() {
        permissionAnswer = BolusPermissionResponse(1, BOLUS_ID, 1)

        connector.sendBolus(bolusInfo(1.0))

        assertThat(pumpStatus.activeBolusData).isNull()
    }

    @Test
    fun `bolus refused at the start fails, clears the bolus state and does not poll`() {
        initiateAnswer = InitiateBolusResponse(1, BOLUS_ID, 2)

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("REVOKED_PRIORITY")
        assertThat(connector.bolusId).isEqualTo(0)
        assertThat(pumpStatus.activeBolusData).isNull()
        assertThat(sentOf<CurrentBolusStatusRequest>()).isEmpty()
    }

    @Test
    fun `bolus is started with the id of the permission and the amount in milliunits`() {
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.DELIVERING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 1500, requested = 1500)

        connector.sendBolus(bolusInfo(1.5))

        val request = sentOf<InitiateBolusRequest>().single()
        assertThat(request.bolusID).isEqualTo(BOLUS_ID)
        assertThat(request.totalVolume).isEqualTo(1500L)
        assertThat(request.bolusTypeBitmask).isEqualTo(BolusDeliveryHistoryLog.BolusType.NOW.mask())
        assertThat(sent.first()).isInstanceOf(BolusPermissionRequest::class.java)
    }

    // ----- normal end -----

    @Test
    fun `delivered bolus gives the amount and the id from the pump`() {
        bolusStatuses.addAll(
            listOf(
                status(CurrentBolusStatus.REQUESTING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)
            )
        )
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 1500, requested = 1500)

        val response = connector.sendBolus(bolusInfo(1.5))

        assertThat(response.isSuccess).isTrue()
        val bolus = response.value!!
        assertThat(bolus.bolusId).isEqualTo(BOLUS_ID.toLong())
        assertThat(bolus.amountImmediateDelivered).isWithin(0.0001).of(1.5)
        assertThat(bolus.fullyDelivered).isTrue()
        assertThat(pumpStatus.tandemLastBolus).isSameInstanceAs(bolus)
        assertThat(pumpStatus.activeBolusData).isNull()
        assertThat(connector.bolusId).isEqualTo(0)
        verify(bolusProgressData).enableStopDelivery(true)
        verify(bolusProgressData).updateProgress(eq(100), any(), isNull())
        assertThat(notificationPosted(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)).isFalse()
    }

    @Test
    fun `bolus stopped on the pump gives the part that was given`() {
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.DELIVERING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 400, requested = 2000)

        val response = connector.sendBolus(bolusInfo(2.0))

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.amountImmediateDelivered).isWithin(0.0001).of(0.4)
        assertThat(response.value!!.fullyDelivered).isFalse()
    }

    @Test
    fun `progress is sent while the pump delivers`() {
        bolusStatuses.addAll(
            listOf(
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)
            )
        )
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 50, requested = 50)

        val response = connector.sendBolus(bolusInfo(0.05))

        assertThat(response.isSuccess).isTrue()
        verify(bolusProgressData, atLeastOnce()).updateProgress(any<PumpInsulin>())
        // the progress is never more than the full amount
        assertThat(connector.activeBolusData!!.amountImmediateDelivered!!).isAtMost(0.05)
    }

    @Test
    fun `SMB is kept as SMB in the active bolus`() {
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.DELIVERING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 300, requested = 300)

        connector.sendBolus(bolusInfo(0.3, BS.Type.SMB))

        assertThat(connector.activeBolusData!!.bolusType).isEqualTo(BolusType.NORMAL_SMB)
        assertThat(connector.activeBolusData!!.amountImmediateRequested).isEqualTo(0.3)
    }

    @Test
    fun `bolus done before a running state was seen is found by the last bolus`() {
        bolusStatuses.add(status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID))
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 100, requested = 100)

        val response = connector.sendBolus(bolusInfo(0.1))

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.bolusId).isEqualTo(BOLUS_ID.toLong())
        // the poll asked the last bolus itself, then the check asked it again
        assertThat(sentOf<LastBolusStatusV2Request>().size).isAtLeast(2)
    }

    @Test
    fun `bolus that still runs when the poll ended is polled again`() {
        bolusStatuses.addAll(
            listOf(
                status(CurrentBolusStatus.REQUESTING),
                status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID),
                // the check after the poll sees the bolus running again
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.DELIVERING),
                status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)
            )
        )
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 500, requested = 500)

        val response = connector.sendBolus(bolusInfo(0.5))

        assertThat(response.isSuccess).isTrue()
        assertThat(sentOf<CurrentBolusStatusRequest>()).hasSize(5)
    }

    // ----- start answer lost -----

    @Test
    fun `bolus whose start answer is lost but that runs on the pump is counted with the amount of the pump`() {
        initiateAnswer = null
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.REQUESTING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 1000, requested = 1000)

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.bolusId).isEqualTo(BOLUS_ID.toLong())
        assertThat(response.value!!.amountImmediateDelivered).isWithin(0.0001).of(1.0)
    }

    @Test
    fun `bolus whose start answer is lost and that the pump does not have is not given`() {
        initiateAnswer = null
        // The pump answers, but its last bolus is an older one. REQUESTING is only given here so that the poll
        // ends at once; with no running state the poll would end only after 30 s.
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.REQUESTING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID - 1, delivered = 1000, requested = 1000)

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isFalse()
        assertThat(response.value).isNull()
        assertThat(pumpStatus.activeBolusData).isNull()
        assertThat(connector.bolusId).isEqualTo(0)
        assertThat(sentOf<LastBolusStatusV2Request>()).hasSize(3)
        assertThat(notificationPosted(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)).isFalse()
    }

    @Test
    fun `bolus whose start answer is lost and the pump stops answering is counted in full and the user is told`() {
        initiateAnswer = null
        // no answer to the check after the poll, and no last bolus
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.REQUESTING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID), null))
        lastBolusAnswer = null

        val response = connector.sendBolus(bolusInfo(1.2))

        assertThat(response.isSuccess).isTrue()
        val bolus = response.value!!
        assertThat(bolus.bolusId).isEqualTo(BOLUS_ID.toLong())
        assertThat(bolus.amountImmediateDelivered).isEqualTo(1.2)
        assertThat(bolus.fullyDelivered).isTrue()
        assertThat(notificationPosted(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)).isTrue()
    }

    // ----- not confirmed -----

    @Test
    fun `started bolus whose last bolus cannot be read is counted in full and the user is told`() {
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.REQUESTING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = ErrorResponse(0, 0)

        val response = connector.sendBolus(bolusInfo(2.5))

        assertThat(response.isSuccess).isTrue()
        val bolus = response.value!!
        assertThat(bolus.amountImmediateRequested).isEqualTo(2.5)
        assertThat(bolus.amountImmediateDelivered).isEqualTo(2.5)
        assertThat(bolus.bolusId).isEqualTo(BOLUS_ID.toLong())
        assertThat(sentOf<LastBolusStatusV2Request>()).hasSize(3)
        assertThat(notificationPosted(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)).isTrue()
        assertThat(pumpStatus.activeBolusData).isNull()
        assertThat(connector.bolusId).isEqualTo(0)
    }

    @Test
    fun `started bolus where the pump shows another last bolus is counted in full, not dropped`() {
        bolusStatuses.addAll(listOf(status(CurrentBolusStatus.REQUESTING), status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)))
        lastBolusAnswer = lastBolus(BOLUS_ID - 1, delivered = 1000, requested = 1000)

        val response = connector.sendBolus(bolusInfo(0.7))

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.amountImmediateDelivered).isEqualTo(0.7)
        assertThat(response.value!!.bolusId).isEqualTo(BOLUS_ID.toLong())
        assertThat(notificationPosted(NotificationId.TANDEM_BOLUS_NOT_CONFIRMED)).isTrue()
    }

    @Test
    fun `an unknown bolus status does not stop the bolus check`() {
        bolusStatuses.addAll(
            listOf(
                CurrentBolusStatusResponse(7, BOLUS_ID, 0, 1000, 0, 0),
                status(CurrentBolusStatus.REQUESTING),
                status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID)
            )
        )
        lastBolusAnswer = lastBolus(BOLUS_ID, delivered = 1000, requested = 1000)

        val response = connector.sendBolus(bolusInfo(1.0))

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.bolusId).isEqualTo(BOLUS_ID.toLong())
    }

    // ----- progress event -----

    @Test
    fun `progress is never shown above the full amount`() {
        connector.activeBolusData = BolusData(amountImmediateRequested = 2.0)

        connector.sendBolusEvent(TandemPumpConnector.TandemBolusEvent.Delivering, amountBolus = 5.0, fullAmount = 2.0)

        assertThat(connector.activeBolusData!!.amountImmediateDelivered).isEqualTo(2.0)
        assertThat(pumpStatus.activeBolusData).isSameInstanceAs(connector.activeBolusData)
    }

    @Test
    fun `delivery done clears the active bolus and shows 100 percent`() {
        pumpStatus.activeBolusData = BolusData()

        connector.sendBolusEvent(TandemPumpConnector.TandemBolusEvent.DeliveryDone)

        assertThat(pumpStatus.activeBolusData).isNull()
        verify(bolusProgressData).updateProgress(eq(100), any(), isNull())
    }

    // ----- last bolus -----

    @Test
    fun `last bolus is read and converted`() {
        lastBolusAnswer = lastBolus(321, delivered = 2000, requested = 2500)

        val response = connector.getBolus()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.value!!.bolusId).isEqualTo(321L)
        assertThat(response.value!!.amountImmediateDelivered).isWithin(0.0001).of(2.0)
        assertThat(response.value!!.amountImmediateRequested).isWithin(0.0001).of(2.5)
        assertThat(response.value!!.fullyDelivered).isFalse()
    }

    @Test
    fun `last bolus with no answer or an error fails`() {
        lastBolusAnswer = null
        assertThat(connector.getBolus().isSuccess).isFalse()

        lastBolusAnswer = ErrorResponse(0, 1)
        val response: DataCommandResponse<BolusData?> = connector.getBolus()
        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("CRC_MISMATCH")
    }

    // ----- stop -----

    @Test
    fun `stop sends the id of the running bolus and clears it`() {
        connector.bolusId = 77
        cancelAnswer = CancelBolusResponse(0, 77, 0)

        val response = connector.cancelBolus(null)

        assertThat(sentOf<CancelBolusRequest>().single().bolusId).isEqualTo(77)
        assertThat(sentOf<CurrentBolusStatusRequest>()).isEmpty()
        assertThat(response.isSuccess).isTrue()
        assertThat(connector.bolusId).isEqualTo(0)
    }

    @Test
    fun `stop with no known id asks the pump for the running bolus and stops that one`() {
        bolusStatuses.add(CurrentBolusStatusResponse(CurrentBolusStatus.DELIVERING.id, 55, 0, 1000, 0, 0))
        cancelAnswer = CancelBolusResponse(0, 55, 0)

        val response = connector.cancelBolus(null)

        assertThat(sentOf<CancelBolusRequest>().single().bolusId).isEqualTo(55)
        assertThat(response.isSuccess).isTrue()
    }

    @Test
    fun `stop with no known id and no running bolus sends no stop`() {
        bolusStatuses.add(status(CurrentBolusStatus.ALREADY_DELIVERED_OR_INVALID))

        val response = connector.cancelBolus(null)

        assertThat(response.isSuccess).isFalse()
        assertThat(sentOf<CancelBolusRequest>()).isEmpty()
    }

    @Test
    fun `stop with no known id and no answer sends no stop`() {
        bolusStatuses.add(null)

        val response = connector.cancelBolus(null)

        assertThat(response.isSuccess).isFalse()
        assertThat(sentOf<CancelBolusRequest>()).isEmpty()
    }

    @Test
    fun `stop with no answer fails and clears the id`() {
        connector.bolusId = 77
        cancelAnswer = null

        val response = connector.cancelBolus(null)

        assertThat(response.isSuccess).isFalse()
        assertThat(connector.bolusId).isEqualTo(0)
    }

    @Test
    fun `stop refused by the pump fails`() {
        connector.bolusId = 77
        cancelAnswer = CancelBolusResponse(1, 77, 2)

        val response = connector.cancelBolus(null)

        assertThat(response.isSuccess).isFalse()
        assertThat(response.errorDescription).contains("1")
    }

    // ----- helpers -----

    private fun nextBolusStatus(): CurrentBolusStatusResponse? =
        if (bolusStatuses.size > 1) bolusStatuses.removeFirst() else bolusStatuses.firstOrNull()

    private fun status(status: CurrentBolusStatus): CurrentBolusStatusResponse =
        CurrentBolusStatusResponse(status.id, BOLUS_ID, pumpSeconds(Instant.now()), 1000, 0, 0)

    private fun lastBolus(id: Int, delivered: Long, requested: Long): LastBolusStatusV2Response =
        LastBolusStatusV2Response(
            0, id, pumpSeconds(Instant.now()), delivered, 3, 0, BolusDeliveryHistoryLog.BolusType.NOW.mask(), 0,
            requested
        )

    private fun bolusInfo(insulin: Double, type: BS.Type = BS.Type.NORMAL) = DetailedBolusInfo().also {
        it.insulin = insulin
        it.bolusType = type
    }

    private fun notificationPosted(id: NotificationId): Boolean =
        mockingDetails(notificationManager).invocations.any { invocation -> invocation.arguments.contains(id) }

    companion object {

        /** Above 32767, to show that the 16-bit id of the pump is kept as it is. */
        private const val BOLUS_ID = 40123
    }
}
