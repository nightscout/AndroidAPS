package app.aaps.plugins.automation.compose

import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcCannulaChange
import app.aaps.plugins.automation.AutomationEventFactory
import app.aaps.plugins.automation.AutomationRuntime
import app.aaps.plugins.automation.AutomationStringsValues
import app.aaps.plugins.automation.actions.Action
import app.aaps.plugins.automation.actions.ActionCarePortalEvent
import app.aaps.plugins.automation.actions.ActionFactory
import app.aaps.plugins.automation.elements.InputCarePortalMenu
import app.aaps.plugins.automation.triggers.TriggerDeps
import app.aaps.plugins.automation.triggers.TriggerFactory
import app.aaps.shared.tests.TestBase
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class AutomationStateHolderTest : TestBase() {

    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var profileFunction: ProfileFunction
    @Mock lateinit var pumpEnactResultProvider: () -> PumpEnactResult
    private val rh = generatedTextResolver("automation" to AutomationStringsValues::textOf)

    private val triggerDeps: TriggerDeps by lazy {
        TriggerDeps(aapsLogger, mock(), rh, profileFunction, mock(), preferences, mock(), mock(), mock(), mock(), mock(), dateUtil)
    }

    private val actionFactory: ActionFactory by lazy {
        ActionFactory(
            triggerDeps, aapsLogger, rh, pumpEnactResultProvider, mock(), dateUtil, mock(), mock(), mock(),
            profileFunction, mock(), mock(), mock(), mock(), mock(), preferences, mock(), mock(), mock(), mock(),
            mock(), mock(), mock()
        )
    }

    private val eventFactory: AutomationEventFactory by lazy {
        AutomationEventFactory(aapsLogger, dateUtil, actionFactory, TriggerFactory(triggerDeps, mock(), mock(), mock()), triggerDeps)
    }

    /**
     * The rule runs its actions in the order of the list. Moving Stop scene above Run scene takes "no scene
     * running" away from what the rule needs to start, and the editor shows that right away.
     */
    @Test
    fun movingAnActionChangesThePreconditionsShown() {
        val holder = AutomationStateHolder(plugin = mock(), rxBus = mock(), aapsLogger = aapsLogger, automationEventFactory = eventFactory)
        holder.openNew()
        val runScene = actionFactory.actionRunScene()
        val stopScene = actionFactory.actionStopScene()
        holder.addAction(runScene)
        holder.addAction(stopScene)
        val noScene = runScene.precondition(emptyList())!!.friendlyDescription()
        val sceneRunning = stopScene.precondition(emptyList())!!.friendlyDescription()
        assertThat(holder.editState.value.preconditionsDescription).contains(noScene)

        holder.moveAction(1, 0)

        assertThat(holder.workingEvent().actions).containsExactly(stopScene, runScene).inOrder()
        assertThat(holder.editState.value.preconditionsDescription).contains(sceneRunning)
        assertThat(holder.editState.value.preconditionsDescription).doesNotContain(noScene)
    }

    /** An action editor changes a field in place. The action's card used to keep its old title and icon. */
    @Test
    fun changingAnActionInItsEditorUpdatesItsCard() {
        val holder = AutomationStateHolder(plugin = mock(), rxBus = mock(), aapsLogger = aapsLogger, automationEventFactory = eventFactory)
        holder.openNew()
        val careportal = ActionCarePortalEvent(aapsLogger, rh, pumpEnactResultProvider, mock(), profileFunction, dateUtil, mock())
        holder.addAction(careportal)
        assertThat(holder.editState.value.actions.single().elementType).isEqualTo(ElementType.NOTE)

        careportal.cpEvent.value = InputCarePortalMenu.EventType.CANNULA_CHANGE
        holder.onWorkingEventChanged()

        val card = holder.editState.value.actions.single()
        assertThat(card.elementType).isEqualTo(ElementType.CANNULA_CHANGE)
        assertThat(card.icon).isEqualTo(IcCannulaChange)
        assertThat(card.title).startsWith(rh.gs(InputCarePortalMenu.EventType.CANNULA_CHANGE.stringRes))
    }

    /** An action that answers whether it can run only when [answer] comes, as one that reads the database does. */
    private inner class SlowAction(private val answer: CompletableDeferred<Boolean>) : Action(aapsLogger, rh, pumpEnactResultProvider) {

        override fun friendlyName(): TextRef = TextRef.Literal("slow")
        override fun shortDescription(): String = "slow"
        override suspend fun doAction(): PumpEnactResult = error("not run here")
        override suspend fun isValid(): Boolean = answer.await()
    }

    /** The screen does not wait for the answer: it shows the action at once, and marks it when the answer is no. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun anActionThatCannotRunIsMarkedWhenItsAnswerComes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val runtime = mock<AutomationRuntime>()
        whenever(runtime.events).thenReturn(MutableStateFlow(emptyList()))
        val holder = AutomationStateHolder(plugin = runtime, rxBus = rxBus, aapsLogger = aapsLogger, automationEventFactory = eventFactory)
        try {
            holder.start()
            holder.openNew()
            val answer = CompletableDeferred<Boolean>()

            holder.addAction(SlowAction(answer))
            assertThat(holder.editState.value.actions.single().valid).isTrue()

            answer.complete(false)
            assertThat(holder.editState.value.actions.single().valid).isFalse()
        } finally {
            holder.stop()
            Dispatchers.resetMain()
        }
    }
}
