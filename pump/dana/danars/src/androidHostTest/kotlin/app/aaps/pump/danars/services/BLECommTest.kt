package app.aaps.pump.danars.services

import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.Incoming
import app.aaps.core.interfaces.pump.ble.LinkPriority
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.PairingStep
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlertKind
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.awaitUntil
import app.aaps.pump.danars.comm.DanaRSMessageHashTable
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.pump.danars.comm.DanaRSPacketBasalGetProfileNumber
import app.aaps.pump.danars.encryption.BleEncryption
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mock
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/**
 * [BLEComm] on a Bluetooth link that the test plays the pump on ([FakeLink]). The app scope is unconfined, so what the
 * pump sends is handled before [FakeLink.pumpSends] returns. Only the writes come later, after the wait before each piece.
 */
class BLECommTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var danaRSMessageHashTable: DanaRSMessageHashTable
    @Mock lateinit var danaPump: DanaPump
    @Mock lateinit var danaRSPlugin: DanaRSPlugin
    @Mock lateinit var bleEncryption: BleEncryption
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var danaAlerts: DanaAlerts
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var danaRSPacket: DanaRSPacket
    @Mock lateinit var configBuilder: ConfigBuilder

    private val central = FakeCentral()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var bleComm: BLEComm

    /** Every pairing state the wizard would see, in order. */
    private val pairingStates = CopyOnWriteArrayList<PairingState>()

    private companion object {

        private const val ADDRESS = "00:11:22:33:44:55"
        private const val NAME = "Dana"
        private const val START = 1_000_000L
        private val NOTIFY = CharacteristicId(BleUuid.of("fff0"), BleUuid.of("fff1"))
        private val WRITE = CharacteristicId(BleUuid.of("fff0"), BleUuid.of("fff2"))
    }

    @BeforeEach
    fun setup() {
        bleComm = BLEComm(
            aapsLogger,
            rh,
            rxBus,
            danaRSMessageHashTable,
            danaPump,
            danaRSPlugin,
            bleEncryption,
            dateUtil,
            preferences,
            configBuilder,
            notificationManager,
            central,
            danaAlerts,
            scope
        )

        whenever(rh.gs(anyInt())).thenReturn("test")
        doReturn("test").whenever(rh).gs(any<TextRef>())
        doReturn("test").whenever(rh).gs(any<TextRef>(), anyVararg())
        whenever(danaRSPlugin.mDeviceName).thenReturn(NAME)
        // The pump check and the packets after it: their bytes do not matter here
        whenever(bleEncryption.getEncryptedPacket(anyInt(), anyOrNull(), anyOrNull())).thenReturn(byteArrayOf(0))
        scope.launch { bleComm.pairingState.collect { pairingStates += it } }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    private fun connect() {
        assertThat(bleComm.connect("test", ADDRESS)).isTrue()
    }

    @Test
    fun testInitialState() {
        assertThat(bleComm.isConnected).isFalse()
        assertThat(bleComm.isConnecting).isFalse()
    }

    @Test
    fun testConnect_nullAddress() {
        val result = bleComm.connect("test", null)

        assertThat(result).isFalse()
        assertThat(bleComm.isConnecting).isFalse()
    }

    /** The pump check carries the name of the pump, so there is nothing to connect to without it. */
    @Test
    fun testConnect_noPumpName() {
        whenever(danaRSPlugin.mDeviceName).thenReturn("")

        val result = bleComm.connect("test", ADDRESS)

        assertThat(result).isFalse()
        assertThat(bleComm.isConnecting).isFalse()
        assertThat(central.links).isEmpty()
    }

    @Test
    fun aPumpWithNoBondIsBondedFirst() {
        central.fakeBonding.state = BondState.NONE

        val result = bleComm.connect("test", ADDRESS)

        assertThat(result).isFalse()
        assertThat(central.fakeBonding.created).containsExactly(DeviceId(ADDRESS))
        assertThat(central.links).isEmpty()
    }

    /** No Bluetooth, or not an address: no connection, and no exception for the queue's thread. */
    @Test
    fun aPumpThePhoneCannotUseIsNotConnected() {
        central.fakeBonding.unusable = true

        val result = bleComm.connect("test", ADDRESS)

        assertThat(result).isFalse()
        assertThat(central.links).isEmpty()
    }

    /** As with version 1: a bond that is being made counts, the connection goes on. */
    @Test
    fun aPumpThatIsBondingIsConnected() {
        central.fakeBonding.state = BondState.BONDING

        connect()

        assertThat(central.fakeBonding.created).isEmpty()
        assertThat(central.links).hasSize(1)
    }

    @Test
    fun testStopConnecting() {
        bleComm.stopConnecting()
        assertThat(bleComm.isConnecting).isFalse()
    }

    @Test
    fun testDisconnect() {
        bleComm.disconnect("test")
        // Should not throw exception
    }

    @Test
    fun testSendMessage_notConnected() {
        whenever(danaRSPacket.friendlyName).thenReturn("TestPacket")

        bleComm.sendMessage(danaRSPacket)

        // Should not throw exception when not connected
    }

    @Test
    fun testIsConnected_initiallyFalse() {
        assertThat(bleComm.isConnected).isFalse()
    }

    @Test
    fun testIsConnecting_initiallyFalse() {
        assertThat(bleComm.isConnecting).isFalse()
    }

    /**
     * The handshake starts once per link, when the pump can send to us. Version 1 reported the notifications twice per
     * connection, and the second report put the pair wizard back from the PIN entry to the spinner.
     */
    @Test
    fun aLinkSendsThePumpCheckOnce() {
        connect()

        verify(bleEncryption, times(1)).getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, NAME)
        assertThat(pairingStates.count { it.step == PairingStep.HANDSHAKE_IN_PROGRESS }).isEqualTo(1)
        assertThat(awaitUntil { central.link.written.size == 1 }).isTrue()
        assertThat(bleComm.isConnecting).isTrue()
    }

    @Test
    fun aNewLinkSendsThePumpCheckAgain() {
        connect()
        central.link.drop()
        connect()

        assertThat(central.links).hasSize(2)
        verify(bleEncryption, times(2)).getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, NAME)
    }

    @Test
    fun aLostLinkEndsTheConnection() {
        connect()

        central.link.drop()

        assertThat(bleComm.isConnected).isFalse()
        assertThat(bleComm.isConnecting).isFalse()
        assertThat(pairingStates.last()).isEqualTo(PairingState(step = PairingStep.IDLE))
    }

    /** A real Dana-i waited its whole 5 s for an answer after Bluetooth was switched off (2026-12-11). */
    @Test
    fun aLostLinkEndsTheWaitForAnAnswerAtOnce() {
        bleComm.messageTimeoutMs = 5000
        connect()
        Thread {
            Thread.sleep(200)
            central.link.drop()
        }.start()
        val start = System.currentTimeMillis()

        bleComm.sendMessage(DanaRSPacketBasalGetProfileNumber(aapsLogger, danaPump))

        assertThat(System.currentTimeMillis() - start).isLessThan(2000)
        assertThat(bleComm.isConnected).isFalse()
    }

    @Test
    fun aConnectThatFailsEndsTheConnection() {
        central.connectFails = true

        connect()

        assertThat(bleComm.isConnecting).isFalse()
        assertThat(pairingStates.map { it.step }).containsAtLeast(PairingStep.CONNECTING, PairingStep.IDLE).inOrder()
        assertThat(pairingStates.last()).isEqualTo(PairingState(step = PairingStep.IDLE))
    }

    /**
     * A second connect closes the first link. The end of that old link must not reset the new connection: the wizard
     * would see "idle" and show a connection error, and the queue would take the pump as not connecting.
     */
    @Test
    fun aSecondConnectClosesTheFirstLinkAndKeepsTheNewConnection() {
        connect()
        val statesBefore = pairingStates.size

        connect()

        assertThat(central.links).hasSize(2)
        assertThat(central.links[0].closedByDriver).isTrue()
        assertThat(central.links[1].isUp).isTrue()
        assertThat(bleComm.isConnecting).isTrue()
        assertThat(pairingStates.drop(statesBefore).map { it.step }).containsExactly(PairingStep.CONNECTING, PairingStep.HANDSHAKE_IN_PROGRESS).inOrder()
        verify(bleEncryption, times(2)).getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK, null, NAME)
    }

    @Test
    fun aMessageIsWrittenInPiecesOf20BytesInOrder() {
        val packet = ByteArray(45) { it.toByte() }
        whenever(bleEncryption.getEncryptedPacket(eq(BleEncryption.DANAR_PACKET__OPCODE_BASAL__GET_PROFILE_NUMBER), anyOrNull(), anyOrNull())).thenReturn(packet)
        bleComm.messageTimeoutMs = 1000
        connect()

        // No answer comes: it waits the whole second, enough for every piece. A real packet: a mock does not wait.
        bleComm.sendMessage(DanaRSPacketBasalGetProfileNumber(aapsLogger, danaPump))

        // The pump check (1 byte here), then the message
        assertThat(central.links[0].written.map { it.size }).containsExactly(1, 20, 20, 5).inOrder()
        assertThat(central.links[0].written.drop(1).reduce { all, piece -> all + piece }).isEqualTo(packet)
    }

    /** A well framed packet: A5 A5 LEN ... 5A 5A, the shape readDataParsing accepts. */
    private fun framedPacket(): ByteArray {
        val length = 3
        return ByteArray(length + 7).apply {
            this[0] = 0xA5.toByte()
            this[1] = 0xA5.toByte()
            this[2] = length.toByte()
            this[length + 5] = 0x5A.toByte()
            this[length + 6] = 0x5A.toByte()
        }
    }

    /**
     * A packet that fails its integrity check is dropped, not fatal.
     *
     * `BleEncryption.getDecryptedPacket` returns null for exactly two reasons: the length byte
     * disagreeing with the decrypted size, or a bad CRC. Both are ordinary events on a radio link -
     * that is what a checksum is for. `readDataParsing` used to end with
     * `checkNotNull(decrypted) { "Null decryptedInputBuffer" }`, so one corrupt packet threw
     * IllegalStateException out of the BLE callback and killed the app, taking the loop with it. Seen
     * in the field on 4.0.0-dev-c.
     */
    @Test
    fun aPacketThatFailsItsIntegrityCheckIsDroppedNotFatal() {
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(null)
        connect()

        central.link.pumpSends(framedPacket())

        verify(bleEncryption, times(1)).getDecryptedPacket(any())
    }

    /** Dropping the packet must not wedge the stream - the next one is still parsed. */
    @Test
    fun theNextPacketIsStillParsedAfterOneIsDropped() {
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(null)
        connect()

        central.link.pumpSends(framedPacket())
        central.link.pumpSends(framedPacket())

        // Two calls means the first packet was consumed from readBuffer rather than left to block it.
        verify(bleEncryption, times(2)).getDecryptedPacket(any())
    }

    /**
     * What the pump sent just before the link ended is still read, so its last answer reaches the message that waits
     * for it. Version 1 got it before its "disconnected" callback. The reader and the end of the link are two
     * coroutines, and a dispatcher can run the end first: here it does.
     */
    @Test
    fun whatThePumpSentJustBeforeTheLinkEndedIsStillRead() {
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(null)
        connect()

        central.link.endsBeforeItsLastPacketIsRead(framedPacket())

        verify(bleEncryption, times(1)).getDecryptedPacket(any())
    }

    /**
     * An error while a packet is handled is logged, and the link goes on with the next packet. With version 1 the
     * Bluetooth callback caught it; on the coroutine of the link it would end the app.
     */
    @Test
    fun anErrorInTheHandlingOfAPacketDoesNotEndTheLink() {
        whenever(bleEncryption.getDecryptedPacket(any())).thenThrow(IllegalStateException("broken")).thenReturn(null)
        connect()

        central.link.pumpSends(framedPacket())
        central.link.pumpSends(framedPacket())

        verify(bleEncryption, times(2)).getDecryptedPacket(any())
        assertThat(central.link.isUp).isTrue()
    }

    /**
     * The length byte must be read unsigned. A Dana-i2 bulk history packet is up to 202 bytes,
     * read as a signed byte that length was negative and the packet could not be parsed.
     */
    @Test
    fun packetLongerThan127BytesIsParsed() {
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(null)
        val length = 202
        val longPacket = ByteArray(length + 7).apply {
            this[0] = 0xA5.toByte()
            this[1] = 0xA5.toByte()
            this[2] = length.toByte()
            this[length + 5] = 0x5A.toByte()
            this[length + 6] = 0x5A.toByte()
        }
        connect()

        // BLE delivers it in parts of 20 bytes
        longPacket.toList().chunked(20).forEach { central.link.pumpSends(it.toByteArray()) }

        verify(bleEncryption, times(1)).getDecryptedPacket(any())
    }

    /**
     * A pump with easy mode (Dana-i2 0x0C) gets the easy menu check (0xF4) after the pump check.
     * Its reply sets the easy mode and basal unit, then the handshake continues with the BLE5 time info.
     */
    @Test
    fun easyModePumpIsCheckedBeforeTheBle5TimeInfo() {
        whenever(danaPump.hwModel).thenReturn(0x0C)
        whenever(preferences.get(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>())).thenReturn("982316")
        val ok = "OK".encodeToByteArray()
        // Real reply of the Korean Dana-i2: OK M 0C P 30 + pairing key
        val pumpCheckReply = byteArrayOf(0x02, 0x00) + ok + byteArrayOf('M'.code.toByte(), 0x0C, 'P'.code.toByte(), 0x30) + "982316".encodeToByteArray()
        val easyMenuReply = byteArrayOf(0x02, BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__GET_EASY_MENU_CHECK.toByte(), 0x01, 0x00)
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(pumpCheckReply, easyMenuReply)
        connect()

        central.link.pumpSends(framedPacket())
        verify(bleEncryption).getEncryptedPacket(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__GET_EASY_MENU_CHECK, null, null)
        verify(bleEncryption, never()).getEncryptedPacket(eq(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION), anyOrNull(), anyOrNull())

        central.link.pumpSends(framedPacket())
        verify(danaPump).isEasyModeEnabled = true
        verify(danaPump, times(2)).isConfigUD = false // reset on the pump check, then the reply (U/h)
        verify(bleEncryption).getEncryptedPacket(eq(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION), anyOrNull(), anyOrNull())
    }

    /** Decrypted "PUMP" reply to the pump check, optionally with the Dana-i2 error byte */
    private fun pumpReply(vararg errorByte: Int): ByteArray =
        byteArrayOf(BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_RESPONSE.toByte(), BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK.toByte()) +
            "PUMP".encodeToByteArray() + errorByte.map { it.toByte() }.toByteArray()

    /**
     * Dana-i2 adds 1 error byte to the "PUMP" reply. This 7 byte reply used to miss the "PUMP" check
     * and fall into the wrong serial branch, which cleared the pairing and hid the real pump error.
     */
    @Test
    fun danaI2PumpErrorShowsTheErrorAndKeepsThePairing() {
        whenever(rh.gs(DanaAlertKind.OCCLUSION.title)).thenReturn("Occlusion")
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(pumpReply(0x02))
        connect()

        central.link.pumpSends(framedPacket())

        assertThat(pairingStates.last()).isEqualTo(PairingState(step = PairingStep.ERROR, errorMessage = "Occlusion"))
        verify(danaRSPlugin, never()).clearPairing()
        verify(danaAlerts).alarm(DanaAlertKind.OCCLUSION, null)
    }

    @Test
    fun olderPumpErrorWithoutErrorByteStillShowsPumpError() {
        whenever(rh.gs(DanaAlertKind.PUMP_ERROR.title)).thenReturn("Pump Error")
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(pumpReply())
        connect()

        central.link.pumpSends(framedPacket())

        assertThat(pairingStates.last()).isEqualTo(PairingState(step = PairingStep.ERROR, errorMessage = "Pump Error"))
        verify(danaRSPlugin, never()).clearPairing()
        verify(danaAlerts).alarm(DanaAlertKind.PUMP_ERROR, null)
    }

    /** Each flag set in the Dana-i2 error byte is an alarm; the first one names the error. */
    @Test
    fun eachErrorFlagIsAnAlarm() {
        whenever(rh.gs(DanaAlertKind.OCCLUSION.title)).thenReturn("Occlusion")
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(pumpReply(0x22))
        connect()

        central.link.pumpSends(framedPacket())

        assertThat(pairingStates.last()).isEqualTo(PairingState(step = PairingStep.ERROR, errorMessage = "Occlusion"))
        verify(danaAlerts).alarm(DanaAlertKind.OCCLUSION, null)
        verify(danaAlerts).alarm(DanaAlertKind.SHUTDOWN, null)
    }

    /** The empty answer `02 00` to the pump check, as a real Dana-i2 gives it after an unfinished handshake (#5571). */
    private val unknownAnswer = byteArrayOf(BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_RESPONSE.toByte(), BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK.toByte())

    /** A v1 OK answer to the pump check */
    private val okAnswer = unknownAnswer + "OK".encodeToByteArray()

    /**
     * The pump sends [answer] at [time], on the link that is up or on a new one. Then the link drops, as after a real
     * connection, unless [linkStays].
     */
    private fun pumpAnswersAt(time: Long, answer: ByteArray, linkStays: Boolean = false) {
        whenever(dateUtil.now()).thenReturn(time)
        if (central.links.lastOrNull()?.isUp != true) connect()
        whenever(bleEncryption.getDecryptedPacket(any())).thenReturn(answer)
        central.link.pumpSends(framedPacket())
        if (!linkStays) central.link.drop()
    }

    @Test
    fun unknownPumpCheckAnswerClosesTheLinkAndKeepsThePairing() {
        pumpAnswersAt(START, unknownAnswer, linkStays = true)

        assertThat(central.link.closedByDriver).isTrue()
        verify(danaRSPlugin, never()).clearPairing()
        // Then "idle", once the link is closed: the wizard sees both, in this order
        assertThat(pairingStates.map { it.step }).containsAtLeast(PairingStep.ERROR, PairingStep.IDLE).inOrder()
        assertThat(pairingStates).contains(PairingState(step = PairingStep.ERROR, errorMessage = "test"))
    }

    @Test
    fun theQueueWaitsDuringThePauseAfterAnUnknownAnswer() {
        pumpAnswersAt(START, unknownAnswer)

        // The link is down, the pause keeps the queue from connecting
        whenever(dateUtil.now()).thenReturn(START + BLEComm.UNKNOWN_ANSWER_PAUSE_MS - 1)
        assertThat(bleComm.isConnecting).isTrue()
        whenever(dateUtil.now()).thenReturn(START + BLEComm.UNKNOWN_ANSWER_PAUSE_MS)
        assertThat(bleComm.isConnecting).isFalse()
    }

    @Test
    fun noMessageIsSentDuringThePause() {
        pumpAnswersAt(START, unknownAnswer)
        whenever(danaRSPacket.friendlyName).thenReturn("TestPacket")
        clearInvocations(bleEncryption)

        bleComm.sendMessage(danaRSPacket)

        verify(bleEncryption, never()).getEncryptedPacket(anyInt(), anyOrNull(), anyOrNull())
    }

    @Test
    fun aConnectionAskedForEndsThePause() {
        pumpAnswersAt(START, unknownAnswer)

        // The pair wizard connects at once, and when that link drops the queue may connect again
        connect()
        central.link.drop()

        assertThat(bleComm.isConnecting).isFalse()
    }

    @Test
    fun threeUnknownAnswersInLessThan5MinutesKeepThePairing() {
        pumpAnswersAt(START, unknownAnswer)
        pumpAnswersAt(START + 2 * 60_000L, unknownAnswer)
        pumpAnswersAt(START + 4 * 60_000L, unknownAnswer)

        verify(danaRSPlugin, never()).clearPairing()
    }

    @Test
    fun twoUnknownAnswersOver5MinutesKeepThePairing() {
        pumpAnswersAt(START, unknownAnswer)
        pumpAnswersAt(START + BLEComm.UNKNOWN_ANSWER_CLEAR_AFTER_MS + 60_000L, unknownAnswer)

        verify(danaRSPlugin, never()).clearPairing()
    }

    @Test
    fun unknownAnswersThatGoOnClearThePairing() {
        pumpAnswersAt(START, unknownAnswer)
        pumpAnswersAt(START + 2 * 60_000L, unknownAnswer)
        pumpAnswersAt(START + 4 * 60_000L, unknownAnswer)
        pumpAnswersAt(START + BLEComm.UNKNOWN_ANSWER_CLEAR_AFTER_MS, unknownAnswer)

        verify(danaRSPlugin, times(1)).clearPairing()
    }

    @Test
    fun anOkAnswerStartsTheCountAgain() {
        whenever(preferences.get(eq(DanaStringComposedKey.ParingKey), anyVararg<Any>())).thenReturn("")
        pumpAnswersAt(START, unknownAnswer)
        pumpAnswersAt(START + 2 * 60_000L, unknownAnswer)
        pumpAnswersAt(START + 3 * 60_000L, okAnswer)
        pumpAnswersAt(START + 4 * 60_000L, unknownAnswer)
        pumpAnswersAt(START + BLEComm.UNKNOWN_ANSWER_CLEAR_AFTER_MS + 60_000L, unknownAnswer)

        verify(danaRSPlugin, never()).clearPairing()
    }

    /** A BLE5 OK answer of a Dana-i2 (model 0x0B) carrying [key] */
    private fun ble5OkAnswer(key: String): ByteArray =
        okAnswer + byteArrayOf('M'.code.toByte(), 0x0B, 'P'.code.toByte(), 0x30) + key.encodeToByteArray()

    /**
     * Seen on a real Dana-i2: AAPS connected again 0.6 s after a disconnect, Android kept the radio link, and the pump
     * got two pump checks on one link. It answered OK to the first, then `02 00` to the second, and then went on
     * with the handshake. Closing the link on the `02 00` threw away a connection that worked.
     */
    @Test
    fun anUnknownAnswerAfterAnOkOnTheSameConnectionIsIgnored() {
        whenever(danaPump.hwModel).thenReturn(0x0B)
        whenever(preferences.get(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>())).thenReturn("982316")

        pumpAnswersAt(START, ble5OkAnswer("982316"), linkStays = true)
        pumpAnswersAt(START + 57, unknownAnswer, linkStays = true)

        assertThat(central.links).hasSize(1)
        assertThat(central.link.closedByDriver).isFalse()
        verify(danaRSPlugin, never()).clearPairing()
        assertThat(pairingStates).doesNotContain(PairingState(step = PairingStep.ERROR, errorMessage = "test"))
        // The handshake went on once, from the OK
        verify(bleEncryption, times(1)).getEncryptedPacket(eq(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION), anyOrNull(), anyOrNull())
        // No pause started: once the link is gone, the queue may connect at once
        central.link.drop()
        assertThat(bleComm.isConnecting).isFalse()
    }

    @Test
    fun onANewConnectionAnUnknownAnswerClosesTheLinkAgain() {
        whenever(danaPump.hwModel).thenReturn(0x0B)
        whenever(preferences.get(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>())).thenReturn("982316")

        pumpAnswersAt(START, ble5OkAnswer("982316"))
        pumpAnswersAt(START + 60_000L, unknownAnswer, linkStays = true)

        assertThat(central.links).hasSize(2)
        assertThat(central.links[1].closedByDriver).isTrue()
    }

    /** A key that is not 6 digits made BleEncryption.setBle5Key throw inside the Bluetooth callback, and the handshake stopped with no message */
    @Test
    fun aStoredBle5KeyThatIsNotDigitsIsNotUsed() {
        whenever(danaPump.hwModel).thenReturn(0x0B)
        whenever(preferences.get(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>())).thenReturn("12345Z")

        // No key in the answer (byte 8 is 0), so the stored one would be used
        pumpAnswersAt(START, ble5OkAnswer("\u0000\u0000\u0000\u0000\u0000\u0000"), linkStays = true)

        verify(bleEncryption, never()).setBle5Key(any())
        assertThat(central.fakeBonding.removed).containsExactly(DeviceId(ADDRESS))
        assertThat(central.link.closedByDriver).isTrue()
    }

    @Test
    fun aBle5KeyFromThePumpThatIsNotDigitsIsNotStored() {
        whenever(danaPump.hwModel).thenReturn(0x0B)
        whenever(preferences.get(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>())).thenReturn("982316")

        pumpAnswersAt(START, ble5OkAnswer("ZZZZZZ"))

        verify(preferences, never()).put(eq(DanaStringComposedKey.Ble5PairingKey), anyVararg<Any>(), value = eq("ZZZZZZ"))
        verify(bleEncryption).setBle5Key("982316".encodeToByteArray())
    }

    /** The phone's Bluetooth, played by the test: each connect gives a new [FakeLink], or fails when [connectFails]. */
    /**
     * The RSv3 keys are stored in Base64. Android's encoder (`Base64.DEFAULT`) ended them with a line break, and a phone
     * keeps them so after the update: they must still be read as the same keys.
     */
    @Test
    fun keysStoredByTheAndroidEncoderAreReadAsBefore() {
        assertThat(BLEComm.decodeStoredKey("ESIzRFVm\n")).isEqualTo(byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66))
        assertThat(BLEComm.decodeStoredKey("qrvM\n")).isEqualTo(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()))
        // As a newer pairing stores them
        assertThat(BLEComm.decodeStoredKey("ESIzRFVm")).isEqualTo(byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66))
    }

    private class FakeCentral : BleCentral {

        val links = CopyOnWriteArrayList<FakeLink>()
        var connectFails = false
        val fakeBonding = FakeBonding()

        /** The link of the last connect. */
        val link: FakeLink get() = links.last()

        override val adapterState: StateFlow<AdapterState> = MutableStateFlow(AdapterState.ON)
        override val bonding: BleBonding = fakeBonding

        override fun scan(filter: ScanFilter): Flow<Advertisement> = emptyFlow()

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> =
            if (connectFails) BleResult.Failed(BleFailure(BleFailure.Kind.TIMEOUT))
            else BleResult.Ok(FakeLink(device).also { links += it })
    }

    private class FakeBonding : BleBonding {

        var state = BondState.BONDED

        /** The phone cannot use the device: the state cannot be read, as on a phone with no Bluetooth. */
        var unusable = false
        val created = CopyOnWriteArrayList<DeviceId>()
        val removed = CopyOnWriteArrayList<DeviceId>()

        override fun bondState(device: DeviceId): Flow<BondState> =
            if (unusable) flow { throw BleException(BleFailure(BleFailure.Kind.NOT_SUPPORTED)) } else flowOf(state)

        override suspend fun createBond(device: DeviceId, timeout: Duration, pin: String?): BleResult<Unit> {
            created += device
            return BleResult.Ok(Unit)
        }

        override suspend fun removeBond(device: DeviceId): BleResult<Unit> {
            removed += device
            return BleResult.Ok(Unit)
        }
    }

    /** A link the test plays the pump on: it keeps what the driver writes, and the test gives what the pump sends. */
    private class FakeLink(override val device: DeviceId) : BleLink {

        override val state = MutableStateFlow<LinkState>(LinkState.Up)
        override val services = GattServices(mapOf(NOTIFY to setOf(CharacteristicProperty.NOTIFY), WRITE to setOf(CharacteristicProperty.WRITE_WITHOUT_RESPONSE)))
        private val fromPump = Channel<Incoming>(Channel.UNLIMITED)
        override val incoming: Flow<Incoming> = fromPump.receiveAsFlow()

        val written = CopyOnWriteArrayList<ByteArray>()

        /** The driver closed the link while it was up, not after it was lost. */
        var closedByDriver = false

        val isUp: Boolean get() = state.value == LinkState.Up

        fun pumpSends(data: ByteArray) {
            fromPump.trySend(Incoming(NOTIFY, data))
        }

        /** The pump goes out of range. */
        fun drop() {
            state.value = LinkState.Lost(BleFailure(BleFailure.Kind.NO_LINK))
            fromPump.close()
        }

        /** The pump goes out of range, and the end of the link is seen before the reader has its last packet. */
        fun endsBeforeItsLastPacketIsRead(data: ByteArray) {
            state.value = LinkState.Lost(BleFailure(BleFailure.Kind.NO_LINK))
            fromPump.trySend(Incoming(NOTIFY, data))
            fromPump.close()
        }

        override fun maxWriteLength(type: WriteType): Int = 20

        override suspend fun subscribe(characteristic: CharacteristicId, kind: Subscription, timeout: Duration): BleResult<Unit> = BleResult.Ok(Unit)

        override suspend fun unsubscribe(characteristic: CharacteristicId, timeout: Duration): BleResult<Unit> = BleResult.Ok(Unit)

        override suspend fun write(characteristic: CharacteristicId, data: ByteArray, type: WriteType, timeout: Duration): BleResult<Unit> {
            written += data
            return BleResult.Ok(Unit)
        }

        override suspend fun read(characteristic: CharacteristicId, timeout: Duration): BleResult<ByteArray> =
            BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED))

        override suspend fun requestMtu(wanted: Int): Int = 23

        override suspend fun requestPriority(priority: LinkPriority) {}

        override suspend fun close() {
            if (isUp) {
                closedByDriver = true
                state.value = LinkState.Closed
            }
            fromPump.close()
        }
    }
}
