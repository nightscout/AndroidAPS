package app.aaps.plugins.sync.smsCommunicator.otp

import android.util.Base64
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.Locale

/** Checks the codes with the key and the values that RFC 4226, appendix D, gives for it. */
class OneTimePasswordTest {

    private val preferences: Preferences = mock()
    private val rh: TextResolver = mock()
    private val dateUtil: DateUtil = mock()

    private val phoneLocale = Locale.getDefault()
    private lateinit var base64: MockedStatic<Base64>

    @BeforeEach
    fun setup() {
        // Android's Base64 gives null in a host test.
        base64 = mockStatic(Base64::class.java)
        base64.`when`<ByteArray> { Base64.decode(any<String>(), any<Int>()) }.thenAnswer {
            java.util.Base64.getDecoder().decode(it.getArgument<String>(0))
        }
        whenever(preferences.get(StringNonKey.SmsOtpSecret)).thenReturn(java.util.Base64.getEncoder().encodeToString(RFC_KEY.encodeToByteArray()))
        whenever(preferences.get(StringKey.SmsOtpPassword)).thenReturn(PIN)
        whenever(dateUtil.now()).thenReturn(COUNTER * 30_000L)
    }

    @AfterEach
    fun tearDown() {
        Locale.setDefault(phoneLocale)
        base64.close()
    }

    private fun check(code: String): OneTimePasswordValidationResult = OneTimePassword(preferences, rh, dateUtil).checkOTP(code + PIN)

    @Test
    fun theCodeOfTheAuthenticatorAppIsAccepted() {
        assertThat(check(RFC_CODE)).isEqualTo(OneTimePasswordValidationResult.OK)
        assertThat(check("000000")).isEqualTo(OneTimePasswordValidationResult.ERROR_WRONG_OTP)
    }

    // A phone in Persian or Arabic writes a number with its own digits. The code was compared with such a text, so the
    // digits 0 to 9 of the authenticator app never matched, and no SMS command with a code worked.
    @Test
    fun theCodeIsAcceptedOnAPhoneWithOtherDigits() {
        listOf("fa", "ar-EG", "mr").forEach { language ->
            Locale.setDefault(Locale.forLanguageTag(language))
            assertThat(check(RFC_CODE)).isEqualTo(OneTimePasswordValidationResult.OK)
        }
    }

    private companion object {

        const val RFC_KEY = "12345678901234567890"
        const val COUNTER = 5L
        const val RFC_CODE = "254676"
        const val PIN = "1234"
    }
}
