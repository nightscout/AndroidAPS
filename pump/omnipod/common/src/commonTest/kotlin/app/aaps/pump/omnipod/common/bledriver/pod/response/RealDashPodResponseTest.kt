package app.aaps.pump.omnipod.common.bledriver.pod.response

import app.aaps.pump.omnipod.common.bledriver.comm.session.ResponseUtil
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.NakErrorType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The answers of one real Omnipod Dash pod, parsed the way the driver parses them.
 *
 * The pod: firmware 4.10.0, Bluetooth firmware 1.4.0, product id 4. It was filled with water and not worn. The answers
 * were taken from the AAPS log on 2026-12-08 (`Session.parseResponse` logs each answer after it is decrypted), with a
 * Galaxy Z Flip5 on Android 17. The two answers of the test beep are from 2026-12-09, the two
 * around 50 U in the reservoir from 2026-12-10, the answers with an active alert from 2026-12-11, the third day of
 * the same pod, and the two answers of its last hour from 2026-12-12: the pod stopped by itself at 80 hours.
 *
 * The three answers around a NAK are from a second pod with the same firmware (4.10.0, Bluetooth firmware 1.4.0). They
 * were taken from the AAPS log of a second tester on 2026-12-17, the fourth day of that pod.
 *
 * Each string is the whole decrypted answer: the pod id (4 bytes), the sequence number and the length (2 bytes), the
 * body, and a CRC (2 bytes). The driver gives the body to `ResponseUtil.parseResponse`, and so does this test.
 */
class RealDashPodResponseTest {

    private class Answer(hex: String) {

        private val bytes = hex.hexToByteArray()
        private val sequenceAndLength = ((bytes[4].toInt() and 0xff) shl 8) or (bytes[5].toInt() and 0xff)

        /** The 4 bit number of the answer. A pod answers with the number of the command plus one. */
        val sequence = (sequenceAndLength shr 10) and 0x0f
        val length = sequenceAndLength and 0x3ff
        val body: ByteArray = bytes.copyOfRange(HEADER_SIZE, bytes.size - CRC_SIZE)
    }

    private fun status(hex: String): DefaultStatusResponse {
        val answer = Answer(hex)
        assertEquals(answer.body.size, answer.length)
        return ResponseUtil.parseResponse(answer.body) as DefaultStatusResponse
    }

    private fun DefaultStatusResponse.shows(
        delivery: DeliveryStatus,
        pod: PodStatus,
        totalPulses: Int,
        lastProgrammingSequence: Int,
        bolusPulsesRemaining: Int,
        minutes: Int,
        reservoirPulses: Int = RESERVOIR_ABOVE_50_UNITS,
        alerts: Set<AlertType> = emptySet()
    ) {
        assertEquals(delivery, deliveryStatus)
        assertEquals(pod, podStatus)
        assertEquals(totalPulses, totalPulsesDelivered.toInt())
        assertEquals(lastProgrammingSequence, sequenceNumberOfLastProgrammingCommand.toInt())
        assertEquals(bolusPulsesRemaining, this.bolusPulsesRemaining.toInt())
        assertEquals(minutes, minutesSinceActivation.toInt())
        assertEquals(alerts, activeAlerts)
        assertEquals(reservoirPulses, reservoirPulsesRemaining.toInt())
    }

    // ---- Activation ----------------------------------------------------------------------------------------------

    @Test
    fun `the version answer of a new pod`() {
        // The answer to "get version" (ffffffff00060704ffffffff82b2). The pod has no id yet, so the pod id is ffffffff.
        val answer = Answer("ffffffff04170115040a000104000402085a04420022097500ffffffff0295")

        assertEquals(1, answer.sequence)
        assertEquals(answer.body.size, answer.length)
        val response = ResponseUtil.parseResponse(answer.body) as VersionResponse
        assertEquals(21, response.messageLength.toInt())
        assertEquals(4, response.firmwareVersionMajor.toInt())
        assertEquals(10, response.firmwareVersionMinor.toInt())
        assertEquals(0, response.firmwareVersionInterim.toInt())
        assertEquals(1, response.bleVersionMajor.toInt())
        assertEquals(4, response.bleVersionMinor.toInt())
        assertEquals(0, response.bleVersionInterim.toInt())
        assertEquals(4, response.productId.toInt())
        assertEquals(PodStatus.FILLED, response.podStatus)
        assertEquals(140117058L, response.lotNumber)
        assertEquals(2230645L, response.podSequenceNumber)
        assertEquals(0xffffffffL, response.uniqueIdReceivedInCommand)
    }

