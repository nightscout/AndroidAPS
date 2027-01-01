package app.aaps.pump.medtrum.util

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Clock

/** The clock of the patch: whole seconds since 2014-01-01 00:00 UTC. */
@SingleIn(AppScope::class)
@Inject
class MedtrumTimeUtil {

    fun getCurrentTimePumpSeconds(): Long = Clock.System.now().epochSeconds - PUMP_EPOCH

    fun convertPumpTimeToSystemTimeMillis(pumpTime: Long): Long = (PUMP_EPOCH + pumpTime) * 1000

    private companion object {

        /** 2014-01-01T00:00:00Z in seconds since 1970. */
        const val PUMP_EPOCH = 1_388_534_400L
    }
}
