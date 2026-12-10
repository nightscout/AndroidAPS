package app.aaps.pump.diaconn

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockingDetails
import org.mockito.invocation.Invocation
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.stubbing.Answer

class DiaconnExtendedBolusSyncTest : TestBaseWithProfile() {

    private lateinit var pumpSync: PumpSync

    @BeforeEach
    fun setup() {
        // The sync calls are suspend functions that return Boolean: a bare mock gives null for them.
        pumpSync = mock(defaultAnswer = Answer { false })
    }

    private suspend fun aapsHas(extendedBolus: PumpSync.PumpState.ExtendedBolus?) {
        whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, extendedBolus, null, null, SERIAL))
    }

    private suspend fun follow(pumpRuns: Boolean) = DiaconnExtendedBolusSync.followStatus(pumpSync, aapsLogger, pumpRuns, NOW, SERIAL)

    private fun stops(): List<Invocation> = mockingDetails(pumpSync).invocations.filter { it.method.name == "syncStopExtendedBolusWithPumpId" }

    private val recorded = PumpSync.PumpState.ExtendedBolus(START, T_30_MIN, 1.0, 2.0, PumpType.DIACONN_G8, SERIAL)

    // The same pump paired again: its history read put back an extended bolus that the pump stopped with no log record.
    @Test
    fun anExtendedBolusThePumpDoesNotRunIsEndedNow() = runTest {
        aapsHas(recorded)

        follow(pumpRuns = false)

        // timestamp, endPumpId, pumpType, pumpSerial (a suspend call has its continuation after them)
        assertThat(stops().single().arguments.take(4)).containsExactly(NOW, NOW, PumpType.DIACONN_G8, SERIAL).inOrder()
    }

    @Test
    fun nothingChangesWhenBothAgree() = runTest {
        aapsHas(recorded)

        follow(pumpRuns = true)

        assertThat(stops()).isEmpty()
    }

    @Test
    fun nothingChangesWhenNeitherRunsOne() = runTest {
        aapsHas(null)

        follow(pumpRuns = false)

        assertThat(stops()).isEmpty()
    }

    private companion object {

        const val SERIAL = "64004"
        const val T_30_MIN = 30 * 60_000L
        const val START = 1_794_419_550_000L
        const val NOW = START + 300_000L
    }
}
