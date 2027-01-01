package app.aaps.pump.medtrum.util

import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.encryption.Crypt
import kotlin.test.Test
import kotlin.test.assertEquals

class MedtrumSnUtilTest {

    /** The serial of a base is written on it in a coded form. The model shows in the decoded number. */
    @Test
    fun aSerialOfAKnownRangeGivesItsModel() {
        val models = mapOf(
            126_000_001L to ModelType.MD0201,
            127_000_001L to ModelType.MD5201,
            128_000_001L to ModelType.MD8201,
            130_000_001L to ModelType.MD0202,
            131_000_001L to ModelType.MD5202,
            148_000_001L to ModelType.MD8301
        )
        models.forEach { (decoded, model) ->
            assertEquals(model, MedtrumSnUtil().getDeviceTypeFromSerial(Crypt().simpleCrypt(decoded)), "serial $decoded")
        }
    }

    @Test
    fun aSerialOfNoKnownRangeIsInvalid() {
        assertEquals(ModelType.INVALID, MedtrumSnUtil().getDeviceTypeFromSerial(1))
    }

    @Test
    fun aRandomTokenHasFourBytes() {
        repeat(50) {
            val token = Crypt().generateRandomToken()
            assertEquals(token, token and 0xFFFFFFFFL)
        }
    }
}
