package app.aaps.e2e.scenario

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.di.BaseTestApp
import app.aaps.di.EmulatedOptions
import app.aaps.di.testGraphs
import app.aaps.e2e.clearAppSettings

/** What the scenarios of a pump ([PumpScenario]) and of a CGM ([CgmScenario]) share: the app around the driver, and the waits. */
abstract class AppScenario {

    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val app get() = ApplicationProvider.getApplicationContext<BaseTestApp>()

    /** Records from before this are not part of the scenario. */
    var startedAt = 0L
        protected set

    /** Run 1 of an app restart has ended: a killed app does not clean up. */
    protected var killed = false

    /**
     * Empty settings and the emulator selected, before anything reads the app graph.
     * @param restartable the database is a file, so run 2 of an app restart finds it
     */
    protected fun startFresh(option: ExternalOptions, restartable: Boolean) {
        clearAppSettings(instrumentation.targetContext)
        if (restartable) app.useDatabaseFile(fresh = true)
        EmulatedOptions.enabled = setOf(option)
        grantPermissions()
        startedAt = System.currentTimeMillis()
    }

    /** Run 2 of an app restart: the database and the settings are those of run 1. */
    protected fun startAgain(option: ExternalOptions) {
        app.useDatabaseFile(fresh = false)
        EmulatedOptions.enabled = setOf(option)
        grantPermissions()
        // Every record in the database of run 1 belongs to this scenario.
        startedAt = 0
    }

    /** As `MainApp.onCreate`: the plugins published, the active ones chosen from the settings and started. */
    protected fun startPlugins() {
        testGraphs.pluginStore.plugins = testGraphs.allPlugins(testGraphs.aapsLogger)
        testGraphs.configBuilder.initialize()
        testGraphs.config.initCompleted()
    }

    protected fun cancelWorkers() {
        val _ = runCatching { WorkManager.getInstance(instrumentation.targetContext).cancelAllWork() }
    }

    protected fun cleanUp() {
        EmulatedOptions.enabled = emptySet()
        clearAppSettings(instrumentation.targetContext)
    }

    /**
     * The next test has a new graph, but an Android service of a driver is made once for the process. So the test waits
     * until the system has destroyed the services of [driver], whose classes are in the same package.
     */
    protected fun awaitServicesStopped(driver: Any) {
        val driverPackage = driver.javaClass.packageName
        awaitTrue("the services of ${driver.javaClass.simpleName} are stopped", SERVICE_STOP_TIMEOUT) { runningServices().none { it.startsWith(driverPackage) } }
    }

    /** The services of this app that run now. The call only returns the caller's own services, which is all this needs. */
    @Suppress("DEPRECATION")
    private fun runningServices(): List<String> =
        (instrumentation.targetContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .getRunningServices(Int.MAX_VALUE)
            .filter { it.service.packageName == instrumentation.targetContext.packageName }
            .map { it.service.className }

    private fun grantPermissions() {
        val automation = instrumentation.uiAutomation
        val pkg = instrumentation.targetContext.packageName
        val _ = runCatching { automation.grantRuntimePermission(pkg, Manifest.permission.BLUETOOTH_CONNECT) }
        val _ = runCatching { automation.grantRuntimePermission(pkg, Manifest.permission.BLUETOOTH_SCAN) }
        val _ = runCatching { automation.grantRuntimePermission(pkg, Manifest.permission.POST_NOTIFICATIONS) }
    }

    protected fun activeAlerts(): List<AlertKind> = testGraphs.alerts.active.value.map { it.kind }

    fun awaitTrue(what: String, timeoutMs: Long = STEP_TIMEOUT, condition: () -> Boolean) {
        checkNotNull(awaitValue(timeoutMs) { condition().takeIf { it } }) { "Timeout after $timeoutMs ms waiting for: $what" }
    }

    fun <T> awaitValue(timeoutMs: Long, supplier: () -> T?): T? {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            runCatching(supplier).getOrNull()?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /** A ViewModel of a screen from the app's factory, cleared after [block]. */
    fun <T : ViewModel> withViewModel(type: Class<T>, block: (T) -> Unit) {
        val viewModels = ViewModelStore()
        try {
            lateinit var viewModel: T
            onMain { viewModel = ViewModelProvider(viewModels, testGraphs.viewModelFactory).get(type) }
            block(viewModel)
        } finally {
            onMain { viewModels.clear() }
        }
    }

    companion object {

        const val POLL_MS = 100L
        const val STEP_TIMEOUT = 30_000L

        /** A stop of a service goes through the system, which can take a few seconds on a loaded emulator. */
        private const val SERVICE_STOP_TIMEOUT = 10_000L

        const val KILL_RESTART_ARGUMENT = "killRestart"

        /** 1 or 2 in the two runs of an app restart test, null in every other run. */
        fun killRestartPart(): Int? = InstrumentationRegistry.getArguments().getString(KILL_RESTART_ARGUMENT)?.toIntOrNull()
    }
}
