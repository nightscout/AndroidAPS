package app.aaps.settingsstore

import app.aaps.R
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.verification.VerificationMode
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeMark

class SaveFailureWarningTest {

    private val clock = TestTimeSource()
    private val notificationManager: NotificationManager = mock()
    private var failingSince: TimeMark? = null
    private val sut = SaveFailureWarning(AAPSLoggerTest(), notificationManager) { failingSince }

    private fun verifyCards(mode: VerificationMode): () -> Boolean {
        val stillFailing = argumentCaptor<() -> Boolean>()
        verify(notificationManager, mode).post(
            eq(NotificationId.SETTINGS_NOT_SAVED), eq(TextRef.AndroidRes(R.string.settings_not_saved)),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(), anyOrNull(), any(), stillFailing.capture()
        )
        return { stillFailing.lastValue() }
    }

    private fun fail() = sut.onSaveFailure(IllegalStateException("no space left"))

    @Test
    fun `a failure that passes within a minute shows no card`() {
        failingSince = clock.markNow()
        fail()
        clock += 30.seconds
        fail()

        verifyCards(times(0))
    }

    @Test
    fun `saves that fail for a minute show one card, until a save works`() {
        failingSince = clock.markNow()
        fail()
        clock += 1.minutes
        fail()
        // Dismissed or not, it does not come again for the same trouble
        clock += 10.minutes
        fail()

        val stillFailing = verifyCards(times(1))
        assertThat(stillFailing()).isTrue()
        failingSince = null
        assertThat(stillFailing()).isFalse()
    }

    @Test
    fun `saves that stop working again show a new card`() {
        failingSince = clock.markNow()
        clock += 1.minutes
        fail()
        failingSince = null

        clock += 10.minutes
        failingSince = clock.markNow()
        clock += 1.minutes
        fail()

        verifyCards(times(2))
    }
}
