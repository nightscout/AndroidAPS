package app.aaps.pump.omnipod.omnipod5

import app.aaps.pump.omnipod.common.bledriver.comm.session.ResponseUtil
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.NakErrorType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.NakResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The answers of two real Omnipod 5 pods, parsed the way the driver parses them.
 *
 * Both pods were filled with water and not worn. The answers were taken from the AAPS log on 2026-12-13
 * (`Session.parseResponse` logs each answer after it is decrypted), with a Galaxy Z Flip5 on Android 17 and the
 * Bluetooth link on `BleCentral`:
 *
 * - **Pod A:** firmware 9.0.4, Bluetooth firmware 4.0.2, in its last hours before it was deactivated.
 * - **Pod B:** firmware 7.5.1, Bluetooth firmware 2.0.3, during its activation. The answers of its last day, with an
 *   alert, a NAK and a fault, were taken from the phone log on 2026-12-16.
 *
 * Each string is the body of one answer: what the driver gives to `ResponseUtil.parseResponse`.
 *
 * **What is left out, and why.** A whole answer has the pod id before the body and a CRC after it. The pod id of an
 * Omnipod 5 pod comes from the controller id of the phone that paired it, so it is not written here. For the same
 * reason the id at the end of the two activation answers is set to zero. The whole answers, with their pod ids, were
 * checked once on 2026-12-13 with this same test: each of the 20 answers had the CRC that `MessageUtil.createCrc`
 * gives over the bytes before it, as the driver checks it, and the sequence numbers went up by two from answer to
 * answer (7, 9, 11, 13, 15, 1, 3, ...), because a pod answers with the number of the command plus one. The answers of
 * 2026-12-16 were not checked that way: the driver took each of them, and it checks the CRC before it parses.
 */
class RealO5PodResponseTest {

    private fun bytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun status(bodyHex: String): DefaultStatusResponse = ResponseUtil.parseResponse(bytes(bodyHex)) as DefaultStatusResponse

    private fun DefaultStatusResponse.shows(
        delivery: DeliveryStatus,
        pod: PodStatus,
        totalPulses: Int,
        lastProgrammingSequence: Int,
        minutes: Int,
        bolusPulsesRemaining: Int = 0
    ) {
        assertThat(deliveryStatus).isEqualTo(delivery)
        assertThat(podStatus).isEqualTo(pod)
        assertThat(totalPulsesDelivered.toInt()).isEqualTo(totalPulses)
        assertThat(sequenceNumberOfLastProgrammingCommand.toInt()).isEqualTo(lastProgrammingSequence)
        assertThat(this.bolusPulsesRemaining.toInt()).isEqualTo(bolusPulsesRemaining)
        assertThat(minutesSinceActivation.toInt()).isEqualTo(minutes)
        assertThat(activeAlerts).isEmpty()
        // A pod reports its reservoir only below 50 U. Above that it is 1023 pulses.
        assertThat(reservoirPulsesRemaining.toInt()).isEqualTo(RESERVOIR_ABOVE_50_UNITS)
    }

    // ---- Pod B, firmware 7.5.1: the activation ---------------------------------------------------------------------

    @Test
    fun `the version answer of a new pod`() {
        // The answer to "get version". Its last four bytes, the id the pod got in the command, are set to zero.
        val response = ResponseUtil.parseResponse(bytes("011507050102000305020e993e910001fc940000000000")) as VersionResponse

        assertThat(response.messageLength.toInt()).isEqualTo(21)
        assertThat(response.firmwareVersionMajor.toInt()).isEqualTo(7)
        assertThat(response.firmwareVersionMinor.toInt()).isEqualTo(5)
        assertThat(response.firmwareVersionInterim.toInt()).isEqualTo(1)
        assertThat(response.bleVersionMajor.toInt()).isEqualTo(2)
        assertThat(response.bleVersionMinor.toInt()).isEqualTo(0)
        assertThat(response.bleVersionInterim.toInt()).isEqualTo(3)
        assertThat(response.productId.toInt()).isEqualTo(5)
        assertThat(response.podStatus).isEqualTo(PodStatus.FILLED)
        assertThat(response.lotNumber).isEqualTo(244924049L)
        assertThat(response.podSequenceNumber).isEqualTo(130196L)
    }

