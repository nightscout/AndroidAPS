package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.sync.SyncStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/** When a client shows the card about its Nightscout token, and when the card goes. */
internal class ClientTokenNoticeTest {

    private val preferences = mock<Preferences>()
    private val notificationManager = mock<NotificationManager>()
    private val config = mock<Config>()
    private val clientId = MutableStateFlow("client-1")
    private val appScope = CoroutineScope(Dispatchers.Unconfined)

    @AfterEach
    fun tearDown() = appScope.cancel()

    private fun notice(client: Boolean = true, paired: Boolean = true): ClientTokenNotice {
        whenever(config.AAPSCLIENT).thenReturn(client)
        clientId.value = if (paired) "client-1" else ""
        whenever(preferences.get(StringNonKey.NsClientControlClientId)).thenAnswer { clientId.value }
        whenever(preferences.observe(StringNonKey.NsClientControlClientId)).thenReturn(clientId)
        return ClientTokenNotice(preferences, notificationManager, config, mock(), appScope)
    }

    private fun verifyShown(times: Int = 1) = verify(notificationManager, times(times)).post(
        eq(NotificationId.NSCLIENT_NO_WRITE_PERMISSION), eq<TextRef>(SyncStrings.clientcontrol_token_notification), any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(),
        anyOrNull<AlarmSound>(), any<List<NotificationAction>>(), anyOrNull<() -> Boolean>()
    )

    @Test
    fun `a token that is not accepted is shown, paired or not`() {
        notice().refused()
        verifyShown()

        notice(paired = false).refused()
        verifyShown(times = 2)
    }

    @Test
    fun `a paired client with a token that may only read is shown`() {
        notice().accepted(mayWrite = false)

        verifyShown()
    }

    /** A phone that only reads Nightscout is a normal setup. */
    @Test
    fun `a phone that is not paired may have a token that only reads`() {
        notice(paired = false).accepted(mayWrite = false)

        verifyShown(times = 0)
    }

    @Test
    fun `a token that works removes the card`() {
        val sut = notice()
        sut.refused()

        sut.accepted(mayWrite = true)

        verify(notificationManager).dismiss(NotificationId.NSCLIENT_NO_WRITE_PERMISSION)
    }

    /** Also when the PIN pairing takes itself back because the token may not write: the screen says it already. */
    @Test
    fun `unpairing removes the card about the right to write`() {
        notice().accepted(mayWrite = false)

        clientId.value = ""

        verify(notificationManager).dismiss(NotificationId.NSCLIENT_NO_WRITE_PERMISSION)
    }

    /** A dead token stays dead without the pairing. */
    @Test
    fun `unpairing keeps the card about a token that is not accepted`() {
        notice().refused()

        clientId.value = ""

        verify(notificationManager, never()).dismiss(any<NotificationId>())
    }

    @Test
    fun `a master shows nothing`() {
        val sut = notice(client = false)

        sut.refused()
        sut.accepted(mayWrite = false)
        sut.accepted(mayWrite = true)

        verifyNoInteractions(notificationManager)
    }
}
