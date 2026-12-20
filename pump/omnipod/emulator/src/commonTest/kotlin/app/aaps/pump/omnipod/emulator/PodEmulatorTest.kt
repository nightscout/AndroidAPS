package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.pump.omnipod.common.bledriver.comm.session.ResponseUtil
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramTempBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SetUniqueIdCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.StopDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SuspendDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepRepetitionType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.NakErrorType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.NakResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.util.localDateTimeAt
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The emulated pod against the driver's own command builders and answer parsers: each command is built as the driver
 * builds it, and each answer is read as the driver reads it. Time is a clock the test moves.
 */
class PodEmulatorTest {

    private var clock = 1_700_000_000_000L
    private var sequence = 0
    private lateinit var emulator: PodEmulator

    @BeforeTest
    fun setUp() {
        emulator = PodEmulator(now = { clock })
    }

    @Test
    fun `a new pod answers the version command as a filled pod`() {
        val version = send(GetVersionCommand.Builder().setSequenceNumber(next()).setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID).build()) as VersionResponse

        assertEquals(PodStatus.FILLED, version.podStatus)
        assertEquals(4, version.firmwareVersionMajor.toInt())
        assertEquals(10, version.firmwareVersionMinor.toInt())
        assertEquals(emulator.state.lotNumber.toLong(), version.lotNumber)
        assertEquals(emulator.state.podSequenceNumber.toLong(), version.podSequenceNumber)
    }

    @Test
    fun `the pod keeps no key from a pairing whose key is lost and keeps the key of the next one`() {
        assertTrue(emulator.loseNextPairingKey())

        emulator.paired(ByteArray(16) { 1 })
        assertFalse(emulator.state.paired)

        emulator.paired(ByteArray(16) { 2 })
        assertTrue(emulator.state.paired)
    }

    @Test
    fun `the activation goes through the pod states of a real pod`() {
        val unique = send(setUniqueId()) as SetUniqueIdResponse
        assertEquals(PodStatus.UID_SET, unique.podStatus)
        assertEquals(52, unique.numberOfEngagingClutchDrivePulses.toInt())
        assertEquals(10, unique.numberOfPrimePulses.toInt())
        assertEquals(ID.toLong(), unique.uniqueIdReceivedInCommand)

        var status = send(bolus(52 * 0.05, PRIME_RATE)) as DefaultStatusResponse
        assertEquals(PodStatus.ENGAGING_CLUTCH_DRIVE, status.podStatus)
        assertEquals(DeliveryStatus.PRIMING, status.deliveryStatus)
        assertEquals(52, status.bolusPulsesRemaining.toInt())
        val reservoirAtStart = emulator.state.reservoirPulses
        clock += 4_000
        status = status()
        assertEquals(48, status.bolusPulsesRemaining.toInt())
        assertEquals(4, status.totalPulsesDelivered.toInt())
        assertEquals(reservoirAtStart - 4, emulator.state.reservoirPulses)
        clock += 8_000
        status = status()
        assertEquals(40, status.bolusPulsesRemaining.toInt())
        assertEquals(12, status.totalPulsesDelivered.toInt())
        assertEquals(reservoirAtStart - 12, emulator.state.reservoirPulses)
        clock += 40_000
        status = status()
        assertEquals(PodStatus.CLUTCH_DRIVE_ENGAGED, status.podStatus)
        assertEquals(0, status.bolusPulsesRemaining.toInt())
        assertEquals(52, status.totalPulsesDelivered.toInt())
        assertEquals(reservoirAtStart - 52, emulator.state.reservoirPulses)

        status = send(basal(50)) as DefaultStatusResponse
        assertEquals(PodStatus.BASAL_PROGRAM_SET, status.podStatus)
        status = send(bolus(10 * 0.05, PRIME_RATE)) as DefaultStatusResponse
        assertEquals(PodStatus.PRIMING, status.podStatus)
        assertEquals(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, status.deliveryStatus)
        assertEquals(10, status.bolusPulsesRemaining.toInt())
        clock += 4_000
        assertEquals(6, status().bolusPulsesRemaining.toInt())
        clock += 6_000
        status = status()
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, status.podStatus)
        assertEquals(DeliveryStatus.BASAL_ACTIVE, status.deliveryStatus)
        assertEquals(0, status.bolusPulsesRemaining.toInt())
        // The priming is no bolus for the user, and the pod reports its reservoir from here on.
        assertTrue(emulator.snapshot(linkUp = false).boluses.isEmpty())
        assertEquals(1000, status.reservoirPulsesRemaining.toInt())
        assertEquals(62, status.totalPulsesDelivered.toInt())
    }

    @Test
    fun `Omnipod 5 keeps priming progress across a saved state`() {
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        send(setUniqueId())
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 4_000
        val saved = emulator.saveState()

        clock += 48_000
        emulator = PodEmulator(null, PodEmulator.restore(saved).state, now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        val status = status()
        assertEquals(PodStatus.CLUTCH_DRIVE_ENGAGED, status.podStatus)
        assertEquals(52, status.totalPulsesDelivered.toInt())
        assertEquals(1010, emulator.state.reservoirPulses)

        send(basal(50))
        send(bolus(10 * 0.05, PRIME_RATE))
        clock += 10_000
        assertEquals(62, status().totalPulsesDelivered.toInt())
        assertEquals(1000, emulator.state.reservoirPulses)
    }

    @Test
    fun `cannula insertion status matches a real Omnipod 5 response`() {
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        send(setUniqueId())
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 180_000
        send(basal(50))
        // This pod counted 45 pulses after priming; the emulator normally counts 52.
        emulator.state.totalPulses = 45
        sequence = 6

        val response = send(bolus(10 * 0.05, PRIME_RATE)) as DefaultStatusResponse

        // Omnipod 5 R1, firmware 12.0.2, 2026-11-27; the response body excludes the envelope.
        assertContentEquals(
            byteArrayOf(0x1d, 0x57, 0x00, 0x16, 0xb0.toByte(), 0x0a, 0x00, 0x00, 0x0f, 0xff.toByte()),
            response.encoded
        )
        assertEquals(PodStatus.PRIMING, response.podStatus)
        assertEquals(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, response.deliveryStatus)
        assertEquals(10, response.bolusPulsesRemaining.toInt())
    }

    @Test
    fun `the basal program is read hour by hour`() {
        activate(basalHundredths = 75)

        val basal = emulator.snapshot(linkUp = false).basal
        assertNotNull(basal)
        assertEquals(24, basal!!.size)
        basal.forEach { assertEquals(0.75, it, 0.0001) }
    }

    @Test
    fun `a bolus of an odd amount is given in full - one pulse each two seconds`() {
        activate()
        val status = send(bolus(1.15)) as DefaultStatusResponse
        assertEquals(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, status.deliveryStatus)
        assertEquals(23, status.bolusPulsesRemaining.toInt())

        clock += 10_000
        assertEquals(18, status().bolusPulsesRemaining.toInt())
        assertTrue(emulator.snapshot(linkUp = false).bolusRunning)

        clock += 36_000
        val state = emulator.snapshot(linkUp = false)
        assertFalse(state.bolusRunning)
        assertEquals(1, state.boluses.size)
        assertEquals(1.15, state.boluses.single(), 0.0001)
        assertEquals(0, status().bolusPulsesRemaining.toInt())
    }

    @Test
    fun `a stopped bolus reports the pulses it did not give`() {
        activate()
        send(bolus(2.0))
        clock += 8_000
        val stopped = send(stop(StopDeliveryCommand.DeliveryType.BOLUS)) as DefaultStatusResponse

        assertEquals(36, stopped.bolusPulsesRemaining.toInt())
        assertEquals(DeliveryStatus.BASAL_ACTIVE, stopped.deliveryStatus)
        assertEquals(0.2, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
        // The pod keeps saying it until the next bolus.
        assertEquals(36, status().bolusPulsesRemaining.toInt())
    }

    @Test
    fun `a temp basal runs at its rate and ends in its own time`() {
        activate()
        val status = send(tempBasal(1.0, 30)) as DefaultStatusResponse
        assertEquals(DeliveryStatus.TEMP_BASAL_ACTIVE, status.deliveryStatus)
        assertEquals(1.0, emulator.snapshot(linkUp = false).tempBasal!!.absolute!!, 0.0001)

        val before = emulator.state.totalPulses
        clock += 30 * 60_000
        assertNull(emulator.snapshot(linkUp = false).tempBasal)
        // 1 U/h for half an hour is 10 pulses.
        assertEquals(10, emulator.state.totalPulses - before)
    }

    /** As a real Dash pod did on 2026-12-20: see `PodEmulator.settleBasal`. */
    @Test
    fun `the basal pulses come on the half hours of the basal program, at each tenth tenth pulse`() {
        activate()
        val slot = nextHalfHour()
        clock = slot + 10_000
        // 0.20 U/h: a tenth pulse each 90 s from the half hour on, so a whole pulse each 15 minutes.
        send(basal(20))
        val start = emulator.state.totalPulses

        assertEquals(start, pulsesAt(slot + 15 * MINUTE - 1))
        assertEquals(start + 1, pulsesAt(slot + 15 * MINUTE))
        assertEquals(start + 1, pulsesAt(slot + 30 * MINUTE - 1))
        assertEquals(start + 2, pulsesAt(slot + 30 * MINUTE))
    }

    @Test
    fun `a temp basal counts its own tenth pulses from its command and loses the part of a pulse left at its end`() {
        activate()
        clock += 7_777
        val start = clock
        // 0.15 U/h: a tenth pulse each 120 s from the command on, so a whole pulse after 20 minutes.
        send(tempBasal(0.15, 30))
        val before = emulator.state.totalPulses

        assertEquals(before, pulsesAt(start + 20 * MINUTE - 1))
        assertEquals(before + 1, pulsesAt(start + 20 * MINUTE))
        // Half a pulse more by the end: a real pod never gives it.
        assertEquals(before + 1, pulsesAt(start + 30 * MINUTE - 1))
        clock = start + 30 * MINUTE
        assertNull(emulator.snapshot(linkUp = false).tempBasal)
    }

    @Test
    fun `the basal timer goes on during a temp basal, its pulses there are not given, and after a cancel it gives the next one in its own time`() {
        activate()
        val slot = nextHalfHour()
        clock = slot + 10_000
        send(basal(20))
        val start = emulator.state.totalPulses
        assertEquals(start + 1, pulsesAt(slot + 15 * MINUTE))

        clock = slot + 20 * MINUTE
        send(tempBasal(0.0, 60))
        // The basal pulses of 30 and 45 minutes fall in the temp basal.
        clock = slot + 52 * MINUTE
        send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL))

        assertEquals(start + 1, pulsesAt(slot + 60 * MINUTE - 1))
        assertEquals(start + 2, pulsesAt(slot + 60 * MINUTE))
    }

    /**
     * The case of the basal correction of the Dash driver. A temp basal of 0.60 U/h, cancelled after 4.5 minutes before
     * its first pulse, gave nothing on a real Dash pod (2026-12-20), and the basal after it did not make it up. AAPS
     * counts 0.045 U for that time, so the pod is behind by more than half a pulse.
     */
    @Test
    fun `a temp basal cancelled before its first pulse gives nothing, and the basal does not make it up`() {
        activate()
        val slot = nextHalfHour()
        clock = slot + 10_000
        send(basal(20))
        val start = emulator.state.totalPulses

        clock = slot + 3 * MINUTE
        send(tempBasal(0.6, 60))
        clock = slot + 3 * MINUTE + 270_000
        send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL))
        assertEquals(start, emulator.state.totalPulses)

        // The basal gives its pulse at its own time, and no more.
        assertEquals(start, pulsesAt(slot + 15 * MINUTE - 1))
        assertEquals(start + 1, pulsesAt(slot + 15 * MINUTE))
    }

    @Test
    fun `a zero temp basal gives no pulse and a cancel ends it`() {
        activate()
        send(tempBasal(0.0, 60))
        assertEquals(0.0, emulator.snapshot(linkUp = false).tempBasal!!.absolute!!, 0.0001)
        val before = emulator.state.totalPulses
        clock += 20 * 60_000
        emulator.snapshot(linkUp = false)
        assertEquals(before, emulator.state.totalPulses)

        send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL))
        assertNull(emulator.snapshot(linkUp = false).tempBasal)
    }

    @Test
    fun `a suspend stops the basal and a basal program starts it again`() {
        activate()
        val suspended = send(SuspendDeliveryCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE).setBeepType(BeepType.SILENT).build()) as DefaultStatusResponse
        assertEquals(DeliveryStatus.SUSPENDED, suspended.deliveryStatus)
        assertTrue(emulator.snapshot(linkUp = false).suspended)

        val resumed = send(basal(50)) as DefaultStatusResponse
        assertEquals(DeliveryStatus.BASAL_ACTIVE, resumed.deliveryStatus)
        assertFalse(emulator.snapshot(linkUp = false).suspended)
    }

    @Test
    fun `the pod keeps the alerts the controller programs`() {
        activate()
        fun lowReservoir(enabled: Boolean, units: Int) = ProgramAlertsCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
            .setAlertConfigurations(
                listOf(
                    AlertConfiguration(
                        AlertType.LOW_RESERVOIR, enabled = enabled, durationInMinutes = 0, autoOff = false,
                        AlertTrigger.ReservoirVolumeTrigger((units * 10).toShort()), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX
                    ),
                    AlertConfiguration(
                        AlertType.EXPIRATION, enabled = true, durationInMinutes = 0, autoOff = false,
                        AlertTrigger.TimerTrigger(4000), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX3
                    )
                )
            ).build()
        val lowReservoirSlot = AlertType.LOW_RESERVOIR.index.toInt()
        val expirationSlot = AlertType.EXPIRATION.index.toInt()

        assertNotNull(send(lowReservoir(enabled = true, units = 20)))
        assertTrue(emulator.state.alertEnabled[lowReservoirSlot])
        assertEquals(200, emulator.state.alertTrigger[lowReservoirSlot])
        assertTrue(emulator.state.alertEnabled[expirationSlot])
        assertEquals(4000, emulator.state.alertTrigger[expirationSlot])

        assertNotNull(send(lowReservoir(enabled = false, units = 21)))
        assertFalse(emulator.state.alertEnabled[lowReservoirSlot])
        assertEquals(210, emulator.state.alertTrigger[lowReservoirSlot])
    }

    @Test
    fun `the activation reminder fires and clears after a saved state`() {
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            emulator = PodEmulator(now = { clock }, productId = productId)
            send(setUniqueId())
            send(expirationAlert(enabled = true, minutes = 5))
            send(bolus(52 * 0.05, PRIME_RATE))
            clock += 52_000
            val saved = emulator.saveState()
            emulator = PodEmulator(null, PodEmulator.restore(saved).state, now = { clock }, productId = productId)

            clock += 247_999
            assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
            clock += 1
            assertTrue(status().activeAlerts.contains(AlertType.EXPIRATION))
            assertEquals(5, emulator.state.alertMinutes[AlertType.EXPIRATION.index.toInt()])

            send(basal(50))
            val response = send(expirationAlert(enabled = false, minutes = 0)) as DefaultStatusResponse
            assertFalse(response.activeAlerts.contains(AlertType.EXPIRATION))
            clock += 60_000
            assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
        }
    }

    @Test
    fun `the activation reminder uses the programmed timer`() {
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            for (minutes in listOf<Short>(0, 1, 7)) {
                emulator = PodEmulator(now = { clock }, productId = productId)
                send(setUniqueId())
                send(expirationAlert(enabled = true, minutes = minutes))
                if (minutes > 0) {
                    clock += minutes * 60_000L - 1
                    assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
                    clock += 1
                }
                assertTrue(status().activeAlerts.contains(AlertType.EXPIRATION))
            }
        }
    }

    @Test
    fun `reprogramming the activation reminder replaces its timer`() {
        send(setUniqueId())
        send(expirationAlert(enabled = true, minutes = 1))
        clock += 30_000
        send(expirationAlert(enabled = true, minutes = 2))
        clock += 119_999
        assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
        clock += 1
        assertTrue(status().activeAlerts.contains(AlertType.EXPIRATION))
    }

    @Test
    fun `disabling the activation reminder before its timer prevents it firing`() {
        send(setUniqueId())
        send(expirationAlert(enabled = true, minutes = 5))
        send(expirationAlert(enabled = false, minutes = 0))
        clock += 360_000
        assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
    }

    @Test
    fun `an expiration alert set after activation is not an activation reminder`() {
        activate()
        send(expirationAlert(enabled = true, minutes = 5))
        clock += 360_000
        assertFalse(status().activeAlerts.contains(AlertType.EXPIRATION))
    }

    @Test
    fun `a lost command gives no answer and the pod does nothing`() {
        activate()
        val last = emulator.state.lastProgrammingSequence
        assertTrue(emulator.loseCommand(EmulatedCommand.BOLUS_START))

        assertNull(send(bolus(0.5)))
        assertFalse(emulator.snapshot(linkUp = false).bolusRunning)
        assertEquals(last, status().sequenceNumberOfLastProgrammingCommand.toInt())
        // Only the next one is lost.
        assertNotNull(send(bolus(0.5)))
    }

    @Test
    fun `a lost answer gives no answer but the pod ran the command and its status says so`() {
        activate()
        assertTrue(emulator.loseAnswer(EmulatedCommand.TEMP_BASAL_START))
        val command = tempBasal(1.0, 30)

        assertNull(send(command))
        assertNotNull(emulator.snapshot(linkUp = false).tempBasal)
        assertEquals(command.sequenceNumber.toInt(), status().sequenceNumberOfLastProgrammingCommand.toInt())
    }

    @Test
    fun `lost answers are used in the order they were set`() {
        activate()
        emulator.loseAnswer(EmulatedCommand.TEMP_BASAL_STOP)
        emulator.loseAnswer(EmulatedCommand.STATUS)
        send(tempBasal(1.0, 30))

        // The status answer waits for the cancel answer before it.
        assertNotNull(send(statusCommand()))
        assertNull(send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL)))
        assertNull(send(statusCommand()))
        assertNotNull(send(statusCommand()))
    }

    @Test
    fun `an occlusion is a pod fault and every command gets the fault answer`() {
        activate()
        send(tempBasal(1.0, 30))
        assertTrue(emulator.raise(EmulatedAlarm.OCCLUSION))

        val fault = send(statusCommand()) as AlarmStatusResponse
        assertEquals(PodStatus.ALARM, fault.podStatus)
        assertEquals(AlarmType.ALARM_OCCLUDED, fault.alarmType)
        assertEquals(DeliveryStatus.SUSPENDED, fault.deliveryStatus)
        assertTrue(fault.occlusionAlarm)
        assertNull(emulator.snapshot(linkUp = false).tempBasal)
        // A pod with a fault takes no bolus.
        assertTrue(send(bolus(0.5)) is AlarmStatusResponse)
        assertTrue(emulator.snapshot(linkUp = false).boluses.isEmpty())
    }

    @Test
    fun `a bolus the pod stops gives a fault and counts the pulses it gave`() {
        activate()
        assertTrue(emulator.stopNextBolusAt(0.5))
        send(bolus(2.0))
        clock += 60_000

        val fault = send(statusCommand()) as AlarmStatusResponse
        assertEquals(AlarmType.ALARM_OCCLUDED, fault.alarmType)
        assertEquals(30, fault.bolusPulsesRemaining.toInt())
        assertEquals(0.5, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
    }

    @Test
    fun `an empty reservoir is a pod fault`() {
        activate()
        assertTrue(emulator.raise(EmulatedAlarm.EMPTY_RESERVOIR))
        assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, (send(statusCommand()) as AlarmStatusResponse).alarmType)
    }

    @Test
    fun `a pod reports no battery and no alarm before it runs`() {
        assertFalse(emulator.raise(EmulatedAlarm.OCCLUSION))
        activate()
        assertFalse(emulator.raise(EmulatedAlarm.LOW_BATTERY))
        assertNull(emulator.snapshot(linkUp = false).battery)
    }

    @Test
    fun `a deactivated pod answers once and then no more`() {
        activate()
        val status = send(DeactivateCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE).build()) as DefaultStatusResponse
        assertEquals(PodStatus.DEACTIVATED, status.podStatus)
        assertNull(send(statusCommand()))
        assertNull(send(GetStatusCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
            .setStatusResponseType(ResponseType.StatusResponseType.ALARM_STATUS).build()))
    }

    @Test
    fun `a deactivated Omnipod 5 rejects an alarm status read`() {
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        val status = send(DeactivateCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE).build()) as DefaultStatusResponse
        assertEquals(PodStatus.DEACTIVATED, status.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, status.deliveryStatus)

        val alarmStatus = GetStatusCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
            .setStatusResponseType(ResponseType.StatusResponseType.ALARM_STATUS).build()
        val answer = send(alarmStatus) as NakResponse
        // Omnipod 5 R1, firmware 12.0.2, 2026-11-30.
        assertContentEquals(byteArrayOf(0x06, 0x03, 0x13, 0x00, 0x0f), answer.encoded)
        assertEquals(NakErrorType.ILLEGAL_CMD_STATE, answer.nakErrorType)
        assertEquals(AlarmType.NONE, answer.alarmType)
        assertEquals(PodStatus.DEACTIVATED, answer.podStatus)
        assertNull(send(statusCommand()))
        assertNull(send(bolus(0.5)))
    }

    @Test
    fun `an Omnipod 5 pod with a fault answers the deactivation with its alarm status`() {
        // As a real pod with fault 0x31 did (firmware 7.5.1, 2026-12-16, RealO5PodResponseTest).
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        assertTrue(emulator.raise(EmulatedAlarm.OCCLUSION))
        val number = next()

        val answer = send(DeactivateCommand.Builder().setUniqueId(ID).setSequenceNumber(number).setNonce(NONCE).build()) as AlarmStatusResponse

        assertEquals(PodStatus.DEACTIVATED, answer.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, answer.deliveryStatus)
        assertEquals(AlarmType.ALARM_OCCLUDED, answer.alarmType)
        assertEquals(number, answer.sequenceNumberOfLastProgrammingCommand)
        assertNull(send(statusCommand()))
    }

    @Test
    fun `a Dash pod with a fault answers the deactivation with the default status`() {
        // UNVERIFIED: no deactivation of a real Dash pod with a fault was logged.
        activate()
        assertTrue(emulator.raise(EmulatedAlarm.OCCLUSION))

        val answer = send(DeactivateCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE).build()) as DefaultStatusResponse

        assertEquals(PodStatus.DEACTIVATED, answer.podStatus)
    }

    @Test
    fun `an Omnipod 5 pod stops with a fault when a temp basal comes while another one runs`() {
        // As a real pod did (firmware 7.5.1, 2026-12-16, RealO5PodResponseTest): no NAK, the pod stops for good.
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        send(tempBasal(0.0, 120))
        val before = status()
        assertEquals(DeliveryStatus.TEMP_BASAL_ACTIVE, before.deliveryStatus)
        clock += 7 * 60_000

        val fault = send(tempBasal(0.85, 30)) as AlarmStatusResponse

        assertEquals(PodStatus.ALARM, fault.podStatus)
        assertEquals(AlarmType.ALARM_ILLEGAL_PUMP_STATE, fault.alarmType)
        assertEquals(DeliveryStatus.SUSPENDED, fault.deliveryStatus)
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, fault.podStatusWhenAlarmOccurred)
        assertEquals(fault.minutesSinceActivation, fault.alarmTime)
        // The command that made the fault is not the last programming command the pod took.
        assertEquals(before.sequenceNumberOfLastProgrammingCommand, fault.sequenceNumberOfLastProgrammingCommand)
        assertNull(emulator.snapshot(linkUp = false).tempBasal)
        assertTrue(send(statusCommand()) is AlarmStatusResponse)
    }

    @Test
    fun `an Omnipod 5 pod takes a temp basal after the one before has ended or was cancelled`() {
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        send(tempBasal(1.0, 30))
        clock += 31 * 60_000
        assertEquals(DeliveryStatus.TEMP_BASAL_ACTIVE, (send(tempBasal(1.5, 30)) as DefaultStatusResponse).deliveryStatus)

        send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL))
        assertEquals(DeliveryStatus.TEMP_BASAL_ACTIVE, (send(tempBasal(0.5, 30)) as DefaultStatusResponse).deliveryStatus)
    }

    @Test
    fun `a Dash pod refuses a temp basal while another one runs`() {
        // UNVERIFIED: not sent to a real Dash pod. An Omnipod 5 pod stops with a fault, see above.
        activate()
        send(tempBasal(1.0, 30))

        val answer = send(tempBasal(1.5, 30)) as NakResponse

        assertEquals(NakErrorType.ILLEGAL_CMD_STATE, answer.nakErrorType)
        assertEquals(1.0, emulator.snapshot(linkUp = false).tempBasal?.absolute)
    }

    @Test
    fun `a saved pod goes on with its bolus when it is read back`() {
        activate()
        send(bolus(2.0))
        clock += 10_000
        val saved = emulator.saveState()

        clock += 100_000
        val restored = PodEmulator(null, PodEmulator.restore(saved).state, now = { clock })
        val state = restored.snapshot(linkUp = false)
        assertFalse(state.bolusRunning)
        assertEquals(2.0, state.boluses.single(), 0.0001)
    }

    @Test
    fun `a new pod has a new address and is not paired`() {
        activate()
        emulator.paired(ByteArray(16))
        val old = emulator.state.address

        emulator.replaceWithNewPod()

        assertFalse(emulator.state.paired)
        assertTrue(emulator.state.address != old)
        assertNull(emulator.snapshot(linkUp = false).basal)
    }

    // ---- Helpers -------------------------------------------------------------------------------------------------

    private fun next(): Short = (sequence++ and 0x0f).toShort()

    /** The total pulse count of the pod at [at], read with a status command as the driver reads it. */
    private fun pulsesAt(at: Long): Int {
        clock = at
        return status().totalPulsesDelivered.toInt()
    }

    /** The start of the next half hour of the phone's day, as the driver counts the half hours of a basal program. */
    private fun nextHalfHour(): Long {
        val local = localDateTimeAt(clock)
        val intoHalfHour = ((local.minute % 30) * 60 + local.second) * 1000L + clock % 1000
        return clock - intoHalfHour + 30 * MINUTE
    }

    /** Sends [command] as the driver encodes it and reads the answer as the driver does, without the envelope. */
    private fun send(command: Command): Response? =
        emulator.handleCommand(command.encoded)?.let { ResponseUtil.parseResponse(it.copyOfRange(6, it.size - 2)) }

    private fun status(): DefaultStatusResponse = send(statusCommand()) as DefaultStatusResponse

    private fun statusCommand() = GetStatusCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
        .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).build()

    private fun setUniqueId() = SetUniqueIdCommand.Builder().setSequenceNumber(next()).setUniqueId(ID)
        .setLotNumber(emulator.state.lotNumber).setPodSequenceNumber(emulator.state.podSequenceNumber)
        .setInitializationTime(clock).build()

    private fun bolus(units: Double, rate: Byte = BOLUS_RATE) = ProgramBolusCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
        .setNonce(NONCE).setNumberOfUnits(units).setDelayBetweenPulsesInEighthSeconds(rate)
        .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0)).build()

    private fun basal(hundredths: Int) = ProgramBasalCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
        .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
        .setBasalProgram(BasalProgram(listOf(BasalProgram.Segment(0, 48, hundredths))))
        .setCurrentTime(clock).build()

    private fun tempBasal(rate: Double, minutes: Short) = ProgramTempBasalCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
        .setNonce(NONCE).setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
        .setRateInUnitsPerHour(rate).setDurationInMinutes(minutes).build()

    private fun stop(type: StopDeliveryCommand.DeliveryType) = StopDeliveryCommand.Builder().setUniqueId(ID).setSequenceNumber(next())
        .setNonce(NONCE).setDeliveryType(type).setBeepType(BeepType.SILENT).build()

    private fun expirationAlert(enabled: Boolean, minutes: Short) = ProgramAlertsCommand.Builder()
        .setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
        .setAlertConfigurations(
            listOf(
                AlertConfiguration(
                    AlertType.EXPIRATION, enabled = enabled, durationInMinutes = 55, autoOff = false,
                    AlertTrigger.TimerTrigger(minutes), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX5
                )
            )
        ).build()

    /** The commands of the activation wizard, with the pod's own priming times. */
    private fun activate(basalHundredths: Int = 50) {
        send(setUniqueId())
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 52_000
        send(basal(basalHundredths))
        send(bolus(10 * 0.05, PRIME_RATE))
        clock += 10_000
        assertEquals(PodStatus.RUNNING_ABOVE_MIN_VOLUME, status().podStatus)
    }

    private companion object {

        const val ID = 0x02420001
        const val MINUTE = 60_000L
        const val NONCE = 1229869870

        /** Eighths of a second between two pulses, as the pod reports them: 2 s for a bolus, 1 s for the priming. */
        const val BOLUS_RATE: Byte = 16
        const val PRIME_RATE: Byte = 8
    }
}
