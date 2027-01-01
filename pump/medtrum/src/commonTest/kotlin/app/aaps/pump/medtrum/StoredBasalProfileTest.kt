package app.aaps.pump.medtrum

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** An update reads the basal profile that the version before has stored. */
class StoredBasalProfileTest {

    // 24 rates of 3 bytes and their count: the longest profile, 100 characters of Base64
    private val profile = byteArrayOf(24) + ByteArray(72) { (it * 37).toByte() }

    /** Android's encoder put a line break after 76 characters and at the end. */
    private fun asAndroidStoredIt(bytes: ByteArray) = Base64.Default.encode(bytes).chunked(76).joinToString("") { it + "\n" }

    @Test
    fun aProfileFromAnOlderVersionIsRead() {
        assertContentEquals(profile, MedtrumPump.decodeStoredProfile(asAndroidStoredIt(profile)))
        for (size in 0..4) assertContentEquals(profile.copyOf(size), MedtrumPump.decodeStoredProfile(asAndroidStoredIt(profile.copyOf(size))))
    }

    @Test
    fun aProfileFromThisVersionIsRead() {
        assertContentEquals(profile, MedtrumPump.decodeStoredProfile(Base64.Default.encode(profile)))
    }
}
