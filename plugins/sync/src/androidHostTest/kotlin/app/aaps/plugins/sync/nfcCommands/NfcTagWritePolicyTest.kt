package app.aaps.plugins.sync.nfcCommands

import app.aaps.plugins.sync.nfcCommands.NfcTagWritePolicy.Content
import app.aaps.plugins.sync.nfcCommands.NfcTagWritePolicy.Decision
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class NfcTagWritePolicyTest {

    // ISO 15693 UIDs, lowest byte first: byte 7 is 0xE0, byte 6 is the maker code.
    private val libreTiUid = byteArrayOf(1, 2, 3, 4, 5, 6, 0x07, 0xE0.toByte())
    private val libre3Uid = byteArrayOf(1, 2, 3, 4, 5, 6, 0x7A, 0xE0.toByte())
    private val icodeUid = byteArrayOf(1, 2, 3, 4, 5, 6, 0x04, 0xE0.toByte())
    private val ntagUid = byteArrayOf(0x04, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66)

    @Test
    fun `Libre maker codes are seen as sensors`() {
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(libreTiUid)).isTrue()
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(libre3Uid)).isTrue()
    }

    @Test
    fun `other tags are not seen as sensors`() {
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(icodeUid)).isFalse()
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(ntagUid)).isFalse()
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(null)).isFalse()
        assertThat(NfcTagWritePolicy.isLikelyLibreSensor(byteArrayOf(0x07, 0xE0.toByte()))).isFalse()
    }

    @Test
    fun `an empty writable NDEF tag is written`() {
        assertThat(NfcTagWritePolicy.decide(ntagUid, ndefSupported = true, writable = true, content = Content.EMPTY))
            .isEqualTo(Decision.WRITE)
    }

    @Test
    fun `a Libre sensor is never written, even when it looks like an empty writable tag`() {
        assertThat(NfcTagWritePolicy.decide(libre3Uid, ndefSupported = true, writable = true, content = Content.EMPTY))
            .isEqualTo(Decision.SKIP_SENSOR_CHIP)
        assertThat(NfcTagWritePolicy.decide(libreTiUid, ndefSupported = false, writable = false, content = Content.EMPTY))
            .isEqualTo(Decision.SKIP_SENSOR_CHIP)
    }

    @Test
    fun `a tag that is not NDEF formatted is not formatted`() {
        assertThat(NfcTagWritePolicy.decide(icodeUid, ndefSupported = false, writable = false, content = Content.EMPTY))
            .isEqualTo(Decision.SKIP_NOT_NDEF)
    }

    @Test
    fun `a read-only tag is not written`() {
        assertThat(NfcTagWritePolicy.decide(ntagUid, ndefSupported = true, writable = false, content = Content.EMPTY))
            .isEqualTo(Decision.SKIP_READ_ONLY)
    }

    @Test
    fun `data already on the tag is never replaced`() {
        assertThat(NfcTagWritePolicy.decide(ntagUid, ndefSupported = true, writable = true, content = Content.AAPS_RECORD))
            .isEqualTo(Decision.SKIP_ALREADY_AAPS)
        assertThat(NfcTagWritePolicy.decide(ntagUid, ndefSupported = true, writable = true, content = Content.OTHER_DATA))
            .isEqualTo(Decision.SKIP_HAS_OTHER_DATA)
    }
}
