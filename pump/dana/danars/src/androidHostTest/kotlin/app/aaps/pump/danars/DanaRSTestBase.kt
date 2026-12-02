package app.aaps.pump.danars

import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.BeforeEach
import org.mockito.ArgumentMatchers
import org.mockito.Mock
import org.mockito.kotlin.whenever

open class DanaRSTestBase : TestBaseWithProfile() {

    val bolusProgressData by lazy { BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)) }
    lateinit var danaPump: DanaPump
    @Mock lateinit var danaAlerts: DanaAlerts

    @BeforeEach
    fun prepare() {
        whenever(rh.gs(ArgumentMatchers.anyInt())).thenReturn("AnyString")
    }

    fun createArray(length: Int, fillWith: Byte): ByteArray {
        val ret = ByteArray(length)
        for (i in 0 until length) {
            ret[i] = fillWith
        }
        return ret
    }

    fun createArray(length: Int, fillWith: Double): Array<Double> {
        val ret = Array(length) { 0.0 }
        for (i in 0 until length) {
            ret[i] = fillWith
        }
        return ret
    }

    @Suppress("unused")
    fun putIntToArray(array: ByteArray, position: Int, value: Int): ByteArray {
        array[DanaRSPacket.DATA_START + position] = (value and 0xFF).toByte()
        array[DanaRSPacket.DATA_START + position + 1] = ((value and 0xFF00) shr 8).toByte()
        return array
    }

    fun putByteToArray(array: ByteArray, position: Int, value: Byte): ByteArray {
        array[DanaRSPacket.DATA_START + position] = value
        return array
    }

    @BeforeEach
    fun setup() {
        danaPump = DanaPump(aapsLogger, preferences, dateUtil, decimalFormatter, profileStoreProvider)
    }
}
