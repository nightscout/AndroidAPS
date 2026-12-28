package app.aaps.pump.diaconn.service

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.DiaconnStringsValues
import app.aaps.pump.diaconn.alerts.DiaconnAlerts
import app.aaps.pump.diaconn.api.DiaconnCloud
import app.aaps.pump.diaconn.database.DiaconnHistoryRecordDao
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorPeripheral
import app.aaps.pump.diaconn.emulator.DiaconnPumpEmulator
import app.aaps.pump.diaconn.emulator.DiaconnPumpSide
import app.aaps.pump.diaconn.emulator.DiaconnPumpState
import app.aaps.pump.diaconn.packet.AppConfirmSettingPacket
import app.aaps.pump.diaconn.packet.AppConfirmSettingResponsePacket
import app.aaps.pump.diaconn.packet.BigLogInquirePacket
import app.aaps.pump.diaconn.packet.BigLogInquireResponsePacket
import app.aaps.pump.diaconn.packet.DiaconnG8Packet
import app.aaps.pump.diaconn.packet.DiaconnG8ResponseMessageHashTable
import app.aaps.pump.diaconn.packet.DiaconnG8SettingResponseMessageHashTable
import app.aaps.pump.diaconn.packet.LogStatusInquirePacket
import app.aaps.pump.diaconn.packet.LogStatusInquireResponsePacket
import app.aaps.pump.diaconn.packet.TempBasalInquirePacket
import app.aaps.pump.diaconn.packet.TempBasalSettingPacket
import app.aaps.pump.diaconn.packet.TempBasalSettingResponsePacket
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.whenever
import org.mockito.stubbing.Answer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The link of the driver on the JVM, against the emulated G8 on [EmulatedBleCentral]: a request, its answer, and when
 * the request goes on.
 */
class BLECommonServiceTest : TestBaseWithProfile() {

    @Mock lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Mock lateinit var temporaryBasalStorage: TemporaryBasalStorage
    @Mock lateinit var diaconnHistoryRecordDao: DiaconnHistoryRecordDao
    @Mock lateinit var diaconnCloud: DiaconnCloud
    @Mock lateinit var diaconnAlerts: DiaconnAlerts

    // Every PumpSync call of the log answer returns a Boolean; a bare mock gives null there.
    private val pumpSync: PumpSync = mock(defaultAnswer = Answer { false })

