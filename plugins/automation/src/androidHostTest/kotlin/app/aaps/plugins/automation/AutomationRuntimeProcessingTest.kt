package app.aaps.plugins.automation

import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.location.LocationServiceController
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventBTChange
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.keys.StringNonKey
import app.aaps.plugins.automation.actions.Action
import app.aaps.plugins.automation.actions.ActionFactory
import app.aaps.plugins.automation.actions.ActionStopProcessing
import app.aaps.plugins.automation.elements.ComparatorConnect
import app.aaps.plugins.automation.triggers.Trigger
import app.aaps.plugins.automation.triggers.TriggerBTDevice
import app.aaps.plugins.automation.triggers.TriggerConnector
import app.aaps.plugins.automation.triggers.TriggerDeps
import app.aaps.plugins.automation.triggers.TriggerFactory
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * When `AutomationRuntime` runs its rules, and that two runs never overlap. Issue #5137.
 *
 * A fixed-time rule is due for only 5 minutes. The runtime's own timer is a `delay()` on a clock that
 * stops in deep sleep, so with the screen off it can miss that window entirely. Until 3.1.0 automation
 * also ran on every finished BG calculation; that subscription was dropped when the calculation moved
 * into a workflow, and nothing replaced it. These tests pin it back in.
 *
 * The same release also dropped `@Synchronized` from `processActions()` (to fix an ANR). A rule's
 * `lastRun` is set only after its actions finished, so two overlapping runs executed a due rule twice.
 * Serializing the runs brought one more thing to get right: a BT event that arrives during a run must
 * survive until the run queued behind it.
 *
 * A run gets past its first checks only with a loop that is also a [PluginBase] - the runtime casts it
 * to check whether it is enabled - so the loop here is a `PluginBase` mock that also implements [Loop].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationRuntimeProcessingTest : TestBaseWithProfile() {

    /** Real English, so an unstubbed automation string fails instead of becoming its own name. */
    private val text = generatedTextResolver("automation" to AutomationStringsValues::textOf)

    @Mock lateinit var actionFactory: ActionFactory
    @Mock lateinit var constraintChecker: ConstraintsChecker
    @Mock lateinit var locationServiceController: LocationServiceController
    @Mock lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock lateinit var uel: UserEntryLogger
    @Mock lateinit var sceneApi: SceneAutomationApi

    private val loopPlugin: PluginBase = mock(extraInterfaces = arrayOf(Loop::class))
    private val loop: Loop get() = loopPlugin as Loop

    private val triggerDeps: TriggerDeps by lazy {
        TriggerDeps(
            aapsLogger, rxBus, text, profileFunction, profileUtil, preferences, mock(), mock(),
            activePlugin, iobCobCalculator, smbGlucoseStatusProvider, dateUtil
        )
    }
    private val triggerFactory: TriggerFactory by lazy { TriggerFactory(triggerDeps, { runtime }, sceneApi, receiverStatusStore) }
    private val eventFactory by lazy { AutomationEventFactory(aapsLogger, dateUtil, actionFactory, triggerFactory, triggerDeps) }
    private lateinit var runtime: AutomationRuntime

    @BeforeEach fun prepare() {
        whenever(config.APS).thenReturn(true)
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(config.appInitialized).thenReturn(true)
        loop.stub { onBlocking { runningMode() } doReturn RM.Mode.CLOSED_LOOP }
        whenever(loopPlugin.isEnabled()).thenReturn(true)
        val automationAllowed = mock<Constraint<Boolean>>()
        whenever(automationAllowed.value()).thenReturn(true)
        whenever(constraintChecker.isAutomationEnabled()).thenReturn(automationAllowed)
        // Empty stored list, so start() does not add the default rule, whose triggers need more wiring.
        whenever(preferences.get(StringNonKey.AutomationEvents)).thenReturn("[]")
        whenever(preferences.observe(StringNonKey.AutomationEvents)).thenReturn(MutableStateFlow("[]"))
        whenever(receiverStatusStore.chargingStatusFlow).thenReturn(MutableStateFlow(null))
        whenever(receiverStatusStore.networkStatusFlow).thenReturn(MutableStateFlow(null))

        runtime = AutomationRuntime(
            mock<LocationPermissions>(), eventFactory, aapsLogger, text, preferences, loop, rxBus, constraintChecker,
            config, locationServiceController, dateUtil, activePlugin, actionFactory, triggerFactory, triggerDeps, receiverStatusStore,
            uel, profileRepository, sceneApi, mock()
        )
    }

    /**
     * Runs [block] with the runtime started on the test scheduler, and always cancels it afterwards.
     *
     * The cancel must happen even when an assertion fails. start() launches the never-ending timer
     * loop, and runTest drains the shared scheduler when it finishes - with the loop still alive that
     * drain moves virtual time forward for ever, and a failing test hangs instead of failing.
     */
    private fun TestScope.withStartedRuntime(block: TestScope.() -> Unit) {
        val sutScope = CoroutineScope(StandardTestDispatcher(testScheduler))
        try {
            runtime.start(sutScope)
            // runCurrent, not advanceUntilIdle: the timer loop never ends, and virtual time must not
            // move on - the point is that a run does not come from the timer.
            runCurrent()
            block()
        } finally {
            sutScope.cancel()
        }
    }

    /** An action whose runs are counted, and which stays inside until [release] completes, if given. */
    private fun countingAction(name: String, release: CompletableDeferred<Unit>? = null, onRun: () -> Unit): Action {
        val result = mock<PumpEnactResult>()
        whenever(result.comment).thenReturn("")
        val action = mock<Action>()
        whenever(action.isValid()).thenReturn(true)
        whenever(action.shortDescription()).thenReturn(name)
        action.stub {
            onBlocking { doAction() } doSuspendableAnswer {
                onRun()
                release?.await() // stays inside the action, so lastRun is not set yet
                result
            }
        }
        return action
    }

    private fun addRule(title: String, trigger: TriggerConnector, vararg actions: Action) {
        runtime.add(eventFactory.newEvent().apply {
            this.title = title
            isEnabled = true
            this.trigger = trigger
            this.actions.addAll(actions)
        })
    }

    /** A rule condition that is true while [isTrue] says so, so a test can change it between runs. */
    private fun switchTrigger(isTrue: () -> Boolean): TriggerConnector {
        val trigger = mock<Trigger>()
        whenever(trigger.friendlyDescription()).thenReturn("switch")
        trigger.stub { onBlocking { shouldRun() } doSuspendableAnswer { isTrue() } }
        return TriggerConnector(triggerDeps).also { it.list.add(trigger) }
    }

    private fun stopProcessing() = ActionStopProcessing(aapsLogger, text, pumpEnactResultProvider)

    @Test
    fun `a finished BG calculation starts a rule run`() = runTest {
        withStartedRuntime {
            clearInvocations(constraintChecker)

            rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = true))
            runCurrent()

            // The checks at the start of a run were made, so a run happened - not from the timer.
            verify(constraintChecker).isAutomationEnabled()
        }
    }

    @Test
    fun `nothing runs before a BG calculation or the timer`() = runTest {
        withStartedRuntime {
            verify(constraintChecker, never()).isAutomationEnabled()
        }
    }

    @Test
    fun `overlapping runs execute a due rule once`() = runTest {
        val release = CompletableDeferred<Unit>()
        var executions = 0
        addRule("due now", TriggerConnector(triggerDeps), countingAction("slow action", release) { executions++ })

        try {
            // Two triggers at nearly the same moment - the timer and a new BG, say.
            launch { runtime.processActions() }
            launch { runtime.processActions() }
            runCurrent() // the first run is inside the action; the second must be waiting, not executing
            assertThat(executions).isEqualTo(1)
        } finally {
            release.complete(Unit) // also on failure, so no run is left suspended in the action
        }
        advanceUntilIdle() // no start() here, so there is no timer loop to run forever

        assertThat(executions).isEqualTo(1)
    }

    @Test
    fun `a BT connect that arrives during a run still fires its rule`() = runTest {
        withStartedRuntime {
            var carRuleFired = 0
            val release = CompletableDeferred<Unit>()
            val carConnects = TriggerBTDevice(triggerDeps, runtime).apply {
                btDevice.value = "car"
                comparator.value = ComparatorConnect.Compare.ON_CONNECT
            }
            // The BT rule is checked first, then a slow rule keeps the run busy.
            addRule("car", TriggerConnector(triggerDeps).also { it.list.add(carConnects) }, countingAction("car action") { carRuleFired++ })
            addRule("slow", TriggerConnector(triggerDeps), countingAction("slow action", release) {})

            try {
                launch { runtime.processActions() }
                runCurrent() // run A checked the car rule (nothing yet) and is now inside the slow action

                // The car connects now. The collector stores the event and starts run B, which waits for A.
                rxBus.send(EventBTChange(EventBTChange.Change.CONNECT, "car"))
                runCurrent()
            } finally {
                release.complete(Unit)
            }
            runCurrent() // A finishes, then B runs

            // A must not throw away an event it never saw; B has to find it.
            assertThat(carRuleFired).isEqualTo(1)
        }
    }

    // "Stop processing" stops the rules below for as long as the conditions of its rule are true. Until
    // this was fixed it stopped them after every check of the rule, true or not, and let them through
    // in the 5 minutes after the rule ran. dateUtil.now() does not move here, so a second run is inside
    // those 5 minutes.

    @Test
    fun `stop processing lets the rules below run while its conditions are false`() = runTest {
        var belowRan = 0
        addRule("stop", switchTrigger { false }, stopProcessing())
        addRule("below", TriggerConnector(triggerDeps), countingAction("below action") { belowRan++ })

        runtime.processActions()

        assertThat(belowRan).isEqualTo(1)
    }

    @Test
    fun `stop processing stops the rules below while its conditions are true and its rule is inside the 5 minutes`() = runTest {
        var stopRuleRan = 0
        var belowRan = 0
        addRule("stop", switchTrigger { true }, countingAction("stop rule action") { stopRuleRan++ }, stopProcessing())
        addRule("below", TriggerConnector(triggerDeps), countingAction("below action") { belowRan++ })

        runtime.processActions()
        runtime.processActions() // the stop rule is skipped now, because it ran less than 5 minutes ago

        assertThat(stopRuleRan).isEqualTo(1) // the 5 minute limit still holds for the actions
        assertThat(belowRan).isEqualTo(0)
    }

    @Test
    fun `a stop rule that ran stops the rules below also when its own actions made its conditions false`() = runTest {
        var conditionsTrue = true
        var belowRan = 0
        // Like "no temporary target: set one and stop processing". Running the rule ends its own condition.
        addRule("stop", switchTrigger { conditionsTrue }, countingAction("ends the condition") { conditionsTrue = false }, stopProcessing())
        addRule("below", TriggerConnector(triggerDeps), countingAction("below action") { belowRan++ })

        runtime.processActions()
        assertThat(belowRan).isEqualTo(0)

        runtime.processActions() // the condition is false now, so the rules below run again
        assertThat(belowRan).isEqualTo(1)
    }

    @Test
    fun `a stop rule switched off for an action that cannot run stops nothing`() = runTest {
        var belowRan = 0
        val cannotRun = mock<Action>()
        whenever(cannotRun.isValid()).thenReturn(false)
        whenever(cannotRun.shortDescription()).thenReturn("cannot run")
        addRule("stop", switchTrigger { true }, cannotRun, stopProcessing())
        addRule("below", TriggerConnector(triggerDeps), countingAction("below action") { belowRan++ })

        runtime.processActions()

        assertThat(belowRan).isEqualTo(1)
    }

    /**
     * The rule started because the first action ends what the second one needs ended, Stop temp target before
     * Start temp target for example. When the first one did not manage it, the second one must not run.
     */
    @Test
    fun `a rule stops before an action whose condition an earlier action did not make true`() = runTest {
        var firstRan = 0
        var secondRan = 0
        var thirdRan = 0
        val first = countingAction("first") { firstRan++ }
        val second = countingAction("second") { secondRan++ }
        val third = countingAction("third") { thirdRan++ }
        // After the first action it is not needed to start; as the state is now, it is not true
        val notTrueNow = mock<Trigger>()
        whenever(notTrueNow.friendlyDescription()).thenReturn("Temp target does not exist")
        notTrueNow.stub { onBlocking { shouldRun() } doReturn false }
        whenever(second.precondition(listOf(first))).thenReturn(null)
        whenever(second.precondition(emptyList())).thenReturn(notTrueNow)
        addRule("rule", TriggerConnector(triggerDeps), first, second, third)

        runtime.processActions()

        assertThat(firstRan).isEqualTo(1)
        assertThat(secondRan).isEqualTo(0)
        assertThat(thirdRan).isEqualTo(0)
        assertThat(runtime.executionLog.last().text).contains("Stopped, not true now: Temp target does not exist")
    }

    /** As before: a rule whose conditions hold runs all its actions. */
    @Test
    fun `a rule whose conditions hold runs every action`() = runTest {
        var ran = 0
        val first = countingAction("first") { ran++ }
        val second = countingAction("second") { ran++ }
        val holds = mock<Trigger>()
        holds.stub { onBlocking { shouldRun() } doReturn true }
        whenever(second.precondition(any())).thenReturn(holds)
        addRule("rule", TriggerConnector(triggerDeps), first, second)

        runtime.processActions()

        assertThat(ran).isEqualTo(2)
    }
}
