package app.aaps.implementation.protection

import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.protection.PasswordRequest
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class PasswordCheckImplTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var passwordHasher: PasswordHasher
    @Mock lateinit var snackbars: RxBus
    @Mock lateinit var rh: TextResolver
    @Mock lateinit var exportPasswordDataStore: ExportPasswordDataStore

    private lateinit var sut: PasswordCheckImpl
    private val events = mutableListOf<String>()

    @BeforeEach
    fun setup() {
        sut = PasswordCheckImpl(preferences, passwordHasher, snackbars, rh, exportPasswordDataStore)
        whenever(preferences.get(StringKey.ProtectionMasterPassword)).thenReturn("hash")
        whenever(passwordHasher.checkPassword("right", "hash")).thenReturn(true)
    }

    private fun ask(pinInput: Boolean = false) =
        sut.queryPassword(TextRef.Literal("Password"), StringKey.ProtectionMasterPassword, ok = { events += "ok $it" }, cancel = { events += "cancel" }, fail = { events += "fail" }, pinInput = pinInput)

    private fun open() = sut.request.value as PasswordRequest.Query

    /** The prompt has the reason itself: the keyboard can cover a message at the bottom of the screen. */
    @Test
    fun `a wrong password keeps the prompt open with the reason`() {
        ask()
        assertThat(open().error).isNull()

        open().onConfirm("wrong")

        assertThat(open().error).isEqualTo(CoreUiStrings.wrongpassword)
        assertThat(events).containsExactly("fail")
        verifyNoInteractions(snackbars)
    }

    @Test
    fun `a wrong PIN is called a PIN`() {
        ask(pinInput = true)

        open().onConfirm("1234")

        assertThat(open().error).isEqualTo(CoreUiStrings.wrongpin)
    }

    @Test
    fun `the right password after a wrong one closes the prompt`() {
        ask()

        open().onConfirm("wrong")
        open().onConfirm("right")

        assertThat(sut.request.value).isNull()
        assertThat(events).containsExactly("fail", "ok right").inOrder()
    }

    @Test
    fun `cancel after a wrong password closes the prompt`() {
        ask()

        open().onConfirm("wrong")
        open().onCancel()

        assertThat(sut.request.value).isNull()
        assertThat(events).containsExactly("fail", "cancel").inOrder()
    }
}