    private val emulator = DiaconnPumpEmulator(DiaconnPumpState().apply { serialNumber = TEST_SERIAL; nextLogNumber = FIRST_LOG_NUMBER })
    private val pumpSide = DiaconnPumpSide(emulator).apply { speed = EmulatorSpeed.FAST }
    private val central = EmulatedBleCentral().also { it.add(DiaconnEmulatorPeripheral(pumpSide), bonded = true) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var diaconnG8Pump: DiaconnG8Pump
    private lateinit var service: BLECommonService
    private lateinit var settingAnswers: DiaconnG8SettingResponseMessageHashTable

    /** The real English texts, of the driver too. */
    private val textResolver = generatedTextResolver("diaconn" to DiaconnStringsValues::textOf)

    private val packetInjector = MetroMemberInjector {
        if (it is DiaconnG8Packet) {
            it.aapsLogger = aapsLogger
            it.dateUtil = dateUtil
        }
        when (it) {
            is LogStatusInquirePacket          -> it.diaconnG8Pump = diaconnG8Pump
            is LogStatusInquireResponsePacket  -> it.diaconnG8Pump = diaconnG8Pump
            is BigLogInquirePacket             -> it.diaconnG8Pump = diaconnG8Pump
            is TempBasalSettingPacket          -> it.diaconnG8Pump = diaconnG8Pump
            is TempBasalSettingResponsePacket  -> it.diaconnG8Pump = diaconnG8Pump
            is AppConfirmSettingPacket         -> it.diaconnG8Pump = diaconnG8Pump
            is AppConfirmSettingResponsePacket -> it.diaconnG8Pump = diaconnG8Pump
            is BigLogInquireResponsePacket     -> {
                it.rxBus = rxBus
                it.rh = textResolver
                it.activePlugin = activePlugin
                it.diaconnG8Pump = diaconnG8Pump
                it.detailedBolusInfoStorage = detailedBolusInfoStorage
                it.temporaryBasalStorage = temporaryBasalStorage
                it.preferences = preferences
                it.pumpSync = pumpSync
                it.diaconnHistoryRecordDao = diaconnHistoryRecordDao
                it.diaconnCloud = diaconnCloud
            }
        }
        true
    }

    @BeforeEach
    fun connect() {
        // The log answer writes times into the pump history.
        doReturn("t").whenever(dateUtil).timeString(any())
        doReturn("dt").whenever(dateUtil).dateAndTimeString(any())
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
        settingAnswers = DiaconnG8SettingResponseMessageHashTable(packetInjector)
        service = BLECommonService(
            packetInjector, aapsLogger, textResolver, rxBus, DiaconnG8ResponseMessageHashTable(packetInjector), settingAnswers,
            diaconnG8Pump, diaconnAlerts, central, appScope
        )
        service.connect("test", DiaconnPumpSide.ADDRESS)
        awaitTrue("the link is up") { service.isConnected }
    }

    @AfterEach
    fun disconnect() {
        if (::service.isInitialized) service.disconnect("test")
        appScope.cancel()
        pumpSide.awaitPendingPackets()
    }

    @Test
    fun aRequestGoesOnWhenItsAnswerIsRead() {
        val request = LogStatusInquirePacket(packetInjector)
        val start = System.currentTimeMillis()

        service.sendMessage(request, LONG_WAIT)

        assertThat(request.isReceived).isTrue()
        assertThat(diaconnG8Pump.pumpLastLogNum).isEqualTo(FIRST_LOG_NUMBER)
        // Not the whole wait: before, each request waited its whole time.
        assertThat(System.currentTimeMillis() - start).isLessThan(LONG_WAIT / 2)
    }

    /**
     * The history read must not end before the records of its last page are stored. When it did, a check right after
     * the read found no temp basal while the pump ran one (scenario test, 2026-12-07).
     */
    @Test
    fun aLogPageGoesOnOnlyWhenItsRecordsAreStored() {
        assertThat(emulator.bolusOnPump(1.0)).isTrue()
        val stored = AtomicBoolean(false)
        diaconnHistoryRecordDao.stub {
            on { createOrUpdate(any()) } doAnswer {
                Thread.sleep(STORE_TIME)
                stored.set(true)
                Unit
            }
        }
        val page = BigLogInquirePacket(packetInjector, FIRST_LOG_NUMBER, emulator.state.nextLogNumber, 100)

        service.sendMessage(page, LONG_WAIT)

        assertThat(page.isReceived).isTrue()
        assertThat(stored.get()).isTrue()
    }

    /** The first record of a new pump once took 1.8 s to store: the page still counts as read when its wait ends first. */
    @Test
    fun aLogPageIsReadAlsoWhenStoringTakesLongerThanItsWait() {
        assertThat(emulator.bolusOnPump(1.0)).isTrue()
        val release = CountDownLatch(1)
        val stored = CountDownLatch(1)
        diaconnHistoryRecordDao.stub {
            on { createOrUpdate(any()) } doAnswer {
                release.await(5, TimeUnit.SECONDS)
                stored.countDown()
                Unit
            }
        }
        val page = BigLogInquirePacket(packetInjector, FIRST_LOG_NUMBER, emulator.state.nextLogNumber, 100)

        service.sendMessage(page, SHORT_WAIT)

        assertThat(page.isReceived).isTrue()
        assertThat(stored.count).isEqualTo(1)
        release.countDown()
        assertThat(stored.await(5, TimeUnit.SECONDS)).isTrue()
    }

    /**
     * A request waited its whole time for an answer after the link had ended (seen on a real Dana-i with Bluetooth
     * switched off, 2026-12-11, and this code waited the same way). When the wait ends, AAPS takes the pump as
     * disconnected already, so a status read cut by the end of the link does not count as a connection.
     */
    @Test
    fun aLostLinkEndsTheWaitForAnAnswerAtOnce() {
        // No answer comes, so the request still waits when the link ends
        assertThat(pumpSide.loseCommand(EmulatedCommand.STATUS)).isTrue()
        val request = TempBasalInquirePacket(packetInjector)
        Thread {
            Thread.sleep(LINK_LOST_AFTER)
            pumpSide.setOutOfRange(true)
        }.start()
        val start = System.currentTimeMillis()

        service.sendMessage(request, LONG_WAIT)

        assertThat(service.isConnected).isFalse()
        assertThat(request.isReceived).isFalse()
        assertThat(System.currentTimeMillis() - start).isLessThan(LONG_WAIT / 2)
    }

    /**
     * The answer to a setting brings the confirmation code, and the driver sends the confirm as soon as it sees the code.
     * When the answer was still being handled then, it counted as the answer to the confirm too: the temp basal was
     * reported as not set, while the pump took the confirm and started it (DiaconnScenarioTest on CircleCI, 2026-12-15).
     */
    @Test
    fun anAnswerStillBeingHandledDoesNotWakeTheNextRequest() {
        val codeIsRead = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        settingAnswers.put(object : DiaconnG8Packet(packetInjector) {
            init {
                msgType = 0x8A.toByte()
            }

            override fun handleMessage(data: ByteArray) {
                TempBasalSettingResponsePacket(packetInjector).handleMessage(data)
                codeIsRead.countDown()
                goOn.await(5, TimeUnit.SECONDS)
            }
        })
        settingAnswers.put(object : DiaconnG8Packet(packetInjector) {
            init {
                msgType = 0xB7.toByte()
            }

            // Late, so a confirm that goes on too early finds no result
            override fun handleMessage(data: ByteArray) {
                Thread.sleep(STORE_TIME)
                AppConfirmSettingResponsePacket(packetInjector).handleMessage(data)
            }
        })
        val setting = TempBasalSettingPacket(packetInjector, 1, 2, 1100)

        service.sendMessage(setting, SHORT_WAIT)
        assertThat(codeIsRead.await(5, TimeUnit.SECONDS)).isTrue()
        val confirm = AppConfirmSettingPacket(packetInjector, setting.msgType, diaconnG8Pump.otpNumber)
        Thread {
            Thread.sleep(SHORT_WAIT)
            goOn.countDown()
        }.start()
        service.sendMessage(confirm, LONG_WAIT)

        assertThat(diaconnG8Pump.confirmResult).isEqualTo(0)
        assertThat(confirm.isReceived).isTrue()
        assertThat(setting.isReceived).isTrue()
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Timed out: $what" }
            Thread.sleep(20)
        }
    }

    private companion object {

        /** Not a real pump's serial. */
        const val TEST_SERIAL = 12345

        /** Not 0, which the driver also has before any answer. */
        const val FIRST_LOG_NUMBER = 4053
        const val LONG_WAIT = 4000L
        const val SHORT_WAIT = 300L

        /** When the test ends the link, while a request waits. */
        const val LINK_LOST_AFTER = 200L

        /** How long the test makes the store of one record take. */
        const val STORE_TIME = 500L
    }
}
