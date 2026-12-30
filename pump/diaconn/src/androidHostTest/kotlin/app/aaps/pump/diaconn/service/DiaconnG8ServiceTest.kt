package app.aaps.pump.diaconn.service

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.DiaconnStringsValues
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.pump.diaconn.packet.DiaconnG8Packet
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.whenever

/**
 * The status read of the Diaconn G8 and the link under it. The link itself, with the emulated pump, is in
 * [BLECommonServiceTest].
 */
class DiaconnG8ServiceTest : TestBaseWithProfile() {

    @Mock lateinit var bleCommonService: BLECommonService

    private lateinit var diaconnG8Pump: DiaconnG8Pump
    private lateinit var service: DiaconnG8Service

    private val packetInjector = MetroMemberInjector {
        if (it is DiaconnG8Packet) {
            it.aapsLogger = aapsLogger
            it.dateUtil = dateUtil
        }
        true
    }

    @BeforeEach
    fun setUp() {
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
        service = DiaconnG8Service().also {
            it.injector = packetInjector
            it.aapsLogger = aapsLogger
            it.rxBus = rxBus
            it.preferences = preferences
            it.rh = generatedTextResolver("diaconn" to DiaconnStringsValues::textOf)
            it.activePlugin = activePlugin
            it.diaconnG8Pump = diaconnG8Pump
            it.bleCommonService = bleCommonService
        }
        // A pump that gives its main info in one message
        whenever(preferences.get(DiaconnStringNonKey.PumpVersion)).thenReturn("3.0")
    }

    /**
     * A link lost during the read: the messages after it are not sent, and the values are the ones of the read before.
     * It counted as a connection, so AAPS showed the pump as just read (the same fault on a real Dana-i, 2026-12-11).
     */
    @Test
    fun aLinkLostDuringTheStatusReadIsNotAConnection() = runTest {
        whenever(bleCommonService.isConnected).thenReturn(false)

        service.readPumpStatus()

        assertThat(diaconnG8Pump.lastConnection).isEqualTo(0L)
    }

    /** The check above must not stop a read whose link stays up. */
    @Test
    fun aStatusReadOnALinkThatStaysUpIsAConnection() = runTest {
        whenever(bleCommonService.isConnected).thenReturn(true)

        service.readPumpStatus()

        assertThat(diaconnG8Pump.lastConnection).isGreaterThan(0L)
    }
}
