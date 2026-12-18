package app.aaps.pump.diaconn.service

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.pump.ble.BleAdapter
import app.aaps.core.interfaces.pump.ble.BleGatt
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.BleTransportListener
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.packet.AppConfirmSettingPacket
import app.aaps.pump.diaconn.packet.AppConfirmSettingResponsePacket
import app.aaps.pump.diaconn.packet.DiaconnG8Packet
import app.aaps.pump.diaconn.packet.DiaconnG8ResponseMessageHashTable
import app.aaps.pump.diaconn.packet.DiaconnG8SettingResponseMessageHashTable
import app.aaps.pump.diaconn.packet.TempBasalSettingPacket
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Which request an answer of the pump wakes. */
class BLECommonServiceTest : TestBaseWithProfile() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump
    private lateinit var service: BLECommonService
    private lateinit var listener: BleTransportListener
    private lateinit var settingAnswers: DiaconnG8SettingResponseMessageHashTable

    /** The requests as they went to the pump. */
    private val written = mutableListOf<ByteArray>()

    private val packetInjector = MetroMemberInjector {
        if (it is DiaconnG8Packet) {
            it.aapsLogger = aapsLogger
            it.dateUtil = dateUtil
        }
        when (it) {
            is TempBasalSettingPacket          -> it.diaconnG8Pump = diaconnG8Pump
            is AppConfirmSettingPacket         -> it.diaconnG8Pump = diaconnG8Pump
            is AppConfirmSettingResponsePacket -> it.diaconnG8Pump = diaconnG8Pump
        }
        true
    }

    @BeforeEach
    fun connect() {
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
        val bleGatt = mock<BleGatt> {
            on { connect(any()) } doReturn true
            on { writeCharacteristic(any()) } doAnswer { call -> written.add(call.getArgument(0)); Unit }
        }
        val bleAdapter = mock<BleAdapter> { on { bondState(any()) } doReturn BondState.BONDED }
        val transport = mock<BleTransport> {
            on { gatt } doReturn bleGatt
            on { adapter } doReturn bleAdapter
        }
        settingAnswers = DiaconnG8SettingResponseMessageHashTable(packetInjector)
        service = BLECommonService(
            packetInjector, aapsLogger, rh, context, rxBus, DiaconnG8ResponseMessageHashTable(packetInjector), settingAnswers,
            diaconnG8Pump, mock(), transport
        )
        argumentCaptor<BleTransportListener> {
            verify(transport).setListener(capture())
            listener = firstValue
        }
        assertThat(service.connect("test", "00:00:00:00:00:01")).isTrue()
    }

    /**
     * The answer to a setting brings the confirmation code, and the driver sends the confirm as soon as it sees the code.
     * When the answer was still being handled then, it counted as the answer to the confirm too: the temp basal was
     * reported as not set, while the pump took the confirm and started it (DiaconnScenarioTest on CircleCI, 2026-12-15).
     */
    @Test
    fun anAnswerStillBeingHandledDoesNotWakeTheNextRequest() {
        val codeIsRead = CountDownLatch(1)
        val confirmIsSent = CountDownLatch(1)
        settingAnswers.put(object : DiaconnG8Packet(packetInjector) {
            init {
                msgType = TEMP_BASAL_ANSWER
            }

            override fun handleMessage(data: ByteArray) {
                codeIsRead.countDown()
                check(confirmIsSent.await(5, TimeUnit.SECONDS)) { "The confirm was not sent" }
            }
        })
        val setting = TempBasalSettingPacket(packetInjector, 1, 2, 1100)
        val confirm = AppConfirmSettingPacket(packetInjector, setting.msgType, 138314)

        service.sendMessage(setting, NO_WAIT)
        val reader = thread { listener.onCharacteristicChanged(answerTo(written.last(), TEMP_BASAL_ANSWER)) }
        assertThat(codeIsRead.await(5, TimeUnit.SECONDS)).isTrue()
        service.sendMessage(confirm, NO_WAIT)
        confirmIsSent.countDown()
        reader.join()

        assertThat(confirm.isReceived).isFalse()
        assertThat(setting.isReceived).isTrue()

        listener.onCharacteristicChanged(answerTo(written.last(), CONFIRM_ANSWER))

        assertThat(confirm.isReceived).isTrue()
        assertThat(diaconnG8Pump.confirmResult).isEqualTo(0)
    }

    /** An answer that comes after the next request was sent belongs to the old request. */
    @Test
    fun aLateAnswerDoesNotWakeTheNextRequest() {
        val first = AppConfirmSettingPacket(packetInjector, 0x0A, 138314)
        val second = AppConfirmSettingPacket(packetInjector, 0x0A, 428171)
        service.sendMessage(first, NO_WAIT)
        service.sendMessage(second, NO_WAIT)

        listener.onCharacteristicChanged(answerTo(written.first(), CONFIRM_ANSWER))

        assertThat(first.isReceived).isTrue()
        assertThat(second.isReceived).isFalse()
    }

    /** The pump's answer [type] to [request], with its number and the result 0. */
    private fun answerTo(request: ByteArray, type: Byte): ByteArray {
        val packet = DiaconnG8Packet(packetInjector)
        val buffer = packet.prefixEncode(type, packet.getSeq(request), DiaconnG8Packet.MSG_CON_END)
        buffer.put(0)
        return packet.suffixEncode(buffer)
    }

    private companion object {

        const val TEMP_BASAL_ANSWER = 0x8A.toByte()
        const val CONFIRM_ANSWER = 0xB7.toByte()

        /** A request that goes on at once, as one whose wait has ended. */
        const val NO_WAIT = 1L
    }
}
