package app.aaps.plugins.automation.triggers

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.plugins.automation.asJsonObject
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.skyscreamer.jsonassert.JSONAssert

class TriggerRecurringTimeTest : TriggerTestBase() {

    @BeforeEach fun mock() {
        now = MidnightTime.last(TimeZoneContext.System.currentTimeZone()) + T.mins(95).msecs() // 95 min from midnight
        whenever(dateUtil.now()).thenReturn(now)
    }

    @Test fun shouldRunTest() = runTest {

        var t: TriggerRecurringTime = TriggerRecurringTime(triggerDeps).time(89)
        t.days.setAll(true)
        assertThat(t.shouldRun()).isFalse()

        // scheduled 1 min before
        t = TriggerRecurringTime(triggerDeps).time(94)
        t.days.setAll(true)
        assertThat(t.shouldRun()).isTrue()
    }

    private var timeJson =
        "{\"data\":{\"WEDNESDAY\":false,\"MONDAY\":false,\"THURSDAY\":false,\"SUNDAY\":false,\"TUESDAY\":false,\"FRIDAY\":false,\"SATURDAY\":false,\"time\":4444},\"type\":\"TriggerRecurringTime\"}"

    @Test
    fun toJSONTest() = runTest {
        val t = TriggerRecurringTime(triggerDeps).time(4444)
        JSONAssert.assertEquals(timeJson, t.toJSON(), true)
    }

    @Test
    fun fromJSONTest() = runTest {
        val t = TriggerRecurringTime(triggerDeps).time(4444)
        val t2 = triggerFactory.instantiate(t.toJSON().asJsonObject()) as TriggerRecurringTime
        assertThat(t2.time.value).isEqualTo(4444)
    }
}
