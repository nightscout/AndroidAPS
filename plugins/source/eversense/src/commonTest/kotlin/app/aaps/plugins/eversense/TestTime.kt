package app.aaps.plugins.eversense

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** Moves virtual time on by [millis] and runs what is due at the new time too. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.advance(millis: Long) {
    advanceTimeBy(millis)
    runCurrent()
}

/** The phone's network, online unless a test says otherwise; nothing else of the receiver state matters to the driver. */
internal class FakeNetwork(var online: Boolean = true) : EversenseInternet {

    override fun isAvailable() = online
}
