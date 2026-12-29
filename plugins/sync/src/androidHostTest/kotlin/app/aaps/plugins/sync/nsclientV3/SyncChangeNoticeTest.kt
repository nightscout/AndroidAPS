package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.sync.SyncStrings
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** [SyncChangeNotice]: the notice about the new use of Nightscout, until the user taps OK. */
class SyncChangeNoticeTest {

    private val preferences = mock<Preferences>()
    private val config = mock<Config>()
    private val notificationManager = mock<NotificationManager>()
    private val sut = SyncChangeNotice(preferences, config, notificationManager)

    @BeforeEach
    fun setUp() {
        whenever(preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)).thenReturn(true)
        whenever(preferences.get(BooleanNonKey.NsClientSyncChangeNoticeShown)).thenReturn(false)
    }

    private fun verifyPosted(textRef: TextRef): List<NotificationAction> {
        val actions = argumentCaptor<List<NotificationAction>>()
        verify(notificationManager).post(
            eq(NotificationId.NSCLIENT_SYNC_CHANGED), eq(textRef), any(), any(), any(), any(), anyOrNull(),
            actions.capture(), anyOrNull()
        )
        return actions.firstValue
    }

    @Test
    fun `a master gets the master text`() {
        whenever(config.AAPSCLIENT).thenReturn(false)

        sut.showOnce()

        verifyPosted(SyncStrings.nsclient_sync_changed_master)
    }

    @Test
    fun `a client gets the client text`() {
        whenever(config.AAPSCLIENT).thenReturn(true)

        sut.showOnce()

        verifyPosted(SyncStrings.nsclient_sync_changed_client)
    }

    /** Only OK marks it as read; until then it comes back at the next start. */
    @Test
    fun `OK marks the notice as read`() {
        sut.showOnce()
        verify(preferences, never()).put(BooleanNonKey.NsClientSyncChangeNoticeShown, true)

        verifyPosted(SyncStrings.nsclient_sync_changed_master).single().action()

        verify(preferences).put(BooleanNonKey.NsClientSyncChangeNoticeShown, true)
    }

    @Test
    fun `a notice that was read is not shown again`() {
        whenever(preferences.get(BooleanNonKey.NsClientSyncChangeNoticeShown)).thenReturn(true)

        sut.showOnce()

        verify(notificationManager, never()).post(any<NotificationId>(), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
    }

    /** Nothing changed for a new install: no notice, and none later either. */
    @Test
    fun `a new install gets no notice`() {
        whenever(preferences.get(BooleanNonKey.GeneralSetupWizardProcessed)).thenReturn(false)

        sut.showOnce()

        verify(notificationManager, never()).post(any<NotificationId>(), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
        verify(preferences).put(BooleanNonKey.NsClientSyncChangeNoticeShown, true)
    }
}
