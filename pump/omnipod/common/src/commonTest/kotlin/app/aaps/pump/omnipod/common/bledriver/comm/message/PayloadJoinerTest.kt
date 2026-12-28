package app.aaps.pump.omnipod.common.bledriver.comm.message

import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.packet.PayloadJoiner
import kotlin.test.Test
import kotlin.test.assertEquals

class PayloadJoinerTest {

    @Test fun testJoiner() {
        val f1 = ("00,01,54,57,10,23,03,00,00,c0,ff,ff,ff,fe,08,20,2e,a8,50,30".replace(",", "")).hexToByteArray()
        val f2 = ("01,04,bc,20,1f,f6,3d,00,01,a5,ff,ff,ff,fe,08,20,2e,a8,50,30".replace(",", "")).hexToByteArray()
        val payload = "54,57,10,23,03,00,00,c0,ff,ff,ff,fe,08,20,2e,a8,50,30,3d,00,01,a5".replace(",", "")
        val joiner = PayloadJoiner(f1)
        joiner.accumulate(f2)
        val result = joiner.finalize()
        assertEquals(payload, result.toHex())
    }
}
