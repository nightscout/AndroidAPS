package app.aaps.plugins.sync.nsclientV3.ws

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The app starts WorkManager on demand: MainApp is its [Configuration.Provider], so WorkManager is not
 * "initialized" until something first asks for it. [WorkManagerNsLoadExecutor.idle] must work then too. It once
 * answered an empty flow in that case, and when the NS client subscribed that early in a start, no queued upload or
 * load ran again for the whole life of the process (2026-12-08: 13 queued, none run again).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = OnDemandWorkManagerApp::class)
class WorkManagerNsLoadExecutorTest {

    @Before
    fun noWorkManagerYet() = forgetWorkManager()

    @After
    fun cleanUp() = forgetWorkManager()

    @Test
    fun idleIsToldWhenWorkManagerStartsOnDemand() {
        assertThat(WorkManager.isInitialized()).isFalse()
        val executor = WorkManagerNsLoadExecutor(RuntimeEnvironment.getApplication())

        // Nothing runs, so the first value is "idle"; an empty flow would never give one
        val first = runBlocking { withTimeoutOrNull(TIMEOUT_MS) { executor.idle.first() } }

        assertThat(first).isNotNull()
    }

    /**
     * WorkManager keeps its instance in a static field, and another test in the same process may have started it.
     * Clearing it is the only way to be back in the state an app is in before its first getInstance.
     */
    private fun forgetWorkManager() {
        WorkManagerImpl.setDelegate(null)
        WorkManagerImpl::class.java.getDeclaredField("sDefaultInstance").apply { isAccessible = true }.set(null, null)
    }

    private companion object {

        const val TIMEOUT_MS = 10_000L
    }
}

/** Starts WorkManager on demand, like MainApp. Its own executors: it touches its database while starting, not on this thread. */
class OnDemandWorkManagerApp : Application(), Configuration.Provider {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
