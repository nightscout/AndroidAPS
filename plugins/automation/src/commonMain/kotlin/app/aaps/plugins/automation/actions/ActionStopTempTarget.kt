package app.aaps.plugins.automation.actions

import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcTtCancel
import app.aaps.plugins.automation.triggers.Trigger
import app.aaps.plugins.automation.triggers.TriggerDeps

class ActionStopTempTarget(
    aapsLogger: AAPSLogger,
    rh: TextResolver,
    pumpEnactResultProvider: () -> PumpEnactResult,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    // Only to build the Trigger precondition below.
    private val triggerDeps: TriggerDeps,
    private val sceneApi: SceneAutomationApi
) : Action(aapsLogger, rh, pumpEnactResultProvider) {

    /** A running scene owns the temp target: ending it would end the scene's */
    override fun precondition(preceding: List<Action>): Trigger? = noSceneRunning(preceding, triggerDeps, sceneApi)


    override fun friendlyName(): TextRef = CoreUiStrings.stoptemptarget
    override fun shortDescription(): String = rh.gs(CoreUiStrings.stoptemptarget)
    override fun composeIcon() = IcTtCancel
    override fun elementType() = ElementType.TEMP_TARGET_MANAGEMENT

    override suspend fun doAction(): PumpEnactResult {
        persistenceLayer.cancelCurrentTemporaryTargetIfAny(dateUtil.now(), app.aaps.core.data.ue.Action.CANCEL_TT, Sources.Automation, title, listOf())
        return pumpEnactResultProvider().success(true).comment(CoreUiStrings.ok)
    }

    override suspend fun isValid(): Boolean = true
}
