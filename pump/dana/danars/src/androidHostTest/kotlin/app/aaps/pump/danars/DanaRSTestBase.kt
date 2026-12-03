package app.aaps.pump.danars

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.shared.tests.TestBaseWithProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.joda.time.DateTimeZone
import org.junit.jupiter.api.BeforeEach
import org.mockito.ArgumentMatchers
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import java.util.TimeZone

open class DanaRSTestBase : TestBaseWithProfile() {

    val bolusProgressData by lazy { BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)) }
    lateinit var danaPump: DanaPump
    @Mock lateinit var danaAlerts: DanaAlerts

    @BeforeEach
    fun prepare() {
        whenever(rh.gs(ArgumentMatchers.anyInt())).thenReturn("AnyString")
        doReturn("AnyString").whenever(rh).gs(any<TextRef>())
        doReturn("AnyString").whenever(rh).gs(any<TextRef>(), anyVararg())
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

    /**
     * Runs [block] with [zoneId] as the time zone of the phone, and puts the old one back. Both defaults are set: the
     * packets read the zone of the JVM through [SystemTimeZone], which keeps it for 10 s, the expected values are
     * written with joda.
     */
    fun inTimeZone(zoneId: String, block: () -> Unit) {
        val javaZone = TimeZone.getDefault()
        val jodaZone = DateTimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
            DateTimeZone.setDefault(DateTimeZone.forID(zoneId))
            SystemTimeZone.invalidate()
            block()
        } finally {
            TimeZone.setDefault(javaZone)
            DateTimeZone.setDefault(jodaZone)
            SystemTimeZone.invalidate()
        }
    }

    @BeforeEach
    fun setup() {
        danaPump = DanaPump(aapsLogger, preferences, dateUtil, decimalFormatter, profileStoreProvider)
    }
}