    @Test
    fun `the answer to the pod id`() {
        // The answer to "set unique id". Its last four bytes, the new pod id, are set to zero.
        val response = ResponseUtil.parseResponse(bytes("011b13881008340a5007050102000305030e993e910001fc9400000000")) as SetUniqueIdResponse

        assertThat(response.messageLength.toInt()).isEqualTo(27)
        assertThat(response.pulseVolumeInTenThousandthMicroLiter.toInt()).isEqualTo(5000)
        assertThat(response.pumpRate.toInt()).isEqualTo(16)
        assertThat(response.primePumpRate.toInt()).isEqualTo(8)
        assertThat(response.numberOfEngagingClutchDrivePulses.toInt()).isEqualTo(52)
        assertThat(response.numberOfPrimePulses.toInt()).isEqualTo(10)
        assertThat(response.podExpirationTimeInHours.toInt()).isEqualTo(80)
        assertThat(response.firmwareVersionMajor.toInt()).isEqualTo(7)
        assertThat(response.firmwareVersionMinor.toInt()).isEqualTo(5)
        assertThat(response.firmwareVersionInterim.toInt()).isEqualTo(1)
        assertThat(response.bleVersionMajor.toInt()).isEqualTo(2)
        assertThat(response.bleVersionMinor.toInt()).isEqualTo(0)
        assertThat(response.bleVersionInterim.toInt()).isEqualTo(3)
        assertThat(response.productId.toInt()).isEqualTo(5)
        assertThat(response.podStatus).isEqualTo(PodStatus.UID_SET)
        assertThat(response.lotNumber).isEqualTo(244924049L)
        assertThat(response.podSequenceNumber).isEqualTo(130196L)
    }

    @Test
    fun `a new pod with its id, before the priming`() {
        // The answers to the two alert settings of the first part of the activation. Each one moves the sequence of
        // the last programming command.
        status("1d0300005000000003ff").shows(DeliveryStatus.SUSPENDED, PodStatus.UID_SET, totalPulses = 0, lastProgrammingSequence = 10, minutes = 0)
        status("1d0300006000000003ff").shows(DeliveryStatus.SUSPENDED, PodStatus.UID_SET, totalPulses = 0, lastProgrammingSequence = 12, minutes = 0)
    }

    @Test
    fun `the priming runs, and its end`() {
        // The answer to the priming bolus: 52 pulses to give.
        status("1d4400007034000003ff").shows(
            DeliveryStatus.PRIMING, PodStatus.ENGAGING_CLUTCH_DRIVE, totalPulses = 0, lastProgrammingSequence = 14, minutes = 0, bolusPulsesRemaining = 52
        )
        // The status read 52 seconds later. The pod asked for 52 pulses and counts 45 in its total: a real pod does
        // not count all priming pulses.
        status("1d050016f000000007ff").shows(
            DeliveryStatus.SUSPENDED, PodStatus.CLUTCH_DRIVE_ENGAGED, totalPulses = 45, lastProgrammingSequence = 14, minutes = 1
        )
    }

    @Test
    fun `the basal program is set, and the cannula is filled`() {
        // The answers to the basal program and to the alert setting of the second part of the activation.
        status("1d1600169000000007ff").shows(DeliveryStatus.BASAL_ACTIVE, PodStatus.BASAL_PROGRAM_SET, totalPulses = 45, lastProgrammingSequence = 2, minutes = 1)
        status("1d160016a000000007ff").shows(DeliveryStatus.BASAL_ACTIVE, PodStatus.BASAL_PROGRAM_SET, totalPulses = 45, lastProgrammingSequence = 4, minutes = 1)
        // The answer to the cannula bolus: 10 pulses to give, and the pod state is "priming" once more.
        status("1d570016b00a000007ff").shows(
            DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, PodStatus.PRIMING, totalPulses = 45, lastProgrammingSequence = 6, minutes = 1, bolusPulsesRemaining = 10
        )
    }

    @Test
    fun `the pod runs after its activation`() {
        // The status read 10 seconds after the cannula bolus: all 10 pulses are in the total.
        status("1d18001bb000000007ff").shows(DeliveryStatus.BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 55, lastProgrammingSequence = 6, minutes = 1)
        // The answer to the alert setting after the activation.
        status("1d18001be000000007ff").shows(DeliveryStatus.BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 55, lastProgrammingSequence = 12, minutes = 1)
        // The answer to the first temp basal of the loop, 0 U/h for 120 minutes.
        status("1d28001bf00000000bff").shows(DeliveryStatus.TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 55, lastProgrammingSequence = 14, minutes = 2)
    }

