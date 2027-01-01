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
import app.aaps.pump.omnipod.common.bledriver.pod.command.SilenceAlertsCommand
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
        assertEquals(24, basal.size)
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
    fun `the basal pulses come on the half hours of the basal program at each tenth tenth pulse`() {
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
    fun `the basal timer goes on during a temp basal without its pulses and after a cancel gives the next one in its own time`() {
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
    fun `a temp basal cancelled before its first pulse gives nothing and the basal does not make it up`() {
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
    fun `the expiry alerts come in the pod minutes of a real Dash pod`() {
        // As the real pod of 2026-12-20 to 2026-12-24 (firmware 4.10.0): the triggers and the duration that AAPS sent in
        // pod minute 3, and the first pod minute with each alert. See `PodEmulator.settleAlerts`.
        activate()
        val activatedAt = emulator.state.activatedAt
        clock = activatedAt + 3 * MINUTE
        send(expiryAlerts(reminder = 4076, expiration = 4316, expirationDuration = 420, imminent = 4736))
        fun alertsAt(minute: Int): Set<AlertType> {
            clock = activatedAt + minute * MINUTE
            return status().activeAlerts
        }

        assertEquals(emptySet(), alertsAt(4078))
        assertEquals(setOf(AlertType.USER_SET_EXPIRATION), alertsAt(4079))
        send(silence(AlertType.USER_SET_EXPIRATION))
        assertEquals(emptySet(), alertsAt(4318))
        assertEquals(setOf(AlertType.EXPIRATION), alertsAt(4319))
        assertEquals(setOf(AlertType.EXPIRATION), alertsAt(4738))
        assertEquals(setOf(AlertType.EXPIRATION_IMMINENT), alertsAt(4739))
        assertEquals(setOf(AlertType.EXPIRATION_IMMINENT), alertsAt(4784))
    }

    @Test
    fun `an expiry alert that was silenced does not come back and a pod with a fault fires no new one`() {
        activate()
        send(expiryAlerts(reminder = 10, expiration = 100, expirationDuration = 0, imminent = 200))
        clock += 20 * MINUTE
        assertEquals(setOf(AlertType.USER_SET_EXPIRATION), status().activeAlerts)
        send(silence(AlertType.USER_SET_EXPIRATION))
        clock += 20 * MINUTE
        assertEquals(emptySet(), status().activeAlerts)

        assertTrue(emulator.raise(EmulatedAlarm.OCCLUSION))
        clock += 200 * MINUTE
        assertEquals(emptySet(), (send(statusCommand()) as AlarmStatusResponse).activeAlerts)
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
    fun `only insulin commands and a stop and a deactivation need a signature`() {
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)

        for (command in listOf(bolus(0.5), tempBasal(1.0, 30), basal(50), stop(StopDeliveryCommand.DeliveryType.ALL), deactivate()))
            assertTrue(emulator.needsSignature(command.encoded), "$command")
        for (command in listOf(statusCommand(), setUniqueId()))
            assertFalse(emulator.needsSignature(command.encoded), "$command")
    }

    @Test
    fun `an Omnipod 5 pod with a blockage during a bolus answers as a real one`() {
        // The real pod of 2026-12-31 (firmware 9.0.2): a blockage after 81 of 400 pulses. The last 2 bytes differ for each pod.
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        val state = emulator.state
        state.basalTimer = null
        state.reservoirPulses = 2000
        state.totalPulses = 68
        state.activatedAt = clock - 21 * MINUTE - 30_000
        assertTrue(emulator.stopNextBolusAt(4.05))
        sequence = 10
        send(bolus(20.0))

        clock = state.activatedAt + 26 * MINUTE
        val toStop = send(stop(StopDeliveryCommand.DeliveryType.BOLUS)) as AlarmStatusResponse
        assertEquals("0216020d00013f0a009514001803ff001a0000580000", toStop.encoded.copyOf(22).toHexString())
        assertEquals(4.05, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)

        clock = state.activatedAt + 31 * MINUTE
        sequence = 15
        val toDeactivation = send(deactivate()) as AlarmStatusResponse
        assertEquals("0216020f00013f0f009514001803ff001f0000580000", toDeactivation.encoded.copyOf(22).toHexString())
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
        assertFalse(fault.occlusionAlarm)
        assertFalse(fault.immediateBolusWhenAlarmOccurred)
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
        assertTrue(fault.immediateBolusWhenAlarmOccurred)
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, fault.podStatusWhenAlarmOccurred)
        assertEquals(30, fault.bolusPulsesRemaining.toInt())
        assertEquals(0.5, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
    }

    @Test
    fun `a pod that resets with a fault answers as a real Dash pod`() {
        // The status bytes of a public fault report (nightscout/Trio#1259). The last 2 bytes differ for each pod.
        activate()
        emulator.state.reservoirPulses = 2000
        emulator.state.activatedAt = clock - 1334 * MINUTE
        assertTrue(emulator.resetWithFault())

        val answer = send(statusCommand()) as AlarmStatusResponse

        assertEquals("0216020d00000000000010000003ff00000000880000", answer.encoded.copyOf(22).toHexString())
    }

    @Test
    fun `a reset during a bolus hides the bolus and the emulator still knows what the pod gave`() {
        activate()
        send(bolus(2.0))
        clock += 20_000
        assertTrue(emulator.resetWithFault(alarmType = 0x22, bolusPulsesLeft = 0x7ff))

        val answer = send(statusCommand()) as AlarmStatusResponse

        assertEquals(0, answer.totalPulsesDelivered.toInt())
        assertEquals(0, answer.sequenceNumberOfLastProgrammingCommand.toInt())
        assertEquals(0x7ff, answer.bolusPulsesRemaining.toInt())
        assertEquals(0.5, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
    }

    @Test
    fun `an empty reservoir is a pod fault`() {
        activate()
        assertTrue(emulator.raise(EmulatedAlarm.EMPTY_RESERVOIR))
        assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, (send(statusCommand()) as AlarmStatusResponse).alarmType)
    }

    @Test
    fun `a pod gives 80 more pulses after it reports 0 and then stops with the fault empty reservoir`() {
        // As a real Dash pod. A real Omnipod 5 pod did the same with 51 pulses: see `EmulatedPodState.PULSES_AFTER_ZERO`.
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            emulator = PodEmulator(now = { clock }, productId = productId)
            clock = nextHalfHour() - 62_000 // the activation takes 62 s
            activate()
            emulator.state.reservoirPulses = 20
            val start = clock
            send(basal(1000)) // a pulse each 18 s
            val before = emulator.state.totalPulses

            clock = start + 20 * 18_000
            val zero = status()
            assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, zero.podStatus)
            assertEquals(DeliveryStatus.BASAL_ACTIVE, zero.deliveryStatus)
            assertEquals(0, zero.reservoirPulsesRemaining.toInt())
            assertEquals(before + 99, pulsesAt(start + 30 * MINUTE - 1))

            clock = start + 45 * MINUTE
            val fault = send(statusCommand()) as AlarmStatusResponse
            assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, fault.alarmType)
            assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, fault.podStatusWhenAlarmOccurred)
            assertEquals(before + 100, fault.totalPulsesDelivered.toInt())
            assertEquals(0, fault.reservoirPulsesRemaining.toInt())
            // The pod says when it stopped, not when AAPS asked.
            assertEquals(15, fault.minutesSinceActivation - fault.alarmTime)
        }
    }

    @Test
    fun `a bolus that empties the pod counts the pulses it gave`() {
        activate()
        emulator.state.reservoirPulses = 0
        emulator.state.pulsesAfterZero = 10
        send(bolus(2.0))
        clock += 5 * MINUTE

        val fault = send(statusCommand()) as AlarmStatusResponse
        assertEquals(AlarmType.ALARM_EMPTY_RESERVOIR, fault.alarmType)
        assertEquals(30, fault.bolusPulsesRemaining.toInt())
        assertEquals(0.5, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
    }

    @Test
    fun `an empty Dash pod answers a bolus and the deactivation as a real one`() {
        // The answers of the real pod of 2026-12-24 (firmware 4.10.0, `RealDashPodResponseTest`). AAPS did not know of the
        // fault when it sent the bolus.
        activate()
        val state = emulator.state
        state.totalPulses = 2212
        state.activeAlerts = AlertType.EXPIRATION_IMMINENT.value.toInt()
        state.lastProgrammingSequence = 0
        state.activatedAt = clock - 4772 * MINUTE
        assertTrue(emulator.raise(EmulatedAlarm.EMPTY_RESERVOIR))

        clock += 12 * MINUTE
        val toBolus = send(bolus(0.5)) as AlarmStatusResponse
        assertEquals("0216020d0000000008a41812a4000012b00400090000cb07", toBolus.encoded.toHexString())
        assertTrue(emulator.snapshot(linkUp = false).boluses.isEmpty())

        clock += 4 * MINUTE
        sequence = 14
        val toDeactivation = send(deactivate()) as AlarmStatusResponse
        assertEquals("0216020f0000000e08a41812a4000012b4040009000007cb", toDeactivation.encoded.toHexString())
    }

    @Test
    fun `an empty Omnipod 5 pod answers as a real one`() {
        // The answer of the real pod of 2026-12-28 to a temp basal cancel. The last 3 bytes are not as on that pod: see
        // `PodEmulator.alarmStatus`.
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        val state = emulator.state
        state.totalPulses = 1946
        state.activeAlerts = AlertType.EXPIRATION_IMMINENT.value.toInt()
        state.lastProgrammingSequence = 14
        state.activatedAt = clock - 4756 * MINUTE
        assertTrue(emulator.raise(EmulatedAlarm.EMPTY_RESERVOIR))

        clock += 44 * MINUTE
        val answer = send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL)) as AlarmStatusResponse

        // It is minute 4800 now, and the pod keeps its first fault.
        assertEquals("0216020d0000000e079a181294000012c004000900", answer.encoded.copyOf(21).toHexString())
    }

    @Test
    fun `a pod stops at 80 hours with the answer of a real Dash pod`() {
        // The real pod of 2026-12-12 (firmware 4.10.0, `RealDashPodResponseTest`). The last 2 bytes differ for each pod.
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            emulator = PodEmulator(now = { clock }, productId = productId)
            activate()
            val state = emulator.state
            state.basalTimer = null
            val end = state.activatedAt + 4800 * MINUTE
            clock = end - 1
            state.reservoirPulses = 116
            state.totalPulses = 3522
            state.activeAlerts = AlertType.EXPIRATION_IMMINENT.value.toInt() or (AlertType.EXPIRATION.value.toInt() and 0xff)
            state.lastProgrammingSequence = 14
            assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, status().podStatus)

            clock = end + 3 * MINUTE
            val fault = send(stop(StopDeliveryCommand.DeliveryType.TEMP_BASAL)) as AlarmStatusResponse

            assertEquals(AlarmType.ALARM_PUMP_EXPIRED, fault.alarmType)
            assertEquals("0216020d0000000e0dc21c12c0007412c38400090000", fault.encoded.copyOf(22).toHexString())
        }
    }

    @Test
    fun `a Dash pod that stopped at 80 hours answers a status read and the deactivation as a real one`() {
        // The real pod of 2026-11-22 (firmware 11.7.0), see `PodEmulator.settle`. The last 2 bytes differ for each pod.
        activate()
        val state = emulator.state
        state.basalTimer = null
        clock = state.activatedAt + 4800 * MINUTE
        state.reservoirPulses = 380
        state.totalPulses = 2361
        state.activeAlerts = 0
        state.alertFiresAt.fill(0)
        state.lastProgrammingSequence = 2

        val toStatus = send(statusCommand()) as AlarmStatusResponse
        assertEquals("0216020d0000000209391c12c0017c12c00000090000", toStatus.encoded.copyOf(22).toHexString())

        sequence = 11
        val toDeactivation = send(deactivate()) as AlarmStatusResponse
        // Byte 21 is not as on that pod: see `PodEmulator.alarmStatus`.
        assertEquals("0216020f0000000b09391c12c0017c12c000000900", toDeactivation.encoded.copyOf(21).toHexString())
    }

    @Test
    fun `an Omnipod 5 pod stops at 80 hours with the answer of a real one`() {
        // The real pod of 2026-11-05 (firmware 12.0.2), see `PodEmulator.settle`. The last 2 bytes differ for each pod.
        emulator = PodEmulator(now = { clock }, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5)
        activate()
        val state = emulator.state
        state.basalTimer = null
        clock = state.activatedAt + 4800 * MINUTE
        state.reservoirPulses = 177
        state.totalPulses = 2143
        state.activeAlerts = 0
        state.alertFiresAt.fill(0)
        state.lastProgrammingSequence = 11

        val fault = send(statusCommand()) as AlarmStatusResponse

        assertEquals(AlarmType.ALARM_PUMP_EXPIRED, fault.alarmType)
        assertEquals("0216020d0000000b085f1c12c000b112c00000090000", fault.encoded.copyOf(22).toHexString())
    }

    @Test
    fun `a pod gives no basal and no bolus after 80 hours`() {
        activate()
        val state = emulator.state
        state.basalTimer = null // else the basal empties the pod before
        clock = state.activatedAt + 4799 * MINUTE + 50_000
        send(basal(1000)) // a pulse each 18 s
        val before = state.totalPulses
        send(bolus(2.0)) // 40 pulses, one each 2 s: 5 before the end

        clock += 60 * MINUTE
        val fault = send(statusCommand()) as AlarmStatusResponse

        assertEquals(4800, fault.alarmTime.toInt())
        assertEquals(35, fault.bolusPulsesRemaining.toInt())
        assertTrue(fault.immediateBolusWhenAlarmOccurred)
        assertTrue(fault.totalPulsesDelivered - before in 5..6) // with the basal pulse that can come in these 10 s
    }

    @Test
    fun `the low reservoir alert comes with the pulse that reaches its limit`() {
        activate()
        send(lowReservoirAlert(units = 46)) // 920 pulses
        emulator.state.basalTimer = null
        emulator.state.reservoirPulses = 930
        val start = clock
        send(bolus(2.0)) // a pulse each 2 s
        clock = start + 19_999
        assertEquals(emptySet(), status().activeAlerts)
        clock = start + 20_000
        assertEquals(setOf(AlertType.LOW_RESERVOIR), status().activeAlerts)
        assertEquals(920, emulator.state.reservoirPulses)
        val slot = AlertType.LOW_RESERVOIR.index.toInt()
        assertEquals(((start + 20_000 - emulator.state.activatedAt) / MINUTE).toInt(), emulator.state.alertMinutes[slot])

        // A silence ends it and clears its minute, and it does not come back with less insulin.
        send(silence(AlertType.LOW_RESERVOIR))
        clock += 10 * MINUTE
        assertEquals(emptySet(), status().activeAlerts)
        assertEquals(0, emulator.state.alertMinutes[slot])
    }

    @Test
    fun `a low reservoir alert set under its limit comes in the status after its command`() {
        // As the real Omnipod 5 pod of 2026-12-27: 836 pulses left, limit 920.
        activate()
        emulator.state.reservoirPulses = 836
        val minute = ((clock - emulator.state.activatedAt) / MINUTE).toInt()

        assertEquals(emptySet(), (send(lowReservoirAlert(units = 46)) as DefaultStatusResponse).activeAlerts)
        clock += MINUTE
        assertEquals(setOf(AlertType.LOW_RESERVOIR), status().activeAlerts)
        assertEquals(minute, emulator.state.alertMinutes[AlertType.LOW_RESERVOIR.index.toInt()])

        send(silence(AlertType.LOW_RESERVOIR))
        assertEquals(emptySet(), status().activeAlerts)
        send(lowReservoirAlert(units = 46))
        assertEquals(setOf(AlertType.LOW_RESERVOIR), status().activeAlerts)
        send(lowReservoirAlert(units = 46, enabled = false))
        assertEquals(emptySet(), status().activeAlerts)
    }

    @Test
    fun `an alert that ends by itself keeps its minute and a silenced one does not`() {
        // As the real Omnipod 5 pod of 2026-12-27 and 2026-12-28, in status page 1.
        activate()
        val from = ((clock - emulator.state.activatedAt) / MINUTE).toInt()
        send(expiryAlerts(reminder = 10, expiration = 20, expirationDuration = 30, imminent = 60))
        clock += 11 * MINUTE
        assertEquals(from + 10, emulator.state.also { status() }.alertMinutes[AlertType.USER_SET_EXPIRATION.index.toInt()])
        send(silence(AlertType.USER_SET_EXPIRATION))
        clock += 50 * MINUTE

        assertEquals(setOf(AlertType.EXPIRATION_IMMINENT), status().activeAlerts)
        val minutes = emulator.state.alertMinutes
        assertEquals(0, minutes[AlertType.USER_SET_EXPIRATION.index.toInt()])
        assertEquals(from + 20, minutes[AlertType.EXPIRATION.index.toInt()])
        assertEquals(from + 60, minutes[AlertType.EXPIRATION_IMMINENT.index.toInt()])
    }

    @Test
    fun `a pod that waited too long answers as a real one`() {
        // The answers of a real Dash pod that woke up about 9 hours before (2026-12-26). It got its id in command 2. The last
        // 2 bytes of the alarm status differ for each pod.
        assertTrue(emulator.waitTooLongWithActivation(minutes = 539))
        val version = send(GetVersionCommand.Builder().setSequenceNumber(next()).setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID).build()) as VersionResponse
        assertEquals(PodStatus.LUMP_OF_COAL, version.podStatus)
        sequence = 2
        assertEquals(PodStatus.LUMP_OF_COAL, (send(setUniqueId()) as SetUniqueIdResponse).podStatus)
        assertFalse(emulator.waitTooLongWithActivation())

        val toAlerts = send(expirationAlert(enabled = true, minutes = 5)) as AlarmStatusResponse
        assertEquals("0216020e00000002000000000003ff021b8000000000", toAlerts.encoded.copyOf(22).toHexString())
        val toPriming = send(bolus(52 * 0.05, PRIME_RATE)) as AlarmStatusResponse
        assertEquals("0216020e00000002000000000003ff021b8000000000", toPriming.encoded.copyOf(22).toHexString())

        clock += 46 * MINUTE
        assertEquals("1d0e00001000400927ff", status().encoded.toHexString())
    }

    @Test
    fun `the activation takes too long when its timer ends before the pod runs`() {
        send(setUniqueId())
        send(expirationAlert(enabled = true, minutes = 5)) // and a duration of 55 minutes
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 60 * MINUTE - 1
        assertEquals(PodStatus.CLUTCH_DRIVE_ENGAGED, status().podStatus)
        clock += 1
        val late = status()
        assertEquals(PodStatus.LUMP_OF_COAL, late.podStatus)
        assertEquals(DeliveryStatus.SUSPENDED, late.deliveryStatus)
        assertEquals(setOf(AlertType.EXPIRATION), late.activeAlerts)
        assertTrue(send(basal(50)) is AlarmStatusResponse)

        val answer = send(deactivate()) as AlarmStatusResponse
        assertEquals(PodStatus.DEACTIVATED, answer.podStatus)
        assertEquals(AlarmType.NONE, answer.alarmType)
    }

    @Test
    fun `a running pod does not wait for its activation`() {
        activate()
        assertFalse(emulator.waitTooLongWithActivation())
        send(expiryAlerts(reminder = 10, expiration = 20, expirationDuration = 30, imminent = 60))
        clock += 55 * MINUTE
        assertEquals(PodStatus.RUNNING_BELOW_MIN_VOLUME, status().podStatus)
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
    fun `a pod with a fault answers the deactivation with its alarm status`() {
        // As a real Omnipod 5 pod with fault 0x31 did (firmware 7.5.1, 2026-12-16, RealO5PodResponseTest), and a real Dash
        // pod with fault 0x18 (firmware 4.10.0, 2026-12-24, RealDashPodResponseTest).
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            emulator = PodEmulator(now = { clock }, productId = productId)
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
    fun `a bolus while another one runs stops the pod with a fault`() {
        // From a field report of a real Dash pod (LoopKit/pod#38). UNVERIFIED for an Omnipod 5 pod.
        for (productId in listOf(PodEmulator.PRODUCT_ID_DASH, PodEmulator.PRODUCT_ID_OMNIPOD_5)) {
            emulator = PodEmulator(now = { clock }, productId = productId)
            activate()
            send(bolus(2.0))
            clock += 20_000
            val before = status()

            val fault = send(bolus(1.0)) as AlarmStatusResponse

            assertEquals(PodStatus.ALARM, fault.podStatus)
            assertEquals(AlarmType.ALARM_ILLEGAL_PUMP_STATE, fault.alarmType)
            assertEquals(DeliveryStatus.SUSPENDED, fault.deliveryStatus)
            assertTrue(fault.immediateBolusWhenAlarmOccurred)
            assertTrue(before.bolusPulsesRemaining > 0)
            assertEquals(before.bolusPulsesRemaining, fault.bolusPulsesRemaining)
            assertEquals(before.totalPulsesDelivered, fault.totalPulsesDelivered)
            // The command that made the fault is not the last programming command the pod took.
            assertEquals(before.sequenceNumberOfLastProgrammingCommand, fault.sequenceNumberOfLastProgrammingCommand)
            // Only the pulses of the first bolus that were given.
            assertEquals(2.0 - before.bolusPulsesRemaining * 0.05, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
        }
    }

    @Test
    fun `a bolus during the cannula step stops the pod with a fault`() {
        send(setUniqueId())
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 52_000
        send(basal(50))
        send(bolus(52 * 0.05, PRIME_RATE))
        clock += 15_000

        val fault = send(bolus(52 * 0.05, PRIME_RATE)) as AlarmStatusResponse

        // The numbers of the real Dash pod: 15 s into a bolus of 52 pulses, 37 pulses not given.
        assertEquals(AlarmType.ALARM_ILLEGAL_PUMP_STATE, fault.alarmType)
        assertEquals(37, fault.bolusPulsesRemaining.toInt())
        assertTrue(emulator.snapshot(linkUp = false).boluses.isEmpty())
    }

    @Test
    fun `a pod takes a bolus after the one before has ended`() {
        activate()
        send(bolus(1.0))
        clock += 60_000
        assertEquals(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE, (send(bolus(0.5)) as DefaultStatusResponse).deliveryStatus)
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
    fun `the pod is saved after each change and before its answer`() {
        val saved = mutableListOf<String>()
        emulator = PodEmulator(now = { clock }, save = { saved += it })
        fun lastSaved() = PodEmulator.restore(saved.last().encodeToByteArray()).state
        fun assertSaved(what: String, change: () -> Unit) {
            val before = saved.size
            change()
            assertTrue(saved.size > before, what)
        }

        assertSaved("pairing") { emulator.paired(ByteArray(16) { 1 }) }
        assertTrue(lastSaved().paired)
        assertSaved("session number") { assertTrue(emulator.takeSessionNumber(7)) }
        assertEquals(7, lastSaved().sessionNumber)
        activate()
        // The driver gets no answer, but the pod ran the command and is saved with it.
        emulator.loseAnswer(EmulatedCommand.BOLUS_START)
        assertSaved("bolus") { assertNull(send(bolus(2.0))) }
        assertEquals(40, lastSaved().bolus?.pulses)
        assertSaved("alarm") { assertTrue(emulator.raise(EmulatedAlarm.OCCLUSION)) }
        assertTrue(lastSaved().faulted)
        assertSaved("new pod") { emulator.replaceWithNewPod() }
        assertEquals(emulator.state.address, lastSaved().address)
        assertFalse(lastSaved().paired)
    }

    @Test
    fun `a reset and a late activation are saved`() {
        var saved = ""
        emulator = PodEmulator(now = { clock }, save = { saved = it })
        activate()
        assertTrue(emulator.resetWithFault())
        assertEquals(0, PodEmulator.restore(saved.encodeToByteArray()).state.totalPulses)

        emulator.replaceWithNewPod()
        assertTrue(emulator.waitTooLongWithActivation())
        assertEquals(EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED, PodEmulator.restore(saved.encodeToByteArray()).state.podStatus)
    }

    @Test
    fun `after an app start the pod goes on when the driver knows it`() {
        var saved = ""
        emulator = PodEmulator(now = { clock }, save = { saved = it })
        activate()
        send(bolus(2.0))
        val address = emulator.state.address

        // The bolus takes 80 s. The app is off for 20 s of it.
        clock += 20_000
        emulator = PodEmulator.savedOrNew(saved, address, now = { clock }) { saved = it }

        assertEquals(address, emulator.state.address)
        assertEquals(30, status().bolusPulsesRemaining.toInt())
        clock += 60_000
        assertEquals(DeliveryStatus.BASAL_ACTIVE, status().deliveryStatus)
        assertEquals(2.0, emulator.snapshot(linkUp = false).boluses.single(), 0.0001)
        // It is saved from here on too.
        assertEquals(2.0, PodEmulator.restore(saved.encodeToByteArray()).state.deliveredBoluses.single(), 0.0001)
    }

    /** As when the user installs an older build after a newer one. */
    @Test
    fun `a saved pod with a field that this build does not know is the same pod`() {
        var saved = ""
        emulator = PodEmulator(now = { clock }, save = { saved = it })
        activate()
        val address = emulator.state.address
        val fromNewerBuild = saved.replaceFirst("{", """{"fieldOfANewerBuild":{"a":[1]},""")

        val pod = PodEmulator.savedOrNew(fromNewerBuild, address, now = { clock }) { }.state

        assertEquals(address, pod.address)
        assertTrue(pod.running)
    }

    @Test
    fun `a new pod is saved before its pairing`() {
        // The driver stores the address during the scan, so the app can stop between the scan and the end of the pairing.
        var saved = ""
        val address = PodEmulator.savedOrNew(null, null, now = { clock }) { saved = it }.state.address

        assertEquals(address, PodEmulator.savedOrNew(saved, address, now = { clock }) { }.state.address)
    }

    @Test
    fun `after an app start there is a new pod when the driver does not know the saved one`() {
        var saved = ""
        emulator = PodEmulator(now = { clock }, save = { saved = it })
        activate()
        val address = emulator.state.address

        val starts = mapOf(
            "the driver has no pod" to (saved to null),
            "the driver has another pod" to (saved to "EE:00:00:00:00:00"),
            "nothing saved" to (null to address),
            "empty text" to ("" to address),
            "no JSON" to ("{" to address),
            "JSON of something else" to ("""{"something":1}""" to address)
        )
        for ((what, start) in starts) {
            val pod = PodEmulator.savedOrNew(start.first, start.second, now = { clock }) { }.state
            assertTrue(pod.address != address, what)
            assertEquals(EmulatedPodState.STATUS_FILLED, pod.podStatus, what)
        }
    }

    @Test
    fun `only a deactivated pod is replaced`() {
        var saved = ""
        emulator = PodEmulator(now = { clock }, save = { saved = it })
        activate()
        val old = emulator.state.address

        assertFalse(emulator.replaceDeactivatedPod())
        emulator.raise(EmulatedAlarm.OCCLUSION)
        assertFalse(emulator.replaceDeactivatedPod())
        assertEquals(old, emulator.state.address)

        emulator.state.podStatus = EmulatedPodState.STATUS_DEACTIVATED
        assertTrue(emulator.replaceDeactivatedPod())
        assertTrue(emulator.state.address != old)
        assertFalse(emulator.state.paired)
        // The driver stores the address of the new pod during its scan, so the new pod is saved at once.
        assertEquals(emulator.state.address, PodEmulator.restore(saved.encodeToByteArray()).state.address)
        assertFalse(emulator.replaceDeactivatedPod())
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

    private fun lowReservoirAlert(units: Int, enabled: Boolean = true) = ProgramAlertsCommand.Builder()
        .setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
        .setAlertConfigurations(
            listOf(
                AlertConfiguration(
                    AlertType.LOW_RESERVOIR, enabled = enabled, durationInMinutes = 0, autoOff = false,
                    AlertTrigger.ReservoirVolumeTrigger((units * 10).toShort()), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX
                )
            )
        ).build()

    /** The three expiry alerts in one command, as the activation sends them. */
    private fun expiryAlerts(reminder: Short, expiration: Short, expirationDuration: Short, imminent: Short): Command {
        fun alert(type: AlertType, trigger: Short, duration: Short) = AlertConfiguration(
            type, enabled = true, durationInMinutes = duration, autoOff = false,
            AlertTrigger.TimerTrigger(trigger), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX3
        )
        return ProgramAlertsCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
            .setAlertConfigurations(
                listOf(
                    alert(AlertType.EXPIRATION, expiration, expirationDuration),
                    alert(AlertType.EXPIRATION_IMMINENT, imminent, 0),
                    alert(AlertType.USER_SET_EXPIRATION, reminder, 0)
                )
            ).build()
    }

    private fun silence(type: AlertType) = SilenceAlertsCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE)
        .setAlertTypes(setOf(type)).build()

    private fun deactivate() = DeactivateCommand.Builder().setUniqueId(ID).setSequenceNumber(next()).setNonce(NONCE).build()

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