    @Test
    fun `the answer to the pod id`() {
        // The answer to "set unique id" with the id 00001091. It also comes with the pod id ffffffff.
        val answer = Answer("ffffffff0c1d011b13881008340a50040a000104000403085a0442002209750000109102a8")

        assertEquals(3, answer.sequence)
        assertEquals(answer.body.size, answer.length)
        val response = ResponseUtil.parseResponse(answer.body) as SetUniqueIdResponse
        assertEquals(27, response.messageLength.toInt())
        assertEquals(5000, response.pulseVolumeInTenThousandthMicroLiter.toInt())
        assertEquals(16, response.pumpRate.toInt())
        assertEquals(8, response.primePumpRate.toInt())
        assertEquals(52, response.numberOfEngagingClutchDrivePulses.toInt())
        assertEquals(10, response.numberOfPrimePulses.toInt())
        assertEquals(80, response.podExpirationTimeInHours.toInt())
        assertEquals(4, response.firmwareVersionMajor.toInt())
        assertEquals(10, response.firmwareVersionMinor.toInt())
        assertEquals(1, response.bleVersionMajor.toInt())
        assertEquals(4, response.bleVersionMinor.toInt())
        assertEquals(4, response.productId.toInt())
        assertEquals(PodStatus.UID_SET, response.podStatus)
        assertEquals(140117058L, response.lotNumber)
        assertEquals(2230645L, response.podSequenceNumber)
        assertEquals(0x1091L, response.uniqueIdReceivedInCommand)
    }

    @Test
    fun `the status after the first alert setting and before priming`() {
        // The answer to "program alerts" with the sequence number 4.
        status("00001091140a1d0300002000000003ff813d").shows(
            delivery = DeliveryStatus.SUSPENDED,
            pod = PodStatus.UID_SET,
            totalPulses = 0,
            lastProgrammingSequence = 4,
            bolusPulsesRemaining = 0,
            minutes = 0
        )
    }

    @Test
    fun `the status at the start of priming`() {
        // The answer to the priming bolus of 52 pulses (2.60 U), sequence number 8.
        status("00001091240a1d4400004034000003ff0126").shows(
            delivery = DeliveryStatus.PRIMING,
            pod = PodStatus.ENGAGING_CLUTCH_DRIVE,
            totalPulses = 0,
            lastProgrammingSequence = 8,
            bolusPulsesRemaining = 52,
            minutes = 0
        )
    }

    @Test
    fun `the status after priming counts 46 pulses of the 52`() {
        // The answer to "get status", 52 s after the priming bolus. The pod was asked for 52 pulses and counts 46.
        status("000010912c0a1d0500174000000007ff81b5").shows(
            delivery = DeliveryStatus.SUSPENDED,
            pod = PodStatus.CLUTCH_DRIVE_ENGAGED,
            totalPulses = 46,
            lastProgrammingSequence = 8,
            bolusPulsesRemaining = 0,
            minutes = 1
        )
    }

    @Test
    fun `the status after the first basal program`() {
        // The answer to "program basal", sequence number 12.
        status("00001091340a1d1600176000000007ff03ae").shows(
            delivery = DeliveryStatus.BASAL_ACTIVE,
            pod = PodStatus.BASAL_PROGRAM_SET,
            totalPulses = 46,
            lastProgrammingSequence = 12,
            bolusPulsesRemaining = 0,
            minutes = 1
        )
    }

    @Test
    fun `the status at the start of the cannula insertion`() {
        // The answer to the cannula bolus of 10 pulses (0.50 U), sequence number 0.
        status("00001091040a1d570017000a000007ff0244").shows(
            delivery = DeliveryStatus.BOLUS_AND_BASAL_ACTIVE,
            pod = PodStatus.PRIMING,
            totalPulses = 46,
            lastProgrammingSequence = 0,
            bolusPulsesRemaining = 10,
            minutes = 1
        )
    }