    // ---- Pod A, firmware 9.0.4: a running pod ----------------------------------------------------------------------

    @Test
    fun `a temp basal is cancelled and another one is set`() {
        // A status read while a temp basal runs.
        status("1d2800e6100000144fff").shows(DeliveryStatus.TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 460, lastProgrammingSequence = 2, minutes = 1299)
        // The answer to the cancel of that temp basal, and 0.6 seconds later the answer to a new one of 0.4 U/h.
        status("1d1800e6c00000145bff").shows(DeliveryStatus.BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 461, lastProgrammingSequence = 8, minutes = 1302)
        status("1d2800e6d00000145bff").shows(DeliveryStatus.TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 461, lastProgrammingSequence = 10, minutes = 1302)
    }

    @Test
    fun `a bolus during a temp basal, and its end`() {
        // The answer to a bolus of 0.35 U: 7 pulses to give.
        status("1d6800e6e007001463ff").shows(
            DeliveryStatus.BOLUS_AND_TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 461, lastProgrammingSequence = 12, minutes = 1304,
            bolusPulsesRemaining = 7
        )
        // The status read 17 seconds later: the 7 pulses are in the total, and the temp basal goes on.
        status("1d2800ea6000001463ff").shows(DeliveryStatus.TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 468, lastProgrammingSequence = 12, minutes = 1304)
    }

    @Test
    fun `the deactivation of a running pod`() {
        // The last status read of the running pod.
        status("1d2800ea90000015a7ff").shows(DeliveryStatus.TEMP_BASAL_ACTIVE, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 469, lastProgrammingSequence = 2, minutes = 1385)
        // The answer to "stop all delivery", which the driver sends before a deactivation: the pod is stopped and
        // still counts as running.
        status("1d0800eac0000015abff").shows(DeliveryStatus.SUSPENDED, PodStatus.RUNNING_ABOVE_MIN_VOLUME, totalPulses = 469, lastProgrammingSequence = 8, minutes = 1386)
        // The answer to the deactivation.
        status("1d0f00ead0000015abff").shows(DeliveryStatus.SUSPENDED, PodStatus.DEACTIVATED, totalPulses = 469, lastProgrammingSequence = 10, minutes = 1386)
    }

    // ---- Pod B, firmware 7.5.1: its last day, 2026-12-16 -----------------------------------------------------------

    @Test
    fun `a status answer with an alert that rings`() {
        // The first status read after the expiry reminder of the user went off. The pod is below 50 U, so it reports
        // its reservoir.
        val response = status("1d2901c440000440d7ab")

        assertThat(response.deliveryStatus).isEqualTo(DeliveryStatus.TEMP_BASAL_ACTIVE)
        assertThat(response.podStatus).isEqualTo(PodStatus.RUNNING_BELOW_MIN_VOLUME)
        assertThat(response.totalPulsesDelivered.toInt()).isEqualTo(904)
        assertThat(response.sequenceNumberOfLastProgrammingCommand.toInt()).isEqualTo(8)
        assertThat(response.bolusPulsesRemaining.toInt()).isEqualTo(0)
        assertThat(response.activeAlerts).containsExactly(AlertType.USER_SET_EXPIRATION)
        assertThat(response.minutesSinceActivation.toInt()).isEqualTo(4149)
        assertThat(response.reservoirPulsesRemaining.toInt()).isEqualTo(939)
    }

    @Test
    fun `the status page with the time each alert went off`() {
        // The answer to a status read for page 1, which the driver sends when a status answer has an alert. Only the
        // reminder has a time: 4139 minutes, which is 3 hours before the pod is 72 hours old, as the user had set it.
        val response = ResponseUtil.parseResponse(bytes("0213010000000000000000102b0000000000000000")) as PodInfoTriggeredAlertsResponse

        assertThat(response.messageLength.toInt()).isEqualTo(19)
        assertThat(response.alertActivations[AlertType.USER_SET_EXPIRATION]?.toInt()).isEqualTo(4139)
        assertThat(response.alertActivations.filterKeys { it != AlertType.USER_SET_EXPIRATION }.values.map { it.toInt() }.toSet()).containsExactly(0)
    }

