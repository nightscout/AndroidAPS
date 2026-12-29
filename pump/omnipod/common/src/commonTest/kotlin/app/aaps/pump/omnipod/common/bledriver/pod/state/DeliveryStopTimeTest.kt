package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** When a pod with a fault stopped, from its own answer. The answers are those of real pods, or changed in one field. */
class DeliveryStopTimeTest {

    /** A real Omnipod 5 pod that ran empty at minute 4756, out of reach of the phone. It was read at minute 4800. */
    private val emptyPod = "0216020d0000000e079a181294000012c0040009000194c1"

    private fun answer(hex: String) = AlarmStatusResponse(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())

    private fun emptyPodWith(alarmType: String = "18", faultMinute: String = "1294", minute: String = "12c0") =
        answer(emptyPod.replaceRange(20, 22, alarmType).replaceRange(22, 26, faultMinute).replaceRange(30, 34, minute))

    @Test
    fun `the pod stopped at its fault minute and not when AAPS saw the fault`() {
        // 44 minutes on the pod clock. The real time can be 43 to 45 minutes, and the latest one counts.
        assertEquals(NOW - 43 * MINUTE, answer(emptyPod).deliveryStoppedAt(NOW - 54 * MINUTE, NOW))
    }

    @Test
    fun `the pod did not stop before its last answer without a fault`() {
        assertEquals(NOW - 10 * MINUTE, answer(emptyPod).deliveryStoppedAt(NOW - 10 * MINUTE, NOW))
    }

    @Test
    fun `without a time of the last answer the fault minute alone counts`() {
        assertEquals(NOW - 43 * MINUTE, answer(emptyPod).deliveryStoppedAt(null, NOW))
    }

    @Test
    fun `a fault in this minute or the minute before stops the pod now`() {
        assertEquals(NOW, emptyPodWith(minute = "1294").deliveryStoppedAt(NOW - 5 * MINUTE, NOW))
        assertEquals(NOW, emptyPodWith(minute = "1295").deliveryStoppedAt(NOW - 5 * MINUTE, NOW))
    }

    @Test
    fun `a phone clock that was set back gives no time in the future`() {
        assertEquals(NOW, answer(emptyPod).deliveryStoppedAt(NOW + 60 * MINUTE, NOW))
    }

    @Test
    fun `without a usable fault minute the time is not known`() {
        assertNull(emptyPodWith(faultMinute = "0000").deliveryStoppedAt(null, NOW))
        assertNull(emptyPodWith(faultMinute = "ffff").deliveryStoppedAt(null, NOW))
        // The fault is later than the minute the pod is in.
        assertNull(emptyPodWith(faultMinute = "12c1").deliveryStoppedAt(null, NOW))
    }

    @Test
    fun `a pod without a fault did not stop`() {
        assertNull(emptyPodWith(alarmType = "00").deliveryStoppedAt(null, NOW))
    }

    private companion object {

        const val MINUTE = 60_000L
        const val NOW = 1_700_000_000_000L
    }
}