    @Test
    fun `the status of the running pod after the activation`() {
        // The answer to "get status", 10 s after the cannula bolus: all of its 10 pulses are counted.
        status("000010910c0a1d18001c0000000007ff037e").shows(
            delivery = DeliveryStatus.BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 56,
            lastProgrammingSequence = 0,
            bolusPulsesRemaining = 0,
            minutes = 1
        )
    }

    // ---- A running pod -------------------------------------------------------------------------------------------

    @Test
    fun `the status at the start of a bolus`() {
        // The answer to a bolus of 23 pulses (1.15 U), sequence number 6.
        status("000010911c0a1d58001c301700001bff0008").shows(
            delivery = DeliveryStatus.BOLUS_AND_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 56,
            lastProgrammingSequence = 6,
            bolusPulsesRemaining = 23,
            minutes = 6
        )
    }

    @Test
    fun `the status at the start of a temp basal`() {
        // The answer to "program temp basal", sequence number 10.
        status("000010912c0a1d280027d00000001fff82cb").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 79,
            lastProgrammingSequence = 10,
            bolusPulsesRemaining = 0,
            minutes = 7
        )
    }

    @Test
    fun `the status at the start of a bolus during a temp basal`() {
        // The answer to a bolus of 1 pulse (0.05 U), sequence number 12.
        status("00001091340a1d680027e00100001fff01c9").shows(
            delivery = DeliveryStatus.BOLUS_AND_TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 79,
            lastProgrammingSequence = 12,
            bolusPulsesRemaining = 1,
            minutes = 7
        )
    }

    @Test
    fun `the status during a bolus with a temp basal`() {
        // The answer to "get status" while a bolus runs: 29 of its pulses are not given yet. "Get status" does not move
        // the sequence number of the last programming command: it is still the 12 of the bolus.
        status("000010913c0a1d680033601d00008bff02d2").shows(
            delivery = DeliveryStatus.BOLUS_AND_TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 102,
            lastProgrammingSequence = 12,
            bolusPulsesRemaining = 29,
            minutes = 34
        )
    }

    @Test
    fun `the status after a bolus was stopped keeps the pulses that were not given`() {
        // The answer to "stop delivery" of the bolus, sequence number 2. The temp basal runs on.
        status("000010910c0a1d28002d101e000023ff81c6").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 90,
            lastProgrammingSequence = 2,
            bolusPulsesRemaining = 30,
            minutes = 8
        )
    }

    @Test
    fun `the status of a suspended pod`() {
        // The answer to "stop delivery" of all insulin, sequence number 8, sent before a new basal program. The 30
        // pulses of the bolus that was stopped 12 minutes before are still reported.
        status("00001091240a1d08002d401e000053ff8308").shows(
            delivery = DeliveryStatus.SUSPENDED,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 90,
            lastProgrammingSequence = 8,
            bolusPulsesRemaining = 30,
            minutes = 20
        )
    }

    // ---- A test beep, 2026-12-09 ---------------------------------------------------------------------------------

    @Test
    fun `the status before a test beep has the sequence number of the temp basal`() {
        // The answer to "get status" (sequence number 0), 14 minutes after a temp basal with the sequence number 14.
        status("00001091040a1d2800d3f000001477ff8308").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 423,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 0,
            minutes = 1309
        )
    }

    @Test
    fun `a test beep moves the sequence number of the last programming command`() {
        // The answer to "program beeps" (0000109108061e040600000000aa), sequence number 2, sent 8 minutes after the
        // status above. No other command was sent between the two. The temp basal runs on.
        status("000010910c0a1d2800d49000001497ff8303").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 425,
            lastProgrammingSequence = 2,
            bolusPulsesRemaining = 0,
            minutes = 1317
        )
    }

    // ---- The reservoir goes below 50 U, 2026-12-10 ---------------------------------------------------------------

    @Test
    fun `the status at the start of a bolus of 10 U still says more than 50 U`() {
        // The answer to "program bolus" (sequence number 14) of 200 pulses. The pod held 1104 pulses (55.20 U) then,
        // as the next answer shows, and reported 1023.
        status("000010913c0a1d6804f370c8002033ff03ae").shows(
            delivery = DeliveryStatus.BOLUS_AND_TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 2534,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 200,
            minutes = 2060
        )
    }

    @Test
    fun `the status below 50 U gives the pulses that are left`() {
        // The answer to "get status" (sequence number 0), 7 minutes later, when the bolus had ended. The pod status
        // changed too. 904 pulses are 45.20 U.
        status("00001091040a1d290557700000204f88807c").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 2734,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 0,
            minutes = 2067,
            reservoirPulses = 904
        )
    }

    // ---- Alerts and their silence, 2026-12-11 --------------------------------------------------------------------

    @Test
    fun `the status with the low reservoir alert`() {
        // The answer to "get status" (sequence number 2). The limit was 20 U, which is 400 pulses. The status 15
        // minutes before had 405 pulses and no alert.
        status("000010910c0a1d29065470000838f98e80a6").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3240,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 0,
            minutes = 3646,
            reservoirPulses = 398,
            alerts = setOf(AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `the status before a silence has the sequence number of the temp basal`() {
        // The answer to "get status" (sequence number 0), about seven hours later. The alert was still active.
        status("00001091040a1d29067d7000083f753c80ff").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3322,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 0,
            minutes = 4061,
            reservoirPulses = 316,
            alerts = setOf(AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `a silence of alerts ends the alert and moves the sequence number of the last programming command`() {
        // The answer to "silence alerts" for the low reservoir slot (0000109108071105494e532e1001ae), sequence number
        // 2, sent 7 minutes after the status above. No other command was sent between the two.
        status("000010910c0a1d29067d1000003f913c016a").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3322,
            lastProgrammingSequence = 2,
            bolusPulsesRemaining = 0,
            minutes = 4068,
            reservoirPulses = 316
        )
    }

    @Test
    fun `a silenced alert comes back after its limit is programmed again`() {
        // The answer to "get status" (sequence number 8). The limit had been programmed again, with 15 U, which is
        // 300 pulses, and the reservoir went below it.
        status("00001091240a1d290686200008407d2a0175").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3340,
            lastProgrammingSequence = 4,
            bolusPulsesRemaining = 0,
            minutes = 4127,
            reservoirPulses = 298,
            alerts = setOf(AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `the status with two alerts`() {
        // The answer to "get status" (sequence number 0), 69 hours after the activation: the pod change reminder was
        // set to 3 hours before the 72 hours.
        status("00001091040a1d29068a70000c40c12280a4").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3348,
            lastProgrammingSequence = 14,
            bolusPulsesRemaining = 0,
            minutes = 4144,
            reservoirPulses = 290,
            alerts = setOf(AlertType.USER_SET_EXPIRATION, AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `a silence of one alert leaves the other alert active`() {
        // The answer to "silence alerts" for the slot of the pod change reminder only
        // (0000109108071105494e532e0801fe), sequence number 2, sent after the status above.
        status("000010910c0a1d29068a10000840c52281a1").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3348,
            lastProgrammingSequence = 2,
            bolusPulsesRemaining = 0,
            minutes = 4145,
            reservoirPulses = 290,
            alerts = setOf(AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `the other alert is still active at the next command`() {
        // The answer to "program bolus" (sequence number 4) of 6 pulses, 5 minutes after the silence above.
        status("00001091140a1d69068b20060840d92082ad").shows(
            delivery = DeliveryStatus.BOLUS_AND_TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3350,
            lastProgrammingSequence = 4,
            bolusPulsesRemaining = 6,
            minutes = 4150,
            reservoirPulses = 288,
            alerts = setOf(AlertType.LOW_RESERVOIR)
        )
    }

    @Test
    fun `the silence of the last alert leaves none`() {
        // The answer to "silence alerts" for the low reservoir slot (0000109120071105494e532e1082de), sequence number
        // 8, one minute after the bolus above.
        status("00001091240a1d29068ec0000040dd1900d3").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3357,
            lastProgrammingSequence = 8,
            bolusPulsesRemaining = 0,
            minutes = 4151,
            reservoirPulses = 281
        )
    }

    // ---- The end of the pod, 2026-12-12 --------------------------------------------------------------------------

    @Test
    fun `the status with the two alerts of the last hour`() {
        // The answer to "get status" (sequence number 2), 79 hours and 11 minutes after the activation. The pod raised
        // both alerts at 79 hours; this was the first command after that.
        status("000010910c0a1d2906e10000424a3c7481c6").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_BELOW_MIN_VOLUME,
            totalPulses = 3522,
            lastProgrammingSequence = 0,
            bolusPulsesRemaining = 0,
            minutes = 4751,
            reservoirPulses = 116,
            alerts = setOf(AlertType.EXPIRATION_IMMINENT, AlertType.EXPIRATION)
        )
    }

    @Test
    fun `a pod that stopped at 80 hours answers a command with its fault`() {
        // The answer to "stop delivery" for the temp basal (0000109108071f05494e532e028151), sequence number 2, three
        // minutes after the pod stopped. The pod did not run the command: it answered with the alarm status.
        val answer = Answer("000010910c180216020d0000000e0dc21c12c0007412c3840009000009228323")

        assertEquals(3, answer.sequence)
        assertEquals(answer.body.size, answer.length)
        val response = ResponseUtil.parseResponse(answer.body) as AlarmStatusResponse
        assertEquals(22, response.messageLength.toInt())
        assertEquals(PodStatus.ALARM, response.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, response.deliveryStatus)
        assertEquals(0, response.bolusPulsesRemaining.toInt())
        assertEquals(14, response.sequenceNumberOfLastProgrammingCommand.toInt())
        assertEquals(3522, response.totalPulsesDelivered.toInt())
        assertEquals(AlarmType.ALARM_PUMP_EXPIRED, response.alarmType)
        // 80 hours, to the minute
        assertEquals(4800, response.alarmTime.toInt())
        assertEquals(116, response.reservoirPulsesRemaining.toInt())
        assertEquals(4803, response.minutesSinceActivation.toInt())
        // The alerts of the last hour stay in the answer; the driver ends them when it raises the fault
        assertEquals(setOf(AlertType.EXPIRATION_IMMINENT, AlertType.EXPIRATION), response.activeAlerts)
        assertFalse(response.occlusionAlarm)
        assertFalse(response.pulseInfoInvalid)
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, response.podStatusWhenAlarmOccurred)
        assertFalse(response.immediateBolusWhenAlarmOccurred)
        // The reference AAPS showed on the alarm card
        assertEquals("16-00980-17605-028", response.pdmRef)
    }

    // ---- An empty pod, 2026-12-24 (a third pod, firmware 4.10.0, Bluetooth firmware 1.4.0) ------------------------

    @Test
    fun `an empty pod answers a bolus with its fault`() {
        // AAPS did not know of the fault: the phone's Bluetooth was off while the pod ran empty. The last status before
        // it had 2112 pulses, 20 of them left. The pod gave 100, so 80 after the 0 it reported. It did not run the bolus.
        val answer = Answer("0000109114180216020d0000000008a41812a4000012b00400090000cb0783a0")

        assertEquals(answer.body.size, answer.length)
        val response = ResponseUtil.parseResponse(answer.body) as AlarmStatusResponse
        assertEquals(PodStatus.ALARM, response.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, response.deliveryStatus)
        assertEquals(0, response.bolusPulsesRemaining.toInt())
        assertEquals(0, response.sequenceNumberOfLastProgrammingCommand.toInt())
        assertEquals(2212, response.totalPulsesDelivered.toInt())
        assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, response.alarmType)
        assertEquals(4772, response.alarmTime.toInt())
        assertEquals(0, response.reservoirPulsesRemaining.toInt())
        assertEquals(4784, response.minutesSinceActivation.toInt())
        assertEquals(setOf(AlertType.EXPIRATION_IMMINENT), response.activeAlerts)
        assertFalse(response.occlusionAlarm)
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, response.podStatusWhenAlarmOccurred)
    }

    @Test
    fun `a pod with a fault answers the deactivation with its alarm status`() {
        // The answer to "deactivate" (0000109138061c04494e532e00a3), sequence number 14, of the same empty pod.
        val answer = Answer("000010913c180216020f0000000e08a41812a4000012b4040009000007cb00aa")

        assertEquals(15, answer.sequence)
        val response = ResponseUtil.parseResponse(answer.body) as AlarmStatusResponse
        assertEquals(PodStatus.DEACTIVATED, response.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, response.deliveryStatus)
        assertEquals(14, response.sequenceNumberOfLastProgrammingCommand.toInt())
        assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, response.alarmType)
        assertEquals(4772, response.alarmTime.toInt())
        assertEquals(4788, response.minutesSinceActivation.toInt())
    }

    // ---- A command the pod refuses, 2026-12-17 (the second pod) --------------------------------------------------

    @Test
    fun `the status before a refused command`() {
        // The answer to "get status" (0000109138030e01000250), sequence number 14, 34 seconds before the command that
        // the pod refused. A temp basal runs.
        status("000010913c0a1d2800f05000004207ff828c").shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 480,
            lastProgrammingSequence = 10,
            bolusPulsesRemaining = 0,
            minutes = 4225
        )
    }

    @Test
    fun `a NAK to a status read for a page the pod does not have`() {
        // The driver never asks for this page. A test build sent "get status" for page 0xff (0000109100030e01ff83e6),
        // sequence number 0, to see a NAK of a real pod.
        val answer = Answer("00001091040506030700088152")

        assertEquals(1, answer.sequence)
        assertEquals(answer.body.size, answer.length)
        val response = ResponseUtil.parseResponse(answer.body) as NakResponse
        assertEquals(3, response.messageLength.toInt())
        assertEquals(NakErrorType.ILLEGAL_PARAM, response.nakErrorType)
        assertEquals(AlarmType.NONE, response.alarmType)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, response.podStatus)
        assertEquals(0, response.securityNakSyncCount.toInt())
    }

    @Test
    fun `the pod runs on after a NAK`() {
        // The answer to the next "get status" (0000109104030e010000ef), half a second after the NAK. This command had
        // the sequence number 1, the same number as the NAK, and the pod took it. The temp basal runs on, and the
        // refused command did not move the sequence number of the last programming command.
        val hex = "00001091080a1d2800f0500000420bff812b"

        assertEquals(2, Answer(hex).sequence)
        status(hex).shows(
            delivery = DeliveryStatus.TEMP_BASAL_ACTIVE,
            pod = PodStatus.RUNNING_ABOVE_MIN_VOLUME,
            totalPulses = 480,
            lastProgrammingSequence = 10,
            bolusPulsesRemaining = 0,
            minutes = 4226
        )
    }

    // ---- The envelope --------------------------------------------------------------------------------------------

    @Test
    fun `each answer has the number of its command plus one`() {
        // The sequence number of the command, and the answer of the pod to it.
        val commandsAndAnswers = listOf(
            4 to "00001091140a1d0300002000000003ff813d",  // program alerts
            8 to "00001091240a1d4400004034000003ff0126",  // priming bolus
            10 to "000010912c0a1d0500174000000007ff81b5", // get status
            12 to "00001091340a1d1600176000000007ff03ae", // program basal
            0 to "00001091040a1d570017000a000007ff0244",  // cannula bolus
            2 to "000010910c0a1d18001c0000000007ff037e",  // get status
            14 to "000010913c0a1d680033601d00008bff02d2", // get status
            2 to "000010910c0a1d2800d49000001497ff8303",  // program beeps
            14 to "000010913c0a1d6804f370c8002033ff03ae", // program bolus
            0 to "00001091040a1d290557700000204f88807c",  // get status
            2 to "000010910c0a1d29067d1000003f913c016a",  // silence alerts
            4 to "00001091140a1d69068b20060840d92082ad",  // program bolus
            8 to "00001091240a1d29068ec0000040dd1900d3",  // silence alerts
            2 to "000010910c180216020d0000000e0dc21c12c0007412c3840009000009228323" // stop delivery, answered with the fault
        )

        for ((commandSequence, hex) in commandsAndAnswers) {
            assertEquals((commandSequence + 1) and 0x0f, Answer(hex).sequence)
        }
    }

    private companion object {

        const val HEADER_SIZE = 6
        const val CRC_SIZE = 2

        /** A pod that holds more than 50 U reports 1023 pulses. */
        const val RESERVOIR_ABOVE_50_UNITS = 1023
    }
}
