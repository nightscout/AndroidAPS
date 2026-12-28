package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import kotlinx.datetime.Month
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * [O5PodStateManager.updateFromActivationTimeResponse]/[O5PodStateManager
 * .updateFromTriggeredAlertsResponse] - status pages 5/1's update methods, fetched
 * on-demand by [app.aaps.pump.omnipod.omnipod5.O5PumpPlugin] (see its
 * `fetchActivationTimeIfNeeded`/`fetchTriggeredAlertsIfNeeded`).
 */
class InMemoryO5PodStateManagerTest {

    @Test
    fun `a matching response saves acceptance before a stop changes the sequence`() {
        val state = InMemoryO5PodStateManager()
        val response = DefaultStatusResponse(hexToBytes("1D1800A02800000463E8"))
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.BOLUS,
            requestedUnits = 3.0, startedAt = 1000L,
            sequenceNumber = response.sequenceNumberOfLastProgrammingCommand
        )
        state.updateFromDefaultStatusResponse(response)
        assertTrue(state.pendingDoseCommand!!.confirmedByStatus)
        state.pendingDoseCommand = state.pendingDoseCommand!!.copy(bolusCancelRequested = true, bolusCancelSequenceNumbers = listOf(6))
        state.updateFromDefaultStatusResponse(DefaultStatusResponse(hexToBytes("1D1800A03000000463E8")))
        assertTrue(state.pendingDoseCommand!!.confirmedByStatus)
    }

    @Test
    fun `a stop response cannot prove acceptance of an unknown bolus`() {
        val state = InMemoryO5PodStateManager()
        state.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.BOLUS, requestedUnits = 3.0,
            startedAt = 1000L, sequenceNumber = 5,
            bolusCancelRequested = true, bolusCancelSequenceNumbers = listOf(6)
        )
        state.updateFromDefaultStatusResponse(DefaultStatusResponse(hexToBytes("1D1800A03000000463E8")))
        assertFalse(state.pendingDoseCommand!!.confirmedByStatus)
    }

    @Test
    fun `above 50 reservoir response does not replace a measured value`() {
        val measured = DefaultStatusResponse(hexToBytes("1D1800A02800000463E8"))
        val above50 = DefaultStatusResponse(hexToBytes("1D1800A02800000463FF"))
        val state = InMemoryO5PodStateManager()

        state.updateFromDefaultStatusResponse(above50)
        assertNull(state.reservoirPulsesRemaining)

        state.updateFromDefaultStatusResponse(measured)
        assertEquals(1000.toShort(), state.reservoirPulsesRemaining)

        state.updateFromDefaultStatusResponse(above50)
        assertEquals(1000.toShort(), state.reservoirPulsesRemaining)

        state.updateFromAlarmStatusResponse(AlarmStatusResponse(hexToBytes("021602080100000501BD00000003FF01950000000000670A")))
        assertEquals(1000.toShort(), state.reservoirPulsesRemaining)
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    @Test
    fun `updateFromActivationTimeResponse sets podActivatedAt and reuses alarmType-alarmTime`() {
        val bytes = byteArrayOf(
            0x02, 0x11, 0x05,
            0x14,
            0x00, 0x7D,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x07,
            0x0F,
            0x1A,
            0x09,
            0x1E
        )
        val state = InMemoryO5PodStateManager()

        state.updateFromActivationTimeResponse(PodInfoActivationTimeResponse(bytes))

        assertEquals(AlarmType.ALARM_OCCLUDED, state.alarmType)
        assertEquals(125.toShort(), state.alarmTime)
        val activatedAt = requireNotNull(state.podActivatedAt)
        val local = Instant.fromEpochMilliseconds(activatedAt).toLocalDateTime(SystemTimeZone.current())
        assertEquals(2026, local.year)
        assertEquals(Month.JULY, local.month)
        assertEquals(15, local.day)
        assertEquals(9, local.hour)
        assertEquals(30, local.minute)
    }

    @Test
    fun `updateFromTriggeredAlertsResponse keeps only non-zero slots`() {
        val bytes = byteArrayOf(
            0x02, 0x13, 0x01,
            0x00, 0x00,
            0x00, 0x00,
            0x00, 0x0A,
            0x00, 0x00,
            0x00, 0x00,
            0x00, 0x78,
            0x00, 0x00,
            0x00, 0x00,
            0x01, 0x2C
        )
        val state = InMemoryO5PodStateManager()

        state.updateFromTriggeredAlertsResponse(PodInfoTriggeredAlertsResponse(bytes))

        val triggered = requireNotNull(state.triggeredAlertTimes)
        assertEquals(mapOf(
                AlertType.MULTI_COMMAND to 10.toShort(),
                AlertType.LOW_RESERVOIR to 120.toShort(),
                AlertType.EXPIRATION to 300.toShort()
            ), triggered)
    }

    @Test
    fun `sameTimeZone is true while the pod time zone is unknown`() {
        val state = InMemoryO5PodStateManager()

        assertNull(state.timeZoneOffset)
        assertTrue(state.sameTimeZone)
    }
}