    @Test
    fun `a NAK to a status read for a page the pod does not have`() {
        // The driver never asks for this page. A test build sent a status read for page 0xff to see a NAK of a real
        // pod. The pod went on as before.
        val response = ResponseUtil.parseResponse(bytes("0603070009")) as NakResponse

        assertThat(response.messageLength.toInt()).isEqualTo(3)
        assertThat(response.nakErrorType).isEqualTo(NakErrorType.ILLEGAL_PARAM)
        assertThat(response.alarmType).isEqualTo(AlarmType.NONE)
        assertThat(response.podStatus).isEqualTo(PodStatus.RUNNING_BELOW_MIN_VOLUME)
        assertThat(response.securityNakSyncCount.toInt()).isEqualTo(0)
    }

    @Test
    fun `a temp basal sent while another one runs is a fault, not a NAK`() {
        // The driver cancels a running temp basal before it sends a new one. A test build left the cancel out: the pod
        // did not refuse the command, it stopped for good with fault 0x31. The last status answer before it:
        val before = status("1d2901dc780004440b7b")
        assertThat(before.deliveryStatus).isEqualTo(DeliveryStatus.TEMP_BASAL_ACTIVE)
        assertThat(before.totalPulsesDelivered.toInt()).isEqualTo(952)
        assertThat(before.minutesSinceActivation.toInt()).isEqualTo(4354)

        // The answer to the second temp basal, 10 minutes later.
        val fault = ResponseUtil.parseResponse(bytes("0216020d0000000903ba31110c0379110c0800090000fc8a")) as AlarmStatusResponse

        assertThat(fault.messageLength.toInt()).isEqualTo(22)
        assertThat(fault.podStatus).isEqualTo(PodStatus.ALARM)
        assertThat(fault.deliveryStatus).isEqualTo(DeliveryStatus.SUSPENDED)
        assertThat(fault.alarmType).isEqualTo(AlarmType.ALARM_ILLEGAL_PUMP_STATE)
        assertThat(fault.alarmTime.toInt()).isEqualTo(4364)
        assertThat(fault.minutesSinceActivation.toInt()).isEqualTo(4364)
        assertThat(fault.sequenceNumberOfLastProgrammingCommand.toInt()).isEqualTo(9)
        assertThat(fault.totalPulsesDelivered.toInt()).isEqualTo(954)
        assertThat(fault.bolusPulsesRemaining.toInt()).isEqualTo(0)
        assertThat(fault.reservoirPulsesRemaining.toInt()).isEqualTo(889)
        assertThat(fault.activeAlerts).containsExactly(AlertType.USER_SET_EXPIRATION)
        assertThat(fault.occlusionAlarm).isFalse()
        assertThat(fault.podStatusWhenAlarmOccurred).isEqualTo(PodStatus.RUNNING_BELOW_MIN_VOLUME)
        // The reference the alarm screen showed for this fault.
        assertThat(fault.pdmRef).isEqualTo("19-00972-04744-049")
    }

    @Test
    fun `the deactivation of a faulted pod`() {
        // A pod that runs answers a deactivation with a status answer, see the test of pod A. A pod with a fault
        // answers with its alarm status, and that answer says the pod is deactivated.
        val response = ResponseUtil.parseResponse(bytes("0216020f0000000103ba31110c037911190800090000fc8a")) as AlarmStatusResponse

        assertThat(response.podStatus).isEqualTo(PodStatus.DEACTIVATED)
        assertThat(response.deliveryStatus).isEqualTo(DeliveryStatus.SUSPENDED)
        assertThat(response.alarmType).isEqualTo(AlarmType.ALARM_ILLEGAL_PUMP_STATE)
        assertThat(response.alarmTime.toInt()).isEqualTo(4364)
        assertThat(response.minutesSinceActivation.toInt()).isEqualTo(4377)
        assertThat(response.sequenceNumberOfLastProgrammingCommand.toInt()).isEqualTo(1)
        assertThat(response.totalPulsesDelivered.toInt()).isEqualTo(954)
    }

    private companion object {

        const val RESERVOIR_ABOVE_50_UNITS = 1023
    }
}
